package aisdlc.build;

import java.util.ArrayList;
import java.util.List;

/**
 * The plain-text form of a result for people and agents: one summary line, then each failing test with its first
 * message line, cut at {@value #MAX_LINES} lines in total (spec 9.6).
 */
public final class ResultText {

    public static final int MAX_LINES = 60;

    private ResultText() {
    }

    public static List<String> precheck(PrecheckResult r, boolean reused, boolean countedNow) {
        List<String> lines = new ArrayList<>();
        StringBuilder head = new StringBuilder("precheck ").append(r.id).append(": ").append(r.result.toUpperCase(java.util.Locale.ROOT));
        if (r.failure != null) {
            head.append(" (").append(r.failure.kind).append(") - ").append(r.failure.summary);
        } else {
            head.append(" - ").append(r.tests.run).append(" tests run, ").append(r.tests.failed + r.tests.errors).append(" failed, ")
                    .append(r.tests.skipped).append(" skipped");
        }
        if (reused) {
            head.append(" [earlier result for this tree; Maven did not run again]");
        }
        head.append(r.counted ? (countedNow || !reused ? " [counted]" : " [counted earlier]") : " [not counted]");
        lines.add(head.toString());
        if (r.failure != null) {
            body(lines, r.failure, r.tests.failedTests);
        }
        for (String w : r.warnings) {
            lines.add("warning: " + w);
        }
        PrecheckResult.ContractSection c = r.contract;
        if (!c.mode.equals("off")) {
            lines.add("contract (" + c.mode + "): " + c.calls + " calls, " + c.violations.size() + " violations");
            for (PrecheckResult.Violation v : c.violations) {
                lines.add("  violation: " + v.operation + " -> " + v.status + (v.test == null ? "" : " (" + v.test + ")") + ": " + v.message);
            }
            c.uncoveredOperations.forEach(o -> lines.add("  not covered: " + o));
            c.uncoveredResponses.forEach(o -> lines.add("  response not covered: " + o));
        }
        if (r.maven.log != null) {
            lines.add("log: " + r.maven.log);
        }
        return cut(lines, r.maven.log);
    }

    public static List<String> test(TestRunResult r) {
        List<String> lines = new ArrayList<>();
        long failed = r.tests.stream().filter(t -> t.status.equals(TestRunResult.FAILED) || t.status.equals(TestRunResult.ERROR)).count();
        StringBuilder head = new StringBuilder("test ").append(r.id).append(": ").append(r.result.toUpperCase(java.util.Locale.ROOT));
        if (r.failure != null && failed == 0) {
            head.append(" (").append(r.failure.kind).append(") - ").append(r.failure.summary);
        } else {
            head.append(" - ").append(failed == 0 ? r.tests.size() + " tests passed" : failed + " of " + r.tests.size() + " tests failed");
        }
        lines.add(head.toString());
        for (TestRunResult.TestCase t : r.tests) {
            if (t.status.equals(TestRunResult.FAILED) || t.status.equals(TestRunResult.ERROR)) {
                lines.add("  FAILED " + t.id + (t.message == null ? "" : ": " + t.message));
            }
        }
        if (r.failure != null && failed == 0 && r.failure.excerpt != null && !r.failure.excerpt.isBlank()) {
            for (String l : r.failure.excerpt.split("\n")) {
                lines.add("  " + l);
            }
        }
        if (r.warning != null) {
            lines.add("warning: " + r.warning);
        }
        if (r.log != null) {
            lines.add("log: " + r.log);
        }
        return cut(lines, r.log);
    }

    private static void body(List<String> lines, PrecheckResult.Failure f, List<PrecheckResult.FailedTest> failedTests) {
        switch (f.kind) {
            case "test", "contract" -> {
                if (!failedTests.isEmpty()) {
                    for (PrecheckResult.FailedTest t : failedTests) {
                        lines.add("  FAILED " + t.id + (t.message == null ? "" : ": " + t.message));
                    }
                    return;
                }
                excerpt(lines, f);
            }
            case "skipped", "missing", "pom-tests" -> {
                for (String item : f.items) {
                    lines.add("  needs acceptance: " + item);
                }
                lines.add("  only the developer can accept these (the step loop asks)");
            }
            case "wrapper" -> {
                excerpt(lines, f);
                lines.add("  hint: " + LogVerdict.HINT_WRAPPER + ", and check JAVA_HOME");
            }
            default -> excerpt(lines, f);
        }
    }

    private static void excerpt(List<String> lines, PrecheckResult.Failure f) {
        if (f.excerpt != null && !f.excerpt.isBlank()) {
            for (String l : f.excerpt.split("\n")) {
                lines.add("  " + l);
            }
        }
    }

    private static List<String> cut(List<String> lines, String log) {
        if (lines.size() <= MAX_LINES) {
            return lines;
        }
        List<String> out = new ArrayList<>(lines.subList(0, MAX_LINES - 1));
        out.add("... " + (lines.size() - MAX_LINES + 1) + " more lines" + (log == null ? "" : "; see " + log));
        return out;
    }
}
