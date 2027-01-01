[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$compat = Join-Path $root 'compatibility\lx-music'
$indexPath = Join-Path $compat 'index.json'
$contractPath = Join-Path $compat 'contract.v2.0.0.json'
$profilePath = Join-Path $root 'src\main\resources\lx-runtime-profile.json'
foreach ($file in @($indexPath, $contractPath, $profilePath)) {
    if (-not (Test-Path -LiteralPath $file)) { throw "Missing compatibility file: $file" }
}
$index = Get-Content -LiteralPath $indexPath -Raw | ConvertFrom-Json
$contract = Get-Content -LiteralPath $contractPath -Raw | ConvertFrom-Json
$profile = Get-Content -LiteralPath $profilePath -Raw | ConvertFrom-Json
foreach ($tag in @($index.latestStable, $index.previousStable)) {
    if ($tag -notmatch '^v\d+\.\d+\.\d+$') { throw "Invalid stable tag: $tag" }
    $baselinePath = Join-Path $compat "baselines\$tag.json"
    if (-not (Test-Path -LiteralPath $baselinePath)) { throw "Missing baseline: $baselinePath" }
    $baseline = Get-Content -LiteralPath $baselinePath -Raw | ConvertFrom-Json
    if ($baseline.tag -ne $tag) { throw "Baseline tag mismatch: $tag" }
    if ($baseline.protocolVersion -ne $contract.protocolVersion) { throw "Protocol mismatch in $tag" }
    foreach ($entry in $baseline.files.PSObject.Properties) {
        if ($entry.Value -notmatch '^[0-9A-F]{64}$') { throw "Invalid SHA-256 for $tag $($entry.Name)" }
    }
}
if ($index.latestStable -ne $profile.latestStable) { throw 'Index and runtime profile latestStable differ' }
if ($index.previousStable -ne $profile.previousStable) { throw 'Index and runtime profile previousStable differ' }
if ($contract.protocolVersion -ne $profile.protocolVersion) { throw 'Contract and runtime profile protocol version differ' }
if (($contract.sourceRules | ConvertTo-Json -Depth 12 -Compress) -ne ($profile.sourceRules | ConvertTo-Json -Depth 12 -Compress)) {
    throw 'Contract and runtime profile source rules differ'
}
foreach ($source in @('kw', 'kg', 'tx', 'wy', 'mg', 'local')) {
    if (-not $profile.sourceRules.PSObject.Properties.Name.Contains($source)) { throw "Runtime profile lacks source rule: $source" }
}
try { $due = [DateTimeOffset]::Parse($profile.nextAuditDue) } catch { throw "Invalid nextAuditDue: $($profile.nextAuditDue)" }
if ([DateTimeOffset]::UtcNow -gt $due) {
    Write-Warning "LX compatibility audit is due since $($profile.nextAuditDue)"
}
Write-Output "LX compatibility OK: latest=$($index.latestStable) previous=$($index.previousStable) protocol=$($contract.protocolVersion) nextAudit=$($profile.nextAuditDue)"
