package aisdlc.copilot.legacy;

import aisdlc.copilot.AgentSession;
import aisdlc.copilot.ChildEnvironment;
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
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.github.copilot.ConnectionState;
import com.github.copilot.CopilotClient;
import com.github.copilot.CopilotSession;
import com.github.copilot.generated.SessionEvent;
import com.github.copilot.rpc.AgentInfo;
import com.github.copilot.rpc.CopilotClientMode;
import com.github.copilot.rpc.CopilotClientOptions;
import com.github.copilot.rpc.GetAuthStatusResponse;
import com.github.copilot.rpc.GetStatusResponse;
import com.github.copilot.rpc.HookInvocation;
import com.github.copilot.rpc.ModelInfo;
import com.github.copilot.rpc.PermissionHandler;
import com.github.copilot.rpc.PermissionInvocation;
import com.github.copilot.rpc.PermissionRequest;
import com.github.copilot.rpc.PermissionRequestResult;
import com.github.copilot.rpc.PreMcpToolCallHandler;
import com.github.copilot.rpc.PreMcpToolCallHookInput;
import com.github.copilot.rpc.PreToolUseHandler;
import com.github.copilot.rpc.PreToolUseHookInput;
import com.github.copilot.rpc.PreToolUseHookOutput;
import com.github.copilot.rpc.ResumeSessionConfig;
import com.github.copilot.rpc.RuntimeConnection;
import com.github.copilot.rpc.SessionConfig;
import com.github.copilot.rpc.SessionHooks;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Copilot engine on {@code com.github:copilot-sdk-java} 1.0.34 (slice 1c, sections 5.3 to 5.7; D-057). It drives the
 * installed Copilot CLI over stdio: {@code RuntimeConnection.forStdio(<cli path>)} with
 * {@link CopilotClientMode#COPILOT_CLI}. This is the only file of the module that uses the SDK (section 1).
 *
 * <p><b>What it sets</b> (sections 5.3, 5.4):
 * <ul>
 *   <li>The client: the CLI path; the child's whole environment ({@link ChildEnvironment}: a full copy plus
 *       {@code COPILOT_TELEMETRY_DISABLED=true} and {@code COPILOT_AUTO_UPDATE=false}, because 1.0.34's
 *       {@code setEnvironment} replaces the environment); {@code autoRestart} and {@code autoStart} off, so a crashed CLI
 *       shows on screen and is started again only by {@link #start()}. No CLI argument (the SDK adds
 *       {@code --server --no-auto-update --log-level info --stdio} itself), no OpenTelemetry export, no Copilot home, no
 *       token.</li>
 *   <li>Each session, created or resumed: every field of the {@link SessionSpec}; telemetry off; streaming on (message
 *       deltas dropped, O-88); subagent events on; the guards as the {@code preToolUse} hook and, for MCP tools, as the
 *       {@code preMcpToolCall} hook (B-5); the permission handler; the event listener. Nothing else: no user-input,
 *       elicitation, exit-plan or auto-mode handler (O-67), no permission mode, no custom agents, no MCP servers.</li>
 *   <li>After {@code open} and {@code resume}: the engine's current agent must be the one asked for, else
 *       {@code AGENT_NOT_FOUND}, as in WP39's adapter (B-6).</li>
 * </ul>
 *
 * <p><b>Mapping methods.</b> {@link #toClientOptions}, {@link #toSessionConfig}, {@link #toResumeConfig},
 * {@link #toEventJson}, {@link #preToolUse}, {@link #preMcpToolCall}, {@link #permissionHandler} and the error mappings
 * are package-private and static, so the module's tests build the SDK's option objects and convert fixture events
 * offline (section 13.2).
 *
 * <p><b>Threads.</b> The hooks, the permission handler and the event listener run on the SDK's threads and return at
 * once (section 1): the permission handler returns an incomplete future that the developer's click completes.
 */
public final class LegacySdkEngine implements CopilotEngine {

    /** The {@code ui.sdk} value this adapter answers to. */
    public static final String SDK = CopilotEngineProvider.LEGACY;

    /** How long the CLI may take to start and answer the protocol check. */
    static final Duration START_TIMEOUT = Duration.ofSeconds(60);
    /** How long one request to a started CLI may take (sign-in, status, models, agents). */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(30);
    /** How long creating or resuming a session may take. */
    static final Duration OPEN_TIMEOUT = Duration.ofSeconds(60);
    /** How long a turn may take to end after the engine was asked to abort it. */
    static final Duration ABORT_WAIT = Duration.ofSeconds(10);
    /** How long {@link #close()} waits for a forced stop, after {@link #STOP_GRACE}. */
    static final Duration FORCE_STOP_WAIT = Duration.ofSeconds(5);
    /** How often a waiting turn checks that the CLI is still there. */
    static final Duration POLL = Duration.ofMillis(250);

    /** The start of a deny reason when the tool gate fails (laptop check 7a). */
    static final String GUARD_FAILED = "the aisdlc guard failed: ";
    /** The feedback of a request refused because the permission gate failed. */
    static final String PERMISSION_FAILED = "the aisdlc permission check failed, so the request was refused";

    static final String NOT_STARTED = "the Copilot engine is not started; it starts at the first agent step or "
            + "status page";
    static final String CLOSED = "the Copilot engine was closed";
    static final String EXITED = "the Copilot CLI stopped; press Retry to start it again";
    static final String NOT_SIGNED_IN = "the Copilot CLI is not signed in: run `copilot login` once in a terminal, "
            + "then try again.";

    /** Set up like the SDK's own mapper (its {@code JsonRpcClient} is not public): section 5.5. */
    private static final ObjectMapper MAPPER = mapper();

    private static final Pattern PROTOCOL_RANGE = Pattern.compile("versions\\s+(\\d+)\\s*-\\s*(\\d+)");
    private static final Pattern PROTOCOL_REPORTED = Pattern.compile("reports version\\s+(\\d+)");
    private static final int MESSAGE_CAP = 300;

    private final EngineConnection connection;
    private final Path cliWorkingDirectory;
    private final Object startLock = new Object();
    private final Object lock = new Object();
    private final Set<LegacySession> sessions = ConcurrentHashMap.newKeySet();
    private CopilotClient client;
    private CopilotClient starting;
    private EngineStatus status;
    private int generation;
    private boolean closed;

    /** The engine for the installed CLI; the CLI child runs in the UI process's working folder. Starts nothing. */
    public LegacySdkEngine(EngineConnection connection) {
        this(connection, null);
    }

    /**
     * The engine for the installed CLI. Starts nothing.
     *
     * @param connection          a {@code cli} connection; a {@code mirror} one is refused (O-58)
     * @param cliWorkingDirectory the CLI child's working folder, or null for the UI process's own. The {@code sdk}
     *                            test gives a temp folder, so the CLI never runs inside the project
     * @throws EngineException {@code MIRROR_NEEDS_CURRENT} for a {@code mirror} connection
     */
    public LegacySdkEngine(EngineConnection connection, Path cliWorkingDirectory) {
        Objects.requireNonNull(connection, "connection");
        if (connection.isMirror()) {
            throw mirrorNeedsCurrent();
        }
        this.connection = connection;
        this.cliWorkingDirectory = cliWorkingDirectory;
    }

    // =================================================================================================================
    // CopilotEngine
    // =================================================================================================================

    @Override
    public EngineStatus start() {
        synchronized (startLock) {
            CopilotClient old;
            synchronized (lock) {
                if (closed) {
                    throw stopped(CLOSED);
                }
                if (client != null && alive(client)) {
                    return status;
                }
                old = client;
                client = null;
                status = null;
            }
            if (old != null) {
                dispose(old);
            }
            CopilotClient c;
            try {
                c = new CopilotClient(toClientOptions(connection, cliWorkingDirectory));
            } catch (EngineException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new EngineException(EngineException.Kind.START_FAILED, "the Copilot CLI client could not be set up: "
                        + firstLine(e) + ". Run `aisdlc doctor --probe`.", e);
            }
            boolean closedMeanwhile;
            synchronized (lock) {
                closedMeanwhile = closed;
                if (!closedMeanwhile) {
                    starting = c; // so close() can stop a CLI that is still starting
                }
            }
            if (closedMeanwhile) {
                dispose(c);
                throw stopped(CLOSED);
            }
            EngineStatus s;
            try {
                await(c.start(), START_TIMEOUT);
                GetAuthStatusResponse auth = await(c.getAuthStatus(), CALL_TIMEOUT);
                if (auth == null || !auth.isAuthenticated()) {
                    throw new EngineException(EngineException.Kind.NOT_SIGNED_IN, NOT_SIGNED_IN);
                }
                GetStatusResponse st = await(c.getStatus(), CALL_TIMEOUT);
                s = new EngineStatus(SDK, st == null ? null : st.getVersion(), st == null ? 0 : st.getProtocolVersion(),
                        true, auth.getAuthType());
            } catch (EngineException e) {
                dispose(c);
                throw closedOr(e);
            } catch (RuntimeException e) {
                dispose(c);
                throw closedOr(startFailure(e, connection.cliPath(), START_TIMEOUT));
            } finally {
                synchronized (lock) {
                    if (starting == c) {
                        starting = null;
                    }
                }
            }
            synchronized (lock) {
                if (!closed) {
                    client = c;
                    status = s;
                    generation++;
                    return s;
                }
            }
            dispose(c);
            throw stopped(CLOSED);
        }
    }

    @Override
    public EngineStatus status() {
        synchronized (lock) {
            running();
            return status;
        }
    }

    @Override
    public List<String> models() {
        Running r = running();
        List<ModelInfo> list;
        try {
            list = await(r.client.listModels(), CALL_TIMEOUT);
        } catch (RuntimeException e) {
            throw callFailure(e, r.generation, "the Copilot CLI did not list its models");
        }
        List<String> ids = new ArrayList<>();
        if (list != null) {
            for (ModelInfo m : list) {
                if (m != null && m.getId() != null && !m.getId().isBlank()) {
                    ids.add(m.getId());
                }
            }
        }
        return List.copyOf(ids);
    }

    @Override
    public AgentSession open(SessionSpec spec, EngineListener listener) {
        Objects.requireNonNull(spec, "spec");
        Running r = running();
        LegacySession s = newSession(null, listener, r.generation);
        CopilotSession sdk;
        try {
            sdk = await(r.client.createSession(toSessionConfig(spec, s::onEvent)), OPEN_TIMEOUT);
        } catch (RuntimeException e) {
            throw sessionFailure(e, spec.agent(), null, goneReason(r.generation));
        }
        return register(s, sdk, r.generation, spec.agent(), selectsAfterOpen(spec));
    }

    @Override
    public AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener,
                               boolean continuePendingWork) {
        Objects.requireNonNull(spec, "spec");
        Running r = running();
        if (sessionId == null || sessionId.isBlank()) {
            throw new EngineException(EngineException.Kind.START_FAILED, "no session to resume: the session ID is empty");
        }
        LegacySession s = newSession(sessionId, listener, r.generation);
        if (continuePendingWork) {
            s.continuePendingWork(ContinuedTurn.GRACE); // M9: before the resume, which may start the continued turn
        }
        CopilotSession sdk;
        try {
            sdk = await(r.client.resumeSession(sessionId, toResumeConfig(spec, s::onEvent, continuePendingWork)),
                    OPEN_TIMEOUT);
        } catch (RuntimeException e) {
            throw sessionFailure(e, spec.agent(), sessionId, goneReason(r.generation));
        }
        return register(s, sdk, r.generation, spec.agent(), selectsAfterOpen(spec));
    }

    @Override
    public void close() {
        CopilotClient c;
        CopilotClient half;
        synchronized (lock) {
            closed = true;
            c = client;
            half = starting;
            client = null;
            status = null;
        }
        if (half != null) {
            dispose(half); // the waiting start() then fails at once and reports STOPPED
        }
        for (LegacySession s : List.copyOf(sessions)) {
            try {
                s.engineGone(CLOSED);
            } catch (RuntimeException e) {
                // close never throws
            }
        }
        sessions.clear();
        if (c != null) {
            dispose(c);
        }
    }

    // =================================================================================================================
    // Life cycle helpers
    // =================================================================================================================

    private record Running(CopilotClient client, int generation) {
    }

    private Running running() {
        synchronized (lock) {
            if (closed) {
                throw stopped(CLOSED);
            }
            if (client == null) {
                throw stopped(NOT_STARTED);
            }
            if (!alive(client)) {
                throw stopped(EXITED);
            }
            return new Running(client, generation);
        }
    }

    /** Why the sessions of start number {@code gen} can no longer run, or null while they can. */
    String goneReason(int gen) {
        synchronized (lock) {
            if (closed) {
                return CLOSED;
            }
            if (client == null || generation != gen || !alive(client)) {
                return EXITED;
            }
            return null;
        }
    }

    private LegacySession newSession(String id, EngineListener listener, int gen) {
        return new LegacySession(id, listener, () -> goneReason(gen), ABORT_WAIT, POLL, sessions::remove);
    }

    /**
     * Makes the opened or resumed SDK session the caller's, once the engine has selected the agent asked for (as WP39's
     * adapter does, B-6): an engine that does not know the agent must not fall back to its default.
     */
    private AgentSession register(LegacySession s, CopilotSession sdk, int gen, String agent, boolean select) {
        s.attach(remote(sdk), sdk.getSessionId());
        EngineException wrongAgent;
        if (select) {
            // B-18: the CLI resolves a session's agent before it loads the session's plugin folders, so an agent from
            // those folders is selected now, once the session has loaded them (laptop probe, CLI 1.0.96)
            AgentInfo chosen;
            try {
                chosen = await(sdk.selectAgent(agent), CALL_TIMEOUT);
            } catch (RuntimeException e) {
                s.close();
                throw new EngineException(EngineException.Kind.AGENT_NOT_FOUND, "the agent `" + agent + "` could not be "
                        + "selected (" + firstLine(e) + "); run `aisdlc setup` or check `agents.<stage>` and the plugin "
                        + "folders in install.json.", e);
            }
            wrongAgent = agentCheck(agent, chosen);
        } else {
            wrongAgent = currentAgentCheck(agent, () -> await(sdk.getCurrentAgent(), CALL_TIMEOUT));
        }
        if (wrongAgent != null) {
            s.close();
            throw wrongAgent;
        }
        sessions.add(s);
        String gone = goneReason(gen);
        if (gone != null) {
            s.engineGone(gone);
        }
        return s;
    }

    private static boolean alive(CopilotClient c) {
        try {
            return c.getState() == ConnectionState.CONNECTED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Stops the CLI: a clean stop within {@link #STOP_GRACE}, else a forced one. Never throws. */
    private static void dispose(CopilotClient c) {
        boolean stopped = false;
        try {
            c.stop().get(STOP_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            stopped = true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            // forced below
        }
        if (!stopped) {
            try {
                c.forceStop().get(FORCE_STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException | RuntimeException e) {
                // nothing more to do
            }
        }
        // close() releases the client's threads; it may wait on a stop again, so it runs aside
        Thread closer = new Thread(() -> {
            try {
                c.close();
            } catch (RuntimeException e) {
                // nothing more to do
            }
        }, "aisdlc-copilot-legacy-close");
        closer.setDaemon(true);
        closer.start();
    }

    /** {@code STOPPED} when the engine was closed meanwhile, else the failure itself. */
    private EngineException closedOr(EngineException e) {
        synchronized (lock) {
            return closed ? new EngineException(EngineException.Kind.STOPPED, CLOSED, e) : e;
        }
    }

    private static EngineException stopped(String why) {
        return new EngineException(EngineException.Kind.STOPPED, why);
    }

    static EngineException mirrorNeedsCurrent() {
        return new EngineException(EngineException.Kind.MIRROR_NEEDS_CURRENT,
                "ui.runtime.source: mirror needs ui.sdk: current, but ui.sdk is 'legacy'. There is no engine JAR for "
                        + "the legacy SDK. Set ui.sdk: current, or ui.runtime.source: cli to use the installed Copilot "
                        + "CLI; then run `aisdlc doctor --probe`.");
    }

    // =================================================================================================================
    // Client options (section 5.3)
    // =================================================================================================================

    /** {@link #toClientOptions(EngineConnection, Path)} with the UI process's working folder for the CLI child. */
    static CopilotClientOptions toClientOptions(EngineConnection connection) {
        return toClientOptions(connection, null);
    }

    /**
     * The client options for a {@code cli} connection (section 5.3).
     *
     * @throws EngineException {@code MIRROR_NEEDS_CURRENT} for a {@code mirror} connection (O-58)
     */
    static CopilotClientOptions toClientOptions(EngineConnection connection, Path cliWorkingDirectory) {
        Objects.requireNonNull(connection, "connection");
        if (connection.isMirror()) {
            throw mirrorNeedsCurrent();
        }
        CopilotClientOptions o = new CopilotClientOptions();
        o.setConnection(RuntimeConnection.forStdio(connection.cliPath().toString()));
        o.setMode(CopilotClientMode.COPILOT_CLI);
        o.setEnvironment(childEnvironment(connection));
        o.setAutoRestart(false);
        o.setAutoStart(false);
        if (cliWorkingDirectory != null) {
            o.setCwd(cliWorkingDirectory.toString());
        }
        return o;
    }

    /**
     * The child's whole environment: the connection's, with the two variables made sure of. An empty one would leave
     * the child without {@code PATH}, the proxy variables and the user profile, so this process's environment is used
     * instead.
     */
    static Map<String, String> childEnvironment(EngineConnection connection) {
        Map<String, String> given = connection.environment();
        return new LinkedHashMap<>(given == null || given.isEmpty() ? ChildEnvironment.current()
                : ChildEnvironment.of(given));
    }

    // =================================================================================================================
    // Session options (sections 5.4, 5.6)
    // =================================================================================================================

    /**
     * True when the session's agent is selected after the session opens, not in its options: when the spec names
     * plugin folders (B-18). The CLI looks up an agent named in the options before it loads those folders, so
     * {@code aisdlc:griller} from a plugin folder is "not found" at creation; {@code selectAgent} after it works.
     */
    static boolean selectsAfterOpen(SessionSpec spec) {
        return !spec.pluginDirs().isEmpty();
    }

    /** The options of a new session: every field of the spec, and what is the same for every session (5.4). */
    static SessionConfig toSessionConfig(SessionSpec spec, Consumer<SessionEvent> onEvent) {
        Objects.requireNonNull(spec, "spec");
        SessionConfig c = new SessionConfig();
        c.setWorkingDirectory(spec.workingDirectory().toString());
        if (!selectsAfterOpen(spec)) {
            c.setAgent(spec.agent());
        }
        if (spec.model() != null && !spec.model().isBlank()) {
            c.setModel(spec.model());
        }
        if (!spec.pluginDirs().isEmpty()) {
            c.setPluginDirectories(strings(spec.pluginDirs()));
        }
        if (!spec.skillDirs().isEmpty()) {
            c.setSkillDirectories(strings(spec.skillDirs()));
        }
        if (!spec.agentDirs().isEmpty()) {
            c.setAgentDirectories(strings(spec.agentDirs()));
        }
        if (!spec.instructionDirs().isEmpty()) {
            c.setInstructionDirectories(strings(spec.instructionDirs()));
        }
        if (!spec.hookDirs().isEmpty()) {
            c.setHookDirectories(strings(spec.hookDirs()));
        }
        if (!spec.excludedTools().isEmpty()) {
            c.setExcludedTools(new ArrayList<>(spec.excludedTools()));
        }
        if (!spec.disabledMcpServers().isEmpty()) {
            c.setDisabledMcpServers(new ArrayList<>(spec.disabledMcpServers()));
        }
        if (spec.clientName() != null && !spec.clientName().isBlank()) {
            c.setClientName(spec.clientName());
        }
        c.setHooks(hooks(spec.toolGate()));
        c.setOnPermissionRequest(permissionHandler(spec.permissionGate()));
        c.setOnEvent(onEvent != null ? onEvent : e -> { });
        c.setEnableSessionTelemetry(false);
        c.setStreaming(true);
        c.setIncludeSubAgentStreamingEvents(true);
        return c;
    }

    /** {@link #toSessionConfig(SessionSpec, Consumer)} with the listener behind {@link #forward}. */
    static SessionConfig toSessionConfig(SessionSpec spec, EngineListener listener) {
        return toSessionConfig(spec, forward(listener));
    }

    /**
     * The options of a resume: every option of a new session again, as a cold resume needs (section 5.6), and
     * {@code continuePendingWork} when asked.
     */
    static ResumeSessionConfig toResumeConfig(SessionSpec spec, Consumer<SessionEvent> onEvent,
                                              boolean continuePendingWork) {
        Objects.requireNonNull(spec, "spec");
        ResumeSessionConfig c = new ResumeSessionConfig();
        c.setWorkingDirectory(spec.workingDirectory().toString());
        if (!selectsAfterOpen(spec)) {
            c.setAgent(spec.agent());
        }
        if (spec.model() != null && !spec.model().isBlank()) {
            c.setModel(spec.model());
        }
        if (!spec.pluginDirs().isEmpty()) {
            c.setPluginDirectories(strings(spec.pluginDirs()));
        }
        if (!spec.skillDirs().isEmpty()) {
            c.setSkillDirectories(strings(spec.skillDirs()));
        }
        if (!spec.agentDirs().isEmpty()) {
            c.setAgentDirectories(strings(spec.agentDirs()));
        }
        if (!spec.instructionDirs().isEmpty()) {
            c.setInstructionDirectories(strings(spec.instructionDirs()));
        }
        if (!spec.hookDirs().isEmpty()) {
            c.setHookDirectories(strings(spec.hookDirs()));
        }
        if (!spec.excludedTools().isEmpty()) {
            c.setExcludedTools(new ArrayList<>(spec.excludedTools()));
        }
        if (!spec.disabledMcpServers().isEmpty()) {
            c.setDisabledMcpServers(new ArrayList<>(spec.disabledMcpServers()));
        }
        if (spec.clientName() != null && !spec.clientName().isBlank()) {
            c.setClientName(spec.clientName());
        }
        c.setHooks(hooks(spec.toolGate()));
        c.setOnPermissionRequest(permissionHandler(spec.permissionGate()));
        c.setOnEvent(onEvent != null ? onEvent : e -> { });
        c.setEnableSessionTelemetry(false);
        c.setStreaming(true);
        c.setIncludeSubAgentStreamingEvents(true);
        if (continuePendingWork) {
            c.setContinuePendingWork(true);
        }
        return c;
    }

    /** {@link #toResumeConfig(SessionSpec, Consumer, boolean)} with the listener behind {@link #forward}. */
    static ResumeSessionConfig toResumeConfig(SessionSpec spec, EngineListener listener, boolean continuePendingWork) {
        return toResumeConfig(spec, forward(listener), continuePendingWork);
    }

    /** Turns each SDK event into the session-log JSON and gives it to the listener (no session ID). */
    static Consumer<SessionEvent> forward(EngineListener listener) {
        return event -> {
            JsonNode json = toEventJson(event);
            if (json != null && listener != null) {
                listener.event(null, json);
            }
        };
    }

    private static List<String> strings(List<Path> paths) {
        List<String> out = new ArrayList<>(paths.size());
        paths.forEach(p -> out.add(p.toString()));
        return out;
    }

    // =================================================================================================================
    // The guards as hooks (section 7.1, O-60, B-5)
    // =================================================================================================================

    static SessionHooks hooks(ToolGate gate) {
        return new SessionHooks().setOnPreToolUse(preToolUse(gate)).setOnPreMcpToolCall(preMcpToolCall(gate));
    }

    /**
     * The {@code preToolUse} hook: the gate decides on the call. {@code DENY} gives {@code deny(reason)};
     * {@code NO_DECISION} gives no output (a completed future of null), so the permission handler still asks; never
     * {@code allow()} (O-60). A gate that throws or returns null denies (fails closed).
     */
    static PreToolUseHandler preToolUse(ToolGate gate) {
        Objects.requireNonNull(gate, "gate");
        return (input, invocation) -> {
            ToolDecision d;
            try {
                d = gate.decide(toolCall(input, invocation));
            } catch (RuntimeException | Error e) {
                return CompletableFuture.completedFuture(PreToolUseHookOutput.deny(GUARD_FAILED + describe(e)));
            }
            if (d == null) {
                return CompletableFuture.completedFuture(PreToolUseHookOutput.deny(GUARD_FAILED + "it made no decision"));
            }
            if (d.denied()) {
                return CompletableFuture.completedFuture(PreToolUseHookOutput.deny(d.reason()));
            }
            return CompletableFuture.completedFuture(null);
        };
    }

    /**
     * The {@code preMcpToolCall} hook (B-5): the same gate decides on each MCP tool call, so none bypasses the guard.
     * 1.0.34's output for this hook can only change the call's {@code _meta}; it has no deny. So a denied call (or a gate
     * that fails) gets a failed future, which the SDK answers to the CLI as an error of the hook; {@code NO_DECISION}
     * gives no output and changes nothing. The same call also meets the {@code preToolUse} hook and the permission
     * handler's {@code mcp} request, where the guard runs too.
     */
    static PreMcpToolCallHandler preMcpToolCall(ToolGate gate) {
        Objects.requireNonNull(gate, "gate");
        return (input, invocation) -> {
            ToolDecision d;
            try {
                d = gate.decide(toolCall(input, invocation));
            } catch (RuntimeException | Error e) {
                return CompletableFuture.failedFuture(new McpCallDenied(GUARD_FAILED + describe(e)));
            }
            if (d == null) {
                return CompletableFuture.failedFuture(new McpCallDenied(GUARD_FAILED + "it made no decision"));
            }
            if (d.denied()) {
                return CompletableFuture.failedFuture(new McpCallDenied(d.reason()));
            }
            return CompletableFuture.completedFuture(null);
        };
    }

    /** Why the guard refused an MCP tool call; its message is the reason the CLI is given. */
    static final class McpCallDenied extends RuntimeException {
        private static final long serialVersionUID = 1L;

        McpCallDenied(String reason) {
            super(reason, null, false, false);
        }
    }

    static ToolCall toolCall(PreToolUseHookInput input, HookInvocation invocation) {
        if (input == null) {
            return new ToolCall(sessionOf(null, invocation), null, null, null, null);
        }
        return new ToolCall(sessionOf(input.getSessionId(), invocation), input.getAgentId(), input.getToolName(),
                input.getToolArgs(), input.getCwd());
    }

    /**
     * An MCP call as the gate sees it. The tool is named as the CLI names MCP tools, {@code <server>-<tool>} (laptop
     * check 16c: {@code github-mcp-server-*}), so the guard's web-tool prefixes match.
     */
    static ToolCall toolCall(PreMcpToolCallHookInput input, HookInvocation invocation) {
        if (input == null) {
            return new ToolCall(sessionOf(null, invocation), null, null, null, null);
        }
        return new ToolCall(sessionOf(input.getSessionId(), invocation), input.getAgentId(),
                mcpToolName(input.getServerName(), input.getToolName()), input.getArguments(), input.getCwd());
    }

    static String mcpToolName(String server, String tool) {
        if (server == null || server.isBlank()) {
            return tool;
        }
        if (tool == null || tool.isBlank()) {
            return server;
        }
        return tool.startsWith(server + "-") ? tool : server + "-" + tool;
    }

    private static String sessionOf(String given, HookInvocation invocation) {
        if (given != null && !given.isBlank()) {
            return given;
        }
        return invocation == null ? null : invocation.getSessionId();
    }

    // =================================================================================================================
    // The permission handler (section 7.2)
    // =================================================================================================================

    /**
     * The permission handler: each request goes to the gate as a {@link PermissionAsk}, and the handler returns at once
     * with a future the gate's reply completes (section 1). {@code ALLOW_ONCE} approves this one request,
     * {@code REJECT} rejects with the feedback, {@code USER_NOT_AVAILABLE} says nobody can answer. Never approval for
     * the session. A gate that throws, returns null or fails rejects.
     */
    static PermissionHandler permissionHandler(PermissionGate gate) {
        Objects.requireNonNull(gate, "gate");
        return (request, invocation) -> {
            CompletionStage<PermissionReply> stage;
            try {
                stage = gate.ask(toPermissionAsk(request, invocation));
            } catch (RuntimeException | Error e) {
                return CompletableFuture.completedFuture(PermissionRequestResult.reject(PERMISSION_FAILED));
            }
            if (stage == null) {
                return CompletableFuture.completedFuture(PermissionRequestResult.reject(PERMISSION_FAILED));
            }
            CompletableFuture<PermissionRequestResult> out = new CompletableFuture<>();
            try {
                stage.whenComplete((reply, error) -> out.complete(toPermissionResult(reply, error)));
            } catch (RuntimeException e) {
                out.complete(PermissionRequestResult.reject(PERMISSION_FAILED));
            }
            return out;
        };
    }

    static PermissionRequestResult toPermissionResult(PermissionReply reply, Throwable error) {
        if (error != null || reply == null || reply.kind() == null) {
            return PermissionRequestResult.reject(PERMISSION_FAILED);
        }
        return switch (reply.kind()) {
            case ALLOW_ONCE -> PermissionRequestResult.approveOnce();
            case REJECT -> PermissionRequestResult.reject(reply.feedback());
            case USER_NOT_AVAILABLE -> PermissionRequestResult.userNotAvailable();
        };
    }

    /**
     * Reads a request tolerantly (section 7.2, step 1): its kind and tool call ID, and the rest of its fields
     * ({@code getExtensionData()}) as {@code raw}. The request as the engine words it for the user
     * ({@code PermissionInvocation.getPromptRequest()}) goes in {@code raw.request}, where {@link PermissionAsk#of}
     * looks when a field is not in the request itself.
     */
    static PermissionAsk toPermissionAsk(PermissionRequest request, PermissionInvocation invocation) {
        ObjectNode raw = requestJson(request);
        String kind = request == null ? null : request.getKind();
        String toolCallId = request == null ? null : request.getToolCallId();
        PermissionRequest prompt = invocation == null ? null : invocation.getPromptRequest();
        if (prompt != null && prompt != request && !raw.has("request")) {
            raw.set("request", requestJson(prompt));
        }
        return PermissionAsk.of(null, invocation == null ? null : invocation.getSessionId(), toolCallId, kind, raw);
    }

    private static ObjectNode requestJson(PermissionRequest request) {
        ObjectNode raw = JsonNodeFactory.instance.objectNode();
        if (request == null) {
            return raw;
        }
        Map<String, Object> extension = request.getExtensionData();
        if (extension != null) {
            extension.forEach((name, value) -> {
                if (name != null) {
                    try {
                        raw.set(name, MAPPER.valueToTree(value));
                    } catch (IllegalArgumentException e) {
                        raw.put(name, String.valueOf(value));
                    }
                }
            });
        }
        if (request.getKind() != null) {
            raw.put("kind", request.getKind());
        }
        if (request.getToolCallId() != null) {
            raw.put("toolCallId", request.getToolCallId());
        }
        if (request.getServerDisplayName() != null && !raw.has("serverDisplayName")) {
            raw.put("serverDisplayName", request.getServerDisplayName());
        }
        return raw;
    }

    // =================================================================================================================
    // Events (section 5.5)
    // =================================================================================================================

    /**
     * One SDK event as session-log JSON: {@code { "type", "id", "timestamp", "parentId", "data": { ... } }}, with
     * {@code data} in the field names of the log (the generated classes and {@code events.jsonl} share one schema).
     * Null for an event that is not passed on ({@code assistant.message_delta}, O-88).
     */
    static JsonNode toEventJson(SessionEvent event) {
        if (event == null) {
            return null;
        }
        String type = event.getType();
        if (type == null || type.isBlank() || EngineEvents.dropped(type)) {
            return null;
        }
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        out.put("type", type);
        if (event.getId() != null) {
            out.put("id", event.getId().toString());
        } else {
            out.putNull("id");
        }
        if (event.getTimestamp() != null) {
            out.put("timestamp", event.getTimestamp().toString());
        } else {
            out.putNull("timestamp");
        }
        if (event.getParentId() != null) {
            out.put("parentId", event.getParentId().toString());
        } else {
            out.putNull("parentId");
        }
        JsonNode data = null;
        try {
            JsonNode whole = MAPPER.valueToTree(event);
            data = whole == null ? null : whole.get("data");
        } catch (IllegalArgumentException e) {
            data = null;
        }
        out.set("data", data != null && data.isObject() ? data : JsonNodeFactory.instance.objectNode());
        return out;
    }

    /** One event in the CLI's wire form, read with a mapper set up like the SDK's (for tests and fixtures). */
    static SessionEvent parseEvent(String wireJson) {
        try {
            return MAPPER.readValue(wireJson, SessionEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("not an event of the Copilot CLI: " + e.getOriginalMessage(), e);
        }
    }

    private static ObjectMapper mapper() {
        ObjectMapper m = new ObjectMapper();
        m.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE)
                .build());
        m.registerModule(new JavaTimeModule());
        m.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        m.configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
        m.setDefaultPropertyInclusion(JsonInclude.Value.construct(JsonInclude.Include.NON_NULL,
                JsonInclude.Include.ALWAYS));
        return m;
    }

    // =================================================================================================================
    // Errors
    // =================================================================================================================

    /**
     * What a failed start means (section 5.3): the SDK's protocol refusal becomes {@code PROTOCOL}; a CLI that cannot
     * be run becomes {@code NOT_FOUND}; anything else {@code START_FAILED}. Each message names the fix.
     */
    static EngineException startFailure(Throwable e, Path cli, Duration timeout) {
        String all = messages(e);
        if (all.toLowerCase(Locale.ROOT).contains("protocol version mismatch")) {
            Matcher range = PROTOCOL_RANGE.matcher(all);
            String low = "?";
            String high = "?";
            if (range.find()) {
                low = range.group(1);
                high = range.group(2);
            }
            Matcher reported = PROTOCOL_REPORTED.matcher(all);
            String n = reported.find() ? reported.group(1) : "no protocol version";
            return new EngineException(EngineException.Kind.PROTOCOL, "this UI uses the legacy SDK "
                    + "(com.github:copilot-sdk-java), which accepts protocols " + low + " to " + high + "; the CLI "
                    + "reports " + n + ". Run `aisdlc doctor --probe`.", e);
        }
        if (has(e, TimeoutException.class)) {
            return new EngineException(EngineException.Kind.START_FAILED, "the Copilot CLI did not answer within "
                    + timeout.toSeconds() + " seconds. Run `aisdlc doctor --probe`.", e);
        }
        IOException io = find(e, IOException.class);
        if (io != null && (cli == null || !Files.isRegularFile(cli) || notFound(io))) {
            return new EngineException(EngineException.Kind.NOT_FOUND, "the Copilot CLI could not be run from " + cli
                    + " (" + firstLine(io) + "): install the Copilot CLI or set `ui.runtime.cliPath`.", e);
        }
        return new EngineException(EngineException.Kind.START_FAILED, "the Copilot CLI could not be started: "
                + firstLine(e) + ". Run `aisdlc doctor --probe`.", e);
    }

    /** A session that could not be opened or resumed (section 6.5). */
    static EngineException sessionFailure(Throwable e, String agent, String resumedId, String gone) {
        if (gone != null) {
            return new EngineException(EngineException.Kind.STOPPED, gone, e);
        }
        if (unknownAgent(messages(e))) {
            return new EngineException(EngineException.Kind.AGENT_NOT_FOUND, "the agent `" + agent + "` was not found ("
                    + firstLine(e) + "); run `aisdlc setup` or check `agents.<stage>`.", e);
        }
        if (resumedId != null) {
            return new EngineException(EngineException.Kind.START_FAILED, "the session " + resumedId
                    + " could not be resumed: " + firstLine(e), e);
        }
        return new EngineException(EngineException.Kind.START_FAILED, "the Copilot engine did not open the session: "
                + firstLine(e), e);
    }

    private EngineException callFailure(Throwable e, int gen, String what) {
        String gone = goneReason(gen);
        if (gone != null) {
            return new EngineException(EngineException.Kind.STOPPED, gone, e);
        }
        return new EngineException(EngineException.Kind.START_FAILED, what + ": " + firstLine(e), e);
    }

    static boolean unknownAgent(String message) {
        String m = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (!m.contains("agent")) {
            return false;
        }
        for (String sign : new String[] {"not found", "unknown", "does not exist", "no such", "not available",
                "could not find", "cannot find", "can't find", "not loaded"}) {
            if (m.contains(sign)) {
                return true;
            }
        }
        return false;
    }

    private static boolean notFound(IOException e) {
        String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        return m.contains("error=2,") || m.contains("error=3,") || m.contains("no such file")
                || m.contains("cannot find the file") || m.contains("cannot find the path");
    }

    /** The answer of an SDK future, waited for at most {@code timeout}. Failures are thrown as {@link Failed}. */
    static <T> T await(CompletableFuture<T> future, Duration timeout) {
        if (future == null) {
            return null;
        }
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            throw new Failed("interrupted while waiting for the Copilot CLI", e);
        } catch (ExecutionException e) {
            throw new Failed(firstLine(e), e.getCause() != null ? e.getCause() : e);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new Failed("no answer within " + timeout.toSeconds() + " seconds", e);
        }
    }

    /** A failed wait on the SDK; its cause is what the SDK failed with. */
    static final class Failed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Failed(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Every message of the chain, joined: the text the error mappings read. */
    static String messages(Throwable e) {
        StringBuilder b = new StringBuilder();
        int depth = 0;
        for (Throwable t = e; t != null && depth < 20; t = t.getCause(), depth++) {
            if (t.getMessage() != null) {
                if (b.length() > 0) {
                    b.append(" | ");
                }
                b.append(t.getMessage());
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return b.toString();
    }

    /** The first line of the most specific message of the chain, cut to a length a banner can show. */
    static String firstLine(Throwable e) {
        String found = null;
        int depth = 0;
        for (Throwable t = e; t != null && depth < 20; t = t.getCause(), depth++) {
            String m = t.getMessage();
            if (m != null && !m.isBlank() && !(t instanceof Failed)) {
                found = m;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        if (found == null) {
            found = e == null ? "unknown error" : describe(e);
        }
        String line = found.strip().lines().findFirst().orElse("").strip();
        return line.length() > MESSAGE_CAP ? line.substring(0, MESSAGE_CAP) + "..." : line;
    }

    private static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : e.getClass().getSimpleName() + ": " + m;
    }

    private static boolean has(Throwable e, Class<? extends Throwable> type) {
        return find(e, type) != null;
    }

    private static <T extends Throwable> T find(Throwable e, Class<T> type) {
        int depth = 0;
        for (Throwable t = e; t != null && depth < 20; t = t.getCause(), depth++) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }

    // =================================================================================================================
    // Sessions
    // =================================================================================================================

    /** The qualified name of an agent the engine lists ({@code aisdlc:griller}), or its name when no plugin is named. */
    static String agentName(AgentInfo info) {
        if (info == null || info.getName() == null || info.getName().isBlank()) {
            return null;
        }
        String name = info.getName();
        String plugin = info.getPluginId();
        if (plugin == null || plugin.isBlank() || name.contains(":")) {
            return name;
        }
        return plugin + ":" + name;
    }

    /**
     * {@link #agentCheck} on the agent the engine reports as selected after open. An engine that cannot say which agent
     * it selected is {@code AGENT_NOT_FOUND} too (m14): the session must not run with an agent nobody checked.
     */
    static EngineException currentAgentCheck(String wanted, Supplier<AgentInfo> current) {
        AgentInfo info;
        try {
            info = current.get();
        } catch (RuntimeException e) {
            return new EngineException(EngineException.Kind.AGENT_NOT_FOUND, "the engine could not say which agent it "
                    + "selected (" + firstLine(e) + "), so `" + wanted + "` is not known to be loaded; run `aisdlc setup` "
                    + "or check `agents.<stage>` and the plugin folders in install.json.", e);
        }
        return agentCheck(wanted, info);
    }

    /**
     * Null when the engine selected the agent asked for; else {@code AGENT_NOT_FOUND}. When the engine names the agent's
     * plugin (or gives a qualified name), the qualified names are compared, without case: {@code aisdlc:griller} is not a
     * {@code griller} from another source (m14). Only an engine that names no plugin is matched on the plain name.
     */
    static EngineException agentCheck(String wanted, AgentInfo current) {
        if (current != null && sameAgent(wanted, current)) {
            return null;
        }
        String selected = current == null ? null : agentName(current);
        return new EngineException(EngineException.Kind.AGENT_NOT_FOUND, "the agent `" + wanted + "` is not loaded (the "
                + "engine selected " + (selected == null ? "none" : selected) + "); run `aisdlc setup` or check "
                + "`agents.<stage>` and the plugin folders in install.json.");
    }

    static boolean sameAgent(String wanted, AgentInfo info) {
        if (wanted == null || info == null || info.getName() == null || info.getName().isBlank()) {
            return false;
        }
        String plugin = info.getPluginId();
        boolean named = plugin != null && !plugin.isBlank() || info.getName().contains(":");
        if (named && wanted.contains(":")) {
            return wanted.equalsIgnoreCase(agentName(info));
        }
        return tail(wanted).equalsIgnoreCase(tail(info.getName()));
    }

    private static String tail(String agent) {
        int i = agent.lastIndexOf(':');
        return i < 0 ? agent : agent.substring(i + 1);
    }

    private static LegacySession.Remote remote(CopilotSession s) {
        return new LegacySession.Remote() {
            @Override
            public CompletableFuture<?> send(String prompt) {
                return s.send(prompt);
            }

            @Override
            public CompletableFuture<?> abort() {
                return s.abort();
            }

            @Override
            public List<String> agents() {
                List<AgentInfo> infos;
                try {
                    infos = await(s.listAgents(), CALL_TIMEOUT);
                } catch (RuntimeException e) {
                    throw new EngineException(EngineException.Kind.START_FAILED,
                            "the session's agents could not be listed: " + firstLine(e), e);
                }
                List<String> out = new ArrayList<>();
                if (infos != null) {
                    for (AgentInfo a : infos) {
                        String n = agentName(a);
                        if (n != null) {
                            out.add(n);
                        }
                    }
                }
                return List.copyOf(out);
            }

            @Override
            public void close() {
                s.close();
            }
        };
    }

    /**
     * One SDK session as an {@link AgentSession}. The SDK session sits behind {@link Remote}, so the module's tests drive
     * the turn logic with fixture events and no SDK session.
     *
     * <p>A turn ends at {@code session.idle} ({@code IDLE}, with the last {@code assistant.message} of the session's own
     * agent), {@code session.error} ({@code ERROR}), {@code abort} ({@code ABORTED}) or {@code session.shutdown}
     * ({@code ENGINE_STOPPED}); when the CLI is gone ({@code ENGINE_STOPPED}); or at the timeout, when the turn is
     * aborted first ({@code TIMEOUT}, O-89). Each event reaches the listener before the turn it ends returns.
     */
    static final class LegacySession implements AgentSession {

        /** What the session needs of the SDK session. */
        interface Remote {
            CompletableFuture<?> send(String prompt);

            CompletableFuture<?> abort();

            List<String> agents();

            void close();
        }

        private static final class Turn {
            final CompletableFuture<TurnResult> result = new CompletableFuture<>();
            volatile String lastMessage;
            volatile long abortAskedAt;
            volatile boolean abortAsked;

            void end(TurnResult r) {
                result.complete(r);
            }

            void awaitEnd(Duration d) {
                try {
                    result.get(d.toMillis(), TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException | TimeoutException e) {
                    // the turn is reported as the caller decides
                }
            }
        }

        private final EngineListener listener;
        private final Supplier<String> engineGone;
        private final Duration abortWait;
        private final Duration poll;
        private final Consumer<LegacySession> onClose;
        private volatile Remote remote;
        private volatile String id;
        private volatile Turn current;
        private volatile boolean closed;
        private volatile String goneReason;
        private volatile ContinuedTurn continued;

        LegacySession(String id, EngineListener listener, Supplier<String> engineGone, Duration abortWait, Duration poll,
                      Consumer<LegacySession> onClose) {
            this.id = id;
            this.listener = listener;
            this.engineGone = engineGone == null ? () -> null : engineGone;
            this.abortWait = abortWait;
            this.poll = poll;
            this.onClose = onClose == null ? s -> { } : onClose;
        }

        void attach(Remote remote, String sessionId) {
            this.remote = remote;
            if (sessionId != null && !sessionId.isBlank()) {
                this.id = sessionId;
            }
        }

        /**
         * The session is resumed with {@code continuePendingWork} (M9): the first {@link #send} waits for the continued
         * turn ({@link ContinuedTurn}), and that turn's end never ends the prompt's turn.
         */
        void continuePendingWork(Duration grace) {
            this.continued = new ContinuedTurn(grace);
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public TurnResult send(String prompt, Duration timeout) {
            if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("a turn needs a timeout");
            }
            Turn t;
            Remote r;
            synchronized (this) {
                if (closed) {
                    throw new IllegalStateException("the session " + id + " is closed");
                }
                if (current != null) {
                    throw new IllegalStateException("a turn is already running in the session " + id);
                }
                String gone = gone();
                if (gone != null) {
                    return TurnResult.engineStopped(gone, null);
                }
                r = remote;
                if (r == null) {
                    throw new IllegalStateException("the session is not open yet");
                }
                t = new Turn();
                current = t;
            }
            try {
                long deadline = System.nanoTime() + timeout.toNanos();
                TurnResult early = awaitContinued(t, deadline, timeout);
                if (early != null) {
                    return early;
                }
                CompletableFuture<?> sent;
                try {
                    sent = r.send(prompt);
                } catch (RuntimeException e) {
                    sent = CompletableFuture.failedFuture(e);
                }
                if (sent != null) {
                    sent.whenComplete((ok, error) -> {
                        if (error != null) {
                            String gone = gone();
                            t.end(gone != null ? TurnResult.engineStopped(gone, t.lastMessage)
                                    : TurnResult.error("the prompt could not be sent: " + firstLine(error),
                                    t.lastMessage));
                        }
                    });
                }
                return await(t, deadline, timeout);
            } finally {
                synchronized (this) {
                    if (current == t) {
                        current = null;
                    }
                }
            }
        }

        /**
         * After a resume with pending work (M9): waits for the continued turn to end before the prompt goes, under the
         * turn's own timeout, abort and engine checks. Null when the prompt may go; else how the turn ended.
         */
        private TurnResult awaitContinued(Turn t, long deadline, Duration timeout) {
            ContinuedTurn c = continued;
            if (c == null) {
                return null;
            }
            while (c.waiting()) {
                if (t.result.isDone()) {
                    return t.result.join(); // closed, or the engine went away
                }
                String gone = gone();
                if (gone != null) {
                    return TurnResult.engineStopped(gone, t.lastMessage);
                }
                if (t.abortAsked && !c.workSeen()) {
                    c.cancel();
                    return TurnResult.aborted(t.lastMessage);
                }
                if (t.abortAsked && System.nanoTime() - t.abortAskedAt >= abortWait.toNanos()) {
                    return TurnResult.aborted(t.lastMessage);
                }
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    requestAbort(t);
                    c.awaitEnd(abortWait.toNanos());
                    return TurnResult.timeout(timeout, t.lastMessage);
                }
                c.awaitEnd(Math.min(left, poll.toNanos()));
            }
            if (t.result.isDone()) {
                return t.result.join();
            }
            if (t.abortAsked) {
                return TurnResult.aborted(t.lastMessage); // the developer stopped the continued turn: no prompt
            }
            if (EngineEvents.SESSION_SHUTDOWN.equals(c.endedBy())) {
                return TurnResult.engineStopped("the Copilot session was shut down", t.lastMessage);
            }
            return null;
        }

        private TurnResult await(Turn t, long deadline, Duration timeout) {
            while (true) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    requestAbort(t);
                    t.awaitEnd(abortWait);
                    return TurnResult.timeout(timeout, t.lastMessage);
                }
                try {
                    return t.result.get(Math.min(left, poll.toNanos()), TimeUnit.NANOSECONDS);
                } catch (TimeoutException e) {
                    String gone = gone();
                    if (gone != null) {
                        t.end(TurnResult.engineStopped(gone, t.lastMessage));
                        return t.result.join();
                    }
                    if (t.abortAsked && System.nanoTime() - t.abortAskedAt >= abortWait.toNanos()) {
                        t.end(TurnResult.aborted(t.lastMessage));
                        return t.result.join();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    requestAbort(t);
                    return TurnResult.aborted(t.lastMessage);
                } catch (ExecutionException e) {
                    return TurnResult.error(firstLine(e), t.lastMessage);
                }
            }
        }

        @Override
        public void abort() {
            Turn t = current;
            if (t != null) {
                requestAbort(t);
            }
        }

        private void requestAbort(Turn t) {
            if (!t.abortAsked) {
                t.abortAskedAt = System.nanoTime();
                t.abortAsked = true;
            }
            Remote r = remote;
            if (r == null) {
                return;
            }
            try {
                CompletableFuture<?> f = r.abort();
                if (f != null) {
                    f.exceptionally(x -> null);
                }
            } catch (RuntimeException e) {
                // the turn still ends: by the abort event, or after abortWait
            }
        }

        @Override
        public List<String> agents() {
            String gone = gone();
            if (gone != null) {
                throw new EngineException(EngineException.Kind.STOPPED, gone);
            }
            Remote r = remote;
            return r == null ? List.of() : r.agents();
        }

        @Override
        public void close() {
            Turn t;
            synchronized (this) {
                if (closed) {
                    return;
                }
                closed = true;
                t = current;
            }
            if (t != null) {
                requestAbort(t);
                t.end(TurnResult.aborted(t.lastMessage));
            }
            try {
                onClose.accept(this);
            } catch (RuntimeException e) {
                // close never throws
            }
            Remote r = remote;
            if (r != null && gone() == null) {
                try {
                    r.close();
                } catch (RuntimeException e) {
                    // close never throws
                }
            }
        }

        /** The CLI is gone or the engine was closed: a running turn ends with {@code ENGINE_STOPPED}. */
        void engineGone(String reason) {
            goneReason = reason == null ? CLOSED : reason;
            Turn t = current;
            if (t != null) {
                t.end(TurnResult.engineStopped(goneReason, t.lastMessage));
            }
        }

        private String gone() {
            String g = goneReason;
            if (g != null) {
                return g;
            }
            try {
                return engineGone.get();
            } catch (RuntimeException e) {
                return EXITED;
            }
        }

        /** One SDK event, on an SDK thread: passed on as session-log JSON, and read for the end of the turn. */
        void onEvent(SessionEvent event) {
            if (closed) {
                return;
            }
            JsonNode json;
            try {
                json = toEventJson(event);
            } catch (RuntimeException e) {
                return;
            }
            if (json != null) {
                accept(json);
            }
        }

        private void accept(JsonNode json) {
            String type = EngineEvents.type(json);
            JsonNode data = json.path("data");
            if (id == null && (EngineEvents.SESSION_START.equals(type) || EngineEvents.SESSION_RESUME.equals(type))) {
                String sid = text(data, "sessionId");
                if (sid != null) {
                    id = sid;
                }
            }
            Turn t = current;
            if (t != null && EngineEvents.ASSISTANT_MESSAGE.equals(type) && text(data, "parentToolCallId") == null) {
                String content = text(data, "content");
                if (content != null) {
                    t.lastMessage = content;
                }
            }
            EngineListener l = listener;
            if (l != null) {
                try {
                    l.event(id, json);
                } catch (RuntimeException e) {
                    // a listener's failure is dropped (EngineListener)
                }
            }
            ContinuedTurn c = continued;
            if (c != null && c.event(type)) {
                return; // M9: the end of the continued turn, not of the prompt's
            }
            if (t == null) {
                return;
            }
            switch (type) {
                case EngineEvents.SESSION_IDLE -> t.end(TurnResult.idle(t.lastMessage));
                case EngineEvents.SESSION_ERROR -> t.end(TurnResult.error(errorOf(data), t.lastMessage));
                case EngineEvents.ABORT -> t.end(TurnResult.aborted(t.lastMessage));
                case EngineEvents.SESSION_SHUTDOWN -> t.end(TurnResult.engineStopped("the Copilot session was shut down",
                        t.lastMessage));
                default -> {
                    // not the end of the turn
                }
            }
        }

        private static String errorOf(JsonNode data) {
            String m = text(data, "message");
            if (m == null) {
                m = text(data, "errorType");
            }
            return m == null ? "the session reported an error" : m;
        }

        private static String text(JsonNode data, String name) {
            JsonNode v = data == null ? null : data.get(name);
            if (v == null || v.isNull() || !v.isValueNode()) {
                return null;
            }
            String s = v.asText();
            return s.isBlank() ? null : s;
        }
    }
}
