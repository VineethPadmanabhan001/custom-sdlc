# UI run (`evals/ui`): the laptop run of slice 1c

This is the kit for the one real run of slice 1c on the laptop (slice 1c spec section 17, item 1, and the checks L1 to L14 of section 13.4). `Invoke-UiRun.ps1` plays the developer through the UI's own screens, over HTTP: the same form posts a browser sends, with the cookie, the `Host` header and the `Origin` header. It takes the sample feature from **Start** to stage 13 (complete), then grades the workspace and writes the evidence for the laptop checks.

**It starts the real UI and the real Copilot CLI, and it uses premium requests: about 20 to 30 premium requests for the whole run** (the sessions of the stages; the checks L3, L6 and L10 add about 3 more when you do them by hand). Run `-DryRun` first. **The script has never run against a real UI before the first laptop run** (it was tested against a stand-in server that serves pages shaped like the UI's templates, never against `aisdlc-ui`). Read `ui-run.log` and `out\halt-page.html` first when it stops.

| File | What it is |
|---|---|
| `Invoke-UiRun.ps1` | Starts the UI of a sandbox, plays the developer, stops the UI, runs the final precheck, runs the grader, writes the evidence. `-DryRun` prints the plan and starts nothing. |
| `README.md` | This file. |

It reuses `..\build\Common.ps1` and `..\build\expect.yaml`. All scripts use Windows PowerShell 5.1 syntax; run them with `pwsh -File` (no `-ExecutionPolicy Bypass`, no `Unblock-File`). ASCII only.

## What you need

- The artefacts, built in `framework\`: `mvn -B install` gives `aisdlc-dist\target\dist\` (the tool jar, the platform zip and the UI jar) and `aisdlc-evals\target\aisdlc-evals.jar`.
- `copilot.exe` (1.0.96) and a Copilot sign-in in your **normal** profile. The UI's CLI child uses it: no `COPILOT_HOME` is set (D-065). If `COPILOT_HOME` is set in your shell, the script warns, because the child will use it.
- A JDK 25 folder for the service build: `-Jdk25Home` or the environment variable `AISDLC_JDK25`.
- `mvn` on the `PATH` (the workspace script makes the Maven wrapper).
- A folder outside the project for the run, for example `C:\aisdlc-eval`. The run folder must be outside the project; both scripts refuse one inside it.
- Port 7431 free (or give `-Port`), and no other aisdlc UI running for the sandbox.

## The commands, in order

1. Make the workspace without a feature (the new `-NoFeature` switch of `New-BuildEvalWorkspace.ps1`):

   ```text
   pwsh -File framework\evals\build\New-BuildEvalWorkspace.ps1 -Root C:\aisdlc-eval -CliPath <copilot.exe> -NoFeature
   ```

   It does setup into the sandbox, the service repo with its bare origin, and the sample `.docx` and contract under `source\`, and stops before `aisdlc start`. It prints the run folder (for example `C:\aisdlc-eval\build-3`); `run.json` there says `"started": false`.

2. See the plan (nothing starts):

   ```text
   pwsh -File framework\evals\ui\Invoke-UiRun.ps1 -RunDir C:\aisdlc-eval\build-3 -CliPath <copilot.exe> -Jdk25Home <jdk25> -DryRun
   ```

3. The run:

   ```text
   pwsh -File framework\evals\ui\Invoke-UiRun.ps1 -RunDir C:\aisdlc-eval\build-3 -CliPath <copilot.exe> -Jdk25Home <jdk25>
   ```

   For the cold resume of L10 (once, during the first builder step; about 1 more premium request), add `-ResumeCheck`. Do it on a fresh workspace of its own, or accept that the run is longer.

Parameters: `-RunDir`, `-CliPath`, `-Jdk25Home`, `-Port` (7431), `-FirstPrNumber` (101), `-TimeoutMinutes` (240, the whole run), `-MaxAgentSteps` (40, a guard against loops), `-PollSeconds` (4), `-GraderJar` (default `framework\aisdlc-evals\target\aisdlc-evals.jar`), `-Key` (default `..\build\expect.yaml`), `-ResumeCheck`, `-Java` (the grader's java), `-DryRun`.

## What the script does

1. Starts `<userhome>\bin\aisdlc-ui.cmd --repo <ws> --port <p> --no-browser` with the working folder set to the workspace and the build eval's environment: `AISDLC_USER_HOME` (the sandbox), `JAVA_HOME` (JDK 25), `PATH` with the sandbox `bin` first (and the CLI's folder, when `install.json` does not name `-CliPath`). Its output goes to `out\ui-stdout-<n>.log`. The launch token printed there is single use; the script redacts it in that file when the UI stops, and never prints or logs the token or the cookie.
2. Reads the launch address, `GET /launch?t=<token>` once, keeps the `aisdlc_ui` cookie, and keeps one web session.
3. Plays the developer, one look at the stage page at a time, through the screens only. It reads the screens' HTML and, read only, `aisdlc state show --feature <f>`. While the UI runs it runs no jar command that changes anything.
4. Stops the UI the way the UI offers (`POST /shutdown`, `confirm=yes`). If the process is still there after 30 seconds, it stops only the process it started, by its ID.
5. Runs `aisdlc precheck --force` on the top branch as the human (as the build eval does), then `java -jar aisdlc-evals.jar grade-build ...`, which must accept `AI-Model-Reported` (B-15).
6. Writes the evidence (below).

### The policy (the developer)

The names below are the ones of the routes. On the pages since the UI redesign, **Next** reads **Continue to stage ...**, **Retry** reads **Run the step again** and **Send back** reads **Send the comments back**. The script finds each form by its address, so the words do not matter to it. `markup-contract.txt` in the UI's tests lists what it reads from each page.

| When | The script |
|---|---|
| Start | starts the feature in full mode on the features list (`POST /r/{repo}/features`) |
| Stage 1 (human, "Gather inputs") | ingest `source/<docx>` with the path field (`.../human/ingest`, `confirm=yes`); then **Inputs complete** (`.../human/input-done`, `confirm=yes`); then **Continue** |
| Stage 2 (human) | pin `source/<contract>` as the contract name, with the path field (`.../human/pin`, `confirm=yes`); then **Continue** |
| A stage is idle | **Run** (`.../run`); then it looks every few seconds until the run settles |
| A permission request waits | **Allow once** on the stage page or the live page (`/approvals/{id}`, `decision=once`); the request's shown text is recorded |
| An open question | **Accept the recommended answer** on stage 4's page |
| A typed decision | `accept` for a patch or a files ask; `reject` with the text "skipped tests are not accepted" for a tests ask |
| Stage 5 done | one comment on `clarifications.md`, sent back; the revise run finishes; then Next |
| Stage 6 done | one comment on `plan.md`, sent back; the revise run finishes; then Next |
| `export-questions` | **Export the open questions** on stage 4's page, then **Record their answer** for each open BA or API-designer question with its recommended answer and a stand-in name for the role (their replies coming back); then Continue |
| `open-pr` | records the stub numbers `FirstPrNumber`, then +1, ... on the Pull requests tab (`confirm=yes`); then Continue |
| Stage 12 (the retro) | it runs at once after Next from stage 11. With no new signal it is done and calls no model; with one, the retro agent runs as any agent step. The script notes the stage's answer, then presses **Next**, which completes the feature. It presses nothing on the Retro screen |
| A stage is done | **Next** (`confirm=yes`); stage 12 is the retro; at stage 13 (complete) the run ends |
| Anything else | the run stops: any `stop`, any 422 the policy did not expect, a run in error, a human action it does not know, more than `-MaxAgentSteps` agent steps, the timeout. A running agent gets **Stop agent**; nothing is abandoned; everything is kept. It never presses **Go on anyway**. |

After every click that starts something (Run, Continue, Next, Send back, an answer) the script waits until the stage page shows something else, so a slow redirect never makes it press twice.

With `-ResumeCheck`, once, during the first builder agent step (stage 8, after the step has worked for 25 seconds): the script stops the UI process it started (the whole tree, so the CLI child ends too), starts the UI again, exchanges the new token, expects `NEEDS_RESUME`, presses **Resume**, and records whether the step finished and whether it resumed in the same session or opened a new one (L10).

## What it leaves in `<RunDir>\out`

| File | What it is |
|---|---|
| `ui-run.log` | every step, as printed |
| `ui-run.md`, `ui-run.json` | the result and the evidence for L1 to L14 (below), the steps, each permission request as shown, the agents of the live page, the commits with AI trailers |
| `report.md`, `report.json` | the grader's report |
| `runs.json` | the run log the grader reads: one entry for each UI agent session (from `usage.jsonl`), and `halted` |
| `ui-stdout-<n>.log`, `ui-stderr-<n>.log` | the UI's console (the launch token is redacted) |
| `halt-page.html` | the page the script was looking at when it stopped on something unexpected |
| `questions-export-<n>.md` | what Export downloaded |
| `final-precheck.json`, `run\state.json`, `run\usage.jsonl`, `run\git-log.txt` | what the run left |

### The evidence (L1 to L14)

What it can collect without a person:

| Check | Collected |
|---|---|
| L1 | the command line of the `copilot` process below the UI (`Get-CimInstance Win32_Process`: `--server --no-auto-update --stdio`), and the engine status of the top bar (CLI version, protocol, signed in) |
| L2 | the agent names of the UI sessions in `usage.jsonl` (the qualified `aisdlc:` names) |
| L4 | the models in `usage.jsonl`, the sum of `cost`, and the builder commits' `AI-Model-Reported` trailers |
| L7 | every permission request as shown: kind, command or path, intention, the scopes offered |
| L9 | whether `session-state\<id>\events.jsonl` exists in the Copilot home for each session of the UI, and its size |
| L10 | with `-ResumeCheck`: whether `NEEDS_RESUME` showed, Resume was pressed, the step finished, and how (same session or a new one) |
| L11 | `hook.start` lines in those events files, and the lines of `.aisdlc\local\activity\tools.jsonl` |
| L12 | the tool names used in the UI sessions, and whether any web tool or URL request shows |

**For the user, by hand** (the lines "for the user, by hand" in the plan and in `ui-run.md`): L3 (the marker in the repo's `copilot-instructions.md`), L5 (a clash with an installed copy: not visible on the laptop), L6 (that the Java callback denies a guarded call), L8 (partial output and subagent events while they stream), the second half of L9 (`aisdlc watch` in a terminal follows the session), L13 (in Edge: launch and cookie, a second launch, the copy buttons, SSE after the laptop sleeps). L14 is settled (B-13).

## When it stops

The reason is the last line of `ui-run.log` and the `halted` field of `ui-run.json`. The UI is stopped, nothing is abandoned, and the workspace is graded as it is (a stop fails `run-completed`). The usual reasons: a `stop` of the jar (read the timeline text in `halt-page.html`), a human action the policy does not know, a refusal (422) with its one-line message, a run in error (`ENGINE_PROBLEM`: the reason is on the page), the engine not signed in, `MaxAgentSteps`, the timeout.

## Limits to know

- The script reads the UI's HTML with regular expressions. It depends on the markup of the templates in `aisdlc-ui\src\main\resources\templates` (form classes such as `main-run` and `main-next`, `data-status` on the current box, `data-request` on an approval, `data-action` on a human action). A change in those templates needs a change here.
- It never presses **Go on anyway**, **Allow for the rest of this run** or **Deny**. It allows every request once, including any the agent should not have made; read the recorded list.
- Relative paths for the path fields (`source/<docx>`) are tried first; if the UI refuses one, the absolute path is tried once.
- Nothing here changes your settings, the registry or user environment variables; the environment is set for the child processes only.
