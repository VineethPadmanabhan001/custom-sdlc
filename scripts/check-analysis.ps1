#Requires -Version 7
<#
  Step 4 mechanical check: for each expected analysis file, check it exists, has every template heading
  (plus the capability sheet for agents 8 and 9), and that every cited refs/... path exists on disk.
  Usage: check-analysis.ps1 [-Only name1,name2]
#>
param(
    [string]$Root = (Split-Path -Parent $PSScriptRoot),
    [string[]]$Only
)

$expected = [ordered]@{
    'awesome-copilot' = 1; 'superpowers' = 2; 'addyosmani-agent-skills' = 2
    'anthropic-skills' = 3; 'obsidian-skills' = 3; 'poteto-skills' = 3; 'aictrl-skills' = 3
    'spec-kit' = 4; 'kiro' = 4; 'spec-gate' = 4
    'ai-sdlc' = 5; 'ai-native-sdlc' = 5; 'aiworkspace' = 5
    'context-mode' = 6; 'context7' = 6
    'plannotator' = 7; 'pstack' = 7
    'copilot-sdk' = 8; 'copilot-sdk-java' = 8
    'copilot-cli' = 9
}
$headings = @('Problem solved', 'Mechanism', 'Artefact type', 'Runtime dependencies', 'Copilot CLI compatibility',
    'Model use', 'Licence', 'Coverage of first-slice steps', 'Verdict', 'Not read and unknowns', 'Questions for us')
$capabilityFiles = @('copilot-sdk', 'copilot-sdk-java', 'copilot-cli')

$names = if ($Only) { $Only -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ } } else { $expected.Keys }
$allOk = $true
foreach ($n in $names) {
    $file = Join-Path $Root "analysis\$n.md"
    $problems = [System.Collections.Generic.List[string]]::new()
    if (-not (Test-Path -LiteralPath $file)) {
        "[MISSING] $n.md (agent $($expected[$n]))"
        $allOk = $false
        continue
    }
    $text = Get-Content -LiteralPath $file -Raw
    $need = $headings + $(if ($n -in $capabilityFiles) { 'Capability sheet' } else { @() })
    # copilot-cli.md was briefed to use "Minimum version" in place of "Copilot CLI compatibility".
    if ($n -eq 'copilot-cli') { $need = $need | ForEach-Object { if ($_ -eq 'Copilot CLI compatibility') { 'Minimum version' } else { $_ } } }
    foreach ($h in $need) {
        if ($text -notmatch "(?m)^##\s+$([regex]::Escape($h))\s*$") { $problems.Add("missing heading: ## $h") }
    }
    # Cited paths: refs/<repo>/<path>, optional :line or :line-line suffix
    $cites = [regex]::Matches($text, 'refs/[A-Za-z0-9._-]+(?:/[^\s`''"()\[\]|,;<>]*)?') | ForEach-Object { $_.Value } | Sort-Object -Unique
    $bad = @()
    $checked = 0
    foreach ($c in $cites) {
        $p = $c -replace '[.:]+$', ''              # trailing punctuation
        $p = $p -replace ':(L?\d+)([-–]L?\d+)?$', ''   # :line or :line-line
        $p = $p -replace '#L\d+(-L\d+)?$', ''
        $p = $p.TrimEnd('/')
        if ($p -eq 'refs/MANIFEST.md') { continue }
        $full = Join-Path $Root ($p -replace '/', '\')
        $checked++
        $exists = if ($p -match '[*?]') { Test-Path -Path $full } else { Test-Path -LiteralPath $full }
        if (-not $exists) { $bad += $c }
    }
    foreach ($b in $bad) { $problems.Add("cited path not found: $b") }
    $status = if ($problems.Count) { 'FAIL'; $allOk = $false } else { 'OK' }
    "[$status] $n.md (agent $($expected[$n])): $checked cited paths checked, $($bad.Count) not found"
    $problems | ForEach-Object { "    - $_" }
}
if ($allOk) { 'All checked files pass.' }
