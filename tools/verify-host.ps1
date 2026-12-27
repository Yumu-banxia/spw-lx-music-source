[CmdletBinding()]
param(
    [string] $LogPath = (Join-Path $env:APPDATA 'Salt Player for Windows\workshop\data\com.lxs4spw.lx.source\logs\plugin.log'),
    [switch] $RequireCover,
    [switch] $RequireLyricsCompat,
    [switch] $RequireMapping,
    [switch] $RequireRuntime,
    [switch] $FailOnWarnings
)

$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath $LogPath)) { throw "Plugin log not found: $LogPath" }
$text = Get-Content -LiteralPath $LogPath -Raw
$checks = [ordered]@{
    startup = '启动：SPW'
    pluginVersion = '插件 0.6.1'
    compatibility = '开始记录宿主能力'
    capabilitySummary = '已注册播放器封面 Hook'
}
if ($RequireCover) { $checks.playerCover = '播放器封面已接管' }
if ($RequireLyricsCompat) { $checks.lyricsCompat = 'SPW-Lyrics' }
if ($RequireMapping) { $checks.mapping = '映射已同步' }
if ($RequireRuntime) { $checks.runtime = 'LX 运行环境：AVAILABLE，本地 12/12' }

$failed = @()
foreach ($entry in $checks.GetEnumerator()) {
    $ok = $text.Contains($entry.Value)
    if (-not $ok) { $failed += "$($entry.Key): $($entry.Value)" }
    Write-Output ("[{0}] {1}: {2}" -f ($(if ($ok) { 'PASS' } else { 'FAIL' })), $entry.Key, $entry.Value)
}

if ($FailOnWarnings) {
    $warningLines = @(Select-String -LiteralPath $LogPath -Pattern ' WARN | ERROR ' -ErrorAction SilentlyContinue)
    if ($warningLines.Count -gt 0) {
        $failed += "warnings: $($warningLines.Count)"
        Write-Output ("[FAIL] warnings: {0}" -f $warningLines.Count)
    } else {
        Write-Output '[PASS] warnings: none'
    }
}

if ($failed.Count -gt 0) {
    throw "Host verification failed:`n" + ($failed -join "`n")
}
Write-Output 'Host verification passed.'
