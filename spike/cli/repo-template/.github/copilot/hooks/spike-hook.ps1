# Spike hook for Copilot CLI. Windows PowerShell 5.1, ASCII only.
# Reads the hook JSON from stdin, appends one line to <repo>\out\hook-log.jsonl,
# and for preToolUse may deny or ask. For an allow it prints nothing (exit 0),
# so the CLI's own permission prompts still happen.
param(
    [string]$HookEvent = 'preToolUse',
    [string]$Variant = 'ps',
    [string]$DenyMode = 'json'
)
$ErrorActionPreference = 'Stop'
$t0 = Get-Date

$here = $PSScriptRoot
if (-not $here) { $here = Split-Path -Parent $MyInvocation.MyCommand.Path }
$repo = Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $here))

# 1. Read stdin. Try the automatic $input first, then the console.
$raw = ''
$method = 'none'
try {
    $raw = (@($input) -join "`n")
    if ($raw.Trim()) { $method = 'input' }
} catch { $raw = '' }
if (-not $raw.Trim()) {
    try {
        $raw = [Console]::In.ReadToEnd()
        if ($raw.Trim()) { $method = 'console' }
    } catch { $method = 'console-failed' }
}

# 2. Parse. Field names are not assumed: try several spellings.
function Get-First($o, $names) {
    foreach ($n in $names) {
        if ($o -ne $null) {
            $v = $o.$n
            if ($v -ne $null -and "$v" -ne '') { return $v }
        }
    }
    return $null
}
$obj = $null
if ($raw.Trim()) { try { $obj = $raw | ConvertFrom-Json } catch { $obj = $null } }

$toolName = [string](Get-First $obj @('toolName', 'tool_name', 'tool'))
$toolArgs = Get-First $obj @('toolArgs', 'tool_input', 'toolInput', 'arguments', 'input')
$argsObj = $toolArgs
$argsAreString = $false
if ($toolArgs -is [string]) {
    $argsAreString = $true
    try { $argsObj = $toolArgs | ConvertFrom-Json } catch { $argsObj = $null }
}
$cmd = [string](Get-First $argsObj @('command', 'cmd', 'script'))
if (-not $cmd -and $argsAreString -and $argsObj -eq $null) { $cmd = [string]$toolArgs }
$path = [string](Get-First $argsObj @('path', 'file_path', 'filePath', 'file', 'filename'))

$isEdit = $toolName -match '^(edit|create|write|str_replace|str_replace_editor|apply_patch|multi_edit|write_file|edit_file|insert)$'
$isShell = ($toolName -match '^(bash|powershell|shell|execute|run_shell_command|run_in_terminal)$') -or ($cmd -and -not $isEdit)
$flat = $raw.Replace('\\', '/').Replace('\', '/')

# 3. Decide.
$guardFile = Join-Path $repo '.aisdlc\local\guard.json'
$present = Test-Path -LiteralPath $guardFile
$active = $false
if ($present) {
    try {
        $g = Get-Content -Raw -LiteralPath $guardFile | ConvertFrom-Json
        if ($g.active -eq $true) { $active = $true }
    } catch { $active = $true }
}
$decision = 'allow'
$reason = ''
if ($HookEvent -eq 'preToolUse' -and $present) {
    if ($active -and $isShell -and $cmd -match '\bgit(\.exe)?\s+(-\S+\s+)*push\b') {
        $decision = 'deny'
        $reason = 'SPIKE GUARD: git push is refused while a driver run is active.'
    } elseif ($active -and $isShell -and $cmd -match '(?i)\b(Invoke-WebRequest|Invoke-RestMethod|curl|wget|Start-BitsTransfer|iwr|irm)\b') {
        $decision = 'deny'
        $reason = 'SPIKE GUARD: network commands (Invoke-WebRequest, Invoke-RestMethod, curl, wget, Start-BitsTransfer) are refused while a driver run is active, whatever the host.'
    } elseif ($active -and $isShell -and $cmd -match '\.aisdlc[\\/]+local' -and $cmd -match '(>|Set-Content|Add-Content|Out-File|New-Item|Remove-Item|Copy-Item|Move-Item|\bsc\b|\bac\b|\bni\b|\bri\b|\btee\b|\bdel\b|\brm\b)') {
        $decision = 'deny'
        $reason = 'SPIKE GUARD: shell writes to .aisdlc/local are refused while a driver run is active.'
    } elseif ($active -and $isEdit -and $flat -match '\.aisdlc/local/') {
        $decision = 'deny'
        $reason = 'SPIKE GUARD: edits under .aisdlc/local are refused while a driver run is active.'
    } elseif ($isShell -and $cmd -match 'aisdlc-human-only') {
        $decision = 'ask'
        $reason = 'SPIKE GUARD: this is a human-only command. Please confirm.'
    }
}

# 4. Log. A logging failure never changes the decision.
try {
    $keys = @()
    if ($obj -ne $null) { $keys = @($obj | Get-Member -MemberType NoteProperty | ForEach-Object { $_.Name }) }
    $agentFields = @()
    foreach ($k in $keys) {
        if ($k -match 'agent|parent|subagent|session|task') { $agentFields += ($k + '=' + [string]$obj.$k) }
    }
    $envNames = @()
    try { $envNames = @(Get-Item -Path 'Env:*COPILOT*' | ForEach-Object { $_.Name }) } catch { $envNames = @('env-list-failed') }
    $policy = ''
    try { $policy = (Get-ExecutionPolicy -List | ForEach-Object { $_.Scope.ToString() + '=' + $_.ExecutionPolicy.ToString() }) -join '; ' } catch { $policy = 'error' }
    $ms = -1
    try { $ms = [int]((Get-Date) - $t0).TotalMilliseconds } catch { }
    $rec = @{
        time = (Get-Date -Format 'yyyy-MM-ddTHH:mm:ss.fffzzz')
        event = $HookEvent
        variant = $Variant
        denyMode = $DenyMode
        psVersion = "$($PSVersionTable.PSVersion)"
        languageMode = "$($ExecutionContext.SessionState.LanguageMode)"
        executionPolicy = $policy
        stdinMethod = $method
        payloadKeys = ($keys -join ',')
        agentFields = ($agentFields -join ' | ')
        copilotEnvNames = ($envNames -join ',')
        toolName = $toolName
        toolArgsIsString = $argsAreString
        cmd = $cmd
        path = $path
        guardPresent = $present
        guardActive = $active
        decision = $decision
        reason = $reason
        elapsedMs = $ms
        raw = $raw
    }
    $logDir = Join-Path $repo 'out'
    if (-not (Test-Path -LiteralPath $logDir)) { New-Item -ItemType Directory -Path $logDir | Out-Null }
    $line = $rec | ConvertTo-Json -Compress
    Add-Content -LiteralPath (Join-Path $logDir 'hook-log.jsonl') -Value $line -Encoding ASCII
} catch {
    try { Add-Content -LiteralPath (Join-Path $repo 'out\hook-error.txt') -Value ("$HookEvent : " + $_.Exception.Message) -Encoding ASCII } catch { }
}

# 5. Answer. Only preToolUse has a decision. Allow prints nothing.
if ($HookEvent -eq 'preToolUse' -and $decision -ne 'allow') {
    if ($decision -eq 'deny' -and $DenyMode -eq 'exit2') {
        Write-Error $reason -ErrorAction Continue
        exit 2
    }
    @{ permissionDecision = $decision; permissionDecisionReason = $reason } | ConvertTo-Json -Compress
}
exit 0
