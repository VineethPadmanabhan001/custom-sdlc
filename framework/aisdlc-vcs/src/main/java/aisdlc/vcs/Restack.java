package aisdlc.vcs;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.StateStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 *
 * <p>With {@link #pauseOnConflict} (DD-33, design section 16.1; {@code conflicts.help: on}) a conflict leaves the rebase
 * paused instead: the branch's tip is saved under {@link #savedRef}, the state's {@code conflict} records the rest, and
 * the result names the stop ({@link Paused}). Nothing is pushed for that branch and the starting branch is not checked
 * out again: the rebase holds the tree. The engine settles the stops; then {@link #finishPaused} records the new base,
 * pushes with the lease and lets the phases above follow, and {@link #undo} gives up.
 */
public final class Restack {

    /** One phase that was rebased. {@code pushed} is false when the branch was not on the remote yet. */
    public record Moved(String phase, String branch, String onto, String oldBase, String newBase, boolean pushed) {
    }

    /** A rebase left paused at a conflict (DD-33): the stop's files; the state's {@code conflict} holds the rest. */
    public record Paused(int n, String phase, String branch, String ontoName, List<String> files) {
        /** One paragraph for the developer: what stopped, and the ways on, in both front ends. */
        public String text() {
            return "The rebase of " + branch + " (" + (PLAN_ID.equals(phase) ? "the plan branch" : phase) + ") onto "
                    + ontoName + " stopped at a conflict in " + String.join(", ", files) + ". It is paused, and nothing "
                    + "of it is pushed. " + CONTINUE_TEXT + " Or settle the files by hand (remove the conflict markers), "
                    + "then continue the same way: aisdlc still runs the full build and pushes. To give up: `aisdlc "
                    + "conflict undo`. To have restack and sync undo a conflict at once instead of pausing, set "
                    + "`conflicts.help: off` in .aisdlc/config.yaml.";
        }
    }

    /** How a paused restack goes on, in both front ends (the {@code merge} skill, and Run in the web UI). */
    public static final String CONTINUE_TEXT = "To go on, type /aisdlc:merge in Copilot CLI, or press Run on the "
            + "feature's stage page in the web UI: an agent settles the files and asks you what it cannot decide, then the "
            + "full build runs and the branch is pushed.";

    /** The {@code phase} of a paused rebase of the plan branch ({@link #sync} while the plan PR is open, or quick mode). */
    public static final String PLAN_ID = "plan";

    /** {@code paused} is null unless a rebase was left paused at a conflict. */
    public record Result(List<Moved> moved, List<PrService.RetargetNote> retargets, List<String> notes, String startBranch,
                         Paused paused) {
        public Result(List<Moved> moved, List<PrService.RetargetNote> retargets, List<String> notes, String startBranch) {
            this(moved, retargets, notes, startBranch, null);
        }
    }

    /**
     * What {@link #undo} did: the branch is back on {@code savedTip}; {@code undoneTip} is the rebased tip it left, if any,
     * kept under {@code undoneRef}; {@code stash} names the stash entry that keeps what was left in the tree, or is null.
     */
    public record Undone(String phase, String branch, String savedTip, String undoneTip, String undoneRef, String stash) {
        /** One paragraph for the developer: what is back where, and how to see what was kept. */
        public String text() {
            StringBuilder sb = new StringBuilder("Gave up the paused restack of " + branch + ": it is back on "
                    + shortSha(savedTip) + ", as before the restack, and nothing of it was pushed.");
            if (undoneRef != null) {
                sb.append(" The rebased work is kept: to look at it, run `git log ").append(undoneRef)
                        .append("`; to keep it on a branch, run `git branch <name> ").append(undoneRef).append("`.");
            }
            if (stash != null) {
                sb.append(" The changes left in the tree are in the stash (").append(stash)
                        .append("): `git stash list` shows them, `git stash pop` brings them back.");
            }
            return sb.toString();
        }
    }

    /** History event of a rebase left paused at a conflict. */
    public static final String PAUSED_EVENT = "conflict.paused";
    /** History event of a paused phase pushed and done. */
    public static final String DONE_EVENT = "conflict.done";
    /** History event of {@link #undo}. */
    public static final String UNDONE_EVENT = "conflict.undone";

    /** The ref that keeps a paused branch's tip from before its rebase. */
    public static String savedRef(String feature, int n) {
        return "refs/aisdlc/conflicts/" + feature + "/" + n;
    }

    /** Thrown inside a run when a rebase was left paused; the run returns it as its result. */
    private static final class PausedAt extends RuntimeException {
        private final transient Paused paused;

        PausedAt(Paused paused) {
            super(null, null, false, false);
            this.paused = paused;
        }
    }

    private final StateStore store;
    private final GitCli cli;
    private final Git git;
    private final GitRemote remote;
    private boolean pause;
    /** The run's starting branch, for the {@code conflict} a pause records. */
    private String runStart;

    public Restack(StateStore store, GitCli cli, Git git, GitRemote remote) {
        this.store = store;
        this.cli = cli;
        this.git = git;
        this.remote = remote;
    }

    /** {@code conflicts.help} (DD-33): anything but {@code off} (or a YAML false) is on. */
    public static boolean helpOn(String value) {
        String v = value == null ? "" : value.strip().toLowerCase(java.util.Locale.ROOT);
        return !(v.equals("off") || v.equals("false") || v.equals("no"));
    }

    /** With {@code true}, a conflict leaves the rebase paused for the engine to settle (DD-33); else it is undone. */
    public Restack pauseOnConflict(boolean on) {
        this.pause = on;
        return this;
    }

    /** {@code restack}: the phases above the lowest one follow the branch below them. */
    public Result restack(String feature) {
        return run(feature, null, FeatureState.Conflict.OP_RESTACK, null);
    }

    /**
     * {@code sync} (DD-33, design section 16.2): the lowest open phase is rebased onto the latest {@code base} (fetched
     * first), and the phases above follow. A retarget is prepared only when a PR's target changes.
     */
    public Result sync(String feature, String base) {
        if (base == null || base.isBlank()) {
            throw AisdlcException.usage("sync needs the base branch (branches.base)");
        }
        return run(feature, base, FeatureState.Conflict.OP_SYNC, null);
    }

    /**
     * {@code restack --onto <target>}: after the PR below merged (squash merges included), the lowest open phase is rebased
     * from its recorded base onto {@code target}, then the phases above follow it. The PR of that phase gets a prepared retarget.
     */
    public Result restackOnto(String feature, String target) {
        if (target == null || target.isBlank()) {
            throw AisdlcException.usage("restack --onto needs a branch");
        }
        return run(feature, target, FeatureState.Conflict.OP_ONTO, null);
    }

    /**
     * @param op         the conflict's {@code op} if a rebase pauses
     * @param startAfter the branch to check out at the end; null for the branch checked out now
     */
    private Result run(String feature, String onto, String op, String startAfter) {
        FeatureState state = store.read(feature);
        if (state.conflict != null) {
            throw AisdlcException.refused("a " + (FeatureState.Conflict.OP_SYNC.equals(state.conflict.op) ? "sync" : "restack")
                    + " of " + state.conflict.branch + " is paused at a conflict. Finish it first: type /aisdlc:merge in "
                    + "Copilot CLI, or press Run on the feature's stage page in the web UI. Or give up with `aisdlc conflict "
                    + "undo`");
        }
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
        String start = startAfter != null ? startAfter : git.currentBranch();
        runStart = start;
        List<Moved> moved = new ArrayList<>();
        List<PrService.RetargetNote> retargets = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Paused paused = null;
        try {
            int from = 0;
            if (onto != null) {
                from = FeatureState.Conflict.OP_SYNC.equals(op) && planIsOpen(state)
                        ? syncPlan(feature, state, onto, moved, notes, op)
                        : ontoLowestOpen(feature, state, phases, onto, moved, retargets, notes, op);
            }
            String plan = state.branches.get("plan");
            for (int i = from; i < phases.size(); i++) {
                FeatureState.Phase ph = phases.get(i);
                // P1 follows the plan branch while it sits on it; each later phase follows the phase below
                String belowBranch = i == 0 ? plan : phases.get(i - 1).branch;
                String belowName = i == 0 ? "The plan branch" : "Phase " + phases.get(i - 1).id;
                // The phase above a retargeted one sits on a phase branch; one already moved onto the base branch has no base to follow.
                if (belowBranch == null || !belowBranch.equals(ph.base) || isMerged(state, ph)) {
                    continue;
                }
                Optional<String> tip = cli.branchTip(belowBranch);
                if (tip.isEmpty()) {
                    notes.add(belowName + " has no local branch " + belowBranch + "; " + ph.id + " was not restacked.");
                    continue;
                }
                if (ph.baseCommit == null || ph.baseCommit.isBlank()) {
                    notes.add("Phase " + ph.id + " has no recorded base commit; rebase it by hand.");
                    continue;
                }
                if (tip.get().equals(ph.baseCommit)) {
                    continue;
                }
                moved.add(rebase(feature, ph, belowBranch, tip.get(), false, op));
            }
        } catch (PausedAt p) {
            paused = p.paused;
        } finally {
            if (paused == null) {
                restoreStart(start);
            }
        }
        if (moved.isEmpty() && paused == null) {
            notes.add("Nothing to restack: every phase is on the tip of the branch below it.");
        }
        return new Result(moved, retargets, notes, start, paused);
    }

    /** Handles the lowest open phase for {@code --onto}; returns the index of the first phase left for the normal pass. */
    private int ontoLowestOpen(String feature, FeatureState state, List<FeatureState.Phase> phases, String target,
            List<Moved> moved, List<PrService.RetargetNote> retargets, List<String> notes, String op) {
        int low = -1;
        for (int i = 0; i < phases.size(); i++) {
            if (!isMerged(state, phases.get(i))) {
                low = i;
                break;
            }
        }
        if (low < 0) {
            String what = FeatureState.Conflict.OP_SYNC.equals(op) ? "to bring " + target + " into" : "to restack onto " + target;
            throw AisdlcException.refused(phases.isEmpty()
                    ? "'" + feature + "' has no branch open " + what + ": no phase branch yet, and its plan branch is merged or missing"
                    : "every phase of '" + feature + "' is merged; there is nothing " + what);
        }
        FeatureState.Phase ph = phases.get(low);
        if (ph.baseCommit == null || ph.baseCommit.isBlank()) {
            throw AisdlcException.refused("phase " + ph.id + " has no recorded base commit; rebase it by hand: git rebase --onto "
                    + target + " <old base> " + ph.branch);
        }
        remote.fetch(target).ifPresent(msg -> notes.add("Could not fetch " + target + " from " + remote.remoteName()
                + " (" + msg + "); using what this clone has."));
        String newTip = resolveTarget(target);
        if (FeatureState.Conflict.OP_SYNC.equals(op) && newTip.equals(ph.baseCommit) && target.equals(ph.base)) {
            notes.add("Phase " + ph.id + " is on the latest " + target + " already.");
            return low + 1;
        }
        Moved m = rebase(feature, ph, target, newTip, true, op);
        moved.add(m);
        String at = store.clock().iso();
        store.update(feature, s -> PrService.prepareIn(s, ph.branch, target, at).ifPresent(retargets::add));
        return low + 1;
    }

    /**
     * True while the plan branch is the bottom of the stack (review W3): it exists here and its PR is not merged. Phase 1
     * sits on it then, and in quick mode it holds all the work.
     */
    private boolean planIsOpen(FeatureState state) {
        String plan = state.branches.get("plan");
        if (plan == null || cli.branchTip(plan).isEmpty()) {
            return false;
        }
        FeatureState.Pr pr = PrService.lastFor(state, plan);
        return pr == null || pr.merged == null;
    }

    /**
     * {@code sync} while the plan branch is open (review W3): the plan branch is rebased onto the latest {@code target}
     * first, from where it left the base, and the phases follow it from P1 on. Returns 0, the first phase for the pass.
     */
    private int syncPlan(String feature, FeatureState state, String target, List<Moved> moved, List<String> notes, String op) {
        String plan = state.branches.get("plan");
        remote.fetch(target).ifPresent(msg -> notes.add("Could not fetch " + target + " from " + remote.remoteName()
                + " (" + msg + "); using what this clone has."));
        String newTip = resolveTarget(target);
        String planTip = cli.branchTip(plan).orElseThrow();
        if (cli.isAncestor(newTip, planTip)) {
            notes.add("The plan branch " + plan + " is on the latest " + target + " already.");
            return 0;
        }
        String oldBase = cli.tryOut("merge-base", newTip, planTip).orElseThrow(() -> AisdlcException.refused("the plan branch "
                + plan + " shares no history with " + target + "; aisdlc cannot bring it in"));
        FeatureState.Phase p = new FeatureState.Phase();
        p.id = PLAN_ID;
        p.branch = plan;
        p.base = target;
        p.baseCommit = oldBase;
        moved.add(rebase(feature, p, target, newTip, false, op));
        return 0;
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

    private Moved rebase(String feature, FeatureState.Phase ph, String ontoName, String newTip, boolean retargetBase, String op) {
        String branch = ph.branch;
        String oldBase = ph.baseCommit;
        String expectedRemote = cli.trackingTip(remote.remoteName(), branch).orElse(null);
        refuseWhenTheRemoteIsAhead(branch, expectedRemote);
        String savedTip = cli.branchTip(branch).orElse(null);
        var r = cli.run("rebase", "--onto", newTip, oldBase, branch);
        if (!r.ok()) {
            List<String> files = conflictedFiles();
            if (pause && !files.isEmpty() && savedTip != null && rebaseInProgress(cli)) {
                throw new PausedAt(pauseAt(feature, ph, ontoName, newTip, retargetBase, op, savedTip, expectedRemote, files));
            }
            cli.run("rebase", "--abort");
            throw new RestackConflictException(branch, files, "restack of " + branch + " hit a conflict"
                    + (files.isEmpty() ? "" : " in " + String.join(", ", files))
                    + ". The rebase was aborted and nothing was pushed for this branch. Resolve it by hand: git switch " + branch
                    + "; git rebase --onto " + newTip + " " + oldBase + " (then record the new base and push)."
                    + (r.timedOut() ? " Git timed out." : ""));
        }
        store.update(feature, s -> {
            FeatureState.Phase p = s.phaseById(ph.id);
            if (p != null) { // the plan branch has no phase entry
                p.baseCommit = newTip;
                if (retargetBase) {
                    p.base = ontoName;
                }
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

    /** Records the paused rebase: the saved tip under {@link #savedRef}, and the state's {@code conflict}. */
    private Paused pauseAt(String feature, FeatureState.Phase ph, String ontoName, String newTip, boolean retargetBase,
            String op, String savedTip, String lease, List<String> files) {
        int n = nextNumber(store.read(feature), feature);
        String ref = savedRef(feature, n);
        var u = cli.run("update-ref", ref, savedTip);
        if (!u.ok()) {
            cli.run("rebase", "--abort");
            throw AisdlcException.internal("restack could not save " + ph.branch + "'s tip under " + ref + ": "
                    + GitCli.message(u) + ". The rebase was aborted.");
        }
        String stop = cli.tryOut("rev-parse", "--verify", "-q", "REBASE_HEAD").orElse(null);
        String at = store.clock().iso();
        String returnTo = runStart == null || "HEAD".equals(runStart) ? ph.branch : runStart;
        store.update(feature, s -> {
            FeatureState.Conflict c = new FeatureState.Conflict();
            c.n = n;
            c.op = op;
            c.phase = ph.id;
            c.branch = ph.branch;
            c.ontoName = ontoName;
            c.onto = newTip;
            c.oldBase = ph.baseCommit;
            c.savedTip = savedTip;
            c.lease = lease;
            c.retarget = retargetBase;
            c.returnTo = returnTo;
            c.status = FeatureState.Conflict.RESOLVING;
            c.stop = stop;
            c.files = new ArrayList<>(files);
            c.startedAt = at;
            s.conflict = c;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("n", n);
            d.put("op", op);
            d.put("phase", ph.id);
            d.put("branch", ph.branch);
            d.put("onto", ontoName);
            d.put("commit", stop);
            d.put("files", new ArrayList<>(files));
            s.record(store.clock(), PAUSED_EVENT, d);
        });
        return new Paused(n, ph.id, ph.branch, ontoName, List.copyOf(files));
    }

    /** One more than the conflicts paused so far in this feature (its saved refs stay unique). */
    private int nextNumber(FeatureState s, String feature) {
        int n = 0;
        for (FeatureState.HistoryEntry h : s.history) {
            if (PAUSED_EVENT.equals(h.event)) {
                n++;
            }
        }
        n++;
        while (cli.commitOf(savedRef(feature, n)).isPresent()) {
            n++;
        }
        return n;
    }

    /**
     * After the engine settled every stop of a paused rebase and its precheck was green (DD-33): pushes with the lease
     * when the branch was on the remote, then records the phase's new base (and its base branch and the PR's retarget
     * after {@code --onto} and {@code sync}), clears {@code conflict}, and lets the phases above follow. That pass may
     * pause again.
     *
     * <p>Before the push the remote branch is fetched (review W5): when someone pushed to it during the pause, it is
     * refused ({@link PushFailedException} with a stale lease) and nothing is recorded, so {@code conflict undo} finds
     * the state as the pause left it. Any other failed push leaves {@code conflict} as it is too, and calling this again
     * pushes again.
     */
    public Result finishPaused(String feature) {
        FeatureState s = store.read(feature);
        FeatureState.Conflict c = s.conflict;
        if (c == null) {
            throw AisdlcException.refused("no restack of '" + feature + "' is paused at a conflict");
        }
        if (rebaseInProgress(cli)) {
            throw AisdlcException.refused("the rebase of " + c.branch + " is still in progress; settle its conflicts first");
        }
        String tip = cli.branchTip(c.branch).orElseThrow(() -> AisdlcException.refused("the branch " + c.branch
                + " is gone; run `aisdlc conflict undo`"));
        if (!cli.isAncestor(c.onto, tip)) {
            throw AisdlcException.refused(c.branch + " is not on " + c.ontoName + " (" + shortSha(c.onto) + ") any more: the "
                    + "rebase was not finished. Run `aisdlc conflict undo`, then restack again.");
        }
        boolean pushed = false;
        if (c.lease != null) {
            remote.fetch(c.branch); // best effort: without it, the lease alone still refuses a moved remote
            String now = cli.trackingTip(remote.remoteName(), c.branch).orElse(null);
            if (now != null && !now.equals(c.lease)) {
                throw new PushFailedException("Someone pushed to " + c.branch + " while the restack was paused: "
                        + remote.remoteName() + "/" + c.branch + " is now " + shortSha(now) + ", not " + shortSha(c.lease)
                        + ". aisdlc did not overwrite it, and recorded nothing. Give up with `aisdlc conflict undo`, bring "
                        + "their commits into the branch (git switch " + c.branch + "; git pull --rebase), then restack or "
                        + "sync again.", true);
            }
            try {
                remote.pushForceWithLease(c.branch, c.lease);
            } catch (PushFailedException e) {
                throw new PushFailedException(e.getMessage() + "\n" + c.branch + " was rebased and checked here, but the "
                        + "remote was not updated, and nothing is recorded yet. " + (e.staleLease()
                        ? "Someone pushed to it during the pause. Give up with `aisdlc conflict undo`, bring their commits in, "
                        + "then restack or sync again."
                        : "When the cause is fixed, continue again: it pushes again. Or give up with `aisdlc conflict undo`."),
                        e.staleLease());
            }
            pushed = true;
        }
        boolean wasPushed = pushed;
        List<PrService.RetargetNote> retargets = new ArrayList<>();
        String at = store.clock().iso();
        store.update(feature, st -> {
            FeatureState.Phase p = st.phaseById(c.phase);
            if (p != null) {
                p.baseCommit = c.onto;
                if (c.retarget) {
                    p.base = c.ontoName;
                    PrService.prepareIn(st, c.branch, c.ontoName, at).ifPresent(retargets::add);
                }
            }
            st.record(store.clock(), "restack", Map.of("phase", c.phase, "branch", c.branch, "onto", c.onto));
            st.conflict = null;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("n", c.n);
            d.put("phase", c.phase);
            d.put("branch", c.branch);
            d.put("onto", c.ontoName);
            d.put("commit", tip);
            d.put("pushed", wasPushed);
            st.record(store.clock(), DONE_EVENT, d);
        });
        cli.run("update-ref", "-d", savedRef(feature, c.n));
        Moved first = new Moved(c.phase, c.branch, c.ontoName, c.oldBase, c.onto, pushed);
        Result rest = run(feature, null, FeatureState.Conflict.OP_RESTACK, c.returnTo);
        List<Moved> moved = new ArrayList<>();
        moved.add(first);
        moved.addAll(rest.moved());
        retargets.addAll(rest.retargets());
        List<String> notes = new ArrayList<>();
        for (String n : rest.notes()) {
            if (!n.startsWith("Nothing to restack")) {
                notes.add(n);
            }
        }
        return new Result(moved, retargets, notes, c.returnTo, rest.paused());
    }

    /**
     * {@code conflict undo} (DD-33): aborts the paused rebase, or, once it is complete and before its push, puts the
     * branch back on its saved tip (the rebased tip is kept under {@code <saved ref>-undone}). Then the starting branch is
     * checked out and {@code conflict} cleared. Phases moved earlier in the run keep their new base.
     */
    public Undone undo(String feature) {
        FeatureState s = store.read(feature);
        FeatureState.Conflict c = s.conflict;
        if (c == null) {
            throw AisdlcException.refused("no restack of '" + feature + "' is paused at a conflict");
        }
        String undoneTip = null;
        String undoneRef = null;
        String stash = null;
        if (rebaseInProgress(cli)) {
            var r = cli.run("rebase", "--abort");
            if (!r.ok()) {
                throw AisdlcException.refused("git could not abort the rebase of " + c.branch + ": " + GitCli.message(r)
                        + ". Run `git rebase --abort` by hand, then `aisdlc conflict undo` again.");
            }
            stash = stashLeftovers(c); // new files a resolver made stay after the abort
        } else {
            // the tree may hold a failed merge fix or a hand fix: giving up keeps it in the stash (review X3)
            stash = stashLeftovers(c);
            String tip = cli.branchTip(c.branch).orElse(null);
            if (tip != null && c.savedTip != null && !tip.equals(c.savedTip)) {
                undoneTip = tip;
                undoneRef = savedRef(feature, c.n) + "-undone";
                cli.run("update-ref", undoneRef, tip);
                var r = c.branch.equals(git.currentBranch())
                        ? cli.run("reset", "-q", "--hard", c.savedTip)
                        : cli.run("branch", "-f", c.branch, c.savedTip);
                if (!r.ok()) {
                    throw AisdlcException.internal("git could not put " + c.branch + " back on " + shortSha(c.savedTip) + ": "
                            + GitCli.message(r));
                }
            }
        }
        restoreStart(c.returnTo);
        String tipLeft = undoneTip;
        String refLeft = undoneRef;
        String stashLeft = stash;
        store.update(feature, st -> {
            st.conflict = null;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("n", c.n);
            d.put("phase", c.phase);
            d.put("branch", c.branch);
            d.put("savedTip", c.savedTip);
            if (tipLeft != null) {
                d.put("undoneTip", tipLeft);
                d.put("undoneRef", refLeft);
            }
            if (stashLeft != null) {
                d.put("stash", stashLeft);
            }
            st.record(store.clock(), UNDONE_EVENT, d);
        });
        cli.run("update-ref", "-d", savedRef(feature, c.n));
        return new Undone(c.phase, c.branch, c.savedTip, tipLeft, refLeft, stashLeft);
    }

    /** Stashes what is left in the tree, new files too, under a message that names the conflict; null when it was clean. */
    private String stashLeftovers(FeatureState.Conflict c) {
        if (git.statusPorcelain().isEmpty()) {
            return null;
        }
        String message = "aisdlc: left by the paused restack of " + c.branch + " (conflict " + c.n + ")";
        var r = cli.run("stash", "push", "--include-untracked", "-q", "-m", message);
        if (!r.ok()) {
            throw AisdlcException.refused("conflict undo could not stash the changes left in the tree: " + GitCli.message(r)
                    + ". Commit or stash them yourself, then run `aisdlc conflict undo` again.");
        }
        return message;
    }

    /** True while git has a rebase in progress in this clone. */
    public static boolean rebaseInProgress(GitCli cli) {
        for (String d : List.of("rebase-merge", "rebase-apply")) {
            Optional<String> p = cli.tryOut("rev-parse", "--git-path", d);
            if (p.isPresent()) {
                Path path = Path.of(p.get());
                if (!path.isAbsolute()) {
                    path = cli.root().resolve(path);
                }
                if (Files.isDirectory(path)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(10, sha.length()));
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
        return conflictedFiles(cli);
    }

    /** The files git holds as unmerged now (the conflicted files of a paused rebase). */
    public static List<String> conflictedFiles(GitCli cli) {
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
