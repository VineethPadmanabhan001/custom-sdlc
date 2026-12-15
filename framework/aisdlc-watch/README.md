# aisdlc-watch

Shows live what each AI agent is doing, so that nobody has to wait and guess, and changes nothing while it looks.

## What it does

- Finds the Copilot CLI session that works in a repo. The CLI is GitHub's command-line AI tool; a session is one conversation with it.
- Reads the session's log while the CLI writes it, and turns each event into a short line: a tool call, a message, an approval, an agent's start or end.
- Gives each line to the right agent. A session has a main agent, and that agent can start others, called subagents.
- Adds up the tokens each agent used.
- Shows the lines that matter from a Maven build, while the precheck (the full build check) or a test run goes.
- Falls back to the feed that the guard writes when the CLI's log cannot be read. That feed has less detail.
- Prints the lines in a terminal. The web UI uses the same classes for its live pages.

## Where it sits

- **Uses:** `aisdlc-core`
- **Used by:** `aisdlc-cli`, `aisdlc-probe`, `aisdlc-runner`, `aisdlc-ui`
- **Commands:** `aisdlc watch`
- **Main outside library:** picocli

## Start reading here

| Class | What it is |
|---|---|
| `ActivityModel` | Turns the events of one session into agents and items; the heart of the module |
| `Item` | One thing an agent did, ready to show, with its kind |
| `Agent` | One agent: its name, model, state, tool calls and tokens |
| `SessionFinder` | Finds the repo's session under the Copilot folder |
| `SessionLog` | Reads the new lines of a file that another program still writes |
| `HookFeed` | The same kind of items, from the guard's feed |
| `BuildLogFeed` | Follows the log of the Maven build that is running |
| `TextRenderer` | One item as one line of terminal text |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-watch -am "-Dtest=aisdlc/watch/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The CLI's log is not a documented interface. A new CLI version may rename events or fields, and nothing fails: lines just go missing. After a CLI upgrade, run a short session and compare `aisdlc watch --once --verbose` with the log.
- The log is `session-state\<session id>\events.jsonl` in the Copilot folder, by default `%USERPROFILE%\.copilot`. Check 18 of `aisdlc doctor --probe` tells whether it has the lines this module needs.
- `BuildLogFeed` reads `.aisdlc/local/logs/current.json`, which `aisdlc-build` writes. It reads it as plain JSON, so the compiler does not notice a changed key.
- `HookFeed` reads the files that `ActivityFeed` in `aisdlc-guard` writes. The paths and line shapes of both are in `ActivityFiles` in `aisdlc-core`.
- The fixture `Events` builds test events in the CLI's shape. Never paste lines from a real log into a test: they can hold project data.

## Extend it

### Follow a new kind of session event

1. Find a real line of the event in an `events.jsonl`. Note its `type` and the names of the fields in `data`.
2. In `ActivityModel.accept`, add a `case` for the type and a small handler method. Find the agent with `agentOf(data, time)`. Read fields with `text(data, ...)` or `number(data, ...)`, which take several names and accept a missing field.
3. If no existing kind fits, add one to `Item.Kind` with its word, such as `session.aborted`. The compiler then asks for its line in `TextRenderer.text`. Decide in `TextRenderer.shows` whether a terminal shows it always or only with `--verbose`.
4. Make the text short with `Summaries`. Never show a long argument, such as a file's content or a prompt.
5. The web UI shows the new kind without further work, through `RunActivity` and `ItemView` in `aisdlc-runner`. For a colour of its own, add a style to `app.css` in `aisdlc-ui`.
6. In the web UI the events come from a Copilot SDK, not from the log. Check that the two adapters, `aisdlc-copilot-legacy` and `aisdlc-copilot-current`, pass the event on in the same shape. Add its name to `EngineEvents` in `aisdlc-copilot`.
7. Test it with `Events.add(type, seconds, data)`. Copy a test of `OutputAndUsageTest`, and add the line to `eachKindHasItsLine` in `TextRendererTest`.

### Show a tool's calls more clearly

1. The one-line summary of a tool call is made by `ToolSummaries` in `aisdlc-core`, because the guard's feed uses it too.
2. Add the tool's name to the right set there (`SHELLS` or `SEARCHES`), or add a rule of its own in `summarize`.
3. If the tool has an argument that holds long text, add the argument's name to `NEVER`.
4. Test it in `ToolSummariesTest`, in `aisdlc-core`.

### Show more or fewer build lines

1. Change `BuildLogFeed.interesting`. The terminal and the web UI both use it.
2. Change `theDefaultKeepsErrorsTestSummariesBuildLinesAndPluginHeaders` in `BuildLogFeedTest` with it.
3. Keep the default short. `aisdlc watch --verbose` and the link "Show all lines" in the web UI show everything.

## Do not break

- The module only reads. It never writes under the Copilot folder, and it opens the log so that the CLI can go on writing.
- Unknown events and fields are skipped, never an error. A new CLI version must not stop the command.
- Prompts, file contents and other long arguments never appear. The output must be safe to show on a shared screen.
- The words in `Item.Kind` are part of the `--json` output and of the web UI's styles. Add new ones; do not rename the old ones.
- A last line without its line break is kept until the rest arrives. Reading it early would lose the event.
- Only `TextRenderer` and `WatchCommand` know about the terminal. The web UI uses all the other classes.
