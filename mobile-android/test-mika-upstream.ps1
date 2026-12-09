[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$MikaCheckout,
    [string]$JsonJar = (Join-Path $PSScriptRoot 'out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar'),
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
$checkout = (Resolve-Path -LiteralPath $MikaCheckout).Path
$json = (Resolve-Path -LiteralPath $JsonJar).Path
if ((Get-FileHash -LiteralPath $json).Hash -ne 'DFB7BAE2F404CFE0B72B4D23944698CB716B7665171812A0A4D0F5926C0FAC79') {
    throw 'Expected the verified org.json library used by test-local-agent.ps1.'
}
$gradleArgs = @('-p', $checkout, '-I', (Join-Path $PSScriptRoot 'tests/mika-upstream-interop.init.gradle'),
    "-PaiAnywhereMobile=$PSScriptRoot", "-PaiAnywhereJson=$json", ':core:testAiAnywhereTaskInterop', '--console=plain')
if ($Offline) { $gradleArgs += '--offline' }
& (Join-Path $checkout 'gradlew.bat') @gradleArgs
if ($LASTEXITCODE -ne 0) { throw 'AI Anywhere / Mika HTTP compatibility test failed.' }
