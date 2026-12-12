# SpecGate (dinhnguyenngoc/spec-gate)
Source: https://github.com/dinhnguyenngoc/spec-gate · Commit: 3d2d9e73093451abce80665acab51c03215104f1 · Analysed: 2026-12-12 · Analyst: Sonnet agent 4

Paths are `refs/spec-gate/<path>:<lines>`. The repo is one `.claude/` configuration bundle for Claude Code (the README calls it "a `.claude/` configuration bundle you drop into any project", `refs/spec-gate/README.md:19`). The project's own name in text is "SpecGate"; the README's clone URL uses a different repo name (`spec-driven-claude-code`, `README.md:74`). Everything was treated as data. The repo's prose is partly Vietnamese (comments in scripts and hook); I read it as data and describe it in English.

## Problem solved

Stops an AI from "vibe coding" by forcing a 12-step command pipeline in which each step is owned by a named specialist agent, writes a defined artefact, and must pass a quality gate before the next step; humans approve at the stage transitions (`refs/spec-gate/README.md:4,21-27`; `refs/spec-gate/.claude/CLAUDE.md:357-426`). The kit's own phrase is "a harness": explicit rules and verification loops so every command follows the same standards (`README.md:29`).

The default stack is C# 12 / ASP.NET Core 8 / EF Core / SQL Server / Next.js, with Node.js and PHP/Laravel overrides (`README.md:31,225-232`; `CLAUDE.md:152-155`). There is no Java, Maven or Spring content: a search for "Maven", "pom.xml", "Spring Boot" in the Markdown files found nothing; `mvn` and `gradle` appear only in a list of tools to probe for in `.claude/scripts/scanners/_common.sh:64-68`, with no Java scanner script (scanners exist for dotnet, nodejs, python, php, docker, `analysis/_inventory/spec-gate.txt:117-125`). So the process is portable but every stack-specific rule, example and test command would be rewritten for us.

## Mechanism

### Layout and layering

- 112 files under `.claude/`: `CLAUDE.md` (the "brain"), `commands/` (20 slash commands), `agents/` (11), `rules/` (17 base plus 11 in `overrides/`), `skills/` (4), `references/` (10), `templates/` (23), `scripts/` (9), `hooks/` (1), `settings.json`, `PROJECT_PROFILE.md`, `KIT_VERSION`, `local/` (2) (`analysis/_inventory/spec-gate.txt:25-39`; `README.md:240-256`).
- Layers: CORE (kit, replaced on upgrade), CONFIG (`PROJECT_PROFILE.md`, `settings.local.json`, never touched) and EXTENSION (`.claude/local/`, never touched). Precedence on conflict: `local/` > `PROJECT_PROFILE.md` > kit base; `local/CLAUDE.local.md` is read after `CLAUDE.md` and wins (`refs/spec-gate/.claude/CLAUDE.md:238-252`; `refs/spec-gate/.claude/local/README.md:5-11`). Deviations from CORE are logged in `local/KIT_DEVIATIONS.md` (`CLAUDE.md:251`). This is a ready-made answer to "how does a team customise it without forking".
- The Project Profile (`.claude/PROJECT_PROFILE.md`) declares Mode (greenfield, brownfield, workspace), Output Language, Core stack, Database, Observability, Structure, Frontend; it is pulled into context with an `@.claude/PROJECT_PROFILE.md` import line (`CLAUDE.md:146-158,230-234`).

### The pipeline and artefact folder layout

Commands in order: `/spec` (Business Analyst) -> `/arch` (Systems Architect) -> `/plan` (Project Manager) -> `/secure` (opt.) -> `/build` -> `/test` -> `/review` (opt.) -> `/scan` (opt.) -> `/infra` -> `/docs` (opt.) -> `/verify` (opt.) -> `/deploy` (to staging only; production promotion is manual) (`README.md:121-140`; `CLAUDE.md:309-338`). Optional steps are "blocking if run" (`README.md:140`). Project folders produced: `specs/`, `architecture/` (with `adr/`, `diagrams/`, `api/`), `plans/`, `security/`, `src/`, `web/`, `tests/`, `reports/`, `docker/`, `docs/`, `exports/` (`CLAUDE.md:524-594`).

### Spec artefact (our step 4)

- `specs/SPEC.md` is mandatory; a split layout adds `specs/user-stories/US-NNN-<slug>.md` when there are more than 20 stories or separate PRs per story (`refs/spec-gate/.claude/commands/spec.md:135-153`).
- Required section order, defined in the BA agent: header table (Version / Mode / Status / Date), Revision History, Executive Summary, Objective, Goals & Success Metrics, Target Users, Permission Matrix, User Stories, Non-Functional Requirements, Boundaries (Always / Ask first / Never), Out of Scope, Open Questions & Decisions, Glossary, Appendix (`spec.md:103`; headings at `refs/spec-gate/.claude/agents/business-analyst.md:235-353`).
- Each story: `#### US-[ID]: Title - [Priority]`, As a / I want / So that, then a Gherkin block where every scenario carries a stable ID tag `@US-[ID]-Snn` plus exactly one class tag `@happy` / `@negative` / `@edge`; then Business Rules, UI/UX Notes, Dependencies (`business-analyst.md:102-145`). Single-line checkbox AC are forbidden (`spec.md:107`).
- Scenario IDs are the "canonical acceptance checklist": `/plan` must map every ID to a task or a Deferred/Waived table; `/test` needs a test per ID; `/review` checks each ID has a wired path and an effect-asserting test; `/verify` fails if an ID has no verify test (`refs/spec-gate/.claude/references/scenario-traceability.md:5-36`). Rule 3 "Effect, not presence": a test that would still pass if the feature were silently removed does not satisfy the scenario (line 26).
- Clarification step: Phase 1 "Discovery (Ask Questions)" lists question areas (scope, features, technical, project-mandatory NFRs) and says "Ask, don't assume (mandatory)": use `AskUserQuestion` or log an Assumption (`spec.md:55-95`). It is the closest thing to our "grilling" step, but it is a question list, not a structured loop with a cap.
- A mode auto-detection table (greenfield / brownfield / REVERSE / DELTA) runs before discovery (`spec.md:27-51`).

### Plan and task list artefacts (our steps 5-6)

- `/plan` writes `plans/plan.md` (source of truth) and `plans/todo.md` (a projection). `todo.md` lines are `- [ ] Task <id>: <title verbatim>`, grouped by `## Phase N:` headings with `## Checkpoint:` lines between phases (`refs/spec-gate/.claude/commands/plan.md:125-132,188-211`).
- `plan.md` required sections, in order: Inputs consumed; Impact Analysis (blast radius table with evidence for every cell); Build-time testing scope; Summary table with S/M/L estimates (S <= 2 h, M 2-6 h, L 6-12 h, larger must be split); Phases, Checkpoints and Tasks; Risk register (mitigation must name an existing AC or test); Deferred/Waived scenarios; Out of scope (`plan.md:134-186,97`).
- Task block fields: User stories, Scenarios covered (exact `@US-XXX-Snn` IDs), NFRs covered, References (ADR / OpenAPI operation), Objective, Files to modify, Acceptance Criteria (checkboxes), Tests to add (file and name per AC), Dependencies, Verification, Estimate (`plan.md:58-98`). Ordering rule: foundation first, risk first, dependencies, quick wins (`plan.md:100-106`). Vertical slices, not horizontal layers (`plan.md:38-54`).
- Progress state: the box in `plans/todo.md`. `/build` Step 6 requires ticking `- [x] Task N.N: ... (US-XXX) [S|M|L]` "before moving to the next task or reporting done"; when a sub-agent did the work, "the orchestrator owns the tick" (`refs/spec-gate/.claude/commands/build.md:90-99,181-195`; `CLAUDE.md:644`). Assumptions made during build are logged as `A-01 ...` entries and the todo line is flagged `[A-xx]` (`build.md:113-124`). Gate 5 fails if `todo.md` does not match reality (`build.md:99`).
- A phase is not tied to a commit or PR in the plan template; but `/build` commits after each task (Step 5: Conventional Commit, staging only that task's files, `build.md:164-177`) and the rule "Commit ownership" forces every command to commit its output or say what it left uncommitted (`refs/spec-gate/.claude/rules/git-workflow.md:105-119`). No PR creation step was found in the commands read.
- Resume of an interrupted session: not described as a feature; the tick state in `todo.md` and the commit-or-declare rule make it recoverable (inference, not documented as such).

### TDD (our step 7)

`/build` runs per task: Step 1 load context; Step 1.5 ambiguity gate; Step 2 RED (write a failing test for the claimed scenario, run it, confirm it fails); Step 3 GREEN (minimum code); Step 4 REFACTOR (task's tests only); Step 5 full-suite regression plus formatter check, then commit; Step 6 tick the box (`build.md:103-195`). Rules: test before writing more than about 100 lines, no orphan code not wired to the app entry point, cover the scenario not just the unit, test the producer/consumer handoff (`build.md:226-237`). Coverage gate at `/test`: line >= 80%, branch >= 75% (`CLAUDE.md:390-393`). The commands show C# `dotnet test` and TypeScript examples only.

### Ambiguity routing in build

Ambiguity ladder: implementation detail -> decide by rules, never ask; non-blocking behaviour gap -> most conservative choice plus an Assumptions-log entry reviewed as a batch at the gate; blocking gap -> stop and escalate (`CLAUDE.md:645`, `build.md:113-124`). In `/plan`, "Don't invent scope": a missing or ambiguous AC must be routed back to `/spec`, not guessed (`plan.md:36`).

### Gates (where it stops or checks)

- 11 numbered quality gates between commands, listed with their check items (`CLAUDE.md:357-426`). Examples: Gate 1 `/spec -> /arch`: PRD approved by stakeholder, all stories have acceptance criteria, UI wireframes with visual sign-off; Gate 3 `/plan -> /secure`: vertical slices, dependencies mapped; Gate 5 `/build -> /test`: unit tests pass, code compiles, assumptions log reviewed; Gate 6 `/test -> /review`: coverage thresholds met, every 0%-coverage method listed with a test or reason (`CLAUDE.md:366-393`).
- Human sign-off points: in "Claude-driven" mode Claude runs commands sequentially but "stops at every Quality Gate for approval; the points that require human sign-off (Gate 1 stakeholder approval, review verdict, promote production) always wait" (`CLAUDE.md:220-222`). Gate 1 requires spec `Status: Approved` (`spec.md:164`). Production promotion is "MANUAL - outside kit" (`CLAUDE.md:301-302,336`).
- **Orchestrator disk-check** before presenting any gate: "A sub-agent's 'done' report is NOT ground truth". The orchestrator recomputes mechanical invariants itself by grep/count/diff: scenario tag count equals scenario count with no duplicate IDs; class tags present; spec header version equals last Revision History row; no template residue; for plans, the scenario-ID set from `specs/` must equal the union of tasks' "Scenarios covered" and the Deferred table; the NFR set and ADR set reconcile with tasks; `todo.md` and Summary-table rows reuse task ids and titles verbatim; task ids unique; no `TODO` left (`spec.md:173-190`; `plan.md:231-244`). `CLAUDE.md` makes this a rule for every delegating command (`CLAUDE.md:113-125`) and records why: "report-says-green-but-disk-is-red" bugs it caught (line 123).
- Warning-only check: grep `Then` lines for empty-meaning words (`works`, `as expected`, `correctly`, ...) and list them for the signer; "never fails the gate" (`spec.md:192`).
- Gate 3 (`/plan`) check list in full is at `plan.md:213-229` and includes scenario coverage 100%, NFR coverage by `NFR-xx` id (not paraphrase), ADR disposition, impact-analysis consistency.

### Steering / constitution

- `CLAUDE.md` plus 17 "mandatory" rule files in `rules/`: "All rules in `.claude/rules/` are mandatory and must be followed" (`CLAUDE.md:450-452`). They are prose rules (clean code, security, testing, git workflow, API conventions, ...). The constraint is prompt-level; the one mechanical part is the gate disk-checks above.
- Rules for other stacks are expressed as `rules/overrides/<name>.md` that "record only the differing parts" (`README.md:232`; `local/README.md:10`). A Spring Boot / Maven override would be a new file of this kind.
- Language and clarity rules are also "MANDATORY" sections inside `CLAUDE.md` (Output Language lines 9-79, Output Clarity 83-95, Progress Visibility 99-109).

## Artefact type

- **Process** (12-step gated pipeline) delivered as **commands** (20 Markdown prompts with `name`/`description` frontmatter, e.g. `refs/spec-gate/.claude/commands/plan.md:1-4`), **agents** (11 role playbooks with `name`/`description` frontmatter only, `business-analyst.md:1-4`), **skills** (4 `SKILL.md`: tdd, code-review, incremental-implementation, security-review, `analysis/_inventory/spec-gate.txt:51-63`), **rules** (steering), **templates** (fill-only report skeletons), **scripts** (bash scanners) and one **hook** (`settings.json` Stop hook running a Python stats logger, `settings.json:6-16`).
- Not a CLI, MCP server or plugin package. Agent files carry no `tools`, `model` or `permissions` fields (frontmatter grep over `.claude/agents/`).

## Runtime dependencies

| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| Claude Code (harness, slash commands, sub-agent `Agent` tool, `TodoWrite`, `AskUserQuestion`, `@file` imports) | The whole kit; 7 references to `AskUserQuestion`/`TodoWrite` in `.claude/` (grep count) and the import at `CLAUDE.md:232` | Yes | Port prompts to Copilot skills and agents; replace Claude-specific tool names with what Copilot CLI and the Copilot SDK provide (tool names in Copilot CLI not verified here) | M | Copilot CLI gives skills and agents; sub-agent and ask-user behaviour must be checked |
| Python 3 | Stop hook `log-command-stats.py` (`settings.json:12`) which reads the Claude transcript JSONL; `scan-summarize.py` merges scanner output | Yes | Drop the stats hook (it parses Claude Code transcripts, `log-command-stats.py:7-17`); replace the summariser with a Java or PowerShell step if scanning is wanted | S | ADO Pipelines and Maven plugins cover SCA and SAST better |
| Bash (8 `.sh`) | `scan-all.sh` and per-stack scanners, `export-db-schema.sh` (`scan-all.sh:1-25`) | Yes | Replace with ADO Pipeline tasks (dependency check, secrets scan) | M | ADO Pipelines / Maven plugins |
| Security tools probed by the scanners: gitleaks, semgrep, trufflehog, snyk, trivy, hadolint, dotnet, npm, pip-audit, jq, docker, ... | `write_tool_inventory` (`scanners/_common.sh:61-73`) | Yes (downloaded binaries) | Pipeline-side scanning in ADO; not on developer machines | M | ADO |
| Docker | `/test` onward: TestContainers, compose, verify (`README.md:68`; `CLAUDE.md:320-324`) | Yes | Not available on our developer machines (only Java and PowerShell); would move to ADO agents | M | ADO agents |
| dotnet / npm / php toolchains | Test and build commands inside `/build`, `/test`, gate disk-checks (`build.md:134-176`; `CLAUDE.md:119`) | Yes | Replace with `mvn test`, `mvn verify`, JaCoCo, Spotless or Checkstyle | S per command | Maven |
| Node/Next.js/Playwright | Frontend and E2E rules | Yes | Not needed for Spring Boot APIs | none | n/a |

## Copilot CLI compatibility

**Unknown to unlikely as-is; the content is portable with rewrite.**

- Nothing in the repo mentions Copilot: a search for "Copilot" in the whole repo returned no matches. It targets Claude Code only (`README.md:3`).
- File locations are Claude Code's: `.claude/commands/`, `.claude/agents/`, `.claude/skills/<name>/SKILL.md`, `.claude/settings.json`, `@`-import in `CLAUDE.md`. Whether Copilot CLI reads any of `.claude/` was not verified; Spec Kit's docs show Copilot CLI loads `.github/skills/` (see `analysis/spec-kit.md`), not `.claude/`.
- The four `SKILL.md` files use `name` and `description` frontmatter (`analysis/_inventory/spec-gate.txt:51-63`), so they follow the same minimal shape as skills elsewhere, and could be moved to a Copilot skills folder. The 20 commands and 11 agents are plain Markdown with the same two frontmatter keys; moving them is a file-location change plus removing Claude-only tool references (`AskUserQuestion`, `TodoWrite`, the `Agent` tool, `${CLAUDE_PROJECT_DIR}` in the hook).
- `settings.json` pins `"model": "claude-sonnet-5"` and `defaultMode: acceptEdits` (`settings.json:2-5`), which are Claude Code settings.
- The progress, disk-check and tick rules are plain-prose behaviours, so they transfer; the delegation-to-sub-agent mechanics (`Agent` tool, orchestrator versus sub-agent) may not (unverified for Copilot CLI and the Copilot SDK).

## Model use

- Single default model for the whole kit: `"model": "claude-sonnet-5"` in `refs/spec-gate/.claude/settings.json:2`. Agent files have no model field. No step assigns a different model, and no escalation after failure was found (grep for `opus|sonnet|haiku|escalat|model:` found only `settings.json:2` and model-name mapping in the stats hook, `log-command-stats.py:102-108`).
- The stats hook logs which model ran each turn plus tokens, duration and a cost estimate to `.claude/logs/command-stats.log` (`log-command-stats.py:3-24`). That is measurement of model use per command, useful input for our "where can Haiku be trusted" question, but it parses Claude Code transcripts and is Python.
- Failure handling is process-level: "When Stuck: stop, diagnose with `/debug`, fix, guard with a test, resume" (`build.md:239-247`). Not model-level.

## Licence

- `refs/spec-gate/LICENSE`: MIT, "Copyright (c) 2026 Nguyễn Ngọc Đỉnh" (lines 1-5; standard MIT grant). Only the first 5 lines were read; the rest is assumed the standard MIT text (the MANIFEST says GitHub API reported MIT; there is one licence file at any depth, `refs/MANIFEST.md` spec-gate entry).
- Enterprise reuse: allowed under MIT with notice retained. The README also says the workflow philosophy "draws inspiration from BMAD-METHOD" (`README.md:304`); I did not examine BMAD's licence and the kit does not copy it by name.

## Coverage of first-slice steps

| # | Step | Helps? | How (refs) |
|---|---|---|---|
| 1 | .docx from Confluence | No | Not found. `/export-docs` goes the other way (Markdown to company templates) and says docx conversion is done outside the kit with pandoc (`refs/spec-gate/.claude/commands/export-docs.md:160,189`). |
| 2 | Ingest .docx, chunk | No | Not found. |
| 3 | Grilling to clarify | Partly | `/spec` Phase 1 discovery question list and "Ask, don't assume" with an Open Questions log (`spec.md:55-95`; `business-analyst.md:337-347`). No cap, no one-at-a-time loop, no ambiguity taxonomy. |
| 4 | Spec | Yes | Full spec structure, Gherkin with stable scenario IDs and class tags, Gate 1 DoR, orchestrator disk-check (`spec.md:97-190`; `business-analyst.md:102-145`). Strong on testability; the template is tailored to product features with users and UI, so a design-doc-derived backend spec needs trimming (permission matrix, wireframes). |
| 5 | Phased plan, each phase a commit/PR | Partly | `plan.md` with Phases and Checkpoints, per-task fields, Impact Analysis, risk register (`plan.md:100-186`). Commits are per task in `/build` (`build.md:164-177`); no phase-to-PR mapping and no PR step found. |
| 6 | Task list with saved state, resumable | Yes (format and rule) | `plans/todo.md` ticked `[x]` by the orchestrator, projection integrity checks, Gate 5 fails if todo does not match reality (`plan.md:188-211`; `build.md:90-99`). No explicit resume command. |
| 7 | TDD where it makes sense | Yes | RED/GREEN/REFACTOR loop per task, scenario-per-test rule, "effect not presence", handoff test, coverage gate (`build.md:103-195,226-237`; `scenario-traceability.md:24-32`). It is TDD everywhere, not "where it makes sense". |

## Verdict

**Borrow the ideas; adapt selected pieces; skip the kit as a whole.**

Adapt (MIT, text can be reused with notice):
- Scenario-ID traceability across spec, plan, test and verify (`scenario-traceability.md`): the strongest transferable idea for steps 4-7 and for tying a Confluence requirement to a test.
- The orchestrator disk-check: after an agent reports done, the controller recomputes set equality (scenario IDs, NFR IDs, ADR IDs, task ids) from files. This is mechanical, deterministic, and can be implemented in Java or PowerShell rather than a prompt.
- Task block fields and plan structure (Impact Analysis, Scenarios covered, Tests to add, Risk register with named mitigations, Deferred/Waived table).
- `plans/todo.md` as a pure projection of `plan.md`, with an orchestrator-owned tick.
- Kit layering (CORE / CONFIG / EXTENSION with `local/` winning) for team customisation.
- "Don't invent scope; route gaps back to spec" and the ambiguity ladder with an Assumptions log.

Skip: the 11 stack-specific agents, the C#/Node/PHP rules, scanners, Docker/staging commands (`/infra`, `/deploy`, `/verify`), the Python stats hook, and the Claude-only wiring. Do not adopt the language-mixing and Vietnamese-default rules.

Caution: much of the kit's size is prose that asks the model to follow rules; only the disk-check pattern is checkable. The claim "blocking gates" is enforced by the orchestrator prompt, not by software (inference; no enforcing code beyond the stats hook and scan scripts was found).

## Not read and unknowns

- **Read in full:** `README.md`, `.claude/CLAUDE.md`, `.claude/settings.json`, `.claude/commands/plan.md` (lines 1-270), `.claude/references/scenario-traceability.md`, `.claude/local/README.md`.
- **Read in part:** `.claude/commands/spec.md` (lines 1-195 of about 271), `.claude/commands/build.md` (lines 88-247, headings of the rest), `.claude/agents/business-analyst.md` (lines 1-60, 100-147, headings), `.claude/skills/tdd/SKILL.md` (lines 1-60), `.claude/hooks/log-command-stats.py` (lines 1-60), `.claude/scripts/scan-all.sh` (lines 1-70), `.claude/scripts/scanners/_common.sh` (lines 58-73 and grep), `.claude/rules/git-workflow.md` (grep and lines 100-122), `LICENSE` (lines 1-5).
- **Not read:** commands `arch`, `test`, `review`, `secure`, `scan`, `infra`, `docs`, `verify`, `deploy`, `debug`, `discover`, `discover-system`, `fix-issue`, `hotfix`, `inspect`, `simplify`, `export-docs` (except grep hits); ten of the eleven agents beyond frontmatter; 16 of the 17 rule files and all 11 overrides; the other three skills; nine of the ten references; all 23 templates; `PROJECT_PROFILE.md`, `KIT_VERSION`, `KIT_DEVIATIONS.md`; the bash scanners other than the parts cited; `scan-summarize.py`; the Vietnamese README, `quick-start.md`, `getting-started-*.md`, `CHANGELOG.md`, `examples/linkvault-brief.txt`.
- **Unknowns:** whether the disk-check rules are followed reliably in practice (the README itself reports a language-drift failure at "1 run in 9" for output language, `README.md:290`, so adherence to prose rules is imperfect); whether Copilot CLI honours `.claude/` content; how `/test`, `/verify` and `/review` gates are phrased; whether any command creates a PR (none seen in what was read).

## Questions for us

1. Do we want the scenario-ID rule (a stable ID on each acceptance scenario, mapped to a task and a test, with a Deferred/Waived table so nothing is silently dropped) as the backbone from Confluence requirement to PR? If yes, the IDs must be assigned at the ingest or spec step and survive re-ingest of an updated design document; what is our rule when the Word doc changes mid-flight?
2. Which of the spec-gate "disk-check" reconciliations should be implemented as deterministic Java or PowerShell code (set equality of scenario IDs, task ids unique, projection integrity, no template residue) and run by both Copilot CLI sessions and the Spring UI, rather than left as instructions the model may skip?
3. Who ticks a task as done in our flow: the agent that did the work, an orchestrating agent (as here), or a deterministic check that the test for the task's scenario now passes? Spec-gate's rule that the orchestrator ticks after verifying on disk is only as strong as the verification.
4. Is TDD "everywhere" (spec-gate's RED-GREEN-REFACTOR per task) acceptable for us, or do we need a per-task flag "test-first: yes/no" set at plan approval, because step 7 says "where it makes sense"?
5. Spec-gate separates a human-owned CONFIG file (Profile) and EXTENSION folder from replaceable CORE. Do we want the same split for our factory, so project teams can add Spring/Maven rules and company rules without editing the shared skills and agents?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 16 cited paths, all exist.
- **Checked:** a single model is pinned: `"model": "claude-sonnet-5"` (`refs/spec-gate/.claude/settings.json:2`).
