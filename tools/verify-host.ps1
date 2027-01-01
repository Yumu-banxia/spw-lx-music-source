[CmdletBinding()]
param(
    [string] $LogPath = (Join-Path $env:APPDATA 'Salt Player for Windows\workshop\data\com.lxs4spw.lx.source\logs\plugin.log'),
    [switch] $RequireCover,
    [switch] $RequireBuild,
    [switch] $RequireLyricsCompat,
    [switch] $RequireMapping,
    [switch] $RequireRuntime,
    [switch] $FailOnWarnings
)

$ErrorActionPreference = 'Stop'
$pluginVersion = & (Join-Path $PSScriptRoot 'project-version.ps1')
if (-not (Test-Path -LiteralPath $LogPath)) { throw "Plugin log not found: $LogPath" }
$text = [string](Get-Content -LiteralPath $LogPath -Encoding UTF8 -Raw)
# 热更新和重启都会追加日志，只验收最近一次启动。
$start = $text.LastIndexOf('开始记录宿主能力', [StringComparison]::Ordinal)
if ($start -ge 0) { $text = $text.Substring($start) }
$checks = [ordered]@{
    startup = '启动：SPW'
    pluginVersion = "插件 $pluginVersion"
    compatibility = '开始记录宿主能力'
    capabilitySummary = '已注册播放器封面 Hook'
}
if ($RequireBuild -or $RequireCover) {
    $checks.diagnosticBuild = '诊断构建：cover-14'
}
if ($RequireCover) {
    $checks.playerCover = '播放器封面已接管'
    $checks.rowCover = '列表行封面：AVAILABLE'
    if ($text -match '开始记录宿主能力：SPW 1\.21\b' -or -not $text.Contains('DesktopAudioCoverFetcher Hook')) {
        $checks.rowMapping = '1.21 行封面地址已映射或字节已提交'
    }
}
if ($RequireLyricsCompat) { $checks.lyricsCompat = 'SPW-Lyrics' }
if ($RequireMapping) { $checks.mapping = '映射已同步' }
if ($RequireRuntime) { $checks.runtime = 'LX 运行环境：AVAILABLE，13/13' }

$failed = @()
foreach ($entry in $checks.GetEnumerator()) {
    $scope = $text
    if ($entry.Key -in @('rowCover', 'rowMapping')) {
        # 初始化后可能换用另一个加载器，按最终状态判断。
        $lastRow = $text.LastIndexOf('列表行封面', [StringComparison]::Ordinal)
        if ($lastRow -ge 0) { $scope = $text.Substring($lastRow) }
    }
    if ($entry.Key -eq 'pluginVersion') {
        # 只接受本次启动行中的完整版本，避免 0.6.4 匹配到 0.6.40 或预发布包。
        $ok = $scope -match ('(?m)启动：SPW [^，\r\n]+，' + [regex]::Escape($entry.Value) + '(?:，|\r?$)')
    } elseif ($entry.Key -eq 'diagnosticBuild') {
        $ok = $scope -match ('(?m)' + [regex]::Escape($entry.Value) + '\r?$')
    } elseif ($entry.Key -eq 'rowMapping') {
        $ok = $scope.Contains('1.21 行封面地址已映射') -or $scope.Contains('1.21 行封面字节已提交')
    } else {
        $ok = $scope.Contains($entry.Value)
    }
    if (-not $ok) { $failed += "$($entry.Key): $($entry.Value)" }
    Write-Output ("[{0}] {1}: {2}" -f ($(if ($ok) { 'PASS' } else { 'FAIL' })), $entry.Key, $entry.Value)
}

if ($FailOnWarnings) {
    $warningLines = @($text -split '\r?\n' | Where-Object { $_ -match ' WARN | ERROR ' })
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
