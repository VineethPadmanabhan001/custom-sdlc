package aisdlc.copilot.current;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.copilot.ChildEnvironment;
import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.CopilotEngineProvider;
import aisdlc.copilot.EngineConnection;
import aisdlc.copilot.EngineEvents;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineFactory;
import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolDecision;
import aisdlc.copilot.TurnResult;
import aisdlc.core.Json;
import aisdlc.watch.ActivityModel;
import aisdlc.watch.Agent;
import aisdlc.watch.Item;
import com.fasterxml.jackson.databind.JsonNode;
import com.microsoft.copilot.generated.SessionEvent;
import com.microsoft.copilot.rpc.AgentInfo;
import com.microsoft.copilot.rpc.CreateSessionOptions;
import com.microsoft.copilot.rpc.HookInvocation;
import com.microsoft.copilot.rpc.PermissionInvocation;
import com.microsoft.copilot.rpc.PermissionRequest;
import com.microsoft.copilot.rpc.PermissionRequestResult;
import com.microsoft.copilot.rpc.PreMcpToolCallHookInput;
import com.microsoft.copilot.rpc.PreToolUseHookInput;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * What is specific to 2.0.12 and to this adapter, beyond the shared contract: the events 2.0.12 sends differently
 * (shell output, progress, {@code agentId}), the turn bookkeeping, the MCP hook, the failure messages and the provider.
 * Nothing here starts a real engine.
 */
class CurrentSdkEngineTest {

    private static final Path REPO = Path.of("C:\\work\\order-service");

    // ---- fixtures ----

    private static java.util.function.Consumer<SessionEvent> noop() {
        return e -> { };
    }

    private static String wire(String type, int n, String agentId, String data) {
        return "{\"type\":\"" + type + "\",\"id\":\"00000000-0000-4000-8000-" + String.format("%012d", n)
                + "\",\"timestamp\":\"2026-12-13T10:00:" + String.format("%02d", n) + ".250Z\",\"parentId\":null"
                + (agentId == null ? "" : ",\"agentId\":\"" + agentId + "\"") + ",\"data\":" + data + "}";
    }

    private static SessionEvent sdkEvent(String wire) throws Exception {
        return CurrentSdkEngineContractTest.sdkMapperForTests().readValue(wire, SessionEvent.class);
    }

    private static JsonNode shape(CurrentSdkEngine.EventShaper shaper, String wire) throws Exception {
        return shaper.shape(sdkEvent(wire));
    }

    private static SessionSpec spec(aisdlc.copilot.ToolGate gate, aisdlc.copilot.PermissionGate permissions) {
        return new SessionSpec(REPO, "aisdlc:griller", "model-tier-1", List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), SessionSpec.CLIENT_NAME, gate, permissions);
    }

    private static final aisdlc.copilot.ToolGate ALLOW = call -> ToolDecision.noDecision();
    private static final aisdlc.copilot.PermissionGate ASK = ask -> new CompletableFuture<>();

    // ---- partial output (spec 5.5, D-060, B-5) ----

    @Test
    void shellOutputBecomesPartialResult() throws Exception {
        JsonNode out = shape(new CurrentSdkEngine.EventShaper(), wire("tool.shell_output", 3, null,
                "{\"toolCallId\":\"call-1\",\"stream\":\"stdout\",\"text\":\"[INFO] Tests run: 3\\n\",\"sequence\":4}"));
        assertThat(out.path("type").asText()).isEqualTo(EngineEvents.TOOL_PARTIAL_RESULT);
        assertThat(out.path("data").path("toolCallId").asText()).isEqualTo("call-1");
        assertThat(out.path("data").path("partialOutput").asText()).isEqualTo("[INFO] Tests run: 3\n");
        assertThat(out.path("data").path("stream").asText()).isEqualTo("stdout");
        assertThat(out.path("data").path("sequence").asInt()).isEqualTo(4);
    }

    @Test
    void progressBecomesPartialResult() throws Exception {
        JsonNode out = shape(new CurrentSdkEngine.EventShaper(), wire("tool.execution_progress", 3, null,
                "{\"toolCallId\":\"call-2\",\"progressMessage\":\"Searching 12 files\"}"));
        assertThat(out.path("type").asText()).isEqualTo(EngineEvents.TOOL_PARTIAL_RESULT);
        assertThat(out.path("data").path("toolCallId").asText()).isEqualTo("call-2");
        assertThat(out.path("data").path("partialOutput").asText()).isEqualTo("Searching 12 files");
    }

    @Test
    void everyPerTokenDeltaIsDropped() throws Exception {
        CurrentSdkEngine.EventShaper shaper = new CurrentSdkEngine.EventShaper();
        assertThat(shape(shaper, wire("assistant.message_delta", 1, null, "{\"messageId\":\"m\",\"deltaContent\":\"D\"}")))
                .isNull();
        assertThat(shape(shaper, wire("assistant.streaming_delta", 2, null, "{\"totalResponseSizeBytes\":10}"))).isNull();
        assertThat(shape(shaper, wire("assistant.reasoning_delta", 3, null,
                "{\"reasoningId\":\"r\",\"deltaContent\":\"x\"}"))).isNull();
        assertThat(shape(shaper, wire("assistant.tool_call_delta", 4, null,
                "{\"toolCallId\":\"c\",\"argumentsDelta\":\"{\"}"))).isNull();
    }

    // ---- nested agents (2.0.12: agentId instead of parentToolCallId) ----

    @Test
    void anEventOfASubagentNamesItsParentFromAgentId() throws Exception {
        CurrentSdkEngine.EventShaper shaper = new CurrentSdkEngine.EventShaper();
        JsonNode nested = shape(shaper, wire("tool.execution_start", 2, "task-1",
                "{\"toolCallId\":\"call-1\",\"toolName\":\"powershell\",\"arguments\":{\"command\":\"aisdlc test\"}}"));
        assertThat(nested.path("agentId").asText()).isEqualTo("task-1");
        assertThat(nested.path("data").path("parentToolCallId").asText()).isEqualTo("task-1");

        JsonNode own = shape(shaper, wire("tool.execution_start", 3, null,
                "{\"toolCallId\":\"call-2\",\"toolName\":\"view\",\"arguments\":{\"path\":\"pom.xml\"}}"));
        assertThat(own.has("agentId")).isFalse();
        assertThat(own.path("data").has("parentToolCallId")).isFalse();
    }

    @Test
    void aParentToolCallIdTheDataAlreadyHasIsKept() throws Exception {
        // assistant.turn_start has it in 2.0.12's data
        JsonNode out = shape(new CurrentSdkEngine.EventShaper(), wire("assistant.turn_start", 2, "other",
                "{\"turnId\":\"t-1\",\"parentToolCallId\":\"task-9\"}"));
        assertThat(out.path("data").path("parentToolCallId").asText()).isEqualTo("task-9");
    }

    @Test
    void theActivityModelFoldsTheConvertedEvents() throws Exception {
        CurrentSdkEngine.EventShaper shaper = new CurrentSdkEngine.EventShaper();
        List<JsonNode> events = new ArrayList<>();
        for (String w : List.of(
                wire("session.start", 1, null, "{\"sessionId\":\"s-1\",\"copilotVersion\":\"1.0.126\","
                        + "\"selectedModel\":\"model-tier-1\"}"),
                wire("subagent.started", 2, null, "{\"toolCallId\":\"task-1\",\"agentName\":\"aisdlc:builder\","
                        + "\"agentDisplayName\":\"builder\",\"agentDescription\":\"Builds one task\","
                        + "\"model\":\"model-tier-2\"}"),
                wire("tool.execution_start", 3, "task-1", "{\"toolCallId\":\"call-1\",\"toolName\":\"powershell\","
                        + "\"arguments\":{\"command\":\"aisdlc test\",\"description\":\"Run the tests\"}}"),
                wire("tool.shell_output", 4, "task-1", "{\"toolCallId\":\"call-1\",\"stream\":\"stdout\","
                        + "\"text\":\"[INFO] Tests run: 3\\n[INFO] BUILD SUCCESS\\n\",\"sequence\":1}"),
                wire("tool.execution_complete", 5, "task-1", "{\"toolCallId\":\"call-1\",\"success\":true}"),
                wire("assistant.usage", 6, "task-1", "{\"model\":\"model-tier-2\",\"inputTokens\":1200,"
                        + "\"outputTokens\":300,\"cacheReadTokens\":800,\"cacheWriteTokens\":100,"
                        + "\"reasoningTokens\":50,\"cost\":1.0}"),
                wire("assistant.message", 7, null, "{\"messageId\":\"m-1\",\"content\":\"Done: 3 questions raised.\"}"),
                wire("session.idle", 8, null, "{}"))) {
            JsonNode e = shape(shaper, w);
            if (e != null) {
                events.add(e);
            }
        }
        ActivityModel model = new ActivityModel(REPO.toString());
        List<Item> items = model.acceptAll(events);

        assertThat(items).extracting(Item::kind).containsExactly(Item.Kind.AGENT_STARTED, Item.Kind.TOOL,
                Item.Kind.OUTPUT, Item.Kind.OUTPUT, Item.Kind.TOOL_DONE, Item.Kind.USAGE, Item.Kind.MESSAGE);
        assertThat(items).filteredOn(i -> i.kind() == Item.Kind.OUTPUT).extracting(Item::summary)
                .containsExactly("[INFO] Tests run: 3", "[INFO] BUILD SUCCESS");
        Agent builder = model.agents().stream().filter(a -> "task-1".equals(a.key())).findFirst().orElseThrow();
        assertThat(builder.model()).isEqualTo("model-tier-2");
        assertThat(builder.toolCalls()).isEqualTo(1);
        assertThat(builder.inputTokens()).isEqualTo(1200);
        assertThat(model.agents()).as("main and the builder; no placeholder: the nested events joined the named agent")
                .hasSize(2);
        assertThat(model.sessionId()).isEqualTo("s-1");
        assertThat(model.idle()).isTrue();
        assertThat(items).filteredOn(i -> i.kind() == Item.Kind.OUTPUT).allSatisfy(i -> assertThat(i.agent()).isSameAs(builder));
    }

    @Test
    void aPermissionRequestEventReachesTheActivityModel() throws Exception {
        JsonNode e = shape(new CurrentSdkEngine.EventShaper(), wire("permission.requested", 2, null,
                "{\"requestId\":\"req-1\",\"permissionRequest\":{\"kind\":\"shell\",\"toolCallId\":\"call-7\","
                        + "\"fullCommandText\":\"aisdlc test\",\"intention\":\"Run the tests\"}}"));
        List<Item> items = new ActivityModel(REPO.toString()).acceptAll(List.of(e));
        assertThat(items).extracting(Item::kind).containsExactly(Item.Kind.PERMISSION);
        assertThat(items.get(0).summary()).contains("Run the tests");
    }

    // ---- the sink: ordering, listener faults, the turn ----

    @Test
    void eventsBeforeTheSessionIdWaitInOrderThenFlow() throws Exception {
        List<String> seen = new ArrayList<>();
        CurrentSdkEngine.Sink sink = new CurrentSdkEngine.Sink((id, e) -> seen.add(id + ":" + EngineEvents.type(e)));
        sink.accept(sdkEvent(wire("session.start", 1, null, "{\"sessionId\":\"s-1\"}")));
        sink.accept(sdkEvent(wire("user.message", 2, null, "{\"content\":\"hi\"}")));
        assertThat(seen).as("the ID is not known yet").isEmpty();
        sink.bind("s-1");
        sink.accept(sdkEvent(wire("assistant.message", 3, null, "{\"content\":\"ok\"}")));
        assertThat(seen).containsExactly("s-1:session.start", "s-1:user.message", "s-1:assistant.message");
        sink.close();
        sink.accept(sdkEvent(wire("session.idle", 4, null, "{}")));
        assertThat(seen).as("no more events after close").hasSize(3);
    }

    @Test
    void aListenerThatThrowsDoesNotStopTheStream() throws Exception {
        List<String> seen = new ArrayList<>();
        CurrentSdkEngine.Sink sink = new CurrentSdkEngine.Sink((id, e) -> {
            seen.add(EngineEvents.type(e));
            throw new IllegalStateException("bad listener");
        });
        sink.bind("s-1");
        sink.accept(sdkEvent(wire("user.message", 1, null, "{\"content\":\"a\"}")));
        sink.accept(sdkEvent(wire("user.message", 2, null, "{\"content\":\"b\"}")));
        assertThat(seen).hasSize(2);
    }

    private static TurnResult turnEndedBy(String... wires) throws Exception {
        CurrentSdkEngine.Sink sink = new CurrentSdkEngine.Sink(null);
        sink.bind("s-1");
        CurrentSdkEngine.Turn t = sink.begin();
        for (String w : wires) {
            sink.accept(sdkEvent(w));
        }
        return t.done.get(5, TimeUnit.SECONDS);
    }

    @Test
    void aTurnEndsAtIdleWithTheSessionsOwnLastMessage() throws Exception {
        TurnResult r = turnEndedBy(
                wire("assistant.message", 1, null, "{\"content\":\"first\"}"),
                wire("assistant.message", 2, "task-1", "{\"content\":\"a subagent's words\"}"),
                wire("assistant.message", 3, null, "{\"content\":\"Done: 3 questions raised.\"}"),
                wire("session.idle", 4, null, "{}"));
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.IDLE);
        assertThat(r.lastMessage()).isEqualTo("Done: 3 questions raised.");
    }

    @Test
    void aTurnEndsAtErrorAbortAndShutdown() throws Exception {
        TurnResult error = turnEndedBy(wire("session.error", 1, null, "{\"errorType\":\"model\",\"message\":\"boom\"}"));
        assertThat(error.outcome()).isEqualTo(TurnResult.Outcome.ERROR);
        assertThat(error.error()).isEqualTo("boom");
        assertThat(turnEndedBy(wire("abort", 1, null, "{}")).outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
        assertThat(turnEndedBy(wire("session.shutdown", 1, null, "{}")).outcome())
                .isEqualTo(TurnResult.Outcome.ENGINE_STOPPED);
    }

    @Test
    void anIdleAfterAnAbortRequestIsAborted() throws Exception {
        CurrentSdkEngine.Sink sink = new CurrentSdkEngine.Sink(null);
        sink.bind("s-1");
        CurrentSdkEngine.Turn t = sink.begin();
        sink.markAbortRequested();
        sink.accept(sdkEvent(wire("session.idle", 1, null, "{}")));
        assertThat(t.done.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
    }

    @Test
    void anAbortTheEngineDoesNotAnswerEndsTheTurnAfterAWhile() {
        CurrentSdkEngine.Sink sink = new CurrentSdkEngine.Sink(null);
        sink.bind("s-1");
        CurrentSdkEngine.Turn t = sink.begin();
        assertThat(sink.abortOverdue(java.time.Duration.ZERO)).as("nobody asked").isFalse();
        sink.markAbortRequested();
        assertThat(sink.abortOverdue(java.time.Duration.ofMinutes(1))).isFalse();
        long before = System.nanoTime();
        TurnResult r = sink.await(t, before + TimeUnit.SECONDS.toNanos(60), java.time.Duration.ofSeconds(60), () -> true, () -> { },
                java.time.Duration.ofMillis(200), TimeUnit.MILLISECONDS.toNanos(20));
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.ABORTED);
        assertThat(System.nanoTime() - before).as("not the turn's own 60 seconds").isLessThan(TimeUnit.SECONDS.toNanos(30));
        // the next turn starts with no abort asked
        sink.end(t);
        sink.begin();
        assertThat(sink.abortOverdue(java.time.Duration.ZERO)).isFalse();
    }

    /** A CLI that starts and never answers: closing does not wait for the start's own 90 seconds. */
    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void closingWhileTheEngineStartsDoesNotWaitForTheStart(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        Path silent = dir.resolve("copilot.cmd");
        java.nio.file.Files.writeString(silent, "@ping -n 60 127.0.0.1 >nul\r\n");
        CurrentSdkEngine engine = new CurrentSdkEngine(EngineConnection.cli(silent, Map.of("SystemRoot",
                String.valueOf(System.getenv("SystemRoot")), "PATH", String.valueOf(System.getenv("PATH")))));
        CompletableFuture<EngineException> start = CompletableFuture.supplyAsync(() -> {
            try {
                engine.start();
                return null;
            } catch (EngineException e) {
                return e;
            }
        });
        Thread.sleep(1500);
        assertThat(start).as("the start still waits for an answer").isNotDone();
        CompletableFuture.runAsync(engine::close).get(40, TimeUnit.SECONDS);
        EngineException e = start.get(40, TimeUnit.SECONDS);
        assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED);
        assertThat(e).hasMessageContaining("was closed");
    }

    /** Review fix M9: after a resume with pending work, the continued turn's idle does not end the prompt's turn. */
    @Test
    void theContinuedTurnsIdleDoesNotEndThePromptsTurn() throws Exception {
        CurrentSdkEngine.Sink sink = new CurrentSdkEngine.Sink(null);
        sink.continuePendingWork(java.time.Duration.ofSeconds(5));
        sink.bind("s-1");
        CurrentSdkEngine.Turn t = sink.begin();
        sink.accept(sdkEvent(wire("session.idle", 1, null, "{}"))); // the resume's own idle, before any work
        sink.accept(sdkEvent(wire("assistant.message", 2, null, "{\"content\":\"Carrying on.\"}")));
        assertThat(sink.continued().waiting()).as("work showed: the prompt waits").isTrue();
        sink.accept(sdkEvent(wire("session.idle", 3, null, "{}")));
        assertThat(t.done).as("the continued turn's idle").isNotDone();
        assertThat(sink.continued().waiting()).as("the continued turn ended: the prompt may go").isFalse();
        // the prompt's own turn
        sink.accept(sdkEvent(wire("user.message", 4, null, "{\"content\":\"Read the brief.\"}")));
        sink.accept(sdkEvent(wire("assistant.message", 5, null, "{\"content\":\"Raised 3 questions.\"}")));
        sink.accept(sdkEvent(wire("session.idle", 6, null, "{}")));
        TurnResult r = t.done.get(5, TimeUnit.SECONDS);
        assertThat(r.outcome()).isEqualTo(TurnResult.Outcome.IDLE);
        assertThat(r.lastMessage()).isEqualTo("Raised 3 questions.");
    }

    @Test
    void withNothingPendingThePromptStopsWaitingAfterTheGrace() throws Exception {
        CurrentSdkEngine.Sink sink = new CurrentSdkEngine.Sink(null);
        sink.continuePendingWork(java.time.Duration.ofMillis(100));
        sink.bind("s-1");
        assertThat(sink.continued().waiting()).isTrue();
        Thread.sleep(150);
        assertThat(sink.continued().waiting()).isFalse();
        CurrentSdkEngine.Turn t = sink.begin();
        sink.accept(sdkEvent(wire("session.idle", 1, null, "{}")));
        assertThat(t.done.get(5, TimeUnit.SECONDS).outcome()).isEqualTo(TurnResult.Outcome.IDLE);
    }

    @Test
    void eventsOutsideATurnDoNotCompleteTheNextOne() throws Exception {
        CurrentSdkEngine.Sink sink = new CurrentSdkEngine.Sink(null);
        sink.bind("s-1");
        sink.accept(sdkEvent(wire("session.idle", 1, null, "{}")));
        CurrentSdkEngine.Turn t = sink.begin();
        assertThat(t.done).isNotDone();
    }

    // ---- the tool gate and the MCP hook (B-5) ----

    @Test
    void anMcpCallGoesThroughTheSameGateAndADenyFailsTheHook() throws Exception {
        AtomicReference<aisdlc.copilot.ToolCall> seen = new AtomicReference<>();
        CreateSessionOptions o = CurrentSdkEngine.toCreateOptions(spec(call -> {
            seen.set(call);
            return call.toolName().startsWith("github-") ? ToolDecision.deny("web is excluded") : ToolDecision.noDecision();
        }, ASK), noop());
        var handler = o.getHooks().getHandlers().getOnPreMcpToolCall();
        assertThat(handler).as("2.0.12 has a separate MCP hook; it is routed through the gate").isNotNull();

        PreMcpToolCallHookInput ok = new PreMcpToolCallHookInput().setSessionId("s-1").setServerName("docs")
                .setToolName("search").setArguments(Json.parse("{\"q\":\"x\"}")).setCwd(REPO.toString());
        assertThat(handler.handle(ok, new HookInvocation().setSessionId("s-1")).get(5, TimeUnit.SECONDS))
                .as("no decision: no output").isNull();
        assertThat(seen.get().toolName()).isEqualTo("docs-search");
        assertThat(seen.get().toolArgs()).isEqualTo(Json.parse("{\"q\":\"x\"}"));
        assertThat(seen.get().sessionId()).isEqualTo("s-1");

        PreMcpToolCallHookInput bad = new PreMcpToolCallHookInput().setSessionId("s-1").setServerName("github")
                .setToolName("mcp-server").setArguments(Json.parse("{}")).setCwd(REPO.toString());
        assertThatThrownBy(() -> handler.handle(bad, new HookInvocation().setSessionId("s-1")).get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class).hasMessageContaining("web is excluded");

        CreateSessionOptions failing = CurrentSdkEngine.toCreateOptions(spec(call -> {
            throw new IllegalStateException("rules missing");
        }, ASK), noop());
        assertThatThrownBy(() -> failing.getHooks().getHandlers().getOnPreMcpToolCall()
                .handle(ok, new HookInvocation()).get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .hasMessageContaining("the aisdlc guard failed");
    }

    @Test
    void theToolGateGetsTheAgentAndTheSdkNeverSeesAllow() throws Exception {
        AtomicReference<aisdlc.copilot.ToolCall> seen = new AtomicReference<>();
        CreateSessionOptions o = CurrentSdkEngine.toCreateOptions(spec(call -> {
            seen.set(call);
            return ToolDecision.noDecision();
        }, ASK), noop());
        PreToolUseHookInput in = new PreToolUseHookInput().setSessionId("s-1").setAgentId("task-1").setToolName("view")
                .setToolArgs(Json.parse("{\"path\":\"pom.xml\"}")).setCwd(REPO.toString());
        assertThat(o.getHooks().getHandlers().getOnPreToolUse().handle(in, new HookInvocation().setSessionId("s-1"))
                .get(5, TimeUnit.SECONDS)).isNull();
        assertThat(seen.get().agentId()).isEqualTo("task-1");
    }

    // ---- the permission request ----

    @Test
    void theRequestIdAndTheMcpToolNameReachTheGate() throws Exception {
        List<PermissionAsk> asks = new ArrayList<>();
        CreateSessionOptions o = CurrentSdkEngine.toCreateOptions(spec(ALLOW, ask -> {
            asks.add(ask);
            return CompletableFuture.completedFuture(PermissionReply.reject("not now"));
        }), noop());
        PermissionRequest r = new PermissionRequest();
        r.setKind("mcp");
        r.setToolCallId("call-3");
        r.setServerDisplayName("Docs");
        r.setExtensionData(Map.of("toolName", "docs-search", "intention", "Search the docs"));
        PermissionRequestResult result = o.getPermissions().getOnRequest()
                .handle(r, new PermissionInvocation().setSessionId("s-1").setRequestId("req-42"))
                .get(5, TimeUnit.SECONDS);
        assertThat(asks).hasSize(1);
        PermissionAsk a = asks.get(0);
        assertThat(a.requestId()).isEqualTo("req-42");
        assertThat(a.sessionId()).isEqualTo("s-1");
        assertThat(a.kind()).isEqualTo("mcp");
        assertThat(a.toolName()).isEqualTo("docs-search");
        assertThat(a.intention()).isEqualTo("Search the docs");
        assertThat(a.raw().path("serverDisplayName").asText()).isEqualTo("Docs");
        assertThat(result.getKind()).isEqualTo(com.microsoft.copilot.rpc.PermissionRequestResultKind.REJECTED.getValue());
        assertThat(result.getFeedback()).isEqualTo("not now");
    }

    @Test
    void aCommandListIsJoinedForTheDeveloper() throws Exception {
        List<PermissionAsk> asks = new ArrayList<>();
        CreateSessionOptions o = CurrentSdkEngine.toCreateOptions(spec(ALLOW, ask -> {
            asks.add(ask);
            return CompletableFuture.completedFuture(PermissionReply.allowOnce());
        }), noop());
        PermissionRequest r = new PermissionRequest();
        r.setKind("shell");
        r.setExtensionData(Map.of("commands", List.of(Map.of("identifier", "git status"), Map.of("identifier", "git diff"))));
        o.getPermissions().getOnRequest().handle(r, new PermissionInvocation().setSessionId("s-1")).get(5, TimeUnit.SECONDS);
        assertThat(asks.get(0).command()).isEqualTo("git status; git diff");
        assertThat(asks.get(0).requestId()).as("no ID from the engine: a random one").isNotBlank();
    }

    // ---- agents ----

    @Test
    void anAgentIsQualifiedByItsPlugin() {
        AgentInfo plain = new AgentInfo().setName("griller");
        AgentInfo plugged = new AgentInfo().setName("griller").setPluginId("aisdlc");
        AgentInfo already = new AgentInfo().setName("aisdlc:griller").setPluginId("aisdlc");
        assertThat(CurrentSdkEngine.qualified(plain)).isEqualTo("griller");
        assertThat(CurrentSdkEngine.qualified(plugged)).isEqualTo("aisdlc:griller");
        assertThat(CurrentSdkEngine.qualified(already)).isEqualTo("aisdlc:griller");
        assertThat(CurrentSdkEngine.sameAgent("aisdlc:griller", plugged)).isTrue();
        assertThat(CurrentSdkEngine.sameAgent("aisdlc:griller", plain)).isTrue();
        assertThat(CurrentSdkEngine.sameAgent("aisdlc:planner", plugged)).isFalse();
    }

    /** Review fix m14: a griller from another plugin is not aisdlc:griller; an engine that cannot say is refused. */
    @Test
    void anAgentOfAnotherPluginOrOneTheEngineCannotNameIsNotFound() {
        AgentInfo otherPlugin = new AgentInfo().setName("griller").setPluginId("team-kit");
        AgentInfo otherQualified = new AgentInfo().setName("team-kit:griller");
        assertThat(CurrentSdkEngine.sameAgent("aisdlc:griller", otherPlugin)).isFalse();
        assertThat(CurrentSdkEngine.sameAgent("aisdlc:griller", otherQualified)).isFalse();
        assertThat(CurrentSdkEngine.sameAgent("aisdlc:griller", new AgentInfo().setName("Griller").setPluginId("AISDLC")))
                .isTrue();
        assertThatThrownBy(() -> CurrentSdkEngine.verifyAgent("aisdlc:griller", () -> otherPlugin))
                .isInstanceOfSatisfying(EngineException.class,
                        e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND))
                .hasMessageContaining("team-kit:griller");

        assertThatThrownBy(() -> CurrentSdkEngine.verifyAgent("aisdlc:griller", () -> {
            throw new UnsupportedOperationException("no current agent");
        })).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND))
                .hasMessageContaining("could not say").hasMessageContaining("no current agent");
        assertThatThrownBy(() -> CurrentSdkEngine.verifyAgent("aisdlc:griller", () -> null))
                .isInstanceOf(EngineException.class);
        CurrentSdkEngine.verifyAgent("aisdlc:griller", () -> new AgentInfo().setName("griller").setPluginId("aisdlc"));
    }

    // ---- connections (5.2, 14.2) ----

    @Test
    void aCliConnectionStartsTheCliPathWithTheEnvironmentAndNoArguments() {
        EngineConnection c = EngineConnection.cli(Path.of("C:\\tools\\copilot\\copilot.exe"),
                ChildEnvironment.of(Map.of("PATH", "C:\\Windows")));
        var o = CurrentSdkEngine.toClientOptions(c);
        var s = (com.microsoft.copilot.rpc.SpawnedStdioRuntimeConnection) o.getRuntime();
        assertThat(s.getPath()).isEqualTo("C:\\tools\\copilot\\copilot.exe");
        assertThat(s.getEnvironment()).containsEntry("COPILOT_TELEMETRY_DISABLED", "true")
                .containsEntry("COPILOT_AUTO_UPDATE", "false").containsEntry("PATH", "C:\\Windows");
        assertThat(o.isAutoStart()).isFalse();
    }

    @Test
    void anEmptyEnvironmentIsLeftUnsetSoTheChildInheritsOurs() {
        var o = CurrentSdkEngine.toClientOptions(EngineConnection.cli(Path.of("C:\\x\\copilot.exe"), Map.of()));
        var s = (com.microsoft.copilot.rpc.SpawnedStdioRuntimeConnection) o.getRuntime();
        assertThat(s.getEnvironment()).as("an empty map would clear the child's environment").isNull();
    }

    // ---- failures the developer can act on ----

    @Test
    void aProtocolMismatchNamesTheFix() {
        EngineConnection cli = EngineConnection.cli(Path.of("C:\\x\\copilot.exe"), Map.of());
        Throwable sdk = new CompletionException(new java.io.IOException("SDK protocol version mismatch: SDK supports"
                + " versions 4-4, but server reports version 3. Please update your SDK or server to ensure compatibility."));
        EngineException e = CurrentSdkEngine.startFailure(sdk, cli);
        assertThat(e.kind()).isEqualTo(EngineException.Kind.PROTOCOL);
        assertThat(e.getMessage()).contains("current SDK", "accepts protocol 4", "the CLI reports 3",
                "aisdlc doctor --probe");

        EngineException range = CurrentSdkEngine.startFailure(new IllegalStateException("SDK protocol version mismatch:"
                + " SDK supports versions 2-4, but server reports version 9. Please update"), cli);
        assertThat(range.getMessage()).contains("protocols 2 to 4", "the CLI reports 9");

        EngineException none = CurrentSdkEngine.startFailure(new IllegalStateException("SDK protocol version mismatch:"
                + " SDK supports versions 4-4, but server does not report a protocol version."), cli);
        assertThat(none.kind()).isEqualTo(EngineException.Kind.PROTOCOL);
    }

    @Test
    void aMissingEngineJarNamesLoaderPath() {
        EngineConnection mirror = EngineConnection.mirror(EngineConnection.MODE_IN_PROCESS, Map.of());
        EngineException e = CurrentSdkEngine.startFailure(new java.io.FileNotFoundException(
                "Missing native resource: native/win32-x64/runtime.node"), mirror);
        assertThat(e.kind()).isEqualTo(EngineException.Kind.NOT_FOUND);
        assertThat(e.getMessage()).contains("-Dloader.path", "copilot-sdk-runtime", "ui.runtime.source");
    }

    @Test
    void aMissingCliNamesTheFixAndTheMessageHoldsNoEnvironment() {
        EngineConnection cli = EngineConnection.cli(Path.of("C:\\x\\copilot.exe"), Map.of("SECRET_TOKEN", "hunter2"));
        EngineException e = CurrentSdkEngine.startFailure(new java.io.IOException(
                "Cannot run program \"C:\\x\\copilot.exe\": CreateProcess error=2, The system cannot find the file"), cli);
        assertThat(e.kind()).isEqualTo(EngineException.Kind.NOT_FOUND);
        assertThat(e.getMessage()).contains("ui.runtime.cliPath").doesNotContain("hunter2");
        assertThat(cli.toString()).doesNotContain("hunter2");
    }

    @Test
    void anyOtherStartFailureIsStartFailed() {
        EngineException e = CurrentSdkEngine.startFailure(new CompletionException(new IllegalStateException("boom")),
                EngineConnection.cli(Path.of("C:\\x\\copilot.exe"), Map.of()));
        assertThat(e.kind()).isEqualTo(EngineException.Kind.START_FAILED);
        assertThat(e.getMessage()).contains("boom");
    }

    @Test
    void startingAMissingCliFailsWithoutRunningAnything() {
        Path missing = Path.of(System.getProperty("java.io.tmpdir"), "aisdlc-no-such-dir", "copilot.exe");
        java.util.logging.Logger sdkLog = java.util.logging.Logger.getLogger("com.microsoft.copilot");
        java.util.logging.Level before = sdkLog.getLevel();
        sdkLog.setLevel(java.util.logging.Level.OFF); // the SDK logs the failed start with a stack trace
        CopilotEngine engine = EngineFactory.create("current", EngineConnection.cli(missing, Map.of()),
                getClass().getClassLoader());
        try {
            assertThatThrownBy(engine::start).isInstanceOfSatisfying(EngineException.class,
                    e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.NOT_FOUND));
            assertThatThrownBy(engine::status).isInstanceOfSatisfying(EngineException.class,
                    e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
        } finally {
            engine.close();
            sdkLog.setLevel(before);
        }
        assertThatThrownBy(engine::start).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
    }

    // ---- the provider ----

    @Test
    void theProviderAnswersToCurrentAndAcceptsBothConnectionKinds() {
        CurrentSdkEngineProvider p = new CurrentSdkEngineProvider();
        assertThat(p.sdk()).isEqualTo(CopilotEngineProvider.CURRENT);
        for (EngineConnection c : List.of(
                EngineConnection.cli(Path.of("C:\\x\\copilot.exe"), Map.of()),
                EngineConnection.mirror(EngineConnection.MODE_IN_PROCESS, Map.of()),
                EngineConnection.mirror(EngineConnection.MODE_SPAWNED, Map.of()))) {
            CopilotEngine e = EngineFactory.create("current", c, getClass().getClassLoader());
            assertThat(e).isInstanceOf(CurrentSdkEngine.class);
            e.close();
        }
    }

    @Test
    void theLegacySdkIsRefusedForMirror() {
        assertThatThrownBy(() -> EngineFactory.create("legacy",
                EngineConnection.mirror(EngineConnection.MODE_SPAWNED, Map.of()), getClass().getClassLoader()))
                .isInstanceOfSatisfying(EngineException.class,
                        e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.MIRROR_NEEDS_CURRENT));
    }

    @Test
    void closeNeverThrowsAndEndsTheEngineFor() {
        CurrentSdkEngine engine = new CurrentSdkEngine(EngineConnection.cli(Path.of("C:\\x\\copilot.exe"), Map.of()));
        engine.close();
        engine.close();
        assertThat(engine.connected()).isFalse();
    }
}
