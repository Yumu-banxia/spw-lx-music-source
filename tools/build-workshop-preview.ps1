[CmdletBinding()]
param(
    [string] $Output = ""
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName PresentationCore
Add-Type -AssemblyName WindowsBase

$root = Split-Path -Parent $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($Output)) {
    $Output = Join-Path $root "steam\workshop-preview.png"
}

$size = 1024
$dpi = 96.0
$visual = [System.Windows.Media.DrawingVisual]::new()
$dc = $visual.RenderOpen()
try {
    $background = [System.Windows.Media.RadialGradientBrush]::new()
    $background.Center = [System.Windows.Point]::new(0.50, 0.40)
    $background.GradientOrigin = [System.Windows.Point]::new(0.50, 0.34)
    $background.RadiusX = 0.80
    $background.RadiusY = 0.88
    $background.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromRgb(16, 65, 125), 0.0))
    $background.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromRgb(8, 38, 88), 0.42))
    $background.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromRgb(5, 19, 47), 0.78))
    $background.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromRgb(3, 12, 31), 1.0))
    $dc.DrawRectangle($background, $null, [System.Windows.Rect]::new(0, 0, $size, $size))

    $halo = [System.Windows.Media.RadialGradientBrush]::new()
    $halo.Center = [System.Windows.Point]::new(0.5, 0.5)
    $halo.GradientOrigin = [System.Windows.Point]::new(0.45, 0.42)
    $halo.RadiusX = 0.5
    $halo.RadiusY = 0.5
    $halo.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromArgb(36, 80, 191, 255), 0.0))
    $halo.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromArgb(10, 70, 153, 255), 0.46))
    $halo.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromArgb(0, 40, 110, 255), 1.0))
    $dc.DrawEllipse($halo, $null, [System.Windows.Point]::new(512, 315), 360, 310)

    $ringPen = [System.Windows.Media.Pen]::new([System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(31, 119, 189, 255)), 1)
    foreach ($radius in @(466, 398, 330, 262)) {
        $dc.DrawEllipse($null, $ringPen, [System.Windows.Point]::new(512, 326), $radius, $radius)
    }
    $linePen = [System.Windows.Media.Pen]::new([System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(70, 136, 204, 255)), 1.2)
    $dc.DrawLine($linePen, [System.Windows.Point]::new(70, 106), [System.Windows.Point]::new(157, 106))
    $dc.DrawLine($linePen, [System.Windows.Point]::new(867, 106), [System.Windows.Point]::new(954, 106))

    function New-Text {
        param(
            [string] $Text,
            [string] $Family,
            [double] $FontSize,
            [System.Windows.Media.Brush] $Brush,
            [string] $Weight = "Normal"
        )
        $typeface = [System.Windows.Media.Typeface]::new(
            [System.Windows.Media.FontFamily]::new($Family),
            [System.Windows.FontStyles]::Normal,
            [System.Windows.FontWeights]::$Weight,
            [System.Windows.FontStretches]::Normal
        )
        return [System.Windows.Media.FormattedText]::new(
            $Text,
            [Globalization.CultureInfo]::GetCultureInfo("zh-CN"),
            [System.Windows.FlowDirection]::LeftToRight,
            $typeface,
            $FontSize,
            $Brush,
            1.0
        )
    }

    function Draw-CenteredText {
        param(
            [System.Windows.Media.FormattedText] $Text,
            [double] $CenterX,
            [double] $Top
        )
        $dc.DrawText($Text, [System.Windows.Point]::new($CenterX - ($Text.WidthIncludingTrailingWhitespace / 2), $Top))
    }

    $muted = [System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(170, 157, 190, 228))
    $header = New-Text "SALT PLAYER FOR WINDOWS" "Segoe UI" 18 $muted "Normal"
    Draw-CenteredText $header 512 77

    $tileShadow = [System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(85, 0, 2, 12))
    $dc.DrawRoundedRectangle($tileShadow, $null, [System.Windows.Rect]::new(367, 191, 290, 290), 67, 67)

    $tileBrush = [System.Windows.Media.LinearGradientBrush]::new(
        [System.Windows.Media.Color]::FromRgb(79, 218, 255),
        [System.Windows.Media.Color]::FromRgb(50, 78, 255),
        [System.Windows.Point]::new(0.10, 0.02),
        [System.Windows.Point]::new(0.92, 0.98)
    )
    $tileBrush.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromRgb(57, 142, 255), 0.55))
    $tilePen = [System.Windows.Media.Pen]::new([System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(105, 174, 224, 255)), 1.5)
    $dc.DrawRoundedRectangle($tileBrush, $tilePen, [System.Windows.Rect]::new(366, 176, 292, 292), 67, 67)

    $shine = [System.Windows.Media.LinearGradientBrush]::new(
        [System.Windows.Media.Color]::FromArgb(95, 255, 255, 255),
        [System.Windows.Media.Color]::FromArgb(0, 255, 255, 255),
        [System.Windows.Point]::new(0, 0),
        [System.Windows.Point]::new(0.7, 1)
    )
    $dc.DrawRoundedRectangle($shine, $null, [System.Windows.Rect]::new(378, 188, 268, 112), 54, 54)

    $innerGlow = [System.Windows.Media.RadialGradientBrush]::new()
    $innerGlow.Center = [System.Windows.Point]::new(0.5, 0.45)
    $innerGlow.GradientOrigin = [System.Windows.Point]::new(0.5, 0.42)
    $innerGlow.RadiusX = 0.5
    $innerGlow.RadiusY = 0.5
    $innerGlow.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromArgb(120, 0, 26, 87), 0.0))
    $innerGlow.GradientStops.Add([System.Windows.Media.GradientStop]::new([System.Windows.Media.Color]::FromArgb(0, 0, 26, 87), 0.82))
    $dc.DrawEllipse($innerGlow, $null, [System.Windows.Point]::new(512, 322), 131, 131)

    $orbitPen = [System.Windows.Media.Pen]::new([System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(185, 224, 246, 255)), 2)
    $dc.DrawEllipse($null, $orbitPen, [System.Windows.Point]::new(512, 322), 109, 109)

    $nodeBrush = [System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromRgb(239, 250, 255))
    $bridgePen = [System.Windows.Media.Pen]::new([System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(225, 239, 250, 255)), 4)
    $bridgePen.StartLineCap = [System.Windows.Media.PenLineCap]::Round
    $bridgePen.EndLineCap = [System.Windows.Media.PenLineCap]::Round
    $dc.DrawLine($bridgePen, [System.Windows.Point]::new(410, 254), [System.Windows.Point]::new(466, 295))
    $dc.DrawLine($bridgePen, [System.Windows.Point]::new(410, 390), [System.Windows.Point]::new(466, 349))
    $dc.DrawLine($bridgePen, [System.Windows.Point]::new(558, 322), [System.Windows.Point]::new(614, 322))
    foreach ($point in @([System.Windows.Point]::new(410, 254), [System.Windows.Point]::new(410, 390), [System.Windows.Point]::new(614, 322))) {
        $dc.DrawEllipse($nodeBrush, $null, $point, 10, 10)
        $nodeHalo = [System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(34, 217, 242, 255))
        $dc.DrawEllipse($nodeHalo, $null, $point, 19, 19)
    }

    $centerFill = [System.Windows.Media.LinearGradientBrush]::new(
        [System.Windows.Media.Color]::FromRgb(18, 102, 232),
        [System.Windows.Media.Color]::FromRgb(20, 50, 177),
        [System.Windows.Point]::new(0, 0),
        [System.Windows.Point]::new(1, 1)
    )
    $centerPen = [System.Windows.Media.Pen]::new([System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(110, 208, 237, 255)), 1.2)
    $dc.DrawEllipse($centerFill, $centerPen, [System.Windows.Point]::new(512, 322), 53, 53)

    $sourceText = New-Text "源" "Microsoft YaHei UI" 50 $nodeBrush "Bold"
    $dc.DrawText($sourceText, [System.Windows.Point]::new(512 - ($sourceText.WidthIncludingTrailingWhitespace / 2), 281))

    $white = [System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromRgb(247, 251, 255))
    $title = New-Text "音源桥" "Microsoft YaHei UI" 82 $white "Bold"
    Draw-CenteredText $title 512 495

    $divider = [System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromRgb(84, 169, 255))
    $dc.DrawRoundedRectangle($divider, $null, [System.Windows.Rect]::new(449, 622, 126, 4), 2, 2)

    $english = New-Text "M U S I C   S O U R C E   B R I D G E" "Segoe UI" 17 $muted "Normal"
    Draw-CenteredText $english 512 648

    $taglineBrush = [System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromRgb(231, 241, 252))
    $tagline = New-Text "自定义音源 · 多平台聚合 · 原生曲库" "Microsoft YaHei UI" 32 $taglineBrush "Bold"
    Draw-CenteredText $tagline 512 688

    $detail = New-Text "搜索  ·  播放  ·  歌单  ·  下载  ·  曲库映射" "Microsoft YaHei UI" 23 $muted "Normal"
    Draw-CenteredText $detail 512 749

    $footerLinePen = [System.Windows.Media.Pen]::new([System.Windows.Media.SolidColorBrush]::new([System.Windows.Media.Color]::FromArgb(100, 142, 184, 230)), 1)
    $dc.DrawLine($footerLinePen, [System.Windows.Point]::new(284, 854), [System.Windows.Point]::new(740, 854))

    $footer = New-Text "SALT PLAYER CREATIVE WORKSHOP" "Segoe UI" 16 $muted "Normal"
    Draw-CenteredText $footer 512 880

    $pluginVersion = & (Join-Path $PSScriptRoot 'project-version.ps1')
    $version = New-Text "Lxs4Spw  ·  v$pluginVersion  ·  MITNC-1.0" "Segoe UI" 13 $muted "Normal"
    Draw-CenteredText $version 512 927
} finally {
    $dc.Close()
}

$render = [System.Windows.Media.Imaging.RenderTargetBitmap]::new($size, $size, $dpi, $dpi, [System.Windows.Media.PixelFormats]::Pbgra32)
$render.Render($visual)
$encoder = [System.Windows.Media.Imaging.PngBitmapEncoder]::new()
$encoder.Frames.Add([System.Windows.Media.Imaging.BitmapFrame]::Create($render))
$outputDir = Split-Path -Parent $Output
if (-not (Test-Path -LiteralPath $outputDir)) { New-Item -ItemType Directory -Path $outputDir | Out-Null }
$stream = [IO.File]::Open($Output, [IO.FileMode]::Create, [IO.FileAccess]::Write)
try {
    $encoder.Save($stream)
} finally {
    $stream.Dispose()
}

$length = (Get-Item -LiteralPath $Output).Length
if ($length -ge 1048576) { throw "Preview exceeds the Steam Workshop 1 MB limit: $length bytes" }
Write-Output ("{0}  {1} bytes" -f $Output, $length)
