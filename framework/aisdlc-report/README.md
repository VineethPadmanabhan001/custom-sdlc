# aisdlc-report

Writes down what happened while a feature was built, so that reviewers, QA and managers can see who or what did the work, what was decided, and how long it took.

## What it does

- Writes the audit report of each pull request: the tasks, every attempt of an AI agent, overrides, plan revisions, assumptions, contract deviations, the review, and the rework after the pull request opened.
- Puts a requirement-to-test map for QA into that report: each requirement, the tasks that build it, their tests, and the result of each test in the last green build.
- Writes the title and the description of a pull request, with the mark that AI helped and the agent that finished each task.
- Works out the measures of a feature: lead time split into agent work, hand work and waiting, the outcome of each pull request, counts, brief sizes (how long the agents' instructions were) and token use.
- Prints a short audit summary of every branch of the feature.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-plan`, `aisdlc-contract`, `aisdlc-questions`, `aisdlc-vcs`, `aisdlc-docs`
- **Used by:** `aisdlc-cli`, `aisdlc-engine`
- **Commands:** `aisdlc report`
- **Main outside library:** picocli, for the command

## Start reading here

| Class | What it is |
|---|---|
| `ReportData` | Everything the reports read for one feature, loaded once: state, plan, clarifications, deviations, questions, git. |
| `AuditReport` | The audit report of one branch. |
| `PrDescription` | The title and the description of one pull request. |
| `Sections` | The blocks that both of them share: assumptions, deviations, plan revisions, rework. |
| `RequirementMap` | The requirement-to-test map. |
| `Measures` | The measures, as JSON and as text. |
| `AuditSummary` | The short summary that `aisdlc report` prints. |
| `ReportEnv` | What comes from outside: the repo, the templates, the clock, the runner for git. Tests pass their own. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-report -am "-Dtest=aisdlc/report/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The reports are rendered from `platform/templates/audit-report.md` and `platform/templates/pr-description.md`. The tests read these real files (`Fx.PLATFORM`), so a change to a template can fail here. In an IDE, use this module's folder as the working folder.
- `ReportData` reads two kinds of files as plain JSON, because the classes that write them are not among its dependencies: the precheck results (a precheck is the tool's full build) from `aisdlc-build`, and the review findings (`ReviewFindings` in `aisdlc-engine`). If one of those formats changes, no compiler error tells you. Check `AuditReport.review`, `RequirementMap` and `PrDescription` by hand.
- The engine writes the files: `PrSteps` and `FixPath` call `AuditReport`, and `PrSteps` calls `PrDescription`. The command `aisdlc report` writes no file, except the one named with `--export`.
- The JSON of the measures is read in `aisdlc-ui` by `MeasuresPage` and `PrTab`, and people keep exported files. Treat its keys as a public format.
- The table helpers are in `Md`. Use them, because they escape pipes and line breaks in texts that people typed.

## Extend it

### Add a section to the audit report

1. Write a method that takes `ReportData` and the branch, and returns Markdown. Put it in `AuditReport`, or in `Sections` if the pull request's description shows it too. Use `Md.table`. It gives `None.` when there are no rows.
2. Put the text into the map in `AuditReport.render`, under a new name.
3. Add the heading and the placeholder, such as `{{myName}}`, to `platform/templates/audit-report.md`.
4. Mind the numbers. Sections 1 to 10 have their heading in the template. The last two, Knowledge and State rebuilt, appear only when they apply, so the code writes their headings and numbers. If your section is always there, raise the numbers 11 and 12 in `render`. If it is only there sometimes, let your method return the heading too, as `KnowledgeReport.audit` does.
5. Update the tests: the names in `theAuditReportTemplateUsesOnlyTheseNames` (`TemplatesAndMatchingTest`) and the headings in `everySectionIsThereInOrder` (`AuditReportTest`). Add a test on your text. `Fx.full` makes a feature with every file the reports read.
6. Add it to section 6.6 of `docs/slice-1b-spec.md`, and to the list of what the report holds in `docs/usage-guide.md`.
7. Tell the teams that have their own copy of the template. A copy without the placeholder shows no new section, and no error.

### Add a measure

1. Find out whether the fact is recorded already. The measures come only from the feature's state and its history, the files of the feature, and git. If it is not recorded, `aisdlc-engine` must record it first. Brief sizes were done this way: each `step.issued` event carries `briefChars`.
2. Add the value in `Measures`: a count in `counts`, a figure of one pull request in the loop of `compute`, or a new block with a method of its own, as `briefs` and `retro`.
3. Expect features that started before your change. They lack the fact, so leave it out or count zero, and never fail.
4. Update `theJsonHasTheKeysOfSection67InOrder` in `MeasuresTest`. It lists every key, in order. New keys have been added without raising `SCHEMA`.
5. The text output prints every count by itself. A new block needs its own lines in `Measures.text`.
6. Show it in the UI: add a `Row` or a `Tile` in `MeasuresPage` (`aisdlc-ui`).
7. Describe it in section 6.7 of `docs/slice-1b-spec.md`.

### Add something to the pull request's description

1. Add the text to the map in `PrDescription.parts`, and the heading and placeholder to `platform/templates/pr-description.md`.
2. If the fact is known only to the engine, let it pass the text in. `withLinked` does that for linked features, and an empty text leaves the description as it was.
3. Update `thePrDescriptionTemplateUsesOnlyTheseNames` in `TemplatesAndMatchingTest`, and copy a test of `PrDescriptionTest`.

## Do not break

- Reports read and never decide. They change no state and fetch nothing from the network, so they work at any time, also after the last merge.
- Every placeholder of both templates is filled for every branch. `everyPlaceholderIsFilledForEveryBranch` checks the plan branch and two phase branches.
- The first line of the description's template is the title. `PrDescription.parts` cuts the text there.
- "Not known" is never shown as zero without a word. If git cannot count the commits after a pull request opened, the measures carry a `problem` and a warning beside the zeros.
- A commit counts as an agent's work only when it has the `AI-Assisted` line that the tool writes. The audit report is written by the tool, so its commit has none.
- A feature that has no knowledge or no linked feature gets the same report as before those parts existed. Leave optional parts empty, not "None".
