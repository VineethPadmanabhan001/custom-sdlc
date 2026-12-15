package aisdlc.ui.web.stages;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.engine.Answer;
import aisdlc.runner.RunView;
import aisdlc.ui.web.timeline.TimelineModel;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The words of "Your turn" for each state of the run (UI redesign, step 3), and the engine's message without its hints. */
class StageTurnTest {

    private static FeatureState state(int stage) {
        FeatureState s = new FeatureState();
        s.feature = "order-status";
        s.stage = stage;
        s.phase = 1;
        return s;
    }

    private static StageTurn turn(int stage, RunView.Status status, Answer a, String agent) {
        FeatureState s = state(stage);
        RunView v = new RunView(s.feature, status, a, agent, null, null, Instant.now(), null);
        return StageTurn.of(stage, TimelineModel.box(s, v), null, false);
    }

    private static Answer answer(String kind) {
        Answer a = new Answer();
        a.kind = kind;
        a.id = "S-1";
        return a;
    }

    @Test
    void aWorkingAgentNeedsNothingAndAWaitingOneDoes() {
        StageTurn working = turn(8, RunView.Status.AGENT_RUNNING, answer(Answer.AGENT), "aisdlc:builder");
        assertThat(working.yours()).isFalse();
        assertThat(working.ask()).isEqualTo("The builder agent is working.");
        StageTurn waiting = turn(8, RunView.Status.WAITING_FOR_APPROVAL, answer(Answer.AGENT), "aisdlc:builder");
        assertThat(waiting.yours()).isTrue();
        assertThat(waiting.caps()).isEqualTo("Your turn: the agent is waiting");
    }

    @Test
    void everyStatusHasWordsAndNoneShowsACode() {
        for (RunView.Status st : RunView.Status.values()) {
            StageTurn t = turn(8, st, null, "aisdlc:builder");
            assertThat(t.ask()).as(st.name()).isNotBlank().doesNotContain(st.name()).endsWith(".");
            assertThat(String.valueOf(t.text())).as(st.name()).doesNotContainPattern("[A-Z]{3,}_[A-Z]+");
        }
    }

    @Test
    void theReviewStagesAskToReadAndTheOthersSayTheyAreDone() {
        assertThat(turn(5, RunView.Status.IDLE, answer(Answer.DONE), null).ask()).startsWith("Read the record.");
        assertThat(turn(6, RunView.Status.IDLE, answer(Answer.DONE), null).ask()).startsWith("Read the plan.");
        StageTurn other = turn(3, RunView.Status.IDLE, answer(Answer.DONE), null);
        assertThat(other.yours()).isFalse();
        assertThat(other.ask()).isEqualTo("This stage is done.");
    }

    @Test
    void everyHumanActionHasItsOwnWords() {
        List<String> seen = new ArrayList<>();
        for (String action : Answer.HUMAN_ACTIONS) {
            Answer a = answer(Answer.HUMAN);
            a.human = new Answer.Human();
            a.human.action = action;
            StageTurn t = turn(8, RunView.Status.IDLE, a, null);
            assertThat(t.yours()).as(action).isTrue();
            assertThat(t.ask()).as(action).isNotBlank().doesNotContain(action + " ");
            seen.add(t.ask());
        }
        assertThat(seen).hasSizeGreaterThan(8);
    }

    @Test
    void theEnginesMessageIsShownWithoutTheTerminalsHint() {
        assertThat(StageTurn.said("Stage 5 (clarify) is done: clarifications.md passes its check. Run /aisdlc:next (aisdlc state "
                + "advance) to move on to stage 6.")).isEqualTo("Clarifications.md passes its check.");
        assertThat(StageTurn.said("Stage 10 (phase-pr) is done: #102 is recorded. Run /aisdlc:next (aisdlc state advance) to move "
                + "on to the next phase, or to stage 11 after the last one.")).isEqualTo("#102 is recorded.");
        assertThat(StageTurn.said("Stage 11 is over. Run /aisdlc:next (aisdlc state advance) to move on to stage 12, the retro."))
                .isEqualTo("Stage 11 is over.");
        assertThat(StageTurn.said("Work P1-T1 needs the developer.")).isEqualTo("Work P1-T1 needs the developer.");
        assertThat(StageTurn.said("Run /aisdlc:next (aisdlc state advance) to complete the feature.")).isNull();
        assertThat(StageTurn.said(null)).isNull();
    }
}
