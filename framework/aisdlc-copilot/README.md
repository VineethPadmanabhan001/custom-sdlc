# aisdlc-copilot

It gives the rest of aisdlc one fixed way to talk to GitHub Copilot, so that a change of Copilot version touches one small place and not the whole tool.

## What it does

- Defines the engine interface: start Copilot, open or resume a session with one agent, send a prompt, wait for the end of the turn. A turn is one prompt and all the work the agent does for it.
- Carries two questions back to the caller while an agent works: may this tool call run (`ToolGate`, the guards), and does the developer allow this request (`PermissionGate`). The guards are the fixed rules that stop an agent from doing what only a person may do.
- Finds the Copilot CLI, Copilot's command-line program, and builds the environment that it is started with.
- Picks the adapter. An adapter is a module that puts one Copilot SDK (GitHub's Java library) behind this interface. There are two, because no single SDK covers every CLI: the SDK and the CLI speak a protocol, and each SDK accepts only some versions of it. `aisdlc-copilot-legacy` accepts protocols 2 and 3. `aisdlc-copilot-current` accepts protocol 4 only.
- The setting `ui.sdk` says which adapter to use: `legacy` (the default) or `current`. `aisdlc doctor --probe` sets it: check 1 asks the installed CLI for its protocol, looks it up under `protocols` in `platform/compatibility.yaml`, and writes `ui.sdk` to `platform.local.yaml` in the user home. At run time `EngineFactory` finds the adapter with Java's ServiceLoader, so no caller names an adapter class.
- Holds no SDK itself. Its test-jar holds the fake engine that most tests of the UI and the runner use, and the contract test that both adapters must pass.

## Where it sits

- **Uses:** `aisdlc-core`
- **Used by:** `aisdlc-copilot-current`, `aisdlc-copilot-legacy`, `aisdlc-evals`, `aisdlc-install`, `aisdlc-runner`, `aisdlc-ui`
- **Commands:** none
- **Main outside library:** Jackson

## Start reading here

| Class | What it is |
|---|---|
| `CopilotEngine` | The interface: start, status, models, open, resume, close. Its Javadoc has the life cycle and the thread rules. |
| `AgentSession` | One session with one agent: send a prompt, abort, close. |
| `SessionSpec` | Every option of a session: agent, model, folders, excluded tools, the two gates. |
| `EngineFactory` | Picks the adapter for a `ui.sdk` value. |
| `EngineLocator` | Finds the CLI: the setting `ui.runtime.cliPath`, then `install.json`, then the `PATH`. |
| `EngineEvents` | The names of the events a session sends, and how the cost is read from them. |
| `PermissionAsk` | One permission request, read tolerantly from what the SDK gives. |
| `ContinuedTurn` | What both adapters use to wait for a turn that a resumed session carries on by itself. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-copilot -am "-Dtest=aisdlc/copilot/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- When the release is tested with a new CLI version, add the version to `copilotCli` in `platform/compatibility.yaml`. `EngineLocator` warns about every version that is not in that list. The warning does not stop the UI.
- A change to `CopilotEngine` reaches the two adapters, `FakeCopilotEngine` in this module's test-jar, and the classes that wrap an engine in `UiCopilot` (`aisdlc-ui`) and `RunLimits` (`aisdlc-evals`).
- `CopilotEngineContract` is not run here as it is. `CopilotEngineContractTest` runs it on a stand-in, and each adapter has a test class that extends it. After a change, run the tests of both adapters too.
- `EngineException` messages are shown to the developer as they are. Keep the fix in the message, and keep the table of messages in `docs/usage-guide.md` in step.

## Extend it

### Support a new Copilot SDK or protocol version

1. Check first whether a newer version of an SDK that is already here accepts the protocol. Then it is a version change in one adapter: follow "Move to another version of this SDK" in the README of `aisdlc-copilot-current` or `aisdlc-copilot-legacy`.
2. For a third SDK, add its `ui.sdk` value as a constant in `CopilotEngineProvider`, next to `LEGACY` and `CURRENT`. Extend `InterfaceTypesTest`.
3. Make the module by copying `aisdlc-copilot-current`. Add it to `modules` and `dependencyManagement` in `pom.xml`, with the SDK's version as a property.
4. Write three things in it: the adapter (the only file that may import the SDK), a `CopilotEngineProvider`, and the file `META-INF/services/aisdlc.copilot.CopilotEngineProvider` that names the provider.
5. Write its test class that extends `CopilotEngineContract`, and add the SDK's package to `SDK_PACKAGES` there.
6. Let the UI use it: a dependency with scope `runtime` in `aisdlc-ui/pom.xml`, and the value in `SDKS` in `UiSettings`.
7. Let the tool choose it: `sdk` and `protocols` in `platform/compatibility.yaml`, then `Compat` and `ProtocolProbe` in `aisdlc-probe`, and `protocolCheck` in `Doctor` (`aisdlc-install`). Extend `ProtocolProbeTest`, `DoctorTest` and `CompatibilityYamlTest`.
8. Extend the tests that list what is in the UI jar, `UiJarArtefactTest` and `UiJarDistArtefactsTest`, and the import test `RunnerSourceScanTest`. Update the comment at `ui.sdk` in `platform/platform.yaml`.

### Tell the runner about a new engine event

1. Add the type's name to `EngineEvents`. If it shows an agent at work, add it to `ContinuedTurn.WORK` too.
2. Check that both adapters pass it on. They pass on every type except per-token pieces of text. If one SDK names the event differently, translate it in `CurrentSdkEngine.EventShaper`, as is done for shell output.
3. Add a made-up example to `EVENT_FIXTURES` in `CopilotEngineContract`, and the fields that must survive to `KEPT`. `KEPT` is a `Map.of` with ten entries, which is its limit: turn it into `Map.ofEntries`. If one SDK has no such event, name the type in `eventTypesNotInSdk` in that adapter's contract test.
4. Let the fake engine send it. `Turn.event` in `FakeCopilotEngine` sends any type; add a method of its own when many tests need it.
5. Read it where it is needed: `UsageRecorder.Tally` in `aisdlc-runner` for figures, or `ActivityModel` in `aisdlc-watch` for the live view. `ActivityModel` also reads the CLI's own session log, so use the field names of that log.

### Give every agent session a new option

1. Add the field to `SessionSpec`, with its meaning in the Javadoc. Copy a list in the constructor, as the others do.
2. Set it in both adapters, for a new session and for a resumed one: `toSessionConfig` and `toResumeConfig` in `LegacySdkEngine`, `toCreateOptions` and `toResumeOptions` in `CurrentSdkEngine`.
3. Add it to `CopilotEngineContract.SessionOptions`, and to `fullSpec` and `assertEveryField` in the same class, and read it back in both contract tests.
4. Fill it in `SessionSpecs.forAgent` in `aisdlc-runner`, and test it in `SessionSpecsTest`. The compiler shows the other places that make a `SessionSpec`, such as `UiProbe` in `aisdlc-ui`.

## Do not break

- **Both gates fail closed.** A gate that throws or returns null means "refused". Otherwise a bug in the guards would let an agent do anything.
- **There is no "allow" from the tool gate and no "approve for the session".** `ToolDecision` and `PermissionReply` leave them out on purpose. With them, the engine could skip the developer's approval.
- **Callbacks return at once.** The listener and the gates run on the engine's own threads. A request that waits for the developer is an incomplete future, never a blocked thread.
- **The CLI gets a full copy of the environment.** The SDKs replace the child's whole environment with the map they are given, so a partial map would lose `PATH` and the proxy settings. `ChildEnvironment` also turns off telemetry and self-update.
- **Main code uses only the JDK, `aisdlc-core` and Jackson, and registers no provider.** `SourceScanTest` checks it, so no setting can ever select the fake engine.
