package aisdlc.questions;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExchangeTest {

    @TempDir
    Path tmp;

    TestRepo repo;
    QuestionService svc;

    @BeforeEach
    void setUp() throws Exception {
        repo = new TestRepo(tmp.resolve("repo"));
        svc = repo.service();
        svc.add(List.of(
                TestRepo.q("Is the status set at ship time?", "ba", true, "high"),
                TestRepo.q("Name of the field?\nSecond line.", "api-designer", false, "medium"),
                TestRepo.q("developer only", "developer", false, "low")));
    }

    private static String fill(String md, String id, String answer, String by) {
        int start = md.indexOf("### " + id);
        int answerAt = md.indexOf("Answer:\n", start);
        int byAt = md.indexOf("Answered by:\n", start);
        String head = md.substring(0, answerAt) + "Answer: " + answer + "\n";
        String tail = md.substring(byAt + "Answered by:\n".length());
        return head + "Answered by: " + by + "\n" + tail;
    }

    @Test
    void exportUsesTheTemplateHeaderAndTheExampleLayout() {
        String md = svc.export().markdown();
        assertThat(md).startsWith("# Questions for order-status\n").doesNotContain("<feature>").doesNotContain("GQ-000")
                .doesNotContain("EXAMPLE").doesNotContain("\r").endsWith("Answered by:\n");
        assertThat(md).contains("Please answer each question below");
        assertThat(md.indexOf("### GQ-001")).isLessThan(md.indexOf("### GQ-002"));
        assertThat(md).contains("### GQ-001: Is the status set at ship time?\nQuestion: Is the status set at ship time?\n"
                + "Why it matters: why Is the status set at ship time?\nRecommended answer: rec Is the status set at ship time?\n"
                + "Who should answer: ba\nAnswer:\nAnswered by:\n");
        assertThat(md).contains("Question: Name of the field? Second line.").doesNotContain("developer only");
    }

    @Test
    void exportWithNothingToSendIsEmpty() {
        svc.acceptRecommended("GQ-001");
        svc.acceptRecommended("GQ-002");
        assertThat(svc.export().ids()).isEmpty();
    }

    @Test
    void roundTripRecordsAnswersWithSourceImportAndTheName() {
        String md = svc.export().markdown();
        String back = fill(md, "GQ-001", "Yes, set at ship time.\nBut only for parcels.", "A. Person");
        back = fill(back, "GQ-002", "", "");
        repo.clock.advance(java.time.Duration.ofHours(1));
        QuestionService.Imported r = svc.importAnswers(back);
        assertThat(r.imported()).containsExactly("GQ-001");
        assertThat(r.pending()).containsExactly("GQ-002");
        assertThat(r.skipped()).isEmpty();
        Question q = svc.get("GQ-001").orElseThrow();
        assertThat(q.answer.text).isEqualTo("Yes, set at ship time.\nBut only for parcels.");
        assertThat(q.answer.by).isEqualTo("A. Person");
        assertThat(q.answer.source).isEqualTo("import");
        assertThat(q.answer.at).isEqualTo("2026-12-13T11:00:00Z");
        assertThat(q.status).isEqualTo("open");
        assertThat(svc.get("GQ-002").orElseThrow().answer).isNull();
        assertThat(svc.openByAnswerer().get("ba")).isEmpty();
        assertThat(svc.openByAnswerer().get("api-designer")).extracting(x -> x.id).containsExactly("GQ-002");

        QuestionService.Imported again = svc.importAnswers(back);
        assertThat(again.imported()).isEmpty();
        assertThat(again.unchanged()).containsExactly("GQ-001");
    }

    @Test
    void importReadsTheOptionalVersusAssumptionLine() {
        svc.acceptRecommended("GQ-001");
        String md = "### GQ-001: x\nQuestion: q\nAnswer: no, at pick time\nAnswered by: Pat\nVersus assumption: different\n";
        svc.importAnswers(md);
        Question q = svc.get("GQ-001").orElseThrow();
        assertThat(q.status).isEqualTo("assumption");
        assertThat(q.answer.vsAssumption).isEqualTo("different");
        assertThat(q.answer.text).isEqualTo("no, at pick time");
        assertThat(q.answer.source).isEqualTo("import");
    }

    @Test
    void importSkipsAnAnswerWithoutAName() {
        String md = "### GQ-001: x\nAnswer: yes\nAnswered by:\n\n### GQ-002: y\nAnswer: fine\nAnswered by: Sam\n";
        QuestionService.Imported r = svc.importAnswers(md);
        assertThat(r.imported()).containsExactly("GQ-002");
        assertThat(r.skipped()).singleElement().asString().contains("GQ-001").contains("Answered by");
        assertThat(svc.get("GQ-001").orElseThrow().answer).isNull();
    }

    @Test
    void importWithAnUnknownIdChangesNothing() {
        String md = "### GQ-001: x\nAnswer: yes\nAnswered by: Sam\n\n### GQ-042: y\nAnswer: fine\nAnswered by: Sam\n";
        try {
            svc.importAnswers(md);
            org.junit.jupiter.api.Assertions.fail("expected exit 2");
        } catch (AisdlcException e) {
            assertThat(e.exitCode()).isEqualTo(2);
            assertThat(e.getMessage()).contains("GQ-042");
        }
        assertThat(svc.get("GQ-001").orElseThrow().answer).isNull();
    }

    @Test
    void importIgnoresTheExampleSectionAndToleratesBoldLabels() {
        String md = "### GQ-000: EXAMPLE, replace this section\nAnswer: ignore me\nAnswered by: nobody\n\n"
                + "### GQ-001: x\n**Answer:** yes please\nstill the answer\n**Answered by:** Jo\n---\nnot part of the name\n";
        QuestionService.Imported r = svc.importAnswers(md);
        assertThat(r.imported()).containsExactly("GQ-001");
        Question q = svc.get("GQ-001").orElseThrow();
        assertThat(q.answer.text).isEqualTo("yes please\nstill the answer");
        assertThat(q.answer.by).isEqualTo("Jo");
    }
}
