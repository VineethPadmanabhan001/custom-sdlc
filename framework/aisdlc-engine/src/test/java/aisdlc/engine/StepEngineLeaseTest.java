package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link StepEngine#renewLease} (review fix B2): the UI's runner keeps the lease of the step it holds while its agent
 * works, so the guards never stand down for a live UI step. A step whose lease already ran out is not renewed.
 */
class StepEngineLeaseTest {

    static final long ME = ProcessHandle.current().pid();
    static final String F = TestEnv.FEATURE;

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.readyForGrill();
    }

    Answer uiStep() {
        return env.steps.step(F, StepEngine.FRONT_UI, false);
    }

    @Test
    void renewStartsTheStepsAndTheRunsLeaseAgainAndRewritesTheGuardFile() {
        Answer a = uiStep();
        JsonNode before = env.guardJson().path("run");
        int events = env.state().history.size();
        long revision = env.state().revision;
        env.minutes(200);

        String lease = env.steps.renewLease(F, a.id, a.token, ME);

        assertThat(lease).isEqualTo("2026-12-13T17:20:00Z"); // 10:00 + 200 min + 240 min
        FeatureState s = env.state();
        assertThat(s.openStep.leaseUntil).isEqualTo(lease);
        assertThat(s.run.leaseUntil).isEqualTo(lease);
        assertThat(s.revision).isEqualTo(revision + 1);
        assertThat(s.history).as("nothing is added to the history").hasSize(events);
        JsonNode run = env.guardJson().path("run");
        assertThat(run.path("leaseUntil").asText()).isEqualTo(lease);
        assertThat(run.path("id").asText()).isEqualTo(before.path("id").asText());
        assertThat(run.path("agentStep")).as("the same agent step").isEqualTo(before.path("agentStep"));
        assertThat(run.path("agentStep").path("agent").asText()).isEqualTo("aisdlc:griller");

        // the token still works: the step is reported as usual
        env.minutes(200); // past the first lease, inside the renewed one
        assertThat(env.steps.after(F, a.id, a.token, StepEngine.FRONT_UI, false).kind).isNotNull();
        assertThat(env.state().history).noneMatch(h -> "step.expired".equals(h.event));
    }

    @Test
    void aStepWhoseLeaseRanOutIsNotRenewedAndStartsAfreshAtTheNextStep() {
        Answer a = uiStep();
        env.minutes(241);
        long revision = env.state().revision;
        String guard = env.guardJson().toString();

        assertExit(3, () -> env.steps.renewLease(F, a.id, a.token, ME)).hasMessageContaining("ran out")
                .hasMessageContaining("Run starts afresh");

        assertThat(env.state().revision).as("nothing is written").isEqualTo(revision);
        assertThat(env.guardJson().toString()).isEqualTo(guard);
        assertThat(env.state().openStep.id).isEqualTo(a.id);
        // the next step ends it and starts afresh
        Answer fresh = uiStep();
        assertThat(fresh.id).isNotEqualTo(a.id);
        assertThat(env.state().history).anyMatch(h -> "step.expired".equals(h.event) && a.id.equals(h.detail.get("id")));
    }

    @Test
    void renewIsRefusedWithoutTheTokenForAnotherStepAndForAnotherHolder() {
        Answer a = uiStep();
        String lease = env.state().openStep.leaseUntil;
        assertExit(3, () -> env.steps.renewLease(F, a.id, null, ME)).hasMessageContaining("token");
        assertExit(3, () -> env.steps.renewLease(F, a.id, "0".repeat(32), ME)).hasMessageContaining("token");
        assertExit(3, () -> env.steps.renewLease(F, "S-000000000000", a.token, ME)).hasMessageContaining("no open step");
        assertExit(3, () -> env.steps.renewLease(F, null, a.token, ME)).hasMessageContaining("no open step");
        // another UI process that still runs holds it (this test's own process)
        assertExit(3, () -> env.steps.renewLease(F, a.id, a.token, ME + 1))
                .hasMessageContaining("another UI process (" + ME + ")");
        assertThat(env.state().openStep.leaseUntil).isEqualTo(lease);
    }

    @Test
    void renewIsRefusedForTheClisStepAndWithNoOpenStep() {
        Answer cli = env.steps.step(F, StepEngine.FRONT_CLI, false);
        assertExit(3, () -> env.steps.renewLease(F, cli.id, cli.token, ME)).hasMessageContaining("running elsewhere")
                .hasMessageContaining("cli front end");
        env.steps.abandon(F, false);
        assertExit(3, () -> env.steps.renewLease(F, cli.id, cli.token, ME)).hasMessageContaining("no open step");
    }

    @Test
    void anAskLeasedToTheUiIsRenewedWithNoAgentStepInTheGuardFile() {
        Answer agent = uiStep();
        env.questions().add(List.of(TestEnv.q("Which time zone?", "developer", true, "high")));
        Answer ask = env.steps.after(F, agent.id, agent.token, StepEngine.FRONT_UI, false);
        assertThat(ask.kind).isEqualTo("ask");
        env.minutes(100);
        String lease = env.steps.renewLease(F, ask.id, ask.token, ME);
        assertThat(env.state().openStep.leaseUntil).isEqualTo(lease);
        assertThat(env.guardJson().path("run").path("leaseUntil").asText()).isEqualTo(lease);
        assertThat(env.guardJson().path("run").path("agentStep").isNull()).isTrue();
    }
}
