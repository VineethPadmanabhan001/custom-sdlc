package aisdlc.engine;

import aisdlc.core.FeatureState;
import java.util.List;

/**
 * A stage whose handler a later package builds (spec section 8.2). It answers {@code stop}, and {@code state advance}
 * and {@code state skip} refuse to move through it. The later package replaces the subclass's file with a real
 * {@link StageHandler} of the same name; it need not extend this class.
 */
public abstract class StubStage implements StageHandler {

    private final int stage;
    private final String builtBy;

    protected StubStage(int stage, String builtBy) {
        this.stage = stage;
        this.builtBy = builtBy;
    }

    @Override
    public int stage() {
        return stage;
    }

    /** The package that builds it, such as {@code WP18}. */
    public String builtBy() {
        return builtBy;
    }

    @Override
    public Answer decide(StepContext ctx) {
        return ctx.stop("Stage " + stage + " (" + Stages.name(stage) + ") is built in slice 1b, in a later package ("
                + builtBy + ").", "built in slice 1b");
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        return List.of("stage " + stage + " (" + Stages.name(stage) + ") is built in a later package (" + builtBy + ")");
    }
}
