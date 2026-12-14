package aisdlc.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class ReviseCheckTest {

    /** P1-T1 ticked and finished, P1-T2 open, P2-T1 open. */
    static final String ACCEPTED = PlanWriter.finishedBy(PlanWriter.tick(Fixtures.PLAN, "P1-T1", true), "P1-T1", "aisdlc:builder");

    private static final String NEW_TASK = """
              - Files: src/main/java/**/extra/**
              - Requirements: FR-03
              - Relies on: none
              - Tests: ExtraTest
              - Revision: REV-001
            """;

    private static ReviseCheck.Options opts() {
        return ReviseCheck.Options.forRun("REV-001");
    }

    private static ReviseCheck.Result run(String revised) {
        return ReviseCheck.check(ACCEPTED, revised, opts(), Fixtures.inputs());
    }

    private static String addToPhase2(String plan, String id, String body) {
        return Fixtures.change(plan, "\n## Deviations", "- [ ] " + id + ": Extra work\n" + body + "\n## Deviations");
    }

    @Test
    void anUntouchedPlanPasses() {
        ReviseCheck.Result r = run(ACCEPTED);
        assertThat(r.ok()).isTrue();
        assertThat(r.added()).isEmpty();
        assertThat(r.changed()).isEmpty();
        assertThat(r.warnings()).isEmpty();
    }

    @Test
    void aNewTaskWithTheRevisionPasses() {
        String revised = addToPhase2(ACCEPTED, "P2-T2", NEW_TASK);
        ReviseCheck.Result r = ReviseCheck.check(ACCEPTED, revised,
                new ReviseCheck.Options("REV-001", ReviseCheck.allowedPhases(2, true), null, true, true), Fixtures.inputs());
        assertThat(r.failures()).isEmpty();
        assertThat(r.added()).containsExactly("P2-T2");
    }

    @Test
    void aTickedTaskEdited() {
        ReviseCheck.Result r = run(Fixtures.change(ACCEPTED, "- [x] P1-T1: Generate the contract-test setup",
                "- [x] P1-T1: Generate the contract-test setup again"));
        assertThat(r.withCode("ticked-changed")).extracting(ReviseCheck.Failure::item).containsExactly("P1-T1");

        ReviseCheck.Result keys = run(Fixtures.change(ACCEPTED, "  - Files: pom.xml, src/test/**", "  - Files: pom.xml"));
        assertThat(keys.withCode("ticked-changed")).hasSize(1);

        ReviseCheck.Result finished = run(Fixtures.change(ACCEPTED, "Finished by: aisdlc:builder", "Finished by: developer"));
        assertThat(finished.withCode("ticked-changed")).hasSize(1);

        ReviseCheck.Result gone = run(ACCEPTED.replace("- [x] P1-T1: Generate the contract-test setup", "- [x] P1-T9: Generate"));
        assertThat(gone.withCode("ticked-changed")).extracting(ReviseCheck.Failure::item).contains("P1-T1");
    }

    @Test
    void aTickAddedOrRemoved() {
        ReviseCheck.Result added = run(PlanWriter.tick(ACCEPTED, "P1-T2", true));
        assertThat(added.withCode("tick-added")).extracting(ReviseCheck.Failure::item).containsExactly("P1-T2");

        ReviseCheck.Result removed = run(PlanWriter.tick(ACCEPTED, "P1-T1", false));
        assertThat(removed.withCode("tick-removed")).extracting(ReviseCheck.Failure::item).containsExactly("P1-T1");

        String ticked = NEW_TASK;
        ReviseCheck.Result newTicked = run(addToPhase2(ACCEPTED, "P2-T2", ticked).replace("- [ ] P2-T2", "- [x] P2-T2"));
        assertThat(newTicked.withCode("tick-added")).extracting(ReviseCheck.Failure::item).containsExactly("P2-T2");
    }

    @Test
    void aMissingOrWrongRevisionKey() {
        String without = NEW_TASK.replace("  - Revision: REV-001\n", "");
        ReviseCheck.Result newTask = run(addToPhase2(ACCEPTED, "P2-T2", without));
        assertThat(newTask.withCode("revision-missing")).extracting(ReviseCheck.Failure::item).containsExactly("P2-T2");

        ReviseCheck.Result wrong = run(addToPhase2(ACCEPTED, "P2-T2", NEW_TASK.replace("REV-001", "REV-007")));
        assertThat(wrong.withCode("revision-missing")).hasSize(1);

        // A changed task needs the revision, too.
        String edited = Fixtures.change(ACCEPTED, "  - Tests: OrderListContractTest", "  - Tests: OrderListContractTest, MoreTest");
        ReviseCheck.Result changed = run(edited);
        assertThat(changed.changed()).containsExactly("P2-T1");
        assertThat(changed.withCode("revision-missing")).extracting(ReviseCheck.Failure::item).containsExactly("P2-T1");
        String marked = Fixtures.change(edited, "  - Tests: OrderListContractTest, MoreTest", "  - Tests: OrderListContractTest, MoreTest\n  - Revision: REV-001");
        assertThat(run(marked).failures()).isEmpty();

        // A hand edit has no Revision key to ask for.
        ReviseCheck.Options hand = new ReviseCheck.Options("REV-004", null, null, false, false);
        assertThat(ReviseCheck.check(ACCEPTED, edited, hand, null).failures()).isEmpty();
    }

    @Test
    void aTaskInTheWrongPhase() {
        String inP1 = Fixtures.change(ACCEPTED, "\n### P2:", "- [ ] P1-T3: Late\n" + NEW_TASK + "\n### P2:");
        ReviseCheck.Options onlyP2 = new ReviseCheck.Options("REV-001", Set.of(2), null, true, false);
        ReviseCheck.Result lower = ReviseCheck.check(ACCEPTED, inP1, onlyP2, null);
        assertThat(lower.withCode("phase-not-allowed")).extracting(ReviseCheck.Failure::item).containsExactly("P1-T3");
        assertThat(lower.withCode("phase-not-allowed").get(0).message()).contains("P2");

        // The same task is fine when phase 1 is the current phase of stage 8.
        ReviseCheck.Options stage8 = new ReviseCheck.Options("REV-001", ReviseCheck.allowedPhases(1, true), null, true, false);
        assertThat(ReviseCheck.check(ACCEPTED, inP1, stage8, null).failures()).isEmpty();
        // After the build stage, the next phase is the one.
        assertThat(ReviseCheck.allowedPhases(1, false)).containsExactly(2);
    }

    @Test
    void aNewPhaseMustBeTheNextOne() {
        String p3 = ACCEPTED.replace("\n## Deviations", "\n### P3: Later\n\n- [ ] P3-T1: Later work\n" + NEW_TASK + "\n## Deviations");
        ReviseCheck.Options onlyP3 = new ReviseCheck.Options("REV-001", Set.of(3), null, true, false);
        assertThat(ReviseCheck.check(ACCEPTED, p3, onlyP3, null).failures()).isEmpty();
        String p5 = p3.replace("P3-T1", "P5-T1").replace("### P3:", "### P5:");
        ReviseCheck.Options onlyP5 = new ReviseCheck.Options("REV-001", Set.of(5), null, true, false);
        assertThat(ReviseCheck.check(ACCEPTED, p5, onlyP5, null).withCode("phase-not-allowed")).hasSize(1);
    }

    @Test
    void aSplit() {
        String split = Fixtures.change(ACCEPTED, "  - Tests: OrderListContractTest\n",
                "  - Tests: OrderListContractTest\n  - Superseded by: P2-T2, P2-T3\n  - Revision: REV-001\n");
        split = addToPhase2(split, "P2-T2", NEW_TASK);
        split = addToPhase2(split, "P2-T3", NEW_TASK.replace("FR-03", "none").replace("  - Tests: ExtraTest\n", "  - Operations: GET /orders\n  - Tests: OtherTest\n"));
        ReviseCheck.Options o = new ReviseCheck.Options("REV-001", Set.of(2), "P2-T1", true, true);
        ReviseCheck.Result ok = ReviseCheck.check(ACCEPTED, split, o, Fixtures.inputs());
        assertThat(ok.failures()).isEmpty();
        assertThat(ok.superseded()).containsExactly("P2-T1");
        assertThat(ok.changed()).isEmpty();
        assertThat(ok.added()).containsExactly("P2-T2", "P2-T3");
        // The old task is closed and the new ones carry the requirement, so check plan has nothing to say about it.
        assertThat(ok.warnings()).isEmpty();

        // The old task is not marked.
        String unmarked = addToPhase2(ACCEPTED, "P2-T2", NEW_TASK);
        assertThat(ReviseCheck.check(ACCEPTED, unmarked, o, null).withCode("split-missing")).hasSize(1);

        // It names a task that is not new in this run.
        String badTarget = split.replace("Superseded by: P2-T2, P2-T3", "Superseded by: P2-T2, P1-T2");
        assertThat(ReviseCheck.check(ACCEPTED, badTarget, o, null).withCode("split-target"))
                .extracting(ReviseCheck.Failure::message).anyMatch(m -> m.contains("P1-T2"));

        // The task to split is gone from the plan.
        ReviseCheck.Options missing = new ReviseCheck.Options("REV-001", null, "P9-T1", true, false);
        assertThat(ReviseCheck.check(ACCEPTED, ACCEPTED, missing, null).withCode("split-missing")).hasSize(1);
    }

    @Test
    void aLateAnswerMustAddATask() {
        ReviseCheck.Options o = new ReviseCheck.Options("REV-001", null, null, true, true);
        assertThat(ReviseCheck.check(ACCEPTED, ACCEPTED, o, null).withCode("no-new-task")).hasSize(1);
    }

    @Test
    void theJarOwnsTheLogAndFinishedBy() {
        String logged = PlanWriter.appendRevision(ACCEPTED, new RevisionEntry("REV-001", "2026-12-13", "comments", "r", "developer",
                java.util.List.of(), java.util.List.of(), java.util.List.of()));
        assertThat(run(logged).withCode("log-changed")).hasSize(1);

        String finished = PlanWriter.finishedBy(ACCEPTED, "P2-T1", "aisdlc:builder");
        assertThat(run(finished).withCode("finished-by")).extracting(ReviseCheck.Failure::item).containsExactly("P2-T1");

        String newFinished = addToPhase2(ACCEPTED, "P2-T2", NEW_TASK + "  - Finished by: developer\n");
        assertThat(run(newFinished).withCode("finished-by")).hasSize(1);
    }

    @Test
    void aRunMayNotDropAnOpenTaskUnlessItIsWaivedOrDeferred() {
        String dropped = ACCEPTED.substring(0, ACCEPTED.indexOf("- [ ] P2-T1"))
                + ACCEPTED.substring(ACCEPTED.indexOf("\n## Deviations"));
        ReviseCheck.Result r = run(dropped);
        assertThat(r.removed()).containsExactly("P2-T1");
        assertThat(r.withCode("task-removed")).extracting(ReviseCheck.Failure::item).containsExactly("P2-T1");
        // check plan then finds FR-03 uncovered, which the run brought in: a failure of the run too (A11)
        assertThat(r.withCode("plan-check")).extracting(ReviseCheck.Failure::message)
                .anyMatch(m -> m.contains("requirement-uncovered") && m.contains("FR-03"));

        // listed as waived (or deferred): the removal rule passes (check plan is left out here: it is tested below)
        String waived = dropped.replace("| FR-08 | waived |", "| P2-T1 | waived | Not needed now | developer |\n| FR-08 | waived |");
        ReviseCheck.Result ok = ReviseCheck.check(ACCEPTED, waived, opts(), null);
        assertThat(ok.failures()).isEmpty();
        assertThat(ok.removed()).containsExactly("P2-T1");
        assertThat(ReviseCheck.check(ACCEPTED, waived.replace("| P2-T1 | waived |", "| P2-T1 | deferred |"), opts(), null)
                .failures()).isEmpty();

        // an accepted hand edit keeps 1b's rule: removing is allowed, check plan only warns
        ReviseCheck.Result hand = ReviseCheck.check(ACCEPTED, dropped, new ReviseCheck.Options("REV-004", null, null, false, false),
                Fixtures.inputs());
        assertThat(hand.failures()).isEmpty();
        assertThat(hand.warnings()).extracting(PlanCheck.Failure::code).contains("requirement-uncovered");
    }

    @Test
    void checkPlanFailuresARunBringsInFailItAndOnesThePlanHadStayWarnings() {
        String revised = addToPhase2(ACCEPTED, "P2-T2", NEW_TASK.replace("FR-03", "FR-77"));
        ReviseCheck.Result r = run(revised);
        assertThat(r.ok()).isFalse();
        assertThat(r.withCode("plan-check")).singleElement().satisfies(f -> assertThat(f.message())
                .contains("check plan").contains("requirement-unknown").contains("FR-77"));
        assertThat(r.warnings()).extracting(PlanCheck.Failure::code).contains("requirement-unknown");

        // the same failure in the accepted plan already: not the run's doing, so only a warning
        ReviseCheck.Result before = ReviseCheck.check(revised, revised, opts(), Fixtures.inputs());
        assertThat(before.ok()).isTrue();
        assertThat(before.warnings()).extracting(PlanCheck.Failure::code).contains("requirement-unknown");
    }

    @Test
    void theRevisionIdMustBeWellFormed() {
        ReviseCheck.Result r = ReviseCheck.check(ACCEPTED, ACCEPTED, ReviseCheck.Options.forRun("rev one"), null);
        assertThat(r.withCode("revision-id")).hasSize(1);
    }
}
