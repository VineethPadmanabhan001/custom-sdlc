package aisdlc.engine;

import aisdlc.core.FeatureState;
import java.util.List;

/**
 * Stage 10, the phase PR of the current phase (spec section 8.4; design section 2 stage 10, DD-10, DD-18, N-3).
 *
 * <p>Like stage 7 ({@link PlanPrStage}), on the phase's branch: the pending documents and the phase's audit report
 * {@code reports/p<N>.md} are committed, the branch is pushed, the PR file is written, and the developer opens the PR in
 * ADO, targeting the branch below (P1: the plan branch); then records its number. Quick mode: the one PR, from the plan
 * branch into {@code branches.base} (DD-24).
 *
 * <p><b>Exit check:</b> the phase's PR number is recorded.
 */
public final class PhasePrStage implements StageHandler {

    private final Engine engine;

    public PhasePrStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return Stages.PHASE_LAST;
    }

    @Override
    public Answer decide(StepContext ctx) {
        FeatureState s = ctx.state();
        PrSteps steps = new PrSteps(engine);
        PrSteps.Target t = steps.phaseTarget(s, Math.max(1, s.phase));
        FeatureState.Pr pr = PrSteps.prOf(s, t.branch());
        if (pr != null && pr.number != null) {
            return ctx.done("The PR #" + pr.number + " of phase " + t.phase() + " (" + t.branch() + " into " + pr.target
                    + ") is recorded. " + ctx.nextHint());
        }
        return PrStage.prepareAndHandOver(ctx, steps, t);
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        PrSteps.Target t = new PrSteps(engine).phaseTarget(s, Math.max(1, s.phase));
        FeatureState.Pr pr = PrSteps.prOf(s, t.branch());
        if (pr == null) {
            return List.of("the PR of phase " + t.phase() + " is not prepared (" + t.branch() + "); run aisdlc step, or "
                    + "aisdlc pr open --kind phase --phase " + t.phase().toLowerCase(java.util.Locale.ROOT));
        }
        if (pr.number == null) {
            return List.of("the PR of phase " + t.phase() + " has no recorded number; open it in ADO, then: aisdlc pr record "
                    + "<number>");
        }
        return List.of();
    }
}
