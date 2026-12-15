package aisdlc.copilot.current;

import aisdlc.copilot.AgentSession;
import aisdlc.copilot.ContinuedTurn;
import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.CopilotEngineProvider;
import aisdlc.copilot.EngineConnection;
import aisdlc.copilot.EngineEvents;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.EngineStatus;
import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionGate;
import aisdlc.copilot.PermissionReply;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolCall;
import aisdlc.copilot.ToolDecision;
import aisdlc.copilot.ToolGate;
import aisdlc.copilot.TurnResult;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.microsoft.copilot.ConnectionState;
import com.microsoft.copilot.CopilotClient;
import com.microsoft.copilot.CopilotSession;
import com.microsoft.copilot.generated.SessionEvent;
import com.microsoft.copilot.generated.rpc.Model;
import com.microsoft.copilot.rpc.AgentInfo;
import com.microsoft.copilot.rpc.CopilotClientMode;
import com.microsoft.copilot.rpc.CopilotClientOptions;
import com.microsoft.copilot.rpc.CreateSessionInstructionOptions;
import com.microsoft.copilot.rpc.CreateSessionOptions;
import com.microsoft.copilot.rpc.GetAuthStatusResponse;
import com.microsoft.copilot.rpc.GetStatusResponse;
import com.microsoft.copilot.rpc.MessageOptions;
import com.microsoft.copilot.rpc.PermissionHandler;
import com.microsoft.copilot.rpc.PermissionRequest;
import com.microsoft.copilot.rpc.PermissionRequestResult;
import com.microsoft.copilot.rpc.PreMcpToolCallHandler;
import com.microsoft.copilot.rpc.PreToolUseHandler;
import com.microsoft.copilot.rpc.PreToolUseHookOutput;
import com.microsoft.copilot.rpc.ResumeSessionOptions;
import com.microsoft.copilot.rpc.RuntimeConnection;
import com.microsoft.copilot.rpc.SessionAgentOptions;
import com.microsoft.copilot.rpc.SessionEventOptions;
import com.microsoft.copilot.rpc.SessionGitHubOptions;
import com.microsoft.copilot.rpc.SessionHookOptions;
import com.microsoft.copilot.rpc.SessionHooks;
import com.microsoft.copilot.rpc.SessionInstructionOptions;
import com.microsoft.copilot.rpc.SessionMcpOptions;
import com.microsoft.copilot.rpc.SessionPermissionOptions;
import com.microsoft.copilot.rpc.SessionPluginOptions;
import com.microsoft.copilot.rpc.SessionSkillOptions;
import com.microsoft.copilot.rpc.SessionToolOptions;
import com.microsoft.copilot.rpc.SpawnedStdioRuntimeConnection;
import java.io.FileNotFoundException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The engine on {@code com.microsoft:copilot-sdk} 2.0.12 (slice 1c, section 5.7, O-57; WP39). It is the fallback for the
 * {@code mirror} route and for a CLI that reports protocol 4. Only this file uses {@code com.microsoft.copilot.*}
 * (section 1); the provider next to it names this class only.
 *
 * <p><b>Connections</b> ({@link #toClientOptions}), always with {@code CopilotClientMode.CODING_AGENT}:
 * <ul>
 *   <li>{@code cli}: {@code RuntimeConnection.forSpawnedStdio(<cli path>)}. The SDK runs the CLI as
 *       {@code copilot --server --no-auto-update --stdio}; the adapter adds no argument. The child's environment is the
 *       connection's whole map (the SDK clears the child's environment and puts the map, read with {@code javap}).</li>
 *   <li>{@code mirror}, {@code in-process}: {@code forInProcess()}; {@code spawned}: {@code forSpawnedStdio()} with no
 *       path. The engine JAR is found by the SDK's {@code NativeRuntimeLoader}, which asks its own class loader for
 *       {@code native/<classifier>/runtime.node} (in-process) or {@code native/<classifier>/copilot-runtime.exe}
 *       (spawned). Under {@code PropertiesLauncher}, jars on {@code -Dloader.path} join that class loader, so the
 *       adapter needs no code for it.</li>
 * </ul>
 *
 * <p><b>Threads.</b> Every callback the SDK gets returns at once (section 1): the hook handlers return completed futures,
 * the permission handler returns a future the developer's click completes, and the event consumer only converts, hands
 * the event on and completes the turn. {@link #start}, {@link #open}, {@link #resume} and {@link AgentSession#send} block
 * the caller's thread, never an SDK thread.
 */
public final class CurrentSdkEngine implements CopilotEngine {

    private static final System.Logger LOG = System.getLogger(CurrentSdkEngine.class.getName());

    /** The SDK's own mapper settings: Java time module, unknown properties ignored, dates as ISO text. */
    static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .addModule(new Jdk8Module())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
            .build();

    private static final Duration START_TIMEOUT = Duration.ofSeconds(90);
    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(60);
    /** How long a turn may take to end after the engine was asked to abort it. */
    static final Duration ABORT_WAIT = Duration.ofSeconds(10);
    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(500);
    private static final String CLOSED_MESSAGE = "the Copilot engine was closed";
    private static final String STOPPED_MESSAGE =
            "the Copilot engine stopped; start the run again (Retry) or run `aisdlc doctor --probe`";
    private static final String GUARD_FAILED = "the aisdlc guard failed: ";
    private static final String PERMISSION_FAILED = "the aisdlc permission check failed; the request was refused";

    /** Per-token events: dropped like {@code assistant.message_delta} (O-88). */
    private static final Set<String> DROPPED = Set.of(EngineEvents.ASSISTANT_MESSAGE_DELTA,
            "assistant.streaming_delta", "assistant.reasoning_delta", "assistant.tool_call_delta");

    private static final Pattern PROTOCOL_MISMATCH =
            Pattern.compile("supports versions (\\d+)-(\\d+), but server reports version (\\d+)");

    private final EngineConnection connection;
    /** Held through a whole start, so two starts never run beside each other; never taken by anything else. */
    private final Object startLock = new Object();
    /** Guards the fields below for a moment only: a start of up to 90 seconds must not hold up {@link #close()}. */
    private final Object lock = new Object();
    private final Set<SdkSession> sessions = ConcurrentHashMap.newKeySet();
    private volatile CopilotClient client;
    private CopilotClient starting;
    /** What a start in progress waits for; cancelled by {@link #close()}, so the start ends at once. */
    private CompletableFuture<?> startWait;
    private EngineStatus status;
    private volatile boolean closed;

    CurrentSdkEngine(EngineConnection connection) {
        this.connection = Objects.requireNonNull(connection, "connection");
    }

    // ===================================================================================================================
    // Life cycle
    // ===================================================================================================================

    @Override
    public EngineStatus start() {
        synchronized (startLock) {
            CopilotClient old;
            synchronized (lock) {
                if (closed) {
                    throw closedException(null);
                }
                if (client != null && client.getState() == ConnectionState.CONNECTED && status != null) {
                    return status;
                }
                old = client;
                client = null;
                status = null;
            }
            if (old != null) {
                stopQuietly(old);
            }
            CopilotClient c = new CopilotClient(toClientOptions(connection));
            synchronized (lock) {
                if (!closed) {
                    starting = c; // so close() can stop a CLI that is still starting
                }
            }
            EngineStatus s;
            try {
                requireOpen();
                CompletableFuture<Void> started = c.start();
                synchronized (lock) {
                    requireOpen();
                    startWait = started;
                }
                get(started, START_TIMEOUT);
                GetStatusResponse st = get(c.getStatus(), CALL_TIMEOUT);
                GetAuthStatusResponse auth = get(c.getAuthStatus(), CALL_TIMEOUT);
                if (auth == null || !auth.isAuthenticated()) {
                    throw new EngineException(EngineException.Kind.NOT_SIGNED_IN,
                            "the Copilot CLI is not signed in; run `copilot login` once in a terminal");
                }
                s = new EngineStatus(CopilotEngineProvider.CURRENT, st == null ? null : st.getVersion(),
                        st == null ? 0 : st.getProtocolVersion(), true, auth.getAuthType());
                synchronized (lock) {
                    requireOpen();
                    client = c;
                    status = s;
                }
                return s;
            } catch (Throwable t) {
                stopQuietly(c);
                throw closed ? closedException(t) : t instanceof EngineException e ? e : startFailure(t, connection);
            } finally {
                synchronized (lock) {
                    starting = null;
                    startWait = null;
                }
            }
        }
    }

    private void requireOpen() {
        if (closed) {
            throw closedException(null);
        }
    }

    private static EngineException closedException(Throwable cause) {
        return new EngineException(EngineException.Kind.STOPPED, CLOSED_MESSAGE, cause);
    }

    @Override
    public EngineStatus status() {
        synchronized (lock) {
            requireStarted();
            return status;
        }
    }

    @Override
    public List<String> models() {
        CopilotClient c = requireStarted();
        try {
            List<String> ids = new ArrayList<>();
            for (Model m : get(c.listModels(), CALL_TIMEOUT)) {
                ids.add(m.id());
            }
            return List.copyOf(ids);
        } catch (EngineException e) {
            throw e;
        } catch (Throwable t) {
            throw callFailure("could not list the models", t);
        }
    }

    @Override
    public AgentSession open(SessionSpec spec, EngineListener listener) {
        Objects.requireNonNull(spec, "spec");
        CopilotClient c = requireStarted();
        Sink sink = new Sink(listener);
        CopilotSession s;
        try {
            s = get(c.createSession(toCreateOptions(spec, sink)), CALL_TIMEOUT);
        } catch (Throwable t) {
            throw sessionFailure("could not open the session", spec, t);
        }
        return adopt(s, sink, spec);
    }

    @Override
    public AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener,
                               boolean continuePendingWork) {
        Objects.requireNonNull(spec, "spec");
        if (sessionId == null || sessionId.isBlank()) {
            throw new EngineException(EngineException.Kind.START_FAILED, "there is no session ID to resume");
        }
        CopilotClient c = requireStarted();
        Sink sink = new Sink(listener);
        if (continuePendingWork) {
            sink.continuePendingWork(ContinuedTurn.GRACE); // M9: before the resume, which may start the continued turn
        }
        CopilotSession s;
        try {
            s = get(c.resumeSession(sessionId, toResumeOptions(spec, sink, continuePendingWork)), CALL_TIMEOUT);
        } catch (Throwable t) {
            throw sessionFailure("could not resume session " + sessionId, spec, t);
        }
        return adopt(s, sink, spec);
    }

    @Override
    public void close() {
        CopilotClient c;
        CopilotClient half;
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            c = client;
            half = starting;
            if (startWait != null) {
                startWait.cancel(true);
            }
            client = null;
            status = null;
        }
        if (half != null) {
            stopQuietly(half);
        }
        for (SdkSession s : List.copyOf(sessions)) {
            s.engineStopped();
        }
        sessions.clear();
        if (c != null) {
            stopQuietly(c);
        }
    }

    /** True while the SDK's connection to the engine is up (the CLI child has not exited). */
    boolean connected() {
        CopilotClient c = client; // no lock: a start in progress must not hold up a waiting send
        try {
            return !closed && c != null && c.getState() == ConnectionState.CONNECTED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private CopilotClient requireStarted() {
        synchronized (lock) {
            if (closed || client == null) {
                throw new EngineException(EngineException.Kind.STOPPED,
                        closed ? CLOSED_MESSAGE : "the Copilot engine is not started");
            }
            if (client.getState() != ConnectionState.CONNECTED) {
                throw new EngineException(EngineException.Kind.STOPPED, STOPPED_MESSAGE);
            }
            return client;
        }
    }

    private SdkSession adopt(CopilotSession s, Sink sink, SessionSpec spec) {
        SdkSession session = new SdkSession(this, s, sink);
        try {
            String id = s.getSessionId();
            if (id == null || id.isBlank()) {
                throw new EngineException(EngineException.Kind.START_FAILED,
                        "the engine gave the session no ID");
            }
            verifyAgent(s, spec.agent());
            sink.bind(id);
        } catch (RuntimeException e) {
            session.close();
            throw e;
        }
        sessions.add(session);
        return session;
    }

    /** The selected agent must be the one asked for: an engine that does not know it may fall back to its default. */
    private static void verifyAgent(CopilotSession s, String wanted) {
        verifyAgent(wanted, () -> get(s.getCurrentAgent(), CALL_TIMEOUT));
    }

    /** What the engine reports as its selected agent; it may fail. */
    @FunctionalInterface
    interface CurrentAgent {
        AgentInfo read() throws Exception;
    }

    /**
     * {@code AGENT_NOT_FOUND} unless the engine names the agent asked for. An engine that cannot say which agent it
     * selected is refused too (m14): the session must not run with an agent nobody checked.
     */
    static void verifyAgent(String wanted, CurrentAgent read) {
        AgentInfo current;
        try {
            current = read.read();
        } catch (Throwable t) {
            throw new EngineException(EngineException.Kind.AGENT_NOT_FOUND, "the engine could not say which agent it"
                    + " selected (" + brief(t) + "), so " + wanted + " is not known to be loaded. Check the plugin"
                    + " folders in install.json and run `aisdlc doctor --probe`", t);
        }
        if (current == null || !sameAgent(wanted, current)) {
            throw new EngineException(EngineException.Kind.AGENT_NOT_FOUND, "the agent " + wanted
                    + " is not loaded (the engine selected "
                    + (current == null ? "none" : qualified(current)) + "). Check the plugin folders in install.json"
                    + " and run `aisdlc doctor --probe`");
        }
    }

    /**
     * When the engine names the agent's plugin (or gives a qualified name), the qualified names are compared, without
     * case: {@code aisdlc:griller} is not a {@code griller} from another source (m14). Only an engine that names no
     * plugin is matched on the plain name.
     */
    static boolean sameAgent(String wanted, AgentInfo info) {
        String name = info.getName();
        if (wanted == null || name == null || name.isBlank()) {
            return false;
        }
        String plugin = info.getPluginId();
        boolean named = plugin != null && !plugin.isBlank() || name.contains(":");
        if (named && wanted.contains(":")) {
            return wanted.equalsIgnoreCase(qualified(info));
        }
        return tail(wanted).equalsIgnoreCase(tail(name));
    }

    private static String tail(String agent) {
        int i = agent.lastIndexOf(':');
        return i < 0 ? agent : agent.substring(i + 1);
    }

    /** The qualified name ({@code aisdlc:griller}) when the engine names a plugin, else the name. */
    static String qualified(AgentInfo info) {
        String name = info.getName() == null ? "" : info.getName();
        String plugin = info.getPluginId();
        if (name.contains(":") || plugin == null || plugin.isBlank()) {
            return name;
        }
        return plugin + ":" + name;
    }

    // ===================================================================================================================
    // Options (section 5.3, 5.4, 5.6): what the tests read back through the SDK's getters
    // ===================================================================================================================

    /** The client options for the connection; {@code mirror} needs this (current) SDK. */
    static CopilotClientOptions toClientOptions(EngineConnection c) {
        RuntimeConnection runtime;
        if (c.isMirror()) {
            if (EngineConnection.MODE_IN_PROCESS.equals(c.mode())) {
                runtime = RuntimeConnection.forInProcess();
            } else {
                runtime = withEnvironment(RuntimeConnection.forSpawnedStdio(), c);
            }
        } else {
            runtime = withEnvironment(RuntimeConnection.forSpawnedStdio(c.cliPath().toString()), c);
        }
        // autoStart off: the engine starts only through start(), and a crash shows on screen (the SDK has no restart option)
        return new CopilotClientOptions().setMode(CopilotClientMode.CODING_AGENT).setRuntime(runtime).setAutoStart(false);
    }

    private static SpawnedStdioRuntimeConnection withEnvironment(SpawnedStdioRuntimeConnection s, EngineConnection c) {
        // an empty map would clear the child's environment: leave it unset then, so the child inherits ours
        if (!c.environment().isEmpty()) {
            s.setEnvironment(c.environment());
        }
        return s;
    }

    static CreateSessionOptions toCreateOptions(SessionSpec spec, Consumer<SessionEvent> onEvent) {
        CreateSessionOptions o = new CreateSessionOptions()
                .setWorkingDirectory(spec.workingDirectory().toString())
                .setAgents(agents(spec))
                .setGitHub(github())
                .setPermissions(permissions(spec))
                .setHooks(hooks(spec))
                .setEvents(events(onEvent));
        if (spec.model() != null && !spec.model().isBlank()) {
            o.setModel(spec.model());
        }
        if (spec.clientName() != null && !spec.clientName().isBlank()) {
            o.setClientName(spec.clientName());
        }
        if (!spec.pluginDirs().isEmpty()) {
            o.setPlugins(new SessionPluginOptions().setDirectories(strings(spec.pluginDirs())));
        }
        if (!spec.skillDirs().isEmpty()) {
            o.setSkills(new SessionSkillOptions().setDirectories(strings(spec.skillDirs())));
        }
        if (!spec.instructionDirs().isEmpty()) {
            o.setInstructions(new CreateSessionInstructionOptions().setDirectories(strings(spec.instructionDirs())));
        }
        if (!spec.excludedTools().isEmpty()) {
            o.setTools(new SessionToolOptions().setExcludedTools(spec.excludedTools()));
        }
        if (!spec.disabledMcpServers().isEmpty()) {
            o.setMcp(new SessionMcpOptions().setDisabledServers(spec.disabledMcpServers()));
        }
        return o;
    }

    static ResumeSessionOptions toResumeOptions(SessionSpec spec, Consumer<SessionEvent> onEvent,
                                                boolean continuePendingWork) {
        ResumeSessionOptions o = new ResumeSessionOptions()
                .setWorkingDirectory(spec.workingDirectory().toString())
                .setAgents(agents(spec))
                .setGitHub(github())
                .setPermissions(permissions(spec))
                .setHooks(hooks(spec))
                .setEvents(events(onEvent));
        if (continuePendingWork) {
            o.setContinuePendingWork(true);
        }
        if (spec.model() != null && !spec.model().isBlank()) {
            o.setModel(spec.model());
        }
        if (spec.clientName() != null && !spec.clientName().isBlank()) {
            o.setClientName(spec.clientName());
        }
        if (!spec.pluginDirs().isEmpty()) {
            o.setPlugins(new SessionPluginOptions().setDirectories(strings(spec.pluginDirs())));
        }
        if (!spec.skillDirs().isEmpty()) {
            o.setSkills(new SessionSkillOptions().setDirectories(strings(spec.skillDirs())));
        }
        if (!spec.instructionDirs().isEmpty()) {
            o.setInstructions(new SessionInstructionOptions().setDirectories(strings(spec.instructionDirs())));
        }
        if (!spec.excludedTools().isEmpty()) {
            o.setTools(new SessionToolOptions().setExcludedTools(spec.excludedTools()));
        }
        if (!spec.disabledMcpServers().isEmpty()) {
            o.setMcp(new SessionMcpOptions().setDisabledServers(spec.disabledMcpServers()));
        }
        return o;
    }

    private static SessionAgentOptions agents(SessionSpec spec) {
        SessionAgentOptions a = new SessionAgentOptions().setSelected(spec.agent());
        if (!spec.agentDirs().isEmpty()) {
            a.setDirectories(strings(spec.agentDirs()));
        }
        return a;
    }

    /** Session telemetry is always off: {@code SessionGitHubOptions.setTelemetryEnabled(false)} (section 5.3). */
    private static SessionGitHubOptions github() {
        return new SessionGitHubOptions().setTelemetryEnabled(false);
    }

    /** The permission handler only; never a permission mode, never the SDK's approve-all handler. */
    private static SessionPermissionOptions permissions(SessionSpec spec) {
        return new SessionPermissionOptions().setOnRequest(permissionHandler(spec.permissionGate()));
    }

    private static SessionHookOptions hooks(SessionSpec spec) {
        SessionHooks handlers = new SessionHooks()
                .setOnPreToolUse(preToolUse(spec.toolGate()))
                .setOnPreMcpToolCall(preMcpToolCall(spec.toolGate()));
        SessionHookOptions h = new SessionHookOptions().setHandlers(handlers);
        if (!spec.hookDirs().isEmpty()) {
            h.setDirectories(strings(spec.hookDirs()));
        }
        return h;
    }

    /** Streaming on (deltas are dropped by the sink), subagent events on, and our one event consumer. */
    private static SessionEventOptions events(Consumer<SessionEvent> onEvent) {
        return new SessionEventOptions().setStreaming(true).setIncludeSubAgentStreamingEvents(true).setOnEvent(onEvent);
    }

    private static List<String> strings(List<Path> paths) {
        List<String> out = new ArrayList<>(paths.size());
        for (Path p : paths) {
            out.add(p.toString());
        }
        return out;
    }

    // ===================================================================================================================
    // The tool gate and the permission handler (sections 7.1, 7.2)
    // ===================================================================================================================

    /**
     * The {@code preToolUse} hook. A deny is {@code PreToolUseHookOutput.deny(reason)}; no decision is a completed future
     * of null, never {@code allow()} (O-60); a gate that throws or returns null denies (fails closed).
     */
    static PreToolUseHandler preToolUse(ToolGate gate) {
        return (input, invocation) -> {
            String reason = null;
            try {
                String session = input.getSessionId() != null ? input.getSessionId()
                        : invocation == null ? null : invocation.getSessionId();
                ToolDecision d = gate.decide(new ToolCall(session, input.getAgentId(), input.getToolName(),
                        input.getToolArgs(), input.getCwd()));
                if (d == null) {
                    reason = GUARD_FAILED + "the gate gave no decision";
                } else if (d.denied()) {
                    reason = d.reason();
                }
            } catch (Throwable t) {
                reason = GUARD_FAILED + brief(t);
            }
            return CompletableFuture.completedFuture(reason == null ? null : PreToolUseHookOutput.deny(reason));
        };
    }

    /**
     * The 2.0.12 {@code preMcpToolCall} hook. B-5 (lead's call): an MCP tool call goes through the same {@link ToolGate}.
     * <b>This hook's output cannot deny</b>: {@code PreMcpToolCallHookOutput} only sets or removes the call's {@code _meta}.
     * So a gate that denies (or fails) completes the hook's future exceptionally, which asks the engine to fail the hook,
     * and the call is also covered twice elsewhere: the permission handler gets an {@code mcp} request for it (section 7.2,
     * guard rules first) and {@code github-mcp-server} and {@code githubiq} are disabled (O-68). The tool name is
     * {@code <server>-<tool>}, as the CLI's file hooks name an MCP tool.
     */
    static PreMcpToolCallHandler preMcpToolCall(ToolGate gate) {
        return (input, invocation) -> {
            String reason = null;
            try {
                String server = input.getServerName();
                String tool = input.getToolName();
                String name = server == null || server.isBlank() ? tool : server + "-" + tool;
                String session = input.getSessionId() != null ? input.getSessionId()
                        : invocation == null ? null : invocation.getSessionId();
                ToolDecision d = gate.decide(new ToolCall(session, input.getAgentId(), name, input.getArguments(),
                        input.getCwd()));
                if (d == null) {
                    reason = GUARD_FAILED + "the gate gave no decision";
                } else if (d.denied()) {
                    reason = d.reason();
                }
            } catch (Throwable t) {
                reason = GUARD_FAILED + brief(t);
            }
            if (reason == null) {
                return CompletableFuture.completedFuture(null);
            }
            return CompletableFuture.failedFuture(new IllegalStateException(reason));
        };
    }

    /**
     * The permission handler: returns at once, with a future the gate's stage completes. Allow once is
     * {@code approveOnce()}, a refusal {@code reject(feedback)}, nobody there {@code userNotAvailable()}. Never an
     * approval for the session, never a read-only or URL grant, never {@code noResult()}; a gate that throws or fails
     * rejects.
     */
    static PermissionHandler permissionHandler(PermissionGate gate) {
        return (request, invocation) -> {
            CompletableFuture<PermissionRequestResult> out = new CompletableFuture<>();
            try {
                String session = invocation == null ? null : invocation.getSessionId();
                String requestId = invocation == null ? null : invocation.getRequestId();
                PermissionAsk ask = PermissionAsk.of(requestId, session, request.getToolCallId(), request.getKind(),
                        raw(request));
                CompletionStage<PermissionReply> stage = gate.ask(ask);
                if (stage == null) {
                    out.complete(PermissionRequestResult.reject(PERMISSION_FAILED));
                } else {
                    stage.whenComplete((reply, error) -> out.complete(result(reply, error)));
                }
            } catch (Throwable t) {
                out.complete(PermissionRequestResult.reject(PERMISSION_FAILED));
            }
            return out;
        };
    }

    static PermissionRequestResult result(PermissionReply reply, Throwable error) {
        if (error != null || reply == null || reply.kind() == null) {
            return PermissionRequestResult.reject(PERMISSION_FAILED);
        }
        return switch (reply.kind()) {
            case ALLOW_ONCE -> PermissionRequestResult.approveOnce();
            case REJECT -> PermissionRequestResult.reject(reply.feedback());
            case USER_NOT_AVAILABLE -> PermissionRequestResult.userNotAvailable();
        };
    }

    /** The request as JSON: its extension data (command, file, URL, intention, ...), then the typed fields. */
    static ObjectNode raw(PermissionRequest r) {
        ObjectNode raw = MAPPER.createObjectNode();
        Map<String, Object> ext = r.getExtensionData();
        if (ext != null) {
            ext.forEach((k, v) -> raw.set(k, MAPPER.valueToTree(v)));
        }
        if (r.getKind() != null) {
            raw.put("kind", r.getKind());
        }
        if (r.getToolCallId() != null) {
            raw.put("toolCallId", r.getToolCallId());
        }
        if (r.getServerDisplayName() != null) {
            raw.put("serverDisplayName", r.getServerDisplayName());
        }
        if (r.getManagedApprovalRequired() != null) {
            raw.put("managedApprovalRequired", r.getManagedApprovalRequired());
        }
        if (r.getReadOnlyDirectories() != null) {
            raw.set("readOnlyDirectories", MAPPER.valueToTree(r.getReadOnlyDirectories()));
        }
        return raw;
    }

    // ===================================================================================================================
    // Events (section 5.5)
    // ===================================================================================================================

    /**
     * Turns SDK events into the session-log shape: {@code { type, id, timestamp, parentId, agentId?, data }}. One
     * instance per session.
     *
     * <ul>
     *   <li>Message deltas (and the other per-token deltas) are dropped: {@code null}.</li>
     *   <li><b>2.0.12 has no {@code tool.execution_partial_result}.</b> Its shell tool streams {@code tool.shell_output}
     *       ({@code toolCallId}, {@code stream}, {@code text}, {@code sequence}) and every tool may send
     *       {@code tool.execution_progress} ({@code toolCallId}, {@code progressMessage}). Both become
     *       {@code tool.execution_partial_result} with {@code partialOutput}, which 1a's {@code ActivityModel} shows as
     *       output lines.</li>
     *   <li><b>2.0.12's tool and usage events have no {@code parentToolCallId}</b>; the event itself has {@code agentId}
     *       (absent for the session's own agent). The adapter keeps {@code agentId} and, when the data has no
     *       {@code parentToolCallId}, sets it to the {@code agentId}. This assumes a subagent's {@code agentId} is the
     *       {@code toolCallId} of the {@code task} call that started it (an open point for the laptop run).</li>
     * </ul>
     */
    static final class EventShaper {

        JsonNode shape(SessionEvent e) {
            String type = e.getType();
            if (type == null || DROPPED.contains(type)) {
                return null;
            }
            JsonNode tree = MAPPER.valueToTree(e);
            JsonNode d = tree.get("data");
            ObjectNode data = d instanceof ObjectNode o ? o : MAPPER.createObjectNode();
            String outType = type;
            if ("tool.shell_output".equals(type)) {
                outType = EngineEvents.TOOL_PARTIAL_RESULT;
                data = partial(data, data.path("text").asText(null), "tool.shell_output");
            } else if ("tool.execution_progress".equals(type)) {
                outType = EngineEvents.TOOL_PARTIAL_RESULT;
                data = partial(data, data.path("progressMessage").asText(null), type);
            }
            String agentId = e.getAgentId();
            if (agentId != null && !agentId.isBlank() && !data.hasNonNull("parentToolCallId")) {
                data.put("parentToolCallId", agentId);
            }
            ObjectNode out = MAPPER.createObjectNode();
            out.put("type", outType);
            copy(tree, out, "id");
            copy(tree, out, "timestamp");
            copy(tree, out, "parentId");
            if (agentId != null && !agentId.isBlank()) {
                out.put("agentId", agentId);
            }
            out.set("data", data);
            return out;
        }

        private static ObjectNode partial(ObjectNode from, String text, String source) {
            ObjectNode data = MAPPER.createObjectNode();
            copy(from, data, "toolCallId");
            data.put("partialOutput", text == null ? "" : text);
            data.put("source", source);
            copy(from, data, "stream");
            copy(from, data, "sequence");
            return data;
        }

        private static void copy(JsonNode from, ObjectNode to, String field) {
            JsonNode v = from.get(field);
            if (v != null && !v.isNull()) {
                to.set(field, v);
            }
        }
    }

    /** One turn of a session: completed by the session's end-of-turn events. */
    static final class Turn {
        final CompletableFuture<TurnResult> done = new CompletableFuture<>();
    }

    /**
     * The SDK's one event consumer of a session. Runs on an SDK thread, so it never blocks and never throws: it shapes
     * the event, hands it to the listener, then completes the running turn if the event ends it. Events that come
     * before the session's ID is known (the ID comes with the {@code createSession} result) wait in order.
     */
    static final class Sink implements Consumer<SessionEvent> {
        private final EngineListener listener;
        private final EventShaper shaper = new EventShaper();
        private final List<JsonNode> early = new ArrayList<>();
        private String sessionId;
        private boolean closed;
        private volatile Turn turn;
        private volatile boolean abortRequested;
        private volatile long abortAskedAt;
        private volatile String lastMessage;
        private volatile ContinuedTurn continued;

        Sink(EngineListener listener) {
            this.listener = listener == null ? (id, event) -> { } : listener;
        }

        /**
         * The session is resumed with {@code continuePendingWork} (M9): the first {@code send} waits for the continued
         * turn ({@link ContinuedTurn}), and that turn's end never ends the prompt's turn.
         */
        void continuePendingWork(Duration grace) {
            continued = new ContinuedTurn(grace);
        }

        ContinuedTurn continued() {
            return continued;
        }

        boolean abortRequested() {
            return abortRequested;
        }

        /** True when the engine was asked to abort and gave no end of the turn within {@code wait}. */
        boolean abortOverdue(Duration wait) {
            return abortRequested && System.nanoTime() - abortAskedAt >= wait.toNanos();
        }

        @Override
        public void accept(SessionEvent e) {
            try {
                JsonNode json = shaper.shape(e);
                if (json == null) {
                    return;
                }
                deliver(json);
                track(json);
            } catch (Throwable t) {
                LOG.log(System.Logger.Level.DEBUG, "an event could not be handled: " + brief(t));
            }
        }

        synchronized void bind(String id) {
            sessionId = id;
            for (JsonNode e : early) {
                hand(e);
            }
            early.clear();
        }

        synchronized void close() {
            closed = true;
            early.clear();
        }

        private synchronized void deliver(JsonNode json) {
            if (closed) {
                return;
            }
            if (sessionId == null) {
                early.add(json);
            } else {
                hand(json);
            }
        }

        private void hand(JsonNode json) {
            try {
                listener.event(sessionId, json);
            } catch (Throwable t) {
                LOG.log(System.Logger.Level.DEBUG, "a listener threw: " + brief(t));
            }
        }

        private void track(JsonNode json) {
            String type = EngineEvents.type(json);
            if (EngineEvents.ASSISTANT_MESSAGE.equals(type) && !json.path("data").hasNonNull("parentToolCallId")) {
                String content = json.path("data").path("content").asText(null);
                if (content != null && !content.isBlank()) {
                    lastMessage = content;
                }
            }
            ContinuedTurn c = continued;
            if (c != null && c.event(type)) {
                return; // M9: the end of the continued turn, not of the prompt's
            }
            Turn t = turn;
            if (t == null || !EngineEvents.endsTurn(type)) {
                return;
            }
            String last = lastMessage;
            switch (type) {
                case EngineEvents.SESSION_IDLE -> t.done.complete(abortRequested ? TurnResult.aborted(last)
                        : TurnResult.idle(last));
                case EngineEvents.SESSION_ERROR -> t.done.complete(TurnResult.error(
                        json.path("data").path("message").asText("the session reported an error"), last));
                case EngineEvents.ABORT -> t.done.complete(TurnResult.aborted(last));
                default -> t.done.complete(TurnResult.engineStopped("the Copilot session shut down", last));
            }
        }

        Turn begin() {
            Turn t = new Turn();
            abortRequested = false;
            lastMessage = null;
            turn = t;
            return t;
        }

        void markAbortRequested() {
            if (!abortRequested) {
                abortAskedAt = System.nanoTime();
                abortRequested = true;
            }
        }

        /**
         * Waits for the turn's end: its own event, the deadline, an engine that is gone, or an abort the engine did not
         * answer within {@code abortWait}.
         */
        TurnResult await(Turn t, long deadline, Duration timeout, BooleanSupplier connected, Runnable requestAbort,
                         Duration abortWait, long pollNanos) {
            while (true) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    requestAbort.run();
                    return TurnResult.timeout(timeout, lastMessage);
                }
                try {
                    return t.done.get(Math.min(left, pollNanos), TimeUnit.NANOSECONDS);
                } catch (TimeoutException e) {
                    if (!connected.getAsBoolean()) {
                        return TurnResult.engineStopped(STOPPED_MESSAGE, lastMessage);
                    }
                    if (abortOverdue(abortWait)) {
                        return TurnResult.aborted(lastMessage);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    requestAbort.run();
                    return TurnResult.aborted(lastMessage);
                } catch (ExecutionException e) {
                    return TurnResult.error(brief(e), lastMessage);
                }
            }
        }

        void end(Turn t) {
            if (turn == t) {
                turn = null;
            }
        }

        boolean running() {
            return turn != null;
        }
    }

    // ===================================================================================================================
    // The session
    // ===================================================================================================================

    private static final class SdkSession implements AgentSession {
        private final CurrentSdkEngine engine;
        private final CopilotSession sdk;
        private final Sink sink;
        private volatile boolean closed;

        SdkSession(CurrentSdkEngine engine, CopilotSession sdk, Sink sink) {
            this.engine = engine;
            this.sdk = sdk;
            this.sink = sink;
        }

        @Override
        public String id() {
            return sdk.getSessionId();
        }

        @Override
        public TurnResult send(String prompt, Duration timeout) {
            Objects.requireNonNull(prompt, "prompt");
            Objects.requireNonNull(timeout, "timeout");
            Turn t;
            synchronized (this) {
                if (closed) {
                    throw new IllegalStateException("the session was closed");
                }
                if (sink.running()) {
                    throw new IllegalStateException("a turn is already running in this session");
                }
                t = sink.begin();
            }
            try {
                if (!engine.connected()) {
                    return TurnResult.engineStopped(STOPPED_MESSAGE, null);
                }
                long deadline = System.nanoTime() + Math.max(0, timeout.toNanos());
                TurnResult early = awaitContinued(t, deadline, timeout);
                if (early != null) {
                    return early;
                }
                try {
                    get(sdk.send(new MessageOptions().setPrompt(prompt)), CALL_TIMEOUT);
                } catch (Throwable e) {
                    if (!engine.connected()) {
                        return TurnResult.engineStopped(STOPPED_MESSAGE, sink.lastMessage);
                    }
                    return TurnResult.error("could not send the prompt: " + brief(e), sink.lastMessage);
                }
                return sink.await(t, deadline, timeout, engine::connected, this::requestAbort, ABORT_WAIT, POLL_NANOS);
            } finally {
                sink.end(t);
            }
        }

        /**
         * After a resume with pending work (M9): waits for the continued turn to end before the prompt goes, under the
         * turn's own timeout, abort and engine checks. Null when the prompt may go; else how the turn ended.
         */
        private TurnResult awaitContinued(Turn t, long deadline, Duration timeout) {
            ContinuedTurn c = sink.continued();
            if (c == null) {
                return null;
            }
            while (c.waiting()) {
                if (t.done.isDone()) {
                    return t.done.join(); // closed, or the engine stopped
                }
                if (!engine.connected()) {
                    return TurnResult.engineStopped(STOPPED_MESSAGE, sink.lastMessage);
                }
                if (sink.abortRequested() && !c.workSeen() || sink.abortOverdue(ABORT_WAIT)) {
                    c.cancel();
                    return TurnResult.aborted(sink.lastMessage);
                }
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    requestAbort();
                    return TurnResult.timeout(timeout, sink.lastMessage);
                }
                c.awaitEnd(Math.min(left, POLL_NANOS));
            }
            if (t.done.isDone()) {
                return t.done.join();
            }
            if (sink.abortRequested()) {
                return TurnResult.aborted(sink.lastMessage); // the developer stopped the continued turn: no prompt
            }
            if (EngineEvents.SESSION_SHUTDOWN.equals(c.endedBy())) {
                return TurnResult.engineStopped("the Copilot session shut down", sink.lastMessage);
            }
            return null;
        }

        @Override
        public void abort() {
            if (sink.running()) {
                requestAbort();
            }
        }

        private void requestAbort() {
            sink.markAbortRequested();
            try {
                sdk.abort().whenComplete((v, e) -> {
                    if (e != null) {
                        LOG.log(System.Logger.Level.DEBUG, "abort failed: " + brief(e));
                    }
                });
            } catch (Throwable t) {
                LOG.log(System.Logger.Level.DEBUG, "abort failed: " + brief(t));
            }
        }

        @Override
        public List<String> agents() {
            try {
                List<String> out = new ArrayList<>();
                for (AgentInfo a : get(sdk.listAgents(), CALL_TIMEOUT)) {
                    out.add(qualified(a));
                }
                return List.copyOf(out);
            } catch (EngineException e) {
                throw e;
            } catch (Throwable t) {
                throw callFailure("could not list the session's agents", t);
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            Turn t = sink.turn;
            if (t != null) {
                requestAbort();
                t.done.complete(TurnResult.aborted(sink.lastMessage));
            }
            engine.sessions.remove(this);
            sink.close();
            try {
                sdk.close();
            } catch (Throwable e) {
                LOG.log(System.Logger.Level.DEBUG, "closing the session failed: " + brief(e));
            }
        }

        /** The engine stopped: a waiting {@code send} returns {@code ENGINE_STOPPED}; no more events. */
        void engineStopped() {
            closed = true;
            Turn t = sink.turn;
            if (t != null) {
                t.done.complete(TurnResult.engineStopped(STOPPED_MESSAGE, sink.lastMessage));
            }
            sink.close();
        }
    }

    // ===================================================================================================================
    // Errors
    // ===================================================================================================================

    /** What the SDK throws from {@code start()}, as the developer can act on it (sections 5.3, 5.2). */
    static EngineException startFailure(Throwable t, EngineConnection connection) {
        String text = chain(t);
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("protocol version mismatch")) {
            Matcher m = PROTOCOL_MISMATCH.matcher(text);
            String fix = " Run `aisdlc doctor --probe`.";
            if (m.find()) {
                return new EngineException(EngineException.Kind.PROTOCOL, "this UI uses the current SDK, which accepts "
                        + (m.group(1).equals(m.group(2)) ? "protocol " + m.group(1)
                        : "protocols " + m.group(1) + " to " + m.group(2))
                        + "; the CLI reports " + m.group(3) + "." + fix, t);
            }
            return new EngineException(EngineException.Kind.PROTOCOL, "this UI uses the current SDK, which accepts "
                    + "protocol 4; the CLI did not report a protocol." + fix, t);
        }
        if (connection.isMirror() && (hasCause(t, FileNotFoundException.class) || lower.contains("native/")
                || lower.contains("runtime.node") || lower.contains("copilot-runtime"))) {
            return new EngineException(EngineException.Kind.NOT_FOUND, "the Copilot engine JAR is not on the class path ("
                    + firstLine(text) + "). With ui.runtime.source: mirror, `aisdlc setup` or `aisdlc update` fetches"
                    + " com.microsoft:copilot-sdk-runtime into <user home>\\runtime, and aisdlc-ui.cmd passes"
                    + " -Dloader.path=<user home>\\runtime. Or set ui.runtime.source to cli.", t);
        }
        if (!connection.isMirror() && (lower.contains("createprocess error=2") || lower.contains("cannot run program")
                || lower.contains("no such file") || lower.contains("cannot find the file")
                || hasCause(t, java.nio.file.NoSuchFileException.class))) {
            return new EngineException(EngineException.Kind.NOT_FOUND, "the Copilot CLI could not be started at "
                    + connection.cliPath() + ": install the Copilot CLI or set ui.runtime.cliPath", t);
        }
        return new EngineException(EngineException.Kind.START_FAILED,
                "the Copilot engine could not be started: " + brief(t), t);
    }

    private static EngineException sessionFailure(String what, SessionSpec spec, Throwable t) {
        if (t instanceof EngineException e) {
            return e;
        }
        String text = chain(t);
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("agent") && (lower.contains("not found") || lower.contains("unknown")
                || lower.contains("no such") || lower.contains("not loaded"))) {
            return new EngineException(EngineException.Kind.AGENT_NOT_FOUND, "the agent " + spec.agent()
                    + " is not loaded (" + firstLine(text) + "). Check the plugin folders in install.json and run"
                    + " `aisdlc doctor --probe`", t);
        }
        return new EngineException(EngineException.Kind.START_FAILED, what + ": " + brief(t), t);
    }

    private static EngineException callFailure(String what, Throwable t) {
        return new EngineException(EngineException.Kind.START_FAILED, what + ": " + brief(t), t);
    }

    // ===================================================================================================================
    // Small helpers
    // ===================================================================================================================

    /** Waits for an SDK future on the caller's thread (never an SDK thread), unwrapping the wrappers. */
    private static <T> T get(CompletableFuture<T> f, Duration timeout) throws Exception {
        try {
            return f.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            Throwable c = e.getCause() == null ? e : e.getCause();
            if (c instanceof Exception ex) {
                throw ex;
            }
            throw e;
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new TimeoutException("no answer from the Copilot engine within " + timeout.toSeconds() + " s");
        }
    }

    private static void stopQuietly(CopilotClient c) {
        try {
            get(c.stop(), STOP_GRACE);
        } catch (Throwable t) {
            try {
                get(c.forceStop(), Duration.ofSeconds(5));
            } catch (Throwable ignored) {
                LOG.log(System.Logger.Level.DEBUG, "force stop failed: " + brief(ignored));
            }
        }
    }

    /** The exception and its causes as text, for matching. */
    static String chain(Throwable t) {
        StringBuilder sb = new StringBuilder();
        Throwable x = t;
        for (int i = 0; x != null && i < 8; i++) {
            if (!(x instanceof ExecutionException || x instanceof CompletionException) || x.getMessage() == null) {
                if (sb.length() > 0) {
                    sb.append(" | ");
                }
                sb.append(x.getClass().getSimpleName());
                if (x.getMessage() != null) {
                    sb.append(": ").append(x.getMessage());
                }
            }
            x = x.getCause() == x ? null : x.getCause();
        }
        return sb.toString();
    }

    private static boolean hasCause(Throwable t, Class<? extends Throwable> type) {
        Throwable x = t;
        for (int i = 0; x != null && i < 8; i++) {
            if (type.isInstance(x)) {
                return true;
            }
            x = x.getCause() == x ? null : x.getCause();
        }
        return false;
    }

    /** One short line about a failure: the first cause with a message. Never the environment or a token. */
    static String brief(Throwable t) {
        Throwable x = t;
        for (int i = 0; x != null && i < 8; i++) {
            if (!(x instanceof ExecutionException || x instanceof CompletionException) && x.getMessage() != null
                    && !x.getMessage().isBlank()) {
                return firstLine(x.getClass().getSimpleName() + ": " + x.getMessage());
            }
            x = x.getCause() == x ? null : x.getCause();
        }
        return t == null ? "unknown error" : t.getClass().getSimpleName();
    }

    private static String firstLine(String s) {
        String line = s.strip().split("\\R", 2)[0];
        return line.length() > 300 ? line.substring(0, 300) + "..." : line;
    }
}
