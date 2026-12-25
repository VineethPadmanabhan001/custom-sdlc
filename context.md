# Context: enterprise AI software factory

Last updated: 2026-12-12. **Signed off by the user on 2026-12-12** ("Please go ahead"). Phase 2 (grilling) is closed. Phase 3 chose Shape C (D-046). The Phase 4 design was approved on 2026-12-12 (D-050), and Phase 5 (build) starts with the spike on the VDI. Facts found later are added here and flagged to the user.

Each fact is marked:
- **[confirmed]**: stated by the user, or checked against source or official docs (the source is named).
- **[assumed]**: our working assumption, waiting for the user to confirm.
- **[open]**: not known yet; tracked in `decisions.md`.

## Summary for sign-off (2026-12-12)
The grilling's agreed picture in one page. The sections below hold the detail and sources.

1. **Goal.** Our own AI workflows and skills for building Spring Boot APIs, adaptable by teams. Pilot: one team of 5–15. Roles: developers run it; the tech lead reviews; BA or product owner, QA and API designers take part through the developer.
2. **First slice.** A greenfield API, from a Word design doc to PRs:
   - Ingest the Word file in Java or PowerShell.
   - Grill all four parts of the design (requirements, flow, each integration's mappings, the final API mapping) against each other and against the existing Swagger contract.
   - Record clarifications and deviations in a Markdown file.
   - Open a plan PR, then one stacked PR per phase, with TDD where it makes sense.
   - The slice ends at PRs. Flux is out of scope. A fictional sample design stands in until a real one is available.
3. **Where it runs.** A persistent, image-managed Windows VDI with Java 17+ (projects use Java 25), Word and Windows PowerShell 5.1. There is no PowerShell 7, no Azure CLI and no Node. Copilot CLI is 1.0.96. Outbound traffic: Copilot, ADO Services and the internal Maven mirror only; not github.com. The user's personal laptop is not representative.
4. **Two front ends, one definition.** The CLI and a local Spring MVC UI on the Copilot Java SDK (`com.microsoft:copilot-sdk`) share the same skill and agent folders. The UI drives the installed CLI as its engine (D-053), so both run the same version; changes are still tested in both. The UI adds:
   - Click-to-advance between stages.
   - Review pages.
   - A grilling Q&A screen with export.
   - A progress view with resume.
   - A usage view.
   - Live progress while a task runs.
5. **Autonomy.** Agents draft, branch, commit and open PRs, and never merge or deploy. That limit and the traffic limit are fixed in the tooling. All gates start off: the developer clicks to move on. When a team turns a gate on, it passes only by an ADO PR approval.
6. **State and record.**
   - Task state: a plan file with checkboxes, committed with the code.
   - Audit record: git history, the clarifications record and the plan, with an AI trailer on AI-assisted commits.
   - The Swagger repo is read-only at a pinned commit; humans raise contract changes.
7. **Engineering.**
   - Baseline: Java 25, Spring Boot 4, JUnit 6 and contract tests. Build, unit and contract tests run locally before each PR.
   - Branch policies, pipelines, JaCoCo, SonarQube and security scans belong to the enterprise.
   - Standards come from the parent POM, then a sample repo, then our own three instruction levels (platform, team, domain), with nothing locked.
8. **Models and cost.** Haiku, Sonnet and Opus are enabled.
   - Each step's agent names its model: Sonnet by default, Opus for planning and after two failures, Haiku where a test checks the output. The CLI behaviour gets tested on the VDI first.
   - Enterprise plan, $250 per developer per month. Token efficiency becomes a goal after the pilot.
9. **Build choices.**
   - Java or PowerShell by default; MCP is optional and never required.
   - ADO through the in-house Java module (PAT authentication), stubbed for now.
   - Low setup: intelligent defaults and a one-time setup.
10. **Success measures.** Lead time; fewer late requirement defects; accepted output; adoption and satisfaction.

**Carried into the design as open items**, none blocking:
- Q-019: the SDK runtime on the VDI.
- Q-021: the CLI model test, in the first build spike.
- Q-024: the format of a real Confluence export.
- Q-029: pipeline thresholds.
- Q-031: PAT scopes and lifetime.
- Q-035: details of the user's laptop SDK app.
- Q-036: baselines for the success measures.

## Mission
Design an enterprise "software factory": our own AI workflows and skills covering the SDLC for Spring Boot APIs, flexible enough for teams to adapt. Learn from public projects, reuse their approaches, and build a framework that fits our context. [confirmed, kickoff]

## Design principles
These apply to every design choice that follows.
1. **Low setup.** Developers must not face many settings, or adoption will not happen. Intelligent defaults and a one-time setup. [confirmed, round 2]
2. **MCP is optional.** Local MCP servers may be used, but nothing may depend on them. If MCP is blocked, every workflow still runs. [confirmed, round 2]
3. **No internet traffic from developer machines** generated by the framework. [confirmed, round 2] The only allowed outbound traffic: Copilot model endpoints, ADO Services (`dev.azure.com`), and Maven through the internal mirror. github.com is **not** allowed, so skills and plugins cannot be fetched from GitHub at run time. [confirmed, round 2b]
6. **Token efficiency later.** Not a constraint for the pilot, but once the pilot proves out, efficient token and context management becomes a requirement. The design should leave room for it. [confirmed, round 2b]
4. **No assumptions from the user's personal PC.** The work so far runs on a personal laptop that may not match the target developer VDI. Nothing about the VDI is inferred from it. [confirmed, round 2]
5. **Build in Java or PowerShell by default.** See "Developer machines and stack limits". [confirmed, kickoff]

## What we build and how it ships
- Spring Boot APIs, built with Maven. [confirmed, kickoff]
- Code and CI in Azure DevOps (ADO): ADO repos and ADO Pipelines. [confirmed, kickoff] It is **ADO Services** (cloud, `dev.azure.com`). [confirmed, round 2b]
- **ADO branch policies, pipelines and security scanning are the enterprise's.** The framework does not define or change them; it works with whatever a repo has. [confirmed, round 6]
- **Local pre-checks:** before opening each PR, the framework runs the build, unit tests and contract tests locally, so PRs rarely fail in the pipeline. JaCoCo, SonarQube and security scans stay in the enterprise pipeline. [confirmed, round 6]
- Deployment through Flux CD. [confirmed, kickoff]
- **Engineering baseline:** Java 25, Spring Boot 4, JUnit 6. Mockito: [assumed]. [confirmed, round 4]
- **Quality practices in use:** a JaCoCo coverage gate and SonarQube (or similar static analysis) in the ADO pipeline. **Contract tests are not in use today**: the framework introduces them (design.md DD-22). [corrected by the user, 2026-12-12; round 4 had listed them as in use] Testcontainers is not standard. [confirmed, round 4] Coverage threshold and Sonar quality-gate settings: [open]
- **Standards come in layers**, in this order [confirmed, round 5]:
  1. The internal **parent POM**.
  2. A **sample repo**, where one is provided.
  3. **Instructions at three levels:** common to the whole platform, per team, and per domain used by teams.
  The framework defines **its own three instruction levels** (platform, team, domain): their format, where they live and which level wins. The organisation's real instructions are mapped into them later; until then the framework ships its own sample content. [confirmed, 2026-12-12] Designed in Phase 4.
- **Nothing is locked at the platform level.** The platform level supplies defaults; teams and domains may change anything in the instructions. [confirmed, round 6]
- The two hard limits, agents never merge or deploy (D-002) and no traffic beyond Copilot, ADO and the Maven mirror (D-015), are **fixed**. They are enforced by the tooling rather than by instructions: the framework's ADO interface has no merge or deploy operation, and the framework's own controls limit traffic (design.md DD-15), because the proxy lets internet traffic through (D-010). No team setting can change them. [confirmed, round 7; egress corrected after review comment R-4]
- **Flux is out of scope for the pilot.** The first slice ends at PRs; deployment manifests for the new API follow the team's existing process. Revisit after the pilot. [confirmed, round 8]

## Audit record
- The record of AI-assisted work is the git history (commits and PRs), the clarifications record and the plan file. **Every AI-assisted commit carries a trailer line** marking it. No separate run log in the pilot. [confirmed, round 8] Trailer wording: [assumed, for example `AI-assisted: GitHub Copilot (<model>)`; settled in Phase 4]

## Developer machines and stack limits
- The target is a **developer VDI** (Windows). [confirmed, round 2]
- The VDI is **persistent**, built from a **managed image**. The user profile (`~/.copilot` included) survives logoff, and tools arrive through the image, so the one-time setup can ship in the image or as one approved installer. [confirmed, round 2b]
- **Code reaches the VDI only once,** as the finished solution. After that, the team can change it there. Before the build, the user can look and type on the VDI by hand, carrying no code, and bring back notes. [confirmed, the user, 2026-12-13; D-054, D-055]
- The image includes **Java 17 or later** and **Microsoft Word**. [confirmed, round 3]
- PowerShell 7 (`pwsh`) and the Azure CLI (`az`) were not selected, so they are taken as absent: scripts target **Windows PowerShell 5.1**, or the logic lives in Java. [assumed, round 3]
- An **in-house Java module** exists that calls Azure through the Azure SDK, with a command-line client built on Picocli. It **covers ADO** (repos, PRs, work items), and agents may call it as a tool. [confirmed, rounds 3–4] It authenticates with a **personal access token (PAT)**. [confirmed, round 5]
- **For now, ADO is a stub:** the workflow calls an ADO interface with a dummy implementation. The in-house CLI tool is plugged in later by the user. [confirmed, 2026-12-12] PAT storage, scopes and lifetime wait until then. [deferred, Q-031]
- Developer machines have Java and PowerShell only. Skills, scripts, hooks and tools must run on that stack. [confirmed, kickoff]
- Where a project depends on Node, Python, Bash or a downloaded binary, the default is to build our own equivalent in Java or PowerShell. Use what Copilot CLI, ADO, Maven or the pipelines already provide where that covers the need. Suggest a third-party Java or PowerShell tool only if clearly better than building. Where building is not realistic, the user decides on an exception after seeing what we would lose and the effort. [confirmed, kickoff]
- Copilot CLI on the user's personal PC: version 1.0.96, installed manually. [confirmed, round 2] **Not** evidence for the VDI.
- Copilot CLI on the VDI: **version 1.0.96**. [confirmed, 2026-12-12] Install route: [open, low priority]
- By agent 9's reading of the changelog, 1.0.96 has what interactive use needs: skills, custom agents with `model`, `preToolUse` hooks, session resume. It lacks hooks in headless `-p` mode (1.0.100) and the JSON failure record for `-p` (1.0.110). [agent 9, changelog paraphrase; not re-checked]
- The Copilot Java SDK can carry its own runtime, built from a newer CLI release (the SDK repo pins 1.0.126-2). The UI does not use it by default (D-053), so the CLI (1.0.96) and the UI run the same engine. [confirmed by the lead, `refs/copilot-sdk/nodejs/package.json:8`; D-053 on 2026-12-13]
- The current SDK (`com.microsoft:copilot-sdk`) uses its own engine by default, but it can start any runtime at a given path, the installed CLI included (`RuntimeConnection.forSpawnedStdio(path)`; it runs `copilot --server --no-auto-update --stdio`). It refuses an engine whose protocol version it does not accept: 2.0.12 accepts 4 only, while `com.github:copilot-sdk-java` 1.0.34 (the same SDK under its earlier name) accepts 2 to 3. The CLI's stored sign-in is reused. [confirmed by the lead from the SDK source and the published jars, 2026-12-13; corrects the 2026-12-12 entry, which said the SDK never uses the installed CLI; the protocol version of CLI 1.0.96 is checked in the spike]
- **A version gap, if the fallback brings one back, is accepted.** Instead of pinning both to one version, every skill and agent change is tested in both the CLI and the UI. [confirmed, round 6; D-053]
- Local MCP servers (for example a Spring AI MCP server run by the developer) are allowed. [assumed, round 2: "let's assume"]

## Network
- Internet access exists through a corporate proxy. [confirmed, round 2]
- The documentation sites in the catalogue (design.md Appendix A) are reachable from the VDI, and the user considers that enough for security. [confirmed by the user, 2026-12-12] Whether the jar reaches them through the proxy with the Windows sign-in is spike item 16.
- The framework must generate no internet traffic from developer machines. [confirmed, round 2] Consequences: no hosted doc-lookup services (Context7's hosted API, for example), no run-time package or template downloads, no telemetry. **Exception (D-047):** agents may read documentation pages from a platform-owned allow list of documentation sites, only through the jar, with no web search. [user decision, review comment R-4]
- Allowed outbound from the VDI: Copilot model endpoints (CLI and SDK), ADO Services at `dev.azure.com`, and Maven through the internal mirror. Nothing else, github.com included. [confirmed, round 2b] **Added 2026-12-26:** a person can open GitHub in the browser on the VDI (the user). The rule above still holds for what the framework and its agents do; the source is fetched from GitHub by hand, once (D-092). The download is done by hand, in the browser, and the organisation's repo for aisdlc is an Azure DevOps repo the user creates by hand (the user, 2026-12-26).
- Consequence: our skills, agents and plugins reach developers through an internal route (an ADO repo, the managed image, or the internal Maven mirror), never from GitHub. The Copilot SDK's Maven artefacts must be available through the internal mirror. [assumed, follows from round 2b]

## AI tooling
- The team runs the full GitHub Copilot CLI, which they call "gh copilot". It is not the older `gh` suggest/explain extension. [confirmed, round 1]
- The user is building a Spring MVC application on the GitHub Copilot SDK to drive the workflows. [confirmed, kickoff]
- **The UI runs locally on each developer's VDI**, under that developer's own Copilot login. No shared server, no multi-user sign-in. [confirmed, round 2b]
- The Copilot SDK repo has moved from `github/copilot-sdk` to `microsoft/copilot-sdk`; the old URL redirects. [confirmed, GitHub API 2026-12-12]
- `github/copilot-sdk-java` at commit `4324542` contains no Java source, only a documentation site. The 4,309 Java files are in `microsoft/copilot-sdk`. [confirmed, inventory 2026-12-12] What that means for the Java SDK's release and support: [open, agent 8]
- Copilot plan: **Enterprise**. Each developer has a **$250 per month** limit. Not an issue for the pilot; after the pilot, token and context efficiency matter. [confirmed, round 2b]
- Who sets the model policy, and how the $250 limit maps to Copilot's billing units (agent 9 reports a move to "AI credits" on 2026-06-01). [open; agent 9 claim under check]

## Models
- Today: Sonnet does most build work; Opus is used after a failure and for complex scenarios. [confirmed, round 1]
- **Starting routing rule** [confirmed, round 2]:
  - Sonnet by default.
  - Opus for the spec and plan steps, and after two failed attempts. A red build or a failed review counts as a failure.
  - Haiku only on steps whose output a script or test can check.
  - The workflow switches models, not the developer by hand.
  - Phase 4's skill evals measure each step on each tier; Haiku is adopted only on evidence.
- **How routing works** [confirmed, round 9]: each workflow step is a custom agent whose `model` field picks its tier, with an Opus twin of each step's agent used after two failed attempts. The CLI and the UI read the same agent files. The SDK honours per-agent models (checked in source). For the CLI, the behaviour is documented in its own help but not yet run; the test runs on the VDI in the first build spike (Q-021). If the CLI ignores the field, the CLI prompts the developer to switch with `/model`, while the UI keeps switching automatically.
- **All three tiers are enabled for the company:** Haiku is enabled [confirmed, round 8], and Sonnet and Opus are in use [confirmed, round 1].

## Runtime
- Two front ends: Copilot CLI and the Spring MVC UI through the Copilot SDK, both on the developer's machine. Both are driven from **one definition of each workflow**. [confirmed, rounds 1–2]

## What the UI does beyond the CLI
[confirmed, round 8]
- **Stage advance:** the developer clicks to move between stages (D-022).
- **Review pages:** the clarifications record and the plan, readable in the UI, with comments that go back to the agent.
- **Grilling Q&A screen:** the questions with their status (open, answered, sent to the BA), and an export of the open ones for non-developers (D-040).
- **Progress view:** stages, phases and tasks from the plan file, with resume after an interruption.
- **Usage view:** model and AI credits per stage and run.
- **Live progress while a task runs:** "don't keep the developer staring at a blank screen." The UI shows what the agent is doing as it happens (streamed messages, tool calls, current task). The SDK supports streaming (agent 8; `java/AGENTS.md` asks consumers to handle delta events).

## Tooling facts the design rests on
Each was checked by the lead against source or official docs (Step 4). Details and citations are in the "Lead verification" section of each `analysis/*.md`.
- **Java SDK:** `com.microsoft:copilot-sdk`, in `microsoft/copilot-sdk` under `java/`; Java 17 or later; MIT. `github/copilot-sdk-java` is archived. [confirmed, `refs/copilot-sdk-java/README.md:5`]
- **No separate CLI install for the SDK:** the runtime comes in a per-platform classifier JAR (Windows: `win32-x64`) and runs in-process. During the Rust migration that JAR also carries a `copilot.exe` started as an embedded host. Both are extracted to `~/.copilot/runtime-cache/`. [confirmed, `refs/copilot-sdk/README.md:44,53`; `adr-007:28-36`; `NativeRuntimeLoader.java:32-43`]
- **One definition is feasible:** the SDK accepts explicit skill, agent, hook, instruction and plugin directories per session, so it can point at the same `.github/skills` and `.github/agents` the CLI reads. Config discovery is off by default. [confirmed, SDK source and `docs/v2-breaking-changes.md:305`] Identical parsing by both: [open, Q-021]
- **Model routing in the SDK:** model per session, per custom agent, and changeable mid-session; not per message. [confirmed, SDK source] **In the CLI:** `--model` per invocation; `model` is in the custom-agent schema, but the CLI honouring it is not stated in the docs. [open, Q-021]
- **Copilot CLI on Windows without Node:** WinGet or the standalone executable; only npm needs Node 22+. The CLI works with Windows PowerShell 5.1; the docs' PowerShell hook examples need PowerShell 7. [confirmed, docs.github.com 2026-12-12]
- **Hooks** can run PowerShell (`powershell` field) or a program directly (`exec` + `args`, CLI only), so a hook can be a Java jar. [confirmed, hooks reference]
- **Billing:** Copilot usage is measured in AI credits; Enterprise includes 3,900 credits per user per month, pooled. Per-token list prices: Opus 5.5 is twice Sonnet 5.5; Haiku 5.5 is about a twentieth of Sonnet 5.5. [confirmed, docs.github.com 2026-12-12] How the user's "$250 per developer" maps to credits: [open]
- **ADO PRs:** Copilot CLI has no first-party ADO PR tooling; the GitHub MCP server disables itself for ADO repos. [agent 9, not re-checked; Q-022]

### From the CLI on the user's personal laptop (2026-12-12, version 1.0.125)
The laptop is the user's own machine with a personal Copilot account. **It is not the company VDI**, and nothing about the VDI, the company account or company policy is inferred from it (principle 4, D-013). Only product-level facts, which do not depend on the account, carry over.

Product-level facts (true of the CLI wherever it runs):
- **Auto-update is on by default.** On the laptop it moved the CLI from 1.0.96 to 1.0.125 unnoticed. Any install the framework relies on must turn auto-update off and pin the version (Q-032). [confirmed, `copilot --version`; matches agent 9's `autoUpdate` default]
- **`model` in agent files is documented by the CLI itself:** "model picks the model the agent runs on, or a list of models to try in order." [confirmed, `copilot help agents`, 1.0.125] A runtime test is still needed (Q-021).
- **Model IDs the CLI knows** include `claude-haiku-5.5`, `claude-sonnet-5.5`, `claude-opus-5.5`. [confirmed, `copilot help config`, 1.0.125] Which are enabled for the company: [open, row 10]
- **JSON output reports model and agent metrics** (`modelMetrics`, `agentMetrics`), so tests can check which model ran and usage can be measured (D-016). [confirmed, `copilot help billing`]
- **Each session keeps a live event log** at `~\.copilot\session-state\<id>\events.jsonl`, written as the session runs. A subagent shows as `subagent.started` (agent name, model), and its tool calls carry `parentToolCallId`, so one agent's steps can be picked out. A shell command's output is logged only when the command ends. It is the CLI's internal file, not a documented interface (D-060). [confirmed, laptop, CLI 1.0.96, 2026-12-13]
- **A session's default model is set by the account, not by us.** On the personal account it was `gpt-5.6-luna`. The company default is unknown, so workflows always name their model explicitly (D-011). [confirmed for the personal account only, CLI log]

Personal laptop only (says nothing about the company):
- The personal account's organisation policy disables third-party MCP servers and the built-in GitHub MCP server.
- The laptop has **no Copilot licence**, which is why Copilot CLI refuses it (403 "not authorized to use this Copilot feature"). CLI tests cannot run on the laptop. [confirmed, round 8]
- The user has a Spring MVC app running on the Copilot Java SDK on the laptop. Its approach (SDK version, runtime mode, authentication) is useful input for the UI design (Q-035), but it is not evidence that the SDK runs on the VDI (Q-019).

## Users
- One pilot team of 5–15 people. [confirmed, round 1]
- **Roles that use the workflow** [confirmed, round 6]:
  - **Developers** run it (ingest, grilling, plan, build) from the CLI or the UI.
  - The **tech lead** reviews plans and PRs (gates are off, but they still read them).
  - A **BA or product owner** answers grilling questions about requirements and mappings.
  - **QA** uses the clarifications and plan to design tests, or reviews the generated tests.
  - **API designers** take part. Presumably they own the design doc's API mappings and the Swagger contract, so contract deviations go to them. [assumed]
- **Non-developers take part through the developer.** The developer runs the workflow; open grilling questions are exported as a short document for the BA, product owner or API designer; their answers are recorded in the clarifications record. Non-developers need no setup in the pilot. [confirmed, round 7] Export format: Markdown, plus Word when a reader prefers it. [assumed]

## Where it hurts today, and how success is measured
- **Pain points** in the current path from story to production: requirement gaps found late, boilerplate code, writing tests, and review and rework cycles. All four. [confirmed, round 7] The first slice touches each one: grilling (gaps), plan and build (boilerplate), TDD (tests), and a plan PR followed by small phase PRs (review).
- **Success measures** for the pilot [confirmed, round 7]:
  1. Lead time, from design doc to first PR or to all phases merged, against similar past work.
  2. Fewer late requirement defects, meaning defects or rework traced to unclear requirements.
  3. Accepted output: generated code and tests that reviewers accept without major rework.
  4. Adoption and satisfaction: pilot developers who keep using it, and what they say.
- Where the "before" figures for measures 1 and 2 come from (past ADO work items, PR history, team estimate): [open, Q-036]

## Autonomy
- Agents draft, and may create branches, commits and PRs. [confirmed, round 1]
- Gates (spec, plan, PR) exist but are **all disabled at first**; the developer advances stages by clicking in the UI. When a team enables a gate, a human approves it through an ADO PR. [confirmed, rounds 1, 3, 4]
- Agents never merge and never deploy. [confirmed, round 1]

## First slice: a greenfield API
[confirmed, round 1; step 4 reworded in round 3]
1. The design doc lives in Confluence with no API access, so it is exported to Word.
2. Ingest: convert the export to text or Markdown and split it into chunks, in Java or PowerShell (Apache POI, for example). No Python, no pandoc.
3. A grilling session to clarify unclear requirements.
4. **Clarifications record** (was "Spec"): the spec already exists before development, as the Confluence design doc plus a Swagger/OpenAPI spec in a separate ADO project's repo. The workflow does not write a new spec. Clarifications, corrections and deviations from the existing spec are kept in a Markdown file in the repo. [confirmed, round 3]
5. A detailed implementation plan in phases, each phase a commit or PR.
6. A task list with saved state, so interrupted sessions can resume.
7. TDD where it makes sense.

What the design docs contain: tables, diagrams or images, and endpoint or payload details. Comments and tracked changes were not selected, so they are not usual. [confirmed, round 3]
- A design doc normally has four parts: **high-level functional requirements**, the **flow of the API**, a **mapping table for each integration**, and the **final API mapping table**. All four must be reviewed and grilled to make sure they are good enough. [confirmed, 2026-12-12]
- No real design doc is available. Slice 1 works from a fictional sample with those four parts, `docs/sample-design/` (Order Status API, with a Word file, a diagram and a stand-in OpenAPI contract). It contains seeded gaps; the answer key is in `evals/sample-design/`. [confirmed, 2026-12-12]
- Whether a real export is OOXML .docx or HTML with a .doc extension: [deferred, Q-024; no real export to check]. Word is on the VDI, so a PowerShell script can have Word re-save either form as .docx before Apache POI reads it.
- Diagrams and images cannot be read as text. Ingest saves them as files and flags them for the grilling step. [assumed]
- Ingestion runs on the developer's machine, because the UI does too. [assumed]

### Gates, state and approvals
- **All gates are disabled at first.** The developer moves the workflow from one stage to the next with a click in the UI. [confirmed, round 4 follow-up] The CLI needs an equivalent explicit step (for example a command), so both front ends behave the same. [assumed]
- Gates are configurable ("need flexibility") and can be switched on later, per team. [confirmed, round 3] When a gate is on, it is passed only by an ADO PR approval, never by a commit. [confirmed, round 3]
- **PR shape:** a plan PR first (plan file + clarifications record), then one PR per implementation phase. [confirmed, round 4] With gates off, the workflow does not wait for these PRs to be approved; merging them stays a human action in ADO (agents never merge).
- **Task state:** a plan file in the repo with phase and task checkboxes, committed in the feature branch with each task's code, so the CLI and the UI read the same state. [confirmed, round 3]
- **Phase branches stack:** each phase branches from the previous phase's branch, so the developer never waits for a merge. Each PR shows only its own phase's diff and is retargeted once the PR before it merges. [confirmed, round 5]

### Existing contract
- The Swagger/OpenAPI repo in the other ADO project is **read-only** for the workflow, read at a **pinned commit**. Deviations go in the clarifications record; a human raises any contract change with its owners. [confirmed, round 4]

## Glossary
Terms we use in this work. Fuzzy terms are flagged until the user settles them.

| Term | Meaning | Avoid | Source |
|---|---|---|---|
| Copilot CLI | The full GitHub Copilot command-line agent the team runs | "gh copilot" in written docs, because it is also the name of the older `gh` suggest/explain extension | round 1 |
| UI | The Spring MVC application on the Copilot SDK that drives the workflows; runs on the developer's machine | "portal", "dashboard", "UI server" | kickoff, round 2 |
| Developer machine | The developer VDI where the CLI, the UI and the builds run | "laptop" (the user's personal PC is not the target) | round 2 |
| Workflow | An ordered set of stages (for example ingest → grill → spec → plan → tasks → build) with gates between them; one definition serves both the CLI and the UI | "pipeline" (means ADO Pipelines here) | round 1; meaning [assumed] |
| Skill | A folder with a `SKILL.md` and optional scripts or resources that an agent loads on demand | | analysis pending |
| Gate | A point where a human must approve before the workflow continues: spec, plan, PR. All disabled at first; when enabled, passed only by an ADO PR approval | "check" (used for automated checks) | rounds 1, 3, 4 |
| Stage advance | The developer's click in the UI (or the CLI equivalent) that moves the workflow to the next stage when no gate is enabled | "approval" (an advance is not an approval) | round 4 |
| Existing spec | The Confluence design doc plus the Swagger/OpenAPI file in the other ADO project, both written before development | "our spec" (we do not write one) | round 3 |
| Clarifications record | The Markdown file in the repo that holds clarifications, corrections and deviations from the existing spec | "spec.md" | round 3 |
| Failure (for model routing) | A red build or a failed review; two failures escalate the step to Opus | | round 2 |
| First slice | The first end-to-end use case: greenfield API from a Word design doc to PRs | "MVP", "pilot" (the pilot is the team) | round 1 |
| One-time setup | What a developer does once to start using the framework; everything after that runs on defaults | | round 2 |
| Lead | The main session model (Opus) that keeps the grilling, verification and decisions | | plan |

## Unknowns ledger
**Known unknowns** (questions we know to ask): the round 2b–4 items and the tracker rows marked open in `decisions.md`.

**Unknown knowns** (the user will recognise them when shown an example):
- What a good spec and a good phased plan look like to this team. Cheap resolution: show a sample spec and plan from Spec Kit and Superpowers once the analysis is in, and ask for reactions.
- How the UI should feel and what it shows beyond the CLI. Cheap resolution: a mock with fake data.
- What "too many settings" means in practice: how many one-time steps a developer will tolerate. Cheap resolution: write the one-time setup as a numbered list and ask.

**Suspected unknown unknowns** (to be settled by the analysis, the Step 4 checks or the user):
- VDI application control may block the SDK's extracted `runtime.node` and `copilot.exe` in the user profile. Risk: high. Cheap resolution: run a minimal SDK app on the VDI (Q-019).
- A Confluence "Export to Word" file may be HTML with a .doc extension, not OOXML .docx, which changes the ingest parser. Risk: medium (Word on the VDI can re-save it as .docx). Cheap resolution: open one export in Notepad (Q-024).
- Without PowerShell 7, hooks that run PowerShell are untested on 5.1. Java through `exec` + `args` avoids the question. Risk: medium.
- ADO PATs expire (organisation policy sets the maximum lifetime), so the "one-time" setup becomes a recurring renewal. Risk: medium, deferred while ADO is a stub (Q-031).
- **Engine versions.** If the UI cannot drive the installed CLI and falls back to the SDK's own engine (D-053), the CLI (1.0.96) and the UI run different engine versions, so the same skill or agent could behave differently. Risk: medium, accepted for that case (round 6). Mitigation: test every skill and agent change in both front ends (D-038).
- The CLI and the SDK may parse the same skill and agent files differently, and the CLI may ignore an agent's `model`. Risk: medium (both are supported on paper). Cheap resolution: a 15-minute test (Q-021).
- An agent can "pass" a gate by committing its own artefact if approval is just "committed" (seen in ai-native-sdlc). Risk: medium (Q-023).
- Copilot traffic from the VDI may need proxy settings and a custom CA certificate for both the CLI and the Java SDK (two configs to keep in step). Risk: medium.
- The VDI's Copilot CLI version may predate skills, custom agents or hooks. Risk: medium.
- Reused skill text may carry a licence that forbids enterprise reuse (the Anthropic docx skill, for one). Risk: medium.
- ADO is the cloud service and allowed, but Copilot CLI has no first-party ADO PR tooling (agent 9: the GitHub MCP server disables itself for ADO repos). Creating PRs and reading work items needs our own route (the `az` CLI, the ADO REST API from Java or PowerShell). Risk: medium.
- The Copilot Java SDK's runtime JARs are large (about 150 MB per platform, agent 8). The internal Maven mirror must proxy them. Risk: medium.
- Windows path length or invalid file names in skill folders. Risk: low.
