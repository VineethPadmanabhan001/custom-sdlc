package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What the UI's stage runner needs from the step engine (slice 1c, 6.3, 6.4, 6.6; O-62, O-63; WP28): the UI's process
 * in a step leased to it, {@link StepEngine#attachSession} and {@link StepEngine#reissue}.
 */
class StepEngineUiTest {

    static final long ME = ProcessHandle.current().pid();

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.readyForGrill();
    }

    Answer uiStep() {
        return env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_UI, false);
    }

    List<FeatureState.HistoryEntry> events(String name) {
        return env.state().history.stream().filter(h -> name.equals(h.event)).toList();
    }

    String stateText() {
        return TextFiles.read(env.root.resolve(".aisdlc/local/order-status.json"));
    }

    // ---- the UI's process ----

    @Test
    void aStepLeasedToTheUiRecordsTheUisProcessAndACliStepDoesNot() {
        Answer a = uiStep();
        assertThat(a.kind).isEqualTo("agent");
        FeatureState.OpenStep os = env.state().openStep;
        assertThat(os.frontEnd).isEqualTo("ui");
        assertThat(os.pid).isEqualTo(ME);
        assertThat(os.sdkSessionId).isNull();
        env.steps.abandon(TestEnv.FEATURE, false);
        env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false);
        assertThat(env.state().openStep.pid).isNull();
        assertThat(stateText()).doesNotContain("\"pid\"");
    }

    // ---- attachSession ----

    @Test
    void attachSessionSetsTheSessionAndTheProcessAndRecordsStepSession() {
        Answer a = uiStep();
        env.steps.attachSession(TestEnv.FEATURE, a.id, "session-1", ME);
        FeatureState.OpenStep os = env.state().openStep;
        assertThat(os.sdkSessionId).isEqualTo("session-1");
        assertThat(os.pid).isEqualTo(ME);
        assertThat(events("step.session")).singleElement().satisfies(h -> {
            assertThat(h.detail).containsEntry("id", a.id).containsEntry("sdkSessionId", "session-1");
            assertThat(((Number) h.detail.get("pid")).longValue()).isEqualTo(ME);
        });
        // a resume that failed opens a new session for the same step (6.4): kept too
        env.steps.processCheck(pid -> false);
        env.steps.attachSession(TestEnv.FEATURE, a.id, "session-2", ME + 1);
        assertThat(env.state().openStep.sdkSessionId).isEqualTo("session-2");
        assertThat(env.state().openStep.pid).isEqualTo(ME + 1);
        assertThat(events("step.session")).extracting(h -> h.detail.get("sdkSessionId")).containsExactly("session-1", "session-2");
        assertThat(stateText()).contains("\"sdkSessionId\": \"session-2\"");
        // the step is reported as usual
        Answer next = env.steps.after(TestEnv.FEATURE, a.id, a.token, StepEngine.FRONT_UI, false);
        assertThat(next.kind).isNotNull();
        assertThat(events("step.reported")).hasSize(1);
    }

    @Test
    void attachSessionIsRefusedUnlessTheStepIsTheUisOpenAgentStep() {
        Answer a = uiStep();
        assertExit(2, () -> env.steps.attachSession(TestEnv.FEATURE, a.id, " ", ME));
        assertExit(3, () -> env.steps.attachSession(TestEnv.FEATURE, "S-000000000000", "s", ME)).hasMessageContaining("no open step");
        assertExit(3, () -> env.steps.attachSession(TestEnv.FEATURE, null, "s", ME));
        // another UI process that still runs holds it
        assertExit(3, () -> env.steps.attachSession(TestEnv.FEATURE, a.id, "s", ME + 1))
                .hasMessageContaining("another UI process (" + ME + ")");
        // the CLI's step
        env.steps.abandon(TestEnv.FEATURE, false);
        Answer cli = env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false);
        assertExit(3, () -> env.steps.attachSession(TestEnv.FEATURE, cli.id, "s", ME)).hasMessageContaining("running elsewhere")
                .hasMessageContaining("cli front end");
        assertThat(env.state().openStep.sdkSessionId).isNull();
        assertThat(events("step.session")).isEmpty();
    }

    @Test
    void attachSessionIsRefusedForAnAsk() {
        Answer agent = uiStep();
        env.questions().add(List.of(TestEnv.q("Which time zone?", "developer", true, "high")));
        Answer ask = env.steps.after(TestEnv.FEATURE, agent.id, agent.token, StepEngine.FRONT_UI, false);
        assertThat(ask.kind).isEqualTo("ask");
        assertExit(3, () -> env.steps.attachSession(TestEnv.FEATURE, ask.id, "s", ME)).hasMessageContaining("only an agent step");
    }

    // ---- reissue ----

    @Test
    void reissueGivesANewTokenThatWorksAndTheOldOneIsRefused() {
        Answer first = uiStep();
        env.steps.attachSession(TestEnv.FEATURE, first.id, "session-1", ME);
        // the UI restarted: its new process resumes
        env.steps.processCheck(pid -> false);
        long newUi = ME + 7;
        Answer again = env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_UI, newUi);
        assertThat(again.token).isNotBlank().isNotEqualTo(first.token);
        assertThat(again.id).isEqualTo(first.id);
        assertThat(again.kind).isEqualTo("agent");
        assertThat(again.agent.name).isEqualTo(first.agent.name);
        assertThat(again.agent.brief).isEqualTo(first.agent.brief);
        assertThat(again.feature).isEqualTo(TestEnv.FEATURE);
        FeatureState.OpenStep os = env.state().openStep;
        assertThat(os.tokenSha256).isEqualTo(Ids.sha256(again.token));
        assertThat(os.pid).isEqualTo(newUi);
        assertThat(os.sdkSessionId).as("the session stays for the resume").isEqualTo("session-1");
        assertThat(events("step.reissued")).singleElement().satisfies(h -> {
            assertThat(h.detail).containsEntry("id", first.id).containsEntry("kind", "agent").containsEntry("frontEnd", "ui");
            assertThat(((Number) h.detail.get("pid")).longValue()).isEqualTo(newUi);
            assertThat(((Number) h.detail.get("previousPid")).longValue()).isEqualTo(ME);
        });
        assertThat(stateText()).as("no token is written").doesNotContain(first.token).doesNotContain(again.token);

        assertExit(3, () -> env.steps.after(TestEnv.FEATURE, first.id, first.token, StepEngine.FRONT_UI, false))
                .hasMessageContaining("token");
        Answer next = env.steps.after(TestEnv.FEATURE, again.id, again.token, StepEngine.FRONT_UI, false);
        assertThat(next.kind).isNotNull();
        assertThat(events("step.reported")).singleElement().satisfies(h -> assertThat(h.detail).containsEntry("id", first.id));
    }

    @Test
    void reissueByTheSameUiProcessWorksAndRecordsNoPreviousProcess() {
        Answer first = uiStep();
        Answer again = env.steps.reissue(TestEnv.FEATURE, "UI", ME);
        assertThat(again.token).isNotEqualTo(first.token);
        assertThat(events("step.reissued").get(0).detail).doesNotContainKey("previousPid");
    }

    @Test
    void reissueIsRefusedForTheClisStepAndFromTheCli() {
        Answer cli = env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false);
        assertExit(3, () -> env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_UI, ME)).hasMessageContaining("running elsewhere")
                .hasMessageContaining("cli front end");
        assertExit(3, () -> env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_CLI, ME)).hasMessageContaining("only the UI");
        assertExit(2, () -> env.steps.reissue(TestEnv.FEATURE, "web", ME));
        assertThat(env.state().openStep.tokenSha256).isEqualTo(Ids.sha256(cli.token));
        assertThat(events("step.reissued")).isEmpty();
    }

    @Test
    void reissueIsRefusedWhileAnotherLiveUiProcessHoldsTheStep() {
        Answer first = uiStep();
        // the holder (this test's own process) is alive
        assertExit(3, () -> env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_UI, ME + 1))
                .hasMessageContaining("another UI process (" + ME + ")").hasMessageContaining("still running");
        assertThat(env.state().openStep.tokenSha256).isEqualTo(Ids.sha256(first.token));
        assertThat(events("step.reissued")).isEmpty();
        // once it is gone, the new UI may take the step over
        env.steps.processCheck(pid -> pid != ME);
        assertThat(env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_UI, ME + 1).token).isNotBlank();
    }

    @Test
    void reissueIsRefusedWithNoOpenStepAndAfterTheLeaseRanOut() {
        assertExit(3, () -> env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_UI, ME)).hasMessageContaining("no open step");
        uiStep();
        env.minutes(241);
        assertExit(3, () -> env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_UI, ME)).hasMessageContaining("no open step");
        assertThat(events("step.expired")).hasSize(1);
    }

    @Test
    void reissueStartsTheLeaseAgainAndKeepsTheGuardsAgentStep() {
        uiStep();
        JsonNode before = env.guardJson().path("run");
        env.minutes(200);
        env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_UI, ME);
        FeatureState s = env.state();
        String lease = "2026-12-13T17:20:00Z"; // 10:00 + 200 min + 240 min
        assertThat(s.openStep.leaseUntil).isEqualTo(lease);
        assertThat(s.run.leaseUntil).isEqualTo(lease);
        JsonNode run = env.guardJson().path("run");
        assertThat(run.path("leaseUntil").asText()).isEqualTo(lease);
        assertThat(run.path("id").asText()).isEqualTo(before.path("id").asText());
        assertThat(run.path("agentStep")).isEqualTo(before.path("agentStep"));
        assertThat(run.path("agentStep").path("agent").asText()).isEqualTo("aisdlc:griller");
    }

    @Test
    void anAskLeasedToTheUiIsReissuedToo() {
        Answer agent = uiStep();
        env.questions().add(List.of(TestEnv.q("Which time zone?", "developer", true, "high")));
        Answer ask = env.steps.after(TestEnv.FEATURE, agent.id, agent.token, StepEngine.FRONT_UI, false);
        Answer again = env.steps.reissue(TestEnv.FEATURE, StepEngine.FRONT_UI, ME);
        assertThat(again.kind).isEqualTo("ask");
        assertThat(again.ask.questionId).isEqualTo("GQ-001");
        assertThat(env.guardJson().path("run").path("agentStep").isNull()).as("an ask is not an agent step").isTrue();
        env.questions().answer("GQ-001", "UTC", null, aisdlc.questions.Answer.UI);
        assertExit(3, () -> env.steps.after(TestEnv.FEATURE, ask.id, ask.token, StepEngine.FRONT_UI, false));
        assertThat(env.steps.after(TestEnv.FEATURE, again.id, again.token, StepEngine.FRONT_UI, false).kind).isNotNull();
    }
}
