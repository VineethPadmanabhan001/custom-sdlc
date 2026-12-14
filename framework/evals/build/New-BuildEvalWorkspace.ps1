<#
.SYNOPSIS
Builds the workspace of the 1b build eval (build-e2e): a sandbox install, a service repo with a bare origin, and a feature
taken through stages 0 to 5 from fixtures, left at stage 6 (ready for the planner). No model is used.

.DESCRIPTION
Everything is made in one new folder, <Root>\build-<n>, which must be outside the project:

  userhome\      the sandbox aisdlc user home (AISDLC_USER_HOME): the stable jar, the .cmd files, the rendered plugins
  profile\       the sandbox USERPROFILE (the team kit is cloned to profile\.aisdlc\teams\<team>)
  copilot-home\  the sandbox COPILOT_HOME (the plugin install is checked here; no sign-in is needed for that)
  kit-work\, kit.git\   the sample team kit (fixtures: team-kit\), one commit, one release tag v1.0.0, as a bare repo
  origin.git\    the bare origin of the service repo
  ws\            the workspace: the service skeleton with its Maven wrapper, a git repo with origin = origin.git

Steps (spec section 19):
 1. Run "aisdlc setup --team <team> --kit-url <kit.git> --from <dist folder> --sandbox" with AISDLC_USER_HOME, USERPROFILE and
    COPILOT_HOME pointed into the sandbox (and AISDLC_HOME, AISDLC_TEAM_DIR cleared). The user variables go to
    userhome\user-env.json, not the registry. Then "copilot plugin list" with the sandbox COPILOT_HOME must show aisdlc.
    Nothing is installed into the real Copilot profile. This is the only place the script starts the Copilot CLI, and it
    makes no model call.
 2. Make the workspace: copy service-skeleton\, make the Maven wrapper ("mvn -N -q wrapper:wrapper"), git init, commit, push main.
 3. "aisdlc start <feature>", "ingest" (the sample .docx), "contract pin" (the sample contract), "step" for stage 3.
 4. Seed stages 4 and 5 from fixtures\: questions.json, clarifications.md and deviation-patches.yaml, with the finding IDs of the
    contract check filled in. C1 and C5 (design side) carry a patch; C2 and C3 (contract side) and C4 (assumption) do not.
    The script is the front end of stage 5 and accepts the two patch asks itself ("step --after <id> --token <t> --choice accept").
    Then "state advance" to stage 6.
 5. Commit everything, so the tree is clean when the planner starts.

With -NoFeature the script does steps 1 and 2 and the workspace part of step 3 (setup into the sandbox, the service repo, its
bare origin, the sample .docx and contract committed under source\), and stops before "aisdlc start": no feature is started and
nothing is seeded. It still commits (when something is left), checks that the tree is clean, and writes run.json with
"feature" set and "started": false. That workspace is for evals\ui\Invoke-UiRun.ps1, which starts the feature in the UI.
Without the switch nothing changes.

With -WithKnowledge (slice 2, WP59) the sample team kit also holds the platform's sample microskills: they are copied into
kit-work\knowledge\ before the kit's commit and its tag v1.0.0, so setup finds them in the team kit. run.json then says
"knowledge": true, and Invoke-BuildEval.ps1 needs -WithKnowledge too. Without the switch nothing changes.

Prints the run folder as its last output line. Pass it to Invoke-BuildEval.ps1 (or, with -NoFeature, to Invoke-UiRun.ps1).

Windows PowerShell 5.1 syntax. Run with PowerShell 7 here: pwsh -File New-BuildEvalWorkspace.ps1 ... (no -ExecutionPolicy Bypass).

.PARAMETER Root
A folder outside the project (created if missing), for example C:\aisdlc-eval. The run is a new subfolder build-<n>.
.PARAMETER CliPath
Path of copilot.exe. Used only for "plugin install" and "plugin list" in the sandbox.
.PARAMETER DistDir
The folder with the three artefacts (default: framework\aisdlc-dist\target\dist, made by "mvn -B install" in framework\).
.PARAMETER SampleDir
The sample design folder (default: docs\sample-design in the project): one .docx, and one .yaml in contract\.
.PARAMETER Feature
The feature name (default: order-status; the key and the fixtures use it). With -NoFeature it is only written to run.json: the
UI run starts a feature of this name.
.PARAMETER Team
The sample team's name (default: sample).
.PARAMETER Java
The java command that runs the jar (default: java; Java 17 or later).
.PARAMETER Mvn
The Maven command that makes the wrapper (default: mvn).
.PARAMETER MavenOffline
Adds -o to the wrapper command.
.PARAMETER WrapperArgs
More arguments for "wrapper:wrapper", for example -Dmaven=3.9.9 or -DdistributionUrl=<url> (the wrapper downloads Maven
on its first run unless it points at a local distribution).
.PARAMETER NoFeature
Stop before "aisdlc start": make the sandbox install, the service repo with its bare origin and the sample files under source\,
but start no feature and seed nothing. run.json gets "started": false. For Invoke-UiRun.ps1.
.PARAMETER WithKnowledge
Put the sample microskills into the sample team kit's knowledge\ folder. Stops with a message when they are missing.
.PARAMETER KnowledgeDir
The sample microskills (default: framework\platform\samples\team-kit\knowledge). Used with -WithKnowledge.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Root,
    [Parameter(Mandatory = $true)][string]$CliPath,
    [string]$DistDir = '',
    [string]$SampleDir = '',
    [string]$Feature = 'order-status',
    [string]$Team = 'sample',
    [string]$Java = 'java',
    [string]$Mvn = 'mvn',
    [switch]$MavenOffline,
    [string[]]$WrapperArgs = @(),
    [switch]$NoFeature,
    [switch]$WithKnowledge,
    [string]$KnowledgeDir = ''
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
$script:LogTag = 'build-workspace'
. (Join-Path $PSScriptRoot 'Common.ps1')

# Moves the feature forward with "state advance" until it is at the target stage.
function Step-AdvanceTo([int]$Target) {
    $tries = 0
    while ((Get-Stage $Feature) -lt $Target) {
        $tries++
        if ($tries -gt 8) {
            throw ('The feature did not reach stage ' + $Target + ' after 8 tries.')
        }
        Step-Advance $Feature
    }
}

$here = $PSScriptRoot
$framework = (Resolve-Path -LiteralPath (Join-Path $here '..\..')).Path.TrimEnd('\')
$projectRoot = (Resolve-Path -LiteralPath (Join-Path $framework '..')).Path.TrimEnd('\')
if ($DistDir -eq '') { $DistDir = Join-Path $framework 'aisdlc-dist\target\dist' }
if ($SampleDir -eq '') { $SampleDir = Join-Path (Join-Path $projectRoot 'docs') 'sample-design' }

# ---- inputs ----
foreach ($p in @($CliPath, $DistDir, $SampleDir, (Join-Path $here 'fixtures'), (Join-Path $here 'service-skeleton'), (Join-Path $here 'team-kit'))) {
    if (-not (Test-Path -LiteralPath $p)) { throw ('Not found: ' + $p) }
}
$skillDirs = @()
if ($WithKnowledge) {
    if ($KnowledgeDir -eq '') { $KnowledgeDir = Join-Path $framework 'platform\samples\team-kit\knowledge' }
    $skillDirs = @(Get-KnowledgeSamples $KnowledgeDir)
}
$cli = (Resolve-Path -LiteralPath $CliPath).Path
$dist = (Resolve-Path -LiteralPath $DistDir).Path
$distJar = @(Get-ChildItem -LiteralPath $dist -Filter 'aisdlc-*.jar' -File | Where-Object { $_.Name -notlike 'aisdlc-ui-*' })
$distZip = @(Get-ChildItem -LiteralPath $dist -Filter 'aisdlc-platform-*.zip' -File)
$distUi = @(Get-ChildItem -LiteralPath $dist -Filter 'aisdlc-ui-*.jar' -File)
if (($distJar.Count -ne 1) -or ($distZip.Count -ne 1) -or ($distUi.Count -ne 1)) {
    throw ('The dist folder must hold exactly one aisdlc-<v>.jar, aisdlc-platform-<v>.zip and aisdlc-ui-<v>.jar: ' + $dist)
}
$setupJar = $distJar[0].FullName

$docxFiles = @(Get-ChildItem -LiteralPath $SampleDir -Filter '*.docx' -File -ErrorAction SilentlyContinue)
$yamlFiles = @(Get-ChildItem -LiteralPath (Join-Path $SampleDir 'contract') -Filter '*.yaml' -File -ErrorAction SilentlyContinue)
if (($docxFiles.Count -ne 1) -or ($yamlFiles.Count -ne 1)) {
    throw ('The sample folder needs exactly one .docx and one contract\*.yaml: ' + $SampleDir)
}
$docxName = $docxFiles[0].Name
$contractFileName = $yamlFiles[0].Name
$contractName = [IO.Path]::GetFileNameWithoutExtension($contractFileName)

$rootFull = Get-FullPath $Root
if (Test-Inside $rootFull $projectRoot) {
    throw ('-Root must be outside the project folder (' + $projectRoot + '): ' + $rootFull)
}
New-Item -ItemType Directory -Force -Path $rootFull | Out-Null
$n = 1
foreach ($d in @(Get-ChildItem -LiteralPath $rootFull -Directory -Filter 'build-*')) {
    $m = [regex]::Match($d.Name, '^build-(\d+)$')
    if ($m.Success -and ([int]$m.Groups[1].Value -ge $n)) { $n = [int]$m.Groups[1].Value + 1 }
}
$run = Join-Path $rootFull ('build-' + $n)
$userHome = Join-Path $run 'userhome'
$profileDir = Join-Path $run 'profile'
$copilotHome = Join-Path $run 'copilot-home'
$kitWork = Join-Path $run 'kit-work'
$kitBare = Join-Path $run 'kit.git'
$originBare = Join-Path $run 'origin.git'
$script:Workspace = Join-Path $run 'ws'
foreach ($d in @($run, $userHome, $profileDir, $copilotHome)) {
    New-Item -ItemType Directory -Force -Path $d | Out-Null
}
Write-Step ('run folder ' + $run)

# ---- 1. the sample team kit: a local bare repo with one release tag ----
Copy-Item -LiteralPath (Join-Path $here 'team-kit') -Destination $kitWork -Recurse
if ($WithKnowledge) {
    $kitKnowledge = Join-Path $kitWork 'knowledge'
    New-Item -ItemType Directory -Force -Path $kitKnowledge | Out-Null
    foreach ($skill in $skillDirs) {
        Copy-Item -LiteralPath $skill.FullName -Destination (Join-Path $kitKnowledge $skill.Name) -Recurse
    }
    Write-Step ('team kit: ' + $skillDirs.Count + ' sample microskill(s) in knowledge\ (-WithKnowledge)')
}
foreach ($cmd in @(@('init', '-q'), @('symbolic-ref', 'HEAD', 'refs/heads/main'), @('config', 'user.name', 'aisdlc-eval'),
        @('config', 'user.email', 'aisdlc-eval@invalid'), @('config', 'core.autocrlf', 'false'), @('add', '-A'),
        @('commit', '-q', '-m', 'Sample team kit'), @('tag', 'v1.0.0'))) {
    Invoke-Git $kitWork $cmd | Out-Null
}
Invoke-Git $run @('clone', '-q', '--bare', $kitWork, $kitBare) | Out-Null
Write-Step 'team kit ready (tag v1.0.0)'

# ---- 2. setup into the sandbox ----
$sandboxEnv = @{
    'AISDLC_USER_HOME' = $userHome; 'USERPROFILE' = $profileDir; 'COPILOT_HOME' = $copilotHome
    'AISDLC_HOME' = $null; 'AISDLC_TEAM_DIR' = $null
}
$saved = Set-Env $sandboxEnv
try {
    Write-Step 'setup into the sandbox (no real profile is touched)'
    $setup = Invoke-Program $Java @('-jar', $setupJar, 'setup', '--team', $Team, '--kit-url', $kitBare, '--from', $dist,
        '--sandbox', '--copilot', $cli) $run
    foreach ($line in $setup.Lines) { Write-Host ('    ' + $line) }
    if ($setup.Code -ne 0) {
        # doctor runs at the end of setup and may warn about the sandbox (no Maven mirror in the sandbox profile, no JDK 25).
        # A failed install is another matter: install.json is written only after the plugins are installed.
        if (-not (Test-Path -LiteralPath (Join-Path $userHome 'install.json'))) {
            throw ('setup ended with exit code ' + $setup.Code + ' and wrote no install.json')
        }
        Write-Warning ('setup ended with exit code ' + $setup.Code + ' (doctor found something); install.json exists, so the run goes on. Read the lines above.')
    }
    $pluginList = Invoke-Program $cli @('--no-auto-update', 'plugin', 'list') $run
    if (($pluginList.Lines -join "`n") -notmatch '(?i)\baisdlc\b') {
        throw ('"copilot plugin list" with the sandbox COPILOT_HOME does not show aisdlc: ' + ($pluginList.Lines -join ' | '))
    }
    Write-Step '"copilot plugin list" in the sandbox shows aisdlc'
}
finally {
    Restore-Env $saved
}
$script:AisdlcCmd = Join-Path $userHome 'bin\aisdlc.cmd'
foreach ($f in @($script:AisdlcCmd, (Join-Path $userHome 'bin\aisdlc.jar'), (Join-Path $userHome 'plugins\aisdlc\plugin.json'),
        (Join-Path $userHome 'install.json'))) {
    if (-not (Test-Path -LiteralPath $f)) { throw ('Setup left no ' + $f) }
}

# ---- 3. the workspace ----
Copy-Item -LiteralPath (Join-Path $here 'service-skeleton') -Destination $script:Workspace -Recurse
$mvnArgs = @('-B', '-q')
if ($MavenOffline) { $mvnArgs += '-o' }
$mvnArgs += @('-N', 'wrapper:wrapper')
$mvnArgs += $WrapperArgs
Write-Step ('mvn ' + ($mvnArgs -join ' '))
$wrapper = Invoke-Program $Mvn $mvnArgs $script:Workspace
foreach ($line in $wrapper.Lines) { Write-Host ('    ' + $line) }
if (($wrapper.Code -ne 0) -or (-not (Test-Path -LiteralPath (Join-Path $script:Workspace 'mvnw.cmd')))) {
    throw 'The Maven wrapper was not made ("mvn -N -q wrapper:wrapper" failed). See the lines above; try -MavenOffline or -WrapperArgs.'
}
foreach ($cmd in @(@('init', '-q'), @('symbolic-ref', 'HEAD', 'refs/heads/main'), @('config', 'user.name', 'aisdlc-eval'),
        @('config', 'user.email', 'aisdlc-eval@invalid'), @('config', 'core.autocrlf', 'false'), @('add', '-A'),
        @('commit', '-q', '-m', 'Service skeleton'))) {
    Invoke-Git $script:Workspace $cmd | Out-Null
}
Invoke-Git $run @('init', '--bare', '-q', $originBare) | Out-Null
Invoke-Git $originBare @('symbolic-ref', 'HEAD', 'refs/heads/main') | Out-Null
Invoke-Git $script:Workspace @('remote', 'add', 'origin', $originBare) | Out-Null
Invoke-Git $script:Workspace @('push', '-q', 'origin', 'main') | Out-Null
$source = Join-Path $script:Workspace 'source'
New-Item -ItemType Directory -Force -Path $source | Out-Null
Copy-Item -LiteralPath (Join-Path $SampleDir $docxName) -Destination (Join-Path $source $docxName)
Copy-Item -LiteralPath (Join-Path (Join-Path $SampleDir 'contract') $contractFileName) -Destination (Join-Path $source $contractFileName)
Invoke-Git $script:Workspace @('add', '-A') | Out-Null
Invoke-Git $script:Workspace @('commit', '-q', '-m', 'Sample design and contract') | Out-Null
Invoke-Git $script:Workspace @('push', '-q', 'origin', 'main') | Out-Null

if (-not $NoFeature) {
    $jarEnv = @{ 'AISDLC_USER_HOME' = $userHome; 'AISDLC_HOME' = $null; 'AISDLC_TEAM_DIR' = $null }
    $saved = Set-Env $jarEnv
    try {
        # stages 0 to 3, through the jar, as in the grilling eval's workspace
        Invoke-Aisdlc @('start', $Feature) | Out-Null
        Step-AdvanceTo 1
        Invoke-Aisdlc @('ingest', ('source\' + $docxName), '--feature', $Feature) | Out-Null
        Invoke-Aisdlc @('input', 'done', '--feature', $Feature) | Out-Null   # stage 1 ends on the developer's word (slice 2, T-28)
        Step-AdvanceTo 2
        Invoke-Aisdlc @('contract', 'pin', ('source\' + $contractFileName), '--name', $contractName) | Out-Null
        Step-AdvanceTo 3
        Invoke-Aisdlc @('step', '--feature', $Feature) | Out-Null      # stage 3 runs the contract check
        Step-AdvanceTo 4

        # ---- 4. stages 4 and 5 from the fixtures ----
        $featureDir = Join-Path (Join-Path (Join-Path $script:Workspace 'docs') 'aisdlc') $Feature
        $findingsFile = Join-Path $featureDir 'findings.json'
        $findings = @((Get-Content -LiteralPath $findingsFile -Raw | ConvertFrom-Json).findings)
        # C1 to C5 are matched to findings by what the finding says, so a change of finding IDs does not matter.
        $caseRules = [ordered]@{ 'C1' = 'orderId|orderNumber'; 'C2' = 'RECEIVED|\bNEW\b'; 'C3' = 'carrier'; 'C4' = 'payment\.amount'; 'C5' = 'customerReference' }
        $caseIds = [ordered]@{}
        foreach ($case in $caseRules.Keys) {
            $ids = @($findings | Where-Object { $_.message -match $caseRules[$case] } | ForEach-Object { $_.id })
            if ($ids.Count -eq 0) { throw ('No finding matches ' + $case + ' (' + $caseRules[$case] + ') in ' + $findingsFile) }
            $caseIds[$case] = $ids
        }
        $now = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
        foreach ($name in @('questions.json', 'clarifications.md', 'deviation-patches.yaml')) {
            $text = [System.IO.File]::ReadAllText((Join-Path (Join-Path $here 'fixtures') $name))
            $text = $text.Replace('{{now}}', $now)
            foreach ($case in $caseIds.Keys) {
                $ids = $caseIds[$case]
                $text = $text.Replace('{{F:' + $case + '}}', ($ids -join ', '))
                $text = $text.Replace('{{FJ:' + $case + '}}', (($ids | ForEach-Object { '"' + $_ + '"' }) -join ', '))
            }
            if ($text -match '\{\{') { throw ('Fixture ' + $name + ' still has a placeholder after substitution.') }
            Write-TextFile (Join-Path $featureDir $name) $text
        }
        Write-Step ('fixtures written: ' + (($caseIds.Keys | ForEach-Object { $_ + '=' + ($caseIds[$_] -join '+') }) -join ', '))
        Invoke-Aisdlc @('check', 'clarifications', '--feature', $Feature) | Out-Null
        Step-AdvanceTo 5

        # Stage 5: the script is the front end. It holds the tokens and accepts the patch asks itself.
        $answer = ConvertFrom-AnswerLines (Invoke-Aisdlc @('step', '--front-end', 'cli', '--feature', $Feature))
        $guard = 0
        while ($true) {
            $guard++
            if ($guard -gt 20) { throw 'Stage 5 did not finish after 20 answers.' }
            $kind = [string](Get-Prop $answer 'kind')
            if ($kind -eq 'done') { break }
            if ($kind -eq 'ask') {
                $ask = Get-Prop $answer 'ask'
                $type = [string](Get-Prop $ask 'type')
                if ($type -ne 'patch') {
                    throw ('Stage 5 asked something other than a patch (type "' + $type + '"): ' + [string](Get-Prop $ask 'prompt'))
                }
                Write-Step ('accepting: ' + [string](Get-Prop $ask 'prompt'))
                $answer = ConvertFrom-AnswerLines (Invoke-Aisdlc @('step', '--after', [string]$answer.id, '--token', [string]$answer.token,
                        '--choice', 'accept', '--feature', $Feature))
                continue
            }
            $why = [string](Get-Prop $answer 'reason') + ' ' + [string](Get-Prop $answer 'message')
            throw ('Stage 5 gave "' + $kind + '", not a patch ask or done: ' + $why + ' (the seeded files should satisfy stage 5 without a model; is the jar older than WP18?)')
        }
        $deviations = Join-Path $script:Workspace 'docs\aisdlc\contract\deviations.yaml'
        $effective = Join-Path $script:Workspace ('docs\aisdlc\contract\' + $contractName + '.effective.yaml')
        foreach ($f in @($deviations, $effective)) {
            if (-not (Test-Path -LiteralPath $f)) { throw ('Stage 5 is done but ' + $f + ' does not exist: the patches were not merged.') }
        }
        Step-AdvanceTo 6
    }
    finally {
        Restore-Env $saved
    }
}

# ---- 5. commit, so the tree is clean when the planner starts; no key in the workspace ----
$leaks = @(Get-ChildItem -LiteralPath $script:Workspace -Recurse -File -Force -ErrorAction SilentlyContinue |
    Where-Object { ($_.FullName -notlike '*\.git\*') -and ($_.Name -match '^expect\.yaml$|seeded|answer-key') })
if ($leaks.Count -gt 0) {
    throw ('Key files found in the workspace: ' + (($leaks | ForEach-Object { $_.FullName }) -join ', '))
}
Invoke-Git $script:Workspace @('add', '-A') | Out-Null
if ($NoFeature) {
    # nothing was seeded: the sample files are committed already, so there may be nothing left to commit
    $pending = @((Invoke-Git $script:Workspace @('status', '--porcelain')).Lines)
    if ($pending.Count -gt 0) {
        Invoke-Git $script:Workspace @('commit', '-q', '-m', 'Eval workspace: no feature started') | Out-Null
    }
}
else {
    Invoke-Git $script:Workspace @('commit', '-q', '-m', 'Eval workspace: stages 0 to 5 seeded from fixtures') | Out-Null
}
$dirty = @((Invoke-Git $script:Workspace @('status', '--porcelain')).Lines)
if ($dirty.Count -gt 0) { throw ('The workspace tree is not clean: ' + ($dirty -join ' | ')) }
$branch = ((Invoke-Git $script:Workspace @('rev-parse', '--abbrev-ref', 'HEAD')).Lines -join '')
if ($NoFeature) {
    Write-Step ('branch ' + $branch + ', ready: no feature started (-NoFeature); Invoke-UiRun.ps1 starts "' + $Feature + '" in the UI')
}
else {
    Write-Step ('branch ' + $branch + ', ready at stage 6')
}

$info = [ordered]@{
    schema = 1; run = $run; workspace = $script:Workspace; origin = $originBare; userHome = $userHome; profile = $profileDir
    copilotHome = $copilotHome; feature = $Feature; team = $Team; dist = $dist; contractName = $contractName
    createdAt = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
}
if ($NoFeature) {
    $info['started'] = $false
    $info['docx'] = $docxName
    $info['contractFile'] = $contractFileName
}
if ($WithKnowledge) {
    $info['knowledge'] = $true
}
Write-TextFile (Join-Path $run 'run.json') ($info | ConvertTo-Json -Depth 4)
Write-Output $run
