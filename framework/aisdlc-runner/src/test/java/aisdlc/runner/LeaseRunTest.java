package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.EngineException;
import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.copilot.PermissionReply;
import aisdlc.core.FeatureState;
import aisdlc.guard.GuardState;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Review fix B2: an agent step of the UI never runs with the guards off. The runner renews the step's lease, the run's
 * and {@code guard.json}'s when it starts, retries or resumes a turn, and while the turn runs. A step whose lease
 * already ran out is not run again: <b>Retry</b> is refused with "Run starts afresh", and <b>Run</b> starts afresh.
 */
@Timeout(value = 5, unit = java.util.concurrent.TimeUnit.MINUTES)
class LeaseRunTest {

    static final String F = RunnerHarness.FEATURE;

    @TempDir
    Path tmp;

    /** Moves the recorded leases (the open step's, the run's, guard.json's) to {@code minutes} from now. */
    static void leaseEndsIn(RunnerHarness h, long minutes) {
        String until = h.env.clock.isoPlusMinutes(minutes);
        h.env.engine.store().update(F, st -> {
            st.openStep.leaseUntil = until;
            st.run.leaseUntil = until;
        });
        GuardState gs = GuardState.read(h.env.root);
        GuardState.write(h.env.root, new GuardState.Run(gs.run().id(), until, gs.run().agentStep()), gs.webTools());
    }

    static Instant stateLease(RunnerHarness h) {
        return Instant.parse(h.env.state().openStep.leaseUntil);
    }

    static Instant guardLease(RunnerHarness h) {
        return Instant.parse(GuardState.read(h.env.root).run().leaseUntil());
    }

    /** At least 200 of the 240 minutes ahead: renewed. */
    static boolean renewed(Instant until) {
        return until.isAfter(Instant.now().plus(Duration.ofMinutes(200)));
    }

    /** The reviewer's probe (LeaseProbe): an engine problem, the lease runs out, then Retry. */
    @Test
    void retryOfAStepWhoseLeaseRanOutDoesNotRunTheAgentAndRunStartsAfresh() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().failStart(EngineException.Kind.NOT_SIGNED_IN);
            h.start();
            RunView v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
            String stepId = v.stepId();

            leaseEndsIn(h, -5); // the approval was left overnight
            v = h.view();
            assertThat(v.status()).as("Retry is no longer offered").isEqualTo(RunView.Status.IDLE);
            assertThat(v.reason()).contains("ran out").contains("Run starts afresh");

            AtomicBoolean ran = new AtomicBoolean();
            h.copilot().failStart(null);
            h.copilot().agent("aisdlc:griller", turn -> ran.set(true));
            h.runner().retry(F);
            v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.reason()).contains("lease of step " + stepId + " ran out").contains("Run starts afresh");
            assertThat(ran).as("no agent works with the guards off").isFalse();
            assertThat(h.copilot().sessions()).isEmpty();
            assertThat(h.permissions.runsEnded()).containsExactly(F);

            // Run starts afresh: the expired step ends, a new one runs with a new lease
            h.copilot().agent("aisdlc:griller", StoryAgents.script(h.env));
            v = h.startAndSettle();
            assertThat(v.status()).as(v.reason()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            FeatureState s = h.env.state();
            assertThat(s.history).anyMatch(e -> "step.expired".equals(e.event) && stepId.equals(e.detail.get("id")));
            assertThat(renewed(stateLease(h))).isTrue();
        }
    }

    @Test
    void aTurnThatRetryStartsRenewsTheLeaseFirstSoTheGuardsStayOn() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().failStart(EngineException.Kind.NOT_SIGNED_IN);
            h.start();
            assertThat(h.settle().status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);

            leaseEndsIn(h, 1); // not yet out, but it would run out during the turn
            List<FakeCopilotEngine.ToolOutcome> outcomes = new CopyOnWriteArrayList<>();
            List<Instant> leaseDuringTurn = new CopyOnWriteArrayList<>();
            h.permissions.autoReply(ask -> PermissionReply.reject("shown on screen"));
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            h.copilot().failStart(null);
            h.copilot().agent("aisdlc:griller", turn -> {
                leaseDuringTurn.add(guardLease(h));
                outcomes.add(turn.tool("powershell").arg("command", "git push origin main")
                        .asks("shell", Map.of("fullCommandText", "git push origin main")).run());
                String p = h.env.root.resolve(".aisdlc/local/state/x.json").toString();
                outcomes.add(turn.tool("edit").arg("path", p).asks("write", Map.of("fileName", p)).run());
                story.play(turn);
            });
            h.runner().retry(F);
            RunView v = h.settle();

            assertThat(v.status()).as(v.reason()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(renewed(leaseDuringTurn.get(0))).as("guard.json was renewed before the turn").isTrue();
            assertThat(outcomes).allSatisfy(o -> {
                assertThat(o.denied()).as("the guard refuses it").isTrue();
                assertThat(o.reply()).as("it never reaches the screen").isNull();
            });
            assertThat(h.permissions.requests()).isEmpty();
        }
    }

    @Test
    void aLongTurnKeepsItsLeaseRenewedWhileItRuns() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().agent("aisdlc:griller", FakeCopilotEngine.Turn::hang);
            h.start();
            h.runner().await(F, x -> x.status() == RunView.Status.AGENT_RUNNING, RunnerHarness.WAIT);
            int events = h.env.state().history.size();

            leaseEndsIn(h, 30); // hours into the turn: less than half of the 240 minutes left
            h.runner().await(F, x -> renewed(stateLease(h)) && renewed(guardLease(h)), RunnerHarness.WAIT);
            FeatureState s = h.env.state();
            assertThat(renewed(Instant.parse(s.run.leaseUntil))).isTrue();
            assertThat(s.history).as("a renewal records nothing").hasSize(events);
            assertThat(h.view().status()).isEqualTo(RunView.Status.AGENT_RUNNING);

            // more than half left: nothing is written
            long revision = h.env.state().revision;
            Thread.sleep(500);
            assertThat(h.env.state().revision).isEqualTo(revision);

            h.runner().stopAgent(F);
            assertThat(h.settle().status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
        }
    }

    @Test
    void aLeaseThatRanOutWhileTheTurnRanStopsTheTurn() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().agent("aisdlc:griller", FakeCopilotEngine.Turn::hang);
            h.start();
            h.runner().await(F, x -> x.status() == RunView.Status.AGENT_RUNNING, RunnerHarness.WAIT);
            String stepId = h.view().stepId();

            leaseEndsIn(h, -1); // the machine slept past the lease
            RunView v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.reason()).contains("lease of step " + stepId + " ran out").contains("Run starts afresh");
            assertThat(h.copilot().lastSession().aborts()).isPositive();
        }
    }
}
