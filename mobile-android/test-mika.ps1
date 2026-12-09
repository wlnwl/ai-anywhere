param(
    [string]$JavaHome = 'C:\Program Files\Java\jdk-21',
    [string]$JsonJar = (Join-Path $PSScriptRoot 'out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar')
)
$ErrorActionPreference = 'Stop'
if (!(Test-Path -LiteralPath $JsonJar)) {
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $JsonJar) | Out-Null
    & curl.exe --fail --location --connect-timeout 15 --max-time 60 --output $JsonJar 'https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar'
    if ($LASTEXITCODE -ne 0) { throw 'Could not download test-only Android JSON library.' }
}
if ((Get-FileHash -LiteralPath $JsonJar -Algorithm SHA256).Hash -ne 'DFB7BAE2F404CFE0B72B4D23944698CB716B7665171812A0A4D0F5926C0FAC79') { throw 'Test JSON dependency checksum mismatch.' }
$testOutput = Join-Path $PSScriptRoot 'out/mika-api-tests'
New-Item -ItemType Directory -Force $testOutput | Out-Null
& (Join-Path $JavaHome 'bin/javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp $JsonJar -d $testOutput (Join-Path $PSScriptRoot 'src/local/ai/anywhere/MikaTaskApi.java') (Join-Path $PSScriptRoot 'src/local/ai/anywhere/MikaTaskHistory.java') (Join-Path $PSScriptRoot 'tests/MikaTaskApiTest.java') (Join-Path $PSScriptRoot 'tests/MikaTaskHistoryTest.java')
if ($LASTEXITCODE -ne 0) { throw 'Mika API test compilation failed.' }
& (Join-Path $JavaHome 'bin/java.exe') -cp "$testOutput;$JsonJar" local.ai.anywhere.MikaTaskApiTest
if ($LASTEXITCODE -ne 0) { throw 'Mika API HTTP tests failed.' }
& (Join-Path $JavaHome 'bin/java.exe') -cp "$testOutput;$JsonJar" local.ai.anywhere.MikaTaskHistoryTest
if ($LASTEXITCODE -ne 0) { throw 'Mika task history data tests failed.' }
& node (Join-Path $PSScriptRoot 'tests/mika-new-session-routing.mjs') $JavaHome
if ($LASTEXITCODE -ne 0) { throw 'Mika new-session routing tests failed.' }
