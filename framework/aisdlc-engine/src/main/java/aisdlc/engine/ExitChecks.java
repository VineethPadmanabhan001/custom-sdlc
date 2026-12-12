package aisdlc.engine;

import aisdlc.core.FeatureState;
import java.util.ArrayList;
import java.util.List;

/**
 * The exit check of each stage (DD-8): a list of failures, empty when the stage's work is done. Each stage's handler
 * holds its check ({@link StageHandler#exitCheck}); this class finds it in the {@link StepRegistry}.
 */
public final class ExitChecks {

    private final StepRegistry registry;

    public ExitChecks(Engine engine) {
        this(StepRegistry.standard(engine));
    }

    public ExitChecks(StepRegistry registry) {
        this.registry = registry;
    }

    /** What the check of {@code stage} is called in overrides and messages. */
    public static String name(int stage) {
        return "exit check of stage " + stage + " (" + Stages.name(stage) + ")";
    }

    public List<String> run(String feature, FeatureState state, int stage) {
        StageHandler h = registry.handler(stage);
        if (h == null) {
            return List.of("stage " + stage + " has no exit check");
        }
        List<String> out = h.exitCheck(feature, state);
        return out == null ? new ArrayList<>() : new ArrayList<>(out);
    }
}
