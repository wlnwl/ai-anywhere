# Explicit device, no auto-selection. This script cannot install, clear or instrument the production app.
param(
    [Parameter(Mandatory)][string]$Serial,
    [ValidateSet('long','keyboard','attachment','bubbles','settings','sheet','files','picker')]
    [string[]]$Cases=@('long','keyboard','attachment','bubbles','settings','sheet','files'),
    [string]$Artifacts=(Join-Path $PSScriptRoot '../../../out/device-qa/reports'),
    [string]$Sdk="$env:LOCALAPPDATA\Android\Sdk"
)
$ErrorActionPreference='Stop'
$adb=Join-Path $Sdk 'platform-tools/adb.exe'
$target='local.ai.anywhere.deviceqa'
$runner="$target.runner"
$output=(Resolve-Path -LiteralPath "$PSScriptRoot/../../../out/device-qa").Path
function Invoke-DeviceAdb {
    & $adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw 'Android device command failed' }
}
function Confirm-DeviceBuild([string]$Id, [string]$Apk) {
    $base=[string](Invoke-DeviceAdb shell pm path $Id)
    if ($base -notmatch '^package:(/data/app/[\w.=+~/-]+/base\.apk)$') { throw "Missing QA package $Id" }
    $hash=((Invoke-DeviceAdb shell sha256sum $Matches[1]) -split '\s+')[0]
    if ($hash -ne (Get-FileHash -LiteralPath $Apk).Hash) { throw "Installed $Id differs from the local QA build" }
}
Confirm-DeviceBuild $target "$output/DeviceTarget.apk"
Confirm-DeviceBuild $runner "$output/runner/LocalAgentUiSmoke.apk"
$dir=(New-Item -Type Directory -Path $Artifacts -Force).FullName
foreach ($case in $Cases) {
    $class='SendFlightSmoke'
    $flags=switch ($case) {
        'attachment' { '-e','keyboardOnly','true','-e','attachmentOnly','true' }
        'sheet' { '-e','sheetsOnly','true' }
        { $_ -in 'files','picker','settings' } { $class='LocalAgentModelRolesSmoke'; '-e','roles',$case }
        default { '-e',($case+'Only'),'true' }
    }
    # A denied background launch can leave am instrument waiting indefinitely on MIUI.
    # Bound the wait on the device, preserving the result and the failure status.
    $lines=Invoke-DeviceAdb shell timeout -k 5 120 am instrument -w -r @flags "$runner/local.ai.anywhere.qa.$class"
    $lines | Set-Content -LiteralPath "$dir/$case.log" -Encoding utf8
    if ($lines -notcontains 'INSTRUMENTATION_CODE: -1' -or !($lines -match '^INSTRUMENTATION_RESULT: (ok=true|result=PASS)')) {
        throw "Device case $case failed. Inspect $dir/$case.log"
    }
    $screens=switch ($case) {
        'long' { 'older-anchored','older-first' }
        'keyboard' { 'keyboard-open','keyboard-closed' }
        'attachment' { 'attachment-tight','attachment-normal' }
        'bubbles' { 'bubbles','bubbles-long','reading' }
        'settings' { 'model-settings' }
        'sheet' { 'connection-settings' }
        default { 'image-preview','pdf-preview','files-received' }
    }
    foreach ($name in $screens) {
        $null=Invoke-DeviceAdb pull "/sdcard/Android/data/$target/files/send-flight-qa/$name.png" "$dir/$case-$name.png" 2>&1
    }
    Write-Output "$case passed"
}
