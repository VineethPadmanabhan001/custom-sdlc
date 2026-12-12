# SDK probe: checks 1, 2 (SDK half), 4 (SDK half) and 9

This folder checks the Copilot Java SDK on the VDI. It is a small Java 17 console program (`SdkProbe`), a Maven project and one PowerShell script, `run-probe.ps1`. No Spring code. Nothing here has been run yet: it was written on a laptop that has no Copilot licence, from the SDK source and the SDK jars only. It compiles against both SDKs (see "How it is built").

Each check ends with its fallback from `design.md` section 9, so a failure tells you what to do next.

## The decision this probe now tests

The UI drives the developer's **installed** Copilot CLI (1.0.96), not the SDK's own engine. The SDK starts the CLI as a child process (`copilot --server --no-auto-update --stdio`) and talks to it over stdio. The first question is therefore whether the SDK and the CLI speak the same protocol number:

| SDK | Maven coordinates | Accepts protocol |
|---|---|---|
| current | `com.microsoft:copilot-sdk` 2.0.12 | 4 only |
| legacy | `com.github:copilot-sdk-java` 1.0.34 | 2 to 3 |

The two ranges do not overlap, and nobody knows which number CLI 1.0.96 reports. The probe prints that number whether or not the check passes.

## Order of use

1. **Mode D with the current SDK.** If it starts and the protocol check passes, you are done with the SDK choice.
2. **Mode D with `-Sdk legacy`**, if step 1 fails on the protocol check, or if the mirror does not serve `com.microsoft:copilot-sdk`.
3. **Modes A, B, C** (the SDK's own engine, the old option B) only as the last fallback, if neither SDK works with the installed CLI.

Record the CLI's protocol version and which SDK worked.

## What the probe does

In order, printing each step and copying everything to `out\sdk-probe-<mode>-<time>.txt`:

1. Prints Java, OS, the proxy and CA variables, and which token variables are set. It never prints a token.
2. Finds the engine (modes A, B, C) or the installed CLI (mode D). In mode D it runs `copilot --version`, then starts the CLI itself with `--server --stdio` and sends one raw `ping`. That reads the CLI's protocol version without the SDK, so the number is shown even if the SDK later refuses to connect.
3. Starts the client through the SDK. The SDK checks the protocol version here. Any error is printed in full. On a mismatch the probe pulls out "server reports version N" and "SDK accepts X to Y".
4. Prints the sign-in status before any prompt.
5. Lists every model and marks `claude-opus-5.5`, `claude-sonnet-5.5`, `claude-haiku-5.5`.
6. Creates sessions with explicit skill, agent and instruction folders and the scratch repo as working directory. It runs the skill `spike-hello` four ways, and runs the agent `marker-echo` two ways, plus the control agent `marker-echo-control`.
7. Prints every event, with model and token counts where they exist.
8. Stops the client, starts a new one, and resumes the skill session twice: once without the folders, once with them.
9. Prints PASS, FAIL, UNKNOWN or INFO per line, then a summary per check.

Prompts are a few words. Expect roughly a dozen to fifteen short model calls in a full run. Use `-SkipPrompts` for a run with no model calls at all. It covers steps 1 to 5 and the folder listing, but not the skill, agent or resume behaviour.

## Before you start

- Java 17 or later and Maven on PATH. Maven must reach the internal mirror.
- The Copilot CLI is installed and signed in. Check `copilot --version` and write it down.
- The scratch repo and plugin folder from the CLI part of the kit (`spike\cli`):
  - a scratch repo made by `New-SpikeRepo.ps1` (it holds `.github\copilot-instructions.md` with the marker line);
  - `spike\cli\plugin\skills` with `spike-hello`, and `spike\cli\plugin\agents` with `marker-echo` and `marker-echo-control`.
- Do all of this in a PowerShell 5.1 window, in this folder (`spike\sdk-probe`).

**Set the versions first.** In `pom.xml`, set `copilot.version` to the version of `com.microsoft:copilot-sdk` the mirror serves, and `copilot.legacy.version` to the version of `com.github:copilot-sdk-java` it serves. Set `spring-boot.plugin.version` to a Spring Boot 4.x plugin version the mirror serves, if the default is missing. You can also pass `-Version x.y.z` to the script; it applies to whichever SDK you chose with `-Sdk`.

If the build fails because a method does not exist, the mirror's version has a different API from the one this probe was compiled against (2.0.12 and 1.0.34). Write down the method name from the compiler message. That is a finding.

## The modes

| Mode | What it proves | How the runtime is found |
|---|---|---|
| **D** | The planned UI shape: the SDK drives the installed CLI | `RuntimeConnection.forSpawnedStdio(<path to copilot.exe>)` (legacy SDK: `forStdio(path)`). No engine JAR anywhere |
| A | The SDK's own engine works with the engine JAR on the class path | `java -cp ...` with the engine JAR as a normal dependency (Maven profile `with-engine`) |
| B | The old option B: the engine JAR is outside the jar, only on `-Dloader.path` | `java -Dloader.path=engine -jar target\sdk-probe.jar`, started by `PropertiesLauncher` |
| C | The SDK's own engine, unpacked, named by `COPILOT_CLI_PATH` | see "What mode C needs" |

Modes A, B and C use the current SDK only: there is no engine JAR for the legacy SDK.

## Steps

Replace `C:\spike\repo-a` with your scratch repo. All commands run in `spike\sdk-probe`.

1. **Mode D without model calls, current SDK.**
   ```
   .\run-probe.ps1 -Mode D -Repo C:\spike\repo-a -SkipPrompts
   ```
   The script finds the CLI with `Get-Command copilot` (or pass `-CliPath C:\...\copilot.exe`), builds the probe, and runs it. Read the file in `out\`. Find the lines:
   - `1x CLI protocol version`: the number the installed CLI reports (see "Where the protocol version is shown");
   - `1b client starts`: PASS means the SDK accepted the CLI;
   - `1c sign-in reused`, `2 model IDs`.
   If `1b` is PASS, go to step 2. If it is a protocol mismatch, go to step 3.

2. **Mode D in full, current SDK.**
   ```
   .\run-probe.ps1 -Mode D -Repo C:\spike\repo-a
   ```
   If the probe prints `PERMISSION request kind=... refused`, the model asked for something the probe does not allow by default (only file reads are). Run again with `-ApproveAll` in the scratch repo only, and write down which kind was asked for. Then go to step 5.

3. **Mode D with the legacy SDK.** Use this when step 1 failed on the protocol check, or when the build said the mirror has no `com.microsoft:copilot-sdk`.
   ```
   .\run-probe.ps1 -Mode D -Repo C:\spike\repo-a -Sdk legacy -SkipPrompts
   .\run-probe.ps1 -Mode D -Repo C:\spike\repo-a -Sdk legacy
   ```
   The output file name ends in `D-legacy`. The legacy SDK has no `getDiagnostics` call; the probe says so and goes on.

4. **Last fallback: the SDK's own engine** (only if steps 1 to 3 all fail on protocol). First fetch the engine from the mirror, which also tells you whether the mirror serves it:
   ```
   .\run-probe.ps1 -Mode Fetch
   .\run-probe.ps1 -Mode A -Repo C:\spike\repo-a -SkipPrompts
   .\run-probe.ps1 -Mode B -Repo C:\spike\repo-a
   .\run-probe.ps1 -Mode C -Repo C:\spike\repo-a
   .\run-probe.ps1 -Mode C -Repo C:\spike\repo-a -Connection stdio
   ```
   Fetch runs `mvn dependency:copy -Dartifact=com.microsoft:copilot-sdk-runtime:<version>:jar:win32-x64 -DoutputDirectory=engine`. Record its size and SHA-256. If Maven cannot find the artifact, record that.

5. **Proxy and custom CA** (see "Proxy and CA"), using mode D with the SDK that worked.

6. **A fully cold resume** (optional). The probe's own resume step starts a new client inside the same Java process. For a truly cold test, take the session id printed in step 5 of the output (`session id: ...`) and run, with the same mode and SDK:
   ```
   .\run-probe.ps1 -Mode D -Repo C:\spike\repo-a -ResumeId <session id>
   ```

7. **Fill in `results.md`** by hand (pass or fail, versions, short notes). Do not copy host names, user names or company paths out of the output files. The probe prints the first two letters of your GitHub login only, and your home folder path.

## Where the protocol version is shown

Three places, so you get a number even when the SDK hides it:

1. **Step 1 of the output (mode D), "raw protocol check":** the probe starts `copilot --server --no-auto-update --stdio` itself, sends one JSON-RPC `ping`, and prints the answer and the `protocolVersion` in it. This does not use the SDK.
2. **The start error.** When the SDK refuses the CLI, its message reads "SDK protocol version mismatch: SDK supports versions X-Y, but server reports version N." The probe prints `PROTOCOL: the server reports version N; this SDK accepts X to Y`. If the CLI sends no number, the message says "server does not report a protocol version", and the probe prints that.
3. **The SUMMARY block**, in the lines `1x CLI protocol version` and `SDK flavour: ... | protocol version the runtime reported: N`.

If the raw check prints `unknown (no answer)`, the CLI did not answer a ping on stdio within 30 seconds. Copy its stderr line from the output; that is the finding.

## What counts as pass

**Check 1: the SDK works with the CLI.** The summary lines:

| Line | PASS means |
|---|---|
| 1a | mode D: the installed CLI file exists and `--version` runs. Modes A, B, C: `runtime.node` is on disk |
| 1b client starts | `client.start()` finished, so the SDK's protocol check passed |
| 1c sign-in reused | authenticated before any prompt, `authType=user`, no token variable set. Also check the first two letters of the login are yours |
| 1d model turn | a real reply came back through the proxy and CA |

Mode D passing with one of the two SDKs is what the UI needs. In mode D the CLI is the one the developer already signs in to, so 1c should pass; if it does not, the CLI may keep its sign-in somewhere the SDK does not read.

Fallback if check 1 fails in mode D with both SDKs: **the SDK's own engine** (modes A, B, C; `ui.runtime.source`), then **settle the sign-in** (a token). If the mirror lacks the engine JAR too, the UI cannot use the SDK on this VDI and the fallback is the **CLI-only path**.

**Check 2: model IDs (SDK half).** PASS when all three IDs are in the printed list. Fallback: use the IDs the SDK lists (the list is in the output).

**Check 4: the agent sees the repo's instructions (SDK half).** The agent file `marker-echo` has `include-custom-instructions: true` and no tools, so it can only answer from the instructions it was given. PASS when it replies with the marker line:
- `4 selected agent echoes marker`: the agent is the session's own agent (this is the UI's shape, DD-19).
- `4 subagent echoes marker`: the main agent starts it as a subagent. PASS only if a `subagent.started` event for `marker-echo` was seen too.
- The control agent `marker-echo-control` has no flag. If it answers `NO-MARKER`, the flag has a real effect. If it also returns the marker, the repo instructions reach agents without the flag in the SDK, and a pass does not prove the flag.

The SDK has no separate call "run this agent as a subagent". It offers `agents.selected` (or `session.selectAgent`) and delegation by the main agent. The probe uses both and says so. With the installed CLI the agent runs inside CLI 1.0.96, so this also shows whether that CLI honours the flag when driven by the SDK. Fallback: **the jar also inlines the repo's instruction files into the brief.**

**Check 9: same folders, usage events, cold resume.**
- `9a`: the SDK session lists the skill `spike-hello` and the agent `marker-echo` from the folders you passed. If the agent is missing, check the file name: the SDK source says "Markdown agent definitions" but not whether the name must end in `.agent.md`.
- `9b`: the skill returns `SPIKE-SKILL-OK`. The skill has `disable-model-invocation: true`, so asking in plain words may not load it. The SDK has no method named "invoke skill", but it has `session.getRpc().commands.invoke(name, input)`, an experimental call that returns the prompt for a user-invocable skill. The probe tries four forms, each in a fresh session, and records each:
  - `invoke`: `commands.list`, then `commands.invoke`, then send the prompt it returns. This is how a UI would do it;
  - `slash`: send the text `/spike-hello`;
  - `plugin-slash`: send `/aisdlc-spike:spike-hello` (only when you pass `-PluginDir ..\cli\plugin`);
  - `plain`: send "Use the skill spike-hello."
  Write down which forms passed. The UI must use one that does. CLI 1.0.96 may not have the `session.commands` methods at all; the output then shows the error and the other forms still run.
- `9c`: `assistant.usage` events carried a model and token counts for the session.
- `9d`: cold resume. The probe states YES (the options must be supplied again) or NO.

Fallback for check 9: **pass explicit folders; take usage from session-end metrics (`usage.getMetrics`, printed in the output); supply the options again on resume.**

An older CLI than the SDK expects may lack some of these calls. A call the CLI does not know shows up as a JSON-RPC error with the method name. Record the method names that fail.

## What record to keep

- Java, Maven, CLI (`copilot --version`) and SDK versions.
- The CLI's protocol version (`1x` line) and which SDK worked (the `SDK flavour` text in the summary).
- For each run: the PASS, FAIL or UNKNOWN lines of the SUMMARY block. Copy the line, not the whole file.
- The list of model IDs, if any of the three is missing.
- Which skill forms worked, and the subagent and control outcomes.
- Any error you do not understand: the first three lines of the stack trace.

## What mode C needs

Mode C is the last fallback. From the engine 2.0.12 JAR and the SDK's loader:
- The JAR holds `native\win32-x64\copilot-runtime.exe`, `copilot-launcher.exe` and `runtime.node` (and many support files). It has **no `copilot.exe`**.
- In-process hosting needs only `runtime.node`. `COPILOT_CLI_PATH` is optional there.
- If `COPILOT_CLI_PATH` is set, the SDK accepts any existing non-empty **file** with `runtime.node` in the same folder (or under `prebuilds\<classifier>`). It does not accept a folder. It also hands that file to the in-process engine as its embedded host (`<file> --embedded-host`).
- The script therefore points `COPILOT_CLI_PATH` at `copilot.exe` if the JAR has one, otherwise at `copilot-runtime.exe`, which is the wrapper the SDK itself spawns for `--connection stdio`.
- Not confirmed: whether the in-process engine can use `copilot-runtime.exe` as its embedded host. So run mode C twice, in-process and with `-Connection stdio`. With `stdio` the SDK starts that file with `--server --no-auto-update --stdio`, which is its normal job.

The image team would unpack the JAR into a protected folder and set `COPILOT_CLI_PATH` to the file there.

## Application control (Q-019)

In mode D this question mostly goes away: the CLI is the installed one, which the developer already runs. Nothing is unpacked, and with `stdio` the SDK does not load JNA. The probe still prints the footprint. If mode D starts, Q-019 only matters again for modes A, B and C.

For those modes, three kinds of file can be blocked:
- `runtime.node` (a DLL) under `~\.copilot\runtime-cache\<sdk version>\<engine version>\win32-x64\`;
- the engine's executable in the same folder, which is started as a child process;
- JNA's own helper DLL, which JNA writes into a `jna-<number>` folder under your temp folder.

How to tell:
1. Look at summary line `1a`. If it is PASS but `1b` is FAIL, the files were written but did not load or run. That points at application control. If `1a` is FAIL with an "access denied" or similar error while writing, the folder itself may be locked down.
2. Typical error words: "Access is denied", "blocked by group policy", "This program is blocked", "cannot load the DLL", `UnsatisfiedLinkError`, "Application Control policy has blocked this file".
3. After every run the script looks in the Windows event logs for code-integrity events (3033, 3034, 3076, 3077) and AppLocker events (8003, 8004) that name `runtime-cache`, `jna` or `copilot`. 3076 and 8003 are audit events (would be blocked); 3077 and 8004 are real blocks. These IDs are from general Windows knowledge, not from the SDK. If the script says it cannot read a log, ask the image team to look.
4. Try the executable by hand. Replace the path with one the probe printed:
   ```
   & "$env:USERPROFILE\.copilot\runtime-cache\<sdk version>\<engine version>\win32-x64\copilot-runtime.exe" --version
   ```

Fallback: **`ui.runtime.source: installed`** (mode C), with the image team unpacking the engine into a protected folder.

## Proxy and CA (Q-018)

What the source says:
- In-process mode: the engine receives a copy of this Java process's environment when it starts. Set variables **before** Java starts. The script does that.
- Mode D: the CLI is a child process. The SDK passes it the Java process's environment, so the same variables reach it. Whether CLI 1.0.96 reads them is for this test to show.
- The SDK's README says its engine routes requests by "proxy environment variables, `NO_PROXY` and operating-system proxy settings", does Negotiate (Kerberos) proxy sign-in natively, and needs an SDK callback (`NetworkConfig.setAuthenticateBasic`, experimental, not used here) for Basic credentials.
- The SDK source and docs do not say which variable carries a custom CA. The SDK's own test setup sets all of `NODE_EXTRA_CA_CERTS`, `SSL_CERT_FILE`, `REQUESTS_CA_BUNDLE`, `CURL_CA_BUNDLE`; a note in another language's README says TLS checks use "platform trust". So whether the CLI or engine uses the Windows certificate store is **unknown**. This test answers it.

The test, in mode D (or the mode that worked), after a run that passed with `-SkipPrompts`:
1. **As the VDI is.** Run in full. Look at the `HTTPS_PROXY`, `NODE_EXTRA_CA_CERTS` and `SSL_CERT_FILE` lines in step 0. Note what is already set. Line `1d` is the result.
2. **Without the settings.** Add `-ClearProxyVars`. If the VDI needs a proxy, expect `1d` to fail with a connection or certificate error. If it still passes, the runtime reads the Windows proxy settings and certificate store by itself.
3. **With them.** `.\run-probe.ps1 -Mode D -Repo C:\spike\repo-a -ClearProxyVars -ProxyUrl http://<proxy host>:<port> -CaFile C:\path\to\company-root-ca.pem`. The script sets `HTTPS_PROXY`, `HTTP_PROXY`, `NODE_EXTRA_CA_CERTS` and `SSL_CERT_FILE` for that run only. The CA file must be a PEM file with the company root certificate.
4. If step 3 passes and you want to know which CA variable matters, set only one by hand before running (for example `$env:NODE_EXTRA_CA_CERTS = '...'` and nothing else) and run the script without `-CaFile`.

Never put a proxy password on the command line. If the proxy needs a login other than Windows sign-in, record that and stop.

Fallback (proxy or CA fails): settle the setting for the image (the variable that works, set per user or per machine).

## How it is built

- `src\probe\common\probe\SdkProbe.java` is the shared probe. `src\probe\sdk-v2\probe\SdkAdapter.java` and `src\probe\sdk-legacy\probe\SdkAdapter.java` hold the few calls that differ between the SDKs (client and session options, model rows, the skill command call).
- At build time, `maven-antrun-plugin` copies the shared file and the matching adapter into `target\gen-src`. For the legacy SDK it renames the text `com.microsoft.copilot` to `com.github.copilot` in the shared file first. Only `target\gen-src` is compiled.
- `mvn -B -q package` builds with the current SDK. `mvn -B -q -Dsdk=legacy package` builds with the legacy SDK. `-P with-engine` adds the engine JAR as a dependency (mode A).
- The script rebuilds when you change `-Sdk` or mode. It writes `target\built-flavor.txt` so that `-NoBuild` cannot run the wrong build.
- The jar uses the Spring Boot plugin's ZIP layout. A jar built that way has `Main-Class: org.springframework.boot.loader.launch.PropertiesLauncher` (read from the built manifest with plugin 4.0.7).

## Spring Boot 4 assumption (mode B only)

Mode B relies on `-Dloader.path` adding a folder of JARs to the class path. What was checked: the plugin's ZIP layout gives a jar whose main class is `PropertiesLauncher`. What was **not** checked: that `loader.path` accepts a folder holding JARs the way it did in Boot 2 and 3. That needs a run.

How you will see if it is wrong: mode A passes, mode B fails at `1a` with "Native runtime not found on classpath: native/win32-x64/runtime.node".

Things to try, in order:
1. Name the JAR instead of the folder: `java "-Dloader.path=C:\...\engine\copilot-sdk-runtime-<v>-win32-x64.jar" -jar target\sdk-probe.jar --repo ...`.
2. Use the environment variable `LOADER_PATH` instead of the property.
3. Fallback with no Spring launcher: `java -cp "target\classes;<deps>;<engine jar>" probe.SdkProbe --repo C:\spike\repo-a`. `<deps>` is `target\classpath-A.txt`, which mode A writes.

## Clean up

The probe and SDK leave files behind. Remove them when you are done:

1. Close any `java` process the probe started (it exits by itself; check Task Manager for a leftover `copilot.exe` or `copilot-runtime.exe`).
2. Modes A, B, C only: delete the engine cache the SDK made:
   ```
   Remove-Item -Recurse -Force "$env:USERPROFILE\.copilot\runtime-cache"
   ```
   Do not delete the rest of `~\.copilot`: it holds your CLI settings and sign-in.
3. Modes A, B, C only: delete JNA's temp folders: `Get-ChildItem $env:TEMP -Directory -Filter 'jna-*' | Remove-Item -Recurse -Force`.
4. The probe's test sessions are saved under `~\.copilot` (session state). They are small. To remove them, delete the sessions whose ids appear in the output, in the CLI's session list or in the session-state folder. Leave other sessions alone.
5. In this folder, delete `target`, `engine`, `engine-unpacked` and `out` when you no longer need them. Keep `out` until `results.md` is filled in.
6. Delete the scratch repos with the CLI part's clean-up steps.
7. Nothing was installed, and the script restores the environment variables it changed when it ends.

## Where each assumption comes from

Facts below are from the SDK source in `refs\copilot-sdk\java` (a 2.0.x preview checkout) and from the 2.0.12 and 1.0.34 jars. Anything marked "not confirmed" is a guess the probe will show to be right or wrong.

- The spawned connection starts `<path> --server --no-auto-update --stdio` (plus auth flags). Protocol check: the current SDK accepts engine protocol 4 only, the legacy SDK 2 to 3. Both fail start with "SDK protocol version mismatch". Neither compares version numbers.
- Engine discovery order (modes A, B, C): `COPILOT_CLI_PATH`, then the class-path resource `native/<classifier>/runtime.node` unpacked under `~\.copilot\runtime-cache\<sdk version>\<engine version>\<classifier>\`, then `copilot` on PATH with `runtime.node` beside it.
- Sign-in: default is "use the logged-in user". `getAuthStatus` returns `authType` (`user`, `env`, `gh-cli`, `hmac`, `api-key`, `token`). Whether the SDK can use the credentials CLI 1.0.96 stored, and whether CLI 1.0.96 has an `auth.getStatus` method, are not confirmed.
- Telemetry: the SDK has `setTelemetryEnabled(false)` on the session options (create and resume), not on the client (legacy SDK: `setEnableSessionTelemetry(false)`). The client-wide switch is the environment variable `COPILOT_TELEMETRY_DISABLED=true`, which the script sets before Java starts.
- Agent frontmatter spelling `include-custom-instructions`: the SDK's agent model has a field `includeCustomInstructions`. The SDK source does not show the frontmatter spelling; the behaviour test shows whether it works.
- Not confirmed: `agents.directories` file-name rules, that skill commands appear in `commands.list` under the plain name, that `agents.selected` accepts an agent that came from a folder, and that CLI 1.0.96 has the `session.commands`, `session.skills`, `session.usage` and `session.metadata` methods the probe calls. The output prints what each call returns, or its error.
