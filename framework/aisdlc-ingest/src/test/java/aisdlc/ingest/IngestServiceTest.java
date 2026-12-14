package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IngestServiceTest {

    static final List<String> SAMPLE_CHUNK_IDS = List.of("preamble", "purpose-and-scope",
            "high-level-functional-requirements", "consumers-and-security", "api-flow", "integration-mappings",
            "oms-order-header", "status-derivation", "carrier-gateway-shipment", "payment-service-payment-summary",
            "final-api-mapping", "non-functional-requirements", "open-points");

    @TempDir
    Path repo;

    Paths paths;
    IngestService service;
    Path docx;

    @BeforeEach
    void setUp() throws IOException {
        paths = new Paths(repo);
        service = new IngestService(repo, TestSupport.CLOCK);
        docx = TestSupport.resource(TestSupport.SAMPLE, repo.resolve("input"));
    }

    private Manifest manifest() {
        return Json.read(paths.designManifest("order-status"), Manifest.class);
    }

    private static Manifest.ChunkEntry chunk(Manifest m, String id) {
        return m.chunks.stream().filter(c -> c.id.equals(id)).findFirst().orElseThrow();
    }

    @Test
    void sampleGivesStableChunkIdsFromHeadingText() {
        IngestService.Result r = service.ingest(docx, "order-status");
        assertThat(r.chunks().stream().map(c -> c.id)).containsExactlyElementsOf(SAMPLE_CHUNK_IDS);
        assertThat(r.chunks()).allSatisfy(c -> assertThat(c.status).isEqualTo("new"));
        assertThat(r.removedChunks()).isEmpty();
    }

    @Test
    void chunkFilesAreNestedAndHaveParents() {
        service.ingest(docx, "order-status");
        Manifest m = manifest();
        Manifest.ChunkEntry oms = chunk(m, "oms-order-header");
        assertThat(oms.heading).isEqualTo("5.1 OMS: order header");
        assertThat(oms.level).isEqualTo(2);
        assertThat(oms.parent).isEqualTo("integration-mappings");
        assertThat(chunk(m, "integration-mappings").parent).isNull();
        assertThat(oms.file).isEqualTo("chunks/oms-order-header.md");
        String parentText = TextFiles.read(paths.chunkFile("order-status", "integration-mappings"));
        assertThat(parentText).startsWith("## 5. Integration mappings\n").contains("### 5.2 Status derivation")
                .contains("### 5.4 Payment Service: payment summary").doesNotContain("## 6. Final API mapping");
        String child = TextFiles.read(paths.chunkFile("order-status", "status-derivation"));
        assertThat(child).startsWith("### 5.2 Status derivation\n").doesNotContain("5.3");
        assertThat(m.chunks.stream().map(c -> c.sha256)).doesNotContainNull();
    }

    @Test
    void sampleHasSevenTablesWithRowKeys() {
        IngestService.Result r = service.ingest(docx, "order-status");
        assertThat(r.tables()).isEqualTo(7);
        DesignModel design = DesignModel.load(paths.featureDir("order-status"));
        assertThat(design.tables()).hasSize(7);

        DesignModel.Table status = design.chunk("status-derivation").orElseThrow().tables().get(0);
        assertThat(status.header()).containsExactly("OMS ordStatus", "Carrier shipStatus", "API status");
        assertThat(status.rows().stream().map(DesignModel.Row::key)).containsExactly("N", "P", "S", "S#2", "C", "X");
        assertThat(status.row("S#2").orElseThrow().cells()).containsExactly("S", "DLV", "DELIVERED");
        assertThat(status.rows().get(0).cells()).containsExactly("N", "(not called)", "RECEIVED");
        assertThat(status.rows().stream().map(DesignModel.Row::sha256)).doesNotHaveDuplicates();

        DesignModel.Table fin = design.chunk("final-api-mapping").orElseThrow().tables().get(0);
        assertThat(fin.header()).containsExactly("API field", "Type", "Mandatory", "Source", "Rule");
        assertThat(fin.rows()).hasSize(11);
        assertThat(fin.rows().get(0).key()).isEqualTo("orderId");
        assertThat(fin.row("shipment.carrier").orElseThrow().cell(4)).isEqualTo("Map the code to the carrier's name");

        DesignModel.Table reqs = design.chunk("high-level-functional-requirements").orElseThrow().tables().get(0);
        assertThat(reqs.rows().stream().map(DesignModel.Row::key)).contains("FR-01", "FR-08");
        assertThat(design.chunk("preamble").orElseThrow().tables()).hasSize(1);
        assertThat(design.findTableByFirstHeader("api field").orElseThrow().chunk().id()).isEqualTo("final-api-mapping");
        assertThat(design.chunkByNumber("5.2").orElseThrow().id()).isEqualTo("status-derivation");
        assertThat(design.chunkByNumber("5").orElseThrow().id()).isEqualTo("integration-mappings");
        assertThat(design.chunkByNumber("9")).isEmpty();
    }

    @Test
    void imageIsSavedLinkedAndListed() throws IOException {
        IngestService.Result r = service.ingest(docx, "order-status");
        assertThat(r.images()).hasSize(1);
        Manifest.ImageEntry img = manifest().images.get(0);
        assertThat(img.file).isEqualTo("images/1.png");
        assertThat(img.chunk).isEqualTo("api-flow");
        assertThat(img.needsDescription).isTrue();
        Path file = paths.imagesDir("order-status").resolve("1.png");
        assertThat(aisdlc.core.Ids.sha256(file)).isEqualTo(img.sha256);
        assertThat(Files.size(file)).isGreaterThan(1000);
        assertThat(TextFiles.read(paths.designMarkdown("order-status")))
                .contains("![Figure 1: Order Status API flow](images/1.png)");
        assertThat(TextFiles.read(paths.chunkFile("order-status", "api-flow")))
                .contains("![Figure 1: Order Status API flow](../images/1.png)");
    }

    @Test
    void designMarkdownHasHeadingsListsAndPipeTables() {
        service.ingest(docx, "order-status");
        String md = TextFiles.read(paths.designMarkdown("order-status"));
        assertThat(md).startsWith("# Order Status API: Solution Design\n");
        assertThat(md).contains("\n## 1. Purpose and scope\n").contains("\n### 5.2 Status derivation\n");
        assertThat(md).contains("| OMS ordStatus | Carrier shipStatus | API status |\n|---|---|---|\n| N | (not called) | RECEIVED |");
        assertThat(md).contains("- Consumers: the mobile app (through the API gateway) and the customer service portal.");
        assertThat(md).contains("1. The client calls `GET /v1/orders/{orderId}/status` with a bearer token.");
        assertThat(md).contains("7. The API writes the audit record (FR-07).");
        assertThat(md).doesNotContain("\r").doesNotContain(Doc.IMAGE_ROOT);
        assertThat(md).endsWith("- Confirm whether order lines should be returned to clients.\n");
    }

    @Test
    void designMarkdownMatchesTheHandWrittenSampleExceptForTheImageLink() {
        service.ingest(docx, "order-status");
        List<String> ours = lines(TextFiles.read(paths.designMarkdown("order-status")));
        List<String> expected = lines(new String(readResource("order-status-api-design.md"), java.nio.charset.StandardCharsets.UTF_8));
        ours.removeIf(l -> l.startsWith("![") || l.startsWith("Figure 1:"));
        expected.removeIf(l -> l.startsWith("!["));
        assertThat(ours).isEqualTo(expected);
    }

    private static List<String> lines(String text) {
        return new java.util.ArrayList<>(text.lines().filter(l -> !l.isBlank()).toList());
    }

    private static byte[] readResource(String name) {
        try (var in = IngestServiceTest.class.getResourceAsStream("/" + name)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theDesignManifestHasNoneOfTheExtraSourceKeys() {
        service.ingest(docx, "order-status");
        com.fasterxml.jackson.databind.JsonNode m = Json.readTree(paths.designManifest("order-status"));
        List<String> keys = new java.util.ArrayList<>();
        m.fieldNames().forEachRemaining(keys::add);
        assertThat(keys).containsExactly("schema", "source", "ingestedAt", "chunks", "removedChunks", "images");
        String text = TextFiles.read(paths.designManifest("order-status"));
        assertThat(text).startsWith("{\n  \"schema\": 1,\n  \"source\": {\n    \"fileName\": \"order-status-api-design.docx\",")
                .doesNotContain("\"origin\"").doesNotContain("\"kind\"").doesNotContain("\"format\"")
                .doesNotContain("\"repoPath\"").doesNotContain("\"name\"");
        assertThat(manifest().name).isNull();
        assertThat(manifest().origin).isNull();
    }

    @Test
    void writesNoBomAndLfOnly() throws IOException {
        service.ingest(docx, "order-status");
        for (Path p : List.of(paths.designMarkdown("order-status"), paths.designManifest("order-status"),
                paths.chunkFile("order-status", "api-flow"))) {
            byte[] bytes = Files.readAllBytes(p);
            assertThat(bytes[0]).isNotEqualTo((byte) 0xEF);
            assertThat(new String(bytes, java.nio.charset.StandardCharsets.UTF_8)).doesNotContain("\r");
        }
    }

    @Test
    void reingestOfUnchangedFileMarksEverythingUnchanged() {
        service.ingest(docx, "order-status");
        IngestService.Result again = service.ingest(docx, "order-status");
        assertThat(again.chunks()).hasSize(13).allSatisfy(c -> assertThat(c.status).isEqualTo("unchanged"));
        assertThat(again.removedChunks()).isEmpty();
        assertThat(again.chunks().stream().map(c -> c.id)).containsExactlyElementsOf(SAMPLE_CHUNK_IDS);
        assertThat(manifest().chunks).allSatisfy(c -> assertThat(c.status).isEqualTo("unchanged"));
    }

    @Test
    void reingestAfterAnEditMarksTheRightChunksChanged() throws IOException {
        service.ingest(docx, "order-status");
        Path edited = TestSupport.editedSample(repo, "edited.docx", doc -> {
            XWPFTable t = doc.getTables().get(3); // 5.2 status derivation
            assertThat(t.getRow(1).getCell(2).getText()).isEqualTo("RECEIVED");
            XWPFRun run = t.getRow(1).getCell(2).getParagraphs().get(0).getRuns().get(0);
            run.setText("NEW", 0);
        });
        IngestService.Result r = service.ingest(edited, "order-status");
        Map<String, String> status = r.chunks().stream().collect(Collectors.toMap(c -> c.id, c -> c.status));
        assertThat(status.get("status-derivation")).isEqualTo("changed");
        assertThat(status.get("integration-mappings")).isEqualTo("changed"); // includes 5.2
        assertThat(status.entrySet().stream().filter(e -> e.getValue().equals("changed")).map(Map.Entry::getKey))
                .containsExactlyInAnyOrder("status-derivation", "integration-mappings");
        assertThat(status.entrySet().stream().filter(e -> e.getValue().equals("unchanged")).count()).isEqualTo(11);
        assertThat(status.get("final-api-mapping")).isEqualTo("unchanged");

        DesignModel design = DesignModel.load(paths.featureDir("order-status"));
        assertThat(design.chunk("status-derivation").orElseThrow().tables().get(0).rows().get(0).cell(2)).isEqualTo("NEW");
        assertThat(manifest().source.sha256).isNotEqualTo(aisdlc.core.Ids.sha256(docx));
    }

    @Test
    void renamedHeadingKeepsItsIdThroughTheNumberFreeText() throws IOException {
        service.ingest(docx, "order-status");
        // renumber 5.2 to 5.3: the text changes, the ID does not
        Path edited = TestSupport.editedSample(repo, "renumbered.docx", doc -> {
            for (XWPFParagraph p : doc.getParagraphs()) {
                if (p.getText().equals("5.2 Status derivation")) {
                    p.getRuns().get(0).setText("5.9 Status derivation", 0);
                }
            }
        });
        IngestService.Result r = service.ingest(edited, "order-status");
        Manifest.ChunkEntry c = r.chunks().stream().filter(x -> x.id.equals("status-derivation")).findFirst().orElseThrow();
        assertThat(c.status).isEqualTo("changed");
        assertThat(c.heading).isEqualTo("5.9 Status derivation");
        assertThat(r.chunks().stream().map(x -> x.id)).containsExactlyElementsOf(SAMPLE_CHUNK_IDS);
    }

    @Test
    void newAndRemovedSectionsAreListed() throws IOException {
        service.ingest(docx, "order-status");
        Path edited = TestSupport.editedSample(repo, "sections.docx", doc -> {
            for (XWPFParagraph p : doc.getParagraphs()) {
                if (p.getText().equals("8. Open points")) {
                    p.getRuns().get(0).setText("8. Rollout plan", 0);
                }
                if (p.getText().equals("7. Non-functional requirements")) {
                    p.getRuns().get(0).setText("7. Open points", 0); // a new heading with an old text
                }
            }
        });
        IngestService.Result r = service.ingest(edited, "order-status");
        Map<String, String> status = r.chunks().stream().collect(Collectors.toMap(c -> c.id, c -> c.status));
        assertThat(status).containsEntry("rollout-plan", "new");
        assertThat(status).containsEntry("open-points", "changed");
        assertThat(r.removedChunks()).containsExactly("non-functional-requirements");
        assertThat(paths.chunkFile("order-status", "non-functional-requirements")).doesNotExist();
        assertThat(paths.chunkFile("order-status", "rollout-plan")).exists();
        assertThat(manifest().removedChunks).containsExactly("non-functional-requirements");
    }

    @Test
    void ingestRecordsFactsInTheFeatureState() {
        TestSupport.startFeature(repo, "order-status");
        IngestService.Result r = service.ingest(docx, "order-status");
        assertThat(r.stateRecorded()).isTrue();
        FeatureState s = new StateStore(repo, TestSupport.CLOCK).read("order-status");
        assertThat(s.ingest.source).isEqualTo(TestSupport.SAMPLE);
        assertThat(s.ingest.sha256).isEqualTo(r.sha256());
        assertThat(s.ingest.at).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(s.history).extracting(h -> h.event).contains("ingest");
    }

    @Test
    void withoutStateTheIngestStillWorks() {
        assertThat(service.ingest(docx, "order-status").stateRecorded()).isFalse();
    }

    @Test
    void refusesAFileThatIsNotOoxml() throws IOException {
        Path html = repo.resolve("export.docx");
        Files.writeString(html, "MIME-Version: 1.0\nContent-Type: multipart/related\n");
        assertThatThrownBy(() -> service.ingest(html, "order-status"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("not an OOXML").contains("MIME").contains("Q-024");
                });
        assertThat(paths.designDir("order-status")).doesNotExist();
    }

    @Test
    void refusesAZipThatIsNotAWordFile() throws IOException {
        Path zip = repo.resolve("fake.docx");
        try (var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new java.util.zip.ZipEntry("hello.txt"));
            out.write("hi".getBytes());
            out.closeEntry();
        }
        assertThatThrownBy(() -> service.ingest(zip, "order-status"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(2));
    }

    @Test
    void refusesAMissingFileAndABadFeatureName() {
        assertThatThrownBy(() -> service.ingest(repo.resolve("nope.docx"), "order-status"))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("not found");
        assertThatThrownBy(() -> service.ingest(docx, "Bad Name")).isInstanceOf(AisdlcException.class);
    }

    @Test
    void wordCommentsBecomeBlockquotes() throws IOException {
        Path edited = TestSupport.editedSample(repo, "commented.docx", doc -> {
            XWPFParagraph target = doc.getParagraphs().stream()
                    .filter(p -> p.getText().startsWith("The Order Status API gives")).findFirst().orElseThrow();
            java.math.BigInteger id = java.math.BigInteger.ZERO;
            org.apache.poi.xwpf.usermodel.XWPFComment c = doc.createComments().createComment(id);
            c.setAuthor("Reviewer");
            c.createParagraph().createRun().setText("Is the carrier call in scope?");
            target.getCTP().addNewCommentRangeStart().setId(id);
            target.getCTP().addNewCommentRangeEnd().setId(id);
            target.createRun().getCTR().addNewCommentReference().setId(id);
        });
        service.ingest(edited, "order-status");
        String chunk = TextFiles.read(paths.chunkFile("order-status", "purpose-and-scope"));
        assertThat(chunk).contains("> Comment: Is the carrier call in scope? (Reviewer)");
        assertThat(chunk.indexOf("> Comment:")).isGreaterThan(chunk.indexOf("The Order Status API gives"));
    }

    @Test
    void duplicateHeadingsGetTheirParentAsPrefix() throws IOException {
        Path file = repo.resolve("dups.docx");
        try (XWPFDocument doc = new XWPFDocument(); var out = Files.newOutputStream(file)) {
            heading(doc, "Heading1", "1. Alpha");
            heading(doc, "Heading2", "1.1 Notes");
            doc.createParagraph().createRun().setText("first notes");
            heading(doc, "Heading1", "2. Beta");
            heading(doc, "Heading2", "2.1 Notes");
            doc.createParagraph().createRun().setText("second notes");
            doc.write(out);
        }
        IngestService.Result r = service.ingest(file, "dups");
        assertThat(r.chunks().stream().map(c -> c.id)).containsExactly("alpha", "notes", "beta", "beta-notes");
        assertThat(r.chunks().get(3).parent).isEqualTo("beta");
    }

    private static void heading(XWPFDocument doc, String style, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setStyle(style);
        p.createRun().setText(text);
    }

    @Test
    void emptyDocumentIsRefused() throws IOException {
        Path file = repo.resolve("empty.docx");
        try (XWPFDocument doc = new XWPFDocument(); var out = Files.newOutputStream(file)) {
            doc.write(out);
        }
        assertThatThrownBy(() -> service.ingest(file, "order-status"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(2));
    }
}
