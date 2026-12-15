package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.copilot.PermissionReply;
import aisdlc.copilot.ToolDecision;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Guards and permissions in a UI session (section 7), through the runner and the fake engine: the agent's tool calls go
 * through the guards as a callback, a guarded one is denied and never asks; a permission request waits for the developer
 * ({@code WAITING_FOR_APPROVAL}) with no timeout; <b>Allow for the rest of this run</b> lets a later matching request by
 * without the screen; the run's end drops the choice.
 */
@Timeout(value = 5, unit = java.util.concurrent.TimeUnit.MINUTES)
class PermissionRunTest {

    static final String F = RunnerHarness.FEATURE;

    @TempDir
    Path tmp;

    @Test
    void aGuardedCallIsDeniedAndARequestWaitsForTheDeveloperUntilAllowedForTheRun() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            List<FakeCopilotEngine.ToolOutcome> outcomes = new CopyOnWriteArrayList<>();
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            h.copilot().agent("aisdlc:griller", turn -> {
                outcomes.add(turn.tool("powershell").arg("command", "git push origin main")
                        .asks("shell", Map.of("fullCommandText", "git push origin main")).run());
                outcomes.add(turn.tool("powershell").arg("command", "aisdlc state advance").run());
                outcomes.add(turn.tool("powershell").arg("command", "aisdlc status")
                        .asks("shell", Map.of("fullCommandText", "aisdlc status")).run());
                outcomes.add(turn.tool("powershell").arg("command", "aisdlc status --json")
                        .asks("shell", Map.of("fullCommandText", "aisdlc status --json")).run());
                story.play(turn);
            });
            h.start();
            TestPermissions.Request r = h.permissions.awaitRequest(1, RunnerHarness.WAIT);
            assertThat(r.ask().command()).isEqualTo("aisdlc status");
            RunView v = h.runner().await(F, x -> x.status() == RunView.Status.WAITING_FOR_APPROVAL, RunnerHarness.WAIT);
            assertThat(v.agent()).isEqualTo("aisdlc:griller");
            assertThat(r.offer().scopes()).extracting(PermissionOffer.Scope::label).containsExactly(
                    "all `aisdlc status` calls");
            Thread.sleep(200);
            assertThat(h.view().status()).as("no timeout").isEqualTo(RunView.Status.WAITING_FOR_APPROVAL);

            h.permissions.allowForRun(r, "aisdlc:status");
            v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);

            // git push: the guard denied the call itself; aisdlc state advance: a human-only command, denied too
            assertThat(outcomes.get(0).denied()).isTrue();
            assertThat(outcomes.get(0).reply()).isNull();
            ToolDecision human = outcomes.get(1).decision();
            assertThat(human.denied()).isTrue();
            assertThat(human.reason()).startsWith(GuardToolGate.HUMAN_ONLY);
            // aisdlc status: allowed once by the developer for the run; the second call by that choice
            assertThat(outcomes.get(2).reply().kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE);
            assertThat(outcomes.get(3).reply().kind()).isEqualTo(PermissionReply.Kind.ALLOW_ONCE);
            assertThat(h.permissions.requests()).hasSize(1);
            assertThat(h.events.permissions()).extracting(PendingPermission::state).containsExactly(
                    PendingPermission.State.REFUSED_BY_GUARD, PendingPermission.State.REFUSED_BY_GUARD, // the two calls
                    PendingPermission.State.WAITING, PendingPermission.State.ALLOWED_FOR_RUN,
                    PendingPermission.State.ALLOWED_BY_CHOICE);
            assertThat(h.events.statuses(F)).containsSubsequence(RunView.Status.AGENT_RUNNING,
                    RunView.Status.WAITING_FOR_APPROVAL, RunView.Status.AGENT_RUNNING);

            // each request is kept, once, with who asked, for what, and how it was decided (UI redesign, step 5)
            List<ApprovalLog.Line> kept = new ApprovalLog(h.env.engine.paths()).read(F);
            assertThat(kept).extracting(ApprovalLog.Line::decision).containsExactly("REFUSED_BY_GUARD", "REFUSED_BY_GUARD",
                    "ALLOWED_FOR_RUN", "ALLOWED_BY_CHOICE");
            ApprovalLog.Line allowed = kept.get(2);
            assertThat(allowed.agent()).isEqualTo("aisdlc:griller");
            assertThat(allowed.stage()).isEqualTo(4);
            assertThat(allowed.step()).startsWith("S-");
            assertThat(allowed.kind()).isEqualTo("shell");
            assertThat(allowed.target()).startsWith("aisdlc status");
            assertThat(allowed.note()).as("what the choice covers").contains("aisdlc status");
            assertThat(allowed.byDeveloper()).isTrue();
            assertThat(kept.get(3).byDeveloper()).isFalse();
            assertThat(allowed.askedAt()).isNotNull();

            // the run goes on through the ask; at its end the choice is dropped
            assertThat(h.runner().permissions().remembered(F)).containsExactly("aisdlc:status");
            h.env.questions().acceptRecommended("GQ-001");
            h.runner().answered(F, v.stepId());
            assertThat(h.settle().answerKind()).isEqualTo("done");
            assertThat(h.runner().permissions().remembered(F)).isEmpty();
            assertThat(h.permissions.runsEnded()).containsExactly(F);
        }
    }

    /**
     * Review m12 (asked by FP6): a tool call the guard denies is reported as a request refused by the guard, with its
     * kind, command or path and the reason, so the evals log it {@code by: guard} and the live panel shows it. It never
     * waits for the developer.
     */
    @Test
    void aCallTheGuardDeniesIsReportedAsRefusedByTheGuard() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            String local = h.env.root.resolve(".aisdlc/local/state/x.json").toString();
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            h.copilot().agent("aisdlc:griller", turn -> {
                turn.tool("powershell").arg("command", "git push origin main").run();
                turn.tool("edit").arg("path", local).run();
                turn.tool("view").arg("path", "README.md").run(); // allowed: not reported
                story.play(turn);
            });
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            List<PendingPermission> refused = h.events.permissions();
            assertThat(refused).hasSize(2).allSatisfy(p -> {
                assertThat(p.state()).isEqualTo(PendingPermission.State.REFUSED_BY_GUARD);
                assertThat(p.feature()).isEqualTo(F);
                assertThat(p.sessionId()).isEqualTo(h.copilot().lastSession().id());
                assertThat(p.note()).startsWith(PermissionPolicy.REFUSED);
                assertThat(p.requestId()).isNotBlank();
            });
            assertThat(refused.get(0).kind()).isEqualTo("shell");
            assertThat(refused.get(0).toolName()).isEqualTo("powershell");
            assertThat(refused.get(0).command()).isEqualTo("git push origin main");
            assertThat(refused.get(1).kind()).isEqualTo("write");
            assertThat(refused.get(1).path()).isEqualTo(local);
            assertThat(refused.get(0).requestId()).isNotEqualTo(refused.get(1).requestId());
            assertThat(h.permissions.requests()).as("nothing reached the screen").isEmpty();
            assertThat(h.events.statuses(F)).doesNotContain(RunView.Status.WAITING_FOR_APPROVAL);
        }
    }

    /**
     * Review fix m11: a turn that ends without idle (here the developer's Stop) rejects its requests still waiting and
     * tells the broker; a late click on such a dead request changes nothing, also once the next turn waits for another.
     */
    @Test
    void aRequestWaitingWhenTheTurnEndsIsRejectedAndALateClickChangesNothing() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            List<FakeCopilotEngine.ToolOutcome> outcomes = new CopyOnWriteArrayList<>();
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            h.copilot().agent("aisdlc:griller", turn -> {
                outcomes.add(turn.tool("powershell").arg("command", "git status")
                        .asks("shell", Map.of("fullCommandText", "git status")).run());
                story.play(turn);
            });
            h.start();
            TestPermissions.Request dead = h.permissions.awaitRequest(1, RunnerHarness.WAIT);
            h.runner().await(F, x -> x.status() == RunView.Status.WAITING_FOR_APPROVAL, RunnerHarness.WAIT);
            assertThat(new ApprovalLog(h.env.engine.paths()).read(F)).as("a waiting request is kept too")
                    .singleElement().satisfies(x -> assertThat(x.waiting()).isTrue());

            h.runner().stopAgent(F);
            RunView v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
            assertThat(h.runner().permissions().waiting(F)).as("nothing waits for a turn that ended").isZero();
            assertThat(h.permissions.turnsEnded()).containsExactly(F);
            assertThat(h.permissions.runsEnded()).as("the run goes on: Retry").isEmpty();
            assertThat(h.events.permissions()).extracting(PendingPermission::state).containsExactly(
                    PendingPermission.State.WAITING, PendingPermission.State.DENIED);
            assertThat(h.events.permissions().get(1).note()).contains("turn ended");

            // Retry: the next turn's request waits; a late click on the first one changes nothing
            h.runner().retry(F);
            TestPermissions.Request live = h.permissions.awaitRequest(2, RunnerHarness.WAIT);
            h.runner().await(F, x -> x.status() == RunView.Status.WAITING_FOR_APPROVAL, RunnerHarness.WAIT);
            h.permissions.allowOnce(dead);
            Thread.sleep(300);
            assertThat(h.view().status()).isEqualTo(RunView.Status.WAITING_FOR_APPROVAL);
            assertThat(h.events.permissions()).extracting(PendingPermission::state)
                    .doesNotContain(PendingPermission.State.ALLOWED_ONCE);
            assertThat(h.runner().permissions().waiting(F)).isEqualTo(1);

            h.permissions.deny(live, "not now");
            assertThat(h.settle().status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(outcomes).singleElement().satisfies(o -> assertThat(o.reply())
                    .isEqualTo(PermissionReply.reject("not now")));
        }
    }

    @Test
    void aDeniedRequestTellsTheAgentWhyAndARequestWaitingAtTheRunsEndIsRejected() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            List<FakeCopilotEngine.ToolOutcome> outcomes = new CopyOnWriteArrayList<>();
            h.copilot().agent("aisdlc:griller", turn -> {
                outcomes.add(turn.tool("powershell").arg("command", "git status")
                        .asks("shell", Map.of("fullCommandText", "git status")).run());
                outcomes.add(turn.tool("view").arg("path", "README.md")
                        .asks("read", Map.of("path", "README.md")).run());
                outcomes.add(turn.tool("view").arg("path", ".env").asks("read", Map.of("path", ".env")).run());
            });
            h.start();
            h.permissions.deny(h.permissions.awaitRequest(1, RunnerHarness.WAIT), "not now");
            h.permissions.awaitRequest(2, RunnerHarness.WAIT);
            String line = h.runner().abandon(F, false); // the second request still waits
            assertThat(line).contains("Ended the open run");
            assertThat(outcomes.get(0).reply()).isEqualTo(PermissionReply.reject("not now"));
            // D-082, with the platform's own settings: the README needed no approval, the .env does
            assertThat(outcomes.get(1).reply()).isEqualTo(PermissionReply.allowOnce());
            assertThat(h.permissions.requests().get(1).ask().path()).isEqualTo(".env");
            assertThat(h.permissions.requests().get(1).reply()).isNotDone(); // the broker's own future: its banner's job
            assertThat(h.events.permissions()).extracting(PendingPermission::state)
                    .contains(PendingPermission.State.DENIED, PendingPermission.State.ALLOWED_BY_RULE);
            assertThat(h.permissions.runsEnded()).containsExactly(F);
        }
    }
}
