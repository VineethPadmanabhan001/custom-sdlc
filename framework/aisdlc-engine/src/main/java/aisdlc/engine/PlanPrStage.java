package aisdlc.engine;

import aisdlc.core.FeatureState;
import java.util.List;

/**
 * Stage 7, the plan PR (spec section 8.4; design section 2 stage 7, DD-18, N-3, O-3).
 *
 * <ol>
 *   <li><b>Not prepared:</b> the mechanical steps of section 8.7 on the plan branch ({@link PrSteps}): the pending
 *       documents are committed (with the griller's and planner's trailers), the audit report {@code reports/plan.md} is
 *       committed, the branch is pushed, and {@code plan.md} is locked on the pushed version (O-3). Then {@code human}
 *       {@code open-pr}: the developer opens the PR in ADO and records its number.</li>
 *   <li><b>Prepared, not recorded:</b> the same {@code human} answer again.</li>
 *   <li><b>Recorded:</b> {@code done}.</li>
 * </ol>
 * <b>Exit check:</b> the plan PR's number is recorded.
 */
public final class PlanPrStage implements StageHandler {

    private final Engine engine;

    public PlanPrStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return 7;
    }

    @Override
    public Answer decide(StepContext ctx) {
        FeatureState s = ctx.state();
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return ctx.done("Quick mode has no plan PR: the plan and the code go out in the one PR of stage 10. "
                    + ctx.nextHint());
        }
        PrSteps steps = new PrSteps(engine);
        PrSteps.Target t = steps.planTarget(s);
        FeatureState.Pr pr = PrSteps.prOf(s, t.branch());
        if (pr != null && pr.number != null) {
            return ctx.done("The plan PR #" + pr.number + " (" + t.branch() + " into " + pr.target + ") is recorded. "
                    + ctx.nextHint());
        }
        return PrStage.prepareAndHandOver(ctx, steps, t);
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return List.of();
        }
        String plan = s.branches.get("plan");
        FeatureState.Pr pr = PrSteps.prOf(s, plan);
        if (pr == null) {
            return List.of("the plan PR is not prepared (" + plan + "); run aisdlc step, or aisdlc pr open --kind plan");
        }
        if (pr.number == null) {
            return List.of("the plan PR's number is not recorded; open it in ADO, then: aisdlc pr record <number>");
        }
        return List.of();
    }
}
