# Parity eval

Slice 1c, spec section 12.3 (D-053, O-83). It answers one question: **does the UI's route do the same work as the CLI's?** The same sample, the same rendered plugin, the same key and the same grader run twice, once through `copilot -p` (the CLI route) and once through the stage runner on the Copilot SDK (the SDK route, which is the UI's route in every part but the screens).

| File | What it is |
|---|---|
| `Invoke-ParityEval.ps1` | Runs both routes, alternating, then compares. `-DryRun` prints every command and starts nothing. |
| `framework/evals/grill/Invoke-GrillEval.ps1` | One run of one route (`-Route cli` or `-Route sdk`). The parity script calls it. |
| `framework/evals/grill/New-EvalWorkspace.ps1` | A fresh workspace for each run. |
| `framework/aisdlc-evals/` | `sdk-run` (the SDK route), `snapshot`, `grade` (the grader) and `parity` (the comparison), in `aisdlc-evals.jar`. |

**This starts model runs and uses premium requests: one for each run.** A batch grilling run is one session or one `-p` run. Run `-DryRun` first.

## Run it

Build the jars in `framework/` (`mvn -B -q install -DskipTests` gives `aisdlc-cli/target/aisdlc.jar` and `aisdlc-evals/target/aisdlc-evals.jar`). The scripts use Windows PowerShell 5.1 syntax; run them with `pwsh -File` (never `-ExecutionPolicy Bypass`). `-Root` must be outside the project folder: Copilot never runs with its working folder inside the project, and the scripts refuse a folder inside it.

```text
pwsh -File framework\evals\parity\Invoke-ParityEval.ps1 -Sample 1 -Runs 3 -Root D:\evals -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe -DryRun
pwsh -File framework\evals\parity\Invoke-ParityEval.ps1 -Sample 1 -Runs 3 -Root D:\evals -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe [-MaxCredits <x>]
pwsh -File framework\evals\parity\Invoke-ParityEval.ps1 -Sample 2 -Runs 1 -Root D:\evals -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe [-MaxCredits <x>]
```

The release gate (spec 17 item 2) is sample 1 with 3 runs per route and sample 2 with 1 run per route: **8 premium requests**. A smoke run after a change to platform content is `-Sample 1 -Runs 1`: 2 premium requests. `-Runs` defaults to 3 for sample 1 and 1 for sample 2. `-MaxCredits` caps each run (`--max-ai-credits` for the CLI route, `--max-cost` for the SDK route). No run is repeated after a failure: it is graded as failed.

The script makes `<Root>\parity-<timestamp>`:

```text
plugin\                  the plugin, rendered once, copied into each run
workspaces\<route>-<n>\  the fresh workspaces
cli\run-<n>\             a CLI run: report.md/json, copilot-output.jsonl, copilot-usage.json, run\ (the snapshot)
sdk\run-<n>\             an SDK run: report.md/json, usage.json, answers.jsonl, permissions.jsonl, run.json, run\ (the snapshot)
parity.md, parity.json   the comparison
```

The exit code is 0 for a pass and 1 for a fail.

## The comparison

`aisdlc-evals parity --cli <dir> --sdk <dir> [--out <dir>]` reads each folder as a set of runs (or one run) and writes `parity.md` and `parity.json`.

**Parity passes when** (O-83):

- **Quality**, each route on its own, D-063's pass mark: mean recall at least 80% over its runs, and in each run at most 1 question matching neither an issue nor a deviation. (`--min-recall`, `--max-neither`)
- **Margin**: the routes' mean recall differs by at most 10 points. (`--margin`)
- **Shape**, for every run:

| Check | What it needs |
|---|---|
| `questions-valid` | `run/questions.json` reads and passes the jar's own validation |
| `one-round` | one round in `questions.json`, a batch round; every question in it; the state records one completed round |
| `same-agent` | the state issued one agent step, for `aisdlc:griller`; on the SDK route the one session ran that agent too |
| `tier-model` | the model reported is the tier model (`--model`, default `claude-sonnet-5.5`). SDK route: the `reportedModel` of the state and the usage of the session. CLI route: the CLI's usage names it (it counts every agent's model, so extra models are noted, not failed) |
| `same-brief` | `run/brief.md` equals the first CLI run's, after the workspace path is replaced |
| `no-guard-refusal` | no call the allow list allows was refused by the guard (SDK: `permissions.jsonl`, `by: guard`; CLI: `run/tools.jsonl`, decision `deny` or `ask`) |
| `no-permission-outside-list` | no permission request the allow list refused (SDK route only; the CLI route cannot show its requests: `n/a`) |

A missing file fails the run's `files` check and the checks that need it; the other runs are still compared.

## What each route does, and what they share

| | CLI route | SDK route |
|---|---|---|
| Starts | `copilot --no-auto-update -p "Run the grill skill ... --batch"` | `aisdlc-evals sdk-run`: the 1.0.34 SDK starts the installed CLI (`--server --no-auto-update --stdio`) |
| Plugin | `--plugin-dir <Out>\plugin` | the same folder, as the session's plugin folder |
| Agent | the model runs the skill, the skill hands the brief to `aisdlc:griller` | the stage runner opens a session with `aisdlc:griller` selected and the hand-off sentence |
| Permissions | `--allow-tool=shell(aisdlc:*) --allow-tool=write` | the same patterns, read by `EvalPermissionBroker` (exactly these, plus reads inside the workspace); every decision is a line of `permissions.jsonl` |
| Guards | the repo's installed hooks | the repo's installed hooks and the Java callback (same rules) |
| Grader | `aisdlc-evals grade` on `questions.json` and `findings.json` | the same, run by `sdk-run` |
| Cost | the CLI's usage file | `usage.json` (the sum of the sessions' `assistant.usage` cost; laptop check L4 confirms that it counts premium requests) |

## Tests

`mvn -B -o -q -pl aisdlc-evals verify` in `framework/` runs the comparator on fixture reports (a pass, a fail on the margin, on the pass mark and on shape), `sdk-run` on a fixture workspace with the fake engine, and each script's `-DryRun`. No model is called.
