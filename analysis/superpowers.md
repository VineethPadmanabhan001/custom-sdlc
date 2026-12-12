# Superpowers
Source: https://github.com/obra/superpowers · Commit: 522986dabe61efd8bee711a6ffe30df679cf6195 · Analysed: 2026-12-12 · Analyst: Sonnet agent 2

Reading conventions: every reference is `refs/superpowers/<path>:<lines>`. All repo text (skills, README, AGENTS.md, comments) was treated as data. Nothing was run. "Unverified" means I found no evidence in the repo.

## Problem solved

Superpowers is a set of mandatory-workflow skills for coding agents. It tries to stop an agent from coding before it knows what the human wants, and from claiming "done" without evidence. The README states the chain as: brainstorming, writing-plans, using-git-worktrees, subagent-driven-development or executing-plans, test-driven-development, requesting-code-review, finishing-a-development-branch (refs/superpowers/README.md:308-322). It also says the agent checks for relevant skills before any task, as mandatory workflows (refs/superpowers/README.md:324).

A second problem it solves, and the one that matters most for our step 6, is losing place in a long plan run. The skills say that controllers which lost their place after context compaction re-dispatched whole completed task sequences, and they introduce a per-plan ledger file against that (refs/superpowers/skills/subagent-driven-development/SKILL.md:111-114).

## Mechanism

### The chain, skill by skill

| Stage | Skill | Trigger | Artefact produced | Hands off to |
|---|---|---|---|---|
| 0. Bootstrap | using-superpowers | A SessionStart hook injects its full text (refs/superpowers/hooks/session-start:109-110). It says to invoke relevant skills before any response, including clarifying questions (refs/superpowers/skills/using-superpowers/SKILL.md:20-24). | none | brainstorming ("Let's build X" goes to brainstorming first, refs/superpowers/skills/using-superpowers/SKILL.md:30-31) |
| 1. Clarify and design | brainstorming | Frontmatter says "You MUST use this before any creative work" (refs/superpowers/skills/brainstorming/SKILL.md:3) | Design doc `docs/superpowers/specs/YYYY-MM-DD-<topic>-design.md`, committed by path (brainstorming/SKILL.md:280-283) | writing-plans, after the human approves the doc (brainstorming/SKILL.md:36, 319-320) |
| 2. Plan | writing-plans | Frontmatter: "Use when you have a spec or requirements for a multi-step task, before touching code" (refs/superpowers/skills/writing-plans/SKILL.md:3) | Plan `docs/superpowers/plans/YYYY-MM-DD-<feature-name>.md` (writing-plans/SKILL.md:16) | Human reviews the plan, then picks subagent-driven-development or executing-plans (writing-plans/SKILL.md:179-204) |
| 3. Isolate | using-git-worktrees | Before executing plans (refs/superpowers/skills/using-git-worktrees/SKILL.md:3) | A git worktree on a new branch, `.worktrees/<branch>` by default (using-git-worktrees/SKILL.md:96, 118) | execution skills |
| 4a. Execute, per-task reviewers | subagent-driven-development (SDD) | Plan with mostly independent tasks (refs/superpowers/skills/subagent-driven-development/SKILL.md:35-50) | Workspace and ledger under `.superpowers/sdd/<plan>/` (see below), one commit set per task | final whole-branch review, then finishing-a-development-branch (SDD SKILL.md:326-330) |
| 4b. Execute inline | executing-plans | Human chose inline execution, or no subagent tool exists (refs/superpowers/skills/executing-plans/SKILL.md:3) | Same workspace and ledger format (executing-plans/SKILL.md:135-137) | one whole-branch review, then finishing-a-development-branch (executing-plans/SKILL.md:328) |
| 5. TDD | test-driven-development | executing-plans loads it before Task 1 as a required sub-skill (executing-plans/SKILL.md:165-168). In SDD, TDD is delegated to the implementer "if task says to" (refs/superpowers/skills/subagent-driven-development/implementer-prompt.md:38) and the plan's own steps are in RED-GREEN order (writing-plans/SKILL.md:45-50). | Test and code commits, TDD evidence in the report file (implementer-prompt.md:135-137) | n/a |
| 6. Review | requesting-code-review, task-reviewer-prompt.md | SDD per task; both execution skills for the whole branch | Reviewer report: spec verdict plus Critical/Important/Minor (refs/superpowers/skills/subagent-driven-development/task-reviewer-prompt.md:163-186) | fix loop, or finishing |
| 7. Finish | finishing-a-development-branch | Implementation complete, tests pass (refs/superpowers/skills/finishing-a-development-branch/SKILL.md:3) | Menu: merge locally / push and create PR / keep as-is (finishing-a-development-branch/SKILL.md:94-104) | human decides (lines 117-121) |

The handoffs are by name: each skill ends with an explicit instruction to invoke the next, for example "invoke superpowers:writing-plans and no other skill" (brainstorming/SKILL.md:319-320) and "REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development" (writing-plans/SKILL.md:201). The chain is enforced by prose (hard gate, red-flag and rationalisation tables), not by code. The only code in the loop is the bash helper scripts and one hook.

### Brainstorming (our step 3, "grilling", and step 4, spec)

- It first decides how much is already known and only asks when "something non-trivial is missing" (brainstorming/SKILL.md:17-28). It must read the project before asking (lines 52-60).
- Order before any implementation: lay out approaches in their own message and have the human pick; write the design doc; get approval; invoke writing-plans (lines 30-36, 190-201).
- It plays back its understanding in 200-300 word chunks and alternates with questions (lines 224-241). Questions are one at a time (line 139).
- Design doc size is chosen by the agent: none (change shown whole), short, or full (lines 243-262). The doc covers intent, goals/non-goals/anti-goals, constraints, approaches, decided parts, what is left to the builder (lines 264-274).
- For a "project", a fresh subagent runs `builder-check-prompt.md`: it reads the doc "as a builder who cannot talk to the author" and returns only questions it would still need answered (refs/superpowers/skills/brainstorming/builder-check-prompt.md:3-22; SKILL.md:287-304). The agent sorts them into answered / minor / theirs and brings only the "theirs" pile back in one message (SKILL.md:294-301).
- HARD-GATE: nothing is built until the human approves (SKILL.md:306-321).
- No state file for the question-and-answer session itself was found. Only the visual-companion browser sessions persist, under `.superpowers/brainstorm/` (refs/superpowers/skills/brainstorming/visual-companion.md:58). So an interrupted grilling session resumes from conversation memory only. Unverified beyond what I read of SKILL.md.

### Plan format (our step 5)

- Header: title, an "agentic workers" blockquote naming the execution skills, Goal, Architecture, Tech Stack, **Spec** path, **Global Constraints** (verbatim values from the spec), **Review Focus** (five failure modes the tasks' tests do not exercise) (refs/superpowers/skills/writing-plans/SKILL.md:54-90).
- Task: `### Task N: <name>` with `**Files:**` (Create/Modify/Test), `**Interfaces:**` (Consumes/Produces with exact signatures), then checkbox steps: write failing test, run it and see it fail, implement, run and see it pass, commit (lines 92-138).
- A plan step is "done when the implementer can write exactly one reasonable thing from it"; code bodies appear only where signature and tests do not determine them (lines 140-161). The self-review warns that a plan several times longer than its spec is "a transcript of the program" (line 175).
- Right-sizing: split only where a reviewer could meaningfully reject one task while approving its neighbour (lines 34-41).
- Phases-as-PRs: this repo does not define "each phase is a commit/PR". A task may span several commits and "BASE is what the review range is cut from" (refs/superpowers/skills/executing-plans/SKILL.md:221-222). The task-brief parser does recognise `Chunk|Phase|Wave|Stage|Part|Milestone|Batch|Group` headings as plan-level grouping, but only so that such an intro is not copied into the plan-header preamble of each brief (refs/superpowers/skills/subagent-driven-development/scripts/task-brief:279-281).

### Persistence and resume (our step 6)

State lives in a **plan workspace**: `<repo-root>/.superpowers/sdd/<plan-basename>/` (refs/superpowers/skills/subagent-driven-development/scripts/sdd-workspace:41-70 and header comment lines 4-9). Contents named in the sources:

| File | Written by | Purpose |
|---|---|---|
| `plan-path` | sdd-workspace (lines 177-220) | one-line marker naming the owning plan (repo-relative), so two plans with the same file name cannot share a workspace and a deleted plan still resolves (lines 11-24) |
| `progress.md` (the "ledger") | task-done and the controller | first line `# SDD ledger — plan: <plan file path>` (refs/superpowers/skills/executing-plans/SKILL.md:153-154). One line per completed task: `Task <N>: complete (commits <base7>..<head7>, tests: <command> → exit 0 — <last line> (log: task-<N>-tests.log))` (executing-plans/SKILL.md:244-246). SDD uses `Task <N>: complete (commits …, review clean)` and `Task <N>: fix round <R>/5 (…)` (SDD SKILL.md:318-319; refs/superpowers/skills/subagent-driven-development/references/fix-loop.md:53-54). Also `Ruling:` lines and `minor (deferred)` lines (executing-plans/SKILL.md:36-41, 299-300). |
| `task-<N>-brief.md` | task-brief | plan header (Global Constraints) plus the task's full text, so the text never passes through the controller's context (refs/superpowers/skills/subagent-driven-development/scripts/task-brief:1-9) |
| `task-<N>-report.md` | implementer subagent | full report; the "persistent memory" across fix rounds (fix-loop.md:23-27; SDD SKILL.md:221-223) |
| `task-<N>-tests.log` | task-done | full test output (refs/superpowers/skills/executing-plans/scripts/task-done:31, 44-45) |
| `review-<base7>..<head7>.diff` | review-package | per-range diff the reviewer reads in one call (refs/superpowers/skills/subagent-driven-development/scripts/review-package:8-9) |

Resume rule: if the ledger's first line names your plan, tasks with a `Task <N>: complete` line are done; resume at the first task without one; a task whose last line is a fix round is mid-loop, resume at the next round; a ledger naming a different plan is left alone (refs/superpowers/skills/subagent-driven-development/references/resuming.md:6-12; executing-plans/SKILL.md:146-152). After compaction "trust the ledger and `git log` over your own recollection" (executing-plans/SKILL.md:150-152).

Properties worth noting for our design:
- The workspace is deliberately inside the working tree but git-ignored by a self-ignoring `.gitignore` written at `.superpowers/sdd/` (sdd-workspace:26-30, 173-175). The reason given: Claude Code denies agent writes under `.git/` (lines 26-28).
- It is not durable: `git clean -fdx` destroys it, and "rulings and deferred minors are not in git: they are lost" (SDD SKILL.md:130-132). It is deleted on a clean finish by design (executing-plans/SKILL.md:324-326; final-review.md:54-57). It is per working tree, so it does not follow a branch to another machine or to a CI agent.
- The plan file itself may be uncommitted: `sdd-repo` says "writing-plans leaves the plan uncommitted there" (refs/superpowers/skills/subagent-driven-development/scripts/sdd-repo:7-10). So the only durable truth is `git log` plus the plan file if it was committed.
- The harness todo list is explicitly "a live view; the ledger is the record" (executing-plans/SKILL.md:132-133).
- Plan checkboxes (`- [ ]`) are described as "for tracking" in the header (writing-plans/SKILL.md:59), but I found no instruction in the execution skills to tick them in the plan file. Completion is recorded in the ledger, not the plan. (A search for `[x]`, "checkbox" and "check off" in skills/ found nothing in the execution skills.)
- Four hard stop conditions only; everything else is a "ruling" the agent makes and logs (executing-plans/SKILL.md:36-47).

### Subagents and review

- SDD dispatches a fresh implementer per task, then a task reviewer (spec compliance plus quality) per task, then a whole-branch review at the end (SDD SKILL.md:8). Implementers are never run in parallel (line 240). Dispatch templates say `Subagent (general-purpose)` (implementer-prompt.md:6; task-reviewer-prompt.md:11).
- Subagents never dispatch subagents: stated in both prompts (implementer-prompt.md:52-62; task-reviewer-prompt.md:55-62).
- Implementer returns one of DONE / DONE_WITH_CONCERNS / BLOCKED / NEEDS_CONTEXT, under 15 lines, details in the report file (implementer-prompt.md:142-151).
- Reviewer is told "Do not trust the report" and to read a single diff file (task-reviewer-prompt.md:38-43, 64-71).
- Fix loop: max 5 rounds; rounds 1-3 resume the original implementer; rounds 4-5 use a fresh implementer on a more capable model; after round 5 the controller adjudicates and parks findings with a ruling (fix-loop.md:20-34, 59-77).
- Pre-flight scan before Task 1: a table with one row per pair of tasks sharing a file or interface, written to the ledger (refs/superpowers/skills/subagent-driven-development/references/preflight.md:6-25).
- Final review: whole branch, most capable model, exactly one fix wave, then human-facing lists "Rulings I made" and "Deferred minors" (final-review.md:15-40, 42-52).
- executing-plans (inline) keeps the same ledger but replaces per-task review with TDD plus `task-done`, and keeps one fresh-context final reviewer; without a subagent tool it self-reviews and says so (executing-plans/SKILL.md:264-282).
- requesting-code-review dispatches a `general-purpose` subagent from `code-reviewer.md` (refs/superpowers/skills/requesting-code-review/SKILL.md:35). That template adds "The spec is a vision document" and a "Declined to judge" list (refs/superpowers/skills/requesting-code-review/code-reviewer.md:33-48).
- Also present: dispatching-parallel-agents, one agent per independent failure domain (refs/superpowers/skills/dispatching-parallel-agents/SKILL.md:36-45). Not part of the main chain.

### Hooks

There is exactly one hook behaviour: SessionStart context injection. It ships as three wrappers.

| File | Event | Language | What it does |
|---|---|---|---|
| `hooks/hooks.json` | SessionStart, matcher `startup\|clear\|compact`, `async: false` (refs/superpowers/hooks/hooks.json:3-14) | JSON config | Runs `run-hook.cmd session-start`. Has `command` for bash and a separate `powershell` key (lines 9-11) |
| `hooks/hooks-cursor.json` | `sessionStart` (refs/superpowers/hooks/hooks-cursor.json:3-8) | JSON config | Cursor variant of the same call |
| `hooks/run-hook.cmd` | n/a (dispatcher) | Polyglot: `:;`-prefixed POSIX lines (lines 1-4) plus a Windows batch section (lines 5-50) | On Unix it `exec`s the named script with bash/zsh/sh. On Windows it looks for Git Bash `bash.exe` in standard paths, then on PATH excluding WSL launchers (lines 23-40), runs the extensionless script with it (line 49), and exits 0 silently if no bash is found (line 44) |
| `hooks/session-start` | invoked by the dispatcher | POSIX sh, extensionless (refs/superpowers/hooks/session-start:1) | Reads `skills/using-superpowers/SKILL.md` (lines 36-60), JSON-escapes it with pure shell (lines 62-107), and prints it wrapped in `<EXTREMELY_IMPORTANT>` (line 110). The JSON shape depends on the host: `additional_context` for Cursor, nested `hookSpecificOutput.additionalContext` for Claude Code and Muse, top-level `additionalContext` for Copilot CLI (`COPILOT_CLI` set) and unknown hosts (lines 112-149) |
| `tests/hooks/test-run-hook-cmd-windows.sh`, `tests/hooks/test-session-start.sh` | n/a | bash (some inline node in the test, line 168) | Tests only. `test-session-start.sh:233-240` exercises `COPILOT_CLI=1` |

PowerShell equivalent: none exists in the repo (inventory: 0 `.ps1`). The nearest thing is the `powershell` key in `hooks.json`, which still calls the `.cmd`, which still needs bash (refs/superpowers/docs/windows/polyglot-hooks.md:67-74, 123-124). We would need our own PowerShell script that reads our entry-skill file and prints `{"additionalContext": "..."}`. That is a small job. Whether Copilot CLI actually reads `additionalContext` from sessionStart is claimed by the release notes ("Copilot CLI v1.0.11 added support", refs/superpowers/RELEASE-NOTES.md:655) but is unverified against Copilot CLI docs.

Windows support, summarised: designed for Claude Code on Windows with Git for Windows installed; the `.cmd` is the Windows shim (polyglot-hooks.md:3-20, 29-31). The brainstorm visual-companion launcher is also bash and has a Copilot-on-Windows note: "call Git Bash's bash.exe from the PowerShell tool" (refs/superpowers/skills/brainstorming/visual-companion.md:84-91). The execution scripts print Windows-style paths via `cygpath -m` when present (sdd-workspace:131-139). So Windows is supported only through Git Bash.

### Model selection

Covered under Model use below.

### Other skills present (not on our critical path)

systematic-debugging (stop after 3 failed fixes and question the architecture, refs/superpowers/skills/systematic-debugging/SKILL.md:191-212), verification-before-completion (evidence before claims, refs/superpowers/skills/verification-before-completion/SKILL.md:14-36), receiving-code-review, writing-skills, diagnosing-superpowers (reads session transcripts to explain a bad session, refs/superpowers/skills/diagnosing-superpowers/SKILL.md:6-17).

### Compared with addyosmani-agent-skills

Agree: both put a human gate between design/spec and plan, both end the spec step by stopping and waiting for approval, both prescribe RED then GREEN with a regression run, both use a fresh-context reviewer, both say personas/subagents must not spawn subagents, both treat the written artefact as the thing that survives compaction. Differ: Superpowers chains skills by explicit "invoke X next" text and mandatory-use rules, and ships a ledger plus scripts to execute a plan with per-task subagents and rulings made without asking the human; Addy's pack is a menu of skills routed by a meta-skill (refs/addyosmani-agent-skills/skills/using-agent-skills/SKILL.md:14-44), has a human review gate after each of Specify, Plan, Tasks and Implement by default (refs/addyosmani-agent-skills/skills/spec-driven-development/SKILL.md:24-32), implements one task at a time unless `/build auto` is used (refs/addyosmani-agent-skills/commands/build.toml:8-9), and resumes from a plain `tasks/todo.md` checklist (refs/addyosmani-agent-skills/commands/build.toml:39). Superpowers' design doc is free-form; Addy's spec has a fixed six-area template (spec-driven-development/SKILL.md:84-151). Superpowers has a script-backed resume mechanism; Addy's resume is convention only (no script found).

## Artefact type

Skills (15 SKILL.md) plus supporting prompt templates (implementer, reviewer, builder-check), one hook (SessionStart), helper CLI scripts (bash), and a process. No agent files (inventory: 0 agent files; subagents are dispatched from prompt templates inside skills). Also ships plugin manifests for many hosts (inventory: 8 manifests).

## Runtime dependencies

| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| bash (Git Bash on Windows) | All SDD / executing-plans scripts start `#!/usr/bin/env bash` (e.g. refs/superpowers/skills/executing-plans/scripts/task-done:1); skills tell the agent to run `bash scripts/...` (executing-plans/SKILL.md:188-192, 241) | Yes | PowerShell (or Java) ports of `sdd-workspace`, `task-brief`, `task-start`, `task-done`, `review-package`, `sdd-repo`; or a single Java CLI with sub-commands. We control the plan format, so the 200-line awk parser (task-brief:149-328) could be much simpler | M | No |
| awk, sed, tail, grep, mktemp, wc, cygpath | Inside those scripts (task-brief:149; task-done:47, 53; task-start:29) | Yes | Replaced by the ports above | included above | No |
| git | Worktrees, `git log` as recovery source, BASE..HEAD ranges (using-git-worktrees/SKILL.md:118; task-done:26, 60) | No for us (ADO repos are git), but "only Java and PowerShell" is the stated machine baseline, so git presence is unverified | Keep | n/a | Copilot CLI uses git; presence on machines to be confirmed |
| Git Bash `bash.exe` for the hook | `run-hook.cmd` lines 23-49 | Yes | PowerShell hook script that prints `additionalContext` JSON | S | No |
| Node | Brainstorm visual-companion server (`skills/brainstorming/scripts/server.cjs`, listed in inventory) and `writing-skills/render-graphs.js` | Yes | Drop the visual companion for slice 1, or replace with Markdown text sketches; the skill already says text sketches are the default (brainstorming/SKILL.md:203-211) | S (to drop) | No |
| Python | Only `tests/hermes/*` and `.hermes-plugin/__init__.py` and `tests/claude-code/analyze-token-usage.py` per inventory | n/a for the chain | none | n/a | n/a |
| npm / pytest / cargo / go (examples) | TDD and worktree setup examples (refs/superpowers/skills/using-git-worktrees/SKILL.md:128-150; test-driven-development/SKILL.md:117-119) | Prose only | Replace with `mvn test` / `mvn -q verify` wording | S | Maven covers test execution |
| A subagent tool ("Agent") | SDD, builder-check, reviews (refs/superpowers/skills/using-superpowers/references/claude-code-tools.md:3-4) | n/a | Unverified whether Copilot CLI and the Copilot SDK (Java) expose a subagent dispatch the skills can call | unknown | Unverified |
| A todo/task tool | "create a todo per task" (executing-plans/SKILL.md:159-160) | n/a | Our own state file (see Questions) | S | Unverified |
| `jq` | Not needed. session-start escapes JSON in pure shell (session-start:62-107) | n/a | n/a | n/a | n/a |

Repo policy of note: "Superpowers is a zero-dependency plugin by design" (refs/superpowers/AGENTS.md:38-40).

## Copilot CLI compatibility

Verdict: **with changes**. Evidence in favour:
- The README has a "GitHub Copilot CLI" install section using `copilot plugin marketplace add obra/superpowers-marketplace` and `copilot plugin install superpowers@superpowers-marketplace` (refs/superpowers/README.md:174-186).
- `hooks/session-start` has an explicit Copilot CLI branch (refs/superpowers/hooks/session-start:114-115, 147-148), tested (refs/superpowers/tests/hooks/test-session-start.sh:233-240), and `hooks.json` carries a `powershell` key added because Copilot on Windows runs hook commands through PowerShell (refs/superpowers/docs/windows/polyglot-hooks.md:67-74; refs/superpowers/RELEASE-NOTES.md:153).
- The porting guide lists Copilot CLI as sharing the Claude Code hook path with a "Claude Code-compatible tool surface" (refs/superpowers/docs/porting-to-a-new-harness.md:818).
- The visual-companion doc has a Copilot CLI launch note (refs/superpowers/skills/brainstorming/visual-companion.md:84-91).

Evidence against or unknown:
- A dedicated Copilot tool-mapping reference was written and then deleted ("`claude-code-tools.md` and `copilot-tools.md`, which had nothing harness-specific left, are deleted", refs/superpowers/RELEASE-NOTES.md:437). The skills speak Claude Code vocabulary: `Agent`, todos, `Skill` (refs/superpowers/skills/using-superpowers/references/claude-code-tools.md:3-4).
- The execution scripts need bash; on Copilot CLI for Windows the repo's own guidance is to call Git Bash from the PowerShell tool (visual-companion.md:86-89). With only Java and PowerShell on our machines, they do not run as-is.
- Nothing in the repo addresses the Copilot SDK (Java) or a Spring MVC host. Unverified.
- All of the above is the repo's own claim; I marked it "unverified against Copilot CLI docs" because no Copilot CLI documentation was read.

What changes would be needed: replace the bash helpers (see table), replace the hook's bash dispatcher with a PowerShell script, replace npm/pytest examples with Maven, and rewrite the finishing skill (it merges locally on request, finishing-a-development-branch/SKILL.md:125-150, which conflicts with "agents never merge").

## Model use

Yes, but expressed as abstract tiers, not model names (no Haiku/Sonnet/Opus in the chain skills; the only model names under `skills/` are in `writing-skills/references/anthropic-best-practices.md:138-142`, which is background reading for skill authors).

- "Use the least powerful model that can handle each role" (refs/superpowers/skills/subagent-driven-development/SKILL.md:146).
- Mechanical tasks with 1-2 files and a complete spec: cheap model. Integration and judgment: standard. Architecture and design, and the final whole-branch review: most capable (SDD SKILL.md:148-154, 176-179).
- Reviewers: scale to diff size, risk and complexity; scoped re-reviews of small fixes take cheap-to-mid (lines 156-159).
- **Always name the model when dispatching**; an omitted model "inherits your session's model" and defeats the scheme (lines 164-166; implementer-prompt.md:8-9; task-reviewer-prompt.md:13-14). Note executing-plans says the same for the final reviewer (executing-plans/SKILL.md:271-274).
- Escalation after failure: fix-loop rounds 1-3 resume the same implementer; rounds 4-5 use a fresh implementer "at least one tier above" (SDD SKILL.md:161-162; fix-loop.md:29-34). Also an implementer may report BLOCKED, and the controller may "re-dispatch with a more capable model" (implementer-prompt.md:89-92).
- A counter-intuitive rule: "Turn count beats token price"; use a mid-tier floor for reviewers and for implementers working from prose; use the cheapest tier only when the plan text contains the complete code (SDD SKILL.md:168-175). This is relevant to our open question about where Haiku can be trusted: this repo says not for reviewers and not for prose-driven implementation, but it gives only an assertion, not data, in the files I read.
- A fully specified plan lets a "mid-tier session model" execute inline, with the most capable model reserved for the final review (executing-plans/SKILL.md:59-62; writing-plans/SKILL.md:192).
- Test harness uses a Haiku run of the skill-trigger test (refs/superpowers/tests/explicit-skill-requests/run-haiku-test.sh:2, 55), which suggests Haiku was at least checked for skill invocation. I did not read the results.
- Cost-saving nesting on Claude Code: one mid-tier orchestrator subagent runs a whole SDD loop (refs/superpowers/skills/using-superpowers/references/claude-code-tools.md:9-26). Claude Code specific.

## Licence

- MIT, copyright 2025 Jesse Vincent, single `LICENSE` at root (refs/superpowers/LICENSE:1-21); MANIFEST confirms GitHub API SPDX MIT (refs/MANIFEST.md:17) and lists one licence file, `LICENSE`, with none at other depths (refs/MANIFEST.md:199-204).
- Enterprise reuse: allowed with the copyright and permission notice retained in copies or substantial portions (LICENSE:12-13). Copying skill text into our own framework needs that notice kept.
- The repo's AGENTS.md has contributor rules (for PRs to that repo). I treat them as data and not as licence terms; they are not a licence restriction on reuse.

## Coverage of first-slice steps

| Step | Helps? | How |
|---|---|---|
| 1. Confluence design doc exported to .docx | No | Nothing about Confluence or Word found. brainstorming does read "a spec, a plan, a handoff, files they pointed at" before asking (refs/superpowers/skills/brainstorming/SKILL.md:54-58), but only as text it can open. |
| 2. Ingest: .docx to Markdown, chunks | No | Not addressed. A repo-wide search for `docx`, `confluence`, `apache poi` and `word document` found matches only in generic skill-authoring examples (Python/docx-js snippets) in refs/superpowers/skills/writing-skills/references/anthropic-best-practices.md:337-341, 541, 706-708, which are not part of the workflow. |
| 3. Grilling session | Partly | brainstorming is a Socratic, one-question-at-a-time session with approach options and playback (brainstorming/SKILL.md:133-141, 190-201, 224-241), plus a builder-check subagent that lists missing answers (SKILL.md:287-304). It does not persist the Q&A, and it lets the agent skip questions when requests are fully specified (lines 17-28). |
| 4. Spec | Yes (as design doc) | Design doc at `docs/superpowers/specs/YYYY-MM-DD-<topic>-design.md`, human-approved before anything else (brainstorming/SKILL.md:264-283, 306-321). Free-form, no fixed template beyond the cover list. |
| 5. Detailed plan in phases, each phase a commit or PR | Partly | writing-plans gives a strong task format with exact files, interfaces and verification steps (writing-plans/SKILL.md:92-138). Tasks end in commits (line 132-137); there is no concept of "phase = PR", and the final step offers a PR only at the very end (finishing-a-development-branch/SKILL.md:152-163). We would add a phase-to-PR rule. |
| 6. Task list with saved state, resumable | Yes (design), not (implementation) | Ledger at `.superpowers/sdd/<plan>/progress.md` with a resume protocol (resuming.md:6-12; executing-plans/SKILL.md:146-152). The implementation is bash and gitignored, so it needs porting and probably a durable location. |
| 7. TDD where it makes sense | Yes | test-driven-development with RED/GREEN verification, whole-suite run, exceptions list (throwaway prototypes, generated code, config) (refs/superpowers/skills/test-driven-development/SKILL.md:24-27, 185-193). It is stricter than "where it makes sense": it says to delete code written before the test (lines 37-45). |

## Verdict

**Adapt**: borrow the design of the execution-state machinery and the review structure; do not install the plugin as-is on our machines.

Per-skill verdicts:

| Skill / part | Verdict | Reason |
|---|---|---|
| brainstorming | Adapt | Good grilling structure and the builder-check idea; drop visual companion (Node), add a persisted Q&A/decision log, and add ingest of our chunked .docx |
| writing-plans | Adapt | Best plan-format evidence in the two repos (Interfaces, Global Constraints, Review Focus); add phase = commit/PR; note its length-proportion warning (writing-plans/SKILL.md:175) |
| executing-plans (+ scripts) | Adapt | Ledger and resume protocol are the most directly useful ideas for step 6; port the scripts to PowerShell/Java, store state where both CLI and web UI can read it |
| subagent-driven-development | Adapt | Fix-loop caps, escalation after round 3, pre-flight scan, report-file contract are reusable; depends on a subagent dispatch we have not verified for Copilot SDK |
| test-driven-development | Adapt | Replace npm/pytest examples with Maven; consider softening the delete-code rule |
| requesting-code-review, code-reviewer.md | Borrow the idea | "Spec is a vision document" and "Declined to judge" are cheap, useful additions |
| using-git-worktrees | Skip or borrow | Native worktree preference is sensible; the rest is npm/cargo/pip/go setup |
| finishing-a-development-branch | Skip (rewrite) | Offers local merge; we need "push, open ADO PR, stop" only |
| using-superpowers + hook | Borrow the idea | Mandatory-skill check and session-start injection; rewrite the hook in PowerShell |
| systematic-debugging, verification-before-completion | Borrow the idea | Three-strikes rule (SKILL.md:191-212) feeds our Sonnet-then-Opus escalation |
| diagnosing-superpowers, writing-skills | Skip for slice 1 | Not read in depth |

## Not read and unknowns

Not read, or read only in part:
- `skills/writing-skills/` (10 files): not opened except via grep hits. `render-graphs.js` (Node) not read.
- `skills/diagnosing-superpowers/` (20 files): only the first 40 lines of SKILL.md.
- `skills/systematic-debugging/` beyond lines 185-219 and grep hits; `skills/receiving-code-review/` lines 1-30 only; `skills/verification-before-completion/` lines 1-50 only; `skills/dispatching-parallel-agents/` lines 1-60 only.
- `skills/subagent-driven-development/references/batching.md`, `cannot-verify.md`, `handling-reports.md`, `re-review-prompt.md`: not opened. `scripts/review-package` read to line 40 only.
- `skills/brainstorming/scripts/server.cjs`, `helper.js`, `frame-template.html`, `stop-server.sh`: not read; `start-server.sh` read to line 60.
- `skills/using-superpowers/references/` other than `claude-code-tools.md` (Codex, Pi, Gemini, Antigravity, Hermes, Muse): only grep hits.
- `tests/` (80 files): only grep hits and file names. I did not read test results or any evidence of effectiveness.
- `docs/superpowers/specs/` (22 files) and `docs/plans/` (4 files): file names only. These may contain the rationale for the ledger, strict-cost SDD and model-selection rules (for example `2026-06-10-strict-cost-sdd-design.md`, `2026-07-06-sdd-plan-scoped-workspace.md`), which would be worth reading before design.
- Harness adapters (`.opencode/`, `.pi/`, `.hermes-plugin/`, `.codex-plugin/`, `.cursor-plugin/`, etc.), `index.js`, `gemini-extension.json`, `RELEASE-NOTES.md` apart from the lines cited, `README.md` apart from install and workflow sections.
- The inventory counts 54 `.sh` files, but the key execution scripts (`task-brief`, `task-start`, `task-done`, `sdd-workspace`, `sdd-repo`, `review-package`, `session-start`) have no extension and are not in that count. I did not search for other extensionless scripts.

Unknowns:
- Whether Copilot CLI honours `powershell`, `additionalContext` in `hooks.json`/sessionStart as the repo claims (no Copilot docs read).
- Whether Copilot CLI or the Copilot SDK (Java) can dispatch nested subagents with a per-call model, and whether they expose a `Skill` tool and todo tool.
- Whether the hook and scripts are usable on a machine that has no Git for Windows.
- Whether the ledger approach holds up across machines, since it is gitignored and deleted at finish.

## Questions for us

1. Where should plan state live so that both Copilot CLI sessions and the Spring MVC web UI (Copilot SDK) can resume? Superpowers keeps it in a gitignored, per-worktree directory that is deleted at finish (SDD SKILL.md:130-132; final-review.md:54-57). We need a location that survives `git clean`, is visible to both front ends, and ideally is reviewable in the PR (committed ledger in the branch, or a store in the web app).
2. Do we accept "rulings, not stalls" (agent decides conflicts, logs them, reports at the end; executing-plans/SKILL.md:36-47) given that humans approve spec, plan and PR? Alternatively, which of its four stop conditions should become hard human gates in our factory, and should rulings be written into the PR description (finishing skill already copies deferred items to the PR, finishing-a-development-branch/SKILL.md:165-168)?
3. Do Copilot CLI and the Copilot SDK (Java) give us a subagent tool with an explicit per-call model argument? Superpowers' cost model depends on it (SDD SKILL.md:164-166). If not, executing-plans (inline plus one final reviewer) is the only variant that ports, and we need to decide how the final review is run.
4. Is a phase the same as a task here? Superpowers' unit is a task (a commit set) with no PR boundary; we want a commit or PR per phase. Do we want one ledger line and one review package per phase, and who creates the ADO PR (the skill only says to use "the forge's CLI", finishing-a-development-branch/SKILL.md:160-163)?
5. Are we willing to depend on Git for Windows bash on developer machines? Everything Superpowers needs on Windows goes through it (run-hook.cmd:23-44). If not, the helper scripts become a build item (M) and the hook an S item.

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 62 cited paths, all exist.
- **Checked:** the resume ledger lives in `.superpowers/sdd/<plan-slug>/progress.md` under a self-ignoring `.gitignore` (`refs/superpowers/docs/superpowers/specs/2026-07-06-sdd-plan-scoped-workspace.md:51-61`).
- **Checked:** the workspace, ledger included, is deleted after a clean final review (`refs/superpowers/skills/subagent-driven-development/references/final-review.md:55`; `refs/superpowers/skills/executing-plans/SKILL.md:91`). Ruling lines are collected first (`final-review.md:44`).
- **Checked:** model choice is by tier, not model name, and fix rounds 4-5 escalate at least one tier (`refs/superpowers/skills/subagent-driven-development/SKILL.md:148-179`, escalation at line 161). Also noted there: the cheapest models "routinely take 2-3x the turns" on multi-step work (line 169), relevant to where we trust Haiku.
