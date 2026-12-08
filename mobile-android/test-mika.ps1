param([string]$JavaHome = 'C:\Program Files\Java\jdk-21')
$ErrorActionPreference = 'Stop'
$testOutput = Join-Path $PSScriptRoot 'out/mika-api-tests'
New-Item -ItemType Directory -Force $testOutput | Out-Null
& (Join-Path $JavaHome 'bin/javac.exe') -encoding UTF-8 -d $testOutput (Join-Path $PSScriptRoot 'src/local/ai/anywhere/MikaTaskApi.java') (Join-Path $PSScriptRoot 'tests/MikaTaskApiTest.java')
if ($LASTEXITCODE -ne 0) { throw 'Mika API test compilation failed.' }
& (Join-Path $JavaHome 'bin/java.exe') -cp $testOutput local.ai.anywhere.MikaTaskApiTest
if ($LASTEXITCODE -ne 0) { throw 'Mika API HTTP tests failed.' }
& node (Join-Path $PSScriptRoot 'tests/mika-new-session-routing.mjs') $JavaHome
if ($LASTEXITCODE -ne 0) { throw 'Mika new-session routing tests failed.' }
