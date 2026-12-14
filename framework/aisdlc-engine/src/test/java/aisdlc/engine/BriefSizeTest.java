package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Slice 2, step 2 (DD-31 rule 4; spec section 7): every brief handed out is measured, and a large one warns. */
class BriefSizeTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
    }

    private FeatureState.HistoryEntry issued() {
        return env.state().history.stream().filter(h -> h.event.equals("step.issued")).reduce((a, b) -> b).orElseThrow();
    }

    @Test
    void theBriefsCharactersAndLinesAreRecordedAndASmallOneDoesNotWarn() throws IOException {
        env.readyForGrill();
        Answer a = env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false);
        String brief = TextFiles.read(env.briefFile(a));
        FeatureState.HistoryEntry h = issued();
        assertThat(h.detail.get("briefChars")).isEqualTo(brief.length());
        assertThat(((Number) h.detail.get("briefLines")).intValue()).isEqualTo(brief.split("\n", -1).length
                - (brief.endsWith("\n") ? 1 : 0));
        assertThat(a.message).doesNotContain("briefs.maxChars");
        assertThat(env.state().history).noneMatch(e -> e.event.equals(StepEngine.BRIEF_LARGE));
    }

    @Test
    void aBriefOverTheLimitWarnsInTheMessageAndTheHistoryAndStillRuns() throws IOException {
        env.config("briefs:\n  maxChars: 100\n");
        env.readyForGrill();
        Answer a = env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false);
        assertThat(a.kind).isEqualTo(Answer.AGENT);
        int chars = TextFiles.read(env.briefFile(a)).length();
        assertThat(a.message).contains("The brief is " + chars + " characters, over briefs.maxChars 100.");
        List<FeatureState.HistoryEntry> large = env.state().history.stream()
                .filter(e -> e.event.equals(StepEngine.BRIEF_LARGE)).toList();
        assertThat(large).hasSize(1);
        assertThat(large.get(0).detail.get("briefChars")).isEqualTo(chars);
        assertThat(large.get(0).detail.get("maxChars")).isEqualTo(100);
    }

    @Test
    void anAnswerWithoutABriefIsNotMeasured() throws IOException {
        env.start();
        env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false);
        env.state().history.stream().filter(h -> h.event.equals("step.issued"))
                .forEach(h -> assertThat(h.detail).doesNotContainKey("briefChars"));
    }
}
