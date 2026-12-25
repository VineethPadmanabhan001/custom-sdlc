# aisdlc guard for the Copilot CLI preToolUse hook.
# Windows PowerShell 5.1 syntax only; ASCII only; no .NET method calls that Constrained Language mode blocks.
# Reads the hook JSON from stdin. Prints {"permissionDecision":"deny|ask","permissionDecisionReason":"..."} for deny
# and ask, and nothing for allow (so the CLI's own permission prompts still happen). Exit code is always 0: a failing
# preToolUse hook denies every call in the CLI.
# The rules are the same as aisdlc.guard.GuardRules in the jar; guards/test-vectors.json holds the cases both pass.
# -NowIso is for the test runner only (a fixed time for the lease check).
param(
    [string]$HookEvent = 'preToolUse',
    [string]$NowIso = ''
)
$ErrorActionPreference = 'Stop'

$script:RunActive = $false
$script:Root = ''
$script:Raw = ''
$script:Abandon = ' If this run is stuck, the developer can end it with `aisdlc step --abandon`.'

$DefaultWebTools = @('web_fetch', 'fetch_copilot_cli_documentation', 'github-mcp-server-*', 'fetch', 'web_search', 'web')
$EditTools = @('edit', 'create', 'write', 'str_replace', 'str_replace_editor', 'str_replace_based_edit_tool', 'apply_patch', 'multi_edit', 'multiedit', 'write_file', 'edit_file', 'insert', 'create_file', 'replace', 'patch')
$NetworkWords = @('invoke-webrequest', 'invoke-restmethod', 'iwr', 'irm', 'curl', 'wget', 'start-bitstransfer')
$GitAlwaysDenied = @('commit', 'push', 'merge', 'rebase', 'clean', 'fetch', 'pull', 'remote', 'clone', 'ls-remote')
# Git commands that move the branch or its commit: denied during an agent step (A21).
$GitStepDenied = @('switch', 'reset', 'revert', 'cherry-pick', 'stash')
$Wrappers = @('call', 'cmd', 'cmd.exe', '/c', '/k', 'powershell', 'powershell.exe', 'pwsh', 'pwsh.exe', '-command', '-c', '-noprofile', '-nologo', '-noninteractive', 'env', 'time')

$RxNoise = '[`(){},]'
$RxToken = '"([^"]*)"|''([^'']*)''|([^\s"'']+)'
$CommandFlags = @('-command', '-c', '/c', '/k', 'iex', 'invoke-expression')
$RxAisdlcExe = '^aisdlc(-[a-z0-9._-]+)?(\.(cmd|bat|exe|ps1|jar))?$'
# The program's own names: a word with one of them is an aisdlc call wherever it stands (A1).
$RxAisdlcName = '^aisdlc(\.(cmd|bat|exe|ps1))?$'
# A word that ends in the documents folder docs/aisdlc: a folder, not the program.
$RxDocsFolder = '(^|[/\s])docs/aisdlc$'
# Words that run a string as code. A segment that holds one is cut and read as before, quoted text included.
$CodeRunners = @('iex', 'invoke-expression', 'icm', 'invoke-command', 'start-process', 'saps', 'start', 'start-job', 'sajb', 'add-type', 'cmd', 'powershell', 'pwsh', 'bash', 'sh', 'wsl', '-command', '-c', '/c', '/k', '/r', '-encodedcommand', '-scriptblock', '-argumentlist')
$RxCodeRunnerText = 'scriptblock|invokescript|invokecommand'
$RxWriteVerb = '>|(?<![\w./\-])(?:set-content|add-content|out-file|new-item|remove-item|copy-item|move-item|rename-item|clear-content|tee-object|tee|sc|ac|ni|ri|cp|mv|rm|del|erase|ren|copy|move|mkdir|md|rmdir|rd|touch|cpi|mi|rni|writealltext|writeallbytes|appendalltext|appendallbytes)(?![\w\-])|\bsed\s+-\S*i'
$RxLocalText = '\.aisdlc/local'
$RxJarOwnedText = 'docs/aisdlc/contract|(?<![\w\-])questions\.(json|md)(?![\w])|(?<![\w\-])findings\.(json|md)(?![\w])|(?<![\w\-])manifest\.json|settings\.local\.json|docs/aisdlc/[^/]+/(description\.md|reports/|reviews/p[0-9]+\.(json|md)(?![\w]))|docs/aisdlc/[^/\s"''`;|&<>(){},=]+/(notes\.md(?![\w])|inputs(?![\w.\-]))'
$RxNullRedirect = '[0-9]*>>?\s*(\$null|/dev/null|nul)(?![\w./])'
$RxWebClient = 'webclient|httpclient'
$RxLocalPath = '(^|/)\.aisdlc/local(/|$)'
$RxContractPath = '(^|/)docs/aisdlc/contract(/|$)'
$RxJarFilePath = '(^|/)docs/aisdlc/[^/]+/(questions\.(json|md)|findings\.(json|md)|design/manifest\.json|description\.md|reviews/p[0-9]+\.(json|md)|reports/.+|notes\.md|inputs(/.+)?)$'
$Roles = @('griller', 'planner', 'builder', 'reviewer', 'retro')
# The one file a retro step may write, in its feature folder (slice 2, 10.3).
$RetroSuggestions = 'retro-suggestions.json'
$RxSettingsPath = '(^|/)\.github/copilot/settings\.local\.json$'
# The settings that decide how the work is built and judged (A3): no agent step may change them.
$RxBuildSettingsPath = '^\.aisdlc/(config\.yaml$|templates(/|$))|(^|/)\.mvn(/|$)|(^|/)mvnw(\.cmd)?$'
$RxBuildSettingsText = '(?<![\w\-])\.aisdlc/(config\.yaml|templates)(?![\w.\-])|(?<![\w.\-])\.mvn(?![\w.\-])|(?<![\w.\-])mvnw(\.cmd)?(?![\w.\-])'
$BuildSettings = 'the build settings (.aisdlc/config.yaml, .aisdlc/templates, .mvn, mvnw)'
# A feature folder named in a command's text: docs/aisdlc/<name>.
$RxFeatureText = 'docs/aisdlc/([^/\s"''`;|&<>(){},=]+)'
$RxRooted = '^([a-z]:)?/.*'

function New-Decision([string]$Kind, [string]$Reason) {
    return @{ kind = $Kind; reason = $Reason }
}

function New-Deny([string]$What) {
    return (New-Decision 'deny' ('aisdlc guard: ' + $What + $script:Abandon))
}

function Get-Prop($Object, [string]$Name) {
    if ($null -eq $Object) { return $null }
    $p = $Object.PSObject.Properties[$Name]
    if ($null -eq $p) { return $null }
    return $p.Value
}

function Get-FirstText($Object, $Names) {
    foreach ($n in $Names) {
        $v = Get-Prop $Object $n
        if (($v -is [string]) -and ($v.Length -gt 0)) { return $v }
    }
    return ''
}

function Get-FirstNode($Object, $Names) {
    foreach ($n in $Names) {
        $v = Get-Prop $Object $n
        if ($null -ne $v) { return $v }
    }
    return $null
}

function Get-CommandOf($Object) {
    foreach ($k in @('command', 'cmd', 'script', 'commandLine', 'command_line')) {
        $v = Get-Prop $Object $k
        if (($v -is [string]) -and ($v.Length -gt 0)) { return $v }
        if (($v -is [array]) -and ($v.Count -gt 0)) { return ((@($v) | ForEach-Object { [string]$_ }) -join ' ') }
    }
    return $null
}

function Get-PathsOf($Object) {
    $out = @()
    foreach ($k in @('path', 'file_path', 'filePath', 'file', 'filename', 'target_file', 'filepath')) {
        $v = Get-Prop $Object $k
        if (($v -is [string]) -and ($v.Length -gt 0) -and ($out -notcontains $v)) { $out += $v }
    }
    foreach ($k in @('paths', 'files')) {
        $v = Get-Prop $Object $k
        if ($v -is [array]) {
            foreach ($x in $v) {
                if (($x -is [string]) -and ($x.Length -gt 0) -and ($out -notcontains $x)) { $out += $x }
            }
        }
    }
    foreach ($k in @('patch', 'input', 'diff')) {
        $v = Get-Prop $Object $k
        if ($v -is [string]) {
            foreach ($m in [regex]::Matches($v, '(?m)^\*\*\* (?:Add|Update|Delete) File:\s*(.+?)\s*$')) {
                $p = $m.Groups[1].Value
                if ($out -notcontains $p) { $out += $p }
            }
        }
    }
    return $out
}

# Parses the hook JSON. Never throws. Returns a hashtable: problem, tool, command, paths, cwd.
function Read-HookInput([string]$Text) {
    $r = @{ problem = ''; tool = ''; command = ''; paths = @(); cwd = '' }
    if ([string]::IsNullOrWhiteSpace($Text)) { $r.problem = 'the hook input is empty'; return $r }
    $root = $null
    try { $root = $Text | ConvertFrom-Json } catch { $r.problem = 'the hook input is not valid JSON'; return $r }
    if ($root -isnot [System.Management.Automation.PSCustomObject]) {
        $r.problem = 'the hook input is not a JSON object'
        return $r
    }
    $r.tool = Get-FirstText $root @('toolName', 'tool_name', 'tool', 'name', 'toolname')
    $args0 = Get-FirstNode $root @('toolArgs', 'tool_input', 'toolInput', 'input', 'arguments', 'args', 'parameters')
    $plain = $null
    if ($args0 -is [string]) {
        $inner = $null
        if ($args0.Trim().StartsWith('{')) {
            try { $inner = $args0 | ConvertFrom-Json } catch { $inner = $null }
        }
        if ($inner -is [System.Management.Automation.PSCustomObject]) {
            $args0 = $inner
        } else {
            $plain = $args0
            $args0 = $null
        }
    } elseif (($null -ne $args0) -and ($args0 -isnot [System.Management.Automation.PSCustomObject])) {
        $args0 = $null
    }
    $cmd = $null
    $paths = @()
    if ($null -ne $args0) {
        $cmd = Get-CommandOf $args0
        $paths = @(Get-PathsOf $args0)
    }
    if ($null -eq $cmd) { $cmd = Get-CommandOf $root }
    if ($null -eq $cmd) { $cmd = $plain }
    foreach ($p in @(Get-PathsOf $root)) {
        if ($paths -notcontains $p) { $paths += $p }
    }
    if ($null -ne $cmd) { $r.command = $cmd }
    $r.paths = $paths
    $r.cwd = Get-FirstText $root @('cwd', 'workingDirectory', 'working_directory')
    return $r
}

# ---- repo and state ----

function Find-Root([string]$Start) {
    $d = $Start
    $n = 0
    while ($d -and ($n -lt 60)) {
        $n++
        try {
            if (Test-Path -LiteralPath (Join-Path $d '.aisdlc\local\guard.json') -PathType Leaf) { return $d }
        } catch { }
        $parent = Split-Path -Parent $d
        if ((-not $parent) -or ($parent -eq $d)) { break }
        $d = $parent
    }
    return ''
}

function ConvertTo-Utc($Value) {
    if ($Value -is [datetime]) { return $Value.ToUniversalTime() }
    return ([datetime]([string]$Value)).ToUniversalTime()
}

function Get-Now {
    if ($NowIso) { return (ConvertTo-Utc $NowIso) }
    return ((Get-Date).ToUniversalTime())
}

# Returns a hashtable: present, unreadable, hasRun, leaseUntil, agent, feature, webTools.
function Read-State([string]$RepoRoot) {
    $s = @{ present = $true; unreadable = $false; hasRun = $false; hasStep = $false; leaseUntil = $null; agent = ''; feature = ''; role = ''; locked = @(); unlocked = @(); webTools = @() }
    $text = $null
    try { $text = Get-Content -Raw -LiteralPath (Join-Path $RepoRoot '.aisdlc\local\guard.json') -Encoding UTF8 } catch { $text = $null }
    $g = $null
    if (-not [string]::IsNullOrWhiteSpace($text)) {
        try { $g = $text | ConvertFrom-Json } catch { $g = $null }
    }
    if ($g -isnot [System.Management.Automation.PSCustomObject]) {
        $s.unreadable = $true
        return $s
    }
    $run = Get-Prop $g 'run'
    if ($run -is [System.Management.Automation.PSCustomObject]) {
        $s.hasRun = $true
        $s.leaseUntil = Get-Prop $run 'leaseUntil'
        $step = Get-Prop $run 'agentStep'
        if ($step -is [System.Management.Automation.PSCustomObject]) {
            $a = Get-Prop $step 'agent'
            $f = Get-Prop $step 'feature'
            if ($a -is [string]) { $s.agent = $a }
            if ($f -is [string]) { $s.feature = $f }
            $ro = Get-Prop $step 'role'
            if ($ro -is [string]) { $s.role = $ro }
            foreach ($lk in @('locked', 'unlocked')) {
                # read the property directly: a function's return would unroll a one-item array into its item
                $lv = $null
                $lp = $step.PSObject.Properties[$lk]
                if ($null -ne $lp) { $lv = $lp.Value }
                $items = @()
                if ($lv -is [array]) {
                    foreach ($x in $lv) {
                        if (($x -is [string]) -and ($x.Trim().Length -gt 0)) { $items += $x }
                    }
                }
                $s[$lk] = $items
            }
            $s.hasStep = $true
        }
    }
    $conf = Get-Prop $g 'configurable'
    $web = Get-Prop $conf 'webTools'
    if ($web -is [array]) {
        foreach ($w in $web) {
            if (($w -is [string]) -and ($w.Trim().Length -gt 0)) { $s.webTools += $w }
        }
    }
    return $s
}

function Test-RunActive($State) {
    if ($State.unreadable) { return $true }
    if (-not $State.hasRun) { return $false }
    if ($null -eq $State.leaseUntil) { return $false }
    try {
        $until = ConvertTo-Utc $State.leaseUntil
        return ((Get-Now) -lt $until)
    } catch {
        return $false
    }
}

# ---- paths ----

function Resolve-PathText([string]$Path, [string]$Base) {
    $p = $Path.Replace('\', '/').ToLowerInvariant()
    if (($p -notmatch $RxRooted) -and $Base) { $p = $Base + '/' + $p }
    $slash = $p.StartsWith('/')
    $parts = @()
    foreach ($s in ($p -split '/')) {
        if (($s -eq '') -or ($s -eq '.')) { continue }
        if ($s -eq '..') {
            if (($parts.Count -gt 0) -and (-not $parts[$parts.Count - 1].EndsWith(':'))) {
                if ($parts.Count -eq 1) { $parts = @() } else { $parts = @($parts[0..($parts.Count - 2)]) }
            }
            continue
        }
        $parts += $s
    }
    $joined = ($parts -join '/')
    if ($slash) { return ('/' + $joined) }
    return $joined
}

function Get-RelativePath([string]$Path, [string]$Cwd, [string]$RepoRoot) {
    $root = Resolve-PathText $RepoRoot ''
    $p = $Path.Replace('\', '/').ToLowerInvariant()
    if ($p -notmatch $RxRooted) {
        $base = $root
        if ($Cwd.Trim().Length -gt 0) { $base = Resolve-PathText $Cwd $root }
        $p = $base + '/' + $p
    }
    $p = Resolve-PathText $p $root
    if ($p -eq $root) { return '' }
    if ($p.StartsWith($root + '/')) { return $p.Substring($root.Length + 1) }
    return $p
}

# ---- shell commands ----

# Words of a segment. A quoted string is one word (quotes removed); other words are split further at the characters
# in RxNoise. The word after -Command, -c, /c, /k or Invoke-Expression that holds spaces is split into words too; so is
# a double-quoted string that holds $( (code that PowerShell runs).
function Get-Tokens([string]$Segment, [int]$Depth = 0) {
    $out = @()
    foreach ($m in [regex]::Matches($Segment, $RxToken)) {
        if ($m.Groups[1].Success -or $m.Groups[2].Success) {
            $q = $m.Groups[1].Value
            if ($m.Groups[2].Success) { $q = $m.Groups[2].Value }
            if ($m.Groups[1].Success -and $q.Contains('$(') -and ($Depth -lt 3)) {
                $out += @(Get-Tokens $q ($Depth + 1))
            } elseif ($q.Trim().Length -gt 0) { $out += $q.Trim() }
        } else {
            $w = ($m.Groups[3].Value -replace $RxNoise, ' ').Trim()
            if ($w.Length -gt 0) {
                foreach ($x in ($w -split '\s+')) { if ($x.Length -gt 0) { $out += $x } }
            }
        }
    }
    if ($Depth -lt 3) {
        $expanded = @()
        for ($i = 0; $i -lt $out.Count; $i++) {
            $t = $out[$i]
            if (($i -gt 0) -and ($CommandFlags -contains $out[$i - 1].ToLowerInvariant()) -and ($t -match '\s')) {
                $expanded += @(Get-Tokens $t ($Depth + 1))
            } else {
                $expanded += $t
            }
        }
        return $expanded
    }
    return $out
}

function Get-BaseName([string]$Token) {
    $i = [Math]::Max($Token.LastIndexOf('/'), $Token.LastIndexOf('\'))
    if ($i -ge 0) { return $Token.Substring($i + 1).ToLowerInvariant() }
    return $Token.ToLowerInvariant()
}

# Every aisdlc call in a segment's words (A1), each as a hashtable { args = @(...) }: the lower-case arguments after
# the program name. A word names the program wherever it stands when its base name is aisdlc, aisdlc.cmd, aisdlc.exe,
# aisdlc.bat or aisdlc.ps1, or an aisdlc*.jar after -jar. The documents folder docs/aisdlc is a folder, not the
# program, unless it stands first. The 1a rule stays for the wider names: first in the segment, after wrappers only.
function Get-AisdlcCalls($Tokens) {
    $calls = @()
    for ($i = 0; $i -lt $Tokens.Count; $i++) {
        if (Test-NamesAisdlc $Tokens $i) { $calls += @{ args = @(Get-ArgsAfter $Tokens $i) } }
    }
    return $calls
}

function Test-NamesAisdlc($Tokens, [int]$I) {
    $b = Get-BaseName $Tokens[$I]
    if (($I -gt 0) -and ($Tokens[$I - 1] -eq '-jar') -and ($b -match $RxAisdlcExe)) { return $true }
    $t = $Tokens[$I].Replace('\', '/').ToLowerInvariant()
    if (($b -match $RxAisdlcName) -and ($t -notmatch $RxDocsFolder)) { return $true }
    if ($b -notmatch $RxAisdlcExe) { return $false }
    for ($j = 0; $j -lt $I; $j++) {
        if ($Wrappers -notcontains $Tokens[$j].ToLowerInvariant()) { return $false }
    }
    return $true
}

# The words after position I, in lower case, without the leading global options.
function Get-ArgsAfter($Tokens, [int]$I) {
    $a = @()
    for ($k = $I + 1; $k -lt $Tokens.Count; $k++) { $a += $Tokens[$k].ToLowerInvariant() }
    while ($a.Count -gt 0) {
        if ($a[0] -eq '--json') {
            if ($a.Count -eq 1) { $a = @() } else { $a = @($a[1..($a.Count - 1)]) }
        } elseif ($a[0] -eq '--repo') {
            if ($a.Count -le 2) { $a = @() } else { $a = @($a[2..($a.Count - 1)]) }
        } elseif ($a[0] -like '--repo=*') {
            if ($a.Count -eq 1) { $a = @() } else { $a = @($a[1..($a.Count - 1)]) }
        } else {
            break
        }
    }
    return $a
}

# Cuts a PowerShell command at ; & | and line breaks outside quoted text (A16). Returns @{ pieces = @(...) }, each piece
# @{ raw; full; code }. In full each quoted text is one double-quoted word without inner quotes. In code a quoted text
# with a space in it is prose and left out; a one-word quoted text stays (it may name a program, a verb or a type),
# without any >. A backtick inside double quotes escapes the next character, as do "" and ''. Returns $null when the
# quoting is not plain: a backtick or # outside quotes, a here-string, $( inside double quotes (code that runs), an
# unclosed quote, or a character outside ASCII (typographic quotes close strings too). The caller then cuts at every
# separator, as before.
function Split-QuotedCommand([string]$Text) {
    $pieces = @()
    $raw = ''
    $full = ''
    $code = ''
    $n = $Text.Length
    $i = 0
    while ($i -lt $n) {
        $c = [string]$Text[$i]
        if ([int][char]$Text[$i] -gt 126) { return $null }
        if (($c -eq "'") -or ($c -eq '"')) {
            $content = ''
            $j = $i + 1
            $closed = $false
            while ($j -lt $n) {
                $d = [string]$Text[$j]
                if ([int][char]$Text[$j] -gt 126) { return $null }
                if (($c -eq '"') -and ($d -eq '`')) {
                    if (($j + 1) -ge $n) { return $null }
                    $content += [string]$Text[$j + 1]
                    $j += 2
                    continue
                }
                if (($c -eq '"') -and ($d -eq '$') -and (($j + 1) -lt $n) -and ([string]$Text[$j + 1] -eq '(')) { return $null }
                if ($d -eq $c) {
                    if ((($j + 1) -lt $n) -and ([string]$Text[$j + 1] -eq $c)) {
                        $content += $c
                        $j += 2
                        continue
                    }
                    $closed = $true
                    break
                }
                $content += $d
                $j++
            }
            if (-not $closed) { return $null }
            $raw += $Text.Substring($i, $j - $i + 1)
            $words = $content.Replace('"', '').Replace("'", '')
            $full += '"' + $words + '"'
            if ($words.Trim() -match '\s') { $code += '""' } else { $code += '"' + $words.Replace('>', ' ') + '"' }
            $i = $j + 1
            continue
        }
        if (($c -eq '`') -or ($c -eq '#')) { return $null }
        if (($c -eq '@') -and (($i + 1) -lt $n) -and (([string]$Text[$i + 1] -eq '"') -or ([string]$Text[$i + 1] -eq "'"))) { return $null }
        if (($c -eq ';') -or ($c -eq '&') -or ($c -eq '|') -or ($c -eq "`r") -or ($c -eq "`n")) {
            $pieces += @{ raw = $raw; full = $full; code = $code }
            $raw = ''
            $full = ''
            $code = ''
            $i++
            continue
        }
        $raw += $c
        $full += $c
        $code += $c
        $i++
    }
    $pieces += @{ raw = $raw; full = $full; code = $code }
    return @{ pieces = $pieces }
}

# Whether a segment's code runs a string as code (iex, -Command, cmd /c, a script block).
function Test-RunsCode([string]$Code) {
    if ($Code.ToLowerInvariant() -match $RxCodeRunnerText) { return $true }
    foreach ($t in @(Get-Tokens $Code)) {
        $b = Get-BaseName $t
        if ($b.EndsWith('.exe')) { $b = $b.Substring(0, $b.Length - 4) }
        if (($CodeRunners -contains $t.ToLowerInvariant()) -or ($CodeRunners -contains $b)) { return $true }
    }
    return $false
}

# Adds one segment to judge, and the aisdlc calls in it. Code and flat are in lower case with forward slashes.
function Add-Segment($Acc, [string]$Full, [string]$Code) {
    if ($Full.Trim().Length -eq 0) { return }
    $tokens = @(Get-Tokens $Full)
    foreach ($call in @(Get-AisdlcCalls $tokens)) { $Acc.calls += , @($call.args) }
    $Acc.segs += @{ tokens = $tokens; code = $Code.ToLowerInvariant().Replace('\', '/'); flat = $Full.ToLowerInvariant().Replace('\', '/') }
}

function Get-Arg($A, [int]$I) {
    if ($I -lt $A.Count) { return [string]$A[$I] }
    return ''
}

function Test-HumanOnly($A) {
    $c0 = Get-Arg $A 0
    $c1 = Get-Arg $A 1
    foreach ($x in $A) {
        if (($x -eq '--override') -or ($x -like '--override=*')) { return $true }
    }
    if (($c0 -eq 'state') -and (($c1 -eq 'advance') -or ($c1 -eq 'skip') -or ($c1 -eq 'accept-edit'))) { return $true }
    if (($c0 -eq 'questions') -and ($c1 -eq 'import')) { return $true }
    if ($c0 -eq 'mode') { return $true }
    if (($c0 -eq 'step') -and ($A -contains '--abandon')) { return $true }
    if (($c0 -eq 'precheck') -and ($A -contains '--force')) { return $true }
    if (($c0 -eq 'task') -and ($c1 -eq 'done') -and ($A -contains '--by-hand')) { return $true }
    if (($c0 -eq 'plan') -and ($c1 -eq 'revise')) { return $true }
    if (($c0 -eq 'pr') -and (($c1 -eq 'record') -or ($c1 -eq 'merged'))) { return $true }
    # slice 2: a waiver of a knowledge rule (DD-28), and a linked feature's need confirmed (DD-30)
    if (($c0 -eq 'knowledge') -and ($c1 -eq 'waive')) { return $true }
    if (($c0 -eq 'needs') -and ($c1 -eq 'done')) { return $true }
    if (($c0 -eq 'conflict') -and ($c1 -eq 'undo')) { return $true }
    # D-089: the developer confirms every restack and sync, and the cleanup (not its dry run)
    if (($c0 -eq 'restack') -or ($c0 -eq 'sync')) { return $true }
    if (($c0 -eq 'cleanup') -and -not ($A -contains '--dry-run')) { return $true }
    return $false
}

function Test-AgentMayRun($A) {
    $c0 = Get-Arg $A 0
    $c1 = Get-Arg $A 1
    if ($A.Count -eq 0) { return $true }
    if (@('-h', '--help', '-v', '--version') -contains $c0) { return $true }
    if (($c0 -eq 'questions') -and (($c1 -eq 'add') -or ($c1 -eq 'set-status'))) { return $true }
    if ($c0 -eq 'status') { return $true }
    if (($c0 -eq 'config') -and ($c1 -eq 'get')) { return $true }
    if (@('docs', 'test', 'step') -contains $c0) { return $true }
    if (($c0 -eq 'review') -and ($c1 -eq 'record')) { return $true }
    return $false
}

# The commands one role may run (1b; slice 2 sections 5.1, 8.2, 9.2 and 10.3). An empty role gets the 1a list. The
# developer's slice 2 commands (input add|remove|done, note add|withdraw, deps map, knowledge list, knowledge matches)
# are on no list.
function Test-RoleMayRun([string]$Role, $A) {
    if ($Role -eq '') { return (Test-AgentMayRun $A) }
    $c0 = Get-Arg $A 0
    $c1 = Get-Arg $A 1
    if ($A.Count -eq 0) { return $true }
    if (@('-h', '--help', '-v', '--version', 'step') -contains $c0) { return $true }
    $questionsAdd = (($c0 -eq 'questions') -and ($c1 -eq 'add'))
    $status = ($c0 -eq 'status')
    $configGet = (($c0 -eq 'config') -and ($c1 -eq 'get'))
    $docs = ($c0 -eq 'docs')
    # slice 2: the knowledge base and the dependency map, read only (8.2, 9.2)
    $knowledgeRead = (($c0 -eq 'knowledge') -and (($c1 -eq 'find') -or ($c1 -eq 'show')))
    $depsRead = (($c0 -eq 'deps') -and (($c1 -eq 'show') -or ($c1 -eq 'find')))
    # slice 2: the reads of the four 1b roles; the sources and the notes are read only too (5.1)
    $reads = ($knowledgeRead -or $depsRead -or (($c0 -eq 'input') -and ($c1 -eq 'list')) -or (($c0 -eq 'note') -and ($c1 -eq 'list')))
    if ($Role -eq 'griller') { return ($questionsAdd -or (($c0 -eq 'questions') -and ($c1 -eq 'set-status')) -or $status -or $configGet -or $docs -or $reads) }
    if ($Role -eq 'planner') { return ($questionsAdd -or $status -or $configGet -or $docs -or (($c0 -eq 'check') -and ($c1 -eq 'plan')) -or $reads) }
    # mkdir (WP41): the file tools do not create folders; the jar checks each folder itself
    if ($Role -eq 'builder') { return (($c0 -eq 'test') -or ($c0 -eq 'mkdir') -or $docs -or $questionsAdd -or (($c0 -eq 'conflict') -and ($c1 -eq 'ask')) -or $status -or $configGet -or $reads) }
    if ($Role -eq 'reviewer') { return (($c0 -eq 'test') -or $docs -or (($c0 -eq 'review') -and ($c1 -eq 'record')) -or $status -or $configGet -or $reads) }
    # slice 2 (10.3): its suggestions, and the knowledge base and the map; not the sources or the notes
    if ($Role -eq 'retro') { return ((($c0 -eq 'retro') -and ($c1 -eq 'suggest')) -or $knowledgeRead -or $depsRead -or $docs -or $status -or $configGet) }
    return (Test-AgentMayRun $A)
}

# The slice 2 reads of the four 1b roles, put first in each role's text.
$ReadsText = '`input list`, `note list`, `knowledge find`, `knowledge show`, `deps show`, `deps find`, '

function Get-MayRunText([string]$Role) {
    if ($Role -eq 'griller') { return ($ReadsText + '`questions add`, `questions set-status`, `status`, `config get`, `docs` and `step`') }
    if ($Role -eq 'planner') { return ($ReadsText + '`questions add`, `status`, `config get`, `docs`, `check plan` and `step`') }
    if ($Role -eq 'builder') { return ($ReadsText + '`test`, `mkdir`, `docs`, `questions add`, `conflict ask`, `status`, `config get` and `step`') }
    if ($Role -eq 'reviewer') { return ($ReadsText + '`test`, `docs`, `review record`, `status`, `config get` and `step`') }
    if ($Role -eq 'retro') { return '`retro suggest`, `knowledge find`, `knowledge show`, `deps show`, `deps find`, `docs`, `status`, `config get` and `step`' }
    return '`questions add`, `questions set-status`, `status`, `config get`, `docs`, `test`, `review record` and `step`'
}

# The git rules. During an agent step (A21) the branch and its commit stay where the step found them: no switch, reset,
# revert, cherry-pick or stash (but stash list and stash show), and checkout only with -- (restoring files).
function Test-GitRule($Tokens, [int]$From, [bool]$AgentStep) {
    $j = $From
    while ($j -lt $Tokens.Count) {
        $t = $Tokens[$j]
        if (($t -ceq '-c') -or ($t -ceq '-C')) { $j += 2 }
        elseif ($t.StartsWith('-')) { $j += 1 }
        else { break }
    }
    if ($j -ge $Tokens.Count) { return $null }
    $sub = $Tokens[$j].ToLowerInvariant()
    $rest = @()
    for ($k = $j + 1; $k -lt $Tokens.Count; $k++) { $rest += $Tokens[$k].ToLowerInvariant() }
    if ($GitAlwaysDenied -contains $sub) { return (New-Deny ('`git ' + $sub + '` is not allowed during an aisdlc run.')) }
    if ($sub -eq 'submodule') {
        $action = ''
        foreach ($r in $rest) {
            if (-not $r.StartsWith('-')) { $action = $r; break }
        }
        if (($action -ne '') -and ($action -ne 'status') -and ($action -ne 'summary')) {
            return (New-Deny ('`git submodule ' + $action + '` is not allowed during an aisdlc run: like `git clone`, it can reach a remote.'))
        }
    }
    if (($sub -eq 'reset') -and ($rest -contains '--hard')) { return (New-Deny '`git reset --hard` is not allowed during an aisdlc run.') }
    if ($AgentStep) {
        $stashRead = (($sub -eq 'stash') -and ($rest.Count -gt 0) -and (($rest[0] -eq 'list') -or ($rest[0] -eq 'show')))
        if (($GitStepDenied -contains $sub) -and (-not $stashRead)) {
            return (New-Deny ('`git ' + $sub + '` is not allowed during an agent step: the branch and its commit stay where the step found them.'))
        }
        if (($sub -eq 'checkout') -and ($rest -notcontains '--')) {
            return (New-Deny '`git checkout` may only restore files during an agent step (`git checkout -- <file>`); it may not change the branch or the commit.')
        }
    }
    if (($sub -eq 'checkout') -or ($sub -eq 'restore')) {
        $force = (($sub -eq 'checkout') -and (($rest -contains '-f') -or ($rest -contains '--force')))
        $whole = $false
        foreach ($r in $rest) {
            if (@('.', './', '.\', '*', ':/') -contains $r) { $whole = $true }
        }
        if ($force -or $whole) { return (New-Deny ('`git ' + $sub + '` of the whole tree is not allowed during an aisdlc run.')) }
    }
    return $null
}

# Judges one segment as a shell command. Seg: @{ tokens; code; flat } from Add-Segment. The paths a write would touch are
# looked for in the whole text (flat); verbs, redirects and web clients in the code text.
function Test-GenericSegment($Seg, $State) {
    $tokens = @($Seg.tokens)
    $code = [string]$Seg.code
    $flat = [string]$Seg.flat
    foreach ($t in $tokens) {
        foreach ($part in ($t -split '=')) {
            $b = Get-BaseName $part
            if ($b.EndsWith('.exe')) { $b = $b.Substring(0, $b.Length - 4) }
            if ($NetworkWords -contains $b) {
                return (New-Deny ('network commands are not allowed during an aisdlc run (`' + $part + '`), whatever the host.'))
            }
        }
    }
    if ($code -match $RxWebClient) {
        return (New-Deny 'network commands are not allowed during an aisdlc run (a web client), whatever the host.')
    }
    for ($i = 0; $i -lt $tokens.Count; $i++) {
        $b = Get-BaseName $tokens[$i]
        if (($b -eq 'git') -or ($b -eq 'git.exe')) {
            $d = Test-GitRule $tokens ($i + 1) ([bool]$State.hasStep)
            if ($null -ne $d) { return $d }
        }
    }
    $writes = ($code -match $RxWriteVerb)
    if ($writes -and ($flat -match $RxLocalText)) {
        return (New-Deny 'shell writes to .aisdlc/local are not allowed during an aisdlc run.')
    }
    if ($writes -and ($flat -match $RxJarOwnedText)) {
        return (New-Deny 'shell writes to files the aisdlc jar owns are not allowed during an aisdlc run.')
    }
    if ($writes -and $State.hasStep -and ($flat -match $RxBuildSettingsText)) {
        return (New-Deny ('shell writes to ' + $BuildSettings + ' are not allowed during an agent step.'))
    }
    if ($writes -and $State.hasStep) {
        foreach ($lp in @(Get-LockedNow $State)) {
            if ($flat.Contains($lp)) {
                return (New-Deny ('`' + $lp + '` is locked; shell writes to it are not allowed. Only a run the aisdlc jar opens for a recorded reason may change it.'))
            }
        }
    }
    if ($writes -and $State.hasStep) {
        $other = Get-OtherFeatureInText $flat $State
        if ($other) {
            return (New-Deny ('shell writes to another feature''s documents (docs/aisdlc/' + $other + ') are not allowed during an agent step.'))
        }
    }
    $role = Get-Role $State
    if ($role.explicit -and ($role.name -eq 'reviewer')) {
        $flatRev = ($code -replace $RxNullRedirect, ' ')
        if ($flatRev -match $RxWriteVerb) {
            return (New-Deny 'a reviewer step may not write anything; shell commands with a write verb are refused.')
        }
    }
    return $null
}

# ---- edit tools ----

# The role of the open step: from the engine's role field (1b, explicit) or from the agent's name (1a).
function Get-Role($State) {
    $r = @{ name = ''; explicit = $false }
    if (-not $State.hasStep) { return $r }
    $given = ([string]$State.role).Trim().ToLowerInvariant()
    if ($Roles -contains $given) { $r.name = $given; $r.explicit = $true; return $r }
    $a = ([string]$State.agent).ToLowerInvariant()
    if ($a.Contains('griller')) { $r.name = 'griller' }
    elseif ($a.Contains('planner')) { $r.name = 'planner' }
    elseif ($a.Contains('builder')) { $r.name = 'builder' }
    return $r
}

function Get-FeatureFolder($State) {
    if ($State.hasStep -and ($State.feature.Length -gt 0)) { return ('docs/aisdlc/' + $State.feature.ToLowerInvariant() + '/') }
    return 'docs/aisdlc/'
}

# A feature document named in locked or unlocked, as a repo-relative lower-case path.
function Get-DocumentPath([string]$Folder, [string]$Entry) {
    $e = $Entry.Trim().Replace('\', '/').ToLowerInvariant()
    while ($e.StartsWith('./')) { $e = $e.Substring(2) }
    if ($e.StartsWith('docs/aisdlc/')) { return $e }
    return ($Folder + $e)
}

# The documents locked now: locked without unlocked.
function Get-LockedNow($State) {
    $out = @()
    if (-not $State.hasStep) { return $out }
    $folder = Get-FeatureFolder $State
    $open = @()
    foreach ($u in @($State.unlocked)) { $open += (Get-DocumentPath $folder $u) }
    foreach ($l in @($State.locked)) {
        $p = Get-DocumentPath $folder $l
        if (($open -notcontains $p) -and ($out -notcontains $p)) { $out += $p }
    }
    return $out
}

function Test-EditRules($In, $State, [string]$RepoRoot) {
    $r = Get-Role $State
    $role = $r.name
    if ($r.explicit -and ($role -eq 'reviewer')) {
        return (New-Deny 'a reviewer step may not edit anything.')
    }
    $rels = @()
    foreach ($p in $In.paths) { $rels += (Get-RelativePath $p $In.cwd $RepoRoot) }
    if ($rels.Count -eq 0) {
        $flat = $script:Raw.ToLowerInvariant().Replace('\', '/')
        if (($flat -match $RxLocalText) -or ($flat -match $RxJarOwnedText)) {
            return (New-Deny 'this edit may touch files the aisdlc jar owns, and the guard cannot tell which file.')
        }
        if ($State.hasStep -and ($flat -match $RxBuildSettingsText)) {
            return (New-Deny ('this edit may touch ' + $BuildSettings + ', and the guard cannot tell which file.'))
        }
        if (($role -ne '') -and ($role -ne 'builder')) {
            return (New-Deny ('the guard cannot tell which file this edit changes, and a ' + $role + ' step is open.'))
        }
        return $null
    }
    $folder = Get-FeatureFolder $State
    $locked = @(Get-LockedNow $State)
    foreach ($rel in $rels) {
        if ($rel -match $RxLocalPath) {
            return (New-Deny ('edits under .aisdlc/local are not allowed during an aisdlc run (' + $rel + ').'))
        }
        if (($rel -match $RxContractPath) -or ($rel -match $RxJarFilePath)) {
            return (New-Deny ('`' + $rel + '` is owned by the aisdlc jar; change it only through aisdlc commands.'))
        }
        if ($rel -match $RxSettingsPath) {
            return (New-Deny 'the repo''s local Copilot settings (guards) cannot be edited during an aisdlc run.')
        }
        if ($State.hasStep -and ($rel -match $RxBuildSettingsPath)) {
            return (New-Deny ('`' + $rel + '` is one of ' + $BuildSettings + '; an agent step may not change it.'))
        }
        if ($locked -contains $rel) {
            return (New-Deny ('`' + $rel + '` is locked. Only a run the aisdlc jar opens for a recorded reason may change it; raise a mismatch with `aisdlc questions add` instead.'))
        }
        $inFeature = $rel.StartsWith($folder)
        if ($role -eq 'retro') {
            # slice 2 (10.3): the retro agent writes its suggestions file and nothing else
            if ($rel -ne ($folder + $RetroSuggestions)) {
                return (New-Deny ('a retro step may edit only its suggestions file `' + $folder + $RetroSuggestions + '` (' + $rel + ').'))
            }
        } elseif (($role -eq 'griller') -or ($role -eq 'planner')) {
            if (-not $inFeature) {
                return (New-Deny ('a ' + $role + ' step may edit files only inside its feature folder `' + $folder + '` (' + $rel + ').'))
            }
            # the planner since 1b; the griller since 1c (O-95): reviews/clarifications.md is the developer's
            if ($rel.StartsWith($folder + 'reviews/')) {
                return (New-Deny ('a ' + $role + ' step may not edit the review files (' + $rel + ').'))
            }
        } elseif (($role -eq 'builder') -and $inFeature) {
            return (New-Deny ('a builder step may not edit the feature''s documents (' + $rel + ').'))
        } elseif ((Get-OtherFeature $rel $State) -ne '') {
            $who = 'an agent'
            if ($role -ne '') { $who = 'a ' + $role }
            return (New-Deny ($who + ' step may not edit another feature''s documents (' + $rel + ').'))
        }
    }
    return $null
}

# The other feature whose folder a repo-relative path lies in, or '' (also with no step or no feature).
function Get-OtherFeature([string]$Rel, $State) {
    if (-not $State.hasStep) { return '' }
    $f = ([string]$State.feature).ToLowerInvariant()
    if (($f.Length -eq 0) -or (-not $Rel.StartsWith('docs/aisdlc/'))) { return '' }
    $rest = $Rel.Substring(12)
    $slash = $rest.IndexOf('/')
    if ($slash -le 0) { return '' }
    $name = $rest.Substring(0, $slash)
    if (($name -eq $f) -or ($name -eq 'contract')) { return '' }
    return $name
}

# The first other feature folder a command's text names, or '' (also with no step or no feature).
function Get-OtherFeatureInText([string]$Flat, $State) {
    if (-not $State.hasStep) { return '' }
    $f = ([string]$State.feature).ToLowerInvariant()
    if ($f.Length -eq 0) { return '' }
    foreach ($m in [regex]::Matches($Flat, $RxFeatureText)) {
        $name = $m.Groups[1].Value
        if (($name -ne $f) -and ($name -ne 'contract')) { return $name }
    }
    return ''
}

# ---- the decision ----

function Get-Decision($In, $State, [string]$RepoRoot) {
    $active = Test-RunActive $State
    $script:RunActive = $active
    if ($In.problem) {
        if ($active) { return (New-Deny ('the guard could not read this tool call (' + $In.problem + ') and a run is active.')) }
        return (New-Decision 'allow' '')
    }
    $tool = $In.tool.ToLowerInvariant()
    $cmd = [string]$In.command
    $isEdit = ($EditTools -contains $tool)
    $isShell = ((-not $isEdit) -and ($cmd.Trim().Length -gt 0))

    # every segment is judged as a shell command; the aisdlc calls in it are found wherever they stand (A1)
    $acc = @{ calls = @(); segs = @() }
    if ($isShell) {
        $cleaned = $cmd -replace '[0-9]*>&[0-9]', ' '
        $split = $null
        if ($tool -eq 'powershell') { $split = Split-QuotedCommand $cleaned }
        $pieces = @(@{ raw = $cleaned; full = $null; code = $null })
        if ($null -ne $split) { $pieces = @($split.pieces) }
        foreach ($p in $pieces) {
            if (($null -ne $p.full) -and (-not (Test-RunsCode $p.code))) {
                Add-Segment $acc $p.full $p.code
                continue
            }
            foreach ($seg in ([string]$p.raw -split '[;&|\r\n]+')) { Add-Segment $acc $seg $seg }
        }
    }
    $calls = $acc.calls
    $generic = $acc.segs
    if ($isShell) {
        foreach ($a in $calls) {
            if (Test-HumanOnly $a) {
                return (New-Decision 'ask' ('`aisdlc ' + ($a -join ' ') + '` is a command only the developer may run. Confirm to run it.'))
            }
        }
    }
    if (-not $active) { return (New-Decision 'allow' '') }

    if ($tool.Length -gt 0) {
        $web = @($DefaultWebTools) + @($State.webTools)
        foreach ($w in $web) {
            $name = ([string]$w).ToLowerInvariant()
            $hit = $false
            if ($name.EndsWith('*')) { $hit = $tool.StartsWith($name.Substring(0, $name.Length - 1)) }
            else { $hit = ($name -eq $tool) }
            if ($hit) { return (New-Deny ('web tools are not allowed during an aisdlc run (' + $In.tool + ').')) }
        }
    }
    if ($isShell) {
        if ($State.hasStep) {
            $rr = Get-Role $State
            $mayRole = ''
            if ($rr.explicit) { $mayRole = $rr.name }
            foreach ($a in $calls) {
                if (-not (Test-RoleMayRun $mayRole $a)) {
                    return (New-Deny ('`aisdlc ' + ($a -join ' ') + '` is not allowed while an agent step is open. Agents may run only ' + (Get-MayRunText $mayRole) + '.'))
                }
            }
        }
        foreach ($g in $generic) {
            $d = Test-GenericSegment $g $State
            if ($null -ne $d) { return $d }
        }
    }
    if ($isEdit) {
        $d = Test-EditRules $In $State $RepoRoot
        if ($null -ne $d) { return $d }
    }
    return (New-Decision 'allow' '')
}

function Write-GuardError([string]$Message) {
    try {
        if (-not $script:Root) { return }
        $log = Join-Path $script:Root '.aisdlc\local\guard-errors.log'
        $one = ($script:Raw -replace '[\r\n\t]+', ' ')
        if ($one.Length -gt 300) { $one = $one.Substring(0, 300) + '...' }
        $stamp = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
        Add-Content -LiteralPath $log -Value ($stamp + ' ' + $Message + ' | input: ' + $one) -Encoding ASCII
    } catch { }
}

function Write-Answer($Decision) {
    if ($Decision.kind -eq 'allow') { return }
    $o = [ordered]@{ permissionDecision = $Decision.kind; permissionDecisionReason = $Decision.reason }
    Write-Output ($o | ConvertTo-Json -Compress)
}

# ---- main ----

try {
    if ($HookEvent -ne 'preToolUse') { exit 0 }
    $raw = ''
    try { $raw = (@($input) -join "`n") } catch { $raw = '' }
    if (-not $raw.Trim()) {
        try { $raw = [Console]::In.ReadToEnd() } catch { $raw = '' }
    }
    $script:Raw = $raw
    $in = Read-HookInput $raw
    $start = $in.cwd
    if (-not $start) { $start = (Get-Location).Path }
    $root = Find-Root $start
    if ((-not $root) -and $in.cwd) { $root = Find-Root (Get-Location).Path }
    if (-not $root) { exit 0 }
    $script:Root = $root
    $state = Read-State $root
    if ($in.problem) { Write-GuardError $in.problem }
    $decision = Get-Decision $in $state $root
    Write-Answer $decision
} catch {
    Write-GuardError ('internal error: ' + $_.Exception.Message)
    if ($script:RunActive) {
        Write-Answer (New-Deny 'the guard failed on this tool call and a run is active.')
    } elseif ($script:Root) {
        # the failure came before the run state was known: look once more, and fail closed when a run is active
        try {
            $s2 = Read-State $script:Root
            if (Test-RunActive $s2) { Write-Answer (New-Deny 'the guard failed on this tool call and a run is active.') }
        } catch { }
    }
}
exit 0
