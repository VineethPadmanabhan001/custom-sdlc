# First run on the company VDI

The finished solution reaches the VDI once (D-054). This page lists what to do once it is there, in order. Read `spike/vdi-notes.md` first: those hand-taken notes come before the build. Nothing here assumes the VDI behaves like the laptop (D-013, D-056).

## Before step 1

These notes start when the source of aisdlc is in a folder on the VDI. The examples use `C:\aisdlc\source`; use your own.

- No built file comes with the source. The tool is built here, in step 1.
- The first time, build with the tests: `mvn -B install` in step 1, without `-DskipTests`. It takes about an hour and must end without a failure.

## 1. Build the three artefacts

From `framework\`, with the company Maven mirror (`mirrorOf *`) in Maven's settings:

```
mvn -B install
```

- The tool's own files never come through Maven. Maven fetches only the libraries the build needs, such as Spring Boot and the Copilot SDK, from the mirror. The three artefacts go from this folder to each machine with `--from`: `setup` in step 2, and `aisdlc update --from <folder>` for a newer version. `aisdlc update --version`, which would fetch them from an internal Maven feed, is not used.
- The jar runs on Java 17 or later; the services need JDK 25 for their Maven wrapper.
- The full build runs about 4,100 tests and takes about 45 to 60 minutes. `-DskipTests` makes the artefacts in a few minutes.
- The tests write several hundred MB to the temp folder, which is on drive C: by default. If C: is nearly full, the build stops with "There is not enough space on the disk". Then set `TEMP` and `TMP` to a folder on another drive first: `$env:TEMP = 'D:\tmp'; $env:TMP = 'D:\tmp'`.
- The artefacts are in `aisdlc-dist\target\dist\`, all with one version (DD-16):
  - `aisdlc-<v>.jar` (the tool);
  - `aisdlc-ui-<v>.jar` (the UI; no Copilot engine inside);
  - `aisdlc-platform-<v>.zip` (the plugin, agents, skills, guards, templates).

## 2. Set up, once per developer

```
java -jar aisdlc-dist\target\dist\aisdlc-<v>.jar setup --team <team> --kit-url <the team kit's ADO repo URL> --from aisdlc-dist\target\dist
```

What it changes (design section 6, DD-23):
- `aisdlc.cmd` and `aisdlc-ui.cmd` go in `%LOCALAPPDATA%\aisdlc\bin`, which is added to the user Path.
- The platform plugin and the team kit are registered with `copilot plugin install <folder>`. The kit is taken at its latest release tag, and only after it passes `lint-kit`.
- `COPILOT_AUTO_UPDATE=false` is set for the user.
- `doctor` runs at the end.

Expect one warning on CLI 1.0.96: "Direct plugin installs ... are deprecated" (Q-042).

**If drive C: is small** (D-090), add two options to the same command, each with a full path on the drive that has room:

```
java -jar aisdlc-dist\target\dist\aisdlc-<v>.jar setup --team <team> --kit-url <the team kit's ADO repo URL> --from aisdlc-dist\target\dist --user-home D:\aisdlc --clone-dir D:\aisdlc-clones
```

- `--user-home <folder>` puts the tool's own folder there instead of `%LOCALAPPDATA%\aisdlc`: the commands, the unpacked platform, the plugins, the knowledge sources and the cache of library sources. Setup then stores `AISDLC_USER_HOME` for the user, a third user setting, written the same way as the other two. Everywhere below, read `%LOCALAPPDATA%\aisdlc` as that folder.
- `--clone-dir <folder>` puts the clones the tool makes of other repos in `<folder>\<repo>` instead of beside each service repo. It is kept in `install.json`; `aisdlc update` keeps it, and `--clone-dir beside` goes back.
- Open a new terminal afterwards, and start VS Code again.

`doctor` shows four lines that start with `folder-`: the tool's folder, the clones, Maven's local repository and the temporary files of a build, each with the room left on its drive. Less than 1 GB is a warning that says how to move the folder; it never fails doctor. Maven's local repository moves with `<localRepository>` in `%USERPROFILE%\.m2\settings.xml`, and a build's temporary files with `TEMP` and `TMP`. The team kit stays in `%USERPROFILE%\.aisdlc\teams`.

## 3. Run the self-test before any real work

```
aisdlc doctor --probe
```

It repeats the checks only the VDI can settle and writes the paths it picks to `%LOCALAPPDATA%\aisdlc\platform.local.yaml`, the user home (DD-25, O-10): the SDK adapter (`ui.sdk`), the guards' route, the network route, the activity feed. It sends no prompt.

Then, once, with model calls. The command prints their number before it starts: about 10 short runs, roughly 50 to 100 AI credits. It takes up to ten minutes, because **check 13** waits four minutes on purpose. Look at that check: only when it says `precheck.inStep: false` does a developer have to run the full check by hand after each task. "Not settled" changes nothing.

```
aisdlc doctor --probe --allow-model-calls
```

**Check 9** starts the UI jar as `java -Dloader.path=%LOCALAPPDATA%\aisdlc\runtime -jar aisdlc-ui-<v>.jar --probe --allow-model-calls`. It shows on the VDI what the laptop showed (laptop checks L1, L2, L4):
- the CLI child's version, protocol and sign-in;
- that a session with `aisdlc:griller` opens from the plugin folders. CLI 1.0.96 needed the agent selected after the session opens (B-18); the adapter does that now;
- that the reported model is the tier model.

Check 9 fails with "clash" if the aisdlc plugin is also installed in a way that loads `aisdlc:griller` twice (L5).

## 4. Start work

- **From the CLI:** in a service repo, start `copilot`, type `/aisdlc:start <feature>`, then `/aisdlc:next` between stages.
- **From the UI:** `aisdlc-ui` in a terminal opens the browser on `http://127.0.0.1:<port>/`. Close the terminal to stop it.

**Try it without AI first.** Stages 1 to 3 use no model, so they show that the install works at no cost. In a throwaway clone of a service repo:

```
aisdlc start practice-run
aisdlc step
aisdlc state advance
aisdlc ingest <path of a design .docx>
aisdlc input done
aisdlc step
aisdlc state advance
aisdlc contract pin <path of an OpenAPI .yaml>
aisdlc step
aisdlc state advance
aisdlc step
aisdlc status
```

Then run `aisdlc-ui` in the same folder: **Features** lists `practice-run`, and stage 3 shows the differences between the design and the contract. End it with `aisdlc close practice-run`.

## 5. Checks left for a person

The laptop could not settle these; do them once on the VDI, by hand:
- **L3:** a selected agent sees the repo's `copilot-instructions.md`.
- **L6:** the guard callback denies a guarded call in a UI session.
- **L8:** a long `aisdlc test` shows its output as it runs. On the stage page press **See every step and its output**.
- **L9:** `aisdlc watch` in a terminal follows a UI session, and in the UI the link **Step by step** in a stage's record opens a finished run from Copilot's own log.
- **L10:** stop the UI during an agent step, start it again, press **Resume**.
- **L13:** in Edge, check five things:
  - launch and the cookie;
  - a second launch;
  - the copy buttons;
  - the stage page updating by itself while an agent works, and reconnecting after the machine sleeps;
  - **Export the trail** on the Audit trail tab, which downloads a file.
- **A clone with your sign-in** (design section 16.4): in a service repo, `aisdlc clone <another repo of the same Azure DevOps project>` must print `Cloned <repo> into <folder>`. The tool needs it when an application drives its API library (DD-34). If it fails, developers clone such a repo by hand into the folder the tool names, and the tool uses that clone. Delete the test clone afterwards.
- **The AI credits:** after the first agent run, the **Usage and cost** tab shows a figure for it. "Not reported" would mean that the company's CLI gives none.

## After step 5: put the files into the organisation's repo

From then on aisdlc is changed in a repo of the organisation's Azure DevOps, created by hand (D-092). Copy the source into a clone of that empty repo, without the build output and without any earlier git history, and commit there:

```
cd C:\aisdlc
git clone <address of the organisation's repo> org
robocopy source org /E /XD .git target
cd org
git add .
git commit -m "aisdlc, as delivered"
git push -u origin HEAD
```

`robocopy` ends with a table of what it copied; its column `Failed` must show 0. From then on the organisation's repo is where aisdlc is changed.

## 6. What is new since this page was written

Built from 24 to 26 December 2026, and tested with real git and with stand-ins for the agents, not yet with real agents (D-085 to D-090):
- **Help with merges** (DD-33). `aisdlc sync` brings the latest base branch into a feature, and `aisdlc restack` moves the phases after a merge or a fix. At a conflict the tool pauses, and the agent `aisdlc:resolver` settles the files or asks the developer. The developer goes on with `/aisdlc:merge` in Copilot CLI or **Run** in the UI, sees the pause with `aisdlc conflict status`, and gives up with `aisdlc conflict undo`. `conflicts.help: "off"` in `team.yaml` or `.aisdlc\config.yaml` switches the help off.
- **An application drives its API library** (DD-34). The first question of the grilling asks one tier or two tier, and which library. It is asked in every application. `project.libraries` in the application's `.aisdlc\config.yaml` settles it without the question (`none` for one tier), and a new, empty library repo sets `project.layout: library`.
- **The cleanup** (D-089). `aisdlc cleanup --dry-run` lists the scratch files, `aisdlc cleanup` removes them, and **Clean up** on the UI's features list does the same. The record, the branches, the stashes and the clones stay.
- **No knowledge graph** (D-091). Internal libraries are read through the dependency map (`deps.internalGroups`), at the version the service uses, from the Maven mirror, into the cache in the tool's folder. The written knowledge stays the microskills of the team kit.

## 7. Open points to decide

All are in `decisions.md`.
- **Q-031:** the ADO stub. PRs are recorded by hand until the PAT step is built.
- **Q-042:** local plugin installs are deprecated in a future CLI.
- **Q-043:** the parity gate's margin rule.
- **Q-044:** whether the UI may allow reads inside the repo without asking, as the CLI does.
- **Q-045:** how to grade a UI run whose grilling runs for real.
