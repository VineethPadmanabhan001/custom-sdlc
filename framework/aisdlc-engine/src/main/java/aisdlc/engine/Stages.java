package aisdlc.engine;

/** The stages of the workflow and what slice 1a builds of them. */
public final class Stages {

    /** The last stage the jar runs in slice 1a. */
    public static final int LAST_BUILT = 5;

    private static final String[] NAMES = {"start", "ingest", "pin", "contract", "grill", "clarify", "plan", "plan-pr",
        "build", "review", "phase-pr", "finish"};

    /** The configuration key under {@code checks.} for each of the stages 0 to 5. */
    private static final String[] CHECK_KEYS = {"start", "ingest", "pin", "contract", "grill", "clarify"};

    private Stages() {
    }

    public static String name(int stage) {
        return stage >= 0 && stage < NAMES.length ? NAMES[stage] : "stage-" + stage;
    }

    /** The key in {@code checks.<key>.blocking}, or null for a stage with no check built. */
    public static String checkKey(int stage) {
        return stage >= 0 && stage < CHECK_KEYS.length ? CHECK_KEYS[stage] : null;
    }

    public static boolean isBuilt(int stage) {
        return stage >= 0 && stage <= LAST_BUILT;
    }
}
