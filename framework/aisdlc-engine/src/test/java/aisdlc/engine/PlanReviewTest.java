package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The plan review (D-095): with {@code review.plan: on}, a reviewer reads the plan once after {@code check plan} passes,
 * the planner answers its findings once, and the findings warn without ever stopping the stage.
 */
class PlanReviewTest {

    static final String F = TestEnv.FEATURE;
    static final String PLAN = "docs/aisdlc/order-status/plan.md";

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        DocsFixture.toStage6(env);
        env.config("review:\n  plan: \"on\"\n");
    }

    Answer step() {
        return env.steps.step(F, "cli", false);
    }

    Answer after(Answer a) {
        return env.steps.after(F, a.id, a.token, "cli", false);
    }

    /** The planner writes a plan that passes its check; the answer is the step after it. */
    Answer afterAValidPlan() throws IOException {
        Answer planner = step();
        assertThat(planner.agent.name).isEqualTo("aisdlc:planner");
        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        return after(planner);
    }

    ReviewRecorder.Recorded finding(String severity, String title) {
        return new ReviewRecorder(env.engine).record(F, new ReviewRecorder.NewFinding(severity, title,
                "The plan builds the lookup after the task that calls it.", "P1-T1", null, PLAN + ":3", "FR-01"));
    }

    @Test
    void thePlanIsReviewedOnceAndThePlannerAnswersTheFindingsOnce() throws IOException {
        Answer review = afterAValidPlan();

        // 1. the reviewer, on the plan, in stage 6
        assertThat(review.kind).as(review.message).isEqualTo("agent");
        assertThat(review.agent.name).isEqualTo("aisdlc:reviewer");
        assertThat(review.agent.role).isEqualTo("reviewer");
        assertThat(review.message).contains("the plan review").contains("review.plan: off turns it off");
        String brief = TextFiles.read(env.briefFile(review));
        assertThat(brief).contains("plan review for order-status").contains(PLAN).contains("FR-01")
                .contains("getOrderStatus").contains("aisdlc review record").doesNotContain("{{");
        JsonNode guard = env.guardJson().path("run").path("agentStep");
        assertThat(guard.path("role").asText()).isEqualTo("reviewer");
        assertThat(guard.path("stage").asInt()).isEqualTo(6);

        // 2. its findings: proven by a reference, numbered PF-, one round
        ReviewRecorder.Recorded first = finding("blocking", "The lookup comes after its caller");
        assertThat(first.id()).isEqualTo("PF-001");
        assertThat(first.message()).contains("for the plan review");
        assertThat(finding("non-blocking", "A test that cannot fail").id()).isEqualTo("PF-002");
        ReviewRecorder recorder = new ReviewRecorder(env.engine);
        assertThatThrownBy(() -> recorder.record(F, new ReviewRecorder.NewFinding("blocking", "t", "d", "P1-T1", "T-0001",
                null, null))).isInstanceOf(AisdlcException.class).hasMessageContaining("a test run proves nothing about the plan");
        assertThatThrownBy(() -> recorder.record(F, new ReviewRecorder.NewFinding("blocking", "t", "d", "P9-T9", null,
                PLAN + ":3", "FR-01"))).hasMessageContaining("P9-T9 is not a task of plan.md");
        assertThatThrownBy(() -> recorder.update(F, "PF-001", "resolved", "n", null))
                .hasMessageContaining("the plan review has one round");

        // 3. the planner gets the findings once, as an agent's comments
        Answer answer = after(review);
        assertThat(answer.kind).as(answer.message).isEqualTo("agent");
        assertThat(answer.agent.name).isEqualTo("aisdlc:planner");
        assertThat(answer.message).contains("answer the plan review's findings").contains("run 1 of 2");
        assertThat(TextFiles.read(env.briefFile(answer))).contains("Findings of the plan review. A reviewer agent wrote them")
                .contains("PF-001 [blocking, task P1-T1] The lookup comes after its caller").contains("PF-002")
                .contains("reference " + PLAN + ":3 against FR-01");
        FeatureState s = env.state();
        assertThat(s.plan.reviewedAt).isNotNull();
        assertThat(s.plan.reviewSentAt).isNotNull();
        assertThat(s.plan.attempts).as("a fresh pair of runs").isEqualTo(1);

        // 4. the planner changes the plan; the stage is done and says what happened; nothing blocks
        DocsFixture.writePlan(env, DocsFixture.validPlan(env, "Contract tests, then the order lookup"));
        Answer done = after(answer);
        assertThat(done.kind).as(done.message).isEqualTo("done");
        assertThat(done.message).contains("The plan review raised 2 finding(s), 1 of them blocking")
                .contains("the planner answered them once, and plan.md changed").contains("Nobody checked them again")
                .contains("reviews/plan-review.md");
        String md = TextFiles.read(env.featureDir().resolve("reviews/plan-review.md"));
        assertThat(md).contains("# Plan review: order-status").contains("### PF-001: The lookup comes after its caller")
                .contains("- Severity: blocking").contains("- Findings: 2 (blocking: 1).")
                .contains("The planner answered them").contains("plan.md changed")
                .contains("Nobody checked the findings again");
        ReviewFindings f = ReviewFindings.read(env.engine.paths(), F, ReviewFindings.PLAN);
        assertThat(f.rounds).hasSize(1);
        assertThat(f.rounds.get(0).step).isEqualTo(review.id);
        assertThat(f.planner.step).isEqualTo(answer.id);
        assertThat(f.planner.planChanged).isTrue();
        assertThat(env.state().history).anyMatch(h -> "plan.review".equals(h.event) && Integer.valueOf(2).equals(h.detail.get("findings")))
                .anyMatch(h -> "plan.review-answered".equals(h.event));

        // 5. it runs once: the next step is done again, the exit check passes, and the findings are a warning
        assertThat(step().kind).isEqualTo("done");
        assertThat(new ExitChecks(env.engine).run(F, env.state(), 6)).isEmpty();
        assertThat(new PlanStage(env.engine).exitWarnings(F, env.state()))
                .anyMatch(w -> w.contains("the plan review raised 2 finding(s)"));
        assertThat(env.lifecycle.advance(F, null).ok()).isTrue();
        assertThat(env.state().stage).isEqualTo(7);
    }

    @Test
    void aPlanReviewWithNoFindingRunsNoPlannerAgain() throws IOException {
        Answer review = afterAValidPlan();
        assertThat(review.agent.role).isEqualTo("reviewer");
        Answer done = after(review);
        assertThat(done.kind).as(done.message).isEqualTo("done");
        assertThat(done.message).contains("The plan review found nothing.");
        assertThat(env.state().plan.reviewSentAt).isNull();
        assertThat(TextFiles.read(env.featureDir().resolve("reviews/plan-review.md"))).contains("None.");
        assertThat(new PlanStage(env.engine).exitWarnings(F, env.state())).noneMatch(w -> w.contains("plan review"));
    }

    @Test
    void anUnchangedPlanAfterTheAnswerIsSaid() throws IOException {
        Answer review = afterAValidPlan();
        finding("non-blocking", "A test that cannot fail");
        Answer answer = after(review);
        Answer done = after(answer); // the planner leaves the plan as it is
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("raised 1 finding(s), 0 of them blocking").contains("plan.md did not change");
    }

    @Test
    void anAbandonedPlanReviewLeavesNothingAndRunsAgain() throws IOException {
        Answer review = afterAValidPlan();
        finding("blocking", "The lookup comes after its caller");
        env.steps.abandon(F, false);
        assertThat(env.featureDir().resolve("reviews/plan-review.json")).doesNotExist();
        assertThat(env.featureDir().resolve("reviews/plan-review.md")).doesNotExist();
        assertThat(env.state().plan.reviewedAt).isNull();
        Answer again = step();
        assertThat(again.agent.role).isEqualTo("reviewer");
        assertThat(finding("blocking", "The lookup comes after its caller").id()).isEqualTo("PF-001");
    }

    @Test
    void anAbandonedAnswerRunSendsTheFindingsAgain() throws IOException {
        Answer review = afterAValidPlan();
        finding("blocking", "The lookup comes after its caller");
        Answer answer = after(review);
        assertThat(answer.agent.role).isEqualTo("planner");
        env.steps.abandon(F, false);
        assertThat(env.state().plan.reviewSentAt).isNull();
        Answer again = step();
        assertThat(again.agent.role).isEqualTo("planner");
        assertThat(again.message).contains("answer the plan review's findings");
    }

    @Test
    void offMeansNoPlanReview() throws IOException {
        env.config("review:\n  plan: \"off\"\n");
        Answer done = afterAValidPlan();
        assertThat(done.kind).as(done.message).isEqualTo("done");
        assertThat(done.message).doesNotContain("plan review");
        assertThat(env.state().plan.reviewedAt).isNull();
        assertThat(env.featureDir().resolve("reviews/plan-review.json")).doesNotExist();
    }

    @Test
    void thePlatformTurnsThePlanReviewOnAndTheBuiltInFallbackWithoutAPlatformIsOff() throws IOException {
        // a repo that sets nothing: the platform's own value decides (the tests' TestEnv otherwise says off)
        TextFiles.write(env.root.resolve(".aisdlc/config.yaml"), "grill:\n  maxRounds: 3\n");
        env.git.add(".aisdlc/config.yaml");
        env.git.commit("a config that says nothing about reviews");
        assertThat(env.engine.config().getString("review.plan")).isEqualTo("on");
        assertThat(env.engine.config().getString("review.code")).isEqualTo("on");
        assertThat(afterAValidPlan().agent.role).isEqualTo("reviewer");
        // without a platform there is no brief template either, so the fallback is off
        try (java.io.InputStream in = aisdlc.core.Config.class.getResourceAsStream("/aisdlc/core/defaults.yaml")) {
            assertThat(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).contains("plan: \"off\"")
                    .contains("code: \"on\"");
        }
    }

    @Test
    void theTestsOwnSettingIsAddedOnlyWhereATestDoesNotSetIt() {
        assertThat(TestEnv.withTestDefaults("")).isEqualTo("review:\n  plan: \"off\"\n");
        assertThat(TestEnv.withTestDefaults("grill:\n  maxRounds: 2")).isEqualTo("grill:\n  maxRounds: 2\nreview:\n  plan: \"off\"\n");
        assertThat(TestEnv.withTestDefaults("review:\n  maxRounds: 2\nbuild:\n  x: 1\n"))
                .isEqualTo("review:\n  plan: \"off\"\n  maxRounds: 2\nbuild:\n  x: 1\n");
        assertThat(TestEnv.withTestDefaults("review:\n  plan: \"on\"\n")).isEqualTo("review:\n  plan: \"on\"\n");
    }

    @Test
    void aFindingMayCiteATechnicalRequirement() {
        // a feature without a design has technical requirements only (DD-27)
        assertThat(ReviewRecorder.AGAINST.matcher("TR-01").matches()).isTrue();
        assertThat(ReviewRecorder.AGAINST.matcher("FR-01").matches()).isTrue();
        assertThat(ReviewRecorder.AGAINST.matcher("XR-01").matches()).isFalse();
    }
}
