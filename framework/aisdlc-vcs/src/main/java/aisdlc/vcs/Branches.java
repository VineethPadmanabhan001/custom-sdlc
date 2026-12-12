package aisdlc.vcs;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Phase branches (DD-10). P1 branches from the plan branch; each later phase from the one below. The state records the
 * base branch and the base's tip, which is what a later {@link Restack} rebases from.
 */
public final class Branches {

    private Branches() {
    }

    /**
     * Makes (or finds) the branch of phase {@code number} and switches to it. The state's {@code phases[]} entry gets its
     * branch, base, {@code baseCommit} and {@code createdAt}; an entry that already exists keeps its recorded base.
     * Phase 1 needs {@code branches.plan} in the state; later phases need the branch below to exist.
     */
    public static FeatureState.Phase createPhaseBranch(Git git, StateStore store, String prefix, String feature, int number,
            String title) {
        if (number < 1) {
            throw AisdlcException.internal("phase number must be 1 or more: " + number);
        }
        FeatureState snapshot = store.read(feature);
        String base = number == 1 ? snapshot.branches.get("plan") : Paths.phaseBranch(prefix, feature, number - 1);
        if (base == null || base.isBlank()) {
            throw AisdlcException.refused("the plan branch of '" + feature + "' is not recorded; cannot create phase P1");
        }
        if (!git.branchExists(base)) {
            throw AisdlcException.refused("the branch below phase P" + number + " does not exist: " + base);
        }
        String branch = Paths.phaseBranch(prefix, feature, number);
        String baseTip = git.run("rev-parse", "--verify", "refs/heads/" + base).out().trim();
        String baseCommit;
        if (git.branchExists(branch)) {
            if (!branch.equals(git.currentBranch())) {
                git.checkout(branch);
            }
            baseCommit = git.run("merge-base", base, branch).out().trim();
        } else {
            git.createAndCheckout(branch, base);
            baseCommit = baseTip;
        }
        String id = "P" + number;
        String at = store.clock().iso();
        FeatureState written = store.update(feature, s -> {
            FeatureState.Phase p = s.phaseById(id);
            if (p == null) {
                p = new FeatureState.Phase();
                p.id = id;
                s.phases.add(p);
                s.phases.sort(Comparator.comparingInt(Branches::numberOf));
            }
            if (title != null && !title.isBlank()) {
                p.title = title;
            }
            p.branch = branch;
            if (p.base == null || p.baseCommit == null) {
                p.base = base;
                p.baseCommit = baseCommit;
            }
            if (p.createdAt == null) {
                p.createdAt = at;
            }
        });
        return written.phaseById(id);
    }

    /** The phase number of a phase ID such as {@code P2}. */
    public static int numberOf(FeatureState.Phase p) {
        try {
            return Integer.parseInt(p.id.substring(1));
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE;
        }
    }

    /** The phases that have a branch, in order. */
    public static List<FeatureState.Phase> ordered(FeatureState s) {
        List<FeatureState.Phase> out = new ArrayList<>();
        for (FeatureState.Phase p : s.phases) {
            if (p.branch != null && !p.branch.isBlank()) {
                out.add(p);
            }
        }
        out.sort(Comparator.comparingInt(Branches::numberOf));
        return out;
    }
}
