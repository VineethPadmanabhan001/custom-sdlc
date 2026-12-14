package aisdlc.build;

import java.util.List;

/**
 * Table 9.3 of the spec: tells infrastructure failures from code failures by reading the log in order. Pure: it gets
 * what was found, not the process.
 *
 * @param result  {@code red} or {@code infrastructure} (a green run never gets here)
 * @param kind    {@code wrapper}, {@code dependency}, {@code jvm}, {@code compile}, {@code test}, {@code contract},
 *                {@code timeout} or {@code unknown}
 * @param summary one line
 */
public record LogVerdict(String result, String kind, String summary) {

    public static final String HINT_WRAPPER = "the service needs the Maven wrapper (`mvn wrapper:wrapper`)";

    /**
     * Classifies a Maven run that did not exit 0.
     *
     * @param scan             what the log showed
     * @param timedOut         the process was killed on timeout
     * @param timeoutMinutes   for the summary
     * @param pomChanged       this attempt changed a {@code pom.xml} or a build-settings file (O-25: an unresolved dependency is
     *                         then red; so are a JVM crash, an early timeout and a failure before compiling)
     * @param failingTests     the tests that failed or errored in the Surefire and Failsafe reports
     * @param allContractFails every failing test has a {@code valid: false} line in the contract calls
     */
    public static LogVerdict classify(LogScan scan, boolean timedOut, int timeoutMinutes, boolean pomChanged,
                                      List<String> failingTests, boolean allContractFails) {
        if (timedOut) {
            String text = "the build did not finish within " + timeoutMinutes + " minutes";
            if (scan.compilerLine) {
                return new LogVerdict(PrecheckResult.RED, "timeout", text + " (after compiling started)");
            }
            return pomChanged
                    ? new LogVerdict(PrecheckResult.RED, "timeout", text + " (before any compilation, after this attempt changed "
                            + "a pom.xml)")
                    : new LogVerdict(PrecheckResult.INFRASTRUCTURE, "timeout", text + " (before any compilation)");
        }
        // Review finding A8: what the code did comes first. A compiler error, or a failing test in the reports, is red
        // whatever else the log says (a test may print a network error or an hs_err_pid file name).
        boolean failedTests = !failingTests.isEmpty();
        if (scan.compilationError) {
            return new LogVerdict(PrecheckResult.RED, "compile", "compilation failed: " + firstSourceError(scan));
        }
        if (failedTests) {
            return testsFailed(failingTests, allContractFails);
        }
        if (scan.wrapperProblem) {
            return new LogVerdict(PrecheckResult.INFRASTRUCTURE, "wrapper",
                    "Maven could not start: " + scan.wrapperLine + " (check JAVA_HOME and the wrapper)");
        }
        if (scan.dependencyProblem) {
            return pomChanged
                    ? new LogVerdict(PrecheckResult.RED, "dependency",
                            "dependencies could not be resolved after this attempt changed a pom.xml: " + scan.dependencyLine)
                    : new LogVerdict(PrecheckResult.INFRASTRUCTURE, "dependency",
                            "dependencies could not be resolved (mirror or network): " + scan.dependencyLine);
        }
        if (scan.jvmCrash || scan.outOfMemory) {
            return pomChanged
                    ? new LogVerdict(PrecheckResult.RED, "jvm", "the Maven JVM crashed after this attempt changed a pom.xml: "
                            + scan.jvmLine)
                    : new LogVerdict(PrecheckResult.INFRASTRUCTURE, "jvm", "the Maven JVM crashed: " + scan.jvmLine);
        }
        if (scan.testFailure) {
            return testsFailed(failingTests, allContractFails);
        }
        String last = scan.errorLines.isEmpty() ? "see the log" : scan.errorLines.get(0);
        if (scan.compilerLine) {
            return new LogVerdict(PrecheckResult.RED, "unknown", "the build failed: " + last);
        }
        return pomChanged
                ? new LogVerdict(PrecheckResult.RED, "unknown", "the build failed before compiling, after this attempt changed a "
                        + "pom.xml: " + last)
                : new LogVerdict(PrecheckResult.INFRASTRUCTURE, "unknown", "the build failed before compiling: " + last);
    }

    private static LogVerdict testsFailed(List<String> failingTests, boolean allContractFails) {
        boolean failedTests = !failingTests.isEmpty();
        String kind = failedTests && allContractFails ? "contract" : "test";
        String what = failedTests ? failingTests.size() + (failingTests.size() == 1 ? " test failed: " : " tests failed: ")
                + names(failingTests) : "tests failed";
        return new LogVerdict(PrecheckResult.RED, kind, kind.equals("contract") ? "contract violated: " + what : what);
    }

    private static String firstSourceError(LogScan scan) {
        for (String l : scan.errorLines) {
            if (l.contains(".java") || l.contains(".kt")) {
                return l.replaceFirst("^\\[ERROR\\]\\s*", "");
            }
        }
        return scan.compileLine == null ? "see the log" : scan.compileLine.replaceFirst("^\\[ERROR\\]\\s*", "");
    }

    private static String names(List<String> tests) {
        List<String> shown = tests.size() > 3 ? tests.subList(0, 3) : tests;
        return String.join(", ", shown) + (tests.size() > 3 ? " and " + (tests.size() - 3) + " more" : "");
    }
}
