# aisdlc-core

It holds what every other part of aisdlc shares: the settings, the record of how far each piece of work is, and the safe way to run programs and write files.

## What it does

- Merges the settings. The order is: built-in defaults, `platform.yaml` (the platform team), `platform.local.yaml` (what `aisdlc doctor --probe` found on this machine), `team.yaml` (the team kit, a git repo with a team's own settings and texts), `.aisdlc/config.yaml` (the repo). The later file wins, key by key.
- Reads and writes the state of a feature. A feature is one piece of work, from the design to its merged pull requests. Its state is one JSON file, `.aisdlc/local/<feature>.json`, with the stage, the tasks, the attempts and the history.
- Knows every path: in the service's repo, in the developer's user home, in the platform home (the folder of the installed aisdlc version) and in the team kit.
- Runs external programs such as Maven, with a timeout, a log and a limit on the output. Runs git in one repo.
- Reads and writes JSON, YAML and text in one fixed form.
- Finds and fills in text templates. The repo's version wins over the team kit's, and that one over the platform's.
- Gives every command the same error type, with a fixed set of exit codes.
- Tells how a repo's Spring Boot code is laid out: an application, or an API library whose only application class is in the test folder. The setting `project.layout` names it; the default reads the code.

## Where it sits

- **Uses:** nothing of aisdlc
- **Used by:** `aisdlc-build`, `aisdlc-copilot`, `aisdlc-deps`, `aisdlc-docs`, `aisdlc-engine`, `aisdlc-evals`, `aisdlc-guard`, `aisdlc-ingest`, `aisdlc-install`, `aisdlc-knowledge`, `aisdlc-lint`, `aisdlc-plan`, `aisdlc-probe`, `aisdlc-questions`, `aisdlc-report`, `aisdlc-runner`, `aisdlc-ui`, `aisdlc-vcs`, `aisdlc-watch`
- **Commands:** none
- **Main outside library:** Jackson (JSON and YAML)

## Start reading here

| Class | What it is |
|---|---|
| `Config` | The merged settings, and the rules on who may set what. |
| `FeatureState` | The state of one feature, field by field, and the step from an older file form to the current one. |
| `StateStore` | The only reader and writer of state files: lock, revision number, backup, hash. |
| `Paths` | Every path inside a service's repo. |
| `Locations` | Where the platform home, the team kit and the user home are. |
| `UserHome` | Every path in the developer's own aisdlc folder. |
| `ProjectLayout` | Whether a repo is an application or an API library, from the setting or from the code. |
| `ProcessRunner` | How a program is started. Tests pass a lambda in its place. |
| `AisdlcException` | The error that ends a command, and what each exit code means. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-core -am "-Dtest=aisdlc/core/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- Nearly every module uses this one. After a change to a public method, build all modules, not only this one.
- The settings stand in two files: `aisdlc-core/src/main/resources/aisdlc/core/defaults.yaml` and `platform/platform.yaml`. Change both. `ConfigTest` compares only a chosen list of keys. A few values differ on purpose, such as `approvals.repoReads`: without a platform file, every read asks.
- The Jackson version is `jackson.version` in the parent `pom.xml`. It is the version that both Copilot SDKs ask for, so do not move it alone.
- Other modules and tools read the files written here: the state file, `install.json` (`InstallInfo`) and the activity lines (`ActivityFiles`). Treat a renamed field as a change of the file form.
- A test must not depend on the real clock or start a real Maven. Use `Clock.manual` and a fake `ProcessRunner`.
- The user home is `%LOCALAPPDATA%\aisdlc`, or the folder that the variable `AISDLC_USER_HOME` names. A developer moves it with `aisdlc setup --user-home <folder>` (`aisdlc-install`). Take every path in it from `UserHome`, and never write the standard folder into code or a message.
- `InstallInfo` holds one value that the developer chose, `cloneDir`: the folder for clones of other repos, from `aisdlc setup --clone-dir`. It is absent from `install.json` until it is set. `cloneDirPath` gives it only when it is a full path.
- The field `conflict` of `FeatureState` holds a restack or sync that paused at a conflict, with the agent's questions. `Restack` in `aisdlc-vcs` writes it and `ConflictPath` in `aisdlc-engine` carries it on. It is absent from the file when null, so it needed no new schema number.
- `Trailers` has one more line for commits, `AI-Conflict-Agent`: the agents that settled a conflict in a replayed commit. The counts of agent work do not read it.

## Extend it

### Add a setting

1. Add the key with its default and a short comment to `aisdlc-core/src/main/resources/aisdlc/core/defaults.yaml`. The tool then works without any platform file, for example in tests.
2. Add the same key to `platform/platform.yaml`, with the same value unless you have a reason.
3. Decide who may set it. Without any code, the team kit and the repo may both override the platform. To limit that, change `Config`:
   - platform only: one key goes into `PLATFORM_ONLY_KEYS`, a whole group into `PLATFORM_ONLY_PARENTS`;
   - platform and team, but not a repo: add the top-level key to `NOT_FROM_REPO`;
   - `aisdlc doctor --probe` may write it: add it to `PROBE_KEYS`;
   - a team or a repo may only make it stricter: write a rule of its own, as `onlyStricter` does for `approvals`.
4. If you limited it, name the key in the Javadoc of `Config` and in the comment at the top of `platform/platform.yaml`. A value set in the wrong file is dropped with a warning; you need no code for that.
5. Read it in the module that needs it, with the same default. Put several keys into one small record that also refuses bad values, as `InputSettings` in `aisdlc-ingest` does.
6. Test it in `ConfigTest`. Copy `theNewKeysHaveDefaultsAndGuardsFormDefaultsToJava` for the default, and `theNewPlatformOnlyKeysAreDroppedFromTeamAndRepo` for a limit. Add the key to the list in `theRealPlatformYamlHoldsTheSameNewKeysAsTheDefaults`. For a probe key, extend `SettingsFileTest` in `aisdlc-probe` too.
7. If a team may change it, add a row to "Settings a team can change" in `docs/usage-guide.md`.
8. Check the result with `aisdlc config get <key>`. It prints the merged value and any warning.

A list replaces the list of the level below. Only `network.docsGroups` and `approvals.askFirst` add up over the levels, with code of their own. A key with an empty value is ignored.

### Add a field to the feature state

1. Add a public field to `FeatureState`, or to the nested class it belongs to, with a Javadoc line that says when it is null. Put its name into that class's `@JsonPropertyOrder`.
2. Decide what may happen when an older aisdlc writes the same file. It drops fields that it does not know, without a word.
   - The loss is harmless: keep the schema number. Annotate the field with `@JsonInclude` (`NON_NULL`, or `NON_EMPTY` for a list), so that it is absent from the file until it is used. `FeatureState.OpenStep.sdkSessionId` is an example.
   - The loss does harm, or an existing value changes its meaning: raise `FeatureState.SCHEMA` by one. An older aisdlc then refuses to write the file and asks for `aisdlc update`.
3. Make older files readable. In `migrate()`, give a missing list, map or object its empty value, and convert old values under a check of the old schema number. The rest is done for you: the first write keeps a copy, `<feature>.json.schema<n>.bak`, and `aisdlc update` rewrites the files of every known repo (`RepoRegistry` in `aisdlc-install`).
4. Two classes read the schema and the stage from the raw JSON: `KnowledgeInstall` in `aisdlc-install` and `BuildGrader` in `aisdlc-evals`. Change them when the stage numbers change.
5. `StateRebuild` in `aisdlc-engine` makes a new state from git and the feature's documents when the file is lost. Fill in the field there if it can be worked out.
6. Change state only inside `StateStore.update`. It reads, changes and writes under one lock.
7. Test it. For an optional field copy `StateSlice1cFieldsTest`: an old file reads, null stays out of the file, the value comes back. For a new schema copy `StateSchema3Test`, and correct the fixed numbers in it, in `StateSchema2Test` and in `StateStoreTest`.

### Add a file that aisdlc keeps

1. Add a method next to its neighbours: to `Paths` for a file in a repo, to `UserHome` for a file of the developer's machine. Files under `.aisdlc/local` stay out of git. Files under `docs/aisdlc/<feature>` are committed and reviewed.
2. Pass each name that comes from outside through `Feature.require` or `segment`, as the neighbours do, so that a bad name cannot leave the folder.
3. Write it with `TextFiles.writeAtomic` or `Json.write`.
4. Extend `PathsTest` or `UserHomeTest`.

## Do not break

- **Only `StateStore` writes state files.** It keeps a hash of its last write, and `aisdlc check state` reports a file that something else changed.
- **An older aisdlc never overwrites a newer state file.** `StateSchema2Test` checks it. Otherwise a developer with an old version would lose data without knowing.
- **A repo cannot loosen what the platform fixed.** Platform-only keys are dropped from the team and repo files, approvals can only get stricter, and a repo cannot set `knowledge`, because that decides which instructions reach the agents.
- **Output is always the same bytes for the same content:** keys in their declared order, two spaces, LF line ends, UTF-8 without a byte order mark. Hashes and git diffs rest on it. Do not change the shared mappers in `Json`.
- **The exit codes keep their meaning:** 0 done, 1 a check failed, 2 wrong use, 3 refused, 4 internal error.
- **Writing the activity lines never throws.** `ActivityFiles` is called from the guards' hooks, and a hook must not fail because a log cannot be written.
