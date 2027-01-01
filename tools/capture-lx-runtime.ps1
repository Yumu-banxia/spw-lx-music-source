[CmdletBinding()]
param(
    [int] $Port = 19876,
    [string] $Output = '',
    [int] $TimeoutSeconds = 180
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if ($Output -eq '') { $Output = Join-Path $root 'compatibility\lx-music\observations\latest.json' }
$listener = [System.Net.HttpListener]::new()
$listener.Prefixes.Add("http://127.0.0.1:$Port/")
$listener.Start()
Write-Output "Waiting for LX Runtime Probe on http://127.0.0.1:$Port/lx-runtime-probe"
Write-Output 'In official LX Music import tools/lx-runtime-probe-source.js and select it as the active custom source.'
try {
    $deadline = [DateTimeOffset]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTimeOffset]::UtcNow -lt $deadline) {
        $contextTask = $listener.GetContextAsync()
        if (-not $contextTask.Wait([Math]::Min(1000, [Math]::Max(1, ($deadline - [DateTimeOffset]::UtcNow).TotalMilliseconds)))) { continue }
        $context = $contextTask.Result
        $reader = [IO.StreamReader]::new($context.Request.InputStream, [Text.Encoding]::UTF8)
        try { $body = $reader.ReadToEnd() } finally { $reader.Dispose() }
        $response = [Text.Encoding]::UTF8.GetBytes('{"ok":true}')
        $context.Response.StatusCode = 200
        $context.Response.ContentType = 'application/json; charset=utf-8'
        $context.Response.OutputStream.Write($response, 0, $response.Length)
        $context.Response.Close()
        $report = $body | ConvertFrom-Json
        if ($report.schemaVersion -ne 1 -or $report.protocolVersion -ne '2.0.0') {
            throw 'Runtime probe response does not match the expected schema or protocol version'
        }
        $wrapper = [ordered]@{
            schemaVersion = 1
            upstream = 'lyswhut/lx-music-desktop'
            captureSource = 'official-lx-music-desktop'
            capturedAt = [DateTimeOffset]::UtcNow.UtcDateTime.ToString('o')
            report = $report
        }
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Output) | Out-Null
        $wrapper | ConvertTo-Json -Depth 20 | Set-Content -LiteralPath $Output -Encoding utf8
        Write-Output "Runtime observation written: $Output"
        return
    }
    throw "Timed out waiting for the runtime probe after $TimeoutSeconds seconds"
} finally {
    $listener.Stop()
    $listener.Close()
}
