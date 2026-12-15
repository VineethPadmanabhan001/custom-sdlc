package aisdlc.ui.web.progress;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.plan.PlanDoc;
import aisdlc.runner.RunView;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** The progress data from fixture status data (9.9): phases, tasks, findings, red until, the fix, the run. */
class ProgressPageTest {

    private static FeatureState state() {
        FeatureState s = FeatureState.create("order-status", FeatureState.MODE_FULL,
                aisdlc.core.Clock.manual(Instant.parse("2026-12-13T10:00:00Z")));
        ProgressFixture.fill(s);
        return s;
    }

    private static ProgressPage page(RunView view) {
        return ProgressPage.of("0123456789ab", state(), PlanDoc.parse(ProgressFixture.planText()), null,
                phase -> "P1".equals(phase) ? ProgressFixture.findings() : null, 2, ProgressFixture.OPUS, view, null, null);
    }

    @Test
    void aPhaseShowsItsBranchPrReviewRoundsAndOpenFindingsBySeverity() {
        ProgressPage page = page(null);
        ProgressPage.PhaseRow p1 = page.phases().get(0);
        assertThat(p1.id()).isEqualTo("P1");
        assertThat(p1.title()).isEqualTo("Contract tests and the order lookup");
        assertThat(p1.branch()).isEqualTo("aisdlc/order-status/p1");
        assertThat(p1.prNumber()).isEqualTo("#7");
        assertThat(p1.prState()).isEqualTo("open");
        assertThat(p1.reviewRounds()).isEqualTo(1);
        assertThat(p1.openBlocking()).isEqualTo(1);
        assertThat(p1.openNonBlocking()).isEqualTo(2);
        assertThat(p1.current()).isTrue();
        assertThat(p1.canPrecheck()).isTrue();

        ProgressPage.PhaseRow p2 = page.phases().get(1);
        assertThat(p2.prNumber()).isNull();
        assertThat(p2.prState()).isEqualTo("not prepared yet");
        assertThat(p2.openBlocking() + p2.openNonBlocking()).isZero();
        assertThat(p2.current()).isFalse();
        assertThat(p2.canPrecheck()).isFalse();
        assertThat(p2.tasks()).extracting(ProgressPage.TaskRow::id).containsExactly("P2-T1");
        assertThat(p2.tasks().get(0).status()).isEqualTo("not started");
    }

    @Test
    void aTaskShowsTicksAttemptsWhoFinishedItEscalationAndItsLastResultWithThePrecheckId() {
        ProgressPage.PhaseRow p1 = page(null).phases().get(0);
        assertThat(p1.tasks()).extracting(ProgressPage.TaskRow::id).containsExactly("P1-T1", "P1-T2", "P1-review");

        ProgressPage.TaskRow t1 = p1.tasks().get(0);
        assertThat(t1.title()).isEqualTo("Status of a known order");
        assertThat(t1.ticked()).isTrue();
        assertThat(t1.status()).isEqualTo("done");
        assertThat(t1.attemptsText()).isEqualTo("1 of 4");
        assertThat(t1.finishedBy()).isEqualTo("aisdlc:builder");
        assertThat(t1.escalated()).isFalse();
        assertThat(t1.lastResult()).isEqualTo("green");
        assertThat(t1.lastPrecheck()).isEqualTo("PC-0001");
        assertThat(t1.canDoneByHand()).isFalse();

        ProgressPage.TaskRow t2 = p1.tasks().get(1);
        assertThat(t2.ticked()).isFalse();
        assertThat(t2.status()).isEqualTo("open");
        assertThat(t2.attemptsText()).isEqualTo("3 of 4");
        assertThat(t2.uncountedText()).isEqualTo("1 more did not count");
        assertThat(t1.uncountedText()).isNull();
        assertThat(t1.byText()).isEqualTo("by the builder agent");
        assertThat(t2.escalated()).isTrue();
        assertThat(t2.lastResult()).isEqualTo("infrastructure");
        assertThat(t2.lastPrecheck()).isEqualTo("PC-0005");
        assertThat(t2.canDoneByHand()).isTrue();

        ProgressPage.TaskRow review = p1.tasks().get(2);
        assertThat(review.title()).isNull();
        assertThat(review.titleText()).isEqualTo("Fixes after the code review");
        assertThat(review.kind()).isEqualTo("review-fix");
        assertThat(review.canDoneByHand()).as("only a task is done by hand").isFalse();
        assertThat(p1.tasksDone()).isEqualTo(1);
        assertThat(p1.tasksTotal()).as("a fix is no task of the plan").isEqualTo(2);
    }

    @Test
    void workOfNoPhaseIsListedApartAndTheMaximumFollowsTheConfiguredAttempts() {
        ProgressPage page = ProgressPage.of("0123456789ab", state(), null, "no plan", p -> null, 3, ProgressFixture.OPUS, null,
                null, null);
        assertThat(page.otherWork()).extracting(ProgressPage.TaskRow::id).containsExactly("X-stray");
        assertThat(page.planProblem()).isEqualTo("no plan");
        ProgressPage.TaskRow t2 = page.phases().get(0).tasks().get(1);
        assertThat(t2.id()).isEqualTo("P1-T2");
        assertThat(t2.title()).isNull();
        assertThat(t2.max()).isEqualTo(6);
    }

    @Test
    void redUntilAnOpenFixAndTheLastCheckAreShown() {
        ProgressPage page = page(null);
        assertThat(page.redUntil().task()).isEqualTo("P1-T2");
        assertThat(page.redUntil().reason()).contains("late answer");
        assertThat(page.fix().phase()).isEqualTo("P1");
        assertThat(page.fix().n()).isEqualTo(2);
        assertThat(page.fix().returnTo()).isEqualTo("aisdlc/order-status/p2");
        assertThat(page.phases().get(0).lastCheck().id()).isEqualTo("PC-0005");
        assertThat(page.phases().get(0).lastCheck().result()).isEqualTo("infrastructure");
        assertThat(page.phases().get(1).lastCheck()).as("a phase shows its own checks only").isNull();
        assertThat(page.stage()).isEqualTo(8);
        assertThat(page.complete()).isFalse();
    }

    @Test
    void resumeIsOfferedOnlyWhenTheRunNeedsIt() {
        RunView needs = new RunView("order-status", RunView.Status.NEEDS_RESUME, null, "aisdlc:builder", null,
                "the UI stopped while this step was open", Instant.parse("2026-12-13T10:00:00Z"), null);
        RunView idle = new RunView("order-status", RunView.Status.IDLE, null, null, null, null, Instant.now(), null);
        assertThat(page(needs).run().needsResume()).isTrue();
        assertThat(page(needs).run().reason()).contains("UI stopped");
        assertThat(page(idle).run().needsResume()).isFalse();
        assertThat(page(null).run()).isNull();
    }

    @Test
    void aFeatureWithoutPhasesHasNoRows() {
        FeatureState s = FeatureState.create("order-status", FeatureState.MODE_FULL,
                aisdlc.core.Clock.manual(Instant.parse("2026-12-13T10:00:00Z")));
        ProgressPage page = ProgressPage.of("0123456789ab", s, null, null, p -> null, 2, ProgressFixture.OPUS, null, null, null);
        assertThat(page.phases()).isEmpty();
        assertThat(page.otherWork()).isEmpty();
        assertThat(page.redUntil()).isNull();
        assertThat(page.fix()).isNull();
    }
}
