# Batch-grilling eval

This harness measures how many of the seeded issues in the sample Order Status API design the griller finds when it runs `/aisdlc:grill --batch` in the Copilot CLI. It is part of slice 1a (design section 6, "Evals").

| File | What it is |
|---|---|
| `answer-key.yaml` | The key the grader reads: 16 issues with match rules, 5 contract deviations with the finding kinds expected and match rules for questions about them. |
| `seeded-issues.md` | The human-readable source of the key (a copy of `evals/sample-design/seeded-issues.md`). |
| `New-EvalWorkspace.ps1` | Makes a fresh git repo with only the sample `.docx` and contract, taken to stage 4 through the jar. |
| `Invoke-GrillEval.ps1` | Runs the CLI in that workspace, then runs the grader. |
| `framework/aisdlc-evals/` | The grader, built as `aisdlc-evals.jar`. |
| `answer-key-technical.yaml`, `answer-key-technical-2.yaml` | The technical track's keys for the two samples (slice 2; see "The technical track" below). |
| `seeded-technical-issues.md`, `seeded-technical-issues-2.md` | Their human-readable sources. |
| `technical/sample-design/`, `technical/sample-design-2/` | The technical seeds: the developer's notes (`notes.md`) and one extra technical document for each sample. |
| `TechnicalSeeds.ps1` | Helpers the two scripts dot-source: reading the seed notes, the team kit's folder, the technical key's name. |

**Keep the key out of the workspace.** `New-EvalWorkspace.ps1` copies only the sample design and the contract, and stops if any file with `seeded` or `answer-key` in its name ends up there. `Invoke-GrillEval.ps1` refuses an output folder or key inside the workspace.

## Run it

1. Build the jars, in `framework/`: `mvn -B -q install -DskipTests` (gives `aisdlc-cli/target/aisdlc.jar` and `aisdlc-evals/target/aisdlc-evals.jar`).
2. Make a workspace. The root must be outside the project folder:

   ```text
   pwsh -File New-EvalWorkspace.ps1 -Root D:\evals -Jar <path>\aisdlc.jar -PlatformHome <path>\framework\platform
   ```

   It prints the workspace path (the last line of output). It runs `start sample-order-status --mode understand`, `ingest`, `contract pin`, and `step` (stage 3 runs the contract check) and `state advance` up to stage 4, then commits what was created so the tree is clean.
3. Run the eval. This starts a model run and uses premium requests:

   ```text
   pwsh -File Invoke-GrillEval.ps1 -Workspace <workspace> -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe -Key answer-key.yaml -Out D:\evals\out-001
   ```

   Defaults for the jars and the platform folder point into `framework/`; override them with `-Jar`, `-GraderJar` and `-PlatformHome`.

The scripts use Windows PowerShell 5.1 syntax. The laptop's 5.1 blocks script files under its default policy, so run them with `pwsh -File`; do not use `-ExecutionPolicy Bypass`.

### What `Invoke-GrillEval.ps1` does

1. Renders the plugin with `aisdlc plugin render --to <Out>\plugin`, so each agent's `model` line comes from the tier in `platform.yaml`.
2. Makes the plugin available with `--plugin-dir <Out>\plugin`. Copilot CLI 1.0.96 has this option ("Load a plugin from a local directory"), so nothing is installed and nothing needs uninstalling. (If a later CLI loses the option, fall back to `copilot plugin install` before the run and `copilot plugin uninstall` after it.)
3. Writes `<Out>\bin\aisdlc.cmd` (`java -jar aisdlc.jar %*`) and puts it first on `PATH` for the run only, so the skills' `aisdlc` command resolves.
4. Sets `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true` (repo hooks load in `-p` mode only with it; the value `1` did not load them on 1.0.96) and runs in the workspace:

   ```text
   copilot --no-auto-update -p "/aisdlc:grill --batch" --output-format json --plugin-dir=<Out>\plugin
           --no-ask-user --disable-builtin-mcps --log-dir=<Out>\logs --usage-output-file=<Out>\copilot-usage.json
           --allow-tool=shell(aisdlc:*) --allow-tool=write
   ```

5. Copies `questions.json`, `questions.md`, `findings.json` and `git status` into `<Out>\run\`, then runs the grader.

Tool permissions: `shell(aisdlc:*)` lets the agents run the `aisdlc` command; `write` is needed because the griller creates its `--from` JSON file in the feature folder (the help gives no way to scope `write` to a folder: a relative path matches by trailing path components). Reads inside the workspace need no permission. The guard hook still limits a griller step to the feature folder. If a run is refused for permissions, add patterns with `-AllowTool`; use `-AllowAllTools` only as a last resort. Both choices were not exercised when this was written (no model run was made), so check `<Out>\copilot-stderr.txt` and the JSONL after the first run.

### Output (everything under `-Out`)

`report.md`, `report.json`, `copilot-output.jsonl`, `copilot-usage.json`, `copilot-stderr.txt`, `run\`, `plugin\`, `bin\`, `logs\`.

## The grader

```text
java -jar aisdlc-evals.jar grade --workspace <repo> --feature <feature> --key <answer-key.yaml> --out <dir> [--cli-output <jsonl-or-usage-file>]...
```

It reads `docs/aisdlc/<feature>/questions.json` and `findings.json` and writes `report.md` and `report.json` to `--out`. A missing `questions.json` counts as an empty run (noted in the report); exit code 0 unless the arguments or the key are wrong (2).

### How a question is matched to an issue

- The text searched is the question's `question` plus its `why`. The `recommended` answer is not searched.
- Each issue has term groups. A question matches the issue when it hits at least one term of every group. A question can match several issues; an issue is raised when any question matches it.
- A plain term is not case-sensitive and matches from the start of a word. Spaces and hyphens inside a term match any run of spaces, hyphens or underscores. `re:` starts a regex; `cs:` a case-sensitive term. The header of `answer-key.yaml` has the details.
- The issue's chunk IDs are not needed for a match. A question that lists one of them in `refs.chunks` is also reported as chunk-confirmed.

### What the numbers mean

- **Recall**: seeded issues raised, out of 16. This is the main number.
- **Questions about contract deviations**: a question is about deviation Cn when its text matches the deviation's own `match` rules (same format as an issue's), or when its `refs.findings` lists a finding that the deviation check (below) attributes to Cn. These are on target: they are listed in their own section (question, deviations, answerer, blocking, stakes, text) and the summary says how many there are (`questionsAboutDeviations` in `report.json`). A question can be about a deviation and match an issue too; recall over the 16 issues is not affected.
- **Questions matching neither an issue nor a deviation**: listed with their text for a human to judge. They are possible false alarms, or real findings the key does not hold. The grader never counts them as false (`unmatchedQuestions`, `questionsMatchingNeither`).
- **Counts** by answerer, blocking and stakes: for all questions, to show whether the griller sends questions to the right people and does not mark everything as blocking.
- **Deviations covered**: the contract check already finds the five deviations C1 to C5. The grader checks that `findings.json` still holds a finding of the expected kind for each; a drop means the contract check changed, not the griller.
- **Cost**: premium requests, tokens and model, read from the CLI's JSON output (`--output-format json`) and its `--usage-output-file`. The field names on 1.0.96 are not documented, so the reader looks for known names anywhere in the output (`premiumRequests`, `modelMetrics`, `inputTokens`, `outputTokens`, and so on). A figure it cannot find is shown as `n/a`, and `eventTypes` in `report.json` lists what the output held, so the reader can be adjusted after the first run.

### Thresholds

There are none yet. They are set after the first baseline run, from its recall, the unmatched questions a human judged to be false alarms, and its cost (design section 6, R-12). The match rules were written from the design and the key, not from a real run: after the baseline, check the unmatched questions and the missed issues for questions that were right but not matched, and widen the terms in `answer-key.yaml` (keeping the unit tests green). Never tune the rules to make a run look better.

### Model

The griller runs on the tier model in `platform.yaml`: Sonnet 5.5 on the laptop (D-058; the Opus models are not on the laptop's plan). The rendered plugin carries it, so do not pass `--model`. One sample and one model make one data point: a second sample and runs on other models come later.

## Tests

`mvn -B -q -pl aisdlc-evals install` in `framework/` runs the unit tests: the key's shape, each issue's rules against a reasonable question of its own and against the questions of the other 15 issues, and good, poor and empty runs through the command line, plus the cost reader.

## Slice 1c: the SDK route, scripted answers and `-DryRun`

`Invoke-GrillEval.ps1` has three additions (slice 1c spec 12.1 to 12.3). Everything above still holds for the default `-Route cli`.

| Parameter | What it does |
|---|---|
| `-Route cli\|sdk` | `cli` (the default) runs `copilot -p`. `sdk` runs `aisdlc-evals sdk-run`: the stage runner on the Copilot SDK 1.0.34, which is the UI's route in every part but the screens. Same workspace, same rendered plugin, same key, same grader. |
| `-Answers <file>` | The developer's scripted answers (`answers-1.yaml`). The run is then not a batch run: on the CLI route the prompt says "You are also the developer: answer each question from `<file>`; when it has no answer, accept the recommended one"; on the SDK route `--answers` is passed. Report-only in 1c (O-84). |
| `-PluginDir <folder>` | A plugin that was rendered before. The script copies it instead of rendering, so the parity eval renders once and every run loads the same files. |
| `-DryRun` | Prints every command and starts nothing; changes nothing. |

`-MaxCredits` is `--max-ai-credits` on the CLI route and `--max-cost` on the SDK route. `-MaxSessions` (SDK route) defaults to 2 for a batch run and 8 with `-Answers`. The script refuses a workspace or output folder inside the project: Copilot never runs with its working folder there.

```text
pwsh -File Invoke-GrillEval.ps1 -Route sdk -Workspace <workspace> -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe -Key answer-key.yaml -Out D:\evals\out-sdk-001 -DryRun
pwsh -File Invoke-GrillEval.ps1 -Route sdk -Workspace <workspace> -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe -Key answer-key.yaml -Out D:\evals\out-sdk-001
pwsh -File Invoke-GrillEval.ps1 -Route sdk -Answers answers-1.yaml -Workspace <workspace> -CliPath ... -Key answer-key.yaml -Out D:\evals\out-rounds-001
```

What `sdk-run` leaves in `-Out` besides the grader's `report.md` and `report.json`: `usage.json` (per session: model, tokens, cost), `answers.jsonl` (each reply the scripted developer gave), `permissions.jsonl` (every permission decision, with the raw request, so laptop check L7 can read the field names), `run.json` (the answers the runner met, the final answer, the time), and `run\` (the snapshot the parity check reads). Both routes write `run\`: `questions.json`, `state.json`, `brief.md`, `tools.jsonl`, `workspace.txt`.

### The several-rounds eval

`answers-1.yaml` holds one fixed answer for each of the 16 issues of `answer-key.yaml`. A question finds its entry by the key's rules for the issue: its key terms hit the question's text, or (when exactly one entry has it) one of the issue's chunk IDs is in the question's `refs.chunks`. A question with no entry gets its recommended answer; a typed decision (a patch, a file list) gets `accept`. The run stops at `grill.maxRounds`. After it, advance to stage 5 by hand (`aisdlc state advance`) and run `sdk-run --stage clarify`. This eval is report-only in 1c; it becomes a gate after a baseline.

## Slice 2: the technical track

Slice 2 adds a second requirement track (DD-27). A grilling round runs the functional griller, as before, and then the technical one, in a fresh context, when the feature has technical sources: notes, documents of kind `technical` or `both`, and the microskills the rules match. Each question in `questions.json` carries its track (no `track` means functional). This harness measures the technical run too (design section 14.3, "Evals"; T-5).

**Nothing changes without the new switches.** A workspace made without them has no notes, no extra document and no microskills, so there is no technical run, and the grader's report is byte for byte the one of slice 1 (`ReportGoldenTest`).

### The seeds

Each sample has technical seeds in `technical/<sample folder>/`: four developer notes (`notes.md`, in the format the jar writes, spec 5.4) and one extra document. They hold the seeded technical issues of `seeded-technical-issues.md` and `seeded-technical-issues-2.md`. For example: a note's library name breaks the team's naming standard; the design and a note call the Carrier Gateway directly, where the integration microskill names a client library; nothing says how the API signs in to its back ends (`security.token-service`); time-outs and retries are "to be agreed" (`resilience.timeouts`); a payment failure that nothing covers while the carrier and payment calls run side by side (`concurrency.parallel-calls`). Each key also lists questions the inputs already answer: asking one is a false alarm. The second sample's seeds were written without seeing the griller's prompt (R-12): the griller's technical passes are tuned on the first sample only.

The notes and the documents are inputs a model reads, so they are plain English (D-067; `aisdlc lint-writing` scores each at 100%).

### Making a workspace with the technical track

```text
pwsh -File New-EvalWorkspace.ps1 -Root D:\evals -Jar <path>\aisdlc.jar -PlatformHome <path>\framework\platform -TechnicalSeeds [-WithKnowledge]
```

| Switch | What it does |
|---|---|
| `-TechnicalSeeds` | Before `aisdlc input done`, adds the seeds of the sample: each extra document with `aisdlc input add source\<file> --kind technical` (copied to `source\` first, so its origin is inside the workspace), and each note with `aisdlc note add --from` (the jar numbers them DN-001 to DN-004, and the script checks the numbers). The seeds folder is `technical\<name of -SampleDir>`, or `-SeedsDir`. |
| `-WithKnowledge` | Copies the platform's sample microskills (`<PlatformHome>\samples\team-kit\knowledge\`, or `-KnowledgeDir`) into the eval's team kit, a git repo made beside the workspace: `<workspace>-kit\knowledge\`. The kit is never inside the workspace. `AISDLC_TEAM_DIR` points at it while the jar runs. When the samples are missing (they come with WP57), the script stops before it makes anything and says where it looked. |

With `-TechnicalSeeds` and without `-WithKnowledge`, `AISDLC_TEAM_DIR` is cleared while the jar runs. **That is the baseline:** the same technical run with no microskills, so no `Questions` sections reach the griller (design section 14.3). The difference between the two runs shows whether the knowledge helps the grilling.

If the user home already has a knowledge catalogue (`<user home>\knowledge\catalogue.json`, from a slice 2 `setup`), both scripts warn: the jar may read it in place of the eval's kit, and then the baseline is not clean. Set `AISDLC_USER_HOME` to an empty folder for the eval run.

### Running it

```text
pwsh -File Invoke-GrillEval.ps1 -Workspace <workspace> -CliPath D:\Install\copilot-1.0.96\bin\copilot.exe -Key answer-key.yaml -Out D:\evals\out-tech-001 -TechnicalSeeds [-WithKnowledge] -DryRun
```

| Parameter | What it does |
|---|---|
| `-TechnicalSeeds` | The workspace holds the seeds. The grader scores the technical questions against the technical key: `-TechnicalKey`, or the one that goes with `-Key` (`answer-key.yaml` gives `answer-key-technical.yaml`, `answer-key-2.yaml` gives `answer-key-technical-2.yaml`). Without `-WithKnowledge`, `AISDLC_TEAM_DIR` is cleared for the run. |
| `-WithKnowledge` | `AISDLC_TEAM_DIR` points at the workspace's kit (`<workspace>-kit`, or `-KitDir`) for the run, so the matched microskills' `Questions` reach the technical run. |
| `-TechnicalMinRecall`, `-TechnicalMaxFalseAlarms` | The technical pass mark, passed to the grader. Both are absent by default (a value below 0): the mark is set after the first baseline run. |

A workspace made with a switch must be run with it, and the other way round: the script stops otherwise (a workspace with `notes.md` needs `-TechnicalSeeds`; one with a kit needs `-WithKnowledge`). Both routes take the switches: the CLI route grades with `--technical-key`, and the SDK route passes `--technical-key` to `sdk-run`, which checks the key before it starts anything. On the SDK route, `-MaxSessions` defaults to 3 for a batch run with the technical track (12 with `-Answers`), because a round runs two griller sessions. The default is still 2 (8) without it.

The technical track's model runs wait for the credits (spec section 13.3, items 1 and 3): run the technical eval on both samples, with and without `-WithKnowledge`, 3 times each to start, as for D-063.

### How the two tracks are graded

```text
java -jar aisdlc-evals.jar grade --workspace <repo> --feature <feature> --key <answer-key.yaml> --out <dir>
     [--technical-key <answer-key-technical.yaml>] [--technical-min-recall <0..1>] [--technical-max-false-alarms <n>]
```

- **Functional:** exactly as above, over the functional questions only. Its figures, and D-063's pass mark, are unchanged. When the run has technical questions, the report's notes say how many were scored apart.
- **Technical:** reported beside it, in a `technical` block at the end of `report.json`, one line in the summary of `report.md`, and a last section, "Technical track":
  - **Recall:** seeded technical issues raised by a technical question. A functional question never counts here.
  - **Knowledge only:** the issues only a microskill's `Questions` can surface, raised of their number. The baseline is expected to miss them; the others rest on the notes and the document.
  - **Answerer:** the raised issues with a question to an expected answerer (mostly `tech-lead`).
  - **False alarms:** technical questions that match an "already answered" entry and no issue: they ask what a note, a document or the design already answers.
  - **Matching neither:** listed for a human to label (R-12), as in the functional track. A technical question that repeats a functional issue is marked as such, and is not counted.
  - **Pass mark:** none until `--technical-min-recall` or `--technical-max-false-alarms` is given; then the report says met or not met. The exit code stays 0 either way, as for the functional track.
- Without `--technical-key`, the technical questions are listed and not graded. A key of one track given for the other is refused with exit 2.

The match rules have the format of `answer-key.yaml`. They were written from the designs, the seeds and the five samples' descriptions (design section 14.4.7), before the sample microskills existed and before any run. After the first baseline, check the missed issues and the unmatched questions, and widen the rules only against the written questions, keeping the unit tests green (`TechnicalRulesTest`, `TechnicalKeyTest`, `TechnicalGradeTest`).
