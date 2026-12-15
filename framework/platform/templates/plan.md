# Plan: <feature>

This record is the build plan. The build follows it, task by task. The items marked EXAMPLE below show the format. Replace them. Keep every section. If a section has nothing, write `None.` under it. Do not tick a box and do not write `Finished by` lines or the revision log: the jar does.

## Approach

Weigh two ways to build the feature, then choose one.

- Option A: EXAMPLE, replace this line. One way to build it, and what it costs.
- Option B: EXAMPLE, replace this line. Another way, and what it costs.
- Chosen: A, because EXAMPLE, replace this line.

## Phases

Each phase becomes one pull request. Number the phases P1, P2 and so on, with no gaps. Keep a phase to `plan.phase.maxTasks` tasks or fewer. A task line is `- [ ] P<phase>-T<n>: <title>` with the keys below it:

- `Kind`: `code` (the default), `contract-setup` or `scaffold`. The contract-setup task comes first (P1-T1) when the brief says the service has no contract-test setup. A `scaffold` task is the first task in a new repo: it makes the project from the library template.
- `Files`: paths or globs the task may change, with forward slashes, relative to the repo root. Never `..`, and never under `docs/aisdlc/` or `.aisdlc/`.
- `Requirements`: FR and TR IDs from clarifications.md, or `none`. In quick mode the requirement is `QR-01`, with its TR IDs if there are any.
- `Relies on`: C-, D- and A- IDs from clarifications.md that the task depends on, or `none`.
- `Operations`: operationIds (or `METHOD /path`) of the contract the task implements. Every operation of the contract must appear in some task.
- `Tests`: test classes or `Class#method`. `none` only for a contract-setup or scaffold task.
- `Needs`: only when the task waits for a linked feature in another repo. Write `Needs: <linked feature>#P<n>` when that phase must be built first, or `Needs: <linked feature>#released` when the library must be released first.
- `Uses`: only when the task uses a microskill. Give each skill's ID with the reason in brackets, for example `Uses: concurrency.parallel-calls (three calls run side by side)`. The jar adds the skills its rules match.
- `Revision`: only in a revise run. The REV ID the brief gives you, on every task you add or change.
- `Superseded by`: only when a task is split. The IDs of the tasks that replace it.

### P1: EXAMPLE, replace this phase title

Goal: EXAMPLE, replace this line. What the phase delivers when its pull request is merged.

- [ ] P1-T1: EXAMPLE, replace this task title
  - Files: src/main/java/**/example/**, src/test/java/**/example/**
  - Requirements: FR-01
  - Relies on: none
  - Operations: exampleOperation
  - Tests: ExampleContractTest, ExampleServiceTest#doesTheThing

## Deviations

One row for each deviation (D- item) in clarifications.md: the side its answer chose, how the build handles it, and the tasks that carry it. If there are none, write `None.` under the heading.

| Deviation | Side | Handling | Tasks |
|---|---|---|---|
| D-000 | design | EXAMPLE, replace this row. What the build does about it. | P1-T1 |

## Risks

- EXAMPLE, replace this line. What could go wrong, and what the plan does about it.

## Deferred and waived

Every requirement or deviation that no task covers, with the status `deferred` or `waived` and who agreed. If there are none, write `None.` under the heading.

| Item | Status | Reason | Agreed by |
|---|---|---|---|
| FR-00 | waived | EXAMPLE, replace this row. Why it is left out. | developer |

## Revision log

None.
