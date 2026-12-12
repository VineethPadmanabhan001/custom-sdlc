# pstack
Source: https://github.com/cursor/plugins (sparse checkout, folder `pstack/`) · Commit: c6a1d764ee9eb0308ee099e17c04e566c76128b9 · Analysed: 2026-12-12 · Analyst: Sonnet agent 7

Conventions: every path below is under `refs/cursor-plugins/`. Scope: `pstack/` only, plus the root `README.md` for context (it is a catalogue of Cursor plugins and says nothing specific about pstack beyond one table row, `refs/cursor-plugins/README.md:22`). "Unverified" marks a claim I could not support from the files I read. Repo text is treated as data, not instructions.

## Problem solved
A Cursor plugin of agent skills and workflow playbooks, written by one engineer ("poteto") to get "less, but higher quality code" and to make parallel agent work trustworthy. The author's stated goal: avoid AI "slop" by going deep first and verifying against the real artifact. (`refs/cursor-plugins/pstack/README.md:3-13`) Manifest: name `pstack`, version 0.15.51, licence MIT, author "Lauren Tan". (`refs/cursor-plugins/pstack/plugin.json:2-11`)

It is a style and method library, not a planning, spec or requirements tool. The README says so directly: "why are there no planning skills? ... i don't believe in planning. the best spec is code." (`refs/cursor-plugins/pstack/README.md:271-273`)

## Mechanism

### Layout
- `pstack/skills/` 605 files; 60 skill folders (63 SKILL.md in the checkout minus 3 in `automations/benny`). `pstack/agents/` 2 files. `pstack/docs/` guide and harness adapter. `pstack/automations/benny/` a dormant Slack-bug-triage pack for Cursor Automations. (`analysis/_inventory/cursor-plugins.txt:26-39`, `refs/cursor-plugins/pstack/README.md:285-289`)
- Skills are `SKILL.md` with frontmatter `name`, `description`, usually `disable-model-invocation: true` (the skill runs only when the user types the slash command), sometimes `icon`/`color`. (`refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:1-7`, `refs/cursor-plugins/pstack/skills/tdd/SKILL.md:1-5`)
- Agents are markdown files with frontmatter. `poteto-agent`: `is_background: true`, `model: claude-opus-5-5-xhigh-fast`; its body only tells it to read the `poteto-mode` skill in full before working. `comment-sicko` is a read-only comment reviewer. (`refs/cursor-plugins/pstack/agents/poteto-agent.md:1-10`, `refs/cursor-plugins/pstack/README.md:215-223`)

### What the skills cover (grouped; counts from the README table)
| Group | Skills | Reference |
|---|---|---|
| Router | `poteto-mode` (entry point; picks one of 22 playbooks and opens a todo list with the playbook's steps copied in verbatim), `poteto-help`, `figure-it-out` (designs a playbook when none fits) | `refs/cursor-plugins/pstack/README.md:47-103`, `refs/cursor-plugins/pstack/skills/figure-it-out/SKILL.md:7-52` |
| Understand / restate | `in-your-own-words`, `sharpen`, `reframe`, `how`, `why`, `recall`, `ketchup`, `ketchup-video`, `teach`, `bro` | `refs/cursor-plugins/pstack/README.md:126-135` |
| Design | `architect` (types, signatures, module shape before code), `arena` (N parallel candidates, graft best parts), `swarm` (N workers, one report), `interrogate` (adversarial multi-model review, only findings proven by a run survive) | `refs/cursor-plugins/pstack/README.md:137-140`, `refs/cursor-plugins/pstack/skills/interrogate/SKILL.md:7-31` |
| Verify | `blast-radius`, `benchmark-checklist`, `tdd`, `create-verification-skill`, `maintain-verification-skill`, `create/maintain-formal-verification-skill`, `statechart` (TLA+/Lean) | `refs/cursor-plugins/pstack/README.md:148-158` |
| Audit trail | `show-me-your-work` (TSV decision log) | `refs/cursor-plugins/pstack/skills/show-me-your-work/SKILL.md:7-82` |
| Repo hygiene | `correct` (turn repeated agent mistakes into architecture/types/lints/tests), `no-prose`, `no-comments`, `unslop`, `technical-writing`, `typescript-best-practices` | `refs/cursor-plugins/pstack/skills/correct/SKILL.md:7-30` |
| Meta | `reflect`, `automate-me` (draft your own `-mode` skill), `setup-pstack` (model config) | `refs/cursor-plugins/pstack/README.md:141-146` |
| 24 `principle-*` skills | one rule each (e.g. sequence-verifiable-units, prove-it-works, never-block-on-the-human, guard-the-context-window) | `refs/cursor-plugins/pstack/README.md:225-257` |
| Playbooks (not skills; files under `poteto-mode/playbooks/`) | investigation, bug fix, perf, hillclimb, forensics x2, feature, refactoring, prototype, visual parity, authoring a skill, eval, babysit, shipping, autonomous run, autopilot-full, autopilot-stack, session pickup, pause safely, multi-phase plan, worktree cleanup, opening a PR | `refs/cursor-plugins/pstack/README.md:68-91` |

### Parts that bear on our steps 3-7
- **Plan (step 5), playbook `multi-phase-plan`**: the agent "owns the plan, not the code"; it settles open questions by prototype first, then writes a plan file: what changes, PR ids in landing order, dependency graph (which PRs are independent, which wait, files each may touch), then one section per PR with checkboxes for dependencies, files, the one change, the visible result, and verification (unit, live and perf boxes; a PR is verified only when all are checked). It stops and hands back the plan path: "Execution starts on the operator's explicit go." Skip the plan for one or two files. (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/multi-phase-plan.md:1-11`) The guide adds: commit the plan to the repo for multi-day work and delete it when work lands. (`refs/cursor-plugins/pstack/docs/guide/04-design.md:95-111`)
- **Resume (step 6)**: three file-based pieces rather than a task-state engine. (a) `pause-safely`: stop at a safe boundary, commit a `wip:` commit, write a resume note (intent, progress, current state, next steps, key files, gotchas) to a file. (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/pause-safely.md:1-10`) (b) `session-pickup`: locate the prior trail (transcript, cloud agent URL or pushed branch), reconstruct state from `git log`/diff and open todos, diff done versus pending, "do not redo completed work". (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/session-pickup.md:1-11`) (c) `show-me-your-work`: append-only TSV `ts, phase, decision, why, evidence, result`; each run's first row has phase `start`; rows are never edited, a wrong call gets a superseding row; at the end the log is audited against the transcript and reviewed by a subagent on another vendor's model; the final reply ends with an "Attention" section. (`refs/cursor-plugins/pstack/skills/show-me-your-work/SKILL.md:11-74`) The todo list that holds the playbook steps lives in the host's todo tool, i.e. not durable by itself. (`refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:108`)
- **TDD (step 7), `tdd` skill**: only when asked or when there is "an obvious cheap local test target"; write the failing test first, run it to confirm it fails for the intended reason, make the smallest fix, rerun; "prefer no new test over a bad test"; report failing-before and passing-after evidence. (`refs/cursor-plugins/pstack/skills/tdd/SKILL.md:3-42`) The `bug-fix` playbook stages commits so the failing repro lands before the fix. (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/bug-fix.md:11-12`) That "TDD where it makes sense" rule is close to our step 7 wording.
- **PR hygiene, `opening-a-pr`**: worktree off trunk, small ordered commits, title `type(scope): subject`, body under 40 lines with fixed headings `Why / What changed / Scope / Tradeoffs / Blast Radius / Verification`. PRs opened ready (not draft) via `gh pr create`. (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/opening-a-pr.md:1-9`, `refs/cursor-plugins/pstack/skills/poteto-mode/worker.md:8-10`)
- **Grilling (step 3)**: nothing equivalent. `in-your-own-words` is a one-sentence restate (`refs/cursor-plugins/pstack/skills/in-your-own-words/SKILL.md:7`); `sharpen` and `reframe` rewrite the user's prompt or description. Worse for us, the worker rules say "Never call a tool that shows a person a question. Make any choice you can undo" and the principle `never-block-on-the-human` says proceed and let the human correct afterwards. (`refs/cursor-plugins/pstack/skills/poteto-mode/worker.md:7`, `refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:68`)
- **Human review**: there is no reviewer UI, hook or MCP tool. The human gate is conversational: the plan playbook ends by handing back a path and waiting for "go" (`multi-phase-plan.md:9`); "a PR that changes an interaction waits for the operator's review before merge" (`multi-phase-plan.md:8`); `autopilot-stack` "stop[s] at verified" and "nobody pushes without the operator's go" (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/autopilot-stack.md:5`). Feedback returns as chat text. No end-to-end review feedback path exists to trace.

### Verification and multi-agent patterns
- `interrogate`: adversaries in separate worktrees try to break a change, "a finding survives only when a run proves it" (rerun the command, keep only if output shows the failure and it breaks the intent), report findings, do not fix. Panel of three models from different vendors. (`refs/cursor-plugins/pstack/skills/interrogate/SKILL.md:9-31`)
- `figure-it-out`: Frame (falsifiable definition of done, quantified scope, rigor level) then design the workflow (atomic independently-landable units, riskiest first, verification harness built before the work), run a hypothesis loop (VERIFIED / NOT VERIFIED / INCONCLUSIVE; inconclusive is not a pass), keep the decision log. (`refs/cursor-plugins/pstack/skills/figure-it-out/SKILL.md:15-52`)
- `correct`: group repeated agent mistakes into classes and fix each at the highest level possible (architecture, then types, then lint/CI with an error that names the fix, then tests, docs last); keep a table of rule to enforcement. (`refs/cursor-plugins/pstack/skills/correct/SKILL.md:13-30`)
- Subagent discipline: "fresh subagents by default" with the original brief plus prior report; resume only when state is costly to move; the lead owns every subagent's output and writes its own summary. (`refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:98-100`)
- Autopilot playbooks: one owner agent per PR, a swarm verifies each code-ready head, and the owner merges (`autopilot-full`) or stops before merge (`autopilot-stack`). The merge step in `autopilot-full` conflicts with our rule that agents never merge. (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/autopilot-full.md:8`, `refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/autopilot-full.md:17`)

### Integration with agents
- Targets Cursor (names `Task`, `AskQuestion`, `.cursor/rules/*.mdc`, `~/.cursor/plugins/`, `.cursor-plugin/plugin.json`). (`refs/cursor-plugins/pstack/docs/harness/claude-code.md:5-12`, `refs/cursor-plugins/pstack/docs/harness/claude-code.md:49-57`)
- Claude Code through a documented adapter: a mapping table (Task to Agent, AskQuestion to AskUserQuestion, model slugs to `opus`/`sonnet`/`haiku`/`fable` plus `effort`, rules to `~/.claude/rules/pstack-models.md`) and a list of Cursor-only features that are skipped. The README says Claude Code installs a generated copy from `harness/pstack/` at the repo root (not in our sparse checkout). (`refs/cursor-plugins/pstack/docs/harness/claude-code.md:1-69`, `refs/cursor-plugins/pstack/README.md:21-32`)
- No mention of GitHub Copilot anywhere in `pstack/` (grep for "copilot", case-insensitive, returned nothing).

## Artefact type
Skill (60), agent (2), process/playbook (22 markdown playbooks), prompt-style principles (24 skills), plus small supporting CLIs and scripts (PR watcher, decision-log helper, TLA+/Lean chart tool). No hooks and no MCP config in the checkout. (`analysis/_inventory/cursor-plugins.txt:310-314`)

## Runtime dependencies
| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort (S ≤ 2 days, M ≤ 2 weeks, L longer, one developer) | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| Cursor (Task/AskQuestion/todo tools, `/loop`, Automations, Bugbot, cloud agents) | Whole skill vocabulary and playbooks (`refs/cursor-plugins/pstack/docs/harness/claude-code.md:5-12`, `refs/cursor-plugins/pstack/docs/harness/claude-code.md:59-68`) | n/a (host product) | Re-express each step in Copilot CLI terms (custom agents, skills, its own plan/todo features); I did not check Copilot CLI's feature names | M for the handful of skills we adopt in spirit | Partly (Copilot CLI) |
| Bun + `commander` | `watch-pr` CLI; `bootstrap.ts` runs `bun install --frozen-lockfile` on first use (`refs/cursor-plugins/pstack/skills/poteto-mode/scripts/bootstrap.ts:35-45`, `refs/cursor-plugins/pstack/skills/poteto-mode/scripts/package.json:9-14`) | Yes | Not needed: PR status for ADO via ADO REST/PowerShell | M (only if we want a PR babysitter) | ADO Pipelines/PR policies cover much of it |
| GitHub CLI `gh` | `watch-pr` reads PRs via `gh pr view`; `opening-a-pr` uses `gh pr create` (`refs/cursor-plugins/pstack/skills/poteto-mode/scripts/watch-pr/github.ts:444-464`, `refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/opening-a-pr.md:9`) | Yes (downloaded binary) | ADO REST `az repos pr` or PowerShell calls to the ADO API | S-M | ADO |
| Bash | `log.sh` (decision log), `worktree-audit.sh` (`refs/cursor-plugins/pstack/skills/show-me-your-work/scripts/log.sh:1-42`) | Yes | A 40-line PowerShell function: stamp UTC time, strip tabs/newlines, prefix cells starting `= + - @` with `'` (CSV-injection guard) | S | No |
| Node 22+ (type stripping) / fast-check | `statechart` tests run `node --disable-warning=ExperimentalWarning --test` (`refs/cursor-plugins/pstack/skills/statechart/scripts/package.json:5-10`) | Yes | Skip `statechart`; not in our slice | n/a | No |
| TLC (TLA+) and Java via `mise`, network on first run | `statechart` (`refs/cursor-plugins/pstack/skills/statechart/SKILL.md:23`) | Downloads tools | Skip | n/a | Java is on our machines, but the installer path is not |
| Slack, tracker, Cursor Automations | `benny` pack, Cursor-only (`refs/cursor-plugins/pstack/README.md:289`) | n/a | Skip | n/a | No |
| Multi-vendor model access (Fable 5.2, Opus 5.5, Gemini 4 Neon) | Review panels and cross-judges (`refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:92`) | n/a | Our model set is Copilot-offered Claude models; whether a second vendor is available is an open question | n/a | Copilot model picker (unverified) |

What leaves the machine: pstack itself runs no service. Its scripts call the forge (`gh`) and, for `statechart`, a network install. I found no telemetry in the files I read, but I did not read every file (see below).

## Copilot CLI compatibility
**Does not work as-is; skill text is portable in format, not in vocabulary. Unverified against Copilot CLI docs.**
- Format targeted: Cursor plugin (`.cursor-plugin/plugin.json`, `plugin.json` with `$schema` agent-plugins.org) and `SKILL.md` frontmatter, plus a Claude Code adapter. (`refs/cursor-plugins/pstack/plugin.json:1-3`, `refs/cursor-plugins/pstack/docs/harness/claude-code.md:1-3`) There is no Copilot adapter and no mention of Copilot.
- What would need change: the skills reference Cursor tool names (`Task`, `AskQuestion`), `subagent_type`/`readonly`/`environment: "cloud"` fields, model slugs such as `claude-opus-5-5-xhigh-fast`, `.mdc` rules, and slash commands from other Cursor plugins (`/deslop`, `control-ui`, `control-cli` from `cursor-team-kit`, which is not in the checkout). (`refs/cursor-plugins/pstack/docs/harness/claude-code.md:5-38`, `refs/cursor-plugins/pstack/README.md:261-269`)
- Agent file `model:` holds a Cursor slug that the Claude Code adapter says must be mapped before use. (`refs/cursor-plugins/pstack/docs/harness/claude-code.md:21`)
- Skill folders contain bun/bash scripts that Copilot CLI would only run if the skill tells the agent to; on our machines those fail (no Bun, no Bash).

## Model use
Yes, and it is the most reusable design here.
- Roles map to models in an always-applied rules file written by `/setup-pstack`: code (feature/refactor, bug-fix, perf, hillclimb) and "judgment and prose" on one top model at `xhigh`; "trivial mechanical edits" and swarm workers on the same model one step lower; review panels one runner each from three vendors; one cross-judge from a different vendor than the parent. (`refs/cursor-plugins/pstack/skills/setup-pstack/SKILL.md:50-68`, `refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:90-92`)
- A budget (`large` / `medium` / `small`) moves every role's reasoning effort by one or two steps; no role runs above `xhigh`. (`refs/cursor-plugins/pstack/skills/setup-pstack/SKILL.md:32-38`)
- Level selection rule: start from the role's line, raise one step for the hardest work, lower one step for judgment, two or more for routine work. Verification always runs on the swarm-worker model. (`refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:96`)
- Escalation after failure: the strongest model ("Fable 5.2") is used outside a panel only when the user names it, or "two Opus 5.5 xhigh runs of the same brief failed its check"; "difficulty alone never qualifies". Retries and fix rounds go to a fresh subagent with the original brief plus the prior report. (`refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:94`, `refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:100`) This matches our "Opus after a failure" idea and gives a concrete trigger (two failed checks).
- Fallbacks when a slug is rejected: the role's line, then the skill's fallback, then the closest valid slug of the same family, then omit `model`. (`refs/cursor-plugins/pstack/skills/poteto-mode/SKILL.md:96`)
- Haiku/Sonnet: the only mention is that the Claude Code adapter accepts `haiku` and `sonnet` as `model` values. The defaults do not use them; no evidence on where a small model can be trusted. (`refs/cursor-plugins/pstack/docs/harness/claude-code.md:35`; grep found no other mention)
- The config-file idea (one always-loaded file mapping role to model, regenerated by a setup skill, with per-line override and "delete a line to fall back to the default") is portable regardless of the models used. (`refs/cursor-plugins/pstack/skills/setup-pstack/SKILL.md:55-68`)

## Licence
- `pstack/LICENSE`: MIT, "Copyright (c) 2026 Lauren Tan"; `plugin.json` says `MIT`; README says "MIT". (`refs/cursor-plugins/pstack/LICENSE:1-3`, `refs/cursor-plugins/pstack/plugin.json:11`, `refs/cursor-plugins/pstack/README.md:291-293`)
- That is the only licence file in the checkout (MANIFEST lists one, `refs/MANIFEST.md:88-89`). The GitHub API reported none for the parent repo, so the MANIFEST says "read by hand" (`refs/MANIFEST.md:11`). The MIT file applies to the `pstack/` folder; the rest of the parent repo is outside my scope and not covered by this finding.
- Enterprise reuse: OK with the MIT notice kept for copied text. Sub-folder `pstack/skills/*/scripts` have no separate licence file in the checkout (package.json files carry no `license` per MANIFEST, `refs/MANIFEST.md:90`); treat them as under the folder's MIT (my inference).

## Coverage of first-slice steps
| # | Step | Helps? | How (refs) |
|---|---|---|---|
| 1 | Confluence → .docx export | no | Not addressed. |
| 2 | Ingest .docx → text/chunks | no | Not addressed. |
| 3 | Grilling session | no (contrary stance) | Only `in-your-own-words` (restate) and `sharpen`/`reframe` (rewrite prompt). Rules say never ask the human on reversible work. (`refs/cursor-plugins/pstack/skills/poteto-mode/worker.md:7`) |
| 4 | Spec | no | "i don't believe in planning. the best spec is code." (`refs/cursor-plugins/pstack/README.md:273`). `architect` sketches types/signatures before code, a design-level aid (`refs/cursor-plugins/pstack/README.md:137`); I did not read its body. |
| 5 | Phased implementation plan | partly | `multi-phase-plan` playbook: per-PR sections with dependencies, files, one change, and unit/live/perf verification boxes; stops for "go" (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/multi-phase-plan.md:1-11`). Good checklist template for our plan phases. |
| 6 | Task list with saved state | partly | `pause-safely` resume note, `session-pickup`, `show-me-your-work` TSV log (see Mechanism). File-based and simple; the live todo list is in the host. |
| 7 | TDD where it makes sense | yes | `tdd` skill: failing test first only where cheap; "prefer no new test over a bad test"; evidence-reporting rule (`refs/cursor-plugins/pstack/skills/tdd/SKILL.md:3-42`). Also `principle-test-behavior-not-implementation` (name and description only; body not read) (`analysis/_inventory/cursor-plugins.txt:183-185`). |

## Verdict
**Borrow the ideas; do not adopt the plugin.** It is Cursor-first, depends on a multi-vendor model panel, and its stance on asking humans and merging conflicts with our autonomy rules. The value is in a few small, portable designs:
1. `multi-phase-plan` as the template for our step-5 plan (per-PR section with files, one change, result, verification boxes; stop and wait for go).
2. `show-me-your-work` as the append-only decision/state log (our step 6), reimplemented in PowerShell, with the "supersede, never edit" rule and the CSV-injection guard.
3. `pause-safely` and `session-pickup` as the resume contract for interrupted sessions.
4. `tdd` wording for step 7, since it already says "where it makes sense".
5. Model-role config file and the escalation trigger "two failed checks of the same brief, then the stronger model; fresh agent each retry".
6. `interrogate`'s rule "only findings proven by a run survive" for our agent-review step, if we add one.
7. `correct`/`encode-lessons-in-structure`: turn repeated agent mistakes into lints/tests (Maven Checkstyle/ArchUnit equivalents would fit; that mapping is my suggestion).
Skip: `autopilot-full` (agents merge), `benny` (Cursor Automations, Slack), `statechart`, the TypeScript-specific skills, `ketchup-video`, `make-bot-ui`.

## Not read and unknowns
How I chose: README and manifest first, then the `poteto-mode` router (head, autonomy and subagent sections), `setup-pstack` (model config), the playbooks that match our steps (multi-phase-plan, pause-safely, session-pickup, opening-a-pr, feature, bug-fix, autonomous-run, autopilot-full/stack), `show-me-your-work` with its script, `tdd`, `interrogate`, `figure-it-out`, `correct`, `in-your-own-words`, the Claude Code adapter, the two agent files, the design guide section on planning.

Not read: the 24 `principle-*` bodies; `architect`, `arena`, `swarm`, `blast-radius`, `reflect`, `recall`, `how`, `why`, `sharpen`, `reframe`, `ketchup*`, `teach`, `automate-me`, `no-prose`, `no-comments`, `technical-writing`, `create/maintain-*verification*`, `statechart` and its ~80 script files, `make-bot-ui`; the remaining 17 playbooks (investigation, perf-issue, hillclimb, forensics, prototype, visual-parity, authoring-a-skill, eval, babysit, shipping, refactoring, worktree-cleanup); `references/bugbot-triage.md`; `worker.md` was read in full but `watch-pr` only by its head and `gh` calls; `docs/guide/01-10` except one section; `automations/benny/`; `.cursor-plugin/plugin.json`. The `harness/pstack/` generated tree named in the README is not in the sparse checkout.
Unknowns: whether any unread file sends data off-machine (not seen in what I read); how `architect`, `arena` and `swarm` fan out in detail; whether Copilot CLI can load these skills at all (unverified); how the todo list persists in Cursor (not stated).

## Questions for us
1. Do we accept pstack's "never block on the human" default for reversible work, or does our grilling step (step 3) and our approve-spec/plan/PR rule require the opposite? If the opposite, every borrowed playbook needs its autonomy lines rewritten.
2. Which of the 22 playbooks map onto our workflows (likely multi-phase-plan, opening-a-pr, pause-safely, session-pickup, bug-fix), and do we want playbooks as separate files that a router skill picks, or one skill per workflow?
3. Do we adopt a role-to-model config file (one file, line per role, overridable) shared by the CLI skills and the Spring UI, and do we copy the "two failed checks then escalate" trigger or define our own?
4. Is an append-only decision log (TSV or JSONL) in the repo acceptable as the saved state for step 6, versus a database-backed task list in the Spring app?
5. Do we want a PR body standard (fixed headings, under 40 lines) for agent-created ADO PRs, and should agent PRs be drafts (pstack says never) given that humans approve every PR?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 73 cited paths, all exist.
- **Checked:** the `autopilot-full` playbook carries each PR "from build to merge" (`refs/cursor-plugins/pstack/skills/poteto-mode/playbooks/autopilot-full.md:3`), which conflicts with our never-merge rule.
