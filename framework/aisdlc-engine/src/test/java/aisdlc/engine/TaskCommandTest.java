package aisdlc.engine;

import static aisdlc.engine.BuildFakes.P1;
import static aisdlc.engine.BuildFakes.STATUS;
import static aisdlc.engine.BuildFakes.message;
import static aisdlc.engine.BuildFakes.work;
import static aisdlc.engine.BuildFakes.write;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckResult;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TreeState;
import aisdlc.plan.PlanDoc;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * {@code task done}, {@code task done --by-hand} and {@code task reset} through Picocli, with the real precheck runner
 * reading precheck result files written as fixtures (no Maven runs): the green check, the tick, the commit and its
 * trailers (none by hand, {@code yes} for a reported attempt), and the reset of an attempt in flight.
 */
class TaskCommandTest {

    @Command(name = "aisdlc", subcommands = {aisdlc.engine.cli.TaskCommand.class})
    static class Root {
    }

    @TempDir
    Path tmp;

    TestEnv env;
    String lastOut;
    String lastErr;
    int pc;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp, true);
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        env.start();
        BuildFakes.readyForBuild(env, false);
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    int cmd(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(env.root.toString());
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        cl.setOut(new PrintWriter(out));
        cl.setErr(new PrintWriter(err));
        cl.setExecutionExceptionHandler((ex, c, r) -> {
            err.write(ex.getMessage());
            return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
        });
        int code = cl.execute(all.toArray(new String[0]));
        lastOut = out.toString();
        lastErr = err.toString();
        return code;
    }

    /**
     * A precheck result file for the tree as it is now, as `aisdlc precheck` writes it. A green one reports the tests
     * P1-T1 names as passed (WP41's task-tests check reads them).
     */
    String precheck(String result) {
        return precheck(result, PrecheckResult.GREEN.equals(result)
                ? new String[] {"com.example.status.OrderStatusContractTest#knownOrder", "com.example.status.StatusDerivationTest#shipped"}
                : new String[0]);
    }

    /** The same, with these passed test IDs. */
    String precheck(String result, String... passed) {
        PrecheckResult r = new PrecheckResult();
        r.tests.passed = new ArrayList<>(List.of(passed));
        r.id = String.format("PC-%04d", ++pc);
        r.at = "2026-12-13T10:00:00Z";
        r.feature = TestEnv.FEATURE;
        r.branch = env.git.currentBranch();
        r.head = env.git.headCommit();
        r.treeHash = new TreeState(env.root).hash(TestEnv.FEATURE);
        r.by = PrecheckResult.BY_COMMAND;
        r.result = result;
        if (!PrecheckResult.GREEN.equals(result)) {
            r.failure = new PrecheckResult.Failure("test", "1 test failed: com.example.StatusTest#known", "expected 200");
        }
        r.maven.command = List.of("mvnw.cmd", "-B", "-ntp", "clean", "verify");
        r.contract.mode = "on";
        new BuildStore(env.engine.paths()).write(r);
        return r.id;
    }

    PlanDoc.Task task(String id) {
        return PlanDoc.read(env.featureDir().resolve("plan.md")).task(id).orElseThrow();
    }

    @Test
    void byHandWithNoAgentAttemptNeedsAGreenPrecheckOnTheTreeAndCommitsWithoutATrailer() {
        assertThat(cmd("task", "done", "P1-T1", "--by-hand")).isEqualTo(3);
        assertThat(lastErr).contains("does not exist yet: run `aisdlc step`");
        env.git.createAndCheckout(P1, null);
        write(env, STATUS, "class Status { }\n");

        assertThat(cmd("task", "done", "P1-T1", "--by-hand")).isEqualTo(3);
        assertThat(lastErr).contains("no precheck has run on the current tree");
        precheck(PrecheckResult.RED);
        assertThat(cmd("task", "done", "P1-T1", "--by-hand")).isEqualTo(3);
        assertThat(lastErr).contains("(PC-0001) is red (test)");

        String green = precheck(PrecheckResult.GREEN);
        assertThat(cmd("task", "done", "P1-T1", "--by-hand", "--json")).as(lastErr).isZero();
        JsonNode out = Json.parse(lastOut);
        assertThat(out.path("status").asText()).isEqualTo("by-hand");
        assertThat(out.path("finishedBy").asText()).isEqualTo("developer");
        assertThat(out.path("precheck").asText()).isEqualTo(green);
        assertThat(out.path("aiAssisted").isNull()).isTrue();
        String sha = out.path("commit").asText();
        assertThat(message(env, sha)).isEqualTo("P1-T1: Status of a known order");
        assertThat(BuildFakes.files(env, sha)).containsExactlyInAnyOrder(STATUS, "docs/aisdlc/order-status/plan.md");
        assertThat(task("P1-T1").ticked()).isTrue();
        assertThat(task("P1-T1").finishedBy()).isEqualTo("developer");
        FeatureState.Work w = work(env, "P1-T1");
        assertThat(w.status).isEqualTo("by-hand");
        assertThat(w.kind).isEqualTo("task");
        assertThat(w.phase).isEqualTo("P1");
        assertThat(w.commit).isEqualTo(sha);
        assertThat(w.attempts).isEmpty();

        assertThat(cmd("task", "done", "P1-T1", "--by-hand")).isEqualTo(3);
        assertThat(lastErr).contains("ticked already");
        assertThat(cmd("task", "done", "P2-T1", "--by-hand")).isEqualTo(3);
        assertThat(lastErr).contains("belongs to phase P2");
        assertThat(cmd("task", "done", "P9-T9", "--by-hand")).isEqualTo(2);
    }

    @Test
    void taskDoneFinishesAReportedAttemptWithItsAgentsTrailersOnlyWhenAListedFileChanged() {
        StepEngine steps = new StepEngine(env.engine);
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.agent.work).isEqualTo("P1-T1");
        write(env, "README.md", "# the builder touched only this\n");
        steps.abandon(TestEnv.FEATURE, true);
        assertThat(work(env, "P1-T1").pendingCheck).isNotNull();

        precheck(PrecheckResult.GREEN);
        assertThat(cmd("task", "done", "P1-T1")).isEqualTo(3);
        assertThat(lastErr).contains("no changed file matches the Files of P1-T1").contains("README.md");

        write(env, STATUS, "class Status { }\n");
        assertThat(cmd("task", "done", "P1-T1")).isEqualTo(3);
        assertThat(lastErr).contains("no precheck has run on the current tree");
        // WP41: green, but a test the task names did not run
        precheck(PrecheckResult.GREEN, "com.example.status.OrderStatusContractTest#knownOrder");
        assertThat(cmd("task", "done", "P1-T1")).isEqualTo(3);
        assertThat(lastErr).contains("did not run: StatusDerivationTest#shipped").contains("--by-hand");
        String green = precheck(PrecheckResult.GREEN);
        assertThat(cmd("task", "done", "P1-T1")).as(lastErr).isZero();
        assertThat(lastOut).contains("Committed P1-T1").contains("AI-Assisted: yes");

        FeatureState.Work w = work(env, "P1-T1");
        assertThat(w.status).isEqualTo("done");
        assertThat(w.pendingCheck).isNull();
        assertThat(w.attempts.get(0).result).isEqualTo("green");
        assertThat(w.attempts.get(0).precheck).isEqualTo(green);
        assertThat(message(env, w.commit)).isEqualTo("P1-T1: Status of a known order\n\n"
                + "AI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: aisdlc:builder\nAI-Model-Configured: claude-sonnet-5.5"
                + "\nAI-Task: P1-T1\nAI-Framework: aisdlc dev");
        assertThat(BuildFakes.files(env, w.commit)).contains(STATUS, "README.md");
        assertThat(task("P1-T1").finishedBy()).isEqualTo("aisdlc:builder");
    }

    @Test
    void taskResetDropsTheAttemptInFlightAndTheNextStepStartsAgainWithNothingCounted() {
        BuildFakes.Checks checks = new BuildFakes.Checks().infrastructure();
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).withCheckRunner(checks));
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        write(env, STATUS, "class Status { half done }\n");
        Answer stop = steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
        assertThat(stop.stop.kind).isEqualTo("infrastructure");
        assertThat(stop.stop.options).containsExactly("aisdlc task reset P1-T1");

        assertThat(cmd("task", "reset", "P1-T1")).as(lastErr).isZero();
        assertThat(lastOut).contains("refs/aisdlc/attempts/order-status/P1-T1/1").contains("no count changed");
        FeatureState.Work w = work(env, "P1-T1");
        assertThat(w.pendingCheck).isNull();
        assertThat(w.failed).isZero();
        assertThat(env.root.resolve(STATUS)).doesNotExist();
        assertThat(env.git.exec("show", "refs/aisdlc/attempts/order-status/P1-T1/1:" + STATUS).out()).contains("half done");

        Answer again = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(again.agent.work).isEqualTo("P1-T1");
        assertThat(again.agent.attempt).isEqualTo(1);
        assertThat(cmd("task", "reset", "P2-T1")).isEqualTo(2);
        assertThat(cmd("task", "--help")).isZero();
        assertThat(lastOut).contains("done").contains("reset");
    }
}
