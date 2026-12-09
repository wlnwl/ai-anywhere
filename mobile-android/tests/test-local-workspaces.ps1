param(
    [string]$JavaHome='C:/Program Files/Java/jdk-21',
    [string]$JsonJar=(Join-Path $PSScriptRoot '../out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar')
)
$ErrorActionPreference='Stop'
if((Get-FileHash -LiteralPath $JsonJar -Algorithm SHA256).Hash -ne 'DFB7BAE2F404CFE0B72B4D23944698CB716B7665171812A0A4D0F5926C0FAC79'){throw 'Verified test JSON dependency is required.'}
$output=Join-Path $PSScriptRoot '../out/local-workspaces-tests'
New-Item -ItemType Directory -Force -Path $output | Out-Null
$source=Join-Path $PSScriptRoot '../src/local/ai/anywhere'
$files=@('WorkspaceFiles.java','MiniAppsStore.java','MiniAppsRequest.java','PricePageReader.java','RoutineStore.java','AssistTextPolicy.java','AssistSummaryText.java') | ForEach-Object {Join-Path $source $_}
$files+=Join-Path $PSScriptRoot 'LocalWorkspacesTest.java'
$files+=Join-Path $PSScriptRoot 'PricePageTlsTest.java'
$files+=Join-Path $PSScriptRoot 'AssistSummaryTextTest.java'
& "$JavaHome/bin/javac.exe" --release 8 -encoding UTF-8 -cp $JsonJar -d $output @files
if($LASTEXITCODE -ne 0){throw 'Local workspace tests failed compilation.'}
& "$JavaHome/bin/java.exe" "-Djava.io.tmpdir=$output" -cp "$output;$JsonJar" local.ai.anywhere.LocalWorkspacesTest
if($LASTEXITCODE -ne 0){throw 'Local workspace tests failed.'}
& "$JavaHome/bin/java.exe" -cp "$output;$JsonJar" local.ai.anywhere.AssistSummaryTextTest
if($LASTEXITCODE -ne 0){throw 'Visible summary scope checks failed.'}
$fixtureKey=Join-Path $output 'price-tls-fixture.p12'
if(!(Test-Path -LiteralPath $fixtureKey)){
    & "$JavaHome/bin/keytool.exe" -genkeypair -alias price-fixture -keyalg RSA -keysize 2048 -validity 3650 -storetype PKCS12 -keystore $fixtureKey -storepass fixture-only -keypass fixture-only -dname 'CN=product.example.test' -ext 'SAN=dns:product.example.test' -noprompt
    if($LASTEXITCODE -ne 0){throw 'Could not create isolated TLS fixture key.'}
}
& "$JavaHome/bin/java.exe" -cp "$output;$JsonJar" local.ai.anywhere.PricePageTlsTest $fixtureKey
if($LASTEXITCODE -ne 0){throw 'Real TLS price transport checks failed.'}
