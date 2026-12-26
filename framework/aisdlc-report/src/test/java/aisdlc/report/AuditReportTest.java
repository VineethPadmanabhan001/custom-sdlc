package aisdlc.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuditReportTest {

    @TempDir
    Path tmp;

    private String p1() throws Exception {
        Fx f = Fx.full(tmp);
        return new AuditReport(f.env()).render(Fx.FEATURE, Fx.P1);
    }

    private static String section(String report, String heading) {
        int start = report.indexOf(heading);
        assertThat(start).as("heading " + heading).isGreaterThanOrEqualTo(0);
        int next = report.indexOf("\n## ", start + heading.length());
        return report.substring(start, next < 0 ? report.length() : next);
    }

    @Test
    void everySectionIsThereInOrder() throws Exception {
        String r = p1();
        List<String> headings = List.of("## 1. Header", "## 2. Tasks", "## 3. Attempts and escalations",
                "## 4. Overrides and skipped stages", "## 5. Plan revisions", "## 6. Assumptions relied on",
                "## 7. Contract deviations", "## 8. Requirement-to-test map", "## 9. Review",
                "## 10. Rework after the PR opened");
        int last = -1;
        for (String h : headings) {
            int at = r.indexOf(h);
            assertThat(at).as(h).isGreaterThan(last);
            last = at;
        }
        assertThat(r).doesNotContain("{{").doesNotContain("## 11.").endsWith("\n").doesNotContain("\n\n\n");
    }

    @Test
    void headerNamesFeatureBranchBaseModeVersionAndKit() throws Exception {
        String h = section(p1(), "## 1. Header");
        assertThat(h).contains("- Feature: order-status", "- Branch: aisdlc/order-status/p1",
                "- Base: aisdlc/order-status/plan", "- Covers: phase P1: Contract tests and the order lookup",
                "- Mode: full", "- Contract tests: on", "- Framework version: aisdlc 0.1.0",
                "- Team kit commit: 7f3a9c1d5e8b", "- Generated at: 2026-12-13T12:00:00Z");
    }

    @Test
    void teamKitCommitIsNoneWithoutAKit() throws Exception {
        Fx f = Fx.full(tmp);
        ReportEnv env = new ReportEnv(f.root, aisdlc.core.Locations.of(Fx.PLATFORM, null), f.clock, f.runner, "0.1.0");
        assertThat(new AuditReport(env).render(Fx.FEATURE, Fx.P1)).contains("- Team kit commit: none");
    }

    @Test
    void tasksShowFinisherAttemptsEscalationAndCommit() throws Exception {
        String t = section(p1(), "## 2. Tasks");
        assertThat(t).contains("| P1-T1 | Generate the contract-test setup | aisdlc:builder | 1 | no | 1111111111 |");
        assertThat(t).contains("| P1-T2 | Status of a known order | aisdlc:builder-opus | 3 | yes | 2222222222 |");
        assertThat(t).doesNotContain("P2-T1");
    }

    @Test
    void attemptsListEveryAttemptAndTheEscalation() throws Exception {
        String a = section(p1(), "## 3. Attempts and escalations");
        assertThat(a).contains("| P1-T2 | task | 1 | aisdlc:builder | claude-sonnet-5.5 | red | yes | PC-0002 | one test failed |");
        assertThat(a).contains("| P1-T2 | task | 3 | aisdlc:builder-opus | claude-opus-4.5 | green | yes | PC-0004 |");
        assertThat(a).contains("| P1-review | review-fix | 1 |").contains("| P1-fix-1 | phase-fix | 1 |");
        assertThat(a).contains("**Escalations:** P1-T2 moved to aisdlc:builder-opus at attempt 3.");
    }

    @Test
    void overridesSkippedStagesAndAcceptedSkipsAreListed() throws Exception {
        String o = section(p1(), "## 4. Overrides and skipped stages");
        assertThat(o).contains("| 1 | the design was already reviewed | 2026-12-10T08:01:00Z |");
        assertThat(o).contains("| 6 | plan | phase size accepted | 2026-12-10T09:00:00Z |");
        assertThat(o).contains("| OrderListContractTest#paging | needs the paging service |");
    }

    @Test
    void revisionsAreFilteredToTheBranchesTasks() throws Exception {
        Fx f = Fx.full(tmp);
        AuditReport report = new AuditReport(f.env());
        String p1 = section(report.render(Fx.FEATURE, Fx.P1), "## 5. Plan revisions");
        assertThat(p1).contains("REV-002", "late-answer", "GQ-002", "P1-T2").doesNotContain("REV-001");
        String p2 = section(report.render(Fx.FEATURE, Fx.P2), "## 5. Plan revisions");
        assertThat(p2).contains("REV-001", "Review comments on the plan PR").doesNotContain("REV-002");
        String plan = section(report.render(Fx.FEATURE, Fx.PLAN_BRANCH), "## 5. Plan revisions");
        assertThat(plan).contains("REV-001", "REV-002");
    }

    @Test
    void revisionsFallBackToThePlanLogWhenTheStateLostThem() throws Exception {
        Fx f = Fx.full(tmp);
        f.store.update(Fx.FEATURE, s -> s.plan.revisions.clear());
        String p2 = section(new AuditReport(f.env()).render(Fx.FEATURE, Fx.P2), "## 5. Plan revisions");
        assertThat(p2).contains("REV-001", "comments");
    }

    @Test
    void blockingAssumptionsComeFirstThenStakes() throws Exception {
        String a = section(p1(), "## 6. Assumptions relied on");
        int a1 = a.indexOf("| A-001 |");
        int a2 = a.indexOf("| A-002 |");
        assertThat(a1).isGreaterThan(0).isLessThan(a2);
        assertThat(a).contains("| A-001 | blocking | low | Cancelled orders | Cancelled orders have no status. | GQ-001 | ba | assumption | P1-T2 |");
        assertThat(a).contains("| A-002 | no | high | Page size | The list returns 50 orders per page. | GQ-002 | api-designer | answered, different | - |");
    }

    @Test
    void deviationsShowOwnersAndPinnedVersusEffective() throws Exception {
        String d = section(p1(), "## 7. Contract deviations");
        assertThat(d).contains("| order-status/D-001 | Field orderId; the contract has id | API designers | design | active |");
        assertThat(d).contains("Pinned contract:", "Effective contract:", "getStatusByOrderId", "getOrderStatus");
    }

    @Test
    void deviationsSayWhenContractTestsAreOff() throws Exception {
        Fx f = Fx.full(tmp);
        String d = section(new AuditReport(f.envWithContractTests(tmp, "off")).render(Fx.FEATURE, Fx.P1),
                "## 7. Contract deviations");
        assertThat(d).contains("Contract tests are off");
    }

    @Test
    void requirementMapGivesEachTestsStatusFromTheBranchesLastGreenPrecheck() throws Exception {
        String m = section(p1(), "## 8. Requirement-to-test map");
        assertThat(m).contains("(PC-0002)");
        assertThat(m).contains("| FR-01: Look up an order. | P1-T2 | OrderStatusContractTest | passed (2) |");
        assertThat(m).contains("| FR-01: Look up an order. | P1-T2 | StatusDerivationTest#shippedAndDelivered | passed (1) |");
        assertThat(m).contains("| FR-02: Derive its status. | P1-T2 | OrderStatusContractTest | passed (2) |");
        assertThat(m).contains("| FR-03: Answer for an unknown order. | P2-T1 | OrderListContractTest | not run |");
        assertThat(m).contains("| FR-08: Load testing. | - | - | waived: Load testing is outside this build |");
    }

    @Test
    void aLaterRedPrecheckOrAnotherBranchesRunDoesNotChangeTheMap() throws Exception {
        Fx f = Fx.full(tmp);
        String p2 = section(new AuditReport(f.env()).render(Fx.FEATURE, Fx.P2), "## 8. Requirement-to-test map");
        assertThat(p2).contains("(PC-0003)").contains("| OrderListContractTest | passed (1) |");
    }

    @Test
    void failedAndSkippedTestsAreNamed() throws Exception {
        Fx f = Fx.full(tmp);
        // a green run that skipped a test and failed none: the map says skipped
        com.fasterxml.jackson.databind.node.ObjectNode n = (com.fasterxml.jackson.databind.node.ObjectNode)
                aisdlc.core.Json.readTree(f.paths.precheckFile(Fx.FEATURE, "PC-0002"));
        ((com.fasterxml.jackson.databind.node.ArrayNode) n.path("tests").path("skippedTests"))
                .add("com.acme.StatusDerivationTest#shippedAndDelivered");
        aisdlc.core.Json.write(f.paths.precheckFile(Fx.FEATURE, "PC-0002"), n);
        String m = section(new AuditReport(f.env()).render(Fx.FEATURE, Fx.P1), "## 8. Requirement-to-test map");
        assertThat(m).contains("StatusDerivationTest#shippedAndDelivered | skipped (1), passed (1) |");
    }

    @Test
    void reviewShowsRoundsSeverityAndResolution() throws Exception {
        String r = section(p1(), "## 9. Review");
        assertThat(r).contains("Rounds: 2. Findings: 2 (1 blocking, 1 non-blocking).");
        assertThat(r).contains("| RF-001 | blocking | 1 | Unknown order returns 200 | P1-T2 | resolved | resolved by jar in round 2: test now green |");
        assertThat(r).contains("| RF-002 | non-blocking | 2 | Name the mapper | P1-T2 | open | not resolved yet |");
    }

    @Test
    void reworkListsThePhaseFixWork() throws Exception {
        String r = section(p1(), "## 10. Rework after the PR opened");
        assertThat(r).contains("### Fixes from PR review").contains("| P1-fix-1 | done | 1 | 4444444444 |");
    }

    @Test
    void theRebuiltNoteIsOnlyThereWhenTheStateWasRebuilt() throws Exception {
        Fx f = Fx.full(tmp);
        assertThat(new AuditReport(f.env()).render(Fx.FEATURE, Fx.P1)).doesNotContain("rebuilt");
        f.store.update(Fx.FEATURE, s -> s.rebuiltAt = "2026-12-12T07:00:00Z");
        String r = new AuditReport(f.env()).render(Fx.FEATURE, Fx.P1);
        assertThat(r).contains("## 11. State rebuilt")
                .contains("attempt counts and timestamps before 2026-12-12T07:00:00Z are lost");
    }

    @Test
    void thePlanReportListsPhasesAndPlanningSteps() throws Exception {
        Fx f = Fx.full(tmp);
        String r = new AuditReport(f.env()).render(Fx.FEATURE, Fx.PLAN_BRANCH);
        assertThat(r).contains("# Audit report: order-status (plan)", "- Base: main", "- Covers: the plan (all phases)");
        assertThat(section(r, "## 2. Tasks")).contains("| P1 | Contract tests and the order lookup | 2 | P1-T1, P1-T2 |")
                .contains("| P2 | The rest of the API | 1 | P2-T1 |");
        String steps = section(r, "## 3. Attempts and escalations");
        assertThat(steps).contains("| G-1 | aisdlc:griller | 4 |", "| S-1 | aisdlc:planner | 6 |").doesNotContain("S-2");
        assertThat(section(r, "## 8. Requirement-to-test map")).contains("not built yet");
        assertThat(section(r, "## 9. Review")).contains("The plan was not reviewed by an agent")
                .contains("The code review works on the phase branches.");
    }

    @Test
    void thePlanReportShowsThePlanReviewAndWhatThePlannerDidWithIt() throws Exception {
        // D-095: the findings warn; the report says that nobody checked them again
        Fx f = Fx.full(tmp);
        java.nio.file.Path file = new aisdlc.core.Paths(f.env().root()).planReviewJson(Fx.FEATURE);
        java.nio.file.Files.createDirectories(file.getParent());
        java.nio.file.Files.writeString(file, """
                {"schema":1,"phase":"plan","rounds":[{"n":1,"at":"2026-12-26T10:00:00Z","step":"S-7","agent":"aisdlc:reviewer"}],
                 "planner":{"at":"2026-12-26T10:05:00Z","step":"S-8","agent":"aisdlc:planner","planChanged":true},
                 "findings":[{"id":"PF-001","round":1,"severity":"blocking","title":"The lookup comes after its caller",
                   "detail":"d","task":"P1-T2","status":"open"},
                  {"id":"PF-002","round":1,"severity":"non-blocking","title":"A test that cannot fail","detail":"d","status":"open"}]}
                """);
        String review = section(new AuditReport(f.env()).render(Fx.FEATURE, Fx.PLAN_BRANCH), "## 9. Review");
        assertThat(review).contains("Findings: 2 (1 blocking).", "The planner answered them once (step S-8); plan.md changed.",
                "Nobody checked the findings again", "| PF-001 | blocking | The lookup comes after its caller | P1-T2 |",
                "| PF-002 | non-blocking | A test that cannot fail |");
    }

    @Test
    void writeStoresTheReportUnderReportsShortName() throws Exception {
        Fx f = Fx.full(tmp);
        Path file = new AuditReport(f.env()).write(Fx.FEATURE, Fx.P1);
        assertThat(file).isEqualTo(f.paths.auditReport(Fx.FEATURE, "p1"));
        assertThat(f.paths.rel(file)).isEqualTo("docs/aisdlc/order-status/reports/p1.md");
        assertThat(Files.readString(file)).startsWith("# Audit report: order-status (p1)");
        assertThat(f.paths.rel(new AuditReport(f.env()).write(Fx.FEATURE, Fx.PLAN_BRANCH)))
                .isEqualTo("docs/aisdlc/order-status/reports/plan.md");
    }

    @Test
    void aBranchOfAnotherFeatureIsRefused() throws Exception {
        Fx f = Fx.full(tmp);
        assertThatThrownBy(() -> new AuditReport(f.env()).render(Fx.FEATURE, "aisdlc/other/p1"))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("not a branch of feature order-status");
        assertThatThrownBy(() -> new AuditReport(f.env()).render(Fx.FEATURE, "main"))
                .isInstanceOf(AisdlcException.class);
    }

    @Test
    void quickModeWithoutClarificationsMapsTheSingleRequirement() throws Exception {
        Fx f = new Fx(tmp);
        f.state();
        f.store.update(Fx.FEATURE, s -> {
            s.mode = "quick";
            s.quick = new aisdlc.core.FeatureState.Quick();
            s.quick.description = "Add a status filter";
            s.quick.apiChange = false;
        });
        TextFiles.write(f.paths.planMd(Fx.FEATURE), Fx.PLAN.replace("Requirements: FR-01, FR-02", "Requirements: QR-01"));
        String r = new AuditReport(f.env()).render(Fx.FEATURE, Fx.P1);
        assertThat(section(r, "## 6. Assumptions relied on")).contains("None.");
        assertThat(section(r, "## 8. Requirement-to-test map")).contains("QR-01: Add a status filter");
        assertThat(section(r, "## 7. Contract deviations")).contains("None.");
    }
}
