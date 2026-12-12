# Switches the hook variant in a main scratch repo. Windows PowerShell 5.1, ASCII only.
#
#   .\Use-SpikeVariant.ps1 -Repo C:\spike\repo-a -Name exec
#
# Names:
#   ps         the powershell field runs the script directly (the default)
#   exit2      like ps, but a deny is signalled with exit code 2 and stderr, not JSON
#   exec       the exec + args form, no shell
#   hooksfile  hooks live in .github\hooks\spike-hooks.json (version 1 format), and
#              settings.local.json holds only the allow rules
# Restart copilot after switching.
param(
    [Parameter(Mandatory = $true)][string]$Repo,
    [Parameter(Mandatory = $true)][ValidateSet('ps', 'exit2', 'exec', 'hooksfile')][string]$Name
)
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
if (-not $here) { $here = Split-Path -Parent $MyInvocation.MyCommand.Path }
$src = Join-Path $here ('variants\' + $Name + '.json')
$dst = Join-Path $Repo '.github\copilot\settings.local.json'
$hookFile = Join-Path $Repo '.github\hooks\spike-hooks.json'
if (-not (Test-Path -LiteralPath $dst)) { throw "Not a main scratch repo (no settings.local.json): $Repo" }

if (Test-Path -LiteralPath $hookFile) { Remove-Item -LiteralPath $hookFile -Force }
Copy-Item -LiteralPath $src -Destination $dst -Force
if ($Name -eq 'hooksfile') {
    New-Item -ItemType Directory -Force -Path (Join-Path $Repo '.github\hooks') | Out-Null
    Copy-Item -LiteralPath (Join-Path $here 'variants\hooksfile.hooks.json') -Destination $hookFile -Force
}
Write-Host "Variant '$Name' is in place in $Repo. Restart copilot."
