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

/** Stage 6 (section 8.4): the planner, check plan, two attempts, review comments, the template copy. */
class PlanStageTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        DocsFixture.toStage6(env);
    }

    Answer step() {
        return env.steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false);
    }

    @Test
    void thePlanStageRunsThePlannerOnTheTemplateAndIsDoneWhenCheckPlanPasses() throws IOException {
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:planner");
        assertThat(a.agent.role).isEqualTo("planner");
        // the jar copied the template, with the feature name in the title (A-2, A-10)
        String template = DocsFixture.plan(env);
        assertThat(template).startsWith("# Plan: order-status\n").doesNotContain("<feature>");
        String brief = TextFiles.read(env.briefFile(a));
        assertThat(brief).contains("plan for order-status").contains("docs/aisdlc/order-status/plan.md")
                .contains("Contract tests are: on.").contains("(mode: full)").contains("getOrderStatus").contains("FR-01")
                .doesNotContain("{{");
        JsonNode agentStep = env.guardJson().path("run").path("agentStep");
        assertThat(agentStep.path("role").asText()).isEqualTo("planner");
        assertThat(agentStep.path("stage").asInt()).isEqualTo(6);
        assertThat(agentStep.path("locked").toString()).contains("clarifications.md").doesNotContain("plan.md");
        assertThat(env.state().plan.attempts).isEqualTo(1);

        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        Answer done = after(a);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("Stage 6 (plan) is done");
        FeatureState s = env.state();
        assertThat(s.documents.pendingAgents).containsExactly("aisdlc:planner");
        assertThat(s.phases).extracting(p -> p.id).containsExactly("P1");
        assertThat(s.phases.get(0).title).isEqualTo("Contract tests and the order lookup");
        assertThat(s.phases.get(0).branch).as("the branch is made when the phase starts").isNull();
        assertThat(new ExitChecks(env.engine).run(TestEnv.FEATURE, s, 6)).isEmpty();
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).ok()).isTrue();
        assertThat(env.state().stage).isEqualTo(7);
    }

    @Test
    void aFailingCheckGivesTheFailuresToASecondRunAndTwoFailuresStop() throws IOException {
        Answer a = step();
        // the planner leaves the template as it is: check plan fails
        Answer second = after(a);
        assertThat(second.kind).isEqualTo("agent");
        String brief = TextFiles.read(env.briefFile(second));
        assertThat(brief).contains("Failures from the jar's last check").contains("template's example").doesNotContain("{{");
        assertThat(env.state().plan.attempts).isEqualTo(2);
        Answer stop = after(second);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("check-failed");
        assertThat(stop.message).contains("after 2 planner runs");
        assertThat(stop.reason).contains("remain");
        assertThat(env.state().run).isNull();
        // the stop repeats until the developer fixes the plan by hand
        assertThat(step().kind).isEqualTo("stop");
        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        assertThat(step().kind).isEqualTo("done");
    }

    @Test
    void theSecondRunCanFixTheFailuresOfTheFirst() throws IOException {
        Answer a = step();
        DocsFixture.writePlan(env, DocsFixture.validPlan(env).replace("  - Operations: getOrderStatus\n", ""));
        Answer second = after(a);
        assertThat(second.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(second))).contains("getOrderStatus");
        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        assertThat(after(second).kind).isEqualTo("done");
    }

    @Test
    void reviewCommentsBeforeTheLockRunThePlannerAgainOnce() throws IOException {
        Answer a = step();
        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        assertThat(after(a).kind).isEqualTo("done");
        assertThat(step().kind).isEqualTo("done");
        // the developer brings comments
        Path comments = env.featureDir().resolve("reviews/plan.md");
        TextFiles.write(comments, "Please split the lookup from the derivation.\n");
        Answer again = step();
        assertThat(again.kind).isEqualTo("agent");
        assertThat(again.agent.name).isEqualTo("aisdlc:planner");
        assertThat(TextFiles.read(env.briefFile(again))).contains("Please split the lookup from the derivation.");
        assertThat(env.state().plan.attempts).as("a fresh pair of runs").isEqualTo(1);
        assertThat(env.state().plan.commentsSha256).isNotNull();
        assertThat(after(again).kind).isEqualTo("done");
        // the same comments do not run it again
        assertThat(step().kind).isEqualTo("done");
        // a changed file does
        TextFiles.write(comments, "Please split the lookup from the derivation.\nAnd name the carrier cases.\n");
        assertThat(step().kind).isEqualTo("agent");
    }

    @Test
    void commentsThatExistBeforeTheFirstRunGoIntoItsBriefAndAreNotAskedAgain() throws IOException {
        TextFiles.write(env.featureDir().resolve("reviews/plan.md"), "Use the carrier event.\n");
        Answer a = step();
        assertThat(TextFiles.read(env.briefFile(a))).contains("Use the carrier event.");
        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        assertThat(after(a).kind).isEqualTo("done");
        assertThat(step().kind).isEqualTo("done");
    }

    @Test
    void theExitCheckIsCheckPlanAndItWarnsByDefault() {
        step(); // the template is copied
        env.steps.abandon(TestEnv.FEATURE, false);
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.ok()).isFalse();
        assertThat(m.failures()).anyMatch(f -> f.contains("still has the template's example")).anyMatch(f -> f.contains("operation getOrderStatus"));
        assertThat(env.state().stage).isEqualTo(6);
    }
}
