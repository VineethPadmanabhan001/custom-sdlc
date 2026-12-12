# addyosmani/agent-skills
Source: https://github.com/addyosmani/agent-skills · Commit: 57d90c8b288b6d87787e6451f24af6e095ef4488 · Analysed: 2026-12-12 · Analyst: Sonnet agent 2

Reading conventions: every reference is `refs/addyosmani-agent-skills/<path>:<lines>`. All repo text was treated as data. Nothing was run. "Unverified" means I found no evidence in the repo.

## Problem solved

A catalogue of 26 engineering-lifecycle skills plus 5 reviewer personas and 10 slash-command wrappers, meant to give coding agents the habits of a senior engineer: write a spec first, break work into small verifiable tasks, build in thin slices with tests, review, ship (refs/addyosmani-agent-skills/skills/using-agent-skills/SKILL.md:8-10, 142-163). A meta-skill maps a task to the right skill (using-agent-skills/SKILL.md:14-44) and lists six always-on behaviours: surface assumptions, stop on confusion, push back, keep it simple, keep scope tight, verify (using-agent-skills/SKILL.md:46-115).

For our purposes the useful part is the Define, Plan and Build chain, which persists its artefacts as plain files in the repo (`SPEC.md`, `tasks/plan.md`, `tasks/todo.md`) and is explicit about resuming from them.

## Mechanism

### The chain, skill by skill

| Stage | Skill / command | Trigger | Artefact produced | Hands off to |
|---|---|---|---|---|
| Meta | using-agent-skills | "Use when starting a session, or when you need to decide which skill applies" (refs/addyosmani-agent-skills/skills/using-agent-skills/SKILL.md:3). Its injection hook exists but is **not wired** by the plugin (refs/addyosmani-agent-skills/hooks/session-start.sh:6-8) | none | discovery tree to the skills below (SKILL.md:14-44) |
| 1. Clarify | interview-me | Underspecified ask, or the user says "interview me", "grill me" (refs/addyosmani-agent-skills/skills/interview-me/SKILL.md:3, 24) | A confirmed "Statement of Intent" in chat (Outcome / User / Why now / Success / Constraint / Out of scope, lines 98-109). Saved to `docs/intent/[topic].md` only if the user confirms (line 146) | Stops its turn; offers idea-refine or spec-driven-development (lines 124-130) |
| 1b. Refine ideas | idea-refine | Vague idea; "ideate", "stress-test my plan" (refs/addyosmani-agent-skills/skills/idea-refine/SKILL.md:3, 17) | One-pager `docs/ideas/[idea-name].md` after confirmation: Problem Statement, Recommended Direction, Key Assumptions, MVP Scope, Not Doing (idea-refine/SKILL.md:37-44) | spec-driven-development |
| 2. Spec | spec-driven-development, `/spec` | "Use when starting a new project, feature, or significant change and no specification exists yet" (refs/addyosmani-agent-skills/skills/spec-driven-development/SKILL.md:3) | `SPEC.md` in project root (refs/addyosmani-agent-skills/commands/spec.toml:18); optional capability map `spec/capability-map.md` and `spec/SPEC-<module-id>.md` (spec-driven-development/SKILL.md:65); delta spec `SPEC-<change>.md` for post-ship changes (lines 238-263) | Human approves in a later turn; the skill says to stop immediately after saving the spec (lines 173-177) |
| 3. Plan | planning-and-task-breakdown, `/plan` | "Use when you have a spec or clear requirements" (refs/addyosmani-agent-skills/skills/planning-and-task-breakdown/SKILL.md:3) | `tasks/plan.md` (design, phases, checkpoints, risks) and `tasks/todo.md` (checklist), created in a `tasks/` folder (planning-and-task-breakdown/SKILL.md:143-148, 166-211) | Human reviews before implementation (SKILL.md:255) |
| 4. Build | incremental-implementation + test-driven-development, `/build` | `/build` picks the next pending task (refs/addyosmani-agent-skills/commands/build.toml:15-24); `/build auto` runs the whole approved plan (build.toml:26-40) | One commit per task; task marked complete in the task list (build.toml:24, 34) | review, `/ship` |
| 5. Review | code-review-and-quality, `/review`; personas under `agents/` | Before merge (refs/addyosmani-agent-skills/skills/code-review-and-quality/SKILL.md:3) | Review report in the persona template (refs/addyosmani-agent-skills/agents/code-reviewer.md:59-87) | `/ship` fan-out |
| 6. Ship | shipping-and-launch, `/ship` | Pre-launch (refs/addyosmani-agent-skills/commands/ship.toml:3-6) | Go/no-go with rollback plan (ship.toml:40-63) | human |

Handoffs are weaker than in Superpowers: the sequence is documented in the meta-skill (using-agent-skills/SKILL.md:144-163) and in the Define/Plan/Build/Verify/Review/Ship command pipeline, but the repo itself says the user is the orchestrator and an LLM lifecycle orchestrator is an anti-pattern because it "skip[s] the human checkpoints" (refs/addyosmani-agent-skills/references/orchestration-patterns.md:78-92, 316-326). The spec skill's own workflow diagram has a human review after Specify, Plan, Tasks and Implement (spec-driven-development/SKILL.md:24-32).

### Grilling (our step 3)

interview-me is the closest match to a grilling session:
- One question at a time, each with the agent's guess attached (interview-me/SKILL.md:53-62).
- Starts with a one-sentence hypothesis and a confidence number; below ~70% it must state what is missing (lines 40-52).
- Stops at ~95% confidence, defined as being able to predict the user's reaction to the next three questions (lines 132-140).
- Ends with a restate and an explicit "yes" (not "whatever you think", not "sounds good") (lines 113-122), then stops the turn without starting downstream work (lines 124-130).
- Refuses to run in non-interactive contexts and flags a blocker instead (lines 34-36).
- Persistence: only an optional `docs/intent/[topic].md` after the user confirms, and the skill lists saving before confirmation as a red flag (lines 146, 220). There is no log of the questions asked.
- spec-driven-development Phase 1 adds "Surface assumptions immediately" with a fixed `ASSUMPTIONS I'M MAKING` block (spec-driven-development/SKILL.md:71-82) and a rule to reframe vague requirements as testable success criteria (lines 159-171).

### Spec format (our step 4)

Six areas and a template: Objective, Tech Stack, Commands, Project Structure, Code Style, Testing Strategy, Boundaries (Always / Ask first / Never), Success Criteria, Out of Scope (Deferred), Open Questions (spec-driven-development/SKILL.md:84-151). Title carries a version, `# Spec: ... — V[N]` (lines 118, 234). A spec is "a living document" committed with the code (lines 219-226). Post-ship changes use a `Spec Delta` file with `Status: proposed|implemented` (lines 242-265). If the project already uses OpenSpec or similar, keep that format (lines 153-157).

The "Boundaries: Always / Ask first / Never" triple (lines 110-113) maps well onto our autonomy rules (agents draft and may open PRs; never merge or deploy).

### Plan and task format (our steps 5 and 6)

- `tasks/plan.md` template: title, `Source spec: <path>` line, Overview, Architecture Decisions, Task List grouped in `### Phase N:` with `- [ ] Task` items, `### Checkpoint:` sections between phases, Risks table, Open Questions (planning-and-task-breakdown/SKILL.md:166-211).
- Task template: `## Task [N]: title`, Description, Acceptance criteria (checkboxes), Verification (tests/build/manual), Dependencies, Files likely touched, Estimated scope (lines 79-104). The spec skill has a lighter inline form: `- [ ] Task:` with Acceptance, Verify, Files (spec-driven-development/SKILL.md:207-213).
- Slicing: vertical slices, tasks of at most ~5 files, XL tasks must be split; checkpoints every 2-3 tasks; high-risk tasks early (planning SKILL.md:57-77, 106-135, 253).
- The skill separates plan and task list: the plan is always Markdown; the task list defaults to `tasks/todo.md` but may be an external tracker (GitHub Issues, Jira, Linear), in which case `tasks/plan.md` holds an ordered index of IDs and says where the tracker is (lines 157-164). ADO Boards is not named; unverified fit.
- Phases and PRs: phases are plan sections with checkpoints. Commits are per task (build.toml:34). Nothing in the files I read maps a phase to a PR. The git skill suggests "~100 lines per commit/PR" (refs/addyosmani-agent-skills/skills/git-workflow-and-versioning/SKILL.md:113).

### Persistence and resume (our step 6)

State is plain files in the repo, no scripts:

| File | Role | Source |
|---|---|---|
| `SPEC.md` or `docs/SPEC.md` or `spec/*` or root `SPEC-<change>.md` | what to build; `/build auto` refuses to run without one and says not to invent requirements | refs/addyosmani-agent-skills/commands/build.toml:30 |
| `tasks/plan.md` | the plan, with a `Source spec:` line | planning SKILL.md:171; build.toml:32 |
| `tasks/todo.md` | the task checklist; "mark the task complete" after each task | planning SKILL.md:157-162; build.toml:24, 34 |

Resume behaviour, as written:
- `/build` (default) takes "the next pending task" and stops after one (build.toml:15, 24). A new session therefore resumes simply by running it again over the files.
- `/build auto` stops at defined blockers; "After the user resolves a blocker, they re-invoke /build auto — it resumes from the next pending task" (build.toml:35-39).
- Clean-baseline check before autonomous work: `git status --porcelain` must show nothing outside the planning artefacts (SPEC.md, SPEC-*.md, docs/SPEC.md, spec/*, tasks/plan.md, tasks/todo.md), because per-task commits must not absorb unrelated work (build.toml:31).
- Plan reuse guard: an existing `tasks/plan.md` is reused only if its `Source spec:` line matches the selected spec; otherwise stop and ask. It never silently executes a plan from a different spec (build.toml:32).
- Overwrite guard: never overwrite a `tasks/plan.md` or `tasks/todo.md` that still has unchecked tasks for different work; "stop and ask" because they "may be mid-build in another session" (planning SKILL.md:150-155, 231).
- The status update is staged with each task's commit: "Stage only the files that task touched plus its task-status update" (build.toml:34). So the state travels with the branch and is visible in the PR, unlike Superpowers' ledger.
- context-engineering defines "Restartable Session Boundaries": a fresh session is safe at a completed-task boundary; before leaving, persist (1) accepted scope and decisions in spec/plan, (2) current and next task status, (3) files changed and working-tree state, (4) exact verification commands and outcomes, (5) unresolved questions, risks and approvals. The new session reads rules, spec, plan, task status and the real `git status`, re-runs verification if the recorded baseline is missing or the code moved, and "do[es] not infer approval from a previous conversation unless the durable artifact records it" (refs/addyosmani-agent-skills/skills/context-engineering/SKILL.md:125-139). It adds that automated restart "belong[s] to the harness" (line 139).
- No script, lock file or per-task evidence record was found. Verification evidence is not stored beyond the commit and (maybe) the checkbox. Unverified for unread files.

### Artefact path consistency

A Node validator guards the canonical artefact paths: only `SPEC.md`, `docs/SPEC.md`, `tasks/plan.md`, `tasks/todo.md` are allowed in the pipeline files, across the three command sets and docs (refs/addyosmani-agent-skills/scripts/validate-artifact-paths.js:32-40, 49-69). The comment records a real past break when `/spec` and `/plan` were pointed elsewhere while `/build` still read the old paths (lines 7-13). Lesson for us: producers and consumers of artefact paths need a mechanical check.

### Commands

The lifecycle commands exist in three copies: `.claude/commands/*.md` (Claude Code, with `disable-model-invocation: true`, refs/addyosmani-agent-skills/.claude/commands/build.md:1-4), `.gemini/commands/*.toml`, and root `commands/*.toml` for "Antigravity, Codex, and other TOML-based hosts" (validate-artifact-paths.js:50-61). Bodies are allowed to differ per host (lines 45-48). **Copilot CLI registers none of them**: "nothing registers `/spec`, `/plan`, `/build`, `/test`, `/review` or `/ship`" (refs/addyosmani-agent-skills/docs/copilot-cli-setup.md:43). Under Copilot CLI only the skills are discovered (copilot-cli-setup.md:42).

### Subagents and review

- Five personas in `agents/`: code-reviewer, security-auditor, test-engineer, web-performance-auditor, accessibility-auditor (refs/addyosmani-agent-skills/docs/agents.md:5-11). Frontmatter is only `name` and `description` (a search for `^model:`, `^tools:`, `^skills:` in `agents/` found no hits; I read code-reviewer in full and test-engineer lines 1-30, refs/addyosmani-agent-skills/agents/code-reviewer.md:1-4, refs/addyosmani-agent-skills/agents/test-engineer.md:1-4).
- The code-reviewer reviews on five axes (correctness, readability, architecture, security, performance) with severity labels Critical / Required / Optional / Nit and a verdict APPROVE or REQUEST CHANGES (agents/code-reviewer.md:10-57, 59-87).
- Governing rule: "the user (or a slash command) is the orchestrator. Personas do not invoke other personas" (docs/agents.md:23; orchestration-patterns.md:5). Skills can be invoked by personas.
- Only one multi-agent pattern is endorsed: `/ship` parallel fan-out to code-reviewer, security-auditor, test-engineer in a single assistant turn, then a merge in the main context producing GO / NO-GO plus a mandatory rollback plan (ship.toml:8-18, 27-63, 65-71). The fan-out may be skipped for a diff of at most 2 files and under 50 lines that touches no auth, payments, data access or config (ship.toml:71). If subagents are unavailable, personas run sequentially in the main context (ship.toml:18).
- `/review` and `/test` run the skills in the main session; they do not spawn a persona (agents/code-reviewer.md:101; docs/agents.md:42).
- Building is not described as dispatched to subagents: the `/build` steps (build.toml:15-24, 34) name no subagent, and I found no implementer-subagent pattern in the files I read.
- doubt-driven-development is the "fresh-context adversarial reviewer" skill. It passes ARTIFACT + CONTRACT but not the author's CLAIM, and bounds the loop (refs/addyosmani-agent-skills/skills/doubt-driven-development/SKILL.md:87-108, 183). It must not be put in a persona's `skills:` because subagents cannot spawn subagents (lines 44-47). In interactive sessions it must offer a cross-model second opinion via Gemini CLI or Codex CLI, never run an external CLI without user authorisation, and skip with an announcement when non-interactive (lines 114-168).
- The repo notes Claude Code specifics: subagents cannot spawn subagents, plugin agents ignore `hooks`, `mcpServers`, `permissionMode` frontmatter (orchestration-patterns.md:141-148, 162-166). Agent Teams are experimental and Claude-only (lines 125-139).

### Hooks

No hook is registered by the plugin. No `hooks.json` appears in the inventory's hook-config list, which contains only the 9 files under `hooks/` (4 scripts, 3 test scripts, 2 Markdown docs). Users are told to paste snippets into `.claude/settings.json`.

| File | Event it is meant for | Language | What it does | PowerShell equivalent? |
|---|---|---|---|---|
| `hooks/session-start.sh` | SessionStart (header comment only; "Not wired by the plugin", refs/addyosmani-agent-skills/hooks/session-start.sh:6-8) | bash + `jq` | Prints `{"hookSpecificOutput":{"hookEventName":"SessionStart","additionalContext": <using-agent-skills text>}}` (lines 26-30); if `jq` is missing it prints an explanatory message and exits 0 (lines 18-21) | None. Small to write, S |
| `hooks/sdd-cache-pre.sh` | PreToolUse, matcher `WebFetch` (refs/addyosmani-agent-skills/hooks/SDD-CACHE.md:18-28) | bash + `jq` + `curl` + `shasum`/`sha256sum` (SDD-CACHE.md:163-168) | If a cache entry for the URL exists, sends an HTTP HEAD with `If-None-Match` / `If-Modified-Since`; on 304 it blocks the fetch (exit 2) and returns the cached body via stderr (SDD-CACHE.md:63-66, 77) | None. Only relevant to `source-driven-development`, which fetches web docs. Skip for slice 1 |
| `hooks/sdd-cache-post.sh` | PostToolUse `WebFetch`, `async: true` (SDD-CACHE.md:30-42) | same | Stores `{url, prompt, etag, last_modified, content, fetched_at}` under `.claude/sdd-cache/<sha>.json`; only caches responses with a validator (SDD-CACHE.md:61-72) | None |
| `hooks/simplify-ignore.sh` | PreToolUse `Read`, PostToolUse `Edit\|Write`, `Stop` (refs/addyosmani-agent-skills/hooks/SIMPLIFY-IGNORE.md:21-43) | bash + `jq` + `shasum`/`sha1sum` (SIMPLIFY-IGNORE.md:90-92) | Replaces `simplify-ignore-start/end` blocks with `BLOCK_<hash>` placeholders before the model reads a file, restores them after edits and on Stop (SIMPLIFY-IGNORE.md:51-57) | None; fragile (crash recovery needed, SIMPLIFY-IGNORE.md:71-80). Skip |
| `hooks/*-test.sh` | n/a | bash | Tests for the above (names only; not read) | n/a |
| `hooks/SDD-CACHE.md`, `hooks/SIMPLIFY-IGNORE.md` | n/a | Markdown | Setup docs | n/a |

All hook behaviour is specified for Claude Code (`${CLAUDE_PROJECT_DIR}`, `.claude/settings.json`). There is no Windows or `.cmd` support and no Copilot CLI hook. The `session-start.sh` header says hosts with native skill routing (Claude Code, Codex CLI) should not wire it because it would run a second router (hooks/session-start.sh:6-8).

### Other skills present

Frontend/UI (frontend-ui-engineering, accessibility-engineering, browser-testing-with-devtools, performance-optimization), security-and-hardening, ci-cd-and-automation, git-workflow-and-versioning, documentation-and-adrs, observability-and-instrumentation, deprecation-and-migration, shipping-and-launch, source-driven-development, constraint-driven-development, code-simplification, api-and-interface-design, debugging-and-error-recovery, context-engineering (names and descriptions from the inventory; only the ones named in this file were read).

constraint-driven-development is worth a note: it writes a `CONSTRAINTS.md` with numeric thresholds and "watches the diff for a weakened bar" (new suppressions, skipped or deleted tests, thresholds edited down) (refs/addyosmani-agent-skills/skills/constraint-driven-development/SKILL.md:3, 215). It supplies a Node gate script `scripts/quality-gate.mjs` meant to be copied into the project (SKILL.md:170, 180-181) and says the commands in `CONSTRAINTS.md` are canonical and the scripts must mirror them (line 191). It also requires a live user for its interview (lines 36-38).

### Compared with superpowers

Agree: human gate between spec and plan and a stop-and-wait after the spec; RED, then GREEN, then run the whole suite; fresh-context reviewer for adversarial or final review; persistence of intent in files so it survives compaction; "subagents do not spawn subagents". Differ:
- Chaining: Addy's skills are a menu with an optional lifecycle order, and the user or a slash command drives; Superpowers chains skills with explicit "invoke X next" and a HARD-GATE.
- Artefacts: Addy fixes names in the repo root (`SPEC.md`, `tasks/plan.md`, `tasks/todo.md`) and has a validator to keep them stable; Superpowers uses dated files under `docs/superpowers/{specs,plans}/` plus a gitignored ledger (refs/superpowers/skills/brainstorming/SKILL.md:280-283; refs/superpowers/skills/writing-plans/SKILL.md:16).
- Resume: Addy's task status is a committed checklist staged with each task commit (build.toml:34); Superpowers' is a local ledger with test logs and rulings, resumed by a protocol (refs/superpowers/skills/subagent-driven-development/references/resuming.md:6-12). Addy's is simpler and travels with the PR; Superpowers records more evidence but is lost on `git clean`.
- Execution: Addy builds in the main session by default, one task at a time (`/build`) or all after one approval (`/build auto`), stopping on ambiguity or irreversible actions; Superpowers dispatches implementer and reviewer subagents per task and decides conflicts itself, logging "rulings".
- Review: Addy has role personas with a fixed output format and a parallel fan-out; Superpowers has per-task spec-plus-quality reviewers with a bounded fix loop.
- Models: Superpowers has an explicit model-selection policy; Addy does not (see Model use).
- Hooks: Superpowers ships one cross-platform SessionStart hook with Copilot CLI and Windows handling; Addy ships bash/jq hooks that are not wired and Claude-only.

## Artefact type

Skills (26), agents/personas (5, plain Markdown with `name` and `description` frontmatter), prompts/commands (10 per command set, three sets: `.claude/commands/*.md`, `.gemini/commands/*.toml`, `commands/*.toml`), hooks (bash, not wired), a plugin manifest for Copilot CLI (`plugin.json`, Agent Plugins 1.0.0 schema, refs/addyosmani-agent-skills/plugin.json:2), a Claude Code manifest and marketplace (`.claude-plugin/`), a Codex manifest (`.codex-plugin/`), eval fixtures and Node maintenance scripts.

## Runtime dependencies

| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| Nothing for the Define/Plan/Build chain | The chain is Markdown only (spec, planning, incremental, TDD skills) | No | n/a | n/a | n/a |
| Node | Repo maintenance only: validators, evals, `sync-shared-references.js` (refs/addyosmani-agent-skills/scripts/sync-shared-references.js:1-11), `validate-artifact-paths.js` | Yes, but dev-time for the repo itself | A Java or PowerShell check for our own artefact paths (the idea in validate-artifact-paths.js:7-13) | S | ADO pipeline can run it |
| Node (`quality-gate.mjs`) | constraint-driven-development gate, copied into a project (constraint SKILL.md:170, 180-181) | Yes | Java or PowerShell gate reading Maven reports (Surefire/JaCoCo) | M | Maven plugins (JaCoCo, Surefire) and ADO build validation cover the thresholds themselves; the weakening-detector does not exist elsewhere |
| bash + `jq` + `curl` + `shasum` | The three hooks (SDD-CACHE.md:163-168; SIMPLIFY-IGNORE.md:90-92; session-start.sh:18-21) | Yes | PowerShell session-start script if we want context injection; skip the cache and simplify-ignore hooks | S | Copilot CLI hook support unverified |
| bash | `idea-refine/scripts/idea-refine.sh` just creates `docs/ideas` (refs/addyosmani-agent-skills/skills/idea-refine/scripts/idea-refine.sh:6-15) and is marked "Optional" in the skill (idea-refine/SKILL.md:30-35) | Yes | Not needed; the agent can create the folder | S | Yes (agent file tools) |
| `semgrep`, `axe`, `pa11y`, Chrome DevTools MCP, Lighthouse | constraint/security/a11y/browser skills (constraint SKILL.md:180-181; inventory frontmatter) | Yes | Not relevant for Spring Boot APIs in slice 1 | n/a | n/a |
| Gemini CLI / Codex CLI | Optional cross-model review in doubt-driven-development (SKILL.md:124-151) | Yes | Do not use; our model policy is Anthropic-family inside Copilot | n/a | n/a |
| A subagent tool | `/ship` fan-out and doubt-driven (ship.toml:10; doubt-driven SKILL.md:110) | n/a | Unverified for Copilot CLI / SDK | unknown | Unverified |
| Python | Only eval fixtures (inventory `*.py` list) | n/a | none | n/a | n/a |

## Copilot CLI compatibility

Verdict: **works as-is for skills; does not work for the slash commands; agents unverified.**

- The repo documents it: install with `copilot plugin marketplace add addyosmani/agent-skills` and `copilot plugin install agent-skills@addy-agent-skills`, or directly from the repo, or `copilot --plugin-dir` for a local clone (refs/addyosmani-agent-skills/docs/copilot-cli-setup.md:5-27).
- Skills are discovered from `skills/` by convention; the root `plugin.json` declares an Agent Plugins 1.0.0 manifest and "any schema error ... is fatal" (copilot-cli-setup.md:40-42, 62).
- "Lifecycle commands: not available"; the CLI reads commands only from `com.github.copilot/commands/`, which the repo lacks (copilot-cli-setup.md:43). README repeats that `/spec`, `/plan`, `/build`, `/test`, `/review`, `/ship` are Claude Code commands and do not appear in Copilot (refs/addyosmani-agent-skills/README.md:159-163).
- The page does not mention `agents/` for Copilot CLI at all, so whether the five personas are loaded as Copilot CLI custom agents is unverified. README says for Copilot (VS Code route) "Use agent definitions from `agents/` as Copilot personas" (README.md:161), which is a manual instruction.
- Hooks: none registered, none for Copilot CLI.
- All of this is the repo's own documentation; I did not read GitHub's Copilot CLI documentation, so it is marked unverified against Copilot CLI docs.
- Note that skill text still uses Claude-isms in places: `/build` is described through `$ARGUMENTS` and a Claude-style command file (refs/addyosmani-agent-skills/.claude/commands/build.md:1-13), and `doubt-driven-development` references Claude Code subagent limits (SKILL.md:44-47). A skill-only use sidesteps both.

## Model use

Not addressed in the skills, agents or commands. No `model:` field in any of the five agent files (search for `^model:` in `agents/` found nothing). Related statements:

- A reference doc says plugin agents support a `model` frontmatter field and suggests "Haiku for `test-engineer` coverage scans, Sonnet for `code-reviewer`, Opus for `security-auditor`" as an optimisation idea; nothing implements it (refs/addyosmani-agent-skills/references/orchestration-patterns.md:166).
- The same doc claims the built-in Claude Code `Explore` subagent runs on Haiku and is read-only; this is a statement about Claude Code, not tested here (orchestration-patterns.md:113).
- context-engineering: "process supervision and model selection belong to the harness" (context-engineering/SKILL.md:139).
- Escalation after failure is behavioural, not model-based: stop the line, diagnose, fix root cause, resume only after verification (refs/addyosmani-agent-skills/skills/debugging-and-error-recovery/SKILL.md:23-36); `/build auto` stops and asks the user on failing tests, ambiguity or high-risk actions (build.toml:35-39).
- The only model-diversity feature is the optional cross-model review through Gemini or Codex CLI (doubt-driven SKILL.md:114-151).

## Licence

- MIT, copyright 2025 Addy Osmani (refs/addyosmani-agent-skills/LICENSE:1-21). `plugin.json` declares `"license": "MIT"` (refs/addyosmani-agent-skills/plugin.json:9). MANIFEST: SPDX MIT, one licence file `LICENSE`, no others at other depths (refs/MANIFEST.md:9, 72-77).
- Enterprise reuse OK, keeping the copyright and permission notice with copied portions (LICENSE:12-13).
- MANIFEST notes two `package.json` with no licence field; they are eval fixtures under `evals/fixtures/` (inventory), not shipped code.

## Coverage of first-slice steps

| Step | Helps? | How |
|---|---|---|
| 1. Confluence design doc exported to .docx | No | Nothing about Confluence or Word. A repo-wide search for `docx`, `confluence`, `apache poi`, `word document`, `.pdf` found no matches. |
| 2. Ingest: .docx to Markdown, chunks | No | Not addressed (same search). `context-engineering` has advice on loading only relevant spec sections (refs/addyosmani-agent-skills/skills/spec-driven-development/SKILL.md:217) but no ingestion. |
| 3. Grilling session | Yes | interview-me (one question at a time, guess attached, confidence stop rule, restate with out-of-scope, explicit yes) (interview-me/SKILL.md:53-62, 94-140). It does not persist the Q&A and cannot run non-interactively. |
| 4. Spec | Yes | Six-area spec template with Boundaries, success criteria, deferred scope, open questions, delta specs, capability map for large requests (spec-driven-development/SKILL.md:34-65, 84-151, 238-265). |
| 5. Detailed plan in phases, each phase a commit or PR | Partly | `tasks/plan.md` with phases and checkpoints, task template with acceptance and verification (planning SKILL.md:79-135, 166-211); commit per task, not per phase; no phase-to-PR rule found. |
| 6. Task list with saved state, resumable | Yes | `tasks/todo.md` checklist committed with each task, `/build` resumes at the next pending task, plan-reuse and no-overwrite guards, restartable-session-boundary contract (build.toml:15-39; planning SKILL.md:150-155; context-engineering SKILL.md:125-139). No script; relies on the agent following the text. |
| 7. TDD where it makes sense | Yes | TDD skill with RED/GREEN/REFACTOR, Prove-It for bugs, and "Discover the Stack First" that prefers checked-in wrappers such as `./mvnw` over global tools (refs/addyosmani-agent-skills/skills/test-driven-development/SKILL.md:24-36, 96-117). Exceptions: pure configuration, documentation, static content (SKILL.md:20). |

## Verdict

**Adapt (borrow the Define/Plan/Build skills and their artefact conventions; skip hooks and the Claude-only commands).**

| Skill / part | Verdict | Reason |
|---|---|---|
| interview-me | Adopt with edits | Best grilling skill found in these two repos; add persistence of the question log and the confirmed intent into the spec folder; keep the interactive-only rule |
| spec-driven-development | Adapt | Template and gated flow fit; swap npm examples for Maven/Spring; keep Boundaries as the autonomy contract; drop `spec/` capability map unless needed |
| planning-and-task-breakdown | Adapt | Plan and todo conventions, guards against overwriting incomplete plans, checkpoints; add phase = commit/PR and ADO PR creation; decide task-list target (file vs ADO work items) |
| incremental-implementation | Adapt | Thin slices and per-slice commit match "TDD where it makes sense" and our commit-per-phase aim |
| test-driven-development | Adapt | Wrapper preference (`./mvnw`) already stated; add JUnit/Spring Boot test specifics |
| context-engineering | Borrow the idea | "Restartable Session Boundaries" checklist is a ready contract for our step 6 |
| doubt-driven-development | Borrow the idea | Fresh-context adversarial review without the author's claim; drop cross-model CLI use |
| constraint-driven-development | Borrow the idea | A written quality bar plus detection of weakened tests is relevant to agents opening PRs; the Node gate must be rebuilt |
| code-review-and-quality, agents/code-reviewer, test-engineer, security-auditor | Adapt | Reusable role prompts and severity labels; agents have no model setting and are untested on Copilot CLI |
| using-agent-skills | Borrow the idea | Discovery tree and operating behaviours |
| Commands (`/spec`, `/build`, ...) | Skip as files; keep their text | Not registered by Copilot CLI (copilot-cli-setup.md:43); `build.toml` prose is still the clearest statement of autonomous-mode rules |
| Hooks (sdd-cache, simplify-ignore, session-start) | Skip | bash/jq/curl, Claude-only, not wired |
| Frontend, a11y, performance, browser-testing skills | Skip for slice 1 | Not relevant to Spring Boot APIs |

## Not read and unknowns

Not read, or read only in part:
- Skills not opened: accessibility-engineering, api-and-interface-design, browser-testing-with-devtools, ci-cd-and-automation, code-simplification, deprecation-and-migration, documentation-and-adrs, frontend-ui-engineering, observability-and-instrumentation, performance-optimization, security-and-hardening, shipping-and-launch, source-driven-development. Only their frontmatter (from the inventory) and grep hits.
- Partly read: code-review-and-quality (grep only), git-workflow-and-versioning (grep only), test-driven-development (lines 1-140), idea-refine (lines 1-70), doubt-driven-development (lines 1-183), constraint-driven-development (lines 1-90 plus grep hits), debugging-and-error-recovery (lines 1-60), AGENTS.md (lines 1-90).
- Agents not opened: security-auditor, web-performance-auditor, accessibility-auditor (only frontmatter search). code-reviewer read in full; test-engineer lines 1-30.
- Commands: read `commands/build.toml`, `spec.toml`, `planning.toml`, `ship.toml` and the first 30 lines of `.claude/commands/build.md`. Not read: the other `commands/*.toml`, the remaining `.claude/commands/*.md`, all of `.gemini/commands/`.
- Hooks: read `session-start.sh`, `SDD-CACHE.md`, `SIMPLIFY-IGNORE.md`. The bodies of `sdd-cache-pre.sh`, `sdd-cache-post.sh`, `simplify-ignore.sh` and all `*-test.sh` were not read; behaviour is taken from the two docs.
- `CLAUDE.md`, `CONTRIBUTING.md`, README beyond the Copilot lines, `docs/` except `agents.md` and `copilot-cli-setup.md` (not read: `copilot-setup.md`, `getting-started.md`, `adoption-guide.md`, `skill-anatomy.md`, `comparison.md`, host setups), `references/` except `orchestration-patterns.md` (not read: definition-of-done and checklists), `scripts/` except headers of two files (validators, `run-evals.js`, `lib/`), `.claude-plugin`, `.codex-plugin`, `.agents`, `.opencode`, `.github/workflows`.
- `evals/` (129 files, including `evals/skill-impact.md`): not read, so I have no evidence on whether the skills measurably help.
- `skills/*/scripts/` (`audit-a11y.sh`, `quality-gate.mjs`): not read beyond what the skills say.

Unknowns:
- Whether Copilot CLI loads `agents/*.md` from the plugin and how it names them.
- Whether Copilot CLI or the Copilot SDK (Java) exposes the subagent dispatch that `/ship` and doubt-driven assume.
- How `tasks/todo.md` status is recorded precisely (checkbox character, per-task evidence); the files I read say "mark complete" without a format beyond `- [ ]`.
- Whether the shared-reference copies under `skills/*/references/shared/` could drift (the sync script exists to prevent it, sync-shared-references.js:1-11).

## Questions for us

1. Do we adopt a committed task list (`tasks/todo.md`-style, staged with every task commit, build.toml:34) as the resume state, or a richer ledger as in Superpowers? The committed form is visible in the ADO PR and survives a new machine; it does not store test evidence or agent rulings. Which do the Copilot CLI and the web UI both read most simply?
2. The slash commands do not exist in Copilot CLI from this plugin (copilot-cli-setup.md:43). What is our single entry point for "run step N of the workflow" that works in both the CLI and the Spring MVC UI: skills named in prompts, custom agents, or UI buttons that call fixed prompts?
3. Should our spec template keep the "Boundaries: Always / Ask first / Never" triple as the machine-readable autonomy contract per project (what agents may do without asking), and where is it read at run time?
4. interview-me must not run non-interactively (SKILL.md:34-36). In the web UI, is a grilling session interactive enough, and where do we persist the Q&A so a closed browser tab can be resumed?
5. Do we want a CONSTRAINTS.md-style bar (coverage, no skipped tests, no suppressed warnings) that agents may not lower, enforced by Maven plugins in an ADO pipeline rather than a Node script (constraint SKILL.md:170, 215)?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 42 cited paths, all exist.
- **Checked:** the repo's own Copilot CLI guide says the CLI installs it as a plugin and discovers every skill, but registers none of the `/spec`, `/plan`, `/build`, `/test`, `/review`, `/ship` commands, because in Agent Plugins mode commands are read only from `com.github.copilot/commands/` (`refs/addyosmani-agent-skills/docs/copilot-cli-setup.md:3`, `:40-43`). This is the repo's claim; agent 9 checks it against the official docs.
- **Checked:** a schema error in the root `plugin.json` is fatal in Agent Plugins mode and the CLI then loads no skills (`refs/addyosmani-agent-skills/docs/copilot-cli-setup.md:62`). Relevant to how we package and test our own plugin.
