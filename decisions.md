# Decisions, open questions and grilling tracker

Last updated: 2026-12-14, after the user approved the technical-inputs change (D-070 to D-078). Companion to `context.md`, which holds the facts. This file holds what was decided, what was rejected, what is still open, and how far the grilling has got.

## Tracker
The kickoff's "cover at least" list, plus row 16. Each row is **open**, **answered** or **deferred** (deferred only by the user). The grilling ends only when no row is open, the lead has summarised the context and the user explicitly agrees.

| # | Topic | Status | Where it stands |
|---|---|---|---|
| 1 | Users and numbers | answered | One pilot team of 5–15 people (round 1). |
| 2 | Team topology | answered | Developers run the workflow; the tech lead reviews; a BA or product owner answers grilling questions; QA uses it for tests; API designers take part (round 6). How non-developers take part: round 7. |
| 3 | Current path from story to production, and where it hurts | answered | All four pain points: requirement gaps found late, boilerplate, writing tests, review and rework cycles (round 7). |
| 4 | Architecture standards, API contracts, testing expectations | answered | Existing Swagger contract, read-only and pinned (rounds 3–4); Java 25, Spring Boot 4, JUnit 6, contract tests vs OpenAPI (round 4); standards layered as parent POM → sample repo → platform, team and domain instructions (round 5). Detail to collect: where each instruction level lives (Q-030). |
| 5 | Quality and security gates | answered | JaCoCo, SonarQube and security scans are in the enterprise pipeline, which the framework does not change; the framework runs build, unit and contract tests locally before each PR (rounds 4, 6). |
| 6 | Approvals, audit and compliance | answered | Gates disabled at first; UI click advances; enabled gates pass only by ADO PR approval (rounds 3–4). Audit record = git history, clarifications record and plan, with an AI trailer on AI-assisted commits (round 8, D-042). |
| 7 | How far agents may act without a human | answered | Draft; create branches, commits, PRs. Never merge or deploy (round 1). |
| 8 | ADO work items, PR policies, pipeline templates | answered | Task state in a repo file (round 3). Plan PR, then one PR per phase; ADO through the in-house Java module, stubbed for now (round 4, follow-ups). Phase branches stack (round 5). Branch policies and pipelines are the enterprise's (D-035, D-037). |
| 9 | Flux repo layout and environment promotion | deferred | Out of scope for the pilot, by the user's choice; the slice ends at PRs (round 8, D-043). Revisit after the pilot. |
| 10 | Copilot licensing, allowed models, MCP policy | answered | Local MCP allowed but never a dependency (round 2); Enterprise plan, $250 per developer per month (round 2b); VDI CLI 1.0.96, gap to the SDK runtime accepted (follow-ups, round 6); Haiku, Sonnet and Opus all enabled (rounds 1, 8). |
| 11 | Network and proxy limits | answered | Corporate proxy exists. Only Copilot endpoints, ADO Services and the internal Maven mirror may be reached from the VDI; github.com may not (rounds 2 and 2b). Proxy and CA settings for the CLI and SDK: Q-018. |
| 12 | What teams may customise; what is mandatory | answered | The framework defines its own platform, team and domain levels (D-034); nothing in them is locked. The hard limits (never merge or deploy; egress) are fixed and enforced by tooling (D-036, confirmed round 7). |
| 13 | What the UI must do that the CLI does not | answered | Stage advance by click (round 4); review pages, grilling Q&A screen with export, progress view, usage view, and live progress while a task runs (round 8, D-044). |
| 14 | How we will measure success | answered | Lead time; fewer late requirement defects; accepted output; adoption and satisfaction (round 7). Baselines: Q-036. |
| 15 | The first use case | answered | Greenfield API from a Word design doc, steps 1–7 (round 1). Step 4 is a clarifications record against the existing spec (round 3). Input until a real doc exists: the sample design in `docs/sample-design/` (follow-ups, D-031). |
| 16 | Model routing | answered | Rule: D-011 (round 2). Mechanism: a model per custom agent, with an Opus twin after two failures; tested on the VDI first, with a `/model` prompt fallback in the CLI (round 9, D-045). |

## Decisions
| ID | Date | Decision | Why | Source |
|---|---|---|---|---|
| D-001 | 2026-12-12 | Two front ends, Copilot CLI on dev machines and the Spring MVC UI on the Copilot SDK, run from one definition of each workflow. | Developers and the UI must not drift apart. | Round 1 |
| D-002 | 2026-12-12 | Agents draft and may create branches, commits and PRs. Humans approve spec, plan and PR. Agents never merge or deploy. | Keeps humans accountable at the points that matter. | Round 1 |
| D-003 | 2026-12-12 | Pilot with one team of 5–15 people. | Small enough to iterate quickly. | Round 1 |
| D-004 | 2026-12-12 | First slice: greenfield API from a Word design doc, through ingest, grilling, spec, phased plan, resumable task list and TDD. | Exercises the whole chain on a low-risk target. | Round 1 |
| D-005 | 2026-12-12 | Ingestion of .docx is done in Java or PowerShell (Apache POI, for example). No Python, no pandoc. | Stack limit on dev machines. | Round 1, kickoff |
| D-006 | 2026-12-12 | Reference repos are shallow clones in `refs/`, treated as untrusted and never executed. Cloning, licence capture and inventory are done by scripts, not models. | Exact, free, and nothing from the repos runs. The kickoff's Haiku inventory was replaced by a script. | Plan (approved) |
| D-007 | 2026-12-12 | Where a reference project has no licence, we reuse ideas only, never text or code. | Kickoff rule. | Kickoff |
| D-008 | 2026-12-12 | Low setup is a design principle: intelligent defaults and a one-time setup; developers should not have to configure much. | Adoption fails otherwise. | Round 2 |
| D-009 | 2026-12-12 | Local MCP servers may be used (for example a Spring AI MCP server), but no workflow may depend on MCP. Every workflow must run with MCP blocked. | MCP may be blocked later; work must go on. | Round 2 |
| D-010 | 2026-12-12 | The framework generates no internet traffic from developer machines, even though a proxy allows it. | Security stance. Exceptions to settle in round 2b. | Round 2 |
| D-011 | 2026-12-12 | Starting model routing rule: Sonnet by default; Opus for spec and plan, and after two failed attempts (a red build or a failed review); Haiku only on steps a script or test can check; the workflow switches, not the developer. Evals in Phase 4 measure each step per tier. | Matches today's practice, makes it automatic, and adopts Haiku only on evidence. Depends on Q-005. | Round 2 |
| D-012 | 2026-12-12 | The UI runs locally on each developer's VDI, under that developer's own Copilot login. No shared server and no multi-user sign-in. | User's plan; removes multi-user auth. | Rounds 2, 2b |
| D-013 | 2026-12-12 | The target environment is the developer VDI. Nothing about it is inferred from the user's personal PC. | The PC may not match the VDI. | Round 2 |
| D-014 | 2026-12-12 | Design for a persistent VDI built from a managed image. The one-time setup ships in the image or as one approved installer. | VDI is persistent and image-managed. | Round 2b |
| D-015 | 2026-12-12 | Allowed outbound traffic from the VDI: Copilot model endpoints, ADO Services (`dev.azure.com`), Maven via the internal mirror. Nothing else; github.com is not allowed. Our skills, agents and plugins are distributed through an internal route. | Security stance (D-010) with its exceptions settled. | Round 2b |
| D-016 | 2026-12-12 | Token and context efficiency is not a pilot constraint, but the design must leave room for it after the pilot. | Enterprise plan with a $250 per developer monthly limit. | Round 2b |
| D-017 | 2026-12-12 | The workflow does not write a spec. The existing spec (Confluence design doc + Swagger/OpenAPI in another ADO project) is the input; clarifications, corrections and deviations go in a Markdown clarifications record in the repo. | The spec is written before development. | Round 3 |
| D-018 | 2026-12-12 | Gates are configurable. The spec gate (tech-lead approval) is off at first, so developers can start the workflow without it. | Adoption first; "need flexibility". Amends D-002. | Round 3 |
| D-019 | 2026-12-12 | Task state is a plan file in the repo with phase and task checkboxes, committed in the feature branch together with each task's code. The CLI and the UI read the same file. | Resumable from either front end; history in git. | Round 3 |
| D-020 | 2026-12-12 | A gate is passed only by an ADO PR approval, never by a commit. | An agent must not be able to approve its own artefact (the weakness found in ai-native-sdlc). | Round 3 |
| D-021 | 2026-12-12 | Scripts target Windows PowerShell 5.1, or the logic lives in Java (Java 17+ is on the image). Nothing requires PowerShell 7 or the Azure CLI. | PowerShell 7 and `az` are not on the VDI image (assumed from round 3). | Round 3 |
| D-022 | 2026-12-12 | **All gates are disabled at first.** The developer moves the workflow from one stage to the next with a click in the UI (the CLI gets an equivalent explicit step). Gates can be enabled later per team; an enabled gate passes only by an ADO PR approval (D-020). Agents still never merge or deploy (D-002). | Adoption first. Supersedes D-018, which turned off only the spec gate. | Round 4 (user follow-up) |
| D-023 | 2026-12-12 | PR shape: a plan PR (plan file + clarifications record) first, then one PR per implementation phase. | Small reviewable PRs; ready for the plan gate when a team enables it. | Round 4 |
| D-024 | 2026-12-12 | The Swagger/OpenAPI repo in the other ADO project is read-only for the workflow, read at a pinned commit. Deviations go in the clarifications record; a human raises contract changes. | Agents do not write to a second project. | Round 4 |
| D-025 | 2026-12-12 | Agents reach ADO (create PRs, read work items, fetch the Swagger repo) through the in-house Java module (Azure SDK + Picocli CLI), called from skills. | It already covers ADO; no `az` on the image; Copilot CLI has no ADO PR tooling. Amended by D-051: agents call ADO only through the `aisdlc` jar's adapter, which calls the module. | Round 4 |
| D-026 | 2026-12-12 | Engineering baseline for generated code and the TDD step: Java 25, Spring Boot 4, JUnit 6 (Mockito assumed), contract tests against the OpenAPI; the pipeline enforces JaCoCo coverage and SonarQube. No Testcontainers. | The team's current practice, except contract tests: the teams have none today, so the framework introduces them (Q-038; corrected by the user 2026-12-12). | Round 4 |
| D-027 | 2026-12-12 | Phase branches stack: each phase branches from the previous phase's branch; its PR shows only that phase's diff and is retargeted once the PR before it merges. | Gates are off, so the developer must not wait for merges (D-022). | Round 5 |
| D-028 | 2026-12-12 | The in-house Java module authenticates to ADO with a PAT. The one-time setup asks for it once and stores it securely (Windows Credential Manager assumed). | The module's existing auth. | Round 5 |
| D-029 | 2026-12-12 | Standards are applied in layers: internal parent POM → sample repo (where provided) → instructions at three levels (platform, team, domain). The framework's instruction layering mirrors these three levels. | How standards already work in the organisation. | Round 5 |
| D-030 | 2026-12-12 | This design workspace is a local git repo; `refs/` is ignored; a commit follows every grilling round. Nothing is pushed. | History for `context.md` and `decisions.md`. | Round 5 |
| D-031 | 2026-12-12 | Until a real design doc is available, slice 1 uses the fictional sample in `docs/sample-design/`: an Order Status API design with the four usual parts, as Markdown source and a generated Word file, plus a stand-in OpenAPI contract. It contains seeded issues; the answer key in `evals/sample-design/` is the first eval of the grilling step. | No access to a real design doc. | Follow-ups |
| D-032 | 2026-12-12 | The review and grilling step covers all four parts of a design doc (functional requirements, API flow, each integration's mapping table, the final API mapping table) and checks each is complete, consistent with the others, and consistent with the OpenAPI contract. | "All will need to be reviewed and grilled to make sure they are good enough." | Follow-ups |
| D-033 | 2026-12-12 | ADO integration is a stub for now: the workflow calls an ADO interface with a dummy implementation. The user plugs in the in-house CLI tool later; D-025 stays the target. | Keeps the build moving without ADO access. | Follow-ups |
| D-034 | 2026-12-12 | The framework defines its own three instruction levels (platform, team, domain): format, locations and precedence. It ships sample content; the organisation's real instructions are mapped in later. Designed in Phase 4. | "You can create your own 3 levels." | Round 6 |
| D-035 | 2026-12-12 | ADO branch policies are the enterprise's decision. The framework neither defines nor changes them, and must work under any policy (agents open PRs; humans merge as the policy requires). | "ADO branch policy is for enterprise to decide." | Round 6 |
| D-036 | 2026-12-12 | Nothing is locked in the instruction levels: the platform level supplies defaults, and teams and domains may change anything. The hard limits of D-002 (never merge or deploy) and D-015 (egress) are fixed and enforced by tooling, not instructions; no team setting changes them. | User chose "nothing locked" (round 6) and confirmed the hard limits stay fixed (round 7). | Rounds 6–7 |
| D-037 | 2026-12-12 | Pipelines and security scanning are the enterprise's. Before each PR the framework runs the build, unit tests and contract tests locally; JaCoCo, SonarQube and security scans stay in the pipeline. | Fewer red PRs without touching enterprise pipelines. | Round 6 |
| D-038 | 2026-12-12 | The engine-version gap between the CLI (1.0.96) and the SDK's bundled runtime (1.0.126) is accepted. Every skill and agent change is tested in both the CLI and the UI. | User chose to accept the gap and test both, rather than pin. **Retired by D-053** if the spike shows the UI can drive the installed CLI; it applies again only with the `mirror` fallback. | Round 6 |
| D-039 | 2026-12-12 | The workflow serves five roles: developers (run it), tech lead (reviews), BA or product owner (answers grilling questions), QA (tests), API designers (contract and mappings). | Pilot team make-up. | Round 6 |
| D-040 | 2026-12-12 | Non-developers take part through the developer: open grilling questions are exported as a short document (Markdown, or Word on request), and the answers go into the clarifications record. No setup for non-developers in the pilot. | Keeps setup to developers only (D-008). | Round 7 |
| D-041 | 2026-12-12 | The pilot is judged on four measures: lead time, fewer late requirement defects, accepted output, and adoption and satisfaction. | All four pain points matter (round 7). | Round 7 |
| D-042 | 2026-12-12 | The audit record is the git history, the clarifications record and the plan file. Every AI-assisted commit carries a trailer line marking it. No separate run log in the pilot. | Traceable without extra tooling. | Round 8 |
| D-043 | 2026-12-12 | Flux and deployment are out of scope for the pilot; the first slice ends at PRs. | Agents never deploy; keep the slice thin. | Round 8 |
| D-044 | 2026-12-12 | The UI adds, beyond the CLI: stage advance by click, review pages with comments back to the agent, a grilling Q&A screen with export, a progress view with resume, a usage view (model and AI credits), and live progress while a task runs, never a blank screen. | The user's list. | Round 8 |
| D-046 | 2026-12-12 | Framework shape **C: skills plus a Java state tool**. Skills, agents and instructions (Markdown) do the work and are the single definition for both front ends. One Java jar (`aisdlc`, Picocli) holds deterministic control: ingest, design and contract checks, task state, failure counting and escalation, pre-PR checks, ADO (stub), commit trailer. Hooks tie the jar into CLI sessions. The Spring MVC UI uses the same jar as a library together with the Copilot Java SDK. | Code where guarantees are needed; keeps the interactive Copilot CLI; works at CLI 1.0.96; grows from skills first (synthesis.md section 4). | Phase 3 choice |
| D-045 | 2026-12-12 | Model routing is done per custom agent: each step's agent names its model (Sonnet default; Opus for spec and plan; Haiku where a script or test checks the output), with an Opus twin used after two failed attempts. The CLI and UI share the agent files. The CLI behaviour is tested on the VDI first; if the CLI ignores the field, it prompts the developer to switch with `/model`, while the UI switches automatically. | One definition for both front ends; the SDK supports it (source-checked); the CLI documents it. | Round 9 |
| D-047 | 2026-12-12 | Agents may read documentation from safe sites (Java, Microsoft, AWS, Redis and similar). The list of sites is owned at the platform level, and the framework enforces it itself. Every other destination stays closed, and there is no web search. Amends D-010 and D-015: "no internet traffic" becomes "no traffic beyond Copilot, ADO, the Maven mirror and the documentation allow list". | The user: "We should let coding agent download documentation from safe areas like for Java, Microsoft, AWS services, Redis etc." (review comment R-4). | Phase 4 review |
| D-048 | 2026-12-12 | The hard limits (D-002 never merge or deploy; D-015/D-047 egress) bind the framework's own agents. A developer's own use of normal Copilot, inside or outside a workflow repo, stays under the enterprise's Copilot and branch policies, which the framework does not change. | Adoption: developers use the framework for some changes and normal Copilot for others (review comment R-8). | Phase 4 review |
| D-049 | 2026-12-12 | Contract testing is configurable with `contract.tests`: `on` (the default: validator, effective contract, coverage), `report` (tests run and violations are listed, but nothing fails), or `off` (no setup generated, no patches, no effective contract; deviations stay in the clarifications and the PR). The platform sets it. For now, teams and repos cannot override it: an exception to "nothing locked" (D-036), to be revisited after the pilot. Pinning the contract and checking the design against it still run in every mode. | The user: "Can we make contract testing configurable, so that it can be disabled if the platform feels so." | Phase 4 |
| D-050 | 2026-12-12 | **The Phase 4 design is approved** (`design.md`, draft v3 with N-24 fixed). Its decisions DD-1 to DD-24 are copied below with their IDs. The approval also covers the lead's choices made during review: services carry no framework artefact (N-15), "never merge" rests on no command plus the base branch's policy (R-13), permission allow rules live in the repo's local settings (R-15), and AI trailers carry one value per line (R-14). | The user: "Approved" (2026-12-12), after the final review's "Approve" (`design-review-open.md`). | Phase 4 |
| D-051 | 2026-12-12 | Amends D-025: agents reach ADO only through the `aisdlc` jar's adapter, never by calling the in-house module directly. The adapter is the ADO stub in the pilot (D-033, DD-18). | One place to log and limit ADO calls; part of the egress and merge limits (DD-15). | Approved with the design (D-050) |
| D-052 | 2026-12-12 | Acceptance scenarios are optional and off by default. Requirements are traced to the design document's own IDs (FR-01 and so on), so the workflow writes no new spec content. | Keeps D-017: the spec exists before development. | Approved with the design (D-050) |
| D-053 | 2026-12-13 | **The UI drives the developer's installed Copilot CLI** (amends DD-16; replaces option B as the default). The SDK starts it with `forSpawnedStdio(<copilot.exe>)`, so both front ends run one engine at one version. SDK order: `com.microsoft:copilot-sdk` (maintained; protocol 4 only), then `com.github:copilot-sdk-java` 1.0.34 (protocols 2 to 3; the line ended at 2.0.0) if the mirror lacks the first or CLI 1.0.96 speaks an older protocol. Last fallback: the engine from the mirror (the former option B). | The user: "Let's try 2. Will ask for 3 if it fails in VDI, if Maven does not have the new artifact." The lead added the protocol case: the two SDKs accept protocol ranges that do not overlap (read from the jars). | Phase 5 spike kit |
| D-054 | 2026-12-13 | **Code reaches the VDI only once, as the finished solution.** So the spike does not run on the VDI before the build. The solution is self-adapting (DD-25): every point still open at delivery has both paths built, and `aisdlc doctor --probe` runs first on the VDI, repeating the checks only the VDI can settle and writing the platform settings that pick each path. After delivery, the team can change the code on the VDI, so the self-test's findings are fixed there. | The user: "We can take the code to the VDI only once, at the end of the complete solution." Asked how to handle the open points, the user chose the self-adapting approach, and confirmed that fixes can be made on the VDI. | Phase 5 |
| D-055 | 2026-12-13 | Before the build, the user looks and types on the VDI, carrying no code, and brings back handwritten notes (`spike/vdi-notes.md`). The notes hold no host names, user names, company names or code. | The user: "Yes, notes are fine." It settles the cheap points of `design.md` section 9 early. | Phase 5 |
| D-056 | 2026-12-13 | The user gets a Copilot licence for the laptop. CLI 1.0.96 is installed there, with auto-update off, and the CLI and SDK parts of the spike kit run on it. Laptop results show how those CLI and SDK versions behave. They never count as evidence about the VDI's policy, network or application control (D-013). | The user: "Yes, I can get one." Most of section 9 is about how a given CLI or SDK version behaves, which the laptop can show. | Phase 5 |
| D-057 | 2026-12-13 | **The UI is built against `com.github:copilot-sdk-java` 1.0.34** for CLI 1.0.96, through one adapter class (D-053's fallback). If the VDI's CLI moves to a version that reports protocol 4, the adapter switches to `com.microsoft:copilot-sdk`. The guards default to the `java` form (`guards.form: java`), which works under any execution policy; `doctor --probe` may switch to `powershell` on a VDI where scripts run (DD-25). | Laptop checks (D-056): CLI 1.0.96 reports protocol 3. 2.0.12 refused it ("supports versions 4-4"); 1.0.34 accepted it and passed. Under a blocking policy, a `.ps1` hook is blocked and the CLI then denies every call, while `java` hooks worked. | Laptop checks |
| D-058 | 2026-12-13 | **Models are set per tier at the platform level** (`models.tiers`, `models.agents`; platform only). The mapping is written into each agent file's `model` line when the plugin is installed (`aisdlc plugin render`), and the jar resolves the same mapping, so the CLI and the UI still read one model (D-001). For now both tiers are `claude-sonnet-5.5`; on the VDI, `models.tiers.strong` becomes `claude-opus-5.5`. Amends design 4.2 and D-045 (model per agent stays; its value now comes from the tier). | The user: "I am on a Pro licence, so let's work with Sonnet 5.5 for both cases, but make it configurable so that I can change to Opus in the VDI." The laptop's plan has no Opus model (checked 2026-12-13: four Opus and Fable IDs refused). | Phase 5 |
| D-059 | 2026-12-13 | **Agents' tool requests are approved by the developer.** No permission rules are written, in the repo or user-wide. In the CLI the developer answers the CLI's own permission prompt. In the UI the permission handler shows each request on screen (allow once, or allow that command for the rest of the run). Human-only commands and the hard-limit routes are still refused. CLI client telemetry stays on (Q-040). Amends DD-17 (the auto-approved allow-list is dropped) and DD-23's permission rules (R-15). | The user: "Propagate the approval to the user in the UI and let him approve." On telemetry: "I don't mind." Repo-level permission rules are not honoured on CLI 1.0.96 (laptop checks). | Phase 5 |
| D-060 | 2026-12-13 | **The developer can watch any agent while it works.** One reader in the jar follows the CLI's own session log (`session-state/<id>/events.jsonl` under the Copilot folder), which the CLI writes as the session runs. It groups the events by agent: `subagent.started` names each subagent, and each tool call's `parentToolCallId` ties the call to its subagent. **Terminal:** `aisdlc watch`, in a second terminal, follows the repo's live session, one line per step (time, agent, tool, a short summary, and whether it worked); `--agent <name>` shows one agent, and `--list` shows the agents so far. **UI** (slice 1c): the live run panel lists the run's agents, and a click streams one agent's steps. For runs the UI starts, the SDK's events also carry a shell command's output as it arrives. A session started in the terminal can be opened in the UI through the same reader. **Builds:** `precheck` writes the Maven output to `.aisdlc/local/logs/` as it runs, so a build's lines show as they come. Read-only and local: nothing is sent anywhere, and nothing under the Copilot folder is changed. File contents and long text are shortened in the feed. The log is the CLI's internal file, not a documented interface, so it is a self-adapting point (DD-25): `doctor --probe` checks it on the VDI. The fallback is a feed from our own hooks, with less detail. | The user: "Can we add some step in our solution where the developer can click and see what the subagent is doing by streaming the logs?" Laptop (CLI 1.0.96, 2026-12-13): a subagent and its tool call appeared in the log about 2 seconds after they started, while the command was still running. The command's own output appears only when it ends. SDK 1.0.34 has the same events, with `parentToolCallId`, plus partial-output events. | Slice 1a (`watch`, the reader, the hook fallback); slice 1b (build logs); slice 1c (UI) |
| D-061 | 2026-12-13 | **Answers are recorded through a file.** The driver writes the developer's words to `docs/aisdlc/<feature>/answer-<id>.txt` with its file tool; `aisdlc questions answer <id> --text-file <f>` reads and deletes it. `--text` stays for typing in a terminal. | On a command line PowerShell expands `$` and the `aisdlc.cmd` shim expands `%...%`, so `--text` could change the words; the design requires them as given (DD-5). | Lead's call, for review |
| D-062 | 2026-12-13 | **CLI evals in `-p` mode run the stage's skill through the model**, in the run's own rendered copy of the plugin (`disable-model-invocation: false` there only), and set `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true` (the value `1` does not load hooks on 1.0.96). | `-p` does not expand a typed slash command (laptop checks); the first eval run did nothing. The skill body, `drive.md`, agents, jar and guards are the ones developers use. | Lead's call, for review |
| D-063 | 2026-12-13 | **Griller v2 and slice 1a's pass mark.** The griller's method gains four systematic passes (every field end to end, every code by meaning, every failure as the client sees it, every must-have where it happens). Pass mark for batch grilling: average recall at least 80% over 3 runs on each sample, and at most 1 question per run matching neither an issue nor a deviation. | Sample 1: v1 73%, v2 90% (3 runs each). Held-out sample 2 (written by a separate agent, its issues not shown to the lead): v1 93%, v2 95%, no question matching neither. Section 8 left the thresholds to the first baseline. | Lead's call, for review |
| D-064 | 2026-12-13 | **Slice 1b build spec accepted** (`framework/docs/slice-1b-spec.md`): work packages WP9–WP26 and open points O-1 to O-52 as proposed there, except O-43 and O-44 (D-065). The design is corrected where the spec found it disagreeing with itself or with later decisions: the griller writes deviation patches inside its feature folder and the jar merges them (O-1); the contract-test template is a platform file (O-38); the `fix` skill is in slice 1b (O-19); DD-23 no longer mentions permission rules or turning telemetry off (D-059, Q-040); the copies of DD-17 and DD-25 here match design.md. | The spec was drafted by an Opus agent from the approved design; the lead reviewed its open points and contradictions. | Lead's call, for review |
| D-065 | 2026-12-13 | **On the laptop, nothing is installed into the user's real Copilot profile.** Slice 1b's "clean profile" check runs `setup` against a sandbox aisdlc home and a sandbox `COPILOT_HOME` (where `copilot plugin install` works without a sign-in); model runs use the normal Copilot home with `--plugin-dir` pointing at the plugin `setup` rendered. | Checked 2026-12-13 on 1.0.96: `COPILOT_HOME` is documented; a fresh one has no sign-in (a model run fails with "No authentication information found"), while `plugin install` into it succeeds. The user's settings are not to be changed. | Lead's call, for review |
| D-066 | 2026-12-13 | **Slice 1c build spec accepted** (`framework/docs/slice-1c-spec.md`): work packages WP27–WP40 and open points O-53 to O-95 as proposed there. Notable: Thymeleaf with a little plain JavaScript and server-sent events, no JS build chain and no CDN (O-54); Jackson 2.23.0 everywhere (O-55); both SDK adapters built, 1.0.34 the default and 2.x for a protocol-4 CLI or the `mirror` fallback (O-57); agents loaded with `setPluginDirectories` so names keep the `aisdlc:` prefix (O-59); the guard callback never returns `allow` (O-60); a **Resume** button re-issues the open step with a new token (O-62); the cookie is needed on every route, with Host and Origin checks and a CSP (O-70); parity: both routes meet D-063's pass mark and mean recall differs by at most 10 points (O-83). The design now names the 1.0.34 calls (`forStdio`, `setEnableSessionTelemetry`), says `mirror` needs the 2.x adapter, and lists the features list and PR panel in the 1c row. | Drafted by an Opus agent from the approved design and the SDK 1.0.34 jar (names read with `javap`); reviewed by the lead. | Lead's call, for review |
| D-067 | 2026-12-14 | **Instructions to the models follow plain, controlled English: at least 80% of the sentences in each instruction file pass the writing rules.** The rules are our own, written after the published principles of ASD-STE100 (Simplified Technical English): an instruction has at most 20 words, any other sentence at most 25; an instruction is in the active voice and gives one action; a paragraph has at most 6 sentences; no word from our list of words with a plainer form. The score is the share of sentences that pass. **Enforced** by `lint-kit` (rule `writing`) on the platform plugin at every build and on team kits at `setup` and `update`, and by a build test on the brief templates and `platform/instructions`. `aisdlc lint-writing <files>` lists each failing sentence. The ASD dictionary of approved words is not used. | The user: "Can we enforce 80% aviation English somewhere?", "This is mainly for instruction to LLM". The STE dictionary is ASD's copyrighted work, so per the licence rule only the ideas are used. Measured before enforcing: plugin 88.9%, briefs 90.5%, instructions 94.9%, every file at least 80%, so no prompt was rewritten and the grilling evals stay valid. | The user (scope); lead's calls on the rules, for review |
| D-068 | 2026-12-14 | **The adversarial review's findings are fixed, with these calls made by the lead.** (1) A changed `.mvn/` setting or `mvnw` makes the precheck red until the developer accepts it, rather than a hard refusal, so legitimate wrapper changes stay possible (A-31). (2) `precheck.command`, `test.command` and `branches.remote` stay settable per repo, checked by the jar (`{mvnw}` first, a plain remote name) and guarded from agents (A-31, A-32). (3) The builder and the reviewer keep the flag forms for their findings and questions, because a file form would need write access the read-only reviewer must not have; the guard now cuts commands only outside quoted text (A-32, A-33). (4) A plan revise run fails when it drops an open task or brings in a new `check plan` failure, tightening 8.9 (A-33). (5) Typing the recommended answer word for word counts as carrying an assumption (A-33). (6) A re-ingest that changed chunks runs one more griller round, even past `grill.maxRounds` (A-33). (7) The UI's plugin-folder fallback key is `ui.runtime.pluginFolders` (1c B-22). | Two independent reviews (Fable) found 25 points in slice 1b and 16 in slice 1c, two of them blockers (B1: "allow for the rest of this run" covered other commands; B2: a UI step's lease ran out mid-turn). Six fix builders fixed them, each hostile case first proven by a failing test. | The lead, for review |
| D-069 | 2026-12-14 | **Usage is recorded in AI credits as well as premium requests.** The runner, the usage page and the evals read `copilotUsage.totalNanoAiu` from each model call (1c B-21). | The user's question on why the credits ran out. Copilot bills tokens as AI credits since 2026-06-01; the laptop's month used all 1,500 credits, mostly in eval and UI runs. | The lead, for review |
| D-070 | 2026-12-14 | **The design gains technical requirements, a knowledge base and an internal dependency map: DD-26 to DD-32** (`design.md` sections 14 and 15). Inputs beyond the design (DD-26), two requirement tracks (DD-27), microskills (DD-28), the internal dependency map (DD-29), linked features (DD-30), the context budget (DD-31) and the retro (DD-32). It is built as slice 2, in six steps, on the laptop, before the one delivery to the VDI. | The user's review points of 2026-12-14: other documents and the developer's own direction as input; enterprise knowledge that must be used; internal dependencies followed from the parent POM; "functional requirements and technical requirements, which both need to be grilled out"; all of it with context management in mind. | User, 2026-12-14 |
| D-071 | 2026-12-14 | **The rules the knowledge base is built on.** (1) Every part is built first in its quickest useful form. (2) A knowledge gap only warns, and no setting makes it block. (3) The team owns its knowledge, in the team kit. (4) No knowledge base existed, so the framework designs it. | "All decisions based on the quick option first." "If it keeps blocking, people might not use it." | User, 2026-12-14 |
| D-072 | 2026-12-14 | **In a microskill, only a safety lint rule stops `setup`** (T-11). A structure failure leaves that one skill out, with a warning. A quality failure only warns. A source's own pipeline runs `lint-kit --strict`. Not chosen: any failure stops setup; nothing stops. | One badly written microskill must not stop a whole team's setup and update. The place to stop it is the PR of the source, in front of its author. | User, 2026-12-14 (choice 1) |
| D-073 | 2026-12-14 | **A breach of a microskill's `Must` rule is an ordinary review finding, which the developer can waive for one rule** (T-10). Not chosen: a warning only; a finding with no waiver. | A warning only would leave the standard checked by nobody. No waiver would make an out-of-date rule cost fix rounds on every feature until the kit changed. | User, 2026-12-14 (choice 2) |
| D-074 | 2026-12-14 | **The griller's technical run happens only while the technical track has work** (T-5). In quick mode there is none without a note, or a document of kind `technical` or `both`. Not chosen: a technical run in every round; a technical run in quick mode whenever a microskill matches. | Griller runs are on the strong model tier, and credits are short (Q-047). | User, 2026-12-14 (choice 3) |
| D-075 | 2026-12-14 | **The knowledge base reads several sources in its first cut: the team kit's `knowledge/` folder and any number of knowledge-only repos, each at a release tag** (T-32). A knowledge repo stands alone, so another group can take the format and the lint without the workflow. IDs are unique across sources; the listed sources come before the team kit; a team replaces another source's skill only through `knowledge.replace`. A shared source that breaks a safety rule at a first setup is left out with a warning, and does not stop setup (the lead's choice, agreed by the second reviewer). Not chosen: one source with the format made ready; the full enterprise design. | The user on Q-041: the enterprise skill effort is still going on, "but if we build the team kit's knowledge folder, maybe we can get it adopted as the knowledge framework. So let's make it scalable." | User, 2026-12-14 (choices 4 and 5) |
| D-076 | 2026-12-14 | **`aisdlc input add` reads `.docx`, `.md`, `.txt`, saved `.html`, `.xlsx` and `.pptx` in the first cut** (T-23). PDF waits until pilot users need it. The old binary formats are refused with a "save it as" message. | "The input could be other work documents, or md files, not just URLs." Ingest already has Apache POI, which reads spreadsheets and slides. PDF would need a new library through the mirror. | User, 2026-12-14 (choice 6) |
| D-077 | 2026-12-14 | **Stage 1 ends when the developer says the inputs are complete: `aisdlc input done`, the "Inputs complete" button in the UI** (T-28). This is one new step for every feature in `full` or `understand` mode. The review added `input remove` and `note withdraw`, so a wrong input can be taken back (T-33). Not chosen: a shortcut that adds the design and ends the stage in one go; ending at the first input. | If stage 1 ended at the first input, every later document would be a late input, at extra griller runs each. | User, 2026-12-14 (choice 7) |
| D-078 | 2026-12-14 | **The briefs keep their order, and caching is only measured** (T-25, T-26). The stable-first brief order of the first draft is dropped, and with it an extra run of the grilling evals. The measures report cache read and write tokens per step. Fixed text in the agent files is a later design, only if the figures show a need. | An agent's prompt is one sentence that names a brief file with a random name, so the brief arrives as the result of a file read, behind a file name and a call ID that differ in every run. No order of the brief gives two sessions a shared cached start. | The second review, 2026-12-14; accepted with the design |
| D-079 | 2026-12-14 | **Slice 2 build spec accepted** (`framework/docs/slice-2-spec.md`): work packages WP43 to WP66 in the six steps of design section 14.10, open points O-96 to O-117. The calls that change what design section 14 says: (1) a late note or input (after stage 5's lock) becomes one raised developer question, whose answer takes the existing late-answer path (O-107); (2) quick mode's technical run is one griller run at stage 6, before the planner, that writes TRs only and asks nothing (O-113); (3) in `understand` mode the retro runs on request (`/aisdlc:retro`), not as a stage, so understand's completion and `mode full` stay as they are (O-115); (4) a note "rejected by the developer" is a withdrawn note; the record has no `rejected` status (O-106); (5) the retro agent writes its suggestions to a file in the feature folder and `aisdlc retro suggest` turns them into the local report, because agents never write `.aisdlc/local/` (O-116). The design is corrected where the spec found it disagreeing with the code (T-36). | The user asked for the build without stops, with the quickest useful option at each open choice and a record of each (D-071). | Lead's call, for review |
| D-080 | 2026-12-15 | **The UI redesign's plan, checked against the code, and its step 0** (`ui-redesign-plan.md` in the repo root, not committed). The calls, in the plan's section 8: Inputs and Retro move into their stage pages with the other screens (step 3), not last; the stage number in an address is the engine's (0 to 12, complete at 13); the user sees each step's screens before the next step starts, not before its commit; the run's event stream opens only on the current stage's page while a run is active; the tabs appear as their pages are built; the display names come with the stage list (step 2); each mock-up gate sits before the step that needs it. Step 0: the preview is a gallery of the pages the tests render (`aisdlc-ui/target/ui-preview/`), not a server with parked features; the markup contract (`markup-contract.txt`) lists only what the browser scripts and the UI run read, since the tests' own text assertions fail by themselves. | The plan was written before slice 2 finished. Unchanged, it would have left stage 1 without a work area through most steps, put screens whose models share names on one page, and had no way to show the screens without a model call (the credits are used up until 2027-01-01). The UI run script matches exact attribute strings, and the build runs it as a dry run only, so nothing else would notice a restyle breaking it. | Lead's call, for review |
| D-081 | 2026-12-15 | **The UI redesign is built: steps 3 to 11 of its plan, the guides and the VDI checklist** (branch `ui-redesign`; the entries "UI redesign" at the end of the build journal list every call made on the way). The calls that reach beyond the UI: leaving stage 4 before the questioning agent ran warns, in the CLI and the UI, and never blocks; the answers to the permission requests of a UI run are kept in `.aisdlc/local/approvals/<feature>.jsonl`, and those of a terminal run are not, since Copilot asks there itself; an answer (`question.answered`) and each version of the two reviewed documents (`document.written`, refs under `refs/aisdlc/docs/`) are events of the state's history; the saved code of an attempt carries the feature in its ref (`refs/aisdlc/attempts/<feature>/<work>/<n>`); the self-test's check 13 settles nothing when Copilot did not permit its call. | The mock-ups the user approved show who decided what and what each agent changed, so those facts had to be recorded. The last two were defects, found by the review and by the self-test with real calls. | Lead's call, for review |
| D-082 | 2026-12-15 | **In the web UI, an agent reads files inside the repo without asking** (`approvals.repoReads: allow` in `platform.yaml`; amends D-059). Files that look like secrets (`approvals.askFirst`) still ask each time, and so does a search through a folder that holds one; "every path inside the repo" never covers them. A path that leaves the repo through a link is outside. The guards see every request first. File changes, commands and reads outside the repo still ask. A team or a repo can only make it stricter. Each read stands in the Audit trail as allowed by the rule, not by the developer. To block files for Copilot altogether, also in the terminal, GitHub's content exclusion is the tool; the VDI checklist has the steps and a test, since nobody has tried it with CLI 1.0.96. | The user, 2026-12-15: "Yes", and "doesnt copilot have configs which prevent certain files being looked at". Measured the same day: of 73 requests in a quick change, the developer answered 18; 42 were reads the rule allowed. | User |
| D-083 | 2026-12-15 | **Documents are HTML or Markdown in the repo, and a test keeps the Java ones true.** The presentation is one HTML file and replaces the PowerPoint: it opens in any browser, needs no program, and links into the guides. Each Java project has a `README.md` with fixed parts; `presentation/aisdlc-java-guide.html` is made from them by `java presentation/JavaGuide.java` and is never edited by hand. `ModuleReadmesTest` fails when a README names a class, file or dependency that is gone, or when the guide is older than the READMEs. A release raises the version with `java NewVersion.java <version>`. | The user does not want a PowerPoint, and needs to know what each project is for and how to maintain and extend it. A document that nothing checks goes out of date at the next renamed class. | User |
| D-084 | 2026-12-15 | **The faults that the READMEs brought up are fixed, not listed.** The calls in them: the setting `clarifications.scenarios` is removed, since nothing read it (D-052 stays: scenarios are optional, and no one asked for them yet); `resolve-conflict` is no answer of a step any more, since no step gave it; with `contract.tests: off`, `aisdlc contract setup` writes the mode into a service that has the tests, and generates nothing elsewhere; `knowledge-unlisted` only warns in the command too; the Maven build does not run the PowerShell guard suite (a quarter of an hour) but fails when the script or its cases changed after the last green run, which the suite notes in `platform/guards/tested.txt`. | The user wants no dummy features, and checks that warn. A guard that differs between its two forms would make the limits depend on the machine. | User |
| D-085 | 2026-12-24 | **Help with merges: the jar runs git's network commands, and agents help with the conflicts** (DD-33, design section 16). The user asked that agents may clone, fetch and pull, because teams need help to merge. Agents still run no git command that reaches the network or moves a branch: a pull in the middle of a task mixes other people's commits into AI work, the guard cannot check where a git address points (D-015, D-036), and fetching settles no conflict. Instead: a conflict in `restack` or the new `sync` pauses the rebase; a resolver agent settles each stop, or records questions with `aisdlc conflict ask` that the developer answers, and a later run uses the answers (the user, 2026-12-24); the questions stay with the conflict, not in `questions.json`, so they start no late-answer run; a precheck follows, a red build gets a fix through the attempt loop, and the jar pushes only after green; `aisdlc conflict undo` gives up at any time. `aisdlc sync` brings in the base branch. `aisdlc clone <repo>` clones a repo of the same ADO organisation and project next to this one, for linked features. Merging a PR stays a human step (D-002). | Help where teams lose time, without opening the network to agents. | The user, 2026-12-24 |
| D-086 | 2026-12-24 | **Two layouts of an API, and the setting that names them** (design section 16.5). An API is built either all in the application, or as an API library (code and all tests, its only `@SpringBootApplication` in `src/test/java`) that a lightweight application takes as a dependency. In the second, each design is a feature of the library repo, and the application gets only the dependency, by hand or as a quick feature: no linked feature. `project.layout: auto` (default) reads the code; `library` or `application` set in the repo win, and an empty (greenfield) library repo must set `library` (the user: "if it's greenfield the workflow cannot spot it"). For a library, every brief carries a short paragraph on the layout, and contract setup finds the test-folder application class. An application's briefs do not change. | Both patterns are in use; agents must not add a main application class to a library. | The user, 2026-12-24 |
| D-087 | 2026-12-24 | **The application drives its API library** (DD-34, design section 17). The developer works in the application only (the user: "let the workflow decide whether it has to clone the API project, create a branch, make changes, release a snapshot, use it in the application"). The library is named by `project.libraries`, or inferred from the internal dependencies whose sources hold controllers (the user chose both). The jar adds a note so the griller puts API work in the library; before the planner runs it clones the library from the same ADO project, starts the linked feature there with the same contract and the whole record, and the library's green phases install a local snapshot (the user chose local install: publishing stays with the pipeline, D-002). The web UI shows both features in one window; a terminal session stays in one folder, so it says `cd <clone>` (the user chose the web UI to drive both). | One place to work, without opening the network or one session to two repos. | The user, 2026-12-24 |
| D-088 | 2026-12-24 | **The review of DD-33 and DD-34, acted on** (design sections 16.6 and 17). An independent review found two faults that damaged work, and several dead ends. All the findings that held are fixed. (1) The jar continues a stop by staging the whole tree and committing the stop itself, with its author and message, kept even when empty, and with an `AI-Conflict-Agent` trailer. (2) A marker counts only when neither side has the line. A file git cannot merge is the developer's choice of side. (3) An abandoned resolver's files go back as git left them. (4) The push comes before anything is recorded, after a fetch that refuses a moved remote. (5) `conflict undo` ends an open conflict question, and stashes what is left. (6) `sync` moves the plan branch while its PR is open. (7) A new skill `/aisdlc:merge` and Run in the web UI go on with a paused restack. (8) Library inference only for an application without controllers of its own, with `project.libraries: none` to turn it off. An existing library clone is fetched and fast-forwarded. A linked feature under any name is found. The mode follows the application's. (9) Azure DevOps Server addresses clone too. Making `restack` and `sync` human-only, and starting the library's feature at its plan, are left for the user. | Developers trust a tool that never loses their work and always says how to go on. | The review, 2026-12-24 |
| D-089 | 2026-12-26 | **The user's four decisions after the review** (design section 18). (1) `restack` and `sync` are human-only in both guard forms: the developer confirms every force-push of the phases. The chat may start a restack after a `restack` answer, and the guard asks. (2) One grilling for both repos: the library's feature starts at its plan, from the application's record, with stages 1 to 5 skipped and its own plan and PRs still approved. (3) The grilling's first question, asked by the jar in an application that is not clearly one tier: one tier or two tier, and which library. The answer names the libraries, after the setting and before the inference. The note then asks for the dependency facts. (4) The cleanup: `aisdlc cleanup`, `/aisdlc:cleanup` and **Clean up** on the features list at the end of a work session, and a last step once a feature is finished. It removes scratch files only; the record, the branches, the stashes and the clones stay. `cleanup` is human-only. | Merges are the developer's and the agent's work together; one grilling respects the developer's time; settings few people write should not be the way in; a tool should leave the machine as it found it. | The user, 2026-12-26 |
| D-090 | 2026-12-26 | **A developer can move aisdlc's folders off a full drive** (design section 19.2). `aisdlc setup --user-home <folder>` puts the aisdlc folder there (jars, plugins, knowledge sources, the cache of library sources) and stores `AISDLC_USER_HOME` in the user environment, a third user variable, written only on this request; the command files name their own folder when the variable is not set. An earlier install is left in place: `repos.json`, the probe layer and, without `--from`, the installed version are copied, and its `bin` leaves the user `Path`. `aisdlc setup --clone-dir <folder>` puts the clones of other repos in `<folder>\<repo>` instead of beside each repo; it is kept in `install.json`, and `update` keeps it. `aisdlc doctor` shows each folder with the room left on its drive, and warns under 1 GB; it never fails for it. The lead's calls, for review: one setting for the whole aisdlc folder and none for the cache alone; `install.json` and not a variable for the clone folder; the earlier folder is never deleted by setup. | "Some developers will not have enough space in c: drive." Setting the variable by hand did not last past one terminal. | The user, 2026-12-26 |
| D-091 | 2026-12-26 | **No knowledge graph of other projects, and no clone for reading** (design section 19.1). The security, event logging and provider adapter projects are Maven dependencies (the user, 2026-12-26). The dependency map (DD-29) reads each at the version the service's POM names, from the Maven mirror; a released version never changes, so the cache cannot go stale, and a map that cannot be built never stops the workflow. The microskills (DD-28) stay the knowledge base, owned by people. A project that must change is a linked feature in a real clone (DD-30, DD-34). `deps clone` stays "later", for a project that is not a Maven dependency. | A summary a model wrote goes out of date without anyone noticing, and checking it costs the reading it was meant to save. | The user's question, 2026-12-26; the lead's recommendation, accepted |

## Design decisions (DD-1 to DD-34)
Approved with the design on 2026-12-12 (D-050). Each row is copied from `design.md` section 10 (DD-16 as amended by D-053, and DD-25 added by D-054, on 2026-12-13; DD-26 to DD-32 added by D-070 on 2026-12-14, with their detail in section 14; DD-33 added by D-085 on 2026-12-24, with its detail in section 16; DD-34 added by D-087, with its detail in section 17), which, with the sections it points to, holds the detail and the reasons. The IDs stay DD- so the design's references still hold.

| ID | Decision |
|---|---|
| DD-1 | Work in Markdown, control in Java: the jar decides state and records facts itself |
| DD-2 | One jar used two ways: the `aisdlc` command for the CLI, a library for the UI |
| DD-3 | Agents write, the main session asks: the thinking agents run as subagents on their own models and write files; the CLI chat or the UI asks the developer |
| DD-4 | The jar records build results and counts failures. Only the `precheck` that the step loop runs after a builder attempt counts. An attempt that changes nothing fails; infrastructure failures do not count; review fixes count like tasks. `task done` checks, ticks and commits in one step; the tree hash leaves out the feature's documents. Each retry starts from a clean tree. Escalation goes to Opus after two failures, then to the developer after two more |
| DD-5 | Human-only commands need a human: buttons in the UI, approval prompts in the CLI. Chat answers are recorded in the developer's words, and the griller sets their status |
| DD-6 | BA and API-designer questions are tagged, exported (Markdown first), and imported back with who answered |
| DD-7 | No agent blocks waiting for a human; review comments are read by the stage that produced the artefact, and **Send back** re-runs it |
| DD-8 | Exit checks warn by default and record overrides; teams can make a check blocking |
| DD-9 | `plan.md` is committed; machine state is local, locked and written by one writer. Each PR carries its audit report; the measures come from the local state at any time |
| DD-10 | Stacked branches `<prefix>/<feature>/plan` and `/pN`, merged from the bottom after each is moved onto the base branch. Restack and retarget commands, and a fix path for review comments on a phase PR |
| DD-11 | Build from the clarifications received; never wait for the design or contract to be updated. Unanswered items go ahead on the recommended answer, as a listed assumption. A late answer marked as different becomes a follow-up task. A deviation awaiting a contract change is tested through the effective contract (DD-22) |
| DD-12 | Chunk IDs come from heading text without numbers. Re-ingest matches by content hash first, and table rows are keyed by their first column. Changed items are marked stale |
| DD-13 | No customisation by shadowing names; configuration points stages to agents, including the escalation agent |
| DD-14 | Configuration merges domain over team over platform, key by key; models live only in agent files |
| DD-15 | **Never merge:** no command, and the branch policy on the base branch. Guards and "no agent push" catch mistakes, since agents use the developer's credentials. **Egress:** no web tools for agents, documentation only through the jar, network commands refused, Maven kept on the mirror, the same rules in the UI, no MCP added. The proxy is an extra layer only |
| DD-16 | Three artefacts (platform zip, tool jar, UI jar), one version, internal Maven feed; services get none. Image plus one-time setup plus per-user `aisdlc update`; the team kit taken at a release tag. SDK session telemetry off; CLI client telemetry stays on (Q-040). The UI's engine is the developer's installed Copilot CLI, started by the SDK (D-053). The engine artefact from the Maven mirror, joined through `loader.path`, is only the last fallback, and is never bundled |
| DD-17 | The UI is a local, single-user Spring MVC app on the Copilot Java SDK. It has a launch token exchanged for an HttpOnly cookie, live streaming progress with a click-through to each agent (D-060), and the jar in-process |
| DD-18 | The pilot runs on the ADO stub. The jar pushes with git and prepares each PR step; developers open, retarget and record PRs by hand. PR descriptions carry the AI marker. Lead time includes the hand work, reported separately. The real integration replaces the hand steps after the pilot, behind the same commands |
| DD-19 | The jar runs every stage's loop. `aisdlc step` does the mechanical steps itself and returns the next step that needs a front end (`agent`, `ask`, `human`, `stop`, `done`). Answers carry a one-time token for the front end that asked, and a lease. An agent step starts only on a clean tree and the right branch. Dead runs are abandoned or expire. The CLI's skills and the UI's stage runner only carry out the answers; agents carry the know-how, and the jar writes their briefs |
| DD-20 | `plan.md`, `clarifications.md` and the contract deviations are locked once agreed. They change only in runs the jar opens for a recorded reason. The jar checks and logs each change, and edits outside those runs stop the loop. Later document changes are committed at the top of the stack, and each phase PR lists them |
| DD-21 | Agents read documentation only through the jar: `docs api` from the Maven mirror, and `docs web` from a platform-owned allow list. `docs web` makes GET requests only, takes no query strings, re-checks redirects, logs every fetch, and has no search |
| DD-22 | Contract tests use a validator against an **effective contract**, kept once per service: the pinned file plus a JSON Patch per declared deviation. Each patch is limited to its deviation's locations and shown to the developer. Nothing is switched off. Coverage is judged per phase. Skipped and missing tests are found from the test reports. The setup is generated into the service, which carries no framework artefact. Configurable with `contract.tests`: `on` (the default), `report` or `off`, set by the platform only, for now (D-049) |
| DD-23 | The framework acts only where chosen. User-wide, setup only adds the `/aisdlc` commands and turns auto-update off (client telemetry stays on, Q-040). Skills and agents, the team kit's included, run only when invoked; instructions are inlined into briefs. Guards are installed per repo, with no permission rules (D-059), and act only during driver runs, the main session included. Their fixed rules cannot be configured away |
| DD-24 | Partial use: modes `full`, `understand` (which can continue into `full`) and `quick` (which handles API changes first). Any stage can be skipped and any task done by hand, recorded, with `partial` for tasks an agent started. Normal Copilot can be used between driver runs in the same repo |
| DD-25 | Self-adapting delivery. Code reaches the VDI once, as the finished solution (D-054). Every point still open at delivery has both paths built: the SDK (two adapters, D-053), the guards (PowerShell, or Java through `exec`), the hook form, the proxy route (Java, or PowerShell), and the agents' activity feed (the CLI's session log, or our own hooks, D-060). `aisdlc doctor --probe` runs first on the VDI. It repeats the checks only the VDI can settle and writes the platform settings that pick each path. Fixes after delivery are made on the VDI |
| DD-26 | Inputs beyond the design. Any number of extra documents (`.docx`, `.md`, `.txt`, saved `.html`, `.xlsx`, `.pptx`), each its own source with stable chunk IDs; URLs only from the documentation allow list; the developer's notes (DN-), which rank as the developer's own word and are written only by the jar. Stage 1 gathers inputs and ends when the developer says so (`input done`). The design document is no longer required |
| DD-27 | Two requirement tracks. The clarifications record holds functional requirements (FR-) and technical requirements (TR-), each traced to its source. The griller's technical run follows the functional run in a fresh context, and runs only while the technical track has work. Each question carries its track, and `tech-lead` is a new answerer. The evals score the two tracks apart |
| DD-28 | The knowledge base: microskills in the Agent Skills format with fixed sections, read from several sources (the team kit and knowledge-only repos) and disclosed in four levels. Four layers decide a task's knowledge: rules run by the jar, the planner's judgement, the builder's lookups, and a check of the real diff. The jar builds each brief from its own result. A knowledge gap only warns. A breach of a `Must` rule is a review finding, which the developer can waive. In lint, only a safety rule stops setup |
| DD-29 | The internal dependency map. From the service's POM, every artefact under the configured groupId prefixes, through the Maven mirror; sources by `docs api`'s route, or signatures from the binary jar. Agents read a short map and search a shared cache. A map that cannot be built never stops the workflow. Git clones come later |
| DD-30 | Work in another repo is a linked feature in that repo. A home task waits on it with `Needs`, and the developer can confirm by hand (`needs done`). The library reaches the home service through a local `install`, and a last task moves to the released version |
| DD-31 | The context budget, in eight rules: an index in the brief and the full text on demand; the jar chooses each step's slice; sources are distilled once; budgets and brief sizes are measured in code; large material stays on disk; a conditional standard is a microskill, not an instruction; subagents stay context firewalls; caching is measured, and the briefs keep their order |
| DD-32 | The retro, stage 12. The jar gathers the evidence of how the knowledge served the feature. One agent run suggests changes to the microskills, only when there is a signal, and again on a new signal. It changes nothing: the owner of each skill's source decides, through a pull request. During grilling the griller writes flags, not questions |
| DD-33 | Help with merges (section 16). A conflict in `restack` or `sync` pauses the rebase. A resolver agent settles each stop, or records questions that the developer answers, and a later run uses the answers. A precheck follows, and a red build gets a fix through the attempt loop; the jar pushes only after green. `aisdlc sync` brings in the base branch, and `aisdlc clone` clones a repo of the same ADO project. Agents still run no git command that reaches the network |
| DD-34 | The application drives its API library (section 17). `project.libraries`, or the internal dependencies that hold controllers, name the library. A note tells the griller to put API work in it. Before the planner runs, the jar clones the library next to the application, starts the linked feature there with the same contract and the whole record, and the library's green phases install a snapshot the application's tasks wait for |

## Rejected options
| Option | Why rejected | When |
|---|---|---|
| The older `gh copilot` suggest/explain extension as the runtime | The team runs the full Copilot CLI. | Round 1 |
| Python or pandoc for .docx conversion | Not on dev machines. | Round 1 |
| Agents merging PRs or deploying | Humans keep those steps. | Round 1 |
| A Haiku agent for the repo inventory | A script is exact and costs nothing. | Plan |
| Hosted doc lookup from dev machines (Context7's hosted API, web fetches in skills) | No internet traffic from developer machines (D-010). | Round 2 |
| MCP as a required part of any workflow | MCP may be blocked (D-009). | Round 2 |
| Developer switches to Opus by hand | The workflow switches (D-011). | Round 2 |
| A shared UI server | The UI runs on the developer's machine (D-012). | Round 2 |
| Non-developers running the UI or CLI in the pilot | They take part through the developer (D-040). | Round 7 |
| A team setting that lets agents merge, deploy or reach other hosts | Hard limits stay fixed (D-036). | Round 7 |
| Installing skills or plugins from github.com (marketplaces, `copilot plugin install owner/repo`) | github.com is not reachable from the VDI (D-015). | Round 2b |
| Designing for a non-persistent VDI | The VDI is persistent (D-014). | Round 2b |
| The workflow authoring a new spec (Spec Kit's `/specify` flow as-is) | The spec exists before development (D-017). Spec Kit's clarify and analyse ideas still apply to the clarifications record. | Round 3 |
| ADO work items or a UI database as the store of task state | Task state is a repo file (D-019). | Round 3 |
| "Committed" counts as "approved" | Approval is an ADO PR approval only (D-020). | Round 3 |
| Reusing Spec Kit's PowerShell scripts as they are | They require PowerShell 7, which the VDI lacks (D-021). | Round 3 |
| Any gate enabled by default in the pilot | All gates start disabled; stages advance by UI click (D-022). | Round 4 |
| One PR with a commit per phase | Plan PR, then one PR per phase (D-023). | Round 4 |
| Agents opening PRs against the Swagger repo | Read-only, human raises changes (D-024). | Round 4 |
| Testcontainers in the generated tests | Not the team's standard (D-026). | Round 4 |

## Open questions
Questions that the analysis, the docs or the user must settle. Each names who or what settles it.

| ID | Question | Settled by | Status |
|---|---|---|---|
| Q-001 | Does the Copilot SDK (Java) need the Copilot CLI binary? | Agent 8 + lead check | **settled**: no separate CLI install. The runtime ships in the `com.microsoft:copilot-sdk-runtime` classifier JAR (`win32-x64`), which also carries a bundled `copilot.exe` started as an embedded host during the Rust migration. Both are extracted under `~/.copilot/runtime-cache/`. Residual risk: Q-019. |
| Q-002 | Can Copilot CLI be installed on Windows without Node? | Agent 9 + lead re-fetch | **settled**: yes, WinGet or the standalone executable. Node 22+ only for the npm route. (On the VDI the image delivers it, D-014.) |
| Q-003 | Can the CLI and the SDK load the same skill and agent folders? | Agents 8, 9 + lead check | **settled, feasible**: the CLI reads `.github/skills` and `.github/agents`; the SDK takes explicit skill, agent, hook, instruction and plugin directories per session, or discovers them with `enableConfigDiscovery: true` (default false). Residual: confirm both parse the same files identically (Q-021 test). |
| Q-004 | Does the CLI version on the VDI support the skills, agents and hooks we will use? | User (Q-016) + agent 9 | **mostly settled**: 1.0.96 has skills, agents with `model`, `preToolUse` hooks and resume. It lacks hooks in headless `-p` mode (1.0.100) and the JSON failure record (1.0.110), per agent 9's changelog reading. Fine for interactive use; headless CLI runs need a newer pin (Q-032). |
| Q-005 | Can a workflow set the model per step, in the CLI and in the SDK? | Agents 8, 9 + lead check | **SDK settled**: per session, per custom agent, and mid-session (`setModel`, from the next message); not per message. **CLI partly**: `--model` per invocation and `model` in the custom-agent schema, but the docs do not say explicitly that the CLI honours the agent's `model`. Settled by test Q-021. |
| Q-006 | Do Spec Kit's PowerShell scripts run without Bash, Python or `uv`? | Agent 4 + lead check | **settled**: yes, no bash or uv. Python only for preset template composition and a YAML-parse fallback. Requires PowerShell 7 (Q-020). |
| Q-007 | Licence of every item given an "adopt" or "adapt" verdict | Agents + lead check | **settled for the current list**: awesome-copilot adopt/adapt folders root MIT; Anthropic docx Apache 2.0; superpowers, addyosmani, ai-native-sdlc, aictrl MIT; Copilot SDK MIT. Re-check when Phase 4 picks items. |
| Q-008 | Every "works with Copilot CLI" claim a verdict relies on | Agents + lead check | **partly**: Spec Kit (docs plus a manual 1.0.70 test) and Addy (skills yes, commands no) checked against the repos' own docs. The rest are repo claims, to test in the first build. |
| Q-009 | Where does the Java SDK live and ship from? | Agent 8 + lead check | **settled**: `github/copilot-sdk-java` is archived. The Java SDK is `java/` in `microsoft/copilot-sdk`, published as `com.microsoft:copilot-sdk` (2.0.12 on Maven Central per agent 8), Java 17+. |
| Q-010 | What does context-mode's Elastic-2.0 allow? | Agent 6 + lead check | **settled**: ELv2 (`LICENSE:1`), with a hosted-service restriction (`LICENSE:18`). We borrow ideas only, so no obligation. |
| Q-011 | Repos with no licence. | Agents 3, 4, 8 + lead check | **settled**: Kiro "All Rights Reserved"; poteto-skills' own content unlicensed (its upstream pstack snapshots are MIT); copilot-sdk-java unlicensed and archived. Ideas only. |
| Q-012 | Put this workspace under git, ignore `refs/`, and commit after every grilling round? | User | **settled**: yes, local only (D-030). |
| Q-013 | Is the VDI persistent or non-persistent? | User | **settled**: persistent (D-014) |
| Q-014 | How does software reach the VDI? | User | **settled**: managed image (D-014) |
| Q-015 | Which traffic is allowed out of the VDI? | User | **settled**: Copilot, ADO Services, Maven mirror only (D-015) |
| Q-016 | Copilot CLI version on the VDI. | User | **settled**: 1.0.96. Install route still unknown (low priority). |
| Q-017 | Copilot plan and allowance. | User | **settled**: Enterprise, $250 per developer per month (D-016). Who sets model policy, and is Haiku enabled: still open. |
| Q-018 | Can Copilot CLI and the Java SDK both use the corporate proxy and a custom CA certificate, and with one config? | Agents 8, 9 + lead check | open |
| Q-019 | Does VDI application control allow `runtime.node` and `copilot.exe` to run from `~/.copilot/runtime-cache/`, and JNA's helper DLL from the temp folder (`%TEMP%\jna-*`)? If not, the image installs the engine and `COPILOT_CLI_PATH` names its `copilot.exe`, with `runtime.node` beside it. | Experiment: run a minimal SDK app on the VDI (about 30 minutes) | **applies only with the `mirror` fallback** (D-053). Otherwise the UI runs the installed CLI, which already runs on the VDI. |
| Q-020 | Which PowerShell is on the VDI image? | User | **settled (assumed)**: 5.1 only; PowerShell 7 not selected in round 3 (D-021). Confirm when convenient. |
| Q-021 | Does Copilot CLI honour `model:` in a `.agent.md`, and do the CLI and the SDK load the same `.github/skills` and `.github/agents` identically? | Experiment: one agent file with `model:`, run from both, check which model answered (about 15 minutes) | **partly**: the CLI's own help (1.0.125) documents it. The runtime test (2026-12-12) was blocked by a 403 on every session (Q-033). Re-run once the CLI works: test files are ready (see the round log). |
| Q-022 | How do agents create ADO PRs and read work items? | User | **settled**: the in-house Java module (D-025). |
| Q-023 | What counts as approval at a gate? | User | **settled**: an ADO PR approval only (D-020). |
| Q-025 | How does the workflow read the Swagger spec, and who changes it? | User | **settled**: read-only at a pinned commit; humans raise changes (D-024). |
| Q-026 | Plan gate and PR shape. | User | **settled**: all gates off at first, UI click advances (D-022); plan PR then one PR per phase (D-023). |
| Q-027 | How does the in-house Java module authenticate to ADO? | User | **settled**: PAT (D-028). |
| Q-028 | Do phase branches stack or wait for merges? | User | **settled**: stack (D-027). |
| Q-029 | JaCoCo threshold and SonarQube quality-gate settings, so the workflow can run the same checks locally before opening a PR. | User, later | open |
| Q-030 | Where do the platform, team and domain instructions live today? | User | **settled**: not needed; the framework defines its own three levels (D-034). |
| Q-031 | Which ADO scopes does the PAT need, and what is the organisation's maximum PAT lifetime? PAT expiry turns the one-time setup into a recurring renewal. | User / ADO admins | **deferred** while ADO is a stub (D-033). |
| Q-036 | Where do the "before" figures come from for lead time and late requirement defects: past ADO work items and PR history, or a team estimate? | User, before the pilot starts | open |
| Q-037 | May the Copilot SDK and its engine (`com.microsoft:copilot-sdk-runtime`) be used? **Engine delivery is settled:** the user chose option B (2026-12-12). The engine is fetched unchanged from the internal Maven mirror and never repackaged into our jar, or the image installs it (design.md DD-16). **Licence facts:**<br>• The SDK library is MIT, and the engine JAR's POM declares MIT.<br>• The engine's native files come from the Copilot CLI package (proprietary licence); its `LICENSE.md` is left out by the packaging (`java/copilot-native/scripts/fetch-native.mjs:35`).<br>**Lead's reading:** low risk.<br>**Since D-053 (2026-12-13):** the default route uses no engine artefact, so only the SDK library needs approval. Both candidates declare MIT: `com.microsoft:copilot-sdk` and `com.github:copilot-sdk-java`. The engine question returns only with the `mirror` fallback. | Whoever approves libraries, before the pilot | **narrowed further**; not blocking |
| Q-038 | What do the teams use today for "contract tests against OpenAPI" (D-026)? | User | **settled**: nothing yet ("Currently we do not have contract tests", 2026-12-12). `aisdlc-contract-test` brings Atlassian's `swagger-request-validator`, and the first plan task adds the setup to each service (design.md DD-22). |
| Q-039 | On CLI 1.0.96, a repo's local settings cannot hold permission rules (R-15, DD-23 relied on them). How should the agents' normal calls (Maven, edits, git reads) avoid a permission prompt each time? Options: per-run `--allow-tool` flags through a launcher the developer starts; prompts the developer approves (depends on check 15, which needs the user); user-level rules (against DD-23). | User | **settled** (2026-12-13): the developer approves each request (D-059) |
| Q-040 | CLI 1.0.96 has no setting or flag to switch off client telemetry (`--disable-client-telemetry` is rejected). Is that acceptable, or does the image need something else? | User | **settled** (2026-12-13): accepted. The user: "I don't mind." The UI still turns SDK session telemetry off where the SDK allows it |
| Q-041 | A parallel effort is building an enterprise skill library. How do the two fit? Proposed: separate plugin names; the library supplies the know-how our agents need (Java, Spring, testing, review standards) as the platform or team instruction level, or through the agent `skills` field (unverified on 1.0.96), so nothing is written twice; our evals run with the library installed; the library keeps its model-invoked skills few, and makes the rest user-invoked. CLI 1.0.96 also has `--dynamic-retrieval skills=on|off`: embeddings-based retrieval, so not every skill's description is put in front of the model at once. It persists a user setting, so the framework never sets it; whether it is on for the company is a question for the library team. **2026-12-14 (D-075):** the user says the effort is still going on. The knowledge base of DD-28 reads several sources, and a knowledge repo stands alone, so its format and its lint are offered to that effort as the knowledge framework. If the effort settles on another format, a source of that kind needs a reader of its own. | User, with the library team | open, with a direction |
| Q-042 | `copilot plugin install <local path>` warns on 1.0.96: "Direct plugin installs (repos, URLs, local paths) are deprecated. Only plugin@marketplace installs will be supported in a future release." Our distribution installs from a local folder (DD-16). Proposed: keep the local install while the CLI is pinned at 1.0.96; before any CLI upgrade, check whether a local or internal marketplace works, and make `update` and `doctor` report the warning. | Lead, then the user | open |
| Q-043 | **The parity gate (section 17 item 2, O-83) failed narrowly on its first real run (2026-12-14), with the UI's SDK route scoring higher than the CLI route.** Sample 1, 3 runs per route: CLI mean recall 87.5%, SDK 97.9%; both pass D-063's mark, but the margin is 10.4 points, over the 10-point limit. Sample 2, 1 run per route: CLI 78.6% (one run under 80%), SDK 85.7%, margin 7.1. Shape passed on all 8 runs. Should the margin be one-sided (the SDK route may not be more than 10 points below the CLI route), and should sample 2 also average 3 runs, as D-063's pass mark does? **Recommended: yes to both.** Parity exists to catch the UI route doing worse; a CLI run's noise should not fail it. Not changed by the lead: the gate stays as defined until the user decides. | The user | open |
| Q-044 | **In the UI, should reads inside the repo and the plugin folders be allowed without asking, as the CLI allows them by default?** The laptop UI run (2026-12-14) brought 420 permission requests to the screen in 29 sessions: 220 reads inside the workspace, 122 writes, 78 shell commands (54 of them `aisdlc` commands). The CLI asks for none of the reads. D-059 says the developer approves each request, with no permission rules. **Recommended: yes**, for reads inside the repo and the plugin folders only: it matches the CLI's own default rather than adding a rule, and halves the prompts. Writes and shell commands stay on screen. **Measured again, 2026-12-15:** the whole sample feature, 3 phases, brought 355 requests when each was allowed once: 172 reads (all inside the repo), 121 writes, 62 shell commands (37 of them `aisdlc` commands). | The user | **settled** (2026-12-15): yes, with files that look like secrets still asking (D-082) |
| Q-045 | **How should the laptop UI run be graded, when its grilling runs for real?** Section 17 item 1 asks `grade-build` to be green on every check, but its key (`expect.yaml`) holds the CLI eval's fixture answers: deviations D-001 to D-005 and the effective contract's C1 and C5. A real grilling numbers its deviations and answers its own way, so `effective-contract` and `patches` fail even on a good run. **Recommended:** grade those two as report-only for the UI run, and check them instead for consistency with the run's own `deviations.yaml` (each design-side deviation patched and merged, no other). The other nine checks stay as they are. **The run of 2026-12-15** completed the feature (stage 13) and passed 8 of 11 checks. `effective-contract`, `patches` and also `last-pr-deviations` failed against the key. By hand: the five design-side and assumption deviations (D-005 to D-009) are patched and merged and no other, and the last PR lists all nine with the side and the owner of the record. | The user | open |
| Q-046 | **Should the grilling grader require a question to hit an issue's chunk, as well as its key terms?** The adversarial review (finding m16) noted that design section 6 says "chunk IDs and key terms a matching question must hit", but `Grader` matches on key terms only, so one keyword-dense question can match several issues. Every recall figure so far (D-063, the parity gate) was measured with the terms-only rule. **Recommended:** keep terms-only for now and record it as the rule, then measure both rules side by side on the existing eval outputs before changing it, so past figures stay comparable. | The user | open |
| Q-047 | **What AI-credit budget does a developer seat need?** Since 2026-06-01 Copilot bills tokens as AI credits (one credit is USD 0.01); a Business seat includes 1,900 a month. On the laptop, one small sample feature cost about 439 credits through the UI before the run stopped early in phase 5 (the account ran out), and about 266 through the terminal with the grilling prepared in advance (1c spec B-21). Most of the cost is cache writes (new files and tool results) and output. **Recommended:** measure two or three pilot features on the VDI from the usage page, which now shows AI credits, before the rollout; meanwhile take up Q-044 (fewer read approvals) and ask the company whether extra credits can be bought for pilot seats. **Measured, 2026-12-15:** the same feature, whole, through the UI: 376 credits (USD 3.76), 19 agent runs, no failed attempt; 63% of it in the build. A quick change with a note (2 tasks): 47 credits, 5 agent runs. | The user | open |
| Q-032 | CLI 1.0.96 versus the SDK's bundled runtime 1.0.126: pin both to one version? | User | **settled**: accept the gap; test both front ends (D-038). Auto-update on the VDI is still worth turning off, so the gap does not move unnoticed. |
| Q-033 | Why does Copilot CLI refuse every session on the personal laptop? | User | **settled**: the laptop has no Copilot licence (round 8). CLI tests cannot run there; the Q-021 runtime test moves to a licensed environment (the VDI, in the first build spike). |
| Q-034 | Does the laptop's MCP-blocking policy also apply on the VDI? | User | **not applicable**: the laptop uses a personal account; its policy says nothing about the company (D-013). The company's MCP stance stays D-009. |
| Q-035 | The user's Spring MVC + Copilot Java SDK app on the personal laptop: which SDK version (`com.microsoft:copilot-sdk` 2.x or the archived `com.github.copilot` API), does it use the bundled runtime or an installed CLI, and how does it authenticate? Useful input for the UI's design; not evidence about the VDI (Q-019 stays). | User (optional) | **partly settled** (2026-12-13): the app uses `com.github:copilot-sdk-java` 1.0.34 (in the laptop's Maven cache since 2026-11-15). How it connects and signs in is still open. |
| Q-024 | Is a Confluence "Export to Word" file a real OOXML .docx? Some Word exports are HTML saved with a .doc extension, which Apache POI's .docx reader cannot open. | Experiment: open one real export in Notepad. `PK` at the start means .docx; `MIME-Version` or `<html` means HTML | **deferred**: no real export available; slice 1 uses the sample .docx (D-031). Word on the VDI is the fallback converter. |

A claim that neither source nor docs can settle is not recorded as fact. It goes here with the experiment that would settle it.

## Grill queue
**Grilling complete and signed off (2026-12-12).** No tracker row is open (row 9 deferred by the user). The user agreed to the context summary at the top of `context.md` ("Please go ahead"). New facts found later are added to `context.md` and flagged to the user.

**Phase 3 delivered (2026-12-12):** `synthesis.md` holds the comparison matrix, the stack-equivalents table and three framework shapes. The user chose **C** (D-046).

**Phase 4 approved (2026-12-12):**
- **Review:** a fresh-context reviewer reviewed the first draft (DD-1 to DD-10), as the kickoff asks. It returned 15 findings: 2 blockers, 11 major, 2 minor. The lead checked the evidence for each and accepted all 15; `design.md` section 12 records how each was handled.
- **Then:** the user's review comments and the review files took the design to draft v3 (DD-1 to DD-24; `design.md` section 13). The final review said "Approve", and the user approved it (D-050).
- **Phase 5 (build)** has started. Code reaches the VDI only once, at the end (D-054). So the solution is built on the laptop, self-adapting (DD-25). Before the build: VDI notes taken by hand (D-055). Alongside slice 1a: laptop checks with a Copilot licence (D-056).

Platform facts settled for the design (CLI built-in help, 1.0.125; SDK docs), to re-check on 1.0.96 in the spike:
- Skills: when names clash, the project wins over personal, plugins and added directories.
- Agents: when file names clash, personal wins over the project.
- Instructions are additive (personal, `COPILOT_CUSTOM_INSTRUCTIONS_DIRS`, repo).
- Hook files: `.github/hooks/*.json` (trusted folder) or `~/.copilot/hooks`, with a `powershell` field and a default 30-second timeout. A failing `preToolUse` denies; a timed-out one allows.
- The SDK takes explicit skill, agent, instruction, hook and plugin directories, plus hook callbacks.

**Later:** team topology, current pain points, audit and compliance, Flux layout and promotion, customisation boundaries, UI-only features, success measures.

## Round log
### Round 1 (before 2026-12-12)
- Runtime: CLI plus UI from one definition. Autonomy: draft, branch, commit, PR; never merge or deploy. Users: one pilot team of 5–15. First slice: greenfield API, steps 1–7.
- Added 2026-12-12: the team runs the full Copilot CLI ("gh copilot"); Sonnet for most build work, Opus after a failure and for complex scenarios; Haiku's place unknown.

### Round 2 (2026-12-12)
Asked while the nine analysis agents ran.
- **CLI install:** "Manually installed 1.0.96", on the user's personal PC. The user added: the PC may not match the final developer VDI; make no assumptions from it. → D-013, Q-016.
- **MCP:** "Plan is to have the UI run in developer app, so maybe developers can spin up an MCP server locally in Spring AI. Assume local MCP servers are allowed, but design so it is not a dependency. If it gets blocked we still want to go ahead. We don't want developers to do too many settings or adoption will not happen: intelligent defaults and one-time setups." → D-008, D-009, D-012.
- **Models:** accepted the recommended rule. → D-011.
- **Network:** "Internet via corporate proxy, but don't want any traffic generated to the internet from the developer machine." → D-010, Q-015.

### Round 2b (2026-12-12)
Clarifications of round 2. Asked while the analysis agents finished.
- **VDI:** persistent, managed image. → D-014.
- **Allowed outbound:** Copilot model endpoints, ADO Services (`dev.azure.com`), Maven via internal mirror. github.com for plugins was not selected. → D-015.
- **UI location:** "Yes, local only." → D-012.
- **Copilot plan:** "Enterprise, but each developer has a $250 limit per month. Not an issue for the initial pilot, but once proved we have to think about efficient token and context management techniques." → D-016.

### Step 4 verification (2026-12-12)
All 20 analysis files passed the mechanical check (headings present, every cited path on disk; the two context files cite repo-relative paths, checked by hand). The lead checked the claims the design depends on; results are in each file's "Lead verification" section and in Q-001 to Q-011 above. New questions from the checks: Q-019, Q-021, Q-024.

### Round 3 (2026-12-12)
- **Design doc:** tables, diagrams or images, endpoint or payload details. "There is a swagger spec repo in another ADO project." The export-format check (Q-024) was not answered. → D-017, Q-025.
- **VDI image:** Java 17 or later, Microsoft Word. "We have a Java module to call Azure via Java using the Azure SDK, and a command client made with Picocli." PowerShell 7 and `az` not selected. → D-021, Q-022.
- **Spec:** "Spec is already created before development. We clarify the requirements, and any corrections or deviations from what's available can remain in an md file as clarifications/corrections. Need flexibility. Initially, for adoption, I want to let developers init the workflow without the TL gate for spec." → D-017, D-018.
- **Task state:** repo file + ADO PR approvals (recommended option). → D-019, D-020.

### Round 4 (2026-12-12)
- **Plan and PRs:** plan PR, then one PR per phase (recommended option). → D-023.
- **Swagger repo:** read-only, pinned; human raises changes (recommended option). → D-024.
- **Java module:** "Covers ADO; reuse it." Authentication not given. → D-025, Q-027.
- **Testing:** SonarQube or static analysis, JaCoCo coverage gate, contract tests against the OpenAPI; "JUnit 6, Java 25, Spring 4". Testcontainers not selected. → D-026.
- **Follow-up from the user:** "Everything is fine, but initially all gates should be disabled, and UI clicks should be enough to move from one stage to another." → D-022 (supersedes D-018), Q-028.

### Round 5 (2026-12-12)
- **Phase branches:** stack them (recommended option). → D-027.
- **ADO auth:** personal access token. → D-028, Q-031.
- **Conventions:** "Parent POM, then any provided sample repo, and then we have some common instructions for all platform, a few for teams, and a few for individual domains used by teams, so 3 levels of standards." → D-029, Q-030.
- **Git history:** yes, local git (recommended option). → D-030.

### Follow-ups after round 5 (2026-12-12)
- **Design doc:** "I don't have access to an actual design. Just create a simple design in docs and work with it. It normally has high-level functional requirements, the flow of the API, mapping tables for each integration, and the final API mappings in a table. All will need to be reviewed and grilled to make sure they are good enough." → D-031, D-032; sample built in `docs/sample-design/`, answer key in `evals/sample-design/`.
- **VDI CLI version:** 1.0.96. → Q-016, Q-004, Q-032.
- **ADO:** "Keep ADO bits as dummy/stub now. I will integrate with the CLI tool available later." → D-033, Q-031 deferred.
- **The two VDI checks (Q-019, Q-021):** the user asked what they meant; explained in plain terms. Q-019 is deferred to the first build spike; Q-021 can be tested on the personal PC.

### CLI model test (2026-12-12)
The user approved testing on the personal PC and said their Spring MVC app on the Copilot Java SDK runs there with the CLI.
- The installed CLI is **1.0.125**, not 1.0.96: auto-update had moved it. The test therefore ran on 1.0.125. → Q-032.
- Test setup: a throwaway git folder in the session scratchpad (`q021/`) with `.github/agents/model-probe.agent.md` (`model: claude-haiku-5.5`, no tools) and `model-probe-bad.agent.md` (a model ID that does not exist). Runs used `copilot -p ... --agent model-probe --add-dir <folder> --output-format json --no-auto-update`.
- Run A (agent pinned to Haiku) and run B (no agent, control) both failed before any model call: 403 "not authorized to use this Copilot feature" when listing models, 0 premium requests used. The user's own sessions earlier that day show the same 403. Run C was not attempted. → Q-033.
- Learned anyway: the CLI's own help documents `model` in agent files; model IDs (`claude-haiku-5.5`, `claude-sonnet-5.5`, `claude-opus-5.5`); the default model is `gpt-5.6-luna`, not Sonnet; JSON output carries model metrics; the organisation's policy disables third-party MCP and the GitHub MCP server. → context.md, Q-034.
- Correction: a CLI log warning first read as "the CLI silently falls back to the default model" means something else. When the model catalog cannot be fetched, the CLI uses default capabilities and wire protocol for the requested model. Not evidence of model substitution.

### Clarification (2026-12-12)
- The user: "My laptop is my personal one. It's not the company VDI." The laptop's account, policies (MCP blocked, the 403) and default model describe the personal setup only. Q-034 is withdrawn as not applicable; Q-033 and Q-035 are reworded as laptop-only. Only product-level facts from the test carry over: the CLI's help text, its model IDs, its JSON metrics, and auto-update being on by default. context.md was corrected to match (D-013, principle 4).

### Round 6, part 1 (2026-12-12)
- "You can create your own 3 levels." → D-034, Q-030 settled.
- "ADO branch policy is for enterprise to decide." → D-035.

### Round 6, part 2 (2026-12-12)
- **Mandatory at platform level:** "Nothing locked." → D-036, with the hard limits kept in tooling (to confirm).
- **Pipelines and scanning:** enterprise-owned; local pre-checks (recommended option). → D-037.
- **CLI and SDK versions:** "Accept the gap; test both." → D-038, Q-032 settled.
- **Roles:** developers run it, tech lead reviews, BA or product owner joins, QA uses it for tests, "API designers". → D-039.

### Round 7 (2026-12-12)
- **Hard limits:** "Yes, keep both fixed." → D-036 confirmed.
- **Non-developers:** through the developer (recommended option). → D-040.
- **Pain points:** all four (requirement gaps found late, boilerplate, tests, review and rework). → row 3.
- **Success measures:** all four (lead time, fewer late requirement defects, accepted output, adoption and satisfaction). → D-041, Q-036.

### Round 8 (2026-12-12)
- **Audit:** git record + AI trailer (recommended option). → D-042.
- **Flux:** out of scope for the pilot (recommended option). → D-043, row 9 deferred.
- **Model policy:** "Haiku is enabled. My current laptop does not have a Copilot licence; that's why you are not seeing Haiku." → row 10, Q-033 settled.
- **UI features:** review pages, grilling Q&A screen, progress view, usage view, and "when a task is happening, don't keep the developer staring at a blank screen; there should be progress visible on the screen." → D-044.

### Round 9 (2026-12-12)
- **Routing:** model per agent, test first (recommended option). → D-045, row 16 answered. All tracker rows now answered or deferred; summary presented for sign-off.

### Sign-off (2026-12-12)
- The user agreed to the context summary: "Please go ahead." Phase 2 is closed; Phase 3 started.
- The user asked whether the Spring MVC application is still planned. Answer: yes. It is the second front end in every shape (D-001, D-012, D-044); "HTML mock-ups" meant sketches of its pages before they are built.
- The user asked whether their Figma licence is needed for the solution being built. Answer: no. The workflows build APIs, so no step reads or produces design files; the UI runs on the VDI, which cannot reach figma.com (D-015); and the UI's own screens are designed as HTML mock-ups. Figma would only matter if the framework later covered front-end work, which is out of scope.

### Phase 4 adversarial review (2026-12-12)
- **The review:** a fresh-context, read-only reviewer reviewed `design.md` (first draft) against `context.md`, `decisions.md` and `synthesis.md`.
- **Results:** 15 findings, all accepted after the lead checked the evidence in the analysis files.
- **The two blockers:**
  - In the CLI a skill runs on the session's model, and subagents cannot ask the user anything. The fix is DD-3: agents write, the main session asks.
  - Agents could report their own results and run human steps. The fixes are DD-4 and DD-5: the jar records results, and some commands are human-only.
- **Other changes:**
  - **State and branches:** machine state is local and locked (DD-9); stacked branches get names that do not clash, plus restack commands (DD-10).
  - **The design document:** contract deviations get a build decision (DD-11); re-ingest marks stale items (DD-12).
  - **Checks:** exit checks warn by default (DD-8).
  - **Hard limits:** they now rest on six layers (DD-15).
  - **Rollout:** slices run in order, re-estimated at 14 weeks.
  - **Spike:** widened to 11 checks.
- **Proposed amendment to D-025, for the user:** agents reach ADO only through the jar's adapter.
- **New question:** Q-037 (the runtime licence).

### Phase 4 discussion (2026-12-12)
- **Items 5 and 6 explained:** the user asked what the AI trailer (item 5) and the engine licence (item 6) mean.
- **Licence:** the user asked whether the Copilot SDK for Java is MIT.
  - The library is MIT, and so is the engine JAR's POM.
  - The engine's files, however, come from the proprietary Copilot CLI package.
- **A risk-based choice:** the user asked how hard it would be to support either delivery of the engine, depending on a risk assessment. The answer: easy, because the SDK already supports it.
  - **A:** bundled.
  - **B:** fetched from the mirror.
  - **C:** installed by the image.
- **The installed CLI:** the user asked whether their separately installed CLI removes the need for the engine. It does not:
  - the SDK talks only to its own engine, at a matching protocol version;
  - only the archived Java SDK drove the installed CLI;
  - the engine does reuse the CLI's sign-in.
- **The user: "Let's go with B."** The engine is fetched unchanged from the Maven mirror (`ui.runtime.source: mirror`), with C (`installed`) kept as the alternative. → design.md DD-16, Q-037 narrowed.
- **DD-11 corrected by the lead:** under `follow-design`, affected contract tests are disabled with the deviation ID, not tagged. Tags would leave the enterprise pipeline red.
- **The user's rule for deviations and spec updates:** "The discussion with the designer and his time to update the spec should not block the developer from proceeding. He should move ahead with the clarifications which have been received."
  - The clarifications record is the working spec; the build never waits for the design or contract to be updated.
  - Unanswered items go ahead on the recommended answer, as a listed assumption.
  - A late answer that differs from the assumption becomes a follow-up task.
  - Contract tests for a deviation awaiting a contract change are disabled with its ID, and listed in the PR.
  - This replaces the proposed `follow-contract` default (item 4). → design.md DD-11, DD-12.

### Phase 4 user review (2026-12-12)
- **R-6:** "Precheck counting breaks on the build skill's own steps. A test-first red run counts as a failed attempt, and task done changes the tree its precheck hashed." Accepted.
  - `aisdlc test` (including the `--expect-fail` red step and the reviewer's proof runs) is never counted.
  - Only `precheck` counts, once per attempt, in the build stage. An unchanged tree is not counted twice.
  - The tree hash leaves out `plan.md`.
  - `task done` checks, ticks and commits in one step.
  - → design.md DD-4, section 13.
- **R-1 (the user's decision):** keep the ADO stub for the pilot and accept PRs opened by hand. The design gives developers the manual steps and notes that lead time includes hand work. Accepted.
  - The jar pushes with git and prepares each step.
  - Developers open, retarget and record PRs (`pr record`, `pr merged`).
  - The report splits lead time into agent work, hand PR steps, and waiting for review and merge.
  - "Accepted output" uses the recorded outcome plus human rework commits.
  - → design.md DD-18, spike item 12.
- **R-2 (user):** move each stage's loop into the jar, so both front ends only carry out its answer. Accepted.
  - `aisdlc step` returns the single next step (`agent`, `ask`, `human`, `stop` or `done`) and does the mechanical steps itself.
  - Skills become one shared driver; agent files carry the know-how; the UI's stage runner uses the same engine.
  - → design.md DD-19, spike item 13.
- **R-5 (user):** the spike must test guards and permission prompts inside a subagent, since all the work now runs in subagents. Accepted.
  - Spike items 14 and 15 test this, with fallbacks: git hooks while an agent step is open; allow rules for the agents' working set; human-only commands run in a terminal.
  - Human-only commands are run only from the main session.
  - DD-15 notes the layers that hold without hooks.
- **R-3 (user):** the locked plan file conflicts with three rules that need to change it (revise from comments, follow-up tasks, smaller tasks), and there was no rule for which branch late changes go on. Accepted with one refinement.
  - A single revise run, opened by the jar for a recorded reason, covers add, split and revise.
  - The jar checks and logs each revision.
  - Edits outside a revise run stop the loop.
  - After the plan PR opens, changes are committed at the top of the stack, and phase PRs list the plan changes.
  - → design.md DD-20.
- **R-4 (user):** the egress limit rested only on the network, which is not ours. D-010 says the proxy allows internet traffic. Accepted: DD-15 now has its own egress layers.
- **The user added a requirement:** "We should let coding agent download documentation from safe areas like for Java, Microsoft, AWS services, Redis etc." → D-047 and DD-21.
  - `docs api` reads from the Maven mirror.
  - `docs web` reads from a platform-owned allow list, logged, with no search.
  - The starter list is for the user to confirm. Spike item 16 checks network reach.
- **The user asked what an enterprise integration team building Spring Boot APIs would need.** The lead proposed a documentation catalogue in groups (design.md Appendix A): `core` on for everyone, plus optional groups (`azure`, `aws`, `messaging`, `data`) that teams switch on. Teams choose groups but cannot add sites. Awaiting the user's confirmation.
- **The user confirmed the catalogue:** "Let's keep both, also Kafka and RabbitMQ and IBM MQ."
  - The `azure` and `aws` groups are both kept.
  - `messaging` is Kafka (`kafka.apache.org`), RabbitMQ (`www.rabbitmq.com`) and IBM MQ (`www.ibm.com/docs/`). Confluent, ActiveMQ and Camel are removed; they can be added later as a platform change.
  - `core` and `data` stand as proposed.
  - Still open: whether the security or network team approves the catalogue once. → design.md Appendix A, D-047.
- **The user:** "You can keep ActiveMQ and Camel." `messaging` is now Kafka, RabbitMQ, IBM MQ, ActiveMQ and Apache Camel. Only Confluent stays out. → design.md Appendix A.
- **The user:** "We are able to access these links from our VDI, so security should be OK." The catalogue needs no separate security approval. Spike item 16 still checks the jar's own route through the proxy.
- **R-7 (user):** contract tests had three gaps: who writes them, what disabling switches off, and what tests the agreed answer. Accepted (DD-22).
  - A validator checks every response against an **effective contract**: the pinned file plus a JSON Patch per declared deviation. Nothing is disabled.
  - Skipped and missing tests are found from the test reports.
  - Added by the lead: a contract coverage check (every operation and response code exercised).
  - A fourth artefact, `aisdlc-contract-test`, is added. Q-038 opened.
- **The user:** "Currently we do not have contract tests. Will there be huge overheads?" Q-038 is settled, and D-026 and `context.md` are corrected: contract tests are introduced by the framework, not current practice.
  - **Overhead, as assessed by the lead:** about one extra week of framework work in slice 1b; one dependency and one base class per service, added by the first plan task; seconds per build; no pipeline change.
  - **Timeline:** re-estimated at 15 weeks to the pilot.
- **R-8 (user):** setup changed all of a developer's Copilot use: user-wide guards, instructions and default model. The user added: "We want to encourage adoption and provide ability to either use partially this framework for certain changes and normal Copilot for other cases." Accepted (DD-23, DD-24).
  - User-wide, setup changes only the `/aisdlc` commands, auto-update and telemetry.
  - Instructions are inlined into agent briefs.
  - Guards are installed per repo, act only during agent steps, allow everything without `guard.json`, and keep their fixed rules in the scripts.
  - The `state-context` and `run-log` hooks are dropped.
  - Modes: `full`, `understand`, `quick`. Stages can be skipped and tasks done by hand.
  - Spike items 4, 6, 7 and 8 revised.
- **The user confirmed the line drawn in DD-23:** "Yes, that's fine." The hard limits bind the workflow's agents; normal Copilot use stays under enterprise policy. → D-048.

### Phase 4, draft v3 (2026-12-12)
- **The review files:** the user passed on a set of review files written outside this session:
  - `design-review.md` (R-1 to R-27);
  - `design-review-round2.md` (N-1 to N-8);
  - `design-review-round3.md` (N-9 to N-18);
  - `design-review-open.md`, the single list of open findings against commit `a87bee2`.
- **IDs:** review comments now use those files' IDs. The log entries above, design.md section 13, and `context.md` were renumbered. Mapping from the earlier order-of-arrival numbers: R-1→R-6, R-2→R-1, R-3→R-2, R-5→R-5, R-6→R-3, R-7→R-4, R-8→R-7, R-9→R-8.
- **Draft v3 handles every open finding.** The lead checked each against the design text before changing it. The main changes:
  - **Step engine:**
    - an attempt that changes nothing fails (N-1);
    - agent steps start only on a clean tree and the expected branch (N-10);
    - tokens, leases and abandoning (N-4, N-5, N-12);
    - infrastructure failures are not counted (N-6);
    - review fixes are counted, which keeps D-011 (N-7);
    - retries start clean (R-19).
  - **Contract:**
    - `clarifications.md` and `deviations.yaml` are locked, and patches are limited to their deviation's locations and shown to the developer (N-9);
    - one contract folder per service, and `quick` mode handles API changes (N-11);
    - the contract-test setup is generated into services, so they carry no framework artefact (N-15, a lead decision pending the user's approval of the design).
  - **PRs and measures:**
    - a fix path for phase PR comments (N-2);
    - an audit report with each PR, and measures from the local state (N-3);
    - the life of a stack (R-10);
    - trailers one per line (R-14).
  - **Limits:**
    - DD-15 now states plainly that "never merge" rests on no command plus the base branch's policy (R-13);
    - guards apply to the main session during driver runs (N-13);
    - `docs web` hardening (N-14);
    - team kit rules (N-16);
    - the UI's launch cookie (R-23);
    - repo-local allow rules are the plan (R-15).
  - **Grilling and evals:** answers kept verbatim (R-17); blocking and stakes fields (R-18); a held-out sample (R-12); chunk IDs from heading text (R-11).
- **The user asked to make contract testing configurable,** so the platform can disable it. → D-049 and DD-22: `contract.tests` is `on`, `report` or `off`. `report` was added by the lead, for teams new to contract tests.
- **Asked whether teams may override the platform's `contract.tests`, the user said:** "For now no." It is platform-only until after the pilot. → D-049, DD-22, section 5.
- **Review of draft v3** (`design-review-open.md`, against `a901327`): "Ready to approve", with five minor points. All five are handled:
  - N-19: the jar commits a mid-build contract change itself, recorded as "red until task X";
  - N-20: `--abandon` restores the tree, and `--adopt` keeps the work;
  - N-21: a blocking question can be carried as an assumption, recorded as an override;
  - N-22: in `report` mode the builder gets one uncounted fix attempt;
  - N-23: seven text fixes.
- **Final review** (`design-review-open.md`, against `086f2ed`): "Approve." Nothing needing a decision or a design change is open. One text slip, N-24, is fixed: `--adopt` added to the command table and to the human-only list.

### Approval (2026-12-12)
- **The user:** "Approved." The design (`design.md`, draft v3 with N-24 fixed) is approved → D-050.
- **Taken as approved with it,** because they are written into the design: the D-025 amendment (D-051), acceptance scenarios off by default (D-052), and the lead's review choices N-15, R-13, R-15 and R-14 (listed in D-050).
- **DD-1 to DD-24** are copied to the new "Design decisions" section above, with their IDs unchanged.
- **Still open, not blocking the spike:** Q-018, Q-019 and Q-021 (settled by the spike), Q-024, Q-029, Q-031, Q-035, Q-036, and Q-037 (library approval for the SDK and engine, before the pilot).
- **Next:** Phase 5 begins with the spike (section 9's 17 checks) on a licensed VDI.

### Spike kit (2026-12-12)
- **The kit:** `spike/` holds a runbook (`README.md`), a results sheet filled in by hand (`results.md`) and one folder per group of checks. It is plain text and has not been run.
- **The user:** "Let's not spook the security team." No request in the spike goes to a site outside the allowed destinations.
  - Check 16a (does the proxy block other sites?) becomes a question for the network team. The design does not depend on the answer: the proxy is an extra layer only (DD-15).
  - The user suggested `localhost:5456`. A local request bypasses the proxy, so it cannot answer 16a. It is used instead in check 14 (new 14c): a subagent's network command to `http://localhost:5456/`, which the guard should refuse, and which never leaves the VDI if the guard fails.
  - `design.md` section 9, items 14 and 16, updated.
- **The kit is complete** (2026-12-13). Three Sonnet agents wrote its parts, and the lead reviewed each:
  - `spike/sdk-probe/` (checks 1, 2, 4, 9);
  - `spike/cli/` (checks 2–8, 11, 13–15 and 16c);
  - `spike/probes/` (checks 10, 16, 17).
  - The lead wrote `spike/README.md`, `spike/results.md` and `spike/ado/` (check 12).
- **Review changes:**
  - **`-ExecutionPolicy Bypass` and `Unblock-File` are removed everywhere,** because security tools flag them. If the policy blocks a script, the user records it and stops that step. For the guards, the fallback is `exec` to `java`, or signed scripts.
  - **The `out\` logs stay on the VDI;** only `results.md` comes back.
  - **Check 16 is lettered 16a to 16d** in every file.
  - **The SDK probe calls the test skill explicitly,** because it has `disable-model-invocation`.
- **Compiled:** the network and Word probes (with `javac`) and the SDK probe (against the SDK's classes). **Not compiled:** the validator probe.
- **Facts from the SDK source, now in `design.md`:**
  - `COPILOT_CLI_PATH` names the `copilot.exe` file, with `runtime.node` beside it;
  - telemetry is off through the environment variable plus each session's options;
  - JNA unpacks a helper DLL to the temp folder, which application control may also block (Q-019).
- **Found while reviewing:** VS Code's Java extension had imported the Maven projects in `refs/copilot-sdk` and `refs/copilot-sdk-java` (2026-12-12, about 19:08). That downloaded about 480 files from Maven Central into `~/.m2` and compiled the SDK into `refs/copilot-sdk/java/sdk/target/`. No session transcript shows a build command run there, and the Java extension's workspace lists those projects as imported. The imports go against the rule that nothing in `refs/` is built. Reported to the user.- **Compiled on the laptop** (2026-12-13; the user approved the downloads from Maven Central). Maven's local repository here is `D:\Install\.m2`.
  - **Check 10:** the Word probe builds, and reads the sample `.docx`: 7 tables, 1 image, 0 comments.
  - **Check 17:** the validator probe passes on JDK 25.0.3 with Spring Boot 4.0.7 and validator 2.44.9. Both test modes pass: the MockMvc matcher, and the core library on its own. The bad response is caught, and the missing `createdAt` is named. One fix was needed: the MockMvc module has no filter class. Java 25 warns that a library calls a deprecated `sun.misc.Unsafe` method. The laptop shows that the libraries work; on the VDI, the check confirms the mirror serves these versions.
  - **The SDK probe** builds against `com.microsoft:copilot-sdk` 2.0.12. Its jar starts through `PropertiesLauncher` (Spring Boot 4.0.7) and does not contain the engine.
- **The engine artifact** (`com.microsoft:copilot-sdk-runtime:2.0.12:win32-x64`, 91 MB) contains:
  - `runtime.node`, `copilot-runtime.exe`, `copilot-launcher.exe` and `MicrosoftAuthClientCore.dll`;
  - `rg.exe` and `tgrep.exe`;
  - a built-in computer-use plugin (`CopilotComputerUse.exe`, `computer-use-mcp.exe`);
  - four built-in skills: `customize-cloud-agent`, `discover-resources`, `github-pr-media`, `pr-stack`;
  - no `copilot.exe`, and no licence file for the Copilot binaries.
- **The user's laptop app** uses `com.github:copilot-sdk-java:1.0.34` (it is in `D:\Install\.m2`, downloaded 2026-11-15). That artifact's POM declares MIT, and it is the same SDK under its earlier name. Maven Central shows the `com.github` line ended at 2.0.0 (2026-11-19). It continues as `com.microsoft:copilot-sdk` (2.0.0 to 2.0.12, 2026-12-11).
- **The user:** "We want to use copilot-sdk-java." Asked what it means before any design change.
- **Editor:** `.vscode/settings.json` now stops the Java extension importing `refs/` and `spike/`. The two build folders in `refs/copilot-sdk` are deleted.

### The UI's engine (2026-12-13)
- **The user chose to drive the installed CLI** ("Let's try 2"). If the mirror lacks the new artefact, the fallback is `com.github:copilot-sdk-java` 1.0.34. → D-053; DD-16, section 6, section 7, spike item 1, section 11 item 6 updated.
- **A correction.** The 2026-12-12 log above says the SDK cannot use the installed CLI ("only the archived Java SDK drove the installed CLI"), and `context.md` said the same. That was wrong. The current SDK can start any runtime at a given path (`RuntimeConnection.forSpawnedStdio(path)`; its own example uses an installed `copilot`). By default it uses its own engine, which is what the earlier reading saw.
- **Protocol ranges, read from the published jars with `javap`:**
  - `com.microsoft:copilot-sdk` 2.0.12 accepts protocol 4 only;
  - `com.github:copilot-sdk-java` 1.0.34 accepts protocols 2 to 3.
  - Which one CLI 1.0.96 accepts is unknown; spike item 1 records it. The lead's guess: 1.0.96 (about October 2026) speaks 3, so 1.0.34 would be the one that works. This is an inference only.
- **Q-011 note:** the archived `github/copilot-sdk-java` repo has no licence file, but the published `com.github:copilot-sdk-java` POM declares MIT.
- D-038, Q-019 and Q-037 now apply only with the `mirror` fallback. Q-035 is partly settled.- **SDK probe updated for D-053** (2026-12-13):
  - **Mode D** starts the installed CLI.
  - **`-Sdk legacy`** builds against `com.github:copilot-sdk-java` 1.0.34. The probe's SDK calls sit in one adapter class per SDK, the shape DD-16 now asks of the UI.
  - **The protocol version** the CLI reports is shown three ways: a raw `ping` to `copilot --server --stdio`, the parsed mismatch message, and the summary line.
  - **Mode C** now accepts `copilot-runtime.exe`, because the 2.0.12 engine has no `copilot.exe`.
  - **Both variants compile** here: 2.0.12 and 1.0.34. Nothing was run.
- **Not confirmed until the VDI:**
  - the protocol number CLI 1.0.96 reports;
  - whether 1.0.96 has every server method the probe calls (a missing one is printed by name);
  - how 1.0.34 behaves at run time;
  - whether `-Dloader.path` takes a folder in Spring Boot 4 (the last fallback only).

### Delivery to the VDI once (2026-12-13)
- **The user:** "We can take the code to the VDI only once, at the end of the complete solution." So the spike kit cannot go to the VDI before the build.
- **The user's answers:**
  - **Approach:** self-adapting. Both paths are built for each open point, and the spike kit becomes the solution's self-test, `aisdlc doctor --probe`. → D-054, DD-25.
  - **Fixes after delivery:** "Yes, fixes there." The team can change the code on the VDI.
  - **VDI notes before the build:** "Yes, notes are fine." → D-055, `spike/vdi-notes.md`.
  - **A Copilot licence for the laptop:** "Yes, I can get one." → D-056.
- **Changes to `design.md`:**
  - the version caveat;
  - the `doctor --probe` command;
  - delivery in section 6;
  - section 8: the spike row is replaced by VDI notes and laptop checks, and a delivery row is added;
  - section 9: a new title and introduction, and a "Settled where" column for each check;
  - DD-25 is added;
  - section 11, item 1.
- **What the spike kit becomes:**
  - Its CLI and SDK parts run on the laptop, once the licence is in place.
  - Its probes become the source of `doctor --probe`.

### Laptop checks (2026-12-13)
CLI 1.0.96 on the laptop, with a licensed personal plan (D-056). Results in `spike/results-laptop.md`; evidence under `C:\spike\out\` on the laptop. About 40 Copilot runs; nothing from this workspace went to Copilot. They show how the CLI and SDK versions behave, not the VDI.
- **Protocol:** CLI 1.0.96 reports protocol 3. `com.microsoft:copilot-sdk` 2.0.12 refuses it; `com.github:copilot-sdk-java` 1.0.34 accepts it and passed the full probe (sign-in reused, folders loaded, usage events with model and tokens). → D-057.
- **Models:** a subagent runs on the model in its agent file. `--agent` needs the qualified name (`aisdlc:griller`). A bad model ID makes the subagent route fail, while `--agent` warns and falls back to the session model. `claude-opus-5.5` is not available on the personal plan. That is a fact about the laptop's plan, not the VDI, but it means the Opus griller cannot be evaluated on the laptop as it stands.
- **Instructions:** `include-custom-instructions` works, in the CLI and the SDK.
- **Plugins:** names get the plugin's prefix. Install copies the folder, into a folder named after the source folder, so the platform plugin's source folder should be called `aisdlc`, and `aisdlc update` must install again. Uninstall failed with "Access is denied" while other Copilot processes ran.
- **Hooks:**
  - Under a blocking policy, a `.ps1` file in a hook is blocked, and the CLI then denies every tool call. An inline command runs, and `java` hooks work. With `pwsh` on PATH, the CLI uses it. → D-057 (`java` form by default).
  - Deny and `ask` outputs work.
  - Hooks load only in their repo.
  - In `-p` mode, repo hooks need `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS`, and 1.0.96 has no `--trust-folder`. The evals set the variable.
- **Guards inside subagents:** all three test actions were refused (push, an edit under `.aisdlc/local/`, a network command). The hook input has no agent name, but a subagent's `sessionId` differs from the main session's.
- **Settings:**
  - `--no-auto-update` or `COPILOT_AUTO_UPDATE=false` pins the version; the `autoUpdate` setting alone does not.
  - No telemetry switch exists (Q-040).
  - **Permission rules in a repo's local settings are not honoured** (Q-039).
- **SDK skills:** only `commands.invoke("<plugin>:<skill>")` runs a skill. The UI drives agents with briefs, so this does not affect it.
- **Long calls:** a 300-second call in a subagent finished. The default limit per shell call is 30 seconds, so the driver now asks for a long timeout on `aisdlc step`.
- **Web tools:** `web_fetch` and `fetch_copilot_cli_documentation`, plus 18 `github-mcp-server-*` tools (search included) that are on by default. The guards deny them all during a run; the griller's tools list holds none of them.
- **Platform files updated:**
  - the driver's timeout;
  - `guards.form: java`;
  - the web tool names;
  - the griller's tools, now the CLI's real names (`view`, `glob`, `grep`, `create`, `edit`, `powershell`).
- **Waiting on the user:** the interactive items in `spike/results-laptop.md` (checks 6b, 7c, 15 and the plugin refresh), and removing the test plugin with `copilot plugin uninstall aisdlc-spike` once other Copilot sessions are closed.

### Models (2026-12-13)
- **Opus on the laptop:** the user expected all models. Checked again on CLI 1.0.125 and 1.0.96: `claude-opus-5.5`, `claude-opus-5`, `claude-opus-4.8` and `claude-fable-5.1` are all "not available" on this account. The user confirmed the plan is Copilot Pro.
- **The user:** use Sonnet 5.5 for both cases, configurable so the VDI can use Opus. → D-058.
- **Built:** `ModelResolver` and `PluginRenderer` in `aisdlc-core`, with tests; `models` is a platform-only key; `platform.yaml` has the tiers (both Sonnet 5.5); the griller's file names Sonnet 5.5. The full framework build passes (483 tests: WP1, WP2, WP3, WP4 and these).

### Approvals and telemetry (2026-12-13)
- **Q-039, the user:** "Propagate the approval to the user in the UI and let him approve." No permission rules anywhere. The developer approves each request: at the CLI's prompt, or on screen in the UI, where "allow for the rest of the run" saves repeated prompts (the lead's addition). → D-059; DD-17 and DD-23 updated. Check 15, still to run on the laptop by the user, shows how a subagent's prompt reaches the developer in the CLI.
- **Q-040, the user:** "Does it matter if telemetry is not switched off? I don't mind." Accepted. It is the CLI's own usage data, sent to GitHub under the Copilot plan the company already has. It matters only if a company policy requires it off; nothing found so far says so.

### Watching agents (2026-12-13)
- **The user:** "Is there no way to see what the subagent is doing?", then "Can we add some step in our solution where the developer can click and see what the subagent is doing by streaming the logs?"
- **Checked on the laptop (CLI 1.0.96, SDK 1.0.34):**
  - The CLI keeps a log of each session at `~\.copilot\session-state\<id>\events.jsonl`, with `subagent.started`, `subagent.completed`, `tool.execution_start` and `tool.execution_complete`. A subagent's own tool calls carry `parentToolCallId`, the ID of the `task` call that started it.
  - It is written live. In a test run, a subagent ran `ping -n 21 127.0.0.1` (localhost only). The subagent appeared at 15 s and its call at 17 s; the line count held at 18 while the command ran, and the completion came at 41 s. The command's output arrives only when it ends.
  - The `-p` JSON stream on stdout also has `tool.execution_partial_result` and `tool.shell_output`, which the log file does not keep.
  - SDK 1.0.34 has `SubagentStartedEvent` (with `agentName` and `toolCallId`), `ToolExecutionStartEvent` (with `parentToolCallId`), and `ToolExecutionPartialResultEvent` and `ToolExecutionProgressEvent`.
  - The design already had the UI's live run panel (DD-17), but no way to pick one agent and nothing for the terminal.
- → D-060. design.md: driver runs, the command list, precheck, the live run panel, slices 1a and 1c, section 9 item 18, DD-17 and DD-25. VDI notes: C5.

### Overnight build (2026-12-13; the user asleep, decisions for review)
- The user: "keep going ahead with recommended action till completion of entire solution and document the journey as you go, and in the morning I review if any changes are needed for the decisions you have made." The journey is in `build-journal.md`.
- Slice 1a finished: WP5 (step engine), WP8 (`watch`), the grader crediting deviation questions, a second held-out sample design, griller v2. → D-061, D-062, D-063.
- Slice 1b spec drafted and accepted. → D-064, D-065. New question: Q-042 (local plugin installs deprecated).

### Plain English for instructions (2026-12-14)
- **The user:** "Can we enforce 80% aviation English somewhere?", then "This is mainly for instruction to LLM".
- Read as ASD-STE100, Simplified Technical English. Its approved-word dictionary is ASD's copyrighted work, so the rules are our own, after the standard's published principles.
- Measured first: every agent, skill, reference, brief template and instruction file already scores 80% or more, so nothing was rewritten. → D-067.

### The adversarial review and its fixes (2026-12-14; decisions for review)
- **The user:** "Once everything is completed, initiate an adversarial review via subagent using fable model and make sure your implementation is correct as per design", then "remain on autonomous mode till final review and its associated fixes".
- Two Fable reviewers read the code against the design and the specs (reports in `D:\aisdlc-tmp\review-a\REPORT.md` and `D:\aisdlc-tmp\review-b\REPORT.md`, outside the repo). Six fix builders fixed every finding; the lead merged, checked and wrote agreements A-30 to A-33 and B-21 to B-24. → D-068.
- **The user** asked why the Copilot credits ran out. → D-069, Q-047.

### Technical inputs, knowledge and dependencies (2026-12-14)
- **The user's review points:** beyond the design there can be other documents, URLs and the developer's own direction ("this function becomes a utility project, with its own naming convention, in a separate repo"); enterprise knowledge skills must be used; a skill that follows the internal groupId prefix from the parent POM; "there will be functional requirements and technical requirements, which both need to be grilled out"; all with context management in mind; no knowledge base exists yet, so its design is needed too; a knowledge gap only warns; a retro stage audits the microskills; "all decisions based on the quick option first".
- The lead wrote the change as a proposal, `design-change-technical-inputs.md`. It was reviewed twice against `design.md`, this file and the built code. The changes are T-1 to T-36 (`design.md` section 15). Nothing was run. T-35 came from a check of the code afterwards: stage 12 is today's "complete" marker, so the marker moves to 13 when the retro takes 12. T-36 came from the build spec's check of the code.
- **Added by the user during the review:** "the input could be other work documents, or md files, not just URLs" (T-23); "any changes in UI?" (T-24, the screens in section 14.9.1).
- **The user answered each open choice in turn:** only a safety lint rule stops setup; a `Must` breach is a finding the developer can waive; the technical run only while its track has work; on Q-041, the enterprise effort is still going on and ours could be adopted, "so let's make it scalable", which became several knowledge sources in the first cut; Excel and PowerPoint among the inputs; the developer confirms the end of stage 1.
- → D-070 to D-078. `design.md`: sections 14 and 15, the stage table (stage 1 renamed, stage 12 added), DD-5, DD-24, sections 3, 4.1, 4.2 and 4.5, the rollout plan, section 9 item 19 and section 10. Q-041 updated, still open. Build spec: `framework/docs/slice-2-spec.md`.

### Slice 2 build (2026-12-14; the user away, decisions for review)
- **The user:** build slice 2 in the six steps of design section 14.10, without stopping between steps; take the quickest useful option at each open choice and record it in `build-journal.md`; no model calls (the Copilot credits are used up until 2027-01-01).
- The lead wrote the build spec, `framework/docs/slice-2-spec.md`, after checking the design's claims against the code. → D-079, T-36. The build's choices are in the journal and the spec's section 20.
- **The user saw the UI for the first time** (the 1c screens, on the UI run's workspace) and judged it not enterprise grade. The lead owned the miss: the HTML mock-ups promised in the Figma answer above were never made. The user chose a Fluent-style look, then decided to run the UX redesign in a separate session. **This build keeps every UI change functional and minimal** (today's templates, classes and stylesheet), so the redesign can restyle it without conflicts.
- **Step 3, where a knowledge source may come from** (the lead's call, for review): the configuration has no organisation key, so a knowledge source must be an Azure DevOps URL of the team kit's own organisation, or a local path; anything else is refused for that source with a warning. This keeps DD-28's sources inside D-015's allowed hosts. → spec section 20, C-5; journal, step 3.
- **Step 3, the held-out grill sample's T6** cannot be raised through knowledge as keyed (a practice skill never matches at grilling time). Left for the user: drop it, anchor it on an input, or let a practice skill with `when-operations: any` match the feature. → journal, step 3.

### UI redesign (2026-12-15; decisions for review)
- **The user** asked for the plan to be reviewed and improved; the slice 2 build session then handed over at `52a8adf` (`handover-slice2-build.md`, not committed). The redesign builds in the worktree `D:\aisdlc-wt\ui-redesign`, branch `ui-redesign`, from the tag `ui-redesign-base`.
- The review and step 0's calls → D-080. The look stays the user's call: steps 2 and 3 wait for the user to see their mock-ups (the plan's section 3).
