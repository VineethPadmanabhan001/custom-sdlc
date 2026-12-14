<#
.SYNOPSIS
Helpers for the technical track of the grilling eval (slice 2, WP59): the technical seeds and the sample microskills.
Dot-sourced by New-EvalWorkspace.ps1 and Invoke-GrillEval.ps1. Defines functions only; it starts nothing.

.DESCRIPTION
A seeds folder (technical\<sample folder name>) holds:
  notes.md   the developer's notes, in the format of notes.md (slice 2 spec 5.4): "## DN-001", the Added, Source and Status
             lines, then the text. Only the text of each note is used: the workspace script feeds it through
             "aisdlc note add --from", and the jar numbers the notes DN-001, DN-002... in the same order.
  any other .md, .txt, .html, .xlsx or .pptx file: an extra document, added with "aisdlc input add --kind technical".

Windows PowerShell 5.1 syntax.
#>

# The notes of a seeds file, in file order: objects with Id (DN-001...) and Text. Stops on a note with no text, a status
# other than active, or IDs that are not DN-001, DN-002... in order (the jar would number them so).
function Get-SeedNotes([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) {
        throw ('The seeds have no notes file: ' + $Path)
    }
    $text = [System.IO.File]::ReadAllText($Path)
    if ($text.Length -gt 0 -and $text[0] -eq [char]0xFEFF) {
        $text = $text.Substring(1)
    }
    $lines = $text.Replace("`r`n", "`n").Split("`n")
    $notes = New-Object System.Collections.ArrayList
    $i = 0
    while ($i -lt $lines.Length) {
        $head = [regex]::Match($lines[$i], '^## (DN-\d{3,})\s*$')
        if (-not $head.Success) {
            $i++
            continue
        }
        $id = $head.Groups[1].Value
        $status = ''
        $j = $i + 1
        while (($j -lt $lines.Length) -and ($lines[$j] -match '^- (Added|Source|Status): (.*)$')) {
            if ($Matches[1] -eq 'Status') { $status = $Matches[2].Trim() }
            $j++
        }
        $end = $j
        while (($end -lt $lines.Length) -and ($lines[$end] -notmatch '^## DN-\d{3,}\s*$')) {
            $end++
        }
        $body = ''
        if ($end -gt $j) {
            $body = ($lines[$j..($end - 1)] -join "`n").Trim()
        }
        if ($body -eq '') {
            throw ('Note ' + $id + ' in ' + $Path + ' has no text.')
        }
        if ($status -ne 'active') {
            throw ('Note ' + $id + ' in ' + $Path + ' is not active (Status: ' + $status + '); a seed note must be active.')
        }
        $expected = 'DN-' + ($notes.Count + 1).ToString('000')
        if ($id -ne $expected) {
            throw ('The notes in ' + $Path + ' must be numbered DN-001, DN-002... in order; found ' + $id + ' where ' + $expected + ' was expected.')
        }
        $null = $notes.Add([pscustomobject]@{ Id = $id; Text = $body })
        $i = $end
    }
    if ($notes.Count -eq 0) {
        throw ('No note ("## DN-001") in ' + $Path)
    }
    return @($notes.ToArray())
}

# The extra documents of a seeds folder: every top-level file but notes.md, sorted by name.
function Get-SeedDocuments([string]$Dir) {
    return @(Get-ChildItem -LiteralPath $Dir -File | Where-Object { $_.Name -ne 'notes.md' } | Sort-Object Name)
}

# Stops with a clear message unless the folder holds sample microskills (<folder>\<skill>\SKILL.md).
function Assert-KnowledgeSamples([string]$Dir) {
    if (-not (Test-Path -LiteralPath $Dir)) {
        throw ('-WithKnowledge needs the sample microskills, and they are not there: ' + $Dir +
            '. They come with the platform (platform\samples\team-kit\knowledge\, WP57). Build them first, or give -KnowledgeDir.')
    }
    $skills = @(Get-ChildItem -LiteralPath $Dir -Directory | Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'SKILL.md') })
    if ($skills.Count -eq 0) {
        throw ('-WithKnowledge needs the sample microskills, but ' + $Dir + ' holds no <skill>\SKILL.md.')
    }
    return $skills
}

# The team kit of an eval workspace: a folder beside it, <workspace>-kit, made by New-EvalWorkspace.ps1 -WithKnowledge.
function Get-EvalKitDir([string]$Workspace) {
    return ($Workspace.TrimEnd('\') + '-kit')
}

# The knowledge catalogue in the user home, if there is one. The engine may read it in place of the eval's team kit,
# so a run that measures the knowledge warns about it.
function Get-UserHomeCatalogue {
    $userHome = $env:AISDLC_USER_HOME
    if (($null -eq $userHome) -or ($userHome -eq '')) {
        if (($null -eq $env:LOCALAPPDATA) -or ($env:LOCALAPPDATA -eq '')) { return '' }
        $userHome = Join-Path $env:LOCALAPPDATA 'aisdlc'
    }
    $catalogue = Join-Path (Join-Path $userHome 'knowledge') 'catalogue.json'
    if (Test-Path -LiteralPath $catalogue) {
        return $catalogue
    }
    return ''
}

# The technical key that goes with a functional key: answer-key.yaml gives answer-key-technical.yaml, answer-key-2.yaml
# gives answer-key-technical-2.yaml (same folder). Empty when the name has neither form.
function Get-TechnicalKeyFor([string]$Key) {
    $name = [IO.Path]::GetFileNameWithoutExtension($Key)
    $m = [regex]::Match($name, '^answer-key(-\d+)?$')
    if (-not $m.Success) {
        return ''
    }
    return (Join-Path (Split-Path -Parent $Key) ('answer-key-technical' + $m.Groups[1].Value + '.yaml'))
}
