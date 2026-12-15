package aisdlc.engine;

import static aisdlc.engine.BuildFakes.STATUS;
import static aisdlc.engine.BuildFakes.work;
import static aisdlc.engine.BuildFakes.write;
import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckResult;
import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanDoc;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The task-tests check (WP41, the 1b eval's finding): after a green precheck in a task attempt, every test the task
 * names must have passed in it, or the attempt is red, kind {@code task-tests}: counted, saved and restored, the task not
 * ticked, and the next brief names the tests. Fixes, {@code Tests: none} and {@code task done --by-hand} are not checked;
 * {@code task done} without it is.
 */
class TaskTestsCheckTest {

    @TempDir
    Path tmp;

    // ---- the eval's case, with the real precheck runner ----

    static final String OMS_CLIENT = "src/main/java/com/example/orders/oms/OmsClient.java";
    static final String OMS_TEST = "src/test/java/com/example/orders/oms/OmsClientTest.java";
    static final String APP_YML = "src/main/resources/application.yml";

    /** The eval's P1-T2, as the planner wrote it: a client, its settings, and the test it must have. */
    static final String OMS_PLAN = """
            # Plan: order-status

            ## Approach

            - Option A: one client class.
            - Chosen: A, because it is small.

            ## Phases

            ### P1: The OMS client

            - [ ] P1-T1: OMS client with timeout and the order lookup
              - Files: src/main/java/com/example/orders/oms/**, src/main/resources/application*.yml, src/test/java/com/example/orders/oms/**
              - Requirements: FR-01
              - Relies on: none
              - Tests: OmsClientTest

            ## Deviations

            None.

            ## Risks

            - None known.

            ## Deferred and waived

            None.

            ## Revision log

            None.
            """;

    /**
     * A fake Maven that builds green and reports one passing test ({@code works}) for every {@code *Test.java} under
     * {@code src/test/java}: what the eval's precheck saw, where the old tests still passed.
     */
    static final class TreeMaven implements ProcessRunner {
        final Path root;
        int runs;

        TreeMaven(Path root) {
            this.root = root;
        }

        @Override
        public Result run(Request req) {
            runs++;
            List<String> classes = new ArrayList<>();
            Path tests = root.resolve("src/test/java");
            if (Files.isDirectory(tests)) {
                try (Stream<Path> s = Files.walk(tests)) {
                    s.filter(p -> p.getFileName().toString().endsWith("Test.java")).sorted().forEach(p -> {
                        String rel = tests.relativize(p).toString().replace('\\', '/');
                        classes.add(rel.substring(0, rel.length() - ".java".length()).replace('/', '.'));
                    });
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
            Path reports = root.resolve("target/surefire-reports");
            if (Files.isDirectory(reports)) {
                try (Stream<Path> s = Files.walk(reports)) {
                    s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
            StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuite name=\"all\" tests=\""
                    + classes.size() + "\">\n");
            for (String c : classes) {
                x.append("  <testcase name=\"works\" classname=\"").append(c).append("\" time=\"0.01\"/>\n");
            }
            x.append("</testsuite>\n");
            TextFiles.write(reports.resolve("TEST-all.xml"), x.toString());
            String log = "[INFO] --- compiler:3.14.0:compile (default-compile) @ orders ---\n[INFO] Tests run: " + classes.size()
                    + ", Failures: 0, Errors: 0, Skipped: 0\n[INFO] BUILD SUCCESS\n";
            if (req.logFile() != null) {
                TextFiles.write(req.logFile(), log);
            }
            return Result.of(0, log);
        }
    }

    @Test
    void theEvalsCaseABuilderThatChangesOnlyAListedResourceFileWithAGreenPrecheckIsRedAndTheTaskIsNotTicked()
            throws IOException {
        TestEnv env = new TestEnv(tmp, true); // real time: Surefire reports count only when newer than the run
        SampleStory.service(env, tmp);
        // the service's old test, which still passes after the attempt
        TextFiles.write(env.root.resolve("src/test/java/com/example/AppTest.java"), "class AppTest { }\n");
        env.git.run("add", "-A");
        env.git.commit("the app's test");
        env.start();
        TextFiles.write(env.featureDir().resolve("plan.md"), OMS_PLAN);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), BuildFakes.CLARIFICATIONS);
        env.git.run("add", "-A", "--", "docs");
        env.git.commit("order-status: documents");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
        });
        TreeMaven maven = new TreeMaven(env.root);
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine)
                .withCheckRunner(new PrecheckCheckRunner(env.engine, maven)));

        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.agent.work).isEqualTo("P1-T1");
        String start = env.git.headCommit();
        assertThat(TextFiles.read(env.briefFile(a))).contains("Tests it must have: OmsClientTest")
                .contains("a test the task must have (listed above) did not run and pass")
                .contains("aisdlc mkdir <folder>");

        // the builder could not make the test's folder: it wrote only application.yml and said it could not finish
        write(env, APP_YML, "oms:\n  timeout: 2s\n");
        Answer next = steps.after(TestEnv.FEATURE, a.id, a.token, null, false);

        // the precheck itself was green: the old test passed
        PrecheckResult pc = new BuildStore(env.engine.paths()).precheck(TestEnv.FEATURE, "PC-0001").orElseThrow();
        assertThat(pc.green()).isTrue();
        assertThat(pc.tests.passed).containsExactly("com.example.AppTest#works");
        assertThat(maven.runs).isEqualTo(1);

        // but the attempt is red, kind task-tests: counted, saved, restored; nothing ticked or committed
        FeatureState.Work w = work(env, "P1-T1");
        assertThat(w.failed).isEqualTo(1);
        assertThat(w.status).isEqualTo("open");
        FeatureState.Attempt first = w.attempts.get(0);
        assertThat(first.result).isEqualTo("red");
        assertThat(first.counted).isTrue();
        assertThat(first.precheck).isEqualTo("PC-0001");
        assertThat(first.summary).isEqualTo("red (task-tests): the precheck PC-0001 was green, but these tests the task names "
                + "did not run: OmsClientTest");
        assertThat(first.ref).isEqualTo("refs/aisdlc/attempts/order-status/P1-T1/1");
        assertThat(env.git.exec("show", first.ref + ":" + APP_YML).out()).contains("timeout: 2s");
        assertThat(env.root.resolve(APP_YML)).as("the tree is restored").doesNotExist();
        assertThat(env.git.headCommit()).as("nothing was committed").isEqualTo(start);
        assertThat(PlanDoc.read(env.featureDir().resolve("plan.md")).task("P1-T1").orElseThrow().ticked()).isFalse();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("attempt.failed") && "task-tests".equals(h.detail.get("kind"))
                && List.of("OmsClientTest").equals(h.detail.get("missingTests")) && "PC-0001".equals(h.detail.get("precheck")));
        // where the kinds of failed attempts show: the audit report's attempts table; status and the measures count it
        assertThat(new aisdlc.report.AuditReport(new PrSteps(env.engine).reportEnv()).render(TestEnv.FEATURE, BuildFakes.P1))
                .contains("red (task-tests): the precheck PC-0001 was green, but these tests the task names did not run: "
                        + "OmsClientTest");
        assertThat(new StatusService(env.engine).report(TestEnv.FEATURE).lines()).as("the next attempt is issued already")
                .anyMatch(l -> l.contains("Work P1-T1: open, 2 attempt(s), 1 failed"));
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) new aisdlc.report.Measures(new PrSteps(env.engine).reportEnv())
                .compute(TestEnv.FEATURE).get("counts");
        assertThat(counts.get("failedAttempts")).isEqualTo(1);

        // the next attempt's brief says which tests did not run, and that the builder must write them as the plan says
        assertThat(next.kind).isEqualTo("agent");
        assertThat(next.agent.attempt).isEqualTo(2);
        String brief = TextFiles.read(env.briefFile(next));
        assertThat(brief).contains("Attempt 1 by aisdlc:builder (claude-sonnet-5.5): red.")
                .contains("Summary: red (task-tests): the precheck PC-0001 was green, but these tests the task names did not "
                        + "run: OmsClientTest")
                .contains("The precheck was green, but the task is not done: these tests the task names did not run: "
                        + "OmsClientTest. Write them as the plan says")
                .contains("application.yml").doesNotContain("{{");

        // a builder that writes the named test gives green: ticked and committed
        write(env, OMS_CLIENT, "package com.example.orders.oms;\n\nclass OmsClient { }\n");
        write(env, OMS_TEST, "package com.example.orders.oms;\n\nclass OmsClientTest { }\n");
        Answer done = steps.after(TestEnv.FEATURE, next.id, next.token, null, false);
        assertThat(done.kind).as(done.message).isEqualTo("done");
        FeatureState.Work after = work(env, "P1-T1");
        assertThat(after.status).isEqualTo("done");
        assertThat(after.failed).isEqualTo(1);
        assertThat(after.attempts.get(1).result).isEqualTo("green");
        assertThat(PlanDoc.read(env.featureDir().resolve("plan.md")).task("P1-T1").orElseThrow().ticked()).isTrue();
        assertThat(BuildFakes.files(env, after.commit)).contains(OMS_TEST, OMS_CLIENT);
        PrecheckResult pc2 = new BuildStore(env.engine.paths()).precheck(TestEnv.FEATURE, after.attempts.get(1).precheck)
                .orElseThrow();
        assertThat(pc2.tests.passed).contains("com.example.orders.oms.OmsClientTest#works");
    }

    // ---- with a fake precheck ----

    /** BuildFakes' plan, phase P1: P1-T1 names OrderStatusContractTest and StatusDerivationTest#shipped. */
    record Fx(TestEnv env, BuildFakes.Checks checks, StepEngine steps) {
        Answer step() {
            return steps.step(TestEnv.FEATURE, "cli", false);
        }

        Answer after(Answer a) {
            return steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
        }
    }

    Fx fx(String plan) throws IOException {
        TestEnv env = new TestEnv(tmp);
        env.start();
        BuildFakes.readyForBuild(env, false);
        if (plan != null) {
            TextFiles.write(env.featureDir().resolve("plan.md"), plan);
            env.git.run("add", "-A", "--", "docs");
            env.git.commit("order-status: plan");
        }
        BuildFakes.Checks checks = new BuildFakes.Checks();
        return new Fx(env, checks, new StepEngine(env.engine, StepRegistry.standard(env.engine).withCheckRunner(checks)));
    }

    static final String CONTRACT_TEST = "com.example.status.OrderStatusContractTest#knownOrder";
    static final String SHIPPED = "com.example.status.StatusDerivationTest#shipped";

    @Test
    void everyNamedTestMustPassAndOneMissingEntryIsEnough() throws IOException {
        Fx f = fx(null);
        Answer a = f.step();
        write(f.env, STATUS, "class Status { }\n");
        // the contract test ran, the method StatusDerivationTest#shipped did not (only another method of its class)
        f.checks.greenPassing(CONTRACT_TEST, "com.example.status.StatusDerivationTest#delivered");
        Answer second = f.after(a);
        assertThat(second.kind).isEqualTo("agent");
        FeatureState.Work w = work(f.env, "P1-T1");
        assertThat(w.failed).isEqualTo(1);
        assertThat(w.attempts.get(0).summary).endsWith("did not run: StatusDerivationTest#shipped");

        write(f.env, STATUS, "class Status { int v; }\n");
        f.checks.greenPassing(CONTRACT_TEST, SHIPPED + "(String)[1]");
        Answer third = f.after(second);
        assertThat(third.agent.work).as("P1-T1 is done; the next task").isEqualTo("P1-T2");
        assertThat(work(f.env, "P1-T1").status).isEqualTo("done");
        assertThat(work(f.env, "P1-T1").attempts.get(1).result).isEqualTo("green");
    }

    @Test
    void fourTaskTestsFailuresEscalateAndStopWithTheUsualOptionsAndByHandIsNotChecked() throws IOException {
        Fx f = fx(null);
        Answer a = f.step();
        for (int i = 1; i <= 4; i++) {
            assertThat(a.agent.attempt).isEqualTo(i);
            assertThat(a.agent.name).isEqualTo(i <= 2 ? "aisdlc:builder" : "aisdlc:builder-opus");
            write(f.env, STATUS, "class Status { int v" + i + "; }\n");
            f.checks.greenPassing("com.example.SomethingElseTest#works");
            a = f.after(a);
        }
        assertThat(a.kind).isEqualTo("stop");
        assertThat(a.stop.kind).isEqualTo("attempts-exhausted");
        assertThat(a.stop.options).containsExactly("aisdlc plan revise --split P1-T1", "aisdlc task done P1-T1 --by-hand");
        assertThat(work(f.env, "P1-T1").attempts).allSatisfy(x -> assertThat(x.summary).startsWith("red (task-tests): "));

        // the developer finishes it by hand: the human's call, not checked against the named tests
        write(f.env, STATUS, "class Status { int byHand; }\n");
        f.checks.greenNow(f.env);
        TaskCommits.Done d = new TaskCommits(StepRegistry.standard(f.env.engine).withCheckRunner(f.checks))
                .byHand(TestEnv.FEATURE, "P1-T1");
        assertThat(d.status()).isEqualTo("partial");
        assertThat(PlanDoc.read(f.env.featureDir().resolve("plan.md")).task("P1-T1").orElseThrow().ticked()).isTrue();
    }

    @Test
    void taskDoneWithoutByHandIsRefusedUntilTheNamedTestsRan() throws IOException {
        Fx f = fx(null);
        Answer a = f.step();
        write(f.env, STATUS, "class Status { }\n");
        f.steps.abandon(TestEnv.FEATURE, true); // adopted: the check is pending
        TaskCommits commits = new TaskCommits(StepRegistry.standard(f.env.engine).withCheckRunner(f.checks));
        // the developer's own precheck of the tree: green, but only the contract test ran
        f.checks.greenPassing(CONTRACT_TEST);
        f.checks.run(new CheckRunner.CheckRequest(TestEnv.FEATURE, "P1-T1", 1, a.id, null,
                new aisdlc.core.TreeState(f.env.root).hash(TestEnv.FEATURE), false));
        assertExit(3, () -> commits.done(TestEnv.FEATURE, "P1-T1"))
                .hasMessageContaining("these tests P1-T1 names did not run: StatusDerivationTest#shipped")
                .hasMessageContaining("aisdlc task done P1-T1 --by-hand");
        assertThat(work(f.env, "P1-T1").pendingCheck).as("nothing changed").isNotNull();

        f.checks.greenPassing(CONTRACT_TEST, SHIPPED);
        write(f.env, STATUS, "class Status { int v; }\n");
        f.checks.run(new CheckRunner.CheckRequest(TestEnv.FEATURE, "P1-T1", 1, a.id, null,
                new aisdlc.core.TreeState(f.env.root).hash(TestEnv.FEATURE), false));
        TaskCommits.Done d = commits.done(TestEnv.FEATURE, "P1-T1");
        assertThat(d.status()).isEqualTo("done");
    }

    @Test
    void anAcceptedSkipOfTheNamedTestStillFailsTheCheckTheTestDidNotRun() throws IOException {
        Fx f = fx(null);
        Answer a = f.step();
        write(f.env, STATUS, "class Status { }\n");
        f.checks.unacceptedPassing(List.of(CONTRACT_TEST), SHIPPED);
        Answer ask = f.after(a);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo("tests");
        String rel = "docs/aisdlc/order-status/choice-" + ask.id + ".txt";
        TextFiles.write(f.env.root.resolve(rel), "it needs a database\n");
        Answer next = f.steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "accept", Path.of(rel));
        assertThat(next.kind).isEqualTo("agent");
        assertThat(next.agent.attempt).isEqualTo(2);
        FeatureState.Attempt first = work(f.env, "P1-T1").attempts.get(0);
        assertThat(first.result).isEqualTo("red");
        assertThat(first.summary).startsWith("red (task-tests): ").endsWith("did not run: StatusDerivationTest#shipped");
        assertThat(f.env.state().acceptedSkips).extracting(s -> s.test).containsExactly(SHIPPED);
    }

    @Test
    void aTaskWithTestsNoneIsNotChecked() throws IOException {
        Fx f = fx(BuildFakes.plan(false).replace("  - Tests: OrderStatusContractTest, StatusDerivationTest#shipped\n",
                "  - Tests: none\n"));
        Answer a = f.step();
        write(f.env, STATUS, "class Status { }\n");
        f.checks.greenPassing();
        Answer next = f.after(a);
        assertThat(next.agent.work).isEqualTo("P1-T2");
        assertThat(work(f.env, "P1-T1").status).isEqualTo("done");
    }

    @Test
    void aFixAttemptIsNotChecked() throws IOException {
        ReviewFixture fx = new ReviewFixture(tmp.resolve("fix"), "review:\n  maxRounds: 1\n");
        Answer r1 = fx.step();
        fx.proven("blocking", "Unknown order gives 500", "OrderStatusContractTest#unknownOrder");
        Answer fix = fx.after(r1);
        assertThat(fix.agent.work).isEqualTo("P1-review");
        fx.fixCode("class App { int x; }\n");
        fx.checks.then(r -> CheckRunner.CheckResult.green("PC-0101", r.treeHash()).withPassed(List.of()));
        fx.tests.green();
        assertThat(fx.after(fix).kind).isEqualTo("done");
        assertThat(fx.lastCommitMessage()).startsWith("P1: review fixes, round 1");
        assertThat(fx.state().work.get("P1-review").attempts.get(0).result).isEqualTo("green");
    }

    @Test
    void theRealRunnerReportsThePassedTestsOfAResultFile() throws IOException {
        TestEnv env = new TestEnv(tmp);
        env.start();
        PrecheckResult r = new PrecheckResult();
        r.id = "PC-0001";
        r.at = "2026-12-13T10:00:00Z";
        r.feature = TestEnv.FEATURE;
        r.treeHash = "abc";
        r.result = PrecheckResult.GREEN;
        r.tests.passed = new ArrayList<>(List.of(CONTRACT_TEST, SHIPPED));
        new BuildStore(env.engine.paths()).write(r);
        CheckRunner.CheckResult c = new PrecheckCheckRunner(env.engine).find(TestEnv.FEATURE, "PC-0001").orElseThrow();
        assertThat(c.passed()).containsExactly(CONTRACT_TEST, SHIPPED);
        assertThat(c.asReused().passed()).containsExactly(CONTRACT_TEST, SHIPPED);
        assertThat(CheckRunner.CheckResult.green("PC-0002", "abc").passed()).as("a fake that cannot tell").isNull();
    }
}
