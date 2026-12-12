# Phase 3 synthesis: what the 19 projects offer, and three framework shapes

Date: 2026-12-12. Inputs: the 20 verified files in `analysis/` (details and source references are there) and the signed-off `context.md`. Effort figures marked "estimate" are the lead's rough estimates for one developer, not measurements.

## 1. The short version

- **No project covers our first slice end to end.** The nearest chain is a mix of Spec Kit, Superpowers and Addy Osmani's skills. None of them reads Word files without Python or pandoc, reviews mapping tables, records deviations from an existing contract, opens ADO PRs, or runs hooks on Windows PowerShell 5.1.
- **Ideas and Markdown carry over; the code mostly doesn't.** The prompts, templates and conventions are largely MIT or Apache 2.0. Almost every executable part depends on Node, Python, Bash, a downloaded binary or a hosted service.
- **The real design choice is where workflow control lives:** in the prompts (Shape A), in a Java engine (Shape B), or split between prompts for the work and a small Java tool for state, checks and escalation (Shape C). **Recommendation: Shape C.**

## 2. Comparison matrix: SDLC stage against approach

| Stage | Approaches found (project) | Where they agree | Conflicts with our context | What nobody covers for our stack |
|---|---|---|---|---|
| **1. Ingest** (Word to Markdown, chunks) | pandoc (Anthropic docx); Python `markitdown`, output as `<name>.md` + `img/` (awesome-copilot `convert-word-to-md`); heading-path chunks of 4 KB or less with BM25 search (context-mode, Node); hosted parsing (Context7, private) | Chunk by heading path; keep tables and code blocks whole | Every one needs Python, Node or pandoc, or sends the file off the machine | A Java or PowerShell reader for .docx |
| **2. Grilling** | Spec Kit `clarify`: scan for gaps, at most 5 questions, one at a time, a recommended answer, answers written back. Addy `interview-me`: one question with a guess attached, a confidence stop rule. Superpowers `brainstorming` with a builder-check subagent. Kiro requirements analysis (ambiguity, inconsistency, gaps, edge cases). ai-native-sdlc 12-step interview. aiworkspace stakes-based assumption policy. Anthropic `doc-coauthoring` reader test | One question at a time, with a recommended answer; record the answers; know when to stop | pstack: "never ask the human on reversible work". Superpowers lets the agent skip questions when it judges a request "fully specified" | Grilling a **design doc's four parts against each other and against an existing OpenAPI contract** (D-032). A **persisted question log** with an **export for non-developers** (D-040) |
| **3. Spec / clarifications record** | Spec Kit spec template; Kiro `requirements.md` (WHEN/SHALL acceptance criteria, glossary); spec-gate Gherkin with stable scenario IDs; aictrl `spec-review` (READY / READY WITH MINOR EDITS / NOT READY); ai-native-sdlc concerns marked blocking or non-blocking | Numbered, testable requirements; open questions; IDs that trace to tests | All of them **write a new spec**. We keep the existing spec and record deviations (D-017). Spec Kit forbids design detail in a spec, which our design docs contain | A clarifications record keyed to the design doc's sections and to the contract, with a deviation table |
| **4. Phased plan** | awesome-copilot `structured-autonomy` (phases as commits in one PR); pstack `multi-phase-plan` (one section per PR, stop for "go"); Superpowers `writing-plans` (interfaces, exact files, verification); spec-gate plan (impact analysis, risk register); Spec Kit tasks with checkpoints; poteto `architect` (two candidates, then a decision) | Each phase lists its files, its change and how to verify it | Minor: most map a phase to a commit, not a PR | A plan PR followed by **stacked phase PRs on ADO** (D-023, D-027) |
| **5. Task state and resume** | Superpowers ledger in `.superpowers/sdd/<plan>/progress.md` (bash, gitignored, deleted when done); Addy `tasks/todo.md` committed with each task; Kiro `tasks.md` checkboxes linked back to requirements; spec-gate `plans/todo.md` ticked by the orchestrator, then re-checked against the files; Spec Kit's Python workflow engine with checkpoints; ai-native-sdlc state derived from git (per stage only); pstack `pause-safely` / `session-pickup` with an append-only decision log; context-mode's size-capped resume block; Copilot session resume (stored per user) | A checkbox plan file is the common format | Superpowers' gitignored, deleted ledger versus our committed state (D-019). The Copilot session store is per user and cannot be shared | **Deterministic** state updates. Apart from Spec Kit's Python engine and spec-gate's file check, state depends on the model following instructions |
| **6. Implement and TDD** | Superpowers TDD (red then green; delete code written before its test); Addy TDD (prefers `./mvnw`; lists exceptions); pstack `tdd` (test first "where cheap"; no test is better than a bad one); awesome-copilot red/green/refactor agents, `java-junit`, `spring-boot-testing` ("detect, don't impose"); spec-gate one test per scenario; Kiro property tests | Red, green, refactor, with exceptions for configuration and generated code | Superpowers' delete-the-code rule and spec-gate's TDD-everywhere stance versus "TDD where it makes sense" | Java 25, Spring Boot 4 and JUnit 6 specifics; contract tests against the existing OpenAPI |
| **7. Review** | Agent review: ai-native-sdlc (3-round cap, diff-only rounds, a fresh-context verifier); aiworkspace `tribunal` (criteria frozen before work, a panel walled off from the author's context); Addy doubt-driven review; aictrl review pinned to a commit with TRUE/FALSE/UNCERTAIN triage; pstack "only findings a run proves survive". Human review: Plannotator (local server, blocking wait, annotations returned as structured feedback, exit codes) | Reviewers start fresh and are walled off from the author's context; rounds are capped | Plannotator needs Bun and a downloaded binary, and phones home by default (D-015) | A review page in **our Spring MVC UI** |
| **8. PR and ship** | Superpowers offers a local merge; pstack `autopilot-full` merges; ai-sdlc has the AI tag a release; aictrl `implement-code-change` never merges or deploys; awesome-copilot `azure-devops-cli` (`az`, including approve and auto-complete) | — | Agents merging or deploying versus D-002 and D-036 | Creating ADO PRs without `az`: our in-house module, stubbed for now (D-033) |
| **9. Deploy (Flux)** | None | — | — | Out of scope for the pilot (D-043) |
| **Model routing and escalation** | Superpowers tiers (cheap, standard, most capable; up one tier at fix rounds 4–5; cheap models take 2–3 times the turns); pstack (two failed checks, then the stronger model, with a fresh agent per retry); aiworkspace `tribunal` (change the context, the model or the task size; never retry unchanged); ai-native-sdlc (reviewer pinned to Sonnet, diagnostician to Haiku); awesome-copilot (86 agents with `model:` by persona); Spec Kit workflow (model per step, no escalation) | Escalate after repeated failure, and change something on each retry | — | **Failure counting done by code.** Every project leaves the counting to the model |
| **Context and token economy** | context-mode (chunk, search, and replace large tool output through hooks); Context7 (a docs researcher in a separate context); Superpowers subagents that hand back report files | Keep large artefacts out of the main context | Context7 is a hosted service (D-015); context-mode needs Node | Needed after the pilot (D-016). A Java Lucene index is the option |
| **Evals** (does a skill help?) | Anthropic `skill-creator`: each case run with and without the skill, assertions with evidence, mean, standard deviation and difference; aictrl `evals/*.eval.md`; Superpowers eval-result write-ups | Compare against a baseline; pass criteria per case | skill-creator is tied to Python and Claude Code | A harness that runs the same skill in **both the CLI and the SDK** (D-038). Seeded-issue evals (we have the first) |
| **Packaging and layering** | Agent Plugins 1.0 (`plugin.json` + `skills/` + `agents/`); the awesome-copilot marketplace; the Context7 plugin layout; spec-gate CORE / CONFIG / EXTENSION, where `local/` wins | Content lives in folders, described by a manifest | Marketplaces live on github.com (D-015) | Internal distribution across **our three levels** (D-034) |
| **Guardrails (hooks)** | ai-native-sdlc write gate: no source edit unless a committed plan lists the file (the only control anyone actually enforces); context-mode `preToolUse` / `postToolUse`; Superpowers session-start injection; Plannotator `preToolUse` on exiting plan mode | Hooks enforce what prompts cannot | All are written in bash, Python or Node | Hooks in **PowerShell 5.1 or Java** |

**What stands out.** Each project is strong at one or two stages; together they cover stages 2–7 well as *patterns*. Our own needs fall mainly on four things nobody has built:
1. Word ingest.
2. Grilling the mapping tables and contract.
3. Deterministic state and escalation.
4. ADO PR work on a Java and PowerShell 5.1 machine.

## 3. Stack equivalents

| Capability | Source project and what it runs on | Our equivalent (Java, PowerShell or platform) | Effort (estimate) | Gap or note |
|---|---|---|---|---|
| Read .docx to Markdown and images | Anthropic docx (pandoc); awesome-copilot `convert-word-to-md` (Python `markitdown`) | Java with Apache POI (XWPF): headings, lists and tables as Markdown, images saved as files, comments kept. If a real export turns out to be HTML, a PowerShell script has Word re-save it as .docx (Q-024) | M | None |
| Chunk and index | context-mode (Node, SQLite FTS5, BM25 + trigram fusion) | A Java heading-path chunker; a Lucene BM25 index only if needed | S chunker; S–M index | **No semantic (embedding) search offline**: no local embedding model on the VDI, so BM25 only |
| Check the design doc's tables against each other and the contract | None | Java: parse the requirements, flow and mapping tables and the OpenAPI file, then emit findings for the grilling skill | M | New; nothing to borrow |
| Grilling procedure | Spec Kit `clarify`, Addy `interview-me` (Markdown) | Our skill (Markdown) | S | Prompt only |
| Export open questions for non-developers | None | Java: Markdown, plus Word through POI | S | — |
| Plan and task templates | Spec Kit, pstack, Superpowers, Kiro (Markdown) | Our templates (Markdown) | S | — |
| Task state and resume | Superpowers ledger (bash/awk); Spec Kit engine (Python); spec-gate file check (a prompt) | Java state commands on the plan file: show, advance, record result, re-check against files. A session-start hook feeds the current state into each session | M | — |
| Workflow control with switchable gates | Spec Kit workflow engine (Python) | Java (the state tool plus the UI) | M–L | — |
| Human review | Plannotator (Bun, browser, hosted share service) | Spring MVC review pages and a decision endpoint. The agent picks up from a decision file rather than blocking | M with block comments; L with text-range annotation | Text-range annotation is L |
| Hooks | Superpowers (POSIX shell behind a `.cmd` wrapper); ai-native-sdlc (bash + python3); context-mode (Node) | The `powershell` field (5.1), or `exec` + `args` running our jar | S per hook | PowerShell 5.1 hooks are untested (the docs' examples use 7). The JVM takes a moment to start on each hook call |
| Skill evals | `skill-creator` (Python, `claude -p`, a browser viewer); aictrl evals (Node) | A Java harness on the Copilot SDK, plus CLI runs; seeded-issue answer keys | M | Grading needs a model judge, which costs AI credits |
| ADO PRs and work items | awesome-copilot `azure-devops-cli` (`az`); GitHub MCP (disabled for ADO) | The in-house Java module (Picocli), a stub for now (D-033) | S for the stub | — |
| Library documentation lookup | Context7 (hosted, Node MCP) | None at run time (D-015). The model's own knowledge plus the parent POM, the sample repo and our instructions | — | **No up-to-date public library docs on the VDI** |
| Distribution | Agent Plugins marketplace on github.com | The image installs the platform level; team content comes from an ADO-hosted folder; the CLI loads them through skill directories or `--add-dir`; the SDK takes explicit directories | S | ADO as a plugin source is unverified |
| Install Copilot CLI | npm (Node 22+) | WinGet or the standalone executable, through the image | — | — |
| The UI's agent runtime | Copilot SDK for other languages | Copilot Java SDK `com.microsoft:copilot-sdk`, plus the `win32-x64` runtime JAR | — | The runtime unpacks native binaries into the user profile, which VDI application control may block (Q-019) |

**Gaps we cannot realistically fill in the pilot:**
1. Semantic search with embeddings, offline.
2. Live public library docs, given D-015.
3. Plannotator-grade text-range annotation (possible, but L).
4. Kiro's IDE-integrated spec experience.
5. pstack's panels of models from different vendors: we only have Copilot's models.

None of these blocks the first slice.

## 4. Three framework shapes

All three share:
- the same skill, agent and instruction files read by both front ends;
- the Spring MVC UI on the Copilot Java SDK (D-044);
- hard limits enforced in the tooling (D-036);
- Java or PowerShell 5.1 only, with MCP optional (D-009);
- the plan file as task state (D-019).

They differ in **where workflow control lives**.

### Shape A: Skills kit (control in the prompts)
- **What.** Everything is Markdown: one skill per stage (ingest, grill, clarify, plan, build with TDD, review, open PR), an agent per role with its model, instructions at three levels, and templates. Only ingest and the PR stub are programs. The agent reads the plan file and decides the next step. The UI is a thin shell: a live stream of the session; "next" sends "continue to stage X"; the progress view reads the plan file.
- **Closest examples:** Superpowers, Addy Osmani's skills, and Spec Kit without its engine.
- **For:** fastest to build; reuses the most; developers keep the native Copilot CLI experience; almost nothing to install.
- **Against:**
  - State, failure counting and escalation, and any gates switched on later, all depend on the model following text. spec-gate's own analysis notes that only its file check is actually enforced.
  - Behaviour can drift between the CLI and the UI, which run different engine versions (D-038).
  - Failures and usage are hard to measure, which weakens the pilot's success measures (D-041).
- **Effort to the first slice (estimate):** M, about 4–6 weeks.

### Shape B: Java engine (control in code, CLI driven headless)
- **What.** A Java workflow engine owns the stage machine, read from a workflow definition file: stages, the agent and model tier for each, checks, and gates on or off. It stores state, counts failures, escalates, runs checks and calls Copilot. The UI embeds the engine with the SDK. In the terminal, developers use our own Java command (`aisdlc next`), which drives Copilot CLI headless (`copilot -p --agent ... --output-format json`).
- **Closest examples:** Spec Kit's workflow engine, and spec-gate's orchestrator built as code instead of a prompt.
- **For:** gates, state and escalation are deterministic; usage is measurable per step; both front ends behave the same; turning gates on is a setting.
- **Against:**
  - The biggest build.
  - Developers no longer work inside Copilot CLI's interactive session; the "CLI" becomes our terminal app.
  - Interactive grilling over headless runs is awkward.
  - Per agent 9, VDI CLI 1.0.96 lacks hooks in headless mode (1.0.100) and the JSON failure record (1.0.110).
  - More Java to keep in step with an SDK that releases almost daily.
- **Effort (estimate):** L, about 3–4 months.

### Shape C: Skills plus a Java state tool (control split) — recommended
- **What.** It separates the **work** from the **control**.
  - **Work** is skills, agents and instructions in Markdown: the single definition both front ends read. This is Shape A's content.
  - **Control** is one Java 17 jar, `aisdlc` (Picocli), with deterministic commands the skills call at fixed points:
    - `ingest`: Word to Markdown, chunks and images.
    - `check design`: tables against each other and against the OpenAPI contract.
    - `state`: show, advance, or record a result; it returns the next stage, the model tier and whether to escalate.
    - `questions export`.
    - `precheck`: the Maven build, unit tests and contract tests.
    - `pr`: the ADO interface, a stub for now.
    - `commit`: adds the AI trailer.
  - **Hooks** make the jar count in the CLI: a session-start hook feeds the current state into every session. When a team enables gates, a write gate (the ai-native-sdlc idea) and a gate check switch on.
  - **The UI** is the Spring MVC app. It uses the same jar as a library and the Copilot Java SDK:
    - A click calls `state advance` and starts an SDK session with that stage's agent and model.
    - The SDK's streaming events drive the live progress (no blank screens).
    - It also provides the review pages, the Q&A screen and the usage view.
  - **In the CLI**, the developer works interactively in Copilot CLI and calls the stage skill (for example `/aisdlc-next`); the skill asks the jar what comes next and records each result.
- **For:**
  - Control sits in tested Java where it matters: state, failure counting and escalation, the checks.
  - The native Copilot CLI experience stays, and it works at CLI 1.0.96 with nothing headless.
  - Both front ends share the same files and the same jar.
  - Gates switch on through the jar's configuration, not by rewriting prompts.
  - MCP stays optional: the jar's commands could later also be served as a local MCP server.
  - It grows step by step: Shape A's content first, then each jar command as the control point it covers is needed.
- **Against:**
  - In the CLI, it still depends on the agent calling the jar at the right moments. Mitigations: session-start injection, clear skill wording, and the jar re-checking state against the files.
  - There are two thin control surfaces (the skill in the CLI, Java in the UI). D-038 already requires testing both.
  - The JVM starts on each call, which costs perhaps a few hundred milliseconds (to measure).
- **Effort to the first slice, including the UI's core screens (estimate):** M–L, about 2–3 months.

### How the shapes compare

| Requirement (from context.md) | A: Skills kit | B: Java engine | C: Skills + state tool |
|---|---|---|---|
| One definition, same behaviour in the CLI and UI (D-001, D-038) | Partial: prompts only, so drift is likely | Good: one engine | Good: same files and same jar; parity tests |
| Works with the VDI's CLI 1.0.96 | Good | Weak: headless gaps before 1.0.100 / 1.0.110 | Good: interactive, no headless dependency |
| Resumable task state that can be trusted (D-019) | Weak: the model writes it | Good | Good: the jar writes it |
| Escalation after two failures (D-011, D-045) | Weak: the model counts | Good | Good: the jar counts; the agent or the UI switches model |
| Gates off now, switchable later (D-022) | Partial: more prompt rules | Good | Good: jar configuration |
| Developers keep the Copilot CLI experience | Good | Weak | Good |
| Low setup (D-008) | Good | Partial: our CLI plus the engine | Good: one jar plus folders, via the image |
| Measurable for the pilot (D-041) | Weak | Good | Good: the jar logs results; the UI reads SDK usage |
| MCP independence (D-009) | Good | Good | Good |
| Reuse of patterns found | Highest | Lower: control is rewritten in Java | High: all of A's content |
| Effort to the first slice (estimate) | M | L | M–L |

### Recommendation: Shape C
- It puts **deterministic code exactly where the requirements need guarantees**: task state, failure counting and escalation, mapping and contract checks, pre-PR checks, and later the gates. Everything else stays in the prompts and patterns the analysis found.
- It keeps developers in the Copilot CLI they already run, and it works at the VDI's CLI version.
- It is also the **lowest-risk path**: Shape A's content is the first half of Shape C, so the first weeks produce usable skills even before the jar exists.

**What would change this:**
- If the pilot developers will use only the UI and not the CLI, the CLI half of Shape C falls away, and the jar plus the UI amounts to Shape B without its headless problems.
- If results are needed within weeks, start as Shape A and add the jar commands one at a time; the path is the same.

## 5. Questions Phase 4 must settle first
These are design-time questions, not context questions. Each will be checked against the docs or a quick test.

1. **Precedence across our three levels.** When the platform, team and domain levels each define a skill with the same name, which one does the CLI load, and which does the SDK? Check the docs, then test.
2. **The `state` contract.** The plan file format (phases, tasks, attempts, model tier, PR links) and the exact jar commands the skills call.
3. **Escalation in the CLI.** Hand off to the Opus twin agent, or prompt `/model`? This depends on the Q-021 test on the VDI.
4. **The review loop.** The agent submits and stops, and the next session picks up from a decision file (recommended: it fits resumable state and avoids long waits), rather than a blocking wait.
5. **Where the slice's files live in a service repo**, for example `docs/aisdlc/<feature>/` for the clarifications record, the plan and the ingested chunks.
6. **Hook performance:** how long the JVM takes to start per call on the VDI, and whether hooks run on Windows PowerShell 5.1.
