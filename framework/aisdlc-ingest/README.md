# aisdlc-ingest

Turns the design and the other documents of a feature into plain text in small named parts, so that people and AI agents can read them, quote them and see what changed between two versions.

## What it does

- Reads the design from a Word file and writes it to the feature's `design/` folder: the whole text, one file for each part, the pictures, and a list of it all (`manifest.json`).
- Reads extra documents into `inputs/<name>/` in the same way: Word, Excel, PowerPoint, Markdown, plain text and HTML files, and the text of a fetched web page.
- Splits each document into chunks. A chunk is one section, from a heading of level 1 to 3 up to the next heading of the same or a higher level.
- Gives each chunk an ID made from its heading, and keeps that ID when the document is read again. It marks each chunk new, changed or unchanged, and lists the removed ones.
- Keeps tables as rows with a key, so that other code can look up one row of a table.
- Gives the rest of the tool a model to read from: the design (`DesignModel`) and the extra documents (`InputModel`).

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-docs`
- **Used by:** `aisdlc-cli`, `aisdlc-contract`, `aisdlc-engine`, `aisdlc-probe`
- **Commands:** `aisdlc ingest` (extended in `aisdlc-engine`)
- **Main outside library:** Apache POI, for Word, Excel and PowerPoint

## Start reading here

| Class | What it is |
|---|---|
| `IngestService` | Reads the design: one Word file into the `design/` folder. |
| `InputService` | Adds, replaces, lists and removes the extra documents. |
| `Readers` | The formats read, and which reader a file goes to. |
| `Doc` | What every reader produces: a flat list of headings, paragraphs, list items, tables and images. |
| `Sections` | Cuts a `Doc` into chunks at its headings. |
| `ChunkMatcher` | Keeps chunk IDs across two versions: first by the same content, then by the same heading. |
| `SourceFiles` | Builds the chunks and writes the files, for the design and for the extra documents. |
| `DesignModel` | The ingested design, read back: chunks, tables and rows. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-ingest -am "-Dtest=aisdlc/ingest/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The POI version is `poi.version` in `framework/pom.xml`. After a change, run `DocxReaderTest`, `SheetReaderTest`, `SlidesReaderTest` and `IngestServiceTest`.
- `manifest.json` is read by other projects: the contract check, the engine (to mark questions and findings stale), the UI, and `TechnicalSources` in `aisdlc-questions`, which reads the key `kind` from the file itself. Add keys, but do not rename or remove any.
- A chunk is "changed" when the hash of its Markdown differs. So a change to `Markdown` or to a reader can mark every chunk of a running feature as changed at its next ingest, and the findings and questions that point to those chunks go stale. Change the output only for a good reason.
- `IngestServiceTest` compares the ingested sample `src/test/resources/order-status-api-design.docx` with a hand-written `.md` file beside it. `aisdlc-contract` has its own copy of the same Word file.
- The command for extra documents, `aisdlc input`, is in `aisdlc-engine` (`InputCommand`). It calls `InputService` here.
- `CommandBase` is the base class of the commands here and in `aisdlc-contract`, `aisdlc-build` and `aisdlc-engine`. A change there reaches all of them.
- A Confluence "Export to Word" file may be HTML with a Word file name. `DocxReader.sniff` finds that from the first bytes, and the message tells the user to save it again in Word.

## Extend it

### Read a new kind of document

`SheetReader` is the best example to copy.

1. If you need a library, add its version to `framework/pom.xml` and the dependency to the `pom.xml` here.
2. Write the reader class with one method `public static Doc read(Path file)`. Give the document headings of level 1 to 3, because chunks start there. Use the helpers in `Blocks`. For a file you cannot read, throw `AisdlcException.usage` with a message that says what to do. For an Office format, call `DocxReader.sniff` first, as the other readers do: it finds a file that is not what its name says, and loading that class also keeps a log message of POI off the console.
3. Register it in `Readers`: a constant, the list `FILE_FORMATS`, the extension in `format`, the reader in `read`, and the text of `refusal`.
4. Write a test like `SheetReaderTest`: make the file in the test, then check `TestSupport.chunkIds`. Update `ReadersTest` and `InputServiceTest`: they use `.pdf`, `.doc` and others as examples of formats that are refused, and they check the refusal text.
5. Add the format to the places that name formats: the description of `InputCommand.Add` in `aisdlc-engine`, the `switch` blocks in `InputsPage` and `DocumentsPage` in `aisdlc-ui`, `docs/usage-guide.md`, and `platform/plugin/skills/ingest/SKILL.md`.

The design itself is still read only from Word: `IngestService.ingest` calls `DocxReader` directly.

### Take something more from a Word file

Word comments were done this way: they become quoted lines under the text they belong to.

1. Find where `DocxReader` meets the content. `parse` walks the body, `paragraph` and `cell` read the text, and `inline` builds the plain form and the Markdown form.
2. If the new content fits an existing block, put it into that block. If not, add a record to `Doc.Block`. The interface is sealed, so also add it to `permits`.
3. Render it in `Markdown.render`. A new kind of block is silently left out until you do.
4. Keep the plain form free of Markdown marks: table keys, chunk IDs and the contract check use it.
5. Copy the test `wordCommentsBecomeBlockquotes` in `IngestServiceTest`, or one of `DocxReaderTest`, which make small Word files with POI.

### Add a setting for reading documents

1. Add the value to `InputSettings`: the record, `DEFAULTS`, the check of its range, and `of`.
2. Add the key under `inputs:` in `aisdlc-core/src/main/resources/aisdlc/core/defaults.yaml` and in `platform/platform.yaml`, with the same value.
3. Use it in `InputService`, or pass it on in `Readers.read`, as `txtSplitLines` is passed to `TextReader`.
4. Extend `settingsComeFromTheConfigurationWithDefaults` in `ReadersTest`. The test `settingsComeFromDefaultsYaml` in `InputServiceTest` fails when the code and the file give different defaults.

## Do not break

- A chunk keeps its ID when its text or its place changes. Questions, findings and clarifications point to these IDs.
- An extra document's chunk is `<name>/<chunk>` everywhere outside its own folder; a design chunk has no prefix. So the name `design` is reserved (`InputNames`).
- `InputService` writes only under `inputs/` and never touches `design/`. It records nothing in the feature's state; the engine does that.
- The design's manifest has none of the extra keys (`name`, `kind`, `format`, `origin`). The test `theDesignManifestHasNoneOfTheExtraSourceKeys` holds that.
- The manifest is written last, after the text, the chunk files and the images (`SourceFiles.write`). Keep that order, so that it never names files that are not there yet.
- Output has Unix line endings and no byte-order mark, and the same input gives the same text on every machine. That is why `SheetReader` always uses US number formats.
