package aisdlc.evals.build;

import java.util.List;
import java.util.Map;

/** What {@link BuildGrader} found: the checks, and figures that are reported but not judged. */
public record BuildResult(String feature, String generatedAt, String workspace, int phases, int planPhases,
                          int maxPhases, boolean full, List<Check> checks, Map<String, Object> info) {

    public static final String PASS = "pass";
    public static final String FAIL = "fail";
    public static final String SKIP = "skip";

    /** One check. {@code lines} are the details, one per line. */
    public record Check(String id, String title, String status, String detail, List<String> lines) {

        public boolean failed() {
            return FAIL.equals(status);
        }
    }

    /** True when no check failed (a skipped check does not count). */
    public boolean passed() {
        return checks.stream().noneMatch(Check::failed);
    }

    public long failedCount() {
        return checks.stream().filter(Check::failed).count();
    }

    public long passedCount() {
        return checks.stream().filter(c -> PASS.equals(c.status())).count();
    }
}
