[CmdletBinding()]
param(
    [string]$JavaHome = 'C:\Program Files\Java\jdk-21',
    [string]$AndroidJar = "$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar",
    [ValidateRange(0, 16)][int]$StressWorkers = 0,
    [ValidateRange(1, 1000)][int]$StressIterations = 20
)
$ErrorActionPreference = 'Stop'
$testOutput = Join-Path $PSScriptRoot 'out/local-agent-tests'
New-Item -ItemType Directory -Force -Path $testOutput | Out-Null
$temporary = Join-Path $testOutput ('temporary-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $temporary | Out-Null
# JVM-only Android-compatible org.json; the production APK uses the platform implementation.
$jsonJar = Join-Path $testOutput 'android-json-0.0.20131108.vaadin1.jar'
$jsonSha256 = 'DFB7BAE2F404CFE0B72B4D23944698CB716B7665171812A0A4D0F5926C0FAC79'
if (!(Test-Path -LiteralPath $jsonJar)) {
    & curl.exe --fail --location --connect-timeout 15 --max-time 60 --output $jsonJar 'https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar'
    if ($LASTEXITCODE -ne 0) { throw 'Could not download test-only Android JSON library.' }
}
if ((Get-FileHash -LiteralPath $jsonJar -Algorithm SHA256).Hash -ne $jsonSha256) { throw 'Test JSON library checksum mismatch.' }
$sources = @(
    'src/local/ai/anywhere/PhonePerformanceTrend.java', 'tests/PhonePerformanceTrendTest.java',
    'src/local/ai/anywhere/DiagnosticCapture.java', 'tests/DiagnosticCaptureTest.java',
    'src/local/ai/anywhere/PhoneChatDiagnostics.java', 'tests/PhoneChatDiagnosticsTest.java', 'src/local/ai/anywhere/PhoneNetworkStatus.java', 'src/local/ai/anywhere/LocalShell.java',
    'src/local/ai/anywhere/PhoneClockSpec.java', 'src/local/ai/anywhere/MikaClockRequest.java', 'src/local/ai/anywhere/MikaTaskApi.java', 'tests/MikaClockRequestTest.java',
    'src/local/ai/anywhere/MikaTaskHistory.java', 'src/local/ai/anywhere/MikaTaskQuery.java', 'src/local/ai/anywhere/MikaTaskTurn.java',
    'src/local/ai/anywhere/MikaTaskConsent.java', 'src/local/ai/anywhere/MikaTaskScope.java', 'tests/MikaTaskToolsTest.java',
    'src/local/ai/anywhere/LocalAgentRunner.java', 'src/local/ai/anywhere/LocalAgentCredentials.java',
    'src/local/ai/anywhere/LocalAgentImage.java', 'src/local/ai/anywhere/LocalAgentAttachment.java', 'src/local/ai/anywhere/LocalAgentToolCatalog.java', 'src/local/ai/anywhere/LocalAgentSystemScreen.java',
    'src/local/ai/anywhere/LocalAgentOrganizer.java', 'src/local/ai/anywhere/LocalAgentAlarmOptions.java',
    'src/local/ai/anywhere/LocalAgentCheckpoint.java',
    'src/local/ai/anywhere/LocalAgentTaskCenter.java',
    'src/local/ai/anywhere/LocalAgentQueue.java',
    'src/local/ai/anywhere/LocalAgentContext.java',
    'src/local/ai/anywhere/LocalAgentHistoryRead.java', 'tests/LocalAgentHistoryReadTest.java',
    'src/local/ai/anywhere/LocalAgentTokenUsage.java', 'tests/LocalAgentTokenUsageTest.java',
    'src/local/ai/anywhere/LocalAgentModelCatalog.java', 'tests/LocalAgentModelCatalogTest.java',
    'src/local/ai/anywhere/LocalAgentModelProbe.java', 'src/local/ai/anywhere/LocalAgentUsageLedger.java', 'tests/LocalAgentModelProbeTest.java',
    'tests/LocalAgentRunnerTest.java', 'tests/LocalAgentCredentialsTest.java', 'tests/LocalAgentImageTest.java',
    'tests/LocalAgentToolCatalogTest.java', 'tests/LocalAgentCheckpointTest.java', 'tests/LocalAgentTaskCenterTest.java', 'tests/LocalAgentQueueTest.java', 'tests/LocalAgentContextTest.java'
) | ForEach-Object { Join-Path $PSScriptRoot $_ }
& (Join-Path $JavaHome 'bin/javac.exe') -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath (Join-Path $PSScriptRoot "src") -classpath "$jsonJar;$AndroidJar;$PSScriptRoot/libs/zxing-core-3.5.3.jar" -d $testOutput @sources
if ($LASTEXITCODE -ne 0) { throw 'Local Agent test compilation failed.' }
foreach ($test in @('PhonePerformanceTrendTest', 'DiagnosticCaptureTest', 'PhoneChatDiagnosticsTest', 'MikaClockRequestTest', 'MikaTaskToolsTest', 'LocalAgentRunnerTest', 'LocalAgentCredentialsTest', 'LocalAgentImageTest', 'LocalAgentToolCatalogTest', 'LocalAgentCheckpointTest', 'LocalAgentTaskCenterTest', 'LocalAgentQueueTest', 'LocalAgentContextTest', 'LocalAgentHistoryReadTest', 'LocalAgentTokenUsageTest', 'LocalAgentModelCatalogTest', 'LocalAgentModelProbeTest')) {
    & (Join-Path $JavaHome 'bin/java.exe') "-Djava.io.tmpdir=$temporary" -cp "$testOutput;$jsonJar;$AndroidJar" "local.ai.anywhere.$test"
    if ($LASTEXITCODE -ne 0) { throw "$test failed." }
}
if ($StressWorkers -gt 0) {
    $workers = @()
    for ($worker = 1; $worker -le $StressWorkers; $worker++) {
        $stdout = Join-Path $testOutput "cancellation-stress-$worker.log"
        $stderr = Join-Path $testOutput "cancellation-stress-$worker.err"
        $workerTemporary = Join-Path $temporary "worker-$worker"
        New-Item -ItemType Directory -Force -Path $workerTemporary | Out-Null
        $process = Start-Process -FilePath (Join-Path $JavaHome 'bin/java.exe') -WindowStyle Hidden -PassThru `
            -ArgumentList @(('"-Djava.io.tmpdir={0}"' -f $workerTemporary), '-cp', ('"{0};{1};{2}"' -f $testOutput, $jsonJar, $AndroidJar), 'local.ai.anywhere.LocalAgentRunnerTest', '--cancellation-stress', "$StressIterations") `
            -RedirectStandardOutput $stdout -RedirectStandardError $stderr
        $workers += [pscustomobject]@{ Process = $process; Output = $stdout; Error = $stderr }
    }
    $failed = $false
    foreach ($worker in $workers) {
        while (!$worker.Process.WaitForExit(1000)) { }
        $worker.Process.Refresh()
        Get-Content -LiteralPath $worker.Output
        if ($worker.Process.ExitCode -ne 0) { Get-Content -LiteralPath $worker.Error; $failed = $true }
    }
    if ($failed) { throw 'Concurrent cancellation stress failed; see out/local-agent-tests/cancellation-stress-*.log/.err.' }
    Write-Host "Concurrent cancellation stress passed: $StressWorkers JVM workers x $StressIterations iterations."
}
