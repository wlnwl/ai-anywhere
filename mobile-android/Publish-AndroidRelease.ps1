[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Repository,
    [Parameter(Mandatory)][string]$NotesFile,
    [string[]]$AdditionalAssets = @(),
    [string]$MirrorDirectory
)
$ErrorActionPreference = 'Stop'
if ($Repository -notmatch '^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$') { throw 'Expected a GitHub owner/repository.' }
$manifest = [xml](Get-Content -LiteralPath (Join-Path $PSScriptRoot 'AndroidManifest.xml') -Raw)
$version = $manifest.DocumentElement.GetAttribute('versionName', 'http://schemas.android.com/apk/res/android')
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid Android version.' }
$tag = "android-v$version"
$package = Get-Item -LiteralPath (Join-Path $PSScriptRoot "out/AIAnywhere-$version.apk")
$notes = Get-Item -LiteralPath $NotesFile
$commit = git -C $PSScriptRoot rev-parse HEAD
if ($LASTEXITCODE -ne 0) { throw 'Could not resolve checkout.' }
$releaseCommit = git -C $PSScriptRoot rev-parse --verify "refs/tags/$tag^{commit}"
if ($LASTEXITCODE -ne 0 -or $commit -ne $releaseCommit) { throw "Release checkout must match $tag." }
$remote = git -C $PSScriptRoot ls-remote --tags "https://github.com/$Repository.git" "refs/tags/$tag" "refs/tags/$tag^{}"
if ($LASTEXITCODE -ne 0 -or !($remote | Where-Object { $_.StartsWith("$commit`t") })) { throw 'Release tag is missing or points to a different commit on GitHub.' }
# Keep the public APK filename stable for Android's existing update checker.
$directory = New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot "out/publish-$version")
$asset = Join-Path $directory.FullName 'AIAnywhere.apk'
Copy-Item -LiteralPath $package.FullName -Destination $asset -Force
$files = @((Get-Item -LiteralPath $asset)) + @(foreach ($path in $AdditionalAssets) { Get-Item -LiteralPath $path })
if (@($files | Group-Object Name | Where-Object Count -gt 1).Count) { throw 'Release assets must have distinct filenames.' }
$paths = @($files | ForEach-Object FullName)
$existing = gh release view $tag --repo $Repository --json tagName 2>$null
if ($LASTEXITCODE -ne 0) {
    gh release create $tag @paths --verify-tag --repo $Repository --title "AI Anywhere Android $version" --notes-file $notes.FullName
    if ($LASTEXITCODE -ne 0) { throw 'GitHub release creation failed.' }
}
$release = gh api "repos/$Repository/releases/tags/$tag"
if ($LASTEXITCODE -ne 0) { throw 'Published release could not be verified.' }
$published = $release | ConvertFrom-Json
if ($published.draft -or $published.prerelease) { throw 'Expected a published stable release.' }
foreach ($file in $files) {
    $record = @($published.assets | Where-Object { $_.name -ceq $file.Name })
    $expected = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($record.Count -ne 1 -or $record[0].size -ne $file.Length -or $record[0].digest -ne "sha256:$expected") {
        throw "GitHub digest or length differs for $($file.Name)."
    }
    if ($file.Name -ceq 'AIAnywhere.apk') { $hash = $expected }
}
# Optional relay deployment. Only stage the public package once every GitHub asset matches.
if ($MirrorDirectory) {
    if ($Repository -ne 'wlnwl/ai-anywhere' -or $published.tag_name -cne $tag -or !$hash -or $package.Length -gt 256MB) {
        throw 'The relay mirror accepts only the official Android release.'
    }
    $folder = New-Item -ItemType Directory -Force -Path $MirrorDirectory
    $target = Join-Path $folder.FullName "$tag.apk"
    $marker = Join-Path $folder.FullName 'release.json'
    Copy-Item -LiteralPath $asset -Destination "$target.tmp" -Force
    if ((Get-FileHash -LiteralPath "$target.tmp" -Algorithm SHA256).Hash -ne $hash) { throw 'Mirror digest mismatch.' }
    Move-Item -LiteralPath "$target.tmp" -Destination $target -Force
    @{version=$version;size=$package.Length;sha256=$hash} | ConvertTo-Json -Compress | Set-Content -Encoding ASCII -LiteralPath "$marker.tmp"
    Move-Item -LiteralPath "$marker.tmp" -Destination $marker -Force
}
Write-Output "$($published.html_url) SHA-256 $hash"
