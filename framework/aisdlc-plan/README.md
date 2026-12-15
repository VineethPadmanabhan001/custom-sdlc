# aisdlc-plan

Makes sure that the build plan an AI agent writes covers everything that was asked for, and that nobody quietly changes work that is already done.

## What it does

- Reads `plan.md`, the build plan of a feature (one piece of work): its phases, its tasks, and the tables of deviations and deferred items. Each phase becomes one pull request.
- Checks the plan. Every requirement, every API operation and every deviation (a kept difference from the contract) must have a task, and every code task must name its tests.
- Gives two kinds of results: failures, and warnings that never fail the check.
- Compares a revised plan with the accepted one, and refuses changes that a later run may not make, such as editing a finished task.
- Writes the few lines of the plan that belong to the tool: the tick of a task, its `Finished by` line and the revision log. It leaves every other byte as it was.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-questions`
- **Used by:** `aisdlc-cli`, `aisdlc-engine`, `aisdlc-report`
- **Commands:** `aisdlc check plan` (extended in `aisdlc-engine`, which adds the warnings about skills and linked features)
- **Main outside library:** picocli, for the command

## Start reading here

| Class | What it is |
|---|---|
| `PlanDoc` | The parser and the model of `plan.md`. Its `Task` record gives typed access to the keys of a task. |
| `PlanCheck` | All the checks, each with a fixed code, and the two lists of warning codes. |
| `PlanInputs` | What the checks need besides the plan: the mode, the clarifications, the contract's operations, the settings. |
| `PlanKnowledge` | What the checks need to know about skills. The engine fills it in. |
| `ReviseCheck` | The rules for a changed plan: what a run may add, change and replace. |
| `PlanWriter` | Changes single lines of `plan.md` for the tool. |
| `ContractOperations` | The list of operations of a contract file, for the coverage check. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-plan -am "-Dtest=aisdlc/plan/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The format of `plan.md` is stated in four places: `PlanDoc`, `platform/templates/plan.md`, `platform/plugin/agents/planner.agent.md` (the instructions of the agent that writes the plan) and `docs/usage-guide.md`. Change them together.
- The planner also gets the list of checks in `platform/templates/briefs/plan.md`. If you change that file, the test `NoNewInputTest` in `aisdlc-engine` fails until you update what it expects.
- The user runs the engine's version of the command (`CheckCommand.Plan`). The engine also calls `PlanCheck` in `PlanStage` and `ReviseCheck` in `ReviseRuns` and `DocumentLocks`. Run the engine's tests after a change here.
- `ContractOperations` reads the contract file itself, so that this project does not need `aisdlc-contract`. `PlanInputs.setupPresent` looks for the same file as `ContractSetup.isPresent` there. If the name or place of `aisdlc-contract.properties` changes, change both.
- `PlanDoc` never fails on a bad plan. It keeps what is wrong, and `PlanCheck` reports it.

## Extend it

### Add a key to a plan task

`Needs` (a task waits for work in another repo) is the example to follow.

1. Add a method to the record `PlanDoc.Task`. The parser already keeps every `- Key: value` line under a task, so often one line is enough: `return list("My key");`. For entries with a reason in brackets, see `usesWithReasons`.
2. Make the key optional. A ticked task may not be edited any more (`ReviseCheck`), so a plan that is being built could never get a new required key.
3. Check its form in `PlanCheck`. See `needs`, which only warns. A required key goes into the list in `keys`.
4. Describe it in the four places named above.
5. The builder sees the key with no more work: its brief (the instructions for one run) holds the task's lines as they stand in the plan. If the tool must act on the key, do that in `aisdlc-engine`, as `NeedsCheck` does.
6. Copy `NeedsKeysTest`. `Fixtures.change` puts a line into the sample plan, and fails if the text to replace is not there.

### Add a check to `check plan`

1. Add a code to `PlanCheck.CODES`. The list is in the order of the report.
2. Write a small method that adds a `Failure` with the code, the task or ID, and a message that says how to fix it. Use the list `live`, which leaves out tasks that were replaced by others.
3. Call it in `check(PlanDoc, PlanInputs, Set)`.
4. If it needs a new fact, add a component to the record `PlanInputs` and fill it in `gather`. Keep the shorter constructor for the tests.
5. Explain the code in `platform/plugin/agents/planner.agent.md`, under "Fixing a plan the jar checked", and add it to the table in section 6.1 of `docs/slice-1b-spec.md`. By default the planner gets one more try with the failures, so the message and this line must be enough.
6. In `PlanCheckTest`, add a test with `assertCode`, and add the code to `everyCodeIsCovered`. `theSamplePlanPasses` must stay green. So must the engine's tests, which have sample plans of their own.

### Add a check that only warns

1. Put the code in a list of warning codes, not in `CODES`. The tests compare `WARNING_CODES` and `NEEDS_WARNING_CODES` with fixed lists, so either update those tests or start a new list, as `NEEDS_WARNING_CODES` did.
2. Add the failure to the second list of `PlanCheck.Result`, at the end of `check(PlanDoc, PlanInputs, Set)`.
3. If the check needs the skill catalogue or the linked features, let the engine pass the facts in, as `PlanKnowledge` does. This project does not depend on `aisdlc-knowledge`.
4. Test that the failures stay the same with and without the new warning. Copy `checkPlanWarnsAboutNeedsAndNeverFails` in `NeedsKeysTest`.

## Do not break

- Only the tool ticks a task, when it commits it. A tick with no finished work in the feature's state fails the check with `tick-unrecorded`.
- The ticks and the `Finished by` lines are more than decoration. When the local state is lost, `StateRebuild` in `aisdlc-engine` reads them back.
- Warnings stay out of the failures. A warning must never start another run of the planner, fail a revision or need an override.
- `PlanWriter` changes only the lines it must. Line endings and a byte-order mark stay as they are, so that a commit shows only the real change.
- A revision never edits, unticks or removes a ticked task. An open task may go only if new tasks replace it, or if it is listed as deferred or waived.
- The failure codes are fixed names. The planner's instructions and the JSON output of the command use them.
