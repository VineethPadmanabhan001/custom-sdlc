package aisdlc.engine;

import aisdlc.core.FeatureState;
import java.util.List;

/**
 * The step logic of one stage (spec section 8.2). The {@link StepEngine} is a dispatcher: after its own checks and the
 * {@link StepInterceptor}s (section 8.3), it asks the handler of the feature's stage for the next answer.
 *
 * <p><b>Registering.</b> {@link StepRegistry#standard} builds one handler per stage, 0 to 12, by class name
 * ({@code StartStage} ... {@code FinishStage}, {@code RetroStage}), each through a public constructor taking the {@link Engine}. A later
 * package replaces its stub file (for example {@code PlanStage.java}) with the real handler, keeping the class name
 * and that constructor, and the registry picks it up. Tests register their own with {@link StepRegistry#with}.
 *
 * <p><b>Rules for {@link #decide}.</b>
 * <ul>
 *   <li>Never cross a stage boundary: leaving the stage is {@code state advance} (human-only).</li>
 *   <li>Do mechanical work first (commits, pushes, PR files), then answer the first step that needs a front end.</li>
 *   <li>Answer through the {@link StepContext} only ({@code ctx.done}, {@code ctx.human}, {@code ctx.stop},
 *       {@code ctx.agent}, {@code ctx.askQuestion}, {@code ctx.askChoice}); it issues tokens, runs, leases and the guard
 *       file, and records this handler as the owner of the step.</li>
 *   <li>Before an agent: call {@link StepContext#checkBeforeAgent} first (N-10), then prepare and write the brief.</li>
 *   <li>Work that counts attempts (tasks, review fixes, phase fixes) goes through {@link StepContext#attempts()}; such a
 *       handler also implements {@link AttemptOwner}.</li>
 * </ul>
 */
public interface StageHandler extends StepOwner {

    /** The stage this handler runs, 0 to 12. */
    int stage();

    /**
     * Called by the engine just before {@link #decide}, in every mode (quick included), while no step is open. Put here
     * what must exist before any step of the stage, so no path skips it. Stage 6 copies {@code templates/plan.md} to
     * {@code plan.md} when it is missing (section 8.4; the {@code plan} brief relies on it); see
     * {@link StepContext#copyTemplateIfMissing}. Default: nothing.
     */
    default void prepare(StepContext ctx) {
    }

    /** The next answer of this stage. May run mechanical steps first. */
    Answer decide(StepContext ctx);

    /**
     * The stage's exit check (DD-8): a list of failures, empty when the stage's work is done. {@code state advance}
     * runs it; a failure needs {@code --override <reason>} unless the team made {@code checks.<key>.blocking} true.
     */
    List<String> exitCheck(String feature, FeatureState s);

    /**
     * What {@link #exitCheck} would say now, for a page that shows it: it must never write. Default: the check itself, which
     * reads only in every stage but the plan's.
     */
    default List<String> exitLook(String feature, FeatureState s) {
        return exitCheck(feature, s);
    }

    /**
     * What the stage's exit check only warns about (slice 2, O-109): {@code state advance} lists these and moves on, with
     * no override. Default: none.
     */
    default List<String> exitWarnings(String feature, FeatureState s) {
        return List.of();
    }

    @Override
    default String key() {
        return "stage-" + stage();
    }
}
