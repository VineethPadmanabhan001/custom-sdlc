package aisdlc.probe;

/**
 * The lengths of time the probes use, as one record so a test can shorten them. The real values are the defaults.
 *
 * @param longCallSeconds    check 13: how long the shell call lasts ("several minutes")
 * @param modelRunSeconds    the limit for one {@code -p} run of the Copilot CLI
 * @param commandSeconds     the limit for a short command (a version, a plugin list, one PowerShell line)
 * @param mavenMinutes       the limit for one Maven run of check 17
 * @param networkGiveUpAfter check 16: stop a route after this many failed requests in a row with no page read
 */
public record Tuning(int longCallSeconds, int modelRunSeconds, int commandSeconds, int mavenMinutes, int networkGiveUpAfter) {

    public static Tuning real() {
        return new Tuning(240, 300, 60, 20, 3);
    }
}
