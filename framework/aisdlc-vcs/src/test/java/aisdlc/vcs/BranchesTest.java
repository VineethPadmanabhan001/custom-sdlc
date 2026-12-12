package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BranchesTest {

    @TempDir
    Path tmp;

    @Test
    void p1BranchesFromThePlanAndLaterPhasesFromTheOneBelow() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        String planTip = f.tip(Fixture.PLAN);
        FeatureState.Phase p1 = Branches.createPhaseBranch(f.git, f.store, "aisdlc", Fixture.FEATURE, 1, "First");
        assertThat(p1.id).isEqualTo("P1");
        assertThat(p1.branch).isEqualTo("aisdlc/order-status/p1");
        assertThat(p1.base).isEqualTo(Fixture.PLAN);
        assertThat(p1.baseCommit).isEqualTo(planTip);
        assertThat(p1.createdAt).isNotBlank();
        assertThat(f.git.currentBranch()).isEqualTo("aisdlc/order-status/p1");
        String p1Tip = f.commit("a.txt", "a\n", "P1: a");

        FeatureState.Phase p2 = Branches.createPhaseBranch(f.git, f.store, "aisdlc", Fixture.FEATURE, 2, "Second");
        assertThat(p2.base).isEqualTo("aisdlc/order-status/p1");
        assertThat(p2.baseCommit).isEqualTo(p1Tip);
        assertThat(f.state().phases).extracting(p -> p.id).containsExactly("P1", "P2");
    }

    @Test
    void anExistingBranchIsReusedAndKeepsItsRecordedBase() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        FeatureState.Phase first = Branches.createPhaseBranch(f.git, f.store, "aisdlc", Fixture.FEATURE, 1, "First");
        f.commit("a.txt", "a\n", "P1: a");
        f.git.checkout(Fixture.PLAN);
        FeatureState.Phase again = Branches.createPhaseBranch(f.git, f.store, "aisdlc", Fixture.FEATURE, 1, null);
        assertThat(again.baseCommit).isEqualTo(first.baseCommit);
        assertThat(again.title).isEqualTo("First");
        assertThat(f.git.currentBranch()).isEqualTo("aisdlc/order-status/p1");
        assertThat(f.state().phases).hasSize(1);
    }

    @Test
    void aPhaseNeedsTheBranchBelow() throws Exception {
        Fixture f = Fixture.of(tmp, 0);
        assertThatThrownBy(() -> Branches.createPhaseBranch(f.git, f.store, "aisdlc", Fixture.FEATURE, 2, "x"))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("does not exist");
        assertThatThrownBy(() -> Branches.createPhaseBranch(f.git, f.store, "aisdlc", Fixture.FEATURE, 0, "x"))
                .isInstanceOf(AisdlcException.class);
    }
}
