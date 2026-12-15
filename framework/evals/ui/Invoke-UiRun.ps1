<#
.SYNOPSIS
Plays the developer through the aisdlc UI for the laptop run of slice 1c (spec section 17, item 1): it starts the UI of a
sandbox, and takes the sample feature from Start to the end (stage 13) with the same form posts a browser sends. Then it
grades the workspace. -DryRun prints the commands and the policy and starts nothing.

.DESCRIPTION
THIS SCRIPT STARTS THE REAL UI AND THE COPILOT CLI AND USES PREMIUM REQUESTS: about 20 to 30 premium requests for the whole run
(the sessions of the stages; the checks L3, L6 and L10 of section 13.4 add about 3 more when you do them by hand). Run it only
when you mean to. Use -DryRun first.

What it needs: a run folder made by  New-BuildEvalWorkspace.ps1 -NoFeature  (the sandbox install, the sample service repo with
a bare origin, the sample .docx and contract under source\, and no feature yet).

What it does, in order:
 1. Starts  <userhome>\bin\aisdlc-ui.cmd --repo <workspace> --port <p> --no-browser  with the working folder set to the workspace
    and the environment of the build eval: AISDLC_USER_HOME (the sandbox), JAVA_HOME (JDK 25, for the service build), PATH with
    the sandbox bin first. No COPILOT_HOME is set: the CLI child uses your normal Copilot home, for its sign-in (D-065).
    The process is started by this script and stopped by it, by its process ID, at the end (or earlier, for -ResumeCheck).
 2. Reads the launch address the UI prints, exchanges its token for the cookie (GET /launch), and keeps one web session. Every
    later request is a GET of a page or a form post with the cookie, the Host header and the Origin header of the UI itself.
 3. Plays the developer through the screens only (the policy below). To decide what to do next it reads the screens' HTML and, read
    only, "aisdlc state show --feature <f>". It never runs a jar command that changes anything while the UI runs.
 4. Stops the UI (POST /shutdown, as the Stop the UI button does), runs "aisdlc precheck --force" on the top branch as the human,
    and runs the grader (java -jar <GraderJar> grade-build ...), which must accept AI-Model-Reported (B-15).
 5. Writes the evidence for the laptop checks L1 to L14 of section 13.4 that it can collect without a person, to
    <RunDir>\out\ui-run.md and ui-run.json, and lists what only a person can see.

The policy (the developer):
  - Start the feature in full mode on the features list.
  - Ingest and pin through the timeline's human actions, with the path fields (source/<docx>, source/<contract>, the contract name).
    Stage 1 (Gather inputs, slice 2) ends only when the developer says so: after the ingest, press Inputs complete.
  - Run when a stage is idle; poll the run until it settles (every few seconds).
  - A permission request waiting on the live panel: Allow once. Each request's shown text is recorded.
  - An open question: Accept the recommended answer on the Q&A screen. A typed decision: accept for patches and file lists;
    reject, with the text "skipped tests are not accepted", for a tests ask.
  - One review comment sent back on clarifications.md at stage 5 and one on plan.md at stage 6; then the revise run finishes.
  - export-questions: Export on the Q&A screen (nobody answers).
  - open-pr: record the stub numbers FirstPrNumber, then +1, ... on the PR panel, with confirm=yes.
  - Next when a stage is done; stage 12 is the retro (no knowledge: no signal, no model call); stop at stage 13 (complete).
  - Any stop, any refusal (422) the policy did not expect, a run in error, MaxAgentSteps or the timeout: the run is stopped, everything
    is kept, and the reason is reported. It never presses Go on anyway.

Windows PowerShell 5.1 syntax. Run with PowerShell 7 here: pwsh -File Invoke-UiRun.ps1 ... (no -ExecutionPolicy Bypass).
The script has never run against a real UI before the lead's laptop run; read README.md.

.PARAMETER RunDir
The run folder printed by New-BuildEvalWorkspace.ps1 -NoFeature (it holds run.json with "started": false). It must be outside
the project.
.PARAMETER CliPath
Path of copilot.exe (the UI's CLI child). It is checked against install.json's copilot.path; when they differ, its folder is put
on PATH for the UI as well.
.PARAMETER Jdk25Home
JDK 25 for the service build (default: the environment variable AISDLC_JDK25).
.PARAMETER Port
The UI's port (default 7431).
.PARAMETER FirstPrNumber
The stub number recorded for the plan PR (default 101); the phase PRs follow (102, 103, ...).
.PARAMETER TimeoutMinutes
The whole run (default 240). At the timeout the run is stopped and what exists is graded.
.PARAMETER MaxAgentSteps
A guard against loops: the run stops when more than this many agent steps have started (default 40).
.PARAMETER PollSeconds
Seconds between looks at the timeline while a run moves (default 4).
.PARAMETER GraderJar
aisdlc-evals.jar (default: framework\aisdlc-evals\target\aisdlc-evals.jar).
.PARAMETER Key
The key (default: ..\build\expect.yaml). It must be outside the workspace.
.PARAMETER ResumeCheck
The cold resume of L10, once: during the first builder agent step (stage 8) the script stops the UI process it started, starts it
again, and presses Resume. It records whether the step finished.
.PARAMETER Java
The java command that runs the grader (default: java).
.PARAMETER DryRun
Print the commands and the policy and stop. Starts nothing, changes nothing.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$RunDir,
    [Parameter(Mandatory = $true)][string]$CliPath,
    [string]$Jdk25Home = '',
    [int]$Port = 7431,
    [int]$FirstPrNumber = 101,
    [int]$TimeoutMinutes = 240,
    [int]$MaxAgentSteps = 40,
    [int]$PollSeconds = 4,
    [string]$GraderJar = '',
    [string]$Key = '',
    [switch]$ResumeCheck,
    [string]$Java = 'java',
    [switch]$DryRun
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
$script:LogTag = 'ui-run'
. (Join-Path $PSScriptRoot '..\build\Common.ps1')

# Common.ps1's Write-Step prints; this one also appends to <RunDir>\out\ui-run.log once that file is known.
$script:LogFile = $null
function Write-Step([string]$Text) {
    $line = '[' + $script:LogTag + '] ' + $Text
    Write-Host $line
    if ($null -ne $script:LogFile) {
        try {
            [System.IO.File]::AppendAllText($script:LogFile, ((Get-Date).ToUniversalTime().ToString('HH:mm:ss') + ' ' + $line + "`n"),
                (New-Object System.Text.UTF8Encoding($false)))
        }
        catch {
            # the log is a convenience; a locked file must not end the run
            Write-Host ('(the log line could not be written: ' + $_.Exception.Message + ')')
        }
    }
}

$here = $PSScriptRoot
$framework = (Resolve-Path -LiteralPath (Join-Path $here '..\..')).Path.TrimEnd('\')
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $framework '..')).Path.TrimEnd('\')
if ($Key -eq '') { $Key = Join-Path $here '..\build\expect.yaml' }
if ($GraderJar -eq '') { $GraderJar = Join-Path $framework 'aisdlc-evals\target\aisdlc-evals.jar' }
if (($Jdk25Home -eq '') -and (Test-Path Env:\AISDLC_JDK25)) { $Jdk25Home = $env:AISDLC_JDK25 }
if ($Port -lt 1 -or $Port -gt 65535) { throw '-Port must be a port number from 1 to 65535.' }
if ($FirstPrNumber -lt 1) { throw '-FirstPrNumber must be 1 or more.' }
if ($MaxAgentSteps -lt 1) { throw '-MaxAgentSteps must be 1 or more.' }
if ($TimeoutMinutes -lt 1) { throw '-TimeoutMinutes must be 1 or more.' }
if ($PollSeconds -lt 1) { throw '-PollSeconds must be 1 or more.' }

$runFull = Get-FullPath $RunDir
if (Test-Inside $runFull $projectRoot) {
    throw ('-RunDir must be outside the project folder (' + $projectRoot + '): ' + $runFull)
}

# The old file listing of a dry run: what is missing is said, and the plan is still printed (a real run stops there).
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

# ---- the run folder ----
$runJson = Join-Path $runFull 'run.json'
$info = $null
if (Test-Path -LiteralPath $runJson) {
    $info = Get-Content -LiteralPath $runJson -Raw | ConvertFrom-Json
}
elseif (-not $DryRun) {
    throw ('Not a run folder (no run.json): ' + $runFull + '. Make one with New-BuildEvalWorkspace.ps1 -NoFeature.')
}
if ($null -ne $info) {
    $ws = [string](Get-Prop $info 'workspace')
    $origin = [string](Get-Prop $info 'origin')
    $userHome = [string](Get-Prop $info 'userHome')
    $Feature = [string](Get-Prop $info 'feature')
    $contractName = [string](Get-Prop $info 'contractName')
    $docxName = [string](Get-Prop $info 'docx')
    $contractFileName = [string](Get-Prop $info 'contractFile')
    $started = Get-Prop $info 'started'
    if (-not $DryRun) {
        if (($null -eq $started) -or ($started -ne $false)) {
            throw ('run.json does not say "started": false. Make the run folder with New-BuildEvalWorkspace.ps1 -NoFeature (a workspace ' +
                'made without it already has a feature at stage 6).')
        }
    }
}
else {
    Write-Step ('note: no run.json in ' + $runFull + '; the paths below are placeholders')
    $ws = Join-Path $runFull 'ws'
    $origin = Join-Path $runFull 'origin.git'
    $userHome = Join-Path $runFull 'userhome'
    $Feature = 'order-status'
    $contractName = 'orders-api'
    $docxName = '<the sample>.docx'
    $contractFileName = $contractName + '.yaml'
}
if (($docxName -eq '') -or ($contractFileName -eq '')) {
    # run.json of an older -NoFeature run: read the file names from source\
    $d = @(Get-ChildItem -LiteralPath (Join-Path $ws 'source') -Filter '*.docx' -File -ErrorAction SilentlyContinue)
    $y = @(Get-ChildItem -LiteralPath (Join-Path $ws 'source') -Filter '*.yaml' -File -ErrorAction SilentlyContinue)
    if ($d.Count -eq 1) { $docxName = $d[0].Name }
    if ($y.Count -eq 1) { $contractFileName = $y[0].Name }
    if (($docxName -eq '') -and $DryRun) { $docxName = '<the sample>.docx' }
    if (($contractFileName -eq '') -and $DryRun) { $contractFileName = $contractName + '.yaml' }
}
$docxPath = 'source/' + $docxName
$contractPath = 'source/' + $contractFileName
$binDir = Join-Path $userHome 'bin'
$uiCmd = Join-Path $binDir 'aisdlc-ui.cmd'
$script:Workspace = $ws
$script:AisdlcCmd = Join-Path $binDir 'aisdlc.cmd'
$outFull = Join-Path $runFull 'out'
$uiArgs = @('--repo', $ws, '--port', [string]$Port, '--no-browser')

foreach ($p in @($CliPath, $Key, $GraderJar, $ws, $origin, $uiCmd, $script:AisdlcCmd, (Join-Path $userHome 'install.json'))) {
    Assert-Exists $p
}
$cli = Resolve-Existing $CliPath
$keyFull = Resolve-Existing $Key
$graderFull = Resolve-Existing $GraderJar
if ((Test-Inside $outFull $ws) -or (Test-Inside $keyFull $ws)) {
    throw 'The output folder and the key must be outside the workspace.'
}
$jdkFull = $Jdk25Home
if ($Jdk25Home -ne '') { $jdkFull = Resolve-Existing $Jdk25Home }

# the CLI is found by the UI through install.json (copilot.path), else PATH: say which it will be
$installCli = ''
$installJson = Join-Path $userHome 'install.json'
if (Test-Path -LiteralPath $installJson) {
    $inst = Get-Content -LiteralPath $installJson -Raw | ConvertFrom-Json
    $installCli = [string](Get-Prop (Get-Prop $inst 'copilot') 'path')
}
$cliOnPath = $true
if (($installCli -ne '') -and (Test-Path -LiteralPath $installCli) -and (Test-Path -LiteralPath $cli)) {
    if ((Resolve-Path -LiteralPath $installCli).Path -ieq $cli) { $cliOnPath = $false }
}
$pathHead = $binDir
if ($cliOnPath) { $pathHead = $binDir + ';' + (Split-Path -Parent $cli) }

# ---- the plan (printed by -DryRun, and at the start of a real run) ----
$policy = @(
    ('start the feature "' + $Feature + '" in full mode, on the features list (POST /r/<repo>/features: name, mode=full)'),
    ('stage 1 and 2: the timeline''s human actions with the path fields: ingest ' + $docxPath + ' (POST .../inputs/design), ' +
        'then Inputs complete (POST .../human/input-done), pin ' + $contractPath + ' as "' + $contractName +
        '" (POST .../human/pin), confirm=yes'),
    ('run when a stage is idle (POST .../run); poll the timeline every ' + $PollSeconds + ' seconds until the run settles'),
    'a permission request waiting on the live panel: Allow once (POST /approvals/<id>, decision=once); its shown text is recorded',
    'an open question: Accept the recommended answer on the Q&A screen (POST .../questions/<id>/accept)',
    'a typed decision: accept for a patch or files ask; reject with the text "skipped tests are not accepted" for a tests ask (POST .../decisions/<step>)',
    'stage 5 done: one review comment on clarifications.md, sent back (POST .../review/clarifications/comments, then send-back, confirm=yes); the revise run finishes',
    'stage 6 done: one review comment on plan.md, sent back (POST .../review/plan/comments, then send-back, confirm=yes); the revise run finishes',
    'human action export-questions: Export on the Q&A screen (POST .../questions/export); then each open BA or API-designer question is answered with "Answer for" (POST .../questions/<id>/answer-for: by = "<role> (UI run stand-in)", text = the recommended answer), as their replies coming back',
    ('human action open-pr: record the stub numbers ' + $FirstPrNumber + ', ' + ($FirstPrNumber + 1) + ', ... on the PR panel (POST .../pr/record, confirm=yes)'),
    'stage 12, the retro: it runs at once after Next from stage 11; with no new signal it is done and calls no model, with one its agent runs as any agent step; its answer is noted, then Next completes the feature (nothing is pressed on the Retro screen)',
    'a stage done: Next (POST .../next, confirm=yes); at stage 13 (complete) the run ends',
    ('any stop, any 422 the policy did not expect, a run in error, more than ' + $MaxAgentSteps + ' agent steps or ' + $TimeoutMinutes +
        ' minutes: the run is stopped (Stop agent if one runs), everything is kept, the reason is reported; Go on anyway is never pressed')
)
if ($ResumeCheck) {
    $policy += 'resume check (L10), once: during the first builder agent step (stage 8) stop the UI process this script started, start it again, press Resume, record whether the step finished'
}

$byHand = @(
    'L2: the selected agent session with the qualified name is seen only through usage.jsonl here; the plain-name failure is not retried',
    'L3: ask a selected agent for the marker in the sample repo''s copilot-instructions.md (about 1 premium request)',
    'L5: a clash with an installed copy cannot be seen on the laptop (D-065); doctor --probe check 9 looks for it on the VDI',
    'L6: that the Java callback denies a guarded call, and that a call with no decision still reaches the screen (about 1 premium request)',
    'L8: partial output of a long shell command arriving as it runs, and subagent events (watch the live panel with JavaScript on)',
    'L9, second half: aisdlc watch in a terminal follows the session''s events.jsonl',
    'L13: in Edge: launch and cookie, a second launch (aisdlc-ui in another window), the copy buttons, SSE reconnecting after the laptop sleeps',
    'L14: settled on the laptop (B-13, LoaderPathArtefactTest); not part of this run'
)

function Write-Plan {
    Write-Step 'expected cost: about 20 to 30 premium requests for the whole run (plus about 3 for L3, L6 and L10 if you do them by hand)'
    Write-Step ('env: AISDLC_USER_HOME=' + $userHome + '; JAVA_HOME=' + $jdkFull + '; PATH=' + $pathHead + ';...; (AISDLC_HOME and AISDLC_TEAM_DIR cleared; the .cmd sets them)')
    Write-Step 'no COPILOT_HOME is set: the UI''s CLI child uses your normal Copilot home, for its sign-in (D-065)'
    Write-Step ('working folder: ' + $ws)
    Write-Step ('UI cli: ' + $cli + ' (install.json copilot.path: ' + $installCli + ')')
    Write-Step ('start the UI: ' + $uiCmd + ' ' + ($uiArgs -join ' '))
    Write-Step ('web session: read the launch address the UI prints, GET http://127.0.0.1:' + $Port + '/launch?t=<token> once (303 and the aisdlc_ui cookie); ' +
        'every request carries the cookie and Host 127.0.0.1:' + $Port + '; every POST also Origin http://127.0.0.1:' + $Port)
    foreach ($line in $policy) { Write-Step ('policy: ' + $line) }
    Write-Step ('read only, for decisions: ' + $script:AisdlcCmd + ' state show --feature ' + $Feature + '   (never a jar command that changes anything)')
    Write-Step ('stop the UI: POST /shutdown with confirm=yes; if the process is still there after 30 seconds, stop only the process this script started, by its ID')
    Write-Step ('final precheck, as the human, on the top branch: ' + $script:AisdlcCmd + ' precheck --force --feature ' + $Feature +
        '   (branch aisdlc/' + $Feature + '/p<last phase>)')
    Write-Step ('grade: ' + $Java + ' -jar ' + $graderFull + ' grade-build --workspace ' + $ws + ' --origin ' + $origin + ' --key ' + $keyFull +
        ' --out ' + $outFull + ' --runs ' + (Join-Path $outFull 'runs.json') + ' --front-end ui [--final-precheck <PC-nnnn.json>]   (AI-Model-Reported is accepted, B-15)')
    Write-Step ('evidence: ' + (Join-Path $outFull 'ui-run.md') + ', ui-run.json (L1 L4 L7 L9 L10 L11 L12), the log ui-run.log, runs.json, report.md')
    foreach ($line in $byHand) { Write-Step ('for the user, by hand: ' + $line) }
}

if ($DryRun) {
    Write-Step 'dry run: nothing is started or changed'
    Write-Plan
    return
}

# ---- a real run: inputs must exist ----
if (($Jdk25Home -eq '') -or (-not (Test-Path -LiteralPath (Join-Path $Jdk25Home 'bin\java.exe')))) {
    throw 'Give -Jdk25Home (or set AISDLC_JDK25) to a JDK 25 folder: the service is built with it.'
}
if (-not (Test-Path -LiteralPath (Join-Path $ws '.git'))) { throw ('Not a git repo: ' + $ws) }
if ($Port -ne 0) {
    $busy = $null
    try { $busy = New-Object System.Net.Sockets.TcpClient; $busy.Connect('127.0.0.1', $Port) }
    catch { $busy = $null }
    if ($null -ne $busy) {
        $busy.Close()
        throw ('Port ' + $Port + ' answers on 127.0.0.1 already. Stop what runs there, or give another -Port.')
    }
}
New-Item -ItemType Directory -Force -Path $outFull | Out-Null
$script:LogFile = Join-Path $outFull 'ui-run.log'
Write-Step ('log: ' + $script:LogFile)
if ($env:COPILOT_HOME) { Write-Warning ('COPILOT_HOME is set in this environment (' + $env:COPILOT_HOME + '): the UI''s CLI child will use it.') }
Write-Plan

# ======================================================================================================================
# state of the run
# ======================================================================================================================
$script:Halted = $null
$script:Completed = $false
$script:Events = New-Object System.Collections.ArrayList
$script:Approvals = New-Object System.Collections.ArrayList
$script:Answers = New-Object System.Collections.ArrayList
$script:Decisions = New-Object System.Collections.ArrayList
$script:PrRecords = New-Object System.Collections.ArrayList
$script:SentBack = New-Object System.Collections.ArrayList
$script:Exports = New-Object System.Collections.ArrayList
$script:AgentRows = @{}
$script:AgentStepIds = New-Object System.Collections.ArrayList
$script:EngineLines = New-Object System.Collections.ArrayList
$script:ChildProcesses = @()
$script:Stage = -1
$script:LastStatus = ''
$script:PendingHuman = ''
$script:HumanCount = @{}
$script:PrCount = 0
$script:Presses = @{}
$script:NextPresses = 0
$script:StepFirstSeen = @{}
$script:ClarifySent = $false
$script:PlanSent = $false
$script:RetroNoted = $false
$script:ResumeDone = $false
$script:Resume = $null
$script:Ui = $null
$script:UiStarts = 0
$script:Web = $null
$script:RepoId = ''
$script:Base = ''
$script:UiPid = 0
$script:StartedAt = (Get-Date).ToUniversalTime()
$deadline = (Get-Date).AddMinutes($TimeoutMinutes)

function Add-Event([string]$Action, [string]$Detail) {
    $null = $script:Events.Add([ordered]@{
            at = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); stage = $script:Stage; action = $Action; detail = $Detail
        })
    $where = ''
    if ($script:Stage -ge 0) { $where = 'stage ' + $script:Stage + ': ' }
    Write-Step ($where + $Action + $(if ($Detail -ne '') { ' - ' + $Detail } else { '' }))
}

function Stop-Run([string]$Reason) {
    throw ('STOP: ' + $Reason)
}

# ======================================================================================================================
# HTML: just enough of it for the UI's own pages (Thymeleaf output: double-quoted attributes, escaped text)
# ======================================================================================================================
function ConvertFrom-HtmlText([string]$Html) {
    if ($null -eq $Html) { return '' }
    $t = [regex]::Replace($Html, '(?is)<script\b.*?</script>', ' ')
    $t = [regex]::Replace($t, '(?s)<[^>]*>', ' ')
    $t = [System.Net.WebUtility]::HtmlDecode($t)
    return ([regex]::Replace($t, '\s+', ' ')).Trim()
}

function Get-Attrs([string]$Tag) {
    $h = @{}
    foreach ($m in [regex]::Matches($Tag, '([A-Za-z_:][-A-Za-z0-9_:.]*)\s*=\s*"([^"]*)"')) {
        $h[$m.Groups[1].Value.ToLowerInvariant()] = [System.Net.WebUtility]::HtmlDecode($m.Groups[2].Value)
    }
    return $h
}

function Get-AttrOr($Attrs, [string]$Name, [string]$Default = '') {
    if ($Attrs.ContainsKey($Name)) { return [string]$Attrs[$Name] }
    return $Default
}

# Every <form> of a page: its action and class, its inputs (name, value, type), textarea names and buttons.
function Get-Forms([string]$Html) {
    $forms = New-Object System.Collections.ArrayList
    foreach ($m in [regex]::Matches($Html, '(?is)<form\b([^>]*)>(.*?)</form>')) {
        $a = Get-Attrs $m.Groups[1].Value
        $inner = $m.Groups[2].Value
        $inputs = New-Object System.Collections.ArrayList
        foreach ($i in [regex]::Matches($inner, '(?is)<input\b([^>]*)>')) {
            $ia = Get-Attrs $i.Groups[1].Value
            if ($ia.ContainsKey('name')) {
                $null = $inputs.Add(@{ Name = $ia['name']; Value = (Get-AttrOr $ia 'value'); Type = (Get-AttrOr $ia 'type' 'text') })
            }
        }
        $areas = @()
        foreach ($t in [regex]::Matches($inner, '(?is)<textarea\b([^>]*)>')) {
            $ta = Get-Attrs $t.Groups[1].Value
            if ($ta.ContainsKey('name')) { $areas += $ta['name'] }
        }
        $buttons = New-Object System.Collections.ArrayList
        foreach ($b in [regex]::Matches($inner, '(?is)<button\b([^>]*)>(.*?)</button>')) {
            $ba = Get-Attrs $b.Groups[1].Value
            $null = $buttons.Add(@{ Name = (Get-AttrOr $ba 'name'); Value = (Get-AttrOr $ba 'value'); Class = (Get-AttrOr $ba 'class'); Text = (ConvertFrom-HtmlText $b.Groups[2].Value) })
        }
        $null = $forms.Add([pscustomobject]@{
                Action = (Get-AttrOr $a 'action'); Class = (Get-AttrOr $a 'class'); Inputs = @($inputs.ToArray()); TextAreas = $areas
                Buttons = @($buttons.ToArray()); Text = (ConvertFrom-HtmlText $inner)
            })
    }
    return @($forms.ToArray())
}

function Find-Forms($Forms, [string]$ActionPattern = '', [string]$ClassPattern = '') {
    $out = @()
    foreach ($f in @($Forms)) {
        if (($ActionPattern -ne '') -and ($f.Action -notmatch $ActionPattern)) { continue }
        if (($ClassPattern -ne '') -and ($f.Class -notmatch $ClassPattern)) { continue }
        $out += $f
    }
    return $out
}

# The fields a browser would send for a form: its hidden inputs (confirm set to yes), then the extra fields.
function Get-FormFields($Form, $Extra = $null) {
    $fields = New-Object System.Collections.ArrayList
    $given = @{}
    if ($null -ne $Extra) { foreach ($k in $Extra.Keys) { $given[$k] = $true } }
    foreach ($i in @($Form.Inputs)) {
        if ($i.Type -ne 'hidden') { continue }
        if ($given.ContainsKey($i.Name)) { continue }
        $v = $i.Value
        if ($i.Name -eq 'confirm') { $v = 'yes' }
        $null = $fields.Add(@($i.Name, $v))
    }
    if ($null -ne $Extra) { foreach ($k in $Extra.Keys) { $null = $fields.Add(@([string]$k, [string]$Extra[$k])) } }
    return , @($fields.ToArray())   # the comma keeps a single pair from being unrolled into two strings
}

function Get-Region([string]$Html, [string]$StartPattern, [string]$EndPattern) {
    $s = [regex]::Match($Html, $StartPattern)
    if (-not $s.Success) { return '' }
    $rest = $Html.Substring($s.Index)
    $e = [regex]::Match($rest.Substring($s.Length), $EndPattern)
    if (-not $e.Success) { return $rest }
    return $rest.Substring(0, $s.Length + $e.Index)
}

# ======================================================================================================================
# the web session: one HttpClient, the cookie kept by this script, no automatic redirect
# ======================================================================================================================
Add-Type -AssemblyName System.Net.Http

function New-Web([int]$ListenPort) {
    $handler = New-Object System.Net.Http.HttpClientHandler
    $handler.AllowAutoRedirect = $false
    $handler.UseCookies = $false
    $handler.UseProxy = $false
    $client = New-Object System.Net.Http.HttpClient($handler)
    $client.Timeout = New-TimeSpan -Seconds 120
    return [pscustomobject]@{ Client = $client; Base = ('http://127.0.0.1:' + $ListenPort); Port = $ListenPort; Cookie = '' }
}

# One request. $Fields is a list of @(name, value). Returns Status, Body, Location, SetCookie.
function Invoke-Web($Web, [string]$Method, [string]$Path, $Fields = $null) {
    $url = $Web.Base + $Path
    $m = New-Object System.Net.Http.HttpMethod -ArgumentList $Method
    $req = New-Object System.Net.Http.HttpRequestMessage -ArgumentList $m, $url
    [void]$req.Headers.TryAddWithoutValidation('Accept', 'text/html,application/xhtml+xml')
    if ($Web.Cookie -ne '') { [void]$req.Headers.TryAddWithoutValidation('Cookie', ('aisdlc_ui=' + $Web.Cookie)) }
    if ($Method -ne 'GET') {
        [void]$req.Headers.TryAddWithoutValidation('Origin', $Web.Base)
        $pairs = @()
        $list = @($Fields)
        if (($list.Count -eq 2) -and ($list[0] -is [string]) -and ($list[1] -is [string])) { $list = @(, $list) }   # one pair, given flat
        foreach ($f in $list) {
            if ($null -eq $f) { continue }
            $pairs += ([System.Uri]::EscapeDataString([string]$f[0]) + '=' + [System.Uri]::EscapeDataString([string]$f[1]))
        }
        $req.Content = New-Object System.Net.Http.StringContent -ArgumentList ($pairs -join '&'), ([System.Text.Encoding]::UTF8), 'application/x-www-form-urlencoded'
    }
    $resp = $Web.Client.SendAsync($req).GetAwaiter().GetResult()
    try {
        $body = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        $location = ''
        if ($null -ne $resp.Headers.Location) { $location = $resp.Headers.Location.OriginalString }
        $setCookie = ''
        $values = $null
        if ($resp.Headers.TryGetValues('Set-Cookie', [ref]$values)) { $setCookie = (@($values) -join '; ') }
        return [pscustomobject]@{ Status = [int]$resp.StatusCode; Body = $body; Location = $location; SetCookie = $setCookie }
    }
    finally {
        $resp.Dispose()
        $req.Dispose()
    }
}

# Any redirect (302 or 303: Spring's "redirect:" answers 302, some screens 303) counts as success after a POST.
function Test-Redirect([int]$Status) {
    return ($Status -ge 300) -and ($Status -lt 400)
}

# A form post as a browser does it: POST, then GET of the redirect. PostStatus is the POST's status (a redirect on success, 422 on a
# refusal); Status and Body are the page that follows (or the refusal page itself).
function Send-Form([string]$Path, $Fields) {
    $r = Invoke-Web $script:Web 'POST' $Path $Fields
    $final = $r
    $loc = ''
    if (($r.Status -ge 300) -and ($r.Status -lt 400) -and ($r.Location -ne '')) {
        $loc = $r.Location
        $next = $loc
        if ($next -match '^https?://') {
            $u = New-Object System.Uri $next
            $next = $u.PathAndQuery
        }
        $final = Invoke-Web $script:Web 'GET' $next
    }
    return [pscustomobject]@{ PostStatus = $r.Status; Status = $final.Status; Body = $final.Body; Location = $loc; PostBody = $r.Body }
}

function Get-Page([string]$Path) {
    $r = Invoke-Web $script:Web 'GET' $Path
    if ($r.Status -ne 200) {
        if ($r.Status -in @(401, 403, 421)) {
            Stop-Run ('GET ' + $Path + ' answered ' + $r.Status + ' (the web session is not accepted)')
        }
        Stop-Run ('GET ' + $Path + ' answered ' + $r.Status)
    }
    $e = [regex]::Match($r.Body, '(?is)<span class="engine"[^>]*>(.*?)</span>')
    if ($e.Success) {
        $text = (ConvertFrom-HtmlText $e.Groups[1].Value) -replace '[^\x20-\x7E]', '|'
        if (($text -ne '') -and (($script:EngineLines.Count -eq 0) -or ($script:EngineLines[$script:EngineLines.Count - 1] -ne $text))) {
            $null = $script:EngineLines.Add($text)
        }
    }
    return $r.Body
}

# the refusal line of a page (a 422), or the page's text start
function Get-Refusal([string]$Html) {
    foreach ($p in @('(?is)<p[^>]*class="[^"]*refusal[^"]*"[^>]*>(.*?)</p>', '(?is)<span id="refusal"[^>]*>(.*?)</span>', '(?is)<p id="refusal"[^>]*>(.*?)</p>')) {
        $m = [regex]::Match($Html, $p)
        if ($m.Success) { return ConvertFrom-HtmlText $m.Groups[1].Value }
    }
    $main = [regex]::Match($Html, '(?is)<main\b.*?</main>')
    if ($main.Success) {
        $t = ConvertFrom-HtmlText $main.Value
        if ($t.Length -gt 300) { $t = $t.Substring(0, 300) }
        return $t
    }
    return '(no text)'
}

function Save-HaltPage([string]$Html, [string]$Name) {
    try {
        Write-TextFile (Join-Path $outFull $Name) $Html
    }
    catch {
        Write-Host ('(could not save ' + $Name + ')')
    }
}

# A form post the policy expects to work: a redirect (or 200 for a download). Anything else stops the run.
function Send-Expected([string]$What, [string]$Path, $Fields) {
    $r = Send-Form $Path $Fields
    if ((-not (Test-Redirect $r.PostStatus)) -and ($r.PostStatus -ne 200)) {
        Save-HaltPage $r.PostBody 'halt-page.html'
        Stop-Run ($What + ' was refused with ' + $r.PostStatus + ': ' + (Get-Refusal $r.PostBody))
    }
    return $r
}

# ======================================================================================================================
# the UI process
# ======================================================================================================================
function Read-SharedText([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return '' }
    $fs = New-Object System.IO.FileStream($Path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
    try {
        $sr = New-Object System.IO.StreamReader($fs)
        return $sr.ReadToEnd()
    }
    finally {
        $fs.Dispose()
    }
}

# Kills a process and everything it started (only ever the one this script started).
function Stop-Tree([int]$ProcessId) {
    & taskkill /PID $ProcessId /T /F 2>&1 | Out-Null
}

# Removes the launch token from a console copy: it is single use and spent, and it never stays in a file.
function Clear-LaunchToken([string]$Path) {
    if (Test-Path -LiteralPath $Path) {
        try {
            $text = Read-SharedText $Path
            $clean = [regex]::Replace($text, 'launch\?t=[0-9A-Fa-f]+', 'launch?t=<redacted>')
            if ($clean -ne $text) { [System.IO.File]::WriteAllText($Path, $clean, (New-Object System.Text.UTF8Encoding($false))) }
        }
        catch {
            Write-Host ('(could not redact the launch token in ' + $Path + ': ' + $_.Exception.Message + ')')
        }
    }
}

function Get-InstanceJson {
    $f = Join-Path $userHome 'ui\instance.json'
    if (-not (Test-Path -LiteralPath $f)) { return $null }
    try { return (Get-Content -LiteralPath $f -Raw | ConvertFrom-Json) } catch { return $null }
}

# Starts the UI and returns its launch token. The process is $script:Ui.Proc.
function Start-Ui {
    $script:UiStarts++
    $n = $script:UiStarts
    $stdout = Join-Path $outFull ('ui-stdout-' + $n + '.log')
    $stderr = Join-Path $outFull ('ui-stderr-' + $n + '.log')
    $existing = Get-InstanceJson
    if ($null -ne $existing) {
        $alive = Get-Process -Id ([int](Get-Prop $existing 'pid')) -ErrorAction SilentlyContinue
        if ($null -ne $alive) {
            Stop-Run ('instance.json names a running UI (process ' + (Get-Prop $existing 'pid') + ') for this sandbox; stop it first')
        }
    }
    $argList = @()
    foreach ($a in $uiArgs) { $argList += (Format-Arg $a) }
    Write-Step ('starting the UI: ' + $uiCmd + ' ' + ($argList -join ' '))
    $proc = Start-Process -FilePath $uiCmd -ArgumentList $argList -WorkingDirectory $ws -NoNewWindow -PassThru `
        -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    $null = $proc.Handle
    $script:Ui = [pscustomobject]@{ Proc = $proc; Stdout = $stdout; Stderr = $stderr }
    Write-Step ('the UI was started by this script as process ' + $proc.Id + ' (the .cmd shell); output in ' + $stdout)
    $token = ''
    $listen = 0
    $limit = (Get-Date).AddSeconds(120)
    while ((Get-Date) -lt $limit) {
        $text = Read-SharedText $stdout
        $m = [regex]::Match($text, 'Open this address in your browser: http://127\.0\.0\.1:(\d+)/launch\?t=([0-9A-Fa-f]+)')
        if ($m.Success) {
            $listen = [int]$m.Groups[1].Value
            $token = $m.Groups[2].Value
            break
        }
        if ($proc.HasExited) {
            $all = (Read-SharedText $stdout) + "`n" + (Read-SharedText $stderr)
            $all = [regex]::Replace($all, 'launch\?t=[0-9A-Fa-f]+', 'launch?t=<redacted>')
            Stop-Run ('the UI ended with exit code ' + $proc.ExitCode + ' before it printed a launch address: ' + $all.Trim())
        }
        Start-Sleep -Milliseconds 500
    }
    if ($token -eq '') {
        Stop-Tree $proc.Id
        Stop-Run 'the UI printed no launch address in 120 seconds'
    }
    if (($Port -ne 0) -and ($listen -ne $Port)) { Write-Warning ('the UI listens on ' + $listen + ', not on ' + $Port) }
    $inst = Get-InstanceJson
    if ($null -ne $inst) { $script:UiPid = [int](Get-Prop $inst 'pid') } else { $script:UiPid = $proc.Id }
    Write-Step ('the UI listens on 127.0.0.1:' + $listen + ' (java process ' + $script:UiPid + ')')
    return [pscustomobject]@{ Port = $listen; Token = $token }
}

# GET /launch with the token: the cookie. The token and the cookie are never printed or written.
function Open-Session($Launch) {
    $web = New-Web $Launch.Port
    $r = Invoke-Web $web 'GET' ('/launch?t=' + $Launch.Token)
    if (-not (Test-Redirect $r.Status)) { Stop-Run ('GET /launch answered ' + $r.Status + ', not 303 (the launch token was refused)') }
    $m = [regex]::Match($r.SetCookie, 'aisdlc_ui=([0-9A-Fa-f]+)')
    if (-not $m.Success) { Stop-Run 'GET /launch set no aisdlc_ui cookie' }
    $web.Cookie = $m.Groups[1].Value
    $script:Web = $web
    Write-Step 'launch token exchanged for the cookie (303); one web session is kept'
}

# Stops the UI the way it offers (POST /shutdown), then, if the process is still there, only the process this script started.
function Stop-Ui([string]$Why) {
    if ($null -eq $script:Ui) { return }
    $proc = $script:Ui.Proc
    if (-not $proc.HasExited) {
        if ($null -ne $script:Web) {
            try {
                $r = Invoke-Web $script:Web 'POST' '/shutdown' @(, @('confirm', 'yes'))
                Write-Step ('stop the UI (' + $Why + '): POST /shutdown answered ' + $r.Status)
            }
            catch {
                Write-Step ('POST /shutdown failed: ' + $_.Exception.Message)
            }
        }
        $null = $proc.WaitForExit(30000)
        if (-not $proc.HasExited) {
            Write-Step ('the UI is still there after 30 seconds; stopping the process this script started (' + $proc.Id + ') and its children')
            Stop-Tree $proc.Id
            $null = $proc.WaitForExit(15000)
        }
    }
    Clear-LaunchToken $script:Ui.Stdout
    Write-Step 'the UI is stopped'
}

function Get-Descendants([int]$RootPid) {
    $all = @(Get-CimInstance -ClassName Win32_Process)
    $found = New-Object System.Collections.ArrayList
    $queue = New-Object System.Collections.Queue
    $queue.Enqueue($RootPid)
    while ($queue.Count -gt 0) {
        $p = [int]$queue.Dequeue()
        foreach ($c in @($all | Where-Object { [int]$_.ParentProcessId -eq $p })) {
            $null = $found.Add($c)
            $queue.Enqueue([int]$c.ProcessId)
        }
    }
    return @($found.ToArray())
}

# L1: the CLI child's command line, while it runs.
function Save-ChildProcesses {
    if ($script:UiPid -le 0) { return }
    try {
        $rows = @()
        foreach ($c in @(Get-Descendants $script:UiPid)) {
            $cmdline = [string]$c.CommandLine
            $cmdline = [regex]::Replace($cmdline, 'launch\?t=[0-9A-Fa-f]+', 'launch?t=<redacted>')
            $rows += [ordered]@{ processId = [int]$c.ProcessId; parentProcessId = [int]$c.ParentProcessId; name = [string]$c.Name; commandLine = $cmdline }
        }
        if ($rows.Count -gt 0) {
            $script:ChildProcesses = $rows
            Write-Step ('L1: processes below the UI: ' + (($rows | ForEach-Object { $_.name + ' (' + $_.processId + ')' }) -join ', '))
        }
    }
    catch {
        Write-Step ('L1: the child processes could not be read: ' + $_.Exception.Message)
    }
}

# ======================================================================================================================
# the jar, read only
# ======================================================================================================================
function Get-FeatureState {
    try {
        $r = Invoke-Aisdlc @('state', 'show', '--feature', $Feature) -AllowFailure -Quiet
        if ($r.Code -ne 0) { return $null }
        return (ConvertFrom-AnswerLines $r.Lines)
    }
    catch {
        return $null
    }
}

# ======================================================================================================================
# the screens
# ======================================================================================================================
function Read-Timeline([string]$Html) {
    $cur = [regex]::Match($Html, '(?is)<section\b[^>]*\bid="current"[^>]*>')
    $attrs = @{}
    if ($cur.Success) { $attrs = Get-Attrs $cur.Value }
    $status = Get-AttrOr $attrs 'data-status'
    # the stage page (UI redesign, step 3): the box names its stage and whether the feature is complete, and holds no nested
    # section; the buttons stand around the page (Next has a card of its own), so the forms are read from the whole page
    $box = Get-Region $Html '(?is)<section\b[^>]*\bid="current"[^>]*>' '(?is)</section>'
    $h1 = [regex]::Match($Html, '(?is)<h1[^>]*>(.*?)</h1>')
    $title = ''
    if ($h1.Success) { $title = ConvertFrom-HtmlText $h1.Groups[1].Value }
    $stage = -1
    $stageText = Get-AttrOr $attrs 'data-stage'
    if ($stageText -match '^\d+$') { $stage = [int]$stageText }
    $complete = ((Get-AttrOr $attrs 'data-complete') -eq 'yes')
    $forms = @(Get-Forms $Html)
    $human = [regex]::Match($box, '(?is)<div\b[^>]*class="human"[^>]*>')
    $humanAction = ''
    if ($human.Success) { $humanAction = Get-AttrOr (Get-Attrs $human.Value) 'data-action' }
    $stopDiv = [regex]::Match($box, '(?is)<div\b[^>]*class="stop"[^>]*>(.*?)</div>')
    $stopText = ''
    if ($stopDiv.Success) { $stopText = ConvertFrom-HtmlText $stopDiv.Groups[1].Value }
    $question = ''
    $qm = [regex]::Match($box, '(?is)<div\b[^>]*class="question"[^>]*>.*?<strong>(.*?)</strong>')
    if ($qm.Success) { $question = ConvertFrom-HtmlText $qm.Groups[1].Value }
    $decision = [regex]::Match($box, '(?is)<div\b[^>]*\bid="decision"[^>]*>')
    $decisionPrompt = ''
    if ($decision.Success) {
        $pm = [regex]::Match($box, '(?is)<p class="prompt">(.*?)</p>')
        if ($pm.Success) { $decisionPrompt = ConvertFrom-HtmlText $pm.Groups[1].Value }
    }
    $reason = ''
    $rm = [regex]::Match($box, '(?is)<p class="reason">(.*?)</p>')
    if ($rm.Success) { $reason = ConvertFrom-HtmlText $rm.Groups[1].Value }
    $message = ''
    $mm = [regex]::Match($box, '(?is)<p class="message">(.*?)</p>')
    if ($mm.Success) { $message = ConvertFrom-HtmlText $mm.Groups[1].Value }
    $stopReason = ''
    $srm = [regex]::Match($box, '(?is)<pre[^>]*class="[^"]*stop-reason[^"]*"[^>]*>(.*?)</pre>')
    if ($srm.Success) { $stopReason = ConvertFrom-HtmlText $srm.Groups[1].Value }
    $banner = [regex]::Match($Html, '(?is)<div id="approval-banner"[^>]*>')
    $approvalsWaiting = $false
    if ($banner.Success) { $approvalsWaiting = ($banner.Value -notmatch '\bhidden\b') }
    $failures = @()
    foreach ($f in [regex]::Matches($Html, '(?is)<li class="failure"[^>]*>(.*?)</li>')) { $failures += (ConvertFrom-HtmlText $f.Groups[1].Value) }
    $nextForm = @(Find-Forms $forms '/next$' 'main-next')
    $nextHighlighted = $false
    if ($nextForm.Count -gt 0) {
        foreach ($b in @($nextForm[0].Buttons)) { if ($b.Class -match 'highlighted') { $nextHighlighted = $true } }
    }
    return [pscustomobject]@{
        Status = $status; Stage = $stage; Complete = $complete; Title = $title; Forms = $forms; HumanAction = $humanAction
        StopText = $stopText; Question = $question; HasDecision = $decision.Success; DecisionPrompt = $decisionPrompt
        Reason = $reason; Message = $message; StopReason = $stopReason; ApprovalsWaiting = $approvalsWaiting; Failures = $failures
        NextHighlighted = $nextHighlighted; NextForm = $nextForm
        Run = @(Find-Forms $forms '/run$' 'main-run'); Resume = @(Find-Forms $forms '/resume$' 'main-resume')
        Retry = @(Find-Forms $forms '/retry$' 'main-retry'); CheckAgain = @(Find-Forms $forms '/check-again$' 'main-check-again')
    }
}

function Get-Timeline {
    $html = Get-Page ($script:Base + '/')
    $tl = Read-Timeline $html
    if ($tl.Stage -ge 0) { $script:Stage = $tl.Stage }
    if ($tl.Complete) { $script:Stage = 13 }
    $script:LastStatus = $tl.Status
    $script:LastHtml = $html
    return $tl
}

# the waiting permission requests of the live panel, with the text as shown
function Read-Approvals([string]$Html) {
    $out = @()
    $marks = [regex]::Matches($Html, '(?is)<div\b[^>]*class="approval panel"[^>]*>')
    for ($i = 0; $i -lt $marks.Count; $i++) {
        $start = $marks[$i].Index
        $end = $Html.Length
        if ($i + 1 -lt $marks.Count) { $end = $marks[$i + 1].Index }
        else {
            $e = [regex]::Match($Html.Substring($start), '(?is)</section>')
            if ($e.Success) { $end = $start + $e.Index }
        }
        $chunk = $Html.Substring($start, $end - $start)
        $id = Get-AttrOr (Get-Attrs $marks[$i].Value) 'data-request'
        $kind = ''
        $km = [regex]::Match($chunk, '(?is)<span class="badge warn"[^>]*>(.*?)</span>')
        if ($km.Success) { $kind = ConvertFrom-HtmlText $km.Groups[1].Value }
        $target = ''
        $tm = [regex]::Match($chunk, '(?is)<code class="target"[^>]*>(.*?)</code>')
        if ($tm.Success) { $target = ConvertFrom-HtmlText $tm.Groups[1].Value }
        $intention = ''
        $im = [regex]::Match($chunk, '(?is)<p class="muted intention"[^>]*>(.*?)</p>')
        if ($im.Success) { $intention = ConvertFrom-HtmlText $im.Groups[1].Value }
        $forms = @(Get-Forms $chunk)
        $once = @(Find-Forms $forms '/approvals/' 'approve-once')
        $scopes = @()
        foreach ($f in @(Find-Forms $forms '/approvals/' 'approve-run')) { $scopes += (ConvertFrom-HtmlText $f.Text) }
        $out += [pscustomobject]@{ RequestId = $id; Kind = $kind; Target = $target; Intention = $intention; Scopes = $scopes; Once = $once; Shown = (ConvertFrom-HtmlText $chunk) }
    }
    return $out
}

# Allow once, for every request that waits. Returns how many were allowed.
function Invoke-Approvals {
    $html = Get-Page ($script:Base + '/live')
    $allowed = 0
    foreach ($a in @(Read-Approvals $html)) {
        if ($a.Once.Count -eq 0) { continue }
        $form = $a.Once[0]
        $r = Send-Form $form.Action (Get-FormFields $form)
        if (Test-Redirect $r.PostStatus) {
            $allowed++
            $null = $script:Approvals.Add([ordered]@{
                    at = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); stage = $script:Stage; requestId = $a.RequestId
                    kind = $a.Kind; target = $a.Target; intention = $a.Intention; scopes = $a.Scopes; shown = $a.Shown; decision = 'once'
                })
            Add-Event 'allowed once' ($a.Kind + ': ' + $a.Target)
        }
        elseif ($r.PostStatus -eq 422) {
            Write-Step ('approval ' + $a.RequestId + ' no longer waits (422): ' + (Get-Refusal $r.PostBody))
        }
        else {
            Save-HaltPage $r.PostBody 'halt-page.html'
            Stop-Run ('POST ' + $form.Action + ' answered ' + $r.PostStatus)
        }
    }
    return $allowed
}

# the agents table of the live panel: label, model, state, tool calls (L2, L4, L8)
function Save-AgentRows {
    try {
        $html = Get-Page ($script:Base + '/live')
        foreach ($m in [regex]::Matches($html, '(?is)<tr\b([^>]*\bdata-key="[^"]+"[^>]*)>(.*?)</tr>')) {
            $k = Get-AttrOr (Get-Attrs $m.Groups[1].Value) 'data-key'
            $cells = @()
            foreach ($c in [regex]::Matches($m.Groups[2].Value, '(?is)<td[^>]*>(.*?)</td>')) { $cells += (ConvertFrom-HtmlText $c.Groups[1].Value) }
            if ($cells.Count -ge 5) {
                $script:AgentRows[$k] = [ordered]@{ key = $k; agent = $cells[0]; model = $cells[1]; state = $cells[2]; toolCalls = $cells[3]; time = $cells[4] }
            }
        }
    }
    catch {
        Write-Step ('the live panel could not be read: ' + $_.Exception.Message)
    }
}

# ---- the Q&A screen ----
function Get-QuestionText([string]$Html, [string]$Qid) {
    $region = Get-Region $Html ('(?is)<article\b[^>]*\bid="' + [regex]::Escape($Qid) + '"[^>]*>') '(?is)</article>'
    $q = ''
    $qm = [regex]::Match($region, '(?is)<p class="qtext">(.*?)</p>')
    if ($qm.Success) { $q = ConvertFrom-HtmlText $qm.Groups[1].Value }
    $rec = ''
    $rm = [regex]::Match($region, '(?is)Recommended answer</dt>\s*<dd[^>]*>(.*?)</dd>')
    if ($rm.Success) { $rec = ConvertFrom-HtmlText $rm.Groups[1].Value }
    return [pscustomobject]@{ Question = $q; Recommended = $rec }
}

function Invoke-AcceptQuestion([string]$Qid) {
    $html = Get-Page ($script:Base + '/stages/4')
    $forms = @(Get-Forms $html)
    $accept = @()
    if ($Qid -ne '') { $accept = @(Find-Forms $forms ('/questions/' + [regex]::Escape($Qid) + '/accept$')) }
    if ($accept.Count -eq 0) {
        # fall back to the question the page marks as the one the workflow waits for
        $w = [regex]::Match($html, '(?is)<article\b[^>]*class="[^"]*\bwaits\b[^"]*"[^>]*\bid="([^"]+)"')
        if (-not $w.Success) { $w = [regex]::Match($html, '(?is)<article\b[^>]*\bid="([^"]+)"[^>]*class="[^"]*\bwaits\b') }
        if ($w.Success) {
            $Qid = $w.Groups[1].Value
            $accept = @(Find-Forms $forms ('/questions/' + [regex]::Escape($Qid) + '/accept$'))
        }
    }
    if ($accept.Count -eq 0) {
        Save-HaltPage $html 'halt-page.html'
        Stop-Run ('the Q&A screen has no Accept button for the open question ' + $Qid)
    }
    $info = Get-QuestionText $html $Qid
    $r = Send-Expected ('Accept ' + $Qid) $accept[0].Action (Get-FormFields $accept[0])
    $null = $script:Answers.Add([ordered]@{ at = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); stage = $script:Stage; question = $Qid; text = $info.Question; recommended = $info.Recommended })
    Add-Event 'accepted the recommended answer' ($Qid + ': ' + $info.Question)
}

function Invoke-Decision($Tl) {
    $st = Get-FeatureState
    $type = ''
    if ($null -ne $st) {
        $os = Get-Prop $st 'openStep'
        $ans = Get-Prop $os 'answer'
        $ask = Get-Prop $ans 'ask'
        $type = [string](Get-Prop $ask 'type')
    }
    $decForms = @(Find-Forms $Tl.Forms '/decisions/')
    if ($decForms.Count -eq 0) { Stop-Run 'a decision waits, but the timeline has no decision form' }
    $wantReject = ($type -eq 'tests')
    if (($type -eq '') -and ($Tl.DecisionPrompt -match '(?i)skipped tests|missing tests')) { $wantReject = $true }
    $pick = $null
    foreach ($f in $decForms) {
        $choice = ''
        foreach ($i in @($f.Inputs)) { if ($i.Name -eq 'choice') { $choice = $i.Value } }
        if ((($choice -eq 'reject') -and $wantReject) -or (($choice -eq 'accept') -and (-not $wantReject))) { $pick = $f }
    }
    if ($null -eq $pick) { Stop-Run ('no ' + $(if ($wantReject) { 'reject' } else { 'accept' }) + ' choice among the decision forms (ask type "' + $type + '")') }
    $extra = [ordered]@{}
    $text = ''
    if ($wantReject) { $text = 'skipped tests are not accepted' }
    elseif ($pick.TextAreas -contains 'text') { $text = 'accepted by the developer of the UI run' }
    if ($text -ne '') { $extra['text'] = $text }
    $r = Send-Expected 'the decision' $pick.Action (Get-FormFields $pick $extra)
    $prompt = $Tl.DecisionPrompt
    $verdict = 'accept'
    if ($wantReject) { $verdict = 'reject' }
    $null = $script:Decisions.Add([ordered]@{ at = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); stage = $script:Stage; type = $type; choice = $verdict; text = $text; prompt = $prompt })
    Add-Event ('decided: ' + $verdict + ' (' + $type + ')') $prompt
}

# ---- human actions ----
function Invoke-HumanForm($Tl, [string]$Pattern, $Extra, [string]$What) {
    $f = @(Find-Forms $Tl.Forms $Pattern)
    if ($f.Count -eq 0) { Stop-Run ('the human action ' + $Tl.HumanAction + ' has no ' + $What + ' form on the timeline') }
    $r = Send-Form $f[0].Action (Get-FormFields $f[0] $Extra)
    if (($r.PostStatus -eq 422) -and ($Extra.Contains('path')) -and ($Extra['path'] -notmatch '^[A-Za-z]:')) {
        # the relative path was not found from the UI's folder: once more with the absolute path
        $abs = Join-Path $ws ($Extra['path'].Replace('/', '\'))
        Write-Step ('the relative path was refused (' + (Get-Refusal $r.PostBody) + '); trying ' + $abs)
        $Extra['path'] = $abs
        $r = Send-Form $f[0].Action (Get-FormFields $f[0] $Extra)
    }
    if (-not (Test-Redirect $r.PostStatus)) {
        Save-HaltPage $r.PostBody 'halt-page.html'
        Stop-Run ($What + ' was refused with ' + $r.PostStatus + ': ' + (Get-Refusal $r.PostBody))
    }
    return $r
}

function Invoke-Export {
    $html = Get-Page ($script:Base + '/stages/4')
    $f = @(Find-Forms @(Get-Forms $html) '/questions/export$')
    if ($f.Count -eq 0) {
        Add-Event 'export-questions: no open question for a BA or an API designer, nothing to export' ''
        return
    }
    $r = Invoke-Web $script:Web 'POST' $f[0].Action (Get-FormFields $f[0])
    if ($r.Status -ne 200) {
        Save-HaltPage $r.Body 'halt-page.html'
        Stop-Run ('Export was refused with ' + $r.Status + ': ' + (Get-Refusal $r.Body))
    }
    $n = $script:Exports.Count + 1
    $file = Join-Path $outFull ('questions-export-' + $n + '.md')
    Write-TextFile $file $r.Body
    $ids = @([regex]::Matches($r.Body, '(?m)^#+\s*(GQ-\d+)') | ForEach-Object { $_.Groups[1].Value })
    $null = $script:Exports.Add([ordered]@{ at = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); stage = $script:Stage; file = $file; questions = $ids })
    Add-Event 'exported the open questions' ($file)
    Invoke-AnswerExternal
}

# The replies of the BA and the API designer come back: the developer records each with "Answer for" on the Q&A screen,
# with the answerer's name (spec 17 item 1: the developer answers on the Q&A screen). The run plays them with the
# recommended answer and a stand-in name for the role, as the CLI eval's fixtures do. A stage 4 exit check needs the
# blocking ones answered.
function Invoke-AnswerExternal {
    $html = Get-Page ($script:Base + '/stages/4')
    $forms = @(Find-Forms @(Get-Forms $html) '/questions/GQ-\d+/answer-for$')
    foreach ($f in $forms) {
        $m = [regex]::Match($f.Action, '/questions/(GQ-\d+)/answer-for$')
        if (-not $m.Success) { continue }
        $qid = $m.Groups[1].Value
        $info = Get-QuestionText $html $qid
        $region = Get-Region $html ('(?is)<article\b[^>]*\bid="' + [regex]::Escape($qid) + '"[^>]*>') '(?is)</article>'
        $role = 'BA'
        $b = [regex]::Match($region, '(?is)<span class="badge"[^>]*>\s*for:\s*([a-z-]+)\s*</span>')
        if ($b.Success -and ($b.Groups[1].Value -eq 'api-designer')) { $role = 'API designer' }
        $text = $info.Recommended
        if ($text -eq '') { $text = 'Go with the recommendation.' }
        $extra = [ordered]@{ by = ($role + ' (UI run stand-in)'); text = $text }
        $r = Send-Expected ('Answer for ' + $qid) $f.Action (Get-FormFields $f $extra)
        $null = $script:Answers.Add([ordered]@{ at = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); stage = $script:Stage; question = $qid; text = $info.Question; recommended = $info.Recommended; by = $extra['by'] })
        Add-Event ('answered for the ' + $role) ($qid + ': ' + $info.Question)
    }
}

function Invoke-PrRecord {
    $html = Get-Page ($script:Base + '/pr')
    $f = @(Find-Forms @(Get-Forms $html) '/pr/record$')
    if ($f.Count -eq 0) {
        Save-HaltPage $html 'halt-page.html'
        Stop-Run 'the human action open-pr is open, but the PR panel has no form to record a number'
    }
    $number = $FirstPrNumber + $script:PrCount
    $branch = ''
    foreach ($i in @($f[0].Inputs)) { if ($i.Name -eq 'branch') { $branch = $i.Value } }
    $r = Send-Expected ('recording PR ' + $number) $f[0].Action (Get-FormFields $f[0] ([ordered]@{ number = [string]$number }))
    $script:PrCount++
    $null = $script:PrRecords.Add([ordered]@{ at = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); stage = $script:Stage; branch = $branch; number = $number })
    Add-Event ('recorded the stub PR number ' + $number) $branch
}

# ---- review pages ----
function Send-ReviewBack([string]$Doc, [string]$Comment, [string]$AnchorPattern) {
    $path = $script:Base + $(if ($Doc -eq 'plan') { '/stages/6' } else { '/stages/5' })   # the document's stage page
    $html = Get-Page $path
    $forms = @(Get-Forms $html)
    $commentForms = @(Find-Forms $forms ('/review/' + $Doc + '/comments$'))
    if ($commentForms.Count -eq 0) {
        Save-HaltPage $html 'halt-page.html'
        Stop-Run ('the review page of ' + $Doc + '.md has no comment form (is the document at its review stage?)')
    }
    $pick = $null
    foreach ($f in $commentForms) {
        foreach ($i in @($f.Inputs)) { if (($i.Name -eq 'anchor') -and ($i.Value -match $AnchorPattern) -and ($null -eq $pick)) { $pick = $f } }
    }
    if ($null -eq $pick) { $pick = $commentForms[0] }
    $anchor = ''
    foreach ($i in @($pick.Inputs)) { if ($i.Name -eq 'anchor') { $anchor = $i.Value } }
    $null = Send-Expected ('the comment on ' + $Doc + '.md ' + $anchor) $pick.Action (Get-FormFields $pick ([ordered]@{ text = $Comment }))
    Add-Event ('review comment on ' + $Doc + '.md, block ' + $anchor) $Comment
    $html = Get-Page $path
    $back = @(Find-Forms @(Get-Forms $html) ('/review/' + $Doc + '/send-back$'))
    if ($back.Count -eq 0) {
        Save-HaltPage $html 'halt-page.html'
        Stop-Run ('the review page of ' + $Doc + '.md offers no Send back after the comment: ' + (Get-Refusal $html))
    }
    $sig0 = Get-Sig (Get-Timeline)
    $r = Send-Expected ('Send back of ' + $Doc + '.md') $back[0].Action (Get-FormFields $back[0])
    $null = $script:SentBack.Add([ordered]@{ at = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); stage = $script:Stage; document = ($Doc + '.md'); anchor = $anchor; comment = $Comment; location = $r.Location })
    Add-Event ('sent ' + $Doc + '.md back') ($r.Location)
    Wait-Changed $sig0
}

# ---- the timeline's main buttons ----
# The signature of what the timeline shows, to see that a click did something.
function Get-Sig($Tl) {
    return (@($Tl.Status, $Tl.Stage, $Tl.Question, $Tl.DecisionPrompt, $Tl.HumanAction, $Tl.NextHighlighted, $Tl.Run.Count, $Tl.StopText, $Tl.Complete) -join '|')
}

# After a click: wait until the timeline shows something else (the run started, the stage moved, a question came). A browser
# user sees the page change; clicking again before it did could press Next twice.
function Wait-Changed([string]$Sig0) {
    $limit = (Get-Date).AddSeconds(40)
    while ((Get-Date) -lt $limit) {
        Start-Sleep -Seconds 1
        $t = Get-Timeline
        if ((Get-Sig $t) -ne $Sig0) { return }
    }
    Write-Step 'the timeline showed the same for 40 seconds after the click'
}

# The same main button pressed again and again at one place is a loop.
function Test-Press([string]$Kind) {
    $key = $Kind + '|' + $script:NextPresses + '|' + $script:Stage
    if (-not $script:Presses.ContainsKey($key)) { $script:Presses[$key] = 0 }
    $script:Presses[$key] = $script:Presses[$key] + 1
    if ($script:Presses[$key] -gt 8) { Stop-Run ('"' + $Kind + '" was pressed 8 times at stage ' + $script:Stage + ' and the run did not move on') }
}

function Send-Next($Tl) {
    if ($Tl.NextForm.Count -eq 0) { Stop-Run 'the timeline has no Next button' }
    $from = $script:Stage
    Test-Press 'Next'
    $sig0 = Get-Sig $Tl
    $r = Send-Form $Tl.NextForm[0].Action (Get-FormFields $Tl.NextForm[0])
    if (Test-Redirect $r.PostStatus) {
        $script:PendingHuman = ''
        $script:NextPresses++
        Add-Event ('Next from stage ' + $from) $r.Location
        Wait-Changed $sig0
        return
    }
    Save-HaltPage $r.PostBody 'halt-page.html'
    $t = Read-Timeline $r.PostBody
    $why = Get-Refusal $r.PostBody
    if ($t.Failures.Count -gt 0) { $why = $why + ' Exit checks: ' + ($t.Failures -join ' | ') }
    Stop-Run ('Next from stage ' + $from + ' was refused with ' + $r.PostStatus + ': ' + $why + ' (Go on anyway is never pressed)')
}

function Send-Run($Tl) {
    $f = $Tl.Run[0]
    $label = 'Run'
    if ($f.Buttons.Count -gt 0) { $label = [string]$f.Buttons[0].Text }
    Test-Press $label
    $sig0 = Get-Sig $Tl
    $r = Send-Form $f.Action (Get-FormFields $f)
    if (-not (Test-Redirect $r.PostStatus)) {
        Save-HaltPage $r.PostBody 'halt-page.html'
        Stop-Run ($label + ' was refused with ' + $r.PostStatus + ': ' + (Get-Refusal $r.PostBody))
    }
    $script:PendingHuman = ''
    Add-Event ($label) ('stage ' + $script:Stage)
    Wait-Changed $sig0
}

# ======================================================================================================================
# the policy, one look at a time
# ======================================================================================================================
function Test-HumanTurn([string]$Key) {
    # true the first time this human action is seen; false once it was done and Continue is due
    if ($script:PendingHuman -eq $Key) { return $false }
    if (-not $script:HumanCount.ContainsKey($Key)) { $script:HumanCount[$Key] = 0 }
    $script:HumanCount[$Key] = $script:HumanCount[$Key] + 1
    if ($script:HumanCount[$Key] -gt 4) { Stop-Run ('the human action ' + $Key + ' came back more than 4 times') }
    return $true
}

function Invoke-Idle($Tl) {
    if ($Tl.Complete) { $script:Completed = $true; return }
    $stage = $Tl.Stage
    if ($Tl.StopText -ne '') {
        Save-HaltPage $script:LastHtml 'halt-page.html'
        Stop-Run ('the jar stopped: ' + $Tl.StopText + ' ' + $Tl.StopReason + ' ' + $Tl.Reason)
    }
    if ($script:AgentsDirty) { Save-AgentRows; $script:AgentsDirty = $false }

    # the review rounds, when the stage is done
    if ($Tl.NextHighlighted -and ($stage -eq 5) -and (-not $script:ClarifySent)) {
        $script:ClarifySent = $true
        Send-ReviewBack 'clarifications' 'Please say in one sentence why this was decided as it was.' '^C-\d+$'
        $script:AgentsDirty = $true
        return
    }
    if ($Tl.NextHighlighted -and ($stage -eq 6) -and (-not $script:PlanSent)) {
        $script:PlanSent = $true
        Send-ReviewBack 'plan' 'Please name the test that shows this is done.' '^P\d+-T\d+$|^P\d+$'
        $script:AgentsDirty = $true
        return
    }

    # a human action
    $action = $Tl.HumanAction
    if ($action -ne '') {
        $key = [string]$stage + '|' + $action + '|' + $script:NextPresses   # one key for each visit of a stage (stages 8 to 10 come once for each phase)

        switch ($action) {
            'advance' { Send-Next $Tl; return }
            'gather-inputs' {
                # stage 1, Gather inputs (slice 2): the design through the path field, then Inputs complete; then Continue
                $ingestKey = $key + '|ingest'
                $doneKey = $key + '|input-done'
                if (-not $script:HumanCount.ContainsKey($ingestKey)) {
                    if (Test-HumanTurn $ingestKey) {
                        $null = Invoke-HumanForm $Tl '/inputs/design$' ([ordered]@{ path = $docxPath }) 'Read the design in'
                        $script:PendingHuman = $ingestKey
                        Add-Event 'ingested the design' $docxPath
                        return
                    }
                }
                if (Test-HumanTurn $doneKey) {
                    $null = Invoke-HumanForm $Tl '/human/input-done$' ([ordered]@{}) 'Inputs complete'
                    $script:PendingHuman = $doneKey
                    Add-Event 'said the inputs are complete' 'Inputs complete (POST .../human/input-done, confirm=yes)'
                    return
                }
            }
            'run-command' {
                $ingest = @(Find-Forms $Tl.Forms '/human/ingest$')
                $pin = @(Find-Forms $Tl.Forms '/human/pin$')
                if ($ingest.Count -gt 0) {
                    if (Test-HumanTurn $key) {
                        $null = Invoke-HumanForm $Tl '/human/ingest$' ([ordered]@{ path = $docxPath }) 'Ingest'
                        $script:PendingHuman = $key
                        Add-Event 'ingested the design' $docxPath
                        return
                    }
                }
                elseif ($pin.Count -gt 0) {
                    if (Test-HumanTurn $key) {
                        $null = Invoke-HumanForm $Tl '/human/pin$' ([ordered]@{ path = $contractPath; name = $contractName }) 'Pin'
                        $script:PendingHuman = $key
                        Add-Event 'pinned the contract' ($contractPath + ' as ' + $contractName)
                        return
                    }
                }
                else {
                    Save-HaltPage $script:LastHtml 'halt-page.html'
                    Stop-Run 'the jar asked the human to run a command the policy does not know (run-command with a copy button)'
                }
            }
            'export-questions' {
                if (Test-HumanTurn $key) {
                    Invoke-Export
                    $script:PendingHuman = $key
                    return
                }
            }
            'open-pr' {
                if (Test-HumanTurn $key) {
                    Invoke-PrRecord
                    $script:PendingHuman = $key
                    return
                }
            }
            default {
                Save-HaltPage $script:LastHtml 'halt-page.html'
                Stop-Run ('the jar asked the human for "' + $action + '"; the policy has no answer for it')
            }
        }
        # the action is done: Continue
        if ($Tl.Run.Count -gt 0) { Send-Run $Tl; return }
        if ($Tl.NextHighlighted) { Send-Next $Tl; return }
        Stop-Run ('the human action ' + $action + ' is done, but the timeline offers neither Continue nor Next')
    }

    # stage 12, the retro (slice 2): its answer is noted once (with no new signal no model was called); Next completes the feature
    if ($Tl.NextHighlighted -and ($stage -eq 12) -and (-not $script:RetroNoted)) {
        $script:RetroNoted = $true
        Add-Event 'stage 12 (the retro) is done' $Tl.Message
    }
    if ($Tl.NextHighlighted) { Send-Next $Tl; return }
    if ($Tl.Run.Count -gt 0) { Send-Run $Tl; return }
    Save-HaltPage $script:LastHtml 'halt-page.html'
    Stop-Run ('the timeline is idle at stage ' + $stage + ' and offers nothing the policy presses (main buttons: Check again ' +
        $Tl.CheckAgain.Count + ', Retry ' + $Tl.Retry.Count + ', Resume ' + $Tl.Resume.Count + ')')
}

function Invoke-Waiting($Tl) {
    $sig0 = Get-Sig $Tl
    if ($Tl.Question -ne '') {
        Invoke-AcceptQuestion $Tl.Question
        Wait-Changed $sig0
        return
    }
    if ($Tl.HasDecision) {
        Invoke-Decision $Tl
        Wait-Changed $sig0
        return
    }
    Save-HaltPage $script:LastHtml 'halt-page.html'
    Stop-Run 'the run waits for the developer, but neither a question nor a decision is shown'
}

# L10: stop the UI this script started, start it again, press Resume.
function Invoke-ResumeCheck($Tl) {
    $st = Get-FeatureState
    $os = Get-Prop $st 'openStep'
    $sid = [string](Get-Prop $os 'sdkSessionId')
    $stepId = [string](Get-Prop $os 'id')
    if (($sid -eq '') -or ($stepId -eq '')) { return }   # the session is not attached yet: look again at the next poll
    if (-not $script:StepFirstSeen.ContainsKey($stepId)) { $script:StepFirstSeen[$stepId] = Get-Date }
    if (((Get-Date) - $script:StepFirstSeen[$stepId]).TotalSeconds -lt 25) { return }   # let the builder work first
    $historyBefore = @(Get-Prop $st 'history').Count
    Write-Step ('L10: the first builder step (' + $stepId + ', session ' + $sid + ') runs; stopping the UI process this script started')
    Save-ChildProcesses
    Stop-Tree $script:Ui.Proc.Id
    $null = $script:Ui.Proc.WaitForExit(30000)
    Clear-LaunchToken $script:Ui.Stdout
    $script:Resume = [ordered]@{ stepId = $stepId; sessionBefore = $sid; stoppedAt = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'); historyBefore = $historyBefore; resumed = $false; needsResumeSeen = $false }
    $script:ResumeDone = $true
    $launch = Start-Ui
    Open-Session $launch
    $limit = (Get-Date).AddSeconds(90)
    $seen = $false
    while ((Get-Date) -lt $limit) {
        $t = Get-Timeline
        if ($t.Status -eq 'NEEDS_RESUME') { $seen = $true; break }
        Start-Sleep -Seconds 2
    }
    $script:Resume['needsResumeSeen'] = $seen
    if (-not $seen) {
        Save-HaltPage $script:LastHtml 'halt-page.html'
        Stop-Run ('L10: after the restart the timeline did not show NEEDS_RESUME (it shows ' + $script:LastStatus + ')')
    }
    $t = Get-Timeline
    if ($t.Resume.Count -eq 0) { Stop-Run 'L10: NEEDS_RESUME shows no Resume button' }
    $r = Send-Form $t.Resume[0].Action (Get-FormFields $t.Resume[0])
    if (-not (Test-Redirect $r.PostStatus)) {
        Save-HaltPage $r.PostBody 'halt-page.html'
        Stop-Run ('L10: Resume was refused with ' + $r.PostStatus + ': ' + (Get-Refusal $r.PostBody))
    }
    $script:Resume['resumed'] = $true
    Add-Event 'Resume pressed after the restart (L10)' ('step ' + $stepId)
}

function Invoke-Moving($Tl) {
    $st = $null
    if ($Tl.Status -in @('AGENT_RUNNING', 'WAITING_FOR_APPROVAL')) {
        $st = Get-FeatureState
        $os = Get-Prop $st 'openStep'
        $id = [string](Get-Prop $os 'id')
        if (($id -ne '') -and (-not $script:StepFirstSeen.ContainsKey($id))) { $script:StepFirstSeen[$id] = Get-Date }
        if (($id -ne '') -and (-not $script:AgentStepIds.Contains($id))) {
            $null = $script:AgentStepIds.Add($id)
            Add-Event ('agent step ' + $script:AgentStepIds.Count + ' started') ($id + ', ' + $Tl.Status)
            $script:AgentsDirty = $true
            if ($script:ChildProcesses.Count -eq 0) { Start-Sleep -Seconds 3; Save-ChildProcesses }
            if ($script:AgentStepIds.Count -gt $MaxAgentSteps) {
                Stop-Run ('more than ' + $MaxAgentSteps + ' agent steps started (-MaxAgentSteps)')
            }
        }
    }
    if ($Tl.ApprovalsWaiting -or ($Tl.Status -eq 'WAITING_FOR_APPROVAL')) {
        $null = Invoke-Approvals
    }
    if ($ResumeCheck -and (-not $script:ResumeDone) -and ($Tl.Stage -eq 8) -and ($Tl.Status -eq 'AGENT_RUNNING')) {
        Invoke-ResumeCheck $Tl
    }
}

# ======================================================================================================================
# the run
# ======================================================================================================================
$script:AgentsDirty = $false
$script:LastHtml = ''
$envSet = @{
    'AISDLC_USER_HOME' = $userHome; 'JAVA_HOME' = $jdkFull; 'PATH' = ($pathHead + ';' + $env:PATH)
    'AISDLC_HOME' = $null; 'AISDLC_TEAM_DIR' = $null
}
$savedEnv = Set-Env $envSet
$gradeResult = $null
$finalFile = Join-Path $outFull 'final-precheck.json'
try {
    try {
        if (($null -ne (Get-FeatureState))) {
            Stop-Run ('feature ' + $Feature + ' exists in the workspace already (it was used). Make a fresh run folder with New-BuildEvalWorkspace.ps1 -NoFeature.')
        }
        $launch = Start-Ui
        Open-Session $launch

        # ---- the features list: the repo, and Start ----
        $home1 = Get-Page '/'
        $repoId = ''
        foreach ($m in [regex]::Matches($home1, '(?is)<section\b[^>]*\bdata-repo-id="([^"]+)"[^>]*>(.*?)</section>')) {
            $pm = [regex]::Match($m.Groups[2].Value, '(?is)<span class="mono"[^>]*>(.*?)</span>')
            $path = ''
            if ($pm.Success) { $path = ConvertFrom-HtmlText $pm.Groups[1].Value }
            if (($path -ieq $ws) -or ($repoId -eq '')) { $repoId = [System.Net.WebUtility]::HtmlDecode($m.Groups[1].Value) }
        }
        if ($repoId -eq '') {
            Save-HaltPage $home1 'halt-page.html'
            Stop-Run 'the features list shows no repo'
        }
        $script:RepoId = $repoId
        $script:Base = '/r/' + $repoId + '/f/' + $Feature
        Add-Event 'the UI is open on the features list' ('repo id ' + $repoId + '; top bar: ' + $(if ($script:EngineLines.Count -gt 0) { $script:EngineLines[0] } else { '?' }))
        $startForm = @(Find-Forms @(Get-Forms $home1) ('/r/' + [regex]::Escape($repoId) + '/features$'))
        if ($startForm.Count -eq 0) { Stop-Run 'the features list has no Start form' }
        $r = Send-Form $startForm[0].Action (Get-FormFields $startForm[0] ([ordered]@{ name = $Feature; mode = 'full' }))
        if (-not (Test-Redirect $r.PostStatus)) {
            Save-HaltPage $r.PostBody 'halt-page.html'
            Stop-Run ('Start was refused with ' + $r.PostStatus + ': ' + (Get-Refusal $r.PostBody))
        }
        Add-Event ('started the feature ' + $Feature + ' in mode full') ''

        # ---- the loop ----
        $last = ''
        $same = 0
        while (-not $script:Completed) {
            if ((Get-Date) -gt $deadline) { Stop-Run ('the timeout of ' + $TimeoutMinutes + ' minutes') }
            $tl = Get-Timeline
            $sig = [string]$tl.Stage + '|' + $tl.Status + '|' + $script:PendingHuman + '|' + $script:Events.Count
            if (($tl.Status -in @('STEPPING', 'AGENT_RUNNING', 'WAITING_FOR_APPROVAL')) -or ($sig -ne $last)) { $same = 0; $last = $sig } else { $same++ }
            if ($same -gt 40) { Stop-Run ('no progress: the timeline stayed at stage ' + $tl.Stage + ' (' + $tl.Status + ') for too long') }
            switch ($tl.Status) {
                'STEPPING' { Invoke-Moving $tl; Start-Sleep -Seconds $PollSeconds }
                'AGENT_RUNNING' { Invoke-Moving $tl; Start-Sleep -Seconds $PollSeconds }
                'WAITING_FOR_APPROVAL' { Invoke-Moving $tl; Start-Sleep -Seconds 2 }
                'WAITING_FOR_DEVELOPER' { Invoke-Waiting $tl }
                'IDLE' {
                    Invoke-Idle $tl
                    if (-not $script:Completed) { Start-Sleep -Seconds 2 }
                }
                'ENGINE_PROBLEM' {
                    Save-HaltPage $script:LastHtml 'halt-page.html'
                    Stop-Run ('a run is in error (ENGINE_PROBLEM): ' + $tl.Reason + ' ' + $tl.Message)
                }
                'HELD_ELSEWHERE' {
                    Stop-Run ('a terminal holds the run (HELD_ELSEWHERE): ' + $tl.Reason)
                }
                'NEEDS_RESUME' {
                    Save-HaltPage $script:LastHtml 'halt-page.html'
                    Stop-Run 'an open step waits to be resumed (NEEDS_RESUME), and the policy did not restart the UI'
                }
                default {
                    Save-HaltPage $script:LastHtml 'halt-page.html'
                    Stop-Run ('the timeline shows a status the policy does not know: "' + $tl.Status + '"')
                }
            }
        }
        Save-AgentRows
        Add-Event 'the feature is complete (stage 13)' ''
    }
    catch {
        $script:Halted = $_.Exception.Message
        if ($script:Halted.StartsWith('STOP: ')) { $script:Halted = $script:Halted.Substring(6) }
        Write-Warning ('The run stops here: ' + $script:Halted)
        if (-not $_.Exception.Message.StartsWith('STOP: ')) { Write-Step ('(an error of the script itself) ' + $_.ScriptStackTrace) }

        # a running agent is stopped (the step stays open, nothing is abandoned)
        try {
            if (($null -ne $script:Web) -and ($script:LastStatus -in @('AGENT_RUNNING', 'WAITING_FOR_APPROVAL', 'STEPPING')) -and ($script:Base -ne '')) {
                $t = Get-Timeline
                $sa = @(Find-Forms $t.Forms '/stop-agent$')
                if ($sa.Count -gt 0) {
                    $null = Send-Form $sa[0].Action (Get-FormFields $sa[0])
                    Write-Step 'Stop agent pressed: the open step stays open'
                    Start-Sleep -Seconds 3
                }
            }
        }
        catch {
            Write-Step ('Stop agent could not be pressed: ' + $_.Exception.Message)
        }
    }
    if ($null -ne $script:Web) {
        try { Save-AgentRows } catch { Write-Host '(agents not read)' }
    }
    Save-ChildProcesses
}
finally {
    try { Stop-Ui 'end of the run' } catch { Write-Host ('(the UI stop failed: ' + $_.Exception.Message + ')') }
    Restore-Env $savedEnv
}

# ======================================================================================================================
# after the run: the final precheck, the run log, the grader, the evidence
# ======================================================================================================================
$finishedAt = (Get-Date).ToUniversalTime()
$savedEnv = Set-Env @{ 'AISDLC_USER_HOME' = $userHome; 'JAVA_HOME' = $jdkFull; 'PATH' = ($pathHead + ';' + $env:PATH); 'AISDLC_HOME' = $null; 'AISDLC_TEAM_DIR' = $null }
$topBranch = ''
$planPhases = 0
$usageLines = @()
$trailers = @()
$finalState = $null
try {
    # ---- the final precheck, as the human, on the top branch (as the build eval does) ----
    $planFile = Join-Path $ws ('docs\aisdlc\' + $Feature + '\plan.md')
    if (Test-Path -LiteralPath $planFile) {
        $planPhases = @([regex]::Matches([System.IO.File]::ReadAllText($planFile), '(?m)^###\s+P\d+\s*:')).Count
    }
    if (($null -eq $script:Halted) -and ($planPhases -ge 1)) {
        try {
            $topBranch = 'aisdlc/' + $Feature + '/p' + $planPhases
            $current = ((Invoke-Git $ws @('rev-parse', '--abbrev-ref', 'HEAD')).Lines -join '').Trim()
            if ($current -ne $topBranch) { Invoke-Git $ws @('switch', '-q', $topBranch) | Out-Null }
            $pc = Invoke-Aisdlc @('precheck', '--force', '--feature', $Feature) -AllowFailure
            Write-Step ('the final precheck ended with exit code ' + $pc.Code)
            $dir = Join-Path $ws ('.aisdlc\local\prechecks\' + $Feature)
            $newest = @(Get-ChildItem -LiteralPath $dir -Filter 'PC-*.json' -File -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -Last 1)
            if ($newest.Count -eq 1) { Copy-Item -LiteralPath $newest[0].FullName -Destination $finalFile -Force }
        }
        catch {
            $script:Halted = 'the final precheck could not run: ' + $_.Exception.Message
            Write-Warning $script:Halted
        }
    }

    # ---- what the run left ----
    $runOut = Join-Path $outFull 'run'
    New-Item -ItemType Directory -Force -Path $runOut | Out-Null
    $stateFile = Join-Path $ws ('.aisdlc\local\' + $Feature + '.json')
    if (Test-Path -LiteralPath $stateFile) { Copy-Item -LiteralPath $stateFile -Destination (Join-Path $runOut 'state.json') -Force }
    Invoke-Git $ws @('log', '--all', '--graph', '--decorate', '--format=%h %d %s') -AllowFailure | ForEach-Object { $_.Lines } |
        Set-Content -LiteralPath (Join-Path $runOut 'git-log.txt') -Encoding Ascii
    (Invoke-Git $ws @('status', '--porcelain') -AllowFailure).Lines | Set-Content -LiteralPath (Join-Path $runOut 'git-status.txt') -Encoding Ascii

    # ---- the usage of the UI's sessions (L4) ----
    $usageFile = Join-Path $ws ('.aisdlc\local\usage\' + $Feature + '.jsonl')
    if (Test-Path -LiteralPath $usageFile) {
        foreach ($l in @(Get-Content -LiteralPath $usageFile)) {
            if ($l.Trim() -eq '') { continue }
            try { $usageLines += ($l | ConvertFrom-Json) } catch { Write-Host '(a usage line could not be read)' }
        }
        Copy-Item -LiteralPath $usageFile -Destination (Join-Path $runOut 'usage.jsonl') -Force
    }

    # ---- the commit trailers (L4) ----
    $sep = [string][char]0x1e
    $fs = [string][char]0x1f
    $gl = Invoke-Git $ws @('log', '--all', ('--format=%h' + $fs + '%s' + $fs + '%(trailers:only,unfold)' + $sep)) -AllowFailure
    foreach ($rec in (($gl.Lines -join "`n") -split $sep)) {
        $parts = $rec.Trim() -split $fs
        if ($parts.Count -ge 3) {
            $tr = @($parts[2] -split "`n" | Where-Object { $_ -match '^AI-' } | ForEach-Object { $_.Trim() })
            if ($tr.Count -gt 0) { $trailers += [ordered]@{ commit = $parts[0]; subject = $parts[1]; trailers = $tr } }
        }
    }

    # ---- the state at the end, read only (for L10) ----
    $finalState = Get-FeatureState
}
finally {
    Restore-Env $savedEnv
}

# ---- the run log for the grader (runs.json: one entry for each agent session of the UI) ----
$runsList = @()
$k = 0
foreach ($u in $usageLines) {
    $k++
    $outcome = [string](Get-Prop $u 'outcome')
    $okRun = ($outcome -eq 'idle')
    $secs = 0
    $dur = Get-Prop $u 'durationMs'
    if ($null -ne $dur) { $secs = [int]([double]$dur / 1000) }
    $runsList += [ordered]@{
        name = ('session-' + $k + '-' + [string](Get-Prop $u 'work')); skill = [string](Get-Prop $u 'agent'); exitCode = $(if ($okRun) { 0 } else { 1 })
        timedOut = ($outcome -eq 'timeout'); seconds = $secs; outcome = $(if ($okRun) { 'ok' } else { $outcome })
    }
}
$runsFile = Join-Path $outFull 'runs.json'
Write-TextFile $runsFile ([ordered]@{ schema = 1; runs = $runsList; halted = $script:Halted } | ConvertTo-Json -Depth 6)

# ---- grade ----
$gradeArgs = @('-jar', $graderFull, 'grade-build', '--workspace', $ws, '--origin', $origin, '--key', $keyFull, '--out', $outFull, '--runs', $runsFile, '--front-end', 'ui')
if (Test-Path -LiteralPath $finalFile) { $gradeArgs += @('--final-precheck', $finalFile) }
Write-Step ('grade: ' + $Java + ' ' + ($gradeArgs -join ' '))
$grade = Invoke-Program $Java $gradeArgs
foreach ($line in $grade.Lines) { Write-Host ('    ' + $line) }
Add-Content -LiteralPath $script:LogFile -Value ($grade.Lines | ForEach-Object { '    ' + $_ }) -Encoding UTF8
Write-Step ('report: ' + (Join-Path $outFull 'report.md'))

# ======================================================================================================================
# the evidence for L1 to L14
# ======================================================================================================================
$copilotHome = $env:COPILOT_HOME
if (-not $copilotHome) { $copilotHome = Join-Path $env:USERPROFILE '.copilot' }
$checks = [ordered]@{}
function Set-Check([string]$Id, [string]$Title, [string]$Status, [string[]]$Notes, $Data = $null) {
    $checks[$Id] = [ordered]@{ title = $Title; status = $Status; notes = @($Notes); data = $Data }
}

# L1
$copilotProc = @($script:ChildProcesses | Where-Object { ($_.name -match 'copilot') -or ($_.commandLine -match '--stdio') })
$l1Notes = @()
$l1Status = 'not seen'
if ($copilotProc.Count -gt 0) {
    $cl = [string]$copilotProc[0].commandLine
    $flags = @('--server', '--no-auto-update', '--stdio')
    $missing = @($flags | Where-Object { $cl -notmatch [regex]::Escape($_) })
    $l1Notes += ('command line: ' + $cl)
    if ($missing.Count -eq 0) { $l1Status = 'collected: the flags --server --no-auto-update --stdio are on the command line' }
    else { $l1Status = 'collected, flags missing: ' + ($missing -join ' ') }
}
else { $l1Notes += 'no copilot process below the UI was seen (the engine starts at the first agent step)' }

$l1Notes += ('the top bar showed: ' + (($script:EngineLines | ForEach-Object { '"' + $_ + '"' }) -join ' then '))
$l1Notes += 'to read by eye: CLI 1.0.96 (not a cached newer one), protocol 3, signed in'
Set-Check 'L1' 'The UI starts the installed CLI with forStdio(path); the child has --server --no-auto-update --stdio; the engine is 1.0.96, protocol 3, signed in' $l1Status $l1Notes $script:ChildProcesses

# L2 (what usage.jsonl shows)
$agentsSeen = @($usageLines | ForEach-Object { [string](Get-Prop $_ 'agent') } | Sort-Object -Unique)
$l2Notes = @('agents of the usage lines: ' + ($agentsSeen -join ', '))
$qualified = @($agentsSeen | Where-Object { $_ -match '^aisdlc:' })
$l2Status = 'partly: by hand for the rest'
if (($usageLines.Count -gt 0) -and ($qualified.Count -eq $agentsSeen.Count)) { $l2Status = 'collected: every session of the run used a qualified aisdlc: agent' }
elseif ($usageLines.Count -eq 0) { $l2Status = 'not seen: no usage line' }
Set-Check 'L2' 'A selected-agent session with the qualified name starts' $l2Status $l2Notes ($agentsSeen)

# L3
Set-Check 'L3' 'The selected agent sees the repo''s instructions' 'for the user, by hand' @('needs a model prompt about the marker in the sample repo''s copilot-instructions.md (about 1 premium request)')

# L4
$models = @($usageLines | ForEach-Object { [string](Get-Prop $_ 'model') } | Sort-Object -Unique)
$reported = @($trailers | Where-Object { ($_.trailers -join ' ') -match 'AI-Model-Reported:' })
$cost = 0.0
foreach ($u in $usageLines) { $c = Get-Prop $u 'cost'; if ($null -ne $c) { $cost += [double]$c } }
$l4Notes = @(
    ('models in usage.jsonl: ' + ($models -join ', ')),
    ('sessions: ' + $usageLines.Count + '; sum of cost (premium requests, to be checked against the expected 20 to 30): ' + $cost),
    ('commits with AI-Model-Reported: ' + $reported.Count)
)
$l4Status = 'partly: compare the model names with the tier model by eye'
if (($usageLines.Count -gt 0) -and ($reported.Count -gt 0)) { $l4Status = 'collected: usage names the model, and builder commits carry AI-Model-Reported' }
elseif ($usageLines.Count -eq 0) { $l4Status = 'not seen: no usage line' }
Set-Check 'L4' 'assistant.usage names the tier model; a builder commit carries AI-Model-Reported; the cost of a session' $l4Status $l4Notes ([ordered]@{ models = $models; cost = $cost; trailers = $reported })

# L5
$pluginText = '?'
if (Test-Path -LiteralPath $installJson) {
    $plugins = @(Get-Prop (Get-Content -LiteralPath $installJson -Raw | ConvertFrom-Json) 'plugins')
    $pluginText = (($plugins | Where-Object { $null -ne $_ } | ForEach-Object { [string](Get-Prop $_ 'name') + ' (' + [string](Get-Prop $_ 'mode') + ')' }) -join ', ')
}
$l5 = @(('the plugin folders come from install.json: ' + $pluginText))
Set-Check 'L5' 'The agents load from the plugin folders alone, with their prefix' 'partly: the agents ran with the aisdlc: prefix (see L2); a clash cannot be seen on the laptop' $l5

# L6
$l6 = @(
    ('permission requests reached the screen: ' + $script:Approvals.Count + ' (none was approved by the UI itself)'),
    'that a guarded call is denied by the Java callback needs a prompt that asks for one (about 1 premium request)'
)
$l6s = 'for the user, by hand'
if ($script:Approvals.Count -gt 0) { $l6s = 'partly: requests did reach the screen, so a call with no decision is not auto-approved; the denial needs a prompt, by hand' }
Set-Check 'L6' 'The Java callback fires for the selected agent and denies a guarded call; no decision still reaches the screen' $l6s $l6

# L7
Set-Check 'L7' 'The permission request''s fields hold the command text and path' $(if ($script:Approvals.Count -gt 0) { 'collected: ' + $script:Approvals.Count + ' request(s), fields as shown' } else { 'not seen: no request reached the screen' }) @(
    'the screen shows: kind (badge), target (command, else path, else url, else tool name), the intention, and the scopes offered for "Allow for the rest of this run"',
    'the field names of the SDK request are in the UI code (PendingPermission); the lines below are what the developer saw'
) @($script:Approvals.ToArray())

# L8
Set-Check 'L8' 'Partial output of a long shell command arrives as it runs; subagent events arrive' 'for the user, by hand' @(
    'the live panel''s agents table of the run is listed below (state, tool calls); the streaming itself needs JavaScript in a browser'
) @($script:AgentRows.Values)

# L9 / L11 / L12: the CLI's own files for the UI's sessions
$sessionIds = @($usageLines | ForEach-Object { [string](Get-Prop $_ 'sdkSession') } | Where-Object { $_ -ne '' } | Sort-Object -Unique)
$l9 = @()
$hookStarts = 0
$toolNames = @{}
$webTools = @()
foreach ($sid in $sessionIds) {
    $ev = Join-Path $copilotHome ('session-state\' + $sid + '\events.jsonl')
    if (Test-Path -LiteralPath $ev) {
        $lines = 0
        foreach ($line in [System.IO.File]::ReadLines($ev)) {
            $lines++
            if ($line.Contains('"hook.start"')) { $hookStarts++ }
            foreach ($m in [regex]::Matches($line, '"toolName"\s*:\s*"([^"]+)"')) { $toolNames[$m.Groups[1].Value] = $true }
        }
        $l9 += [ordered]@{ session = $sid; file = $ev; lines = $lines; exists = $true }
    }
    else { $l9 += [ordered]@{ session = $sid; file = $ev; lines = 0; exists = $false } }
}
foreach ($t in $toolNames.Keys) { if ($t -match '(?i)web|fetch|http|url|search') { $webTools += $t } }
$l9found = @($l9 | Where-Object { $_.exists }).Count
$l9s = 'not seen: no session ID in usage.jsonl'
if ($sessionIds.Count -gt 0) {
    if ($l9found -eq $sessionIds.Count) { $l9s = 'collected: events.jsonl exists for all ' + $sessionIds.Count + ' session(s)' }
    else { $l9s = 'collected, files missing: ' + $l9found + ' of ' + $sessionIds.Count + ' session(s) have an events.jsonl' }
}
Set-Check 'L9' 'The CLI child writes session-state/<id>/events.jsonl for the UI''s sessions; aisdlc watch follows it' $l9s @(
    ('Copilot home read: ' + $copilotHome),
    'that aisdlc watch in a terminal follows it is for the user, by hand'
) $l9

$toolsFile = Join-Path $ws '.aisdlc\local\activity\tools.jsonl'
$toolLines = 0
$toolDecisions = @{}
$toolSessions = @{}
if (Test-Path -LiteralPath $toolsFile) {
    foreach ($line in [System.IO.File]::ReadLines($toolsFile)) {
        if ($line.Trim() -eq '') { continue }
        $toolLines++
        try {
            $o = $line | ConvertFrom-Json
            $d = [string](Get-Prop $o 'decision')
            if (-not $toolDecisions.ContainsKey($d)) { $toolDecisions[$d] = 0 }
            $toolDecisions[$d]++
            $s = [string](Get-Prop $o 'sessionId')
            if ($s -ne '') { $toolSessions[$s] = $true }
        }
        catch { Write-Host '(a tools.jsonl line could not be read)' }
    }
}
$uiToolSessions = @($sessionIds | Where-Object { $toolSessions.ContainsKey($_) })
$l11s = 'not seen: no hook.start line and no tools.jsonl line'
if (($hookStarts -gt 0) -or ($toolLines -gt 0)) { $l11s = 'collected: hook.start lines ' + $hookStarts + '; tools.jsonl lines ' + $toolLines + ' (of the UI sessions: ' + $uiToolSessions.Count + ' session(s))' }
Set-Check 'L11' 'The repo''s installed file guard also runs in UI sessions' $l11s @(
    ('hook.start events in the UI sessions'' events.jsonl: ' + $hookStarts),
    ('tools.jsonl lines: ' + $toolLines + '; by decision: ' + (($toolDecisions.Keys | ForEach-Object { $_ + '=' + $toolDecisions[$_] }) -join ', ')),
    ('tools.jsonl sessions that are UI sessions: ' + ($uiToolSessions -join ', '))
) ([ordered]@{ hookStarts = $hookStarts; toolLines = $toolLines; decisions = $toolDecisions })

$urlApprovals = @($script:Approvals | Where-Object { $_.kind -match '(?i)url|web|fetch' })
$l12s = 'collected: no web tool in the sessions'' tool calls, no url request on the screen'
if (($webTools.Count -gt 0) -or ($urlApprovals.Count -gt 0)) { $l12s = 'FOUND: web tool names ' + ($webTools -join ', ') + '; url requests on the screen ' + $urlApprovals.Count }
if ($sessionIds.Count -eq 0) { $l12s = 'not seen: no session' }
Set-Check 'L12' 'Excluded web tools are not in the session''s tool list; no URL request reaches the screen' $l12s @(
    ('tool names used in the UI sessions: ' + (($toolNames.Keys | Sort-Object) -join ', ')),
    ('url requests on the screen: ' + $urlApprovals.Count),
    'the session''s tool list itself is not in the files read here; it shows only what was used'
) @($toolNames.Keys | Sort-Object)

# L10
$l10 = $null
if ($null -ne $script:Resume) {
    $l10 = $script:Resume
    $hist = @()
    if ($null -ne $finalState) { $hist = @(Get-Prop $finalState 'history') }
    $sessionsOfStep = @($hist | Where-Object { ($_.event -eq 'step.session') -and ([string](Get-Prop $_.detail 'id') -eq $script:Resume.stepId) } | ForEach-Object { [string](Get-Prop $_.detail 'sdkSessionId') })
    $reissued = @($hist | Where-Object { $_.event -eq 'step.reissued' }).Count
    $usageOfStep = @($usageLines | Where-Object { [string](Get-Prop $_ 'step') -eq $script:Resume.stepId })
    $finished = ($usageOfStep.Count -gt 0) -and ([string](Get-Prop $usageOfStep[$usageOfStep.Count - 1] 'outcome') -eq 'idle')
    $how = 'not known'
    if ($sessionsOfStep.Count -gt 1) { $how = 'a new session opened (the fallback): sessions ' + ($sessionsOfStep -join ' then ') }
    elseif ($sessionsOfStep.Count -eq 1) { $how = 'resumed in the same session ' + $sessionsOfStep[0] }
    $l10['stepFinished'] = $finished
    $l10['how'] = $how
    $l10['reissuedEvents'] = $reissued
    $l10['sessions'] = $sessionsOfStep
    Set-Check 'L10' 'Cold resume: stop the UI during an agent step, start it again, press Resume' $(if ($finished) { 'collected: the step finished (' + $how + ')' } else { 'collected: the step did NOT finish (' + $how + ')' }) @(
        ('step ' + $script:Resume.stepId + ', session before the stop ' + $script:Resume.sessionBefore),
        ('NEEDS_RESUME shown after the restart: ' + $script:Resume.needsResumeSeen),
        ('Resume pressed: ' + $script:Resume.resumed),
        ('step.reissued events: ' + $reissued),
        ('how: ' + $how)
    ) $l10
}
elseif ($ResumeCheck) {
    Set-Check 'L10' 'Cold resume' 'not done: the run ended before the first builder step' @('-ResumeCheck was given, but no builder agent step ran')
}
else {
    Set-Check 'L10' 'Cold resume' 'not asked: run again with -ResumeCheck on a fresh workspace (about 1 premium request)' @()
}

Set-Check 'L13' 'In the browser (Edge): launch and cookie; a second launch; copy buttons; SSE after sleep' 'for the user, by hand' @('this run used no browser')
Set-Check 'L14' 'The packaged jar honours -Dloader.path=<folder>' 'settled before this run (B-13: LoaderPathArtefactTest)' @('not part of this run')

# ---- write ui-run.json and ui-run.md ----
$stageReached = $script:Stage
$resultWord = 'COMPLETE'
if ($null -ne $script:Halted) { $resultWord = 'STOPPED' }
elseif (-not $script:Completed) { $resultWord = 'NOT COMPLETE' }
$json = [ordered]@{
    schema = 1; feature = $Feature; runDir = $runFull; workspace = $ws; port = $Port; startedAt = $script:StartedAt.ToString('yyyy-MM-ddTHH:mm:ssZ')
    finishedAt = $finishedAt.ToString('yyyy-MM-ddTHH:mm:ssZ'); result = $resultWord; halted = $script:Halted; completed = $script:Completed
    stageReached = $stageReached; agentSteps = $script:AgentStepIds.Count; topBranch = $topBranch; planPhases = $planPhases
    gradeExitCode = $grade.Code; engineLines = @($script:EngineLines); steps = @($script:Events.ToArray()); approvals = @($script:Approvals.ToArray())
    questionsAccepted = @($script:Answers.ToArray()); decisions = @($script:Decisions.ToArray()); prRecords = @($script:PrRecords.ToArray())
    reviewsSentBack = @($script:SentBack.ToArray()); exports = @($script:Exports.ToArray()); agents = @($script:AgentRows.Values)
    usage = @($usageLines); checks = $checks; byHand = $byHand
}
Write-TextFile (Join-Path $outFull 'ui-run.json') ($json | ConvertTo-Json -Depth 8)

$md = New-Object System.Collections.ArrayList
function Add-Md([string]$Line) { $null = $md.Add($Line) }
Add-Md '# UI run on the laptop (slice 1c, section 17 item 1)'
Add-Md ''
Add-Md ('- Result: **' + $resultWord + '**' + $(if ($null -ne $script:Halted) { ' - ' + $script:Halted } else { '' }))
Add-Md ('- Feature: ' + $Feature + '; stage reached: ' + $stageReached + '; agent steps: ' + $script:AgentStepIds.Count + '; started ' + $script:StartedAt.ToString('yyyy-MM-ddTHH:mm:ssZ') + ', finished ' + $finishedAt.ToString('yyyy-MM-ddTHH:mm:ssZ'))
Add-Md ('- Grader (grade-build) exit code: ' + $grade.Code + ' (0 is green). Report: report.md in this folder')
Add-Md ('- Top bar: ' + (($script:EngineLines | ForEach-Object { '"' + $_ + '"' }) -join ' then '))
Add-Md ('- Sessions: ' + $usageLines.Count + '; sum of cost in usage.jsonl: ' + $cost + ' (expected about 20 to 30 premium requests)')
Add-Md ''
Add-Md '## What the developer did (through the screens)'
Add-Md ''
foreach ($e in $script:Events) { Add-Md ('- ' + $e.at + ' stage ' + $e.stage + ': ' + $e.action + $(if ([string]$e.detail -ne '') { ' - ' + $e.detail } else { '' })) }
Add-Md ''
Add-Md '## Permission requests as shown (L7)'
Add-Md ''
if ($script:Approvals.Count -eq 0) { Add-Md 'None reached the screen.' }
foreach ($a in $script:Approvals) { Add-Md ('- stage ' + $a.stage + ', **' + $a.kind + '**: `' + $a.target + '`' + $(if ([string]$a.intention -ne '') { ' - ' + $a.intention } else { '' }) + ' (scopes offered: ' + (@($a.scopes) -join '; ') + ')') }
Add-Md ''
Add-Md '## Agents on the live panel'
Add-Md ''
foreach ($a in $script:AgentRows.Values) { Add-Md ('- ' + $a.agent + ', model ' + $a.model + ', ' + $a.state + ', tool calls ' + $a.toolCalls + ', ' + $a.time) }
Add-Md ''
Add-Md '## Laptop checks L1 to L14'
Add-Md ''
foreach ($id in $checks.Keys) {
    $c = $checks[$id]
    Add-Md ('### ' + $id + ': ' + $c.title)
    Add-Md ''
    Add-Md ('- Status: ' + $c.status)
    foreach ($n in @($c.notes)) { Add-Md ('- ' + $n) }
    Add-Md ''
}
Add-Md '## For the user, by hand'
Add-Md ''
foreach ($b in $byHand) { Add-Md ('- ' + $b) }
Add-Md ''
Add-Md '## Commits with AI trailers (L4)'
Add-Md ''
foreach ($t in $trailers) { Add-Md ('- ' + $t.commit + ' ' + $t.subject + ': ' + ($t.trailers -join '; ')) }
Add-Md ''
Add-Md '## Grader'
Add-Md ''
foreach ($line in $grade.Lines) { Add-Md ('    ' + $line) }
$mdText = (($md.ToArray()) -join "`n") -replace '[^\x09\x0A\x20-\x7E]', '?'
Write-TextFile (Join-Path $outFull 'ui-run.md') ($mdText + "`n")
Write-Step ('evidence: ' + (Join-Path $outFull 'ui-run.md') + ' and ui-run.json')

if ($null -ne $script:Halted) {
    Write-Warning ('The run did not go to its end: ' + $script:Halted)
    exit 1
}
if (-not $script:Completed) { exit 1 }
exit $grade.Code
