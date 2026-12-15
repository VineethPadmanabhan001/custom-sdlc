# aisdlc-questions

Keeps every question the agents ask about a feature, with who answered it and how, so that nothing is built on a guess nobody saw.

## What it does

- Stores the questions of a feature (one piece of work, with its own folder `docs/aisdlc/<feature>/`) in `questions.json`, and writes a readable copy, `questions.md`.
- Adds questions, sets their status, records answers, and puts the open ones in asking order: blocking first, then high stakes.
- Writes a file with the open questions for people outside the tool (a BA, an API designer, a tech lead), and reads the returned file back in.
- Marks a question stale when the text, finding or note it points to has changed.
- Decides whether the question stage may end: `QuestionService.exitCheck()` lists each blocking question that is open, stale or only assumed.
- Reads `clarifications.md`, the record that the griller (the agent that asks the questions) writes from the answers, and checks that it is complete.
- Holds the format of `notes.md`, the developer's own notes. The command `aisdlc note` itself is in `aisdlc-engine`.

## Where it sits

- **Uses:** `aisdlc-core`
- **Used by:** `aisdlc-cli`, `aisdlc-contract`, `aisdlc-engine`, `aisdlc-evals`, `aisdlc-plan`, `aisdlc-report`, `aisdlc-runner`, `aisdlc-ui`
- **Commands:** `aisdlc questions add`, `aisdlc questions set-status`, `aisdlc questions answer`, `aisdlc questions list`, `aisdlc questions export`, `aisdlc questions import`, `aisdlc check clarifications`
- **Main outside library:** picocli, for the commands

## Start reading here

| Class | What it is |
|---|---|
| `QuestionService` | The way in: all reading and changing of questions goes through it. |
| `Question` | One question, with its allowed answerers, tracks, stakes and statuses. |
| `QuestionRules` | The asking order, what "open" means, and the validation of a loaded file. |
| `QuestionStore` | Reads and writes `questions.json` and `questions.md`, and validates both ways. |
| `QuestionsExchange` | The Markdown file that goes out to other people and comes back. |
| `ClarificationsDoc` | The parser of `clarifications.md`. |
| `ClarificationsCheck` | The checks of `clarifications.md`, each with a fixed failure code. |
| `Notes` | The parser and writer of `notes.md`. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-questions -am "-Dtest=aisdlc/questions/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- Three commands are extended in `aisdlc-engine`: `check clarifications` (in `CheckCommand`), `questions answer` and `questions import` (both in `QuestionsImpact`). The user runs the extended ones. After a change to `CheckClarificationsCommand`, `AnswerCommand` or `ImportCommand`, run the engine's tests too.
- `src/test/resources/platform/templates/` holds copies of two files of `platform/templates/`. Nothing keeps them in step. Compare them by hand when you change a template.
- `aisdlc-engine` renders the agents' briefs (the instructions for one agent run) and compares them with older copies in `NoNewInputTest`. A change to `clarifications.md` or to the briefs `grill-round.md`, `clarify.md`, `plan.md` or `build-task.md` makes that test fail. Update what it expects.
- `clarifications.md` is written by an AI model. Keep the parser forgiving, and put the strictness in `ClarificationsCheck`, where each failure says what to fix.
- `TechnicalSources` reads the `kind` key of `inputs/<name>/manifest.json` directly, without `aisdlc-ingest`. Keep that key in place.

## Extend it

### Add a field to a question

`track` was the last field added. Search for it and follow it.

1. Add the field to `Question`, and its name to the `@JsonPropertyOrder` list. If it is optional, annotate it as `track` is, so that a null value is left out of the file and older files stay as they are.
2. Add it to the record `NewQuestion`, check its value in `validate`, and keep the short constructor working.
3. Copy it in `QuestionService.add`, and check it again in `QuestionRules.checkQuestion`. That second check runs each time the file is loaded.
4. In `AddCommand`, add the option, add the name to `FIELDS` (any other name in a `--from` file is refused), and pass it in `run` and `fromNode`. Add it to the condition that refuses `--from` together with flags.
5. Show it in `QuestionsMarkdown.block`. To send it out, add a line in `QuestionsExchange.render` and its label to the pattern `OTHER`. Without the label there, an import reads your line as part of an answer.
6. Tell the agents: the briefs in `platform/templates/briefs/` that list the question fields, and `platform/plugin/agents/griller.agent.md`.
7. Show it in the UI: `QuestionsPage.QuestionRow` and `templates/questions/fragments.html` in `aisdlc-ui`. `questions list --json` shows it by itself.
8. Copy the tests `aFunctionalQuestionStoresNoTrackSoOldFilesStayAsTheyWere` and `theExportCarriesTheTechLeadAndTheTrack` in `Slice2QuestionsTest`, and `addFromAFileInsideTheFeatureFolder` in `QuestionsCliTest`.

### Add a check of the clarifications record

1. Pick the place in `ClarificationsCheck`. `check(String, Set, Set)` runs for every feature. `technical` runs only when the feature has technical sources (notes, technical documents or matched skills).
2. Add a `Failure` with a new short code, the item's ID, and a message that says what to do. The griller gets the message in its next run.
3. To read a new `- Key: value` line of an item, call `item.key("Name")`. Change `ClarificationsDoc` only for a new section or a new kind of item.
4. Ask for the new thing where the griller learns the format: `platform/templates/clarifications.md` (or `clarifications-technical.md`), `platform/templates/briefs/clarify.md` and `platform/plugin/agents/griller.agent.md`.
5. If the check must only warn, add its code to `ClarificationsCheck.WARNING_CODES`, as `knowledge-unlisted` is. The command then passes with a warning, and stage 5 goes on without an override.
6. Add a broken example to `anInvalidFileReportsEveryListedFailure` in `ClarificationsCheckTest`, and keep `aValidFilePasses` green. Then run the engine's tests: their sample records must pass the new check.

### Add a kind of person who can answer

1. Add a constant to `Question` and to `ANSWERERS`. Validation and the counts in the measures follow that list.
2. If the person answers outside the tool, add it to `QuestionRules.isExternal`. Only external questions are exported.
3. Add the name to the help text of `--answerer` in `AddCommand`, and to every answerer list in `platform/templates/` and `platform/plugin/agents/`.
4. In `aisdlc-ui`, add its words to `role()` of `QuestionsPage.QuestionRow`, and its count to the "Questions asked" row of `MeasuresPage`.
5. Extend `withTechLead` in `NoNewInputTest` (`aisdlc-engine`) for the changed lists, and copy `theExportCarriesTheTechLeadAndTheTrack` in `Slice2QuestionsTest`.

## Do not break

- Only the tool writes `questions.json`, `questions.md` and `notes.md`. `questions.json` is validated on every load and every save, and a broken file stops every change.
- An answer is kept in the person's own words. `set-status` never changes the text, and agents may run only `questions add` and `questions set-status` (the guard, the filter on agent commands, enforces that).
- `exitCheck` decides from how an answer was recorded, never only from the status. Otherwise an agent could clear a blocking question by setting a status.
- Changes are all or nothing. One bad item in `add`, or one unknown ID in an import, changes nothing.
- A note is never edited or deleted. A wrong one is withdrawn and keeps its ID, because other documents refer to it.
- All changes go through `QuestionService`, which takes the state lock. Do not call `QuestionStore.save` from outside it.
