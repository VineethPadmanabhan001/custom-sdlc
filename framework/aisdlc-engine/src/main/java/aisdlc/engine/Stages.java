package aisdlc.engine;

/** The stages of the workflow (design section 2; section 14.8 for the retro) and their names. */
public final class Stages {

    /** Stage 11, finish: every PR has a number. */
    public static final int FINISH = 11;

    /** Stage 12, retro (slice 2, DD-32, O-114): the evidence of how the knowledge served the feature, and one agent run. */
    public static final int RETRO = 12;

    /** The last stage of modes full and quick: 12, the retro (11, finish, before slice 2's step 5). */
    public static final int LAST = RETRO;

    /**
     * The stage a full or quick feature is at once complete (O-21): 13 since state schema 3 (O-114). A schema-2 state at
     * 12, complete under the old numbers, reads as 13.
     */
    public static final int COMPLETE = 13;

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
        "build", "review", "phase-pr", "finish", "retro", "complete"};

    /** The configuration key under {@code checks.} of each stage 0 to 12; it is also {@link #name}. */
    private static final String[] CHECK_KEYS = {"start", "ingest", "pin", "contract", "grill", "clarify", "plan", "plan-pr",
        "build", "review", "phase-pr", "finish", "retro"};

    private Stages() {
    }

    public static String name(int stage) {
        return stage >= 0 && stage < NAMES.length ? NAMES[stage] : "stage-" + stage;
    }

    /** The key in {@code checks.<key>.blocking}, or null for a stage with no check. */
    public static String checkKey(int stage) {
        return stage >= 0 && stage < CHECK_KEYS.length ? CHECK_KEYS[stage] : null;
    }

    /** True for a stage of the workflow, 0 to 12. */
    public static boolean isBuilt(int stage) {
        return stage >= 0 && stage <= LAST;
    }

    /** True for the stages run once per phase (8, 9, 10). */
    public static boolean isPhaseStage(int stage) {
        return stage >= PHASE_FIRST && stage <= PHASE_LAST;
    }
}
