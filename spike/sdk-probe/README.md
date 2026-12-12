# SDK probe: checks 1, 2 (SDK half), 4 (SDK half) and 9

This folder checks the Copilot Java SDK on the VDI. It is a small Java 17 console program (`SdkProbe`), a Maven project and one PowerShell script, `run-probe.ps1`. No Spring code. Nothing here has been run yet: it was written on a laptop that has no Copilot licence, from the SDK source only.

Each check ends with its fallback from `design.md` section 9, so a failure tells you what to do next.

## What the probe does

In order, printing each step and copying everything to `out\sdk-probe-<mode>-<time>.txt`:

1. Prints Java, OS, the proxy and CA variables, and which token variables are set. It never prints a token.
2. Asks the SDK where it finds the engine, unpacks it, and lists the files and the engine's version.
3. Starts the client. The SDK itself checks the protocol version here. Any error is printed in full.
4. Prints the sign-in status before any prompt.
5. Lists every model and marks `claude-opus-5.5`, `claude-sonnet-5.5`, `claude-haiku-5.5`.
6. Creates sessions with explicit skill, agent and instruction folders and the scratch repo as working directory. It runs the skill `spike-hello` in several ways, and runs the agent `marker-echo` two ways, plus the control agent `marker-echo-control`.
7. Prints every event, with model and token counts where they exist.
8. Stops the client, starts a new one, and resumes the skill session twice: once without the folders, once with them.
9. Prints PASS, FAIL or UNKNOWN per check.

Prompts are a few words. Expect roughly a dozen to fifteen short model calls in a full run. Use `-SkipPrompts` for a run with no model calls at all (it covers steps 1 to 5 and the folder listing, but not the skill, agent or resume behaviour).

## Before you start

- Java 17 or later and Maven on PATH. Maven must reach the internal mirror.
- The Copilot CLI is signed in. The probe tests whether the SDK's engine reuses that sign-in.
- The scratch repo and plugin folder from the CLI part of the kit (`spike\cli`):
  - a scratch repo made by `New-SpikeRepo.ps1` (it holds `.github\copilot-instructions.md` with the marker line);
  - `spike\cli\plugin\skills` with `spike-hello`, and `spike\cli\plugin\agents` with `marker-echo` and `marker-echo-control`.
- Do all of this in a PowerShell 5.1 window, in this folder (`spike\sdk-probe`).

**Set the version first.** Open `pom.xml` and set `copilot.version` to the version of `com.microsoft:copilot-sdk` that the mirror serves. The engine must have the same version. You can also pass `-Version x.y.z` to the script. Set `spring-boot.plugin.version` to a Spring Boot 4.x plugin version the mirror serves, if the default is missing.

If the build fails because a method does not exist, the mirror's SDK version has a different API from the source this probe was written against. Write down the method name from the compiler message. That is a finding.

## The three modes

| Mode | What it proves | How the engine is found |
|---|---|---|
| A | The SDK works at all with the engine on the class path | `java -cp ...` with the engine JAR as a normal dependency (Maven profile `with-engine`) |
| B | The UI's real shape (DD-16, option B): the engine JAR is not in the jar, only on `-Dloader.path` | `java -Dloader.path=engine -jar target\sdk-probe.jar`, started by `PropertiesLauncher` |
| C | The `installed` option: an unpacked engine and `COPILOT_CLI_PATH` | `COPILOT_CLI_PATH` points at `copilot.exe` inside the unpacked folder |

## Steps

Replace `C:\spike\repo-a` with your scratch repo. All commands run in `spike\sdk-probe`.

1. **Fetch the engine from the mirror.** This answers the first bullet of check 1 (does the mirror serve it).
   ```
   .\run-probe.ps1 -Mode Fetch
   ```
   It runs `mvn dependency:copy -Dartifact=com.microsoft:copilot-sdk-runtime:<version>:jar:win32-x64 -DoutputDirectory=engine`. Record the size and SHA-256 it prints. If Maven says it cannot find the artifact, record that and stop: check 1 fails at the first bullet (see the fallback below).

2. **Mode A without model calls.**
   ```
   .\run-probe.ps1 -Mode A -Repo C:\spike\repo-a -SkipPrompts
   ```
   Read the file in `out\`. This shows whether the engine unpacks, whether it starts, whether the sign-in is reused and whether the three model IDs are listed. If this fails, fix it before spending credits.

3. **Mode A in full.**
   ```
   .\run-probe.ps1 -Mode A -Repo C:\spike\repo-a
   ```
   If the probe prints `PERMISSION request kind=... refused`, the model asked for something the probe will not allow by default (only file reads are allowed). Run again with `-ApproveAll` in the scratch repo only, and write down which kind was asked for.

4. **Mode B.** This is check 1's second bullet.
   ```
   .\run-probe.ps1 -Mode B -Repo C:\spike\repo-a
   ```
   The script builds the jar without the engine, checks that the engine is not inside it, and starts it with `-Dloader.path` pointing at `engine`.

5. **Mode C.** This is check 1's third bullet.
   ```
   .\run-probe.ps1 -Mode C -Repo C:\spike\repo-a
   ```
   The script unpacks the engine JAR into `engine-unpacked` and prints the file that `COPILOT_CLI_PATH` must name. From the SDK source: it must be the `copilot.exe` **file**, not a folder, and `runtime.node` must sit in the same folder. Inside the JAR it is under `native\win32-x64\`.

6. **Proxy and custom CA** (see "Proxy and CA" below), using mode B or A.

7. **A fully cold resume** (optional). The probe's own resume step starts a new client inside the same Java process. The native library stays loaded in the process, so for a truly cold test, take the session id printed in step 5 of the output (`session id: ...`) and run:
   ```
   .\run-probe.ps1 -Mode B -Repo C:\spike\repo-a -ResumeId <session id>
   ```
   This starts a new Java process, then resumes that session twice, as above.

8. **Fill in `results.md`** by hand (pass or fail, versions, short notes). Do not copy host names, user names or company paths out of the output files. The probe prints the first two letters of your GitHub login only, and your home folder path.

## What to record

- Java version, Maven version, the CLI version (`copilot --version`) and the SDK version.
- Step 1: did the mirror serve the engine JAR? Size and SHA-256.
- For each mode: the PASS, FAIL or UNKNOWN lines of the SUMMARY block. Copy the line, not the whole file.
- The engine version printed in step 2 of the output (compare it with CLI 1.0.96; the SDK only checks a protocol number, not the version).
- The list of model IDs, if any of the three is missing.
- Which skill forms worked (see check 9).
- The subagent and control outcomes (see check 4).
- Any error you do not understand: the first three lines of the stack trace.

## What counts as pass

**Check 1: the SDK starts on the VDI.** The summary lines `1a` to `1d`:

| Line | PASS means |
|---|---|
| 1a engine found | `runtime.node` and `copilot.exe` are on disk, from the class path (unpacked under `~\.copilot\runtime-cache`) or from `COPILOT_CLI_PATH` |
| 1b client starts | `client.start()` finished, so the SDK's protocol check passed |
| 1c sign-in reused | authenticated before any prompt, `authType=user`, no token variable set. Also check the first two letters of the login are yours |
| 1d model turn | a real reply came back through the proxy and CA |

Check 1 passes when A, B and C (or at least the mode you will ship) pass. Mode B passing is the one that the UI needs. If A passes and B fails with "Native runtime not found on classpath", `loader.path` did not take effect (see "Spring Boot 4 assumption").

Fallback if check 1 fails: **`ui.runtime.source: installed`** (mode C, with the image team's protected folder); then **spawned mode** (`--connection stdio`, run the probe with `-Connection stdio`); then settle the sign-in (a token, or sign in through the engine).

**Check 2: model IDs (SDK half).** PASS when all three IDs are in the printed list. Fallback: use the IDs the SDK lists (the list is in the output).

**Check 4: the agent sees the repo's instructions (SDK half).** The agent file `marker-echo` has `include-custom-instructions: true` and no tools, so it can only answer from the instructions it was given. PASS when it replies with the marker line:
- `4 selected agent echoes marker`: the agent is the session's own agent (this is the UI's shape, DD-19).
- `4 subagent echoes marker`: the main agent starts it as a subagent. PASS only if a `subagent.started` event for `marker-echo` was seen too.
- The control agent `marker-echo-control` has no flag. If it answers `NO-MARKER`, the flag has a real effect. If it also returns the marker, the repo instructions reach agents without the flag in the SDK, and a pass does not prove the flag.

The SDK has no separate call "run this agent as a subagent". It offers `agents.selected` (or `session.selectAgent`) and delegation by the main agent. The probe uses both and says so. Fallback: **the jar also inlines the repo's instruction files into the brief.**

**Check 9: same folders, usage events, cold resume.**
- `9a`: the SDK session lists the skill `spike-hello` and the agent `marker-echo` from the folders you passed. If the agent is missing, check the file name: the SDK source says "Markdown agent definitions" but not whether the name must end in `.agent.md`.
- `9b`: the skill returns `SPIKE-SKILL-OK`. The skill has `disable-model-invocation: true`, so asking in plain words may not load it. The SDK has no method named "invoke skill", but it has `session.getRpc().commands.invoke(name, input)`, an experimental call that returns the prompt for a user-invocable skill. The probe tries four forms, each in a fresh session, and records each:
  - `invoke`: `commands.list`, then `commands.invoke`, then send the prompt it returns. This is how a UI would do it;
  - `slash`: send the text `/spike-hello`;
  - `plugin-slash`: send `/aisdlc-spike:spike-hello` (only when you pass `-PluginDir`);
  - `plain`: send "Use the skill spike-hello."
  Write down which forms passed. The UI must use one that does.
- `9c`: `assistant.usage` events carried a model and token counts for the session.
- `9d`: cold resume. The probe states YES (the options must be supplied again) or NO.

To also test loading the plugin as a plugin folder rather than as separate folders, add `-PluginDir ..\cli\plugin`.

Fallback for check 9: **pass explicit folders; take usage from session-end metrics (`usage.getMetrics`, printed in the output); supply the options again on resume.**

## Application control (Q-019)

The question: do the files the SDK unpacks under `~\.copilot\runtime-cache` run, or does the image's application control block them?

Three kinds of file can be blocked:
- `runtime.node` (a DLL) under `~\.copilot\runtime-cache\<sdk version>\<engine version>\win32-x64\`;
- `copilot.exe`, in the same folder, which the engine starts as a child process;
- JNA's own helper DLL, which JNA writes into a `jna-<number>` folder under your temp folder.

How to tell:
1. Look at summary line `1a`. If it is PASS but `1b` is FAIL, the files were written but did not load or run. That points at application control. If `1a` is FAIL with an "access denied" or similar error while writing, the folder itself may be locked down.
2. Typical error words: "Access is denied", "blocked by group policy", "This program is blocked", "cannot load the DLL", `UnsatisfiedLinkError`, "Application Control policy has blocked this file".
3. After every run the script looks in the Windows event logs for code-integrity events (3033, 3034, 3076, 3077) and AppLocker events (8003, 8004) that name `runtime-cache`, `jna` or `copilot`. 3076 and 8003 are audit events (would be blocked); 3077 and 8004 are real blocks. These IDs are from general Windows knowledge, not from the SDK. If the script says it cannot read a log, ask the image team to look.
4. Try the executable by hand. Replace the path with the one the probe printed:
   ```
   & "$env:USERPROFILE\.copilot\runtime-cache\<sdk version>\<engine version>\win32-x64\copilot.exe" --version
   ```
   If that is blocked, mode A and B cannot work on this VDI. Mode C from a folder that the image team allows is the answer.

Fallback: **`ui.runtime.source: installed`** (mode C), with the image team unpacking the engine into a protected folder and setting `COPILOT_CLI_PATH`.

## Proxy and CA (Q-018)

What the source says:
- The in-process engine receives a copy of this Java process's environment when it starts. So set variables **before** Java starts. The script does that. Setting them inside Java later has no effect.
- The SDK's README says the engine routes requests by "proxy environment variables, `NO_PROXY` and operating-system proxy settings". It does Negotiate (Kerberos) proxy sign-in natively. A proxy that needs Basic credentials needs an SDK callback (`NetworkConfig.setAuthenticateBasic`, experimental), which this probe does not use.
- The SDK source and docs do not say which variable carries a custom CA. The SDK's own test setup sets all of `NODE_EXTRA_CA_CERTS`, `SSL_CERT_FILE`, `REQUESTS_CA_BUNDLE`, `CURL_CA_BUNDLE`; a note in another language's README says TLS checks use "platform trust". So whether the engine uses the Windows certificate store is **unknown**. This test answers it.

The test, in mode B (or A), after a run that passed with `-SkipPrompts`:
1. **As the VDI is.** Run mode B in full. Look at the `HTTPS_PROXY`, `NODE_EXTRA_CA_CERTS` and `SSL_CERT_FILE` lines in step 0. Note what is already set. Line `1d` is the result.
2. **Without the settings.** `.\run-probe.ps1 -Mode B -Repo C:\spike\repo-a -ClearProxyVars`. If the VDI needs a proxy, expect `1d` to fail with a connection or certificate error. If it still passes, the engine reads the Windows proxy settings and certificate store by itself.
3. **With them.** `.\run-probe.ps1 -Mode B -Repo C:\spike\repo-a -ClearProxyVars -ProxyUrl http://<proxy host>:<port> -CaFile C:\path\to\company-root-ca.pem`. The script sets `HTTPS_PROXY`, `HTTP_PROXY`, `NODE_EXTRA_CA_CERTS` and `SSL_CERT_FILE` for that run only. The CA file must be a PEM file with the company root certificate.
4. If step 3 passes and you want to know which CA variable matters, set only one by hand before running (for example `$env:NODE_EXTRA_CA_CERTS = '...'` and nothing else) and run the script without `-CaFile`.

Never put a proxy password on the command line. If the proxy needs a login other than Windows sign-in, record that and stop.

Fallback for check 1 (proxy or CA fails): settle the setting for the image (the variable that works, set per user or per machine), or use **spawned mode** and check whether it behaves differently.

## Spring Boot 4 assumption (mode B)

Mode B relies on Spring Boot's ZIP layout, which makes the jar start through `PropertiesLauncher`, and on `-Dloader.path` adding a folder of JARs to the class path. What was checked: the `spring-boot-maven-plugin` 4.1.0 descriptor still lists `ZIP` among the `layout` values. What was **not** checked, because the plugin docs are not available offline: that the Boot 4 launcher is still named `PropertiesLauncher`, and that `loader.path` accepts a folder holding JARs the way it did in Boot 2 and 3.

How you will see if it is wrong: mode A passes, mode B fails at `1a` with "Native runtime not found on classpath: native/win32-x64/runtime.node".

Things to try, in order:
1. Name the JAR instead of the folder: `java "-Dloader.path=C:\...\engine\copilot-sdk-runtime-<v>-win32-x64.jar" -jar target\sdk-probe.jar --repo ...`.
2. Use the environment variable `LOADER_PATH` instead of the property.
3. Fallback that needs no Spring launcher: run with the class path, as mode A does:
   ```
   java -cp "target\classes;<deps>;<engine jar>" probe.SdkProbe --repo C:\spike\repo-a
   ```
   `<deps>` is the file `target\classpath-A.txt` that mode A writes, which already lists the engine JAR. Replace the engine entry with the JAR from the `engine` folder.

If only the fallback works, tell the design owner: DD-16's `PropertiesLauncher` plan needs a different start command (a `java -cp` command or a small launcher script).

## Clean up

The probe and SDK leave files behind. Remove them when you are done:

1. Close any `java` process the probe started (it exits by itself; check Task Manager for a leftover `copilot.exe`).
2. Delete the engine cache the SDK made:
   ```
   Remove-Item -Recurse -Force "$env:USERPROFILE\.copilot\runtime-cache"
   ```
   Do not delete the rest of `~\.copilot`: it holds your CLI settings and sign-in. If the CLI was never run on this machine, check what else is in there before you delete anything.
3. Delete JNA's temp folders: `Get-ChildItem $env:TEMP -Directory -Filter 'jna-*' | Remove-Item -Recurse -Force`.
4. The probe's test sessions are saved under `~\.copilot` (session state). They are small. To remove them, delete the sessions whose ids appear in the output, in the CLI's session list or in the session-state folder. Leave other sessions alone.
5. In this folder, delete `target`, `engine`, `engine-unpacked` and `out` when you no longer need them. Keep `out` until `results.md` is filled in.
6. Delete the scratch repos with the CLI part's clean-up steps.
7. Nothing was installed, and the script restores the environment variables it changed when it ends.

## Where each assumption comes from

Facts below are from the SDK source in `refs\copilot-sdk\java` (a 2.0.x preview checkout). Anything marked "not confirmed" is a guess the probe will show to be right or wrong.

- Engine discovery order: `COPILOT_CLI_PATH`, then the class-path resource `native/<classifier>/runtime.node` unpacked under `~\.copilot\runtime-cache\<sdk version>\<engine version>\<classifier>\`, then `copilot` on PATH with `runtime.node` beside it.
- The engine JAR carries `runtime.node`, `copilot.exe`, `platform.properties` and a list of extra files. The SDK reads the SDK's own version from `copilot-runtime.properties`.
- The protocol check: the SDK accepts engine protocol version 4 only, and fails start with "SDK protocol version mismatch" otherwise. It does not compare engine and CLI version numbers.
- Sign-in: default is "use the logged-in user". `getAuthStatus` returns `authType` (`user`, `env`, `gh-cli`, `hmac`, `api-key`, `token`). Whether engine 2.0.x can read credentials that CLI 1.0.96 stored is not confirmed.
- Telemetry: the SDK has `setTelemetryEnabled(false)` on the session options (create and resume), not on the client. The client-wide switch is the environment variable `COPILOT_TELEMETRY_DISABLED=true`, which for in-process mode must be set before Java starts.
- Agent frontmatter spelling `include-custom-instructions`: the SDK's agent model has a field `includeCustomInstructions` ("whether to include repository custom instructions"). The SDK source does not show the frontmatter spelling; the behaviour test shows whether it works.
- Not confirmed: `agents.directories` file-name rules, that skill commands appear in `commands.list` under the plain name, and that `agents.selected` accepts an agent that came from a folder. The output prints what the SDK reports so you can see each case.
