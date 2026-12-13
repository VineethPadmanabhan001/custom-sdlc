package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.ToolCall;
import aisdlc.copilot.ToolDecision;
import aisdlc.core.Json;
import aisdlc.engine.TestEnv;
import aisdlc.guard.GuardDecision;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The guards as a Java callback (7.1): each guard decision maps as the table says. An allowed call gives no decision,
 * never an allow (O-60); {@code ask} becomes a deny that names the button; any failure denies.
 */
class GuardToolGateTest {

    static final String F = TestEnv.FEATURE;

    @TempDir
    Path tmp;

    TestEnv env;
    GuardToolGate gate;

    @BeforeEach
    void setUp() throws Exception {
        env = new TestEnv(tmp);
        env.readyForGrill();
        assertThat(env.steps.step(F, "ui", false).kind).isEqualTo("agent"); // the griller's step: an active run
        gate = new GuardToolGate(env.root, env.clock);
    }

    ToolCall call(String tool, Map<String, ?> args) {
        return new ToolCall("session-1", null, tool, Json.mapper().valueToTree(args), env.root.toString());
    }

    @Test
    void anAllowedCallGetsNoDecisionNeverAnAllow() {
        ToolDecision d = gate.decide(call("powershell", Map.of("command", "aisdlc questions add --from q.json")));
        assertThat(d.kind()).isEqualTo(ToolDecision.Kind.NO_DECISION);
        assertThat(d.reason()).isNull();
        assertThat(gate.decide(call("view", Map.of("path", "README.md"))).kind()).isEqualTo(ToolDecision.Kind.NO_DECISION);
        assertThat(gate.decide(call("edit", Map.of("path", env.featureDir().resolve("clarifications.md").toString())))
                .kind()).isEqualTo(ToolDecision.Kind.NO_DECISION);
        assertThat(ToolDecision.Kind.values()).containsExactly(ToolDecision.Kind.NO_DECISION, ToolDecision.Kind.DENY);
    }

    @Test
    void aDenyIsADenyWithTheGuardsReason() {
        ToolDecision push = gate.decide(call("powershell", Map.of("command", "git push origin main")));
        assertThat(push.denied()).isTrue();
        assertThat(push.reason()).contains("git push");
        assertThat(gate.decide(call("web_fetch", Map.of("url", "https://example.com"))).reason()).contains("web tools");
        assertThat(gate.decide(call("edit", Map.of("path", ".aisdlc/local/guard.json"))).denied()).isTrue();
        assertThat(gate.decide(call("edit", Map.of("path", "src/main/java/A.java"))).reason())
                .contains("only inside its feature folder");
    }

    @Test
    void anAskBecomesADenyThatNamesTheButton() {
        ToolDecision d = gate.decide(call("powershell", Map.of("command", "aisdlc state advance")));
        assertThat(d.denied()).isTrue();
        assertThat(d.reason()).startsWith("only the developer may run this; use the button in the aisdlc UI. ")
                .contains("`aisdlc state advance` is a command only the developer may run");
        assertThat(gate.decide(call("powershell", Map.of("command", "aisdlc step --abandon"))).reason())
                .startsWith(GuardToolGate.HUMAN_ONLY);
    }

    @Test
    void theMappingOfEachDecision() {
        assertThat(GuardToolGate.map(GuardDecision.allow())).isEqualTo(ToolDecision.noDecision());
        assertThat(GuardToolGate.map(GuardDecision.deny("no"))).isEqualTo(ToolDecision.deny("no"));
        assertThat(GuardToolGate.map(GuardDecision.ask("human"))).isEqualTo(ToolDecision.deny(GuardToolGate.HUMAN_ONLY
                + "human"));
        assertThat(GuardToolGate.map(null).reason()).startsWith(GuardToolGate.FAILED);
    }

    @Test
    void anyFailureDeniesTheCall() throws IOException {
        GuardToolGate broken = new GuardToolGate(env.root, env.clock, root -> {
            throw new IllegalStateException("cannot read guard.json\nmore");
        });
        ToolDecision d = broken.decide(call("view", Map.of("path", "README.md")));
        assertThat(d.denied()).isTrue();
        assertThat(d.reason()).isEqualTo("the aisdlc guard failed: cannot read guard.json");
        assertThat(gate.decide(null).reason()).startsWith(GuardToolGate.FAILED);

        Files.writeString(env.root.resolve(".aisdlc/local/guard.json"), "{ broken");
        assertThat(gate.decide(call("view", Map.of("path", "README.md"))).denied())
                .as("an unreadable guard file counts as a run in progress").isFalse();
        assertThat(gate.decide(call("powershell", Map.of("command", "git push"))).denied()).isTrue();
    }

    @Test
    void theHookJsonHasTheClisShape() {
        String json = gate.hookJson(new ToolCall("s-9", "agent-1", "powershell",
                Json.mapper().valueToTree(Map.of("command", "git status")), null));
        assertThat(Json.parse(json).fieldNames()).toIterable()
                .containsExactly("sessionId", "timestamp", "cwd", "toolName", "toolArgs");
        assertThat(Json.parse(json).path("cwd").asText()).isEqualTo(env.root.toString());
        assertThat(Json.parse(json).path("toolArgs").path("command").asText()).isEqualTo("git status");
    }
}
