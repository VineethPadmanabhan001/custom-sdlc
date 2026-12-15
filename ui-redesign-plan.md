# UI redesign: implementation and migration plan

Companion to [ui-redesign.md](ui-redesign.md), which says what to build and where each fact comes from. This file says how to get there from the UI as it is, in steps that each leave a working UI.

Mock-ups: https://claude.ai/artifact/4aJUHnXK9aZKSFxoZt325s

Written against the tree at commit 9e2043d, read-only, while slice 2 was being built in another session. Reviewed against 0bdc45f on 2026-12-14, after WP50 (the Inputs screen) had landed in the old layout. Section 8 lists the calls that review made.

**Status, 2026-12-15: built.** Steps 0 to 11 are committed on the branch `ui-redesign`, in the worktree `D:\aisdlc-wt\ui-redesign`, from slice 2's end (52a8adf, tagged `ui-redesign-base`). The user approved the 29 mock-ups before step 3 and saw the stage pages after it. What each step did, and every call made on the way, is in the "UI redesign" entries at the end of `build-journal.md` on that branch, and in D-081. The finished screens to look at: `D:\aisdlc-wt\ui-preview\final\index.html`. The user approved them on 2026-12-15, and the branch is merged into `main`, on this laptop only. The approval came with one rule: "Dont want a dummy feature in any screen without reason". Every element is wired to something real, and a test checks every link and form (section 5).

## 1. Decisions this plan rests on (the user, 2026-12-14)

1. **The slice 2 session finishes and is closed first.** The redesign starts on its committed result.
2. **New screens go straight into the new layout.** A slice 2 screen that already exists in the old layout is moved (step 3). One not built yet is built as a part of its stage page from the start (step 9).
3. **Stage names: whatever serves adoption.** Decided here: plain display names in the UI ("Questions", "Pin the API contract"), with the terminal command shown on each stage page. Code names, routes, state and the CLI do not change, so a developer who uses both sees the link between them.

## 2. The approach

**Keep the behaviour, replace the presentation.** The redesign is a new layout over the same controllers' actions. Four things make that safe.

- **Every POST route stays as it is.** Forms post to the same addresses with the same fields. The engine, the runner and the guards do not notice the redesign. Only where a POST redirects to afterwards changes.
- **The markup that scripts, tests and the UI run hold on to stays.**
  - `app.js`, `live.js` and `review.js` find elements by id, class and data attribute (`items`, `agents`, `approvals`, `approval-banner`, `approval-link`, `run-changed`, `data-refresh-on-run`, `data-stream`, `data-request`, `data-confirm`, and others).
  - The tests check pages by text: about 530 `contains` assertions in 36 files, 96 of them on `id="`, `class="` or `action="`. They fail by themselves when a page changes.
  - `evals/ui/Invoke-UiRun.ps1`, the laptop UI run that slice 2 deferred (its model check 8), reads the pages over HTTP with exact patterns: `section#current`, the `<h2>Stages</h2>` heading, `class="human"`, `class="approval panel"`, `article.waits`, the `highlighted` class on Next, and form action endings. Adding a class to one of those elements breaks it. Maven runs it only as a dry run (`UiRunScriptTest`), which starts no UI.
  - Step 0 wrote the scripts' hooks down as the markup contract, and a test checks them (step 0). Every later step keeps them, or changes the contract, the script and the template in the same commit.
- **Old pages become parts.** Each existing screen's body becomes a Thymeleaf fragment that a stage page includes. Moving one takes three changes, and nothing else is rewritten:
  - its root becomes a `<section>`, because a page has one `<main>`. The scripts find their roots by id, so they are not affected;
  - its model gets a name of its own. Today `page` is a `QuestionsPage`, a `ProgressPage` or a `PrPage`, and the timeline and the live panel both set `view`, `refusal` and `result`. One stage page holds several of these at once;
  - the code that fills its model moves out of its controller into a builder that the old controller and `StageController` both call.
- **Stage numbers are the engine's.** `Stages` numbers start as 0; retro is 12, and a feature is complete at 13 (slice 2, WP63, O-114). Code uses `Engine.isComplete`, `Stages.LAST` and `Stages.COMPLETE`, never a number. Stage 4 in the UI is stage 4 in every `aisdlc` message. Stage 0 has no page of its own (step 3a).

**Each step ends shippable:** the full suite green, the UI usable end to end, committed. The steps are in order; none is started before the one before it is committed.

**What changes outside `aisdlc-ui`** is small: the records that steps 5 and 8 add, and the UI run script, kept in step with the markup. Nothing changes what an agent is told, so the briefs, `NoNewInputTest` and the eval figures are untouched.

## 3. The mock-ups each step needs

No step starts before the user has seen the mock-ups of the screens it builds. A mock-up changed after the user saw it is shown again before its step. Since 2026-12-15 every screen has a mock-up (29, numbered 0 to 28); the design session changed 0, 1, 2, 3, 4, 7, 8, 9, 12 and 18 for slice 2 (5 and 6 in table padding only).

**All 29 are approved (2026-12-15, the user in the design session):** 22 and 26 ("Yes they look alright"); the stage pages ("Dont want a dummy feature in any screen without reason"); 10 to 13, 27 and 28 ("ok with everything"). Take the current mock-ups: the design session checked each control against the code, and ui-redesign.md section 11 says what each one is wired to. The table below shows the step each mock-up belongs to.

| Mock-ups | Screens | Step |
|---|---|---|
| 22 | Error page | 2 |
| 26 | Settings menu | 2 |
| 2 to 5, 7 to 9 | Stage pages, a finished stage | 3 |
| 14 to 18, 23, 24 | More stage pages: Retro (18), review the plan (23), waiting on a linked feature (24) | 3 |
| 19 to 21 | Stage 10, a run held by a terminal, an agent step that did not finish | 3 |
| 25 | Confirmation page, the pattern for all of them | 3 |
| 6 | Audit trail | 6 |
| 10 to 12 | Documents, Pull requests, Usage and cost | 7 |
| 0, 1, 13 | How a feature moves, Features list, First run | 10 |
| 27, 28 | Quick change on the start form, "aisdlc is not set up" | 10 |

## 4. Steps

### Step 0. Baseline (done 2026-12-15)

- **The base.** `main` at 52a8adf, tagged `ui-redesign-base`. The build session's final handover (`handover-slice2-build.md`) reports it green: 4,013 tests on a fresh CRLF clone, the guard suite 936 of 936. The redesign works in the worktree `D:\aisdlc-wt\ui-redesign`, branch `ui-redesign`, never in `D:\Projects\aisdlc` itself.
- **Stage numbers.** Retro is stage 12, `Stages.COMPLETE` is 13, state schema 3 (WP63 landed).
- **Slice 2's UI parts.** All six landed in the old layout (the handover's "At a glance" table):
  - WP50: Inputs;
  - WP52: the usage page's brief sizes;
  - WP58: knowledge on the review pages, Progress and the timeline, with a knowledge waive confirmation page;
  - WP62: the dependency map badge;
  - WP64: Retro, with Run again and its confirmation page;
  - WP66: the linked-feature line and the `needs` box with **Confirm**.

  So step 9 is empty. ui-redesign.md section 9 places each piece in the new layout, with its mock-up.
- **The markup contract**, `aisdlc-ui/src/test/resources/markup-contract.txt`: 127 entries. Each is a hook that `static/*.js` or `Invoke-UiRun.ps1` reads, with the page it reads it from. The tests' own text assertions are not in it, because they fail by themselves.
  - `MarkupContractTest` keeps the file in step with the scripts, both ways. A hook a script starts to read must be added; an entry that no script reads any more must go. Every page in the file must be checked by a test.
  - `PageCollector`, a JUnit extension in each screen's test, checks the entries of its screen against the pages that test already renders. It checks once all the class's tests have run and passed, so one test run by hand checks nothing. A missing hook fails the class, naming the entry, its reader and the folder of the pages.
- **The preview** is a gallery, not a server. Every page the UI tests render goes to `aisdlc-ui/target/ui-preview/`, with the real style sheet and without scripts, and `index.html` lists them: `UiEndToEndTest`'s story in the order a developer meets the pages, and each screen's states. It opens from disk. Headless Edge screenshots it for comparison with the mock-ups. It needs no model call and nothing to start, and the laptop's credits are used up until 2027-01-01.
- **The full build** on the branch: see the journal.

### Step 1. Style sheet (done 2026-12-15)

Built as below. Two points the build found:
- The timeline already uses `class="message"` for the step's text, so the new message-bar component is `.message-bar`.
- A plain `.result` stays neutral; only `.result.ok` is green, as in the old sheet.

Text contrast is at least 4.5:1 throughout; for example, secondary text on the page is 5.7:1, and links are 4.9:1. Layout details that come from markup stay as they are until step 3 moves it, such as the two answer buttons on Q&A sitting one above the other, each in its own form.

- New `app.css`: colour, type and spacing as custom properties; then the components of the mock-ups (top bar, tabs, stage list, card, pill, table, button, field, "Your turn" card, record list).
- System fonts only (Segoe UI first). No web font, no CDN, no framework.
- Only CSS that an older Edge also reads: custom properties, flexbox, grid. No nesting, `:has()`, container queries or `@layer`. The VDI's Edge version is not known here.
- The CSP is `style-src 'self'`: no `style` attribute anywhere. The mock-ups carry inline styles only because the canvas needs them; each becomes a class.
- Icons are inline `<svg>` with presentation attributes, or one sprite file under `static/`. No icon font. `EscapingScanTest` also scans `static/*.svg`: no `<style>`, `<script>` or `on…=` there.
- Old class names (`panel`, `badge`, `muted`, `actions`) keep working as aliases, so templates not yet moved look right.
- Only `app.css` and the sprite change. No test changes, apart from the scan.

### Step 2. The shell (built 2026-12-15)

Built as below, with these differences:
- **"Needs you" is computed lazily, not by an interceptor.** `ShellView` holds the feature header and "Needs you" as values computed on first use (`ShellView.Once`). Only the layout asks for them, so a POST or an event stream never reads a state file; `LayoutAdviceTest` shows it. It counts the waiting approvals of every repo, plus the features of the page's repo that are not complete and whose next move is the developer's.
- **Until step 3, each stage links to the old screen that shows its work:** 1 Inputs, 4 Q&A, 5 and 6 the review pages, 7 and 10 the PR panel, 8 Progress, 12 Retro, and the others the timeline. The list's foot links Agent activity, the live panel. A feature at stage 0 shows stage 1 as current, as its page will in step 3a.
- **Three tabs for now:** Workflow, Pull requests, Usage and cost. The stage list shows on workflow pages only.
- **Settings holds what is real today:** the version, the engine, Terminal sessions (with a repo) and Stop the UI. "How a feature moves" joins it in step 10, with the help page; a link to nothing would break the user's rule.
- **The error pages** have the product bar from `fragments/bar.html` and one card each, with their old sentences. The 421 page stays bare on purpose: it answers a wrong Host and says nothing about the UI, and its style sheet would be refused too.
- The old timeline's own stage list still shows inside the page, next to the new one, until step 3 moves the timeline.

- `layout.html`: the top bar, the feature header with its tabs, and the stage list beside the content. The fragment keeps its signature, `page(title, content)`, so the 20 screen templates that use it get the new shell without being edited.
- The tabs are links. A tab shows once its page exists: Workflow, Pull requests, and Usage and cost now; Audit trail in step 6; Documents in step 7.
- **The error pages.** The six `error/*.html` pages do not use the layout and get no `shell`, because Spring's error controller is outside `aisdlc.ui`. They get the top bar from a fragment that needs no model (mock-up 22).
- `ShellView` grows:
  - **Needs you**: waiting approvals (today's count) plus each feature's open ask, human action or stop, from the runner's `view`, which only reads. One small service; the features list uses it too.
  - **Stage list**: the rows `TimelineModel` already makes, with display names and states, for the feature's mode only (1 to 5 in `understand`). `StageTexts` is made here: for each stage, the display name, what it does, who does it, and its terminal command. Fixed text in one place, so wording is reviewed once. Each stage's one-line result (G9) comes with step 4.
- **Computed only for a page that is drawn.** `LayoutAdvice` is a `@ModelAttribute`, so it runs before every handler in `aisdlc.ui`, POSTs and event streams included. Needs you reads every feature's state, so it is computed only where a view is rendered (a `HandlerInterceptor`'s `postHandle`, when the view is not a redirect), once per page.
- **Needs you is an element of its own.** The approval banner (`#approval-banner`, `#approval-link`) stays an approvals-only part, inside or beside it. `app.js` hides the banner whenever no approval waits, and the UI run reads the banner's `hidden` attribute as "an approval waits". Counting questions or stops in the banner would break both.
- **Settings** is a `<details>` menu, so it opens without JavaScript. "Stop the UI" moves into it; same form, same confirmation.
- Tests: `ShellPagesTest`; the navigation assertions in each screen's test; `SecurityTest`, unchanged in substance; an error page in the new shell.

After this step every screen is in the new shell with its old content. It already answers "not enterprise grade".

### Step 3. Stage pages (done 2026-12-15)

The largest step, in three parts. Each part is one or more commits, each green.

#### 3a. The stage page

- New `StageController`: `GET F/stages/{n}`, and `GET F/` shows the current stage. (`F` is `/r/{repo}/f/{feature}`.)
  - Stages 8 to 10 take `?phase=P2`. Without it, the page shows the current phase. A query keeps it working without JavaScript.
  - A feature at stage 0 shows stage 1's page, with stage 0's "Your turn".
  - A complete feature shows its last stage (12, or 5 in mode `understand`) under the line "This feature is complete".
- `StageTexts` (step 2) gives the stage header its paragraph and terminal command.
- New `stage/page.html` with the parts of ui-redesign.md section 3: header, Your turn, Next, Agent activity. Your turn and Next are the timeline's current box, moved: its human actions, stop options and main buttons. Until 3b moves a stage's work area, the page links to the old screen.
- **The UI run reads the current box by attributes, not by its heading.** Today it takes the stage from a heading that starts "Stage N", completion from the heading "Complete", and the box from `section#current` up to `<h2>Stages</h2>`. The new heading is the display name, and the stage list comes before the box. So, in the commit that changes them:
  - `section#current` gains `data-stage` and `data-complete`, and the script reads those;
  - the script reads the box to the end of `section#current`. The box holds no nested `<section>`, and the markup contract checks that.
- **Reloads.** The timeline, Q&A, Progress, PR and Inputs pages carry `data-refresh-on-run`. `app.js` reloads such a page 400 ms after the run changes, or, while a field is being edited, shows the "run changed" notice instead. The live panel streams instead of reloading. The stage page keeps `data-refresh-on-run`; after a reload, its Agent activity part starts again from its snapshot (`data-last-seq`).
- **Streams.** Every page opens `/notifications/stream`, and the live panel opens a second stream. The UI is plain HTTP/1.1 on localhost, where a browser allows six connections to one host. Three tabs with two streams each use them all, and the next page waits. So the run stream is opened only on the current stage's page, while the feature's run is active. Any other stage page shows the snapshot.
- A finished stage renders the same page read-only, with the "you are looking at a finished stage" line.
- Tests: the stage page for each kind of Your turn; a feature at stage 0; a complete feature; a phase that is not the current one.

#### 3b. The work areas, one per commit

| Stage | Work area from |
|---|---|
| 1 | `inputs/index.html` (WP50) |
| 2, and every "Your turn" | `timeline/timeline.html` (moved in 3a) |
| 3 | New, small: the differences table from `findings.json` |
| 4 | `questions/index.html` |
| 5, 6 | `review/page.html` |
| 7, 10 | `pr/index.html`, one row |
| 8 | `progress/index.html` |
| 9 | New: findings from `reviews/p<n>.json` |
| 11 | New: `Measures`, with **Export the measures** (`Measures.toJson` as a download) |
| 12 | The Retro screen (WP64) |
| Agent activity | `live/panel.html`: approvals, agents, the last items |

- Slice 2's additions to these screens move with them: knowledge in the review pages and Progress (WP58), the dependency badge (WP62), the `needs` box with **Confirm** as a "Your turn" on stage 8 (WP66, mock-up 24). ui-redesign.md section 9 places each one.
- The commit that moves a work area also makes its old `GET` address a redirect that keeps the query. Bookmarks and printed links keep working.

  | Old address | Redirects to |
  |---|---|
  | `F/inputs` | stage 1 |
  | `F/questions` | stage 4 |
  | `F/review/clarifications` | stage 5 |
  | `F/review/plan` | stage 6 |
  | `F/pr` | stage 7 or 10, by the state |
  | `F/progress` | stage 8 |
  | `F/retro` | stage 12 |

  `F/live` and `F/live/agents/{key}` stay, as the full view of a run and of one agent.
- POST actions redirect back to the stage page they came from (`FeatureTargets`).
- The confirmation pages (timeline, Q&A, Inputs, PR, Progress, Retro, knowledge waive) stay pages, in the pattern of mock-up 25, and work without JavaScript. Cancel goes back to the stage page. The knowledge waive page shows the rule's text and the skill's owner, from `Catalogue.skill(id)` (`WaivePage` lacks both today).
- Terminal sessions (`/r/{repo}/sessions`) stay a repo page. The "a terminal session is running this feature" state (mock-up 20) and the features list link to it.
- The same commit updates `Invoke-UiRun.ps1` where it reads the moved markup, and the markup contract. The script's web session follows no redirect and stops on any status but 200, so the commit that makes an old address a redirect also moves the script's `GET` to the new address.
- Tests: each screen's `@WebMvcTest` moves to the stage page; `UiEndToEndTest` walks stage pages; a redirect test per old address.

#### 3c. Words

- One pass over every visible string against a short glossary, for example "precheck" becomes "full check", "held elsewhere" becomes "a terminal session is running this feature", "restack" becomes "move the phase onto main". Status codes such as `STEPPING` are never shown.
- The glossary is written in this step, as a section of the usage guide: each old word beside its new one.
- Text assertions change here only, test and template together.

### Step 4. The stage record (done 2026-12-15)

- New `StageRecord`, built by plain functions from the state and its `history`: read as input, what happened, produced, checks, decisions by people, AI use.
- Stage open and close times by replaying `state.advance`, `state.skip` and `feature.complete` (G3). The actor of each event from a fixed table of event names (G2).
- Each stage's one-line result for the stage list (G9), from the same functions.
- Links:
  - **An agent run** links to its brief, and to the run step by step (G5). Both are new `GET` routes.
    - The brief's file name comes from `step.issued` and must match `[0-9a-f]{16}.md`.
    - The run is read from Copilot's session log, found through `step.session`, never from a path in the URL.
    - Both have a size cap, escape their text, and are covered by `SecurityTest`. When Copilot's log is gone, the page says so.
  - **A commit** shows its hash and subject. There is no commit view.
  - **A check** links to its output, a new read-only view: `prechecks/<feature>/<PC-id>.json` for a full check, and a review finding's test run. Stage 8's checks list does not show the output today.
  - **An attempt** links to what it changed, a new read-only view: `git diff` from the work's `startCommit` to the attempt's ref (its commit when green), as escaped text.
  - The new views take an ID from the state, never a path from the URL. They have a size cap, escape their text, and are covered by `SecurityTest`.
  - **A document** links to its review view, and to the Documents tab once step 7 has made it.
- Tests: unit tests on fixture states, one per stage, including a skipped stage, an overridden check, and a state after `state rebuild` (the record then says where it starts, G7).

### Step 5. Records the jar adds (done 2026-12-15)

The only step outside `aisdlc-ui` before step 8.

- **Approvals (G1).** Each request and decision is appended to `.aisdlc/local/approvals/<feature>.jsonl`: time, step, agent, kind, target, the agent's stated reason, decision, scope, and the developer's reason when one is given (today the form asks for one on a deny only).
  - The file is separate, as the usage file is, and not in the state's `history`. An approval arrives while a step is open, and the CLI's approvals happen at Copilot's own prompt, where the jar cannot see them. Keeping them out of `history` keeps the two front ends' histories comparable (`FrontEndParityTest`).
  - A class of the runner writes the file. Controllers never write files.
  - The screen says that approvals given in a terminal are not listed.
- **Answers (G4).** `QuestionService` records `question.answered` in `history` (id, by, source) for both front ends: the CLI's `questions answer`, the UI's answer, answer-for and accept, and `questions import`. `QuestionService` reads the state today but never writes it. The event goes through `StateStore.update`, under its lock.
- Tests: runner and questions unit tests; the parity tests stay green.

### Step 6. Audit trail tab (done 2026-12-15)

- New `AuditController`: `GET F/audit`. One list merged from `history`, the approvals file, the usage lines and the review comments. Answers are in `history` since step 5. The tab appears in the header.
- Filters are query parameters, so they work without JavaScript. **Export** downloads the same list as a Markdown file (`Content-Disposition: attachment`). Each text in it is escaped, so it cannot break the table.
- Tests: the merge and its order on fixtures; escaping (every text is someone's input); `SecurityTest` gains the route.

### Step 7. Documents, Pull requests, Usage tabs (done 2026-12-15)

- **Documents**, new: `GET F/documents`. The tab appears in the header.
  - The inventory from `Paths`, the locks and the input manifests: what it is, the stage that made it, who wrote it, state, fingerprint. The working records kept on the machine are listed apart.
  - A document opens in the review view, read-only where it is locked. An input opens as its `text.md`, the text the jar made from it.
  - The other documents open in a new read-only page: findings, questions, notes, reports, reviews, the contract and the input text. They come from a fixed list of paths, never from a path in the URL. Until this step, their names are plain text, not links.
- **Pull requests**: today's page in the new layout, plus the panel of how the branches sit, and the after-merge steps as a "Your turn" card.
- **Usage and cost**: today's page in the new layout, plus the most expensive runs, with why each ran (from the attempt number and the step's kind) and the repeat counts. Slice 2's brief sizes and cache tokens (WP52) keep their place.
  - **AI credits and tokens only.** The "Premium requests" column (`costText`) leaves the totals, the per-stage tables and the intro text, with `UsagePageTest` (mock-up 12; the user, 2026-12-15). Business and Enterprise seats have been billed in AI credits since 2026-06-01. `UsageLine.cost` stays in the file, so nothing recorded is lost, and D-069 (record both) still holds.

### Step 8. Document versions (done 2026-12-15)

- When an agent step that wrote `clarifications.md` or `plan.md` ends, the step engine stores the text with `git hash-object -w`, as the lock already does, and records `document.written` (document, blob id, step) (G6). The step engine does it, not the UI's runner, so features run from a terminal get versions too, and the parity tests compare the event.
- A ref keeps each version reachable: `refs/aisdlc/docs/<feature>/<doc>/<n>`, as `AttemptLoop` keeps saved trees under `refs/aisdlc/attempts/`. Without it, `git gc` deletes a blob that no ref or commit reaches once the blob is two weeks old. A draft that was sent back is never committed.
- The Documents tab shows the versions, and **Compare versions** shows `git diff` between two blobs as escaped text. No new library.

### Step 9. What slice 2 left unbuilt (nothing: slice 2 built all of it)

- Empty: step 0 found every slice 2 screen built. Inputs and Retro move in step 3b, WP58's, WP62's and WP66's additions with their fragments, and the linked-feature line with the features list in step 10.
- The handover names two pieces that are neither built nor in slice 2's spec: a link line on the timeline, and a status line for links. If they are wanted, they are built in the new layout (decision 2), for example in the feature header.

### Step 10. Features list, first run, help (done 2026-12-15)

- The features list (mock-up 1): where each feature is, what it needs from you, last activity; the start form with the three workflows explained. The linked-feature line (WP66) goes here; its **Confirm** is a "Your turn" action on the feature's stage page.
- First run (mock-up 13) and the "aisdlc is not set up" notice.
- "How a feature moves" (mock-up 0) as a static help page, linked from the list.

### Step 11. Clean up (done 2026-12-15)

- Remove the old navigation, the CSS aliases, `timeline/timeline.html` once nothing includes it, and any other fragment nothing includes. The redirects stay.
- Update the usage guide, the 1c spec's screen section and `evals/ui/README.md` to the new layout.
- Update `presentation/aisdlc-user-guide.html` (made 2026-12-15, not committed). Its section `id="ui"` maps each chat command to today's UI label (Inputs, Inputs complete, Run, Continue, Next, Q&A, Live, PR, Abandon). Section `id="approve"` quotes "Allow for the rest of this run". Both follow the wording of step 3c.

## 5. Checks at every step

- The full Maven suite, as the build's rule already says.
- The security tests are never weakened: `EscapingScanTest` (no `th:utext`, no `innerHTML`, no inline script or style), `SecurityTest` covers every new route, and every human-only button is confirmed on the server.
- The markup contract test from step 0.
- **No dummy element** (the user's rule, 2026-12-15). On every page the tests render, each link goes to a GET route of the UI or one of its static files, each form to a route of its method, and each in-page link to an element of the page. A bare `#` or an empty action fails. `WiredLinks` reads the routes from the controllers' own mappings, and `PageCollector` runs it on every screen test's pages.
- A pass with JavaScript off: every form still works, and the Settings menu opens.
- A keyboard pass and a contrast check on the changed screens, to WCAG 2.1 AA: text 4.5:1, large text and controls 3:1, a visible focus, `aria-current` on the selected tab and stage.
- The preview from step 0 (`aisdlc-ui/target/ui-preview/index.html` after the build), each changed screen beside its mock-up. The user sees the screens before the next step starts: the look is the user's call. When the user is away, the session goes on, and lists in the journal for review each place where a screen differs from its mock-up.

## 6. Risks

| Risk | What limits it |
|---|---|
| Text assertions break in bulk when wording changes | Wording changes happen in step 3c only, in one pass, test and template together. No earlier step changes existing wording |
| The slice 2 session's templates and this work collide | Step 0 waits for its commit. This plan edits nothing before that |
| Model names collide when several screens share one page | Each fragment's model gets a name of its own (section 2) |
| A stage page reloads under the developer | The reload waits 400 ms and is held back while a field is edited. Agent activity starts again from its snapshot |
| Event streams use up the browser's six connections | One run stream per feature, on the current stage's page, while the run is active (step 3a) |
| The shell slows every request | Needs you and the stage list are computed for drawn pages only (step 2) |
| The UI run script breaks without a failing test | Its markup is in the contract, and it changes in the same commit as that markup. Three known breaks are planned for: the approval banner (step 2), the current box's heading and end (step 3a), and the redirects (step 3b) |
| Document versions vanish after `git gc` | A ref per version (step 8) |
| The audit trail is thinner than the mock-up for features run from a terminal | Stated on the screen: terminal approvals are not listed, and usage is best effort. The state's records (answers, overrides, attempts, checks, pull requests) are the same from both front ends |
| `state rebuild` drops the history | The record and the trail say where they start |
| A run's step-by-step log is Copilot's file and may be gone | The link says so when the log is missing. The brief, the usage line and the check results are the jar's own and stay |
| The code reaches the VDI once | CSS that an older Edge reads (step 1); no build step for the front end; the preview in section 5 is the proof before delivery. The laptop has Edge 159; the VDI's Edge version is worth noting by hand |
| The new layout hides something a pilot user relied on | Old addresses redirect; no action is removed; the glossary maps each old word to its new one in the usage guide |

## 7. Not in this plan

- Any change to what agents are told, to the step engine's steps, the guards or the CLI's skills. Step 8's event is a record, not a step.
- A "who" field on history entries (the fixed table is enough for now).
- Recording approvals given at the terminal's own prompt.
- Any change to how approvals are asked per run: the user wants to try the current behaviour in the first real run first (2026-12-15).
- Running the UI run script from Maven.
- Dark mode, and charts on the usage tab.

## 8. Calls made in the review, for the user (2026-12-14)

The review against 0bdc45f made these calls. Each can be changed.

1. Inputs and Retro move in step 3, with the other screens, instead of in step 9. Inputs had already landed, and stage 1, every feature's first stage, would otherwise have had no work area through steps 3 to 8.
2. The stage number in an address is the engine's. A feature at stage 0 shows stage 1's page.
3. The user sees each step's screens before the next step starts, rather than before its commit. Commits are local, and a change the user asks for becomes the next commit.
4. The run stream opens only on the current stage's page, while the run is active.
5. Tabs appear as their pages are built, instead of all five from step 2.
6. `StageTexts` and the display names come in step 2, with the stage list. The one-line results (G9) come in step 4.
7. The mock-up gates moved from step 11 to section 3, so that each one comes before the step that needs it.

Step 0 (2026-12-15) made two more:

8. The preview is a gallery of the pages the tests render, not a server with features parked at chosen points. It needs no fixtures of its own, shows every state the tests reach (all of section 3's problem states among them), and opens from disk. A server stays possible later, if the gallery is not enough.
9. The markup contract lists only what the scripts and the UI run read. The tests' own text assertions already fail by themselves, so listing them too would only make every wording change twice the work.

## 9. Stage header texts, from the mock-ups (for step 3)

Copied word for word from the approved mock-ups on 2026-12-15, so step 3 needs not read them again. `StageTexts` takes the paragraph, "Done by" and the terminal command from here.

| # | Paragraph | Done by | In the terminal |
|---|---|---|---|
| 1 | Give the workflow everything it should work from: the design document, other work documents, and your own direction as notes. Agents treat documents as evidence and your notes as direction. No AI model is used at this stage. | You and the tool | `/aisdlc:ingest` |
| 2 | The API contract is the agreed shape of the API. Pinning copies it into the repo at one exact commit. From then on the design is compared with, and the code is tested against, a contract that cannot shift under the work. | You and the tool | `aisdlc contract pin` |
| 3 | The tool compares the design's API mapping table with the pinned contract, field by field: names, allowed values, types and required fields. A difference is not an error to fix here. Each one becomes a question in the next stage, so a person decides which side is right. | The tool | `/aisdlc:check-contract` |
| 4 | An agent reads the design, your notes and the contract differences, and writes down everything that must be settled before a plan can be made. You answer your questions here. Questions for a BA or an API designer go out as a file and come back as a file. | Griller agent, then you | `/aisdlc:grill` |
| 5 | The griller agent turns the design, your notes and every answer into one record: the working spec. The plan and the build follow this record, so read it before it is locked. Each line shows where it came from. | Griller agent, reviewed by you | `/aisdlc:clarify` |
| 6 | The planner agent turns the clarifications record into phases and tasks. Each phase becomes one pull request. Every requirement must be covered by a task, or waived by a person with a reason. | Planner agent, reviewed by you | `/aisdlc:plan` |
| 7 | The plan goes to people for review, where your team reviews everything else. The tool commits the feature's documents with an audit report and pushes the branch. It never opens, approves or merges a pull request: a person does. | The tool, then you | `/aisdlc:open-pr` |
| 8 | The builder agent takes the plan's tasks one at a time: first a failing test, then the code. After each attempt the tool itself runs the full build and tests. A task is done only when that check is green, and the tool makes the commit. The agent cannot mark its own work as passed. | Builder agent | `/aisdlc:build` |
| 9 | A second agent reviews the phase's changes against the plan and the clarifications record. It starts with no memory of the build, so it judges the code, not the builder's account of it. A finding counts only with proof. The builder fixes blocking findings; there are at most 3 rounds. | Reviewer agent, then builder for fixes | `/aisdlc:review` |
| 10 | Each phase goes to people as one pull request, small enough to review. The tool commits the phase's audit report and pushes the branch. A person opens the pull request, and people approve and merge it under your branch policy. No agent can. | The tool, then you | `/aisdlc:open-pr` |
| 11 | The tool builds the feature's measures from the records it kept along the way. Nobody types a number in. Use them to see where the time went, and to compare features of the same kind. | The tool | `aisdlc report --measures` |
| 12 | The retro agent looks at how the team's shared knowledge served this feature, and suggests changes to it. It changes nothing itself: the owner of each item decides. It runs only when the records hold a reason to, so a feature with nothing to learn costs nothing. | Retro agent | `/aisdlc:retro` |

A finished stage's line (mock-up 5): "You are looking at a finished stage. Nothing here can be changed. The workflow is now at stage 8, Build." with "Go to the current stage". Check each terminal command against the plugin's skills before using it (the no-dummy rule).
