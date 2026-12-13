package aisdlc.report;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrDescriptionTest {

    @TempDir
    Path tmp;

    private static String section(String text, String heading) {
        int start = text.indexOf(heading);
        assertThat(start).as("heading " + heading).isGreaterThanOrEqualTo(0);
        int next = text.indexOf("\n## ", start + heading.length());
        return text.substring(start, next < 0 ? text.length() : next);
    }

    @Test
    void theFirstLineIsTheTitleAndTheRestIsTheDescription() throws Exception {
        Fx f = Fx.full(tmp);
        PrDescription.Rendered r = new PrDescription(f.env()).parts(Fx.FEATURE, Fx.P1);
        assertThat(r.title()).isEqualTo("P1: Contract tests and the order lookup (order-status)");
        assertThat(r.text()).startsWith(r.title() + "\n\n## What this PR covers");
        assertThat(r.description()).startsWith("## What this PR covers").doesNotContain(r.title() + "\n");
        assertThat(r.text()).doesNotContain("{{").endsWith("\n");
        assertThat(new PrDescription(f.env()).render(Fx.FEATURE, Fx.P1)).isEqualTo(r.text());
    }

    @Test
    void itCoversTheTasksOfThePhase() throws Exception {
        String t = section(new PrDescription(Fx.full(tmp).env()).render(Fx.FEATURE, Fx.P1), "## What this PR covers");
        assertThat(t).contains("- P1-T1: Generate the contract-test setup", "- P1-T2: Status of a known order")
                .doesNotContain("P2-T1");
    }

    @Test
    void theAiMarkerListsEachTaskWithTheAgentThatFinishedIt() throws Exception {
        String t = section(new PrDescription(Fx.full(tmp).env()).render(Fx.FEATURE, Fx.P1), "## AI assistance");
        assertThat(t).contains("AI-Assisted: yes");
        assertThat(t).contains("- P1-T1: Generate the contract-test setup: aisdlc:builder (claude-sonnet-5.5)");
        assertThat(t).contains("- P1-T2: Status of a known order: aisdlc:builder-opus (claude-opus-4.5)");
        assertThat(t).contains("- P1-review (review-fix): aisdlc:builder (claude-sonnet-5.5)");
    }

    @Test
    void aPhaseDoneByHandIsNotMarkedAiAssisted() throws Exception {
        String t = section(new PrDescription(Fx.full(tmp).env()).render(Fx.FEATURE, Fx.P2), "## AI assistance");
        assertThat(t).contains("AI-Assisted: no").contains("- P2-T1: Unknown orders and the list: developer, by hand");
    }

    @Test
    void blockingAssumptionsAreListedFirstWithStakes() throws Exception {
        String t = section(new PrDescription(Fx.full(tmp).env()).render(Fx.FEATURE, Fx.P1), "## Assumptions relied on");
        assertThat(t.indexOf("| A-001 | blocking | low |")).isGreaterThan(0).isLessThan(t.indexOf("| A-002 | no | high |"));
    }

    @Test
    void deviationsComeWithOwnerAndSide() throws Exception {
        String t = section(new PrDescription(Fx.full(tmp).env()).render(Fx.FEATURE, Fx.P1), "## Contract deviations");
        assertThat(t).contains("| order-status/D-001 | Field orderId; the contract has id | API designers | design | active |");
        assertThat(t).contains("getStatusByOrderId");
    }

    @Test
    void everyDeviationOfTheClarificationsIsListedWithSideOwnerAndWhetherItIsPatched() throws Exception {
        // A-21: the D- items of clarifications.md, not only the patched ones
        Fx f = Fx.full(tmp);
        aisdlc.core.TextFiles.write(f.paths.clarificationsMd(Fx.FEATURE), Fx.CLARIFICATIONS.replace("## Assumptions", """
                ### D-002: Status NEW is not in the design
                - Owner: API designers
                - Side: contract
                - Build: keep NEW.

                ### D-003: Amount as a number
                - Owner: BA
                - Side: design
                - Build: a number.

                ## Assumptions"""));
        String t = section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.P1), "## Contract deviations");
        assertThat(t).contains("### Deviations of order-status (clarifications.md)")
                .contains("| D-001 | Field orderId | design | API designers | yes (active) |")
                .contains("| D-002 | Status NEW is not in the design | contract | API designers | no: contract side, the code follows the contract |")
                .contains("| D-003 | Amount as a number | design | BA | no: no patch in deviations.yaml |")
                .contains("### Patches in deviations.yaml");
        String audit = new AuditReport(f.env()).render(Fx.FEATURE, Fx.P1);
        String d = audit.substring(audit.indexOf("## 7. Contract deviations"), audit.indexOf("## 8. "));
        assertThat(d).contains("| D-002 | Status NEW is not in the design | contract | API designers |")
                .contains("| D-003 | Amount as a number | design | BA | no: no patch in deviations.yaml |");
    }

    @Test
    void contractTestsShowTheModeAndTheCoverageWarnings() throws Exception {
        String t = section(new PrDescription(Fx.full(tmp).env()).render(Fx.FEATURE, Fx.P1), "## Contract tests");
        assertThat(t).contains("- Mode: on", "- Validated calls: 12 (precheck PC-0002)",
                "- Operations with no contract test: GET /orders",
                "- Responses with no contract test: GET /orders/{id}/status 404");
        assertThat(t).doesNotContain("Violations");
    }

    @Test
    void reportModeListsTheViolations() throws Exception {
        Fx f = Fx.full(tmp);
        ObjectNode n = (ObjectNode) Json.readTree(f.paths.precheckFile(Fx.FEATURE, "PC-0002"));
        ((ArrayNode) n.path("contract").path("violations")).addObject().put("operation", "GET /orders/{id}/status")
                .put("status", 200).put("message", "orderId is required");
        Json.write(f.paths.precheckFile(Fx.FEATURE, "PC-0002"), n);
        String t = section(new PrDescription(f.envWithContractTests(tmp, "report")).render(Fx.FEATURE, Fx.P1),
                "## Contract tests");
        assertThat(t).contains("- Mode: report", "Violations of the effective contract (report mode): 1",
                "GET /orders/{id}/status 200: orderId is required");
    }

    @Test
    void contractTestsOffIsSaid() throws Exception {
        Fx f = Fx.full(tmp);
        String t = section(new PrDescription(f.envWithContractTests(tmp, "off")).render(Fx.FEATURE, Fx.P1),
                "## Contract tests");
        assertThat(t).contains("- Mode: off", "off for this feature");
    }

    @Test
    void changesSinceThePrBelowComeFromTheRevisionLog() throws Exception {
        Fx f = Fx.full(tmp);
        String p1 = section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.P1), "## Changes since the PR below");
        assertThat(p1).contains("REV-001", "REV-002", "Since the PR below was prepared (2026-12-10T09:00:00Z)");
        String plan = section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.PLAN_BRANCH), "## Changes since the PR below");
        assertThat(plan).contains("None.").doesNotContain("REV-");
        // a revision made before the PR below was prepared is not a change since then
        f.store.update(Fx.FEATURE, s -> s.plan.revisions.get(0).at = "2026-12-10T08:50:00Z");
        String again = section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.P1), "## Changes since the PR below");
        assertThat(again).contains("REV-002").doesNotContain("REV-001");
    }

    @Test
    void redUntilIsShownWhenSet() throws Exception {
        Fx f = Fx.full(tmp);
        String t = section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.P1), "## Red until");
        assertThat(t).contains("Red until P2-T1", "since 2026-12-12T09:31:00Z", "late answer GQ-002");
        f.store.update(Fx.FEATURE, s -> s.contract.redUntil = null);
        assertThat(section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.P1), "## Red until")).contains("None.");
    }

    @Test
    void theStackRuleNamesTheTargetAndForbidsCompletingIntoAPhaseBranch() throws Exception {
        Fx f = Fx.full(tmp);
        String p1 = section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.P1), "## Stack");
        assertThat(p1).contains("Target branch: `aisdlc/order-status/plan`", "Never complete this PR into a phase branch");
        // no PR is prepared for p2 yet: the target is the branch below
        String p2 = section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.P2), "## Stack");
        assertThat(p2).contains("Target branch: `aisdlc/order-status/p1`");
        String plan = section(new PrDescription(f.env()).render(Fx.FEATURE, Fx.PLAN_BRANCH), "## Stack");
        assertThat(plan).contains("Target branch: `main`", "plan PR");
    }

    @Test
    void thePlanPrListsThePhasesAndTheDocumentAgents() throws Exception {
        Fx f = Fx.full(tmp);
        String r = new PrDescription(f.env()).render(Fx.FEATURE, Fx.PLAN_BRANCH);
        assertThat(r).startsWith("Plan: order-status\n");
        assertThat(section(r, "## What this PR covers")).contains("P1: Contract tests and the order lookup (2 tasks: P1-T1, P1-T2)")
                .contains("P2: The rest of the API (1 tasks: P2-T1)");
        assertThat(section(r, "## AI assistance")).contains("AI-Assisted: yes", "Documents written with aisdlc:griller",
                "Documents written with aisdlc:planner");
        assertThat(section(r, "## Contract tests")).contains("holds no code");
    }

    @Test
    void writeStoresTheFileUnderTheLocalFolder() throws Exception {
        Fx f = Fx.full(tmp);
        Path file = new PrDescription(f.env()).write(Fx.FEATURE, Fx.P1);
        assertThat(f.paths.rel(file)).isEqualTo(".aisdlc/local/pr-order-status-p1.md");
        assertThat(Files.readString(file).lines().findFirst().orElse(""))
                .isEqualTo("P1: Contract tests and the order lookup (order-status)");
    }

    @Test
    void aQuickChangeNamesItsDescriptionInTheTitleAndCoverage() throws Exception {
        Fx f = new Fx(tmp);
        f.state();
        f.documents();
        f.store.update(Fx.FEATURE, s -> {
            s.mode = "quick";
            s.quick = new aisdlc.core.FeatureState.Quick();
            s.quick.description = "Add a status filter";
            s.phases.get(0).title = "";
        });
        PrDescription.Rendered r = new PrDescription(f.env()).parts(Fx.FEATURE, Fx.P1);
        assertThat(r.title()).contains("P1: ").contains("order-status");
        assertThat(r.text()).contains("Quick change: Add a status filter");
    }
}
