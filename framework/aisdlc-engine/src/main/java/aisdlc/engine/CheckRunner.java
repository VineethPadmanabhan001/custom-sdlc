package aisdlc.engine;

import java.util.List;
import java.util.Optional;

/**
 * Runs the precheck for a reported attempt (spec sections 8.5 and 9). The {@link AttemptLoop} calls it; WP19 binds it
 * to the precheck of {@code aisdlc-build} ({@code PrecheckCheckRunner}), so the engine's loop needs nothing from that
 * module, and tests pass a fake.
 *
 * <p>Contract for implementations:
 * <ul>
 *   <li>Never hold the state lock, and never write the feature's state: the loop records the result. (The loop sets
 *       and clears the {@code mechanical} marker around the call.)</li>
 *   <li>Reuse: a result for the same tree hash, command and contract mode is returned again with {@code reused} true
 *       and is not run again (section 9.2). That is how a check cut off by the CLI resumes.</li>
 *   <li>Record the result as counted ({@code by: step}) only when {@link CheckRequest#counted} is true.</li>
 *   <li>With {@code precheck.inStep: false} (section 9.7) and no result for the tree yet, return {@link #PENDING}: the
 *       loop then answers {@code human} {@code run-precheck}, and asks again at the next {@code step}.</li>
 *   <li>Classify infrastructure failures (section 9.3) as {@link #INFRASTRUCTURE}: they are never counted.</li>
 *   <li>A run that is red only because of skipped tests, missing tests or test-configuration changes not accepted
 *       before (section 9.4) is {@link #RED} with {@link CheckResult#onlyUnaccepted} true and those items listed.</li>
 * </ul>
 */
public interface CheckRunner {

    String GREEN = "green";
    String RED = "red";
    String INFRASTRUCTURE = "infrastructure";
    /** No result yet; the developer runs {@code aisdlc precheck} (section 9.7). */
    String PENDING = "pending";

    /** Runs (or reuses) the precheck on the working tree as it is now. */
    CheckResult run(CheckRequest request);

    /** A recorded result by its ID ({@code PC-0003}), for the next attempt's brief; empty when unknown. */
    Optional<CheckResult> find(String feature, String precheckId);

    /**
     * What to check.
     *
     * @param feature     the feature
     * @param workId      the work the attempt counts for
     * @param attempt     the attempt's number ({@code n} in {@code work.attempts})
     * @param stepId      the agent step that was reported
     * @param startCommit the commit the attempt started from (POM checks compare with it, section 9.4)
     * @param treeHash    the tree hash the loop computed just before (section 9.2)
     * @param counted     true when the result counts ({@code by: step}); false for an uncounted work (report-mode
     *                    violations)
     */
    record CheckRequest(String feature, String workId, int attempt, String stepId, String startCommit, String treeHash,
                        boolean counted) {
    }

    /**
     * An item that made a run red until the developer accepts it (section 9.4).
     *
     * @param kind {@code skipped}, {@code missing} or {@code test-config}
     * @param id   the test ({@code pkg.Class#method}) or the configuration change; stored as {@code acceptedSkips[].test}
     */
    record Unaccepted(String kind, String id) {
        @Override
        public String toString() {
            return kind + ": " + id;
        }
    }

    /**
     * A precheck result.
     *
     * @param id             the precheck ID ({@code PC-0003}); null for {@link #PENDING}
     * @param result         {@link #GREEN}, {@link #RED}, {@link #INFRASTRUCTURE} or {@link #PENDING}
     * @param treeHash       the tree it ran on
     * @param reused         true when an earlier result for the same tree was returned
     * @param failureKind    section 6.4's {@code failure.kind}, or null when green
     * @param summary        one line
     * @param excerpt        at most 80 relevant lines of the log, or null
     * @param unaccepted     skipped tests, missing tests and test-configuration changes not accepted yet
     * @param onlyUnaccepted true when the run is red only because of {@code unaccepted}
     * @param passed         the IDs of the tests that passed ({@code classname#name}, section 9.4), or null when the
     *                       runner does not report them; the task-tests check (WP41) is then skipped. The precheck
     *                       ({@link PrecheckCheckRunner}) always reports them.
     */
    record CheckResult(String id, String result, String treeHash, boolean reused, String failureKind, String summary,
                       String excerpt, List<Unaccepted> unaccepted, boolean onlyUnaccepted, List<String> passed) {

        public CheckResult {
            unaccepted = unaccepted == null ? List.of() : List.copyOf(unaccepted);
            passed = passed == null ? null : List.copyOf(passed);
        }

        /** A result whose runner does not report the passed tests. */
        public CheckResult(String id, String result, String treeHash, boolean reused, String failureKind, String summary,
                           String excerpt, List<Unaccepted> unaccepted, boolean onlyUnaccepted) {
            this(id, result, treeHash, reused, failureKind, summary, excerpt, unaccepted, onlyUnaccepted, null);
        }

        public static CheckResult green(String id, String treeHash) {
            return new CheckResult(id, GREEN, treeHash, false, null, "green", null, List.of(), false);
        }

        public static CheckResult red(String id, String treeHash, String failureKind, String summary, String excerpt) {
            return new CheckResult(id, RED, treeHash, false, failureKind, summary, excerpt, List.of(), false);
        }

        public static CheckResult infrastructure(String id, String treeHash, String failureKind, String summary) {
            return new CheckResult(id, INFRASTRUCTURE, treeHash, false, failureKind, summary, null, List.of(), false);
        }

        public static CheckResult pending() {
            return new CheckResult(null, PENDING, null, false, null, "no precheck has run on this tree yet", null, List.of(),
                    false);
        }

        /** Red only because of items the developer may accept (section 8.5, item 5). */
        public static CheckResult unaccepted(String id, String treeHash, List<Unaccepted> items) {
            return new CheckResult(id, RED, treeHash, false, items.isEmpty() ? "skipped" : kindOf(items), "red only because of "
                    + items.size() + " skipped, missing or test-configuration item(s)", null, items, true);
        }

        private static String kindOf(List<Unaccepted> items) {
            String k = items.get(0).kind();
            return "test-config".equals(k) ? "pom-tests" : k;
        }

        public boolean isGreen() {
            return GREEN.equals(result);
        }

        public boolean isRed() {
            return RED.equals(result);
        }

        public boolean isInfrastructure() {
            return INFRASTRUCTURE.equals(result);
        }

        public boolean isPending() {
            return PENDING.equals(result);
        }

        /** The same result marked as reused. */
        public CheckResult asReused() {
            return new CheckResult(id, result, treeHash, true, failureKind, summary, excerpt, unaccepted, onlyUnaccepted,
                    passed);
        }

        /** The same result with the IDs of the tests that passed. */
        public CheckResult withPassed(List<String> passedTests) {
            return new CheckResult(id, result, treeHash, reused, failureKind, summary, excerpt, unaccepted, onlyUnaccepted,
                    passedTests);
        }
    }
}
