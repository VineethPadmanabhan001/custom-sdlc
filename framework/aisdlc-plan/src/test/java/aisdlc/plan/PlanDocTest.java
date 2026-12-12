package aisdlc.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanDocTest {

    @Test
    void parsesTheSpecSample() {
        PlanDoc doc = PlanDoc.parse(Fixtures.PLAN);
        assertThat(doc.title()).isEqualTo("order-status");
        assertThat(doc.sections()).containsExactlyElementsOf(PlanDoc.SECTIONS);
        assertThat(doc.hasChosen()).isTrue();
        assertThat(doc.phases()).extracting(PlanDoc.Phase::id).containsExactly("P1", "P2");
        assertThat(doc.phase(2).orElseThrow().goal()).isEqualTo("Everything else.");
        assertThat(doc.tasks()).extracting(PlanDoc.Task::id).containsExactly("P1-T1", "P1-T2", "P2-T1");

        PlanDoc.Task t1 = doc.task("P1-T1").orElseThrow();
        assertThat(t1.isContractSetup()).isTrue();
        assertThat(t1.requirements()).isEmpty();
        assertThat(t1.reliesOn()).isEmpty();
        assertThat(t1.tests()).isEmpty();
        assertThat(t1.files()).containsExactly("pom.xml", "src/test/**");
        assertThat(t1.ticked()).isFalse();

        PlanDoc.Task t2 = doc.task("P1-T2").orElseThrow();
        assertThat(t2.kind()).isEqualTo("code");
        assertThat(t2.title()).isEqualTo("Status of a known order");
        assertThat(t2.requirements()).containsExactly("FR-01", "FR-02");
        assertThat(t2.reliesOn()).containsExactly("C-001", "D-001", "A-002");
        assertThat(t2.operations()).containsExactly("getOrderStatus");
        assertThat(t2.tests()).containsExactly("OrderStatusContractTest", "StatusDerivationTest#shippedAndDelivered");
        assertThat(t2.phase()).isEqualTo(1);
        assertThat(t2.idPhase()).isEqualTo(1);
        assertThat(t2.number()).isEqualTo(2);
        assertThat(doc.rawLines().get(t2.line())).startsWith("- [ ] P1-T2");
        assertThat(doc.rawLines().get(t2.endLine())).contains("Tests:");
    }

    @Test
    void readsTablesAndTheLog() {
        PlanDoc doc = PlanDoc.parse(Fixtures.PLAN);
        assertThat(doc.deviations()).hasSize(1);
        assertThat(doc.deviations().get(0).deviation()).isEqualTo("D-001");
        assertThat(doc.deviations().get(0).side()).isEqualTo("design");
        assertThat(doc.deviations().get(0).tasks()).containsExactly("P1-T2");
        assertThat(doc.deferred()).hasSize(1);
        assertThat(doc.deferred().get(0).isDeferredOrWaived()).isTrue();
        assertThat(doc.revisionLog()).isEmpty();
        assertThat(doc.sectionText("Revision log")).isEqualTo("None.");

        String logged = PlanWriter.appendRevision(Fixtures.PLAN, new RevisionEntry("REV-001", "2026-12-13", "comments",
                "Split the lookup", "developer", List.of("P1-T3"), List.of("P1-T2"), List.of()));
        PlanDoc withLog = PlanDoc.parse(logged);
        assertThat(withLog.revisionLog()).hasSize(1);
        PlanDoc.LogEntry e = withLog.revisionLog().get(0);
        assertThat(e.id()).isEqualTo("REV-001");
        assertThat(e.date()).isEqualTo("2026-12-13");
        assertThat(e.kind()).isEqualTo("comments");
        assertThat(e.askedBy()).isEqualTo("developer");
        assertThat(e.added()).containsExactly("P1-T3");
        assertThat(e.changed()).containsExactly("P1-T2");
        assertThat(e.superseded()).isEmpty();
    }

    @Test
    void listsKeepCommasInsideBraces() {
        assertThat(PlanDoc.splitList("src/main/{java,kotlin}/**, pom.xml")).containsExactly("src/main/{java,kotlin}/**", "pom.xml");
        assertThat(PlanDoc.splitList("None")).isEmpty();
        assertThat(PlanDoc.splitList("")).isEmpty();
    }

    @Test
    void aTickedTaskAndWrappedValuesAreRead() {
        String text = Fixtures.change(Fixtures.PLAN, "- [ ] P1-T1: Generate", "- [x] P1-T1: Generate");
        text = Fixtures.change(text, "  - Files: pom.xml, src/test/**\n", "  - Files: pom.xml,\n    src/test/**\n  - Finished by: aisdlc:builder\n");
        PlanDoc.Task t = PlanDoc.parse(text).task("P1-T1").orElseThrow();
        assertThat(t.ticked()).isTrue();
        assertThat(t.isClosed()).isTrue();
        assertThat(t.files()).containsExactly("pom.xml", "src/test/**");
        assertThat(t.finishedBy()).isEqualTo("aisdlc:builder");
    }

    @Test
    void textBetweenTasksEndsTheTaskBlock() {
        String text = Fixtures.change(Fixtures.PLAN, "  - Tests: OrderListContractTest\n",
                "  - Tests: OrderListContractTest\n\nA note about the phase.\n");
        PlanDoc doc = PlanDoc.parse(text);
        PlanDoc.Task t = doc.task("P2-T1").orElseThrow();
        assertThat(doc.rawLines().get(t.endLine())).contains("OrderListContractTest");
    }

    @Test
    void theTemplateParsesAndIsNotAcceptedAsIs() throws Exception {
        Path template = Path.of("..", "platform", "templates", "plan.md");
        String text = new String(Files.readAllBytes(template), java.nio.charset.StandardCharsets.UTF_8);
        PlanDoc doc = PlanDoc.parse(text);
        assertThat(doc.sections()).containsExactlyElementsOf(PlanDoc.SECTIONS);
        assertThat(doc.hasChosen()).isTrue();
        assertThat(doc.phases()).hasSize(1);
        assertThat(doc.tasks()).extracting(PlanDoc.Task::id).containsExactly("P1-T1");
        assertThat(doc.sectionText("Revision log")).isEqualTo("None.");

        PlanCheck.Result r = PlanCheck.check(doc, Fixtures.inputs());
        assertThat(r.withCode("structure")).extracting(PlanCheck.Failure::message)
                .anyMatch(m -> m.contains("title")).anyMatch(m -> m.contains("example"));

        // Replacing the examples in the template gives a plan that passes the check.
        PlanDoc.Task t = doc.task("P1-T1").orElseThrow();
        assertThat(t.requirements()).containsExactly("FR-01");
        assertThat(t.files()).hasSize(2);
        assertThat(PlanCheck.filesProblem(t.files().get(0))).isNull();
    }
}
