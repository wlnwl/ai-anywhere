param(
    [string]$JavaHome='C:\Program Files\Java\jdk-21',
    [string]$AndroidJar="$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar",
    [string]$JsonJar=(Join-Path $PSScriptRoot 'out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar')
)
$ErrorActionPreference='Stop'
if((Get-FileHash -LiteralPath $JsonJar -Algorithm SHA256).Hash -ne 'DFB7BAE2F404CFE0B72B4D23944698CB716B7665171812A0A4D0F5926C0FAC79'){throw 'Test JSON dependency checksum mismatch.'}
$taskOutput=Join-Path $PSScriptRoot 'out/native-media-tests'
New-Item -ItemType Directory -Force $taskOutput | Out-Null
$taskZxing=Join-Path $PSScriptRoot 'libs/zxing-core-3.5.3.jar'
$taskSources=@(Get-ChildItem (Join-Path $PSScriptRoot 'src/local/ai/anywhere/*.java') | ForEach-Object {$_.FullName})
$taskSources+=Join-Path $PSScriptRoot 'tests/NativeMediaWorkspaceTest.java'
$taskSources+=Join-Path $PSScriptRoot 'tests/NativeChatActionsTest.java'
& "$JavaHome/bin/javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$JsonJar;$AndroidJar;$taskZxing" -d $taskOutput @taskSources
if($LASTEXITCODE -ne 0){throw 'Native media compilation failed.'}
& "$JavaHome/bin/java.exe" -cp "$taskOutput;$JsonJar;$AndroidJar;$taskZxing" local.ai.anywhere.NativeMediaWorkspaceTest (Join-Path $taskOutput 'screenshot-table-sample.xlsx')
if($LASTEXITCODE -ne 0){throw 'Native media tests failed.'}

& "$JavaHome/bin/java.exe" -cp "$taskOutput;$JsonJar;$AndroidJar;$taskZxing" local.ai.anywhere.NativeChatActionsTest
if($LASTEXITCODE -ne 0){throw 'Native chat actions failed.'}
