[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Repository,
    [Parameter(Mandatory)][string]$NotesFile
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
$hash = (Get-FileHash -LiteralPath $asset -Algorithm SHA256).Hash.ToLowerInvariant()
$existing = gh release view $tag --repo $Repository --json tagName 2>$null
if ($LASTEXITCODE -ne 0) {
    gh release create $tag $asset --verify-tag --repo $Repository --title "AI Anywhere Android $version" --notes-file $notes.FullName
    if ($LASTEXITCODE -ne 0) { throw 'GitHub release creation failed.' }
}
$release = gh api "repos/$Repository/releases/tags/$tag"
if ($LASTEXITCODE -ne 0) { throw 'Published release could not be verified.' }
$published = $release | ConvertFrom-Json
if ($published.draft -or $published.prerelease) { throw 'Expected a published stable release.' }
$apk = @($published.assets | Where-Object { $_.name -ceq 'AIAnywhere.apk' })
if ($apk.Count -ne 1 -or $apk[0].size -ne $package.Length -or $apk[0].digest -ne "sha256:$hash") {
    throw 'GitHub APK digest or length differs from the local package.'
}
Write-Output "$($published.html_url) SHA-256 $hash"
