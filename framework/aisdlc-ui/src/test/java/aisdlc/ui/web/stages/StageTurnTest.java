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
        return StageTurn.of(stage, TimelineModel.box(s, v), null, StageTurn.Done.NOTHING);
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
                + "advance) to move on to stage 6.")).isEqualTo("clarifications.md passes its check.");
        assertThat(StageTurn.said("Stage 10 (phase-pr) is done: #102 is recorded. Run /aisdlc:next (aisdlc state advance) to move "
                + "on to the next phase, or to stage 11 after the last one.")).isEqualTo("#102 is recorded.");
        assertThat(StageTurn.said("Stage 11 is over. Run /aisdlc:next (aisdlc state advance) to move on to stage 12, the retro."))
                .isEqualTo("Stage 11 is over.");
        assertThat(StageTurn.said("Work P1-T1 needs the developer.")).isEqualTo("Work P1-T1 needs the developer.");
        assertThat(StageTurn.said("Run /aisdlc:next (aisdlc state advance) to complete the feature.")).isNull();
        assertThat(StageTurn.said(null)).isNull();
    }

    @Test
    void theRunnersReasonsComeOutInWords() {
        assertThat(StageTurn.reason(null)).isNull();
        // the card's own words say these already
        assertThat(StageTurn.reason("the lease of step S-12 ran out; Run starts afresh")).isNull();
        assertThat(StageTurn.reason("step S-12 is open on the UI, but this UI does not hold it (the UI restarted). Resume it, "
                + "or abandon it.")).isNull();
        assertThat(StageTurn.reason("a step is running elsewhere: agent step S-12 on the cli front end since "
                + "2026-12-14T10:00:00Z (lease until 2026-12-14T10:45:00Z)")).startsWith("The open step is S-12, for an agent, since ")
                .endsWith(".").doesNotContain("lease");
        assertThat(StageTurn.reason("a precheck has been running since 2026-12-14T10:00:00Z (process 4242)"))
                .startsWith("A full check has been running since ").endsWith(", in process 4242.");
        assertThat(StageTurn.reason("step S-12 was abandoned from a terminal")).isEqualTo("The step was given up from a terminal.");
        assertThat(StageTurn.reason("the model is overloaded")).as("what it does not know, it shows")
                .isEqualTo("The model is overloaded");
    }

    @Test
    void theEnginesCountsComeOutAsPeopleWriteThem() {
        assertThat(StageTurn.said("1 question(s), 0 blocking, 0 open.")).isEqualTo("1 question, 0 blocking, 0 open.");
        assertThat(StageTurn.said("the check ran now: 8 open finding(s).")).isEqualTo("The check ran now: 8 open findings.");
        assertThat(StageTurn.said("no blocking finding is open after 2 round(s).")).endsWith("after 2 rounds.");
    }

    @Test
    void aFailedCheckLeavesOutTheCommandsForATerminal() {
        assertThat(StageTexts.check("the feature has no input: add the design (aisdlc ingest <docx>), a document (aisdlc input "
                + "add <file>) or a note (aisdlc note add --from <file>)"))
                .isEqualTo("The feature has no input: add the design, a document or a note");
        assertThat(StageTexts.check("the plan PR is not prepared (aisdlc/x/plan); run aisdlc step, or aisdlc pr open --kind plan"))
                .isEqualTo("The plan pull request is not prepared (aisdlc/x/plan)");
        assertThat(StageTexts.check("the plan PR's number is not recorded; open it in ADO, then: aisdlc pr record <number>"))
                .isEqualTo("The plan pull request's number is not recorded; open it in Azure DevOps, then record its number here");
        assertThat(StageTexts.check("the contract check has not run (no findings.json); run: aisdlc check contract"))
                .isEqualTo("The contract check has not run (no findings.json)");
        assertThat(StageTexts.check("phase P1 has not been reviewed: no reviewer round has run (run the review, or skip it with "
                + "`aisdlc state skip 9 --reason \"<why>\"`)")).endsWith("(run the review, or skip it)");
        assertThat(StageTexts.check("plan.md is missing")).as("a file's name is spelled as it is").isEqualTo("plan.md is missing");
        assertThat(StageTexts.check("2 differences")).isEqualTo("2 differences");
    }

    @Test
    void whatTheDeveloperDidSinceTheLastStepIsNotAskedForAgain() {
        StageTurn.Done all = new StageTurn.Done(true, true, true);
        assertThat(turn("open-pr", null, StageTurn.Done.NOTHING).ask()).startsWith("Open the pull request in Azure DevOps");
        assertThat(turn("open-pr", null, all).ask()).isEqualTo("The pull request's number is recorded. Continue to end this "
                + "stage.");
    }

    private static StageTurn turn(String action, String command, StageTurn.Done done) {
        aisdlc.engine.Answer a = aisdlc.ui.web.timeline.TimelineViews.human(action, command);
        FeatureState s = new FeatureState();
        s.feature = "order-status";
        s.stage = 10;
        return StageTurn.of(10, TimelineModel.box(s, aisdlc.ui.web.timeline.TimelineViews.idle("order-status", a)), null, done);
    }
}
