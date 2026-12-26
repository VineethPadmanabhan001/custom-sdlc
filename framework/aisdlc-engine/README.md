# aisdlc-engine

This project decides what happens next in the workflow: it keeps the order of the steps, hands each one to an agent or a person, checks the result, and leaves every move to the next stage to the developer.

## What it does

- Keeps the order. A feature is one piece of work, with its own folder `docs/aisdlc/<feature>/`, its own branches and its own state file. `aisdlc step` gives the one next step of a feature and nothing else.
- Does itself what needs no judgement: commits, pushes, checks, and the precheck (the full Maven build of the service).
- Writes the brief for each agent. A brief is one Markdown file with the job, its inputs and its rules.
- Never starts an agent and never calls a model. A front end does: the skills in the Copilot CLI, or the web UI. It carries out the engine's answer and reports back.
- Checks what an agent left behind. It reads files and runs the build; it never trusts what an agent says about its own work.
- Saves and undoes a failed attempt, then tries again, and stops for the developer after a fixed number of failures.
- Tells the guards who works now. The guards are the rules that refuse an agent's unsafe tool calls (module `aisdlc-guard`).
- Records each event in the state's history. The web UI's audit trail is built from it.
- Helps with merges. When a restack or a sync pauses at a conflict, an agent (the resolver) settles the files and asks the developer what it cannot decide. Then the full build runs, and only a green one is pushed.
- Drives an API library from the application. Some teams keep an API's code and tests in a library repo that a small application takes as a dependency. The engine asks once which case it is, clones the library, and starts a linked feature there from the application's record.
- Removes the scratch files it left on the machine (`aisdlc cleanup`): build logs, drafts and leftovers. The record, the branches and the clones stay.

**How one step runs, from `aisdlc step` to the next answer**

1. `StepCommand` (or the web UI, in its own process) calls `StepEngine.step`. The engine reads the state through `StateStore` of `aisdlc-core`: one JSON file per feature, `.aisdlc/local/<feature>.json`, with one writer at a time (the lock file `state.lock`), a revision number and a hash.
2. The engine ends what is over. Each open step has a lease, a time limit (`steps.leaseMinutes`, 240 by default). When it has run out, the code the agent changed is saved under a git ref and undone, and the step is closed. A step that is still open is shown again, without its token. A step held by the other front end, or a live run of another feature, is refused (exit code 3).
3. Nine checks that hold in every stage run first, in a fixed order. Each is a `StepInterceptor`: a precheck that still runs, a restack paused at a conflict, a locked document changed by hand, a late answer to a question, and so on. The first one that answers or refuses wins.
4. Otherwise the `StageHandler` of the feature's stage decides. `StepRegistry.standard` says which class that is. The handler does the mechanical work, then answers through the `StepContext`.
5. The `Answer` has one of five kinds. `done`, `human` (only the developer can do this) and `stop` (it cannot go on) end the run. `agent` and `ask` (a question or a choice for the developer) open a step: the engine gives it a one-time token and a lease, notes its owner, and writes `.aisdlc/local/guard.json`.
6. For `agent`, `Briefs` has filled in a template and written `.aisdlc/local/briefs/<random>.md`. The front end gives the agent that path, with the one sentence in `HandOff`.
7. The front end reports with `aisdlc step --after <id> --token <token>`. The engine checks the token and gives the report to the step's `StepOwner`, which reads the agent's files or records the choice. Then the engine decides again, so the same call prints the next answer.
8. Work that can fail and be tried again (build tasks, review fixes, fixes after pull request comments) goes through the `AttemptLoop`. After the report it runs the precheck. Green: the work is committed. Red: the attempt is counted, saved under `refs/aisdlc/attempts/` and undone, and the next one starts. After `build.attemptsPerAgent` failures (2) the stronger builder takes over; after twice as many the answer is `stop`.
9. Nothing above moves the feature to the next stage. The developer runs `aisdlc state advance`. `Lifecycle` then runs the stage's exit check and moves the feature on.

**Which class handles each stage**

| Stage | Class | What happens there | Agent |
|---|---|---|---|
| 0 start | `StartStage` | `StartService` has made the folder, the branch and the state | none |
| 1 ingest | `IngestStage` | The developer adds the design, other documents and notes, and says when that is all | none |
| 2 pin | `PinStage` | The developer pins the API contract: a fixed copy that the work is checked against | none |
| 3 contract | `ContractStage` | The design is compared with the contract | none |
| 4 grill | `GrillStage` | The griller looks for open questions; the developer answers them | griller |
| 5 clarify | `ClarifyStage`, `ClarifyPatches` | The answers become `clarifications.md`; the developer accepts each contract change | griller |
| 6 plan | `PlanStage` | `plan.md` is written and checked; then a reviewer reads it once and the planner answers (the plan review, `review.plan`) | planner, reviewer |
| 7 plan-pr | `PlanPrStage` | The plan's pull request is prepared for the developer to open | none |
| 8 build | `BuildStage` | The tasks of one phase, one by one | builder |
| 9 review | `ReviewStage` | Review rounds, and fixes for what they find; none with `review.code: off` | reviewer, builder |
| 10 phase-pr | `PhasePrStage` | The phase's pull request is prepared | none |
| 11 finish | `FinishStage` | Checks that every pull request has its number recorded | none |
| 12 retro | `RetroStage`, `RetroService` | What the team's shared knowledge did for the feature | retro, only when there is evidence |

A phase is one part of the plan with its own branch and pull request, so stages 8 to 10 repeat for each phase. Stage 13 means complete and has no class. Mode `understand` ends after stage 5. Mode `quick` skips stages 1, 3, 4 and 7, and also 2 and 5 when the API does not change.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-ingest`, `aisdlc-contract`, `aisdlc-questions`, `aisdlc-guard`, `aisdlc-plan`, `aisdlc-build`, `aisdlc-vcs`, `aisdlc-report`, `aisdlc-docs`, `aisdlc-knowledge`, `aisdlc-deps`
- **Used by:** `aisdlc-cli`, `aisdlc-runner`, `aisdlc-ui`, `aisdlc-evals`
- **Commands:** `aisdlc step`, `aisdlc start`, `aisdlc status`, `aisdlc state`, `aisdlc mode`, `aisdlc close`, `aisdlc ingest`, `aisdlc input`, `aisdlc note`, `aisdlc check`, `aisdlc knowledge`, `aisdlc needs`, `aisdlc plan`, `aisdlc task`, `aisdlc review`, `aisdlc commit`, `aisdlc mkdir`, `aisdlc fix`, `aisdlc conflict`, `aisdlc cleanup`, `aisdlc retro`, `aisdlc plugin`, `aisdlc pr open`, `aisdlc questions answer`, `aisdlc questions import`
- **Main outside library:** picocli

## Start reading here

| Class | What it is |
|---|---|
| `StepEngine` | The dispatcher: open steps, tokens, leases, reports, and which class decides. Read its methods `step`, `after` and `decide` first. |
| `StepRegistry` | The wiring: the class of each stage, the cross-stage checks in their order, the check runner. |
| `StageHandler` | What a stage must provide. Its Javadoc has the rules for `decide` and the exit checks. |
| `StepContext` | The only way to answer, with all that a stage needs to decide. |
| `Answer` | The JSON that `aisdlc step` prints. |
| `AttemptLoop` | Attempts: counting, checking, saving, undoing, escalating. |
| `Lifecycle` | Moves between stages, skips, and the end of a feature. |
| `ConflictPath` | A restack or sync paused at a conflict: the stops, the questions, the build after it, the push. |
| `LibraryWork` | The API library of an application: the one-tier or two-tier question, the clone, the linked feature. |
| `HumanActions` | One method for each button of the web UI that runs a command. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-engine -am "-Dtest=aisdlc/engine/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The tests run real git in temporary repos (`TestEnv`) and a fake Maven (`FakeMaven`), so git must be on the path. They read the real `platform` folder beside the modules.
- The test classes are also a library (a test-jar). `TestEnv`, `FakeMaven`, `BuildFakes` and `SampleStory` are used by the tests of `aisdlc-runner`, `aisdlc-ui` and `aisdlc-evals`. After you change one, run those tests too.
- Three readers depend on the form of an answer: `platform/plugin/skills/references/drive.md` (what the Copilot CLI does with it), `aisdlc-runner` and `aisdlc-ui`. `AnswerJsonTest` holds the field order. A new `human` action goes into the list in `Answer`, into `drive.md` and into the UI's `StageTurn`.
- The web UI also reads some texts. `StageTexts` and `StageTurn` cut terminal hints out of the engine's messages by pattern, so keep to the present wording of those hints. `Trail` turns each history event into a sentence by its name; one that it does not know shows as `Recorded "<name>"`.
- The state's fields live in `FeatureState` of `aisdlc-core`. A field whose meaning changes needs a new schema number and a step in its `migrate` method.
- The full rules of the steps are in `docs/slice-1b-spec.md`, section 8.
- Help with merges is in two modules. `Restack` in `aisdlc-vcs` pauses the rebase and writes the field `conflict` of the state. `ConflictPath` here handles every `aisdlc step` while that field is set, and `ConflictCommand` holds `aisdlc conflict ask`, `status` and `undo`. The resolver's questions stay in that field, never in `questions.json`: an answer there would start the griller again. The briefs are `platform/templates/briefs/conflict-resolve.md` and `platform/templates/briefs/merge-fix.md`, the agent is `platform/plugin/agents/resolver.agent.md`, and the skill `/aisdlc:merge` is `platform/plugin/skills/merge/SKILL.md`. Tests: `ConflictPathTest`.
- The API library is found by `ProjectLibraries`: the setting `project.libraries`, else the developer's answer in the grilling, else the internal dependencies that hold controllers. `LibraryWork` is called from `GrillStage` (the question) and `PlanStage` (the clone and the linked feature). It is the one place where a step of one repo writes in another. A repo that is itself a library is found by `ProjectLayout` in `aisdlc-core` (the setting `project.layout`); its briefs then get one more paragraph, see `LibraryLayoutBriefTest`.
- The library's clone goes beside the application, or into the folder of `aisdlc setup --clone-dir`. `Engine.cloneDir` reads that folder from `install.json` in the user home. An engine made without a user home, as in most tests, never reads it, so a developer's own choice cannot reach a test.
- `Cleanup` decides what is a scratch file. `StepEngine` offers `aisdlc cleanup <feature>` once a feature is finished, and the web UI's features list has **Clean up** for the whole repo. When you add a file under `.aisdlc/local`, decide whether `Cleanup` may remove it, and add a case to `CleanupTest`. It must never remove what the audit trail links to.

## Extend it

### Add a warning or a check to a stage

1. Choose the kind. `exitWarnings` only tells the developer something when the stage is left: start with that. `exitCheck` returns failures: the move stops until the developer gives a reason with `--override`. No override helps when `checks.<stage>.blocking` is `true` in the configuration; all are `false` in `platform/platform.yaml`.
2. Override the method in the stage's class. The example to copy is `GrillStage.exitWarnings`, which warns when the questioning agent never ran. Return full sentences; an empty list means all is well.
3. A rule about the text of a document belongs with that document's other rules: `PlanCheck` in `aisdlc-plan`, `ClarificationsCheck` in `aisdlc-questions`. The stage hands those on. A failure there can also send the agent back to work, because the stage runs the same check after each agent.
4. Do not write anything in `exitCheck`: the web UI calls it through `exitLook` each time it shows the stage. If your check must write, put the reading part in `exitLook`, as `PlanStage` does.
5. There is nothing to register. `aisdlc state advance` prints both kinds, also with `--json`. `Lifecycle` records the warnings in the history and an overridden failure with its reason. The UI lists failures on the stage's page, and warnings after the move.
6. Test it. For a warning copy a test of `GrillTracksTest`, for a failure one of `BuildStageTest`. `ExitChecks` swallows an exception thrown by a warning, so only a test shows that a warning is broken. `SmokeTest` in `aisdlc-cli` checks the printed text.
7. Describe it under the stage's "Exit check" in `docs/usage-guide.md`.

### Add a command that only a person may run

`aisdlc needs done` is the example to follow through all these places.

1. Put the work in its own class here, as `NeedsCheck.confirm` does. Refuse with `AisdlcException.refused` while an agent step is open.
2. Add a method to `HumanActions`, with the feature as its first parameter. The command and the button both call it, so both do the same.
3. Add the command in the package `aisdlc.engine.cli`, as `NeedsCommand`, on the base class `EngineCommand`. Register it in `Main` of `aisdlc-cli`; the README there has the steps.
4. Tell the guard. Without this, Copilot's main session can run the command without asking the developer. In `GuardRules` (module `aisdlc-guard`) add it to `HUMAN_ONLY_COMMANDS` and to `humanOnly`. Add the same rule to `Test-HumanOnly` in `platform/guards/guard.ps1`, and cases to `platform/guards/test-vectors.json`, which both must pass.
5. Adjust the tests that hold the list: `HumanOnlyCommandsTest` (the forms and their number) and the map `BUTTONS` in `HumanActionsTest`, which fails while a human-only command has no method. Run `platform/guards/Test-Guard.ps1` too.
6. Add the button in `aisdlc-ui`: a POST with a confirmation, as `TimelineController.needsDone`, and its form in `aisdlc-ui/src/main/resources/templates/stage/turn.html`.
7. Add the command to the "Never run these" rule in `platform/plugin/skills/references/drive.md` and to the human-only table in `docs/usage-guide.md`.

### Change what an agent is told

1. Find the right file. The job itself is a brief template in `platform/templates/briefs`, for example `platform/templates/briefs/build-task.md`. An agent's standing rules are in its file in `platform/plugin/agents`. Text for every agent is in `platform/instructions/platform.instructions.md`, which goes into each brief.
2. Try it without a release. A template of the same name in the service repo's `.aisdlc/templates/briefs/` wins over the team kit's, and that one over the platform's.
3. A new value in a template is a placeholder such as `{{files}}`. Put the value into the map that the stage gives to `Briefs.write` (the `values` method in `BuildStage` and `PlanStage`), also when it is empty: a placeholder without a value stays in the text. Then add its name to the template's list in `BriefTemplatesTest`. Templates have no conditions.
4. `NoNewInputTest` compares the templates for `grill-round`, `clarify`, `plan` and `build-task` with copies in the folder `src/test/resources/slice1c-briefs`. Make the same change in the copy.
5. Check the wording with `aisdlc lint-writing <file>`. `PlatformWritingTest` in `aisdlc-lint` fails for a file below the minimum.
6. Keep it short. A brief over `briefs.maxChars` gives the developer a warning.
7. Tests show that a brief is complete, not that an agent works better with it. For that, run the evals in `framework/evals`. They call real models and cost credits.

### Add a stage or change the order

This is the most expensive change in the project. Stage numbers are stored in each state file, in skips and overrides, and used by other modules and by the guides.

1. Look for a cheaper way first: an exit warning, one more step inside a stage, or a check that holds in every stage. The last one is a class that implements `StepInterceptor`, a line at the right place in `StepRegistry.standard`, and its name in `DispatcherTest`.
2. If it must be a stage, add it at the end, as the retro was. A stage in the middle renumbers all later ones.
3. In this module: the class of the stage, `StepRegistry.standard`, the names and limits in `Stages`, the order in `Lifecycle`, `Engine.isComplete`, the hint and the branch rule in `StepContext`, and `StateRebuild`. `StartService` lists by number what quick mode skips. `PrSteps`, `ReviseRuns` and `TaskCommits` ask for stages too.
4. In `aisdlc-core`: raise the schema in `FeatureState`, migrate old state files, and test that as `StateSchema3Test` does. Add `checks.<stage>` to `aisdlc-core/src/main/resources/aisdlc/core/defaults.yaml` and to `platform/platform.yaml`.
5. Elsewhere: `StageTexts`, `StagePages`, `StageFacts`, `StageVisits`, `StageTurn` and `Trail` in `aisdlc-ui`; `PrService` in `aisdlc-vcs`; and two copies of the rule for "complete", in `KnowledgeInstall` (`aisdlc-install`) and `BuildGrader` (`aisdlc-evals`). Search all modules for the numbers as well: not every place uses the constants.
6. Run the full build. `DispatcherTest` and `PhaseLifecycleTest` show the first mistakes.

## Do not break

- A stage never moves the feature forward. Only `Lifecycle` does, and only the developer starts it. This is what keeps a person in charge. (One move goes back: `ReviseRuns` returns to stage 8 when a late answer adds a phase after stage 10.)
- Answer only through the `StepContext`. It issues the token, the lease, the owner and `guard.json` together. An agent step opened in any other way runs without its guards.
- Never put a token in a brief, a message or the history. The state holds only its hash, so an agent cannot report its own step as done.
- Never hold the state lock while something long runs, such as Maven. `StepContext.update` is for short changes. Long work sets the `mechanical` marker, and then a second `aisdlc step` is refused.
- Keep the owner keys (`stage-8`, `FixPath`, `attempts`). They are stored in open steps and pending checks, and a newer version must still find the owner.
- Push a branch that was rebased over a conflict only after a green precheck of its new tip. `ConflictPath` holds this order: the build first, then `Restack.finishPaused`.
- Agents never clone, fetch or pull. The engine does, in `LibraryWork` and through `aisdlc-vcs`, before any agent of the other repo runs.
- Commit code only when the last precheck of exactly that tree was green (or red only for items the developer has accepted), and undo a failed attempt only after it is saved. `CommitService`, `TaskCommits` and the `AttemptLoop` hold these rules, so go through them.
