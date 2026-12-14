package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.cli.PrecheckCommand;
import aisdlc.build.cli.TestCommand;
import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** {@code precheck} and {@code test} through Picocli, with a scripted Maven and a real state file. */
class CommandsTest {

    static final String F = Fixtures.FEATURE;

    @TempDir
    static Path shared;

    static Fixtures.SharedRepo sr;
    Path repo;
    Paths paths;
    Fixtures.FakeMaven maven;
    StateStore store;
    String out;
    String err;

    @BeforeAll
    static void createRepo() throws Exception {
        sr = new Fixtures.SharedRepo(shared.resolve("svc"), false);
    }

    @BeforeEach
    void setUp() throws Exception {
        sr.reset();
        // the commands pick the wrapper name from the OS they run on: the fixture repo has both scripts
        repo = sr.dir;
        paths = new Paths(repo);
        maven = new Fixtures.FakeMaven();
        store = new StateStore(repo, Clock.system());
        store.create(FeatureState.create(F, "full", Clock.system()));
    }

    private int exec(Object command, String... args) {
        CommandLine cl = new CommandLine(command);
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        cl.setOut(new PrintWriter(o));
        cl.setErr(new PrintWriter(e));
        cl.setExecutionExceptionHandler((ex, c, parsed) -> {
            if (ex instanceof AisdlcException a) {
                c.getErr().print(a.getMessage() + "\n");
                c.getErr().flush();
                return a.exitCode();
            }
            throw ex;
        });
        List<String> all = new ArrayList<>(Arrays.asList(args));
        all.addAll(List.of("--repo", repo.toString()));
        int code = cl.execute(all.toArray(new String[0]));
        out = o.toString();
        err = e.toString();
        return code;
    }

    private int precheck(String... args) {
        return exec(new PrecheckCommand(maven, Clock.system(), p -> Fixtures.config(p)), args);
    }

    private int test(String... args) {
        return exec(new TestCommand(maven, Clock.system(), p -> Fixtures.config(p)), args);
    }

    private static Consumer<ProcessRunner.Request> report(String cls, String... cases) {
        return r -> {
            try {
                Fixtures.report(sr.dir, "", cls, cases);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        };
    }

    private List<String> lines() {
        return out.lines().toList();
    }

    // ---- precheck ----

    @Test
    void aGreenPrecheckExitsZeroPrintsTheSummaryAndIndexesTheResult() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a", "b"));
        assertThat(precheck()).as(err).isZero();
        assertThat(lines().get(0)).isEqualTo("precheck PC-0001: GREEN - 2 tests run, 0 failed, 0 skipped [not counted]");
        assertThat(out).contains("log: .aisdlc/local/logs/order-status/PC-0001.log");
        FeatureState s = store.read(F);
        assertThat(s.prechecks).hasSize(1);
        assertThat(s.prechecks.get(0).id).isEqualTo("PC-0001");
        assertThat(s.prechecks.get(0).result).isEqualTo("green");
        assertThat(s.prechecks.get(0).counted).isFalse();
        assertThat(s.mechanical).isNull();
    }

    @Test
    void theMechanicalMarkerIsSetWhileMavenRunsAndClearedAfter() {
        maven.then(0, Fixtures.LOG_GREEN, r -> {
            FeatureState during = store.read(F);
            assertThat(during.mechanical).isNotNull();
            assertThat(during.mechanical.kind).isEqualTo("precheck");
            assertThat(during.mechanical.id).isEqualTo("PC-0001");
            assertThat(during.mechanical.pid).isEqualTo(4242);
            report("p.ATest", "a").accept(r);
        });
        assertThat(precheck()).as(err).isZero();
        assertThat(store.read(F).mechanical).isNull();
    }

    @Test
    void aRedPrecheckExitsOneAndListsTheFailingTests() {
        maven.then(1, Fixtures.LOG_TEST, report("p.ATest", "a", "b:failure:expected 1 but was 2"));
        assertThat(precheck()).isEqualTo(1);
        assertThat(lines().get(0)).startsWith("precheck PC-0001: RED (test) - 1 test failed: p.ATest#b");
        assertThat(out).contains("  FAILED p.ATest#b: expected 1 but was 2");
        assertThat(store.read(F).prechecks.get(0).result).isEqualTo("red");
    }

    @Test
    void anInfrastructureFailureExitsOneAndSaysWhatToDo() throws Exception {
        java.nio.file.Files.delete(repo.resolve("mvnw"));
        java.nio.file.Files.delete(repo.resolve("mvnw.cmd"));
        assertThat(precheck()).isEqualTo(1);
        assertThat(lines().get(0)).startsWith("precheck PC-0001: INFRASTRUCTURE (wrapper)");
        assertThat(out).contains("hint: the service needs the Maven wrapper (`mvn wrapper:wrapper`)");
    }

    @Test
    void aSecondPrecheckWhileTheLockIsHeldExitsThree() {
        try (BuildLock held = BuildLock.acquire(paths.buildLock())) {
            assertThat(precheck()).isEqualTo(3);
            assertThat(err).contains("another build is running");
        }
        assertThat(maven.runs()).isZero();
    }

    @Test
    void jsonGivesTheResultAndWhetherItWasReused() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        assertThat(precheck("--json")).isZero();
        JsonNode first = Json.parse(out);
        assertThat(first.get("id").asText()).isEqualTo("PC-0001");
        assertThat(first.get("result").asText()).isEqualTo("green");
        assertThat(first.get("reused").asBoolean()).isFalse();
        assertThat(first.at("/maven/command/0").asText()).matches("(\\./mvnw|mvnw\\.cmd)");
        assertThat(first.at("/tests/passed/0").asText()).isEqualTo("p.ATest#a");
        assertThat(precheck("--json")).isZero();
        JsonNode second = Json.parse(out);
        assertThat(second.get("id").asText()).isEqualTo("PC-0001");
        assertThat(second.get("reused").asBoolean()).isTrue();
        assertThat(maven.runs()).isEqualTo(1);
        assertThat(store.read(F).prechecks).hasSize(1);
    }

    @Test
    void forceRunsAgainOnAnUnchangedTree() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a")).then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        assertThat(precheck()).isZero();
        assertThat(precheck("--force")).isZero();
        assertThat(lines().get(0)).startsWith("precheck PC-0002: GREEN");
        assertThat(maven.runs()).isEqualTo(2);
        assertThat(store.read(F).prechecks).extracting(e -> e.id).containsExactly("PC-0001", "PC-0002");
    }

    @Test
    void theAcceptedSkipsInTheStateAreRespected() {
        store.update(F, s -> {
            FeatureState.AcceptedSkip a = new FeatureState.AcceptedSkip();
            a.test = "p.ATest#b";
            a.reason = "needs a database";
            s.acceptedSkips.add(a);
        });
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a", "b:skipped"));
        assertThat(precheck()).as(out).isZero();
    }

    @Test
    void anUnacceptedSkippedTestIsRedAndNeedsTheDeveloper() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a", "b:skipped"));
        assertThat(precheck()).isEqualTo(1);
        assertThat(out).contains("RED (skipped)").contains("needs acceptance: p.ATest#b");
    }

    @Test
    void aPendingCheckOfTheOpenTaskIsFulfilledAndCounts() {
        String hash = new PrecheckService(repo, Fixtures.config(repo), maven, Clock.system()).treeHash(F);
        store.update(F, s -> {
            FeatureState.Work w = new FeatureState.Work();
            w.kind = "task";
            w.status = "open";
            w.pendingCheck = new java.util.LinkedHashMap<>();
            w.pendingCheck.put("treeHash", hash);
            FeatureState.Attempt a = new FeatureState.Attempt();
            a.n = 2;
            a.step = "S-77";
            w.attempts.add(a);
            s.work.put("P1-T2", w);
        });
        maven.then(1, Fixtures.LOG_COMPILE);
        assertThat(precheck()).isEqualTo(1);
        PrecheckResult r = Json.read(paths.precheckFile(F, "PC-0001"), PrecheckResult.class);
        assertThat(r.by).isEqualTo("pending-check");
        assertThat(r.counted).isTrue();
        assertThat(r.work).isEqualTo("P1-T2");
        assertThat(r.attempt).isEqualTo(2);
        assertThat(r.step).isEqualTo("S-77");
        assertThat(out).contains("[counted]");
        assertThat(store.read(F).prechecks.get(0).counted).isTrue();
    }

    @Test
    void aPendingCheckForAnotherTreeIsNotFulfilledByThisRun() {
        store.update(F, s -> {
            FeatureState.Work w = new FeatureState.Work();
            w.kind = "task";
            w.status = "open";
            w.pendingCheck = new java.util.LinkedHashMap<>();
            w.pendingCheck.put("treeHash", "0000000000000000000000000000000000000000");
            s.work.put("P1-T2", w);
        });
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        assertThat(precheck()).isZero();
        assertThat(Json.read(paths.precheckFile(F, "PC-0001"), PrecheckResult.class).by).isEqualTo("command");
    }

    @Test
    void withoutAStateTheCheckStillRunsWhenTheFeatureIsNamed() throws Exception {
        java.nio.file.Files.delete(paths.stateFile(F));
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        assertThat(precheck("--feature", F)).as(err).isZero();
        assertThat(paths.stateFile(F)).doesNotExist();
        assertThat(paths.precheckFile(F, "PC-0001")).exists();
    }

    @Test
    void severalFeaturesNeedAFeatureOption() {
        store.create(FeatureState.create("other-feature", "full", Clock.system()));
        assertThat(precheck()).isEqualTo(2);
        assertThat(err).contains("several features");
    }

    // ---- test ----

    @Test
    void aGreenTestRunPrintsASummaryLine() {
        maven.then(0, "[INFO] BUILD SUCCESS\n", report("p.OrderTest", "a", "b"));
        assertThat(test("OrderTest")).as(err).isZero();
        assertThat(lines().get(0)).isEqualTo("test T-0001: GREEN - 2 tests passed");
        assertThat(maven.last().command()).contains("-Dtest=OrderTest");
        FeatureState s = store.read(F);
        assertThat(s.prechecks).isEmpty();
        assertThat(s.mechanical).isNull();
    }

    @Test
    void aFailingTestRunExitsOneAndListsEachFailureWithItsFirstMessageLine() {
        maven.then(1, Fixtures.LOG_TEST, report("p.OrderTest", "a", "b:failure:expected 200 but was 404&#10;at x"));
        assertThat(test()).isEqualTo(1);
        assertThat(lines()).contains("test T-0001: RED - 1 of 2 tests failed", "  FAILED p.OrderTest#b: expected 200 but was 404");
    }

    @Test
    void theOutputIsCutAtSixtyLines() {
        String[] cases = new String[100];
        for (int i = 0; i < cases.length; i++) {
            cases[i] = "t" + i + ":failure:bad " + i;
        }
        maven.then(1, Fixtures.LOG_TEST, report("p.BigTest", cases));
        assertThat(test()).isEqualTo(1);
        assertThat(lines()).hasSize(60);
        assertThat(lines().get(59)).startsWith("... ").contains("more lines");
    }

    @Test
    void expectFailRecordsARedRunInTheOpenTaskAndExitsZero() {
        store.update(F, s -> {
            FeatureState.Work w = new FeatureState.Work();
            w.kind = "task";
            w.status = "open";
            s.work.put("P1-T1", w);
            FeatureState.Work done = new FeatureState.Work();
            done.kind = "task";
            done.status = "done";
            s.work.put("P1-T0", done);
        });
        maven.then(1, Fixtures.LOG_TEST, report("p.OrderTest", "b:failure:not implemented"));
        assertThat(test("OrderTest#b", "--expect-fail")).as(err).isZero();
        assertThat(out).contains("recorded as a red run of P1-T1");
        assertThat(store.read(F).work.get("P1-T1").redRuns).containsExactly("T-0001");
        assertThat(store.read(F).work.get("P1-T0").redRuns).isEmpty();
        assertThat(Json.read(paths.testRunFile(F, "T-0001"), TestRunResult.class).work).isEqualTo("P1-T1");
        assertThat(Json.read(paths.testRunFile(F, "T-0001"), TestRunResult.class).expectFail).isTrue();
        // a counted attempt is never created by a test run
        assertThat(store.read(F).work.get("P1-T1").attempts).isEmpty();
        assertThat(store.read(F).work.get("P1-T1").failed).isZero();
    }

    @Test
    void expectFailOnAGreenRunWarnsAndExitsOne() {
        maven.then(0, "[INFO] BUILD SUCCESS\n", report("p.OrderTest", "b"));
        assertThat(test("OrderTest#b", "--expect-fail")).isEqualTo(1);
        assertThat(out).contains("warning: the test passed although it was expected to fail");
    }

    @Test
    void expectFailWithASelectorThatRanNoTestIsNotARedRun() {
        // Review finding A22: a selector that matches nothing must not pass for the test-first red step
        store.update(F, s -> {
            FeatureState.Work w = new FeatureState.Work();
            w.kind = "task";
            w.status = "open";
            s.work.put("P1-T1", w);
        });
        maven.then(0, "[INFO] BUILD SUCCESS\n");
        assertThat(test("NoSuchTest", "--expect-fail")).isEqualTo(1);
        assertThat(out).contains("RED (no-tests)").doesNotContain("recorded as a red run");
        assertThat(store.read(F).work.get("P1-T1").redRuns).isEmpty();
    }

    @Test
    void expectFailWithNoOpenTaskSaysNothingWasRecorded() {
        maven.then(1, Fixtures.LOG_TEST, report("p.OrderTest", "b:failure:no"));
        assertThat(test("--expect-fail")).isZero();
        assertThat(out).contains("no task is open: nothing recorded");
    }

    @Test
    void expectFailOnAnInfrastructureFailureIsNotARedRun() {
        maven.then(1, Fixtures.LOG_DEPENDENCY);
        assertThat(test("--expect-fail")).isEqualTo(1);
        assertThat(out).contains("INFRASTRUCTURE (dependency)");
    }

    @Test
    void aBadSelectorExitsTwoAndNothingRuns() {
        assertThat(test("A & B")).isEqualTo(2);
        assertThat(err).contains("not allowed");
        assertThat(maven.runs()).isZero();
    }

    @Test
    void jsonForATestRunIsTheRecord() {
        maven.then(0, "ok\n", report("p.OrderTest", "a"));
        assertThat(test("--json", "OrderTest")).isZero();
        JsonNode n = Json.parse(out);
        assertThat(n.get("id").asText()).isEqualTo("T-0001");
        assertThat(n.get("selector").asText()).isEqualTo("OrderTest");
        assertThat(n.at("/tests/0/status").asText()).isEqualTo("passed");
    }

    @Test
    void aTestRunWhileTheLockIsHeldExitsThree() {
        try (BuildLock held = BuildLock.acquire(paths.buildLock())) {
            assertThat(test()).isEqualTo(3);
        }
    }
}
