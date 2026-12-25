# aisdlc-ui

The web UI: it lets a developer run the whole workflow in a browser, with buttons, on their own machine, and shows what happened and the proof of it.

## What it does

- Runs a small Spring Boot server on `127.0.0.1` only. `aisdlc-ui` starts it and opens the browser; a second start hands over to the one that runs.
- Shows one page for each stage of a feature: what to do now, the work area, and the stage's record.
- Shows four more tabs for a feature: Audit trail, Documents, Pull requests, Usage and cost.
- Helps with merges on the Pull requests tab: **Bring in the latest** base branch, a card for a restack paused at a conflict, and **Give up the paused restack**. Run on the stage page goes on with a paused restack.
- Offers **Clean up** on the features list: it removes the scratch files aisdlc left in a repo, after showing what would go.
- Asks the developer for approval when an agent wants to change a file or run a command.
- Streams what an agent does while it works.
- Decides nothing by itself. A button calls the same engine code as a command of the CLI, so a feature can go back and forth between the two.

## Where it sits

- **Uses:** `aisdlc-runner`, `aisdlc-copilot`, `aisdlc-engine`, `aisdlc-watch`, `aisdlc-questions`, `aisdlc-vcs`, `aisdlc-build`, `aisdlc-core`, `aisdlc-copilot-legacy`, `aisdlc-copilot-current`
- **Used by:** `aisdlc-dist`
- **Commands:** none. It is a program of its own, `aisdlc-ui`
- **Main outside library:** Spring Boot (web and Thymeleaf)

## Start reading here

| Class | What it is |
|---|---|
| `UiLauncher` | The start: options, the running instance, the one-time link for the browser |
| `StageController` | The addresses of the stage pages |
| `StagePages` | Puts one stage page together: the header, "Your turn", the work area, the record |
| `StageTexts` | Every fixed text of the 12 stages, in one place |
| `StageTurn` | The one sentence that says whose turn it is and what to do |
| `Trail` | Turns the stored records into sentences: who did what, and the proof |
| `ScreenPermissionBroker` | Holds an agent's request until the developer answers it on the screen |
| `AccessFilter` | Who gets in: this machine, this browser session, this origin |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-ui -am "-Dtest=aisdlc/ui/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- **See the pages without starting anything.** The tests save every page they render. Open `aisdlc-ui/target/ui-preview/index.html` after a test run.
- **The browser scripts have no tests of their own.** `src/test/resources/markup-contract.txt` lists every ID, class and attribute that `app.js`, `live.js` and `review.js` read. `MarkupContractTest` and `PageCollector` compare it with the scripts and the pages. Change the three together.
- **The UI run script reads the same pages.** `evals/ui/Invoke-UiRun.ps1` plays a developer with real agents. It matches texts and attributes as they are written.
- **Spring Boot's version** is `spring-boot.version` in the parent `pom.xml`. `JacksonVersionTest` checks that both Copilot libraries still get the Jackson version they need.
- **The log** of a running UI is `ui\ui.log` in the user home: `%LOCALAPPDATA%\aisdlc`, or the folder of `aisdlc setup --user-home`.
- **Help with merges** is in `PrController` (`sync` and `conflictUndo`), `PrPage` and the fragment `merges` of `src/main/resources/templates/pr/work.html`. The sentence for a paused restack is in `StageTurn`, and the new events are in `Trail`. All of it calls `HumanActions`, as every button does.
- **Clean up** is in `FeaturesController`. The card is built from `Cleanup.planAll` of `aisdlc-engine`, which writes nothing, so the page view stays free of writes.

## Extend it

### Change a text on a stage page

1. Look in `StageTexts` first: names, descriptions and hints of the stages are there.
2. "Your turn" is in `StageTurn`, the Audit trail in `Trail`, and messages after a click in `StageResults`.
3. Run the tests. Some compare whole sentences, so they tell you what else shows the text.
4. Update `docs/usage-guide.md` and the guides in `presentation` when a button's name changes.

### Show one more fact in a stage's record

1. Find where the fact is stored. If nothing stores it, the engine must record it first, with `FeatureState.record` as an event of the history.
2. A thing that happened: add a case for the event in `Trail`, with who did it and the proof.
3. A document read or made: add a row in `StageRecord`, in `read` or `produced`.
4. Copy a test in `TrailTest` or `EvidencePagesTest`.

### Add a button that does something

1. The action belongs into the engine, in `HumanActions`, so that the CLI can do it too. See the README of `aisdlc-engine`.
2. Add a `@PostMapping` to the controller of that screen. `KnowledgeController` shows the pattern: ask to confirm, act, redirect with a result code.
3. Add the sentence for the result code to `StageResults`.
4. Add a `<form method="post">` to the template. Give it `data-confirm` when the action cannot be undone.
5. Test it with `MockMvc` as in `TimelineTest`: the form is there, the click works, and a refusal shows its reason.

### Add a page or a tab

1. Make a package under `web` with a controller, a record as the page's model, and a template that starts with `layout :: page`.
2. Read IDs from an address with a pattern, and look them up in the feature's own records. Never build a path from an address.
3. For a tab, add it in `layout.html` and in `LayoutAdvice.viewOf`.
4. Register the test class's pages with `PageCollector`, so they are checked for dead links and land in the preview.

## Do not break

- **No page view writes.** A page may load again at any moment, also while an agent works. Use `ExitChecks.look`, not `run`.
- **Only this machine.** The server binds to `127.0.0.1`, checks the host and the origin, and needs the session cookie from the start link. `SecurityTest` covers it; never loosen it.
- **Text goes out escaped.** Templates use `th:text`, scripts use `textContent`. Agents and documents are not trusted. `EscapingScanTest` refuses the unsafe forms.
- **No inline script or style, nothing from the network.** The content security policy blocks them, and the VDI has no open network.
- **Every form works without JavaScript.** The scripts only make it more comfortable.
- **No dummy element.** `WiredLinks` fails a page whose link or form leads nowhere.
