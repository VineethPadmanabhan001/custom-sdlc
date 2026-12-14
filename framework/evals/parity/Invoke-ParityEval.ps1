<#
.SYNOPSIS
Parity eval (slice 1c, section 12.3): batch grilling through the Copilot CLI and through the SDK engine, the same number of runs
each, graded by the same grader and compared. -DryRun prints every command and starts nothing.

.DESCRIPTION
THIS SCRIPT STARTS MODEL RUNS AND USES PREMIUM REQUESTS: one for each run, so 2 x -Runs. The release gate is sample 1 with 3 runs
per route and sample 2 with 1 run per route: 8 premium requests. Use -DryRun first.

1. Renders the platform plugin once (aisdlc plugin render), so both routes load the same files.
2. Makes -Runs fresh workspaces for each route with New-EvalWorkspace.ps1 (a new workspace for every run: a run never sees another's questions).
3. Runs batch grilling with Invoke-GrillEval.ps1, through -Route cli and -Route sdk, alternating (cli, sdk; then sdk, cli; ...) so a
   change in the model service hits both routes alike. A run that fails is graded as failed; nothing is run again.
4. Compares with: aisdlc-evals parity --cli <Root>\cli --sdk <Root>\sdk --runs <Runs>. It writes parity.md and parity.json. A route with fewer graded runs than -Runs fails the gate, and so does a run folder with no report.json.

Parity passes when each route meets D-063's pass mark (mean recall at least 80%, at most 1 question per run matching neither an issue
nor a deviation), the routes' mean recall differs by at most 10 points, and every run has the expected shape (valid questions.json, one
batch round, the same agent and brief, the tier model, no guard refusal of an allowed command, no permission request outside the allow
list). The exit code is 0 for a pass and 1 for a fail.

Everything is written under -Root, which must be outside this project: Copilot never runs with its working folder inside the project.

Windows PowerShell 5.1 syntax. Run with PowerShell 7 here: pwsh -File Invoke-ParityEval.ps1 ... (no -ExecutionPolicy Bypass).

.PARAMETER Sample
1 (the Order Status API, docs\sample-design) or 2 (the held-out Return Request API, docs\sample-design-2).
.PARAMETER Runs
Runs for each route. Default: 3 for sample 1, 1 for sample 2 (the release gate).
.PARAMETER Root
A folder outside this project. The eval's folder parity-<timestamp> is made in it.
.PARAMETER CliPath
Path of copilot.exe.
.PARAMETER MaxCredits
Caps every run: --max-ai-credits for the CLI route, --max-cost for the SDK route. 0 means none.
.PARAMETER Jar
aisdlc.jar (default: framework\aisdlc-cli\target\aisdlc.jar).
.PARAMETER GraderJar
aisdlc-evals.jar (default: framework\aisdlc-evals\target\aisdlc-evals.jar).
.PARAMETER PlatformHome
The platform folder (default: framework\platform).
.PARAMETER Model
The tier model both routes must report (default claude-sonnet-5.5, D-058).
.PARAMETER TimeoutMinutes
Each run's timeout (default 45).
.PARAMETER Java
The java command (default: java).
.PARAMETER DryRun
Print every command and stop. Starts no model and changes nothing.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][ValidateSet(1, 2)][int]$Sample,
    [Parameter(Mandatory = $true)][string]$Root,
    [Parameter(Mandatory = $true)][string]$CliPath,
    [int]$Runs = 0,
    [int]$MaxCredits = 0,
    [string]$Jar = '',
    [string]$GraderJar = '',
    [string]$PlatformHome = '',
    [string]$Model = 'claude-sonnet-5.5',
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
    Write-Host ('[parity-eval] ' + $Text)
}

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

# A command line for the log: each argument quoted when it has a space.
function Format-Command([string]$Program, [string[]]$ProgramArgs) {
    $parts = @($Program)
    foreach ($a in $ProgramArgs) {
        if ($a -match '[\s"]') { $parts += ('"' + $a.Replace('"', '\"') + '"') } else { $parts += $a }
    }
    return ($parts -join ' ')
}

$here = $PSScriptRoot
$framework = (Resolve-Path -LiteralPath (Join-Path $here '..\..')).Path.TrimEnd('\')
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $here '..\..\..')).Path.TrimEnd('\')
$grillDir = Join-Path $framework 'evals\grill'
if ($Jar -eq '') { $Jar = Join-Path $framework 'aisdlc-cli\target\aisdlc.jar' }
if ($GraderJar -eq '') { $GraderJar = Join-Path $framework 'aisdlc-evals\target\aisdlc-evals.jar' }
if ($PlatformHome -eq '') { $PlatformHome = Join-Path $framework 'platform' }

# The two samples, and the key of each (the key stays outside every workspace).
if ($Sample -eq 1) {
    $sampleDir = Join-Path $projectRoot 'docs\sample-design'
    $feature = 'sample-order-status'
    $key = Join-Path $grillDir 'answer-key.yaml'
    if ($Runs -le 0) { $Runs = 3 }
}
else {
    $sampleDir = Join-Path $projectRoot 'docs\sample-design-2'
    $feature = 'sample-return-request'
    $key = Join-Path $grillDir 'answer-key-2.yaml'
    if ($Runs -le 0) { $Runs = 1 }
}
if ($Runs -gt 10) { throw '-Runs is the number of runs for each route: 10 at most.' }
if ($MaxCredits -lt 0) { throw '-MaxCredits cannot be negative.' }

foreach ($p in @($CliPath, $Jar, $GraderJar, $PlatformHome, $sampleDir, $key,
        (Join-Path $grillDir 'New-EvalWorkspace.ps1'), (Join-Path $grillDir 'Invoke-GrillEval.ps1'))) {
    Assert-Exists $p
}
$cli = Resolve-Existing $CliPath
$jarFull = Resolve-Existing $Jar
$graderFull = Resolve-Existing $GraderJar
$platform = Resolve-Existing $PlatformHome
$rootFull = Get-FullPath $Root
if (Test-Inside $rootFull $projectRoot) {
    throw ('-Root must be outside the project folder (' + $projectRoot + '): ' + $rootFull)
}

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$parityDir = Join-Path $rootFull ('parity-' + $stamp)
$pluginDir = Join-Path $parityDir 'plugin'
$pwsh = (Get-Process -Id $PID).Path
$newWorkspace = Join-Path $grillDir 'New-EvalWorkspace.ps1'
$invokeGrill = Join-Path $grillDir 'Invoke-GrillEval.ps1'

$renderArgs = @('-jar', $jarFull, 'plugin', 'render', '--to', $pluginDir)
$parityArgs = @('-jar', $graderFull, 'parity', '--cli', (Join-Path $parityDir 'cli'), '--sdk', (Join-Path $parityDir 'sdk'),
    '--out', $parityDir, '--model', $Model, '--runs', [string]$Runs)

# One run: its route, its number, and the arguments of the two scripts.
function Get-WorkspaceArgs([string]$RouteName, [int]$N) {
    return @('-NoProfile', '-File', $newWorkspace, '-Root', (Join-Path $parityDir ('workspaces\' + $RouteName + '-' + $N)),
        '-Jar', $jarFull, '-PlatformHome', $platform, '-SampleDir', $sampleDir, '-Feature', $feature, '-Java', $Java)
}

function Get-GrillArgs([string]$RouteName, [int]$N, [string]$WorkspacePath, [bool]$ForDryRun) {
    $a = @('-NoProfile', '-File', $invokeGrill, '-Workspace', $WorkspacePath, '-CliPath', $cli, '-Key', $key,
        '-Out', (Join-Path $parityDir ($RouteName + '\run-' + $N)), '-Route', $RouteName, '-Jar', $jarFull,
        '-GraderJar', $graderFull, '-PlatformHome', $platform, '-PluginDir', $pluginDir, '-Feature', $feature,
        '-TimeoutMinutes', [string]$TimeoutMinutes, '-Java', $Java)
    if ($MaxCredits -gt 0) { $a += @('-MaxCredits', [string]$MaxCredits) }
    if ($ForDryRun) { $a += '-DryRun' }
    return $a
}

# Alternating order: cli first on odd runs, sdk first on even runs.
function Get-Order([int]$N) {
    if (($N % 2) -eq 1) { return @('cli', 'sdk') }
    return @('sdk', 'cli')
}

if ($DryRun) {
    Write-Step ('dry run: nothing is started or changed. Sample ' + $Sample + ', ' + $Runs + ' run(s) for each route, ' + ($Runs * 2) +
        ' premium request(s) in all')
    Write-Step ('eval folder: ' + $parityDir)
    Write-Step ('env for the render: AISDLC_HOME=' + $platform)
    Write-Step (Format-Command $Java $renderArgs)
    for ($n = 1; $n -le $Runs; $n++) {
        foreach ($routeName in (Get-Order $n)) {
            Write-Step ('run ' + $n + ', route ' + $routeName)
            Write-Step (Format-Command $pwsh (Get-WorkspaceArgs $routeName $n))
            $planned = Join-Path $parityDir ('workspaces\' + $routeName + '-' + $n + '\eval-<timestamp>')
            Write-Step (Format-Command $pwsh (Get-GrillArgs $routeName $n $planned $false))
        }
    }
    Write-Step ('then ' + (Format-Command $Java $parityArgs))
    # What each route runs, as its own script prints it (the first run of each route; nothing is started).
    foreach ($routeName in @('cli', 'sdk')) {
        Write-Step ('the ' + $routeName + ' route, as Invoke-GrillEval.ps1 -DryRun prints it:')
        $planned = Join-Path $parityDir ('workspaces\' + $routeName + '-1\eval-<timestamp>')
        $previousAction = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            $lines = & $pwsh @(Get-GrillArgs $routeName 1 $planned $true) 2>&1
        }
        finally {
            $ErrorActionPreference = $previousAction
        }
        foreach ($line in @($lines)) { Write-Host ('    ' + $line) }
    }
    return
}

New-Item -ItemType Directory -Force -Path $parityDir | Out-Null
$previousHome = $env:AISDLC_HOME
$env:AISDLC_HOME = $platform
try {
    Write-Step 'render the plugin once'
    $renderOut = & (Get-Command $Java).Source @renderArgs
    if ($LASTEXITCODE -ne 0) {
        throw ('aisdlc plugin render ended with exit code ' + $LASTEXITCODE)
    }
    foreach ($line in @($renderOut)) { Write-Host ('    ' + $line) }
}
finally {
    $env:AISDLC_HOME = $previousHome
}

$failed = New-Object System.Collections.ArrayList
for ($n = 1; $n -le $Runs; $n++) {
    foreach ($routeName in (Get-Order $n)) {
        Write-Step ('run ' + $n + ' of ' + $Runs + ', route ' + $routeName)
        $wsLines = @(& $pwsh @(Get-WorkspaceArgs $routeName $n))
        if ($LASTEXITCODE -ne 0) {
            throw ('New-EvalWorkspace.ps1 ended with exit code ' + $LASTEXITCODE)
        }
        $workspacePath = ''
        foreach ($l in $wsLines) {
            if (([string]$l).Trim() -ne '') { $workspacePath = ([string]$l).Trim() }
        }
        if (-not (Test-Path -LiteralPath $workspacePath)) {
            throw ('New-EvalWorkspace.ps1 did not print a workspace folder; its last line was: ' + $workspacePath)
        }
        # A run that fails is graded as failed and not run again; the script goes on with the next run.
        $runLines = @(& $pwsh @(Get-GrillArgs $routeName $n $workspacePath $false))
        $code = $LASTEXITCODE
        foreach ($l in $runLines) { Write-Host ('    ' + $l) }
        if ($code -ne 0) {
            Write-Warning ('Invoke-GrillEval.ps1 (' + $routeName + ' run ' + $n + ') ended with exit code ' + $code)
            $null = $failed.Add($routeName + '-' + $n)
        }
    }
}

Write-Step 'compare'
$parityOut = & (Get-Command $Java).Source @parityArgs
$parityExit = $LASTEXITCODE
foreach ($line in @($parityOut)) { Write-Host ('    ' + $line) }
if ($failed.Count -gt 0) {
    Write-Warning ('These runs did not end cleanly (they are graded as they are): ' + ($failed -join ', '))
}
Write-Step ('report: ' + (Join-Path $parityDir 'parity.md'))
exit $parityExit
