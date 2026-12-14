<#
.SYNOPSIS
Builds a fresh eval workspace for the batch-grilling eval: a new git repo that holds only the sample design (.docx) and
the sample contract, taken through stages 0 to 3 with the aisdlc jar, and left at stage 4 (ready to grill).

.DESCRIPTION
Runs through the jar: start <feature> --mode understand, ingest, contract pin, step (stage 3 runs the contract check)
and state advance. It never copies the answer key or anything else from the project into the workspace.
The workspace is created as a new folder under -Root, and -Root must be outside the project folder.
The last step commits what the run created, so the working tree is clean when the grilling starts.
Prints the workspace path as its only output.

The technical track (slice 2, WP59), off by default:
  -TechnicalSeeds  adds the sample's technical seeds before "aisdlc input done": each note of <SeedsDir>\notes.md through
                   "aisdlc note add --from" (DN-001, DN-002... in order), and each other file of <SeedsDir> through
                   "aisdlc input add --kind technical" (copied to source\ first, so its origin is inside the workspace).
  -WithKnowledge   copies the platform's sample microskills into the eval's team kit, <workspace>-kit\knowledge\ (a folder
                   beside the workspace, never inside it), and points AISDLC_TEAM_DIR at that kit while the jar runs here.
                   Give Invoke-GrillEval.ps1 -WithKnowledge as well. Without it (the baseline) there are no microskills, so
                   no microskill Questions reach the griller.
  With -TechnicalSeeds and without -WithKnowledge, AISDLC_TEAM_DIR is cleared while the jar runs, so no team kit's
  knowledge can reach the baseline. With neither switch the script does exactly what it did before.

Windows PowerShell 5.1 syntax. Run with PowerShell 7 here: pwsh -File New-EvalWorkspace.ps1 ... (no -ExecutionPolicy Bypass).

.PARAMETER Root
A folder outside the project (created if missing). The workspace is a new subfolder named eval-<timestamp>.
.PARAMETER Jar
Path of aisdlc.jar.
.PARAMETER PlatformHome
Path of the platform folder (holds platform.yaml, plugin, templates, instructions, guards).
.PARAMETER SampleDir
The sample design folder (default: docs\sample-design in the project). It must hold one .docx and, in contract\, one .yaml.
.PARAMETER Feature
The feature name (default: sample-order-status).
.PARAMETER Java
The java command (default: java).
.PARAMETER TechnicalSeeds
Add the technical seeds of the sample (notes and an extra technical document) before "aisdlc input done".
.PARAMETER SeedsDir
The seeds folder (default: technical\<name of the sample folder> next to this script: technical\sample-design or
technical\sample-design-2). Used with -TechnicalSeeds.
.PARAMETER WithKnowledge
Copy the sample microskills into the eval's team kit (<workspace>-kit\knowledge\). Stops with a message when they are missing.
.PARAMETER KnowledgeDir
The sample microskills (default: <PlatformHome>\samples\team-kit\knowledge). Used with -WithKnowledge.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Root,
    [Parameter(Mandatory = $true)][string]$Jar,
    [Parameter(Mandatory = $true)][string]$PlatformHome,
    [string]$SampleDir = '',
    [string]$Feature = 'sample-order-status',
    [string]$Java = 'java',
    [switch]$TechnicalSeeds,
    [string]$SeedsDir = '',
    [switch]$WithKnowledge,
    [string]$KnowledgeDir = ''
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'TechnicalSeeds.ps1')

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
    Write-Host ('[eval-workspace] ' + $Text)
}

# Runs the aisdlc jar in the current folder; returns its output lines; stops on a non-zero exit code.
function Invoke-Aisdlc([string[]]$CliArgs, [switch]$AllowFailure) {
    Write-Step ('aisdlc ' + ($CliArgs -join ' '))
    $out = & $script:JavaCmd -jar $script:JarPath @CliArgs
    $code = $LASTEXITCODE
    foreach ($line in @($out)) {
        Write-Host ('    ' + $line)
    }
    if (($code -ne 0) -and (-not $AllowFailure)) {
        throw ('aisdlc ' + ($CliArgs -join ' ') + ' ended with exit code ' + $code)
    }
    return @($out)
}

function Invoke-Git([string[]]$GitArgs) {
    $out = & git -C $script:Workspace @GitArgs
    if ($LASTEXITCODE -ne 0) {
        throw ('git ' + ($GitArgs -join ' ') + ' ended with exit code ' + $LASTEXITCODE)
    }
    return @($out)
}

# The stage the feature is at, read from "state show" (or "status --json").
function Get-Stage {
    foreach ($cmd in @(@('state', 'show'), @('status', '--json'))) {
        $out = & $script:JavaCmd -jar $script:JarPath @cmd
        if ($LASTEXITCODE -eq 0) {
            $text = ($out -join "`n")
            $m = [regex]::Match($text, '"stage"\s*:\s*(\d+)')
            if (-not $m.Success) {
                $m = [regex]::Match($text, '(?im)^\s*stage\W+(\d+)')
            }
            if ($m.Success) {
                return [int]$m.Groups[1].Value
            }
        }
    }
    throw 'Cannot read the stage from "aisdlc state show" or "aisdlc status --json".'
}

# Moves the feature forward with "state advance" until it is at the target stage.
function Move-ToStage([int]$Target) {
    $tries = 0
    while ((Get-Stage) -lt $Target) {
        $tries++
        if ($tries -gt 8) {
            throw ('The feature did not reach stage ' + $Target + ' after 8 tries.')
        }
        if ((Get-Stage) -eq 3) {
            # Stage 3: the step runs the contract check when the findings are missing or older than the pin.
            Invoke-Aisdlc @('step', '--feature', $Feature) | Out-Null
        }
        Invoke-Aisdlc @('state', 'advance') | Out-Null
    }
}

$script:JavaCmd = $Java
$script:JarPath = (Resolve-Path -LiteralPath $Jar).Path
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..\..')).Path.TrimEnd('\')
if ($SampleDir -eq '') {
    $SampleDir = Join-Path (Join-Path $projectRoot 'docs') 'sample-design'
}
$platform = (Resolve-Path -LiteralPath $PlatformHome).Path
if (-not (Test-Path -LiteralPath (Join-Path $platform 'platform.yaml'))) {
    throw ('PlatformHome has no platform.yaml: ' + $platform)
}
# The sample's file names are not assumed: the design is the one .docx in the sample folder, the contract the one .yaml
# in its contract subfolder (docs\sample-design and docs\sample-design-2 both work).
$docxFiles = @(Get-ChildItem -LiteralPath $SampleDir -Filter '*.docx' -File -ErrorAction SilentlyContinue)
$yamlFiles = @(Get-ChildItem -LiteralPath (Join-Path $SampleDir 'contract') -Filter '*.yaml' -File -ErrorAction SilentlyContinue)
if ($docxFiles.Count -ne 1) {
    throw ('Expected exactly one .docx in ' + $SampleDir + ', found ' + $docxFiles.Count)
}
if ($yamlFiles.Count -ne 1) {
    throw ('Expected exactly one .yaml in ' + (Join-Path $SampleDir 'contract') + ', found ' + $yamlFiles.Count)
}
$docx = $docxFiles[0].FullName
$contract = $yamlFiles[0].FullName
$docxName = $docxFiles[0].Name
$contractFileName = $yamlFiles[0].Name
$contractName = [IO.Path]::GetFileNameWithoutExtension($contractFileName)
foreach ($f in @($docx, $contract)) {
    if (-not (Test-Path -LiteralPath $f)) {
        throw ('Sample file not found: ' + $f)
    }
}

# The technical track's inputs are checked before anything is made.
$seedNotes = @()
$seedDocs = @()
if ($TechnicalSeeds) {
    if ($SeedsDir -eq '') {
        $SeedsDir = Join-Path (Join-Path $PSScriptRoot 'technical') (Split-Path -Leaf ((Resolve-Path -LiteralPath $SampleDir).Path.TrimEnd('\')))
    }
    if (-not (Test-Path -LiteralPath $SeedsDir)) {
        throw ('-TechnicalSeeds: no seeds folder for this sample: ' + $SeedsDir + '. Give -SeedsDir.')
    }
    $seedNotes = @(Get-SeedNotes (Join-Path $SeedsDir 'notes.md'))
    $seedDocs = @(Get-SeedDocuments $SeedsDir)
    foreach ($d in $seedDocs) {
        if ($d.Name -match 'seeded|answer-key') {
            throw ('A seed document must not look like a key: ' + $d.FullName)
        }
    }
}
$skillDirs = @()
if ($WithKnowledge) {
    if ($KnowledgeDir -eq '') {
        $KnowledgeDir = Join-Path (Join-Path (Join-Path $platform 'samples') 'team-kit') 'knowledge'
    }
    $skillDirs = @(Assert-KnowledgeSamples $KnowledgeDir)
}

$rootFull = Get-FullPath $Root
if (Test-Inside $rootFull $projectRoot) {
    throw ('-Root must be outside the project folder (' + $projectRoot + '): ' + $rootFull)
}
New-Item -ItemType Directory -Force -Path $rootFull | Out-Null
$script:Workspace = Join-Path $rootFull ('eval-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
if (Test-Path -LiteralPath $script:Workspace) {
    throw ('The workspace already exists: ' + $script:Workspace)
}

Write-Step ('workspace ' + $script:Workspace)
$source = Join-Path $script:Workspace 'source'
New-Item -ItemType Directory -Force -Path $source | Out-Null
Copy-Item -LiteralPath $docx -Destination (Join-Path $source $docxName)
Copy-Item -LiteralPath $contract -Destination (Join-Path $source $contractFileName)
foreach ($d in $seedDocs) {
    Copy-Item -LiteralPath $d.FullName -Destination (Join-Path $source $d.Name)
}

# The eval's team kit: a git repo beside the workspace, holding only knowledge\ (the sample microskills).
$kitDir = ''
if ($WithKnowledge) {
    $kitDir = Get-EvalKitDir $script:Workspace
    if (Test-Path -LiteralPath $kitDir) {
        throw ('The team kit folder already exists: ' + $kitDir)
    }
    $kitKnowledge = Join-Path $kitDir 'knowledge'
    New-Item -ItemType Directory -Force -Path $kitKnowledge | Out-Null
    foreach ($skill in $skillDirs) {
        Copy-Item -LiteralPath $skill.FullName -Destination (Join-Path $kitKnowledge $skill.Name) -Recurse
    }
    foreach ($kitCmd in @(@('init', '-q'), @('symbolic-ref', 'HEAD', 'refs/heads/main'), @('config', 'user.name', 'aisdlc-eval'),
            @('config', 'user.email', 'aisdlc-eval@invalid'), @('config', 'core.autocrlf', 'false'), @('add', '-A'),
            @('commit', '-q', '-m', 'Eval team kit: the sample microskills'))) {
        $null = & git -C $kitDir @kitCmd
        if ($LASTEXITCODE -ne 0) {
            throw ('git ' + ($kitCmd -join ' ') + ' in the team kit ended with exit code ' + $LASTEXITCODE)
        }
    }
    Write-Step ('team kit ' + $kitDir + ': ' + $skillDirs.Count + ' sample microskill(s) in knowledge\')
}
if ($TechnicalSeeds -or $WithKnowledge) {
    $catalogue = Get-UserHomeCatalogue
    if ($catalogue -ne '') {
        Write-Warning ('The user home has a knowledge catalogue (' + $catalogue + '). If the jar reads it, its microskills reach this eval, the baseline too. Set AISDLC_USER_HOME to an empty folder for the eval to be sure.')
    }
}

Invoke-Git @('init', '-q') | Out-Null
Invoke-Git @('symbolic-ref', 'HEAD', 'refs/heads/main') | Out-Null
Invoke-Git @('config', 'user.name', 'aisdlc-eval') | Out-Null
Invoke-Git @('config', 'user.email', 'aisdlc-eval@invalid') | Out-Null
Invoke-Git @('config', 'core.autocrlf', 'false') | Out-Null
Invoke-Git @('add', '-A') | Out-Null
Invoke-Git @('commit', '-q', '-m', 'Sample design and contract') | Out-Null

$previousHome = $env:AISDLC_HOME
$previousTeam = $env:AISDLC_TEAM_DIR
$env:AISDLC_HOME = $platform
if ($WithKnowledge) {
    $env:AISDLC_TEAM_DIR = $kitDir
}
elseif ($TechnicalSeeds) {
    $env:AISDLC_TEAM_DIR = $null   # the baseline: no team kit, so no microskill
}
Push-Location -LiteralPath $script:Workspace
try {
    Invoke-Aisdlc @('start', $Feature, '--mode', 'understand') | Out-Null
    Move-ToStage 1
    Invoke-Aisdlc @('ingest', ('source\' + $docxName), '--feature', $Feature) | Out-Null
    if ($TechnicalSeeds) {
        foreach ($d in $seedDocs) {
            Invoke-Aisdlc @('input', 'add', ('source\' + $d.Name), '--kind', 'technical', '--feature', $Feature) | Out-Null
        }
        $noteFile = 'docs\aisdlc\' + $Feature + '\note.txt'
        foreach ($n in $seedNotes) {
            [System.IO.File]::WriteAllText((Join-Path $script:Workspace $noteFile), $n.Text + "`n", (New-Object System.Text.UTF8Encoding($false)))
            $added = Invoke-Aisdlc @('note', 'add', '--from', $noteFile, '--feature', $Feature)
            if (($added -join "`n") -notmatch ('Added ' + $n.Id + ':')) {
                throw ('The jar did not add the note as ' + $n.Id + ': ' + ($added -join ' | '))
            }
        }
        Write-Step ('technical seeds: ' + $seedNotes.Count + ' note(s), ' + $seedDocs.Count + ' document(s) from ' + $SeedsDir)
    }
    Invoke-Aisdlc @('input', 'done', '--feature', $Feature) | Out-Null   # stage 1 ends on the developer's word (slice 2, T-28)
    Move-ToStage 2
    Invoke-Aisdlc @('contract', 'pin', ('source\' + $contractFileName), '--name', $contractName) | Out-Null
    Move-ToStage 3
    Move-ToStage 4
}
finally {
    Pop-Location
    $env:AISDLC_HOME = $previousHome
    $env:AISDLC_TEAM_DIR = $previousTeam
}

$featureDir = Join-Path (Join-Path (Join-Path $script:Workspace 'docs') 'aisdlc') $Feature
$expectedFiles = @(
    (Join-Path $featureDir 'design\manifest.json'),
    (Join-Path $featureDir 'findings.json'),
    (Join-Path $script:Workspace 'docs\aisdlc\contract\pin.json'))
if ($TechnicalSeeds) {
    $expectedFiles += (Join-Path $featureDir 'notes.md')
}
foreach ($f in $expectedFiles) {
    if (-not (Test-Path -LiteralPath $f)) {
        throw ('Expected file is missing after setup: ' + $f)
    }
}

# Nothing of the answer key may be in the workspace.
$leaks = @(Get-ChildItem -LiteralPath $script:Workspace -Recurse -File -Force |
    Where-Object { ($_.FullName -notlike '*\.git\*') -and ($_.Name -match 'seeded|answer-key') })
if ($leaks.Count -gt 0) {
    throw ('Answer key files found in the workspace: ' + (($leaks | ForEach-Object { $_.FullName }) -join ', '))
}

# Commit what the run created, so the tree is clean when the grilling starts.
$status = @(Invoke-Git @('status', '--porcelain'))
if ($status.Count -gt 0) {
    Invoke-Git @('add', '-A') | Out-Null
    Invoke-Git @('commit', '-q', '-m', 'Eval workspace: ingest, contract pin, contract check') | Out-Null
}
Write-Step ('branch ' + ((Invoke-Git @('rev-parse', '--abbrev-ref', 'HEAD')) -join ''))
Write-Step 'ready at stage 4'

Write-Output $script:Workspace
