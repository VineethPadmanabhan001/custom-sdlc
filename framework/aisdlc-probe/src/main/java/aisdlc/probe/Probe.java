package aisdlc.probe;

import java.util.Set;

/**
 * One check of design section 9 that only the target machine can settle (DD-25). A probe is read-only on the machine:
 * it may write only inside {@link ProbeContext#runDir()}, and it returns the platform settings it picks in its
 * {@link Outcome}; {@link ProbeRunner} writes those (probe keys only).
 */
public interface Probe {

    /** The check number of design section 9, as text: {@code "1"} to {@code "19"}. */
    String id();

    String title();

    Mode mode();

    /** The settings keys this probe may pick, as dotted keys. Empty for a probe that picks none. */
    default Set<String> mayWrite() {
        return Set.of();
    }

    /**
     * How many premium requests the probe will cost when it runs (one per {@code -p} run of the Copilot CLI); 0 for a
     * probe that makes no model call. The runner prints the sum before it starts any model-call probe.
     */
    default int modelRuns(ProbeContext ctx) {
        return 0;
    }

    /** What to tell the developer before a probe that takes a while (a model call, Maven, a slow network), or null. */
    default String waitNote() {
        return null;
    }

    /** Runs the probe. A thrown exception becomes a {@code fail} with the exception's name. */
    Outcome run(ProbeContext ctx) throws Exception;
}
