# Phase 4 design: the AI software factory (Shape C)

Date: 2026-12-12. Status: **draft for the user's approval**; nothing is built before approval (Phase 5).
Inputs: `context.md` (signed off), `decisions.md` (D-001 to D-046), `synthesis.md` (Shape C chosen, D-046), and the verified `analysis/` files.

**Version caveat.** Statements about Copilot CLI behaviour come from the CLI's own help text (version 1.0.125, read on 2026-12-12), from docs.github.com, or from the SDK source in `refs/copilot-sdk`. The VDI runs CLI **1.0.96**. Every CLI-dependent choice below is listed in the spike (section 9), which checks it on the VDI before the build relies on it.

Design decisions in this document are numbered DD-1, DD-2 and so on. Once the design is approved, they move to `decisions.md`.

## 1. The shape in one picture

```text
 Developer VDI (persistent, managed image)
 ┌─────────────────────────────────────────────────────────────────────────────┐
 │  Copilot CLI (interactive)                Spring MVC UI (localhost)         │
 │    /aisdlc:next, /aisdlc:grill ...          Next button, live progress,     │
 │                                             Q&A, reviews, progress, usage   │
 │        │ reads                                   │ reads (Copilot Java SDK)  │
 │        ▼                                         ▼                           │
 │  ONE DEFINITION: platform plugin "aisdlc" (skills, agents, instructions,    │
 │  hooks, templates) + team kit + repo instructions                           │
 │        │ skills call                             │ links as a library        │
 │        ▼                                         ▼                           │
 │  aisdlc.jar: ingest, check, state, questions, precheck, commit, pr (stub)    │
 │        │ reads and writes                                                    │
 │        ▼                                                                     │
 │  Service repo: docs/aisdlc/<feature>/ (design chunks, findings, questions,   │
 │  clarifications.md, plan.md, state.yaml), code, tests                        │
 └─────────────────────────────────────────────────────────────────────────────┘
   Outbound only: Copilot endpoints, ADO Services (stubbed for now), Maven mirror
```

- **DD-1. Work in Markdown, control in Java.** Skills, agents and instructions say *what to do*. The jar decides *where we are, what is next, whether a check passed, and whether to escalate*. The agent never decides workflow state alone.
- **DD-2. One jar, two ways in.** The CLI reaches the jar through skills (shell commands) and hooks. The UI uses the same jar as a Java library. State, checks and escalation are one implementation.

## 2. The first-slice workflow, stage by stage

All gates are off by default (D-022). The developer moves on with the UI's **Next** button or the CLI's `/aisdlc:next`. Both call `aisdlc state advance`, which refuses only if a stage's exit check fails, or if a gate a team has switched on is not yet satisfied.

| # | Stage | Who does it | Model | Inputs | Outputs (in `docs/aisdlc/<feature>/`) | Exit check (deterministic, jar) | Gate (off by default) |
|---|---|---|---|---|---|---|---|
| 0 | **Start** | jar (`aisdlc start`) | none | Path to the design Word file; contract location | Feature folder, plan branch, `state.yaml` | Folder and branch exist | none |
| 1 | **Ingest** | jar (`aisdlc ingest`) | none | Design `.docx` | `design/design.md`, `design/chunks/NNN-<heading>.md`, `design/images/`, `design/manifest.json` | Every heading and table accounted for; images listed and flagged for grilling | none |
| 2 | **Pin contract** | jar (`aisdlc contract pin`) | none | OpenAPI file in the other ADO project (the ADO stub reads a local path for now) | `contract/<name>.yaml`, `contract/pin.json` (repo, path, commit) | File parses as OpenAPI | none |
| 3 | **Design check** | jar (`aisdlc check design`) | none | Design chunks, contract | `findings.md` and `findings.json` (F-001...): cross-table and contract inconsistencies | Runs to completion; findings are input to stage 4, not a pass/fail | none |
| 4 | **Grill** | agent `aisdlc:griller` + developer; BA or API designer through the export | Opus (D-011: spec step) | Chunks, findings, contract, platform/team/domain instructions | `questions.md` and `questions.json` (Q-001...: question, recommended answer, answer, who answered, status) | Every finding and question is answered, accepted as an assumption, or deferred | spec gate |
| 5 | **Clarifications record** | agent `aisdlc:griller` | Opus | Answered questions, findings | `clarifications.md`: clarifications, corrections to the design, **deviations from the contract** (owner to raise each), assumptions, deferred items, acceptance scenarios with IDs (S-01...) | Every finding resolved; every deviation has an owner; every requirement has at least one scenario or a waiver | spec gate |
| 6 | **Plan** | agent `aisdlc:planner` | Opus | Clarifications, chunks, contract, standards | `plan.md`: phases (one PR each), tasks with files, scenarios covered and tests; risks; deferred/waived table | Every scenario is covered by a task or waived; phases and tasks well formed | plan gate |
| 7 | **Plan PR** | jar (`aisdlc commit`, `aisdlc pr open --kind plan`) | none | Feature folder | Commit with the AI trailer; plan PR (stub: logged and recorded in `state.yaml`) | PR record exists | plan gate: wait for the ADO approval |
| 8 | **Build phase N** (repeat per phase) | agent `aisdlc:builder`; Opus twin `aisdlc:builder-opus` after two failures | Sonnet, escalating to Opus | `plan.md` phase N, standards, contract | Code and tests on branch `aisdlc/<feature>/pN`, stacked on the previous phase (D-027); tasks ticked in `plan.md` by the jar | `aisdlc precheck` green (build, unit tests, contract tests) for each task | none |
| 9 | **Review phase N** | agent `aisdlc:reviewer` (fresh context, diff only, at most 3 rounds) | Sonnet | Phase diff, plan, clarifications | Review notes in `reviews/pN.md`; fixes by the builder | No unresolved blocking finding after 3 rounds; otherwise stop and tell the developer | none |
| 10 | **Phase PR** | jar (`aisdlc commit`, `aisdlc pr open --kind phase`) | none | Phase branch | Commit with the AI trailer; PR targeting the previous phase branch (retargeted after merges) | PR record exists | PR gate: wait for the ADO approval before the next phase |
| 11 | **Finish** | jar (`aisdlc report`) | none | `state.yaml` | `report.md`: timestamps, attempts, escalations, findings and questions counts (feeds D-041) | All phases have a PR | none |

Human approval points: with gates off, a human approves only by **merging PRs in ADO** under the enterprise branch policy (D-035), and agents never merge (D-036). When a team switches a gate on, the matching `state advance` waits until the jar sees the ADO PR approval (D-020). Until the real ADO tool is plugged in, the stub returns whatever the developer sets.

**Failure and escalation (DD-3).**
- The jar counts failed attempts per task in `state.yaml`. A red `precheck` counts as a failure, and so does a blocking review finding that survives a round.
- On the second failure, `aisdlc state task-fail` answers `escalate: aisdlc:builder-opus`.
  - In the UI, the next attempt automatically runs on the twin agent (the SDK supports a model per agent and `setModel`; checked in the source).
  - In the CLI, the `build` skill hands the task to the twin agent. If the spike shows the CLI ignores an agent's `model`, the skill asks the developer to switch with `/model claude-opus-5.5` instead (D-045).
- Every retry changes something: a fresh context, a stronger model, or a smaller task. Never retry unchanged (borrowed from aiworkspace `tribunal`, Superpowers, pstack).

**Grilling with non-developers (DD-4).** The griller tags questions only a BA or API designer can answer. `aisdlc questions export --format docx|md` writes them to a short document for the developer to send. Answers are entered back with `aisdlc questions answer` (or in the UI's Q&A screen), recording who answered (D-040).

**Review loop (DD-5).**
- In the UI, the review pages save comments to `reviews/<artefact>.md`. The next agent run reads them.
- No agent blocks while waiting for a human: it submits, ends its turn, and the next run picks up from the files. This fits resumable state and avoids long-running tool calls. (Plannotator's own Claude integration moved away from blocking for the same reason; see `analysis/plannotator.md`.)

## 3. Repository layout for a feature

```text
<service repo>/
  .aisdlc/config.yaml                 repo (domain) configuration overrides
  .github/copilot-instructions.md     repo instructions (domain level)
  .github/instructions/*.instructions.md   path-specific rules (applyTo)
  docs/aisdlc/<feature>/
    design/design.md  design/chunks/  design/images/  design/manifest.json
    contract/<name>.yaml  contract/pin.json
    findings.md  findings.json
    questions.md  questions.json
    clarifications.md
    plan.md                           phases and tasks; checkboxes ticked only by the jar
    state.yaml                        workflow state; written only by the jar
    reviews/
    report.md
```

**DD-6. `plan.md` plus `state.yaml`.** D-019 puts task state in a plan file committed with the code. To make it deterministic:
- `plan.md` stays the human-readable plan with checkboxes.
- `state.yaml` holds the machine state: current stage, phase and task; attempts; escalations; PR records; timestamps.
- Only the jar writes `state.yaml` or ticks boxes. A hook denies agent edits to `state.yaml`.
- `aisdlc check state` confirms the checkboxes match `state.yaml` (spec-gate's re-check against the files).
- Both files are committed with each task.

## 4. Catalogue: skills, agents, instructions, hooks and the jar

### 4.1 Skills (platform plugin `aisdlc`, invoked as `/aisdlc:<name>`)
| Skill | What it does | Ideas borrowed from (licence) |
|---|---|---|
| `start` | Creates the feature folder, branch and state through the jar | Spec Kit feature-branch script (MIT), idea only |
| `ingest` | Runs `aisdlc ingest`, summarises the result, lists images needing human description | awesome-copilot `convert-word-to-md` output layout (MIT); context-mode heading-path chunking (ELv2, idea only); Anthropic docx pitfall list (Apache 2.0) |
| `check-design` | Runs `aisdlc check design` and explains the findings | New. The "re-check from files, don't trust the agent" idea from spec-gate (MIT) |
| `grill` | One question at a time, each with a recommended answer and why. Covers all four design parts and the contract. Tags BA and API-designer questions. Stops when every blocking item is resolved | Spec Kit `clarify` (MIT); Addy `interview-me` (MIT); Kiro requirements analysis (idea only); aiworkspace stakes-based assumptions (Apache 2.0); aictrl untrusted-evidence paragraph (MIT); this session's grilling skill |
| `clarify` | Writes `clarifications.md` from the answers | aictrl `spec-review` verdict words (MIT); ai-native-sdlc blocking/non-blocking concerns (MIT); spec-gate scenario IDs and deferred/waived table (MIT); Kiro WHEN/SHALL criteria (idea only) |
| `plan` | Writes `plan.md`: phases as PRs, tasks with files, scenarios and tests; considers two approaches before choosing | pstack `multi-phase-plan` (MIT); Superpowers `writing-plans` (MIT); spec-gate plan fields (MIT); awesome-copilot `structured-autonomy` (MIT, adapted from commits to PRs); poteto `architect` (idea only) |
| `build` | Per task: failing test first where it makes sense, implement, `precheck`, record the result through the jar; follows the jar's escalation | Addy `incremental-implementation` and TDD (MIT); Superpowers resume protocol (MIT, ported to the jar); pstack `tdd` "where cheap" (MIT); awesome-copilot `java-junit` and `spring-boot-testing` (MIT, pinned and edited for Java 25, Spring Boot 4, JUnit 6) |
| `review` | Fresh-context review of the phase diff; findings must be proven; at most 3 rounds | ai-native-sdlc review mechanics (MIT); aiworkspace `tribunal` context wall (Apache 2.0); aictrl review triage (MIT); pstack "only run-proven findings" (MIT) |
| `open-pr` | Commits with the AI trailer and opens the PR through the jar (stub) | aictrl `implement-code-change` "never merge or deploy" (MIT) |
| `next` | Reads the state and runs the next stage's skill: the CLI equivalent of the UI's Next button | Addy `/build` resume (MIT); Superpowers resume protocol (MIT) |
| `status` | Shows the stage, phase, tasks, attempts and open questions | — |

Skill rules (Anthropic conventions, Apache 2.0):
- Frontmatter has `name` and `description` only (plus `disable-model-invocation` where a skill must not trigger on its own).
- Bodies stay under about 500 lines, with `references/` loaded on demand.
- Each skill names the exact jar command and what to do with each result.

### 4.2 Agents (platform plugin)
| Agent | Model (`model:` field) | Used for | Tools |
|---|---|---|---|
| `aisdlc:griller` | `claude-opus-5.5` | Grill and clarify (stages 4–5) | read, search, edit (feature folder), shell (the `aisdlc` jar only) |
| `aisdlc:planner` | `claude-opus-5.5` | Plan (stage 6) | read, search, edit (feature folder), shell (the jar) |
| `aisdlc:builder` | `claude-sonnet-5.5` | Build (stage 8) | read, search, edit, shell (`mvnw`, `git` without push, the jar) |
| `aisdlc:builder-opus` | `claude-opus-5.5` | Build after two failures | as `builder` |
| `aisdlc:reviewer` | `claude-sonnet-5.5` | Review (stage 9) | read, search, shell (`git diff`, the jar) |

- Model IDs are those the CLI lists (`copilot help config`, 1.0.125).
- **Haiku** is not assigned at the start. Candidates are steps whose output a test checks, such as generating DTOs and mappers from the final mapping table (contract tests verify them). Haiku is adopted per step only when the evals show it matches Sonnet (D-011).
- **DD-7. Agents are named, never overridden by name.** The CLI resolves duplicate names differently for skills (the repo wins) and for agents (personal wins). So no customisation relies on shadowing a platform name. A team that wants another model or tool set adds its own agent, and points the stage at it in configuration (`agents.build: team-x:builder`).

### 4.3 Instructions (three levels, additive; D-034)
| Level | File | How it loads in the CLI | How it loads in the UI (SDK) |
|---|---|---|---|
| Platform | `aisdlc/instructions/platform.instructions.md`: autonomy and hard limits, untrusted-input rule, AI trailer, Java 25 / Spring Boot 4 / JUnit 6 defaults, "a more specific level wins on conflict" | In the plugin, or the folder in `COPILOT_CUSTOM_INSTRUCTIONS_DIRS` set by setup | `instructions.setDirectories` |
| Team | `<team-kit>/instructions/*.instructions.md` | Second folder in `COPILOT_CUSTOM_INSTRUCTIONS_DIRS` | Added to the same list |
| Domain / repo | `.github/copilot-instructions.md`, `.github/instructions/*.instructions.md` (`applyTo`) | Repo conventions | The repo is the working directory; `.github/instructions` is passed explicitly too |

All levels load together. Conflicts follow the platform rule "the more specific level wins" (nothing is locked, D-036). The framework ships sample team and domain files, since real ones do not exist yet.

### 4.4 Hooks (same files in the CLI and the UI)
| Hook | Event | Written in | Does | Notes |
|---|---|---|---|---|
| `state-context` | `userPromptSubmitted` | Java (`aisdlc hook prompt`) | Adds `additionalContext`: the current feature, stage, phase, task and next action | The CLI help says this event can add context. The JVM starts each prompt (latency measured in the spike) |
| `guard-files` | `preToolUse` (edit tools) | PowerShell 5.1 | Denies edits to `state.yaml`. When a team enables `gates.writeGuard`, also denies source edits outside the current phase's file list (the ai-native-sdlc write gate) | Fast path checks, no JVM. A failing hook denies; one that times out allows (CLI help) |
| `guard-git` | `preToolUse` (shell) | PowerShell 5.1 | Denies `git push` to protected branch names, `git merge` into them, and force pushes. A second wall behind the jar having no merge or deploy command (D-036) | Enterprise branch policy remains the real control |
| `run-log` | `agentStop`, `sessionEnd` | Java (`aisdlc hook stop`) | Records timestamps in `state.yaml` for lead time (D-041) | — |

In the UI, the same rules run as **Java callbacks** from the jar library (the SDK takes hook handlers as well as hook directories), so there is no process start per tool call.

### 4.5 The jar, `aisdlc` (Java 17, Picocli, one fat jar)
| Command group | Commands |
|---|---|
| Setup | `setup`, `doctor` (Java, CLI and SDK runtime versions; paths; plugin loaded), `update` |
| Feature | `start`, `status`, `report` |
| Ingest | `ingest <docx>` (Apache POI: headings, lists, tables as Markdown, images out, comments kept); `--via-word` re-saves an HTML or old `.doc` export through Word first (PowerShell, Q-024) |
| Contract | `contract pin` (ADO stub: local path) |
| Checks | `check design` (the four parts against each other and the contract; parses tables by their headers), `check clarifications`, `check plan`, `check state` |
| Questions | `questions add`, `answer`, `export --format md|docx` |
| State | `state show`, `advance`, `task-done`, `task-fail` (returns the escalation), `gate status` |
| Build | `precheck` (Maven wrapper: compile, unit tests, contract tests; JUnit 6 and the contract-test setup come from the service's POM) |
| Git and ADO | `commit` (adds the AI trailer, D-042), `pr open`, `pr status` (**ADO interface, stub implementation**, D-033; the in-house Picocli tool plugs in behind the same interface). **No merge or deploy command exists** (D-036) |
| Hooks | `hook prompt`, `hook stop` |
| Config | `config get <key>` (merged: domain over team over platform) |

## 5. Layering and extension (three levels, nothing locked)

| What | Platform (image) | Team (team kit, ADO repo) | Domain / repo (service repo) | Precedence |
|---|---|---|---|---|
| Configuration (`*.yaml`): gates, stage-to-agent map, model tiers per stage, templates, precheck command, phase sizing | `platform.yaml` defaults | `team.yaml` | `.aisdlc/config.yaml` | **Domain > team > platform**, merged by the jar key by key (DD-8) |
| Instructions | `platform.instructions.md` | `instructions/*.md` | `.github/...instructions` | All loaded; the more specific wins on conflict (stated rule) |
| Templates (`clarifications.md`, `plan.md` and so on) | Defaults | Override by file name | Override by file name | Domain > team > platform, resolved by the jar |
| Skills and agents | Plugin `aisdlc:*` | Team plugin or folder with **its own names** | `.github/skills`, `.github/agents` with **own names** | No shadowing (DD-7); stages point to agents through configuration |
| Hooks | Plugin hooks | Optional team hooks | `.github/hooks` | All run (each subsystem's own rules) |
| **Fixed in tooling, not overridable** | The jar has no merge or deploy command; `guard-git` hook; traffic limited by the network | — | — | Not configuration (D-036) |

## 6. Packaging, versioning, distribution and testing

**Packaging (DD-9).** One Maven multi-module build in ADO Pipelines produces three artefacts with **one version number**:
1. `aisdlc-platform-<v>.zip`: the plugin folder (skills, agents, instructions, hooks, templates, `platform.yaml`).
2. `aisdlc-<v>.jar`: the tool.
3. `aisdlc-ui-<v>.jar`: the Spring MVC app (Spring Boot executable jar), with the Copilot Java SDK and its `win32-x64` runtime.

They are published to the internal Maven feed, which the VDI can reach (D-015).

**Distribution.**
- **Image:** the managed image installs a pinned version under `C:\ProgramData\aisdlc\<v>\` (D-014).
- **One-time setup:** `aisdlc setup --team <name>` runs once per developer. It:
  - registers the platform plugin with the CLI (`copilot plugin install <local path>`; fallback: `skillDirectories` plus the instructions folder plus a user hook file);
  - fetches the team kit from ADO into `%USERPROFILE%\.aisdlc\teams\<name>`;
  - sets `COPILOT_CUSTOM_INSTRUCTIONS_DIRS`;
  - turns CLI auto-update off;
  - runs `doctor`.
- **Upgrades:** `aisdlc update` pulls a newer bundle from the Maven feed between image refreshes, and re-pulls the team kit.
- Nothing is fetched from github.com.

**Versioning.**
- Semantic versions.
- A `compatibility.yaml` records the CLI and SDK versions each release was tested with. `doctor` warns when the VDI differs.
- The CLI and SDK engine gap is accepted (D-038), so every release runs the parity tests below.

**Testing (does a skill actually help?).**
1. **Jar unit tests:** ingest against the sample `.docx`, `check design` against the seeded issues, state transitions and escalation, config merging.
2. **Kit lint (`aisdlc lint-kit`):**
   - frontmatter fields and unique names;
   - every referenced file exists;
   - body size budget (the prose-budget ratchet from poteto);
   - no duplicate platform names in team or domain kits.
3. **Evals**, using Anthropic `skill-creator`'s method rebuilt in Java:
   - Each eval case runs with the skill and without it (baseline), several times, reporting mean, standard deviation and the difference.
   - First suite: `evals/sample-design/` (16 seeded issues and 5 contract deviations). It scores the design check plus grilling on issues found and false alarms.
   - Later suites: plan structure on the sample, and building the Order Status API to green contract tests.
   - Graded by code where possible (answer keys, `check plan`), otherwise by a model judge (costs AI credits).
4. **Parity (D-038):** each eval runs in the UI's engine (SDK) and in the CLI. In the CLI it runs non-interactively; hooks do not run in `-p` mode before 1.0.100, so CLI evals cover skills, not hooks, until the CLI is upgraded.
5. **Haiku trials:** the candidate steps' evals rerun on Haiku. Haiku is adopted for a step only if it matches Sonnet within an agreed tolerance (D-011).

## 7. How the CLI and the UI share one definition

| Piece | Copilot CLI | Spring MVC UI (Copilot Java SDK) |
|---|---|---|
| Skills and agents | Platform plugin registered by setup; repo `.github/skills`, `.github/agents` | `SessionPluginOptions.setDirectories(platform)` plus `skills` / `agents` `setDirectories` (team, repo); the checkout is the working directory |
| Instructions | `COPILOT_CUSTOM_INSTRUCTIONS_DIRS` (platform, team) plus repo files | `instructions.setDirectories(...)`, same folders |
| Hooks | Plugin hooks and `.github/hooks` (trusted folder) | The same rules as Java callbacks from the jar; file hooks for team and repo additions |
| Model per stage | The agent's `model` field; `/model` fallback (D-045) | Per-agent model and `setModel` (source-checked) |
| State, checks, escalation | `java -jar aisdlc.jar ...` from skills | The same classes called in-process |
| Stage advance | `/aisdlc:next` → `aisdlc state advance` | **Next** button → `state advance` |
| Questions to the human | Asked in the chat (main agent; subagents cannot ask) | SDK user-input or elicitation callbacks drive the Q&A screen |

**Spring MVC UI (DD-10).**
- Local only, bound to `127.0.0.1`, single user, started with `java -jar aisdlc-ui.jar`, which opens the browser (D-012).
- **Screens:** features list; feature timeline with **Next** and gate badges; **live run panel** streaming the agent's messages, tool calls and current task as server-sent events from the SDK, so there is never a blank screen; grilling Q&A with export; review pages for `clarifications.md` and `plan.md` with block comments; progress (phases and tasks); usage (model and AI credits per stage, from SDK events) (D-044).
- **Per stage run:** one SDK session using that stage's agent. Interrupted runs resume through the SDK's session resume and `state.yaml`.
- **Permissions:** a handler auto-approves the stage agent's allow-list (edits in the repo, `mvnw`, `git` without push, the jar) and asks in the UI for anything else.
- **Authentication:** how the SDK signs in on the VDI (reuse the CLI's stored sign-in, or a token set up once) is a spike item (Q-035 has the user's laptop app as a reference).

## 8. Rollout plan, thinnest slice first

| Step | Weeks (estimate) | Delivers | Done when |
|---|---|---|---|
| **Spike** on the VDI | 1 | Go/no-go on every CLI and SDK assumption (section 9) | Each item checked, design adjusted |
| **Slice 1a: understand the design** | 2–4 | Plugin with `start`, `ingest`, `check-design`, `grill`, `clarify`, `next`, `status`; jar `ingest`, `contract pin`, `check design`, `questions`, `state`; CLI only | On the sample design, evals find most seeded issues with few false alarms (thresholds set after the first baseline run) |
| **Slice 1b: plan and build** | 5–7 | `plan`, `build`, `review`, `open-pr`; jar `check plan`, `precheck`, `commit`, `pr` stub, escalation; hooks | The Order Status API is built from the sample through stacked phase PRs (stubbed) with green contract tests |
| **Slice 1c: the UI** (parallel from week 5) | 5–10 | Feature timeline with **Next**, live run panel, Q&A, progress; then review pages and usage | The whole slice runs from the UI with the same files as the CLI; parity evals pass |
| **Pilot** | after week 10 | 1–2 real features with the pilot team | Measures recorded against the baselines (D-041, Q-036) |
| **After the pilot** | — | Real ADO integration (the user's tool), Haiku trials, token efficiency (D-016), gates per team, Flux (D-043) | — |

## 9. Spike: assumptions to check on the VDI before building
| # | Check | Why it matters | If it fails |
|---|---|---|---|
| 1 | The Copilot Java SDK starts on the VDI; native runtime from `~/.copilot/runtime-cache` allowed by application control (Q-019); how it signs in | The UI depends on it | Install the runtime in the image and point `COPILOT_CLI_PATH` at it; settle authentication |
| 2 | CLI 1.0.96 honours `model:` in a plugin agent (Q-021; probe ready in `evals/cli-model-probe/`) | Automatic escalation in the CLI | The `/model` prompt fallback (D-045) |
| 3 | CLI 1.0.96 installs a plugin from a local path; skills appear as `/aisdlc:<name>`; agents as `aisdlc:<name>` | Distribution of the platform level | `skillDirectories` plus the instructions folder plus a user hook file |
| 4 | `COPILOT_CUSTOM_INSTRUCTIONS_DIRS` and repo `.github/copilot/settings.json` directory lists work on 1.0.96 | Team level loading | Copy team instructions into `~/.copilot/instructions/` at setup |
| 5 | Hooks: the `powershell` field runs under Windows PowerShell 5.1; `userPromptSubmitted` `additionalContext` works; time a JVM start per call | State injection and guards | Move guards to Java callbacks in the UI only; in the CLI rely on skill wording plus `check state` |
| 6 | The SDK loads the same plugin, skill, agent and instruction folders, and behaves the same on a test skill | One definition (D-001) | Pass explicit directories instead of the plugin; note the gaps in parity tests |
| 7 | Apache POI reads the sample `.docx` and, when available, a real Confluence export (Q-024) | Ingest | Word re-save path (`--via-word`) |

## 10. Design decisions in this document
| ID | Decision |
|---|---|
| DD-1 | Work in Markdown, control in Java: the agent never decides workflow state alone |
| DD-2 | One jar used two ways: shell commands for the CLI, a library for the UI |
| DD-3 | The jar counts failures and returns the escalation; every retry changes context, model or task size |
| DD-4 | BA and API-designer questions are tagged, exported to Markdown or Word, and answered back through the jar or the UI |
| DD-5 | No agent blocks waiting for a human: submit, end the turn, resume from files |
| DD-6 | `plan.md` (human view) plus `state.yaml` (machine state), both written by the jar, both committed |
| DD-7 | No customisation by shadowing names; stages point to agents through configuration |
| DD-8 | Configuration merges domain over team over platform, key by key; nothing locked except the fixed limits |
| DD-9 | Three artefacts, one version, published to the internal Maven feed; image plus one-time setup plus `aisdlc update` |
| DD-10 | The UI is a local single-user Spring MVC app on the Copilot Java SDK, with live streaming progress and the same jar in-process |
