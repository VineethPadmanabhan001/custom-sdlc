package aisdlc.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.Json;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** The small rules of the interface's value types (section 5.1). */
class InterfaceTypesTest {

    private static final ToolGate GATE = call -> ToolDecision.noDecision();
    private static final PermissionGate ASK = ask -> new CompletableFuture<>();

    // ---- PermissionAsk: read tolerantly (section 7.2, step 1) ----

    @Test
    void theCommandComesFromTheFirstOfItsFourNames() {
        PermissionAsk a = PermissionAsk.of(null, "s-1", "call-1", "shell", Json.parse(
                "{\"command\":\"c\",\"commandText\":\"b\",\"fullCommandText\":\"a\",\"intention\":\"Run it\"}"));
        assertThat(a.command()).isEqualTo("a");
        assertThat(a.intention()).isEqualTo("Run it");
        assertThat(PermissionAsk.of(null, "s", "c", "shell", Json.parse("{\"command\":\"c\",\"commandText\":\"b\"}"))
                .command()).isEqualTo("b");
        assertThat(PermissionAsk.of(null, "s", "c", "shell", Json.parse("{\"command\":\"c\"}")).command())
                .isEqualTo("c");
        assertThat(PermissionAsk.of(null, "s", "c", "shell",
                Json.parse("{\"commands\":[\"git status\",{\"identifier\":\"git diff\"}]}")).command())
                .isEqualTo("git status; git diff");
    }

    @Test
    void thePathIsFileNameThenPathAndTheRestIsKept() {
        PermissionAsk w = PermissionAsk.of(null, "s", "c", "write",
                Json.parse("{\"fileName\":\"a.md\",\"path\":\"b.md\",\"diff\":\"+x\"}"));
        assertThat(w.path()).isEqualTo("a.md");
        assertThat(w.raw().get("diff").asText()).isEqualTo("+x");
        assertThat(PermissionAsk.of(null, "s", "c", "read", Json.parse("{\"path\":\"b.md\"}")).path()).isEqualTo("b.md");
        PermissionAsk u = PermissionAsk.of(null, "s", "c", "url", Json.parse("{\"url\":\"http://127.0.0.1:9/\"}"));
        assertThat(u.url()).isEqualTo("http://127.0.0.1:9/");
        PermissionAsk m = PermissionAsk.of(null, "s", "c", "mcp", Json.parse("{\"toolName\":\"list_issues\"}"));
        assertThat(m.toolName()).isEqualTo("list_issues");
    }

    @Test
    void fieldsAreFoundInsideTheEventsPermissionRequestToo() {
        PermissionAsk a = PermissionAsk.of(null, "s-1", null, null, Json.parse(
                "{\"requestId\":\"r-9\",\"permissionRequest\":{\"kind\":\"shell\",\"toolCallId\":\"call-4\","
                        + "\"fullCommandText\":\"aisdlc test\"}}"));
        assertThat(a.requestId()).isEqualTo("r-9");
        assertThat(a.kind()).isEqualTo("shell");
        assertThat(a.toolCallId()).isEqualTo("call-4");
        assertThat(a.command()).isEqualTo("aisdlc test");
        assertThat(PermissionAsk.of(null, "s", null, null, Json.parse("{\"request\":{\"url\":\"u\"}}")).url())
                .isEqualTo("u");
    }

    @Test
    void aRequestWithoutAnIdGetsAFreshOneAndNothingIsNull() {
        PermissionAsk a = PermissionAsk.of(null, "s", null, "shell", null);
        PermissionAsk b = PermissionAsk.of(null, "s", null, "shell", null);
        assertThat(a.requestId()).isNotBlank().isNotEqualTo(b.requestId());
        assertThat(a.raw().isObject()).isTrue();
        assertThat(a.command()).isNull();
        assertThat(PermissionAsk.of("given", "s", "c", "k", Json.parse("{\"requestId\":\"r\"}")).requestId())
                .isEqualTo("given");
    }

    // ---- SessionSpec ----

    @Test
    void aSpecCopiesItsListsAndNeedsBothGates() {
        List<Path> plugins = new ArrayList<>(List.of(Path.of("p1")));
        SessionSpec s = new SessionSpec(Path.of("repo"), "aisdlc:griller", null, plugins, null, null, null, null, null,
                null, null, GATE, ASK);
        plugins.add(Path.of("p2"));
        assertThat(s.pluginDirs()).containsExactly(Path.of("p1"));
        assertThat(s.skillDirs()).isEmpty();
        assertThat(s.excludedTools()).isEmpty();
        assertThatThrownBy(() -> s.pluginDirs().add(Path.of("x"))).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new SessionSpec(Path.of("repo"), "a", null, null, null, null, null, null, null, null,
                null, null, ASK)).isInstanceOf(NullPointerException.class).hasMessageContaining("toolGate");
        assertThatThrownBy(() -> new SessionSpec(Path.of("repo"), "a", null, null, null, null, null, null, null, null,
                null, GATE, null)).isInstanceOf(NullPointerException.class).hasMessageContaining("permissionGate");
        assertThatThrownBy(() -> new SessionSpec(Path.of("repo"), " ", null, null, null, null, null, null, null, null,
                null, GATE, ASK)).isInstanceOf(IllegalArgumentException.class);
        assertThat(SessionSpec.CLIENT_NAME).isEqualTo("aisdlc-ui");
    }

    // ---- decisions, replies, results ----

    @Test
    void thereIsNoAllowAndADenyAlwaysHasAReason() {
        assertThat(ToolDecision.Kind.values()).containsExactly(ToolDecision.Kind.NO_DECISION, ToolDecision.Kind.DENY);
        assertThat(ToolDecision.noDecision().reason()).isNull();
        assertThat(ToolDecision.noDecision().denied()).isFalse();
        assertThat(ToolDecision.deny(" ").reason()).isNotBlank();
        assertThat(ToolDecision.deny("no push").reason()).isEqualTo("no push");
        assertThat(new ToolDecision(ToolDecision.Kind.NO_DECISION, "ignored").reason()).isNull();
    }

    @Test
    void thereIsNoApproveForTheSession() {
        assertThat(PermissionReply.Kind.values()).containsExactly(PermissionReply.Kind.ALLOW_ONCE,
                PermissionReply.Kind.REJECT, PermissionReply.Kind.USER_NOT_AVAILABLE);
        assertThat(PermissionReply.allowOnce().allowed()).isTrue();
        assertThat(PermissionReply.reject("why").feedback()).isEqualTo("why");
        assertThat(PermissionReply.userNotAvailable().allowed()).isFalse();
    }

    @Test
    void everyOutcomeButIdleSaysWhy() {
        assertThat(TurnResult.idle("done").error()).isNull();
        assertThat(TurnResult.idle("done").idle()).isTrue();
        assertThat(new TurnResult(TurnResult.Outcome.IDLE, null, "x").error()).isNull();
        assertThat(TurnResult.aborted(null).error()).isNotBlank();
        assertThat(TurnResult.error(null, null).error()).isNotBlank();
        assertThat(TurnResult.engineStopped(null, null).error()).isNotBlank();
        assertThat(TurnResult.timeout(Duration.ofMinutes(30), "half").error()).contains("30 minutes");
        assertThat(TurnResult.timeout(Duration.ofMinutes(30), "half").lastMessage()).isEqualTo("half");
        assertThat(TurnResult.timeout(Duration.ofSeconds(1), null).error()).contains("1 second");
        assertThat(TurnResult.timeout(Duration.ofMillis(200), null).error()).contains("200 ms");
    }

    @Test
    void aToolCallAlwaysHasArguments() {
        assertThat(new ToolCall("s", null, "view", null, "C:\\repo").toolArgs().isObject()).isTrue();
    }

    // ---- connections ----

    @Test
    void aConnectionIsCliWithAPathOrMirrorWithAMode() {
        EngineConnection cli = EngineConnection.cli(Path.of("copilot.exe"), Map.of("A", "1"));
        assertThat(cli.mode()).isNull();
        assertThat(cli.isMirror()).isFalse();
        assertThatThrownBy(() -> cli.environment().put("B", "2")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> EngineConnection.cli(null, Map.of())).isInstanceOf(NullPointerException.class);
        assertThat(EngineConnection.mirror("spawned", null).environment()).isEmpty();
        assertThat(new EngineConnection("mirror", Path.of("x"), "in-process", null).cliPath()).isNull();
        assertThatThrownBy(() -> EngineConnection.mirror("remote", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EngineConnection("bundled", Path.of("x"), null, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aConnectionNeverPrintsTheEnvironment() {
        EngineConnection c = EngineConnection.cli(Path.of("copilot.exe"), Map.of("SOME_TOKEN", "secret-value"));
        assertThat(c.toString()).doesNotContain("secret-value").doesNotContain("SOME_TOKEN").contains("1 variables");
    }

    // ---- events and errors ----

    @Test
    void theTurnEndsAndTheDroppedTypesAreNamed() {
        for (String t : List.of("session.idle", "session.error", "abort", "session.shutdown")) {
            assertThat(EngineEvents.endsTurn(t)).as(t).isTrue();
        }
        assertThat(EngineEvents.endsTurn("assistant.message")).isFalse();
        assertThat(EngineEvents.dropped("assistant.message_delta")).isTrue();
        assertThat(EngineEvents.dropped("assistant.message")).isFalse();
        assertThat(EngineEvents.type(Json.parse("{\"type\":\"abort\"}"))).isEqualTo("abort");
        // B-19: only a call the user started is billed; no initiator counts as before
        assertThat(EngineEvents.billedCost(Json.parse("{\"cost\":1.0,\"initiator\":\"user\"}"))).isEqualTo(1.0);
        assertThat(EngineEvents.billedCost(Json.parse("{\"cost\":1.0,\"initiator\":\"agent\"}"))).isEqualTo(0.0);
        assertThat(EngineEvents.billedCost(Json.parse("{\"cost\":0.33}"))).isEqualTo(0.33);
        assertThat(EngineEvents.billedCost(null)).isEqualTo(0.0);
        // B-21: every call is billed in AI credits: copilotUsage.totalNanoAiu over 1e9, whoever started it
        String call = "{\"initiator\":\"agent\",\"copilotUsage\":{\"totalNanoAiu\":2608950000}}";
        assertThat(EngineEvents.credits(Json.parse(call))).isEqualTo(2.60895);
        assertThat(EngineEvents.credits(Json.parse("{\"cost\":1.0}"))).isNull();
        assertThat(EngineEvents.credits(null)).isNull();
        assertThat(EngineEvents.type(null)).isEmpty();
    }

    @Test
    void anEngineExceptionCarriesItsKind() {
        EngineException e = new EngineException(EngineException.Kind.PROTOCOL, "run aisdlc doctor --probe");
        assertThat(e.kind()).isEqualTo(EngineException.Kind.PROTOCOL);
        assertThat(e).hasMessage("run aisdlc doctor --probe");
        assertThat(EngineException.Kind.values()).extracting(Enum::name).containsExactly("NOT_FOUND", "PROTOCOL",
                "NOT_SIGNED_IN", "START_FAILED", "STOPPED", "AGENT_NOT_FOUND", "MIRROR_NEEDS_CURRENT");
        assertThat(TurnResult.Outcome.values()).extracting(Enum::name).containsExactly("IDLE", "ERROR", "ABORTED",
                "TIMEOUT", "ENGINE_STOPPED");
    }

    @Test
    void theSdkNamesAreUiSdksValues() {
        assertThat(CopilotEngineProvider.LEGACY).isEqualTo("legacy");
        assertThat(CopilotEngineProvider.CURRENT).isEqualTo("current");
        assertThat(CopilotEngine.STOP_GRACE).isEqualTo(Duration.ofSeconds(10));
    }
}
