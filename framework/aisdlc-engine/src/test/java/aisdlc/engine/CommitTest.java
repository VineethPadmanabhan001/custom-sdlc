package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.PrecheckResult;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import aisdlc.engine.cli.CommitCommand;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * {@code commit} (DD-4, spec 11.1): code is committed only when the last precheck on the current tree was green; a commit of
 * documents alone needs no precheck; the trailers are the ones of the spec's table.
 */
class CommitTest {

    @TempDir
    Path tmp;

    ReviewFixture fx;
    CommitService commits;

    @BeforeEach
    void setUp() throws IOException {
        fx = new ReviewFixture(tmp);
        commits = new CommitService(fx.env.engine);
        System.setProperty("AISDLC_HOME", fx.env.platformHome.toString());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    CommitService.Request req(String message) {
        return new CommitService.Request(TestEnv.FEATURE, message, null, null);
    }

    // ---- code needs a green precheck ----

    @Test
    void codeIsRefusedWithNoPrecheckOnTheCurrentTree() {
        fx.fixCode("class App { int a; }\n");
        assertExit(3, () -> commits.commit(req("change"))).hasMessageContaining("no precheck has run on the current tree");
        assertThat(fx.env.git.exec("status", "--porcelain").out()).contains("App.java");
    }

    @Test
    void codeIsRefusedAfterARedOrInfrastructurePrecheck() {
        fx.fixCode("class App { int a; }\n");
        PrecheckResult red = fx.precheck("red");
        red.failure = new PrecheckResult.Failure("test", "1 test failed", "x");
        new aisdlc.build.BuildStore(fx.env.engine.paths()).write(red);
        assertExit(3, () -> commits.commit(req("change"))).hasMessageContaining(red.id).hasMessageContaining("red")
                .hasMessageContaining("test: 1 test failed");
        fx.precheck("infrastructure");
        assertExit(3, () -> commits.commit(req("change"))).hasMessageContaining("infrastructure");
    }

    @Test
    void aGreenPrecheckOnAnEarlierTreeDoesNotCount() {
        fx.fixCode("class App { int a; }\n");
        fx.precheck("green");
        fx.fixCode("class App { int b; }\n");
        assertExit(3, () -> commits.commit(req("change"))).hasMessageContaining("no precheck has run on the current tree");
    }

    @Test
    void theLastPrecheckOnTheTreeDecides() {
        fx.fixCode("class App { int a; }\n");
        fx.precheck("green");
        fx.precheck("red");
        assertExit(3, () -> commits.commit(req("change"))).hasMessageContaining("red");
    }

    @Test
    void aGreenPrecheckOnTheCurrentTreeAllowsTheCommitAndLeavesTheFeatureDocumentsUncommitted() {
        fx.fixCode("class App { int a; }\n");
        TextFiles.write(fx.env.featureDir().resolve("notes.md"), "notes\n");
        fx.precheck("green");
        CommitService.Committed c = commits.commit(req("P1: a change"));
        assertThat(c.code()).isTrue();
        assertThat(c.files()).containsExactly(ReviewFixture.APP);
        assertThat(c.sha()).isEqualTo(fx.env.git.headCommit());
        assertThat(fx.lastCommitMessage()).isEqualTo("P1: a change");
        assertThat(fx.env.git.exec("status", "--porcelain", "-uall").out()).contains("docs/aisdlc/order-status/notes.md")
                .doesNotContain("App.java");
    }

    @Test
    void aRedPrecheckThatOnlyListsAcceptedSkipsCountsAsGreen() {
        fx.fixCode("class App { int a; }\n");
        PrecheckResult r = fx.precheck("red");
        r.failure = new PrecheckResult.Failure("skipped", "1 skipped test", "x");
        r.tests.skippedTests = List.of("pkg.Slow#test");
        new aisdlc.build.BuildStore(fx.env.engine.paths()).write(r);
        assertExit(3, () -> commits.commit(req("change")));
        fx.env.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.AcceptedSkip k = new FeatureState.AcceptedSkip();
            k.test = "pkg.Slow#test";
            k.reason = "slow";
            s.acceptedSkips.add(k);
        });
        assertThat(commits.commit(req("change")).code()).isTrue();
    }

    @Test
    void aResultTheCallerJustGotMustBeForTheTreeAsItIs() {
        fx.fixCode("class App { int a; }\n");
        CheckRunner.CheckResult green = CheckRunner.CheckResult.green("PC-0007", "not-this-tree");
        assertExit(3, () -> commits.commit(new CommitService.Request(TestEnv.FEATURE, "x", null, green)))
                .hasMessageContaining("tree changed after precheck PC-0007");
        String hash = new aisdlc.core.TreeState(fx.env.root).hash(TestEnv.FEATURE);
        assertExit(3, () -> commits.commit(new CommitService.Request(TestEnv.FEATURE, "x", null,
                CheckRunner.CheckResult.red("PC-0008", hash, "test", "failed", null)))).hasMessageContaining("PC-0008");
        commits.commit(new CommitService.Request(TestEnv.FEATURE, "x", null, CheckRunner.CheckResult.green("PC-0009", hash)));
        assertThat(fx.lastCommitMessage()).isEqualTo("x");
    }

    // ---- documents need none ----

    @Test
    void aCommitOfDocumentsAloneNeedsNoPrecheck() {
        TextFiles.write(fx.env.featureDir().resolve("notes.md"), "notes\n");
        TextFiles.write(fx.env.root.resolve("docs/aisdlc/contract/orders-api.effective.yaml"), "openapi: 3.0.0\n");
        CommitService.Committed c = commits.commit(req("order-status: documents"));
        assertThat(c.code()).isFalse();
        assertThat(c.files()).contains("docs/aisdlc/order-status/notes.md", "docs/aisdlc/contract/orders-api.effective.yaml");
        assertThat(fx.env.git.exec("status", "--porcelain").out().strip()).isEmpty();
    }

    @Test
    void nothingToCommitIsRefused() {
        commits.commit(req("order-status: documents"));
        assertExit(3, () -> commits.commit(req("nothing"))).hasMessageContaining("nothing to commit");
    }

    @Test
    void messageAndTrailersAreWrittenToTheCommit() {
        fx.fixCode("class App { int a; }\n");
        fx.precheck("green");
        Trailers t = Trailers.yes("aisdlc:builder", "claude-sonnet-5.5", "P1-review-2", "0.1.0-SNAPSHOT");
        commits.commit(new CommitService.Request(TestEnv.FEATURE, "P1: review fixes, round 2", t, null));
        assertThat(fx.lastCommitMessage()).isEqualTo("P1: review fixes, round 2\n\nAI-Assisted: yes\nAI-Tool: GitHub Copilot\n"
                + "AI-Agent: aisdlc:builder\nAI-Model-Configured: claude-sonnet-5.5\nAI-Task: P1-review-2\nAI-Framework: aisdlc 0.1.0");
        assertThat(Trailers.parse(fx.lastCommitMessage())).containsKey("AI-Task");
    }

    // ---- by a person ----

    @Test
    void aPersonsCommitOutsideTheReviewHasAPlainMessageAndNoTrailers() {
        fx.env.engine.store().update(TestEnv.FEATURE, s -> s.stage = 8);
        fx.fixCode("class App { int a; }\n");
        fx.precheck("green");
        commits.commitByPerson(TestEnv.FEATURE, null);
        assertThat(fx.lastCommitMessage()).isEqualTo("order-status: changes");
        fx.fixCode("class App { int b; }\n");
        fx.precheck("green");
        commits.commitByPerson(TestEnv.FEATURE, "my message");
        assertThat(fx.lastCommitMessage()).isEqualTo("my message");
    }

    @Test
    void inTheReviewAFixByHandWithNoAgentAttemptHasNoTrailerAndStartsTheNextRound() {
        Answer r1 = fx.step();
        fx.ref("blocking", "Problem", "P1-T2");
        fx.after(r1);
        fx.steps.abandon(TestEnv.FEATURE, false);
        // no agent attempt on the review's work (the tasks' own records, behind the plan's ticks, stay)
        fx.env.engine.store().update(TestEnv.FEATURE, s -> s.work.keySet().removeIf(k -> !k.matches("P\\d+-T\\d+")));
        fx.fixCode("class App { int byHand; }\n");
        fx.precheck("green");
        commits.commitByPerson(TestEnv.FEATURE, null);
        assertThat(fx.lastCommitMessage()).isEqualTo("P1: review fixes, round 1");
        FeatureState s = fx.state();
        assertThat(s.work.get("P1-review").commit).isEqualTo(fx.env.git.headCommit());
        assertThat(s.phaseById("P1").review.lastFixAt).isNotNull();
        Answer next = fx.step();
        assertThat(next.agent.role).as("a new reviewer round").isEqualTo("reviewer");
        assertThat(OpenStepView.of(fx.state().openStep).dataInt("round", 0)).isEqualTo(2);
    }

    @Test
    void aPhaseFixFinishedByHandAfterAgentAttemptsIsPartial() {
        fx.env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 10;
            FeatureState.Fix fix = new FeatureState.Fix();
            fix.phase = "P1";
            fix.n = 1;
            s.fix = fix;
            FeatureState.Work w = new FeatureState.Work();
            w.kind = "phase-fix";
            w.phase = "P1";
            FeatureState.Attempt a = new FeatureState.Attempt();
            a.n = 1;
            a.agent = "aisdlc:builder-opus";
            a.model = "claude-opus-5";
            w.attempts.add(a);
            s.work.put("P1-fix-1", w);
        });
        fx.fixCode("class App { int byHand; }\n");
        fx.precheck("green");
        commits.commitByPerson(TestEnv.FEATURE, null);
        String msg = fx.lastCommitMessage();
        assertThat(msg).startsWith("P1: fixes from PR review\n").contains("AI-Assisted: partial")
                .contains("AI-Agent: aisdlc:builder-opus").contains("AI-Model-Configured: claude-opus-5")
                .contains("AI-Task: P1-fix-1");
    }

    // ---- the command ----

    @Command(name = "aisdlc", subcommands = CommitCommand.class)
    static class Root {
    }

    String out;
    String err;

    int cmd(String... args) {
        String[] all = new String[args.length + 2];
        System.arraycopy(args, 0, all, 0, args.length);
        all[args.length] = "--repo";
        all[args.length + 1] = fx.env.root.toString();
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        cl.setOut(new PrintWriter(o));
        cl.setErr(new PrintWriter(e));
        cl.setExecutionExceptionHandler((ex, c, r) -> {
            e.write(ex.getMessage());
            return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
        });
        int code = cl.execute(all);
        out = o.toString();
        err = e.toString();
        return code;
    }

    @Test
    void theCommandRefusesCodeWithoutAGreenPrecheckAndCommitsWithOne() {
        fx.fixCode("class App { int a; }\n");
        assertThat(cmd("commit", "--message", "a change")).isEqualTo(3);
        assertThat(err).contains("no precheck has run");
        fx.precheck("green");
        assertThat(cmd("commit", "--message", "a change", "--json")).as(out + err).isZero();
        JsonNode j = Json.parse(out);
        assertThat(j.path("commit").asText()).isEqualTo(fx.env.git.headCommit());
        assertThat(j.path("code").asBoolean()).isTrue();
        assertThat(fx.lastCommitMessage()).isEqualTo("a change");
        TextFiles.write(fx.env.featureDir().resolve("notes.md"), "notes\n");
        assertThat(cmd("commit", "--message", "docs")).as(out + err).isZero();
        assertThat(out).contains("documents only");
        assertThat(cmd("commit")).as("nothing left").isEqualTo(3);
    }
}
