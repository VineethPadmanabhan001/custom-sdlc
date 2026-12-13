package aisdlc.engine;

import aisdlc.vcs.PushFailedException;
import java.util.List;

/** What stages 7 and 10 share: prepare the PR, then hand it to the developer, mapping the failures to answers. */
final class PrStage {

    private PrStage() {
    }

    /**
     * Runs {@link PrSteps#prepare} and answers {@code human} {@code open-pr}; a branch that is not checked out or a tree
     * with other changes answers {@code human} ({@code switch-branch}, {@code commit-or-stash}); a failed push answers
     * {@code stop} {@code infrastructure} with git's message (A-14).
     */
    static Answer prepareAndHandOver(StepContext ctx, PrSteps steps, PrSteps.Target t) {
        PrSteps.Prepared p;
        try {
            p = steps.prepare(ctx.feature(), t);
        } catch (PrSteps.NotReady e) {
            return ctx.human(e.action(), e.command(), e.getMessage());
        } catch (PushFailedException e) {
            return ctx.stop(Answer.STOP_INFRASTRUCTURE, "The branch " + t.branch() + " could not be pushed.",
                    Briefs.oneLine(e.getMessage()) + ". Nothing was lost: the commits are on the branch here. Fix the cause "
                    + "(the remote, the sign-in, the network), then run `aisdlc step` again: it pushes again.", null,
                    List.of("aisdlc step", "aisdlc pr open --kind " + t.kind() + (t.phase() == null ? ""
                            : " --phase " + t.phase().toLowerCase(java.util.Locale.ROOT))));
        }
        return steps.openPrHuman(ctx, t, p);
    }
}
