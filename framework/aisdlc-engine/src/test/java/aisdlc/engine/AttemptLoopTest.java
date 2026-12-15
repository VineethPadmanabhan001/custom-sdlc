package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The attempt rules of section 8.5 with a fake {@link CheckRunner} and a fake stage-8 owner: escalation after two
 * counted failures, a stop after four, unchanged attempts, the outside-files ask, infrastructure failures that do not
 * count and resume, the tests ask, saved refs and restored trees, abandon and adopt, and task reset.
 */
class AttemptLoopTest {

    static final String P1 = "aisdlc/order-status/p1";
    static final String APP = "src/main/java/App.java";

    @TempDir
    Path tmp;

    TestEnv env;
    Fakes.Checks checks;
    Fakes.Build build;
    StepEngine steps;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.start();
        Fakes.writeTaskTemplate(env);
        env.git.createAndCheckout(P1, null);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
        });
        checks = new Fakes.Checks();
        checks.engine = env.engine;
        build = new Fakes.Build(env.engine);
        steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(build).withCheckRunner(checks));
    }

    Answer step() {
        return steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
    }

    /** The fake builder's work: a change to a file the task lists. */
    void code(String text) {
        TextFiles.write(env.root.resolve(APP), text);
    }

    FeatureState.Work work() {
        return env.state().work.get("P1-T1");
    }

    String brief(Answer a) {
        return TextFiles.read(env.briefFile(a));
    }

    // ---- the agent answer ----

    @Test
    void theFirstAttemptIsTheBuilderWithItsWorkAttemptProgressAndGuards() {
        String head = env.git.headCommit();
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:builder");
        assertThat(a.agent.model).isEqualTo("claude-sonnet-5.5");
        assertThat(a.agent.role).isEqualTo("builder");
        assertThat(a.agent.work).isEqualTo("P1-T1");
        assertThat(a.agent.attempt).isEqualTo(1);
        assertThat(a.agent.of).isEqualTo(4);
        assertThat(a.agent.escalated).isNull();
        assertThat(a.progress.phase).isEqualTo("P1");
        assertThat(brief(a)).contains("# Task P1-T1 of order-status").contains("Attempt 1 of 4.")
                .contains("(none: this is the first attempt)").contains("aisdlc platform instructions").doesNotContain("{{");

        FeatureState.Work w = work();
        assertThat(w.kind).isEqualTo("task");
        assertThat(w.phase).isEqualTo("P1");
        assertThat(w.status).isEqualTo("open");
        assertThat(w.startCommit).isEqualTo(head);
        assertThat(w.attempts).hasSize(1);
        assertThat(w.attempts.get(0).step).isEqualTo(a.id);
        assertThat(w.attempts.get(0).agent).isEqualTo("aisdlc:builder");
        assertThat(w.attempts.get(0).issuedAt).isEqualTo("2026-12-13T10:00:00Z");

        JsonNode agentStep = env.guardJson().path("run").path("agentStep");
        assertThat(agentStep.path("role").asText()).isEqualTo("builder");
        assertThat(agentStep.path("work").asText()).isEqualTo("P1-T1");
        assertThat(agentStep.path("stage").asInt()).isEqualTo(8);
        assertThat(OpenStepView.of(env.state().openStep).owner()).isEqualTo(AttemptLoop.KEY);
    }

    @Test
    void aGreenAttemptIsCommittedByItsOwnerAndTheStageGoesOn() {
        checks.green();
        Answer a = step();
        code("class App { }\n");
        env.minutes(3);
        Answer done = after(a);
        assertThat(done.kind).isEqualTo("done");
        assertThat(checks.requests).hasSize(1);
        CheckRunner.CheckRequest r = checks.requests.get(0);
        assertThat(r.counted()).isTrue();
        assertThat(r.workId()).isEqualTo("P1-T1");
        assertThat(r.attempt()).isEqualTo(1);
        assertThat(r.stepId()).isEqualTo(a.id);
        assertThat(r.treeHash()).isNotBlank();
        assertThat(checks.markerSeen).as("mechanical is set while the precheck runs").containsExactly(true);
        FeatureState s = env.state();
        assertThat(s.mechanical).as("and cleared after").isNull();
        FeatureState.Work w = s.work.get("P1-T1");
        assertThat(w.status).isEqualTo("done");
        assertThat(w.failed).isZero();
        assertThat(w.pendingCheck).isNull();
        FeatureState.Attempt at = w.attempts.get(0);
        assertThat(at.result).isEqualTo("green");
        assertThat(at.counted).isTrue();
        assertThat(at.precheck).isEqualTo("PC-0001");
        assertThat(at.reportedAt).isEqualTo("2026-12-13T10:03:00Z");
        assertThat(build.greens).hasSize(1);
        assertThat(build.greens.get(0).agent()).isEqualTo("aisdlc:builder");
        assertThat(build.greens.get(0).model()).isEqualTo("claude-sonnet-5.5");
        assertThat(build.greens.get(0).check().id()).isEqualTo("PC-0001");
        assertThat(env.git.statusPorcelain()).as("the owner committed the code").isEmpty();
        // the measures (WP14) read these events and their work field
        assertThat(s.history).anyMatch(h -> h.event.equals("step.issued") && "P1-T1".equals(h.detail.get("work"))
                && a.id.equals(h.detail.get("id")));
        assertThat(s.history).anyMatch(h -> h.event.equals("step.reported") && "P1-T1".equals(h.detail.get("work")));
        assertThat(s.history).anyMatch(h -> h.event.equals("run.ended") && "done".equals(h.detail.get("why")));
        assertThat(s.run).isNull();
    }

    // ---- escalation and exhaustion ----

    @Test
    void twoRedAttemptsEscalateAndFourStopWithTheOptions() {
        checks.red("OrderTest#known failed").red("still red").red("red three").red("red four");
        Answer a = step();
        code("class App { int v = 1; }\n");
        Answer second = after(a);

        // the first red attempt is saved under its ref, and the tree is back at the start
        TreeState trees = new TreeState(env.root);
        assertThat(trees.refExists("refs/aisdlc/attempts/order-status/P1-T1/1")).isTrue();
        assertThat(env.git.exec("show", "refs/aisdlc/attempts/order-status/P1-T1/1:" + APP).out()).contains("int v = 1");
        assertThat(env.root.resolve(APP)).doesNotExist();
        FeatureState.Work w = work();
        assertThat(w.failed).isEqualTo(1);
        assertThat(w.attempts.get(0).result).isEqualTo("red");
        assertThat(w.attempts.get(0).counted).isTrue();
        assertThat(w.attempts.get(0).ref).isEqualTo("refs/aisdlc/attempts/order-status/P1-T1/1");
        assertThat(build.reds).hasSize(1);

        // attempt 2: the builder again, with the failed attempt in its brief
        assertThat(second.kind).isEqualTo("agent");
        assertThat(second.agent.name).isEqualTo("aisdlc:builder");
        assertThat(second.agent.attempt).isEqualTo(2);
        assertThat(second.agent.escalated).isNull();
        assertThat(brief(second)).contains("Attempt 2 of 4.").contains("Attempt 1 by aisdlc:builder").contains("red")
                .contains(APP).contains("+class App { int v = 1; }").contains("Precheck PC-0001: red (test): OrderTest#known failed")
                .contains("expected 200");

        code("class App { int v = 2; }\n");
        Answer third = after(second);
        assertThat(third.agent.name).isEqualTo("aisdlc:builder-opus");
        assertThat(third.agent.escalated).isTrue();
        assertThat(third.agent.attempt).isEqualTo(3);
        assertThat(third.agent.of).isEqualTo(4);
        assertThat(env.guardJson().path("run").path("agentStep").path("agent").asText()).isEqualTo("aisdlc:builder-opus");

        code("class App { int v = 3; }\n");
        Answer fourth = after(third);
        assertThat(fourth.agent.name).isEqualTo("aisdlc:builder-opus");
        assertThat(fourth.agent.attempt).isEqualTo(4);

        code("class App { int v = 4; }\n");
        Answer stop = after(fourth);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("attempts-exhausted");
        assertThat(stop.stop.work).isEqualTo("P1-T1");
        assertThat(stop.stop.options).containsExactly("aisdlc plan revise --split P1-T1", "aisdlc task done P1-T1 --by-hand");
        assertThat(work().status).isEqualTo("stopped");
        assertThat(work().failed).isEqualTo(4);
        assertThat(trees.refExists("refs/aisdlc/attempts/order-status/P1-T1/4")).isTrue();
        assertThat(env.state().run).isNull();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("run.ended") && "stop".equals(h.detail.get("why")));
        assertThat(step().stop.kind).as("no more attempts can be granted (O-50)").isEqualTo("attempts-exhausted");
        assertThat(checks.requests).hasSize(4);
    }

    @Test
    void theEscalationAgentAndTheCountComeFromConfiguration() {
        env.config("build:\n  attemptsPerAgent: 1\nagents:\n  build-escalation: \"aisdlc:builder\"\n");
        checks.red("one");
        Answer a = step();
        assertThat(a.agent.of).isEqualTo(2);
        code("x\n");
        Answer second = after(a);
        assertThat(second.agent.escalated).isTrue();
        assertThat(second.agent.name).isEqualTo("aisdlc:builder");
        assertThat(second.agent.attempt).isEqualTo(2);
    }

    // ---- unchanged and outside files ----

    @Test
    void anAttemptThatChangesNothingFailsWithoutAPrecheckAndSavesNothing() {
        Answer a = step();
        TextFiles.write(env.featureDir().resolve("notes.md"), "the feature folder does not count\n");
        Answer next = after(a);
        assertThat(checks.requests).as("no precheck for an unchanged tree").isEmpty();
        FeatureState.Work w = work();
        assertThat(w.failed).isEqualTo(1);
        assertThat(w.attempts.get(0).result).isEqualTo("unchanged");
        assertThat(w.attempts.get(0).counted).isTrue();
        assertThat(w.attempts.get(0).ref).isNull();
        assertThat(new TreeState(env.root).refExists("refs/aisdlc/attempts/order-status/P1-T1/1")).isFalse();
        assertThat(next.kind).isEqualTo("agent");
        assertThat(next.agent.attempt).isEqualTo(2);
        assertThat(brief(next)).contains("changed nothing outside the feature folder");
        assertThat(env.featureDir().resolve("notes.md")).as("the feature folder is never touched").exists();
    }

    @Test
    void changesOnlyOutsideTheTasksFilesAskTheDeveloperAndAcceptGoesOn() {
        checks.green();
        Answer a = step();
        TextFiles.write(env.root.resolve("README.md"), "# changed by the builder\n");
        Answer ask = after(a);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo("files");
        assertThat(ask.ask.detail).contains("README.md").contains("src/main/**");
        assertThat(ask.ask.choices).extracting(c -> c.value).containsExactly("accept", "reject");
        assertThat(ask.ask.report).isEqualTo("aisdlc step --after " + ask.id + " --token <token> --choice <value>");
        assertThat(ask.token).hasSize(32);
        assertThat(checks.requests).isEmpty();
        assertThat(work().pendingCheck.get("at")).isEqualTo("files-ask");

        Answer done = steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "accept", null);
        assertThat(done.kind).isEqualTo("done");
        assertThat(checks.requests).hasSize(1);
        assertThat(work().status).isEqualTo("done");
        assertThat(env.state().history).anyMatch(h -> h.event.equals("attempt.choice") && "accept".equals(h.detail.get("choice")));
    }

    @Test
    void rejectedOutsideChangesCountAreSavedAndRestored() {
        Answer a = step();
        TextFiles.write(env.root.resolve("README.md"), "# changed by the builder\n");
        TextFiles.write(env.root.resolve("notes/extra.txt"), "new file\n");
        Answer ask = after(a);
        Answer next = steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "reject", null);
        assertThat(next.kind).isEqualTo("agent");
        assertThat(next.agent.attempt).isEqualTo(2);
        FeatureState.Work w = work();
        assertThat(w.failed).isEqualTo(1);
        assertThat(w.attempts.get(0).result).isEqualTo("outside-files");
        assertThat(w.attempts.get(0).summary).contains("README.md").contains("notes/extra.txt");
        assertThat(env.git.exec("show", "refs/aisdlc/attempts/order-status/P1-T1/1:notes/extra.txt").out()).contains("new file");
        assertThat(TextFiles.read(env.root.resolve("README.md"))).isEqualTo("# repo\n");
        assertThat(env.root.resolve("notes/extra.txt")).doesNotExist();
        assertThat(checks.requests).isEmpty();
    }

    @Test
    void aChangeToAListedFileAsksNothing() {
        checks.green();
        Answer a = step();
        code("class App { }\n");
        TextFiles.write(env.root.resolve("README.md"), "# also changed\n");
        assertThat(after(a).kind).isEqualTo("done");
    }

    @Test
    void theContractFoldersUncommittedStateAtTheStartIsNeitherAChangeNorLostByARestore() {
        Path pinned = env.root.resolve("docs/aisdlc/contract/orders-api.yaml");
        TextFiles.write(pinned, "openapi: 3.0.3\n");
        // nothing under docs/ is committed (quick mode skips the plan PR): the restore must still keep the feature folder
        Path plan = env.featureDir().resolve("plan.md");
        TextFiles.write(plan, "# Plan: order-status\n");
        checks.red("still red");
        Answer a = step();
        assertThat(a.kind).as("N-10 allows the contract folder").isEqualTo("agent");
        Answer second = after(a);
        assertThat(work().attempts.get(0).result).as("the contract folder was like that before").isEqualTo("unchanged");
        code("class App { }\n");
        after(second);
        assertThat(work().attempts.get(1).result).isEqualTo("red");
        assertThat(env.root.resolve(APP)).doesNotExist();
        assertThat(pinned).as("the restore puts back the contract folder as it was").exists();
        assertThat(TextFiles.read(pinned)).isEqualTo("openapi: 3.0.3\n");
        assertThat(plan).as("the feature folder is never touched").exists();
        assertThat(env.root.resolve("src")).as("folders the attempt made are gone").doesNotExist();
    }

    // ---- infrastructure ----

    @Test
    void anInfrastructureFailureIsNotCountedAndTheNextStepRunsTheCheckAgain() {
        checks.infrastructure().green();
        Answer a = step();
        code("class App { }\n");
        Answer stop = after(a);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("infrastructure");
        assertThat(stop.stop.work).isEqualTo("P1-T1");
        assertThat(stop.stop.options).containsExactly("aisdlc task reset P1-T1");
        assertThat(stop.reason).contains("Could not resolve dependencies");
        FeatureState.Work w = work();
        assertThat(w.failed).as("not counted").isZero();
        assertThat(w.attempts.get(0).result).isEqualTo("infrastructure");
        assertThat(w.attempts.get(0).counted).isFalse();
        assertThat(w.pendingCheck).as("still pending").isNotNull();
        assertThat(w.pendingCheck.get("at")).isEqualTo("precheck");
        assertThat(env.root.resolve(APP)).as("the tree stays as it is").exists();
        assertThat(env.state().run).isNull();
        assertThat(env.state().mechanical).isNull();

        Answer done = step();
        assertThat(done.kind).isEqualTo("done");
        assertThat(checks.requests).hasSize(2);
        assertThat(checks.requests.get(1).attempt()).isEqualTo(1);
        assertThat(work().attempts.get(0).result).isEqualTo("green");
        assertThat(work().attempts.get(0).precheck).isEqualTo("PC-0002");
    }

    @Test
    void taskResetDropsThePendingCheckSavesAndRestoresAndCountsNothing() {
        checks.infrastructure();
        Answer a = step();
        code("class App { }\n");
        after(a);
        String msg = steps.registry().attempts().reset(TestEnv.FEATURE, "P1-T1");
        assertThat(msg).contains("refs/aisdlc/attempts/order-status/P1-T1/1");
        FeatureState.Work w = work();
        assertThat(w.pendingCheck).isNull();
        assertThat(w.failed).isZero();
        assertThat(env.root.resolve(APP)).doesNotExist();
        assertThat(new TreeState(env.root).refExists("refs/aisdlc/attempts/order-status/P1-T1/1")).isTrue();
        assertThat(step().agent.attempt).as("a fresh attempt, nothing counted").isEqualTo(1);
    }

    // ---- A21: the loop checks and commits only on the expected branch, from the attempt's start ----

    @Test
    void anAgentThatSwitchedBranchGetsAStopAndNoPrecheckOrCommit() {
        checks.green();
        Answer a = step();
        code("class App { }\n");
        String planTip = env.git.exec("rev-parse", "aisdlc/order-status/plan").out().trim();
        env.git.checkout("aisdlc/order-status/plan");
        Answer stop = after(a);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.message).contains("aisdlc/order-status/plan").contains(P1);
        assertThat(checks.requests).as("no precheck ran").isEmpty();
        assertThat(env.git.exec("rev-parse", "aisdlc/order-status/plan").out().trim()).as("nothing committed there")
                .isEqualTo(planTip);
        assertThat(work().pendingCheck).as("the check waits").isNotNull();
        env.git.checkout(P1);
        assertThat(step().kind).as("back on the branch, the check goes on").isEqualTo("done");
        assertThat(checks.requests).hasSize(1);
    }

    @Test
    void anAgentThatMovedHeadGetsAStopAndNoPrecheckOrCommit() {
        checks.green();
        String start = env.git.headCommit();
        Answer a = step();
        code("class App { }\n");
        env.git.add(APP);
        String sneaky = env.git.commit("agent's own commit");
        Answer stop = after(a);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.message).contains("HEAD");
        assertThat(checks.requests).as("no precheck ran").isEmpty();
        assertThat(env.git.headCommit()).isEqualTo(sneaky);
        env.git.run("reset", "-q", "--soft", start);
        env.git.run("reset", "-q");
        assertThat(step().kind).isEqualTo("done");
        assertThat(env.git.exec("log", "-1", "--format=%P", "HEAD").out().trim()).isEqualTo(start);
    }

    @Test
    void anAgentThatResetHeadBehindTheStartGetsAStop() {
        env.git.run("commit", "-q", "--allow-empty", "-m", "one more on p1");
        checks.green();
        Answer a = step();
        code("class App { }\n");
        env.git.run("reset", "-q", "--soft", "HEAD~1");
        Answer stop = after(a);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(checks.requests).isEmpty();
    }

    @Test
    void taskResetRefusesADoneTaskAndLeavesTheTree() {
        checks.green();
        Answer a = step();
        code("class App { }\n");
        assertThat(after(a).kind).isEqualTo("done");
        assertThat(work().status).isEqualTo("done");
        String head = env.git.headCommit();
        assertExit(3, () -> steps.registry().attempts().reset(TestEnv.FEATURE, "P1-T1")).hasMessageContaining("done");
        assertThat(env.root.resolve(APP)).as("the committed work stays in the tree").exists();
        assertThat(env.git.headCommit()).isEqualTo(head);
        assertThat(env.state().history).noneMatch(h -> h.event.equals("work.reset"));
    }

    @Test
    void taskResetRefusesOnAnotherBranchAndLeavesTheTree() {
        checks.infrastructure();
        Answer a = step();
        code("class App { }\n");
        after(a);
        env.git.checkout("aisdlc/order-status/plan");
        assertExit(3, () -> steps.registry().attempts().reset(TestEnv.FEATURE, "P1-T1")).hasMessageContaining(P1);
        assertThat(env.root.resolve(APP)).exists();
        assertThat(work().pendingCheck).as("nothing was dropped").isNotNull();
        env.git.checkout(P1);
        assertThat(steps.registry().attempts().reset(TestEnv.FEATURE, "P1-T1")).contains("Reset P1-T1");
    }

    @Test
    void withThePrecheckOutsideTheStepTheDeveloperRunsIt() {
        checks.pending().green();
        Answer a = step();
        code("class App { }\n");
        Answer human = after(a);
        assertThat(human.kind).isEqualTo("human");
        assertThat(human.human.action).isEqualTo("run-precheck");
        assertThat(human.human.command).isEqualTo("aisdlc precheck");
        assertThat(work().pendingCheck).isNotNull();
        assertThat(step().kind).isEqualTo("done");
    }

    // ---- the tests ask ----

    @Test
    void redOnlyBecauseOfSkippedTestsAsksAndAnAcceptanceWithAReasonCountsAsGreen() throws IOException {
        checks.unaccepted("pkg.OrderTest#slow");
        Answer a = step();
        code("class App { }\n");
        Answer ask = after(a);
        assertThat(ask.ask.type).isEqualTo("tests");
        assertThat(ask.ask.detail).contains("skipped: pkg.OrderTest#slow");
        Answer.Choice accept = ask.ask.choice("accept");
        assertThat(accept.needsText()).isTrue();
        String rel = "docs/aisdlc/order-status/choice-" + ask.id + ".txt";
        assertThat(ask.ask.report).endsWith("--choice <value> --text-file " + rel);

        assertExit(2, () -> steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "accept", null))
                .hasMessageContaining("needs a text");
        Files.write(env.root.resolve(rel), "﻿the test needs a database we do not have\r\n".getBytes(StandardCharsets.UTF_8));
        Answer done = steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "accept", Path.of(rel));
        assertThat(done.kind).isEqualTo("done");
        assertThat(env.root.resolve(rel)).as("read and deleted").doesNotExist();
        FeatureState s = env.state();
        assertThat(s.acceptedSkips).hasSize(1);
        assertThat(s.acceptedSkips.get(0).test).isEqualTo("pkg.OrderTest#slow");
        assertThat(s.acceptedSkips.get(0).reason).isEqualTo("the test needs a database we do not have");
        assertThat(s.acceptedSkips.get(0).step).isEqualTo(ask.id);
        assertThat(s.work.get("P1-T1").attempts.get(0).result).isEqualTo("green");
        assertThat(checks.requests).as("no second precheck").hasSize(1);
    }

    @Test
    void aRejectedTestsAskCountsAsRedAndRestores() {
        checks.unaccepted("pkg.OrderTest#slow");
        Answer a = step();
        code("class App { }\n");
        Answer ask = after(a);
        Answer next = steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "reject", null);
        assertThat(next.agent.attempt).isEqualTo(2);
        assertThat(work().failed).isEqualTo(1);
        assertThat(work().attempts.get(0).result).isEqualTo("red");
        assertThat(env.root.resolve(APP)).doesNotExist();
        assertThat(env.state().acceptedSkips).isEmpty();
    }

    // ---- abandon and adopt ----

    @Test
    void abandonSavesTheAttemptRestoresTheTreeAndCountsNothing() {
        Answer a = step();
        code("class App { half done }\n");
        String msg = steps.abandon(TestEnv.FEATURE, false);
        assertThat(msg).contains("does not count");
        TreeState trees = new TreeState(env.root);
        assertThat(trees.refExists("refs/aisdlc/attempts/order-status/P1-T1/1-abandoned")).isTrue();
        assertThat(env.git.exec("show", "refs/aisdlc/attempts/order-status/P1-T1/1-abandoned:" + APP).out()).contains("half done");
        assertThat(env.root.resolve(APP)).doesNotExist();
        FeatureState.Work w = work();
        assertThat(w.failed).isZero();
        assertThat(w.attempts.get(0).result).isEqualTo("abandoned");
        assertThat(w.attempts.get(0).counted).isFalse();
        assertThat(w.pendingCheck).isNull();
        assertThat(env.state().run).isNull();
        Answer again = step();
        assertThat(again.agent.attempt).isEqualTo(1);
        assertThat(work().attempts).hasSize(2);
        assertThat(again.id).isNotEqualTo(a.id);
    }

    @Test
    void anExpiredLeaseCountsAsAbandoned() {
        step();
        code("class App { }\n");
        env.minutes(241);
        Answer again = step();
        assertThat(again.kind).isEqualTo("agent");
        assertThat(work().attempts.get(0).result).isEqualTo("abandoned");
        assertThat(work().failed).isZero();
        assertThat(new TreeState(env.root).refExists("refs/aisdlc/attempts/order-status/P1-T1/1-abandoned")).isTrue();
    }

    @Test
    void adoptKeepsTheTreeAndTheNextStepChecksIt() {
        checks.green();
        step();
        code("class App { }\n");
        String msg = steps.abandon(TestEnv.FEATURE, true);
        assertThat(msg).contains("Kept the agent's work").contains("checks it");
        assertThat(env.root.resolve(APP)).exists();
        assertThat(work().pendingCheck).isNotNull();
        assertThat(checks.requests).isEmpty();
        assertThat(env.state().run).isNull();
        Answer done = step();
        assertThat(done.kind).isEqualTo("done");
        assertThat(work().status).isEqualTo("done");
        assertThat(env.git.exec("show", "HEAD:" + APP).exitCode()).isZero();
    }

    @Test
    void anAbandonedChoiceIsAskedAgain() {
        checks.green();
        Answer a = step();
        TextFiles.write(env.root.resolve("README.md"), "# changed\n");
        Answer ask = after(a);
        steps.abandon(TestEnv.FEATURE, false);
        assertThat(work().pendingCheck.get("at")).isEqualTo("files-ask");
        Answer again = step();
        assertThat(again.ask.type).isEqualTo("files");
        assertThat(again.id).isNotEqualTo(ask.id);
    }

    // ---- uncounted work ----

    @Test
    void uncountedWorkNeverAddsToTheFailures() {
        build.workId = "P1-T1-violations";
        build.kind = "violations";
        build.counted = false;
        build.files = List.of();
        checks.red("violation");
        Answer a = step();
        assertThat(a.agent.of).isNull();
        assertThat(a.agent.attempt).isEqualTo(1);
        code("class App { }\n");
        after(a);
        FeatureState.Work w = env.state().work.get("P1-T1-violations");
        assertThat(w.failed).isZero();
        assertThat(w.attempts.get(0).counted).isFalse();
        assertThat(w.attempts.get(0).result).isEqualTo("red");
        assertThat(checks.requests.get(0).counted()).isFalse();
        assertThat(env.root.resolve(APP)).as("red restores to the start").doesNotExist();
    }

    // ---- small parts ----

    @Test
    void filesGlobsMatchFoldersNamesAndPlainPaths() {
        assertThat(AttemptLoop.matchesAny(List.of("src/main/java/**/status/**"), "src/main/java/a/b/status/X.java")).isTrue();
        assertThat(AttemptLoop.matchesAny(List.of("src/main/java/**/status/**"), "src/main/java/status/X.java")).isTrue();
        assertThat(AttemptLoop.matchesAny(List.of("src/main/java/**/status/**"), "src/test/java/status/X.java")).isFalse();
        assertThat(AttemptLoop.matchesAny(List.of("pom.xml"), "pom.xml")).isTrue();
        assertThat(AttemptLoop.matchesAny(List.of("pom.xml"), "module/pom.xml")).isFalse();
        assertThat(AttemptLoop.matchesAny(List.of("src/test"), "src/test/A.java")).as("a plain folder").isTrue();
        assertThat(AttemptLoop.matchesAny(List.of("src/*.java"), "src/A.java")).isTrue();
        assertThat(AttemptLoop.matchesAny(List.of("src/*.java"), "src/x/A.java")).isFalse();
        assertThat(AttemptLoop.matchesAny(List.of("**/*.yaml"), "docs/aisdlc/contract/x.yaml")).isTrue();
        assertThat(AttemptLoop.matchesAny(List.of("**/*.yaml"), "x.yaml")).isTrue();
    }

    @Test
    void aStepIsRefusedWhileAnotherProcessRunsThePrecheck() throws Exception {
        long live = ProcessHandle.current().parent().map(ProcessHandle::pid).orElseThrow();
        env.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.Mechanical m = new FeatureState.Mechanical();
            m.kind = "precheck";
            m.startedAt = "2026-12-13T09:59:00Z";
            m.pid = live;
            s.mechanical = m;
        });
        assertExit(3, this::step).hasMessageContaining("running since 2026-12-13T09:59:00Z");

        Process p = new ProcessBuilder("git", "--version").redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        p.waitFor();
        long dead = p.pid();
        env.engine.store().update(TestEnv.FEATURE, s -> s.mechanical.pid = dead);
        assertThat(step().kind).as("a dead process's marker is cleared").isEqualTo("agent");
        assertThat(env.state().mechanical).isNull();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("mechanical.cleared"));
    }

    @Test
    void theTokenOfAnAttemptStepIsStoredOnlyAsItsHash() {
        Answer a = step();
        assertThat(env.state().openStep.tokenSha256).isEqualTo(Ids.sha256(a.token));
        assertThat(TextFiles.read(env.root.resolve(".aisdlc/local/order-status.json"))).doesNotContain(a.token);
        assertThat(brief(a)).doesNotContain(a.token);
    }

    /** Every feature has a P1-T1, and a state rebuilt from its files counts from 1 again: neither may hide saved code. */
    @Test
    void savedCodeOfAnEarlierAttemptOfTheSameNumberIsNeverTakenForThisOne() throws Exception {
        TreeState trees = new TreeState(env.root);
        AttemptLoop loop = StepRegistry.standard(env.engine).attempts();
        String first = env.git.headCommit();
        code("class App { int old = 1; }\n");
        String ref = aisdlc.core.Paths.attemptRef(TestEnv.FEATURE, "P1-T1", 1);
        assertThat(loop.saveAndRestore(TestEnv.FEATURE, ref, first, null)).isEqualTo(ref);
        assertThat(aisdlc.core.Paths.attemptRef("other", "P1-T1", 1)).isNotEqualTo(ref);

        TextFiles.write(env.root.resolve("README.md"), "moved on\n");
        env.git.run("add", "README.md");
        env.git.run("commit", "-q", "-m", "moved on");
        String second = env.git.headCommit();
        assertThat(loop.saveAndRestore(TestEnv.FEATURE, ref, second, null)).as("nothing changed").isNull();
        code("class App { int fresh = 2; }\n");
        String now = loop.saveAndRestore(TestEnv.FEATURE, ref, second, null);
        assertThat(now).isEqualTo(ref + "-2");
        assertThat(trees.resolve(now + "^")).isEqualTo(second);
        assertThat(env.git.exec("show", now + ":" + APP).out()).contains("fresh");
        assertThat(env.git.exec("show", ref + ":" + APP).out()).contains("old");
        assertThat(env.root.resolve(APP)).doesNotExist();
    }
}
