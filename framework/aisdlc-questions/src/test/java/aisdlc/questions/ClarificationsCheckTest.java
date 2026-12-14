package aisdlc.questions;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.questions.ClarificationsCheck.Failure;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class ClarificationsCheckTest {

    public static final String VALID = """
            # Clarifications: order-status

            ## Clarifications

            ### C-001: Status is set at ship time
            - Questions: GQ-001
            - Chunks: status-derivation
            - Decision: Set at ship time.
              It continues on a second line.
            - Source: developer, in chat

            ## Corrections to the design

            ### C-002: Flow step 4 is wrong
            - Questions: GQ-002
            - Chunks: api-flow
            - Design says: call carrier first.
            - Correct: call OMS first.
            - Owner: Design owner

            ## Deviations from the contract

            ### D-001: Field name differs
            - Findings: F-001, F-002
            - Questions: GQ-003
            - Owner: API designer
            - Side: Contract
            - Build: uses orderId

            ## Assumptions

            ### A-001: Time zone is UTC
            - Question: GQ-004
            - Stakes: high
            - Assumed: UTC
            - Answerer: ba
            - Findings: F-003 (only if it covers a finding)

            ## Deferred

            None.

            ## Requirements

            - FR-01: Return the status. Changed by: C-001, D-001.
            - FR-02: Derive it. Changed by: none.
            - FR-10: Latency.
            """;

    private static Set<String> set(String... s) {
        return new LinkedHashSet<>(List.of(s));
    }

    private static List<String> codes(ClarificationsCheck.Result r) {
        return r.failures().stream().map(Failure::code).toList();
    }

    @Test
    void aValidFilePasses() {
        ClarificationsCheck.Result r = ClarificationsCheck.check(VALID, set("F-001", "F-002", "F-003"),
                set("FR-01", "FR-02", "FR-10"));
        assertThat(r.failures()).isEmpty();
        assertThat(r.ok()).isTrue();
    }

    @Test
    void theParserReadsItemsKeysAndRequirements() {
        ClarificationsDoc doc = ClarificationsDoc.parse(VALID);
        assertThat(doc.sections()).containsExactlyElementsOf(ClarificationsDoc.SECTIONS);
        assertThat(doc.items()).extracting(ClarificationsDoc.Item::id).containsExactly("C-001", "C-002", "D-001", "A-001");
        ClarificationsDoc.Item c1 = doc.items().get(0);
        assertThat(c1.title()).isEqualTo("Status is set at ship time");
        assertThat(c1.key("Decision")).isEqualTo("Set at ship time. It continues on a second line.");
        assertThat(doc.items().get(2).key("Side")).isEqualTo("Contract");
        assertThat(doc.requirements()).extracting(ClarificationsDoc.Requirement::id).containsExactly("FR-01", "FR-02", "FR-10");
        assertThat(doc.requirements().get(0).changedBy()).containsExactly("C-001", "D-001");
        assertThat(doc.requirements().get(1).changedBy()).isEmpty();
        assertThat(doc.requirements().get(0).text()).isEqualTo("Return the status.");
    }

    @Test
    void anInvalidFileReportsEveryListedFailure() {
        String bad = """
                # Clarifications: x

                ## Clarifications

                ### C-001: ok
                - Findings: F-001

                ## Corrections to the design

                None.

                ## Deviations from the contract

                ### D-001: no owner, no side
                - Findings: F-002

                ### D-002: bad side
                - Owner: Someone
                - Side: maybe

                ## Assumptions

                ### A-001: nothing
                - Assumed: x

                ### A-002: wrong stakes
                - Question: GQ-007
                - Stakes: urgent

                ## Deferred

                None.

                ## Requirements

                - FR-01: only this one.
                """;
        ClarificationsCheck.Result r = ClarificationsCheck.check(bad, set("F-001", "F-002", "F-003"), set("FR-01", "FR-02"));
        assertThat(codes(r)).containsExactlyInAnyOrder("deviation-owner", "deviation-side", "deviation-side",
                "assumption-question", "assumption-stakes", "assumption-stakes", "finding-unreferenced",
                "requirement-missing");
        assertThat(r.messages()).anyMatch(m -> m.contains("D-001") && m.contains("Owner"))
                .anyMatch(m -> m.contains("D-001") && m.contains("Side"))
                .anyMatch(m -> m.contains("D-002") && m.contains("'maybe'"))
                .anyMatch(m -> m.contains("A-001") && m.contains("Question"))
                .anyMatch(m -> m.contains("A-001") && m.contains("Stakes"))
                .anyMatch(m -> m.contains("F-003"))
                .anyMatch(m -> m.contains("FR-02"));
        assertThat(r.failures()).filteredOn(f -> f.code().equals("finding-unreferenced")).extracting(Failure::item)
                .containsExactly("F-003");
    }

    @Test
    void aMissingSectionIsReported() {
        String noReq = VALID.substring(0, VALID.indexOf("## Requirements"));
        ClarificationsCheck.Result r = ClarificationsCheck.check(noReq, set(), set("FR-01"));
        assertThat(codes(r)).containsExactly("missing-section", "requirement-missing");
    }

    @Test
    void theUntouchedTemplateFails() throws Exception {
        String template;
        try (InputStream in = getClass().getResourceAsStream("/platform/templates/clarifications.md")) {
            template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        ClarificationsCheck.Result r = ClarificationsCheck.check(template, set("F-001"), set("FR-01", "FR-02"));
        assertThat(codes(r)).contains("example-left", "deviation-side", "assumption-stakes");
        assertThat(r.failures()).filteredOn(f -> f.code().equals("example-left")).hasSizeGreaterThanOrEqualTo(5);
    }

    @Test
    void checkReadsTheFeatureFolder(@TempDir Path tmp) throws Exception {
        Path feature = tmp.resolve("docs/aisdlc/order-status");
        Files.createDirectories(feature.resolve("design/chunks"));
        assertThat(codes(ClarificationsCheck.check(tmp, "order-status"))).containsExactly("missing-file");

        Files.writeString(feature.resolve("clarifications.md"), VALID);
        Files.writeString(feature.resolve("design/chunks/requirements.md"),
                "| FR-01 | a |\n| FR-02 | b |\n| FR-10 | c |\n");
        Files.writeString(feature.resolve("design/chunks/api-flow.md"), "Step 7 writes the audit (FR-07).\nAgain FR-01.\n");
        Files.writeString(feature.resolve("findings.json"), """
                {"schema":1,"findings":[
                  {"id":"F-001","status":"open"},{"id":"F-002","status":"open"},
                  {"id":"F-003","status":"open"},{"id":"F-004","status":"resolved"},{"id":"F-005","status":"open"}]}
                """);
        ClarificationsCheck.Result r = ClarificationsCheck.check(tmp, "order-status");
        assertThat(codes(r)).containsExactlyInAnyOrder("finding-unreferenced", "requirement-missing");
        assertThat(r.messages()).anyMatch(m -> m.contains("F-005")).anyMatch(m -> m.contains("FR-07"));
        assertThat(ClarificationsCheck.designRequirementIds(feature.resolve("design/chunks")))
                .containsExactly("FR-01", "FR-02", "FR-07", "FR-10");
    }

    @Test
    void staleFindingsAndStaleBlockingQuestionsFailTheCheck(@TempDir Path tmp) throws Exception {
        Path feature = tmp.resolve("docs/aisdlc/order-status");
        Files.createDirectories(feature.resolve("design/chunks"));
        Files.writeString(feature.resolve("clarifications.md"), VALID);
        Files.writeString(feature.resolve("design/chunks/requirements.md"), "| FR-01 | a |\n| FR-02 | b |\n| FR-10 | c |\n");
        Files.writeString(feature.resolve("findings.json"), """
                {"schema":1,"findings":[
                  {"id":"F-001","status":"open"},{"id":"F-002","status":"open"},
                  {"id":"F-003","status":"open"},{"id":"F-007","status":"stale"}]}
                """);
        assertThat(codes(ClarificationsCheck.check(tmp, "order-status"))).containsExactly("finding-stale");
        Files.writeString(feature.resolve("questions.json"), """
                {"schema":1,"rounds":[],"questions":[
                  {"id":"GQ-001","blocking":true,"status":"stale"},
                  {"id":"GQ-002","blocking":false,"status":"stale"},
                  {"id":"GQ-003","blocking":true,"status":"answered"}]}
                """);
        ClarificationsCheck.Result r = ClarificationsCheck.check(tmp, "order-status");
        assertThat(codes(r)).containsExactly("finding-stale", "question-stale");
        assertThat(r.messages()).anyMatch(m -> m.contains("F-007")).anyMatch(m -> m.contains("GQ-001"))
                .noneMatch(m -> m.contains("GQ-002"));
    }
}
