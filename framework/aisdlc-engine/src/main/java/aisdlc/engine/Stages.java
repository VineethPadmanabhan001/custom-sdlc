package aisdlc.engine;

/** The stages of the workflow (design section 2) and their names. */
public final class Stages {

    /** The last stage of modes full and quick: 11, finish. */
    public static final int LAST = 11;

    /** The stage a full or quick feature is at once complete (O-21). */
    public static final int COMPLETE = 12;

    /** The last stage of mode understand: 5, clarify. Stage 6 or more there means complete. */
    public static final int LAST_UNDERSTAND = 5;

    /**
     * The last stage the jar runs. Slice 1a had 5; since slice 1b every stage has a handler (some are stubs of later
     * packages, see {@link StepRegistry#isStub}), so it equals {@link #LAST}. Kept for slice 1a's callers; new code
     * uses {@link #LAST}.
     */
    public static final int LAST_BUILT = LAST;

    /** The first stage of a phase's pass, and its last (8 build, 9 review, 10 phase PR). */
    public static final int PHASE_FIRST = 8;
    public static final int PHASE_LAST = 10;

    private static final String[] NAMES = {"start", "ingest", "pin", "contract", "grill", "clarify", "plan", "plan-pr",
        "build", "review", "phase-pr", "finish", "complete"};

    /** The configuration key under {@code checks.} of each stage 0 to 11; it is also {@link #name}. */
    private static final String[] CHECK_KEYS = {"start", "ingest", "pin", "contract", "grill", "clarify", "plan", "plan-pr",
        "build", "review", "phase-pr", "finish"};

    private Stages() {
    }

    public static String name(int stage) {
        return stage >= 0 && stage < NAMES.length ? NAMES[stage] : "stage-" + stage;
    }

    /** The key in {@code checks.<key>.blocking}, or null for a stage with no check. */
    public static String checkKey(int stage) {
        return stage >= 0 && stage < CHECK_KEYS.length ? CHECK_KEYS[stage] : null;
    }

    /** True for a stage of the workflow, 0 to 11. */
    public static boolean isBuilt(int stage) {
        return stage >= 0 && stage <= LAST;
    }

    /** True for the stages run once per phase (8, 9, 10). */
    public static boolean isPhaseStage(int stage) {
        return stage >= PHASE_FIRST && stage <= PHASE_LAST;
    }
}
