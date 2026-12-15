# aisdlc-lint

It checks a team's add-on kit, and the texts that instruct the agents, before anybody installs them, so that a bad kit does not reach a developer.

## What it does

- `aisdlc lint-kit` checks a plugin or a team kit. A plugin is a folder with skills (commands a developer types) and agents for the Copilot CLI. A team kit is a git repo with a team's settings, instructions, templates and one plugin.
- For every plugin it checks names, front matter (the block of settings at the top of a Markdown file), links and file sizes. Agents must work only from a brief, the text aisdlc writes for each step. Skills must never start by themselves.
- For a team kit it also refuses hooks, MCP servers, scripts, names that the platform uses, and a `team.yaml` that cannot be read.
- Checks the `knowledge/` folder of a kit, or a repo that holds only such a folder. It holds microskills, the team's written standards.
- `aisdlc lint-writing` scores Markdown files on plain English. At least 80% of the sentences must pass: short, active, one action for each instruction.
- `aisdlc setup` and `aisdlc update` run the same checks before they install a kit.
- Its tests check what aisdlc itself ships: the platform plugin, the brief templates, the sample microskills and the README files of the Java projects.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-knowledge`
- **Used by:** `aisdlc-cli`, `aisdlc-install`
- **Commands:** `aisdlc lint-kit`, `aisdlc lint-writing`
- **Main outside library:** picocli (the command line)

## Start reading here

| Class | What it is |
|---|---|
| `KitLinter` | The rules for plugins and team kits. Start at its method `lint`. |
| `LintCodes` | Every rule's code, and which codes only warn. |
| `KnowledgeLint` | The rules for a `knowledge/` folder that one file alone cannot show. |
| `WritingCheck` | The rules for plain English, and the score. |
| `PluginContents` | Which files a team kit's plugin may hold. Setup copies only these. |
| `KitLayout` | Where the parts of a kit are, and what counts as a knowledge-only repo. |
| `LintKitCommand` | The command `lint-kit`: its options, text and JSON output. |
| `LintWritingCommand` | The command `lint-writing`. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-lint -am "-Dtest=aisdlc/lint/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- A red test here is often not about Java. `PlatformPluginLintTest`, `PlatformWritingTest`, `KnowledgeSamplesLintTest` and `KnowledgeSamplesWritingTest` read the files under `platform`. Run them after each change to an agent, a skill or a brief template. The message names the file and the sentences.
- The names of the web tools are in `WEB_TOOLS` in `KitLinter`. The guards, which stop such a tool at run time, use the setting `guards.webTools` and `GuardState.DEFAULT_WEB_TOOLS` in `aisdlc-guard`. Keep them in step when a new Copilot CLI brings a new name. Today the guards' list is longer.
- Front matter is read in two places: `FrontMatter` for skills and agents, and `MicroskillParser` in `aisdlc-knowledge` for microskills. A fix in one is often needed in the other.
- The size limits are the settings `lint.maxLines.skill` and `lint.maxLines.agent`. Only the platform may set them. A kit can give single files their own limit in `lint-budget.json`.
- The codes are in the `--json` output, in `docs/usage-guide.md` and in `KnowledgeInstall` (`aisdlc-install`). Do not rename one.

## Extend it

### Add a rule for plugins or team kits

1. Add its code to `LintCodes`, as a constant and in `ALL`.
2. Write the check as a method in `KitLinter` that adds a `LintFinding` with the code, the file (relative to the kit) and a message that says what to do. `checkDuplicates` is a short example.
3. Call it in `lint`: before `if (options.team())` for every plugin, inside it for team kits only.
4. Decide whether it fails or warns. A failure stops `aisdlc setup` for the whole kit, and `aisdlc update` keeps the old release. Kits that pass today may then fail, so start with a warning: use `LintFinding.warn`, and put the code into `WARNINGS` instead of `ALL`. With `--strict`, a warning fails as well.
5. In `LintCodesFixtureTest`, add a kit that breaks only this rule to `BREAKS`, and correct the number of codes in `everyCodeInTheSpecHasAFixture`. For a warning, copy `anInstructionFileOverItsLinesWarnsAndNeverFails`. Put the special cases into `KitLinterTest`.
6. The platform's own plugin must pass: run `PlatformPluginLintTest`, and correct `platform/plugin` if needed.
7. Add the code to the table under "Check a kit" in `docs/usage-guide.md`.

### Add a rule for microskills

1. If one file is enough to see the problem, the rule belongs in `aisdlc-knowledge`: follow "Add a check on microskills" in its README. `KnowledgeLint` then reports it without more code.
2. If it needs the folder, such as a file type or a missing `SKILL.md`, write it in `KnowledgeLint`. Its code still goes into `KnowledgeCodes` in `aisdlc-knowledge` and into `LintCodes`.
3. Extend `KNOWLEDGE_BREAKS` in `LintCodesFixtureTest`, and `KnowledgeLintTest`.

### Add a writing rule or a word to avoid

1. For a word, add it to `AVOID` in `WritingCheck`. It must have a plainer form.
2. For a rule, add a constant for its name and a check in `score`, and describe it in the class Javadoc. A sentence that breaks several rules counts once.
3. Test it in `WritingCheckTest`, with a sentence that fails and a similar one that passes.
4. Run all tests of this module. The stricter score also applies to every text under `platform`, and to the kits of all teams. Correct the texts that fall below 80%.
5. Add the rule to the table under "The plain-English rule" in `docs/usage-guide.md`.

### Allow another file type in a kit

1. For files next to skills and agents, add the ending to `REFERENCE_KINDS` in `PluginContents`. `aisdlc setup` then installs such files too, so never add a type that can run.
2. For files next to microskills, add it to `FILE_TYPES` in `KnowledgeCodes` (`aisdlc-knowledge`).
3. Extend `referencesAndRootMarkdownAreAllowedInATeamKit` in `KitLinterTest`, or `gitFilesAndPlainFilesAtTheRootAreAllowed` in `KnowledgeLintTest`. `KnowledgeSamplesWritingTest` has a copy of the list for microskills.
4. Correct the list of reference file types in `docs/usage-guide.md`.

## Do not break

- **The lint only reads.** It never runs anything from a kit, because it looks at a kit before anybody trusts it.
- **What is installed is what was checked.** `PluginPublisher` in `aisdlc-install` copies only the files that `PluginContents` allows.
- **A team kit brings no hooks and no MCP servers.** They could run code or reach the network past the guards, the fixed rules that limit what an agent may do.
- **An agent needs a list of tools, without web tools and without `*`.** No list would mean every tool.
- **In a `knowledge/` folder only safety findings fail.** Structure and quality only warn, so one badly written microskill does not stop a team's setup.
- **`--update-budget` never raises a limit.** Otherwise a file could grow with each run.
