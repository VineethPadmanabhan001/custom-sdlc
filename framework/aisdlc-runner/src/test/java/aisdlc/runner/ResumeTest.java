package aisdlc.runner;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.core.FeatureState;
import aisdlc.engine.HandOff;
import aisdlc.engine.StepEngine;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Resuming after the UI stopped (6.4, O-62, O-64), with the fake engine: an open {@code ui} step whose token the new
 * runner does not hold shows {@code NEEDS_RESUME}; <b>Resume</b> re-issues it ({@code StepEngine.reissue}, the old token
 * stops working), resumes the step's session with {@code continuePendingWork} and the hand-off prompt again, or opens a
 * new session (recording {@code step.session} again) when the session is unknown or fails. No token shows anywhere.
 */
@Timeout(value = 5, unit = java.util.concurrent.TimeUnit.MINUTES)
class ResumeTest {

    static final String F = RunnerHarness.FEATURE;

    @TempDir
    Path tmp;

    /** The griller hangs in the first runner's session, so the UI stops mid-step; later turns play the story. */
    static void hangFirstTurn(RunnerHarness h) {
        AtomicInteger turns = new AtomicInteger();
        FakeCopilotEngine.Script story = StoryAgents.script(h.env);
        h.copilot().agent("aisdlc:griller", turn -> {
            if (turns.incrementAndGet() == 1) {
                turn.hang();
            }
            story.play(turn);
        });
    }

    /** Runs the griller until its session hangs, then restarts the UI. Returns the old token. */
    static String stopMidStep(RunnerHarness h) throws Exception {
        h.env.readyForGrill();
        hangFirstTurn(h);
        h.start();
        h.runner().await(F, v -> v.status() == RunView.Status.AGENT_RUNNING, RunnerHarness.WAIT);
        String oldToken = h.runner().heldTokenForTest(F);
        assertThat(oldToken).hasSize(32);
        h.restart();
        return oldToken;
    }

    @Test
    void afterARestartTheOpenStepNeedsResumeAndResumeCarriesOnItsSession() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp); LogCapture logs = new LogCapture()) {
            String oldToken = stopMidStep(h);
            FeatureState st = h.env.state();
            String stepId = st.openStep.id;
            String session = st.openStep.sdkSessionId;
            assertThat(session).isNotBlank();

            RunView v = h.view();
            assertThat(v.status()).isEqualTo(RunView.Status.NEEDS_RESUME);
            assertThat(v.stepId()).isEqualTo(stepId);
            assertThat(v.sdkSessionId()).isEqualTo(session);
            assertThat(v.agent()).isEqualTo("aisdlc:griller");
            assertThat(h.startAndSettle().status()).as("Run shows it too").isEqualTo(RunView.Status.NEEDS_RESUME);
            assertThat(h.runner().heldTokenForTest(F)).isNull();

            // the old token stops working once the step is re-issued: the resumed agent's turn tries it
            List<Integer> oldTokenRefused = new CopyOnWriteArrayList<>();
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            h.copilot().agent("aisdlc:griller", turn -> {
                try {
                    new StepEngine(h.env.engine).after(F, stepId, oldToken, "ui", false);
                    oldTokenRefused.add(0);
                } catch (aisdlc.core.AisdlcException e) {
                    oldTokenRefused.add(e.exitCode());
                }
                story.play(turn);
            });
            h.runner().resume(F);
            v = h.settle();
            assertThat(v.status()).as(v.reason()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(oldTokenRefused).containsExactly(3);

            FakeCopilotEngine.Session resumed = h.copilot().lastSession();
            assertThat(resumed.resumed()).isTrue();
            assertThat(resumed.id()).isEqualTo(session);
            assertThat(resumed.continuePendingWork()).isTrue();
            assertThat(resumed.spec().agent()).isEqualTo("aisdlc:griller");
            assertThat(resumed.prompts()).singleElement().asString().startsWith(HandOff.SENTENCE.substring(0, 22));

            FeatureState after = h.env.state();
            assertThat(after.history).anyMatch(e -> "step.reissued".equals(e.event) && stepId.equals(e.detail.get("id")));
            assertThat(after.history.stream().filter(e -> "step.session".equals(e.event))).hasSize(1);
            assertThat(after.history).anyMatch(e -> "step.reported".equals(e.event) && stepId.equals(e.detail.get("id")));
            assertExit(3, () -> h.env.steps.after(F, stepId, oldToken, "ui", false));

            // the old turn's usage (engine stopped) and the resumed one's (idle)
            assertThat(new UsageRecorder(h.env.engine.paths()).read(F)).extracting(UsageLine::outcome)
                    .containsExactly("engine-stopped", "idle");
            assertThat(h.events.text()).doesNotContain(oldToken);
            assertThat(logs.text()).doesNotContain(oldToken);
        }
    }

    @Test
    void anUnknownSessionGetsANewSessionAndStepSessionAgain() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            stopMidStep(h);
            String old = h.env.state().openStep.sdkSessionId;
            h.copilot().close();
            h.copilot(StoryAgents.register(new FakeCopilotEngine(h.env.clock), h.env)); // it knows no session
            h.runner().resume(F);
            RunView v = h.settle();
            assertThat(v.status()).as(v.reason()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(h.copilot().sessions()).singleElement().satisfies(fresh -> {
                assertThat(fresh.resumed()).as("opened, not resumed").isFalse();
                assertThat(fresh.continuePendingWork()).isNull();
                List<Object> sessions = h.env.state().history.stream().filter(e -> "step.session".equals(e.event))
                        .map(e -> e.detail.get("sdkSessionId")).toList();
                // each fake engine numbers its sessions from 1: the new one is recorded again all the same
                assertThat(sessions).containsExactly(old, fresh.id());
            });
        }
    }

    @Test
    void aResumedSessionThatFailsFallsBackToANewSession() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            stopMidStep(h);
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            h.copilot().agent("aisdlc:griller", turn -> {
                if (turn.resumed()) {
                    turn.fail("the session cannot go on");
                }
                story.play(turn);
            });
            h.runner().resume(F);
            RunView v = h.settle();
            assertThat(v.status()).as(v.reason()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            List<FakeCopilotEngine.Session> all = h.copilot().sessions();
            assertThat(all).hasSize(2);
            assertThat(all.get(0).resumed()).isTrue();
            assertThat(all.get(1).resumed()).isFalse();
            assertThat(h.env.state().history.stream().filter(e -> "step.session".equals(e.event))).hasSize(2);
        }
    }

    @Test
    void anOpenAskIsResumedAndAnsweredAfterARestart() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            String stepId = v.stepId();
            h.restart();
            assertThat(h.view().status()).isEqualTo(RunView.Status.NEEDS_RESUME);
            assertThat(h.view().answerKind()).isEqualTo("ask");
            h.runner().resume(F);
            v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(v.stepId()).isEqualTo(stepId);
            h.env.questions().acceptRecommended("GQ-001");
            h.runner().answered(F, stepId);
            assertThat(h.settle().answerKind()).isEqualTo("done");
        }
    }

    /**
     * Review fix M9, with the fake engine: after the restart the CLI carries on the interrupted turn. Its idle does not
     * end the step; the hand-off prompt's own turn does, and only then is the step reported.
     */
    @Test
    void theContinuedTurnsIdleDoesNotEndTheStepTheHandOffTurnDoes() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            stopMidStep(h);
            String session = h.env.state().openStep.sdkSessionId;
            String stepId = h.env.state().openStep.id;
            List<String> order = new CopyOnWriteArrayList<>();
            h.copilot().pendingWork(session, turn -> {
                turn.message("Carrying on where I stopped.");
                Thread.sleep(300);
                order.add("continued turn ended; reported: " + reported(h, stepId));
            });
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            h.copilot().agent("aisdlc:griller", turn -> {
                order.add("hand-off turn; reported: " + reported(h, stepId));
                story.play(turn);
            });

            h.runner().resume(F);
            RunView v = h.settle();

            assertThat(v.status()).as(v.reason()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(order).containsExactly("continued turn ended; reported: false", "hand-off turn; reported: false");
            assertThat(reported(h, stepId)).isTrue();
            FakeCopilotEngine.Session resumed = h.copilot().lastSession();
            assertThat(resumed.continuePendingWork()).isTrue();
            assertThat(resumed.prompts()).singleElement().asString().startsWith(HandOff.SENTENCE.substring(0, 22));
            assertThat(resumed.eventTypes()).containsSubsequence("session.resume", "assistant.message", "session.idle",
                    "user.message", "session.idle");
        }
    }

    static boolean reported(RunnerHarness h, String stepId) {
        return h.env.state().history.stream().anyMatch(e -> "step.reported".equals(e.event)
                && stepId.equals(e.detail.get("id")));
    }

    /** Review fix M3 (the reviewer's AskProbe): the question answered on the Q&A screen while the run needs Resume. */
    @Test
    void aQuestionAnsweredWhileTheRunNeedsResumeIsReportedAtOnceOnResume() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            String stepId = v.stepId();
            String qid = v.answer().ask.questionId;
            h.restart();
            assertThat(h.view().status()).isEqualTo(RunView.Status.NEEDS_RESUME);
            // the Q&A screen records the answer; the runner does not hold the step, so nothing is reported yet
            h.env.engine.questions(F).answer(qid, "Use the order's own currency.", null, aisdlc.questions.Answer.UI);
            assertThat(h.runner().answered(F, stepId).status()).isEqualTo(RunView.Status.NEEDS_RESUME);

            h.runner().resume(F);
            v = h.settle();
            assertThat(v.answerKind()).as(v.status() + ": " + v.reason()).isEqualTo("done");
            assertThat(h.env.state().history).anyMatch(e -> "step.reported".equals(e.event)
                    && stepId.equals(e.detail.get("id")) && qid.equals(e.detail.get("question")));
        }
    }

    @Test
    void aQuestionAnsweredWithoutTheRunnerHearingItIsReportedAtTheNextRun() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            RunView v = h.startAndSettle();
            String qid = v.answer().ask.questionId;
            h.env.questions().acceptRecommended(qid); // answered, but runner.answered never came
            v = h.startAndSettle(); // Continue
            assertThat(v.answerKind()).as(v.status() + ": " + v.reason()).isEqualTo("done");
        }
    }

    @Test
    void theLivePanelIsRebuiltFromTheClisSessionLogOnResume() throws Exception {
        Path copilotHome = tmp.resolve("copilot-home");
        RunnerSettings settings = RunnerSettings.defaults().withWatchMillis(100).withCopilotHome(copilotHome);
        try (RunnerHarness h = new RunnerHarness(tmp, settings)) {
            stopMidStep(h);
            String session = h.env.state().openStep.sdkSessionId;
            // what the CLI child wrote to its session log before the UI stopped (O-80; laptop check L9)
            Path log = copilotHome.resolve("session-state").resolve(session).resolve("events.jsonl");
            java.nio.file.Files.createDirectories(log.getParent());
            java.nio.file.Files.writeString(log, String.join("\n",
                    "{\"type\":\"session.start\",\"id\":\"e1\",\"timestamp\":\"2026-12-13T09:00:00Z\",\"data\":{\"sessionId\":\""
                            + session + "\",\"selectedModel\":\"claude-sonnet-5.5\"}}",
                    "{\"type\":\"assistant.message\",\"id\":\"e2\",\"timestamp\":\"2026-12-13T09:00:01Z\",\"data\":"
                            + "{\"content\":\"Before the restart I read the brief.\"}}") + "\n");
            assertThat(h.runner().activity(F).items(0)).isEmpty();
            h.runner().resume(F);
            assertThat(h.settle().status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(h.runner().activity(F).items(0)).anySatisfy(i -> {
                assertThat(i.summary()).contains("Before the restart");
                assertThat(i.label()).isEqualTo("griller");
            });
        }
    }

    @Test
    void resumeIsRefusedWhileTheCliHoldsTheStep() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.env.steps.step(F, "cli", false);
            h.runner().resume(F);
            RunView v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.HELD_ELSEWHERE);
            assertThat(v.reason()).contains("cli");
            assertThat(h.copilot().sessions()).isEmpty();
        }
    }
}
