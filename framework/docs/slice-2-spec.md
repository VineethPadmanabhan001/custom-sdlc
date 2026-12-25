# Slice 2 build specification

Source of truth: `../../design.md` (approved; DD-1 to DD-32, with section 14 holding DD-26 to DD-32 and section 15 their review log) and `../../decisions.md` (D-070 to D-078 are the user's choices for this slice). This file extends `slice-1a-spec.md`, `slice-1b-spec.md` and `slice-1c-spec.md`. Every rule and agreement there still holds unless a section here changes it by name. Where this file and the design disagree, the design wins; tell the lead.

Choices the design leaves open carry an ID where this file makes them. The IDs go on from 1c's: O-96 and up. Section 18 lists each one with its resolution. Agreements made during the build are C-1 and up (section 20).

**Slice 2 delivers** (design section 14.10, in its build order):
1. **Inputs and the two requirement tracks** (DD-26, DD-27): extra documents, URLs on the allow list, developer notes, `input done`, the technical griller run, TRs, the `tech-lead` answerer, and their checks.
2. **The context measures** (DD-31): brief sizes and cache tokens, measured and shown; a cap on instruction files.
3. **The knowledge base** (DD-28): microskills from several sources, the catalogue, lint, the four layers, waivers, the five samples.
4. **The dependency map** (DD-29): Maven's graph under the internal prefix, sources or signatures, `deps show` and `deps find`.
5. **The retro** (DD-32): stage 12, the evidence, "no evidence, no run", the griller's flags.
6. **Linked features** (DD-30): `start --linked-to`, `Needs`, `needs done`, the `install` step.

Each step builds its own part of the UI (design section 14.9.1), and ends with the full test suite green and a commit.

**Done when:** section 17.

## 1. Rules for every builder

All 1a, 1b and 1c rules hold. Added for slice 2:
- **No model calls, at all.** The laptop's Copilot credits are used up until 2027-01-01. Nothing in this slice runs an eval, the parity gate, `doctor --probe --allow-model-calls`, the UI run or any other model call. Every new mechanism is tested with the fake engine, fake agents (`StoryAgents`, `Fakes`) and plain unit tests. The model checks are listed in section 13.3, and wait.
- **The Copilot CLI:** if a check needs the CLI itself (with no prompt), use the laptop's pinned copy of CLI 1.0.96, never the `copilot` on the PATH (B-24).
- **No new library.** Every reader uses what the build already has: Apache POI 5.4.0 (`poi-ooxml` holds XSSF and XSLF), `aisdlc.docs.HtmlText`, Jackson and SnakeYAML. PDF (Apache PDFBox) is not in this slice (D-076).
- **Warn, never block.** Every new check warns (an exit check that `advance` reports and an override passes; a `check plan` warning; a line in a step answer). Only the cases design section 14 names may refuse: `input done` with no source; a format that is not accepted; a URL off the allow list; a safety rule in a team kit at a first `setup`; and the human-only commands' usual rules.
- **The two hard limits stay** (D-015, D-036): no agent merges or deploys; no network traffic beyond the allowed hosts. `input add <url>` fetches only through `docs web`'s allow list. Knowledge sources and linked repos are cloned only from the configured ADO organisation. `deps map` talks only to Maven (the mirror).
- **Human-only commands** (DD-5): `knowledge waive` and `needs done` join `GuardRules.HUMAN_ONLY_COMMANDS`, `HumanActions`, the UI buttons and the permission handler's refusals. `input add`, `input remove`, `input done`, `note add` and `note withdraw` are the developer's commands, like `ingest`: not human-only, and not among any agent's commands, so `guard-shell` refuses them during an agent step.
- **Plain English.** Every new or changed file a model reads (agents, skills, brief templates, the microskill template and samples, instruction files) passes `lint-writing` at 80% or more (D-067). `BriefTemplatesTest` and `lint-kit` already enforce it for briefs and the plugin; a new test covers the samples and the template.
- **A feature with no new input runs as it does today** (design section 14.1, T-20). With no notes, no extra documents, no microskill and no `deps.internalGroups`, the briefs of the griller, the planner, the builder and the reviewer render byte for byte as before slice 2, apart from the new `tech-lead` answerer line. A test renders each brief for such a feature and compares it with the text the 1c templates gave (section 13.2).
- **Files are written only through the jar's classes.** New writers: `InputService`, `NoteService`, `KnowledgeWaivers`, `RetroService`, `DepsMap`. Controllers never write files themselves (1c rule).
- **No estimates and no timelines** in this file, the journal or a report.
- **Builds put their temp files on D:.** Set `TMP` and `TEMP` to a folder on drive D:, one per package, for every Maven run (drive C: is nearly full). Never `mvn install` while another builder runs: use `-pl <module> -am verify`.

## 2. Layout and ownership

```text
framework/
  pom.xml                       + aisdlc-knowledge, aisdlc-deps modules                         WP43, WP53, WP60
  aisdlc-core/                  + Paths, FeatureState (inputs, knowledge, retro, link), defaults  WP43
  aisdlc-ingest/                + readers (md, txt, html, xlsx, pptx), InputService, InputModel   WP44
  aisdlc-questions/             + track, tech-lead, note refs, source-prefixed chunk IDs; TRs in
                                  ClarificationsDoc and ClarificationsCheck                         WP46
  aisdlc-plan/                  + TR coverage; Uses, Needs keys; warnings; Kind scaffold          WP47, WP55, WP65
  aisdlc-engine/                + NoteService, input/note commands, Gather inputs (stage 1), the
                                  technical run, quick technical run, brief measures, knowledge
                                  layers, gap check, waivers, retro stage, Needs and install       WP45, WP47, WP52, WP55, WP63, WP65
  aisdlc-guard/                 + jar-owned notes.md and inputs/; agent commands; human-only      WP48, WP55, WP60, WP63, WP65
  aisdlc-knowledge/       NEW   microskill parser, catalogue, sources, matching, find, show       WP53
  aisdlc-lint/                  + knowledge rules, --strict, instruction cap                      WP52, WP54
  aisdlc-install/               + knowledge sources at setup and update, catalogue, doctor        WP56
  aisdlc-deps/            NEW   dependency map, cache, show, find                                 WP60
  aisdlc-probe/                 + check 19 (internal POMs, sources jars, javap)                   WP61
  aisdlc-report/                + brief sizes and cache tokens in the measures; skills in PR text WP52, WP57
  aisdlc-runner/                + nothing new beyond the engine's answers (DD-19)                  —
  aisdlc-ui/                    + Inputs and Retro screens; changes to seven screens              WP50, WP52, WP58, WP62, WP64, WP66
  aisdlc-evals/                 + the technical track scored apart; input done in the harness     WP51, WP59
  platform/
    templates/briefs/           + grill-technical, quick-technical, retro; tech-lead in seven     WP49, WP57, WP63
    templates/clarifications.md + Technical requirements, Knowledge applied                       WP49, WP57
    templates/plan.md           + TR IDs in Requirements; Uses; Needs                             WP49, WP57, WP65
    templates/microskill/       NEW the microskill template                                       WP57
    samples/team-kit/knowledge/ NEW the five sample microskills                                   WP57
    plugin/agents/              + griller technical passes; planner Uses; builder Must; reviewer
                                  Must; retro (NEW); tech-lead in griller and both builders        WP49, WP57, WP63
    plugin/skills/              ingest (the stage 1 skill), deps (NEW), retro (NEW); drive.md
                                  gather-inputs                                                    WP49, WP62, WP63
  evals/                        + input done in the workspace scripts; technical seeds and keys   WP51, WP59
```

**Module dependencies (new edges only):** `ingest` <- `docs` (for `HtmlText`); `knowledge` <- `core`; `lint` <- `knowledge`; `engine` <- `knowledge`, `deps`; `install` <- `knowledge`; `deps` <- `core`, `docs`; `probe` <- `deps`. The tool jar still holds no SDK and no Spring.

**Shared files have one owner per step:** the package named first in each step (WP43 for step 1) writes every POM change of that step.

## 3. Paths and names

New paths. WP43 adds a method to `aisdlc.core.Paths` or `UserHome` for each.

| What | Path | Written by |
|---|---|---|
| An extra document | `docs/aisdlc/<f>/inputs/<name>/`: `manifest.json`, `text.md` (the whole text), `chunks/<slug>.md`, `images/` | `InputService` only |
| Developer notes | `docs/aisdlc/<f>/notes.md` | `NoteService` only |
| The griller's knowledge flags | `docs/aisdlc/<f>/knowledge-flags.json` | the griller (technical run), checked by the jar |
| The dependency map | `.aisdlc/local/deps.md` and `.aisdlc/local/deps.json` | `DepsMap` |
| The knowledge read log | `.aisdlc/local/knowledge/reads.jsonl` | `knowledge find`, `knowledge show` |
| Retro report | `.aisdlc/local/retro/<f>.md` and `<f>.json` | `RetroService` |
| Retro suggestions from the agent | `docs/aisdlc/<f>/retro-suggestions.json` (read and deleted by `retro suggest`) | the retro agent |
| Knowledge sources | `<user home>\knowledge\<source-name>\` (a git clone at a release tag) | `setup`, `update` |
| The catalogue | `<user home>\knowledge\catalogue.json` | `setup`, `update` |
| The derived dependency cache | `<user home>\cache\deps\<g>\<a>\<v>\` (unpacked sources or `signatures.txt`) | `DepsMap` |

- **Chunk IDs of an extra source** (T-7): `<name>/<slug>`, where `<slug>` is the ID within the source (1a's rules: `[a-z0-9-]`, at most 60 characters) and `<name>` the source's name. The design's chunk IDs stay unprefixed.
- **Source names** (O-99): `[a-z0-9][a-z0-9-]*`, at most 40 characters; `design` is reserved.
- **Note IDs:** `DN-001` and up, never reused.
- **TR IDs:** `TR-01` and up, as FR IDs.
- **Microskill IDs:** `<domain>.<topic>`, each part `[a-z0-9]+(-[a-z0-9]+)*`; the folder and the `name` are the ID with `-` in place of the dot (T-8).

## 4. Configuration

New keys, in `defaults.yaml` and `platform.yaml` (WP43 for all steps, so later packages edit no configuration file):

```yaml
inputs:
  maxFileMb: 20                 # a larger file is refused
  txtSplitLines: 200            # a .txt longer than this is split at blank lines (O-100)
briefs:
  maxChars: 60000               # a larger brief gives a warning (DD-31 rule 4)
knowledge:
  sources: []                   # [{ name: shared, url: https://dev.azure.com/<org>/<project>/_git/<repo> }]
  replace: {}                   # { errors.exception-handling: errors.exception-handling-team-x }
deps:
  internalGroups: []            # ["com.acme."]
  maxDepth: 4
  maxArtifacts: 40
  api: auto                     # auto | sources | signatures; doctor --probe check 19 writes it (DD-25)
agents:
  retro: aisdlc:retro
models:
  agents: { retro: standard }   # platform.yaml only (D-058)
```

- `knowledge.sources` and `knowledge.replace` are team-level keys: set once in the team kit's `team.yaml` configuration, or in the platform. A repo may not set them (they decide which instructions reach agents).
- `deps.api` is platform-level (the probe layer writes it). `deps.internalGroups`, `deps.maxDepth` and `deps.maxArtifacts` may be set at any level.
- `briefs.maxChars` and `inputs.*` may be set at any level.

## 5. Step 1: inputs beyond the design (DD-26)

### 5.1 Commands

| Command | Who | What |
|---|---|---|
| `aisdlc input add <file\|folder\|url>... [--kind functional\|technical\|both] [--name <n>] [--feature <f>]` | developer (not agents) | One source per file. A folder gives its top-level files. Ends with the lists of what was added and what was skipped, with the reason |
| `aisdlc input remove <name> [--feature <f>]` | developer | Removes a source; marks what is traced to it stale |
| `aisdlc input list [--feature <f>] [--json]` | anyone, agents included | The sources: name, kind, format, origin, chunks, "changed since it was added" |
| `aisdlc input done [--feature <f>]` | developer | Ends stage 1 (records `inputs.doneAt`) |
| `aisdlc note add --from <file> [--feature <f>]` | developer | Reads the text (inside the feature folder), deletes the file, appends DN-n to `notes.md` |
| `aisdlc note withdraw <DN-id> --reason <text> [--feature <f>]` | developer | Marks the note withdrawn; marks what is traced to it stale |
| `aisdlc note list [--feature <f>] [--json]` | anyone | The notes and their status |

- **Paths pasted with quotes** are accepted: a leading and trailing `"` or `'` is removed before the path is read.
- `input add` and `note add` work at any stage after `start`. After stage 5's lock they are late inputs (section 5.6).
- `--name` is for a single file. `--kind` applies to every file of one command. The default kind is `both`.
- `input list` and `note list` read only; they are agent commands (griller, planner), so an agent can see the sources.

### 5.2 Formats (D-076; O-100 to O-104)

Each reader returns the ingest module's `Doc` (blocks and images), so chunking, IDs, re-ingest and the manifest are the design's code (DD-12).

| Format | Reader | Chunks |
|---|---|---|
| `.docx` | `DocxReader` (today's) | At headings 1 to 3, as the design |
| `.md` | `MarkdownReader` (new): ATX headings, fenced code kept whole, pipe tables as `Doc.Table`, the rest as paragraphs (raw Markdown kept) | At headings 1 to 3 |
| `.txt` | `TextReader` (new) | One chunk, `text`; when longer than `inputs.txtSplitLines` lines, parts of at most that many lines, cut at a blank line, with IDs `part-1`, `part-2`... and headings "Part 1"... |
| `.html`, `.htm` | `HtmlReader` (new): `<h1>` to `<h3>` become headings, the text between them through `HtmlText.toText`; `<table>` rows as a `Doc.Table` | At headings 1 to 3 |
| `.xlsx` | `SheetReader` (new, XSSF) | One chunk per sheet (heading: the sheet name), holding one table: the first non-empty row is the header, rows keyed by the first column (DD-12), cell text through POI's `DataFormatter`; empty rows skipped |
| `.pptx` | `SlidesReader` (new, XSLF) | One chunk per slide (heading: `Slide <n>: <title>`, or `Slide <n>`), with its text paragraphs, then `Notes:` and the notes text. Pictures become images needing a description |
| `.doc`, `.xls`, `.ppt`, `.pdf`, anything else | — | Refused: "save it as .docx, .xlsx, .pptx, .md or .txt and add it again". In a folder, skipped with that reason |

### 5.3 A source on disk

`inputs/<name>/manifest.json` is the design's `Manifest` with four more fields, written only for an extra source (absent from the design's manifest, which stays byte for byte as today):

```json
{ "schema": 1, "name": "interface-agreement", "kind": "both", "format": "docx",
  "origin": { "path": "C:\\work\\IA-12.docx", "repoPath": null, "url": null, "sha256": "...", "addedAt": "...", "fetchedAt": null },
  "source": { "fileName": "IA-12.docx", "sha256": "..." }, "ingestedAt": "...", "chunks": [ ... ], "removedChunks": [], "images": [] }
```

- `origin.repoPath` is the path relative to the repo root when the file is inside the repo (forward slashes), else null. `status` shows "changed since it was added" when the file at `origin.path` now has another SHA-256 (or is gone: "no longer at its path").
- **Adding a source again** (same file, or `--name` of an existing source) is a re-ingest of that source: chunks keep their IDs where the text matches (DD-12), and changed or removed chunks mark their questions stale (section 5.6).
- **A URL** (O-105): `docs web`'s allow list decides. On the list: fetched once through `DocsWeb`, kept as the source `text.md` of format `url` (one chunk per `#`/`##`/`###` heading of the fetched text, or one chunk), with `origin.url` and `fetchedAt`. `dev.azure.com`: refused, "while the ADO adapter is a stub, export the page and add the file". Anything else: refused, "save the page (Word export, or save as HTML) and add the file"; nothing is kept.
- The state records each add and remove in its history (`input.added`, `input.removed`), and `inputs.hashes`: the SHA-256 of each `manifest.json` and of `notes.md` as the jar last wrote them (section 5.7).

### 5.4 Notes

`notes.md` is written only by `NoteService`:

```markdown
# Notes: <feature>

The developer's own direction. Written only by the jar (aisdlc note add). A note is never edited: a wrong one is withdrawn, and a new one replaces it.

## DN-001
- Added: 2026-12-14T10:02:11Z
- Source: developer, in chat
- Status: active

This function becomes a utility project, with its own naming convention, in a separate repo.
```

- `Source` is `developer, in chat` for `note add` (as `questions answer`, DD-5), and `developer, in the UI` for the UI's notes box.
- A withdrawn note's status line is `withdrawn 2026-12-14T11:00:00Z: <reason>`. Its text stays.
- The text is kept as given (a byte-order mark and trailing line breaks dropped; CRLF becomes LF). An empty text is refused.

### 5.5 Stage 1, "Gather inputs" (T-28, D-077)

- The stage keeps its number and its configuration key (`checks.ingest.blocking`). Its display name becomes "Gather inputs"; `Stages.name(1)` stays `ingest` for the history and the configuration (O-96).
- **`decide`:**
  1. With `inputs.doneAt` set: (step 4) the dependency map when due (section 9.4); then `done`: "Stage 1 (gather inputs) is done: <n> source(s)."
  2. Otherwise `human`, action `gather-inputs`, with the inputs so far and the commands: `aisdlc ingest <design.docx>`, `aisdlc input add <file|folder|url> [--kind ...]`, `aisdlc note add --from <file>`, and the one that ends the stage, `aisdlc input done`.
- **`input done`** refuses with "add an input first" when the feature has no design, no extra source and no active note. In quick mode it says quick mode has no stage 1, and changes nothing (exit 0). After stage 1 it says so, and changes nothing.
- **Exit check (warns):** no source; `input done` not run ("the developer has not said the inputs are complete"); the design's own checks when a design exists (today's); each extra source's chunk files against its manifest.
- **Without a design** (T-7): stage 3's `decide` answers `done` "no design mapping table" when `design/manifest.json` is missing, and runs no contract check; its exit check passes. The timeline shows the badge.

### 5.6 Taking inputs back, and late inputs (T-33)

- **`input remove`** deletes `inputs/<name>/`. Questions whose chunk references name a chunk of that source become `stale`, as for a removed design chunk (DD-12). It is recorded as `input.removed`.
- **`note withdraw`** marks the note withdrawn; questions whose `refs.notes` name it become `stale`.
- **Re-adding a source** marks the questions of its changed and removed chunks stale (`StaleSync` generalised to every source).
- **Before stage 5's lock,** the griller's next round sees the change: a source added or changed, or a note added, gives its track new work (section 6.3).
- **After stage 5's lock** (a late input, O-107): the jar raises one developer question for each late change, through `RaisedQuestions` (non-blocking, `track` by the source's kind, `technical` for a note): "Note DN-004 was added after the clarifications were locked: <first line>. Does it change what is built?", recommended "Yes: update the record and the plan where it applies." Its answer takes the late-answer path that exists (DD-11, DD-20): a short griller run, then a revise run if the answer differs. Nothing else blocks.

### 5.7 Jar-owned and watched (T-6, T-35)

- `guard-files` denies an agent's edit, create or shell write to `docs/aisdlc/<f>/notes.md` and to anything under `docs/aisdlc/<f>/inputs/`, in both guard forms (`JAR_FILE_PATH`, `JAR_OWNED_TEXT` and their PowerShell twins), with new test vectors.
- **Watched as the locked documents are** (DD-20, T-35): the jar keeps the SHA-256 of `notes.md` and of each `inputs/<name>/manifest.json` and chunk file as it last wrote them (`inputs.hashes` in the state). A `StepInterceptor` (`InputWatch`, after `DocumentLocks`) compares them before each step; a difference answers `stop` `hand-edit`, naming the file, with two ways on: restore it with git, or `aisdlc state accept-edit <file> --reason <why>` (human-only, as today), which records the new hash. `check state` reports the same differences.

## 6. Step 1: two requirement tracks (DD-27)

### 6.1 Questions

- **`track`:** `functional` or `technical`, on every question (`Question.track`, `NewQuestion.track`). A question file without it reads as `functional`. `questions add` takes `"track"` in the JSON and defaults to `functional`.
- **`tech-lead`:** a fourth answerer (`Question.TECH_LEAD`). It is external, like `ba` and `api-designer`: exported, imported, answered for in the UI.
- **References:** `refs.chunks` accepts `<name>/<slug>` as well as a design chunk ID; `refs.notes` (new) holds `DN-` IDs. `questions add` takes `"notes"`.
- `questions.md`, the export and the UI show the track.

### 6.2 The technical run

- **Technical sources:** active notes; extra documents of kind `technical` or `both`; (step 3) the microskills the rules match for the feature; (step 4) the dependency map, as context for check 5.
- **Functional sources:** the design; extra documents of kind `functional` or `both`.
- **A grilling round** runs the functional run, then the technical run, each only when it is due (6.3). Each is one `agent` answer (`aisdlc:griller`), on its own brief, in a fresh context (DD-3).
  - The functional run is brief `grill-round`, unchanged. Extra functional and `both` documents add one optional section (the chunk index), rendered only when such documents exist (section 1's byte-for-byte rule).
  - The technical run is brief `grill-technical` (new): the notes in full, the chunk index of each technical and `both` document, the design's chunk index, the questions of the functional track (all of them, so it asks none again), the answered technical questions, and (steps 3 and 4) the matched skills' `Questions` sections and the dependency map's path.
- **Round bookkeeping:** `grill.round` counts rounds as today; each run records `grill.round.completed` with `track` in its detail. A round is complete when every due run of it has reported. `questions add` in a technical run sets `track: technical` on every question it adds, whatever the file says (the jar knows which run is open).

### 6.3 Which track runs (T-5, D-074; O-108)

- **Round 1:** the functional run when a functional source exists; the technical run when a technical source exists. With neither, stage 4 answers `done` "nothing to grill" (a feature can then go on from notes alone, through quick mode or a skip, as today).
- **A later round** starts when today's rule holds (answers since the last round, rounds left), or when a source changed. In it, a track runs only when it has:
  - a question of its track answered since its own last run; or
  - a new or changed source of its track since its own last run (a note added or withdrawn, a source added, re-added or removed).
- "An open blocking question" in DD-27's list is read as a blocking question of the track whose answer has arrived but whose status is not set yet, which the first condition already covers (O-108). A track whose only open item waits on someone else does not run: that is what makes a round waiting on the BA cost one griller run.
- `grill.maxRounds` counts rounds, not runs.

### 6.4 The clarifications record

`templates/clarifications.md` gains, after `## Requirements`:

```markdown
## Technical requirements

One item for each technical requirement. Write `None.` when the feature has no technical source.

### TR-01: EXAMPLE, replace this item
- Statement: What must hold, in one or two sentences.
- Source: DN-001 | <source>/<chunk> | skill <id> | dependency <group:artifact>
- Status: agreed | assumption | open
- Answerer: developer | ba | api-designer | tech-lead
- Questions: GQ-007 (when a question settled it)
- Repo: (only when the work belongs in another repo)
```

- `ClarificationsDoc` parses `### TR-nn:` items (kind `T`) and `## Technical requirements`.
- **Checks** (`ClarificationsCheck`, stage 5's exit check; they apply only when the feature has a technical source, so a feature with none is checked as today):
  - the section exists; every TR has a `Source`, a `Status` of `agreed`, `assumption` or `open`, and an `Answerer` when its status is not `agreed`;
  - every active note is named by some TR's `Source` (`note-untraced`), or was withdrawn (the developer's rejection, O-106);
  - a TR's `Source` that names a withdrawn note, or a removed source, is `tr-stale`.
- `Answerer:` in the template lists `tech-lead` (T-30).

### 6.5 The plan

- `templates/plan.md`: the `Requirements` key takes `FR`, `TR` and `QR` IDs (T-30).
- `check plan`: every TR is covered by a task or listed in `## Deferred and waived`, as for FRs (`requirement-uncovered`, `requirement-unknown`). A TR with a `Repo` is not this plan's to cover (step 6), and is skipped.
- `PlanCheck.Result` gains `warnings` (O-109): checks that only warn (steps 3 and 6) go there, never into `failures`. So they never start a planner retry, never fail a revise run (D-068 (4)), and `state advance` lists them without needing an override.

### 6.6 Quick mode (DD-27; O-113)

- Quick mode has no stage 4, so there is no grilling round. When the feature has a technical source (an active note, or a document of kind `technical` or `both`), stage 6 runs one **quick technical run** before the planner, and again after a technical source changes: brief `quick-technical`, agent `aisdlc:griller`.
- It writes `clarifications.md` with only the title and `## Technical requirements`, and asks nothing. A point the inputs leave open becomes a TR with status `assumption` (the recommended answer) or `open`. The plan PR shows them.
- The jar then checks the section (6.4's checks); a failure gives one more run, then `stop`.
- The planner covers `QR-01` and every TR.
- Without a technical source, quick mode runs as today (D-074).

### 6.7 Templates, agents and skills (T-30, T-34)

- `tech-lead` joins the answerer list in the seven brief templates that list it (`build-task`, `grill-round`, `late-answer`, `phase-fix`, `plan-revise`, `plan`, `review-fix`), in `questions-export.md`, in `clarifications.md`, and in three agent files: `griller`, `builder` and `builder-opus` (the design names two; the griller's file lists them too, section 19, item 2).
- `griller.agent.md` gains "## Technical run": the five checks of DD-27 (each note complete enough to build; each matched skill's questions as prompts; skills against the design; notes against skills; TRs against the dependency map), "a skill's question is a prompt, not a question to pass on", and when to write a flag (step 5).
- `planner.agent.md`: TRs are requirements; cover each or defer it.
- `/aisdlc:ingest` becomes the stage 1 skill: it takes the design's path, other files or a folder (with a kind), URLs and notes (written to `docs/aisdlc/<f>/note.txt` first, then `note add --from`), and runs `aisdlc input done` only when the developer says the inputs are complete.
- `drive.md` gains the `gather-inputs` action: "Stage 1 waits for the developer's inputs. Tell them to type /aisdlc:ingest. End your turn."

### 6.8 UI (step 1's part of section 14.9.1)

- **Inputs** (new, `/r/{repo}/f/{feature}/inputs`): one list of the design, each extra source and each note, with kind, format, origin, chunk count and "changed since it was added"; **Remove** on a source; **Withdraw** on a note (with a reason). Forms: the design's path (as the timeline's); **Add a file or folder** (a path and the kind, `both` by default); **Add a URL**; **Add a note** (a text box). Each refusal shows its message (422). Every action is confirmed on the server (B-12).
- **Timeline:** stage 1 reads "Gather inputs". Its box keeps the design path field, now optional; lists the inputs so far; links to the Inputs screen; has the **Inputs complete** button (`input done`). The badge "no design mapping table" at stage 3. Each grilling round shows which tracks ran.
- **Grilling Q&A:** each question shows its track, with a filter (all, functional, technical); `tech-lead` in **Answer for** and in the export.
- **Review page, `clarifications.md`:** the TR items are blocks like any other (B-9's `DocBlocks` reads `### TR-01:` as an item).
- `HumanActions` gains `inputAdd`, `inputRemove`, `inputDone`, `noteAdd` (source `developer, in the UI`) and `noteWithdraw`.

## 7. Step 2: the context measures (DD-31)

- **Brief sizes.** `StepContext.agent` reads the brief it hands out and records `briefChars` and `briefLines` in the step's data and its `step.issued` history detail. Over `briefs.maxChars`, the answer's message gains one line ("the brief is <n> characters, over briefs.maxChars <m>") and the history records `brief.large`. Nothing refuses.
- **The measures** (`aisdlc report --measures`): a `briefs` block per stage: `{ runs, totalChars, maxChars }`; and a `usage` block per stage from `.aisdlc/local/usage/<f>.jsonl` (UI runs): `inputTokens`, `outputTokens`, `cacheReadTokens`, `cacheWriteTokens`, `aiCredits`. Terminal runs are not in the measures (their session logs are read by the usage page only, best effort, O-79).
- **The usage page:** a brief-size table per stage (from the state's history), and cache read and write tokens per step beside premium requests and AI credits.
- **The cache lifetime fields** (T-26): read the session logs already on the laptop (`~/.copilot/session-state/*/events.jsonl`, no new run) for `cacheTtlSeconds`, `cachePolicyTtlSeconds` and `cacheExpiresAt`; record what CLI 1.0.96 writes. `UsageRecorder` keeps the fields in the usage line when present. **Found:** CLI 1.0.96 writes `cacheTtlSeconds` (always 300) and `cacheExpiresAt` under `data.usage` of every `session.usage_record` event (114 of 114 sessions with usage), and never `cachePolicyTtlSeconds`; CLI 1.0.112 writes all three. Whether the SDK's `assistant.usage` events carry them is deferred (13.3, item 10). `UsageRecorder` reads them at the event's top level or under `usage`, and keeps the last values reported.
- **`lint-kit` caps each instruction file** (rule 4): code `instructions-budget`, a warning over 150 lines (O-110). The platform's two files are 75 lines together.
- The briefs keep their order (D-078).

## 8. Step 3: the knowledge base (DD-28)

### 8.1 The module `aisdlc-knowledge`

- **`Microskill`:** parsed from `SKILL.md`: front matter (`name`, `description`, `metadata.aisdlc-id`, `-kind`, `-aliases`, `-artifacts`, `-requires`, `-when-operations`, `-when-files`, `-when-code`, `-owner`, `-sample`), the sections (`Use when`, `Questions`, `Must`, `How`, `Check`, `References`), the `Must` rules (`M1.`, `M2.`... numbered lines), the reference files.
- **`KnowledgeSource`:** a name, a folder (`<root>/knowledge/`), its commit, and its order. The team kit is `team`, last.
- **`Catalogue`:** one JSON file over all sources (`<user home>\knowledge\catalogue.json`): for each skill its ID, name, source, owner, description, aliases, artifacts, requires, when-rules, the SHA-256 of its `SKILL.md`, its folder; the skills left out with the reason; each source's commit. Built at `setup` and `update`. When the file is missing (a test, a machine with no `setup` yet), `Catalogue.scan(sources)` builds it in memory from the located sources.
- **Unique IDs** (DD-13): the same ID or folder in two sources is a structure failure; the earlier source wins; both are named in the warning. `knowledge.replace` maps an ID to a replacement ID; the replaced skill is left out, recorded as replaced.
- **`requires`:** the whole chain is followed; a cycle or a missing ID is a structure failure.
- **`SectionCutter`:** a skill's card (level 1: ID, description, `Use when`, `requires`), and any one section (level 2).
- **`KnowledgeFind`:** a plain word search over ID, description and aliases; every word must match; results ranked by matches; at most 10 cards.
- **`Matcher`** (layer 1; T-1, T-4): names and aliases match as a whole word or phrase, case ignored; artifacts match `group:artifact` (and the major version when the skill names one); `aisdlc-when-operations: any` matches a task that names an operation; `aisdlc-when-files` globs match plain paths (no `*` in the task's path) and the real diff; `aisdlc-when-code` tokens match the diff's added lines.

### 8.2 Commands

| Command | Who | What |
|---|---|---|
| `aisdlc knowledge find <words> [--json]` | agents and people | Cards of the best matches; logged |
| `aisdlc knowledge show <id> [--section use-when\|questions\|must\|how\|check\|references] [--ref <file>] [--json]` | agents and people | A card, a section, or one reference file; logged |
| `aisdlc knowledge list [--json]` | people | The catalogue: ID, source, owner, left-out skills |
| `aisdlc knowledge waive <id> --reason <text> [--task <task>] [--rule <Mn>]` | human-only (DD-5) | A waiver for the feature, one task, or one rule |
| `aisdlc knowledge matches [--json]` | people | The feature's rule matches and each task's, with where they came from |

### 8.3 The four layers (section 14.4.4)

1. **Rules, run by the jar.**
   - **Feature matches** at two moments: before the first grilling round (inputs: the design, the extra documents, the notes; the service's POM; the dependency map), and before the planner (the same, plus the TRs). Stored in the state (`knowledge.applied`: id, source, matched by, where). The technical run's brief gets their `Questions`, with the chain of `requires`.
   - **Task matches** once the plan exists: a TR whose `Source` is `skill <id>`; `aisdlc-when-operations` for a task with `Operations`; `aisdlc-when-files` against a task's plain paths.
   - **Each brief is built from the jar's own result:** rule matches + the planner's `Uses` − waivers.
2. **The planner's `Uses`:** a task key, `Uses: concurrency.parallel-calls (three calls run side by side), ...`. The planner gets the cards of the feature matches, and may run `knowledge find`.
3. **The builder's lookups:** `knowledge find` and `show`, logged with the step.
4. **Checked afterwards:** at hand-back the jar matches file and code rules against the task's diff (the changed paths and the added lines). A skill that matches and was not in the brief is a **knowledge gap**: recorded (`knowledge.gaps`), named in the next answer's message, in the review brief (its `Must` and `Check`) and in the audit report. It only warns.

- **`check plan` warnings** (O-109): `uses-missing-match` (a task's `Uses` lacks one of its rule matches), `uses-unknown` (an ID not in the catalogue), `applied-unused` (a skill in `## Knowledge applied` that no task uses and nobody waived).
- **The clarifications record** gains `## Knowledge applied`: one line per skill, `- <id> (<source>): <where it matched>`. The griller writes it from the list its brief gives. Stage 5's exit check warns about a matched skill the section leaves out (`knowledge-unlisted`), only when the feature has matches.
- **Review:** the reviewer's brief carries the `Must` and `Check` of every skill its phase used and every gap skill. A breach is an ordinary finding citing the rule: `aisdlc review record ... --rule <id>:<Mn>`. The fix brief carries that skill's `Must` and `How`. A waiver of that rule (`--task --rule`) closes the finding (D-073).
- **New knowledge after the clarifications** (T-22): the briefs of the tasks it matches carry it at once; `status` and the timeline show "new knowledge since the clarifications".
- **The kit commit:** every brief that carries knowledge ends with a line per source drawn from: `<source> at <commit>`. The audit report lists them. A rule whose skill changed between a task's build and its review is marked "changed since the build" in the review brief (T-12).

### 8.4 Lint (section 14.4.7; D-072; O-111)

`lint-kit` checks every `knowledge/` folder: a team kit's, and a knowledge-only repo (a root with `knowledge/` and no `plugin/`).

| Group | Codes | Effect at `setup` and `update` | `--strict` |
|---|---|---|---|
| Safety | `knowledge-file-type` (only `md`, `txt`, `json`, `yaml`, `yml`, `csv`), `knowledge-script` (scripts, hooks, MCP servers) | team kit: as today's kit safety rules; a further source: left out whole, with a warning | fail |
| Structure | `knowledge-section`, `knowledge-id`, `knowledge-duplicate`, `knowledge-requires`, `knowledge-cycle`, `knowledge-must-check` | that skill, and any skill that requires it, left out of the catalogue, with a warning | fail |
| Quality | `knowledge-size` (Use when ≤ 3 lines, Questions ≤ 8, Must ≤ 12 rules, the file ≤ 100 lines), `knowledge-alias` (an everyday word), `writing` | warning; the skill is used | fail |

`--strict` makes every finding a failure, for a source's own pipeline.

### 8.5 Sources at setup and update (section 14.4.7)

- `setup` and `update` clone each `knowledge.sources` repo into `<user home>\knowledge\<name>` with the developer's git sign-in, at its highest release tag (`SemVer.highestRelease`, as `TeamKit`). The URL must be an Azure DevOps URL of the team kit's own organisation, or a local path, else the source is refused with a warning (C-5: no `network.ado.organisation` key exists).
- A source that cannot be cloned is left out with a warning; one that cannot be fetched stays on its tag. A release that fails a safety rule: at `update`, the old tag; at a first `setup`, left out whole with a warning (D-075).
- The catalogue is built after the team kit and the sources are in place.
- `doctor` lists each source: its tag, its commit, its skill count, and the skills left out.
- `update` names the open features on this machine (from `repos.json`) whose `knowledge.applied` holds a skill whose `SKILL.md` changed.

### 8.6 The samples and the template (section 14.4.7)

- `platform/templates/microskill/SKILL.md`: the template, every section with guidance.
- `platform/samples/team-kit/knowledge/`: `integration-carrier-gateway`, `resilience-timeouts`, `security-token-service`, `security-endpoint-auth`, `concurrency-parallel-calls`, each marked `aisdlc-sample: true`, with the gaps for the team's own facts. There is no platform sample team kit today (section 19, item 3): this folder is it, and the build eval copies it into its kit only with `-WithKnowledge`.
- The usage guide gains a page on writing a microskill.

### 8.7 UI (step 3's part)

- **Review page, `clarifications.md`:** `## Knowledge applied` with each skill's source and match, and **Waive** (asks for the reason).
- **Review page, `plan.md`:** each task's skills and where each came from (rule, planner, requires); the `check plan` warnings; **Waive** for one task.
- **Progress:** each task's skills, its gaps, and each `Must` finding with **Waive this rule**; "changed since the build" where it applies.
- **PR panel:** no new control; the prepared description lists the skills used, the waivers, the gaps and each source's commit.
- **Timeline:** the badge "new knowledge since the clarifications".

## 9. Step 4: the dependency map (DD-29)

### 9.1 The module `aisdlc-deps`

- **Graph:** `mvnw -B -q dependency:tree -DoutputType=text -DoutputFile=<tmp>` in the repo; the lines under an internal prefix (`deps.internalGroups`) are kept, with their version and scope as the service resolves them.
- **Parents and imported BOMs** (T-29): the jar reads each POM's `<parent>` and its `<dependencyManagement>` entries with `<scope>import</scope>`, and fetches each such POM with `dependency:get -Dartifact=<g:a:v:pom> -Dtransitive=false` (the plugin `docs api` already runs). A version written as a property is looked up in the chain's `<properties>`; one not found is marked "version not resolved".
- **The walk:** the service's parent chain, then each internal artifact of the tree, then each internal artifact's own parent chain and imported BOMs, up to `deps.maxDepth` and `deps.maxArtifacts`.
- **API of each internal artifact** (T-13): the sources jar through `docs api`'s route (`dependency:get` with classifier `sources`), unpacked into the cache; or, with `deps.api: signatures` or when there is none, the public classes and method signatures from the binary jar with `javap -public` (the JDK Maven runs on, named by `mvnw -v`), written as `signatures.txt`. The map marks the artifact `sources`, `signatures only` or `no API listed`.
- **The map** (`.aisdlc/local/deps.md`): a header with the POM's SHA-256 and the time; one line per artifact: coordinates, version, scope, parent or dependency, its cache folder, the first line of its README (when the sources jar has one), its top-level packages. `deps.json` holds the same for the jar.
- **Failure** (T-13): Maven unreachable or an artifact that does not resolve: the map marks what is missing, `step` records `deps.failed` as `infrastructure` (DD-4) and warns, and `status` shows "dependency map not built". The workflow goes on.

### 9.2 Commands

| Command | Who | What |
|---|---|---|
| `aisdlc deps map [--json]` | people; a mechanical step | Builds the map |
| `aisdlc deps show [--json]` | agents and people | Prints the map |
| `aisdlc deps find <text\|class> [--max <n>]` | agents and people | File-and-line hits in the cache, never whole files |

`deps clone` is later (design section 14.10).

### 9.3 Matching and the technical run

`aisdlc-artifacts` matches against the map's artifacts (with their major versions) and the service's POM. The technical run's brief names the map (`aisdlc deps show`) for check 5. Without a map, matching uses the service's POM alone.

### 9.4 When it is built

- At the end of stage 1, after `input done`, when `deps.internalGroups` is set: a mechanical step of `IngestStage.decide`.
- In quick mode, just before the short plan (stage 6), when `deps.internalGroups` is set (T-34).
- Again when the POM's SHA-256 differs from the map's header: checked by the knowledge matcher before each feature match.

### 9.5 The probe and the UI

- `doctor --probe` **check 19** (DD-25): with `deps.internalGroups` and a service POM, the mirror serves one internal POM (`dependency:get` of the parent POM); a sources jar for one internal library exists or not; `javap` is in the JDK `mvnw -v` names. It writes `deps.api: sources` or `signatures` to `platform.local.yaml`, and records no host or user name.
- **UI:** the timeline's badge "dependency map not built"; nothing else in the first cut (design section 14.9.1).
- `/aisdlc:deps` skill: runs `aisdlc deps map`, then summarises the map.

## 10. Step 5: the retro (DD-32)

### 10.1 The stage

- **Stage 12, "retro"**, after stage 11 in modes `full` and `quick`. Leaving it completes the feature: `Stages.COMPLETE` becomes 13. State schema 3: a schema-2 state at stage 12 (complete under the old numbers) is read as stage 13 (O-114).
- **Mode `understand`** keeps its stages 0 to 5 and completes after stage 5 as today; its retro runs on request only, with `/aisdlc:retro` (O-115).
- **`decide`:** the jar gathers the evidence (10.2). With no signal: `done` "nothing to review", no model call. With a signal the last retro run did not have: `agent` `aisdlc:retro` on brief `retro`. Then `done`.
- **Exit check:** none.
- **Running again** (T-16): `aisdlc retro` (and the skill) gathers the evidence again at any time after stage 12 (after stage 5 in understand mode); it calls the model only on a new signal (one whose key the last run did not see).

### 10.2 The evidence (T-16)

`RetroEvidence` gathers, in code, from the state, the review findings, the read log, the flags and the map:
- **Signals:** knowledge gaps; waivers with their reasons; `knowledge show` of a skill the step's brief did not carry, and `knowledge find` with no result; review findings that cite a `Must` rule; fixes from human review comments (`aisdlc fix`) in a task that used a skill; version drift (a skill's `aisdlc-artifacts` major version against the map's); the griller's flags.
- **Context** (never starts a run): failed attempts on tasks that used a skill, with the precheck's first error lines; review findings citing no rule that came up more than once in the feature.
- Each signal has a stable key (kind and subject), so "a new signal" is one whose key is not in `retro.seen`.

### 10.3 The agent and its output

- `aisdlc:retro` (standard tier), brief `retro`: the evidence, and the cards and sections of the skills it concerns. It may run `knowledge show`, `knowledge find`, `docs api` and `docs web`.
- It writes `retro-suggestions.json` in the feature folder and runs `aisdlc retro suggest --from <file>`. Each suggestion: `skill` (an ID, or `new:<id>` for a missing skill), `kind` (`out-of-date`, `better-option`, `rule-unclear`, `rule-wrong`, `skill-missing`), `evidence` (signal keys), `proposed` (text), `confidence` (`high`, `medium`, `low`), `fromMemory` (true when it rests only on the model's own memory).
- The jar validates it, adds each skill's source and owner, writes `.aisdlc/local/retro/<f>.md` and `.json` (memory-only suggestions last, marked "from model memory, check it"), and deletes the file. The suggestions are counted in the measures.
- Agent commands for the retro role: `retro suggest`, `knowledge find`, `knowledge show`, `docs`, `status`, `config get`.

### 10.4 The griller's flags

- During the technical run the griller may write `knowledge-flags.json` in the feature folder: `[{ "skill": "<id>", "says": "...", "but": "...", "where": "<chunk or DN or dependency>" }]`. The jar reads it after the run, validates it (an unknown skill ID is dropped with a warning), and keeps the flags in the state (`knowledge.flags`). A flag is not a question.

### 10.5 UI

- **Retro** (new, `/r/{repo}/f/{feature}/retro`): the evidence as signals and context; each suggestion with its skill, source, owner, kind, evidence, proposed text and confidence; "from model memory" ones last; a copy button for the proposed text; **Run again** (calls the model only on a new signal).
- **Timeline:** stage 12, Retro.

## 11. Step 6: linked features (DD-30)

- **`aisdlc start <feature> --linked-to <home repo path>#<home feature> [--mode ...]`:** records `link` in the state (home repo path, home feature, the home's repo ID) and builds an input source `linked-<home feature>` of kind `technical` from the home feature: its TRs whose `Repo` names this repo (by folder name or remote name), all its active notes, and its `## Knowledge applied`. The home feature is only read.
- **Plan keys:** `Kind: scaffold` (the first task in a new repo; `PlanDoc.KINDS` gains it); `Needs: <linked feature>#P<n>` or `<linked feature>#released` on a home task.
- **The home finds its linked features** by reading `repos.json` and each listed repo's states for a `link` that names this repo and feature. It only reads (T-14).
- **`step` on a task whose `Needs` is not met** answers `human`, action `needs`: "build linked feature util-x, phase 1, first", or for `#released`, "release util-x, then confirm with aisdlc needs done <task>". A `P<n>` need is met when the linked feature's state shows that phase's stage 8 left (its tasks done), or when the developer confirmed it.
- **`aisdlc needs done <task> [--reason <text>]`** (human-only): records `needs.confirmed`.
- **The `install` step:** in a linked feature, when a phase's tasks are all done and its last precheck is green, `step` runs `mvnw -B -q install -DskipTests` once (a mechanical step, recorded as `install.ran`; a failure is `infrastructure` and warns).
- **The last task:** the planner's brief for a home feature with a `#released` need asks for a last-phase task "move to the released version of <linked>" carrying that need.
- **PR description:** a home feature's lists the linked PRs to merge and release first.
- **UI:** the features list shows a link line; a `needs` answer on the timeline shows **Confirm** (`needs done`).

## 12. The UI, the runner and the permission handler

- The stage runner needs no change: new runs and mechanical steps arrive as `step` answers (DD-19). New `human` actions (`gather-inputs`, `needs`) render as boxes on the timeline.
- The permission handler refuses `knowledge waive` and `needs done` from an agent, as the other human-only commands (DD-17), through `GuardRules.HUMAN_ONLY_COMMANDS`.
- Every new button is confirmed on the server too (B-12), and every new form works without JavaScript.

## 13. Testing

### 13.1 What is tested how

| Part | How |
|---|---|
| Readers | Fixture files made in the test with POI (`.xlsx`, `.pptx`) or as text (`.md`, `.txt`, `.html`); chunk IDs, tables keyed by the first column, re-adding keeps IDs |
| Inputs, notes, stage 1 | Engine tests on `TestEnv` with fake agents: the `human` answer until `input done`; refusal with no source; the exit check; stale marking on remove and withdraw; quoted paths; folders with skipped files |
| Tracks | Fake griller runs: which track runs in each round; the technical brief's content; the round counting; quick mode's technical run |
| TRs and the plan | `ClarificationsCheck` and `PlanCheck` on fixture text; warnings never in failures |
| Guards | New vectors in `test-vectors.json`, run by `GuardVectorsTest` (Java) and by `Test-Guard.ps1` (by hand, pwsh 7) |
| Knowledge | Fixture sources as folders and as local bare git repos (as `Sandbox.Kit`): a duplicate ID, a replacement, a source that cannot be fetched, a structure failure, a safety failure |
| Dependency map | A fake Maven runner that answers `dependency:tree` and `dependency:get` from a local file repository folder in the test resources: a parent POM, an imported BOM, a library with a sources jar, one with neither (javap on a jar the test compiles) |
| Retro | Evidence from fixture states; no run without a signal; a new signal runs again |
| Linked features | Two temp repos registered in a temp `repos.json` |
| UI | `@WebMvcTest` slices for each new or changed screen; `SecurityTest` covers every new route; the scans for `th:utext`, `innerHTML` and inline scripts stay green |
| End to end | `EndToEndSlice1bTest`, `UiEndToEndTest` and `FrontEndParityTest` run with `input done`; a new story adds a note and an extra document, a technical run, TRs and their coverage |

### 13.2 A feature with no new input

`NoNewInputTest` renders `grill-round`, `clarify`, `plan`, `build-task` and `review` for the sample feature with no notes, no extra sources, no knowledge and no `deps.internalGroups`, and compares each with the brief the 1c jar rendered from the same state (fixtures recorded before the change), with the one `tech-lead` line normalised.

### 13.3 Deferred model checks (wait for the credits, 2027-01-01)

Recorded in the build journal, and repeated in each step's entry:
1. The technical track's evals on both samples, scored apart, and the baseline without the `Questions` sections (DD-27).
2. The functional track's evals once more after slice 2, to show D-063's figures hold.
3. The parity gate with the technical run on both routes (section 14.9.1).
4. A quick-mode feature with a note: the quick technical run, then the plan.
5. The planner's `Uses` with reasons; the builder following `Must`; the reviewer recording a `Must` breach with its rule.
6. The retro agent on a feature with signals.
7. The full build eval with `-WithKnowledge`.
8. The laptop UI run with the Inputs and Retro screens (1c section 17's run, finished).
9. `doctor --probe` check 9 with `--allow-model-calls`.
10. Whether SDK 1.0.34's `assistant.usage` events carry `cacheTtlSeconds`, `cachePolicyTtlSeconds` and `cacheExpiresAt` on CLI 1.0.96 (its session log does; section 7).
11. The planner on a home feature with a linked feature: `Needs` on the right tasks, and the last task "Move to the released version" (DD-30).
12. The griller's check 5 (TRs against the dependency map) in a workspace with a POM and `deps.internalGroups`. The grill eval has neither, so item 1 does not cover it.

## 14. Packaging

- `aisdlc-dist` gains the samples folder (`platform/samples/`) and the new templates, agents and skills in the platform copy.
- `setup --standards` is unchanged: knowledge never reaches a normal session (section 14.4.8).

## 15. Interfaces slice 2 adds

- **`aisdlc-core`:** `Paths.inputsDir`, `inputDir`, `inputManifest`, `notesMd`, `knowledgeFlags`, `depsMap`, `depsJson`, `knowledgeReads`, `retroReport`, `retroJson`, `retroSuggestions`; `UserHome.knowledgeDir`, `knowledgeSource`, `catalogue`, `depsCache`; `FeatureState.inputs`, `knowledge`, `retro`, `link`, `needs`.
- **`aisdlc-ingest`:** `InputService`, `InputModel`, `Readers` and one reader per format; `Manifest`'s optional `name`, `kind`, `format`, `origin`.
- **`aisdlc-questions`:** `Question.track`, `TECH_LEAD`, `Refs.notes`; `ClarificationsDoc.technical()`; `ClarificationsCheck.check(..., Technical)`.
- **`aisdlc-plan`:** `PlanCheck.Result.warnings`; `PlanDoc.Task.uses()`, `needs()`; `KINDS` with `scaffold`.
- **`aisdlc-engine`:** `NoteService`, `InputCommand`, `NoteCommand`, `Tracks`, `KnowledgeLayers`, `KnowledgeWaivers`, `GapCheck`, `RetroStage`, `RetroService`, `Links`, `NeedsCheck`; `HumanActions` additions.
- **`aisdlc-knowledge`, `aisdlc-deps`:** new.

## 16. Work packages

"Owns" lists the files and folders only that package edits. Each step's packages finish, the full suite is green, and the step is committed, before the next step starts.

| WP | Step | Name | Owns |
|---|---|---|---|
| WP43 | 1 | Foundation | parent POM; module POMs of the step; `Paths`, `UserHome`, `FeatureState` additions; `defaults.yaml` and `platform.yaml` keys of section 4 (all steps) |
| WP44 | 1 | Readers and input sources | `aisdlc-ingest`: the readers, `InputService`, `InputModel`, `Manifest` fields |
| WP45 | 1 | Notes, input commands, stage 1 | `aisdlc-engine`: `NoteService`, `InputCommand`, `NoteCommand`, `IngestStage`, `ContractStage` (no design), `StaleSync`, late inputs, `check state` additions; `aisdlc-cli` registration |
| WP46 | 1 | Questions | `aisdlc-questions`: track, tech-lead, refs, IDs; export and import; `ClarificationsDoc`, `ClarificationsCheck` |
| WP47 | 1 | Tracks, TRs and the plan | `aisdlc-engine`: `GrillStage`, `Tracks`, `ClarifyStage`, `PlanStage` (quick technical run), `Briefs`; `aisdlc-plan`: TR coverage, warnings |
| WP48 | 1 | Guards | `GuardRules`, `guard.ps1`, `test-vectors.json` for step 1 |
| WP49 | 1 | Platform text | the templates, agents, skills and `drive.md` of section 6.7 |
| WP50 | 1 | UI | the Inputs screen; the timeline's stage 1 box; Q&A track and tech-lead; `HumanActions` additions |
| WP51 | 1 | Tests and harness | `input done` in existing tests and the eval scripts; the slice 2 story; `NoNewInputTest` |
| WP52 | 2 | Measures | `StepContext` brief sizes; `Measures`; `UsageRecorder` cache fields; the usage page; `instructions-budget` |
| WP53 | 3 | Knowledge module | `aisdlc-knowledge` |
| WP54 | 3 | Knowledge lint | `aisdlc-lint` knowledge rules, `--strict` |
| WP55 | 3 | Knowledge in the engine | the layers, waivers, gaps, `Uses`, warnings, briefs, review rules, commands |
| WP56 | 3 | Knowledge sources at setup and update | `aisdlc-install` |
| WP57 | 3 | Samples, template, text | `platform/samples/`, `templates/microskill/`, agent and brief text, the usage guide page |
| WP58 | 3 | UI for knowledge | review pages, progress, PR text, timeline badge |
| WP59 | 3 | Evals material | technical seeds and answer keys for both samples; the grader scores tracks apart; `-WithKnowledge` |
| WP60 | 4 | Deps module | `aisdlc-deps`, its commands, guard rules |
| WP61 | 4 | Probe check 19 | `aisdlc-probe` |
| WP62 | 4 | Deps in the workflow | the mechanical steps, matching by artifact, `/aisdlc:deps`, the badge |
| WP63 | 5 | Retro | `RetroStage`, `RetroEvidence`, `RetroService`, stage numbers and schema 3, the agent, brief, skill, flags, guards |
| WP64 | 5 | Retro UI | the Retro screen, the timeline's stage 12 |
| WP65 | 6 | Linked features | start `--linked-to`, `Needs`, `needs done`, `install`, PR text, guards |
| WP66 | 6 | Linked UI | the link line, **Confirm** |


**How each package proves its work:** `mvn -B -o -q -pl <module> -am verify` green, plus the rows of section 13.1 that name it. Each step ends with `mvn -B -o verify` on the whole build and the PowerShell guard suite when guards changed.

## 17. Done when

1. Each of the six steps is built, with its UI part, and committed.
2. The full build is green on a fresh Windows (CRLF) clone: every test of the 3,440 baseline still passes, with the new ones.
3. The PowerShell guard suite passes every vector (856 at the start, plus the new ones).
4. The model checks of section 13.3 are listed in the journal as deferred.

## 18. Open points

Decided by the lead during the build (the user asked for the quickest useful option and a record of each, D-071). Each is in the build journal for review.

| ID | Point | Decided |
|---|---|---|
| O-96 | Stage 1's name and key | Display "Gather inputs"; `Stages.name(1)` and `checks.ingest` stay, so history and configuration still read |
| O-97 | Where the inputs live | On disk (`inputs/<name>/manifest.json`, `notes.md`); the state keeps `inputs.doneAt`, `inputs.hashes` and history events |
| O-98 | An extra source's manifest | The design's `Manifest` with optional `name`, `kind`, `format`, `origin`, absent from the design's own |
| O-99 | Source names | From the file name: lower case, `[a-z0-9-]`, at most 40; `-2`, `-3` for a clash; `design` reserved |
| O-100 | `.txt` | One chunk; past `inputs.txtSplitLines` lines, parts cut at blank lines |
| O-101 | `.md` | Headings 1 to 3 split, as the design; pipe tables become tables |
| O-102 | `.html` | `<h1>` to `<h3>` split; the text through `HtmlText.toText` |
| O-103 | `.xlsx` | One chunk per sheet, one table, rows keyed by the first column |
| O-104 | `.pptx` | One chunk per slide, notes included, pictures listed |
| O-105 | URLs | Allow-listed only, fetched once through `DocsWeb`; ADO and anything else refused with what to do |
| O-106 | A note "rejected by the developer" | `note withdraw`, the developer's own act; no `rejected` status in the record |
| O-107 | Late inputs | One raised developer question per late change, answered through the existing late-answer path |
| O-108 | "An open blocking question" in the track rule | Covered by "answered since the track's last run"; a track waiting on someone does not run |
| O-109 | `check plan` warnings | A `warnings` list beside `failures`; never a retry, a revise failure or an override |
| O-110 | Instruction file cap | 150 lines, a warning |
| O-111 | Knowledge lint groups | Section 8.4's table |
| O-112 | Microskill `Must` rules | Numbered lines `M1.` to `M12.` under `## Must`; each needs a line under `## Check` that starts with its number (`M1:`) |
| O-113 | Quick mode's technical run | One griller run at stage 6 before the planner, writing TRs only, no questions |
| O-114 | Stage 12 and complete | `COMPLETE` becomes 13; state schema 3 reads an old stage 12 as 13 |
| O-115 | The retro in understand mode | On request (`/aisdlc:retro`), not a stage, so understand's completion and `mode full` stay as they are |
| O-116 | Where the retro agent writes | `retro-suggestions.json` in the feature folder, read by `aisdlc retro suggest`; agents never write `.aisdlc/local/` |
| O-117 | How a home feature finds its linked features | `repos.json` and the listed repos' states, read only |

## 19. Where the sources disagree

The design was corrected in each case (design section 14, with a note in section 15's last table).

1. **`check state`** (design 14.2, T-6) "detects a change made outside the jar, as it does for the other files the jar owns". It covers only the state file's hash and the plan's ticks (`StateStore.check`, `CheckboxCheck`); the guard alone protects `questions.json`, `findings.json` and the rest. The design was corrected while this spec was written (T-35): `notes.md` and `inputs/` are watched as the locked documents are (section 5.7).
2. **The answerer list** (T-30) is written out in the griller's agent file too, and in `questions-export.md`; the design named two agent files.
3. **"The platform's sample team kit, with the sample team instructions"** (design 14.4.7) does not exist. The only sample kit is the build eval's (`evals/build/team-kit`, one skill). The samples go to `platform/samples/team-kit/knowledge/` (section 8.6).
4. **`lint-kit --strict`** does not exist today, and nothing in lint warns as a group: setup stops on any failure. Slice 2 adds both (section 8.4).
5. **`check plan` warns** (design 14.4.4) but `PlanCheck` has failures only. Slice 2 adds warnings (O-109).
6. **The measures report brief sizes and cache tokens** (DD-31 rule 4): the measures read no usage data today, and usage lines exist for UI runs only. Slice 2 adds both blocks, from UI runs (section 7).
7. **`docs api`** reads a jar in place from the local Maven repository and unpacks nothing; the dependency cache's unpacked sources are new in `aisdlc-deps`.

## 20. Agreements made during the build

What the lead found or decided while building. A later package follows these where they differ from the sections above.

- **C-1, the guards for every step at once (WP48; lead's call).** WP48 built the guard rules of all six steps in step 1, so the PowerShell suite (about 30 minutes) runs fewer times:
  - `notes.md` and `inputs/` are jar-owned for every role (the reviewer is refused first by its own "may not edit anything" rule; its shell writes get the jar-owned reason);
  - the reads `input list`, `note list`, `knowledge find|show` and `deps show|find` for the griller, the planner, the builders and the reviewer;
  - the new role `retro` (also `step`, which every role needs to report), editing only `retro-suggestions.json`;
  - `knowledge waive` and `needs done` human-only. Until steps 3 and 6, `HumanActions.knowledgeWaive` and `needsDone` exist and refuse, so the button map stays complete.
  - 80 new vectors (936 in all). Seven 1b vectors used `notes.md` as "an ordinary file"; they now use `working-notes.md`, with their expectations unchanged.
- **C-2, a feature with no new input stays byte for byte (WP46, WP47; lead's calls).**
  - A question stores `track` only when it is `technical` (null reads as functional), and `refs.notes` only when not empty, so `questions.json` of a feature without technical sources is as before.
  - The technical section of the record is a separate template, `templates/clarifications-technical.md`, appended to the copied record only when the feature has a technical source; `clarifications.md`'s template is unchanged. The clarify brief's two new placeholders render empty without one.
  - `grill.run.completed` and the `tracks` detail of `grill.round.completed` are recorded only when the technical track takes part.
- **C-3, rounds and runs (WP47; lead's calls).**
  - `grill.due` holds the runs of the round under way. A run abandoned before any run of its round reported clears it, so the next step opens a new round, as before slice 2. One abandoned after a run of the round reported is issued again in the same round.
  - A re-ingest of the design runs a functional round only (A13's path is unchanged).
  - A new or changed source runs its track even past `grill.maxRounds`, as a re-ingest does (D-068 (6)); the track's sources digest then matches, so it runs once.
  - The jar sets every question a griller run adds to that run's track, through the open step's `track` data.
- **C-4, notes and late inputs (WP45, WP46; lead's calls).**
  - The notes model, parser and writer (`aisdlc.questions.Notes`) live in the questions module, beside the questions; the engine's `GatherInputs` writes the file. A note line starting `## DN-` is indented by one space, so a note cannot fake another note.
  - A late input's raised question is non-blocking, stakes `medium`, for the developer, on the technical track for a note and on the source's track otherwise.
  - `input add <url>` refuses `dev.azure.com` and `*.visualstudio.com` before any fetch.
- **C-5, where a knowledge source may come from (WP56; lead's call).** The configuration has no `network.ado.organisation` key, which section 8.5 first named. A source's URL must be an Azure DevOps URL (`https://dev.azure.com/<org>/...`, `https://<org>.visualstudio.com/...`, or the SSH forms) of the **same organisation as the team kit's remote**, or a local absolute path or `file:` URL with no host (no network traffic; tests and offline mirrors). Everything else is refused for that source with a warning, and the other sources go on: other hosts, plain http, a port, UNC paths, `file://<host>`, relative paths, and a URL carrying a password. When the team kit's remote is not on Azure DevOps (a local kit), every Azure DevOps source is refused.
- **C-6, knowledge lint and the catalogue (WP53, WP54; lead's calls on the builder's choices).** Safety findings fail; structure and quality findings warn; `--strict` makes every finding fail. `## References` is optional; text before the first `##` section is ignored; `Mn.` rules and `Mn:` checks may be separated by blank lines (the plain-English check needs them). A skill left out for structure keeps its claim on its ID, so a team kit cannot take over a broken shared skill. The everyday-word list for `knowledge-alias` is about 70 generic nouns; only one-word aliases are checked.
- **C-7, knowledge in the engine (WP55; lead's calls on the builder's choices).**
  - The gap check runs on the task's green commit (its diff outside `docs/aisdlc/` and `.aisdlc/`), not at every hand-back.
  - The warnings at the end of a stage (`knowledge-unlisted` when the clarifications are accepted; `check plan`'s three knowledge warnings) come through a new `StageHandler.exitWarnings`, which `state advance` prints. They never need an override.
  - The two feature-match moments replace the match list; a match found at any other time is added to it. A match is late from stage 6 (full mode) or 7 (quick mode), or when only a TR found it at the planner's moment. A late feature match goes into the brief of every task built after it.
  - Waivers: a feature waiver drops the skills that only the waived skill required (the match stays in `applied`); a task waiver drops the skill, and the skills it requires that nothing else needs; a rule waiver keeps the skill and marks the rule. `knowledge waive` is refused while an agent step is open (exit 3); an unknown ID, task or rule exits 2.
  - A breach of a `Must` rule is a blocking finding (D-073, T-10), so the fix path carries the skill until the developer waives the rule.
  - In grilling, a matched skill (its ID and SHA-256) counts as a technical source, so a new or changed matched skill runs the technical track again. In quick mode it does not (D-074).
  - Notices (new knowledge since the clarifications, a gap) are added to the next answer's message, then cleared.
- **C-8, the dependency map (WP60 to WP62; lead's calls on the builders' choices).**
  - Maven: a release POM or jar already in the local Maven repository is read in place, with no `dependency:get`; a SNAPSHOT is always fetched; check 19 always asks the mirror, since it tests it. A multi-module service's tree is read with `-DappendOutput=true`; the service's own modules are not mapped. A group prefix ending in a dot also matches the group without the dot (`com.acme.` matches `com.acme`).
  - The map: parents and BOMs are marked `POM only`; the walk is breadth-first, nearest first, so `deps.maxArtifacts` keeps the nearest artifacts; the header's hash covers every module POM of a multi-module service; a failed map is always written, even over a good one; `deps.api: sources` behaves like `auto`.
  - Unpacking refuses zip slip, Windows stream and device names, a trailing dot or space and control characters, and skips entries over 2 MB (at most 20,000 files and 64 MB). `javap` lists public classes only, at most 3,000 classes and 8 MB of output.
  - **When it is due:** `deps.internalGroups` is set, the repo has a root `pom.xml`, and there is no map, or the POM or the groups changed. A failed or partial map built from the current POM is not built again. A builder that throws (not a Maven failure) writes no map and records `deps.failed`, so it is tried at the next moment. The rebuild before a feature match only rebuilds a stored map; the first map is built at the end of stage 1, before quick mode's plan, or by `deps map`.
  - **What is used:** a built or partial map, while `deps.internalGroups` is set. A failed map is not matched, and matching uses the POM alone (design 14.5). All of a usable map's artifacts are matched, parents and BOMs too. The technical brief's line is built from counts only, so no library text reaches a model through it.
  - **Where it is said:** stage 1's done message says what was built or why not; quick mode adds its warning to the step's answer (`StepContext.warn`); the rebuild adds a notice to the next answer (`knowledge.notices`). `status` shows "not built" or "partial" only after the map's moment, and only with a root `pom.xml`; the timeline's badge sits under the title and shows "not built" only.
- **C-9, the retro (WP63, WP64; lead's calls on the builders' choices).**
  - `Stages.FINISH` is 11, `RETRO` and `LAST` are 12, `COMPLETE` is 13; `completedAt` is set when stage 12 is left. Schema 3 reads a schema-1 or schema-2 state at stage 12 in mode `full` or `quick` as 13 (mode `understand` is untouched), and moves `fix.returnTo.stage` from 12 to 13. Every other field is kept, and the first write keeps `<f>.json.schema2.bak`.
  - Signal keys: `gap:<task>:<skill>`, `waiver:<skill>:<task|feature>:<rule|all>`, `show:<skill>:<work or stage>`, `find:<words>`, `finding:<id>`, `fix:<P1-fix-1>`, `drift:<skill>:<group:artifact>:<major>`, `flag:<skill>:<hash>`. Context keys: `attempt:<work>:<n>` (with the precheck's first five error lines) and `repeat:<title>` (the same normalised title). The retro's own reads are never evidence; a person's `knowledge show` of a known skill is ignored. A fix signal is per phase fix, since fixes are recorded per phase.
  - A run's keys go into `retro.seen` only when the run is reported; an abandoned or expired run is removed, so its signals stay new. A run that records nothing (no `retro suggest`) ends `stop invalid-result`.
  - `retro suggest` checks the whole file and refuses it with every reason (exit 2; the file stays): unknown fields, skills, kinds, confidences or signal keys; a suggestion without a signal key; `new:<id>` only with `skill-missing`, both ways; `proposed` at most 4,000 characters. Suggestions add up across runs (`RS-n`).
  - `aisdlc retro` is refused before stage 12 (in `understand` mode, before completion), while a fix is open, and while another feature's run is open. On a complete feature it puts the guards back for the run, as `aisdlc fix` does (O-20), and removes them after. `aisdlc retro --evidence [--json]` shows the evidence at any stage.
  - The griller's flags are read after every griller run of stage 4 and after quick mode's technical run, so a stray file never reaches the documents commit; the file is always deleted.
  - The UI's **Run again** is the runner's **Run** at stage 12. On a complete feature, an `agent` answer goes to the runner's existing `resume` (so the history shows `step.issued`, then `step.reissued`); there is no second runner path.
  - The build eval at stage 12 runs `retro --evidence --json`, and the model only when there is a new signal.
- **C-10, linked features (WP65, WP66; lead's calls on the builder's choices).**
  - `link` and `needs` are optional state fields, absent from the file when empty, so `SCHEMA` stays 3; the schema-3 test's full state carries them.
  - The source `linked-<home feature>` is `md`, kind `technical`, with the home's `clarifications.md` as its origin, so "changed since it was added" shows a changed home record; no command refreshes it. It has three sections (the TRs as written, the active notes, the knowledge applied); a note line starting `#` is escaped; an empty section says `None.`.
  - "A TR's `Repo` names this repo": compared without case and without a trailing `.git`, against the whole value, its first word, or the last part of a path or URL; this repo's names are its folder and the repo name in the remote's URL (`branches.remote`, default `origin`).
  - The home finds its linked features by path, or by repo ID when the path differs. An engine with no user home finds none, so tests never read the developer's real `repos.json`; it is read only when something needs it (a task or plan with `Needs`, the planner's brief, a PR description).
  - A `P<n>` need is met when the linked feature is at a later phase, at stage 9 or 10 of that phase, or past stage 10. A need is asked only before a task's first attempt, so a task under way is never stopped. A `Needs` entry that cannot be read is not met until confirmed. `needs done` confirms every need of the task not yet confirmed, keyed by task and need, so a revised `Needs` needs a new confirmation.
  - `check plan` warns `needs-form` and `needs-unknown` (its own codes, apart from the knowledge warnings); the plan module's own `check plan`, without the engine, checks only `needs-form`. `Kind: scaffold` tasks are built like code tasks and may have `Tests: none`.
  - The install step runs once per phase, after the phase's last green precheck (on the current tree, else the newest precheck record, else the phase's newest attempt that ran one), with the repo's wrapper or `mvn` and `build.javaHome`; a failure is not retried (the message says to run it by hand); a review fix does not install again.
  - The planner's linked section goes to any home feature with linked features, since no plan exists at the first planner run; the plan-revise brief is unchanged. The PR section "Merge and release first" goes on phase PRs only, after "What this PR covers".
  - `start --mode quick --make-folder --linked-to` is refused: the link goes on the `start` that follows.
