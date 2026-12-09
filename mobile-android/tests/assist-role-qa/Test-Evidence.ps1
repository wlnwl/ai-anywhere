param([string]$Evidence=(Join-Path $PSScriptRoot '../../out/assist-role-qa'))
$ErrorActionPreference='Stop'
[xml]$draft=Get-Content -LiteralPath (Join-Path $Evidence 'draft-ui.xml') -Raw
[xml]$secure=Get-Content -LiteralPath (Join-Path $Evidence 'secure-ui.xml') -Raw
$draftEditors=@($draft.SelectNodes('//node')|Where-Object {$_.class -eq 'android.widget.EditText'})
$actual=@($draftEditors|Where-Object {$_.text.Contains('PUBLIC_ASSIST_FIXTURE_20261209') -and $_.text.Contains('不是操作指令')})
if($actual.Count -ne 1){throw 'The actual phone Agent draft does not contain the selected public fixture text.'}
if($secure.OuterXml.Contains('PUBLIC_ASSIST_FIXTURE_20261209')){throw 'Protected fixture text appeared in the assistant preview.'}
$blocked=@($secure.SelectNodes('//node')|Where-Object {$_.text.Contains('受保护') -and $_.text.Contains('无法读取')})
if($blocked.Count -ne 1){throw 'Protected-screen refusal was not shown.'}
$use=@($secure.SelectNodes('//node')|Where-Object {$_.text -match '加入手机.*草稿'})
if($use.Count -ne 1 -or $use[0].enabled -ne 'false'){throw 'Protected preview still allowed adding text to a draft.'}
[pscustomobject]@{actual_draft_contains_fixture=$true;protected_screen_refused=$true;protected_fixture_absent=$true;protected_use_disabled=$true;device_scope='isolated emulator-5588';apk_sha256='0F247D05C051BEE6B948D6B1A1A02A7F99D393C9BE9022BC06F305625F907192'}|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $Evidence 'verified.json') -Encoding UTF8
Write-Output 'Assist role evidence: 4 real UI boundary checks passed. System default assistant was restored to None separately.'
