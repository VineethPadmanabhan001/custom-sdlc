# Build journal

What was built, what the lead decided on the user's behalf, and what is still open. Newest entries last. Decisions made while the user was away are marked **for review** here and in `decisions.md`; any of them can be changed.

## For the morning review

*(Updated as the work goes; the full entries are below.)*

- Decisions for review: D-060 (asked for by the user; recorded for completeness), and those listed under each entry below.
- Slice 1a: built; first eval baseline in progress.
- Slice 1b: not started.
- Slice 1c: not started.

## How the work runs

- The lead (Opus) writes each slice's build spec, splits it into work packages, hands them to builder agents (Sonnet, as the kickoff asks), reviews what comes back, runs the full build and commits locally. Nothing is pushed.
- Everything Copilot touches runs outside the project: `C:\aisdlc-eval\` (jars, a copy of the platform, eval workspaces) and `C:\spike\`. Copilot never runs with its working folder inside `d:\Projects\aisdlc`.
- Model runs use the laptop's Copilot licence (Pro, Sonnet 5.5). Each eval run so far cost one premium request.
- No traffic beyond Copilot and Maven; no execution-policy bypass; no change to the user's settings.

## 2026-12-13

### Slice 1a: step engine and wiring (WP5) — commit `faf9773`
- `aisdlc-engine`: the step engine for stages 0–5, start, status, state show/advance/skip, mode, close, plugin render. All commands registered in `Main`; `--help` added to every subcommand. Full build: 604 tests.
- The builder's notes on unclear points, accepted by the lead: the clean-tree check allows the contract folder; `--abandon` only closes the run in 1a (tree restore comes with attempts in 1b); a finished `understand` feature is stored as stage 6; `close` archives the state under `.aisdlc/local/closed/`; `state skip` may name a later stage; abandoned grill rounds do not count against `maxRounds`.

### Answers recorded through a file — commit `9a6da99`
- **Lead's call, for review.** The driver now writes the developer's answer to `docs/aisdlc/<feature>/answer-<id>.txt` with its file tool, and the jar reads and deletes it (`questions answer --text-file`). Reason: on a command line PowerShell expands `$` and the `aisdlc.cmd` shim expands `%...%`, so an answer could be changed before it is recorded. `--text` stays for people typing in a terminal.

### Watching agents (D-060) — commit `9fdd54b`
- The user asked for a way to see what a subagent is doing. Checked on the laptop: the CLI writes a live event log per session, and each subagent's tool calls carry the ID of the call that started it. Design: `aisdlc watch` in a terminal (slice 1a), an agent list with click-through in the UI's live run panel (slice 1c), Maven output to a log file during builds (slice 1b). Fallback: a feed from our own hooks. VDI note C5 added.
- Found while designing it: the `subagentStart` and `subagentStop` hook input carries `transcriptPath`, the session log's full path, so `watch` does not have to guess where Copilot keeps its files.
- WP8 (the `watch` command) is being built.

### First grilling eval
- Run 1: the eval script typed `/aisdlc:grill --batch` in `-p` mode, which the CLI does not treat as a skill (the laptop checks had already shown this). Nothing ran. **Fix (lead's call, for review):** the eval allows model invocation in its own rendered copy of the grill skill and asks the model to run it; the skill body, `drive.md`, the agents, the jar and the guards are unchanged. Commit `fb0647a`.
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
