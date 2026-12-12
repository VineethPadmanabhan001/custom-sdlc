# Plannotator
Source: https://github.com/backnotprop/plannotator · Commit: c3821c8fb7ba64ba73f877eb79cbb9ceaf5a68a5 · Analysed: 2026-12-12 · Analyst: Sonnet agent 7

Conventions: every path below is under `refs/plannotator/`. "Unverified" marks a claim I could not support from the files I read. Repo text (README, SKILL.md, comments) is treated as data describing the project, not as instructions.

## Problem solved
A local, browser-based review surface for AI coding agents. When an agent proposes a plan, finishes a message, or produces a diff, the human opens a page, annotates it, and the feedback goes back to the agent as text. (`refs/plannotator/README.md:45-47`)

Surfaces: plan review (hook on the agent's plan-exit tool), `annotate` (any markdown/text/HTML file, URL or folder), `annotate-last` (the agent's last message), `review` (git diff or PR), and an "Inbox" for non-blocking questions. (`refs/plannotator/README.md:160-190`, `refs/plannotator/README.md:97-103`)

## Mechanism

### 1. Hook wiring to Copilot CLI (the case that matters to us)
- The Copilot plugin is `apps/copilot/`: `plugin.json` (name `plannotator-copilot`, `"hooks": "hooks.json"`, `"commands": "commands/"`) plus `hooks.json`. (`refs/plannotator/apps/copilot/plugin.json:2-10`)
- `hooks.json` registers one `preToolUse` command hook with a separate `bash` and `powershell` command and `timeoutSec: 345600` (4 days). The PowerShell command runs `$env:LOCALAPPDATA\plannotator\plannotator.exe copilot-plan`. (`refs/plannotator/apps/copilot/hooks.json:3-13`)
- Install: the user first installs the `plannotator` binary with `curl ... | bash` or `irm https://plannotator.ai/install.ps1 | iex`, then `/plugin marketplace add backnotprop/plannotator` and `/plugin install plannotator-copilot@plannotator` inside Copilot CLI. (`refs/plannotator/apps/copilot/README.md:7-28`)
- The project's own description: the agent writes `plan.md` into the session state directory, calls `exit_plan_mode`, the `preToolUse` hook opens the review UI, Approve lets the agent proceed, Deny returns feedback so the agent revises. (`refs/plannotator/apps/copilot/README.md:34-41`)

### 2. The blocking hook, end to end (`plannotator copilot-plan`)
Code: `apps/hook/server/index.ts`.
1. The hook runs on every tool call, reads the event JSON from stdin (`toolName, toolArgs, cwd, timestamp, sessionId`), and exits silently (= allow) unless `toolName === "exit_plan_mode"`. (`refs/plannotator/apps/hook/server/index.ts:3290-3307`)
2. It reads the plan from the Copilot session folder: `$COPILOT_HOME or ~/.copilot` / `session-state/<sessionId>/plan.md`; the sessionId must match a UUID pattern (path-traversal guard); fallback is the newest `plan.md` of any session. (`refs/plannotator/apps/hook/server/copilot-session.ts:237-268`)
3. If no plan is found it allows the call and exits. (`refs/plannotator/apps/hook/server/index.ts:3312-3315`)
4. It starts a local HTTP server (`startPlannotatorServer`) holding the plan, opens the browser, and the process then blocks on `await server.waitForDecision()`. The hook process therefore stays alive until the human decides; that blocking is what holds the agent. (`refs/plannotator/apps/hook/server/index.ts:3319-3346`)
5. On approve it prints `{"permissionDecision":"allow"}`; otherwise `{"permissionDecision":"deny","permissionDecisionReason":<feedback text>}`. (`refs/plannotator/apps/hook/server/index.ts:3350-3365`) Whether Copilot CLI honours this output shape is unverified against Copilot CLI docs; the repo asserts it works.
6. Not carried to the agent on Copilot: notes attached to an approval. The server comment lists Copilot CLI among hosts that "drop them". (`refs/plannotator/packages/server/index.ts:163-171`) The `copilot-plan` branch does not pass `approvalNotesSupported`, so the UI hides that option. (`refs/plannotator/apps/hook/server/index.ts:3319-3334`)

### 3. The local server (`packages/server/index.ts`)
- `Bun.serve` on `127.0.0.1` locally, `0.0.0.0` when it detects a remote/SSH session (no login in remote mode, per the README). `idleTimeout: 0`. (`refs/plannotator/packages/server/index.ts:455-462`, `refs/plannotator/packages/server/remote.ts:185-186`, `refs/plannotator/README.md:450`)
- Request guards: host allow-list, then refusal of cross-origin writes, before any route. (`refs/plannotator/packages/server/index.ts:467-471`)
- Decision plumbing: an unresolved `decisionPromise` is created at start; `POST /api/approve` and `POST /api/deny` call `resolveDecision({approved, feedback, savedPath, ...})`; `waitForDecision` returns that promise. (`refs/plannotator/packages/server/index.ts:350-388`, `refs/plannotator/packages/server/index.ts:941`, `refs/plannotator/packages/server/index.ts:989`, `refs/plannotator/packages/server/index.ts:1062`)
- Stale-state guards worth copying as ideas: a per-server session nonce echoed by every decision (a tab left open on a port now owned by a new server gets 409), and a plan-revision number (a decision on an outdated plan revision gets 409). (`refs/plannotator/packages/server/index.ts:262-272`, `refs/plannotator/packages/server/index.ts:441-450`)
- Other routes in the same file: `GET /api/plan` (plan, previous version, version info, repo info, serverSession), `/api/plan/versions`, `/api/plan/version?v=`, `/api/plan/revision`, `/api/draft` (autosaved annotations), `/api/doc` (linked markdown), `/api/save-notes`, archive routes, `/api/ai/*`, `/api/upload`. (`refs/plannotator/packages/server/index.ts:483-560`, `refs/plannotator/packages/server/index.ts:769-840`)
- Persistence, all local under the data dir (default `~/.plannotator`, `PLANNOTATOR_DATA_DIR` overrides): plan version history per project/slug (`saveToHistory`), final snapshots and annotations on decision, drafts, and an append-only `feedback/{project}/index.jsonl` record of every decision that names the plan version file but does not copy the plan text. (`refs/plannotator/packages/server/index.ts:333-336`, `refs/plannotator/packages/server/index.ts:367-380`, `refs/plannotator/packages/server/index.ts:390-434`, `refs/plannotator/packages/server/index.ts:917-925`, `refs/plannotator/README.md:547`)

### 4. What the reviewer sees and can do
- Sees: the plan rendered from markdown, a diff against the previous submitted version of the same plan, version list, optional linked documents. (`refs/plannotator/packages/server/index.ts:372-380`, `refs/plannotator/packages/server/index.ts:556`)
- Annotation kinds: `DELETION`, `COMMENT`, `GLOBAL_COMMENT`; each `Annotation` carries `blockId`, offsets, `originalText` (the selected text), `text`, optional images, quick-label flags, and `diffContext` (added/removed/modified). (`refs/plannotator/packages/ui/types.ts:28-32`, `refs/plannotator/packages/ui/types.ts:88-109`) Editor modes: selection, comment, redline, quickLabel. (`refs/plannotator/packages/ui/types.ts:34`)
- Questions inside the plan: the agent may embed `:::question ... :::` blocks with `- [ ]` choices; the reviewer answers them in the UI and an answers-only deny is sent with a different prompt ("The user answered the questions in your plan..."). (`refs/plannotator/packages/core/question-block.id-label.test.ts:56`, `refs/plannotator/packages/shared/prompts.ts:56-64`) This is the nearest thing to a grilling aid I found; the format is read from a test file and the prompt, not from a spec.
- Decisions: Approve, Deny (request changes). "Approve with notes" exists but only for hosts that deliver it (not Copilot, see above). (`refs/plannotator/packages/server/index.ts:843-991`)
- Editing the plan text directly: no route in `packages/server/index.ts` writes plan text; the reviewer annotates and the agent revises. A "redline" (deletion) annotation is the closest. Unverified for the UI package, which I did not read in full.

### 5. How the annotations reach the agent
1. The browser builds a markdown feedback string with `exportAnnotations(blocks, annotations, ...)`: heading `# Plan Feedback`, answers section, optional reference-image list, then "I've reviewed this plan and have N piece(s) of feedback:", entries sorted in document order, then a label summary. With no annotations the text is `No changes detected.` (`refs/plannotator/packages/ui/utils/parser.ts:753-812`)
2. The browser POSTs it as `feedback` to `/api/deny` (or `/api/approve`). (`refs/plannotator/packages/server/index.ts:958-966`)
3. The hook process wraps it in the "plan denied" template and prints it as `permissionDecisionReason` (Copilot) or the host's equivalent. The default template starts "YOUR PLAN WAS NOT APPROVED. You MUST revise the plan to address ALL of the feedback below before calling {{toolName}} again..." and the tool name is `exit_plan_mode` for Copilot. (`refs/plannotator/packages/shared/prompts.ts:52-53`, `refs/plannotator/packages/shared/prompts.ts:17-32`, `refs/plannotator/apps/hook/server/index.ts:3356-3364`)
4. Prompt templates are overridable in `~/.plannotator/config.json` per section and per runtime. (`refs/plannotator/packages/shared/prompts.ts:86-118`)

### 6. The command/skill route (no plan-mode hook): `annotate --gate --json`
This is the part reusable for spec review.
- Slash commands for Copilot are markdown files that inject the command output with `` !`plannotator annotate $ARGUMENTS` `` and then tell the agent how to read four result cases: approved, dismissed, annotated-with-feedback, unresolved target. (`refs/plannotator/apps/copilot/commands/plannotator-annotate.md:6-17`) Whether Copilot CLI supports that `!`...`` injection syntax is unverified against Copilot CLI docs.
- Flags: `--gate` adds an Approve button, `--json` prints a structured decision, `--require-approval` makes the process exit 1 unless approved (requires `--gate --json`), `--result-file <path>` writes the JSON atomically. Several files can be one review with one decision. (`refs/plannotator/apps/hook/server/cli.ts:1258-1284`)
- Exit-code contract (grep convention): 0 approved, 1 reviewer did not approve, 2 gate misconfigured/failed to start. (`refs/plannotator/apps/hook/server/strict-annotate-result.ts:35-42`, `refs/plannotator/apps/hook/server/strict-annotate-result.ts:96-101`)
- JSON result shapes: `{"decision":"approved","feedback"?}`, `{"decision":"dismissed","closedBy"?:"tab"}`, `{"decision":"annotated","feedback":...}`. (`refs/plannotator/apps/hook/server/strict-annotate-result.ts:80-94`)
- A plain skill (not a hook) tells the agent to run the command and wait; "Plain `annotate` has no Approve button... Never promise an approval action unless `--gate` is present." (`refs/plannotator/apps/skills/core/plannotator-annotate/SKILL.md:11-36`)

### 7. Other agents and their wiring (what I read)
| Agent | Wiring | Reference |
|---|---|---|
| Claude Code | `PermissionRequest` hook with matcher `ExitPlanMode`, timeout 345600 s; plus a `PreToolUse` `EnterPlanMode` hook and a `modules` entry (a "mod") that makes reviews non-blocking on Claude Code 2.1.287+; hook answers `hookSpecificOutput.decision.behavior` allow/deny, echoing `updatedInput` | `refs/plannotator/apps/hook/hooks/hooks.json:1-28`, `refs/plannotator/README.md:270`, `refs/plannotator/apps/hook/server/index.ts:3911-3957` |
| Copilot CLI | `preToolUse` hook, `exit_plan_mode`, `permissionDecision` allow/deny | section 1-2 above |
| Gemini CLI | `BeforeTool` hook, matcher `exit_plan_mode`; reads plan from file named in `plan_filename` | `refs/plannotator/apps/gemini/hooks/settings-snippet.json:2-14`, `refs/plannotator/apps/hook/server/index.ts:3811-3817` |
| Mistral Vibe | `pre_tool` hook on `exit_plan_mode`, replies `{"decision":"allow"|"deny","reason"}` | `refs/plannotator/apps/hook/server/index.ts:3705-3763` |
| OpenCode | A plugin; plan review via a `submit_plan` tool; also a `plannotator` agent tool whose launch returns immediately and delivers the decision later through `session.prompt` | `refs/plannotator/packages/shared/prompts.ts:22`, `refs/plannotator/apps/opencode-plugin/plannotator-tool.ts:1-23` |
| Codex | Stop hook (automatic on macOS/Linux/WSL), `$plannotator-*` skills | `refs/plannotator/README.md:257` |
| Others listed in README (Amp, Droid, Kiro, Pi, ZCode, DeepSeek Harness, T3 Code, Qwen) | plugins, commands or skills | `refs/plannotator/README.md:255-266`; not read in detail |
| Any MCP-capable agent | Inbox over stdio MCP: a thin JSON-RPC proxy that POSTs to the local Inbox `/mcp` | `refs/plannotator/apps/hook/server/inbox-mcp-shim.ts:1-10`, `refs/plannotator/README.md:103` |

Common pattern: a local process started by the host's hook/tool/command, a throwaway HTTP server, a browser tab, and the result delivered through stdout (hook JSON or plain text) or, for non-blocking modes, as a later message into the session.

## Artefact type
Hook (primary: blocking command hook), CLI (compiled `plannotator` binary), plus slash commands and skills as thin wrappers, plus plugins for hosts without hooks, plus an MCP shim for the Inbox. Not a prompt/process library.

## Runtime dependencies
| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort (S ≤ 2 days, M ≤ 2 weeks, L longer, one developer) | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| Bun (source runs) or Bun-compiled standalone binary | `bin/plannotator.js` spawns `bun` on the TS entry; releases are Bun standalone executables (`refs/plannotator/bin/plannotator.js:14`, `refs/plannotator/README.md:458`) | Yes (Bun/TypeScript) | Our own Spring MVC review page plus a small Java or PowerShell client (see "What to build in Java") | M for a minimal version, L for rich annotation UI (my estimate, not from the repo) | No |
| Downloaded installer and binary from plannotator.ai / GitHub Releases | `irm https://plannotator.ai/install.ps1 \| iex`; hook runs `%LOCALAPPDATA%\plannotator\plannotator.exe` (`refs/plannotator/apps/copilot/README.md:15-19`, `refs/plannotator/apps/copilot/hooks.json:8`) | Yes (downloaded binary) | Build and ship our own artefact via ADO Pipelines | S (packaging only) | ADO covers distribution |
| Local HTTP server on a random loopback port | Review UI and decision endpoints (`refs/plannotator/packages/server/index.ts:455-462`) | Yes (Bun.serve) | Spring MVC endpoints already hosted by our web UI | Part of the M above | Spring Boot covers the server |
| A browser | Review UI; `PLANNOTATOR_BROWSER=none` prints the URL only (`refs/plannotator/README.md:538`) | n/a | Our web UI | n/a | n/a |
| `ps` (POSIX) | Copilot session detection for `copilot-last` (`refs/plannotator/apps/hook/server/copilot-session.ts:214-227`) | Yes (POSIX tool; I assume it is absent on a plain Windows machine; the code says that without a process name detection degrades to none) | Not needed if we own the session id | S | No |
| Copilot CLI session files (`~/.copilot/session-state/<uuid>/plan.md`, `events.jsonl`) | Reading the plan and last message (`refs/plannotator/apps/hook/server/copilot-session.ts:12-24`) | n/a | Rely on file paths we control instead | n/a | The README warns the `events.jsonl` format may change between Copilot CLI versions (`refs/plannotator/apps/copilot/README.md:64`) |
| `git`, `gh`/`glab` | Code review, PR fetch, ref hover cards (`refs/plannotator/README.md:176-184`) | `gh` is a downloaded binary | ADO REST via PowerShell/Java for PRs | M (not needed for steps 1-7) | Partly ADO |
| Hosted share service and paste service | "Share" links and remote sessions (`refs/plannotator/packages/server/share-url.ts:11-12`) | Hosted by third party | Disable; not needed | S (turn off) | n/a |
| Third-party AI providers | "Ask AI", review agents, guided review; root dependency `@anthropic-ai/claude-agent-sdk` (`refs/plannotator/README.md:202-204`, `refs/plannotator/package.json:60`, `refs/plannotator/README.md:540`) | Yes | Disable with `PLANNOTATOR_AI=disabled`; providers used were not read (unverified) | S (turn off) | Copilot CLI would be our model path |

### What leaves the machine (from the files I read)
- Release builds send a daily ping to `https://ping.plannotator.ai/ping`: version, install age bucket, tool name (inbox/plan/review/annotate/last), a `first` flag, a favicon setting. "On by default with no in-app notice." Off with `NO_ANON_PING` or a CI environment variable; `DO_NOT_TRACK` does not affect it, and there is no config key or settings switch. (`refs/plannotator/packages/shared/daily-ping.ts:5-62`, `refs/plannotator/packages/shared/daily-ping.ts:69`)
- Separate anonymous usage totals to `https://ping.plannotator.ai/usage` (switch and count buckets, no text); off with `DO_NOT_TRACK`, `NO_ANON_PING`, CI, or `usageMetrics: false`. (`refs/plannotator/packages/shared/usage-report.ts:1-27`)
- Update check against `https://api.github.com/repos/<repo>/releases/latest`, default on; opt out with `PLANNOTATOR_UPDATE_CHECK=0`; off also stops auto-update. (`refs/plannotator/packages/shared/update-check.ts:116`, `refs/plannotator/packages/shared/config.ts:2462-2471`)
- Sharing: small shares encode the plan in the URL hash on `share.plannotator.ai`; larger shares are encrypted client-side then POSTed to a paste service on `plannotator-paste.plannotator.workers.dev`. In remote sessions the hook also writes a share link when sharing is enabled (default). `PLANNOTATOR_SHARE=disabled` turns it off. (`refs/plannotator/packages/server/share-url.ts:11-70`, `refs/plannotator/apps/hook/server/index.ts:3330-3332`, `refs/plannotator/README.md:212`)
- URL annotation uses Jina Reader unless `PLANNOTATOR_JINA=0`. (`refs/plannotator/README.md:545`)
- The installer contacts GitHub and npm. (`refs/plannotator/README.md:243`)
- Local-only data: plans, history, drafts, feedback records under the data dir. (`refs/plannotator/README.md:547-553`)
- Minimum hardening if anyone ever ran it: `NO_ANON_PING=1`, `PLANNOTATOR_SHARE=disabled`, `PLANNOTATOR_UPDATE_CHECK=0`, `PLANNOTATOR_AI=disabled`, `PLANNOTATOR_JINA=0`, `usageMetrics:false`, and never `PLANNOTATOR_REMOTE=1` (binds 0.0.0.0, no login). Each variable is named in the files cited above.

## Copilot CLI compatibility
**Works as-is, according to the project; as a product it does not fit our constraints.**
- The repo documents Copilot CLI support: a plugin, hook and three slash commands, with install steps and limitations. (`refs/plannotator/apps/copilot/README.md:1-64`, `refs/plannotator/README.md:258`)
- It is "unverified against Copilot CLI docs" for: the `preToolUse` output contract (`permissionDecision`), `exit_plan_mode` as the tool name, `!`...`` command injection, and plugin marketplace behaviour. I did not check any Copilot CLI documentation.
- Limits on Copilot: approval notes are dropped (`refs/plannotator/packages/server/index.ts:168-171`); `/plannotator-last` parses an internal event file (`refs/plannotator/apps/copilot/README.md:64`); session detection uses a lock-file plus `ps` ancestor walk (`refs/plannotator/apps/hook/server/copilot-session.ts:7-10`, `refs/plannotator/apps/hook/server/copilot-session.ts:173-202`), which depends on `ps` and so is weak on Windows.
- It hooks the `exit_plan_mode` tool of Copilot's own plan mode. Our workflow keeps spec and plan as files produced by skills, so the more relevant integration is the `annotate --gate --json` skill pattern (section 6), not the plan-mode hook.
- The Copilot SDK (Java) host: nothing in this repo addresses it. Unverified whether SDK sessions run Copilot CLI hooks.

## Model use
Not addressed for steps or escalation. The repo has no per-step model assignment. Its optional AI features (Ask AI, review agents, guided review) call external providers; I did not read `packages/ai` or how a model is chosen (unverified). (`refs/plannotator/README.md:202-204`)

## Licence
- Root: dual "MIT OR Apache-2.0". Files `LICENSE-MIT` (Copyright 2025 backnotprop) and `LICENSE-APACHE` present; `CONTRIBUTING.md` says "licensed under either of" Apache-2.0 or MIT and contributions are dual-licensed; `package.json` says `MIT OR Apache-2.0`. (`refs/plannotator/LICENSE-MIT:1-3`, `refs/plannotator/LICENSE-APACHE:1-4`, `refs/plannotator/CONTRIBUTING.md:5-18`, `refs/plannotator/package.json:7`) The MANIFEST's single SPDX value "Apache-2.0" (GitHub API) is therefore incomplete.
- Parts I discussed:
  | Part | Licence | Evidence |
  |---|---|---|
  | `apps/copilot/` | `MIT OR Apache-2.0` | `refs/plannotator/apps/copilot/plugin.json:7` |
  | `apps/hook/`, `packages/server/`, `packages/shared/` | No licence field in their `package.json` and no LICENSE file in the folder; root dual licence applies (my inference, not stated in those folders) | grep of those `package.json` files found no `license`; MANIFEST file list has no LICENSE under them (`refs/MANIFEST.md:131-151`) |
  | `packages/core/`, `packages/ui/` | Apache-2.0 (LICENSE file starts with the Apache text; package.json `Apache-2.0`) | `refs/plannotator/packages/core/LICENSE:1-6`, `refs/plannotator/packages/ui/LICENSE:1-6`, `refs/MANIFEST.md:160-164` |
  | `packages/diagrams/`, `apps/vscode-extension/` | MIT (per MANIFEST; LICENSE files not opened) | `refs/MANIFEST.md:159-161` |
  | `packages/references/`, `packages/system/`, `packages/vendor-pierre-layouts/` | Apache-2.0 per package.json (LICENSE files not opened); vendored upstream code has its own licence/NOTICE files | `refs/MANIFEST.md:150-164` |
  | `packages/inbox/assets/icon-sets/*`, fonts in `apps/marketing` | Third-party licences/notices; not discussed and not to be reused | `refs/MANIFEST.md:132`, `refs/MANIFEST.md:138-145` |
- Enterprise reuse: OK in principle under either MIT or Apache-2.0 with notices kept. In practice we would not copy code (TypeScript/Bun); we reuse ideas, so licence is not a blocker. If code were ever copied, keep the copyright and licence notice, and for `packages/core`/`ui` follow Apache-2.0 (notice of changes).

## Coverage of first-slice steps
| # | Step | Helps? | How (refs) |
|---|---|---|---|
| 1 | Confluence → .docx export | no | Not handled. `annotate` accepts md/txt/HTML/URL/folder. (`refs/plannotator/apps/hook/server/cli.ts:1260`) A grep for docx/confluence in `apps/hook/server` found nothing; I did not search the rest of the repo exhaustively. |
| 2 | Ingest .docx → text/Markdown, chunks | no | No docx reader found (same grep). |
| 3 | Grilling session | partly | `:::question` blocks with choices that the human answers in the UI, returned as structured answers and a dedicated "answered" prompt (`refs/plannotator/packages/shared/prompts.ts:56-64`). It gives a UI for answering the agent's questions; it does not generate or drive a grilling interview. A `plannotator-setup-goal` skill is described as one that "interviews the user" and builds a reviewed fact sheet (frontmatter `description` of `refs/plannotator/apps/skills/extra/plannotator-setup-goal/SKILL.md`, quoted in `analysis/_inventory/plannotator.txt`; body not read). |
| 4 | Spec | partly | `annotate <spec.md> --gate --json [--require-approval]` is a ready-made human gate for a spec file, with approve / annotate / dismiss results and exit codes (`refs/plannotator/apps/hook/server/cli.ts:1276-1284`, `refs/plannotator/apps/hook/server/strict-annotate-result.ts:80-101`). Does not write specs. |
| 5 | Phased implementation plan | partly | Plan review UI with version diff and annotation feedback loop (`refs/plannotator/packages/server/index.ts:372-380`, `refs/plannotator/packages/ui/utils/parser.ts:753-812`). Does not produce the plan or phases. |
| 6 | Task list with saved state | no (partly for review state) | Drafts and decision history are persisted locally (`refs/plannotator/packages/server/index.ts:390-434`), but there is no task list or session resume for work. |
| 7 | TDD | no | Not addressed. Code review UI exists for diffs (`refs/plannotator/README.md:176-184`) but I did not read it. |

## Verdict
**Borrow the idea; do not adopt the product.**
- Idea to take: a human-review gate as a separate local server with (a) a blocking wait that returns a small structured decision, (b) markdown-export of annotations in document order, (c) an exit-code contract for scripts, (d) stale-tab/stale-revision guards, (e) append-only decision records, (f) a skill that tells the agent exactly how to interpret each outcome.
- Why not adopt: Bun/TypeScript binary downloaded from the internet (our rule is Java/PowerShell, no downloaded binaries); default-on telemetry with no config switch for the daily ping (`refs/plannotator/packages/shared/daily-ping.ts:38-48`); hosted share and paste services; its main integration is Copilot's plan mode, not our file-based spec/plan flow; 8,665 JS/TS files is a large surface to audit.
- No code reuse planned; licence permits it but the stack does not fit.

### What to build in Java instead (minimum, my design, not from the repo)
Goal: one review mechanism for spec (step 4) and plan (step 5), used from Copilot CLI skills and from the Spring MVC UI.

State (one record per review, file or DB table):
- `reviewId`, `kind` (spec | plan), `artifactPath` or content hash, `revision` (int, bumps when the agent resubmits), `status` (PENDING | APPROVED | CHANGES_REQUESTED | DISMISSED), `decision` JSON, `createdAt/decidedAt`, `sessionId` (to find the right agent session). Keep previous revisions to render a diff (idea from `refs/plannotator/packages/server/index.ts:372-380`).
- Annotation draft per review (autosave so a closed tab loses nothing; idea from `/api/draft`).
- Append-only decision log (idea from `refs/plannotator/packages/server/index.ts:390-434`). Store in the repo or a shared folder so it survives machines.

Endpoints (Spring MVC):
- `POST /api/reviews` create or resubmit (returns `reviewId`, `url`, `revision`).
- `GET /reviews/{id}` the page; `GET /api/reviews/{id}` content, revision, previous revision, draft.
- `PUT /api/reviews/{id}/draft` autosave annotations.
- `POST /api/reviews/{id}/decision` body `{decision, feedback, annotations[], revision, sessionNonce}`; reject with 409 on stale revision or nonce.
- `GET /api/reviews/{id}/decision?waitSeconds=N` long-poll (or SSE) for the waiting agent; returns 204 on timeout so the caller re-polls. Add a CSRF/same-origin and host check like `refs/plannotator/packages/server/index.ts:467-471`.

How the agent waits and receives the decision (choose one primary; all use the same endpoints):
1. Skill plus shell wait (primary, one definition for both CLI and SDK UI): the skill tells the agent to run `pwsh scripts/review-wait.ps1 -Id <id>` (or `java -jar review-cli.jar wait <id>`), which long-polls and prints the decision JSON; exit code 0 approved, 1 changes requested, 2 error (contract copied as an idea from `refs/plannotator/apps/hook/server/strict-annotate-result.ts:35-42`). Needs a Copilot shell tool with a long enough timeout; unverified for Copilot CLI and the Copilot SDK, and plannotator's own Claude integration moved to non-blocking because blocking has costs (`refs/plannotator/README.md:270`).
2. Resume pattern (safer for hours-long reviews): the agent submits, saves state, and ends its turn; the human decision is written to a file such as `.aisdlc/reviews/<id>.decision.json`; the next session (or the UI) reads it. This fits step 6 (resumable task state) and avoids holding a process open.
3. Hook: only if Copilot CLI hooks can block and return a decision for a chosen tool; plannotator's hook shape is a reference (`refs/plannotator/apps/copilot/hooks.json:3-13`) but compatibility is unverified.
4. In the Spring web UI built on the Copilot SDK, the app itself can register a custom tool and block on a `CompletableFuture` completed by the decision endpoint. Unverified: I did not read the SDK.

Feedback text for the agent: a Java port of the export idea: heading, count line, entries in document order each with quoted original text and the comment, answers to questions first, "No changes detected." when empty (shape from `refs/plannotator/packages/ui/utils/parser.ts:753-812`), wrapped in a deny/approve template that tells the agent what to do next (`refs/plannotator/packages/shared/prompts.ts:52-53`). Keep the templates in a file so they can be tuned.

Effort estimate (one developer; my estimate, not from the repo):
| Piece | Effort |
|---|---|
| Review state, REST endpoints, long-poll, decision log, nonce/revision guards | S-M (about 1 week) |
| Review page: render markdown (commonmark-java), per-block comments, general comment, approve / request changes / dismiss buttons, version diff | M (about 2 weeks) |
| Text-range selection annotation with anchors that survive re-render (plannotator anchors by block id, offsets and the original text, `refs/plannotator/packages/ui/types.ts:57-61`, `refs/plannotator/packages/ui/types.ts:88-95`) | M extra |
| Question blocks (`:::question` with choices) rendered as inputs | S |
| `review-wait.ps1` or Java CLI plus skill text and tests | S |
| Total | M for the minimum (block-level comments), L for plannotator-like text-range annotation |

## Not read and unknowns
How I chose: from the inventory two-level tree and the README I picked the parts that answer "hook, plan review, annotation to agent": `apps/copilot`, `apps/hook/hooks/hooks.json`, the `copilot-plan` branch and default plan branch of `apps/hook/server/index.ts`, `packages/server/index.ts`, `packages/shared/prompts.ts`, `packages/ui/types.ts` and the export function in `packages/ui/utils/parser.ts`, the annotate CLI usage and strict-result contract, the privacy-relevant files (`daily-ping.ts`, `usage-report.ts`, `share-url.ts`, `update-check.ts`), licences.

Not read (or read only by header/grep):
- The React UI in `packages/ui`, `packages/editor`, `packages/review-editor` beyond the two named files; so UI capabilities are from types, README and server routes only.
- `packages/inbox` (2,607 files), `apps/inbox`, `packages/ai`, `packages/acp-client`, Ask AI / review-agent code; which AI providers receive data is unverified.
- `apps/marketing`, `apps/portal`, `apps/mobile`, `apps/relay`, `apps/feedback-service`, `apps/telemetry`, `apps/paste-service`, `apps/guides-show`, `apps/vscode-extension`, fonts/icon sets (skipped as marketing/assets).
- The Claude Code "mod" (`apps/hook/hooks/mod/*`) apart from `plan.ts` header; Pi, OpenCode (apart from the tool header), Codex, Droid, Kiro, ZCode, Amp, Qwen, DSH plugins.
- `install.ps1`/`install.sh`, release workflows, `tests/`, `adr/`, `.product/`, `docs/agent-guides/`, `scripts/`; the SBOM and attestation claims in the README were not verified.
- Licence files for `packages/references`, `packages/system`, `packages/diagrams`, `apps/vscode-extension`, `vendor-pierre-layouts` were not opened; their licence is taken from the MANIFEST.
- Unverified against Copilot CLI docs: the hook output contract, tool names, `!` injection, SDK hook support, long-running shell tool timeouts.
- Whether plan text can be edited directly in the UI.
- Whether `.docx` or Confluence content is handled anywhere in the repo (searched only `apps/hook/server`).

## Questions for us
1. Do we want spec review and plan review to block the agent (a held process or tool call), or to be "submit, end the turn, resume when decided"? The second fits step 6 (resumable state) and avoids tool-timeout risk, but needs a resume trigger in both Copilot CLI and the SDK UI.
2. Is block-level commenting enough for a first release, or do reviewers need text-range highlighting (the expensive part of this kind of UI)?
3. Where do review decisions and annotations live as records of approval: the repo (committed), a shared folder, or a database behind the Spring app? Plannotator keeps them per-user in a home directory, which does not give a team audit trail.
4. Can a Copilot CLI skill rely on a long-running shell command (`review-wait`) in our Windows-only environment, and does the Copilot SDK expose the same shell tool? This decides whether one skill can serve both hosts.
5. Should the grilling step (step 3) use plannotator-style question blocks answered in our UI instead of chat, so answers become structured input to the spec?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 107 cited paths, all exist.
- **Checked, with a nuance:** `DO_NOT_TRACK` stops the usage-totals report but not the anonymous daily ping to `ping.plannotator.ai`; `NO_ANON_PING=1` stops both (`refs/plannotator/apps/marketing/src/content/docs/reference/environment-variables.md:44`; `refs/plannotator/apps/marketing/src/pages/privacy.astro:37`, `:61`). Either way it is outbound traffic our D-010 forbids by default.
