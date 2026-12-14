package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanWriter;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The locks (section 8.3 item 3, section 8.9): when they start, hand-edit stops, accept-edit (O-4). */
class DocumentLocksTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        DocsFixture.toStage6(env);
    }

    Answer step() {
        return env.steps.step(TestEnv.FEATURE, "cli", false);
    }

    /** A stop that is not a hand-edit stop (the plan PR stage is a later package and stops too). */
    static boolean handEdit(Answer a) {
        return "stop".equals(a.kind) && a.stop != null && "hand-edit".equals(a.stop.kind);
    }

    /** The plan written and accepted by stage 6, committed, and the plan PR recorded as prepared (so the plan is locked). */
    void planLocked() throws IOException {
        if (!java.nio.file.Files.exists(env.featureDir().resolve("plan.md"))) {
            Answer a = step();
            DocsFixture.writePlan(env, DocsFixture.validPlan(env));
            assertThat(env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false).kind).isEqualTo("done");
        }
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
    }

    @Test
    void theLocksOfTheClarificationsStartWhenStage5IsLeftAndRecordTheQuestionsThatExisted() throws IOException {
        env.questions().add(java.util.List.of(TestEnv.q("Which name?", "developer", true, "high")));
        env.minutes(1);
        FeatureState before = env.state();
        assertThat(before.documents.clarifications.lockedAt).isNull();
        // the first step after stage 5 starts the locks (stage 6 is the planner's run)
        assertThat(step().kind).isEqualTo("agent");
        FeatureState s = env.state();
        assertThat(s.documents.clarifications.lockedAt).isNotNull();
        assertThat(s.documents.clarifications.acceptedBlob).isNotNull();
        assertThat(s.documents.patches.lockedAt).as("the patch file is locked too, though there is none").isNotNull();
        assertThat(s.documents.patches.acceptedBlob).isNull();
        assertThat(s.documents.plan.lockedAt).as("the plan is not locked before the plan PR").isNull();
        assertThat(s.history).anyMatch(h -> h.event.equals("documents.locked") && h.detail.get("questions").toString().contains("GQ-001"));
        assertThat(env.guardJson().path("run").path("agentStep").path("locked").toString())
                .contains("clarifications.md").contains("deviation-patches.yaml");
    }

    @Test
    void aHandEditOfAClarificationsStopsWithTheDifferenceAndTheWaysOut() throws IOException {
        Answer a = step();
        env.steps.abandon(TestEnv.FEATURE, false);
        Path clar = env.featureDir().resolve("clarifications.md");
        TextFiles.write(clar, TextFiles.read(clar).replace("noted.", "changed by hand."));
        Answer stop = step();
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("hand-edit");
        assertThat(stop.message).contains("docs/aisdlc/order-status/clarifications.md").contains("by hand");
        assertThat(stop.reason).contains("-- Decision: noted.").contains("+- Decision: changed by hand.");
        assertThat(stop.stop.options).anyMatch(o -> o.contains("state accept-edit docs/aisdlc/order-status/clarifications.md"));
        assertThat(a.kind).isEqualTo("agent");
        // putting it back clears the stop
        TextFiles.write(clar, TextFiles.read(clar).replace("changed by hand.", "noted."));
        assertThat(step().kind).isEqualTo("agent");
    }

    @Test
    void theDifferenceIsCutAt200Lines() throws IOException {
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        Path clar = env.featureDir().resolve("clarifications.md");
        StringBuilder more = new StringBuilder(TextFiles.read(clar));
        for (int i = 0; i < 300; i++) {
            more.append("- line ").append(i).append("\n");
        }
        TextFiles.write(clar, more.toString());
        Answer stop = step();
        assertThat(stop.reason).contains("more line(s)");
        assertThat(stop.reason.split("\n").length).isLessThan(260);
    }

    @Test
    void thePlanIsFreeUntilThePlanPrIsPreparedAndThenLocked() throws IOException {
        Answer a = step();
        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false);
        DocsFixture.writePlan(env, DocsFixture.validPlan(env, "Changed before the PR"));
        assertThat(step().kind).as("no lock yet").isEqualTo("done");
        assertThat(env.state().documents.plan.lockedAt).isNull();
        planLocked();
        assertThat(handEdit(step())).as("the lock starts, and the file is what was pushed").isFalse();
        FeatureState s = env.state();
        assertThat(s.documents.plan.lockedAt).isNotNull();
        String pushed = env.git.run("rev-parse", s.prs.get(0).headCommit + ":docs/aisdlc/order-status/plan.md").out().trim();
        assertThat(s.documents.plan.acceptedBlob).isEqualTo(pushed);
        // a hand edit of plan.md
        DocsFixture.writePlan(env, DocsFixture.plan(env).replace("Changed before the PR", "Another title"));
        Answer stop = step();
        assertThat(handEdit(stop)).isTrue();
        assertThat(stop.reason).contains("Another title");
    }

    @Test
    void theJarsOwnTicksAndFinishedByLinesAreNotHandEdits() throws IOException {
        planLocked();
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        String blob = env.state().documents.plan.acceptedBlob;
        Path plan = env.featureDir().resolve("plan.md");
        FeatureState.Work done = new FeatureState.Work(); // the jar records the work when it ticks (A5)
        done.kind = "contract-setup";
        done.status = "done";
        env.engine.store().update(TestEnv.FEATURE, st -> st.work.put("P1-T1", done));
        PlanWriter w = new PlanWriter(plan);
        w.tick("P1-T1", true);
        w.finishedBy("P1-T1", "aisdlc:builder");
        assertThat(handEdit(step())).isFalse();
        FeatureState s = env.state();
        assertThat(s.documents.plan.acceptedBlob).as("the accepted version follows the jar's marks").isNotEqualTo(blob);
        // but a hand edit next to them is found
        TextFiles.write(plan, TextFiles.read(plan).replace("FR-01", "FR-99"));
        assertThat(handEdit(step())).isTrue();
    }

    @Test
    void quickModeLocksThePlanWhenStage6IsLeft() throws IOException {
        Path other = tmp.resolve("quick");
        TestEnv q = new TestEnv(other);
        String feature = TestEnv.FEATURE;
        TextFiles.write(q.featureDir().resolve("quick-description.txt"), "Add a note field.\n");
        new StartService(q.engine).start(feature, "quick", q.featureDir().resolve("quick-description.txt"), "no");
        q.setStage(6);
        StepEngine steps = new StepEngine(q.engine);
        Answer a = steps.step(feature, "cli", false);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(TextFiles.read(q.briefFile(a))).contains("(mode: quick)").contains("Add a note field.");
        assertThat(q.state().documents.plan.lockedAt).as("stage 6 is not left yet").isNull();
        q.engine.store().update(feature, s -> s.stage = 8);
        q.engine.store().update(feature, s -> s.openStep = null);
        q.engine.store().update(feature, s -> s.run = null);
        TextFiles.write(q.featureDir().resolve("plan.md"), "# Plan: order-status\n");
        steps.step(feature, "cli", false);
        assertThat(q.state().documents.plan.lockedAt).isNotNull();
    }

    // ---- state accept-edit (O-4) ----

    @Test
    void acceptEditKeepsAClarificationsEditAndRecordsARevision() throws IOException {
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        Path clar = env.featureDir().resolve("clarifications.md");
        DocsFixture.writePlan(env, DocsFixture.validPlan(env));
        TextFiles.write(clar, TextFiles.read(clar).replace("noted.", "noted, and agreed with the BA."));
        assertThat(handEdit(step())).isTrue();
        DocumentLocks.Accepted r = new DocumentLocks(env.engine).acceptEdit(TestEnv.FEATURE,
                "docs/aisdlc/order-status/clarifications.md", "the BA confirmed it");
        assertThat(r.revision()).isEqualTo("REV-001");
        FeatureState s = env.state();
        assertThat(s.plan.revisions).singleElement().satisfies(rev -> {
            assertThat(rev.kind).isEqualTo("hand-edit");
            assertThat(rev.by).isEqualTo("developer");
            assertThat(rev.reason).contains("clarifications.md").contains("the BA confirmed it");
        });
        assertThat(DocsFixture.plan(env)).contains("### REV-001: 2026-12-13 hand-edit").contains("the BA confirmed it");
        assertThat(handEdit(step())).as("the edit is accepted").isFalse();
        assertThat(s.history).anyMatch(h -> h.event.equals("document.accepted-edit"));
    }

    @Test
    void acceptEditOfThePlanRunsTheReviseChecksExceptTheRevisionKey() throws IOException {
        planLocked();
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        Path plan = env.featureDir().resolve("plan.md");
        // a new task with no Revision line: fine for a hand edit
        String edited = TextFiles.read(plan).replace("## Deviations", """
                - [ ] P1-T3: Error responses
                  - Files: src/main/java/**/error/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: ErrorTest

                ## Deviations""");
        TextFiles.write(plan, edited);
        assertThat(handEdit(step())).isTrue();
        DocumentLocks.Accepted r = new DocumentLocks(env.engine).acceptEdit(TestEnv.FEATURE, "plan.md", "one more task");
        FeatureState s = env.state();
        assertThat(s.plan.revisions.get(0).added).containsExactly("P1-T3");
        assertThat(s.plan.revisions.get(0).kind).isEqualTo("hand-edit");
        assertThat(r.notes()).anyMatch(n -> n.contains("revision log"));
        assertThat(handEdit(step())).isFalse();
        String blob = s.documents.plan.acceptedBlob;
        assertThat(blob).isEqualTo(env.git.run("hash-object", "docs/aisdlc/order-status/plan.md").out().trim());
        assertThat(DocsFixture.plan(env)).contains("- Added: P1-T3");
    }

    @Test
    void acceptEditRefusesAnEditTheReviseChecksRefuse() throws IOException {
        planLocked();
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        Path plan = env.featureDir().resolve("plan.md");
        String before = TextFiles.read(plan);
        // a tick made by hand
        TextFiles.write(plan, before.replace("- [ ] P1-T2", "- [x] P1-T2").replace("Status of a known order", "Status"));
        DocumentLocks locks = new DocumentLocks(env.engine);
        assertExit(1, () -> locks.acceptEdit(TestEnv.FEATURE, "plan.md", "tick")).hasMessageContaining("P1-T2");
        assertThat(env.state().plan.revisions).isEmpty();
        assertThat(env.state().documents.plan.acceptedBlob).isNotEqualTo(env.git.run("hash-object", "docs/aisdlc/order-status/plan.md").out().trim());
        // the jar's own tick is not the edit: the jar ticked P1-T1, the developer changed a title
        TextFiles.write(plan, before.replace("Status of a known order", "Status of an order"));
        FeatureState.Work w = new FeatureState.Work();
        w.kind = "contract-setup";
        w.status = "done";
        env.engine.store().update(TestEnv.FEATURE, s -> s.work.put("P1-T1", w));
        new PlanWriter(plan).tick("P1-T1", true);
        assertThat(locks.acceptEdit(TestEnv.FEATURE, "plan.md", "retitled").revision()).isEqualTo("REV-001");
        assertThat(env.state().plan.revisions.get(0).changed).containsExactly("P1-T2");
    }

    @Test
    void acceptEditNeedsALockedFileAChangeAndAReason() throws IOException {
        DocumentLocks locks = new DocumentLocks(env.engine);
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        assertExit(2, () -> locks.acceptEdit(TestEnv.FEATURE, "working-notes.md", "x")).hasMessageContaining("not a locked document");
        // slice 2 (T-35): notes.md is watched as the locked documents are; with no change there is nothing to accept
        assertExit(2, () -> locks.acceptEdit(TestEnv.FEATURE, "notes.md", "x")).hasMessageContaining("nothing to accept");
        assertExit(2, () -> locks.acceptEdit(TestEnv.FEATURE, "plan.md", "x")).hasMessageContaining("not locked yet");
        assertExit(2, () -> locks.acceptEdit(TestEnv.FEATURE, "clarifications.md", " ")).hasMessageContaining("--reason");
        assertExit(2, () -> locks.acceptEdit(TestEnv.FEATURE, "clarifications.md", "x")).hasMessageContaining("no change");
        step();
        assertExit(3, () -> locks.acceptEdit(TestEnv.FEATURE, "clarifications.md", "x")).hasMessageContaining("a step is open");
    }
}
