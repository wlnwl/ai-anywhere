param(
    [string]$JavaHome='C:\Program Files\Java\jdk-21',
    [string]$AndroidJar="$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar",
    [string]$JsonJar=(Join-Path $PSScriptRoot 'out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar')
)
$ErrorActionPreference='Stop'
$output=Join-Path $PSScriptRoot 'out/assist-research-tests'
New-Item -ItemType Directory -Force $output | Out-Null
$zxing=Join-Path $PSScriptRoot 'libs/zxing-core-3.5.3.jar'
$sources=@(Get-ChildItem (Join-Path $PSScriptRoot 'src/local/ai/anywhere/*.java') | ForEach-Object {$_.FullName})
$sources+=Join-Path $PSScriptRoot 'tests/AssistResearchTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/CommandLedgerTest.java'
& "$JavaHome/bin/javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$JsonJar;$AndroidJar;$zxing" -d $output @sources
if($LASTEXITCODE -ne 0){throw 'Assist and research Android source compilation failed.'}
& "$JavaHome/bin/java.exe" -cp "$output;$JsonJar;$AndroidJar;$zxing" local.ai.anywhere.AssistResearchTest
if($LASTEXITCODE -ne 0){throw 'Assist and research host checks failed.'}
& "$JavaHome/bin/java.exe" -cp "$output;$JsonJar;$AndroidJar;$zxing" local.ai.anywhere.CommandLedgerTest
if($LASTEXITCODE -ne 0){throw 'Global task and delivery center checks failed.'}
