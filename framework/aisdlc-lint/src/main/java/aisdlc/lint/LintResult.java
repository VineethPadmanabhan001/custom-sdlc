package aisdlc.lint;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/**
 * What {@code lint-kit} found in one folder.
 *
 * @param dir           the folder linted
 * @param team          linted as a team kit
 * @param findings      the failures and warnings, in the order found
 * @param knowledgeOnly the folder is a knowledge-only repo: {@code knowledge/} and no plugin, so only the knowledge rules ran
 */
public record LintResult(Path dir, boolean team, List<LintFinding> findings, boolean knowledgeOnly) {

    public LintResult(Path dir, boolean team, List<LintFinding> findings) {
        this(dir, team, findings, false);
    }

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

    /** The findings with one of these codes ({@link LintCodes#KNOWLEDGE_SAFETY}, for example), failures and warnings. */
    public List<LintFinding> withCodes(Collection<String> codes) {
        return findings.stream().filter(f -> codes.contains(f.code())).toList();
    }

    /** The findings about files under {@code knowledge/}. */
    public List<LintFinding> knowledge() {
        return findings.stream().filter(f -> f.file().equals(KitLayout.KNOWLEDGE_DIR)
                || f.file().startsWith(KitLayout.KNOWLEDGE_DIR + "/")).toList();
    }
}
