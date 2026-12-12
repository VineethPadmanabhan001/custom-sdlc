# Kiro (kirodotdev/Kiro and kiro.dev docs)
Source: https://github.com/kirodotdev/Kiro and https://kiro.dev/docs/ · Commit: efac9e3a1e15f48b347d83bf6e8d1488e6808520 · Analysed: 2026-12-12 · Analyst: Sonnet agent 4

Evidence labels used throughout: **[repo]** = a file in `refs/kiro/`; **[docs]** = a page at kiro.dev, cited as URL plus "fetched 2026-12-12". The kiro.dev pages were read through a fetch tool that returns a summary produced by a small model, not the raw page. Quoted notation (for example the EARS pattern) is as that summary reported it; the lead should spot-check anything load-bearing against the live pages.

## Problem solved

Kiro is a commercial agentic IDE/CLI/Web platform whose headline feature is "specs": structured requirements, design and task files that an agent generates, a human reviews, and the agent then executes (**[repo]** `refs/kiro/README.md:8,41`). Steering files carry project conventions; hooks fire on agent events; custom agents and skills package behaviour (`refs/kiro/README.md:43-45`).

The repository itself is not the product. It is "the public issue and feedback tracker for Kiro", "The Kiro product source code is not hosted here", and it holds the automation that triages its GitHub issues (`refs/kiro/README.md:19`). So for us the repo is only (a) one real example of a Kiro spec and (b) unrelated issue-bot code; the product design must be learned from the docs.

## Mechanism

### What the repo actually contains (59 files)

- `refs/kiro/.kiro/specs/github-issue-automation/{requirements,design,tasks}.md`: a real Kiro-generated spec for the issue bot. This is the only spec artefact in the repo.
- `refs/kiro/.github/`: `CODEOWNERS`, three issue templates (`ISSUE_TEMPLATE/bug_report.yml`, `config.yml`, `feature_request.yml`) and nine workflow files plus a `workflows/README.md`.
- `refs/kiro/scripts/`: 24 TypeScript files plus `package.json`, `jest.config.js`, 2 shell test scripts: the issue-triage bot (Bedrock classification, duplicate detection, stale closing). `refs/kiro/scripts/package.json:12-22` shows dependencies on `@aws-sdk/client-bedrock-runtime`, `@octokit/rest`, `typescript`, `jest`.
- `refs/kiro/docs/` (3 Markdown files about the stale-issue bot), `README.md`, `CONTRIBUTING.md`, `CODE_OF_CONDUCT.md`, two PNG assets.
- There are **no steering files, no hook files, no agent files and no skills** in the repo (`analysis/_inventory/kiro.txt:5-16,81-90`). No `.kiro/steering/`, `.kiro/hooks/` or `.kiro/agents/` directory exists (the only `.kiro` entry is `specs/`, `analysis/_inventory/kiro.txt:30-31`).

### Specs, as shown by the repo example **[repo]**

Folder: `.kiro/specs/<spec-name>/` with exactly three files.

- `requirements.md` (`refs/kiro/.kiro/specs/github-issue-automation/requirements.md`): `# Requirements Document`; `## Introduction`; `## Glossary` (named components such as `Issue_Manager`, lines 7-15); `## Requirements` with `### Requirement N: <title>`, a `**User Story:**` line ("As a ... I want ... so that ...", line 21) and `#### Acceptance Criteria` as a numbered list. Criteria use the pattern `WHEN <condition>, THE <Component> SHALL <behaviour>` (for example lines 25-30). That is the EARS pattern in its event-driven form. Glossary terms are used verbatim as the subject of every criterion.
- `design.md` (headings from a grep of the file, lines 1-636): Overview; Architecture (high-level and component); Components and Interfaces (numbered per component); Data Models; **Correctness Properties** (22 numbered properties, each "For any ... X should ..." followed by `**Validates: Requirements 1.1, 5.5**`, lines 356-490); Error Handling; Testing Strategy (unit, property-based, integration, CI/CD, manual checklist, lines 536-636).
- `tasks.md` (`refs/kiro/.kiro/specs/github-issue-automation/tasks.md`): `# Implementation Plan`; `## Overview`; `## Tasks` as nested Markdown checkboxes: top-level `- [ ] 3. Implement Bedrock Classifier module`, sub-tasks `- [x] 3.1 Create ...`, optional tasks marked with a star `- [ ]* 3.4 Write property test ...` (lines 9-66). Each task ends with `_Requirements: 5.1, 5.2_`, and property-test tasks carry `**Property N: ...**` and `**Validates: Requirements ...**` lines. "Checkpoint" tasks (5, 8, 14, lines 96-97, 310-316) say "Ensure all tests pass, ask the user if questions arise." A `## Notes` block states: tasks marked `*` are optional for a faster MVP; each task references requirements for traceability; checkpoints ensure incremental validation (lines 318-325).
- State in this example: task 1 is `[x]`, task 2 shows `[ ]` with sub-task 2.1 `[x]`, so parent tasks are not auto-ticked when children finish (lines 9-23). This is a snapshot of one file at one commit; it shows tracking lives in the checkbox characters of `tasks.md`.

### Specs, as documented **[docs]**

- Three files per spec: `requirements.md` (or `bugfix.md` for Bugfix Specs), `design.md`, `tasks.md` (https://kiro.dev/docs/specs/, fetched 2026-12-12). Specs sit under `.kiro/specs/` with one subfolder per feature and should be committed to the repository (https://kiro.dev/docs/specs/best-practices/, fetched 2026-12-12).
- Workflows: Feature Specs in "Requirements-First" (requirements, then design, then tasks) or "Design-First" (design, then requirements, then tasks); Bugfix Specs; and "Quick Spec", which generates all three "without approval gates between them" (https://kiro.dev/docs/specs/ and https://kiro.dev/docs/specs/feature-specs/, fetched 2026-12-12). The docs describe no approval gates for the standard Feature Spec explicitly; that standard specs have them is the page's implication, not a quoted rule.
- EARS notation: the Feature Specs page says requirements use EARS with the pattern `WHEN [condition/event] THE SYSTEM SHALL [expected behavior]`, giving the benefits clarity, testability, traceability and completeness (https://kiro.dev/docs/specs/feature-specs/, fetched 2026-12-12). The https://kiro.dev/docs/specs/ page itself does not mention EARS.
- Review step: in the IDE a "Review" button on requirements, design, bugfix or behaviour documents opens Markdown Review where you comment on passages and send the comments together to the agent (https://kiro.dev/docs/specs/, fetched 2026-12-12).
- Requirements Analysis (optional, before design, feature specs only): checks logical inconsistencies, ambiguities, conflicting functional/non-functional constraints, unstated assumptions, missing edge cases. Output is a stream of clarifying questions, each naming the requirements involved with suggested fixes; the user picks, types an answer or dismisses; Kiro updates `requirements.md` as questions are resolved. It appears optional and each finding can be dismissed (https://kiro.dev/docs/specs/analyze-requirements/, fetched 2026-12-12). This is the closest Kiro equivalent of our "grilling" step.
- Correctness properties: in the design phase Kiro extracts testable properties from the EARS requirements and generates property-based tests; each property links back to a requirement and a task; PBT tasks are optional by default; on a failing test Kiro reports the failing scenario, shrinks it, and the user decides whether to fix the code, the test or the requirement (https://kiro.dev/docs/specs/correctness/, fetched 2026-12-12). The page names no test framework. (The repo example's task file lists `fast-check`, `refs/kiro/.kiro/specs/github-issue-automation/tasks.md:11`, which is only this one spec.)

### How task execution is tracked **[docs]**

- Tasks can be run one at a time or "Run all Tasks"; Kiro builds a dependency graph, groups tasks into waves, and runs waves sequentially with tasks inside a wave concurrently; "Tasks are updated as in-progress or completed" (https://kiro.dev/docs/specs/, fetched 2026-12-12).
- "Run all Tasks" "only runs incomplete tasks that are marked as required", which is the resume mechanism: re-running skips completed tasks (https://kiro.dev/docs/specs/best-practices/, fetched 2026-12-12; the "resume" reading is the page's implication; the page has no dedicated resume procedure).
- A `Sync Files` action on `tasks.md` marks completed tasks and, after a requirements or design change, creates new tasks mapped to the changed requirements; the user can also ask Kiro in chat to scan the codebase and mark finished tasks (https://kiro.dev/docs/specs/best-practices/, fetched 2026-12-12).
- A single task can be run from chat with a spec reference, for example `#spec:user-authentication implement task 2.3` (same page).
- The docs do not state the exact checkbox syntax; the repo example above is the evidence for it.

### Steering **[docs]**

- Locations: workspace `.kiro/steering/`; global `~/.kiro/steering/`; workspace wins on conflict. Teams can distribute global files via MDM or Group Policy or a central repository download (https://kiro.dev/docs/steering/, fetched 2026-12-12).
- Foundation files: `product.md`, `tech.md`, `structure.md`, included in every interaction by default (same page).
- YAML front matter key `inclusion` with values `always` (default), `fileMatch` (plus `fileMatchPattern`), `manual` (loaded when referenced as `#name` or as a slash command), `auto` (needs `name` and `description`; loaded when the request matches). CLI V3 supports all four; older CLI versions load only `always` files (same page).
- File references inside steering: `#[[file:<relative_file_name>]]`, with line ranges and `#[[folder:<relative_folder_name>]]` in the IDE and CLI V3 (same page).
- Size warnings: a single always-included file above 40,000 characters or all together above 100,000 characters (same page).
- `AGENTS.md` is also recognised, always included, no inclusion modes (same page). Custom agents do not get steering automatically; the agent config must list it under `resources`, for example `"resources": ["file://.kiro/steering/**/*.md"]` (same page).
- Team customisation as the docs describe it: keep one domain per file, include reasoning and examples, never store secrets, review steering changes like code (same page).
- How it constrains the agent: steering is context loaded into the model's prompt; the page describes no enforcement mechanism. (Inference from absence in the page text read.)

### Hooks **[docs]**

- Files: `.kiro/hooks/<name>.json` (project) and `~/.kiro/hooks/` (global, CLI V3). Format: `"version": "v1"` and a `hooks` array; each hook has `name`, `trigger`, optional `matcher` (regex on file path, or tool selector for tool events), `action` (`type` of `command` or `agent`, with `command` or `prompt`), `timeout` (default 60 s, `0` disables), `enabled`, and `confirm` (Stop command hooks only) (https://kiro.dev/docs/hooks/, fetched 2026-12-12).
- Triggers named on the page: `PostFileSave`, `PreToolUse`, `PostToolUse`, `Stop`; the page says the full list is in another page that was not fetched.
- `command` actions run a shell command in the project root with session context as JSON on stdin; `agent` actions inject a prompt into the conversation (same page).
- Not found in the repo: no hook file exists to confirm any of this.

### Skills and custom agents **[docs]**

- Skills: folders with `SKILL.md`; `.kiro/skills/` (workspace) or `~/.kiro/skills/`; `.agents/skills/` also loaded from CLI 3.7.1; frontmatter `name` (must match folder, 64 chars) and `description` (1,024 chars) required, `license`, `compatibility`, `metadata` optional; progressive loading (name+description at start, body on match, or `/<name>`); the page says skills "follow the open Agent Skills standard" (https://kiro.dev/docs/skills/, fetched 2026-12-12).
- Custom agents: `.kiro/agents/<name>.json` or `.md`, with fields including `name`, `description`, `prompt`, `tools`, `excludedTools`, `resources`, `model`, `permissions`; workspace agents load only if the workspace is trusted (https://kiro.dev/docs/custom-agents/, fetched 2026-12-12).

## Artefact type

Kiro is a **product (IDE, CLI, web)** whose configuration surface is: process (specs), steering (always-on or conditional context files), hook (JSON), skill (`SKILL.md`), agent (JSON/MD), MCP. The repo is an issue tracker plus a TypeScript **CI automation** (GitHub Actions + Bedrock). No part of the repo is a reusable agent definition.

## Runtime dependencies

| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| Kiro IDE / `kiro-cli` binary | Runs specs, steering, hooks (docs: install with `curl -fsSL https://cli.kiro.dev/install \| bash`, "a single standalone `kiro-cli` binary", https://kiro.dev/docs/cli/, fetched 2026-12-12) | Yes (a downloaded binary, Bash installer) | Nothing to build; we would not run Kiro. We reproduce the spec file shapes in our own skills | n/a | Copilot CLI provides the agent runtime; the spec workflow is ours to define |
| Kiro account / subscription / credits | Models and cloud sessions (https://kiro.dev/docs/models/, fetched 2026-12-12: "credit multiplier") | Yes | n/a | n/a | n/a |
| Node + TypeScript + jest, `@aws-sdk/client-bedrock-runtime`, `@octokit/rest` | The repo's issue bot (`refs/kiro/scripts/package.json:12-22`) | Yes | Not needed; unrelated to our flow | none | n/a |
| GitHub Actions + AWS Bedrock secrets | Issue triage workflows (`refs/kiro/.github/workflows/issue-triage.yml`, requirement 5.2 at `.kiro/specs/.../requirements.md:74`) | Yes | n/a; our CI is ADO Pipelines | none | ADO Pipelines |
| Kiro Powers, Kiro Crew, cloud sessions | Mentioned in the README (`refs/kiro/README.md:37,44-45`) | Yes | Not analysed | n/a | n/a |

## Copilot CLI compatibility

**Does not work as-is; the file formats are partly portable.** Kiro runs in its own agent harness; nothing in the repo or the pages read targets GitHub Copilot.

- Portable ideas and formats: (1) `SKILL.md` with `name`/`description` frontmatter and progressive loading is stated to follow the open Agent Skills standard (https://kiro.dev/docs/skills/, fetched 2026-12-12), and Spec Kit's analysis shows Copilot CLI loads `.github/skills/<name>/SKILL.md` (see `analysis/spec-kit.md`, `refs/spec-kit/docs/integrations/copilot.md:20-26`). Whether Copilot CLI also reads Kiro's `.kiro/skills/` or the `.agents/skills/` location is unverified. (2) `AGENTS.md` is read by Kiro as steering (docs above); Copilot's handling was not examined in this file. (3) Spec files are plain Markdown, so a Copilot skill can generate and read `requirements.md`, `design.md`, `tasks.md` unchanged.
- Not portable: `.kiro/steering/` inclusion modes (`always`, `fileMatch`, `manual`, `auto`) and `#[[file:...]]` references are Kiro runtime features; Copilot would see them as ordinary text unless we implement the loading. Kiro hooks (`.kiro/hooks/*.json`) and the "Run all Tasks" wave scheduler are Kiro runtime features with no Copilot equivalent in what I read.

## Model use

- The docs list models from several vendors plus "Auto", which "routes each task to a model it judges best, balancing quality and cost" at a 1.0x credit multiplier; you choose a model in the chat dropdown and it applies to later messages of that conversation (https://kiro.dev/docs/models/, fetched 2026-12-12). The page lists Anthropic models under the names Claude Opus 5.5, Sonnet 5.5 and Haiku 5.5.
- The models page does not say a model can be set per spec phase, per hook, or per custom agent; the custom-agents page lists a `model` field (https://kiro.dev/docs/custom-agents/, fetched 2026-12-12), so per-agent models exist; per-spec-phase models: not found.
- Escalation after failure: not addressed as such. The only mechanism described is a user-set or vendor "fallback" model used when a model refuses or is unavailable (`/model fallback` in the CLI) (https://kiro.dev/docs/models/, fetched 2026-12-12). It is not a quality-based escalation.
- In the repo, the issue bot pins Claude Sonnet 4 via a Bedrock inference profile for classification (`refs/kiro/.kiro/specs/github-issue-automation/requirements.md:73`), unrelated to Kiro's own model routing.

## Licence

- There is no licence file at any depth (`refs/MANIFEST.md`, kiro entry: "Licence/notice files: none found at any depth"). The README ends with "©2026 Amazon.com, Inc. or its affiliates ... All Rights Reserved." (`refs/kiro/README.md:85`). `scripts/README.md:385-387` says "See repository LICENSE file", but no such file exists in the clone.
- The `scripts/package-lock.json` lists third-party dependencies as Apache-2.0 (grep hits starting at line 26); that covers those packages, not Kiro's own files.
- No licence terms were found on the kiro.dev pages read, which cover documentation content only.
- Reuse position: **ideas only; no copied text, templates or code**, per rule 7. Do not copy the EARS examples, the example spec, or the docs wording; describing the pattern (event-driven EARS `WHEN ... SHALL ...` is a published requirements technique, not Kiro's invention, but I did not verify that from the repo) and writing our own templates is fine.

## Coverage of first-slice steps

| # | Step | Helps? | How (refs) |
|---|---|---|---|
| 1 | .docx from Confluence | No | Not found in repo or the pages read. |
| 2 | Ingest .docx to text, chunks | No | Not found. (Kiro steering can reference files with `#[[file:...]]`, a context-loading feature, not conversion: https://kiro.dev/docs/steering/, fetched 2026-12-12.) |
| 3 | Grilling to clarify requirements | Partly | Requirements Analysis: ambiguity, inconsistency, gap and edge-case review that streams questions with suggested fixes and updates `requirements.md` (https://kiro.dev/docs/specs/analyze-requirements/, fetched 2026-12-12). Optional and feature specs only. |
| 4 | Spec | Yes | `requirements.md` with user stories, EARS acceptance criteria and a glossary (`refs/kiro/.kiro/specs/github-issue-automation/requirements.md:1-30`); docs describe Requirements-First vs Design-First. |
| 5 | Phased plan, each phase a commit/PR | Partly | `design.md` carries architecture and a testing strategy; `tasks.md` has numbered top-level groups with sub-tasks and Checkpoint tasks (`tasks.md:96-97,310-316`). Nothing in what I read ties a task group to a commit or PR. |
| 6 | Task list with saved state | Yes (format); partly (resume) | Checkbox file `tasks.md`, optional tasks `[ ]*`, requirement back-references (`tasks.md:9-66,318-325`). Resume via "Run all Tasks" skipping completed ones, and `Sync Files` to reconcile (https://kiro.dev/docs/specs/best-practices/, fetched 2026-12-12); those are product behaviours we would have to rebuild. |
| 7 | TDD where it makes sense | Partly | Correctness properties and optional property-test tasks linked to requirements; each test task cites `Validates: Requirements x.y` (`design.md:356-364`; `tasks.md:52-65`). Optional by default (https://kiro.dev/docs/specs/correctness/, fetched 2026-12-12). It is "test after, per property", not red-green-first. |

## Verdict

**Borrow the idea; do not adopt the product.** The Kiro spec shape is a clear, small model we can reproduce in our own Markdown skills without taking any text from Kiro:

- requirements with user stories plus acceptance criteria in a fixed event-driven sentence form, with a glossary whose terms are reused as subjects;
- a design file with a "correctness properties" section linking each property to numbered requirements;
- a task file with hierarchical numbering, optional-task marker, per-task `_Requirements:_` back-references, and Checkpoint tasks that stop for human questions;
- steering as always-on versus conditional context files, with a size budget;
- Requirements Analysis as a separate pass before design (our grilling step);
- traceability: requirement numbers flow into tasks and tests.

Reuse limit: no licence, "All Rights Reserved" notice, so only ideas. The product itself needs a Bash-installed binary and an AWS-run credit model, and the repo adds nothing runnable for us.

## Not read and unknowns

- **Repo files not read:** all 24 TypeScript files in `refs/kiro/scripts/` and their tests, `scripts/README.md` (only lines 380-388), `scripts/package-lock.json` (grep only), all nine `.github/workflows/*.yml`, the three issue-template YAMLs, `refs/kiro/docs/*.md`, `CODE_OF_CONDUCT.md`. `design.md` of the example spec was read only by headings and lines 354-374, not in full; `tasks.md` was read lines 1-104, 306-325 and by grep, `requirements.md` lines 1-90 (the file continues).
- **Docs pages fetched:** specs, specs/feature-specs, specs/analyze-requirements, specs/correctness, specs/best-practices, steering, hooks, skills, custom-agents, models, cli. `https://kiro.dev/docs/specs/concepts/` returned HTTP 404. Not fetched: hook trigger list, headless mode, powers, MCP, permissions, enterprise governance, `/docs/specs/bugfix`.
- **Unknowns:** exact spec folder behaviour beyond `.kiro/specs/<name>/` (the docs page for specs does not state the folder; best-practices does). The exact approval mechanics between spec phases in the standard workflow. Whether Kiro's `Sync Files` is deterministic or model-driven. The full list of hook triggers. Whether Copilot CLI would pick up `.kiro/skills/`. Whether the model names on the models page are current; they are as reported by the fetch on 2026-12-12.

## Questions for us

1. Do we want requirements acceptance criteria in a strict event-driven sentence form (as in Kiro's example) so each criterion becomes one test and one `Validates:` back-reference? It would make step 7 and traceability from the Confluence design doc mechanical, but it is awkward for non-behavioural requirements.
2. Should our `tasks.md` carry per-task requirement back-references and "Checkpoint" tasks that make the agent stop and ask the human, so the resume point and the approval point are the same artefact?
3. Optional tasks: Kiro marks optional (test) tasks with a star and runs only required ones by default. For us TDD is "where it makes sense": who decides per task whether a test task is required, the agent at planning time or the human at plan approval?
4. Steering has "always" versus "conditional" inclusion with a size budget. Do we need conditional steering (for example loading Spring/Maven rules only when editing `pom.xml` or `src/main/java`), and if so can Copilot CLI skills and instructions give us that, or must our Java UI inject it?
5. How should the "grilling" session record decisions: back into the requirements file (Kiro's analysis does this) or in a separate decisions log that the plan and PR descriptions cite?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 19 cited paths exist. The brace citation `.kiro/specs/github-issue-automation/{requirements,design,tasks}.md` was expanded by hand: all three files exist.
- **Checked:** "©2026 Amazon.com, Inc. or its affiliates ... All Rights Reserved" (`refs/kiro/README.md:85`). Ideas only.
