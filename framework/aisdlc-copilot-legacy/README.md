# aisdlc-copilot-legacy

It lets aisdlc drive the Copilot CLI (Copilot's command-line program) in the versions that speak the older protocol, which includes the version that this release is tested with.

## What it does

- Puts the SDK `com.github:copilot-sdk-java` behind the engine interface of `aisdlc-copilot`. This SDK accepts protocols 2 and 3. The other adapter, `aisdlc-copilot-current`, accepts protocol 4 only. That is why there are two.
- Is used when the setting `ui.sdk` is `legacy`, which is the default. `aisdlc doctor --probe` sets `ui.sdk` from the protocol that the installed CLI speaks. `EngineFactory` in `aisdlc-copilot` then finds this adapter with Java's ServiceLoader.
- Starts the installed CLI as a child process, checks the protocol and the sign-in, lists the models, and opens and resumes sessions.
- Turns each `SessionSpec` into the SDK's options, each tool call into a question to the guards, and each permission request into a question to the developer. The guards are the fixed rules that stop an agent from doing what only a person may do.
- Turns each SDK event into JSON in the shape of the CLI's own session log, so the live view reads both the same way.
- Turns the SDK's failures into an `EngineException` whose message names the fix.
- Cannot use an engine from the Maven mirror (`ui.runtime.source: mirror`). No engine JAR exists for this SDK.

## Where it sits

- **Uses:** `aisdlc-copilot`
- **Used by:** `aisdlc-evals`, `aisdlc-ui`
- **Commands:** none
- **Main outside library:** `com.github:copilot-sdk-java`

## Start reading here

| Class | What it is |
|---|---|
| `LegacySdkEngine` | The adapter, and the only file that imports the SDK. Read its Javadoc first: it lists what is set, and what is left out on purpose. |
| `LegacySdkEngineProvider` | The small class that ServiceLoader finds. It answers to `legacy`. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-copilot-legacy -am "-Dtest=aisdlc/copilot/legacy/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The tests show how it works. `LegacySdkEngineContractTest` runs the contract that both adapters must pass. `LegacySdkEngineTest` covers what is special to this SDK: hooks, permission replies, error texts, the agent check. `LegacySessionTest` covers how a turn ends: normal end, error, stop, time-out, the CLI gone.
- These tests start no CLI. They build the SDK's option objects and read them back. So after a change of the SDK or the CLI, also run the tests tagged `sdk` by hand, after an `mvn install` of the whole build: `mvn -Psdk -pl aisdlc-copilot-legacy verify`. Give the CLI with `-Daisdlc.sdk.cliPath=<path to copilot.exe>`. `LegacySdkEngineSdkTest` then starts the real CLI. It needs a signed-in CLI and calls no model.
- `startFailure` and `sessionFailure` read the English text of the SDK's and the CLI's messages ("protocol version mismatch", "not found"). A new version may word them differently, and then the developer gets a general message instead of the fix.
- The CLI looks up an agent that is named in the session's options before it loads the session's plugin folders. So with plugin folders the adapter selects the agent after the session has opened (`selectsAfterOpen`). Keep this order until a real CLI shows that it is no longer needed.
- `toSessionConfig` and `toResumeConfig` set the same options on two SDK classes that share no type. Change both.
- `aisdlc-evals` always uses this adapter, whatever `ui.sdk` says.

## Extend it

### Move to another version of this SDK

1. Change `copilot-sdk-legacy.version` in `pom.xml` of `framework`. Check that `jackson.version` there is still what both SDKs ask for.
2. Change `sdk.legacy` in `platform/compatibility.yaml`, and `protocols.legacy` if the SDK now accepts other protocols. `aisdlc doctor --probe` chooses the adapter from that range.
3. Change the version in the tests that name it: `CompatibilityYamlTest` and `UiJarDistArtefactsTest` in `aisdlc-dist`, `UiJarArtefactTest` in `aisdlc-ui`, and the protocol range in `LegacySdkEngineSdkTest`.
4. Run this module's tests, then the `sdk` tests by hand. Look first at the protocol message (`theSdksProtocolRefusalBecomesProtocolWithTheFix`) and at what the SDK's new options do when nobody sets them.

### Pass a new session option to the SDK

1. Add the field to `SessionSpec` and to the shared contract. The steps are in the README of `aisdlc-copilot`.
2. Set it in `toSessionConfig` and in `toResumeConfig`. Leave the option unset when the value is empty, as the others do.
3. Read it back in `sessionOptions` and `resumeOptions` in `LegacySdkEngineContractTest`.

### Give the developer better advice for a failure

1. Find where the failure arrives: `startFailure` for a CLI that does not start, `sessionFailure` for a session that does not open.
2. Match the failure there and return an `EngineException` with the fitting `Kind` and a message that names the fix. The runner opens a new session when a resume fails, but not for the kinds `STOPPED` and `AGENT_NOT_FOUND`.
3. Test it as `otherStartFailuresNameTheFix` or `aSessionTheEngineRefusesIsMappedToWhatTheRunnerShows` in `LegacySdkEngineTest` do.
4. Do the same in `CurrentSdkEngine` if that SDK can fail in this way. Add the message to the table of messages in `docs/usage-guide.md`.

## Do not break

- **Only `LegacySdkEngine.java` imports the SDK.** The contract test scans the sources. It keeps a change of SDK inside one file.
- **An allowed tool call gets no answer, never "allow".** The SDK's own `allow()` could skip the developer's approval. The SDK's approve-all handler is forbidden in the whole module, and a test looks for it.
- **A gate that fails refuses the call.** The same holds for the second hook, which sees calls to MCP tools (tools of an outside server).
- **The session runs with the agent that was asked for, or not at all.** If the CLI selected another agent, or cannot say which one, the adapter closes the session with `AGENT_NOT_FOUND`.
- **The CLI restarts only through `start()`.** The SDK's automatic restart is off, so the developer sees a crash and decides.
- **No option is set that `SessionSpec` does not name**, apart from the fixed ones in `toSessionConfig`. Extra handlers would let an agent ask the developer past the screens.
