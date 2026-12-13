package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Stage 5's rule for review comments on {@code clarifications.md} (slice 1c, 6.6; O-78; WP28): a changed
 * {@code reviews/clarifications.md} runs the griller once with the comments in {@code {{reviewComments}}}, the same
 * comments do not run it again, and the run is not counted in {@code clarify.attempts}.
 */
class ClarifyCommentsTest {

    @TempDir
    Path tmp;

    TestEnv env;
    Path comments;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        DocsFixture.toStage5(env, Support::validClarifications);
        comments = env.featureDir().resolve("reviews/clarifications.md");
    }

    Answer step() {
        return env.steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false);
    }

    String brief(Answer a) {
        return TextFiles.read(env.briefFile(a));
    }

    long grillerRuns() {
        return env.state().history.stream().filter(h -> "step.issued".equals(h.event) && "aisdlc:griller".equals(h.detail.get("agent")))
                .count();
    }

    @Test
    void aChangedCommentsFileRunsTheGrillerOnceAndTheSameHashDoesNot() {
        assertThat(step().kind).as("the record passes: no griller without comments").isEqualTo("done");
        assertThat(grillerRuns()).isZero();

        ReviewComments review = new ReviewComments(env.engine);
        review.add(TestEnv.FEATURE, "clarifications.md", "C-001", "Name who owns each finding.\nAnd say why.");
        String hash = Ids.sha256(comments);

        Answer run = step();
        assertThat(run.kind).isEqualTo("agent");
        assertThat(run.agent.name).isEqualTo("aisdlc:griller");
        assertThat(run.agent.reason).isEqualTo("Review comments on the clarifications");
        assertThat(run.message).contains("review comments").contains("not counted");
        String text = brief(run);
        assertThat(text).doesNotContain("{{").contains("## Review comments").contains("### On C-001: C-001: Findings recorded")
                .contains("Name who owns each finding.\nAnd say why.").contains("reviews/");
        FeatureState s = env.state();
        assertThat(s.clarify.attempts).as("the comments run is not counted").isZero();
        assertThat(s.clarify.commentsSha256).isEqualTo(hash);
        assertThat(grillerRuns()).isEqualTo(1);

        // the griller answers in clarifications.md; the record still passes
        assertThat(after(run).kind).isEqualTo("done");
        assertThat(env.state().clarify.attempts).isZero();
        assertThat(step().kind).as("the same hash: no second run").isEqualTo("done");
        assertThat(grillerRuns()).isEqualTo(1);

        // a new comment: one more run
        review.add(TestEnv.FEATURE, "clarifications.md", "FR-01", "Say what happens to a cancelled order.");
        Answer second = step();
        assertThat(second.kind).isEqualTo("agent");
        assertThat(brief(second)).contains("Name who owns each finding.").contains("Say what happens to a cancelled order.")
                .doesNotContain("{{");
        assertThat(env.state().clarify.commentsSha256).isEqualTo(Ids.sha256(comments));
        assertThat(after(second).kind).isEqualTo("done");
        assertThat(step().kind).isEqualTo("done");
        assertThat(grillerRuns()).isEqualTo(2);
        assertThat(env.state().clarify.attempts).isZero();
    }

    @Test
    void anAbandonedCommentsRunClearsItsHashSoTheNextStepRunsItAgainAndAdoptingKeepsIt() {
        assertThat(step().kind).isEqualTo("done");
        new ReviewComments(env.engine).add(TestEnv.FEATURE, "clarifications.md", "C-001", "Name who owns each finding.");
        String hash = Ids.sha256(comments);
        Answer run = step();
        assertThat(run.agent.reason).isEqualTo("Review comments on the clarifications");
        assertThat(OpenStepView.of(env.state().openStep).dataString("comments")).isEqualTo("true");
        assertThat(env.state().clarify.commentsSha256).isEqualTo(hash);

        // WP41 (B-9): Send back after an abandon works again
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(env.state().clarify.commentsSha256).as("cleared by the abandon").isNull();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("comments.hash-cleared")
                && "clarifications.md".equals(h.detail.get("document")) && run.id.equals(h.detail.get("step")));
        Answer again = step();
        assertThat(again.kind).isEqualTo("agent");
        assertThat(again.agent.reason).isEqualTo("Review comments on the clarifications");
        assertThat(brief(again)).contains("Name who owns each finding.");
        assertThat(env.state().clarify.commentsSha256).isEqualTo(hash);

        // a lease that runs out counts as abandoned: the run is issued again
        env.minutes(24 * 60);
        Answer third = step();
        assertThat(third.kind).isEqualTo("agent");
        assertThat(third.id).isNotEqualTo(again.id);
        assertThat(third.agent.reason).isEqualTo("Review comments on the clarifications");

        // adopting keeps the work and the hash: the same comments do not run the griller again
        env.steps.abandon(TestEnv.FEATURE, true);
        assertThat(env.state().clarify.commentsSha256).isEqualTo(hash);
        assertThat(step().kind).isEqualTo("done");
        assertThat(grillerRuns()).isEqualTo(3);
        assertThat(env.state().clarify.attempts).as("comments runs are not counted").isZero();
    }

    @Test
    void anAbandonedCountedRunKeepsTheHashOfTheCommentsItCarried() throws IOException {
        java.nio.file.Files.delete(env.featureDir().resolve("clarifications.md"));
        TextFiles.write(comments, "Hand-written: keep the requirement IDs of the design.\n");
        Answer run = step();
        Answer attempt1 = after(run);
        assertThat(attempt1.agent.reason).isNull();
        String hash = env.state().clarify.commentsSha256;
        assertThat(hash).isNotNull();
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(env.state().clarify.commentsSha256).as("only a comments run clears it").isEqualTo(hash);
        Answer attempt2 = step();
        assertThat(attempt2.agent.reason).isNull();
        assertThat(attempt2.message).contains("attempt 2 of 2");
    }

    @Test
    void anEmptyCommentsFileIsNoCommentAndALockedRecordTakesNone() {
        TextFiles.write(comments, "\n  \n");
        assertThat(step().kind).isEqualTo("done");
        TextFiles.write(comments, "Hand-written: please name the owner of F-001.\n");
        env.engine.store().update(TestEnv.FEATURE, s -> s.documents.clarifications.lockedAt = "2026-12-13T10:00:00Z");
        assertThat(step().kind).as("O-78: after the lock there is no Send back").isEqualTo("done");
        assertThat(grillerRuns()).isZero();
    }

    @Test
    void theCommentsRunIsNotCountedAtTheLimitAndGetsTheFailures() {
        // two counted attempts used, and the record fails its check
        TextFiles.write(env.featureDir().resolve("clarifications.md"), "# Clarifications: order-status\n");
        env.engine.store().update(TestEnv.FEATURE, s -> s.clarify.attempts = 2);
        Answer stop = step();
        assertThat(stop.kind).isEqualTo("stop");

        TextFiles.write(comments, "Hand-written: the record is empty; fill it in.\n");
        Answer run = step();
        assertThat(run.kind).isEqualTo("agent");
        String text = brief(run);
        assertThat(text).contains("Hand-written: the record is empty; fill it in.").doesNotContain("{{");
        assertThat(text).as("the check's failures").contains("is missing");
        assertThat(env.state().clarify.attempts).isEqualTo(2);
        Answer again = after(run);
        assertThat(again.kind).as("still failing, and the limit is reached").isEqualTo("stop");
        assertThat(env.state().clarify.attempts).isEqualTo(2);
    }

    @Test
    void commentsThatCameBeforeTheRecordRunOnceThenTheAttemptsCarryThemWithoutAnotherRun() throws IOException {
        java.nio.file.Files.delete(env.featureDir().resolve("clarifications.md"));
        TextFiles.write(comments, "Hand-written: keep the requirement IDs of the design.\n");
        Answer run = step();
        assertThat(run.kind).isEqualTo("agent");
        assertThat(run.agent.reason).isEqualTo("Review comments on the clarifications");
        assertThat(env.featureDir().resolve("clarifications.md")).as("the template is copied for the run").exists();
        assertThat(env.state().clarify.attempts).isZero();
        // the griller wrote nothing useful: the counted attempts follow, with the comments and the failures, and no
        // second comments run
        Answer attempt1 = after(run);
        assertThat(attempt1.kind).isEqualTo("agent");
        assertThat(attempt1.agent.reason).isNull();
        assertThat(attempt1.message).contains("attempt 1 of 2");
        assertThat(brief(attempt1)).contains("Hand-written: keep the requirement IDs").doesNotContain("{{");
        assertThat(env.state().clarify.attempts).isEqualTo(1);
        Answer attempt2 = after(attempt1);
        assertThat(attempt2.message).contains("attempt 2 of 2");
        assertThat(grillerRuns()).isEqualTo(3);
        assertThat(env.state().clarify.attempts).isEqualTo(2);
    }
}
