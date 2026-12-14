package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InputServiceTest {

    static final String F = "order-status";
    static final String IA = String.join("\n",
            "# Scope", "The API reads orders.", "",
            "# Fields", "| Field | Rule |", "|---|---|", "| orderId | copy |", "",
            "# Errors", "404 means not found.", "");

    @TempDir
    Path tmp;

    Path repo;
    Path outside;
    Paths paths;
    Clock.Manual clock;
    InputService service;

    @BeforeEach
    void setUp() throws IOException {
        repo = Files.createDirectories(tmp.resolve("repo"));
        outside = Files.createDirectories(tmp.resolve("outside"));
        paths = new Paths(repo);
        clock = Clock.manual(Instant.parse("2026-12-14T10:00:00Z"));
        service = new InputService(repo, clock, InputSettings.DEFAULTS);
    }

    private InputService.AddResult add(String... files) {
        return service.add(F, List.of(files), null, null);
    }

    private static AisdlcException usage(Runnable r) {
        try {
            r.run();
        } catch (AisdlcException e) {
            assertThat(e.exitCode()).isEqualTo(2);
            return e;
        }
        throw new AssertionError("expected a usage error");
    }

    // ---- one file ----

    @Test
    void aMarkdownFileBecomesASourceWithItsTextChunksAndManifest() throws IOException {
        Path file = TestSupport.text(outside.resolve("IA-12 Interface Agreement.md"), IA);
        InputService.AddResult r = add(file.toString());
        assertThat(r.skipped()).isEmpty();
        InputService.Added a = r.added().get(0);
        assertThat(a.name()).isEqualTo("ia-12-interface-agreement");
        assertThat(a.kind()).isEqualTo("both");
        assertThat(a.format()).isEqualTo("md");
        assertThat(a.origin()).isEqualTo(file.toString());
        assertThat(a.chunks()).isEqualTo(3);
        assertThat(a.reAdded()).isFalse();
        assertThat(a.changedChunks()).isEmpty();
        assertThat(a.removedChunks()).isEmpty();

        Path dir = paths.inputDir(F, a.name());
        assertThat(TextFiles.read(dir.resolve("text.md"))).startsWith("## Scope\n\nThe API reads orders.\n\n## Fields\n");
        assertThat(TextFiles.read(dir.resolve("chunks/fields.md"))).isEqualTo("## Fields\n\n| Field | Rule |\n|---|---|\n| orderId | copy |\n");
        JsonNode m = Json.readTree(paths.inputManifest(F, a.name()));
        List<String> keys = new ArrayList<>();
        m.fieldNames().forEachRemaining(keys::add);
        assertThat(keys).containsExactly("schema", "name", "kind", "format", "origin", "source", "ingestedAt", "chunks",
                "removedChunks", "images");
        assertThat(m.get("name").asText()).isEqualTo("ia-12-interface-agreement");
        JsonNode origin = m.get("origin");
        List<String> originKeys = new ArrayList<>();
        origin.fieldNames().forEachRemaining(originKeys::add);
        assertThat(originKeys).containsExactly("path", "repoPath", "url", "sha256", "addedAt", "fetchedAt");
        assertThat(origin.get("path").asText()).isEqualTo(file.toString());
        assertThat(origin.get("repoPath").isNull()).isTrue();
        assertThat(origin.get("url").isNull()).isTrue();
        assertThat(origin.get("fetchedAt").isNull()).isTrue();
        assertThat(origin.get("sha256").asText()).isEqualTo(Ids.sha256(file));
        assertThat(origin.get("addedAt").asText()).isEqualTo("2026-12-14T10:00:00Z");
        assertThat(m.get("source").get("fileName").asText()).isEqualTo("IA-12 Interface Agreement.md");
        assertThat(m.get("chunks").findValuesAsText("id")).containsExactly("scope", "fields", "errors");
        assertThat(m.get("chunks").get(1).get("file").asText()).isEqualTo("chunks/fields.md");
    }

    @Test
    void aFileInsideTheRepoGetsItsRepoPath() throws IOException {
        Path file = TestSupport.text(repo.resolve("docs/specs/api notes.md"), IA);
        InputService.Added a = add(file.toString()).added().get(0);
        Manifest m = Json.read(paths.inputManifest(F, a.name()), Manifest.class);
        assertThat(m.origin.repoPath).isEqualTo("docs/specs/api notes.md");
        assertThat(m.origin.path).isEqualTo(file.toString());
    }

    @Test
    void theServiceWritesOnlyUnderInputs() throws IOException {
        TestSupport.startFeature(repo, F);
        String stateBefore = Ids.sha256(paths.stateFile(F));
        add(TestSupport.text(outside.resolve("ia.md"), IA).toString());
        assertThat(Ids.sha256(paths.stateFile(F))).isEqualTo(stateBefore);
        assertThat(paths.designDir(F)).doesNotExist();
        try (var s = Files.list(paths.featureDir(F))) {
            assertThat(s.map(p -> p.getFileName().toString())).containsExactly("inputs");
        }
    }

    // ---- paths, folders and refusals ----

    @Test
    void aFolderGivesItsTopLevelFilesAndSkipsTheFormatsNotRead() throws IOException {
        Path folder = outside.resolve("inputs folder");
        TestSupport.text(folder.resolve("b-notes.txt"), "Some notes.");
        TestSupport.text(folder.resolve("a-agreement.md"), IA);
        TestSupport.text(folder.resolve("c-scan.pdf"), "%PDF-1.4");
        TestSupport.text(folder.resolve("d-old.doc"), "binary");
        TestSupport.text(folder.resolve("~$agreement.docx"), "lock");
        TestSupport.text(folder.resolve("sub/e-deeper.md"), IA);
        SheetReaderTest.workbook(folder.resolve("f-mapping.xlsx"));

        InputService.AddResult r = add(folder.toString());
        assertThat(r.added()).extracting(InputService.Added::name).containsExactly("a-agreement", "b-notes", "f-mapping");
        assertThat(r.added()).extracting(InputService.Added::format).containsExactly("md", "txt", "xlsx");
        assertThat(r.skipped()).extracting(InputService.Skipped::path).containsExactly(
                folder.resolve("c-scan.pdf").toString(), folder.resolve("d-old.doc").toString(),
                folder.resolve("~$agreement.docx").toString());
        assertThat(r.skipped().get(0).reason())
                .isEqualTo("c-scan.pdf: this format is not read; save it as .docx, .xlsx, .pptx, .md or .txt and add it again");
        assertThat(r.skipped().get(1).reason()).startsWith("d-old.doc: this format is not read");
        assertThat(r.skipped().get(2).reason()).contains("lock file");
        assertThat(InputModel.find(repo, F, "e-deeper")).isEmpty();

        Map<String, Object> json = r.toMap();
        assertThat(json).containsOnlyKeys("added", "skipped");
        assertThat(Json.compact(json)).contains("\"name\":\"a-agreement\"").contains("\"reason\":\"c-scan.pdf: this format");
    }

    @Test
    void quotedPathsWithSpacesAreRead() throws IOException {
        Path one = TestSupport.text(outside.resolve("my docs/first file.md"), IA);
        Path two = TestSupport.text(outside.resolve("my docs/second file.txt"), "text");
        Path three = TestSupport.text(outside.resolve("my docs/third file.md"), IA);
        InputService.AddResult r = service.add(F, List.of("  \"" + one + "\" ", "'" + two + "'", "\"my docs/third file.md\""),
                null, null, outside);
        assertThat(r.skipped()).isEmpty();
        assertThat(r.added()).extracting(InputService.Added::name).containsExactly("first-file", "second-file", "third-file");
        assertThat(r.added().get(2).origin()).isEqualTo(three.toString());
        assertThat(InputService.unquote("\"C:\\My docs\\a.md")).isEqualTo("C:\\My docs\\a.md");
        assertThat(InputService.unquote("C:\\My docs\"")).isEqualTo("C:\\My docs");
    }

    @Test
    void aMissingPathIsAUsageErrorAloneAndSkippedAmongOthers() throws IOException {
        AisdlcException e = usage(() -> add(outside.resolve("nope.md").toString()));
        assertThat(e.getMessage()).isEqualTo("no such file or folder: " + outside.resolve("nope.md"));
        Path ok = TestSupport.text(outside.resolve("ok.md"), IA);
        InputService.AddResult r = add(ok.toString(), "missing.md");
        assertThat(r.added()).hasSize(1);
        assertThat(r.skipped()).containsExactly(new InputService.Skipped("missing.md", "no such file or folder: missing.md"));
    }

    @Test
    void aFormatNotReadIsAUsageErrorWhenItIsTheOneFileNamed() throws IOException {
        Path pdf = TestSupport.text(outside.resolve("IA.pdf"), "%PDF");
        assertThat(usage(() -> add(pdf.toString())).getMessage())
                .isEqualTo("IA.pdf: this format is not read; save it as .docx, .xlsx, .pptx, .md or .txt and add it again");
        assertThat(paths.inputsDir(F)).doesNotExist();
    }

    @Test
    void anOverSizeFileIsRefusedAloneAndSkippedInAFolder() throws IOException {
        InputService small = new InputService(repo, clock, new InputSettings(1, 200));
        Path big = outside.resolve("big/big.txt");
        TestSupport.text(big, "x".repeat(1024 * 1024 + 1));
        TestSupport.text(outside.resolve("big/fine.txt"), "fine");
        AisdlcException e = usage(() -> small.add(F, List.of(big.toString()), null, null));
        assertThat(e.getMessage()).isEqualTo("big.txt is over inputs.maxFileMb (1 MB)");
        InputService.AddResult r = small.add(F, List.of(big.getParent().toString()), null, null);
        assertThat(r.added()).extracting(InputService.Added::name).containsExactly("fine");
        assertThat(r.skipped()).extracting(InputService.Skipped::reason).containsExactly("big.txt is over inputs.maxFileMb (1 MB)");
    }

    @Test
    void aFileItsReaderRefusesIsSkippedInAFolderAndAUsageErrorAlone() throws IOException {
        Path folder = outside.resolve("mixed");
        Path bad = TestSupport.text(folder.resolve("broken.docx"), "<html>Word HTML</html>");
        TestSupport.text(folder.resolve("empty.md"), "\n\n");
        TestSupport.text(folder.resolve("good.md"), IA);
        InputService.AddResult r = add(folder.toString());
        assertThat(r.added()).extracting(InputService.Added::name).containsExactly("good");
        assertThat(r.skipped()).extracting(InputService.Skipped::reason).satisfiesExactly(
                reason -> assertThat(reason).contains("not an OOXML .docx"),
                reason -> assertThat(reason).isEqualTo("empty.md has no headings, text or tables to read"));
        assertThat(usage(() -> add(bad.toString())).getMessage()).contains("not an OOXML .docx");
    }

    @Test
    void kindIsCheckedAndAppliesToEveryFile() throws IOException {
        Path a = TestSupport.text(outside.resolve("a.md"), IA);
        Path b = TestSupport.text(outside.resolve("b.md"), IA);
        InputService.AddResult r = service.add(F, List.of(a.toString(), b.toString()), "Technical", null);
        assertThat(r.added()).extracting(InputService.Added::kind).containsExactly("technical", "technical");
        assertThat(usage(() -> service.add(F, List.of(a.toString()), "design", null)).getMessage())
                .contains("functional, technical or both");
    }

    // ---- names ----

    @Test
    void namesAreUniqueWithinOneCommandAndAgainstExistingSources() throws IOException {
        add(TestSupport.text(outside.resolve("notes.md"), IA).toString());
        Path one = TestSupport.text(outside.resolve("x/notes.txt"), "one");
        Path two = TestSupport.text(outside.resolve("y/Notes.md"), IA);
        Path design = TestSupport.text(outside.resolve("design.md"), IA);
        InputService.AddResult r = add(one.toString(), two.toString(), design.toString());
        assertThat(r.added()).extracting(InputService.Added::name).containsExactly("notes-2", "notes-3", "design-2");
        assertThat(r.added()).noneMatch(InputService.Added::reAdded);
        assertThat(service.list(F)).extracting(InputModel.Source::name)
                .containsExactly("design-2", "notes", "notes-2", "notes-3");
    }

    @Test
    void nameIsForOneFile() throws IOException {
        Path a = TestSupport.text(outside.resolve("two/a.md"), IA);
        TestSupport.text(outside.resolve("two/b.md"), IA);
        assertThat(usage(() -> service.add(F, List.of(a.getParent().toString()), null, "tech")).getMessage())
                .contains("--name is for a single file").contains("2 files");
        assertThat(paths.inputsDir(F)).doesNotExist();
        assertThat(service.add(F, List.of(a.toString()), null, "tech").added().get(0).name()).isEqualTo("tech");
        assertThat(usage(() -> service.add(F, List.of(a.toString()), null, "Bad Name")).getMessage()).contains("[a-z0-9]");
        assertThat(usage(() -> service.add(F, List.of(a.toString()), null, "design")).getMessage()).contains("reserved");
    }

    // ---- adding again ----

    @Test
    void addingTheSameFileAgainKeepsChunkIdsAndReportsChangedAndRemovedChunks() throws IOException {
        Path file = TestSupport.text(outside.resolve("ia.md"), IA);
        service.add(F, List.of(file.toString()), "technical", null);
        Files.writeString(file, String.join("\n",
                "# Scope", "The API reads orders.", "",
                "# Fields", "| Field | Rule |", "|---|---|", "| orderId | trim |", "",
                "# Security", "OAuth.", ""));
        clock.advance(Duration.ofHours(1));
        InputService.Added again = add(file.toString()).added().get(0);
        assertThat(again.name()).isEqualTo("ia");
        assertThat(again.reAdded()).isTrue();
        assertThat(again.kind()).isEqualTo("technical");
        assertThat(again.changedChunks()).containsExactly("ia/fields");
        assertThat(again.removedChunks()).containsExactly("ia/errors");

        Manifest m = Json.read(paths.inputManifest(F, "ia"), Manifest.class);
        Map<String, String> status = m.chunks.stream().collect(Collectors.toMap(c -> c.id, c -> c.status));
        assertThat(status).containsExactlyInAnyOrderEntriesOf(Map.of("scope", "unchanged", "fields", "changed", "security", "new"));
        assertThat(m.removedChunks).containsExactly("errors");
        assertThat(m.origin.addedAt).isEqualTo("2026-12-14T10:00:00Z");
        assertThat(m.ingestedAt).isEqualTo("2026-12-14T11:00:00Z");
        assertThat(m.origin.sha256).isEqualTo(Ids.sha256(file));
        assertThat(paths.inputDir(F, "ia").resolve("chunks/errors.md")).doesNotExist();
        assertThat(paths.inputDir(F, "ia").resolve("chunks/security.md")).exists();
        assertThat(service.list(F)).hasSize(1);
    }

    @Test
    void addingAnotherFileWithTheNameOfASourceReplacesThatSource() throws IOException {
        add(TestSupport.text(outside.resolve("ia.md"), IA).toString());
        Path v2 = TestSupport.text(outside.resolve("IA v2.md"), IA.replace("404 means not found.", "404: no order."));
        InputService.Added a = service.add(F, List.of(v2.toString()), null, "ia").added().get(0);
        assertThat(a.reAdded()).isTrue();
        assertThat(a.changedChunks()).containsExactly("ia/errors");
        assertThat(a.origin()).isEqualTo(v2.toString());
    }

    @Test
    void aSourceInsideTheRepoIsFoundAgainByItsRepoPath() throws IOException {
        Path file = TestSupport.text(repo.resolve("docs/ia.md"), IA);
        add(file.toString());
        Manifest m = Json.read(paths.inputManifest(F, "ia"), Manifest.class);
        m.origin.path = "Z:\\elsewhere\\docs\\ia.md"; // as written on another machine
        Json.write(paths.inputManifest(F, "ia"), m);
        InputService.Added again = service.add(F, List.of("docs/ia.md"), null, null, repo).added().get(0);
        assertThat(again.name()).isEqualTo("ia");
        assertThat(again.reAdded()).isTrue();
    }

    // ---- the read side ----

    @Test
    void listSaysWhenTheOriginChangedOrIsGone() throws IOException {
        Path file = TestSupport.text(outside.resolve("ia.md"), IA);
        add(file.toString());
        InputModel.Source s = service.list(F).get(0);
        assertThat(s.changed()).isNull();
        assertThat(s.kind()).isEqualTo("both");
        assertThat(s.format()).isEqualTo("md");
        assertThat(s.origin().path).isEqualTo(file.toString());
        assertThat(s.chunks()).extracting(InputModel.Chunk::id).containsExactly("ia/scope", "ia/fields", "ia/errors");
        assertThat(s.chunks().get(1).file()).isEqualTo("docs/aisdlc/order-status/inputs/ia/chunks/fields.md");
        assertThat(s.chunks().get(1).heading()).isEqualTo("Fields");
        assertThat(s.chunks().get(1).status()).isEqualTo("new");

        Files.writeString(file, IA + "\nMore.\n");
        assertThat(service.list(F).get(0).changed()).isEqualTo("changed since it was added");
        Files.delete(file);
        assertThat(service.list(F).get(0).changed()).isEqualTo("no longer at its path");
    }

    @Test
    void theModelFindsSourcesAndTakesQualifiedIdsApart() throws IOException {
        add(TestSupport.text(outside.resolve("b.md"), IA).toString(), TestSupport.text(outside.resolve("a.txt"), "x").toString());
        assertThat(InputModel.load(repo, F)).extracting(InputModel.Source::name).containsExactly("a", "b");
        assertThat(InputModel.allChunks(repo, F)).extracting(InputModel.Chunk::id)
                .containsExactly("a/text", "b/scope", "b/fields", "b/errors");
        assertThat(InputModel.find(repo, F, "b")).isPresent();
        assertThat(InputModel.find(repo, F, "c")).isEmpty();
        assertThat(InputModel.find(repo, F, "../x")).isEmpty();
        assertThat(InputModel.isQualified("b/scope")).isTrue();
        assertThat(InputModel.isQualified("scope")).isFalse();
        assertThat(InputModel.isQualified("design/scope")).isFalse();
        assertThat(InputModel.isQualified("b/Scope")).isFalse();
        assertThat(InputModel.split("b/fields")).isEqualTo(new InputModel.Ref("b", "fields"));
        assertThatThrownBy(() -> InputModel.split("fields")).isInstanceOf(AisdlcException.class);
        assertThat(InputService.qualified("b", "fields")).isEqualTo("b/fields");
        assertThat(InputModel.load(repo, "other-feature")).isEmpty();
    }

    @Test
    void slidesBecomeASourceWithImagesNeedingADescription() throws IOException {
        Path deck = SlidesReaderTest.deck(outside.resolve("Kick-off.pptx"));
        InputService.Added a = add(deck.toString()).added().get(0);
        assertThat(a.name()).isEqualTo("kick-off");
        assertThat(a.format()).isEqualTo("pptx");
        assertThat(a.imagesNeedingDescription()).isEqualTo(2);
        Path images = paths.inputDir(F, "kick-off").resolve("images");
        assertThat(Ids.sha256(images.resolve("1.png"))).isEqualTo(Ids.sha256(SlidesReaderTest.RED));
        assertThat(images.resolve("2.png")).exists();
        assertThat(TextFiles.read(paths.inputDir(F, "kick-off").resolve("text.md"))).contains("![image](images/1.png)");
        assertThat(InputModel.find(repo, F, "kick-off").orElseThrow().imagesNeedingDescription()).isEqualTo(2);
    }

    @Test
    void aWorkbookSourceKeysItsRowsByTheFirstColumn() throws IOException {
        Path book = SheetReaderTest.workbook(outside.resolve("mapping.xlsx"));
        add(book.toString());
        DesignModel.Table t = tableOf("mapping", "field-mapping");
        assertThat(t.rows()).extracting(DesignModel.Row::key).containsExactly("orderId", "status", "orderId#2");
        assertThat(InputModel.find(repo, F, "mapping").orElseThrow().chunks()).extracting(InputModel.Chunk::id)
                .containsExactly("mapping/field-mapping", "mapping/status-codes", "mapping/empty");
    }

    private DesignModel.Table tableOf(String source, String chunk) {
        Manifest m = Json.read(paths.inputManifest(F, source), Manifest.class);
        Manifest.TableEntry t = m.chunks.stream().filter(c -> c.id.equals(chunk)).findFirst().orElseThrow().tables.get(0);
        return new DesignModel.Table(t.index, t.header, t.rows.stream()
                .map(r -> new DesignModel.Row(r.key, r.cells, r.sha256)).toList());
    }

    // ---- URLs ----

    @Test
    void aFetchedPageIsASourceOfFormatUrl() {
        String url = "https://www.example.com/docs/api-guide.html";
        String text = "# Intro\nThe guide.\n\n## Details\nMore.\n";
        InputService.Added a = service.addText(F, url, text, "functional", null);
        assertThat(a.name()).isEqualTo("example-com-api-guide");
        assertThat(a.format()).isEqualTo("url");
        assertThat(a.origin()).isEqualTo(url);
        assertThat(a.kind()).isEqualTo("functional");
        Manifest m = Json.read(paths.inputManifest(F, a.name()), Manifest.class);
        assertThat(m.origin.url).isEqualTo(url);
        assertThat(m.origin.path).isNull();
        assertThat(m.origin.repoPath).isNull();
        assertThat(m.origin.fetchedAt).isEqualTo("2026-12-14T10:00:00Z");
        assertThat(m.origin.sha256).isEqualTo(Ids.sha256(text));
        assertThat(m.chunks).extracting(c -> c.id).containsExactly("intro", "details");
        assertThat(service.list(F).get(0).changed()).isNull();

        clock.advance(Duration.ofMinutes(5));
        InputService.Added again = service.addText(F, url, text.replace("More.", "Much more."), null, null);
        assertThat(again.name()).isEqualTo("example-com-api-guide");
        assertThat(again.reAdded()).isTrue();
        assertThat(again.kind()).isEqualTo("functional");
        // "Details" is a sub-section of "Intro": both chunks hold the changed text
        assertThat(again.changedChunks()).containsExactly("example-com-api-guide/intro", "example-com-api-guide/details");
        assertThat(Json.read(paths.inputManifest(F, a.name()), Manifest.class).origin.fetchedAt).isEqualTo("2026-12-14T10:05:00Z");
        assertThat(InputService.urlName("https://dev.example.org/")).isEqualTo("dev-example-org");
        assertThat(usage(() -> service.addText(F, url, "  \n", null, null)).getMessage()).contains("no text");
    }

    // ---- remove and hashes ----

    @Test
    void removeDeletesTheSourceAndReturnsItsQualifiedChunkIds() throws IOException {
        add(TestSupport.text(outside.resolve("ia.md"), IA).toString());
        InputService.Removed r = service.remove(F, "ia");
        assertThat(r.name()).isEqualTo("ia");
        assertThat(r.qualifiedChunkIds()).containsExactly("ia/scope", "ia/fields", "ia/errors");
        assertThat(paths.inputDir(F, "ia")).doesNotExist();
        assertThat(usage(() -> service.remove(F, "ia")).getMessage()).isEqualTo("no source named ia");
        assertThat(usage(() -> service.remove(F, "design")).getMessage())
                .isEqualTo("the design is not an extra source: ingest it again to change it");
        assertThat(usage(() -> service.remove(F, "../ia")).getMessage()).isEqualTo("no source named ../ia");
    }

    @Test
    void fileHashesCoverEveryFileUnderInputs() throws IOException {
        assertThat(service.fileHashes(F)).isEmpty();
        add(TestSupport.text(outside.resolve("ia.md"), IA).toString(), SlidesReaderTest.deck(outside.resolve("deck.pptx")).toString());
        Map<String, String> hashes = service.fileHashes(F);
        assertThat(hashes).containsKeys("inputs/ia/manifest.json", "inputs/ia/text.md", "inputs/ia/chunks/scope.md",
                "inputs/deck/images/1.png");
        assertThat(hashes.get("inputs/ia/manifest.json")).isEqualTo(Ids.sha256(paths.inputManifest(F, "ia")));
        assertThat(new ArrayList<>(hashes.keySet())).isSorted();
        assertThat(hashes).hasSize(2 * 2 + 3 + 3 + 2);
    }

    @Test
    void settingsComeFromDefaultsYaml() {
        assertThat(InputSettings.of(Config.load(repo, Locations.of(null, null)))).isEqualTo(InputSettings.DEFAULTS);
    }
}
