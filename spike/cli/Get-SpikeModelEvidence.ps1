# Lists the model IDs found in the newest Copilot session and log files. Windows PowerShell 5.1, ASCII only.
#
#   .\Get-SpikeModelEvidence.ps1                      newest session events + newest log
#   .\Get-SpikeModelEvidence.ps1 -OutputFile .\out\run-A.jsonl   also a saved -p JSON output
#   .\Get-SpikeModelEvidence.ps1 -Show                print the matching lines (cut to 300 characters)
# Reads only local files under ~\.copilot (or COPILOT_HOME).
param(
    [string]$OutputFile = '',
    [switch]$Show
)
$home1 = $env:COPILOT_HOME
if (-not $home1) { $home1 = Join-Path $env:USERPROFILE '.copilot' }
$pattern = '(claude|gpt|gemini|grok|kimi|mai)-[A-Za-z0-9][A-Za-z0-9.\-]*'

function Show-Models($file) {
    Write-Host ''
    Write-Host ('== ' + $file)
    $m = Select-String -LiteralPath $file -Pattern $pattern -AllMatches
    if (-not $m) { Write-Host '   no model IDs found'; return }
    $ids = $m | ForEach-Object { $_.Matches } | ForEach-Object { $_.Value.TrimEnd('.', '-') }
    $ids | Group-Object | Sort-Object Count -Descending | Format-Table Name, Count -AutoSize
    if ($Show) {
        $m | Select-Object -First 25 | ForEach-Object {
            $t = $_.Line
            if ($t.Length -gt 300) { $t = $t.Substring(0, 300) }
            Write-Host ('   line ' + $_.LineNumber + ': ' + $t)
        }
    }
}

if ($OutputFile) {
    if (Test-Path -LiteralPath $OutputFile) { Show-Models $OutputFile } else { Write-Host "Not found: $OutputFile" }
}
$sessions = Join-Path $home1 'session-state'
if (Test-Path -LiteralPath $sessions) {
    $d = Get-ChildItem -LiteralPath $sessions -Directory | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($d) {
        $ev = Join-Path $d.FullName 'events.jsonl'
        if (Test-Path -LiteralPath $ev) { Show-Models $ev } else { Write-Host ("No events.jsonl in " + $d.FullName) }
    }
} else { Write-Host "No session-state folder at $sessions" }
$logs = Join-Path $home1 'logs'
if (Test-Path -LiteralPath $logs) {
    $f = Get-ChildItem -LiteralPath $logs -File | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($f) { Show-Models $f.FullName }
} else { Write-Host "No logs folder at $logs" }
