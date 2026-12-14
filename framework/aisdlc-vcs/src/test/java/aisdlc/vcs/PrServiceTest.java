package aisdlc.vcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrServiceTest {

    @TempDir
    Path tmp;

    Fixture f;
    PrService prs;
    AdoStub stub;

    @BeforeEach
    void setUp() throws Exception {
        f = Fixture.of(tmp, 3);
        stub = AdoStub.forFeature(f.root, ProcessRunner.system(), Config.load(f.root), Fixture.FEATURE);
        prs = new PrService(f.store, stub, f.git);
    }

    @Test
    void recordStoresTheNumberForTheStagesBranch() {
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, null);
        f.pr("phase", "P2", f.branch(2), f.branch(1), null);
        f.store.update(Fixture.FEATURE, s -> {
            s.stage = 10;
            s.phase = 2;
        });
        FeatureState.Pr pr = prs.record(Fixture.FEATURE, 102, null, false);
        assertThat(pr.branch).isEqualTo(f.branch(2));
        assertThat(pr.number).isEqualTo(102);
        assertThat(pr.recordedAt).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(f.state().prs.get(0).number).isNull();
        assertThat(f.state().prs.get(1).number).isEqualTo(102);

        prs.record(Fixture.FEATURE, 101, f.branch(1), false);
        assertThat(f.state().prs.get(0).number).isEqualTo(101);
    }

    @Test
    void recordInStage7UsesThePlanBranchAndOtherwiseTheCurrentBranch() {
        f.pr("plan", null, Fixture.PLAN, "main", null);
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, null);
        f.store.update(Fixture.FEATURE, s -> s.stage = 7);
        assertThat(prs.record(Fixture.FEATURE, 100, null, false).branch).isEqualTo(Fixture.PLAN);
        f.store.update(Fixture.FEATURE, s -> s.stage = 8);
        f.git.checkout(f.branch(1));
        assertThat(prs.record(Fixture.FEATURE, 101, null, false).branch).isEqualTo(f.branch(1));
    }

    @Test
    void recordRefusesWhenNoPrIsPreparedOrTheNumberIsBad() {
        assertThatThrownBy(() -> prs.record(Fixture.FEATURE, 5, f.branch(1), false))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("pr open");
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, null);
        assertThatThrownBy(() -> prs.record(Fixture.FEATURE, 0, f.branch(1), false)).isInstanceOf(AisdlcException.class);
    }

    @Test
    void retargetPreparesTheRecordAndRecordRetargetedCompletesIt() {
        f.pr("plan", null, Fixture.PLAN, "main", 100);
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        prs.merged(Fixture.FEATURE, 100, "as-is");

        List<PrService.RetargetNote> notes = prs.retarget(Fixture.FEATURE, null);
        assertThat(notes).hasSize(1);
        assertThat(notes.get(0).branch()).isEqualTo(f.branch(1));
        assertThat(notes.get(0).number()).isEqualTo(101);
        assertThat(notes.get(0).from()).isEqualTo(Fixture.PLAN);
        assertThat(notes.get(0).to()).isEqualTo("main");
        assertThat(notes.get(0).text()).contains("PR 101").contains("main").contains("pr record 101 --retargeted");
        FeatureState.Pr p1 = f.state().prs.get(1);
        assertThat(p1.target).isEqualTo(Fixture.PLAN);
        assertThat(p1.retargets).hasSize(1);
        assertThat(p1.retargets.get(0).target).isEqualTo("main");
        assertThat(p1.retargets.get(0).preparedAt).isNotBlank();
        assertThat(p1.retargets.get(0).recordedAt).isNull();

        // Preparing again does not add a second entry.
        prs.retarget(Fixture.FEATURE, f.branch(1));
        assertThat(f.state().prs.get(1).retargets).hasSize(1);

        // The status shows the pending retarget.
        assertThat(prs.status(Fixture.FEATURE).rows().get(1).pendingRetarget()).isEqualTo("main");

        assertThatThrownBy(() -> prs.record(Fixture.FEATURE, 999, f.branch(1), true)).hasMessageContaining("999");
        f.clock.advance(java.time.Duration.ofMinutes(5));
        prs.record(Fixture.FEATURE, 101, f.branch(1), true);
        p1 = f.state().prs.get(1);
        assertThat(p1.target).isEqualTo("main");
        assertThat(p1.retargets.get(0).recordedAt).isEqualTo("2026-12-13T10:05:00Z");
        assertThatThrownBy(() -> prs.record(Fixture.FEATURE, 101, f.branch(1), true)).hasMessageContaining("no retarget");
    }

    @Test
    void retargetWithNothingToDoIsRefusedForABranchAndEmptyOtherwise() {
        f.pr("plan", null, Fixture.PLAN, "main", 100);
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        assertThat(prs.retarget(Fixture.FEATURE, null)).isEmpty();
        assertThatThrownBy(() -> prs.retarget(Fixture.FEATURE, f.branch(1))).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("nothing to retarget");
    }

    @Test
    void retargetFollowsAChainOfMergedPrs() {
        f.pr("plan", null, Fixture.PLAN, "main", 100);
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        f.pr("phase", "P2", f.branch(2), f.branch(1), 102);
        prs.merged(Fixture.FEATURE, 100, null);
        prs.merged(Fixture.FEATURE, 101, null);
        List<PrService.RetargetNote> notes = prs.retarget(Fixture.FEATURE, null);
        assertThat(notes).hasSize(1);
        assertThat(notes.get(0).branch()).isEqualTo(f.branch(2));
        assertThat(notes.get(0).to()).isEqualTo("main");
    }

    @Test
    void mergedRecordsTheDeveloperAndTheOutcome() {
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        FeatureState.Pr pr = prs.merged(Fixture.FEATURE, 101, "minor");
        assertThat(pr.merged.by).isEqualTo("developer");
        assertThat(pr.merged.at).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(pr.outcome).isEqualTo("minor");
        assertThat(f.state().prs.get(0).merged).isNotNull();
        assertThat(f.state().history).anyMatch(h -> h.event.equals("pr-merged"));
    }

    @Test
    void mergedWithoutOutcomeAndAbandonedAndBadValues() {
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        f.pr("phase", "P2", f.branch(2), f.branch(1), 102);
        assertThat(prs.merged(Fixture.FEATURE, 101, null).outcome).isNull();
        FeatureState.Pr abandoned = prs.merged(Fixture.FEATURE, 102, "abandoned");
        assertThat(abandoned.outcome).isEqualTo("abandoned");
        assertThat(abandoned.merged).isNull();
        assertThatThrownBy(() -> prs.merged(Fixture.FEATURE, 101, "great")).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("as-is");
        assertThatThrownBy(() -> prs.merged(Fixture.FEATURE, 555, null)).isInstanceOf(AisdlcException.class);
    }

    @Test
    void statusFindsAMergeFromAMergedPrCommitAndKeepsTheDeveloperRecord() throws Exception {
        f.pr("plan", null, Fixture.PLAN, "main", 100);
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        var other = f.otherClone("other", "main");
        java.nio.file.Files.writeString(other.root().resolve("m.txt"), "m\n");
        other.add("m.txt");
        other.commit("Merged PR 100: Plan for order status");
        other.run("push", "-q", "origin", "main");

        PrService.StatusReport report = prs.status(Fixture.FEATURE);
        assertThat(report.rows()).hasSize(2);
        PrService.Row plan = report.rows().get(0);
        assertThat(plan.state()).isEqualTo("merged");
        assertThat(plan.mergeCommit()).isEqualTo(other.headCommit());
        assertThat(report.rows().get(1).state()).isEqualTo("open");
        assertThat(report.rows().get(1).target()).isEqualTo(Fixture.PLAN);
        assertThat(report.warnings()).isEmpty();
        FeatureState.Merged m = f.state().prs.get(0).merged;
        assertThat(m.by).isEqualTo("message");
        assertThat(m.commit).isEqualTo(other.headCommit());
        assertThat(m.at).isNotBlank();
    }

    @Test
    void statusWarnsWhenAPrWasCompletedIntoAPhaseBranch() throws Exception {
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        f.pr("phase", "P2", f.branch(2), f.branch(1), 102);
        // PR 102 targets phase branch p1; someone completed it there.
        var other = f.otherClone("other", f.branch(1));
        java.nio.file.Files.writeString(other.root().resolve("m.txt"), "m\n");
        other.add("m.txt");
        other.commit("Merged PR 102: Second phase");
        other.run("push", "-q", "origin", f.branch(1));

        PrService.StatusReport report = prs.status(Fixture.FEATURE);
        assertThat(report.rows().get(1).state()).isEqualTo("merged");
        assertThat(report.rows().get(1).completedIntoPhaseBranch()).isTrue();
        assertThat(report.warnings()).anyMatch(w -> w.contains("102") && w.contains("phase branch") && w.contains(f.branch(1)));
        assertThat(f.state().prs.get(1).completedIntoPhaseBranch).isTrue();
        assertThat(f.state().prs.get(0).completedIntoPhaseBranch).isFalse();
        // The warning stays on later runs.
        assertThat(prs.status(Fixture.FEATURE).warnings()).hasSize(1);
    }

    @Test
    void aPhaseOnePrCompletedIntoThePlanBranchIsFlagged() throws Exception {
        // Review finding A25: P1's PR targets the plan branch, which has no branch policy either.
        f.pr("plan", null, Fixture.PLAN, "main", 100);
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, 101);
        var other = f.otherClone("other", Fixture.PLAN);
        java.nio.file.Files.writeString(other.root().resolve("m.txt"), "m\n");
        other.add("m.txt");
        other.commit("Merged PR 101: First phase");
        other.run("push", "-q", "origin", Fixture.PLAN);

        PrService.StatusReport report = prs.status(Fixture.FEATURE);
        assertThat(report.rows().get(1).state()).isEqualTo("merged");
        assertThat(report.rows().get(1).completedIntoPhaseBranch()).isTrue();
        assertThat(report.warnings()).anyMatch(w -> w.contains("101") && w.contains(Fixture.PLAN) && w.contains("no branch policy"));
        // the plan PR, completed into main, is not flagged
        assertThat(f.state().prs.get(0).completedIntoPhaseBranch).isFalse();
    }

    @Test
    void anyMergeIntoABranchUnderTheFeaturesPrefixIsFlaggedButNotIntoMain() {
        f.pr("phase", "P2", f.branch(2), "aisdlc/order-status/scratch", 102);
        f.pr("phase", "P3", f.branch(3), "main", 103);
        f.pr("phase", "P1", f.branch(1), "aisdlc/other-feature/plan", 104);
        prs.merged(Fixture.FEATURE, 102, "as-is");
        prs.merged(Fixture.FEATURE, 103, "as-is");
        prs.merged(Fixture.FEATURE, 104, "as-is");
        assertThat(f.state().prs).extracting(p -> p.completedIntoPhaseBranch).containsExactly(true, false, false);
    }

    @Test
    void aDeveloperRecordedMergeIntoAPhaseBranchIsFlaggedToo() {
        f.pr("phase", "P2", f.branch(2), f.branch(1), 102);
        prs.merged(Fixture.FEATURE, 102, "as-is");
        assertThat(f.state().prs.get(0).completedIntoPhaseBranch).isTrue();
    }

    @Test
    void statusWithoutFetchLooksOnlyAtWhatIsFetched() throws Exception {
        f.pr("plan", null, Fixture.PLAN, "main", 100);
        var other = f.otherClone("other", "main");
        java.nio.file.Files.writeString(other.root().resolve("m.txt"), "m\n");
        other.add("m.txt");
        other.commit("Merged PR 100: Plan");
        other.run("push", "-q", "origin", "main");
        PrService noFetch = new PrService(f.store, stub.withoutFetch(), f.git);
        assertThat(noFetch.status(Fixture.FEATURE).rows().get(0).state()).isEqualTo("open");
        assertThat(prs.status(Fixture.FEATURE).rows().get(0).state()).isEqualTo("merged");
    }

    @Test
    void aPreparedPrWithoutANumberIsReported() {
        f.pr("phase", "P1", f.branch(1), Fixture.PLAN, null);
        PrService.StatusReport report = prs.status(Fixture.FEATURE);
        assertThat(report.rows().get(0).state()).isEqualTo("prepared");
        assertThat(report.warnings()).anyMatch(w -> w.contains("pr record"));
    }
}
