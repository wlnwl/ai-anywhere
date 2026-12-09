param(
    [string]$JavaHome='C:\Program Files\Java\jdk-21',
    [string]$AndroidJar="$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar",
    [string]$JsonJar=(Join-Path $PSScriptRoot 'out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar')
)
$ErrorActionPreference='Stop'
$output=Join-Path $PSScriptRoot 'out/mini-record-tests'
New-Item -ItemType Directory -Force $output | Out-Null
$zxing=Join-Path $PSScriptRoot 'libs/zxing-core-3.5.3.jar'
$sources=@(Get-ChildItem (Join-Path $PSScriptRoot 'src/local/ai/anywhere/*.java') | ForEach-Object {$_.FullName})
$sources+=Join-Path $PSScriptRoot 'tests/MiniAppScheduledRecordsTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalWorkspacesTest.java'
& "$JavaHome/bin/javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$JsonJar;$AndroidJar;$zxing" -d $output @sources
if($LASTEXITCODE -ne 0){throw 'Mini-app Android source compilation failed.'}
& "$JavaHome/bin/java.exe" "-Djava.io.tmpdir=$output" -cp "$output;$JsonJar;$AndroidJar;$zxing" local.ai.anywhere.MiniAppScheduledRecordsTest
if($LASTEXITCODE -ne 0){throw 'Scheduled mini-app record checks failed.'}
& "$JavaHome/bin/java.exe" "-Djava.io.tmpdir=$output" -cp "$output;$JsonJar;$AndroidJar;$zxing" local.ai.anywhere.LocalWorkspacesTest
if($LASTEXITCODE -ne 0){throw 'Existing local workspace checks failed.'}
