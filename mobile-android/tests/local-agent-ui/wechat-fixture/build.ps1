param(
    [Parameter(Mandatory)][string]$SigningKey,
    [ValidateSet('wechat','qq','generic')][string]$Target='wechat',
    [string]$Sdk="$env:LOCALAPPDATA/Android/Sdk",
    [string]$Jdk='C:/Program Files/Java/jdk-21'
)
$ErrorActionPreference='Stop'
$env:JAVA_HOME=$Jdk
$tools=Join-Path $Sdk 'build-tools/35.0.0'
$android=Join-Path $Sdk 'platforms/android-35/android.jar'
$packages=@{wechat='com.tencent.mm';qq='com.tencent.mobileqq';generic='local.ai.anywhere.syntheticmessenger'}
$output=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot "../../../out/$Target-fixture"))
$classes=Join-Path $output 'classes'
New-Item -ItemType Directory -Force $classes | Out-Null
function Checked([string]$Command,[string[]]$Arguments){& $Command @Arguments;if($LASTEXITCODE -ne 0){throw 'Synthetic WeChat fixture build failed.'}}
Push-Location $output
try {
    $sources=@(Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.java' -File|ForEach-Object FullName)
    Checked "$Jdk/bin/javac.exe" (@('--release','8','-encoding','UTF-8','-classpath',$android,'-d',$classes)+$sources)
    Checked "$Jdk/bin/jar.exe" @('cf','classes.jar','-C',$classes,'.')
    Checked "$tools/d8.bat" @('--release','--lib',$android,'--min-api','26','--output',$output,'classes.jar')
    $manifest=(Get-Content (Join-Path $PSScriptRoot 'AndroidManifest.xml') -Raw).Replace('com.tencent.mm',$packages[$Target]).Replace('AI Anywhere 合成微信验收夹具',"AI Anywhere synthetic $Target QA")
    [IO.File]::WriteAllText((Join-Path $output 'AndroidManifest.xml'),$manifest,[Text.UTF8Encoding]::new($false))
    Checked "$tools/aapt.exe" @('package','-f','-M',(Join-Path $output 'AndroidManifest.xml'),'-I',$android,'-F','unsigned.apk')
    Checked "$tools/aapt.exe" @('add','unsigned.apk','classes.dex')
    Checked "$tools/zipalign.exe" @('-f','4','unsigned.apk','aligned.apk')
    Checked "$tools/apksigner.bat" @('sign','--ks',$SigningKey,'--ks-pass','pass:android','--out','SyntheticWechatFixture.apk','aligned.apk')
    Checked "$tools/apksigner.bat" @('verify','--print-certs','SyntheticWechatFixture.apk')
    Get-FileHash SyntheticWechatFixture.apk -Algorithm SHA256
} finally {Pop-Location}
