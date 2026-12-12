<#
.SYNOPSIS
  Draws the flow diagram of the sample Return Request API design (docs/sample-design-2/return-flow.png).

.DESCRIPTION
  Test-fixture helper for the second sample design. Not part of the framework.
  Uses only System.Drawing, so it needs no other tools. The file is ASCII-only on purpose:
  Windows PowerShell 5.1 reads BOM-less scripts in the ANSI code page.

.EXAMPLE
  powershell -NoProfile -File scripts\New-ReturnFlowDiagram.ps1
#>
[CmdletBinding()]
param(
    [string]$Path
)

$ErrorActionPreference = 'Stop'
# Windows PowerShell 5.1 leaves $PSScriptRoot empty in parameter defaults, so resolve it here.
if (-not $Path) {
    $Path = Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) '..\docs\sample-design-2\return-flow.png'
}
$dir = Split-Path -Parent $Path
if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
$Path = Join-Path (Resolve-Path -LiteralPath $dir).Path (Split-Path -Leaf $Path)

Add-Type -AssemblyName System.Drawing

$w = 960; $h = 460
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
    $back  = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(120, 120, 120)), 2
    $back.DashStyle = [System.Drawing.Drawing2D.DashStyle]::Dash
    $back.CustomEndCap = New-Object System.Drawing.Drawing2D.AdjustableArrowCap 5, 5
    $edge  = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(40, 70, 120)), 2
    $fill  = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(232, 240, 250))
    $note  = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(250, 244, 228))
    $noteEdge = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(150, 120, 60)), 1

    $centre = New-Object System.Drawing.StringFormat
    $centre.Alignment = [System.Drawing.StringAlignment]::Center
    $centre.LineAlignment = [System.Drawing.StringAlignment]::Center

    # x, y, width, height, text
    $boxes = @(
        @(25, 190, 150, 70, ('Client' + "`n" + '(app, portal)')),
        @(290, 150, 190, 150, 'Return Request API'),
        @(690, 25, 230, 70, 'Order Hub'),
        @(690, 185, 230, 80, ('Warehouse' + "`n" + 'Returns Service')),
        @(690, 355, 230, 70, 'Refund Service')
    )
    foreach ($b in $boxes) {
        $g.FillRectangle($fill, $b[0], $b[1], $b[2], $b[3])
        $g.DrawRectangle($edge, $b[0], $b[1], $b[2], $b[3])
        $textH = $b[3]; if ($b[3] -gt 100) { $textH = 40 }
        $rect = New-Object System.Drawing.RectangleF ([single]$b[0]), ([single]$b[1]), ([single]$b[2]), ([single]$textH)
        $g.DrawString($b[4], $font, $ink, $rect, $centre)
    }

    # Steps done inside the API
    $g.FillRectangle($note, 300, 195, 170, 95)
    $g.DrawRectangle($noteEdge, 300, 195, 170, 95)
    $inner = New-Object System.Drawing.RectangleF 300, 195, 170, 95
    $g.DrawString(('2. check token' + "`n" + '4-5. check lines' + "`n" + '6. compute refund' + "`n" + '9. log'), $small, $ink, $inner, $centre)

    # Request and response between client and API
    $g.DrawLine($arrow, 175, 215, 288, 215)
    $g.DrawString('1. POST /v1/returns', $small, $ink, 160, 192)
    $g.DrawLine($back, 288, 245, 175, 245)
    $g.DrawString('10. 201 Created', $small, $ink, 185, 250)

    # Calls to the three systems
    $g.DrawLine($arrow, 480, 180, 688, 62)
    $g.DrawString('3. GET order and lines', $small, $ink, 520, 95)
    $g.DrawLine($arrow, 480, 225, 688, 225)
    $g.DrawString('7. POST return authorisation', $small, $ink, 500, 202)
    $g.DrawLine($arrow, 480, 270, 688, 392)
    $g.DrawString('8. POST refund request', $small, $ink, 520, 335)

    $bmp.Save($Path, [System.Drawing.Imaging.ImageFormat]::Png)
} finally {
    $g.Dispose(); $bmp.Dispose()
}
Write-Host "Wrote $Path"
