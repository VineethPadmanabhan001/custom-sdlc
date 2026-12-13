package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Revise runs (section 8.9, DD-20): comments, split, the checks, the second attempt, the rejected text. */
class ReviseRunsTest {

    static final String NEW_TASK = """
            - [ ] P1-T3: Error responses
              - Files: src/main/java/**/error/**
              - Requirements: none
              - Relies on: none
              - Tests: ErrorTest
              - Revision: REV-001

            ## Deviations""";

    @TempDir
    Path tmp;

    TestEnv env;
    ReviseRuns runs;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        DocsFixture.toStage6(env);
        // plan written by the planner, accepted, the plan PR prepared: the plan is locked, the feature is at stage 7
        Answer a = env.steps.step(TestEnv.FEATURE, "cli", false);
        DocsFixture.writePlan(env, DocsFixture.twoPhasePlan(env));
        env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false);
        env.lifecycle.advance(TestEnv.FEATURE, null);
        DocsFixture.commitDocs(env, "plan");
        String head = env.git.headCommit();
        env.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.Pr pr = new FeatureState.Pr();
            pr.kind = "plan";
            pr.branch = s.branches.get("plan");
            pr.preparedAt = env.clock.iso();
            pr.headCommit = head;
            s.prs.add(pr);
        });
        runs = new ReviseRuns(env.engine);
    }

    Answer step() {
        return env.steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false);
    }

    void comments(String text) {
        TextFiles.write(env.featureDir().resolve("reviews/plan.md"), text);
    }

    @Test
    void aCommentsRunIsAcceptedAndRecordedCommittedAndTheLogGrows() throws IOException {
        comments("Add the error responses.\n");
        assertThat(runs.requestComments(TestEnv.FEATURE, null)).isEqualTo("REV-001");
        assertThat(env.state().plan.pendingRevise.kind).isEqualTo("comments");
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:planner");
        assertThat(a.agent.work).isEqualTo("REV-001");
        assertThat(a.agent.reason).isEqualTo("Review comments on the plan");
        String brief = TextFiles.read(env.briefFile(a));
        assertThat(brief).contains("revision REV-001").contains("Add the error responses.")
                .contains("any phase (the build has not started)").doesNotContain("{{");
        JsonNode step = env.guardJson().path("run").path("agentStep");
        assertThat(step.path("unlocked").toString()).isEqualTo("[\"plan.md\"]");
        assertThat(step.path("locked").toString()).contains("plan.md");
        assertThat(env.state().plan.pendingRevise.attempts).isEqualTo(1);

        DocsFixture.writePlan(env, DocsFixture.plan(env).replace("## Deviations", NEW_TASK));
        Answer next = after(a);
        // then stage 7 prepares the plan PR again (the branch moved before its number was recorded); this repo has no
        // remote, so the push stops the run, after the audit report commit
        assertThat(next.kind).isEqualTo("stop");
        assertThat(next.stop.kind).isEqualTo("infrastructure");
        FeatureState s = env.state();
        assertThat(s.plan.pendingRevise).isNull();
        assertThat(s.plan.revisions).singleElement().satisfies(r -> {
            assertThat(r.id).isEqualTo("REV-001");
            assertThat(r.kind).isEqualTo("comments");
            assertThat(r.by).isEqualTo("developer");
            assertThat(r.added).containsExactly("P1-T3");
        });
        assertThat(DocsFixture.plan(env)).contains("### REV-001: 2026-12-13 comments").contains("- Reason: Review comments on the plan")
                .contains("- Added: P1-T3");
        assertThat(s.documents.plan.acceptedBlob).isEqualTo(env.git.run("hash-object", "docs/aisdlc/order-status/plan.md").out().trim());
        assertThat(s.history).anyMatch(h -> h.event.equals("plan.revised"));
        // committed with the planner's trailers
        String msg = env.git.run("log", "-1", "--format=%B", "--grep=plan revision REV-001").out();
        assertThat(msg).startsWith("order-status: plan revision REV-001\n").contains("AI-Assisted: yes").contains("AI-Agent: aisdlc:planner")
                .contains("AI-Task: REV-001");
        assertThat(env.git.run("status", "--porcelain", "--", "docs/aisdlc/order-status/plan.md").out()).isBlank();
        // the next revision gets the next number, and the old task stays
        comments("More.\n");
        assertThat(runs.requestComments(TestEnv.FEATURE, "second round")).isEqualTo("REV-002");
    }

    @Test
    void aFailedRunGetsASecondRunWithTheFailuresAndTheSecondCanPass() throws IOException {
        comments("Add the error responses.\n");
        runs.requestComments(TestEnv.FEATURE, null);
        Answer a = step();
        // the planner forgets the Revision line
        DocsFixture.writePlan(env, DocsFixture.plan(env).replace("## Deviations", NEW_TASK.replace("  - Revision: REV-001\n", "")));
        Answer second = after(a);
        assertThat(second.kind).isEqualTo("agent");
        assertThat(second.agent.name).isEqualTo("aisdlc:planner");
        assertThat(TextFiles.read(env.briefFile(second))).contains("Failures from the jar's last check").contains("P1-T3")
                .contains("Revision");
        assertThat(env.state().plan.pendingRevise.attempts).isEqualTo(2);
        DocsFixture.writePlan(env, DocsFixture.plan(env).replace("  - Tests: ErrorTest\n", "  - Tests: ErrorTest\n  - Revision: REV-001\n"));
        after(second);
        assertThat(env.state().plan.pendingRevise).isNull();
        assertThat(env.state().plan.revisions).hasSize(1);
    }

    @Test
    void aRunThatFailsTwiceIsRestoredAndItsTextKeptAndTheRevisionStaysPending() throws IOException {
        comments("Edit the finished task.\n");
        runs.requestComments(TestEnv.FEATURE, null);
        String accepted = DocsFixture.plan(env);
        Answer a = step();
        String bad = accepted.replace("## Deviations", NEW_TASK.replace("  - Revision: REV-001\n", "")).replace("Hardening", "Hardening and more");
        DocsFixture.writePlan(env, bad);
        Answer second = after(a);
        DocsFixture.writePlan(env, bad + "\nstray line\n");
        Answer stop = after(second);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("invalid-result");
        assertThat(stop.reason).contains("failed its checks twice").contains("P1-T3").contains("put back");
        assertThat(DocsFixture.plan(env)).as("the accepted plan.md is back").isEqualTo(accepted);
        Path rejected = tmp.resolve("repo/.aisdlc/local/rejected/order-status-REV-001-plan.md");
        assertThat(rejected).exists();
        assertThat(TextFiles.read(rejected)).contains("stray line");
        FeatureState s = env.state();
        assertThat(s.plan.pendingRevise).isNotNull();
        assertThat(s.plan.pendingRevise.attempts).isZero();
        assertThat(s.plan.revisions).isEmpty();
        assertThat(DocsFixture.plan(env)).doesNotContain("REV-001");
        // the next step runs it again, from the accepted plan
        Answer again = step();
        assertThat(again.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(again))).contains("Failures from the jar's last check").contains("(none)");
    }

    @Test
    void theChecksProtectTickedTasksAndTicksAndTheLog() throws IOException {
        // P1-T1 is done by the jar
        FeatureState.Work w = new FeatureState.Work();
        w.kind = "contract-setup";
        w.status = "done";
        env.engine.store().update(TestEnv.FEATURE, s -> s.work.put("P1-T1", w));
        new aisdlc.plan.PlanWriter(env.featureDir().resolve("plan.md")).tick("P1-T1", true);
        comments("x\n");
        runs.requestComments(TestEnv.FEATURE, null);
        Answer a = step();
        String text = DocsFixture.plan(env);
        // the planner edits the ticked task, ticks another, and writes the log
        text = text.replace("Generate the contract-test setup", "Generate the setup").replace("- [ ] P1-T2", "- [x] P1-T2")
                .replace("## Revision log\n\nNone.", "## Revision log\n\nmine");
        DocsFixture.writePlan(env, text);
        Answer second = after(a);
        assertThat(second.kind).isEqualTo("agent");
        String brief = TextFiles.read(env.briefFile(second));
        assertThat(brief).contains("ticked task P1-T1 was edited").contains("task P1-T2 was ticked").contains("revision log was changed");
        // the ticks of the jar before the run are part of the baseline, so P1-T1 as ticked is not a failure by itself
        assertThat(brief).doesNotContain("tick of P1-T1 was removed");
    }

    @Test
    void newTasksGoOnlyWhereThePhaseRulesAllow() throws IOException {
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
        });
        // stage 8: the current phase only
        comments("x\n");
        runs.requestComments(TestEnv.FEATURE, null);
        // the working branch for the build is the phase branch; make it
        env.git.createAndCheckout("aisdlc/order-status/p1", null);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.Phase p = s.phaseById("P1");
            p.branch = "aisdlc/order-status/p1";
        });
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(a))).contains("P1 (the current phase), and no other").contains("The current phase is P1.");
        String inP2 = DocsFixture.plan(env).replace("## Deviations", """
                - [ ] P2-T2: More hardening
                  - Files: src/main/java/**/more/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: MoreTest
                  - Revision: REV-001

                ## Deviations""");
        DocsFixture.writePlan(env, inP2);
        Answer second = after(a);
        assertThat(second.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(second))).contains("new task P2-T2 is in phase P2").contains("only to P1");
    }

    @Test
    void inTheReviewStageTheNextPhaseMayReceiveTasksAndANewPhaseTakesTheNextNumber() throws IOException {
        env.git.createAndCheckout("aisdlc/order-status/p1", null);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 9;
            s.phase = 1;
            s.phaseById("P1").branch = "aisdlc/order-status/p1";
        });
        comments("x\n");
        runs.requestComments(TestEnv.FEATURE, null);
        Answer a = step();
        assertThat(TextFiles.read(env.briefFile(a))).contains("P2 (the next phase; it may be a new phase), and no other");
        // a new phase P3 is not the next one
        DocsFixture.writePlan(env, DocsFixture.plan(env).replace("## Deviations", """
                ### P3: Too far

                - [ ] P3-T1: Far task
                  - Files: src/far/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: FarTest
                  - Revision: REV-001

                ## Deviations"""));
        Answer second = after(a);
        assertThat(TextFiles.read(env.briefFile(second))).contains("P3-T1");
    }

    @Test
    void aSplitMarksTheOldTaskSupersededInThePlanAndTheState() throws IOException {
        FeatureState.Work w = new FeatureState.Work();
        w.kind = "task";
        w.status = "stopped";
        w.failed = 4;
        env.engine.store().update(TestEnv.FEATURE, s -> s.work.put("P1-T2", w));
        String id = runs.requestSplit(TestEnv.FEATURE, "P1-T2", null);
        assertThat(id).isEqualTo("REV-001");
        FeatureState.PendingRevise p = env.state().plan.pendingRevise;
        assertThat(p.kind).isEqualTo("split");
        assertThat(p.task).isEqualTo("P1-T2");
        assertThat(p.reason).isEqualTo("Split P1-T2: too big to finish (4 failed attempts)");
        Answer a = step();
        String brief = TextFiles.read(env.briefFile(a));
        assertThat(brief).contains("Task P1-T2: Status of a known order is too big to finish").contains("4 failed attempt(s)");
        String split = DocsFixture.plan(env).replace("  - Operations: getOrderStatus\n  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered\n",
                "  - Operations: getOrderStatus\n  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered\n"
                        + "  - Superseded by: P1-T3, P1-T4\n  - Revision: REV-001\n").replace("## Deviations", """
                - [ ] P1-T3: The lookup
                  - Files: src/main/java/**/lookup/**
                  - Requirements: FR-01
                  - Relies on: C-001
                  - Operations: getOrderStatus
                  - Tests: LookupTest
                  - Revision: REV-001
                - [ ] P1-T4: The derivation
                  - Files: src/main/java/**/derivation/**
                  - Requirements: FR-02
                  - Relies on: C-001
                  - Tests: DerivationTest
                  - Revision: REV-001

                ## Deviations""");
        DocsFixture.writePlan(env, split);
        after(a);
        FeatureState s = env.state();
        assertThat(s.plan.revisions).singleElement().satisfies(r -> {
            assertThat(r.kind).isEqualTo("split");
            assertThat(r.task).isEqualTo("P1-T2");
            assertThat(r.added).containsExactly("P1-T3", "P1-T4");
            assertThat(r.superseded).containsExactly("P1-T2");
        });
        assertThat(s.work.get("P1-T2").status).isEqualTo("superseded");
        assertThat(DocsFixture.plan(env)).contains("- Superseded: P1-T2").contains("### REV-001: 2026-12-13 split");
    }

    @Test
    void theRequestsAreRefusedWhenTheyCannotRun() throws IOException {
        assertExit(2, () -> runs.requestComments(TestEnv.FEATURE, null)).hasMessageContaining("no review comments");
        comments("x\n");
        assertExit(2, () -> runs.requestSplit(TestEnv.FEATURE, "P9-T9", null)).hasMessageContaining("no task P9-T9");
        new aisdlc.plan.PlanWriter(env.featureDir().resolve("plan.md")).tick("P1-T1", true);
        assertExit(2, () -> runs.requestSplit(TestEnv.FEATURE, "P1-T1", null)).hasMessageContaining("done");
        runs.requestComments(TestEnv.FEATURE, null);
        assertExit(3, () -> runs.requestComments(TestEnv.FEATURE, null)).hasMessageContaining("REV-001 is waiting");
        // the run opens: a step is open, and nothing new is asked for
        assertThat(step().kind).isEqualTo("agent");
        assertExit(3, () -> runs.requestComments(TestEnv.FEATURE, null)).hasMessageContaining("a step is open");
    }

    @Test
    void theRequestsAreRefusedBeforeThePlanExistsAndInOtherModes() throws IOException {
        Path other = tmp.resolve("other");
        TestEnv e2 = new TestEnv(other);
        DocsFixture.toStage6(e2);
        TextFiles.write(e2.featureDir().resolve("reviews/plan.md"), "x\n");
        ReviseRuns r2 = new ReviseRuns(e2.engine);
        assertExit(3, () -> r2.requestComments(TestEnv.FEATURE, null)).hasMessageContaining("not written the plan yet");
        e2.setStage(5);
        assertExit(3, () -> r2.requestComments(TestEnv.FEATURE, null)).hasMessageContaining("stage 6");
        e2.engine.store().update(TestEnv.FEATURE, s -> s.mode = "understand");
        assertExit(3, () -> r2.requestComments(TestEnv.FEATURE, null)).hasMessageContaining("understand");
    }

    @Test
    void anAbandonedReviseRunPutsThePlanBackAndDoesNotCount() throws IOException {
        comments("x\n");
        runs.requestComments(TestEnv.FEATURE, null);
        String accepted = DocsFixture.plan(env);
        Answer a = step();
        DocsFixture.writePlan(env, accepted.replace("## Deviations", NEW_TASK));
        assertThat(a.kind).isEqualTo("agent");
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(DocsFixture.plan(env)).isEqualTo(accepted);
        assertThat(env.state().plan.pendingRevise.attempts).isZero();
        assertThat(Files.exists(env.featureDir().resolve("plan.md"))).isTrue();
        // with --adopt the work is kept and checked
        Answer b = step();
        DocsFixture.writePlan(env, accepted.replace("## Deviations", NEW_TASK));
        env.steps.abandon(TestEnv.FEATURE, true);
        assertThat(env.state().plan.revisions).hasSize(1);
        assertThat(b.kind).isEqualTo("agent");
    }
}
