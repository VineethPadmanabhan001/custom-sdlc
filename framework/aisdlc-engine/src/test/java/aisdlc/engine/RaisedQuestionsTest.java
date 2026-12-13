package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Questions raised since stage 5 (section 8.3 item 7): asked, exported, and their answers are late answers. */
class RaisedQuestionsTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.start();
        env.ingest();
        env.pin();
        env.checkContract();
        // GQ-001 is an old question: open, for the developer, never asked (it was left to a batch round)
        env.questions().add(List.of(TestEnv.q("An old question the grilling left open", "developer", false, "low")));
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        env.setStage(5);
        env.minutes(1);
        env.lifecycle.advance(TestEnv.FEATURE, null);
        env.minutes(1);
    }

    Answer step() {
        return env.steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false);
    }

    @Test
    void aDeveloperQuestionRaisedLaterIsAskedBeforeTheStageContinuesAndOldOnesAreNot() {
        assertThat(step().kind).as("the first step starts the locks").isEqualTo("agent");
        env.steps.abandon(TestEnv.FEATURE, false);
        env.questions().add(List.of(TestEnv.q("Should the builder cap the page size?", "developer", true, "high")));
        Answer ask = step();
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.questionId).isEqualTo("GQ-002");
        assertThat(ask.ask.type).as("1a's shape").isNull();
        assertThat(ask.ask.record).contains("questions answer GQ-002");
        assertThat(env.state().grill.asked).contains("GQ-002");
        // asked again from the open step, not twice as a new one
        assertThat(step().open).isTrue();
        // the answer is recorded; the answer is a late answer, so the griller runs next
        env.minutes(1);
        env.questions().answer("GQ-002", "Yes, 100.", null);
        Answer next = after(ask);
        assertThat(next.kind).isEqualTo("agent");
        assertThat(next.agent.name).isEqualTo("aisdlc:griller");
        assertThat(TextFiles.read(env.briefFile(next))).contains("GQ-002").contains("Yes, 100.").doesNotContain("{{");
        // GQ-001 was never asked
        assertThat(env.state().grill.asked).doesNotContain("GQ-001");
    }

    @Test
    void anAbandonedAskIsAskedAgain() {
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        env.questions().add(List.of(TestEnv.q("Cap the page size?", "developer", false, "low")));
        Answer ask = step();
        assertThat(ask.kind).isEqualTo("ask");
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(env.state().grill.asked).doesNotContain("GQ-002");
        assertThat(step().ask.questionId).isEqualTo("GQ-002");
    }

    @Test
    void questionsForOthersLeaveThroughTheExport() {
        step();
        env.steps.abandon(TestEnv.FEATURE, false);
        env.questions().add(List.of(TestEnv.q("What is the cancel window?", "ba", true, "high"),
                TestEnv.q("Is the amount a decimal string?", "api-designer", false, "medium")));
        Answer human = step();
        assertThat(human.kind).isEqualTo("human");
        assertThat(human.human.action).isEqualTo("export-questions");
        assertThat(human.human.command).contains("questions export --format md");
        assertThat(human.message).contains("GQ-002").contains("GQ-003").doesNotContain("GQ-001");
        assertThat(env.state().run).isNull();
        assertThat(step().kind).isEqualTo("human");
        env.questions().export();
        assertThat(step().kind).as("exported: the stage goes on").isEqualTo("agent");
    }

    @Test
    void nothingIsAskedInUnderstandModeBeforeTheLockOrWithoutAQuestionsFile() throws IOException {
        Path other = tmp.resolve("o");
        TestEnv e2 = new TestEnv(other);
        e2.start();
        e2.setStage(6);
        // no questions file, no lock: nothing to do for the interceptor, the plan stage runs
        Answer a = new StepEngine(e2.engine).step(TestEnv.FEATURE, "cli", false);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:planner");
    }
}
