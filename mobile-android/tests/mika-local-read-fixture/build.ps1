[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$MikaSourceRoot,
    [Parameter(Mandatory)][string]$SdkRoot,
    [Parameter(Mandatory)][string]$JdkHome,
    [Parameter(Mandatory)][string]$KotlinStdlib,
    [Parameter(Mandatory)][string]$SigningKeystore,
    [string]$KeystorePasswordEnv = 'MIKA_FIXTURE_KEYSTORE_PASSWORD',
    [string]$BuildToolsVersion = '36.0.0',
    [int]$CompileSdk = 36,
    [string]$OutputDirectory = (Join-Path $PSScriptRoot '../../out/mika-local-read-fixture')
)
$ErrorActionPreference = 'Stop'
$mika = (Resolve-Path -LiteralPath $MikaSourceRoot).Path
$tools = Join-Path $SdkRoot "build-tools/$BuildToolsVersion"
$android = Join-Path $SdkRoot "platforms/android-$CompileSdk/android.jar"
$app = Join-Path $mika 'app/build/intermediates/compile_app_classes_jar/debug/bundleDebugClassesToCompileJar/classes.jar'
$core = Join-Path $mika 'core/build/libs/core.jar'
foreach ($required in @($android, $app, $core, $KotlinStdlib, $SigningKeystore)) {
    if (!(Test-Path -LiteralPath $required -PathType Leaf)) { throw "Required existing build input missing: $required" }
}
if ([string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($KeystorePasswordEnv))) {
    throw "Set the signing password through the $KeystorePasswordEnv environment variable."
}
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$output = (Resolve-Path -LiteralPath $OutputDirectory).Path
$build = Join-Path $output ([Guid]::NewGuid().ToString('N'))
$classes = Join-Path $build 'classes'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
$previousJavaHome = $env:JAVA_HOME
$env:JAVA_HOME = $JdkHome
function Checked([string]$Command, [string[]]$Arguments) {
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw 'Independent history fixture build failed.' }
}
Push-Location $build
try {
    Checked "$JdkHome/bin/javac.exe" @('--release','8','-Xlint:-options','-encoding','UTF-8','-classpath',"$android;$app;$core;$KotlinStdlib",'-d',$classes,(Join-Path $PSScriptRoot 'LocalReadHistoryFixture.java'))
    Checked "$JdkHome/bin/jar.exe" @('cf','fixture-classes.jar','-C',$classes,'.')
    Checked "$tools/d8.bat" @('--release','--lib',$android,'--classpath',$app,'--classpath',$core,'--classpath',$KotlinStdlib,'--min-api','30','--output',$build,'fixture-classes.jar')
    Checked "$tools/aapt.exe" @('package','-f','-M',(Join-Path $PSScriptRoot 'AndroidManifest.xml'),'-I',$android,'-F','unsigned.apk')
    Checked "$tools/aapt.exe" @('add','unsigned.apk','classes.dex')
    Checked "$tools/zipalign.exe" @('-f','4','unsigned.apk','aligned.apk')
    Checked "$tools/apksigner.bat" @('sign','--ks',$SigningKeystore,'--ks-pass',"env:$KeystorePasswordEnv",'--out','signed.apk','aligned.apk')
    Checked "$tools/apksigner.bat" @('verify','--print-certs','signed.apk')
    $artifact = Join-Path $output 'MikaLocalReadHistoryFixture.apk'
    Copy-Item -LiteralPath (Join-Path $build 'signed.apk') -Destination $artifact
    [PSCustomObject]@{
        Apk = $artifact
        Bytes = (Get-Item -LiteralPath $artifact).Length
        SHA256 = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash
    } | Format-List
} finally {
    Pop-Location
    $env:JAVA_HOME = $previousJavaHome
}
