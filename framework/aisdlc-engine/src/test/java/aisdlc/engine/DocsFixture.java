package aisdlc.engine;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/** What the document tests (WP18) share: a feature at stage 5 or 6 on the sample design and contract, and plan texts. */
public final class DocsFixture {

    public static final String PATCH_C1 = """
            patches:
              - deviation: D-001
                locations:
                  - /components/schemas/OrderStatus/properties/orderNumber
                  - /components/schemas/OrderStatus/properties/orderId
                  - /components/schemas/OrderStatus/required
                  - /paths/~1v1~1orders~1{orderNumber}~1status
                  - /paths/~1v1~1orders~1{orderId}~1status
                ops:
                  - { op: move, from: /components/schemas/OrderStatus/properties/orderNumber, path: /components/schemas/OrderStatus/properties/orderId }
                  - { op: test, path: /components/schemas/OrderStatus/required/0, value: orderNumber }
                  - { op: replace, path: /components/schemas/OrderStatus/required/0, value: orderId }
                  - { op: move, from: "/paths/~1v1~1orders~1{orderNumber}~1status", path: "/paths/~1v1~1orders~1{orderId}~1status" }
            """;

    public static final String PATCH_C5 = """
              - deviation: D-002
                locations:
                  - /components/schemas/OrderStatus/required
                ops:
                  - { op: add, path: /components/schemas/OrderStatus/required/-, value: customerReference }
            """;

    private DocsFixture() {
    }

    /** A clarifications.md that passes its check, with design deviations D-001 (orderId) and D-002 (customerReference). */
    public static String clarificationsWithDeviations(TestEnv env) throws IOException {
        String base = Support.validClarifications(env);
        String devs = """
                ## Deviations from the contract

                ### D-001: Field orderId; the contract has orderNumber
                - Findings: F-001
                - Questions: GQ-001
                - Owner: API designers
                - Side: design
                - Build: orderId
                - Contract says: orderNumber

                ### D-002: customerReference is mandatory
                - Findings: F-005
                - Questions: GQ-002
                - Owner: API designers
                - Side: design
                - Build: required

                """;
        return base.replace("## Deviations from the contract\n\nNone.\n\n", devs);
    }

    /** The feature at stage 5: ingested, pinned, checked, with the given clarifications.md and no question. */
    /** What makes the text of a document once the feature has been ingested, pinned and checked. */
    public interface Text {
        String of(TestEnv env) throws IOException;
    }

    public static void toStage5(TestEnv env, Text clarifications) throws IOException {
        env.start();
        env.ingest();
        env.pin();
        env.checkContract();
        env.setStage(5);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), clarifications.of(env));
    }

    /** The feature at stage 6 with a valid clarifications.md (no deviations), committed so the tree is clean. */
    public static void toStage6(TestEnv env) throws IOException {
        toStage5(env, Support::validClarifications);
        env.lifecycle.advance(TestEnv.FEATURE, null);
        commitDocs(env, "docs");
    }

    public static void commitDocs(TestEnv env, String message) {
        env.git.run("add", "-A");
        env.git.commit(message);
    }

    /** A plan that passes check plan on the sample: a contract-test setup task, then one task for every requirement. */
    public static String validPlan(TestEnv env) throws IOException {
        return validPlan(env, "Status of a known order");
    }

    public static String validPlan(TestEnv env, String title) throws IOException {
        String reqs = Support.requirementIds(env).stream().collect(Collectors.joining(", "));
        return """
                # Plan: order-status

                ## Approach

                - Option A: one mapper class.
                - Option B: a rules engine.
                - Chosen: A, because it is the smallest thing that works.

                ## Phases

                ### P1: Contract tests and the order lookup

                - [ ] P1-T1: Generate the contract-test setup
                  - Kind: contract-setup
                  - Files: pom.xml, src/test/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: none
                - [ ] P1-T2: %s
                  - Files: src/main/java/**/status/**, src/test/java/**/status/**
                  - Requirements: %s
                  - Relies on: C-001
                  - Operations: getOrderStatus
                  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered

                ## Deviations

                None.

                ## Risks

                - The carrier event may arrive late.

                ## Deferred and waived

                None.

                ## Revision log

                None.
                """.formatted(title, reqs);
    }

    /** The same plan with a second phase of one task. */
    public static String twoPhasePlan(TestEnv env) throws IOException {
        return validPlan(env).replace("## Deviations", """
                ### P2: Hardening

                - [ ] P2-T1: Error responses
                  - Files: src/main/java/**/error/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: ErrorTest

                ## Deviations""");
    }

    public static void writePlan(TestEnv env, String text) {
        TextFiles.write(env.featureDir().resolve("plan.md"), text);
    }

    public static String plan(TestEnv env) {
        return TextFiles.read(env.featureDir().resolve("plan.md"));
    }

    /** Adds a line after the first line of a task (a key line), used to change a plan by hand. */
    public static String replaceFirst(String text, String from, String to) {
        if (!text.contains(from)) {
            throw new IllegalArgumentException("no '" + from + "' in the text");
        }
        return text.replace(from, to);
    }

    public static List<String> lines(Path file) throws IOException {
        return Files.readAllLines(file);
    }
}
