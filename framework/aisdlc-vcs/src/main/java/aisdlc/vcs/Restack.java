package aisdlc.vcs;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.StateStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code restack} (DD-10). A phase's PR targets the branch below it, so a fix on a lower phase leaves the upper phases on
 * an old base. For each phase whose recorded base commit is no longer the tip of the branch below, the phase is rebased
 * from the recorded base onto the new tip ({@code git rebase --onto}), the new base is recorded, and the branch is
 * force-pushed with a lease on the sha this clone last saw on the remote. A branch that was never pushed is only rebased.
 * A branch whose remote-tracking branch has commits the local branch lacks is refused before it moves: the push would
 * remove them.
 *
 * <p>A conflict aborts that rebase and stops the run: the branch is as it was, nothing of it is pushed, and phases
 * rebased earlier in the run keep their new base. The tree must be clean and no agent step may be open; the starting
 * branch is checked out again at the end.
 */
public final class Restack {

    /** One phase that was rebased. {@code pushed} is false when the branch was not on the remote yet. */
    public record Moved(String phase, String branch, String onto, String oldBase, String newBase, boolean pushed) {
    }

    public record Result(List<Moved> moved, List<PrService.RetargetNote> retargets, List<String> notes, String startBranch) {
    }

    private final StateStore store;
    private final GitCli cli;
    private final Git git;
    private final GitRemote remote;

    public Restack(StateStore store, GitCli cli, Git git, GitRemote remote) {
        this.store = store;
        this.cli = cli;
        this.git = git;
        this.remote = remote;
    }

    /** {@code restack}: the phases above the lowest one follow the branch below them. */
    public Result restack(String feature) {
        return run(feature, null);
    }

    /**
     * {@code restack --onto <target>}: after the PR below merged (squash merges included), the lowest open phase is rebased
     * from its recorded base onto {@code target}, then the phases above follow it. The PR of that phase gets a prepared retarget.
     */
    public Result restackOnto(String feature, String target) {
        if (target == null || target.isBlank()) {
            throw AisdlcException.usage("restack --onto needs a branch");
        }
        return run(feature, target);
    }

    private Result run(String feature, String onto) {
        FeatureState state = store.read(feature);
        if (state.openStep != null) {
            throw AisdlcException.refused("restack does not run while an agent step is open (" + state.openStep.id
                    + "); finish or close the step first");
        }
        List<String> dirty = git.statusPorcelain();
        if (!dirty.isEmpty()) {
            throw AisdlcException.refused("restack needs a clean working tree; commit or stash first. Changed: "
                    + String.join(", ", dirty.subList(0, Math.min(dirty.size(), 10))));
        }
        List<FeatureState.Phase> phases = Branches.ordered(state);
        String start = git.currentBranch();
        List<Moved> moved = new ArrayList<>();
        List<PrService.RetargetNote> retargets = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        try {
            int from = 1;
            if (onto != null) {
                from = ontoLowestOpen(feature, state, phases, onto, moved, retargets, notes);
            }
            for (int i = from; i < phases.size(); i++) {
                FeatureState.Phase ph = phases.get(i);
                FeatureState.Phase below = phases.get(i - 1);
                // The phase above a retargeted one sits on a phase branch; one already moved onto the base branch has no base to follow.
                if (!below.branch.equals(ph.base) || isMerged(state, ph)) {
                    continue;
                }
                Optional<String> tip = cli.branchTip(below.branch);
                if (tip.isEmpty()) {
                    notes.add("Phase " + below.id + " has no local branch " + below.branch + "; " + ph.id + " was not restacked.");
                    continue;
                }
                if (ph.baseCommit == null || ph.baseCommit.isBlank()) {
                    notes.add("Phase " + ph.id + " has no recorded base commit; rebase it by hand.");
                    continue;
                }
                if (tip.get().equals(ph.baseCommit)) {
                    continue;
                }
                moved.add(rebase(feature, ph, below.branch, tip.get(), false));
            }
        } finally {
            restoreStart(start);
        }
        if (moved.isEmpty()) {
            notes.add("Nothing to restack: every phase is on the tip of the branch below it.");
        }
        return new Result(moved, retargets, notes, start);
    }

    /** Handles the lowest open phase for {@code --onto}; returns the index of the first phase left for the normal pass. */
    private int ontoLowestOpen(String feature, FeatureState state, List<FeatureState.Phase> phases, String target,
            List<Moved> moved, List<PrService.RetargetNote> retargets, List<String> notes) {
        int low = -1;
        for (int i = 0; i < phases.size(); i++) {
            if (!isMerged(state, phases.get(i))) {
                low = i;
                break;
            }
        }
        if (low < 0) {
            throw AisdlcException.refused("every phase of '" + feature + "' is merged; there is nothing to restack onto " + target);
        }
        FeatureState.Phase ph = phases.get(low);
        if (ph.baseCommit == null || ph.baseCommit.isBlank()) {
            throw AisdlcException.refused("phase " + ph.id + " has no recorded base commit; rebase it by hand: git rebase --onto "
                    + target + " <old base> " + ph.branch);
        }
        remote.fetch(target).ifPresent(msg -> notes.add("Could not fetch " + target + " from " + remote.remoteName()
                + " (" + msg + "); using what this clone has."));
        String newTip = resolveTarget(target);
        Moved m = rebase(feature, ph, target, newTip, true);
        moved.add(m);
        String at = store.clock().iso();
        store.update(feature, s -> PrService.prepareIn(s, ph.branch, target, at).ifPresent(retargets::add));
        return low + 1;
    }

    /** The most advanced of the remote-tracking and the local branch of {@code target}. */
    private String resolveTarget(String target) {
        Optional<String> remoteTip = cli.trackingTip(remote.remoteName(), target);
        Optional<String> localTip = cli.branchTip(target);
        if (remoteTip.isPresent() && localTip.isPresent()) {
            if (cli.isAncestor(remoteTip.get(), localTip.get()) && !remoteTip.get().equals(localTip.get())) {
                return localTip.get();
            }
            return remoteTip.get();
        }
        return remoteTip.or(() -> localTip)
                .or(() -> cli.commitOf(target))
                .orElseThrow(() -> AisdlcException.refused("the branch '" + target + "' does not exist here or on "
                        + remote.remoteName()));
    }

    private Moved rebase(String feature, FeatureState.Phase ph, String ontoName, String newTip, boolean retargetBase) {
        String branch = ph.branch;
        String oldBase = ph.baseCommit;
        String expectedRemote = cli.trackingTip(remote.remoteName(), branch).orElse(null);
        refuseWhenTheRemoteIsAhead(branch, expectedRemote);
        var r = cli.run("rebase", "--onto", newTip, oldBase, branch);
        if (!r.ok()) {
            List<String> files = conflictedFiles();
            cli.run("rebase", "--abort");
            throw new RestackConflictException(branch, files, "restack of " + branch + " hit a conflict"
                    + (files.isEmpty() ? "" : " in " + String.join(", ", files))
                    + ". The rebase was aborted and nothing was pushed for this branch. Resolve it by hand: git switch " + branch
                    + "; git rebase --onto " + newTip + " " + oldBase + " (then record the new base and push)."
                    + (r.timedOut() ? " Git timed out." : ""));
        }
        store.update(feature, s -> {
            FeatureState.Phase p = s.phaseById(ph.id);
            p.baseCommit = newTip;
            if (retargetBase) {
                p.base = ontoName;
            }
            s.record(store.clock(), "restack", Map.of("phase", ph.id, "branch", branch, "onto", newTip));
        });
        ph.baseCommit = newTip;
        if (retargetBase) {
            ph.base = ontoName;
        }
        boolean pushed = false;
        if (expectedRemote != null) {
            try {
                remote.pushForceWithLease(branch, expectedRemote);
            } catch (PushFailedException e) {
                throw new PushFailedException(e.getMessage() + "\n" + branch + " was rebased here and its new base is recorded, but "
                        + "the remote was not updated, and the phases above it were not restacked. Inspect the remote branch, "
                        + "then push by hand (git push --force-with-lease) and run aisdlc restack again.", e.staleLease());
            }
            pushed = true;
        }
        return new Moved(ph.id, branch, ontoName, oldBase, newTip, pushed);
    }

    /**
     * Review finding A9: the lease is taken from the remote-tracking branch, so once a commit on the remote was fetched
     * the lease matches and the force-push would drop that commit. Refuses, naming the commits, before anything moves.
     */
    private void refuseWhenTheRemoteIsAhead(String branch, String remoteTip) {
        if (remoteTip == null) {
            return;
        }
        String local = cli.branchTip(branch).orElse(null);
        if (local == null || cli.isAncestor(remoteTip, local)) {
            return;
        }
        String tracking = remote.remoteName() + "/" + branch;
        String commits = cli.tryOut("log", "--format=%h %s", "-n", "5", local + ".." + remoteTip).orElse(remoteTip)
                .replace("\n", "; ");
        throw AisdlcException.refused("restack did not move " + branch + ": " + tracking + " has commits the local branch does "
                + "not have (" + commits + "). A force-push would remove them from the remote. Bring them into the local branch "
                + "first (git switch " + branch + "; git rebase " + tracking + "), then run aisdlc restack again.");
    }

    private List<String> conflictedFiles() {
        var r = cli.run("diff", "--name-only", "--diff-filter=U");
        List<String> files = new ArrayList<>();
        if (r.ok()) {
            for (String l : r.out().split("\n")) {
                if (!l.isBlank()) {
                    files.add(l.trim());
                }
            }
        }
        return files;
    }

    private void restoreStart(String start) {
        if (start != null && !"HEAD".equals(start) && !start.equals(git.currentBranch())) {
            cli.run("checkout", "-q", start);
        }
    }

    private static boolean isMerged(FeatureState s, FeatureState.Phase p) {
        FeatureState.Pr pr = PrService.lastFor(s, p.branch);
        return pr != null && pr.merged != null;
    }
}
