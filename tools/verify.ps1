[CmdletBinding()]
param(
    [switch] $Live
)

function ConvertFrom-ManifestText {
    param([Parameter(Mandatory = $true)] [string] $Text)

    $values = @{}
    $currentKey = $null
    foreach ($line in ($Text -split "\r?\n")) {
        if ($line.StartsWith(' ')) {
            if ($null -ne $currentKey) {
                $values[$currentKey] += $line.Substring(1)
            }
            continue
        }
        if ($line -match '^([^:]+): (.*)$') {
            $currentKey = $Matches[1]
            $values[$currentKey] = $Matches[2]
            continue
        }
        $currentKey = $null
    }
    return $values
}

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    if ($Live) { $env:SPW_LX_LIVE = '1' } else { Remove-Item Env:SPW_LX_LIVE -ErrorAction SilentlyContinue }

    $buildText = Get-Content -LiteralPath (Join-Path $root 'build.gradle.kts') -Raw
    $projectVersion = & (Join-Path $PSScriptRoot 'project-version.ps1')
    $openSourceMatch = [regex]::Match($buildText, 'PluginOpenSourceUrl\s*=\s*"([^"]+)"')
    if (-not $openSourceMatch.Success) { throw 'PluginOpenSourceUrl is absent from the spmod configuration' }
    $openSourceUrl = $openSourceMatch.Groups[1].Value

    & pwsh -NoProfile -File (Join-Path $root 'tools\verify-lx-compat.ps1')
    if ($LASTEXITCODE -ne 0) { throw "LX compatibility verification failed with exit code $LASTEXITCODE" }

    & .\gradlew.bat --no-daemon --console=plain clean test plugin
    if ($LASTEXITCODE -ne 0) { throw "Gradle verification failed with exit code $LASTEXITCODE" }

    $artifacts = @(Get-ChildItem -LiteralPath (Join-Path $root 'build\libs') -Filter '*.spmod' -File)
    if ($artifacts.Count -ne 1) {
        throw "Expected exactly one SPW package in build\libs, found $($artifacts.Count)"
    }
    $artifact = $artifacts[0]
    if (-not $artifact.Name.EndsWith("-$projectVersion.spmod", [StringComparison]::Ordinal)) {
        throw "Package name does not contain project version $projectVersion"
    }

    $requiredEntries = @(
        'classes/META-INF/MANIFEST.MF',
        'classes/META-INF/extensions.idx',
        'classes/preference_config.json',
        'classes/lx-runtime-profile.json',
        'LICENSE',
        'THIRD_PARTY_NOTICES.md',
        'lib/js-language-25.0.1.jar',
        'lib/sqlite-jdbc-3.41.2.2.jar',
        'classes/com/lxs4spw/lx/ui/host/LxHostUi.class',
        'classes/com/lxs4spw/lx/ui/host/HostUiEntry.class',
        'classes/com/lxs4spw/lx/ui/host/LxPagesKt.class',
        'classes/com/lxs4spw/lx/ui/host/LxWorkspaceSession.class',
        'classes/io/github/gaboron/spwhooks/navigation/HostUiDiscovery.class',
        'classes/io/github/gaboron/spwhooks/navigation/HostBytecodeIndex.class',
        'classes/io/github/gaboron/spwhooks/Members.class',
        'classes/com/lxs4spw/lx/download/DownloadManager.class',
        'classes/com/lxs4spw/lx/lyrics/LyricService.class',
        'classes/com/lxs4spw/lx/download/AudioMetadataWriter.class',
        'classes/com/lxs4spw/lx/library/MappingService.class',
        'classes/com/lxs4spw/lx/library/CoverService.class',
        'classes/com/lxs4spw/lx/host/HostCoverHook.class',
        'classes/com/lxs4spw/lx/host/HostCoverImageLoaderHook.class',
        'classes/com/lxs4spw/lx/host/CoverDiagnostics.class',
        'classes/com/lxs4spw/lx/host/HostPlaybackCoverHook.class',
        'classes/com/lxs4spw/lx/host/HostCompatibility.class',
        'classes/com/lxs4spw/lx/playback/SpwLyricsCompat.class',
        'classes/com/lxs4spw/lx/stream/StreamServer.class',
        'classes/com/lxs4spw/lx/catalog/CatalogSearch$PlaylistResult.class',
        'classes/com/lxs4spw/lx/playback/LxPlaybackExtension.class'
    )

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($artifact.FullName)
    try {
        foreach ($name in $requiredEntries) {
            if ($null -eq $zip.GetEntry($name)) { throw "Package is missing required entry: $name" }
        }

        $manifestEntry = $zip.GetEntry('classes/META-INF/MANIFEST.MF')
        $manifestReader = [IO.StreamReader]::new($manifestEntry.Open())
        try {
            $manifest = ConvertFrom-ManifestText -Text $manifestReader.ReadToEnd()
        } finally {
            $manifestReader.Dispose()
        }

        $expectedManifest = [ordered]@{
            'Plugin-Class' = 'com.lxs4spw.lx.LxPlugin'
            'Plugin-Id' = 'com.lxs4spw.lx.source'
            'Plugin-Name' = 'LX Music 音源桥'
            'Plugin-Version' = $projectVersion
            'Plugin-Provider' = 'Lxs4Spw'
            'Plugin-Has-Config' = 'true'
            'Plugin-Permissions' = 'class-transform,library-read'
            'Plugin-Open-Source-Url' = $openSourceUrl
            'Multi-Release' = 'true'
        }
        foreach ($entry in $expectedManifest.GetEnumerator()) {
            if (-not $manifest.ContainsKey($entry.Key)) { throw "Package manifest is missing $($entry.Key)" }
            if ($manifest[$entry.Key] -ne $entry.Value) {
                throw "Package manifest $($entry.Key) is '$($manifest[$entry.Key])', expected '$($entry.Value)'"
            }
        }

        $runtimeJars = @($zip.Entries | Where-Object { $_.FullName -match '^lib/.+\.jar$' })
        if ($runtimeJars.Count -eq 0) { throw 'Package does not contain runtime JARs under lib' }

        $licenseEntry = $zip.GetEntry('LICENSE')
        $licenseReader = [IO.StreamReader]::new($licenseEntry.Open())
        try {
            $licenseText = $licenseReader.ReadToEnd()
        } finally {
            $licenseReader.Dispose()
        }
        if (-not $licenseText.Contains('MIT + NO CLAUDE License (MITNC-1.0)')) {
            throw 'Package license does not declare MITNC-1.0'
        }
        if (-not $licenseText.Contains('SPDX-License-Identifier: LicenseRef-MITNC-1.0')) {
            throw 'Package license lacks the MITNC-1.0 SPDX identifier'
        }
        $extensionEntry = $zip.GetEntry('classes/META-INF/extensions.idx')
        $reader = [IO.StreamReader]::new($extensionEntry.Open())
        try {
            $extensionIndex = $reader.ReadToEnd()
        } finally {
            $reader.Dispose()
        }
        if (-not $extensionIndex.Contains('com.lxs4spw.lx.playback.LxPlaybackExtension')) {
            throw 'Playback extension is absent from the PF4J index'
        }
    } finally {
        $zip.Dispose()
    }

    $hash = Get-FileHash -LiteralPath $artifact.FullName -Algorithm SHA256
    Write-Output ("{0}  {1} bytes  SHA256={2}" -f $artifact.FullName, $artifact.Length, $hash.Hash)
} finally {
    Pop-Location
}
