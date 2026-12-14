package aisdlc.engine;

import aisdlc.core.FeatureState;
import java.util.List;

/**
 * Stage 12, the retro (slice 2, DD-32, O-114; spec 10.1): after finish in modes full and quick. Leaving it completes the
 * feature (stage 13). The work is {@link RetroService}'s.
 *
 * <ul>
 *   <li><b>decide:</b> the jar gathers the evidence. With no signal: {@code done} "nothing to review", and no model is
 *       called. With a signal the last reported run did not see: {@code agent} {@code aisdlc:retro} on brief
 *       {@code retro}. After the agent: {@code done}.</li>
 *   <li><b>Exit check:</b> none.</li>
 *   <li><b>Running again</b> (T-16): {@code aisdlc retro} ({@link StepEngine#retro}) at any time after stage 12, and in
 *       mode understand once the feature is complete (O-115). Its steps are owned by this handler too, so their reports
 *       come back here.</li>
 * </ul>
 */
public final class RetroStage implements StageHandler {

    /** The owner key of every retro step, at stage 12 and after it. */
    public static final String KEY = "stage-" + Stages.RETRO;

    private final Engine engine;

    public RetroStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return Stages.RETRO;
    }

    @Override
    public Answer decide(StepContext ctx) {
        return new RetroService(engine).decide(ctx, false);
    }

    /** {@code aisdlc retro} on a complete feature: the same evidence, an agent run only on a new signal. */
    Answer again(StepContext ctx) {
        return new RetroService(engine).decide(ctx, true);
    }

    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        return new RetroService(engine).afterAgent(ctx, step);
    }

    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        new RetroService(engine).onAbandon(ctx, step, adopt);
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        return List.of();
    }
}
