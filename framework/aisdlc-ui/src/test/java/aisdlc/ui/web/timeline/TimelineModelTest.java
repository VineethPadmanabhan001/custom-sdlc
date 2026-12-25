package aisdlc.ui.web.timeline;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.engine.Answer;
import aisdlc.runner.RunView;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The timeline's rules without a server (9.4, 6.7): the main button, the human controls, the stop options, the rows. */
class TimelineModelTest {

    private static FeatureState state(String mode, int stage) {
        FeatureState s = FeatureState.create("order-status", mode, Clock.manual(Instant.parse("2026-12-13T10:00:00Z")));
        s.stage = stage;
        return s;
    }

    private static RunView view(RunView.Status status, Answer a) {
        return new RunView("order-status", status, a, null, null, null, Instant.now(), null);
    }

    private static Answer answer(String kind) {
        Answer a = new Answer();
        a.kind = kind;
        a.id = "S-1";
        return a;
    }

    @Test
    void theMainButtonFollowsTheRunsState() {
        FeatureState s = state("full", 4);
        assertThat(TimelineModel.box(s, view(RunView.Status.IDLE, null)).main()).isEqualTo(TimelineModel.Main.RUN);
        assertThat(TimelineModel.box(s, view(RunView.Status.IDLE, answer(Answer.DONE))).main())
                .isEqualTo(TimelineModel.Main.NEXT);
        assertThat(TimelineModel.box(s, view(RunView.Status.IDLE, answer(Answer.STOP))).main())
                .isEqualTo(TimelineModel.Main.CONTINUE);
        assertThat(TimelineModel.box(s, view(RunView.Status.NEEDS_RESUME, answer(Answer.AGENT))).main())
                .isEqualTo(TimelineModel.Main.RESUME);
        assertThat(TimelineModel.box(s, view(RunView.Status.ENGINE_PROBLEM, answer(Answer.AGENT))).main())
                .isEqualTo(TimelineModel.Main.RETRY);
        for (RunView.Status moving : List.of(RunView.Status.STEPPING, RunView.Status.AGENT_RUNNING,
                RunView.Status.WAITING_FOR_APPROVAL, RunView.Status.HELD_ELSEWHERE)) {
            assertThat(TimelineModel.box(s, view(moving, answer(Answer.AGENT))).main()).as(moving.name()).isNull();
        }
        TimelineModel.Box done = TimelineModel.box(s, view(RunView.Status.IDLE, answer(Answer.DONE)));
        assertThat(done.nextHighlighted()).isTrue();
        assertThat(done.showNext()).isTrue();
        // complete: no Next; understand offers Continue into full
        TimelineModel.Box complete = TimelineModel.box(state("understand", 6), view(RunView.Status.IDLE, null));
        assertThat(complete.showNext()).isFalse();
        assertThat(complete.main()).isNull();
        assertThat(complete.continueIntoFull()).isTrue();
        assertThat(TimelineModel.box(state("full", aisdlc.engine.Stages.COMPLETE), view(RunView.Status.IDLE, null))
                .continueIntoFull()).isFalse();
    }

    @Test
    void eachHumanActionHasItsControl() {
        assertThat(kind("advance", null)).isEqualTo(TimelineModel.HumanKind.NEXT);
        assertThat(kind("gather-inputs", "aisdlc input done")).isEqualTo(TimelineModel.HumanKind.GATHER_INPUTS);
        assertThat(kind("run-command", "aisdlc ingest <path-to-design.docx>")).isEqualTo(TimelineModel.HumanKind.INGEST);
        assertThat(kind("run-command", "aisdlc contract pin <path-to-contract.yaml>")).isEqualTo(TimelineModel.HumanKind.PIN);
        assertThat(kind("run-command", "aisdlc pr status")).isEqualTo(TimelineModel.HumanKind.COMMAND);
        assertThat(kind("export-questions", "aisdlc questions export")).isEqualTo(TimelineModel.HumanKind.EXPORT);
        for (String a : List.of("commit-or-stash", "switch-branch", "switch-back")) {
            assertThat(kind(a, "git status")).as(a).isEqualTo(TimelineModel.HumanKind.CHECK_AGAIN);
        }
        assertThat(kind("open-pr", null)).isEqualTo(TimelineModel.HumanKind.PR);
        assertThat(kind("retarget", null)).isEqualTo(TimelineModel.HumanKind.PR);
        assertThat(kind("restack", "aisdlc restack")).isEqualTo(TimelineModel.HumanKind.RESTACK);
        assertThat(kind("run-precheck", "aisdlc precheck")).isEqualTo(TimelineModel.HumanKind.PRECHECK);
        assertThat(kind("something-new", "x")).isEqualTo(TimelineModel.HumanKind.COMMAND);
        Answer.Human h = new Answer.Human();
        h.action = "restack";
        h.command = "aisdlc restack --onto aisdlc/order-status/p1";
        assertThat(TimelineModel.human(h).onto()).isEqualTo("aisdlc/order-status/p1");
        // slice 2, DD-30: a task waits for a linked feature; Confirm names its task
        assertThat(kind("needs", "aisdlc needs done P2-T1")).isEqualTo(TimelineModel.HumanKind.NEEDS);
        h.action = "needs";
        h.command = "aisdlc needs done P2-T1";
        assertThat(TimelineModel.human(h).task()).isEqualTo("P2-T1");
        assertThat(TimelineModel.human(h).onto()).isNull();
        h.action = "restack";
        h.command = "aisdlc restack";
        assertThat(TimelineModel.human(h).task()).isNull();
    }

    private static TimelineModel.HumanKind kind(String action, String command) {
        Answer.Human h = new Answer.Human();
        h.action = action;
        h.command = command;
        return TimelineModel.human(h).kind();
    }

    @Test
    void stopOptionsBecomeButtonsWhereAHumanActionExists() {
        assertThat(TimelineModel.option("aisdlc plan revise --split P1-T2")).extracting(o -> o.kind(), o -> o.task())
                .containsExactly(TimelineModel.OptionKind.SPLIT, "P1-T2");
        assertThat(TimelineModel.option("aisdlc task done P1-T2 --by-hand")).extracting(o -> o.kind(), o -> o.task())
                .containsExactly(TimelineModel.OptionKind.TASK_DONE, "P1-T2");
        assertThat(TimelineModel.option("aisdlc state accept-edit docs/aisdlc/f/plan.md --reason \"<why>\""))
                .extracting(o -> o.kind(), o -> o.file())
                .containsExactly(TimelineModel.OptionKind.ACCEPT_EDIT, "docs/aisdlc/f/plan.md");
        assertThat(TimelineModel.option("aisdlc state advance --feature f --override \"<reason>\"").kind())
                .isEqualTo(TimelineModel.OptionKind.OVERRIDE);
        assertThat(TimelineModel.option("aisdlc task reset P1-T2").kind()).isEqualTo(TimelineModel.OptionKind.COMMAND);
        assertThat(TimelineModel.option("finish the fix by hand, then: aisdlc commit").kind())
                .isEqualTo(TimelineModel.OptionKind.TEXT);
    }

    @Test
    void rowsFollowTheModeAndThePhase() {
        FeatureState s = state("full", 9);
        s.phase = 2;
        s.skipped.add(new FeatureState.Skip(9, "P1", "reviewed by hand", "2026-12-13T10:00:00Z"));
        s.skipped.add(new FeatureState.Skip(10, "P2", "no PR for this phase", "2026-12-13T10:00:00Z"));
        List<TimelineModel.StageRow> rows = TimelineModel.rows(s);
        assertThat(rows).hasSize(13); // 0 to 12: stage 12 is the retro since slice 2 (DD-32)
        assertThat(rows.get(9).status()).isEqualTo("current");
        assertThat(rows.get(9).phase()).isEqualTo("P2");
        assertThat(rows.get(10).status()).isEqualTo("skipped"); // skipped for the current phase
        assertThat(rows.get(9).badges()).extracting(TimelineModel.Badge::text).contains("skipped in P1: reviewed by hand");
        assertThat(rows.get(8).skippable()).isFalse();
        assertThat(rows.get(11).skippable()).isTrue();
        assertThat(rows.get(12).name()).isEqualTo("retro");
        assertThat(rows.get(12).status()).isEqualTo("not-reached");
        assertThat(rows.get(12).skippable()).isTrue();
        assertThat(rows).filteredOn(r -> r.stage() == 12).extracting(TimelineModel.StageRow::stage)
                .containsExactly(12);
        assertThat(TimelineModel.rows(state("understand", 3))).hasSize(6).noneMatch(r -> r.stage() == 12);
    }

    @Test
    void stageTwelveIsTheRetroAndTheFeatureIsCompleteAtThirteen() {
        List<TimelineModel.StageRow> at12 = TimelineModel.rows(state("quick", 12));
        assertThat(at12).hasSize(13);
        assertThat(at12.get(12).current()).isTrue();
        assertThat(at12.get(11).status()).isEqualTo("done");
        TimelineModel.Box box = TimelineModel.box(state("quick", 12), view(RunView.Status.IDLE, answer(Answer.DONE)));
        assertThat(box.complete()).as("stage 12 is not complete").isFalse();
        assertThat(box.main()).isEqualTo(TimelineModel.Main.NEXT);
        assertThat(box.showNext()).isTrue();

        FeatureState done = state("full", aisdlc.engine.Stages.COMPLETE);
        assertThat(TimelineModel.rows(done)).hasSize(13).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo("done");
            assertThat(r.skippable()).isFalse();
        });
        TimelineModel.Box complete = TimelineModel.box(done, view(RunView.Status.IDLE, null));
        assertThat(complete.complete()).isTrue();
        assertThat(complete.showNext()).isFalse();
        assertThat(complete.main()).isNull();
        // a retro run again on a complete feature shows its agent at work, with Stop agent and Abandon
        TimelineModel.Box running = TimelineModel.box(done, view(RunView.Status.AGENT_RUNNING, answer(Answer.AGENT)));
        assertThat(running.canStopAgent()).isTrue();
        assertThat(running.canAbandon()).isTrue();
        assertThat(TimelineModel.box(done, view(RunView.Status.NEEDS_RESUME, answer(Answer.AGENT))).main())
                .isEqualTo(TimelineModel.Main.RESUME);

        // review X1: a restack paused at a conflict goes on with Run, also on a complete feature, and never with Next
        done.conflict = new FeatureState.Conflict();
        TimelineModel.Box paused = TimelineModel.box(done, view(RunView.Status.IDLE, answer(Answer.DONE)));
        assertThat(paused.paused()).isTrue();
        assertThat(paused.main()).isEqualTo(TimelineModel.Main.RUN);
        assertThat(paused.showNext()).isFalse();
        FeatureState at10 = state("full", 10);
        at10.conflict = new FeatureState.Conflict();
        assertThat(TimelineModel.box(at10, view(RunView.Status.IDLE, answer(Answer.DONE))).main())
                .as("not Next while the tree is in the middle of a rebase").isEqualTo(TimelineModel.Main.RUN);
    }

    // ---- slice 2, step 1 (6.8) ----

    @Test
    void stageOneReadsGatherInputsAndItsBoxOffersContinue() {
        assertThat(TimelineModel.stageName(1)).isEqualTo("Gather inputs");
        assertThat(TimelineModel.stageName(0)).isEqualTo(aisdlc.engine.Stages.name(0));
        assertThat(TimelineModel.stageName(4)).isEqualTo(aisdlc.engine.Stages.name(4));
        assertThat(aisdlc.engine.Stages.name(1)).as("the engine keeps its name (O-96)").isEqualTo("ingest");
        List<TimelineModel.StageRow> rows = TimelineModel.rows(state("full", 1));
        assertThat(rows.get(1).name()).isEqualTo("Gather inputs");
        assertThat(rows.get(1).current()).isTrue();

        Answer a = answer(Answer.HUMAN);
        a.human = new Answer.Human();
        a.human.action = "gather-inputs";
        a.human.command = "aisdlc input done";
        TimelineModel.Box box = TimelineModel.box(state("full", 1), view(RunView.Status.IDLE, a));
        assertThat(box.human().kind()).isEqualTo(TimelineModel.HumanKind.GATHER_INPUTS);
        assertThat(box.main()).isEqualTo(TimelineModel.Main.CONTINUE);
        assertThat(box.nextHighlighted()).isFalse();
    }

    @Test
    void stageThreeCarriesTheBadgeWhenTheFeatureHasNoDesign() {
        FeatureState s = state("full", 4);
        assertThat(TimelineModel.rows(s, true).get(3).badges()).extracting(TimelineModel.Badge::text)
                .containsExactly("no design mapping table");
        assertThat(TimelineModel.rows(s, false).get(3).badges()).isEmpty();
        assertThat(TimelineModel.rows(s).get(3).badges()).isEmpty();
        // a skipped stage 3 checks nothing, so it has no such badge
        s.skipped.add(new FeatureState.Skip(3, "no contract change", "2026-12-13T10:00:00Z"));
        assertThat(TimelineModel.rows(s, true).get(3).badges()).extracting(TimelineModel.Badge::kind)
                .containsExactly("skipped");
    }

    @Test
    void eachGrillingRoundShowsTheTracksThatRan() {
        FeatureState s = state("full", 5);
        Clock clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
        s.record(clock, "grill.round.completed", new java.util.LinkedHashMap<>(java.util.Map.of("round", 1)));
        java.util.Map<String, Object> second = new java.util.LinkedHashMap<>();
        second.put("round", 2);
        second.put("tracks", List.of("functional", "technical"));
        s.record(clock, "grill.round.completed", second);
        java.util.Map<String, Object> third = new java.util.LinkedHashMap<>();
        third.put("round", 3);
        third.put("tracks", List.of("technical"));
        s.record(clock, "grill.round.completed", third);
        s.record(clock, "grill.run.completed", new java.util.LinkedHashMap<>(java.util.Map.of("round", 3,
                "track", "technical")));
        List<TimelineModel.StageRow> rows = TimelineModel.rows(s);
        assertThat(rows.get(4).badges()).extracting(TimelineModel.Badge::text)
                .containsExactly("round 1: functional", "round 2: functional and technical", "round 3: technical");
        assertThat(rows.get(5).badges()).isEmpty();
    }

    @Test
    void newKnowledgeSinceTheClarificationsIsABadgeOfTheCurrentStage() {
        FeatureState s = state("full", 8);
        assertThat(TimelineModel.rows(s)).allSatisfy(r -> assertThat(r.badges()).isEmpty());
        s.knowledgeOrNew();
        assertThat(TimelineModel.rows(s)).as("knowledge, but nothing new").allSatisfy(r -> assertThat(r.badges()).isEmpty());
        s.knowledge.newSinceClarifications.addAll(List.of("integration.order-store", "resilience.timeouts"));
        List<TimelineModel.StageRow> rows = TimelineModel.rows(s);
        assertThat(rows.get(8).badges()).extracting(b -> b.kind() + " " + b.css() + " " + b.text()).containsExactly(
                "new-knowledge warn new knowledge since the clarifications: integration.order-store, resilience.timeouts");
        assertThat(rows.stream().filter(r -> r.stage() != 8)).allSatisfy(r -> assertThat(r.badges()).isEmpty());
    }

    @Test
    void theWarningsOfTheLastAdvanceAreReadFromTheHistory() {
        FeatureState s = state("full", 7);
        Clock clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
        assertThat(TimelineModel.advanceWarnings(s)).isEmpty();
        java.util.Map<String, Object> first = new java.util.LinkedHashMap<>();
        first.put("from", 5);
        first.put("warnings", List.of("skill resilience.timeouts is not listed"));
        s.record(clock, "state.advance", first);
        assertThat(TimelineModel.advanceWarnings(s)).containsExactly("skill resilience.timeouts is not listed");
        s.record(clock, "knowledge.waived", new java.util.LinkedHashMap<>(java.util.Map.of("id", "x.y")));
        assertThat(TimelineModel.advanceWarnings(s)).as("other events do not count").hasSize(1);
        // the last advance warned about nothing: nothing is shown
        s.record(clock, "state.advance", new java.util.LinkedHashMap<>(java.util.Map.of("from", 6)));
        assertThat(TimelineModel.advanceWarnings(s)).isEmpty();
    }
}
