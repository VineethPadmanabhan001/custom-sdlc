<#
.SYNOPSIS
  Builds a Word (.docx) file from a Markdown design document, using only Windows PowerShell 5.1 and .NET.

.DESCRIPTION
  Test-fixture generator for the sample design in docs/sample-design. Not part of the framework.
  Supported Markdown: "# " title, "## " / "### " / "#### " headings, paragraphs, "- " bullets,
  "1. " numbered lists, pipe tables (first row is the header), "![caption](file.png)" images,
  and inline **bold** and `code`. If the sample flow diagram (order-status-flow.png) is missing,
  it is drawn with System.Drawing.
  Runs on Windows PowerShell 5.1 and PowerShell 7. The script is ASCII-only on purpose: Windows
  PowerShell 5.1 reads BOM-less scripts in the ANSI code page.

.EXAMPLE
  powershell -NoProfile -File scripts\New-SampleDesignDocx.ps1
#>
[CmdletBinding()]
param(
    [string]$Markdown,
    [string]$OutFile
)

$ErrorActionPreference = 'Stop'
# Windows PowerShell 5.1 leaves $PSScriptRoot empty in parameter defaults, so resolve it here.
if (-not $Markdown) { $Markdown = Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) '..\docs\sample-design\order-status-api-design.md' }
$Markdown = (Resolve-Path -LiteralPath $Markdown).Path
if (-not $OutFile) { $OutFile = [IO.Path]::ChangeExtension($Markdown, '.docx') }
$baseDir = Split-Path -Parent $Markdown

Add-Type -AssemblyName System.IO.Compression
$utf8 = New-Object System.Text.UTF8Encoding $false

$nsW   = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'
$nsR   = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
$nsWp  = 'http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing'
$nsA   = 'http://schemas.openxmlformats.org/drawingml/2006/main'
$nsPic = 'http://schemas.openxmlformats.org/drawingml/2006/picture'
$tableWidth = 9026      # twips: A4 width minus 1-inch margins
$emuPerInch = 914400

function ConvertTo-XmlText([string]$Text) {
    if ($null -eq $Text) { return '' }
    return [System.Security.SecurityElement]::Escape($Text)
}

function ConvertTo-Runs([string]$Text, [switch]$Bold) {
    $sb = New-Object System.Text.StringBuilder
    foreach ($part in [regex]::Split($Text, '(\*\*[^*]+\*\*|`[^`]+`)')) {
        if ($part -eq '') { continue }
        $t = $part; $isBold = [bool]$Bold; $isCode = $false
        if ($part -match '^\*\*(.+)\*\*$') { $t = $Matches[1]; $isBold = $true }
        elseif ($part -match '^`(.+)`$') { $t = $Matches[1]; $isCode = $true }
        $rpr = ''
        if ($isCode) { $rpr += '<w:rFonts w:ascii="Consolas" w:hAnsi="Consolas" w:cs="Consolas"/>' }
        if ($isBold) { $rpr += '<w:b/>' }
        if ($rpr) { $rpr = "<w:rPr>$rpr</w:rPr>" }
        [void]$sb.Append("<w:r>$rpr<w:t xml:space=`"preserve`">$(ConvertTo-XmlText $t)</w:t></w:r>")
    }
    return $sb.ToString()
}

function New-Paragraph([string]$Runs, [string]$Style, [int]$NumId = 0, [string]$Justify) {
    $ppr = ''
    if ($Style) { $ppr += "<w:pStyle w:val=`"$Style`"/>" }
    if ($NumId -gt 0) { $ppr += "<w:numPr><w:ilvl w:val=`"0`"/><w:numId w:val=`"$NumId`"/></w:numPr>" }
    if ($Justify) { $ppr += "<w:jc w:val=`"$Justify`"/>" }
    if ($ppr) { $ppr = "<w:pPr>$ppr</w:pPr>" }
    return "<w:p>$ppr$Runs</w:p>"
}

function New-Table($Rows) {
    $cols = ($Rows | ForEach-Object { $_.Count } | Measure-Object -Maximum).Maximum
    $cw = [int][Math]::Floor($tableWidth / $cols)
    $sb = New-Object System.Text.StringBuilder
    [void]$sb.Append("<w:tbl><w:tblPr><w:tblStyle w:val=`"TableGrid`"/><w:tblW w:w=`"$tableWidth`" w:type=`"dxa`"/><w:tblLook w:val=`"04A0`" w:firstRow=`"1`" w:lastRow=`"0`" w:firstColumn=`"1`" w:lastColumn=`"0`" w:noHBand=`"0`" w:noVBand=`"1`"/></w:tblPr><w:tblGrid>")
    for ($c = 0; $c -lt $cols; $c++) { [void]$sb.Append("<w:gridCol w:w=`"$cw`"/>") }
    [void]$sb.Append('</w:tblGrid>')
    for ($r = 0; $r -lt $Rows.Count; $r++) {
        $isHeader = ($r -eq 0)
        [void]$sb.Append('<w:tr>')
        if ($isHeader) { [void]$sb.Append('<w:trPr><w:tblHeader/></w:trPr>') }
        for ($c = 0; $c -lt $cols; $c++) {
            $cell = ''
            if ($c -lt $Rows[$r].Count) { $cell = $Rows[$r][$c] }
            $shd = ''
            if ($isHeader) { $shd = '<w:shd w:val="clear" w:color="auto" w:fill="D9E2F3"/>' }
            $runs = ConvertTo-Runs $cell -Bold:$isHeader
            [void]$sb.Append("<w:tc><w:tcPr><w:tcW w:w=`"$cw`" w:type=`"dxa`"/>$shd</w:tcPr><w:p><w:pPr><w:spacing w:before=`"0`" w:after=`"0`"/></w:pPr>$runs</w:p></w:tc>")
        }
        [void]$sb.Append('</w:tr>')
    }
    [void]$sb.Append('</w:tbl>')
    return $sb.ToString()
}

function Get-PngSize([string]$Path) {
    $b = [IO.File]::ReadAllBytes($Path)
    if ($b.Length -lt 24 -or $b[1] -ne 0x50 -or $b[2] -ne 0x4E -or $b[3] -ne 0x47) { throw "Not a PNG file: $Path" }
    $w = ($b[16] -shl 24) -bor ($b[17] -shl 16) -bor ($b[18] -shl 8) -bor $b[19]
    $h = ($b[20] -shl 24) -bor ($b[21] -shl 16) -bor ($b[22] -shl 8) -bor $b[23]
    return @($w, $h)
}

function New-FlowDiagram([string]$Path) {
    Add-Type -AssemblyName System.Drawing
    $w = 900; $h = 420
    $bmp = New-Object System.Drawing.Bitmap $w, $h
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    try {
        $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
        $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
        $g.Clear([System.Drawing.Color]::White)
        $font  = New-Object System.Drawing.Font 'Segoe UI', 11
        $small = New-Object System.Drawing.Font 'Segoe UI', 9
        $ink   = [System.Drawing.Brushes]::Black
        $arrow = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(70, 70, 70)), 2
        $arrow.CustomEndCap = New-Object System.Drawing.Drawing2D.AdjustableArrowCap 5, 5
        $edge  = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(40, 70, 120)), 2
        $fill  = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(232, 240, 250))
        $centre = New-Object System.Drawing.StringFormat
        $centre.Alignment = [System.Drawing.StringAlignment]::Center
        $centre.LineAlignment = [System.Drawing.StringAlignment]::Center
        $boxes = @(
            @(30, 170, 150, 70, ('Client' + "`n" + '(app, portal)')),
            @(300, 170, 170, 70, 'Order Status API'),
            @(660, 30, 200, 60, 'OMS'),
            @(660, 180, 200, 60, 'Carrier Gateway'),
            @(660, 330, 200, 60, 'Payment Service')
        )
        foreach ($b in $boxes) {
            $g.FillRectangle($fill, $b[0], $b[1], $b[2], $b[3])
            $g.DrawRectangle($edge, $b[0], $b[1], $b[2], $b[3])
            $g.DrawString($b[4], $font, $ink, (New-Object System.Drawing.RectangleF $b[0], $b[1], $b[2], $b[3]), $centre)
        }
        $g.DrawLine($arrow, 180, 205, 298, 205)
        $g.DrawString('1. GET status', $small, $ink, 190, 182)
        $g.DrawLine($arrow, 470, 188, 658, 62)
        $g.DrawString('3. order header', $small, $ink, 520, 95)
        $g.DrawLine($arrow, 470, 205, 658, 210)
        $g.DrawString('4. if shipped', $small, $ink, 530, 188)
        $g.DrawLine($arrow, 470, 222, 658, 358)
        $g.DrawString('5. payment summary', $small, $ink, 500, 300)
        $bmp.Save($Path, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally {
        $g.Dispose(); $bmp.Dispose()
    }
}

# ---- Parse the Markdown into WordprocessingML ----
$lines = @(Get-Content -LiteralPath $Markdown -Encoding UTF8)
$body = New-Object System.Text.StringBuilder
$numDefs = New-Object System.Collections.Generic.List[string]
$images = New-Object System.Collections.Generic.List[object]
$pending = New-Object System.Collections.Generic.List[string]
$listKind = ''; $listNumId = 0
$title = ''

$i = 0
while ($i -lt $lines.Count) {
    $line = $lines[$i]
    $isBlock = ($line -match '^\s*$') -or ($line -match '^#{1,4}\s') -or ($line -match '^\|') -or ($line -match '^!\[') -or ($line -match '^- ') -or ($line -match '^\d+\.\s') -or ($line -match '^<!--')
    if ($isBlock -and $pending.Count) {
        [void]$body.Append((New-Paragraph (ConvertTo-Runs ($pending -join ' '))))
        $pending.Clear()
    }
    $isList = ($line -match '^- ') -or ($line -match '^\d+\.\s')
    if (-not $isList) { $listKind = '' }

    if ($line -match '^\s*$' -or $line -match '^<!--') {
        # blank line or comment: ends the current block
    }
    elseif ($line -match '^(#{1,4})\s+(.*)$') {
        $level = $Matches[1].Length; $text = $Matches[2].Trim()
        $style = @('Title', 'Heading1', 'Heading2', 'Heading3')[$level - 1]
        if ($level -eq 1 -and -not $title) { $title = $text }
        [void]$body.Append((New-Paragraph (ConvertTo-Runs $text) $style))
    }
    elseif ($line -match '^\|') {
        $rows = New-Object System.Collections.Generic.List[object]
        while ($i -lt $lines.Count -and $lines[$i] -match '^\|') {
            $row = $lines[$i].Trim()
            if ($row -notmatch '^\|[\s:|-]+\|$') {
                $cells = $row.Trim('|').Split('|') | ForEach-Object { $_.Trim() }
                $rows.Add(@($cells))
            }
            $i++
        }
        [void]$body.Append((New-Table $rows))
        [void]$body.Append((New-Paragraph ''))
        continue
    }
    elseif ($line -match '^!\[(.*?)\]\((.*?)\)') {
        $caption = $Matches[1]; $file = $Matches[2]
        $imgPath = Join-Path $baseDir $file
        if (-not (Test-Path -LiteralPath $imgPath)) {
            if ($file -eq 'order-status-flow.png') { New-FlowDiagram $imgPath } else { throw "Image not found: $imgPath" }
        }
        $size = Get-PngSize $imgPath
        $n = $images.Count + 1
        $rid = "rIdImg$n"
        $images.Add(@{ RelId = $rid; Path = $imgPath; Name = "image$n.png" })
        $cx = [long](6.0 * $emuPerInch)
        $cy = [long]($cx * $size[1] / $size[0])
        $desc = ConvertTo-XmlText $caption
        $drawing = "<w:r><w:drawing><wp:inline distT=`"0`" distB=`"0`" distL=`"0`" distR=`"0`"><wp:extent cx=`"$cx`" cy=`"$cy`"/><wp:docPr id=`"$n`" name=`"Picture $n`" descr=`"$desc`"/><a:graphic><a:graphicData uri=`"$nsPic`"><pic:pic><pic:nvPicPr><pic:cNvPr id=`"$n`" name=`"image$n.png`"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed=`"$rid`"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=`"0`" y=`"0`"/><a:ext cx=`"$cx`" cy=`"$cy`"/></a:xfrm><a:prstGeom prst=`"rect`"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>"
        [void]$body.Append((New-Paragraph $drawing '' 0 'center'))
        [void]$body.Append((New-Paragraph (ConvertTo-Runs $caption) 'Caption' 0 'center'))
    }
    elseif ($isList) {
        if ($line -match '^- (.*)$') { $kind = 'bullet'; $text = $Matches[1] }
        else { $null = $line -match '^\d+\.\s+(.*)$'; $kind = 'decimal'; $text = $Matches[1] }
        if ($kind -ne $listKind) {
            $listKind = $kind
            $listNumId = $numDefs.Count + 1
            $abstract = 0
            if ($kind -eq 'decimal') { $abstract = 1 }
            $numDefs.Add("<w:num w:numId=`"$listNumId`"><w:abstractNumId w:val=`"$abstract`"/><w:lvlOverride w:ilvl=`"0`"><w:startOverride w:val=`"1`"/></w:lvlOverride></w:num>")
        }
        [void]$body.Append((New-Paragraph (ConvertTo-Runs $text.Trim()) 'ListParagraph' $listNumId))
    }
    else {
        $pending.Add($line.Trim())
    }
    $i++
}
if ($pending.Count) { [void]$body.Append((New-Paragraph (ConvertTo-Runs ($pending -join ' ')))) }

# ---- Package parts ----
$documentXml = "<?xml version=`"1.0`" encoding=`"UTF-8`" standalone=`"yes`"?><w:document xmlns:w=`"$nsW`" xmlns:r=`"$nsR`" xmlns:wp=`"$nsWp`" xmlns:a=`"$nsA`" xmlns:pic=`"$nsPic`"><w:body>$($body.ToString())<w:sectPr><w:pgSz w:w=`"11906`" w:h=`"16838`"/><w:pgMar w:top=`"1440`" w:right=`"1440`" w:bottom=`"1440`" w:left=`"1440`" w:header=`"708`" w:footer=`"708`" w:gutter=`"0`"/></w:sectPr></w:body></w:document>"

$bullet = [string][char]0x2022
$numberingXml = "<?xml version=`"1.0`" encoding=`"UTF-8`" standalone=`"yes`"?><w:numbering xmlns:w=`"$nsW`">" +
    "<w:abstractNum w:abstractNumId=`"0`"><w:multiLevelType w:val=`"hybridMultilevel`"/><w:lvl w:ilvl=`"0`"><w:start w:val=`"1`"/><w:numFmt w:val=`"bullet`"/><w:lvlText w:val=`"$bullet`"/><w:lvlJc w:val=`"left`"/><w:pPr><w:ind w:left=`"720`" w:hanging=`"360`"/></w:pPr></w:lvl></w:abstractNum>" +
    "<w:abstractNum w:abstractNumId=`"1`"><w:multiLevelType w:val=`"hybridMultilevel`"/><w:lvl w:ilvl=`"0`"><w:start w:val=`"1`"/><w:numFmt w:val=`"decimal`"/><w:lvlText w:val=`"%1.`"/><w:lvlJc w:val=`"left`"/><w:pPr><w:ind w:left=`"720`" w:hanging=`"360`"/></w:pPr></w:lvl></w:abstractNum>" +
    ($numDefs -join '') + '</w:numbering>'

$border = 'w:val="single" w:sz="4" w:space="0" w:color="A6A6A6"'
$stylesXml = "<?xml version=`"1.0`" encoding=`"UTF-8`" standalone=`"yes`"?><w:styles xmlns:w=`"$nsW`">" +
    '<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:eastAsia="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="en-GB"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="264" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>' +
    '<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style>' +
    '<w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:spacing w:after="240"/></w:pPr><w:rPr><w:color w:val="1F3864"/><w:sz w:val="40"/><w:szCs w:val="40"/></w:rPr></w:style>' +
    '<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="360" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:color w:val="2F5496"/><w:sz w:val="32"/><w:szCs w:val="32"/></w:rPr></w:style>' +
    '<w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="240" w:after="80"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:color w:val="2F5496"/><w:sz w:val="26"/><w:szCs w:val="26"/></w:rPr></w:style>' +
    '<w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="200" w:after="60"/><w:outlineLvl w:val="2"/></w:pPr><w:rPr><w:b/><w:color w:val="1F3763"/><w:sz w:val="24"/><w:szCs w:val="24"/></w:rPr></w:style>' +
    '<w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/><w:basedOn w:val="Normal"/><w:qFormat/><w:pPr><w:ind w:left="720"/><w:contextualSpacing/></w:pPr></w:style>' +
    '<w:style w:type="paragraph" w:styleId="Caption"><w:name w:val="caption"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:rPr><w:i/><w:color w:val="44546A"/><w:sz w:val="18"/><w:szCs w:val="18"/></w:rPr></w:style>' +
    '<w:style w:type="table" w:default="1" w:styleId="TableNormal"><w:name w:val="Normal Table"/><w:tblPr><w:tblInd w:w="0" w:type="dxa"/><w:tblCellMar><w:top w:w="0" w:type="dxa"/><w:left w:w="108" w:type="dxa"/><w:bottom w:w="0" w:type="dxa"/><w:right w:w="108" w:type="dxa"/></w:tblCellMar></w:tblPr></w:style>' +
    "<w:style w:type=`"table`" w:styleId=`"TableGrid`"><w:name w:val=`"Table Grid`"/><w:basedOn w:val=`"TableNormal`"/><w:tblPr><w:tblBorders><w:top $border/><w:left $border/><w:bottom $border/><w:right $border/><w:insideH $border/><w:insideV $border/></w:tblBorders></w:tblPr></w:style>" +
    '</w:styles>'

$imageRels = ($images | ForEach-Object { "<Relationship Id=`"$($_.RelId)`" Type=`"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image`" Target=`"media/$($_.Name)`"/>" }) -join ''
$documentRels = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
    '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>' +
    '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/>' +
    $imageRels + '</Relationships>'

$rootRels = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
    '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>' +
    '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>' +
    '</Relationships>'

$contentTypes = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' +
    '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>' +
    '<Default Extension="xml" ContentType="application/xml"/>' +
    '<Default Extension="png" ContentType="image/png"/>' +
    '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>' +
    '<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>' +
    '<Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/>' +
    '<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>' +
    '</Types>'

$coreXml = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">' +
    "<dc:title>$(ConvertTo-XmlText $title)</dc:title><dc:creator>Sample fixture</dc:creator><dcterms:created xsi:type=`"dcterms:W3CDTF`">2026-12-01T00:00:00Z</dcterms:created></cp:coreProperties>"

# ---- Write the zip package ----
if (Test-Path -LiteralPath $OutFile) { Remove-Item -LiteralPath $OutFile -Force }
$stream = [IO.File]::Open($OutFile, [IO.FileMode]::CreateNew)
$zip = New-Object System.IO.Compression.ZipArchive -ArgumentList $stream, ([System.IO.Compression.ZipArchiveMode]::Create)
try {
    $parts = [ordered]@{
        '[Content_Types].xml'          = $contentTypes
        '_rels/.rels'                  = $rootRels
        'docProps/core.xml'            = $coreXml
        'word/document.xml'            = $documentXml
        'word/styles.xml'              = $stylesXml
        'word/numbering.xml'           = $numberingXml
        'word/_rels/document.xml.rels' = $documentRels
    }
    foreach ($name in $parts.Keys) {
        $entry = $zip.CreateEntry($name, [System.IO.Compression.CompressionLevel]::Optimal)
        $s = $entry.Open()
        try { $bytes = $utf8.GetBytes($parts[$name]); $s.Write($bytes, 0, $bytes.Length) } finally { $s.Dispose() }
    }
    foreach ($img in $images) {
        $entry = $zip.CreateEntry("word/media/$($img.Name)", [System.IO.Compression.CompressionLevel]::Optimal)
        $s = $entry.Open()
        try { $bytes = [IO.File]::ReadAllBytes($img.Path); $s.Write($bytes, 0, $bytes.Length) } finally { $s.Dispose() }
    }
} finally {
    $zip.Dispose(); $stream.Dispose()
}
Write-Host "Wrote $OutFile ($($images.Count) image(s), $($numDefs.Count) list(s))"
