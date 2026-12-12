package aisdlc.lint;

import java.nio.file.Path;
import java.util.List;

/** What {@code lint-kit} found in one folder. */
public record LintResult(Path dir, boolean team, List<LintFinding> findings) {

    public List<LintFinding> failures() {
        return findings.stream().filter(f -> f.severity() == LintFinding.Severity.FAIL).toList();
    }

    public List<LintFinding> warnings() {
        return findings.stream().filter(f -> f.severity() == LintFinding.Severity.WARN).toList();
    }

    public boolean ok() {
        return failures().isEmpty();
    }

    /** True when a failure with this code exists. */
    public boolean hasFailure(String code) {
        return failures().stream().anyMatch(f -> f.code().equals(code));
    }
}
