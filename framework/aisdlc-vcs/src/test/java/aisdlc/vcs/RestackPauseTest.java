package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import java.nio.file.Files;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** DD-33: a conflict pauses the rebase, a settled pause finishes and pushes, and an undo gives it up. */
class RestackPauseTest {

    @TempDir
    java.nio.file.Path tmp;

    Fixture f;
    Restack restack;

    @BeforeEach
    void setUp() throws Exception {
        f = Fixture.of(tmp, 3);
        restack = new Restack(f.store, f.cli, f.git, f.remote).pauseOnConflict(true);
        // P2 changes a line that P1 wrote; then P1 is fixed on that same line.
        f.git.checkout(f.branch(2));
        f.commit("src/p1.txt", "p2 version\n", "P2: edits a P1 file");
        f.remote.push(f.branch(2));
        f.git.checkout(f.branch(1));
        f.commit("src/p1.txt", "p1 fixed\n", "P1: fix");
        f.remote.push(f.branch(1));
        f.git.checkout(f.branch(1));
    }

    @Test
    void aConflictPausesTheRebaseAndRecordsIt() {
        String p2Before = f.tip(f.branch(2));
        String remoteP2 = f.remoteTip(f.branch(2));

        Restack.Result r = restack.restack(Fixture.FEATURE);

        assertThat(r.paused()).isNotNull();
        assertThat(r.paused().phase()).isEqualTo("P2");
        assertThat(r.paused().files()).containsExactly("src/p1.txt");
        assertThat(r.paused().text()).contains("/aisdlc:merge").contains("Run").contains("aisdlc conflict undo").contains("conflicts.help: off");
        assertThat(Restack.rebaseInProgress(f.cli)).isTrue();
        FeatureState.Conflict c = f.state().conflict;
        assertThat(c).isNotNull();
        assertThat(c.status).isEqualTo(FeatureState.Conflict.RESOLVING);
        assertThat(c.branch).isEqualTo(f.branch(2));
        assertThat(c.ontoName).isEqualTo(f.branch(1));
        assertThat(c.savedTip).isEqualTo(p2Before);
        assertThat(c.lease).isEqualTo(remoteP2);
        assertThat(c.returnTo).isEqualTo(f.branch(1));
        assertThat(f.cli.commitOf(Restack.savedRef(Fixture.FEATURE, c.n))).contains(p2Before);
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(remoteP2);
        assertThat(f.state().history).anyMatch(h -> Restack.PAUSED_EVENT.equals(h.event));

        // A second restack is refused while one is paused.
        assertThatThrownBy(() -> restack.restack(Fixture.FEATURE)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("paused at a conflict");
    }

    @Test
    void aSettledPauseFinishesPushesAndTheRestFollow() throws Exception {
        restack.restack(Fixture.FEATURE);
        // Settle by hand, as the engine does: no markers, staged, continued.
        Files.writeString(f.root.resolve("src/p1.txt"), "p1 fixed, then p2's version\n");
        assertThat(f.cli.succeeds("add", "src/p1.txt")).isTrue();
        assertThat(f.cli.succeeds("rebase", "--continue")).isTrue();
        assertThat(Restack.rebaseInProgress(f.cli)).isFalse();

        Restack.Result r = restack.finishPaused(Fixture.FEATURE);

        assertThat(r.paused()).isNull();
        assertThat(r.moved()).extracting(Restack.Moved::phase).containsExactly("P2", "P3");
        assertThat(r.moved()).allMatch(Restack.Moved::pushed);
        String p1 = f.tip(f.branch(1));
        String p2 = f.tip(f.branch(2));
        assertThat(f.cli.isAncestor(p1, p2)).isTrue();
        assertThat(f.cli.isAncestor(p2, f.tip(f.branch(3)))).isTrue();
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(p2);
        FeatureState s = f.state();
        assertThat(s.conflict).isNull();
        assertThat(s.phaseById("P2").baseCommit).isEqualTo(p1);
        assertThat(s.history).anyMatch(h -> Restack.DONE_EVENT.equals(h.event));
        assertThat(f.git.currentBranch()).isEqualTo(f.branch(1));
    }

    @Test
    void undoAbortsThePausedRebaseAndPushesNothing() {
        String p2Before = f.tip(f.branch(2));
        String remoteP2 = f.remoteTip(f.branch(2));
        restack.restack(Fixture.FEATURE);

        Restack.Undone u = restack.undo(Fixture.FEATURE);

        assertThat(u.branch()).isEqualTo(f.branch(2));
        assertThat(Restack.rebaseInProgress(f.cli)).isFalse();
        assertThat(f.tip(f.branch(2))).isEqualTo(p2Before);
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(remoteP2);
        assertThat(f.state().conflict).isNull();
        assertThat(f.state().history).anyMatch(h -> Restack.UNDONE_EVENT.equals(h.event));
        assertThat(f.git.currentBranch()).isEqualTo(f.branch(1));
        assertThat(f.git.statusPorcelain()).isEmpty();
    }

    @Test
    void undoAfterACompleteRebasePutsTheBranchBack() throws Exception {
        String p2Before = f.tip(f.branch(2));
        restack.restack(Fixture.FEATURE);
        Files.writeString(f.root.resolve("src/p1.txt"), "settled\n");
        f.cli.succeeds("add", "src/p1.txt");
        f.cli.succeeds("rebase", "--continue");
        String rebased = f.tip(f.branch(2));

        Restack.Undone u = restack.undo(Fixture.FEATURE);

        assertThat(f.tip(f.branch(2))).isEqualTo(p2Before);
        assertThat(u.undoneTip()).isEqualTo(rebased);
        assertThat(f.cli.commitOf(u.undoneRef())).contains(rebased);
        assertThat(f.state().conflict).isNull();
    }

    @Test
    void aRemoteThatMovedDuringThePauseIsRefusedAndNothingIsRecorded() throws Exception {
        // review W5: someone pushes to P2 while its restack is paused; the finish must not record the new base
        String p2Before = f.tip(f.branch(2));
        restack.restack(Fixture.FEATURE);
        String baseBefore = f.state().phaseById("P2").baseCommit;
        Files.writeString(f.root.resolve("src/p1.txt"), "settled\n");
        f.cli.succeeds("add", "src/p1.txt");
        f.cli.succeeds("rebase", "--continue");
        var other = f.otherClone("other", f.branch(2));
        Files.writeString(other.root().resolve("theirs.txt"), "theirs\n");
        other.add("theirs.txt");
        String theirs = other.commit("P2: a colleague's change during the pause");
        other.run("push", "-q", "origin", f.branch(2));

        assertThatThrownBy(() -> restack.finishPaused(Fixture.FEATURE))
                .isInstanceOfSatisfying(PushFailedException.class, e -> {
                    assertThat(e.staleLease()).isTrue();
                    assertThat(e.getMessage()).contains("Someone pushed to " + f.branch(2)).contains("conflict undo");
                });
        FeatureState s = f.state();
        assertThat(s.conflict).as("the pause stays, as it was").isNotNull();
        assertThat(s.phaseById("P2").baseCommit).as("nothing recorded").isEqualTo(baseBefore);
        assertThat(f.remoteTip(f.branch(2))).isEqualTo(theirs);

        // the undo finds the state as the pause left it
        restack.undo(Fixture.FEATURE);
        assertThat(f.tip(f.branch(2))).isEqualTo(p2Before);
        assertThat(f.state().phaseById("P2").baseCommit).isEqualTo(baseBefore);
        assertThat(f.state().conflict).isNull();
    }

    @Test
    void undoKeepsWhatIsLeftInTheTreeInTheStash() throws Exception {
        // review X3: a failed merge fix, or a hand fix in progress, no longer blocks giving up
        restack.restack(Fixture.FEATURE);
        Files.writeString(f.root.resolve("src/p1.txt"), "settled\n");
        f.cli.succeeds("add", "src/p1.txt");
        f.cli.succeeds("rebase", "--continue");
        Files.writeString(f.root.resolve("src/half-fix.txt"), "a fix that is not done\n");

        Restack.Undone u = restack.undo(Fixture.FEATURE);

        assertThat(u.stash()).contains("left by the paused restack of " + f.branch(2));
        assertThat(u.text()).contains("git stash pop").contains("git branch <name> " + u.undoneRef());
        assertThat(f.git.statusPorcelain()).isEmpty();
        assertThat(f.cli.out("stash", "list")).contains("left by the paused restack");
        assertThat(f.state().history).anyMatch(h -> Restack.UNDONE_EVENT.equals(h.event) && h.detail.get("stash") != null);
    }

    @Test
    void withoutThePauseAConflictIsUndoneAsBefore() {
        Restack plain = new Restack(f.store, f.cli, f.git, f.remote);
        assertThatThrownBy(() -> plain.restack(Fixture.FEATURE)).isInstanceOf(RestackConflictException.class);
        assertThat(f.state().conflict).isNull();
        assertThat(Restack.rebaseInProgress(f.cli)).isFalse();
    }

    @Test
    void helpIsOnUnlessItIsOff() {
        assertThat(Restack.helpOn("on")).isTrue();
        assertThat(Restack.helpOn(null)).isTrue();
        assertThat(Restack.helpOn("off")).isFalse();
        assertThat(Restack.helpOn("false")).isFalse();
    }
}
