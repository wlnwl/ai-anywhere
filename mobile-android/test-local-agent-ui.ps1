param(
    [string]$JavaHome='C:\Program Files\Java\jdk-21',
    [string]$AndroidJar="$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar",
    [string]$JsonJar=(Join-Path $PSScriptRoot 'out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar')
)
$ErrorActionPreference='Stop'
if(!(Test-Path -LiteralPath $JsonJar)){throw 'Run test-local-agent.ps1 once to obtain the verified test JSON dependency, or pass -JsonJar.'}
if((Get-FileHash -LiteralPath $JsonJar -Algorithm SHA256).Hash -ne 'DFB7BAE2F404CFE0B72B4D23944698CB716B7665171812A0A4D0F5926C0FAC79'){throw 'Test JSON dependency checksum mismatch.'}
$output=Join-Path $PSScriptRoot 'out/local-agent-ui-tests'
New-Item -ItemType Directory -Force $output | Out-Null
$zxing=Join-Path $PSScriptRoot 'libs/zxing-core-3.5.3.jar'
$sources=@(Get-ChildItem (Join-Path $PSScriptRoot 'src/local/ai/anywhere/*.java') | ForEach-Object {$_.FullName})
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentUiHistoryTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentModelEditorTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentLifecycleTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentFolderSearchTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentUsageLedgerTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentCalendarTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentAppsTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentPhoneTaskTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/WechatMessageRequestTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/PhoneMessageRequestTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/PhoneWebSearchTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/CurrentChatAppResolverTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/WechatMessageAccessibilityServiceTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/ChatMessageAccessibilityServiceTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentReadinessTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentFileShareTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentTextPreviewTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentDocumentTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/PhoneNetworkStatusTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/PhoneChatDiagnosticsTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentNetworkUiTest.java'
$sources+=Join-Path $PSScriptRoot 'tests/LocalAgentMikaUiTest.java'
& "$JavaHome/bin/javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$JsonJar;$AndroidJar;$zxing" -d $output @sources
if($LASTEXITCODE -ne 0){throw 'Local Agent UI compilation failed.'}
foreach($test in @('LocalAgentUiHistoryTest','LocalAgentModelEditorTest','LocalAgentLifecycleTest','LocalAgentFolderSearchTest','LocalAgentUsageLedgerTest','LocalAgentCalendarTest','LocalAgentAppsTest','LocalAgentPhoneTaskTest','WechatMessageRequestTest','PhoneMessageRequestTest','PhoneWebSearchTest','CurrentChatAppResolverTest','WechatMessageAccessibilityServiceTest','ChatMessageAccessibilityServiceTest','LocalAgentReadinessTest','LocalAgentFileShareTest','LocalAgentTextPreviewTest','LocalAgentDocumentTest','PhoneNetworkStatusTest','PhoneChatDiagnosticsTest','LocalAgentNetworkUiTest','LocalAgentMikaUiTest')) {
    & "$JavaHome/bin/java.exe" -cp "$output;$JsonJar;$AndroidJar;$zxing" "local.ai.anywhere.$test"
    if($LASTEXITCODE -ne 0){throw "$test failed."}
}
