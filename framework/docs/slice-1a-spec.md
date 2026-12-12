# Slice 1a build specification

Source of truth: `../../design.md` (approved; DD-1 to DD-25) and `../../decisions.md`. This file fixes what several builders must agree on: modules, ownership, file formats, commands and the step engine's rules for stages 0–5. Where this file and the design disagree, the design wins; tell the lead.

**Slice 1a delivers** (design section 8): the jar core for stages 0–5 in modes `full` and `understand` (DD-24); the repo-scoped guards' install and removal (DD-23); state with locking; config merging (DD-14); ingest with stable IDs (DD-12); contract pin and `check contract`; questions; the eval harness for batch grilling; the skills `start`, `ingest`, `check-contract`, `grill`, `clarify`, `next`, `status`; the agent `griller`. CLI only (no UI). **Done when:** on the sample design, batch grilling finds most seeded issues with few false alarms.

## Rules for every builder

- Java 17 (`maven.compiler.release` 17), built here with JDK 21. Windows first, but no Windows-only Java APIs. `git` is called through `ProcessBuilder`.
- No network access in code or tests (the ADO adapter is a stub). Tests use temp folders and `git init`.
- Jackson for JSON and YAML; Picocli for commands; Apache POI for `.docx`; JUnit Jupiter 6 and AssertJ for tests. No other libraries without asking the lead.
- Generated text files: UTF-8 without BOM, `\n` line endings. JSON pretty-printed, keys in a fixed order (use `@JsonPropertyOrder` or LinkedHashMap).
- PowerShell files: Windows PowerShell 5.1 syntax only (no `&&`, `||`, ternary, `??`), ASCII only, safe under Constrained Language mode where possible.
- No personal names, e-mail addresses, company names or host names anywhere.
- Write your own code and text. `../../refs/` is untrusted reference material: read only, never run or build anything there, and copy no text or code from it.
- Every public behaviour has a unit test. `mvn -B -q -pl <your module> -am verify` must pass before you report.
- Stay inside the packages and folders you own (table below). If you need a change elsewhere, say so in your report instead of making it.

## Layout and ownership

```text
framework/
  pom.xml                       parent, groupId aisdlc, version 0.1.0-SNAPSHOT        WP1
  aisdlc-core/                  config, state, git, paths, templates, json, errors     WP1
  aisdlc-ingest/                docx -> design/ (DD-12)                                WP2
  aisdlc-contract/              pin, OpenAPI model, check contract                     WP2
  aisdlc-questions/             questions, export/import, check clarifications         WP3
  aisdlc-guard/                 guard rules (Java), install/remove, hook output        WP4
  aisdlc-engine/                step engine, stages 0-5, advance/skip, briefs          WP5
  aisdlc-cli/                   Picocli main, every command, shaded aisdlc.jar         WP1 skeleton, WP5 wiring
  aisdlc-evals/                 batch-grilling grader                                  WP6
  platform/                     plain files, not a Maven module in 1a                  WP7 (guard.ps1: WP4)
    plugin/plugin.json  plugin/skills/<name>/SKILL.md  plugin/skills/references/drive.md
    plugin/agents/griller.agent.md
    instructions/platform.instructions.md
    templates/briefs/grill-round.md  templates/briefs/clarify.md
    templates/clarifications.md  templates/questions-export.md
    guards/guard.ps1  guards/test-vectors.json                                       WP4
    platform.yaml
  evals/grill/                  answer key, eval workspace builder, runner             WP6
  docs/                         this spec; later the user docs
```

Java packages: `aisdlc.core.*`, `aisdlc.ingest`, `aisdlc.contract`, `aisdlc.questions`, `aisdlc.guard`, `aisdlc.engine`, `aisdlc.cli.*`, `aisdlc.evals`. Each module may also hold its own Picocli command classes in `aisdlc.<module>.cli`; `aisdlc-cli` registers them.

Dependencies between modules: core <- ingest <- contract; core <- questions; core <- guard; engine depends on all of these; cli depends on engine (so on all).

## Paths and names (all relative to the repo root unless stated)

| What | Path |
|---|---|
| Repo config (domain level) | `.aisdlc/config.yaml` |
| Machine state, one per feature | `.aisdlc/local/<feature>.json` |
| Lock | `.aisdlc/local/state.lock` |
| Guard state | `.aisdlc/local/guard.json` |
| Briefs | `.aisdlc/local/briefs/<random 16 hex>.md` |
| Feature folder | `docs/aisdlc/<feature>/` |
| Contract folder | `docs/aisdlc/contract/` (`<name>.yaml`, `pin.json`) |
| Plan branch | `<branches.prefix>/<feature>/plan` |
| Platform home | env `AISDLC_HOME`, else the folder above the running jar's folder; holds `platform.yaml`, `instructions/`, `templates/`, `guards/`, `plugin/` |
| Team kit | env `AISDLC_TEAM_DIR` (optional in 1a); holds `team.yaml`, `instructions/`, `templates/` |

`<feature>`: lower case, `[a-z0-9-]`, 2–40 characters, starts with a letter.

`aisdlc start` adds `.aisdlc/local/` and `.github/copilot/settings.local.json` to `.git/info/exclude` (never to `.gitignore`).

## Configuration (WP1; DD-14)

Three YAML files merged key by key, domain over team over platform: `platform.yaml`, `team.yaml`, `.aisdlc/config.yaml`. Maps merge recursively; lists and scalars replace. **Platform-only keys** are read from `platform.yaml` only; a value in the other two is ignored and reported as a warning: `contract.tests`, `network.*`, `ui.runtime.*`, `guards.form`, `guards.fixed.*`.

Keys used in 1a, with platform defaults:

```yaml
branches: { prefix: aisdlc, base: main }
steps: { leaseMinutes: 240 }
checks: { start: {blocking: false}, ingest: {blocking: false}, pin: {blocking: false}, contract: {blocking: false}, grill: {blocking: false}, clarify: {blocking: false} }
agents: { grill: "aisdlc:griller", clarify: "aisdlc:griller" }
grill: { maxRounds: 3 }
clarifications: { scenarios: false }
contract: { tests: on }
guards: { form: powershell }        # powershell | java; set by doctor --probe later (DD-25)
network: { docsGroups: [core], docsHosts: { ... Appendix A ... } }
```

API: `Config.load(repoRoot)` returns a merged view with `getString/Int/Bool/List/Map(path)` and `warnings()`; `aisdlc config get <key>` prints a value (JSON for maps).

## State (WP1; DD-9)

`.aisdlc/local/<feature>.json`, written only by the jar:

```json
{
  "schema": 1, "feature": "order-status", "mode": "full", "stage": 4,
  "revision": 17, "createdAt": "...", "updatedAt": "...",
  "branches": { "plan": "aisdlc/order-status/plan" },
  "skipped": [ { "stage": 1, "reason": "...", "at": "..." } ],
  "overrides": [ { "stage": 3, "check": "...", "reason": "...", "at": "..." } ],
  "ingest": { "source": "x.docx", "sha256": "...", "at": "..." },
  "contract": { "name": "orders-api", "pinnedSha256": "...", "checkedSha256": "..." },
  "grill": { "round": 1, "batch": false, "lastRoundAt": "...", "asked": ["GQ-003"] },
  "clarify": { "attempts": 0 },
  "run": { "id": "R-...", "startedAt": "...", "leaseUntil": "...", "frontEnd": "cli" },
  "openStep": { "id": "S-...", "kind": "agent", "tokenSha256": "...", "issuedAt": "...", "leaseUntil": "...", "frontEnd": "cli", "answer": { } },
  "history": [ { "at": "...", "event": "step.issued", "detail": { } } ]
}
```

`StateStore`: one writer at a time (lock file created with `CREATE_NEW`, stale after 60 s), write to a temp file then atomic rename, `revision` checked and incremented on each write (a stale revision throws `ConflictException`). It also keeps the SHA-256 of what it last wrote in `.aisdlc/local/<feature>.hash`; `check state` reports a state file changed outside the jar.

## Git (WP1)

`Git(repoRoot)`: `currentBranch()`, `branchExists`, `createAndCheckout(branch, from)`, `statusPorcelain()`, `isCleanExcept(List<String> pathPrefixes)`, `headCommit()`, `addExclude(String)`. Tests run against a temp repo.

## Templates (WP1)

`Templates.resolve(name)`: the repo's `.aisdlc/templates/<name>`, else the team kit's `templates/<name>`, else the platform's. `render(name, Map)` replaces `{{key}}` placeholders; nothing else (no logic in templates).

## Errors and output (WP1)

`AisdlcException(exitCode, message)`. Exit codes: 0 ok; 1 a check failed (with `--override` hint); 2 usage; 3 refused (wrong token, lease held elsewhere, locked file, not allowed now); 4 internal error. Every command prints plain text for people; `--json` prints one JSON object instead. `step` always prints JSON.

## Ingest (WP2; stage 1; DD-12)

`aisdlc ingest <docx> [--feature <f>]`, Apache POI (read `../spike/probes/poi-probe` for a working reader; rewrite it to this spec). Writes under `docs/aisdlc/<feature>/design/`:
- `design.md`: the whole document in Markdown (headings, lists, tables as pipe tables, images as links, Word comments as blockquotes marked `Comment:`).
- `chunks/<id>.md`: one per heading of level 1–3, holding the text up to the next heading of the same or higher level. ID: the heading text without its number (`5.2 Status derivation` -> `status-derivation`), lower case, `[a-z0-9-]`, capped at 60 characters; a duplicate gets its parent's ID as prefix.
- `images/<n>.<ext>`.
- `manifest.json`:

```json
{ "schema": 1, "source": { "fileName": "...", "sha256": "..." }, "ingestedAt": "...",
  "chunks": [ { "id": "status-derivation", "heading": "5.2 Status derivation", "level": 2, "parent": "integration-mappings",
                "file": "chunks/status-derivation.md", "sha256": "...", "status": "unchanged|changed|new",
                "tables": [ { "index": 1, "header": ["OMS ordStatus", "Carrier shipStatus", "API status"],
                              "rows": [ { "key": "N", "cells": ["N", "(not called)", "RECEIVED"], "sha256": "..." } ] } ] } ],
  "removedChunks": [ "..." ],
  "images": [ { "file": "images/1.png", "sha256": "...", "chunk": "api-flow", "needsDescription": true } ] }
```

Row key: the first column's text; a duplicate key gets `#2`, `#3`. Re-ingest matches chunks by content hash first, then by heading text; sets `status`; lists removed chunks. Findings and questions that point to a changed or removed chunk are marked `stale` by the engine (WP5), not by ingest. The command refuses a file that is not OOXML (first bytes not `PK`), with the Q-024 hint.

Also exposes `DesignModel.load(featureDir)` for other modules: chunks, tables, rows.

## Contract (WP2; stages 2–3)

`aisdlc contract pin <path-to-yaml-or-json> [--name <n>]`: the ADO stub reads a local file. Copies it to `docs/aisdlc/contract/<name>.yaml` (JSON is converted to YAML), writes `pin.json` (`{ "source": {"kind": "local", "path": "..."}, "file": "<name>.yaml", "sha256": "...", "pinnedAt": "..." }`). Exit check: the file parses as OpenAPI 3.0/3.1 or Swagger 2.0 (`openapi` or `swagger` key, `paths`).

`OpenApiModel`: a small model of our own over Jackson trees: operations (method, path, operationId, responses), and schemas resolved through `$ref` to properties with type, format, enum, required, and nested objects and arrays. Property paths use dots, with `[]` for arrays: `shipment.carrier`, `lines[].sku`.

`aisdlc check contract [--feature f]` compares the design's **final API mapping table** with the contract's response schema for the main GET operation:
- The final table is the table whose header starts with `API field` (case-insensitive); the sample's is in chunk `final-api-mapping` (see `docs/sample-design/order-status-api-design.md`, copied into test resources). Columns: API field, Type, Mandatory, Source, Rule.
- Findings: a field in the design but not in the contract; in the contract but not in the design; type or format differs; mandatory vs `required` differs; enum values differ (from the design's status derivation table and the Rule text where an enum is listed).
- Writes `findings.json` and `findings.md`:

```json
{ "schema": 1, "generatedAt": "...", "contract": { "name": "orders-api", "sha256": "..." },
  "findings": [ { "id": "F-001", "kind": "missing-in-contract|missing-in-design|type|format|required|enum",
                  "design": { "chunk": "final-api-mapping", "rowKey": "orderNumber", "text": "..." },
                  "contract": { "pointer": "/components/schemas/OrderStatus/properties/orderId", "text": "..." },
                  "message": "...", "status": "open" } ] }
```

Finding IDs are stable across re-runs: a finding with the same kind, row key and pointer keeps its ID; a finding that no longer appears becomes `resolved`. The sample's answer key lists the deviations it seeds (`evals/sample-design/seeded-issues.md`, "Deviations from the contract"): the check must find all of them; that is its acceptance test.

## Questions (WP3; stage 4; DD-5, DD-6, DD-11, R-17, R-18)

`docs/aisdlc/<feature>/questions.json` and a rendered `questions.md`, both written only by the jar:

```json
{ "schema": 1, "rounds": [ { "n": 1, "at": "...", "batch": false } ],
  "questions": [ { "id": "GQ-001", "round": 1, "question": "...", "why": "...", "recommended": "...",
                   "answerer": "developer|ba|api-designer", "blocking": true, "stakes": "high|medium|low",
                   "refs": { "chunks": ["status-derivation"], "findings": ["F-002"] },
                   "status": "open|answered|follow-up|assumption|deferred|stale",
                   "answer": { "text": "...", "by": "developer", "source": "developer, in chat", "at": "...", "vsAssumption": "as-assumed|different|null" },
                   "exportedAt": null, "statusNote": "..." } ] }
```

Commands (agents may run only `add` and `set-status`; the guard enforces it):
- `questions add --question <q> --why <w> --recommended <r> --answerer <a> --blocking <true|false> --stakes <s> [--chunk <id>]... [--finding <id>]...` or `questions add --from <file.json>` (an array of the same fields; the file must be inside the feature folder). Assigns the next GQ ID, round = the current round.
- `questions set-status <id> <answered|follow-up|assumption|deferred> [--note <n>]` (the griller sets statuses after reading answers; it cannot touch `answer`).
- `questions answer <id> --text <t>` or `questions answer <id> --accept-recommended`: source is always "developer, in chat"; the text is kept as given. `--accept-recommended` records the recommended answer as the developer's acceptance and sets status `assumption`. Never human-only (the main session runs it), but agents may not run it (guard).
- `questions list [--open] [--json]`; `questions export --format md [--to <file>]`: the open BA and API-designer questions, from `templates/questions-export.md`; sets `exportedAt`.
- `questions import <file>` (human-only): reads the returned Markdown (one `### GQ-nnn` section per question with an `Answer:` line and an `Answered by:` line) and records the answers with source "import".

`aisdlc check clarifications` (stage 5 exit check) parses `clarifications.md` (structure fixed by `platform/templates/clarifications.md`: sections `## Clarifications`, `## Corrections to the design`, `## Deviations from the contract`, `## Assumptions`, `## Deferred`, `## Requirements`; items `### C-001: title`, `### D-001: title`, `### A-001: title` with `- Key: value` lines). Failures: an open finding referenced by no item; a deviation without `Owner` or `Side` (`contract`, `design` or `assumption`); an assumption without `Question` and `Stakes`; a design requirement ID (FR-xx in the requirements chunk) missing from `## Requirements`. Output like other checks (text, or `--json` with a list of failures).

## Guards (WP4; DD-15, DD-23, section 4.4)

- `GuardRules.decide(HookInput, RepoContext)` returns `allow`, `deny(reason)` or `ask(reason)`. HookInput is parsed tolerantly from the CLI's hook JSON (the exact field names on 1.0.96 come from the laptop checks: accept `toolName|tool_name|tool`, `toolArgs|tool_input|input|arguments` as object or JSON string, `command`, `path|file_path`). Keep the raw JSON for logs.
- Rules, in order:
  1. No `.aisdlc/local/guard.json`: allow.
  2. A human-only `aisdlc` command (DD-5 list: `state advance`, `state skip`, `questions import`, `--override`, `mode`, `step --abandon`, `precheck --force`, `task done --by-hand`, `plan revise`, `pr record`, `pr merged`): ask, always.
  3. No active run, or its lease has expired: allow.
  4. Active run: deny git commit, push, merge, rebase, `reset --hard`, `clean`, checkout or restore of the whole tree; deny network commands (`Invoke-WebRequest`, `Invoke-RestMethod`, `iwr`, `irm`, `curl`, `wget`, `Start-BitsTransfer`, git `fetch|pull|push|remote|clone|ls-remote`); deny shell writes and edits under `.aisdlc/local/`; deny edits to jar-owned files (`questions.json`, `questions.md`, `findings.json`, `findings.md`, `design/manifest.json`, the contract folder); during a griller step deny edits outside the feature folder; deny `aisdlc` commands other than the agents' own (`questions add`, `questions set-status`, `status`, `config get`, `docs`, `test`, `review record`) and the token-gated `step`; deny Copilot's web tools (names from config `guards.webTools`, default `["web_fetch", "fetch", "web_search", "web"]`). Every denial during a run names `aisdlc step --abandon`.
- `guard.json`: `{ "schema": 1, "run": { "id": "...", "leaseUntil": "...", "agentStep": { "agent": "aisdlc:griller", "stage": 4, "feature": "order-status" } } | null, "configurable": { } }`. The fixed rules are in code (and in `guard.ps1`), never in this file.
- `aisdlc guard --event preToolUse` reads the hook JSON from stdin and prints the CLI's hook output (`{"permissionDecision":"deny","permissionDecisionReason":"..."}`; nothing for allow). This is the `java` form (DD-25).
- `platform/guards/guard.ps1`: the same rules in PowerShell 5.1, reading the same `guard.json`. `guards/test-vectors.json`: cases (hook input, guard.json, expected decision) that both implementations must pass; a JUnit test runs the Java side, and `guards/Test-Guard.ps1` runs the PowerShell side.
- `GuardInstaller.install(repoRoot, form)` writes or merges `.github/copilot/settings.local.json`: a `preToolUse` hook entry (marked with `"aisdlc": true` so removal finds it) for the chosen form, plus `permissions.allow` rules for the agents' normal calls (exact keys follow the laptop checks; keep them in one place). It never removes other entries. `remove(repoRoot)` removes only ours. Both add the excludes.

## Step engine (WP5; DD-19; stages 0–5)

Commands: `step [--feature f] [--front-end cli|ui] [--batch]`, `step --after <id> --token <t>`, `step --abandon [--adopt]` (human-only), `start <feature> [--mode full|understand]`, `status [--json]`, `state show|advance [--override <reason>]|skip <stage> --reason <r>`, `mode full`, `close <feature>`, `check state`.

**Answer JSON** (printed by `step`):

```json
{ "kind": "agent|ask|human|stop|done", "id": "S-...", "token": "only for the asker",
  "feature": "order-status", "stage": 4, "message": "one line for the developer",
  "agent": { "name": "aisdlc:griller", "model": "claude-opus-5.5", "brief": ".aisdlc/local/briefs/....md" },
  "ask": { "questionId": "GQ-003", "question": "...", "why": "...", "recommended": "...", "blocking": true, "stakes": "high",
           "record": "aisdlc questions answer GQ-003 --text \"<the developer's words>\"  |  --accept-recommended" },
  "human": { "action": "advance|run-command|export-questions|commit-or-stash|switch-branch", "command": "..." },
  "reason": "for stop" }
```

The model comes from the agent file's `model` field (read from the plugin folder), never from configuration.

**Rules:**
- Tokens: 32 random hex characters; only their SHA-256 is stored. `--after` with a wrong or missing token exits 3. A `step` while an answer is open returns it without its token (exit 0, `"open": true`); from the other front end, exit 3 with "running elsewhere since ...".
- A driver run starts at the first `step` that issues `agent` or `ask`, and ends at `human`, `stop` or `done`. The engine writes `guard.json`'s `run` when it starts and clears it when it ends. The lease is `steps.leaseMinutes`; an expired lease counts as abandoned.
- Before every `agent` answer: the tree is clean apart from the feature folder (git status, excluded files ignored), and the branch is the plan branch. Otherwise answer `human` (`commit-or-stash` or `switch-branch`).
- Results come from files: after a griller round, read `questions.json` (count the round's new questions; validate it); after a clarify run, run `check clarifications`.
- Briefs: rendered from `templates/briefs/<name>.md` with `{{instructions}}` (the platform instructions, then the team's, inlined in that order), `{{feature}}`, `{{featureDir}}`, `{{round}}`, `{{designChunks}}` (a list of chunk files), `{{findings}}`, `{{answeredQuestions}}`, `{{failures}}`, and the commands the agent must use.
- `step` never crosses a stage boundary; leaving a stage is `state advance` (human-only), which runs the stage's exit check, prints failures, and needs `--override <reason>` to go on when a check fails (recorded). `checks.<stage>.blocking: true` makes a failure refuse even with `--override`.

**Per stage:**

| Stage | `step` answers |
|---|---|
| 0 start | `done` once the folder, branch and state exist (`start` creates them and installs the guards) |
| 1 ingest | `human` "run `aisdlc ingest <docx>`" until `design/manifest.json` exists, then `done`. Exit check: every heading and table accounted for; images listed |
| 2 pin | `human` "run `aisdlc contract pin <file>`" until `pin.json` exists, then `done`. Exit check: parses as OpenAPI |
| 3 contract | Runs `check contract` itself when findings are missing or older than the pin, then `done`. Exit check: it ran |
| 4 grill | 1. No round yet: `agent` griller, round 1 (brief `grill-round.md`).<br>2. `--batch`: after round 1, `done` (asks nothing).<br>3. An open `developer` question not yet asked this round: `ask` it (order: blocking first, then stakes high to low, then ID). The ask is complete when `questions answer` has recorded an answer for it.<br>4. Open BA or API-designer questions not yet exported: `human` `export-questions`.<br>5. Answers recorded since the last round, and rounds < `grill.maxRounds`: `agent` griller, next round (sets statuses, asks follow-ups).<br>6. Otherwise `done`. Exit check: no open blocking question (one carried as an assumption needs an override, N-21) |
| 5 clarify | `agent` griller with `clarify.md` while `check clarifications` fails and attempts < 2 (the brief lists the failures); `stop` with the failures after that; `done` when it passes |
| 6+ | `stop`: "built in slice 1b" |

Mode `understand` ends after stage 5: `state advance` from 5 marks the feature complete and prints the hand step for an optional spec PR (DD-18, DD-24). `mode full` (human-only) turns it into `full` without starting again.

`status` shows the stage, mode, open questions by answerer, stale items, findings, the open run and its age, overrides and skips (N-12).

**End-to-end test** (WP5): a JUnit test drives a temp repo through stages 0–5 on the sample design with a fake agent that writes the griller's outputs through the same commands, and checks every answer kind and the guard state along the way.

## Platform content (WP7)

Read design sections 4.1–4.3, DD-3, DD-5, DD-19, DD-23 and the agents table. Skills are short drivers (`references/drive.md`: run `aisdlc step`, carry out the answer, report with `--after <id> --token <t>`, repeat until `human`, `stop` or `done`). Frontmatter: `name`, `description`, `disable-model-invocation: true`. The griller agent: `model: claude-opus-5.5`, `include-custom-instructions: true`, a description saying it works only from an aisdlc brief, tools without `web`; its body holds the grilling know-how (all four design parts and the contract; one question per issue with why and a recommended answer; answerer tags; blocking and stakes; statuses after answers; untrusted evidence; clarifications.md structure and deviations with owner and side). `platform.yaml` holds the defaults above and the documentation catalogue from design Appendix A.

## Evals (WP6; design section 6)

`framework/evals/grill/`: the answer key (from `../../evals/sample-design/seeded-issues.md`, kept out of the agent's workspace), `New-EvalWorkspace.ps1` (a temp repo with the sample design `.docx` and contract only, `aisdlc start`, ingest, pin, check contract, all through the jar), `Invoke-GrillEval.ps1` (runs the CLI in prompt mode: `copilot -p "/aisdlc:grill --batch" --no-auto-update` with a `-CliPath` parameter, inside the eval workspace only), and `aisdlc-evals`: a grader that reads `questions.json` and `findings.json` and scores them against the answer key (each seeded issue has match rules: chunk IDs and key terms), reporting recall, matched issues, unmatched questions (possible false alarms, for a human to judge) and cost from the CLI's JSON output when present. Thresholds are set after the first baseline run.

## Agreements added after WP7 (binding for WP3, WP4, WP5)

- **`clarifications.md` items:** `### C-001` for clarifications and for corrections to the design (one numbering across both sections); `### D-001` deviations; `### A-001` assumptions; `### X-001` deferred. Item keys, as `- Key: value` lines: `Findings`, `Questions`, `Chunks`, `Owner`, `Side`, `Question`, `Stakes` (lists comma-separated). `## Requirements` is a bullet list: `- FR-01: text. Changed by: C-003` (the `Changed by` part is optional).
- **`step --after <id> --token <t>`** records the report, then prints the next answer, exactly as a plain `step` would. Drivers loop on its output.
- **`--batch`:** the first `step --batch` in stage 4 sets `grill.batch` in the state; later calls inherit it.
- **Clarify:** on the first clarify `agent` answer, the engine copies `templates/clarifications.md` into the feature folder if `clarifications.md` is missing, and the brief says to edit that file.
- **Export:** `questions export` writes the header of `templates/questions-export.md`, then one block per question in the layout of its example block (the example itself is dropped).
- **YAML:** `contract.tests` values are quoted strings (`"on"`). `Config` also reads a boolean there as `on` (true) or `off` (false), because YAML 1.1 parsers turn a bare `on` into true.
- **Guards:** a griller may create and edit plain files inside its feature folder (for example the `--from` JSON for `questions add`), except the jar-owned files.

## Agreements added after WP2, WP3, WP4 and the laptop checks (binding for WP5, WP6)

- **Models (D-058).** `aisdlc.core.ModelResolver` resolves an agent's model from `models.agents` and `models.tiers` (platform only), falling back to the agent file's `model`. The engine's `agent` answers use it. `aisdlc.core.PluginRenderer` copies the plugin folder and writes each agent's `model` line; WP5 adds the command `aisdlc plugin render --to <dir>` (prints the changes; refuses a non-empty target).
- **Commands to register in `Main.commands()`:** `aisdlc.ingest.cli.IngestCommand`; `aisdlc.contract.cli.ContractCommand` (`pin`); `aisdlc.questions.cli.QuestionsCommand`; `aisdlc.guard.cli.GuardCommand`; under `check`: `aisdlc.contract.cli.CheckContractCommand` (`contract`), `aisdlc.questions.cli.CheckClarificationsCommand` (`clarifications`), and the engine's `check state`. Ingest and contract commands extend `aisdlc.ingest.cli.CommandBase`.
- **Services the engine uses:** `IngestService`, `DesignModel`, `FeatureResolver` (ingest); `ContractPin.verify()`, `ContractCheck.isUpToDate`, `readFindings` (contract); `QuestionService` (see its public methods: `nextDeveloperQuestion`, `answerRecordedSince`, `answersSinceLastRound`, `unexportedExternal`, `exitCheck`, `openRound`, `markStaleByChunk/Finding`) and `ClarificationsCheck.check` (questions); `GuardInstaller(Locations, Path jar)` with `install(repoRoot, GuardForm)` and `remove`, and `GuardState.write(repoRoot, run, webTools)` (guard). Read their sources.
- **Guards:** `start` installs the guards in the form `guards.form` names (`java` by default: `exec` of `java -jar <aisdlc.jar> guard --event preToolUse`). The engine writes `guard.json`'s run (with `agentStep` during an agent step) and `configurable.webTools` from config. No permission rules are written (they are not honoured on 1.0.96; Q-039).
- **CLI facts from the laptop checks (D-056):** agents are named with the plugin prefix (`aisdlc:griller`); `aisdlc step` runs with a long timeout (the driver says so); in `-p` mode, repo hooks load only with `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true` (the value `1` did not load them in the first eval run); always start the CLI with `--no-auto-update`; the Opus models are not available on the laptop's plan, so evals run on the tier models.
## Agreements added after WP5

- **Answers go through a file.** `ask.record` is `aisdlc questions answer <id> --text-file docs/aisdlc/<f>/answer-<id>.txt` (plus `--feature <f>` when several features exist). The driver writes the developer's words to that file with its file-creation tool, then runs the command; the jar reads the file (UTF-8, a byte-order mark and the final line breaks dropped) and deletes it. The file must be inside the feature folder. Reason: on a command line, PowerShell expands `$` inside double quotes and a `.cmd` shim expands `%...%`, so `--text` could change the words. `--text` stays for people typing in a terminal.
- **`step --after`** prints the next answer; drivers never need a plain `step` after it.
- **`human.command`** may hold placeholders in angle brackets for the developer to fill in.

## Watch (WP8; D-060)

`aisdlc watch` shows, live, what each agent of the repo's Copilot session is doing. It is read-only: it never writes under the Copilot folder, and it sends nothing anywhere. The reader is also the base for the UI's agent list in slice 1c, so keep it free of terminal concerns.

**Module and ownership.** New module `aisdlc-watch` (package `aisdlc.watch`, commands in `aisdlc.watch.cli`), depending on `aisdlc-core` only. `aisdlc-cli` depends on it and registers `WatchCommand`. WP8 also owns the small changes listed below in `aisdlc-guard` (the hook feed and the two subagent hooks) and `aisdlc-core` (`defaults.yaml` keys, a shared `ActivityFiles` class for paths and line shapes).

**Source 1: the CLI's session log** (checked on CLI 1.0.96, 2026-12-13). Each session has a folder `<copilotHome>/session-state/<sessionId>/` with:
- `workspace.yaml`: simple `key: value` lines, among them `id:` and `cwd:` (the session's working folder).
- `inuse.<pid>.lock` while a CLI process holds the session.
- `events.jsonl`: one JSON object per line, written as the session runs. Every object has `type`, `data`, `id`, `timestamp` (ISO-8601, UTC) and `parentId`. Types seen: `session.start` (`data.copilotVersion`, `data.sessionId`), `user.message`, `assistant.turn_start`, `assistant.message` (`data.content`, `data.parentToolCallId` when a subagent says it), `assistant.turn_end`, `tool.execution_start` (`data.toolCallId`, `data.toolName`, `data.arguments` object, `data.parentToolCallId`), `tool.execution_complete` (`data.toolCallId`, `data.parentToolCallId`, `data.success`, plus result or error fields: read them tolerantly), `subagent.started` (`data.toolCallId` = the `task` call that started it, `data.agentName` qualified like `aisdlc:griller`, `data.agentDisplayName`, `data.agentDescription`, `data.model`), `subagent.selected`, `subagent.completed` (`data.toolCallId`, `data.agentName`, `data.model`, `data.totalToolCalls` and more), `subagent.failed`, `permission.requested`, `permission.completed`, `hook.start`, `hook.end`, `session.usage_record`, `session.error`, `abort`, `session.shutdown`, and others. Unknown types and fields are ignored, and a malformed line is skipped.
- A subagent's tool calls and messages carry `parentToolCallId` = the `toolCallId` of its `subagent.started`. Nested subagents follow the same rule. Events with no parent belong to the main session (shown as `main`).
- A shell command's output arrives only in its `tool.execution_complete`; the file has no partial output.
- A subagent's brief arrives as a `user.message` with no `parentToolCallId` and `data.source` = `agent-<id>`; watch skips such messages (WP8 finding).

**Source 2: our own hooks** (the fallback, and the pointer to source 1).
- `GuardInstaller.install` also registers `subagentStart` and `subagentStop` hooks, marked `"aisdlc": true` like the `preToolUse` one, always as `exec` of `java -jar <aisdlc.jar> guard --event subagentStart|subagentStop` (when the jar path is unknown, they are left out). `remove` already removes every marked entry.
- On 1.0.96 their hook input has `sessionId`, `timestamp` (epoch ms), `cwd`, `transcriptPath` (the full path of that session's `events.jsonl`), `agentName`, `agentDisplayName`, `agentDescription`, and on stop also `agentId`, `agentType`, `stopReason`, `response`. `preToolUse` input has no `transcriptPath`.
- `aisdlc guard --event subagentStart|subagentStop` appends one line to `.aisdlc/local/activity/agents.jsonl`: `{"time","event","sessionId","agent","transcriptPath","stopReason"}` (never `response`). It prints nothing, never denies, and exits 0 even when it cannot write.
- In the `java` form, `guard --event preToolUse`, after deciding, appends `{"time","sessionId","tool","summary","decision"}` to `.aisdlc/local/activity/tools.jsonl`, only when the repo has `guard.json`. A failure to log never changes the decision or the exit code. When a feed file passes 2 MB it is renamed to `<name>.1.jsonl` (replacing the old one) and a new one is started.
- Only `summary` text goes into the feed (the same summary rules as below), never file contents.

**Finding the session** (`SessionFinder`):
1. `--session <id>`: that folder.
2. The newest line of `agents.jsonl` whose `transcriptPath` exists, when that session is live.
3. A scan of `<copilotHome>/session-state/*/workspace.yaml` for a `cwd` equal to the repo root or inside it (normalised, case-insensitive on Windows). A live session wins; among several, the newest `events.jsonl`. Read only `workspace.yaml` while scanning; open the chosen session's `events.jsonl` and nothing else.
- Live means an `inuse.*.lock` exists in the folder and no `session.shutdown` has been read.
- `<copilotHome>`: `--copilot-home`, else config `watch.copilotHome`, else the `COPILOT_HOME` variable if set (an assumption, not checked), else `<user.home>/.copilot`.
- `watch.source` (`auto`, `session-log` or `hooks`; default `auto`): `auto` uses the session log when found, else the hook feed. The hook feed shows tool calls, with agents marked from `agents.jsonl` by time order. Say in the output which source is used.

**Output.** One line per item, ASCII only, local time `HH:mm:ss`, then the agent label padded to a fixed width:
- `>> griller started (claude-sonnet-5.5)`; `<< griller finished: 14 tool calls, 3m 10s`; `!! griller failed: <reason>`.
- A tool call: `<tool>  <summary>`. Its completion is shown only when it failed (`FAILED <tool>: <first line of the error>`); with `--verbose`, every completion with its duration and the first line of its result.
- An agent's message: `says: <first 160 characters>`. The developer's prompt in the main session: `you: <first 120 characters>`.
- `permission.requested`: `waiting for your approval: <summary>`, then the outcome from `permission.completed` (read field names tolerantly).
- `session.shutdown`: `-- session ended`.
- **Summaries:** `create`, `edit`, `view` and similar: the path, relative to the session's `cwd` when inside it. `powershell` and other shells: `description` when present, else the command. `grep` and `glob`: the pattern (and path). `task`: `<agent_type>: <description>`. `skill`: its name. Other tools: the tool name and its first short text argument. Never print `file_text`, `new_str`, `old_str`, `content`, `prompt` or any other long argument. Cut every summary at 120 characters, and fold whitespace.

**Command:** `aisdlc watch [--agent <name>] [--list] [--session <id>] [--once] [--last <n>] [--verbose] [--json] [--copilot-home <dir>] [--source auto|session-log|hooks]`.
- Default: print the last `--last` items (default 20) of the repo's live session, then follow it (poll about every 500 ms; read only appended bytes; keep a partial last line until its newline arrives; start again from 0 if the file shrinks). When the session ends, wait for the next live session in the repo. Until Ctrl+C. With no live session at the start: say so, and wait.
- `--once`: print the last items of the newest session for the repo (live or not) and exit. Exit 2 if none is found.
- `--agent <name>`: only that agent's items (matches `agentDisplayName` or `agentName`, case-insensitive; `main` for the main session).
- `--list`: a table of the session's agents: label, qualified name, model, state (running, done, failed), tool calls, started, time taken. Exits.
- `--json`: one JSON object per item instead of text (fields: `time`, `agent`, `kind`, `tool`, `summary`, `ok`, `detail`).

**Classes** (suggested): `SessionLog` (reads or follows a file; sleep and clock injectable for tests), `ActivityModel` (folds raw events into agents and items), `Summaries`, `TextRenderer`, `SessionFinder`, `HookFeed` (reads the two feed files), `cli.WatchCommand`.

**Tests:** synthetic fixtures only, modelled on the shapes above. Never copy a real `events.jsonl` into the repo: real logs hold local paths and user names. Cover agent grouping (including nested), each summary rule (and that long arguments never appear), failure and verbose lines, permission lines, `--agent`, `--list`, `--json`, follow mode with a partial line written in two parts, a shrinking file, the session ending, finder order and the live rule, the hook feed (written by `guard`, read by `watch`), the installer adding and removing the two subagent hooks, and a guard decision that stays the same when the feed cannot be written. Add a `Main`-level smoke test of `watch --once` on a fixture.
