package aisdlc.plan;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.questions.ClarificationsDoc;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanCheckTest {

    private static PlanCheck.Result check(String plan) {
        return PlanCheck.check(plan, Fixtures.inputs());
    }

    private static void assertCode(String plan, String code) {
        PlanCheck.Result r = check(plan);
        assertThat(r.failures()).as("failures of the changed plan").extracting(PlanCheck.Failure::code).contains(code);
    }

    private static void assertCode(String plan, PlanInputs in, String code) {
        assertThat(PlanCheck.check(plan, in).failures()).extracting(PlanCheck.Failure::code).contains(code);
    }

    @Test
    void theSamplePlanPasses() {
        PlanCheck.Result r = check(Fixtures.PLAN);
        assertThat(r.failures()).isEmpty();
        assertThat(r.ok()).isTrue();
    }

    @Test
    void structure() {
        assertCode(Fixtures.change(Fixtures.PLAN, "# Plan: order-status", "# Order status"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "## Risks", "## Dangers"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "## Revision log", "## Log"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "## Deferred and waived", "## Waived"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "## Deviations", "## Differences"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "- Chosen: A, because the states are few.", "- Pick: A"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "## Phases", "## Steps"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "# Plan: order-status", "# Plan: <feature>"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "Status of a known order", "EXAMPLE, replace this"), "structure");
        assertCode(Fixtures.change(Fixtures.PLAN, "The effective contract may change after a late answer.", "EXAMPLE, replace this line."),
                "structure");
    }

    @Test
    void aMissingClarificationsFileIsAStructureFailureInFullMode() {
        PlanInputs in = new PlanInputs(false, null, 8, "on", null, false, null);
        assertCode(Fixtures.PLAN, in, "structure");
    }

    @Test
    void phaseNumbering() {
        assertCode(Fixtures.change(Fixtures.PLAN, "### P2: The rest", "### P3: The rest"), "phase-numbering");
        assertCode(Fixtures.change(Fixtures.PLAN, "### P1: Contract", "### P2: Contract"), "phase-numbering");
        assertCode(Fixtures.change(Fixtures.PLAN, "- [ ] P2-T1:", "- [ ] P1-T3:"), "phase-numbering");
        assertCode(Fixtures.change(Fixtures.PLAN, "- [ ] P2-T1:", "- [ ] T1:"), "phase-numbering");
        assertCode(Fixtures.change(Fixtures.PLAN, "### P2: The rest of the API", "### Later work"), "phase-numbering");
    }

    @Test
    void taskKeys() {
        for (String line : List.of("  - Requirements: FR-03\n", "  - Relies on: none\n", "  - Tests: OrderListContractTest\n",
                "  - Files: src/main/java/**/orders/**\n")) {
            PlanCheck.Result r = check(Fixtures.change(Fixtures.PLAN, line, ""));
            assertThat(r.withCode("task-key")).as("without " + line.strip()).isNotEmpty();
        }
        assertCode(Fixtures.change(Fixtures.PLAN, "  - Kind: contract-setup", "  - Kind: setup"), "task-key");
        assertCode(Fixtures.change(Fixtures.PLAN, "  - Requirements: FR-03", "  - Requirements:"), "task-key");
    }

    @Test
    void duplicateTaskIds() {
        assertCode(Fixtures.change(Fixtures.PLAN, "- [ ] P1-T2:", "- [ ] P1-T1:"), "task-duplicate");
    }

    @Test
    void files() {
        String base = "  - Files: src/main/java/**/orders/**";
        assertCode(Fixtures.change(Fixtures.PLAN, base, "  - Files:"), "files");
        assertCode(Fixtures.change(Fixtures.PLAN, base, "  - Files: /etc/passwd"), "files");
        assertCode(Fixtures.change(Fixtures.PLAN, base, "  - Files: C:/work/x"), "files");
        assertCode(Fixtures.change(Fixtures.PLAN, base, "  - Files: ../other/x"), "files");
        assertCode(Fixtures.change(Fixtures.PLAN, base, "  - Files: src/../../x"), "files");
        assertCode(Fixtures.change(Fixtures.PLAN, base, "  - Files: docs/aisdlc/order-status/plan.md"), "files");
        assertCode(Fixtures.change(Fixtures.PLAN, base, "  - Files: .aisdlc/config.yaml"), "files");
        assertCode(Fixtures.change(Fixtures.PLAN, base, "  - Files: src\\main\\x"), "files");
        assertThat(PlanCheck.filesProblem("docs/other/x.md")).isNull();
        assertThat(PlanCheck.filesProblem("src/main/{java,kotlin}/**")).isNull();
    }

    @Test
    void requirementUncovered() {
        PlanCheck.Result r = check(Fixtures.change(Fixtures.PLAN, "  - Requirements: FR-03", "  - Requirements: none"));
        assertThat(r.withCode("requirement-uncovered")).extracting(PlanCheck.Failure::item).containsExactly("FR-03");
        // A deferred requirement is not uncovered.
        String deferred = Fixtures.change(Fixtures.PLAN, "| FR-08 | waived |", "| FR-03 | deferred |");
        assertThat(check(Fixtures.change(deferred, "  - Requirements: FR-03", "  - Requirements: none")).withCode("requirement-uncovered"))
                .extracting(PlanCheck.Failure::item).containsExactly("FR-08");
    }

    @Test
    void aSupersededTaskDoesNotCover() {
        String split = Fixtures.change(Fixtures.PLAN, "  - Tests: OrderListContractTest\n",
                "  - Tests: OrderListContractTest\n  - Superseded by: P2-T2\n");
        PlanCheck.Result r = check(split);
        assertThat(r.withCode("requirement-uncovered")).extracting(PlanCheck.Failure::item).containsExactly("FR-03");
        assertThat(r.withCode("operation-uncovered")).extracting(PlanCheck.Failure::item).containsExactly("GET /orders");
    }

    @Test
    void requirementUnknown() {
        assertCode(Fixtures.change(Fixtures.PLAN, "  - Requirements: FR-03", "  - Requirements: FR-03, FR-09"), "requirement-unknown");
        assertCode(Fixtures.change(Fixtures.PLAN, "  - Requirements: FR-03", "  - Requirements: QR-01"), "requirement-unknown");
    }

    @Test
    void reliesUnknown() {
        assertCode(Fixtures.change(Fixtures.PLAN, "Relies on: C-001, D-001, A-002", "Relies on: C-001, D-001, A-009"), "relies-unknown");
        assertCode(Fixtures.change(Fixtures.PLAN, "Relies on: C-001, D-001, A-002", "Relies on: C-001, D-001, nonsense"), "relies-unknown");
        assertThat(check(Fixtures.change(Fixtures.PLAN, "Relies on: C-001, D-001, A-002", "Relies on: C-001, D-001, TR-01"))
                .withCode("relies-unknown").get(0).message()).contains("TR-01, which is a requirement: name it in Requirements");
        assertThat(check(Fixtures.change(Fixtures.PLAN, "Relies on: C-001, D-001, A-002", "Relies on: C-001, D-001, A-009"))
                .withCode("relies-unknown").get(0).message()).contains("A-009, which clarifications.md does not have");
    }

    @Test
    void deviationHandling() {
        String row = "| D-001 | design | Build orderId; contract tests validate against the effective contract | P1-T2 |\n";
        PlanCheck.Result missing = check(Fixtures.change(Fixtures.PLAN, row, ""));
        assertThat(missing.withCode("deviation-unhandled")).extracting(PlanCheck.Failure::item).containsExactly("D-001");

        PlanCheck.Result side = check(Fixtures.change(Fixtures.PLAN, "| D-001 | design |", "| D-001 | contract |"));
        assertThat(side.withCode("deviation-unhandled")).hasSize(1);
        assertThat(side.withCode("deviation-unhandled").get(0).message()).contains("contract").contains("design");

        assertCode(Fixtures.change(Fixtures.PLAN, "| D-001 | design | Build orderId; contract tests validate against the effective contract |",
                "| D-001 | design |  |"), "deviation-unhandled");
    }

    @Test
    void deviationWithNoTask() {
        String plan = Fixtures.change(Fixtures.PLAN, "Relies on: C-001, D-001, A-002", "Relies on: C-001, A-002");
        assertThat(check(plan).withCode("deviation-no-task")).extracting(PlanCheck.Failure::item).containsExactly("D-001");
        // Waived or deferred: no task needed.
        String waived = Fixtures.change(plan, "| FR-08 | waived |", "| D-001 | waived |");
        assertThat(check(waived).withCode("deviation-no-task")).isEmpty();
    }

    @Test
    void contractSetupFirst() {
        String noSetupTask = Fixtures.change(Fixtures.PLAN, "  - Kind: contract-setup\n", "");
        assertCode(noSetupTask, "contract-setup-first");
        // The setup already exists in the service.
        PlanInputs present = new PlanInputs(false, Fixtures.clarifications(), 8, "on", "orders", true, Fixtures.OPERATIONS);
        assertThat(PlanCheck.check(noSetupTask, present).withCode("contract-setup-first")).isEmpty();
        // Contract tests are off.
        PlanInputs off = new PlanInputs(false, Fixtures.clarifications(), 8, "off", "orders", false, Fixtures.OPERATIONS);
        assertThat(PlanCheck.check(noSetupTask, off).withCode("contract-setup-first")).isEmpty();
        // P1-T1 is some other task, and the setup task is second.
        String second = Fixtures.change(Fixtures.PLAN, "- [ ] P1-T1: Generate", "- [ ] P1-T3: Generate");
        assertCode(second, "contract-setup-first");
        // No pinned contract (quick mode without an API change): nothing to set up.
        PlanInputs none = new PlanInputs(false, Fixtures.clarifications(), 8, "on", null, false, null);
        assertThat(PlanCheck.check(noSetupTask, none).withCode("contract-setup-first")).isEmpty();
    }

    @Test
    void operationUncovered() {
        PlanCheck.Result r = check(Fixtures.change(Fixtures.PLAN, "  - Operations: getOrderStatus\n", ""));
        assertThat(r.withCode("operation-uncovered")).extracting(PlanCheck.Failure::item).containsExactly("getOrderStatus");
        // METHOD /path names an operation that has an ID, too, and the method is case-insensitive.
        String byPath = Fixtures.change(Fixtures.PLAN, "  - Operations: getOrderStatus", "  - Operations: get /orders/{id}/status");
        assertThat(check(byPath).withCode("operation-uncovered")).isEmpty();
        // Unknown contract: the check is skipped.
        PlanInputs unknown = new PlanInputs(false, Fixtures.clarifications(), 8, "on", "orders", true, null);
        assertThat(PlanCheck.check(Fixtures.change(Fixtures.PLAN, "  - Operations: getOrderStatus\n", ""), unknown)
                .withCode("operation-uncovered")).isEmpty();
    }

    @Test
    void testsMissing() {
        PlanCheck.Result r = check(Fixtures.change(Fixtures.PLAN, "  - Tests: OrderListContractTest", "  - Tests: none"));
        assertThat(r.withCode("tests-missing")).extracting(PlanCheck.Failure::item).containsExactly("P2-T1");
        // The contract-setup task may say none.
        assertThat(check(Fixtures.PLAN).withCode("tests-missing")).isEmpty();
    }

    @Test
    void testsName() {
        // The fixture's names pass: simple classes, and Class#method.
        assertThat(check(Fixtures.PLAN).withCode("tests-name")).isEmpty();
        PlanCheck.Result r = check(Fixtures.change(Fixtures.PLAN, "  - Tests: OrderListContractTest",
                "  - Tests: OrderListContractTest (new), com.example.FooTest#bar(), Outer$InnerTest, Bad Name"));
        assertThat(r.withCode("tests-name")).extracting(PlanCheck.Failure::message)
                .containsExactly("task P2-T1 names the test 'OrderListContractTest (new)': write a test class name or Class#method only, with nothing else in the entry",
                        "task P2-T1 names the test 'Bad Name': write a test class name or Class#method only, with nothing else in the entry");
    }

    @Test
    void phaseSize() {
        PlanInputs small = new PlanInputs(false, Fixtures.clarifications(), 1, "on", "orders", false, Fixtures.OPERATIONS);
        PlanCheck.Result r = PlanCheck.check(Fixtures.PLAN, small);
        assertThat(r.withCode("phase-size")).extracting(PlanCheck.Failure::item).containsExactly("P1");
    }

    @Test
    void quickMode() {
        ClarificationsDoc none = null;
        String quickPlan = """
                # Plan: small-fix

                ## Approach

                - Chosen: change the message, because it is one line.

                ## Phases

                ### P1: The fix

                - [ ] P1-T1: Change the message
                  - Files: src/main/java/**/Message.java
                  - Requirements: QR-01
                  - Relies on: none
                  - Tests: MessageTest

                ## Deviations

                None.

                ## Risks

                None.

                ## Deferred and waived

                None.

                ## Revision log

                None.
                """;
        PlanInputs quick = new PlanInputs(true, none, 8, "on", null, false, null);
        assertThat(PlanCheck.check(quickPlan, quick).failures()).isEmpty();

        String two = quickPlan.replace("## Deviations", "### P2: More\n\n- [ ] P2-T1: More\n  - Files: a\n  - Requirements: QR-01\n"
                + "  - Relies on: none\n  - Tests: T\n\n## Deviations");
        assertCode(two, quick, "quick-one-phase");
        // QR-01 is unknown outside quick mode, and uncovered when no task names it.
        assertCode(quickPlan.replace("Requirements: QR-01", "Requirements: none"), quick, "requirement-uncovered");
    }

    @Test
    void everyCodeIsCovered() {
        assertThat(PlanCheck.CODES).containsExactlyInAnyOrder("structure", "phase-numbering", "task-key", "task-duplicate", "files",
                "requirement-uncovered", "requirement-unknown", "relies-unknown", "deviation-unhandled", "deviation-no-task",
                "contract-setup-first", "operation-uncovered", "tests-missing", "tests-name", "phase-size", "quick-one-phase",
                "tick-unrecorded"); // tick-unrecorded: CheckPlanCommandTest, it needs the state
    }

    @Test
    void contractOperationsAreReadFromYaml() {
        com.fasterxml.jackson.databind.JsonNode root = aisdlc.core.Json.parseYaml(Fixtures.CONTRACT);
        assertThat(ContractOperations.of(root)).containsExactlyInAnyOrderElementsOf(Fixtures.OPERATIONS);
        assertThat(ContractOperations.normalize("get /x")).isEqualTo("GET /x");
        assertThat(ContractOperations.normalize("getThing")).isEqualTo("getThing");
    }
}
