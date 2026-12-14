<#
.SYNOPSIS
Helpers shared by New-BuildEvalWorkspace.ps1 and Invoke-BuildEval.ps1. Dot-source it; it is not run on its own.

.DESCRIPTION
Windows PowerShell 5.1 syntax. The caller sets $script:AisdlcCmd (the aisdlc.cmd shim of the sandbox user home) and
$script:Workspace (the eval workspace) before it calls Invoke-Aisdlc, Get-Stage or Invoke-Step.
#>

function Get-FullPath([string]$Path) {
    if (-not [System.IO.Path]::IsPathRooted($Path)) {
        $Path = Join-Path (Get-Location).Path $Path
    }
    return [System.IO.Path]::GetFullPath($Path).TrimEnd('\')
}

function Test-Inside([string]$Path, [string]$Folder) {
    return ($Path -ieq $Folder) -or $Path.StartsWith($Folder + '\', [System.StringComparison]::OrdinalIgnoreCase)
}

function Write-Step([string]$Text) {
    Write-Host ('[' + $script:LogTag + '] ' + $Text)
}

# Quotes an argument for Start-Process, which joins its argument list with spaces.
function Format-Arg([string]$Value) {
    if ($Value -match '[\s"]') {
        return '"' + $Value.Replace('"', '\"') + '"'
    }
    return $Value
}

# Writes UTF-8 without a byte order mark and with LF line ends, as the jar does.
function Write-TextFile([string]$Path, [string]$Text) {
    $dir = Split-Path -Parent $Path
    if (($dir -ne '') -and (-not (Test-Path -LiteralPath $dir))) {
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
    }
    $lf = $Text.Replace("`r`n", "`n")
    [System.IO.File]::WriteAllText($Path, $lf, (New-Object System.Text.UTF8Encoding($false)))
}

# Sets environment variables for a block of work. A $null value removes the variable. Returns what to give Restore-Env.
function Set-Env([hashtable]$Vars) {
    $saved = @{}
    foreach ($name in @($Vars.Keys)) {
        $saved[$name] = [System.Environment]::GetEnvironmentVariable($name, 'Process')
        [System.Environment]::SetEnvironmentVariable($name, $Vars[$name], 'Process')
    }
    return $saved
}

function Restore-Env([hashtable]$Saved) {
    foreach ($name in @($Saved.Keys)) {
        [System.Environment]::SetEnvironmentVariable($name, $Saved[$name], 'Process')
    }
}

# Runs a program (stdout and stderr together) and returns @{ Code = <exit code>; Lines = <output lines> }.
# stderr lines are read as text, so a native program that writes to stderr does not stop a script that has
# $ErrorActionPreference = 'Stop' (Windows PowerShell 5.1 turns them into errors otherwise).
function Invoke-Program([string]$Program, [string[]]$ProgramArgs, [string]$WorkDir = '') {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        if ($WorkDir -ne '') { Push-Location -LiteralPath $WorkDir }
        try {
            $raw = & $Program @ProgramArgs 2>&1
            $code = $LASTEXITCODE
        }
        finally {
            if ($WorkDir -ne '') { Pop-Location }
        }
    }
    finally {
        $ErrorActionPreference = $previous
    }
    $lines = @()
    foreach ($item in @($raw)) {
        if ($null -ne $item) { $lines += $item.ToString() }
    }
    return @{ Code = $code; Lines = $lines }
}

# Runs git in the workspace (or another folder); stops on a non-zero exit code unless -AllowFailure.
function Invoke-Git([string]$Folder, [string[]]$GitArgs, [switch]$AllowFailure) {
    $r = Invoke-Program 'git' (@('-C', $Folder) + $GitArgs)
    if (($r.Code -ne 0) -and (-not $AllowFailure)) {
        throw ('git ' + ($GitArgs -join ' ') + ' ended with exit code ' + $r.Code + ': ' + ($r.Lines -join ' | '))
    }
    return $r
}

# Runs the aisdlc command (the sandbox's aisdlc.cmd) in the workspace; returns the output lines; stops on a non-zero exit
# code unless -AllowFailure, in which case it returns the object @{ Code; Lines }.
function Invoke-Aisdlc([string[]]$CliArgs, [switch]$AllowFailure, [switch]$Quiet) {
    if (-not $Quiet) {
        Write-Step ('aisdlc ' + ($CliArgs -join ' '))
    }
    $r = Invoke-Program $script:AisdlcCmd $CliArgs $script:Workspace
    if (-not $Quiet) {
        foreach ($line in $r.Lines) { Write-Host ('    ' + $line) }
    }
    if ($AllowFailure) {
        return $r
    }
    if ($r.Code -ne 0) {
        throw ('aisdlc ' + ($CliArgs -join ' ') + ' ended with exit code ' + $r.Code + ': ' + (($r.Lines | Select-Object -First 6) -join ' | '))
    }
    return $r.Lines
}

# The one JSON object in the output of "aisdlc step" (warnings before it are ignored).
function ConvertFrom-AnswerLines([string[]]$Lines) {
    $text = ($Lines -join "`n")
    $first = $text.IndexOf('{')
    $last = $text.LastIndexOf('}')
    if (($first -lt 0) -or ($last -le $first)) {
        throw ('No JSON answer in the output: ' + $text)
    }
    return ($text.Substring($first, $last - $first + 1) | ConvertFrom-Json)
}

# The stage the feature is at, read from "aisdlc state show".
function Get-Stage([string]$Feature) {
    $r = Invoke-Aisdlc @('state', 'show', '--feature', $Feature) -AllowFailure -Quiet
    if ($r.Code -eq 0) {
        $m = [regex]::Match(($r.Lines -join "`n"), '"stage"\s*:\s*(\d+)')
        if ($m.Success) {
            return [int]$m.Groups[1].Value
        }
    }
    throw 'Cannot read the stage from "aisdlc state show".'
}

# "state advance": the human's move to the next stage. Never with --override: a failed exit check ends the eval.
function Step-Advance([string]$Feature) {
    Invoke-Aisdlc @('state', 'advance', '--feature', $Feature) | Out-Null
}

# Reads a property of a PSCustomObject, or $null when it is not there (safe under Set-StrictMode).
function Get-Prop($Object, [string]$Name) {
    if ($null -eq $Object) { return $null }
    $p = $Object.PSObject.Properties[$Name]
    if ($null -eq $p) { return $null }
    return $p.Value
}

# The sample microskills for -WithKnowledge (slice 2, WP59): the skill folders (<folder>\<skill>\SKILL.md) of $Dir.
# Stops with a clear message when the folder or its skills are missing.
function Get-KnowledgeSamples([string]$Dir) {
    if (-not (Test-Path -LiteralPath $Dir)) {
        throw ('-WithKnowledge needs the sample microskills, and they are not there: ' + $Dir +
            '. They come with the platform (platform\samples\team-kit\knowledge\, WP57). Build them first, or give -KnowledgeDir.')
    }
    $skills = @(Get-ChildItem -LiteralPath $Dir -Directory | Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'SKILL.md') })
    if ($skills.Count -eq 0) {
        throw ('-WithKnowledge needs the sample microskills, but ' + $Dir + ' holds no <skill>\SKILL.md.')
    }
    return $skills
}
