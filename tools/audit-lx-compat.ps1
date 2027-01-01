[CmdletBinding()]
param(
    [switch] $CreateIssue,
    [string] $OutputDirectory = ''
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if ($OutputDirectory -eq '') { $OutputDirectory = Join-Path $root 'build\lx-compat-audit' }
$compat = Join-Path $root 'compatibility\lx-music'
$upstream = 'lyswhut/lx-music-desktop'
$index = Get-Content -LiteralPath (Join-Path $compat 'index.json') -Raw | ConvertFrom-Json
$files = @($index.reviewedProtocolFiles.PSObject.Properties.Name)

function Invoke-GitHub([string] $Path) {
    $headers = @{
        'User-Agent' = 'spw-lx-compat-audit'
        'Accept' = 'application/vnd.github+json'
    }
    if ($env:GH_TOKEN) { $headers.Authorization = "Bearer $env:GH_TOKEN" }
    return Invoke-RestMethod -Uri ("https://api.github.com/" + $Path) -Headers $headers
}

function Get-RemoteText([string] $Path, [string] $Ref) {
    $url = "https://raw.githubusercontent.com/$upstream/$Ref/$Path"
    return (Invoke-WebRequest -Uri $url -UseBasicParsing -Headers @{ 'User-Agent' = 'spw-lx-compat-audit' }).Content
}
function Get-TextSha256([string] $Text) {
    $bytes = [Text.Encoding]::UTF8.GetBytes($Text)
    $sha = [Security.Cryptography.SHA256]::Create()
    try { return [Convert]::ToHexString($sha.ComputeHash($bytes)) } finally { $sha.Dispose() }
}

$latestTag = [string]((Invoke-GitHub "repos/$upstream/releases/latest").tag_name).Trim()
$stableTags = @((Invoke-GitHub "repos/$upstream/releases?per_page=20") | Where-Object { -not $_.draft -and -not $_.prerelease } | ForEach-Object { $_.tag_name })
if ($stableTags.Count -lt 2) { throw 'Could not resolve the current and previous stable releases' }
$previousTag = $stableTags[1]
$masterCommit = [string](Invoke-GitHub "repos/$upstream/commits/master").sha.Trim()
$hashes = [ordered]@{}
foreach ($file in $files) { $hashes[$file] = Get-TextSha256 (Get-RemoteText $file $masterCommit) }

$changes = [System.Collections.Generic.List[string]]::new()
if ($latestTag -ne $index.latestStable) { $changes.Add("最新稳定版：$($index.latestStable) -> $latestTag") }
if ($previousTag -ne $index.previousStable) { $changes.Add("上一稳定版：$($index.previousStable) -> $previousTag") }
if ($masterCommit -ne $index.masterCommit) { $changes.Add("master：$($index.masterCommit) -> $masterCommit") }
foreach ($file in $files) {
    $old = [string]$index.reviewedProtocolFiles.($file)
    $new = [string]$hashes[$file]
    if ($old -ne $new) { $changes.Add("协议文件变化：$file；old=$old；new=$new") }
}

$checkedAt = [DateTimeOffset]::UtcNow
$nextAuditDue = if ($checkedAt.Month -le 7) {
    [DateTimeOffset]::new($checkedAt.Year, 7, 15, 3, 0, 0, [TimeSpan]::Zero)
} else {
    [DateTimeOffset]::new($checkedAt.Year + 1, 1, 15, 3, 0, 0, [TimeSpan]::Zero)
}
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$status = if ($changes.Count -eq 0) { 'unchanged' } else { 'changed' }
$report = [ordered]@{
    schemaVersion = 1
    upstream = $upstream
    checkedAt = $checkedAt.UtcDateTime.ToString('o')
    nextAuditDue = $nextAuditDue.UtcDateTime.ToString('o')
    status = $status
    latestStable = $latestTag
    previousStable = $previousTag
    masterCommit = $masterCommit
    files = $hashes
    changes = @($changes)
}
$jsonPath = Join-Path $OutputDirectory 'lx-compat-audit.json'
$report | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $jsonPath -Encoding utf8

$md = [System.Collections.Generic.List[string]]::new()
$md.Add('# LX Music 上游兼容审计')
$md.Add('')
$md.Add("- 上游：$upstream")
$md.Add("- 检查时间：$($report.checkedAt)")
$md.Add("- 下次计划：$($report.nextAuditDue)")
$md.Add("- 最新稳定版：$latestTag")
$md.Add("- 上一稳定版：$previousTag")
$md.Add("- master：$masterCommit")
$result = if ($changes.Count -eq 0) { '无协议变化' } else { '发现协议变化' }
$md.Add("- 结果：$result")
$md.Add('')
if ($changes.Count -eq 0) {
    $md.Add('当前协议基线与上游关键文件一致，不需要更新契约。')
} else {
    $md.Add('## 差异')
    foreach ($change in $changes) { $md.Add("- $change") }
    $md.Add('')
    $md.Add('## 处理步骤')
    $md.Add('1. 运行 tools/update-lx-compat.ps1 更新两个稳定版基线。')
    $md.Add('2. 使用官方 LX Music 运行 tools/lx-runtime-probe-source.js，并按需刷新观察文件。')
    $md.Add('3. 更新 contract.v2.0.0.json、lx-runtime-profile.json 与对应测试。')
    $md.Add('4. 完成全量验证后再随插件版本发布。')
}
$mdPath = Join-Path $OutputDirectory 'lx-compat-audit.md'
$md | Set-Content -LiteralPath $mdPath -Encoding utf8

if ($CreateIssue -and $changes.Count -gt 0) {
    $title = '[兼容审计] LX Music 上游协议变化'
    $issues = @(gh issue list --repo 'Yumu-banxia/spw-lx-music-source' --state open --limit 100 --json number,title | ConvertFrom-Json)
    $existing = $issues | Where-Object { $_.title -eq $title } | Select-Object -First 1
    if ($null -eq $existing) {
        try { gh label create compatibility --repo 'Yumu-banxia/spw-lx-music-source' --color '5319E7' --description 'LX Music 上游兼容基线' 2>$null | Out-Null } catch {}
        try { gh label create automation --repo 'Yumu-banxia/spw-lx-music-source' --color '1D76DB' --description '自动维护任务' 2>$null | Out-Null } catch {}
        gh issue create --repo 'Yumu-banxia/spw-lx-music-source' --title $title --body-file $mdPath --label compatibility --label automation
    } else {
        gh issue comment $existing.number --repo 'Yumu-banxia/spw-lx-music-source' --body-file $mdPath
    }
}

Write-Output "LX compatibility audit: $($report.status)"
Write-Output "Report: $mdPath"
if ($changes.Count -gt 0) { $changes | ForEach-Object { Write-Output "CHANGE: $_" } }
