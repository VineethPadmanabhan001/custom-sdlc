package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckResult;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The phase-fix path end to end (WP21's proof, spec section 8.8; N-2, N-23, O-20): {@code fix --phase p1}, the switch to
 * the phase's branch, a red then a green attempt on {@code P1-fix-1}, the commit with the refreshed audit report, the
 * push, {@code human} {@code restack}, then {@code restack} moving the phase above; the guards of a complete feature; and
 * a fix finished by hand.
 */
class FixPathTest {

    static final String COMMENTS = "# Comments on PR 102\n\n- Return 404, not 500, for an unknown order.\n";

    @TempDir
    Path tmp;

    PrFixture fx;

    @BeforeEach
    void setUp() throws IOException {
        fx = new PrFixture(tmp);
        // P1's PR recorded as 102; P2 built on top and its PR prepared; the feature at stage 10 of P2
        fx.phaseBuilt(1);
        assertThat(fx.step().human.action).isEqualTo("open-pr");
        assertThat(fx.cmd("pr", "record", "102")).as(fx.err).isZero();
        fx.phaseBuilt(2);
        assertThat(fx.step().human.action).isEqualTo("open-pr");
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    Path comments() throws IOException {
        Path f = fx.env.outside.resolve("pr-102-comments.md");
        TextFiles.write(f, COMMENTS);
        return f;
    }

    @Test
    void aFixSwitchesToThePhaseRunsTheBuilderCommitsWithTheReportPushesAndHandsOverTheRestack() throws IOException {
        String p1Before = fx.tip(PrFixture.P1);
        String p1PrHead = PrSteps.prOf(fx.state(), PrFixture.P1).headCommit;
        assertThat(fx.cmd("fix", "--phase", "p1", "--comments", comments().toString())).as(fx.err).isZero();
        assertThat(fx.out).contains("P1-fix-1").contains(PrFixture.P1);
        assertThat(TextFiles.read(fx.env.featureDir().resolve("reviews/p1-pr.md"))).isEqualTo(COMMENTS);
        FeatureState.Fix fix = fx.state().fix;
        assertThat(fix.phase).isEqualTo("P1");
        assertThat(fix.n).isEqualTo(1);
        assertThat(fix.commentsSha256).isNotBlank();
        assertThat(fix.returnTo.branch).isEqualTo(PrFixture.P2);
        assertThat(fix.returnTo.stage).isEqualTo(10);
        assertThat(fx.cmd("fix", "--phase", "p1")).as("one fix at a time").isEqualTo(3);

        // the next step switches to p1 and runs the builder on the comments
        fx.checks.red("UnknownOrderTest#notFound expected 404").green();
        Answer a = fx.step();
        assertThat(fx.env.git.currentBranch()).isEqualTo(PrFixture.P1);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:builder");
        assertThat(a.agent.role).isEqualTo("builder");
        assertThat(a.agent.work).isEqualTo("P1-fix-1");
        assertThat(a.agent.attempt).isEqualTo(1);
        assertThat(a.agent.of).isEqualTo(4);
        String brief = TextFiles.read(fx.env.briefFile(a));
        assertThat(brief).doesNotContain("{{").contains("Return 404, not 500").contains("`" + PrFixture.P1 + "`")
                .contains("attempt 1 of 4");

        // a red attempt counts and is restored; the next one carries its summary
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int broken; }\n");
        Answer second = fx.after(a);
        assertThat(second.agent.work).isEqualTo("P1-fix-1");
        assertThat(second.agent.attempt).isEqualTo(2);
        assertThat(TextFiles.read(fx.env.root.resolve(BuildFakes.STATUS))).isEqualTo("class Code1 { }\n");
        assertThat(TextFiles.read(fx.env.briefFile(second))).contains("UnknownOrderTest#notFound expected 404");

        // green: one commit with the code, the refreshed report and the comments; pushed; human restack
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int status404; }\n");
        Answer restack = fx.after(second);
        assertThat(restack.kind).isEqualTo("human");
        assertThat(restack.human.action).isEqualTo("restack");
        assertThat(restack.human.command).isEqualTo("aisdlc restack");
        assertThat(restack.message).contains("P1-fix-1").contains("phases above (P2)").contains("git switch " + PrFixture.P2);
        String fixCommit = fx.env.git.headCommit();
        assertThat(fx.env.git.run("rev-parse", fixCommit + "^").out().trim()).isEqualTo(p1Before);
        assertThat(fx.message(fixCommit)).isEqualTo("P1: fixes from PR review\n\nAI-Assisted: yes\nAI-Tool: GitHub Copilot\n"
                + "AI-Agent: aisdlc:builder\nAI-Model-Configured: claude-sonnet-5.5\nAI-Task: P1-fix-1\nAI-Framework: aisdlc dev");
        assertThat(fx.files(fixCommit)).containsExactlyInAnyOrder(BuildFakes.STATUS,
                "docs/aisdlc/order-status/reports/p1.md", "docs/aisdlc/order-status/reviews/p1-pr.md");
        assertThat(fx.env.git.run("show", fixCommit + ":docs/aisdlc/order-status/reports/p1.md").out())
                .as("the report holds the fix's attempts (N-23)").contains("P1-fix-1");
        assertThat(fx.remoteTip(PrFixture.P1)).isEqualTo(fixCommit);
        FeatureState s = fx.state();
        assertThat(s.fix).isNull();
        FeatureState.Work w = s.work.get("P1-fix-1");
        assertThat(w.kind).isEqualTo("phase-fix");
        assertThat(w.status).isEqualTo("done");
        assertThat(w.commit).isEqualTo(fixCommit);
        assertThat(w.failed).isEqualTo(1);
        assertThat(s.history).anyMatch(h -> h.event.equals("fix.done"));
        assertThat(PrSteps.prOf(s, PrFixture.P1).headCommit).as("the PR's line for rework stays").isEqualTo(p1PrHead);

        // the developer restacks: p2 follows p1, pushed with lease
        assertThat(fx.cmd("restack")).as(fx.err).isZero();
        assertThat(fx.env.git.exec("merge-base", "--is-ancestor", fixCommit, PrFixture.P2).exitCode()).isZero();
        assertThat(fx.remoteTip(PrFixture.P2)).isEqualTo(fx.tip(PrFixture.P2));
        assertThat(fx.state().phaseById("P2").baseCommit).isEqualTo(fixCommit);

        // the fix is rework after the PR opened (N-3)
        Path export = fx.env.outside.resolve("measures.json");
        assertThat(fx.cmd("report", "--measures", "--export", export.toString())).as(fx.err).isZero();
        JsonNode m = Json.readTree(export);
        JsonNode p1 = null;
        for (JsonNode pr : m.path("prs")) {
            if (PrFixture.P1.equals(pr.path("branch").asText())) {
                p1 = pr;
            }
        }
        assertThat(p1).isNotNull();
        assertThat(p1.path("commitsAfterOpen").path("agent").asInt()).isEqualTo(1);
    }

    @Test
    void onACompleteFeatureTheFixPutsTheGuardsBackAndRemovesThemAtTheEnd() throws IOException {
        assertThat(fx.cmd("pr", "record", "103", "--branch", PrFixture.P2)).as(fx.err).isZero();
        Path settings = fx.env.root.resolve(".github/copilot/settings.local.json");
        fx.env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = Stages.COMPLETE;
            s.completedAt = fx.env.clock.iso();
        });
        new Guards(fx.env.engine).removeIfNoOpenFeature();
        assertThat(settings).doesNotExist();

        // through the service: the java guard form needs a jar, and the command run in a test is not one
        FixPath.Started started = new FixPath(fx.env.engine).start(TestEnv.FEATURE, "p1", comments());
        assertThat(started.guardsInstalled()).isTrue();
        assertThat(settings).as("O-20").exists();
        fx.checks.green();
        Answer a = fx.step();
        assertThat(a.agent.work).isEqualTo("P1-fix-1");
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int fixed; }\n");
        Answer done = fx.after(a);
        assertThat(done.human.action).isEqualTo("restack");
        assertThat(fx.state().fix).isNull();
        assertThat(settings).as("no feature is open, so the guards go again").doesNotExist();
        assertThat(fx.step().kind).as("the feature stays complete").isEqualTo("done");
    }

    @Test
    void aFixFinishedByHandIsCommittedAsPartialWithTheReportAndPushedByTheNextStep() throws IOException {
        assertThat(fx.cmd("fix", "--phase", "p1", "--comments", comments().toString())).as(fx.err).isZero();
        fx.checks.red("one").red("two").red("three").red("four");
        Answer a = fx.step();
        for (int i = 1; i <= 4; i++) {
            assertThat(a.agent.attempt).isEqualTo(i);
            assertThat(a.agent.name).isEqualTo(i <= 2 ? "aisdlc:builder" : "aisdlc:builder-opus");
            TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int attempt" + i + "; }\n");
            a = fx.after(a);
        }
        assertThat(a.kind).isEqualTo("stop");
        assertThat(a.stop.kind).isEqualTo("attempts-exhausted");
        assertThat(a.stop.options).singleElement().asString().contains("aisdlc commit");

        // the developer finishes it, runs the precheck, and commits
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int byHand; }\n");
        BuildStore store = new BuildStore(fx.env.engine.paths());
        PrecheckResult r = new PrecheckResult();
        r.id = store.nextPrecheckId(TestEnv.FEATURE);
        r.at = fx.env.clock.iso();
        r.feature = TestEnv.FEATURE;
        r.branch = PrFixture.P1;
        r.treeHash = new TreeState(fx.env.root).hash(TestEnv.FEATURE);
        r.result = "green";
        store.write(r);
        assertThat(fx.cmd("commit")).as(fx.err).isZero();
        String c = fx.env.git.headCommit();
        assertThat(fx.message(c)).startsWith("P1: fixes from PR review\n\nAI-Assisted: partial\n")
                .contains("AI-Agent: aisdlc:builder-opus").contains("AI-Task: P1-fix-1");
        assertThat(fx.files(c)).contains(BuildFakes.STATUS, "docs/aisdlc/order-status/reports/p1.md");
        assertThat(fx.state().work.get("P1-fix-1").status).isEqualTo("partial");

        Answer restack = fx.step();
        assertThat(restack.human.action).isEqualTo("restack");
        assertThat(fx.remoteTip(PrFixture.P1)).isEqualTo(c);
        assertThat(fx.state().fix).isNull();
    }

    @Test
    void aFixNeedsAPhaseWithAPrAndItsComments() throws IOException {
        assertThat(fx.cmd("fix", "--phase", "x1")).isEqualTo(2);
        assertThat(fx.cmd("fix", "--phase", "p1")).as("no comments file yet").isEqualTo(2);
        assertThat(fx.err).contains("reviews/p1-pr.md");
        assertThat(fx.cmd("fix", "--phase", "p3", "--comments", comments().toString())).isEqualTo(3);
        TextFiles.write(fx.env.featureDir().resolve("reviews/p1-pr.md"), COMMENTS);
        assertThat(fx.cmd("fix", "--phase", "p1", "--json")).as(fx.err).isZero();
        assertThat(Json.parse(fx.out, java.util.Map.class)).containsEntry("work", "P1-fix-1").containsEntry("returnTo",
                PrFixture.P2);
    }
}
