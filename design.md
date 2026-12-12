# Phase 4 design: the AI software factory (Shape C)

Date: 2026-12-12. Status: **draft v2 for the user's approval**. It was revised after an adversarial review by a fresh-context reviewer; section 12 shows how each finding was handled. Nothing is built before approval (Phase 5).

Inputs: `context.md` (signed off), `decisions.md` (D-001 to D-046), `synthesis.md` (Shape C chosen, D-046), and the verified `analysis/` files.

**Version caveat.** Statements about Copilot CLI behaviour come from three sources: the CLI's own help (version 1.0.125, read 2026-12-12), docs.github.com, and the SDK source in `refs/copilot-sdk`. The VDI runs CLI **1.0.96**. Every CLI-dependent choice below appears in the spike (section 9), which checks it on the VDI before the build relies on it, and each has a fallback.

**Who the controls are for.** Agents are treated as helpful but fallible, not hostile. They may misreport a result, skip a step or take a shortcut.
- The two hard limits get prevention in several layers (DD-15): never merge or deploy (D-002, D-036), and no traffic beyond the allowed hosts (D-015).
- Workflow state gets prevention on the normal paths and detection on the rest.

Design decisions are numbered DD-1 onwards. Once the design is approved, they move to `decisions.md`.

## 1. The shape in one picture

```text
Developer VDI (persistent, managed image)

  Copilot CLI (interactive)                Spring MVC UI (localhost)
    /aisdlc:next, /aisdlc:grill ...          Next button, live progress,
    the main session asks the questions      Q&A, reviews, progress, usage
          │ loads                                   │ loads (Copilot Java SDK)
          ▼                                         ▼
  ONE DEFINITION: platform plugin "aisdlc" (skills, agents, instructions,
  hooks, templates) + team kit plugin + repo instructions
          │ skills and hooks run the jar            │ links the jar as a library
          ▼                                         ▼
  aisdlc jar: ingest, check, state, questions, precheck, commit, pr (stub)
          │ reads and writes
          ▼
  Service repo
    docs/aisdlc/<feature>/   committed: design chunks, findings, questions,
                             clarifications.md, plan.md, reviews, report.md
    .aisdlc/local/           not committed: machine state, written only by the jar
    code, tests

  Outbound only: Copilot endpoints, ADO Services (stubbed for now), Maven mirror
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
- **DD-19. The jar runs every stage's loop; both front ends carry out its answer** (user review comment R-3).
  - **The problem:** most stages repeat steps until something is true: grilling rounds, build tasks with retries and escalation, up to three review rounds. Written as skill text, that loop would exist only in the CLI. The UI would then need a second copy in Java, and the two could drift apart, which D-001 rules out.
  - **`aisdlc step`** answers "what is the single next step?".
    - It first does the mechanical steps itself: `precheck`, `task done` (tick and commit), pushes, and PR preparation.
    - It then returns the first step that needs a front end. Doing the mechanical steps inside `step` means no front end can skip them, and none needs to know them.
    - The answers come in five kinds:

    | Answer | Example | The CLI (the skill's driver) | The UI (the stage runner) |
    |---|---|---|---|
    | `agent` | Run `aisdlc:builder` (model `claude-sonnet-5.5`) on task P1-T3, with brief `.aisdlc/local/briefs/A-17.md` | Hands the brief to that agent as a subagent | Opens an SDK session with that agent selected and the brief as the prompt |
    | `ask` | Ask the developer GQ-007, with its recommended answer | Asks in the chat and records the answer with `aisdlc questions answer` | Shows it on the Q&A screen |
    | `human` | Press **Next**; open the PR in ADO (DD-18); wait for a BA's answers | Tells the developer and ends its turn | Shows the action with its button |
    | `stop` | Task P1-T3 needs the developer after four failed attempts | Explains why and ends its turn | Shows the reason on the timeline |
    | `done` | The stage is complete | Says so; the developer moves on with **Next** | Shows the **Next** button |

  - **Reporting back:**
    - Each answer carries an ID. The front end runs `aisdlc step --after <id>` once it has carried the step out.
    - Calling `step` without reporting returns the same answer again, so an interrupted run resumes where it stopped.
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
| 1 | **Ingest** | jar `aisdlc ingest` | none | `design/design.md`; `design/chunks/<heading-path>.md` (stable IDs, DD-12); `design/images/`; `design/manifest.json` (file hash, chunk and table-row hashes) | Every heading and table accounted for; images listed for a human description |
| 2 | **Pin contract** | jar `aisdlc contract pin` | none | `contract/<name>.yaml`; `contract/pin.json` (repo, path, commit). Later: `contract/deviations.yaml` and the generated `contract/<name>.effective.yaml` (DD-22) | File parses as OpenAPI |
| 3 | **Contract check** | jar `aisdlc check contract` | none | `findings.md` and `findings.json` (F-001...): differences between the design's final API mapping table and the pinned contract (names, enum values, types and formats, required fields) | Runs to completion. Findings feed stage 4; they are not a pass/fail |
| 4 | **Grill** (in rounds) | `aisdlc:griller` subagent writes each round's questions; the main session asks the developer one at a time; BA and API-designer questions go out through the export (DD-6) | Opus (griller) | `questions.md` and `questions.json` (GQ-001...): question, why it matters, recommended answer, who should answer, answer, source, status | Every finding and question is answered, accepted as an assumption, or deferred |
| 5 | **Clarifications record** | `aisdlc:griller` | Opus | `clarifications.md`: clarifications, corrections to the design, **deviations from the contract** (each with an owner and the side the answer chose, DD-11), assumptions (recommended answers accepted while the real answer is awaited), deferred items, and the requirement list traced to the design's own IDs (FR-01...). Acceptance scenarios are optional (`clarifications.scenarios`, off by default). This record is the working spec: the build follows it, not the not-yet-updated design or contract | Every finding resolved or carried as an assumption; every deviation has an owner; every deviation patch applies cleanly to the pinned contract (DD-22) |
| 6 | **Plan** | `aisdlc:planner` | Opus | `plan.md`: phases (one PR each); tasks with files, the requirements they cover, the clarifications and assumptions they rely on, and their tests; how each deviation is handled; risks; a table of deferred and waived items | Every requirement is covered by a task or waived; every deviation is handled as its answer or assumption says; phases and tasks well formed |
| 7 | **Plan PR** | jar `aisdlc commit`, `aisdlc pr open --kind plan` | none | Commit of the feature folder with the AI trailer; plan branch pushed by the jar; PR opened by the developer in ADO from the jar's prepared link and text, then recorded (DD-18) | PR number recorded |
| 8 | **Build phase N** (one pass per phase) | `aisdlc:builder`; `aisdlc:builder-opus` after two failed attempts on a task | Sonnet, escalating to Opus | Code and tests on `<prefix>/<feature>/pN`, stacked on the branch below (D-027, DD-10). After each builder attempt the step loop runs `precheck`; when it is green, the loop ticks the task in `plan.md` and commits it (DD-4, DD-19) | Every task in the phase is done |
| 9 | **Review phase N** | `aisdlc:reviewer` (fresh context; reads the phase diff, the plan and the clarifications) | Sonnet | `reviews/pN.md`; findings recorded with `aisdlc review record`; fixes by the builder; at most 3 rounds per phase | No open blocking finding; after 3 rounds the phase stops for the developer |
| 10 | **Phase PR** | jar `aisdlc pr open --kind phase` | none | Phase branch pushed by the jar; PR targeting the branch below it, opened by the developer in ADO and recorded; retargeted by hand after a merge (DD-10, DD-18) | PR number recorded |
| 11 | **Finish** | jar `aisdlc report` | none | `report.md` (committed):<br>• timestamps, attempts, escalations and overrides;<br>• counts of findings and questions;<br>• lead time split into agent work, hand PR steps, and waiting for review and merge;<br>• PR outcomes and human rework, for the "accepted output" measure;<br>• every plan revision, with its reason;<br>• a requirement-to-test map for QA.<br>(D-039, D-041) | Every phase has a PR |

**Human approval.** With gates off, humans approve only by merging PRs in ADO under the enterprise branch policy (D-035). Agents never merge (D-036).

**Gates: designed now, built after the pilot (D-022).** The pilot builds only the hook point in the state machine; each gate reads as open. When a team switches gates on later:
- **Spec gate:** stage 5 opens a `--kind spec` PR (clarifications, findings, questions), and stage 6 waits for its approval.
- **Plan gate:** stage 8 waits for the plan PR's approval.
- **Phase gate:** each phase waits for the approval of the PR below it.

A gate passes only on an ADO PR approval, as reported by the ADO adapter (D-020).

**DD-4. The jar records results; agents cannot claim success.**
- **Two ways to run tests, and only one is counted** (user review comment R-1):
  - `aisdlc test [<selector>]` runs chosen tests at any time and is **never counted**. Its `--expect-fail` form is the test-first red step: it records that the new test failed before the code existed, as evidence for the report. It warns if the test already passes, because then the test probably does not test the change.
  - `aisdlc precheck` runs the full check (build, unit tests, contract tests). It records the result with a hash of the working tree. The step loop runs it once per attempt, after the builder hands the task back (DD-19). Agents never report build results themselves.
- **What counts as a failed attempt:** a red `precheck` run by the step loop after a builder attempt.
  - Running `precheck` again on an unchanged tree returns the earlier result without counting it twice; this is also the "never retry unchanged" rule.
  - A `precheck` run any other way, by the reviewer or by hand for example, is recorded but never counted against a task.
- **The tree hash** covers the working tree, new files included, minus git-ignored files and minus `plan.md`, which only the jar writes. Ticking a box therefore never changes what was checked.
- **`aisdlc task done` does the check, the tick and the commit in one step.** The step loop runs it after a green `precheck`.
  - It refuses unless the last `precheck` on the current tree was green.
  - It then ticks the task in `plan.md` and commits the code together with `plan.md`, adding the AI trailer.
  - Because nothing can change between the check and the commit, every agent commit of code is a tree that passed `precheck`.
  - Contract tests validate against the effective contract, so a declared deviation never makes them fail (DD-22).
- **Other code commits**, such as review fixes, go through `aisdlc commit`, which the step loop runs after a green `precheck`. It refuses to commit code changes unless the last `precheck` on the current tree was green. Commits that touch only the feature folder need no `precheck`.
- **Escalation:**
  - After the second failed attempt, the next `step` answer hands the task to `aisdlc:builder-opus`, or to the team's `agents.build-escalation`.
  - After two more failures on the Opus agent, `step` answers `stop`: the task needs the developer.
- **Review:** the reviewer proves its findings with `aisdlc test` and records them with `aisdlc review record`. Rounds are counted per phase.
- Every retry changes something: a fresh context, a stronger model, or a smaller task. A smaller task means splitting it in a revise run, which the developer chooses after a `stop` (DD-20). Never retry unchanged (aiworkspace `tribunal`, Superpowers, pstack).
- **Escalation in the CLI:** the driver hands each attempt to the agent the `step` answer names.
  - Every `agent` answer also names its model.
  - If the spike shows the CLI ignores an agent's `model`, the driver asks the developer to switch with `/model <that model>`, and to switch back afterwards (D-045).
  - The same fallback covers each stage's starting model.

**DD-5. Human-only commands.**
- **Which commands:** `state advance`, `questions import` (answers from non-developers), `check ... --override`, the approval setting in the ADO stub, `plan revise` (DD-20), `state skip` and `task done --by-hand` (DD-24), and, in the pilot, `pr record` and `pr merged` (DD-18).
- **In the UI** they are buttons. The UI's permission handler refuses them when an agent tries to run them.
- **In the CLI** the `guard-shell` hook answers `ask` for them, so the developer approves each one at the prompt.
- **Who runs them in the CLI:** only the main session (the `next` skill) or the developer, never a subagent. So their prompts appear where the developer is typing. How prompts behave inside subagents is spike item 15.
- **CLI fallback:** if `ask` does not prompt under "allow all" on 1.0.96 (spike), the hook denies the command, and the developer runs it in a terminal.
- **Answers given in chat:** the main session records them with `aisdlc questions answer`, which always records the source as "developer, in chat". An answer from a BA or API designer arrives only through `questions import` or the UI's Q&A screen, both run by a human. So no agent can record an answer in someone else's name (D-040).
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

**DD-24. Use part of the workflow** (the user's request with R-9). A feature need not run every stage.

| Mode (`aisdlc start --mode`) | Stages | For |
|---|---|---|
| `full` (the default) | 0–11 | A new API, or a large change made from a design document |
| `understand` | 0–5, then an optional spec PR | Grilling a design and producing the clarifications record, with no code |
| `quick` | A short plan written from a one-line description, then build, review and one PR | A small change: a bug fix, a new field, a mapping change. One branch and one PR hold the short plan and the code |

- **Skipping a stage:** `aisdlc state skip <stage>` (human-only) skips any stage. The skip is recorded with its reason, like an override (DD-8). For example, with no design document, a developer skips ingest and grilling and plans from a description.
- **Doing a task by hand:** `aisdlc task done <task> --by-hand` (human-only) ticks a task the developer did themselves.
  - It still needs a green precheck on the tree.
  - Its commit carries no AI trailer, so the audit record stays true (D-042).
- **Normal Copilot alongside:** between agent steps, the developer can use plain Copilot in the same repo (DD-23). The jar notices changes to its own files at the next step (DD-20).
- **Measures:** the report records the mode, the skipped stages and the hand tasks, so the pilot measures compare like with like.
## 3. Repository layout and state

```text
<service repo>/
  .aisdlc/config.yaml                 repo (domain) configuration, committed
  .aisdlc/local/                      machine state, lock, guard.json; excluded through
                                      .git/info/exclude, so the repo's .gitignore is untouched
  .github/copilot-instructions.md     repo instructions (domain level)
  .github/instructions/*.instructions.md   path-specific rules (applyTo)
  docs/aisdlc/<feature>/
    design/design.md  design/chunks/  design/images/  design/manifest.json
    contract/<name>.yaml  contract/pin.json
    findings.md  findings.json
    questions.md  questions.json
    clarifications.md
    plan.md                           phases and tasks; boxes ticked only by the jar
    reviews/
    report.md
```

**DD-9. `plan.md` is committed; machine state stays local.**
- **`plan.md`** holds the phases and tasks with checkboxes. It is committed with each task's code (D-019).
  - On stacked branches, each phase branch adds ticks for its own tasks only, so the branches merge cleanly.
  - Once the plan PR is open, `plan.md` is locked. Agents may change it only in a revise run that the jar opens for a recorded reason (DD-20).
- **`.aisdlc/local/<feature>.json`** holds everything that changes often:
  - stage, attempts, precheck results with tree hashes, escalations and overrides;
  - PR records, timestamps and SDK session IDs.
- **Writing the state file:**
  - Both front ends use the same file, so the CLI and the UI can work on one feature.
  - There is one writer at a time: a lock file, a write to a temp file then a rename, and a revision number checked on each write.
  - Because nothing committed changes on every agent stop, the working tree stays clean.
- **If the local file is lost,** `aisdlc state rebuild` restores the stage and tasks from `plan.md` and the branches. Attempt counts and timestamps are lost, and the report says so.
- **The audit record:** `report.md`, committed at the finish, carries the timestamps, attempts and escalations. The audit record (D-042) and the pilot measures (D-041) therefore do not depend on the local file.

**DD-20. Changing the plan after the plan PR opens** (user review comment R-6).
- **The lock stays.** Once the plan PR is open, no agent edits `plan.md` except in a **revise run** that the step loop opens for a recorded reason. This still stops the builder from quietly rewriting the plan to match what it built.
- **Three reasons open a revise run**, and each is recorded:

  | Reason | Who triggers it | Recorded |
  |---|---|---|
  | Review comments on the plan (DD-7). With gates off they arrive on the plan PR | The developer brings them into `reviews/plan.md`, on the UI's review page or by hand, and asks with `aisdlc plan revise` (human-only) | The comments, and the developer |
  | A late answer that differs from the assumption the plan used (DD-11) | The jar, when the developer imports or records the answer | The question ID, and who answered |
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
    - the plan PR shows the plan as first agreed. The final plan is on the last phase branch, and `report.md` lists every revision.
**DD-10. Stacked branches.**
- **Branch names:** `<prefix>/<feature>/plan`, `<prefix>/<feature>/p1`, `<prefix>/<feature>/p2` and so on.
  - The prefix comes from configuration (default `aisdlc`), so it can fit any enterprise branch policy (D-035).
  - The plan branch ends in `/plan` because git cannot hold both `a/b` and `a/b/c`.
- **Stacking:** p1 branches from the plan branch, and each later phase from the one before it (D-027). Each PR targets the branch below it.
- **`aisdlc restack`:** rebases the chain after a fix lower down. It force-pushes with lease, and only the feature's own branches.
- **`aisdlc restack --onto <target>`:** handles a merged PR below, squash merges included.
- **`aisdlc pr retarget`:** points the next PR at its new base. In the pilot it prints the step for the developer (DD-18).
- **Who runs them:** the developer, when a human review asks for changes lower in the stack. The skills do not run them automatically.

**DD-18. In the pilot, developers open PRs by hand** (the user's decision, R-2). The ADO adapter stays a stub for the pilot; the real integration comes after it (section 8). The stub does everything git can do, using the developer's existing git sign-in to `dev.azure.com`, and hands the developer the rest, step by step:

| Step | What the jar does | What the developer does in ADO |
|---|---|---|
| **Open a PR** (`aisdlc pr open`) | • Pushes the branch.<br>• Writes the PR title and description to `.aisdlc/local/pr-<branch>.md`: what the PR covers, the assumptions it relies on, the contract deviations (the effective contract's differences from the pinned one), and the AI-assisted note.<br>• Prints a link to ADO's "create pull request" page with the source and target branches filled in. The link is built from the repo's remote URL | 1. Open the link.<br>2. Paste the title and description.<br>3. Create the PR.<br>4. Record its number: `aisdlc pr record <number>` |
| **Retarget** after the PR below merges | `aisdlc restack --onto <target>` rebases and force-pushes the feature's own branches with lease. It then prints which PR to retarget, and to which branch | 1. In that PR, change the target branch.<br>2. Run `aisdlc pr record <number> --retargeted` |
| **Merge** | Nothing: agents never merge (D-036).<br>`aisdlc pr status` fetches and looks on the target branch for ADO's default merge message ("Merged PR <id>:"). That gives the merge and its time | Merge under the branch policy. If the merge is not detected, for example because of a custom message, record it: `aisdlc pr merged <number>` |
| **Outcome**, for the "accepted output" measure | Counts the commits added after the PR opened that lack the AI trailer (human rework), and the lines they changed | At merge, record the reviewers' verdict: `aisdlc pr merged <number> --outcome as-is\|minor\|major\|abandoned` |

- `pr record` and `pr merged` are human-only (DD-5).
- In the UI, a PR panel offers the same steps: an **Open in ADO** link, copy buttons for the title and description, and fields for the PR number and the outcome. The VDI's browser can reach `dev.azure.com` (D-015).
- **Lead time includes this hand work.**
  - For each PR, the report splits the time into three parts: agent work, the hand steps (from the jar preparing a PR to the developer recording it, plus retargeting), and waiting for review and merge.
  - Once the real ADO integration does the hand steps, pilot lead times will overstate what the framework costs. Past work, which the baselines come from (Q-036), had hand-made PRs too.
- **After the pilot,** the in-house tool plugs in behind the same commands. `pr record` and `pr merged` then fill themselves in, and the recorded data keeps the same shape, so measures stay comparable.

**DD-11. Build from the clarifications; never wait for the spec to be updated** (the user's rule, 2026-12-12).
- **The clarifications record is the working spec.** When a designer, BA or API designer answers a question, the developer builds from that answer at once. Updating the Confluence design or the contract is the owner's job, done in their own time, and the workflow never waits for it.
- **Unanswered questions don't block either.** The developer accepts the griller's recommended answer as an assumption and moves on. Each PR lists the assumptions its code relies on.
- **When an answer arrives late** and differs from the assumption:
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
- **Why contract tests are the only special case:** they are the only automated check of the code against the original spec. The effective contract keeps them checking the agreed answer (DD-22). The design document has no automated test, so an out-of-date design document blocks nothing.

**DD-22. Contract tests: a validator, and an effective contract** (user review comment R-8).
- **A validator does the judging, not assertions the agent writes.**
  - Contract tests call the API with test scenarios. A validator library checks every request and response against the contract file.
  - The agent writes the scenarios, but it cannot bend the judgement.
  - The platform's test library `aisdlc-contract-test` (test scope, DD-16) sets the validator up. The default is Atlassian's `swagger-request-validator` (Apache 2.0; the licence is checked again when it is added).
  - The teams have no contract tests today (Q-038), so the library brings the validator. The validator reads both Swagger 2.0 and OpenAPI 3.0 files. OpenAPI 3.1 is checked if a spec uses it.
  - When a service has no contract-test setup, the planner makes adding it the first task of phase 1: one test-scope dependency and one base test class.
- **What it costs:**
  - **For the framework, once:** the library, the patching and the reading of test reports add about a week to slice 1b (section 8).
  - **For each service, once:** a dependency and a base class, added by the first task.
  - **For each feature:** a few scenario tests per endpoint, written by the builder. The evals measure the extra AI credits.
  - **For each build:** seconds. The validator loads the contract once and checks each call in memory, inside the normal `mvn verify`, so the pipeline needs no change.
  - **For people:** reading the deviation list in each PR. The first features may also turn up defects in the Swagger files themselves. Those go to the API designers as findings, which is part of the point.
- **Coverage, so the happy path alone cannot pass.**
  - The library records which operation and which response code each validated call hit.
  - `precheck` reports every operation, and every documented response code, that no test exercised. This warns by default; a team can make it blocking (DD-8).
- **The effective contract.** A deviation never switches a test off.
  - **Patches:** each deviation whose answer, or accepted assumption, says "the design is right" carries a patch. A patch is a list of JSON Patch operations (RFC 6902) on the pinned contract. Patches are kept in `contract/deviations.yaml`, each with its deviation ID, its clarification, and who answered.
  - **Generating the file:** the jar applies the patches to the pinned file and writes `contract/<name>.effective.yaml`. The contract tests validate against that file.
  - **Example, deviation C1:**
    - move `/components/schemas/OrderStatus/properties/orderNumber` to `.../orderId`;
    - update the schema's `required` list to match.
    - Every other check on the endpoint stays on, and the agreed field name is itself tested.
  - **Patches the jar refuses:** any patch that does not belong to a declared deviation with an owner and an answer or assumption.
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
- **Stable chunk IDs:** each ID comes from the heading path, for example `5-3-carrier-service`, not from the chunk's position. It survives edits elsewhere in the document.
- **Hashes:** `manifest.json` records a hash for the file, for each chunk and for each table row.
- **On a new export,** `aisdlc ingest` compares the hashes:
  - unchanged chunks keep their IDs;
  - findings and questions that point to a changed or removed chunk become `stale`;
  - the griller's next round covers only what changed. It marks the clarifications the updated design now includes as `incorporated`, and raises anything that still differs as a new finding.
- **The previous version** stays in git history.

## 4. Catalogue: skills, agents, instructions, hooks and the jar

### 4.1 Skills (platform plugin `aisdlc`, invoked as `/aisdlc:<name>`)
**All stage skills share one short driver** (`references/drive.md`):
1. Run `aisdlc step`.
2. Carry out its answer.
3. Report back with `step --after <id>`.
4. Repeat until the answer is `human`, `stop` or `done` (DD-19).

Skills never decide the order of steps themselves. The know-how for each piece of work lives in the agents (section 4.2).

| Skill | Entry point for |
|---|---|
| `start` | Stage 0: the feature folder, branch and state |
| `ingest` | Stage 1. Summarises the result, lists the images that need a human description, and lists the chunks that changed |
| `check-contract` | Stages 2–3: pin the contract and check it against the design's final mapping table; explains the findings |
| `grill` | Stage 4: the grilling rounds. `--batch` writes the questions and asks nothing (used by evals) |
| `clarify` | Stage 5 |
| `plan` | Stage 6 |
| `build` | Stage 8, for the current phase |
| `review` | Stage 9, for the current phase |
| `open-pr` | Stages 7 and 10: prepare the PR and give the developer the ADO steps (DD-18). Never merges |
| `next` | Shows what is next, runs `aisdlc state advance` (which the developer approves), then starts the next stage's driver. The CLI equivalent of the UI's **Next** |
| `status` | Shows the stage, phase, tasks, attempts, open questions and stale items |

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
| `aisdlc:griller` | `claude-opus-5.5` | **Stages 4–5.**<br>• Grilling: questions with a recommended answer and why; all four design parts and the contract; BA and API-designer questions tagged; untrusted evidence.<br>• Writing `clarifications.md` | read, search, edit (the feature folder, by guard), shell | Spec Kit `clarify` (MIT); Addy `interview-me` (MIT); Kiro requirements analysis and WHEN/SHALL criteria (idea only); aiworkspace stakes-based assumptions (Apache 2.0); aictrl untrusted-evidence paragraph and `spec-review` verdict words (MIT); ai-native-sdlc blocking/non-blocking concerns (MIT); spec-gate deferred/waived table (MIT); this session's grilling skill |
| `aisdlc:planner` | `claude-opus-5.5` | **Stage 6.** Phases as PRs; tasks with files, requirements, the clarifications relied on, and tests; two approaches weighed before choosing | read, search, edit (the feature folder, by guard), shell | pstack `multi-phase-plan` (MIT); Superpowers `writing-plans` (MIT); spec-gate plan fields (MIT); awesome-copilot `structured-autonomy` (MIT, adapted from commits to PRs); poteto `architect` (idea only) |
| `aisdlc:builder` | `claude-sonnet-5.5` | **Stage 8, one task per run.**<br>1. Where test-first makes sense, the failing test plus `aisdlc test --expect-fail`.<br>2. Implement, with `aisdlc test` as often as needed.<br>3. Hand back; the loop runs `precheck` | read, search, edit, shell | Addy `incremental-implementation` and TDD (MIT); pstack `tdd` "where cheap" (MIT); awesome-copilot `java-junit` and `spring-boot-testing` (MIT, pinned and edited for Java 25, Spring Boot 4, JUnit 6) |
| `aisdlc:builder-opus` | `claude-opus-5.5` | **Stage 8, after two failed attempts** | as `builder` | as `builder` |
| `aisdlc:reviewer` | `claude-sonnet-5.5` | **Stage 9, fresh context.** Reviews the phase diff against the plan and the clarifications; proves each finding with `aisdlc test`; records findings with `aisdlc review record` | read, search, shell; no edit | ai-native-sdlc review mechanics (MIT); aiworkspace `tribunal` context wall (Apache 2.0); aictrl review triage (MIT); pstack "only run-proven findings" (MIT) |

- **Model IDs:** these are the IDs the CLI lists in its 1.0.125 help. The spike checks that 1.0.96 and the SDK accept them.
- **Where the model is set:** only in the agent file. There is no model key in configuration, so the CLI and the UI cannot disagree (D-001).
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
| `guard-files` | `preToolUse` (edit tools) | PowerShell 5.1 | Denies edits under `.aisdlc/local/`, and edits to `plan.md` once the plan PR is open, except during a revise run (DD-20). After the pilot, a team can switch on a write guard: it denies source edits outside the current phase's file list (the ai-native-sdlc idea) |
| `guard-shell` | `preToolUse` (shell) | PowerShell 5.1 | **Denies:**<br>• `git commit`, `git push`, `git merge`, `git rebase`<br>• direct calls to the in-house ADO tool<br>• every network command, whatever the host: `Invoke-WebRequest`, `Invoke-RestMethod`, `curl`, `wget`, `Start-BitsTransfer`, git remote commands (DD-15)<br>• shell writes to `.aisdlc/local/`<br>**Answers `ask`** for the human-only jar commands (DD-5) |

- **Where the guards live** (DD-23). They are not in the user-level plugin.
  - `aisdlc start` installs them for one repo, in `.github/copilot/settings.local.json`, which is excluded from git.
  - So they never run in other repos and cost nothing there.
- **When they act:**
  - **No `.aisdlc/local/guard.json` in the repo:** they allow everything at once, because the repo is not using the workflow.
  - **No agent step open:** they allow everything except the human-only `aisdlc` commands, which still answer `ask`. Normal Copilot work in the same repo is unaffected.
  - **An agent step open:** all rules apply.
- **What configuration can change.** `guard.json` has two parts.
  - **The fixed rules** are the hard limits: git push, merge and rebase; network commands; the in-house tool; files the jar owns. They are also written into the guard scripts themselves, so no configuration and no edit of `guard.json` can remove them (D-036).
  - **Only the configurable rules**, such as the write guard, come from the merged configuration. PowerShell 5.1 reads the file with `ConvertFrom-Json`.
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
  - Team and repo hook files load through `hooks.setDirectories`.

### 4.5 The jar, `aisdlc` (Java 17, Picocli, one fat jar; run as the `aisdlc` command)
| Command group | Commands |
|---|---|
| Setup | `setup --team <name>`, `doctor` (Java, CLI and SDK runtime versions; paths; plugins loaded; settings), `update`, `lint-kit` |
| Feature | `start [--mode full|understand|quick]` (also installs the repo's guards, DD-23, DD-24), `status`, `report` (removes the guards when the repo has no open feature left) |
| Ingest | `ingest <docx>`. Uses Apache POI: headings, lists and tables become Markdown; images are saved out; comments are kept; chunk IDs are stable and re-ingest marks stale items (DD-12) |
| Contract | `contract pin` (the ADO stub reads a local path; applies the deviation patches again); `contract effective` (writes the effective contract from the pinned file and the patches) (DD-22) |
| Checks | `check contract`, `check clarifications`, `check plan`, `check state`; `--override` (human-only) |
| Plan | `plan revise [--split <task>]` (human-only): asks for a revise run. The jar also opens one itself when a late answer differs (DD-20) |
| Questions | `questions add`, `answer` (source: developer, in chat), `import` (human-only), `export --format md`. An answer that differs from an accepted assumption lists the tasks and PRs built on it (DD-11) |
| State | `step [--stage <s>] [--after <id>]`: the stage loop (DD-19); `state show`, `advance` (human-only), `rebuild`; `task done` (checks for a green precheck on the current tree, ticks the task and commits it, in one step; `--by-hand` is human-only, DD-24); `state skip <stage>` (human-only, DD-24); `review record` |
| Build | `test [<selector>] [--expect-fail]`: chosen tests at any time; never counted. `precheck`: runs the Maven wrapper (compile, unit tests, contract tests) and records the result and tree hash; reads the test reports for skipped and missing tests and for contract coverage (DD-22); counted as an attempt only when the step loop runs it after a builder attempt; an unchanged tree returns its earlier result. JUnit 6 and the contract-test setup come from the service's POM |
| Git and ADO | `commit` (adds the AI trailer); `restack`, `restack --onto`; `pr open`, `pr status`, `pr retarget`; `pr record`, `pr merged` (human-only). The PR commands use the **ADO adapter, a stub for the pilot** (D-033): it pushes with git and prepares each ADO step for the developer (DD-18). The in-house Picocli tool plugs in behind the same interface after the pilot. **There is no merge, approve, complete or deploy command** (D-036) |
| Config | `config get <key>` (merged: domain over team over platform) |
| Docs | `docs api <group:artifact> [<class>]` (from the Maven mirror); `docs web <url>` (documentation allow list only, logged) (DD-21) |

**AI trailer wording** (D-042; context.md left it to Phase 4). One line, added only by the jar (`aisdlc task done` and `aisdlc commit`):

```text
AI-Assisted: GitHub Copilot (claude-sonnet-5.5); aisdlc 0.1.0; agent aisdlc:builder; task P1-T3
```

- In the CLI, the model is the one the agent file names: the jar cannot see which model answered.
- In the UI, the model is the one the SDK reports.
- Commits a developer makes by hand carry no trailer.

## 5. Layering and extension (three levels, nothing locked)

| What | Platform (image) | Team (team kit, ADO repo) | Domain / repo (service repo) | Precedence |
|---|---|---|---|---|
| Configuration (`*.yaml`). Keys:<br>• `agents.<stage>`, `agents.build-escalation`<br>• `checks.<stage>.blocking`<br>• `branches.prefix`<br>• `clarifications.scenarios`<br>• the precheck command and phase sizing<br>• gates (after the pilot) | `platform.yaml` defaults | `team.yaml` | `.aisdlc/config.yaml` | **DD-14:** domain over team over platform, merged by the jar key by key |
| Instructions | `platform.instructions.md` | `instructions/*.md` | `.github/...instructions` | Platform and team are inlined into aisdlc briefs; the CLI loads the repo level. The more specific level wins on conflict (a stated rule) |
| Templates (`clarifications.md`, `plan.md` and so on) | Defaults | Override by file name | Override by file name | Domain over team over platform, resolved by the jar |
| Skills and agents | Plugin `aisdlc:*` | Team plugin with **its own names** | `.github/skills`, `.github/agents` with **their own names** | No shadowing (DD-13); configuration points each stage to an agent |
| Hooks | The guards, installed per repo by `aisdlc start` (DD-23) | Optional team hooks | `.github/hooks` | All run (the CLI runs every matching hook) |
| **Fixed in tooling, not overridable** | DD-15 below | — | — | Not configuration (D-036) |

Machine settings (`ui.runtime.source`, `ui.runtime.mode`) are read from the platform level only. They describe what is installed on the VDI, not how a team works.

**DD-15. The hard limits, in layers.** Neither limit rests on a single control, nor only on controls the framework does not own.

**Never merge or deploy:**
1. The jar has no merge, approve, complete or deploy command. The ADO adapter interface has no such method, and a unit test checks the interface.
2. Only the jar's ADO adapter holds the PAT. It reads it from Windows Credential Manager itself (D-028), never through an environment variable or a file an agent's shell could read.
3. `guard-shell` denies the direct routes: the in-house tool, any shell network command, and `git push` and `git merge`.
4. Agents never push. The jar pushes only the feature's own branches.
5. The enterprise branch policy, where there is one (D-035).

Layers 1, 2 and 5 hold even if hooks turn out not to fire inside subagents (spike item 14).

**No traffic beyond the allowed destinations** (user review comment R-7). D-010 records that the corporate proxy lets internet traffic through. So this limit is the framework's own promise, and the framework enforces it itself. The allowed destinations are Copilot, ADO, the Maven mirror and, for documentation only, the platform's documentation allow list (D-047, DD-21).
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
  - Every fetch is logged in the local state and counted in the report. Anything not on the list is refused.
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

**Proposed amendment to D-025 (needs your agreement).** D-025 says agents reach ADO through the in-house module "called from skills". The design narrows this: agents reach ADO only through the jar's ADO adapter, which wraps the in-house module. Agents never call the module directly.

## 6. Packaging, versioning, distribution and testing

**DD-16. Packaging.** One Maven multi-module build in ADO Pipelines produces four artefacts with **one version number**:
1. `aisdlc-platform-<v>.zip`: the plugin folder (skills, agents, instructions, hooks, templates, `platform.yaml`).
2. `aisdlc-<v>.jar`: the tool.
3. `aisdlc-ui-<v>.jar`: the Spring MVC app (a Spring Boot executable jar), with the Copilot Java SDK library. The SDK's engine is not bundled (see "Copilot engine" below).
4. `aisdlc-contract-test-<v>.jar`: the test library that services add in test scope. It sets up the contract validator against the effective contract and records coverage (DD-22).

They are published to the internal Maven feed, which the VDI can reach (D-015).

**Distribution.**
- **Image:** the managed image installs a pinned version under `C:\ProgramData\aisdlc\<v>\`, which users cannot write to (D-014).
- **One-time setup:** each developer runs `aisdlc setup --team <name>` once. It:
  - puts the `aisdlc` command on the user's PATH: a small `aisdlc.cmd` in `%LOCALAPPDATA%\aisdlc\bin` points at the current version, so skills never name a versioned path;
  - registers the platform plugin with `copilot plugin install <local path>`. The plugin holds skills and agents only, and they run only when invoked (fallback: directory settings);
  - clones the team kit from its ADO repo with git, using the developer's existing git sign-in, into `%USERPROFILE%\.aisdlc\teams\<name>`, and registers it as a second local plugin;
  - turns CLI auto-update off, because updates would come from github.com, which the VDI cannot reach (D-015), and the workflow is tested against a pinned version. It also turns client telemetry off where the version allows;
  - asks for the ADO PAT and stores it in Credential Manager. This step is skipped while the ADO stub is in place (Q-031);
  - runs `doctor`.
- **What setup changes in the developer's other Copilot use** (DD-23): only that the `/aisdlc:*` commands exist, auto-update is off and client telemetry is off. It sets no instructions, no default model, no hooks and no URL or permission rules.
- **Upgrades:** `aisdlc update` installs a newer version from the Maven feed under `%LOCALAPPDATA%\aisdlc\<v>\`, which the user can write to. It switches the command to the new version, registers the plugin again if `plugin install` copied the folder rather than linking it (spike), and pulls the team kit.
- **Nothing is fetched from github.com.**
- **UI telemetry:** the UI turns the SDK's telemetry off (`setTelemetryEnabled(false)` and `COPILOT_TELEMETRY_DISABLED=true`).
- **Copilot engine (option B, the user's choice, 2026-12-12).** The SDK needs its own engine, `com.microsoft:copilot-sdk-runtime` (win32-x64); it cannot use the installed CLI (context.md). We never repackage it. The setting `ui.runtime.source` chooses where it comes from:
  - **`mirror` (default):** setup and `aisdlc update` fetch the engine JAR, unchanged, from the internal Maven mirror into `%LOCALAPPDATA%\aisdlc\runtime\<v>\`. They fetch exactly the version that matches the SDK inside the UI. The UI adds the JAR to its classpath at start, and the SDK unpacks it as usual.
  - **`installed`:** the image team unpacks the engine into a protected folder, and setup sets `COPILOT_CLI_PATH` to it.
    - Use this if application control blocks the files the SDK unpacks in the user profile (Q-019).
    - The image team then updates the engine with each UI release.
  - **Checks:** `doctor` checks that the engine's version matches the SDK's.
  - **Licence:** the SDK library is MIT. The engine's native files come from the Copilot CLI package, which has a proprietary licence. Because we fetch Microsoft's artefact unchanged instead of repackaging it, the only question left is whether the engine may be used at all, and that is part of approving the Copilot SDK (Q-037).
  - The alternative is to resolve the runtime JAR from the Maven mirror at first start instead of bundling it.

**DD-23. The framework acts only where a developer chooses it** (user review comment R-9; adoption, D-008). A developer can use the workflow for some changes and normal Copilot for others, in any repo, the same repo included.
- **User-wide, setup changes only three things:**
  - the `/aisdlc:*` commands and `aisdlc:*` agents exist;
  - CLI auto-update is off;
  - client telemetry is off.
- **Skills and agents run only when asked.**
  - Skills set `disable-model-invocation: true`, so typing `/aisdlc:...` is the only way in.
  - Agent descriptions say the agent works only from an aisdlc brief (spike item 6).
- **Instructions reach only aisdlc agents,** inlined into their briefs. A normal session sees only the repo's own instructions, as it does today. The `--standards` option in section 4.3 is for developers who want the Java standards in their normal work too.
- **Guards exist only in repos with a feature, and act only during agent steps.**
  - `aisdlc start` installs them in the repo's local settings, which are not committed. `aisdlc report` removes them when the repo has no open feature left.
  - Between steps, normal Copilot works as usual; only the human-only `aisdlc` commands still ask for approval (section 4.4).
  - Any permission rules the agents need (spike item 15) also go into the repo's local settings, never user-wide.
- **The hard limits bind the workflow's agents.** A developer's own use of normal Copilot stays under the enterprise's Copilot policies and branch policies, which the framework does not change. (Confirmed by the user, 2026-12-12; recorded as D-048.)
**Versioning.**
- Semantic versions.
- A `compatibility.yaml` records the CLI and SDK versions each release was tested with. `doctor` warns when the VDI differs.
- The engine gap between the CLI and the SDK is accepted (D-038), so every release runs the parity tests below.

**Testing (does a skill actually help?).**
1. **Jar unit tests:**
   - ingest and re-ingest against the sample `.docx`;
   - `check contract` against C1–C5 and issues 4 and 7 of the answer key;
   - the step engine: each stage's sequence and decisions, and resuming after an interruption (DD-19);
   - state transitions, precheck recording, escalation, locking and rebuild;
   - revise runs: ticked tasks and ticks protected, every change carries its reason, and edits to `plan.md` outside a revise run detected (DD-20);
   - test-first red runs, review runs and repeated prechecks are never counted as failed attempts, and `task done`'s tick never invalidates its own precheck (R-1);
   - configuration merging;
   - the ADO adapter interface has no merge method.
2. **Kit lint (`aisdlc lint-kit`):**
   - frontmatter fields and unique names;
   - every agent sets `model` and `include-custom-instructions`;
   - every referenced file exists;
   - a body size budget (poteto's prose-budget ratchet);
   - no team or domain kit reuses a platform name.
3. **Evals**, using Anthropic `skill-creator`'s method rebuilt in Java:
   - **Batch grilling:** `grill --batch` writes every question to `questions.json` without asking anything. The questions are graded by code against `evals/sample-design/seeded-issues.md`: each issue lists the chunk IDs and key terms a matching question must hit. A model judge settles near misses.
   - **Several rounds:** a scripted answer file per eval case answers the expected questions; any other question gets its recommended answer. The UI engine runs this through the SDK, the CLI through `-p`.
   - **Baseline:** each case runs with and without the skill, 3 times to start. Reports give the mean, standard deviation and difference.
   - **Interactive CLI behaviour** (one question at a time, tone) is checked against a short manual checklist each release, because `-p` cannot answer questions.
   - **Budget:**
     - The first baseline run measures the AI credits each suite uses.
     - The full suite runs for each release, and a smoke subset for each change.
     - A cap in configuration stops a run that goes over.
   - **Later suites:**
     - the plan structure on the sample;
     - building the Order Status API to green contract tests, with C1–C5 decided.
4. **Parity (D-038):** each eval runs in the UI's engine (SDK) and in the CLI.
   - On 1.0.96, repo hooks load in `-p` only when `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS` is set. `--trust-folder` arrives in 1.0.100.
   - So whether CLI evals cover hooks is a spike item.
5. **Haiku trials:** the candidate steps' evals are run again on Haiku. Haiku is adopted for a step only if it matches Sonnet within an agreed tolerance (D-011).

## 7. How the CLI and the UI share one definition

| Piece | Copilot CLI | Spring MVC UI (Copilot Java SDK) |
|---|---|---|
| Skills and agents | Platform and team plugins registered by setup; repo `.github/skills`, `.github/agents` | Plugin and team folders through `skills` and `agents` `setDirectories`, plus the repo folders; the checkout is the working directory |
| Instructions | Platform and team levels inlined into each brief by the jar; repo files loaded by the CLI (`include-custom-instructions` for subagents) | The same briefs; repo files from the working directory |
| Hooks | The guards, installed per repo by `aisdlc start` in uncommitted local settings, plus the repo's own `.github/hooks` | The same rules as Java callbacks from the jar; file hooks for team and repo additions |
| Model per stage | The agent's `model` field; `/model` fallback (D-045) | The agent's `model` field, and `setModel` (checked in the source) |
| Order of steps inside a stage | The skill's driver runs `aisdlc step` and carries out each answer | The stage runner calls the same step engine in-process (DD-19) |
| State, checks, escalation | The `aisdlc` command, called from skills | The same classes, called in-process |
| Stage advance | `/aisdlc:next`, which runs `aisdlc state advance` with the developer's approval | **Next** button, which calls `advance` |
| Questions to the human | `ask` answers from `step`: the main session asks in the chat | `ask` answers from `step`, shown on the Q&A screen |

**DD-17. The Spring MVC UI.**
- **How it runs:**
  - Local only, bound to `127.0.0.1`, single user. `java -jar aisdlc-ui.jar` starts it and opens the browser (D-012).
  - Each launch generates a token that the pages carry. Endpoints that change state refuse requests without it, so an agent's shell cannot drive the UI.
- **Screens:**
  - features list;
  - feature timeline with **Next** and override badges;
  - **live run panel**: the SDK streams the agent's messages, tool calls and current task as server-sent events, so there is never a blank screen;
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
- **Permissions:** a handler auto-approves the stage agent's allow-list: edits in the repo, the Maven wrapper, `git` reads, and the `aisdlc` command. It denies human-only commands and the hard-limit routes, and asks in the UI for anything else.
- **Runtime:** the engine comes from the source set in `ui.runtime.source` (DD-16).
  - It runs in-process by default (`ui.runtime.mode: in-process`).
  - If the spike shows crashes, or application control only allows the executable, `ui.runtime.mode: spawned` runs it as a child process (`forSpawnedStdio()`), which also isolates crashes.
- **Sign-in:** according to the SDK docs, the engine reuses the sign-in the CLI stored with `copilot login` (`docs/setup/bundled-cli.md:215-217`), so developers sign in once for both front ends. The spike confirms this on the VDI. Q-035 has the user's laptop app as a reference.
- **The installed CLI is not reused as the engine.** The SDK talks only to its own engine, at a matching protocol version. Only the older, archived Java SDK drove the installed CLI, and building on an archived library is rejected.

## 8. Rollout plan, thinnest slice first (in order, one slice at a time)

| Step | Weeks (estimate) | Delivers | Done when |
|---|---|---|---|
| **Spike** on the VDI | 1 | Go or no-go on each item in section 9, including a minimal SDK app | Each item checked; the design adjusted |
| **Slice 1a: understand the design** | 2–5 | **Jar core:** the step engine for stages 0–5 (modes `full` and `understand`, DD-24), the repo-scoped guards' install and removal (DD-23), state with locking, config merging, ingest with stable IDs, contract pin, `check contract`, questions<br>**Eval harness:** CLI first, batch grilling<br>**Skills:** `start`, `ingest`, `check-contract`, `grill`, `clarify`, `next`, `status`<br>**Agent:** griller<br>CLI only | On the sample design, batch grilling finds most seeded issues with few false alarms (thresholds set after the first baseline run) |
| **Slice 1b: plan and build** | 6–10 | **Agents:** planner, builder, builder-opus, reviewer<br>**Skills:** `plan`, `build`, `review`, `open-pr`<br>**Jar:** the step engine for stages 6–11 and the `quick` mode (DD-24), `docs api` and `docs web` with the egress controls (DD-15, DD-21), precheck recording, escalation, review record, commit and trailer, PR stub with the hand steps (DD-18), restack, the effective contract and `aisdlc-contract-test` (DD-22), `check plan`<br>**Hooks**<br>**Install:** setup, doctor, update, packaging, `lint-kit` | The Order Status API is built from the sample through stacked phase PRs (stubbed), with green contract tests validated against the effective contract (C1–C5 decided and listed), after installing through `setup` on a clean profile |
| **Slice 1c: the UI** | 11–15 | **First:** the stage runner on the step engine, timeline with **Next**, live run panel, Q&A, progress<br>**Then:** review pages with **Send back**, usage<br>**Evals:** the SDK engine for evals, and parity tests | The whole slice runs from the UI with the same files as the CLI; parity evals pass |
| **Pilot** | after week 15 | 1–2 real features with the pilot team, on the ADO stub: developers open, retarget and record PRs by hand from the jar's prepared steps (DD-18) | Measures recorded against the baselines (D-041, Q-036). Lead time includes the hand PR steps, reported separately |
| **After the pilot** | — | Real ADO integration (the user's tool) replaces the hand PR steps behind the same commands; gates and the write guard; Word export and the Word re-save path if needed, Haiku trials, token efficiency (D-016), Flux (D-043) | — |

The first estimate was 10 weeks with slices in parallel. With the slices in order it became 14 weeks, matching synthesis's "2–3 months" for Shape C. It is now **15 weeks**: contract tests are new to the teams (Q-038), so the framework must bring the validator, the effective contract and the report checks (DD-22). The step engine (DD-19) also adds Java. The estimate is revisited after the spike. If a second developer joins, slice 1c can start after 1a, because the UI's first screens need only the jar's state and the design stages.

## 9. Spike: assumptions to check on the VDI before building

| # | Check | Why it matters | If it fails |
|---|---|---|---|
| 1 | Does the Copilot Java SDK start on the VDI?<br>• With the engine JAR fetched from the Maven mirror: does the mirror serve it, and does application control allow the files unpacked in `~/.copilot/runtime-cache` (Q-019)?<br>• With an unpacked engine folder and `COPILOT_CLI_PATH` (the `installed` option)?<br>• Does it reuse the CLI's sign-in?<br>• Does it work through the corporate proxy and custom CA (Q-018)? | The UI depends on it | `ui.runtime.source: installed`; spawned mode; settle the sign-in |
| 2 | Do CLI 1.0.96 and the SDK's `listModels` accept `claude-opus-5.5`, `claude-sonnet-5.5` and `claude-haiku-5.5`? (These IDs come from the 1.0.125 help.) | Every agent file names a model | Use the IDs 1.0.96 lists |
| 3 | Does the CLI honour a plugin agent's `model`?<br>• (a) when a skill hands work to it as a subagent, and with what wording;<br>• (b) when the agent is selected with `--agent`.<br>Extend `evals/cli-model-probe/` to cover both | Model per stage and automatic escalation in the CLI (DD-3, DD-4) | `/model` fallback: the skill asks the developer to switch before the stage and back after (D-045) |
| 4 | Does `include-custom-instructions` (exact spelling) give a subagent the repo's own instructions? Test: the subagent echoes a marker line from `.github/copilot-instructions.md`, in CLI 1.0.96 and in the SDK. (The platform and team levels arrive in the brief, DD-23.) | The builder and reviewer follow the repo's rules | The jar also inlines the repo's instruction files into the brief |
| 5 | Plugin install from a local path:<br>• Do names appear as `/aisdlc:<skill>` and `aisdlc:<agent>`?<br>• Does install copy the folder or link to it? | Distribution and how `update` works | Directory settings plus a user hook file; `update` re-registers |
| 6 | **Scoped to the workflow** (R-9, DD-23), on 1.0.96:<br>• Do hooks in a repo's `.github/copilot/settings.local.json` load (the folder trusted), and only in that repo?<br>• With the plugin installed, is a normal session in an unrelated repo unchanged? Commits and pushes should be allowed, and no aisdlc skill or agent picked unless named.<br>• Can the driver still hand work to the aisdlc agents? | Normal Copilot use stays untouched, which adoption needs (D-008) | **Guards:** in `.github/hooks/` on the feature's branches only, removed at finish.<br>**Agents:** descriptions that limit them to aisdlc briefs |
| 7 | Hooks on 1.0.96:<br>• Does the `powershell` field run under Windows PowerShell 5.1, given the image's execution policy and Constrained Language mode?<br>• Does `preToolUse` deny work, and does `ask` still prompt under "allow all"?<br>• Does `exec` + `args` exist?<br>• How long does a JVM start take? | Guards, human-only commands | **Guards:** move to Java through `exec`, or have the `powershell` field call `java`<br>**Human-only commands:** deny, and the developer runs them in a terminal<br>**Without hooks:** rely on skill wording plus detection by `check state` |
| 8 | Settings on 1.0.96: can setup turn auto-update and telemetry off? Can permission allow rules live in one repo's local settings (spike item 15's fallback)? | The one-time setup and the egress rule | Per-invocation flags, documented in the setup notes |
| 9 | The SDK, given the same folders:<br>• Does it load the same plugin, skill, agent and instruction folders, and behave the same on a test skill?<br>• Do its events carry the model and tokens per session?<br>• Does a cold resume need its options supplied again? | One definition (D-001); usage view; resume | Pass explicit folders; take usage from session-end metrics; supply the options again on resume |
| 10 | Does Apache POI read the sample `.docx`, and a real Confluence export when one is available (Q-024)? | Ingest | Add the Word re-save path (`--via-word`) |
| 11 | On 1.0.96, do repo hooks run in `-p` mode when `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS` is set? | Whether CLI evals cover hooks | CLI evals cover skills only; hooks are tested in the SDK and by hand |
| 12 | The hand PR steps against the real ADO, in a test repo:<br>• Does git push work with the developer's existing sign-in?<br>• Does the prefilled "create pull request" link open with both branches set?<br>• Do the pilot repos keep ADO's default merge message ("Merged PR <id>:")? | DD-18 and the lead-time and accepted-output measures | The developer picks the branches in ADO's form, and records merges with `pr merged` |
| 13 | Does a shell call lasting several minutes (`aisdlc step` running the Maven build) finish in a CLI 1.0.96 session without a timeout? | The CLI driver (DD-19) | `step` returns `precheck` as its own `human` step, and the developer runs it in a terminal; or the driver runs it in the background and polls `aisdlc status` |
| 14 | **Guards inside a subagent** (R-5). A test plugin agent, started as a subagent, tries two things the guards should refuse: `git push` to a dummy remote, and an edit under `.aisdlc/local/`.<br>• Does the `preToolUse` guard fire and refuse both?<br>• Does the hook's input say which agent made the call? | In the CLI every risky call comes from a subagent (DD-3). DD-4, DD-5 and DD-15 rely on the guards | **If guards don't fire in subagents:**<br>• `aisdlc start` installs git hooks in the repo, chained with any existing ones. They refuse commits and pushes while an agent step is open, which the jar records. This covers any caller.<br>• Edits to the state file are still detected by `check state`.<br>• The hard limits still hold through DD-15 layers 1, 2, 5 and 6.<br>**If the input doesn't name the agent:** the guard reads the open agent step from `guard.json` |
| 15 | **Permission prompts inside a subagent** (R-5). In a normal interactive session without "allow all", a test subagent runs a command that is not on the allow-list (for example `mvnw -v`). What does the developer see? | The builder needs Maven, edits and git reads. Human-only commands rely on prompts (DD-5) | **The prompt reaches the developer:** the design stands.<br>**The call is refused:**<br>• `aisdlc start` writes allow rules for the agents' working set into the repo's local settings (spike item 8): the Maven wrapper, `aisdlc test`, git reads, edits in the repo. Subagents then never need a prompt.<br>• Anything else is refused, and `step` answers `stop` with the reason.<br>• Human-only commands are never on the list; the main session runs them, where prompts work.<br>**It only works with "allow all":** the human-only commands move out of the chat. The developer runs them in a terminal (`aisdlc state advance`) or uses the UI |
| 16 | **Network reach** (R-7):<br>• From the VDI, does a request to a site outside the allowed destinations get through the proxy?<br>• Does the jar reach the Maven mirror and the documentation sites through the proxy with the developer's Windows sign-in? (The user confirmed the sites open from the VDI on 2026-12-12; this checks the jar's own route.)<br>• Does the CLI URL rule that denies every URL exist on 1.0.96?<br>• Which web tools does 1.0.96 have, search included, so none is left on an agent? | The egress limit (DD-15) and documentation access (DD-21) | **If Java cannot pass the proxy:** the jar fetches through PowerShell 5.1 (`Invoke-WebRequest -UseDefaultCredentials`).<br>**If the URL rule is missing:** rely on agents having no web tools, plus the guard |

## 10. Design decisions in this document

| ID | Decision |
|---|---|
| DD-1 | Work in Markdown, control in Java: the jar decides state and records facts itself |
| DD-2 | One jar used two ways: the `aisdlc` command for the CLI, a library for the UI |
| DD-3 | Agents write, the main session asks: the thinking agents run as subagents on their own models and write files; the CLI chat or the UI asks the developer |
| DD-4 | The jar records build results and counts failures. Only the `precheck` that the step loop runs after a builder attempt counts. `aisdlc test` (test-first red runs, review proof) is never counted, and an unchanged tree is not counted twice. `task done` checks, ticks and commits in one step; the tree hash leaves out `plan.md`. Escalation goes to Opus after two failures, then to the developer after two more. Every retry changes context, model or task size |
| DD-5 | Human-only commands (advance, import answers, overrides, gate approval) need a human: buttons in the UI, approval prompts in the CLI; chat answers are recorded as the developer's |
| DD-6 | BA and API-designer questions are tagged, exported (Markdown first), and imported back with who answered |
| DD-7 | No agent blocks waiting for a human; review comments are read by the stage that produced the artefact, and **Send back** re-runs it |
| DD-8 | Exit checks warn by default and record overrides; teams can make a check blocking |
| DD-9 | `plan.md` is committed; changing machine state is local and git-ignored, written by one writer at a time with a lock; `report.md` carries the audit data |
| DD-10 | Stacked branches `<prefix>/<feature>/plan` and `/pN`; restack and retarget commands |
| DD-11 | Build from the clarifications received; never wait for the design or contract to be updated. Unanswered items go ahead on the recommended answer, as a listed assumption. Late answers that differ become follow-up tasks. A deviation awaiting a contract change is tested through the effective contract (DD-22) |
| DD-12 | Stable chunk IDs and hashes; re-ingest marks changed items stale, and clarifications the updated design now includes as incorporated |
| DD-13 | No customisation by shadowing names; configuration points stages to agents, including the escalation agent |
| DD-14 | Configuration merges domain over team over platform, key by key; models live only in agent files |
| DD-15 | Both hard limits rest on several layers, not only on controls the framework does not own. **Never merge:** no command, the adapter holds the PAT, guards, no agent push, branch policy. **Egress:** no web tools for agents, documentation only through the jar, network commands refused, Maven kept on the mirror, the same rules in the UI, no MCP added; the proxy is an extra layer only |
| DD-16 | Four artefacts (platform zip, tool jar, UI jar, contract-test library), one version, internal Maven feed. Image plus one-time setup plus per-user `aisdlc update`. Telemetry off. The Copilot engine is fetched unchanged from the Maven mirror (or installed by the image), never bundled |
| DD-17 | The UI is a local, single-user Spring MVC app on the Copilot Java SDK, with a launch token, live streaming progress and the jar in-process |
| DD-18 | The pilot runs on the ADO stub. The jar pushes with git and prepares each PR step; developers open, retarget and record PRs by hand. Lead time includes the hand work, reported separately. The real integration replaces the hand steps after the pilot, behind the same commands |
| DD-19 | The jar runs every stage's loop. `aisdlc step` does the mechanical steps itself and returns the next step that needs a front end (`agent`, `ask`, `human`, `stop`, `done`), with an ID to report back. The CLI's skills and the UI's stage runner only carry out its answers; agents carry the know-how, and the jar writes their briefs |
| DD-20 | `plan.md` stays locked after the plan PR opens, except in revise runs the jar opens for a recorded reason: review comments, a late answer that differs, or a split the developer chose. The jar checks each change (done tasks and ticks untouched, reasons named) and logs it; edits outside a revise run stop the loop. After the plan PR, document changes are committed at the top of the stack, and each phase PR lists the plan changes since the PR below |
| DD-21 | Agents read documentation only through the jar: `docs api` from the Maven mirror (version-exact, no new traffic), and `docs web` from a platform-owned documentation allow list (GET only, logged, no search) |
| DD-22 | Contract tests use a validator against an **effective contract**: the pinned file plus a JSON Patch per declared deviation. Nothing is switched off, and agreed answers are tested. Coverage of operations and response codes is reported. Skipped and missing tests are found from the test reports, not the source |
| DD-23 | The framework acts only where chosen. User-wide, setup only adds the `/aisdlc` commands and turns auto-update and telemetry off: no instructions, default model, hooks or URL rules. Skills and agents run only when invoked. Instructions are inlined into briefs. Guards are installed per repo and act only while an agent step is open; their fixed rules cannot be configured away |
| DD-24 | Partial use: modes `full`, `understand` and `quick`. Any stage can be skipped and any task done by hand (both human-only and recorded). Normal Copilot can be used between steps in the same repo |

## 11. What needs your decision

1. **Approve the design**, so that Phase 5 starts with the spike.
2. **D-025 amendment:** agents reach ADO only through the jar's adapter, never through the in-house tool directly (DD-15).
3. **Acceptance scenarios** are optional and off by default. Requirements are traced to the design document's own IDs (FR-01...), so the workflow writes no new spec content (D-017).
4. **Contract deviations: decided by the user's rule (2026-12-12).** The build follows the clarifications received and never waits for the design or contract to be updated. Unanswered items go ahead on the recommended answer, as a listed assumption (DD-11). No separate default is needed.
5. **AI trailer wording** (section 4.5).
6. **Copilot engine: decided, option B (2026-12-12).** The engine is fetched unchanged from the Maven mirror and never bundled (DD-16). What remains is approving the SDK and its engine for use, which the pilot needs anyway (Q-037).
7. **Timeline:** about 15 weeks to the pilot, with slices built in order. Contract tests are new (DD-22), which adds about a week.
8. **The documentation catalogue** (DD-21, Appendix A): **confirmed** (2026-12-12). Both cloud groups are kept, and messaging covers Kafka, RabbitMQ, IBM MQ, ActiveMQ and Apache Camel. Security: the user reports that these sites are reachable from the VDI, and considers that sufficient (2026-12-12).
9. **Contract tests today: settled (Q-038).** The teams have none yet, so `aisdlc-contract-test` brings the validator, and the first plan task adds the setup to a service (DD-22).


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

Comments are numbered R-1, R-2 and so on, in the order the user gave them.

| # | Comment | Handling |
|---|---|---|
| R-1 | "Precheck counting breaks on the build skill's own steps. A test-first red run counts as a failed attempt, and `task done` changes the tree its precheck hashed." | **Accepted** (DD-4). The same flaw also hit the reviewer, which ran `precheck` as proof, and repeated prechecks on an unchanged tree. Changes:<br>• `aisdlc test`, including the `--expect-fail` red step, is never counted; only `precheck` counts, once per attempt, in the build stage with a task open.<br>• An unchanged tree returns its earlier result without counting again.<br>• The tree hash leaves out `plan.md`.<br>• `task done` checks, ticks and commits in one step.<br>• `aisdlc commit` refuses code changes without a green precheck.<br>• The reviewer proves its findings with `aisdlc test`.<br>• Jar unit tests cover each case. |
| R-2 | "The pilot runs on the ADO stub. Section 8 puts real ADO integration after the pilot, so pilot developers would open and retarget every stacked PR by hand, and two of the four success measures depend on real PRs. Keep the stub for the pilot and accept PRs opened by hand. Then the design should give developers the manual steps and note that lead time includes hand work." | **Accepted as decided** (DD-18).<br>• The stub pushes with git and prepares each step: a prefilled ADO link, plus the title and description.<br>• Developers open, retarget and record PRs (`pr record`, `pr merged`, both human-only); the UI has a PR panel.<br>• Merges are detected from ADO's default merge message where possible.<br>• Lead time includes the hand steps, reported as a separate part.<br>• "Accepted output" uses the recorded PR outcome plus human rework commits.<br>• Spike item 12 checks the steps against real ADO. |
| R-3 | "One definition" does not say who runs each stage's loop in the UI. In the CLI the skill text runs the grill, build and review loops; for the UI the design leaves it open. "I suggest moving the loop into the jar so both front ends only carry out its answer." | **Accepted** (DD-19).<br>• `aisdlc step` holds each stage's sequence and decisions. It runs the mechanical steps itself (precheck, task done, commit, push, PR preparation) and returns one of five answers (`agent`, `ask`, `human`, `stop`, `done`), each with an ID; asking again resumes an interrupted step.<br>• The jar judges each result from files and its own checks, and writes every agent's brief.<br>• Skills become one shared driver; the know-how moved into the agent files, together with the credits for borrowed ideas.<br>• The UI's stage runner uses the same engine in-process.<br>• Escalation and the `/model` fallback now come from the `agent` answer.<br>• Spike item 13 checks long shell calls in the CLI.<br>• Cost: more Java in slices 1a and 1b. |
| R-5 | "All the work now runs in subagents, but the spike doesn't test whether guards fire, or how permission prompts behave, inside one." Suggests two checks of about fifteen minutes each. | **Accepted.** Spike items 14 and 15 test them, with a fallback for each outcome. Further changes:<br>• Human-only commands are run only from the main session or by the developer (DD-5).<br>• The guards learn which agent is running from `guard.json`, not from the CLI.<br>• DD-15 now states which hard-limit layers hold without hooks.<br>• In the UI the question does not arise, because each agent is its session's own agent (DD-19).<br>• The three other spike checks the review lists under R-5 (network reach, the UI's packaging, guards in unrelated repos) will be added with the findings they belong to. |
| R-6 | "The plan file is locked, but three parts of the design need to change it" (DD-7 revise from comments, DD-11 follow-up tasks, DD-4 smaller task). Also, no rule for which branch late changes go on. Suggested: jar commands for add, split and revise, and committing changes on the current phase branch | **Accepted, with one refinement** (DD-20). One revise run covers add, split and revise, because the planner writes the task text in every case. Its details:<br>• The jar opens a revise run only for a recorded reason, then checks the change: done tasks and ticks untouched, every change naming its reason.<br>• The jar logs each revision in `plan.md`.<br>• Edits to `plan.md` outside a revise run stop the loop.<br>• After the plan PR opens, changes are committed at the top of the stack, and each phase PR lists the plan changes. |
| R-7 | "The 'no other traffic' limit may rest on nothing we build": five of the six DD-15 layers are about merging, and the only egress layer, the network, is not ours. The user added: "We should let coding agent download documentation from safe areas like for Java, Microsoft, AWS services, Redis etc." Asked whether to add the framework's own controls | **Accepted.** D-010 says the proxy lets internet traffic through, so the framework must enforce the limit itself.<br>• DD-15 now has separate egress layers: no web tools for agents, documentation only through the jar, network commands refused whatever the host, Maven kept on the mirror (POM check, `mirrorOf *`), the same rules in the UI, no MCP added. The proxy is only an extra layer.<br>• The user's documentation request became D-047 and DD-21: `docs api` from the Maven mirror, and `docs web` from a platform-owned allow list, logged, with no search.<br>• Spike item 16 checks network reach. |
| R-8 | Contract tests: three gaps. Who writes them (an agent judging its own code proves little); what disabling a test switches off (with a validator, one renamed field disables a whole endpoint); and what tests the agreed answer. Suggested: an effective contract patched with each deviation, and skipped tests found from the results, not by searching the source | **Accepted** (DD-22):<br>• A validator judges every request and response against the contract, set up by a new test library, `aisdlc-contract-test`.<br>• An effective contract is built from the pinned file plus a JSON Patch per deviation. Nothing is disabled, and the agreed answer is tested.<br>• Skipped and missing tests are found from the Surefire and Failsafe reports.<br>• **Added by the lead:** contract coverage, so every operation and response code is exercised; testing only the happy path cannot pass.<br>• DD-11, DD-4, DD-16 and DD-18 are updated. Q-038 asks what the teams use today. |
| R-9 | "Setup changes all of the developer's Copilot use, not only this workflow": user-wide guards refuse commits in unrelated repos, platform instructions load in every session, and the default model changes. It also does not say what a guard does without `guard.json`, or whether configuration can remove the hard-limit rules. The user added: "We want to encourage adoption and provide ability to either use partially this framework for certain changes and normal Copilot for other cases." | **Accepted** (DD-23, DD-24).<br>• User-wide, setup changes only the `/aisdlc` commands, auto-update and telemetry.<br>• Instructions are inlined into briefs.<br>• There is no default model and no user-wide URL or permission rules.<br>• Guards are installed per repo by `aisdlc start` and act only during agent steps. Without `guard.json` they allow everything, and their fixed rules are built into the scripts.<br>• The `state-context` and `run-log` hooks are dropped. Skills and agents are not model-invoked.<br>• Partial use: `full`, `understand` and `quick` modes, skipping stages, and tasks done by hand.<br>• Spike item 6 was rewritten to check this. |
