# context-mode
Source: https://github.com/mksglu/context-mode · Commit: 714a05e5e48a8fc6c13c787ecfe908f9f4a0bbd8 · Analysed: 2026-12-12 · Analyst: Sonnet agent 6

Conventions: every reference is `refs/context-mode/<path>:<line>` and is written here as `<path>:<line>` relative to `refs/context-mode/`. Claims from README or docs files are marked "(doc)" when I did not also find the code that does it. "Unverified" means I could not support it from the files I read.

## Problem solved

Keeps large tool output (file reads, command output, fetched pages) out of an agent's context window. The raw bytes stay in a local SQLite database and only the best-matching whole chunks, or a pointer to them, reach the model (doc: `docs/how-it-works.md:8-9`). It also rebuilds a small "state block" after the host compacts the conversation (`docs/how-it-works.md:70-76`).

It is a context-economy tool. It does not do requirements, specs, plans or TDD. The README says the plugin is free, local, has zero telemetry and works offline after install (`README.md:3`, `README.md:25-27`). The same README says a separate hosted "Gateway" product exists (`README.md:606-611`); that is not part of the plugin and I did not analyse it.

## Mechanism

Two parts run together in one agent session (`docs/how-it-works.md:11-24`):

1. **Hooks**: small command-line programs the agent host runs on four events: `SessionStart`, `UserPromptSubmit`, `PreToolUse`, `PostToolUse` (`docs/how-it-works.md:139`). A Claude Code config also registers `PostToolUseFailure` (`plugins/claude-code/hooks/claude-code.json:15`). A hook always exits 0 and fails open: on any error it returns the host's "allow" reply and logs one line (`docs/how-it-works.md:139`, `src/core/hooks/dispatch.ts:3`). Spawned hooks time out after 5,000 ms (`src/core/contracts/constants.ts:182`, `plugins/claude-code/hooks/copilot-cli.json:6`).
2. **An MCP server** with nine tools in fixed order: `ctx_execute`, `ctx_batch`, `ctx_index`, `ctx_search`, `ctx_resume`, `ctx_stats`, `ctx_doctor`, `ctx_upgrade`, `ctx_purge` (`docs/tools.md:3-16`, `src/core/contracts/constants.ts:5`).

### What the hooks intercept

| Event | Behaviour | Reference |
|---|---|---|
| PreToolUse | Checks in order: user deny rules, WebFetch, curl/wget, inline HTTP and build commands, then full-file `Read` over 16,384 B and one-file shell dumps (`cat`, `head`, `tail`...). A match is denied with a message naming the exact `ctx_*` call to use. A `Read` with a range passes. | `README.md:454-455`, `docs/algorithms.md:24-41` |
| PostToolUse | If a host tool result is over 4,096 B, chunk it, index it, and replace what the model sees with the best BM25-matching whole chunks plus a `ctx_search(...)` line. | `docs/algorithms.md:119-138`, `src/core/contracts/constants.ts:33` |
| SessionStart | Opens the project DB; if the session ran before, adds one line telling the agent to call `ctx_resume`. | `README.md:453` |
| UserPromptSubmit | After a compaction, ranks journal rows against the prompt (BM25) and injects a recall block of at most 2,048 B. | `docs/how-it-works.md:155`, `src/core/contracts/constants.ts:445` |

Language: TypeScript source (`src/core/hooks/dispatch.ts`), shipped as a pre-bundled `plugins/claude-code/hook.mjs` run as `node hook.mjs --agent <name>` (`plugins/claude-code/hooks/copilot-cli.json:5`). The bundled `server.mjs` is about 60,000 non-empty lines (Grep line count, `plugins/claude-code/server.mjs`); I did not read the bundles.

Notable detail: `BUILD_COMMANDS` includes `gradlew`, `gradle`, `mvnw`, `mvn`, `sbt` and build commands get a deny that redirects to `ctx_execute` (`src/core/contracts/constants.ts:388`, `src/core/contracts/constants.ts:312-316`). On a Maven shop, installing this plugin changes how every `mvn` call behaves. Whether the deny is lifted where post-run replace is available is stated in the docs (`docs/algorithms.md:11`) but I did not trace the code path.

### Chunking (the part that matters for our step 2)

`chunkText(text, kind, maxBytes)` in `src/core/index/chunk.ts:26-33`. Kinds are `md`, `html`, `text`. Steps, all character-by-character with no regex (`src/core/index/chunk.ts:2-3`):

1. Normalise `\r\n` to `\n`, strip BOM (`src/core/index/chunk.ts:85-89`).
2. Split into blocks. In markdown a block is a run of non-empty lines; an ATX heading is its own block; a run of table lines (lines containing `|`) is its own block; a fenced code block is its own block and a blank line inside a fence is not a split point (`src/core/index/chunk.ts:91-151`).
3. Track a heading stack. Chunks never cross a heading, and each chunk carries its heading path as `title`, e.g. `"A > B > C"` (`src/core/index/chunk.ts:35-37`, `src/core/index/chunk.ts:52-58`).
4. Greedily merge blocks of one section up to a byte cap (`src/core/index/chunk.ts:329-397`). The cap is `MAX_CHUNK_BYTES = 4096` (`src/core/contracts/constants.ts:108`).
5. A block over the cap is cut on a code-point boundary; a fenced block over the cap is split on its blank lines and every piece repeats the opener and closer lines, so each piece is a valid fence (`src/core/index/chunk.ts:73-83`, `src/core/index/chunk.ts:319-327`). Under the smaller replace-path cap, over-long blocks are cut after the last whole line that fits (`src/core/index/chunk.ts:21-24`).
6. No overlap between chunks, and no semantic or embedding step: I found none in `chunk.ts` or `fts.ts` (not found; Grep for "embedding" was not run across all of `src/`, so "none anywhere" is unverified).

The replace path uses a much smaller chunk size than the index: `REPLACE_CHUNK_BYTES = 48`, `REPLACE_RETURN_BYTES = 96` (`src/core/contracts/constants.ts:43`, `src/core/contracts/constants.ts:46`). That is tuned for shell output, not for prose. For a design document we would not copy those numbers.

HTML is split when open-element depth returns to 0 (`src/core/index/chunk.ts:202-250`). Only `.md`, `.html`, `.htm` are recognised by extension; everything else is `text` (`src/core/tools/index.ts:36`). Non-UTF-8 files are skipped, not parsed (`src/core/tools/index.ts:60-67`). I found no `.docx`/`.pdf` text extraction anywhere in `src/` (Grep for `docx|mammoth|zip` found only a PDF magic-number table, `src/core/contracts/constants.ts:412`). So step 1/2 input (Word) is not handled.

### Storage and search

- One SQLite file `context.db` per project under `~/.context-mode/projects/<key>/` (`docs/how-it-works.md:26-29`, `src/core/contracts/constants.ts:197-198`, `src/core/contracts/constants.ts:240`). WAL mode, 5,000 ms busy timeout (`src/core/store/schema.ts:12-15`).
- Tables: `events` (journal: kinds `prompt`, `edit`, `cmd`, `toolerr`, `index`, `cost`, `decision`), `sources`, `chunks`, `meta` (`src/core/store/schema.ts:28-80`).
- `chunks` is an FTS5 table with columns `body` and `title`, tokenizer `porter unicode61 remove_diacritics 2` (`src/core/store/schema.ts:21`, `src/core/store/schema.ts:91-101`).
- `chunks_tri` is a contentless FTS5 table with the `trigram` tokenizer, for identifiers, paths and partial words; `chunks_vocab` is an `fts5vocab` table used for typo correction (`src/core/store/schema.ts:112-121`).
- `line_units`: one FTS row per non-blank line of a stored output, each prefixed by its indent ancestors (so a JSON key keeps its parents), used for post-compaction recall (`src/core/store/schema.ts:125-133`, `src/core/index/units.ts:1-49`).
- Ranking: BM25 (`bm25(chunks, 0,0,0,0,0, 1.0, TITLE_WEIGHT)` with title weight 1.0, `src/core/store/fts.ts:34`, `src/core/store/fts.ts:45`). Query words become quoted prefix terms (`"word"*`), AND first then OR (`src/core/store/fts.ts:203-219`, `src/core/store/fts.ts:380-381`). 80-odd English stopwords are dropped (`src/core/store/fts.ts:229-236`).
- Fusion: the Porter list and the trigram list are merged by Reciprocal Rank Fusion with `RRF_K = 60` (`src/core/store/fts.ts:394-402`, `src/core/contracts/constants.ts:146`). For scope `project` a second RRF over BM25 rank and recency rank is done in SQL (`src/core/store/fts.ts:56-65`).
- Typo correction: if the Porter list is empty, each query stem of 5 or more characters not in the index is replaced by the nearest indexed term within Levenshtein distance 2 (`src/core/store/fts.ts:310-349`).
- No embeddings. Embeddings are not used in the files I read; the docs describe the system as BM25 plus trigram plus recency (`docs/how-it-works.md:147`).
- In-memory BM25 for the replace path: texts are loaded into a throw-away `:memory:` FTS5 table and scored (`src/core/store/fts.ts:609-636`), then whole chunks are picked greedily within a byte budget and shown in reading order (`src/core/index/select.ts:37-61`).
- Retention: rows idle 30 days; 500 MB cap per project (`src/core/contracts/constants.ts:194-195`).

### Keeping big artefacts out of context

- Deny a full `Read` of a file over 16,384 B with a message that states the real size and three ways to proceed; nothing is truncated (`docs/algorithms.md:24-41`).
- `ctx_execute` runs a script in a local subprocess and returns only what it prints, up to 16,384 B (`docs/tools.md:8`, `docs/how-it-works.md:143`). The model writes the extraction code instead of reading the data ("Code Mode").
- `ctx_index` stores a file, text or URL; `ctx_search` returns at most 5 hits per reply with a `More:` line for paging (`docs/tools.md:10-11`).
- Handles: every replaced output ends with one line giving the stored source id and the exact `ctx_search` call, including an "in order" read with `queries:[""]` (`src/core/contracts/constants.ts:63-67`).
- Resume block: after compaction a block of at most 2,048 B is built by scoring journal rows (tool errors 900, decisions 700, prompts 500, edits 400, index 200; half-life of 4 turns) and picking greedily; a row that does not fit becomes a `ctx_resume(seq)` pointer, never a cut (`src/core/contracts/constants.ts:19`, `src/core/contracts/constants.ts:126-127`, `docs/algorithms.md:43-63`). No LLM call.

### Measured results (as the repo states them)

- Replace path: outputs of 8,893 to 60,090 B reached the model as 152 to 190 characters and answers were right 16 of 16 (`docs/algorithms.md:145-146`, `docs/algorithms.md:201`).
- The same table shows median session tokens went up with the plugin: 55,897 off vs 60,390 on for large tasks; 36,184 vs 38,210 for small tasks, with a fixed plugin cost of about 2,000 tokens (`docs/algorithms.md:203-204`). Only tool-result bytes fell (4,694.5 vs 734.5, `docs/algorithms.md:202`).
- The saving score target of 90 was not met (M2 87.23) and `guardsOk` is false (`docs/algorithms.md:145-146`).
- Hook latency missed its own budget in some cases: command hooks p95 43 ms vs 60 ms budget passes, but the 1 MiB write is about 2x over budget; bare Node p95 is 31-33 ms (`docs/performance.md:11-20`).
- The retrieval benchmarks I saw are on journal rows, not on long prose documents (`bench/RESULTS.md:278`, `bench/RESULTS.md:313`). I found no evidence about chunk quality on long design documents.

### Artefact shapes

- Skills: three tiny SKILL.md files (`ctx-doctor`, `ctx-stats`, `ctx-upgrade`), each a few lines telling the agent to call one MCP tool, with `disable-model-invocation: true` (`skills/ctx-stats/SKILL.md:1-6`). A fourth, `.claude/skills/release/SKILL.md`, is the maintainers' release skill (name and description only read, from the inventory).
- Hook config for Copilot CLI: `{"version":1,"hooks":{"preToolUse":[{"type":"command","command":"node hook.mjs --agent copilot-cli","timeoutSec":5}], ...}}` for `sessionStart`, `userPromptSubmitted`, `preToolUse`, `postToolUse` (`plugins/claude-code/hooks/copilot-cli.json:1-33`).
- Copilot plugin manifest: an `mcpServers` entry running `node server.mjs --agent copilot-cli` (`plugins/claude-code/copilot/plugin.json:3-12`).
- Folder layout: `src/core/{hooks,index,store,tools,policy,sandbox,compaction,journal}`, `src/adapters/` (11 host adapters), `plugins/claude-code/` (bundled output), `docs/architecture/` (59 files), `bench/`, `e2e/`, `tests/` (`_inventory/context-mode.txt` tree).

## Artefact type

Hook set + MCP server + CLI (`context-mode setup|doctor|upgrade`) + three trivial skills, packaged as a plugin for 11 hosts. No agents, no prompts.

## Runtime dependencies

| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort (one developer) | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| Node >= 24.15.0 | Runs hooks, MCP server and CLI (`package.json:52-54`, `src/core/contracts/constants.ts:239`, `README.md:56`) | Yes | Java 21 (or PowerShell) hook runner and a Java stdio MCP server | M (hooks) + M (MCP server) | Hook and MCP hosting are provided by Copilot CLI (hook files `.github/hooks/*.json`, `~/.copilot/hooks/`: `docs/architecture/modules/10-adapters.md:122`); the programs are not |
| `node:sqlite` (SQLite with FTS5, built into Node) | Journal, chunk index, BM25, trigram (`src/core/store/schema.ts:3`, `docs/how-it-works.md:159`) | Yes (engine is C inside Node) | Apache Lucene (pure Java, BM25 ranking) or SQLite via a JDBC driver; with Lucene a trigram analyser is an `NGramTokenizer`. These are my suggestions, not from the refs | S for chunk + BM25 index; M with trigram, typo correction and recall | No |
| Git for Windows (Git Bash) | Shell tools on Windows: sandbox looks for `bash.exe` from the installed Git (`README.md:56`, `src/core/sandbox/runtimes.ts:117-123`) | Yes | Not needed if we skip the code sandbox; PowerShell is a supported runtime name (`src/core/sandbox/runtimes.ts:27-28`) | n/a | Copilot CLI already runs shell commands, so a separate sandbox is optional (unverified: Copilot CLI shell behaviour is not in the refs) |
| Pre-bundled `.mjs` files built with esbuild | Distribution (`package.json:46`, `plugins/claude-code/server.mjs`) | Yes | Our own jar | n/a | n/a |
| `npm i -g context-mode` then `context-mode setup --agents copilot-cli` | Install on Copilot CLI (`README.md:195-198`) | Yes (npm) | Plugin or hook files distributed from our own repo; whether Copilot CLI can install a plugin from an ADO repo is unverified | S | Copilot CLI has a plugin mechanism (`plugins/claude-code/copilot/plugin.json:1-15`); ADO hosting unverified |
| Hosted service | None for the plugin (`README.md:25-27`). Four user-initiated network calls: URL fetch for `ctx_index`, npm dist-tag read in `doctor`, `npm i` / `gh issue create` in `upgrade` (`README.md:589-598`). The Gateway is separate and paid (`README.md:606-611`) | No (for plugin) | Nothing | n/a | n/a |
| Native modules | None: dependencies are dev-only and bundled (`package.json:41-50`) | No | n/a | n/a | n/a |
| Python | One test helper `tests/_lib/pty-run.py` (inventory) | Test only | n/a | n/a | n/a |

Note: `ctx_execute` runs agent-written code on the host as the user, with network and environment; the README says to keep the agent's own permission prompts on (`README.md:601`).

## Copilot CLI compatibility

**Works with changes.** The project documents Copilot CLI support: an install block (`README.md:193-210`), an adapter for `copilot-cli` (`src/adapters/copilot-cli.ts:1-150`), a hook template (`plugins/claude-code/hooks/copilot-cli.json:1-33`), a plugin manifest (`plugins/claude-code/copilot/plugin.json:1-15`) and a setup helper that asks `copilot --server --stdio` for `hooks.discover` and reports that Copilot CLI 1.0.105 skips hooks listed in `disabledHooks` (`src/setup/copilot-hooks.ts:1-8`, `src/setup/copilot-hooks.ts:60-68`).

Details from the adapter:
- Hook payloads come in two casings (camelCase for `preToolUse`, snake_case for `PreToolUse`) and the adapter handles both (`src/adapters/copilot-cli.ts:3-5`, `src/adapters/copilot-cli.ts:18-29`).
- Deny is JSON on stdout `{permissionDecision:"deny", permissionDecisionReason}` with exit 0 (`src/adapters/copilot-cli.ts:139-144`).
- Replace is `{modifiedResult:{resultType:"success", textResultForLlm:<text>}}` from `postToolUse` (`src/adapters/copilot-cli.ts:145-148`); the code comment cites the Copilot SDK type definitions as the source. This is the mechanism that lets a hook shrink a tool result.
- Copilot CLI names MCP tools `<server>-<tool>`, so the tool prefix is `context-mode-` (`src/adapters/copilot-cli.ts:9-11`). The shell tool can be `bash` or `powershell` (`src/adapters/copilot-cli.ts:45-48`).
- No pre-compaction hook exists for Copilot CLI; the substitute is the next prompt event (`docs/architecture/modules/10-adapters.md:93`).

Caveats:
- The project's own adapter doc marks some Copilot CLI rows as unverified or blocked: instructions/skill exposure "[U] Blocked" and the MCP-firing e2e sub-case "SKIPPED until S-NAMES closes" (`docs/architecture/modules/10-adapters.md:154`, `docs/architecture/modules/10-adapters.md:294`).
- Everything requires Node 24.15+ and, on Windows, Git Bash, which our machines do not have (`README.md:56`).
- Whether the hook files are honoured by sessions created through the Copilot SDK (Java) in our Spring web UI is not addressed in this repo: unverified against Copilot CLI/SDK docs.

## Model use

Not addressed. The plugin assigns no models to steps and has no escalation logic. It is deliberately deterministic: the compaction selection makes "0 model calls" (`docs/algorithms.md:57-58`) and the update-beats-duplicate rule avoids an LLM step (`docs/algorithms.md:90-91`). The only model name is the test harness constant `LIVE_MODEL = "claude-sonnet-5"` with effort "low" (`src/core/contracts/constants.ts:290-291`). One doc line notes that small models act on plain orders, which shaped the wording of the handle line (`src/core/contracts/constants.ts:59-62`).

## Licence

- `LICENSE` and `plugins/claude-code/LICENSE`: both headed "Elastic License 2.0 (ELv2)", copyright 2026 Mert Koseoglu (`LICENSE:1-3`, `plugins/claude-code/LICENSE:1-3`). I read both in full; the text I read is the same in both (compared by eye, no diff tool). `package.json` and `plugins/claude-code/package.json` declare `Elastic-2.0` (`package.json:7`; MANIFEST lists the second file).
- Other licence files: `docs/assets/readme/src/fonts/LICENSE-Geist.txt` is SIL Open Font License 1.1 (`docs/assets/readme/src/fonts/LICENSE-Geist.txt:3`); `LICENSE-IBM-Plex.txt` not read. Fonts are irrelevant to us.

Key restrictions (quoted):
- Grant: "non-exclusive, royalty-free, worldwide, non-sublicensable, non-transferable license to use, copy, distribute, make available, and prepare derivative works of the software" (`LICENSE:11-14`).
- "You may not provide the software to third parties as a hosted or managed service, where the service provides users with access to any substantial set of the features or functionality of the software." (`LICENSE:18-20`).
- "You may not move, change, disable, or circumvent the license key functionality in the software..." (`LICENSE:22-24`). I found no licence-key code in `src/` (Grep for `license.?key` returned 0 matches); I did not search the bundles or `build/`.
- "You may not alter, remove, or obscure any licensing, copyright, or other notices of the licensor" (`LICENSE:26-28`).
- "You must ensure that anyone who gets a copy of any part of the software from you also gets a copy of these terms." and modified copies must carry "prominent notices stating that you have modified the software" (`LICENSE:45-49`).
- Patent licence ends if you or your company claim the software infringes a patent (`LICENSE:36-41`); "your company" includes controlled and commonly controlled entities (`LICENSE:81-86`).
- Violation terminates the licence; one 30-day cure after notice (`LICENSE:58-64`).
- The README summarises the same three reserved uses (`README.md:685-694`). The README is data; the LICENSE file is authoritative.

What it means for us (not legal advice; confirm with legal):
- **Borrowing ideas only** (BM25 + trigram + RRF with k = 60, heading-path chunking, fence-preserving splits, deny-large-read, handle lines, budgeted state block): the grant in `LICENSE:11-14` is over "the software". I found no clause that restricts reimplementing a documented algorithm in another language from our own understanding. Do not translate the TypeScript line by line (that is a derivative work), and do not copy text from `docs/*.md`.
- **Copying code**: allowed internally, but copied code stays under ELv2: keep notices, mark modifications, and anyone we hand it to must receive the terms. Mixing it into our framework taints that part. ELv2 is source-available, not OSI open source, so a corporate open-source policy may reject it (our policy: unknown to me).
- **Hosted-service clause**: relevant if our Spring MVC web UI exposes context-mode-derived functionality (indexing, search, state) to people outside our company. Internal use by employees is probably not "third parties", but contractors or other group legal entities need a legal reading.
- **Licence-key clause**: nothing for us as long as we do not copy or strip any such code; none found in `src/`.
- Third-party code bundled into `server.mjs` by esbuild is not covered by this analysis (`package.json:41-50` lists devDependencies only; `build/build.mjs` not read).

## Coverage of first-slice steps

| Step | Helps? | How | Reference |
|---|---|---|---|
| 1. Confluence to .docx | no | Out of scope. | n/a |
| 2. Ingest and chunk | partly | The Markdown chunker design is directly reusable as an idea: heading path as title, block-aware merging, byte cap, fence/table integrity, BM25 retrieval. It does not read .docx (binary files skipped) and has no overlap or semantic splitting. | `src/core/index/chunk.ts:35-83`, `src/core/tools/index.ts:60-67` |
| 3. Grilling | no | The repo only references an external `/grill-me` skill, not vendored. | `docs/UPSTREAM-CREDITS.md:3-12`, `docs/UPSTREAM-CREDITS.md:34` |
| 4. Spec | no | | n/a |
| 5. Phased plan | no | | n/a |
| 6. Task list with saved state | partly | Not a task list, but the journal-in-SQLite plus a size-budgeted, deterministic resume block and `ctx_resume(seq)` pointers is a worked example of "saved state so an interrupted session can resume". Our state would be task status, not tool events. | `src/core/store/schema.ts:28-47`, `docs/algorithms.md:43-63`, `docs/tools.md:12` |
| 7. TDD | no | `/tdd` is referenced as external, not vendored. | `docs/UPSTREAM-CREDITS.md:3-12` |

## Verdict

**Borrow the idea; do not adopt or port the code.**

Reasons: (1) Node 24.15+ and Git Bash conflict with our Java/PowerShell-only machines (`README.md:56`). (2) ELv2 limits reuse and may clash with corporate policy. (3) Its core job, shrinking shell and file output, is tuned to 96-byte returns and 48-byte chunks (`src/core/contracts/constants.ts:43-46`) and its own A/B shows no session-token saving (`docs/algorithms.md:203-204`). (4) It has no .docx path.

Ideas worth carrying into a Java ingestion tool and a Java MCP server (all suggestions are mine; effort one developer, estimated):
- Heading-path-aware, fence-and-table-preserving chunker with a byte cap and ordinal numbers, over Markdown produced from Word with Apache POI: S to M.
- Index chunks with Lucene or SQLite FTS5: title field plus body, BM25, prefix terms, a stopword list, optional trigram field and RRF k = 60: S to M.
- Return stable handles and an "in order" read so the agent can page a large artefact without loading it: S.
- A `preToolUse` hook that denies a whole-file read over a threshold and names the alternative; a `postToolUse` hook returning `modifiedResult` to replace big tool output (`src/adapters/copilot-cli.ts:139-148`): M, but only after confirming our Copilot SDK (Java) sessions run hook files (unverified).
- A deterministic, byte-budgeted state block for step 6 resume: M.
- Hooks must fail open and log (`docs/how-it-works.md:139`).
- JVM cold start per hook call is likely hundreds of milliseconds; context-mode budgets 40-60 ms (`docs/performance.md:11-14`). Our hook budget is a 5 s timeout in the Copilot hook config (`plugins/claude-code/hooks/copilot-cli.json:6`), so it fits but should be measured (my estimate, unverified).

Whether Copilot CLI already limits large reads or tool output itself is not in these refs: unverified; check Copilot CLI docs before building anything.

## Not read and unknowns

How I chose: read the files the docs name as the code locations of the algorithms (chunking, storage, search, constants, hooks adapter for Copilot CLI), the licence files, the README sections on install, privacy, Gateway and licence, then used Grep to confirm absences (docx handling, licence-key code, model names).

Read in full: `LICENSE`, `plugins/claude-code/LICENSE`, `package.json`, `docs/algorithms.md`, `docs/how-it-works.md`, `docs/tools.md`, `docs/performance.md`, `docs/UPSTREAM-CREDITS.md`, `src/core/index/chunk.ts`, `src/core/index/units.ts`, `src/core/store/schema.ts`, `src/core/store/fts.ts`, `src/adapters/copilot-cli.ts`, `src/setup/copilot-hooks.ts`, `plugins/claude-code/hooks/copilot-cli.json`, `plugins/claude-code/copilot/plugin.json`, `hooks/hooks.json`, `skills/ctx-stats/SKILL.md`.

Read in part: `README.md` (lines 1-130, 185-244, 443-697 only), `src/core/contracts/constants.ts` (lines 1-498 of 1216), `src/core/tools/index.ts` (25-134), `src/core/hooks/dispatch.ts` (1-120), `src/core/index/select.ts` (1-70), `plugins/claude-code/hooks/claude-code.json` (Grep of events and matchers only).

Not read (331 JS/TS files, 881 files in total; I opened about 10 JS/TS files): the other ~320 JS/TS files, including `src/core/tools/{execute,batch,search,resume,stats}.ts`, `src/core/policy/*` (shell parser and deny rules), `src/core/sandbox/*` (except 6 lines of `runtimes.ts`), `src/core/compaction/*`, `src/core/store/db.ts`, `src/core/hooks/{spool,fallback,detached}.ts`, the other 10 adapters, `src/setup/*` (except Copilot), `bench/` (177 files), `e2e/` (251 files), `tests/` (75 files), `build/`, `scripts/`; the second half of `constants.ts`; `docs/architecture/` (59 files) beyond Grep hits in `10-adapters.md`; the bundled `.mjs` outputs; other hook JSON files; the `.claude/` folder; `docs/install/`. Files that the docs link to on GitHub at other commits (`DECISIONS-r*.md`, `tickets/`) are not in the checkout.

Unknowns:
- Measured numbers in `docs/algorithms.md` and `README.md` were not reproduced; I did not open the `bench/results` files.
- Whether `modifiedResult` and `permissionDecision` are honoured by sessions made through the Copilot SDK (Java).
- Whether Copilot CLI already truncates or summarises large tool output.
- Whether a `mvn` call is denied or allowed in the Copilot CLI adapter path.
- Licence terms of third-party code bundled in `server.mjs`.
- Whether a JVM or PowerShell hook meets practical latency needs.

## Questions for us

1. Is the problem "tool output floods the context" real in our sessions? If most of our large artefacts are the design doc and its chunks, then step 2's own index (chunks plus handles) may be all we need, and hooks that shrink tool output could wait.
2. Can our Copilot SDK (Java) sessions load hook files and honour `preToolUse` deny and `postToolUse` `modifiedResult`, or is that Copilot CLI only? The answer decides whether "one definition, two runtimes" holds for any hook-based control.
3. What chunk size and retrieval method do we want for design documents: heading-path chunks of about 4 KB with BM25 (the idea here), or smaller chunks with overlap, or embeddings? context-mode has no evidence either way for long prose.
4. Does our policy accept source-available (ELv2) code in internal tooling, and do we need to treat our web UI as a possible "hosted service to third parties" (contractors, other legal entities)?
5. Do we want a per-session SQLite or Lucene store on developer machines (retention, purge, secrets in stored output), and who owns clean-up? context-mode stores raw tool output, including anything secret, in `~/.context-mode` (`README.md:25`, `src/core/contracts/constants.ts:240`).

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present. **Citation format deviates from the brief:** paths are given relative to the repo (`docs/how-it-works.md:8-9`), not as `refs/context-mode/...`. The lead checked all 41 such paths: 33 exist as written, and the 8 short names (`chunk.ts`, `fts.ts`, `constants.ts`, `runtimes.ts`, `server.mjs`, `10-adapters.md`, `LICENSE-IBM-Plex.txt`, plus the inventory file) each resolve to exactly one file in the repo.
- **Checked:** Elastic License 2.0 (`refs/context-mode/LICENSE:1`), with the hosted-service restriction at `refs/context-mode/LICENSE:18`.
