[CmdletBinding()]
param(
    [string] $SpwData = (Join-Path $env:APPDATA 'Salt Player for Windows'),
    [switch] $WaitForExit,
    [switch] $SkipProcessCheck,
    [switch] $RequireChecksum
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$pluginId = 'com.lxs4spw.lx.source'
$pluginVersion = & (Join-Path $PSScriptRoot 'project-version.ps1')
$artifact = Get-Item -LiteralPath (Join-Path $root "build\libs\plugin-$pluginId-$pluginVersion.spmod")

if ($RequireChecksum) {
    $expected = ((Get-Content -LiteralPath ($artifact.FullName + '.sha256') -Raw).Trim() -split '\s+')[0]
    if ($expected -notmatch '^[a-f0-9]{64}$' -or (Get-FileHash -LiteralPath $artifact.FullName -Algorithm SHA256).Hash -ne $expected) {
        throw 'Package checksum mismatch. Extract the complete bundle again.'
    }
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($artifact.FullName)
$staging = $null
try {
    $unsafe = $zip.Entries | Where-Object {
        $name = $_.FullName.Replace('\', '/')
        $name.StartsWith('/') -or $name.Contains(':') -or ($name.Split('/') -contains '..')
    }
    if ($unsafe) { throw 'The package contains an unsafe archive entry' }
    foreach ($required in @(
        'classes/META-INF/MANIFEST.MF',
        'classes/META-INF/extensions.idx',
        'classes/com/lxs4spw/lx/host/HostCoverImageLoaderHook.class',
        'classes/com/lxs4spw/lx/host/CoverDiagnostics.class',
        'classes/com/lxs4spw/lx/host/HostPlaybackCoverHook.class',
        'classes/com/lxs4spw/lx/ui/host/HostUiEntry.class',
        'classes/com/lxs4spw/lx/ui/host/LxHostUi.class',
        'classes/com/lxs4spw/lx/ui/host/LxPagesKt.class',
        'classes/io/github/gaboron/spwhooks/Members.class',
        'classes/io/github/gaboron/spwhooks/navigation/HostBytecodeIndex.class',
        'classes/io/github/gaboron/spwhooks/navigation/HostUiDiscovery.class',
        'lib/js-language-25.0.1.jar',
        'lib/sqlite-jdbc-3.41.2.2.jar'
    )) {
        if ($null -eq $zip.GetEntry($required)) { throw "Package is missing required entry: $required" }
    }
    $manifestEntry = $zip.GetEntry('classes/META-INF/MANIFEST.MF')
    $reader = [IO.StreamReader]::new($manifestEntry.Open())
    try { $manifest = $reader.ReadToEnd() } finally { $reader.Dispose() }
    $headers = $manifest -split '\r?\n'
    if ($headers -cnotcontains "Plugin-Id: $pluginId" -or $headers -cnotcontains "Plugin-Version: $pluginVersion") {
        throw "Expected $pluginId $pluginVersion in the package manifest. Rebuild the plugin before installing."
    }
} finally {
    $zip.Dispose()
}

if (-not $SkipProcessCheck) {
    $spwProcesses = @(Get-Process -Name 'Salt Player for Windows' -ErrorAction SilentlyContinue)
    if ($spwProcesses.Count -gt 0) {
        if (-not $WaitForExit) {
            throw 'Salt Player is running. Close it first, or run this script with -WaitForExit.'
        }
        $deadline = [DateTime]::UtcNow.AddMinutes(15)
        while ([DateTime]::UtcNow -lt $deadline -and @(Get-Process -Name 'Salt Player for Windows' -ErrorAction SilentlyContinue).Count -gt 0) {
            Start-Sleep -Seconds 2
        }
        if (@(Get-Process -Name 'Salt Player for Windows' -ErrorAction SilentlyContinue).Count -gt 0) {
            throw 'Salt Player did not exit within 15 minutes.'
        }
    }
}

$workshop = Join-Path $SpwData 'workshop'
$plugins = Join-Path $workshop 'plugins'
$backupRoot = Join-Path $workshop ('backups\lxs4spw-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
if (-not (Test-Path -LiteralPath $plugins -PathType Container)) { throw 'SPW plugin directory not found. Start SPW once before installing.' }

# 只移动本插件按版本命名的文件和解包目录。Steam 订阅由宿主管理。
$pattern = '^plugin-' + [regex]::Escape($pluginId) + '-\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?$'
$old = @(Get-ChildItem -LiteralPath $plugins -Force | Where-Object {
    ($_.PSIsContainer -and $_.Name -match $pattern) -or
    (-not $_.PSIsContainer -and $_.Extension -eq '.spmod' -and $_.BaseName -match $pattern)
})
foreach ($item in $old) {
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Refusing to replace a linked plugin.' }
}
$steam = Join-Path $workshop 'steam'
if (Test-Path -LiteralPath $steam) {
    $duplicate = Get-ChildItem -LiteralPath $steam -Recurse -Filter "plugin-$pluginId-*" -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($duplicate) { Write-Warning '检测到 LX Steam 缓存。请在 SPW 的模组管理中核对订阅版是否也在使用，安装程序不会更改订阅。' }
}

$enabledPath = Join-Path $plugins 'enabled.txt'
$enabled = @(if (Test-Path -LiteralPath $enabledPath) { Get-Content -LiteralPath $enabledPath -Encoding UTF8 })
$enable = -not ($enabled | Where-Object { $_.Trim() -eq $pluginId })
$destination = Join-Path $plugins "plugin-$pluginId-$pluginVersion"
$package = Join-Path $plugins $artifact.Name
$staging = Join-Path $workshop ('install-lx-' + [Guid]::NewGuid().ToString('N'))
$unpacked = Join-Path $staging 'unpacked'
$stagedPackage = Join-Path $staging $artifact.Name
$marker = 'classes/com/lxs4spw/lx/host/CoverDiagnostics.class'
$moved = @()
$placedFolder = $false
$placedPackage = $false
$wroteEnabled = $false
try {
    # 完整展开、验证后才移动旧包。相同版本也要一并替换 classes 和 lib。
    New-Item -ItemType Directory -Path $staging | Out-Null
    Copy-Item -LiteralPath $artifact.FullName -Destination $stagedPackage
    if ((Get-FileHash -LiteralPath $stagedPackage).Hash -ne (Get-FileHash -LiteralPath $artifact.FullName).Hash) {
        throw 'Staging checksum mismatch'
    }
    [IO.Compression.ZipFile]::ExtractToDirectory($stagedPackage, $unpacked)
    $classHash = (Get-FileHash -LiteralPath (Join-Path $unpacked $marker)).Hash
    New-Item -ItemType Directory -Path $backupRoot | Out-Null
    if (Test-Path -LiteralPath $enabledPath) {
        Copy-Item -LiteralPath $enabledPath -Destination (Join-Path $backupRoot 'enabled.txt')
    }
    foreach ($item in $old) {
        Move-Item -LiteralPath $item.FullName -Destination (Join-Path $backupRoot $item.Name)
        $moved += $item.Name
    }
    [IO.Directory]::Move($unpacked, $destination)
    $placedFolder = $true
    [IO.File]::Move($stagedPackage, $package)
    $placedPackage = $true
    if ((Get-FileHash -LiteralPath (Join-Path $destination $marker)).Hash -ne $classHash) {
        throw 'Installed diagnostic class mismatch'
    }
    if ($enable) {
        $wroteEnabled = $true
        [IO.File]::WriteAllLines($enabledPath, [string[]]($enabled + $pluginId), [Text.UTF8Encoding]::new($false))
    }
} catch {
    if ($wroteEnabled) {
        $saved = Join-Path $backupRoot 'enabled.txt'
        if (Test-Path -LiteralPath $saved) { Copy-Item -LiteralPath $saved -Destination $enabledPath -Force }
        elseif (Test-Path -LiteralPath $enabledPath) { Remove-Item -LiteralPath $enabledPath -Force }
    }
    if ($placedPackage) { [IO.File]::Move($package, $stagedPackage) }
    if ($placedFolder) { [IO.Directory]::Move($destination, $unpacked) }
    foreach ($name in $moved) {
        Move-Item -LiteralPath (Join-Path $backupRoot $name) -Destination (Join-Path $plugins $name)
    }
    throw
} finally {
    if (Test-Path -LiteralPath $staging) { Remove-Item -LiteralPath $staging -Recurse -Force }
}

Write-Output "Installed $pluginId $pluginVersion"
Write-Output "重启 SPW 后，请在 LX 音源页复制诊断，核对「插件版本：$pluginVersion」和「诊断构建：cover-14」。若任一项不符，请检查是否同时启用了 Steam 订阅版。"
Write-Output "Backup: $backupRoot"
