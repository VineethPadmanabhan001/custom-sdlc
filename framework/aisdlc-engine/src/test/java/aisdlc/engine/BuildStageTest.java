package aisdlc.engine;

import static aisdlc.engine.BuildFakes.P1;
import static aisdlc.engine.BuildFakes.P2;
import static aisdlc.engine.BuildFakes.PLAN_BRANCH;
import static aisdlc.engine.BuildFakes.SEARCH;
import static aisdlc.engine.BuildFakes.STATUS;
import static aisdlc.engine.BuildFakes.UNKNOWN;
import static aisdlc.engine.BuildFakes.message;
import static aisdlc.engine.BuildFakes.subjects;
import static aisdlc.engine.BuildFakes.work;
import static aisdlc.engine.BuildFakes.write;
import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import aisdlc.plan.PlanDoc;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Stage 8 with the real {@link BuildStage}, a fake builder (the test edits files) and a fake precheck, in a temp git repo
 * (WP19's proof, spec section 18): tasks in order, the phase branch from the one below, the contract-setup task, green
 * with a tick and the exact trailers, escalation and the stop, unchanged and outside-files attempts, the skipped-tests
 * ask, infrastructure stop and resume, the report-mode extra attempt, and red-until.
 */
class BuildStageTest {

    @TempDir
    Path tmp;

    TestEnv env;
    BuildFakes.Checks checks;
    StepEngine steps;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.start();
        checks = new BuildFakes.Checks();
        steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).withCheckRunner(checks));
    }

    Answer step() {
        return steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
    }

    String brief(Answer a) {
        return TextFiles.read(env.briefFile(a));
    }

    PlanDoc plan() {
        return PlanDoc.read(env.featureDir().resolve("plan.md"));
    }

    static String trailers(String agent, String model, String task) {
        return "AI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: " + agent + "\nAI-Model-Configured: " + model
                + "\nAI-Task: " + task + "\nAI-Framework: aisdlc dev";
    }

    // ---- tasks in order, the phase branch, green ----

    @Test
    void tasksRunInPlanOrderOnTheNewPhaseBranchAndAGreenAttemptIsTickedAndCommittedWithTheExactTrailers() {
        BuildFakes.readyForBuild(env, false);
        String planTip = env.git.headCommit();
        checks.green().green();

        Answer a = step();
        // the phase branch is made from the tip of the plan branch, switched to, and recorded for restack
        assertThat(env.git.currentBranch()).isEqualTo(P1);
        FeatureState.Phase p1 = env.state().phaseById("P1");
        assertThat(p1.branch).isEqualTo(P1);
        assertThat(p1.base).isEqualTo(PLAN_BRANCH);
        assertThat(p1.baseCommit).isEqualTo(planTip);
        assertThat(env.state().phases).extracting(p -> p.id).containsExactly("P1", "P2");

        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:builder");
        assertThat(a.agent.role).isEqualTo("builder");
        assertThat(a.agent.work).isEqualTo("P1-T1");
        assertThat(a.agent.attempt).isEqualTo(1);
        assertThat(a.agent.of).isEqualTo(4);
        assertThat(a.progress.phase).isEqualTo("P1");
        assertThat(a.progress.tasksDone).isZero();
        assertThat(a.progress.tasksTotal).isEqualTo(2);
        String brief = brief(a);
        assertThat(brief).doesNotContain("{{")
                .contains("Build task `P1-T1` of feature `order-status`, on branch `" + P1 + "`. This is attempt 1 of 4.")
                .contains("- [ ] P1-T1: Status of a known order\n  - Files: src/main/java/**/status/**")
                .contains("Files you may change: src/main/java/**/status/**, src/test/java/**/status/**")
                .contains("- Requirements it covers: FR-01: The status of a known order is returned.\n")
                .contains("D-001 (Deviations from the contract): Field orderId; the contract has orderNumber")
                .contains("  - Owner: API designers")
                .contains("Operations it implements or tests: getOrderStatus")
                .contains("Tests it must have: OrderStatusContractTest, StatusDerivationTest#shipped")
                .contains("Contract tests are: on")
                .contains("(none: this is the first attempt)");

        // the fake builder writes the code and raises a question in the feature folder
        write(env, STATUS, "class Status { }\n");
        TextFiles.write(env.featureDir().resolve("questions.md"), "# a question the builder raised\n");
        Answer second = after(a);

        String c1 = work(env, "P1-T1").commit;
        assertThat(message(env, c1)).isEqualTo("P1-T1: Status of a known order\n\n"
                + trailers("aisdlc:builder", "claude-sonnet-5.5", "P1-T1"));
        assertThat(BuildFakes.files(env, c1)).containsExactlyInAnyOrder(STATUS, "docs/aisdlc/order-status/plan.md");
        assertThat(env.featureDir().resolve("questions.md")).as("other documents wait for the documents commit").exists();
        PlanDoc.Task t1 = plan().task("P1-T1").orElseThrow();
        assertThat(t1.ticked()).isTrue();
        assertThat(t1.finishedBy()).isEqualTo("aisdlc:builder");
        assertThat(env.git.exec("show", c1 + ":docs/aisdlc/order-status/plan.md").out()).contains("- [x] P1-T1:");
        FeatureState.Work w1 = work(env, "P1-T1");
        assertThat(w1.status).isEqualTo("done");
        assertThat(w1.finishedBy).isEqualTo("aisdlc:builder");
        assertThat(w1.attempts.get(0).result).isEqualTo("green");
        assertThat(env.state().history).anyMatch(h -> h.event.equals("task.done") && "P1-T1".equals(h.detail.get("task")));

        // the next task, in plan order, in the same call
        assertThat(second.kind).isEqualTo("agent");
        assertThat(second.agent.work).isEqualTo("P1-T2");
        assertThat(second.progress.tasksDone).isEqualTo(1);
        assertThat(brief(second)).contains("Requirements it covers: FR-02: An unknown order gives 404.").contains("relies on (build to these):\n\nnone");
        write(env, UNKNOWN, "class Unknown { }\n");
        Answer done = after(second);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("Phase P1 is built");
        assertThat(subjects(env, planTip)).containsExactly("P1-T1: Status of a known order", "P1-T2: Unknown order");
        assertThat(checks.requests).extracting(CheckRunner.CheckRequest::counted).containsExactly(true, true);
        assertThat(env.git.statusPorcelain()).containsExactly("?? docs/aisdlc/order-status/questions.md");
        assertThat(new BuildStage(env.engine).exitCheck(TestEnv.FEATURE, env.state())).isEmpty();
    }

    @Test
    void theNextPhaseBranchesFromThePhaseBelowAndTheExitCheckListsOpenTasks() throws IOException {
        BuildFakes.readyForBuild(env, false);
        assertThat(new BuildStage(env.engine).exitCheck(TestEnv.FEATURE, env.state()))
                .containsExactly("task P1-T1 is not ticked: Status of a known order", "task P1-T2 is not ticked: Unknown order");
        // phase 1 is built and its PR is through; the lifecycle moved to phase 2
        env.git.createAndCheckout(P1, null);
        write(env, STATUS, "class Status { }\n");
        env.git.run("add", "-A");
        env.git.commit("P1 work");
        String p1Tip = env.git.headCommit();
        env.engine.store().update(TestEnv.FEATURE, s -> s.phase = 2);

        checks.green();
        // a dirty tree outside the feature folder: the branch is not made
        write(env, "notes.txt", "mine\n");
        Answer human = step();
        assertThat(human.kind).isEqualTo("human");
        assertThat(human.human.action).isEqualTo("commit-or-stash");
        assertThat(env.git.branchExists(P2)).isFalse();
        Files.delete(env.root.resolve("notes.txt").toAbsolutePath()); // the developer stashes it

        Answer a = step();
        assertThat(env.git.currentBranch()).isEqualTo(P2);
        FeatureState.Phase p2 = env.state().phaseById("P2");
        assertThat(p2.base).isEqualTo(P1);
        assertThat(p2.baseCommit).isEqualTo(p1Tip);
        assertThat(env.git.run("merge-base", P1, P2).out().strip()).isEqualTo(p1Tip);
        assertThat(a.agent.work).isEqualTo("P2-T1");
        assertThat(a.agent.attempt).isEqualTo(1);
        write(env, SEARCH, "class Search { }\n");
        assertThat(after(a).kind).isEqualTo("done");
        assertThat(subjects(env, P1)).containsExactly("P2-T1: Search orders");
    }

    // ---- the contract-setup task (O-7) ----

    @Test
    void theContractSetupTaskIsGeneratedCheckedUncountedAndCommittedWithoutATrailer() throws IOException {
        env.pin();
        TextFiles.write(env.root.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.example</groupId><artifactId>orders</artifactId><version>1</version>
                  <dependencies>
                  </dependencies>
                </project>
                """);
        TextFiles.write(env.root.resolve("src/main/java/com/example/App.java"),
                "package com.example;\n\n@SpringBootApplication\npublic class App { }\n");
        env.git.run("add", "-A");
        env.git.commit("service skeleton and contract");
        BuildFakes.readyForBuild(env, true);
        checks.red("ContractTestBase does not compile").green().green();

        // red: a stop, not counted; the generated files stay for the developer
        Answer stop = step();
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("check-failed");
        assertThat(stop.stop.work).isEqualTo("P1-T0");
        assertThat(stop.stop.options).contains("aisdlc task reset P1-T0", "aisdlc task done P1-T0 --by-hand");
        assertThat(stop.reason).contains("ContractTestBase does not compile").contains("fix them by hand");
        assertThat(checks.requests.get(0).counted()).isFalse();
        assertThat(checks.requests.get(0).workId()).isEqualTo("P1-T0");
        Path props = env.root.resolve("src/test/resources/aisdlc-contract.properties");
        assertThat(props).exists();
        assertThat(TextFiles.read(env.root.resolve("pom.xml"))).contains("swagger-request-validator-core");
        assertThat(work(env, "P1-T0").kind).isEqualTo("contract-setup");
        assertThat(work(env, "P1-T0").failed).isZero();
        assertThat(env.state().mechanical).isNull();

        // the developer fixes it and steps again: the setup is generated again (kept), checked and committed
        String head = env.git.headCommit();
        Answer next = step();
        String setup = work(env, "P1-T0").commit;
        assertThat(env.git.run("rev-parse", setup + "^").out().strip()).isEqualTo(head);
        assertThat(message(env, setup)).isEqualTo("P1-T0: contract-test setup (generated)");
        assertThat(BuildFakes.files(env, setup)).contains("pom.xml", "src/test/resources/aisdlc-contract.properties",
                "docs/aisdlc/order-status/plan.md").anyMatch(f -> f.endsWith("contract/ContractTestBase.java"));
        PlanDoc.Task t0 = plan().task("P1-T0").orElseThrow();
        assertThat(t0.ticked()).isTrue();
        assertThat(work(env, "P1-T0").status).isEqualTo("done");
        assertThat(work(env, "P1-T0").finishedBy).isEqualTo("aisdlc");
        assertThat(work(env, "P1-T0").attempts).isEmpty();
        assertThat(checks.requests).extracting(CheckRunner.CheckRequest::counted).containsExactly(false, false);
        assertThat(env.git.statusPorcelain()).isEmpty();

        // and the stage goes on to the first code task in the same call
        assertThat(next.kind).isEqualTo("agent");
        assertThat(next.agent.work).isEqualTo("P1-T1");
    }

    // ---- escalation, unchanged, the stop, partial ----

    @Test
    void anUnchangedAttemptAndRedsEscalateToBuilderOpusThenStopAndTheDeveloperFinishesItAsPartial() {
        BuildFakes.readyForBuild(env, false);
        checks.red("one").red("two").red("three");

        Answer a = step();
        TextFiles.write(env.featureDir().resolve("notes.md"), "the feature folder does not count\n");
        Answer second = after(a);
        assertThat(work(env, "P1-T1").attempts.get(0).result).isEqualTo("unchanged");
        assertThat(checks.requests).as("no precheck for an unchanged tree (N-1)").isEmpty();
        assertThat(second.agent.attempt).isEqualTo(2);
        assertThat(brief(second)).contains("changed nothing outside the feature folder");

        write(env, STATUS, "class Status { int v = 2; }\n");
        Answer third = after(second);
        assertThat(third.agent.name).isEqualTo("aisdlc:builder-opus");
        assertThat(third.agent.escalated).isTrue();
        assertThat(third.agent.attempt).isEqualTo(3);
        assertThat(env.root.resolve(STATUS)).as("each retry starts clean (R-19)").doesNotExist();
        assertThat(new TreeState(env.root).refExists("refs/aisdlc/attempts/order-status/P1-T1/2")).isTrue();
        assertThat(brief(third)).contains("Precheck PC-0001: red (test): one").contains("+class Status { int v = 2; }");

        write(env, STATUS, "class Status { int v = 3; }\n");
        Answer fourth = after(third);
        assertThat(fourth.agent.name).isEqualTo("aisdlc:builder-opus");
        write(env, STATUS, "class Status { int v = 4; }\n");
        Answer stop = after(fourth);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("attempts-exhausted");
        assertThat(stop.stop.options).containsExactly("aisdlc plan revise --split P1-T1", "aisdlc task done P1-T1 --by-hand");
        assertThat(work(env, "P1-T1").failed).isEqualTo(4);
        assertThat(work(env, "P1-T1").status).isEqualTo("stopped");
        assertThat(step().stop.kind).as("no more attempts (O-50)").isEqualTo("attempts-exhausted");

        // the developer finishes it by hand: a green precheck on the tree, then task done --by-hand
        TaskCommits commits = new TaskCommits(steps.registry());
        write(env, STATUS, "class Status { int v = 5; }\n");
        assertExit(3, () -> commits.byHand(TestEnv.FEATURE, "P1-T1")).hasMessageContaining("no precheck has run");
        checks.greenNow(env);
        TaskCommits.Done d = commits.byHand(TestEnv.FEATURE, "P1-T1");
        String model = work(env, "P1-T1").attempts.get(3).model;
        assertThat(message(env, d.commit())).isEqualTo("P1-T1: Status of a known order\n\nAI-Assisted: partial\n"
                + "AI-Tool: GitHub Copilot\nAI-Agent: aisdlc:builder-opus\nAI-Model-Configured: " + model
                + "\nAI-Task: P1-T1\nAI-Framework: aisdlc dev");
        assertThat(work(env, "P1-T1").status).isEqualTo("partial");
        assertThat(work(env, "P1-T1").finishedBy).isEqualTo("partial");
        assertThat(plan().task("P1-T1").orElseThrow().finishedBy()).isEqualTo("partial");
        assertThat(plan().task("P1-T1").orElseThrow().ticked()).isTrue();
        assertThat(BuildFakes.files(env, d.commit())).contains(STATUS);
        assertThat(step().agent.work).as("the build goes on").isEqualTo("P1-T2");
    }

    // ---- the asks ----

    @Test
    void changesOnlyOutsideTheTasksFilesAskAndAnAcceptedChangeIsCommitted() {
        BuildFakes.readyForBuild(env, false);
        checks.green();
        Answer a = step();
        write(env, "README.md", "# changed by the builder\n");
        Answer ask = after(a);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo("files");
        assertThat(ask.ask.detail).contains("README.md").contains("src/main/java/**/status/**");
        assertThat(checks.requests).isEmpty();

        Answer next = steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "accept", null);
        assertThat(next.agent.work).isEqualTo("P1-T2");
        FeatureState.Work w = work(env, "P1-T1");
        assertThat(w.status).isEqualTo("done");
        assertThat(BuildFakes.files(env, w.commit)).contains("README.md");
    }

    @Test
    void redOnlyBecauseOfASkippedTestAsksAndTheAcceptedSkipLetsTheTaskCommit() throws IOException {
        BuildFakes.readyForBuild(env, false);
        checks.unaccepted("com.example.OrderTest#slow");
        Answer a = step();
        write(env, STATUS, "class Status { }\n");
        Answer ask = after(a);
        assertThat(ask.ask.type).isEqualTo("tests");
        assertThat(ask.ask.detail).contains("skipped: com.example.OrderTest#slow");
        String rel = "docs/aisdlc/order-status/choice-" + ask.id + ".txt";
        Files.write(env.root.resolve(rel), "needs a database we do not have\n".getBytes(StandardCharsets.UTF_8));
        Answer next = steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "accept", Path.of(rel));
        assertThat(next.agent.work).isEqualTo("P1-T2");
        FeatureState s = env.state();
        assertThat(s.acceptedSkips).extracting(k -> k.test).containsExactly("com.example.OrderTest#slow");
        assertThat(s.work.get("P1-T1").status).isEqualTo("done");
        assertThat(message(env, s.work.get("P1-T1").commit)).contains("AI-Assisted: yes");
    }

    // ---- infrastructure ----

    @Test
    void anInfrastructureFailureStopsUncountedAndTheNextStepRunsTheCheckAgain() {
        BuildFakes.readyForBuild(env, false);
        checks.infrastructure().green();
        Answer a = step();
        write(env, STATUS, "class Status { }\n");
        Answer stop = after(a);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("infrastructure");
        assertThat(stop.stop.options).containsExactly("aisdlc task reset P1-T1");
        assertThat(work(env, "P1-T1").failed).isZero();
        assertThat(env.root.resolve(STATUS)).exists();

        Answer next = step();
        assertThat(next.agent.work).isEqualTo("P1-T2");
        FeatureState.Work w = work(env, "P1-T1");
        assertThat(w.status).isEqualTo("done");
        assertThat(w.attempts).hasSize(1);
        assertThat(w.attempts.get(0).precheck).isEqualTo("PC-0002");
        assertThat(checks.requests).hasSize(2);
    }

    // ---- report mode (N-22, O-28) ----

    @Test
    void reportModeViolationsOpenOneUncountedExtraAttemptThatRestoresWhenRedAndCommitsWhenGreen() throws IOException {
        Engine report = BuildFakes.withContractTests(env, tmp, "report");
        steps = new StepEngine(report, StepRegistry.standard(report).withCheckRunner(checks));
        env.pin();
        env.git.run("add", "-A");
        env.git.commit("contract");
        BuildFakes.readyForBuild(env, false);
        String op = "GET /v1/orders/{orderNumber}/status";
        TaskCommits.Violation onTask = new TaskCommits.Violation(op, 200, "com.example.StatusTest#known", "missing field orderId");
        TaskCommits.Violation elsewhere = new TaskCommits.Violation("POST /v1/orders", 201, null, "not this task's");
        checks.green(onTask, elsewhere).red("still a violation").green(onTask).green();

        Answer a = step();
        write(env, STATUS, "class Status { }\n");
        Answer extra = after(a);
        String taskCommit = work(env, "P1-T1").commit;
        assertThat(extra.kind).isEqualTo("agent");
        assertThat(extra.agent.work).isEqualTo("P1-T1-violations");
        assertThat(extra.agent.attempt).isEqualTo(1);
        assertThat(extra.agent.of).isNull();
        assertThat(extra.message).contains("not counted");
        assertThat(brief(extra)).contains("Contract tests are: report")
                .contains("- " + op + " -> 200 (com.example.StatusTest#known): missing field orderId")
                .doesNotContain("not this task's");
        FeatureState.Work v = work(env, "P1-T1-violations");
        assertThat(v.kind).isEqualTo("violations");
        assertThat(v.startCommit).isEqualTo(taskCommit);

        // red: restored to the task commit, never counted, and the build goes on
        write(env, STATUS, "class Status { String orderId; }\n");
        Answer second = after(extra);
        v = work(env, "P1-T1-violations");
        assertThat(v.failed).isZero();
        assertThat(v.status).isEqualTo("stopped");
        assertThat(v.attempts.get(0).result).isEqualTo("red");
        assertThat(v.attempts.get(0).counted).isFalse();
        assertThat(checks.requests.get(1).counted()).isFalse();
        assertThat(env.git.headCommit()).isEqualTo(taskCommit);
        assertThat(TextFiles.read(env.root.resolve(STATUS))).isEqualTo("class Status { }\n");
        assertThat(second.agent.work).isEqualTo("P1-T2");

        // P1-T2 names the operation as METHOD /path: its extra attempt is green and committed on its own
        write(env, UNKNOWN, "class Unknown { }\n");
        Answer extra2 = after(second);
        assertThat(extra2.agent.work).isEqualTo("P1-T2-violations");
        write(env, UNKNOWN, "class Unknown { String orderId; }\n");
        Answer done = after(extra2);
        assertThat(done.kind).isEqualTo("done");
        FeatureState.Work v2 = work(env, "P1-T2-violations");
        assertThat(v2.status).isEqualTo("done");
        assertThat(message(env, v2.commit)).isEqualTo("P1-T2: contract violations\n\n"
                + trailers("aisdlc:builder", "claude-sonnet-5.5", "P1-T2-violations"));
        assertThat(subjects(env, PLAN_BRANCH)).containsExactly("P1-T1: Status of a known order", "P1-T2: Unknown order",
                "P1-T2: contract violations");
    }

    // ---- A5: a tick the jar did not make ----

    @Test
    void aTickTheJarDidNotMakeStopsTheNextStepAsAHandEditAndFailsTheExitCheck() throws IOException {
        BuildFakes.readyForBuild(env, false);
        Path planFile = env.featureDir().resolve("plan.md");
        TextFiles.write(planFile, TextFiles.read(planFile).replace("- [ ] P1-T2:", "- [x] P1-T2:"));
        env.git.run("add", "-A", "--", "docs");
        env.git.commit("the planner ticked P1-T2");
        Answer stop = step();
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("hand-edit");
        assertThat(stop.message).contains("P1-T2");
        assertThat(new BuildStage(env.engine).exitCheck(TestEnv.FEATURE, env.state()))
                .anyMatch(f -> f.contains("P1-T2") && f.contains("only the jar ticks"));

        TextFiles.write(planFile, TextFiles.read(planFile).replace("- [x] P1-T2:", "- [ ] P1-T2:"));
        env.git.run("add", "-A", "--", "docs");
        env.git.commit("untick P1-T2");
        checks.green();
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.work).isEqualTo("P1-T1");
    }

    // ---- A7: a tick whose commit fails is undone ----

    @Test
    void aTickWhoseCommitFailsIsUndoneAndTheNextStepCommitsIt() throws IOException {
        BuildFakes.readyForBuild(env, false);
        checks.green().green();
        Answer a = step();
        write(env, STATUS, "class Status { }\n");
        Path hook = env.root.resolve(".git/hooks/pre-commit");
        TextFiles.write(hook, "#!/bin/sh\necho refused by a hook >&2\nexit 1\n");
        hook.toFile().setExecutable(true);
        String head = env.git.headCommit();
        assertExit(4, () -> after(a)).hasMessageContaining("refused by a hook");
        assertThat(plan().task("P1-T1").orElseThrow().ticked()).as("the tick is undone").isFalse();
        assertThat(env.git.exec("diff", "--cached", "--name-only").out()).doesNotContain("plan.md");
        assertThat(env.git.headCommit()).isEqualTo(head);
        Files.delete(hook);
        step();
        assertThat(work(env, "P1-T1").commit).isNotNull();
        assertThat(plan().task("P1-T1").orElseThrow().ticked()).isTrue();
    }

    @Test
    void aTaskTitleWithQuotesIsCommitted() throws IOException {
        BuildFakes.readyForBuild(env, false);
        Path planFile = env.featureDir().resolve("plan.md");
        TextFiles.write(planFile, TextFiles.read(planFile).replace("P1-T1: Status of a known order",
                "P1-T1: Return \"not found\" for an unknown order"));
        env.git.run("add", "-A", "--", "docs");
        env.git.commit("quoted title");
        checks.green().green();
        Answer a = step();
        write(env, STATUS, "class Status { }\n");
        after(a);
        assertThat(message(env, work(env, "P1-T1").commit)).startsWith("P1-T1: Return \"not found\" for an unknown order\n");
    }

    // ---- coverage in the exit check (N-17, O-35) ----

    @Test
    void coverageGapsOfThePhasesOperationsFailTheExitCheckOnlyWhenCoverageIsBlocking() throws IOException {
        env.pin();
        env.git.run("add", "-A");
        env.git.commit("contract");
        BuildFakes.readyForBuild(env, false);
        aisdlc.build.PrecheckResult r = new aisdlc.build.PrecheckResult();
        r.id = "PC-0001";
        r.at = "2026-12-13T10:00:00Z";
        r.feature = TestEnv.FEATURE;
        r.branch = P1;
        r.treeHash = "x";
        r.result = "green";
        r.contract.mode = "on";
        r.contract.uncoveredOperations = List.of("GET /v1/orders/{orderNumber}/status", "POST /v1/orders");
        r.contract.uncoveredResponses = List.of("GET /v1/orders/{orderNumber}/status 404", "POST /v1/orders 400");
        new aisdlc.build.BuildStore(env.engine.paths()).write(r);
        BuildStage stage = new BuildStage(env.engine);
        assertThat(stage.exitCheck(TestEnv.FEATURE, env.state())).noneMatch(x -> x.contains("coverage"));

        env.config("checks:\n  coverage:\n    blocking: true\n");
        assertThat(stage.exitCheck(TestEnv.FEATURE, env.state())).filteredOn(x -> x.contains("coverage")).containsExactly(
                "contract coverage: no contract test calls GET /v1/orders/{orderNumber}/status (PC-0001)",
                "contract coverage: no contract test gets the response GET /v1/orders/{orderNumber}/status 404 (PC-0001)");
        env.engine.store().update(TestEnv.FEATURE, s -> s.phase = 2);
        assertThat(stage.exitCheck(TestEnv.FEATURE, env.state())).filteredOn(x -> x.contains("coverage"))
                .containsExactly("contract coverage: no green precheck on " + P2 + " to read the coverage from");
    }

    @Test
    void coverageBlockingTrueRefusesTheAdvanceEvenWithAnOverrideAndFalseLetsAnOverrideThrough() throws IOException {
        env.pin();
        env.git.run("add", "-A");
        env.git.commit("contract");
        BuildFakes.readyForBuild(env, false);
        aisdlc.build.PrecheckResult r = new aisdlc.build.PrecheckResult();
        r.id = "PC-0001";
        r.at = "2026-12-13T10:00:00Z";
        r.feature = TestEnv.FEATURE;
        r.branch = P1;
        r.treeHash = "x";
        r.result = "green";
        r.contract.mode = "on";
        r.contract.uncoveredOperations = List.of("GET /v1/orders/{orderNumber}/status");
        new aisdlc.build.BuildStore(env.engine.paths()).write(r);

        env.config("checks:\n  coverage:\n    blocking: true\n");
        Lifecycle.Moved blocked = env.lifecycle.advance(TestEnv.FEATURE, "ship it anyway");
        assertThat(blocked.status()).isEqualTo("blocked");
        assertThat(blocked.failures()).anyMatch(f -> f.startsWith("contract coverage:"));
        assertThat(env.state().stage).isEqualTo(8);
        assertThat(env.state().overrides).isEmpty();

        env.config("checks:\n  coverage:\n    blocking: false\n");
        Lifecycle.Moved moved = env.lifecycle.advance(TestEnv.FEATURE, "tasks are done by hand");
        assertThat(moved.ok()).as("unticked tasks need only an override").isTrue();
        assertThat(env.state().stage).isEqualTo(9);
    }

    // ---- red until (N-19) ----

    @Test
    void theRedUntilTaskRunsFirstWithTheCauseInItsBriefAndIsClearedWhenDone() {
        BuildFakes.readyForBuild(env, false);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.contract = new FeatureState.ContractRef();
            s.contract.redUntil = new FeatureState.RedUntil();
            s.contract.redUntil.task = "P1-T2";
            s.contract.redUntil.since = "2026-12-13T09:30:00Z";
            s.contract.redUntil.reason = "late answer GQ-009";
        });
        checks.green();
        Answer a = step();
        assertThat(a.agent.work).isEqualTo("P1-T2");
        assertThat(brief(a)).contains("The contract changed (late answer GQ-009), since 2026-12-13T09:30:00Z. The contract "
                + "tests are red until P1-T2 is done.");
        write(env, UNKNOWN, "class Unknown { }\n");
        Answer next = after(a);
        assertThat(env.state().contract.redUntil).isNull();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("contract.red-until.cleared"));
        assertThat(next.agent.work).isEqualTo("P1-T1");
    }

    // ---- quick mode ----

    @Test
    void quickModeBuildsOnThePlanBranchWithoutAPhaseBranch() {
        env.engine.store().update(TestEnv.FEATURE, s -> s.mode = FeatureState.MODE_QUICK);
        BuildFakes.readyForBuild(env, false);
        checks.green();
        Answer a = step();
        assertThat(env.git.currentBranch()).isEqualTo(PLAN_BRANCH);
        assertThat(env.git.branchExists(P1)).isFalse();
        write(env, STATUS, "class Status { }\n");
        assertThat(after(a).agent.work).isEqualTo("P1-T2");
        assertThat(env.git.run("log", "-1", "--format=%s").out().strip()).isEqualTo("P1-T1: Status of a known order");
    }

    // ---- small parts ----

    @Test
    void operationEntriesAreNormalisedAndATaskBlockIsItsOwnLines() {
        assertThat(BuildStage.normalize("get /v1/orders")).isEqualTo("GET /v1/orders");
        assertThat(BuildStage.normalize(" getOrderStatus ")).isEqualTo("getOrderStatus");
        PlanDoc doc = PlanDoc.parse(BuildFakes.plan(false).replace("\n", "\r\n"));
        assertThat(BuildStage.block(doc, doc.task("P1-T2").orElseThrow())).isEqualTo("- [ ] P1-T2: Unknown order\n"
                + "  - Files: src/main/java/**/status/**\n  - Requirements: FR-02\n  - Relies on: none\n"
                + "  - Operations: GET /v1/orders/{orderNumber}/status\n  - Tests: UnknownOrderTest");
        FeatureState s = new FeatureState();
        s.contract = new FeatureState.ContractRef();
        s.contract.redUntil = new FeatureState.RedUntil();
        s.contract.redUntil.task = "P1-T2";
        assertThat(BuildStage.nextTask(doc.phase(1).orElseThrow(), s).id()).isEqualTo("P1-T2");
        s.contract.redUntil.task = "P2-T1";
        assertThat(BuildStage.nextTask(doc.phase(1).orElseThrow(), s).id()).as("not in this phase").isEqualTo("P1-T1");
        assertThat(List.of(doc.phase(2).orElseThrow().tasks().get(0).id())).containsExactly("P2-T1");
    }
}
