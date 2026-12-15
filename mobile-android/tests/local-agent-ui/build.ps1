param(
    [Parameter(Mandatory)][string]$SigningKey,
    [string]$Sdk="$env:LOCALAPPDATA\Android\Sdk",
    [string]$Jdk='C:\Program Files\Java\jdk-21',
    [switch]$DeviceRunner
)
$ErrorActionPreference='Stop'
$env:JAVA_HOME=$Jdk
$tools=Join-Path $Sdk 'build-tools/35.0.0'
$android=Join-Path $Sdk 'platforms/android-35/android.jar'
$output=Join-Path $PSScriptRoot '../../out/local-agent-ui-qa'
$manifest=Join-Path $PSScriptRoot 'AndroidManifest.xml'
if ($DeviceRunner) {
    $output=Join-Path $PSScriptRoot '../../out/device-qa/runner'
    $manifest=Join-Path $PSScriptRoot 'device/AndroidManifest.xml'
}
$classes=Join-Path $output 'classes'
New-Item -ItemType Directory -Force $classes | Out-Null
function Checked([string]$Command,[string[]]$Arguments){& $Command @Arguments;if($LASTEXITCODE -ne 0){throw 'Native QA build failed.'}}
Push-Location $output
try {
    $allSources = @(Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.java' -File | ForEach-Object FullName)
    $allSources += Join-Path $PSScriptRoot '../NativeWorkspaceSmoke.java'
    Checked "$Jdk/bin/javac.exe" (@('--release','8','-encoding','UTF-8','-classpath',$android,'-d',$classes) + $allSources)
    $assets = New-Item -ItemType Directory -Force (Join-Path $output 'assets')
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'fixtures/pdf-whole-text-zh.pdf') -Destination $assets.FullName -Force
    $tls = Join-Path $assets 'loopback-test.p12'
    if (!(Test-Path -LiteralPath $tls)) {
        Checked "$Jdk/bin/keytool.exe" @('-genkeypair','-alias','fixture','-storetype','PKCS12','-keystore',$tls,
            '-storepass','fixture-only','-keyalg','RSA','-keysize','2048','-dname','CN=127.0.0.1',
            '-ext','SAN=ip:127.0.0.1','-validity','3650','-J-Dkeystore.pkcs12.legacy')
    }
    Checked "$Jdk/bin/jar.exe" @('cf','classes.jar','-C',$classes,'.')
    Checked "$tools/d8.bat" @('--release','--lib',$android,'--min-api','26','--output',$output,'classes.jar')
    Checked "$tools/aapt.exe" @('package','-f','-M',$manifest,'-A',$assets.FullName,'-I',$android,'-F','unsigned.apk')
    Checked "$tools/aapt.exe" @('add','unsigned.apk','classes.dex')
    Checked "$tools/zipalign.exe" @('-f','4','unsigned.apk','aligned.apk')
    Checked "$tools/apksigner.bat" @('sign','--ks',$SigningKey,'--ks-pass','pass:android','--out','LocalAgentUiSmoke.apk','aligned.apk')
    Checked "$tools/apksigner.bat" @('verify','--print-certs','LocalAgentUiSmoke.apk')
    Get-Item LocalAgentUiSmoke.apk | Select-Object FullName,Length
} finally {Pop-Location}
