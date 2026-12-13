package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** The build stage's test doubles: a plan, a fake precheck with violations, and a fake builder that edits files. */
final class BuildFakes {

    private BuildFakes() {
    }

    static final String P1 = "aisdlc/order-status/p1";
    static final String P2 = "aisdlc/order-status/p2";
    static final String PLAN_BRANCH = "aisdlc/order-status/plan";
    static final String STATUS = "src/main/java/com/example/status/Status.java";
    static final String UNKNOWN = "src/main/java/com/example/status/Unknown.java";
    static final String SEARCH = "src/main/java/com/example/search/Search.java";

    /** A two-phase plan: P1 has two code tasks (or a contract-setup task first), P2 one. */
    static String plan(boolean setupFirst) {
        String setup = setupFirst ? """
                - [ ] P1-T0: Generate the contract-test setup
                  - Kind: contract-setup
                  - Files: pom.xml, src/test/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: none
                """ : "";
        return """
                # Plan: order-status

                ## Approach

                - Option A: one service class per operation.
                - Chosen: A, because it is small.

                ## Phases

                ### P1: Contract tests and the order lookup

                """ + setup + """
                - [ ] P1-T1: Status of a known order
                  - Files: src/main/java/**/status/**, src/test/java/**/status/**
                  - Requirements: FR-01
                  - Relies on: D-001
                  - Operations: getOrderStatus
                  - Tests: OrderStatusContractTest, StatusDerivationTest#shipped
                - [ ] P1-T2: Unknown order
                  - Files: src/main/java/**/status/**
                  - Requirements: FR-02
                  - Relies on: none
                  - Operations: GET /v1/orders/{orderNumber}/status
                  - Tests: UnknownOrderTest

                ### P2: Search

                - [ ] P2-T1: Search orders
                  - Files: src/main/java/**/search/**
                  - Requirements: FR-03
                  - Relies on: none
                  - Tests: SearchTest

                ## Deviations

                | Deviation | Side | Handling | Tasks |
                |---|---|---|---|
                | D-001 | design | Build orderId | P1-T1 |

                ## Risks

                - None known.

                ## Deferred and waived

                None.

                ## Revision log

                None.
                """;
    }

    static final String CLARIFICATIONS = """
            # Clarifications: order-status

            ## Clarifications

            None.

            ## Corrections to the design

            None.

            ## Deviations from the contract

            ### D-001: Field orderId; the contract has orderNumber
            - Owner: API designers
            - Side: design
            - Decision: build orderId.

            ## Assumptions

            None.

            ## Deferred

            None.

            ## Requirements

            - FR-01: The status of a known order is returned.
            - FR-02: An unknown order gives 404.
            - FR-03: Orders can be searched.
            """;

    /**
     * Writes plan.md and clarifications.md and commits them on the plan branch (as the plan PR stage does), then puts
     * the feature at stage 8, phase 1. The feature must be started.
     */
    static void readyForBuild(TestEnv env, boolean setupFirst) {
        TextFiles.write(env.featureDir().resolve("plan.md"), plan(setupFirst));
        TextFiles.write(env.featureDir().resolve("clarifications.md"), CLARIFICATIONS);
        env.git.run("add", "-A", "--", "docs");
        env.git.commit("order-status: documents");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
        });
    }

    /**
     * An engine on the same repo whose platform home is a copy of the real one with {@code contract.tests} set to
     * {@code mode}: the key is platform-only, so a repo config cannot change it.
     */
    static Engine withContractTests(TestEnv env, java.nio.file.Path tmp, String mode) throws java.io.IOException {
        java.nio.file.Path copy = tmp.resolve("platform-" + mode);
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(env.platformHome)) {
            for (java.nio.file.Path p : files.filter(java.nio.file.Files::isRegularFile).toList()) {
                java.nio.file.Path target = copy.resolve(env.platformHome.relativize(p).toString());
                java.nio.file.Files.createDirectories(target.getParent());
                java.nio.file.Files.copy(p, target);
            }
        }
        java.nio.file.Path yaml = copy.resolve("platform.yaml");
        String text = TextFiles.read(yaml);
        String changed = text.replace("tests: \"on\"", "tests: " + mode);
        if (changed.equals(text)) {
            throw new IllegalStateException("platform.yaml has no contract.tests line to change");
        }
        TextFiles.write(yaml, changed);
        return new Engine(env.root, aisdlc.core.Locations.of(copy, null), env.clock, env.jar);
    }

    /** The fake builder's work: writes a file of the repo. */
    static void write(TestEnv env, String rel, String text) {
        TextFiles.write(env.root.resolve(rel), text);
    }

    /**
     * A precheck that answers from a queue and keeps its results; it also answers {@link TaskCommits.Prechecks} (the
     * newest result on a tree, and violations per result).
     */
    static final class Checks implements CheckRunner, TaskCommits.Prechecks {
        final Deque<Function<CheckRequest, CheckResult>> queue = new ArrayDeque<>();
        final List<CheckRequest> requests = new ArrayList<>();
        final Map<String, CheckResult> results = new LinkedHashMap<>();
        final Map<String, List<TaskCommits.Violation>> violations = new HashMap<>();
        int next = 1;

        Checks then(Function<CheckRequest, CheckResult> f) {
            queue.add(f);
            return this;
        }

        Checks green() {
            return then(r -> CheckResult.green(id(), r.treeHash()));
        }

        /** Green, with these contract violations recorded (report mode). */
        Checks green(TaskCommits.Violation... v) {
            return then(r -> {
                CheckResult c = CheckResult.green(id(), r.treeHash());
                violations.put(c.id(), Arrays.asList(v));
                return c;
            });
        }

        Checks red(String summary) {
            return then(r -> CheckResult.red(id(), r.treeHash(), "test", summary, "[ERROR] " + summary));
        }

        Checks infrastructure() {
            return then(r -> CheckResult.infrastructure(id(), r.treeHash(), "dependency", "Could not resolve dependencies"));
        }

        Checks unaccepted(String... tests) {
            return then(r -> CheckResult.unaccepted(id(), r.treeHash(),
                    Arrays.stream(tests).map(t -> new Unaccepted("skipped", t)).toList()));
        }

        /** The developer's own precheck of the tree as it is now: green. */
        CheckResult greenNow(TestEnv env) {
            CheckResult c = CheckResult.green(id(), new TreeState(env.root).hash(TestEnv.FEATURE));
            results.put(c.id(), c);
            return c;
        }

        private String id() {
            return String.format("PC-%04d", next++);
        }

        @Override
        public CheckResult run(CheckRequest request) {
            requests.add(request);
            if (queue.isEmpty()) {
                throw new AssertionError("no precheck result queued for " + request);
            }
            CheckResult r = queue.poll().apply(request);
            if (r.id() != null) {
                results.put(r.id(), r);
            }
            return r;
        }

        @Override
        public Optional<CheckResult> find(String feature, String precheckId) {
            return Optional.ofNullable(results.get(precheckId));
        }

        @Override
        public Optional<CheckResult> latestOnTree(String feature, String treeHash) {
            CheckResult found = null;
            for (CheckResult c : results.values()) {
                if (treeHash.equals(c.treeHash())) {
                    found = c;
                }
            }
            return Optional.ofNullable(found);
        }

        @Override
        public List<TaskCommits.Violation> violations(String feature, String precheckId) {
            return violations.getOrDefault(precheckId, List.of());
        }
    }

    /** The work of a task in the state. */
    static FeatureState.Work work(TestEnv env, String id) {
        return env.state().work.get(id);
    }

    /** The full message of a commit. */
    static String message(TestEnv env, String rev) {
        return env.git.run("log", "-1", "--format=%B", rev).out().strip();
    }

    /** The subjects of the commits on HEAD that are not on {@code base}, oldest first. */
    static List<String> subjects(TestEnv env, String base) {
        String out = env.git.run("log", "--reverse", "--format=%s", base + "..HEAD").out().strip();
        return out.isEmpty() ? List.of() : List.of(out.split("\n"));
    }

    /** The files a commit changed. */
    static List<String> files(TestEnv env, String rev) {
        String out = env.git.run("show", "--name-only", "--format=", rev).out().strip();
        return out.isEmpty() ? List.of() : List.of(out.split("\n"));
    }
}
