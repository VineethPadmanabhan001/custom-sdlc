# The aisdlc usage guide

This guide shows you how to take a feature from a design to reviewed pull requests with aisdlc, the AI software factory. It is written for developers who build Spring Boot REST APIs with Maven. Team leads, BAs, API designers and kit authors have their own sections near the end.

In a hurry? The simple guide, `presentation/aisdlc-simple-guide.html`, lists every action on one page: what you want to do, and what to type.

**How to read the commands in this guide.**
- Type the commands in the grey boxes in PowerShell, in the folder of your service repo, unless the text names another folder.
- Replace the words in capitals, such as `YOUR-TEAM`, with your own values.
- Type the lines that start with `/aisdlc:` in the Copilot CLI chat, not in PowerShell.

**Contents**
1. [What the factory does for you](#1-what-the-factory-does-for-you)
2. [Roles](#2-roles)
3. [Before you start](#3-before-you-start)
4. [Terminal or UI](#4-terminal-or-ui)
5. [Your first feature, step by step](#5-your-first-feature-step-by-step)
6. [Questions and decisions](#6-questions-and-decisions)
7. [Permissions and guards](#7-permissions-and-guards)
8. [Reviews, fixes and pull requests](#8-reviews-fixes-and-pull-requests)
9. [Cost and usage](#9-cost-and-usage)
10. [Troubleshooting](#10-troubleshooting)
11. [For team leads](#11-for-team-leads)
12. [For BAs and API designers](#12-for-bas-and-api-designers)
13. [For kit authors](#13-for-kit-authors)
14. [FAQ and glossary](#14-faq-and-glossary)

## 1. What the factory does for you

aisdlc turns a solution design and an OpenAPI contract into reviewed code, one pull request at a time. You stay in charge at every stage.

**What you get:**
- **A design that is questioned before anyone builds.** An agent reads the design and the contract. It writes sharp questions, each with a recommended answer. You answer your own questions. Questions for your BA or API designer go out in a file.
- **A working spec.** The answers become `clarifications.md`. The build follows it at once. Nobody waits for the design document or the contract to be updated.
- **A plan cut into pull requests.** Each phase of the plan is one PR, small enough to review in one sitting. Each task names its files, requirements and tests.
- **Code checked by the build, not by the agent's word.** After each attempt, the `aisdlc` tool runs the full Maven build and the tests itself. It ticks and commits a task only when that build is green.
- **Contract tests the agent cannot bend.** A validator checks every API call in the tests against the contract, with the agreed deviations applied. The agent writes the test scenarios, but the validator judges them.
- **A fresh review of each phase.** A reviewer agent that did not write the code checks it against the requirements. The tool refuses a finding without proof.
- **Pull requests ready to open in Azure DevOps (ADO).** The tool pushes the branch and writes the PR title and description. The description lists the assumptions, the contract deviations and the AI-assisted tasks.
- **An audit trail.** Every AI-assisted commit carries `AI-Assisted` trailer lines. Each PR carries an audit report with a requirement-to-test map for QA.

**What it will never do:**
- It never merges, approves or completes a pull request. The tool has no command for that.
- It never pushes to `main`. The tool pushes only the feature's own branches, and agents never push at all.
- It never deploys. Deployment stays with your pipelines and Flux CD.
- Its agents never use web tools. They read documentation only through the tool: from the Maven mirror, or from an allow list of documentation sites.
- Its agents never answer a question for a person, and never record an answer in someone else's name.

**How it works.** The factory has two parts:
- A Copilot plugin, `aisdlc`. Its skills and agents are Markdown files that say how to do each piece of work.
- A Java command-line tool, `aisdlc`. It holds the control. It knows the stage, decides the next step, runs the build, checks the results and records them. Guards stop agents from unsafe actions while they work.

You move from one stage to the next yourself: with `/aisdlc:next` in the terminal, or with **Continue to stage ...** in the UI.

```text
design (.docx) and contract (OpenAPI)
  1 Gather inputs > 2 Pin the API contract > 3 Check design against contract > 4 Questions > 5 Clarifications record
  6 Plan > 7 Plan pull request
  then, for each phase of the plan:  8 Build > 9 Code review > 10 Phase pull request
  then 11 Finish and report > 12 Retro
```

## 2. Roles

**People**

| Role | What they do |
|---|---|
| Developer | Runs the workflow. Answers the developer questions. Approves agent requests, decisions and stage moves. Opens each PR in ADO and records its number. |
| BA | Answers the business questions the developer sends out (section 12). |
| API designer | Answers the contract questions. Owns the contract, and updates it in their own time. |
| Reviewer or tech lead | Reviews each PR in ADO. Approves and merges it under the branch policy. |
| QA | Uses the requirement-to-test map in each PR's audit report. |

**Agents**

| Agent | Stage | What it does |
|---|---|---|
| `aisdlc:griller` | 4 and 5, and late answers | Grills the design in rounds. Writes `clarifications.md` and the contract deviation patches. Checks answers that arrive late. |
| `aisdlc:planner` | 6, and plan revisions | Writes `plan.md`: two approaches weighed, phases as PRs, tasks with files and tests. Revises the plan when the tool opens a revision. |
| `aisdlc:builder` | 8, and fixes | Builds one task per run, test first where that makes sense. Fixes review findings and PR comments. |
| `aisdlc:builder-opus` | 8, after two failed attempts | The stronger builder. It reads why the earlier attempts failed and changes the approach. |
| `aisdlc:reviewer` | 9 | Reviews one phase with fresh eyes. It cannot edit anything. It records findings with proof. |
| `aisdlc:resolver` | A restack or sync that paused at a conflict | Settles the files in conflict, so that what both sides meant still holds. When it cannot tell, it records a question for you (section 8). |

**Models.** The platform maps each agent to a tier. The griller, planner and builder-opus use the strong tier. The builder and reviewer use the standard tier. Both tiers default to `claude-sonnet-5.5`. Your platform team may set the strong tier to `claude-opus-5.5` where your Copilot plan allows it.

**The rule behind the roles.** Agents write files and end. The tool checks the files. You decide. No agent waits for you inside its run, and no agent can ask you anything directly. An agent that needs an answer raises a question, and the workflow asks you.

**Human-only commands.** Only you may run these. The guards make Copilot ask you before any of them runs. In the UI they are buttons, and agents cannot run them.

| Command | What it does |
|---|---|
| `aisdlc state advance` and `--override` | Moves to the next stage; goes on past a failing exit check |
| `aisdlc state skip` | Skips a stage, with a reason |
| `aisdlc state accept-edit` | Keeps your hand edit of a locked document |
| `aisdlc questions import` | Records the answers in a returned questions file |
| `aisdlc mode full` | Turns an understand-mode feature into a full one |
| `aisdlc step --abandon` | Ends an open run |
| `aisdlc precheck --force` | Runs the build again on an unchanged tree |
| `aisdlc task done --by-hand` | Ticks a task you finished yourself |
| `aisdlc plan revise` | Asks the planner to revise the plan |
| `aisdlc pr record` and `aisdlc pr merged` | Record a PR's number, its merge and the reviewers' verdict |
| `aisdlc knowledge waive` | Sets aside a piece of team knowledge, or one rule of it, for the feature or one task |
| `aisdlc needs done` | Confirms that what a task waits for in a linked feature is there |
| `aisdlc restack` and `aisdlc sync` | Rebase the feature's branches and force-push them with a lease (section 8) |
| `aisdlc conflict undo` | Gives up a restack or sync that paused at a conflict |
| `aisdlc cleanup` | Removes the scratch files the tool left on this machine. `--dry-run` only lists, and needs no confirmation |

## 3. Before you start

### What you need

- Windows with PowerShell.
- Java 17 or later, to run the `aisdlc` tool.
- JDK 25 for your service's build. The service repo needs the Maven wrapper (`mvnw.cmd`).
- Git, with the sign-in to your ADO repos that git already stores.
- GitHub Copilot CLI 1.0.96. Sign in once with `copilot login`.
- Maven settings in `%USERPROFILE%\.m2\settings.xml` with a mirror whose `mirrorOf` is `*`.
- Your team's name and the address of your team kit's ADO repo. Ask your team lead.
- The three release files of one version, in one folder. Ask your platform team. They are built from the aisdlc source and handed on as files; they are never fetched through Maven.
  - `aisdlc-VERSION.jar`: the tool.
  - `aisdlc-ui-VERSION.jar`: the web UI.
  - `aisdlc-platform-VERSION.zip`: the plugin, agents, skills, guards and templates.

### Install once with `setup`

Run this once, from any folder. Here `C:\aisdlc\dist` is the folder that holds the three files.

```powershell
java -jar C:\aisdlc\dist\aisdlc-VERSION.jar setup --team YOUR-TEAM --kit-url YOUR-KIT-URL --from C:\aisdlc\dist
```

`setup` makes these changes:
- It puts `aisdlc.cmd` and `aisdlc-ui.cmd` in `%LOCALAPPDATA%\aisdlc\bin`, and adds that folder to your user Path.
- It sets `COPILOT_AUTO_UPDATE=false` for your user, so the Copilot CLI stays at its tested version.
- It installs the platform plugin `aisdlc` into the Copilot CLI.
- It clones your team kit into `%USERPROFILE%\.aisdlc\teams\YOUR-TEAM` at its newest release tag. It installs the kit only after the kit passes `lint-kit`.
- It clones the shared knowledge repos that your kit lists, and builds the catalogue of your team's knowledge. A problem there gives a warning and never stops `setup`.
- It runs `aisdlc doctor` at the end.

It changes nothing else for your user. Open a new PowerShell window afterwards, so the new Path takes effect.

You may leave out `--kit-url` when your platform team has already listed your team's kit for you.

On CLI 1.0.96, expect one warning: "Direct plugin installs ... are deprecated". `doctor` shows it as a `WARN` line. You can go on.

Add `--standards` if you also want the Java engineering standards in your normal Copilot sessions. It writes them into your personal Copilot instructions, for Java and POM files only.

### Choose the folders, when a drive is short of space

Two options of `setup` say where aisdlc keeps its files. Give them at the first `setup`, or run `setup` again with them later. Both take a full path.

```powershell
java -jar C:\aisdlc\dist\aisdlc-VERSION.jar setup --team YOUR-TEAM --kit-url YOUR-KIT-URL --from C:\aisdlc\dist --user-home D:\aisdlc --clone-dir D:\aisdlc-clones
```

- `--user-home FOLDER` puts aisdlc's own folder there, in place of `%LOCALAPPDATA%\aisdlc`: the command files, the jars, the plugins, the knowledge sources and the cache of library sources. `setup` stores the folder as `AISDLC_USER_HOME` in your user environment. Open a new PowerShell window and start VS Code again afterwards, so that every program uses the new folder.
- `--clone-dir FOLDER` puts the clones aisdlc makes of other repos in `FOLDER\REPO`, in place of beside each repo. That covers `aisdlc clone` and the clone of an API library (section 8). It holds at once, and `update` keeps it. Clones made before stay where they are. `--clone-dir beside` goes back to the folder beside each repo.

**To move an install you already have,** run the same `setup` command as the first time, with `--user-home` added. Then `setup`:
- installs into the new folder. With `--from` it unpacks the release files there; without it, it copies the installed version from the old folder;
- copies `repos.json` (your list of repos) and `platform.local.yaml` (the self-test's findings) to the new folder, where it has none yet;
- takes the old folder's `bin` off your user Path;
- deletes nothing. Keep the old folder while a feature you started before the move is open: the guard of its repo names the jar in the old `bin`. Delete it after that, when no aisdlc program runs.

To change only the folder for clones later, `aisdlc setup --team YOUR-TEAM --clone-dir D:\aisdlc-clones` is enough, with `--kit-url` when your first `setup` needed it.

Two more folders are not aisdlc's own, and can be large:
- **Maven's local repository,** usually the largest. Move it with `<localRepository>` in `%USERPROFILE%\.m2\settings.xml`. This is Maven's own setting.
- **A build's temporary files.** Set `TEMP` and `TMP` to a folder on another drive, in the window you build from.

`aisdlc doctor` shows all four folders with the room left on each drive (below).

### Check the install with `doctor`

```powershell
aisdlc doctor
```

`doctor` prints one line per check: `OK`, `WARN` or `FAIL`. It ends with a summary line, such as `doctor: OK - 0 failure(s), 1 warning(s)`. It exits with code 1 when any check fails. It makes no model call.

| Check | What it looks at |
|---|---|
| Java for the jar is 17 or later | The Java that runs `aisdlc` |
| The service build uses JDK 25 | Inside a repo with a Maven wrapper: the Java that `mvnw.cmd -v` reports |
| Copilot CLI version, and its protocol | The installed CLI, through a raw ping with no model call |
| Versions tested | Each version found, against the versions this release was tested with |
| Paths | `aisdlc.cmd` on your Path, the platform files, the stable jar, the team kit folder |
| Folders (`folder-home`, `folder-clones`, `folder-maven`, `folder-temp`) | aisdlc's own folder, the folder for clones, Maven's local repository and a build's temporary files, each with the free space on its drive. Under 1 GB the line is a `WARN` that says how to move the folder. It never fails |
| Plugins are installed in the Copilot CLI | `aisdlc` and your team kit's plugin |
| `COPILOT_AUTO_UPDATE=false` in the user environment | The variable `setup` sets |
| Maven mirror with `mirrorOf *` | Your Maven settings |
| Configuration loads without warnings | The merged settings |
| Guards | Which guard form runs |
| Knowledge | The catalogue of team knowledge, and each source with its version and the skills it left out. It only warns |
| The UI jar, its SDK, its engine source | The files and settings the web UI needs |

A `FAIL` line names its fix. For example, a missing stable jar says `run: aisdlc setup --team <name>`.

### Run the self-test with `doctor --probe`

Run the self-test once, before any real work.

```powershell
aisdlc doctor --probe
```

The probe repeats the checks that only your machine can settle. It writes the paths it picks to `%LOCALAPPDATA%\aisdlc\platform.local.yaml`. Without the flag below it sends no prompt. It saves its results in `%LOCALAPPDATA%\aisdlc\probe\`, as `results.md` and `results.json` in a folder named by date and time.

| Check | What it settles | Runs |
|---|---|---|
| 1 | The UI's SDK drives the installed CLI (protocol ping). Sets `ui.sdk`. | always |
| 2 | The CLI accepts the model IDs. May set the strong tier. | with model calls |
| 3 | The CLI honours a plugin agent's model | with model calls |
| 4 | A subagent gets the repo's instructions | with model calls |
| 5 | The aisdlc plugin is installed, as a copy | always |
| 6, 15 | Hooks are scoped to the workflow; permission prompts inside a subagent | prints steps for you |
| 7 | Which guard form runs here: PowerShell script or Java. Sets `guards.form`. | always |
| 8 | The CLI is pinned: tested version, auto-update off | always |
| 9 | The UI's SDK drives the CLI, loads the plugin folders and names the tier model | always; one prompt with model calls |
| 10 | Ingest reads a real design export | only with `--docx` |
| 11 | Information for the test team only | prints a note |
| 12 | The hand PR steps against your real ADO | prints steps for you |
| 13 | A long shell call finishes inside a subagent. Sets `precheck.inStep`. | with model calls |
| 14 | Guards fire inside a subagent | with model calls |
| 16 | Network reach: the Maven mirror and the documentation sites. Sets `network.route`. | always |
| 17 | The contract validator works with Spring Boot 4 and JDK 25 through the mirror | always |
| 18 | The CLI keeps a session log with subagent lines. Sets `watch.source`. | always |
| 19 | Your company's own libraries on the Maven mirror: a POM, a sources jar, `javap`. Sets `deps.api`. | always |

Then run the checks that need the model, once. The command prints their cost in premium requests before it starts.

```powershell
aisdlc doctor --probe --allow-model-calls
```

To check that ingest reads one of your real design exports, add `--docx`:

```powershell
aisdlc doctor --probe --docx C:\designs\YOUR-DESIGN.docx
```

**Check 9 and "clash".** Check 9 fails with "clash" when the agent `aisdlc:griller` loads twice. Then the probe records `ui.runtime.pluginFolders: none` in `platform.local.yaml`. The UI then relies on the plugin installed in the CLI. Run the probe again to confirm the fix.

### Update to a new version

Close every Copilot CLI window and the UI first. `update` refuses while either runs. It also refuses while any of your repos has an open run.

```powershell
aisdlc update --from C:\aisdlc\dist-NEW
```

`update` unpacks the new version and moves your state files to its format. It installs the plugins again, and moves the team kit to its newest release tag. A kit that fails `lint-kit` stays on its old tag, with a warning. `update` keeps the folder for clones you chose at `setup`. It runs `doctor` at the end.

Always give `--from`, with the folder that holds the three new files. The tool also knows `aisdlc update --version`, which would fetch them from an internal Maven feed. That route is not used: the tool's own files never come through Maven.

## 4. Terminal or UI

Both front ends use the same tool, the same agents, the same files and the same state. You can switch between them during one feature. Only one of them can hold a step at a time.

| | Terminal (Copilot CLI with the plugin) | UI (a local web page) |
|---|---|---|
| Start it | `copilot` in the repo folder, then `/aisdlc:start` | `aisdlc-ui` in the repo folder |
| Do the next step | Type the stage's skill, such as `/aisdlc:build` | **Run** (or **Continue**) under "Your turn" |
| Move to the next stage | `/aisdlc:next`, then approve `aisdlc state advance` at the prompt | **Continue to stage ...** |
| Answer questions | In the chat, one at a time | On stage 4, **Questions** |
| Decisions (patches, files, tests) | In the chat | Under "Your turn" on the stage's page |
| Watch the agents | `aisdlc watch` in a second terminal | **Agent activity** beside the stage, and **The whole run** |
| Approve agent requests | The CLI's own permission prompt | **Allow once**, **Allow for this run: ...** or **Deny** |
| Review comments | Write them in `reviews/clarifications.md` or `reviews/plan.md` | **Comment** on a line of the document, then **Send the comments back** |
| Pull requests | The `open-pr` skill shows the steps | Three steps on stages 7 and 10, with copy buttons, and the **Pull requests** tab |
| Bring in the latest base branch | `aisdlc sync` in PowerShell | **Bring in the latest main** on the **Pull requests** tab |
| A restack or sync paused at a conflict | `/aisdlc:merge` | **Run** on the stage's page; the **Pull requests** tab shows the files and the questions |
| Clean up the scratch files | `/aisdlc:cleanup`, or `aisdlc cleanup` in PowerShell | **Clean up** on the **Features** page |
| What happened, and why | `docs/aisdlc/<feature>/` and `aisdlc report` | The record beside each stage, and the **Audit trail** tab |
| Cost | The UI's **Usage and cost** tab, under "Runs started from a terminal" | The **Usage and cost** tab |
| Agent sessions | One skill's session runs its agents as subagents | Each agent step runs in its own session |

**Start the UI:**

```powershell
cd C:\src\YOUR-SERVICE
aisdlc-ui
```

The browser opens the UI with a one-time link. The window prints `aisdlc UI running at http://127.0.0.1:PORT/ (close this window to stop it)`. To stop the UI, close that window, or open **Settings** in the top bar and press **Stop the UI**. An open agent step stays open, and **Resume** picks it up after the next start.

The UI listens on 127.0.0.1 only. A page needs the sign-in cookie that the one-time link sets. If you see "Not signed in to this aisdlc UI", run `aisdlc-ui` again for a fresh link.

**The UI's pages:**
- **Features** lists every feature with where it is and what it needs from you. A new feature starts here.
- Each feature has five tabs: **Workflow**, **Audit trail**, **Documents**, **Pull requests** and **Usage and cost**.
- **Workflow** has one page for each stage. The list on the left shows the 12 stages and what each one came to. The middle shows what to do now ("Your turn"), then the work. The right side shows the stage's record: what it read, what happened, what it made, its checks, the decisions people made and its AI use, with links to the proof.
- You can open a finished stage at any time. A blue line says so, and says what you can still do there.
- **Needs you** in the top bar counts what waits for you. Its link leads to the first of them.
- **Settings** holds the versions, **Terminal sessions**, **How a feature moves** and **Stop the UI**.

Every form and link works without JavaScript. With it, the page also updates by itself while an agent works.

**Which one to use:**
- Choose the terminal if you like the keyboard. One skill's session runs all its agents, so a feature uses fewer sessions (section 9).
- Choose the UI if you want every question, decision, approval and proof in one place. It also gives comments on single lines of a document, and the cost of each run.
- Use both if you like. For example, run the build in the terminal, and read the audit trail in the UI.

**Old words and new ones.** The screens use plain words for some terms of the tool. The terminal's answers still use the terms on the left.

| In the terminal and in older notes | In the UI |
|---|---|
| ingest, inputs | Gather inputs |
| grill, the Q&A screen | Questions |
| clarify | Clarifications record |
| precheck | the full check |
| exit check | the check before you move on |
| Next (the button) | **Continue to stage ...** |
| Retry | **Run the step again** |
| Abandon | **Give up this step** |
| Abandon it (a run a terminal holds) | **End the terminal's run** |
| Watch it | **Watch the terminal session** |
| restack | **Move the phase onto ...** |
| sync | **Bring in the latest main** |
| conflict undo | **Give up the paused restack** |
| cleanup | **Clean up** |
| The retarget is done | **I changed the target** |
| Check merges | **Check for merges** |
| the timeline, the Live, Progress and Retro screens | the stage's own page |

## 5. Your first feature, step by step

### Before the first stage

- Open your service repo. Switch to an up-to-date base branch, `main` by default. The feature's plan branch starts from the commit you are on.
- Make sure the working tree is clean. The tool refuses to start an agent on a dirty tree.
- Have the design export (`.docx`) and the contract file (OpenAPI YAML or JSON) on your machine.

### The stages at a glance

| # | Stage | Who works | What you do | The check before you move on (it warns by default) |
|---|---|---|---|---|
| 1 | Gather inputs | you, with the tool | Add the design, other documents and your notes, then say they are complete | There is an input, and you said they are complete |
| 2 | Pin the API contract | the tool | Give the contract file | The pinned file reads as OpenAPI and is unchanged |
| 3 | Check design against contract | the tool | Read the differences | The comparison ran on the contract that is pinned now |
| 4 | Questions | griller, then you | Answer your questions; send out the rest | No blocking question is open |
| 5 | Clarifications record | griller | Review `clarifications.md`; accept or reject each contract patch | Differences resolved; deviations have owners; patches accepted |
| 6 | Plan | planner, then a reviewer once | Review `plan.md`, with the plan review's findings | `aisdlc check plan` passes |
| 7 | Plan pull request | the tool | Open the PR in ADO; record its number | The PR number is recorded |
| 8 | Build | builder | Approve requests; answer decisions | Every task of the phase is done |
| 9 | Code review | reviewer, builder | Read the findings; decide on stops | At least one review round ran; no blocking finding is open |
| 10 | Phase pull request | the tool | Open the PR in ADO; record its number | The PR number is recorded |
| 11 | Finish and report | the tool | Read the measures | Every phase has a PR |
| 12 | Retro | retro agent, only with a reason | Read its suggestions for the team's knowledge | Nothing |

Starting the feature comes before stage 1 (the tool calls it stage 0). Stages 8, 9 and 10 run once for each phase of the plan. After the last phase, stage 11 follows.

### How you move from stage to stage

Inside a stage, the tool decides each next step. It never crosses a stage boundary by itself. You move on.

**In the terminal:** type `/aisdlc:next`. It shows the status and runs `aisdlc state advance`. Approve that command at the Copilot prompt. The skill then starts the next stage.

**In the UI:** press **Continue to stage ...** on the stage's page, then confirm. The next stage's run starts at once.

**When an exit check fails,** the move stops and lists the failures. Exit checks warn by default. You can fix the cause, or go on with a reason. The reason is recorded in the state and in the audit report.

```text
The exit check of stage 6 (plan) has 1 failure(s):
  - ...
To go on anyway, a human runs: aisdlc state advance --override "<reason>"
```

```powershell
aisdlc state advance --override "BA confirmed FR-08 is out of scope; written answer follows"
```

In the UI, the page shows "These checks failed". Type your reason in "Why go on anyway?" and press **Go on anyway**.

**A warning never stops a move.** For example, leaving stage 4 before the questioning agent has run warns that nobody has looked for open questions. Both front ends say so, and both go on.

A team can make a check blocking. Then the message says `The team made this check blocking (checks.<stage>.blocking), so --override does not apply`. Fix the failures first.

**To skip a stage,** give a reason:

```powershell
aisdlc state skip 1 --reason "No design document; planning from the ticket"
```

In the UI, open **Skip this stage** on the stage's page. For stages 8 to 10 a skip covers the current phase only.

### Start the feature

**Terminal:** start the Copilot CLI in the repo folder and type `/aisdlc:start`. The skill asks for the name and the mode. You can also run the tool yourself:

```powershell
aisdlc start order-status
```

**UI:** on **Features**, choose **Full workflow**, **Understand only** or **Quick change**, enter the name and press **Start**. The feature's first stage opens.

The name uses lower case letters, digits and hyphens. It has 2 to 40 characters and starts with a letter.

The tool creates:
- the feature folder `docs/aisdlc/order-status/`;
- the branch `aisdlc/order-status/plan`, and switches to it;
- the local state `.aisdlc/local/order-status.json`, which is never committed;
- the repo's guards in `.github/copilot/settings.local.json`, which is never committed either.

The guards act only while an aisdlc run is open. Outside a run, normal Copilot work in the repo is not affected.

### Stage 1: gather the inputs

An input is anything the agents should read: the design document, other documents, web pages on the allow list, and your own notes.

**Terminal:** type `/aisdlc:ingest`, and give the path of the `.docx` when asked. Or run the commands yourself:

```powershell
aisdlc ingest C:\designs\order-status.docx
aisdlc input add C:\designs\error-codes.xlsx
aisdlc input list
aisdlc input done
```

**UI:** on stage 1, enter the path in "The design document (.docx)" and press **Read the design in**. Add other files, a folder or a web page above it, and your notes below it. Then press **Inputs are complete**.

The tool turns each document into sections under `docs/aisdlc/order-status/`. It saves the images and lists the ones that need a human description. Agents cannot read images.

The design must be a real `.docx` file. Other documents may be `.docx`, `.xlsx`, `.pptx`, `.md`, `.txt` or `.html`.

**A note is your direction**, in your own words: "Use the shared date library", for example. It ranks like your answer to a question. In the terminal, write the note to a file inside the feature folder first:

```powershell
Set-Content docs\aisdlc\order-status\my-note.txt 'Use the shared date library'
aisdlc note add --from docs\aisdlc\order-status\my-note.txt
```

You can add an input later too. It counts as a late input, and the workflow asks you whether it changes what is built. A wrong document can be removed, and a wrong note withdrawn with a reason.

If the design changes later, ingest the new export again. Unchanged sections keep their IDs. Questions and differences that point at a changed section become "stale", and the next round of questions covers what changed.

### Stages 2 and 3: pin and check the contract

**Terminal:** type `/aisdlc:check-contract`. The skill asks for the contract file, pins it and runs the check. Or run:

```powershell
aisdlc contract pin C:\contracts\orders-api.yaml
```

**UI:** on stage 2, enter the path in "Path of the contract (.yaml) on this machine", and an optional name. Press **Pin the contract**.

The tool copies the contract to `docs/aisdlc/contract/`. This folder belongs to the service and is shared by all its features. In stage 3 the tool compares the design's final API mapping table with the contract. It writes the differences to `findings.md`: missing fields, types, formats, required flags and enum values. In the UI, stage 3 shows each difference with both sides quoted.

The differences are not a pass or a fail. They feed the questions.

### Stage 4: answer the questions

The griller reads every design chunk and the findings. It writes questions in rounds, up to 3 rounds by default. Each question has:
- the question and why it matters;
- a recommended answer;
- who should answer: you, a BA, an API designer or a tech lead;
- whether it blocks, and its stakes: high, medium or low.

**The first question may be the tool's own:** "Where do the code and the tests of this feature's APIs go?" It is asked in every application, unless `project.libraries` already says it. Choose one tier (in this repo) or two tier (in an API library repo). Section 8 explains what follows.

**Terminal:** type `/aisdlc:grill`. The chat asks you each of your questions, one at a time. Reply in your own words, or say that you accept the recommendation. The skill records your words exactly as you typed them.

**UI:** press **Run** on stage 4. The agent's questions appear on the page. Your own are under **For you**, and the one the workflow waits for is first. Type your answer and press **Record my answer**, or press **Accept the recommended answer**.

Questions for a BA or an API designer go out in a file. Section 6 shows how.

The next round reads your answers. It sets each question's status and asks follow-ups where needed.

**Exit check:** no blocking question is open. You can carry a blocking question as an assumption by accepting its recommended answer. Moving on then needs an override with a reason. Each PR lists these assumptions first, with their stakes.

### Stage 5: write the clarifications record

The griller writes `clarifications.md`. This record is the working spec. It holds:
- the clarifications, and the corrections to the design;
- the deviations from the contract;
- the assumptions, and the deferred items;
- the requirement list (FR-01 and so on).

Each deviation from the contract names an owner and a side:
- `contract`: the contract is right, so the code follows the contract.
- `design`: the design is right, and the contract will change.
- `assumption`: no answer yet, so the code follows the recommended answer.

For a `design` deviation, the griller writes a patch for the contract, unless contract tests are `off`. The tool shows you the difference and asks "Accept the contract patch for deviation D-001?". Pick **Accept**, or **Reject, and say why**. Accepted patches build the **effective contract**: the pinned contract with the agreed changes. The contract tests validate against it.

**Terminal:** type `/aisdlc:clarify`. **UI:** press **Run** on stage 5.

**To ask for changes:**
- **UI:** press **Comment** beside any line, write it and press **Add comment**. Then press **Send the comments back**. The griller revises the record with your comments, and **See what the last run changed** shows the difference.
- **Terminal:** write your comments in `docs/aisdlc/order-status/reviews/clarifications.md`, then type `/aisdlc:clarify` again.

**Exit check:** every finding is resolved or carried as an assumption, and every deviation has an owner and a side. With contract tests on, every `design` deviation has a patch, and every patch applies cleanly and is accepted.

When you leave stage 5, `clarifications.md` and the patches are **locked**. After that, only a run that the tool opens for a recorded reason may change them. A late answer is such a reason.

### Stage 6: plan

The planner writes `plan.md`. It holds two approaches and the chosen one, the phases and the tasks. It also says how each deviation is handled, and lists the risks and the deferred or waived items. Each phase is one PR. A task names:
- `Files`: the files it may change;
- `Requirements`: the FR IDs it covers;
- `Relies on`: the clarifications, deviations and assumptions it builds on;
- `Operations`: the API operations it implements;
- `Tests`: the test classes it must have.

When contract tests are on and the service has none yet, the first task (`P1-T1`) generates the contract-test setup. The tool does that task itself, without an agent.

**Terminal:** type `/aisdlc:plan`. **UI:** press **Run** on stage 6.

The tool runs `aisdlc check plan` after each planner run. It gives the planner a second try with the failures. After that it stops and shows them to you.

**The plan review.** In the full workflow, once the plan passes its check, a reviewer agent reads it one time, before any code exists. It looks for what a form check cannot see: a requirement covered in name only, tasks in an order that cannot be built, tests that cannot fail, a clarification the plan contradicts. It must prove each finding with a line of the plan and the ID it breaks.
- The planner then gets the findings once and answers them: it changes the plan where a finding is right, and says why where it is not.
- **The findings never stop the workflow.** Nobody checks them again after the planner's answer. They are in `docs/aisdlc/order-status/reviews/plan-review.md`, in the UI under **Documents**, and in the plan PR's audit report. Read the plan against each one before you approve the plan PR. Where you disagree with the plan, send it back with a comment, as below.
- It costs two more agent runs for a feature. Turn it off with `review.plan: off` (section 11). A quick change never has one.

**To ask for changes before the plan PR:**
- **UI:** press **Comment** beside a line of the plan, then **Send the comments back**.
- **Terminal:** write your comments in `docs/aisdlc/order-status/reviews/plan.md`, then type `/aisdlc:plan` again.

**Exit check:** `aisdlc check plan` passes. It checks the structure, that every requirement and every operation is covered, and that every code task names its tests. It warns when a phase has more than 8 tasks.

### Stage 7: the plan PR

**Terminal:** type `/aisdlc:open-pr`. **UI:** press **Run** on stage 7. The page then shows the three steps.

The tool does the mechanical work:
1. It commits the feature's documents.
2. It commits the audit report `reports/plan.md`.
3. It pushes the plan branch.
4. It writes the PR title and description to a file, and builds a link to ADO's "create pull request" page.

You open the PR by hand. Section 8 lists the four steps. Then record the number:

```powershell
aisdlc pr record 101
```

In the UI, enter the number in "Number Azure DevOps gave it" and press **Record the number**, then **Continue**. In the terminal, type `/aisdlc:open-pr` again after you record it. The stage then reports `done`.

`plan.md` is **locked** from the moment the plan branch is pushed. Later changes go through a plan revision (section 8).

### Stage 8: build a phase

The tool creates the phase branch, `aisdlc/order-status/p1`, from the branch below it. Then it works through the phase's tasks in plan order. For each task:
1. The builder writes a failing test first where that makes sense, then the code. It may run `aisdlc test` as often as it likes. Those runs never count.
2. The builder hands back. The tool runs the **precheck**: the full Maven build, `mvnw.cmd -B -ntp clean verify`, with unit and contract tests.
3. **Green:** the tool ticks the task in `plan.md` and commits the code with the AI trailers.
4. **Red:** the tool saves the attempt, restores the tree, and tries again. The next brief carries what failed.

After 2 failed attempts the task goes to the stronger builder, `aisdlc:builder-opus`. After 2 more, the tool stops and the task needs you (section 10).

The tool also checks that every test the task names has run and passed. It reads the test reports for skipped tests, missing tests and changes to the test setup. Each of those needs your decision (section 6).

**Terminal:** type `/aisdlc:build`. To watch the agents and the build lines, run this in a second terminal in the repo folder:

```powershell
aisdlc watch
```

Use `aisdlc watch --agent builder` for the builder alone. `watch` only reads. Press Ctrl+C to stop it.

**UI:** press **Run** on stage 8. **Agent activity** shows each step of the agent as it happens. **The whole run** opens every agent with its tool calls and the build lines. The task table shows each task's attempts, its last full check and its commit. Open a check to read its output, or an attempt to see what it changed.

**Exit check:** every task of the phase is ticked, or replaced by a split. The precheck also reports contract coverage: each operation and documented response code that no test called. Coverage warns by default.

### Stage 9: review a phase

A reviewer agent with a fresh context reads the phase's diff, the plan's tasks and the clarifications. It records each finding with proof: a red test run, or a file and line against a named requirement or clarification. A finding is **blocking** when a requirement, a clarification or the contract is broken. Anything else real is **non-blocking**.

When a blocking finding is open, the builder fixes it and the tool runs the precheck and commits. Then a new review round runs. At most 3 rounds run per phase.

**Terminal:** type `/aisdlc:review`. Use `aisdlc watch --agent reviewer` to follow it. **UI:** press **Run** on stage 9.

The findings are in `docs/aisdlc/order-status/reviews/p1.md`. In the UI, stage 9 shows each one with its proof, and what the reviewer was given to read.

**Exit check:** at least one review round ran on the phase, and no blocking finding is open. To go on without a review, say so:

```powershell
aisdlc state skip 9 --reason "Hotfix reviewed in pairing; no agent review"
```

**To turn the code review off for a whole repo,** set `review.code: off` in `.aisdlc/config.yaml` (section 11). Stage 9 then runs no reviewer. Each phase is recorded as skipped, with the setting as the reason, and its audit report says that nobody reviewed the code. A review that has already started on a phase is still finished.

### Stage 10: the phase PR

This works like stage 7, on the phase branch. The PR targets the branch below: the plan branch for P1, P1's branch for P2, and so on. Open it in ADO. Record its number.

After stage 10 you continue to stage 8 of the next phase. After the last phase you continue to stage 11.

### Stage 11: finish and report

The tool prints an audit summary of every branch.

```powershell
aisdlc report
aisdlc report --measures
```

`--measures` gives the lead time, the PR outcomes and the counts. It works at any time, also after the merges. Use `--export measures.json` to keep them in a file. In the UI, stage 11 shows them, and **Export the measures** downloads the same file.

**Exit check:** every phase has a PR number, and the plan too in full mode.

### Stage 12: retro

The tool looks in the feature's records for reasons to change the team's shared knowledge: a rule that was waived, knowledge that was missing, a search that found nothing. Without such a reason the stage ends at once and costs nothing. With one, the retro agent writes suggestions. The owner of each piece of knowledge decides; nothing changes by itself.

**Terminal:** type `/aisdlc:retro`. **UI:** press **Run** on stage 12, and read the suggestions there.

The last move then completes the feature. In the UI the button is **Complete the feature**. The repo's guards are removed when no open feature is left. You can run the retro again later, for example after the reviewers' comments came in.

### When the feature is finished: clean up

A feature is finished when it is complete and every PR it opened is merged or closed, or when you dropped it with `aisdlc close`. The next step then asks you for one cleanup of its scratch files:

```powershell
aisdlc cleanup order-status --dry-run
aisdlc cleanup order-status
```

`--dry-run` lists what would go, by kind and with sizes, and removes nothing. The cleanup removes the build logs, the PR text drafts, the leftovers of ended steps and conflict resolvers, and Copilot's own logs of the feature's web UI runs.

**At the end of a work session,** run it for the whole repo: `aisdlc cleanup` in PowerShell, `/aisdlc:cleanup` in the terminal, or **Clean up** in the box **Scratch files on this machine** on the UI's **Features** page. A feature in progress keeps its newest build log.

**Always kept:** each feature's state and history, the agents' briefs, the check and test results, the approvals, the usage, the retro, every branch and stash, the clones of other repos, and everything in git. A feature with an open step or a running build is skipped, and the cleanup says so.

`aisdlc cleanup` is human-only: when the chat runs it, the guard asks you to confirm.

### A technical change with no design document

A refactoring or an upgrade has no functional design, and needs none.

- **A small one** (one library version, one class tidied up): use quick mode, below, and answer "no" to "Does this change the API?".
- **A larger one** (a framework upgrade, a refactoring across modules): use the full workflow, and give your own words in place of the design. Stage 1 needs one input of any kind: a note, or a file such as the ticket or a migration guide.

```powershell
aisdlc start upgrade-spring-boot
Set-Content docs\aisdlc\upgrade-spring-boot\my-note.txt 'Move to Spring Boot 4 and Java 25. No behaviour change. Keep all contract tests green.'
aisdlc note add --from docs\aisdlc\upgrade-spring-boot\my-note.txt
aisdlc input done
```

What changes without a design:
- **Stage 2** still asks for the service's contract. Pin the existing one, so the contract tests show that the behaviour did not change. A repo with no API contract skips the stage: `aisdlc state skip 2 --reason "Library module; it has no API contract"`.
- **Stage 3** finishes by itself with "no design mapping table". There is nothing to compare.
- **Stage 4** asks the technical questions only. They test your notes: is each one complete enough to build, and does it fit the libraries the service uses?
- **Stage 5** holds technical requirements only (`TR-01`, `TR-02`), each traced to your note or document. The plan must cover each one, and a review finding may cite one.

### Modes: full, quick and understand

| Mode | Stages | Use it for |
|---|---|---|
| `full` (the default) | 1 to 12 | A new API, or a large change from a design document |
| `quick` | 2, 5, 6 and 8 to 12 when the API changes; 6 and 8 to 12 when it does not | A small change: a bug fix, a new field, a mapping change |
| `understand` | 1 to 5 | Questioning a design and writing the clarifications, with no code |

**Quick mode** asks two things: a one-line description, and "Does this change the API?".
- With "no", it skips the contract stages and the grilling.
- With "yes", it pins the contract, and a short griller run looks for deviations.
- The plan has one phase. One branch, the plan branch, holds the plan and the code.
- Stage 10 opens the one PR into the base branch, `main` by default.

Start quick mode with `/aisdlc:start` in the terminal, or with **Quick change** on the UI's **Features** page. To start it from PowerShell instead, write the description to a file in the feature folder first:

```powershell
New-Item -ItemType Directory docs\aisdlc\fix-status-404
Set-Content docs\aisdlc\fix-status-404\quick-description.txt "Return 404, not 500, for an unknown order"
aisdlc start fix-status-404 --mode quick --description-file docs\aisdlc\fix-status-404\quick-description.txt --api-change no
```

**Understand mode** ends after stage 5. You may open a spec PR by hand. To build from it later, continue into full mode without starting again:

```powershell
aisdlc mode full
```

In the UI, press **Continue into the full workflow**.

## 6. Questions and decisions

### How agents ask

Agents cannot ask you anything while they work. An agent that needs an answer records a question with `aisdlc questions add` and goes on with its recommended answer. The workflow then asks the question:
- your questions come to you one at a time, in the chat or on stage 4's page;
- questions for a BA or an API designer end the run with a human step, `export-questions`. Export them as shown below. Then type the skill again, or press **Continue**.

Builders and planners may raise questions too, after stage 5. Those reach you the same way, at the next step.

### Answer your own questions

**Terminal:** reply in the chat. The skill writes your exact words to a file and records them. Or record an answer yourself:

```powershell
aisdlc questions answer GQ-003 --text 'Use the carrier status when the order system has none'
aisdlc questions answer GQ-004 --accept-recommended
```

Use single quotes in PowerShell. Double quotes would let PowerShell change any `$` in your text.

**UI:** on stage 4, type in "Your answer" and press **Record my answer**. Or press **Accept the recommended answer**.

Accepting the recommendation records an **assumption**. The build goes on with it. Each PR lists the assumptions its code relies on.

### Send questions to a BA or an API designer

**Terminal:**

```powershell
aisdlc questions export --format md --to questions-order-status.md
```

**UI:** on stage 4, open **For a BA, an API designer or a tech lead** and press **Export the open questions**. The browser downloads `questions-order-status.md`.

Send the file by your usual channel. Section 12 is a one-page guide you can send with it.

Do not wait for the answers. Accept the recommended answer as an assumption, and build on. When the answers come back, record them:

```powershell
aisdlc questions import questions-order-status.md
```

In the UI, pick the returned file there (at most 1 MB) and press **Import the answers**. The import reports what it recorded, what was already recorded, what is still unanswered, and what it skipped.

If a BA answers by mail or in a call, open their question on stage 4. Enter who gave the answer and "Their answer, as they gave it", and press **Record their answer**. The answer is recorded in their words, with their name.

### Late answers

An answer recorded after stage 5 is a **late answer**. For a question you carried as an assumption, say whether the answer matches it:

```powershell
aisdlc questions answer GQ-007 --text 'Amounts are in cents' --vs-assumption different
```

In the UI, the answer form asks "Compared with the assumption".
- **As assumed:** the tool marks the question done. Nothing else changes.
- **Different:** the tool lists the tasks and PRs built on the assumption. The griller updates the clarifications and the patches. The planner then adds a follow-up task in the current or the next phase.

If the contract changes in the middle of a build, the tool commits the new effective contract itself. It marks the branch "red until" the follow-up task, and that task comes next.

### Decisions the tool asks you for

Some steps need a choice from you. The tool shows the prompt, the detail and the choices. In the terminal they appear in the chat. In the UI they appear under "Your turn" on the stage's page. Agents cannot choose for you.

| Decision | When | Choices |
|---|---|---|
| `patch` | A contract patch for a `design` deviation | **Accept**, or **Reject, and say why** |
| `files` | An attempt changed only files the task does not list | **Accept the changes and run the precheck**, or **Reject them**: the attempt fails (counted) and the tree is restored |
| `tests` | The precheck is red only because of skipped tests, missing tests or test-setup changes | **Accept them, and say why (recorded)**, or **Reject**: the attempt counts as red and the tree is restored |
| `structure` | Before the first questions of stage 4, in an application with no `project.libraries` setting | One tier, in this repo; two tier, in an API library the tool found; or two tier, in another library repo whose name you type |
| `conflict` | A restack or sync paused at a conflict (section 8) | The recommended answer, an option the resolver named, or your own answer. For a file git cannot merge line by line: the new base's version or your branch's. For a file one side deleted: keep it or delete it |

Accept a skipped test only when you know why it is skipped. The reason goes into the audit report.

## 7. Permissions and guards

### What agents cannot do

These limits are in the tool's code. No setting removes them.
- No command exists to merge, approve or complete a PR, or to deploy.
- Agents never push. The tool pushes only branches under `aisdlc/<feature>/`. Only `aisdlc restack` and `aisdlc sync` force-push, always with a lease, and only when you start them.
- Agents never clone, fetch or pull. The tool does, and it clones only from your repo's own Azure DevOps organisation and project.
- `precheck` refuses a POM change that adds a Maven repository.

While an aisdlc run is open, the guards also refuse:
- `git commit`, `push`, `merge`, `rebase`, `reset --hard`, `clean`, and a checkout or restore of the whole tree;
- network commands, such as `Invoke-WebRequest`, `Invoke-RestMethod`, `curl`, `wget`, `Start-BitsTransfer`, and git's remote commands;
- Copilot's web tools;
- writes under `.aisdlc/local/`, and edits to files the tool owns;
- edits to locked documents;
- `aisdlc` commands outside the agent's role.

Each agent has its own limits:
- The griller and the planner edit only inside the feature folder, and never under `reviews/`.
- The builder never edits the feature's documents or the contract folder.
- The reviewer edits nothing. Its shell commands that write are refused too.

A guard refusal reads like `aisdlc guard: ... If this run is stuck, the developer can end it with aisdlc step --abandon`. The agent usually adapts and goes on. You only act when a run is stuck.

### Approval prompts

Agents ask for your approval before they change a file or run a command. Reads inside the repo need none, in the terminal and in the UI.

**In the terminal** you answer the Copilot CLI's own permission prompt. For a human-only command, the guard asks: "`aisdlc state advance` is a command only the developer may run. Confirm to run it."

**In the UI** a waiting request shows on every page as "An agent is waiting for your approval", and the page title gets a `(!)`. The request itself stands under "Your turn" on the stage's page, with the agent's reason and three kinds of button:
- **Allow once**: this call only.
- **Allow for this run: ...**: what it covers is written on the button. The run ends at the next human step, stop or done.
- **Deny**: optionally with a reason the agent will see.

Each request and your choice are kept in the **Audit trail**, under **Approvals**. Approvals you give in a terminal are not there: Copilot asks there itself, and the tool cannot see it.

| Request | What "Allow for this run" offers |
|---|---|
| One plain `aisdlc` command | "all `aisdlc test` calls", and so on, for that command |
| Any other single shell command | "the command ..., exactly" |
| A file write | "the file ...", or "every file inside the repo" |
| A read that still asks | "the path ...". When every read asks, also "every path inside the repo" |
| A command of several lines, a URL, an MCP call | none: **Allow once** only |

An `aisdlc` scope covers one plain command only. It never covers a second command on the same line, a sub-expression, a redirection or another program with the same name.

Requests never time out. A request waits until you answer, the run ends, or the UI stops.

**Reads in the UI.** An agent reads files inside the repo without asking. Three kinds of read still ask:
- A file that looks like a secret: `.env`, a key, a keystore, a `*secret*` or `*credential*` settings file. The list is `approvals.askFirst`.
- A search through a folder that holds such a file. A file that git ignores does not count here, because Copilot's search skips it.
- Anything outside the repo. A link that leads out of the repo counts as outside.

The Audit trail keeps each read that needed no approval: press **Show ... more** at the end of the list. To let every read ask again in one repo, put this in its `.aisdlc/config.yaml`:

```yaml
approvals:
  repoReads: ask
```

**Files that no agent may see.** The list above makes the UI ask. It does not stop you from saying yes, and it does not apply to the terminal. To block a file for Copilot altogether, use GitHub's **content exclusion**. It needs a Copilot Business or Enterprise plan. An organization owner sets it on GitHub, for repos in Azure DevOps too. GitHub itself says that it is not a security boundary: an agent may still reach a file indirectly, for example through a command. So keep real secrets out of the repo.

Human-only commands never reach the approval list. The UI refuses them from agents and tells the agent to use the button.

## 8. Reviews, fixes and pull requests

### Open a PR in ADO

For each PR the tool gives you a link, a title and a description. The description is in `.aisdlc/local/pr-<feature>-<branch>.md`, for example `pr-order-status-p1.md`. Then:
1. Open the link. It opens ADO's "create pull request" page with both branches filled in. When your remote is not an ADO URL there is no link, and the tool names both branches instead.
2. Paste the title and the description. The UI has a copy button for each.
3. Create the pull request. Its target is the branch below.
4. Record its number: `aisdlc pr record 102`, or **Record the number** in the UI.

The description lists:
- the tasks, with the agent that finished each one, and `AI-Assisted: yes`;
- the assumptions relied on, blocking ones first;
- every contract deviation, with its side and owner;
- the contract-test mode, and the coverage warnings;
- what changed in the plan and the clarifications since the PR below.

Each PR also carries its audit report, `reports/<branch>.md`. It holds the attempts, escalations, overrides, plan revisions, assumptions, deviations, review results and the requirement-to-test map.

### Stacked branches

Each phase is a branch stacked on the one below:

```text
main  <  aisdlc/order-status/plan  <  aisdlc/order-status/p1  <  aisdlc/order-status/p2
```

Reviewers can review the PRs in any order. Merge them from the bottom:
1. Merge the plan PR into `main` under its branch policy.
2. Before you complete the next PR, move it onto `main`. Run `aisdlc restack --onto main`.
3. In ADO, change that PR's target to `main`. Then run `aisdlc pr record 102 --retargeted`.
4. Merge it under the same policy. Repeat for the next phase.

**Never complete a PR whose target is another phase branch.** Phase branches have no branch policy, so no reviewer would be required. `aisdlc pr status` warns when that happened.

In the UI, the **Pull requests** tab shows what a merge below asks for, with **Move the phase onto main** and **I changed the target**. It also shows how the branches sit on each other.

### Record merges and verdicts

```powershell
aisdlc pr status
aisdlc pr merged 102 --outcome minor
```

`pr status` fetches the target branches and finds merges by ADO's default message, "Merged PR 102: ...". Record a merge yourself when the message differs. The outcome is the reviewers' verdict: `as-is`, `minor`, `major` or `abandoned`. It feeds the team's measures. In the UI, the **Pull requests** tab has **Check for merges** and **Record the merge**.

### Fix a phase after PR comments

When reviewers comment on a phase PR in ADO:
1. Copy the comments into a file, for example `docs/aisdlc/order-status/reviews/p1-pr.md`.
2. Type `/aisdlc:fix` in the terminal. The skill asks for the phase and the comments file. It runs `aisdlc fix --phase p1` for you, with `--comments` when the file is elsewhere.
3. The tool switches to the phase branch, and the builder makes the changes. The tool runs the precheck, commits, refreshes the audit report and pushes.
4. Run `aisdlc restack`, so the phases above pick up the fix.
5. Switch back to the branch the answer names, with `git switch`.

The phase's PR must be prepared first, and the tree must be clean. These commits count as rework after the PR opened.

### Restack

`aisdlc restack` rebases the phases above a changed phase and force-pushes them with a lease. It refuses:
- while an agent step is open, or the tree is dirty;
- when the remote branch has commits your local branch lacks. Bring them in first: `git switch BRANCH`, `git rebase origin/BRANCH`, then run `aisdlc restack` again.

`restack` is human-only. The chat may start it when the workflow asks for one, and the guard then asks you to confirm.

On a conflict, restack pauses and pushes nothing. It names the branch and the files. "A restack or sync paused at a conflict", below, says how to go on.

### Bring in the latest base branch with `sync`

When the base branch (`branches.base`, `main` by default) has moved on while your feature is open:

```powershell
aisdlc sync
```

The tool fetches the base branch, rebases the lowest open branch of the feature onto it, and lets the branches above follow. A rebase with no conflict is pushed at once, and the PR pipeline builds it.
- While the plan PR is open, the plan branch moves, and phase 1 follows it. In quick mode the plan branch holds all the work.
- `sync` is human-only, and the chat never runs it for you. Type it in PowerShell, or press **Bring in the latest main** on the UI's **Pull requests** tab.

### A restack or sync paused at a conflict

A conflict means that your branch and the branch it moves onto changed the same lines. The tool leaves the rebase paused. Go on with help:
- **Terminal:** type `/aisdlc:merge`.
- **UI:** press **Run** on the stage's page. The **Pull requests** tab shows the paused restack, the files in conflict and the agent's questions.

A rebase replays your commits one by one, and may stop at several of them. At each stop the tool does the first of these that applies:
1. **The files are settled:** they hold no conflict markers any more, because the agent or you settled them. The tool goes on with the rebase.
2. **A question is open:** the tool asks you (a `conflict` decision, section 6).
3. **A file the tool owns is in conflict:** the plan, the clarifications record, the reports or the contract folder. No agent may edit those. Settle them by hand, then go on as above.
4. **Two agent runs left markers and asked nothing:** the tool stops. Settle the files by hand and go on, or give up.
5. **Otherwise the resolver agent runs.** It removes the markers so that what both sides meant still holds. When it cannot tell, it records a question and ends. A later run carries your answer.

After the last stop the tool runs the precheck on the new tip.
- **Green:** it pushes with a lease, and the phases above follow. They may pause again.
- **Red:** the builder fixes the build, as for a phase fix. After four failed attempts the tool stops. Fix the build by hand on the branch, commit it with git, and go on as above: the tool checks again.

You can step in at any time:
- Settle a file by hand at any stop: remove the lines that start with `<<<<<<<`, `=======` and `>>>>>>>`, keep the text that is right, and save. Then go on as above. The tool still runs the precheck and pushes.
- See where it stands: `aisdlc conflict status` shows the stop, the files, the questions and the answers.
- Give up: `aisdlc conflict undo` (human-only), or **Give up the paused restack** on the UI's **Pull requests** tab. The branch goes back to where it was, and nothing of it is pushed. The rebased work is kept under a git ref, and anything left in the files in a git stash. The command prints both. It is refused while an agent is still working.

The questions of a conflict stay with the conflict. They are not grilling questions, so an answer starts no late-answer run. When an answer shows that a requirement changed, add a note (`aisdlc note add`).

A team that wants the old behaviour sets `conflicts.help: off`. Restack and sync then undo the rebase at once and print the git commands to settle it by hand.

### Work in another repo: `clone` and linked features

When part of a feature belongs in another repo, that part is a feature of its own there, linked to yours. First get the other repo onto your machine:

```powershell
aisdlc clone YOUR-OTHER-REPO
```

- The tool builds the address from this repo's remote: the same Azure DevOps organisation and project, with the repo name you give. Many teams name a repo after its artifactId.
- It clones next to this repo, into `PARENT-FOLDER\YOUR-OTHER-REPO`. After `aisdlc setup --clone-dir FOLDER` it clones into `FOLDER\YOUR-OTHER-REPO` (section 3). `--into FOLDER` names another folder for this one clone.
- A folder that already holds a clone of that repo is used as it is. Any other folder there is refused. A clone that fails leaves no folder behind.
- It prints your next two commands: `cd` into the clone, then `aisdlc start YOUR-FEATURE --linked-to PATH-OF-THIS-REPO#YOUR-FEATURE`.
- With a remote that is not Azure DevOps it clones nothing, and gives the plain `git clone` command for you to run.

A task of your feature that needs the other repo's work waits for it. When the tool can see on this machine that the other work is done, the wait ends by itself. Otherwise, for example for a release, confirm it with `aisdlc needs done TASK --reason "WHY"`.

### An application and its API library

Teams build an API in one of two ways:
- **One tier.** The code and all its tests are in the application's own repo. This is the flow of section 5.
- **Two tier.** The code and all its tests are in an API library repo, such as `api-servicing`. The application, such as `servicing`, only takes the library as a dependency.

For two tier you work in the application, and the tool brings the library in:
1. **The question.** The first question of stage 4 asks one tier or two tier, and which library (the `structure` decision, section 6). It is asked in every application, also in one that holds its own controllers. It is not asked for a quick change with no API change, in understand mode, or when `project.libraries` is set. A one-tier team sets `project.libraries: none` once, and is not asked again.
2. **One grilling.** The questions of stage 4 cover both repos. The tool adds a note, so that each requirement that belongs in the library names it.
3. **The clone and the start.** Before the planner runs, the tool finds the library's clone or clones it, as `aisdlc clone` does. A clone that is already there must have a clean tree. The tool fetches it, switches it to its base branch, moves that branch forward, and tells you what moved. Then it starts a feature of the same name and mode in the library, linked to yours, with the same contract.
4. **The library's feature starts at its plan,** from your feature's record. Its stages 1 to 5 are recorded as skipped. You still approve its plan PR and its phase PRs there.
5. **Where you work.** In the UI, the library's feature is a page of the same window, and the application's waiting task links to it under **Linked feature**. In a terminal, one session works in one folder: open a new Copilot CLI session in the library's clone and type `/aisdlc:next` there.
6. **The snapshot.** After each green phase of the library, the tool installs a snapshot of it into your local Maven repository. The application's tasks wait for that, then build against it. Publishing to the shared feed stays with the library's pipeline, after its PR merges.
7. **The release.** The application's last task moves to the released version. Confirm the release with `aisdlc needs done`.

Know these limits:
- Until the library is released, the application's PRs cannot build in the pipeline. They need the snapshot, which is on your machine only.
- The library's record is copied once, at its start. An answer you change later in the application does not reach it by itself.

**To settle the layout without the question,** set it in the application's `.aisdlc/config.yaml`:

```yaml
project:
  libraries: [api-servicing]    # none: this application is one tier
```

A new, still empty library repo cannot be recognised from its code. Set `project.layout: library` in its own `.aisdlc/config.yaml`. In a library, every agent is told that the code and its tests belong there, and never to add an application class under `src/main/java`.

### Change the plan after it is locked

After the plan PR, ask for a revision instead of editing `plan.md`:

```powershell
aisdlc plan revise --reason "Reviewer asks to split the mapper work"
```

Put the review comments in `reviews/plan.md` first. After `plan revise`, type `/aisdlc:plan`. In the UI, comment on stage 6's page and press **Send the comments back** instead.

The planner changes only open tasks. The tool checks the revision and logs it at the end of `plan.md`.

If you edit a locked file by hand, the next step stops with `hand-edit` and shows the difference. Revert your edit, or keep it on purpose:

```powershell
aisdlc state accept-edit plan.md --reason "Renamed task title to match the ADO work item"
```

## 9. Cost and usage

### How Copilot bills

Since 1 June 2026 GitHub bills Copilot in **AI credits**, based on tokens. One AI credit is USD 0.01.
- A Business seat includes credits equal to its price: USD 19, or 1,900 credits a month.
- An individual Pro plan includes 1,500 credits a month.
- Allowances reset on the 1st of each month at 00:00 UTC. Unused credits do not carry over.

Read the details on GitHub's pages:
- https://docs.github.com/en/copilot/concepts/billing-and-usage/individuals/billing
- https://github.blog/changelog/2026/04/27/github-copilot-is-moving-to-usage-based-billing/

### What one sample feature cost

These figures were **measured on a test laptop with one small sample feature**. They were not measured on the company VDI. Your features will differ.

Rates the CLI recorded for `claude-sonnet-5.5`:

| Tokens | USD per million | AI credits per million |
|---|---|---|
| Input | 2.00 | 200 |
| Cache write | 2.50 | 250 |
| Cache read | 0.10 | 10 |
| Output | 10.00 | 1,000 |

The sample was a small API change: 3 phases and 9 tasks in the terminal run.

| Run | Sessions | Model calls | AI credits |
|---|---|---|---|
| Terminal, the full run | 9 | 198 | about 266 |
| UI, phases 1 to 4 and the start of phase 5 | 29 | 248 | about 439 |

The two runs did not do the same work.
- The terminal run started at the plan. Its grilling answers and clarifications record were prepared in advance.
- The UI run grilled the design for real and wrote the clarifications. It sent one review comment back on both the clarifications and the plan. Its plan had 5 phases. It built 4 of them, then stopped early in phase 5 when the test account ran out of credits. Every call that ran was recorded, so 439 is exact for the work done. A complete run would cost more, by about one more phase.

So do not read the difference as the price of the UI alone.

For scale: 266 credits is about 14% of one Business seat's monthly credits. 439 credits is about 23%.

### Where the credits go

Over one month of test runs, the credits split like this:
- cache writes: about 54%;
- output: about 32%;
- cache reads: about 13%;
- fresh input: under 1%.

These shares are rounded, from the month's token totals. Every model call sends the whole conversation so far. Most of it comes from the cache, which is cheap to read. Each new file read and each new tool result is written into the cache once, and that write costs more. So an agent that reads many files, one by one, pays mostly for cache writes.

### How to spend less

- **Give the agents what they need up front.** A clear design, full answers and repo conventions in `.github/copilot-instructions.md` mean less reading file by file. Narrow `Files` lists in the plan help too. Ask for them in your plan comments.
- **Keep features small.** Use quick mode for small changes. Ask for small phases and thin tasks.
- **Answer promptly.** A session that waits for your answer or approval loses its cache after about 5 minutes. The cache is then written again. In the UI, use **Allow for this run** for requests you trust.
- **Turn off a review you do not need.** `review.plan: off` saves two agent runs for a feature. `review.code: off` saves the review rounds of every phase, and then nobody reviews the code but the people on the pull request.
- **Do not rerun whole stages without need.** Collect all your review comments, then send them back once. After a UI restart, press **Resume** rather than **Give up this step** and **Run**.
- **Watch the usage page.** Check it after each stage.

### Read the usage page

Open the **Usage and cost** tab of a feature in the UI. It shows:
- the feature's agent runs, agent time, **AI credits** with their price, and tokens;
- the same for each stage, and for each phase of the build, with the largest brief an agent was given;
- the five most expensive runs, and why each one ran;
- every run, with its cache and reasoning tokens, when you open **Every run**;
- what made runs repeat: failed attempts, documents you sent back, review rounds.

**AI credits** are what Copilot reports for a run's tokens. This is what you pay for: one credit is USD 0.01. "Not reported" means the engine gave no figure.

**Runs started from a terminal** lists the repo's Copilot sessions that the UI did not run, from the CLI's session log. It is best effort. Start the UI to read it, even if you work in the terminal.

`aisdlc doctor --probe --allow-model-calls` prints its own cost before it starts.

## 10. Troubleshooting

### Exit codes

Every `aisdlc` command exits with one of these codes.

| Code | Meaning |
|---|---|
| 0 | OK |
| 1 | A check failed. The message says how to go on. |
| 2 | Wrong use of the command. Run it with `--help`. |
| 3 | Refused: a wrong token, a step held elsewhere, a locked file, or "not allowed now" |
| 4 | Internal error. Set `$env:AISDLC_DEBUG = "1"` and run the command again to see the details. |

### Install and engine problems

**`doctor` shows `FAIL`.** Each line names its fix. Run that fix. Common lines:
- `Copilot CLI: not found on the PATH (set AISDLC_COPILOT to its path)`. Install the CLI, or set the variable to the full path of `copilot.exe`.
- `COPILOT_AUTO_UPDATE=false in the user environment: not set`. Run `aisdlc setup --team YOUR-TEAM` again.
- `The stable jar is present: ... is missing`. Run `aisdlc setup --team YOUR-TEAM` again.

**The UI says "The griller agent stopped before it finished its step"** (or another agent). The page shows what the engine reported. Fix the cause. Then press **Run the step again**. The step stays open meanwhile.

| Message | What to do |
|---|---|
| `this UI uses the legacy SDK (com.github:copilot-sdk-java), which accepts protocols X to Y; the CLI reports N. Run aisdlc doctor --probe.` | Your CLI speaks another protocol. Run `aisdlc doctor --probe`. Check 1 writes `ui.sdk`. Restart the UI. If it still fails, check that the CLI is the tested version and that `COPILOT_AUTO_UPDATE=false` is set. |
| `the Copilot CLI is not signed in: run copilot login once in a terminal, then try again.` | Run `copilot login`, then press **Run the step again**. |
| `the Copilot CLI was not found (ui.runtime.cliPath, install.json, PATH): install the Copilot CLI or set ui.runtime.cliPath.` | Install the CLI, or set `ui.runtime.cliPath` in `%LOCALAPPDATA%\aisdlc\platform.local.yaml`. |
| `the agent aisdlc:griller was not found; run aisdlc setup or check agents.grill` | The agent did not load. Run `aisdlc doctor` and check the plugins line. Run `aisdlc doctor --probe`: check 9 finds a clash and fixes the setting. If your team kit points a stage at its own agent, check that the name in `team.yaml` exists. |
| `the Copilot CLI did not answer within N seconds. Run aisdlc doctor --probe.` | Run the probe. Then press **Run the step again**. |

**"Not signed in to this aisdlc UI".** The link was used or is old. Run `aisdlc-ui` again. It opens a fresh link, also when the UI is already running.

**"The browser could not be opened."** Run `aisdlc-ui --no-browser` in another window. It prints the address to open.

**"aisdlc is not set up on this machine".** The UI offers no **Start** until you run `aisdlc setup`. Then reload the page.

**The CLI asks you to switch models.** If an agent does not run on its own model, the skill says: "Please switch with `/model <model>` now, and tell me when you are ready." Switch, and say so. Switch back when the agent finishes.

### Runs and steps

**"a step is running elsewhere: agent step S-... on the cli front end since ... If it is dead, a human can run: aisdlc step --abandon".** The other front end holds the step.
- Finish the step where it runs.
- If that session is gone, abandon the step: `aisdlc step --abandon`. Add `--adopt` to keep the agent's work. The tool then checks it as if the agent had finished.
- In the UI the page says "A terminal session is running this feature." Use **Watch the terminal session** to follow it, or **End the terminal's run** once that session has ended. Tick **Keep the work it did so far** to adopt it.

**The terminal shows an open step with no token.** The skill lost the step's token. Run `aisdlc step --abandon` in PowerShell. Then type the skill again.

**The CLI cut off a long `aisdlc step` call.** Type the skill again. The tool runs the pending check again where it stopped.

**"the lease of step S-... ran out; Run starts afresh".** A step stays leased to its front end for `steps.leaseMinutes` (240 by default). The UI renews the lease while its agent works. This message appears when a step stayed open past its lease with nobody working on it, for example after the UI stopped. The step counts as abandoned. In the UI the page says "The last agent run did not finish its step." Press **Run**.

**"This step was cut off when the UI closed."** The UI restarted during an agent step. Press **Resume**. The UI picks up the same session, or opens a new one on the same brief. Use **Give up this step** only if you want to drop it.

**"Another feature's run is open in this repo".** One repo runs one feature at a time. Finish or abandon the other run first.

**"The working tree has changes outside docs/aisdlc/order-status/ (...). Commit or stash them first."** The tool never starts an agent on a dirty tree. Commit your changes, or stash them:

```powershell
git stash push --include-untracked
```

Then type the skill again, or press **Check again** in the UI.

**"You are on branch ...".** The tool expects another branch. Run the `git switch` command it shows. Then go on.

### Conflicts, clones and disk space

**"... is paused at a conflict. Finish it first: type /aisdlc:merge in Copilot CLI, or press Run ..."** A restack or sync paused earlier. Finish it as the message says, or give it up with `aisdlc conflict undo`. Section 8 has the steps.

**A conflict is in a file only the tool writes** (the plan, the clarifications record, the reports or the contract folder). Settle the files the message names by hand. Then type `/aisdlc:merge`, or press **Run**.

**The build stays red after a conflict.** After four failed attempts the tool stops. Fix the build by hand on the branch the message names, commit it with git, then type `/aisdlc:merge`. It checks again, then pushes.

**"aisdlc could not clone it".** The API library, or the repo you named, did not clone. Check that the repo exists in Azure DevOps and that you can open it in the browser. The tool creates no repos. Then run `aisdlc clone REPO` yourself, and go on.

**"... exists, and it is not a git clone".** Another folder has the name the clone needs. Move it away, or clone elsewhere with `aisdlc clone REPO --into FOLDER`.

**"The clone of ... has changes".** The library's clone has uncommitted work. Commit or stash it there, with the command the message shows. Then go on.

**"There is not enough space on the disk".** A drive is full. Run `aisdlc doctor` and read the four `folder-` lines: each shows a folder, the room left on its drive, and how to move it (section 3). `aisdlc cleanup` frees the tool's scratch files.

### Exit checks, skips and overrides

**A move to the next stage fails its exit check.** Fix the failures and try again. Or go on with a reason: `aisdlc state advance --override "YOUR REASON"`, or **Go on anyway** in the UI. Avoid `$` and `%` in a reason you type on the command line.

**"phase P1 has not been reviewed: no reviewer round has run".** Stage 9 needs at least one review round. Run the review: `/aisdlc:review`, or **Run** in the UI. To go on without one, skip it with a reason: `aisdlc state skip 9 --reason "WHY"`.

### Build stops

**"Work P1-T2 needs the developer: 4 attempts failed."** The task gets no more attempts. Pick one option:
- Split it into smaller tasks: `aisdlc plan revise --split P1-T2`. In the UI, press **Split P1-T2** and give a reason.
- Finish it yourself. Make the change. Run `aisdlc precheck` until it is green. Then run `aisdlc task done P1-T2 --by-hand`. In the UI, press **Mark P1-T2 done by hand**. The commit then carries no AI trailer, or `AI-Assisted: partial` when agents tried first.

**"The precheck failed before it could judge the code (dependency). This does not count against P1-T2."** This is an infrastructure failure, such as an unreachable mirror or a wrong JDK. Fix the cause. Then type the skill again, or press **Continue**. The tool runs the check again on the same tree.

To drop the attempt instead, run `aisdlc task reset P1-T2`.

**"the service needs the Maven wrapper".** Add the Maven wrapper to the service repo. Commit it.

**"another build is running".** One build runs at a time in a repo. Wait for it to end.

**The precheck is red with `effective-contract`.** The effective contract file differs from the one the tool generates. Someone edited it, or `deviations.yaml` changed. Generate it again:

```powershell
aisdlc contract effective
```

**A flaky test turned the precheck red.** Run the build again on the same tree: `aisdlc precheck --force`. In the UI, press **Run the full check again** on stage 8. The new result replaces the old one.

**"The review of P1 needs the developer: 3 rounds ran and blocking findings are still open (...)".** Read the findings in `reviews/p1.md`. Pick one option:
- Fix them by hand. Run `aisdlc precheck` until it is green. Then run `aisdlc commit`.
- Go on with an override and a reason. The findings stay on record.

**"hand-edit".** A locked document changed outside a run the tool opened. Revert the file, or keep it with `aisdlc state accept-edit FILE --reason "WHY"`. In the UI, type why you keep it and press **Accept the edit**.

### State and features

**The state file is lost.** Rebuild it from the branches and the ticks in `plan.md`:

```powershell
aisdlc state rebuild
```

PR numbers and attempt counts are lost. The reports say so.

**A feature is dropped.** Close it without a report: `aisdlc close order-status`. The repo's guards are removed when no open feature is left.

**More than one feature in a repo.** Add `--feature order-status` to `aisdlc` commands.

## 11. For team leads

### What to expect

- Developers stay in control. Agents never merge, and the base branch policy stays the real merge gate.
- Every AI-assisted commit and PR is marked. Each PR carries its audit report.
- Exit checks warn by default. You can make a stage's check blocking for your team.
- The build is judged by Maven and a contract validator, not by the agent.

### A rollout playbook

1. **Pick a pilot team.** Choose one team with a real feature that has a design document and a contract. Start with a small API change.
2. **Name champions.** One or two developers install first, run `aisdlc doctor --probe`, and take the first feature end to end. They then help the others.
3. **Prepare the team kit.** Set your team's defaults in `team.yaml`, and add your team's instructions (section 13). Tag a release.
4. **Agree the branch policy.** Make sure `main` requires reviewers. Teach the stack rule: never complete a PR into a phase branch.
5. **Brief the BAs and API designers.** Send them section 12. Agree how exported questions travel and who answers.
6. **Agree your baseline.** Decide which "before" figures you compare with, for example past PR history.
7. **Run features. Then look at the measures together.** Compare like with like: mode, size and skipped stages.
8. **Widen step by step.** Add teams once the pilot team runs features without help.

### What to measure

The pilot is judged on four measures: lead time, fewer late requirement defects, accepted output, and adoption and satisfaction. The tool records lead time and accepted output. It also counts questions, findings and rework after each PR opened, which help you judge late requirement defects.

```powershell
aisdlc report --measures --export measures-order-status.json
```

| Measure | Where it comes from |
|---|---|
| Lead time | Split into agent work, the hand PR steps, waiting for review and merge, and the rest |
| Accepted output | Each PR's outcome (`as-is`, `minor`, `major`, `abandoned`) and every commit after it opened, split into agent and human |
| Counts | Questions by answerer, findings, attempts, failed attempts, escalations, overrides, revisions, review rounds, hand tasks |
| Mode | The mode, the skipped stages and the contract-test mode, so you compare like with like |
| Cost | The **Usage** page: AI credits per stage and per feature |

Ask each developer to record the PR outcome with `aisdlc pr merged NUMBER --outcome ...` at merge. Without it, accepted output stays empty.

For adoption and satisfaction, ask the team directly after each feature, for example with a short survey.

### Settings a team can change

Set these in the team kit's `team.yaml`. A repo can override them in `.aisdlc/config.yaml`.

| Key | Default | What it changes |
|---|---|---|
| `checks.<stage>.blocking` | `false` | Makes a stage's exit check refuse an override |
| `checks.coverage.blocking` | `false` | Makes contract coverage gaps block stage 8 |
| `plan.phase.maxTasks` | 8 | Phase size above which `check plan` warns |
| `grill.maxRounds` | 3 | Grilling rounds |
| `review.maxRounds` | 3 | Review rounds per phase |
| `review.plan` | `on` | `off`: no plan review in stage 6. `on`: a reviewer reads the plan once and the planner answers once; it warns and never blocks. Never in quick mode |
| `review.code` | `on` | `off`: stage 9 runs no reviewer, and each phase is recorded as not reviewed |
| `agents.plan-review` | `aisdlc:reviewer` | The agent that reads the plan in the plan review |
| `branches.prefix`, `branches.base` | `aisdlc`, `main` | Branch names and the base branch |
| `agents.<stage>` | the platform agents | Points a stage at your team's own agent |
| `approvals.repoReads` | `allow` | `ask` lets every file read ask in the UI. A team or a repo can only set `ask` |
| `approvals.askFirst` | `.env`, keys, keystores and the like | Adds files whose reads always ask in the UI |
| `network.docsGroups` | `[core]` | Turns on more groups of documentation sites |
| `deps.internalGroups` | `[]` | The Maven groups of your own libraries, such as `["com.acme."]`. See below |
| `deps.maxDepth`, `deps.maxArtifacts` | 4, 40 | How far from the service the map of your libraries goes, and how many it holds |
| `project.libraries` | `[]` | The API library repos an application keeps its API code in, such as `[api-servicing]`; `none` for one tier. Empty: the grilling asks (section 8) |
| `project.layout` | `auto` | `library` or `application`, where the code cannot say it: set `library` in a new, empty library repo |
| `conflicts.help` | `on` | `off`: restack and sync undo a conflict at once, and no agent helps |
| `conflicts.idleRuns` | 2 | Resolver runs at one stop that leave markers and ask nothing, before the tool stops |

The platform team sets the rest, such as `contract.tests` (`on`, `report` or `off`), the models and the documentation allow list.

### The map of your own libraries

Agents do not know your company's own libraries. Name their Maven groups in `deps.internalGroups`. The tool then lists the ones your service uses, with their sources or their public methods. The technical questions and the plan can build on them. The workflow builds this map by itself. Without the setting there is no map.

```powershell
aisdlc deps map
aisdlc deps show
aisdlc deps find OrderClient
```

`map` builds it again, for example after you changed the settings. `show` prints it, with what could not be found. `find` searches the libraries for a text or a class name and prints single lines.

**Reading a library needs no clone, and no knowledge base of its own** (D-091). The tool reads each library through Maven at the exact version your service uses, and keeps the sources in a cache in aisdlc's own folder (`cache\deps`, by group, artifact and version), shared by all your repos. A released version never changes, so what the agents read cannot be out of date, and the map is built again when the service's POM changes. The tool keeps no summary or graph of your libraries. A clone is needed only when a library itself must change (section 8).

### How to give feedback

Collect feedback in one place your team agrees on. Ask for these with each report:
- what the developer expected, and what happened;
- the exact message, and the stage;
- the output of `aisdlc doctor`, and the probe's `results.md`;
- the feature's measures export and its audit reports.

Check that no secret, customer data or personal data is in what you share.

## 12. For BAs and API designers

You may receive a file named like `questions-order-status.md` from a developer. It holds questions about a design that only you can answer. This page shows how to answer them.

**What each question holds:**
- `Question:` the question, in plain words;
- `Why it matters:` what goes wrong without an answer;
- `Recommended answer:` what the developer builds on if you do not reply;
- `Who should answer:` `ba` or `api-designer`.

**How to answer:**
1. Write your answer after `Answer:`. You may use more than one line.
2. Write your name after `Answered by:`.
3. If you agree with the recommended answer, say so in your own words.
4. Do not change the headings or the IDs, such as `### GQ-012`.
5. Leave a question blank if you cannot answer it yet. It stays open.
6. Send the file back to the developer.

```text
### GQ-012: Must an order ID over 12 characters be refused?
Question: Must an order ID over 12 characters be refused with 400?
Why it matters: The contract has no 400 response, so clients cannot rely on one.
Recommended answer: Yes; add a 400 response to the contract.
Who should answer: api-designer
Answer: Yes. Return 400 with a problem details body. I will add it to the contract.
Answered by: YOUR NAME
```

**What happens next:**
- The developer imports the file. Your answer is recorded word for word, with your name.
- An answer without a name is not recorded. The developer sees it as skipped.
- The developer does not wait for you. Unanswered questions are built on their recommended answer, as an assumption. Each PR lists those assumptions.
- If your answer differs from the assumption, the plan gets a follow-up task. The developer sees which tasks and PRs the change touches.

**For API designers: contract deviations.** When the design and the contract differ, the answer picks a side.
- **The contract is right:** the code follows the contract. The design gets a correction note for its owner.
- **The design is right:** the code follows the design. A small patch on the contract builds the "effective contract", and the tests check the code against it. Please update the contract in your own time.
- When you publish a new contract, the developer pins it again. Patches your new version already includes drop out. A patch that no longer applies becomes a new finding.

Each PR description lists every deviation, with its side and its owner. That list is your to-do list for the contract.

## 13. For kit authors

A **team kit** holds your team's defaults, instructions, templates and plugin. It is a git repo in ADO, installed by `aisdlc setup` and moved on by `aisdlc update`.

### Layout

```text
team.yaml        settings for your team (section 11)
instructions/    *.instructions.md, inlined into every agent's brief after the platform's
templates/       files that replace platform templates of the same name
plugin/          plugin.json, skills/ and agents/ with your team's own names
```

### Rules for a kit

- **Use your own names.** A kit may not reuse a platform skill or agent name. To change an agent, add your own and point the stage at it, for example `agents.build: team-x:builder`.
- **Agents** need front matter with `name`, `description`, `model`, `include-custom-instructions: true` and an explicit `tools` list.
  - The description must say "Works only from an aisdlc brief".
  - The `tools` list must not hold `*` or a web tool.
- **Skills** need `disable-model-invocation: true`, so they run only when typed.
- **No hooks and no MCP servers.** A kit cannot bring its own hooks.
- **Size budgets.** A skill has at most 60 lines and an agent at most 250 by default. A `lint-budget.json` in the kit can set a limit for each file.
- **Platform-only settings** in `team.yaml`, such as `contract.tests`, are ignored with a warning.

### Check a kit

```powershell
aisdlc lint-kit C:\src\team-kit --team
```

It exits 0 when the kit is clean and 1 when it is not. Each failure has a code:

| Code | Rule |
|---|---|
| `plugin-json` | `plugin.json` is missing, invalid, or has a bad `name` |
| `frontmatter` | A skill or agent lacks front matter, `name` or `description` |
| `name-mismatch`, `duplicate-name` | A name differs from its file or folder, or is used twice |
| `agent-model`, `agent-instructions` | An agent lacks `model`, or `include-custom-instructions: true` |
| `agent-web-tool` | An agent's `tools` lists a web tool or `*`, or is missing |
| `agent-not-brief-limited` | An agent's description lacks "Works only from an aisdlc brief" |
| `skill-model-invocable` | A skill lacks `disable-model-invocation: true` |
| `missing-file` | A relative link points to a file that does not exist |
| `body-budget` | A file is longer than its budget |
| `plugin-hooks`, `plugin-content` | The plugin holds hooks, MCP servers, or a file type it may not hold |
| `platform-name-reuse` | A skill or agent uses a platform name |
| `team-yaml` | `team.yaml` does not parse |
| `writing` | An instruction file scores below 80% on the writing rules |

`--update-budget` lowers the budget entries to the current file sizes. It never raises one.

### The plain-English rule

Every Markdown file under `skills/`, `agents/` and the kit's `instructions/` must pass the writing rules for at least 80% of its sentences. Check your files:

```powershell
aisdlc lint-writing C:\src\team-kit\instructions C:\src\team-kit\plugin
```

It lists each failing sentence with its line and its rule. It exits 1 when a file scores below the minimum.

| Rule | A sentence fails when |
|---|---|
| `long-instruction` | An instruction has more than 20 words |
| `long-sentence` | Any other sentence has more than 25 words |
| `passive` | An instruction's main clause is passive |
| `two-instructions` | "and" or "then" joins a second action |
| `long-paragraph` | It is the 7th sentence of a paragraph, or later |
| `avoid-word` | It uses a word with a plainer form, such as "utilize" or "in order to" |

Front matter, code blocks, tables and headings are not scored.

### Release a kit

Tag each release with a semantic version, such as `v1.2.0`. `setup` and `update` take the newest tag.
- `setup` stops when the kit fails `lint-kit`.
- `update` keeps a developer on the old tag when the new one fails, with a warning.

Run `aisdlc lint-kit --team` on your kit before you tag it.

### Write a microskill

A **microskill** holds your team's knowledge of one thing: how to use one system, or how to handle one engineering concern. "How to use S3" is a microskill. "AWS" is too big for one. Keep each microskill small enough to read whole.

The tool gives each agent only the sections its job needs, and only for the tasks that need them. No normal Copilot session sees your microskills.

**Instruction or microskill?** Ask whether the rule holds for every class you write.
- If it does, put it in an instruction file. Every brief carries it, so keep it short.
- If it does not, write a microskill. Only the tasks that need it load it.

**Two kinds:**

| Kind | Covers | Usually matched by |
|---|---|---|
| `integration` | One system: the library to use, its configuration, sign-in, errors and test double | Its name in the inputs, or its artifact in the POM |
| `practice` | One engineering concern across systems, such as endpoint security or parallel calls | The work: the operations a task names, the files it touches, the code in its diff. Where no fact shows it, the planner's judgement |

**Where knowledge lives.** Put your microskills in a `knowledge/` folder at the root of your team kit, beside `plugin/`:

```text
team.yaml
plugin/
knowledge/
  integration-carrier-gateway/
    SKILL.md
    client-example.md
  security-endpoint-auth/
    SKILL.md
```

- Never put `knowledge/` inside `plugin/`. Setup registers `plugin/` with the Copilot CLI, so a microskill there would reach every normal session.
- Knowledge that several teams share can live in a repo of its own, with a `knowledge/` folder at its root and no `plugin/`. Your team kit lists such repos in `knowledge.sources`, each with a name and a git URL in your ADO organisation. `setup` clones each one, and `update` moves each one to its newest release tag.
- An ID is unique across all sources. A skill never takes over another source's skill by using the same ID. To replace one, write your own under a new ID, and map the old ID to it in `knowledge.replace`.

**IDs and folders.** An ID has two parts, a domain and a topic, joined by a dot: `security.endpoint-auth`.
- Each part takes lower-case letters and digits, with single hyphens between words.
- The folder and the `name` are the ID with a hyphen in place of the dot: `knowledge/security-endpoint-auth/`.
- Plans, reviews and reports cite a skill by its ID, and a rule by its ID and number: `security.endpoint-auth M2`.

**Start from a sample.** The platform zip holds the microskill template in `templates/microskill/SKILL.md`. It also holds five samples in `samples/team-kit/knowledge/`. The samples fit the sample Order Status API design, and each shows one way a skill is matched:

| Sample | Kind | Shows |
|---|---|---|
| `integration.carrier-gateway` | integration | A match by name, and `requires` |
| `security.token-service` | integration | Questions for the griller; a match by artifact |
| `resilience.timeouts` | practice | Questions for the griller; a match by code |
| `security.endpoint-auth` | practice | A match by operations, files and code |
| `concurrency.parallel-calls` | practice | No rule: the planner adds it by judgement |

To make your own:
1. Copy a sample folder, or the template, into your kit's `knowledge/` folder.
2. Rename the folder. Change `name` and `aisdlc-id` to match it.
3. Replace each `[TEAM: ...]` gap with your team's facts: addresses, approved libraries and their versions.
4. Remove `aisdlc-sample` and the sample note.
5. Check the kit with `lint-kit` (below).

Until your kit holds its first microskills, the agents get no team knowledge. Start with the three to five systems and concerns that your features meet most.

**The file.** A microskill is one `SKILL.md`, in the open Agent Skills format. Its front matter holds the name, a one-line description and the metadata:

```yaml
---
name: security-endpoint-auth
description: Secure the HTTP endpoints of a Spring Boot API with JWT bearer tokens and scopes.
metadata:
  aisdlc-id: security.endpoint-auth
  aisdlc-kind: practice
  aisdlc-aliases: "endpoint security, resource server, jwt validation, scope check"
  aisdlc-when-operations: "any"
  aisdlc-when-files: "**/*Controller.java"
  aisdlc-when-code: "@RestController, @RequestMapping, SecurityFilterChain, @PreAuthorize"
  aisdlc-owner: "tech-lead"
---
```

| Key | Meaning |
|---|---|
| `aisdlc-id` | The ID |
| `aisdlc-kind` | `integration` or `practice` |
| `aisdlc-aliases` | The names the inputs use for the system or the concern, comma-separated |
| `aisdlc-artifacts` | Maven artifacts that show the system is in use: `group:artifact`, or `group:artifact:major` for the major version the skill was written for |
| `aisdlc-requires` | The IDs of the skills this one rests on, comma-separated |
| `aisdlc-when-operations` | Practice skills: `any` matches a task that names contract operations |
| `aisdlc-when-files` | Practice skills: file globs, such as `**/*Controller.java` |
| `aisdlc-when-code` | Practice skills: code tokens, such as `@RestController` |
| `aisdlc-owner` | The team or the role that keeps the skill |
| `aisdlc-sample` | `"true"` on the platform's samples only |

Each value is a string. Quote a value that holds a comma, a colon, a star or an `@`.

**The sections.** Write them in this order. Each one has its own reader:

| Section | Holds | Read by | Cap |
|---|---|---|---|
| `## Use when` | When a task needs the skill | The planner, and `knowledge find` | 3 lines |
| `## Questions` | What a design must settle when the skill applies | The griller | 8 questions |
| `## Must` | The standard: rules `M1.`, `M2.` and so on, one per line, each one checkable | The builder and the reviewer | 12 rules |
| `## How` | The approach, kept short: the library, the configuration, the pattern | The builder | None |
| `## Check` | One line per rule, starting `M1:` and so on: how to confirm it | The reviewer | None |
| `## References` | The example files in the skill's folder, or "None." | An agent, when it needs one | None |

The whole `SKILL.md` has at most 100 lines. Put long examples in reference files. They have no cap, because an agent reads one only when it needs it, with `aisdlc knowledge show ID --ref FILE`.
- A reference file is `md`, `txt`, `json`, `yaml`, `yml` or `csv`. Write a code sample as a `.md` file.
- A microskill holds no scripts, no hooks and no MCP servers.

**How the tool picks the skills for a task.** You do not list skills by hand. Four layers each catch what the layer before can miss:
1. **Rules, run by the tool.** It puts each match into the briefs itself, so no agent can miss one.
   - A name or alias in the inputs, or in the technical requirements, matches as a whole word or phrase, case ignored. So `carrier gateway` matches "the Carrier Gateway", and an alias never matches part of a word.
   - An artifact in the service's POM matches `aisdlc-artifacts`.
   - For each task of the plan, `aisdlc-when-operations: "any"` matches a task that names contract operations. `aisdlc-when-files` matches the plain paths that a task lists.
   - `requires` adds the skills that each match rests on, through the whole chain.
2. **The planner's judgement.** The planner adds what no rule sees to a task's `Uses`, with a reason. It cannot remove a rule match.
3. **The builder's lookups.** The builder can run `aisdlc knowledge find` and `aisdlc knowledge show`. The tool logs each read.
4. **A check afterwards.** At hand-back, the tool tests `aisdlc-when-files` and `aisdlc-when-code` against the task's real diff. A skill that matches there, but was not in the task's brief, is a knowledge gap. The reviewer still checks its `Must` rules. A gap only warns.

Only the developer can remove a match, with `aisdlc knowledge waive ID --reason TEXT`.

Choose aliases with care. An alias that is one everyday word, such as `token` or `bucket`, matches designs that have nothing to do with the skill. Lint warns about it.

**Check your microskills.** `lint-kit` checks the kit's `knowledge/` folder with the rest of the kit:

```powershell
aisdlc lint-kit C:\src\team-kit --team
```

Its knowledge rules fall into three groups:

| Group | Codes | At `setup` and `update` |
|---|---|---|
| Safety | `knowledge-file-type`, `knowledge-script` | A team kit: `setup` stops, and `update` keeps the old tag. A shared source: left out whole, with a warning |
| Structure | `knowledge-section`, `knowledge-id`, `knowledge-duplicate`, `knowledge-requires`, `knowledge-cycle`, `knowledge-must-check` | The skill, and each skill that requires it, is left out, with a warning |
| Quality | `knowledge-size`, `knowledge-alias`, `writing` | A warning only. The skill is still used |

Run the strict form in your kit's pipeline. Every finding then fails the build, so a bad microskill stops at its pull request, not at a developer's setup:

```powershell
aisdlc lint-kit C:\src\team-kit --team --strict
```

A shared knowledge repo runs the same check on its own folder, with `--strict`.

Microskills are instructions to a model, so the plain-English rule applies to them too:

```powershell
aisdlc lint-writing C:\src\team-kit\knowledge
```

After `update` takes your release, see a skill as the agents get it:

```powershell
aisdlc knowledge list
aisdlc knowledge show security.endpoint-auth
aisdlc knowledge show security.endpoint-auth --section must
aisdlc knowledge find endpoint security
```

**Release.** Tag the kit as for any other change. `update` names the open features that use a skill your release changed. Their next briefs carry the new text.

## 14. FAQ and glossary

### FAQ

**Can I use normal Copilot in the same repo?** Yes, between runs. The guards act only while an aisdlc run is open. Commit or stash your own changes before the next agent step.

**Does the main Copilot session change during a run?** Yes. While a run is open, the guards limit the main session too, because it drives the run.

**Can I switch between the terminal and the UI?** Yes. Both read the same state. Only one of them can hold a step at a time.

**Do I commit the agents' work myself?** No. The tool commits each task after a green precheck, with the AI trailers. You commit only your own work.

**Can I edit `plan.md` or `clarifications.md`?** Before they lock, yes, through review comments. After they lock, ask for a revision or a late answer. A hand edit stops the workflow until you revert it or accept it.

**Does my service depend on aisdlc afterwards?** No. The contract-test files are generated into the service. Each says "The service does not depend on aisdlc." The tests keep working in the pipeline.

**What if my team has no contract tests?** The first task of phase 1 adds the setup. Your platform team can also set contract tests to `report` mode, where violations are listed but never fail the build, or to `off`. If your service already has the setup, run `aisdlc contract setup` after such a change and commit the file.

**Can agents read library documentation?** Yes, through the tool. `aisdlc docs api` reads sources or Javadoc from the Maven mirror. `aisdlc docs web` fetches pages from the allow list only. Every fetch is logged.

**Can agents clone, fetch or pull?** No. The tool does it for them: `aisdlc clone`, `aisdlc sync` and `aisdlc restack`, inside your repo's own Azure DevOps project. You start or confirm each one.

**Do I have to clone a library so that agents can read it?** No. They read it at the version your service uses, through the map of your own libraries (section 11). Clone a library only when it must change.

**My C: drive is nearly full. What can I move?** aisdlc's own folder (`setup --user-home`), the clones of other repos (`setup --clone-dir`), Maven's local repository and a build's temporary files. `aisdlc doctor` shows each with the room left (section 3).

**Which model runs each agent?** The agent file names it, from the platform's tiers (section 2).

**Is Copilot telemetry turned off?** The CLI's own client telemetry stays on. The UI turns off SDK session telemetry for the CLI it starts.

**Where do I see what an agent is doing right now?** Run `aisdlc watch` in a second terminal, or open **The whole run** in the UI.

**How do I see the tool's version?** Run `aisdlc --version`.

### Glossary

| Term | Meaning |
|---|---|
| Assumption | A recommended answer you accepted while the real answer is awaited |
| Attempt | One agent run on a task or a fix. A red precheck after it counts as a failed attempt. |
| Audit trail | Everything that happened on a feature, in order, with the proof. A tab in the UI; it exports to a Markdown file. |
| Audit report | `reports/<branch>.md`, committed with each PR |
| Brief | The file the tool writes for an agent: the work, its inputs and its rules |
| Clarifications record | `clarifications.md`: the working spec the build follows |
| Conflict | Two branches changed the same lines. A restack or sync pauses there, and the resolver agent helps |
| Deviation | A difference between the design and the contract, with an owner and a side |
| Driver run | From the first agent or ask step to the next human step, stop or done. The guards act during it. |
| Effective contract | The pinned contract with the accepted deviation patches applied. The contract tests use it. |
| Escalation | Handing a task to the stronger builder after two failed attempts |
| Exit check | The check that runs when you leave a stage. It warns by default. |
| Finding | A difference the contract check found (`F-001`), or a reviewer's proven problem (`RF-001`) |
| Guard | A rule that refuses unsafe agent actions during a run |
| Human-only command | A command only you may run (section 2) |
| Input | What the agents read: the design, other documents, pages on the allow list, and your notes |
| Late answer | An answer recorded after stage 5 |
| Lease | How long a step stays held by one front end (`steps.leaseMinutes`, 240 by default) |
| Linked feature | A feature in another repo that belongs to yours, such as the work in an API library |
| Lock | A document that only a run with a recorded reason may change |
| Note | Your own direction in your own words (`DN-001`). It ranks like an answer. |
| One tier, two tier | One tier: the API's code is in the application's repo. Two tier: it is in an API library repo the application depends on |
| Override | Going on past a failing exit check, with a recorded reason |
| Phase | A group of tasks that becomes one PR, on its own stacked branch |
| Precheck | The full Maven build the tool runs and records after each attempt. The UI calls it the full check. |
| Restack | Rebasing the phases above a changed phase, then pushing them with a lease |
| Retarget | Changing a PR's target branch in ADO after the PR below merged |
| Retro | Stage 12: suggestions for the team's knowledge, from what this feature showed |
| Revise run | A planner run that changes a locked plan for a recorded reason |
| Scratch files | Build logs and other leftovers the tool no longer needs. `aisdlc cleanup` removes them |
| Snapshot | An unreleased build of a library in your local Maven repository, for the application to build against |
| Stale | A question or finding whose design chunk changed in a new ingest |
| Step | One unit of work the tool hands out: agent, ask, human, stop or done |
| Sync | Bringing the latest base branch into the feature's branches (`aisdlc sync`) |
| Team kit | Your team's settings, instructions, templates and plugin, in an ADO repo |
| Token | A one-time code that only the front end that asked for a step holds. Agents never see it. |
| Trailer | The `AI-...` lines at the end of an AI-assisted commit message |
