[CmdletBinding()]
param(
    [string] $JavaHome = 'C:/Program Files/Java/jdk-21',
    [string] $OutputDirectory = (Join-Path $PSScriptRoot '../out/local-agent-pdf-tests')
)
$ErrorActionPreference = 'Stop'
$OutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
$source = Join-Path $PSScriptRoot '../src/local/ai/anywhere/LocalAgentPdfPolicy.java'
& (Join-Path $JavaHome 'bin/javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d $OutputDirectory $source (Join-Path $PSScriptRoot 'LocalAgentPdfPolicyTest.java')
if ($LASTEXITCODE -ne 0) { throw 'PDF policy test compilation failed.' }
& (Join-Path $JavaHome 'bin/java.exe') -cp $OutputDirectory local.ai.anywhere.LocalAgentPdfPolicyTest (Join-Path $OutputDirectory 'fixtures')
if ($LASTEXITCODE -ne 0) { throw 'PDF policy tests failed.' }
