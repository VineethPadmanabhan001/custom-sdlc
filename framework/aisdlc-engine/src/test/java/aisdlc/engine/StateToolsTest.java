package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code check state}'s checkboxes, {@code state rebuild} (O-18) and the work a question touches (DD-11). */
class StateToolsTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        DocsFixture.toStage6(env);
        DocsFixture.writePlan(env, DocsFixture.twoPhasePlan(env));
        env.engine.store().update(TestEnv.FEATURE, s -> s.plan.attempts = 1);
        ReviseRuns.syncPhases(env.engine, TestEnv.FEATURE);
    }

    void work(String id, String status) {
        FeatureState.Work w = new FeatureState.Work();
        w.kind = id.endsWith("T1") ? "contract-setup" : "task";
        w.status = status;
        env.engine.store().update(TestEnv.FEATURE, s -> s.work.put(id, w));
    }

    // ---- checkboxes ----

    @Test
    void aTickWithNoRecordAndARecordWithNoTickAreReported() {
        CheckboxCheck check = new CheckboxCheck(env.engine);
        assertThat(check.problems(TestEnv.FEATURE)).isEmpty();
        PlanWriter w = new PlanWriter(env.featureDir().resolve("plan.md"));
        w.tick("P1-T2", true);
        assertThat(check.problems(TestEnv.FEATURE)).singleElement().asString()
                .contains("task P1-T2 is ticked in plan.md").contains("no record at all");
        work("P1-T2", "stopped");
        assertThat(check.problems(TestEnv.FEATURE)).singleElement().asString().contains("its status is stopped");
        work("P1-T2", "by-hand");
        assertThat(check.problems(TestEnv.FEATURE)).isEmpty();
        work("P1-T1", "done");
        assertThat(check.problems(TestEnv.FEATURE)).singleElement().asString()
                .contains("task P1-T1 is done in the state, but its box in plan.md is not ticked");
        w.tick("P1-T1", true);
        work("P2-T1", "partial");
        w.tick("P2-T1", true);
        assertThat(check.problems(TestEnv.FEATURE)).isEmpty();
        // a done record of a task the plan does not have; work that is not a task is not looked at
        work("P3-T9", "done");
        work("P1-review", "done");
        assertThat(check.problems(TestEnv.FEATURE)).singleElement().asString().contains("P3-T9").contains("no such task");
    }

    @Test
    void thereIsNothingToCheckWithoutAPlanOrAState() throws IOException {
        Files.delete(env.featureDir().resolve("plan.md"));
        assertThat(new CheckboxCheck(env.engine).problems(TestEnv.FEATURE)).isEmpty();
        assertThat(new CheckboxCheck(env.engine).problems("no-such")).isEmpty();
    }

    // ---- rebuild ----

    void loseTheState() throws IOException {
        Files.delete(env.root.resolve(".aisdlc/local/order-status.json"));
        Files.delete(env.root.resolve(".aisdlc/local/order-status.hash"));
    }

    @Test
    void aRebuildReadsTheModeTheTicksAndTheBranches() throws IOException {
        DocsFixture.commitDocs(env, "plan");
        env.git.createAndCheckout("aisdlc/order-status/p1", null);
        env.git.createAndCheckout("aisdlc/order-status/p2", null);
        env.git.checkout("aisdlc/order-status/plan");
        PlanWriter w = new PlanWriter(env.featureDir().resolve("plan.md"));
        w.tick("P1-T1", true);
        w.finishedBy("P1-T1", "aisdlc:builder");
        w.tick("P1-T2", true);
        w.finishedBy("P1-T2", "developer");
        loseTheState();
        StateRebuild.Result r = new StateRebuild(env.engine).rebuild(TestEnv.FEATURE);
        assertThat(r.mode()).isEqualTo("full");
        assertThat(r.stage()).isEqualTo(8);
        assertThat(r.phase()).as("P1 is finished, P2 has an open task").isEqualTo(2);
        assertThat(r.tasksDone()).isEqualTo(2);
        assertThat(r.tasksTotal()).isEqualTo(3);
        FeatureState s = env.state();
        assertThat(s.rebuiltAt).isNotNull();
        assertThat(s.work.get("P1-T1").status).isEqualTo("done");
        assertThat(s.work.get("P1-T1").kind).isEqualTo("contract-setup");
        assertThat(s.work.get("P1-T1").finishedBy).isEqualTo("aisdlc:builder");
        assertThat(s.work.get("P1-T2").status).isEqualTo("by-hand");
        assertThat(s.work).doesNotContainKey("P2-T1");
        assertThat(s.phases).extracting(p -> p.id).containsExactly("P1", "P2");
        assertThat(s.phases.get(0).branch).isEqualTo("aisdlc/order-status/p1");
        assertThat(s.phases.get(0).base).isEqualTo("aisdlc/order-status/plan");
        assertThat(s.phases.get(0).baseCommit).isNotNull();
        assertThat(s.phases.get(1).base).isEqualTo("aisdlc/order-status/p1");
        assertThat(s.branches.get("plan")).isEqualTo("aisdlc/order-status/plan");
        assertThat(s.contract.name).isEqualTo("orders-api");
        assertThat(s.documents.plan.lockedAt).isNotNull();
        assertThat(s.documents.clarifications.acceptedBlob).isNotNull();
        assertThat(s.history).anyMatch(h -> h.event.equals("state.rebuilt"));
        assertThat(new CheckboxCheck(env.engine).problems(TestEnv.FEATURE)).as("the ticks and the state agree").isEmpty();
        assertThat(r.notes()).anyMatch(n -> n.contains("PR numbers, attempts"));
        assertThat(env.engine.store().check(TestEnv.FEATURE).ok()).isTrue();
    }

    @Test
    void whenEveryTaskIsTickedTheStageIsFinish() throws IOException {
        PlanWriter w = new PlanWriter(env.featureDir().resolve("plan.md"));
        for (String id : List.of("P1-T1", "P1-T2", "P2-T1")) {
            w.tick(id, true);
        }
        loseTheState();
        StateRebuild.Result r = new StateRebuild(env.engine).rebuild(TestEnv.FEATURE);
        assertThat(r.stage()).isEqualTo(11);
        assertThat(r.phase()).isEqualTo(2);
        assertThat(r.mode()).as("no phase branch and no description: full").isEqualTo("full");
    }

    @Test
    void withOnlyThePlanBranchAndADescriptionTheModeIsQuick() throws IOException {
        Path other = tmp.resolve("q");
        TestEnv q = new TestEnv(other);
        TextFiles.write(q.featureDir().resolve("quick-description.txt"), "Add a note field to the status.\n");
        new StartService(q.engine).start(TestEnv.FEATURE, "quick", q.featureDir().resolve("quick-description.txt"), "no");
        TextFiles.write(q.featureDir().resolve("plan.md"), "# Plan: order-status\n\n## Phases\n\n### P1: The change\n\n- [ ] P1-T1: Add the note field\n  - Files: src/main/java/**\n  - Requirements: QR-01\n  - Relies on: none\n  - Tests: NoteTest\n");
        Files.delete(q.root.resolve(".aisdlc/local/order-status.json"));
        Files.delete(q.root.resolve(".aisdlc/local/order-status.hash"));
        StateRebuild.Result r = new StateRebuild(q.engine).rebuild(TestEnv.FEATURE);
        assertThat(r.mode()).isEqualTo("quick");
        FeatureState s = q.state();
        assertThat(s.quick.description).isEqualTo("Add a note field to the status.");
        assertThat(s.quick.apiChange).isFalse();
        assertThat(s.skipped).extracting(k -> k.stage).containsExactly(1, 2, 3, 4, 5, 7);
        assertThat(r.stage()).isEqualTo(8);
    }

    @Test
    void aRebuildIsRefusedWhenThereIsAStateOrNoPlan() throws IOException {
        assertExit(3, () -> new StateRebuild(env.engine).rebuild(TestEnv.FEATURE)).hasMessageContaining("has a state file");
        loseTheState();
        Files.delete(env.featureDir().resolve("plan.md"));
        assertExit(3, () -> new StateRebuild(env.engine).rebuild(TestEnv.FEATURE)).hasMessageContaining("nothing to rebuild from");
        assertThat(StateRebuild.guessFeature(env.root)).isNull();
        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        assertThat(StateRebuild.guessFeature(env.root)).isEqualTo("order-status");
    }

    // ---- what a question touches ----

    @Test
    void theTasksAndPrsBuiltOnAQuestionAreFound() throws IOException {
        String clar = TextFiles.read(env.featureDir().resolve("clarifications.md"));
        TextFiles.write(env.featureDir().resolve("clarifications.md"), clar.replace("## Assumptions\n\nNone.\n\n", """
                ## Assumptions

                ### A-001: Cancel window
                - Question: GQ-001
                - Stakes: high
                - Assumed: until it ships
                - Answerer: developer

                """));
        DocsFixture.writePlan(env, DocsFixture.twoPhasePlan(env).replace("Relies on: C-001", "Relies on: C-001, A-001")
                .replace("  - Tests: ErrorTest\n", "  - Tests: ErrorTest\n").replace("Requirements: none\n  - Relies on: none\n  - Tests: ErrorTest",
                        "Requirements: none\n  - Relies on: A-001\n  - Tests: ErrorTest"));
        env.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.Phase p1 = s.phaseById("P1");
            p1.branch = "aisdlc/order-status/p1";
            FeatureState.Pr pr = new FeatureState.Pr();
            pr.kind = "phase";
            pr.phase = "P1";
            pr.branch = "aisdlc/order-status/p1";
            pr.target = "aisdlc/order-status/plan";
            pr.number = 102;
            s.prs.add(pr);
            FeatureState.Pr plan = new FeatureState.Pr();
            plan.kind = "plan";
            plan.branch = "aisdlc/order-status/plan";
            plan.number = 101;
            s.prs.add(plan);
        });
        new PlanWriter(env.featureDir().resolve("plan.md")).tick("P1-T2", true);
        AffectedWork work = new AffectedWork(env.engine);
        AffectedWork.Result r = work.forQuestion(TestEnv.FEATURE, "GQ-001");
        assertThat(r.items()).containsExactly("A-001");
        assertThat(r.tasks()).extracting(AffectedWork.TaskRef::id).containsExactly("P1-T2", "P2-T1");
        assertThat(r.tasks().get(0).done()).isTrue();
        assertThat(r.tasks().get(0).branch()).isEqualTo("aisdlc/order-status/p1");
        assertThat(r.tasks().get(1).done()).isFalse();
        assertThat(r.prs()).extracting(AffectedWork.PrRef::number).containsExactly(102);
        List<String> lines = work.lines(r);
        assertThat(lines.get(0)).isEqualTo("Built on GQ-001 (A-001):");
        assertThat(lines).anyMatch(l -> l.contains("P1-T2 Status of a known order (done, branch aisdlc/order-status/p1; relies on A-001)"))
                .anyMatch(l -> l.contains("PR #102 of aisdlc/order-status/p1 into aisdlc/order-status/plan"));
        assertThat(work.forQuestion(TestEnv.FEATURE, "GQ-009").isEmpty()).isTrue();
        assertThat(work.text(work.forQuestion(TestEnv.FEATURE, "GQ-009"))).contains("no task relies on GQ-009");
    }

    /** A page shows what the plan's check says while the planner is still writing: only Next takes the phases over. */
    @Test
    void lookingAtThePlansCheckLeavesTheStateAlone() {
        env.engine.store().update(TestEnv.FEATURE, s -> s.phases.clear());
        FeatureState s = env.state();
        ExitChecks checks = new ExitChecks(env.engine);
        assertThat(checks.look(TestEnv.FEATURE, s, 6)).isEqualTo(new PlanStage(env.engine).exitLook(TestEnv.FEATURE, s));
        assertThat(env.state().phases).isEmpty();
        checks.run(TestEnv.FEATURE, s, 6);
        assertThat(env.state().phases).hasSize(2);
    }
}
