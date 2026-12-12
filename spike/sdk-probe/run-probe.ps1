# Runs the Copilot Java SDK probe. Windows PowerShell 5.1, ASCII only.
#
# Modes (see README.md):
#   Fetch  Fetch the engine JAR from the Maven mirror into .\engine (mvn dependency:copy). Nothing else.
#   A      Engine JAR on the normal class path (Maven profile with-engine). Runs with java -cp.
#   B      The real UI shape: PropertiesLauncher, java -Dloader.path=<engine folder> -jar target\sdk-probe.jar.
#          The engine JAR is NOT inside the fat jar.
#   C      Unpacked engine: the JAR is unpacked to .\engine-unpacked and COPILOT_CLI_PATH points at a file in it
#          (copilot.exe if the JAR has one, else copilot-runtime.exe). Add -Connection stdio to spawn that file.
#   D      The developer's INSTALLED Copilot CLI: the SDK spawns the installed copilot.exe (found with Get-Command,
#          or -CliPath) over stdio. No engine JAR is used. Add -Sdk legacy to build against com.github:copilot-sdk-java.
#          Order of use: D with the current SDK, then D with -Sdk legacy, then A, B, C as the last fallback.
#
# Examples (run from the spike\sdk-probe folder):
#   .\run-probe.ps1 -Mode Fetch
#   .\run-probe.ps1 -Mode A -Repo C:\spike\repo-a -SkipPrompts      # no model calls, no credits
#   .\run-probe.ps1 -Mode B -Repo C:\spike\repo-a
#   .\run-probe.ps1 -Mode C -Repo C:\spike\repo-a
#   .\run-probe.ps1 -Mode D -Repo C:\spike\repo-a -SkipPrompts       # the installed CLI, current SDK, no credits
#   .\run-probe.ps1 -Mode D -Repo C:\spike\repo-a -Sdk legacy        # the installed CLI, legacy SDK
#   .\run-probe.ps1 -Mode B -Repo C:\spike\repo-a -ClearProxyVars    # a run without proxy and CA settings
#
# What this script changes: files under this folder (target, engine, engine-unpacked, out) and, for the
# life of the java process only, some environment variables. Nothing is installed.
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][ValidateSet('Fetch', 'A', 'B', 'C', 'D')][string]$Mode,
    [ValidateSet('current', 'legacy')][string]$Sdk = 'current',
    [string]$CliPath = '',
    [string]$Version = '',
    [string]$Repo = '',
    [string]$Skills = '..\cli\plugin\skills',
    [string]$Agents = '..\cli\plugin\agents',
    [string]$Instructions = '',
    [string]$PluginDir = '',
    [string]$EngineDir = 'engine',
    [string]$UnpackDir = 'engine-unpacked',
    [ValidateSet('inprocess', 'stdio')][string]$Connection = 'inprocess',
    [string]$ResumeId = '',
    [string]$Model = '',
    [string]$ProxyUrl = '',
    [string]$CaFile = '',
    [switch]$ClearProxyVars,
    [switch]$SkipPrompts,
    [switch]$NoControl,
    [switch]$ApproveAll,
    [switch]$NoBuild
)

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
if (-not $here) { $here = Split-Path -Parent $MyInvocation.MyCommand.Path }
Set-Location -LiteralPath $here

function Write-Step([string]$Text) {
    Write-Host ''
    Write-Host ('=== ' + $Text) -ForegroundColor Cyan
}

function Resolve-Here([string]$p) {
    if ([string]::IsNullOrEmpty($p)) { return '' }
    if ([System.IO.Path]::IsPathRooted($p)) { return [System.IO.Path]::GetFullPath($p) }
    return [System.IO.Path]::GetFullPath((Join-Path $here $p))
}

function Get-JavaMajor {
    $text = (& cmd.exe /c "java -version 2>&1") -join ' '
    if ($text -match 'version "(\d+)(\.(\d+))?') {
        $major = [int]$Matches[1]
        if ($major -eq 1 -and $Matches[3]) { $major = [int]$Matches[3] }
        return $major
    }
    return 0
}

function Get-PomVersion {
    $line = Select-String -LiteralPath (Join-Path $here 'pom.xml') -Pattern '<copilot\.version>([^<]+)</copilot\.version>' | Select-Object -First 1
    if (-not $line) { throw 'Could not read copilot.version from pom.xml.' }
    return $line.Matches[0].Groups[1].Value.Trim()
}

function Get-EngineJar([string]$dir) {
    if (-not (Test-Path -LiteralPath $dir)) { return $null }
    $jars = @(Get-ChildItem -LiteralPath $dir -Filter 'copilot-sdk-runtime-*-win32-x64.jar' -File)
    if ($jars.Count -eq 0) { return $null }
    if ($jars.Count -gt 1) {
        Write-Warning ('More than one engine JAR in ' + $dir + '. Keep only the one that matches copilot.version, or the SDK may pick the wrong one.')
    }
    return $jars[0]
}

function Invoke-Fetch {
    Write-Step 'Fetch the engine JAR from the Maven mirror'
    $ver = $Version
    if (-not $ver) { $ver = Get-PomVersion }
    $outDir = Resolve-Here $EngineDir
    New-Item -ItemType Directory -Force -Path $outDir | Out-Null
    $artifact = 'com.microsoft:copilot-sdk-runtime:' + $ver + ':jar:win32-x64'
    Write-Host ('mvn dependency:copy -Dartifact=' + $artifact + ' -DoutputDirectory=' + $outDir)
    & mvn -B dependency:copy ("-Dartifact=" + $artifact) ("-DoutputDirectory=" + $outDir) | Out-Host
    if ($LASTEXITCODE -ne 0) {
        throw ('mvn dependency:copy failed (exit ' + $LASTEXITCODE + '). If the log says "Could not find artifact", the mirror does not serve the engine JAR at version ' + $ver + ' with classifier win32-x64. Write that down: it is the answer to check 1, first bullet.')
    }
    $jar = Get-EngineJar $outDir
    if (-not $jar) { throw ('The copy reported success but no copilot-sdk-runtime-*-win32-x64.jar is in ' + $outDir) }
    $hash = (Get-FileHash -LiteralPath $jar.FullName -Algorithm SHA256).Hash
    Write-Host ('Engine JAR: ' + $jar.FullName)
    Write-Host ('Size: ' + $jar.Length + ' bytes. SHA-256: ' + $hash)
    return $jar
}

function Invoke-Unpack($jar) {
    Write-Step 'Unpack the engine JAR for mode C'
    $dest = Resolve-Here $UnpackDir
    $marker = Join-Path $dest '.unpacked-from.txt'
    $stamp = $jar.Name + ' ' + $jar.Length
    $needs = $true
    if ((Test-Path -LiteralPath $marker) -and ((Get-Content -LiteralPath $marker -Raw).Trim() -eq $stamp)) { $needs = $false }
    if ($needs) {
        if (Test-Path -LiteralPath $dest) { Remove-Item -LiteralPath $dest -Recurse -Force }
        New-Item -ItemType Directory -Force -Path $dest | Out-Null
        $tmpZip = Join-Path $dest 'engine-copy.zip'
        Copy-Item -LiteralPath $jar.FullName -Destination $tmpZip
        Write-Host ('Expanding to ' + $dest + ' (about 150 MB; this can take a minute)...')
        Expand-Archive -LiteralPath $tmpZip -DestinationPath $dest -Force
        Remove-Item -LiteralPath $tmpZip -Force
        Set-Content -LiteralPath $marker -Value $stamp -Encoding ASCII
    } else {
        Write-Host ('Already unpacked: ' + $dest)
    }
    # Engine 2.0.12 has no copilot.exe: its JAR holds copilot-runtime.exe, copilot-launcher.exe and runtime.node.
    # The SDK accepts any non-empty file with runtime.node beside it as COPILOT_CLI_PATH. Prefer copilot.exe if present,
    # else the copilot-runtime.exe wrapper (the one the SDK itself spawns for --connection stdio).
    $exe = @(Get-ChildItem -LiteralPath $dest -Recurse -Filter 'copilot.exe' -File)
    if ($exe.Count -eq 0) {
        Write-Host 'This engine JAR has no copilot.exe (normal for 2.0.12). Using copilot-runtime.exe instead.'
        $exe = @(Get-ChildItem -LiteralPath $dest -Recurse -Filter 'copilot-runtime.exe' -File)
    }
    if ($exe.Count -eq 0) {
        Write-Warning 'No copilot.exe or copilot-runtime.exe found in the unpacked JAR. Top of the tree:'
        Get-ChildItem -LiteralPath $dest -Recurse -File | Select-Object -First 30 | ForEach-Object { Write-Host ('  ' + $_.FullName) }
        throw 'Cannot set COPILOT_CLI_PATH: no usable executable in the engine JAR.'
    }
    $cli = $exe[0].FullName
    $node = Join-Path (Split-Path -Parent $cli) 'runtime.node'
    Write-Host ('copilot.exe : ' + $cli)
    Write-Host ('runtime.node: ' + $node + '  exists=' + (Test-Path -LiteralPath $node))
    if (-not (Test-Path -LiteralPath $node)) { throw 'runtime.node is not beside copilot.exe; the SDK would refuse COPILOT_CLI_PATH.' }
    Write-Host 'COPILOT_CLI_PATH must name that FILE (not its folder). runtime.node must sit in the same folder.'
    Write-Host 'The image team would unpack this folder into a protected location and point COPILOT_CLI_PATH at that copy.'
    return $cli
}

function Assert-JarWithoutEngine([string]$jarPath) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($jarPath)
    try {
        $bad = @($zip.Entries | Where-Object { $_.FullName -like '*copilot-sdk-runtime*' -or $_.FullName -like 'native/*/runtime.node' })
        if ($bad.Count -gt 0) {
            throw ('target\sdk-probe.jar contains the engine (' + $bad[0].FullName + '). Modes B and C need a jar without it. Run again without -NoBuild.')
        }
    } finally {
        $zip.Dispose()
    }
}

function Invoke-Mvn([string[]]$MvnArgs) {
    Write-Host ('mvn ' + ($MvnArgs -join ' '))
    & mvn @MvnArgs | Out-Host
    if ($LASTEXITCODE -ne 0) {
        throw ('mvn failed (exit ' + $LASTEXITCODE + '). Typical causes: the mirror is unreachable, the mirror does not serve copilot-sdk at this version (set -Version or copilot.version in pom.xml), or a method in SdkProbe.java does not exist in this SDK version (the compiler names it).')
    }
}

function Show-BlockEvents([datetime]$since) {
    Write-Step 'Application control events since the run started (best effort)'
    Write-Host 'Looking for Windows Defender Application Control (code integrity) and AppLocker block events that name runtime-cache, jna or copilot.'
    $logs = @(
        @{ Name = 'Microsoft-Windows-CodeIntegrity/Operational'; Ids = @(3033, 3034, 3076, 3077) },
        @{ Name = 'Microsoft-Windows-AppLocker/EXE and DLL'; Ids = @(8003, 8004) }
    )
    foreach ($l in $logs) {
        try {
            $ev = @(Get-WinEvent -FilterHashtable @{ LogName = $l.Name; StartTime = $since; Id = $l.Ids } -ErrorAction Stop |
                Where-Object { $_.Message -match 'runtime-cache|jna|copilot|runtime\.node' })
            if ($ev.Count -eq 0) {
                Write-Host ('  ' + $l.Name + ': no matching events')
            } else {
                Write-Host ('  ' + $l.Name + ': ' + $ev.Count + ' matching events. First ones:') -ForegroundColor Yellow
                $ev | Select-Object -First 5 | ForEach-Object {
                    $m = $_.Message -replace '\s+', ' '
                    if ($m.Length -gt 300) { $m = $m.Substring(0, 300) }
                    Write-Host ('    id ' + $_.Id + ' at ' + $_.TimeCreated + ': ' + $m)
                }
            }
        } catch {
            $msg = $_.Exception.Message
            if ($msg -match 'No events were found') {
                Write-Host ('  ' + $l.Name + ': no events at all in this period')
            } else {
                Write-Host ('  ' + $l.Name + ': cannot read (' + $msg + '). Ask the image team to look, or open Event Viewer.')
            }
        }
    }
}

function Get-InstalledCli {
    if ($CliPath) {
        $p = Resolve-Here $CliPath
        if (-not (Test-Path -LiteralPath $p)) { throw ('-CliPath not found: ' + $p) }
        return $p
    }
    $found = @(Get-Command copilot -All -ErrorAction SilentlyContinue | Where-Object { $_.Source })
    if ($found.Count -eq 0) { throw 'No "copilot" command on PATH. Pass -CliPath <full path to the installed copilot.exe>.' }
    foreach ($ext in @('.exe', '.cmd', '.bat', '.js')) {
        $hit = @($found | Where-Object { $_.Source.ToLower().EndsWith($ext) })
        if ($hit.Count -gt 0) {
            if ($ext -ne '.exe') {
                Write-Warning ('The installed CLI on PATH is ' + $hit[0].Source + ', not an .exe (probably an npm shim). The SDK starts the path directly, so it may not start. If it fails, pass -CliPath with the real copilot.exe, or with the .js file the shim runs.')
            }
            return $hit[0].Source
        }
    }
    throw ('copilot on PATH is ' + $found[0].Source + ', which is not an .exe, .cmd or .js file. Pass -CliPath <full path to copilot.exe>.')
}

# The jar and classes in target\ are built for one SDK flavour at a time. A marker says which one, so that
# -NoBuild cannot run the wrong SDK by accident.
function Test-NeedBuild([string]$flavor, [string]$artifact) {
    if (-not $NoBuild) { return $true }
    if (-not (Test-Path -LiteralPath $artifact)) { return $true }
    $marker = Join-Path $here 'target\built-flavor.txt'
    if (-not (Test-Path -LiteralPath $marker)) { return $true }
    return ((Get-Content -LiteralPath $marker -Raw).Trim() -ne $flavor)
}

function Set-BuiltFlavor([string]$flavor) {
    New-Item -ItemType Directory -Force -Path (Join-Path $here 'target') | Out-Null
    Set-Content -LiteralPath (Join-Path $here 'target\built-flavor.txt') -Value $flavor -Encoding ASCII
}

# ---------------------------------------------------------------- start
$javaMajor = Get-JavaMajor
if ($javaMajor -lt 17) { throw ('Java 17 or later is needed on PATH. Found major version ' + $javaMajor + '.') }
Write-Host ('Java major version: ' + $javaMajor)

if ($Mode -eq 'Fetch') {
    [void](Invoke-Fetch)
    Write-Host ''
    Write-Host 'Done. The mirror served the engine JAR. Next: .\run-probe.ps1 -Mode A -Repo <scratch repo>'
    exit 0
}

if (-not $Repo) { throw '-Repo <scratch repo folder> is required (the folder New-SpikeRepo.ps1 made; the session working directory).' }
$repoAbs = Resolve-Here $Repo
if (-not (Test-Path -LiteralPath $repoAbs)) { throw ('Repo folder not found: ' + $repoAbs) }
$skillsAbs = Resolve-Here $Skills
$agentsAbs = Resolve-Here $Agents
foreach ($p in @($skillsAbs, $agentsAbs)) {
    if (-not (Test-Path -LiteralPath $p)) { throw ('Folder not found: ' + $p + '. Pass -Skills and -Agents, or create the plugin folder first (spike\cli\plugin).') }
}
$engineAbs = Resolve-Here $EngineDir
$outDir = Join-Path $here 'out'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$started = Get-Date
$transcript = Join-Path $outDir ('run-' + $Mode + '-' + $started.ToString('yyyyMMdd-HHmmss') + '.txt')
try { Start-Transcript -LiteralPath $transcript | Out-Null } catch { Write-Warning 'Could not start the transcript; continuing.' }

# Remember the environment so it can be put back afterwards.
$saved = @{}
$touch = @('COPILOT_CLI_PATH', 'COPILOT_TELEMETRY_DISABLED', 'HTTP_PROXY', 'HTTPS_PROXY', 'ALL_PROXY', 'NO_PROXY',
    'http_proxy', 'https_proxy', 'all_proxy', 'no_proxy', 'NODE_EXTRA_CA_CERTS', 'SSL_CERT_FILE', 'SSL_CERT_DIR',
    'REQUESTS_CA_BUNDLE', 'CURL_CA_BUNDLE')
foreach ($n in $touch) { $saved[$n] = [Environment]::GetEnvironmentVariable($n, 'Process') }
$exit = 1
try {
    # Build the probe arguments.
    if ($Sdk -eq 'legacy' -and $Mode -ne 'D') {
        throw 'The legacy SDK has no engine JAR, so -Sdk legacy works only with -Mode D (the installed CLI).'
    }
    $label = $Mode
    if ($Sdk -eq 'legacy') { $label = $Mode + '-legacy' }
    $conn = $Connection
    if ($Mode -eq 'D') { $conn = 'installed' }
    $probeArgs = @('--mode', $label, '--repo', $repoAbs, '--skills', $skillsAbs, '--agents', $agentsAbs, '--out', $outDir, '--connection', $conn)
    if ($Instructions) { $probeArgs += @('--instructions', (Resolve-Here $Instructions)) }
    if ($PluginDir) { $probeArgs += @('--plugin', (Resolve-Here $PluginDir)) }
    if ($Model) { $probeArgs += @('--model', $Model) }
    if ($ResumeId) { $probeArgs += @('--resume-id', $ResumeId) }
    if ($SkipPrompts) { $probeArgs += '--skip-prompts' }
    if ($NoControl) { $probeArgs += '--no-control' }
    if ($ApproveAll) { $probeArgs += '--approve-all' }

    $verArgs = @()
    if ($Sdk -eq 'legacy') {
        $verArgs = @('-Dsdk=legacy')
        if ($Version) { $verArgs += ('-Dcopilot.legacy.version=' + $Version) }
    } elseif ($Version) {
        $verArgs = @('-Dcopilot.version=' + $Version)
    }
    $flavorPackage = $Sdk + '/package'

    $jarPath = Join-Path $here 'target\sdk-probe.jar'
    $javaPrefix = @('--enable-native-access=ALL-UNNAMED')
    $javaArgs = @()

    if ($Mode -eq 'A') {
        Write-Step 'Mode A: engine JAR on the normal class path (profile with-engine)'
        $cpFile = Join-Path $here 'target\classpath-A.txt'
        New-Item -ItemType Directory -Force -Path (Join-Path $here 'target') | Out-Null
        if (Test-NeedBuild 'current/engine-compile' $cpFile) {
            Invoke-Mvn (@('-B', '-q', '-P', 'with-engine') + $verArgs + @('compile', 'dependency:build-classpath', ('-Dmdep.outputFile=' + $cpFile)))
            Set-BuiltFlavor 'current/engine-compile'
        }
        $cp = (Get-Content -LiteralPath $cpFile -Raw).Trim()
        if ($cp -notmatch 'copilot-sdk-runtime') { throw 'The class path file does not list copilot-sdk-runtime. Is the with-engine profile in pom.xml?' }
        $classes = Join-Path $here 'target\classes'
        $javaArgs = $javaPrefix + @('-cp', ($classes + ';' + $cp), 'probe.SdkProbe') + $probeArgs
    }

    if ($Mode -eq 'B') {
        Write-Step 'Mode B: PropertiesLauncher with -Dloader.path (engine JAR outside the fat jar)'
        $jar = Get-EngineJar $engineAbs
        if (-not $jar) { $jar = Invoke-Fetch }
        if (Test-NeedBuild $flavorPackage $jarPath) {
            Invoke-Mvn (@('-B', '-q') + $verArgs + @('package'))
            Set-BuiltFlavor $flavorPackage
        }
        Assert-JarWithoutEngine $jarPath
        Write-Host ('Engine folder for loader.path: ' + $engineAbs + ' (engine JAR: ' + $jar.Name + ')')
        $javaArgs = $javaPrefix + @(('-Dloader.path=' + $engineAbs), '-jar', $jarPath) + $probeArgs
    }

    if ($Mode -eq 'C') {
        Write-Step 'Mode C: COPILOT_CLI_PATH points at an unpacked engine'
        $jar = Get-EngineJar $engineAbs
        if (-not $jar) { $jar = Invoke-Fetch }
        $cli = Invoke-Unpack $jar
        if (Test-NeedBuild $flavorPackage $jarPath) {
            Invoke-Mvn (@('-B', '-q') + $verArgs + @('package'))
            Set-BuiltFlavor $flavorPackage
        }
        Assert-JarWithoutEngine $jarPath
        $env:COPILOT_CLI_PATH = $cli
        Write-Host ('COPILOT_CLI_PATH = ' + $cli)
        if ($Connection -eq 'stdio') {
            Write-Host 'Connection stdio: the SDK starts that file itself with --server --no-auto-update --stdio.'
        } else {
            Write-Host 'Connection inprocess: the SDK loads runtime.node beside that file into this JVM. It also passes the file to the engine as its embedded host (argv[0]); whether copilot-runtime.exe accepts that is not confirmed.'
            Write-Host 'If the in-process run fails at start, run mode C again with -Connection stdio.'
        }
        $javaArgs = $javaPrefix + @('-jar', $jarPath) + $probeArgs
    } elseif ($Mode -ne 'D') {
        if ($env:COPILOT_CLI_PATH) {
            Write-Warning 'COPILOT_CLI_PATH is set in your environment. It is cleared for this run so that the class-path engine is what gets tested.'
            Remove-Item Env:\COPILOT_CLI_PATH
        }
    }

    if ($Mode -eq 'D') {
        Write-Step ('Mode D: the installed Copilot CLI, SDK flavour ' + $Sdk + ' (no engine JAR)')
        $cli = Get-InstalledCli
        Write-Host ('Installed CLI: ' + $cli)
        $saveEap = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try { $ver = (& $cli '--version' 2>&1 | Out-String).Trim() } catch { $ver = ('could not run: ' + $_.Exception.Message) }
        $ErrorActionPreference = $saveEap
        Write-Host ('copilot --version: ' + $ver)
        if ($env:COPILOT_CLI_PATH) {
            Write-Warning 'COPILOT_CLI_PATH is set in your environment. It is cleared: mode D passes the CLI path explicitly.'
            Remove-Item Env:\COPILOT_CLI_PATH
        }
        if (Test-NeedBuild $flavorPackage $jarPath) {
            Invoke-Mvn (@('-B', '-q') + $verArgs + @('package'))
            Set-BuiltFlavor $flavorPackage
        }
        Assert-JarWithoutEngine $jarPath
        $probeArgs += @('--cli-path', $cli)
        $javaArgs = $javaPrefix + @('-jar', $jarPath) + $probeArgs
    }

    # Telemetry off. In-process mode reads this from the process environment, so it must be set before java starts.
    $env:COPILOT_TELEMETRY_DISABLED = 'true'

    if ($ClearProxyVars) {
        Write-Host 'ClearProxyVars: removing proxy and CA variables for this run.'
        foreach ($n in @('HTTP_PROXY', 'HTTPS_PROXY', 'ALL_PROXY', 'NO_PROXY', 'http_proxy', 'https_proxy', 'all_proxy', 'no_proxy',
                'NODE_EXTRA_CA_CERTS', 'SSL_CERT_FILE', 'SSL_CERT_DIR', 'REQUESTS_CA_BUNDLE', 'CURL_CA_BUNDLE')) {
            [Environment]::SetEnvironmentVariable($n, $null, 'Process')
        }
    }
    if ($ProxyUrl) {
        Write-Host 'Setting HTTPS_PROXY and HTTP_PROXY for this run.'
        $env:HTTPS_PROXY = $ProxyUrl
        $env:HTTP_PROXY = $ProxyUrl
    }
    if ($CaFile) {
        if (-not (Test-Path -LiteralPath $CaFile)) { throw ('CA file not found: ' + $CaFile) }
        $caAbs = (Resolve-Path -LiteralPath $CaFile).Path
        Write-Host ('Setting NODE_EXTRA_CA_CERTS and SSL_CERT_FILE to ' + $caAbs + ' for this run.')
        $env:NODE_EXTRA_CA_CERTS = $caAbs
        $env:SSL_CERT_FILE = $caAbs
    }

    Write-Step ('Run the probe (mode ' + $label + ')')
    Write-Host ('java ' + ($javaArgs -join ' '))
    & java @javaArgs
    $exit = $LASTEXITCODE
    Write-Host ('java exit code: ' + $exit)
    Show-BlockEvents $started
    Write-Host ''
    Write-Host ('Probe output files are in: ' + $outDir)
    Write-Host 'Clean up afterwards: see README.md, section "Clean up".'
} catch {
    Write-Host ''
    Write-Host ('ERROR: ' + $_.Exception.Message) -ForegroundColor Red
    $exit = 1
} finally {
    foreach ($n in $touch) { [Environment]::SetEnvironmentVariable($n, $saved[$n], 'Process') }
    try { Stop-Transcript | Out-Null } catch { }
}
exit $exit
