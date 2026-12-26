package aisdlc.engine;

import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Path;

/**
 * The sample service and the documents of the engine's end-to-end story ({@link EndToEndSlice1bTest}), for any test
 * that drives the real stage handlers with fake agents: a Spring Boot skeleton with its Maven wrapper and a bare
 * {@code origin} (no network), and what the fake griller and planner write, C1 to C5 of the sample (spec 1b section 19).
 * The fake Maven that builds the service is {@link FakeMaven}.
 *
 * <pre>
 * TestEnv env = new TestEnv(tmp, true);              // real time: Surefire reports count only when newer than a run
 * Path origin = SampleStory.service(env, tmp);
 * FakeMaven maven = new FakeMaven(env.root);
 * StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine)
 *         .withCheckRunner(new PrecheckCheckRunner(env.engine, maven)));
 * env.start();
 * ...
 * TextFiles.write(env.featureDir().resolve("clarifications.md"), SampleStory.clarifications(env));
 * </pre>
 */
public final class SampleStory {

    public static final String PLAN_BRANCH = "aisdlc/order-status/plan";
    public static final String P1 = "aisdlc/order-status/p1";
    public static final String P2 = "aisdlc/order-status/p2";
    public static final String STATUS = "src/main/java/com/example/status/OrderStatusService.java";
    public static final String STATUS_TEST = "src/test/java/com/example/status/OrderStatusContractTest.java";
    public static final String SEARCH = "src/main/java/com/example/search/OrderSearch.java";

    private SampleStory() {
    }

    /**
     * Writes the service (a Spring Boot skeleton with its wrapper, {@code target/} ignored) into the repo and commits
     * it on {@code main}, then makes a bare {@code origin} in {@code tmp/origin.git} and pushes {@code main} to it.
     *
     * @return the bare origin
     */
    public static Path service(TestEnv env, Path tmp) {
        TextFiles.write(env.root.resolve(".gitignore"), "target/\n");
        TextFiles.write(env.root.resolve("mvnw.cmd"), "@echo off\n");
        TextFiles.write(env.root.resolve("mvnw"), "#!/bin/sh\n");
        TextFiles.write(env.root.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.example</groupId><artifactId>orders</artifactId><version>1</version>
                  <dependencies>
                  </dependencies>
                </project>
                """);
        TextFiles.write(env.root.resolve("src/main/java/com/example/App.java"),
                "package com.example;\n\n@SpringBootApplication\npublic class App { }\n");
        // a one-tier service, and its configuration says so: the grilling does not ask where the APIs go (D-089, D-094)
        TextFiles.write(env.root.resolve("src/main/java/com/example/HealthController.java"),
                "package com.example;\n\n@RestController\npublic class HealthController { }\n");
        // the test defaults stay in the file: the story has no plan review (PlanReviewTest has it)
        TextFiles.write(env.root.resolve(".aisdlc/config.yaml"), TestEnv.withTestDefaults("project:\n  libraries: none\n"));
        env.git.run("add", "-A");
        env.git.commit("service skeleton");
        Path origin = tmp.resolve("origin.git");
        new Git(tmp).run("init", "-q", "--bare", origin.toString());
        env.git.run("remote", "add", "origin", origin.toString());
        env.git.run("push", "-q", "origin", "main");
        return origin;
    }

    // ---- the documents the fake agents write ----

    /** The patch of deviation D-005 (customerReference), to append to {@link DocsFixture#PATCH_C1}. */
    public static final String PATCH_C5 = """
              - deviation: D-005
                locations:
                  - /components/schemas/OrderStatus/required
                ops:
                  - { op: add, path: /components/schemas/OrderStatus/required/-, value: customerReference }
            """;

    /** C1 to C5 of the sample (spec section 19): D-001 and D-005 are design side and patched, D-002 to D-004 contract side. */
    public static String clarifications(TestEnv env) throws IOException {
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

                ### D-002: Status NEW is in the contract, not in the design
                - Owner: API designers
                - Side: contract
                - Build: keep NEW

                ### D-003: carrierCode as the contract names it
                - Owner: API designers
                - Side: contract
                - Build: carrierCode

                ### D-004: The amount as the contract types it
                - Owner: BA
                - Side: contract
                - Build: a decimal string

                ### D-005: customerReference is mandatory
                - Owner: API designers
                - Side: design
                - Build: required

                """;
        return base.replace("## Deviations from the contract\n\nNone.\n\n", devs);
    }

    /** The two-phase plan the fake planner writes: P1 (the contract-test setup, then the lookup), P2 (search). */
    public static String plan(TestEnv env) throws IOException {
        String reqs = String.join(", ", Support.requirementIds(env));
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
                - [ ] P1-T2: Status of a known order
                  - Files: src/main/java/**/status/**, src/test/java/**/status/**
                  - Requirements: %s
                  - Relies on: C-001, D-001, D-002, D-005
                  - Operations: getOrderStatus
                  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered

                ### P2: Search and amounts

                - [ ] P2-T1: Search orders by customer
                  - Files: src/main/java/**/search/**, src/test/java/**/search/**
                  - Requirements: none
                  - Relies on: D-003, D-004
                  - Tests: SearchTest#byCustomer

                ## Deviations

                | Deviation | Side | Handling | Tasks |
                |---|---|---|---|
                | D-001 | design | Build orderId; contract tests validate against the effective contract | P1-T2 |
                | D-002 | contract | Keep NEW as the contract has it | P1-T2 |
                | D-003 | contract | carrierCode as the contract names it | P2-T1 |
                | D-004 | contract | The amount as a decimal string | P2-T1 |
                | D-005 | design | customerReference is required | P1-T2 |

                ## Risks

                - The carrier event may arrive late.

                ## Deferred and waived

                None.

                ## Revision log

                None.
                """.formatted(reqs);
    }
}
