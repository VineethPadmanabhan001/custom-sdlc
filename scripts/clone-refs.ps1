#Requires -Version 7
<#
  Step 1: shallow-clone the reference repos into refs/ and write refs/MANIFEST.md.
  - No submodules, installs, builds, hooks or LFS downloads. Nothing in refs/ is executed.
  - No credential prompts and no stored credentials are sent.
  - Re-runnable: a repo with refs/<name>/.git is not cloned again; its SHA is re-recorded.
#>
param(
    [string]$Root = (Split-Path -Parent $PSScriptRoot),
    [string]$RepoList = (Join-Path $PSScriptRoot 'repos.psd1')
)

$ErrorActionPreference = 'Stop'
$Refs = Join-Path $Root 'refs'
New-Item -ItemType Directory -Force $Refs | Out-Null

$env:GIT_TERMINAL_PROMPT = '0'
$env:GCM_INTERACTIVE     = 'never'
$env:GIT_LFS_SKIP_SMUDGE = '1'

$repos = (Import-PowerShellDataFile $RepoList).Repos

function Invoke-Git {
    param([string[]]$GitArgs, [string]$WorkDir)
    $ErrorActionPreference = 'Continue'
    $all = @('-c', 'credential.helper=', '-c', 'core.longpaths=true') + $GitArgs
    if ($WorkDir) { $all = @('-C', $WorkDir) + $all }
    $out = & git @all 2>&1 | ForEach-Object { "$_" }
    [pscustomobject]@{ ExitCode = $LASTEXITCODE; Output = ($out -join "`n").Trim() }
}

function Get-HeadSha([string]$Dir) {
    if (-not (Test-Path -LiteralPath (Join-Path $Dir '.git'))) { return $null }
    $r = Invoke-Git @('rev-parse', 'HEAD') -WorkDir $Dir
    if ($r.ExitCode -eq 0 -and $r.Output -match '^[0-9a-f]{40}$') { return $r.Output }
    return $null
}

function Invoke-RepoClone($r) {
    $dest = Join-Path $Refs $r.Name
    $url  = "https://github.com/$($r.Repo).git"
    if (Test-Path -LiteralPath $dest) { Remove-Item -LiteralPath $dest -Recurse -Force }
    $cloneArgs = @('clone', '--depth', '1', '--single-branch', '--no-recurse-submodules')
    if ($r.Sparse) { $cloneArgs += @('--filter=blob:none', '--sparse') }
    $res = Invoke-Git ($cloneArgs + @($url, $dest))
    $log = @("clone exit $($res.ExitCode): $($res.Output)")
    $ok = $res.ExitCode -eq 0
    if ($r.Sparse -and (Get-HeadSha $dest)) {
        $sp = Invoke-Git @('sparse-checkout', 'set', $r.Sparse) -WorkDir $dest
        $log += "sparse-checkout exit $($sp.ExitCode): $($sp.Output)"
        $ok = $ok -and ($sp.ExitCode -eq 0)
    }
    [pscustomobject]@{ Ok = $ok; Log = ($log -join "`n") }
}

$results = foreach ($r in $repos) {
    $dest = Join-Path $Refs $r.Name
    Write-Host "== $($r.Name) ($($r.Repo))"
    $log = ''
    $status = $null
    $attempts = 0
    $lastOk = $true

    if (Get-HeadSha $dest) {
        $log = 'already cloned; skipped'
        if ($r.Sparse) {
            $sp = Invoke-Git @('sparse-checkout', 'set', $r.Sparse) -WorkDir $dest
            $log += "`nsparse-checkout re-applied, exit $($sp.ExitCode)"
        }
    } else {
        do {
            $attempts++
            $c = Invoke-RepoClone $r
            $log += "attempt ${attempts}:`n$($c.Log)`n"
            $lastOk = $c.Ok
            if ($c.Ok) { break }
            if (Get-HeadSha $dest) { break }   # cloned but checkout incomplete: PARTIAL, no retry
        } while ($attempts -lt 2)
    }

    $sha = Get-HeadSha $dest
    $dirty = @()
    if ($sha) {
        $st = Invoke-Git @('status', '--porcelain') -WorkDir $dest
        $dirty = @($st.Output -split "`n" | Where-Object { $_ })
        $status = if ($dirty.Count -eq 0 -and $lastOk) { 'OK' } else { 'PARTIAL' }
    } else {
        $status = 'FAILED'
    }

    # File inventory (excluding .git)
    $files = @()
    if (Test-Path -LiteralPath $dest) {
        $gitPrefix = (Join-Path $dest '.git') + [IO.Path]::DirectorySeparatorChar
        $files = @(Get-ChildItem -LiteralPath $dest -Recurse -File -Force -ErrorAction SilentlyContinue |
            Where-Object { -not $_.FullName.StartsWith($gitPrefix, [StringComparison]::OrdinalIgnoreCase) })
    }
    $rel = { param($f) $f.FullName.Substring($dest.Length + 1).Replace('\', '/') }

    $licenceFiles = @($files | Where-Object { $_.Name -match '^(LICEN[CS]E|COPYING|NOTICE)' } | ForEach-Object { & $rel $_ } | Sort-Object)

    $pkgLicences = @()
    $pkgNoLicence = 0
    foreach ($p in ($files | Where-Object { $_.Name -eq 'package.json' })) {
        try {
            $j = Get-Content -LiteralPath $p.FullName -Raw | ConvertFrom-Json -AsHashtable
            if ($j.ContainsKey('license'))      { $pkgLicences += "$(& $rel $p): license = $($j['license'] | ConvertTo-Json -Compress)" }
            elseif ($j.ContainsKey('licenses')) { $pkgLicences += "$(& $rel $p): licenses = $($j['licenses'] | ConvertTo-Json -Compress)" }
            else { $pkgNoLicence++ }
        } catch { $pkgLicences += "$(& $rel $p): (could not parse)" }
    }
    $pyNoLicence = 0
    foreach ($p in ($files | Where-Object { $_.Name -eq 'pyproject.toml' })) {
        $hits = @(Select-String -LiteralPath $p.FullName -Pattern '^\s*(license(-files)?\s*=|\[project\.license\])')
        if ($hits) { foreach ($h in $hits) { $pkgLicences += "$(& $rel $p):$($h.LineNumber): $($h.Line.Trim())" } }
        else { $pyNoLicence++ }
    }

    # GitHub API metadata (public repo metadata only; no user or project data sent)
    $api = $null; $apiErr = $null
    try {
        $api = Invoke-RestMethod -Uri "https://api.github.com/repos/$($r.Repo)" -TimeoutSec 30 `
            -Headers @{ 'User-Agent' = 'refs-manifest-script'; 'Accept' = 'application/vnd.github+json' }
    } catch { $apiErr = $_.Exception.Message }

    $spdx = if ($apiErr) { "API error: $apiErr" }
            elseif (-not $api.license) { 'none detected (read by hand)' }
            elseif ($api.license.spdx_id -eq 'NOASSERTION') { 'non-standard, NOASSERTION (read by hand)' }
            else { $api.license.spdx_id }

    $topLevel = @()
    if ($r.Sparse -and (Test-Path -LiteralPath $dest)) {
        $topLevel = @(Get-ChildItem -LiteralPath $dest -Force | Where-Object { $_.Name -ne '.git' } |
            ForEach-Object { if ($_.PSIsContainer) { "$($_.Name)/" } else { $_.Name } })
    }

    Write-Host "   $status  sha=$sha  files=$($files.Count)  licence=$spdx"

    [pscustomobject]@{
        Name = $r.Name; Repo = $r.Repo; Url = "https://github.com/$($r.Repo)"; Sparse = $r.Sparse
        Status = $status; Sha = $sha; FileCount = $files.Count; Attempts = $attempts
        Spdx = $spdx; Fork = $api.fork; Parent = $api.parent.full_name; Archived = $api.archived
        DefaultBranch = $api.default_branch
        LicenceFiles = $licenceFiles; PkgLicences = $pkgLicences
        PkgNoLicence = $pkgNoLicence; PyNoLicence = $pyNoLicence
        Dirty = $dirty; TopLevel = $topLevel; Log = $log.Trim()
    }
}

# ---- MANIFEST.md ----
$now = Get-Date -Format 'yyyy-MM-dd HH:mm'
$gitVer = (git --version)
$md = [System.Collections.Generic.List[string]]::new()
$md.Add('# Reference repos: manifest')
$md.Add('')
$md.Add("Generated $now by the clone script (Step 1), $gitVer. Shallow clones (``--depth 1``), no submodules, no LFS, nothing executed.")
$md.Add('Licence column: `license.spdx_id` from the GitHub API at generation time. Where it says "read by hand", the analysing agent reads the licence files listed below. No SPDX id is guessed from licence text.')
$md.Add('')
$md.Add('| Name | Source | Status | Commit SHA | Files | Licence (GitHub API) | Fork / parent | Archived |')
$md.Add('|---|---|---|---|---|---|---|---|')
foreach ($x in $results) {
    $src = if ($x.Sparse) { "[$($x.Repo)]($($x.Url)) (sparse: ``$($x.Sparse)``)" } else { "[$($x.Repo)]($($x.Url))" }
    $fork = if ($x.Fork) { "yes, $($x.Parent)" } elseif ($null -eq $x.Fork) { 'unknown' } else { 'no' }
    $md.Add("| $($x.Name) | $src | $($x.Status) | ``$($x.Sha)`` | $($x.FileCount) | $($x.Spdx) | $fork | $($x.Archived) |")
}
$md.Add('')
$md.Add("Totals: $(@($results | Where-Object Status -eq 'OK').Count) OK, $(@($results | Where-Object Status -eq 'PARTIAL').Count) PARTIAL, $(@($results | Where-Object Status -eq 'FAILED').Count) FAILED; $(($results | Measure-Object FileCount -Sum).Sum) files.")
$md.Add('')
$md.Add('## Per repo')
foreach ($x in $results) {
    $md.Add('')
    $md.Add("### $($x.Name)")
    $md.Add("- Source: $($x.Url), default branch ``$($x.DefaultBranch)``")
    $md.Add("- Status: $($x.Status) (attempts: $($x.Attempts))")
    if ($x.Sparse) {
        $tick = [char]96
        $top = ($x.TopLevel | ForEach-Object { $tick + $_ + $tick }) -join ', '
        $md.Add("- Sparse checkout of ``$($x.Sparse)``; checked-out top level: $top")
    }
    if ($x.LicenceFiles.Count) {
        $md.Add("- Licence/notice files ($($x.LicenceFiles.Count)):")
        foreach ($l in $x.LicenceFiles) { $md.Add("  - ``$l``") }
    } else { $md.Add('- Licence/notice files: none found at any depth') }
    if ($x.PkgLicences.Count) {
        $md.Add('- `license` fields in package.json / pyproject.toml:')
        foreach ($l in $x.PkgLicences) { $md.Add("  - ``$l``") }
    }
    if ($x.PkgNoLicence -or $x.PyNoLicence) {
        $md.Add("- Manifests with no licence field: $($x.PkgNoLicence) package.json, $($x.PyNoLicence) pyproject.toml")
    }
    if ($x.Status -ne 'OK') {
        $md.Add('- Git output:')
        $md.Add('```text')
        $md.Add($x.Log)
        if ($x.Dirty.Count) { $md.Add("--- git status --porcelain: $($x.Dirty.Count) entries; first 20:"); $x.Dirty | Select-Object -First 20 | ForEach-Object { $md.Add($_) } }
        $md.Add('```')
    }
}
Set-Content -LiteralPath (Join-Path $Refs 'MANIFEST.md') -Value $md -Encoding utf8
Write-Host "Wrote $(Join-Path $Refs 'MANIFEST.md')"
