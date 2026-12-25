package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RestackTest {

    @TempDir
    Path tmp;

    Fixture f;
    Restack restack;

    @BeforeEach
    void setUp() throws Exception {
        f = Fixture.of(tmp, 3);
        restack = new Restack(f.store, f.cli, f.git, f.remote);
    }

    private void fixOnP1(String file, String text) {
        f.git.checkout(f.branch(1));
        f.commit(file, text, "P1: fix from PR review");
        f.remote.push(f.branch(1));
    }

    @Test
    void aFixOnP1MovesP2AndP3WithLease() {
        String oldP2 = f.tip(f.branch(2));
        String oldP3 = f.tip(f.branch(3));
        fixOnP1("src/fix.txt", "fix\n");
        String p1Tip = f.tip(f.branch(1));
        f.git.checkout(f.branch(3));

        Restack.Result result = restack.restack(Fixture.FEATURE);

        assertThat(result.moved()).extracting(Restack.Moved::phase).containsExactly("P2", "P3");
        assertThat(result.moved()).allMatch(Restack.Moved::pushed);
        String p2 = f.tip(f.branch(2));
        String p3 = f.tip(f.branch(3));
        assertThat(p2).isNotEqualTo(oldP2);
        assertThat(p3).isNotEqualTo(oldP3);
        // The stack is a chain again: p1 -> p2 -> p3.
        assertThat(f.cli.isAncestor(p1Tip, p2)).isTrue();
        assertThat(f.cli.isAncestor(p2, p3)).isTrue();
        // The remote has the rebased branches.
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(p2);
        assertThat(f.remoteTip(f.branch(3))).isEqualTo(p3);
        // The new bases are recorded.
        FeatureState s = f.state();
        assertThat(s.phaseById("P2").baseCommit).isEqualTo(p1Tip);
        assertThat(s.phaseById("P3").baseCommit).isEqualTo(p2);
        assertThat(s.phaseById("P1").baseCommit).isEqualTo(f.tip(Fixture.PLAN));
        // The starting branch is checked out again, with the tree intact.
        assertThat(f.git.currentBranch()).isEqualTo(f.branch(3));
        assertThat(f.git.statusPorcelain()).isEmpty();
        assertThat(f.cli.out("ls-tree", "-r", "--name-only", f.branch(3))).contains("src/fix.txt", "src/p2.txt", "src/p3.txt");

        // A second run has nothing to do.
        Restack.Result again = restack.restack(Fixture.FEATURE);
        assertThat(again.moved()).isEmpty();
        assertThat(again.notes()).anyMatch(n -> n.contains("Nothing to restack"));
    }

    @Test
    void aStaleLeaseIsRefusedAndNothingIsOverwritten() throws Exception {
        // Someone else pushes to p2 after this clone last saw it.
        var other = f.otherClone("other", f.branch(2));
        Files.writeString(other.root().resolve("theirs.txt"), "theirs\n");
        other.add("theirs.txt");
        String theirs = other.commit("P2: a colleague's change");
        other.run("push", "-q", "origin", f.branch(2));
        fixOnP1("src/fix.txt", "fix\n");

        assertThatThrownBy(() -> restack.restack(Fixture.FEATURE))
                .isInstanceOfSatisfying(PushFailedException.class, e -> {
                    assertThat(e.staleLease()).isTrue();
                    assertThat(e.getMessage()).contains(f.branch(2)).contains("rebased here");
                });
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(theirs);
        // p3 was not touched, and the starting branch is back.
        assertThat(f.remoteTip(f.branch(3))).isEqualTo(f.tip(f.branch(3)));
        assertThat(f.git.currentBranch()).isEqualTo(f.branch(1));
    }

    @Test
    void aFetchedCommitOnTheRemoteBranchIsNeverOverwritten() throws Exception {
        // Review finding A9: a reviewer applies a suggestion on p2's PR, and this clone fetches it (an editor's auto-fetch,
        // or pr status). The lease then matches the remote, so only an ancestor check keeps the reviewer's commit.
        var other = f.otherClone("other", f.branch(2));
        Files.writeString(other.root().resolve("reviewer-fix.txt"), "applied suggestion\n");
        other.add("reviewer-fix.txt");
        String theirs = other.commit("P2: reviewer's applied suggestion");
        other.run("push", "-q", "origin", f.branch(2));
        assertThat(f.remote.fetch(f.branch(2))).isEmpty();
        String localP2 = f.tip(f.branch(2));
        String p2Base = f.state().phaseById("P2").baseCommit;
        fixOnP1("src/fix.txt", "fix\n");

        assertThatThrownBy(() -> restack.restack(Fixture.FEATURE)).isInstanceOfSatisfying(AisdlcException.class, e -> {
            assertThat(e.exitCode()).isEqualTo(3);
            assertThat(e.getMessage()).contains(f.branch(2)).contains(theirs.substring(0, 7))
                    .contains("reviewer's applied suggestion").contains("origin/" + f.branch(2));
        });
        // nothing moved: the remote keeps the reviewer's commit, the local branch and its recorded base are as they were
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(theirs);
        assertThat(f.tip(f.branch(2))).isEqualTo(localP2);
        assertThat(f.state().phaseById("P2").baseCommit).isEqualTo(p2Base);
        assertThat(f.git.currentBranch()).isEqualTo(f.branch(1));

        // once the developer brings the commit in, restack moves p2 with it
        f.git.checkout(f.branch(2));
        f.git.run("merge", "-q", "--ff-only", "origin/" + f.branch(2));
        f.git.checkout(f.branch(1));
        Restack.Result r = restack.restack(Fixture.FEATURE);
        assertThat(r.moved()).extracting(Restack.Moved::phase).containsExactly("P2", "P3");
        assertThat(f.cli.out("ls-tree", "-r", "--name-only", f.remoteTip(f.branch(2)))).contains("reviewer-fix.txt", "src/fix.txt");
    }

    @Test
    void aBranchThatWasNeverPushedIsOnlyRebased() throws Exception {
        f.git.checkout(f.branch(3));
        new aisdlc.core.Git(f.bare).run("branch", "-D", f.branch(3));
        f.git.run("update-ref", "-d", "refs/remotes/origin/" + f.branch(3));
        fixOnP1("src/fix.txt", "fix\n");
        Restack.Result r = restack.restack(Fixture.FEATURE);
        assertThat(r.moved()).extracting(Restack.Moved::pushed).containsExactly(true, false);
        assertThat(f.remoteHas(f.branch(3))).isFalse();
    }

    @Test
    void ontoMainAfterASquashMergeMovesTheLowestOpenPhaseAndTheOnesAbove() throws Exception {
        FeatureState.Pr plan = f.pr("plan", null, Fixture.PLAN, "main", 100);
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        f.pr("phase", "P2", f.branch(2), f.branch(1), 102);
        f.pr("phase", "P3", f.branch(3), f.branch(2), 103);
        // The plan PR and the P1 PR are squash-merged into main, as one commit on the host.
        f.git.checkout("main");
        f.git.run("merge", "--squash", "-q", f.branch(1));
        f.git.commit("Merged PR 101: First phase (squashed)");
        f.git.run("push", "-q", "origin", "main");
        var prs = new PrService(f.store, AdoStub.forFeature(f.root, ProcessRunner.system(), Config.load(f.root), Fixture.FEATURE), f.git);
        prs.merged(Fixture.FEATURE, 100, "as-is");
        prs.merged(Fixture.FEATURE, 101, "as-is");
        f.git.checkout(f.branch(3));
        String mainTip = f.tip("main");

        Restack.Result result = restack.restackOnto(Fixture.FEATURE, "main");

        assertThat(result.moved()).extracting(Restack.Moved::phase).containsExactly("P2", "P3");
        assertThat(result.moved().get(0).onto()).isEqualTo("main");
        String p2 = f.tip(f.branch(2));
        String p3 = f.tip(f.branch(3));
        assertThat(f.cli.isAncestor(mainTip, p2)).isTrue();
        assertThat(f.cli.isAncestor(p2, p3)).isTrue();
        // P2 now holds only its own commit on top of main; the P1 commit is not repeated.
        assertThat(f.cli.out("rev-list", "--count", mainTip + ".." + p2)).isEqualTo("1");
        assertThat(f.cli.out("rev-list", "--count", p2 + ".." + p3)).isEqualTo("1");
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(p2);
        assertThat(f.remoteTip(f.branch(3))).isEqualTo(p3);
        FeatureState s = f.state();
        assertThat(s.phaseById("P2").base).isEqualTo("main");
        assertThat(s.phaseById("P2").baseCommit).isEqualTo(mainTip);
        assertThat(s.phaseById("P3").base).isEqualTo(f.branch(2));
        assertThat(s.phaseById("P3").baseCommit).isEqualTo(p2);
        // The PR to retarget is named, and the retarget is prepared.
        assertThat(result.retargets()).hasSize(1);
        assertThat(result.retargets().get(0).text()).contains("PR 102").contains("main");
        FeatureState.Pr p2Pr = s.prs.get(2);
        assertThat(p2Pr.retargets).hasSize(1);
        assertThat(p2Pr.retargets.get(0).target).isEqualTo("main");
        assertThat(p2Pr.retargets.get(0).recordedAt).isNull();
        assertThat(f.git.currentBranch()).isEqualTo(f.branch(3));
        assertThat(plan.number).isEqualTo(100);

        // After the retarget is recorded, a plain restack has nothing left to do.
        prs.record(Fixture.FEATURE, 102, f.branch(2), true);
        assertThat(restack.restack(Fixture.FEATURE).moved()).isEmpty();
    }

    @Test
    void ontoUsesTheFetchedRemoteBranchWhenTheLocalOneIsBehind() throws Exception {
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        var other = f.otherClone("other", "main");
        Files.writeString(other.root().resolve("base.txt"), "b\n");
        other.add("base.txt");
        String newMain = other.commit("Merged PR 101: First phase");
        other.run("push", "-q", "origin", "main");
        new PrService(f.store, AdoStub.forFeature(f.root, ProcessRunner.system(), Config.load(f.root), Fixture.FEATURE), f.git)
                .merged(Fixture.FEATURE, 101, null);
        Restack.Result r = restack.restackOnto(Fixture.FEATURE, "main");
        assertThat(r.moved().get(0).newBase()).isEqualTo(newMain);
        assertThat(f.cli.isAncestor(newMain, f.tip(f.branch(2)))).isTrue();
    }

    @Test
    void syncBeforeThePlanMergesMovesThePlanBranchAndThePhasesFollowIt() throws Exception {
        // review W3: P1 sits on the plan branch, whose PR is open; main moves on
        var other = f.otherClone("other", "main");
        Files.writeString(other.root().resolve("base.txt"), "someone else's work\n");
        other.add("base.txt");
        String newMain = other.commit("Someone else's work");
        other.run("push", "-q", "origin", "main");
        f.git.checkout(f.branch(3));

        Restack.Result r = restack.sync(Fixture.FEATURE, "main");

        assertThat(r.moved()).extracting(Restack.Moved::phase).containsExactly(Restack.PLAN_ID, "P1", "P2", "P3");
        String plan = f.tip(Fixture.PLAN);
        String p1 = f.tip(f.branch(1));
        assertThat(f.cli.isAncestor(newMain, plan)).isTrue();
        assertThat(f.cli.isAncestor(plan, p1)).as("P1 keeps the plan's commits").isTrue();
        assertThat(f.cli.out("ls-tree", "-r", "--name-only", f.branch(3)))
                .contains("docs/aisdlc/order-status/plan.md", "base.txt", "src/p1.txt", "src/p2.txt", "src/p3.txt");
        assertThat(f.remoteTip(Fixture.PLAN)).isEqualTo(plan);
        assertThat(f.remoteTip(f.branch(1))).isEqualTo(p1);
        FeatureState s = f.state();
        assertThat(s.phaseById("P1").base).as("P1 still follows the plan").isEqualTo(Fixture.PLAN);
        assertThat(s.phaseById("P1").baseCommit).isEqualTo(plan);
        assertThat(r.retargets()).as("no PR changes its target").isEmpty();
        assertThat(f.git.currentBranch()).isEqualTo(f.branch(3));

        // a second sync has nothing to do
        Restack.Result again = restack.sync(Fixture.FEATURE, "main");
        assertThat(again.moved()).isEmpty();
        assertThat(again.notes()).anyMatch(n -> n.contains("on the latest main already"));
    }

    @Test
    void syncInQuickModeMovesThePlanBranchThatHoldsTheWork() throws Exception {
        java.nio.file.Path dir = tmp.resolve("quick");
        Files.createDirectories(dir);
        Fixture q = Fixture.of(dir, 0);
        q.commit("src/Quick.java", "class Quick {}\n", "quick change");
        q.remote.push(Fixture.PLAN);
        var other = q.otherClone("other", "main");
        Files.writeString(other.root().resolve("base.txt"), "b\n");
        other.add("base.txt");
        String newMain = other.commit("Someone else's work");
        other.run("push", "-q", "origin", "main");

        Restack.Result r = new Restack(q.store, q.cli, q.git, q.remote).sync(Fixture.FEATURE, "main");

        assertThat(r.moved()).extracting(Restack.Moved::phase).containsExactly(Restack.PLAN_ID);
        assertThat(q.cli.isAncestor(newMain, q.tip(Fixture.PLAN))).isTrue();
        assertThat(q.cli.out("ls-tree", "-r", "--name-only", Fixture.PLAN)).contains("src/Quick.java", "base.txt");
    }

    @Test
    void aConflictAbortsTheRebaseAndPushesNothing() throws Exception {
        // P2 changes a line that P1 wrote; then P1 is fixed on that same line.
        f.git.checkout(f.branch(2));
        f.commit("src/p1.txt", "p2 version\n", "P2: edits a P1 file");
        f.remote.push(f.branch(2));
        f.git.checkout(f.branch(1));
        f.commit("src/p1.txt", "p1 fixed\n", "P1: fix");
        f.remote.push(f.branch(1));
        String p2Before = f.tip(f.branch(2));
        String remoteP2 = f.remoteTip(f.branch(2));
        String remoteP3 = f.remoteTip(f.branch(3));
        f.git.checkout(f.branch(1));

        assertThatThrownBy(() -> restack.restack(Fixture.FEATURE))
                .isInstanceOfSatisfying(RestackConflictException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(3);
                    assertThat(e.branch()).isEqualTo(f.branch(2));
                    assertThat(e.files()).containsExactly("src/p1.txt");
                    assertThat(e.getMessage()).contains(f.branch(2)).contains("src/p1.txt").contains("by hand");
                });
        assertThat(f.tip(f.branch(2))).isEqualTo(p2Before);
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(remoteP2);
        assertThat(f.remoteTip(f.branch(3))).isEqualTo(remoteP3);
        assertThat(f.git.currentBranch()).isEqualTo(f.branch(1));
        assertThat(f.git.statusPorcelain()).isEmpty();
        assertThat(Files.exists(f.root.resolve(".git/rebase-merge"))).isFalse();
        assertThat(Files.exists(f.root.resolve(".git/rebase-apply"))).isFalse();
        assertThat(f.state().phaseById("P2").baseCommit).isNotEqualTo(f.tip(f.branch(1)));
    }

    @Test
    void aDirtyTreeOrAnOpenStepIsRefused() throws Exception {
        f.file("src/loose.txt", "x\n");
        assertThatThrownBy(() -> restack.restack(Fixture.FEATURE)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("clean working tree").satisfies(e -> assertThat(((AisdlcException) e).exitCode()).isEqualTo(3));
        Files.delete(f.root.resolve("src/loose.txt"));
        f.store.update(Fixture.FEATURE, s -> {
            s.openStep = new FeatureState.OpenStep();
            s.openStep.id = "S-1";
        });
        assertThatThrownBy(() -> restack.restack(Fixture.FEATURE)).hasMessageContaining("agent step is open");
    }

    @Test
    void ontoWhenEveryPhaseIsMergedIsRefused() throws Exception {
        for (int i = 1; i <= 3; i++) {
            int n = i;
            f.pr("phase", "P" + n, f.branch(n), n == 1 ? Fixture.PLAN : f.branch(n - 1), 100 + n);
        }
        PrService prs = new PrService(f.store, AdoStub.forFeature(f.root, ProcessRunner.system(), Config.load(f.root), Fixture.FEATURE), f.git);
        for (int n = 101; n <= 103; n++) {
            prs.merged(Fixture.FEATURE, n, null);
        }
        assertThatThrownBy(() -> restack.restackOnto(Fixture.FEATURE, "main")).hasMessageContaining("every phase");
        assertThatThrownBy(() -> restack.restackOnto(Fixture.FEATURE, " ")).isInstanceOf(AisdlcException.class);
    }
}
