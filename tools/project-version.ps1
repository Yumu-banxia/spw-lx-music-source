# 构建、安装、预览和宿主验收共用 Gradle 声明的插件版本。
$buildFile = Join-Path (Split-Path -Parent $PSScriptRoot) 'build.gradle.kts'
$buildText = Get-Content -LiteralPath $buildFile -Raw -ErrorAction Stop
$versionMatch = [regex]::Match($buildText, '(?m)^version\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?)"')
if (-not $versionMatch.Success) { throw 'Cannot read the plugin version from build.gradle.kts' }
$versionMatch.Groups[1].Value
