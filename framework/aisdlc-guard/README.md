# aisdlc-guard

Stops AI agents from doing what only a person may do, and from changing files that are not theirs to change.

## What it does

- Decides each tool call an agent makes: allow it, deny it with a reason, or ask the developer.
- Applies most limits only while a run is open. A run is the time from an agent's first step to the next step for a person. A command only the developer may run is asked about even without a run.
- Exists in two forms with the same rules: Java (`GuardRules`) and PowerShell (`platform/guards/guard.ps1`). In the terminal, the setting `guards.form` picks the form. The web UI always uses the Java rules.
- Installs and removes the hook in a repo's `.github/copilot/settings.local.json`. A hook is a program that the Copilot CLI starts before each tool call. The file stays out of git.
- Reads `.aisdlc/local/guard.json`. There the engine (`aisdlc-engine`) says whether a run is open, which role the agent has, and which documents are locked.
- Writes one line for each tool call and each agent start to `.aisdlc/local/activity/`, for `aisdlc watch`.

## Where it sits

- **Uses:** `aisdlc-core`
- **Used by:** `aisdlc-cli`, `aisdlc-engine`, `aisdlc-install`, `aisdlc-probe`, `aisdlc-runner`
- **Commands:** `aisdlc guard`
- **Main outside library:** picocli

## Start reading here

| Class | What it is |
|---|---|
| `GuardRules` | All rules, as pure decision logic: one method `decide`, no files written |
| `HookInput` | One tool call as the Copilot CLI reports it, read tolerantly |
| `GuardState` | The content of `guard.json`: the open run, its agent step, role and locked documents |
| `GuardDecision` | The answer: allow, deny or ask, and the JSON text the CLI expects |
| `GuardCommand` | The program behind the hook: reads the call from stdin, prints the answer |
| `GuardInstaller` | Puts the hook into a repo's local Copilot settings, and takes it out |
| `ActivityFeed` | Writes the lines that `aisdlc watch` can read |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-guard -am "-Dtest=aisdlc/guard/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- Maven tests only the Java form. After each rule change, also run the PowerShell form by hand: `pwsh -NoProfile -File platform\guards\Test-Guard.ps1`. It takes about a quarter of an hour. A green run of all cases writes `platform/guards/tested.txt`; commit that file. The Maven build fails when the rules or the cases changed after that run. Add `-Filter <text>` to run only the cases whose ID holds that text, or `-Shell powershell` to test Windows PowerShell 5.1.
- A new Copilot CLI version may rename tools or fields. The accepted names are in `HookInput`, in `EDIT_TOOLS` of `GuardRules` and in `DEFAULT_WEB_TOOLS` of `GuardState`. Their twins in the script are `Read-HookInput`, `$EditTools` and `$DefaultWebTools`. Check 16 of `aisdlc doctor --probe` names web tools the guard does not know.
- The rules match text. They catch mistakes, not a determined attacker. So test look-alikes too: harmless calls that must stay allowed.
- When a call is refused for no clear reason, read `.aisdlc/local/guard-errors.log` in the repo.
- The hook names the fixed copy of the jar in the folder `bin` of the user home (`%LOCALAPPDATA%\aisdlc`, unless the developer moved it), which `aisdlc update` replaces (`Engine.hooksJar`). A repo started with an older aisdlc may still name the jar of one version. The next `aisdlc start` there corrects it. The same holds after `aisdlc setup --user-home <folder>`: repos started before it name the jar in the earlier folder, so that folder must stay until their features are finished.
- These commands are human-only: the guard asks the developer each time. Among them are `restack`, `sync` and `conflict undo`, because they move or force-push branches, and `cleanup`, because it deletes files. `cleanup --dry-run` only lists, so it is not asked about. `HUMAN_ONLY_COMMANDS` in `GuardRules` is the full list.
- The builder role may run `aisdlc conflict ask`. The agent that settles a merge conflict works with the builder's rules, and records with it what only the developer can decide.

## Extend it

### Forbid something new to agents

1. Find the place in `GuardRules`. For a network program, add it to `NETWORK_WORDS`. For a git command, use `GIT_ALWAYS_DENIED` (the whole run) or `GIT_STEP_DENIED` (only while an agent step is open). For another shell command, add a check in `genericSegment`. For a file, go to step 2.
2. A file needs two patterns, one for the edit tools and one for shell commands. Use `JAR_FILE_PATH` with `JAR_OWNED_TEXT` for a file the tool owns, or `BUILD_SETTINGS_PATH` with `BUILD_SETTINGS_TEXT` for a build setting. With only one of the two, the agent still gets through the other way.
3. Make the same change in `platform/guards/guard.ps1`. The names match: `$NetworkWords`, `$GitAlwaysDenied`, `$GitStepDenied`, `Test-GenericSegment`, `$RxJarFilePath`, `$RxJarOwnedText`, `$RxBuildSettingsPath`, `$RxBuildSettingsText`. Copy the reason text word for word. Use only Windows PowerShell 5.1 syntax and ASCII, and no .NET calls that Constrained Language mode blocks.
4. Add cases to `platform/guards/test-vectors.json`, the one list both forms must pass. A case has an `id`, a `guard` (a name from `guards` at the top of the file), an `input`, the `expect`ed answer and `reasonContains`. Add a denied edit, a denied shell command and an allowed look-alike. The cases that start with `rv-a3-` are a good example.
5. Add the start of your case IDs to the list in `GuardVectorsTest`. The test then fails if somebody removes the cases.
6. Run both suites: the Maven command above, then `Test-Guard.ps1`.
7. Tell the agents in `platform/instructions/platform.instructions.md` ("Hard limits"), and the users in `docs/usage-guide.md` (section 7).

### Let a role run one more `aisdlc` command

1. The roles are griller, planner, builder, reviewer and retro. Add the command to the role's case in `GuardRules.agentMayRun(String, List)`.
2. Add it to the role's text in `mayRunText`. The agent reads this list when a command is refused.
3. Do the same in `guard.ps1`: `Test-RoleMayRun` and `Get-MayRunText`.
4. Add cases to `test-vectors.json`: allow for this role, deny for each role that must not have it. Copy `1b-mkdir-builder-allow` and `1b-mkdir-planner-deny`.
5. Add the command to `commandsPerRoleFollowSectionSevenOfTheBuildSpec` in `GuardRulesTest`, then run both suites.
6. Name the command in the agent's file under `platform/plugin/agents/`. Without that, the agent does not know it.

### Make a command human-only

1. Add its form to `GuardRules.humanOnly`, and one example line to `HUMAN_ONLY_COMMANDS`.
2. Add the same form to `Test-HumanOnly` in `guard.ps1`.
3. Add cases with `expect` set to `ask`, with a run and without one. Copy `s2-any-ask-needs-done` and `idle-ask-pr-record`.
4. In `HumanOnlyCommandsTest`, add the form to the list and raise the expected size.
5. Give the web UI a way to do it: a public method in `HumanActions` (`aisdlc-engine`), and its entry in `BUTTONS` of `HumanActionsTest`. That test fails until both are there. Then add the button in `aisdlc-ui`.
6. Add the command to the table "Human-only commands" in `docs/usage-guide.md`.

## Do not break

- Both forms give the same answer to the same call. A difference means that the limits depend on the machine.
- The hook always exits with code 0. The Copilot CLI refuses every tool call when the hook fails.
- For "allow" the hook prints nothing. The CLI's own approval prompts then still happen. Never print an allow.
- The guard fails closed. A `guard.json` that cannot be read counts as an open run, and an error during a run means deny.
- `GuardInstaller` merges the settings file. It only touches entries marked `"aisdlc": true`, and it refuses a file it cannot read.
- `ActivityFeed` never throws, never changes a decision and never writes file contents.
