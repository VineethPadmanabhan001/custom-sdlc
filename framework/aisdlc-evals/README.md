# aisdlc-evals

It measures how well the AI agents do their work on sample designs whose problems we know, so that a change of prompt, model or Copilot version is judged by numbers and not by a feeling.

## What it does

- Builds its own program, `aisdlc-evals.jar`. It is a tool for the people who maintain aisdlc. It is not part of `aisdlc` and is not shipped to developers.
- `grade` scores a grilling run. Grilling is the stage in which an agent (the griller) asks questions about gaps in a design. Our sample designs have gaps on purpose, and an answer key lists them. The score is how many of them the questions hit.
- `grade-build` checks a finished build of a sample feature: branches, commits, audit reports, pull request texts, the last test run, and the effective contract (the API contract with the changes that were accepted).
- `sdk-run` runs one stage through the same engine as the web UI, without the screens, and then grades it. **It starts Copilot and uses credits.** No other command here calls a model.
- `snapshot` copies the files of a grilling run to a folder. `parity` compares the runs of the terminal and the runs of the UI's engine: do both do the same work?
- The PowerShell scripts in `evals/` make the workspaces, run Copilot and call this jar. There is a folder for each eval (`grill`, `build`, `parity`, `ui`), each with a README that explains how to run it and how to read the result.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-questions`, `aisdlc-contract`, `aisdlc-engine`, `aisdlc-runner`, `aisdlc-copilot`, `aisdlc-copilot-legacy`
- **Used by:** nothing of aisdlc
- **Commands:** `aisdlc-evals grade`, `aisdlc-evals grade-build`, `aisdlc-evals sdk-run`, `aisdlc-evals snapshot`, `aisdlc-evals parity`
- **Main outside library:** picocli

## Start reading here

| Class | What it is |
|---|---|
| `Main` | The entry point of the jar and the list of its commands. |
| `Grader` | Compares the questions of a grilling run with the answer key. |
| `AnswerKey` | The key of the functional questions: the known gaps, each with the words that a matching question must hold. |
| `TechnicalKey` | The key of the technical questions, with the questions that the inputs already answer. |
| `BuildGrader` | The checks of a finished build, one method each. |
| `SdkRun` | Runs one stage with the `StageRunner` of `aisdlc-runner` and writes the evidence files. |
| `EvalPermissionBroker` | Answers the agents' permission requests from a fixed list, where the UI asks the developer. |
| `Parity` | The rules for "both routes did the same work". |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-evals -am "-Dtest=aisdlc/evals/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The tests call no model. `ScriptsDryRunTest`, `TechnicalScriptsTest` and `UiRunScriptTest` start the scripts with `-DryRun`, or up to the point where they refuse. They need PowerShell 7 (`pwsh`); without it, the tests that start a script are skipped.
- Some figures follow the platform. When the agents' models change in `platform/platform.yaml`, change `trailers.models` in `evals/build/expect.yaml`, and the default model in `ParityCommand`, in `Parity.Thresholds` and in `evals/parity/Invoke-ParityEval.ps1`.
- `sdk-run` always uses the `legacy` Copilot adapter, whatever `ui.sdk` says. It needs a CLI that speaks protocol 2 or 3.
- `CostReader` looks for known field names in the CLI's output, which is not documented. When a new CLI version gives `n/a` for the cost, look at `eventTypes` in `report.json` and add the new names.
- `ReportGoldenTest` compares whole reports with the files in `src/test/resources/golden`. After an intended change of the report, run it once with `-Dgolden.write=true` and read the difference before you commit.
- Exit codes: `grade` gives 0 for every run it could grade, good or bad. `grade-build`, `sdk-run` and `parity` give 1 when the run failed. Wrong arguments give 2.

## Extend it

### Add a check to the build eval

1. Write a private method in `BuildGrader` that returns a `Check`. Collect what is wrong in `problems` and what is worth telling in `notes`, and end with `result(...)`. Read the workspace through `ws` and `origin` (git, read only) and `state`.
2. Register it in `run()` with `guard("<id>", "<title>", this::<method>)`. A check that throws then counts as failed and does not stop the others. The reports and the command's output need no change.
3. If the check needs an expected value, add it to `evals/build/expect.yaml` and read it in `BuildKey.load`. Refuse a key without it. Extend `theShippedKeyParses` in `BuildGraderTest`.
4. Make the good case pass: `BuildFixture` builds a small finished workspace with real git. Write what your check reads in `make()` when it is in a commit, or in `writeLocalFiles()` when it is under `.aisdlc/local`.
5. Add the bad case: a new flag in `Flaws` and `Builder`, and a test such as `aSetupCommitWithATrailerFails`. If the flag changes commits, add it to the key in `base()` too, or the test gets a cached workspace without the flaw.
6. Change the list of checks in `aGoodRunPassesEveryCheck` and the number of checks in `theCommandWritesTheReportAndExitsZeroWhenGreen`. Add a row to the table of checks in `evals/build/README.md`, and the ID to the Javadoc of `BuildGrader`.

### Add a grilling sample

1. Make a folder beside `docs/sample-design-2` at the root of the repo, with the next number. It must hold exactly one `.docx`, and exactly one `.yaml` in the subfolder `contract`. `scripts/New-SampleDesignDocx.ps1` makes the Word file from Markdown. Put gaps in on purpose, and differences between the design and the contract.
2. Write the key beside `evals/grill/answer-key-2.yaml`, with the same number in its name, and the same list for people beside `seeded-issues-2.md`. The header of `answer-key.yaml` explains the match rules. Keep the name pattern: the scripts find the technical key by the number.
3. Copy `AnswerKey2Test` for the new key. It holds three wordings of a good question for each gap, questions about each deviation (a difference between design and contract), and near misses that must match nothing.
4. For the technical questions, add a folder under `evals/grill/technical` with the name of the sample's folder (notes and one document), and the technical key and its list beside `answer-key-technical-2.yaml` and `seeded-technical-issues-2.md`. Extend `TechnicalKeyTest` and `TechnicalRulesTest`.
5. To use it in the parity eval, add it to `-Sample` in `evals/parity/Invoke-ParityEval.ps1`. `theParityScriptRefusesARootInsideTheProjectAndABadSample` in `ScriptsDryRunTest` uses 3 as the wrong number: give it another one.
6. Make a workspace with `New-EvalWorkspace.ps1 -SampleDir ... -Feature ...`, which is free. Then try `Invoke-GrillEval.ps1` with `-DryRun` before you start a run that costs credits.

### Correct a match rule that missed a good question

1. Look in `report.md` under the questions that match nothing. Decide as a person whether the question is about a known gap.
2. If it is, put its wording into the test of that key first: `Samples.REASONABLE` for sample 1, `AnswerKey2Test` for sample 2, `TechnicalRulesTest` for the technical keys.
3. Widen the `match` list of that gap in the key until the test passes. The same tests show whether the rule now also matches questions about other gaps.
4. Grade the old run again with `java -jar aisdlc-evals.jar grade`. This costs nothing.

## Do not break

- **The key and the results stay outside the workspace.** An agent that can read the key makes the run worthless. The scripts and `grade-build` refuse a key or an output folder inside it. `sdk-run` refuses the output folder only, and `grade` checks neither, so take care when you start them by hand.
- **The automatic approvals never reach the UI.** `EvalPermissionBroker` says yes without a person. `UiJarArtefactTest` in `aisdlc-ui` checks that nothing of this module is in the UI's jar.
- **The allow list stays as strict as the terminal's.** `AllowList` refuses a command line when one of its parts is not allowed, or when the shell could run something hidden in it. `AllowListTest` holds the tricks.
- **Never tune a rule to make a run look better.** Change it only for a question that a person judged to be right.
- **A run without technical questions gives the same report as before, byte for byte.** Old and new results can then be compared.
