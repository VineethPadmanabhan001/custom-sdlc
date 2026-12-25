package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.vcs.Restack;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * DD-33 end to end, with real git and fake agents and checks: a restack paused at a conflict, the resolver's run, its
 * question and the developer's answer, the settled file, the precheck, the push with lease, and an undo.
 */
class ConflictPathTest {

    @TempDir
    Path tmp;

    PrFixture fx;

    @BeforeEach
    void setUp() throws IOException {
        fx = new PrFixture(tmp);
        // P1's PR recorded as 102; P2 built on top and its PR prepared (which pushes P2)
        fx.phaseBuilt(1);
        assertThat(fx.step().human.action).isEqualTo("open-pr");
        assertThat(fx.cmd("pr", "record", "102")).as(fx.err).isZero();
        fx.phaseBuilt(2);
        assertThat(fx.step().human.action).isEqualTo("open-pr");
        // P2 changes the line P1 wrote; then a fix on P1 changes the same line
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int fromP2; }\n");
        fx.env.git.add(BuildFakes.STATUS);
        fx.env.git.commit("P2-T2: P2 uses Code1");
        fx.env.git.run("push", "-q", "origin", PrFixture.P2);
        fx.env.git.checkout(PrFixture.P1);
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int fixedOnP1; }\n");
        fx.env.git.add(BuildFakes.STATUS);
        fx.env.git.commit("P1: fixes from PR review");
        fx.env.git.run("push", "-q", "origin", PrFixture.P1);
        fx.env.git.checkout(PrFixture.P2);
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    private Restack.Result restack() {
        return ConflictPath.restack(fx.env.engine, TestEnv.FEATURE, ProcessRunner.system()).restack(TestEnv.FEATURE);
    }

    @Test
    void theResolverAsksTheDeveloperAnswersAndTheSettledRestackIsCheckedAndPushed() throws IOException {
        Restack.Result paused = restack();
        assertThat(paused.paused()).isNotNull();
        assertThat(paused.paused().files()).containsExactly(BuildFakes.STATUS);

        // the next step runs the resolver, with the builder's guard rules, in the middle of the rebase
        Answer run1 = fx.step();
        assertThat(run1.kind).isEqualTo("agent");
        assertThat(run1.agent.name).isEqualTo("aisdlc:resolver");
        assertThat(run1.agent.role).isEqualTo("builder");
        String brief = TextFiles.read(fx.env.briefFile(run1));
        assertThat(brief).doesNotContain("{{").contains(BuildFakes.STATUS).contains("P2-T2: P2 uses Code1")
                .contains("P1: fixes from PR review").contains("`" + PrFixture.P2 + "`").contains("run 1 at this stop");
        assertThat(fx.env.guardJson().path("run").path("agentStep").path("role").asText()).isEqualTo("builder");

        // it cannot decide, so it records a question and ends with the markers left
        String id = new ConflictPath(fx.env.engine).ask(TestEnv.FEATURE, new ConflictPath.NewQuestion(
                "Keep P1's field or P2's?", "Both changed the same field", "Keep both fields", List.of("Keep P1's only"),
                BuildFakes.STATUS));
        assertThat(id).isEqualTo("CQ-1");
        Answer ask = fx.after(run1);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo(Answer.ASK_CONFLICT);
        assertThat(ask.ask.prompt).contains("CQ-1").contains("Keep P1's field or P2's?");
        assertThat(ask.ask.choices).extracting(c -> c.value).containsExactly("recommended", "option-1", "own");
        assertThat(fx.state().conflict.idleRuns).as("a run that asked is not idle").isZero();

        // the developer takes the recommendation; the next run carries the answer
        Answer run2 = fx.steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, AfterReport.choice("recommended", null));
        assertThat(run2.kind).isEqualTo("agent");
        assertThat(TextFiles.read(fx.env.briefFile(run2))).contains("CQ-1").contains("Answer: Keep both fields")
                .contains("run 2 at this stop");
        assertThat(fx.state().conflict.questions.get(0).answer).isEqualTo("Keep both fields");

        // it settles the file; the jar continues the rebase, runs the precheck (green) and pushes with the lease
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int fixedOnP1; int fromP2; }\n");
        fx.checks.green();
        Answer next = fx.after(run2);
        assertThat(next.message).contains("The restack is done").contains("P2 onto " + PrFixture.P1);
        FeatureState s = fx.state();
        assertThat(s.conflict).isNull();
        String p1 = fx.tip(PrFixture.P1);
        String p2 = fx.tip(PrFixture.P2);
        assertThat(fx.env.git.run("merge-base", "--is-ancestor", p1, p2).exitCode()).isZero();
        assertThat(fx.remoteTip(PrFixture.P2)).isEqualTo(p2);
        assertThat(s.phaseById("P2").baseCommit).isEqualTo(p1);
        assertThat(TextFiles.read(fx.env.root.resolve(BuildFakes.STATUS))).contains("fixedOnP1").contains("fromP2");
        assertThat(s.history).extracting(h -> h.event).contains(Restack.PAUSED_EVENT, ConflictPath.RUN, ConflictPath.ASKED,
                ConflictPath.ANSWERED, ConflictPath.STAGED, ConflictPath.REBASED, ConflictPath.CHECKED, Restack.DONE_EVENT);
        assertThat(fx.env.git.currentBranch()).isEqualTo(PrFixture.P2);
    }

    @Test
    void aRedPrecheckAfterTheRebaseStartsAMergeFixThroughTheAttemptLoop() throws IOException {
        restack();
        Answer run1 = fx.step();
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int fixedOnP1; int fromP2; }\n");
        fx.checks.red("Code1Test#field expected 2");
        Answer fix = fx.after(run1);
        assertThat(fix.kind).isEqualTo("agent");
        assertThat(fix.agent.name).isEqualTo("aisdlc:builder");
        assertThat(fix.agent.work).isEqualTo("P2-merge-1");
        assertThat(TextFiles.read(fx.env.briefFile(fix))).doesNotContain("{{").contains("Code1Test#field expected 2")
                .contains("attempt 1 of 4");
        assertThat(fx.state().conflict.status).isEqualTo(FeatureState.Conflict.CHECKING);

        // the builder fixes it: green, committed with the trailer, pushed
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int fixedOnP1; int fromP2; int two; }\n");
        fx.checks.green();
        Answer done = fx.after(fix);
        assertThat(done.message).contains("The restack is done");
        String fixCommit = fx.env.git.run("log", "-1", "--format=%H", "--grep=fix the build after taking in",
                PrFixture.P2).out().trim();
        assertThat(fixCommit).isNotEmpty();
        assertThat(fx.message(fixCommit)).startsWith("P2: fix the build after taking in " + PrFixture.P1)
                .contains("AI-Task: P2-merge-1");
        assertThat(fx.env.git.run("merge-base", "--is-ancestor", fixCommit, fx.remoteTip(PrFixture.P2)).exitCode())
                .as("the fix is pushed").isZero();
        assertThat(fx.state().conflict).isNull();
    }

    @Test
    void aResolverThatAlsoChangesOtherFilesGetsOneCommitThatHoldsThemAndNamesIt() throws IOException {
        // review W1: git refuses to continue while another file has unstaged changes; the jar stages the whole tree
        restack();
        Answer run1 = fx.step();
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int fixedOnP1; int fromP2; }\n");
        TextFiles.write(fx.env.root.resolve(BuildFakes.SEARCH), "class Code2 { Code1 uses; }\n");
        TextFiles.write(fx.env.root.resolve("src/main/java/com/example/status/Helper.java"), "class Helper { }\n");
        fx.checks.green();

        Answer next = fx.after(run1);

        assertThat(next.message).contains("The restack is done");
        assertThat(fx.env.git.run("rev-list", "--count", "--grep=P2-T2: P2 uses Code1", PrFixture.P2).out().trim())
                .as("one commit for the stop, not a loop of copies").isEqualTo("1");
        String settled = fx.env.git.run("log", "-1", "--format=%H", "--grep=P2-T2: P2 uses Code1", PrFixture.P2).out().trim();
        assertThat(fx.env.git.run("show", "--name-only", "--format=", settled).out())
                .contains(BuildFakes.STATUS, BuildFakes.SEARCH, "Helper.java");
        assertThat(fx.message(settled)).contains("AI-Conflict-Agent: aisdlc:resolver");
        assertThat(fx.env.git.run("status", "--porcelain").out().trim()).isEmpty();
        assertThat(fx.state().history).anyMatch(h -> ConflictPath.COMMITTED.equals(h.event));
        assertThat(fx.state().history).anyMatch(h -> ConflictPath.RUN.equals(h.event)
                && String.valueOf(h.detail.get("agent")).startsWith("aisdlc:resolver"));
    }

    @Test
    void aFileGitCannotMergeLineByLineIsTheDevelopersChoice() throws IOException {
        // review W2: git writes no markers in a binary file, and leaves the new base's version
        fx.env.git.checkout(PrFixture.P1);
        java.nio.file.Files.write(fx.env.root.resolve("logo.png"), new byte[] {0, 1, 2, 'p', '1'});
        fx.env.git.add("logo.png");
        fx.env.git.commit("P1: a logo");
        fx.env.git.checkout(PrFixture.P2);
        java.nio.file.Files.write(fx.env.root.resolve("logo.png"), new byte[] {0, 1, 2, 'p', '2'});
        fx.env.git.add("logo.png");
        fx.env.git.commit("P2-T3: another logo");
        restack();
        Answer run1 = fx.step();
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int fixedOnP1; int fromP2; }\n");

        Answer ask = fx.after(run1);

        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo(Answer.ASK_CONFLICT);
        assertThat(ask.ask.prompt).isEqualTo("Which version of logo.png?");
        assertThat(ask.ask.choices).extracting(c -> c.value).containsExactly("base", "branch");
        fx.checks.green();
        Answer done = fx.steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, AfterReport.choice("branch", null));
        assertThat(done.message).contains("The restack is done");
        assertThat(java.nio.file.Files.readAllBytes(fx.env.root.resolve("logo.png"))).isEqualTo(new byte[] {0, 1, 2, 'p', '2'});
    }

    @Test
    void aFileStagedWithItsMarkersIsStillInConflict() throws IOException {
        restack();
        fx.env.git.run("add", BuildFakes.STATUS); // by habit, markers and all

        Answer a = fx.step();

        assertThat(a.kind).as("the resolver, not a continue").isEqualTo("agent");
        assertThat(fx.state().conflict.status).isEqualTo(FeatureState.Conflict.RESOLVING);
        assertThat(TextFiles.read(fx.env.briefFile(a))).contains(BuildFakes.STATUS);
    }

    @Test
    void givingUpWhileAQuestionIsOpenEndsTheQuestionFirst() {
        // review X3
        restack();
        Answer run1 = fx.step();
        new ConflictPath(fx.env.engine).ask(TestEnv.FEATURE, new ConflictPath.NewQuestion("Which field?", null, "Both",
                List.of(), BuildFakes.STATUS));
        Answer ask = fx.after(run1);
        assertThat(ask.kind).isEqualTo("ask");

        Restack.Undone u = new HumanActions(fx.env.engine).conflictUndo(TestEnv.FEATURE);

        assertThat(fx.state().conflict).isNull();
        assertThat(fx.state().openStep).isNull();
        assertThat(u.text()).contains("Gave up the paused restack of " + PrFixture.P2);
        FeatureState s = fx.state();
        assertThat(s.history).anyMatch(h -> ConflictPath.ASKED.equals(h.event) && "Which field?".equals(h.detail.get("question")));
    }

    @Test
    void anAbandonedResolverLeavesTheConflictAsGitLeftIt() throws IOException {
        // review W9: its half-done edits must not count as settled at the next step
        restack();
        fx.step();
        TextFiles.write(fx.env.root.resolve(BuildFakes.STATUS), "class Code1 { int half; }\n");
        TextFiles.write(fx.env.root.resolve(BuildFakes.SEARCH), "class Code2 { int touched; }\n");

        String said = fx.steps.abandon(TestEnv.FEATURE, false);

        assertThat(said).contains("back as git left them");
        assertThat(TextFiles.read(fx.env.root.resolve(BuildFakes.STATUS))).contains("<<<<<<<").contains(">>>>>>>");
        assertThat(TextFiles.read(fx.env.root.resolve(BuildFakes.SEARCH))).doesNotContain("touched");
        assertThat(fx.state().history).anyMatch(h -> ConflictPath.ABANDONED.equals(h.event) && h.detail.get("patch") != null);
        Answer again = fx.step();
        assertThat(again.kind).as("the resolver runs again on the conflict").isEqualTo("agent");
    }

    @Test
    void commandsThatChangeTheTreeWaitForThePausedRebase() {
        // review W12
        restack();
        assertThat(fx.cmd("fix", "--phase", "p1")).isEqualTo(3);
        assertThat(fx.err).contains("does not run while a rebase is paused").contains("/aisdlc:merge");
        assertThat(fx.cmd("pr", "open", "--kind", "phase")).isEqualTo(3);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new Lifecycle(fx.env.engine).advance(TestEnv.FEATURE, null))
                .hasMessageContaining("state advance does not run while a rebase is paused");
        assertThat(fx.state().conflict).as("nothing changed").isNotNull();
    }

    @Test
    void undoGivesUpThePausedRestack() {
        String p2Before = fx.tip(PrFixture.P2);
        String remoteBefore = fx.remoteTip(PrFixture.P2);
        restack();
        Answer run1 = fx.step();
        fx.steps.abandon(TestEnv.FEATURE, false);
        assertThat(Restack.rebaseInProgress(new aisdlc.vcs.GitCli(fx.env.root, ProcessRunner.system())))
                .as("an abandoned resolver keeps the rebase").isTrue();

        Restack.Undone u = new HumanActions(fx.env.engine).conflictUndo(TestEnv.FEATURE);

        assertThat(u.branch()).isEqualTo(PrFixture.P2);
        assertThat(fx.tip(PrFixture.P2)).isEqualTo(p2Before);
        assertThat(fx.remoteTip(PrFixture.P2)).isEqualTo(remoteBefore);
        assertThat(fx.state().conflict).isNull();
        assertThat(run1.agent.name).isEqualTo("aisdlc:resolver");
    }
}
