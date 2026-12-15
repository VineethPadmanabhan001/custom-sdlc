# aisdlc-copilot-current

It lets aisdlc go on working when the Copilot CLI (Copilot's command-line program) moves to the newer protocol, or when Copilot has to come from the company's Maven mirror instead of an installed CLI.

## What it does

- Puts the SDK `com.microsoft:copilot-sdk` behind the engine interface of `aisdlc-copilot`. This SDK accepts protocol 4 only. The other adapter, `aisdlc-copilot-legacy`, accepts protocols 2 and 3. That is why there are two.
- Is used when the setting `ui.sdk` is `current`. `aisdlc doctor --probe` sets `ui.sdk` from the protocol that the installed CLI speaks. `EngineFactory` in `aisdlc-copilot` then finds this adapter with Java's ServiceLoader.
- Starts the engine in one of two ways. With `ui.runtime.source: cli` it starts the installed CLI as a child process. With `mirror` it uses the engine JAR that `aisdlc setup` fetched from the Maven mirror, inside this process or as a child (`ui.runtime.mode`).
- Opens and resumes sessions, sends each tool call to the guards and each permission request to the developer. The guards are the fixed rules that stop an agent from doing what only a person may do.
- Turns each SDK event into JSON in the shape of the CLI's session log. This SDK names some events differently, so the adapter translates them.
- Turns the SDK's failures into an `EngineException` whose message names the fix.

## Where it sits

- **Uses:** `aisdlc-copilot`
- **Used by:** `aisdlc-ui`
- **Commands:** none
- **Main outside library:** `com.microsoft:copilot-sdk`

## Start reading here

| Class | What it is |
|---|---|
| `CurrentSdkEngine` | The adapter, and the only file that imports the SDK. Its Javadoc explains the ways to start the engine. Two classes inside it do most of the work while an agent runs: `CurrentSdkEngine.EventShaper` turns an SDK event into JSON, and `Sink` hands the events on in order and ends the turn. |
| `CurrentSdkEngineProvider` | The small class that ServiceLoader finds. It answers to `current`. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-copilot-current -am "-Dtest=aisdlc/copilot/current/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The tests show how it works. `CurrentSdkEngineContractTest` runs the contract that both adapters must pass. `CurrentSdkEngineTest` covers what is special to this SDK: translated events, the end of a turn, error texts, the agent check.
- These tests start no engine. Unlike `aisdlc-copilot-legacy`, this module has no test tagged `sdk` against a real one. After a change of the SDK, run `aisdlc doctor --probe` on a machine whose CLI speaks protocol 4: check 1 picks this adapter, and check 9 starts the engine through the UI's jar and opens a session without a prompt.
- This SDK's tool and usage events name a subagent only by `agentId`. `CurrentSdkEngine.EventShaper` copies it to `parentToolCallId`, on the assumption that it is the ID of the tool call that started the subagent. The Javadoc calls this an open point. If the live view shows a subagent's work in the wrong place, look here first.
- `startFailure` and `sessionFailure` read the English text of the SDK's messages. A new version may word them differently, and then the developer gets a general message instead of the fix.
- The contract test reaches the SDK's own JSON mapper by reflection (`com.microsoft.copilot.JsonRpcClient`). When that class moves, the test says so.
- The engine JAR (`com.microsoft:copilot-sdk-runtime`) must have the SDK's version. `UiRuntime` in `aisdlc-install` takes the version from `sdk.current` in `platform/compatibility.yaml`.

## Extend it

### Move to another version of this SDK

1. Change `copilot-sdk-current.version` in `pom.xml` of `framework`. Check that `jackson.version` there is still what both SDKs ask for.
2. Change `sdk.current` in `platform/compatibility.yaml`, and `protocols.current` if the SDK now accepts other protocols. `aisdlc doctor --probe` chooses the adapter from that range, and `aisdlc setup` fetches the engine JAR of that version.
3. Change the version in the tests that name it: `CompatibilityYamlTest` and `UiJarDistArtefactsTest` in `aisdlc-dist`, `UiJarArtefactTest` in `aisdlc-ui`, and `UiInstallTest` in `aisdlc-install`.
4. Run this module's tests. Look at `eventTypesNotInSdk` in the contract test: when the SDK gains an event that it lacked, take the type out of that set and drop its translation in `CurrentSdkEngine.EventShaper`.
5. Try it on a real engine, as above. The unit tests cannot show a change in what the engine does.

### Translate an event that this SDK names differently

1. Find the name and the fields that the rest of aisdlc expects: `EngineEvents` in `aisdlc-copilot`, and `ActivityModel` in `aisdlc-watch`.
2. Add a branch in the method `shape` of `CurrentSdkEngine.EventShaper`. Shell output is the example: `tool.shell_output` becomes `tool.execution_partial_result` with `partialOutput`.
3. If the event comes once per token, add it to `DROPPED` instead. Nothing reads such events.
4. Test it as `shellOutputBecomesPartialResult` in `CurrentSdkEngineTest` does. If the event must reach the live view, also extend `theActivityModelFoldsTheConvertedEvents`.

### Pass a new session option to the SDK

1. Add the field to `SessionSpec` and to the shared contract. The steps are in the README of `aisdlc-copilot`.
2. Set it in `toCreateOptions` and in `toResumeOptions`. This SDK groups options in small classes of its own, one for tools, one for plugins and so on. Leave the group unset when the value is empty.
3. Read it back in `sessionOptions` and `resumeOptions` in `CurrentSdkEngineContractTest`.

## Do not break

- **Only `CurrentSdkEngine.java` imports the SDK.** The contract test scans the sources. It keeps a change of SDK inside one file.
- **An allowed tool call gets no answer, never "allow".** The SDK's own `allow()` could skip the developer's approval. The SDK's approve-all handler is forbidden in the whole module, and a test looks for it.
- **A gate that fails refuses the call.** The same holds for the second hook, which sees calls to MCP tools (tools of an outside server).
- **The session runs with the agent that was asked for, or not at all** (`verifyAgent`). An engine that does not know the agent may fall back to its default agent.
- **Nothing waits without a limit.** A turn ends at most `ABORT_WAIT` (10 seconds) after the developer stops it, also when the engine does not answer. `close()` ends a start that is still waiting.
- **Callbacks never block and never throw.** They run on the SDK's threads. Events that come before the session has its ID wait in order and are then handed on.
- **The engine JAR is never packed into aisdlc.** `UiJarArtefactTest` checks it. `aisdlc setup` and `aisdlc update` fetch it, and only for `mirror`.
