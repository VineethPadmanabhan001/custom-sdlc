package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The step engine as a dispatcher (section 8.2): stubs, handlers, interceptors, owners, reports and abandons. */
class DispatcherTest {

    /** Stages whose stub a later package has replaced; each package adds its stage here. */
    private static final java.util.Set<Integer> BUILT = java.util.Set.of(6, 7, 8, 9, 10, 11, 12);

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
    }

    /** A planner step from a fake stage-6 handler. */
    static Answer planner(StepContext ctx) {
        String brief = ctx.briefs().write("plan", ctx.feature(), java.util.Map.of());
        return ctx.agent(new StepContext.AgentCall("aisdlc:planner", "planner", brief, "Run the planner.")
                .work("REV-001").reason("comments on the plan").unlocked(List.of("plan.md")).data("revision", "REV-001")
                .progress(new Answer.Progress("P1", 0, 3)));
    }

    // ---- stubs ----

    @Test
    void theStandardRegistryHasAHandlerForEveryStageAndTheChecksInOrder() {
        StepRegistry r = StepRegistry.standard(env.engine);
        for (int stage = 0; stage <= 12; stage++) {
            assertThat(r.handler(stage)).as("stage " + stage).isNotNull();
            assertThat(r.handler(stage).stage()).isEqualTo(stage);
            assertThat(r.isStub(stage)).as("stage " + stage).isEqualTo(stage >= 6 && !BUILT.contains(stage));
        }
        assertThat(r.handler(12)).isInstanceOf(RetroStage.class);
        assertThat(r.handler(13)).as("complete has no handler").isNull();
        assertThat(r.owner("stage-12")).isInstanceOf(RetroStage.class);
        assertThat(r.interceptors()).extracting(StepInterceptor::key).containsExactly("MechanicalStep", "PendingChecks",
                "ConflictPath", "DocumentLocks", "InputWatch", "FixPath", "LateAnswers", "ReviseRuns", "RaisedQuestions");
        assertThat(r.owner(AttemptLoop.KEY)).isSameAs(r.attempts());
        assertThat(r.owner("stage-4")).isInstanceOf(GrillStage.class);
        assertThat(r.owner("FixPath")).isInstanceOf(FixPath.class);
        assertThat(r.checkRunner()).isInstanceOf(PrecheckCheckRunner.class);
    }

    @Test
    void everyStageIsBuiltAndAStubStillStopsAndCannotBeLeftOrSkipped() {
        // since WP21 no stage of the standard registry is a stub (6 PlanStage WP18, 7 PlanPrStage WP21, 8 BuildStage WP19,
        // 9 ReviewStage WP20, 10 PhasePrStage WP21, 11 FinishStage WP21); a stub's behaviour is kept for later slices
        StepRegistry std = StepRegistry.standard(env.engine);
        for (int stage = 0; stage <= 11; stage++) {
            assertThat(std.isStub(stage)).as("stage " + stage).isFalse();
        }
        assertThat(std.handler(7)).isInstanceOf(PlanPrStage.class);
        assertThat(std.handler(10)).isInstanceOf(PhasePrStage.class);
        assertThat(std.handler(11)).isInstanceOf(FinishStage.class);
        env.start();
        StubStage stub = new StubStage(11, "WP-test") { };
        StepRegistry r = std.with(stub);
        env.setStage(11);
        Answer a = new StepEngine(env.engine, r).step(TestEnv.FEATURE, "cli", false);
        assertThat(a.kind).isEqualTo("stop");
        assertThat(a.reason).isEqualTo("built in slice 1b");
        assertThat(a.message).contains("Stage 11").contains("later package");
        assertThat(new ExitChecks(r).run(TestEnv.FEATURE, env.state(), 11)).singleElement().asString().contains("later package");
        assertExit(3, () -> new Lifecycle(env.engine, r).advance(TestEnv.FEATURE, "go")).hasMessageContaining("slice 1b");
    }

    // ---- handlers ----

    @Test
    void theStagesHandlerDecidesAfterItsPrepareHookInEveryMode() {
        env.start();
        Fakes.Handler plan = new Fakes.Handler(6);
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(plan));
        env.setStage(6);
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.kind).isEqualTo("done");
        assertThat(a.message).isEqualTo("fake stage 6 is done");
        assertThat(plan.calls).containsExactly("prepare", "decide");
        env.engine.store().update(TestEnv.FEATURE, s -> s.mode = FeatureState.MODE_QUICK);
        steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(plan.calls).containsExactly("prepare", "decide", "prepare", "decide");
    }

    @Test
    void theTemplateCopyHelperWritesOnlyAMissingFile() {
        env.start();
        Fakes.Handler plan = new Fakes.Handler(6);
        plan.decide = ctx -> {
            Path target = ctx.engine().paths().clarificationsMd(ctx.feature());
            boolean first = ctx.copyTemplateIfMissing("clarifications.md", target, java.util.Map.of());
            boolean second = ctx.copyTemplateIfMissing("clarifications.md", target, java.util.Map.of());
            return ctx.done(first + " " + second);
        };
        env.setStage(6);
        Answer a = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(plan)).step(TestEnv.FEATURE, "cli", false);
        assertThat(a.message).isEqualTo("true false");
        assertThat(env.featureDir().resolve("clarifications.md")).exists();
    }

    @Test
    void interceptorsRunInOrderBeforeTheHandlerAndTheFirstAnswerWins() {
        env.start();
        Fakes.Interceptor first = new Fakes.Interceptor("first");
        Fakes.Interceptor second = new Fakes.Interceptor("second");
        second.before = ctx -> Optional.of(ctx.human("restack", "aisdlc restack", "a fix is pending"));
        Fakes.Interceptor third = new Fakes.Interceptor("third");
        Fakes.Handler plan = new Fakes.Handler(6);
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(plan)
                .withInterceptors(List.of(first, second, third)));
        env.setStage(6);
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo("restack");
        assertThat(first.calls).isEqualTo(1);
        assertThat(second.calls).isEqualTo(1);
        assertThat(third.calls).isZero();
        assertThat(plan.calls).isEmpty();
        // the same key replaces an interceptor in place
        StepRegistry r = StepRegistry.standard(env.engine).withInterceptor(new Fakes.Interceptor("FixPath"));
        assertThat(r.interceptors()).extracting(StepInterceptor::key).containsExactly("MechanicalStep", "PendingChecks",
                "ConflictPath", "DocumentLocks", "InputWatch", "FixPath", "LateAnswers", "ReviseRuns", "RaisedQuestions");
        assertThat(r.interceptors().get(5)).isInstanceOf(Fakes.Interceptor.class);
    }

    @Test
    void aCompleteFullFeatureIsDoneAndTheInterceptorsStillRun() {
        env.start();
        Fakes.Interceptor fix = new Fakes.Interceptor("FixPath");
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).withInterceptor(fix));
        env.setStage(13);
        assertThat(Engine.isComplete(env.state())).isTrue();
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.kind).isEqualTo("done");
        assertThat(a.message).contains("complete").contains("report --measures");
        assertThat(fix.calls).as("the fix path works on complete features").isEqualTo(1);
        env.setStage(12);
        assertThat(Engine.isComplete(env.state())).as("stage 12 is the retro (O-114)").isFalse();
    }

    // ---- owners ----

    @Test
    void anAgentStepOfA1bHandlerCarriesItsFieldsAndItsReportGoesBackToIt() {
        env.start();
        Fakes.Handler plan = new Fakes.Handler(6);
        plan.decide = DispatcherTest::planner;
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(plan));
        env.setStage(6);
        env.engine.store().update(TestEnv.FEATURE, s -> s.documents.clarifications.lockedAt = "2026-12-13T09:00:00Z");
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.role).isEqualTo("planner");
        assertThat(a.agent.reason).isEqualTo("comments on the plan");
        assertThat(a.agent.model).isEqualTo("claude-sonnet-5.5");
        assertThat(a.progress.tasksTotal).isEqualTo(3);
        JsonNode agentStep = env.guardJson().path("run").path("agentStep");
        assertThat(agentStep.path("role").asText()).isEqualTo("planner");
        assertThat(agentStep.path("work").asText()).isEqualTo("REV-001");
        assertThat(agentStep.path("locked").toString()).isEqualTo("[\"clarifications.md\"]");
        assertThat(agentStep.path("unlocked").toString()).isEqualTo("[\"plan.md\"]");
        OpenStepView v = OpenStepView.of(env.state().openStep);
        assertThat(v.owner()).isEqualTo("stage-6");
        assertThat(v.role()).isEqualTo("planner");
        assertThat(v.dataString("revision")).isEqualTo("REV-001");
        Answer open = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(open.open).isTrue();
        assertThat(aisdlc.core.Json.pretty(open)).doesNotContain("_engine");

        plan.decide = ctx -> ctx.done("planned");
        Answer done = steps.after(TestEnv.FEATURE, a.id, a.token, null, false, new AfterReport(null, null, "claude-x"));
        assertThat(done.kind).isEqualTo("done");
        assertThat(plan.calls).contains("afterAgent:" + a.id);
        assertThat(plan.reports.get(0).reportedModel()).isEqualTo("claude-x");
        FeatureState s = env.state();
        assertThat(s.documents.pendingAgents).as("a planner step leaves documents to commit").containsExactly("aisdlc:planner");
        assertThat(s.history).anyMatch(h -> h.event.equals("step.reported") && "claude-x".equals(h.detail.get("reportedModel")));
    }

    @Test
    void aProblemFromTheOwnerIsAnInvalidResultStop() {
        env.start();
        Fakes.Handler plan = new Fakes.Handler(6);
        plan.decide = DispatcherTest::planner;
        plan.problem = "plan.md is missing";
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(plan));
        env.setStage(6);
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        Answer stop = steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("invalid-result");
        assertThat(stop.reason).isEqualTo("plan.md is missing");
        assertThat(stop.message).contains("planner");
        assertThat(env.state().run).isNull();
        assertThat(env.state().openStep).isNull();
    }

    @Test
    void aGrillerReportAddsTheGrillerToThePendingDocumentAgents() throws IOException {
        env.readyForGrill();
        Answer a = env.steps.step(TestEnv.FEATURE, "cli", false);
        env.questions().add(List.of(TestEnv.q("Q one", "ba", false, "low")));
        env.steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
        assertThat(env.state().documents.pendingAgents).containsExactly("aisdlc:griller");
        assertThat(env.guardJson().path("run").isNull()).isTrue();
    }

    @Test
    void theGrillersGuardStepCarriesItsRoleButTheAnswerKeeps1aFields() throws IOException {
        env.readyForGrill();
        Answer a = env.steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.agent.role).isNull();
        assertThat(env.guardJson().path("run").path("agentStep").path("role").asText()).isEqualTo("griller");
    }

    @Test
    void anExpiredStepGoesBackToItsOwner() {
        env.start();
        Fakes.Handler plan = new Fakes.Handler(6);
        plan.decide = DispatcherTest::planner;
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(plan));
        env.setStage(6);
        steps.step(TestEnv.FEATURE, "cli", false);
        env.minutes(241);
        steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(plan.calls).contains("onAbandon:false");
        assertThat(env.state().history).anyMatch(h -> h.event.equals("step.expired"));
    }

    @Test
    void abandonOfAPlannerStepSavesWhatItChangedOutsideTheFeatureFolderAndRestores() {
        env.start();
        Fakes.Handler plan = new Fakes.Handler(6);
        plan.decide = DispatcherTest::planner;
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(plan));
        env.setStage(6);
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        TextFiles.write(env.root.resolve("src/Stray.java"), "class Stray {}\n");
        TextFiles.write(env.featureDir().resolve("plan.md"), "# Plan\n");
        String msg = steps.abandon(TestEnv.FEATURE, false);
        String ref = "refs/aisdlc/attempts/" + a.id + "/1-abandoned";
        assertThat(msg).contains(ref);
        assertThat(new TreeState(env.root).refExists(ref)).isTrue();
        assertThat(env.root.resolve("src/Stray.java")).doesNotExist();
        assertThat(env.featureDir().resolve("plan.md")).as("the feature folder stays").exists();
        assertThat(plan.calls).contains("onAbandon:false");
        assertThat(env.state().documents.pendingAgents).isEmpty();
    }

    @Test
    void adoptingAPlannerStepRunsItsReportCheck() {
        env.start();
        Fakes.Handler plan = new Fakes.Handler(6);
        plan.decide = DispatcherTest::planner;
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(plan));
        env.setStage(6);
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        String msg = steps.abandon(TestEnv.FEATURE, true);
        assertThat(msg).contains("Kept the agent's work.");
        assertThat(plan.calls).containsSubsequence("afterAgent:" + a.id, "onAbandon:true");
        assertThat(env.state().documents.pendingAgents).containsExactly("aisdlc:planner");
        assertThat(env.state().history).anyMatch(h -> h.event.equals("step.adopted"));
    }

    @Test
    void theExpectedBranchIsThePlanBranchThePhaseBranchOrInQuickModeThePlanBranch() {
        env.start();
        StepEngine steps = env.steps;
        assertThat(steps.expectedBranch(TestEnv.FEATURE)).isEqualTo("aisdlc/order-status/plan");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 9;
            s.phase = 2;
        });
        assertThat(steps.expectedBranch(TestEnv.FEATURE)).isEqualTo("aisdlc/order-status/p2");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = "P2";
            p.branch = "team/order-status/p2";
            s.phases.add(p);
        });
        assertThat(steps.expectedBranch(TestEnv.FEATURE)).isEqualTo("team/order-status/p2");
        env.engine.store().update(TestEnv.FEATURE, s -> s.stage = 11);
        assertThat(steps.expectedBranch(TestEnv.FEATURE)).isEqualTo("aisdlc/order-status/plan");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.mode = FeatureState.MODE_QUICK;
        });
        assertThat(steps.expectedBranch(TestEnv.FEATURE)).isEqualTo("aisdlc/order-status/plan");
    }

    @Test
    void aBriefWithExtraPlaceholdersInlinesTheStandardsWithoutTheirFrontMatter() throws IOException {
        env.start();
        Path home = tmp.resolve("home");
        TextFiles.write(home.resolve("platform.yaml"), "models:\n  tiers:\n    standard: claude-sonnet-5.5\n");
        TextFiles.write(home.resolve("instructions/platform.instructions.md"), "PLATFORM RULES\n");
        TextFiles.write(home.resolve("instructions/standards.instructions.md"), "---\napplyTo: \"**\"\n---\nSTANDARD ONE\n");
        TextFiles.write(home.resolve("templates/briefs/x.md"), "{{instructions}}\n# {{feature}} in {{featureDir}}: {{task}}\n");
        Path team = tmp.resolve("team");
        TextFiles.write(team.resolve("instructions/t.instructions.md"), "TEAM RULE\n");
        Engine e = new Engine(env.root, aisdlc.core.Locations.of(home, team), env.clock, env.jar);
        String rel = new Briefs(e).write("x", TestEnv.FEATURE, java.util.Map.of("task", "P1-T2"));
        String text = TextFiles.read(env.root.resolve(rel));
        assertThat(text).contains("# order-status in docs/aisdlc/order-status: P1-T2").doesNotContain("applyTo")
                .doesNotContain("{{");
        assertThat(text.indexOf("PLATFORM RULES")).isLessThan(text.indexOf("STANDARD ONE"));
        assertThat(text.indexOf("STANDARD ONE")).isLessThan(text.indexOf("TEAM RULE"));
    }
}
