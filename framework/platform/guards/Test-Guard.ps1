# Runs guards/test-vectors.json against guards/guard.ps1, one process per case.
# Usage:  pwsh -NoProfile -File Test-Guard.ps1 [-Shell pwsh] [-Filter <text>] [-Quiet]
# Windows PowerShell 5.1 syntax; ASCII only. The script is run with the shell you name (default: pwsh when it is on
# PATH, else powershell). Where the execution policy blocks script files, this cannot run, and nothing here works
# around that.
param(
    [string]$Shell = '',
    [string]$GuardScript = '',
    [string]$Vectors = '',
    [string]$Filter = '',
    [switch]$Quiet
)
$ErrorActionPreference = 'Stop'

$here = $PSScriptRoot
if (-not $here) { $here = Split-Path -Parent $MyInvocation.MyCommand.Path }
if (-not $GuardScript) { $GuardScript = Join-Path $here 'guard.ps1' }
$GuardScript = (Resolve-Path -LiteralPath $GuardScript).Path
if (-not $Vectors) { $Vectors = Join-Path $here 'test-vectors.json' }
if (-not $Shell) {
    if (Get-Command pwsh -ErrorAction SilentlyContinue) { $Shell = 'pwsh' } else { $Shell = 'powershell' }
}

function ConvertTo-Plain($Node, [string]$Root) {
    if ($Node -is [string]) { return $Node.Replace('{repo}', $Root) }
    if ($Node -is [datetime]) { return $Node.ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }
    if ($Node -is [System.Management.Automation.PSCustomObject]) {
        $o = [ordered]@{}
        foreach ($p in $Node.PSObject.Properties) { $o[$p.Name] = ConvertTo-Plain $p.Value $Root }
        return $o
    }
    if ($Node -is [array]) {
        $list = @()
        foreach ($x in $Node) { $list += , (ConvertTo-Plain $x $Root) }
        return , $list
    }
    return $Node
}

$doc = Get-Content -Raw -LiteralPath $Vectors -Encoding UTF8 | ConvertFrom-Json
# PowerShell 7 turns ISO strings into dates; hand the script the time as text again.
$nowText = ConvertTo-Plain $doc.now ''
$base = Join-Path ([System.IO.Path]::GetTempPath()) ('aisdlc-guard-test-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $base | Out-Null

$failed = 0
$ran = 0
try {
    $n = 0
    foreach ($case in $doc.cases) {
        if ($Filter -and ($case.id -notlike ('*' + $Filter + '*'))) { continue }
        $n++
        $repo = Join-Path $base ('r' + $n)
        $localDir = Join-Path $repo '.aisdlc\local'
        New-Item -ItemType Directory -Path $localDir -Force | Out-Null
        $rootText = $repo.Replace('\', '/')
        if ($null -ne $case.guard) {
            $def = $doc.guards.PSObject.Properties[[string]$case.guard].Value
            if ($def -is [string]) { $text = $def } else { $text = ((ConvertTo-Plain $def $rootText) | ConvertTo-Json -Depth 10) }
            Set-Content -LiteralPath (Join-Path $localDir 'guard.json') -Value $text -Encoding UTF8
        }
        if ($case.input -is [string]) {
            $raw = $case.input.Replace('{repo}', $rootText)
        } else {
            $obj = ConvertTo-Plain $case.input $rootText
            if (-not $obj.Contains('cwd')) { $obj['cwd'] = $rootText }
            $raw = ($obj | ConvertTo-Json -Depth 10 -Compress)
        }
        # the hook runs with the repo as its working folder
        Push-Location -LiteralPath $repo
        try {
            $out = ($raw | & $Shell -NoProfile -File $GuardScript -NowIso $nowText 2>&1 | Out-String).Trim()
            $code = $LASTEXITCODE
        } finally {
            Pop-Location
        }
        $got = 'allow'
        $reason = ''
        if ($out) {
            try {
                $j = $out | ConvertFrom-Json
                $got = [string]$j.permissionDecision
                $reason = [string]$j.permissionDecisionReason
            } catch { $got = 'unreadable output: ' + $out }
        }
        $ok = (($got -eq $case.expect) -and ($code -eq 0))
        if ($ok -and $case.PSObject.Properties['reasonContains']) {
            if (-not $reason.Contains([string]$case.reasonContains)) { $ok = $false }
        }
        $ran++
        if (-not $ok) {
            $failed++
            Write-Host ('FAIL ' + $case.id + ': expected ' + $case.expect + ', got ' + $got + ' (exit ' + $code + ') ' + $reason)
        } elseif (-not $Quiet) {
            Write-Host ('ok   ' + $case.id)
        }
    }
} finally {
    Remove-Item -LiteralPath $base -Recurse -Force -ErrorAction SilentlyContinue
}
Write-Host ('Ran ' + $ran + ' cases, ' + $failed + ' failed.')
if ($failed -gt 0) { exit 1 }

# A green run of all cases is noted in tested.txt, with what was tested. The Maven build (GuardVectorsTest) compares it
# with the files, so a change of the guard that nobody tested in this form does not stay unseen.
function Get-TextHash([string]$Path) {
    $text = [System.IO.File]::ReadAllText($Path).Replace("`r`n", "`n")
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $bytes = $sha.ComputeHash((New-Object System.Text.UTF8Encoding($false)).GetBytes($text)) } finally { $sha.Dispose() }
    return (($bytes | ForEach-Object { $_.ToString('x2') }) -join '')
}
$whole = (-not $Filter) -and ($GuardScript -eq (Join-Path $here 'guard.ps1')) -and ($Vectors -eq (Join-Path $here 'test-vectors.json'))
if ($whole) {
    $mark = 'Written by Test-Guard.ps1 after a green run of all cases. Do not edit.' + "`n" +
        'guard.ps1 ' + (Get-TextHash $GuardScript) + "`n" + 'test-vectors.json ' + (Get-TextHash $Vectors) + "`n" + 'cases ' + $ran + "`n"
    try {
        [System.IO.File]::WriteAllText((Join-Path $here 'tested.txt'), $mark, (New-Object System.Text.UTF8Encoding($false)))
        Write-Host 'Noted in tested.txt. Commit it with your change.'
    } catch { Write-Host ('tested.txt could not be written: ' + $_.Exception.Message) }
}
exit 0
