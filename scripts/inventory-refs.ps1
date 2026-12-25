#Requires -Version 7
<#
  Step 2: count agent artefacts, configuration, stack markers, scripts and binaries in each refs/<name>,
  and write analysis/_inventory.md plus analysis/_inventory/<name>.txt (paths, two-level tree, SKILL.md frontmatter).
  Reads files only; runs nothing from refs/.
#>
param(
    [string]$Root = (Split-Path -Parent $PSScriptRoot),
    [string]$RepoList = (Join-Path $PSScriptRoot 'repos.psd1')
)

$ErrorActionPreference = 'Stop'
$Refs = Join-Path $Root 'refs'
$Out = Join-Path $Root 'analysis'
$OutDir = Join-Path $Out '_inventory'
New-Item -ItemType Directory -Force $OutDir | Out-Null

$repos = (Import-PowerShellDataFile $RepoList).Repos

# Category key, label, test on (relative path with '/', file name). Order = report order.
$categories = [ordered]@{
    skill        = @{ Label = 'SKILL.md';                         Test = { param($p, $n) $n -ieq 'SKILL.md' } }
    agent        = @{ Label = 'Agent files (*.agent.md, *.chatmode.md, agents/)'; Test = { param($p, $n) $n -like '*.agent.md' -or $n -like '*.chatmode.md' -or $p -match '(^|/)agents/' } }
    prompt       = @{ Label = '*.prompt.md';                      Test = { param($p, $n) $n -like '*.prompt.md' } }
    instructions = @{ Label = '*.instructions.md';                Test = { param($p, $n) $n -like '*.instructions.md' } }
    agentsmd     = @{ Label = 'AGENTS.md / CLAUDE.md / copilot-instructions.md'; Test = { param($p, $n) $n -in 'AGENTS.md', 'CLAUDE.md', 'copilot-instructions.md' } }
    hooks        = @{ Label = 'Hook configs (hooks.json, hooks/)'; Test = { param($p, $n) $n -ieq 'hooks.json' -or $p -match '(^|/)hooks/' } }
    mcp          = @{ Label = 'MCP configs (.mcp.json, mcp.json)'; Test = { param($p, $n) $n -in '.mcp.json', 'mcp.json' } }
    plugin       = @{ Label = 'Plugin manifests (plugin.json, .claude-plugin/, .cursor-plugin/)'; Test = { param($p, $n) $n -ieq 'plugin.json' -or $p -match '(^|/)\.(claude|cursor)-plugin/' } }
    packagejson  = @{ Label = 'package.json';                     Test = { param($p, $n) $n -ieq 'package.json' } }
    pymanifest   = @{ Label = 'pyproject.toml / requirements*.txt'; Test = { param($p, $n) $n -ieq 'pyproject.toml' -or $n -match '^requirements.*\.txt$' } }
    javabuild    = @{ Label = 'pom.xml / build.gradle(.kts)';      Test = { param($p, $n) $n -in 'pom.xml', 'build.gradle', 'build.gradle.kts' } }
    javasrc      = @{ Label = '*.java';                           Test = { param($p, $n) $n -like '*.java' } }
    docker       = @{ Label = 'Dockerfile*';                      Test = { param($p, $n) $n -like 'Dockerfile*' -or $n -like '*.dockerfile' } }
    sh           = @{ Label = '*.sh / *.bash';                    Test = { param($p, $n) $n -like '*.sh' -or $n -like '*.bash' } }
    ps           = @{ Label = '*.ps1 / *.psm1 / *.psd1';          Test = { param($p, $n) $n -like '*.ps1' -or $n -like '*.psm1' -or $n -like '*.psd1' } }
    batcmd       = @{ Label = '*.bat / *.cmd';                    Test = { param($p, $n) $n -like '*.bat' -or $n -like '*.cmd' } }
    py           = @{ Label = '*.py';                             Test = { param($p, $n) $n -like '*.py' } }
    jsts         = @{ Label = '*.js / *.mjs / *.cjs / *.jsx / *.ts / *.mts / *.cts / *.tsx'; Test = { param($p, $n) $n -match '\.(js|mjs|cjs|jsx|ts|mts|cts|tsx)$' } }
    binary       = @{ Label = 'Binaries (*.exe, *.dll, *.jar, *.wasm)'; Test = { param($p, $n) $n -match '\.(exe|dll|jar|wasm)$' } }
}

function Get-FrontmatterField([string[]]$Lines, [string]$Key) {
    for ($i = 0; $i -lt $Lines.Count; $i++) {
        if ($Lines[$i] -match "^$Key\s*:\s*(.*)$") {
            $v = $Matches[1].Trim()
            if ($v -eq '' -or $v -match '^[>|][+-]?$') {
                $parts = @()
                for ($j = $i + 1; $j -lt $Lines.Count -and $Lines[$j] -match '^\s+\S'; $j++) { $parts += $Lines[$j].Trim() }
                $v = $parts -join ' '
            }
            $v = $v.Trim('"', "'")
            if ($v.Length -gt 400) { $v = $v.Substring(0, 400) + ' [...]' }
            return $v
        }
    }
    return '(missing)'
}

function Get-SkillFrontmatter([string]$Path) {
    $lines = @(Get-Content -LiteralPath $Path -TotalCount 200 -ErrorAction SilentlyContinue)
    if (-not $lines.Count -or $lines[0].Trim() -ne '---') { return @{ Name = '(no frontmatter)'; Description = '' } }
    $end = -1
    for ($k = 1; $k -lt $lines.Count; $k++) { if ($lines[$k].Trim() -eq '---') { $end = $k; break } }
    if ($end -lt 0) { return @{ Name = '(unterminated frontmatter in first 200 lines)'; Description = '' } }
    $body = if ($end -gt 1) { $lines[1..($end - 1)] } else { @() }
    @{ Name = (Get-FrontmatterField $body 'name'); Description = (Get-FrontmatterField $body 'description') }
}

$rows = foreach ($r in $repos) {
    $dir = Join-Path $Refs $r.Name
    $counts = [ordered]@{}
    $lists = [ordered]@{}
    foreach ($k in $categories.Keys) { $counts[$k] = 0; $lists[$k] = [System.Collections.Generic.List[string]]::new() }

    if (-not (Test-Path -LiteralPath (Join-Path $dir '.git'))) {
        Set-Content -LiteralPath (Join-Path $OutDir "$($r.Name).txt") -Value "# $($r.Name)`nNot cloned: see refs/MANIFEST.md." -Encoding utf8
        [pscustomobject]@{ Name = $r.Name; Total = $null; Counts = $counts }
        continue
    }

    $gitPrefix = (Join-Path $dir '.git') + [IO.Path]::DirectorySeparatorChar
    $files = @(Get-ChildItem -LiteralPath $dir -Recurse -File -Force -ErrorAction SilentlyContinue |
        Where-Object { -not $_.FullName.StartsWith($gitPrefix, [StringComparison]::OrdinalIgnoreCase) })
    $relPaths = [System.Collections.Generic.List[string]]::new()

    foreach ($f in $files) {
        $p = $f.FullName.Substring($dir.Length + 1).Replace('\', '/')
        $relPaths.Add($p)
        foreach ($k in $categories.Keys) {
            if (& $categories[$k].Test $p $f.Name) { $counts[$k]++; $lists[$k].Add($p) }
        }
    }

    # Two-level tree with file counts
    $tree = [System.Collections.Generic.List[string]]::new()
    $byTop = $relPaths | Group-Object { ($_ -split '/')[0] } | Sort-Object Name
    $rootFiles = @($relPaths | Where-Object { $_ -notmatch '/' } | Sort-Object)
    foreach ($g in $byTop) {
        if ($g.Count -eq 1 -and $g.Group[0] -notmatch '/') { continue }
        $tree.Add("$($g.Name)/  ($($g.Count) files)")
        $subs = $g.Group | Where-Object { $_ -match '/' } | Group-Object { ($_ -split '/')[1] } | Sort-Object Name
        $shown = 0
        foreach ($s in $subs) {
            if ($shown -ge 60) { $tree.Add("    ... (+$($subs.Count - 60) more entries)"); break }
            $isDir = @($s.Group | Where-Object { ($_ -split '/').Count -gt 2 }).Count -gt 0
            if ($isDir) { $tree.Add("    $($s.Name)/  ($($s.Count) files)") } else { $tree.Add("    $($s.Name)") }
            $shown++
        }
    }
    foreach ($rf in $rootFiles) { $tree.Add($rf) }

    # SKILL.md frontmatter
    $fmLines = [System.Collections.Generic.List[string]]::new()
    foreach ($sp in ($lists['skill'] | Sort-Object)) {
        $fm = Get-SkillFrontmatter (Join-Path $dir $sp)
        $fmLines.Add("- $sp")
        $fmLines.Add("    name: $($fm.Name)")
        $fmLines.Add("    description: $($fm.Description)")
    }

    $txt = [System.Collections.Generic.List[string]]::new()
    $txt.Add("# Inventory: $($r.Name) ($($r.Repo)$(if ($r.Sparse) { ", sparse: $($r.Sparse)" }))")
    $txt.Add("Generated $(Get-Date -Format 'yyyy-MM-dd HH:mm') by the inventory script (Step 2). $($files.Count) files, excluding .git. Paths are relative to refs/$($r.Name)/.")
    $txt.Add('')
    $txt.Add('## Counts')
    foreach ($k in $categories.Keys) { $txt.Add("$($categories[$k].Label): $($counts[$k])") }
    $txt.Add('')
    $txt.Add('## Directory tree (two levels, with file counts)')
    $tree | ForEach-Object { $txt.Add($_) }
    $txt.Add('')
    $txt.Add("## SKILL.md frontmatter ($($counts['skill']))")
    if ($fmLines.Count) { $fmLines | ForEach-Object { $txt.Add($_) } } else { $txt.Add('(none)') }
    foreach ($k in $categories.Keys) {
        $txt.Add('')
        $txt.Add("## $($categories[$k].Label) ($($counts[$k]))")
        if ($lists[$k].Count) { $lists[$k] | Sort-Object | ForEach-Object { $txt.Add($_) } } else { $txt.Add('(none)') }
    }
    Set-Content -LiteralPath (Join-Path $OutDir "$($r.Name).txt") -Value $txt -Encoding utf8
    Write-Host "$($r.Name): $($files.Count) files"

    [pscustomobject]@{ Name = $r.Name; Total = $files.Count; Counts = $counts }
}

# ---- _inventory.md ----
function Add-Table($md, [string]$Title, [string[]]$Keys, [string[]]$Headers) {
    $md.Add("## $Title")
    $md.Add('')
    $md.Add('| Repo | ' + ($Headers -join ' | ') + ' |')
    $md.Add('|---|' + (($Headers | ForEach-Object { '---:' }) -join '|') + '|')
    foreach ($row in $rows) {
        $cells = if ($null -eq $row.Total) { $Keys | ForEach-Object { 'n/a' } } else { $Keys | ForEach-Object { if ($_ -eq 'total') { $row.Total } else { $row.Counts[$_] } } }
        $md.Add("| [$($row.Name)](_inventory/$($row.Name).txt) | " + ($cells -join ' | ') + ' |')
    }
    $tot = $Keys | ForEach-Object { $k = $_; if ($k -eq 'total') { ($rows | Measure-Object Total -Sum).Sum } else { ($rows | ForEach-Object { $_.Counts[$k] } | Measure-Object -Sum).Sum } }
    $md.Add('| **Total** | ' + (($tot | ForEach-Object { "**$_**" }) -join ' | ') + ' |')
    $md.Add('')
}

$md = [System.Collections.Generic.List[string]]::new()
$md.Add('# Inventory of reference repos')
$md.Add('')
$md.Add("Generated $(Get-Date -Format 'yyyy-MM-dd HH:mm') by the inventory script (Step 2), from the files checked out in ``refs/`` (excluding ``.git``). Each repo name links to its path list, two-level tree and SKILL.md frontmatter. Exact counts by file name and path; nothing was opened except SKILL.md frontmatter.")
$md.Add('')
$md.Add('Matching rules: a file can fall in more than one category (for example `agents/foo.md` and a `.py` file under `hooks/`). "Agent files" includes every file under any `agents/` folder. "Hook configs" includes every file under any `hooks/` folder. Script categories count loose files, so they show runtime dependencies that manifests alone miss.')
$md.Add('')
Add-Table $md 'Agent artefacts' @('total', 'skill', 'agent', 'prompt', 'instructions', 'agentsmd') @('Files', 'SKILL.md', 'Agent files', '*.prompt.md', '*.instructions.md', 'AGENTS/CLAUDE/copilot-instructions.md')
Add-Table $md 'Configuration and stack markers' @('hooks', 'mcp', 'plugin', 'packagejson', 'pymanifest', 'javabuild', 'javasrc', 'docker') @('Hook configs', 'MCP configs', 'Plugin manifests', 'package.json', 'Python manifests', 'pom.xml / Gradle', '*.java', 'Dockerfile')
Add-Table $md 'Scripts and binaries' @('sh', 'ps', 'batcmd', 'py', 'jsts', 'binary') @('.sh/.bash', '.ps1/.psm1/.psd1', '.bat/.cmd', '.py', 'JS/TS', 'Binaries')
Set-Content -LiteralPath (Join-Path $Out '_inventory.md') -Value $md -Encoding utf8
Write-Host "Wrote $(Join-Path $Out '_inventory.md')"
