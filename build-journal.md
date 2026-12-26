# Build journal

What was built, what the lead decided on the user's behalf, and what is still open. Newest entries last. Decisions made while the user was away are marked **for review** here and in `decisions.md`; any of them can be changed.

## For the morning review

*(Updated as the work goes; the full entries are below.)*

**Latest (2026-12-26): the work of 24 to 26 December is committed, with folders a developer can move off a full drive, and every guide brought up to date.**
- **Committed and merged into `main`, nothing pushed:** the work of D-085 to D-089, as it was found in the working tree; then D-090; then the documents and the fixes of the day.
- **Decisions to review:** D-090 (the lead's calls: one setting for the whole aisdlc folder and none for the cache alone; `install.json` and not a variable for the clone folder; setup never deletes the earlier folder); D-091 (no knowledge graph; libraries are read at the version the service uses); D-092 (the documents name no commit, branch or folder of the build machine, and the guides start when the source is on the VDI); D-093 (no Maven feed for aisdlc's own files; the unused `aisdlc update --version` is left in the tool); and the four small fixes to the screens in the last entry.
- **Pushed:** the user pushed `main` to their GitHub repo on 2026-12-26. Work committed after that needs one more push.
- **After the push (2026-12-26):** D-094, the one-tier or two-tier question is asked in every application; only `project.libraries` silences it.
- **Also after the push:** D-095, a review of the plan by an agent in stage 6 (it warns, never blocks; `review.plan: off`), and `review.code: off` for the code review. The lead's calls in it are **for review** (decisions, D-095). Not run with a real model.
- **New:** `presentation/aisdlc-simple-guide.html`, one page with a list of actions and what to type.
- **Tests:** the last full build, with D-094 and D-095 in it, ran 4,257 tests with 0 failures and 0 errors. The one before it, 4,242 tests, ran green on a copy without git history and with Unix line ends. The PowerShell guard suite: 951 of 951; the guard files have not changed since.
- **Not tried for real:** `aisdlc setup --user-home` and `--clone-dir` on a real machine. A real setup installs plugins into your Copilot profile and writes your user variables, so they ran in the test sandbox only. `aisdlc doctor`'s folder lines and the command files' new line were tried for real.

**Latest (2026-12-14, afternoon): the adversarial review is done; its findings are fixed, a few parts left on purpose with the reason recorded.**
- Two Fable reviewers found 41 findings (2 blockers), plus smaller points. Six fix builders fixed them; all is merged on main. Agreements A-30 to A-33 (1b spec) and B-21 to B-24 (1c spec). The two reviewers' reports are kept outside the repo.
- **Final checks:** full build on a fresh Windows (CRLF) clone, 3,440 tests, 0 failures; PowerShell guard suite 856 of 856.
- **Decisions to review:** D-068 (the lead's calls in the fixes: `.mvn` changes red until accepted; build commands stay per repo but checked and guarded; the builder and reviewer keep flag forms; stricter plan revise runs; the recommended text typed word for word counts as an assumption; a re-ingest reruns the griller); D-069 (usage in AI credits).
- **New, needs you:** Q-047, the AI-credit budget per seat. The laptop's month used all 1,500 credits; one small feature through the UI cost about 439 before the run stopped early in phase 5.
- **New:** `framework/docs/usage-guide.md`, the usage guide for adoption.
- **Still open from before:** Q-043 (parity margin), Q-044 (read approvals in the UI), Q-045 (grading the UI run), Q-046 (grader matching); the laptop's by-hand checks L3, L6, L8, L9, L10, L13; finishing the UI run's phase 5 after the credits reset on 2027-01-01.

**Decisions to review** (all in `decisions.md` or the specs, marked "Lead's call, for review"):
- D-061: answers are recorded through a file, so the shell cannot change the developer's words.
- D-062: CLI evals in `-p` run the skill through the model; the hooks variable must be `true`.
- D-063: griller v2 (four systematic passes) and the pass mark for batch grilling (average recall at least 80% over 3 runs per sample; at most 1 question per run matching neither an issue nor a deviation).
- D-064: the slice 1b build spec, with its 52 open points as proposed, and five design corrections.
- D-065: on the laptop nothing is installed into your real Copilot profile; `setup` is checked against a sandbox profile.
- Q-042 (open): `copilot plugin install <local path>` warns that local installs are deprecated in a future CLI.
- **The Copilot account's monthly quota ran out** during the laptop UI run (the CLI answered "You have exceeded your monthly quota"). No more model runs are possible on this account until it resets. The UI run stopped in phase 5 of 5; its workspace, outside the project, can be finished later with **Resume** in the UI.
- **Q-044 (new, open, needs you):** in the UI, allow reads inside the repo and the plugin folders without asking, as the CLI does by default? The UI run showed 420 approvals in 29 sessions, 220 of them such reads. Recommended: yes; writes and shell commands stay on screen.
- **Q-045 (new, open, needs you):** grade the UI run's `effective-contract` and `patches` checks against its own deviations, not the CLI eval's fixture answers, which a real grilling cannot match. Recommended: yes.
- **Q-046 (new, open):** the grilling grader matches on key terms only, while the design also names chunk IDs. Recommended: keep it and measure both rules on past outputs before any change.
- **Q-043 (new, open, needs you): the parity gate failed narrowly, with the UI's route scoring higher.** Sample 1: CLI 87.5%, SDK 97.9% (both pass; the margin 10.4 is over the 10-point limit). Sample 2, one run each: CLI 78.6%, SDK 85.7%. Recommended: make the margin one-sided (the UI route may not be more than 10 points below the CLI), and average 3 runs on sample 2 too. I did not change the gate after seeing it fail.
- **New since yesterday:**
  - **A-27** (1b spec): a task is done only when the tests it names have run; `aisdlc mkdir` for builders; `check plan` refuses a `Tests` entry that is not a plain class name.
  - **A-28** (1b spec): stage 9 no longer passes a phase that nobody reviewed. Going on without a review now needs `state skip 9 --reason` or `--override` with a reason. The build eval does the human step `export-questions` for the developer.
  - **B-10** (1c spec): the stage runner's API (WP32).
  - **B-18** (1c spec): found by the first real SDK run, and fixed. CLI 1.0.96 looks up an agent named in a session's options before it loads the session's plugin folders, so the UI's and the evals' SDK sessions could not start `aisdlc:griller`. The 1.0.34 adapter now selects the agent right after the session opens. Probed and proven on the real CLI with no prompt; the 2.0.12 route already worked.
  - **B-11 to B-15** (1c spec): wave C's calls. Worth a look: every human-only button is confirmed on the server too, so it works without JavaScript; a deny's reason is optional; "Raise as a question" on a locked `clarifications.md`; the eval's allow-list rules; parity's "at most 1 question matching neither" applied to each run (the stricter reading).
  - **D-067 / A-29, your request:** instructions to the models follow plain, controlled English, at least 80% of sentences per file. The rules are our own, after ASD-STE100's published principles, since the ASD dictionary is copyrighted. `lint-kit` enforces them on the plugin at every build and on team kits at `setup`; a build test covers the brief templates and instruction files. Every file already passed (plugin 88.9%), so no prompt was rewritten.
- Smaller calls made during the build:
  - in the specs: agreements A-21 to A-28 (1b spec, section 22) and B-1 to B-10 (1c spec, section 20);
  - the reviewer's instruction fix;
  - the patch question showing each patch's own change.

**Where things stand:**
- Slice 1a: done. Batch grilling recall 90% on sample 1 and 95% on the held-out sample 2, with almost no false alarms. `aisdlc watch` built.
- Slice 1b: built and committed (WP9–WP26, plus the eval fixes WP41 and A-28).
- Slice 1b eval with real agents:
  - the smoke run is green (11 of 11 checks);
  - **the full run is GREEN: 11 of 11 checks** (fourth run, 2026-12-14). All 3 phases and 9 tasks were done; the final precheck passed with 44 tests and 0 contract violations; 9 premium requests. The third run had found the A-28 gap, fixed before this one.
- Slice 1c: built and merged (all waves, WP40's end-to-end and parity tests, the laptop UI run kit). The laptop UI run went through 4 of 5 phases before the credits ran out; the parity gate failed narrowly (Q-043). The adversarial review's fixes are merged.
- Drive C: was full. McAfee keeps a rolling diagnostic trace of about 14.5 GB in its own log folder. It does not grow past that, but it took the last free space. Builds now put their temp files on D:, and new eval workspaces go to drive D: (your permission).
## How the work runs

- The lead (Opus) writes each slice's build spec, splits it into work packages, hands them to builder agents (Sonnet, as the kickoff asks), reviews what comes back, runs the full build and commits locally. Nothing is pushed.
- Everything Copilot touches runs outside the project, in folders of its own (jars, a copy of the platform, eval workspaces, the spike). Copilot never runs with its working folder inside the project.
- Model runs use the laptop's Copilot licence (Pro, Sonnet 5.5). Each eval run so far cost one premium request.
- No traffic beyond Copilot and Maven; no execution-policy bypass; no change to the user's settings.

## 2026-12-13

### Slice 1a: step engine and wiring (WP5)
- `aisdlc-engine`: the step engine for stages 0–5, start, status, state show/advance/skip, mode, close, plugin render. All commands registered in `Main`; `--help` added to every subcommand. Full build: 604 tests.
- The builder's notes on unclear points, accepted by the lead: the clean-tree check allows the contract folder; `--abandon` only closes the run in 1a (tree restore comes with attempts in 1b); a finished `understand` feature is stored as stage 6; `close` archives the state under `.aisdlc/local/closed/`; `state skip` may name a later stage; abandoned grill rounds do not count against `maxRounds`.

### Answers recorded through a file
- **Lead's call, for review.** The driver now writes the developer's answer to `docs/aisdlc/<feature>/answer-<id>.txt` with its file tool, and the jar reads and deletes it (`questions answer --text-file`). Reason: on a command line PowerShell expands `$` and the `aisdlc.cmd` shim expands `%...%`, so an answer could be changed before it is recorded. `--text` stays for people typing in a terminal.

### Watching agents (D-060)
- The user asked for a way to see what a subagent is doing. Checked on the laptop: the CLI writes a live event log per session, and each subagent's tool calls carry the ID of the call that started it. Design: `aisdlc watch` in a terminal (slice 1a), an agent list with click-through in the UI's live run panel (slice 1c), Maven output to a log file during builds (slice 1b). Fallback: a feed from our own hooks. VDI note C5 added.
- Found while designing it: the `subagentStart` and `subagentStop` hook input carries `transcriptPath`, the session log's full path, so `watch` does not have to guess where Copilot keeps its files.
- WP8 (the `watch` command) is being built.

### First grilling eval
- Run 1: the eval script typed `/aisdlc:grill --batch` in `-p` mode, which the CLI does not treat as a skill (the laptop checks had already shown this). Nothing ran. **Fix (lead's call, for review):** the eval allows model invocation in its own rendered copy of the grill skill and asks the model to run it; the skill body, `drive.md`, the agents, the jar and the guards are unchanged.
- Run 2: **11 of 16 seeded issues (69%)**, 13 questions, 1 premium request, 68 s. The 3 questions that matched no issue are about contract deviations C1 and C2: real points, which the grader should credit. Missed: status C mapped to DELIVERED without the carrier, `createdAt` time zone, no partial-data signal, audit written after the response, `lastScan.ts` format.
- Found in run 2: no hook ran, so the guards were off. The eval set `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=1`; only `true` was ever proved. Fixed in the eval script, its README and the spec.
- Narrow `--allow-tool` works in `-p` (a call outside it is refused). With `--plugin-dir`, the skill's name is `grill`, not `aisdlc:grill`.

### Grilling baseline (sample 1, griller v1, guards on)
| Run | Recall | Questions | Match no issue | Missed |
|---|---|---|---|---|
| 2 (guards off) | 11/16 (69%) | 13 | 3 | 3, 5, 11, 14, 15 |
| 3 | 12/16 (75%) | 11 | 2 | 3, 5, 14, 15 |
| 4 | 12/16 (75%) | 11 | 2 | 5, 11, 14, 15 |
| 5 | 11/16 (69%) | 13 | 3 | 5, 7, 11, 14, 15 |

- Guards confirmed on in runs 3–5: 8–10 `preToolUse` hook calls per run, no refusals. So `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true` works and `1` does not.
- Each run: about 75 s, one premium request.
- Always missed: 5 (time zone of `createdAt`), 14 (audit written after the response), 15 (`lastScan.ts`). Often missed: 3, 11.
- The "match no issue" questions so far were about contract deviations (real points); the grader is being changed to credit them.

### Griller v2 (lead's call, for review)
- Added four systematic passes to the griller's method (`griller.agent.md`, step 6): every field end to end (formats, time zones, amounts, fields dropped on purpose); every code by meaning; every failure as the client sees it (partial answers, later-step failures, repeats); every must-have where it happens in the flow.
- These are general review habits, not hints about the sample. To check that, a second sample design is being written by a separate agent and held out from the lead (only counts and categories are reported). v2 is kept only if it does better on sample 1 and no worse on sample 2.

### Griller v2 on sample 1
| Run | Griller | Recall | Questions | About deviations | Match neither | Missed |
|---|---|---|---|---|---|---|
| 3 | v1 | 12/16 (75%) | 11 | 2 | 0 | 3, 5, 14, 15 |
| 4 | v1 | 12/16 (75%) | 11 | 2 | 0 | 5, 11, 14, 15 |
| 5 | v1 | 11/16 (69%) | 13 | 2 | 1 | 5, 7, 11, 14, 15 |
| 6 | v2 | 12/16 (75%) | 11 | 2 | 0 | 3, 5, 15, 16 |
| 7 | v2 | 15/16 (94%) | 16 | 2 | 1 | 16 |
| 8 | v2 | 16/16 (100%) | 13 | 2 | 0 | none |

- Average recall: v1 73%, v2 90%, with about the same number of questions (11–16).
- The two questions that matched neither an issue nor a deviation (runs 5 and 7) ask the same real thing: can any caller with `orders.read` read any customer's order (object-level authorisation)? A genuine gap the key does not list, not a false alarm. The key is left unchanged so runs stay comparable.
- Runs vary a lot (75% to 100% with the same griller), so thresholds need several runs: proposed for slice 1a's "done when": **average recall of at least 80% over 3 runs on each sample, and at most 1 question per run that matches neither an issue nor a deviation** (lead's call, for review).
- v2 is still to be checked on the held-out sample 2.

### Slice 1a finished
- **WP8 `aisdlc watch`**: new module `aisdlc-watch`; the guard installs `subagentStart`/`subagentStop` hooks that record the session log's path; a tool feed from the guard as the fallback. Checked read-only on three real test sessions. Found: a subagent's brief arrives as a `user.message` marked `source: agent-<id>`, which watch skips.
- **Held-out sample 2**: a Return Request API (POST), 14 seeded issues, 4 contract deviations, written by a separate agent that reported only counts to the lead. Found: 1a's `check contract` reads only GET operations; the sample's contract therefore also has a GET. POST support is for slice 1b.
- **Griller v2 on sample 2:** v1 93/93/93%, v2 93/93/100%; no question matched neither an issue nor a deviation. v2 kept. Pass mark met on both samples (D-063).
- **Grader**: questions about contract deviations are credited.

### Slice 1b spec
- Drafted by an Opus agent from the approved design (1,500 lines, 18 work packages WP9–WP26, 52 open points), reviewed by the lead and accepted (D-064). It found ten places where the design disagreed with itself or with later decisions; five were corrected in `design.md`.
- Checked for the "clean profile" requirement: `COPILOT_HOME` is a documented variable; a fresh one has no sign-in, so a model run fails there, but `copilot plugin install` works. Hence D-065. The CLI warned that local-path plugin installs are deprecated in a future release: Q-042.

### Slice 1c spec and slice 1b wave 1
- **Slice 1c spec** drafted by an Opus agent (WP27–WP40, open points O-53 to O-95), accepted (D-066). It read the real SDK 1.0.34 API with `javap` and found that the design named 2.x calls: 1.0.34 uses `RuntimeConnection.forStdio` and `setEnableSessionTelemetry(false)`, and its `setEnvironment` replaces the whole child environment. The `mirror` fallback needs the 2.x adapter, so both adapters are built. The design was corrected.
- **WP9 foundation** committed: ten new module skeletons, state schema 2, tree hashing, trailers, process runner. Full build 756 tests.
- **Wave 1 started**, nine builders in parallel, each owning separate files and building only its own module offline: WP10 plan library, WP11 precheck and build logs, WP12 effective contract and contract-test setup, WP13 branches and PRs, WP15 docs commands, WP16 guards, WP17 engine foundation (Opus, critical path), WP22 agents and skills, WP23 lint-kit and packaging.

### Slice 1b wave 1 results (each committed separately; tests per module)
| WP | What | Tests |
|---|---|--- |
| WP22 | Agents planner, builder, builder-opus, reviewer; skills plan, build, review, open-pr, fix; eight briefs; instructions; NOTICE.md | placeholder self-check |
| WP10 | `plan.md` model and writer, `check plan` (15 codes), revise checks | 56 |
| WP15 | `docs api`, `docs web`: allow-list checked at every redirect hop, stricter than the spec on URLs | 126 |
| WP23 | `lint-kit` (14 codes), the three artefacts, UI placeholder | 79 |
| WP13 | Branches, push (feature branches only), ADO stub, PR commands, restack | 48 |
| WP12 | JSON Patch, deviations, effective contract, contract-test setup; the generated setup compiled and ran on JDK 25 + Boot 4.0.7 | 127 + IT |
| WP11 | `precheck`, `test`, build logs in `watch`; a real Maven-wrapper run (green, reuse, compile and test failures) | 127 + IT |
| WP16 | Guard rules for 1b: 455 new vectors (672 total) pass in Java and in PowerShell (the lead ran the full PowerShell suite: 32 minutes) | 672 vectors |
| WP24 | `setup`, `doctor`, `update`; real `copilot plugin install` checked in a sandbox `COPILOT_HOME` | 105 |
| WP14 | Audit reports, PR descriptions, measures | 71 |

- Every builder's notes for packages after it are recorded as agreements A-1 to A-18 in section 22 of the 1b spec.
- Two new VDI notes: C6 (the PowerShell route of `docs web`, only if the network team agrees) and C7 (Constrained Language mode, which may block `setup`'s two user-variable writes).
- Lead's calls worth a look (for review): setup writes only `Path` (appends `<user home>\bin`) and `COPILOT_AUTO_UPDATE=false`; a POM that adds Maven repositories makes `precheck` red without starting Maven; the reviewer may not edit any file; a shell write to a locked document is denied, as well as an edit.
- Running: WP17 (engine foundation, Opus), WP25 (`doctor --probe`). Next: WP18, WP19, WP20 after WP17; then WP21 (wiring and the end-to-end test); then WP26 (the 1b eval).

### Slice 1b wave 2
| WP | What | Tests |
|---|---|--- |
| WP25 | `doctor --probe`: 18 checks (auto, model-call only with a flag, manual), settings to `platform.local.yaml`, every result redacted (no host or user names) | 142 |
| WP26 | Build eval scripts and `grade-build` grader (11 checks); no model run yet | 28 |
| WP17 | Engine foundation (Opus): stage dispatcher, attempt loop, choice asks, phases, quick start | 61 new (147) |
| WP19 | Build loop and task commands (Opus, own worktree) | 18 new |
| WP20 | Review loop, `review record`, `commit` (own worktree) | 46 new |
| WP18 | Plan stage, document locks, revise runs, late answers, stage-5 patches (own worktree) | 59 new |

- WP18–WP20 ran in separate git worktrees because all three write the engine module; the lead merged them. The only conflicts were the stub-stage lines of one test, now a shared set of finished stages.
- Engine after the WP19 and WP20 merges: 211 tests, 0 failed (13 minutes; git is slow on this machine, so tests that use real repos are slow).
- Lead's calls worth a look (for review): a PR's "Contract deviations" section lists every deviation with its side and owner, and which are patched (A-21); agents never run the Maven wrapper themselves, only through `aisdlc test` and `precheck` (A-22); `precheck.inStep` becomes a probe setting (A-23).
- Found by WP17: `TreeState.restore` in core could delete an untracked parent folder of the feature folder; the engine restores file by file instead, and core gets the same fix in WP21's integration pass.
- Next: WP21 (PR stages, finish, fix path, wiring of every command, the full end-to-end test with fake agents, and the integration items A-20, A-21, A-23), then the 1b eval with real agents.

### Slice 1b finished (WP21)
- **PR stages** (stage 7 for the plan, stage 10 for each phase, and `aisdlc pr open`) share one set of steps:
  1. commit the pending documents and the audit report;
  2. push the branch (a plain push, never forced);
  3. write the PR title and description to a file;
  4. hand the developer the link and the steps to open the PR in ADO.
  The developer records the number with `pr record`. Nothing merges.
- **Finish** (stage 11) answers `done` once every PR has a number, and otherwise names the commands still to run.
- **The fix path** (`aisdlc fix --phase p1 --comments <file>`) brings the PR reviewers' comments back to a builder:
  - It runs attempts on the phase branch, commits `P1: fixes from PR review` with its trailers, and pushes.
  - It then asks the developer to restack the phases above.
- Every command is now registered; `aisdlc --help` lists 29.
- `TreeState.restore` in core is fixed, with a test that fails on the old code.
- Full build: 20 modules, about 2,280 tests, all green.
  - The new end-to-end test runs the sample in full mode from stage 0 to stage 11, plus quick mode with and without an API change, with fake agents and a fake Maven.
- I checked the push and merge code myself:
  - pushes are plain `git push -u`;
  - force-push (with lease) is only in `restack`, which only a person runs;
  - the ADO adapter has no merge method.
  - I fixed one loose end (`pr --help` did not name `open`).
- **Lead's calls, for review** (spec A-26):
  - in quick mode the one PR is reported as P1's PR;
  - the fix commit also holds the reviewers' comments file;
  - `fix` needs the phase PR to be prepared first;
  - a fix always ends by asking for a restack.
- `restack` stays a command people run: no stage runs it, so a conflict during a restack is the developer's to resolve, as DD-10 says.

### Slice 1b eval with real agents
**Smoke run** (phase 1 of 2): **GREEN, 11 of 11 checks.**
- The planner chose to build the thin path first, with contract tests from the start. It made 2 phases and handled every deviation.
- The builder did P1 in one attempt. The final precheck against the effective contract was green: 19 tests, 4 contract calls, 0 violations.
- Cost: 3 premium requests, about 8 minutes.
- Found:
  - **The reviewer kept two real gaps as observations instead of findings:**
    - the contract's `maxLength: 12` on the order ID is not enforced;
    - an unexpected OMS status gives a 500.
    One line of its instructions ("only raise what the requirements ask for") contradicted the rule for non-blocking findings. Fixed (lead's call, for review).
  - **The grader counted tokens twice and could not read premium requests.** The CLI's field is `totalPremiumRequestCost`. Fixed in `CostReader`.
  - **A patch question showed every change at its location**, so D-005's question also showed D-001's rename. It now shows the contract just before and just after that one patch.

**Full run** (the planner made 3 phases): **stopped in phase 1.**
- **The cause was the eval's own cost cap.**
  - The script capped each Copilot run at 30 AI credits. The build run used 35.
  - After the cap, every new builder subagent ended at once, so the jar counted 3 more failed attempts and stopped task P1-T3.
  - Measured per run: 1 premium request, but 16 to 35 AI credits (plan 24–26, build 29–35, review 16).
- **Two real product findings**, both to fix before the full run is repeated:
  1. **A task was ticked although it was not done.**
     - The P1-T2 builder said it could not finish, and its commit holds only `application.yml`.
     - The plan named `OmsClientTest` for that task, but the test was never written. The precheck was green because the old tests still passed.
     - The done-check must also require that every test the task names exists and ran.
  2. **Builders cannot create a new folder.**
     - Copilot 1.0.96's `create` tool refuses a file whose parent folder is missing.
     - `New-Item` or `mkdir` in the shell needs the developer's approval. In `-p` mode nobody can give it, so it was refused.
     - The builder needed a new `oms` package.
     - Planned fix: a jar command that creates folders only inside the task's `Files` globs.
- The user chose a cap of 100 AI credits per run for the rerun.
- Fix package WP41 is being built:
  1. the tests check;
  2. `aisdlc mkdir`, with its guard rule and instruction lines;
  3. an abandoned review-comments run clears its stored hash (a 1c finding).
- The full run is repeated after WP41.
- The grader fix is committed. Re-grading the smoke run gives 3 premium requests and 987,105 input tokens, the true figures.

### Slice 1c: foundation and wave A
| WP | What | Tests |
|---|---|--- |
| WP27 | New modules, Jackson 2.23.0, SDK and Boot versions, the UI jar (`PropertiesLauncher`), `ui.*` settings platform-only, `InstallInfo` moved to core, `HandOff` (the CLI and UI hand agents the same sentence) | full build 2,298 |
| WP31 | Live activity: output and usage items, token totals, `RunActivity` (ring, replay, one sequence), terminal and build feeds | watch 64, runner 25 |
| WP29 | Copilot engine interface, locator, child environment, fake engine, shared adapter contract | 99 |
| WP39 | Adapter for SDK 2.0.12 (the `mirror` fallback) | 48 |
| WP33 | UI shell and security: launch token, cookie, Host and Origin checks, headers, second launch, shutdown, no secret in any log | 87 + 3 on the jar |
| WP30 | Adapter for SDK 1.0.34 (the default route) | 61 |
| WP28 | Re-issue and attach session, human actions, review comments and document blocks, UI answer sources, the guard's `reviews/` rule, public engine test helpers | core 170, questions 53, guard 748, engine 326 |

- **The UI's engine route works on this laptop.**
  - WP30's live check started CLI 1.0.96 through SDK 1.0.34, from a temp folder outside the project, with no prompt.
  - It read protocol 3, signed in, and 16 models including `claude-sonnet-5.5`.
- **Every builder's notes are recorded as agreements B-1 to B-9** in section 20 of the 1c spec. Lead's calls worth a look (for review):
  - **MCP tool calls go through the same guard** as other tool calls, in both adapters. Neither SDK's MCP hook can deny, so a deny fails the hook. The permission handler and the disabled MCP servers are the backstops.
  - **`Referrer-Policy: same-origin` instead of the spec's `no-referrer`.** With `no-referrer`, browsers send `Origin: null` on the UI's own forms, and the Origin check would refuse them all.
  - **The UI reads its Spring settings only from inside its jar,** so files in a repo cannot reconfigure it.
  - **Both adapters check, after a session opens, that the selected agent is the one running,** so an unknown agent never falls back to the default agent.
  - **Abandoning a review-comments run clears its hash,** so **Send back** works again.
- On the `mirror` route only, the 2.0.12 SDK unpacks its engine under `%USERPROFILE%\.copilot\runtime-cache\`. VDI note G3 now asks the desktop team about it.
- Now running: WP32 (stage runner, Opus) and WP41 (the 1b fixes).
- Next:
  - wave C (WP34 to WP38: screens, install, evals);
  - then WP40 (end-to-end and parity), and the laptop UI run.

## 2026-12-14

### Slice 1b fixes from the eval (WP41) and `tests-name`
- WP41's three fixes are committed: a task is not done until the tests it names have run, `aisdlc mkdir`, and an abandoned review-comments run clears its hash. Engine 354 tests, guard 757 (699 vectors), CLI 21.
- `check plan` gains the code `tests-name`: a `Tests` entry like "OmsClientTest (new)" could never match a test, and the task would use up its attempts. The planner's instructions say the same. Recorded as A-27.

### Disk
- C: filled up during the builds. The cause is McAfee's web protection service, which writes a diagnostic trace to its own log folder. It keeps a rolling set of about 114 files (14.5 GB), so it does not grow past that. McAfee's self-protection refuses to delete them, even to an administrator. That is left to you, and I did not try to get around it.
- From now on, Maven and the tests put their temp files on D: (set per command only), and new eval workspaces go to D: too, with your permission.

### Wave C seam
- Before the three screen packages start, the lead added the shared seam:
  - `UiCopilot`: the process's one Copilot engine, made at the first agent step;
  - `UiRunners`: one stage runner per repo;
  - `ScreenAskBroker`;
  - the screens' permission broker and run events, which WP34 completes.

### The third full 1b eval run
- **Phase 1 was built cleanly:** P1-T1 (contract-test setup, no AI trailer) and P1-T2 to P1-T4, each with its trailers. P1-T3, where the second run failed, passed. The WP41 fixes work with real agents.
- A builder raised a real question for the API designer (GQ-011): the contract gives the 404 no body, but the standards ask for RFC 9457 problem details. It built an empty 404 meanwhile, as the contract says. The question was non-blocking.
- **This found a product gap (fixed, A-28, lead's call, for review):**
  - At stage 9, the jar's first answer was the human step `export-questions`, so the reviewer model stopped, as it should.
  - The eval then ran `state advance`, and the jar let stage 9 pass with no review at all: its exit check asked only for no open blocking finding.
  - Now stage 9's exit check also needs at least one reviewer round. Going on without a review needs `state skip 9 --reason` or `--override`, and both are recorded.
- **The eval script now does the `export-questions` step for the developer.** It exports, nobody answers, and it runs that model stage once more. After every model run it asks the jar once, and needs `done` before it advances.
- Cost of the run: plan, build P1 and review P1, 3 premium requests.

### Interruptions
- The Claude Code process restarted twice tonight. Each restart stopped the five wave C builders, before they had changed anything. They were resumed from their saved transcripts, so no work was lost.

### Plain English for instructions to the models (D-067, A-29)
- **You asked** to enforce 80% "aviation English", mainly for the instructions given to the LLM. I read it as ASD-STE100, Simplified Technical English.
- **The rules are our own**, after STE's published principles, because the ASD dictionary of approved words is copyrighted:
  - an instruction has at most 20 words, and any other sentence at most 25;
  - an instruction is in the active voice and gives one action;
  - a paragraph has at most 6 sentences;
  - no word from our own list of words with a plainer form.
- **Score:** the share of sentences that pass every rule. Each file needs at least 80%.
- **Where it is enforced:**
  - `lint-kit` gains the rule `writing`: every Markdown file under `skills/` and `agents/`, and a team kit's `instructions/`. So the platform plugin is checked on every build, and a team kit at `setup` and `update`.
  - A build test holds the brief templates and `platform/instructions` to the same minimum.
  - `aisdlc lint-writing <files>` lists each failing sentence, for authors. Agents cannot run it.
- **Measured before enforcing:** plugin 88.9%, brief templates 90.5%, instruction files 94.9%. Every file was already at 80% or more (the lowest, `check-contract`, at 80.0%), so no prompt was rewritten and the grilling eval results still hold.
- Lint module: 88 tests.
- An accident while recording it: a PowerShell write emptied `slice-1b-spec.md` for a moment. It was restored from git at once, and my two edits made again. Nothing was lost.

### Slice 1c: wave C
| WP | What | Tests |
|---|---|--- |
| seam | `UiCopilot` (the one engine, made at the first agent step), `UiRunners` (a runner per repo), the screens' ask broker, permission broker and run events | UI module |
| WP36 | Review pages (block comments, Send back, Raise as a question) and the usage page | 20 new; UI 114 |
| WP35 | Q&A, decisions, progress, PR panel | 78 new |
| WP37 | Setup and update for the UI, four doctor checks, probe check 9, `aisdlc-ui --probe` and `--check-loader-path`, the dist | install 122, probe 155, dist 12 |
| WP34 | Features list, timeline, live run panel, approvals, terminal sessions | 35 new; UI 129 |
| WP38 | The SDK route for evals (`sdk-run`, eval brokers), parity, `grade-build` accepting `AI-Model-Reported`, eval scripts | evals 155 |

- **Reviewed before merging:** each package touched only its own files. No `th:utext`, no `innerHTML` and no inline script. `live.js` and `review.js` write text only through `textContent`, and build their one link from a server-rendered base.
- **L14 is settled:** the real UI jar honours `-Dloader.path`, so the fallback in 14.2 is not needed.
- **Fixed by the lead:**
  - An accept in the UI was recorded as "developer, in chat". It now says "developer, in the UI", as typed answers already did.
  - The cherry-picks interleaved two packages' CSS blocks; they were rebuilt whole.
- **Follow-ups closed with no change (lead's calls, for review):**
  - WP34 suggested the runners honour `watch.copilotHome`. They should not: the UI's own Copilot child writes its session logs where its environment says, which is what the runners read. The repo setting is for terminal sessions elsewhere.
  - WP34 suggested a `StartService` overload taking the quick description as text. Not done: the UI writes the same `quick-description.txt` the CLI's start skill writes, so both front ends leave the same files, which the parity test compares.
- **Still open (noted in B-14):** stop options reach the screen as the engine's option strings, and the timeline turns the known ones into buttons. Structured options from the engine would be sturdier.
- The full PowerShell guard suite was green after WP28 and WP41: 698 of 698 cases (24.7 minutes).
- Two builders kept re-sending their final report while their harness counted a background task they no longer had. Both were stopped after merging.

### The full 1b eval is green
- **Build eval GREEN: 11 of 11 checks**, 3 of 3 phases graded:
  - branches plan to p3, stacked and pushed;
  - 9 tasks, all ticked;
  - 8 commits with exactly the six trailers, and the setup commit with none;
  - 4 audit reports and 4 PR records with their files;
  - the final forced precheck: green, 44 tests, 3 contract calls, 0 violations;
  - the effective contract holds C1 and C5 and leaves C2 to C4 alone;
  - only the design-side patches merged (D-001, D-005);
  - the last PR lists all 5 deviations with side and owner;
  - no stop, no failed run, the feature complete.
- **Cost:** 9 premium requests (7 stage runs, plus 2 reruns after an export), about 4.4 million input tokens, 45 minutes of model time.
- **The reviewer reviewed every phase:** P1 2 rounds (1 blocking finding, fixed), P2 1 round (none), P3 2 rounds (1 blocking finding, fixed).
- **Two real questions for the API designer were raised, exported and left open (non-blocking), as a developer would:**
  - GQ-011, from a builder: the contract's 404 has no body, but the standards ask for RFC 9457 problem details.
  - GQ-012, from the reviewer: the contract has no 400 response, but an order ID over 12 characters must be refused with 400. This is the reviewer's contract-request check from yesterday's instruction fix, working.
- **Both raised questions went through the new `export-questions` step** (A-28): the script exported, and the stage ran again (44 and 64 seconds).
- Slice 1b's done-when for the build eval is met.

### Full build after wave C
- `mvn -B -o verify` on main (with the WP42 kit): **24 modules, 3,081 tests, 0 failures, 0 errors, 0 skipped**, in 45 minutes. The engine alone takes 21 minutes (git calls in its tests).
- WP42 (the laptop UI run kit) is merged, after an audit of the driver: HTTP only to `127.0.0.1` with the proxy off, read-only jar calls apart from the final `precheck --force`, and only its own process stopped. Its notes are B-17.

### The first real SDK run found a blocker, now fixed (B-18)
- **The parity smoke** (sample 1, 1 run per route, 2 premium requests) passed on the CLI route: recall 93.8% (15 of 16). **The SDK route could not start a session:** CLI 1.0.96 answered "Custom agent 'aisdlc:griller' not found".
- **Why it was not caught before:** the spike never ran this path in isolation. In check 4b the plain name failed and the qualified name was not retried; in 9a the plugin was also installed user-wide. WP37's `--probe` and every UI test use the fake engine.
- **Probed on the laptop**, with no prompt and so no premium request, six ways: an agent named in the session's options is looked up before the session's plugin folders load. With the folders and no agent, the session lists `aisdlc:griller`, and `selectAgent` then works.
- **Fixed in the 1.0.34 adapter:** with plugin folders, the agent is selected right after the session opens or resumes, then checked as before; a failed select is `AGENT_NOT_FOUND`, never the default agent. A new live test opens a real session on a temporary plugin folder and passes.
- **The 2.0.12 route needed nothing:** its bundled engine (1.0.125, protocol 4) loads the agent from the folders at creation (probed the same way).
- This was the blocker for the laptop UI run and for `doctor --probe` check 9 on the VDI. Both go through the same adapter.

### Parity smoke, then the laptop UI run: what the first real runs taught
- **Parity smoke** (sample 1, one run per route), after B-18: the SDK route found 16 of 16 issues in one session (68 seconds), the CLI route 13 of 16. It still failed:
  - on the margin between routes, which one run per route cannot settle;
  - on a shape rule that could only ever fail the SDK route. It is now report-only (B-19).
- **L4 is settled (B-19):** one batch grilling session through the SDK costs one premium request; the CLI's own session log says so. The usage figures had summed every model call's multiplier (8 for that session); now only calls the user started count.
- **The laptop UI run's driver needed two fixes from its first real runs**, neither of them a product bug:
  - Start answered 302 (Spring's redirect) and the driver expected 303;
  - at stage 4 the exit check rightly refused Next while blocking questions for the BA and the API designer were open. The driver now records their replies with **Answer for** on the Q&A screen, with the recommended answer and a stand-in name, as the CLI eval's fixtures do.
- The second attempt got through stages 0 to 3 and four grilling rounds through the screens: the features list, the timeline's ingest and pin fields, Run, the live panel's approvals, the Q&A screen's Accept and Export.

### The parity gate (section 17 item 2): failed narrowly, the UI's route scoring higher
- Run with the fixed jars, 8 premium requests, workspaces outside the project.
- **Sample 1, 3 runs per route:** CLI mean recall 87.5%, at most 1 question matching neither per run; SDK 97.9%, none. Both meet D-063's pass mark. **Margin 10.4 points: FAIL** (limit 10). Shape: all 6 runs pass. Each SDK session cost 1 premium request.
- **Sample 2, 1 run per route:** CLI 78.6% (11 of 14): **FAIL** on its own pass mark; SDK 85.7%; margin 7.1, shape pass.
- **Reading:** both failures come from the CLI route scoring lower than the UI's SDK route. The SDK route runs the griller as the selected agent; the CLI route runs it as a subagent of a `-p` session. Parity exists to catch the UI route doing worse, and it does not. Sample 2's single CLI run under 80% is the kind of noise D-063 averages over 3 runs for.
- **Not changed:** the gate stays as defined. Open question **Q-043** asks you whether the margin should be one-sided and sample 2 averaged over 3 runs (recommended: yes to both).

### Full build after WP40, B-18 and B-19
- `mvn -B -o verify` on main: **24 modules, 3,091 tests, 0 failures, 0 errors, 0 skipped**, in 40 minutes (while the UI run was running).

### The laptop UI run (section 17 item 1): 4 of 5 phases through the screens, then the account's quota ran out
- **Workspace** outside the project (sandbox setup with `-NoFeature`), run by `Invoke-UiRun.ps1` through the UI only: 29 agent sessions in 72 minutes, **29 premium requests** (1 per session, as B-19 says).
- **What it did through the screens:**
  - stage 0 to 3: Start on the features list, Run, ingest and pin through the path fields, Next;
  - stage 4: four grilling rounds (24 questions): developer questions accepted on the Q&A screen, the BA's and API designer's exported, then answered for them;
  - stage 5: clarifications, with **one review comment sent back** and revised;
  - stage 6: the plan (5 phases), with **one review comment sent back** and revised;
  - stage 7: the plan PR recorded (101);
  - stages 8 to 10 for **phases 1 to 4**: building, reviewing (findings recorded and fixed), and PRs 102 to 105 recorded.
- **Stopped in phase 5, task P5-T2:** "You have exceeded your monthly quota". The product showed it as an engine problem and stopped the run cleanly; nothing was lost. After the quota resets, **Resume** on the timeline finishes the run.
- **Laptop checks collected** (`out\ui-run.md`):
  - **L1:** the CLI child runs `copilot.exe --server --no-auto-update --log-level info --stdio`; the top bar showed CLI 1.0.96, protocol 3, signed in.
  - **L2:** every session ran a qualified `aisdlc:` agent (griller, planner, builder, reviewer), which is B-18 working.
  - **L4:** usage names `claude-sonnet-5.5`; 14 builder commits carry `AI-Model-Reported`; 1 premium request per session.
  - **L5 (part):** the agents loaded with their prefix; a clash cannot be seen on the laptop.
  - **L6 (part):** all 420 permission requests reached the screen; none was approved by the UI itself.
  - **L7:** the requests' shown fields are recorded.
  - **L9 (part):** `events.jsonl` exists for all 29 sessions.
  - **L11:** 782 `hook.start` lines in the UI sessions: the repo's guard runs there too.
  - **For you, by hand:** L3 (instructions marker), L6's deny case, L8 (streaming), L9's `aisdlc watch`, L10 (cold resume), L13 (Edge).
- **Grading:** 1 of 11 checks green, because the run did not finish. Two checks (`effective-contract`, `patches`) can never pass on a real grilling: their key holds the CLI eval's fixture answers (Q-045).
- **Found, for your decision (Q-044):** 420 approvals in 29 sessions is a lot. 220 were reads inside the repo, which the CLI allows without asking.

### The adversarial review (two Fable reviewers) and its fixes
- **How:** two reviewers on the Fable model, read-only, each with a scope:
  - **A:** the control: engine, guards, git and PRs, questions, contract, plan, install, lint and the agents' instructions;
  - **B:** the UI, the runner, the SDK adapters, delivery and evals.
  - Both read `design.md`, `decisions.md` and the three specs with their agreements. They proved findings with probes against the built jars, in folders outside the repo, and changed nothing in the project.
  - Their briefs and their condensed reports are kept outside the repo.
- **Reviewer A:** 25 findings (18 major, 7 minor), plus smaller points. Most serious:
  - the guard missed an `aisdlc` command that was not the first word (`$r = aisdlc state advance` went through);
  - another feature's `state advance` switched the guards off for a running agent step;
  - an agent could edit `.aisdlc/config.yaml` and make the precheck run any command;
  - `.mvn/maven.config` could switch tests off;
  - a hand-made tick in `plan.md` skipped a task;
  - a title in quotes made a task impossible to commit on Windows;
  - a team kit's plugin name could point setup at a folder outside its own and delete it.
- **Reviewer B:** 16 findings (2 blockers, 7 major, 7 minor):
  - **blocker:** "Allow for the rest of this run: all `aisdlc test` calls" also covered `aisdlc test` followed by a second line, `$( )`, or another program named aisdlc. **Fixed by the lead** (B-20).
  - **blocker:** a UI agent step that outlived its lease ran with the guards off;
  - `aisdlc update` cannot replace the jar it runs from on Windows;
  - the eval allow list could be fooled the same way as the first blocker;
  - parity could pass on fewer runs than asked.
- **Fixing:** six fix builders in parallel worktrees, each owning disjoint modules:
  - FP1: the guards (both forms, with new test vectors);
  - FP2: the engine, questions, plan, core and the agents' instructions;
  - FP3: the runner, the UI and the SDK adapters;
  - FP4: build, git/PRs and the contract;
  - FP5: install, lint and the probe;
  - FP6: the evals.
  - Each finding gets a failing test first, then the smallest fix. A builder that disagrees with a finding says why, with evidence.
- **Left for your decision:** Q-046 (the grill grader's matching rule).

### The review's fixes, merged (2026-12-14, afternoon)
- **All six fix builders finished and are merged on main**, each checked to stay inside its own modules, then cherry-picked so the history stays linear:
  - FP6 evals, FP5 install, lint and probe, FP3 runner, UI and adapters, FP4 build, contract and git, FP1 guards, FP2 engine, questions and plan.
  - Every hostile case was first proven by a test that failed on the old code. Agreements: A-30 to A-33 (1b spec) and B-21 to B-24 (1c spec). Lead's calls: D-068.
- **Not fixed, on purpose or out of reach (in the agreements):**
  - the builder and the reviewer keep the flag forms for findings and questions (a file form would need write access the read-only reviewer must not have); the guard now cuts commands only outside quoted text;
  - text matching cannot see a command built in a variable and run with `iex`, nor every way to move a branch (`git branch -f`, `update-ref`); the jar's own branch and HEAD check (A-33) is the real defence (DD-15);
  - a question parked in the UI still expires after `steps.leaseMinutes`; a denied MCP call may be reported twice.
- **Follow-ups the lead made after the merges:**
  - probe check 9 writes the key the UI reads, `ui.runtime.pluginFolders` (FP5 and FP3 had named it differently);
  - the griller's example patch broke the outside-locations rule; fixed, and the griller asks for the finest location (`3820542`);
  - quick mode's patch review got the same `location-too-broad` rule and diff as full mode; `questions add --from` deletes its file, so it never reaches the documents commit;
  - `setup` and `update` refresh the PowerShell guard's stable copy.
- **Checked live, no prompt, no credits:** the 1.0.34 adapter's sessions with the fail-closed agent check, on the pinned CLI 1.0.96: green.
- **Found on the way:**
  - **The laptop's `copilot` on the PATH updated itself to 1.0.125** on 2026-12-12. A pinned copy of 1.0.96 is what the evals and live tests use. Against 1.0.125 the 1.0.34 adapter refuses with PROTOCOL and points to `doctor --probe`, as designed (B-24).
  - **A fresh Windows clone failed the build:** Git for Windows checks out CRLF (`core.autocrlf=true`), and one contract test edited the text by lines. Fixed. Since the code reaches the VDI once, the final build runs on such a clone.
  - **The terminal-runs table showed zero tokens:** CLI 1.0.96 nests a usage record's figures under `data.usage`. Fixed with B-21.
  - My own `mvn install` while builders ran rewrote jars in the shared Maven repository and broke two builders' cross-checks once. They re-ran green; no installs while builders run.

### Why the Copilot credits ran out, and AI credits on the usage page (the user's question)
- **Copilot bills AI credits since 2026-06-01**, by tokens (one credit is USD 0.01). The laptop's Pro plan has 1,500 a month; a Business seat 1,900.
- **The CLI's own logs account for all 1,500:** the UI run 439 (29 sessions, 248 model calls), five full build evals 518, fourteen grilling evals 207, five parity runs 206, the spikes 129. By token type: cache writes about 54%, output 32%, cache reads 13%, fresh input under 1%.
- **The UI run's 439 is exact for the work done** (each call's own record adds up to the session totals; the call the quota refused was not billed), but the run stopped early in phase 5 of 5, so a whole feature costs more.
- **B-21:** the runner, the usage page and the evals now record AI credits beside premium requests. D-069; Q-047 asks what budget a seat needs.

### The usage guide
- `framework/docs/usage-guide.md`: for developers first, with sections for team leads (a rollout playbook with no dates), BAs and API designers, and kit authors. Commands, flags, messages and screen names were checked against the code; `lint-writing` scores it 100%.
- Left out because the code does not show it yet: describing an ingested image, fixing a phase after PR comments from the UI (terminal only), `update --version`.
- Where the sources disagree (for a later tidy-up): `design.md` gives the strong tier `claude-opus-5.5`, `platform.yaml` uses `claude-sonnet-5.5` for both tiers (the laptop has no Opus); `design.md` 4.5 says `start` writes permission rules, D-059 says it does not; probe check 9 runs (code and 1c), while the 1b spec says it only prints.

### Final checks
- **Full build** (`mvn -B -o clean verify`) on a fresh clone of main, checked out with Git for Windows defaults (CRLF), as the VDI will get it: **25 modules, 3,440 tests, 0 failures, 0 errors, 0 skipped**, in 35 minutes. An earlier run on such a clone, before the last two merges, gave 3,243 tests, 0 failures.
- **PowerShell guard suite** (`Test-Guard.ps1`, pwsh 7) on the final guards: **856 of 856** cases passed.
- **Live SDK check** (`-Psdk`, no prompt) on the pinned CLI 1.0.96: green.
- Nothing was pushed. The review reports stay outside the repo.

### Slice 2: the spec, then step 1 (inputs and the two requirement tracks)
- **The spec:** `framework/docs/slice-2-spec.md`, in the 1c spec's form: work packages WP43 to WP66, open points O-96 to O-117, all decided by the lead (spec section 18). Before writing it, the lead checked the design's claims against the code; seven disagreed, and design section 14 was corrected in each case (spec section 19, design T-36). D-079 records the spec and its five design-changing calls.
- **Built and committed, in order:**
  - WP43 foundation: paths, user-home folders, the state's `inputs` and grilling tracks, configuration keys for all six steps; `knowledge.*` not settable by a repo.
  - WP48 guards for all six steps at once (C-1): `notes.md` and `inputs/` jar-owned; the reads per role; the retro role; `knowledge waive` and `needs done` human-only. 80 new vectors.
  - WP44 readers and input sources: `.md`, `.txt`, `.html`, `.xlsx`, `.pptx` to the design's chunking; `InputService`; the design's manifest unchanged byte for byte.
  - WP45, WP46, WP47, WP49: `input add|remove|list|done`, `note add --from|withdraw|list`; stage 1 "Gather inputs" ended by `input done`; `notes.md` and `inputs/` watched as locked documents (T-35); late inputs raise a developer question; the technical griller run beside the functional one; TRs in the record and in `check plan`; quick mode's technical run; the `tech-lead` answerer; the platform text.
  - WP50 UI: the Inputs screen (`/r/{repo}/f/{feature}/inputs`: the design, each extra source and each note; add a file or folder, a URL or a note; remove; withdraw; every action confirmed on the server and refused while a step runs); the timeline's stage 1 box "Gather inputs" with the inputs so far and **Inputs complete**; the badge "no design mapping table" at stage 3; each grilling round's tracks; the Q&A track filter (plain links), each question's track and notes, and `tech-lead` in **Answer for**; the UI run script presses **Inputs complete**. The first UI builder was cut off by the power loss; a second one kept its work and finished it.
  - WP51 tests and the last fixes (this step's last commit): `NoNewInputTest` (a feature with no new input renders the 1c briefs byte for byte, apart from the `tech-lead` line); the slice 2 story; `input done` in the older stories and the CLI's command list; TR items anchored by their ID on the review page (`DocBlocks`); `gather-inputs` in the engine's list of human actions.
- **Decisions for review** (the lead's calls; the user asked for the quickest useful option at each):
  - O-96 to O-117 (spec section 18) and C-1 to C-4 (spec section 20).
  - Two tests from slice 1b and 1c used `notes.md` as an example of an ordinary file (the locks test and a permission test). Since `notes.md` is now jar-owned and watched, they use `working-notes.md`, as the seven guard vectors did (C-1); their expectations are unchanged.
  - The UI builder's calls: **Add a file or folder** answers 200 with its report (what was added, what was skipped and why) instead of redirecting, as the Q&A import does, because the report does not fit in a result code; a relative path typed in the UI is read from the repo root, not the UI process's folder (also for the timeline's ingest and pin fields); pressing **Inputs complete** twice gives the result `inputs-unchanged`, not an error; the design path field is no longer required; an unknown track filter shows all questions.
  - The slice 2 story (`EndToEndSlice2Test`) runs stages 0 to 6: a note, an extra technical document, a functional and a technical run, a `tech-lead` question answered outside, TRs traced to the note and the document, and a plan that must cover TR-01 while TR-02 (`Repo: util-x`) is not this plan's. Stages 7 to 11 are unchanged by step 1 and stay covered by the 1b story.
- **Found on the way:**
  - **The cache lifetime fields (T-26), from the laptop's own session logs, no model call:** CLI 1.0.96 writes `cacheTtlSeconds` (always 300) and `cacheExpiresAt` in every `session.usage_record` event, under `data.usage` (114 of 114 sessions with usage); it never writes `cachePolicyTtlSeconds`. CLI 1.0.112 writes all three. Whether the SDK's own `assistant.usage` events carry them is a model check, deferred (item 10 below).
  - **Tests wrote the real user's `repos.json`** (from slice 1c): three `SmokeTest` cases ran `aisdlc start` with a test platform home but no test user home, so `%LOCALAPPDATA%\aisdlc\repos.json` gathered 30 temp repos over the builds. Fixed in its own commit: the test sets `AISDLC_USER_HOME` to its own folder and checks the file lands there. The 30 entries were removed from the real file (a backup beside it, `repos.json.bak-2026-12-14`); the 14 eval workspaces stay listed.
  - **The user saw the UI for the first time** and judged it not enterprise grade; the HTML mock-ups promised on 2026-12-12 were never made. The user runs the UX redesign in a separate session; this build keeps UI changes functional and minimal (decisions.md, slice 2 build log).
- **Tests at the end of step 1:** the full build (`mvn -B -o clean verify`, all 24 reactor modules) ran **3,639 tests, 0 failures, 0 errors, 0 skipped** (the slice's baseline was 3,440). The PowerShell guard suite (`Test-Guard.ps1`, pwsh 7) passed **936 of 936** cases (856 before slice 2, plus 80).
- **Interruption:** the laptop's battery ran out during the step 1 test run (sleep at 20:07, an unclean shutdown after 20:26, back at 22:11). The test runs and the UI builder stopped. The builder's unfinished work stayed in its worktree, and a second builder finished it.
- **Deferred model checks** (spec 13.3; they wait for the credits, 2027-01-01):
  1. the technical track's evals on both samples, scored apart, and the baseline without the `Questions` sections;
  2. the functional track's evals again after slice 2, to show D-063's figures hold;
  3. the parity gate with the technical run on both routes;
  4. a quick-mode feature with a note: the quick technical run, then the plan;
  5. the planner's `Uses` with reasons; the builder following `Must`; the reviewer recording a `Must` breach;
  6. the retro agent on a feature with signals;
  7. the full build eval with `-WithKnowledge`;
  8. the laptop UI run with the Inputs and Retro screens;
  9. `doctor --probe` check 9 with `--allow-model-calls`;
  10. whether SDK 1.0.34's `assistant.usage` events carry `cacheTtlSeconds`, `cachePolicyTtlSeconds` and `cacheExpiresAt` on CLI 1.0.96 (the session log does).

### Slice 2, step 2: the context measures (DD-31)
- **Built:**
  - **Brief sizes.** Every agent step's `step.issued` record carries `briefChars` and `briefLines` (the brief file as the agent reads it). A brief over `briefs.maxChars` (60,000) adds one line to the step's message ("The brief is N characters, over briefs.maxChars M.") and a history event `brief.large`. Nothing refuses.
  - **The measures** (`aisdlc report --measures`) gain `briefs` per stage (`runs`, `totalChars`, `maxChars`) and `usage` per stage from the UI's usage lines (input, output, cache read and cache write tokens; AI credits when a line has them).
  - **The usage line keeps the cache's lifetime** (`cacheTtlSeconds`, `cachePolicyTtlSeconds`, `cacheExpiresAt`) when an event reports it; lines without them are written exactly as before.
  - **`lint-kit` warns `instructions-budget`** for an instruction file over 150 lines (the platform's two are 47 and 28).
  - **The usage page** gains a "Brief sizes" table per stage (briefs, characters in all, the largest, how many were over the limit). It already showed cache read and write tokens per step (1c, B-21).
- **Decisions for review** (the lead's calls):
  - The sizes go into the `step.issued` history record only, not also into the open step's engine data as spec section 7 says: the history is what the measures and the UI read, and the open step's data is gone when the step ends.
  - A brief's line count is the editor's count: a final line end does not start another line.
  - The measures' two blocks are keyed by stage number, in stage order, and are always present (empty when there is nothing). The report module reads `usage.jsonl` as plain JSON, because it cannot depend on the runner.
  - The usage recorder reads the cache lifetime at the event's top level or under `usage`, and keeps the last values a session reported.
  - `instructions-budget` checks the files under a kit's `instructions/` folder (a team kit's and the platform's) and only warns. It is not in `LintCodes.ALL` (the failure codes); a new list, `LintCodes.WARNINGS`, holds it.
  - The usage page's new table is plain, in today's style (the user's UI redesign runs in its own session).
- **Step 3 started early.** Three of step 3's packages (the samples and template, the eval material, the knowledge module and its lint) were built in their own worktrees while step 2 finished. Nothing of step 3 reaches `main` before step 2 is committed with the full suite green.
- **Tests at the end of step 2:** the full build on the step's branch (`mvn -B -o clean verify`) ran **3,646 tests, 0 failures, 0 errors, 1 skipped**. The skipped one is `RealDistTest`, which needs `aisdlc-dist/target/dist` and skips in a fresh tree, where the install module runs before the dist module; in the main checkout an earlier dist was present, so step 1 showed it run. The guards did not change in step 2, so the PowerShell suite was not run again (936 of 936 at step 1).
- **Deferred model checks:** unchanged; the list is in step 1's entry (items 1 to 10).

### Slice 2, step 3: the knowledge base (DD-28)
- **Built, in six packages:**
  - **WP53 and WP54, the module `aisdlc-knowledge` and its lint:** the microskill parser, the sources (the team kit's `knowledge/` folder and the configured knowledge-only repos), the catalogue (with `aisdlc-replaces`), the section cutter, `knowledge find`, and the four matchers (names and aliases, Maven artifacts, a task's operations, files and code, a diff). `lint-kit` lints a `knowledge/` folder: safety findings fail, structure and quality findings warn, and the new `--strict` makes every finding fail (C-6).
  - **WP56, setup, update and doctor:** `setup` and `update` clone or fetch each knowledge source at its newest release tag into the user home, lint it, and write the catalogue. A safety finding at a first clone leaves the source out; at an update the source stays on its old tag. `update` names the open features a changed skill affects. `doctor` reports the catalogue and each source, and never fails. A source may only come from the team kit's own Azure DevOps organisation, or a local path (C-5).
  - **WP55, knowledge in the engine:** the four layers of design section 14.4.4 (feature matches before the first grilling round and before the planner; task matches; the gap check on each task's green commit; the review against each `Must` rule); the commands `knowledge find|show|list|matches` and the human-only `knowledge waive` (feature, task or rule); the skills' `Questions` in the technical run's brief; the planner's `Uses` key and `check plan`'s three knowledge warnings; the build, review and fix briefs; `review record --rule`; the knowledge lines in the kit-commit text, the audit report (section 11) and the PR description; the agents' text (griller, planner, both builders, reviewer, `drive.md`).
  - **WP57, the samples, the template and the guide:** five sample microskills in `platform/samples/team-kit/knowledge/` (carrier gateway, token service, timeouts, endpoint security, parallel calls), the microskill template, and section 13 of the usage guide, "Write a microskill". All score 100% on the plain-English check.
  - **WP59, the eval material:** a technical answer key and seeded inputs for both grill samples (sample 2 held out), the grader's technical block beside the functional one (unchanged byte for byte), and the `-TechnicalSeeds`, `-WithKnowledge` switches of the grill and build evals. No eval was run.
  - **WP58, the UI (minimal):** **Waive** on three screens, through one confirmed route (`POST /r/{repo}/f/{feature}/knowledge/waive`, which calls the human-only `knowledgeWaive`): on the clarifications record, each matched skill beside its `## Knowledge applied` line (how it matched, its source, any version drift), with **Waive** for the feature; on the plan, each task's skills and where each came from, with **Waive for this task**, and `check plan`'s warnings; on Progress, each phase's skills, gaps and waivers, the "changed since the build" mark, and each open finding that cites a `Must` rule, with **Waive this rule**. The timeline shows the badge "new knowledge since the clarifications" and, after **Next**, the exit checks' warnings. A feature without knowledge shows none of it. Plain sections, lists and forms in today's style; no stylesheet or script changed.
- **Committed on `main`, in this order:** WP53 and WP54; WP57; WP59; WP56; C-5 and C-6; WP55; the samples test, which now reads the platform's folder only (the copy WP57 left in the lint module's test resources is gone); C-7; WP58; and this entry.
- **Decisions for review** (the lead's calls; the details are in spec section 20, C-5 to C-7):
  - **Where a knowledge source may come from (C-5).** The configuration has no `network.ado.organisation` key, which the spec first named. A source must be an Azure DevOps URL of the team kit's own organisation, or a local path. Everything else is refused for that source, with a warning.
  - **Knowledge lint (C-6):** `## References` is optional; a skill left out for its structure keeps its ID, so a team kit cannot take over a broken shared skill; the everyday-word list for `knowledge-alias` has about 70 generic nouns.
  - **Knowledge in the engine (C-7):** the gap check runs on the task's green commit; stage-exit warnings never need an override; the three kinds of waiver; matched skills count as technical sources in grilling.
  - **A breach of a `Must` rule blocks** (the reviewer agent says so), so the fix path carries the skill until the developer waives the rule. This follows D-073 and T-10 ("breaches cost fix rounds unless waived"). The gap check only warns.
  - **The samples (WP57):** the token service is an integration skill and timeouts a practice skill; the aliases were chosen so that only the carrier gateway matches the sample design by name (the token service and timeouts come through `aisdlc-requires`, endpoint security through operations and files, parallel calls by the planner's choice). Some API names in the token-service example could not be checked offline (`OAuth2ClientHttpRequestInterceptor.setClientRegistrationIdResolver`, `AuthorizedClientServiceOAuth2AuthorizedClientManager`), nor `StructuredTaskScope`'s preview status in Java 25. The Spring Boot 4.0.7, Spring Framework 7.0.8 and Spring Security 7.0.6 names were checked offline.
  - **The eval material (WP59):** the technical key is a separate file with its own IDs (T, A); no credit crosses tracks; the grill eval's kit is a git repo beside the workspace; check 5 (TRs against the dependency map) has no seed, since the grill eval has no POM.
  - **Setup and update (WP56):** a "first setup" is a clone this run made; the newest tag is always checked out (tags can move); no file records each source's outcome (`doctor` works it out from the configuration, the clones, git and the catalogue).
  - **The knowledge UI (WP58):** one waive route with its own page for the confirmation and for a refusal (the typed reason is kept, ready to send again); an unknown return page goes to Progress, so no redirect address comes from the form; the pages show knowledge only when the feature's state has some, even if a catalogue exists; **Next**'s warnings are read from the last `state.advance` history entry, since warning text cannot go in a redirect address; a finding that names no task waives the rule for the whole feature. The UI repeats three small pieces of engine logic that are not public (the rule pattern of a finding, the per-task `knowledge matches` loop, and **Next**'s warnings).
- **For the user's review: the held-out sample's T6 cannot be raised through knowledge.** Checked with the matcher, no model: sample 1's carrier gateway matches by name, and the token service and timeouts follow by `aisdlc-requires`, as its key expects; sample 2's "token service" matches by alias, as its key expects. But sample 2's T6 (a customer may read only their own returns) is keyed as resting only on `security.endpoint-auth`, a practice skill. Layer 1 matches a feature by names, aliases and artifacts only; practice skills match per task, after the plan. None of the skill's aliases is in sample 2's design or seeds, so its `Questions` never reach the technical run. The key's own tests pin T6 as resting only on a skill, so the lead left it as it is. Options: (a) drop T6 from the held-out key; (b) anchor it on a note or the platform guide, and mark it not knowledge-only; (c) a design change: a practice skill with `aisdlc-when-operations: any` also matches at layer 1 when the feature has contract operations, so its `Questions` reach the technical run (more questions per feature, and a risk of false alarms). No eval can run before the credits return, so nothing is lost by deciding later.
- **Tests at the end of step 3:** the full build on the step's branch (`mvn -B -o clean verify`, all 25 reactor modules) ran **3,872 tests, 0 failures, 0 errors, 1 skipped** (`RealDistTest`, as in step 2). The guards did not change in step 3, so the PowerShell suite was not run again (936 of 936 at step 1).
- **Interruption:** the account's five-hour usage limit stopped the three running builders (the knowledge UI, the retro, and the dependency map in the workflow) during the night. Each was resumed at 03:16, after the limit reset at 03:10, from its saved work.
- **Deferred model checks:** unchanged; the list is in step 1's entry (items 1 to 10). Items 5 and 7 cover this step (the planner's `Uses`, the builder following `Must`, the reviewer recording a breach; the build eval with `-WithKnowledge`).

### Slice 2, step 4: the internal dependency map (DD-29)
- **Built, in three packages:**
  - **WP60, the module `aisdlc-deps`:** from the service's POM, Maven's dependency tree under the internal groupId prefixes (`deps.internalGroups`), each internal artifact's parent chain and imported BOMs, and each internal library's API: the sources jar unpacked into the user home's cache, or the public classes and method signatures from the binary jar (`javap -public`). The short map is `.aisdlc/local/deps.md` (with `deps.json` for the jar); its header holds the POM's SHA-256. Commands: `deps map`, `deps show`, and `deps find <text|class>` (file-and-line hits in the cache, never whole files). A map that cannot be built is still written, with what is missing.
  - **WP61, `doctor --probe` check 19:** with `deps.internalGroups` and a service POM, it asks the mirror for one internal POM, looks for one internal library's sources jar, and checks that `javap` is in the JDK Maven runs on. It writes `deps.api: sources` or `signatures` to `platform.local.yaml`. Its evidence holds counts and fixed phrases only: no coordinates, hosts or user names.
  - **WP62, the map in the workflow:** the map is built as a mechanical step at the end of stage 1 (after `input done`) and before quick mode's plan, and rebuilt before a feature match when the POM changed. Skills match against the map's artifacts (with their major versions) and the service's POM. The technical run's brief names the map and the two read commands, for the griller's check 5. `status` and the timeline say "dependency map not built". The `/aisdlc:deps` skill builds and summarises the map. A failure records `deps.failed` as infrastructure and warns; the workflow goes on.
- **Both paths are built; the VDI picks (design section 9, item 19).** The laptop cannot tell whether the VDI's mirror serves internal POMs and sources jars, or whether its JDK has `javap`. Both the sources path and the signatures path are built and tested, and check 19 writes which one works on the machine it runs on. With no internal POM on the mirror, check 19 fails with its reason and the map lists what is missing; the workflow goes on.
- **Committed on `main`, in this order:** WP60 and WP61; WP62; and this entry (with spec section 20, C-8).
- **Decisions for review** (the lead's calls on the builders' choices; the details are in spec section 20, C-8):
  - A release POM or jar already in the local Maven repository is read in place; SNAPSHOTs are always fetched; check 19 always asks the mirror.
  - The map is due again when the POM or `deps.internalGroups` changes; a failed map from the current POM is not built again, so a broken mirror costs one Maven run per POM change, not one per step.
  - A failed map is not used for matching; matching falls back to the POM alone (design 14.5). A partial map is used.
  - The technical brief's line about the map is built from counts only, so no library text (README lines, sources) reaches a model through the brief. Agents read the library text only through `deps show` and `deps find`, which mark it as library text, not instructions.
  - The timeline's badge sits under the title (the map belongs to stage 1 in full mode, and to stage 6 in quick mode), and shows "not built" only; `status` also says "partial".
  - The Maven location rules are copied from `aisdlc-docs`, whose class is not public; a bare `mvn.cmd` on the PATH is found when the repo has no wrapper.
  - Unpacking is fenced: zip slip, Windows stream and device names, and control characters are refused, and the cache has size limits.
- **Tests at the end of step 4:** the full build on the step's branch (`mvn -B -o clean verify`, all 26 reactor modules) ran **3,955 tests, 0 failures, 0 errors, 1 skipped** (`RealDistTest`, as before). New: `aisdlc-deps` 53, check 19's 13, the workflow's 16. The guards did not change (C-1 had already allowed `deps show` and `deps find`), so the PowerShell suite was not run again (936 of 936 at step 1).
- **Deferred model checks:** unchanged (step 1's entry, items 1 to 10). Item 1's technical-track evals will exercise check 5 only in a workspace with a POM and `deps.internalGroups`; the grill eval has neither.
- **VDI-only (design section 9, item 19):** whether the mirror serves internal POMs and sources jars, and whether the JDK has `javap`. The hand-taken VDI notes give the internal groupId prefixes and the parent POM's coordinates; check 19 settles the rest.

### Slice 2, step 5: the retro (DD-32)
- **Built, in two packages:**
  - **WP63, the retro in the engine:** stage 12 is now **Retro**, and a feature completes at **13** (state schema 3; an old state at stage 12 reads as 13). `RetroEvidence` gathers the signals in code (knowledge gaps, waivers, reads of a skill the brief did not carry, empty searches, findings that cite a rule, fixes from review comments, version drift, the griller's flags) and the context (failed attempts, repeated findings). With no signal the stage is done and no model is called. With a new signal it runs the `aisdlc:retro` agent (brief `retro`), which writes `retro-suggestions.json`; `aisdlc retro suggest` checks it, adds each skill's source and owner, and writes `.aisdlc/local/retro/<feature>.md` and `.json`, with suggestions that rest only on the model's memory last and marked. `aisdlc retro` runs it again at any time after stage 12, and calls the model only on a new signal. The griller's flags (`knowledge-flags.json`) are read after each technical run. The measures count the retro's runs and suggestions; `status` has a retro line. Mode `understand` keeps its stages; its retro runs on request (`/aisdlc:retro`).
  - **WP64, the Retro screen:** `/r/{repo}/f/{feature}/retro` shows the evidence (signals, new ones marked, and context), each suggestion with its skill, source, owner, kind, evidence, proposed text (with a copy button) and confidence, memory-only ones last, and the runs so far. **Run again** is confirmed on the server; at stage 12 it is the timeline's **Run**, and on a complete feature an agent answer goes to the runner's existing resume path. The timeline has stage 12's row, linked to the screen; the screen menu has "Retro". The UI run script passes stage 12 and records its answer; it never presses **Run again**.
- **Committed on `main`, in this order:** WP63; the lead's merge fix below; WP64; and this entry (with spec section 20, C-9).
- **Decisions for review** (the lead's calls on the builders' choices; the details are in spec section 20, C-9):
  - `Stages.LAST` is now 12 (the retro), with a new `FINISH` (11); `COMPLETE` is 13. The UI already used these names, so only the timeline's tests and the end-to-end flows changed.
  - A run's signals count as seen only once the run is reported; an abandoned or expired run leaves them new. A run that records nothing ends as an invalid result, so every run leaves a record.
  - `retro suggest` refuses the whole file with every reason, rather than keeping the valid suggestions, so the agent fixes and resends it.
  - On a complete feature, `aisdlc retro` puts the guards back for the run and removes them after, as `aisdlc fix` does.
  - **Run again** on a complete feature hands the agent answer to the runner's resume path, so the history shows `step.issued` then `step.reissued`. No second runner path was added.
  - The build eval at stage 12 runs the evidence first, and the retro agent only when there is a new signal (one more premium request when it happens; the eval's README and cost lines say so).
  - A retro run after completion shows on the Usage page under stage 13, "complete". Left as it is.
- **Found on the way:**
  - The retro's drift evidence read the dependency map through the lenient reader step 4 removed; the lead switched it to the map's own reader when merging (`RetroEvidence` uses `DepsSteps.artifactCoordinates`, a built or partial map only).
  - `FrontEndParityTest` treated stage 12 as complete and passed only by accident; it now goes through stage 12 to 13 on both front ends.
- **Tests at the end of step 5:** the full build on the step's branch (`mvn -B -o clean verify`, all 26 reactor modules) ran **3,992 tests, 0 failures, 0 errors, 1 skipped** (`RealDistTest`, as before). New: `RetroTest` 15, `StateSchema3Test` 8, `RetroScreenTest` 10, and stage 12 in the end-to-end flows. The guards did not change (C-1 had built the `retro` role), so the PowerShell suite was not run again (936 of 936 at step 1).
- **Deferred model checks:** unchanged (step 1's entry). Item 6 (the retro agent on a feature with signals) and item 8 (the UI run with the Retro screen) cover this step.

### Slice 2, step 6: linked features (DD-30)
- **Built, in one package (WP65 and WP66 together):**
  - **`aisdlc start <feature> --linked-to <home repo path>#<home feature>`:** records the link in the state and builds the input source `linked-<home feature>` (kind `technical`) from the home feature: its TRs whose `Repo` names this repo, its active notes, and its knowledge applied. The home is only read; a test checks every file in it is unchanged.
  - **Plan keys:** `Kind: scaffold` (the first task in a new repo) and `Needs: <linked feature>#P<n>` or `#released` on a home task. `check plan` warns on a `Needs` it cannot read or that names no known linked feature.
  - **The home finds its linked features** through `repos.json` and the listed repos' states, read only.
  - **`step` on a task whose need is not met** answers `human`, action `needs` ("build linked feature util-x, phase 1, first", or "release util-x, then confirm with aisdlc needs done <task>"). **`aisdlc needs done <task> [--reason]`** is human-only and records `needs.confirmed`.
  - **The install step:** in a linked feature, after a phase's tasks are done and its last precheck is green, `step` runs `mvnw -B -q install -DskipTests` once, as a mechanical step (`install.ran`; a failure is infrastructure and warns). A test seam keeps Maven out of the tests.
  - **The planner's brief** for a home feature lists its linked features, explains `Needs`, and asks for a last-phase task "Move to the released version of <linked feature>". **A home's phase PRs** list the linked PRs to merge and release first.
  - **The agents' text:** the planner learns `Kind: scaffold` and `Needs`; the plan template has both; `drive.md` tells the developer about a `needs` answer.
  - **UI (minimal):** the features list shows "linked to <home feature> in <home repo>"; a `needs` answer on the timeline shows its message and **Confirm** (`POST .../human/needs-done`, confirmed on the server).
- **Committed on `main`, in this order:** WP65 and WP66; the schema-3 test with `link` and `needs`; and this entry (with spec section 20, C-10, and spec 13.3's items 11 and 12).
- **Decisions for review** (the lead's calls on the builder's choices; the details are in spec section 20, C-10):
  - A need is asked only before a task's first attempt, so a task under way is never stopped by a link.
  - A `P<n>` need counts as met once the linked feature's phase has left stage 8 (it is at stage 9 or later, or at a later phase); `#released` is met only by the developer's confirmation.
  - The install step is not retried after a failure; the message says to run it by hand. It warns and the workflow goes on.
  - The planner gets the linked section whenever the home has linked features, because no plan exists yet at the planner's first run to show a `#released` need.
  - The linked source is not refreshed when the home feature changes; the Inputs screen shows it as "changed since it was added".
  - Not built, since the spec does not list them: a link line on the timeline, and a status line for links. `EndToEndSlice2Test` was not extended; `LinkedFeaturesTest` covers the linked story in two temporary repos.
- **Found on the way:** step 5's schema-3 test proves migration keeps every slice 2 field; the lead added `link` and `needs` to its old state, and it passes.
- **Tests at the end of step 6:** the full build on the step's branch (`mvn -B -o clean verify`, all 26 reactor modules) ran **4,013 tests, 0 failures, 0 errors, 1 skipped** (`RealDistTest`, as before). New: `LinkedFeaturesTest` 15, `NeedsKeysTest` 3, `LinkedCommandsTest` 1, and UI cases for the link line and **Confirm**. The guards did not change (C-1 had made `needs done` human-only), so the PowerShell suite was not run for this step; it runs once more on the final clone.
- **Deferred model checks:** step 1's items 1 to 10, plus two the build showed (also in spec 13.3):
  11. the planner on a home feature with a linked feature: `Needs` on the right tasks, and the released-version task (DD-30);
  12. the griller's check 5 (TRs against the dependency map) in a workspace with a POM and `deps.internalGroups`; the grill eval has neither, so item 1 does not cover it.

### Slice 2: final checks (2026-12-15)
- **A fresh clone of `main`** (checked out with CRLF line ends, as on the VDI): the full build (`mvn -B -o clean verify`, all 26 reactor modules) ran **4,013 tests, 0 failures, 0 errors, 1 skipped**. The skipped one, `RealDistTest`, needs the dist folder, which a fresh tree builds after the install module; run again in the same clone once the dist existed, it passed (1 run, 0 failures).
- **The PowerShell guard suite** (`Test-Guard.ps1`, pwsh 7) on the same clone: **936 of 936** cases passed. The guards did not change after step 1.
- **Slice 2's tests:** 3,440 before slice 2, 4,013 after it.
- **Not run, by the rules of this build:** every eval, the parity gate, the UI run and `doctor --probe --allow-model-calls`, since they call models (spec 13.3 lists the 12 deferred checks; the credits return on 2027-01-01). Nothing was pushed or merged.
- **For the UI redesign session:** `handover-slice2-build.md` in the repo root lists every screen and route slice 2 added or changed, the markup the tests and the UI run script use, and the engine calls behind them.

### UI redesign, step 0: the base, the markup contract and the preview (2026-12-15)
- **The plan, reviewed** against the code before slice 2 ended (`ui-redesign-plan.md` in the repo root). Its section 8 lists the calls, for review; → D-080.
- **The base:** slice 2's last commit, marked with a tag. The redesign builds on a branch of its own, in a separate working folder. Nothing is merged into `main` or pushed.
- **The markup contract** (`framework/aisdlc-ui/src/test/resources/markup-contract.txt`, 127 entries): each hook the browser scripts and the laptop UI run (`Invoke-UiRun.ps1`) read, with the page they read it from.
  - `MarkupContractTest` keeps the file in step with the scripts both ways, and checks that a test watches every page in it.
  - `PageCollector`, a JUnit extension in ten screen tests, checks each screen's entries against the pages its tests already render. A deliberately missing hook failed `TimelineTest` with the entry and its reader, as it should.
  - **Found on the way:** the UI run script matches exact attribute strings (`class="human"`, `class="approval panel"`, `<h2>Stages</h2>`). A restyle that adds a class to one of those elements would have broken it, and the build runs it as a dry run only.
- **The preview:** every page the UI tests render goes to `framework/aisdlc-ui/target/ui-preview/`, with the real style sheet and without scripts; `index.html` lists `UiEndToEndTest`'s story in order and each screen's states. It opens from disk, needs no model call, and headless Edge (159 on the laptop) screenshots it.
- **Full build** of the branch (`mvn -B -o clean verify`, all modules): **4,022 tests, 0 failures, 0 errors, 1 skipped** (`RealDistTest`, as on `main`), in 58 minutes. The 9 new tests are `MarkupContractTest`; the contract checks run inside the ten screen tests. `UiEndToEndTest` alone leaves 94 pages in the preview.
- **Next:** step 1, the style sheet (no gate). Step 2 waits for the user to see mock-ups 22 (error page) and 26 (Settings menu); step 3 for the stage-page mock-ups, several of which the design session changed for slice 2 since the user saw them.

### UI redesign, step 1: the style sheet (2026-12-15)
- **`app.css` rewritten** from the approved mock-ups (0 to 9): the Fluent palette and type as custom properties, Segoe UI at 14/20, white cards on a grey page, 4 px controls and 8 px cards. No style attribute, web font or framework, and no CSS that an older Edge lacks (no nesting, `:has()`, container queries, `@layer` or `color-mix()`).
- **Today's screens take the new look with no template change.** Each old class shares a rule with its new one: `panel` is a card, `badge` a pill, `result` and `refusal` message bars, `nav.screens` tabs. The new layout's parts (tabs, stage list, "Your turn", stage record, chips, dots) are defined for steps 2 and 3.
- **Checked by screenshots** in headless Edge (timeline, Q&A, live panel, review page): consistent with the mock-ups. Text contrast is at least 4.5:1 (secondary text on the page 5.7:1, links 4.9:1); focus shows a 2 px brand outline.
- **The preview now covers every screen:** Progress, Usage, Inputs, the knowledge screens and the shell pages feed it too (preview only, no contract of their own). 232 pages after the build.
- `EscapingScanTest` scans `static/*.svg` (no script, handler, style or foreign content), before the first icon file.
- **Full build:** 4,023 tests, 0 failures, 0 errors, 0 skipped (`RealDistTest` ran and passed this time), in 41 minutes.
- **For the user:** open `framework\aisdlc-ui\target\ui-preview\index.html` of the redesign's working folder in Edge to see every screen in the new look. Step 2 waits for you to see mock-ups 22 (error page) and 26 (Settings menu).

### UI redesign, step 2: the shell (2026-12-15)
- **The gates, from the user through the design session** (ui-redesign.md sections 10 and 11): 22 and 26 approved ("Yes they look alright"), then the stage pages ("Dont want a dummy feature in any screen without reason"), then 10 to 13, 27 and 28. All 29 mock-ups are approved; the rule is that every element is wired to something real.
- **The shell** (`layout.html`): the top bar (logo, repo, "Needs you", the engine with its dot, Settings); the feature header (breadcrumb, name, the workflow's name, quick mode's line, three tabs); the grouped stage list beside workflow pages; the 20 screen templates unchanged.
  - **"Needs you"** is its own element; the approval banner stays approvals-only, as app.js and the UI run need. It counts the waiting approvals and the features of the page's repo whose next move is the developer's, linked to the first.
  - **Computed only for a drawn page:** `ShellView` holds the header and "Needs you" as values computed on first use; `LayoutAdviceTest` shows that a POST reads no state.
  - **Settings** is a `<details>` menu: version, engine, Terminal sessions, Stop the UI. "How a feature moves" waits for its page (step 10).
  - **The stage list** links each stage to the old screen that shows its work, until step 3; a feature at stage 0 shows stage 1 as current.
  - **Error pages** have the product bar and one card; 421 stays bare on purpose.
- **The user's rule as a test:** `WiredLinks` (in every screen test's `PageCollector`) fails on any link or form that goes nowhere real; it reads the routes from the controllers' own mappings. It found nothing unwired in today's pages.
- **Tests changed on purpose:** the old screen menu's assertions (`ShellPagesTest`, `ScreensStackTest`, `TimelineTest`'s Retro link) now check the tabs and the stage list; the 404 card is checked over real HTTP in `SecurityTest`.
- **Full build:** 4,031 tests, 0 failures, 0 errors, 0 skipped, in 58 minutes. The first try stopped in `aisdlc-install` with "There is not enough space on the disk": the laptop's C: drive had 0.4 GB free. Nothing of this work fills it (the test folders left in the temp folder are 188 MB). The rerun put TMP and TEMP on D:.
- **Placed in the plan from the design session:** a check's output and an attempt's diff (step 4), the measures export and the waive page's rule text (step 3), a read-only page for the other documents (step 7); and, from the user, AI credits only on the Usage screen (step 7).

### UI redesign, step 3: the stage pages (2026-12-15)
- **Two commits:** the stage 4 warning, and the stage pages.
- **The addition to the plan, from the user:** leaving stage 4 (Questions) before the questioning agent ever ran now warns, in the CLI and in the UI, and never blocks. `GrillStage.exitWarnings` says it through the mechanism `state advance` and the UI's Next share (O-109); the stage page also shows it before the button is pressed. It stays silent when the agent ran and had no question, when the workflow has no stage 4 (quick change), and for a state rebuilt from its files, which cannot know.
- **One page for each stage**, `/r/{repo}/f/{feature}/stages/{n}`, with the phase and the question track as parameters. The feature's own address shows the current stage. A page has the stage's header (what it is for, who does it, when it opened and closed, the terminal command), "Your turn" with the one next action, the work area, and the agent activity.
  - The old screens (Inputs, Q&A, the two reviews, Progress, Retro) are now work areas of their stages. Their addresses still work: each redirects to its stage, with its query kept.
  - New work areas from stored records: the differences of stage 3, the findings of stage 9 with their proof, the measures of stage 11 with an export, and the three steps of a pull request.
  - An action comes back to the stage it was taken on. Every confirmation without JavaScript is one page in one template.
- **Decisions for review:**
  - Structure and words were done per screen in one pass (the plan's 3b and 3c together), so no screen was touched twice.
  - The Pull requests tab keeps the address `F/pr`; stages 7 and 10 have their own pages.
  - On stages 5 and 6 "Continue" and "Send back" stand at the top, beside what to do. "Continue" is hidden while the engine would refuse it, with the reason in its place.
  - A finished stage says what is still possible there (a late answer, a late input, raising a line as a question, recording a merge) in place of the mock-up's fixed sentence.
  - The top bar shows the engine in two words; the full text is in Settings.
  - The button for one kind of command reads "Allow for this run: ...", since that is what it does.
  - A quick change opens on its first stage that is not skipped.
  - Anchors such as `{#FR-01}` are hidden in the reviewed documents; the stored files keep them.
  - The history has no event for a stage that opens or closes, so `StageVisits` replays `state.advance`, `state.skip` and `stage.skipped` (the plan's gap G3). A rebuilt state shows no times, rather than wrong ones.
- **Differences from the mock-ups, on purpose:** the right-hand stage record comes with step 4, and the document version card with step 8. The mock-ups say the tool records the contract's commit; it records the path and the fingerprint, so the pages say that.
- **Checked:** stages 1, 3, 4, 5, 6, 8, 9, 10, 11 and 12, the terminal-held run, the stopped build, an approval, the stage 4 warning and the linked feature, in headless Edge next to their mock-ups. The laptop UI run script's own functions read the new pages correctly (status, stage, questions, decisions, Next, Run, approvals); the script and the markup contract were updated in the same commit.
- **Full build:** 4,057 tests, 0 failures, 0 errors, 1 skipped (`RealDistTest`, as on a fresh tree), all 26 modules, in 44 minutes. From this step on the full build runs on a throwaway clone of the commit, so work goes on in the worktree meanwhile and the build sees only what is committed.
- **Not tested, since it needs a model call:** a whole UI run on the new pages (`Invoke-UiRun.ps1` with a real agent).

### UI redesign, step 4: the stage record (2026-12-15)
- **The user** looked at the preview of the stage pages and said to test and go on to the end. The user also topped up the Copilot credits, so model tests are allowed again; merging still waits for the user, and nothing is pushed.
- **Two commits:** the stage record, and what the preview showed.
- **The record** stands beside every stage the feature has reached: what it read, what happened, what it produced, its checks, the decisions people made with their reasons, and its AI use. `Trail` turns each history event into one plain sentence (who did it from a fixed table, gap G2), joined with the usage lines, the answers and the review comments; an event it does not know is shown by its name, never dropped. Documents lead to the page that shows them.
- **The proofs** are five read-only pages: an agent's brief, its run step by step (from Copilot's own log), a full check, a test run, and what an attempt changed. An address names an ID that must have the tool's form and stand in this feature's records. Each has a size cap, escapes its text, and is in `SecurityTest`.
- **The stage list** says what each stage came to (gap G9). A task that took more than one attempt shows each of them.
- **Decisions for review:**
  - What an attempt changed is the difference between its saved commit and that commit's parent, not `startCommit`: with several review rounds the start moves. Only the last green attempt is the work's commit; an earlier green one says that a later commit holds it.
  - A commit shows its short hash only; the sentence before it names the task, which is the commit's subject.
  - The tool records a task's tick just before the green check it rests on, and a contract change just before its acceptance. The record shows the cause first.
  - Fixes after a review are listed with the tasks but no longer counted in "5 of 5 done".
  - Where a page has a button or form, the engine's commands for a terminal are left out of its text; a file's name is never capitalised.
- **Checked with real data:** a throwaway copy of the earlier UI run (`build-4`, 259 events, stopped at stage 8 by the quota). It found what the fixtures had not: a run called "still running" after it ended, every phase's review runs counted on one phase, and the stage 4 warning while the agent was running in a terminal. All are fixed, with tests.
- **Full build**: 4,077 tests, 0 failures, 0 errors, 1 skipped (`RealDistTest`, as before).

### UI redesign, steps 5 to 7: the records, the Audit trail, Documents, Pull requests and Usage (2026-12-15)
- **Three commits:** step 5, step 6 and step 7. **One full build covers the three:** the screen tests run after step 7 showed that one test still said an answer leaves the state untouched, which step 5 changed on purpose, so a build of step 5 or 6 alone would have been red. The fix is in step 7's commit.
- **Step 5, the records:**
  - Each permission request of a run from the UI, and how it was decided, goes to `.aisdlc/local/approvals/<feature>.jsonl` (gap G1): `ApprovalLog` in the runner, one line when it waits and one when it is decided. The texts are masked as everywhere else. A record that cannot be written is logged and never stops the agent.
  - Each recorded answer is a `question.answered` event (gap G4), for both front ends, written under the same lock as the answer itself. The parity test stays green.
- **Step 6, the Audit trail tab:** one list of everything, with filters in the address and an export to Markdown in which no text can break the table. The tool's own housekeeping is left out, counted, and one click away. Approvals have their own filter, which the mock-up did not have: they would have drowned the decisions.
- **Step 7, the tabs:**
  - **Documents:** every document with the stage that made it, its writer, its state and fingerprint; the records on this machine; one selected, with its history and who reads it. A document's ID comes from the list, never from the address.
  - **Pull requests:** what a merge asks for comes first, then one line for each pull request with the commits made after it opened, and how the branches sit. The number is not a link: the tool knows the address that prepares a pull request, not the one it has afterwards.
  - **Usage and cost:** AI credits and tokens only (the user, 2026-12-15); one row for each phase; the five most expensive runs and why each ran, from the records; what made runs repeat. Without any credits the runs are ranked by tokens, and the page says so. `UsageTable` and `BriefSizes` are gone; `cost` stays in the file.
- **AI credits:** the `build-4` run has none in its usage file because it ran before B-21 was fixed. Its session logs say 439 credits for 29 runs, 273 of them the builder's.

### UI redesign, steps 8 to 11: versions, the features list, the help page, the guides (2026-12-15)
- **Steps 5 to 7's full build**: 4,100 tests, 0 failures, 0 errors, 1 skipped, in 54 minutes.
- **Step 8, document versions**: when a griller or planner step is reported, the step engine stores the text of `clarifications.md` and `plan.md` in git's object store under `refs/aisdlc/docs/<feature>/<document>/<n>`, and records `document.written` (gap G6). The text is read before the stage looks at the result, since a refused result may put the file back. The tool's own ticks are no new version. When git cannot keep one, the step goes on without it. The refs stay on this machine.
- **Step 9:** empty, as step 0 found.
- **Step 10**: the features list in the words of each feature's stage page, what waits for the developer first; the first run; "not set up"; the quick change's two questions shown by CSS alone (a hidden radio button and a sibling rule, since an older Edge has no `:has()`); `/how-it-works`. A start opens the new feature's first stage instead of the list.
- **Step 11**: the usage guide with the 12 stages, inputs, notes and the retro, and a table of old and new words; the 1c spec's screen section; the UI run's README; the VDI guide. Two unused methods and one unused style are gone; a search found no other class, template or style without a user.
- **Decisions for review:**
  - The help page names no model, unlike its mock-up: which model an agent uses is the team's setting.
  - The features list has no "how long ago"; it shows the time itself.
  - The start form is hidden until `aisdlc setup` has run, since it could not work.
  - The contract and early inputs stand under their own stage in the record, whenever they came.
  - The saved code of an attempt is kept under `refs/aisdlc/attempts/<feature>/<work>/<n>`; the 1b spec's text still has the old form without the feature.
  - `commitsAfterOpen` in the measures has an extra field, `problem`, only when the commits could not be counted.
  - The features list reads the state's history only, so an approval or a comment is never its "last activity".
  - `ExitChecks.look` is for pages: what Next would say, without writing.
- **Full build**: 4,110 tests, 0 failures, 0 errors, 1 skipped.

### UI redesign: ready for developers (2026-12-15)
- **The release files** (built from the branch) were installed into a throwaway sandbox: `setup` and `doctor` ended with 0 failures and 3 expected warnings. The package of the VDI checklist was made, unpacked and built in another folder, and installed from there. The practice sequences of the user guide and of the VDI guide were typed as printed; the VDI guide's list stopped one stage early and is corrected. Leaving stage 4 before the agent ran warned in the terminal and went on. The installed UI started, showed the practice feature and stopped through its own button.
- **A whole feature through the new UI with real agents** (`Invoke-UiRun.ps1`, Copilot CLI 1.0.96, run by the user's permission after the credits were topped up): the feature is complete at stage 13, the first time through the UI. 3 phases, 9 tasks, 19 agent runs, no failed attempt, 355 requests allowed one by one, 133 tests green at the end, 376 AI credits in 74 minutes. The grader passes 8 of 11 checks. `effective-contract`, `patches` and `last-pr-deviations` fail against the key, which holds another run's answers (Q-045). Checked by hand instead: the five deviations that need a patch have one, merged, and no other; the last pull request lists all nine with the side and the owner of the record.
- **A quick change with real agents**, with a note, through the installed UI (one line of log for slow carrier calls): the first try stopped, see below; the second is complete in under 7 minutes: 2 tasks, one pull request, 5 agent runs, 40 requests with "Allow for this run", 47 AI credits.
- **Found by running it for real, and fixed:**
  - **A quick change with a note could not work**. Passing stage 5 locks `clarifications.md`, and stage 6 asks the griller to write its technical requirements there: the guard refused the edit, and the next step called the jar's own placeholder a hand edit. The run now opens the document for itself, as a late answer does. `QuickTechnicalTest` walks the path from the start.
  - **The self-test turned the build off inside a step for a missing permission**. Check 13 allowed only the first of its two commands; CLI 1.0.96 refused the call after two seconds, and the check wrote `precheck.inStep: false`, which makes a developer run the full check by hand after every task. With both allowed, the four minute call finishes inside a subagent.
  - **The approval banner led to the old live panel**. It leads to the current stage's page now, and the whole run, one agent and the terminal sessions have the new layout.
  - Small untruths on the build page, in the record and on a quick change's Documents tab.
- **What the run settles of the deferred model checks** (slice 2, step 1's list): item 4 (a quick change with a note: works after the fix above); item 8 (the UI run with the Inputs and Retro screens; the retro had nothing to review); item 9 (`doctor --probe` check 9 with model calls: passes on CLI 1.0.96); item 10 (the `assistant.usage` events of SDK 1.0.34 carry `cacheTtlSeconds`, 300, and `cacheExpiresAt`). Still open: items 1 to 3 and 5 to 7 of that list, and items 11 and 12 of step 6's.
- **An independent review** of the new code by a fresh agent: 15 findings, each checked in the code; all 15 were right and are fixed. The two that mattered: opening the Plan page ran the exit check that takes the plan's phases into the state, so a page view could write, and a draft's phases could stay; and the saved code of a failed attempt had no feature in its ref, so a second feature's first failed attempt was not saved and the page would have shown the first feature's.
- **The guard suite** (`Test-Guard.ps1`, pwsh 7): 936 of 936. The guards did not change.
- **The guides** in `presentation\` (user guide, admin guide, PowerPoint) follow the new screens, and `aisdlc-vdi-checklist.html` is new: what must be true before the code goes to the VDI, what to do there, and how to start the first developer. Its first line is the one that is furthest from true: `spike/vdi-notes.md` has no answers yet.
- **Final full build**: 4,127 tests, 0 failures, 0 errors, 1 skipped (`RealDistTest`, which needs the built files beside it; run on its own with them: green), in 41 minutes.
- **Still open:** merging the redesign's branch into `main` waits for the user. Nothing was pushed.

### Reads inside the repo without asking, and the merge (2026-12-15)
- **The user's decisions:** yes to Q-044, with the question whether Copilot can block files (D-082); and yes to the screens and the merge.
- **The rule**: `ReadRule` in the runner, asked by `PermissionPolicy` after the guards and before the choices of the run. It fails closed: settings that cannot be read, a path that cannot be resolved, a folder that git cannot list, all ask. Links are resolved first, so a junction out of the repo is outside.
- **Decisions for review:**
  - Files that look like secrets still ask, also after "every path inside the repo". The list is `approvals.askFirst` in `platform.yaml`; names, not contents, so a secret in a file with another name is not noticed.
  - A folder with such a file asks too, since a search could print it. Files that git ignores do not count: in 293 searches of recorded runs, only the 10 that named an ignored file showed one.
  - A team or a repo can only make it stricter: `allow` there is ignored with a warning, and the lists are added up.
  - The built-in fallback without a platform is `ask`.
  - The SDK route of the evals logs these reads as `read-rule`; its other decisions are unchanged.
- **Copilot's content exclusion:** GitHub documents it for Copilot CLI since 2026-09-02, and CLI 1.0.96 is of 2026-10-12, but no source says that 1.0.96 follows it. The laptop's plan does not have it, so it is a check for the VDI. Without it, the pinned CLI printed a test `.pem` file in the terminal without asking.
- **Tried with real agents:** a second quick change, complete in under 8 minutes for 64.5 credits. 73 requests: 42 reads by the rule, 13 writes covered by "Allow for this run", 18 answered by the developer.
- **Full build**: 4,138 tests, 0 failures, 0 errors, 1 skipped (`RealDistTest`; run on its own with the built files: green), in 39 minutes. The guards did not change.
- **Merged** into `main` as a fast-forward, on this laptop only. No remote exists, and nothing was pushed.

### A presentation in HTML, and documentation of the Java projects (2026-12-15)
- **The user asked** why the presentation is a PowerPoint, and for documentation of each Java project: its goal, and how to maintain and extend it (D-083). Built on a branch of its own.
- **The presentation** is one HTML file, `presentation/aisdlc-part-by-part.html`: 30 slides, arrow keys, notes, an overview, printing, no network. The PowerPoint is removed; the git history of the repo it was built in still holds it. The older developers' deck still said "first slice being built"; its status is corrected.
- **Each of the 25 Java projects has a `README.md`** with the same parts: what it does, where it sits, where to start reading, how to look after it, how to extend it step by step, and what not to break. `ModuleReadmesTest` fails when one names a project, class or file that is gone, or leaves out a dependency.
- **The Java guide**, `presentation/aisdlc-java-guide.html`, is made from the READMEs by `java presentation/JavaGuide.java`: a map of the projects, a list "I want to change something", and every README. The same test fails when the guide is older than the READMEs.
- **`framework/NewVersion.java`** raises the version in all 28 files. The release steps of the admin guide had a Maven plugin that needs the network, and left out `clean`, without which the build of a new version fails.
- **Found while the code was read for the READMEs, and fixed**:
  - A repo's hooks named the jar of one version when the terminal started the feature. After `aisdlc update` the repo kept the old guard. They name the stable copy now, as in the UI.
  - Two fields that use one shared schema (a billing and a shipping address) counted as one difference between design and contract, so the second was lost.
  - A file pattern with braces in a microskill was cut at its comma.
  - Without a Maven wrapper, `aisdlc docs api` could not start Maven on Windows.
  - An agent in a team kit could list `web_search` or `fetch` without a finding of `lint-kit`.
  - Failed steps of an agent were not red in the web UI, and two texts there told the developer to type a command.
  - Several tests had the version number in them, so the first release would have failed.
- **The usage guide** left out two commands that only a person may run, check 19 of the self-test, the knowledge lines of `setup` and `doctor`, and the map of your own libraries. All are in it now.
- **Left open then, found in the same reading:** the smaller faults. They are fixed in the next entry.
- **Full build**: 4,150 tests, 0 failures, 0 errors, 1 skipped (`RealDistTest`; run on its own with the built files: green). The guard suite: 936 of 936; the guards did not change.
- **A release tried for real** in a clone of its own: `java NewVersion.java 0.2.0`, then the full build: 4,150 tests, 0 failures, 0 errors, 1 skipped (the same one; green on its own), and the three files carry the new version. Not tried: `aisdlc update` from an installed 0.1.0 to these files, since it refuses while a Copilot program runs, and the user had some open. `UpdateServiceTest` covers it with a fake process list.

### The smaller faults, fixed (2026-12-15)
- **The user asked** to fix the smaller faults that the last entry left open (D-084).
- **A `patch-conflict` finding is closed** when a new patch is accepted, or when the clarifications record no longer asks for a patch. The entry itself still waits for a person's decision, also when an older contract is pinned again.
- **`contract.tests: off` reaches a service that has the contract tests:** `aisdlc contract setup` writes the mode into its file, and the precheck's warning names the command. Tried with a real Spring Boot service on JDK 25 (`ContractSetupItTest`). A service with the older base class, which does not know `off`, gets `report`: nothing fails there either.
- **`aisdlc check clarifications`** passes with a warning for `knowledge-unlisted`.
- **`check plan`** keeps its warnings beside a ticked task that fails. A requirement under `Relies on` gets a message that says where it belongs, and the plan's template names the TR IDs too.
- **The setting `clarifications.scenarios`** is gone.
- **`aisdlc update --version`** says why a version is usually not in the feed, and names `--from`.
- **`CurrentSdkEngine`** (newer Copilot CLIs; not used with 1.0.96): a stopped turn ends after 10 seconds at the latest, and closing the engine ends a start that still waits. Before, closing waited for the start's 90 seconds.
- **The self-test's manual checks** name no files of `spike/` any more.
- **The Maven build notices an untested PowerShell guard:** `Test-Guard.ps1` notes a green run of all cases in `tested.txt`, and `GuardVectorsTest` compares it with the script and the cases.
- **Also:** the message for an agent that is not found names the setting `agents.retro` at stage 12; the unused answer `resolve-conflict`, 13 methods that nothing called, and two unneeded dependencies between projects are gone.
- **Full build** after these fixes: 1 failure. `EndToEndKnowledgeTest` still expected exit code 1 from `check clarifications`; it now expects the pass and the warning.
- **Full build** after that correction, on 2026-12-16: 4,157 tests, 0 failures, 0 errors, 1 skipped (`RealDistTest`; run on its own with the built files: green), in 44 minutes. The guard suite: 936 of 936.
- **Merged** that branch into `main` with the user's word, as a fast-forward, on this laptop only. Nothing was pushed.

### Merge help and the API library committed; folders a developer can move; the guides (2026-12-26)
- **The user asked** whether the workflow needs a knowledge base or graph of other projects (security, event logging, the adapter to a provider system), and how stale information is avoided. Then: "These will be maven dependancies or libraries. Also we should also have ability to change clone or refrence folder as some developers will not have enough space in c: drive." Then: "Yes please commit and build the features. Please make sure all documentation are updated at the end. And a simple usage guide with list of actions exists."
- **The answer to the first question is D-091: nothing is added.** The dependency map reads each library at the version the service's POM names, so the cache cannot go stale, and the workflow goes on without it. No model-written summary or graph of other repos. Design section 19.1 has the table.
- **The working tree held the work of 24 to 26 December, uncommitted** (D-085 to D-089: 83 files). It is committed as found, on a new branch, because the session's rule is not to commit on `main` directly. The review notes and the handover in the repo root were committed later the same day, at the user's word.
- **D-090, built:**
  - `aisdlc setup --user-home <folder>` puts the aisdlc folder there and stores `AISDLC_USER_HOME` in the user environment. Before, the variable could be set by hand, but the next terminal looked in `%LOCALAPPDATA%\aisdlc` again. The two command files now name their own folder when the variable is not set.
  - `aisdlc setup --clone-dir <folder>` puts the clones of other repos in `<folder>\<repo>`: `aisdlc clone`, and the API library's clone. It is kept in `install.json`.
  - `aisdlc doctor` shows four folders with the room left on each drive, and warns under 1 GB.
- **A fault of the first build, found while the guides were written and fixed the same day:** a move without `--from` left the installed version in the earlier folder, and the new command files pointed back at it. Setup now copies the version along (`VersionSource.copiedInto`; `FoldersTest`).
- **The lead's calls, for review (D-090):** one setting moves the whole aisdlc folder, and the cache of library sources has none of its own; the clone folder is in `install.json`, not in a variable, so it holds at once and no test can read a developer's own choice; setup never deletes or moves the earlier folder, because the guards of repos with an open feature name the jar in it.
- **The documents.** None of the guides named `sync`, `clone`, `conflict`, `cleanup` or the API library before today. Now they do, with the folder options: the user guide, the usage guide, the developers' deck, the admin guide, the slides (33, three new), the VDI checklist (three new items) and the first-run notes. The READMEs of eight Java projects, and the Java guide made from them. New: the simple guide. Three helper agents wrote the guides in parallel, each on its own files; the lead checked the HTML of all seven pages (no duplicate IDs, no Copy button without a target, no dead link).
- **Also corrected:** the design said the cache is in `%USERPROFILE%\.aisdlc\cache\`; the code has always used `<user home>\cache\deps`. The usage guide said a restack conflict undoes the rebase; since D-085 it pauses. The developers' deck showed no stage 12.
- **Tried for real:** `aisdlc doctor` on this laptop shows the four folder lines, and warns for Maven's local repository and the temporary files, both on drive C: with 0.4 GB left. A batch file with the new line takes its own folder when the variable is not set, and the variable's value when it is.
- **Not tried for real:** `setup` with the two options on a real machine (see the top of this journal).
- **The PowerShell guard suite:** 951 of 951 (936 before; D-085 to D-089 added 15 cases). `tested.txt` is committed.
- **First full build, on a fresh clone with Windows line ends:** it stopped in the UI project after 3,982 tests with 1 failure. `TimelineTest` lists a control for every action the engine can ask of a person, and the merge-help work of 24 December had added the action `resolve-conflict` without a line in that list. The screen itself was right (it shows the command and **Check again**). The line is added, and the test passes.
- **The UI, looked at** (the user: "double check UI looks enterprise grade"). Twelve pages were rendered in Edge from the pages the tests save, at desktop width and one at phone width, and read as pictures: the features list with the new cleanup card, the pull requests page with a paused restack, a stage page with a decision, a phase page, the questions, the audit trail, usage and cost. They hold together as one design: one type scale, one set of card, table and button styles, a clear "Your turn", and nothing that looks unfinished. Four blemishes were found and fixed, the lead's calls, for review:
  - the cleanup card said "1 files", and the usage page "without 1 runs";
  - in a narrow window the stage list and the stage record kept their desktop width beside full-width cards; they now take the whole width;
  - on a decision card, the box for the reason was too small to write a sentence in; it is 440 px wide now, with its label above it.
  - Not seen as a picture: the one-tier or two-tier question, because no test saves that page.
- **Final full build** (`mvn -B -o clean verify`, all 26 projects), on a copy made the way a download arrives: no git history, and Unix line ends in every text file. **4,242 tests, 0 failures, 0 errors, 1 skipped** (`RealDistTest`, which needs the built files; run on its own with them: green), in 45 minutes. So the first build on the VDI is not the first build of such a copy. That is 85 more tests than the 4,157 of 16 December.
- **Merged into `main`,** at the user's word ("You can merge"; "Also merge the branch which was pending. Dont forget"), as a fast-forward. Nothing is pushed: the user allowed the push, but the repo has no remote and no GitHub repo exists yet. The lead did not create one, because a public repo shows the author's email address and the description of the company's setup, and the user has not said that this is accepted.
- **The leak check before a push to GitHub** (the user asked): all tracked files, the history of all 23 branches and the 7 review and handover notes in the repo root, which were not committed until then. No key, token or password; no real host, organisation, machine or user folder; the Word files' author is "Sample fixture". What a public repo would show: the author's email address in every commit, and the description of the company's setup (no name). `.claude/settings.local.json` and `.claude/worktrees/` are now in `.gitignore`; before, only this machine's own git settings kept them out. A 2-byte file named `of` in the repo root is removed.
- **D-092: the documents name no commit, no branch and no folder of the laptop,** because the organisation's repo will hold the files without this history. 165 commit IDs were taken out, 149 of them in this journal; then the branch names and the laptop's folder names, here and in the decisions, the UI redesign plan, the handover, the reviews, the spike's results and two specs. Three scripts that named the laptop's project folder now find their own. The review notes and the handover in the repo root are committed, at the user's word.
- **D-092, the route to the VDI:** the laptop pushes `main` to a GitHub repo; on the VDI, where GitHub opens in the browser, a person fetches the source with git or as a ZIP, builds it and copies the files, without the git history, into the organisation's repo. The guides do not describe that transport, at the user's word: "Guide need not mention how I am moving or how I will download. What I want is once the code is in VDI what all needs to be done." So the VDI checklist, the admin guide and the first-run notes start when the source is in a folder on the VDI: build the three files, set up, check, run the self-test, and put the source into the Azure DevOps repo the user creates by hand. The steps that packed a zip on the laptop and carried built files are gone.
- **D-093: aisdlc's own files come through no Maven feed** (the user: "our code should not download via maven"). Install and update with `--from`. `aisdlc update --version` stays in the tool, unused; the lead's call, for review.
- **Open:** whether the planner has a clean way to move work into another repo when it finds the need only at planning, after the grilling (not checked). `deps clone` stays "later" (D-091).

### The tier question in every application (D-094, 2026-12-26)

- **The user asked** whether the grilling always asks one tier or two tier. It did not: an application with controllers of its own, and nothing pointing to a library, was taken as one tier without a question. So a one-tier application that moves its APIs into a library for the first time was passed over. The user: "Yes. Do that", to dropping that shortcut.
- **Changed:** `LibraryWork` asks in every application. Only the setting silences the question: `project.libraries` as a list, or `none`. Unchanged: no question for a linked feature, in mode understand, for a quick change with no API change, or in a repo with no application class; batch mode records the tool's guess as an assumption.
- **Tests:** `LibraryWorkTest` has three cases in place of one: an application with controllers of its own is asked, `none` silences the question, a repo with no application class is not asked. The sample service of the end-to-end stories now carries `project.libraries: none`, so the stories run as before.
- **Also asked and answered, nothing built:** a technical change with no design document works today (quick mode for a small one; full mode from a note or a document for a large one, design section 14.2). The guides have no section for it yet.

### The plan review, and a switch for the code review (D-095, 2026-12-26)

- **The user asked** what adversarial reviews that can be turned off, with fixes based on them, are worth, and where. The lead's answer is design section 20.1: the plan is the one place where another review pays; the code review exists and gets a switch; a review of the clarifications, of security on its own, and of style is not wanted. The user: "yes", to building the plan review and the switch.
- **Built, the plan review:** in stage 6 of the full workflow, once `check plan` passes, one reviewer run on the plan (brief `plan-review`, the reviewer agent's new part "A plan review"). It records proven findings with `aisdlc review record`, as `PF-001` and so on, in `reviews/plan-review.json` and `.md`. With findings, the planner runs once more and answers them. There is no second round, and nothing blocks. The findings show in the stage's last message, in the warnings of `state advance`, on the Documents tab, in the audit trail and in section 9 of the plan pull request's audit report, each time with the words that nobody checked them again.
- **Built, the switches:** `review.plan: off`, and `review.code: off`. With the code review off, stage 9 is done at once and the phase is recorded as skipped with the setting as the reason.
- **Also:** a review finding may cite a technical requirement (`TR-xx`). Until now it could not, so a feature without a design had only task IDs to cite.
- **The lead's calls, for review:**
  - The reviewer agent is reused, on the standard model tier. The lead had said the plan review needs the strong model; a new agent file was left out to keep the change small. `agents.plan-review` points at another agent.
  - One round only. A second reviewer run that closes each finding is left out until the first is seen to be worth its cost.
  - The findings reach the planner in the place of the developer's review comments, marked as an agent's.
  - The tests' own repos say `review.plan: off` (the test environment writes it), because the platform says on and most tests are about something else. `PlanReviewTest` turns it on, and checks that the platform's own value is on.
- **Tests:** `PlanReviewTest` (9), two new cases in `ReviewLoopTest`, one in `DocumentsControllerTest`, one in `AuditReportTest`.
- **Full build** (`mvn -B -o clean verify`, all 26 projects), in the working copy, with D-094 and D-095: **4,257 tests, 0 failures, 0 errors, 0 skipped**, in 1 hour 46 minutes. That is 15 more than the 4,242 before. It was green at the third run. The first stopped in the report project: a test still expected the old words of the plan report's review section. The second stopped in the engine: the sample service of the end-to-end stories wrote its own configuration over the test environment's `review.plan: off`, so two stories met a reviewer step they did not expect. Both were faults of the tests, not of the tool. The PowerShell guard suite was not run again: no guard file changed.
- **Not done:** a run with a real model. Nobody knows yet how good the findings are on a real plan, or how many are false alarms. There is no eval sample for it.
- **The guides:** the usage guide (stage 6, stage 9, the settings, how to spend less, and a new part "A technical change with no design document"), the user guide, the admin guide ("Turn a review by an agent off"), the simple guide (two notes), the two decks, and the plan skill.
