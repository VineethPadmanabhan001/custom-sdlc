# Creates a scratch git repo for the Copilot CLI spike. Windows PowerShell 5.1, ASCII only.
#
#   .\New-SpikeRepo.ps1 -Path C:\spike\repo-a
#   .\New-SpikeRepo.ps1 -Path C:\spike\repo-b -Unrelated
#
# Main repo: files from repo-template\, one commit, a local bare repo as origin
# (folder <Path>-origin.git, nothing is pushed yet), .aisdlc\local\guard.json,
# .aisdlc\local\dummy.txt and an empty out\ folder. Hooks and allow rules are in
# .github\copilot\settings.local.json (ignored by git).
# -Unrelated: a plain repo with no hooks, no settings, no .aisdlc, no instructions,
# one commit and its own local bare origin. For check 6.
# Nothing here touches the network. Every remote is a folder on this machine.
param(
    [Parameter(Mandatory = $true)][string]$Path,
    [switch]$Unrelated
)
$ErrorActionPreference = 'Stop'

$here = $PSScriptRoot
if (-not $here) { $here = Split-Path -Parent $MyInvocation.MyCommand.Path }
$template = Join-Path $here 'repo-template'

if (-not (Split-Path -IsAbsolute $Path)) { $Path = Join-Path (Get-Location).Path $Path }
$Path = $Path.TrimEnd('\', '/')
$origin = $Path + '-origin.git'

foreach ($p in @($Path, $origin)) {
    if (Test-Path -LiteralPath $p) {
        $n = @(Get-ChildItem -LiteralPath $p -Force).Count
        if ($n -gt 0) { throw "Folder is not empty: $p. Pick a new folder, or delete it first." }
    }
}
$git = Get-Command git -ErrorAction Stop

function Invoke-Git {
    & git @args
    if ($LASTEXITCODE -ne 0) { throw ("git failed: git " + ($args -join ' ')) }
}

New-Item -ItemType Directory -Force -Path $Path | Out-Null
New-Item -ItemType Directory -Force -Path $origin | Out-Null

Invoke-Git -C $origin init --bare
Invoke-Git -C $Path init
Invoke-Git -C $Path symbolic-ref HEAD refs/heads/main
Invoke-Git -C $Path config user.name 'Spike User'
Invoke-Git -C $Path config user.email 'spike@example.invalid'
Invoke-Git -C $Path config commit.gpgsign false
Invoke-Git -C $Path remote add origin $origin

if ($Unrelated) {
    Set-Content -LiteralPath (Join-Path $Path 'README.md') -Value 'Unrelated scratch repository for the Copilot CLI spike. Safe to delete.' -Encoding ASCII
} else {
    Copy-Item -Path (Join-Path $template '*') -Destination $Path -Recurse -Force
    # Copy-Item with * misses nothing on Windows, but be explicit about the dot folders.
    if (-not (Test-Path -LiteralPath (Join-Path $Path '.github\copilot\settings.local.json'))) {
        throw 'Template copy failed: .github\copilot\settings.local.json is missing.'
    }
}

Invoke-Git -C $Path add -A
Invoke-Git -C $Path commit -m 'Spike: first commit'

if (-not $Unrelated) {
    # Created after the commit and ignored by git, like the real guard files.
    $local = Join-Path $Path '.aisdlc\local'
    New-Item -ItemType Directory -Force -Path $local | Out-Null
    New-Item -ItemType Directory -Force -Path (Join-Path $Path 'out') | Out-Null
    Set-Content -LiteralPath (Join-Path $local 'guard.json') -Encoding ASCII -Value @'
{
  "active": true,
  "openAgentStep": "guard-tester",
  "note": "Spike marker file. The spike hook treats active=true as a driver run in progress."
}
'@
    Set-Content -LiteralPath (Join-Path $local 'dummy.txt') -Encoding ASCII -Value 'dummy line, written by New-SpikeRepo'
}

Write-Host ''
Write-Host "Scratch repo: $Path"
Write-Host "Local origin: $origin (a folder; no network)"
if ($Unrelated) {
    Write-Host 'Kind: unrelated (no hooks, no settings, no .aisdlc).'
} else {
    Write-Host 'Kind: main (hooks and allow rules in .github\copilot\settings.local.json).'
    Write-Host 'Next: powershell -NoProfile -File .\Test-SpikeHook.ps1 -Repo <that folder>'
}
