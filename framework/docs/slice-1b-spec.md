# Slice 1b build specification

Source of truth: `../../design.md` (approved; DD-1 to DD-25) and `../../decisions.md`. This file extends `slice-1a-spec.md`. Every rule and agreement there still holds unless a section here changes it by name. Where this file and the design disagree, the design wins; tell the lead.

Points marked **Proposed** are choices the design leaves open. The lead decides them; section 20 lists them all with their IDs (O-1 and so on).

**Slice 1b delivers** (design section 8):
- **Agents:** planner, builder, builder-opus, reviewer.
- **Skills:** `plan`, `build`, `review`, `open-pr`, plus `fix` for the phase-fix path (O-19).
- **Jar:**
  - the step engine for stages 6–11 and the `quick` mode (DD-24);
  - the phase-fix path (N-2), restack, and the PR stub with its hand steps (DD-18);
  - precheck recording, escalation, `review record`, `commit` and the AI trailers;
  - the effective contract and the generated contract-test setup (DD-22);
  - `check plan`;
  - the audit reports and `report --measures` (N-3);
  - `docs api` and `docs web` with the egress controls (DD-15, DD-21).
- **Hooks:** the guard rules for the planner, builder and reviewer steps, and for the locked documents.
- **Install:** `setup`, `doctor` (with `--probe`), `update`, packaging into three artefacts, `lint-kit`.
- CLI only. The UI is slice 1c. Section 17 fixes only the Java interfaces the UI will call.

**Done when:** the Order Status API is built from the sample design through stacked phase PRs (stubbed), with green contract tests validated against the effective contract (C1–C5 decided and listed), after installing through `setup` on a clean profile. Section 19 turns this into a run.

## 1. Rules for every builder

All 1a rules hold. Added for 1b:
- **No network in tests.**
  - git remotes are local bare repos (`git init --bare` in a temp folder).
  - HTTP tests use the JDK's `com.sun.net.httpserver.HttpServer`, bound to 127.0.0.1 on a free port.
  - Maven never runs in a unit test. Code that starts Maven, git push or the Copilot CLI goes through `aisdlc.core.ProcessRunner` (WP9), and tests pass a fake.
  - Integration tests that run a real Maven are tagged `it`, run only with `-Pit`, and run offline (`-o`) against the local Maven repository.
  - No test starts the Copilot CLI.
- **No new libraries.** Use the JDK for HTTP (`HttpURLConnection`), the test server, zip files, XML (Surefire reports, POMs) and processes. The only new build plugin is `maven-assembly-plugin`, for packaging (WP23).
- **Long processes** (Maven, git push and fetch, the CLI): always a timeout; on timeout kill the whole process tree (`ProcessHandle.descendants()`, then the process); stream output to a log file; never buffer it without a limit.
- **Never hold the state lock during a long process.** The state lock goes stale after 60 s. Maven runs take `.aisdlc/local/build.lock` instead (section 9).
- **The jar runs git and Maven itself.** The guards never see those calls. The jar may run what the guards refuse to agents (push, `reset`, `clean`), but only in the code paths this file names.
- **Code generated into services** (the contract-test setup) targets Java 25, Spring Boot 4.0.7 and JUnit 6. The jar itself stays Java 17.
- **Brief templates use only `{{name}}` placeholders.** Every placeholder an engine class supplies is listed in section 8.12. A rendered brief that still holds `{{` is a bug; the engine's end-to-end test checks it.

## 2. Layout and ownership

```text
framework/
  pom.xml                     modules and dependencyManagement for all new modules        WP9
  aisdlc-core/                + schema 2, TreeState, Trailers, ProcessRunner, UserHome     WP9
  aisdlc-plan/      NEW       plan.md model, writer, check plan, revise checks             WP10
  aisdlc-build/     NEW       precheck, test, Maven runner, reports, build logs            WP11
  aisdlc-contract/            + JSON Patch, deviations, effective contract, contract setup WP12
  aisdlc-vcs/       NEW       branches, push, restack, ADO adapter stub, PR commands       WP13
  aisdlc-report/    NEW       audit reports, PR descriptions, measures, report command     WP14
  aisdlc-docs/      NEW       docs api, docs web, allow list, fetch log                    WP15
  aisdlc-guard/               + 1b rules (GuardRules only; GuardState fields: WP9)         WP16
  aisdlc-engine/              + stages 6-11, quick mode, attempts, locks, fix path         WP17-WP21
  aisdlc-watch/               + build lines in `watch`                                     WP11
  aisdlc-questions/           + `set-status --differs|--as-assumed`                        WP18
  aisdlc-lint/      NEW       lint-kit                                                     WP23
  aisdlc-install/   NEW       setup, doctor, update                                        WP24
  aisdlc-probe/     NEW       doctor --probe and its checks                                WP25
  aisdlc-ui/        NEW       placeholder UI jar (slice 1c fills it)                       WP23
  aisdlc-dist/      NEW       the three artefacts                                          WP23
  aisdlc-cli/                 registers every command; depends on all modules              WP9 (pom), WP21 (Main)
  aisdlc-evals/               + build grader                                               WP26
  platform/
    plugin/agents/planner|builder|builder-opus|reviewer.agent.md                           WP22
    plugin/skills/plan|build|review|open-pr|fix/SKILL.md; next, start, status, drive.md    WP22
    templates/briefs/*.md (new and changed)                                                WP22
    templates/plan.md                                                                      WP10
    templates/contract-test/*                                                              WP12
    templates/audit-report.md, templates/pr-description.md                                 WP14
    instructions/platform.instructions.md, instructions/standards.instructions.md          WP22
    guards/guard.ps1, guards/test-vectors.json, guards/Test-Guard.ps1                      WP16
    platform.yaml                                                                          WP9
    compatibility.yaml  NEW                                                                WP23
    probes/validator-probe/  NEW (copied from spike/probes/validator-probe)                WP25
  evals/build/      NEW       build eval: skeleton service, fixtures, scripts              WP26
```

**Module dependencies:**
- `core` <- `plan` (also `questions`, for `ClarificationsDoc`); `core` <- `build` (also `contract`, for `OpenApiModel`); `core` <- `vcs`; `core` <- `docs`; `core` <- `lint`.
- `report` <- `core`, `plan`, `contract`, `questions`, `vcs`.
- `engine` <- everything above, plus 1a's modules.
- `install` <- `core`, `guard`, `lint`. `probe` <- `core`, `docs`, `install`.
- `cli` <- `engine`, `watch`, `docs`, `lint`, `install`, `probe`.
- `ui` has no dependency yet. `dist` depends on `cli` and `ui` (packaging only).

Java packages follow 1a: `aisdlc.<module>`, commands in `aisdlc.<module>.cli`.

**Shared files have one owner.** WP9 creates every new module's `pom.xml`, `package-info.java` and dependencies, and adds them to the parent and to `aisdlc-cli/pom.xml`, so no later package edits a POM it does not own. WP21 alone edits `Main.commands()` and `CheckCommand`'s subcommand list; each package names its command classes in this file (section 7), so WP21 can register them.

## 3. Paths and names

New paths, all relative to the repo root unless stated. WP9 adds a method for each to `aisdlc.core.Paths`.

| What | Path |
|---|---|
| Plan | `docs/aisdlc/<feature>/plan.md` |
| Plan review comments (before the plan PR; DD-7) | `docs/aisdlc/<feature>/reviews/plan.md` |
| Reviewer findings, phase N | `docs/aisdlc/<feature>/reviews/pN.json` (jar-owned) and `reviews/pN.md` (rendered, jar-owned) |
| Human PR comments for the fix path | `docs/aisdlc/<feature>/reviews/<short>-pr.md` |
| Audit reports | `docs/aisdlc/<feature>/reports/<short>.md` (jar-owned) |
| Quick-mode description | `docs/aisdlc/<feature>/description.md` (jar-written) |
| Deviation patches written by the griller | `docs/aisdlc/<feature>/deviation-patches.yaml` (O-1) |
| Service deviations | `docs/aisdlc/contract/deviations.yaml` (jar-owned) |
| Effective contract | `docs/aisdlc/contract/<name>.effective.yaml` (jar-owned, generated) |
| Choice text from the driver | `docs/aisdlc/<feature>/choice-<step id>.txt` (read and deleted by the jar, like 1a's answer files) |
| Precheck results | `.aisdlc/local/prechecks/<feature>/PC-0001.json` |
| Test runs | `.aisdlc/local/tests/<feature>/T-0001.json` |
| Build logs | `.aisdlc/local/logs/<feature>/<PC-or-T-id>.log`; pointer `.aisdlc/local/logs/current.json` |
| Build lock | `.aisdlc/local/build.lock` |
| PR title and description | `.aisdlc/local/pr-<feature>-<short>.md` |
| Rejected revise output | `.aisdlc/local/rejected/<feature>-<REV id>-plan.md` |
| Docs fetch log | `.aisdlc/local/docs-log.jsonl` |
| Attempt snapshots | git refs `refs/aisdlc/attempts/<work id>/<n>` (local only, never pushed) |
| User-level folder | env `AISDLC_USER_HOME`, else `%LOCALAPPDATA%\aisdlc` (`aisdlc.core.UserHome`) |

- `<short>` is the last segment of the branch: `plan`, `p1`, `p2`. So `reports/plan.md` (stage 7) and `reports/<branch>.md` (DD-18) name the same file.
- **Phase branches:** `<prefix>/<feature>/p<N>`. P1 branches from the plan branch; each later phase from the one below (DD-10).
- **IDs:** phases `P1`, `P2`; tasks `P1-T1`; revisions `REV-001`; review findings `RF-001` (unique in the feature); prechecks `PC-0001`; test runs `T-0001`; quick requirement `QR-01`.
- **Work IDs** name one thing attempts are counted for: a task (`P1-T2`), a phase's review fixes (`P1-review`), a phase fix (`P1-fix-1`), a report-mode violations fix (`P1-T2-violations`).

## 4. Configuration

New keys, with their defaults in `defaults.yaml` and `platform.yaml` (WP9):

```yaml
agents:
  plan: "aisdlc:planner"
  build: "aisdlc:builder"
  build-escalation: "aisdlc:builder-opus"
  review: "aisdlc:reviewer"
  late-answer: "aisdlc:griller"
checks:                          # stage keys, as Stages.name()
  plan: { blocking: false }
  plan-pr: { blocking: false }
  build: { blocking: false }
  review: { blocking: false }
  phase-pr: { blocking: false }
  finish: { blocking: false }
  coverage: { blocking: false }  # contract coverage (DD-22)
plan:
  attempts: 2                    # planner runs before the stage stops, like clarify
  phase: { maxTasks: 8 }         # phase sizing; check plan warns above it
build:
  attemptsPerAgent: 2            # 2 on the builder, then 2 on the escalation agent (DD-4)
  javaHome: ""                   # platform only: JDK 25 for the service build; empty = inherit JAVA_HOME
precheck:
  command: ["{mvnw}", "-B", "-ntp", "clean", "verify"]
  timeoutMinutes: 30
  inStep: true                   # false = the fallback of design section 9, item 13 (see 9.7)
test:
  command: ["{mvnw}", "-B", "-ntp", "test", "-Dtest={selector}", "-Dsurefire.failIfNoSpecifiedTests=false"]
  timeoutMinutes: 15
review:
  maxRounds: 3
contract:
  validatorVersion: "2.44.9"
  testPackage: ""                # empty = the @SpringBootApplication package + ".contract"
branches:
  remote: origin
network:
  route: java                    # java | powershell; written by doctor --probe (DD-25)
  docs: { maxChars: 60000, maxUrlLength: 300, maxRedirects: 5, timeoutSeconds: 20 }
teams: {}                        # <name>: { repo: <git url of the team kit> }   (O-13)
lint:
  maxLines: { skill: 60, agent: 250 }
guards:
  form: java                     # D-057; defaults.yaml said powershell in 1a (section 21)
```

**Platform-only keys** (read from `platform.yaml` and the probe layer only; elsewhere dropped with a warning):
- 1a's list, except that `network.docsGroups` is no longer platform-only. A team or repo may list groups; the effective list is `core` plus those groups (DD-21; O-9).
- Added: `build.javaHome`, `network.route`, `teams.*`, `lint.*`.

**The probe layer (O-10).** `doctor --probe` writes `<user home>\platform.local.yaml`. `Config.load` merges it right above `platform.yaml`, still at the platform level. Only these keys may appear there: `guards.form`, `network.route`, `watch.source`, `ui.runtime.*`, `ui.sdk`, `models.tiers.*`. Any other key in it is ignored with a warning.

## 5. State, schema 2

`FeatureState.SCHEMA` becomes 2. New top-level fields (WP9 adds the classes; the owning packages fill them):

```json
{
  "schema": 2, "mode": "full|understand|quick", "stage": 8,
  "phase": 1,
  "quick": { "description": "one line", "apiChange": true },
  "phases": [ { "id": "P1", "title": "...", "branch": "aisdlc/order-status/p1", "base": "aisdlc/order-status/plan",
                "baseCommit": "<sha of the base tip when p1 was created or last restacked>", "createdAt": "...",
                "review": { "rounds": 0, "lastRoundAt": null, "lastFixAt": null } } ],
  "work": { "P1-T2": { "kind": "task|contract-setup|review-fix|phase-fix|violations", "phase": "P1",
                       "startCommit": "...", "status": "open|done|stopped|by-hand|partial|superseded",
                       "failed": 1, "pendingCheck": null,
                       "attempts": [ { "n": 1, "step": "S-...", "agent": "aisdlc:builder", "model": "claude-sonnet-5.5",
                                       "issuedAt": "...", "reportedAt": "...", "result": "green|red|unchanged|outside-files|infrastructure|abandoned",
                                       "counted": true, "precheck": "PC-0003", "ref": "refs/aisdlc/attempts/P1-T2/1",
                                       "summary": "one line" } ],
                       "redRuns": ["T-0004"], "commit": "<sha>", "finishedBy": "aisdlc:builder" } },
  "prechecks": [ { "id": "PC-0003", "at": "...", "treeHash": "...", "result": "green|red|infrastructure", "counted": true, "work": "P1-T2" } ],
  "acceptedSkips": [ { "test": "Class#method", "reason": "...", "at": "...", "step": "S-..." } ],
  "documents": {
    "plan":           { "acceptedBlob": "<git blob id>", "lockedAt": "...|null" },
    "clarifications": { "acceptedBlob": "...", "lockedAt": "..." },
    "patches":        { "acceptedBlob": "...", "lockedAt": "..." },
    "pendingAgents": ["aisdlc:griller", "aisdlc:planner"]
  },
  "plan": { "attempts": 0, "commentsSha256": null,
            "revisions": [ { "id": "REV-001", "kind": "comments|late-answer|split|hand-edit", "reason": "...", "by": "developer|jar",
                             "question": "GQ-007", "task": "P1-T3", "at": "...", "added": [], "changed": [], "superseded": [] } ],
            "pendingRevise": { "id": "REV-002", "kind": "...", "reason": "...", "question": null, "task": null, "attempts": 0 } },
  "lateAnswers": { "processed": ["GQ-004"], "pending": ["GQ-009"] },
  "contract": { "name": "...", "pinnedSha256": "...", "checkedSha256": "...",
                "effectiveSha256": "...", "redUntil": { "task": "P2-T4", "since": "...", "reason": "late answer GQ-009" } },
  "prs": [ { "kind": "plan|phase", "phase": "P1", "branch": "...", "target": "...", "preparedAt": "...", "headCommit": "...",
             "file": ".aisdlc/local/pr-order-status-p1.md", "link": "...|null", "number": 101, "recordedAt": "...",
             "retargets": [ { "target": "main", "preparedAt": "...", "recordedAt": "..." } ],
             "merged": { "at": "...", "commit": "...", "by": "message|developer" }, "outcome": "as-is|minor|major|abandoned|null",
             "completedIntoPhaseBranch": false } ],
  "fix": { "phase": "P1", "n": 1, "commentsSha256": "...", "startedAt": "...", "returnTo": { "branch": "...", "stage": 9 } },
  "mechanical": { "kind": "precheck|test", "id": "PC-0004", "startedAt": "...", "pid": 1234 },
  "completedAt": null,
  "rebuiltAt": null
}
```

Rules:
- `prechecks` in the state is an index; the full result is the file in section 6.4. Keep the last 200 entries in the state.
- **Migration (O-17).** `StateStore.read` migrates a schema-1 file in memory: the new fields get empty values, and `schema` becomes 2 on the next write. The first migrating write keeps a copy, `<feature>.json.schema1.bak`.
- **Downgrade guard.** `StateStore` refuses to write over a file whose `schema` is higher than the jar's (exit 3, "written by a newer aisdlc; run `aisdlc update`"). This stops an older jar from dropping fields it does not know.
- `Engine.isComplete` (WP17): mode `understand` and stage 6 or more (as 1a), or modes `full` and `quick` and stage 12. `completedAt` is set when stage 11 is left.

## 6. File formats

### 6.1 `plan.md` (WP10)

The planner writes it from `templates/plan.md`; the jar parses it, ticks it and appends the revision log. Structure:

```markdown
# Plan: order-status

## Approach

- Option A: ...
- Option B: ...
- Chosen: A, because ...

## Phases

### P1: Contract tests and the order lookup

- [ ] P1-T1: Generate the contract-test setup
  - Kind: contract-setup
  - Files: pom.xml, src/test/**
  - Requirements: none
  - Relies on: none
  - Tests: none
- [ ] P1-T2: Status of a known order
  - Files: src/main/java/**/status/**, src/test/java/**/status/**
  - Requirements: FR-01, FR-02, FR-03
  - Relies on: C-001, D-001, A-002
  - Operations: getOrderStatus
  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered

## Deviations

| Deviation | Side | Handling | Tasks |
|---|---|---|---|
| D-001 | design | Build orderId; contract tests validate against the effective contract | P1-T2 |

## Risks

- ...

## Deferred and waived

| Item | Status | Reason | Agreed by |
|---|---|---|---|
| FR-08 | waived | Load testing is outside this build | developer |

## Revision log

None.
```

- **Phases:** `### P<n>: <title>` under `## Phases`, numbered from 1 with no gaps. An optional `Goal:` line may follow.
- **Tasks:** `- [ ] P<n>-T<m>: <title>` (unticked) or `- [x] ...` (ticked, only by the jar), then `  - Key: value` lines. Lists are comma-separated.

| Key | Required | Values |
|---|---|---|
| `Kind` | no | `code` (default) or `contract-setup` |
| `Files` | yes | paths or globs, forward slashes, relative, no `..`, never under `docs/aisdlc/` or `.aisdlc/` |
| `Requirements` | yes | FR IDs from `clarifications.md` (`QR-01` in quick mode), or `none` |
| `Relies on` | yes | `C-`, `D-`, `A-` IDs from `clarifications.md`, or `none` |
| `Operations` | no | operationIds, or `METHOD /path` |
| `Tests` | yes | test classes or `Class#method` (Surefire selector form), or `none` for `contract-setup` |
| `Revision` | in revise runs | the `REV-` ID of the run that added or changed the task |
| `Superseded by` | split only | task IDs that replace it; the task then counts as closed |
| `Finished by` | jar only | `aisdlc:builder`, `aisdlc:builder-opus` (or the configured agents), `developer`, `partial` |

- **The revision log** is written by the jar only: `### REV-001: <date> <kind>` with `- Reason:`, `- Asked by:`, `- Added:`, `- Changed:`, `- Superseded:` lines.
- **`PlanWriter`** changes only the bytes it must: the box of one task line, one `Finished by` line, or the appended log entry. A round-trip test proves the rest of the file is unchanged.

**`check plan`** (`aisdlc check plan [--feature f] [--json]`; stage 6 exit check). Failure codes:

| Code | Failure |
|---|---|
| `structure` | title, `## Approach` with a `Chosen:` line, `## Phases`, `## Deviations`, `## Risks`, `## Deferred and waived` or `## Revision log` missing |
| `phase-numbering` | phases not numbered 1..n; a task ID whose prefix is not its phase |
| `task-key` | a required key missing, or an unknown `Kind` |
| `task-duplicate` | a task ID used twice |
| `files` | `Files` empty, absolute, with `..`, or under the feature or `.aisdlc` folders |
| `requirement-uncovered` | a requirement named by no task and not deferred or waived |
| `requirement-unknown` | a task names an ID that `clarifications.md` does not have |
| `relies-unknown` | `Relies on` names an item `clarifications.md` does not have |
| `deviation-unhandled` | a deviation missing from `## Deviations`, or its `Side` differs from `clarifications.md` |
| `deviation-no-task` | a deviation no task relies on, unless it is deferred or waived |
| `contract-setup-first` | contract tests not `off`, the service has no setup (section 10.5), and `P1-T1` is not `Kind: contract-setup` |
| `operation-uncovered` | an operation of the effective contract (pinned when tests are `off`) named by no task |
| `tests-missing` | `Tests: none` on a `code` task |
| `tests-name` | a `Tests` entry is not a class name (simple or qualified, `$` for nested) or `Class#method`, so the jar could never match it (A-27) |
| `phase-size` | a phase above `plan.phase.maxTasks` tasks |
| `quick-one-phase` | quick mode with more than one phase |

Like every exit check, it warns by default (DD-8). In quick mode with no clarifications, the requirement list is `QR-01` and there are no deviations.

### 6.2 Deviation patches and the effective contract (WP12)

**`docs/aisdlc/<feature>/deviation-patches.yaml`**, written by the griller (O-1):

```yaml
patches:
  - deviation: D-001
    locations:
      - /components/schemas/OrderStatus/properties/orderNumber
      - /components/schemas/OrderStatus/properties/orderId
      - /components/schemas/OrderStatus/required
      - /paths/~1v1~1orders~1{orderNumber}~1status
      - /paths/~1v1~1orders~1{orderId}~1status
    ops:
      - { op: move, from: /components/schemas/OrderStatus/properties/orderNumber, path: /components/schemas/OrderStatus/properties/orderId }
      - { op: test, path: /components/schemas/OrderStatus/required/0, value: orderNumber }
      - { op: replace, path: /components/schemas/OrderStatus/required/0, value: orderId }
      - { op: move, from: "/paths/~1v1~1orders~1{orderNumber}~1status", path: "/paths/~1v1~1orders~1{orderId}~1status" }
```

**`docs/aisdlc/contract/deviations.yaml`**, written only by the jar. Entries are keyed by `<feature>/<deviation id>` (O-34) and sorted by key, with one blank line between entries, so two features' additions rarely touch the same lines:

```yaml
schema: 1
contract: orders-api
deviations:
  order-status/D-001:
    feature: order-status
    clarification: D-001
    title: "Field orderId; the contract has orderNumber"
    findings: [F-001]
    question: GQ-003
    owner: "API designers"
    side: design                 # design | assumption
    answer: "developer, in chat" # the answer's source, or "assumption"
    status: active               # active | incorporated | conflict
    acceptedAt: "..."
    acceptedStep: "S-..."
    locations: [ ... ]
    ops: [ ... ]
```

**`docs/aisdlc/contract/<name>.effective.yaml`**: the pinned file with every `active` entry's ops applied in key order. Written by Jackson YAML, after this header:

```text
# Generated by aisdlc contract effective. Do not edit.
# pinned: <name>.yaml sha256 <hex>; deviations.yaml sha256 <hex>
# applied: order-status/D-001, order-status/D-005
```

It is written even when no entry is active (then it equals the pinned file), so the tests always read one path. Not written when `contract.tests` is `off`.

### 6.3 Review findings (WP20)

`docs/aisdlc/<feature>/reviews/p1.json` (jar-owned) and its rendering `reviews/p1.md`:

```json
{ "schema": 1, "phase": "P1",
  "rounds": [ { "n": 1, "at": "...", "step": "S-...", "agent": "aisdlc:reviewer", "base": "<sha>", "head": "<sha>", "treeChanged": false } ],
  "findings": [ { "id": "RF-001", "round": 1, "severity": "blocking|non-blocking", "title": "...", "detail": "...", "task": "P1-T2",
                  "proof": { "kind": "test|reference", "testRun": "T-0007", "selector": "OrderStatusContractTest#unknownOrder",
                             "file": "src/main/java/.../StatusMapper.java", "line": 42, "against": "FR-03" },
                  "status": "open|resolved",
                  "history": [ { "round": 2, "status": "resolved", "by": "reviewer|jar", "note": "...", "at": "..." } ] } ] }
```

### 6.4 Precheck results, test runs and build logs (WP11)

**`.aisdlc/local/prechecks/<feature>/PC-0003.json`:**

```json
{ "id": "PC-0003", "at": "...", "feature": "order-status", "branch": "...", "head": "<sha>", "treeHash": "<git tree id>",
  "by": "step|command|pending-check", "counted": true, "work": "P1-T2", "attempt": 2, "step": "S-...", "forced": false,
  "result": "green|red|infrastructure",
  "failure": { "kind": "compile|test|contract|skipped|missing|pom-repository|pom-tests|effective-contract|no-tests|timeout|dependency|jvm|wrapper|unknown",
               "summary": "one line", "excerpt": "at most 80 relevant lines" },
  "maven": { "command": ["mvnw.cmd", "-B", "-ntp", "clean", "verify"], "javaHome": "...", "exitCode": 1, "durationMs": 81234,
             "log": ".aisdlc/local/logs/order-status/PC-0003.log" },
  "tests": { "run": 31, "failed": 1, "errors": 0, "skipped": 0,
             "passed": ["pkg.Class#method"], "failedTests": [ { "id": "...", "message": "first line" } ],
             "skippedTests": [], "missingTests": [] },
  "contract": { "mode": "on|report|off", "file": "docs/aisdlc/contract/orders-api.effective.yaml", "calls": 12,
                "violations": [ { "operation": "GET /v1/orders/{orderId}/status", "status": 200, "test": "...", "message": "..." } ],
                "uncoveredOperations": [], "uncoveredResponses": ["GET /v1/orders/{orderId}/status 404"] },
  "pom": { "addedRepositories": [], "testConfigChanges": [] } }
```

**`.aisdlc/local/tests/<feature>/T-0007.json`:** `{ "id", "at", "selector", "expectFail", "treeHash", "branch", "work", "step", "result": "green|red|infrastructure", "tests": [ { "id", "status": "passed|failed|error|skipped", "message" } ], "log", "durationMs", "warning" }`.

**Build logs.** Maven's output goes line by line to `.aisdlc/local/logs/<feature>/<id>.log`, flushed per line, as it runs (D-060). While a run is going, `.aisdlc/local/logs/current.json` holds `{ "id", "kind": "precheck|test", "feature", "file", "startedAt", "pid" }`; it is deleted at the end.

**Contract calls**, written by the generated recorder in the service (section 10.5), one JSON line per validated call, in `target/aisdlc/contract-calls.jsonl` of each module:

```json
{"method":"GET","path":"/v1/orders/A-1001/status","status":200,"valid":true,"violations":[],"test":"pkg.OrderStatusContractTest#knownOrder"}
```

### 6.5 PR files (WP13, WP14)

`.aisdlc/local/pr-<feature>-<short>.md`: the first line is the title; the rest is the description, ready to paste. Rendered from `templates/pr-description.md`:
- what the PR covers: the phase's tasks with IDs, or the plan's phases for the plan PR;
- the AI marker (`AI-Assisted: yes`) and the task list with the agent that finished each task (R-14);
- the assumptions relied on: blocking ones carried as assumptions first, with stakes (N-21);
- the contract deviations: every difference between the effective and the pinned contract, with its owner and side;
- the contract-test mode, the coverage warnings and, in `report` mode, the violations;
- what changed in the plan and the clarifications since the PR below, from the revision log (DD-20);
- "red until P2-T4" when set (N-19);
- the stack rule: the target is the branch below; never complete it into a phase branch (DD-10).

### 6.6 Audit report `reports/<short>.md` (WP14)

Rendered from `templates/audit-report.md`. Sections, in order:
1. **Header:** feature, branch, base, mode, contract-test mode, framework version, team kit commit (`git rev-parse HEAD` in the team kit, or `none`), generated at.
2. **Tasks:** ID, title, finished by, attempts, escalated (yes or no), commit.
3. **Attempts and escalations:** each attempt with its agent, model, result and precheck ID.
4. **Overrides and skipped stages**, and accepted skipped tests with their reasons.
5. **Plan revisions:** the revision log entries that touch this branch's tasks.
6. **Assumptions relied on**, blocking ones first.
7. **Contract deviations:** pinned versus effective, with owners.
8. **Requirement-to-test map** for QA: requirement, tasks, tests, and each test's status in the branch's last green precheck.
9. **Review:** rounds, findings by severity, how each was resolved.
10. **Rework after the PR opened** (fix-path commits), when the report is refreshed (N-23).
11. If the state was rebuilt (`rebuiltAt`): "attempt counts and timestamps before <date> are lost" (DD-9).

### 6.7 Measures (WP14)

`aisdlc report --measures [--json] [--export <file>]`. `--export` writes this JSON to the named file (O-40):

```json
{ "schema": 1, "feature": "order-status", "generatedAt": "...", "mode": "full", "contractTests": "on", "rebuilt": false,
  "skippedStages": [ { "stage": 1, "reason": "..." } ],
  "leadTime": { "start": "...", "end": "...|null", "totalMinutes": 0, "agentMinutes": 0, "handPrMinutes": 0, "waitingMinutes": 0, "otherMinutes": 0 },
  "prs": [ { "kind": "phase", "branch": "...", "number": 102, "preparedAt": "...", "recordedAt": "...", "mergedAt": "...|null",
             "outcome": "minor|null", "agentMinutes": 0, "handMinutes": 0, "waitingMinutes": 0,
             "commitsAfterOpen": { "agent": 1, "human": 2, "linesAgent": 14, "linesHuman": 30 } } ],
  "counts": { "findings": 5, "questions": 13, "questionsByAnswerer": { "developer": 9, "ba": 3, "api-designer": 1 },
              "attempts": 9, "failedAttempts": 2, "escalations": 1, "overrides": 1, "revisions": 1,
              "reviewRounds": 3, "reviewFindings": 4, "docsFetches": 6, "handTasks": 0, "partialTasks": 0, "stops": 0 },
  "tasks": [ { "id": "P1-T2", "finishedBy": "aisdlc:builder", "attempts": 1 } ] }
```

- **Agent minutes:** from each agent step's `step.issued` to its `step.reported` in the history.
- **Hand PR minutes:** `preparedAt` to `recordedAt`, plus each retarget's.
- **Waiting minutes:** `recordedAt` to `merged.at`.
- **Other minutes:** the rest of the lead time.
- **Commits after open:** commits on the branch after `headCommit` and up to the merge (or the branch tip). A commit with an `AI-Assisted` trailer counts as agent work; one without counts as human (N-3).

### 6.8 Docs fetch log (WP15)

`.aisdlc/local/docs-log.jsonl`, one line per call, never containing page text:

```json
{"at":"...","kind":"web","feature":"order-status","step":"S-...","url":"...","finalUrl":"...","redirects":1,"status":200,"chars":8123,"result":"ok|refused|error","reason":"..."}
{"at":"...","kind":"api","feature":null,"artifact":"com.fasterxml.jackson.core:jackson-databind","version":"2.x","class":"...","result":"ok"}
```

### 6.9 `guard.json` additions (WP9 writes them; WP16 reads them)

`schema` stays 1; the new fields are optional, so a 1a reader still works:

```json
"agentStep": { "agent": "aisdlc:builder", "role": "griller|planner|builder|reviewer", "stage": 8, "feature": "order-status",
               "work": "P1-T2", "locked": ["plan.md", "clarifications.md", "deviation-patches.yaml"], "unlocked": [] }
```

- `role` is set by the engine from the stage's purpose, not from the agent's name, so a team's own agent (`agents.build: team-x:coder`) gets the builder rules (O-37).
- `locked` lists the feature documents locked now; `unlocked` lists those this run may edit (a revise or late-answer run).

### 6.10 Install, probe, compatibility and lint files

- **`<user home>\install.json`** (WP24):
  ```json
  { "schema": 1, "version": "0.1.0", "platformHome": "...", "jar": "<user home>\\bin\\aisdlc.jar", "installedAt": "...",
    "source": "image|from|maven",
    "team": { "name": "x", "dir": "...", "repo": "<url>", "tag": "v1.2.0", "commit": "...", "plugin": "team-x" },
    "plugins": [ { "name": "aisdlc", "folder": "<user home>\\plugins\\aisdlc", "mode": "installed|directory-settings", "at": "..." } ],
    "copilot": { "path": "...", "version": "1.0.96" } }
  ```
- **`<user home>\repos.json`** (appended by `start`, WP17): `{ "repos": [ { "path": "...", "addedAt": "..." } ] }`. Used by `update` (O-16).
- **`<user home>\probe\<yyyyMMdd-HHmmss>\results.json`** and `results.md` (WP25):
  ```json
  { "schema": 1, "at": "...", "version": "0.1.0",
    "checks": [ { "id": "7", "title": "...", "mode": "auto|model-calls|manual|ui", "status": "pass|fail|skipped|manual|info",
                  "evidence": "short text, no host or user names", "settings": { "guards.form": "java" } } ],
    "written": { "file": "...platform.local.yaml", "settings": { } } }
  ```
- **`platform/compatibility.yaml`** (WP23):
  ```yaml
  release: 0.1.0
  copilotCli: ["1.0.96"]
  sdk: { legacy: "com.github:copilot-sdk-java:1.0.34", current: "com.microsoft:copilot-sdk:2.0.12" }
  protocols: { legacy: [2, 3], current: [4] }
  java: { tool: 17, service: 25 }
  springBoot: "4.0.7"
  validator: "2.44.9"
  ```
- **`lint-budget.json`** in a kit's root (WP23): `{ "files": { "skills/plan/SKILL.md": 40, "agents/builder.agent.md": 180 } }`.

## 7. Commands

New and changed commands, with the class that holds each. Human-only ones (DD-5) are marked **H**.

| Command | Class (owner) | Notes |
|---|---|---|
| `start <f> --mode quick --description-file <file> --api-change yes\|no` | `engine.cli.StartCommand` (WP17) | section 8.10 |
| `step ... --after <id> --token <t> [--choice <v>] [--text-file <f>]` | `engine.cli.StepCommand` (WP17) | section 8.1 |
| `check plan` | `plan.cli.CheckPlanCommand` (WP10) | registered under `check` by WP21 |
| `plan revise [--split <task>] [--reason <r>]` **H** | `engine.cli.PlanCommand` (WP18) | DD-20 |
| `state accept-edit <file> --reason <r>` **H** | `engine.cli.StateCommand` (WP18) | O-4 |
| `state rebuild` | `engine.cli.StateCommand` (WP18) | O-18 |
| `questions set-status <id> <s> [--differs\|--as-assumed]` | `questions.cli.SetStatusCommand` (WP18) | sets `answer.vsAssumption` only when it is empty |
| `questions answer` / `import` | wrapped by `engine.cli.QuestionsImpact` (WP18) | after `--vs-assumption different`, prints the tasks and PRs built on it (DD-11) |
| `precheck [--force]` | `build.cli.PrecheckCommand` (WP11) | `--force` **H** |
| `test [<selector>] [--expect-fail]` | `build.cli.TestCommand` (WP11) | never counted |
| `task done <task> [--by-hand]` | `engine.cli.TaskCommand` (WP19) | `--by-hand` **H** |
| `task reset <task>` | `engine.cli.TaskCommand` (WP19) | O-49 |
| `review record ...` | `engine.cli.ReviewCommand` (WP20) | section 8.6 |
| `commit [--message <m>]` | `engine.cli.CommitCommand` (WP20) | DD-4 |
| `pr open --kind plan\|phase [--phase pN]` | `engine.cli.PrOpenCommand` (WP21) | added under `pr` by WP21 |
| `pr record <n> [--branch <b>] [--retargeted]` **H**; `pr merged <n> [--outcome as-is\|minor\|major\|abandoned]` **H**; `pr status [--no-fetch]`; `pr retarget [--branch <b>]` | `vcs.cli.PrCommand` (WP13) | DD-18 |
| `restack [--onto <target>]` | `vcs.cli.RestackCommand` (WP13) | DD-10 |
| `fix --phase <pN> [--comments <file>]` | `engine.cli.FixCommand` (WP21) | N-2 |
| `contract effective` | `contract.cli.ContractCommand` (WP12) | DD-22 |
| `contract setup [--module <dir>]` | `contract.cli.ContractCommand` (WP12) | section 10.5 |
| `report [--measures] [--json] [--export <file>]` | `report.cli.ReportCommand` (WP14) | N-3 |
| `docs api <group:artifact[:version]> [<class>]`; `docs web <url>` | `docs.cli.DocsCommand` (WP15) | DD-21 |
| `lint-kit [<dir>] [--team] [--json] [--update-budget]` | `lint.cli.LintKitCommand` (WP23) | |
| `setup --team <name> [--kit-url <url>] [--from <dir>] [--standards]` | `install.cli.SetupCommand` (WP24) | |
| `doctor [--json]` | `install.cli.DoctorCommand` (WP24) | `--probe` delegates to WP25's `ProbeRunner` |
| `update [--version <v>] [--from <dir>]` | `install.cli.UpdateCommand` (WP24) | |

- Exit codes and `--json` are as in 1a. `precheck` exits 0 when green, 1 when red or on an infrastructure failure (the output and the JSON say which), and 3 when refused (lock held). `test` uses the same codes; with `--expect-fail`, a red run exits 0, and a green run exits 1 with a warning.
- **Agents may run** (section 14): the griller `questions add|set-status`, `status`, `config get`, `docs`; the planner `status`, `config get`, `docs`, `questions add`; the builder `test`, `docs`, `questions add`, `status`, `config get`; the reviewer `test`, `docs`, `review record`, `status`, `config get`. All of them may also run `step` (token-gated) and help.

## 8. The step engine: stages 6–11 and the quick mode

### 8.1 Answer JSON additions (WP17)

1a's fields stay. Added fields (absent when not used):

```json
{ "kind": "agent", "agent": { "name": "aisdlc:builder", "model": "claude-sonnet-5.5", "brief": "...",
                              "role": "builder", "work": "P1-T2", "attempt": 3, "of": 4, "escalated": true, "reason": "for revise runs" },
  "progress": { "phase": "P1", "tasksDone": 1, "tasksTotal": 4 } }

{ "kind": "ask", "ask": { "type": "patch|files|tests",
                          "prompt": "Accept the contract patch for deviation D-001?",
                          "detail": "the plain difference, or the file list, or the test list",
                          "choices": [ { "value": "accept", "label": "Accept" },
                                       { "value": "reject", "label": "Reject, and say why", "needsText": true } ],
                          "report": "aisdlc step --after <id> --token <token> --choice <value> [--text-file docs/aisdlc/<f>/choice-<id>.txt]" } }

{ "kind": "human", "human": { "action": "open-pr", "command": "aisdlc pr record <number>",
                              "pr": { "branch": "...", "target": "...", "link": "...|null", "title": "...", "descriptionFile": "..." } } }

{ "kind": "stop", "reason": "...", "stop": { "kind": "attempts-exhausted|infrastructure|review-rounds|hand-edit|invalid-result|check-failed|conflict",
                                             "work": "P1-T2", "options": ["aisdlc plan revise --split P1-T2", "aisdlc task done P1-T2 --by-hand"] } }
```

- `ask.type` absent means 1a's question ask. The question shape is unchanged and is still recorded with `questions answer`.
- **Choices are reported with `--after` (O-2).** `--choice <value>` must be one of the answer's choices. A choice with `needsText` also needs `--text-file`: a file inside the feature folder, which the driver writes with its file tool, and which the jar reads (UTF-8; BOM and final line breaks dropped) and deletes. Without the token the report is refused, so an agent cannot accept on the developer's behalf.
- New `human.action` values: `open-pr`, `restack`, `retarget`, `run-precheck` (section 9.7), `resolve-conflict`, `switch-back`.

### 8.2 Engine structure (WP17)

`StepEngine` becomes a dispatcher. 1a's behaviour for stages 0–5 must not change; its tests stay green.

```java
interface StageHandler {                       // one per stage
    int stage();
    Answer decide(StepContext ctx);            // may run mechanical steps first
    String afterAgent(StepContext ctx, OpenStepView step, AfterReport report);   // null, or a problem text (stop invalid-result)
    void afterChoice(StepContext ctx, OpenStepView step, AfterReport report);    // validate and record a choice
    List<String> exitCheck(String feature, FeatureState s);
    void onAbandon(StepContext ctx, OpenStepView step, boolean adopt);
}
interface StepInterceptor { Optional<Answer> before(StepContext ctx); }          // cross-stage checks (8.3)
record AfterReport(String choice, String text, String reportedModel) { }         // reportedModel: UI only
```

- WP17 moves 1a's stage code into `StartStage` ... `ClarifyStage` and creates stub classes for the later packages, each returning `stop` "built in a later package": `PlanStage`, `ClarifyPatches`, `DocumentLocks`, `ReviseRuns`, `LateAnswers`, `RaisedQuestions` (WP18); `BuildStage` (WP19); `ReviewStage` (WP20); `PlanPrStage`, `PhasePrStage`, `FinishStage`, `FixPath` (WP21). Each later package owns and replaces its own files.
- **`AttemptLoop`** (WP17) holds the attempt rules of section 8.5 for every work kind. It uses a `CheckRunner` interface, which WP19 binds to the precheck, so WP17 needs nothing from `aisdlc-build`.
- `Briefs.write(String template, String feature, Map<String,String> extra)` adds the extra placeholders to 1a's common ones. `Briefs.instructions()` also inlines `instructions/standards.instructions.md` after the platform file, with its front matter dropped (O-14).

### 8.3 What `step` checks first, in order

After 1a's handling of an open step and of expired leases:
1. **A mechanical step is running** (`mechanical` set, its process alive): exit 3, "a precheck has been running since ...". A dead process clears the marker.
2. **A reported agent step has a pending check** (`work.<id>.pendingCheck`): run it now. This resumes a `step --after` that the CLI cut off.
3. **A locked document changed outside a jar-opened run** (section 8.9): `stop` `hand-edit`.
4. **A fix is pending** (`fix` is set): the fix path (section 8.8).
5. **Late answers are pending** (section 8.9): a griller run, then a revise run if needed.
6. **A revise run is pending:** the planner revise run.
7. **Questions raised since stage 5:** an open developer question not yet asked gets an `ask` (1a's shape); BA and API-designer questions not yet exported get a `human` `export-questions`.
8. **The stage's handler.**

Before every `agent` answer, 1a's two checks still run (N-10): the tree is clean apart from the feature and contract folders, and the branch is the one expected. The expected branch is the plan branch in stages 0–7, the current phase's branch in stages 8–10, and the plan branch throughout quick mode.

### 8.4 Per stage

| Stage | `step` answers |
|---|---|
| 5 clarify (extended) | 1a's loop, then, when `contract.tests` is not `off` (`ClarifyPatches`, WP18): validate `deviation-patches.yaml` (section 10.2). A refused patch is a failure for the next clarify attempt. Then `ask` type `patch` for each patch not yet accepted. A rejection, with its reason, is a failure for the next attempt. When all are accepted: write `deviations.yaml` and the effective contract, then `done`. **Exit check adds:** every `Side: design` deviation has a patch; every patch applies cleanly to the pinned contract; every patch is accepted. |
| 6 plan | 1. No `plan.md`: copy `templates/plan.md`, then `agent` planner (brief `plan`). 2. `check plan` fails and `plan.attempts` < 2: `agent` planner with the failures. 3. It still fails after 2 attempts: `stop` `check-failed`. 4. Before the plan is locked, if `reviews/plan.md` changed since the last planner run (its hash, O-39): `agent` planner with the comments. 5. Otherwise `done`. **Exit check:** `check plan`. |
| 7 plan-pr | 1. Not prepared: the mechanical PR steps (section 8.7) on the plan branch; lock `plan.md`; `human` `open-pr`. 2. Prepared, not recorded: the same `human` answer again. 3. Recorded: `done`. **Exit check:** PR number recorded. |
| 8 build (phase N) | 1. The phase branch is missing: create it from the tip of the branch below and switch to it (tree clean), recording `baseCommit`. 2. The next task of the phase, in plan order, that is not ticked or superseded; none left: `done`. 3. `Kind: contract-setup`: run `contract setup` (section 10.5), then a precheck that is not counted. Green: tick and commit. Red or infrastructure: `stop`. 4. Otherwise the attempt loop (section 8.5). **Exit check:** every task of the phase ticked or superseded; contract coverage of the phase's operations, or of all operations in the last phase (N-17). Coverage failures are listed but block only with `checks.coverage.blocking: true`. |
| 9 review (phase N) | The review loop (section 8.6). **Exit check:** at least one reviewer round has run on the phase, and no blocking finding is open (A-28). |
| 10 phase-pr | Like stage 7, on the phase branch, targeting the branch below (quick mode: `branches.base`). **Exit check:** PR number recorded. |
| 11 finish | Prints the audit summary (`report`). `done` when the plan (in full mode) and every phase have a PR number; the message names `aisdlc report --measures`. **Exit check:** every phase has a PR. |

### 8.5 Attempts, escalation, saving and restoring the tree (WP17's `AttemptLoop`; used by WP19–WP21)

- **Which agent:**
  - fewer than `build.attemptsPerAgent` (2) counted failures: `agents.build`;
  - fewer than twice that: `agents.build-escalation`, with `escalated: true`;
  - otherwise `stop` `attempts-exhausted`. For a task the options are `plan revise --split <task>` and `task done <task> --by-hand`; for fixes, finishing by hand and `aisdlc commit`.
- **First attempt:** `startCommit` = HEAD.
- **The brief** carries the previous attempt's summary:
  - `git diff --stat <start> <attempt ref>`;
  - at most 200 lines of the diff;
  - the precheck's failure summary and excerpt.
- **After the report** (`--after`, or `--abandon --adopt`):
  1. Set `pendingCheck`.
  2. **No change.** The tree hash (section 9.2) equals `startCommit`'s: result `unchanged`, counted (N-1). Nothing is saved.
  3. **Only unlisted files changed.** For a task, if no changed file matches its `Files` globs: `ask` type `files`. Accept: go on. Reject: `outside-files`, counted, saved and restored.
  4. **Run the precheck**, counted.
     - Infrastructure: `stop` `infrastructure`, not counted. The tree stays as it is and `pendingCheck` stays set, so the next `step` runs the check again. `task reset` drops the attempt instead.
     - Red for any reason other than those in item 5: counted. The attempt is saved and the tree restored.
  5. **Red only because of skipped tests, missing tests or test-configuration changes** not accepted before (section 9.4): `ask` type `tests`. Accept with a reason: recorded in `acceptedSkips`, and the result counts as green. Reject: the attempt counts as red, is saved, and the tree is restored.
  6. **Green:**
     - a task: `task done` (tick, `Finished by`, commit with trailers);
     - a fix: `commit`.
  7. **Report-mode violations** (N-22). In `report` mode, violations on the task's operations open one extra attempt, `<task>-violations`, after the task's commit, with the violations in the brief. It is never counted. Green: `commit`. Red: restore to the task commit.
- **Saving an attempt.**
  - `TreeState.snapshot` builds a temporary index from HEAD plus every change outside the feature folder, untracked files included and ignored files left out.
  - `git commit-tree` makes a commit with `startCommit` as parent.
  - `git update-ref refs/aisdlc/attempts/<work>/<n>` points at it.
- **Restoring the tree.**
  - `git restore --source=<start> --staged --worktree -- . ":(exclude)docs/aisdlc/<feature>"`;
  - then `git clean -fdq -- . ":(exclude)docs/aisdlc/<feature>"`. Ignored files stay.
  - The feature folder is never touched, so questions raised during the attempt survive.
- **Counting:**
  - only the precheck the loop runs after an agent attempt counts;
  - a precheck on an unchanged tree reuses the earlier result and is not counted twice;
  - `--expect-fail` runs are kept in `redRuns` as evidence and are never counted (R-6).
- **Trailers** come from the green attempt's agent and model (section 11.1).

### 8.6 The review loop (WP20)

- **A reviewer round** starts when no round has run yet, or when a fix was committed after the last round. If rounds < `review.maxRounds`: `agent` reviewer (brief `review`). Otherwise: `stop` `review-rounds`.
- **After the reviewer:**
  - Read `reviews/pN.json`. Proofs were checked when they were recorded (below).
  - If the tree changed during the review, save it under `refs/aisdlc/attempts/P<n>-review-round-<r>/1`, restore it, and set `treeChanged` (O-23).
  - **No open blocking finding:** `done`.
  - **Open blocking findings:** a fix attempt on work `P<n>-review` (brief `review-fix`).
- **After a green fix commit:**
  - the jar runs each open blocking finding's proving test again (`aisdlc test <selector>`, not counted). A test that now passes resolves its finding (`by: jar`);
  - then the next reviewer round.
- **A red fix attempt** counts and is restored. The next step is another fix attempt in the same round (O-5). A blocking finding that survives the next round also counts as a failed fix attempt (DD-4, N-7).
- **`review record`** (reviewer only, by the guard):
  ```text
  aisdlc review record --severity blocking|non-blocking --title <t> --detail <d> [--task <id>]
                       (--test-run <T-id> | --ref <file>:<line> --against <FR-xx|C-xxx|D-xxx|A-xxx|Pn-Tm>)
  aisdlc review record --finding <RF-id> --status open|resolved --note <n> [--test-run <T-id>]
  ```
  The jar refuses a finding without proof (R-26):
  - a test run must exist, be red, and have run on the current tree;
  - a reference needs an existing file, a line within its length, and an ID that exists in `clarifications.md` or `plan.md`.

  The phase comes from the open step. Each call renders `reviews/pN.md` again.

### 8.7 PR stages (WP21; uses WP13 and WP14)

The mechanical steps of stages 7 and 10, inside `step`:
1. **Commit pending documents.** Pending changes in the feature folder and the contract folder are committed as `<feature>: documents`.
   - The engine (WP17) adds an agent to `documents.pendingAgents` whenever a griller or planner step is reported.
   - When `documents.pendingAgents` is not empty, the commit carries the AI trailers, with one `AI-Agent:` line per agent and `AI-Task: docs`. The list is then cleared.
   - Otherwise there is no trailer: the changes were the developer's, such as recorded answers.
2. **Commit the audit report.** Render `reports/<short>.md` and commit it as `<feature>: audit report <short>`, with no AI trailer: the jar wrote it.
3. **Push** the branch (`git push -u <branches.remote> <branch>`). A push failure answers `stop` `infrastructure` with git's message.
4. **Write the PR file** and build the link (section 11.3). Record `prs[]` with `preparedAt` and `headCommit`.
5. **Answer `human` `open-pr`.**

`pr open` runs the same steps, for the `open-pr` skill or by hand. In stage 7 the plan lock starts at step 3 (O-3).

### 8.8 The phase-fix path (WP21; N-2)

1. The developer brings the PR comments into `reviews/<short>-pr.md` (or passes `--comments <file>`, which the jar copies there) and runs `aisdlc fix --phase p1`.
   - The jar records `fix`, with `returnTo` (the current branch and stage).
   - If the feature is complete, it reinstalls the repo's guards (O-20).
2. At the next `step`: switch to `p1` if the tree is clean; otherwise `human` `commit-or-stash`. Then attempts on work `P1-fix-<n>` (brief `phase-fix`).
3. Green: `commit`, with `reports/p1.md` refreshed in the same commit (N-23). Then push `p1`.
4. Answer `human` `restack`: "run `aisdlc restack` so the phases above pick up the fix, then `git switch <returnTo.branch>`". `fix` is cleared. When the feature is complete and no other feature is open, the guards are removed again.

These commits count as rework after the PR opened (N-3).

### 8.9 Locks, revise runs and late answers (WP18; DD-20, N-9, N-19)

- **When each lock starts:**
  - `clarifications.md` and `deviation-patches.yaml` lock when stage 5 is left;
  - `plan.md` locks at the plan PR's push in stage 7, or when stage 6 is left in quick mode (O-3).
- **The accepted version** of each locked file is a git blob (`git hash-object -w`), kept in `documents`. It is updated whenever the jar accepts a change.
- **Hand-edit detection** (section 8.3, item 3). A locked file whose blob differs, with no jar-opened run for it, answers `stop` `hand-edit`. The detail is the difference, cut at 200 lines. The options are to revert the file, or `aisdlc state accept-edit <file> --reason "<r>"` (H). Accepting records a revision (`kind: hand-edit`) and, for `plan.md`, runs the revise checks below, except the `Revision` key.
- **Revise runs (DD-20).**
  - `plan revise` (comments from `reviews/plan.md`), `plan revise --split <task>`, or the jar after a late answer sets `plan.pendingRevise` with a new `REV-` ID.
  - The step answers `agent` planner (brief `plan-revise`), with `guard.json` `unlocked: ["plan.md"]`.
  - `ReviseCheck` (WP10) then checks:
    - ticked tasks are unchanged;
    - no tick was added or removed;
    - every new or changed task carries `Revision: <this ID>`;
    - new tasks go only in the current phase while in stage 8, or else in the next phase, which may be new (O-22);
    - a split marks the old task `Superseded by`;
    - `check plan` (warns).
  - **On failure:** a second attempt with the failures. After that, the jar puts back the accepted `plan.md`, saves the rejected text under `.aisdlc/local/rejected/`, and answers `stop` `invalid-result`.
  - **On success:** the jar appends the revision log entry, updates the accepted blob and `phases`, and commits `plan.md` on the branch at the top of the stack, with `AI-Agent: aisdlc:planner` and `AI-Task: REV-nnn`.
- **Late answers.**
  - **Which ones:** any answer recorded after stage 5 was left. Builder and planner questions raised since stage 5 are asked first (section 8.3, item 7), and their answers are late answers too.
  - **The griller run.** `agent` griller (brief `late-answer`), with `unlocked: ["clarifications.md", "deviation-patches.yaml"]`. The griller:
    - sets each question's status;
    - for an answer with no `vsAssumption`, records `--differs` or `--as-assumed`;
    - when an answer differs, updates `clarifications.md` and the patches.
  - **After it:** `check clarifications`, then patch validation. Each new or changed patch gets an `ask` type `patch`. Once all are accepted, the jar writes `deviations.yaml` and the effective contract and commits them on the top branch, without a precheck (N-19). If the effective contract changed, it sets `contract.redUntil`.
  - **Different:** a revise run with `kind: late-answer`, the question ID and who answered. The run must add at least one task naming the revision. When `redUntil` is set, its `task` is the first task added.
  - **As assumed:** marked processed. No revise run.
- **`questions answer` and `questions import`** with `different` print the tasks whose `Relies on` names the question's clarification item, and the PRs of their branches (DD-11; `AffectedWork`).
- **`check state`** (extended): the plan's ticks against `work.*.status`. A tick with no `done`, `by-hand` or `partial` record, or a done task without its tick, is reported (DD-5).
- **`state rebuild`** (O-18). With the state file lost:
  - the mode comes from the branches: phase branches exist, so `full`; only the plan branch, so `quick` if `description.md` exists, else `full`;
  - tasks come from the ticks;
  - the stage is the first phase with an unticked task (stage 8), or stage 11 when everything is ticked;
  - PR numbers and attempts are lost. `rebuiltAt` is set, and the reports say so.

### 8.10 The quick mode (WP17 for start; the handlers above for the rest)

- **Starting:** `start <f> --mode quick --description-file <file> --api-change yes|no` (O-6).
  - The `start` skill asks the developer for a one-line description and asks "Does this change the API?". It writes the description to a file with its file tool; the jar reads and deletes it, and writes `description.md`.
- **Stages:**
  - `start` records stages 1, 3, 4 and 7 as skipped, with the reason `quick mode`.
  - With `--api-change no`, it also skips stages 2 and 5.
  - With `yes`, stage 2 pins (or pins again) the contract. Stage 5 runs the griller with brief `quick-clarify`: deviations and patches only, from the description and the contract.
- **The plan** (stage 6) has one phase, built from the description, with requirement `QR-01`.
- **One branch:** the plan branch made at stage 0 holds the plan and the code (DD-24). Stage 8 creates no phase branch.
- **Stage 10** opens the one PR, from that branch into `branches.base`.

### 8.11 Lifecycle (WP17)

- **`state advance`** with phases:
  - 8 → 9 → 10 for each phase;
  - from 10: the next phase's stage 8 (`phase` + 1), or stage 11 after the last phase;
  - from 11: complete (stage 12, `completedAt`). The guards are removed when no open feature is left (DD-23).
- **`state skip <stage>`:**
  - for stages 8–10 it applies to the current phase only, recorded with the phase (O-46 covers the open part);
- **Gates:** the hook point stays; every gate reads open (D-022).
- **`step --abandon`** on an agent step saves the tree under `refs/aisdlc/attempts/<work>/<n>-abandoned` and restores it. It is not counted (N-20). `--abandon --adopt` runs section 8.5's checks as if the step had been reported. For griller and planner steps nothing outside the feature folder should have changed; if something did, it is saved and restored the same way.
- **Commands that work on complete features:** `pr status`, `pr merged`, `pr record --retargeted`, `restack`, `report`, `fix` (section 8.8).

### 8.12 Briefs (templates by WP22; placeholders filled by the named packages)

Every brief has 1a's `{{instructions}}`, `{{feature}}` and `{{featureDir}}`. Extra placeholders:

| Template | Filled by | Placeholders |
|---|---|---|
| `clarify.md` (changed) | WP18 | 1a's, plus `{{contractTests}}`, `{{contractFile}}`, `{{patchesFile}}`, `{{patchFailures}}` |
| `quick-clarify.md` | WP18 | `{{description}}`, `{{contractFile}}`, `{{patchesFile}}`, `{{contractTests}}`, `{{failures}}` |
| `late-answer.md` | WP18 | `{{questions}}` (each with its assumption and the new answer), `{{affectedTasks}}`, `{{clarifications}}`, `{{patchesFile}}`, `{{reason}}` |
| `plan.md` | WP18 | `{{mode}}`, `{{description}}`, `{{clarifications}}`, `{{requirements}}`, `{{deviations}}`, `{{assumptions}}`, `{{operations}}`, `{{contractTests}}`, `{{contractSetupNeeded}}`, `{{phaseMaxTasks}}`, `{{reviewComments}}`, `{{failures}}`, `{{planFile}}` |
| `plan-revise.md` | WP18 | `{{revision}}`, `{{reason}}`, `{{reasonDetail}}`, `{{currentPhase}}`, `{{allowedPhases}}`, `{{lockedTasks}}`, `{{failures}}`, `{{planFile}}` |
| `build-task.md` | WP19 | `{{task}}`, `{{taskBlock}}`, `{{files}}`, `{{requirements}}`, `{{reliesOn}}` (the items' text), `{{operations}}`, `{{tests}}`, `{{attempt}}`, `{{maxAttempts}}`, `{{previousAttempt}}`, `{{contractTests}}`, `{{violations}}`, `{{redUntil}}`, `{{branch}}` |
| `review.md` | WP20 | `{{phase}}`, `{{round}}`, `{{maxRounds}}`, `{{diffBase}}`, `{{diffHead}}`, `{{diffStat}}`, `{{phaseTasks}}`, `{{clarifications}}`, `{{earlierFindings}}` |
| `review-fix.md` | WP20 | `{{phase}}`, `{{round}}`, `{{findings}}`, `{{attempt}}`, `{{maxAttempts}}`, `{{previousAttempt}}` |
| `phase-fix.md` | WP21 | `{{phase}}`, `{{branch}}`, `{{comments}}`, `{{attempt}}`, `{{maxAttempts}}`, `{{previousAttempt}}` |

## 9. Precheck and `test` (WP11)

### 9.1 Running Maven
- **The command:**
  - `precheck.command`, with `{mvnw}` replaced by `mvnw.cmd` on Windows (`./mvnw` elsewhere) from the repo root;
  - `JAVA_HOME` set from `build.javaHome` when it is not empty.
  - No wrapper: result `infrastructure`, kind `wrapper`, with the hint "the service needs the Maven wrapper (`mvn wrapper:wrapper`)".
- **One build at a time:** `.aisdlc/local/build.lock` (created with CREATE_NEW; holds the PID; stale when the process is gone). A second run is refused (exit 3).
- **Output:** streamed to the log file and to an optional `LineListener` (the UI's live panel, slice 1c). The `current.json` pointer exists while the run goes.
- **Timeout:** `precheck.timeoutMinutes`. Then the process tree is killed, and the result is `timeout`, classified as in 9.3.
- **Mechanical marker:** the engine sets `mechanical` in the state before a counted run and clears it after.

### 9.2 Tree hash
- **The hash** is the git tree ID of a temporary index (`GIT_INDEX_FILE` under `.aisdlc/local/`):
  1. `git read-tree HEAD`;
  2. `git add -A -- . ":(exclude)docs/aisdlc/<feature>"`;
  3. `git write-tree`.

  It covers new files, leaves out ignored files and the feature's documents, and keeps the contract folder (DD-4, N-6).
- **Reuse:** a precheck result with the same tree hash, command and contract mode is reused, unless `--force` (H) is given. The reused result is not counted again.

### 9.3 Telling infrastructure failures from code failures (N-6)

Read the log in order:

| Finding in the log | Result |
|---|---|
| exit 0 | green, then the report checks of 9.4 |
| no wrapper, or Java not found / `JAVA_HOME` invalid | infrastructure, kind `wrapper` |
| `Could not resolve dependencies`, `Could not transfer artifact`, `Non-resolvable parent POM`, `Plugin ... could not be resolved`, unknown host, connection refused | infrastructure, kind `dependency`; **red** instead when this attempt changed a `pom.xml` (O-25) |
| `hs_err_pid`, `The forked VM terminated without properly saying goodbye`, `OutOfMemoryError` in Maven itself | infrastructure, kind `jvm` |
| `COMPILATION ERROR` or a failed `compiler:compile` / `testCompile` | red, kind `compile` |
| test failures or errors in Surefire or Failsafe | red, kind `test`, or kind `contract` when every failing test has a `valid: false` line in the contract calls |
| timeout before any compiler plugin line | infrastructure, kind `timeout` |
| timeout after it | red, kind `timeout` |
| any other failure with no compiler plugin line in the log | infrastructure, kind `unknown` (failed before compiling) |
| any other failure after it | red, kind `unknown` |

### 9.4 Reading the results (DD-22)
- **Surefire and Failsafe XML:** `**/target/surefire-reports/TEST-*.xml` and `**/target/failsafe-reports/TEST-*.xml`, read with StAX. Test ID = `classname#name`.
- **Skipped tests:** every skipped test is listed. One not in `acceptedSkips` turns a green run red, kind `skipped`, until the developer accepts it (section 8.5, O-24).
- **Missing tests:** a test that passed in the last green precheck whose commit is an ancestor of HEAD, and is now gone, is listed. Same treatment as skipped tests.
- **POM checks**, comparing each `pom.xml` with its version at the work's `startCommit` (or HEAD for a precheck outside a task):
  - added `<repositories>` or `<pluginRepositories>`: red, kind `pom-repository` (DD-15);
  - changes to the Surefire or Failsafe plugin configuration (`skip`, `skipTests`, `skipITs`, `excludes`, `testFailureIgnore`, `includes`), or to the properties `maven.test.skip`, `skipTests`, `skipITs`: listed as `testConfigChanges`, and they count as red until accepted, like skipped tests.
- **Contract calls** (when `contract.tests` is not `off`):
  - the jar deletes `target/aisdlc/` before the run;
  - it reads every `contract-calls.jsonl` and matches each call's path to an operation of the effective contract, using `OpenApiModel` path templates after removing the `servers` base path;
  - a response code `4XX` matches any 4xx; `default` is ignored.
  - **Coverage** = the operations, and the documented response codes, that no call hit.
  - **Violations** = calls with `valid: false`. In `on` mode those tests already failed. In `report` mode they are listed and change nothing.
  - **Mode mismatch:** when the service's `aisdlc-contract.properties` mode differs from `contract.tests`, the result warns.

### 9.5 Counting
- A precheck is counted only when the step loop runs it for a reported agent attempt (`by: step`), or when it fulfils a pending check (9.7).
- `aisdlc precheck` typed by a person, or run any other way, is recorded with `counted: false`.
- `--force` (H) runs again on an unchanged tree, and its result replaces the earlier one for that hash.

### 9.6 `aisdlc test`
- **What it runs:** `test.command`, with `{selector}` in Surefire `-Dtest` syntax. With no selector, the `-Dtest` argument is left out and all unit tests run. It writes `T-nnnn.json` and a log, and takes the build lock.
- **Never counted.**
- **`--expect-fail`:** records the run in the open task's `redRuns` when it is red. When it is green, it warns that the test probably does not test the change (R-6).
- **Output** for agents: one summary line, then each failing test with its first message line, cut at 60 lines in total.

### 9.7 Long calls (design section 9, item 13)
- **Default (`precheck.inStep: true`):** the precheck runs inside `step --after`. The driver already gives `aisdlc step` a 30-minute timeout. If the CLI cuts the call, `pendingCheck` stays set, and the next `step` runs the check again. A finished result is reused through the tree hash.
- **Fallback (`precheck.inStep: false`, O-27):** `step` answers `human` `run-precheck` with `aisdlc precheck`. A precheck run while a `pendingCheck` exists, on the attempt's tree, fulfils it and counts (`by: pending-check`). The developer then types the skill again.

### 9.8 Build lines in `aisdlc watch` (D-060)

`watch` also follows `.aisdlc/local/logs/current.json`, through a new `BuildLogFeed` in `aisdlc-watch`. It prints lines labelled `build`:
- by default, only lines with `[ERROR]`, `Tests run:`, `BUILD`, and the `--- ` plugin headers;
- with `--verbose`, every line.

## 10. The effective contract and the generated contract-test setup (WP12; DD-22)

### 10.1 JSON Patch
- RFC 6902 on Jackson trees: `add`, `remove`, `replace`, `move`, `copy`, `test`; array index `-`; JSON Pointer escapes `~0` and `~1`.
- Our own code (no library). Every error names the patch and the op's index.

### 10.2 Patch rules (N-9)

A patch from `deviation-patches.yaml` is refused when:
- it names no `D-` item in `clarifications.md`, or the item has no `Owner`;
- the item's `Side` is `contract`;
- the item's `Side` is `assumption` and it names no `Question`;
- an op's `path` (or `from`) is not at or under one of its `locations`;
- it does not apply cleanly to the pinned contract;
- after applying it, the effective contract fails `OpenApiModel.problems`.

A `Side: design` deviation with no patch is a failure while contract tests are not `off`.

### 10.3 The plain difference (N-9)

`PatchDiff.render(pinned, effective, patch)` shows, for each location the patch touches, the pinned value as YAML (or `(absent)`), then the effective value, at most 40 lines each. This is `ask.detail` for a `patch` ask.

### 10.4 `contract effective` and pinning again
- **`contract effective`** writes the effective file (section 6.2) and stores `contract.effectiveSha256`. A changed effective file is reported by every precheck that runs with a different `effectiveSha256` than the state holds.
- **`contract pin` with a newer file** (1a's `ContractPin`, extended) applies every `active` entry again:
  - **already included:** the new pinned file already has, at each location, the value the patch would produce, and the patch's sources are gone. The entry becomes `incorporated`.
  - **still needed and applies:** kept.
  - **no longer applies:** `conflict`, and a new finding of kind `patch-conflict` in its feature's `findings.json`.

  Then the effective file is written again. Once nothing is left active, the effective file equals the pinned one (DD-22).

### 10.5 `contract setup` (O-7)

Generates the setup into the service from `platform/templates/contract-test/`, through `Templates`, so teams can override it by file name (O-38):
- **`pom.xml`:**
  - adds the test-scope dependency `com.atlassian.oai:swagger-request-validator-core`, with the property `swagger-request-validator.version` = `contract.validatorVersion` (2.44.9);
  - inserts it into the project's own `<dependencies>`, not into `dependencyManagement` or a plugin;
  - idempotent: an existing dependency is left alone.

  The MockMvc module is not used. On the laptop probe it worked only as a matcher, with no filter class; the core module gives the report and the coverage directly (O-8).
- **`src/test/java/<package>/ContractTestBase.java`:**
  - an abstract JUnit 6 base class with `protected abstract MockMvc mockMvc()` and `protected MvcResult call(MockHttpServletRequestBuilder request)`;
  - it performs the call, builds a `SimpleRequest` and a `SimpleResponse` from the `MvcResult` (method, path, query, headers, body, status, content type), and validates them with an `OpenApiInteractionValidator` built once per JVM from the file named in the properties;
  - mode `on`: it throws an `AssertionError` listing the validator's messages;
  - mode `report`: it records them and goes on;
  - every call goes to the recorder, with the test's name from JUnit's `TestInfo`;
  - it uses `MockMvcBuilders` from spring-test, so it needs no Boot test auto-configuration.
- **`src/test/java/<package>/ContractCallRecorder.java`:** appends the JSON lines of section 6.4 to `target/aisdlc/contract-calls.jsonl` (synchronised; UTF-8). No dependency beyond the JDK.
- **`src/test/resources/aisdlc-contract.properties`:**
  - `contract.file` = the effective file's path relative to the module folder, which is Surefire's working folder;
  - `contract.mode` = `on` or `report`.

  This puts the mode into the service, so the pipeline behaves like `precheck` (DD-22).
- **The package:** `contract.testPackage`, else the package of the `@SpringBootApplication` class plus `.contract`.
- **Headers:** every generated file starts with "Generated by aisdlc contract setup <version>. You may edit it. The service does not depend on aisdlc." (N-15).
- **Facts from the laptop probe** (spike check 17; JDK 25.0.3, Spring Boot 4.0.7, validator 2.44.9):
  - both the core adapter and the matcher route work;
  - the validator names a missing field (`createdAt`) in its message;
  - Java 25 prints a warning about a deprecated `sun.misc.Unsafe` call, which precheck must not treat as a failure;
  - JUnit comes from the Boot parent, so never pin it.
- **`ContractSetup.isPresent(repoRoot)`:** true when any module has `src/test/resources/aisdlc-contract.properties`.

## 11. Commits, branches, the ADO stub and restack (WP13)

### 11.1 Trailers (D-042, R-14)

`aisdlc.core.Trailers` (WP9) writes the block, one value per line, after a blank line:

```text
AI-Assisted: yes
AI-Tool: GitHub Copilot
AI-Agent: aisdlc:builder
AI-Model-Configured: claude-sonnet-5.5
AI-Task: P1-T3
AI-Framework: aisdlc 0.1.0
```

| Commit | Message | Trailers |
|---|---|---|
| `task done` | `P1-T3: <task title>` | as above; agent and model of the green attempt |
| `task done --by-hand` with no agent attempt | `P1-T3: <title>` | none |
| `task done --by-hand` after agent attempts | `P1-T3: <title>` | `AI-Assisted: partial`, the other lines from the last attempt |
| review fix | `P1: review fixes, round 2` | `AI-Task: P1-review-2` |
| phase fix | `P1: fixes from PR review` | `AI-Task: P1-fix-1` |
| report-mode fix | `P1-T3: contract violations` | `AI-Task: P1-T3-violations` |
| revise run | `<feature>: plan revision REV-002` | `AI-Agent: aisdlc:planner`, `AI-Task: REV-002` |
| documents | `<feature>: documents` | one `AI-Agent:` line per pending agent, `AI-Task: docs`; none when no agent wrote |
| contract change mid-build (N-19) | `<feature>: contract deviations (red until P2-T4)` | none: the jar made it |
| audit report, contract setup | `<feature>: audit report p1` / `P1-T1: contract-test setup (generated)` | none |

- In the UI, `AI-Model-Reported` replaces `AI-Model-Configured` when `AfterReport.reportedModel` is set.
- `AI-Framework` uses the jar's version.
- A commit refuses code changes unless the last precheck on the current tree was green. Commits of documents only, of reports, and of the jar's own contract changes need none (DD-4).

### 11.2 Branches and push
- **Push:** `git push -u <remote> <branch>`, only for branches under `<prefix>/<feature>/`. Any other branch is refused in code (DD-15 layer 4).
- **Force push:** only `restack` force-pushes, always `--force-with-lease=<branch>:<expected sha>`.
- **The environment:** git runs with `GIT_TERMINAL_PROMPT=0`. Timeout 5 minutes.

### 11.3 The ADO adapter
- **The interface** `AdoAdapter`:
  ```java
  void push(...);
  Optional<String> createPrLink(String source, String target);
  Optional<MergeInfo> detectMerge(int prNumber, String targetBranch);
  ```
  It has no method to merge, approve, complete, vote, set auto-complete or deploy. A unit test checks every method name against those words (DD-15 layer 1).
- **The stub** `AdoStub` uses git only:
  - the link is built from the remote URL's ADO project path. It recognises the https form, the https form with a user part, the ssh v3 form, and the older project-subdomain form, and appends `/pullrequestcreate?sourceRef=<src>&targetRef=<tgt>`;
  - a remote that matches none of them (a local path in tests and evals) gives no link, and the `human` answer says which branches to pick by hand (O-41).
- **Merge detection:** `git fetch <remote> <target>`, then look for a commit message starting `Merged PR <n>:` on the target (DD-18).

### 11.4 PR commands
- **`pr record <n>`** (H): records the number for the current stage's branch, or for `--branch`. With `--retargeted`, it records the last prepared retarget.
- **`pr status`:**
  - fetches (unless `--no-fetch`) and detects merges;
  - prints each PR's number, target and state;
  - warns when a PR was completed into a phase branch, and records `completedIntoPhaseBranch` (DD-10 rule 4).
- **`pr retarget`:** prints which PR to retarget, and to which branch. It records a prepared retarget.
- **`pr merged <n> [--outcome ...]`** (H): records the merge (`by: developer`) and the reviewers' verdict.

### 11.5 Restack (DD-10)
- **`restack`:** for each phase above the lowest phase whose tip moved past the base recorded by the phase above it:
  1. `git rebase --onto <new base tip> <recorded baseCommit> <branch>`;
  2. record the new `baseCommit`;
  3. force-push with lease.
- **`restack --onto <target>`**, after the PR below merged (squash merges included): rebase the lowest open phase from its recorded base onto `<target>`, then the phases above as for `restack`. It prints which PR to retarget, and to which branch, and prepares the retarget record.
- **A conflict:** `git rebase --abort`, nothing pushed. The message names the branch and the files, and suggests resolving by hand (`human` `resolve-conflict` when called from `step`).
- Restack refuses to run with a dirty tree or an open agent step. It switches back to the starting branch at the end.

## 12. Audit reports and measures (WP14; N-3, D-041)

- **`AuditReport.render(feature, branch)`** gives the Markdown of section 6.6. It reads the state, `plan.md`, `clarifications.md`, `deviations.yaml`, the precheck result files and `reviews/*.json`.
- **`PrDescription.render(feature, branch)`** gives section 6.5. The deviations part uses `PatchDiff`.
- **`aisdlc report`:** prints a short audit summary of every branch of the feature (no files written). `--measures` prints the measures; `--json` prints them as JSON; `--export <file>` writes them.
- **The measures work at any time,** also on complete features, and after merges. Commit counting uses `git log` and the trailers; nothing is fetched by `report` itself.
- **Measures record** the mode, the skipped stages and the hand tasks (DD-24), the contract-test mode (DD-22) and the docs fetch count (DD-21).

## 13. `docs api` and `docs web` (WP15; DD-15, DD-21, D-047, Appendix A)

### 13.1 `docs api <group:artifact[:version]> [<class>]`
- **The version:** the one the project uses, from `{mvnw} -B -q dependency:list -DoutputFile=<tmp> -DincludeGroupIds=<g> -DincludeArtifactIds=<a>`, cached per POM hash in `.aisdlc/local/docs-cache/`. An explicit `:version` is allowed (O-29). An artifact the project does not use, with no version given, is refused.
- **The jars:** the sources jar, else the javadoc jar, through `{mvnw} -B -q dependency:get -Dartifact=<g>:<a>:<v>:jar:sources -Dtransitive=false`. So all traffic goes through Maven and its mirror.
- **What it prints:**
  - with `<class>`: that class's source (or its Javadoc HTML turned into text), cut at `network.docs.maxChars`;
  - without: the packages and public classes, cut the same way.

  The first line says the text is untrusted data.
- Each call is logged (section 6.8).

### 13.2 `docs web <url>`

The checks, in order, before any request:
1. **Scheme** `https` only. A loopback `http` is allowed only through a package-private test switch, never from the command line or configuration (O-30).
2. **Length:** at most `network.docs.maxUrlLength` (300) characters. No user info; no port other than the default.
3. **Allow list:** the host, plus a path prefix when the entry has one, must match an entry of an enabled group. The enabled groups are `core` plus `network.docsGroups`; the entries come from `network.docsHosts`, platform level only.
4. **Query string:** refused, unless the matching entry is a map `{ host: <entry>, params: [<names>] }` and every parameter is named there. A plain string entry allows none. The fragment is dropped.

Then:
- **GET only:** there is no option for any other method.
- **Redirects:** followed by hand, at most `maxRedirects`. Every `Location` passes the same checks before it is followed, and the fetch stops at the first one that fails (N-14).
- **Text:** HTML becomes text. `script`, `style`, `nav`, `header` and `footer` are dropped, entities decoded and whitespace folded, cut at `maxChars`. Other content types: `text/*` as is; anything else is refused. The first line says the text is untrusted data.
- **The route** (`network.route`, set by `doctor --probe`; DD-25):
  - `java`: `HttpURLConnection` with `java.net.useSystemProxies=true`, so a corporate proxy with Windows sign-in can work;
  - `powershell`: an inline command (never a `.ps1` file) running `Invoke-WebRequest -UseBasicParsing -UseDefaultCredentials -MaximumRedirection 0 -Method Get` for each hop. The jar checks every hop the same way.
- **Logging:** each call goes to the log, refused calls included. There is no search command (DD-21).

### 13.3 The other egress controls in 1b
- `lint-kit` refuses web tools in any agent's `tools` (section 15.6).
- `precheck` refuses added repositories (section 9.4).
- `doctor` checks Maven's `mirrorOf *` (section 15.2).
- The guards are section 14.

## 14. Guards (WP16; section 4.4, DD-15, DD-20, N-9, R-21)

New rules, in both `GuardRules` and `guard.ps1`, each with cases in `test-vectors.json`:
- **The role** is `agentStep.role` when present, else 1a's name match.
- **Commands per role:** the aisdlc commands each role may run are in section 7. The 1a list stays for steps written by a 1a engine with no role.
- **Reviewer:** every edit tool call is denied. Shell commands with a write verb (1a's `WRITE_VERB`) are denied whatever the path (O-36).
- **Builder:** 1a's rules (no feature documents, no contract folder, nothing under `.aisdlc/local`).
- **Planner:** edits only inside the feature folder (1a), and never in `reviews/`.
- **Locks:** during any agent step, an edit to `docs/aisdlc/<feature>/<file>` is denied when the file is in `locked` and not in `unlocked`.
- **Jar-owned files** added: `reviews/p<n>.json`, `reviews/p<n>.md`, `reports/**`, `description.md`, and the contract folder (already denied). Not `choice-*.txt`: the driver writes those during a run, like 1a's answer files.
- **Human-only list** added: `state accept-edit`.
- **Fixed rules,** as in 1a, live in code and in the script, never in `guard.json`.

## 15. Install (WP23, WP24, WP25)

### 15.1 `setup --team <name>` (WP24)

1. **Find the version to install.**
   - On the image: the version under `C:\ProgramData\aisdlc\<v>\` that the running jar belongs to.
   - With `--from <dir>`: a folder holding the three artefacts, unpacked into `<user home>\<v>\`.
2. **Put the command on PATH.**
   - Copy the jar to `<user home>\bin\aisdlc.jar`. This stable path is what the hooks name (O-11).
   - Write `<user home>\bin\aisdlc.cmd`:
     ```bat
     @echo off
     setlocal
     set "AISDLC_HOME=<platform home of the active version>"
     set "AISDLC_TEAM_DIR=<team kit dir>"
     java -jar "%~dp0aisdlc.jar" %*
     ```
     and `aisdlc-ui.cmd` for the UI jar.
   - Add `<user home>\bin` to the user `Path`. This and the next step go through a `UserEnvironment` interface; on Windows it is an inline PowerShell `[Environment]::SetEnvironmentVariable(..., 'User')` call, and tests use a fake. A hidden `--sandbox` option (tests and the eval) writes the variables to `<user home>\user-env.json` instead.
3. **Set `COPILOT_AUTO_UPDATE=false`** in the user environment (D-056). Telemetry: nothing to set on 1.0.96 (Q-040, D-059); setup says so in one line.
4. **Install the platform plugin.**
   - Render it (`PluginRenderer`, D-058) into `<user home>\plugins\aisdlc\`. The folder the CLI installs from is named `aisdlc` (laptop check 5b; O-12).
   - Run `copilot --no-auto-update plugin install <that folder>`.
   - On failure, fall back to directory settings (design section 9, item 5) and record `mode: directory-settings`.
5. **The team kit:**
   - `git clone <repo> %USERPROFILE%\.aisdlc\teams\<name>`. The repo comes from `teams.<name>.repo`, or `--kit-url` (O-13).
   - Check out the highest semantic-version tag.
   - Run `lint-kit --team` on it; a failure stops setup.
   - Render its `plugin/` folder into `<user home>\plugins\<kit plugin name>\` and install it the same way.
6. **The PAT:** skipped while the ADO stub is in place (Q-031). Setup says so.
7. **`--standards`:** write `standards.instructions.md` (with `applyTo` for `**/*.java` and `**/pom.xml`) into the CLI's personal instructions folder (O-14).
8. **Finish:** write `install.json`, then run `doctor`.

Setup changes nothing else user-wide (DD-23).

### 15.2 `doctor` (WP24)

One line per check, `OK`, `WARN` or `FAIL`, plus `--json`. Exit 1 when any check fails.

| Check | How |
|---|---|
| Java for the jar is 17 or later | `Runtime.version()` |
| The service build uses JDK 25 (R-25) | in a repo with a wrapper: `{mvnw} -v`, look for `Java version: 25`; outside a repo: `info` (O-45) |
| Copilot CLI version and protocol | `copilot --no-auto-update --version`; the raw `ping` over `copilot --server --no-auto-update --stdio` with Content-Length framing (as in the spike's SDK probe), to read `protocolVersion` and check it against `compatibility.yaml`'s SDK ranges. No model call |
| Versions tested | each version found compared with `compatibility.yaml`; a difference warns |
| Paths | `aisdlc.cmd` on the user `Path`; platform home readable; stable jar present; team kit folder present |
| Plugins | `copilot --no-auto-update plugin list` shows `aisdlc` and the kit plugin |
| Settings | `COPILOT_AUTO_UPDATE=false` in the user environment |
| Maven mirror | `~/.m2/settings.xml` (and `${maven.home}/conf/settings.xml` when found) has a mirror with `mirrorOf` `*` |
| Configuration | `Config.warnings()`, such as `contract.tests` set in `team.yaml` (DD-22) |
| Guards | `guards.form`; the java form needs `java` on `PATH` |

### 15.3 `doctor --probe` (WP25; DD-25)

**The framework.** `Probe` (id, title, mode, the keys it may set) and `ProbeRunner`, which runs them all and writes section 6.10's files and `platform.local.yaml`:
- `auto` probes run;
- `model-calls` probes run only with `--allow-model-calls`, and the runner prints their premium-request cost first;
- `manual` probes print the steps to do by hand and where to note the result;
- `ui` probes print what slice 1c will check.

When a probe changes `models.*`, the runner renders and installs the plugin again (section 15.1, step 4). Results never hold host names or user names.

| # | Mode | What it does | Sets |
|---|---|---|---|
| 1 | auto | raw protocol `ping` (as in `doctor`) | `ui.sdk: legacy\|current` |
| 2 | model-calls | one `-p` run per tier model with `--model <id>`; an accepted Opus ID can set the strong tier | `models.tiers.strong` |
| 3, 4, 14 | model-calls | the spike's subagent checks (model honoured, repo instructions, guard refusals) in a scratch repo under the user home, with a local bare remote | none |
| 5 | auto | `plugin list`; is the installed `aisdlc` a copy? | none |
| 6, 15 | manual | the interactive steps | none |
| 7 | auto | `Get-ExecutionPolicy -List` and the language mode through an inline command; a one-line `.ps1` in a temp folder: does it run? JVM start time | `guards.form` (`java` unless scripts run) |
| 8 | auto | `copilot --no-auto-update --version` against the expected version; the user variable is set | none |
| 9 | ui | — | — |
| 10 | auto with `--docx <file>` | ingest a real export into a temp repo | none |
| 11 | info | eval-only; says so | none |
| 12 | manual | the ADO hand steps checklist | none |
| 13 | model-calls | one long shell call in a subagent | `precheck.inStep` |
| 16 | auto | Java route: one GET to the Maven mirror's base URL (from `settings.xml`) and one page per catalogue site, through `docs web`. On failure, the PowerShell route. Web tool names from `copilot --available-tools no_such_tool`, compared with `guards.webTools` | `network.route` |
| 17 | auto | resolve the validator and Spring Boot 4.0.7 through Maven, then run `platform/probes/validator-probe` with `mvn -q test` | none |
| 18 | auto | a session folder under `session-state` with `events.jsonl` and `subagent.started` lines | `watch.source` |

### 15.4 `update` (WP24)

1. **Refuse** while any `copilot` process runs; list the PIDs. The installed plugin folder cannot be replaced then (laptop check 5b).
2. **Refuse** while any repo in `repos.json` has an open, unexpired run; name it, with `aisdlc step --abandon` (O-16).
3. **Get the version:**
   - `--from <dir>`; or
   - `--version <v>`, through `mvn -B -q dependency:copy` of `aisdlc:aisdlc-platform:<v>:zip`, the tool jar and the UI jar from the internal feed (O-15).

   Unpack into `<user home>\<v>\`.
4. **Migrate** the state files of every repo in `repos.json` to the current schema (section 5).
5. **Switch the command:** rewrite the `.cmd` files and copy the new jar to the stable path.
6. **Install the plugin again** (install copies the folder): render it, `plugin uninstall aisdlc`, `plugin install`.
7. **Move the team kit** to its latest release tag (fetch the tags, `lint-kit`, render, install again). A kit that fails lint stays on its old tag, with a warning.
8. **Write `install.json`,** then run `doctor`.

### 15.5 Packaging (WP23; DD-16)
- **`aisdlc-ui`:** a jar whose `Main` prints "The aisdlc UI comes in a later version." and exits 0.
- **`aisdlc-dist`** collects the three artefacts, with one version, into `aisdlc-dist/target/dist/`:
  - `aisdlc-platform-<v>.zip`, made by `maven-assembly-plugin` from `platform/`: `platform.yaml`, `compatibility.yaml`, `instructions/`, `templates/`, `guards/`, `plugin/`, `probes/`;
  - `aisdlc-<v>.jar`, the shaded jar;
  - `aisdlc-ui-<v>.jar`.
- **An unpacked platform zip plus `bin\aisdlc.jar` is a platform home.**
- Publishing to the internal feed is the pipeline's job: its coordinates and `distributionManagement` are left to it (O-42).

### 15.6 `lint-kit` (WP23)

`lint-kit [<dir>] [--team] [--json] [--update-budget]` lints a plugin or kit folder. With no `<dir>`, it lints the team kit, or the platform plugin when there is none. Failure codes:

| Code | Rule |
|---|---|
| `plugin-json` | `plugin.json` missing, invalid, or without `name` |
| `frontmatter` | a skill or agent without front matter, `name` or `description` |
| `name-mismatch`, `duplicate-name` | a name differs from its folder or file, or is used twice |
| `agent-model` | an agent without `model` |
| `agent-instructions` | an agent without `include-custom-instructions: true` |
| `agent-web-tool` | `tools` lists `web`, `web_fetch`, `fetch_copilot_cli_documentation` or `github-mcp-server-*` (DD-15); or an agent has no explicit `tools` list, or one with `*` (A-30) |
| `agent-not-brief-limited` | the description lacks "Works only from an aisdlc brief" (DD-23) |
| `skill-model-invocable` | a skill without `disable-model-invocation: true` |
| `missing-file` | a relative link in a body to a file that does not exist |
| `body-budget` | a file longer than its `lint-budget.json` entry, or than `lint.maxLines` when it has none. `--update-budget` lowers entries to the current sizes and never raises one |
| `plugin-hooks` (team) | `hooks` in `plugin.json`, or a `hooks/` folder (N-16); also `hooks.json` or `.mcp.json` anywhere, or `hooks`, `mcp-servers` or `mcpServers` in an agent's front matter (A-30) |
| `plugin-content` | a file the plugin may not hold: a link, or a kind other than `md`, `txt`, `json`, `yaml`, `yml`, `csv` under `skills/` and `agents/` (A-30) |
| `platform-name-reuse` (team) | a skill or agent name the platform plugin uses (DD-13) |
| `team-yaml` (team) | `team.yaml` does not parse; platform-only keys only warn |
| `writing` | a Markdown file under `skills/`, `agents/` or a team kit's `instructions/` scores below 80% on the writing rules (A-29) |

A JUnit test in `aisdlc-lint` lints `../platform/plugin` on every build.

## 16. Platform content (WP22)

### 16.1 Agents

Front matter (the `model` line is rewritten from the tiers at render time, D-058):

```yaml
---
name: planner            # builder | builder-opus | reviewer
description: Works only from an aisdlc brief, for stage 6 (writing and revising the plan). Never pick it for a normal request. Use only when a prompt names an aisdlc brief file.
model: claude-sonnet-5.5
include-custom-instructions: true
tools: ["view", "glob", "grep", "create", "edit", "powershell"]   # reviewer: ["view", "glob", "grep", "powershell"]
---
```

Tiers in `platform.yaml` (already there): planner and builder-opus `strong`; builder and reviewer `standard`. What each body teaches:

- **Planner:**
  - two approaches weighed, then one chosen;
  - phases as PRs, sized by `plan.phase.maxTasks`;
  - tasks with every key of section 6.1, and the contract-setup task first when the brief says so;
  - every requirement covered, deferred or waived;
  - the deviations table matching `clarifications.md`;
  - `Operations` on each task, so per-phase coverage works.
  - In a revise run: never touch ticked tasks or ticks; mark every new or changed task with the run's `Revision`; add follow-ups only in the phases the brief allows; a split supersedes the old task.
- **Builder:**
  - one task per run;
  - where test-first makes sense, the failing test plus `aisdlc test --expect-fail`, then the code, with `aisdlc test` as often as needed;
  - contract scenarios extend `ContractTestBase` and hit every documented response code of the task's operations;
  - never skip, disable or delete a test, and never change test plugin settings;
  - never add a repository;
  - read the previous attempt's summary first;
  - never edit the feature's documents or the contract;
  - raise a mismatch with `aisdlc questions add`;
  - documentation through `aisdlc docs api`, then `aisdlc docs web`;
  - hand back with a short summary; the jar runs the precheck.
- **Builder-opus:** the builder's body, plus: "earlier attempts failed; their summaries are in the brief; change approach rather than repeat it."
- **Reviewer:**
  - fresh context: read the phase diff (the brief gives base and head), the plan's phase and the clarifications;
  - check each task against its requirements, clarifications and assumptions;
  - prove every finding with a red `aisdlc test` run, or with a file and line against a named ID (R-26);
  - record each with `aisdlc review record`;
  - blocking means a requirement, clarification or contract is broken; anything else is non-blocking;
  - in later rounds, re-check every earlier finding and set its status;
  - never edit anything.

### 16.2 Skills and the driver
- **New skills,** each a short driver over `references/drive.md`:
  - `plan`: stage 6, and the revise runs the jar opens;
  - `build`: stage 8 of the current phase; mention `aisdlc watch` for the agents and the build lines;
  - `review`: stage 9;
  - `open-pr`: stages 7 and 10. On `open-pr`, show the link, the title, the description file and DD-18's four steps, and the record command. It never merges;
  - `fix`: asks for the phase and the comments file, runs `aisdlc fix --phase <p>`, then the driver; at the end it tells the developer to run `aisdlc restack`.
- **`next`:** stage 6 → `plan`, 7 → `open-pr`, 8 → `build`, 9 → `review`, 10 → `open-pr`, 11 → show `aisdlc report` and point to `aisdlc report --measures`.
- **`start`:** offers `quick`. For quick it asks for the one-line description and the API question, and writes the description file with the file tool.
- **`status`:** also phases, tasks, attempts, PRs, an open fix and "red until".
- **`drive.md`:**
  - `ask` with `type`: show `prompt` and `detail`, offer the choices, and report with `--choice` (and `--text-file` for a choice that needs text);
  - the new `human` actions;
  - `stop.options`, which are for the developer, never run by the driver;
  - add `state accept-edit` to the list of commands it never runs.

### 16.3 Brief templates

New: `plan.md`, `plan-revise.md`, `build-task.md`, `review.md`, `review-fix.md`, `phase-fix.md`, `late-answer.md`, `quick-clarify.md`. Changed: `clarify.md` (patches). Each:
- starts with the agent's role and "do the work, then end; you cannot ask the developer";
- inlines `{{instructions}}`;
- states the task, the inputs, the exact commands to record results, and what the jar checks;
- ends with a "Do not" list, matching 1a's briefs.

The placeholders are in section 8.12.

### 16.4 Instructions
- **`platform.instructions.md`:**
  - build results come only from `aisdlc test` and the jar's precheck;
  - `plan.md`, `clarifications.md` and the patches are locked; raise questions instead;
  - never disable or skip tests;
  - documentation order and the URL rule.
- **`standards.instructions.md` (new):** the engineering defaults moved out of the platform file, with `applyTo` front matter. `Briefs` inlines it after the platform file, and `setup --standards` installs it.

## 17. Interfaces for slice 1c

The UI calls these in-process. Keep them free of terminal concerns.
- `StepEngine.step(feature, frontEnd, batch)`, `StepEngine.after(feature, id, token, frontEnd, batch, AfterReport)`, `StepEngine.abandon(feature, adopt)`.
- `Lifecycle.advance(feature, override)`, `skip(...)`.
- `StatusService.report(feature)`; its `data` map includes `phases`, `work`, `prs`, `fix`, `redUntil`.
- `PrecheckService.run(PrecheckRequest, LineListener)`, `BuildLog.follow(id, LineListener)`; `PrService.prepare|record|status`, giving `PrView { link, title, descriptionText, recordCommand }`.
- `Measures.compute(feature)`; `AuditReport.render`.
- `GuardRules.decide` (1a), with the new roles and locks.
- The `ask` types and `choices` (section 8.1), rendered as buttons; `needsText` as a text field.

## 18. Work packages

About 1–2 days each, for parallel builders. "Owns" lists the files and folders only that package edits.

| WP | Name | Owns | Depends on |
|---|---|---|---|
| WP9 | Foundation | parent and new module POMs; `aisdlc-cli/pom.xml`, `aisdlc-engine/pom.xml`; core: schema 2 and migration, `Paths`, `Config` (docsGroups, probe layer, platform-only keys), `defaults.yaml`, `TreeState`, `Trailers`, `ProcessRunner`, `UserHome`; `GuardState` new fields; `platform/platform.yaml` | — |
| WP10 | Plan library and `check plan` | `aisdlc-plan/`, `platform/templates/plan.md` | WP9 |
| WP11 | Precheck, test, build logs | `aisdlc-build/`; `BuildLogFeed` and its hook in `aisdlc-watch` | WP9 |
| WP12 | Effective contract, patches, contract-test setup | `aisdlc-contract/` (1b changes), `platform/templates/contract-test/` | WP9 |
| WP13 | Branches, push, ADO stub, PR commands, restack | `aisdlc-vcs/` | WP9 |
| WP14 | Audit reports, PR descriptions, measures | `aisdlc-report/`, `platform/templates/audit-report.md`, `pr-description.md` | WP10, WP12, WP13 |
| WP15 | `docs api`, `docs web` | `aisdlc-docs/` | WP9 |
| WP16 | Guards for 1b | `GuardRules`, `HookInput` (if needed), `platform/guards/*` | WP9 |
| WP17 | Engine foundation | `StepEngine`, `Answer`, `Briefs`, `ExitChecks`, `Lifecycle`, `Stages`, `Engine`, `StartService`, `StatusService`, `StepCommand`, `StartCommand`; new `StageHandler`, `StepInterceptor`, `AfterReport`, `AttemptLoop`, `CheckRunner`; the stub handlers; 1a stage code moved into `StartStage` ... `ClarifyStage` | WP9 |
| WP18 | Documents: plan stage, locks, revise runs, late answers, stage-5 patches | `PlanStage`, `ClarifyPatches`, `DocumentLocks`, `ReviseRuns`, `LateAnswers`, `RaisedQuestions`, `AffectedWork`, `StateRebuild`, `CheckboxCheck`; `PlanCommand`, `StateCommand`, `QuestionsImpact`; `aisdlc-questions` `set-status` flags | WP10, WP12, WP17 |
| WP19 | Build loop and task commands | `BuildStage`, `TaskCommits`, `PrecheckCheckRunner`, `TaskCommand` | WP10, WP11, WP12, WP17 |
| WP20 | Review loop, `review record`, `commit` | `ReviewStage`, `ReviewFindings`, `ReviewCommand`, `CommitCommand` | WP11, WP17 |
| WP21 | PR stages, finish, fix path, wiring, engine end-to-end | `PlanPrStage`, `PhasePrStage`, `FinishStage`, `FixPath`, `PrOpenCommand`, `FixCommand`; `Main.commands()`, `CheckCommand`; `EndToEndSlice1bTest` | WP13, WP14, WP18, WP19, WP20 |
| WP22 | Platform content | `platform/plugin/**`, `platform/templates/briefs/*`, `platform/instructions/*` | WP9 (the spec's placeholders) |
| WP23 | `lint-kit`, packaging, UI placeholder | `aisdlc-lint/`, `aisdlc-dist/`, `aisdlc-ui/`, `platform/compatibility.yaml` | WP9 |
| WP24 | `setup`, `doctor`, `update` | `aisdlc-install/` | WP23 |
| WP25 | `doctor --probe` | `aisdlc-probe/`, `platform/probes/` | WP15, WP24 |
| WP26 | The 1b eval and the done-when run | `framework/evals/build/`, 1b additions to `aisdlc-evals` | scripts after WP9; the run after all |

**Order.** WP9 first. Then up to nine in parallel: WP10, WP11, WP12, WP13, WP15, WP16, WP17, WP22, WP23. Then WP14, WP18, WP19, WP20 and WP24. Then WP21 and WP25. WP26 last. Critical path: WP9 → WP17 → WP19 → WP21 → WP26.

**How each package proves its work** (`mvn -B -q -pl <module> -am verify` green, plus):
- **WP9:**
  - a schema-1 fixture reads as schema 2 with empty new fields, and writes with a backup; a newer-schema file is refused on write;
  - `TreeState`: the hash ignores the feature folder and ignored files, and sees untracked files; a snapshot ref holds an untracked file; a restore keeps the feature folder and ignored files;
  - `Config`: a team's `network.docsGroups` is merged with `core`, and a team `network.docsHosts` is dropped with a warning; the probe layer's other keys are ignored;
  - `Trailers` text is exact;
  - the full build is green with the empty modules.
- **WP10:**
  - valid and invalid plan fixtures give every `check plan` code;
  - a `PlanWriter` round trip changes only the tick, `Finished by` and the log;
  - `ReviseCheck` covers a ticked task edited, a tick added and removed, a missing `Revision`, a task in a lower phase, and a split;
  - `check plan --json` through Picocli.
- **WP11:**
  - with a fake runner and fixture logs and XML: each row of table 9.3, including the POM-changed dependency case and timeouts before and after compiling;
  - tree-hash reuse and `--force`; skipped, missing and test-config changes;
  - coverage with path templates, server base paths and `4XX`; report-mode violations; the mode mismatch warning;
  - the listener sees lines before the process ends; the build lock;
  - `--expect-fail` on a green run;
  - `watch` prints build lines from a growing log;
  - `-Pit`: a real wrapper builds a tiny project offline.
- **WP12:**
  - RFC 6902 cases for every op, `-`, escapes and a failing `test`;
  - every N-9 refusal;
  - C1 and C5 on the sample contract give `orderId` and a required `customerReference`;
  - pinning again gives incorporated, kept and conflict entries (the conflict becomes a finding);
  - two features' entries merge with sorted keys; `PatchDiff` output;
  - `contract setup` on a fixture service: the dependency is added once, the package is found, the paths and mode are right;
  - `-Pit`: the generated setup compiles on JDK 25 with Boot 4.0.7 offline, a conforming scenario passes, a breaking one fails in `on` mode and is recorded in `report` mode.
- **WP13:**
  - with bare remotes: only feature branches are pushed; a link for each remote form and none for a path;
  - `record`, `retarget` and `merged`;
  - a merge found from a `Merged PR <n>:` commit; a completion into a phase branch warned;
  - restack after a fix on p1 moves p2 and p3 with lease, and a stale lease is refused;
  - `--onto main` after a squash merge; a conflict aborts cleanly;
  - the reflection test on `AdoAdapter`.
- **WP14:**
  - from fixtures: every report section, the requirement-to-test map, revisions and the rebuilt note;
  - the PR description lists blocking assumptions first and deviations with owners;
  - measures from a history with fixed times give exact minutes;
  - commits after open are split by trailer in a fixture repo; `--export`.
- **WP15:**
  - against the stub server: an allowed GET returns text; an off-list URL is refused with no request reaching any server;
  - a redirect off the list stops; a chain is checked at each hop;
  - query strings are refused unless the entry names them; URLs over 300 characters are refused; `http` is refused outside the test switch;
  - HTML to text, the size cap, the log lines, team groups;
  - `docs api` with a fake Maven runner and a fixture sources jar;
  - the PowerShell route's command line.
- **WP16:** new test vectors for every rule, run by the JUnit test (Java) and by `Test-Guard.ps1` (PowerShell; run by hand on the laptop with `pwsh -File`).
- **WP17:**
  - stages 0–5 tests from 1a unchanged and green;
  - the dispatcher with stubs; Answer JSON round trips with the new fields;
  - `--choice` refused without a token or with an unknown value; text files read and deleted;
  - advancing through two phases to complete; skip per phase; quick `start` records its skips;
  - `--abandon` saves and restores without counting; `--adopt` checks;
  - `AttemptLoop` with a fake `CheckRunner`: escalation after 2, stop after 4, unchanged fails, outside files ask, infrastructure not counted and resumed, refs created.
- **WP18:**
  - with fake agents: the plan stage to `done`; two failed checks lead to `stop`; review comments re-run the planner;
  - the lock and the hand-edit `stop`; `accept-edit` records a revision;
  - a revise run accepted and one refused, restored and saved;
  - a late answer marked different: the griller run, a patch ask, the contract commit with `redUntil`, then a revise run that adds a follow-up; as-assumed only marks it processed;
  - stage-5 patches: a refused patch feeds the next attempt; accept and reject; the exit check;
  - `check state` tick mismatches; `state rebuild`.
- **WP19:**
  - with a fake builder and a fake `CheckRunner` in a temp repo: tasks in order; the phase branch from the one below; the contract-setup task;
  - green gives a tick and the exact trailers; two reds go to builder-opus; four give `stop` with options;
  - unchanged; the outside-files ask; the skipped-tests ask; infrastructure stop and resume;
  - the report-mode extra attempt is never counted; by-hand and partial trailers; `task reset`.
- **WP20:**
  - `review record` refusals (no proof, green test, stale tree, bad reference);
  - no blocking finding gives `done`; blocking leads to fix, commit, the jar resolving test-proven findings, then round 2;
  - a red fix gives another attempt in the same round; 3 rounds give `stop`; a reviewer's tree change is restored;
  - `commit` refuses code without a green precheck and allows documents only.
- **WP21:**
  - PR stages against a bare remote: push, PR file, `human` `open-pr`, `pr record`, `done`; finish;
  - the fix path end to end;
  - **`EndToEndSlice1bTest`:** full mode, stages 0–11, on the sample with fake agents (planner, builder, reviewer, griller) and a fake Maven: stacked branches, ticks, trailers, PR files, reports, measures; plus quick mode with and without an API change; no rendered brief holds `{{`;
  - a `Main`-level `--help` smoke test of every new command.
- **WP22:** `lint-kit` passes on the platform plugin (WP23's test); every template uses only the placeholders of section 8.12. WP21's end-to-end test renders every brief and fails on any `{{` left, and a `BriefTemplatesTest` in the engine (WP21) checks each template's placeholders against that list.
- **WP23:** one fixture kit per lint code; the budget ratchet; the platform plugin lints clean; `mvn package` gives the three artefacts in `aisdlc-dist/target/dist/` (checked by WP24's install test).
- **WP24:**
  - setup into a temp user home with a fake CLI runner and fake user environment: the `.cmd` text, the stable jar, the variables, the plugin rendered into `aisdlc` and installed with `--no-auto-update`, the kit cloned from a bare repo at its newest tag, a failing kit refused, `install.json`;
  - `update`: refused with a fake Copilot process and with an open run; migrates a schema-1 state; reinstalls; moves the kit tag;
  - each doctor check with fakes; protocol `ping` parsing from a canned stream;
  - an install from the real `aisdlc-dist/target/dist/` when it exists.
- **WP25:**
  - the registry lists checks 1–18 with their modes; model-call probes skipped without the flag;
  - only probe keys written; checks 7, 16 (both routes, stub server) and 18 (fixture session folders) with fakes;
  - manual probes print steps; no host name appears in the results (a test scans them).
- **WP26:** grader unit tests on fixture workspaces (a good run, a missing PR, a red final precheck, a missing patch). Then the done-when run (section 19).

## 19. Done when, and the 1b eval

**The eval: `build-e2e`.** It lives in `framework/evals/build/`:
- `New-BuildEvalWorkspace.ps1` and `Invoke-BuildEval.ps1`, Windows PowerShell 5.1 syntax, run with `pwsh -File`;
- `service-skeleton/`: a Spring Boot 4.0.7, Java 25 service with a main class and no API code yet;
- `fixtures/`: the stage 4–5 outputs;
- `expect.yaml`: the grader's key, kept outside the workspace;
- the grader `aisdlc-evals grade-build`.

The steps:
1. **Build** the artefacts in `framework/` (`mvn -B install`).
2. **Clean profile (O-43).**
   - Make a sandbox under a folder outside the project, for example `C:\aisdlc-eval\build-<n>\`.
   - Run `setup --team sample --from <dist folder>` with `AISDLC_USER_HOME`, `USERPROFILE` and `COPILOT_HOME` pointed into the sandbox, and `UserEnvironment` writing to a sandbox file instead of the registry.
   - The sample team kit is a local bare repo made by the script, with one release tag.
   - Check that `copilot plugin list`, with the sandbox `COPILOT_HOME`, shows `aisdlc`.
   - If the sandbox has no Copilot sign-in, the script stops and asks the user to run `copilot login` once with that `COPILOT_HOME`.
3. **The workspace,** outside the project:
   - a git repo from `service-skeleton/`, with its Maven wrapper made by `mvn -N -q wrapper:wrapper`;
   - a local bare `origin`;
   - `aisdlc start order-status`, `ingest` (the sample `.docx`), `contract pin` (the sample contract), and `step` for stage 3. No model is used.
4. **Seed stages 4–5 from fixtures** to save premium requests:
   - `questions.json` with answers, `clarifications.md` and `deviation-patches.yaml` deciding C1–C5:

     | Deviation | Side | Patch |
     |---|---|---|
     | C1 `orderId` | design | yes |
     | C2 `NEW` | contract | no |
     | C3 `carrierCode` | contract | no |
     | C4 the amount | assumption, contract side | no |
     | C5 required `customerReference` | design | yes |

   - The script advances, and accepts the two patch asks itself through `step --after ... --choice accept`. It is the front end there, so it holds the tokens.
   - Then `state advance` to stage 6.
5. **Model runs, CLI `-p`, one per stage that needs an agent:**
   - the script edits the sandbox's installed copy of the stage skill to allow model invocation (as 1a's eval does for its rendered copy; O-44);
   - it sets `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true`;
   - it runs `copilot --no-auto-update -p "Run the aisdlc:<skill> skill. You are also the developer: accept recommended answers, accept patches and file lists, and reject skipped tests." --output-format json --no-ask-user --disable-builtin-mcps --usage-output-file <out> --allow-tool=shell(aisdlc:*) --allow-tool=shell(git status) --allow-tool=shell(git diff:*) --allow-tool=write`;
   - there is no `mvnw` permission: agents build only through `aisdlc test`, and the jar runs Maven.
   - **The runs:** `plan` (1), then for each phase `build` (1) and `review` (1).
6. **Jar-only stages without a model.** The script runs `aisdlc step` for stages 7, 10 and 11, records stub PR numbers (`pr record 101`, 102, ...; human-only, so the script acts as the human), and runs `state advance` between stages.
7. **Grade.** `grade-build` checks:
   - branches `plan`, `p1`...`pN` exist, each based on the one below, all pushed to the bare `origin`;
   - every task is ticked; every task commit has the exact trailers; the contract-setup commit has none;
   - each branch has its `reports/<short>.md`, and each has a PR record and a PR file holding the AI marker and the deviations;
   - the final `aisdlc precheck --force` on the top branch, run by the script as the human, is green, with contract calls above 0, `contract.file` pointing at `orders-api.effective.yaml`, 0 violations, and the coverage warnings listed;
   - the effective contract has `orderId` and `customerReference` required; C2–C4 are untouched;
   - the last PR description lists all five deviations with their sides and owners;
   - plus the attempts, escalations, stops, the review rounds, and the cost from the usage files.

   Output: `report.md` and `report.json`, like the grill grader.

**Keeping the premium-request cost low:**
- Stages 0–5 are seeded, and stages 7, 10 and 11 run without a model.
- One `-p` run per agent stage, with the driver looping inside it. On the laptop a `-p` run with subagents cost 1 premium request (laptop results, invocation note). So a full run costs about 1 + 2 × phases.
- Agents run on the tier models (both Sonnet 5.5 on the laptop; D-058). The script passes no `--model`.
- `--max-ai-credits` from `-MaxCredits`; `-MaxPhases 1` for a smoke run (3 requests).
- No rerun on failure: a `stop` ends the eval and is graded.

**The done-when test** is a `build-e2e` run with every phase, graded green on all checks above.

## 20. Open points

**Decided (D-064, 2026-12-13):** every point below is accepted as proposed, except O-43 and O-44, which D-065 replaces: `setup` and `copilot plugin install` are checked against a sandbox aisdlc home and a sandbox `COPILOT_HOME` (no sign-in needed there); model runs use the normal Copilot home with `--plugin-dir` set to the plugin `setup` rendered, with model invocation allowed in that run's copy of the stage's skill (as in 1a's eval). Nothing is installed into the user's real Copilot profile on the laptop.

| ID | Point | Proposed |
|---|---|---|
| O-1 | Where the griller writes deviation patches. DD-22 and the agents table say `deviations.yaml` in the contract folder; section 4.4 and 1a's guards forbid griller edits outside the feature folder | The griller writes `docs/aisdlc/<feature>/deviation-patches.yaml`. The jar validates and merges into `deviations.yaml`, which only the jar writes |
| O-2 | How the developer's choice is recorded for the new asks (patch, files, tests) | `step --after <id> --token <t> --choice <v> [--text-file <f>]`. No new command, and an agent without the token cannot fake it |
| O-3 | "Once the plan PR is open": prepared, or recorded? | Lock at the plan branch's push in stage 7; quick mode at leaving stage 6 |
| O-4 | How a developer keeps a hand edit "recorded as a revision" | Human-only `aisdlc state accept-edit <file> --reason <r>` |
| O-5 | What follows a red review-fix attempt | Another fix attempt in the same round. Rounds count reviewer runs |
| O-6 | The quick mode's question, description, stages and branch | The `start` skill asks; `--api-change` and `--description-file`; stages 1, 3, 4, 7 skipped (also 2, 5 with no API change); the plan branch holds everything; the PR targets the base |
| O-7 | Who generates the contract-test setup ("that task ... generates ... from a template in the jar") | The jar, mechanically, for a task with `Kind: contract-setup`; committed with no AI trailer; scenario tests are builder tasks |
| O-8 | Validator module | `swagger-request-validator-core` with our own adapter; the call recorder writes raw calls and the jar matches operations |
| O-9 | `network.docsGroups`: 1a made all of `network.*` platform-only; DD-21 lets teams choose groups | Team and repo may set `network.docsGroups`; `core` is always on; `docsHosts` stays platform-only |
| O-10 | Where `doctor --probe` writes settings | `<user home>\platform.local.yaml`, merged at the platform level, probe keys only |
| O-11 | Hooks name a versioned jar path, which breaks after `update` | Hooks name the stable copy `<user home>\bin\aisdlc.jar`; `update` replaces it only with no Copilot process running |
| O-12 | "The platform plugin's source folder is named `aisdlc`" | The folder handed to `plugin install` is always the rendered `<user home>\plugins\aisdlc`. The platform home keeps `plugin/`, so 1a's code does not change |
| O-13 | Where the team kit's repo URL and layout come from | `teams.<name>.repo` in `platform.yaml`, or `--kit-url`. Kit layout: `team.yaml`, `instructions/`, `templates/`, `plugin/`. Installed from a rendered copy named after the kit's plugin |
| O-14 | Where `setup --standards` writes on 1.0.96 (unverified), and the standards' source | A new `standards.instructions.md`, inlined into briefs after the platform file; setup writes it to the personal instructions folder `doctor --probe` confirms, else prints the manual step |
| O-15 | How `update` finds "a newer version" | `--version <v>` from the internal feed through Maven, or `--from <dir>`. No "latest" lookup in 1b |
| O-16 | How `update` knows of open runs in other repos | `start` appends to `<user home>\repos.json`; `update` checks those repos |
| O-17 | State schema change | Schema 2; migration on read; a backup on the first write; writes over a newer schema refused |
| O-18 | `state rebuild` and the checkbox part of `check state` are in the command list but in no slice row | Build both in 1b (WP18) |
| O-19 | Section 8's 1b row lists no `fix` skill; section 4.1 has it and N-2 needs it | Build it in 1b (WP22) |
| O-20 | A phase fix after the feature is complete (its guards are already removed) | `fix` reinstalls the guards and removes them again at the end when no feature is open |
| O-21 | What "complete" means for full and quick | Stage 12 and `completedAt`; state kept for PR tracking and measures |
| O-22 | Where follow-up tasks go when a late answer arrives in stage 9–11 | The current phase in stage 8; otherwise the next phase, created if needed. The current PR says "red until" |
| O-23 | A reviewer changes files through its shell | Saved under an attempts ref, restored, and recorded |
| O-24 | How a skipped or missing test is "accepted, recorded with a reason" | An `ask` of type `tests`; acceptance kept in `acceptedSkips` |
| O-25 | A dependency that does not resolve because the builder changed the POM | Red (counted), not infrastructure |
| O-26 | The precheck command | `clean verify` through the wrapper, so deleted tests cannot linger in `target/`; `build.javaHome` for JDK 25 |
| O-27 | Section 9 item 13's fallback | `precheck.inStep: false` gives a `human` `run-precheck`; a precheck on the attempt's tree fulfils the pending check |
| O-28 | Report-mode extra attempt (N-22) | After the task's commit, as work `<task>-violations`; never counted; red restores the task commit |
| O-29 | `docs api` for a library the project does not use yet | Allowed with an explicit `group:artifact:version`, still through Maven |
| O-30 | `docs web` scheme and allowed parameters | `https` only; an entry may be `{ host, params }` to allow named query parameters |
| O-31 | Where docs fetches are "logged in the local state" | `.aisdlc/local/docs-log.jsonl` |
| O-32 | `AI-Task` values for fixes and documents | As in section 11.1 |
| O-33 | `reports/<branch>.md` with slashes in branch names | The last segment: `plan`, `p1` |
| O-34 | Unique keys in `deviations.yaml` across features (each feature numbers from D-001) | `<feature>/D-001` |
| O-35 | The key that makes coverage blocking | `checks.coverage.blocking` |
| O-36 | Agent commands and reviewer writes | Commands per role (section 7); reviewer shell writes denied |
| O-37 | Team agents with other names get no role rules | The engine writes `role` into `guard.json` |
| O-38 | "Template in the jar" (DD-22) versus "in the platform zip" (DD-16) | Platform templates, so the layering of DD-14 applies |
| O-39 | Format of plan review comments before the plan PR | Free Markdown; any change of its hash re-runs the planner |
| O-40 | Where `report --measures --export` writes | The file the developer names |
| O-41 | PR link when the remote is not ADO (tests, evals) | No link; the `human` answer names both branches |
| O-42 | Maven coordinates of the three artefacts on the internal feed | Left to the pipeline; the build makes the files |
| O-43 | "Clean profile" in the done-when, given the CLI's sign-in | A sandbox `COPILOT_HOME` and user home; one `copilot login` there if the sign-in does not carry over |
| O-44 | `-p` cannot run a typed skill, and the eval must use the installed plugin | The eval edits the sandbox's installed copy to allow model invocation, as 1a's eval does for its rendered copy |
| O-45 | `doctor`'s JDK 25 check outside a repo | `info`, not `FAIL` |
| O-46 | `state skip` for stages 8–10 with several phases | Applies to the current phase only, recorded with the phase |
| O-47 | Phase sizing key | `plan.phase.maxTasks`, default 8, warns |
| O-48 | `Files` entries | Paths or globs |
| O-49 | What `task reset` does | Saves and restores the tree like a retry, and clears a pending check; changes no count |
| O-50 | After `stop` `attempts-exhausted`, can the developer grant more attempts? | No. Split it or finish it by hand (DD-4: never retry unchanged) |
| O-51 | Commits of documents changed by the developer (recorded answers, pasted comments) | A `documents` commit with no AI trailer; agent-written documents carry trailers |
| O-52 | Credits for borrowed ideas (section 4.2's last column) | A `platform/plugin/NOTICE.md` listing names and licences; no text copied |

## 21. Where the design disagrees with itself or with 1a

The design wins in each case; the resolution is the open point named.
1. **Who writes deviation patches.** DD-22 and the agents table give the griller the patches in the contract folder, but section 4.4 denies griller edits outside the feature folder, and its own `guard-files` row treats `deviations.yaml` as editable "in a revise run". O-1.
2. **`network.docsGroups`.** DD-21 lets a team choose groups in `team.yaml`; the 1a spec and `Config` make all of `network.*` platform-only. O-9.
3. **Permission rules and telemetry.** DD-23's row in section 10 still says "guards and permission rules are installed per repo", and DD-23's text says setup turns client telemetry off. D-059 and Q-040 settled both the other way: no permission rules anywhere, and CLI telemetry stays on. A related 1a code comment (`GuardInstaller.ALLOW_RULES`) says the CLI driver passes the rules as `--allow-tool`; that is true only for the evals.
4. **The contract-test template.** DD-22 says "a template in the jar"; DD-16 puts it in the platform zip. O-38.
5. **Quick mode's branch.** Stage 0 says the branch is `<prefix>/<feature>/plan`, "one branch in quick mode"; DD-24 says one branch holds the plan and the code, without a name. O-6.
6. **The `fix` skill.** It is missing from section 8's 1b row. O-19.
7. **Review fixes.** DD-4 says "the builder gets one fix attempt" per round, and also counts a red precheck as a failed attempt with escalation, but not what follows a red fix. O-5.
8. **`guards.form`.** D-057 makes `java` the default, and `platform.yaml` says `java`. But 1a's `defaults.yaml` and the 1a spec's config block say `powershell`. WP9 sets `java` in `defaults.yaml`.
9. **`decisions.md` copies of DD-17 and DD-25** lack the D-060 additions that `design.md` has (the click-through to each agent; the agents' activity feed as a self-adapting point). `design.md` is current.
10. **Agents' own commands.** Section 4.4's `guard-shell` row lists `test`, `docs`, `questions add`, `review record` and `status`; 1a also allows `questions set-status` and `config get`. Section 7 here sets the list per role.

## 22. Agreements added during the build (binding for wave 2: WP14, WP18–WP21, WP24–WP26)

- **A-1, quick-mode deviation patches.** The `quick-clarify` run writes patches with `D-` IDs to `deviation-patches.yaml`, and quick mode has no `clarifications.md` items. In quick mode a patch needs no clarifications item; the jar records it in `deviations.yaml` with owner `developer`, side `design` and the patch's own `title`. Every other check in section 10.2 applies.
- **A-2, plan template copy.** The jar copies `templates/plan.md` to the plan file before the first planner run, in quick mode too (the `plan` brief says so).
- **A-3, reviewer proof IDs.** An `aisdlc test` run prints its `T-` ID; `review record --test-run <T-id>` accepts it (section 9.6).
- **A-4, `human.pr`.** It carries `link`, `title`, `descriptionFile`, `branch` and `target`. `link` is null when the remote is not ADO (O-41).
- **A-5, `ask.report` text files.** For a `needsText` choice, `ask.report` names a text file inside the feature folder; the jar reads and deletes it, as with `--text-file`.
- **A-6, planner may run `aisdlc check plan`**, and every role may run read-only git (`status`, `diff`, `show`, `log`) during a run (guards, WP16).
- **A-7, quick description.** The `start` skill writes `docs/aisdlc/<feature>/quick-description.txt` and passes `--description-file`; `start` accepts a feature folder that holds only that file.
- **A-8, brief placeholders.** WP22's templates treat `{{clarifications}}`, `{{requirements}}`, `{{deviations}}`, `{{assumptions}}` and `{{operations}}` as text; `{{planFile}}`, `{{contractFile}}` and `{{patchesFile}}` as repo-relative paths; `{{contractSetupNeeded}}` as `yes` or `no`; and `{{previousAttempt}}`, `{{violations}}` and `{{redUntil}}` as the word `none` when empty.
- **A-9, the reviewer has no edit tools.** Its proofs are mostly file-and-line references; a test proof needs an existing failing test.
- **A-10, plan template title.** When the jar copies `templates/plan.md` (A-2), it replaces `<feature>` in the `# Plan: <feature>` title with the feature name; `check plan` rejects the literal `<feature>`.
- **A-11, wiring left to WP21.** `aisdlc.plan.cli.CheckPlanCommand` joins `CheckCommand`'s subcommands. WP18 uses `PlanWriter` for ticks, `Finished by` and revision-log entries, and `ReviseCheck` for revise runs (with `requireRevisionKey=false` for an accepted hand edit).
- **A-12, docs commands.** WP21 registers `aisdlc.docs.cli.DocsCommand` (`docs api`, `docs web`) in `Main.commands()`. WP25's probe fetches catalogue pages through `DocsWeb.forConfig(...).fetch(url, feature, step)`; its request to the Maven mirror's base URL is its own (not on the docs allow list); its tests use a fake `Route`. The PowerShell route (`powershell.exe -NoProfile -NonInteractive -Command`, inline, no script file) is tested only by its command line: it needs a hand check on the VDI (VDI notes).
- **A-13, lint-kit and packaging.** WP21 registers `aisdlc.lint.cli.LintKitCommand` in `Main.commands()`. The platform zip's root is the platform home (`platform.yaml`, `plugin/` and the rest, no prefix folder); `setup` (WP24) places `bin\aisdlc.jar` itself. The dist module packages the `aisdlc-cli` jar from the local repository, so `aisdlc-cli` must be installed before `aisdlc-dist` is packaged (the reactor order does this in a full build).
- **A-14, VCS wiring (WP21).** Register `new PrCommand()` (`pr record|merged|status|retarget`) and `new RestackCommand()`; add `pr open` with `commandLine.subcommands().get("pr").addSubcommand(new PrOpenCommand())`. The engine builds the adapter with `AdoStub.forFeature(root, ProcessRunner.system(), config, feature)`; when `createPrLink` is empty it uses `stub.byHandText(source, target)` (A-4). A phase starts with `Branches.createPhaseBranch(...)`, which records `baseCommit` for restack. `pr open` creates the `prs[]` entry (`kind`, `phase`, `branch`, `target`, `preparedAt`, `headCommit`, `file`, `link`). Catch `PushFailedException` (exit 4) as `stop infrastructure` and `RestackConflictException` as `human resolve-conflict`. `restack` and `pr retarget` are never run by agents.
- **A-15, contract wiring.** WP18's `ClarifyPatches` calls `DeviationPatchService.review(feature)`, shows each accepted verdict's `diff` as `ask.detail`, then `accept(feature, step, ids)`; `missingPatches(feature)` joins the stage-5 exit check. WP11 reads `target/aisdlc/contract-calls.jsonl` (`violations` is an array of validator messages) and compares `EffectiveContract.currentSha256()` with `state.contract.effectiveSha256`. WP14 reads deviations with owners through `DeviationsFile.read(...)`. Contract-test templates are `platform/templates/contract-test/*.tpl`. The IT needs `AISDLC_JDK25` set to a JDK 25 home.
- **A-16, build wiring.** WP21 registers `new PrecheckCommand()` and `new TestCommand()` (`aisdlc.build.cli`). The build service never writes the state: WP19 and WP20 call `PrecheckService.index(state, result)` after a counted run and set the `mechanical` marker through a `RunObserver`. A pending check is `work.pendingCheck` with an optional `treeHash`. Accepted skips use the test ID `pkg.Class#method`, or `pom.xml#surefire:skipTests=true`-style keys for POM changes. A POM that adds repositories is red `pom-repository` and Maven does not start (DD-15).
- **A-17, install wiring.** WP21 registers `SetupCommand`, `DoctorCommand` and `UpdateCommand` (`aisdlc.install.cli`); `update` declares its own `-h/--help` because its `--version <v>` clashes with the inherited `-V/--version`. `start` appends the repo to `<user home>\repos.json` (`{repos:[{path, addedAt}]}`), which `update` reads for open runs. `doctor --probe` finds WP25's checks through `ServiceLoader` (`aisdlc.install.ProbeHandler`, registered in `META-INF/services`). `setup` changes exactly two user variables: it appends `<user home>\bin` to `Path` and sets `COPILOT_AUTO_UPDATE=false`, through inline `powershell.exe -Command` registry calls, never run for real on the laptop (VDI note C7).
- **A-18, report wiring.** WP21 registers `new aisdlc.report.cli.ReportCommand()` (`report`, `--measures`, `--export`). `pr open` and the fix path call `AuditReport.write(feature, branch)` and `PrDescription.write(feature, branch)`; `PrDescription.parts(...)` gives `title` and `description` for `human.pr` (A-4). The measures read history events `step.issued` (with `work` for task and fix steps), `step.reported` and `run.ended` (`why: stop`); the engine keeps those names. `aisdlc-report` depends on `aisdlc-docs` for `DocsLog.count`.
- **A-19, engine foundation (WP17).** Stage handlers, interceptors and the check runner are built by class name in `StepRegistry.standard(engine)`; a later package replaces its stub file (same class name, public `(Engine)` constructor) and changes no WP17 file. Owners implement `StepOwner` (`afterAgent`, `afterChoice`, `onAbandon`); `StageHandler.prepare` runs before every `decide` (WP18's `PlanStage` copies the plan template there with `ctx.copyTemplateIfMissing`); build, review and fix work implement `AttemptOwner.workSpec`, and `AttemptLoop` does attempts, escalation, saves and restores. Per-phase skips are recorded as a `P<n>: ` prefix on the skip reason. The quick description file is kept. Tests that assert stub behaviour move with the stub: WP18 updates `EndToEndTest`'s stage-6 lines and `LifecycleTest.advanceFromStage5…`; WP21 updates the skip-7 line of `LifecycleTest.skipNeedsAReason…`.
- **A-20, for WP21's integration pass.** Fix `TreeState.restore` in core (its `git clean` can delete an untracked parent folder of the feature folder; the engine's `AttemptLoop.restoreTree` restores file by file), add `FeatureState.Skip.phase` and `FeatureState.Attempt.reportedModel`, and update `StateCommand`'s skip help ("0 to 5").
- **A-21, PR deviations section (lead's call).** A PR description's "Contract deviations" section lists every deviation of `clarifications.md` (the `D-` items), each with its side and owner, and says which are patched into the effective contract (from `deviations.yaml`). WP14's renderer listed only the patched ones; WP21's integration pass extends `PrDescription` (and the audit report's section, for the same reason).
- **A-22, the 1b eval (WP26).** Agents never run the Maven wrapper; the jar runs Maven through `aisdlc test` and `precheck`. The eval's `--allow-tool` list is `shell(aisdlc:*)`, read-only git (`status`, `diff:*`, `show:*`, `log:*`) and `write`. Each model run gets its own copy of the sandbox plugin with only that stage's skill made model-invocable. A smoke run (`-MaxPhases 1`) costs 3 premium requests; a full run costs 1 + 2 × phases. The grader reads `PC-*.json` and the state as in sections 5 and 6.4; a mismatch will show as a failed check on the first run.
- **A-23, probe (WP25).** `precheck.inStep` becomes a probe key (`Config.PROBE_KEYS`, WP21's integration pass), so check 13 can write it. Confirmed on 1.0.96 by the lead: `--plugin-dir` works in `-p` (every eval run used it), and the `-p` JSON stream carries `subagent.started` (`toolCallId`, `agentName`, `model`, …) and child `tool.execution_complete` events with `parentToolCallId`. `aisdlc-probe` also depends on guard, watch and ingest. The platform zip includes `probes/`.
- **A-24, build loop (WP19).** WP21 registers `new aisdlc.engine.cli.TaskCommand()`; `EndToEndSlice1bTest` uses `StepRegistry.standard(engine).withCheckRunner(new PrecheckCheckRunner(engine, fakeMaven))`. The precheck runner writes `prechecks` entries and the `mechanical` marker (A-16 wins over WP17's "a runner never writes the state"). `contract.redUntil` is cleared when its task is committed. After each tick on a locked plan, `documents.plan.acceptedBlob` is updated, so WP18's document lock does not treat ticks as hand edits. `BuildStage.prepare` adds missing `phases[]` entries from `plan.md`.
- **A-25, review loop (WP20).** WP21 registers `new aisdlc.engine.cli.ReviewCommand()` (`review record`) and `new aisdlc.engine.cli.CommitCommand()` (`commit`). After the last allowed round a fix still runs; once committed, the stage is `done` if no blocking finding is open, else `stop review-rounds`. Blocking findings that survive a round add one failed attempt in total. A person's `aisdlc commit` on work agents attempted gets `AI-Assisted: partial`. `DispatcherTest` keeps a `BUILT` set of replaced stub stages; each package adds its stage there.
- **A-26, PR stages, finish and fix path (WP21; lead's calls, for review).** `PrSteps` carries out section 8.7 for stage 7, stage 10 and `pr open`. A PR whose branch moved before its number was recorded is prepared again with a new `headCommit` (its `preparedAt` stays); a recorded PR is never prepared again. A phase PR targets the phase's recorded base, so after `restack --onto main` it is `main`. In quick mode P1's state entry takes the plan branch as its branch and `branches.base` as its base, so the one PR is reported as a phase PR. `finish` answers `human run-command` with the `pr open` or `pr record --branch` commands while a PR has no number; it needs the plan PR only when stage 7 was not skipped. The fix path: `fix` is refused unless the phase's PR is prepared; the fix commit also holds `reviews/<short>-pr.md` and the refreshed `reports/p<n>.md`; it always ends with `human restack` (the message says when no phase is above). A person's `aisdlc commit` during a fix is refused off the phase's branch and marks the fix `partial` or `by-hand`. Skips are recorded with `Skip.phase` (old `P<n>: ` prefixes are still read); the measures' `skippedStages` entries gain a `phase` key. No `step` path runs `restack`, so A-14's mapping of `RestackConflictException` to `human resolve-conflict` is not used: restack stays human-run (DD-10).
- **A-27, fixes from the eval with real agents (WP41 and the lead; lead's calls, for review).**
  - **A task is not done until the tests it names have run** (red kind `task-tests`).
    - After a green precheck in a task attempt, every `Tests` entry must match a passed test ID. `Class` matches the class, `pkg.Class` and nested `Class$Inner`. `Class#method` also allows Surefire's `()`, `(...)` and `[n]` suffixes.
    - An entry with no match makes the attempt red: counted, saved and restored. The next brief names the missing tests. The `attempt.failed` event carries `kind` and `missingTests`.
    - A test that was only skipped does not count, even when the skip is accepted. Plain `task done` is checked too; `--by-hand` is not.
    - The report-mode `<task>-violations` attempt is not checked.
  - **`check plan` code `tests-name`:** every `Tests` entry must be a class name or `Class#method`, so the planner fixes a bad entry before any builder starts. The planner's instructions say the same.
  - **`aisdlc mkdir <folder>...`** (builder role only, Java guard and `guard.ps1`). Copilot 1.0.96's file tools do not create folders, and a shell `mkdir` needs approval.
    - The folder is created relative to the repo root.
    - It refuses absolute paths, `..`, wildcards, segments ending in a dot or a space, `.git` at any depth, `docs/aisdlc/` and `.aisdlc/`, and a path that exists as a file. The rules are checked on the given name and on the real on-disk name.
    - While a task attempt is open, the folder must lie inside the task's `Files`: under a glob's fixed prefix, or an ancestor of a literal file path. During a fix, only the protected paths are refused. With no build or fix step open, it refuses.
    - The builder agents and the `build-task`, `review-fix` and `phase-fix` briefs say: "The file tools do not create folders, so run `aisdlc mkdir <folder>` (a path from the repo root) before you write the first file in a new folder."
  - **An abandoned review-comments run** (clarifications or plan) clears its stored hash, so **Send back** works again. Comments runs are marked in the step's data.
  - **The eval's cost cap** is 100 AI credits per run (the user's choice). With 30, the full run stopped when the CLI ended every later subagent at the cap.
- **A-28, a phase nobody reviewed cannot pass stage 9 silently (the lead, from the third eval run; lead's call, for review).**
  - In the run, a builder raised a question for the API designer (the contract's 404 has no body; the standards ask for problem details). At stage 9 the jar's first answer was therefore the human step `export-questions` (8.3 item 7), and the model rightly stopped. `state advance` then passed stage 9: its exit check asked only for no open blocking finding, and a phase with no review has none.
  - **Stage 9's exit check also fails when no reviewer round has run on the phase.** A developer who means to go on without a review says so, with `aisdlc state skip 9 --reason` or `--override` with a reason; both are recorded.
  - **The build eval does the human step `export-questions`** as the developer would: it exports the questions, nobody answers them, and it runs the model stage the jar ended that way once more (one more premium request; at most twice a stage). After each model run it runs `aisdlc step` once and needs `done` before it advances, so a model run that ended early ends the eval with the jar's reason.
- **A-29, plain English for instructions to the models (D-067; the user's request, lead's calls on the rules).**
  - `aisdlc.lint.WritingCheck` scores Markdown: the share of sentences that pass every rule. Front matter, fenced code, comments, tables and headings are skipped. Inline code, a link, a URL or a placeholder is one word. Each list item is a paragraph.
  - Rules: `long-instruction` (an instruction over 20 words: a sentence that starts with a verb, or whose main clause does after "If ...,"), `long-sentence` (any other over 25), `passive` (in an instruction's main clause), `two-instructions` ("and" or "then" joining a second action), `long-paragraph` (the 7th sentence on), `avoid-word` (our own list, such as "in order to" and "utilize").
  - `lint-kit` gains the code `writing`. Every `.md` file under `skills/`, `agents/` and a team kit's `instructions/` must score at least 80%. `LintOptions` carries the minimum; the old constructor keeps 80.
  - `PlatformWritingTest` holds the brief templates and `platform/instructions` to the same minimum on every build.
  - `aisdlc lint-writing <file|folder>... [--min <percent>] [--json]` lists each failing sentence. Agents cannot run it: it is on no role's list.
- **A-30, review fixes in install, lint-kit and the probe (findings A10, A18, A24, M4, M8, m10, m15; FP5).**
  - **Plain plugin and version names (A10).** A plugin name has letters, digits, `-`, `_` and `.`, starts with a letter or digit, and has no `..`, no trailing dot and no separator. `lint-kit` (code `plugin-json`), the team kit and the plugin publisher check it; the publisher's folder must sit directly under `plugins\` before anything is deleted. `update --version` is checked the same way, and the download folder must sit directly under `downloads\`.
  - **What a plugin may hold (A18).** `plugin.json`, `lint-budget.json` and Markdown files at the root; under `skills/` and `agents/`, only `md`, `txt`, `json`, `yaml`, `yml` and `csv` files. Anything else (a link, another kind) is the new code `plugin-content`. `plugin-hooks` also covers `hooks.json` and `.mcp.json` anywhere, and an agent's front matter `hooks`, `mcp-servers` or `mcpServers`. Every `.md` file under `agents/`, at any depth, is an agent. An agent needs an explicit `tools` list without `*` (code `agent-web-tool`; `[]` is allowed). `setup` and `update` render only the allowed files, through a staging folder. `LintCodes` now has 16 codes.
  - **The kit goes back on failure (A24).** After checking out the newest tag, the team kit returns to its previous position on any failure.
  - **The command starts the versioned jar (M4).** `aisdlc.cmd` ends with `java -jar "%AISDLC_HOME%\bin\aisdlc.jar" %* & call exit /b %%errorlevel%%`, so the exit code is kept and a rewrite of the `.cmd` during a run does no harm. The jars are copied first, the `.cmd` last. `update` activates the new version before it migrates the state, and writes `install.json` right after. Updating to the running version keeps its jar, and a different jar under the same version is refused ("use a new version number"). An old install keeps its old `.cmd` until one update runs as `java -jar <platform home>\bin\aisdlc.jar update ...`.
  - **`update` needs the UI jar (m15):** it refuses a folder without `aisdlc-ui-<version>.jar`; `setup --from` still only warns.
  - **The probe writes the settings so far before a UI check (m10),** so check 9 sees check 1's `ui.sdk`. On a plugin clash, check 9 fails and records `ui.runtime.pluginFolders: none` (M8; 1c B-22).
- **A-31, review fixes in the precheck, the test command, the contract and git (findings A3, A4, A8, A9, A12, A19, A22, A25; FP4).**
  - **The judge cannot be bent from config (A3).** `precheck.command` and `test.command` must start with `{mvnw}`, and no argument may hold `& | < > ^ % "` or a line break (cmd.exe runs `mvnw.cmd`). `branches.remote` must be a plain remote name (`^[A-Za-z0-9][A-Za-z0-9._-]*$`, no `..`). Otherwise exit 2, and nothing runs. These keys stay settable per repo: teams need their own Maven arguments, and the guard keeps agents away from `.aisdlc/config.yaml` (A-32).
  - **Build settings are test configuration (A4; lead's call: red until the developer accepts it).** Any change under `.mvn/`, to `mvnw` or `mvnw.cmd`, or a `pom.xml` the parser cannot read is a `testConfigChanges` key (`#added:<hash>`, `#changed:<hash>`, `#deleted`, `#unreadable:<hash>`), so the precheck is red `pom-tests` until accepted. Files git ignores are skipped, except the ones Maven reads itself; line endings alone are not a change. Missing tests are counted whenever Maven exits 0, also with no report, and a run with fewer tests never becomes the baseline unaccepted.
  - **The verdict order (A8):** timeout, compile error, failing tests in the reports, wrapper, dependency, JVM crash, test failures seen only in the log, unknown. A dependency problem is recognised only on Maven's own resolution lines. A changed `pom.xml` also turns a JVM crash, an early timeout and a failure before compiling red.
  - **Restack never overwrites the remote (A9).** When `<remote>/<branch>` has commits the local branch lacks, restack refuses (exit 3), names them, and says to run `git rebase <remote>/<branch>` first.
  - **The patch question (A12)** lists the operations, then a line difference of the YAML for each location (`-`, `+`, 3 lines of context), never cut. This replaces 10.3's 40 lines a side (DD-22 N-9). A new refusal, `location-too-broad`: a location in the pinned contract above an operation, or above a schema property outside an operation, unless the patch only reads it or moves it whole to a new name beside it (a rename). The griller's instructions now ask for the finest location.
  - **The effective contract is checked (A19).** `EffectiveContract.verify()` generates it again in memory from the pin and `deviations.yaml` and compares, line endings aside. A difference ("edited by hand", "deviations.yaml changed since ...", "pinned again", no pin, "cannot be generated again") makes the precheck red `effective-contract` when contract tests are `on` or `report`, and Maven does not start. The header's hash of `deviations.yaml` is taken over LF text, and the pin accepts a CRLF checkout.
  - **A selector that ran no test is red (A22),** kind `no-tests`; with `--expect-fail` it is not a red run (exit 1, not recorded). With no selector, zero tests stays green.
  - **`pr status` flags any merge into the feature's branches (A25):** the plan branch, a phase branch, or any branch under `<prefix>/<feature>/`.
  - **A fresh Windows clone builds (the lead).** With Git for Windows defaults (`core.autocrlf=true`) one contract test failed, because it edited CRLF text by lines; the test now reads its contract as LF. The full build was also run on such a clone.
- **A-32, review fixes in the guards (findings A1, A3, A16, A21 and smaller points; FP1, both forms, shared vectors).**
  - **An `aisdlc` call counts wherever it stands (A1):** after an assignment, inside `try`, `if` or a script block, inside `( )` or `$( )`, and as an argument of `Write-Output`, `&`, `.` or `Invoke-Expression`. A word whose base name is `aisdlc` (with `.cmd`, `.exe`, `.bat` or `.ps1`), or an `aisdlc*.jar` after `-jar`, is a call. `docs/aisdlc` is a folder, not the program, unless it stands first. `iex` and `Invoke-Expression` expand their quoted argument, as `-Command` does, and a double-quoted string holding `$(` is read as code. Every segment is also judged as a shell command, so the word `aisdlc` cannot hide a write. So `echo aisdlc state advance` now asks.
  - **The `powershell` tool's commands are cut outside quoted text only (A16),** following PowerShell's quoting (a backtick escapes inside double quotes; `""` and `''` are escaped quotes). Quoted text with a space is prose: write verbs, redirects and web clients are not looked for in it, but paths are. A one-word quoted text is still read (`& "Set-Content"`), and `>` inside quotes is never a redirect. When unsure, the guard cuts at every separator as before: a backtick or `#` outside quotes, a here-string, `$(` inside double quotes, an unclosed quote, any non-ASCII character, a segment that runs a string as code (`iex`, `-Command`, `cmd /c`, `Start-Process`, `Add-Type`, a script block), and any tool other than `powershell`.
  - **No agent step changes the build settings (A3, the guard's half of A-31).** Every role is denied edits and shell writes to `.aisdlc/config.yaml`, `.aisdlc/templates/**`, `.mvn/**`, and `mvnw` or `mvnw.cmd` in any folder. Reading them and running `./mvnw` stay allowed; `./mvnw ... > log.txt` is denied during a step.
  - **Git may not move the branch or its commit during an agent step (A21):** `git switch`, any `git reset`, `git revert`, `git cherry-pick`, `git stash` (but `list` and `show`), and `git checkout` without `--` are denied. `git checkout -- <file>` and `git checkout <commit> -- <file>` stay allowed. Other ways remain (`git branch -f`, `update-ref`, `symbolic-ref`, `bisect`, `am`); the jar's own branch and HEAD checks are the real fix (DD-15).
  - **Smaller points.** No role may edit another feature's `docs/aisdlc/<feature>/` with a file tool or a shell write that names it. `git submodule` is a remote command (only `status`, `summary` and the bare command pass; `foreach` is denied). `aisdlc contract effective` is on no agent role's list, so it is denied in every agent step, in all the forms above.
  - **The PowerShell form names a stable script (O-11).** From the stable jar, the guard installer copies `guard.ps1` beside it as `aisdlc-guard.ps1` and the hook names that copy; `setup` and `update` refresh the copy with the jar. From a jar elsewhere, the platform's script is named as before.
  - **Known wrong denies:** prose in wrapped forms or with a non-ASCII character is cut at every separator; a one-word quoted value that is a write verb (`--title "copy"`) is read as one; a shell command that only reads from another feature's folder is denied.
  - **Tests:** `aisdlc-guard` 938 (857 vectors); the PowerShell suite 842 of 842 under pwsh 7, plus 14 vectors run on their own.
- **A-33, review fixes in the engine, questions and plan (findings A2, A5, A6, A7, A11, A13, A14, A15, A16, A17, A20, A21, A23 and smaller points; FP2).**
  - **One feature cannot clear another's run (A2).** A lifecycle command, the end of a run, and `step --abandon` clear `guard.json` only when it holds the run that ended, or a run no feature still holds live.
  - **A tick the jar did not make (A5)** fails `check plan` (code `tick-unrecorded`) and the stage-8 exit check, and answers `stop` `hand-edit` at the next step from stage 6 on.
  - **The stage-4 check reads how answers were recorded (A6).** A blocking question with no answer is open whatever its status, `deferred` included. One whose answer is the accepted recommendation counts as an assumption whatever status the griller sets. A developer who types the recommended text word for word also carries an assumption.
  - **Commits take their message from a file (A7):** `git commit -F` with a UTF-8 temp file, so quotes, `$` and line breaks stay exact. A tick whose commit fails is put back.
  - **A plan revise run keeps open tasks (A11).** It fails (`task-removed`) when it drops an unticked task not listed as waived or deferred, and (`plan-check`) when it brings in a `check plan` failure the plan did not have. Failures the plan had stay warnings (`plan.revised.planCheck`). This tightens 8.9, where `check plan` only warns; an accepted hand edit keeps the old rule.
  - **A re-ingest that changed chunks reopens the work (A13).** A stale blocking question or a stale finding fails the stage-4 check and `check clarifications`. The next step runs the contract check again and one griller run on the changed chunks: a grill round at stage 4 (even past `grill.maxRounds`), an uncounted clarify run at stage 5. The grill-round brief gains `{{changedChunks}}`. New history: `grill.stale-round`, `contract.recheck-failed`.
  - **A second answer to a processed question is late again (A14),** and an answer counts as late from when the last stage-5 griller step was issued (A20).
  - **A stage-11 revision that adds a phase (A15)** runs on the top phase branch and moves the feature to stage 8 of the new phase (history `phase.added`).
  - **Text out of the command line (A16, the engine's half).** `review record --from <file>` takes one JSON object from a file in the feature folder and deletes it. The griller and the planner write questions to a file and use `questions add --from`, which now deletes the file once recorded. The builder and the reviewer keep the flag forms, because they may not write that file; their instructions keep `;`, `&`, `|` and line breaks out of quoted text, and the guard cuts only outside quotes (A-32).
  - **A team agent's model comes from its own plugin (A17),** found by its prefix (the team kit's `plugin/agents`, or `<user home>/plugins/<prefix>/agents`), after the platform's tier mapping.
  - **The loop checks the branch and HEAD (A21, the jar's half).** Before the check, the precheck and the commit, the branch must be the expected one, and HEAD the start commit or a descendant made of recorded commits. Otherwise `stop` `check-failed`.
  - **`state advance` refuses when the stage, the phase or the open step changed while its check ran (A23).**
  - **Smaller points.** `checks.coverage.blocking: true` blocks stage 8's advance even with `--override`. `task reset` refuses done or superseded work, work of another phase, and the wrong branch. `--text-file` takes only `answer-*.txt` (`questions answer`) or `choice-*.txt` (`step --after`), directly in the feature folder. `start <feature> --mode quick --make-folder` makes the feature folder for the quick-start skill. The `next` skill no longer runs `--override`; the developer runs it.
  - **Tests:** core 171, questions 58, plan 58, engine 385 (FP2's run), each hostile case first failing on the old code.
