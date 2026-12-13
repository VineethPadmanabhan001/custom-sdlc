<#
.SYNOPSIS
Runs the grilling eval in an eval workspace, by the Copilot CLI (-Route cli) or by the SDK engine the UI uses (-Route sdk), then
grades the questions. -DryRun prints every command and starts nothing.

.DESCRIPTION
THIS SCRIPT STARTS A MODEL RUN AND USES PREMIUM REQUESTS (one for a batch run; more with -Answers). Use -DryRun to see the commands.

Both routes use the same workspace (New-EvalWorkspace.ps1), the same rendered plugin, the same answer key and the same grader.

1. Renders the platform plugin with the jar (aisdlc plugin render), so the griller carries the model of its tier. With -PluginDir the
   script copies that already rendered plugin instead (the parity eval renders once and gives it to every run).
2. In this run's copy of the plugin only, the grill skill's "disable-model-invocation" is set to false: in -p mode the CLI does not
   treat a typed "/aisdlc:grill" as a skill, so the CLI route asks the model to run it. The SDK route does not use the skill, and
   the copy stays the same on both routes. The skill's body, drive.md, the griller agent, the jar and the guards are the ones a
   developer uses.
3. Writes a small aisdlc.cmd shim into <Out>\bin and puts it first on PATH for the run, so the skills' "aisdlc" command works.
4. Sets GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true (the value the laptop checks proved; 1 did not load the hooks), then runs in the workspace:
   -Route cli:  copilot --no-auto-update -p "Run the grill skill (from the aisdlc plugin) with the argument --batch." --output-format json
                --plugin-dir <Out>\plugin ... --allow-tool for the aisdlc command and for file writes, and nothing broader.
   -Route sdk:  java -jar aisdlc-evals.jar sdk-run --workspace ... --stage grill --batch --plugin-dir <Out>\plugin --allow ... --out <Out>
                The SDK engine (1.0.34, the UI's route) starts the installed CLI, runs the stage through the stage runner, answers the
                CLI's permission requests from the same allow list (every decision is logged in <Out>\permissions.jsonl), and grades.
   With -Answers the run is not a batch run: the developer is the script. The CLI route's prompt says "You are also the developer:
   answer each question from <file>; when it has no answer, accept the recommended one." The SDK route passes --answers.
5. Saves what the run left (questions, findings, state, brief, tool log) in <Out>\run, and grades with the existing grader.
Everything is written under -Out, which must be outside the workspace and outside this project (so the agent cannot read the key or the reports).

Windows PowerShell 5.1 syntax. Run with PowerShell 7 here: pwsh -File Invoke-GrillEval.ps1 ... (no -ExecutionPolicy Bypass).

.PARAMETER Workspace
The eval workspace made by New-EvalWorkspace.ps1 (at stage 4). It must be outside this project.
.PARAMETER CliPath
Path of copilot.exe.
.PARAMETER Key
The answer key (answer-key.yaml). Must be outside the workspace.
.PARAMETER Out
The output folder. Must be outside the workspace and outside this project.
.PARAMETER Route
cli (copilot -p, the default) or sdk (aisdlc-evals sdk-run).
.PARAMETER Jar
aisdlc.jar (default: framework\aisdlc-cli\target\aisdlc.jar).
.PARAMETER GraderJar
aisdlc-evals.jar (default: framework\aisdlc-evals\target\aisdlc-evals.jar).
.PARAMETER PlatformHome
The platform folder (default: framework\platform).
.PARAMETER PluginDir
A plugin the jar already rendered (aisdlc plugin render --to ...). The script copies it to <Out>\plugin instead of rendering.
.PARAMETER Feature
The feature name (default: sample-order-status).
.PARAMETER Answers
Scripted answers of the developer (evals\grill\answers-1.yaml). Makes the run a several-rounds run instead of a batch run.
.PARAMETER AllowTool
The --allow-tool patterns (default: shell(aisdlc:*) and write). The SDK route's permission broker allows exactly these.
.PARAMETER AllowAllTools
Use --allow-all-tools instead of -AllowTool (cli route only). Only if a run is refused for permissions and nothing narrower works.
.PARAMETER MaxCredits
When above 0: --max-ai-credits (cli route) or --max-cost (sdk route).
.PARAMETER MaxSessions
sdk route: --max-sessions. 0 means none; the default -1 picks 2 for a batch run and 8 for a run with -Answers.
.PARAMETER TimeoutMinutes
Stops the run after this many minutes (default 45).
.PARAMETER Java
The java command (default: java).
.PARAMETER DryRun
Print every command and stop. Starts no model and changes nothing.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Workspace,
    [Parameter(Mandatory = $true)][string]$CliPath,
    [Parameter(Mandatory = $true)][string]$Key,
    [Parameter(Mandatory = $true)][string]$Out,
    [ValidateSet('cli', 'sdk')][string]$Route = 'cli',
    [string]$Jar = '',
    [string]$GraderJar = '',
    [string]$PlatformHome = '',
    [string]$PluginDir = '',
    [string]$Feature = 'sample-order-status',
    [string]$Answers = '',
    [string[]]$AllowTool = @('shell(aisdlc:*)', 'write'),
    [switch]$AllowAllTools,
    [int]$MaxCredits = 0,
    [int]$MaxSessions = -1,
    [int]$TimeoutMinutes = 45,
    [string]$Java = 'java',
    [switch]$DryRun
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

# In a real run a missing input stops the script; in a dry run it is only said, so the commands still show.
function Assert-Exists([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) {
        if ($DryRun) {
            Write-Step ('note: not found (a real run stops here): ' + $Path)
        }
        else {
            throw ('Not found: ' + $Path)
        }
    }
}

function Resolve-Existing([string]$Path) {
    if (Test-Path -LiteralPath $Path) {
        return (Resolve-Path -LiteralPath $Path).Path.TrimEnd('\')
    }
    return (Get-FullPath $Path)
}

$here = $PSScriptRoot
$framework = (Resolve-Path -LiteralPath (Join-Path $here '..\..')).Path.TrimEnd('\')
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $here '..\..\..')).Path.TrimEnd('\')
if ($Jar -eq '') { $Jar = Join-Path $framework 'aisdlc-cli\target\aisdlc.jar' }
if ($GraderJar -eq '') { $GraderJar = Join-Path $framework 'aisdlc-evals\target\aisdlc-evals.jar' }
if ($PlatformHome -eq '') { $PlatformHome = Join-Path $framework 'platform' }

$inputs = @($Workspace, $CliPath, $Key, $GraderJar)
if ($PluginDir -eq '') { $inputs += @($Jar, $PlatformHome) } else { $inputs += $PluginDir }
if ($Answers -ne '') { $inputs += $Answers }
foreach ($p in $inputs) {
    Assert-Exists $p
}
$ws = Resolve-Existing $Workspace
$cli = Resolve-Existing $CliPath
$keyFull = Resolve-Existing $Key
$jarFull = Resolve-Existing $Jar
$graderFull = Resolve-Existing $GraderJar
$platform = Resolve-Existing $PlatformHome
$outFull = Get-FullPath $Out
$answersFull = ''
if ($Answers -ne '') { $answersFull = Resolve-Existing $Answers }
$pluginSource = ''
if ($PluginDir -ne '') { $pluginSource = Resolve-Existing $PluginDir }

# Copilot must never run with its working folder inside the project, and the key and reports must be out of its reach.
if (Test-Inside $ws $projectRoot) {
    throw ('The workspace must be outside the project folder (' + $projectRoot + '): ' + $ws)
}
if (Test-Inside $outFull $projectRoot) {
    throw ('The output folder must be outside the project folder (' + $projectRoot + '): ' + $outFull)
}
if ((Test-Inside $outFull $ws) -or (Test-Inside $keyFull $ws)) {
    throw 'The output folder and the answer key must be outside the workspace.'
}
if ((-not $DryRun) -and (-not (Test-Path -LiteralPath (Join-Path $ws '.git')))) {
    throw ('Not a git repo: ' + $ws)
}
if ($Answers -ne '' -and (Test-Inside $answersFull $ws)) {
    throw 'The answers file must be outside the workspace.'
}
$questionsBefore = Join-Path $ws ('docs\aisdlc\' + $Feature + '\questions.json')
if (Test-Path -LiteralPath $questionsBefore) {
    throw ('The workspace already holds questions.json; make a fresh one with New-EvalWorkspace.ps1: ' + $questionsBefore)
}
if ($MaxSessions -lt 0) {
    if ($Answers -ne '') { $MaxSessions = 8 } else { $MaxSessions = 2 }
}

$javaCmd = $Java
if (-not $DryRun) {
    $javaCmd = (Get-Command $Java).Source
}

$pluginDir = Join-Path $outFull 'plugin'
$binDir = Join-Path $outFull 'bin'
$logDir = Join-Path $outFull 'logs'
$runDir = Join-Path $outFull 'run'
$jsonl = Join-Path $outFull 'copilot-output.jsonl'
$stderrFile = Join-Path $outFull 'copilot-stderr.txt'
$usageFile = Join-Path $outFull 'copilot-usage.json'
$answersCopy = Join-Path $outFull 'answers\answers.yaml'

# ---- the commands of this run ----

if ($Answers -ne '') {
    $prompt = 'Run the grill skill (from the aisdlc plugin). You are also the developer: answer each question from ' + $answersCopy +
        '; when it has no answer, accept the recommended one.'
}
else {
    $prompt = 'Run the grill skill (from the aisdlc plugin) with the argument --batch.'
}

$cliArgs = @('--no-auto-update', '-p', (Format-Arg $prompt), '--output-format', 'json',
    ('--plugin-dir=' + (Format-Arg $pluginDir)), ('--add-dir=' + (Format-Arg $pluginDir)))
if ($Answers -ne '') {
    $cliArgs += ('--add-dir=' + (Format-Arg (Split-Path -Parent $answersCopy)))
}
$cliArgs += @('--no-ask-user', '--disable-builtin-mcps',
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

$sdkArgs = @('-jar', $graderFull, 'sdk-run', '--workspace', $ws, '--feature', $Feature, '--stage', 'grill',
    '--plugin-dir', $pluginDir, '--out', $outFull, '--key', $keyFull, '--cli-path', $cli,
    '--timeout-minutes', [string]$TimeoutMinutes)
if ($Answers -ne '') {
    $sdkArgs += @('--answers', $answersFull)
}
else {
    $sdkArgs += '--batch'
}
foreach ($t in $AllowTool) {
    $sdkArgs += @('--allow', $t)
}
if ($MaxSessions -gt 0) {
    $sdkArgs += @('--max-sessions', [string]$MaxSessions)
}
if ($MaxCredits -gt 0) {
    $sdkArgs += @('--max-cost', [string]$MaxCredits)
}

$renderArgs = @('-jar', $jarFull, 'plugin', 'render', '--to', $pluginDir)
$snapshotArgs = @('-jar', $graderFull, 'snapshot', '--workspace', $ws, '--feature', $Feature, '--to', $runDir)
$gradeArgs = @('-jar', $graderFull, 'grade', '--workspace', $ws, '--feature', $Feature, '--key', $keyFull,
    '--out', $outFull, '--cli-output', $jsonl, '--cli-output', $usageFile)

if ($DryRun) {
    Write-Step ('dry run, route ' + $Route + ': nothing is started or changed')
    Write-Step ('env: AISDLC_HOME=' + $platform + '; PATH=' + $binDir + ';...; GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true')
    Write-Step ('working folder: ' + $ws)
    if ($pluginSource -ne '') {
        Write-Step ('copy the rendered plugin ' + $pluginSource + ' to ' + $pluginDir)
    }
    else {
        Write-Step ($javaCmd + ' ' + ($renderArgs -join ' '))
    }
    Write-Step ('set disable-model-invocation: false in ' + (Join-Path $pluginDir 'skills\grill\SKILL.md') + ' (this run''s copy only)')
    Write-Step ('write the shim ' + (Join-Path $binDir 'aisdlc.cmd') + ': java -jar ' + $jarFull + ' %*')
    if ($Answers -ne '' -and $Route -eq 'cli') {
        Write-Step ('copy the answers ' + $answersFull + ' to ' + $answersCopy)
    }
    if ($Route -eq 'cli') {
        Write-Step ('copilot ' + ($cliArgs -join ' ') + '   (timeout ' + $TimeoutMinutes + ' minutes; output ' + $jsonl + ')')
        Write-Step ($javaCmd + ' ' + ($snapshotArgs -join ' '))
        Write-Step ($javaCmd + ' ' + ($gradeArgs -join ' '))
    }
    else {
        Write-Step ($javaCmd + ' ' + ($sdkArgs -join ' ') + '   (sdk-run snapshots to ' + $runDir + ' and grades by itself)')
    }
    if ($Answers -ne '') {
        Write-Step 'a several-rounds run: more than one premium request'
    }
    else {
        Write-Step 'a batch run: one premium request'
    }
    return
}

$javaCmd = (Get-Command $Java).Source
foreach ($f in @($jarFull, $platform)) {
    if (($pluginSource -eq '') -and (-not (Test-Path -LiteralPath $f))) { throw ('Not found: ' + $f) }
}

New-Item -ItemType Directory -Force -Path $outFull | Out-Null

$previousHome = $env:AISDLC_HOME
$env:AISDLC_HOME = $platform
try {
    # 1. The plugin (the jar writes each agent's model from the tier in platform.yaml), or the one already rendered.
    if (Test-Path -LiteralPath $pluginDir) {
        Remove-Item -LiteralPath $pluginDir -Recurse -Force
    }
    if ($pluginSource -ne '') {
        Write-Step ('copy the rendered plugin ' + $pluginSource)
        Copy-Item -LiteralPath $pluginSource -Destination $pluginDir -Recurse
    }
    else {
        Write-Step 'render the plugin'
        $renderOut = & $javaCmd @renderArgs
        if ($LASTEXITCODE -ne 0) {
            throw ('aisdlc plugin render ended with exit code ' + $LASTEXITCODE)
        }
        foreach ($line in @($renderOut)) { Write-Host ('    ' + $line) }
    }

    # 2. -p mode does not expand a typed slash command, so this run's copy of the grill skill may be run by the model.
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

    if ($Answers -ne '' -and $Route -eq 'cli') {
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $answersCopy) | Out-Null
        Copy-Item -LiteralPath $answersFull -Destination $answersCopy -Force
    }

    # 4. Run the stage in the workspace.
    $previousPath = $env:PATH
    $previousHooks = $env:GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS
    $env:PATH = $binDir + ';' + $env:PATH
    $env:GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS = 'true'
    $runExit = $null
    try {
        if ($Route -eq 'cli') {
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
            $runExit = $proc.ExitCode
            Write-Step ('copilot exit code ' + $runExit + ' after ' + [int]((Get-Date) - $started).TotalSeconds + ' seconds')
        }
        else {
            Write-Step ('java ' + ($sdkArgs -join ' '))
            $started = Get-Date
            $previousAction = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            try {
                $sdkOut = & $javaCmd @sdkArgs
                $runExit = $LASTEXITCODE
            }
            finally {
                $ErrorActionPreference = $previousAction
            }
            foreach ($line in @($sdkOut)) { Write-Host ('    ' + $line) }
            Write-Step ('sdk-run exit code ' + $runExit + ' after ' + [int]((Get-Date) - $started).TotalSeconds + ' seconds')
            if ($runExit -ge 2) {
                throw ('sdk-run ended with exit code ' + $runExit + ' (wrong arguments or an internal error)')
            }
        }
    }
    finally {
        $env:PATH = $previousPath
        $env:GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS = $previousHooks
    }

    # 5. Keep what the run left, then grade (sdk-run did both itself).
    if ($Route -eq 'cli') {
        $snapOut = & $javaCmd @snapshotArgs
        foreach ($line in @($snapOut)) { Write-Host ('    ' + $line) }
        if (-not (Test-Path -LiteralPath $usageFile)) {
            $gradeArgs = @('-jar', $graderFull, 'grade', '--workspace', $ws, '--feature', $Feature, '--key', $keyFull,
                '--out', $outFull, '--cli-output', $jsonl)
        }
        Write-Step 'grade'
        $gradeOut = & $javaCmd @gradeArgs
        $gradeExit = $LASTEXITCODE
        foreach ($line in @($gradeOut)) { Write-Host ('    ' + $line) }
        if ($gradeExit -ne 0) {
            throw ('The grader ended with exit code ' + $gradeExit)
        }
    }
    if (($null -ne $runExit) -and ($runExit -ne 0)) {
        Write-Warning ('The run ended with exit code ' + $runExit + '; see ' + $outFull)
    }
    Write-Step ('report: ' + (Join-Path $outFull 'report.md'))
}
finally {
    $env:AISDLC_HOME = $previousHome
}
