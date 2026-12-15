# Slice 1c build specification

Source of truth: `../../design.md` (approved; DD-1 to DD-25) and `../../decisions.md`. This file extends `slice-1a-spec.md` and `slice-1b-spec.md`. Every rule and agreement there still holds unless a section here changes it by name. Where this file and the design disagree, the design wins; tell the lead.

Choices the design leaves open carry an ID where this file makes them. The IDs go on from 1b's: O-53 and up. Section 18 lists each one with its **Proposed** resolution. The lead decides them.

**Slice 1c delivers** (design section 8):
- **First:**
  - the stage runner on the step engine, in-process (DD-19);
  - the features list and the timeline with **Next** and override badges;
  - the live run panel with the agent list and click-through (D-060);
  - the grilling Q&A screen with export and import;
  - progress;
  - the PR panel (DD-18). Section 8's row does not name it, but stages 7 and 10 need it (section 19, item 7).
- **Then:** review pages with block comments and **Send back**; usage.
- **Under them:**
  - the Copilot engine adapter on `com.github:copilot-sdk-java` 1.0.34 (D-057), behind one interface;
  - launch and security (DD-17);
  - the guards as Java callbacks, and the permission handler (D-059);
  - installing `aisdlc-ui` through `setup`;
  - `doctor --probe` check 9, which 1b left to the UI.
- **Evals:** the SDK engine for evals, and the parity tests.

**Done when:** the whole slice runs from the UI with the same files as the CLI, and the parity evals pass. Section 17 turns this into checks.

## 1. Rules for every builder

All 1a and 1b rules hold. Added for 1c:
- **Libraries.** 1c may add only these (O-53):
  - Spring Boot 4.0.7: `spring-boot-starter-webmvc`, `spring-boot-starter-thymeleaf`, and `spring-boot-starter-webmvc-test` for tests. Thymeleaf comes at the version the Boot 4.0.7 BOM manages (3.1.5).
  - `com.github:copilot-sdk-java` 1.0.34.
  - `com.microsoft:copilot-sdk` 2.0.12, only in WP39 (O-57).
  - No Spring Security, no Actuator, no DevTools, no webjars, no JavaScript library, no CSS framework, no Markdown library.
- **Java 17 source** (`maven.compiler.release` 17) in every module, the UI included. Spring Boot 4 runs on 17.
- **No model in tests.**
  - No test starts the Copilot CLI or makes a model call.
  - Tests use the fake engine of section 13.1.
  - Code that talks to the SDK is tested offline, by building its option objects and converting fixture events.
  - A real SDK run is a test tagged `sdk`. It runs only with `-Psdk`, by hand, on the laptop, and makes no model call.
- **No network.**
  - The UI's Java process opens no outbound connection. Only the CLI child it starts talks to Copilot.
  - Tests bind only to 127.0.0.1.
  - Nothing in a page, a style sheet or a script loads from another host.
- **Secrets stay out of sight.** These never go into a log, a page, an SSE event, a file or an exception message:
  - the launch token;
  - the cookie value;
  - a step token (DD-19).

  A test captures every log line and SSE event of the end-to-end run and checks it.
- **Text from agents and documents is escaped.**
  - Templates use `th:text` only. `th:utext` is forbidden, and a test scans the templates for it.
  - Scripts insert text with `textContent` only. `innerHTML`, `outerHTML`, `insertAdjacentHTML`, `document.write`, `eval` and `new Function` are forbidden, and a test scans the scripts for them.
- **Every form works without JavaScript.** Only live streaming and copy buttons need it.
- **Files are written only through the jar's classes:** `StateStore`, `QuestionService`, `HumanActions`, `ReviewComments`, `UsageRecorder`. Controllers never write files themselves.
- **No blocking on SDK threads.** SDK callbacks return at once. The permission handler returns an incomplete future, which the developer's click completes.
- **Each module's adapter imports stay in one file.** Only `LegacySdkEngine.java` imports `com.github.copilot.*`. Only `CurrentSdkEngine.java` imports `com.microsoft.copilot.*`. A test scans the sources.
- **`PermissionHandler.APPROVE_ALL` is never used** in any module. A test scans the sources.

## 2. Layout and ownership

```text
framework/
  pom.xml                     + new modules; SDK, Boot and Jackson versions                    WP27
  aisdlc-core/                + UserHome paths for the UI; InstallInfo; FeatureState fields     WP27, WP28
  aisdlc-engine/              + reissue, attachSession, clarify review comments, HumanActions,
                                HandOff; test-jar                                                 WP27, WP28
  aisdlc-questions/           + answerFor, source constants                                       WP28
  aisdlc-watch/               + partial output and usage items in ActivityModel                   WP31
  aisdlc-copilot/       NEW   CopilotEngine interface, locator, child environment; test-jar fake  WP29
  aisdlc-copilot-legacy/ NEW  LegacySdkEngine (com.github:copilot-sdk-java 1.0.34)                WP30
  aisdlc-copilot-current/ NEW CurrentSdkEngine (com.microsoft:copilot-sdk 2.0.12; O-57)           WP39
  aisdlc-runner/        NEW   StageRunner, guards as callbacks, permission policy, activity,
                              usage; headless (UI and evals)                                      WP31, WP32
  aisdlc-ui/                  the Spring MVC app (replaces 1b's placeholder)                      WP33-WP36, WP40
  aisdlc-install/             + aisdlc-ui.cmd, stable UI jar, runtime folder, doctor UI checks    WP37
  aisdlc-probe/               + check 9 (runs the UI jar headless)                                WP37
  aisdlc-dist/                + the real UI jar                                                   WP37
  aisdlc-evals/               + sdk-run, parity, grade-build accepts AI-Model-Reported            WP38
  platform/
    plugin/skills/references/drive.md     one line: the hand-off sentence (section 6.2)         WP27
    templates/briefs/clarify.md           + {{reviewComments}}                                   WP28
    platform.yaml                         + ui keys                                              WP27
  evals/grill/Invoke-GrillEval.ps1        + -Route cli|sdk                                       WP38
  evals/grill/answers-1.yaml  NEW         scripted answers for the several-rounds eval           WP38
  evals/parity/Invoke-ParityEval.ps1 NEW  runs both routes and compares                          WP38
```

**Module dependencies:**
- `copilot` <- `core`. No SDK.
- `copilot-legacy` <- `copilot` and the 1.0.34 SDK. `copilot-current` <- `copilot` and the 2.0.12 SDK.
- `runner` <- `engine`, `watch`, `copilot`. It does not depend on an adapter. Adapters are found at run time through `java.util.ServiceLoader`.
- `ui` <- `runner`, `copilot-legacy`, `copilot-current` (when built), and Spring Boot.
- `evals` <- `runner`, `copilot-legacy`, plus what it has.
- `probe` gains no SDK dependency. Check 9 starts the UI jar in a headless mode (section 14.5).
- The tool jar (`aisdlc.jar`) still holds no SDK and no Spring (DD-16).

**Shared files have one owner.** WP27 writes every new or changed `pom.xml` in 1c, with all the dependencies later packages need. No later package edits a POM.

Java packages: `aisdlc.copilot`, `aisdlc.copilot.legacy`, `aisdlc.copilot.current`, `aisdlc.runner`, `aisdlc.runner.activity`, `aisdlc.ui`, `aisdlc.ui.security`, `aisdlc.ui.web.<screen>`.

## 3. Paths and names

New paths. WP27 adds a method to `aisdlc.core.UserHome` or `Paths` for each.

| What | Path |
|---|---|
| UI instance record | `<user home>\ui\instance.json`: `{ "pid", "port", "version", "startedAt" }`. Removed at a clean shutdown |
| Launch token files for a running UI (O-71) | `<user home>\ui\launch\<random>.json`: `{ "sha256", "expiresAt" }` |
| UI log | `<user home>\ui\ui.log`, rolled at 5 MB, 3 kept |
| Stable UI jar | `<user home>\bin\aisdlc-ui.jar` (like 1b's stable `aisdlc.jar`, O-11) |
| Engine folder for `loader.path` | `<user home>\runtime\`. Empty unless `ui.runtime.source: mirror` |
| Usage of UI runs | `.aisdlc/local/usage/<feature>.jsonl` (section 11) |
| Review comments on the clarifications | `docs/aisdlc/<feature>/reviews/clarifications.md` (developer-written) |
| Review comments on the plan | `docs/aisdlc/<feature>/reviews/plan.md` (1b, unchanged) |

- **Repo IDs in URLs:** the first 12 hex characters of the SHA-256 of the repo's normalised absolute path. A raw path never appears in a URL.
- **Agent keys in URLs:** `<sdk session id>.<ActivityModel agent key>`, URL-encoded.
- **Front end:** the UI always calls the engine with `StepEngine.FRONT_UI` (`ui`).

## 4. Configuration

New keys, in `defaults.yaml` and `platform.yaml` (WP27):

```yaml
ui:
  port: 0                        # 0 = a free port at each launch (O-73)
  openBrowser: true
  sdk: legacy                    # legacy | current; doctor --probe check 1 writes it (DD-25)
  runtime:
    source: cli                  # cli | mirror (D-053)
    cliPath: ""                  # empty = install.json's copilot.path, then PATH
    mode: in-process             # mirror only: in-process | spawned (DD-17)
  agentStep: { timeoutMinutes: 0 }          # 0 = steps.leaseMinutes
  disabledMcpServers: ["github-mcp-server", "githubiq"]   # O-68
  activity: { items: 2000, outputLines: 500 }
```

- **All `ui.*` keys are platform-only** (O-74). They describe the machine, not how a team works (design section 5). 1a and 1b already made `ui.runtime.*` platform-only; WP27 widens that to `ui.*` in `Config`.
- The probe layer (1b O-10) may still write `ui.sdk` and `ui.runtime.*`.
- **`ui.runtime.source: mirror` needs `ui.sdk: current`.** No engine JAR exists for the 1.0.34 SDK (section 19, item 6). The UI refuses to start with that pair, and names the fix.
- The UI reads these through `UiSettings`, which merges `platform.yaml` and `platform.local.yaml` only. It reads each repo's own configuration through that repo's `Engine.config()`, as the CLI does.

## 5. The Copilot engine adapter

### 5.1 The interface (WP29, `aisdlc-copilot`)

The UI, the runner and the evals see only this. A later SDK is a new class behind it.

```java
public interface CopilotEngine extends AutoCloseable {
    EngineStatus start();                                    // starts the runtime; the SDK checks the protocol here
    EngineStatus status();
    List<String> models();
    AgentSession open(SessionSpec spec, EngineListener listener);
    AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener, boolean continuePendingWork);
    void close();                                            // stop; force-stop after 10 s
}
public interface AgentSession extends AutoCloseable {
    String id();
    TurnResult send(String prompt, Duration timeout);        // returns at session.idle, an error, an abort or the timeout
    void abort();
    void close();
}
public record TurnResult(Outcome outcome, String lastMessage, String error) {
    public enum Outcome { IDLE, ERROR, ABORTED, TIMEOUT, ENGINE_STOPPED }
}
public record SessionSpec(Path workingDirectory, String agent, String model,
        List<Path> pluginDirs, List<Path> skillDirs, List<Path> agentDirs, List<Path> instructionDirs, List<Path> hookDirs,
        List<String> excludedTools, List<String> disabledMcpServers, String clientName,
        ToolGate toolGate, PermissionGate permissionGate) { }
public interface EngineListener { void event(String sessionId, JsonNode event); }   // session-log shape (5.5)

public interface ToolGate { ToolDecision decide(ToolCall call); }                   // synchronous, fast
public record ToolCall(String sessionId, String agentId, String toolName, JsonNode toolArgs, String cwd) { }
public record ToolDecision(Kind kind, String reason) { public enum Kind { NO_DECISION, DENY } }   // no ALLOW (O-60)

public interface PermissionGate { CompletionStage<PermissionReply> ask(PermissionAsk ask); }
public record PermissionAsk(String requestId, String sessionId, String toolCallId, String kind, String toolName,
        String command, String path, String url, String intention, JsonNode raw) { }
public record PermissionReply(Kind kind, String feedback) {
    public enum Kind { ALLOW_ONCE, REJECT, USER_NOT_AVAILABLE }                     // never "approve for session"
}

public record EngineStatus(String sdk, String engineVersion, int protocol, boolean authenticated, String authType) { }
public final class EngineException extends RuntimeException {
    public enum Kind { NOT_FOUND, PROTOCOL, NOT_SIGNED_IN, START_FAILED, STOPPED, AGENT_NOT_FOUND, MIRROR_NEEDS_CURRENT }
}
public interface CopilotEngineProvider {                                             // ServiceLoader
    String sdk();                                                                    // "legacy" or "current"
    CopilotEngine create(EngineConnection connection);
}
public record EngineConnection(String source, Path cliPath, String mode, Map<String, String> environment) { }
```

- `EngineFactory.create(String sdk, EngineConnection connection)` picks the provider whose `sdk()` equals `ui.sdk`. The caller reads the settings, so `aisdlc-copilot` does not depend on the UI. No provider: `EngineException` naming `ui.sdk` and `aisdlc doctor --probe`.
- The fake engine (section 13.1) is in this module's **test-jar** only. No setting can select it (O-90).

### 5.2 Finding the engine (WP29, `EngineLocator`)

- **`ui.runtime.source: cli`** (the default, D-053). The CLI path is the first that exists of:
  1. `ui.runtime.cliPath`;
  2. `install.json`'s `copilot.path` (1b, section 6.10);
  3. `copilot.exe`, then `copilot.cmd`, on `PATH`.

  None: `NOT_FOUND`, with "install the Copilot CLI or set `ui.runtime.cliPath`".
- **Version.** The locator runs `<cli> --no-auto-update --version` through 1b's `ProcessRunner` (timeout 30 s). A version not in `compatibility.yaml`'s `copilotCli` shows a warning banner; it does not stop the UI.
- **`ui.runtime.source: mirror`** (the last fallback). The engine JAR is on the class path through `-Dloader.path=<user home>\runtime` (section 14.2). It needs `ui.sdk: current` (section 4). `ui.runtime.mode` picks in-process or spawned.

### 5.3 Starting it: flags, environment, telemetry (WP30)

- **One client per UI process.** It starts at the first agent step or status page, not at launch. It stops at shutdown. `autoRestart` is off: a crash shows on screen (section 6.5).
- **The connection** (1.0.34): `RuntimeConnection.forStdio(<cli path>)`, with `CopilotClientMode.COPILOT_CLI`, as the probe ran it (laptop check 1c). The 2.x name is `forSpawnedStdio` (section 19, item 1).
- **`--no-auto-update`.** The SDK adds it itself. 1.0.34's `CliServerManager` builds `--server --no-auto-update --log-level ... --stdio` (read with `javap`). The adapter adds no other CLI argument.
- **The child's environment** (`ChildEnvironment`, WP29):
  - In 1.0.34, `CopilotClientOptions.setEnvironment(map)` **replaces** the child's environment: the SDK clears it, then puts the map (read with `javap`). A partial map would lose `PATH`, the proxy variables and the user profile.
  - So the map is a full copy of the UI process's environment, plus `COPILOT_TELEMETRY_DISABLED=true` and `COPILOT_AUTO_UPDATE=false`.
  - `aisdlc-ui.cmd` sets both variables too (section 14.3). Each covers the other.
- **Telemetry** (design section 6, Q-040):
  - SDK session telemetry is off on every session, created or resumed: `SessionConfig.setEnableSessionTelemetry(false)` and `ResumeSessionConfig.setEnableSessionTelemetry(false)` in 1.0.34. The 2.x call is `SessionGitHubOptions.setTelemetryEnabled(false)` (section 19, item 2).
  - `COPILOT_TELEMETRY_DISABLED=true` reaches only the CLI child the UI starts.
  - The developer's own CLI sessions keep the CLI's client telemetry (Q-040, D-059). Nothing user-wide changes.
  - `CopilotClientOptions.setTelemetry(TelemetryConfig)` is for OpenTelemetry export. The adapter never sets it.
- **Start-up checks**, after `start()`:
  - The SDK refuses a protocol it does not accept. The adapter turns the message into `PROTOCOL`: "this UI uses the `<sdk>` SDK, which accepts protocols X to Y; the CLI reports N. Run `aisdlc doctor --probe`."
  - `getAuthStatus()`: not authenticated gives `NOT_SIGNED_IN`, with "run `copilot login` once in a terminal". The UI never handles a token.
  - `getStatus()` gives the engine version and protocol for the status bar.

### 5.4 Session options (WP32's `SessionSpecs`; mapped by WP30)

For each `agent` answer:

| `SessionSpec` field | Value | 1.0.34 call |
|---|---|---|
| working directory | the repo root | `setWorkingDirectory` |
| agent | `answer.agent.name`, qualified (`aisdlc:griller`; laptop checks 3b, 4b) | `setAgent` |
| model | `answer.agent.model` (the tier model, D-058) | `setModel` |
| plugin folders | the rendered platform plugin and team kit plugin from `install.json` (O-59) | `setPluginDirectories` |
| repo skills, agents | `.github/skills`, `.github/agents` when they exist | `setSkillDirectories`, `setAgentDirectories` |
| repo instructions | `.github/instructions` when it exists (design 4.3) | `setInstructionDirectories` |
| repo hook files | `.github/hooks` when it exists (design 4.4) | `setHookDirectories` |
| tool gate | the guards as a Java callback (section 7.1) | `setHooks(new SessionHooks().setOnPreToolUse(...))` |
| permission gate | section 7.2 | `setOnPermissionRequest` |
| events | section 5.5 | `setOnEvent` |
| telemetry | always off | `setEnableSessionTelemetry(false)` |
| excluded tools | `guards.webTools` (O-68) | `setExcludedTools` |
| MCP servers | none added; `ui.disabledMcpServers` disabled | `setDisabledMcpServers` |
| subagent events | on, so the panel sees nested agents | `setIncludeSubAgentStreamingEvents(true)` |
| streaming | on; deltas are dropped (O-88) | `setStreaming(true)` |
| client name | `aisdlc-ui` | `setClientName` |

Not set, on purpose:
- No user-input, elicitation, exit-plan or auto-mode handler. Agents cannot ask the developer anything (DD-3, DD-7; O-67).
- No `setCopilotHome`, so the CLI's own sign-in is used (laptop check 1d).
- No `setPermissionMode`, no `setCustomAgents`, no `setMcpServers`.

### 5.5 Events (WP30)

- The adapter turns each SDK `SessionEvent` into a JSON object of the session-log shape: `{ "type", "id", "timestamp", "parentId", "data": { ... } }`. It uses an `ObjectMapper` set up like the SDK's (Java time module; unknown properties ignored).
- The generated event classes and the CLI's `events.jsonl` share one schema: `toolCallId`, `toolName`, `arguments`, `parentToolCallId`, `agentName`, `model`, `success`. So the same `ActivityModel` folds both (D-060).
- Kinds the runner uses:
  - `session.idle`, `session.error`, `abort`, `session.shutdown`: the turn's end;
  - `assistant.usage`: `model`, `inputTokens`, `outputTokens`, `cacheReadTokens`, `cacheWriteTokens`, `reasoningTokens`, `cost` (laptop check 9b);
  - `tool.execution_partial_result`: `toolCallId`, `partialOutput`, a shell command's output as it arrives (D-060);
  - `subagent.started`, `tool.execution_start` with `parentToolCallId`.
- `assistant.message_delta` events are dropped (O-88).

### 5.6 Resume (design DD-17, section 9 item 9)

- Every resume supplies every option of section 5.4 again, as the SDK requires on a cold resume. Laptop check 9c was confounded, so this stays until a clean run shows otherwise.
- `ResumeSessionConfig.setContinuePendingWork(true)` asks the engine to carry on an interrupted turn.
- The order the runner tries is in section 6.4.

### 5.7 The two adapter classes

- **`LegacySdkEngine`** (WP30): `com.github:copilot-sdk-java` 1.0.34. It is the one the UI uses with CLI 1.0.96, which reports protocol 3 (D-057).
- **`CurrentSdkEngine`** (WP39; O-57): `com.microsoft:copilot-sdk` 2.0.12. It is needed for a CLI that reports protocol 4, and for the `mirror` route.
  - `forSpawnedStdio(path)`, or `forInProcess()` and `forSpawnedStdio()` with no path for `mirror`;
  - `CopilotClientMode.CODING_AGENT`;
  - the grouped options of the probe's v2 adapter.
- Both are tested by one shared contract test in `aisdlc-copilot`'s test-jar (`CopilotEngineContract`), run offline against their option objects.
- The two SDKs use different packages, so both can sit in the UI jar. `ui.sdk` picks one at start.

## 6. The stage runner (DD-19; WP32, `aisdlc-runner`)

### 6.1 Shape

```java
public final class StageRunner {
    public StageRunner(Engine repo, Supplier<CopilotEngine> engine, PermissionBroker permissions, AskBroker asks,
                       RunEvents events, RunnerSettings settings);
    public RunView start(String feature, boolean batch);            // step(), then carry out answers on the runner thread
    public RunView answered(String feature, String stepId);         // the developer recorded the answer to an ask
    public RunView choose(String feature, String stepId, String choice, String text);   // typed asks (1b 8.1)
    public RunView retry(String feature);                           // a new session for the same open step
    public RunView resume(String feature);                          // after a UI restart (6.4)
    public RunView stopAgent(String feature);                       // abort the session; the step stays open
    public String abandon(String feature, boolean adopt);           // StepEngine.abandon, a human button
    public RunView view(String feature);
}
public record RunView(String feature, Status status, Answer answer, String agent, String sdkSessionId,
                      String reason, Instant since) {
    public enum Status { IDLE, STEPPING, AGENT_RUNNING, WAITING_FOR_DEVELOPER, WAITING_FOR_APPROVAL,
                         HELD_ELSEWHERE, ENGINE_PROBLEM, NEEDS_RESUME }
}
public interface AskBroker { AskReply onAsk(String feature, Answer ask); }   // UI: WAIT; evals: an answer now
public interface PermissionBroker {
    CompletionStage<PermissionReply> decide(String feature, PermissionAsk ask, PermissionOffer offer);
    void runEnded(String feature);
}
public interface RunEvents {   // never carries a token
    void answer(String feature, RunView view);
    void item(String feature, ItemView item);
    void agents(String feature, List<AgentView> agents);
    void permission(String feature, PendingPermission p);
    void build(String feature, String line, boolean important);
    void usage(String feature, UsageLine line);
}
```

- **One runner thread per repo.** The engine allows one open run per repo (1a's `refuseWhenAnotherFeatureRuns`). Controller calls only queue work.
- `RunView.answer` is a copy of the engine's `Answer` with `token` set to null.
- `ConflictException` from the state store: read again and retry once, then show the message.

### 6.2 What each answer becomes

| Answer | The runner | On screen |
|---|---|---|
| `agent` | Keeps `{id, token}` in memory only. Opens **one** SDK session: `answer.agent.name` selected, `answer.agent.model`, prompt `HandOff.prompt(answer.agent.brief)`. Records the session ID with `StepEngine.attachSession`. Waits for the turn's end (timeout `ui.agentStep.timeoutMinutes`). Then reports with `after(feature, id, token, "ui", batch, new AfterReport(null, null, reportedModel))`, closes the session, and carries out the next answer | Timeline: "griller is working", with a link to the live run panel |
| `ask`, a question (1a shape) | Asks the `AskBroker`. The UI's broker answers WAIT; the runner parks | Q&A screen, with that question first. The developer answers or accepts, then the runner reports with `after` |
| `ask` with a type (`patch`, `files`, `tests`; 1b 8.1) | The same | Timeline decision panel: `prompt`, `detail` (escaped, monospace), `choices` as buttons, a text field for `needsText`. The runner reports with `AfterReport(choice, text, null)`. No text file is needed in-process |
| `human` | Ends the run. Tells the permission broker the run ended | Timeline: the action, with its button where one exists (6.7) |
| `stop` | Ends the run | Timeline: the reason, each failure, and `stop.options` as buttons (6.7) |
| `done` | Ends the run | Timeline: **Next**, highlighted |

- **The hand-off sentence** (O-69). `aisdlc.engine.HandOff.prompt(brief)` returns `Read the brief file at <brief> and follow it.`, with the brief's repo-relative path. `drive.md` says the same words, so both front ends hand over the same text (WP27 changes that one line).
- **The reported model** is the `model` of the session's last `assistant.usage` event that has no `parentToolCallId`. It feeds the `AI-Model-Reported` trailer (design 4.5; 1b 11.1).
- **Batch.** The UI never asks for `--batch`. Only the evals do (section 12).
- **Next** (`Lifecycle.advance`) is a button (section 9.4). After a successful advance the runner starts the next stage at once, as the CLI's `next` skill does (O-87).

### 6.3 Tokens, leases, and the CLI holding the run

- **Tokens.**
  - The step token lives only in the runner's memory, for the open step.
  - It is never written, logged, shown or sent in an event. Only the step ID is shown.
  - Lost tokens are handled by section 6.4, never by storing the token.
- **Leases.**
  - The engine leases each `agent` answer to front end `ui` (DD-19, N-5).
  - WP28 also records the UI's process ID in the open step (`openStep.pid`), as N-5 asks ("the CLI or the UI, and its process").
- **The CLI holds the open step.** `step` is refused ("running elsewhere since ..."). The runner shows `HELD_ELSEWHERE` with the engine's message. The timeline then offers:
  - **Watch it:** the newest live terminal session of the repo, in the live run panel (section 10.3);
  - **Abandon it:** `StepEngine.abandon`, a human button, behind a confirmation that the terminal session has ended. **Keep its work** sets `adopt` (N-20).
- **A precheck runs from the CLI** (`mechanical` set, 1b 8.3): the same banner, with the build lines from `.aisdlc/local/logs/current.json` (section 10.4).
- **Another feature's run is open** in the same repo: the engine's message, with a link to that feature.
- **The UI holds the run and the developer types a skill in the CLI.** The CLI's `step` is refused with "running elsewhere". The driver says so (1a).
- **The developer runs `aisdlc step --abandon` in a terminal** while the UI runs an agent. The UI's `after` is refused. The runner aborts its session and shows "abandoned from a terminal".

### 6.4 Resuming after the UI stopped (design DD-17 "Resuming"; O-62, O-64)

An open `ui` agent step whose token the runner does not hold (the UI restarted) shows `NEEDS_RESUME`, with **Resume** and **Abandon**.

**Resume** does this:
1. `StepEngine.reissue(feature, "ui", pid)` (WP28):
   - It gives the open step a new token, and the old one stops working. It records `step.reissued` in the history.
   - It refuses when the step is held by the CLI, or by another UI process that is still alive.
   - It is reachable only in-process, behind this button. No CLI command calls it, so an agent cannot get a token from it (N-4).
2. If the open step has an `sdkSessionId`: `resume(id, spec, listener, continuePendingWork: true)`. Then wait for the turn's end, as in 6.2.
3. If the resume fails (the session is unknown, or it errors): open a new session for the same step and the same brief, and record `step.session` again. Results come from files, so a fresh session is safe (DD-19).
4. Report as in 6.2.

The live panel's history after a restart comes from the CLI child's own session log, when it exists (O-80; laptop check L9).

### 6.5 Errors

| What happens | The runner | Step |
|---|---|---|
| The engine cannot start (`NOT_FOUND`, `PROTOCOL`, `NOT_SIGNED_IN`, `START_FAILED`) | `ENGINE_PROBLEM`, with the fix | stays open; **Retry** or **Abandon** |
| `AGENT_NOT_FOUND` (the selected agent is not loaded) | `ENGINE_PROBLEM`: "the agent `<name>` was not found; run `aisdlc setup` or check `agents.<stage>`" | stays open |
| The turn ends with `session.error` or `abort`, or the timeout | **No report** (the jar would read half-written files). `ENGINE_PROBLEM` with the error's first line | stays open; **Retry** (a new session) or **Abandon** |
| The CLI child exits (turn outcome `ENGINE_STOPPED`) | `ENGINE_PROBLEM`; the client is started again on **Retry** | stays open; **Retry** |
| **Stop agent** (the developer) | `abort()`; then as above | stays open |
| `after` is refused (no open step, wrong token) | shows the engine's message; aborts the session | as the engine left it |

### 6.6 Engine additions (WP28)

- `StepEngine.reissue(String feature, String frontEnd, long pid)`: as in 6.4.
- `StepEngine.attachSession(String feature, String stepId, String sdkSessionId, long pid)`:
  - sets `openStep.sdkSessionId` and `openStep.pid`;
  - adds `step.session` to the history, so the state keeps the SDK session IDs (DD-9);
  - is refused unless the step is open on front end `ui`.
- `FeatureState.OpenStep` gains `sdkSessionId` and `pid`, and `FeatureState.clarify` gains `commentsSha256`. All are optional, so the schema stays 2. A 1b jar that writes the file drops them, which loses only the resume shortcut and one comment re-run.
- **Clarify review comments** (O-78). Stage 5, before 1a's loop:
  - if `reviews/clarifications.md` exists and its SHA-256 differs from `clarify.commentsSha256`, answer `agent` griller with brief `clarify` and `{{reviewComments}}` set to that file's text;
  - store the hash when the step is issued;
  - this run is not counted in `clarify.attempts`, like 1b's plan comments (O-39).
- `HandOff.prompt(String briefPath)` (WP27).
- **`HumanActions`** (O-87): one facade with one method per button that runs a jar command. Each calls the service the CLI command class calls, and records exactly what that command records. The CLI classes do not change.

### 6.7 Buttons that run jar commands

Human-only commands (DD-5) are buttons in the UI. Each sits behind a confirmation. Agents can reach none of them: they have no cookie (section 8), and the permission handler refuses the command forms (section 7).

| Command (DD-5 and 1b section 7) | `HumanActions` method | Where |
|---|---|---|
| `state advance [--override]` | `advance(feature, overrideReason)` | Timeline **Next**; failures shown; "Go on anyway" needs a reason; a blocking check refuses |
| `state skip <stage>` | `skip(feature, stage, reason)` | Timeline, per stage |
| `mode full` | `modeFull(feature)` | Timeline, understand mode at stage 5 complete |
| `step --abandon [--adopt]` | `StageRunner.abandon` | Timeline banner |
| `questions import` | `questionsImport(feature, markdown)` | Q&A |
| `precheck --force` | `precheckForce(feature, listener)` | Progress, per phase; build lines stream |
| `task done --by-hand` | `taskDoneByHand(feature, task)` | Timeline stop options; progress |
| `plan revise [--split]` | `planRevise(feature, reason)`, `planSplit(feature, task, reason)` | Review page **Send back** (plan, after the lock); timeline stop options |
| `state accept-edit` | `acceptEdit(feature, file, reason)` | Timeline, on a `hand-edit` stop |
| `pr record`, `pr merged` | `prRecord(...)`, `prMerged(feature, number, outcome)` | PR panel |

Other `human` actions:

| `human.action` | On screen |
|---|---|
| `advance` | **Next** |
| `run-command` for ingest or pin | a path field and a button: `ingest(feature, docx)` or `contractPin(feature, file, name)` |
| `run-command`, any other | the command with a copy button |
| `export-questions` | **Export** on the Q&A screen |
| `commit-or-stash`, `switch-branch`, `resolve-conflict`, `switch-back` | the message, the command with a copy button, and **Check again** (a new `step`) |
| `open-pr`, `retarget` | the PR panel |
| `restack` | **Restack** (`restack(feature, onto)`). The jar pushes with lease, as `aisdlc restack` does (1b 11.5) |
| `run-precheck` | **Run the precheck** (1b 9.7's fallback), with the build lines |

## 7. Guards and permissions in UI sessions

### 7.1 The guards as a Java callback (design 4.4, DD-15 layer 5; WP32's `GuardToolGate`)

For each `preToolUse` callback:
1. Build the CLI's hook JSON from the SDK input: `{ sessionId, timestamp, cwd, toolName, toolArgs }`.
2. Parse it with 1a's `HookInput.parse`, then call `GuardRules.decide(input, RepoContext.of(repoRoot, clock))`.
3. Map the decision:

   | `GuardRules` | Callback returns |
   |---|---|
   | `deny(reason)` | `PreToolUseHookOutput.deny(reason)` |
   | `ask(reason)`, a human-only command | `deny("only the developer may run this; use the button in the aisdlc UI. " + reason)` |
   | `allow` | a completed future of `null`: **no decision**. Never `PreToolUseHookOutput.allow()`, which could approve the call and skip the permission handler (O-60) |
4. Any exception: `deny("the aisdlc guard failed: ...")`. It fails closed, as the file form does when a hook errors (laptop check 7a).

- **Each agent is its session's own agent** (DD-19, R-5), so the callback sees every call. A subagent's calls should come through it too; laptop check L6 confirms it.
- **The repo's installed file guard also runs.** SDK sessions load the repo's hooks (laptop check 6a), and `aisdlc start` installed the `java` form in `.github/copilot/settings.local.json`. Both decide by the same rules. Both are kept (O-61; laptop check L11).
- **While the UI runs a stage, normal Copilot in the same repo is limited the same way**, because the engine writes `guard.json` as for the CLI (design 4.4).

### 7.2 The permission handler (D-059; WP32's `PermissionPolicy`, WP34's `ScreenPermissionBroker`)

For each permission request:
1. **Read the request tolerantly.**
   - In 1.0.34, `PermissionRequest` has `getKind()` and `getToolCallId()`. The rest is in `getExtensionData()`.
   - `PermissionAsk` takes the command text from `fullCommandText`, `commandText`, `command` or `commands`; the path from `fileName` or `path`; and `url` and `intention`. These are the field names 1a's `ActivityModel` already reads; laptop check L7 records the real ones.
   - `PermissionInvocation.getSessionId()` gives the session.
2. **Refuse the hard limits and human-only commands. They are not shown.**
   - Build a `HookInput` for the request. The tool name is `powershell` for `shell`, `edit` for `write`, `view` for `read`, `web_fetch` for `url`, and the tool name for `mcp`.
   - Run `GuardRules.decide`.
   - `deny` or `ask` → `REJECT` with the reason.
   - The refusal shows in the agent's activity as "refused by the guard".
3. **A choice the developer already made for this run** (section 7.3) → `ALLOW_ONCE`. The activity shows "allowed: your choice for this run".
4. **Everything else goes to the developer.**
   - The broker keeps the request, shows a banner on every page (section 9.11), and lists it in the live run panel.
   - It offers: **Allow once**, **Allow for the rest of this run** (with the scope written on the button), and **Deny**, with an optional reason the agent will see.
   - The future completes on the click. Nothing is approved automatically.
5. **No timeout** (O-66). A request waits until the developer answers, the run is abandoned, or the UI shuts down. At shutdown, every waiting request gets `USER_NOT_AVAILABLE`.

### 7.3 "Allow for the rest of this run" (O-65)

The run is the driver run: from the first `agent` or `ask` answer to `human`, `stop` or `done` (DD-19). Choices are kept in memory and dropped when the run ends or is abandoned.

| Request kind | Scope offered |
|---|---|
| `shell`, an `aisdlc` command | every call of that command, for example "all `aisdlc test` calls". The guard has already limited which `aisdlc` commands each role may run (1b section 7) |
| `shell`, any other | this exact command, whitespace folded |
| `write` | this file, or every file inside the repo. The guard still refuses protected paths before this point |
| `read` | this path, or every path inside the repo |
| `url`, `mcp`, anything else | none: **Allow once** only |

### 7.4 What agents cannot do in a UI session

- Ask the developer anything. No user-input handler is registered (O-67). An agent that needs an answer raises a question with `aisdlc questions add`, as in the CLI.
- Use web tools. They are excluded from the session (`setExcludedTools`), the built-in GitHub MCP servers are disabled, and the guard denies them too (O-68).
- Reach the UI's endpoints. They hold no cookie, and network commands are refused during runs (section 8.4).
- Report their own step, or get a token (sections 6.3 and 6.4).

## 8. Launch and security (DD-17, R-23; WP33)

### 8.1 The command

`aisdlc-ui [--repo <dir>] [--port <n>] [--no-browser]`:
- `--repo`: the repo to open first. Default: the current folder, when it is inside a git repo.
- `--port` overrides `ui.port`.
- `--no-browser` prints the launch URL instead of opening it. It is for tests, and for when the browser cannot be opened.

### 8.2 Start

1. Read `UiSettings`. Refuse `mirror` with `legacy` (section 4).
2. If `instance.json` names a live process: run the second-launch path (8.5) and exit.
3. Start Spring Boot:
   - bound to **`127.0.0.1`** only (`server.address`). The address is fixed in code, not configurable, and a test checks it;
   - port `ui.port` (0 = free);
   - no banner; error pages without stack traces; Thymeleaf cache on.
4. On `WebServerInitializedEvent`:
   - write `instance.json`;
   - make the launch token: 32 random bytes as hex, from `SecureRandom`. Keep only its SHA-256, valid for one use within 5 minutes.
5. Open the browser at `http://127.0.0.1:<port>/launch?t=<token>` (O-72):
   - on Windows: `rundll32.exe url.dll,FileProtocolHandler <url>`, through `ProcessBuilder`, with no shell;
   - elsewhere: `xdg-open` or `open`.

   The token is in that URL only (R-23). It is printed only with `--no-browser`.
6. Print one line: "aisdlc UI running at http://127.0.0.1:<port>/ (close this window to stop it)". No token.

### 8.3 Token and cookie

- `GET /launch?t=<token>`:
  - checks the token against the start token and any launch files (8.5), and consumes it;
  - sets the cookie `aisdlc_ui` = 32 random bytes as hex: `HttpOnly`, `SameSite=Strict`, `Path=/`, no `Max-Age` (a session cookie). It is not `Secure`, because the page is plain http on loopback;
  - answers `303` to `/`. The token leaves the address bar.
- The server keeps only the SHA-256 of each cookie it issued, in memory. A restart of the UI makes every cookie invalid, so a new launch is needed.
- A used, unknown or expired token: `401`, with "start the UI with `aisdlc-ui`".

### 8.4 Every request (`AccessFilter`, `SecurityHeadersFilter`)

- **Cookie on every route** except `/launch` and `/favicon.ico`: pages, assets, SSE and actions all need it (O-70). DD-17 asks it only for state changes. Reads are covered too, because a page fetched by another local page or a rebinding name would otherwise leak features and questions.
- **Host check.** The `Host` header must be `127.0.0.1:<port>`. Anything else gets `421`. This stops DNS rebinding.
- **Origin check on every non-GET.** `Origin` must be `http://127.0.0.1:<port>`. If it is absent, `Referer` must start with it. Otherwise `403`. Together with `SameSite=Strict`, this stops cross-site form posts. No CSRF token is added.
- **Headers on every answer:**
  - `Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'`;
  - `X-Content-Type-Options: nosniff`;
  - `X-Frame-Options: DENY`;
  - `Referrer-Policy: no-referrer`;
  - `Cache-Control: no-store` on pages and SSE.
- No CORS headers are ever sent.
- **Not in the way of agents:** the guards refuse network commands during runs, local ones included (DD-17, DD-15). And an agent's shell holds no cookie, so a page it fetches gives it nothing.
- **Cookies are per host, not per port.** Another local server on 127.0.0.1 could receive the cookie if the browser visited it. This is accepted for a single-user loopback app (O-70).

### 8.5 Second launch (O-71)

`aisdlc-ui` with a live instance does not start a second server:
1. Write `<user home>\ui\launch\<random>.json`, holding the SHA-256 of a new one-time token, valid for 2 minutes.
2. Open the browser at the running instance's `/launch?t=<new token>`.
3. Exit 0.

The running UI checks launch files only on `/launch`, deletes each one it uses, and deletes expired ones.

A stale `instance.json` (its process is gone) is removed, and the launch goes on normally.

### 8.6 Shutdown

- **Stop the UI** (`POST /shutdown`, behind a confirmation) or Ctrl+C in its window:
  1. waiting permission requests get `USER_NOT_AVAILABLE`;
  2. running sessions are left; the client stops, which ends the CLI child;
  3. `instance.json` is removed.
- An open agent step stays open. **Resume** picks it up after the next start (6.4).

## 9. Screens

### 9.1 View technology (O-54)

- **Spring MVC with Thymeleaf**, rendered on the server.
  - Thymeleaf escapes by default with `th:text`.
  - Its fragments give each screen's parts without a client framework.
  - Boot 4.0.7 manages it.
- **A little plain JavaScript**, in a few files of their own (ES2017, no modules, no build step):
  - `app.js` (WP33): `aisdlc.stream(url, handlers)` over `EventSource`, which reconnects itself and sends `Last-Event-ID`; copy buttons through `navigator.clipboard.writeText` (127.0.0.1 counts as a secure context); `data-confirm` on forms; the approval banner.
  - `live.js` (WP34): renders items and the agent list.
  - `review.js` (WP36): opens a block's comment form.
- **Assets** are under `src/main/resources/static/`, served from the jar. No CDN, no web fonts: system fonts only. Icons are inline SVG in the templates.
- **Layout** (WP33): a top bar with the repo, the feature, the engine status (SDK, CLI version, protocol, signed in) and the approval banner. Then the screen. Every page links to the feature's timeline, live panel, Q&A, progress, PR panel, reviews and usage.

### 9.2 The screens at a glance

> **Changed by the UI redesign (December 2026; build-journal.md, "UI redesign", steps 0 to 11).** The routes below that change something are as they were. The screens are laid out anew, and sections 9.3 to 9.11 describe the engine calls behind them, not their look:
>
> | Now | Address | What it took in |
> |---|---|---|
> | Features; How a feature moves | `GET /`; `GET /how-it-works` | 9.3 |
> | A page for each stage, beside the list of the 12 stages | `GET F/` (the current stage), `GET F/stages/{n}?phase=&track=` | the timeline (9.4), Q&A (9.6), the reviews (9.8), Progress (9.9), and slice 2's Inputs and Retro. Their old `GET` addresses redirect to the stage, with the query kept |
> | The proofs, read-only | `GET F/briefs/{id}`, `F/runs/{step}`, `F/checks/{id}`, `F/tests/{id}`, `F/attempts/{work}/{n}` | new |
> | Audit trail | `GET F/audit?who=&show=&stage=&all=`, `F/audit/export` | new |
> | Documents | `GET F/documents?doc=`, `F/documents/{id}`, `F/documents/{id}/compare?from=&to=` | new |
> | Pull requests | `GET F/pr` | 9.7 |
> | Usage and cost | `GET F/usage` | 9.10, without premium requests |
> | The measures as a file | `GET F/measures.json` | `aisdlc report --measures --export` |
>
> New records: `.aisdlc/local/approvals/<feature>.jsonl` (the runner's `ApprovalLog`), the history events `question.answered` and `document.written`, and the refs `refs/aisdlc/docs/<feature>/<document>/<n>`.

Base path for a feature: `/r/{repo}/f/{feature}` (section 3).

| Screen | URL | Data from | Writes |
|---|---|---|---|
| Features list | `GET /`; `POST /r/{repo}/features` | `RepoRegistry`; per repo `Engine.store().list()`, `FeatureState`, `StatusService.report` | start form: `StartService.start` (feature folder, branch, state, guards) |
| Timeline | `GET .../`; `POST .../run`, `next`, `skip`, `abandon`, `resume`, `retry`, `stop-agent`, `check-again`, `human/{action}` | `Stages`, `FeatureState`, `RunView` | through the engine and `HumanActions` |
| Live run panel | `GET .../live`; `GET .../live/stream` (SSE); `GET .../live/agents/{key}`; `GET .../live/agents/{key}/stream` (SSE) | `RunActivity` (section 10) | nothing |
| Approvals | `POST /approvals/{requestId}` with `once`, `run` or `deny` | `ScreenPermissionBroker` | nothing (memory only) |
| Terminal sessions | `GET /r/{repo}/sessions`; `GET /r/{repo}/sessions/{id}`; `.../stream` | `SessionFinder`, `SessionLog`, `HookFeed` (1a) | nothing; the Copilot folder is read only |
| Q&A | `GET .../questions`; `POST .../questions/{qid}/answer`, `accept`, `answer-for`; `POST .../questions/export`; `POST .../questions/import`; `POST .../decisions/{stepId}` | `QuestionService` | `questions.json` and `questions.md`; export sets `exportedAt` |
| PR panel | `GET .../pr`; `POST .../pr/record`, `merged`, `retargeted`, `status` | 1b `PrService`, state `prs` | state `prs` |
| Review pages | `GET .../review/clarifications`, `.../review/plan`; `POST .../review/{doc}/comments`, `send-back` | the document; `ReviewComments` | `reviews/<doc>.md`; for the plan after its lock, `plan.pendingRevise` |
| Progress | `GET .../progress` | `StatusService.report` (`phases`, `work`, `prs`, `fix`, `redUntil`) | nothing |
| Usage | `GET .../usage` | `.aisdlc/local/usage/<feature>.jsonl` | nothing |
| Notifications | `GET /notifications/stream` (SSE) | waiting approvals and run states, all repos | nothing |
| Launch, health, shutdown | `GET /launch`, `GET /health`, `POST /shutdown` | | `instance.json` |

Each POST redirects to its page (POST, redirect, GET) and shows a one-line result.

### 9.3 Features list (WP34)

- **Repos** (O-74): those in `<user home>\repos.json` (1b O-16), plus the launch repo. They are shown by path; IDs are used in URLs.
- **Per feature:** name, mode, stage name, the open run (front end, since, lease end), waiting approvals, last change.
- **Start a feature:** name, mode (`full`, `understand`, `quick`). For `quick`: the one-line description and "Does this change the API?" (1b 8.10). It calls `StartService` in-process, with no description file.
- **`UiEngines.forRepo(root)`** builds each repo's `Engine` with the **stable `aisdlc.jar` from `install.json`**, not the running jar (O-75). Otherwise the guards installed by `start` would name the UI jar. With no `install.json`, **Start** is refused with "run `aisdlc setup`".

### 9.4 Timeline (WP34)

- **One row per stage** of the feature's mode:
  - the name and status: done, current, skipped, not reached;
  - badges: **override** (check, reason, when), **skipped** (reason), and from 1b **red until `<task>`** and **fix open**.
- **The current stage's box** shows `RunView`:
  - the agent at work, with a link to the live panel;
  - a decision panel (6.2);
  - a human action (6.7);
  - a stop (reason, failures, options);
  - done;
  - or a banner for `HELD_ELSEWHERE`, `ENGINE_PROBLEM` or `NEEDS_RESUME`.
- **The main button** is one of **Run**, **Continue**, **Check again**, **Resume** or **Next**:
  - **Run** and **Continue** call `StageRunner.start`;
  - **Next** is always present, and highlighted at `done`. With failing exit checks it shows them and asks for a reason to go on (DD-8);
  - understand mode at its end offers **Continue into full** (`mode full`).
- **Writes:** only through the engine and `HumanActions`.

### 9.5 Live run panel (D-060; WP34)

- **Agent list:** each agent of the run, the newest first.
  - Each agent step's SDK session gives one entry: the selected agent, labelled with its short name (`griller`, `builder`), not `main`.
  - Each subagent under it gives one more.
  - Per entry: name, model, state (running, done, failed), tool calls, time taken.
- **The stream:** one line per item, as `aisdlc watch` prints it: time, agent, tool and summary, or a message's first words, or an approval. Build lines are labelled `build` (1b 9.8): important lines by default, all with **Show all**.
- **Click-through:** a click on an agent opens `.../live/agents/{key}`. It streams only that agent's items, **with a shell command's output as it arrives** (`tool.execution_partial_result`), grouped under its tool call.
- **Waiting approvals** show at the top, with their three buttons.
- **Without JavaScript:** a snapshot of the last 200 items, with **Refresh**.
- **Writes:** nothing.

### 9.6 Grilling Q&A (DD-5, DD-6; WP35)

- **Lists:**
  - **For you:** the developer's open questions. An open `ask` is first and marked "the workflow is waiting for this answer".
  - **For a BA or API designer:** export state, and answers received.
  - **Answered**, with status and source.
- **Per question:** the question, why it matters, the recommended answer, blocking, stakes, refs.
- **Answer.** A text area, then `QuestionService.answer(id, text, vsAssumption)`.
  - The words are recorded as typed, with `by: developer` and source `developer, in the UI` (O-76).
  - After a late answer (stage 6 or later), the form asks "as assumed" or "different" (DD-11; 1b 8.9).
- **Accept the recommended answer:** `acceptRecommended(id)`.
- **Record an answer for someone else:** `QuestionService.answerFor(id, text, by, vsAssumption)` (WP28). It needs the answerer's name, and records source `entered in the UI` (DD-5: "the UI's Q&A screen, run by a human"). It is the in-UI form of `questions import`, so it is human-only.
- **Export** (POST): `QuestionService.export()`. It downloads `questions-<feature>.md` and sets `exportedAt`. **Import**: upload the returned file (at most 1 MB). `HumanActions.questionsImport` runs, and the page shows imported, unchanged, pending and skipped.
- **Reporting.** When the answered question is the open `ask`, the controller calls `StageRunner.answered`, which reports with `after`.
- **Decisions** (`patch`, `files`, `tests`) are posted to `.../decisions/{stepId}`, which calls `StageRunner.choose`.
- **Writes:** `questions.json` and `questions.md`, through `QuestionService` only.

### 9.7 PR panel (DD-18; WP35)

- **Per PR** of the feature (plan, then each phase): branch, target, prepared, recorded number, merge state, outcome.
- **The prepared PR** (1b `PrView`):
  - **Open in ADO** (`target="_blank" rel="noopener noreferrer"`). When the remote is not ADO there is no link, and the panel names both branches to pick by hand (O-41);
  - the title and description, each with **Copy**;
  - DD-18's four steps.
- **Forms:**
  - PR number → `prRecord`;
  - retargeted → `prRecord(..., retargeted)`;
  - merged, with outcome `as-is`, `minor`, `major` or `abandoned` → `prMerged`;
  - **Check merges** → `PrService.status`.
- **The retarget steps** after a merge below, with **Restack onto `<target>`**.
- **Writes:** state `prs`, through `PrService` only.

### 9.8 Review pages with block comments and Send back (DD-7, DD-20; WP36)

- **Documents:** `clarifications.md` and `plan.md` only. `{doc}` is checked against those two names.
- **Blocks** (`DocBlocks`): the file is split into headings, paragraphs, list items, table rows and fenced code. Each block is shown as escaped text with light styling. No Markdown is turned into HTML (O-77).
- **Anchors:** the item ID when the block holds one (`C-001`, `D-001`, `A-001`, `X-001`, `FR-01`, `P1`, `P1-T2`). Otherwise `<heading-slug>#<n>`.
- **Comment on a block.** `ReviewComments.add(feature, doc, anchor, text)` appends to `reviews/<doc>.md`:

  ```markdown
  ### On P1-T2: <first 80 characters of the block, one line>
  - At: 2026-12-13T10:00:00Z

  <the comment, as typed>
  ```

  This stays free Markdown, as 1b's O-39 reads it.
- **Existing comments** show beside their blocks. Comments the UI cannot match to a block (written by hand) are listed at the end.
- **Send back:**

  | Document | Stage | What it does |
  |---|---|---|
  | `plan.md` | 6 (before the lock) | runs `step`. 1b's plan stage re-runs the planner because the comments' hash changed (1b 8.4, rule 4) |
  | `plan.md` | 7 or later (locked) | `HumanActions.planRevise(feature, "review comments")`, which is `aisdlc plan revise` (DD-20's first reason), then `step` |
  | `clarifications.md` | 5 | runs `step`. WP28's new rule re-runs the griller with the comments (6.6) |
  | `clarifications.md` | 6 or later (locked) | no Send back (O-78). The page explains the lock, and offers **Raise as a question**: the comment becomes a developer question through `QuestionService.add`, which the developer then answers. A late answer opens the griller run DD-20 allows |
- **Writes:** `reviews/<doc>.md`; for the plan after its lock, `plan.pendingRevise`; for a raised question, `questions.json`.

### 9.9 Progress (WP35)

- **Per phase:** branch, PR number and state, review rounds, open findings by severity.
- **Per task:** ID, title, ticked, attempts (n of max), finished by, escalated, last result with its precheck ID.
- **Red until `<task>`**, an open fix, and an open run with **Resume** when one is needed (D-044: "a progress view with resume").
- **Writes:** nothing, except through `precheckForce` and `taskDoneByHand`.

### 9.10 Usage (D-044; WP36)

- **Per stage and per agent step:** agent, model, input, output, cache-read and reasoning tokens, the cost Copilot reports, and time taken. The data is `usage.jsonl` (section 11).
- Totals per stage and per feature.
- **Terminal runs** (O-79, best effort): for the repo's terminal sessions, the totals of their `assistant.usage` or `session.usage_record` lines, when the session log has them. They are marked "from the CLI's session log".
- **Writes:** nothing.

### 9.11 Notifications

- Every page subscribes to `/notifications/stream`.
- A waiting approval shows a banner, "An agent is waiting for your approval", with a link. The page title gets a `(!)` prefix.
- Run state changes refresh the timeline's box.

## 10. Live activity (WP31)

### 10.1 `aisdlc-watch` changes

- `Item.Kind` gains:
  - `OUTPUT`, from `tool.execution_partial_result`: the tool call's ID, and the text cut to 400 characters per line;
  - `USAGE`, from `assistant.usage`.
- `ActivityModel`:
  - handles both, and adds per-agent token totals to `Agent`;
  - treats `session.idle` as "the turn ended". It is not shown.
- `TextRenderer` (`aisdlc watch`) ignores `OUTPUT` and `USAGE`, except `USAGE` with `--verbose`. Its tests stay green.

### 10.2 `RunActivity` (`aisdlc.runner.activity`)

- **One per feature run.** It keeps one `ActivityModel` per SDK session (a "track"), the run's items in a ring buffer (`ui.activity.items`), and per tool call the last `ui.activity.outputLines` output lines.
- **Each item gets a sequence number,** which is its SSE `id`. A reconnect with `Last-Event-ID` gets every later item still in the buffer.
- **`ItemView`:** `{ seq, time, agentKey, label, kind, tool, summary, ok, detail, ms }`. Summaries come from 1a's `Summaries`. So long arguments (`file_text`, `new_str`, `content`, `prompt`) never appear (1a watch rules).
- **`AgentView`:** `{ key, label, name, model, state, toolCalls, startedAt, tookMs, session, stepId }`.
- **After a UI restart**, a track is rebuilt from the CLI child's `session-state/<sdkSessionId>/events.jsonl`, when it exists (O-80).

### 10.3 Terminal sessions (D-060)

- `/r/{repo}/sessions` lists `SessionFinder.scan()` for the repo, live ones first.
- A session page follows its `events.jsonl` with `SessionLog.poll()` every 500 ms, into one `ActivityModel`, as `aisdlc watch` does.
- With `watch.source: hooks`, or no session log, it reads `HookFeed` instead and says so.
- Polling runs only while a page is subscribed.
- There is no partial output: the log keeps a command's output only at its end (D-060).
- Nothing under the Copilot folder is written.

### 10.4 Build lines

- While a precheck or test runs, `BuildFeed` follows it through 1b's `BuildLog.follow(id, LineListener)`, using `.aisdlc/local/logs/current.json`.
- Lines go out as SSE `build` events, `important` by 1b 9.8's filter.

### 10.5 SSE format

```text
id: 1042
event: item
data: {"seq":1042,"time":"...","agentKey":"<session>.main","label":"griller","kind":"tool","tool":"powershell","summary":"aisdlc questions add --from ...","ok":null,"detail":null,"ms":null}
```

- **Events:** `answer` (a `RunView` without the token), `item`, `agents`, `output` (on agent streams only), `permission`, `build`, `usage`.
- The data is one JSON line, written with the jar's `Json.compact`.
- A comment line goes out every 15 s, to keep the stream open.
- Emitters have no timeout. They are dropped on disconnect.

## 11. Usage recording (WP32's `UsageRecorder`)

When an agent step's session ends, one line is appended to `.aisdlc/local/usage/<feature>.jsonl`:

```json
{"at":"...","feature":"order-status","stage":8,"step":"S-...","work":"P1-T2","agent":"aisdlc:builder","sdkSession":"...",
 "model":"claude-sonnet-5.5","inputTokens":0,"outputTokens":0,"cacheReadTokens":0,"cacheWriteTokens":0,"reasoningTokens":0,
 "cost":0.0,"usageEvents":0,"durationMs":0,"frontEnd":"ui","outcome":"idle|error|aborted|timeout"}
```

- The fields are sums over the session's `assistant.usage` events, subagents included. These events carry the model and the tokens (laptop check 9b), so session-end metrics are not needed (D-044).
- The file is under `.aisdlc/local/`, which agents cannot write (guards).
- No prompt or message text goes into it.

## 12. Evals: the SDK engine and parity (design section 6, items 3 and 4; WP38)

### 12.1 The SDK route

`aisdlc-evals sdk-run --workspace <dir> --feature <f> --plugin-dir <rendered plugin> --stage grill [--batch] [--answers <file>] --allow <pattern>... --out <dir> [--max-sessions <n>] [--max-cost <x>]`:
- **It builds, headless:**
  - an `Engine` on the workspace;
  - `LegacySdkEngine` on the installed CLI (`cli` route, `--no-auto-update` by the SDK);
  - the `StageRunner`;
  - an `EvalPermissionBroker`;
  - an `EvalAskBroker`.
- **Front end `ui`**, so it is the UI's route in every part but the screens.
- **The plugin folder** is the one the CLI eval renders and passes with `--plugin-dir`. The same files are loaded.
- **`EvalPermissionBroker`** (O-82):
  - It approves exactly what the CLI eval's `--allow-tool` list allows (default `shell(aisdlc:*)` and `write`), plus reads inside the workspace, which the CLI allows by default. It refuses the rest, as `-p` does.
  - Every decision is written to `<out>\permissions.jsonl`.
  - It lives only in `aisdlc-evals`. A test checks that the UI jar holds no class from `aisdlc.evals`.
- **`EvalAskBroker`:**
  - with `--answers`, a question that matches a scripted entry gets that answer (matched by the answer key's rules for the issue: chunk IDs and key terms);
  - any other question gets its recommended answer;
  - choices get `accept`.
- **Output:** `usage.json` (per session: model, tokens, cost), `answers.jsonl`, `run.json` (the answers met, the final answer, the time taken). Then the existing grader runs on `questions.json` and `findings.json`.
- **Limits:** `--max-sessions` stops the run before a session that would go over. `--max-cost` stops it when the reported cost passes the cap (design section 6, "Budget").

`Invoke-GrillEval.ps1 -Route sdk` runs this instead of `copilot -p`. It uses the same workspace builder, the same rendered plugin, the same key and the same grader.

### 12.2 Several rounds (design section 6, item 3)

- **SDK route:** `sdk-run --stage grill --answers evals/grill/answers-1.yaml` (WP38 writes the file), then stage 5. Rounds stop at `grill.maxRounds`.
- **CLI route:** `-p` with "Run the grill skill. You are also the developer: answer each question from `<file>`; when it has no answer, accept the recommended one." This follows 1b's eval wording.
- **This eval is report-only** in 1c, not a gate (O-84).

### 12.3 Parity (D-053)

`evals/parity/Invoke-ParityEval.ps1 -Sample 1|2 -Runs <n> [-MaxCredits <x>] [-DryRun]`:
1. **Make `n` fresh workspaces per route** with `New-EvalWorkspace.ps1`, from one rendered plugin.
2. **Run** batch grilling through `-Route cli` and through `-Route sdk`, alternating, so a change in the model service hits both routes alike.
3. **Grade each run** with the existing grader.
4. **Compare:** `aisdlc-evals parity --cli <dir> --sdk <dir>` writes `parity.md` and `parity.json`.

**Parity passes when** (O-83):
- **Quality:** each route meets D-063's pass mark on its own: average recall of at least 80% over its runs, and at most 1 question per run matching neither an issue nor a deviation. And the two routes' mean recall differs by at most 10 points.
- **Shape** (checked by code, every run):
  - `questions.json` validates;
  - one round was recorded (batch);
  - the same agent (`aisdlc:griller`) ran;
  - the model reported equals the tier model;
  - the brief's text is the same on both routes, after replacing the workspace path. It is the same jar and the same inputs;
  - no guard refusal of an allowed command;
  - no permission request outside the allow list.
- `-DryRun` prints every command and runs no model.

### 12.4 Premium requests

A batch grilling run is one session or one `-p` run: **one premium request** each. The CLI figure is from the 1a eval; the SDK figure is checked by laptop check L4.

| When | Runs | Premium requests |
|---|---|---|
| Each change to the UI's SDK path (smoke) | batch grilling, sample 1: 1 SDK run | 1 |
| Each change to platform content (smoke) | batch grilling, sample 1: 1 run per route | 2 |
| Each release: parity gate | sample 1: 3 runs per route; sample 2: 1 run per route | 8 |
| Each release: several rounds, report only | sample 1: 1 run per route (up to 3 rounds plus clarify on the SDK route; 1 `-p` run) | about 5 |
| 1c done-when, once | parity gate as above, plus the laptop UI run of section 17 | 8, plus about 20 to 30 |

- No rerun on failure. A failed run is graded as failed.
- `-MaxCredits` and `--max-cost` cap every script.
- Agents run on the tier models: both Sonnet 5.5 on the laptop (D-058).

## 13. Testing without a model

### 13.1 The fake engine (WP29; `aisdlc-copilot` test-jar)

`FakeCopilotEngine` implements `CopilotEngine`. Each test gives it a script per agent name:
- **What the agent does** when sent the hand-off prompt. It reads the brief path from the prompt, then acts on the workspace through the same jar services an agent's commands would use. These are the fake agents of 1a's and 1b's end-to-end tests (griller, planner, builder, reviewer). WP27 makes `aisdlc-engine` publish its test classes as a test-jar, so they are reused, not copied.
- **The events it sends:** `session.start`, tool starts and ends with `parentToolCallId`, `subagent.started`, `tool.execution_partial_result`, `assistant.usage` with a model and tokens, `assistant.message`, `session.idle`. Each is in the session-log shape.
- **Tool calls it puts through the `ToolGate`**, such as a scripted `git push`, to prove a denial.
- **Permission requests it puts through the `PermissionGate`.** It waits for the reply and records it.
- **Failures:** start failure of each kind, `session.error`, a hang until abort, a crash, an unknown agent, and resume (found or not found).

### 13.2 What is tested how

| Area | How |
|---|---|
| Adapters (WP30, WP39) | Offline. `toClientOptions` gives a `StdioRuntimeConnection` with the path, mode `COPILOT_CLI`, and an environment map with everything plus the two variables. `toSessionConfig` and `toResumeConfig`: each field read back through the SDK's getters; telemetry false; no user-input handler. Fixture event JSON goes through the SDK's mapper to an SDK event, through the adapter to our JSON, through `ActivityModel` to the expected items. Fixture permission requests become the expected `PermissionAsk`. The tool decision mapping: `DENY` gives a deny output; `NO_DECISION` gives null, never `allow()`. Source scans (section 1). The shared `CopilotEngineContract` |
| Runner (WP32) | Fake engine, 1b's fake agents and fake Maven, temp repo. Stages 0–11 in full mode, and quick mode, to `done`. Every answer kind. The CLI holding a step. Another feature's run. Errors (6.5). Reissue and resume. Permission policy: guard refusals never reach the broker; remembered scopes; choices dropped at run end. `usage.jsonl`. `AI-Model-Reported` in a task commit. No token in any `RunEvents` payload or log line |
| Web (WP33–WP36) | `@WebMvcTest` slices with a fake `StageRunner`, plus one `@SpringBootTest(webEnvironment = RANDOM_PORT)` for the filters and the binding. Section 16 lists each package's cases |
| Security (WP33) | Every mapped route without the cookie gets `401` (the routes come from `RequestMappingHandlerMapping`, so new ones are covered). The token works once; expired gives `401`. Cookie attributes. A wrong `Host`; a POST with no `Origin` or a foreign one. Every header. The server address is 127.0.0.1 |
| Escaping | An agent message `<img src=x onerror=alert(1)>` and a question with `</script>` come out escaped in HTML and as plain JSON strings in SSE. Template and script scans (section 1) |
| SSE | MockMvc async dispatch: the event lines, ids, `Last-Event-ID` replay, the heartbeat |

### 13.3 The same files from both front ends (WP40)

- **`UiEndToEndTest`** (in `aisdlc-ui`): MockMvc drives a temp repo from **Start** to stage 12 in full mode, and quick mode with and without an API change. It uses the fake engine, the fake agents and fake Maven. Every step goes through the screens: run, answer questions, accept patches, approve requests, record PRs, **Next**. It checks the same files as 1b's `EndToEndSlice1bTest`.
- **`FrontEndParityTest`:** two copies of one fixture repo, a fixed clock, the same fake agents.
  - Copy A is driven the CLI's way: `StepEngine` with front end `cli`, and the fake agents called directly.
  - Copy B is driven through `StageRunner` and the fake engine.
  - Then the files are compared: `plan.md`, `questions.json`, `clarifications.md`, `deviations.yaml`, the effective contract, `reports/*`, the PR files, and each branch's commit trees and messages.
  - Fields that differ by front end are normalised first: `frontEnd`, step IDs, token hashes, `sdkSessionId`, and `AI-Model-Reported` against `AI-Model-Configured`.
  - Anything else that differs fails the test.

### 13.4 What one real laptop run proves

One run on the laptop with CLI 1.0.96 and the 1.0.34 SDK. It is part of the done-when (section 17). It shows how these versions behave. It is not evidence about the VDI's policy, network or application control (D-013, D-056).

| # | Check | Open since |
|---|---|---|
| L1 | The UI starts the installed CLI with `forStdio(path)`. The child's command line has `--server --no-auto-update --stdio`: by hand, `Get-CimInstance Win32_Process`. The engine reports 1.0.96, not a cached newer version. Protocol 3; signed in, `authType: user` | laptop 1b–1d, now from the UI |
| L2 | A selected-agent session with the **qualified** name `aisdlc:griller` starts. With the plain name it failed, and the qualified name was not retried | laptop 4b |
| L3 | The selected agent sees the repo's instructions (a marker in the sample repo's `copilot-instructions.md`) | laptop 4b, selected route |
| L4 | `assistant.usage` names the tier model. A builder commit carries `AI-Model-Reported`. One batch grilling session costs one premium request | design 4.5; section 12.4 |
| L5 | The agents load from the plugin folders alone, with their prefix. Under D-065 the plugin is not installed in the laptop's real profile, so a clash with an installed copy cannot be seen here. Check 9 looks for it on the VDI | O-59 |
| L6 | The Java callback fires for the selected agent's calls and denies a guarded one. Returning no decision for an allowed call still brings the permission request to the screen: no auto-approval | O-60 |
| L7 | The permission request's fields hold the command text and path. Record the field names | D-059 |
| L8 | Partial output of a long shell command (`aisdlc test`) arrives as it runs. Subagent events arrive with `includeSubAgentStreamingEvents` | D-060 |
| L9 | The CLI child writes `session-state/<id>/events.jsonl` for the UI's sessions, and `aisdlc watch` in a terminal follows it | O-80 |
| L10 | Cold resume: stop the UI during an agent step, start it again, press **Resume**. The step finishes, by resume with the options supplied again or by the new-session fallback | design 9, item 9 (laptop 9c partial) |
| L11 | The repo's installed file guard also runs in UI sessions (`hook.start` lines, or `tools.jsonl` lines) | O-61 |
| L12 | Excluded web tools are not in the session's tool list. No URL request reaches the screen | O-68 |
| L13 | In the browser (Edge): launch and cookie; a second launch; copy buttons; SSE reconnects after the laptop sleeps | DD-17 |
| L14 | The packaged jar honours `-Dloader.path=<folder>`. This is a tagged `it` test with a marker jar, and no engine | decisions log, "Not confirmed until the VDI" |

L2 to L12 need model calls. They are made inside the done-when run's normal sessions, plus about 3 more for L3, L6 and L10.

On the VDI, `doctor --probe` check 9 repeats L1, L2 and L4 (section 14.5).

## 14. Packaging and install

### 14.1 The UI jar (WP27 builds it; WP37 ships it)

- `aisdlc-ui` uses `spring-boot-maven-plugin` 4.0.7, goal `repackage`, `<layout>ZIP</layout>`. So it starts through `PropertiesLauncher`, which honours `loader.path`, as the SDK probe's jar did. `Start-Class` is `aisdlc.ui.UiApplication`.
- **Final name:** `aisdlc-ui-<v>.jar`. It holds the jar's modules, Spring and Thymeleaf, the static assets, and the SDK (or both SDKs with WP39).
- **No engine is bundled** (DD-16).
- **One version** with the other two artefacts (DD-16).
- **Jackson** (O-55):
  - The aisdlc parent pins Jackson 2.22.4. Both SDKs ask for 2.23.0. Boot 4.0.7's BOM manages Jackson 2 at 2.21.4.
  - WP27 sets the parent's `jackson.version` to 2.23.0, the version the probe ran with.
  - In `aisdlc-ui`, the Jackson 2 BOM is imported **before** the Spring Boot BOM.
  - Spring MVC's own JSON uses Jackson 3 (`tools.jackson`), a different package. The UI does not use it: SSE data is written by the jar's `Json`.

### 14.2 `loader.path` and the engine fallback

- `aisdlc-ui.cmd` always passes `-Dloader.path=<user home>\runtime` (O-81). The folder is empty with `ui.runtime.source: cli`.
- **With `mirror`:**
  - `setup` and `update` fetch `com.microsoft:copilot-sdk-runtime:<v>:jar:win32-x64` unchanged from the internal mirror into that folder, with `mvn -B -q dependency:copy`. It is never repackaged (R-16).
  - `<v>` is the version of the current SDK in the UI jar.
  - Q-037 and Q-019 apply again, and D-038's version gap returns.
- **Whether Boot 4's `PropertiesLauncher` takes a folder** is laptop check L14. If not, `loader.path` names the engine JAR file itself.

### 14.3 `aisdlc-ui.cmd` (WP37, in 1b's `SetupCommand` flow)

```bat
@echo off
setlocal
set "AISDLC_HOME=<platform home of the active version>"
set "AISDLC_TEAM_DIR=<team kit dir>"
set "COPILOT_TELEMETRY_DISABLED=true"
set "COPILOT_AUTO_UPDATE=false"
java -Dloader.path="%~dp0..\runtime" -jar "%~dp0aisdlc-ui.jar" %*
```

- **Setup** also:
  - copies the UI jar to `<user home>\bin\aisdlc-ui.jar`;
  - creates `<user home>\runtime\` and `<user home>\ui\`.

  Nothing else user-wide changes (DD-23).
- **`update`** refuses while the UI runs (`instance.json`'s process is alive), as it does for Copilot processes (1b 15.4). It replaces the stable UI jar along with the tool jar.
- **The window.** The UI runs in the console window that `aisdlc-ui` opens. Closing it stops the UI. That keeps it visible and simple.

### 14.4 `doctor` additions (WP37)

| Check | How |
|---|---|
| UI jar | `<user home>\bin\aisdlc-ui.jar` exists and has the tool jar's version |
| SDK and protocol | `ui.sdk`'s protocol range (from `compatibility.yaml`) contains the protocol of 1b's raw ping |
| Engine source | `cli`: the locator finds the CLI. `mirror`: `ui.sdk` is `current`, and `runtime\` holds the engine JAR of the matching version |
| UI running | `info`: port and process when `instance.json` is live |

### 14.5 `doctor --probe` check 9 (DD-25; WP37)

1b left check 9 as a `ui` probe that printed what 1c would check. 1c makes it run:
- `ProbeRunner` starts `java -jar <user home>\bin\aisdlc-ui.jar --probe [--allow-model-calls]` through `ProcessRunner` (timeout 5 minutes). The UI jar's `--probe` mode starts no web server.
- **Without model calls:**
  - locate the CLI;
  - start the engine;
  - status: version and protocol;
  - auth: authenticated, and its type;
  - `models()` holds the tier models;
  - open a session with the rendered plugin folders and the griller selected, read `listAgents`, and close it. No prompt is sent. A second `aisdlc:griller` (from the installed plugin) is reported as a clash (O-59).
- **With `--allow-model-calls`:** one prompt to the griller session, "Reply with OK". This costs 1 premium request, and checks that an `assistant.usage` event names the tier model.
- It prints one JSON object. The runner records it as check 9, with no host or user name.
- **It sets nothing.** Check 1 already writes `ui.sdk`. A protocol failure points to `ui.sdk` and `ui.runtime.source`.

## 15. Interfaces 1c adds to 1a and 1b code

- **`aisdlc-core`:**
  - `UserHome.uiDir()`, `uiJar()`, `runtimeDir()`, `launchDir()`;
  - `InstallInfo.read(UserHome)`: stable jar, platform home, plugin folders, CLI path (WP27; if 1b's `aisdlc-install` already has a reader, it moves here);
  - `FeatureState.OpenStep.sdkSessionId`, `pid`, and `FeatureState.clarify.commentsSha256` (WP28).
- **`aisdlc-engine`:**
  - `StepEngine.reissue`, `attachSession`;
  - the clarify comments rule;
  - `HandOff`, `HumanActions`;
  - a test-jar.
- **`aisdlc-questions`:**
  - `QuestionService.answerFor(id, text, by, vsAssumption)`;
  - an `answer` overload with a source;
  - `Answer.UI` (`developer, in the UI`), `Answer.UI_ENTRY` (`entered in the UI`).
- **`aisdlc-watch`:** `Item.Kind.OUTPUT`, `USAGE`; `Agent` token totals.
- **`aisdlc-install`, `aisdlc-probe`, `aisdlc-dist`:** section 14.
- **`aisdlc-evals`:** `sdk-run`, `parity`; `grade-build` accepts `AI-Model-Reported` in place of `AI-Model-Configured` (O-86).
- **Platform:**
  - `drive.md`'s hand-off sentence;
  - `clarify.md` `{{reviewComments}}`;
  - `platform.yaml` `ui` keys.

## 16. Work packages

About 1–2 days each, for parallel builders. "Owns" lists the files and folders only that package edits. 1b is complete before 1c starts.

| WP | Name | Owns | Depends on |
|---|---|---|---|
| WP27 | Foundation | parent POM (modules; Jackson 2.23.0; SDK, Boot versions); every new or changed POM in 1c (`copilot`, `copilot-legacy`, `copilot-current`, `runner`, `ui` with the Boot plugin, `evals`, `engine` test-jar); `defaults.yaml` and `platform.yaml` `ui` keys; `Config` platform-only `ui.*`; `UserHome` additions; `InstallInfo`; `HandOff`; `drive.md`'s hand-off line | 1b complete |
| WP28 | Engine, questions and guard additions | `StepEngine.reissue`, `attachSession`; `FeatureState.OpenStep` fields; the clarify comments rule and `templates/briefs/clarify.md`; `HumanActions`; `ReviewComments`, `DocBlocks` (in `aisdlc-engine`); `QuestionService.answerFor`, `Answer` constants; the `reviews/` rule of O-95 in `GuardRules`, `platform/guards/guard.ps1` and `test-vectors.json` | WP27 |
| WP29 | Engine interface, locator, fake | `aisdlc-copilot/` (main and test-jar): the interface types, `EngineFactory`, `EngineLocator`, `ChildEnvironment`, `FakeCopilotEngine`, `CopilotEngineContract` | WP27 |
| WP30 | Legacy SDK adapter | `aisdlc-copilot-legacy/`: `LegacySdkEngine`, its `CopilotEngineProvider`, the `META-INF/services` file | WP29 |
| WP31 | Activity | `aisdlc-watch/` changes (`Item`, `ActivityModel`, `Agent`, `TextRenderer`); `aisdlc-runner/.../activity/` (`RunActivity`, `ItemView`, `AgentView`, `TerminalFeed`, `BuildFeed`) | WP27 |
| WP32 | Stage runner | `aisdlc-runner/` outside `activity/`: `StageRunner`, `RunView`, `RunEvents`, `AskBroker`, `PermissionBroker`, `PermissionPolicy`, `GuardToolGate`, `SessionSpecs`, `UsageRecorder`, `RunnerSettings` | WP28, WP29, WP31 |
| WP33 | UI shell and security | `aisdlc-ui/`: `UiApplication`, `UiLauncher`, `UiSettings`, `InstanceFile`, `LaunchTokens`, `BrowserOpener`, `security/*`, `RepoRegistry`, `UiEngines`, health, shutdown, notifications stream, `application.properties`, `templates/layout.html`, `templates/error/*`, `static/app.js`, `static/app.css` | WP27 (codes against section 6.1's interfaces; wires the real runner once WP32 is in) |
| WP34 | Features, timeline, live panel, approvals, terminal sessions | `aisdlc-ui/.../web/{features,timeline,live,approvals,sessions}/`, `ScreenPermissionBroker`, `ScreenAskBroker`, their templates, `static/live.js` | WP32, WP33 |
| WP35 | Q&A, decisions, progress, PR panel | `aisdlc-ui/.../web/{questions,decisions,progress,pr}/`, their templates | WP32, WP33 |
| WP36 | Review pages, Send back, usage | `aisdlc-ui/.../web/{review,usage}/`, their templates, `static/review.js` | WP28, WP32, WP33 |
| WP37 | Install, doctor, probe 9, dist | `aisdlc-install/` (the `.cmd`, the stable UI jar, `runtime\`, the mirror fetch, `update` refusal, doctor checks); `aisdlc-probe/` check 9; the UI jar's `--probe` and `--check-loader-path` modes (`aisdlc-ui/.../probe/`); `aisdlc-dist/` | WP30, WP32, WP33 |
| WP38 | Evals | `aisdlc-evals/` (`sdk-run`, `EvalPermissionBroker`, `EvalAskBroker`, `parity`, `grade-build` change); `evals/grill/Invoke-GrillEval.ps1`; `evals/grill/answers-1.yaml`; `evals/parity/` | WP30, WP32 |
| WP39 | Current SDK adapter (O-57) | `aisdlc-copilot-current/` | WP29 |
| WP40 | End-to-end and the done-when | `aisdlc-ui/src/test/.../UiEndToEndTest`, `FrontEndParityTest`; the laptop run (section 17) | all |

**Order.** WP27 first. Then four in parallel: WP28, WP29, WP31, WP33. Then WP30, WP32 and WP39. Then WP34, WP35, WP36, WP37 and WP38. WP40 last. Critical path: WP27 → WP29 → WP32 → WP34 → WP40.

**How each package proves its work** (`mvn -B -q -pl <module> -am verify` green, plus):
- **WP27:**
  - the full build is green with the empty modules;
  - `mvn dependency:tree -pl aisdlc-ui` shows one Jackson 2 version (2.23.0), and a UI test reads it from `PackageVersion`;
  - `Config` drops a team or repo `ui.*` key with a warning;
  - `HandOff.prompt` equals the sentence in `drive.md` (the test reads the platform file);
  - `mvn package` gives `aisdlc-ui-<v>.jar` with `Main-Class` `org.springframework.boot.loader.launch.PropertiesLauncher` and `Start-Class` `aisdlc.ui.UiApplication`.
- **WP28:**
  - `reissue`: a new token works and the old one is refused; refused for the CLI's step; refused while another live UI process holds it; `step.reissued` recorded;
  - `attachSession` sets both fields and adds `step.session`;
  - a schema-2 file without the new fields reads;
  - the clarify comments rule: a changed comments file issues one griller run; the same hash does not; `clarify.attempts` is unchanged; the brief holds no `{{`;
  - `HumanActions`: one method per human-only command in the guard's list (a reflection test over a name map), each recording what its CLI command records;
  - `answerFor` and the source constants;
  - `DocBlocks` and `ReviewComments`: anchors for every ID form, headings, lists, table rows and fences; the appended text is exact;
  - new test vectors for the `reviews/` rule pass in the Java guard (JUnit) and in `guard.ps1` (`Test-Guard.ps1`, by hand with `pwsh -File`).
- **WP29:**
  - the locator's order, with temp files and a fake `ProcessRunner`; a version warning; `mirror` with `legacy` refused;
  - `ChildEnvironment` keeps every variable and sets the two;
  - the factory picks by `ui.sdk` and names the fix when none matches;
  - the fake engine delivers events in order, waits on permission replies, calls the tool gate, and plays each failure.
- **WP30:** the adapter rows of section 13.2; the shared contract; the source scans. With `-Psdk`, on the laptop by hand: start, status, auth and models, with no prompt.
- **WP31:**
  - fixtures with partial output and usage give `OUTPUT` and `USAGE` items and agent token totals;
  - `aisdlc watch`'s tests are unchanged and green;
  - `RunActivity`: ring buffer, sequence numbers, replay after an ID, main relabelled with the step's agent;
  - `TerminalFeed` follows a growing fixture file and stops polling without subscribers;
  - `BuildFeed` sees lines before the process ends (with 1b's fake runner);
  - long arguments never appear in an `ItemView`.
- **WP32:** the runner rows of section 13.2. Also: `SessionSpecs` gives the qualified agent, the tier model, the plugin folders from a fixture `install.json`, the repo folders only when they exist, and the excluded tools; and `GuardToolGate` maps each guard decision as in 7.1.
- **WP33:** the security and escaping rows of section 13.2. Also:
  - the launcher with a fake browser opener: the start token is not printed without `--no-browser`;
  - a second launch writes a launch file, opens the running instance and exits;
  - a stale `instance.json` is removed;
  - shutdown answers waiting requests with `USER_NOT_AVAILABLE`.
- **WP34:**
  - the features list from two fixture repos; **Start** runs `StartService` with the stable jar; **Start** is refused without `install.json`;
  - the timeline's badges from a fixture state;
  - **Next** with failing checks shows them and records an override with a reason; a blocking check refuses;
  - each `human.action` shows its control; stop options call `HumanActions`;
  - `HELD_ELSEWHERE` shows **Watch it** and **Abandon it**;
  - the live stream sends items, agents and permissions; the agent stream filters to one agent and carries `output`;
  - approvals: **Allow once** completes with `ALLOW_ONCE`; **Allow for the run** stores the scope and the next matching request is allowed without the screen; **Deny** sends the reason; a human-only command never reaches the screen;
  - terminal sessions from fixture session folders.
- **WP35:**
  - an answer is recorded as typed, with the UI source; accept sets `assumption`; `answerFor` needs a name;
  - the runner's `answered` is called only for the open ask;
  - export downloads the file and sets `exportedAt`; import reports each list, and refuses unknown IDs with nothing recorded;
  - decisions call `choose` with the text, and `needsText` without text is refused;
  - progress from fixture status data;
  - the PR panel with and without a link; record, retargeted, merged with outcome.
- **WP36:**
  - blocks and anchors on the sample's `clarifications.md` and a fixture `plan.md`;
  - a comment appends the exact text;
  - **Send back** in each row of section 9.8's table leads to the right next step (with the fake engine);
  - after the lock, **Raise as a question** adds a developer question;
  - usage sums fixture lines per stage.
- **WP37:**
  - setup into a temp user home with fakes: the `.cmd` text is exact; the stable UI jar; the folders; no mirror fetch with `cli`; the exact `dependency:copy` command line with `mirror`;
  - `update` refused while a fake UI instance is alive;
  - each doctor check with fakes;
  - the UI jar's `--probe` mode on the fake engine prints the JSON for a pass, a protocol failure, no sign-in and an agent clash;
  - check 9 with a fake `ProcessRunner` returning each of those, recorded with no host or user name;
  - `aisdlc-dist` holds the real UI jar;
  - L14 as an `it` test.
- **WP38:**
  - allow-list parsing (`shell(aisdlc:*)`, `write`, `shell(git status)`), refusals and their log;
  - the ask broker's matching and fallback;
  - `sdk-run` on a fixture workspace with the fake engine to `done` in batch;
  - the parity comparator on fixture reports: a pass, a fail on the margin, a fail on the pass mark, a fail on shape;
  - `grade-build` accepts either model trailer;
  - each script's `-DryRun` prints its commands and runs no model.
- **WP39:** the shared contract and the adapter rows of section 13.2 against 2.0.12's option classes; the source scan.
- **WP40:** `UiEndToEndTest` and `FrontEndParityTest` green; then the done-when (section 17).

## 17. Done when

**1. The whole slice runs from the UI with the same files as the CLI.**
- **Automated, no model:** `UiEndToEndTest` and `FrontEndParityTest` (section 13.3) are green.
- **One real run on the laptop** (CLI 1.0.96, SDK 1.0.34, Sonnet tiers):
  1. Set up with `setup` against the sandbox user home and the sandbox `COPILOT_HOME`, as in D-065. The UI's CLI child uses the normal Copilot home, for its sign-in. Nothing is installed there: the agents come from the plugin folders the sandbox `install.json` names (O-59).
  2. In a workspace made as in 1b's `build-e2e` step 3 (the sample service, a local bare `origin`), start `aisdlc-ui` with `AISDLC_USER_HOME` pointing at the sandbox.
  3. Run the sample from **Start** to stage 11 in the UI only:
     - ingest and pin through the path fields;
     - grilling with the developer answering on the Q&A screen;
     - clarify, with one review comment sent back;
     - the plan, with one review comment sent back;
     - the PR panel for each PR, with stub numbers recorded by hand;
     - build and review for each phase, approving requests on screen;
     - **Next** between stages.
  4. Grade the workspace with 1b's `grade-build`. It must be green on every check, with `AI-Model-Reported` accepted.
  5. Record L1 to L14 of section 13.4 as passed, or with the fallback taken, in the build journal.
- **About 20 to 30 premium requests** for steps 3 and 5: the sessions of the stages, plus about 3 for L3, L6 and L10.

**2. The parity evals pass:** the per-release gate of section 12.3 (8 premium requests).

## 18. Open points

**Decided (D-066, 2026-12-13):** every point below is accepted as proposed. The design was corrected where section 19 found it naming 2.x SDK calls, keeping old telemetry wording, or missing screens from the slice row.

| ID | Point | Proposed |
|---|---|---|
| O-53 | Libraries for 1c (1a: "no other libraries without asking the lead") | Boot 4.0.7 `webmvc`, `thymeleaf` and `webmvc-test` starters; the 1.0.34 SDK; the 2.0.12 SDK for WP39 only. Nothing else, and no JavaScript or CSS library |
| O-54 | View technology | Thymeleaf on the server, plain JavaScript in four small files, SSE for live data. No build chain |
| O-55 | Jackson 2 versions: parent 2.22.4, SDKs 2.23.0, Boot BOM 2.21.4 | 2.23.0 in the parent, for every module; the Jackson 2 BOM imported before Boot's in the UI |
| O-56 | Module split | `aisdlc-copilot` (interface, no SDK), one module per adapter, `aisdlc-runner` (headless, shared with the evals), `aisdlc-ui` (web only) |
| O-57 | DD-25 asks for two SDK adapters; D-057, section 6 and the brief ask for one adapter class | One interface. One class per SDK, each alone in its module. Build `CurrentSdkEngine` (WP39) too, because the `mirror` route and a protocol-4 CLI both need it, and code reaches the VDI once (D-054). `ui.sdk` picks one at start |
| O-58 | `mirror` with the 1.0.34 SDK | Not possible (no engine JAR). The UI refuses the pair and names the fix |
| O-59 | Plugin folders: `setAgentDirectories` drops the `aisdlc:` prefix that the engine's answers use | `setPluginDirectories` with the rendered plugins from `install.json`. If L5 shows duplicates with the installed plugin, pass nothing and rely on the install |
| O-60 | What the guard callback returns for an allowed call | No decision (a null output), never `allow()`. `ask` becomes `deny` with "use the button" |
| O-61 | The installed file guard also runs in UI sessions | Keep both. Same rules; the file form also feeds `tools.jsonl`. L11 records it |
| O-62 | "The step engine re-issues the open step" (DD-17), which no engine call does | `StepEngine.reissue`, in-process only, behind the **Resume** button. The UI's process ID is kept in the open step (N-5) |
| O-63 | Where the SDK session ID goes (DD-9) | `openStep.sdkSessionId` and a `step.session` history event, through `attachSession` |
| O-64 | Cold resume order | Resume with every option and `continuePendingWork`; else a new session on the same brief; else the developer abandons |
| O-65 | What "allow that command for the rest of the run" covers | Section 7.3's scopes; kept in memory; dropped at the run's end |
| O-66 | A permission request nobody answers | No timeout. A banner on every page. `USER_NOT_AVAILABLE` at shutdown |
| O-67 | Agents asking the developer in a UI session | Not possible: no user-input or elicitation handler is registered (DD-3, DD-7) |
| O-68 | Web tools in UI sessions | Excluded from the session (`guards.webTools`), `github-mcp-server` and `githubiq` disabled, and denied by the guard as well |
| O-69 | The prompt for an `agent` answer | `HandOff.prompt(brief)`: the same sentence `drive.md` gives the CLI's driver |
| O-70 | Which routes need the cookie, and the other request checks | All but `/launch` and `/favicon.ico`; a Host check; an Origin check on non-GET; CSP and the other headers. No Spring Security. Cookies are per host, not per port: accepted |
| O-71 | Running `aisdlc-ui` again | One UI per user. A second launch hands a new one-time token to the running UI through `<user home>\ui\launch\` and opens it |
| O-72 | Opening the browser | `rundll32 url.dll,FileProtocolHandler <url>`, with no shell. `--no-browser` prints the URL |
| O-73 | Port | `ui.port`, default 0 (a free port each launch) |
| O-74 | Which repos the UI shows, and where `ui.*` is set | `repos.json` plus the launch repo; IDs, not paths, in URLs. All `ui.*` keys platform-only |
| O-75 | The jar named in guards that the UI installs through `start` | The stable `aisdlc.jar` from `install.json`, never the UI jar |
| O-76 | The source of answers typed in the UI | `by: developer`, source `developer, in the UI`. An answer for a BA or API designer needs the name, with source `entered in the UI` |
| O-77 | Showing documents on review pages | Blocks as escaped text. No Markdown-to-HTML library |
| O-78 | **Send back** on `clarifications.md` after the lock (DD-20) | In stage 5 only, through a new engine rule. Later, **Raise as a question**, whose answer opens DD-20's griller run |
| O-79 | Usage of stages run in the terminal | Best effort from the session log, marked as such. UI runs from `usage.jsonl` |
| O-80 | The live panel's history after a UI restart | Rebuilt from the CLI child's session log when it exists (L9). Otherwise a note |
| O-81 | `loader.path` in the start command | Always passed, to `<user home>\runtime`. The engine JAR is fetched only for `mirror` |
| O-82 | Approvals in SDK evals, given "nothing is approved automatically" (D-059) | An eval-only broker that allows exactly the CLI eval's `--allow-tool` list and logs every decision. It is never in the UI jar |
| O-83 | The parity pass rule | Both routes meet D-063's pass mark; mean recall within 10 points; the shape checks of 12.3 |
| O-84 | The several-rounds eval | Built on both routes in 1c, report-only. It becomes a gate after a baseline |
| O-85 | Premium-request budget | Section 12.4: 1–2 per change, about 13 per release, about 30–40 once for the done-when |
| O-86 | 1b's `grade-build` expects `AI-Model-Configured` | It accepts `AI-Model-Reported` for commits the UI made |
| O-87 | How buttons run jar commands; what happens after **Next** | One `HumanActions` facade over the services the CLI commands use. **Next** advances, then starts the next stage's run, as the CLI's `next` skill does |
| O-88 | Streaming | `setStreaming(true)` for partial output; message deltas dropped. L8 checks partial output |
| O-89 | An agent step that never ends | `ui.agentStep.timeoutMinutes`, default the lease. Then abort, no report, and the step stays open |
| O-90 | Where the fake engine lives | In `aisdlc-copilot`'s test-jar. No setting selects it |
| O-91 | Ingest and pin from the UI | A path field, read on the local machine. No upload, so re-ingest keeps the source's name and path |
| O-92 | Running the UI | A foreground console window, closed to stop. No background service |
| O-93 | Check 9 of `doctor --probe` | Runs the UI jar's `--probe` mode. No model call without `--allow-model-calls`; with it, 1 premium request. It sets nothing |
| O-94 | `update` while the UI runs | Refused, like a running Copilot process |
| O-95 | `reviews/clarifications.md` is inside the feature folder, so the griller may edit it; 1b denies only the planner edits under `reviews/` | The guards deny griller edits under `reviews/` too. WP28 adds the rule to both guard forms and the test vectors |

**Q-items this slice touches.**
- Q-019 and Q-037 apply only with `mirror` (section 14.2).
- Q-035's open part (how the user's own app connects and signs in) is no longer needed. Laptop checks 1c and 1d settled the route the UI uses.
- Q-018 (proxy and custom CA) concerns only the CLI child, since the UI's Java process makes no outbound call. Check 9 and the self-test cover it on the VDI.
- Q-042 (local plugin installs deprecated) is one more reason for O-59's plugin folders.

## 19. Where the sources disagree

The design wins in each case. The resolution is the open point named.

1. **`forSpawnedStdio`.**
   - Design sections 6 and 7 name `RuntimeConnection.forSpawnedStdio(<path>)`.
   - That is the 2.x name. 1.0.34 has `RuntimeConnection.forStdio(String path)` (read with `javap`), which the probe's legacy adapter used and laptop check 1c passed with.
   - Same behaviour: the SDK runs `copilot --server --no-auto-update --stdio`.
   - Section 5.3.
2. **`setTelemetryEnabled(false)`.**
   - Design section 6 names it. It is the 2.x call, on `SessionGitHubOptions`.
   - 1.0.34 has `setEnableSessionTelemetry(false)` on `SessionConfig` and `ResumeSessionConfig`.
   - Section 5.3.
3. **The start command's environment.**
   - Design section 6 says the engine inherits `COPILOT_TELEMETRY_DISABLED` from the start command.
   - In 1.0.34 that holds only if the adapter never calls `setEnvironment`, which replaces the whole environment.
   - Section 5.3: a full copy plus the two variables.
4. **One adapter or two.**
   - DD-25 says "the SDK (two adapters, D-053)".
   - Section 6 says "the UI keeps its SDK calls in one adapter class", D-057 says "through one adapter class", and the brief asks for one class behind an interface.
   - O-57.
5. **Telemetry wording.** Section 6's distribution list says setup "turns client telemetry off where the version allows". DD-23's text in section 6 says setup changes three things, one being "client telemetry is off". DD-16's row in section 10 says "Telemetry off". D-059, Q-040, D-064 and DD-23's row in section 10 say the CLI's client telemetry stays on. 1c turns off only SDK session telemetry, and sets the variable for the UI's own CLI child.
6. **`mirror` with the 1.0.34 SDK.** DD-16 lists `mirror` as the fallback without naming an SDK. Only `com.microsoft:copilot-sdk-runtime` exists, and the probe's README says modes A, B and C use the current SDK only. O-58.
7. **The PR panel and the features list** are in DD-17's screen list but not in section 8's 1c row. "The whole slice runs from the UI" needs the PR panel for stages 7 and 10. The list at the top of this file puts both in **First**.
8. **Send back on `clarifications.md`.**
   - DD-7 and DD-17 give it **Send back**.
   - DD-20 locks it after stage 5, and lists the reasons that may reopen it (an answer, an accepted assumption, a builder's mismatch). Review comments are not among them.
   - Neither 1a's nor 1b's stage 5 reads review comments.
   - O-78.
9. **Re-issuing the open step.** DD-17's "Resuming" says the step engine re-issues the open step. The engine shows an open step to its own front end again without a token, and nothing re-issues one. O-62.
10. **The lease's process.** N-5 leases a step to "the CLI or the UI, and its process". The engine records only the front end. O-62.
11. **Agent folders and names.**
    - Section 7's table says skills and agents load through `setDirectories`.
    - Agents loaded from a plain agents folder have no plugin prefix, while the engine's `agent` answers name `aisdlc:griller`. Laptop checks 3b and 4b show the qualified name is needed.
    - O-59.
12. **Usage source.** DD-17 leaves usage to "SDK events if the spike confirms they carry them, otherwise ... session-end metrics". Laptop check 9b confirmed the events carry them. Section 11 uses the events only.
13. **Cookie scope.** DD-17 asks the cookie only of endpoints that change state. Reads would then leak to a rebinding page. O-70 asks it everywhere, which keeps DD-17's intent (R-23).
14. **Approvals in evals.** D-059 says nothing is approved automatically. The CLI evals already pre-approve with `--allow-tool` (design section 6, item 4). The SDK evals do the same, and only there. O-82.
15. **1a's no-new-libraries rule** meets DD-17's Spring MVC app and the SDK. O-53 lists them for the lead.
16. **Jackson versions** differ across the parent, the SDKs and Boot's BOM. O-55.
17. **`ui.runtime.*` and `ui.sdk` platform-only** (1a, 1b) versus new user-facing UI keys. O-74 makes all `ui.*` platform-only.

## 20. Agreements made during the build

What the builders found or decided, accepted by the lead. A later package follows these where they differ from the sections above.

- **B-1, foundation (WP27).**
  - 1b's `aisdlc.install.InstallRecord` is now `aisdlc.core.InstallInfo`, with the file format unchanged. It adds `read(UserHome)`, `stableJarPath()`, `platformHomePath()`, `pluginFolders()` and `cliPath()`.
  - `UserHome` adds `uiInstanceFile()`, `uiLog()` and `launchFile(id)`, which refuses an id that leaves its folder. `Paths` adds `usageDir()`, `usageFile(feature)` and `clarificationsReviewComments(feature)`.
  - `HandOff` has `SENTENCE`, `BRIEF` and `briefOf(prompt)` for fakes. `prompt()` refuses a path that is blank, absolute, outside the repo or on several lines.
  - The UI POM imports the BOMs in this order: Jackson 2, then the parent's JUnit, then Boot. The Boot plugin has `includeTools=false`.
  - Both adapters are `runtime` dependencies of the UI, so UI code reaches them only through `EngineFactory` and `ServiceLoader`. `copilot-current` resolves and is bundled.
  - `aisdlc-runner` has a test-jar. `aisdlc-install` depends on `aisdlc-copilot`, for WP37's locator check; the tool jar still holds no SDK and no Spring.
  - The parent excludes the test groups `it` and `sdk` by default. `-Psdk` runs only `sdk` tests.
  - UI tests named `*ArtefactTest` run in `verify`, after repackage. WP37's L14 test uses that name.
  - Boot's BOM moves commons-codec, commons-lang3 and log4j-api, but in the UI jar only.
  - JNA is only for the 1.0.34 SDK's in-process host. The stdio route does not need it.
- **B-2, the UI and the dist test (lead's call, given to WP33).** `UiApplication` gets a `--version` mode that prints the version and exits 0 without a server. `DistArtefactsTest` runs the UI jar with `--version`. 1b's `aisdlc.ui.Main` and `MainTest` may go. The `th:utext` scan reads `src/main/resources/templates`.
- **B-3, engine test helpers (lead's call, given to WP28).** WP28 makes public, in the engine test-jar, what a test in another package needs to build an engine on a temp repo with fake agents and a fake Maven.
- **B-4, activity (WP31).**
  - Build lines: `BuildLog.follow` (section 10.4) does not exist. `BuildFeed` follows `current.json` and the log through `aisdlc.watch.BuildLogFeed`, as `aisdlc watch` does. It emits every line, each flagged `important` by 1b 9.8's filter. Build lines are `BuildFeed.Line`, with their own sequence, not `ItemView`s.
  - `AgentView` also carries the five token totals.
  - `OUTPUT` and `USAGE` are not kept in the run's ring. The `output` and `usage` events carry them. Output is kept for the 100 latest tool calls, `outputLines` lines each.
  - All items share one sequence, so one `Last-Event-ID` works on every run stream.
  - The main agent's key is `<session>.main`. Main shows `done` or `failed` only after `endTrack(session, ok)` or `session.shutdown`.
  - `RunActivity.addSecret` masks a secret in every view. WP32 calls it with each step token, and still never puts a token in an event.
  - Listener callbacks run under `RunActivity`'s lock: a listener hands work to a queue and returns at once.
  - WP32's `RunnerSettings` passes `ui.activity.items` and `ui.activity.outputLines` to the `RunActivity` constructor.
  - WP34's sessions page calls `SessionFinder.scan()` directly.
- **B-5, the engine interface (WP29).** The API is as built in `aisdlc-copilot`:
  - `CopilotEngine` has `start`, `status`, `models`, `open`, `resume` and `close`. Calls before `start()` throw `STOPPED`.
  - `AgentSession` has `id`, `send(prompt, timeout)` (with the outcomes `IDLE`, `ERROR`, `ABORTED`, `TIMEOUT` and `ENGINE_STOPPED`), `abort`, `agents` and `close`.
  - Plus `SessionSpec`, `ToolGate`/`ToolDecision`, `PermissionGate`/`PermissionAsk`/`PermissionReply`, `EngineFactory`, `EngineLocator`, `ChildEnvironment`, `EngineEvents`, the test-jar's `FakeCopilotEngine`, and the abstract `CopilotEngineContract` that every adapter's test extends.
  - **Fail closed:** a tool gate that throws or returns null denies. A permission gate that throws, returns null or fails rejects.
  - `TIMEOUT` aborts the turn inside `send`. After `resume`, the runner sends the hand-off prompt again (no `await`). Laptop check L10 shows whether `session.idle` comes between the continued turn and that prompt.
  - **MCP tool calls (lead's call):** 1.0.34's `SessionHooks` has a separate `onPreMcpToolCall`. Each adapter routes it through the same `ToolGate` as `onPreToolUse` (or denies it, where the SDK gives no tool details), so no tool call bypasses the guard.
  - 2.0.12 has no `ToolExecutionPartialResultEvent`, only `ToolExecutionProgressEvent`. WP39 maps what it can. With the current SDK, live partial output (D-060, L8) may not arrive.
  - The locator searches `PATH` for `copilot.exe` in every folder first, then `copilot.cmd`. WP30 checks whether `forStdio` starts a `.cmd` path directly.
- **B-6, the current SDK adapter (WP39; lead's calls).**
  - **`parentToolCallId`:** 2.0.12's event data has no such field, and the SDK's mapper drops it. The adapter sets `data.parentToolCallId` from the event's top-level `agentId`. This assumes a subagent's `agentId` is the `toolCallId` of its `task` call; L6 and L8 confirm it if the `mirror` route is ever used. `CurrentSdkEngineContractTest` overrides the one contract test that checks this field. The shared contract stays strict for the 1.0.34 adapter.
  - **Live output:** `tool.shell_output` and `tool.execution_progress` become `tool.execution_partial_result`. Per-token deltas are dropped.
  - **MCP calls:** `onPreMcpToolCall` goes through the same `ToolGate`. 2.0.12's hook output cannot deny, so a deny fails the hook (an exceptional future). The backstops are the permission handler (an `mcp` request goes through the guard rules, then to the developer) and `disabledMcpServers`.
  - **Agent check:** after `open` and `resume`, the adapter compares `getCurrentAgent()` with the selected agent and throws `AGENT_NOT_FOUND` on a mismatch, so an unknown agent never falls back to the default.
  - **Engine JAR:** found through the class loader (`native/<classifier>/...`), so `-Dloader.path` is enough (L14). A missing one gives `NOT_FOUND`, naming `loader.path`. The SDK unpacks the engine under `%USERPROFILE%\.copilot\runtime-cache\` (VDI note G3).
  - `forSpawnedStdio(<absolute path>)` starts the file directly, `.cmd` included (from the 2.0.12 bytecode).
- **B-7, the UI shell and security (WP33; accepted).**
  - **`Referrer-Policy: same-origin`, not `no-referrer` (section 8.4 is corrected by this).** Under `no-referrer` a browser sends `Origin: null` and no Referer on a same-origin form post, and the Origin check would refuse every form. `same-origin` still sends nothing to other sites. L13 confirms it in Edge.
  - `Cache-Control: no-store` goes on every answer. The Origin check covers every method but GET, HEAD included. A Referer passes only if it equals the origin or starts with the origin plus `/`.
  - **Hardening:** Spring reads its configuration from the jar only (`spring.config.location=optional:classpath:/`), and static files come only from `classpath:/static/`, so files in the repo cannot reconfigure the UI. Arguments never reach Spring. `SecretLogFilter` drops any log line that would carry a token or cookie value. `ui.log` rolls at 5 MB, 3 kept.
  - **Instances:** a recorded instance is live only if its process is alive and its port answers on 127.0.0.1. Shutdown removes `instance.json` only when it names this process. Leftover launch files are deleted at start. `ui.openBrowser: false` acts like `--no-browser`.
  - **Repo IDs and homes:** the launch repo is the git root of `--repo`, or of the current folder. A repo ID is made from the absolute, normalised, lower-cased (on Windows) path. The platform home is `AISDLC_HOME`, else install.json's `platformHome`.
  - **Pages:** `POST /shutdown` without `confirm=yes` shows a confirmation page. `/health` needs the cookie. On reconnect, the notifications stream sends the current approvals state.
  - **`--version`** prints `aisdlc-ui <v>` from the manifest. Exit codes: 2 for mirror with legacy or bad arguments, 4 for a failed start.
  - **Seams for the screens and the runner** (wired by WP34 to WP36 and WP40):
    - `EngineClient` (`status()`, `stop()`): one bean over the `CopilotEngine`. `status()` never starts it.
    - `WaitingApprovals`: `ScreenPermissionBroker.decide` adds its future there. Shutdown and the banner already use it.
    - `Notifications.runChanged(repoId, feature, status)`: called from `RunEvents.answer`.
    - `UiEngines`: `forRepo` and `forRepoId`; `requireStableJar()` must be called before **Start**; `perRepo` keeps one runner per repo.
    - `RepoRegistry`, `UiContext.settings()`, and `SseChannels` / `SseChannel` (data is one `Json.compact` line, never a token).
  - **Screen pattern:**
    - Each screen is a controller under `/r/{repo}/...` with a template that replaces `layout :: page(...)`.
    - Templates use `th:text` only. No inline script, `style=` or `on*=` attribute (the scans fail the build).
    - Confirmations use `data-confirm` plus a hidden `confirm` field. A POST redirects with a result code, never flash attributes.
    - Slice tests use `@WebMvcTest(controllers = X.class) @ContextConfiguration(classes = UiApplication.class)`.
    - Every screen bean must be buildable in `SecurityTest`'s context (with fakes), because `SecurityTest` checks every route.
  - **WP37** adds the `--probe` and `--check-loader-path` branches to `UiLauncher.Options.parse` and `launch`, which are WP33's files (lead's call).
  - **Accepted risk (DD-17):** a local process that can write `<user home>\ui\launch\` and make a local HTTP request can get a cookie. The guards refuse network commands during runs.
  - **Lead's fix:** `UiStackTest.StackApp` is now a plain `@Configuration`, so screen tests do not see two `@SpringBootConfiguration` classes.
- **B-8, the legacy SDK adapter (WP30; accepted).**
  - **Client:** `forStdio(path)`, `COPILOT_CLI`, the full `ChildEnvironment` map, and `autoRestart` and `autoStart` both off, so a crashed CLI is never restarted silently.
  - **Session:**
    - every `SessionSpec` field is set on `SessionConfig`, and again on `ResumeSessionConfig`;
    - `setEnableSessionTelemetry(false)`, `setStreaming(true)` and `setIncludeSubAgentStreamingEvents(true)` are always set;
    - `onPreToolUse` and `onPreMcpToolCall` both go through the `ToolGate`. As in B-6, a deny fails the MCP hook.
  - **Never `allow()`:** the 1.0.34 bytecode shows the permission handler is skipped when a hook has resolved the request (O-60).
  - **Agent check after open and resume**, as in B-6. If CLI 1.0.96 reported no current agent even when one is selected, every session would fail; L2 shows that at once.
  - **`AgentSession.close()`** detaches the SDK session, so it can be resumed.
  - **Timeouts:**
    - start 60 s; sign-in, status, models and agents 30 s each; create and resume 60 s;
    - close is a 10 s clean stop, then a 5 s forced one;
    - `abort()` returns at once, and the turn ends at the CLI's `abort` event, or as `ABORTED` after 10 s;
    - a CLI that exits mid-turn gives `ENGINE_STOPPED` within 250 ms.
  - **`forStdio(<absolute path>)`** starts the file directly, `.cmd` included (from the bytecode; L1 confirms it).
  - **The `-Psdk` check ran on the laptop, 2026-12-13** (`mvn -B -o -Psdk -pl aisdlc-copilot-legacy verify -Daisdlc.sdk.cliPath=<copilot.exe>`). The CLI ran in a temp folder outside the project, and no prompt was sent. Result: engine 1.0.96, protocol 3, signed in (user type), 16 models including `claude-sonnet-5.5`. So start, status, sign-in and models work through SDK 1.0.34.
- **B-9, engine, questions and guard additions (WP28; accepted).**
  - **`StepEngine.reissue(feature, frontEnd, pid)`** restarts the step's lease and the run's, and rewrites `guard.json`. It also works for an open `ask` on the UI. It records `step.reissued` `{id, kind, frontEnd, pid, previousPid?}`. Every step issued to front end `ui` stores the UI's process ID when it is issued (N-5).
  - **`attachSession(feature, stepId, sdkSessionId, pid)`** returns nothing. It refuses a step that is not an agent step, or one held by another live UI process.
  - **`HumanActions`** has one method per human-only command (the 6.7 table), plus `abandon`, `ingest`, `contractPin` and `restack`. It is built as `new HumanActions(registry, maven)`, or with a separate git runner. `precheckForce` repeats `PrecheckCommand`'s logic, so keep the two in step. `GuardRules.HUMAN_ONLY_COMMANDS` lists the human-only forms.
  - **`ReviewComments`** (documents `clarifications` and `plan`):
    - `add(feature, doc, anchor, text)`, `read` and `review`;
    - an entry is `### On <anchor>:` and `- At:`, then the text exactly as typed (CRLF becomes LF);
    - it refuses an unknown anchor, a missing document and an empty comment.
  - **`DocBlocks`:**
    - block kinds `HEADING`, `PARAGRAPH`, `LIST_ITEM`, `TABLE_ROW` and `CODE`;
    - a block's anchor is its item ID when its text starts with one, else a slug (`slug#n` for repeats);
    - a plan task with its keys is one block. Blocks before the first heading are under `top`.
  - **`QuestionService.answer(id, text, vsAssumption, source)`** takes `CHAT` or `UI`. **`answerFor(id, text, by, vsAssumption)`** needs a name, and its source is `UI_ENTRY`.
  - **The clarify comments rule** runs before 1a's loop. Every clarify brief carries `{{reviewComments}}` and stores the hash. An empty comments file counts as none. The rule is skipped once `clarifications.md` is locked.
  - **Lead's call:** abandoning a comments run, on the clarifications or the plan, clears its stored hash, so **Send back** works again after an abandon. The 1b fix package does this.
  - **The guard's `reviews/` rule (O-95)** covers edit tools, as 1b's planner rule does. 1b's vector `1b-griller-allow-edit-reviews` is replaced by `1c-griller-deny-edit-reviews-plan`.
  - **Engine test-jar:**
    - public: `TestEnv`, `Support`, `Fakes`, `BuildFakes`, `DocsFixture`, `PrFixture`, `ReviewFixture`, and the new `FakeMaven` and `SampleStory`;
    - `aisdlc.engine.testjar.TestJarUseTest` shows how a test in another package builds an engine with fakes;
    - use `new TestEnv(tmp, true)` when the precheck runs;
    - set the `AISDLC_HOME` system property for CLI commands.
- **B-10, the stage runner (WP32; accepted).**
  - **API.** `StageRunner` has `start`, `answered`, `choose`, `retry`, `resume`, `stopAgent`, `abandon`, `next` (O-87, on the runner thread), `view`, `activity`, `builds`, `permissions`, `registry`, `awaitSettled`, `await` and `close`.
    - `RunView` has an 8th field, `otherFeature`. When another feature's run blocks this one, the status is `IDLE` with the engine's message, so Watch or Abandon is never offered for the wrong feature.
    - `RunEvents` methods are no-ops by default, run on one event thread, and `build` takes `BuildFeed.Line`.
    - `AskReply` kinds are `WAIT`, `ANSWER`, `ACCEPT_RECOMMENDED` and `CHOOSE`. An `ANSWER` is recorded with source `Answer.UI`.
  - **Permissions:**
    - "Allow for the rest of this run" is `offer.allowForRun(scopeKey)`, which returns `ALLOW_ONCE`.
    - A guard refusal gives the reject feedback "refused by the aisdlc guard: …" and a `PendingPermission` in state `REFUSED_BY_GUARD`.
    - **`ScreenPermissionBroker.runEnded(feature)` must complete that feature's waiting futures** (WP34). Otherwise they stay in `WaitingApprovals`.
  - **Activity:** one `RunActivity` per feature for the runner's life, so one `Last-Event-ID` sequence spans runs.
  - **Usage:** the outcome adds `engine-stopped`. The model falls back to the configured one when the agent reported none.
  - **Robustness:**
    - A watchdog (every 2 s during a turn) notices an abandon from a terminal, and re-sends abort while a stop or abandon is pending.
    - Resume falls back to a new session once, also when the resumed turn ends in an error.
    - A conflict is retried once.
    - A call on a busy run queues nothing and returns the current view, so a double click is harmless.
    - An open `ui` step whose lease ran out shows `IDLE` ("Run starts afresh").
  - **Logging:** `System.Logger`, every message masked.
  - **Wiring:**
    - The UI holds one lazily made `CopilotEngine` (`EngineClient`), and one runner per repo through `UiEngines.perRepo`, with `ScreenPermissionBroker`, an ask broker that always waits, and `ScreenRunEvents`.
    - The evals run headless: `new StageRunner(engine, () -> copilot, evalPermissions, evalAsks, RunEvents.NONE, settings)`, `start(f, true)`, then `awaitSettled`.
    - The runner test-jar has `RunnerHarness`, `StoryAgents` (which also act without a session, for `FrontEndParityTest`), `RecordingEvents`, `ScriptedAsks`, `TestPermissions` and `LogCapture`.
- **B-11, review pages and usage (WP36; lead's calls, for review).**
  - **Routes** (all under `/r/{repo}/f/{feature}`; an unknown feature is 404): `GET review/clarifications`, `GET review/plan`, `GET usage`; `POST review/{doc}/comments` (`anchor`, `text`); `POST review/{doc}/send-back` (`confirm=yes`); and one route 9.2 did not list, `POST review/clarifications/raise` (`anchor`, `text`): **Raise as a question**, a non-blocking developer question whose `why` names the block. Raise is allowed only on a locked `clarifications.md`.
  - **Send back asks for confirmation without JavaScript:** without `confirm=yes` the page shows a confirmation form. Send back follows 9.8's table by stage number: `clarifications.md` at stage 5 and `plan.md` at stage 6 start the run; `plan.md` at 7 or later runs `HumanActions.planRevise`, then starts the run. A locked `clarifications.md` has no Send back and refuses new comments (nothing would read them); it offers Raise as a question instead.
  - **Refusals are 422** with the page, the refusal's first line and the text the developer typed (escaped). Also refused: no document, too early a stage, no comments, comments already sent back (the stored hash), a run that is not `IDLE`. An internal error (exit code 4) goes to the error page instead.
  - **Result codes:** `commented`, `sent-back`, `plan-revised`, `raised`; redirects are 303.
  - **Blocks** show their raw lines; no Markdown is turned into HTML. `review.js` only opens a block's comment form that is already on the page.
  - **Usage** (9.10): one table per stage, totals per stage and feature. **Terminal runs** (O-79) are the repo's Copilot sessions no `usage.jsonl` names, summed from `assistant.usage` events (or `session.usage_record`, whose shape is not documented); the newest 20 are listed.
- **B-12, Q&A, decisions, progress and the PR panel (WP35; lead's calls, for review).**
  - **Routes** (under `/r/{repo}/f/{feature}`): `questions` with `{qid}/answer` (`text`, `vsAssumption`), `{qid}/accept`, `{qid}/answer-for` (`text`, `by`, `vsAssumption`), `export` (a download) and `import` (multipart `file`, at most 1 MB; answers 200 with the report); `decisions/{stepId}` (`choice`, `text`; redirects to the timeline with `decided`); `progress` with `precheck` and `tasks/{task}/done-by-hand`; `pr` with `record`, `retargeted`, `merged`, `restack` and `status` (the last two answer 200 with their report).
  - **Every human-only button is confirmed on the server too:** without `confirm=yes`, the jar's PR, restack, precheck and done-by-hand actions answer with a confirmation page that posts the same fields. Answers and import have none.
  - **The open ask:** an answer to the question the run is waiting on calls `runner.answered(feature, stepId)`; any other answer does not.
  - **Progress reads the state, `plan.md` and the findings directly**, not `StatusService.report`: the report runs `StaleSync`, which writes, and a page must write nothing.
  - **A decision that is refused** renders the Q&A page at 422; a step that is not the open decision is refused before `choose`.
  - **Restack:** `onto` must be a target a merged PR below makes due. **Check merges** fetches, like `aisdlc pr status`.
  - **Follow-up for the lead:** `QuestionService.acceptRecommended` takes no source, so an accept in the UI was recorded as `developer, in chat`.
- **B-13, install, doctor, probe check 9 and dist (WP37; lead's calls, for review).**
  - **L14 is settled on the laptop:** the real UI jar honours `-Dloader.path=<folder>` (also `<bin>\..\runtime`, as in the `.cmd`, and a path naming the jar itself). The 14.2 fallback is not needed. The `it` test `LoaderPathArtefactTest` runs it (`mvn -B -o -pl aisdlc-ui verify -Pit`).
  - **`aisdlc-ui --check-loader-path`** (our design; the spec only named it): looks for the resource `META-INF/aisdlc-loader-marker.txt` and prints JSON; exit 0 when found, 1 when not.
  - **`aisdlc-ui --probe [--allow-model-calls]`** starts no server and prints one JSON line (`schema`, `ok`, `sdk`, `source`, `cli`, `engine`, `models`, `session`, `modelCall`, `failure{step,kind,message}`, `problems`); exit 0 on a pass, 1 on any failure. Its session's tool and permission gates refuse everything. A clash (`aisdlc:griller` twice), a missing tier model, or a reported model other than the griller's tier model makes `ok` false. `--probe` does not refuse a bad `ui.sdk` pair itself: the engine's failure shows in the JSON.
  - **Check 9** (`UiJarProbe`, replacing `ManualProbe.uiLater`) runs `java -Dloader.path=<runtime> -jar <ui jar> --probe [--allow-model-calls]` in an empty scratch folder, with the `.cmd`'s environment, and reads the last JSON line of stdout. It counts 1 premium request in the cost note even without the flag (no prompt is sent then).
  - **Doctor** gains `ui-jar` (the jar's `Implementation-Version` against `install.json`: FAIL when missing or different), `ui-sdk` (WARN when the range does not hold the protocol, like the existing protocol check), `ui-engine` (the UI's own `EngineLocator`; an untested CLI version WARNs) and `ui-running`.
  - **Setup and update:** the `.cmd` text is exactly 14.3's; the engine JAR is fetched only with `ui.runtime.source: mirror` (`mvn -B -q dependency:copy ... copilot-sdk-runtime:<sdk.current>:jar:win32-x64`), and a failed fetch refuses before the user environment changes. `update` is refused while `ui/instance.json` names a live PID (O-94); the message names the file to delete if the PID was reused.
  - **Dist:** the UI jar is the real Boot jar (both SDKs, no engine); the tool jar holds no SDK, Spring, Thymeleaf, Tomcat or `aisdlc/ui` entry.
- **B-14, features list, timeline, live run panel, approvals, terminal sessions (WP34; lead's calls, for review).**
  - **Routes:** `GET /`; `POST /r/{repo}/features` (`name`, `mode`, and for quick mode `description` and `apiChange=yes|no`; needs `install.json`; success goes back to `/?result=started`). Under `/r/{repo}/f/{feature}` (with and without a trailing slash): the timeline, and `POST run`, `check-again`, `retry`, `resume`, `stop-agent`, `next` (`confirm=yes`; `override=yes` and `reason` to go on anyway), `skip` (`stage`, `reason`, `confirm=yes`), `abandon` (`confirm=yes`, `adopt=yes`), `human/{action}` (`mode-full`, `ingest` `path`, `pin` `path` `name`, `restack` `onto`, `precheck`, `task-done` `task`, `split` `task` `reason`, `accept-edit` `file` `reason`; `confirm=yes`). `GET live`, `live/stream`, `live/agents/{session.agentKey}` and its stream; `sessions` pages. `POST /approvals/{requestId}` (`decision` once|run|deny, `scope` for run, optional `reason` for deny, hidden `repo` and `feature`); it redirects to the live panel with `allowed`, `allowed-for-run` or `denied`.
  - **Confirmation:** Next, Go on anyway, skip, abandon and every human action are confirmed in the browser (`data-confirm`) and on the server (a confirmation page without `confirm=yes`). Human actions are refused (422) while the run is moving.
  - **A deny's reason is optional** (7.2): blank becomes "denied by the developer", folded to one line and cut at 500 characters.
  - **Run the precheck** runs off the request thread, one per repo; the last outcome shows on the timeline.
  - **SSE:** `item` and `output` carry the activity sequence as the event id; `build` lines carry their own sequence in the data (B-4); each (re)connect first sends the current answer, the waiting permissions and the kept build lines. Agent text reaches the page through `textContent` only.
  - **Features list** reads the state alone, not `StatusService.report` (which writes).
  - **Quick start** writes `quick-description.txt` in the feature folder through `TextFiles` (as the start skill does) and deletes it if the start fails, because `StartService` reads the description only from a file.
  - **Stop options** become buttons by parsing the engine's option strings (`plan revise --split`, `task done --by-hand`, `state accept-edit`, `advance --override`); any other option is shown with a copy button.
  - **Terminal sessions** read the repo's `watch.copilotHome`, else `COPILOT_HOME`, else `~/.copilot`, as `aisdlc watch` does.
  - **Follow-ups for the lead:** a `StartService` overload that takes the description text; structured stop options from the engine; `UiRunners.settings()` to honour `watch.copilotHome` too.
- **B-15, evals: the SDK route and parity (WP38; lead's calls, for review).**
  - **`sdk-run`** takes, beyond 12.1, `--key` (grade at the end; resolves `issue:` entries of an answers file), `--cli-path` and `--timeout-minutes`; `snapshot` keeps what a run left for the parity check. `--stage grill|clarify|<n>` only checks the stage: the several-rounds eval advances to stage 5 by hand. Success is `done`, or a `human` stop for `export-questions` (an eval has no BA). Exit 0 done, 1 otherwise (still graded), 2 bad arguments.
  - **The eval permission broker's allow list:** a shell command is split at `;`, `&`, `|` and line ends outside quotes, and every part must be allowed; `$(`, a backtick, `>` or `<` outside quotes is refused. `shell(git status)` is exact; `shell(x:*)` is a whole-word prefix; `aisdlc.cmd` counts as `aisdlc`; `write` is unscoped as in the CLI; reads inside the workspace and the plugin folders. Every decision goes to `permissions.jsonl` with the raw request (for L7).
  - **The eval ask broker:** an answers file's terms first, then a chunk only when one entry alone has it, else the recommended answer. Choices get `accept`; a `tests` ask gets `reject` ("reject skipped tests").
  - **Parity:** the "at most 1 question matching neither" rule applies to each run (the stricter reading of D-063); mean recall at least 0.80 per route; margin at most 0.10. On the SDK route the reported model must be the tier model; on the CLI route the tier model must be among the usage's models. `same-brief` replaces only the workspace path. A guard refusal counts only when the allow list would have allowed the call.
  - **`-MaxCredits`** is `--max-ai-credits` on the CLI route and `--max-cost` (the sum of `assistant.usage` `cost`) on the SDK route; L4 checks that the second is premium requests.
  - **Found:** the engine's one-second timestamps hide an answer recorded in the same second as a round's start (`answersSinceLastRound`), so a fast fake run ends after one round; tests use a manual clock. Real runs take minutes.
  - **Costs:** batch grilling 1 premium request on either route; parity smoke (`-Sample 1 -Runs 1`) 2; the release gate 8; the several-rounds eval about 5 per route, report-only.
- **B-17, the laptop UI run kit (WP42; lead's calls, for review).**
  - **`New-BuildEvalWorkspace.ps1 -NoFeature`** stops before `aisdlc start`: the sandbox setup, the service repo with its bare origin, and the sample `.docx` and contract under `source/`. `run.json` says `"started": false`.
  - **`framework/evals/ui/Invoke-UiRun.ps1`** starts the sandbox's `aisdlc-ui.cmd` in the workspace, signs in with the launch token, and plays the developer **through the screens only**: every action is a form post with the cookie, `Host`, `Origin` and `confirm=yes`. To decide what to do it reads the jar's state with `aisdlc state show` (read-only) and the pages. Policy: Start in full mode; ingest and pin through the path fields; Run; Allow once for every permission request (each recorded); Accept recommended answers; `accept` patches and file lists, `reject` a tests ask; one review comment sent back on `clarifications.md` and one on `plan.md`; Export when the Q&A screen offers it; stub PR numbers from 101; Next; it never presses "Go on anyway", and stops on any stop, unexpected 422, run error, step limit or timeout.
  - `-ResumeCheck` (L10): stops the UI process tree it started during the first builder step, starts it again and presses Resume.
  - After the run: `aisdlc precheck --force` on the top branch as the human, then `grade-build`. Evidence for L1 to L14 goes to `out\ui-run.md` and `ui-run.json`; L13 (Edge) is left for the user.
  - The decision's type is not in the HTML, so the script reads `openStep.answer.ask.type` from the state. HTTP goes only to `127.0.0.1`, with the proxy off; the launch token is removed from the console copies.
- **B-18, an agent from a session's plugin folders is selected after the session opens (the lead, from the parity smoke run; lead's call, for review).**
  - **Found:** the first real SDK run (the parity smoke's SDK route) failed at `session.create`: "Custom agent 'aisdlc:griller' not found". The spike had never shown this path: in 4b the plain name failed and the qualified one was not retried, and in 9a the plugin was also installed user-wide.
  - **Probed on the laptop (no prompt, no premium request), CLI 1.0.96 with SDK 1.0.34:** an agent named in the session's options is looked up **before** the session's plugin folders load, so it fails. A session made with the plugin folders and no agent lists `aisdlc:griller` and the rest, and `selectAgent("aisdlc:griller")` then works. The plain name `griller` fails both ways, and so do agent folders with the plain name. Plugin folders on the client (`builtinPluginDirectories`) also work, but were not chosen: O-59 keeps the folders per session.
  - **The 1.0.34 adapter now names the agent in the options only when the spec has no plugin folders**; otherwise it selects the agent right after the session opens or resumes, then checks it as before. A select that fails is `AGENT_NOT_FOUND`, with no fallback to the default agent. The contract test reads "the agent" as the one the session runs.
  - **The 2.0.12 adapter needs no change:** on its bundled engine (1.0.125, protocol 4) an agent named in the options loads from the plugin folders, and a missing one is `AGENT_NOT_FOUND`.
  - The `sdk`-tagged `LegacySdkEngineSdkTest` now also opens a session on a temporary plugin folder against the real CLI (no prompt): its agent opens, and a missing agent is `AGENT_NOT_FOUND`.
- **B-16, the end-to-end and parity tests (WP40; lead's calls, for review).**
  - **`UiEndToEndTest`** (in `aisdlc.ui.e2e`) signs in with a real launch token and drives full mode from Start to stage 12, and quick mode with and without an API change, only through form posts from the pages that show them (Start, Run, Next, ingest and pin fields, Q&A answers, the decision panel's patches and a files ask, Allow once and Allow for the run, PR numbers). It checks what `EndToEndSlice1bTest` checks, with `AI-Model-Reported` in place of `AI-Model-Configured`, and that no step token, launch token or cookie value reaches a log line, an SSE event, a page, a redirect, the run view or a repo file.
  - **The test story** adds 1b's reviewer finding and fix, a non-blocking finding, and a files ask (a first attempt that writes outside the task's `Files`) on top of `StoryAgents`.
  - **`FrontEndParityTest`** runs 1b's full story and the quick story with an API change on two copies: copy A makes each CLI command's own service calls on a fixed clock (the picocli commands build their services on the system clock), copy B runs `StageRunner` with the buttons' `HumanActions`. It compares `plan.md`, `questions.json`, `clarifications.md`, `deviations.yaml`, the effective contract, `reports/*`, the PR files and every branch's commits and trees.
  - **What differs by front end, and is normalised:** an answer's `source` ("in chat" or "in the UI"; also copied into `deviations.yaml` and the audit report's patch table); step IDs (`acceptedStep`); the model trailer; the audit report's "X (reported; configured X)" when the two are equal. Commit IDs and the SHA-256 of a file equal after normalising are **mapped** (paired by order on each branch), not masked, so a report naming another commit still fails.
  - **Known, judged harmless:** the run view says `WAITING_FOR_APPROVAL` a moment before the broker lists the request, so a click in that window gets 422.
  - No bug was found in the screens; nothing in `src/main` changed.
- **B-19, what the parity smoke showed once the SDK route ran (the lead; lead's calls, for review).**
  - **L4 is settled on the laptop:** one batch grilling session through SDK 1.0.34 and CLI 1.0.96 costs **one premium request**. The CLI's own session log says so (`session.usage_checkpoint` and `session.shutdown`: `totalPremiumRequests: 1`). That session made 8 model calls, each `assistant.usage` with `cost: 1.0` (the model's multiplier); one had `initiator: "user"`, seven `initiator: "agent"`.
  - **So a premium request is a call the user started:** `EngineEvents.billedCost` counts a usage event's `cost` only when `initiator` is `user` (or absent, as before). The runner's usage lines (the usage page, the measures) and sdk-run's cost and `--max-cost` use it. Before, the SDK route summed every call and showed 8.
  - **The parity shape rule "no permission request outside the allow list" is report-only.** The eval broker refuses such a request as the CLI's `--allow-tool` does, but only the SDK route can log it; the CLI refuses it silently. Failing the SDK route alone on the same model behaviour would be one-sided. (In the smoke, the griller tried one PowerShell loop to read the design chunks; refused on both routes alike.)
  - **The smoke:** the CLI route 81.3% recall, the SDK route 100% (16 of 16), done in one session in 68 seconds. The margin (18.7 points) is one run per route; the gate averages 3 runs per route.
- **B-20, "Allow for the rest of this run" never covers a second command or another program (review finding B1; the lead).**
  - Found by the adversarial review, proven with a probe: after "all `aisdlc test` calls", the runner allowed `aisdlc test` followed by a second line, `$( )`, `( )`, a redirection, `.\aisdlc.cmd test`, `C:\x\aisdlc.ps1 test` and `java -jar .\aisdlc-evil.jar test` without the screen.
  - An `aisdlc:` scope now covers one line of printable ASCII with none of `; & | $ \` ( ) { } @ < >`, whose program is exactly `aisdlc` or `aisdlc.cmd` (no folder, no `java -jar` form). Any other single-line command gets only the exact-command scope.
  - A command of several lines (a line break, also U+0085, U+2028, U+2029) gets no scope at all: allowed once only, never remembered.
- **B-21, the cost is recorded in AI credits as well as premium requests (the user's question; the lead).**
  - **Found:** the user's Copilot plan ran out of credits during the laptop UI run. Since 2026-06-01 Copilot bills tokens as **AI credits** (one credit is USD 0.01). Business and Enterprise seats include credits equal to the seat price; annual Pro and Pro+ plans keep premium requests until they renew.
  - **What the CLI reports (1.0.96, read on the laptop):** every `assistant.usage` event carries `copilotUsage.totalNanoAiu` (10^9 nano AI units are one credit) and `copilotUsage.tokenDetails` with each token type's rate. Every model call is billed, whoever started it. The calls' figures add up to the session's own `accountingSnapshot.totalNanoAiu` in `session.shutdown` (9 calls, 20.18 credits). Rates seen for `claude-sonnet-5.5`, per million tokens: input USD 2.00, cache write 2.50, cache read 0.10, output 10.00.
  - **The month on the laptop:** the CLI sessions used 1,500 credits, the whole allowance. The UI run 439 (29 sessions, 248 model calls), five full build evals 518, fourteen grilling evals 207, five parity runs 206, the spikes 129. By token type: cache writes about 54%, output 32%, cache reads 13%, fresh input under 1%.
  - `EngineEvents.credits(data)` reads the figure (null when the event has none). A usage line gains `aiCredits` (left out when null; old lines read as null). The usage page shows **Premium requests** and **AI credits** per step, stage and feature (`n/a` when the engine reported none), and AI credits for terminal sessions.
  - **Terminal runs:** CLI 1.0.96 writes `session.usage_record` with the figures under `data.usage`. The page read them at the top level, so terminal sessions showed zero tokens. It now reads both shapes.
  - **Evals:** sdk-run's `usage.json` adds `totalAiCredits`; the cost reader reads the CLI's `totalNanoAiu` (its `copilot-usage.json`) as AI credits. `--max-cost` still counts premium requests.
- **B-22, review fixes in the runner, the screens and the adapters (findings B2, M3, M8, M9, m11, m12, m14; FP3).**
  - **A UI step's lease is renewed while its agent works (B2).** `StepEngine.renewLease(feature, stepId, token, pid)` restarts the step's and the run's lease and rewrites `guard.json` with the same agent step; nothing goes into the history. It refuses (exit 3) without the token, for another step, for the CLI's step, for another live UI process, and once the lease has run out. The runner renews at the start of every agent turn (Start, Continue, Retry, Resume) and, while a turn runs, when less than half the lease is left. A lease that ran out stops the turn; Retry on it runs nothing. Such a step shows IDLE, "Run starts afresh".
  - **An answered question is reported at once (M3).** When the held question already has an answer (given on the Q&A screen while the run needed Resume), Resume, Continue and Retry report it instead of waiting again.
  - **`ui.runtime.pluginFolders: install | none` (M8, the O-59 fallback).** `install` (the default) passes `install.json`'s plugin folders to each session. `none` passes none, so the sessions use the plugin installed in the Copilot CLI. Any other word is refused. Probe check 9 records `none` in `platform.local.yaml` when it finds a clash (`grillerCount > 1`), and says to run the probe again. The key sits under a probe prefix, so no new probe key was needed.
  - **A continued turn after Resume (M9).** When a session is resumed with pending work, `send` waits up to 2 seconds for a work event. If one comes, it waits for that continued turn to end, then sends the prompt. An end-of-turn event in that wait never ends the prompt's turn. Laptop check L10 should confirm that a real continued turn shows work within 2 seconds.
  - **A turn's end rejects its waiting permission requests (m11),** with "the agent's turn ended before the developer answered", and takes them off the screen; a late click changes nothing. The run's "allow for the rest of this run" choices stay.
  - **The guard's refusals are reported (m12).** Each tool call the guard denies goes out as a permission event `REFUSED_BY_GUARD` (note "refused by the aisdlc guard: ..."); the evals write it to `permissions.jsonl` as `by: guard`.
  - **The agent check fails closed (m14).** Qualified names are compared in full (`team-kit:griller` is not `aisdlc:griller`). An engine that cannot say which agent it selected gives AGENT_NOT_FOUND. Checked live on CLI 1.0.96 with the plugin-folder path; the `none` path needs the plugin installed in a Copilot profile (D-065), so laptop check L2 covers it.
  - Not changed: a question parked in the UI still expires after `steps.leaseMinutes`; a denied MCP call may be reported twice (both hooks call the same gate).
- **B-23, review fixes in the evals (findings M5, M6, M7, m12, m13; FP6).**
  - **The allow list (M5)** refuses `( ) { }` (so `@(` and `@{`) outside single quotes, a backtick or `$` inside double quotes, and typographic quotes (U+2018 to U+201F) anywhere.
  - **Parity needs the expected runs (M6).** `parity --runs <n>`: a route with fewer graded runs fails on quality ("N of the M expected run(s) were graded"). A run folder without `report.json` is a failed run and a `files` shape failure.
  - **A reported model (M7).** The SDK route's tier-model check counts a session's model only when it had usage events, or the state's reported model; otherwise "no model was reported".
  - **The tool log on both routes (m12):** parity reads `run/tools.jsonl` for the CLI and SDK routes alike.
  - **The model trailer's value (m13).** `expect.yaml` lists `trailers.models` (`claude-sonnet-5.5`); `grade-build --front-end cli|ui` (default `cli`) and `--model` (repeatable). The model trailer must name a tier model; `AI-Model-Reported` is accepted only for the UI. On the VDI, add the strong tier's model to `expect.yaml` or pass `--model`.
- **B-24, the CLI on the PATH can change by itself (found while checking B-22; the lead).** The laptop's `copilot.exe` on the PATH updated itself to 1.0.125 (protocol 4) on 2026-12-12. Against it, the 1.0.34 adapter refuses with PROTOCOL and points to `aisdlc doctor --probe`, as designed. The UI starts the CLI with `--no-auto-update`, but an interactive `copilot` may still update itself. The pinned copy the evals and the live tests use is `D:\Install\copilot-1.0.96` on the laptop; the VDI's pin is the platform's (`ui.runtime.cliPath`).
