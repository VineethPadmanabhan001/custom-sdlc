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
        assertThat(TimelineModel.box(state("full", 12), view(RunView.Status.IDLE, null)).continueIntoFull()).isFalse();
    }

    @Test
    void eachHumanActionHasItsControl() {
        assertThat(kind("advance", null)).isEqualTo(TimelineModel.HumanKind.NEXT);
        assertThat(kind("run-command", "aisdlc ingest <path-to-design.docx>")).isEqualTo(TimelineModel.HumanKind.INGEST);
        assertThat(kind("run-command", "aisdlc contract pin <path-to-contract.yaml>")).isEqualTo(TimelineModel.HumanKind.PIN);
        assertThat(kind("run-command", "aisdlc pr status")).isEqualTo(TimelineModel.HumanKind.COMMAND);
        assertThat(kind("export-questions", "aisdlc questions export")).isEqualTo(TimelineModel.HumanKind.EXPORT);
        for (String a : List.of("commit-or-stash", "switch-branch", "resolve-conflict", "switch-back")) {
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
        assertThat(rows).hasSize(12);
        assertThat(rows.get(9).status()).isEqualTo("current");
        assertThat(rows.get(9).phase()).isEqualTo("P2");
        assertThat(rows.get(10).status()).isEqualTo("skipped"); // skipped for the current phase
        assertThat(rows.get(9).badges()).extracting(TimelineModel.Badge::text).contains("skipped in P1: reviewed by hand");
        assertThat(rows.get(8).skippable()).isFalse();
        assertThat(rows.get(11).skippable()).isTrue();
        assertThat(TimelineModel.rows(state("understand", 3))).hasSize(6);
    }
}
