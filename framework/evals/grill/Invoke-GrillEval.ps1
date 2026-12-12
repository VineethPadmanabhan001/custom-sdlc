<#
.SYNOPSIS
Runs the batch-grilling eval in an eval workspace with the Copilot CLI, then grades the questions.

.DESCRIPTION
1. Renders the platform plugin with the jar (aisdlc plugin render), so the griller carries the model of its tier.
2. Makes the rendered plugin available to the CLI for this run only, with --plugin-dir (no install, no uninstall).
3. Writes a small aisdlc.cmd shim into <Out>\bin and puts it first on PATH for the run, so the skills' "aisdlc" command works.
4. Sets GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true (the value the laptop checks proved; 1 did not load the hooks) and runs, inside the workspace:
   copilot --no-auto-update -p "Run the grill skill (from the aisdlc plugin) with the argument --batch." --output-format json --plugin-dir <Out>\plugin ...
   with --allow-tool for the aisdlc command and for file writes, and nothing broader.
   In -p mode the CLI does not treat a typed "/aisdlc:grill" as a skill (laptop checks, CLI 1.0.96). So, in this run's
   rendered copy only, the grill skill's "disable-model-invocation" is set to false, and the prompt asks the model to
   run it. The skill's body, drive.md, the griller agent, the jar and the guards are the ones a developer uses.
5. Saves the JSONL, the CLI's usage file, stderr, the questions and findings, and runs the grader.
Everything is written under -Out, which must be outside the workspace (so the agent cannot read the key or the reports).

This script starts a model run and uses premium requests. Run it only when you mean to.

Windows PowerShell 5.1 syntax. Run with PowerShell 7 here: pwsh -File Invoke-GrillEval.ps1 ... (no -ExecutionPolicy Bypass).

.PARAMETER Workspace
The eval workspace made by New-EvalWorkspace.ps1 (at stage 4).
.PARAMETER CliPath
Path of copilot.exe.
.PARAMETER Key
The answer key (answer-key.yaml). Must be outside the workspace.
.PARAMETER Out
The output folder. Must be outside the workspace.
.PARAMETER Jar
aisdlc.jar (default: framework\aisdlc-cli\target\aisdlc.jar).
.PARAMETER GraderJar
aisdlc-evals.jar (default: framework\aisdlc-evals\target\aisdlc-evals.jar).
.PARAMETER PlatformHome
The platform folder (default: framework\platform).
.PARAMETER Feature
The feature name (default: sample-order-status).
.PARAMETER AllowTool
The --allow-tool patterns (default: shell(aisdlc:*) and write).
.PARAMETER AllowAllTools
Use --allow-all-tools instead of -AllowTool. Only if a run is refused for permissions and nothing narrower works.
.PARAMETER MaxCredits
Passes --max-ai-credits when above 0.
.PARAMETER TimeoutMinutes
Stops the CLI after this many minutes (default 45).
.PARAMETER Java
The java command (default: java).
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Workspace,
    [Parameter(Mandatory = $true)][string]$CliPath,
    [Parameter(Mandatory = $true)][string]$Key,
    [Parameter(Mandatory = $true)][string]$Out,
    [string]$Jar = '',
    [string]$GraderJar = '',
    [string]$PlatformHome = '',
    [string]$Feature = 'sample-order-status',
    [string[]]$AllowTool = @('shell(aisdlc:*)', 'write'),
    [switch]$AllowAllTools,
    [int]$MaxCredits = 0,
    [int]$TimeoutMinutes = 45,
    [string]$Java = 'java'
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'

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
    Write-Host ('[grill-eval] ' + $Text)
}

# Quotes an argument for Start-Process, which joins its argument list with spaces.
function Format-Arg([string]$Value) {
    if ($Value -match '[\s"]') {
        return '"' + $Value.Replace('"', '\"') + '"'
    }
    return $Value
}

$framework = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).Path.TrimEnd('\')
if ($Jar -eq '') { $Jar = Join-Path $framework 'aisdlc-cli\target\aisdlc.jar' }
if ($GraderJar -eq '') { $GraderJar = Join-Path $framework 'aisdlc-evals\target\aisdlc-evals.jar' }
if ($PlatformHome -eq '') { $PlatformHome = Join-Path $framework 'platform' }

foreach ($p in @($Workspace, $CliPath, $Key, $Jar, $GraderJar, $PlatformHome)) {
    if (-not (Test-Path -LiteralPath $p)) {
        throw ('Not found: ' + $p)
    }
}
$ws = (Resolve-Path -LiteralPath $Workspace).Path.TrimEnd('\')
$cli = (Resolve-Path -LiteralPath $CliPath).Path
$keyFull = (Resolve-Path -LiteralPath $Key).Path
$jarFull = (Resolve-Path -LiteralPath $Jar).Path
$graderFull = (Resolve-Path -LiteralPath $GraderJar).Path
$platform = (Resolve-Path -LiteralPath $PlatformHome).Path
$outFull = Get-FullPath $Out
if ((Test-Inside $outFull $ws) -or (Test-Inside $keyFull $ws)) {
    throw 'The output folder and the answer key must be outside the workspace.'
}
if (-not (Test-Path -LiteralPath (Join-Path $ws '.git'))) {
    throw ('Not a git repo: ' + $ws)
}
$questionsBefore = Join-Path $ws ('docs\aisdlc\' + $Feature + '\questions.json')
if (Test-Path -LiteralPath $questionsBefore) {
    throw ('The workspace already holds questions.json; make a fresh one with New-EvalWorkspace.ps1: ' + $questionsBefore)
}
$javaCmd = (Get-Command $Java).Source

New-Item -ItemType Directory -Force -Path $outFull | Out-Null
$pluginDir = Join-Path $outFull 'plugin'
$binDir = Join-Path $outFull 'bin'
$logDir = Join-Path $outFull 'logs'
$jsonl = Join-Path $outFull 'copilot-output.jsonl'
$stderrFile = Join-Path $outFull 'copilot-stderr.txt'
$usageFile = Join-Path $outFull 'copilot-usage.json'

# 1. Render the plugin (the jar writes each agent's model from the tier in platform.yaml).
if (Test-Path -LiteralPath $pluginDir) {
    Remove-Item -LiteralPath $pluginDir -Recurse -Force
}
$previousHome = $env:AISDLC_HOME
$env:AISDLC_HOME = $platform
try {
    Write-Step 'render the plugin'
    $renderOut = & $javaCmd -jar $jarFull plugin render --to $pluginDir
    if ($LASTEXITCODE -ne 0) {
        throw ('aisdlc plugin render ended with exit code ' + $LASTEXITCODE)
    }
    foreach ($line in @($renderOut)) { Write-Host ('    ' + $line) }

    # 2b. -p mode does not expand a typed slash command, so this run's copy of the grill skill may be run by the model.
    $grillSkill = Join-Path $pluginDir 'skills\grill\SKILL.md'
    $skillText = [System.IO.File]::ReadAllText($grillSkill)
    if ($skillText -notmatch '(?m)^disable-model-invocation: true\r?$') {
        throw ('Expected "disable-model-invocation: true" in ' + $grillSkill)
    }
    $skillText = [regex]::Replace($skillText, '(?m)^disable-model-invocation: true(\r?)$', 'disable-model-invocation: false$1')
    [System.IO.File]::WriteAllText($grillSkill, $skillText, (New-Object System.Text.UTF8Encoding($false)))
    Write-Host '    grill skill: model invocation allowed in this run''s copy only'

    # 3. The shim that makes "aisdlc" a command for the skills and agents.
    New-Item -ItemType Directory -Force -Path $binDir | Out-Null
    $shim = '@echo off' + "`r`n" + '"' + $javaCmd + '" -jar "' + $jarFull + '" %*' + "`r`n"
    Set-Content -LiteralPath (Join-Path $binDir 'aisdlc.cmd') -Value $shim -Encoding Ascii

    # 4. Run the CLI in the workspace.
    $cliArgs = @('--no-auto-update', '-p', (Format-Arg 'Run the grill skill (from the aisdlc plugin) with the argument --batch.'),
        '--output-format', 'json',
        ('--plugin-dir=' + (Format-Arg $pluginDir)), ('--add-dir=' + (Format-Arg $pluginDir)),
        '--no-ask-user', '--disable-builtin-mcps',
        ('--log-dir=' + (Format-Arg $logDir)), ('--usage-output-file=' + (Format-Arg $usageFile)))
    if ($AllowAllTools) {
        $cliArgs += '--allow-all-tools'
    }
    else {
        foreach ($t in $AllowTool) {
            $cliArgs += ('--allow-tool=' + (Format-Arg $t))
        }
    }
    if ($MaxCredits -gt 0) {
        $cliArgs += ('--max-ai-credits=' + $MaxCredits)
    }

    $previousPath = $env:PATH
    $previousHooks = $env:GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS
    $env:PATH = $binDir + ';' + $env:PATH
    $env:GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS = 'true'
    $cliExit = $null
    try {
        Write-Step ('copilot ' + ($cliArgs -join ' '))
        $started = Get-Date
        $proc = Start-Process -FilePath $cli -ArgumentList $cliArgs -WorkingDirectory $ws -NoNewWindow -PassThru `
            -RedirectStandardOutput $jsonl -RedirectStandardError $stderrFile
        $null = $proc.Handle
        $finished = $proc.WaitForExit($TimeoutMinutes * 60 * 1000)
        if (-not $finished) {
            Write-Warning ('The CLI did not finish in ' + $TimeoutMinutes + ' minutes; stopping the process I started.')
            Stop-Process -Id $proc.Id -Force
            $proc.WaitForExit()
        }
        $cliExit = $proc.ExitCode
        Write-Step ('copilot exit code ' + $cliExit + ' after ' + [int]((Get-Date) - $started).TotalSeconds + ' seconds')
    }
    finally {
        $env:PATH = $previousPath
        $env:GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS = $previousHooks
    }

    # 5. Keep what the run left, then grade.
    $runDir = Join-Path $outFull 'run'
    New-Item -ItemType Directory -Force -Path $runDir | Out-Null
    $featureDir = Join-Path $ws ('docs\aisdlc\' + $Feature)
    foreach ($name in @('questions.json', 'questions.md', 'findings.json')) {
        $src = Join-Path $featureDir $name
        if (Test-Path -LiteralPath $src) {
            Copy-Item -LiteralPath $src -Destination (Join-Path $runDir $name) -Force
        }
    }
    (& git -C $ws status --porcelain) | Set-Content -LiteralPath (Join-Path $runDir 'git-status.txt') -Encoding Ascii

    $gradeArgs = @('-jar', $graderFull, 'grade', '--workspace', $ws, '--feature', $Feature, '--key', $keyFull,
        '--out', $outFull, '--cli-output', $jsonl)
    if (Test-Path -LiteralPath $usageFile) {
        $gradeArgs += @('--cli-output', $usageFile)
    }
    Write-Step 'grade'
    $gradeOut = & $javaCmd @gradeArgs
    $gradeExit = $LASTEXITCODE
    foreach ($line in @($gradeOut)) { Write-Host ('    ' + $line) }
    if ($gradeExit -ne 0) {
        throw ('The grader ended with exit code ' + $gradeExit)
    }
    if (($null -ne $cliExit) -and ($cliExit -ne 0)) {
        Write-Warning ('The CLI ended with exit code ' + $cliExit + '; see ' + $stderrFile)
    }
    Write-Step ('report: ' + (Join-Path $outFull 'report.md'))
}
finally {
    $env:AISDLC_HOME = $previousHome
}
