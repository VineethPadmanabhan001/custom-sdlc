package aisdlc.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The shared contract every engine adapter meets (slice 1c, sections 5.3 to 5.7, 7.1, 7.2 and 13.2). WP30's
 * {@code LegacySdkEngine} and WP39's {@code CurrentSdkEngine} each have one test class that extends this one. It runs
 * offline: no CLI is started and no model is called. The adapter's test turns its SDK's option objects, hook output and
 * permission result into the neutral views below by reading them back through the SDK's getters; this class holds the
 * expectations, so both adapters are held to the same ones.
 *
 * <p>What the adapter's test supplies is the abstract methods. Each says what to build and what to read back.
 */
public abstract class CopilotEngineContract {

    // ===================================================================================================================
    // What each adapter's test supplies
    // ===================================================================================================================

    /** {@code legacy} or {@code current}: what the adapter's provider answers to. */
    protected abstract String sdk();

    /** The adapter class ({@code LegacySdkEngine.class}). */
    protected abstract Class<? extends CopilotEngine> engineType();

    /** The client mode the SDK is given: {@code COPILOT_CLI} for 1.0.34, {@code CODING_AGENT} for 2.0.12 (section 5.7). */
    protected abstract String expectedClientMode();

    /** True when the SDK can use a {@code mirror} connection (only the current SDK, O-58). */
    protected boolean supportsMirror() {
        return false;
    }

    /** The loader the provider is found with; the adapter module's own by default. */
    protected ClassLoader providerLoader() {
        return getClass().getClassLoader();
    }

    /**
     * The client options the adapter builds for the connection ({@code toClientOptions}), read back. For a
     * {@code mirror} connection with an SDK that cannot use it, throw the adapter's
     * {@code EngineException(MIRROR_NEEDS_CURRENT)}.
     */
    protected abstract ClientOptions clientOptions(EngineConnection connection) throws Exception;

    /** The session options the adapter builds for {@link CopilotEngine#open} ({@code toSessionConfig}), read back. */
    protected abstract SessionOptions sessionOptions(SessionSpec spec, EngineListener listener) throws Exception;

    /** The options the adapter builds for {@link CopilotEngine#resume} ({@code toResumeConfig}), read back. */
    protected abstract SessionOptions resumeOptions(String sessionId, SessionSpec spec, EngineListener listener,
                                                    boolean continuePendingWork) throws Exception;

    /**
     * Builds the session options from the spec, takes their {@code preToolUse} hook, calls it with the SDK's hook input
     * made from {@code call} (session ID, tool name, tool arguments, cwd), waits for its output (a few seconds at most)
     * and reads it back: null when the output is null (no decision), else its decision and reason.
     */
    protected abstract HookOutput preToolUse(SessionSpec spec, ToolCall call) throws Exception;

    /**
     * Builds the session options from the spec, takes their permission handler, and calls it with the SDK's request
     * (this kind and tool call ID; {@code fields} as its other fields) and invocation (this session ID). Returns at
     * once with the handler's future, mapped to {@link PermissionResult}; it must not wait for the future.
     */
    protected abstract CompletableFuture<PermissionResult> permission(SessionSpec spec, String sessionId, String kind,
                                                                      String toolCallId, Map<String, Object> fields)
            throws Exception;

    /**
     * Parses one event of the CLI's wire form with the SDK's own mapper into the SDK's event class, and turns it into
     * the session-log JSON the adapter gives its {@link EngineListener}. Null when the adapter drops it.
     */
    protected abstract JsonNode convertEvent(String wireJson) throws Exception;

    /** Event types of {@link #EVENT_FIXTURES} the SDK has no class for (2.0.12 has no partial result event). */
    protected Set<String> eventTypesNotInSdk() {
        return Set.of();
    }

    /** The adapter module's folder (its {@code basedir}), for the source scans. */
    protected abstract Path moduleDir();

    /** The SDK's Java package: {@code com.github.copilot} or {@code com.microsoft.copilot}. */
    protected abstract String sdkPackage();

    /** The one source file that may use the SDK: {@code LegacySdkEngine.java} or {@code CurrentSdkEngine.java}. */
    protected abstract String adapterSourceFile();

    // ===================================================================================================================
    // The neutral views the adapter's test fills
    // ===================================================================================================================

    /** The client options, read back through the SDK's getters. */
    public static final class ClientOptions {

        /** How the SDK reaches the engine. */
        public enum Connection {
            /** A CLI child on stdio, with the CLI's path ({@code forStdio(path)}, {@code forSpawnedStdio(path)}). */
            STDIO_WITH_PATH,
            /** A child on stdio from the engine JAR, no path ({@code forSpawnedStdio()}; mirror, spawned). */
            STDIO_WITHOUT_PATH,
            /** In this process ({@code forInProcess()}; mirror, in-process). */
            IN_PROCESS,
            /** Anything else (a URL, a port): never right. */
            OTHER
        }

        public Connection connection;
        /** The CLI path the connection names, or null. */
        public String cliPath;
        /** The client mode's name ({@code COPILOT_CLI}, {@code CODING_AGENT}). */
        public String clientMode;
        /** The environment map given to the SDK. */
        public Map<String, String> environment;
        /** {@code autoRestart}: must be off (section 5.3). */
        public boolean autoRestart;
        /** CLI arguments the adapter added; the SDK adds {@code --no-auto-update} itself (section 5.3). */
        public List<String> extraCliArgs = List.of();
        /** True when an OpenTelemetry export was configured ({@code setTelemetry}); never (section 5.3). */
        public boolean telemetryExport;
        /** The Copilot home set, or null: never set, so the CLI's own sign-in is used (section 5.4). */
        public String copilotHome;
        /** True when a GitHub token was given to the SDK: never; the UI handles no token (section 5.3). */
        public boolean gitHubToken;
    }

    /** The session (or resume) options, read back through the SDK's getters. */
    public static final class SessionOptions {
        public String workingDirectory;
        public String agent;
        public String model;
        /** Each folder as the SDK holds it (a string); null when not set. */
        public List<String> pluginDirs;
        public List<String> skillDirs;
        public List<String> agentDirs;
        public List<String> instructionDirs;
        public List<String> hookDirs;
        public List<String> excludedTools;
        public List<String> disabledMcpServers;
        public String clientName;
        /** Session telemetry as set; must be false (section 5.3). */
        public Boolean sessionTelemetry;
        /** Must be true (O-88). */
        public Boolean streaming;
        /** Must be true (section 5.4). */
        public Boolean includeSubAgentStreamingEvents;
        /** A {@code preToolUse} hook is set (section 7.1). */
        public boolean preToolUseHook;
        /** A permission handler is set (section 7.2). */
        public boolean permissionHandler;
        /** An event handler is set (section 5.5). */
        public boolean eventHandler;
        /** Never set (DD-3, DD-7; O-67): no handler lets an agent ask the developer. */
        public boolean userInputHandler;
        public boolean elicitationHandler;
        public boolean exitPlanModeHandler;
        public boolean autoModeSwitchHandler;
        /** Never set (section 5.4). */
        public boolean permissionMode;
        public boolean customAgents;
        public boolean mcpServers;
        /** Resume only: {@code continuePendingWork} as set; null when not set. */
        public Boolean continuePendingWork;
    }

    /** The {@code preToolUse} hook's output: the decision ({@code deny}, ...) and its reason. */
    public record HookOutput(String decision, String reason) {
    }

    /** The permission handler's result, by meaning. */
    public record PermissionResult(Kind kind, String feedback) {

        public enum Kind {
            /** Approved for this one request. */
            APPROVED_ONCE,
            /** Rejected; the agent sees the feedback. */
            REJECTED,
            /** Nobody can answer. */
            USER_NOT_AVAILABLE,
            /** Anything else, such as approval for the session or a read-only grant: never right. */
            OTHER
        }
    }

    // ===================================================================================================================
    // Fixtures
    // ===================================================================================================================

    /** The child's environment a fixture UI process has: its own variables, one of ours set wrong. */
    protected static final Map<String, String> PROCESS_ENVIRONMENT = fixtureEnvironment();

    private static Map<String, String> fixtureEnvironment() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("PATH", "C:\\Windows\\system32;C:\\tools\\copilot");
        m.put("USERPROFILE", "C:\\Users\\developer");
        m.put("HTTPS_PROXY", "http://127.0.0.1:3128");
        m.put("NO_PROXY", "localhost,127.0.0.1");
        m.put("COPILOT_TELEMETRY_DISABLED", "false");
        return m;
    }

    /** A fixture CLI path; nothing is started. */
    protected static final Path CLI = Path.of("C:\\tools\\copilot\\copilot.exe");

    protected EngineConnection cliConnection() {
        return EngineConnection.cli(CLI, ChildEnvironment.of(PROCESS_ENVIRONMENT));
    }

    /** A spec with every field set, and gates that record what they see. */
    protected SessionSpec fullSpec(ToolGate gate, PermissionGate permissions) {
        Path repo = Path.of("C:\\work\\order-service");
        return new SessionSpec(repo, "aisdlc:griller", "model-tier-1",
                List.of(Path.of("C:\\aisdlc\\plugins\\aisdlc"), Path.of("C:\\aisdlc\\plugins\\team")),
                List.of(repo.resolve(".github\\skills")), List.of(repo.resolve(".github\\agents")),
                List.of(repo.resolve(".github\\instructions")), List.of(repo.resolve(".github\\hooks")),
                List.of("web_fetch", "web_search"), List.of("github-mcp-server", "githubiq"),
                SessionSpec.CLIENT_NAME, gate, permissions);
    }

    /** A spec with no folder, no excluded tool and no disabled server. */
    protected SessionSpec bareSpec(ToolGate gate, PermissionGate permissions) {
        return new SessionSpec(Path.of("C:\\work\\order-service"), "aisdlc:planner", "model-tier-2", List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), SessionSpec.CLIENT_NAME, gate, permissions);
    }

    private static final ToolGate NO_DECISION = call -> ToolDecision.noDecision();
    private static final PermissionGate NEVER_ANSWERS = ask -> new CompletableFuture<>();
    private static final EngineListener IGNORE = (id, event) -> { };

    /**
     * Events in the CLI's wire form, one per type the runner and the activity model read (section 5.5). Synthetic:
     * never a copy of a real log.
     */
    protected static final List<String> EVENT_FIXTURES = List.of(
            event("session.start", 1, null, "{\"sessionId\":\"s-1\",\"copilotVersion\":\"1.0.96\","
                    + "\"selectedModel\":\"model-tier-1\"}"),
            event("tool.execution_start", 2, 1, "{\"toolCallId\":\"call-1\",\"toolName\":\"powershell\","
                    + "\"arguments\":{\"command\":\"aisdlc test\",\"description\":\"Run the tests\"},"
                    + "\"parentToolCallId\":\"task-1\"}"),
            event("tool.execution_partial_result", 3, 2, "{\"toolCallId\":\"call-1\","
                    + "\"partialOutput\":\"[INFO] Tests run: 3, Failures: 0\"}"),
            event("tool.execution_complete", 4, 3, "{\"toolCallId\":\"call-1\",\"success\":true,"
                    + "\"result\":{\"content\":\"ok\"},\"parentToolCallId\":\"task-1\"}"),
            event("subagent.started", 5, 4, "{\"toolCallId\":\"task-1\",\"agentName\":\"aisdlc:builder\","
                    + "\"agentDisplayName\":\"builder\",\"agentDescription\":\"Builds one task\",\"model\":\"model-tier-2\"}"),
            event("assistant.usage", 6, 5, "{\"model\":\"model-tier-2\",\"inputTokens\":1200,\"outputTokens\":300,"
                    + "\"cacheReadTokens\":800,\"cacheWriteTokens\":100,\"reasoningTokens\":50,\"cost\":1.0,"
                    + "\"parentToolCallId\":\"task-1\"}"),
            event("assistant.message", 7, 6, "{\"messageId\":\"m-1\",\"content\":\"Done: 3 questions raised.\"}"),
            event("session.error", 8, 7, "{\"errorType\":\"model\",\"message\":\"The model call failed\"}"),
            event("abort", 9, 8, "{}"),
            event("session.idle", 10, 9, "{}"));

    /** Data fields each fixture type must keep, under the same names (section 5.5). */
    private static final Map<String, List<String>> KEPT = Map.of(
            "session.start", List.of("sessionId", "copilotVersion", "selectedModel"),
            "tool.execution_start", List.of("toolCallId", "toolName", "arguments", "parentToolCallId"),
            "tool.execution_partial_result", List.of("toolCallId", "partialOutput"),
            "tool.execution_complete", List.of("toolCallId", "success", "parentToolCallId"),
            "subagent.started", List.of("toolCallId", "agentName", "agentDisplayName", "model"),
            "assistant.usage", List.of("model", "inputTokens", "outputTokens", "cacheReadTokens", "cacheWriteTokens",
                    "reasoningTokens", "cost", "parentToolCallId"),
            "assistant.message", List.of("content"),
            "session.error", List.of("errorType", "message"),
            "abort", List.of(),
            "session.idle", List.of());

    protected static final String DELTA_FIXTURE =
            event("assistant.message_delta", 11, 10, "{\"messageId\":\"m-1\",\"deltaContent\":\"Do\"}");

    private static String event(String type, int n, Integer parent, String data) {
        return "{\"type\":\"" + type + "\",\"id\":\"" + uuid(n) + "\",\"timestamp\":\"2026-12-13T10:00:"
                + String.format(java.util.Locale.ROOT, "%02d", n) + ".250Z\",\"parentId\":" + (parent == null ? "null" : "\"" + uuid(parent) + "\"")
                + ",\"data\":" + data + "}";
    }

    private static String uuid(int n) {
        return String.format("00000000-0000-4000-8000-%012d", n);
    }

    // ===================================================================================================================
    // The provider and the life cycle (sections 5.1, 5.3)
    // ===================================================================================================================

    @Test
    public void theFactoryFindsTheAdapterByUiSdk() {
        assertThat(EngineFactory.available(providerLoader())).contains(sdk());
        CopilotEngine engine = EngineFactory.create(sdk(), cliConnection(), providerLoader());
        try {
            assertThat(engine).isInstanceOf(engineType());
        } finally {
            engine.close();
        }
    }

    @Test
    public void anEngineStartsNothingUntilStartAndClosesMoreThanOnce() {
        CopilotEngine engine = EngineFactory.create(sdk(), cliConnection(), providerLoader());
        try {
            assertStopped(engine::status);
            assertStopped(engine::models);
            assertStopped(() -> engine.open(bareSpec(NO_DECISION, NEVER_ANSWERS), IGNORE));
            assertStopped(() -> engine.resume("s-1", bareSpec(NO_DECISION, NEVER_ANSWERS), IGNORE, true));
        } finally {
            engine.close();
            engine.close();
        }
    }

    private static void assertStopped(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(EngineException.class,
                e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
    }

    // ===================================================================================================================
    // Client options (section 5.3)
    // ===================================================================================================================

    @Test
    public void theClientStartsTheInstalledCliOnStdioWithTheWholeEnvironment() throws Exception {
        EngineConnection c = cliConnection();
        ClientOptions o = clientOptions(c);
        assertThat(o.connection).isEqualTo(ClientOptions.Connection.STDIO_WITH_PATH);
        assertThat(o.cliPath).isEqualTo(CLI.toString());
        assertThat(o.clientMode).isEqualTo(expectedClientMode());
        assertThat(o.environment).as("a full copy plus the two variables (section 5.3)")
                .containsExactlyInAnyOrderEntriesOf(c.environment())
                .containsEntry("PATH", PROCESS_ENVIRONMENT.get("PATH"))
                .containsEntry("HTTPS_PROXY", PROCESS_ENVIRONMENT.get("HTTPS_PROXY"))
                .containsEntry("USERPROFILE", PROCESS_ENVIRONMENT.get("USERPROFILE"))
                .containsEntry(ChildEnvironment.TELEMETRY_DISABLED, "true")
                .containsEntry(ChildEnvironment.AUTO_UPDATE, "false");
        assertThat(o.autoRestart).as("autoRestart is off: a crash shows on screen").isFalse();
        assertThat(o.extraCliArgs).as("the SDK adds --no-auto-update itself; the adapter adds no argument").isEmpty();
        assertThat(o.telemetryExport).as("setTelemetry is for OpenTelemetry export; never set").isFalse();
        assertThat(o.copilotHome).as("no Copilot home: the CLI's own sign-in is used").isNull();
        assertThat(o.gitHubToken).as("the UI never handles a token").isFalse();
    }

    @Test
    public void aMirrorConnectionIsUsedOnlyByTheCurrentSdk() throws Exception {
        EngineConnection inProcess = EngineConnection.mirror(EngineConnection.MODE_IN_PROCESS,
                ChildEnvironment.of(PROCESS_ENVIRONMENT));
        EngineConnection spawned = EngineConnection.mirror(EngineConnection.MODE_SPAWNED,
                ChildEnvironment.of(PROCESS_ENVIRONMENT));
        if (supportsMirror()) {
            ClientOptions a = clientOptions(inProcess);
            assertThat(a.connection).isEqualTo(ClientOptions.Connection.IN_PROCESS);
            ClientOptions b = clientOptions(spawned);
            assertThat(b.connection).isEqualTo(ClientOptions.Connection.STDIO_WITHOUT_PATH);
            assertThat(b.cliPath).isNull();
            assertThat(b.environment).containsExactlyInAnyOrderEntriesOf(spawned.environment());
            for (ClientOptions o : List.of(a, b)) {
                assertThat(o.clientMode).isEqualTo(expectedClientMode());
                assertThat(o.autoRestart).isFalse();
                assertThat(o.extraCliArgs).isEmpty();
                assertThat(o.telemetryExport).isFalse();
                assertThat(o.copilotHome).isNull();
                assertThat(o.gitHubToken).isFalse();
            }
        } else {
            for (EngineConnection mirror : List.of(inProcess, spawned)) {
                assertThatThrownBy(() -> clientOptions(mirror)).isInstanceOfSatisfying(EngineException.class,
                        e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.MIRROR_NEEDS_CURRENT));
            }
        }
    }

    // ===================================================================================================================
    // Session options (sections 5.4, 5.6)
    // ===================================================================================================================

    @Test
    public void aSessionCarriesEveryFieldOfTheSpec() throws Exception {
        SessionSpec spec = fullSpec(NO_DECISION, NEVER_ANSWERS);
        assertEveryField(sessionOptions(spec, IGNORE), spec);
    }

    @Test
    public void aResumeSuppliesEveryOptionAgainAndAsksToContinue() throws Exception {
        SessionSpec spec = fullSpec(NO_DECISION, NEVER_ANSWERS);
        SessionOptions o = resumeOptions("s-1", spec, IGNORE, true);
        assertEveryField(o, spec);
        assertThat(o.continuePendingWork).as("continuePendingWork (section 5.6)").isTrue();
        SessionOptions no = resumeOptions("s-1", spec, IGNORE, false);
        assertEveryField(no, spec);
        assertThat(no.continuePendingWork).isNotEqualTo(Boolean.TRUE);
    }

    @Test
    public void emptyListsOfTheSpecAreLeftUnset() throws Exception {
        SessionSpec spec = bareSpec(NO_DECISION, NEVER_ANSWERS);
        for (SessionOptions o : List.of(sessionOptions(spec, IGNORE), resumeOptions("s-1", spec, IGNORE, true))) {
            for (List<String> l : java.util.Arrays.asList(o.pluginDirs, o.skillDirs, o.agentDirs, o.instructionDirs,
                    o.hookDirs, o.excludedTools, o.disabledMcpServers)) {
                assertThat(l == null || l.isEmpty()).as("an empty list is not set").isTrue();
            }
            assertThat(o.agent).isEqualTo("aisdlc:planner");
            assertThat(o.model).isEqualTo("model-tier-2");
        }
    }

    private static void assertEveryField(SessionOptions o, SessionSpec spec) {
        assertThat(o.workingDirectory).isEqualTo(spec.workingDirectory().toString());
        assertThat(o.agent).as("the qualified agent name (laptop checks 3b, 4b)").isEqualTo(spec.agent());
        assertThat(o.model).as("the tier model (D-058)").isEqualTo(spec.model());
        assertThat(o.pluginDirs).isEqualTo(strings(spec.pluginDirs()));
        assertThat(o.skillDirs).isEqualTo(strings(spec.skillDirs()));
        assertThat(o.agentDirs).isEqualTo(strings(spec.agentDirs()));
        assertThat(o.instructionDirs).isEqualTo(strings(spec.instructionDirs()));
        assertThat(o.hookDirs).isEqualTo(strings(spec.hookDirs()));
        assertThat(o.excludedTools).as("guards.webTools (O-68)").isEqualTo(spec.excludedTools());
        assertThat(o.disabledMcpServers).as("ui.disabledMcpServers (O-68)").isEqualTo(spec.disabledMcpServers());
        assertThat(o.clientName).isEqualTo(spec.clientName());
        assertThat(o.sessionTelemetry).as("session telemetry is always off (section 5.3)").isEqualTo(Boolean.FALSE);
        assertThat(o.streaming).as("streaming on (O-88)").isEqualTo(Boolean.TRUE);
        assertThat(o.includeSubAgentStreamingEvents).as("subagent events on").isEqualTo(Boolean.TRUE);
        assertThat(o.preToolUseHook).as("the guards as a callback (section 7.1)").isTrue();
        assertThat(o.permissionHandler).as("the permission handler (section 7.2)").isTrue();
        assertThat(o.eventHandler).as("the event listener (section 5.5)").isTrue();
        assertThat(o.userInputHandler).as("no user-input handler (O-67)").isFalse();
        assertThat(o.elicitationHandler).as("no elicitation handler (O-67)").isFalse();
        assertThat(o.exitPlanModeHandler).as("no exit-plan handler (O-67)").isFalse();
        assertThat(o.autoModeSwitchHandler).as("no auto-mode handler (O-67)").isFalse();
        assertThat(o.permissionMode).as("no permission mode (section 5.4)").isFalse();
        assertThat(o.customAgents).as("no custom agents (section 5.4)").isFalse();
        assertThat(o.mcpServers).as("no MCP servers added (section 5.4)").isFalse();
    }

    private static List<String> strings(List<Path> paths) {
        List<String> out = new ArrayList<>();
        paths.forEach(p -> out.add(p.toString()));
        return out;
    }

    // ===================================================================================================================
    // The tool gate (section 7.1, O-60)
    // ===================================================================================================================

    private static final ToolCall PUSH = new ToolCall("s-1", null, "powershell",
            Json.parse("{\"command\":\"git push origin main\"}"), "C:\\work\\order-service");

    @Test
    public void theGateSeesTheCall() throws Exception {
        AtomicReference<ToolCall> seen = new AtomicReference<>();
        preToolUse(fullSpec(call -> {
            seen.set(call);
            return ToolDecision.noDecision();
        }, NEVER_ANSWERS), PUSH);
        assertThat(seen.get()).as("the gate was called").isNotNull();
        assertThat(seen.get().sessionId()).isEqualTo(PUSH.sessionId());
        assertThat(seen.get().toolName()).isEqualTo(PUSH.toolName());
        assertThat(seen.get().toolArgs()).isEqualTo(PUSH.toolArgs());
        assertThat(seen.get().cwd()).isEqualTo(PUSH.cwd());
    }

    @Test
    public void aDenyIsADenyWithItsReason() throws Exception {
        HookOutput out = preToolUse(fullSpec(call -> ToolDecision.deny("git push is the developer's"), NEVER_ANSWERS),
                PUSH);
        assertThat(out).isNotNull();
        assertThat(out.decision()).isEqualToIgnoringCase("deny");
        assertThat(out.reason()).contains("git push is the developer's");
    }

    @Test
    public void noDecisionIsNoOutputNeverAllow() throws Exception {
        HookOutput out = preToolUse(fullSpec(NO_DECISION, NEVER_ANSWERS), PUSH);
        assertThat(out).as("no decision gives no output, so the permission handler still asks (O-60)").isNull();
    }

    @Test
    public void aGateThatFailsDenies() throws Exception {
        HookOutput threw = preToolUse(fullSpec(call -> {
            throw new IllegalStateException("broken rules");
        }, NEVER_ANSWERS), PUSH);
        assertThat(threw).isNotNull();
        assertThat(threw.decision()).isEqualToIgnoringCase("deny");
        assertThat(threw.reason()).contains("the aisdlc guard failed");
        HookOutput none = preToolUse(fullSpec(call -> null, NEVER_ANSWERS), PUSH);
        assertThat(none).isNotNull();
        assertThat(none.decision()).isEqualToIgnoringCase("deny");
    }

    // ===================================================================================================================
    // The permission handler (section 7.2)
    // ===================================================================================================================

    /** A gate that keeps each request and hands out a stage the test completes. */
    private static final class HeldGate implements PermissionGate {
        final List<PermissionAsk> asks = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<CompletableFuture<PermissionReply>> stages = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public CompletableFuture<PermissionReply> ask(PermissionAsk ask) {
            asks.add(ask);
            CompletableFuture<PermissionReply> f = new CompletableFuture<>();
            stages.add(f);
            return f;
        }
    }

    @Test
    public void theHandlerReturnsAtOnceAndWaitsForTheDevelopersClick() throws Exception {
        HeldGate gate = new HeldGate();
        CompletableFuture<PermissionResult> result = permission(fullSpec(NO_DECISION, gate), "s-1", "shell", "call-7",
                Map.of("fullCommandText", "aisdlc test", "intention", "Run the tests"));
        assertThat(result).as("nothing is approved before the click (section 1: no blocking, no auto-approval)")
                .isNotDone();
        await(() -> !gate.stages.isEmpty());
        gate.stages.get(0).complete(PermissionReply.allowOnce());
        assertThat(result.get(10, TimeUnit.SECONDS).kind()).isEqualTo(PermissionResult.Kind.APPROVED_ONCE);
    }

    @Test
    public void eachReplyMapsToItsSdkResult() throws Exception {
        Map<PermissionReply, PermissionResult.Kind> cases = new LinkedHashMap<>();
        cases.put(PermissionReply.allowOnce(), PermissionResult.Kind.APPROVED_ONCE);
        cases.put(PermissionReply.reject("use the button"), PermissionResult.Kind.REJECTED);
        cases.put(PermissionReply.userNotAvailable(), PermissionResult.Kind.USER_NOT_AVAILABLE);
        for (Map.Entry<PermissionReply, PermissionResult.Kind> c : cases.entrySet()) {
            PermissionGate gate = ask -> CompletableFuture.completedFuture(c.getKey());
            PermissionResult r = permission(fullSpec(NO_DECISION, gate), "s-1", "write", "call-8",
                    Map.of("fileName", "C:\\work\\order-service\\docs\\plan.md")).get(10, TimeUnit.SECONDS);
            assertThat(r.kind()).as(c.getKey().toString()).isEqualTo(c.getValue());
            if (c.getKey().kind() == PermissionReply.Kind.REJECT) {
                assertThat(r.feedback()).isEqualTo("use the button");
            }
        }
    }

    @Test
    public void aGateThatFailsRejects() throws Exception {
        List<PermissionGate> failing = List.of(
                ask -> {
                    throw new IllegalStateException("broken broker");
                },
                ask -> null,
                ask -> CompletableFuture.failedFuture(new IllegalStateException("broken broker")),
                ask -> CompletableFuture.completedFuture(null));
        for (PermissionGate gate : failing) {
            PermissionResult r = permission(fullSpec(NO_DECISION, gate), "s-1", "shell", "call-9",
                    Map.of("fullCommandText", "aisdlc test")).get(10, TimeUnit.SECONDS);
            assertThat(r.kind()).as("a failing permission check rejects (fails closed)")
                    .isEqualTo(PermissionResult.Kind.REJECTED);
        }
    }

    @Test
    public void theRequestIsReadTolerantly() throws Exception {
        HeldGate gate = new HeldGate();
        permission(fullSpec(NO_DECISION, gate), "s-1", "shell", "call-1",
                Map.of("fullCommandText", "aisdlc questions add --from q.json", "intention", "Raise the questions"));
        permission(fullSpec(NO_DECISION, gate), "s-1", "shell", "call-2", Map.of("commandText", "git status"));
        permission(fullSpec(NO_DECISION, gate), "s-1", "write", "call-3",
                Map.of("fileName", "C:\\work\\order-service\\docs\\aisdlc\\f\\questions.md"));
        permission(fullSpec(NO_DECISION, gate), "s-1", "read", "call-4", Map.of("path", "C:\\work\\order-service\\pom.xml"));
        permission(fullSpec(NO_DECISION, gate), "s-1", "url", "call-5", Map.of("url", "http://127.0.0.1:9/"));
        await(() -> gate.asks.size() == 5);
        List<PermissionAsk> a = gate.asks;
        for (PermissionAsk ask : a) {
            assertThat(ask.sessionId()).isEqualTo("s-1");
            assertThat(ask.requestId()).isNotBlank();
        }
        assertThat(a).extracting(PermissionAsk::toolCallId).containsExactly("call-1", "call-2", "call-3", "call-4",
                "call-5");
        assertThat(a).extracting(PermissionAsk::kind).containsExactly("shell", "shell", "write", "read", "url");
        assertThat(a.get(0).command()).isEqualTo("aisdlc questions add --from q.json");
        assertThat(a.get(0).intention()).isEqualTo("Raise the questions");
        assertThat(a.get(1).command()).isEqualTo("git status");
        assertThat(a.get(2).path()).isEqualTo("C:\\work\\order-service\\docs\\aisdlc\\f\\questions.md");
        assertThat(a.get(3).path()).isEqualTo("C:\\work\\order-service\\pom.xml");
        assertThat(a.get(4).url()).isEqualTo("http://127.0.0.1:9/");
        gate.stages.forEach(f -> f.complete(PermissionReply.userNotAvailable()));
    }

    // ===================================================================================================================
    // Events (section 5.5)
    // ===================================================================================================================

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
            assertThat(out.path("id").asText()).as(type + " id").isEqualTo(in.get("id").asText());
            assertThat(textOrNull(out.get("parentId"))).as(type + " parentId").isEqualTo(textOrNull(in.get("parentId")));
            assertThat(OffsetDateTime.parse(out.path("timestamp").asText()).toInstant()).as(type + " timestamp")
                    .isEqualTo(OffsetDateTime.parse(in.get("timestamp").asText()).toInstant());
            assertThat(out.get("data")).as(type + " data").isNotNull();
            for (String field : KEPT.get(type)) {
                JsonNode want = in.path("data").get(field);
                JsonNode got = out.path("data").get(field);
                assertThat(got).as(type + " data." + field).isNotNull();
                if (want.isNumber()) {
                    assertThat(got.isNumber()).as(type + " data." + field + " is a number").isTrue();
                    assertThat(got.decimalValue()).as(type + " data." + field)
                            .isEqualByComparingTo(want.decimalValue());
                } else {
                    assertThat(got).as(type + " data." + field).isEqualTo(want);
                }
            }
            checked++;
        }
        assertThat(checked).isGreaterThanOrEqualTo(EVENT_FIXTURES.size() - eventTypesNotInSdk().size());
    }

    @Test
    public void messageDeltasAreDropped() throws Exception {
        assertThat(convertEvent(DELTA_FIXTURE)).as("assistant.message_delta is dropped (O-88)").isNull();
    }

    private static String textOrNull(JsonNode n) {
        return n == null || n.isNull() ? null : n.asText();
    }

    // ===================================================================================================================
    // Source scans (section 1)
    // ===================================================================================================================

    /** The two SDKs' packages. */
    private static final List<String> SDK_PACKAGES = List.of("com.github" + ".copilot", "com.microsoft" + ".copilot");

    @Test
    public void onlyTheAdapterFileUsesTheSdk() throws IOException {
        Pattern own = Pattern.compile(Pattern.quote(sdkPackage()) + "\\.[A-Za-z*]");
        List<String> users = new ArrayList<>();
        for (Path f : javaFiles(moduleDir().resolve("src/main/java"))) {
            if (own.matcher(code(f)).find()) {
                users.add(f.getFileName().toString());
            }
        }
        assertThat(users).as("only " + adapterSourceFile() + " uses " + sdkPackage() + " (section 1)")
                .containsExactly(adapterSourceFile());
    }

    @Test
    public void theOtherSdkIsNotUsed() throws IOException {
        for (String other : SDK_PACKAGES) {
            if (other.equals(sdkPackage())) {
                continue;
            }
            Pattern p = Pattern.compile(Pattern.quote(other) + "\\.[A-Za-z*]");
            for (Path f : javaFiles(moduleDir().resolve("src"))) {
                assertThat(p.matcher(code(f)).find()).as(f + " uses " + other).isFalse();
            }
        }
    }

    @Test
    public void approveAllIsNeverUsed() throws IOException {
        Pattern p = Pattern.compile("\\b" + "APPROVE" + "_ALL\\b");
        for (Path f : javaFiles(moduleDir().resolve("src"))) {
            assertThat(p.matcher(code(f)).find()).as(f + " uses the SDK's approve-all handler (section 1)").isFalse();
        }
    }

    /** Every {@code .java} file under the folder; none when it does not exist. */
    protected static List<Path> javaFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
    }

    /** The file's text without comments, so prose may name what code must not use. */
    protected static String code(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        text = text.replaceAll("(?s)/\\*.*?\\*/", " ");
        return text.replaceAll("(?m)//.*$", "");
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                fail("waited 10 s in vain");
            }
            Thread.sleep(10);
        }
    }
}
