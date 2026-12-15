package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Notes;
import aisdlc.questions.Question;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Slice 2, step 1 (DD-27, T-5, D-074; spec 6.2, 6.3): the functional and technical runs of a grilling round. */
class GrillTracksTest {

    @TempDir
    Path tmp;

    TestEnv env;
    GatherInputs inputs;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        inputs = new GatherInputs(env.engine);
    }

    private Answer step() {
        return env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false);
    }

    private Answer after(Answer a) {
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
    }

    private static NewQuestion tq(String text, String answerer) {
        return new NewQuestion(text, "why " + text, "rec " + text, answerer, false, "medium", List.of(), List.of(),
                List.of(), null);
    }

    @Test
    void withoutATechnicalSourceEachRoundIsOneFunctionalRunAsBefore() throws IOException {
        env.readyForGrill();
        Answer a = step();
        assertThat(a.message).doesNotContain("functional run");
        String brief = TextFiles.read(env.briefFile(a));
        assertThat(brief).contains("grilling round 1").doesNotContain("Other documents");
        env.questions().add(List.of(TestEnv.q("Q one", "developer", false, "low")));
        assertThat(after(a).kind).isEqualTo("ask");
        FeatureState s = env.state();
        assertThat(s.history).noneMatch(h -> h.event.equals(GrillStage.RUN_DONE));
        assertThat(s.history.stream().filter(h -> h.event.equals(GrillStage.ROUND_DONE)).findFirst().orElseThrow().detail)
                .doesNotContainKey("tracks");
        assertThat(env.questions().all().get(0).track).as("no track stored for a functional question").isNull();
    }

    @Test
    void aNoteAddsATechnicalRunInAFreshContextThatSeesTheFunctionalQuestions() throws IOException {
        env.readyForGrill();
        inputs.noteAdd(TestEnv.FEATURE, "This becomes the utility project util-x, in its own repo.", Notes.CHAT);
        Answer functional = step();
        assertThat(functional.message).contains("functional run");
        env.questions().add(List.of(TestEnv.q("Which time zone?", "developer", false, "low")));
        Answer technical = after(functional);
        assertThat(technical.kind).isEqualTo("agent");
        assertThat(technical.message).contains("technical run").contains("round 1");
        String brief = TextFiles.read(env.briefFile(technical));
        assertThat(brief).contains("technical grilling for order-status, round 1")
                .contains("DN-001").contains("util-x")
                .contains("GQ-001 [open; for developer] Which time zone?")
                .doesNotContain("{{");
        env.questions().add(List.of(tq("Which groupId does util-x take?", "tech-lead")));
        assertThat(env.questions().get("GQ-002").orElseThrow().track()).as("the jar sets the run's track").isEqualTo("technical");
        Answer next = after(technical);
        assertThat(next.kind).isEqualTo("ask");
        FeatureState s = env.state();
        assertThat(s.grill.round).isEqualTo(1);
        assertThat(s.grill.due).isEmpty();
        assertThat(s.history.stream().filter(h -> h.event.equals(GrillStage.ROUND_DONE)).toList()).hasSize(1);
        assertThat(s.history.stream().filter(h -> h.event.equals(GrillStage.ROUND_DONE)).findFirst().orElseThrow()
                .detail.get("tracks")).isEqualTo(List.of("functional", "technical"));
        assertThat(s.history.stream().filter(h -> h.event.equals(GrillStage.RUN_DONE)).toList()).hasSize(2);
    }

    @Test
    void aLaterRoundRunsOnlyTheTrackWithWork() throws IOException {
        env.readyForGrill();
        inputs.noteAdd(TestEnv.FEATURE, "Use the shared client.", Notes.CHAT);
        Answer functional = step();
        env.questions().add(List.of(TestEnv.q("BA rule?", "ba", false, "low")));
        Answer technical = after(functional);
        env.questions().add(List.of(tq("Pool size?", "tech-lead")));
        Answer export = after(technical);
        assertThat(export.kind).isEqualTo("human");
        assertThat(export.human.action).isEqualTo("export-questions");
        assertThat(export.human.command).contains("questions export");
        env.questions().export();
        env.minutes(2);
        // only the tech lead answered: the round runs the technical track alone (one griller run, not two)
        env.questions().answerFor("GQ-002", "twenty", "Lee", null);
        Answer r2 = step();
        assertThat(r2.kind).isEqualTo("agent");
        assertThat(r2.message).contains("round 2");
        assertThat(TextFiles.read(env.briefFile(r2))).contains("technical grilling");
        assertThat(env.state().grill.due).containsExactly("technical");
    }

    @Test
    void aSourceAddedAfterRoundOneRunsItsTrackOnce() throws IOException {
        env.readyForGrill();
        Answer a = step();
        assertThat(after(a).kind).isEqualTo("done");
        inputs.noteAdd(TestEnv.FEATURE, "Retry each call twice.", Notes.CHAT);
        Answer t = step();
        assertThat(t.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(t))).contains("technical grilling").contains("Retry each call twice.");
        assertThat(after(t).kind).as("the track saw the note: nothing more to do").isEqualTo("done");
    }

    @Test
    void aFeatureWithNothingToGrillIsDone() throws IOException {
        env.start();
        env.setStage(4);
        Answer a = step();
        assertThat(a.kind).isEqualTo("done");
        assertThat(a.message).contains("nothing to grill");
    }

    // ---- leaving stage 4 although the questioning agent never ran: a warning, never a failure ----

    @Test
    void leavingTheStageBeforeTheGrillerRanWarnsAndMovesOn() throws IOException {
        env.readyForGrill();
        env.setStage(4);
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.ok()).as("it warns, it never blocks").isTrue();
        assertThat(m.overridden()).as("no override is asked for").isFalse();
        assertThat(m.warnings()).singleElement().asString().contains("the questioning agent (griller) has not run")
                .contains("nobody has looked for open questions").contains("aisdlc step");
        assertThat(env.state().stage).isEqualTo(5);
        // the move keeps what it warned about, for the UI and the audit trail
        assertThat(env.state().history.stream().filter(h -> h.event.equals("state.advance")).reduce((a, b) -> b).orElseThrow()
                .detail.get("warnings").toString()).contains("has not run");
    }

    @Test
    void leavingAnEmptyStageWarnsThatThereWasNothingToAskAbout() throws IOException {
        env.start();
        env.setStage(4);
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).warnings()).singleElement().asString()
                .contains("has not run").contains("no design, no document and no note");
    }

    @Test
    void aRunThatAskedNothingLeavesNoWarning() throws IOException {
        env.readyForGrill();
        assertThat(after(step()).kind).as("no question asked").isEqualTo("done");
        assertThat(env.questions().all()).isEmpty();
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).warnings()).isEmpty();
    }

    @Test
    void aRunThatWasGivenUpStillWarnsAndARebuiltStateNever() throws IOException {
        env.readyForGrill();
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        FeatureState s = env.state();
        assertThat(new GrillStage(env.engine).exitWarnings(TestEnv.FEATURE, s)).as("it never reported").hasSize(1);
        s.rebuiltAt = "2026-12-15T10:00:00Z";
        assertThat(new GrillStage(env.engine).exitWarnings(TestEnv.FEATURE, s)).as("its history is lost: nobody can say")
                .isEmpty();
    }

    @Test
    void anAbandonedFirstRunOpensANewRoundAsBefore() throws IOException {
        env.readyForGrill();
        inputs.noteAdd(TestEnv.FEATURE, "Use the shared client.", Notes.CHAT);
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(env.state().grill.due).isEmpty();
        Answer again = step();
        assertThat(again.kind).isEqualTo("agent");
        assertThat(again.message).contains("round 2");
    }

    @Test
    void theClarifyBriefAsksForTechnicalRequirementsOnlyWithATechnicalSource() throws IOException {
        env.readyForGrill();
        String plain = env.steps.briefs().technicalRecord(TestEnv.FEATURE).get("technicalRecord");
        assertThat(plain).isEmpty();
        inputs.noteAdd(TestEnv.FEATURE, "Use the shared client.", Notes.CHAT);
        assertThat(env.steps.briefs().technicalRecord(TestEnv.FEATURE).get("technicalRecord"))
                .contains("## Technical requirements");
        assertThat(Question.TRACKS).containsExactly("functional", "technical");
    }
}
