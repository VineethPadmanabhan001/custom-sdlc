package aisdlc.lint;

/**
 * One result of {@code lint-kit}: a failure or a warning, with its code (section 15.6), the file it concerns (relative to
 * the linted folder, with forward slashes) and a message.
 */
public record LintFinding(Severity severity, String code, String file, String message) {

    public enum Severity { FAIL, WARN }

    public static LintFinding fail(String code, String file, String message) {
        return new LintFinding(Severity.FAIL, code, file, message);
    }

    public static LintFinding warn(String code, String file, String message) {
        return new LintFinding(Severity.WARN, code, file, message);
    }

    @Override
    public String toString() {
        return severity + " " + code + " " + file + ": " + message;
    }
}
