package aisdlc.copilot.current;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.CopilotEngineContract;
import aisdlc.copilot.EngineConnection;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolCall;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.copilot.generated.SessionEvent;
import com.microsoft.copilot.rpc.CopilotClientOptions;
import com.microsoft.copilot.rpc.CreateSessionOptions;
import com.microsoft.copilot.rpc.HookInvocation;
import com.microsoft.copilot.rpc.InProcessRuntimeConnection;
import com.microsoft.copilot.rpc.OwnedRuntimeConnection;
import com.microsoft.copilot.rpc.PermissionInvocation;
import com.microsoft.copilot.rpc.PermissionRequest;
import com.microsoft.copilot.rpc.PermissionRequestResult;
import com.microsoft.copilot.rpc.PermissionRequestResultKind;
import com.microsoft.copilot.rpc.PreToolUseHookInput;
import com.microsoft.copilot.rpc.PreToolUseHookOutput;
import com.microsoft.copilot.rpc.ResumeSessionOptions;
import com.microsoft.copilot.rpc.SpawnedStdioRuntimeConnection;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * WP39: the shared {@link CopilotEngineContract} against {@code com.microsoft:copilot-sdk} 2.0.12's option classes. It
 * builds the options the adapter builds ({@code toClientOptions}, {@code toCreateOptions}, {@code toResumeOptions}), reads
 * them back through the SDK's getters, calls the hooks and the permission handler with the SDK's own input classes, and
 * parses fixture events with the SDK's own mapper. No engine is started and no model is called.
 */
class CurrentSdkEngineContractTest extends CopilotEngineContract {

    private static final ObjectMapper SDK_MAPPER = sdkMapper();

    /** The SDK's mapper is behind a package-private class; a test may reach it by reflection to use the very one. */
    private static ObjectMapper sdkMapper() {
        try {
            Class<?> c = Class.forName("com.microsoft.copilot.JsonRpcClient");
            Method m = c.getDeclaredMethod("getObjectMapper");
            m.setAccessible(true);
            return (ObjectMapper) m.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("the SDK's mapper moved; update the test", e);
        }
    }

    static ObjectMapper sdkMapperForTests() {
        return SDK_MAPPER;
    }

    @Override
    protected String sdk() {
        return "current";
    }

    @Override
    protected Class<? extends CopilotEngine> engineType() {
        return CurrentSdkEngine.class;
    }

    @Override
    protected String expectedClientMode() {
        return "CODING_AGENT";
    }

    @Override
    protected boolean supportsMirror() {
        return true;
    }

    @Override
    protected Set<String> eventTypesNotInSdk() {
        // 2.0.12 has no partial result event: its shell output is tool.shell_output, tested in CurrentSdkEngineTest
        return Set.of("tool.execution_partial_result");
    }

    @Override
    protected Path moduleDir() {
        return Path.of(System.getProperty("basedir", ".")).toAbsolutePath().normalize();
    }

    @Override
    protected String sdkPackage() {
        return "com.microsoft.copilot";
    }

    @Override
    protected String adapterSourceFile() {
        return "CurrentSdkEngine.java";
    }

    // ---- client options ----

    @Override
    protected ClientOptions clientOptions(EngineConnection connection) {
        CopilotClientOptions o = CurrentSdkEngine.toClientOptions(connection);
        ClientOptions v = new ClientOptions();
        v.clientMode = o.getMode() == null ? null : o.getMode().name();
        v.autoRestart = o.isAutoStart(); // the SDK has no restart option; autoStart off means nothing starts on its own
        v.telemetryExport = o.getObservability() != null && o.getObservability().getTelemetry() != null;
        v.gitHubToken = o.getGitHub() != null && o.getGitHub().getToken() != null;
        if (o.getRuntime() instanceof SpawnedStdioRuntimeConnection s) {
            v.connection = s.getPath() == null ? ClientOptions.Connection.STDIO_WITHOUT_PATH
                    : ClientOptions.Connection.STDIO_WITH_PATH;
            v.cliPath = s.getPath();
            v.environment = s.getEnvironment();
            v.extraCliArgs = s.getArgs() == null ? List.of() : s.getArgs();
        } else if (o.getRuntime() instanceof InProcessRuntimeConnection) {
            v.connection = ClientOptions.Connection.IN_PROCESS;
        } else {
            v.connection = ClientOptions.Connection.OTHER;
        }
        if (o.getRuntime() instanceof OwnedRuntimeConnection<?> owned) {
            v.copilotHome = owned.getBaseDirectory(); // the SDK passes it to the engine as COPILOT_HOME
        }
        return v;
    }

    // ---- session options ----

    @Override
    protected SessionOptions sessionOptions(SessionSpec spec, EngineListener listener) {
        CreateSessionOptions o = CurrentSdkEngine.toCreateOptions(spec, new CurrentSdkEngine.Sink(listener));
        SessionOptions v = new SessionOptions();
        v.workingDirectory = o.getWorkingDirectory();
        v.model = o.getModel();
        v.clientName = o.getClientName();
        v.agent = o.getAgents() == null ? null : o.getAgents().getSelected();
        v.agentDirs = o.getAgents() == null ? null : o.getAgents().getDirectories();
        v.pluginDirs = o.getPlugins() == null ? null : o.getPlugins().getDirectories();
        v.skillDirs = o.getSkills() == null ? null : o.getSkills().getDirectories();
        v.instructionDirs = o.getInstructions() == null ? null : o.getInstructions().getDirectories();
        v.hookDirs = o.getHooks() == null ? null : o.getHooks().getDirectories();
        v.excludedTools = o.getTools() == null ? null : o.getTools().getExcludedTools();
        v.disabledMcpServers = o.getMcp() == null ? null : o.getMcp().getDisabledServers();
        v.sessionTelemetry = o.getGitHub() == null ? null : o.getGitHub().getTelemetryEnabled().orElse(null);
        v.streaming = o.getEvents() == null ? null : o.getEvents().isStreaming();
        v.includeSubAgentStreamingEvents = o.getEvents() == null ? null
                : o.getEvents().getIncludeSubAgentStreamingEvents().orElse(null);
        v.eventHandler = o.getEvents() != null && o.getEvents().getOnEvent() != null;
        v.preToolUseHook = o.getHooks() != null && o.getHooks().getHandlers() != null
                && o.getHooks().getHandlers().getOnPreToolUse() != null;
        v.permissionHandler = o.getPermissions() != null && o.getPermissions().getOnRequest() != null;
        v.permissionMode = o.getPermissions() != null && o.getPermissions().getMode() != null
                && o.getPermissions().getMode().isPresent();
        v.userInputHandler = o.getInteraction() != null && o.getInteraction().getOnUserInputRequest() != null;
        v.elicitationHandler = o.getInteraction() != null && o.getInteraction().getOnElicitationRequest() != null;
        v.exitPlanModeHandler = o.getInteraction() != null && o.getInteraction().getOnExitPlanModeRequest() != null;
        v.autoModeSwitchHandler = o.getInteraction() != null && o.getInteraction().getOnAutoModeSwitchRequest() != null;
        v.customAgents = o.getAgents() != null && o.getAgents().getDefinitions() != null
                && !o.getAgents().getDefinitions().isEmpty();
        v.mcpServers = o.getMcp() != null && o.getMcp().getServers() != null && !o.getMcp().getServers().isEmpty();
        return v;
    }

    @Override
    protected SessionOptions resumeOptions(String sessionId, SessionSpec spec, EngineListener listener,
                                           boolean continuePendingWork) {
        ResumeSessionOptions o = CurrentSdkEngine.toResumeOptions(spec, new CurrentSdkEngine.Sink(listener),
                continuePendingWork);
        SessionOptions v = new SessionOptions();
        v.workingDirectory = o.getWorkingDirectory();
        v.model = o.getModel();
        v.clientName = o.getClientName();
        v.agent = o.getAgents() == null ? null : o.getAgents().getSelected();
        v.agentDirs = o.getAgents() == null ? null : o.getAgents().getDirectories();
        v.pluginDirs = o.getPlugins() == null ? null : o.getPlugins().getDirectories();
        v.skillDirs = o.getSkills() == null ? null : o.getSkills().getDirectories();
        v.instructionDirs = o.getInstructions() == null ? null : o.getInstructions().getDirectories();
        v.hookDirs = o.getHooks() == null ? null : o.getHooks().getDirectories();
        v.excludedTools = o.getTools() == null ? null : o.getTools().getExcludedTools();
        v.disabledMcpServers = o.getMcp() == null ? null : o.getMcp().getDisabledServers();
        v.sessionTelemetry = o.getGitHub() == null ? null : o.getGitHub().getTelemetryEnabled().orElse(null);
        v.streaming = o.getEvents() == null ? null : o.getEvents().isStreaming();
        v.includeSubAgentStreamingEvents = o.getEvents() == null ? null
                : o.getEvents().getIncludeSubAgentStreamingEvents().orElse(null);
        v.eventHandler = o.getEvents() != null && o.getEvents().getOnEvent() != null;
        v.preToolUseHook = o.getHooks() != null && o.getHooks().getHandlers() != null
                && o.getHooks().getHandlers().getOnPreToolUse() != null;
        v.permissionHandler = o.getPermissions() != null && o.getPermissions().getOnRequest() != null;
        v.permissionMode = o.getPermissions() != null && o.getPermissions().getMode() != null
                && o.getPermissions().getMode().isPresent();
        v.userInputHandler = o.getInteraction() != null && o.getInteraction().getOnUserInputRequest() != null;
        v.elicitationHandler = o.getInteraction() != null && o.getInteraction().getOnElicitationRequest() != null;
        v.exitPlanModeHandler = o.getInteraction() != null && o.getInteraction().getOnExitPlanModeRequest() != null;
        v.autoModeSwitchHandler = o.getInteraction() != null && o.getInteraction().getOnAutoModeSwitchRequest() != null;
        v.customAgents = o.getAgents() != null && o.getAgents().getDefinitions() != null
                && !o.getAgents().getDefinitions().isEmpty();
        v.mcpServers = o.getMcp() != null && o.getMcp().getServers() != null && !o.getMcp().getServers().isEmpty();
        Optional<Boolean> cont = o.getContinuePendingWork();
        v.continuePendingWork = cont == null ? null : cont.orElse(null);
        return v;
    }

    // ---- hook and permission handler ----

    @Override
    protected HookOutput preToolUse(SessionSpec spec, ToolCall call) throws Exception {
        CreateSessionOptions o = CurrentSdkEngine.toCreateOptions(spec, new CurrentSdkEngine.Sink(null));
        PreToolUseHookInput in = new PreToolUseHookInput().setSessionId(call.sessionId()).setToolName(call.toolName())
                .setToolArgs(call.toolArgs()).setCwd(call.cwd());
        PreToolUseHookOutput out = o.getHooks().getHandlers().getOnPreToolUse()
                .handle(in, new HookInvocation().setSessionId(call.sessionId())).get(5, TimeUnit.SECONDS);
        return out == null ? null : new HookOutput(out.permissionDecision(), out.permissionDecisionReason());
    }

    @Override
    protected CompletableFuture<PermissionResult> permission(SessionSpec spec, String sessionId, String kind,
                                                             String toolCallId, Map<String, Object> fields) {
        CreateSessionOptions o = CurrentSdkEngine.toCreateOptions(spec, new CurrentSdkEngine.Sink(null));
        PermissionRequest request = new PermissionRequest();
        request.setKind(kind);
        request.setToolCallId(toolCallId);
        request.setExtensionData(fields);
        PermissionInvocation invocation = new PermissionInvocation().setSessionId(sessionId)
                .setRequestId("req-" + toolCallId);
        return o.getPermissions().getOnRequest().handle(request, invocation).thenApply(r -> mapResult(r));
    }

    private static PermissionResult mapResult(PermissionRequestResult r) {
        String kind = r.getKind();
        PermissionResult.Kind k;
        if (PermissionRequestResultKind.APPROVED.getValue().equals(kind)) {
            k = PermissionResult.Kind.APPROVED_ONCE;
        } else if (PermissionRequestResultKind.REJECTED.getValue().equals(kind)) {
            k = PermissionResult.Kind.REJECTED;
        } else if (PermissionRequestResultKind.USER_NOT_AVAILABLE.getValue().equals(kind)) {
            k = PermissionResult.Kind.USER_NOT_AVAILABLE;
        } else {
            k = PermissionResult.Kind.OTHER;
        }
        return new PermissionResult(k, r.getFeedback());
    }

    // ---- events ----

    @Override
    protected JsonNode convertEvent(String wireJson) throws Exception {
        SessionEvent e = SDK_MAPPER.readValue(wireJson, SessionEvent.class);
        return new CurrentSdkEngine.EventShaper().shape(e);
    }

    /** The fields the shared contract keeps per type, except the three that 2.0.12's data records do not have. */
    private static final Map<String, java.util.List<String>> KEPT = Map.of(
            "session.start", List.of("sessionId", "copilotVersion", "selectedModel"),
            "tool.execution_start", List.of("toolCallId", "toolName", "arguments"),
            "tool.execution_complete", List.of("toolCallId", "success"),
            "subagent.started", List.of("toolCallId", "agentName", "agentDisplayName", "model"),
            "assistant.usage", List.of("model", "inputTokens", "outputTokens", "cacheReadTokens",
                    "cacheWriteTokens", "reasoningTokens", "cost"),
            "assistant.message", List.of("content"),
            "session.error", List.of("errorType", "message"),
            "abort", List.of(),
            "session.idle", List.of());

    /**
     * The shared check, with one difference that 2.0.12 forces (reported to the lead, agreement needed): the SDK's data
     * records for {@code tool.execution_start}, {@code tool.execution_complete} and {@code assistant.usage} have no
     * {@code parentToolCallId}, so the SDK's mapper drops it from the CLI's wire form and no adapter can keep it. In
     * protocol 4 a nested agent's event carries {@code agentId} instead; the adapter turns that into
     * {@code parentToolCallId} ({@code CurrentSdkEngineTest}). Every other field of every other type is checked as the
     * contract checks it.
     */
    @Override
    @Test
    public void eventsKeepTheSessionLogShape() throws Exception {
        int checked = 0;
        for (String wire : EVENT_FIXTURES) {
            JsonNode in = Json.parse(wire);
            String type = in.get("type").asText();
            if (eventTypesNotInSdk().contains(type)) {
                continue;
            }
            JsonNode out = convertEvent(wire);
            assertThat(out).as(type + " is passed on").isNotNull();
            assertThat(out.path("type").asText()).as(type).isEqualTo(type);
            assertThat(out.path("id").asText()).isEqualTo(in.get("id").asText());
            String parent = in.get("parentId").isNull() ? null : in.get("parentId").asText();
            assertThat(out.hasNonNull("parentId") ? out.get("parentId").asText() : null)
                    .as(type + " parentId").isEqualTo(parent);
            assertThat(OffsetDateTime.parse(out.path("timestamp").asText()).toInstant())
                    .isEqualTo(OffsetDateTime.parse(in.get("timestamp").asText()).toInstant());
            for (String field : KEPT.get(type)) {
                JsonNode want = in.path("data").get(field);
                JsonNode got = out.path("data").get(field);
                assertThat(got).as(type + " data." + field).isNotNull();
                if (want.isNumber()) {
                    assertThat(got.decimalValue()).as(type + " data." + field)
                            .isEqualByComparingTo(want.decimalValue());
                } else {
                    assertThat(got).as(type + " data." + field).isEqualTo(want);
                }
            }
            checked++;
        }
        assertThat(checked).isEqualTo(EVENT_FIXTURES.size() - 1);
    }
}
