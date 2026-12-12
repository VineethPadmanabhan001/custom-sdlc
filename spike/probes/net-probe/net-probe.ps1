# net-probe.ps1  (spike check 16, the PowerShell 5.1 fallback)
#
# Fetches the same targets as NetProbe.java, with Invoke-WebRequest and the signed-in Windows user's
# credentials. This is the design fallback if Java cannot pass the corporate proxy.
# GET only. No query strings. Same report format as NetProbe.java.
#
# Run from this folder:
#   powershell.exe -NoProfile -File .\net-probe.ps1
#   (Do not bypass the execution policy. If it refuses this script, record that.)
#   (optional)  -Targets .\targets.txt  -Out .\out
#
# Writes out\net-probe-ps.txt (full detail) and out\net-probe-ps.tsv (one line per try).
# Windows PowerShell 5.1 only. ASCII only.

param(
    [string]$Targets = '.\targets.txt',
    [string]$Out = '.\out'
)

$ErrorActionPreference = 'Continue'
$UA = 'net-probe/1.0'
$MaxRedirects = 5
$Report = New-Object System.Text.StringBuilder
$Tsv = New-Object System.Text.StringBuilder
[void]$Tsv.Append("tag`tmethod`tstatus`tbytes`ttext_chars`tverdict`tfinal_url`ttarget`n")

function Say([string]$line, [bool]$console = $true) {
    [void]$Report.AppendLine($line)
    if ($console) { Write-Host $line }
}

function Html-ToText([string]$html) {
    $s = $html
    $s = [regex]::Replace($s, '(?is)<!--.*?-->', ' ')
    $s = [regex]::Replace($s, '(?is)<(script|style|noscript|svg|head)\b.*?</\1>', ' ')
    $s = [regex]::Replace($s, '(?s)<[^>]*>', ' ')
    $s = $s.Replace('&nbsp;', ' ').Replace('&amp;', '&').Replace('&lt;', '<').Replace('&gt;', '>')
    $s = $s.Replace('&quot;', '"').Replace('&#39;', "'").Replace('&#x27;', "'")
    return ([regex]::Replace($s, '\s+', ' ')).Trim()
}

function Get-Hint([string]$err) {
    if ($err -match 'trust relationship|SSL|TLS|certificate') { return 'Hint: the certificate is not trusted, or TLS failed. Custom CA? See README.' }
    if ($err -match '407') { return 'Hint: the proxy asked for a sign-in.' }
    if ($err -match 'remote name could not be resolved') { return 'Hint: the name did not resolve. Is the proxy in use?' }
    if ($err -match 'timed out|timeout') { return 'Hint: no answer in time.' }
    return ''
}

# --- Set-up: TLS 1.2, and give the system proxy the signed-in user's credentials.
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$sysProxy = [System.Net.WebRequest]::DefaultWebProxy
if ($sysProxy -ne $null) {
    $sysProxy.Credentials = [System.Net.CredentialCache]::DefaultNetworkCredentials
}

Say 'net-probe, check 16 (PowerShell 5.1)'
Say ('Started: ' + (Get-Date -Format 's'))
Say ''
Say 'ENVIRONMENT'
Say ('  PowerShell: ' + $PSVersionTable.PSVersion.ToString())
Say ('  env HTTP_PROXY = ' + $(if ($env:HTTP_PROXY) { $env:HTTP_PROXY } else { '(not set)' }))
Say ('  env HTTPS_PROXY = ' + $(if ($env:HTTPS_PROXY) { $env:HTTPS_PROXY } else { '(not set)' }))
Say ('  env NO_PROXY = ' + $(if ($env:NO_PROXY) { $env:NO_PROXY } else { '(not set)' }))
Say '  WinHTTP proxy (netsh winhttp show proxy):'
try { (& netsh winhttp show proxy) | ForEach-Object { Say ('    ' + $_) } } catch { Say ('    (could not run netsh: ' + $_.Exception.Message + ')') }
try {
    $ie = Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' -ErrorAction Stop
    Say ('  Windows user proxy: ProxyEnable=' + $ie.ProxyEnable + ' ProxyServer=' + $ie.ProxyServer + ' AutoConfigURL=' + $ie.AutoConfigURL + ' AutoDetect=' + $ie.AutoDetect)
} catch { Say '  (could not read the Windows user proxy settings)' }

if (-not (Test-Path $Targets)) { Say ('Targets file not found: ' + $Targets); exit 4 }

# Read targets. Each line: <URL> <tag>
$list = @()
foreach ($line in (Get-Content -Path $Targets)) {
    $s = $line.Trim()
    if ($s.Length -eq 0 -or $s.StartsWith('#')) { continue }
    $parts = $s -split '\s+', 2
    $tag = ''
    if ($parts.Count -gt 1) { $tag = $parts[1].Trim() }
    $list += ,@($parts[0], $tag)
}
# A redirect is followed only to a host that is in the targets file.
$allowedHosts = @{}
foreach ($t in $list) {
    try { $allowedHosts[([Uri]$t[0]).Host.ToLower()] = $true } catch { Say ('Bad URL in targets file: ' + $t[0]) }
}
Say ''
Say ('Targets read: ' + $list.Count)
Say ('Redirects are followed only to these hosts: ' + $allowedHosts.Count + ' hosts from the targets file.')

foreach ($t in $list) {
    $url = $t[0]
    $tag = $t[1]
    if ($url -like '*FILL-IN*') {
        Say ''
        Say ('SKIPPED (placeholder not filled in): ' + $url + '  [' + $tag + ']')
        continue
    }
    if ($url.Contains('?') -or $url.Contains('#')) {
        Say ''
        Say ('SKIPPED (no query strings or fragments allowed): ' + $url)
        continue
    }

    $status = -1; $finalUrl = ''; $ctype = ''; $bytes = 0; $textChars = 0; $text = ''; $err = ''
    $hops = @()
    $proxyInfo = ''
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        $proxyUri = $sysProxy.GetProxy([Uri]$url)
        if ($proxyUri -ne $null -and $proxyUri.AbsoluteUri -ne ([Uri]$url).AbsoluteUri) { $proxyInfo = $proxyUri.AbsoluteUri } else { $proxyInfo = 'DIRECT' }
    } catch { $proxyInfo = '(could not ask the proxy: ' + $_.Exception.Message + ')' }

    $cur = $url
    for ($hop = 0; $hop -le $MaxRedirects; $hop++) {
        $resp = $null
        try {
            # -MaximumRedirection 0 so each redirect is seen and recorded. A 3xx then raises an error; handled below.
            $resp = Invoke-WebRequest -Uri $cur -Method Get -UseDefaultCredentials -UseBasicParsing `
                -MaximumRedirection 0 -TimeoutSec 30 -UserAgent $UA -ErrorAction Stop
        } catch {
            $ex = $_.Exception
            $r = $null
            if ($ex.Response) { $r = $ex.Response }
            if ($r -ne $null) {
                $code = [int]$r.StatusCode
                if ($code -ge 300 -and $code -lt 400 -and $r.Headers['Location']) {
                    $hops += ('' + $code + ' ' + $cur)
                    $next = (New-Object System.Uri((New-Object System.Uri($cur)), $r.Headers['Location'])).AbsoluteUri
                    $nextHost = ([Uri]$next).Host.ToLower()
                    $cur = $next
                    if (-not $allowedHosts.ContainsKey($nextHost)) {
                        $err = 'Redirect to ' + $next + ' was NOT followed: that host is not in targets.txt.'
                        break
                    }
                    if ($hop -eq $MaxRedirects) { $err = 'Too many redirects (more than ' + $MaxRedirects + ')' }
                    continue
                }
                # An HTTP error status (403, 404, 407 ...): keep the status, no body.
                $status = $code
                $finalUrl = $cur
                $ctype = '' + $r.ContentType
                break
            }
            $err = $ex.GetType().FullName + ': ' + $ex.Message
            if ($ex.InnerException) { $err += "`n  inner: " + $ex.InnerException.GetType().FullName + ': ' + $ex.InnerException.Message }
            break
        }
        if ($resp -ne $null) {
            $status = [int]$resp.StatusCode
            $finalUrl = $cur
            $ctype = '' + $resp.Headers['Content-Type']
            $raw = $resp.RawContentLength
            if ($raw -ge 0) { $bytes = [long]$raw } else { $bytes = 0 }
            $textual = ($ctype -eq '') -or ($ctype -match 'text/|html|xml|json')
            if ($textual -and $resp.Content -is [string]) {
                if ($bytes -le 0) { $bytes = [System.Text.Encoding]::UTF8.GetByteCount($resp.Content) }
                if ($ctype -match 'html' -or $ctype -eq '') { $vis = Html-ToText $resp.Content } else { $vis = ([regex]::Replace($resp.Content, '\s+', ' ')).Trim() }
                $textChars = $vis.Length
                $text = $vis.Substring(0, [Math]::Min(200, $vis.Length))
            } else {
                $text = '(not text: ' + $ctype + ')'
            }
            break
        }
    }
    $sw.Stop()

    # Verdict
    $mirror = $tag.StartsWith('maven')
    if ($err -ne '') { $verdict = 'FAIL (error). ' + (Get-Hint $err) }
    elseif ($status -eq 407) { $verdict = 'FAIL (HTTP 407: the proxy wants a sign-in this way of fetching did not give)' }
    elseif ($status -ge 200 -and $status -lt 300) {
        if ($mirror) { $verdict = 'OK (reached the mirror)' }
        elseif ($textChars -ge 200) { $verdict = 'OK' }
        else { $verdict = 'LOW-TEXT (reached, but fewer than 200 readable characters; page may be built by script)' }
    }
    else { $verdict = 'FAIL (HTTP ' + $status + ')' }
    $short = ($verdict -split '\.')[0]

    $statusText = '(none)'
    if ($status -ge 0) { $statusText = '' + $status }
    $hopText = 'none'
    if ($hops.Count -gt 0) { $hopText = $hops -join '  ->  ' }

    Write-Host ($url.PadRight(60).Substring(0, 60) + ' ' + $statusText.PadRight(6) + ' ' + $short)
    Say '' $false
    Say ('TARGET       ' + $url) $false
    Say ('TAG          ' + $tag) $false
    Say 'METHOD       Invoke-WebRequest' $false
    Say ('PROXY        ' + $proxyInfo) $false
    Say ('STATUS       ' + $statusText) $false
    Say ('FINAL_URL    ' + $finalUrl) $false
    Say ('REDIRECTS    ' + $hopText) $false
    Say ('CONTENT_TYPE ' + $ctype) $false
    Say ('BYTES        ' + $bytes) $false
    Say ('TEXT_CHARS   ' + $textChars) $false
    Say ('TEXT_200     ' + $text) $false
    Say ('ELAPSED_MS   ' + $sw.ElapsedMilliseconds) $false
    if ($err -ne '') {
        Say 'ERROR' $false
        foreach ($l in ($err -split "`r?`n")) { Say ('    ' + $l) $false }
    }
    Say ('VERDICT      ' + $verdict) $false
    [void]$Tsv.Append($tag + "`t" + 'Invoke-WebRequest' + "`t" + $status + "`t" + $bytes + "`t" + $textChars + "`t" + $short + "`t" + $finalUrl + "`t" + $url + "`n")
    Start-Sleep -Milliseconds 200
}

Say ''
Say 'SUMMARY (one line per try; full detail above)'
foreach ($l in ($Tsv.ToString() -split "`n")) { if ($l) { Say ('  ' + $l) } }

New-Item -ItemType Directory -Force -Path $Out | Out-Null
[System.IO.File]::WriteAllText((Join-Path (Resolve-Path $Out).Path 'net-probe-ps.txt'), $Report.ToString(), (New-Object System.Text.UTF8Encoding($false)))
[System.IO.File]::WriteAllText((Join-Path (Resolve-Path $Out).Path 'net-probe-ps.tsv'), $Tsv.ToString(), (New-Object System.Text.UTF8Encoding($false)))
Write-Host ''
Write-Host ('Wrote ' + (Join-Path (Resolve-Path $Out).Path 'net-probe-ps.txt'))
Write-Host ('Wrote ' + (Join-Path (Resolve-Path $Out).Path 'net-probe-ps.tsv'))
