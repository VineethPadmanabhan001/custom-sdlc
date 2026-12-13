# VDI notes: what to look at before the build

Code reaches the VDI only once, at the end (D-054). These notes settle the cheap open points before then (D-055). Nothing is carried over: you look, type the commands below by hand, and write the answers on this sheet.

**Write down:** yes or no, version numbers, setting names, and short notes.
**Leave out:** host names, URLs, user names, company names, and any code. Where a command prints a path or a URL, write only its kind. For example: "under Program Files", "an npm shim", "a PAC file: yes".

In the tables, `\|` stands for a plain `|`: type `|`.

Part C uses a few AI credits; everything else uses none. Commands are for Windows PowerShell. Each line says which check in `design.md` section 9 it settles.

## A. Versions and paths

| # | Type this | Write down | Check | Answer |
|---|---|---|---|---|
| A1 | `copilot --version` | The version | all | |
| A2 | `(Get-Command copilot).Source` | The kind of install: a `.exe`, an npm `.cmd` or `.ps1` shim, or WinGet. The kind of folder only | 1 | |
| A3 | `Get-ChildItem -Path (Split-Path (Get-Command copilot).Source) -Recurse -Filter runtime.node -ErrorAction SilentlyContinue \| Select-Object -First 1` | Is there a `runtime.node` near the CLI? (yes or no) | 1 | |
| A4 | `java -version` | The version and vendor | 7, 17 | |
| A5 | `where.exe java` | How many Java installs, and is one of them JDK 25? | 17 | |
| A6 | `mvn -version` | The Maven version, and which Java it uses | 10, 17 | |
| A7 | `git --version` and `git config --global credential.helper` | The version, and the helper's name (for example `manager`) | 12 | |
| A8 | `$PSVersionTable.PSVersion` and `Get-Command pwsh -ErrorAction SilentlyContinue` | The PowerShell version, and whether PowerShell 7 is also there | 7 | |

## B. Copilot CLI help (no prompts, no credits)

| # | Type this | Write down | Check | Answer |
|---|---|---|---|---|
| B1 | `copilot --help \| Select-String -Pattern 'server\|stdio\|headless\|acp\|trust-folder\|agent\|model\|available-tools\|auto-update'` | For each word, whether a flag with it appears | 1, 3, 11 | |
| B2 | `copilot help` | The list of help topics | 5–8 | |
| B3 | `copilot help config` | The setting names for auto-update, telemetry, and permission or allow rules | 8 | |
| B4 | `copilot help permissions` (if that topic exists) | How an allow rule is written: one example, without names | 8, 15 | |
| B5 | `copilot help hooks` (or the topic about hooks) | The hook events listed (for example `preToolUse`, `subagentStart`), and whether `powershell` and `exec` fields are mentioned | 7, 14 | |
| B6 | `copilot plugin --help` | Does `plugin install` take a local folder path? | 5 | |
| B7 | Open `%USERPROFILE%\.copilot\` in Explorer, and open `config.json` or `settings.json` in Notepad | Only the setting names, and whether auto-update and telemetry are on. Not the values that name people | 8 | |

## C. One short Copilot session (a few credits)

Start `copilot` in an empty folder, then:

| # | Type this | Write down | Check | Answer |
|---|---|---|---|---|
| C1 | `/model` | The exact model IDs listed, especially the Claude Opus, Sonnet and Haiku ones | 2 | |
| C2 | `/help` | Is there a `/tools` command? Is there an `/agent` command? | 3, 16c | |
| C3 | `/tools` (if it exists) | The exact names of any web or fetch tools, and whether a web search tool exists | 16c | |
| C4 | `/mcp` | The MCP servers listed, and which are disabled by policy | 16c | |

Then type `/exit`, and:

| # | Type this | Write down | Check | Answer |
|---|---|---|---|---|
| C5 | `Get-ChildItem "$env:USERPROFILE\.copilot\session-state" \| Sort-Object LastWriteTime -Descending \| Select-Object -First 1 \| Get-ChildItem -Filter events.jsonl` and `Get-ChildItem env: \| Where-Object Name -match 'COPILOT\|XDG' \| Select-Object Name` | Is there an `events.jsonl` in the newest session folder (yes or no)? The names only of any `COPILOT` or `XDG` variables | 18 | |
| C6 | `powershell -NoProfile -NonInteractive -Command "(Invoke-WebRequest -UseBasicParsing -Method Get -Uri 'https://docs.oracle.com/en/java/javase/25/').StatusCode"` (only if the network team agrees a documentation request is fine; otherwise skip) | The status code, or the error's first line. Whether a proxy prompt appeared | 16 | |
| C7 | `powershell -NoProfile -Command "$ExecutionContext.SessionState.LanguageMode"` | `FullLanguage` or `ConstrainedLanguage`. Under Constrained Language mode, `aisdlc setup`'s registry calls for the user's `Path` and `COPILOT_AUTO_UPDATE` may be refused; then the developer sets those two by hand (setup prints them) | setup | |

## D. PowerShell and scripts

| # | Type this | Write down | Check | Answer |
|---|---|---|---|---|
| D1 | `Get-ExecutionPolicy -List` | Each scope and its value | 7 | |
| D2 | `$ExecutionContext.SessionState.LanguageMode` | `FullLanguage` or `ConstrainedLanguage` | 7 | |
| D3 | `Set-Content -Path $env:TEMP\t.ps1 -Value "'script ok'"; & $env:TEMP\t.ps1; Remove-Item $env:TEMP\t.ps1` | Did it print `script ok`, or was it blocked? If blocked, the first words of the message. Do not work around a block | 7 | |
| D4 | `Measure-Command { java -version 2>$null } \| Select-Object TotalMilliseconds` | The milliseconds (run it three times; write the last) | 7 | |

## E. The Maven mirror

Use the mirror's web page if it has a search box. Otherwise type `mvn -q dependency:get -Dartifact=<group>:<artifact>:<version>`; it fetches from the internal mirror only. Write the newest version the mirror has, or "not found".

| # | Artefact | Check | Answer |
|---|---|---|---|
| E1 | `com.microsoft:copilot-sdk` (newest version) | 1 | |
| E2 | `com.github:copilot-sdk-java:1.0.34` | 1 | |
| E3 | `com.microsoft:copilot-sdk-runtime`, classifier `win32-x64` (last fallback only) | 1 | |
| E4 | `org.springframework.boot:spring-boot-starter-parent` (newest 4.x) | 17 | |
| E5 | `com.atlassian.oai:swagger-request-validator-mockmvc` (newest; 2.44.9 was tested) | 17 | |
| E6 | `org.apache.poi:poi-ooxml` (newest; 5.4.0 was tested) | 10 | |
| E7 | `info.picocli:picocli` (newest) | the jar | |
| E8 | `mvn help:effective-settings`: is there a mirror with `<mirrorOf>*</mirrorOf>`? (yes or no; no URL) | 16 | |

## F. Network settings (no requests sent)

| # | Type this | Write down | Check | Answer |
|---|---|---|---|---|
| F1 | `netsh winhttp show proxy` | "Direct access" or "a proxy" (not its name) | 16 | |
| F2 | `reg query "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v AutoConfigURL` | Is a PAC file set? (yes or no) | 16 | |
| F3 | `reg query "HKCU\Software\Microsoft\Windows\CurrentVersion\Internet Settings" /v ProxyEnable` | 0 or 1 | 16 | |
| F4 | `Get-ChildItem env: \| Where-Object Name -match 'proxy\|cert\|copilot\|java_tool\|node' \| Select-Object Name` | The names that are set (not their values) | 1, 16 | |

## G. Questions for other teams (no typing)

| # | Ask | Check | Answer |
|---|---|---|---|
| G1 | Network team: does the proxy block sites outside the allowed list? Does it accept the Windows sign-in (NTLM or Kerberos)? | 16a | |
| G2 | Desktop or security team: is application control (AppLocker or WDAC) on? May unsigned PowerShell scripts run? Could the platform team sign the framework's scripts with the company's code-signing certificate? | 7 | |
| G3 | Desktop team: may programs run from the user profile (for example under `%USERPROFILE%\.copilot`)? This matters for the last fallback only: on the `mirror` route the 2.0.12 SDK unpacks its engine to `%USERPROFILE%\.copilot\runtime-cache\` and runs it from there | 1 (Q-019) | |
| G4 | Whoever approves libraries: may `com.microsoft:copilot-sdk` (MIT) be used, or `com.github:copilot-sdk-java` (MIT) as the fallback? | Q-037 | |

## H. Optional: the ADO hand steps

Check 12 needs no code: a throwaway ADO repo and a few typed git commands with one-line text files. Follow `spike/ado/README.md`, reading it on the laptop and typing on the VDI. It can also wait until after delivery.
