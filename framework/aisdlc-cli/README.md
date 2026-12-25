# aisdlc-cli

This project is the front door of the tool: it turns what a developer types after `aisdlc` into the right action, and packs everything that is needed for it into one file.

## What it does

- Builds `aisdlc.jar`, the tool itself: one runnable jar that holds all modules it uses and their libraries. (Such a jar is called shaded.) Java 17 or later is enough to start it.
- Registers every command in one list, `Main.commands()`. The commands themselves live in the modules that do the work, in a package `cli`.
- Joins commands that span two modules. For example `aisdlc pr open` needs the step engine, so its class is in `aisdlc-engine`, while the rest of `aisdlc pr` is in `aisdlc-vcs`.
- Gives every command the same behaviour: `--help` and `--version`, UTF-8 output, and fixed exit codes.
- Turns errors into one line on the error stream and an exit code: 0 all is well, 1 a check failed, 2 wrong use, 3 refused for now, 4 an internal error. `AisdlcException` of `aisdlc-core` carries the code.
- Holds one command of its own, `aisdlc config get`, which shows a setting as the tool sees it after all configuration files are merged.

## Where it sits

- **Uses:** `aisdlc-engine`, `aisdlc-watch`, `aisdlc-plan`, `aisdlc-build`, `aisdlc-vcs`, `aisdlc-report`, `aisdlc-contract`, `aisdlc-questions`, `aisdlc-guard`, `aisdlc-ingest`, `aisdlc-docs`, `aisdlc-lint`, `aisdlc-install`, `aisdlc-probe`, `aisdlc-deps`
- **Used by:** `aisdlc-dist`
- **Commands:** `aisdlc config get`
- **Main outside library:** picocli (it reads the command line and prints the help)

## Start reading here

| Class | What it is |
|---|---|
| `Main` | The entry point: the list of commands, how they are joined, and how errors become exit codes. |
| `Main.Version` | What `aisdlc --version` prints. |
| `BaseCommand` | The base of a command in this module: `--json`, the hidden `--repo`, and the output helpers. |
| `ConfigCommand` | The smallest complete example of a command with a subcommand. |
| `src/main/resources/aisdlc-version.properties` | Maven writes the project's version into this file during the build. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-cli -am "-Dtest=aisdlc/cli/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- `CommandsTest` holds the full list of commands and asks each one for its `--help`. It fails after every command that is added or taken away.
- The commands for help with merges come from two modules: `aisdlc sync`, `aisdlc clone` and `aisdlc restack` from `aisdlc-vcs`, and `aisdlc conflict` and `aisdlc cleanup` from `aisdlc-engine`. `Main.commands()` lists them side by side.
- `aisdlc.cmd` sets `AISDLC_HOME` and `AISDLC_TEAM_DIR`, and `AISDLC_USER_HOME` when it is not set. So a command started through it finds the developer's folder also after `aisdlc setup --user-home`. A jar started with `java -jar` gets only what the environment holds.
- `SmokeTest` and `LinkedCommandsTest` run real commands in a temporary repo, with a copy of the real `platform` folder. They set `AISDLC_HOME` and `AISDLC_USER_HOME` to temporary folders. Do the same in a new test, or it writes to your own `repos.json`.
- `MainTest` expects the version as a fixed text, so it needs a change with each new version. `aisdlc-dist` has the list of all such places.
- The tests run on the classes, not on the packed jar. When you change the shade plugin in `aisdlc-cli/pom.xml`, also run the tests of `aisdlc-dist`, which open the jar.
- For the stack trace of an internal error, set the environment variable `AISDLC_DEBUG` and run the command again.

## Extend it

### Add a command

1. Write the work as a class in the module it belongs to, and test it there. The command only reads the options, calls that class and prints.
2. Add the command class to that module's package `cli`. Use the base class there: `EngineCommand` in `aisdlc-engine` (it adds `--feature`), `VcsCommand` in `aisdlc-vcs`, `BuildCommandBase` in `aisdlc-build`, `CommandBase` in `aisdlc-ingest` and `aisdlc-contract`. A module without one has its own `--json` and `--repo` options: copy a command next to yours. `BaseCommand` is only for this module, because no module that holds commands can depend on `aisdlc-cli`.
3. Describe the command and each option in the annotations. `--help` is made from them. Support `--json` with one JSON object.
4. For an error throw `AisdlcException`: `usage` (2), `refused` (3) or `checkFailed` (1). The message must say what to do next.
5. Register it in `Main.commands()`. If its module is new, add the dependency to `aisdlc-cli/pom.xml`, and the module and its version to the `pom.xml` of `framework`.
6. Add its name to the list in `CommandsTest`. If it is part of the daily work, add a run to `SmokeTest`.
7. Decide who may run it. While an agent works, the guard refuses each command that is not on the agent's list, so nothing is needed when no agent uses it. For an agent see the next task. For a command that only a person may run see the README of `aisdlc-engine`.
8. Describe it in `docs/usage-guide.md`.

### Let an agent run a command

1. Add it to the roles that need it in `GuardRules.agentMayRun` (module `aisdlc-guard`), and to the text the agent reads after a refusal, `mayRunText`.
2. Make the same two changes in `platform/guards/guard.ps1`, in `Test-RoleMayRun` and `Get-MayRunText`. It is the same guard, written in PowerShell.
3. Add cases to `platform/guards/test-vectors.json`: one role that may run it and one that may not. `GuardVectorsTest` and `platform/guards/Test-Guard.ps1` check both guards against this file.
4. Check the command's own input strictly. An agent can pass anything. `AgentFolders`, the work behind `aisdlc mkdir`, is a good example.
5. Tell the agent about it, in its brief template or its agent file. The README of `aisdlc-engine` says how.

### Make a command of one module do more with the engine

A module below the engine cannot call it. The engine therefore extends that module's command, and this project registers the extended one.

1. Make the part that changes overridable in the original command, as `CheckPlanCommand` does with its method `result`.
2. Write the subclass in the package `aisdlc.engine.cli` of `aisdlc-engine`. `IngestCommand` there is the example: it runs the plain ingest, then marks outdated questions.
3. Register the subclass in place of the original. A main command goes into `Main.commands()`. A subcommand is added or replaced in `Main.commandLine`, as `PrOpenCommand` and `QuestionsImpact` are.
4. Add a check to `CommandsTest` that the registered class is yours. Otherwise the plain command can come back unnoticed.

## Do not break

- The exit codes and their meaning. The skills in the Copilot CLI act on them: 3 means "not now", not "broken".
- Results go to standard output, errors and warnings to the error stream. With `--json` the output is exactly one JSON object, because other programs read it.
- Command names. The guards, the skills, the briefs and the guides all name them. Search the whole `framework` folder before you rename one.
- No Spring and no Copilot SDK in this jar. They belong to the web UI's jar. `UiJarDistArtefactsTest` checks it.
- The shade plugin must go on merging the files under `META-INF/services`. `aisdlc doctor --probe` finds its checks through them.
- The entry `Implementation-Version` in the jar's manifest. The line `AI-Framework` in commits and the audit reports take the version from it.
