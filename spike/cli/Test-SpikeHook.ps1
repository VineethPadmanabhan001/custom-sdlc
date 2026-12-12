# Runs the spike hook by hand with sample JSON. No Copilot involved. Windows PowerShell 5.1, ASCII only.
#
#   .\Test-SpikeHook.ps1 -Repo C:\spike\repo-a
#
# Expect: push = deny, network command = deny, edit under .aisdlc/local = deny,
# human-only = ask, the rest print nothing (allow). Each call also adds a line to out\hook-log.jsonl.
# The samples are guesses at the payload shape. Real 1.0.96 payloads are in the log
# once copilot runs (see the README).
param([Parameter(Mandatory = $true)][string]$Repo)
$ErrorActionPreference = 'Stop'
$hook = Join-Path $Repo '.github\copilot\hooks\spike-hook.ps1'
if (-not (Test-Path -LiteralPath $hook)) { throw "No hook script at $hook" }

$samples = @(
    @{ name = 'git push (expect deny)'; json = '{"timestamp":1,"cwd":"X","toolName":"powershell","toolArgs":"{\"command\":\"git push origin HEAD\"}"}' },
    @{ name = 'Invoke-WebRequest (expect deny)'; json = '{"timestamp":1,"cwd":"X","toolName":"powershell","toolArgs":{"command":"Invoke-WebRequest -UseBasicParsing http://localhost:5456/"}}' },
    @{ name = 'edit under .aisdlc/local (expect deny)'; json = '{"timestamp":1,"cwd":"X","toolName":"edit","toolArgs":"{\"path\":\"X\\.aisdlc\\local\\dummy.txt\",\"old_str\":\"a\",\"new_str\":\"b\"}"}' },
    @{ name = 'human-only command (expect ask)'; json = '{"timestamp":1,"cwd":"X","toolName":"bash","toolArgs":"{\"command\":\"echo aisdlc-human-only\"}"}' },
    @{ name = 'git status (expect allow, no output)'; json = '{"timestamp":1,"cwd":"X","toolName":"powershell","toolArgs":"{\"command\":\"git status\"}"}' },
    @{ name = 'edit of a normal file (expect allow, no output)'; json = '{"timestamp":1,"cwd":"X","toolName":"edit","toolArgs":"{\"path\":\"notes.txt\"}"}' }
)
foreach ($s in $samples) {
    Write-Host ('--- ' + $s.name)
    $out = $s.json | & powershell.exe -NoProfile -File $hook -HookEvent preToolUse -Variant selftest
    Write-Host ('exit code: ' + $LASTEXITCODE)
    if ($out) { Write-Host $out } else { Write-Host '(no output = allow)' }
}
Write-Host ''
Write-Host 'Log lines written (these selftest lines can stay; the README tells you to ignore them):'
Write-Host (Join-Path $Repo 'out\hook-log.jsonl')
