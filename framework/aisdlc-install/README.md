# aisdlc-install

Installs aisdlc on a developer's computer, brings it to a new version, and checks that the installation is healthy.

## What it does

- `setup` installs once: the commands on the user's Path, the plugin with the agents in the Copilot CLI, and the team kit. A team kit is a git repo with a team's own agents, skills and settings.
- `setup` also switches off the Copilot CLI's automatic update, so the CLI stays at the version that was tested.
- `update` does the same for a newer version. It also brings the state files of open features to the new format.
- `update` refuses while Copilot, the web UI or an open run is active, because their files would change under them.
- `doctor` checks the installation and prints one line for each check. It changes nothing and calls no AI model.
- Lets a developer keep the files off a full drive. `setup --user-home <folder>` puts aisdlc's own folder there: the jars, the plugins, the knowledge sources and the cache of library sources. `setup --clone-dir <folder>` names one folder for the clones aisdlc makes of other repos.
- `doctor` shows each of those folders, Maven's local repository and the folder for temporary files, with the room left on the drive. Under 1 GB it warns and says how to move the folder.
- Clones the shared knowledge sources that the settings name, and builds one catalogue from them.
- Records what was installed in `install.json`.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-guard`, `aisdlc-lint`, `aisdlc-knowledge`, `aisdlc-copilot`
- **Used by:** `aisdlc-cli`, `aisdlc-probe`
- **Commands:** `aisdlc setup`, `aisdlc update`, `aisdlc doctor`
- **Main outside library:** picocli

## Start reading here

| Class | What it is |
|---|---|
| `SetupService` | The steps of `setup`, in order |
| `UpdateService` | The steps of `update`, in order |
| `Doctor` | All checks of `doctor`, each a small method |
| `DoctorCheck` | One line of `doctor`: ID, status, title, detail |
| `InstallEnvironment` | Everything outside this module's own folders: programs, variables, clock, output |
| `VersionSource` | Unpacks one version of aisdlc into its own folder |
| `BinFolder` | The fixed copies of the jars, and the command files |
| `FolderChecks` | The lines of `doctor` about folders and the room left on their drives |
| `KnowledgeInstall` | Clones the knowledge sources and builds the catalogue |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-install -am "-Dtest=aisdlc/install/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- `platform/compatibility.yaml` lists the versions this release was tested with. Change it when you move to another Copilot CLI, SDK or Java. `doctor` compares the machine with it, and `CompatibilityYamlTest` in `aisdlc-dist` pins its values.
- `aisdlc update --version` is not used: the owner decided that aisdlc's own files come through no Maven feed, so install and update with `--from` (decision D-093). The Maven coordinates in `MavenFeed` are a guess, and stay one unless that decision changes. See below.
- The Copilot CLI says that installing a plugin from a folder is deprecated. `doctor` shows that as a warning. Check it before each CLI upgrade; `PluginPublisher` does the install.
- `SourceUrl` decides where a knowledge source may come from: the team kit's own Azure DevOps organisation, or a local folder. It has its own copy of the address forms in `AdoLinks` of `aisdlc-vcs`.
- `RealDistTest` installs the real package. It is skipped until `aisdlc-dist/target/dist` has been built.
- Keep `-am` in every Maven command for one module. Without it, Maven takes the other modules from the local repository, which may hold an older build, and not from this tree. A new field in `aisdlc-core` is then "not found".
- The room left on a drive comes from `DiskSpace`, a part of `InstallEnvironment`. The real one asks the drive. The shorter constructor of `InstallEnvironment`, which the tests use, takes `DiskSpace.UNKNOWN`: `doctor` then shows the folders without a figure and warns about none. So no test depends on how full the machine is. `FoldersTest` passes its own figures.
- The user home is `%LOCALAPPDATA%\aisdlc` unless `AISDLC_USER_HOME` names another folder (`UserHome` in `aisdlc-core`). `setup --user-home` stores that variable. The two command files also set it to their own folder when it is not set (`CmdFiles.USER_HOME_LINE`), so a moved folder holds in a terminal that was open before.

## Extend it

### Add a check to `doctor`

1. In `Doctor`, write a method that returns a `DoctorCheck`. Copy `settingsCheck`. Give it a short ID that stays the same, a title that says what should be true, and a detail that names the fix.
2. Choose the status with care. `fail` makes `doctor` exit with code 1, and `setup` and `update` too, because both end with `doctor`. Use `warn` for what still works, and `info` for what cannot be judged here.
3. Reach the machine only through `env`: `env.runner()` for programs, `env.userEnv()` for variables. Change nothing, and make no model call.
4. Add the method to the list in `Doctor.run`. The `--json` output then has the check too.
5. In `DoctorTest`, add the ID to `aHealthyInstallPassesEveryCheck`. Extend `Sandbox.healthy` if the check needs something there. Then copy `autoUpdateMustBeOffInTheUserEnvironment` for the failing case.
6. Add a row to the table of checks in `docs/usage-guide.md`.

A line about a folder or a drive goes into `FolderChecks` instead: add it in `run`, with the sentence that says how to move the folder. Ask for the room left only through `env.space()`.

### Add a step to `setup`

1. Find its place in `SetupService.run`. A step that can refuse goes before the comment `2. the command on the PATH`. Up to there, the user's variables, commands and plugins are unchanged.
2. Put the work in its own class that takes the `InstallEnvironment`, as `KnowledgeInstall` does. Report with `env.say`, with `OK`, `WARN` or `INFO` in front.
3. Decide whether a new version needs the step again. If so, call it from `UpdateService.run` too. The two lists of steps are separate.
4. For a new option, add a field to `SetupService.Options` and an `@Option` to `SetupCommand`.
5. To remember a value, add a field to `InstallInfo` in `aisdlc-core`. `setup` and `update` each write a new `install.json`, so fill the field in both. Otherwise the next update drops it. The field `cloneDir` is the example: `setup` writes it, a later `setup` without the option keeps it, and `update` copies it.
6. Test it in `SetupServiceTest` and `UpdateServiceTest`, with `Sandbox` as the machine. A step that sets a user variable also changes `setupWritesTheCmdFilesTheStableJarAndTheVariables`, which lists every variable set.
7. Add a `doctor` check that shows the step worked, and a line to "`setup` makes these changes" in `docs/usage-guide.md`.

### Fetch new versions from your own Maven feed

Not used today: the owner decided that aisdlc's own files come through no Maven feed (decision D-093). These steps apply only if that decision changes.

1. `aisdlc update --version <v>` fetches three files with Maven. Nothing here publishes them, so somebody must put them into the feed for each release. Set their coordinates in the constants `PLATFORM`, `TOOL` and `UI` of `MavenFeed`.
2. After the fetch, the folder must hold `aisdlc-platform-<v>.zip`, `aisdlc-<v>.jar` and `aisdlc-ui-<v>.jar`. `VersionSource` looks for those names. If your feed uses others, rename the files in `MavenFeed.fetch`.
3. The sign-in comes from the developer's own Maven settings. Put no password in this module.
4. Change `aVersionComesFromTheFeedThroughMavenDependencyCopy` in `UpdateServiceTest`, which checks the fetch.

## Do not break

- `setup` changes two user variables only: `Path` and `COPILOT_AUTO_UPDATE`. It must not change how Copilot behaves in other work. A third, `AISDLC_USER_HOME`, is set only when the developer asks with `--user-home`.
- `setup --user-home` never deletes or moves the earlier folder. The guards of repos with an open feature still name the jar in it. It copies `repos.json` and `platform.local.yaml`, and takes the earlier `bin` off the user `Path`. Without `--from` it also copies the installed version (`VersionSource.copiedInto`), or `aisdlc.cmd` would point back into the earlier folder.
- The command files set `AISDLC_USER_HOME` only when it is not set. The evals and a practice workspace set their own, and must keep it.
- A drive with little room left is a warning in `doctor`, never a failure. A failure would stop `setup` and `update`.
- Checks that can stop `setup` come before the first change to the user's environment. A bad team kit then leaves it as it was.
- Every call of the Copilot CLI goes through `CopilotCli`, which adds `--no-auto-update`. Without it the CLI may start another version.
- `aisdlc.cmd` starts the jar in the version's own folder, not the fixed copy. Windows cannot replace a jar that is running, so `update` could not replace the one it runs from.
- A knowledge source never stops `setup` or `update`. It is left out with a warning.
- No test reaches the real machine. `InstallEnvironment` is a parameter everywhere for that reason.
