# Design change proposal: technical requirements, enterprise knowledge and internal dependencies

Date: 2026-12-14. Status: **approved by the user on 2026-12-14, and folded into `design.md` (sections 14 and 15) and `decisions.md` (D-070 to D-078).** `design.md` holds the design from now on. This file is kept as the record of the proposal and is not updated further.

Reviewed on 2026-12-14 against `design.md`, `decisions.md` and the built code. Section 12 lists what the review changed, with an ID for each change (T-1...). A second review the same day checked the result against the code, and its corrections are T-25 to T-31 and T-34, at the end of section 12. The user then answered every open choice, and section 11 records the answers.

It answers the user's review points of 2026-12-14:
1. Beyond the design document there can be other documents, URLs and the developer's own direction. One example: "this function becomes a utility project, with its own naming convention, in a separate repo". Added in review: "the input could be other work documents, or md files, not just URLs" (DD-26).
2. Enterprise knowledge skills must be used. One example: a skill that says which library to use to connect to a provider system.
3. A skill that clones repos recursively, following the internal groupId prefix from the parent POM.
4. "There will be functional requirements and technical requirements, which both need to be grilled out."
5. All of it with context management in mind.
6. No knowledge base exists yet, so its design is needed too. Its skills cover each provider system and integration (S3, AMQ, the token service) and engineering practice (parallel processing, exception handling, securing API endpoints). Knowledge must not fill every session, so it is disclosed gradually, and its standards must not be missed.
7. A knowledge gap only warns: "if it keeps blocking, people might not use it." The team owns the knowledge. A retro stage lets a model audit the microskills and suggest where one is out of date or a better option exists, perhaps during grilling too (DD-32).
8. "All decisions based on the quick option first" (section 10).

## 1. The change in one picture

Today the workflow has one input, the Word design. The griller grills it against the contract, and the clarifications record holds functional requirements only (FR-01...). Point 4 adds a second track:

```text
Functional sources                      Technical sources
  design (.docx)                          developer notes (DN-001...)       point 1
  extra documents marked functional       extra documents marked technical  point 1
            (a document of kind `both`, the default, feeds both sides)
                                          the knowledge base (microskills)  points 2, 6
                                          internal dependency map           point 3
            \                                   /
             griller: a functional run, then a technical run (fresh contexts)
                                  │
       clarifications.md: FR-xx and TR-xx, each traced to its source;
                          the knowledge applied, with the kit commit
                                  │
       plan.md: every FR and TR covered or waived; each task names the microskills it uses
                                  │
       builder: only its task's microskills     reviewer: checks their rules
                                  │
       retro: audits the microskills against what happened; suggests changes to the team
```

What does not change: the step engine, tokens and leases, guards, the hard limits, the branch stack, precheck, and the human-only commands. Each new source follows the existing pattern. The jar gathers and selects, agents write files, and the jar checks them.

**A feature with no new input runs as it does today** (T-20). With no notes, no extra documents, no microskill in any knowledge source and no `deps.internalGroups`, there is no technical run, no `Uses`, no dependency map and no retro run. The existing evals and their figures (D-063) are then unchanged. A pilot team's real kit starts with an empty `knowledge/` folder, so this is the state the pilot begins in.

One step is new for every feature in `full` or `understand` mode: the developer says when the inputs are complete (`aisdlc input done`, DD-26, T-28).

## 2. DD-26. Inputs beyond the design document (point 1)

**Extra documents.** `aisdlc input add <file|folder>... [--kind functional|technical|both] [--name <n>]`.

Files are the main kind of extra input, and URLs are the narrow case below (the user, in review, 2026-12-14: "the input could be other work documents, or md files, not just URLs"; T-23). A feature takes any number of them, beside the design or without one.

| Input | First cut | How |
|---|---|---|
| Word documents (`.docx`): a solution design, an interface agreement, meeting notes, a security standard | Yes | Today's ingest, once for each document |
| Markdown files (`.md`), from anywhere on the machine or already in the repo: an ADR, a README, a runbook | Yes | Split at the headings, as the design's chunks are |
| Text (`.txt`), and `.html` saved from a browser | Yes | Text as one chunk, or split at blank-line breaks when long; HTML through the reader `docs web` already has |
| Spreadsheets (`.xlsx`): a field mapping, a code list, an error catalogue | Yes | Apache POI, which ingest already uses. Each sheet becomes a chunk with one table, its rows keyed by the first column (DD-12) |
| Slides (`.pptx`) | Yes | Apache POI. Each slide becomes a chunk: its title, text and notes. Pictures are listed for a human description, as in a Word document |
| PDF | If pilot users need it | Apache PDFBox (Java, Apache 2.0) |
| The old binary formats (`.doc`, `.xls`, `.ppt`), and anything else | No | Refused, with "save it as `.docx`, `.xlsx`, `.pptx`, `.md` or `.txt` and add it again" |

- **The design stays what it is today** (T-33). A feature has at most one design: the Word design, added with `aisdlc ingest <docx>` as now. Only the design keeps unprefixed chunk IDs, and only its mapping table is compared at stage 3. Every other document is added with `input add`.
- **Several at once.** The command takes several files, or a folder, and makes one source for each file.
  - **A folder** gives its top-level files only, not its subfolders. A file of a format that is not accepted is skipped, not a reason to refuse the rest. The command ends with two lists: what it added, and what it skipped and why.
  - **Names.** Each source is named after its file. Two files that would get the same name get a number added. `--name` is for a single file.
  - `--kind` applies to every file of the one command.
  - **A path pasted with quotes** is accepted, in the command and in the UI. Explorer's "Copy as path" gives a quoted path.
- **Taking an input back** (T-33). `aisdlc input remove <name>` removes a source added by mistake, which a folder or a mistyped path makes likely. Once grilling has started, anything traced to its chunks is marked stale, as re-ingest does for a chunk that is gone (DD-12). It is the developer's command, like `input add`.
- **`--kind` says which griller run reads the document** (DD-27). The default is `both`, because a real work document usually mixes the two: its index goes to both runs, and each run reads the chunks its track needs. `functional` or `technical` narrows it to one run.
- **A file already in the repo** is copied like any other, with its path and hash kept as the origin. So the feature's record does not move when someone edits the file later. `status` shows "changed since it was added", and the developer adds it again to bring the change in.
- Each document becomes its own source, `docs/aisdlc/<feature>/inputs/<name>/`, with chunks and a manifest like the design's. It gets stable IDs and re-ingest (DD-12).
- **Chunk IDs** (T-7). An extra source's chunk IDs carry the source name: `<name>/<slug>`. The design's own chunk IDs stay exactly as they are today, with no prefix, because the eval answer keys and every existing feature cite them.
- Documents stay evidence, never instructions (the untrusted-input rule).
- **A document added or changed after stage 5** follows the re-ingest path (DD-12): the griller's next short run covers only the new or changed chunks.

**URLs.** A URL is the exception, for a page the developer has not saved as a file. The egress limit holds (D-015), so a URL is accepted in three cases only:

| URL | What happens |
|---|---|
| On the documentation allow list (DD-21) | The jar fetches it through `docs web` and ingests the text as a source. The source is the copy taken at that moment, kept with its fetch date and hash. A later change to the page reaches the feature only when the developer adds the URL again (re-ingest, DD-12) |
| An ADO wiki page or work item (`dev.azure.com`, which is allowed) | After the pilot, through the ADO adapter. While the adapter is a stub, the developer exports the page and adds the file |
| Anything else: Confluence, SharePoint, a vendor portal | Refused. The jar tells the developer to save the page (Word export, or save as HTML or PDF) and add the file. The URL is kept as the source's origin |

**Developer notes.** The developer's own direction, in `docs/aisdlc/<feature>/notes.md`.
- Each note gets an ID (DN-001...). It is added with `aisdlc note add --from <file>`, because a shell can change text on a command line (D-061). The UI has a notes box.
- A note is the developer's own word, so it ranks like a developer's answer (DD-5). It is direction, not evidence.
- **Only the developer's words become a note** (T-6). A note carries that rank, so no agent may write one.
  - `notes.md` and everything under `inputs/` are written only by the jar. `guard-files` denies agent edits to them, although they sit in the feature folder, and `check state` detects a change made outside the jar, as it does for the other files the jar owns.
  - `note add` and `input add` are not among the agents' own commands, so `guard-shell` already refuses them during an agent step. The main session runs `note add` only to pass on the developer's words, and the jar records the source as "developer, in chat", as it does for answers (DD-5).
- The griller never drops a note silently. A note that is incomplete, or that conflicts with the design or with the knowledge base, becomes a question to the developer.
- **A note is never edited or deleted,** because it is part of the record. A wrong one is withdrawn with `aisdlc note withdraw <DN-id> --reason <text>`, and a new note replaces it. Anything traced to a withdrawn note is marked stale (T-33).
- A note can arrive at any time. After stage 5 it is a late input, and the late-answer path handles it: a short griller run, then a revise run if the plan must change (DD-11, DD-20).

**Stage 1 becomes "Gather inputs".** It covers the design, the extra documents, the notes, and the dependency map (DD-29). The `/aisdlc:ingest` skill keeps its name. The design document is no longer required: a feature can start from notes and documents only, without `state skip`. Quick mode takes its one-line description plus any notes and documents.

**When stage 1 ends** (T-28). Today it ends as soon as the design has been read in. With several inputs, that rule would move on to grilling right after the first `input add`. Every document added after that would be a late input, and each would cost extra griller runs. So stage 1 ends when the developer says the inputs are complete:
- Until then, `step` answers `human`. The answer lists the inputs added so far, and names the commands that add another (`aisdlc ingest`, `aisdlc input add`, `aisdlc note add`) and the one that ends the stage, `aisdlc input done`.
- `aisdlc input done` is the developer's command, like `ingest` and `input add`. It is not among the agents' own commands, so `guard-shell` refuses it during an agent step. In the UI it is the **Inputs complete** button.
- **In the CLI, the `/aisdlc:ingest` skill is the stage 1 skill** (T-34). Today it only asks for a `.docx` path, and the driver rules tell the main session to end its turn on a `human` answer and not to run the command. So the skill grows:
  - it takes the design's path, other files or a folder, and notes. A note is written to a file first, as answers are (D-061), and then added with `note add --from`;
  - it runs `aisdlc input done` only when the developer says the inputs are complete, never on its own judgement;
  - the driver rules get a stage 1 action, `gather-inputs`, that points the developer to this skill.
- The dependency map (DD-29) is built right after `input done`, as stage 1's last step. So nobody waits for Maven before they can add an input.
- It needs at least one source: a design, a document or a note. With none, it refuses with "add an input first".
- An input added afterwards is still accepted. During grilling, the next round covers it. After stage 5 it takes the late path.
- Quick mode has no stage 1, so nothing waits there. Its plan uses the notes and documents added by then. One added after the plan is a late input, and costs a revise run. So in quick mode the developer adds them right after `start`, before the first `next`.

**Without a design document** (T-7), the stages that read it adapt, and each records why:
- Stage 3 has no mapping table to compare, so it ends as `done` with "no design mapping table", and raises no findings. Stage 2 still pins the contract when the service has one.
- The functional run happens only when a functional source exists: the design, or a document of kind `functional` or `both`. FRs are then traced to that document's chunks. With notes alone, the requirement list holds TRs only.
- A feature needs at least one source, which `input done` checks (above).

## 3. DD-27. Two requirement tracks, both grilled (point 4)

**The clarifications record** keeps `## Requirements` (FR-xx, traced to the design's IDs) and adds `## Technical requirements`. Each TR-xx holds:
- the statement;
- its source: a note, an input chunk, a microskill or a dependency;
- its status: agreed, assumption or open;
- who can answer it;
- the repo it belongs to, only when that is not this one (DD-30).

**Two griller runs, each only while its track has work** (T-5).
- The functional run is today's run, unchanged, so the existing evals still hold.
- The technical run follows it in a fresh context. It reads the functional run's questions, so it does not ask them again.
- Each brief stays smaller than one combined brief would be. The technical run still gets the design's chunk index, so it can check a note against the design.
- **Technical sources** are notes, documents of kind `technical` or `both`, and the microskills the rules match for the feature (section 4.4). With none of these, there is no technical run.
- **Each question carries its track,** `functional` or `technical`, in `questions.json`. In a later round the jar runs a track only when that track has a newly answered question, an open blocking question, or a new or changed source. So a round that is waiting only on the BA costs one griller run, not two. Griller runs are on the strong model tier, and credits are short (Q-047).
- **In quick mode** there is no technical run unless the developer added a note, or a document of kind `technical` or `both`. The knowledge still reaches the plan, the build and the review through the layers of section 4.4, which cost no model call.

**What the technical run grills:**
1. **Each note:** is it complete enough to build? For the utility library: groupId, artifactId, the naming convention, the parent POM, the repo's owner, and how the service gets the artifact before it is released.
2. **The questions of each matched microskill** (section 4.5). Examples: the partial-failure rule for parallel calls, the token-caching rule for the token service, the dead-letter rule for AMQ.
3. **Microskills against the design.** For example, the design calls Provider X directly with `RestClient`, but `integration.provider-x` says to use `providerx-client`. The skill is the enterprise standard and the design is the spec, so a human decides.
4. **Notes against microskills.** For example, a note's library name breaks the naming convention.
5. **Technical requirements against the dependency map.** Is the library a microskill names already a dependency? Which version does the parent POM manage? Does it fit Java 25 and Spring Boot 4?

The griller does not invent work. It asks about a non-functional point only when a source raises it.

**A microskill's question is a prompt for the griller, not a question to pass on as it stands** (T-5). Five matched skills can carry forty questions between them, and most features settle most of them already.
- The griller asks one only when the inputs leave it open, and words it for this feature.
- When the inputs already answer it, the answer becomes a TR with status agreed, traced to the chunk or note that gives it. No question is asked.
- When it does not apply to this feature, the griller drops it.

**A new answerer, `tech-lead`,** for technical questions. Today the answerers are `developer`, `ba` and `api-designer`, and the tech lead is already a pilot role (context.md).

**The checks grow to match.**
- Stage 5 exit: every note is traced to a TR, or was rejected by the developer; every microskill applied is listed.
- `check plan`: every TR is covered by a task or waived, as for FRs.

**Evals.** The sample design gets a notes file and sample microskills, with seeded technical issues and an answer key. For example, a note's library name breaks the convention, and the design's direct call contradicts a microskill. The technical run is then measured like the functional one, with these rules (T-5):
- **The two tracks are scored apart.** The functional run keeps D-063's pass mark and its past figures. The technical run gets its own recall and false-alarm marks, set after its first baseline run, as D-063's were. A microskill question asked although the inputs already answer it counts as a false alarm.
- **A sample nobody tunes on** (R-12). The second sample design gets technical seeds too, written by a fresh-context agent that never sees the griller's prompt. The griller's technical passes are tuned on the first sample only.
- **Baseline:** the same technical run with the `Questions` sections left out. The difference shows whether the knowledge helps the grilling.

## 4. DD-28. The knowledge base: microskills (points 2 and 6)

No enterprise knowledge exists yet (the user, 2026-12-14). So the framework defines the knowledge base: what a skill holds, how it is found, and how its standards are kept.

Two aims pull against each other: no session should carry knowledge it does not need, and no standard should be missed. The design meets both this way:
- code decides which knowledge **must** apply, from facts it can read;
- agents decide only which further knowledge **may** apply;
- code and the reviewer check afterwards what the work actually touched.

### 4.1 Microskills

A microskill covers one concern, and is small enough to read whole: "how to use S3", not "AWS". There are two kinds:

| Kind | Covers | Examples (the user's) | Usually matched by |
|---|---|---|---|
| `integration` | One system: the library to use, configuration, authentication, its errors, the test double | S3, AMQ, the token service, each provider system | A system name in the inputs; an artifact in the POM |
| `practice` | One engineering concern, across systems | Parallel processing, exception handling, securing API endpoints | The work: a task that names contract operations, the files it touches, the code in its diff. Where no fact shows it (concurrent calls), the planner's judgement |

- **IDs** have the form `<domain>.<topic>`: `integration.s3`, `integration.amq`, `security.token-service`, `concurrency.parallel-calls`, `errors.exception-handling`, `security.endpoint-auth`. Plans, reviews and audit reports cite skills by ID.
- **Folders** (T-8). Each skill lives in `knowledge/<name>/`, where the name is the ID with a hyphen in place of the dot: `knowledge/integration-s3/`. The Agent Skills format requires a skill's `name` to equal its folder name, and a name takes lower-case letters, digits and hyphens only, so a nested `knowledge/<domain>/<topic>/` would not be a valid skill. Lint checks that the ID, the name and the folder agree.
- **`requires`:** a skill names the skills it rests on. For example, `integration.provider-x` requires `security.token-service` and `resilience.timeouts`. The jar adds the whole chain, so choosing one skill never leaves out its base.

### 4.2 What a microskill holds

A microskill is a `SKILL.md`, in the open Agent Skills format, with fixed sections. Each section is for a different reader:

| Section | Holds | Read by |
|---|---|---|
| Front matter | name, a one-line description, the metadata below | The jar only |
| `## Use when` | One to three lines | The planner, and `find` results (the card) |
| `## Questions` | What a design must settle when this skill applies. Parallel calls: "If one of three providers fails, is the answer partial, or an error?" | The griller |
| `## Must` | The standard: numbered rules (`M1`, `M2`...), each one checkable | The builder and the reviewer |
| `## How` | The approach, short: the library, its configuration, the pattern | The builder |
| `## Check` | How to confirm each Must rule | The reviewer |
| `## References` | Paths to examples, configuration samples and code snippets in the skill's folder | Read on demand |

The metadata goes under `metadata`, as flat keys:

```yaml
---
name: integration-s3
description: Store and read objects in S3 from a Spring Boot service.
metadata:
  aisdlc-id: integration.s3
  aisdlc-kind: integration
  aisdlc-aliases: "s3, object storage, bucket, presigned url"
  aisdlc-artifacts: "software.amazon.awssdk:s3"
  aisdlc-requires: "security.secrets, resilience.timeouts"
---
```

An artifact may end with the major version the skill was written for, for example `com.acme:carrier-client:2`. The jar compares it with the version the dependency map shows, which is how it finds version drift without reading prose (DD-32, T-16).

A practice skill is matched by the work instead:

```yaml
  aisdlc-id: security.endpoint-auth
  aisdlc-kind: practice
  aisdlc-when-operations: "any"
  aisdlc-when-files: "**/*Controller.java"
  aisdlc-when-code: "@RestController, @RequestMapping, SecurityFilterChain"
```

- `aisdlc-when-operations` matches a task that names contract operations, which the plan already records (`Operations`).
- `aisdlc-when-files` is tested against the plain paths a task lists, and always against the real diff (section 4.4, layer 4).
- `aisdlc-when-code` is tested against the diff only.
- **A task's `Kind` is not used for matching** (T-2). Today it is only `code` or `contract-setup`. A finer kind, such as "endpoint", would be the planner's judgement, and a rule must rest on a fact.

**Size caps,** checked by lint: `Use when` at most 3 lines, `Questions` at most 8, `Must` at most 12 rules, and the whole `SKILL.md` at most 100 lines. References have no cap, because they are read only on demand.

### 4.3 Gradual disclosure: four levels

| Level | What | Size | Who gets it, and how |
|---|---|---|---|
| 0. Catalogue | IDs and aliases, by domain | One line per skill | No session gets it inline. The jar searches it, and an agent can run `aisdlc knowledge find <words>` |
| 1. Card | ID, description, `Use when`, `requires` | About 4 lines | The planner, for each candidate; `find` results |
| 2. Sections | `Questions` for the griller; `Must`, `How` and `Check` for the builder and the reviewer | Up to 100 lines | Inlined into the brief of the step that needs that section, and only that section |
| 3. References | Examples and samples | Any | Names only; read with `aisdlc knowledge show <id> --ref <file>` when used |

So no session holds the catalogue, each agent gets only the sections its job needs, and examples are read only when they are used.

**Every read goes through the jar** (T-9). The team kit and the other knowledge sources sit outside the service repo, under the user profile. A plain file read there may need an approval of its own in the CLI, and the jar could not log it. Through `knowledge show`, a read works the same way in the CLI and the UI, and it lands in the read log that the review and the retro use.

**`knowledge find`** is a plain word search over each skill's ID, description and aliases. It uses no model and no embeddings.

### 4.4 Who decides which knowledge a task uses

The user asked whether the agent should decide from the task. Not the builder alone. Midway through a task it chooses by judgement, so a skill it never thinks of is missed, and nobody notices. Instead, four layers each catch what the layer before can miss:

1. **Rules, run by the jar.** These matches cannot be missed, because the jar computes them itself and puts them into the brief. They do not depend on what an agent wrote. The jar matches each skill's metadata against facts it can read, at two moments, because the facts arrive at two moments (T-1):
   - **For the feature, before grilling and again before planning:**
     - system names and aliases in the inputs and, once they exist, the TRs;
     - artifacts in the POM and the dependency map (DD-29).

     The result is the feature's list, `## Knowledge applied`, each entry with the place that matched.
   - **For each task, once the plan exists** (T-3):
     - the task covers a TR whose source is a skill, so it uses that skill;
     - the task names contract operations, so it uses the skills with `aisdlc-when-operations`;
     - the task lists a plain path that a skill's `aisdlc-when-files` matches. A glob in the plan proves nothing against a glob in a skill, so layer 4 tests the real diff.
   - `requires` is followed at both moments.
   - **A name matches as a whole word or phrase,** never as part of a word, and without regard to case (T-4). Lint warns about an alias that is one everyday word, such as "bucket" or "token", because it would match designs that have nothing to do with the skill.
   - **The jar builds each brief from its own result:** the rule matches, plus the planner's `Uses`, minus the waivers. So a rule match reaches the builder and the reviewer even when the plan leaves it out, and nothing has to block for that to hold.
   - **`check plan` warns** (DD-8) about three things: a task whose `Uses` lacks one of its rule matches, a `Uses` entry with an unknown ID, and a skill in `## Knowledge applied` that no task uses and nobody waived. The last one is the knowledge-side twin of "every requirement is covered or waived".
2. **Judgement, by the planner, once per plan.** The planner sees the clarifications and the cards of the feature's matches. It may run `aisdlc knowledge find` for more. It writes each task's `Uses`, with a reason for each skill.
   - It adds what the rules cannot see. For example, "these three calls run in parallel" adds `concurrency.parallel-calls`.
   - It cannot remove a rule match: the jar adds it to the brief all the same. Only the developer can remove one, with `aisdlc knowledge waive <id> --reason <text>` (human-only, added to DD-5's list). The waiver covers the whole feature (a false name match), one task (`--task <task>`), or one rule of the skill (`--rule M2`).
   - The tech lead sees the knowledge in the plan PR, before any code exists: `plan.md` shows the planner's `Uses`, and the plan's audit report lists, for each task, every skill its brief will carry and where it came from (a rule, the planner, or `requires`).
3. **On demand, by the builder.** If the work turns up something new, the builder runs `aisdlc knowledge find` and `aisdlc knowledge show`. The jar logs each read, and the review brief lists them.
4. **Checked afterwards, by the jar and the reviewer.**
   - When the builder hands the task back, the jar matches the skills' file and code rules against the actual diff. A matching skill that the task's brief did not carry is a **knowledge gap**. It goes into the review, and into the audit report.
   - **A gap's standard is still checked** (T-10). The reviewer's brief carries the `Must` and `Check` of each gap skill, beside those of the skills used. So the builder may have missed the skill, but the review does not.
   - The reviewer checks every `Must` rule of every skill used. A breach is a finding that cites the rule, for example `security.endpoint-auth M2`.
   - **A breach is an ordinary review finding** (T-10). It follows the rules findings already have (DD-4):
     - the reviewer proves it with a test run, or with a file-and-line reference against the named rule. This extends R-26, which today names requirements and clarifications only;
     - the fix brief carries the skill's `Must` and `How`, so a builder that never saw the skill has it for the fix;
     - when the rule is wrong for this task, the developer waives it (`knowledge waive <id> --task <task> --rule M2`). The waiver closes the finding and goes to the retro. Without this, a rule that is out of date would cost fix rounds on every feature until the kit changed.
   - A gap only warns, and no setting makes it block (the user, 2026-12-14). Blocking would push people away from the tool. Gaps go to the retro instead (DD-32), where the team decides whether the skill's rules or the plan was wrong.

**New knowledge after the clarifications** (T-22). A POM change or a late document can match a skill after stage 5. The jar adds it to the briefs of the tasks it matches at once, and the next audit report lists it. No grilling round opens for it by itself: `status` shows "new knowledge since the clarifications", and the developer runs `/aisdlc:grill` again if its questions matter.

**Later, the strongest guarantee:** a skill can carry an executable check, such as an ArchUnit test, that `precheck` runs. Then code enforces the rule, not a model.

### 4.5 Knowledge feeds the grilling

The griller's technical run gets the `Questions` section of each skill the rules match for the feature (section 4.4, layer 1), with the skills they require, and nothing else from the skills. It treats each question as a prompt, and asks only what the inputs leave open (DD-27).

Example: the design names Provider X and three parallel calls. The griller gets the questions of `integration.provider-x`, `security.token-service` and `concurrency.parallel-calls`: partial failure, timeouts, token caching. Those are the technical requirements that need grilling out (point 4), and the griller reads no skill bodies to find them.

### 4.6 Instructions or microskills?

- **An instruction** applies to every task, so every brief inlines it. Keep it short.
- **A microskill** applies to some tasks, so it is loaded only for those.
- **The rule for authors:** if a rule holds for every class you write, it is an instruction; otherwise it is a microskill. The rule is for what teams add from now on. Today's platform files stay as they are in the first cut (section 7, rule 6).

### 4.7 Where the knowledge lives, and who keeps it

**The team owns it** (the user, 2026-12-14). So a team's knowledge lives in the team kit's `knowledge/` folder, and knowledge shared by several teams lives in a repo of its own (below). `setup` already clones the team kit at its latest release tag, and `lint-kit` already checks it, so the team's own knowledge needs no new repo and no new clone step. A shared source is a further clone (below).

The folder sits at the kit's root, beside `plugin/` and never inside it (T-8). Setup registers only `plugin/` with the CLI, so no microskill is ever loaded as a Copilot skill, and none of their descriptions reaches a normal session (section 4.8).

**The enterprise skill library, and several sources** (T-18, T-32). Q-041 records a parallel effort in the company to build an enterprise skill library. The user, 2026-12-14: that effort is still going on, "but if we build the team kit's knowledge folder, maybe we can get it adopted as the knowledge framework. So let's make it scalable." So the first cut reads knowledge from a list of sources, not from the team kit alone:

- **A knowledge source is a `knowledge/` folder,** at the root of a git repo. The team kit is one source. A knowledge-only repo, with no `plugin/` folder, is another. Both hold the same microskills, in the same format, under the same lint.
- **Configuration:** `knowledge.sources` lists the further repos, each with a name and a git URL. The team kit's own folder needs no entry. The list is usually set once, in the team kit's configuration, so a developer sets nothing.
  - The host must be the configured ADO organisation (D-015).
  - `setup` clones each source beside the team kit, with the developer's git sign-in, and holds it at its highest release tag. `update` moves each one to its newest tag. This is the code path the team kit already has.
  - A source that cannot be cloned is left out with a warning, and the rest are used. One that cannot be fetched stays on the tag it has.
  - **A release that fails lint** is handled as the team kit's is today: at `update`, the source stays on its old tag, with a warning. At a first `setup`, a team kit that breaks a safety rule stops setup (the user's choice, section 11). A further source that breaks one is left out whole, with a warning, and `doctor` keeps showing it. Nothing of a knowledge-only source is ever registered with the CLI, and one shared repo should not stop every team's setup.
- **A source stands alone.** A microskill is a plain Agent Skills `SKILL.md` with `aisdlc-` metadata, and it needs nothing else from this framework. `aisdlc lint-kit` checks a knowledge-only repo too, and that repo's pipeline runs `lint-kit --strict`. So the enterprise effort, or any other team, can take the format and the lint without taking the workflow.
- **IDs are unique across all sources,** and nothing is overridden by name (DD-13).
  - Two sources with the same ID, or the same folder name, is a structure failure. The order is the sources in `knowledge.sources` as listed, then the team kit. The skill from the earlier source is used, the other is left out, and `setup`, `update` and `doctor` name both in a warning. So a team kit never takes over a shared skill by giving its own the same ID.
  - A team replaces another source's skill only through configuration, with a skill under an ID of its own, for example `knowledge.replace: { errors.exception-handling: errors.exception-handling-team-x }`. The replacement is recorded, as an agent replacement is.
- **Each skill carries its source.** The catalogue, the audit report, the UI's lists and the retro's suggestions show which source a skill came from. A skill may name its owner (`aisdlc-owner`, a team or a role). So a retro suggestion says which repo its PR goes to, and who reviews it.
- **Each brief records every source's commit.** Where this proposal says "the kit commit", that is the commit of each source the brief drew from.
- **The catalogue is built once,** at `setup` and `update`, from all sources, and kept in the user profile. `knowledge find` and the rule matching read that one file, so their cost does not grow with the number of repos.

Q-041 stays open, with a direction: offer this format and its lint to the enterprise effort as the knowledge framework. If that effort settles on another format, a source of that kind needs a reader of its own, and that would be a later design.

**Later, one more level:** the repo's own `.aisdlc/knowledge/`. It is not `.github/skills/`, because the CLI loads that folder into every normal session, which is the clutter point 6 rules out.

**Lint** (`lint-kit`, for every source: at each of its releases, at `setup` and at `update`):
- the sections and the size caps;
- unique IDs, and the ID, the `name` and the folder agree (section 4.1);
- every `requires` resolves, with no cycle;
- every `Must` rule has a `Check`;
- an alias that is one everyday word (section 4.4);
- plain English (D-067), because skills are instructions to a model;
- reference files only (`md`, `txt`, `json`, `yaml`, `csv`; code samples as `.md`); no scripts, hooks or MCP servers.

**What a failed rule does** (T-11). Today a kit that fails lint stops `setup` (N-16). If the knowledge rules did the same, one badly written microskill would stop setup and update for the whole team, which is the kind of block the user ruled out for knowledge gaps. So the rules fall into three groups:

| Rule | At `setup` and `update` |
|---|---|
| Safety: a script, a hook, an MCP server, a file type not on the list | A team kit: `setup` stops, as for the kit's other safety rules (N-16), and `update` keeps the old tag. A further source: see above |
| Structure: a missing section, a duplicate ID, a `requires` that does not resolve, a cycle, a `Must` rule with no `Check` | That skill, and any skill that requires it, is left out of the catalogue. `setup`, `update` and `doctor` each name it in a warning |
| Quality: a size cap, plain English, an everyday-word alias | A warning only. The skill is used |

The kit's own pipeline runs `aisdlc lint-kit --strict`, where every rule fails the build. So the place that stops a bad microskill is the kit's PR, in front of its author, not a developer's setup.

**Owners and versions:**
- Each source's branch policy decides who approves a change. Optional required reviewers per domain.
- Releases are tags. `aisdlc update` moves every developer to the latest one of each source.
- First cut: each brief records the kit commit it used, so the audit report shows which version of each rule applied.
- First cut, for an update in the middle of a feature (T-12): `aisdlc update` names the open features on this machine that use a skill the update changed. Their next briefs carry the new text, so a reviewer may check a rule the builder never saw. The review brief marks each such rule "changed since the build", and the audit report shows both kit commits.
- Later: a feature fixes the kit commit at `aisdlc start`, and a kit update reaches an open feature only through `aisdlc knowledge refresh` (human-only), which runs the matching again and reports what changed.

**A starter set of five samples.** Written from public Spring Boot 4 and Java 25 practice, and chosen to fit the sample design, so the evals can test every mechanism on it:

| Sample | Fits the sample design because | Tests |
|---|---|---|
| `integration.carrier-gateway` | The design calls the Carrier Gateway (flow step 4) | A name rule; `requires` |
| `resilience.timeouts` | Required by the integration skill. The design leaves timeouts and retries "to be agreed" | `Questions` reaching the griller |
| `security.token-service` | Required by the integration skill. The design does not say how the API signs in to its back ends | `Questions`; a seeded technical issue |
| `security.endpoint-auth` | The API validates a JWT and its scopes (FR-05) | A file and operations rule; the gap check |
| `concurrency.parallel-calls` | Carrier and payment calls can run side by side, and FR-06 wants a partial answer when the carrier is down. Nothing covers a payment failure | The planner's judgement (no rule sees it); a seeded technical issue |

They are marked as samples, with gaps left for the team's facts: addresses, approved libraries and versions. The team replaces the content and keeps the shape. S3, AMQ and exception handling come next. The sample design has no S3 or AMQ, so the evals could not test those yet.

The samples ship in the platform's sample team kit, with the sample team instructions (design section 4.3). A pilot team's real kit starts with an empty `knowledge/` folder, and until the team writes its first microskills, the pilot gets nothing from DD-28. Recommended: the tech lead writes three to five real microskills from the samples before the pilot's first feature. This is a dependency on the team, like the mirror and the image.

**Help for authors:**
- First cut: the microskill template, `lint-kit`, and a page in the usage guide on writing a microskill.
- Later: `/aisdlc:knowledge-new`, which drafts a microskill from the template and from code the author points at, then runs lint.
- Later: a microskill can carry an eval case, a small task run with and without the skill and graded on its `Must` rules. This is the same method as the griller's evals (R-12).

### 4.8 Normal Copilot sessions

Installing every microskill as a Copilot skill would put every description into every session: the clutter point 6 rules out.

So in the first cut, knowledge stays inside the workflow.

Later, an optional entry skill, `knowledge`, with one description. It tells the model to run `aisdlc knowledge find` and `aisdlc knowledge show`. The session holds one line, and the whole base sits behind it. It would be opt-in, through `aisdlc setup --knowledge`, like `--standards`. That is a small change to DD-23.

### 4.9 What it costs in context

Take an example: 150 microskills, and a task that builds one endpoint that calls Provider X in parallel.

| Who | Gets | About |
|---|---|---|
| Every session | Nothing, or the entry skill's one line | 0–1 line |
| Griller, technical run | The `Questions` of about 5 matched skills | 40 lines |
| Planner, once per plan | About 20 cards | 80 lines |
| Builder, per task | `Must` and `How` of 3–4 skills | 150–250 lines |
| Reviewer, per phase | `Must` and `Check` of the phase's skills | Similar to the builder |

**Stage by stage:**

| Stage | Gets | Does |
|---|---|---|
| Griller, technical run | The `Questions` of the matched skills; the cards on request | Writes the TRs and `## Knowledge applied` in the clarifications record |
| Planner | `## Knowledge applied`, and the cards of the feature's matches | Writes each task's `Uses`, with reasons. `check plan` warns about an unknown ID, a missing rule match, and an applied skill that no task uses (section 4.4) |
| Builder | Its task's skills, as the jar computes them (rule matches, the plan's `Uses`, minus waivers): `Must` and `How` inline, references by name | Follows them; may `find` and `show` more, which is logged |
| Reviewer | The phase's skills and its gap skills: `Must` and `Check` | Records breaches as findings that cite the rule |
| PR description and audit report | The skills used per task, the waivers and gaps, and the kit commit | — |
| Retro (DD-32) | The jar's evidence list, and the cards and sections of the skills it concerns | Suggests changes to the microskills, for the owner of each skill's source |

## 5. DD-29. The internal dependency map (point 3)

**What it does.** `aisdlc deps map` starts from the service's POM and follows every artifact whose groupId starts with a configured prefix (`deps.internalGroups`, for example `com.acme.`):
- the parent chain;
- the dependencies;
- the imported BOMs.

It then does the same through each internal artifact's own POM, up to `deps.maxDepth` (4 to start) and `deps.maxArtifacts` (40 to start).

Maven's resolved tree already holds every transitive dependency, at the version the service really gets. So the map takes versions from the service's own tree. The walk through each internal artifact's POM adds what that tree does not show: the artifact's own parent chain and the BOMs it imports (T-13).

**Mirror first, clone only when needed.**
1. Maven resolves the graph through the mirror with `dependency:tree`. That is a goal of the plugin `docs api` already runs for `dependency:get`, so it needs no plugin the mirror has not served before.
   - **The parent chain and the imported BOMs** (T-29). The jar reads each POM's `<parent>` and its import-scope entries itself, and fetches each of those POMs with `dependency:get`, the way `docs api` already fetches jars. `help:effective-pom` would need a second plugin that nothing uses today.
   - A version written as a property is looked up in the chain's own `<properties>`. One that cannot be found there is marked "version not resolved" in the map.
2. For each internal artifact, the jar takes its POM and sources jar from the mirror, at the exact version the service uses. That covers the parent POM's rules and a library's API, and is usually enough.
   - **This reuses `docs api`** (T-13), which already fetches a sources jar, or else a Javadoc jar, with `dependency:get`. `deps` adds the map and the search. Reading a class stays with `aisdlc docs api <group:artifact> <class>`.
   - **An internal library may have neither jar,** where its build does not publish sources. `docs api` fails for it today. So the jar then lists the library's public classes and method signatures from the binary jar, with `javap`, and the map marks the artifact "signatures only". Both paths are built, and `doctor --probe` reports which one the VDI's mirror needs (DD-25).
   - **Which `javap`** (T-29): the one in the JDK that Maven runs on, which `mvnw -v` names. The tool itself may run on a plain Java runtime that has no `javap`, so it does not look beside its own `java`. `doctor --probe` checks that this `javap` is there. Without it, the map marks the artifact "no API listed".
3. A git clone happens only on request: `aisdlc deps clone <group:artifact>`, or `deps.clone: parents` for the parent chain.
   - The repo URL comes from the POM's `<scm>` element, or else from a naming rule in configuration, for example `https://dev.azure.com/{org}/{project}/_git/{artifactId}`.
   - The host must be the configured ADO organisation, which keeps it inside D-015. Git's existing sign-in is used, as the jar already does to push.
   - The clone is shallow and read-only. It is taken at the tag that matches the version in use. If there is no such tag, it takes the default branch and marks it "not the version in use".

**Where it goes.** The jars stay where Maven puts them, in its local repository. Only what the jar derives goes into one shared cache outside every repo, `%USERPROFILE%\.aisdlc\cache\`: the unpacked sources that `deps find` searches, the signature lists and, later, the clones. So nothing is in a service's tree or its tree hash, no jar is kept twice, and every feature and repo reuses the cache.

**What agents see.** A map, `.aisdlc/local/deps.md`, with one line per artifact:
- coordinates, version and scope;
- whether it is a parent or a dependency;
- its place in the cache;
- the first line of its README;
- its top-level packages.

Forty artifacts make about forty lines. Agents read the map with `aisdlc deps show`, and search the cache with `aisdlc deps find <text|class>`, which returns file-and-line hits, not whole files.

**Who runs it.**
- `step` runs `deps map` as a mechanical step at the end of stage 1, after `input done`, when `deps.internalGroups` is set. It runs it again when the POM's hash changes.
- **Quick mode** has no stage 1 (T-34). There, `step` builds the map just before the short plan, when `deps.internalGroups` is set. Without that, matching by artifact would rest on the service's own POM alone.
- The developer can run it at any time, also outside a feature, through a thin `/aisdlc:deps` skill or the command.
- Agents never clone, because `guard-shell` already refuses git's remote commands. Fetching stays with the jar.

**When the map cannot be built** (T-13): the mirror is unreachable, or an artifact does not resolve. The workflow goes on without it. `step` records the failure as `infrastructure` (DD-4) and warns, the map marks what is missing, and `status` shows it. Matching by artifact then uses the service's POM alone.

**Evidence, not instructions.** A README line, a source file or a POM comment from a dependency falls under the untrusted-input rule, like the design.

**What it feeds.** Microskill matching, through `aisdlc-artifacts` (layer 1 of section 4.4), and the technical run (check 5 in DD-27).

**How it is tested before delivery** (T-13). The laptop has no internal artifacts and no internal mirror, and code reaches the VDI only once (D-054). So the tests use a local file repository as the mirror, holding made-up internal artifacts: a parent POM, an imported BOM, a library with a sources jar, and one with neither a sources nor a Javadoc jar. What only the VDI can settle is listed in section 9.

## 6. DD-30. Work in another repo: linked features (from point 1's utility project)

Today one feature lives in one repo. Its branches, guards, tree hash, precheck and the session's working folder all assume that.

**Recommended: linked features.** When the clarifications place work in another repo (a TR with a `repo`), it becomes a feature of its own in that repo, linked to the home feature.
1. **A new repo:** the jar proposes its name from the naming convention, if a microskill states one. The developer creates the repo in ADO by hand, because the ADO adapter is a stub (DD-18), and clones it.
2. **Starting it:** `aisdlc start --linked-to <home repo>#<feature>`, where the home repo is the path of its clone on this machine. The linked feature starts with an input source the jar builds from the home feature: the relevant TRs, notes and knowledge. This is an ordinary technical document source (DD-26), so nothing new is needed to ingest or grill it. Its grilling is short, mostly the technical run.
3. **Its first task in a new repo** is `Kind: scaffold`, from the enterprise library template. A microskill names the parent POM and the layout.
4. **Order:** a home task that needs the library carries `Needs: <link>#P1`. Until that phase is done, `step` answers `human`: "build linked feature util-x, phase 1, first".
   - **How the home feature knows** (T-14). The link records the other clone's path, and the jar reads that feature's local state there. It only reads. If the clone has moved or is on another machine, the developer confirms by hand with `aisdlc needs done <task>` (human-only).
   - **Getting the artifact.** When the linked phase is done, its `step` runs the Maven wrapper's `install` as a mechanical step, after the green precheck. The precheck itself stays `verify`, as in every repo. The home service then builds against that snapshot from the local Maven repository.
5. **Pull requests:** the service's PR passes the pipeline only once the library is released to the feed. The home PR description says which PR to merge and release first. Releasing is the team's pipeline, never an agent's (D-002).
   - **From snapshot to release** (T-14). While the library is unreleased, the home POM names its snapshot version, which the pipeline cannot resolve. So the home plan's last phase carries a task "move to the released version of util-x", with `Needs: <link>#released`. The developer confirms the release with `aisdlc needs done`, and the task then changes the one version line.
6. **The UI** shows the link in the features list. Each feature shows the other's state.

**Why not one feature across several repos.** Every rule would need a repo key: the clean tree, the branch, the tree hash, guards in each repo's local settings, and the session's working folder. It is also unchecked whether CLI 1.0.96's guards and file permissions follow edits into a second folder. Linked features keep each repo's rules exactly as they are.

## 7. DD-31. The context budget (point 5)

Eight rules, enforced by the jar where code can enforce them:
1. **Index in the brief, the full text on demand.** A brief lists sources as a path and one line, and the agent reads what it needs. Today's design chunks already work this way. Only short, must-read text is inline: the notes, the clarifications the task relies on, and the sections of the task's microskills (section 4.3).
2. **The jar chooses each step's slice, in code:**
   - griller: the index of every source, and the `Questions` of the matched microskills;
   - planner: the record (FRs, TRs, knowledge applied) and the candidate cards, not the sources;
   - builder: its task's `Uses`, `Relies on` and files;
   - reviewer: the same for the phase.
3. **Distil once.** The clarifications record turns every source into FRs and TRs once. Later stages do not read the raw sources again, unless a task names a chunk.
4. **Budgets in code:**
   - `lint-kit` caps each microskill section and each instruction file;
   - the jar measures every brief and warns over `briefs.maxChars`;
   - the measures report brief sizes per stage, so the token work after the pilot (D-016) starts from data.
5. **Large material stays on disk.** Input chunks, microskill references, the dependency cache and clones are searched (`grep`, `knowledge find`, `deps find`), never inlined.
6. **Inline less of the instructions.** Today every brief inlines every instruction file in full: the platform's, the standards and each team file.
   - **First cut: the rule for authors only** (T-15). A conditional standard is written as a microskill, not as an instruction (section 4.6). Today's platform files do not move: the two together are 75 lines, so moving their few conditional lines would save almost nothing. It would also take those lines out of `setup --standards`, which gives a normal session the standards file and no microskills.
   - An author meets the rule at rule 4's cap on instruction files: the lint warning names it.
   - Later: an instruction file may name the stages it is for (`stages:` in its front matter). The default stays "all", so nothing changes until a file says so.
7. **Subagents stay context firewalls** (DD-3). Each agent run starts fresh from its brief, and the main session only relays.
8. **Caching lowers the cost, not the context** (the user's question, 2026-12-14).
   - A cached token still fills the context window, and still competes for the model's attention. So caching does nothing for clutter or for missed standards. Only rules 1 to 7 help there.
   - Whichever layer picks a microskill, the same sections end up in the run. So caching favours neither way of choosing.
   - The engine already caches on its own. Each model call's usage reports `cacheReadTokens` and `cacheWriteTokens`, which the jar already reads on CLI 1.0.96 (1c B-21). The usage event of SDK 1.0.34 also has the cache's lifetime: `cacheTtlSeconds`, `cachePolicyTtlSeconds` and `cacheExpiresAt`, read from the classes in the 1.0.34 jar (T-26). Whether CLI 1.0.96 fills them in is checked from its session log, not assumed. Within one run, every tool call sends the whole conversation again, so the brief is paid in full once and then read from the cache.
   - **The briefs keep today's order** (T-25). An earlier draft put each brief's stable parts first, so that sessions could share a cached start. That cannot work:
     - An agent never gets its brief as prompt text. Its prompt is one sentence, "Read the brief file at `.aisdlc/local/briefs/<random>.md` and follow it" (`HandOff`), and the jar gives each brief a random name (`Briefs`).
     - So the brief reaches the model as the result of a file read. In front of it sit a file name and a call ID that differ in every run. A cache reuses only a start that is word for word the same, so no order of the brief's parts gives two sessions a shared start.
     - Within one session, the cache already covers the brief, whatever its order.

     With no reorder, no brief template changes for it, and the grilling evals need no extra run, which would have spent credits (Q-047).
   - **First cut: measure only.** The measures report cache read and write tokens per step. They matter (the laptop's billing records, slice 1c B-21): for `claude-sonnet-5.5`, a cache write costs USD 2.50 per million tokens and a cache read USD 0.10, a twenty-fifth of it, and cache writes were about 54% of the laptop's month.
   - **Later, only if those figures show that reuse across sessions is worth having:** the way to get it is to put the fixed text in the agent file itself, not in the brief. That would be a design of its own.
   - Nothing more is designed for caching unless the pilot's numbers show a need (Q-047).

## 8. DD-32. The retro: auditing the knowledge (the user's request, 2026-12-14)

**What it is.** A last stage, 12, after Finish. One agent run reads the evidence of how the knowledge served this feature, and suggests changes to the microskills:
- a skill that is out of date;
- a better option;
- a rule that is unclear or wrong;
- a skill that is missing.

It changes nothing itself. The owner of each skill's source decides: the team for its kit, the owning group for a shared source (section 4.7).

**The jar gathers the evidence first, in code.** It comes in two groups (T-16).

Signals. Each one points at a skill, and any one of them starts a run:
- the knowledge gaps (section 4.4, layer 4), and the waivers with their reasons;
- a skill the builder looked up that its brief did not carry, and `find` searches that found nothing (a missing skill);
- review findings that cite a `Must` rule;
- human review comments on a PR that led to a fix (`aisdlc fix`, N-2) in a task that used a skill;
- version drift: a skill's `aisdlc-artifacts` names a major version (section 4.2), and the dependency map shows another one;
- the griller's flags (below).

Context. It is given to the run with the signals, but never starts one:
- failed attempts on tasks that used a skill, with the precheck's errors;
- review findings that cite no rule but came up more than once in this feature.

Most tasks use a skill, and failed attempts are common. If those alone started a run, nearly every feature would pay for a retro, and "no evidence, no run" would save nothing.

**No evidence, no run.** If there is no signal, `step` answers `done` ("nothing to review"), and no model is called. That saves credits for the features with something to learn (Q-047). The retro runs in every mode, and with this rule a small quick-mode feature usually costs nothing. In `understand` mode, which builds nothing, the only signals are waivers and the griller's flags.

**It can run again** (T-16). Stage 12 follows Finish, but the PRs are usually still open then, and the tech lead's review comments are the best evidence of a standard that was missed. So `/aisdlc:retro` can be run at any time after stage 12. It gathers the evidence again and calls the model only when there is a signal the last run did not have.

**The agent**, `aisdlc:retro` (standard tier; `agents.retro`):
- reads the evidence, and the cards and sections of the skills it concerns (the levels of section 4.3);
- may check with `docs api` (the library versions the mirror holds, their sources and deprecations) and `docs web` (the allow list), as the builder may;
- writes each suggestion with the skill's ID, its kind (out of date, better option, rule unclear, rule wrong, skill missing), the evidence it rests on, the proposed text, and how sure it is.

**No evidence, no suggestion.** A "better option" that rests only on the model's own memory is marked "from model memory, check it", and listed last. A model's memory of libraries and versions can be old or wrong, and agents cannot search the web (DD-21).

**Where the suggestions go.**
- First cut: `.aisdlc/local/retro/<feature>.md`, shown by `/aisdlc:retro` and in the UI, and counted in the measures. The developer takes the accepted ones as a PR, by hand, to the repo of the source the skill came from, which the suggestion names with the skill's owner (section 4.7). For a shared source the developer cannot push to, the copied text goes to that owner. The source's next release brings the change to everyone.
- A suggestion's text was written by a model that read the feature's inputs, which are untrusted. It reaches a source only through that PR, under the source's branch policy, so a person reads every word before it becomes an instruction.
- Later: the jar prepares the kit branch and the PR text, as it does for features (DD-18).

**During grilling: flags only.** The technical run already has the matched skills' `Questions`, the design and the dependency map in front of it.
- When it sees a skill contradict them, it writes a flag to `knowledge-flags.json` in the feature folder. For example, a skill names `carrier-client` 2.x, and the parent POM manages 3.x.
- A flag is not a question. It does not interrupt the developer, and it does not count against the false-alarm limit (D-063). If the contradiction changes what gets built, it is also a question (DD-27, check 3).
- The griller does not hunt for better options. That would grow its context and pull it off the feature, and at grilling time there is no evidence yet of how a skill does in use. The retro reads the flags.

**Later:** `aisdlc knowledge audit`, the same review across the whole kit rather than one feature; and retro suggestions for instructions and templates too.

## 9. What changes in what is built

| Part | Change |
|---|---|
| `aisdlc-ingest` | `.md`, `.txt`, `.html`, `.xlsx` and `.pptx` sources, beside `.docx`; several sources per feature, from files or a folder; the `both` kind; a repo file's origin and hash; PDF only if needed |
| `aisdlc-engine` | Stage 1 gathers inputs and ends on `input done`; `input remove`; notes, and `note withdraw`; the technical griller run, and running each track only while it has work; TRs in the stage 5 check; `Uses`, waivers, TR coverage and `Needs` in `check plan`; briefs built from the jar's own knowledge result; the knowledge-gap check at hand-back; linked features, with `needs done` and the `install` step; `deps map` as a mechanical step; brief size measures |
| `aisdlc-questions` | A `track` on each question; the `tech-lead` answerer, in `questions add --answerer`, the import and the export |
| New: knowledge | Knowledge sources: the team kit's `knowledge/` folder and the repos in `knowledge.sources`; one catalogue over all of them, built at `setup` and `update`, and its search; each skill's source and owner; rule matching at the two moments, with `requires`; the section cutter; `find`, `show` (references with `--ref`), `waive`; the read log |
| New: retro | Stage 12; the evidence list, split into signals and context; "no evidence, no run"; running again on a new signal; the `aisdlc:retro` agent and its brief; the griller's flags; the `/aisdlc:retro` skill |
| New: deps | Graph through Maven; sources through `docs api`'s route, or signatures from the binary jar; the cache; `deps show` and `deps find` (clones later) |
| `aisdlc-lint` | Knowledge in team kits and in knowledge-only repos (sections, caps, IDs and names, `requires`, Must-to-Check, aliases, plain English); the three groups of rules, and `--strict` |
| `aisdlc-install` | `setup` and `update` clone each repo in `knowledge.sources` and hold it at its highest release tag, as they do the team kit; a source that fails is left out with a warning; `doctor` lists the sources. `setup` and `update` leave a skill with a structure failure out of the catalogue and warn; `update` names the open features whose skills changed |
| `aisdlc-probe` | `doctor --probe` checks that the mirror serves internal POMs, and whether it serves sources jars; it writes the setting that picks sources or signatures (DD-25); it checks that the JDK Maven runs on has `javap` |
| Templates | `clarifications.md` (technical requirements, knowledge applied; `tech-lead` in the `Answerer:` field); `plan.md` (`Uses`, `Needs`; the `Requirements` line takes TR IDs too, where today it takes FR IDs only); briefs (technical run, the builder's and reviewer's knowledge sections; `tech-lead` in every brief that lists the answerers, T-30); the microskill template |
| Agents | The griller's technical passes; the planner's `Uses` with reasons; the builder follows `Must`; the reviewer checks `Must` and gaps; `tech-lead` in the answerer list of the two builder agent files |
| Skills | `/aisdlc:deps`; `/aisdlc:retro`. `/aisdlc:ingest` becomes the stage 1 skill: the design, other files or a folder, notes (through a file, D-061), and `input done` on the developer's word. The driver rules (`drive.md`) get the `gather-inputs` action (T-34) |
| Platform content | The five sample microskills and the microskill template (section 4.7) |
| Guards | New agent commands allowed: `knowledge find`, `knowledge show`, `deps show`, `deps find`. `guard-files` denies agent edits to `notes.md` and `inputs/` |
| DD-5, human-only commands | Added: `knowledge waive`, `needs done` and, later, `knowledge refresh` and `deps clone` |
| UI | Two new screens (Inputs, Retro) and changes to seven existing ones. Section 9.1 lists them |
| Evals | Seeded technical issues in both sample designs, the second written by a fresh-context agent; an answer key for each; the technical track scored apart, with a baseline that leaves the `Questions` out; the five sample microskills |
| Tests | A local file repository that stands in for the mirror, with made-up internal artifacts (DD-29). A local bare repo as a second knowledge source, as the team kit's tests already clone from one: a duplicate ID, a replacement, a source that cannot be fetched. The existing stage 1 tests and the eval harness add the `input done` call, because stage 1 no longer ends by itself |
| `design.md` section 9 (VDI checks) | A new check 19, settled in two places (T-13).<br>**VDI notes**, taken by hand: the internal groupId prefix or prefixes; the parent POM's coordinates; whether one internal library's page on the mirror lists a `-sources.jar`.<br>**Self-test:** the mirror serves an internal POM through Maven; sources jars are there or not, which picks sources or signatures.<br>**If it fails:** signatures from the binary jar; with no internal POMs at all, the map holds the service's own POM only.<br>(When clones come later: do internal POMs carry `<scm>`, and does git's sign-in clone from the ADO organisation, as it already pushes?) |

Code reaches the VDI only once (D-054), so these changes would be built and tested on the laptop before delivery. The model checks wait for the credits to reset on 2027-01-01.

### 9.1 The UI, screen by screen (T-24)

Yes, the UI changes. Everything a developer can do in the CLI must also work in the UI (D-001), and a human-only command is a button there (DD-5). The stage runner itself needs no change: the new runs and mechanical steps arrive as `step` answers, which it already carries out (DD-19).

| Screen | Change | First cut |
|---|---|---|
| **Inputs** (new) | The feature's sources in one list: the design, each extra document, each URL, the notes. Each row shows its kind, its origin, its chunk count and "changed since it was added", with **Remove** (`input remove`), and **Withdraw** on a note.<br>• **The design** has its own field, as today, so it is never mistaken for an extra document.<br>• **Add a file or folder:** a path on this machine, with the kind (`both` by default). The timeline already takes the design's path this way. It is not a browser upload (T-27): an upload does not tell the server where the file came from, so a repo file could not keep its origin path and hash, and "changed since it was added" could not work. A format that is refused shows the "save it as" message.<br>• **Add a URL**, with the reason when it is refused.<br>• **Add a note:** a text box. The words go to the jar as typed, so no shell touches them (D-061) | Yes |
| **Retro** (new) | The evidence, as signals and context; each suggestion with its skill, the skill's source and owner, kind, evidence, proposed text and how sure it is; "from model memory" ones last. A copy button for the proposed text, for the kit PR. **Run again**, which calls the model only on a new signal | Yes |
| Features list | The start form does not change: it takes the name, the mode, a description and whether the API changes, and never asked for a design (T-27). A linked feature shows its link as one line of text | Yes. The linked view, with each feature's state, is later (DD-30) |
| Timeline | Stage 1 reads "Gather inputs". Its box keeps today's field for the design's path, now optional. It also lists the inputs added so far, links to the Inputs screen for the other documents and the notes, and has the **Inputs complete** button (`input done`). Stage 12, Retro, is added. Each grilling round shows which tracks ran. New badges: "no design mapping table" at stage 3, "dependency map not built", "new knowledge since the clarifications". A `Needs` answer shows its **Confirm** button (`needs done`) | Yes |
| Grilling Q&A | Each question shows its track, with a filter. `tech-lead` joins the answerers, in **Answer for** and in the export | Yes |
| Review page, `clarifications.md` | The technical requirements, each with its source. `## Knowledge applied`, each skill with the place that matched, and a **Waive** button for a false match, which asks for the reason | Yes |
| Review page, `plan.md` | Each task's skills and where each came from (a rule, the planner, `requires`), the `check plan` warnings, and **Waive** for one task | Yes |
| Progress | For each task: its skills, any knowledge gap, and each `Must` finding with **Waive this rule**. A rule the kit changed is marked "changed since the build" | Yes |
| PR panel | No new control. The prepared description now lists the skills used, the waivers, the gaps and the kit commit, and for a linked feature the PR to merge first | Yes |
| Usage | Brief sizes per stage, and cache read and write tokens per step (DD-31, rules 4 and 8) | Yes |
| Live run panel | No change. `knowledge find`, `knowledge show`, `deps show` and `deps find` appear as an agent's tool calls, like any other command | — |
| Dependency map; a browser for the knowledge catalogue | Read-only views | Later. In the first cut the developer uses `aisdlc deps show` and `aisdlc knowledge find` in a terminal |

- **The permission handler** refuses `knowledge waive` and `needs done` when an agent tries them, as it does the other human-only commands (DD-17).
- **Approvals.** Each new agent command is a shell request the developer approves, once for the rest of the run (D-059). So the new commands add little to the prompts counted in Q-044, which stays open.
- **Parity** (design section 6, item 4): the technical run's evals go through the SDK route and the CLI route, like the functional run's.

## 10. The first cut: the quick option first

The user, 2026-12-14: "All decisions based on the quick option first." Each part is built first in its quickest useful form. The rest waits until the pilot shows a need for it.

| Part | First cut | Later |
|---|---|---|
| Inputs (DD-26) | Any number of files: `.docx`, `.md`, `.txt`, saved `.html` (through the HTML-to-text reader `docs web` already has), and `.xlsx` and `.pptx` (through the Apache POI that ingest already has); files from the repo or outside it; URLs on the documentation allow list; notes; `input done` to end stage 1 | PDF; ADO wiki pages and work items, through the real ADO adapter |
| Two tracks (DD-27) | All of it: the technical run, only while its track has work; TRs; the `tech-lead` answerer; the checks; seeded technical issues in both samples, scored apart | — |
| Knowledge (DD-28) | Several sources: the team kit's `knowledge/` and the knowledge-only repos in `knowledge.sources`, with unique IDs, `knowledge.replace`, and each skill's source and owner; the template and lint, where only a safety rule stops setup; the four layers of section 4.4, with briefs built from the jar's own result and gaps that only warn; waivers for a feature, a task or a rule; the five samples; each brief records every source's commit | The repo's own level; a reader for another skill format, if the enterprise effort chooses one; a kit commit fixed per feature, with `knowledge refresh`; `/aisdlc:knowledge-new`; the entry skill for normal sessions; executable checks; an eval case per skill |
| Dependency map (DD-29) | Mirror only: the parent chain and the resolved dependencies under the prefix, with their POMs and sources jars, or signatures where there are none; `deps show`, `deps find`; `/aisdlc:deps` | Git clones (`<scm>` or a naming rule) |
| Another repo (DD-30) | Linked features: `start --linked-to`, the copied inputs as an ordinary source, `Needs` answered as `human`, `needs done`, the `install` step. A new repo is created and named by hand | The UI's linked view; the jar proposing a new repo's name from the convention |
| Context budget (DD-31) | Rules 1 to 5, 7 and 8, and rule 6's rule for authors; brief sizes and cache tokens in the measures. The briefs keep today's order | Rule 6's instruction `stages:`; fixed text in the agent files, only if the measured cache figures show a need |
| Retro (DD-32) | Stage 12 with the jar's evidence list; "no evidence, no run", started by signals only; running again on a new signal; suggestions in a local report; the griller's flags | The jar preparing the kit PR; a kit-wide audit; suggestions for instructions and templates |
| UI (section 9.1) | The Inputs and Retro screens; the changes to the timeline, Q&A, review pages, progress, PR panel and usage, and the link line in the features list; the buttons for `input done`, `knowledge waive` and `needs done` | The linked view; read-only views of the dependency map and the knowledge catalogue |

**Build order** (T-21). Each step leaves a workflow that runs whole, and each rests only on the steps above it. Each step also builds its own part of the UI (section 9.1), so the CLI and the UI never differ at the end of a step (D-001). The model checks of every step wait for the credits (2027-01-01).

| Step | Builds | Useful on its own because |
|---|---|---|
| 1 | Inputs and the two tracks (DD-26, DD-27), with no knowledge yet: notes, extra documents, TRs, the technical run | It needs no knowledge base, so it helps the pilot from its first feature |
| 2 | The context budget's measures (DD-31): brief sizes and cache tokens | Every later step adds to the briefs. The sizes are measured before they grow |
| 3 | The knowledge base (DD-28): the catalogue, lint, the four layers, the samples | The griller, the planner, the builder and the reviewer all gain from it |
| 4 | The dependency map (DD-29) | It adds matching by artifact, and check 5 of the technical run |
| 5 | The retro (DD-32) | It needs the evidence that steps 3 and 4 produce |
| 6 | Linked features (DD-30) | It serves one case, the work that belongs in another repo, and nothing else waits for it |

## 11. Decisions

**Settled by the user, 2026-12-14:**
- No knowledge base exists, so the framework designs it, as microskills, disclosed gradually, with standards that must not be missed (DD-28).
- A knowledge gap only warns, with no setting to block (section 4.4).
- The team owns the knowledge, in the team kit (section 4.7).
- A retro stage audits the microskills, with flags during grilling (DD-32).
- Every part is built first in its quickest form (section 10). That settles the earlier questions:
  - another repo: linked features;
  - normal sessions: knowledge stays inside the workflow for now;
  - recursive reading: the mirror only, with no clones yet;
  - URLs: allow-listed documentation sites only, and everything else saved as a file.

**Confirmed by the user, 2026-12-14:**
1. **The dependency walk (DD-29):** the parent chain, plus every resolved dependency whose groupId starts with the prefix, then the same again through each of those.
2. **The starter set:** the five samples that fit the sample design first; S3, AMQ and exception handling next.

**Decided by the user on 2026-12-14, after the two reviews** (section 12). Each was asked as a question with its options, and the user chose:
1. **A failed lint rule in a microskill (T-11):** only a safety rule stops `setup`. A structure failure leaves that one skill out, with a warning, and a quality failure only warns. Not chosen: any failure stops `setup`; nothing stops.
2. **A breach of a `Must` rule (T-10):** it is an ordinary review finding, which the builder fixes, and which the developer can waive for one rule. Not chosen: a warning only; a finding with no waiver.
3. **The technical run (T-5):** it runs only while the technical track has work, and not in quick mode without a note or a document of kind `technical` or `both`. Not chosen: a technical run in every round; a technical run in quick mode whenever a microskill matches.
4. **The enterprise skill library (T-18, Q-041):** the effort is still going on. "If we build the team kit's knowledge folder, maybe we can get it adopted as the knowledge framework. So let's make it scalable." Q-041 stays open, with that direction.
5. **How scalable in the first cut (T-32):** several knowledge sources now. The team kit's folder and any number of knowledge-only repos, each at a release tag, in one format under one lint (section 4.7). Not chosen: one source with the format made ready; the full enterprise design.
6. **File types (T-23):** `.xlsx` and `.pptx` are in the first cut, beside `.docx`, `.md`, `.txt` and saved `.html`. PDF waits until pilot users need it.
7. **The end of stage 1 (T-28):** the developer confirms with `aisdlc input done`, for every feature in `full` or `understand` mode. Not chosen: a shortcut that adds the design and ends the stage in one go; ending at the first input.

No question in this proposal is left for the user.

## 12. The review of 2026-12-14: what changed

The proposal was reviewed against `design.md`, `decisions.md` (to D-069 and Q-047) and the built code (the templates, the brief builder, `docs api`, the kit lint and setup). Nothing was run. Estimates are left out. Each row is one change, already made in the text above.

**Gaps that would have broken a promise of the design**

| ID | Found | Changed |
|---|---|---|
| T-1 | Layer 1 matched "the task's kind, files and operations" and wrote the task's `Uses`, but the tasks do not exist until the planner has run, and only the planner writes `plan.md`. Section 4.9 also said `check plan` "refuses", against DD-8 and the warn-only rule | The jar matches at two moments, and builds each brief from its own result. So a rule match cannot be missed, and nothing blocks. `check plan` warns (section 4.4) |
| T-2 | `aisdlc-when-kind: "endpoint"` is not a fact. A task's `Kind` is `code` or `contract-setup` today, and a finer kind would be the planner's judgement | `aisdlc-when-operations`, from the `Operations` the plan already records. File rules use plain paths at plan time and the real diff afterwards (section 4.2) |
| T-3 | A name match belongs to the feature, and nothing said how it reaches a task | A task that covers a TR whose source is a skill uses that skill. A skill that is applied but used by no task is a `check plan` warning (section 4.4) |
| T-6 | A note ranks like the developer's answer, but `notes.md` is in the feature folder, which the griller and the planner may edit. An agent could write direction in the developer's name | `notes.md` and `inputs/` are written only by the jar, guarded and hash-checked. `note add` records the source as answers do (DD-26). The rank is cited from DD-5, not D-040 |
| T-10 | Nothing said what a `Must` breach is. If it blocked, one rule that is out of date would cost fix rounds on every feature. A gap skill's rules were also not clearly given to the reviewer | A breach is an ordinary finding, proved against the named rule (R-26 extended). The fix brief carries the skill. A waiver can cover one rule. The reviewer gets each gap skill's `Must` and `Check` (section 4.4) |
| T-13 | The dependency map needs internal sources jars, which only the VDI can show, and it had no second path, although D-054 and DD-25 require one. It also repeated what `docs api` does, kept jars twice, and could not be tested on the laptop | Signatures from the binary jar as the built-in second path, picked by `doctor --probe`. `docs api` reused. Jars stay in Maven's repository. A failed map does not stop the workflow. A local file repository for the tests. A new VDI check 19 (DD-29, section 9) |

**Cost and adoption**

| ID | Found | Changed |
|---|---|---|
| T-4 | An alias such as "bucket" or "token" matches designs that have nothing to do with the skill. Each false match adds questions and brief text | Whole-word matching, a lint warning for everyday-word aliases, and a waiver for the whole feature (section 4.4) |
| T-5 | Two griller runs in every round double the strongest model's cost, with credits short (Q-047). Up to forty microskill questions could flood the developer and break the false-alarm mark. The technical track had no held-out sample and no baseline | Each track runs only while it has work. A skill's question is a prompt, asked only when the inputs leave it open. The tracks are scored apart, with a second sample and a baseline (DD-27) |
| T-11 | A kit that fails lint stops `setup` today. With knowledge in the kit, one badly written microskill would stop the whole team's setup and update | Three groups of rules. Only safety stops. `--strict` for the kit's own pipeline (section 4.7) |
| T-12 | `aisdlc update` can change a rule between the build and the review of one feature | `update` names the features it touches, and the review marks a rule "changed since the build" (section 4.7) |
| T-15 | Rule 6 was both in and out of the first cut. Moving standards out of a 75-line pair of files saves almost nothing, and takes them from `setup --standards`. `cacheTtlSeconds` was claimed for SDK 1.0.34, whose source does not show it. The stable-first order changes every brief the evals were measured with | First cut: the rule for authors only. The lifetime claim is narrowed to what was read. The grilling evals run once more after the reorder (DD-31). The second review corrected both cache points: see T-25 and T-26 |
| T-16 | Failed attempts and lookups counted as evidence, so nearly every feature would pay for a retro. Version drift needed a version that no metadata held. The retro ran once, before the PR comments arrive | Signals start a run, and context only goes with them. An optional major version in `aisdlc-artifacts`. The retro can run again, and calls the model only on a new signal (DD-32) |

**Smaller points**

| ID | Found | Changed |
|---|---|---|
| T-7 | A feature without a design: stages 2 and 3 and the functional run were not covered. Prefixing chunk IDs would break the eval answer keys. Late documents and changing URLs were not covered | Each case stated; the design's chunk IDs stay as they are (DD-26) |
| T-8 | The Agent Skills format requires `name` to equal the folder name, so `knowledge/<domain>/<topic>/` with the name `integration-s3` is not a valid skill. Nothing said the kit's `knowledge/` is kept away from the CLI's skill loading | Flat folders, `knowledge/<name>/`, checked by lint. `knowledge/` sits beside `plugin/` (sections 4.1 and 4.7) |
| T-9 | References were read with `view`, but the kit is outside the repo, and the read would not be logged | `aisdlc knowledge show <id> --ref <file>` (section 4.3) |
| T-14 | Linked features: nothing said how the home feature reads the other repo's state, how a snapshot becomes a release, or why `precheck` should install | The link records the clone's path, with `needs done` as the fallback. A last task moves to the released version. `install` is its own mechanical step (DD-30) |
| T-17 | The guards row listed `knowledge propose`, which nothing defines. DD-5's list was not updated | Removed. `knowledge waive` and `needs done` added to DD-5's list (section 9) |
| T-18 | Q-041, the parallel enterprise skill library, was not mentioned | Stated, with where it would fit. Left open for the user (section 4.7) |
| T-19 | Quick and `understand` modes were not covered for the technical run and the retro | Stated (DD-27, DD-32) |
| T-20 | Nothing said that a feature with no new input is unchanged | Stated in section 1 |
| T-21 | The first cut had no order | A build order in section 10, where each step leaves a working whole |
| T-22 | A skill matched after the clarifications had no path | It reaches the briefs at once, with no new grilling round by itself (section 4.4) |
| T-23 | The user, in review: "the input could be other work documents, or md files, not just URLs." DD-26 took `.docx` and `.md`, but said so in one line, gave the URL table more room, and made the developer mark every document as functional or technical | Files are now the main case, in a table of what is accepted. Spreadsheets and slides join the first cut, because ingest already has Apache POI. Several files or a folder at once. The kind defaults to `both`. A file already in the repo keeps its origin and hash (DD-26) |
| T-24 | The user, in review: "any changes in UI?" The proposal gave the UI one row, which missed the buttons that DD-5 requires for the new human-only commands, the track and the new answerer on the Q&A screen, the timeline's new stage and badges, and the usage figures of DD-31 | Section 9.1 lists every screen, with what is in the first cut. Two new screens, seven changed ones. Each build step brings its UI part (section 10) |

**Corrections from the second review, 2026-12-14.** A second reviewer checked the reviewed text against the code. Each point was then checked again in the files named, and each holds.

| ID | Found | Changed |
|---|---|---|
| T-25 | Putting each brief's stable parts first cannot save anything. An agent's prompt is one sentence that names a brief file with a random name (`HandOff.java`, `Briefs.java`), so the brief arrives as the result of a file read, behind a file name and a call ID that differ in every run. No order gives two sessions a shared start, and within one session the cache covers the brief already | The reorder is dropped, and with it the extra run of the grilling evals. The cache tokens are still measured. Fixed text in the agent files is a later design, only if the figures show a need (DD-31, rule 8; section 10) |
| T-26 | T-15 said the 1.0.34 SDK does not show a cache lifetime. The first review searched a source copy. The classes in the 1.0.34 jar hold `cacheTtlSeconds`, `cachePolicyTtlSeconds` and `cacheExpiresAt` | The claim is corrected. Whether CLI 1.0.96 fills the fields in is still checked from its session log (DD-31, rule 8) |
| T-27 | The Inputs screen was an upload "as the answers import already does". That import takes one file, and an upload does not carry the file's place on the machine, so a repo file could not keep its origin and hash. The features list row changed a start form that never asked for a design | The screen takes a path, a file or a folder, as the timeline already does for the design. The start form does not change; the change is in the timeline's stage 1 box (section 9.1) |
| T-28 | Nothing said when stage 1 ends. Today it ends once the design is read in. With "at least one input", grilling would start after the first `input add`, and every later document would be a late input, at extra griller runs each | Stage 1 lists the inputs so far until the developer runs `aisdlc input done`, the **Inputs complete** button in the UI. This is one new step for every full or understand feature (DD-26, section 1) |
| T-29 | `help:effective-pom` needs a Maven plugin that `docs api` does not use today. `javap` was taken from "the JDK", but the tool may run on a plain Java runtime without it | The jar follows each POM's `<parent>` and imported BOMs itself, fetched with `dependency:get`. A version it cannot resolve from the chain's properties is marked in the map. `javap` comes from the JDK Maven runs on, and `doctor --probe` checks it (DD-29) |
| T-30 | The plan template's `Requirements` line takes FR IDs only. `tech-lead` was added to the export, but the three answerers are also written out in the clarifications template, in seven brief templates and in the two builder agent files | Both are in the Templates and Agents rows (section 9) |
| T-31 | Wording: "a file and work-kind rule" survived T-2; quick mode said "a technical document" although the kind defaults to `both`; a blank line split the first-cut table, so the UI row had no header; the guards row held a review note about `knowledge propose` | Each corrected in place |

**From the user's answers, 2026-12-14**

| ID | Found | Changed |
|---|---|---|
| T-32 | Asked about Q-041, the user said the enterprise effort is still going on, that the team kit's knowledge folder could be adopted as the knowledge framework, and to make it scalable. The first cut read the team kit only, with an enterprise level left for later | Several knowledge sources in the first cut: the team kit and knowledge-only repos, cloned and held at a release tag as the team kit is; unique IDs across sources; each skill's source and owner; every source's commit in the brief; one catalogue built at `setup` and `update`. A knowledge repo stands alone, so another group can adopt the format and the lint without the workflow (section 4.7, sections 9 and 10) |

**A last pass, 2026-12-14: what T-25 to T-32 touched elsewhere.** The whole text was read again for effects on other sections, and for anything that would be awkward to use.

| ID | Found | Changed |
|---|---|---|
| T-33 | • With one path field for any file, the UI could not tell the design from an extra document.<br>• A folder as input had no rules: subfolders, files of other formats, names.<br>• A wrong input or note could not be taken back, which a folder or a typed path makes likely.<br>• Nothing said who runs `input done` in the CLI, or when the dependency map is built now that stage 1 waits for a person.<br>• Quick mode has no moment set aside for adding notes.<br>• Sources: the order behind "listed first" was not defined, and with the team kit first a team could take over a shared skill by ID, against DD-13. The `knowledge.replace` example used an ID that breaks the ID form. A bad release of a shared source had no rule. Retro suggestions still went "to the team kit's repo".<br>• The existing stage 1 tests and the eval harness assume stage 1 ends by itself | Each stated where it belongs: the design keeps its own command and field; folder rules, names and quoted paths; `input remove` and `note withdraw`; the main session runs `input done`, and the map follows it; a line for quick mode (DD-26). Listed sources come before the team kit; a bad release keeps the old tag, and a further source that breaks a safety rule at first setup is left out with a warning (section 4.7). Suggestions go to the skill's own source (DD-32). Tests and harness in section 9; the screens in section 9.1 |

**From the second reviewer's check of the last pass, 2026-12-14**

| ID | Found | Changed |
|---|---|---|
| T-34 | • The CLI had no instructions for ending stage 1. The driver rules say to end the turn on a `human` answer and not to run the command (`drive.md`), and `/aisdlc:ingest` only asks for a `.docx` path.<br>• Quick mode never built the dependency map, because the map was tied to the end of stage 1.<br>• Wording: "no new clone step" although `setup` now clones each source; quick mode's inputs said notes only; "the team's microskills" and "the team owns the kit" although a source can be shared; lint was listed at `setup` but relied on at `update` too | `/aisdlc:ingest` becomes the stage 1 skill, and the driver rules get a `gather-inputs` action (DD-26, section 9). In quick mode the map is built just before the short plan (DD-29). Each wording slip corrected in place. The reviewer also agreed with T-33's two choices: a shared source that breaks a safety rule is left out with a warning, and `input remove` and `note withdraw` stay |

**Checked and found right:** the stage numbers (5 is the clarifications record, 11 is Finish); the three answerers of today; every brief inlining every instruction file; the task ID in each brief's first line; `guard-shell` refusing git's remote commands; `setup` taking the kit at its latest release tag; the cache prices and the 54% share (1c B-21); D-061, D-063 and D-067 as cited.
