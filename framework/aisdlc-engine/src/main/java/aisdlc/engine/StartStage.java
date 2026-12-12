package aisdlc.engine;

import aisdlc.core.FeatureState;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Stage 0, start: {@code done} once the folder, the plan branch and the state exist ({@code start} made them). */
public final class StartStage implements StageHandler {

    private final Engine engine;

    public StartStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return 0;
    }

    @Override
    public Answer decide(StepContext ctx) {
        FeatureState s = ctx.state();
        List<String> failures = exitCheck(ctx.feature(), s);
        if (!failures.isEmpty()) {
            return ctx.stop("The feature is not set up.", String.join("; ", failures));
        }
        return ctx.done("Stage 0 (start) is done: the folder, the plan branch and the state exist. " + StepContext.nextHint(s));
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState state) {
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(engine.paths().featureDir(feature))) {
            out.add("the feature folder " + engine.featureRel(feature) + " does not exist");
        }
        String branch = state.branches.get("plan");
        if (branch == null || !engine.git().branchExists(branch)) {
            out.add("the plan branch " + branch + " does not exist");
        }
        return out;
    }
}
