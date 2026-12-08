[CmdletBinding()]
param(
    [string] $JavaHome = 'C:/Program Files/Java/jdk-21',
    [Parameter(Mandatory)] [string] $JsonJar,
    [string] $OutputDirectory = (Join-Path $PSScriptRoot '../out/local-agent-skills-tests'),
    [string] $KnowledgeAssets = (Join-Path $PSScriptRoot '../assets')
)
$ErrorActionPreference = 'Stop'
$JsonJar = (Resolve-Path -LiteralPath $JsonJar).Path
$OutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
$source = Join-Path $PSScriptRoot '../src/local/ai/anywhere/LocalAgentSkills.java'
$test = Join-Path $PSScriptRoot 'LocalAgentSkillsTest.java'
$bundledTest = Join-Path $PSScriptRoot 'LocalAgentBundledSkillsTest.java'
& (Join-Path $JavaHome 'bin/javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp $JsonJar -d $OutputDirectory $source $test $bundledTest
if ($LASTEXITCODE -ne 0) { throw 'Local agent skills test compilation failed.' }
& (Join-Path $JavaHome 'bin/java.exe') "-Djava.io.tmpdir=$OutputDirectory" -cp "$OutputDirectory;$JsonJar" local.ai.anywhere.LocalAgentSkillsTest
if ($LASTEXITCODE -ne 0) { throw 'Local agent skills tests failed.' }
& (Join-Path $JavaHome 'bin/java.exe') "-Djava.io.tmpdir=$OutputDirectory" -cp "$OutputDirectory;$JsonJar" local.ai.anywhere.LocalAgentBundledSkillsTest $KnowledgeAssets
if ($LASTEXITCODE -ne 0) { throw 'Packaged local agent references failed validation.' }
