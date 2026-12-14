package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Stages 7, 10 and 11 against a bare remote (WP21's proof, spec sections 8.4 and 8.7; DD-18, N-3, O-3, O-41): the
 * documents commit with the agents' trailers, the audit report commit without one, the push, the PR file, {@code human}
 * {@code open-pr}, {@code pr record}, {@code done}; the answers when the branch, the tree or the push is not ready; and
 * finish.
 */
class PrStagesTest {

    @TempDir
    Path tmp;

    PrFixture fx;

    @BeforeEach
    void setUp() throws IOException {
        fx = new PrFixture(tmp);
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    @Test
    void thePlanPrIsCommittedPushedLockedHandedOverThenRecordedAndDone() throws IOException {
        fx.atStage7();
        Answer a = fx.step();

        // human open-pr, with what the developer needs in ADO (A-4); no link for a local remote (O-41)
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo("open-pr");
        assertThat(a.human.command).isEqualTo("aisdlc pr record <number>");
        assertThat(a.human.pr.branch).isEqualTo(PrFixture.PLAN_BRANCH);
        assertThat(a.human.pr.target).isEqualTo("main");
        assertThat(a.human.pr.link).isNull();
        assertThat(a.human.pr.title).isEqualTo("Plan: order-status");
        assertThat(a.human.pr.descriptionFile).isEqualTo(".aisdlc/local/pr-order-status-plan.md");
        assertThat(a.message).contains("source branch aisdlc/order-status/plan, target branch main")
                .contains("aisdlc pr record <number>").contains("Agents never merge");
        assertThat(fx.state().run).as("a human answer ends the run").isNull();

        // 1. the documents, with one AI-Agent line per agent that wrote them; 2. the audit report, with no trailer
        assertThat(fx.subjects("main")).containsExactly("order-status: documents", "order-status: audit report plan");
        String docs = fx.env.git.run("rev-parse", "HEAD~1").out().trim();
        assertThat(fx.message(docs)).isEqualTo("order-status: documents\n\nAI-Assisted: yes\nAI-Tool: GitHub Copilot\n"
                + "AI-Agent: aisdlc:griller\nAI-Agent: aisdlc:planner\nAI-Task: docs\nAI-Framework: aisdlc dev");
        assertThat(fx.files(docs)).contains("docs/aisdlc/order-status/plan.md", "docs/aisdlc/order-status/clarifications.md");
        assertThat(fx.message("HEAD")).isEqualTo("order-status: audit report plan");
        assertThat(Trailers.parse(fx.message("HEAD"))).isEmpty();
        assertThat(fx.files("HEAD")).containsExactly("docs/aisdlc/order-status/reports/plan.md");
        assertThat(TextFiles.read(fx.env.featureDir().resolve("reports/plan.md"))).contains("aisdlc/order-status/plan");
        assertThat(fx.state().documents.pendingAgents).isEmpty();
        assertThat(fx.env.git.statusPorcelain()).isEmpty();

        // 3. pushed, and plan.md locked on the pushed version (O-3)
        String head = fx.env.git.headCommit();
        assertThat(fx.remoteTip(PrFixture.PLAN_BRANCH)).isEqualTo(head);
        FeatureState s = fx.state();
        assertThat(s.documents.plan.lockedAt).isNotNull();
        assertThat(s.documents.plan.acceptedBlob).isEqualTo(fx.env.git.run("rev-parse",
                head + ":docs/aisdlc/order-status/plan.md").out().trim());

        // 4. the PR file and the record
        assertThat(s.prs).singleElement().satisfies(pr -> {
            assertThat(pr.kind).isEqualTo("plan");
            assertThat(pr.phase).isNull();
            assertThat(pr.branch).isEqualTo(PrFixture.PLAN_BRANCH);
            assertThat(pr.target).isEqualTo("main");
            assertThat(pr.headCommit).isEqualTo(head);
            assertThat(pr.preparedAt).isNotNull();
            assertThat(pr.file).isEqualTo(".aisdlc/local/pr-order-status-plan.md");
            assertThat(pr.link).isNull();
            assertThat(pr.number).isNull();
        });
        String prText = TextFiles.read(fx.env.root.resolve(".aisdlc/local/pr-order-status-plan.md"));
        assertThat(prText).startsWith("Plan: order-status\n\n").contains("AI-Assisted: yes")
                .contains("Documents written with aisdlc:griller").contains("| D-001 | Field orderId; the contract has "
                        + "orderNumber | design | API designers |").doesNotContain("{{");

        // prepared, not recorded: the same answer again, nothing new committed or pushed
        Answer again = fx.step();
        assertThat(again.human.action).isEqualTo("open-pr");
        assertThat(again.human.pr.title).isEqualTo("Plan: order-status");
        assertThat(fx.env.git.headCommit()).isEqualTo(head);
        assertThat(fx.state().prs).hasSize(1);
        assertThat(new ExitChecks(fx.env.engine).run(TestEnv.FEATURE, fx.state(), 7)).singleElement().asString()
                .contains("not recorded");
        assertThat(fx.env.lifecycle.advance(TestEnv.FEATURE, null).ok()).isFalse();

        // the developer opens the PR in ADO and records its number: done
        assertThat(fx.cmd("pr", "record", "101")).as(fx.err).isZero();
        Answer done = fx.step();
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("#101");
        assertThat(new ExitChecks(fx.env.engine).run(TestEnv.FEATURE, fx.state(), 7)).isEmpty();
        assertThat(fx.env.lifecycle.advance(TestEnv.FEATURE, null).ok()).isTrue();
        assertThat(fx.state().stage).isEqualTo(8);
    }

    @Test
    void theWrongBranchADirtyTreeAndAFailedPushAreAnsweredAndARepeatDoesNotCommitTheReportTwice() throws IOException {
        fx.atStage7();
        fx.env.git.run("checkout", "-q", "-b", "elsewhere");
        Answer wrong = fx.step();
        assertThat(wrong.kind).isEqualTo("human");
        assertThat(wrong.human.action).isEqualTo("switch-branch");
        assertThat(wrong.human.command).isEqualTo("git switch " + PrFixture.PLAN_BRANCH);
        fx.env.git.checkout(PrFixture.PLAN_BRANCH);

        TextFiles.write(fx.env.root.resolve("src/Stray.java"), "class Stray { }\n");
        Answer dirty = fx.step();
        assertThat(dirty.human.action).isEqualTo("commit-or-stash");
        assertThat(dirty.message).contains("src/Stray.java");
        Files.delete(fx.env.root.resolve("src/Stray.java"));

        fx.env.git.run("remote", "remove", "origin");
        Answer stop = fx.step();
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("infrastructure");
        assertThat(stop.reason).contains("git push").contains("aisdlc step");
        assertThat(fx.state().prs).as("nothing is recorded as prepared").isEmpty();
        assertThat(fx.subjects("main")).containsExactly("order-status: documents", "order-status: audit report plan");

        fx.env.git.run("remote", "add", "origin", fx.remote.toString());
        Answer handed = fx.step();
        assertThat(handed.human.action).isEqualTo("open-pr");
        assertThat(fx.subjects("main")).as("the report commit is not made again").containsExactly("order-status: documents",
                "order-status: audit report plan");
        assertThat(fx.remoteTip(PrFixture.PLAN_BRANCH)).isEqualTo(fx.env.git.headCommit());
    }

    @Test
    void aPhasePrTargetsTheBranchBelowAndFinishWaitsForEveryPrThenIsDone() throws IOException {
        fx.phaseBuilt(1);
        String code = fx.env.git.headCommit();
        Answer a = fx.step();
        assertThat(a.human.action).isEqualTo("open-pr");
        assertThat(a.human.pr.branch).isEqualTo(PrFixture.P1);
        assertThat(a.human.pr.target).as("the branch below (DD-10)").isEqualTo(PrFixture.PLAN_BRANCH);
        assertThat(a.human.pr.title).isEqualTo("P1: Contract tests and the order lookup (order-status)");
        assertThat(a.message).contains("Never complete a PR into a phase branch");
        assertThat(fx.subjects(code)).containsExactly("order-status: audit report p1");
        assertThat(fx.remoteTip(PrFixture.P1)).isEqualTo(fx.env.git.headCommit());
        FeatureState.Pr pr = PrSteps.prOf(fx.state(), PrFixture.P1);
        assertThat(pr.kind).isEqualTo("phase");
        assertThat(pr.phase).isEqualTo("P1");
        assertThat(pr.target).isEqualTo(PrFixture.PLAN_BRANCH);
        String text = TextFiles.read(fx.env.root.resolve(".aisdlc/local/pr-order-status-p1.md"));
        assertThat(text).contains("P1-T1").contains("Target branch: `" + PrFixture.PLAN_BRANCH + "`");
        assertThat(fx.cmd("pr", "record", "102")).as(fx.err).isZero();
        assertThat(fx.step().kind).isEqualTo("done");

        // finish: phase P2 has no PR yet
        fx.env.engine.store().update(TestEnv.FEATURE, s -> s.stage = 11);
        Answer wait = fx.step();
        assertThat(wait.kind).isEqualTo("human");
        assertThat(wait.human.action).isEqualTo("run-command");
        assertThat(wait.human.command).isEqualTo("aisdlc pr open --kind phase --phase p2");
        assertThat(new ExitChecks(fx.env.engine).run(TestEnv.FEATURE, fx.state(), 11)).singleElement().asString()
                .contains("phase P2").contains("not prepared");

        // P2 is built and its PR prepared by hand with `pr open`, but not recorded
        fx.env.engine.store().update(TestEnv.FEATURE, s -> s.stage = 8);
        fx.phaseBuilt(2);
        fx.env.engine.store().update(TestEnv.FEATURE, s -> s.stage = 11);
        assertThat(fx.cmd("pr", "open", "--kind", "phase", "--phase", "p2")).as(fx.err).isZero();
        assertThat(fx.out).contains("source branch " + PrFixture.P2 + ", target branch " + PrFixture.P1)
                .contains("aisdlc pr record <number> --branch " + PrFixture.P2);
        assertThat(fx.remoteTip(PrFixture.P2)).isEqualTo(fx.env.git.headCommit());
        Answer record = fx.step();
        assertThat(record.human.command).isEqualTo("aisdlc pr record <number> --branch " + PrFixture.P2);
        assertThat(fx.cmd("pr", "record", "103", "--branch", PrFixture.P2)).as(fx.err).isZero();

        Answer done = fx.step();
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("aisdlc report --measures").contains("Audit summary for order-status")
                .contains("PR #102").contains("PR #103");
        assertThat(new ExitChecks(fx.env.engine).run(TestEnv.FEATURE, fx.state(), 11)).isEmpty();
        Lifecycle.Moved m = fx.env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.complete()).as("stage 12 is the retro (O-114)").isFalse();
        assertThat(fx.state().stage).isEqualTo(12);
        Answer retro = fx.step();
        assertThat(retro.kind).isEqualTo("done");
        assertThat(retro.message).contains("nothing to review").contains("No model was called");
        m = fx.env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.complete()).isTrue();
        assertThat(fx.state().stage).isEqualTo(13);
        assertThat(fx.state().completedAt).isNotNull();
        assertThat(fx.step().kind).isEqualTo("done");
    }

    @Test
    void prOpenRefusesAnOpenStepAndAPlanPrInQuickModeAndSaysWhenItIsRecordedAlready() throws IOException {
        fx.phaseBuilt(1);
        assertThat(fx.cmd("pr", "open", "--kind", "phase")).as(fx.err).isZero();
        assertThat(fx.cmd("pr", "record", "102")).as(fx.err).isZero();
        assertThat(fx.cmd("pr", "open", "--kind", "phase", "--phase", "p1")).isZero();
        assertThat(fx.out).contains("recorded already: #102");
        assertThat(fx.cmd("pr", "open", "--kind", "neither")).isEqualTo(2);
        fx.env.engine.store().update(TestEnv.FEATURE, s -> s.mode = FeatureState.MODE_QUICK);
        assertThat(fx.cmd("pr", "open", "--kind", "plan")).isEqualTo(2);
        assertThat(fx.err).contains("quick mode has no plan PR");
        fx.env.engine.store().update(TestEnv.FEATURE, s -> {
            s.mode = FeatureState.MODE_FULL;
            FeatureState.OpenStep os = new FeatureState.OpenStep();
            os.id = "S-1";
            os.kind = "agent";
            os.leaseUntil = "2999-01-01T00:00:00Z";
            s.openStep = os;
        });
        assertThat(fx.cmd("pr", "open", "--kind", "phase")).isEqualTo(3);
        assertThat(fx.err).contains("a step is open");
        assertExit(2, () -> new PrSteps(fx.env.engine).planTarget(withMode(FeatureState.MODE_QUICK)));
    }

    private FeatureState withMode(String mode) {
        FeatureState s = fx.state().copy();
        s.mode = mode;
        return s;
    }

    @Test
    void checkStateReportsATickMadeByHandAndCheckPlanRunsUnderCheck() throws IOException {
        fx.atStage7();
        assertThat(fx.cmd("check", "state")).as(fx.out + fx.err).isZero();
        assertThat(fx.out).contains("passed");
        Path plan = fx.env.featureDir().resolve("plan.md");
        TextFiles.write(plan, TextFiles.read(plan).replace("- [ ] P1-T1:", "- [x] P1-T1:"));
        assertThat(fx.cmd("check", "state")).isEqualTo(1);
        assertThat(fx.out).contains("task P1-T1 is ticked in plan.md").contains("only the jar ticks");
        assertThat(fx.cmd("check", "plan", "--json")).isIn(0, 1);
        assertThat(fx.out).contains("\"check\": \"plan\"");
    }

    @Test
    void theAuditReportAndThePrFileAreWrittenFromTheTemplatesWithNoPlaceholderLeft() throws IOException {
        fx.phaseBuilt(1);
        fx.step();
        for (String f : List.of("docs/aisdlc/order-status/reports/p1.md", ".aisdlc/local/pr-order-status-p1.md")) {
            assertThat(TextFiles.read(fx.env.root.resolve(f))).as(f).doesNotContain("{{").isNotBlank();
        }
    }
}
