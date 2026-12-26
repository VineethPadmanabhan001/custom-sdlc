package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The review loop of spec section 8.6 with a fake reviewer, a fake builder and a fake precheck: a clean round, a blocking
 * finding that is fixed, committed, re-tested and re-reviewed, a red fix, escalation, the round limit, a reviewer that
 * touches the tree, an abandoned round, and the exit check.
 */
class ReviewLoopTest {

    @TempDir
    Path tmp;

    ReviewFixture fx;

    @BeforeEach
    void setUp() throws IOException {
        fx = new ReviewFixture(tmp);
    }

    // ---- round 1 ----

    @Test
    void theFirstStepIsTheReviewerWithItsBriefRoleAndGuards() {
        Answer a = fx.step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:reviewer");
        assertThat(a.agent.role).isEqualTo("reviewer");
        assertThat(a.agent.model).isEqualTo("claude-sonnet-5.5");
        assertThat(a.agent.attempt).isNull();
        String brief = fx.brief(a);
        assertThat(brief).doesNotContain("{{").contains("review of phase P1 for order-status, round 1")
                .contains("round 1 of 3").contains(fx.baseCommit)
                .contains("git diff " + fx.baseCommit + " " + fx.env.git.headCommit())
                .contains("src/main/java/App.java")
                .contains("P1-T1: Status of a known order (done)").contains("Requirements: FR-01")
                .contains("FR-02: Answer 404 for an unknown order.").contains("(none: this is round 1)");
        JsonNode guard = fx.env.guardJson().path("run").path("agentStep");
        assertThat(guard.path("role").asText()).isEqualTo("reviewer");
        assertThat(guard.path("stage").asInt()).isEqualTo(9);
        OpenStepView open = OpenStepView.of(fx.state().openStep);
        assertThat(open.dataString("phase")).isEqualTo("P1");
        assertThat(open.dataInt("round", 0)).isEqualTo(1);
    }

    @Test
    void aRoundWithoutABlockingFindingIsDone() {
        Answer a = fx.step();
        ReviewRecorder.Recorded r = fx.ref("non-blocking", "Unclear name", "P1-T1");
        assertThat(r.id()).isEqualTo("RF-001");
        Answer done = fx.after(a);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("no blocking finding is open").contains("1 round");
        FeatureState.PhaseReview review = fx.state().phaseById("P1").review;
        assertThat(review.rounds).isEqualTo(1);
        assertThat(review.lastRoundAt).isEqualTo("2026-12-13T10:00:00Z");
        ReviewFindings f = fx.findings();
        assertThat(f.rounds).hasSize(1);
        ReviewFindings.Round round = f.rounds.get(0);
        assertThat(round.n).isEqualTo(1);
        assertThat(round.agent).isEqualTo("aisdlc:reviewer");
        assertThat(round.base).isEqualTo(fx.baseCommit);
        assertThat(round.head).isEqualTo(fx.env.git.headCommit());
        assertThat(round.treeChanged).isFalse();
        assertThat(round.step).isEqualTo(a.id);
        assertThat(TextFiles.read(fx.env.featureDir().resolve("reviews/p1.md"))).contains("RF-001").contains("Unclear name");
        // asking again gives done again: nothing started a new round
        assertThat(fx.step().kind).isEqualTo("done");
        assertThat(fx.state().phaseById("P1").review.rounds).isEqualTo(1);
    }

    @Test
    void aRoundWithNoFindingAtAllIsDone() {
        Answer a = fx.step();
        assertThat(fx.after(a).kind).isEqualTo("done");
        assertThat(fx.findings().findings).isEmpty();
        assertThat(fx.findings().rounds).hasSize(1);
    }

    // ---- the fix ----

    @Test
    void aBlockingFindingGoesToAFixThenCommitThenTheJarRerunsTheTestThenRoundTwo() {
        Answer r1 = fx.step();
        fx.proven("blocking", "Unknown order gives 500", "OrderStatusContractTest#unknownOrder");
        fx.ref("non-blocking", "Missing javadoc", "P1-T1");
        Answer fix = fx.after(r1);

        // the fix attempt: the builder, on the work P1-review
        assertThat(fix.kind).isEqualTo("agent");
        assertThat(fix.agent.name).isEqualTo("aisdlc:builder");
        assertThat(fix.agent.role).isEqualTo("builder");
        assertThat(fix.agent.work).isEqualTo("P1-review");
        assertThat(fix.agent.attempt).isEqualTo(1);
        assertThat(fix.agent.of).isEqualTo(4);
        String brief = fx.brief(fix);
        assertThat(brief).doesNotContain("{{").contains("phase P1").contains("round 1").contains("RF-001")
                .contains("Unknown order gives 500").contains("red test run T-0001").contains("(none: this is the first attempt)");
        assertThat(brief).doesNotContain("Missing javadoc");
        assertThat(OpenStepView.of(fx.state().openStep).owner()).isEqualTo(AttemptLoop.KEY);

        fx.fixCode("class App { int fixed; }\n");
        fx.checks.green();
        fx.tests.green();
        Answer r2 = fx.after(fix);

        // committed, with the trailers of a review fix
        String msg = fx.lastCommitMessage();
        assertThat(msg).startsWith("P1: review fixes, round 1\n").contains("AI-Assisted: yes").contains("AI-Tool: GitHub Copilot")
                .contains("AI-Agent: aisdlc:builder").contains("AI-Model-Configured: claude-sonnet-5.5")
                .contains("AI-Task: P1-review-1").contains("AI-Framework: aisdlc ");
        assertThat(fx.env.git.exec("status", "--porcelain", "-uall").out()).doesNotContain("App.java");
        FeatureState.Work w = fx.state().work.get("P1-review");
        assertThat(w.kind).isEqualTo("review-fix");
        assertThat(w.phase).isEqualTo("P1");
        assertThat(w.status).as("the work spans the rounds").isEqualTo("open");
        assertThat(w.commit).isEqualTo(fx.env.git.headCommit());
        assertThat(w.failed).isZero();
        assertThat(fx.state().phaseById("P1").review.lastFixAt).isNotNull();

        // the jar ran the proving test again, not counted, and the finding is resolved by the jar
        assertThat(fx.tests.calls).containsExactly("OrderStatusContractTest#unknownOrder|P1-review");
        ReviewFindings.Finding f1 = fx.findings().find("RF-001");
        assertThat(f1.status).isEqualTo("resolved");
        assertThat(f1.history).singleElement().satisfies(e -> {
            assertThat(e.by).isEqualTo("jar");
            assertThat(e.status).isEqualTo("resolved");
            assertThat(e.round).isEqualTo(1);
            assertThat(e.note).contains("OrderStatusContractTest#unknownOrder");
        });
        assertThat(fx.state().mechanical).isNull();

        // round 2 starts at once, with the earlier findings and the new head
        assertThat(r2.kind).isEqualTo("agent");
        assertThat(r2.agent.name).isEqualTo("aisdlc:reviewer");
        String brief2 = fx.brief(r2);
        assertThat(brief2).contains("round 2 of 3").contains("RF-001").contains("resolved").contains("jar")
                .contains("RF-002").contains("Missing javadoc").doesNotContain("{{");
        assertThat(brief2).contains("git diff " + fx.baseCommit + " " + fx.env.git.headCommit());

        // the reviewer finds nothing more: done (RF-002 is non-blocking)
        Answer done = fx.after(r2);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("2 round");
        assertThat(fx.state().phaseById("P1").review.rounds).isEqualTo(2);
        assertThat(fx.findings().rounds).hasSize(2);
        assertThat(fx.findings().rounds.get(1).head).isEqualTo(fx.env.git.headCommit());
        assertThat(fx.state().work.get("P1-review").failed).isZero();
    }

    @Test
    void aTestThatStillFailsLeavesItsFindingOpenForTheNextRound() {
        Answer r1 = fx.step();
        fx.proven("blocking", "Unknown order gives 500", "OrderStatusContractTest#unknownOrder");
        Answer fix = fx.after(r1);
        fx.fixCode("class App { int fixed; }\n");
        fx.checks.green();
        fx.tests.red();
        Answer r2 = fx.after(fix);
        assertThat(fx.findings().find("RF-001").status).isEqualTo("open");
        assertThat(r2.agent.name).isEqualTo("aisdlc:reviewer");
        // the reviewer still sees it and it survives: a counted failure of the fixes (DD-4, N-7)
        assertThat(fx.after(r2).kind).isEqualTo("agent");
        assertThat(fx.state().work.get("P1-review").failed).isEqualTo(1);
        assertThat(fx.state().history).anyMatch(h -> h.event.equals("review.fix-survived")
                && h.detail.get("findings").toString().contains("RF-001"));
    }

    @Test
    void aRedFixIsCountedRestoredAndTriedAgainInTheSameRound() {
        Answer r1 = fx.step();
        fx.ref("blocking", "Unknown order gives 500", "P1-T2");
        Answer fix1 = fx.after(r1);
        fx.fixCode("class App { int broken; }\n");
        fx.checks.red("Tests failed");
        Answer fix2 = fx.after(fix1);

        assertThat(fix2.kind).isEqualTo("agent");
        assertThat(fix2.agent.name).isEqualTo("aisdlc:builder");
        assertThat(fix2.agent.work).isEqualTo("P1-review");
        assertThat(fix2.agent.attempt).isEqualTo(2);
        assertThat(fx.state().work.get("P1-review").failed).isEqualTo(1);
        assertThat(fx.state().phaseById("P1").review.rounds).as("rounds count reviewer runs only (O-5)").isEqualTo(1);
        assertThat(fx.brief(fix2)).contains("Attempt 1 by aisdlc:builder").contains("red").contains("round 1");
        assertThat(TextFiles.read(fx.env.root.resolve(ReviewFixture.APP))).as("restored").isEqualTo("class App { }\n");
        FeatureState.Attempt a1 = fx.state().work.get("P1-review").attempts.get(0);
        assertThat(a1.result).isEqualTo("red");
        assertThat(a1.ref).isEqualTo("refs/aisdlc/attempts/order-status/P1-review/1");
        assertThat(fx.env.git.exec("show-ref", "--verify", "--quiet", a1.ref).exitCode()).isZero();
        assertThat(fx.tests.calls).isEmpty();
    }

    @Test
    void twoRedFixesEscalateToTheOpusBuilderAndFourStopTheWork() {
        Answer r1 = fx.step();
        fx.ref("blocking", "Unknown order gives 500", "P1-T2");
        Answer fix = fx.after(r1);
        for (int i = 1; i <= 3; i++) {
            fx.fixCode("class App { int broken" + i + "; }\n");
            fx.checks.red("Tests failed " + i);
            fix = fx.after(fix);
            assertThat(fix.kind).isEqualTo("agent");
            assertThat(fix.agent.attempt).isEqualTo(i + 1);
            assertThat(fix.agent.name).isEqualTo(i >= 2 ? "aisdlc:builder-opus" : "aisdlc:builder");
            assertThat(fix.agent.escalated).isEqualTo(i >= 2 ? Boolean.TRUE : null);
        }
        fx.fixCode("class App { int broken4; }\n");
        fx.checks.red("Tests failed 4");
        Answer stop = fx.after(fix);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("attempts-exhausted");
        assertThat(stop.stop.work).isEqualTo("P1-review");
        assertThat(stop.stop.options).anyMatch(o -> o.contains("aisdlc commit"));
        assertThat(fx.state().work.get("P1-review").failed).isEqualTo(4);
    }

    // ---- the round limit ----

    @Test
    void threeRoundsWithABlockingFindingLeftStopTheReviewAfterTheLastFix() {
        Answer reviewer = fx.step();
        for (int round = 1; round <= 3; round++) {
            assertThat(reviewer.agent.name).isEqualTo("aisdlc:reviewer");
            fx.ref("blocking", "Problem of round " + round, "P1-T2");
            Answer fix = fx.after(reviewer);
            assertThat(fix.agent.role).isEqualTo("builder");
            // earlier findings survive each fix (reference proofs stay open): the second and third round count a failure
            assertThat(fix.agent.name).isEqualTo(round == 3 ? "aisdlc:builder-opus" : "aisdlc:builder");
            fx.fixCode("class App { int round" + round + "; }\n");
            fx.checks.green();
            reviewer = fx.after(fix);
            if (round < 3) {
                assertThat(reviewer.kind).isEqualTo("agent");
            }
        }
        assertThat(reviewer.kind).isEqualTo("stop");
        assertThat(reviewer.stop.kind).isEqualTo("review-rounds");
        assertThat(reviewer.reason).contains("3 review rounds").contains("RF-001").contains("RF-003");
        assertThat(reviewer.stop.options).hasSize(2);
        assertThat(fx.state().phaseById("P1").review.rounds).isEqualTo(3);
        assertThat(fx.state().work.get("P1-review").failed).isEqualTo(2);
        assertThat(new ReviewStage(fx.env.engine).exitCheck(TestEnv.FEATURE, fx.state())).hasSize(3)
                .allMatch(x -> x.contains("open blocking finding"));
        // asking again stops again
        assertThat(fx.step().stop.kind).isEqualTo("review-rounds");
    }

    @Test
    void theRoundLimitFollowsConfiguration() throws IOException {
        fx = new ReviewFixture(tmp.resolve("two"), "review:\n  maxRounds: 1\n");
        Answer r1 = fx.step();
        assertThat(fx.brief(r1)).contains("round 1 of 1");
        fx.ref("blocking", "Problem", "P1-T2");
        Answer fix = fx.after(r1);
        fx.fixCode("class App { int x; }\n");
        fx.checks.green();
        Answer stop = fx.after(fix);
        assertThat(stop.stop.kind).isEqualTo("review-rounds");
    }

    @Test
    void whenTheLastFixClearsEveryBlockingFindingByItsTestTheReviewIsDoneWithoutAnotherRound() throws IOException {
        fx = new ReviewFixture(tmp.resolve("one"), "review:\n  maxRounds: 1\n");
        Answer r1 = fx.step();
        fx.proven("blocking", "Unknown order gives 500", "OrderStatusContractTest#unknownOrder");
        Answer fix = fx.after(r1);
        fx.fixCode("class App { int x; }\n");
        fx.checks.green();
        fx.tests.green();
        assertThat(fx.after(fix).kind).isEqualTo("done");
    }

    // ---- the reviewer's tree ----

    @Test
    void aTreeTheReviewerChangedIsSavedRestoredAndMarked() {
        Answer r1 = fx.step();
        TextFiles.write(fx.env.root.resolve("src/main/java/Stray.java"), "class Stray { }\n");
        TextFiles.write(fx.env.root.resolve(ReviewFixture.APP), "class App { int hacked; }\n");
        Answer done = fx.after(r1);
        assertThat(done.kind).isEqualTo("done");
        assertThat(Files.exists(fx.env.root.resolve("src/main/java/Stray.java"))).isFalse();
        assertThat(TextFiles.read(fx.env.root.resolve(ReviewFixture.APP))).isEqualTo("class App { }\n");
        assertThat(fx.findings().rounds.get(0).treeChanged).isTrue();
        String ref = "refs/aisdlc/attempts/order-status/P1-review-round-1/1";
        assertThat(fx.env.git.exec("show-ref", "--verify", "--quiet", ref).exitCode()).isZero();
        assertThat(fx.env.git.run("show", ref + ":src/main/java/Stray.java").out()).contains("class Stray");
        assertThat(fx.state().history).anyMatch(h -> h.event.equals("review.round") && Boolean.TRUE.equals(h.detail.get("treeChanged"))
                && ref.equals(h.detail.get("ref")));
    }

    @Test
    void anAbandonedRoundDropsItsFindingsAndCountsNothing() {
        Answer r1 = fx.step();
        fx.ref("blocking", "Half-finished", "P1-T2");
        assertThat(fx.findings().findings).hasSize(1);
        fx.steps.abandon(TestEnv.FEATURE, false);
        assertThat(fx.findings().findings).isEmpty();
        assertThat(fx.state().phaseById("P1").review.rounds).isZero();
        Answer again = fx.step();
        assertThat(OpenStepView.of(fx.state().openStep).dataInt("round", 0)).as("the round is run again").isEqualTo(1);
        assertThat(again.agent.name).isEqualTo("aisdlc:reviewer");
        assertThat(r1.id).isNotEqualTo(again.id);
    }

    @Test
    void anAdoptedRoundKeepsItsFindings() {
        fx.step();
        fx.ref("blocking", "Kept", "P1-T2");
        fx.steps.abandon(TestEnv.FEATURE, true);
        assertThat(fx.findings().findings).hasSize(1);
        assertThat(fx.state().phaseById("P1").review.rounds).isEqualTo(1);
        assertThat(fx.step().agent.role).as("the fix follows").isEqualTo("builder");
    }

    // ---- the checks before the reviewer, the exit check ----

    @Test
    void theReviewerIsNotStartedOnADirtyTreeOrTheWrongBranch() {
        TextFiles.write(fx.env.root.resolve("stray.txt"), "x\n");
        Answer a = fx.step();
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo("commit-or-stash");
        try {
            Files.delete(fx.env.root.resolve("stray.txt"));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        fx.env.git.checkout("main");
        Answer b = fx.step();
        assertThat(b.kind).isEqualTo("human");
        assertThat(b.human.action).isEqualTo("switch-branch");
    }

    @Test
    void theExitCheckRefusesAPhaseNoReviewerRoundRanOn() {
        ReviewStage stage = new ReviewStage(fx.env.engine);
        assertThat(stage.exitCheck(TestEnv.FEATURE, fx.state())).singleElement().asString()
                .contains("P1 has not been reviewed").contains("state skip 9");
        // so a plain advance is refused: going on without a review needs a recorded reason
        Lifecycle.Moved m = new Lifecycle(fx.env.engine).advance(TestEnv.FEATURE, null);
        assertThat(m.status()).isEqualTo("failed");
        assertThat(fx.state().stage).isEqualTo(9);
        // an open reviewer step is not a round yet
        Answer r1 = fx.step();
        assertThat(stage.exitCheck(TestEnv.FEATURE, fx.state())).singleElement().asString().contains("not been reviewed");
        fx.after(r1);
        assertThat(stage.exitCheck(TestEnv.FEATURE, fx.state())).isEmpty();
    }

    @Test
    void theExitCheckNamesOpenBlockingFindingsOnly() {
        Answer r1 = fx.step();
        fx.ref("non-blocking", "Small", "P1-T1");
        fx.ref("blocking", "Big", "P1-T2");
        fx.after(r1);
        ReviewStage stage = new ReviewStage(fx.env.engine);
        assertThat(stage.exitCheck(TestEnv.FEATURE, fx.state())).singleElement().asString().contains("RF-002").contains("Big");
        ReviewFindings f = fx.findings();
        f.setStatus(f.find("RF-002"), "resolved", "reviewer", "fixed", 1, "2026-12-13T10:00:00Z");
        f.write(fx.env.engine.paths(), TestEnv.FEATURE);
        assertThat(stage.exitCheck(TestEnv.FEATURE, fx.state())).isEmpty();
    }

    @Test
    void aFixCommittedByHandStartsTheNextRoundAfterAStop() throws IOException {
        fx = new ReviewFixture(tmp.resolve("hand"), "review:\n  maxRounds: 2\n");
        Answer r1 = fx.step();
        fx.ref("blocking", "Problem", "P1-T2");
        Answer fix = fx.after(r1);
        fx.fixCode("class App { int a; }\n");
        fx.checks.green();
        Answer r2 = fx.after(fix);
        fx.ref("blocking", "Another", "P1-T2");
        fix = fx.after(r2);
        assertThat(fix.agent.role).isEqualTo("builder");
        // the developer gives up on the agent, fixes by hand, and commits
        fx.steps.abandon(TestEnv.FEATURE, false);
        fx.fixCode("class App { int byHand; }\n");
        fx.precheck("green");
        new CommitService(fx.env.engine).commitByPerson(TestEnv.FEATURE, null);
        assertThat(fx.lastCommitMessage()).startsWith("P1: review fixes, round 2\n").contains("AI-Assisted: partial")
                .contains("AI-Task: P1-review-2");
        // the fix by hand counts as a fix: a round would follow, but two rounds ran already (the limit) and findings are open
        Answer next = fx.step();
        assertThat(next.kind).isEqualTo("stop");
        assertThat(next.stop.kind).isEqualTo("review-rounds");
    }

    @Test
    void withTheCodeReviewTurnedOffAPhaseIsRecordedAsNotReviewedAndTheStageGoesOn() throws IOException {
        // D-095: review.code: off
        fx = new ReviewFixture(tmp.resolve("off"), "review:\n  code: \"off\"\n");
        Answer done = fx.step();
        assertThat(done.kind).as(done.message).isEqualTo("done");
        assertThat(done.message).contains("Review of P1 is skipped").contains("review.code: off")
                .contains("Nobody reviewed this phase's code");
        FeatureState s = fx.state();
        assertThat(s.skipped).singleElement().satisfies(k -> {
            assertThat(k.stage).isEqualTo(9);
            assertThat(k.phase).isEqualTo("P1");
            assertThat(k.reason).isEqualTo(ReviewStage.OFF_REASON);
        });
        assertThat(s.history).anyMatch(h -> "review.off".equals(h.event) && "P1".equals(h.detail.get("phase")));
        assertThat(new ReviewStage(fx.env.engine).exitCheck(TestEnv.FEATURE, s)).isEmpty();
        // asking again records nothing twice
        assertThat(fx.step().kind).isEqualTo("done");
        assertThat(fx.state().skipped).hasSize(1);
        assertThat(fx.env.featureDir().resolve("reviews/p1.json")).doesNotExist();
    }

    @Test
    void turningTheCodeReviewOffDoesNotDropAReviewThatHasStarted() throws IOException {
        Answer r1 = fx.step();
        fx.ref("blocking", "Problem", "P1-T2");
        Answer fix = fx.after(r1);
        assertThat(fix.agent.role).isEqualTo("builder");
        fx.steps.abandon(TestEnv.FEATURE, false);
        fx.env.config("review:\n  code: \"off\"\n");
        assertThat(fx.step().agent.role).as("the open blocking finding still gets its fix").isEqualTo("builder");
        assertThat(new ReviewStage(fx.env.engine).exitCheck(TestEnv.FEATURE, fx.state())).singleElement().asString()
                .contains("open blocking finding");
    }
}
