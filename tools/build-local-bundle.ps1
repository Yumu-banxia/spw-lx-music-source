[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$version = & (Join-Path $PSScriptRoot 'project-version.ps1')
$name = "plugin-com.lxs4spw.lx.source-$version.spmod"
$package = Join-Path $root "build/libs/$name"
$expected = ((Get-Content -LiteralPath "$package.sha256" -Raw).Trim() -split '\s+')[0]
if ((Get-FileHash -LiteralPath $package).Hash -ne $expected) { throw 'Package checksum mismatch' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$folder = Join-Path ([IO.Path]::GetTempPath()) ('lx-bundle-' + [Guid]::NewGuid().ToString('N'))
$output = Join-Path $root "build/LX-$version-cover-14-Windows.zip"
try {
    $libs = New-Item -ItemType Directory -Path (Join-Path $folder 'build/libs')
    $tools = New-Item -ItemType Directory -Path (Join-Path $folder 'tools')
    Copy-Item -LiteralPath $package, "$package.sha256" -Destination $libs.FullName
    Set-Content -LiteralPath (Join-Path $folder 'build.gradle.kts') -Encoding ascii -Value ('version = "' + $version + '"')
    foreach ($script in @('project-version.ps1', 'install-local.ps1', 'verify-host.ps1')) {
        # Windows PowerShell 5.1 需要 BOM 才能正确读取中文。
        $body = [IO.File]::ReadAllText((Join-Path $PSScriptRoot $script))
        [IO.File]::WriteAllText((Join-Path $tools.FullName $script), $body, [Text.UTF8Encoding]::new($true))
    }
    foreach ($action in @('Install', 'Check')) {
        $command = if ($action -eq 'Install') { 'install-local.ps1 -RequireChecksum' } else { 'verify-host.ps1 -RequireBuild' }
        $lines = @('@echo off', 'setlocal', 'cd /d "%~dp0"', 'set "PS=powershell.exe"',
            'where pwsh.exe >nul 2>&1 && set "PS=pwsh.exe"', ('"%PS%" -NoProfile -File ".\tools\' + $command.Replace('.ps1 ', '.ps1" ')),
            'set "result=%errorlevel%"', 'if not "%result%"=="0" echo FAILED. Read the message above.',
            'pause', 'exit /b %result%')
        [IO.File]::WriteAllText((Join-Path $folder "$action.cmd"), ($lines -join "`r`n") + "`r`n", [Text.Encoding]::ASCII)
    }
    $guide = @(
        "LX Music 音源桥 $version 诊断构建 cover-14",
        '1. 解压整个压缩包。在 SPW 模组管理中确认没有同时启用同名 Steam 订阅版，然后完全退出 SPW，包括系统托盘。',
        '2. 双击 Install.cmd。只替换本地 LX 插件包及解包目录，旧版备份在 workshop/backups，不清除曲库和配置。',
        '3. 启动 SPW 后双击 Check.cmd。核对 diagnosticBuild 为 PASS，并在 LX 音源页复制诊断确认含有“诊断构建：cover-14”。',
        '4. 等待约 15 秒，打开曲库滚动到未显示过的曲目，再复制一次诊断。检查列表行封面、Mapper 和取图工厂。',
        'Check.cmd 检查最近一次启动的插件日志，无法判断最终画面。若脚本未能执行，请查看窗口中的错误。'
    )
    [IO.File]::WriteAllLines((Join-Path $folder '使用说明.txt'), $guide, [Text.UTF8Encoding]::new($true))
    $archive = "$folder.zip"
    [IO.Compression.ZipFile]::CreateFromDirectory($folder, $archive, [IO.Compression.CompressionLevel]::Fastest, $false)
    Move-Item -LiteralPath $archive -Destination $output -Force
    Write-Output $output
} finally {
    if (Test-Path -LiteralPath $folder) { Remove-Item -LiteralPath $folder -Force -Recurse }
}
