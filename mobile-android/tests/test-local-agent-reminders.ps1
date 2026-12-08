[CmdletBinding()]
param(
    [string] $JavaHome = 'C:/Program Files/Java/jdk-21',
    [string] $JsonJar = (Join-Path $PSScriptRoot '../out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar'),
    [string] $AndroidJar = 'E:/Android/SDK/platforms/android-35/android.jar',
    [string] $AppClasses = (Join-Path $PSScriptRoot '../out/classes'),
    [string] $OutputDirectory = (Join-Path $PSScriptRoot '../out/local-agent-recurring-tests')
)
$ErrorActionPreference = 'Stop'
$JsonJar = (Resolve-Path -LiteralPath $JsonJar).Path
$AndroidJar = (Resolve-Path -LiteralPath $AndroidJar).Path
$OutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
$source = Join-Path $PSScriptRoot '../src/local/ai/anywhere'
$sources = @('LocalAgentReminderPlan.java','LocalAgentReminderLedger.java','LocalAgentReminderActions.java','LocalAgentReminders.java','LocalAgentReminderUi.java') | ForEach-Object { Join-Path $source $_ }
& (Join-Path $JavaHome 'bin/javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "$JsonJar;$AndroidJar;$AppClasses" -d $OutputDirectory @sources (Join-Path $PSScriptRoot 'LocalAgentRecurringReminderTest.java')
if ($LASTEXITCODE -ne 0) { throw 'Recurring reminder test compilation failed. Build app classes first or pass -AppClasses.' }
& (Join-Path $JavaHome 'bin/java.exe') -cp "$OutputDirectory;$JsonJar;$AndroidJar;$AppClasses" local.ai.anywhere.LocalAgentRecurringReminderTest
if ($LASTEXITCODE -ne 0) { throw 'Recurring reminder tests failed.' }
