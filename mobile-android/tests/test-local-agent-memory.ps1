[CmdletBinding()]
param(
    [string] $JavaHome = 'C:/Program Files/Java/jdk-21',
    [Parameter(Mandatory)] [string] $JsonJar,
    [string] $AndroidJar = 'E:/Android/SDK/platforms/android-35/android.jar',
    [string] $OutputDirectory = (Join-Path $PSScriptRoot '../out/local-agent-memory-tests')
)
$ErrorActionPreference = 'Stop'
$JsonJar = (Resolve-Path -LiteralPath $JsonJar).Path
$AndroidJar = (Resolve-Path -LiteralPath $AndroidJar).Path
$OutputDirectory = [IO.Path]::GetFullPath($OutputDirectory)
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
$source = Join-Path $PSScriptRoot '../src/local/ai/anywhere'
& (Join-Path $JavaHome 'bin/javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "$JsonJar;$AndroidJar" -d $OutputDirectory (Join-Path $source 'LocalAgentMemory.java') (Join-Path $source 'LocalAgentMemoryCipher.java') (Join-Path $PSScriptRoot 'LocalAgentMemoryTest.java')
if ($LASTEXITCODE -ne 0) { throw 'Private memory test compilation failed.' }
& (Join-Path $JavaHome 'bin/java.exe') "-Djava.io.tmpdir=$OutputDirectory" -cp "$OutputDirectory;$JsonJar;$AndroidJar" local.ai.anywhere.LocalAgentMemoryTest
if ($LASTEXITCODE -ne 0) { throw 'Private memory tests failed.' }
