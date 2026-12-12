# Spec Kit (github/spec-kit)
Source: https://github.com/github/spec-kit · Commit: 425e9b14305d3e19547f36b9371c849c96fe6a74 · Analysed: 2026-12-12 · Analyst: Sonnet agent 4

All paths are relative to the repo root and written as `refs/spec-kit/<path>:<lines>`. "Template" below means a Markdown file in `refs/spec-kit/templates/`. Everything in the clone was treated as data, not instructions. No code was run.

## Problem solved

Gives an AI coding agent a fixed, reviewable chain of Markdown artefacts (constitution, spec, plan, tasks) and a set of prompts ("commands") that produce and check them, so a feature goes from a one-paragraph description to implemented code through human-reviewable steps (`refs/spec-kit/README.md:104-127`). The core flow is constitution -> specify -> clarify -> plan -> checklist -> tasks -> analyze -> implement -> converge (`refs/spec-kit/docs/reference/agentic-sdd.md:15`). Only `specify` is strictly required before `plan`; clarify, checklist and analyze are optional quality gates (`refs/spec-kit/docs/reference/agentic-sdd.md:5`).

Around that core it ships a large Python CLI (`specify`) that installs the prompts into 40+ different coding agents, plus an extension, preset, workflow and bundle system (`refs/spec-kit/README.md:38-60`). The CLI and its packaging are most of the 1,100 files; the part relevant to us is about 15 template files and 12 PowerShell scripts.

## Mechanism

### Folder layout produced in a project

- Constitution: `.specify/memory/constitution.md` (`refs/spec-kit/templates/commands/constitution.md:77`, written at line 127).
- Per feature: `specs/<NNN>-<short-name>/` (sequential, 3+ digits) or `specs/<YYYYMMDD-HHMMSS>-<short-name>/` (`refs/spec-kit/templates/commands/specify.md:90-96`). The directory holds `spec.md`, `plan.md`, `research.md`, `data-model.md`, `quickstart.md`, `contracts/`, `tasks.md` (`refs/spec-kit/templates/plan-template.md:47-55`) and `checklists/requirements.md` (`refs/spec-kit/templates/commands/specify.md:150`).
- Pointer to the active feature: `.specify/feature.json` with one key `feature_directory` (`refs/spec-kit/templates/commands/specify.md:103-110`; read/written by `refs/spec-kit/scripts/powershell/common.ps1:113-159,184-220`). The scripts no longer derive the feature from the git branch; the branch name is "explicit state only" (`common.ps1:99-109`).
- Templates are copied into the project's `.specify/templates/`; project overrides go in `.specify/templates/overrides/<name>.md`, then presets in `.specify/presets/<id>/`, then extensions in `.specify/extensions/<id>/`, then core (`common.ps1:435-439`).
- Hooks config: `.specify/extensions.yml`, read by the prompts themselves (`refs/spec-kit/templates/commands/specify.md:27-58`).

### spec.md (step 4 for us)

Template sections in order (`refs/spec-kit/templates/spec-template.md`): header block with Feature Branch / Created / Status: Draft / Input (lines 1-9); "User Scenarios & Testing" with prioritised user stories P1..Pn, each having "Why this priority", "Independent Test" and Given/When/Then "Acceptance Scenarios" (11-69); "Edge Cases" (71-79); "Requirements" with `FR-001` style "System MUST ..." lines and an inline `[NEEDS CLARIFICATION: ...]` marker convention (81-99); "Key Entities" (101-104); "Success Criteria" with `SC-001` measurable outcomes (106-118); "Assumptions" (120-131).

Rules the `specify` prompt adds: at most 3 `[NEEDS CLARIFICATION]` markers, prioritised scope > security/privacy > UX > technical (`specify.md:128-133`); no implementation detail in the spec (`specify.md:286-289`, 322-343); after writing, generate `checklists/requirements.md` (content-quality, requirement-completeness, feature-readiness items, lines 148-187) and re-validate up to 3 times (197-201); remaining markers are turned into at most 3 multiple-choice questions shown to the user (203-236).

### plan.md (step 5 for us)

Template (`refs/spec-kit/templates/plan-template.md`): Summary (7-9); Technical Context with Language/Version, Primary Dependencies, Storage, Testing, Target Platform, Project Type, Performance Goals, Constraints, Scale/Scope (11-35); "Constitution Check" with the note "GATE: Must pass before Phase 0 research. Re-check after Phase 1 design." (37-41); Project Structure including the documentation tree and a source tree with options to delete (43-102); "Complexity Tracking" table that must be filled only when the constitution check has violations (104-111).

The `plan` prompt runs Phase 0 (`research.md`: Decision / Rationale / Alternatives considered, `plan.md:114-135`) and Phase 1 (`data-model.md`, `contracts/`, `quickstart.md`, lines 137-159), and errors on unjustified gate failures or unresolved clarifications (`plan.md:69,164`). Notable: the plan is a design document, not a phased delivery plan; the "phases" in it are research/design phases, not commits or PRs. Our step 5 (phases, each a commit or PR) is closer to the phases in `tasks.md` below.

### tasks.md (steps 5-6 for us)

Template (`refs/spec-kit/templates/tasks-template.md`): Phase 1 Setup, Phase 2 Foundational ("No user story work can begin until this phase is complete", lines 48-75), one phase per user story in priority order, each with Goal, Independent Test, optional tests and implementation tasks plus a "Checkpoint" line (77-146), final Polish phase (150-159), then "Dependencies & Execution Order", parallel examples and "Implementation Strategy" (163-241).

Task line format (`refs/spec-kit/templates/commands/tasks.md:150-169`): `- [ ] T001 [P] [US1] Description with file path`. Checkbox is mandatory; ID is sequential in execution order; `[P]` only if parallel; `[US#]` only on story-phase tasks; a file path is mandatory. Ordering inside a story is tests (if any) -> models -> services -> endpoints -> integration (`tasks.md:215-217`). The prompt also requires every constrained field in `data-model.md` to be cited by `Entity.field` in an implementing task, and the analyze prompt checks it (`tasks.md:81,197-204`; `analyze.md:153-164`).

How tasks are marked done: the `implement` prompt tells the agent to mark each completed task `[X]` in tasks.md (`refs/spec-kit/templates/commands/implement.md:169`), to halt if a non-parallel task fails and continue other `[P]` tasks (163-168). That checkbox file is the only saved task state in the prompt flow. The prompt does not say "resume from the first unchecked task"; it only reads tasks.md (`implement.md:91`) and shows unchecked checklist counts (61-64). Resume is therefore implied by the checkboxes but not specified (unverified as designed behaviour).

Tests are optional: "Only generate test tasks if explicitly requested in the feature specification or if user requests TDD approach" (`tasks.md:148`); the tasks template notes tests must be written first and must fail (`tasks-template.md:83-85`). The constitution template has a "Test-First (NON-NEGOTIABLE)" example principle (`constitution-template.md:17-19`).

`converge` is a later addition: after implement it reads spec/plan/tasks as sole source of intent, assesses the code, and its only write is appending a `## Phase N: Convergence` section of new tasks to tasks.md. It never edits spec, plan, existing tasks or code, and leaves tasks.md byte-for-byte unchanged if nothing is missing (`refs/spec-kit/templates/commands/converge.md:59-88`). Repeat implement/converge until "Converged" (`README.md:123`).

### Constitution and steering (how it constrains the agent)

- Template: `[PRINCIPLE_n_NAME]` placeholders for 5 principles, two free sections, a Governance block, and a `Version | Ratified | Last Amended` line (`refs/spec-kit/templates/constitution-template.md:1-50`).
- The `constitution` prompt: semver bump rules MAJOR/MINOR/PATCH (`constitution.md:100-103`), principles must be "declarative, testable" with MUST/SHOULD (125), writes an HTML "Sync Impact Report" comment at the top that is "expected to be removed before the amended constitution file is committed" (112-120), and a "Scope Guard" that refuses to execute feature/code requests found in the input (21-38).
- How it binds: `specify`, `clarify`, `plan`, `tasks`, `implement` each "IF EXISTS: Load `/memory/constitution.md`" (`specify.md:119`; `clarify.md:71`; `plan.md:64`; `tasks.md:68`; `implement.md:96`). `plan` evaluates the Constitution Check gate and errors on unjustified violations (`plan.md:68-69`). `analyze` treats the constitution as "non-negotiable"; any conflict is CRITICAL and must be fixed in spec/plan/tasks, not by diluting the principle (`analyze.md:60,170`). `converge` makes a MUST violation in code its highest-severity finding (`converge.md:85-88`).
- The constraint is therefore prompt-level only: nothing blocks the agent mechanically; each command reads the file and is told to obey. (Inference from the above; no enforcement code was found for the constitution in the files read.)
- Customisation: edit `.specify/memory/constitution.md` via the prompt; or replace templates with a project override file (`common.ps1:451-453`) or a preset. Presets can `replace`, `prepend`, `append`, `wrap` (with a `{CORE_TEMPLATE}` placeholder) or `replace-section` a template (`common.ps1:834-871`). The bundled `lean` preset replaces five commands with template-free prompts (`refs/spec-kit/presets/lean/preset.yml:15-45`, `README.md:19-21`). A `constitution-sync` preset also exists (`refs/spec-kit/presets/constitution-sync/preset.yml`; contents not read).

### Gates (where it stops for a human or runs checks)

| Gate | What it checks / does | Where |
|---|---|---|
| Spec quality checklist | Generated by `specify`, 16 items; spec is revised until items pass or 3 iterations are used | `specify.md:148-201` |
| Clarify | Coverage scan over a 10-category taxonomy; at most 5 questions, one at a time, each with a recommended option; answers recorded under `## Clarifications / ### Session YYYY-MM-DD` as `- Q: ... -> A: ...` and merged into the right spec section | `clarify.md:73-147,182-198` |
| Custom checklist | "Unit tests for English": requirement-quality items, reviewer-owned; the command must not tick items | `checklist.md:9-37`; `checklist-template.md:8-9` |
| Constitution Check | In `plan`; ERROR on unjustified violation | `plan-template.md:37-41`; `plan.md:69` |
| Analyze | Strictly read-only; detection passes for duplication, ambiguity, underspecification, constitution alignment, coverage gaps, inconsistency; max 50 findings; severity CRITICAL/HIGH/...; offers remediation only on explicit approval | `analyze.md:58,123-166,170-171` |
| Implement pre-gate | Counts checklist checkboxes; if any unchecked, STOP and ask "proceed anyway? (yes/no)" | `implement.md:56-88` |
| Converge | Append-only gap finder after implementation | `converge.md:71-83` |
| Workflow `gate` step | In the Python workflow engine: `review-spec` and `review-plan` gates with options approve/reject, `on_reject: abort`; in a non-TTY it returns PAUSED so the run can be resumed later with `specify workflow resume`; EOF counts as reject | `refs/spec-kit/workflows/speckit/workflow.yml:50-68`; `refs/spec-kit/src/specify_cli/workflows/step/gate/__init__.py:21-33,181-182,199-213,269-287` |

Note the shipped `speckit` workflow has gates after specify and after plan, but none after tasks and none after implement (`workflow.yml:44-80`). No gate is attached to PR creation anywhere in the files read; Spec Kit has no PR step.

### Extension hooks

Prompts begin with a "Pre-Execution Checks" block that tells the model to read `.specify/extensions.yml`, find `hooks.before_<command>` / `hooks.after_<command>`, skip `enabled: false`, and either offer the hook (optional) or print `EXECUTE_COMMAND: <command>` and actually run it (mandatory) (`specify.md:27-58,240-272`). The `condition` field is deliberately not evaluated by the model ("leave condition evaluation to the HookExecutor implementation", `specify.md:33-34`). The bundled `git` extension registers `before_specify` -> `speckit.git.feature` (mandatory: creates the branch) and optional `speckit.git.commit` hooks before/after every command (`refs/spec-kit/extensions/git/extension.yml:42-130`). So branch creation and auto-commit are model-driven hooks that call the PowerShell/bash scripts below.

### Workflow state (the Python engine)

`specify workflow run` persists state at `.specify/workflows/runs/<run_id>/state.json`, plus `inputs.json`, a snapshot of `workflow.yml` and an append-only `log.jsonl` (`refs/spec-kit/docs/workflows/api.md:250-277`). Completed steps are replayed on `specify workflow resume <run_id>`; the docs warn that an uncheckpointed side effect can repeat (`refs/spec-kit/docs/workflows/developing.md:139`). This is the only real resumable-run mechanism, and it needs the Python CLI.

## Artefact type

- **Prompts / skills**: nine command templates (`refs/spec-kit/templates/commands/{constitution,specify,clarify,plan,checklist,tasks,analyze,implement,converge}.md`), each with YAML frontmatter (`description`, `handoffs`, `scripts: sh/ps/py`). Installed for Copilot as skills `speckit-<name>/SKILL.md` (see Copilot section).
- **Templates** (artefact skeletons): five Markdown files plus `vscode-settings.json`.
- **Process**: the chain itself, plus a YAML workflow (`workflows/speckit/workflow.yml`).
- **CLI**: `specify` (Python).
- **Scripts**: Bash, PowerShell and Python triplets for path resolution and file scaffolding.
- **Hooks**: two kinds: model-read `.specify/extensions.yml` hooks, and agent runtime events written to `.github/hooks/speckit.json` for Copilot (`refs/spec-kit/src/specify_cli/integrations/copilot/__init__.py:174-191`; the hook files themselves were not read).
- Not an MCP server in the core flow. `src/specify_cli/mcp_server/` and `docs/overview/mcp.md` exist but were not analysed.
- Repo-local skills: two `SKILL.md` under `refs/spec-kit/.github/skills/` (`add-community-extension`, `code-review`) are for maintaining Spec Kit itself, not for users (`analysis/_inventory/spec-kit.txt:234-240`).

## Runtime dependencies

### The twelve PowerShell scripts, each read end to end

Method: every `.ps1` listed in the inventory was read in full. "External commands" means anything that is not a PowerShell cmdlet or .NET call. Key: Python is only reached through `Get-Python3Command` and the two inline Python snippets in `common.ps1`, and through a fallback in `update-agent-context.ps1`.

| Script | External commands called | Runs with only PowerShell + git? |
|---|---|---|
| `refs/spec-kit/scripts/powershell/common.ps1` (library, dot-sourced) | `python3` / `python` / `py -3`, each also probed with `--version` and `-c 'import yaml'` (lines 336-357); inline Python run with `-c` to parse `preset.yml` (643-702); `markdown_sections.py` run for `replace-section` strategy (846-849). Throws "Python 3 and PyYAML are required to resolve preset template composition" if a `preset.yml` exists and no Python (632-634). No git. | Yes for the no-preset path. Python is reached only inside `Resolve-TemplateContent` when a preset directory with a `preset.yml` is installed. Without presets and overrides it reads the file directly (lines 781-796). |
| `refs/spec-kit/scripts/powershell/check-prerequisites.ps1` | None itself. Dot-sources `common.ps1`; `-Template` calls `Resolve-TemplateContent` (156-162). | Yes (same preset caveat). |
| `refs/spec-kit/scripts/powershell/create-new-feature.ps1` | None. Does not call git; it only makes `specs/<NNN>-<name>/spec.md` from the resolved spec template and writes `.specify/feature.json` (287-329). | Yes (same preset caveat). |
| `refs/spec-kit/scripts/powershell/resolve-template.ps1` | None itself; calls `Resolve-TemplateContent` (25). | Yes (same preset caveat). |
| `refs/spec-kit/scripts/powershell/setup-plan.ps1` | None itself; copies `plan-template` to `plan.md` if absent (42-78). | Yes (same preset caveat). |
| `refs/spec-kit/scripts/powershell/setup-tasks.ps1` | None itself; resolves `tasks-template`, lists available docs (59-70). | Yes (same preset caveat). |
| `refs/spec-kit/extensions/git/scripts/powershell/git-common.ps1` | `git` (`rev-parse --is-inside-work-tree`, line 11). | Yes. |
| `refs/spec-kit/extensions/git/scripts/powershell/auto-commit.ps1` | `git rev-parse` (77), `git diff --quiet HEAD`, `git diff --cached --quiet`, `git ls-files --others` (190-192), `git add .` (228), `git commit -q -F <tempfile>` (236). Parses `git-config.yml` with regex, no YAML library (104-175). | Yes. Note it stages everything with `git add .`. |
| `refs/spec-kit/extensions/git/scripts/powershell/initialize-repo.ps1` | `git rev-parse`, `git init -q`, `git add .`, `git commit --allow-empty -q -F` (58, 72-82). | Yes. |
| `refs/spec-kit/extensions/git/scripts/powershell/create-new-feature-branch.ps1` | `git branch -a` (114), `git remote` (132), `git ls-remote --heads` (136), `git fetch --all --prune` (168), `git config user.name` / `user.email` (308,311), `git checkout -q -b` (529), `git rev-parse --abbrev-ref HEAD` (539), `git branch --list` (540), `git checkout -q` (546). Sources `common.ps1` or the `git-common.ps1` fallback (211-232). | Yes. Needs a git remote reachable only for number detection; failure is swallowed. |
| `refs/spec-kit/extensions/github/scripts/powershell/resolve-tasks.ps1` | None. | Yes. |
| `refs/spec-kit/extensions/agent-context/scripts/powershell/update-agent-context.ps1` | `ConvertFrom-Yaml` if such a command exists (181); else `ConvertFrom-Json` (193); else `python3`/`python` with PyYAML (205-251). No git. | Yes if the config is JSON-compatible or `ConvertFrom-Yaml` is available; otherwise it prints a warning and skips (264-267). Whether `ConvertFrom-Yaml` exists on a stock machine was not verified from the repo. |

No `.ps1` calls bash, uv, or the `specify` CLI. All twelve avoid shell-quoting traps by passing commit messages via a temp file (`auto-commit.ps1:230-238`, `initialize-repo.ps1:76-85`).

PowerShell version: the docs say PowerShell 7+ (`pwsh`) is required for the scripts, and the Python launcher uses `pwsh -File` falling back to `powershell -File` (`refs/spec-kit/docs/installation.md:11,111-123`; `refs/spec-kit/src/specify_cli/events/__init__.py:279-282,731-734`). Comments inside the scripts claim Windows PowerShell 5.1 compatibility (`common.ps1:59-66,227-229`). Which is true on our machines is a question for us.

### What the Python `specify` CLI does, and what we would lose without it

Package: `specify-cli`, requires Python >= 3.11 and 11 dependencies including typer, pyyaml, pydantic, mcp and lark (`refs/spec-kit/pyproject.toml:6-19`). Installed via `uv tool install` (`refs/spec-kit/README.md:73-83`). It has 308 files under `src/specify_cli/`; I read only the parts cited here.

| CLI feature | What it does (ref) | Lost without it |
|---|---|---|
| `specify init` | Picks an integration and script type (default `ps` on Windows, `sh` elsewhere, `command_init.py:648-659`), installs the bundled templates, scripts, commands, workflow and extensions from inside the wheel, so it works offline (`pyproject.toml:31-60`) | The scaffolding step. We would copy the 5 templates, 12 scripts and commands into the repo ourselves; trivial for a one-time copy, but then there is no upgrade path. |
| Command rendering | Turns each `templates/commands/*.md` into an agent-specific file: picks the `ps` line from the `scripts:` frontmatter and substitutes `{SCRIPT}`, replaces `$ARGUMENTS`/`{ARGS}`, `__AGENT__` and every `__SPECKIT_COMMAND_<NAME>__` token (`refs/spec-kit/src/specify_cli/integrations/base.py:1205-1223,1257-1266,1296-1310`) | Critical. The raw command files contain unresolved tokens (for example `__SPECKIT_COMMAND_PLAN__` at `plan-template.md:5`), so they are not usable as skills as-is. We would write a renderer (about 100 lines of Java or PowerShell; effort S). |
| Agent detection | `check_tool(selected_ai)` fails init if the agent CLI is missing, but only when `requires_cli` is true (`command_init.py:623-639`); for Copilot `requires_cli` is False (`copilot/__init__.py:161`) | Nothing for Copilot. |
| Template download / catalogs | Extensions, presets, workflows and bundles are fetched from catalogs with a download-security layer (`command_init.py:954-971`; `src/specify_cli/_download_security.py` exists, not read) | Community extensions, presets (including any ADO or Confluence community extension listed in `refs/spec-kit/extensions/catalog.community.json:6-18,1769-1791`; not evaluated). We do not need these. |
| Preset / override composition | Python also implements the full resolver (`src/specify_cli/presets/_resolver.py`, not read); the PowerShell resolver in `common.ps1:539-875` calls Python for manifests | Layered templates. We would use plain override files only. |
| Workflow engine | Runs YAML workflows (steps, gates, switch, loops, fan-out), checkpoints to `.specify/workflows/runs/` and resumes (`docs/workflows/api.md:98-160,250-277`) | The only machine-enforced gate and resume mechanism. Our Spring MVC UI on the Copilot SDK would have to supply this. |
| Hook events | Writes `.github/hooks/speckit.json` mapping canonical events to Copilot's `sessionStart`, `preToolUse`, `postToolUse`, `sessionEnd`, `userPromptSubmitted`, `agentStop` (`copilot/__init__.py:174-191`) | Event handlers. Not needed for slice 1. |
| Python script variants | `scripts/python/*.py` twins of every script, chosen with `--script py` (`installation.md:91-107,122-123`) | Not relevant; we would not choose `py`. |

Dependency table:

| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| Python >= 3.11 + `specify-cli` + uv | init, rendering, workflow engine, catalogs (`pyproject.toml:6-19`; `README.md:73-76`) | Yes | A Java or PowerShell renderer for commands and a one-time copy of templates; skip the rest | S for render + copy; L for a workflow engine with gates and resume | Copilot CLI loads skills from `.github/skills/` itself (`docs/integrations/copilot.md:20-26`); a workflow engine is not covered |
| PowerShell 7+ (`pwsh`) | The 6 core + 6 extension scripts (`installation.md:11,111`) | No (we have PowerShell; version unverified) | Reuse the scripts as they are, or replace with prompt-only logic | S | n/a |
| Python + PyYAML inside `common.ps1` | Preset manifest and `replace-section` composition (`common.ps1:624-702,846-849`) | Yes | Drop presets; use only `.specify/templates/overrides/<name>.md`, which needs no Python (`common.ps1:451-453,562-568`) | S | n/a |
| git | Branch creation, auto-commit, init (`create-new-feature-branch.ps1:529`, `auto-commit.ps1:228-236`) | No (we have git) | Keep, but note it uses `git add .` and prefers committing on the feature branch | S | ADO repos are git |
| Bash scripts (13 `.sh`) | Same scripts for Linux/macOS | Yes | Not used on our machines | none | n/a |
| Node/JS | Only six docs-site `.js` catalog widgets (`_inventory/spec-kit.txt:1056-1062`); not part of the flow | Yes | Not needed | none | n/a |
| ADO | Auth provider `src/specify_cli/authentication/azure_devops.py` for downloading catalogs (`azure_devops.py:1-37`); no ADO repo, PR or pipeline automation in the core | n/a | We need our own ADO PR creation | M | ADO has the REST API / `az repos`; not provided by Spec Kit |

## Copilot CLI compatibility

Verdict: **works with changes** (we cannot use the installer; the content is reusable).

Evidence:

- Layout (default, "skills"): `.github/skills/speckit-<command>/SKILL.md` (`refs/spec-kit/docs/integrations/copilot.md:20-26`; `refs/spec-kit/src/specify_cli/integrations/copilot/__init__.py:137-142`). Frontmatter is `name`, `description`, `compatibility`, `metadata` (`base.py:2208-2220`). Invocation is `/speckit-specify`, `/speckit-plan`, etc. (`README.md:114-121`).
- Layout (opt-in `--commands`): `.github/agents/speckit.<cmd>.agent.md` plus a companion `.github/prompts/speckit.<cmd>.prompt.md` whose whole content is `---\nagent: speckit.<cmd>\n---\n`, plus a merge into `.vscode/settings.json` (`copilot/__init__.py:163-168,701-779`; `docs/integrations/copilot.md:71-82`). The module docstring calls the integration "GitHub Copilot in VS Code" (`copilot/__init__.py:1`), while the docs page and class docstring say "VS Code IDE + CLI" (`docs/integrations/copilot.md:3-4`; `copilot/__init__.py:146-153`).
- Copilot CLI is documented specifically: the doc page links "Copilot CLI", refers to GitHub's Copilot CLI skills documentation, and records a manual check on "Copilot CLI 1.0.70" showing the model calls its `skill` tool for `speckit-specify` and that an explicit `/speckit-specify` runs (`docs/integrations/copilot.md:3-4,38-46`). In the commands layout "Copilot CLI can select an agent through `/agents`" (`docs/integrations/copilot.md:81-82`).
- Headless dispatch for workflows: `copilot -p "<prompt>"` with `--yolo` by default, optional `--model`, `--reasoning-effort`, `--context`, `--output-format json`; in commands mode `--agent speckit.<cmd>` (`copilot/__init__.py:417-433,500-523`; `docs/integrations/copilot.md:113-142`). `--yolo` default conflicts with our "agents never merge/deploy" posture unless constrained; `SPECKIT_COPILOT_ALLOW_ALL_TOOLS=0` turns it off (`docs/integrations/copilot.md:118-120`).
- Copilot-specific frontmatter `disable-model-invocation: true` is documented as not listed in GitHub's CLI docs, and the authors say it is "not a hard block" (`docs/integrations/copilot.md:38-46`).
- Changes needed for our use: (1) a renderer replaces `{SCRIPT}`, `$ARGUMENTS`, `__SPECKIT_COMMAND_*__` tokens at install time; (2) the Copilot SDK (Java) web UI is not mentioned anywhere; I searched only `docs/integrations/copilot.md` and the Copilot integration module, so "not found" applies to those files, not the whole repo; (3) the model-read hooks block (`.specify/extensions.yml`) relies on the model reading YAML, which works in any agent but is not deterministic.
- The prompts tell the agent to run shell commands (`{SCRIPT}`, `git rev-parse --git-dir 2>/dev/null` at `implement.md:106`). The `2>/dev/null` form is POSIX; the agent would adapt it, but it is a Bash-ism in a prompt.

## Model use

- The Spec Kit prompts themselves do not name models.
- The workflow engine lets each `command` or `prompt` step set `model`, `reasoning_effort` and `context_size`, with a workflow-level default and a step override; an empty value unsets it (`refs/spec-kit/docs/workflow-steps/types.md:28-36,206-240`). For Copilot CLI these map to `--model`, `--reasoning-effort <none|minimal|low|medium|high|xhigh|max>`, `--context <default|long_context>` (`docs/integrations/copilot.md:124-134`).
- Escalation after failure: not found. A search of `docs/` for "escalat" and "fallback model" found nothing relevant. The gate step has `on_reject: abort|skip|retry` but retry re-runs the same step with the same settings (`gate/__init__.py:207-211`).
- So Spec Kit gives a place to put a model per step; the policy (Sonnet default, Opus after failure) would be ours.

## Licence

- `refs/spec-kit/LICENSE`: MIT, "Copyright GitHub, Inc." (lines 1-3; permission grant 5-13, standard MIT warranty text 15-21). Read in full.
- `refs/spec-kit/extensions/template/LICENSE`: a second licence file (MANIFEST lists it). Not read; same repo, so MIT is likely but unverified.
- `refs/spec-kit/pyproject.toml` has no `license` field (lines 1-19), consistent with MANIFEST's "Manifests with no licence field: 1 pyproject.toml".
- Enterprise reuse: allowed under MIT with the copyright notice and licence text kept in copies or substantial portions. Community extensions in the catalogs carry their own licences (the two catalog entries read show MIT, e.g. `catalog.community.json:416`) and were not audited.

## Coverage of first-slice steps

| # | Step | Helps? | How (refs) |
|---|---|---|---|
| 1 | Design doc exported from Confluence to .docx | No | No .docx handling. A community "Confluence Extension" is listed (`extensions/catalog.community.json:1769-1791`) but was not read and is described as create/read/update Confluence docs, not Word export. |
| 2 | Ingest: .docx -> Markdown, chunks | No | Nothing found in the repo. A search for `docx` in non-test files only hit the name "agentdocx" in the community catalog (`catalog.community.json:405-418`). |
| 3 | Grilling session to clarify requirements | Yes | The `clarify` prompt: taxonomy scan, max 5 questions, one at a time, recommended answer, answers written back into the spec (`clarify.md:73-147,182-198`). `specify` also asks up to 3 questions (`specify.md:203-236`). It is not as adversarial as a "grill" but the structure is directly reusable. |
| 4 | Spec | Yes | `spec-template.md`, `specify.md`, quality checklist (`specify.md:148-201`), analyze. Strongest fit. Note it forbids implementation detail in the spec (`specify.md:286-289`), so a Confluence design doc with design decisions needs a split into spec and plan content. |
| 5 | Detailed plan in phases, each phase a commit/PR | Partly | `plan-template.md` and `plan.md` give a design plan (research, data model, contracts, quickstart). Delivery phases are in `tasks.md` (Setup, Foundational, one per user story, Polish), each with a Checkpoint (`tasks-template.md:48-159`). Nothing maps a phase to a commit or PR. `analyze` checks plan/spec/tasks consistency before implementing (`analyze.md:123-166`). |
| 6 | Task list with saved state, resumable | Partly | `tasks.md` with `- [ ] T### [P] [US#]` and `[X]` marking by the implement prompt (`tasks.md:150-169`; `implement.md:169`). Resume is not specified in the prompt. The Python workflow state in `.specify/workflows/runs/` is real resume but needs Python (`docs/workflows/api.md:250-277`). |
| 7 | TDD where it makes sense | Partly | Optional test tasks, tests before implementation, "write tests first, ensure they fail" (`tasks.md:148`; `tasks-template.md:83-85`; `implement.md:152`). No red/green verification loop in the prompts. |

## Verdict

**Borrow the ideas and adapt the artefact structure; skip the CLI and the workflow engine.**

- Adapt: the five templates (spec, plan, tasks, constitution, checklist) and the `clarify`, `analyze`, `converge` and `tasks` prompts. They are MIT, short, and are the closest published match to our steps 3-6. Replace Python, Node and other stack examples with Spring Boot/Maven and add the Confluence-origin traceability that Spec Kit lacks.
- Borrow: the constitution with semver and a "Sync Impact Report"; the `[NEEDS CLARIFICATION]` marker with a hard cap; append-only `converge`; the "checklist = unit tests for requirements" idea; the tasks line format with IDs and `[P]`; the rule that a task cites the data-model field it implements; and the pattern of a resolver script that returns JSON paths to the prompt.
- Skip: `specify` CLI (Python 3.11, uv, 11 packages), presets/extensions/bundles/catalogs, the 40-agent integration registry, `--yolo` dispatch.
- Risk in adopting verbatim: command files are tokenised and need our own renderer; prompts embed Bash idioms; the git extension commits with `git add .` which can pull in unrelated files; the shipped workflow has no gate after tasks or before PR creation.

## Not read and unknowns

- **Python (735 files).** Read in full: `src/specify_cli/workflows/step/gate/__init__.py` (375 lines) and `src/specify_cli/integrations/copilot/__init__.py` (883 lines). Read in part: `src/specify_cli/integrations/base.py` (lines 1090-1119, 1225-1274, 2180-2250, plus grep hits), `src/specify_cli/command_init.py` (lines 600-659 plus grep), `src/specify_cli/events/__init__.py` (grep lines only), `src/specify_cli/authentication/azure_devops.py` (grep only), `pyproject.toml` (full). Everything else (about 725 files: the other 40+ integrations, bundles, presets, extensions, workflow engine core, expressions, MCP server, all of `tests/`, `docs/generate_*.py`, `.github/scripts/*.py`, the `scripts/python/` twins) was not read.
- **Other files not read.** `scripts/bash/*.sh` and `extensions/*/scripts/bash/*.sh`; `scripts/python/*.py`; `extensions/*/commands/*.md` except grep hits on `git`; `bundles/`, `extensions/assess`, `extensions/bug`; `docs/` except the pages cited; `spec-driven.md`; `CHANGELOG.md`; `newsletters/`; `design/`; `.github/workflows/`; the `tests/hooks/` fixtures; `presets/constitution-sync`, `presets/scaffold`, `presets/self-test`; `extensions/template/LICENSE`.
- **Command templates partly read.** `analyze.md` read lines 52-70, 120-171 and by grep (headings); `checklist.md` lines 1-40 and headings; `converge.md` lines 55-100 and headings; the Pre/Post-Execution hook boilerplate blocks were read once (in `specify.md`, `clarify.md`, `constitution.md`) and assumed identical elsewhere (unverified for `plan`, `tasks`, `implement`, `analyze`, `checklist`, `converge`).
- **Unknowns.** Whether the `ps` scripts really run on Windows PowerShell 5.1 (comments say yes, docs say 7+). Whether `ConvertFrom-Yaml` exists on our machines. Whether the agent-hook mechanism (`.specify/extensions.yml`) is followed reliably by the Copilot CLI model. How `implement` behaves when re-run mid-way through a partially ticked tasks.md. Any web documentation at github.com/github/spec-kit was not fetched; the local clone was sufficient for every claim above. The `github.github.io/spec-kit` docs site was not fetched.

## Questions for us

1. Do our developer machines run PowerShell 7 (`pwsh`) or Windows PowerShell 5.1? Spec Kit documents 7+ for its scripts. If 5.1 only, which of the six core scripts (all of which only resolve paths and copy templates) do we still want, and is it simpler to do that scaffolding in Java so the Spring UI and the CLI share it?
2. Our steps 3-6 span "grilling", "spec", "phased plan", "task list". Spec Kit's spec forbids implementation detail and its plan is a design doc, not a delivery plan. Do we want to keep that split (spec = what, plan = how, tasks = phases/commits) or merge Confluence design decisions straight into the plan? That choice decides whether we keep `spec-template.md` as is.
3. Where should human approval gates be enforced: inside the prompts (as Spec Kit's `implement` STOP and ask), or in our own orchestrator (the Java SDK app and the pipeline), as Spec Kit's `gate` step does in Python? Only the second is deterministic and resumable.
4. Should each plan phase map to one commit or PR, with the tasks.md checkbox state committed with it? Spec Kit stores task state only as `[X]` in tasks.md and has no PR step; we would need to define the phase-to-PR rule and who ticks the box.
5. Do we want a project constitution as a single file read by every command (Spec Kit style, prompt-enforced), and how would we enforce it mechanically in ADO (for example a pipeline check on constitution-linked rules) rather than by prompt alone?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 54 cited paths exist. The brace citation `templates/commands/{constitution,...,converge}.md` was expanded by hand: all nine files exist.
- **Checked:** the core PowerShell scripts call Python only for preset template composition (`refs/spec-kit/scripts/powershell/common.ps1:342-354`, `:633`); `update-agent-context.ps1` falls back to Python + PyYAML only when YAML parsing fails (`refs/spec-kit/extensions/agent-context/scripts/powershell/update-agent-context.ps1:202-208`). No bash or uv calls found in any .ps1.
- **Checked:** the repo's contributor rules require PowerShell 7 or later for all its PowerShell (`refs/spec-kit/AGENTS.md`, "PowerShell Compatibility"), matching this file's finding.
- **Checked:** Copilot CLI is documented: skills at `.github/skills/speckit-<command>/SKILL.md`, and a manual check on Copilot CLI 1.0.70 (`refs/spec-kit/docs/integrations/copilot.md:3-4`, `:20-26`, `:38-46`).
