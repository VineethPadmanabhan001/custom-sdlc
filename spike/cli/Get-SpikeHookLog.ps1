# Shows the spike hook log as a table. Windows PowerShell 5.1, ASCII only.
#
#   .\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a            last 20 lines
#   .\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Last 5 -Full   also the raw stdin and the environment fields
#   .\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Count      only the number of lines
param(
    [string]$Repo = '.',
    [int]$Last = 20,
    [switch]$Full,
    [switch]$Count
)
$log = Join-Path $Repo 'out\hook-log.jsonl'
if (-not (Test-Path -LiteralPath $log)) {
    Write-Host "No log yet: $log"
    if ($Count) { Write-Host 'Lines: 0' }
    return
}
$lines = @(Get-Content -LiteralPath $log | Where-Object { $_.Trim() })
Write-Host ('Lines in log: ' + $lines.Count)
if ($Count) { return }
$recs = @()
foreach ($l in ($lines | Select-Object -Last $Last)) {
    try { $recs += ($l | ConvertFrom-Json) } catch { Write-Host ('Unreadable line: ' + $l) }
}
$recs | Format-Table time, event, variant, toolName, decision, cmd, path, agentFields -AutoSize -Wrap
if ($recs.Count -gt 0) {
    $r = $recs[$recs.Count - 1]
    Write-Host 'Latest line, environment:'
    Write-Host ('  psVersion=' + $r.psVersion + '  languageMode=' + $r.languageMode + '  stdinMethod=' + $r.stdinMethod + '  elapsedMs=' + $r.elapsedMs)
    Write-Host ('  executionPolicy=' + $r.executionPolicy)
    Write-Host ('  payloadKeys=' + $r.payloadKeys)
}
if ($Full) {
    foreach ($r in $recs) {
        Write-Host ''
        Write-Host ('[' + $r.time + '] ' + $r.event + ' ' + $r.toolName + ' -> ' + $r.decision)
        Write-Host ('  copilotEnvNames=' + $r.copilotEnvNames)
        Write-Host ('  raw=' + $r.raw)
    }
}
