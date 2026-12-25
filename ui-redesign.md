# UI redesign: hand-over for the build

Status: direction approved by the user on 2026-12-14 ("this looks like something developers would accept", "we are on the right direction"). Nothing in `framework/` has been changed for it yet. This file says what to build, where each fact on screen comes from, and what the jar does not record yet.

Mock-ups (29 screens, numbered 0 to 28, sample data): https://claude.ai/artifact/4aJUHnXK9aZKSFxoZt325s

Code references are to the code as it stood on 2026-12-14, before slice 2 was finished, except stage 1's row in section 3, which was corrected after WP50. Slice 2 is finished on `main`, so check each reference again before relying on it. Stage numbers are the engine's: retro is stage 12 and a feature is complete at 13 (`Stages.LAST`, `Stages.COMPLETE`).

How to build it, step by step: [ui-redesign-plan.md](ui-redesign-plan.md).

**Decisions by the user, 2026-12-14:**
1. The slice 2 session finishes and is closed first; the redesign starts on its committed result.
2. New screens are built straight into the new layout, not in the old one first.
3. Stage names: whatever serves developer adoption. Decided: the plain display names of section 2, with the terminal command shown on each stage page; code names, routes and the CLI do not change.

## 1. What the user asked for

- Enterprise grade, Fluent-style look.
- Self-explanatory: a developer who has never seen the tool understands each screen without a manual.
- The UI follows the workflow. The workflow is the navigation.
- Evidence based and auditable: for every stage, what it read, what happened, what it produced, who decided what.
- Explainable AI: every agent output shows why it exists, what it was based on, which agent and model made it, and the brief it was given.
- Easy to use end to end, because adoption depends on it.

## 2. The shell

**Top bar.** Product name, the repo path, a "Needs you: n" counter (waiting approvals, open asks and human actions across the repo's features), the engine status, Settings (holds "Stop the UI").

**Feature header.** Breadcrumb, feature name, mode, one line of description, and five tabs:

| Tab | Replaces | Mock-up |
|---|---|---|
| Workflow | Timeline, Live, Q&A, Progress, Review clarifications, Review plan | 2 to 5, 7 to 9, 14 to 18 |
| Audit trail | New | 6 |
| Documents | New | 10 |
| Pull requests | PR | 11 |
| Usage and cost | Usage | 12 |

**Stage list** (left of the Workflow tab). The 12 stages in four groups, each with a state (done, current, not started), a display name and one line of result. The selected stage and the current stage can differ: a finished stage opens read-only (mock-up 5).

Display names (decided, see above). The CLI names do not change, and each stage page shows its terminal command.

| # | Code name | Display name | Group |
|---|---|---|---|
| 1 | ingest | Gather inputs | Understand |
| 2 | pin | Pin the API contract | Understand |
| 3 | contract | Check design against contract | Understand |
| 4 | grill | Questions | Understand |
| 5 | clarify | Clarifications record | Understand |
| 6 | plan | Plan | Plan |
| 7 | plan-pr | Plan pull request | Plan |
| 8 | build | Build | Build, once per phase |
| 9 | review | Code review | Build, once per phase |
| 10 | phase-pr | Phase pull request | Build, once per phase |
| 11 | finish | Finish and report | Close |
| 12 | retro (slice 2) | Retro | Close |

## 3. The stage page

Every stage page has the same parts, in this order.

| Part | Content | Source today |
|---|---|---|
| Stage header | Number, display name, status, one paragraph on what the stage does, who does it, the model, when it opened, the terminal command | Fixed text per stage; agent and model from the `step` answer; opened time from `history` (section 5, G3) |
| Your turn | The one thing that is waiting for the developer, with one main button | `RunView` status, the open `ask`, `human` or `stop` answer, waiting approvals. The timeline's current box has all of it |
| Work area | Stage-specific (table below) | Existing page models |
| Next | The button that moves on, with what a failing check means | `box.showNext`, `moved.failures()`; warn, never block (DD-8) |
| Stage record | Read as input, What happened, Produced, Check before moving on, Decisions by people, AI use | Section 4 |
| Agent activity | The running agent's steps, Stop agent, link to the full run | `RunActivity`, as the live panel today |

Work area per stage:

| Stage | Work area | Existing code to reuse |
|---|---|---|
| 1 | Documents table with remove, add a file or folder, add a web page, the design's own form, notes list with add and withdraw, "Inputs are complete" | `InputsController` and `inputs/` templates (since WP50): `GET F/inputs`, `POST F/inputs/design`, `/add`, `/url`, `/note`, `/remove`, `/withdraw` |
| 2 | Contract path form; skip with a reason | `TimelineController` `human/pin`, `skip` |
| 3 | Differences table, both sides quoted | `findings.json` |
| 4 | Questions, filtered by answerer; export and import | `QuestionsController`, `questions/` templates |
| 5, 6 | The document in sections with the source of each line, comments, Send back | `ReviewController`, `review/page.html` |
| 7, 10 | Three-step hand-off: pushed by the tool, open and record the number, record the merge | `PrController` |
| 8 | Tasks table, attempts per task, approvals, stop options | `ProgressController`, the timeline's stop block |
| 9 | Findings with proof, what the reviewer read | `reviews/p<n>.json` |
| 11 | Measures | `Measures` in `aisdlc-report` |
| 12 | Why it ran, suggestions with evidence and a copy button, Run again | `RetroController`, `retro/` templates: `GET F/retro`, `POST F/retro/run` |

## 4. Where the evidence comes from

What the jar already keeps, and what each screen can read from it.

| Fact on screen | Kept? | Where |
|---|---|---|
| Time-ordered events of a feature | Yes | `FeatureState.history` (`{at, event, detail}`), in `.aisdlc/local/<feature>.json`. Never trimmed |
| Stage opened and closed | Yes, by replay | `state.advance`, `state.skip`, `feature.complete` events in `Lifecycle` |
| Brief given to each agent run | Yes, kept | `.aisdlc/local/briefs/<16hex>.md`; the `step.issued` event's detail carries the brief path, agent, stage and work id |
| Agent run usage | Yes, UI runs | `.aisdlc/local/usage/<feature>.jsonl` (`UsageLine`): end time, duration, stage, step, work, agent, model, tokens, credits, outcome |
| Build attempts and checks | Yes | `FeatureState` attempts (`n, step, agent, model, result, precheck, ref, summary`) and prechecks (`id, at, treeHash, result, work`) |
| Overrides and skips, with reason | Yes | `overrides[]`, `skipped[]` |
| Answers: text, by, source, time | Latest only | `questions.json`; an answer is overwritten in place |
| Inputs and notes | Yes | `inputs/<name>/manifest.json`, `notes.md`, events `input.added`, `input.removed`, `inputs.done`, `note.added`, `note.withdrawn` |
| Document locks | Yes | `DocumentLocks`: `acceptedBlob` (a git blob id), `lockedAt`, event `documents.locked` |
| Review comments | Yes | `reviews/<doc>.md`, each with its time |
| Review findings with proof | Yes | `reviews/p<n>.json`: `proof{kind, testRun, file, line, against}`, per-finding history |
| Pull requests | Yes | `FeatureState` PR records: prepared, number recorded, merged (`at, commit, by`), outcome, retargets |
| Plan revisions | Yes | `plan.revisions[]`, the revision log in `plan.md` |
| Measures | Computed on demand | `Measures`: lead time split into agent, hand PR, waiting and other; counts |

The fingerprint shown beside a document is the git blob id for a locked document, the manifest's sha256 for an input, and the pinned sha256 for the contract.

## 5. What the jar does not record yet

Each gap names the screens that need it and the quickest way to close it. All of these add records; none changes behaviour.

| # | Gap | Needed by | Quickest option |
|---|---|---|---|
| G1 | Approval decisions are in memory only (`ApprovalsController`, `PermissionPolicy`). Who allowed which command, when and why is lost when the run ends | Audit trail, Build | Append each request and decision to a file of its own, `.aisdlc/local/approvals/<feature>.jsonl`, as usage does. Not `history`: the CLI's approvals cannot be seen by the jar, and the two front ends' histories must stay comparable |
| G2 | `history` entries have no "who" | Audit trail, every stage record | Derive the actor from the event name with a fixed table (developer, tool, agent from `step.issued`). Add a `by` field later |
| G3 | `state.advance` has `from` but no `to` | Stage header, stage list | Replay the events. Or add `to` |
| G4 | An answer replaces the earlier one and leaves no event | Audit trail, Questions record | Record `question.answered` with the id, by and source |
| G5 | Run activity is in memory, capped at 2000 items | "The run, step by step" links | After the run, read Copilot's session `events.jsonl` through the `step.session` event, as the restart path already does. Say on screen when that log is gone |
| G6 | No version of `clarifications.md` or `plan.md` is kept before the lock | Document history, "Compare versions", "What changed" | After each agent run that writes a document, store it with `git hash-object -w` (as the lock does) and record `document.written{doc, blob, step}` |
| G7 | `state rebuild` drops `history` | Audit trail | Show "the record starts at the rebuild on <date>" |
| G8 | Usage lines exist for UI runs only | Usage tab | Keep the separate terminal table, as today |
| G9 | No per-stage one-line result for the stage list ("14 questions, 1 carried open") | Stage list, Features | One small summary function per stage, from the records above |

A unified journal file is not needed: the audit trail is `history` (with G2 and G4) merged with the approvals file (G1), the usage lines and the review comments.

## 6. Where the mock-ups differ from the real data

- The item codes in the clarifications review (DV-01, AS-01) are illustrative. Use the document's own anchors.
- "Why you are asked" on an approval is fixed text: no earlier choice in this run covers the request. That is always the reason (`PermissionPolicy`: the guard refuses some requests, and everything else goes to the developer unless an earlier choice covers it). A waiting request carries no reason of its own. "Why the agent wants it" is `intention`, and is left out when the engine gives none.
- Where a mock-up says it is shortened, the page shows everything.
- All names, times and figures are sample data.

## 7. Rules that still hold

- No JavaScript library, no CDN, no web fonts. System fonts: Segoe UI on the VDI.
- No inline style and no inline script (CSP). The mock-ups use inline styles only because the canvas format needs them: move them to classes in `app.css`.
- Every form works without JavaScript. Human-only buttons are confirmed on the server.
- Text from agents and documents goes out with `th:text` only.
- A failed check warns with its reason and records an override. It never blocks.

## 8. Order of work

The steps, their tests and their risks are in [ui-redesign-plan.md](ui-redesign-plan.md). In short: style sheet, shell, stage pages, stage record, the two new records (G1, G4), audit trail, the three tabs, document versions (G6), slice 2's screens, features list, clean up.

Slice 2's UI packages (WP50, WP58, WP62, WP64, WP66): one already built in the old layout is moved into its stage page; one not built yet is built there from the start (decision 2).

## 9. Fit with the slice 2 build

From the build session's final handover, [handover-slice2-build.md](handover-slice2-build.md), read on 2026-12-15. All six steps are on `main`. It has the routes, model names and markup hooks; this section says where each piece goes.

**Rules the handover adds to section 7:**
- Every human action is refused (HTTP 422) while a step runs. So a stage page shows those actions as unavailable, with the reason, while an agent works. It does not offer a button that will be refused. Approvals and Stop agent stay available.
- A human action posted without its confirmation shows a confirmation page; a refusal shows the page again with its message and the text the developer typed.
- Controllers never write files. The approvals file (G1) is written by a class of the runner, not by `ApprovalsController`.
- The UI run script reads form `action` endings, some data attributes and these classes: `human`, `badge`, `question`, `qtext`, `prompt`, `message`, `failure`, `reason`, `stop`, `approval`, `engine`, `target`. They stay on the elements whatever the new style sheet calls its own classes.
- The script matches many of these as exact strings (`class="human"`, `class="approval panel"`, `<p class="prompt">`). So those elements get wrappers around them, never an extra class. The markup contract in `aisdlc-ui`'s test resources lists them.

**Three places where the design and today's hooks cannot both hold.** The script or the markup changes there, in the same commit:
1. **The stage title.** The script takes the stage number from a heading that starts "Stage N", and completion from a heading that is "Complete". The design's heading is the display name. Put `data-stage` and `data-complete` on `section#current`, beside `data-status`, and have the script read those.
2. **The "Stages" heading.** The script reads the current box up to `<h2>Stages</h2>`. In the design the stage list comes before the box. Mark the end of the box in another way, for example by reading to the end of `section#current`.
3. **The approval banner is not the Needs you counter.** `app.js` hides `#approval-banner` when no approval waits, and the script reads its `hidden` attribute as "no approval waits". The counter also counts questions, reviews and stops, so it must stay visible then. Give the counter its own element, and keep `#approval-banner` with `#approval-link` as a separate part beside or inside it that is about approvals only.

**Where each slice 2 piece goes in the new layout:**

| Piece (slice 2 step) | Place | Mock-up |
|---|---|---|
| Inputs screen (1) | Stage 1's work area. The report of what was added and skipped shows above the documents table | 2 |
| Question tracks and the tech lead (1) | Stage 4: a track filter as plain links, and the tech lead among the answerers | 3 |
| Rounds and their tracks (1) | Stage 4's record, "What happened", from `grill.run.completed` | 3 |
| An input changed after the lock, `input.late` (1) | A question in "Your turn" on the current stage, and a line in the audit trail | none |
| A document edited by hand, `hand-edit` (1) | A "Your turn" with Accept the edit, in the shape of the stopped build | 16 |
| No design document (1) | Stages 2 and 3 show as done, with "no design mapping table" as their one-line result | none |
| Brief sizes, `brief.large` (2) | Usage tab, "Largest brief" per stage; total characters and the count over the limit in the detail view | 12 |
| Knowledge applied, unlisted skills, Waive (3) | Stage 5's document view, its own section at the end | 7 |
| Skills per task, Waive for this task, `check plan` warnings (3) | Stage 6's document view, under each task; the warnings in a card above the plan | 23 |
| Next's warnings after moving on (3) | A notice at the top of the next stage's page | 8 |
| Skills, gaps and waivers per phase (3) | Stage 8, "Team knowledge in this phase" | 4 |
| `Must` findings, Waive this rule (3) | Stage 9, on the finding that cites the rule | 9 |
| The waive confirmation and refusal page (3) | The pattern for every confirmation page | 25 |
| "New knowledge since the clarifications" (3), "dependency map not built" (4) | The stage list, at stages 5 and 1, and a "Notices on this feature" card that explains each | 24 |
| Retro screen, Run again (5) | Stage 12's work area. Its Next completes the feature | 18 |
| Linked-feature line (6) | Features list, under the feature's name | 1 |
| `needs` and Confirm (6) | A "Your turn" on stage 8 | 24 |

Mock-up 24 also shows where a linked feature is in its own repo. `Links.linkedFeatures` already returns each linked feature's state, so no new read is needed.

## 10. State of the mock-ups

All 29 screens were rendered in Edge on 2026-12-15 and corrected. On 2026-12-15 the user approved 22 (error page) and 26 (Settings menu), and then the stage pages (2 to 5, 7 to 9, 14 to 21, 23 to 25), on one condition: every element is wired to something real (section 11). Later the same day they approved the rest: 10 to 13, 27 and 28. All 29 are approved. Mock-ups 26 to 28 (Settings menu, quick change on the start form, aisdlc not set up) close the gaps this section listed before.

The quick-change fields (27) show only when Quick change is chosen. Without JavaScript, and without `:has()`, that works when the three radio inputs are siblings that come before the fields (`#mode-quick:checked ~ .quick-fields`).

## 11. No dummy features: what each control is wired to

The user's rule, 2026-12-15: "we have plumbing functionality to each UI element. Dont want a dummy feature in any screen without reason". All 29 mock-ups were checked against the code at the end of slice 2. What had nothing behind it was removed or reworded.

**The rule for the build.**
- A control is drawn only when its route exists and its action would be accepted now. A link whose target comes in a later step appears in that step, not before.
- A figure or a sentence is drawn only from a stored field or a fixed text. When the field is empty, the line is left out. The page never explains a failure beyond what the check recorded.
- Worth a test: every `href` and form `action` on every page in the preview matches a mapped route, and no `href` is `#` or empty.

`F` is `/r/{repo}/f/{feature}`.

**Wired today** (the route or the data exists at the end of slice 2)

| Control | Wired to |
|---|---|
| Start; the three workflows; quick change's two fields | `POST /r/{repo}/features` |
| Add, Add the page, Read the design in again, Remove, Add note, Withdraw | `POST F/inputs/add`, `/url`, `/design`, `/remove`, `/note`, `/withdraw` |
| Inputs are complete; Pin the contract; Skip with a reason | `POST F/human/input-done`, `F/human/pin`, `F/skip` |
| Record my answer, Accept the recommended answer, Import BA answers; the track filter | `POST F/questions/{id}/answer`, `/accept`, `F/questions/import`; `?track=` |
| For you, For the BA, Answered | Jumps to the page's own sections, which exist today |
| Comment, Send back, Continue to stage n, Complete the feature | `POST F/review/{doc}/comments`, `/send-back`, `F/next` |
| Waive, with its confirmation page | `POST F/knowledge/waive`. The rule's text and owner come from `Catalogue.skill(id)`; `WaivePage` has to carry them |
| Allow once, Allow all ... calls for this run, Deny with a reason | `POST /approvals/{requestId}`; the second button's label is the request's own scope |
| Stop agent, Run the step again, Give up this step, End the terminal's run | `POST F/stop-agent`, `/retry`, `/abandon` (with `adopt`) |
| Split, Mark done by hand, Run the check again | `POST F/human/split` (asks for the reason), `F/progress/tasks/{task}/done-by-hand`, `F/progress/precheck` |
| Confirm it is released | `POST F/human/needs-done` |
| Record the number, Record the merge, Check for merges, Move phase onto main, I changed the target | `POST F/pr/record`, `/merged`, `/status`, `/restack`, `/retargeted` |
| Open in Azure DevOps, Copy the title, Copy the description | The prepared pull request's link and text |
| Run the retro again, Copy the proposed text | `POST F/retro/run`; `app.js`'s copy |
| See every step and its output; Watch the terminal session | `F/live/agents/{key}`; `/r/{repo}/sessions/{id}` |
| Stop the UI; Terminal sessions | `POST /shutdown`; `/r/{repo}/sessions` |

**Needs a new read-only route.** The data is stored already.

| Control | Data | Plan step |
|---|---|---|
| Brief the agent was given; The run, step by step | `briefs/<id>.md` through `step.issued`; Copilot's log through `step.session` | 4, in the plan |
| What it changed, for an attempt | `git diff` from the work's `startCommit` to the attempt's `ref` (a green attempt: its commit) | **Not in the plan yet.** Step 4 |
| Check output; a review finding's Test output | `prechecks/<feature>/<PC-id>.json`, at most 80 relevant lines; the test run's file | **Not in the plan yet.** Step 4: the plan links a check to stage 8's checks, which do not show the output |
| A document's name, other than the two under review (`findings.md`, `questions.md`, `notes.md`, `reports/*`, `reviews/*`, the contract, an input's text) | The files. One read-only page, from a fixed list of documents, never a path from the URL | 7; until then the name is plain text |
| A requirement, question, difference, note or design section | Its place on its stage page or document, by anchor | 3b, where the target page exists |
| Export the measures | `Measures.toJson(feature)`, as a download | **Not in the plan yet.** Step 3b, with stage 11 |
| A pull request's number | `AdoLinks.repoWebUrl` plus `/pullrequest/<n>`. Plain text when the remote is not an Azure DevOps address | 7 |
| How a feature moves | Static page | 10 |

**Needs a record the jar does not keep yet** (section 5)

| Control | Gap | Plan step |
|---|---|---|
| Approvals in the audit trail | G1 | 5 |
| Earlier answers in the audit trail | G4 | 5 |
| Compare versions; What changed between versions; Plan, version 1 | G6 | 8 |

**Premium requests are not shown.** Copilot Business and Enterprise have been billed in AI credits since 2026-06-01; premium requests remain only for individual annual plans bought before that. The Usage tab drops the column and shows AI credits and tokens. `UsageLine.cost` stays in the file, so nothing recorded is lost, and D-069 (record both) still holds.

**Removed from the mock-ups,** so do not build them: a feature's description (nothing stores one except quick mode's line); "Open as plain text"; the usage export; filters on Documents; links on commits and source lines (there is no code view); the developer's name on answers and notes (the records say "developer"); explanations of why an attempt failed; a title on a retro suggestion; "Contract" as a question's evidence (a question cites design sections, differences and notes only); "Allow Maven read-only commands for this run" (no such scope: the request offers all calls of one `aisdlc` command, this exact command, this file or path, or every file or path inside the repo).
