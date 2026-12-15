# Build a disposable target with the supplied release's exact DEX. Never install over the user's app.
param(
    [Parameter(Mandatory)][string]$TargetApk,
    [string]$Sdk="$env:LOCALAPPDATA\Android\Sdk",
    [string]$Jdk='C:\Program Files\Java\jdk-21',
    [switch]$SkipRunner
)
$ErrorActionPreference='Stop'
$env:JAVA_HOME=$Jdk
$tools=Join-Path $Sdk 'build-tools/35.0.0'
$android=Join-Path $Sdk 'platforms/android-35/android.jar'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$output=(New-Item -ItemType Directory -Force (Join-Path $root 'out/device-qa')).FullName
$key=Join-Path $output 'qa-only.p12'
function Invoke-BuildStep([string]$Tool,[string[]]$Arguments) {
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Device QA build failed in $Tool" }
}
function Read-DexHash([string]$Path) {
    $archive=[IO.Compression.ZipFile]::OpenRead($Path)
    try {
        $stream=$archive.GetEntry('classes.dex').Open()
        try { (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash } finally { $stream.Dispose() }
    } finally { $archive.Dispose() }
}
$apk=(Resolve-Path -LiteralPath $TargetApk).Path
Invoke-BuildStep "$tools/apksigner.bat" @('verify',$apk)
$package=(& "$tools/aapt.exe" dump badging $apk)[0]
if ($package -notmatch "^package: name='local.ai.anywhere' versionCode='(\d+)' versionName='([0-9.]+)'") {
    throw 'Require AI Anywhere Android APK'
}
$versionCode=$Matches[1]
$versionName=$Matches[2]
$ns='http://schemas.android.com/apk/res/android'
[xml]$doc=Get-Content -LiteralPath "$root/AndroidManifest.xml" -Raw -Encoding UTF8
$doc.manifest.SetAttribute('package','local.ai.anywhere.deviceqa')
$null=$doc.manifest.SetAttribute('versionCode',$ns,$versionCode)
$null=$doc.manifest.SetAttribute('versionName',$ns,$versionName)
$app=$doc.manifest.application
$null=$app.SetAttribute('testOnly',$ns,'true')
$null=$app.SetAttribute('label',$ns,'AI Anywhere QA')
foreach ($node in @($doc.manifest.ChildNodes)) {
    if ($node.LocalName -notin 'uses-sdk','application' -and
        $node.GetAttribute('name',$ns) -notin 'android.permission.INTERNET','android.permission.ACCESS_NETWORK_STATE') {
        $null=$doc.manifest.RemoveChild($node)
    }
}
# No launcher, file provider, shortcuts, receivers or account data. Allow the test shell to open just MainActivity.
foreach ($node in @($app.ChildNodes)) {
    if ($node.GetAttribute('name',$ns) -eq '.MainActivity') {
        $node.InnerXml=''
        $null=$node.SetAttribute('name',$ns,'local.ai.anywhere.MainActivity')
        $null=$node.SetAttribute('exported',$ns,'true')
        $null=$node.SetAttribute('permission',$ns,'android.permission.DUMP')
    } else { $null=$app.RemoveChild($node) }
}
$doc.Save("$output/AndroidManifest.xml")
if (!(Test-Path -LiteralPath $key)) {
    Invoke-BuildStep "$Jdk/bin/keytool.exe" @('-genkeypair','-alias','device-qa','-storetype','PKCS12',
        '-keystore',$key,'-storepass','android','-keyalg','RSA','-keysize','2048','-dname','CN=Disposable Device QA','-validity','365')
}
Push-Location $output
try {
    $archive=[IO.Compression.ZipFile]::OpenRead($apk)
    try {
        [IO.Compression.ZipFileExtensions]::ExtractToFile($archive.GetEntry('classes.dex'),"$output/classes.dex",$true)
    } finally { $archive.Dispose() }
    Invoke-BuildStep "$tools/aapt.exe" @('package','-f','-M','AndroidManifest.xml','-S',"$root/res",'-A',"$root/assets",'-I',$android,'-F','unsigned.apk')
    Invoke-BuildStep "$tools/aapt.exe" @('add','unsigned.apk','classes.dex')
    Invoke-BuildStep "$tools/zipalign.exe" @('-f','4','unsigned.apk','aligned.apk')
    Invoke-BuildStep "$tools/apksigner.bat" @('sign','--ks',$key,'--ks-pass','pass:android','--out','DeviceTarget.apk','aligned.apk')
    Invoke-BuildStep "$tools/apksigner.bat" @('verify','DeviceTarget.apk')
    $hash=Read-DexHash $apk
    if ($hash -ne (Read-DexHash "$output/DeviceTarget.apk")) { throw 'Unexpected DEX change' }
    Write-Output "QA target $versionName DEX SHA-256 $hash"
} finally { Pop-Location }
if (!$SkipRunner) { & "$PSScriptRoot/build.ps1" -DeviceRunner -SigningKey $key -Sdk $Sdk -Jdk $Jdk }
