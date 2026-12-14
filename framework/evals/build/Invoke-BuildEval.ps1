<#
.SYNOPSIS
Runs the 1b build eval (build-e2e) in a workspace made by New-BuildEvalWorkspace.ps1: the planner, then the builder and the
reviewer for each phase, with the Copilot CLI, and the jar-only stages in between. Then it grades the result.

.DESCRIPTION
THIS SCRIPT STARTS MODEL RUNS AND USES PREMIUM REQUESTS. A full run costs about 1 + 2 x phases (the planner once, the builder
and the reviewer once for each phase); -MaxPhases 1 is the smoke run (3). Run it only when you mean to. -DryRun prints the
command lines and starts nothing.

The run, in order (the script is "the developer" for everything that is not an agent):
  stage 6   model run "plan"                           -> state advance
  stage 7   jar only: step, pr record 101              -> state advance
  for each phase N:
  stage 8   model run "build-pN"                       -> state advance
  stage 9   model run "review-pN"                      -> state advance
  stage 10  jar only: step, pr record 101+N            -> state advance
  stage 11  jar only: step                             -> state advance
  stage 12  the retro: jar only (step) when "retro --evidence" shows no new signal; else model run "retro"
                                                         -> state advance (complete)
  then      aisdlc precheck --force on the top branch (as the human), and the grader.
After each model run the script runs "aisdlc step" once, as the developer would, and needs "done" before it advances.
Between stages it runs "aisdlc state advance" without --override: a stage whose exit check fails ends the eval.
One human step is done for the developer: "export-questions" (a builder or the reviewer raised a question for a BA or an
API designer after the clarifications were locked; 1b spec 8.3 item 7). The script exports the questions, nobody answers
them, and a model run the jar ended with that step is run once more (one more premium request; at most twice a stage).
Nothing else is run again after a failure: a stop, a model run that fails or times out, any other human step, or a refused
advance ends the eval at once, and what exists is graded.

Each model run is one CLI -p call:
  copilot --no-auto-update -p "<prompt>" --output-format json --plugin-dir=<copy> --add-dir=<copy> --no-ask-user
          --disable-builtin-mcps --log-dir=<Out>\logs\<run> --usage-output-file=<Out>\usage-<run>.json
          --allow-tool=shell(aisdlc:*) --allow-tool=shell(git status) --allow-tool=shell(git diff:*)
          --allow-tool=shell(git show:*) --allow-tool=shell(git log:*) --allow-tool=write  [--max-ai-credits=<n>]
- <copy> is a copy of the plugin that setup rendered into the sandbox user home (userhome\plugins\aisdlc), made for this run
  only. In that copy, and only for this run's stage skill, "disable-model-invocation" is set to false: -p does not expand a
  typed slash command, so the prompt asks the model to run the skill by name. The sandbox's own plugin is never changed.
- The run uses the normal Copilot home (no COPILOT_HOME, no USERPROFILE change): nothing is installed into it.
- GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true makes the repo's guard hooks load in -p mode (the value 1 does not).
- The sandbox's bin folder (aisdlc.cmd, made by setup) is first on PATH for the run, AISDLC_USER_HOME points at the sandbox user
  home, and JAVA_HOME at JDK 25 for the service build.
- No --model is passed: the agents run on the tier models the plugin carries.
- There is no mvnw permission: agents build only through "aisdlc test", and the jar runs Maven.

-WithKnowledge (slice 2, WP59): the workspace was made with New-BuildEvalWorkspace.ps1 -WithKnowledge, so the sandbox team
kit holds the sample microskills and setup put them in the catalogue. The run itself is the same; the switch says which run
this is, and the script stops when it and run.json disagree ("knowledge": true), so a run with the knowledge is never
taken for one without it. Without the switch, and with a workspace made without it, nothing changes.

Windows PowerShell 5.1 syntax. Run with PowerShell 7 here: pwsh -File Invoke-BuildEval.ps1 ... (no -ExecutionPolicy Bypass).

.PARAMETER RunDir
The run folder printed by New-BuildEvalWorkspace.ps1 (it holds run.json).
.PARAMETER CliPath
Path of copilot.exe.
.PARAMETER Jdk25Home
JDK 25 for the service build (default: the environment variable AISDLC_JDK25).
.PARAMETER Key
The key (expect.yaml; default: next to this script). It must be outside the workspace.
.PARAMETER Out
The output folder (default: <RunDir>\out). It must be outside the workspace.
.PARAMETER GraderJar
aisdlc-evals.jar (default: framework\aisdlc-evals\target\aisdlc-evals.jar).
.PARAMETER MaxPhases
0 runs every phase of the plan. n runs the first n phases and grades only them (-MaxPhases 1 is the smoke run).
.PARAMETER MaxCredits
Passes --max-ai-credits to each model run when above 0. The cap is for one run, not for the whole eval.
.PARAMETER TimeoutMinutes
Stops a model run (and its child processes) after this many minutes (default 90). A timeout ends the eval.
.PARAMETER AllowTool
The --allow-tool patterns. The default is the narrowest set that lets the three agents work; see README.md.
.PARAMETER FirstPrNumber
The number recorded for the plan PR (default 101); the phase PRs follow (102, 103, ...).
.PARAMETER Java
The java command (default: java).
.PARAMETER DryRun
Print the command lines for the plan, build and review runs and stop. Starts nothing, changes nothing.
.PARAMETER WithKnowledge
The workspace was made with New-BuildEvalWorkspace.ps1 -WithKnowledge (its run.json says "knowledge": true).
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$RunDir,
    [Parameter(Mandatory = $true)][string]$CliPath,
    [string]$Jdk25Home = '',
    [string]$Key = '',
    [string]$Out = '',
    [string]$GraderJar = '',
    [int]$MaxPhases = 0,
    [int]$MaxCredits = 0,
    [int]$TimeoutMinutes = 90,
    [string[]]$AllowTool = @('shell(aisdlc:*)', 'shell(git status)', 'shell(git diff:*)', 'shell(git show:*)', 'shell(git log:*)', 'write'),
    [int]$FirstPrNumber = 101,
    [string]$Java = 'java',
    [switch]$DryRun,
    [switch]$WithKnowledge
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
$script:LogTag = 'build-eval'
. (Join-Path $PSScriptRoot 'Common.ps1')

$here = $PSScriptRoot
$framework = (Resolve-Path -LiteralPath (Join-Path $here '..\..')).Path.TrimEnd('\')
if ($Key -eq '') { $Key = Join-Path $here 'expect.yaml' }
if ($GraderJar -eq '') { $GraderJar = Join-Path $framework 'aisdlc-evals\target\aisdlc-evals.jar' }
if (($Jdk25Home -eq '') -and (Test-Path Env:\AISDLC_JDK25)) { $Jdk25Home = $env:AISDLC_JDK25 }

# ---- inputs ----
$runFull = (Resolve-Path -LiteralPath $RunDir).Path.TrimEnd('\')
$runJson = Join-Path $runFull 'run.json'
if (-not (Test-Path -LiteralPath $runJson)) { throw ('Not a run folder (no run.json): ' + $runFull) }
$info = Get-Content -LiteralPath $runJson -Raw | ConvertFrom-Json
# The sample microskills are in the sandbox team kit only when the workspace was made with -WithKnowledge.
$madeWithKnowledge = ($info.PSObject.Properties.Name -contains 'knowledge') -and ($info.knowledge -eq $true)
if ($WithKnowledge -and (-not $madeWithKnowledge)) {
    throw ('-WithKnowledge: the workspace was made without the sample microskills (run.json has no "knowledge": true). Make one with New-BuildEvalWorkspace.ps1 -WithKnowledge.')
}
if ((-not $WithKnowledge) -and $madeWithKnowledge) {
    throw ('The workspace was made with -WithKnowledge (run.json says "knowledge": true): give -WithKnowledge too.')
}
$ws = [string]$info.workspace
$origin = [string]$info.origin
$userHome = [string]$info.userHome
$Feature = [string]$info.feature
$script:Workspace = $ws
$script:AisdlcCmd = Join-Path $userHome 'bin\aisdlc.cmd'
$binDir = Join-Path $userHome 'bin'
$pluginSource = Join-Path $userHome 'plugins\aisdlc'
foreach ($p in @($CliPath, $Key, $GraderJar, $ws, $origin, $script:AisdlcCmd, (Join-Path $pluginSource 'plugin.json'))) {
    if (-not (Test-Path -LiteralPath $p)) { throw ('Not found: ' + $p) }
}
$cli = (Resolve-Path -LiteralPath $CliPath).Path
$keyFull = (Resolve-Path -LiteralPath $Key).Path
$graderFull = (Resolve-Path -LiteralPath $GraderJar).Path
if ($Out -eq '') { $Out = Join-Path $runFull 'out' }
$outFull = Get-FullPath $Out
if ((Test-Inside $outFull $ws) -or (Test-Inside $keyFull $ws)) {
    throw 'The output folder and the key must be outside the workspace.'
}
if (-not (Test-Path -LiteralPath (Join-Path $ws '.git'))) { throw ('Not a git repo: ' + $ws) }
if ($MaxPhases -lt 0) { throw '-MaxPhases cannot be negative.' }

# ---- the model run ----
$promptTail = 'You are also the developer: accept recommended answers, accept patches and file lists, and reject skipped tests. ' +
    'Carry on until the jar answers done, human or stop.'

function Get-CliArgs([string]$Name, [string]$PluginCopy) {
    $logDir = Join-Path (Join-Path $outFull 'logs') $Name
    $usage = Join-Path $outFull ('usage-' + $Name + '.json')
    $skill = $script:CurrentSkill
    $prompt = 'Run the ' + $skill + ' skill (from the aisdlc plugin). ' + $promptTail
    $cliArgs = @('--no-auto-update', '-p', (Format-Arg $prompt), '--output-format', 'json',
        ('--plugin-dir=' + (Format-Arg $PluginCopy)), ('--add-dir=' + (Format-Arg $PluginCopy)),
        '--no-ask-user', '--disable-builtin-mcps',
        ('--log-dir=' + (Format-Arg $logDir)), ('--usage-output-file=' + (Format-Arg $usage)))
    foreach ($t in $AllowTool) {
        $cliArgs += (Format-Arg ('--allow-tool=' + $t))
    }
    if ($MaxCredits -gt 0) {
        $cliArgs += ('--max-ai-credits=' + $MaxCredits)
    }
    return $cliArgs
}

if ($DryRun) {
    Write-Step 'dry run: nothing is started or changed'
    Write-Step ('env: AISDLC_USER_HOME=' + $userHome + '; JAVA_HOME=' + $Jdk25Home + '; PATH=' + $binDir + ';...; GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true')
    Write-Step ('working folder: ' + $ws)
    if ($WithKnowledge) {
        Write-Step 'knowledge: the sample microskills are in the sandbox team kit (made with -WithKnowledge)'
    }
    foreach ($pair in @(@('plan', 'plan'), @('build-p1', 'build'), @('review-p1', 'review'))) {
        $script:CurrentSkill = $pair[1]
        $plugin = Join-Path (Join-Path $outFull 'plugins') $pair[0]
        Write-Step ('copilot ' + ((Get-CliArgs $pair[0] $plugin) -join ' '))
    }
    Write-Step 'full run: plan, then build-pN and review-pN for every phase (1 + 2 x phases premium requests); -MaxPhases 1 is 3'
    Write-Step 'then the retro at stage 12: no model run without a new signal, else one more premium request'
    return
}

if (($Jdk25Home -eq '') -or (-not (Test-Path -LiteralPath (Join-Path $Jdk25Home 'bin\java.exe')))) {
    throw 'Give -Jdk25Home (or set AISDLC_JDK25) to a JDK 25 folder: the service is built with it.'
}
$jdkFull = (Resolve-Path -LiteralPath $Jdk25Home).Path
New-Item -ItemType Directory -Force -Path $outFull | Out-Null
$runsFile = Join-Path $outFull 'runs.json'
$runs = New-Object System.Collections.ArrayList
$script:Halted = $null
$script:Exports = 0

function Save-RunLog {
    $o = [ordered]@{ schema = 1; runs = @($runs.ToArray()); halted = $script:Halted }
    Write-TextFile $runsFile ($o | ConvertTo-Json -Depth 6)
}

# A copy of the sandbox's plugin for this run, with this run's skill made invocable by the model.
function New-RunPlugin([string]$Name, [string]$Skill) {
    $copy = Join-Path (Join-Path $outFull 'plugins') $Name
    if (Test-Path -LiteralPath $copy) { Remove-Item -LiteralPath $copy -Recurse -Force }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $copy) | Out-Null
    Copy-Item -LiteralPath $pluginSource -Destination $copy -Recurse
    $skillFile = Join-Path $copy ('skills\' + $Skill + '\SKILL.md')
    $text = [System.IO.File]::ReadAllText($skillFile)
    if ($text -notmatch '(?m)^disable-model-invocation: true\r?$') {
        throw ('Expected "disable-model-invocation: true" in ' + $skillFile)
    }
    $text = [regex]::Replace($text, '(?m)^disable-model-invocation: true(\r?)$', 'disable-model-invocation: false$1')
    [System.IO.File]::WriteAllText($skillFile, $text, (New-Object System.Text.UTF8Encoding($false)))
    return $copy
}

# Kills a process and everything it started.
function Stop-Tree([int]$ProcessId) {
    & taskkill /PID $ProcessId /T /F 2>&1 | Out-Null
}

function Invoke-ModelRun([string]$Name, [string]$Skill) {
    $script:CurrentSkill = $Skill
    $plugin = New-RunPlugin $Name $Skill
    $cliArgs = Get-CliArgs $Name $plugin
    $jsonl = Join-Path $outFull ('output-' + $Name + '.jsonl')
    $stderrFile = Join-Path $outFull ('stderr-' + $Name + '.txt')
    Write-Step ('copilot ' + ($cliArgs -join ' '))
    $started = Get-Date
    $proc = Start-Process -FilePath $cli -ArgumentList $cliArgs -WorkingDirectory $ws -NoNewWindow -PassThru `
        -RedirectStandardOutput $jsonl -RedirectStandardError $stderrFile
    $null = $proc.Handle
    $finished = $proc.WaitForExit($TimeoutMinutes * 60 * 1000)
    $timedOut = (-not $finished)
    if ($timedOut) {
        Write-Warning ('The CLI did not finish in ' + $TimeoutMinutes + ' minutes; stopping the process I started and its children.')
        Stop-Tree $proc.Id
        $proc.WaitForExit()
    }
    $exit = $proc.ExitCode
    $seconds = [int]((Get-Date) - $started).TotalSeconds
    Write-Step ('copilot exit code ' + $exit + ' after ' + $seconds + ' seconds')
    $outcome = 'ok'
    if ($timedOut) { $outcome = 'timeout after ' + $TimeoutMinutes + ' minutes' }
    elseif ($exit -ne 0) { $outcome = 'exit code ' + $exit }
    $null = $runs.Add([ordered]@{
            name = $Name; skill = $Skill; exitCode = $exit; timedOut = $timedOut; seconds = $seconds; outcome = $outcome
            usageFile = ('usage-' + $Name + '.json'); outputFile = ('output-' + $Name + '.jsonl'); stderrFile = ('stderr-' + $Name + '.txt')
        })
    Save-RunLog
    if ($outcome -ne 'ok') {
        throw ('The model run ' + $Name + ' ended: ' + $outcome + ' (see ' + $stderrFile + ')')
    }
}

# A jar-only stage: "step" until done. A PR to open is recorded as the human would, with the next stub PR number.
function Invoke-JarStage([int]$PrIndex) {
    $answer = ConvertFrom-AnswerLines (Invoke-Aisdlc @('step', '--front-end', 'cli', '--feature', $Feature))
    $guard = 0
    while ($true) {
        $guard++
        if ($guard -gt 10) { throw 'The stage did not finish after 10 answers.' }
        $kind = [string](Get-Prop $answer 'kind')
        if ($kind -eq 'done') { return }
        if ($kind -eq 'human') {
            $human = Get-Prop $answer 'human'
            $action = [string](Get-Prop $human 'action')
            if ($action -eq 'export-questions') {
                Invoke-QuestionExport
                $answer = ConvertFrom-AnswerLines (Invoke-Aisdlc @('step', '--front-end', 'cli', '--feature', $Feature))
                continue
            }
            if ($action -ne 'open-pr') { throw ('The jar asked the human for "' + $action + '"; the eval stops here.') }
            $number = $FirstPrNumber + $PrIndex
            Invoke-Aisdlc @('pr', 'record', [string]$number, '--feature', $Feature) | Out-Null
            $answer = ConvertFrom-AnswerLines (Invoke-Aisdlc @('step', '--front-end', 'cli', '--feature', $Feature))
            continue
        }
        if ($kind -eq 'stop') {
            throw ('The jar stopped: ' + [string](Get-Prop $answer 'reason'))
        }
        throw ('A jar-only stage answered "' + $kind + '": ' + [string](Get-Prop $answer 'message') + [string](Get-Prop $answer 'reason'))
    }
}

# The human step "export-questions", as the developer does it: export the raised questions for the BA or the API designer.
# Nobody answers them during the eval.
# Stage 12, the retro (slice 2, DD-32): the jar gathers the evidence first. With no new signal the retro calls no model and
# "step" answers done. With a new signal (a knowledge gap, a waiver, a finding on a Must rule, ...; usually only with
# -WithKnowledge) the retro agent runs once, as a model run of the retro skill (one more premium request).
function Invoke-RetroStage {
    $evidence = ConvertFrom-AnswerLines (Invoke-Aisdlc @('retro', '--evidence', '--json', '--feature', $Feature))
    $new = [int](Get-Prop $evidence 'newSignals')
    if ($new -gt 0) {
        Write-Step ('the retro has ' + $new + ' new signal(s): one model run')
        Invoke-ModelStage 'retro' 'retro'
    }
    else {
        Invoke-JarStage 0
    }
}

function Invoke-QuestionExport {
    Invoke-Aisdlc @('questions', 'export', '--format', 'md', '--to', ('docs/aisdlc/' + $Feature + '/questions-export.md'),
        '--feature', $Feature) | Out-Null
    $script:Exports++
}

# A model stage: the run, then one "step" as the developer, which must answer "done". A run the jar ended with the human
# step "export-questions" is run once more after the export (at most twice).
function Invoke-ModelStage([string]$Name, [string]$Skill) {
    Invoke-ModelRun $Name $Skill
    $again = 0
    while ($true) {
        $answer = ConvertFrom-AnswerLines (Invoke-Aisdlc @('step', '--front-end', 'cli', '--feature', $Feature))
        $kind = [string](Get-Prop $answer 'kind')
        if ($kind -eq 'done') { return }
        if ($kind -eq 'human') {
            $action = [string](Get-Prop (Get-Prop $answer 'human') 'action')
            if (($action -eq 'export-questions') -and ($again -lt 2)) {
                Invoke-QuestionExport
                $again++
                Invoke-ModelRun ($Name + '-again' + $again) $Skill
                continue
            }
            throw ('After the model run ' + $Name + ' the jar asked the human for "' + $action + '"; the eval stops here.')
        }
        if ($kind -eq 'stop') {
            throw ('The jar stopped after the model run ' + $Name + ': ' + [string](Get-Prop $answer 'reason'))
        }
        throw ('After the model run ' + $Name + ' the jar answered "' + $kind + '", not done: ' + [string](Get-Prop $answer 'message'))
    }
}

function Get-PlanPhaseCount {
    $plan = Join-Path $ws ('docs\aisdlc\' + $Feature + '\plan.md')
    if (-not (Test-Path -LiteralPath $plan)) { throw ('No plan.md at ' + $plan) }
    return @([regex]::Matches([System.IO.File]::ReadAllText($plan), '(?m)^###\s+P\d+\s*:')).Count
}

# ---- the run ----
$envSet = @{
    'AISDLC_USER_HOME' = $userHome; 'JAVA_HOME' = $jdkFull; 'PATH' = ($binDir + ';' + $env:PATH)
    'GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS' = 'true'; 'AISDLC_HOME' = $null; 'AISDLC_TEAM_DIR' = $null
}
$savedEnv = Set-Env $envSet
$toRun = 0
$planPhases = 0
try {
    try {
        if ((Get-Stage $Feature) -ne 6) {
            throw ('The workspace is not at stage 6 (it was used already). Make a fresh one with New-BuildEvalWorkspace.ps1.')
        }
        Write-Step ('expected cost: 1 + 2 x phases premium requests' + $(if ($MaxPhases -gt 0) { '; ' + (1 + 2 * $MaxPhases) + ' with -MaxPhases ' + $MaxPhases } else { '' }))
        if ($WithKnowledge) {
            Write-Step 'knowledge: the sample microskills are in the sandbox team kit (made with -WithKnowledge)'
        }

        # stage 6: the plan
        Invoke-ModelStage 'plan' 'plan'
        Step-Advance $Feature
        $planPhases = Get-PlanPhaseCount
        if ($planPhases -lt 1) { throw 'The plan has no phase.' }
        $toRun = $planPhases
        if (($MaxPhases -gt 0) -and ($MaxPhases -lt $planPhases)) { $toRun = $MaxPhases }
        Write-Step ('the plan has ' + $planPhases + ' phase(s); this run builds ' + $toRun)

        # stage 7: the plan PR (jar only)
        Invoke-JarStage 0
        Step-Advance $Feature

        for ($p = 1; $p -le $toRun; $p++) {
            Invoke-ModelStage ('build-p' + $p) 'build'    # stage 8
            Step-Advance $Feature
            Invoke-ModelStage ('review-p' + $p) 'review'  # stage 9
            Step-Advance $Feature
            Invoke-JarStage $p                            # stage 10: the phase PR
            if ($p -lt $planPhases) {
                if ($p -lt $toRun) { Step-Advance $Feature }
            }
            else {
                Step-Advance $Feature                     # to stage 11
                Invoke-JarStage 0                         # stage 11: the audit summary (no PR to record)
                Step-Advance $Feature                     # to stage 12
                Invoke-RetroStage                         # stage 12: the retro (a model run only on a new signal)
                Step-Advance $Feature                     # complete
            }
        }
    }
    catch {
        $script:Halted = $_.Exception.Message
        Write-Warning ('The eval stops here: ' + $script:Halted)
    }
    Save-RunLog

    # ---- the final precheck, as the human, on the top branch ----
    $finalFile = Join-Path $outFull 'final-precheck.json'
    if (($null -eq $script:Halted) -and ($toRun -ge 1)) {
        try {
            $top = 'aisdlc/' + $Feature + '/p' + $toRun
            $current = ((Invoke-Git $ws @('rev-parse', '--abbrev-ref', 'HEAD')).Lines -join '').Trim()
            if ($current -ne $top) {
                Invoke-Git $ws @('switch', '-q', $top) | Out-Null
            }
            $pc = Invoke-Aisdlc @('precheck', '--force', '--feature', $Feature) -AllowFailure
            Write-Step ('the final precheck ended with exit code ' + $pc.Code)
            $dir = Join-Path $ws ('.aisdlc\local\prechecks\' + $Feature)
            $newest = @(Get-ChildItem -LiteralPath $dir -Filter 'PC-*.json' -File -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -Last 1)
            if ($newest.Count -eq 1) {
                Copy-Item -LiteralPath $newest[0].FullName -Destination $finalFile -Force
            }
        }
        catch {
            $script:Halted = 'the final precheck could not run: ' + $_.Exception.Message
            Write-Warning $script:Halted
            Save-RunLog
        }
    }

    # ---- what the run left, for the report ----
    $runOut = Join-Path $outFull 'run'
    New-Item -ItemType Directory -Force -Path $runOut | Out-Null
    $stateFile = Join-Path $ws ('.aisdlc\local\' + $Feature + '.json')
    if (Test-Path -LiteralPath $stateFile) { Copy-Item -LiteralPath $stateFile -Destination (Join-Path $runOut 'state.json') -Force }
    Invoke-Git $ws @('log', '--all', '--graph', '--decorate', '--format=%h %d %s') -AllowFailure | ForEach-Object { $_.Lines } |
        Set-Content -LiteralPath (Join-Path $runOut 'git-log.txt') -Encoding Ascii
    (Invoke-Git $ws @('status', '--porcelain') -AllowFailure).Lines | Set-Content -LiteralPath (Join-Path $runOut 'git-status.txt') -Encoding Ascii
}
finally {
    Restore-Env $savedEnv
}

# ---- grade ----
$gradeArgs = @('-jar', $graderFull, 'grade-build', '--workspace', $ws, '--origin', $origin, '--key', $keyFull, '--out', $outFull,
    '--runs', $runsFile)
if ($MaxPhases -gt 0) { $gradeArgs += @('--max-phases', [string]$MaxPhases) }
if (Test-Path -LiteralPath $finalFile) { $gradeArgs += @('--final-precheck', $finalFile) }
Write-Step ('grade: java ' + ($gradeArgs -join ' '))
$grade = Invoke-Program $Java $gradeArgs
foreach ($line in $grade.Lines) { Write-Host ('    ' + $line) }
Write-Step ('report: ' + (Join-Path $outFull 'report.md'))
if ($null -ne $script:Halted) {
    Write-Warning ('The eval did not run to its end: ' + $script:Halted)
    exit 1
}
exit $grade.Code
