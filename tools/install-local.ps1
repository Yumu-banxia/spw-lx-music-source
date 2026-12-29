[CmdletBinding()]
param(
    [string] $SpwData = (Join-Path $env:APPDATA 'Salt Player for Windows'),
    [switch] $WaitForExit,
    [switch] $SkipProcessCheck
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$pluginId = 'com.lxs4spw.lx.source'
$pluginVersion = '0.6.3'
$artifact = Get-ChildItem -LiteralPath (Join-Path $root 'build\libs') -Filter '*.spmod' -File |
    Where-Object { $_.Name -like "plugin-$pluginId-$pluginVersion.spmod" } |
    Select-Object -First 1
if ($null -eq $artifact) { throw "Missing package: plugin-$pluginId-$pluginVersion.spmod" }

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
    if (-not $manifest.Contains("Plugin-Version: $pluginVersion")) { throw 'Package version does not match the installer' }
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
$backupRoot = Join-Path $workshop ('backups\lxs4spw-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (-not (Test-Path -LiteralPath $plugins)) { throw "Plugin directory not found: $plugins" }

$resolvedPlugins = (Resolve-Path -LiteralPath $plugins).Path.TrimEnd('\')
$oldDirectories = @(Get-ChildItem -LiteralPath $resolvedPlugins -Directory -Filter "plugin-$pluginId-*" -ErrorAction SilentlyContinue)
$oldPackages = @(Get-ChildItem -LiteralPath $resolvedPlugins -File -Filter "plugin-$pluginId-*.spmod" -ErrorAction SilentlyContinue)

New-Item -ItemType Directory -Force -Path $backupRoot | Out-Null
foreach ($item in ($oldDirectories + $oldPackages)) {
    Copy-Item -LiteralPath $item.FullName -Destination (Join-Path $backupRoot $item.Name) -Recurse -Force
}

foreach ($directory in $oldDirectories) {
    $resolved = (Resolve-Path -LiteralPath $directory.FullName).Path
    if (-not $resolved.StartsWith($resolvedPlugins + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to remove a directory outside the plugin root: $resolved"
    }
    Remove-Item -LiteralPath $resolved -Recurse -Force
}
foreach ($package in $oldPackages) {
    $resolved = (Resolve-Path -LiteralPath $package.FullName).Path
    if (-not $resolved.StartsWith($resolvedPlugins + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to remove a package outside the plugin root: $resolved"
    }
    Remove-Item -LiteralPath $resolved -Force
}

$staging = Join-Path $workshop ('install-lx-' + [Guid]::NewGuid().ToString('N'))
try {
    [IO.Compression.ZipFile]::ExtractToDirectory($artifact.FullName, $staging)
    $destination = Join-Path $resolvedPlugins "plugin-$pluginId-$pluginVersion"
    if (-not $destination.StartsWith($resolvedPlugins + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to move the plugin outside the plugin root: $destination"
    }
    Move-Item -LiteralPath $staging -Destination $destination
    $staging = $null
    Copy-Item -LiteralPath $artifact.FullName -Destination (Join-Path $resolvedPlugins $artifact.Name) -Force
} finally {
    if ($null -ne $staging -and (Test-Path -LiteralPath $staging)) {
        $resolvedStaging = (Resolve-Path -LiteralPath $staging).Path
        if ($resolvedStaging.StartsWith($workshop + '\install-lx-', [StringComparison]::OrdinalIgnoreCase)) {
            Remove-Item -LiteralPath $resolvedStaging -Recurse -Force
        }
    }
}

$enabledPath = Join-Path $resolvedPlugins 'enabled.txt'
$enabled = if (Test-Path -LiteralPath $enabledPath) { @(Get-Content -LiteralPath $enabledPath) } else { @() }
if (-not ($enabled | Where-Object { $_.Trim() -eq $pluginId })) {
    $enabled += $pluginId
    Set-Content -LiteralPath $enabledPath -Value $enabled -Encoding utf8
}

Write-Output "Installed $pluginId $pluginVersion"
Write-Output "Backup: $backupRoot"
