package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.Finding;
import aisdlc.contract.FindingsFile;
import aisdlc.core.TextFiles;
import aisdlc.questions.Question;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** After a re-ingest, items that point to a changed or removed chunk are marked stale. */
class StaleSyncTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.readyForGrill();
    }

    /** The sample with the first status in table 5.2 changed (chunks status-derivation and integration-mappings). */
    private Path editedDesign() throws IOException {
        return edited(3, 2, "NEW");
    }

    /** The sample with the rule of the first row of the final mapping changed (chunk final-api-mapping). */
    private Path editedFinalMapping() throws IOException {
        return edited(6, 4, "Copy it");
    }

    private Path edited(int table, int cell, String text) throws IOException {
        Path source = env.resource("order-status-api-design.docx");
        Path target = env.outside.resolve("edited-" + table + ".docx");
        try (InputStream in = Files.newInputStream(source); XWPFDocument doc = new XWPFDocument(in)) {
            XWPFTable t = doc.getTables().get(table);
            XWPFRun run = t.getRow(1).getCell(cell).getParagraphs().get(0).getRuns().get(0);
            run.setText(text, 0);
            try (OutputStream out = Files.newOutputStream(target)) {
                doc.write(out);
            }
        }
        return target;
    }

    private void addQuestions() {
        env.steps.step(TestEnv.FEATURE, "cli", false);
        env.questions().add(List.of(
                TestEnv.q("About the derivation", "developer", true, "high", "status-derivation"),
                TestEnv.q("About the flow", "developer", false, "low", "api-flow")));
        env.steps.abandon(TestEnv.FEATURE, true);
    }

    @Test
    void firstIngestMarksNothingAndIsRecordedOnce() {
        StaleSync sync = new StaleSync(env.engine);
        StaleSync.Result r = sync.sync(TestEnv.FEATURE);
        assertThat(r.ran()).isTrue();
        assertThat(r.questions()).isEmpty();
        assertThat(r.findings()).isEmpty();
        assertThat(sync.sync(TestEnv.FEATURE).ran()).isFalse();
    }

    @Test
    void aReIngestMarksQuestionsAndFindingsThatPointToChangedChunksStale() throws IOException {
        addQuestions();
        env.minutes(10);
        env.ingest(editedDesign());
        StaleSync.Result r = new StaleSync(env.engine).sync(TestEnv.FEATURE);

        assertThat(r.ran()).isTrue();
        assertThat(r.chunks()).isEqualTo(2);
        assertThat(r.findings()).as("the sample seeds no finding in these chunks").isEmpty();
        assertThat(env.get("GQ-001").status).isEqualTo(Question.STALE);
        assertThat(env.get("GQ-001").statusNote).contains("status-derivation");
        assertThat(env.get("GQ-002").status).as("its chunk did not change").isEqualTo(Question.OPEN);

        // one ingest is handled once
        assertThat(new StaleSync(env.engine).sync(TestEnv.FEATURE).ran()).isFalse();
        assertThat(env.state().history.stream().filter(h -> h.event.equals(StaleSync.EVENT)).count()).isEqualTo(2);
    }

    @Test
    void aChangedFinalMappingMarksItsFindingsStaleAndTheQuestionsThatPointToThem() throws IOException {
        env.steps.step(TestEnv.FEATURE, "cli", false);
        env.questions().add(List.of(
                new aisdlc.questions.NewQuestion("About a finding", "w", "r", "developer", false, "low", null, List.of("F-002")),
                TestEnv.q("About the flow", "developer", false, "low", "api-flow")));
        env.steps.abandon(TestEnv.FEATURE, true);
        env.minutes(5);
        env.ingest(editedFinalMapping());
        StaleSync.Result r = new StaleSync(env.engine).sync(TestEnv.FEATURE);

        assertThat(r.findings()).hasSize(8);
        FindingsFile after = FindingsFile.read(env.featureDir().resolve("findings.json"));
        assertThat(after.findings).allSatisfy(f -> assertThat(f.status).isEqualTo(Finding.STALE));
        assertThat(Files.readString(env.featureDir().resolve("findings.md"))).contains("(stale)").contains("Compared with: GET");
        assertThat(env.get("GQ-001").status).isEqualTo(Question.STALE);
        assertThat(env.get("GQ-001").statusNote).contains("F-002");
        assertThat(env.get("GQ-002").status).isEqualTo(Question.OPEN);

        // the contract check run again makes what it still sees open again
        env.minutes(5);
        env.checkContract();
        assertThat(new StaleSync(env.engine).reopenStale(TestEnv.FEATURE)).hasSize(8);
        assertThat(FindingsFile.read(env.featureDir().resolve("findings.json")).findings)
                .allSatisfy(f -> assertThat(f.status).isEqualTo(Finding.OPEN));
    }

    @Test
    void aStepAfterAReIngestDoesTheMarking() throws IOException {
        addQuestions();
        env.minutes(10);
        env.ingest(editedDesign());
        env.steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(env.get("GQ-001").status).isEqualTo(Question.STALE);
        assertThat(new StatusService(env.engine).report(TestEnv.FEATURE).lines()).anyMatch(l -> l.contains("Stale questions") && l.contains("GQ-001"));
    }

    @Test
    void afterAReIngestThatMarkedItemsTheExitChecksFailAndTheNextStepIsOneGrillerRoundOnTheChangedChunks() throws IOException {
        env.steps.step(TestEnv.FEATURE, "cli", false);
        env.questions().add(List.of(
                new aisdlc.questions.NewQuestion("About a finding", "w", "r", "developer", true, "high", null, List.of("F-002")),
                TestEnv.q("About the flow", "developer", false, "low", "api-flow")));
        env.steps.abandon(TestEnv.FEATURE, true);
        env.questions().answer("GQ-001", "copy it as it is", null);
        env.minutes(5);
        env.ingest(editedFinalMapping());
        new StaleSync(env.engine).sync(TestEnv.FEATURE);

        ExitChecks checks = new ExitChecks(env.engine);
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 4)).as("A13: stale items fail the stage-4 exit check")
                .anyMatch(f -> f.contains("GQ-001") && f.contains("stale"))
                .anyMatch(f -> f.contains("F-002") && f.contains("stale"));
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 5)).anyMatch(f -> f.contains("GQ-001") && f.contains("stale"));

        env.minutes(1);
        Answer round = env.steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(round.kind).as("one griller round on the changed chunks").isEqualTo("agent");
        assertThat(round.agent.name).isEqualTo("aisdlc:griller");
        assertThat(TextFiles.read(env.briefFile(round))).contains("final-api-mapping").doesNotContain("{{");
        assertThat(FindingsFile.read(env.featureDir().resolve("findings.json")).findings)
                .as("the contract check ran again").noneMatch(f -> f.status.equals(Finding.STALE));
        env.steps.abandon(TestEnv.FEATURE, true);
        assertThat(env.steps.step(TestEnv.FEATURE, "cli", false).kind).as("one round only: then the questions").isEqualTo("ask");
    }

    @Test
    void atStage5AReIngestThatChangedChunksGivesOneUncountedGrillerRunOnThem() throws IOException {
        addQuestions();
        env.setStage(5);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        env.minutes(5);
        env.ingest(editedDesign());
        Answer run = env.steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(run.kind).as("A13 at stage 5: one griller run on the changed chunks").isEqualTo("agent");
        assertThat(run.agent.reason).contains("re-ingest");
        assertThat(TextFiles.read(env.briefFile(run))).contains("status-derivation");
        assertThat(env.state().clarify.attempts).as("not counted").isZero();
        Answer next = env.steps.after(TestEnv.FEATURE, run.id, run.token, null, false);
        assertThat(env.state().history).anyMatch(h -> h.event.equals(GrillStage.STALE_ROUND));
        assertThat(next.agent == null || !"The design changed after a re-ingest".equals(next.agent.reason))
                .as("one run only").isTrue();
    }

    @Test
    void anUnchangedReIngestMarksNothing() throws IOException {
        addQuestions();
        env.minutes(10);
        env.ingest();
        StaleSync.Result r = new StaleSync(env.engine).sync(TestEnv.FEATURE);
        assertThat(r.ran()).isTrue();
        assertThat(r.questions()).isEmpty();
        assertThat(env.get("GQ-001").status).isEqualTo(Question.OPEN);
    }

}
