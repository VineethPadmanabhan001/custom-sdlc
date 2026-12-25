# Handover: the slice 2 build session, for the UI redesign session

Written by the build session. It is kept up to date after each build step; the last update is at the end.
Read this before changing any screen, so the redesign and the slice 2 build do not undo each other.

**Last updated:** final. All six steps of slice 2 are on `main`. A fresh CRLF clone of it builds with 4,013 tests green, and the guard suite passes 936 of 936. The build session adds nothing more to the UI.

## At a glance: what the redesign must carry over

| Screen | New or changed in slice 2 | Section |
|---|---|---|
| Inputs | **New**: the design, extra sources, notes; add, remove, withdraw; **Inputs complete** | 3.2 |
| Timeline | Stage 1 "Gather inputs" box; grilling tracks badge; new-knowledge badge; **Next**'s warnings; "dependency map not built" badge; stage 12 Retro row; a `needs` box with **Confirm** | 3.2, 5.2, 6, 7.2, 8.2 |
| Q&A | Track filter, each question's track and notes, `tech-lead` | 3.2 |
| Review (`clarifications.md`) | TR blocks; each applied skill with **Waive**; unlisted skills | 3.2, 5.2 |
| Review (`plan.md`) | Each task's skills with **Waive for this task**; `check plan` warnings | 5.2 |
| Progress | Knowledge per phase: skills, gaps, waivers, rule findings with **Waive this rule** | 5.2 |
| Usage | Brief sizes per stage | 4 |
| Retro | **New**: evidence, suggestions with copy, runs, **Run again** | 7.2 |
| Features list | A linked feature's link line | 8.2 |
| Layout menu | "Inputs" and "Retro" links | 3.2, 7.2 |
| Knowledge waive | **New** confirmation and refusal page | 5.2 |

## 1. How the two sessions share the work

- **The build session** builds slice 2 (six steps, `framework/docs/slice-2-spec.md`). Each step has a small UI part. The build session keeps every UI change **functional and minimal**: today's templates, CSS classes and `app.css`, no restyling (the user's decision, `decisions.md`, "Slice 2 build" log).
- **The redesign session** owns the look and the flow of every screen.
- **Where they meet:** the files under `framework/aisdlc-ui/src/main/resources/templates/` and `static/app.css`, and the page model classes under `framework/aisdlc-ui/src/main/java/aisdlc/ui/web/`. Sections 3 to 8 list what the build session added there, step by step. The build session adds nothing more.
- **Git:** the build session committed on `main`, one step at a time, and never pushed. All six steps are on `main` now. Base the redesign on that `main`. The build's own working folders and branches are finished work; nothing in them is newer than `main`.

## 2. Rules every screen keeps (they are tested)

From `framework/docs/slice-1c-spec.md` section 1 and section 20 (B-7, B-11, B-12, B-14), and the design's hard limits:
- `th:text` only, never `th:utext`; scripts set `textContent` only; no inline `<script>`, no `style=` attribute, no `on*=` attribute. A test scans the templates for these.
- Every form works without JavaScript.
- Every human action is confirmed on the server: a POST without `confirm=yes` shows a confirmation page; with it, a 303 redirect with a result code. A refusal is HTTP 422 with the page, the message, and the developer's typed text escaped.
- Every human action is refused (422) while a step runs.
- Controllers never write files; they call the jar's classes (`aisdlc.engine.HumanActions` and friends).
- Human-only commands (DD-5) are buttons in the UI and never something an agent can trigger.
- No network: no CDN, no web fonts, no JavaScript library. The UI runs on a VDI that reaches only allowed hosts. Fonts must be ones Windows has (for a Fluent look: Segoe UI).
- `SecurityTest` must cover every route (cookie, Host and Origin checks), and every screen bean must build in its context with fakes.
- **The UI run script drives the screens by their markup** (`framework/evals/ui/Invoke-UiRun.ps1`, checked by `UiRunScriptTest`). It finds forms by their `action` ending (for example `/human/ingest`, `/human/pin`, `/human/input-done`, `/next`, `/run`, `/resume`, `/retry`, `/send-back`, `/stop-agent`, `/answer-for`, `/accept`, `/export`, `/record`, `/comments`, `/check-again`), and reads `data-action`, `data-key`, `data-status`, `data-request`, `data-repo-id` and some classes (`human`, `badge`, `question`, `qtext`, `prompt`, `message`, `failure`, `reason`, `stop`, `approval`, `engine`, `target`). Keep these hooks, or change the script and its test in the same commit.
- Tests that pin visible text: `TimelineTest`, `TimelineModelTest`, `InputsControllerTest`, `QuestionsControllerTest`, `ReviewPagesTest`, `UsagePageTest`, `UiEndToEndTest`, `FrontEndParityTest`. A redesign that changes wording changes these tests too.

## 3. What step 1 changed for the UI (merged on `main`)

Committed in this order: the spec; the engine side, in four commits; a test fix; the UI; and the step's last tests and fixes.

### 3.1 Workflow changes the screens must show

- **Stage 1 is now "Gather inputs"** (display name only; the engine's key stays `ingest`, so history and configuration still read). It no longer ends by itself: the developer adds inputs, then says **Inputs complete** (`aisdlc input done`). The step answer at stage 1 is `human`, action **`gather-inputs`**, command `aisdlc input done`. Stage 1's exit check warns "the feature has no input" and "the developer has not said the inputs are complete (aisdlc input done)".
- **Inputs beyond the design:** extra documents (`.md`, `.txt`, `.html`, `.xlsx`, `.pptx`, `.docx`) or folders, URLs on the allow list, and developer **notes** (`DN-001`...). Each extra source has a kind: `functional`, `technical` or `both`. Each lives in `docs/aisdlc/<feature>/inputs/<name>/`; notes in `docs/aisdlc/<feature>/notes.md`. Both are jar-owned: an edit by hand stops the next step with `hand-edit` until `aisdlc state accept-edit notes.md|inputs/...`.
- **The design is optional now.** Without one, stages 2 and 3 have nothing to do: stage 3 answers `done` with "no design mapping table".
- **Two grilling tracks:** each round may run a **functional** griller run and a **technical** one (only when the feature has a technical source: a note, a technical document). A question has a `track` (absent = functional). A new answerer, **`tech-lead`**, beside `developer`, `ba`, `api-designer`.
- **Technical requirements (TRs)** in `clarifications.md`, under `## Technical requirements`, items `### TR-01: ...` with `Statement`, `Source` (a note, a source chunk, later a skill or a dependency), `Status`, `Answerer`, `Questions`, `Repo` (work that belongs in another repo). The plan must cover TRs as it covers FRs.
- **Quick mode** runs one technical griller run before the planner when the feature has a technical source.
- **New history events** a timeline or audit view can show: `input.added`, `input.removed`, `inputs.done`, `note.added`, `note.withdrawn`, `input.late` (an input changed after the record was locked: a non-blocking question for the developer), `input.accepted-edit`, `grill.run.completed` (detail `round`, `track`), and `grill.round.completed` with detail `tracks` (only when the technical track took part).

### 3.2 Screens and routes step 1 added or changed

- **Inputs (new):** `GET /r/{repo}/f/{feature}/inputs`. Package `aisdlc.ui.web.inputs` (`InputsController`, `InputsPage`, `InputPaths`); templates `templates/inputs/index.html` and `confirm.html`. One list of the design, each extra source (kind, format, origin path or URL, chunk count, "changed since it was added" or "no longer at its path", images needing a description) and each note (ID, active or withdrawn with its reason, source, added at, first lines). POST routes: `.../inputs/design` (`path`), `/add` (`path` one per line, `kind`, optional `name`), `/url` (`url`, `kind`), `/note` (`text`), `/remove` (`name`), `/withdraw` (`id`, `reason`). The page also has **Inputs complete** at stage 1.
  - **Add a file or folder** answers 200 with its report (what was added, what was skipped and why) instead of redirecting.
  - A relative path is read from the repo root; surrounding quotes are removed (also for the timeline's ingest and pin fields).
- **Timeline:** stage 1 reads "Gather inputs" (`TimelineModel.stageName`, also used by the features list, Q&A, progress, review and usage pages). The `gather-inputs` box (`HumanKind.GATHER_INPUTS`): the inputs so far, the optional design path field (posts to the existing `human/ingest`), a link to Inputs, and **Inputs complete** (`POST .../human/input-done`). Once complete, a line replaces the button. Badges: "no design mapping table" at stage 3; at stage 4, one per grilling round naming its tracks.
- **Q&A:** each question shows its track and its notes; a filter all / functional / technical as plain links (`?track=`); the question the run waits for is always shown; `tech-lead` questions get **Answer for** with "the name of the tech lead"; the refs label "design:" became "chunks:".
- **Layout:** an "Inputs" link in the screen menu.
- **Review page, `clarifications.md`:** TR items are blocks like FRs, anchored `TR-01`, and take comments.

### 3.3 The engine calls the UI uses (step 1)

- `HumanActions`: `inputAdd(feature, List<String> paths, kind, name)` → `InputService.AddResult` (`added()`, `skipped()`); `inputAddUrl(feature, url, kind, name)`; `inputRemove(feature, name)`; `inputDone(feature)` → a message (refused "add an input first" with no input); `noteAdd(feature, text)` (source "developer, in the UI"); `noteWithdraw(feature, id, reason)`; the existing `ingest(feature, Path docx)`.
- Placeholders that refuse until their steps: `knowledgeWaive(feature, id, reason, task, rule)` (step 3) and `needsDone(feature, task, reason)` (step 6). Their buttons are in the button map already.
- Read side: `GatherInputs.list(feature)`, `notes(feature)`, `summary(feature)`, `sourceCount(feature)`; `FeatureState.inputs` (`doneAt`, `hashes`); `Question.track()`, `Question.TECH_LEAD`, `refs.notes`.

## 4. Step 2, the context measures (on `main`)

- Every agent step's `step.issued` history detail gains `briefChars` and `briefLines`. A brief over `briefs.maxChars` (60,000 by default) adds a line to the step's message ("The brief is N characters, over briefs.maxChars M.") and a history event `brief.large` (detail `id`, `brief`, `briefChars`, `maxChars`). Nothing refuses.
- `aisdlc report --measures` gains `briefs` (per stage: `runs`, `totalChars`, `maxChars`) and `usage` (per stage, from the UI's usage lines: input, output, cache read, cache write tokens, AI credits).
- A usage line may carry `cacheTtlSeconds`, `cachePolicyTtlSeconds`, `cacheExpiresAt` when the engine reports them (`UsageLine` record, new last components).
- **Usage page (built):** a new section `id="brief-sizes"`, "Brief sizes", after the per-stage tables and before "Terminal runs": one row per stage (stage and its name, briefs, characters in all, largest, over the limit), or `id="no-briefs"` when there is none. Model attribute `briefs`, a `aisdlc.ui.web.usage.BriefSizes` (`rows()` of `Row(stage, name, briefs, totalChars, largest, overLimit)`, `empty()`). Pinned by `UsagePageTest.briefSizesAreShownPerStageWithTheOnesOverTheLimit`.

## 5. Step 3, knowledge (on `main`)

### 5.1 Workflow changes the screens must show

- **Microskills** (DD-28): short skill files from the team kit's `knowledge/` folder and from knowledge-only repos, gathered into a catalogue at `setup` and `update`. The engine matches them to a feature (before the first grilling round and before the planner) and to each task, puts their rules in the briefs, checks each task's diff for gaps, and has the reviewer check each `Must` rule.
- **The state gains `knowledge`** (null when the feature has none): `applied` (each matched skill: id, source, sha256, matchedBy, where, at, drift), `waivers` (id, reason, task, rule, at), `gaps`, `tasks` (per task: rules, uses, the skills in its brief with their origin `rule`, `planner` or `requires`), `reviews`, `newSinceClarifications`, `notices`.
- **`knowledge waive <id> --reason <text> [--task <task>] [--rule <Mn>]`** is human-only (DD-5): a feature waiver, a task waiver or a rule waiver. A breach of a `Must` rule is a blocking review finding until the developer waives that rule.
- **Stage-exit warnings:** **Next** (`state advance`) may now report warnings that never block (`knowledge-unlisted`; `check plan`'s knowledge warnings). The UI reads them from the last `state.advance` history entry.
- **The PR description** gains a `## Knowledge` part; the audit report gains section 11, "Knowledge".

### 5.2 Screens and routes step 3 added or changed (minimal, today's style)

- **New route:** `POST /r/{repo}/f/{feature}/knowledge/waive` (`aisdlc.ui.web.knowledge.KnowledgeController`), fields `id`, `reason` (required), `task`, `rule`, `back` (`clarifications`, `plan` or `progress`; anything else goes to Progress), `confirm`. Without `confirm=yes` it shows its own confirmation page (`templates/knowledge/waive.html`, model `WaivePage`); success is a 303 back with `?result=waived`; a refusal is 422 on the same page with the typed reason kept. Refused while a step runs. It calls `HumanActions.knowledgeWaive`.
- **Review page, `clarifications.md`** (`ReviewKnowledge`, fragment `templates/review/knowledge.html` `skill`): each applied skill beside its `## Knowledge applied` line, with how it matched, its source, where, any version drift, a "new knowledge since the clarifications" badge, and **Waive** (whole feature; `class="waive-skill"`, `id="waive-<skill>"`), or "waived: <reason>". Skills the record does not list: a panel `id="knowledge-unlisted"`.
- **Review page, `plan.md`** (fragment `task`): each live task's skills and their origin, **Waive for this task** (`class="waive-task"`, `id="waive-<task>-<skill>"`), the task's waivers; a panel `id="plan-warnings"` with `check plan`'s warnings and codes.
- **Progress** (`ProgressKnowledge`, `templates/progress/fragments.html` fragments `knowledge` and `rule-findings`): a "Knowledge" section per phase (`id="knowledge-<phase>"`): each task's skills with origin and a "changed since the build" badge, gaps (`class="task-gaps"`), waivers, and each open finding that cites a rule (`id="finding-<phase>-<id>"`) with **Waive this rule** (`class="waive-rule"`).
- **Timeline:** the badge "new knowledge since the clarifications: <ids>" on the current stage's row; a panel `id="advance-warnings"` after **Next**'s redirect (`advanced`, `overridden`, `complete`), and "They also warn:" beside a refused Next's failures (`id="next-failures"`).
- **A feature without knowledge shows none of this.** No stylesheet or script changed.
- **Engine calls the UI uses:** `HumanActions.knowledgeWaive(feature, id, reason, task, rule)`; `KnowledgeLayers.task(...)` per live task; `FeatureState.knowledge`. The UI repeats three small pieces of engine logic that are not public (a finding's rule pattern, the per-task `knowledge matches` loop, Next's warnings from history).
- **Tests that pin it:** `KnowledgeWaiveTest`, `KnowledgeScreensTest` (fixture `KnowledgeEnv`: a team kit with the five samples), `TimelineModelTest`, `SecurityTest`.

## 6. Step 4, the internal dependency map (on `main`)

- **Workflow:** when `deps.internalGroups` is set and the repo has a root `pom.xml`, the jar builds `.aisdlc/local/deps.md` (and `deps.json`) as a mechanical step at the end of stage 1 (after `input done`), and before quick mode's plan; it rebuilds it before a feature match when the POM changed. While it runs, the state's `mechanical` marker has kind "dependency map" and `step` is refused. New history events: `deps.built` and `deps.failed` (cause `infrastructure`; detail `moment`: `gather-inputs`, `quick-plan` or `feature-match`). A failure only warns.
- **Status:** `aisdlc status` shows "Dependency map not built ..." or "Dependency map partial: n missing ..."; `status --json` has a `depsMap` block (internalGroups, outcome, builtAt, artifacts, missing, cut, current, notBuilt). Nothing without `deps.internalGroups`.
- **Timeline (built):** one block under the title, `<p id="deps-map-badge"><span class="badge warn">dependency map not built</span></p>`, from the model attribute `depsMapNotBuilt` (`TimelineController`). Not shown for a partial map. Pinned by a `TimelineTest` case.
- **Commands** a screen could show later: `deps map`, `deps show`, `deps find <text|class>`; `doctor --probe` check 19 writes `deps.api`.

## 7. Step 5, the retro (on `main`)

### 7.1 Workflow changes the screens must show

- **Stage 12 is now "retro", and a feature is complete at 13** (modes `full` and `quick`). State schema 3 reads an old stage-12 state as 13. Use `Engine.isComplete`, `Stages.LAST` (12) and `Stages.COMPLETE` (13), never a literal number. Mode `understand` is unchanged (complete after stage 5; its retro runs on request).
- Stage 12 with no signal answers `done` ("nothing to review ... No model was called"). With a new signal it runs the `aisdlc:retro` agent. The suggestions land in `.aisdlc/local/retro/<feature>.md` and `.json`.
- **The state gains `retro`** (null until the first run): `seen` (signal keys), `runs[]` (step, issuedAt, reportedAt, signals, newSignals, keys, suggestions), `report`, `json`. The measures gain `retro {runs, suggestions, fromModelMemory}`; `status` has a retro line.
- `knowledge.flags`: the griller's flags (skill, says, but, where).

### 7.2 Screens and routes step 5 added or changed

- **Retro (new):** `GET /r/{repo}/f/{feature}/retro` (`aisdlc.ui.web.retro.RetroController`, page model `RetroPage` with `Item`, `SuggestionRow`, `RunRow`; templates `retro/index.html`, `retro/confirm.html`). Evidence gathered live through `RetroEvidence`; suggestions through `RetroService.readReport`.
- **Run again:** `POST .../retro/run`: a confirmation page without `confirm=yes`; 303 with `?result=nothing-new`, `agent-running` or `stage-started`; 422 on a refusal; refused while a step runs or any step is open. At stage 12 it is the runner's `start` (the timeline's **Run**); on a complete feature it calls `StepEngine.retro(feature, FRONT_UI)` and hands an agent answer to the runner's `resume`.
- **Timeline:** rows 0 to 12 (13 is complete, no row); row 12 (`li.stage[data-stage="12"]`) has `a.retro-link`. **Layout:** "Retro" in `nav.screens`, after "PR".
- **Hooks to keep** (tests and the UI run script use them): `#result`, `#refusal`, `#moving`, `#read-problem`, `#no-retro`, `#not-yet`; `section#run-again` with `form.retro-run` (action ending `/retro/run`, `data-confirm`, hidden `confirm`); `section#suggestions`, `#report`, `#no-suggestions`, `article.suggestion[data-suggestion]` (plus `from-memory`), `.badge.memory`, `pre.proposed#proposed-N`, `button.copy[data-copy="#proposed-N"]` (uses the existing `app.js`), `.evidence-key`; `section#evidence`, `#evidence-summary`, `li.signal[data-key]` (plus `new` or `seen`), `#no-signals`, `li.context-item[data-key]`, `#no-context`; `section#runs`, `table.runs tr[data-step]`, `#no-runs`; `form.confirm-form`.
- **Tests that pin it:** `RetroScreenTest`, `TimelineTest`, `TimelineModelTest`, `UiEndToEndTest` (all flows now pass stage 12 to 13; the full flow runs **Run again** with a fake retro agent), `FrontEndParityTest`, `UiRunScriptTest`.
- A retro run after completion shows on the Usage page under stage 13, "complete".

## 8. Step 6, linked features (on `main`)

### 8.1 Workflow changes the screens must show

- **A linked feature** is work in another repo for a home feature: `aisdlc start <feature> --linked-to <home repo path>#<home feature>`. The state gains `link` (`homeRepo`, `homeRepoId`, `homeFeature`, `at`), and the feature gets an input source `linked-<home feature>` (kind `technical`) with the home's TRs for this repo, its notes and its knowledge.
- **A home task may wait on a linked feature:** the plan's `Needs: <linked>#P<n>` or `#released`. `step` then answers `human`, action **`needs`** (in `Answer.HUMAN_ACTIONS`), with a message such as "build linked feature util-x, phase 1, first" or "release util-x, then confirm with aisdlc needs done <task>". **`aisdlc needs done <task> [--reason]`** is human-only (DD-5); the state gains `needs` (task, need, reason, at); history `needs.confirmed`.
- **Plan:** `Kind: scaffold`; `check plan` warns `needs-form` and `needs-unknown`.
- **Install step:** in a linked feature, after a phase's tasks are done and its last precheck is green, the jar runs a local Maven install once (`mechanical` marker kind `install`; history `install.ran`; a failure warns).
- **PR description:** a home feature's phase PRs gain "## Merge and release first", listing the linked PRs and whether they are merged.

### 8.2 Screens and routes step 6 added or changed (minimal, today's style)

- **Features list:** a linked feature's row shows `<span class="muted">linked to <home feature> in <home repo></span>` (`FeaturesController`, `features/list.html`, the row's `link` value).
- **Timeline:** a `needs` answer is a human box (`HumanKind.NEEDS`; `HumanControl` gains `task`) with the message and **Confirm**: `form.human-needs`, action ending `/human/needs-done`, fields `task`, `reason` (optional, `id="needs-reason"`), `confirm`, and a `data-confirm` text. The route is `POST /r/{repo}/f/{feature}/human/needs-done` (`TimelineController`): a confirmation page without `confirm=yes`; 303 with `?result=needs-confirmed` or `needs-unchanged`; 422 on a refusal; refused while a step runs. It calls `HumanActions.needsDone`.
- **Not built** (not in the spec): a link line on the timeline itself, and a status line for links. A redesign can add them.
- **Tests that pin it:** `TimelineTest`, `TimelineModelTest`, `FeaturesListTest`, `SecurityTest`.

## 9. Other changes this session that the redesign should know

- **`repos.json` leak fixed:** a CLI test wrote temp repos into the developer's real `%LOCALAPPDATA%\aisdlc\repos.json`. The 30 stale entries were removed (backup beside it). The features list therefore shows only real and eval repos.
- **The UI was seen running** on the earlier UI-run workspace, started with that workspace's own `aisdlc-ui.cmd --repo <its repo>` and `AISDLC_USER_HOME` set to its user home. That jar is the 1c build (before slice 2). Do not press Next, Resume or Run on an agent step there: it would call a model, and the laptop's credits are used up until 2027-01-01.
- An empty design canvas, "aisdlc UI redesign mock-ups", was made by the build session and then left; the redesign session's own canvas is the one to use.
