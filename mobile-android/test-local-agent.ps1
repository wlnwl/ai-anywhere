[CmdletBinding()]
param(
    [string]$JavaHome = 'C:\Program Files\Java\jdk-21',
    [string]$AndroidJar = "$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar"
)
$ErrorActionPreference = 'Stop'
$testOutput = Join-Path $PSScriptRoot 'out/local-agent-tests'
New-Item -ItemType Directory -Force -Path $testOutput | Out-Null
# JVM-only Android-compatible org.json; the production APK uses the platform implementation.
$jsonJar = Join-Path $testOutput 'android-json-0.0.20131108.vaadin1.jar'
$jsonSha256 = 'DFB7BAE2F404CFE0B72B4D23944698CB716B7665171812A0A4D0F5926C0FAC79'
if (!(Test-Path -LiteralPath $jsonJar)) {
    & curl.exe --fail --location --connect-timeout 15 --max-time 60 --output $jsonJar 'https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar'
    if ($LASTEXITCODE -ne 0) { throw 'Could not download test-only Android JSON library.' }
}
if ((Get-FileHash -LiteralPath $jsonJar -Algorithm SHA256).Hash -ne $jsonSha256) { throw 'Test JSON library checksum mismatch.' }
$sources = @(
    'src/local/ai/anywhere/LocalAgentRunner.java', 'src/local/ai/anywhere/LocalAgentCredentials.java',
    'src/local/ai/anywhere/LocalAgentImage.java', 'src/local/ai/anywhere/LocalAgentToolCatalog.java',
    'tests/LocalAgentRunnerTest.java', 'tests/LocalAgentCredentialsTest.java', 'tests/LocalAgentImageTest.java',
    'tests/LocalAgentToolCatalogTest.java'
) | ForEach-Object { Join-Path $PSScriptRoot $_ }
& (Join-Path $JavaHome 'bin/javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$jsonJar;$AndroidJar" -d $testOutput @sources
if ($LASTEXITCODE -ne 0) { throw 'Local Agent test compilation failed.' }
foreach ($test in @('LocalAgentRunnerTest', 'LocalAgentCredentialsTest', 'LocalAgentImageTest', 'LocalAgentToolCatalogTest')) {
    & (Join-Path $JavaHome 'bin/java.exe') -cp "$testOutput;$jsonJar;$AndroidJar" "local.ai.anywhere.$test"
    if ($LASTEXITCODE -ne 0) { throw "$test failed." }
}
