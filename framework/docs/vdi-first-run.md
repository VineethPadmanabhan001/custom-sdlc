# First run on the company VDI

The finished solution reaches the VDI once (D-054). This page lists what to do there, in order. Read `spike/vdi-notes.md` first: those hand-taken notes come before the build. Nothing here assumes the VDI behaves like the laptop (D-013, D-056).

## 1. Build the three artefacts

From `framework\`, with the company Maven mirror (`mirrorOf *`) in Maven's settings:

```
mvn -B install
```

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
- **The AI credits:** after the first agent run, the **Usage and cost** tab shows a figure for it. "Not reported" would mean that the company's CLI gives none.

## 6. Open points to decide

All are in `decisions.md`.
- **Q-031:** the ADO stub. PRs are recorded by hand until the PAT step is built.
- **Q-042:** local plugin installs are deprecated in a future CLI.
- **Q-043:** the parity gate's margin rule.
- **Q-044:** whether the UI may allow reads inside the repo without asking, as the CLI does.
- **Q-045:** how to grade a UI run whose grilling runs for real.
