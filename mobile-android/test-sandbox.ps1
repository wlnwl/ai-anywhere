param([switch]$SkipPrepare,[switch]$SkipBrowser,[string]$Browser='')
$ErrorActionPreference='Stop'
$taskOut=Join-Path $PSScriptRoot 'out/sandbox-prep'
New-Item -ItemType Directory -Force $taskOut | Out-Null
if(-not $SkipPrepare){
    & python (Join-Path $PSScriptRoot 'prepare-sandbox.py')
    if($LASTEXITCODE -ne 0){throw 'Sandbox asset preparation failed.'}
}
& node (Join-Path $PSScriptRoot 'tests/sandbox-compat.cjs') 2>&1 | Tee-Object (Join-Path $taskOut 'compat-binary.log')
if($LASTEXITCODE -ne 0){throw 'Legacy WebAssembly encoding checks failed.'}
& node (Join-Path $PSScriptRoot 'tests/sandbox-runtime.cjs') 2>&1 | Tee-Object (Join-Path $taskOut 'runtime-test.log')
if($LASTEXITCODE -ne 0){throw 'Real guest runtime checks failed.'}
if(-not $SkipBrowser){
    $taskPreviousBrowser=$env:SANDBOX_TEST_BROWSER
    try{
        if($Browser){$env:SANDBOX_TEST_BROWSER=$Browser}
        & node (Join-Path $PSScriptRoot 'tests/sandbox-browser.cjs') 2>&1 | Tee-Object (Join-Path $taskOut 'browser-test.log')
        if($LASTEXITCODE -ne 0){throw 'Browser guest and persistence checks failed.'}
    }finally{$env:SANDBOX_TEST_BROWSER=$taskPreviousBrowser}
}
