[CmdletBinding()]
param(
    [string] $LatestTag = '',
    [string] $PreviousTag = '',
    [string] $MasterCommit = ''
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$compat = Join-Path $root 'compatibility\lx-music'
$profilePath = Join-Path $root 'src\main\resources\lx-runtime-profile.json'
$upstream = 'lyswhut/lx-music-desktop'
$index = Get-Content -LiteralPath (Join-Path $compat 'index.json') -Raw | ConvertFrom-Json
$profile = Get-Content -LiteralPath $profilePath -Raw | ConvertFrom-Json
$files = @($index.reviewedProtocolFiles.PSObject.Properties.Name)

function Invoke-GitHub([string] $Path) {
    $headers = @{
        'User-Agent' = 'spw-lx-compat-audit'
        'Accept' = 'application/vnd.github+json'
    }
    if ($env:GH_TOKEN) { $headers.Authorization = "Bearer $env:GH_TOKEN" }
    return Invoke-RestMethod -Uri ("https://api.github.com/" + $Path) -Headers $headers
}
$stableTags = @((Invoke-GitHub "repos/$upstream/releases?per_page=20") | Where-Object { -not $_.draft -and -not $_.prerelease } | ForEach-Object { $_.tag_name })
if ($LatestTag -eq '') { $LatestTag = [string]((Invoke-GitHub "repos/$upstream/releases/latest").tag_name).Trim() }
if ($PreviousTag -eq '') {
    $previous = $stableTags | Where-Object { $_ -ne $LatestTag } | Select-Object -First 1
    if ($null -eq $previous) { throw 'Unable to resolve previous stable tag' }
    $PreviousTag = $previous
}
if ($MasterCommit -eq '') { $MasterCommit = [string](Invoke-GitHub "repos/$upstream/commits/master").sha.Trim() }

function Get-RemoteText([string] $Path, [string] $Ref) {
    $url = "https://raw.githubusercontent.com/$upstream/$Ref/$Path"
    return (Invoke-WebRequest -Uri $url -UseBasicParsing -Headers @{ 'User-Agent' = 'spw-lx-compat-update' }).Content
}
function Get-TextSha256([string] $Text) {
    $bytes = [Text.Encoding]::UTF8.GetBytes($Text)
    $sha = [Security.Cryptography.SHA256]::Create()
    try { return [Convert]::ToHexString($sha.ComputeHash($bytes)) } finally { $sha.Dispose() }
}
function Get-TagCommit([string] $Tag) {
    return [string](Invoke-GitHub "repos/$upstream/git/ref/tags/$Tag").object.sha.Trim()
}
function Get-FileHashes([string] $Ref) {
    $hashes = [ordered]@{}
    foreach ($file in $files) { $hashes[$file] = Get-TextSha256 (Get-RemoteText $file $Ref) }
    return $hashes
}
function New-Baseline([string] $Tag) {
    $packageText = Get-RemoteText 'package.json' $Tag
    $package = $packageText | ConvertFrom-Json
    $electron = [string]$package.devDependencies.electron
    $electron = $electron.TrimStart('^', '~')
    $chromium = ''
    try {
        $releases = (Invoke-WebRequest -Uri 'https://releases.electronjs.org/releases.json' -UseBasicParsing).Content | ConvertFrom-Json
        $release = $releases | Where-Object { $_.version -eq $electron } | Select-Object -First 1
        if ($null -ne $release) { $chromium = [string]$release.chrome }
    } catch {}
    if ($chromium -eq '') { throw "Unable to resolve Chromium version for Electron $electron" }
    $baseline = [ordered]@{
        schemaVersion = 1
        upstream = $upstream
        tag = $Tag
        commit = Get-TagCommit $Tag
        packageVersion = [string]$package.version
        protocolVersion = [string]$profile.protocolVersion
        electron = $electron
        chromium = $chromium
        actionsEnvironment = [string]$profile.environment
        checkedAt = [DateTimeOffset]::UtcNow.UtcDateTime.ToString('o')
        files = Get-FileHashes $Tag
    }
    $baseline | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath (Join-Path $compat "baselines\$Tag.json") -Encoding utf8
    return $baseline
}

$latest = New-Baseline $LatestTag
$previous = New-Baseline $PreviousTag
$masterHashes = Get-FileHashes $MasterCommit
$checkedAt = [DateTimeOffset]::UtcNow
$nextAuditDue = if ($checkedAt.Month -le 7) {
    [DateTimeOffset]::new($checkedAt.Year, 7, 15, 3, 0, 0, [TimeSpan]::Zero)
} else {
    [DateTimeOffset]::new($checkedAt.Year + 1, 1, 15, 3, 0, 0, [TimeSpan]::Zero)
}
$index.latestStable = $LatestTag
$index.previousStable = $PreviousTag
$index.lastAuditAt = $checkedAt.UtcDateTime.ToString('o')
$index.nextAuditDue = $nextAuditDue.UtcDateTime.ToString('o')
$index.masterCommit = $MasterCommit
$index.reviewedProtocolFiles = $masterHashes
$index | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath (Join-Path $compat 'index.json') -Encoding utf8

$profile.latestStable = $LatestTag
$profile.previousStable = $PreviousTag
$profile.latestCommit = $latest.commit
$profile.previousCommit = $previous.commit
$profile.electron = $latest.electron
$profile.chromium = $latest.chromium
$profile.checkedAt = $index.lastAuditAt
$profile.nextAuditDue = $index.nextAuditDue
$profile | ConvertTo-Json -Depth 30 | Set-Content -LiteralPath $profilePath -Encoding utf8

Write-Output "Updated LX compatibility baselines: latest=$LatestTag previous=$PreviousTag master=$MasterCommit"
Write-Output "Review contract.v2.0.0.json and runtime checks if protocol files changed."
