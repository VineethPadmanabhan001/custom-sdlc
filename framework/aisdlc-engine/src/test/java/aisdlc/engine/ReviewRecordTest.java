package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.engine.cli.CommitCommand;
import aisdlc.engine.cli.ReviewCommand;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * {@code review record} (spec section 8.6): the jar refuses a finding without proof (R-26). No proof, a green test run, a
 * run on an older tree, a missing file, a line outside the file and an unknown ID are all refused; the findings file and
 * its rendering are written on every call; IDs are unique in the feature.
 */
class ReviewRecordTest {

    @TempDir
    Path tmp;

    ReviewFixture fx;
    ReviewRecorder rec;

    @BeforeEach
    void setUp() throws IOException {
        fx = new ReviewFixture(tmp);
        rec = fx.recorder;
        System.setProperty("AISDLC_HOME", fx.env.platformHome.toString());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    ReviewRecorder.NewFinding byRef(String ref, String against) {
        return new ReviewRecorder.NewFinding("blocking", "Title", "Detail", "P1-T2", null, ref, against);
    }

    ReviewRecorder.NewFinding byRun(String run) {
        return new ReviewRecorder.NewFinding("blocking", "Title", "Detail", "P1-T2", run, null, null);
    }

    // ---- who may record ----

    @Test
    void nothingIsRecordedWithoutAnOpenReviewerStep() {
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "FR-01"))).hasMessageContaining("no reviewer step");
        // and not after the reviewer's step has ended
        fx.step();
        fx.steps.abandon(TestEnv.FEATURE, false);
        assertExit(3, () -> rec.update(TestEnv.FEATURE, "RF-001", "resolved", "x", null));
    }

    // ---- a finding needs proof ----

    @Test
    void aFindingWithoutProofIsRefused() {
        fx.step();
        assertExit(2, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", "T", "D", null, null, null, null)))
                .hasMessageContaining("needs proof");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", "T", "D", null, null,
                ReviewFixture.APP + ":1", null))).hasMessageContaining("--against");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", "T", "D", null, null, null,
                "FR-01"))).hasMessageContaining("--against");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", "T", "D", null, "T-0001",
                ReviewFixture.APP + ":1", "FR-01"))).hasMessageContaining("not both");
        assertThat(fx.findings().findings).isEmpty();
    }

    @Test
    void severityTitleAndDetailAreChecked() {
        fx.step();
        assertExit(2, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("major", "T", "D", null, null,
                ReviewFixture.APP + ":1", "FR-01"))).hasMessageContaining("blocking or non-blocking");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", " ", "D", null, null,
                ReviewFixture.APP + ":1", "FR-01"))).hasMessageContaining("--title");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", "T", "", null, null,
                ReviewFixture.APP + ":1", "FR-01"))).hasMessageContaining("--detail");
    }

    // ---- a test run as proof ----

    @Test
    void aRedRunOnTheCurrentTreeProvesAFinding() {
        fx.step();
        String run = fx.redRun("OrderStatusContractTest#unknownOrder");
        ReviewRecorder.Recorded r = rec.record(TestEnv.FEATURE, byRun(run));
        assertThat(r.id()).isEqualTo("RF-001");
        assertThat(r.phase()).isEqualTo("P1");
        assertThat(r.round()).isEqualTo(1);
        ReviewFindings.Finding f = fx.findings().find("RF-001");
        assertThat(f.proof.kind).isEqualTo("test");
        assertThat(f.proof.testRun).isEqualTo(run);
        assertThat(f.proof.selector).isEqualTo("OrderStatusContractTest#unknownOrder");
        assertThat(f.task).isEqualTo("P1-T2");
        assertThat(f.status).isEqualTo("open");
        assertThat(f.round).isEqualTo(1);
    }

    @Test
    void aGreenRunAnInfrastructureRunAndAMissingRunProveNothing() {
        fx.step();
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRun(fx.run("X#y", "green")))).hasMessageContaining("only a red run");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRun(fx.run("X#y", "infrastructure")))).hasMessageContaining("only a red run");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRun("T-0099"))).hasMessageContaining("no test run T-0099");
        assertThat(fx.findings().findings).isEmpty();
    }

    @Test
    void aRunOnAnEarlierTreeIsRefused() {
        fx.step();
        String run = fx.redRun("OrderStatusContractTest#unknownOrder");
        TextFiles.write(fx.env.root.resolve(ReviewFixture.APP), "class App { int changed; }\n");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRun(run))).hasMessageContaining("earlier tree");
    }

    // ---- a reference as proof ----

    @Test
    void aReferenceNeedsAnExistingFileALineInsideItAndAnExistingId() {
        fx.step();
        assertThat(rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "FR-01")).id()).isEqualTo("RF-001");
        assertThat(rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "C-001")).id()).isEqualTo("RF-002");
        assertThat(rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "A-001")).id()).isEqualTo("RF-003");
        assertThat(rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "P1-T2")).id()).isEqualTo("RF-004");
        ReviewFindings.Proof p = fx.findings().find("RF-001").proof;
        assertThat(p.kind).isEqualTo("reference");
        assertThat(p.file).isEqualTo(ReviewFixture.APP);
        assertThat(p.line).isEqualTo(1);
        assertThat(p.against).isEqualTo("FR-01");

        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRef("src/main/java/Nope.java:1", "FR-01"))).hasMessageContaining("does not exist");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":2", "FR-01"))).hasMessageContaining("outside")
                .hasMessageContaining("1 lines");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":0", "FR-01"))).hasMessageContaining("outside");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "FR-99"))).hasMessageContaining("FR-99 is not in");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "D-001"))).hasMessageContaining("D-001 is not in");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "P1-T9"))).hasMessageContaining("P1-T9 is not in");
        assertThat(fx.findings().findings).hasSize(4);
    }

    @Test
    void aMalformedReferenceIsAUsageError() {
        fx.step();
        assertExit(2, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP, "FR-01"))).hasMessageContaining("<file>:<line>");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":x", "FR-01"))).hasMessageContaining("line number");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "X-001"))).hasMessageContaining("--against");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, byRef("../outside.txt:1", "FR-01"))).hasMessageContaining("relative");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, byRef("/etc/hosts:1", "FR-01"))).hasMessageContaining("relative");
        assertExit(2, () -> rec.record(TestEnv.FEATURE, byRef("C:/Windows/win.ini:1", "FR-01"))).hasMessageContaining("relative");
    }

    @Test
    void aTaskMustBeOfThePlanAndOfThePhase() {
        fx.step();
        assertExit(3, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", "T", "D", "P1-T9", null,
                ReviewFixture.APP + ":1", "FR-01"))).hasMessageContaining("not a task of plan.md");
        TextFiles.write(fx.env.featureDir().resolve("plan.md"), ReviewFixture.PLAN.replace("## Deviations", "### P2: Later\n\n"
                + "- [ ] P2-T1: Later task\n  - Files: src/**\n  - Requirements: FR-02\n  - Relies on: none\n  - Tests: X\n\n## Deviations"));
        assertExit(3, () -> rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", "T", "D", "P2-T1", null,
                ReviewFixture.APP + ":1", "FR-01"))).hasMessageContaining("not a task of phase P1");
    }

    @Test
    void inQuickModeAReferenceMayNameTheQuickRequirement() {
        TextFiles.write(fx.env.featureDir().resolve("plan.md"), ReviewFixture.PLAN.replace("FR-01", "QR-01").replace("FR-02", "QR-01"));
        java.io.File clar = fx.env.featureDir().resolve("clarifications.md").toFile();
        assertThat(clar.delete()).isTrue();
        fx.step();
        assertThat(rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "QR-01")).id()).isEqualTo("RF-001");
        assertExit(3, () -> rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "C-001"))).hasMessageContaining("is not in");
    }

    // ---- IDs, the rendering and the status of a finding ----

    @Test
    void findingIdsAreUniqueInTheFeatureAcrossPhases() {
        TextFiles.write(fx.env.featureDir().resolve("reviews/p2.json"),
                "{\"schema\":1,\"phase\":\"P2\",\"rounds\":[],\"findings\":[{\"id\":\"RF-007\",\"round\":1,\"severity\":\"blocking\","
                        + "\"title\":\"x\",\"detail\":\"y\",\"status\":\"open\",\"history\":[]}]}");
        fx.step();
        assertThat(rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "FR-01")).id()).isEqualTo("RF-008");
        assertThat(rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "FR-01")).id()).isEqualTo("RF-009");
    }

    @Test
    void everyCallWritesTheJsonAndRendersTheMarkdownAgain() {
        fx.step();
        rec.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding("blocking", "Unknown order gives 500", "It answers 500, the "
                + "requirement says 404.", "P1-T2", null, ReviewFixture.APP + ":1", "FR-02"));
        Path md = fx.env.featureDir().resolve("reviews/p1.md");
        Path json = fx.env.featureDir().resolve("reviews/p1.json");
        String text = TextFiles.read(md);
        assertThat(text).contains("# Review findings: P1 of order-status").contains("### RF-001: Unknown order gives 500")
                .contains("- Severity: blocking").contains("- Proof: reference " + ReviewFixture.APP + ":1 against FR-02")
                .contains("- Task: P1-T2").contains("blocking: 1");
        JsonNode j = Json.readTree(json);
        assertThat(j.path("schema").asInt()).isEqualTo(1);
        assertThat(j.path("phase").asText()).isEqualTo("P1");
        assertThat(j.path("findings").get(0).path("proof").path("kind").asText()).isEqualTo("reference");
        rec.update(TestEnv.FEATURE, "RF-001", "resolved", "It answers 404 now.", null);
        assertThat(TextFiles.read(md)).contains("- Status: resolved").contains("Round 1, reviewer: resolved: It answers 404 now.")
                .contains("blocking: 0");
    }

    @Test
    void theStatusOfAnEarlierFindingIsSetWithANoteAndKeepsItsHistory() {
        Answer r1 = fx.step();
        rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "FR-02"));
        Answer fix = fx.after(r1);
        fx.fixCode("class App { int a; }\n");
        fx.checks.green();
        Answer r2 = fx.after(fix);
        ReviewRecorder.Recorded r = rec.update(TestEnv.FEATURE, "RF-001", "resolved", "Now 404.", null);
        assertThat(r.round()).isEqualTo(2);
        assertThat(r.status()).isEqualTo("resolved");
        rec.update(TestEnv.FEATURE, "RF-001", "open", "Regressed.", null);
        ReviewFindings.Finding f = fx.findings().find("RF-001");
        assertThat(f.status).isEqualTo("open");
        assertThat(f.history).extracting(e -> e.status).containsExactly("resolved", "open");
        assertThat(f.history).extracting(e -> e.round).containsExactly(2, 2);
        assertThat(f.history).extracting(e -> e.by).containsOnly("reviewer");
        assertThat(r2.agent.role).isEqualTo("reviewer");
    }

    @Test
    void aStatusChangeChecksItsInputs() {
        fx.step();
        rec.record(TestEnv.FEATURE, byRef(ReviewFixture.APP + ":1", "FR-02"));
        assertExit(2, () -> rec.update(TestEnv.FEATURE, "RF-001", "closed", "x", null)).hasMessageContaining("open or resolved");
        assertExit(2, () -> rec.update(TestEnv.FEATURE, "RF-001", "resolved", " ", null)).hasMessageContaining("--note");
        assertExit(2, () -> rec.update(TestEnv.FEATURE, "RF-009", "resolved", "x", null)).hasMessageContaining("no finding RF-009");
        assertExit(3, () -> rec.update(TestEnv.FEATURE, "RF-001", "resolved", "x", "T-0042")).hasMessageContaining("no test run");
        assertExit(3, () -> rec.update(TestEnv.FEATURE, "RF-001", "resolved", "x", fx.redRun("A#b"))).hasMessageContaining("green run");
        assertExit(3, () -> rec.update(TestEnv.FEATURE, "RF-001", "open", "x", fx.run("A#b", "green"))).hasMessageContaining("red run");
        assertThat(rec.update(TestEnv.FEATURE, "RF-001", "resolved", "passes", fx.run("A#b", "green")).status()).isEqualTo("resolved");
        assertThat(fx.findings().find("RF-001").history.get(0).note).contains("passes").contains("test run T-");
    }

    // ---- the command line ----

    @Command(name = "aisdlc", subcommands = {ReviewCommand.class, CommitCommand.class})
    static class Root {
    }

    String out;
    String err;

    int cmd(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(fx.env.root.toString());
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        cl.setOut(new PrintWriter(o));
        cl.setErr(new PrintWriter(e));
        cl.setExecutionExceptionHandler((ex, c, r) -> {
            e.write(ex.getMessage());
            return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
        });
        int code = cl.execute(all.toArray(new String[0]));
        out = o.toString();
        err = e.toString();
        return code;
    }

    @Test
    void theCommandRecordsAFindingAndAStatus() {
        fx.step();
        assertThat(cmd("review", "record", "--severity", "blocking", "--title", "Unknown order gives 500", "--detail", "d",
                "--task", "P1-T2", "--ref", ReviewFixture.APP + ":1", "--against", "FR-02")).as(out + err).isZero();
        assertThat(out).contains("Recorded RF-001").contains("blocking").contains("phase P1, round 1");
        assertThat(cmd("review", "record", "--finding", "RF-001", "--status", "resolved", "--note", "fixed", "--json")).as(out + err).isZero();
        JsonNode j = Json.parse(out);
        assertThat(j.path("id").asText()).isEqualTo("RF-001");
        assertThat(j.path("status").asText()).isEqualTo("resolved");
        assertThat(j.path("round").asInt()).isEqualTo(1);
    }

    @Test
    void theCommandRefusesWhatTheRecorderRefuses() {
        fx.step();
        assertThat(cmd("review", "record", "--severity", "blocking", "--title", "t", "--detail", "d")).isEqualTo(2);
        assertThat(err).contains("needs proof");
        assertThat(cmd("review", "record", "--severity", "blocking", "--title", "t", "--detail", "d", "--test-run", "T-0042")).isEqualTo(3);
        assertThat(cmd("review", "record", "--finding", "RF-001", "--severity", "blocking")).isEqualTo(2);
        assertThat(cmd("review", "record", "--finding", "RF-001")).isEqualTo(2);
        assertThat(cmd("review", "record", "--status", "open", "--severity", "blocking", "--title", "t", "--detail", "d")).isEqualTo(2);
        assertThat(cmd("review", "record")).isEqualTo(2);
        assertThat(cmd("review")).isEqualTo(2);
    }

    // ---- A16: the file form, for prose a shell would split ----

    @Test
    void theCommandRecordsAFindingAndAStatusFromAFileAndDeletesTheFile() {
        fx.step();
        java.nio.file.Path file = fx.env.featureDir().resolve("review-finding.json");
        String detail = "The mapper returns UNKNOWN; FR-02 says to answer 404 & keep \"orderNumber\" | as given";
        TextFiles.write(file, "{ \"severity\": \"blocking\", \"title\": \"Unknown order gives 500\", \"detail\": "
                + aisdlc.core.Json.pretty(detail) + ", \"task\": \"P1-T2\", \"ref\": \"" + ReviewFixture.APP
                + ":1\", \"against\": \"FR-02\" }\n");
        assertThat(cmd("review", "record", "--from", file.toString())).as(out + err).isZero();
        assertThat(out).contains("Recorded RF-001");
        assertThat(fx.findings().find("RF-001").detail).isEqualTo(detail);
        assertThat(file).as("the jar deletes the file once recorded").doesNotExist();

        TextFiles.write(file, "{ \"finding\": \"RF-001\", \"status\": \"resolved\", \"note\": \"fixed; the mapper copies it\" }\n");
        assertThat(cmd("review", "record", "--from", file.toString(), "--json")).as(out + err).isZero();
        assertThat(Json.parse(out).path("status").asText()).isEqualTo("resolved");
    }

    @Test
    void theFileFormRefusesAFileOutsideTheFeatureFolderUnknownFieldsAndMixedFlags() {
        fx.step();
        java.nio.file.Path outside = fx.env.root.resolve("finding.json");
        TextFiles.write(outside, "{ \"severity\": \"blocking\" }\n");
        assertThat(cmd("review", "record", "--from", outside.toString())).isEqualTo(2);
        assertThat(err).contains("feature folder");
        assertThat(outside).exists();
        java.nio.file.Path file = fx.env.featureDir().resolve("review-finding.json");
        TextFiles.write(file, "{ \"severity\": \"blocking\", \"colour\": \"red\" }\n");
        assertThat(cmd("review", "record", "--from", file.toString())).isEqualTo(2);
        assertThat(err).contains("colour");
        assertThat(cmd("review", "record", "--from", file.toString(), "--title", "t")).isEqualTo(2);
        assertThat(fx.findings().findings).isEmpty();
    }
}
