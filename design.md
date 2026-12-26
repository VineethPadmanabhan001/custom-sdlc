# Phase 4 design: the AI software factory (Shape C)

Date: 2026-12-12. Status: **approved by the user on 2026-12-12** (draft v3, with N-24 fixed). It was revised after an adversarial review by a fresh-context reviewer (section 12), and after the user's review rounds (section 13, which uses the IDs in `design-review-open.md`). Phase 5 (build) starts with the spike in section 9. **On 2026-12-14 the user approved a change** that adds technical requirements, a knowledge base and an internal dependency map (section 14, DD-26 to DD-32; D-070). Where section 14 differs from sections 1 to 8, section 14 holds.

Inputs: `context.md` (signed off), `decisions.md` (D-001 to D-049), `synthesis.md` (Shape C chosen, D-046), and the verified `analysis/` files.

**Version caveat.** Statements about Copilot CLI behaviour come from three sources: the CLI's own help (version 1.0.125, read 2026-12-12), docs.github.com, and the SDK source in `refs/copilot-sdk`. The VDI runs CLI **1.0.96**. Every CLI-dependent choice below appears in section 9, which says where it is settled. Code reaches the VDI only once, with the finished solution (D-054). So each choice still open at delivery has its fallback built in, and the solution's self-test picks the working one on the VDI (DD-25).

**Who the controls are for.** Agents are treated as helpful but fallible, not hostile. They may misreport a result, skip a step or take a shortcut.
- The two hard limits get prevention in several layers (DD-15): never merge or deploy (D-002, D-036), and no traffic beyond the allowed hosts (D-015).
- Workflow state gets prevention on the normal paths and detection on the rest.
- Agents run with the developer's own credentials. So these controls stop mistakes, not a determined attacker. For merging, the stop that cannot be stepped around is the enterprise branch policy on the base branch (DD-15).

Design decisions are numbered DD-1 onwards. On approval they were copied to `decisions.md` with the same IDs, so the references in this document still hold (D-050).

## 1. The shape in one picture

```text
Developer VDI (persistent, managed image)

  Copilot CLI (interactive)                Spring MVC UI (localhost)
    /aisdlc:next, /aisdlc:grill ...          Next button, live progress,
    the main session asks the questions      Q&A, reviews, progress, usage
          │ loads                                   │ loads (Copilot Java SDK)
          ▼                                         ▼
  ONE DEFINITION: platform plugin "aisdlc" (skills, agents) + team kit plugin;
  platform and team instructions inlined into each brief; repo instructions
          │ skills and per-repo guards run the jar  │ links the jar as a library
          ▼                                         ▼
  aisdlc jar: ingest, check, state, questions, precheck, commit, pr (stub)
          │ reads and writes
          ▼
  Service repo
    docs/aisdlc/contract/    committed: the service's pinned contract, deviation
                             patches and effective contract (DD-22)
    docs/aisdlc/<feature>/   committed: design chunks, findings, questions,
                             clarifications.md, plan.md, reviews, reports/
    .aisdlc/local/           not committed: machine state, written only by the jar
    code, tests

  Outbound only: Copilot endpoints, ADO Services (stubbed for now), Maven mirror,
  and the documentation allow list, through the jar only (DD-21)
```

- **DD-1. Work in Markdown, control in Java.** Skills, agents and instructions say *what to do*. The jar decides *where we are, what is next, whether a check passed and whether to escalate*. It also records facts itself rather than taking the agent's word for them.
- **DD-2. One jar, two ways in.** The CLI reaches the jar through the `aisdlc` command, from skills and hooks. The UI uses the same jar as a Java library. State, checks, escalation and the stage loops (DD-19) have one implementation.
- **DD-3. Agents write, the main session asks.**
  - **What runs where:**
    - The agents that do the thinking (griller, planner, builder, reviewer) run as **subagents** on their own models. They write their results to files through the jar.
    - The **main session** talks to the developer: the CLI chat, or the UI. It asks the questions from `questions.json` one at a time and records the answers.
  - **Why:**
    - In the CLI a subagent cannot ask the user anything, and a skill cannot choose its own model. The CLI docs say so (`analysis/copilot-cli.md`, agents and model use).
    - The same files drive the UI's Q&A screen, so both front ends share one mechanism.
    - Evals can grade the files by code.
  - **The main session's model:** whatever the developer uses; setup does not change it (DD-23). The main session only relays questions and runs commands, and every agent names its own model.
- **DD-19. The jar runs every stage's loop; both front ends carry out its answer** (user review comment R-2).
  - **The problem:** most stages repeat steps until something is true: grilling rounds, build tasks with retries and escalation, up to three review rounds. Written as skill text, that loop would exist only in the CLI. The UI would then need a second copy in Java, and the two could drift apart, which D-001 rules out.
  - **`aisdlc step`** answers "what is the single next step?".
    - It first does the mechanical steps itself: `precheck`, `task done` (tick and commit), pushes, and PR preparation.
    - It then returns the first step that needs a front end. Doing the mechanical steps inside `step` means no front end can skip them, and none needs to know them.
    - The answers come in five kinds:

    | Answer | Example | The CLI (the skill's driver) | The UI (the stage runner) |
    |---|---|---|---|
    | `agent` | Run `aisdlc:builder` (model `claude-sonnet-5.5`) on task P1-T3, with a brief in `.aisdlc/local/briefs/` under a random name | Hands the brief to that agent as a subagent | Opens an SDK session with that agent selected and the brief as the prompt |
    | `ask` | Ask the developer GQ-007, with its recommended answer | Asks in the chat and records the answer with `aisdlc questions answer` | Shows it on the Q&A screen |
    | `human` | Press **Next**; open the PR in ADO (DD-18); send the BA's questions out (DD-6); commit or stash changes first (N-10) | Tells the developer and ends its turn | Shows the action with its button |
    | `stop` | Task P1-T3 needs the developer after four failed attempts | Explains why and ends its turn | Shows the reason on the timeline |
    | `done` | The stage is complete | Says so; the developer moves on with **Next** | Shows the **Next** button |

  - **Reporting back** (N-4):
    - Each answer carries an ID and a one-time token. The token goes only to the front end that asked. It never goes into the brief, and the brief's file name is random.
    - The front end runs `aisdlc step --after <id> --token <t>` once it has carried the step out. Without the token the report is refused, so an agent cannot report its own step as done.
    - Asking `step` again while an answer is open shows the open step, without its token. A front end that lost the token runs `aisdlc step --abandon` (human-only) and asks again.
    - **What abandoning does to the agent's work** (N-20):
      - By default, `--abandon` saves the tree under the attempts ref and restores it, as a retry does (DD-4). This is not counted as a failed attempt.
      - `--abandon --adopt` keeps the tree and runs the usual checks on it, as if the step had been reported.

      Either way, the next `step` starts on a clean tree.
  - **One front end per step** (N-5).
    - An `agent` answer is leased to the front end that asked: the CLI or the UI, and its process.
    - If the other front end asks meanwhile, it is told the step is running elsewhere, and since when.
    - A lease lasts `steps.leaseMinutes` (default 240). When it runs out, the step counts as abandoned.
  - **Driver runs** (N-12, N-13).
    - A driver run starts with the first `step` and ends at a `human`, `stop` or `done` answer. The guards act during a driver run (section 4.4).
    - `aisdlc step --abandon` closes an open run at once, and `aisdlc status` shows an open run and its age.
    - `aisdlc watch`, run in a second terminal, shows what each agent of the live session is doing, step by step, as it happens (D-060). The UI shows the same in its live run panel.
    - A closed or expired run limits nothing, so a run that died never blocks normal Copilot in the repo. While a run is still open, every guard refusal names `aisdlc step --abandon` (N-20).
    - `aisdlc close <feature>` ends a dropped feature without a report. It removes the repo's guards if no feature is left.
  - **Before every `agent` answer** (N-10), `step` checks two things:
    - the working tree is clean, apart from the feature folder and the jar's local files;
    - the checked-out branch is the one the current phase expects.

    If either fails, it answers `human`: "commit or stash your changes first", or "switch to `aisdlc/order-status/p2`". So normal Copilot work between steps never lands in an agent's commit, and the builder never works on the wrong branch.
  - **Results come from files and checks, never from an agent's reply.** After each kind of run, the jar checks for itself:
    - after a builder run, it runs `precheck`;
    - after a griller round, it reads `questions.json`;
    - after a review, it reads the recorded findings;
    - after the planner, it runs `check plan`.
  - **Briefs:** the jar writes each agent's brief from a template. A brief holds the task, its files, the clarifications it relies on, and the last attempt's failure summary. Every agent gets the same hand-off in both front ends. Brief templates layer like other templates (DD-14).
  - **Stage boundaries:** `step` never crosses one on its own. Leaving a stage is always a `human` answer for **Next** (DD-5).
  - **What lives where:**
    - The jar holds the order of steps and the decisions, covered by ordinary unit tests.
    - The agent files hold how to do each piece of work: grilling, TDD, reviewing.
    - The skills become short drivers.
  - **The cost:** more Java in slices 1a and 1b. The skills no longer describe their stage on their own; section 2 and the jar's documentation describe each stage's sequence once.

## 2. The first-slice workflow, stage by stage

All gates are off at the start (D-022). The developer moves the workflow on with the UI's **Next** button or the CLI's `/aisdlc:next`.
- Both call `aisdlc state advance`, a human-only command (DD-5). In the CLI the developer approves it at the permission prompt; that approval is the CLI's equivalent of the click.
- If a stage's exit check fails, `advance` **warns** and records an override when the developer goes on (DD-8).
- Inside a stage, `aisdlc step` decides each next step for both front ends (DD-19).

| # | Stage | Who does it | Model | Outputs (in `docs/aisdlc/<feature>/` unless stated) | Exit check (jar; warns by default) |
|---|---|---|---|---|---|
| 0 | **Start** | jar `aisdlc start` | none | Feature folder; branch `<prefix>/<feature>/plan` (one branch in `quick` mode, DD-24); local state; the repo's guards (DD-23) | Folder and branch exist |
| 1 | **Gather inputs** (DD-26; before that, "Ingest") | jar `aisdlc ingest` for the design, `aisdlc input add` for other documents, `aisdlc note add` for the developer's notes. The stage ends when the developer runs `aisdlc input done` | none | `design/design.md`; `design/chunks/<heading-slug>.md` (stable IDs, DD-12); `design/images/`; `design/manifest.json` (file hash, chunk and table-row hashes). Also `inputs/<name>/` for each extra document, `notes.md` (DN-001...), and the dependency map in `.aisdlc/local/deps.md` (DD-29) | Every heading and table accounted for; images listed for a human description |
| 2 | **Pin contract** | jar `aisdlc contract pin` | none | The service's contract folder, `docs/aisdlc/contract/` (N-11): `<name>.yaml` and `pin.json` (repo, path, commit). Later, unless contract tests are `off`: `deviations.yaml` and the generated `<name>.effective.yaml` (DD-22) | File parses as OpenAPI |
| 3 | **Contract check** | jar `aisdlc check contract` | none | `findings.md` and `findings.json` (F-001...): differences between the design's final API mapping table and the pinned contract (names, enum values, types and formats, required fields) | Runs to completion. Findings feed stage 4; they are not a pass/fail |
| 4 | **Grill** (in rounds) | `aisdlc:griller` subagent writes each round's questions; the main session asks the developer one at a time; BA and API-designer questions go out through the export (DD-6) | Opus (griller) | `questions.md` and `questions.json` (GQ-001...): question, why it matters, recommended answer, who should answer, whether it blocks, its stakes (high, medium or low), the answer in the answerer's own words, source, status (R-17, R-18) | No blocking question is open; any carried as an assumption is recorded as an override (DD-11). Non-blocking ones may stay open as assumptions |
| 5 | **Clarifications record** | `aisdlc:griller` | Opus | `clarifications.md`: clarifications, corrections to the design, **deviations from the contract** (each with an owner and the side the answer chose, DD-11), assumptions (recommended answers accepted while the real answer is awaited), deferred items, and the requirement list traced to the design's own IDs (FR-01...). Acceptance scenarios are optional (`clarifications.scenarios`, off by default). This record is the working spec: the build follows it, not the not-yet-updated design or contract | Every finding resolved or carried as an assumption; every deviation has an owner; when contract tests are on, every deviation patch applies cleanly to the pinned contract (DD-22) |
| 6 | **Plan** | `aisdlc:planner` | Opus | `plan.md`: phases (one PR each); tasks with files, the requirements they cover, the clarifications and assumptions they rely on, and their tests; how each deviation is handled; risks; a table of deferred and waived items | Every requirement is covered by a task or waived; every deviation is handled as its answer or assumption says; phases and tasks well formed |
| 7 | **Plan PR** | jar `aisdlc commit`, `aisdlc pr open --kind plan` | none | Commit of the feature folder, with the AI trailers and the audit report `reports/plan.md` (N-3); plan branch pushed by the jar; PR opened by the developer in ADO from the jar's prepared link and text, then recorded (DD-18) | PR number recorded |
| 8 | **Build phase N** (one pass per phase) | `aisdlc:builder`; `aisdlc:builder-opus` after two failed attempts on a task | Sonnet, escalating to Opus | Code and tests on `<prefix>/<feature>/pN`, stacked on the branch below (D-027, DD-10). After each builder attempt the step loop runs `precheck`; when it is green, the loop ticks the task in `plan.md` and commits it (DD-4, DD-19) | Every task in the phase is done |
| 9 | **Review phase N** | `aisdlc:reviewer` (fresh context; reads the phase diff, the plan and the clarifications) | Sonnet | `reviews/pN.md`; findings recorded with `aisdlc review record`; fixes by the builder; at most 3 rounds per phase | No open blocking finding; after 3 rounds the phase stops for the developer |
| 10 | **Phase PR** | jar `aisdlc pr open --kind phase` | none | The phase's audit report committed (N-3); phase branch pushed by the jar; PR targeting the branch below it, opened by the developer in ADO and recorded; retargeted by hand after a merge (DD-10, DD-18) | PR number recorded |
| 11 | **Finish** | jar `aisdlc report` | none | Nothing new to commit, because each PR already carries its audit report (N-3). `aisdlc report --measures` builds the pilot measures from the local state, at any time, including after the merges they need:<br>• lead time, split into agent work, hand PR steps, and waiting for review and merge;<br>• PR outcomes, and every commit after each PR opened, split into agent and human;<br>• counts of findings, questions, attempts, escalations, overrides and revisions;<br>• the mode, skipped stages and hand tasks (DD-24).<br>`--export` writes them to a file to keep (D-039, D-041) | Every phase has a PR |
| 12 | **Retro** (DD-32) | `aisdlc:retro`, only when the jar's evidence holds a signal | Sonnet | `.aisdlc/local/retro/<feature>.md` (not committed): suggested changes to the microskills, each with its evidence | None. With no signal the stage is `done`, and no model is called |

**Two requirement tracks, and knowledge** (section 14).
- Stage 4 has a functional run and, while the technical track has work, a technical run (DD-27).
- Stage 5's record adds the technical requirements (TR-01...) and the knowledge applied.
- Stage 6's tasks name the microskills they use (`Uses`), and may wait on a linked feature (`Needs`, DD-30).
- Stage 9 also checks each `Must` rule of the microskills a task used (DD-28).
- Stage 6 ends with the plan review: a reviewer reads the plan once, and the planner answers its findings once. It warns and never blocks. `review.code: off` leaves stage 9 without a reviewer (D-095, section 20).

**Human approval.** With gates off, humans approve only by merging PRs in ADO under the enterprise branch policy (D-035). Agents never merge (D-036).

**Gates: designed now, built after the pilot (D-022).** The pilot builds only the hook point in the state machine; each gate reads as open. When a team switches gates on later:
- **Spec gate:** stage 5 opens a `--kind spec` PR (clarifications, findings, questions), and stage 6 waits for its approval. In the pilot, the spec PR itself already exists, as a plain PR opened by hand (DD-18), for example at the end of `understand` mode (DD-24). Only the waiting is built later (N-17).
- **Plan gate:** stage 8 waits for the plan PR's approval.
- **Phase gate:** each phase waits for the approval of the PR below it.

A gate passes only on an ADO PR approval, as reported by the ADO adapter (D-020).

**DD-4. The jar records results; agents cannot claim success.**
- **Two ways to run tests, and only one is counted** (user review comment R-6):
  - `aisdlc test [<selector>]` runs chosen tests at any time and is **never counted**. Its `--expect-fail` form is the test-first red step: it records that the new test failed before the code existed, as evidence for the report. It warns if the test already passes, because then the test probably does not test the change.
  - `aisdlc precheck` runs the full check (build, unit tests, contract tests). It records the result with a hash of the working tree. The step loop runs it once per attempt, after the builder hands the task back (DD-19). Agents never report build results themselves.
- **What counts as a failed attempt:** a red `precheck` run by the step loop after a builder attempt.
  - Running `precheck` again on an unchanged tree, with no new attempt in between, returns the earlier result and is not counted twice.
  - **An attempt that changes nothing fails** (N-1).
    - `task done` requires a change from the commit the task started on, touching at least one file the task lists.
    - An attempt that leaves the tree as it was counts as a failed attempt.
    - An attempt that changes only files the task does not list is shown to the developer to accept.
  - **Infrastructure failures are not the builder's** (N-6).
    - A precheck that fails before compiling is recorded as `infrastructure` and not counted. Examples: Maven cannot resolve dependencies, the mirror is unreachable, the JVM crashes.
    - `step` then answers `stop`, with the error.
    - Compile and test failures do count.
  - **A flaky test:** `aisdlc precheck --force` (human-only) runs again on an unchanged tree, and its result replaces the earlier one.
  - A `precheck` run any other way, by the reviewer or by hand for example, is recorded but never counted against a task.
- **The tree hash** covers the working tree, new files included, minus git-ignored files and minus the feature's documents (`docs/aisdlc/<feature>/`, `plan.md` included), which tests never read (N-6).
  - So ticking a box, or importing a BA's answer mid-build, never changes what was checked.
  - The service's contract folder (N-11) stays in the hash, because the tests read it.
- **`aisdlc task done` does the check, the tick and the commit in one step.** The step loop runs it after a green `precheck`.
  - It refuses unless the last `precheck` on the current tree was green.
  - It then ticks the task in `plan.md` and commits the code together with `plan.md`, adding the AI trailer.
  - Because nothing can change between the check and the commit, every agent commit of code is a tree that passed `precheck`.
  - Contract tests validate against the effective contract, so a declared deviation never makes them fail (DD-22).
- **Other code commits**, such as review fixes, go through `aisdlc commit`, which the step loop runs after a green `precheck`. It refuses to commit code changes unless the last `precheck` on the current tree was green. Commits that touch only the feature folder need no `precheck`, and nor does the jar's own commit of a contract change made in the middle of a build (DD-20, N-19).
- **Escalation:**
  - After the second failed attempt, the next `step` answer hands the task to `aisdlc:builder-opus`, or to the team's `agents.build-escalation`.
  - After two more failures on the Opus agent, `step` answers `stop`: the task needs the developer.
- **Review fixes count like tasks** (N-7; this keeps D-011, under which a failed review counts as a failure).
  - After each review round with blocking findings, the builder gets one fix attempt. The loop runs `precheck`, and commits through `aisdlc commit` when it is green.
  - A red precheck, or a blocking finding that survives the next round, counts as a failed attempt for the phase's fixes.
  - After two failures, the fixes go to the Opus builder. After two more, or after 3 review rounds, the phase stops for the developer.
- **How the reviewer proves a finding** (R-26):
  - with a test run (`aisdlc test`);
  - or, for what no test can show (an ignored clarification, say), with a file-and-line reference against a named requirement or clarification.

  It records each finding with `aisdlc review record`.
- Every retry changes something: a fresh context, a stronger model, or a smaller task. A smaller task means splitting it in a revise run, which the developer chooses after a `stop` (DD-20). Never retry unchanged (aiworkspace `tribunal`, Superpowers, pstack).
- **Each retry starts clean** (R-19).
  - Before a retry, the jar saves the failed attempt under `refs/aisdlc/attempts/<task>/<n>`, and restores the tree to the commit the task started from.
  - The next brief carries the failed attempt's diff summary and its precheck output. The next agent learns from it without inheriting a broken tree.
  - The guard refuses `git reset --hard`, `git clean`, and checkouts or restores of the whole tree by agents.
- **Escalation in the CLI:** the driver hands each attempt to the agent the `step` answer names.
  - Every `agent` answer also names its model.
  - If the spike shows the CLI ignores an agent's `model`, the driver asks the developer to switch with `/model <that model>`, and to switch back afterwards (D-045).
  - The same fallback covers each stage's starting model.

**DD-5. Human-only commands.**
- **Which commands:** `state advance`, `questions import` (answers from non-developers), `check ... --override`, the approval setting in the ADO stub, `plan revise` (DD-20), `state skip`, `task done --by-hand` and `mode` (DD-24), `precheck --force` (DD-4), `step --abandon` and `step --abandon --adopt` (DD-19), `knowledge waive` (DD-28) and `needs done` (DD-30), and, in the pilot, `pr record` and `pr merged` (DD-18).
- **In the UI** they are buttons. The UI's permission handler refuses them when an agent tries to run them.
- **In the CLI** the `guard-shell` hook answers `ask` for them, so the developer approves each one at the prompt.
- **Who runs them in the CLI:** only the main session (the `next` skill) or the developer, never a subagent. So their prompts appear where the developer is typing. How prompts behave inside subagents is spike item 15.
- **CLI fallback:** if `ask` does not prompt under "allow all" on 1.0.96 (spike), the hook denies the command, and the developer runs it in a terminal.
- **Answers given in chat:** the main session records them with `aisdlc questions answer`, which always records the source as "developer, in chat" and keeps the developer's words as given. The main session never decides that a question is settled. The griller's next round reads the answers and sets each status: answered, needs a follow-up, or carried as an assumption (R-17). An answer from a BA or API designer arrives only through `questions import` or the UI's Q&A screen, both run by a human. So no agent can record an answer in someone else's name (D-040).
- **Detection:** the jar keeps a hash of the state it last wrote. `aisdlc check state` reports a state file changed outside the jar, and checkboxes that do not match the recorded results.

**DD-6. Grilling with non-developers.**
- The griller tags questions only a BA or API designer can answer.
- `aisdlc questions export --format md` writes them to a short document for the developer to send. Word output is added when a pilot user asks for it (D-040).
- `aisdlc questions import` reads the returned file and records who answered.

**DD-7. No agent blocks waiting for a human.**
- Each agent run writes its files and ends. The next run picks up from the files.
- Review pages and the Q&A screen write to files. They do not wait inside an agent's call (Plannotator moved away from blocking for the same reason; see `analysis/plannotator.md`).
- **Revising after review:**
  - Review comments go to `reviews/<artefact>.md`.
  - When the stage that produced an artefact runs again, `step` first returns an `agent` answer to revise it, and the brief carries the open comments. For `plan.md` after the plan PR opens, this is a revise run (DD-20).
  - The UI's **Send back** button re-runs that stage. In the CLI, the developer runs the stage's skill again.

**DD-8. Exit checks warn by default.**
- A failed exit check never blocks a click: `advance` shows what failed and records an override (who, when, which check).
- A team can make a check blocking with `checks.<stage>.blocking: true`.
- This keeps "UI clicks should be enough" (decisions.md, round 4 follow-up; D-022) and "nothing locked" (D-036).

**DD-24. Use part of the workflow** (the user's request with R-8). A feature need not run every stage.

| Mode (`aisdlc start --mode`) | Stages | For |
|---|---|---|
| `full` (the default) | 0–12 | A new API, or a large change made from a design document |
| `understand` | 0–5, then an optional spec PR, opened by hand (DD-18) | Grilling a design and producing the clarifications record, with no code. It can continue into `full` later (N-17) |
| `quick` | First, one question: does this change the API? If yes, the contract steps run first: pin, then a short griller run for any deviation (N-11). Then a short plan from a one-line description, build, review and one PR | A small change: a bug fix, a new field, a mapping change. One branch and one PR hold the short plan and the code |

- **Skipping a stage:** `aisdlc state skip <stage>` (human-only) skips any stage. The skip is recorded with its reason, like an override (DD-8). For example, with no design document, a developer skips ingest and grilling and plans from a description.
- **Doing a task by hand:** `aisdlc task done <task> --by-hand` (human-only) ticks a task the developer did themselves.
  - It still needs a green precheck on the tree.
  - Its commit carries no AI trailer, so the audit record stays true (D-042).
  - If an agent made attempts on the task first, the task is recorded as "agent-started, finished by the developer", and its commit carries `AI-Assisted: partial` (N-17, R-14).
- **From `understand` to `full`:** `aisdlc mode full` (human-only) continues a feature started in `understand` mode, without starting again (N-17).
- **Normal Copilot alongside:** between driver runs, the developer can use plain Copilot in the same repo (DD-23). The jar notices changes to its own files at the next step (DD-20). `step` refuses to start an agent on a dirty tree or the wrong branch (DD-19, N-10).
- **Inputs, knowledge and the retro in each mode:** section 14 says what each mode gets (DD-26, DD-27, DD-29, DD-32). Stage 12, the retro, runs in every mode, and calls a model only when there is something to learn.
- **Measures:** the measures record the mode, the skipped stages and the hand tasks, so the pilot measures compare like with like.

## 3. Repository layout and state

```text
<service repo>/
  .aisdlc/config.yaml                 repo (domain) configuration, committed
  .aisdlc/local/                      machine state, lock, guard.json; excluded through
                                      .git/info/exclude, so the repo's .gitignore is untouched
  .github/copilot/settings.local.json the repo's guards and permission rules; excluded the same way (DD-23)
  .github/copilot-instructions.md     repo instructions (domain level)
  .github/instructions/*.instructions.md   path-specific rules (applyTo)
  docs/aisdlc/contract/               the service's contract, shared by all its features (N-11)
    <name>.yaml  pin.json             the pinned contract, and where it came from
    deviations.yaml                   deviation patches, each naming its feature
    <name>.effective.yaml             generated: the pinned contract plus the patches (DD-22)
  docs/aisdlc/<feature>/
    design/design.md  design/chunks/  design/images/  design/manifest.json
    inputs/<name>/                    each extra document: chunks and a manifest; written only by the jar (DD-26)
    notes.md                          the developer's notes, DN-001...; written only by the jar (DD-26)
    knowledge-flags.json              the griller's flags for the retro (DD-32)
    findings.md  findings.json
    questions.md  questions.json
    clarifications.md
    plan.md                           phases and tasks; boxes ticked only by the jar
    reviews/
    reports/                          one audit report per PR (N-3)
```

**DD-9. `plan.md` is committed; machine state stays local.**
- **`plan.md`** holds the phases and tasks with checkboxes. It is committed with each task's code (D-019).
  - On stacked branches, each phase branch adds ticks for its own tasks only, so the branches merge cleanly.
  - Once the plan PR is open, `plan.md` is locked. Agents may change it only in a revise run that the jar opens for a recorded reason (DD-20).
- **`.aisdlc/local/<feature>.json`** holds everything that changes often:
  - stage, attempts, precheck results with tree hashes, escalations and overrides;
  - PR records, timestamps and SDK session IDs;
  - open steps, with their tokens and leases (DD-19).
- **Writing the state file:**
  - Both front ends use the same file, so the CLI and the UI can work on one feature.
  - There is one writer at a time: a lock file, a write to a temp file then a rename, and a revision number checked on each write.
  - Because nothing committed changes on every agent stop, the working tree stays clean.
- **If the local file is lost,** `aisdlc state rebuild` restores the stage and tasks from `plan.md` and the branches. Attempt counts and timestamps are lost, and the report says so.
- **The audit record** (N-3). Each PR carries its audit report, `reports/<branch>.md`, committed by `aisdlc pr open`. It holds:
  - the attempts, escalations and overrides;
  - the plan revisions;
  - the assumptions relied on;
  - the contract deviations;
  - the requirement-to-test map for QA.

  So the audit record (D-042) does not depend on the local file.
- **The measures** (D-041) are built from the local state by `aisdlc report --measures`, at any time, including after the merges they need. They would be lost with the local file, so `--export` writes them to a file to keep.

**DD-20. Changing the plan after the plan PR opens** (user review comment R-3).
- **The lock stays.** Once the plan PR is open, no agent edits `plan.md` except in a **revise run** that the step loop opens for a recorded reason. This still stops the builder from quietly rewriting the plan to match what it built.
- **The same lock covers `clarifications.md` and the contract deviations** (N-9).
  - After the clarifications stage, they change only in a griller run that the jar opens for a recorded reason: an answer, an accepted assumption, or a mismatch the builder raised.
  - A builder that finds the code and the contract disagree raises it with `aisdlc questions add`, and it reaches the developer as an `ask`.
  - The builder never edits either file.
- **A contract change in the middle of a build** (N-19). A late answer can add a deviation while code built on the old contract exists. Three rules would then meet: the clean-tree check, the green-precheck rule, and code that is red against the new effective contract. So:
  - at the end of the griller run that changed them, the jar itself commits `deviations.yaml` and the regenerated effective contract, without a `precheck`;
  - it records the branch as "red until task X", where task X is the follow-up task the revise run adds (DD-20);
  - that follow-up task is the next step, and its attempts count as usual. The branch is green again when it is done.
- **Three reasons open a revise run**, and each is recorded:

  | Reason | Who triggers it | Recorded |
  |---|---|---|
  | Review comments on the plan (DD-7). With gates off they arrive on the plan PR | The developer brings them into `reviews/plan.md`, on the UI's review page or by hand, and asks with `aisdlc plan revise` (human-only) | The comments, and the developer |
  | A late answer that differs from the assumption the plan used (DD-11) | The jar, when the person recording the answer marks it "different", or when the griller's short check finds it differs (N-17) | The question ID, and who answered |
  | A task too big to finish (DD-4). After a `stop`, the developer chooses to split it | `aisdlc plan revise --split <task>` (human-only) | The task, its failed attempts, and the developer |

- **How a revise run works:**
  - `step` returns an `agent` answer for the planner, with the reason in its brief. For that run only, `guard.json` allows edits to `plan.md`.
  - When the run ends, the jar checks the change before accepting it:
    - ticked tasks are unchanged, because done work is history;
    - no tick was added or removed, because ticks belong to the jar;
    - every new or changed task names this run's reason;
    - `check plan` passes (it warns by default, DD-8).
  - The jar then adds an entry to the revision log at the end of `plan.md`: date, reason, who asked, and the tasks added, split or changed.
- **Edits outside a revise run are caught.**
  - At each `step`, the jar compares `plan.md` with the version it last accepted.
  - A change the jar did not open answers `stop`, showing the difference. The developer either keeps it, recorded as a revision, or reverts it.
  - This also covers the case where guards do not fire inside subagents (spike item 14).
- **Where changes are committed:**
  - Before the plan PR opens, they go on the plan branch.
  - After it opens, every change to the feature's documents (plan, clarifications, questions, findings) is committed on the branch at the top of the stack: the phase being worked on. As a result:
    - a late answer never forces a rebase of the branches below;
    - tasks already done in lower phases are never edited; follow-up work goes into the current or next phase (DD-11);
    - each phase PR's description lists what changed in the plan and the clarifications since the PR below it, taken from the revision log, so reviewers see how the plan moved;
    - the plan PR shows the plan as first agreed. The final plan is on the last phase branch, and the audit reports list every revision.

**DD-10. Stacked branches.**
- **Branch names:** `<prefix>/<feature>/plan`, `<prefix>/<feature>/p1`, `<prefix>/<feature>/p2` and so on.
  - The prefix comes from configuration (default `aisdlc`), so it can fit any enterprise branch policy (D-035).
  - The plan branch ends in `/plan` because git cannot hold both `a/b` and `a/b/c`.
- **Stacking:** p1 branches from the plan branch, and each later phase from the one before it (D-027). Each PR targets the branch below it.
- **`aisdlc restack`:** rebases the chain after a fix lower down. It force-pushes with lease, and only the feature's own branches.
- **`aisdlc restack --onto <target>`:** handles a merged PR below, squash merges included.
- **`aisdlc pr retarget`:** points the next PR at its new base. In the pilot it prints the step for the developer (DD-18).
- **Who runs them:** the developer, when a human review asks for changes lower in the stack. The skills do not run them automatically.
- **Life of a stack** (R-10). The base branch is `main` by default (`branches.base`).
  1. Each PR targets the branch below it. Reviewers can review them in any order.
  2. Merge from the bottom: the plan PR into `main` first, under its branch policy.
  3. Before completing the next PR, move it onto `main`: `aisdlc restack --onto main`, then retarget it in ADO (DD-18). It then merges under the same policy.
  4. Never complete a PR whose target is another phase branch. Phase branches have no branch policy, so no reviewer would be required. `aisdlc pr status` warns if one was completed.
  5. If ADO deletes a merged PR's source branch, the PR above loses its target. Retargeting first avoids that. What ADO does otherwise is checked in spike item 12.
- **Fixing a phase after human review** (N-2). Comments on a phase PR arrive in ADO.
  1. The developer brings them into `reviews/<branch>-pr.md` and runs `aisdlc fix --phase p1`.
  2. `step` switches to that branch; the tree must be clean (N-10).
  3. The builder gets the comments in its brief.
  4. The loop runs `precheck`, and commits through `aisdlc commit` when it is green.
  5. `step` then answers `human`: run `aisdlc restack`, so the phases above pick up the fix.

  6. The jar refreshes the phase's audit report, `reports/<branch>.md`, in the same commit, because the fix adds attempts after the report was first committed (N-23).

  These fixes count as rework after the PR opened (N-3).

**DD-18. In the pilot, developers open PRs by hand** (the user's decision, R-1). The ADO adapter stays a stub for the pilot; the real integration comes after it (section 8). The stub does everything git can do, using the developer's existing git sign-in to `dev.azure.com`, and hands the developer the rest, step by step:

| Step | What the jar does | What the developer does in ADO |
|---|---|---|
| **Open a PR** (`aisdlc pr open`) | • Pushes the branch.<br>• Writes the PR title and description to `.aisdlc/local/pr-<branch>.md`: what the PR covers, the assumptions it relies on, the contract deviations (the effective contract's differences from the pinned one), and the AI-assisted marker with the list of tasks. A squash merge that drops commit trailers therefore keeps the record in the PR (R-14).<br>• Commits the branch's audit report, `reports/<branch>.md` (N-3).<br>• Prints a link to ADO's "create pull request" page with the source and target branches filled in. The link is built from the repo's remote URL | 1. Open the link.<br>2. Paste the title and description.<br>3. Create the PR.<br>4. Record its number: `aisdlc pr record <number>` |
| **Retarget** after the PR below merges | `aisdlc restack --onto <target>` rebases and force-pushes the feature's own branches with lease. It then prints which PR to retarget, and to which branch | 1. In that PR, change the target branch.<br>2. Run `aisdlc pr record <number> --retargeted` |
| **Merge** | Nothing: agents never merge (D-036).<br>`aisdlc pr status` fetches and looks on the target branch for ADO's default merge message ("Merged PR <id>:"). That gives the merge and its time | Merge under the branch policy. If the merge is not detected, for example because of a custom message, record it: `aisdlc pr merged <number>` |
| **Outcome**, for the "accepted output" measure | Counts every commit added after the PR opened, and the lines it changed, split into agent fixes (with the trailers) and human fixes (N-3) | At merge, record the reviewers' verdict: `aisdlc pr merged <number> --outcome as-is\|minor\|major\|abandoned` |

- `pr record` and `pr merged` are human-only (DD-5).
- In the UI, a PR panel offers the same steps: an **Open in ADO** link, copy buttons for the title and description, and fields for the PR number and the outcome. The VDI's browser can reach `dev.azure.com` (D-015).
- **Lead time includes this hand work.**
  - For each PR, the report splits the time into three parts: agent work, the hand steps (from the jar preparing a PR to the developer recording it, plus retargeting), and waiting for review and merge.
  - Once the real ADO integration does the hand steps, pilot lead times will overstate what the framework costs. Past work, which the baselines come from (Q-036), had hand-made PRs too.
- **After the pilot,** the in-house tool plugs in behind the same commands. `pr record` and `pr merged` then fill themselves in, and the recorded data keeps the same shape, so measures stay comparable.

**DD-11. Build from the clarifications; never wait for the spec to be updated** (the user's rule, 2026-12-12).
- **The clarifications record is the working spec.** When a designer, BA or API designer answers a question, the developer builds from that answer at once. Updating the Confluence design or the contract is the owner's job, done in their own time, and the workflow never waits for it.
- **Unanswered questions don't block either.** The developer accepts the griller's recommended answer as an assumption and moves on. Each PR lists the assumptions its code relies on.
  - This includes questions the griller marks blocking: the developer may carry one as an assumption too (N-21).
  - It is recorded as an override (DD-8), and listed first in each PR, with its stakes.
- **When an answer arrives late** and differs from the assumption. The person recording it marks it "as assumed" or "different"; when unsure, the griller checks it in a short run (N-17). Then:
  - the jar lists the plan tasks and PRs built on it (each task names the clarifications and assumptions it relies on);
  - the jar opens a revise run, in which the planner adds a follow-up task to the current or next phase (DD-20).
- **Contract deviations follow the same rule.** Each one records which side the answer chose:

  | Answer | What gets built | Contract tests |
  |---|---|---|
  | The contract is right | The contract | They validate against the pinned contract. The design document gets a correction note for its owner |
  | The design is right; the contract will change | The clarification | A patch for the deviation makes the **effective contract** match the answer. The tests validate against it, so the agreed answer is tested and nothing is switched off (DD-22) |
  | No answer yet | The recommended answer, as an assumption | As the recommended answer implies: a patch, marked as an assumption, if it says the design is right |

- **No hidden switch-offs:** checked from the test results, not the source (DD-22).
- **When the owners catch up:**
  - Pinning a newer contract (`aisdlc contract pin`) applies the patches again (DD-22). A patch the new contract already includes is dropped, and its deviation is marked `incorporated`. A patch that no longer applies becomes a new finding.
  - Re-ingesting an updated design (DD-12) marks the clarifications the design now includes as `incorporated`. Anything that still differs becomes a new finding.
- **With contract tests `off`** (D-049), the third column does not apply. Deviations are recorded in `clarifications.md` and listed in each PR description only (DD-22).
- **Why contract tests are the only special case:** they are the only automated check of the code against the original spec. The effective contract keeps them checking the agreed answer (DD-22). The design document has no automated test, so an out-of-date design document blocks nothing.

**DD-22. Contract tests: a validator, and an effective contract** (user review comment R-7).
- **Configurable** (the user's request, D-049). `contract.tests` takes one of three values:

  | Value | What happens |
  |---|---|
  | `on` (the default) | Everything described below |
  | `report` | The contract tests run, but a violation is recorded instead of failing the build. The generated base class writes it to a report, so neither `precheck` nor the pipeline goes red. `precheck` lists the violations, and the PR shows them. The builder's brief lists the violations in its task's operations, and it gets one attempt to fix them, never counted as a failure (N-22). This suits a team that has never had contract tests (Q-038) |
  | `off` | No contract-test setup is generated, no patches are written, and there is no effective contract. Deviations stay in `clarifications.md` and the PR description (DD-11). Pinning the contract and checking the design against it (stages 2–3) still run, because grilling needs them |

  - **Where it is set:** in `platform.yaml` only. For now, teams and repos cannot override it (the user, 2026-12-12); this is revisited after the pilot. The jar ignores the key in `team.yaml` and `.aisdlc/config.yaml`, and `doctor` warns if it finds it there.
  - **The pipeline:** the generated setup writes the mode into the service's test resources, so the pipeline behaves the same way as `precheck`.
  - **Switching to `off` later** does not delete tests already generated into a service. The team decides whether to remove them.
  - **What `off` gives up:**
    - the only automated check of the code against the spec (DD-11);
    - the strongest evidence for the "fewer late requirement defects" measure.

    Each PR description, and the measures, state the mode used.
- **A validator does the judging, not assertions the agent writes.**
  - Contract tests call the API with test scenarios. A validator library checks every request and response against the contract file.
  - The agent writes the scenarios, but it cannot bend the judgement.
  - The validator is Atlassian's `swagger-request-validator` (Apache 2.0; the licence is checked again when it is added). It reads both Swagger 2.0 and OpenAPI 3.0 files. OpenAPI 3.1 is checked if a spec uses it.
  - Whether it works with Spring Boot 4 and Java 25 is spike item 17. If it does not, a thin adapter of our own calls the validator's core, which does not depend on Spring.
- **No framework artefact in the services** (N-15).
  - The teams have no contract tests today (Q-038). When a service has none, the first task of phase 1 adds them.
  - That task adds a test-scope dependency on the validator. It generates a base test class and a coverage recorder into the service's test sources, from a template in the platform files, so teams can layer their own (DD-14; slice 1b O-38).
  - So a service that used the framework once does not depend on it. Its tests keep working for developers who never use the framework, and in the pipeline.
- **What it costs:**
  - **For the framework, once:** the template, the patching and the reading of test reports add about a week to slice 1b (section 8).
  - **For each service, once:** the validator dependency and the generated base class and recorder, added by the first task.
  - **For each feature:** a few scenario tests per endpoint, written by the builder. The evals measure the extra AI credits.
  - **For each build:** seconds. The validator loads the contract once and checks each call in memory, inside the normal `mvn verify`, so the pipeline needs no change.
  - **For people:** reading the deviation list in each PR. The first features may also turn up defects in the Swagger files themselves. Those go to the API designers as findings, which is part of the point.
- **Coverage, so the happy path alone cannot pass.**
  - The generated recorder notes which operation and which response code each validated call hit.
  - `precheck` reports every operation, and every documented response code, that no test exercised.
  - Each phase is judged only on the operations its tasks name. The last phase is judged on all of them (N-17).
  - This warns by default; a team can make it blocking (DD-8).
- **The effective contract.** A deviation never switches a test off.
  - **Patches:** each deviation whose answer, or accepted assumption, says "the design is right" carries a patch. A patch is a list of JSON Patch operations (RFC 6902) on the pinned contract. Patches are kept in the service's `docs/aisdlc/contract/deviations.yaml` (N-11). Each records its deviation ID, its feature, its clarification, who answered, and the contract locations it may touch. The griller writes its patches to `docs/aisdlc/<feature>/deviation-patches.yaml`, inside its feature folder; the jar checks them and merges them into `deviations.yaml`, which only the jar writes (slice 1b O-1; this keeps the griller's writes inside the feature folder, section 4.4).
  - **Generating the file:** the jar applies the patches to the pinned file and writes `docs/aisdlc/contract/<name>.effective.yaml`. The contract tests validate against that file.
  - **Merges:** entries in `deviations.yaml` are keyed by ID, so two features' additions merge cleanly. A merge conflict in the generated file is settled by generating it again (`aisdlc contract effective`).
  - **Example, deviation C1:**
    - move `/components/schemas/OrderStatus/properties/orderNumber` to `.../orderId`;
    - update the schema's `required` list to match.
    - Every other check on the endpoint stays on, and the agreed field name is itself tested.
  - **Patches the jar refuses** (N-9):
    - any patch that does not belong to a declared deviation with an owner and an answer or assumption;
    - any operation outside the contract locations (JSON Pointers) that its deviation lists. A patch for one renamed field cannot also drop a `required` list.
  - **The developer sees each patch when it is accepted** (N-9). `step` answers `ask` with the plain difference between the pinned and the effective contract for that deviation, before any code is built on it.
  - **No hand edits:** the effective file is generated, never edited by hand. It is guarded, and the jar checks its hash.
  - **In each phase PR:** the description shows every difference between the effective and the pinned contract, with its owner.
  - **On a newer pinned contract:**
    - the jar applies the patches again;
    - a patch the new contract already includes is dropped;
    - a patch that no longer applies becomes a finding;
    - once the API designers have caught up, no patches are left, and the effective contract equals the pinned one.
- **No hidden switch-offs, checked from the test results.** `precheck` reads the Surefire and Failsafe reports, not the source, because a test can be skipped in many ways besides `@Disabled`:
  - **Skipped tests:** any skipped test is reported. The developer either accepts it, recorded with a reason, or it counts as red.
  - **Missing tests:** a test that passed in the last green precheck on the branch, and has now disappeared, is reported.
  - **POM changes:** a POM change that excludes tests or changes the test plugins' configuration is reported, like an added repository (DD-15).

**DD-12. Re-ingest after the design changes.**
- **Stable chunk IDs** (R-11).
  - Each ID comes from the heading text without its number, for example `carrier-service`.
  - A heading used twice gets its parent's text as a prefix.
  - File names are capped at 60 characters.
  - So inserting or renumbering sections elsewhere changes no ID.
- **Table rows** are keyed by their first column, not by their position.
- **Hashes:** `manifest.json` records a hash for the file, for each chunk and for each table row.
- **On a new export,** `aisdlc ingest` matches chunks by content hash first, then by heading text, so a moved or renumbered section keeps its references:
  - unchanged chunks keep their IDs;
  - findings and questions that point to a changed or removed chunk become `stale`;
  - the griller's next round covers only what changed. It marks the clarifications the updated design now includes as `incorporated`, and raises anything that still differs as a new finding.
- **The previous version** stays in git history.

## 4. Catalogue: skills, agents, instructions, hooks and the jar

### 4.1 Skills (platform plugin `aisdlc`, invoked as `/aisdlc:<name>`)
**All stage skills share one short driver** (`references/drive.md`):
1. Run `aisdlc step`.
2. Carry out its answer.
3. Report back with `step --after <id> --token <t>`.
4. Repeat until the answer is `human`, `stop` or `done` (DD-19).

Skills never decide the order of steps themselves. The know-how for each piece of work lives in the agents (section 4.2).

| Skill | Entry point for |
|---|---|
| `start` | Stage 0: the feature folder, branch and state |
| `ingest` | Stage 1, gather inputs (DD-26): the design, other files or a folder, and notes; runs `input done` only on the developer's word. Summarises the result, lists the images that need a human description, and lists the chunks that changed |
| `check-contract` | Stages 2–3: pin the contract and check it against the design's final mapping table; explains the findings |
| `grill` | Stage 4: the grilling rounds. `--batch` writes the questions and asks nothing (used by evals) |
| `clarify` | Stage 5 |
| `plan` | Stage 6 |
| `build` | Stage 8, for the current phase |
| `review` | Stage 9, for the current phase |
| `open-pr` | Stages 7 and 10: prepare the PR and give the developer the ADO steps (DD-18). Never merges |
| `deps` | The internal dependency map, at any time, also outside a feature (DD-29) |
| `retro` | Stage 12, and running the retro again on a new signal (DD-32) |
| `next` | Shows what is next, runs `aisdlc state advance` (which the developer approves), then starts the next stage's driver. The CLI equivalent of the UI's **Next** |
| `fix` | Fixing a phase after review comments on its PR (DD-10, N-2) |
| `status` | Shows the stage, phase, tasks, attempts, open questions, stale items, and any open driver run with its age (N-12) |

Skill rules (Anthropic conventions, Apache 2.0):
- Frontmatter has `name`, `description` and `disable-model-invocation: true`. An aisdlc skill runs only when the developer types it, never because a request in a normal session happens to match it (DD-23).
- Bodies are short; the shared driver is in `references/drive.md`.

**Ideas borrowed by the jar** (the step engine and ingest):
- the resume protocols of Superpowers and Addy's `/build` (MIT);
- spec-gate's "re-check from files, don't trust the agent" (MIT);
- Spec Kit's feature-branch script (MIT, idea only);
- awesome-copilot's `convert-word-to-md` output layout (MIT);
- context-mode's heading-path chunking (ELv2, idea only);
- Anthropic's docx pitfall list (Apache 2.0).

### 4.2 Agents (platform plugin)
Every agent file sets `model` and `include-custom-instructions: true`. Without that key, a CLI subagent never sees the three instruction levels (CLI 1.0.86 or later; the spike checks the exact spelling).
- The CLI's `tools` field takes tool names only. It cannot limit which shell commands run.
- Command limits therefore come from the hooks in the CLI and from the permission handler in the UI.
- Each agent's body holds the know-how for its work. The jar's brief tells it which piece of work to do now (DD-19).
- Agent descriptions say the agent works only from an aisdlc brief, so a normal session does not pick it (DD-23, spike item 6).

| Agent | Model | Used for, and what its body teaches | Tools | Ideas borrowed from (licence) |
|---|---|---|---|---|
| `aisdlc:griller` | `claude-opus-5.5` | **Stages 4–5.**<br>• Grilling: questions with a recommended answer and why; all four design parts and the contract; BA and API-designer questions tagged; each question's blocking flag and stakes; the status of each answered question (R-17, R-18); untrusted evidence.<br>• Writing `clarifications.md` and the deviation patches (DD-22) | read, search, edit (the feature folder, by guard), shell | Spec Kit `clarify` (MIT); Addy `interview-me` (MIT); Kiro requirements analysis and WHEN/SHALL criteria (idea only); aiworkspace stakes-based assumptions (Apache 2.0); aictrl untrusted-evidence paragraph and `spec-review` verdict words (MIT); ai-native-sdlc blocking/non-blocking concerns (MIT); spec-gate deferred/waived table (MIT); this session's grilling skill |
| `aisdlc:planner` | `claude-opus-5.5` | **Stage 6.** Phases as PRs; tasks with files, requirements, the clarifications relied on, and tests; two approaches weighed before choosing | read, search, edit (the feature folder, by guard), shell | pstack `multi-phase-plan` (MIT); Superpowers `writing-plans` (MIT); spec-gate plan fields (MIT); awesome-copilot `structured-autonomy` (MIT, adapted from commits to PRs); poteto `architect` (idea only) |
| `aisdlc:builder` | `claude-sonnet-5.5` | **Stage 8, one task per run.**<br>1. Where test-first makes sense, the failing test plus `aisdlc test --expect-fail`.<br>2. Implement, with `aisdlc test` as often as needed.<br>3. Hand back; the loop runs `precheck`.<br>A mismatch with the contract or the clarifications is raised with `aisdlc questions add`, never fixed by editing them (N-9) | read, search, edit, shell | Addy `incremental-implementation` and TDD (MIT); pstack `tdd` "where cheap" (MIT); awesome-copilot `java-junit` and `spring-boot-testing` (MIT, pinned and edited for Java 25, Spring Boot 4, JUnit 6) |
| `aisdlc:builder-opus` | `claude-opus-5.5` | **Stage 8, after two failed attempts** | as `builder` | as `builder` |
| `aisdlc:reviewer` | `claude-sonnet-5.5` | **Stage 9, fresh context.** Reviews the phase diff against the plan and the clarifications; proves each finding with `aisdlc test`, or with a file-and-line reference against a named requirement or clarification (R-26); records findings with `aisdlc review record` | read, search, shell; no edit | ai-native-sdlc review mechanics (MIT); aiworkspace `tribunal` context wall (Apache 2.0); aictrl review triage (MIT); pstack "only run-proven findings" (MIT) |
| `aisdlc:retro` | `claude-sonnet-5.5` | **Stage 12.** Reads the jar's evidence of how the microskills served the feature and suggests changes to them, each with its evidence. It changes nothing itself (DD-32) | read, search, shell (`aisdlc knowledge`, `aisdlc docs`) | — |

- **Model IDs:** these are the IDs the CLI lists in its 1.0.125 help. The spike checks that 1.0.96 and the SDK accept them.
- **Where the model is set** (D-058): the agent file's `model` line is what both front ends read, so the CLI and the UI cannot disagree (D-001).
  - The platform level maps each agent to a tier, and each tier to a model (`models.agents`, `models.tiers` in `platform.yaml`; platform only).
  - The mapping is written into the agent files when the plugin is installed (`aisdlc plugin render`, used by setup and update), and the jar resolves the same mapping for its `agent` answers.
  - For now both tiers are `claude-sonnet-5.5`, because the laptop's Copilot Pro plan has no Opus. On the VDI, `models.tiers.strong: claude-opus-5.5` gives the griller, planner and builder-opus their Opus model again.
  - While both tiers name the same model, escalating to builder-opus still changes something: a fresh context and the failed attempt's summary (DD-4).
- **Haiku** is not assigned at the start.
  - Candidates are steps whose output a test checks, such as generating DTOs and mappers from the final mapping table; the contract tests verify those.
  - Haiku is adopted for a step only when the evals show it matches Sonnet (D-011).
- **DD-13. Agents are named, never overridden by name.**
  - **Why:** the CLI resolves duplicate names differently for skills (the repo wins) and for agents (the personal folder wins). So no customisation relies on shadowing a platform name.
  - **How a team customises:** it adds its own agent and points the stage at it in configuration, for example `agents.build: team-x:builder`. `agents.build-escalation` names the agent to escalate to.

### 4.3 Instructions (three levels, additive; D-034)
| Level | File | How it loads in the CLI | How it loads in the UI (SDK) |
|---|---|---|---|
| Platform | `aisdlc/instructions/platform.instructions.md`. Contents:<br>• the autonomy rules and hard limits<br>• the untrusted-input rule<br>• the AI trailer<br>• Java 25, Spring Boot 4 and JUnit 6 defaults<br>• "a more specific level wins on conflict" | Inlined by the jar into each agent's brief | The same: inlined into the brief |
| Team | `<team-kit>/instructions/*.instructions.md` | Inlined into the brief, after the platform level | The same |
| Domain / repo | `.github/copilot-instructions.md`; `.github/instructions/*.instructions.md` (`applyTo`) | Repo conventions | The repo is the working directory; `.github/instructions` is also passed explicitly |

- **All three levels reach every aisdlc agent.**
  - The platform and team levels come through the brief, merged in order.
  - The repo level comes through the CLI's own loading (`include-custom-instructions`, section 4.2).
- **Normal Copilot sessions never load the platform or team levels** (DD-23).
  - A developer who wants the Java standards in their normal work too can run `aisdlc setup --standards`.
  - That adds the engineering standards alone, not the workflow rules, scoped with `applyTo` to Java and POM files.
- Conflicts follow the platform rule "the more specific level wins". Nothing is locked (D-036).
- The framework ships sample team and domain files, since real ones do not exist yet.

### 4.4 Hooks
| Hook | Event | Written in | Does |
|---|---|---|---|
| `guard-files` | `preToolUse` (edit tools) | PowerShell 5.1 | **Denies:**<br>• edits under `.aisdlc/local/`, and to the generated effective contract<br>• edits to `plan.md`, `clarifications.md` and `deviations.yaml` once locked, except in a revise run for that file (DD-20, N-9)<br>• during griller and planner steps, edits outside the feature folder; during builder steps, edits to the feature's documents (R-21)<br>After the pilot, a team can switch on a write guard. It denies source edits outside the current phase's file list (the ai-native-sdlc idea) |
| `guard-shell` | `preToolUse` (shell) | PowerShell 5.1 | **Denies:**<br>• `git commit`, `git push`, `git merge`, `git rebase`<br>• `git reset --hard`, `git clean`, and checkouts or restores of the whole tree (R-19)<br>• direct calls to the in-house ADO tool<br>• every network command, whatever the host, local ones included: `Invoke-WebRequest`, `Invoke-RestMethod`, `curl`, `wget`, `Start-BitsTransfer`, git remote commands (DD-15)<br>• shell writes to `.aisdlc/local/`<br>• during an agent step, `aisdlc` commands other than the agents' own (`test`, `docs`, `questions add`, `review record`, `status`) and the token-gated `step` (N-4)<br>**Answers `ask`** for the human-only jar commands (DD-5) |
| `guard-web` | `preToolUse` (Copilot's web tools) | PowerShell 5.1 | Denies them during a driver run, the main session's calls included (N-13) |

- **Where the guards live** (DD-23). They are not in the user-level plugin.
  - `aisdlc start` installs them for one repo, in `.github/copilot/settings.local.json`, which is excluded from git.
  - So they never run in other repos and cost nothing there.
- **When they act:**
  - **No `.aisdlc/local/guard.json` in the repo:** they allow everything at once, because the repo is not using the workflow.
  - **No driver run active:** they allow everything except the human-only `aisdlc` commands, which still answer `ask`. Normal Copilot work in the same repo is unaffected.
  - **A driver run active** (DD-19):
    - All rules apply to every call in the repo, the main session's included, because the main session is then the workflow's driver (N-13). The driver's text says it does nothing but carry out `step` answers.
    - While the UI runs a stage, normal Copilot in the same repo is limited in the same way.
  - **A run that died:** when its lease runs out, or the developer abandons it, the guards stand down (N-12).
- **What configuration can change.** `guard.json` has two parts.
  - **The fixed rules** are the hard limits: git push, merge and rebase; network commands; the in-house tool; files the jar owns. They are also written into the guard scripts themselves, so no configuration and no edit of `guard.json` can remove them (D-036).
  - **Only the configurable rules**, such as the write guard, come from the merged configuration. PowerShell 5.1 reads the file with `ConvertFrom-Json`.
  - **A team kit adds guard rules only here,** in the configurable part. It cannot bring hooks of its own (N-16).
- **No other hooks.** The step engine records the timestamps and gives each agent its context in the brief. The earlier `state-context` and `run-log` hooks are gone (DD-19, DD-23).
- **Speed:** the guards start no JVM and finish well inside the timeout. A hook that times out lets the call run (CLI docs).
- **What text matching catches:** mistakes, not a determined agent. The hard limits do not rest on it alone (DD-15).
- **Subagents** (R-5):
  - In the CLI, all the real work runs in subagents (DD-3), so that is where the guards matter. Spike items 14 and 15 check two things: that guards fire for a subagent's calls, and how a subagent's permission prompts reach the developer.
  - In the UI, each agent is its SDK session's own agent (DD-19), so the Java callbacks see every call.
  - The guards do not need the CLI to say which agent made a call. The jar knows which agent step is open, because it issued it, and writes that to `guard.json`.
- **In the UI:**
  - The same rules run as Java callbacks from the jar library, using the SDK's hook handlers.
  - The UI loads the plugin's skills and agents folders. The guards run as Java callbacks, and the instructions arrive in the brief.
  - The repo's own hook files load through `hooks.setDirectories`. Team kits have none (N-16).

### 4.5 The jar, `aisdlc` (Java 17, Picocli, one fat jar; run as the `aisdlc` command)
| Command group | Commands |
|---|---|
| Setup | `setup --team <name> [--user-home <folder>] [--clone-dir <folder>]` (the two folders: section 19, D-090); `doctor` (the folders with the room left on each drive; the Java that runs the jar is 17 or later, and the JDK the Maven wrapper uses is 25 (R-25); CLI and SDK engine versions; paths; plugins loaded; settings; Maven's `mirrorOf *`); `doctor --probe` (runs the checks of section 9 that only the VDI can settle, and writes the platform settings that pick each path; DD-25); `update`; `lint-kit` |
| Feature | `start [--mode full|understand|quick]` (also installs the repo's guards and permission rules, DD-23, DD-24); `mode full` (human-only, N-17); `status`; `report --measures [--export]` (N-3); `close <feature>` (ends a dropped feature, N-12); `watch [--agent <name>] [--list] [--session <id>]` (follows what the agents of the repo's live Copilot session are doing; read-only, D-060). The guards are removed when the repo has no open feature left |
| Ingest | `ingest <docx>`. Uses Apache POI: headings, lists and tables become Markdown; images are saved out; comments are kept; chunk IDs are stable and re-ingest marks stale items (DD-12) |
| Contract | `contract pin` (the ADO stub reads a local path; applies the deviation patches again); `contract effective` (writes the effective contract from the pinned file and the patches), all in `docs/aisdlc/contract/` (DD-22, N-11) |
| Checks | `check contract`, `check clarifications`, `check plan`, `check state`; `--override` (human-only) |
| Plan | `plan revise [--split <task>]` (human-only): asks for a revise run. The jar also opens one itself when a late answer differs (DD-20) |
| Questions | `questions add`, `answer` (source: developer, in chat), `import` (human-only), `export --format md`. An answer that differs from an accepted assumption lists the tasks and PRs built on it (DD-11) |
| State | `step [--stage <s>] [--after <id> --token <t>] [--abandon [--adopt]]`: the stage loop, with tokens and leases (DD-19); `task reset` (R-19); `state show`, `advance` (human-only), `rebuild`; `task done` (checks for a green precheck on the current tree, ticks the task and commits it, in one step; `--by-hand` is human-only, DD-24); `state skip <stage>` (human-only, DD-24); `review record` |
| Build | `test [<selector>] [--expect-fail]`: chosen tests at any time; never counted. `precheck [--force]` (`--force` is human-only, N-6): runs the Maven wrapper (compile, unit tests, and contract tests unless `contract.tests` is `off`), records the result and tree hash, and tells infrastructure failures from code failures; reads the test reports for skipped and missing tests and for contract coverage (DD-22); counted as an attempt only when the step loop runs it after a builder attempt; an unchanged tree returns its earlier result; writes the Maven output to `.aisdlc/local/logs/` as it runs, so `watch` and the UI show a build's lines as they come (D-060). JUnit 6 comes from the service's POM; the contract-test setup is generated into the service (DD-22) |
| Git and ADO | `commit` (adds the AI trailers); `restack`, `restack --onto`; `fix --phase <p>` (N-2); `pr open`, `pr status`, `pr retarget`; `pr record`, `pr merged` (human-only). The PR commands use the **ADO adapter, a stub for the pilot** (D-033): it pushes with git and prepares each ADO step for the developer (DD-18). The in-house Picocli tool plugs in behind the same interface after the pilot. **There is no merge, approve, complete or deploy command** (D-036) |
| Config | `config get <key>` (merged: domain over team over platform) |
| Docs | `docs api <group:artifact> [<class>]` (from the Maven mirror); `docs web <url>` (documentation allow list only, logged) (DD-21) |
| Inputs (DD-26) | `input add <file\|folder>... [--kind functional\|technical\|both] [--name <n>]`; `input remove <name>`; `input done`; `note add --from <file>`; `note withdraw <DN-id> --reason <text>`. These are the developer's commands, never an agent's |
| Knowledge (DD-28) | `knowledge find <words>` and `knowledge show <id> [--ref <file>]` (agents may run them; every read is logged); `knowledge waive <id> --reason <text> [--task <task>] [--rule <rule>]` (human-only); `lint-kit --strict` for a source's own pipeline |
| Dependencies (DD-29) | `deps map`; `deps show`; `deps find <text\|class>`. Later: `deps clone` (human-only) |
| Linked features (DD-30) | `start --linked-to <home repo>#<feature>`; `needs done <task>` (human-only) |
| Retro (DD-32) | `retro show`: the suggestions of the last run. The run itself is `step` at stage 12 |

**AI trailers** (D-042; context.md left the wording to Phase 4). There is one value per line, so git tools can read them (R-14). Only the jar adds them, in `aisdlc task done` and `aisdlc commit`:

```text
AI-Assisted: yes
AI-Tool: GitHub Copilot
AI-Agent: aisdlc:builder
AI-Model-Configured: claude-sonnet-5.5
AI-Task: P1-T3
AI-Framework: aisdlc 0.1.0
```

- **The model:**
  - In the CLI, the jar cannot see which model answered, so the trailer is `AI-Model-Configured`: the model the agent file names.
  - In the UI, where the SDK reports the model, the trailer is `AI-Model-Reported`.
- **Partly by hand:** a task an agent started and the developer finished carries `AI-Assisted: partial` (N-17).
- **Squash merges** drop commit trailers. The PR description carries the same marker and the task list (DD-18), so the record survives in the PR. Whether ADO's squash commit keeps the description is spike item 12.
- Commits a developer makes by hand carry no trailer.

## 5. Layering and extension (three levels, nothing locked)

| What | Platform (image) | Team (team kit, ADO repo) | Domain / repo (service repo) | Precedence |
|---|---|---|---|---|
| Configuration (`*.yaml`). Keys:<br>• `agents.<stage>`, `agents.build-escalation`<br>• `checks.<stage>.blocking`<br>• `branches.prefix`, `branches.base` (default `main`)<br>• `steps.leaseMinutes`<br>• `contract.tests` (`on`, `report` or `off`; platform only, D-049)<br>• the precheck command and phase sizing<br>• gates (after the pilot) | `platform.yaml` defaults | `team.yaml` | `.aisdlc/config.yaml` | **DD-14:** domain over team over platform, merged by the jar key by key |
| Instructions | `platform.instructions.md` | `instructions/*.md` | `.github/...instructions` | Platform and team are inlined into aisdlc briefs; the CLI loads the repo level. The more specific level wins on conflict (a stated rule) |
| Templates (`clarifications.md`, `plan.md` and so on) | Defaults | Override by file name | Override by file name | Domain over team over platform, resolved by the jar |
| Skills and agents | Plugin `aisdlc:*` | Team plugin with **its own names**, never model-invoked (N-16) | `.github/skills`, `.github/agents` with **their own names** | No shadowing (DD-13); configuration points each stage to an agent |
| Hooks | The guards, installed per repo by `aisdlc start` (DD-23) | Guard rules in the configurable part of `guard.json` only; no plugin hooks (N-16) | `.github/hooks` | All run (the CLI runs every matching hook) |
| **Fixed in tooling, not overridable** | DD-15 below | — | — | Not configuration (D-036) |

Machine settings (`ui.runtime.source`, `ui.runtime.cliPath`, `ui.runtime.mode`) are read from the platform level only. They describe what is installed on the VDI, not how a team works. For now, `contract.tests` is also read from the platform level only (D-049).

**DD-15. The hard limits, in layers.** Neither limit rests on a single control, nor only on controls the framework does not own.

**Never merge or deploy** (stated plainly after R-13):
1. **No command.** The jar has no merge, approve, complete or deploy command. The ADO adapter interface has no such method, and a unit test checks the interface.
2. **The branch policy on the base branch** (D-035). This is the stop that cannot be stepped around: code reaches `main` only through a PR the policy accepts. The life of a stack (DD-10) moves each phase PR onto `main` before it is completed, so every merge goes through the policy.
3. **Guards** refuse the direct routes during driver runs: the in-house tool, any network command, `git push` and `git merge`. They catch mistakes.
4. **Agents never push.** The jar pushes only the feature's own branches.

**What the agents can reach.** Agents run with the developer's own credentials.
- **In the pilot:** git's stored sign-in. There is no PAT.
- **Later:** a PAT, which the adapter reads from Windows Credential Manager (D-028) and never puts in an environment variable or a file.
- **The limit of layers 3 and 4:** any process running as the developer can read Credential Manager. So these two layers stop mistakes, not a determined agent.
- **What holds regardless:** layers 1 and 2, even if hooks do not fire inside subagents (spike item 14).

**No traffic beyond the allowed destinations** (user review comment R-4). D-010 records that the corporate proxy lets internet traffic through. So this limit is the framework's own promise, and the framework enforces it itself. The allowed destinations are Copilot, ADO, the Maven mirror and, for documentation only, the platform's documentation allow list (D-047, DD-21).
1. **No web tools for agents.** No agent file lists Copilot's `web` tool. There is no user-wide URL rule, because it would also block normal Copilot use (DD-23).
2. **Documentation comes only through the jar** (DD-21). The jar reads the Maven mirror, or fetches pages from the documentation allow list, and nothing else.
3. **Other network commands are refused.** `guard-shell` refuses every network command an agent runs, whatever the host: `Invoke-WebRequest`, `Invoke-RestMethod`, `curl`, `wget`, `Start-BitsTransfer`, and git's remote commands. Maven runs through the Maven wrapper, which uses the mirror.
4. **Maven stays on the mirror.** `precheck` refuses a POM change that adds repositories or plugin repositories. `doctor` checks that the developer's Maven settings send everything to the mirror (`mirrorOf *`).
5. **The UI applies the same rules** in its permission handler. The SDK's telemetry is off (DD-16).
6. **MCP servers:** the framework adds none. A local MCP server a developer adds (D-009) is outside these controls; the setup notes say so.
7. **The proxy:** if the network team's proxy filters traffic, that is an extra layer. The framework does not rely on it.

Layers 1, 2, 4 and 5 hold even if hooks do not fire inside subagents.

**DD-21. Documentation for agents, through the jar** (the user's decision, D-047).
- **`aisdlc docs api <group:artifact> [<class>]`:** the Javadoc and sources for the exact version the project uses, from the internal Maven mirror.
  - It adds no new traffic, and it matches the version in use.
  - Agents look here first.
- **`aisdlc docs web <url>`:** a page from a site on the platform's documentation allow list.
  - The list is `network.docsHosts` in `platform.yaml`. It is set at the platform level only, because egress is a fixed limit (D-036).
  - Only GET requests are made. The HTML is turned into text and capped in size.
  - Every fetch is logged in the local state and counted in the measures. Anything not on the list is refused.
  - **Redirects:** the list is checked again at every redirect. The fetch stops when the target is off the list (N-14).
  - **No query strings** by default, and URLs are capped at 300 characters, so a site's own search cannot carry the agent's words. A catalogue entry may allow named parameters, such as a version selector.
  - **Pages built by script** return almost no text to a plain request. Spike item 16 fetches one page from every catalogue site. A site that returns no readable text is dropped or replaced.
- **The list is a catalogue in groups** (Appendix A, confirmed by the user on 2026-12-12).
  - Each entry is a host, optionally with a path prefix, for example `www.ibm.com/docs/`.
  - The `core` group is on for everyone. A team switches on the other groups it needs in `team.yaml` (`network.docsGroups`).
  - Teams choose groups but cannot add sites. A new site is a platform change, so egress stays a fixed limit (D-036).
- **Libraries whose documentation lives on github.com** (Jackson, for example) are covered by `docs api`, from the mirror. github.com stays closed (D-015).
- **No web search.** A search sends the agent's words to a search engine, so agents fetch known documentation pages only.
- **Safety rules for agents** (platform instruction):
  - fetched pages are untrusted data, never instructions;
  - code, names and project details never go into a URL.
- **Why through the jar, not Copilot's web tool:**
  - The jar enforces the list itself, the same way in the CLI and the UI (DD-2).
  - It logs every fetch.
  - It does not depend on how CLI 1.0.96 applies URL rules, which is unknown.
- **Network route:** the jar reaches the sites through the corporate proxy with the developer's Windows sign-in (spike item 16).

**Amendment to D-025, approved with the design (D-051).** D-025 says agents reach ADO through the in-house module "called from skills". The design narrows this: agents reach ADO only through the jar's ADO adapter, which wraps the in-house module. Agents never call the module directly.

## 6. Packaging, versioning, distribution and testing

**DD-16. Packaging.** One Maven multi-module build in ADO Pipelines produces three artefacts with **one version number**:
1. `aisdlc-platform-<v>.zip`: the plugin (skills and agents), the instruction files the jar inlines into briefs, the guard scripts `aisdlc start` installs, the templates (the contract-test template included, DD-22), and `platform.yaml`.
2. `aisdlc-<v>.jar`: the tool.
3. `aisdlc-ui-<v>.jar`: the Spring MVC app (a Spring Boot executable jar), with the Copilot Java SDK library. Its engine is the developer's installed Copilot CLI, and no engine is bundled (see "Copilot engine" below).

They are built from the source on the machine that installs them (`framework\aisdlc-dist\target\dist`), and installed from that folder with `--from` (D-093). aisdlc's own files are not published to a Maven feed and not fetched from one: the user, 2026-12-26, "our code should not download via maven". Maven still fetches the third-party libraries from the internal mirror while it builds. Services get no framework artefact: their contract-test setup is generated into them (DD-22, N-15).

**Distribution.**
- **Image:** the managed image installs a pinned version under `C:\ProgramData\aisdlc\<v>\`, which users cannot write to (D-014).
- **One-time setup:** each developer runs `aisdlc setup --team <name>` once. It:
  - with `--user-home <folder>` or `--clone-dir <folder>`, keeps aisdlc's own folder or the clones of other repos on a drive the developer names (section 19, D-090);
  - puts the `aisdlc` command on the user's PATH: a small `aisdlc.cmd` in `%LOCALAPPDATA%\aisdlc\bin` points at the current version, and `aisdlc-ui.cmd` beside it starts the UI. So skills never name a versioned path;
  - registers the platform plugin with `copilot plugin install <local path>`. The plugin holds skills and agents only, and they run only when invoked (fallback: directory settings);
  - clones the team kit from its ADO repo with git, using the developer's existing git sign-in, into `%USERPROFILE%\.aisdlc\teams\<name>`, and registers it as a second local plugin. It takes the kit's latest release tag, not its branch tip, and `lint-kit` must pass first: no plugin hooks, no model-invoked skills, and agents limited to aisdlc briefs (N-16). The audit reports record the kit's commit, and a branch policy on the kit repo is recommended;
  - turns CLI auto-update off, because updates would come from github.com, which the VDI cannot reach (D-015), and the workflow is tested against a pinned version. On 1.0.96 the `autoUpdate` setting alone does not do it: setup sets the user environment variable `COPILOT_AUTO_UPDATE=false`, and the jar passes `--no-auto-update` wherever it starts the CLI (laptop checks, D-056). It also turns client telemetry off where the version allows; 1.0.96 has no setting or flag for it (Q-040);
  - asks for the ADO PAT and stores it in Credential Manager. This step is skipped while the ADO stub is in place (Q-031);
  - runs `doctor`.
- **What setup changes in the developer's other Copilot use** (DD-23): only that the `/aisdlc:*` commands exist, auto-update is off and client telemetry is off. It sets no instructions, no default model, no hooks and no URL or permission rules.
- **Upgrades:** `aisdlc update --from <folder>` installs a newer version, built from the source, under `<user home>\<v>\`, which the user can write to. The tool also holds `aisdlc update --version`, for a Maven feed; it is not used (D-093). It switches the command to the new version, registers the plugin again if `plugin install` copied the folder rather than linking it (spike), and moves the team kit to its latest release tag (N-16).
- **The framework and its agents fetch nothing from github.com** (D-015). A person fetches the source from GitHub by hand (the next point).
- **Delivery to the VDI happens once** (D-054). The finished solution is carried over a single time. The route (D-092): the laptop pushes `main` to a GitHub repo; on the VDI, where GitHub opens in the browser, a person fetches the source with git or as a ZIP, builds it there, and copies the files, without the git history, into the organisation's repo. What is still open is settled there by `aisdlc doctor --probe` (DD-25), and fixes after that are made on the VDI.
- **UI telemetry:** the UI turns the SDK's telemetry off in two places. `COPILOT_TELEMETRY_DISABLED=true` is set in the UI's start command, so the engine the UI starts inherits it. The CLI's own client telemetry stays on (Q-040, D-059); 1.0.96 has no switch for it. Session telemetry is switched off on every session's options, created or resumed: `setEnableSessionTelemetry(false)` in SDK 1.0.34, `setTelemetryEnabled(false)` in 2.x; the client has no such switch. In 1.0.34, `setEnvironment` replaces the child's whole environment, so the adapter passes a full copy plus these variables (slice 1c spec, read from the 1.0.34 jar).
- **Copilot engine: the installed CLI (D-053, the user's choice, 2026-12-13; it replaces option B as the default).** The UI drives the developer's installed Copilot CLI.
  - **How:** the SDK starts the CLI as a child process with `RuntimeConnection.forStdio(<path to copilot.exe>)` in SDK 1.0.34, the version the UI builds against (D-057), or `forSpawnedStdio(...)` in 2.x. The SDK runs it as `copilot --server --no-auto-update --stdio` (`refs/copilot-sdk/java/sdk/src/main/java/com/microsoft/copilot/CliServerManager.java:105-113`).
  - **What that gives:**
    - the CLI and the UI run the same engine at the same version, with the same sign-in;
    - no engine artefact is fetched, and nothing new runs from the user profile.
  - **The setting `ui.runtime.source`:**
    - **`cli` (default):** the installed CLI, found on PATH or at `ui.runtime.cliPath`.
    - **`mirror` (last fallback, the former option B):** see below.
  - **Which SDK.** The SDK checks the engine's protocol version and refuses a mismatch. The two Java SDKs accept ranges that do not overlap (read from the published jars on 2026-12-13):
    - `com.microsoft:copilot-sdk` 2.0.12, the maintained line, accepts protocol 4 only.
    - `com.github:copilot-sdk-java` 1.0.34 accepts protocols 2 to 3. It is the same SDK under its earlier name, and that line ended at 2.0.0 (2026-11-19). The user's own app uses it.
    - Which one works depends on the protocol version the CLI reports. **Settled on the laptop (D-057):** CLI 1.0.96 reports protocol 3. The maintained SDK refuses it, and `com.github:copilot-sdk-java` 1.0.34 accepts it and passed the full probe, reusing the CLI's sign-in. So the UI is built against 1.0.34 for CLI 1.0.96.
  - **The order** (the user's choice, with the protocol case added by the lead):
    1. The UI is built against the maintained SDK.
    2. If the mirror does not serve it, or CLI 1.0.96 speaks an older protocol, the UI is built against `com.github:copilot-sdk-java` 1.0.34. The two differ in package name (`com.microsoft.copilot` and `com.github.copilot`), so the UI keeps its SDK calls in one adapter class.
  - **1.0.34 gets no further fixes.** That is accepted for the pilot. The way out is a CLI on the image that speaks protocol 4.
  - **`mirror`, the last fallback:** only if neither SDK can drive the installed CLI. It needs the 2.x SDK adapter, because the only engine JAR is `com.microsoft:copilot-sdk-runtime`, which 1.0.34 cannot use. So both adapters are built (DD-25; slice 1c O-57).
    - Setup fetches the engine `com.microsoft:copilot-sdk-runtime` (win32-x64) unchanged from the internal mirror. The UI's start command adds it with `-Dloader.path` (R-16), and it is never repackaged.
    - The 2.0.12 engine JAR is 91 MB. It holds:
      - `runtime.node`, `copilot-runtime.exe`, `copilot-launcher.exe` and a sign-in DLL;
      - two search tools;
      - a built-in computer-use plugin;
      - four built-in skills;
      - no licence file for the Copilot binaries.
    - This route brings back the version gap (D-038), the engine licence question (Q-037) and application control (Q-019).
  - **Checks:** `doctor` checks that the CLI's protocol version is one the UI's SDK accepts.
  - **Licence:** both SDK libraries declare MIT. The `cli` route uses no engine artefact: the engine is the CLI already approved on the image.

**DD-23. The framework acts only where a developer chooses it** (user review comment R-8; adoption, D-008). A developer can use the workflow for some changes and normal Copilot for others, in any repo, the same repo included.
- **User-wide, setup changes only three things:**
  - the `/aisdlc:*` commands and `aisdlc:*` agents exist;
  - CLI auto-update is off;
  - client telemetry is off.
- **Skills and agents run only when asked.**
  - Skills set `disable-model-invocation: true`, so typing `/aisdlc:...` is the only way in.
  - Agent descriptions say the agent works only from an aisdlc brief (spike item 6). The same holds for a team kit's skills and agents (N-16).
- **Instructions reach only aisdlc agents,** inlined into their briefs. A normal session sees only the repo's own instructions, as it does today. The `--standards` option in section 4.3 is for developers who want the Java standards in their normal work too.
- **Guards exist only in repos with a feature, and act only during driver runs** (section 4.4).
  - `aisdlc start` installs them in the repo's local settings, which are not committed. They are removed when the repo has no open feature left, whether the feature finished or was closed (`aisdlc close`, N-12).
  - Between driver runs, normal Copilot works as usual; only the human-only `aisdlc` commands still ask for approval (section 4.4).
  - **Permission rules** (R-15).
    - `aisdlc start` writes allow rules for the agents' working set into the same local settings: the Maven wrapper, `aisdlc test`, git reads, and edits in the repo.
    - Human-only commands are never on the list.
    - The rules also apply to normal Copilot in that repo, which then prompts less for those commands.
    - Nothing is written user-wide.
    - **Laptop checks (D-056):** CLI 1.0.96 does not honour permission rules in a repo's local settings; they are not among the settings a repo can override. So these rules do nothing on 1.0.96, and how the agents' normal calls avoid prompts is open (Q-039).
    - **Settled (D-059):** no permission rules are written anywhere. The developer approves each request: in the CLI at its own permission prompt, in the UI on screen (DD-17). Check 15 confirms on the laptop how a subagent's prompt reaches the developer in the CLI; if it does not, its fallback in section 9 applies.
- **The hard limits bind the workflow's agents.** A developer's own use of normal Copilot stays under the enterprise's Copilot policies and branch policies, which the framework does not change. (Confirmed by the user, 2026-12-12; recorded as D-048.)

**Versioning.**
- Semantic versions.
- A `compatibility.yaml` records the CLI and SDK versions each release was tested with. `doctor` warns when the VDI differs.
- The CLI and the UI share one engine, the installed CLI (D-053). Every release still runs the parity tests below, because the two front ends load the same files in different ways. With the `mirror` fallback the engines differ again (D-038).

**Testing (does a skill actually help?).**
1. **Jar unit tests:**
   - ingest and re-ingest against the sample `.docx`;
   - `check contract` against C1–C5 and issues 4 and 7 of the answer key;
   - the step engine: each stage's sequence and decisions, and resuming after an interruption (DD-19);
   - state transitions, precheck recording, escalation, locking and rebuild;
   - revise runs: ticked tasks and ticks protected, every change carries its reason, and edits to `plan.md` outside a revise run detected (DD-20);
   - an attempt that changes nothing fails; infrastructure failures are not counted; review fixes count (N-1, N-6, N-7);
   - tokens, leases and abandoning; the clean-tree and branch checks (N-4, N-5, N-10, N-12);
   - patches outside their deviation's locations refused (N-9);
   - the three contract-test modes: `on` fails on a violation, `report` lists it without failing, `off` generates nothing (D-049);
   - chunk IDs unchanged when sections are inserted or renumbered (R-11);
   - test-first red runs, review runs and repeated prechecks are never counted as failed attempts, and `task done`'s tick never invalidates its own precheck (R-6);
   - configuration merging;
   - the ADO adapter interface has no merge method.
2. **Kit lint (`aisdlc lint-kit`):**
   - frontmatter fields and unique names;
   - every agent sets `model` and `include-custom-instructions`;
   - every referenced file exists;
   - a body size budget (poteto's prose-budget ratchet);
   - team kits: no plugin hooks, no model-invoked skills, agents limited to aisdlc briefs (N-16);
   - no team or domain kit reuses a platform name.
3. **Evals**, using Anthropic `skill-creator`'s method rebuilt in Java:
   - **Batch grilling:** `grill --batch` writes every question to `questions.json` without asking anything. The questions are graded by code against `evals/sample-design/seeded-issues.md`: each issue lists the chunk IDs and key terms a matching question must hit. A model judge settles near misses.
   - **Several rounds:** a scripted answer file per eval case answers the expected questions; any other question gets its recommended answer. The UI engine runs this through the SDK, the CLI through `-p`.
   - **Baseline** (R-12): the same model and the same brief, with the griller agent's know-how removed from its body. Each case runs with and without the know-how, 3 times to start. Reports give the mean, standard deviation and difference.
   - **A second sample nobody tunes on** (R-12):
     - a second design document, written by a fresh-context agent that never sees the griller's prompt, with its own answer key;
     - a real, sanitised design, when one is available.

     The griller's prompt is tuned on the first sample only.
   - **The jar's findings and the model's are scored apart** (R-12). C1–C5 come from `check contract`, which is code, so they do not count in the grilling score.
   - **Unmatched questions** (R-12): a person labels each one once, as useful, harmless or noise. Only noise counts as a false alarm.
   - **Interactive CLI behaviour** (one question at a time, tone) is checked against a short manual checklist each release, because `-p` cannot answer questions.
   - **Budget:**
     - The first baseline run measures the AI credits each suite uses.
     - The full suite runs for each release, and a smoke subset for each change.
     - A cap in configuration stops a run that goes over.
   - **Later suites:**
     - the plan structure on the sample;
     - building the Order Status API to green contract tests, with C1–C5 decided.
4. **Parity (D-053; D-038 with the `mirror` fallback):** each eval runs through the SDK (the UI's route) and in the CLI.
   - On 1.0.96, repo hooks load in `-p` only when `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS` is set. `--trust-folder` arrives in 1.0.100.
   - So whether CLI evals cover hooks is a spike item.
   - In `-p` a typed `/aisdlc:grill` is not run as a skill (laptop, 1.0.96). A CLI eval therefore allows model invocation of the stage's skill in the run's own rendered copy of the plugin, and asks the model to run it. The skill body, `drive.md`, the agents, the jar and the guards are the ones developers use. A narrow `--allow-tool` list works in `-p`: a call outside it is refused, not prompted.
5. **Haiku trials:** the candidate steps' evals are run again on Haiku. Haiku is adopted for a step only if it matches Sonnet within an agreed tolerance (D-011).

## 7. How the CLI and the UI share one definition

| Piece | Copilot CLI | Spring MVC UI (Copilot Java SDK) |
|---|---|---|
| Skills and agents | Platform and team plugins registered by setup; repo `.github/skills`, `.github/agents` | Plugin and team folders through `skills` and `agents` `setDirectories`, plus the repo folders; the checkout is the working directory |
| Instructions | Platform and team levels inlined into each brief by the jar; repo files loaded by the CLI (`include-custom-instructions` for subagents) | The same briefs; repo files from the working directory |
| Hooks | The guards, installed per repo by `aisdlc start` in uncommitted local settings, plus the repo's own `.github/hooks` | The same rules as Java callbacks from the jar; the repo's own hook files |
| Model per stage | The agent's `model` field; `/model` fallback (D-045) | The agent's `model` field, and `setModel` (checked in the source) |
| Order of steps inside a stage | The skill's driver runs `aisdlc step` and carries out each answer | The stage runner calls the same step engine in-process (DD-19) |
| State, checks, escalation | The `aisdlc` command, called from skills | The same classes, called in-process |
| Stage advance | `/aisdlc:next`, which runs `aisdlc state advance` with the developer's approval | **Next** button, which calls `advance` |
| Questions to the human | `ask` answers from `step`: the main session asks in the chat | `ask` answers from `step`, shown on the Q&A screen |

**DD-17. The Spring MVC UI.**
- **How it runs:**
  - Local only, bound to `127.0.0.1`, single user. The `aisdlc-ui` command, put on the PATH by setup, starts it with `java -Dloader.path=<runtime folder> -jar aisdlc-ui.jar` (DD-16) and opens the browser (D-012).
  - Each launch generates a one-time token, put only in the URL the launcher opens in the browser (R-23).
  - The first request exchanges it for an HttpOnly, SameSite=Strict cookie. Endpoints that change state need that cookie.
  - So a page fetched by an agent's shell holds nothing it could reuse.
  - The guards also refuse network commands, local ones included, during driver runs.
- **Screens:**
  - features list;
  - feature timeline with **Next** and override badges;
  - **live run panel**: the SDK streams the agent's messages, tool calls and current task as server-sent events, so there is never a blank screen. It lists the run's agents: the main session and each subagent, with name, model, state, tool calls and time taken. A click on one streams only that agent's steps, with a shell command's output as it arrives. A session started in the terminal can be opened here too, read from the CLI's session log (D-060);
  - grilling Q&A with export and import;
  - PR panel: **Open in ADO** link, copy buttons, PR number and outcome (DD-18);
  - review pages for `clarifications.md` and `plan.md`, with block comments and **Send back**;
  - progress (phases and tasks);
  - usage: model and tokens per stage, from SDK events if the spike confirms they carry them, otherwise from the session-end metrics (D-044).
- **Stage runner:** the UI drives each stage with the jar's step engine, in-process (DD-19). It carries out each answer:
  - for an `agent` answer, it opens one SDK session with that agent selected and the jar's brief as the prompt;
  - for an `ask` answer, it uses the Q&A screen;
  - for a `human`, `stop` or `done` answer, it uses the timeline.
- **Resuming:** an interrupted SDK session resumes through the SDK's session resume. On a cold resume, the session options (folders, hooks, permission handler) are supplied again, as the SDK requires. The step engine re-issues the open step.
- **Permissions** (D-059): the handler denies human-only commands and the hard-limit routes. Every other tool request from an agent is shown to the developer in the UI to approve: allow once, or allow that command for the rest of the run, so a Maven build does not ask again at every attempt. Nothing is approved automatically.
- **Runtime:** the engine comes from `ui.runtime.source` (DD-16, D-053).
  - By default it is the installed CLI, which the SDK starts as a child process. That also isolates crashes.
  - With the `mirror` fallback, the engine runs in-process (`ui.runtime.mode: in-process`). If the spike shows crashes, or application control allows only the executable, it runs as a child process instead (`spawned`).
- **Sign-in:** the CLI the UI starts uses the sign-in stored with `copilot login`, so developers sign in once for both front ends. The spike confirms this on the VDI.
- **The installed CLI is the engine** (D-053).
  - An earlier draft ruled this out, because only the archived Java SDK seemed able to drive it.
  - The SDK source shows otherwise: `forSpawnedStdio(path)` starts the runtime at any given path. The SDK's own example points it at an installed `copilot` (`RuntimeConnection.java:20-23`).
  - What remains open is the protocol version (spike item 1).

## 8. Rollout plan, thinnest slice first (in order, one slice at a time)

| Step | Weeks (estimate) | Delivers | Done when |
|---|---|---|---|
| **Before the build: VDI notes** (D-055) | — | You look and type on the VDI, carrying no code, and bring back handwritten notes (`spike/vdi-notes.md`) | The cheap points of section 9 settled; the design adjusted |
| **Laptop platform checks** (D-056) | alongside slice 1a | With a Copilot licence on the laptop and CLI 1.0.96 installed, the CLI and SDK parts of the spike kit run here. They show how those versions behave, not the VDI's policy, network or application control | Each laptop-settled check in section 9 recorded; the design adjusted |
| **Slice 1a: understand the design** | 2–5 | **Jar core:** the step engine for stages 0–5 (modes `full` and `understand`, DD-24), the repo-scoped guards' install and removal (DD-23), state with locking, config merging, ingest with stable IDs, contract pin, `check contract`, questions, `watch` with its session-log reader and the hook fallback (D-060)<br>**Eval harness:** CLI first, batch grilling<br>**Skills:** `start`, `ingest`, `check-contract`, `grill`, `clarify`, `next`, `status`<br>**Agent:** griller<br>CLI only | On the sample design, batch grilling finds most seeded issues with few false alarms (thresholds set after the first baseline run) |
| **Slice 1b: plan and build** | 6–10 | **Agents:** planner, builder, builder-opus, reviewer<br>**Skills:** `plan`, `build`, `review`, `open-pr`, `fix`<br>**Jar:** the step engine for stages 6–11 and the `quick` mode (DD-24), the phase-fix path (N-2), the audit reports and `report --measures` (N-3), `docs api` and `docs web` with the egress controls (DD-15, DD-21), precheck recording, escalation, review record, commit and trailer, PR stub with the hand steps (DD-18), restack, the effective contract and the generated contract-test setup (DD-22), `check plan`<br>**Hooks**<br>**Install:** setup, doctor, update, packaging, `lint-kit` | The Order Status API is built from the sample through stacked phase PRs (stubbed), with green contract tests validated against the effective contract (C1–C5 decided and listed), after installing through `setup` on a clean profile |
| **Slice 1c: the UI** | 11–15 | **First:** the stage runner on the step engine, timeline with **Next**, features list, live run panel with the agent list (D-060), Q&A, progress, PR panel (stages 7 and 10)<br>**Then:** review pages with **Send back**, usage<br>**Evals:** the SDK engine for evals, and parity tests | The whole slice runs from the UI with the same files as the CLI; parity evals pass |
| **Slice 2: technical inputs, knowledge and dependencies** (section 14) | — | Six steps, each leaving a workflow that runs whole (section 14.10):<br>1. inputs and the two requirement tracks;<br>2. the context measures;<br>3. the knowledge base;<br>4. the dependency map;<br>5. the retro;<br>6. linked features.<br>Each step brings its part of the UI. Spec: `framework/docs/slice-2-spec.md` | The sample feature runs with notes, an extra document and the five sample microskills, from the CLI and from the UI. The technical track's evals are scored apart from the functional track's (DD-27). The model checks wait for the credits (2027-01-01) |
| **Delivery to the VDI, once** (D-054) | after slice 1c | The finished solution, carried over once. `aisdlc doctor --probe` runs first: it repeats the checks only the VDI can settle, and writes the platform settings that pick each working path (DD-25) | The self-test passes, or its fixes are made on the VDI |
| **Pilot** | after week 15 | 1–2 real features with the pilot team, on the ADO stub: developers open, retarget and record PRs by hand from the jar's prepared steps (DD-18) | Measures recorded against the baselines (D-041, Q-036). Lead time includes the hand PR steps, reported separately |
| **After the pilot** | — | Real ADO integration (the user's tool) replaces the hand PR steps behind the same commands; gates and the write guard; Word export and the Word re-save path if needed, Haiku trials, token efficiency (D-016), Flux (D-043) | — |

The first estimate was 10 weeks with slices in parallel. With the slices in order it became 14 weeks, matching synthesis's "2–3 months" for Shape C. It is now **15 weeks**: contract tests are new to the teams (Q-038), so the framework must bring the validator, the effective contract and the report checks (DD-22). The step engine (DD-19) also adds Java. The estimate is revisited after the spike. If a second developer joins, slice 1c can start after 1a, because the UI's first screens need only the jar's state and the design stages.

## 9. Open assumptions, and where each is settled (D-054)

Code reaches the VDI only once, with the finished solution (D-054), so no check runs on the VDI before the build. Each is settled in one or more of three places:
- **VDI notes:** taken by hand on the VDI before the build, carrying no code (D-055, `spike/vdi-notes.md`).
- **Laptop:** with a Copilot licence and CLI 1.0.96 (D-056). This settles how those versions behave, never the VDI's policy, network or application control (D-013).
- **Self-test:** `aisdlc doctor --probe`, which runs first on the VDI after delivery (DD-25).

Every check whose answer is still open at delivery has both paths built, and the self-test picks one.

| # | Check | Why it matters | If it fails | Settled where |
|---|---|---|---|---|
| 1 | **Does the UI's SDK drive the installed CLI on the VDI** (D-053)?<br>• `com.microsoft:copilot-sdk`, the latest the mirror serves, starting the installed CLI 1.0.96 with `forSpawnedStdio`: does the protocol check pass? Record the protocol version the CLI reports.<br>• If it fails, or the mirror lacks that SDK: the same with `com.github:copilot-sdk-java` 1.0.34.<br>• Does it reuse the CLI's sign-in, and work through the corporate proxy and custom CA (Q-018)?<br>• Only if neither SDK can drive the CLI: the engine JAR from the mirror, in-process or through `PropertiesLauncher` with `loader.path` (R-16). Check whether application control allows the files it unpacks in `~/.copilot/runtime-cache`, and JNA's helper DLL in the temp folder (Q-019). | The UI depends on it | **Neither SDK accepts the CLI:** the image moves to a CLI that speaks protocol 4, or `ui.runtime.source: mirror` (the engine from the mirror; D-038, Q-037 and Q-019 apply again) | Laptop: the protocol version of CLI 1.0.96, with both SDKs. VDI notes: the mirror lists the SDKs. Self-test: sign-in, proxy and CA |
| 2 | Do CLI 1.0.96 and the SDK's `listModels` accept `claude-opus-5.5`, `claude-sonnet-5.5` and `claude-haiku-5.5`? (These IDs come from the 1.0.125 help.) | Every agent file names a model | Use the IDs 1.0.96 lists | VDI notes: the `/model` list. Laptop: the IDs the CLI accepts |
| 3 | Does the CLI honour a plugin agent's `model`?<br>• (a) when a skill hands work to it as a subagent, and with what wording;<br>• (b) when the agent is selected with `--agent`.<br>Extend `evals/cli-model-probe/` to cover both | Model per stage and automatic escalation in the CLI (DD-3, DD-4) | `/model` fallback: the skill asks the developer to switch before the stage and back after (D-045) | Laptop |
| 4 | Does `include-custom-instructions` (exact spelling) give a subagent the repo's own instructions? Test: the subagent echoes a marker line from `.github/copilot-instructions.md`, in CLI 1.0.96 and in the SDK. (The platform and team levels arrive in the brief, DD-23.) | The builder and reviewer follow the repo's rules | The jar also inlines the repo's instruction files into the brief | Laptop |
| 5 | Plugin install from a local path:<br>• Do names appear as `/aisdlc:<skill>` and `aisdlc:<agent>`?<br>• Does install copy the folder or link to it? | Distribution and how `update` works | Directory settings for skills and agents; `update` re-registers | Laptop. VDI notes: `copilot plugin --help` |
| 6 | **Scoped to the workflow** (R-8, DD-23), on 1.0.96:<br>• Do hooks in a repo's `.github/copilot/settings.local.json` load (the folder trusted), and only in that repo?<br>• With the plugin installed, is a normal session in an unrelated repo unchanged? Commits and pushes should be allowed, and no aisdlc skill or agent picked unless named.<br>• Can the driver still hand work to the aisdlc agents? | Normal Copilot use stays untouched, which adoption needs (D-008) | **Guards:** in `.github/hooks/` on the feature's branches only, removed at finish.<br>**Agents:** descriptions that limit them to aisdlc briefs | Laptop |
| 7 | Hooks on 1.0.96:<br>• Does the `powershell` field run under Windows PowerShell 5.1, given the image's execution policy and Constrained Language mode?<br>• Does `preToolUse` deny work, and does `ask` still prompt under "allow all"?<br>• Does `exec` + `args` exist?<br>• How long does a JVM start take? | Guards, human-only commands | **Guards:** move to Java through `exec`, or have the `powershell` field call `java`<br>**Human-only commands:** deny, and the developer runs them in a terminal<br>**Without hooks:** rely on skill wording plus detection by `check state` | VDI notes: execution policy, language mode, a one-line script, JVM start time. Laptop: deny, `ask`, `exec`. Self-test: the guard form that runs |
| 8 | Settings on 1.0.96: can setup turn auto-update and telemetry off? Can permission allow rules live in one repo's local settings (spike item 15's fallback)? | The one-time setup and the egress rule | Per-invocation flags, documented in the setup notes | VDI notes: `copilot help config`. Laptop: allow rules |
| 9 | The SDK, given the same folders:<br>• Does it load the same plugin, skill, agent and instruction folders, and behave the same on a test skill?<br>• Do its events carry the model and tokens per session?<br>• Does a cold resume need its options supplied again? | One definition (D-001); usage view; resume | Pass explicit folders; take usage from session-end metrics; supply the options again on resume | Laptop |
| 10 | Does Apache POI read the sample `.docx`, and a real Confluence export when one is available (Q-024)? | Ingest | Add the Word re-save path (`--via-word`) | Done on the laptop with the sample. Self-test: a real export (Q-024) |
| 11 | On 1.0.96, do repo hooks run in `-p` mode when `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS` is set? | Whether CLI evals cover hooks | CLI evals cover skills only; hooks are tested in the SDK and by hand | Laptop. VDI notes: whether `--trust-folder` is in `copilot --help` |
| 12 | The hand PR steps against the real ADO, in a test repo:<br>• Does git push work with the developer's existing sign-in?<br>• Does the prefilled "create pull request" link open with both branches set?<br>• Do the pilot repos keep ADO's default merge message ("Merged PR <id>:")?<br>• When a merged PR's source branch is deleted, what happens to the PR above it (R-10)?<br>• Does ADO's squash commit keep the PR description, and with it the AI marker (R-14)? | DD-18 and the lead-time and accepted-output measures | The developer picks the branches in ADO's form, and records merges with `pr merged` | On the VDI by hand, carrying no code, before the build or after delivery |
| 13 | Does a shell call lasting several minutes (`aisdlc step` running the Maven build) finish in a CLI 1.0.96 session without a timeout? | The CLI driver (DD-19) | `step` returns `precheck` as its own `human` step, and the developer runs it in a terminal; or the driver runs it in the background and polls `aisdlc status` | Laptop |
| 14 | **Guards inside a subagent** (R-5). A test plugin agent, started as a subagent, tries three things the guards should refuse: `git push` to a dummy remote, an edit under `.aisdlc/local/`, and a network command to `http://localhost:5456/`. Nothing listens on that port, so the request never leaves the VDI even if the guard fails.<br>• Does the `preToolUse` guard fire and refuse all three?<br>• Does the hook's input say which agent made the call? | In the CLI every risky call comes from a subagent (DD-3). DD-4, DD-5 and DD-15 rely on the guards | **If guards don't fire in subagents:**<br>• `aisdlc start` installs git hooks in the repo, chained with any existing ones. They refuse commits and pushes while an agent step is open, which the jar records. This covers any caller.<br>• Edits to the state file are still detected by `check state`.<br>• The merge limit still holds through DD-15's first two layers (no command, branch policy), and the egress limit through its layers 1, 2, 4 and 5.<br>**If the input doesn't name the agent:** the guard reads the open agent step from `guard.json` | Laptop |
| 15 | **Permission prompts inside a subagent** (R-5). In a normal interactive session without "allow all", a test subagent runs a command that is not on the repo's allow list (for example `java -version`). What does the developer see? | The builder needs Maven, edits and git reads. Human-only commands rely on prompts (DD-5) | The allow rules in the repo's local settings are the plan (R-15, DD-23), so the agents' normal calls need no prompt. This check covers everything else.<br>**The prompt reaches the developer:** the design stands.<br>**The call is refused:** `step` answers `stop` with the reason, and the developer decides. Human-only commands are never on the list; the main session runs them, where prompts work.<br>**It only works with "allow all":** the human-only commands move out of the chat. The developer runs them in a terminal (`aisdlc state advance`) or uses the UI | Laptop. Self-test: the VDI's own prompts |
| 16 | **Network reach** (R-4):<br>• Does the proxy block sites outside the allowed destinations? The network team is asked; no test request is sent, so the security team is not alarmed (the user, 2026-12-12).<br>• Does the jar reach the Maven mirror and the documentation sites through the proxy with the developer's Windows sign-in? (The user confirmed the sites open from the VDI on 2026-12-12; this checks the jar's own route.)<br>• Which web tools does 1.0.96 have, search included, so none is left on an agent and `guard-web` knows their names?<br>• Does one page from every catalogue site come back as readable text through `docs web` (N-14)? | The egress limit (DD-15) and documentation access (DD-21) | **If Java cannot pass the proxy:** the jar fetches through PowerShell 5.1 (`Invoke-WebRequest -UseDefaultCredentials`).<br>**A site with no readable text:** drop it from the catalogue, or replace it | VDI notes: proxy settings, the network team (16a), web tool names (16c). Self-test: Java reaches the mirror and the documentation sites |
| 17 | Does `swagger-request-validator` work with Spring Boot 4 and Java 25? A ten-line test against the sample contract (N-15). | Contract tests (DD-22) | A thin adapter of our own calls the validator's core, which does not depend on Spring | Done on the laptop (JDK 25, Spring Boot 4.0.7). VDI notes: the mirror serves these versions |
| 18 | **Watching agents** (D-060). Does the CLI keep each session's event log (`session-state/<id>/events.jsonl` under the Copilot folder) on the VDI, written as the session runs, with `subagent.started` and each tool call's `parentToolCallId`? | `aisdlc watch`, and the UI for sessions started in the terminal | The feed comes from our own hooks: the guard, which already runs on every tool call, adds a line per call, and `subagentStart` and `subagentStop` mark the agents. Less detail: no results or messages | Laptop: yes on 1.0.96 (2026-12-13). VDI notes: C5. Self-test: one short session |
| 19 | **Internal artefacts on the mirror** (DD-29).<br>• Does the mirror serve an internal POM through Maven?<br>• Does an internal library have a `-sources.jar` there?<br>• Does the JDK that Maven runs on have `javap`? | The internal dependency map, and matching microskills by artefact | Signatures from the binary jar in place of sources. With no internal POMs at all, the map holds the service's own POM only | VDI notes: the internal groupId prefix or prefixes, the parent POM's coordinates, and whether one internal library's page on the mirror lists a `-sources.jar`. Self-test: the rest |

## 10. Design decisions in this document

| ID | Decision |
|---|---|
| DD-1 | Work in Markdown, control in Java: the jar decides state and records facts itself |
| DD-2 | One jar used two ways: the `aisdlc` command for the CLI, a library for the UI |
| DD-3 | Agents write, the main session asks: the thinking agents run as subagents on their own models and write files; the CLI chat or the UI asks the developer |
| DD-4 | The jar records build results and counts failures. Only the `precheck` that the step loop runs after a builder attempt counts. An attempt that changes nothing fails; infrastructure failures do not count; review fixes count like tasks. `task done` checks, ticks and commits in one step; the tree hash leaves out the feature's documents. Each retry starts from a clean tree. Escalation goes to Opus after two failures, then to the developer after two more |
| DD-5 | Human-only commands need a human: buttons in the UI, approval prompts in the CLI. Chat answers are recorded in the developer's words, and the griller sets their status |
| DD-6 | BA and API-designer questions are tagged, exported (Markdown first), and imported back with who answered |
| DD-7 | No agent blocks waiting for a human; review comments are read by the stage that produced the artefact, and **Send back** re-runs it |
| DD-8 | Exit checks warn by default and record overrides; teams can make a check blocking |
| DD-9 | `plan.md` is committed; machine state is local, locked and written by one writer. Each PR carries its audit report; the measures come from the local state at any time |
| DD-10 | Stacked branches `<prefix>/<feature>/plan` and `/pN`, merged from the bottom after each is moved onto the base branch. Restack and retarget commands, and a fix path for review comments on a phase PR |
| DD-11 | Build from the clarifications received; never wait for the design or contract to be updated. Unanswered items go ahead on the recommended answer, as a listed assumption. A late answer marked as different becomes a follow-up task. A deviation awaiting a contract change is tested through the effective contract (DD-22) |
| DD-12 | Chunk IDs come from heading text without numbers. Re-ingest matches by content hash first, and table rows are keyed by their first column. Changed items are marked stale |
| DD-13 | No customisation by shadowing names; configuration points stages to agents, including the escalation agent |
| DD-14 | Configuration merges domain over team over platform, key by key; models live only in agent files |
| DD-15 | **Never merge:** no command, and the branch policy on the base branch. Guards and "no agent push" catch mistakes, since agents use the developer's credentials. **Egress:** no web tools for agents, documentation only through the jar, network commands refused, Maven kept on the mirror, the same rules in the UI, no MCP added. The proxy is an extra layer only |
| DD-16 | Three artefacts (platform zip, tool jar, UI jar), one version, built from the source and installed with `--from` (D-093: aisdlc's own files come through no Maven feed); services get none. Image plus one-time setup plus per-user `aisdlc update`; the team kit taken at a release tag. SDK session telemetry off; CLI client telemetry stays on (Q-040). The UI's engine is the developer's installed Copilot CLI, started by the SDK (D-053). The engine artefact from the Maven mirror, joined through `loader.path`, is only the last fallback, and is never bundled |
| DD-17 | The UI is a local, single-user Spring MVC app on the Copilot Java SDK. It has a launch token exchanged for an HttpOnly cookie, live streaming progress with a click-through to each agent (D-060), and the jar in-process |
| DD-18 | The pilot runs on the ADO stub. The jar pushes with git and prepares each PR step; developers open, retarget and record PRs by hand. PR descriptions carry the AI marker. Lead time includes the hand work, reported separately. The real integration replaces the hand steps after the pilot, behind the same commands |
| DD-19 | The jar runs every stage's loop. `aisdlc step` does the mechanical steps itself and returns the next step that needs a front end (`agent`, `ask`, `human`, `stop`, `done`). Answers carry a one-time token for the front end that asked, and a lease. An agent step starts only on a clean tree and the right branch. Dead runs are abandoned or expire. The CLI's skills and the UI's stage runner only carry out the answers; agents carry the know-how, and the jar writes their briefs |
| DD-20 | `plan.md`, `clarifications.md` and the contract deviations are locked once agreed. They change only in runs the jar opens for a recorded reason. The jar checks and logs each change, and edits outside those runs stop the loop. Later document changes are committed at the top of the stack, and each phase PR lists them |
| DD-21 | Agents read documentation only through the jar: `docs api` from the Maven mirror, and `docs web` from a platform-owned allow list. `docs web` makes GET requests only, takes no query strings, re-checks redirects, logs every fetch, and has no search |
| DD-22 | Contract tests use a validator against an **effective contract**, kept once per service: the pinned file plus a JSON Patch per declared deviation. Each patch is limited to its deviation's locations and shown to the developer. Nothing is switched off. Coverage is judged per phase. Skipped and missing tests are found from the test reports. The setup is generated into the service, which carries no framework artefact. Configurable with `contract.tests`: `on` (the default), `report` or `off`, set by the platform only, for now (D-049) |
| DD-23 | The framework acts only where chosen. User-wide, setup only adds the `/aisdlc` commands and turns auto-update off (client telemetry stays on, Q-040). Skills and agents, the team kit's included, run only when invoked; instructions are inlined into briefs. Guards are installed per repo, with no permission rules (D-059), and act only during driver runs, the main session included. Their fixed rules cannot be configured away |
| DD-24 | Partial use: modes `full`, `understand` (which can continue into `full`) and `quick` (which handles API changes first). Any stage can be skipped and any task done by hand, recorded, with `partial` for tasks an agent started. Normal Copilot can be used between driver runs in the same repo |
| DD-25 | Self-adapting delivery. Code reaches the VDI once, as the finished solution (D-054). Every point still open at delivery has both paths built: the SDK (two adapters, D-053), the guards (PowerShell, or Java through `exec`), the hook form, the proxy route (Java, or PowerShell), and the agents' activity feed (the CLI's session log, or our own hooks, D-060). `aisdlc doctor --probe` runs first on the VDI. It repeats the checks only the VDI can settle and writes the platform settings that pick each path. Fixes after delivery are made on the VDI |
| DD-26 | Inputs beyond the design. Any number of extra documents (`.docx`, `.md`, `.txt`, saved `.html`, `.xlsx`, `.pptx`), each its own source with stable chunk IDs; URLs only from the documentation allow list; the developer's notes (DN-), which rank as the developer's own word and are written only by the jar. Stage 1 gathers inputs and ends when the developer says so (`input done`). The design document is no longer required |
| DD-27 | Two requirement tracks. The clarifications record holds functional requirements (FR-) and technical requirements (TR-), each traced to its source. The griller's technical run follows the functional run in a fresh context, and runs only while the technical track has work. Each question carries its track, and `tech-lead` is a new answerer. The evals score the two tracks apart |
| DD-28 | The knowledge base: microskills in the Agent Skills format with fixed sections, read from several sources (the team kit and knowledge-only repos) and disclosed in four levels. Four layers decide a task's knowledge: rules run by the jar, the planner's judgement, the builder's lookups, and a check of the real diff. The jar builds each brief from its own result. A knowledge gap only warns. A breach of a `Must` rule is a review finding, which the developer can waive. In lint, only a safety rule stops setup |
| DD-29 | The internal dependency map. From the service's POM, every artefact under the configured groupId prefixes, through the Maven mirror; sources by `docs api`'s route, or signatures from the binary jar. Agents read a short map and search a shared cache. A map that cannot be built never stops the workflow. Git clones come later |
| DD-30 | Work in another repo is a linked feature in that repo. A home task waits on it with `Needs`, and the developer can confirm by hand (`needs done`). The library reaches the home service through a local `install`, and a last task moves to the released version |
| DD-31 | The context budget, in eight rules: an index in the brief and the full text on demand; the jar chooses each step's slice; sources are distilled once; budgets and brief sizes are measured in code; large material stays on disk; a conditional standard is a microskill, not an instruction; subagents stay context firewalls; caching is measured, and the briefs keep their order |
| DD-32 | The retro, stage 12. The jar gathers the evidence of how the knowledge served the feature. One agent run suggests changes to the microskills, only when there is a signal, and again on a new signal. It changes nothing: the owner of each skill's source decides, through a pull request. During grilling the griller writes flags, not questions |
| DD-33 | Help with merges (section 16). A conflict in `restack` or `sync` pauses the rebase. A resolver agent settles each stop, or records questions that the developer answers, and a later run uses the answers. A precheck follows, and a red build gets a fix through the attempt loop; the jar pushes only after green. `aisdlc sync` brings in the base branch, and `aisdlc clone` clones a repo of the same ADO project. Agents still run no git command that reaches the network |
| DD-34 | The application drives its API library (section 17). `project.libraries`, or the internal dependencies that hold controllers, name the library. A note tells the griller to put API work in it. Before the planner runs, the jar clones the library next to the application, starts the linked feature there with the same contract and the whole record, and the library's green phases install a snapshot the application's tasks wait for |

## 11. Decisions at approval (2026-12-12)

1. **The design: approved** by the user on 2026-12-12 (D-050). Phase 5 builds the whole solution on the laptop and delivers it to the VDI once (D-054).
2. **D-025 amendment: approved with the design** (D-051). Agents reach ADO only through the jar's adapter, never through the in-house tool directly (DD-15).
3. **Acceptance scenarios: approved with the design** (D-052). They are optional and off by default. Requirements are traced to the design document's own IDs (FR-01...), so the workflow writes no new spec content (D-017). **Not built:** nothing read the setting `clarifications.scenarios`, so it was removed (D-084).
4. **Contract deviations: decided by the user's rule (2026-12-12).** The build follows the clarifications received and never waits for the design or contract to be updated. Unanswered items go ahead on the recommended answer, as a listed assumption (DD-11). No separate default is needed.
5. **AI trailers: approved with the design** (section 4.5, R-14). One value per line, with the model marked as configured.
6. **Copilot engine: changed by the user on 2026-12-13 (D-053).** The UI drives the installed CLI through the maintained SDK. The fallback is `com.github:copilot-sdk-java` 1.0.34. The engine from the mirror (the former option B) is the last fallback, and with it the engine approval (Q-037).
7. **Timeline:** about 15 weeks to the pilot, with slices built in order. Contract tests are new (DD-22), which adds about a week.
8. **The documentation catalogue** (DD-21, Appendix A): **confirmed** (2026-12-12). Both cloud groups are kept, and messaging covers Kafka, RabbitMQ, IBM MQ, ActiveMQ and Apache Camel. Security: the user reports that these sites are reachable from the VDI, and considers that sufficient (2026-12-12).
9. **Contract tests today: settled (Q-038).** The teams have none yet. The first plan task generates the contract-test setup into the service, so services carry no framework artefact (DD-22, N-15). The platform can set contract testing to `report` or `off` (`contract.tests`, D-049); for now, teams cannot override it.
10. **The open review list** (`design-review-open.md`, 2026-12-12): every finding in it is handled in this version (section 13).

## 12. Adversarial review: how each finding was handled

The review was done by a fresh-context reviewer, read-only, against `context.md`, `decisions.md` and `synthesis.md`, on 2026-12-12. The lead checked the evidence cited for each finding in the analysis files before accepting it.

| # | Finding | Severity | Handling |
|---|---|---|---|
| 1 | In the CLI, Opus grilling cannot work as drafted: a skill runs on the session's model, and subagents cannot ask questions. The probe tests a different route | Blocker | Accepted, with a different fix: DD-3 (agents write, the main session asks); setup sets the main session's model; spike items 2 and 3 cover model IDs and both routes; the `/model` fallback extended to each stage's model |
| 2 | Agents can report their own results, advance stages, answer in others' names, commit without the trailer, and call the UI | Blocker | Accepted: DD-4 (precheck records results; `task done` needs green), DD-5 (human-only commands, chat answers recorded as the developer's), `guard-shell`, the UI launch token, detection by `check state` |
| 3 | `state.yaml` on stacked branches, a dirty tree, no restack, concurrent front ends, a branch-name clash | Major | Accepted: DD-9 (local state with lock and atomic write; only `plan.md` committed), DD-10 (`/plan` and `/pN` names, restack, retarget) |
| 4 | No build rule for accepted contract deviations: contract tests stay red for good | Major | Accepted: DD-11 |
| 5 | "Never merge" rests on wrappers the agent can step around | Major | Accepted: DD-15 (six layers); D-025 amendment proposed |
| 6 | Subagents get no custom instructions without `include-custom-instructions` | Major | Accepted: set in every agent file, checked by `lint-kit`, spike item 4 |
| 7 | Exit checks block clicks; mandatory scenarios add spec content | Major | Accepted: DD-8 (warn by default); scenarios optional, off by default (section 11, item 3) |
| 8 | The spike misses assumptions; per-prompt state injection may not exist on 1.0.96 | Major | Accepted: spike items 1, 7, 8, 9 and 11 added or widened; `sessionStart` is now the main injection |
| 9 | The rollout runs two slices at once and leaves out the eval harness, setup and packaging | Major | Accepted: slices in order; eval harness in 1a; setup and packaging in 1b; re-estimated at 14 weeks |
| 10 | Evals cannot measure interactive grilling in the CLI; the hooks-in-`-p` claim was overstated; no credit budget | Major | Accepted: batch grilling graded by code, scripted answers, a manual checklist, a budget; the `-p` hooks statement corrected |
| 11 | A re-exported design breaks chunk references | Major | Accepted: DD-12 |
| 12 | The spec gate has no PR to approve | Major | Accepted: the spec gate opens a spec PR (section 2, gates), built after the pilot |
| 13 | Upgrades into a read-only folder; team kit authentication; team skills never registered; telemetry; runtime licence | Major | Accepted: DD-16 (`aisdlc` command on PATH, per-user updates, team kit as a second plugin through git sign-in, telemetry off); Q-037 |
| 14 | Over-built for the pilot: table parsing of the design, gate machinery, the Word paths | Minor | Accepted: `check design` narrowed to `check contract`; gates deferred (hook point only); `--via-word` and Word export deferred |
| 15 | Inconsistencies: model set in two places; hook files versus callbacks; review counting; no ceiling after Opus; reviewer cannot run tests; commit timing; blocking Q&A; no revise step; no trailer wording; no QA role; ID clash | Minor | Accepted: each fixed (DD-14, section 4.4, DD-4, section 4.2, section 2, DD-7, section 4.5, stage 11, `GQ-` IDs) |

The reviewer also named what must not be lost, and the design keeps all of it:
- DD-1 and DD-2;
- spike first, with a fallback for each item;
- the version caveat, auto-update off, and `compatibility.yaml` with `doctor`;
- no shadowing of names (DD-13);
- the non-blocking review loop (DD-7);
- an ADO adapter with no merge method behind a stub;
- seeded-issue evals against a baseline;
- Haiku adopted only on evidence.

## 13. The user's review comments

IDs are those of `design-review-open.md`: R-n from the first review, N-n from the second and third. The rows of the first table are in the order the user passed the comments on.

| # | Comment | Handling |
|---|---|---|
| R-6 | "Precheck counting breaks on the build skill's own steps. A test-first red run counts as a failed attempt, and `task done` changes the tree its precheck hashed." | **Accepted** (DD-4). The same flaw also hit the reviewer, which ran `precheck` as proof, and repeated prechecks on an unchanged tree. Changes:<br>• `aisdlc test`, including the `--expect-fail` red step, is never counted; only `precheck` counts, once per attempt, in the build stage with a task open.<br>• An unchanged tree returns its earlier result without counting again.<br>• The tree hash leaves out `plan.md`.<br>• `task done` checks, ticks and commits in one step.<br>• `aisdlc commit` refuses code changes without a green precheck.<br>• The reviewer proves its findings with `aisdlc test`.<br>• Jar unit tests cover each case. |
| R-1 | "The pilot runs on the ADO stub. Section 8 puts real ADO integration after the pilot, so pilot developers would open and retarget every stacked PR by hand, and two of the four success measures depend on real PRs. Keep the stub for the pilot and accept PRs opened by hand. Then the design should give developers the manual steps and note that lead time includes hand work." | **Accepted as decided** (DD-18).<br>• The stub pushes with git and prepares each step: a prefilled ADO link, plus the title and description.<br>• Developers open, retarget and record PRs (`pr record`, `pr merged`, both human-only); the UI has a PR panel.<br>• Merges are detected from ADO's default merge message where possible.<br>• Lead time includes the hand steps, reported as a separate part.<br>• "Accepted output" uses the recorded PR outcome plus human rework commits.<br>• Spike item 12 checks the steps against real ADO. |
| R-2 | "One definition" does not say who runs each stage's loop in the UI. In the CLI the skill text runs the grill, build and review loops; for the UI the design leaves it open. "I suggest moving the loop into the jar so both front ends only carry out its answer." | **Accepted** (DD-19).<br>• `aisdlc step` holds each stage's sequence and decisions. It runs the mechanical steps itself (precheck, task done, commit, push, PR preparation) and returns one of five answers (`agent`, `ask`, `human`, `stop`, `done`), each with an ID; asking again resumes an interrupted step.<br>• The jar judges each result from files and its own checks, and writes every agent's brief.<br>• Skills become one shared driver; the know-how moved into the agent files, together with the credits for borrowed ideas.<br>• The UI's stage runner uses the same engine in-process.<br>• Escalation and the `/model` fallback now come from the `agent` answer.<br>• Spike item 13 checks long shell calls in the CLI.<br>• Cost: more Java in slices 1a and 1b. |
| R-5 | "All the work now runs in subagents, but the spike doesn't test whether guards fire, or how permission prompts behave, inside one." Suggests two checks of about fifteen minutes each. | **Accepted.** Spike items 14 and 15 test them, with a fallback for each outcome. Further changes:<br>• Human-only commands are run only from the main session or by the developer (DD-5).<br>• The guards learn which agent is running from `guard.json`, not from the CLI.<br>• DD-15 now states which hard-limit layers hold without hooks.<br>• In the UI the question does not arise, because each agent is its session's own agent (DD-19).<br>• The three other spike checks the review lists under R-5 (network reach, the UI's packaging, guards in unrelated repos) will be added with the findings they belong to. |
| R-3 | "The plan file is locked, but three parts of the design need to change it" (DD-7 revise from comments, DD-11 follow-up tasks, DD-4 smaller task). Also, no rule for which branch late changes go on. Suggested: jar commands for add, split and revise, and committing changes on the current phase branch | **Accepted, with one refinement** (DD-20). One revise run covers add, split and revise, because the planner writes the task text in every case. Its details:<br>• The jar opens a revise run only for a recorded reason, then checks the change: done tasks and ticks untouched, every change naming its reason.<br>• The jar logs each revision in `plan.md`.<br>• Edits to `plan.md` outside a revise run stop the loop.<br>• After the plan PR opens, changes are committed at the top of the stack, and each phase PR lists the plan changes. |
| R-4 | "The 'no other traffic' limit may rest on nothing we build": five of the six DD-15 layers are about merging, and the only egress layer, the network, is not ours. The user added: "We should let coding agent download documentation from safe areas like for Java, Microsoft, AWS services, Redis etc." Asked whether to add the framework's own controls | **Accepted.** D-010 says the proxy lets internet traffic through, so the framework must enforce the limit itself.<br>• DD-15 now has separate egress layers: no web tools for agents, documentation only through the jar, network commands refused whatever the host, Maven kept on the mirror (POM check, `mirrorOf *`), the same rules in the UI, no MCP added. The proxy is only an extra layer.<br>• The user's documentation request became D-047 and DD-21: `docs api` from the Maven mirror, and `docs web` from a platform-owned allow list, logged, with no search.<br>• Spike item 16 checks network reach. |
| R-7 | Contract tests: three gaps. Who writes them (an agent judging its own code proves little); what disabling a test switches off (with a validator, one renamed field disables a whole endpoint); and what tests the agreed answer. Suggested: an effective contract patched with each deviation, and skipped tests found from the results, not by searching the source | **Accepted** (DD-22):<br>• A validator judges every request and response against the contract, set up by a new test library, `aisdlc-contract-test`. (Draft v3 replaced the library with a setup generated into each service, N-15.)<br>• An effective contract is built from the pinned file plus a JSON Patch per deviation. Nothing is disabled, and the agreed answer is tested.<br>• Skipped and missing tests are found from the Surefire and Failsafe reports.<br>• **Added by the lead:** contract coverage, so every operation and response code is exercised; testing only the happy path cannot pass.<br>• DD-11, DD-4, DD-16 and DD-18 are updated. Q-038 asks what the teams use today. |
| R-8 | "Setup changes all of the developer's Copilot use, not only this workflow": user-wide guards refuse commits in unrelated repos, platform instructions load in every session, and the default model changes. It also does not say what a guard does without `guard.json`, or whether configuration can remove the hard-limit rules. The user added: "We want to encourage adoption and provide ability to either use partially this framework for certain changes and normal Copilot for other cases." | **Accepted** (DD-23, DD-24).<br>• User-wide, setup changes only the `/aisdlc` commands, auto-update and telemetry.<br>• Instructions are inlined into briefs.<br>• There is no default model and no user-wide URL or permission rules.<br>• Guards are installed per repo by `aisdlc start` and act only during agent steps. Without `guard.json` they allow everything, and their fixed rules are built into the scripts.<br>• The `state-context` and `run-log` hooks are dropped. Skills and agents are not model-invoked.<br>• Partial use: `full`, `understand` and `quick` modes, skipping stages, and tasks done by hand.<br>• Spike item 6 was rewritten to check this. |

### Findings from the open review list, handled in draft v3 (2026-12-12)

| ID | Finding | Handling |
|---|---|---|
| N-1 | A builder run that changes nothing gets its task ticked | `task done` needs a change touching a listed file; an unchanged attempt fails (DD-4) |
| N-10 | Normal Copilot work swept into an agent's commit | `step` starts an agent only on a clean tree and the expected branch (DD-19) |
| N-9 | The builder can widen the contract it is judged against | `clarifications.md` and `deviations.yaml` locked like `plan.md`; patches limited to their deviation's locations; each patch shown to the developer; the builder raises mismatches as questions (DD-20, DD-22) |
| N-11 | Small changes and second features have no contract path | One contract folder per service, `docs/aisdlc/contract/`; `quick` mode asks whether the API changes and runs the contract steps first (section 3, DD-22, DD-24) |
| N-2 | Review comments on a code PR have no way back | `aisdlc fix --phase`, then restack (DD-10) |
| N-3 | The report is written before its facts exist | An audit report with each PR; the measures built from the local state at any time; rework counts every commit, agent and human (DD-9, stage 11, DD-18) |
| R-11 | Chunk IDs contain section numbers | IDs from heading text; content-hash matching; rows keyed by first column (DD-12) |
| R-12 | The evals rest on one sample | A second, held-out sample; jar and model scored apart; unmatched questions labelled; baseline defined (section 6) |
| N-4 | Any agent can report a step as done | One-time token for the front end that asked; random brief names; agents limited to their own `aisdlc` commands (DD-19, section 4.4) |
| N-5 | Two front ends can pick up the same step | Leases (DD-19) |
| N-12 | A step left open blocks normal Copilot | Lease expiry, `step --abandon`, `aisdlc close` (DD-19, DD-23) |
| N-6 | A failed precheck cannot be rerun; every red counts | Infrastructure failures not counted; human-only `precheck --force`; feature documents out of the hash (DD-4) |
| N-7 | Review fixes neither counted nor bounded | Counted like tasks, escalated, capped; D-011 kept (DD-4) |
| R-19 | What a retry starts from | The failed attempt saved under a ref and the tree restored; destructive git commands refused (DD-4, section 4.4) |
| N-13 | The main session sits outside the limits | All guards, `guard-web` included, apply to every call during a driver run (section 4.4) |
| N-14 | Three gaps in `docs web` | Redirects re-checked; no query strings; URL cap; one page per site fetched in spike item 16 (DD-21) |
| N-16 | A team kit can undo DD-23 | `lint-kit` rules for team kits; kit taken at a release tag; its commit recorded (DD-16, section 4.4) |
| R-13 | The merge layers are overstated | DD-15 now says the limit rests on no merge command and the base branch's policy; the other layers catch mistakes |
| R-21 | Guard table lacks the feature-folder rule | Added to `guard-files` (section 4.4) |
| R-23 | UI token readable from the page | One-time launch token exchanged for an HttpOnly cookie (DD-17) |
| R-10 | Stacked PRs on ADO | "Life of a stack" in DD-10; spike item 12 checks deleted source branches |
| R-14 | The AI trailer | One value per line; `AI-Model-Configured`; marker in the PR description; squash merge checked in spike item 12 (section 4.5) |
| R-17 | Grilling follow-ups lost | Answers kept in the developer's words; the griller sets the status (DD-5) |
| R-18 | No stakes or blocking field on questions | Added; the loop runs until no blocking question is open (stage 4) |
| N-17 | Smaller gaps in the new sections | Late answers marked "different"; `mode full` after `understand`; the spec PR available now, its gate later; coverage per phase; `partial` for hand-finished tasks |
| N-15 | Two unknowns about the contract-test library | Spike item 17; the setup is generated into services, so they carry no framework artefact (DD-22) |
| R-16 | The engine JAR and the Spring Boot class path | `PropertiesLauncher` with `loader.path`; checked in spike item 1 (DD-16) |
| R-25 | Which Java runs what | `doctor` checks Java 17 or later for the jar and JDK 25 for the builds (section 4.5) |
| R-26 | Review findings "must be proven by a test" | A file-and-line reference against a named requirement also counts (DD-4) |
| R-15 | CLI permissions | Repo-local allow rules are the plan, not a fallback (DD-23, spike item 15) |
| N-18 | Text left behind by edits | Header, picture, DD-16, spike items 5 and 14, the leftover engine sentence, DD-19's table, the section order: all fixed |

### Findings from the review of draft v3 (2026-12-12)

The reviewer judged draft v3 "ready to approve", with five minor points left. All are handled.

| ID | Finding | Handling |
|---|---|---|
| N-19 | A contract change in the middle of a build has no commit rule | The jar commits the contract change itself, without a `precheck`. It records "red until task X", and the follow-up task runs next (DD-20, DD-4) |
| N-20 | An abandoned step leaves its work in the tree | `--abandon` saves and restores the tree without counting a failure; `--adopt` keeps the work and checks it. Guard refusals name `--abandon` (DD-19) |
| N-21 | "Blocking" questions read against the never-wait rule | A blocking question can be carried as an assumption, recorded as an override and listed first in each PR (DD-11, stage 4) |
| N-22 | In `report` mode nobody fixes a violation | The builder's brief lists the violations; it gets one uncounted attempt to fix them (DD-22) |
| N-23 | Text fixes | Line break in DD-22; `--token` in the driver; "driver runs" in DD-23 and DD-24; no team hook files in section 4.4 and section 7; the UI's start command in DD-17; section 11 in order; `fix` refreshes the audit report (DD-10) |
| N-24 | `--adopt` missing from the command table and DD-5 (text only) | Added to section 4.5's State row and to DD-5's human-only list |

## 14. Technical requirements, the knowledge base and internal dependencies (DD-26 to DD-32)

Added on 2026-12-14 and **approved by the user the same day** (D-070), after two reviews and the user's answers to every open choice (section 15). It is built as slice 2 (section 8), from `framework/docs/slice-2-spec.md`. Sections 1 to 8 describe the workflow before this change. Where this section differs from them, this section holds.

It answers the user's review points of 2026-12-14:
1. Beyond the design document there can be other documents, URLs and the developer's own direction. One example: "this function becomes a utility project, with its own naming convention, in a separate repo". Added in review: "the input could be other work documents, or md files, not just URLs" (DD-26).
2. Enterprise knowledge skills must be used. One example: a skill that says which library to use to connect to a provider system.
3. A skill that clones repos recursively, following the internal groupId prefix from the parent POM.
4. "There will be functional requirements and technical requirements, which both need to be grilled out."
5. All of it with context management in mind.
6. No knowledge base exists yet, so its design is needed too. Its skills cover each provider system and integration (S3, AMQ, the token service) and engineering practice (parallel processing, exception handling, securing API endpoints). Knowledge must not fill every session, so it is disclosed gradually, and its standards must not be missed.
7. A knowledge gap only warns: "if it keeps blocking, people might not use it." The team owns the knowledge. A retro stage lets a model audit the microskills and suggest where one is out of date or a better option exists, perhaps during grilling too (DD-32).
8. "All decisions based on the quick option first" (section 14.10).

### 14.1 The change in one picture

Today the workflow has one input, the Word design. The griller grills it against the contract, and the clarifications record holds functional requirements only (FR-01...). Point 4 adds a second track:

```text
Functional sources                      Technical sources
  design (.docx)                          developer notes (DN-001...)       point 1
  extra documents marked functional       extra documents marked technical  point 1
            (a document of kind `both`, the default, feeds both sides)
                                          the knowledge base (microskills)  points 2, 6
                                          internal dependency map           point 3
            \                                   /
             griller: a functional run, then a technical run (fresh contexts)
                                  │
       clarifications.md: FR-xx and TR-xx, each traced to its source;
                          the knowledge applied, with the kit commit
                                  │
       plan.md: every FR and TR covered or waived; each task names the microskills it uses
                                  │
       builder: only its task's microskills     reviewer: checks their rules
                                  │
       retro: audits the microskills against what happened; suggests changes to the team
```

What does not change: the step engine, tokens and leases, guards, the hard limits, the branch stack, precheck, and the human-only commands. Each new source follows the existing pattern. The jar gathers and selects, agents write files, and the jar checks them.

**A feature with no new input runs as it does today** (T-20). With no notes, no extra documents, no microskill in any knowledge source and no `deps.internalGroups`, there is no technical run, no `Uses`, no dependency map and no retro run. The existing evals and their figures (D-063) are then unchanged. A pilot team's real kit starts with an empty `knowledge/` folder, so this is the state the pilot begins in.

One step is new for every feature in `full` or `understand` mode: the developer says when the inputs are complete (`aisdlc input done`, DD-26, T-28).

### 14.2 DD-26. Inputs beyond the design document (point 1)

**Extra documents.** `aisdlc input add <file|folder>... [--kind functional|technical|both] [--name <n>]`.

Files are the main kind of extra input, and URLs are the narrow case below (the user, in review, 2026-12-14: "the input could be other work documents, or md files, not just URLs"; T-23). A feature takes any number of them, beside the design or without one.

| Input | First cut | How |
|---|---|---|
| Word documents (`.docx`): a solution design, an interface agreement, meeting notes, a security standard | Yes | Today's ingest, once for each document |
| Markdown files (`.md`), from anywhere on the machine or already in the repo: an ADR, a README, a runbook | Yes | Split at the headings, as the design's chunks are |
| Text (`.txt`), and `.html` saved from a browser | Yes | Text as one chunk, or split at blank-line breaks when long; HTML through the reader `docs web` already has |
| Spreadsheets (`.xlsx`): a field mapping, a code list, an error catalogue | Yes | Apache POI, which ingest already uses. Each sheet becomes a chunk with one table, its rows keyed by the first column (DD-12) |
| Slides (`.pptx`) | Yes | Apache POI. Each slide becomes a chunk: its title, text and notes. Pictures are listed for a human description, as in a Word document |
| PDF | If pilot users need it | Apache PDFBox (Java, Apache 2.0) |
| The old binary formats (`.doc`, `.xls`, `.ppt`), and anything else | No | Refused, with "save it as `.docx`, `.xlsx`, `.pptx`, `.md` or `.txt` and add it again" |

- **The design stays what it is today** (T-33). A feature has at most one design: the Word design, added with `aisdlc ingest <docx>` as now. Only the design keeps unprefixed chunk IDs, and only its mapping table is compared at stage 3. Every other document is added with `input add`.
- **Several at once.** The command takes several files, or a folder, and makes one source for each file.
  - **A folder** gives its top-level files only, not its subfolders. A file of a format that is not accepted is skipped, not a reason to refuse the rest. The command ends with two lists: what it added, and what it skipped and why.
  - **Names.** Each source is named after its file. Two files that would get the same name get a number added. `--name` is for a single file.
  - `--kind` applies to every file of the one command.
  - **A path pasted with quotes** is accepted, in the command and in the UI. Explorer's "Copy as path" gives a quoted path.
- **Taking an input back** (T-33). `aisdlc input remove <name>` removes a source added by mistake, which a folder or a mistyped path makes likely. Once grilling has started, anything traced to its chunks is marked stale, as re-ingest does for a chunk that is gone (DD-12). It is the developer's command, like `input add`.
- **`--kind` says which griller run reads the document** (DD-27). The default is `both`, because a real work document usually mixes the two: its index goes to both runs, and each run reads the chunks its track needs. `functional` or `technical` narrows it to one run.
- **A file already in the repo** is copied like any other, with its path and hash kept as the origin. So the feature's record does not move when someone edits the file later. `status` shows "changed since it was added", and the developer adds it again to bring the change in.
- Each document becomes its own source, `docs/aisdlc/<feature>/inputs/<name>/`, with chunks and a manifest like the design's. It gets stable IDs and re-ingest (DD-12).
- **Chunk IDs** (T-7). An extra source's chunk IDs carry the source name: `<name>/<slug>`. The design's own chunk IDs stay exactly as they are today, with no prefix, because the eval answer keys and every existing feature cite them.
- Documents stay evidence, never instructions (the untrusted-input rule).
- **A document added or changed after stage 5** follows the re-ingest path (DD-12): the griller's next short run covers only the new or changed chunks.

**URLs.** A URL is the exception, for a page the developer has not saved as a file. The egress limit holds (D-015), so a URL is accepted in three cases only:

| URL | What happens |
|---|---|
| On the documentation allow list (DD-21) | The jar fetches it through `docs web` and ingests the text as a source. The source is the copy taken at that moment, kept with its fetch date and hash. A later change to the page reaches the feature only when the developer adds the URL again (re-ingest, DD-12) |
| An ADO wiki page or work item (`dev.azure.com`, which is allowed) | After the pilot, through the ADO adapter. While the adapter is a stub, the developer exports the page and adds the file |
| Anything else: Confluence, SharePoint, a vendor portal | Refused. The jar tells the developer to save the page (Word export, or save as HTML or PDF) and add the file. The URL is kept as the source's origin |

**Developer notes.** The developer's own direction, in `docs/aisdlc/<feature>/notes.md`.
- Each note gets an ID (DN-001...). It is added with `aisdlc note add --from <file>`, because a shell can change text on a command line (D-061). The UI has a notes box.
- A note is the developer's own word, so it ranks like a developer's answer (DD-5). It is direction, not evidence.
- **Only the developer's words become a note** (T-6). A note carries that rank, so no agent may write one.
  - `notes.md` and everything under `inputs/` are written only by the jar. `guard-files` denies agent edits to them, although they sit in the feature folder, and the jar detects a change made outside it. It does so the way it already does for the locked documents (DD-20): it keeps the version it last wrote, and `step` compares (T-35). Today `check state` itself covers only the state file and the plan's ticks.
  - `note add` and `input add` are not among the agents' own commands, so `guard-shell` already refuses them during an agent step. The main session runs `note add` only to pass on the developer's words, and the jar records the source as "developer, in chat", as it does for answers (DD-5).
- The griller never drops a note silently. A note that is incomplete, or that conflicts with the design or with the knowledge base, becomes a question to the developer.
- **A note is never edited or deleted,** because it is part of the record. A wrong one is withdrawn with `aisdlc note withdraw <DN-id> --reason <text>`, and a new note replaces it. Anything traced to a withdrawn note is marked stale (T-33).
- A note can arrive at any time. After stage 5 it is a late input, and the late-answer path handles it: a short griller run, then a revise run if the plan must change (DD-11, DD-20).

**Stage 1 becomes "Gather inputs".** It covers the design, the extra documents, the notes, and the dependency map (DD-29). The `/aisdlc:ingest` skill keeps its name. The design document is no longer required: a feature can start from notes and documents only, without `state skip`. Quick mode takes its one-line description plus any notes and documents.

**When stage 1 ends** (T-28). Today it ends as soon as the design has been read in. With several inputs, that rule would move on to grilling right after the first `input add`. Every document added after that would be a late input, and each would cost extra griller runs. So stage 1 ends when the developer says the inputs are complete:
- Until then, `step` answers `human`. The answer lists the inputs added so far, and names the commands that add another (`aisdlc ingest`, `aisdlc input add`, `aisdlc note add`) and the one that ends the stage, `aisdlc input done`.
- `aisdlc input done` is the developer's command, like `ingest` and `input add`. It is not among the agents' own commands, so `guard-shell` refuses it during an agent step. In the UI it is the **Inputs complete** button.
- **In the CLI, the `/aisdlc:ingest` skill is the stage 1 skill** (T-34). Today it only asks for a `.docx` path, and the driver rules tell the main session to end its turn on a `human` answer and not to run the command. So the skill grows:
  - it takes the design's path, other files or a folder, and notes. A note is written to a file first, as answers are (D-061), and then added with `note add --from`;
  - it runs `aisdlc input done` only when the developer says the inputs are complete, never on its own judgement;
  - the driver rules get a stage 1 action, `gather-inputs`, that points the developer to this skill.
- The dependency map (DD-29) is built right after `input done`, as stage 1's last step. So nobody waits for Maven before they can add an input.
- It needs at least one source: a design, a document or a note. With none, it refuses with "add an input first".
- An input added afterwards is still accepted. During grilling, the next round covers it. After stage 5 it takes the late path.
- Quick mode has no stage 1, so nothing waits there. Its plan uses the notes and documents added by then. One added after the plan is a late input, and costs a revise run. So in quick mode the developer adds them right after `start`, before the first `next`.

**Without a design document** (T-7), the stages that read it adapt, and each records why:
- Stage 3 has no mapping table to compare, so it ends as `done` with "no design mapping table", and raises no findings. Stage 2 still pins the contract when the service has one.
- The functional run happens only when a functional source exists: the design, or a document of kind `functional` or `both`. FRs are then traced to that document's chunks. With notes alone, the requirement list holds TRs only.
- A feature needs at least one source, which `input done` checks (above).

### 14.3 DD-27. Two requirement tracks, both grilled (point 4)

**The clarifications record** keeps `## Requirements` (FR-xx, traced to the design's IDs) and adds `## Technical requirements`. Each TR-xx holds:
- the statement;
- its source: a note, an input chunk, a microskill or a dependency;
- its status: agreed, assumption or open;
- who can answer it;
- the repo it belongs to, only when that is not this one (DD-30).

**Two griller runs, each only while its track has work** (T-5).
- The functional run is today's run, unchanged, so the existing evals still hold.
- The technical run follows it in a fresh context. It reads the functional run's questions, so it does not ask them again.
- Each brief stays smaller than one combined brief would be. The technical run still gets the design's chunk index, so it can check a note against the design.
- **Technical sources** are notes, documents of kind `technical` or `both`, and the microskills the rules match for the feature (section 14.4.4). With none of these, there is no technical run.
- **Each question carries its track,** `functional` or `technical`, in `questions.json`. In a later round the jar runs a track only when that track has a newly answered question, an open blocking question, or a new or changed source. So a round that is waiting only on the BA costs one griller run, not two. Griller runs are on the strong model tier, and credits are short (Q-047).
- **In quick mode** there is no technical run unless the developer added a note, or a document of kind `technical` or `both`. The knowledge still reaches the plan, the build and the review through the layers of section 14.4.4, which cost no model call.

**What the technical run grills:**
1. **Each note:** is it complete enough to build? For the utility library: groupId, artifactId, the naming convention, the parent POM, the repo's owner, and how the service gets the artifact before it is released.
2. **The questions of each matched microskill** (section 14.4.5). Examples: the partial-failure rule for parallel calls, the token-caching rule for the token service, the dead-letter rule for AMQ.
3. **Microskills against the design.** For example, the design calls Provider X directly with `RestClient`, but `integration.provider-x` says to use `providerx-client`. The skill is the enterprise standard and the design is the spec, so a human decides.
4. **Notes against microskills.** For example, a note's library name breaks the naming convention.
5. **Technical requirements against the dependency map.** Is the library a microskill names already a dependency? Which version does the parent POM manage? Does it fit Java 25 and Spring Boot 4?

The griller does not invent work. It asks about a non-functional point only when a source raises it.

**A microskill's question is a prompt for the griller, not a question to pass on as it stands** (T-5). Five matched skills can carry forty questions between them, and most features settle most of them already.
- The griller asks one only when the inputs leave it open, and words it for this feature.
- When the inputs already answer it, the answer becomes a TR with status agreed, traced to the chunk or note that gives it. No question is asked.
- When it does not apply to this feature, the griller drops it.

**A new answerer, `tech-lead`,** for technical questions. Today the answerers are `developer`, `ba` and `api-designer`, and the tech lead is already a pilot role (context.md).

**The checks grow to match.**
- Stage 5 exit: every note is traced to a TR, or was rejected by the developer; every microskill applied is listed.
- `check plan`: every TR is covered by a task or waived, as for FRs.

**Evals.** The sample design gets a notes file and sample microskills, with seeded technical issues and an answer key. For example, a note's library name breaks the convention, and the design's direct call contradicts a microskill. The technical run is then measured like the functional one, with these rules (T-5):
- **The two tracks are scored apart.** The functional run keeps D-063's pass mark and its past figures. The technical run gets its own recall and false-alarm marks, set after its first baseline run, as D-063's were. A microskill question asked although the inputs already answer it counts as a false alarm.
- **A sample nobody tunes on** (R-12). The second sample design gets technical seeds too, written by a fresh-context agent that never sees the griller's prompt. The griller's technical passes are tuned on the first sample only.
- **Baseline:** the same technical run with the `Questions` sections left out. The difference shows whether the knowledge helps the grilling.

### 14.4 DD-28. The knowledge base: microskills (points 2 and 6)

No enterprise knowledge exists yet (the user, 2026-12-14). So the framework defines the knowledge base: what a skill holds, how it is found, and how its standards are kept.

Two aims pull against each other: no session should carry knowledge it does not need, and no standard should be missed. The design meets both this way:
- code decides which knowledge **must** apply, from facts it can read;
- agents decide only which further knowledge **may** apply;
- code and the reviewer check afterwards what the work actually touched.

#### 14.4.1 Microskills

A microskill covers one concern, and is small enough to read whole: "how to use S3", not "AWS". There are two kinds:

| Kind | Covers | Examples (the user's) | Usually matched by |
|---|---|---|---|
| `integration` | One system: the library to use, configuration, authentication, its errors, the test double | S3, AMQ, the token service, each provider system | A system name in the inputs; an artifact in the POM |
| `practice` | One engineering concern, across systems | Parallel processing, exception handling, securing API endpoints | The work: a task that names contract operations, the files it touches, the code in its diff. Where no fact shows it (concurrent calls), the planner's judgement |

- **IDs** have the form `<domain>.<topic>`: `integration.s3`, `integration.amq`, `security.token-service`, `concurrency.parallel-calls`, `errors.exception-handling`, `security.endpoint-auth`. Plans, reviews and audit reports cite skills by ID.
- **Folders** (T-8). Each skill lives in `knowledge/<name>/`, where the name is the ID with a hyphen in place of the dot: `knowledge/integration-s3/`. The Agent Skills format requires a skill's `name` to equal its folder name, and a name takes lower-case letters, digits and hyphens only, so a nested `knowledge/<domain>/<topic>/` would not be a valid skill. Lint checks that the ID, the name and the folder agree.
- **`requires`:** a skill names the skills it rests on. For example, `integration.provider-x` requires `security.token-service` and `resilience.timeouts`. The jar adds the whole chain, so choosing one skill never leaves out its base.

#### 14.4.2 What a microskill holds

A microskill is a `SKILL.md`, in the open Agent Skills format, with fixed sections. Each section is for a different reader:

| Section | Holds | Read by |
|---|---|---|
| Front matter | name, a one-line description, the metadata below | The jar only |
| `## Use when` | One to three lines | The planner, and `find` results (the card) |
| `## Questions` | What a design must settle when this skill applies. Parallel calls: "If one of three providers fails, is the answer partial, or an error?" | The griller |
| `## Must` | The standard: numbered rules (`M1`, `M2`...), each one checkable | The builder and the reviewer |
| `## How` | The approach, short: the library, its configuration, the pattern | The builder |
| `## Check` | How to confirm each Must rule | The reviewer |
| `## References` | Paths to examples, configuration samples and code snippets in the skill's folder | Read on demand |

The metadata goes under `metadata`, as flat keys:

```yaml
---
name: integration-s3
description: Store and read objects in S3 from a Spring Boot service.
metadata:
  aisdlc-id: integration.s3
  aisdlc-kind: integration
  aisdlc-aliases: "s3, object storage, bucket, presigned url"
  aisdlc-artifacts: "software.amazon.awssdk:s3"
  aisdlc-requires: "security.secrets, resilience.timeouts"
---
```

An artifact may end with the major version the skill was written for, for example `com.acme:carrier-client:2`. The jar compares it with the version the dependency map shows, which is how it finds version drift without reading prose (DD-32, T-16).

A practice skill is matched by the work instead:

```yaml
  aisdlc-id: security.endpoint-auth
  aisdlc-kind: practice
  aisdlc-when-operations: "any"
  aisdlc-when-files: "**/*Controller.java"
  aisdlc-when-code: "@RestController, @RequestMapping, SecurityFilterChain"
```

- `aisdlc-when-operations` matches a task that names contract operations, which the plan already records (`Operations`).
- `aisdlc-when-files` is tested against the plain paths a task lists, and always against the real diff (section 14.4.4, layer 4).
- `aisdlc-when-code` is tested against the diff only.
- **A task's `Kind` is not used for matching** (T-2). Today it is only `code` or `contract-setup`. A finer kind, such as "endpoint", would be the planner's judgement, and a rule must rest on a fact.

**Size caps,** checked by lint: `Use when` at most 3 lines, `Questions` at most 8, `Must` at most 12 rules, and the whole `SKILL.md` at most 100 lines. References have no cap, because they are read only on demand.

#### 14.4.3 Gradual disclosure: four levels

| Level | What | Size | Who gets it, and how |
|---|---|---|---|
| 0. Catalogue | IDs and aliases, by domain | One line per skill | No session gets it inline. The jar searches it, and an agent can run `aisdlc knowledge find <words>` |
| 1. Card | ID, description, `Use when`, `requires` | About 4 lines | The planner, for each candidate; `find` results |
| 2. Sections | `Questions` for the griller; `Must`, `How` and `Check` for the builder and the reviewer | Up to 100 lines | Inlined into the brief of the step that needs that section, and only that section |
| 3. References | Examples and samples | Any | Names only; read with `aisdlc knowledge show <id> --ref <file>` when used |

So no session holds the catalogue, each agent gets only the sections its job needs, and examples are read only when they are used.

**Every read goes through the jar** (T-9). The team kit and the other knowledge sources sit outside the service repo, under the user profile. A plain file read there may need an approval of its own in the CLI, and the jar could not log it. Through `knowledge show`, a read works the same way in the CLI and the UI, and it lands in the read log that the review and the retro use.

**`knowledge find`** is a plain word search over each skill's ID, description and aliases. It uses no model and no embeddings.

#### 14.4.4 Who decides which knowledge a task uses

The user asked whether the agent should decide from the task. Not the builder alone. Midway through a task it chooses by judgement, so a skill it never thinks of is missed, and nobody notices. Instead, four layers each catch what the layer before can miss:

1. **Rules, run by the jar.** These matches cannot be missed, because the jar computes them itself and puts them into the brief. They do not depend on what an agent wrote. The jar matches each skill's metadata against facts it can read, at two moments, because the facts arrive at two moments (T-1):
   - **For the feature, before grilling and again before planning:**
     - system names and aliases in the inputs and, once they exist, the TRs;
     - artifacts in the POM and the dependency map (DD-29).

     The result is the feature's list, `## Knowledge applied`, each entry with the place that matched.
   - **For each task, once the plan exists** (T-3):
     - the task covers a TR whose source is a skill, so it uses that skill;
     - the task names contract operations, so it uses the skills with `aisdlc-when-operations`;
     - the task lists a plain path that a skill's `aisdlc-when-files` matches. A glob in the plan proves nothing against a glob in a skill, so layer 4 tests the real diff.
   - `requires` is followed at both moments.
   - **A name matches as a whole word or phrase,** never as part of a word, and without regard to case (T-4). Lint warns about an alias that is one everyday word, such as "bucket" or "token", because it would match designs that have nothing to do with the skill.
   - **The jar builds each brief from its own result:** the rule matches, plus the planner's `Uses`, minus the waivers. So a rule match reaches the builder and the reviewer even when the plan leaves it out, and nothing has to block for that to hold.
   - **`check plan` warns** (DD-8) about three things: a task whose `Uses` lacks one of its rule matches, a `Uses` entry with an unknown ID, and a skill in `## Knowledge applied` that no task uses and nobody waived. The last one is the knowledge-side twin of "every requirement is covered or waived".
2. **Judgement, by the planner, once per plan.** The planner sees the clarifications and the cards of the feature's matches. It may run `aisdlc knowledge find` for more. It writes each task's `Uses`, with a reason for each skill.
   - It adds what the rules cannot see. For example, "these three calls run in parallel" adds `concurrency.parallel-calls`.
   - It cannot remove a rule match: the jar adds it to the brief all the same. Only the developer can remove one, with `aisdlc knowledge waive <id> --reason <text>` (human-only, added to DD-5's list). The waiver covers the whole feature (a false name match), one task (`--task <task>`), or one rule of the skill (`--rule M2`).
   - The tech lead sees the knowledge in the plan PR, before any code exists: `plan.md` shows the planner's `Uses`, and the plan's audit report lists, for each task, every skill its brief will carry and where it came from (a rule, the planner, or `requires`).
3. **On demand, by the builder.** If the work turns up something new, the builder runs `aisdlc knowledge find` and `aisdlc knowledge show`. The jar logs each read, and the review brief lists them.
4. **Checked afterwards, by the jar and the reviewer.**
   - When the builder hands the task back, the jar matches the skills' file and code rules against the actual diff. A matching skill that the task's brief did not carry is a **knowledge gap**. It goes into the review, and into the audit report.
   - **A gap's standard is still checked** (T-10). The reviewer's brief carries the `Must` and `Check` of each gap skill, beside those of the skills used. So the builder may have missed the skill, but the review does not.
   - The reviewer checks every `Must` rule of every skill used. A breach is a finding that cites the rule, for example `security.endpoint-auth M2`.
   - **A breach is an ordinary review finding** (T-10). It follows the rules findings already have (DD-4):
     - the reviewer proves it with a test run, or with a file-and-line reference against the named rule. This extends R-26, which today names requirements and clarifications only;
     - the fix brief carries the skill's `Must` and `How`, so a builder that never saw the skill has it for the fix;
     - when the rule is wrong for this task, the developer waives it (`knowledge waive <id> --task <task> --rule M2`). The waiver closes the finding and goes to the retro. Without this, a rule that is out of date would cost fix rounds on every feature until the kit changed.
   - A gap only warns, and no setting makes it block (the user, 2026-12-14). Blocking would push people away from the tool. Gaps go to the retro instead (DD-32), where the team decides whether the skill's rules or the plan was wrong.

**New knowledge after the clarifications** (T-22). A POM change or a late document can match a skill after stage 5. The jar adds it to the briefs of the tasks it matches at once, and the next audit report lists it. No grilling round opens for it by itself: `status` shows "new knowledge since the clarifications", and the developer runs `/aisdlc:grill` again if its questions matter.

**Later, the strongest guarantee:** a skill can carry an executable check, such as an ArchUnit test, that `precheck` runs. Then code enforces the rule, not a model.

#### 14.4.5 Knowledge feeds the grilling

The griller's technical run gets the `Questions` section of each skill the rules match for the feature (section 14.4.4, layer 1), with the skills they require, and nothing else from the skills. It treats each question as a prompt, and asks only what the inputs leave open (DD-27).

Example: the design names Provider X and three parallel calls. The griller gets the questions of `integration.provider-x`, `security.token-service` and `concurrency.parallel-calls`: partial failure, timeouts, token caching. Those are the technical requirements that need grilling out (point 4), and the griller reads no skill bodies to find them.

#### 14.4.6 Instructions or microskills?

- **An instruction** applies to every task, so every brief inlines it. Keep it short.
- **A microskill** applies to some tasks, so it is loaded only for those.
- **The rule for authors:** if a rule holds for every class you write, it is an instruction; otherwise it is a microskill. The rule is for what teams add from now on. Today's platform files stay as they are in the first cut (section 14.7, rule 6).

#### 14.4.7 Where the knowledge lives, and who keeps it

**The team owns it** (the user, 2026-12-14). So a team's knowledge lives in the team kit's `knowledge/` folder, and knowledge shared by several teams lives in a repo of its own (below). `setup` already clones the team kit at its latest release tag, and `lint-kit` already checks it, so the team's own knowledge needs no new repo and no new clone step. A shared source is a further clone (below).

The folder sits at the kit's root, beside `plugin/` and never inside it (T-8). Setup registers only `plugin/` with the CLI, so no microskill is ever loaded as a Copilot skill, and none of their descriptions reaches a normal session (section 14.4.8).

**The enterprise skill library, and several sources** (T-18, T-32). Q-041 records a parallel effort in the company to build an enterprise skill library. The user, 2026-12-14: that effort is still going on, "but if we build the team kit's knowledge folder, maybe we can get it adopted as the knowledge framework. So let's make it scalable." So the first cut reads knowledge from a list of sources, not from the team kit alone:

- **A knowledge source is a `knowledge/` folder,** at the root of a git repo. The team kit is one source. A knowledge-only repo, with no `plugin/` folder, is another. Both hold the same microskills, in the same format, under the same lint.
- **Configuration:** `knowledge.sources` lists the further repos, each with a name and a git URL. The team kit's own folder needs no entry. The list is usually set once, in the team kit's configuration, so a developer sets nothing.
  - The host must be the configured ADO organisation (D-015).
  - `setup` clones each source beside the team kit, with the developer's git sign-in, and holds it at its highest release tag. `update` moves each one to its newest tag. This is the code path the team kit already has.
  - A source that cannot be cloned is left out with a warning, and the rest are used. One that cannot be fetched stays on the tag it has.
  - **A release that fails lint** is handled as the team kit's is today: at `update`, the source stays on its old tag, with a warning. At a first `setup`, a team kit that breaks a safety rule stops setup (the user's choice, section 14.11). A further source that breaks one is left out whole, with a warning, and `doctor` keeps showing it. Nothing of a knowledge-only source is ever registered with the CLI, and one shared repo should not stop every team's setup.
- **A source stands alone.** A microskill is a plain Agent Skills `SKILL.md` with `aisdlc-` metadata, and it needs nothing else from this framework. `aisdlc lint-kit` checks a knowledge-only repo too, and that repo's pipeline runs `lint-kit --strict`. So the enterprise effort, or any other team, can take the format and the lint without taking the workflow.
- **IDs are unique across all sources,** and nothing is overridden by name (DD-13).
  - Two sources with the same ID, or the same folder name, is a structure failure. The order is the sources in `knowledge.sources` as listed, then the team kit. The skill from the earlier source is used, the other is left out, and `setup`, `update` and `doctor` name both in a warning. So a team kit never takes over a shared skill by giving its own the same ID.
  - A team replaces another source's skill only through configuration, with a skill under an ID of its own, for example `knowledge.replace: { errors.exception-handling: errors.exception-handling-team-x }`. The replacement is recorded, as an agent replacement is.
- **Each skill carries its source.** The catalogue, the audit report, the UI's lists and the retro's suggestions show which source a skill came from. A skill may name its owner (`aisdlc-owner`, a team or a role). So a retro suggestion says which repo its PR goes to, and who reviews it.
- **Each brief records every source's commit.** Where this section says "the kit commit", that is the commit of each source the brief drew from.
- **The catalogue is built once,** at `setup` and `update`, from all sources, and kept in the user profile. `knowledge find` and the rule matching read that one file, so their cost does not grow with the number of repos.

Q-041 stays open, with a direction: offer this format and its lint to the enterprise effort as the knowledge framework. If that effort settles on another format, a source of that kind needs a reader of its own, and that would be a later design.

**Later, one more level:** the repo's own `.aisdlc/knowledge/`. It is not `.github/skills/`, because the CLI loads that folder into every normal session, which is the clutter point 6 rules out.

**Lint** (`lint-kit`, for every source: at each of its releases, at `setup` and at `update`):
- the sections and the size caps;
- unique IDs, and the ID, the `name` and the folder agree (section 14.4.1);
- every `requires` resolves, with no cycle;
- every `Must` rule has a `Check`;
- an alias that is one everyday word (section 14.4.4);
- plain English (D-067), because skills are instructions to a model;
- reference files only (`md`, `txt`, `json`, `yaml`, `csv`; code samples as `.md`); no scripts, hooks or MCP servers.

**What a failed rule does** (T-11). Today a kit that fails lint stops `setup` (N-16). If the knowledge rules did the same, one badly written microskill would stop setup and update for the whole team, which is the kind of block the user ruled out for knowledge gaps. So the rules fall into three groups:

| Rule | At `setup` and `update` |
|---|---|
| Safety: a script, a hook, an MCP server, a file type not on the list | A team kit: `setup` stops, as for the kit's other safety rules (N-16), and `update` keeps the old tag. A further source: see above |
| Structure: a missing section, a duplicate ID, a `requires` that does not resolve, a cycle, a `Must` rule with no `Check` | That skill, and any skill that requires it, is left out of the catalogue. `setup`, `update` and `doctor` each name it in a warning |
| Quality: a size cap, plain English, an everyday-word alias | A warning only. The skill is used |

The kit's own pipeline runs `aisdlc lint-kit --strict`, where every rule fails the build. So the place that stops a bad microskill is the kit's PR, in front of its author, not a developer's setup.

**Owners and versions:**
- Each source's branch policy decides who approves a change. Optional required reviewers per domain.
- Releases are tags. `aisdlc update` moves every developer to the latest one of each source.
- First cut: each brief records the kit commit it used, so the audit report shows which version of each rule applied.
- First cut, for an update in the middle of a feature (T-12): `aisdlc update` names the open features on this machine that use a skill the update changed. Their next briefs carry the new text, so a reviewer may check a rule the builder never saw. The review brief marks each such rule "changed since the build", and the audit report shows both kit commits.
- Later: a feature fixes the kit commit at `aisdlc start`, and a kit update reaches an open feature only through `aisdlc knowledge refresh` (human-only), which runs the matching again and reports what changed.

**A starter set of five samples.** Written from public Spring Boot 4 and Java 25 practice, and chosen to fit the sample design, so the evals can test every mechanism on it:

| Sample | Fits the sample design because | Tests |
|---|---|---|
| `integration.carrier-gateway` | The design calls the Carrier Gateway (flow step 4) | A name rule; `requires` |
| `resilience.timeouts` | Required by the integration skill. The design leaves timeouts and retries "to be agreed" | `Questions` reaching the griller |
| `security.token-service` | Required by the integration skill. The design does not say how the API signs in to its back ends | `Questions`; a seeded technical issue |
| `security.endpoint-auth` | The API validates a JWT and its scopes (FR-05) | A file and operations rule; the gap check |
| `concurrency.parallel-calls` | Carrier and payment calls can run side by side, and FR-06 wants a partial answer when the carrier is down. Nothing covers a payment failure | The planner's judgement (no rule sees it); a seeded technical issue |

They are marked as samples, with gaps left for the team's facts: addresses, approved libraries and versions. The team replaces the content and keeps the shape. S3, AMQ and exception handling come next. The sample design has no S3 or AMQ, so the evals could not test those yet.

The samples ship with the platform, in `platform/samples/team-kit/knowledge/`, as the start of a sample team kit. (No platform sample team kit existed before slice 2; the only sample kit was the build eval's, with one skill. Corrected by the slice 2 spec, section 19.) A team copies them into its own kit's `knowledge/` folder; the build eval adds them to its kit only when asked. A pilot team's real kit starts with an empty `knowledge/` folder, and until the team writes its first microskills, the pilot gets nothing from DD-28. Recommended: the tech lead writes three to five real microskills from the samples before the pilot's first feature. This is a dependency on the team, like the mirror and the image.

**Help for authors:**
- First cut: the microskill template, `lint-kit`, and a page in the usage guide on writing a microskill.
- Later: `/aisdlc:knowledge-new`, which drafts a microskill from the template and from code the author points at, then runs lint.
- Later: a microskill can carry an eval case, a small task run with and without the skill and graded on its `Must` rules. This is the same method as the griller's evals (R-12).

#### 14.4.8 Normal Copilot sessions

Installing every microskill as a Copilot skill would put every description into every session: the clutter point 6 rules out.

So in the first cut, knowledge stays inside the workflow.

Later, an optional entry skill, `knowledge`, with one description. It tells the model to run `aisdlc knowledge find` and `aisdlc knowledge show`. The session holds one line, and the whole base sits behind it. It would be opt-in, through `aisdlc setup --knowledge`, like `--standards`. That is a small change to DD-23.

#### 14.4.9 What it costs in context

Take an example: 150 microskills, and a task that builds one endpoint that calls Provider X in parallel.

| Who | Gets | About |
|---|---|---|
| Every session | Nothing, or the entry skill's one line | 0–1 line |
| Griller, technical run | The `Questions` of about 5 matched skills | 40 lines |
| Planner, once per plan | About 20 cards | 80 lines |
| Builder, per task | `Must` and `How` of 3–4 skills | 150–250 lines |
| Reviewer, per phase | `Must` and `Check` of the phase's skills | Similar to the builder |

**Stage by stage:**

| Stage | Gets | Does |
|---|---|---|
| Griller, technical run | The `Questions` of the matched skills; the cards on request | Writes the TRs and `## Knowledge applied` in the clarifications record |
| Planner | `## Knowledge applied`, and the cards of the feature's matches | Writes each task's `Uses`, with reasons. `check plan` warns about an unknown ID, a missing rule match, and an applied skill that no task uses (section 14.4.4) |
| Builder | Its task's skills, as the jar computes them (rule matches, the plan's `Uses`, minus waivers): `Must` and `How` inline, references by name | Follows them; may `find` and `show` more, which is logged |
| Reviewer | The phase's skills and its gap skills: `Must` and `Check` | Records breaches as findings that cite the rule |
| PR description and audit report | The skills used per task, the waivers and gaps, and the kit commit | — |
| Retro (DD-32) | The jar's evidence list, and the cards and sections of the skills it concerns | Suggests changes to the microskills, for the owner of each skill's source |

### 14.5 DD-29. The internal dependency map (point 3)

**What it does.** `aisdlc deps map` starts from the service's POM and follows every artifact whose groupId starts with a configured prefix (`deps.internalGroups`, for example `com.acme.`):
- the parent chain;
- the dependencies;
- the imported BOMs.

It then does the same through each internal artifact's own POM, up to `deps.maxDepth` (4 to start) and `deps.maxArtifacts` (40 to start).

Maven's resolved tree already holds every transitive dependency, at the version the service really gets. So the map takes versions from the service's own tree. The walk through each internal artifact's POM adds what that tree does not show: the artifact's own parent chain and the BOMs it imports (T-13).

**Mirror first, clone only when needed.**
1. Maven resolves the graph through the mirror with `dependency:tree`. That is a goal of the plugin `docs api` already runs for `dependency:get`, so it needs no plugin the mirror has not served before.
   - **The parent chain and the imported BOMs** (T-29). The jar reads each POM's `<parent>` and its import-scope entries itself, and fetches each of those POMs with `dependency:get`, the way `docs api` already fetches jars. `help:effective-pom` would need a second plugin that nothing uses today.
   - A version written as a property is looked up in the chain's own `<properties>`. One that cannot be found there is marked "version not resolved" in the map.
2. For each internal artifact, the jar takes its POM and sources jar from the mirror, at the exact version the service uses. That covers the parent POM's rules and a library's API, and is usually enough.
   - **This reuses `docs api`** (T-13), which already fetches a sources jar, or else a Javadoc jar, with `dependency:get`. `deps` adds the map and the search. Reading a class stays with `aisdlc docs api <group:artifact> <class>`.
   - **An internal library may have neither jar,** where its build does not publish sources. `docs api` fails for it today. So the jar then lists the library's public classes and method signatures from the binary jar, with `javap`, and the map marks the artifact "signatures only". Both paths are built, and `doctor --probe` reports which one the VDI's mirror needs (DD-25).
   - **Which `javap`** (T-29): the one in the JDK that Maven runs on, which `mvnw -v` names. The tool itself may run on a plain Java runtime that has no `javap`, so it does not look beside its own `java`. `doctor --probe` checks that this `javap` is there. Without it, the map marks the artifact "no API listed".
3. A git clone happens only on request: `aisdlc deps clone <group:artifact>`, or `deps.clone: parents` for the parent chain.
   - The repo URL comes from the POM's `<scm>` element, or else from a naming rule in configuration, for example `https://dev.azure.com/{org}/{project}/_git/{artifactId}`.
   - The host must be the configured ADO organisation, which keeps it inside D-015. Git's existing sign-in is used, as the jar already does to push.
   - The clone is shallow and read-only. It is taken at the tag that matches the version in use. If there is no such tag, it takes the default branch and marks it "not the version in use".

**Where it goes.** The jars stay where Maven puts them, in its local repository. Only what the jar derives goes into one shared cache outside every repo, `<user home>\cache\deps\` (by default `%LOCALAPPDATA%\aisdlc\cache\deps\`; section 19 says how a developer moves it): the unpacked sources that `deps find` searches, the signature lists and, later, the clones. So nothing is in a service's tree or its tree hash, no jar is kept twice, and every feature and repo reuses the cache.

**What agents see.** A map, `.aisdlc/local/deps.md`, with one line per artifact:
- coordinates, version and scope;
- whether it is a parent or a dependency;
- its place in the cache;
- the first line of its README;
- its top-level packages.

Forty artifacts make about forty lines. Agents read the map with `aisdlc deps show`, and search the cache with `aisdlc deps find <text|class>`, which returns file-and-line hits, not whole files.

**Who runs it.**
- `step` runs `deps map` as a mechanical step at the end of stage 1, after `input done`, when `deps.internalGroups` is set. It runs it again when the POM's hash changes.
- **Quick mode** has no stage 1 (T-34). There, `step` builds the map just before the short plan, when `deps.internalGroups` is set. Without that, matching by artifact would rest on the service's own POM alone.
- The developer can run it at any time, also outside a feature, through a thin `/aisdlc:deps` skill or the command.
- Agents never clone, because `guard-shell` already refuses git's remote commands. Fetching stays with the jar.

**When the map cannot be built** (T-13): the mirror is unreachable, or an artifact does not resolve. The workflow goes on without it. `step` records the failure as `infrastructure` (DD-4) and warns, the map marks what is missing, and `status` shows it. Matching by artifact then uses the service's POM alone.

**Evidence, not instructions.** A README line, a source file or a POM comment from a dependency falls under the untrusted-input rule, like the design.

**What it feeds.** Microskill matching, through `aisdlc-artifacts` (layer 1 of section 14.4.4), and the technical run (check 5 in DD-27).

**How it is tested before delivery** (T-13). The laptop has no internal artifacts and no internal mirror, and code reaches the VDI only once (D-054). So the tests use a local file repository as the mirror, holding made-up internal artifacts: a parent POM, an imported BOM, a library with a sources jar, and one with neither a sources nor a Javadoc jar. What only the VDI can settle is listed in section 14.9.

### 14.6 DD-30. Work in another repo: linked features (from point 1's utility project)

Today one feature lives in one repo. Its branches, guards, tree hash, precheck and the session's working folder all assume that.

**Recommended: linked features.** When the clarifications place work in another repo (a TR with a `repo`), it becomes a feature of its own in that repo, linked to the home feature.
1. **A new repo:** the jar proposes its name from the naming convention, if a microskill states one. The developer creates the repo in ADO by hand, because the ADO adapter is a stub (DD-18), and clones it.
2. **Starting it:** `aisdlc start --linked-to <home repo>#<feature>`, where the home repo is the path of its clone on this machine. The linked feature starts with an input source the jar builds from the home feature: the relevant TRs, notes and knowledge. This is an ordinary technical document source (DD-26), so nothing new is needed to ingest or grill it. Its grilling is short, mostly the technical run.
3. **Its first task in a new repo** is `Kind: scaffold`, from the enterprise library template. A microskill names the parent POM and the layout.
4. **Order:** a home task that needs the library carries `Needs: <link>#P1`. Until that phase is done, `step` answers `human`: "build linked feature util-x, phase 1, first".
   - **How the home feature knows** (T-14). The link records the other clone's path, and the jar reads that feature's local state there. It only reads. If the clone has moved or is on another machine, the developer confirms by hand with `aisdlc needs done <task>` (human-only).
   - **Getting the artifact.** When the linked phase is done, its `step` runs the Maven wrapper's `install` as a mechanical step, after the green precheck. The precheck itself stays `verify`, as in every repo. The home service then builds against that snapshot from the local Maven repository.
5. **Pull requests:** the service's PR passes the pipeline only once the library is released to the feed. The home PR description says which PR to merge and release first. Releasing is the team's pipeline, never an agent's (D-002).
   - **From snapshot to release** (T-14). While the library is unreleased, the home POM names its snapshot version, which the pipeline cannot resolve. So the home plan's last phase carries a task "move to the released version of util-x", with `Needs: <link>#released`. The developer confirms the release with `aisdlc needs done`, and the task then changes the one version line.
6. **The UI** shows the link in the features list. Each feature shows the other's state.

**Why not one feature across several repos.** Every rule would need a repo key: the clean tree, the branch, the tree hash, guards in each repo's local settings, and the session's working folder. It is also unchecked whether CLI 1.0.96's guards and file permissions follow edits into a second folder. Linked features keep each repo's rules exactly as they are.

### 14.7 DD-31. The context budget (point 5)

Eight rules, enforced by the jar where code can enforce them:
1. **Index in the brief, the full text on demand.** A brief lists sources as a path and one line, and the agent reads what it needs. Today's design chunks already work this way. Only short, must-read text is inline: the notes, the clarifications the task relies on, and the sections of the task's microskills (section 14.4.3).
2. **The jar chooses each step's slice, in code:**
   - griller: the index of every source, and the `Questions` of the matched microskills;
   - planner: the record (FRs, TRs, knowledge applied) and the candidate cards, not the sources;
   - builder: its task's `Uses`, `Relies on` and files;
   - reviewer: the same for the phase.
3. **Distil once.** The clarifications record turns every source into FRs and TRs once. Later stages do not read the raw sources again, unless a task names a chunk.
4. **Budgets in code:**
   - `lint-kit` caps each microskill section and each instruction file;
   - the jar measures every brief and warns over `briefs.maxChars`;
   - the measures report brief sizes per stage, so the token work after the pilot (D-016) starts from data.
5. **Large material stays on disk.** Input chunks, microskill references, the dependency cache and clones are searched (`grep`, `knowledge find`, `deps find`), never inlined.
6. **Inline less of the instructions.** Today every brief inlines every instruction file in full: the platform's, the standards and each team file.
   - **First cut: the rule for authors only** (T-15). A conditional standard is written as a microskill, not as an instruction (section 14.4.6). Today's platform files do not move: the two together are 75 lines, so moving their few conditional lines would save almost nothing. It would also take those lines out of `setup --standards`, which gives a normal session the standards file and no microskills.
   - An author meets the rule at rule 4's cap on instruction files: the lint warning names it.
   - Later: an instruction file may name the stages it is for (`stages:` in its front matter). The default stays "all", so nothing changes until a file says so.
7. **Subagents stay context firewalls** (DD-3). Each agent run starts fresh from its brief, and the main session only relays.
8. **Caching lowers the cost, not the context** (the user's question, 2026-12-14).
   - A cached token still fills the context window, and still competes for the model's attention. So caching does nothing for clutter or for missed standards. Only rules 1 to 7 help there.
   - Whichever layer picks a microskill, the same sections end up in the run. So caching favours neither way of choosing.
   - The engine already caches on its own. Each model call's usage reports `cacheReadTokens` and `cacheWriteTokens`, which the jar already reads on CLI 1.0.96 (1c B-21). The usage event of SDK 1.0.34 also has the cache's lifetime: `cacheTtlSeconds`, `cachePolicyTtlSeconds` and `cacheExpiresAt`, read from the classes in the 1.0.34 jar (T-26). Whether CLI 1.0.96 fills them in is checked from its session log, not assumed. Within one run, every tool call sends the whole conversation again, so the brief is paid in full once and then read from the cache.
   - **The briefs keep today's order** (T-25). An earlier draft put each brief's stable parts first, so that sessions could share a cached start. That cannot work:
     - An agent never gets its brief as prompt text. Its prompt is one sentence, "Read the brief file at `.aisdlc/local/briefs/<random>.md` and follow it" (`HandOff`), and the jar gives each brief a random name (`Briefs`).
     - So the brief reaches the model as the result of a file read. In front of it sit a file name and a call ID that differ in every run. A cache reuses only a start that is word for word the same, so no order of the brief's parts gives two sessions a shared start.
     - Within one session, the cache already covers the brief, whatever its order.

     With no reorder, no brief template changes for it, and the grilling evals need no extra run, which would have spent credits (Q-047).
   - **First cut: measure only.** The measures report cache read and write tokens per step. They matter (the laptop's billing records, slice 1c B-21): for `claude-sonnet-5.5`, a cache write costs USD 2.50 per million tokens and a cache read USD 0.10, a twenty-fifth of it, and cache writes were about 54% of the laptop's month.
   - **Later, only if those figures show that reuse across sessions is worth having:** the way to get it is to put the fixed text in the agent file itself, not in the brief. That would be a design of its own.
   - Nothing more is designed for caching unless the pilot's numbers show a need (Q-047).

### 14.8 DD-32. The retro: auditing the knowledge (the user's request, 2026-12-14)

**What it is.** A last stage, 12, after Finish. One agent run reads the evidence of how the knowledge served this feature, and suggests changes to the microskills:
- a skill that is out of date;
- a better option;
- a rule that is unclear or wrong;
- a skill that is missing.

It changes nothing itself. The owner of each skill's source decides: the team for its kit, the owning group for a shared source (section 14.4.7).

**The stage number** (T-35). In the code today, 12 is the "complete" marker that follows Finish, with no handler behind it. The retro takes 12, and the marker moves to 13. The state file's schema number goes up, and a feature that is already complete stays complete.

**The jar gathers the evidence first, in code.** It comes in two groups (T-16).

Signals. Each one points at a skill, and any one of them starts a run:
- the knowledge gaps (section 14.4.4, layer 4), and the waivers with their reasons;
- a skill the builder looked up that its brief did not carry, and `find` searches that found nothing (a missing skill);
- review findings that cite a `Must` rule;
- human review comments on a PR that led to a fix (`aisdlc fix`, N-2) in a task that used a skill;
- version drift: a skill's `aisdlc-artifacts` names a major version (section 14.4.2), and the dependency map shows another one;
- the griller's flags (below).

Context. It is given to the run with the signals, but never starts one:
- failed attempts on tasks that used a skill, with the precheck's errors;
- review findings that cite no rule but came up more than once in this feature.

Most tasks use a skill, and failed attempts are common. If those alone started a run, nearly every feature would pay for a retro, and "no evidence, no run" would save nothing.

**No evidence, no run.** If there is no signal, `step` answers `done` ("nothing to review"), and no model is called. That saves credits for the features with something to learn (Q-047). The retro runs in every mode, and with this rule a small quick-mode feature usually costs nothing. In `understand` mode, which builds nothing, the only signals are waivers and the griller's flags.

**It can run again** (T-16). Stage 12 follows Finish, but the PRs are usually still open then, and the tech lead's review comments are the best evidence of a standard that was missed. So `/aisdlc:retro` can be run at any time after stage 12. It gathers the evidence again and calls the model only when there is a signal the last run did not have.

**The agent**, `aisdlc:retro` (standard tier; `agents.retro`):
- reads the evidence, and the cards and sections of the skills it concerns (the levels of section 14.4.3);
- may check with `docs api` (the library versions the mirror holds, their sources and deprecations) and `docs web` (the allow list), as the builder may;
- writes each suggestion with the skill's ID, its kind (out of date, better option, rule unclear, rule wrong, skill missing), the evidence it rests on, the proposed text, and how sure it is.

**No evidence, no suggestion.** A "better option" that rests only on the model's own memory is marked "from model memory, check it", and listed last. A model's memory of libraries and versions can be old or wrong, and agents cannot search the web (DD-21).

**Where the suggestions go.**
- First cut: `.aisdlc/local/retro/<feature>.md`, shown by `/aisdlc:retro` and in the UI, and counted in the measures. The developer takes the accepted ones as a PR, by hand, to the repo of the source the skill came from, which the suggestion names with the skill's owner (section 14.4.7). For a shared source the developer cannot push to, the copied text goes to that owner. The source's next release brings the change to everyone.
- A suggestion's text was written by a model that read the feature's inputs, which are untrusted. It reaches a source only through that PR, under the source's branch policy, so a person reads every word before it becomes an instruction.
- Later: the jar prepares the kit branch and the PR text, as it does for features (DD-18).

**During grilling: flags only.** The technical run already has the matched skills' `Questions`, the design and the dependency map in front of it.
- When it sees a skill contradict them, it writes a flag to `knowledge-flags.json` in the feature folder. For example, a skill names `carrier-client` 2.x, and the parent POM manages 3.x.
- A flag is not a question. It does not interrupt the developer, and it does not count against the false-alarm limit (D-063). If the contradiction changes what gets built, it is also a question (DD-27, check 3).
- The griller does not hunt for better options. That would grow its context and pull it off the feature, and at grilling time there is no evidence yet of how a skill does in use. The retro reads the flags.

**Later:** `aisdlc knowledge audit`, the same review across the whole kit rather than one feature; and retro suggestions for instructions and templates too.

### 14.9 What changes in what is built

| Part | Change |
|---|---|
| `aisdlc-ingest` | `.md`, `.txt`, `.html`, `.xlsx` and `.pptx` sources, beside `.docx`; several sources per feature, from files or a folder; the `both` kind; a repo file's origin and hash; PDF only if needed |
| `aisdlc-engine` | Stage 1 gathers inputs and ends on `input done`; `input remove`; notes, and `note withdraw`; the technical griller run, and running each track only while it has work; TRs in the stage 5 check; `Uses`, waivers, TR coverage and `Needs` in `check plan`; briefs built from the jar's own knowledge result; the knowledge-gap check at hand-back; linked features, with `needs done` and the `install` step; `deps map` as a mechanical step; brief size measures |
| `aisdlc-questions` | A `track` on each question; the `tech-lead` answerer, in `questions add --answerer`, the import and the export |
| New: knowledge | Knowledge sources: the team kit's `knowledge/` folder and the repos in `knowledge.sources`; one catalogue over all of them, built at `setup` and `update`, and its search; each skill's source and owner; rule matching at the two moments, with `requires`; the section cutter; `find`, `show` (references with `--ref`), `waive`; the read log |
| New: retro | Stage 12; the evidence list, split into signals and context; "no evidence, no run"; running again on a new signal; the `aisdlc:retro` agent and its brief; the griller's flags; the `/aisdlc:retro` skill |
| New: deps | Graph through Maven; sources through `docs api`'s route, or signatures from the binary jar; the cache; `deps show` and `deps find` (clones later) |
| `aisdlc-lint` | Knowledge in team kits and in knowledge-only repos (sections, caps, IDs and names, `requires`, Must-to-Check, aliases, plain English); the three groups of rules, and `--strict` |
| `aisdlc-install` | `setup` and `update` clone each repo in `knowledge.sources` and hold it at its highest release tag, as they do the team kit; a source that fails is left out with a warning; `doctor` lists the sources. `setup` and `update` leave a skill with a structure failure out of the catalogue and warn; `update` names the open features whose skills changed |
| `aisdlc-probe` | `doctor --probe` checks that the mirror serves internal POMs, and whether it serves sources jars; it writes the setting that picks sources or signatures (DD-25); it checks that the JDK Maven runs on has `javap` |
| Templates | `clarifications.md` (technical requirements, knowledge applied; `tech-lead` in the `Answerer:` field); `plan.md` (`Uses`, `Needs`; the `Requirements` line takes TR IDs too, where today it takes FR IDs only); briefs (technical run, the builder's and reviewer's knowledge sections; `tech-lead` in every brief that lists the answerers, T-30); the microskill template |
| Agents | The griller's technical passes; the planner's `Uses` with reasons; the builder follows `Must`; the reviewer checks `Must` and gaps; `tech-lead` in the answerer list of the griller's and the two builder agent files, and of `questions-export.md` |
| Skills | `/aisdlc:deps`; `/aisdlc:retro`. `/aisdlc:ingest` becomes the stage 1 skill: the design, other files or a folder, notes (through a file, D-061), and `input done` on the developer's word. The driver rules (`drive.md`) get the `gather-inputs` action (T-34) |
| Platform content | The five sample microskills and the microskill template (section 14.4.7) |
| Guards | New agent commands allowed: `knowledge find`, `knowledge show`, `deps show`, `deps find`. `guard-files` denies agent edits to `notes.md` and `inputs/` |
| DD-5, human-only commands | Added: `knowledge waive`, `needs done` and, later, `knowledge refresh` and `deps clone` |
| UI | Two new screens (Inputs, Retro) and changes to seven existing ones. Section 14.9.1 lists them |
| Evals | Seeded technical issues in both sample designs, the second written by a fresh-context agent; an answer key for each; the technical track scored apart, with a baseline that leaves the `Questions` out; the five sample microskills |
| Tests | A local file repository that stands in for the mirror, with made-up internal artifacts (DD-29). A local bare repo as a second knowledge source, as the team kit's tests already clone from one: a duplicate ID, a replacement, a source that cannot be fetched. The existing stage 1 tests and the eval harness add the `input done` call, because stage 1 no longer ends by itself |
| Section 9 (the VDI checks) | A new check 19, settled in two places (T-13).<br>**VDI notes**, taken by hand: the internal groupId prefix or prefixes; the parent POM's coordinates; whether one internal library's page on the mirror lists a `-sources.jar`.<br>**Self-test:** the mirror serves an internal POM through Maven; sources jars are there or not, which picks sources or signatures.<br>**If it fails:** signatures from the binary jar; with no internal POMs at all, the map holds the service's own POM only.<br>(When clones come later: do internal POMs carry `<scm>`, and does git's sign-in clone from the ADO organisation, as it already pushes?) |

Code reaches the VDI only once (D-054), so these changes are built and tested on the laptop before delivery. The model checks wait for the credits to reset on 2027-01-01.

#### 14.9.1 The UI, screen by screen (T-24)

Everything a developer can do in the CLI must also work in the UI (D-001), and a human-only command is a button there (DD-5). The stage runner itself needs no change: the new runs and mechanical steps arrive as `step` answers, which it already carries out (DD-19).

| Screen | Change | First cut |
|---|---|---|
| **Inputs** (new) | The feature's sources in one list: the design, each extra document, each URL, the notes. Each row shows its kind, its origin, its chunk count and "changed since it was added", with **Remove** (`input remove`), and **Withdraw** on a note.<br>• **The design** has its own field, as today, so it is never mistaken for an extra document.<br>• **Add a file or folder:** a path on this machine, with the kind (`both` by default). The timeline already takes the design's path this way. It is not a browser upload (T-27): an upload does not tell the server where the file came from, so a repo file could not keep its origin path and hash, and "changed since it was added" could not work. A format that is refused shows the "save it as" message.<br>• **Add a URL**, with the reason when it is refused.<br>• **Add a note:** a text box. The words go to the jar as typed, so no shell touches them (D-061) | Yes |
| **Retro** (new) | The evidence, as signals and context; each suggestion with its skill, the skill's source and owner, kind, evidence, proposed text and how sure it is; "from model memory" ones last. A copy button for the proposed text, for the kit PR. **Run again**, which calls the model only on a new signal | Yes |
| Features list | The start form does not change: it takes the name, the mode, a description and whether the API changes, and never asked for a design (T-27). A linked feature shows its link as one line of text | Yes. The linked view, with each feature's state, is later (DD-30) |
| Timeline | Stage 1 reads "Gather inputs". Its box keeps today's field for the design's path, now optional. It also lists the inputs added so far, links to the Inputs screen for the other documents and the notes, and has the **Inputs complete** button (`input done`). Stage 12, Retro, is added. Each grilling round shows which tracks ran. New badges: "no design mapping table" at stage 3, "dependency map not built", "new knowledge since the clarifications". A `Needs` answer shows its **Confirm** button (`needs done`) | Yes |
| Grilling Q&A | Each question shows its track, with a filter. `tech-lead` joins the answerers, in **Answer for** and in the export | Yes |
| Review page, `clarifications.md` | The technical requirements, each with its source. `## Knowledge applied`, each skill with the place that matched, and a **Waive** button for a false match, which asks for the reason | Yes |
| Review page, `plan.md` | Each task's skills and where each came from (a rule, the planner, `requires`), the `check plan` warnings, and **Waive** for one task | Yes |
| Progress | For each task: its skills, any knowledge gap, and each `Must` finding with **Waive this rule**. A rule the kit changed is marked "changed since the build" | Yes |
| PR panel | No new control. The prepared description now lists the skills used, the waivers, the gaps and the kit commit, and for a linked feature the PR to merge first | Yes |
| Usage | Brief sizes per stage, and cache read and write tokens per step (DD-31, rules 4 and 8) | Yes |
| Live run panel | No change. `knowledge find`, `knowledge show`, `deps show` and `deps find` appear as an agent's tool calls, like any other command | — |
| Dependency map; a browser for the knowledge catalogue | Read-only views | Later. In the first cut the developer uses `aisdlc deps show` and `aisdlc knowledge find` in a terminal |

- **The permission handler** refuses `knowledge waive` and `needs done` when an agent tries them, as it does the other human-only commands (DD-17).
- **Approvals.** Each new agent command is a shell request the developer approves, once for the rest of the run (D-059). So the new commands add little to the prompts counted in Q-044, which stays open.
- **Parity** (section 6, item 4): the technical run's evals go through the SDK route and the CLI route, like the functional run's.

### 14.10 The first cut: the quick option first

The user, 2026-12-14: "All decisions based on the quick option first." Each part is built first in its quickest useful form. The rest waits until the pilot shows a need for it.

| Part | First cut | Later |
|---|---|---|
| Inputs (DD-26) | Any number of files: `.docx`, `.md`, `.txt`, saved `.html` (through the HTML-to-text reader `docs web` already has), and `.xlsx` and `.pptx` (through the Apache POI that ingest already has); files from the repo or outside it; URLs on the documentation allow list; notes; `input done` to end stage 1 | PDF; ADO wiki pages and work items, through the real ADO adapter |
| Two tracks (DD-27) | All of it: the technical run, only while its track has work; TRs; the `tech-lead` answerer; the checks; seeded technical issues in both samples, scored apart | — |
| Knowledge (DD-28) | Several sources: the team kit's `knowledge/` and the knowledge-only repos in `knowledge.sources`, with unique IDs, `knowledge.replace`, and each skill's source and owner; the template and lint, where only a safety rule stops setup; the four layers of section 14.4.4, with briefs built from the jar's own result and gaps that only warn; waivers for a feature, a task or a rule; the five samples; each brief records every source's commit | The repo's own level; a reader for another skill format, if the enterprise effort chooses one; a kit commit fixed per feature, with `knowledge refresh`; `/aisdlc:knowledge-new`; the entry skill for normal sessions; executable checks; an eval case per skill |
| Dependency map (DD-29) | Mirror only: the parent chain and the resolved dependencies under the prefix, with their POMs and sources jars, or signatures where there are none; `deps show`, `deps find`; `/aisdlc:deps` | Git clones (`<scm>` or a naming rule) |
| Another repo (DD-30) | Linked features: `start --linked-to`, the copied inputs as an ordinary source, `Needs` answered as `human`, `needs done`, the `install` step. A new repo is created and named by hand | The UI's linked view; the jar proposing a new repo's name from the convention |
| Context budget (DD-31) | Rules 1 to 5, 7 and 8, and rule 6's rule for authors; brief sizes and cache tokens in the measures. The briefs keep today's order | Rule 6's instruction `stages:`; fixed text in the agent files, only if the measured cache figures show a need |
| Retro (DD-32) | Stage 12 with the jar's evidence list; "no evidence, no run", started by signals only; running again on a new signal; suggestions in a local report; the griller's flags | The jar preparing the kit PR; a kit-wide audit; suggestions for instructions and templates |
| UI (section 14.9.1) | The Inputs and Retro screens; the changes to the timeline, Q&A, review pages, progress, PR panel and usage, and the link line in the features list; the buttons for `input done`, `knowledge waive` and `needs done` | The linked view; read-only views of the dependency map and the knowledge catalogue |

**Build order** (T-21). Each step leaves a workflow that runs whole, and each rests only on the steps above it. Each step also builds its own part of the UI (section 14.9.1), so the CLI and the UI never differ at the end of a step (D-001). The model checks of every step wait for the credits (2027-01-01).

| Step | Builds | Useful on its own because |
|---|---|---|
| 1 | Inputs and the two tracks (DD-26, DD-27), with no knowledge yet: notes, extra documents, TRs, the technical run | It needs no knowledge base, so it helps the pilot from its first feature |
| 2 | The context budget's measures (DD-31): brief sizes and cache tokens | Every later step adds to the briefs. The sizes are measured before they grow |
| 3 | The knowledge base (DD-28): the catalogue, lint, the four layers, the samples | The griller, the planner, the builder and the reviewer all gain from it |
| 4 | The dependency map (DD-29) | It adds matching by artifact, and check 5 of the technical run |
| 5 | The retro (DD-32) | It needs the evidence that steps 3 and 4 produce |
| 6 | Linked features (DD-30) | It serves one case, the work that belongs in another repo, and nothing else waits for it |

### 14.11 Decisions

**Settled by the user, 2026-12-14:**
- No knowledge base exists, so the framework designs it, as microskills, disclosed gradually, with standards that must not be missed (DD-28).
- A knowledge gap only warns, with no setting to block (section 14.4.4).
- The team owns the knowledge, in the team kit (section 14.4.7).
- A retro stage audits the microskills, with flags during grilling (DD-32).
- Every part is built first in its quickest form (section 14.10). That settles the earlier questions:
  - another repo: linked features;
  - normal sessions: knowledge stays inside the workflow for now;
  - recursive reading: the mirror only, with no clones yet;
  - URLs: allow-listed documentation sites only, and everything else saved as a file.

**Confirmed by the user, 2026-12-14:**
1. **The dependency walk (DD-29):** the parent chain, plus every resolved dependency whose groupId starts with the prefix, then the same again through each of those.
2. **The starter set:** the five samples that fit the sample design first; S3, AMQ and exception handling next.

**Decided by the user on 2026-12-14, after the two reviews** (section 15). Each was asked as a question with its options, and the user chose:
1. **A failed lint rule in a microskill (T-11):** only a safety rule stops `setup`. A structure failure leaves that one skill out, with a warning, and a quality failure only warns. Not chosen: any failure stops `setup`; nothing stops.
2. **A breach of a `Must` rule (T-10):** it is an ordinary review finding, which the builder fixes, and which the developer can waive for one rule. Not chosen: a warning only; a finding with no waiver.
3. **The technical run (T-5):** it runs only while the technical track has work, and not in quick mode without a note or a document of kind `technical` or `both`. Not chosen: a technical run in every round; a technical run in quick mode whenever a microskill matches.
4. **The enterprise skill library (T-18, Q-041):** the effort is still going on. "If we build the team kit's knowledge folder, maybe we can get it adopted as the knowledge framework. So let's make it scalable." Q-041 stays open, with that direction.
5. **How scalable in the first cut (T-32):** several knowledge sources now. The team kit's folder and any number of knowledge-only repos, each at a release tag, in one format under one lint (section 14.4.7). Not chosen: one source with the format made ready; the full enterprise design.
6. **File types (T-23):** `.xlsx` and `.pptx` are in the first cut, beside `.docx`, `.md`, `.txt` and saved `.html`. PDF waits until pilot users need it.
7. **The end of stage 1 (T-28):** the developer confirms with `aisdlc input done`, for every feature in `full` or `understand` mode. Not chosen: a shortcut that adds the design and ends the stage in one go; ending at the first input.

No question in this section is left for the user. These decisions are D-070 to D-078 in `decisions.md`.

## 15. The reviews of the technical-inputs change (T-1 to T-36)

Section 14 was first written as a proposal, `design-change-technical-inputs.md`, on 2026-12-14. The proposal was reviewed against `design.md`, `decisions.md` (to D-069 and Q-047) and the built code (the templates, the brief builder, `docs api`, the kit lint and setup). Nothing was run. Estimates are left out. Each row is one change, already made in the text above.

**Gaps that would have broken a promise of the design**

| ID | Found | Changed |
|---|---|---|
| T-1 | Layer 1 matched "the task's kind, files and operations" and wrote the task's `Uses`, but the tasks do not exist until the planner has run, and only the planner writes `plan.md`. Section 14.4.9 also said `check plan` "refuses", against DD-8 and the warn-only rule | The jar matches at two moments, and builds each brief from its own result. So a rule match cannot be missed, and nothing blocks. `check plan` warns (section 14.4.4) |
| T-2 | `aisdlc-when-kind: "endpoint"` is not a fact. A task's `Kind` is `code` or `contract-setup` today, and a finer kind would be the planner's judgement | `aisdlc-when-operations`, from the `Operations` the plan already records. File rules use plain paths at plan time and the real diff afterwards (section 14.4.2) |
| T-3 | A name match belongs to the feature, and nothing said how it reaches a task | A task that covers a TR whose source is a skill uses that skill. A skill that is applied but used by no task is a `check plan` warning (section 14.4.4) |
| T-6 | A note ranks like the developer's answer, but `notes.md` is in the feature folder, which the griller and the planner may edit. An agent could write direction in the developer's name | `notes.md` and `inputs/` are written only by the jar, guarded and hash-checked. `note add` records the source as answers do (DD-26). The rank is cited from DD-5, not D-040 |
| T-10 | Nothing said what a `Must` breach is. If it blocked, one rule that is out of date would cost fix rounds on every feature. A gap skill's rules were also not clearly given to the reviewer | A breach is an ordinary finding, proved against the named rule (R-26 extended). The fix brief carries the skill. A waiver can cover one rule. The reviewer gets each gap skill's `Must` and `Check` (section 14.4.4) |
| T-13 | The dependency map needs internal sources jars, which only the VDI can show, and it had no second path, although D-054 and DD-25 require one. It also repeated what `docs api` does, kept jars twice, and could not be tested on the laptop | Signatures from the binary jar as the built-in second path, picked by `doctor --probe`. `docs api` reused. Jars stay in Maven's repository. A failed map does not stop the workflow. A local file repository for the tests. A new VDI check 19 (DD-29, section 14.9) |

**Cost and adoption**

| ID | Found | Changed |
|---|---|---|
| T-4 | An alias such as "bucket" or "token" matches designs that have nothing to do with the skill. Each false match adds questions and brief text | Whole-word matching, a lint warning for everyday-word aliases, and a waiver for the whole feature (section 14.4.4) |
| T-5 | Two griller runs in every round double the strongest model's cost, with credits short (Q-047). Up to forty microskill questions could flood the developer and break the false-alarm mark. The technical track had no held-out sample and no baseline | Each track runs only while it has work. A skill's question is a prompt, asked only when the inputs leave it open. The tracks are scored apart, with a second sample and a baseline (DD-27) |
| T-11 | A kit that fails lint stops `setup` today. With knowledge in the kit, one badly written microskill would stop the whole team's setup and update | Three groups of rules. Only safety stops. `--strict` for the kit's own pipeline (section 14.4.7) |
| T-12 | `aisdlc update` can change a rule between the build and the review of one feature | `update` names the features it touches, and the review marks a rule "changed since the build" (section 14.4.7) |
| T-15 | Rule 6 was both in and out of the first cut. Moving standards out of a 75-line pair of files saves almost nothing, and takes them from `setup --standards`. `cacheTtlSeconds` was claimed for SDK 1.0.34, whose source does not show it. The stable-first order changes every brief the evals were measured with | First cut: the rule for authors only. The lifetime claim is narrowed to what was read. The grilling evals run once more after the reorder (DD-31). The second review corrected both cache points: see T-25 and T-26 |
| T-16 | Failed attempts and lookups counted as evidence, so nearly every feature would pay for a retro. Version drift needed a version that no metadata held. The retro ran once, before the PR comments arrive | Signals start a run, and context only goes with them. An optional major version in `aisdlc-artifacts`. The retro can run again, and calls the model only on a new signal (DD-32) |

**Smaller points**

| ID | Found | Changed |
|---|---|---|
| T-7 | A feature without a design: stages 2 and 3 and the functional run were not covered. Prefixing chunk IDs would break the eval answer keys. Late documents and changing URLs were not covered | Each case stated; the design's chunk IDs stay as they are (DD-26) |
| T-8 | The Agent Skills format requires `name` to equal the folder name, so `knowledge/<domain>/<topic>/` with the name `integration-s3` is not a valid skill. Nothing said the kit's `knowledge/` is kept away from the CLI's skill loading | Flat folders, `knowledge/<name>/`, checked by lint. `knowledge/` sits beside `plugin/` (sections 14.4.1 and 14.4.7) |
| T-9 | References were read with `view`, but the kit is outside the repo, and the read would not be logged | `aisdlc knowledge show <id> --ref <file>` (section 14.4.3) |
| T-14 | Linked features: nothing said how the home feature reads the other repo's state, how a snapshot becomes a release, or why `precheck` should install | The link records the clone's path, with `needs done` as the fallback. A last task moves to the released version. `install` is its own mechanical step (DD-30) |
| T-17 | The guards row listed `knowledge propose`, which nothing defines. DD-5's list was not updated | Removed. `knowledge waive` and `needs done` added to DD-5's list (section 14.9) |
| T-18 | Q-041, the parallel enterprise skill library, was not mentioned | Stated, with where it would fit. Left open for the user (section 14.4.7) |
| T-19 | Quick and `understand` modes were not covered for the technical run and the retro | Stated (DD-27, DD-32) |
| T-20 | Nothing said that a feature with no new input is unchanged | Stated in section 14.1 |
| T-21 | The first cut had no order | A build order in section 14.10, where each step leaves a working whole |
| T-22 | A skill matched after the clarifications had no path | It reaches the briefs at once, with no new grilling round by itself (section 14.4.4) |
| T-23 | The user, in review: "the input could be other work documents, or md files, not just URLs." DD-26 took `.docx` and `.md`, but said so in one line, gave the URL table more room, and made the developer mark every document as functional or technical | Files are now the main case, in a table of what is accepted. Spreadsheets and slides join the first cut, because ingest already has Apache POI. Several files or a folder at once. The kind defaults to `both`. A file already in the repo keeps its origin and hash (DD-26) |
| T-24 | The user, in review: "any changes in UI?" The proposal gave the UI one row, which missed the buttons that DD-5 requires for the new human-only commands, the track and the new answerer on the Q&A screen, the timeline's new stage and badges, and the usage figures of DD-31 | Section 14.9.1 lists every screen, with what is in the first cut. Two new screens, seven changed ones. Each build step brings its UI part (section 14.10) |

**Corrections from the second review, 2026-12-14.** A second reviewer checked the reviewed text against the code. Each point was then checked again in the files named, and each holds.

| ID | Found | Changed |
|---|---|---|
| T-25 | Putting each brief's stable parts first cannot save anything. An agent's prompt is one sentence that names a brief file with a random name (`HandOff.java`, `Briefs.java`), so the brief arrives as the result of a file read, behind a file name and a call ID that differ in every run. No order gives two sessions a shared start, and within one session the cache covers the brief already | The reorder is dropped, and with it the extra run of the grilling evals. The cache tokens are still measured. Fixed text in the agent files is a later design, only if the figures show a need (DD-31, rule 8; section 14.10) |
| T-26 | T-15 said the 1.0.34 SDK does not show a cache lifetime. The first review searched a source copy. The classes in the 1.0.34 jar hold `cacheTtlSeconds`, `cachePolicyTtlSeconds` and `cacheExpiresAt` | The claim is corrected. Whether CLI 1.0.96 fills the fields in is still checked from its session log (DD-31, rule 8) |
| T-27 | The Inputs screen was an upload "as the answers import already does". That import takes one file, and an upload does not carry the file's place on the machine, so a repo file could not keep its origin and hash. The features list row changed a start form that never asked for a design | The screen takes a path, a file or a folder, as the timeline already does for the design. The start form does not change; the change is in the timeline's stage 1 box (section 14.9.1) |
| T-28 | Nothing said when stage 1 ends. Today it ends once the design is read in. With "at least one input", grilling would start after the first `input add`, and every later document would be a late input, at extra griller runs each | Stage 1 lists the inputs so far until the developer runs `aisdlc input done`, the **Inputs complete** button in the UI. This is one new step for every full or understand feature (DD-26, section 14.1) |
| T-29 | `help:effective-pom` needs a Maven plugin that `docs api` does not use today. `javap` was taken from "the JDK", but the tool may run on a plain Java runtime without it | The jar follows each POM's `<parent>` and imported BOMs itself, fetched with `dependency:get`. A version it cannot resolve from the chain's properties is marked in the map. `javap` comes from the JDK Maven runs on, and `doctor --probe` checks it (DD-29) |
| T-30 | The plan template's `Requirements` line takes FR IDs only. `tech-lead` was added to the export, but the three answerers are also written out in the clarifications template, in seven brief templates and in the two builder agent files | Both are in the Templates and Agents rows (section 14.9) |
| T-31 | Wording: "a file and work-kind rule" survived T-2; quick mode said "a technical document" although the kind defaults to `both`; a blank line split the first-cut table, so the UI row had no header; the guards row held a review note about `knowledge propose` | Each corrected in place |

**From the user's answers, 2026-12-14**

| ID | Found | Changed |
|---|---|---|
| T-32 | Asked about Q-041, the user said the enterprise effort is still going on, that the team kit's knowledge folder could be adopted as the knowledge framework, and to make it scalable. The first cut read the team kit only, with an enterprise level left for later | Several knowledge sources in the first cut: the team kit and knowledge-only repos, cloned and held at a release tag as the team kit is; unique IDs across sources; each skill's source and owner; every source's commit in the brief; one catalogue built at `setup` and `update`. A knowledge repo stands alone, so another group can adopt the format and the lint without the workflow (section 14.4.7, sections 14.9 and 14.10) |

**A last pass, 2026-12-14: what T-25 to T-32 touched elsewhere.** The whole text was read again for effects on other sections, and for anything that would be awkward to use.

| ID | Found | Changed |
|---|---|---|
| T-33 | • With one path field for any file, the UI could not tell the design from an extra document.<br>• A folder as input had no rules: subfolders, files of other formats, names.<br>• A wrong input or note could not be taken back, which a folder or a typed path makes likely.<br>• Nothing said who runs `input done` in the CLI, or when the dependency map is built now that stage 1 waits for a person.<br>• Quick mode has no moment set aside for adding notes.<br>• Sources: the order behind "listed first" was not defined, and with the team kit first a team could take over a shared skill by ID, against DD-13. The `knowledge.replace` example used an ID that breaks the ID form. A bad release of a shared source had no rule. Retro suggestions still went "to the team kit's repo".<br>• The existing stage 1 tests and the eval harness assume stage 1 ends by itself | Each stated where it belongs: the design keeps its own command and field; folder rules, names and quoted paths; `input remove` and `note withdraw`; the main session runs `input done`, and the map follows it; a line for quick mode (DD-26). Listed sources come before the team kit; a bad release keeps the old tag, and a further source that breaks a safety rule at first setup is left out with a warning (section 14.4.7). Suggestions go to the skill's own source (DD-32). Tests and harness in section 14.9; the screens in section 14.9.1 |

**From the second reviewer's check of the last pass, 2026-12-14**

| ID | Found | Changed |
|---|---|---|
| T-34 | • The CLI had no instructions for ending stage 1. The driver rules say to end the turn on a `human` answer and not to run the command (`drive.md`), and `/aisdlc:ingest` only asks for a `.docx` path.<br>• Quick mode never built the dependency map, because the map was tied to the end of stage 1.<br>• Wording: "no new clone step" although `setup` now clones each source; quick mode's inputs said notes only; "the team's microskills" and "the team owns the kit" although a source can be shared; lint was listed at `setup` but relied on at `update` too | `/aisdlc:ingest` becomes the stage 1 skill, and the driver rules get a `gather-inputs` action (DD-26, section 14.9). In quick mode the map is built just before the short plan (DD-29). Each wording slip corrected in place. The reviewer also agreed with T-33's two choices: a shared source that breaks a safety rule is left out with a warning, and `input remove` and `note withdraw` stay |

**From a check of the code before the build spec, 2026-12-14**

| ID | Found | Changed |
|---|---|---|
| T-35 | • Stage 12 is taken in the code: `Stages.COMPLETE` is 12, the marker a feature gets when it leaves Finish.<br>• `check state` hash-tracks only the state file. The locked documents are watched another way, by the version the jar last accepted (DD-20). So "as it does for the other files the jar owns" was wrong for `notes.md` and `inputs/` | The retro takes 12 and the marker moves to 13, with a new schema number (section 14.8). `notes.md` and `inputs/` are watched as the locked documents are (section 14.2) |

**From the build spec's check of the code, 2026-12-14** (`framework/docs/slice-2-spec.md`, section 19)

| ID | Found | Changed |
|---|---|---|
| T-36 | • No platform sample team kit exists, and no sample team instructions: the only sample kit is the build eval's, with one skill.<br>• The answerers are also written out in the griller's agent file and in `questions-export.md`.<br>• `lint-kit` has no `--strict`, and every lint failure stops `setup`; nothing warns as a group yet.<br>• `check plan` has failures only, no warnings.<br>• The measures read no usage data, and usage lines exist for UI runs only.<br>• `docs api` unpacks nothing: it reads a jar in place from the local Maven repository | The samples go to `platform/samples/team-kit/knowledge/` (section 14.4.7). The griller's file and the export template are in the Agents and Templates rows (section 14.9). `--strict`, the lint groups, the `check plan` warnings and the measures' usage block are new code in slice 2, as the design already says. The dependency cache's unpacked sources are new in the deps code |

**Checked and found right:** the stage numbers (5 is the clarifications record, 11 is Finish); the three answerers of today; every brief inlining every instruction file; the task ID in each brief's first line; `guard-shell` refusing git's remote commands; `setup` taking the kit at its latest release tag; the cache prices and the 54% share (1c B-21); D-061, D-063 and D-067 as cited.

## 16. DD-33. Help with merges: conflicts, sync and clone (the user's request, 2026-12-24)

**Why.** A feature's branches must take in other work: after its lower PR merged, after a fix in a lower phase, and when main moves on. Today `aisdlc restack` stops at the first conflict, undoes the rebase and prints git commands to type by hand. No agent helps. The user asked for help to merge, and asked that agents may clone, fetch and pull. A team keeps each API in its own repo, named after its artifactId, so work in a linked repo starts with a clone.

**What stays.** Agents still run no git command that reaches the network or moves a branch: `clone`, `fetch`, `pull`, `push`, `merge`, `rebase`, `commit` (`guard-shell`, unchanged). The jar runs them, as it already fetches and pushes.
1. A pull in the middle of a task would put other people's commits into the task's change. The reviewer would review them as AI work, and the task's start commit, tree hash and POM checks would be wrong.
2. The guard cannot check where a git address points. The egress limit is fixed in the tooling (D-015, D-036).
3. Fetching settles nothing. The help needed is editing the conflicted files, and agents can already edit files.

Merging a pull request stays a human step in ADO (D-002).

### 16.1 Conflict help, in restack and sync

**The pause.** When a rebase of `restack` or `sync` stops at a conflict, the jar leaves it paused instead of undoing it. It records `conflict` in the feature's state:
- the phase and its branch, what the branch is rebased onto, and the old base;
- the branch's tip before the rebase, saved under `refs/aisdlc/conflicts/<feature>/<n>`;
- the lease for the push, and the branch to switch back to.

The command says what comes next: `/aisdlc:merge` in Copilot CLI, or Run in the web UI, resolves it with help, and `aisdlc conflict undo` gives up. `conflicts.help: off` keeps today's behaviour: undo and print the commands. The default is `on`.

**Every step goes to the conflict first.** A new check that holds in every stage, `ConflictPath`, runs after the running-precheck and pending-check ones. It runs before the locked-document checks, because in the middle of a rebase the feature's files on disk are an older commit's.

**One stop at a time.** A rebase replays the phase's commits one by one, and may stop at several. At each stop the jar does the first of these that applies:
1. **Resolved.** The conflicted files hold no conflict markers any more, because the agent or the developer settled them. The jar stages them and continues the rebase (section 16.6 says how).
2. **A question is open.** The jar asks the next one: an `ask` of type `conflict`. It shows the question, why it matters and the file, with these choices: the recommended answer, each option the agent named, and "my own answer" with a text.
3. **A file the jar owns** is in conflict: the plan, the clarifications record, the reports, the contract folder. No agent may edit those, so the answer is `human` `resolve-conflict`, naming the files: settle them by hand, then `aisdlc step`.
4. **Two runs left markers and asked nothing.** `stop`, with two options: settle the files by hand and run `aisdlc step`, or `aisdlc conflict undo`.
5. **Otherwise the resolver runs** (agent `aisdlc:resolver`, with the builder's guard rules). Its brief holds:
   - the conflicted files;
   - the commit being replayed: its message and its task, from the `AI-Task` trailer;
   - the commits on the new base that touched those files, as subject lines;
   - the feature folder, so it can read the plan and the clarifications record;
   - the questions asked at this conflict, with the developer's answers.

   The agent removes the markers so that what both sides meant still holds. When it cannot tell, it records a question with `aisdlc conflict ask` and ends, leaving that file as it is. A later run carries the answer.

**After the last stop** the rebase is complete, and the jar runs the precheck on the new tip. It is not counted, and its POM checks compare with the new base.
- **Green:** the jar records the new base, pushes with the lease, and prepares the PR's retarget when the base branch changed, as `restack --onto` does today. Then the phases above follow, and they may stop again.
- **Red:** a fix through the attempt loop, as a phase fix does (DD-10): work `P<n>-merge-<k>`, brief `merge-fix` with the failures, the builder and then the escalation agent. A green fix is committed as `P<n>: fix the build after taking in <onto>`, with the AI trailer. Then the push. After four failures the answer is `stop`: the developer fixes it by hand, commits it with git, and runs `aisdlc step`, which checks again.

**The developer can always step in.**
- Settle the files by hand at any stop, then run `aisdlc step`.
- `aisdlc conflict undo` (human-only) aborts the rebase. After the rebase is complete, and before the push, it puts the branch back on its saved tip. Phases moved earlier in the run keep their new base, as today.
- `aisdlc conflict status` shows the stop, the files, the questions and the answers.

**The questions stay with the conflict.** They live in the state's `conflict`, and each one asked and answered is an event in the history. They do not go into `questions.json`. An answer recorded there after stage 5 is a late answer, and it would start the griller and a plan revision. When an answer shows that a requirement changed, the developer adds a note, as today.

**Audit.** Each stop, agent run, question, answer and push is an event in the history, so the Audit trail shows it. The task commits keep their trailers through the rebase. The fix commit has its own trailer.

### 16.2 `aisdlc sync`

`aisdlc sync` brings the latest base branch (`branches.base`) into the feature. The jar fetches it, rebases the lowest open branch onto it, and the branches above follow, with the conflict help. While the plan PR is open, the lowest open branch is the plan branch, and phase 1 follows it. In quick mode the plan branch holds all the work. Once the plan PR is merged, it is `restack --onto <base>`. A retarget is prepared only when a PR's target changes.

A rebase without a conflict is pushed at once, as a restack is today, and the PR pipeline builds it. A precheck after a clean rebase is left for later, if teams ask for it.

### 16.3 `aisdlc clone <repo>`

This is for linked features (DD-30). The jar builds the address from this repo's remote: the same Azure DevOps organisation and project, with the repo name given. For a team that names repos after the artifactId, that is the artifactId. The jar:
1. clones next to this repo, into `<parent folder>\<repo>`. A folder that already holds a clone of that repo is used. Any other folder there is refused. A clone that fails leaves no folder behind;
2. prints the next commands: `cd <folder>`, then `aisdlc start <feature> --linked-to <this repo>#<feature>`.

Only an Azure DevOps remote works: the cloud forms, and Azure DevOps Server on a company's own host (`/_git/` in the address). For any other remote it says so, and gives the plain `git clone` command for the developer to run. The command is not human-only, so the chat may run it when the developer asks, but no agent role has it on its list. The `needs` answer names it when the linked repo has no clone on this machine.

### 16.4 What changes in what is built

| Part | Change |
|---|---|
| `aisdlc-core` | `FeatureState.conflict` (no schema change: absent when null); `conflicts.help` in the defaults and in `platform.yaml` |
| `aisdlc-vcs` | `Restack` pauses at a conflict, finishes a paused phase, and undoes; `sync` and `clone` commands; `AdoLinks` builds a clone address |
| `aisdlc-engine` | `ConflictPath`: the stops, the questions, the resolver, the precheck, the merge fix and the push; the `conflict` commands; the `needs` answer names `clone` |
| `aisdlc-guard` | the builder role may run `conflict ask`; `conflict undo` is human-only, in both guard forms and the test vectors |
| Agents and briefs | new agent `resolver`; briefs `conflict-resolve` and `merge-fix`; `drive.md` learns the `conflict` ask and the `resolve-conflict` action |
| `aisdlc-ui` | the `conflict` ask shows as a decision; the restack button reports a paused restack; a `Sync with main` button; `conflict undo` behind a confirmation |
| Guides | the user guide, the admin guide, the developer guide and the VDI checklist |
| `aisdlc-core`, `aisdlc-contract`, `aisdlc-engine` (section 16.5) | `ProjectLayout` and `project.layout`; contract setup finds a test-folder application class; the library paragraph in every brief |

**Tested before delivery** with real git in temporary repos, where two commits change the same lines, with a fake Maven and fake agents. `AdoLinks` tests cover every Azure DevOps address form. A clone runs against a fake git runner.

**Only the VDI can settle** whether `git clone` over HTTPS works with the developer's existing sign-in. It is added to the VDI checklist, next to item 12's push question.

### 16.5 The two layouts of an API (the user, 2026-12-24)

Teams build an API in one of two ways:
1. **All in the application.** The code and all its tests are in the Spring Boot application, whose `@SpringBootApplication` class is under `src/main/java`. This is the flow the design always assumed.
2. **An API library and a lightweight application.** The code and all its tests are in a library repo, such as `api-servicing`. Its only `@SpringBootApplication` class is under `src/test/java`, to run its tests. The application only takes the library as a dependency. So each design is a feature of the library repo, and the application gets a one-line dependency change, by hand or as a quick feature. No linked feature is needed.

**`project.layout`** says which one a repo is: `library`, `application`, or `auto` (the default), which reads the code. A value the repo sets wins. An empty repo (greenfield) shows nothing, so a new library repo sets `library` in its `.aisdlc/config.yaml`.

**What changes for a library:**
- Every brief carries a short paragraph: the code and its tests belong here; never add an application class to `src/main/java`; the tests start from the one in `src/test/java`, which the scaffold task creates in a new repo.
- Contract setup looks for the application class under `src/test/java` when `src/main/java` has none.

An application's briefs do not change.

### 16.6 After the review (2026-12-24)

An independent review of the first build found faults that could damage or lose work. Here is what changed (D-088).

**Continuing a stop.** Git refuses to continue a rebase while any other file has unstaged changes, and a file the resolver created would be left out. So when every conflicted file is settled, the jar:
1. stages the whole tree;
2. commits the stop itself, with the replayed commit's author and message. Git would drop a commit that came out empty, and its task trailer with it, so the jar keeps it, empty;
3. names each agent that settled files there, in a trailer `AI-Conflict-Agent: <agent> (<model>)`;
4. continues the rebase. When git cannot continue, the answer is `stop`, never a loop.

**What counts as settled.**
- A marker line counts only when neither side's version of the file has the same line. A file that really holds such a line is no longer stuck.
- The diff3 marker (seven `|`) counts too.
- A divider line (seven `=`) that neither side had is warned about, never blocked: a Markdown heading looks the same.
- A file of the stop that was staged with its markers still counts as in conflict.

**A file git cannot merge line by line** (binary, or `-merge` in the repo's attributes) has no markers, and git leaves the new base's version. So the developer picks: the new base's version, or the branch's. This is an `ask` of type `conflict`.

**An abandoned resolver.** Its conflicted files go back as git left them, with the markers. Its other changes go back to what the rebase staged, and are kept in a patch under `.aisdlc/local/conflicts/`.

**The push.** Before the push, the jar fetches the branch. When someone pushed to it during the pause, the push is refused and nothing is recorded, so `conflict undo` finds the state as the pause left it. The base is recorded only after a push that worked.

**Giving up.**
- An open conflict question is ended first.
- Anything left in the tree, such as a failed merge fix or a hand fix, goes into a git stash, named after the conflict.
- The result says how to see the rebased work kept under the saved ref, and how to bring the stash back.
- While an agent is still working, giving up is refused, with the way to stop the agent in each front end.

**Other fixes.**
- The guards are installed for every agent of a paused restack, also on a complete feature.
- A merge fix may ask a question with `conflict ask`. It is asked before the next attempt.
- A resolver gets at most three times `conflicts.idleRuns` runs at one stop.
- A hand fix that is still red says so, instead of "4 attempts failed".

**Going on, in both front ends.** A new skill, `/aisdlc:merge`, runs the driver loop for a paused restack. Every message names it, and Run in the web UI. The web UI offers Run, and not Next, while a restack is paused, also on a complete feature. The pull requests card says whether a restack or a sync paused. A pause also says that `conflicts.help: off` makes restack and sync undo at once instead.

**The audit trail** shows each question and its answer in words, the agent of each resolver run, the commit of each stop, and the library's note and start.

## 17. DD-34. The application drives its API library (the user, 2026-12-24)

**Why.** In the two-tier layout (section 16.5) the developer wants to work in the application only, for example `servicing`. The workflow decides whether the library, for example `api-servicing`, must change. If it must, the workflow clones the library, makes a branch, makes the changes, installs a snapshot, and uses it in the application.

**How the workflow knows the library**, the first that gives any:
1. `project.libraries` in the application's `.aisdlc/config.yaml`: a list of repo names. It works in a new repo too.
2. Inferred from the dependency map (DD-29): the direct internal dependencies whose cached sources hold a `@RestController` or `@Controller`.

**What happens, all from the application's feature:**
1. **The note.** At the end of stage 1, after the dependency map, the jar adds one note: the API's code and tests belong in the library, and each requirement that changes them gets `Repo: <library>`. In quick mode it adds the note before the technical run. The griller traces the note to technical requirements, as for any note. Every brief of the application also says that its APIs belong in the library.
2. **The clone and the start.** Before the planner's first run, for each library that a requirement names and that has no linked feature yet:
   - the jar finds the library's clone next to the application (`<parent folder>\<library>`), or clones it from the same Azure DevOps project (section 16.3);
   - it checks that the clone's tree is clean, and switches the clone to `branches.base`;
   - it starts the feature of the same name there, linked to this one (DD-30). That gives it its own branches, guards and checks;
   - it pins the contract this feature left: the effective one, with the accepted deviations, when there is one;
   - it says the inputs are complete.

   The linked feature's input holds the application's whole clarifications record, because the library builds the whole API. Its briefs say it is an API library, also while its repo is still empty.
3. **The work.** The library's feature runs its own stages in its own folder. In the web UI it is a page of the same window, and the application's waiting task links to it. In a terminal, one session works in one folder, so the jar says: `cd <clone>`, then `/aisdlc:next`.
4. **The snapshot.** After each green phase of the library, its `install` step puts the snapshot jar into the developer's local Maven repository (DD-30). Publishing to the shared feed stays with the library's pipeline after its PR merges (D-002).
5. **The use.** The application's tasks (the dependency, the wiring, a smoke test) wait for the library's phases with `Needs`, and then build against the snapshot. The last task moves to the released version once the developer confirms the release.

**What does not change.** Agents still never clone, fetch or pull: the jar does, and only within the application's own Azure DevOps project. One session never works in two repos (DD-30). An application without libraries, and a library on its own, behave as before.

**Tested** with two real repos side by side and a test user home: the note, the clone found next to the application, the linked start with the contract and the inputs, the whole record, the library's briefs, and no second start.

**After the review (2026-12-24, D-088).**
- **Inference is narrower.** It works only for a lightweight application, one with no controller of its own in `src/main`. `project.libraries: none` turns the libraries off. The note says when the list was inferred, and how to turn it off.
- **An existing clone is brought up to date.** The jar fetches it, switches it to its base branch, and moves the base branch with a fast-forward only. The developer is told what moved. A base branch that exists only on the remote is made from it.
- **The name is never a dead end.** A feature in the library that is linked to this one under any name is found and used.
- **The mode follows the application's.** A quick change starts a quick feature in the library, with the same description.
- **A library whose CI skeleton has its application class in `src/main/java`** still gets the library paragraph when an application started it. The paragraph then says to leave that class where it is. An explicit `project.layout` still wins.
- **A new repo with no application class** gets a note at `start`: set `project.layout`.
- **The news reaches the terminal.** `drive.md` tells the chat to give the developer every notice line of an agent answer. The start notice says to open a new Copilot CLI session in the library's folder, and that the library runs its own stages, with its own questions and approvals.
- **The exception to DD-30, stated.** This is the one place where a step of one repo writes in another. The jar clones the library, switches its base branch, and starts its linked feature, before any agent of the library runs.

**Known limits, for later.**
- The application's later answers do not reach the library's record. Its input is copied once, at the start.
- ~~The library grills and approves again, from a record the developer already agreed.~~ Since D-089 the library's feature starts at its plan (section 18).
- Until the library is released, the application's PRs cannot build in the pipeline: they need the local snapshot.

## 18. D-089. The user's four decisions after the review (2026-12-26)

The user answered the questions the review left open:
1. "Merge has to be collaborative effort with developer."
2. "For any feature would prefer one round of grilling session for everything."
3. "Mostly will not be using these configs. I would prefer during the grilling session if the agent can ask and clarify if it is one tier or two tier structure and try to get dependencies and api projects and library."
4. "Can we have a session clean up stage at the end so that we dont have hanging files in user machine at end of session."

For the cleanup, the user chose both forms: a last step of a finished feature, and an end-of-day command with a web UI button. Both remove only scratch files. Branches, clones and the state always stay.

### 18.1 `restack` and `sync` are human-only

Both rebase the phases and force-push them with a lease, so the developer confirms each one. They join the human-only list in both guard forms (`GuardRules.humanOnly`, `guard.ps1`), and `GuardRules.HUMAN_ONLY_COMMANDS`. The guard answers `ask` for them, even with no run, and even while an agent step is open. The web UI's buttons were already the developer's (`HumanActions.restack`, `HumanActions.sync`).

The chat may still start a restack after a `restack` answer. It says in one line what the restack does, then runs it. The guard then asks the developer. This is the same pattern as `state advance` in the `next` skill. The chat never runs `sync` for the developer.

### 18.2 One grilling for both repos

The library's feature (DD-34) no longer grills or clarifies again. When the jar starts it, before the application's planner:
- it writes the library's `clarifications.md` from the application's record (`LibraryWork.libraryRecord`). This is the whole record, because the library builds the whole API, titled for the library's feature. A TR whose `Repo` names the library loses that line, so the library's plan covers it. A TR with no `Repo` is the application's own; it gets `Repo: <application>`, so the library's plan leaves it (PlanCheck counts a TR with a `Repo` as elsewhere);
- it records stages 1 to 5 as skipped, with the reason "grilled in <feature> of <application>: one grilling for both repos", and the event `library.from-home`;
- quick mode's technical run is skipped for such a feature.

The library's plan, its plan PR and its phase PRs are still approved in the library. When the application has no record yet, the library's feature runs its own stages as before.

### 18.3 The grilling asks one tier or two tier

Most developers set no `project.libraries`, so the grilling asks. The first question of stage 4 (in quick mode, before the technical run) is the jar's own: a typed ask, `structure`, before the griller's first round.
- **The question.** "Where do the code and the tests of this feature's APIs go?" Its detail says what the jar found: whether the application has controllers of its own, the internal dependencies whose sources hold controllers, and the libraries earlier features of this repo chose. The choices are:
  - one tier, in this repo;
  - two tier, in one of the libraries found;
  - two tier, in another library repo. The developer types its name, which is the same as its artifactId; several names are separated by commas.
- **When it is asked.** In every application: a class starts Spring Boot, or `project.layout: application` is set. An application with controllers of its own is asked too (D-094; the user, 2026-12-26). Before D-094 such an application was taken as one tier without a question, so a one-tier application that moved its APIs into a library was passed over. Only the setting silences the question: `project.libraries` as a list, or `none` for one tier. It is not asked either for a linked feature, in mode understand, or for a quick change with no API change. A repo with no application class yet is not asked: `project.layout` says what it is.
- **The answer** is recorded as `library.structure` (tier, libraries, how). `ProjectLibraries` uses it after the setting and before the inference.
- **In batch mode** nobody is asked. The jar's guess is recorded as an assumption and said. `project.libraries` corrects it.
- **The note** then comes right after the answer, not at the end of stage 1. Besides the Repo rule, it asks the griller for the dependency facts: the library's groupId and artifactId, the SNAPSHOT version the application uses while both change, and the entry in the application's `pom.xml`. The griller asks the developer what the inputs do not say.

### 18.4 The cleanup

The jar removes the scratch files it left on the machine, and nothing else (`Cleanup`).

- **The end of a work session.** `aisdlc cleanup` in a terminal, `/aisdlc:cleanup` in Copilot CLI, or **Clean up** on the web UI's features list, for every feature of the repo. A feature in progress loses its build logs except the newest, and the choice and answer files an ended step left. The repo loses a conflict's message file when no conflict is paused, and temporary files a crash left.
- **The end of a feature.** A feature is finished when it is complete and every PR it opened is merged or closed (`pr merged`, any outcome), or when it was dropped with `aisdlc close`. For a finished feature, `aisdlc step` answers `human` with the action `cleanup` and the command `aisdlc cleanup <feature>`, and lists what goes. The cleanup then removes all of the feature's scratch files: every build log, the PR text drafts, the patches of ended conflict resolvers, the state's copies from schema upgrades, and Copilot's own logs of the feature's web UI runs (the session folders its history names, and no others).
- **Always kept:** the state and its history, the agents' briefs, the check and test results, the approvals, the usage, the retro, the rejected plans, the failed attempts' refs, every branch and stash, the library clones, and everything in git. The audit trail links to the briefs and the check results, and the numbers of new check results count on the old ones.
- **Skipped:** a feature with an open step or a running build, which the plan names.
- **Human-only.** The guard asks the developer for `cleanup`. `--dry-run` only lists, and any role may run it. Each feature whose files went records `cleanup.done`.

### 18.5 Known limits

- The question is not asked in a repo with no application class yet. There the start's note says to set `project.layout`.
- The library's record is copied once, at its start. The application's later answers do not reach it.
- Copilot's logs of terminal sessions are Copilot's own, and the cleanup never touches them.

## 19. D-090 and D-091. Other projects' code, and the folders on the developer's machine (the user, 2026-12-26)

The user asked two things. First, whether the workflow needs a knowledge base or a knowledge graph of other projects: "security information will be in security repo", event logging and the adapter to a provider system are other projects, and an agent that needs to understand one "may need to clone those projects". A stored picture of them must not go stale, and the workflow must not depend on it. Second: "we should also have ability to change clone or reference folder as some developers will not have enough space in c: drive".

### 19.1 D-091. No knowledge graph, and no clone for reading

The user confirmed that these projects are Maven dependencies of the service. So the parts that exist already answer the first question, and nothing is added:

| The concern | What answers it |
|---|---|
| Understanding a library the service uses | The dependency map (DD-29, section 14.5): each internal library's sources, from the Maven mirror, searched with `aisdlc deps find` |
| Stale information | The map reads each library at the version the service's POM names. A released version never changes, so its cached sources cannot go stale. The map is built again when the POM's hash changes, and a `-SNAPSHOT` is fetched again every time |
| Depending on the store | A map that cannot be built never stops the workflow (DD-29). The cache is derived, so deleting it loses nothing: the next `deps map` fills it again |
| Which library to use, and how | The microskills (DD-28, section 14.4): written and owned by people, versioned in the team kit, and checked by the retro (DD-32) |
| The other project must change | A linked feature in a real clone (DD-30, DD-34), with its own branch, plan and pull request. The copy that is read is never edited |

**Why no graph or summary of other repos.** A summary a model wrote is a second copy of the truth. Nobody can tell that it is out of date without reading the source again, and that reading is the cost it was meant to save. Later runs would also take its mistakes for facts. The graph the workflow does need is exact already: Maven's dependency tree.

**Left for later, as before:** `aisdlc deps clone` (section 14.5, step 3). It is needed only for a project that is not a Maven dependency, which is not the case today.

### 19.2 D-090. The folders a developer can move

What sits where, and how each moves:

| What | Where by default | How it moves |
|---|---|---|
| The aisdlc folder (the user home): the jars, the plugins, the knowledge sources, the probe's results and the cache of library sources | `%LOCALAPPDATA%\aisdlc` | `aisdlc setup --team <name> --user-home <folder>` |
| A clone aisdlc makes of another repo: `aisdlc clone`, and the API library's clone (DD-34) | Beside the repo it is made for | `aisdlc setup --team <name> --clone-dir <folder>`; one clone: `aisdlc clone <repo> --into <folder>` |
| Maven's local repository, usually the largest | `%USERPROFILE%\.m2\repository` | Maven's own setting: `<localRepository>` in `%USERPROFILE%\.m2\settings.xml` |
| A build's temporary files | `%TEMP%` | `TEMP` and `TMP` in the terminal the build runs from |
| The team kit | `%USERPROFILE%\.aisdlc\teams\<name>` | It does not move. It is a small git clone |

**`--user-home <folder>`.**
- Setup writes everything into the named folder, and stores `AISDLC_USER_HOME` in the user environment. That is a third user variable, beside `Path` and `COPILOT_AUTO_UPDATE` (DD-23), written only when the developer asks for it.
- **The fault this closes.** `AISDLC_USER_HOME` could be set before, but setup did not keep it. A developer who set it in one terminal got the files on the other drive, and the next terminal looked in `%LOCALAPPDATA%\aisdlc` again.
- **The command files name their own folder.** `aisdlc.cmd` and `aisdlc-ui.cmd` hold the line `if not defined AISDLC_USER_HOME set "AISDLC_USER_HOME=%~dp0.."`. So a terminal that was open before setup uses the right folder too. A session that sets the variable itself keeps its own: the evals and a practice workspace do that.
- **An install in an earlier folder** is left as it is. Setup copies its `repos.json` and its probe layer (`platform.local.yaml`) when the new folder has none, and takes its `bin` off the user `Path`. Without `--from`, the installed version lies in the earlier folder too, so setup copies it as well: the command files must not point back there. (A review of the first build found that they did.) The developer keeps the earlier folder while a feature that was started before the move is open, because the guard of that repo names the jar in the earlier `bin`. After that they delete it by hand.

**`--clone-dir <folder>`.**
- A clone goes to `<folder>\<repo>`. The choice is kept as `cloneDir` in `install.json`. So it needs no variable, it holds at once in the terminal and in the web UI, and `aisdlc update` keeps it. The word `beside` in place of a folder goes back to the default.
- A clone made before stays where it is: each linked feature records the path of its clone.
- An engine without a user-level folder never reads the choice. So a test never clones into a developer's own folder.

**`aisdlc doctor` shows the folders.** One line each for the aisdlc folder, the clones, Maven's local repository and the temporary files, with the room left on the drive. Under 1 GB the line is a warning that says how to move that folder. It is never a failure (D-071's rule: a new check warns).

**Not built:** a setting for the cache of library sources alone. It moves with the aisdlc folder, and one setting is easier to explain than two.

### 19.3 D-092 and D-093. How the code reaches the VDI, and what the documents may name

The user, 2026-12-26: "I plan to download the source code to my developer machine via git. What goes into org repo will not have git history." The machine is the company VDI: "we can access github via browser but our code should not download via maven".

- **The route, every step by hand** (the user: "a manual step where I push from my local machine to GitHub and manually download in VDI"). The laptop pushes `main` to a GitHub repo. On the VDI a person downloads it in the browser, as a ZIP; `git clone` does the same where git reaches github.com. The three release files are built there from the source, and `setup --from` installs them. Then the files, without the `.git` folder, go into a repo in the organisation's Azure DevOps, which the user creates by hand ("in VDI we work with enterprise repos"), and that repo is where aisdlc is changed from then on.
- **D-015 stays as it is** for the framework and its agents: they fetch nothing from github.com. Only a person does, by hand, for the delivery.
- **No Maven feed for aisdlc's own files (D-093).** They are built from source and installed with `--from`. `aisdlc update --version` stays in the tool and is not used. Third-party libraries still come from the internal Maven mirror.
- **The documents name no commit, branch or laptop folder (D-092).** In the organisation's repo this history does not exist, so such a name points at nothing. The journal, the decisions, the notes and the guides say what was done, in which order and on which day, in words. Paths that belong to the product (`%LOCALAPPDATA%\aisdlc`, `.aisdlc\local`, `aisdlc/<feature>/plan`) and example folders in commands stay.
- **A ZIP from the browser has Unix line ends.** The full build was run on git clones with Windows line ends. So git is preferred; after a ZIP, the full build runs once on the VDI before the first use.
- **Open:** whether a second download is allowed later (D-054 says the delivery happens once; the user has not changed that).

## 20. D-095. The plan review, and a switch for the code review (the user, 2026-12-26)

The user asked what adversarial reviews that can be turned off, with fixes based on them, are worth, and where. Two existed already: the griller attacks the design (stage 4), and the reviewer attacks each phase's code in a fresh context, with a fix loop (stage 9). The user agreed to one more, and to a switch.

### 20.1 Where a review pays, and where it does not

| Where | Decision | Why |
|---|---|---|
| The plan, before its pull request | **Built** (20.2) | Every phase is built from the plan, so an error here costs the most. `check plan` proves the form: every requirement has a task. It cannot see a wrong order, a test that cannot fail, or a requirement covered in name only |
| The code of each phase | Exists (stage 9); **a switch added** (20.3) | A team with its own review, or a repo of small changes, can turn it off |
| The whole feature at the end | Not built | Worth it only with two or more phases; a finding would need a follow-up phase, because the phases are merged by then |
| A merge the resolver agent settled | Not built | What already runs after the resolver was not looked at first |
| The clarifications record | Not wanted | The answers are people's. An agent does not correct them; a doubt is a question, which the griller already asks |
| Security as a review of its own | Not wanted | Stage 9 checks the `Must` rules of the matched microskills (DD-28). Security rules belong there |
| Style and taste | Not wanted | The reviewer is told to leave them alone |

Two rules hold for every review: a finding without proof is refused (R-26), and the rounds are bounded. They keep a fix loop from damaging work that was right.

### 20.2 The plan review

- **When.** In stage 6, in the full workflow, once `check plan` passes for a plan that is not locked: one reviewer run, once for the feature. A quick change has one short plan and gets none. A library's feature that starts at its plan (D-089) is reviewed like any other plan.
- **Who.** The agent of `agents.plan-review`, by default `aisdlc:reviewer`, in the role `reviewer`: the guards let it read, and refuse every write. Its agent file has a part "A plan review", and its brief is `plan-review`.
- **What it looks for.** What a form check cannot see: a requirement covered in name only; a task that needs what a later task makes; tests that cannot fail or do not test the requirement; a clarification, deviation or assumption the plan contradicts; work a requirement needs and no task holds; work in another repo with no `Needs` line; behaviour no requirement asks for.
- **Proof.** `aisdlc review record --ref <file>:<line> --against <ID>`, as in stage 9. The file is usually the plan. A test run is refused: there is no code yet. The IDs are `PF-001` and so on, in `reviews/plan-review.json`, rendered to `reviews/plan-review.md`.
- **The fix.** With findings, the planner runs once more. The findings reach it in the place of review comments, marked as an agent's and not the developer's. It changes the plan where a finding is right, says why where it is not, and records a question where a finding would change the scope. `check plan` must pass again, with the usual second run.
- **One round, and it never blocks.** Nobody reviews the plan again. The record says so in plain words: the findings' file, the stage's last message, the warnings of `state advance`, the Documents tab of the web UI and section 9 of the plan pull request's audit report all show the findings, whether the planner's run changed `plan.md`, and that nobody checked them again. The developer reads the plan against them and decides. The exit check of stage 6 is unchanged.
- **Off.** `review.plan: off`, for a team or a repo. The built-in fallback without a platform is off, because the brief's template comes with the platform.
- **Abandoned runs.** An abandoned reviewer run leaves no findings, and the next step runs it again. An abandoned answer run is issued again.
- **A finding may cite a technical requirement** (`TR-xx`), in the plan review and in stage 9. A feature without a design has no other requirement to cite (section 14.2).

### 20.3 The switch for the code review

`review.code: off` makes stage 9 run no reviewer for a phase that has no round yet. The stage is done at once. The phase is recorded as skipped, with the setting as the reason, so the audit report's list of skipped stages shows that nobody reviewed its code. A phase whose review has started is finished as usual: an open blocking finding still gets its fix. A skip of one phase by hand stays `aisdlc state skip 9 --reason`.

### 20.4 Known limits

- **Not run with a real model.** The tests drive the loop with a fake reviewer and a fake planner. How good the reviewer's findings on a real plan are, and how many are false alarms, is not known. It has no eval sample yet.
- **The reviewer is on the standard model tier,** like the code reviewer. A team that wants a stronger one points `agents.plan-review` at its own agent.
- **Cost:** two more agent runs for a feature that has findings, one for a feature that has none.
- **The findings are not closed.** There is no second round that marks each one resolved. That is a second reviewer run, left out on purpose until the first is seen to be worth its cost.

## Appendix A. Documentation catalogue for agents (DD-21)

The catalogue is for an integration team that builds Spring Boot APIs. The entries are official documentation sites only. The user confirmed it on 2026-12-12: both cloud groups are kept, and the messaging group covers Kafka, RabbitMQ, IBM MQ, ActiveMQ and Apache Camel. The `core` and `data` groups stand as proposed. `core` is on for everyone; a team switches on the other groups it needs.

| Group | Sites (host or host/path) | What it covers |
|---|---|---|
| `core` | `docs.oracle.com`, `openjdk.org` | Java SE API, language, JEPs (and Oracle Database) |
| `core` | `docs.spring.io`, `spring.io` | Spring Boot, Framework, Security, Data, Cloud (OpenFeign, Gateway, Circuit Breaker), Integration, Kafka and AMQP, Spring Cloud Contract |
| `core` | `jakarta.ee`, `docs.jboss.org/hibernate/`, `hibernate.org` | Jakarta specifications (Validation, Persistence), Hibernate ORM and Validator |
| `core` | `spec.openapis.org`, `swagger.io/docs/`, `springdoc.org`, `json-schema.org` | OpenAPI contracts, Swagger, springdoc, JSON Schema |
| `core` | `www.rfc-editor.org`, `datatracker.ietf.org`, `developer.mozilla.org`, `openid.net/specs/` | HTTP semantics and status codes, problem details, OAuth 2.0, JWT, OpenID Connect |
| `core` | `cheatsheetseries.owasp.org` | Secure API practice (input validation, authentication, logging) |
| `core` | `resilience4j.readme.io`, `hc.apache.org` | Timeouts, retries, circuit breakers, bulkheads; Apache HttpClient |
| `core` | `docs.micrometer.io`, `opentelemetry.io` | Metrics, tracing, correlation across integrations |
| `core` | `mapstruct.org`, `projectlombok.org`, `logback.qos.ch`, `www.slf4j.org` | Mapping DTOs from the mapping tables, Lombok, logging |
| `core` | `junit.org`, `wiremock.org`, `rest-assured.io`, `assertj.github.io/doc/` | JUnit 6, stubbing downstream systems, API tests, assertions |
| `core` | `maven.apache.org`, `www.jacoco.org`, `docs.sonarsource.com`, `rules.sonarsource.com` | Build, coverage, and the Sonar rules the pipeline enforces (D-026) |
| `azure` | `learn.microsoft.com` | Azure services and the Azure SDK for Java, Service Bus, Entra ID, SQL Server |
| `aws` | `docs.aws.amazon.com` | AWS services and the AWS SDK for Java (SQS, SNS, and others) |
| `messaging` | `kafka.apache.org`, `www.rabbitmq.com`, `www.ibm.com/docs/` (IBM MQ), `activemq.apache.org`, `camel.apache.org` | Kafka, RabbitMQ, IBM MQ, ActiveMQ, Apache Camel. Spring's own Kafka and AMQP documentation is in `core` |
| `data` | `redis.io`, `www.postgresql.org/docs/`, `dev.mysql.com/doc/`, `www.mongodb.com/docs/`, `documentation.red-gate.com/flyway/`, `docs.liquibase.com` | Redis, PostgreSQL, MySQL, MongoDB, Flyway, Liquibase |

**Left out on purpose:**

| Left out | Why | What covers it instead |
|---|---|---|
| github.com and `raw.githubusercontent.com` | Not allowed (D-015) | `docs api` from the Maven mirror |
| Stack Overflow, blogs and tutorial sites | Unvetted; copied code can carry licence duties (Stack Overflow is CC BY-SA); more room for injected instructions | The official sites above |
| `javadoc.io` | Duplicates `docs api` | `docs api` from the Maven mirror |
| Search engines | A search sends the agent's words outside (DD-21) | Known documentation pages only |
| Testcontainers documentation | Testcontainers is not used (D-026) | — |
| Confluent | Not in the team's messaging set (the user, 2026-12-12) | Added as a platform change if a team needs it |
