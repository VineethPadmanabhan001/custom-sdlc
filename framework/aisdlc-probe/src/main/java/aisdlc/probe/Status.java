package aisdlc.probe;

/** What a probe found (section 6.10): {@code pass}, {@code fail}, {@code skipped}, {@code manual} or {@code info}. */
public enum Status {
    PASS, FAIL, SKIPPED, MANUAL, INFO;

    /** The word written to {@code results.json}. */
    public String word() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
