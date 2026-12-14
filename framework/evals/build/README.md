# Build eval (`build-e2e`)

This harness runs slice 1b end to end: the Order Status API is built from the sample design through stacked phase PRs (stubbed), with green contract tests validated against the effective contract, after installing through `setup` into a clean sandbox. It is the done-when run of slice 1b (spec section 19, WP26).

**Nothing here runs a model unless you run `Invoke-BuildEval.ps1` without `-DryRun`.** That run uses premium requests.

| File | What it is |
|---|---|
| `New-BuildEvalWorkspace.ps1` | Makes the sandbox install, the service repo with a bare origin, and the feature at stage 6 (stages 0 to 5 seeded from fixtures). No model. |
| `Invoke-BuildEval.ps1` | Runs the planner, then the builder and the reviewer for each phase, with the jar-only stages in between; runs the final precheck; grades. |
| `Common.ps1` | Helpers shared by the two scripts (dot-sourced). |
| `expect.yaml` | The grader's key. It lives outside the workspace and the scripts refuse to put it in. |
| `service-skeleton/` | A Spring Boot 4.0.7, Java 25 service: `pom.xml`, one main class, no API code. |
| `fixtures/` | The stage 4 and 5 outputs: `questions.json`, `clarifications.md`, `deviation-patches.yaml`, with `{{...}}` placeholders the script fills. |
| `team-kit/` | The sample team kit (`team.yaml`, a plugin with one skill). The script makes a bare repo from it with the release tag `v1.0.0`. With `-WithKnowledge`, the platform's sample microskills go into its `knowledge\` folder first. |
| `framework/aisdlc-evals/` | The grader, `aisdlc-evals grade-build`, in `aisdlc-evals.jar`. |

All scripts use Windows PowerShell 5.1 syntax. The laptop's 5.1 blocks script files under its default policy, so run them with `pwsh -File`. Do not use `-ExecutionPolicy Bypass`.

## What you need

- The jars, built in `framework/`: `mvn -B install` (gives `aisdlc-dist/target/dist/` with the three artefacts, and `aisdlc-evals/target/aisdlc-evals.jar`).
- `copilot.exe` (1.0.96) and a Copilot sign-in in your normal profile. The sign-in is used only by the model runs.
- A JDK 25 folder, for the service build: `-Jdk25Home` or the environment variable `AISDLC_JDK25`.
- `mvn` on the `PATH`, for `mvn -N -q wrapper:wrapper`. The wrapper downloads its Maven on its first build. If that is not possible here, give `New-BuildEvalWorkspace.ps1` `-WrapperArgs '-DdistributionUrl=<url of a Maven zip>'`, or `-MavenOffline`.
- A folder outside the project for the run, for example `C:\aisdlc-eval`.

## The smoke run (3 premium requests)

```text
pwsh -File New-BuildEvalWorkspace.ps1 -Root C:\aisdlc-eval -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe
```

It prints the run folder as its last line (for example `C:\aisdlc-eval\build-1`). Then:

```text
pwsh -File Invoke-BuildEval.ps1 -RunDir C:\aisdlc-eval\build-1 -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe -Jdk25Home D:\Install\Java\25 -MaxPhases 1 -MaxCredits 100
```

It runs the planner, then the builder and the reviewer for phase 1 only, records the stub PRs 101 and 102, runs `aisdlc precheck --force` on `p1`, and grades only the plan branch and `p1`. Add `-DryRun` first to see the exact command lines without starting anything.

## The full run (the done-when test)

The same two commands without `-MaxPhases`. The grader then grades every phase of the plan, and also that the feature is complete (stage 13; stage 12 on a state written before slice 2).

## What a run costs

Premium requests, on the laptop (a `-p` run with subagents cost 1 request, laptop results):

| Run | Model runs | Premium requests |
|---|---|---|
| Smoke, `-MaxPhases 1` | plan, build-p1, review-p1 | 3 |
| Full, P phases | plan, then build-pN and review-pN for each phase | 1 + 2 x P (for 3 phases: 7) |

Stages 0 to 5 are seeded, and stages 7, 10 and 11 run in the jar with no model, so they cost nothing. The agents run on the tier models the plugin carries (Sonnet 5.5 on the laptop, D-058); the script passes no `--model`. `-MaxCredits` passes `--max-ai-credits` to each run, so it caps one run, not the eval. There is no rerun: a stop ends the eval and is graded. The grader sums the premium requests of all runs from the CLI's usage files (`totalPremiumRequestCost` on 1.0.96) and shows them in the report.

**AI credits.** Measured on the laptop (2026-12-13), each run cost 1 premium request but 16 to 35 AI credits: about 25 for the planner, 29 to 35 for a phase's build, about 16 for a review. A build with retries and escalation costs more. Use `-MaxCredits 100` (the user's choice). With 30, the full run stopped in phase 1: after the cap, every new builder subagent ended at once and the jar counted those as failed attempts. A full run of 3 phases is about 150 to 250 AI credits.

## What `New-BuildEvalWorkspace.ps1` does

1. Makes `<Root>\build-<n>\` and, inside it, a sandbox: `userhome\` (`AISDLC_USER_HOME`), `profile\` (`USERPROFILE`) and `copilot-home\` (`COPILOT_HOME`).
2. Makes the sample team kit as a bare repo (`kit.git`) with one release tag.
3. Runs `aisdlc setup --team sample --kit-url <kit.git> --from <dist folder> --sandbox --copilot <copilot.exe>` with those three variables set and `AISDLC_HOME` and `AISDLC_TEAM_DIR` cleared. The user variables go to `userhome\user-env.json`, so the registry is untouched. Setup renders the plugin into `userhome\plugins\aisdlc`, runs `copilot plugin install` against the sandbox `COPILOT_HOME` (no sign-in is needed for that), and clones the kit. The script then runs `copilot plugin list` with the sandbox `COPILOT_HOME` and requires `aisdlc` in it. **Nothing is installed into your real Copilot profile.** This is the only place the scripts start the CLI before the model runs, and it makes no model call.
4. Makes the workspace `ws\`: the skeleton, the Maven wrapper, `git init`, a bare `origin.git`, `main` pushed.
5. Runs `aisdlc start order-status`, `ingest` (the sample `.docx`), `contract pin` (the sample contract), `step` for stage 3 and `state advance` to stage 4.
6. Seeds the fixtures. The script fills the finding IDs of the contract check into them, by what each finding says (so a change of IDs does not matter). The deviations are decided as the spec says:

   | Deviation | What | Side | Patch |
   |---|---|---|---|
   | D-001 (C1) | `orderId` for `orderNumber` | design | yes |
   | D-002 (C2) | status `NEW`, not `RECEIVED` | contract | no |
   | D-003 (C3) | `shipment.carrierCode`, not the name | contract | no |
   | D-004 (C4) | `payment.amount` as a number | assumption (contract side) | no |
   | D-005 (C5) | `customerReference` required | design | yes |

   Then `state advance` to stage 5 and the stage 5 loop: the script is the front end, holds the tokens, and accepts the two patch asks itself (`step --after <id> --token <t> --choice accept`). It stops if stage 5 asks anything else or wants an agent. Then `state advance` to stage 6.
7. Commits everything, so the tree is clean when the planner starts, and checks that no key file is in the workspace.

**`-WithKnowledge`** (slice 2, WP59): the sample team kit also holds the platform's five sample microskills. The script copies `framework\platform\samples\team-kit\knowledge\` (or `-KnowledgeDir`) into the kit's `knowledge\` folder before the kit's commit and its tag `v1.0.0`, so `setup` finds them in the team kit and puts them in the catalogue. `run.json` then says `"knowledge": true`. When the samples are missing (they come with WP57), the script stops before it makes anything, and says where it looked. Without the switch nothing changes: the kit has no `knowledge\` folder, as before.

**`-NoFeature`** (slice 1c, for `..\ui\Invoke-UiRun.ps1`, the laptop run in the UI): with this switch the script does steps 1 to 4 (the sandbox install, the kit, the setup, and the workspace with its bare origin and the sample `.docx` and contract committed under `source\`) and stops before `aisdlc start`: no feature is started and nothing is seeded. It still commits (when something is left), checks that the tree is clean, writes `run.json` with `"feature"` set and `"started": false`, and prints the run folder. Without the switch nothing changes.

## What `Invoke-BuildEval.ps1` does

For each stage that needs an agent it makes one CLI call. The calls, exactly:

```text
copilot --no-auto-update -p "Run the <skill> skill (from the aisdlc plugin). You are also the developer: accept recommended answers, accept patches and file lists, and reject skipped tests. Carry on until the jar answers done, human or stop."
        --output-format json
        --plugin-dir=<Out>\plugins\<run> --add-dir=<Out>\plugins\<run>
        --no-ask-user --disable-builtin-mcps
        --log-dir=<Out>\logs\<run> --usage-output-file=<Out>\usage-<run>.json
        --allow-tool=shell(aisdlc:*) --allow-tool=shell(git status) --allow-tool=shell(git diff:*)
        --allow-tool=shell(git show:*) --allow-tool=shell(git log:*) --allow-tool=write
        [--max-ai-credits=<n>]
```

`<skill>` is `plan`, `build` or `review`; `<run>` is `plan`, `build-p1`, `review-p1`, and so on. The working folder is the workspace. The environment for the run: `AISDLC_USER_HOME` is the sandbox user home, `JAVA_HOME` is JDK 25, `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true` (the value `1` does not load repo hooks in `-p` mode on 1.0.96), and the sandbox's `bin` folder is first on `PATH`, so `aisdlc` is the `aisdlc.cmd` that setup wrote. `COPILOT_HOME` and `USERPROFILE` are left alone: the run uses your normal Copilot home, with the plugin loaded from `--plugin-dir`, and installs nothing into it.

**The plugin copy.** `-p` does not expand a typed `/aisdlc:<skill>`, so the prompt asks the model to run the skill by name (with `--plugin-dir` the skill is called `plan`, not `aisdlc:plan`). The stage skills have `disable-model-invocation: true`. For each run the script copies the plugin that setup rendered (`userhome\plugins\aisdlc`) to `<Out>\plugins\<run>` and sets that one flag to `false` in that run's stage skill only. The sandbox plugin, the skill bodies, `drive.md`, the agents, the jar and the guards are the ones a developer uses.

The order of the run:

1. `plan` run, `state advance`.
2. Stage 7 in the jar: `aisdlc step`, then `aisdlc pr record 101` as the human, `step` again, `state advance`.
3. For each phase N: `build-pN` run, `state advance`; `review-pN` run, `state advance`; stage 10 in the jar with `pr record 101+N`; `state advance`.
4. After the last phase: stage 11 in the jar (`step`), `state advance` to stage 12, the retro. With no new signal (`aisdlc retro --evidence`), the jar alone (`step`); with one, a model run of the retro skill. Then `state advance` to complete.
5. `aisdlc precheck --force` on the top branch, as the human; the newest precheck result is saved as `final-precheck.json`.
6. The grader.

**`-WithKnowledge`** says that the workspace was made with `New-BuildEvalWorkspace.ps1 -WithKnowledge`. The run itself does not change: the microskills are already in the sandbox's team kit and catalogue, and the jar puts them into the briefs. The switch must agree with `run.json`: the script stops when one says knowledge and the other does not, so a run with the knowledge is never taken for one without it. The dry run prints a `knowledge:` line. The full build eval with `-WithKnowledge` is one of slice 2's deferred model checks (spec section 13.3, item 7).

`state advance` is never run with `--override`. If a stage's exit check refuses, a model run fails or times out, or the jar stops, the script writes what happened to `runs.json` and `halted`, skips the rest, and grades what exists. It exits with 1 then.

### The permissions, and why

| `--allow-tool` | Why |
|---|---|
| `shell(aisdlc:*)` | The driver loop (`aisdlc step`, `state`, `questions`, `check`), and the agents' own commands: the builder's `aisdlc test`, the reviewer's `aisdlc review record`, `aisdlc docs`. Every other aisdlc command is refused by the guards or needs a human. |
| `shell(git status)` | Read-only git for every role (spec A-6). |
| `shell(git diff:*)` | Read-only git: the builder and the reviewer read their diffs. |
| `shell(git show:*)`, `shell(git log:*)` | Read-only git (spec A-6 lists `status`, `diff`, `show` and `log`). The reviewer reads history. |
| `write` | The agents write files with the file tools: the planner writes `plan.md`, the builder writes code and tests, the driver writes answer and choice text files. The CLI has no way to scope `write` to a folder. The guard hook limits each role to its own paths. |

**There is no `mvnw` permission, on purpose.** The builder does not run Maven. It builds and tests only through `aisdlc test`, and the jar starts Maven itself (spec section 19). The same goes for `precheck`, which the step loop and the script run. A builder that reaches for `./mvnw` is refused, and that is the intended behaviour: if it happens, it is a finding about the builder brief, not a reason to widen the list. The git list is wider than the spec's command line by `git show` and `git log`, which spec agreement A-6 grants every role. If a run is refused for permissions anyway, add patterns with `-AllowTool`; check `<Out>\stderr-<run>.txt` and the JSONL first. This list was not exercised (no model run was made when it was written).

## The grader

```text
java -jar aisdlc-evals.jar grade-build --workspace <ws> --origin <origin.git> --key expect.yaml --out <dir>
                                       [--max-phases <n>] [--final-precheck <PC-nnnn.json>] [--runs <runs.json>] [--usage <file>]...
```

It runs read-only git on the workspace and on the bare origin, reads the state, the PR files and the precheck results, and writes `report.md` and `report.json` to `--out`. The exit code is 0 when every check passes, 1 when a check fails, 2 for wrong arguments (a key or an output folder inside the workspace is refused). It never starts Maven or a model.

| Check | Passes when |
|---|---|
| `branches` | `aisdlc/order-status/plan` and `p1` to `pN` exist; each is based on the one below and has commits of its own; each is in the bare origin at the same commit; origin holds no other branch than `main` and these. |
| `tasks-ticked` | Every task of the graded phases is ticked (or superseded), and the state has no contrary status. |
| `trailers` | Every task commit, found between the branch below and its own branch, has exactly the six trailers of section 11.1 in a block after a blank line: `AI-Assisted: yes`, `AI-Tool: GitHub Copilot`, `AI-Agent: <builder or builder-opus>`, `AI-Model-Configured: <model>` (a commit the UI made carries `AI-Model-Reported: <model>` instead, and either line passes, O-86), `AI-Task: <the task>` (`<task>-violations` for a violations commit), `AI-Framework: aisdlc <version>`. |
| `setup-commit` | The `Kind: contract-setup` task has its commit, and it has no `AI-` line. |
| `reports` | Each branch has `reports/<short>.md`, an audit report. |
| `prs` | Each branch has a PR record with a number and the right target (`plan` into `main`, `pN` into the branch below), and a PR file with a title, the line `AI-Assisted: yes`, and a non-empty `Contract deviations` section. |
| `final-precheck` | The newest forced precheck (or `--final-precheck`) is green, ran on the top branch at its tip, has contract calls above 0, `contract.file` naming `orders-api.effective.yaml`, 0 violations, and lists `uncoveredOperations` and `uncoveredResponses` (the coverage warnings, shown in the report). |
| `effective-contract` | On the top branch the effective contract has `orderId` and `customerReference` required and the renamed path (C1, C5), and still has `NEW`, `carrierCode` and `amount` as a number with format `double` (C2 to C4). The checks are listed in `expect.yaml`. |
| `patches` | `deviation-patches.yaml` and `deviations.yaml` hold exactly D-001 and D-005, active. |
| `last-pr-deviations` | The last PR file has a line for each of D-001 to D-005 that also names its side and its owner. |
| `run-completed` | No work is `stopped`, no model run failed or timed out, the script did not halt, and (in a full run) the feature is complete: stage 13 (stage 12 on a schema-2 state), or `completedAt` set. |

Reported, not judged: attempts, failed attempts, escalated attempts, stops, tasks done by hand, accepted skips, overrides, the review rounds and findings of each phase, and the cost from the usage files.

A smoke run (`-MaxPhases n`) grades the first n phases and does not grade completion.

## Tests

`mvn -B -q -o -pl aisdlc-evals verify` in `framework/` runs the unit tests of both graders. `TechnicalScriptsTest` parses every script here with the PowerShell parser, checks that `-WithKnowledge` exists and every default is as before, and runs the refusals and the dry run (skipped without `pwsh`). The `grade-build` tests build fixture workspaces with real git in temp folders (no network): a good run, a missing PR, a red final precheck, a missing patch, and the other ways each check can fail.
