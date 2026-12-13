package aisdlc.copilot.legacy;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.CopilotEngineContract;
import aisdlc.copilot.EngineConnection;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolCall;
import aisdlc.watch.ActivityModel;
import aisdlc.watch.Agent;
import aisdlc.watch.Item;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.copilot.rpc.CopilotClientOptions;
import com.github.copilot.rpc.HookInvocation;
import com.github.copilot.rpc.InProcessRuntimeConnection;
import com.github.copilot.rpc.PermissionInvocation;
import com.github.copilot.rpc.PermissionRequest;
import com.github.copilot.rpc.PermissionRequestResult;
import com.github.copilot.rpc.PermissionRequestResultKind;
import com.github.copilot.rpc.PreToolUseHookInput;
import com.github.copilot.rpc.PreToolUseHookOutput;
import com.github.copilot.rpc.ResumeSessionConfig;
import com.github.copilot.rpc.RuntimeConnection;
import com.github.copilot.rpc.SessionConfig;
import com.github.copilot.rpc.StdioRuntimeConnection;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The shared contract (section 13.2) for {@link LegacySdkEngine}: its option objects are built offline and read back
 * through the 1.0.34 SDK's getters; its hooks and permission handler are called with the SDK's own input types; fixture
 * events go through the SDK's event classes. Plus the event row of 13.2: the converted fixtures fold through 1a's
 * {@link ActivityModel} into the expected items.
 */
class LegacySdkEngineContractTest extends CopilotEngineContract {

    @Override
    protected String sdk() {
        return "legacy";
    }

    @Override
    protected Class<? extends CopilotEngine> engineType() {
        return LegacySdkEngine.class;
    }

    @Override
    protected String expectedClientMode() {
        return "COPILOT_CLI";
    }

    @Override
    protected ClientOptions clientOptions(EngineConnection connection) {
        return view(LegacySdkEngine.toClientOptions(connection));
    }

    /** The client options read back through the SDK's getters. */
    static ClientOptions view(CopilotClientOptions o) {
        ClientOptions v = new ClientOptions();
        RuntimeConnection rc = o.getConnection();
        List<String> extra = new ArrayList<>();
        if (o.getCliArgs() != null) {
            extra.addAll(Arrays.asList(o.getCliArgs()));
        }
        if (rc instanceof StdioRuntimeConnection stdio) {
            v.connection = stdio.getPath() != null ? ClientOptions.Connection.STDIO_WITH_PATH
                    : ClientOptions.Connection.STDIO_WITHOUT_PATH;
            v.cliPath = stdio.getPath();
            if (stdio.getArgs() != null) {
                extra.addAll(stdio.getArgs());
            }
        } else if (rc instanceof InProcessRuntimeConnection) {
            v.connection = ClientOptions.Connection.IN_PROCESS;
        } else {
            v.connection = ClientOptions.Connection.OTHER;
        }
        v.clientMode = o.getMode() == null ? null : o.getMode().name();
        v.environment = o.getEnvironment();
        v.autoRestart = o.isAutoRestart();
        v.extraCliArgs = extra;
        v.telemetryExport = o.getTelemetry() != null;
        v.copilotHome = o.getCopilotHome();
        v.gitHubToken = o.getGitHubToken() != null || o.getGithubToken() != null;
        return v;
    }

    @Override
    protected SessionOptions sessionOptions(SessionSpec spec, EngineListener listener) {
        SessionConfig c = LegacySdkEngine.toSessionConfig(spec, listener);
        SessionOptions o = new SessionOptions();
        o.workingDirectory = c.getWorkingDirectory();
        o.agent = c.getAgent() != null ? c.getAgent() : LegacySdkEngine.selectsAfterOpen(spec) ? spec.agent() : null;
        o.model = c.getModel();
        o.pluginDirs = c.getPluginDirectories();
        o.skillDirs = c.getSkillDirectories();
        o.agentDirs = c.getAgentDirectories();
        o.instructionDirs = c.getInstructionDirectories();
        o.hookDirs = c.getHookDirectories();
        o.excludedTools = c.getExcludedTools();
        o.disabledMcpServers = c.getDisabledMcpServers();
        o.clientName = c.getClientName();
        o.sessionTelemetry = c.getEnableSessionTelemetry().orElse(null);
        o.streaming = c.isStreaming();
        o.includeSubAgentStreamingEvents = c.getIncludeSubAgentStreamingEvents().orElse(null);
        o.preToolUseHook = c.getHooks() != null && c.getHooks().getOnPreToolUse() != null;
        o.permissionHandler = c.getOnPermissionRequest() != null;
        o.eventHandler = c.getOnEvent() != null;
        o.userInputHandler = c.getOnUserInputRequest() != null;
        o.elicitationHandler = c.getOnElicitationRequest() != null;
        o.exitPlanModeHandler = c.getOnExitPlanMode() != null;
        o.autoModeSwitchHandler = c.getOnAutoModeSwitch() != null;
        o.permissionMode = c.getPermissionMode().isPresent();
        o.customAgents = c.getCustomAgents() != null && !c.getCustomAgents().isEmpty();
        o.mcpServers = c.getMcpServers() != null && !c.getMcpServers().isEmpty();
        return o;
    }

    @Override
    protected SessionOptions resumeOptions(String sessionId, SessionSpec spec, EngineListener listener,
                                           boolean continuePendingWork) {
        ResumeSessionConfig c = LegacySdkEngine.toResumeConfig(spec, listener, continuePendingWork);
        SessionOptions o = new SessionOptions();
        o.workingDirectory = c.getWorkingDirectory();
        o.agent = c.getAgent() != null ? c.getAgent() : LegacySdkEngine.selectsAfterOpen(spec) ? spec.agent() : null;
        o.model = c.getModel();
        o.pluginDirs = c.getPluginDirectories();
        o.skillDirs = c.getSkillDirectories();
        o.agentDirs = c.getAgentDirectories();
        o.instructionDirs = c.getInstructionDirectories();
        o.hookDirs = c.getHookDirectories();
        o.excludedTools = c.getExcludedTools();
        o.disabledMcpServers = c.getDisabledMcpServers();
        o.clientName = c.getClientName();
        o.sessionTelemetry = c.getEnableSessionTelemetry().orElse(null);
        o.streaming = c.isStreaming();
        o.includeSubAgentStreamingEvents = c.getIncludeSubAgentStreamingEvents().orElse(null);
        o.preToolUseHook = c.getHooks() != null && c.getHooks().getOnPreToolUse() != null;
        o.permissionHandler = c.getOnPermissionRequest() != null;
        o.eventHandler = c.getOnEvent() != null;
        o.userInputHandler = c.getOnUserInputRequest() != null;
        o.elicitationHandler = c.getOnElicitationRequest() != null;
        o.exitPlanModeHandler = c.getOnExitPlanMode() != null;
        o.autoModeSwitchHandler = c.getOnAutoModeSwitch() != null;
        o.permissionMode = c.getPermissionMode().isPresent();
        o.customAgents = c.getCustomAgents() != null && !c.getCustomAgents().isEmpty();
        o.mcpServers = c.getMcpServers() != null && !c.getMcpServers().isEmpty();
        o.continuePendingWork = c.getContinuePendingWork().orElse(null);
        return o;
    }

    @Override
    protected HookOutput preToolUse(SessionSpec spec, ToolCall call) throws Exception {
        SessionConfig c = LegacySdkEngine.toSessionConfig(spec, (EngineListener) null);
        PreToolUseHookInput input = new PreToolUseHookInput().setSessionId(call.sessionId())
                .setToolName(call.toolName()).setToolArgs(call.toolArgs()).setCwd(call.cwd())
                .setTimestamp(1_765_620_000_000L);
        PreToolUseHookOutput out = c.getHooks().getOnPreToolUse()
                .handle(input, new HookInvocation().setSessionId(call.sessionId())).get(5, TimeUnit.SECONDS);
        return out == null ? null : new HookOutput(out.permissionDecision(), out.permissionDecisionReason());
    }

    @Override
    protected CompletableFuture<PermissionResult> permission(SessionSpec spec, String sessionId, String kind,
                                                             String toolCallId, Map<String, Object> fields) {
        SessionConfig c = LegacySdkEngine.toSessionConfig(spec, (EngineListener) null);
        Map<String, Object> wire = new LinkedHashMap<>(fields);
        wire.put("kind", kind);
        wire.put("toolCallId", toolCallId);
        PermissionRequest request = PermissionRequest.fromJsonValue(wire);
        PermissionInvocation invocation = new PermissionInvocation().setSessionId(sessionId);
        return c.getOnPermissionRequest().handle(request, invocation).thenApply(LegacySdkEngineContractTest::view);
    }

    /** The SDK's permission result, by meaning. */
    static PermissionResult view(PermissionRequestResult r) {
        String kind = r == null ? null : r.getKind();
        if (PermissionRequestResultKind.APPROVED.getValue().equals(kind)) {
            return new PermissionResult(PermissionResult.Kind.APPROVED_ONCE, null);
        }
        if (PermissionRequestResultKind.REJECTED.getValue().equals(kind)) {
            return new PermissionResult(PermissionResult.Kind.REJECTED, r.getFeedback());
        }
        if (PermissionRequestResultKind.USER_NOT_AVAILABLE.getValue().equals(kind)) {
            return new PermissionResult(PermissionResult.Kind.USER_NOT_AVAILABLE, null);
        }
        return new PermissionResult(PermissionResult.Kind.OTHER, r == null ? null : r.getFeedback());
    }

    @Override
    protected JsonNode convertEvent(String wireJson) {
        return LegacySdkEngine.toEventJson(LegacySdkEngine.parseEvent(wireJson));
    }

    @Override
    protected Path moduleDir() {
        return LegacySdkEngineTest.moduleDir();
    }

    @Override
    protected String sdkPackage() {
        return "com.github" + ".copilot";
    }

    @Override
    protected String adapterSourceFile() {
        return "LegacySdkEngine.java";
    }

    // ---- the event row of 13.2: SDK event -> adapter JSON -> ActivityModel items ----

    @Test
    void fixtureEventsFoldThroughTheActivityModelIntoTheExpectedItems() {
        ActivityModel model = new ActivityModel("C:\\work\\order-service");
        List<Item> items = new ArrayList<>();
        for (String wire : EVENT_FIXTURES) {
            items.addAll(model.accept(convertEvent(wire)));
        }
        assertThat(model.accept(convertEvent(DELTA_FIXTURE))).isEmpty();
        assertThat(items).extracting(Item::kind).containsExactly(Item.Kind.TOOL, Item.Kind.OUTPUT, Item.Kind.TOOL_DONE,
                Item.Kind.AGENT_STARTED, Item.Kind.USAGE, Item.Kind.MESSAGE, Item.Kind.SESSION_ERROR,
                Item.Kind.SESSION_ABORTED);

        Item tool = items.get(0);
        assertThat(tool.tool()).isEqualTo("powershell");
        assertThat(tool.summary()).as("the arguments arrive: the call's description is its summary")
                .contains("Run the tests");

        Item output = items.get(1);
        assertThat(output.summary()).isEqualTo("[INFO] Tests run: 3, Failures: 0");
        assertThat(output.detail()).isEqualTo("call-1");
        assertThat(output.tool()).isEqualTo("powershell");

        assertThat(items.get(2).ok()).isTrue();

        Item started = items.get(3);
        assertThat(started.agentLabel()).isEqualTo("builder");
        assertThat(started.detail()).isEqualTo("model-tier-2");

        Item usage = items.get(4);
        assertThat(usage.agentLabel()).as("usage with parentToolCallId belongs to the subagent").isEqualTo("builder");
        assertThat(usage.summary()).isEqualTo("in 1200, out 300, cache read 800, cache write 100, reasoning 50");
        assertThat(usage.detail()).isEqualTo("model-tier-2");

        assertThat(items.get(5).agentLabel()).isEqualTo(Agent.MAIN);
        assertThat(items.get(5).summary()).contains("Done: 3 questions raised.");
        assertThat(items.get(6).detail()).contains("The model call failed");

        Agent builder = model.agents().stream().filter(a -> "builder".equals(a.label())).findFirst().orElseThrow();
        assertThat(builder.name()).isEqualTo("aisdlc:builder");
        assertThat(builder.inputTokens()).isEqualTo(1200);
        assertThat(builder.outputTokens()).isEqualTo(300);
        assertThat(builder.cacheReadTokens()).isEqualTo(800);
        assertThat(builder.cacheWriteTokens()).isEqualTo(100);
        assertThat(builder.reasoningTokens()).isEqualTo(50);
        assertThat(builder.toolCalls()).isEqualTo(1);
        assertThat(model.idle()).isTrue();
    }
}
