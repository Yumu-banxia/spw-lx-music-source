[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string] $Tag
)

$ErrorActionPreference = 'Stop'
$utf8 = [Text.UTF8Encoding]::new($false)
$root = Split-Path -Parent $PSScriptRoot
$tagVersion = $Tag.TrimStart('v')
if ($Tag -notmatch '^v[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?$') {
    throw "Release tag must use the form v<semver>: $Tag"
}

$buildFile = Get-Content -LiteralPath (Join-Path $root 'build.gradle.kts') -Raw
$versionMatch = [regex]::Match($buildFile, 'version\s*=\s*"([^"]+)"')
if (-not $versionMatch.Success) { throw 'Cannot read project version from build.gradle.kts' }
$projectVersion = $versionMatch.Groups[1].Value
if ($projectVersion -ne $tagVersion) {
    throw "Tag version $tagVersion does not match project version $projectVersion"
}

$artifacts = @(Get-ChildItem -LiteralPath (Join-Path $root 'build\libs') -Filter '*.spmod' -File)
if ($artifacts.Count -ne 1) {
    throw "Expected exactly one .spmod package, found $($artifacts.Count)"
}
$artifact = $artifacts[0]

$buildRoot = Join-Path $root 'build'
$releaseRoot = Join-Path $buildRoot 'release'
$assetRoot = Join-Path $releaseRoot 'assets'
$buildPath = [IO.Path]::GetFullPath($buildRoot)
$assetPath = [IO.Path]::GetFullPath($assetRoot)
if (-not $assetPath.StartsWith($buildPath, [StringComparison]::OrdinalIgnoreCase)) { throw 'Release asset path escapes build directory' }
New-Item -ItemType Directory -Force -Path $assetRoot | Out-Null
Get-ChildItem -LiteralPath $assetRoot -File -ErrorAction SilentlyContinue | Remove-Item -Force

$releaseArtifact = Join-Path $assetRoot $artifact.Name
Copy-Item -LiteralPath $artifact.FullName -Destination $releaseArtifact -Force
$hash = (Get-FileHash -LiteralPath $releaseArtifact -Algorithm SHA256).Hash.ToLowerInvariant()
$hashName = "$($artifact.Name).sha256"
$hashText = $hash + '  ' + $artifact.Name + [char]10
[IO.File]::WriteAllText((Join-Path $assetRoot $hashName), $hashText, $utf8)

$changelog = Get-Content -LiteralPath (Join-Path $root 'CHANGELOG.md') -Raw
$sectionPattern = '(?ms)^##[ \t]+{0}[ \t]*\r?\n(.*?)(?=^##[ \t]+|\z)' -f [regex]::Escape($projectVersion)
$section = [regex]::Match($changelog, $sectionPattern)
if (-not $section.Success) { throw "CHANGELOG.md has no section for version $tagVersion" }
$changes = $section.Groups[1].Value.Trim()

$notesLines = @(
    "# LX Music 音源桥 $Tag"
    ""
    $changes
    ""
    '## 下载'
    ""
    ('- SPW 模组包：`{0}`' -f $artifact.Name)
    ('- SHA-256：`{0}`' -f $hash)
    ""
    'GitHub Release 安装包与 Steam 创意工坊发布使用同一个 `.spmod` 文件。'
)
$notes = $notesLines -join [char]10
[IO.File]::WriteAllText((Join-Path $releaseRoot 'RELEASE-NOTES.md'), $notes.Trim() + [char]10, $utf8)

Write-Output ("Release assets: {0}" -f $assetRoot)
Write-Output ("{0}  {1} bytes  SHA256={2}" -f $releaseArtifact, $artifact.Length, $hash)
