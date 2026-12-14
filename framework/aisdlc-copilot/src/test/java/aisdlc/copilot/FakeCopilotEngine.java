package aisdlc.copilot;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The fake engine (slice 1c, section 13.1; O-90). It implements {@link CopilotEngine} with no SDK, no CLI and no model.
 * It lives in this module's test-jar only, and has no {@link CopilotEngineProvider}: no setting can select it.
 *
 * <p>A test gives it a {@link Script} per agent name. When a session of that agent is sent a prompt, the script plays
 * the turn on the session's own thread, as the CLI would: it acts on the workspace (through the same jar services an
 * agent's commands use, typically 1a's and 1b's fake agents from {@code aisdlc-engine}'s test-jar), and it sends events,
 * tool calls and permission requests through the {@link Turn}. Each event is in the session-log shape
 * ({@code type, id, timestamp, parentId, data}), and goes to the session's {@link EngineListener} in order.
 *
 * <ul>
 *   <li><b>Tool calls</b> ({@link Turn#tool}) go through the session's {@link ToolGate} first. A denied call does not
 *       run. A gate that throws or returns null denies, as the adapters must.</li>
 *   <li><b>Permission requests</b> ({@link Turn#permission}, {@link Tool#asks}) go to the session's
 *       {@link PermissionGate}. The turn waits for the reply, as the CLI does, and records it; the caller of
 *       {@link AgentSession#send} keeps waiting meanwhile.</li>
 *   <li><b>Failures:</b> {@link #failStart} for each start failure; {@link Turn#fail} ({@code session.error});
 *       {@link Turn#hang} (until abort, close, crash or the timeout); {@link Turn#crash} and {@link #crash()} (the CLI
 *       child exits); an agent with no script ({@code AGENT_NOT_FOUND}); {@link #resume} of a session it knows, or
 *       does not ({@code START_FAILED}).</li>
 * </ul>
 *
 * <p>A script that ends normally ends the turn with {@code session.idle}. A script that throws ends it with
 * {@code session.error}, and the throwable is kept in {@link #problems()}. Scripts must not catch {@link Error}: the
 * turn's own endings travel as one.
 *
 * <p>Everything is recorded: {@link #sessions()}, and per session its prompts, events, tool calls and decisions,
 * permission requests and replies, and turn results. Every event of a turn has reached the listener before
 * {@code send} returns.
 */
public final class FakeCopilotEngine implements CopilotEngine {

    /** {@link EngineStatus#sdk()} of the fake. */
    public static final String SDK = "fake";
    /** What {@link #start()} reports unless {@link #status(EngineStatus)} says otherwise: CLI 1.0.96, protocol 3. */
    public static final EngineStatus DEFAULT_STATUS = new EngineStatus(SDK, "1.0.96", 3, true, "user");
    /** How long {@code send} waits for a script to stop after its timeout. */
    static final Duration STOP_WAIT = Duration.ofSeconds(10);

    /** What a fake agent does in one turn. */
    @FunctionalInterface
    public interface Script {
        void play(Turn turn) throws Exception;
    }

    /** What a tool call does when it is allowed to run. */
    @FunctionalInterface
    public interface Action {
        void run() throws Exception;
    }

    /** How one scripted tool call went. */
    public record ToolOutcome(String toolCallId, ToolDecision decision, PermissionReply reply, boolean ran) {

        /** The {@link ToolGate} denied it. */
        public boolean denied() {
            return decision.denied();
        }

        /** The developer did not allow it. */
        public boolean rejected() {
            return reply != null && !reply.allowed();
        }
    }

    /** One permission request as the fake made it, the reply, and how long the gate took to return its stage. */
    public record PermissionRecord(PermissionAsk ask, PermissionReply reply, long gateReturnedMillis) {
    }

    private final Clock clock;
    private final Object lock = new Object();
    private final Map<String, Script> scripts = new LinkedHashMap<>();
    private final Set<String> knownSessions = ConcurrentHashMap.newKeySet();
    private final Map<String, Script> pendingWork = new ConcurrentHashMap<>();
    private final List<Session> sessions = new CopyOnWriteArrayList<>();
    private final List<Throwable> problems = new CopyOnWriteArrayList<>();
    private final AtomicInteger sessionCount = new AtomicInteger();
    private final AtomicInteger startCount = new AtomicInteger();
    private volatile List<String> models = List.of();
    private volatile List<String> listedAgents;
    private volatile EngineStatus statusToReport = DEFAULT_STATUS;
    private volatile EngineException.Kind startFailure;
    private volatile boolean started;
    private volatile boolean closed;
    private volatile int generation;

    /** A fake on the system clock. */
    public FakeCopilotEngine() {
        this(Clock.system());
    }

    /** A fake whose event timestamps come from {@code clock}. */
    public FakeCopilotEngine(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    // ---- set-up ----

    /** The script for the agent {@code name}, as {@link SessionSpec#agent()} names it ({@code aisdlc:griller}). */
    public FakeCopilotEngine agent(String name, Script script) {
        synchronized (lock) {
            scripts.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(script, "script"));
        }
        return this;
    }

    /** What {@link AgentSession#agents()} lists; by default the names that have a script. Repeats show a clash. */
    public FakeCopilotEngine listAgents(String... names) {
        listedAgents = names == null ? null : List.of(names);
        return this;
    }

    /** What {@link #models()} gives. */
    public FakeCopilotEngine models(String... ids) {
        models = List.of(ids);
        return this;
    }

    /** What {@link #start()} and {@link #status()} report. */
    public FakeCopilotEngine status(EngineStatus status) {
        statusToReport = Objects.requireNonNull(status, "status");
        return this;
    }

    /**
     * Every {@link #start()} from now on fails with this kind ({@code NOT_FOUND}, {@code PROTOCOL},
     * {@code NOT_SIGNED_IN}, {@code START_FAILED}), with a message like the adapters'. Null makes it start again.
     */
    public FakeCopilotEngine failStart(EngineException.Kind kind) {
        startFailure = kind;
        return this;
    }

    /** A session the engine kept from before (a UI restart), so {@link #resume} finds it. */
    public FakeCopilotEngine knownSession(String sessionId) {
        knownSessions.add(Objects.requireNonNull(sessionId, "sessionId"));
        return this;
    }

    /**
     * A kept session whose turn was interrupted (M9). A {@link #resume} with {@code continuePendingWork} carries it on
     * at once, as the CLI does: the script plays on the session's thread with no prompt, and the turn ends with
     * {@code session.idle}. A {@code send} meanwhile waits for it, then plays its own turn ({@link AgentSession#send}).
     * {@link AgentSession#abort()} stops the continued turn too. Used once.
     */
    public FakeCopilotEngine pendingWork(String sessionId, Script script) {
        knownSession(sessionId);
        pendingWork.put(sessionId, Objects.requireNonNull(script, "script"));
        return this;
    }

    /**
     * The CLI child exits: every running turn ends with {@code ENGINE_STOPPED}, and every session made so far is dead
     * (its {@code send} returns {@code ENGINE_STOPPED}). The engine is no longer started; {@link #start()} starts it
     * again, and the dead sessions can be resumed.
     */
    public void crash() {
        synchronized (lock) {
            started = false;
        }
        for (Session s : sessions) {
            s.engineGone("the Copilot CLI exited");
        }
    }

    // ---- what happened ----

    /** Every session opened or resumed, in order. */
    public List<Session> sessions() {
        return List.copyOf(sessions);
    }

    /** The last session object with this ID (a resume makes a new one), or null. */
    public Session session(String id) {
        Session found = null;
        for (Session s : sessions) {
            if (s.id.equals(id)) {
                found = s;
            }
        }
        return found;
    }

    /** The session opened or resumed last, or null. */
    public Session lastSession() {
        return sessions.isEmpty() ? null : sessions.get(sessions.size() - 1);
    }

    /** How many times {@link #start()} was called, failed ones included. */
    public int starts() {
        return startCount.get();
    }

    public boolean isStarted() {
        return started;
    }

    public boolean isClosed() {
        return closed;
    }

    /** What went wrong inside the fake's threads: a script that threw, a listener that threw, a gate that threw. */
    public List<Throwable> problems() {
        return List.copyOf(problems);
    }

    // ---- CopilotEngine ----

    @Override
    public EngineStatus start() {
        synchronized (lock) {
            startCount.incrementAndGet();
            if (closed) {
                throw new EngineException(EngineException.Kind.STOPPED, "the Copilot engine was closed (fake engine)");
            }
            EngineException.Kind failure = startFailure;
            if (failure != null) {
                throw new EngineException(failure, startMessage(failure));
            }
            if (!started) {
                started = true;
                generation++;
            }
            return statusToReport;
        }
    }

    @Override
    public EngineStatus status() {
        requireStarted();
        return statusToReport;
    }

    @Override
    public List<String> models() {
        requireStarted();
        return models;
    }

    @Override
    public AgentSession open(SessionSpec spec, EngineListener listener) {
        Objects.requireNonNull(spec, "spec");
        int gen;
        synchronized (lock) {
            gen = requireStarted();
            requireAgent(spec.agent());
        }
        String id = "fake-session-" + sessionCount.incrementAndGet();
        knownSessions.add(id);
        Session s = new Session(id, spec, listener, false, null, gen);
        sessions.add(s);
        s.emitAlone(EngineEvents.SESSION_START, data("sessionId", id, "selectedModel", spec.model(),
                "copilotVersion", statusToReport.engineVersion(),
                "context", data("cwd", spec.workingDirectory().toString())));
        return s;
    }

    @Override
    public AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener,
                               boolean continuePendingWork) {
        Objects.requireNonNull(spec, "spec");
        int gen;
        synchronized (lock) {
            gen = requireStarted();
            if (sessionId == null || !knownSessions.contains(sessionId)) {
                throw new EngineException(EngineException.Kind.START_FAILED,
                        "the session " + sessionId + " could not be resumed: it was not found (fake engine)");
            }
            requireAgent(spec.agent());
        }
        Session s = new Session(sessionId, spec, listener, true, continuePendingWork, gen);
        sessions.add(s);
        s.emitAlone(EngineEvents.SESSION_RESUME, data("sessionId", sessionId, "selectedModel", spec.model(),
                "continuePendingWork", continuePendingWork,
                "context", data("cwd", spec.workingDirectory().toString())));
        Script pending = continuePendingWork ? pendingWork.remove(sessionId) : null;
        if (pending != null) {
            s.carryOn(pending);
        }
        return s;
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            started = false;
        }
        for (Session s : sessions) {
            s.engineGone("the Copilot engine was closed");
            s.shutdown();
        }
    }

    // ---- helpers for tests ----

    /** A spec with only what a test needs: no folders, no excluded tools, client name {@code aisdlc-ui}. */
    public static SessionSpec spec(Path workingDirectory, String agent, ToolGate toolGate, PermissionGate permissionGate) {
        return new SessionSpec(workingDirectory, agent, null, List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), SessionSpec.CLIENT_NAME, toolGate, permissionGate);
    }

    /** A map of the pairs, in order, without the pairs whose value is null (as the CLI leaves absent fields out). */
    public static Map<String, Object> data(Object... pairs) {
        if (pairs.length % 2 != 0) {
            throw new IllegalArgumentException("data needs name, value pairs");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                m.put(String.valueOf(pairs[i]), pairs[i + 1]);
            }
        }
        return m;
    }

    // ---- inside ----

    private int requireStarted() {
        if (closed) {
            throw new EngineException(EngineException.Kind.STOPPED, "the Copilot engine was closed (fake engine)");
        }
        if (!started) {
            throw new EngineException(EngineException.Kind.STOPPED, "the Copilot engine is not started (fake engine)");
        }
        return generation;
    }

    private void requireAgent(String agent) {
        if (!scripts.containsKey(agent)) {
            throw new EngineException(EngineException.Kind.AGENT_NOT_FOUND,
                    "the agent " + agent + " is not loaded (fake engine; it has " + scripts.keySet() + ")");
        }
    }

    private Script scriptFor(String agent) {
        synchronized (lock) {
            return scripts.get(agent);
        }
    }

    private List<String> agentList() {
        List<String> listed = listedAgents;
        if (listed != null) {
            return listed;
        }
        synchronized (lock) {
            return List.copyOf(scripts.keySet());
        }
    }

    private static String startMessage(EngineException.Kind kind) {
        return switch (kind) {
            case NOT_FOUND -> "the Copilot CLI was not found (fake engine): install the Copilot CLI or set "
                    + "`ui.runtime.cliPath`.";
            case PROTOCOL -> "this UI uses the fake SDK, which accepts protocols 2 to 3; the CLI reports 4. "
                    + "Run `aisdlc doctor --probe`.";
            case NOT_SIGNED_IN -> "the Copilot CLI is not signed in (fake engine): run `copilot login` once in a "
                    + "terminal.";
            case START_FAILED -> "the Copilot CLI could not be started (fake engine).";
            default -> kind + " (fake engine)";
        };
    }

    private static ObjectNode node(Map<String, ?> data) {
        return data == null ? Json.mapper().createObjectNode() : Json.mapper().valueToTree(data);
    }

    /** How a turn ends from inside a script: an {@link Error}, so a script's {@code catch (Exception e)} lets it by. */
    private static final class TurnEnded extends Error {
        private static final long serialVersionUID = 1L;
        final TurnResult.Outcome outcome;

        TurnEnded(TurnResult.Outcome outcome, String message) {
            super(message, null, false, false);
            this.outcome = outcome;
        }
    }

    /** One running turn: how it ends, and the last message of the session's own agent. */
    private static final class TurnState {
        final int number;
        final String prompt;
        final CompletableFuture<TurnResult> result = new CompletableFuture<>();
        final CompletableFuture<TurnResult.Outcome> stop = new CompletableFuture<>();
        volatile String stopReason;
        volatile String lastMessage;

        TurnState(int number, String prompt) {
            this.number = number;
            this.prompt = prompt;
        }

        void stop(TurnResult.Outcome outcome, String reason) {
            synchronized (this) {
                if (!stop.isDone()) {
                    stopReason = reason;
                    stop.complete(outcome);
                }
            }
        }

        void check() {
            if (stop.isDone()) {
                throw new TurnEnded(stop.join(), stopReason);
            }
        }
    }

    /**
     * One session of the fake. It is the {@link AgentSession} the caller drives, and the record of what happened in it.
     */
    public final class Session implements AgentSession {

        private final String id;
        private final SessionSpec spec;
        private final EngineListener listener;
        private final boolean resumed;
        private final Boolean continuePendingWork;
        private final int generation;
        private final ExecutorService thread;
        private final List<String> prompts = new CopyOnWriteArrayList<>();
        private final List<JsonNode> events = new CopyOnWriteArrayList<>();
        private final List<ToolCall> toolCalls = new CopyOnWriteArrayList<>();
        private final List<ToolDecision> decisions = new CopyOnWriteArrayList<>();
        private final List<PermissionRecord> permissions = new CopyOnWriteArrayList<>();
        private final List<TurnResult> results = new CopyOnWriteArrayList<>();
        private final AtomicInteger aborts = new AtomicInteger();
        private final AtomicInteger callCount = new AtomicInteger();
        private final AtomicInteger requestCount = new AtomicInteger();
        private int eventCount;
        private String lastEventId;
        private int turns;
        private TurnState current;
        private volatile TurnState continued;
        private volatile boolean sessionClosed;
        private volatile String goneReason;

        private Session(String id, SessionSpec spec, EngineListener listener, boolean resumed,
                        Boolean continuePendingWork, int generation) {
            this.id = id;
            this.spec = spec;
            this.listener = listener;
            this.resumed = resumed;
            this.continuePendingWork = continuePendingWork;
            this.generation = generation;
            this.thread = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "fake-copilot-" + id);
                t.setDaemon(true);
                return t;
            });
        }

        // ---- AgentSession ----

        @Override
        public String id() {
            return id;
        }

        @Override
        public TurnResult send(String prompt, Duration timeout) {
            if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("a turn needs a timeout");
            }
            TurnState t;
            synchronized (this) {
                if (sessionClosed) {
                    throw new IllegalStateException("the session " + id + " is closed");
                }
                if (current != null) {
                    throw new IllegalStateException("a turn is already running in the session " + id);
                }
                prompts.add(prompt);
                if (goneReason != null || FakeCopilotEngine.this.generation != generation || !started) {
                    TurnResult r = TurnResult.engineStopped(goneReason != null ? goneReason
                            : "the Copilot engine is not running", null);
                    results.add(r);
                    return r;
                }
                t = new TurnState(++turns, prompt);
                current = t;
            }
            TurnResult r;
            try {
                thread.execute(() -> play(t));
                try {
                    r = t.result.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    t.stop(TurnResult.Outcome.ABORTED, "the turn's time ran out");
                    waitForEnd(t);
                    r = TurnResult.timeout(timeout, t.lastMessage);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    t.stop(TurnResult.Outcome.ABORTED, "the caller was interrupted");
                    r = TurnResult.aborted(t.lastMessage);
                } catch (ExecutionException e) {
                    r = TurnResult.error("the fake engine failed: " + e.getCause(), t.lastMessage);
                }
            } finally {
                synchronized (this) {
                    current = null;
                }
            }
            results.add(r);
            return r;
        }

        @Override
        public void abort() {
            aborts.incrementAndGet();
            TurnState t;
            synchronized (this) {
                t = current;
            }
            if (t != null) {
                t.stop(TurnResult.Outcome.ABORTED, "aborted");
            }
            TurnState c = continued;
            if (c != null) {
                c.stop(TurnResult.Outcome.ABORTED, "aborted");
            }
        }

        @Override
        public List<String> agents() {
            return agentList();
        }

        @Override
        public void close() {
            TurnState t;
            synchronized (this) {
                if (sessionClosed) {
                    return;
                }
                sessionClosed = true;
                t = current;
            }
            if (t != null) {
                t.stop(TurnResult.Outcome.ABORTED, "the session was closed");
            }
            TurnState c = continued;
            if (c != null) {
                c.stop(TurnResult.Outcome.ABORTED, "the session was closed");
            }
            thread.shutdown();
        }

        // ---- what happened ----

        public SessionSpec spec() {
            return spec;
        }

        /** True when {@link FakeCopilotEngine#resume} made this session object. */
        public boolean resumed() {
            return resumed;
        }

        /** The {@code continuePendingWork} of the resume; null for an opened session. */
        public Boolean continuePendingWork() {
            return continuePendingWork;
        }

        public List<String> prompts() {
            return List.copyOf(prompts);
        }

        /** Every event sent to the listener, in order. */
        public List<JsonNode> events() {
            return List.copyOf(events);
        }

        /** The types of {@link #events()}, in order. */
        public List<String> eventTypes() {
            List<String> out = new ArrayList<>();
            events.forEach(e -> out.add(EngineEvents.type(e)));
            return out;
        }

        /** Every call put to the {@link ToolGate}, in order. */
        public List<ToolCall> toolCalls() {
            return List.copyOf(toolCalls);
        }

        /** The gate's decision for each of {@link #toolCalls()}. */
        public List<ToolDecision> decisions() {
            return List.copyOf(decisions);
        }

        /** Every permission request answered, in order (one still waiting is not here yet). */
        public List<PermissionRecord> permissions() {
            return List.copyOf(permissions);
        }

        /** What each {@code send} returned, in order. */
        public List<TurnResult> results() {
            return List.copyOf(results);
        }

        /** How many times {@link #abort()} was called. */
        public int aborts() {
            return aborts.get();
        }

        public boolean isClosed() {
            return sessionClosed;
        }

        // ---- inside ----

        private void waitForEnd(TurnState t) {
            try {
                t.result.get(STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException e) {
                // the script did not stop in time: the turn is reported as timed out all the same
            }
        }

        private void engineGone(String reason) {
            TurnState t;
            synchronized (this) {
                if (goneReason == null) {
                    goneReason = reason;
                }
                t = current;
            }
            if (t != null) {
                t.stop(TurnResult.Outcome.ENGINE_STOPPED, reason);
            }
            TurnState c = continued;
            if (c != null) {
                c.stop(TurnResult.Outcome.ENGINE_STOPPED, reason);
            }
        }

        /** Carries on an interrupted turn on the session's thread, ahead of any prompt (M9). */
        private void carryOn(Script script) {
            TurnState c = new TurnState(0, null);
            continued = c;
            thread.execute(() -> {
                Turn turn = new Turn(this, c);
                try {
                    c.check();
                    script.play(turn);
                    turn.event(EngineEvents.SESSION_IDLE, data());
                    c.result.complete(TurnResult.idle(c.lastMessage));
                } catch (TurnEnded e) {
                    if (e.outcome == TurnResult.Outcome.ABORTED) {
                        deliver(EngineEvents.ABORT, node(data("reason", "user_initiated")));
                    }
                    c.result.complete(TurnResult.aborted(c.lastMessage));
                } catch (Throwable x) {
                    problems.add(x);
                    deliver(EngineEvents.SESSION_ERROR, node(data("errorType", "fake", "message",
                            "the fake agent failed: " + x)));
                    c.result.complete(TurnResult.error("the fake agent failed: " + x, c.lastMessage));
                }
            });
        }

        private void shutdown() {
            thread.shutdown();
        }

        /**
         * An event outside a turn (session start, resume), on the session's thread, so it comes before any turn's. Waits
         * until the listener has it, so a test sees it as soon as {@code open} returns.
         */
        private void emitAlone(String type, Map<String, ?> data) {
            ObjectNode d = node(data);
            try {
                thread.submit(() -> deliver(type, d)).get(STOP_WAIT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException e) {
                problems.add(e);
            }
        }

        private void play(TurnState t) {
            Turn turn = new Turn(this, t);
            try {
                t.check();
                turn.event(EngineEvents.USER_MESSAGE, data("content", t.prompt));
                Script script = scriptFor(spec.agent());
                if (script != null) {
                    script.play(turn);
                }
                turn.event(EngineEvents.SESSION_IDLE, data());
                t.result.complete(TurnResult.idle(t.lastMessage));
            } catch (TurnEnded e) {
                switch (e.outcome) {
                    case ERROR -> t.result.complete(TurnResult.error(e.getMessage(), t.lastMessage));
                    case ABORTED -> {
                        deliver(EngineEvents.ABORT, node(data("reason", "user_initiated")));
                        t.result.complete(TurnResult.aborted(t.lastMessage));
                    }
                    default -> t.result.complete(TurnResult.engineStopped(e.getMessage(), t.lastMessage));
                }
            } catch (Throwable x) {
                problems.add(x);
                String message = "the fake agent failed: " + x;
                deliver(EngineEvents.SESSION_ERROR, node(data("errorType", "fake", "message", message)));
                t.result.complete(TurnResult.error(message, t.lastMessage));
            }
        }

        /** Builds the event in the session-log shape and gives it to the listener. Only the session's thread calls it. */
        private JsonNode deliver(String type, ObjectNode data) {
            eventCount++;
            String eventId = UUID.nameUUIDFromBytes((id + "#" + eventCount).getBytes(StandardCharsets.UTF_8)).toString();
            ObjectNode e = Json.mapper().createObjectNode();
            e.put("type", type);
            e.put("id", eventId);
            e.put("timestamp", clock.now().toString());
            if (lastEventId == null) {
                e.putNull("parentId");
            } else {
                e.put("parentId", lastEventId);
            }
            e.set("data", data);
            lastEventId = eventId;
            events.add(e);
            if (listener != null) {
                try {
                    listener.event(id, e);
                } catch (RuntimeException x) {
                    problems.add(x);
                }
            }
            return e;
        }
    }

    /**
     * One turn, as a {@link Script} plays it. Every method runs on the session's thread. Each checks first whether the
     * turn was stopped (abort, close, crash, timeout); if so, the turn ends there.
     */
    public final class Turn {

        private final Session session;
        private final TurnState state;

        private Turn(Session session, TurnState state) {
            this.session = session;
            this.state = state;
        }

        /** The prompt sent: for an agent step, {@code HandOff.prompt(brief)}; {@code HandOff.briefOf} reads it back. */
        public String prompt() {
            return state.prompt;
        }

        public String sessionId() {
            return session.id;
        }

        public SessionSpec spec() {
            return session.spec;
        }

        /** The repo root the session works in. */
        public Path workingDirectory() {
            return session.spec.workingDirectory();
        }

        /** 1 for the session object's first turn. */
        public int number() {
            return state.number;
        }

        /** True in a session made by {@link FakeCopilotEngine#resume}. */
        public boolean resumed() {
            return session.resumed;
        }

        /** True once the turn was asked to stop; the next call on this turn ends it. */
        public boolean aborted() {
            return state.stop.isDone();
        }

        // ---- events ----

        /** Any event, in the session-log shape. */
        public Turn event(String type, Map<String, ?> data) {
            state.check();
            ObjectNode d = node(data);
            if (EngineEvents.ASSISTANT_MESSAGE.equals(type) && !d.hasNonNull("parentToolCallId")
                    && d.hasNonNull("content")) {
                state.lastMessage = d.get("content").asText();
            }
            session.deliver(type, d);
            return this;
        }

        /** An {@code assistant.message} of the session's own agent. */
        public Turn message(String text) {
            return message(null, text);
        }

        /** An {@code assistant.message}; under a subagent when {@code parentToolCallId} is not null. */
        public Turn message(String parentToolCallId, String text) {
            return event(EngineEvents.ASSISTANT_MESSAGE, data("messageId", "msg-" + session.eventCount,
                    "content", text, "parentToolCallId", parentToolCallId));
        }

        /** An {@code assistant.usage} of the session's own agent. */
        public Turn usage(String model, long inputTokens, long outputTokens) {
            return usage(null, model, inputTokens, outputTokens, 0, 0, 0, 0.0);
        }

        /** An {@code assistant.usage}; a subagent's when {@code parentToolCallId} is not null (laptop check 9b). */
        public Turn usage(String parentToolCallId, String model, long inputTokens, long outputTokens,
                          long cacheReadTokens, long cacheWriteTokens, long reasoningTokens, double cost) {
            return event(EngineEvents.ASSISTANT_USAGE, data("model", model, "inputTokens", inputTokens,
                    "outputTokens", outputTokens, "cacheReadTokens", cacheReadTokens,
                    "cacheWriteTokens", cacheWriteTokens, "reasoningTokens", reasoningTokens, "cost", cost,
                    "parentToolCallId", parentToolCallId));
        }

        /**
         * Starts a subagent: a {@code task} tool call and {@code subagent.started}. The {@code task} call does not go
         * through the gate. Returns the call's ID, which the subagent's events name as {@code parentToolCallId}.
         */
        public String subagent(String agentName, String model) {
            state.check();
            String callId = nextCallId();
            event(EngineEvents.TOOL_START, data("toolCallId", callId, "toolName", "task",
                    "arguments", data("agent_type", agentName, "description", "fake subagent")));
            event(EngineEvents.SUBAGENT_STARTED, data("toolCallId", callId, "agentName", agentName,
                    "agentDisplayName", agentName, "agentDescription", "fake subagent", "model", model));
            return callId;
        }

        /** Ends a subagent: {@code subagent.completed} and its {@code task} call's end. */
        public Turn subagentDone(String toolCallId) {
            event(EngineEvents.SUBAGENT_COMPLETED, data("toolCallId", toolCallId));
            return event(EngineEvents.TOOL_COMPLETE, data("toolCallId", toolCallId, "success", true));
        }

        /** A {@code tool.execution_partial_result}: output of a running call as it arrives (D-060). */
        public Turn partial(String toolCallId, String output) {
            return event(EngineEvents.TOOL_PARTIAL_RESULT, data("toolCallId", toolCallId, "partialOutput", output));
        }

        /** A tool call to script; nothing happens until {@link Tool#run()}. */
        public Tool tool(String toolName) {
            return new Tool(this, toolName);
        }

        /**
         * A permission request on its own: {@code permission.requested}, the gate, a wait for the reply, then
         * {@code permission.completed}. The fields are the request's ({@code fullCommandText}, {@code fileName},
         * {@code url}, {@code intention}, ...).
         */
        public PermissionReply permission(String kind, Map<String, ?> fields) {
            return ask(kind, fields, null);
        }

        // ---- endings ----

        /** {@code session.error}: the turn ends with {@code ERROR}. Does not return. */
        public void fail(String message) {
            event(EngineEvents.SESSION_ERROR, data("errorType", "fake", "message", message));
            throw new TurnEnded(TurnResult.Outcome.ERROR, message);
        }

        /** Waits until the turn is stopped: abort, close, crash, or {@code send}'s timeout. Does not return. */
        public void hang() {
            state.check();
            state.stop.join();
            state.check();
        }

        /** The CLI child exits ({@link FakeCopilotEngine#crash()}): the turn ends with {@code ENGINE_STOPPED}. */
        public void crash() {
            FakeCopilotEngine.this.crash();
            state.check();
        }

        // ---- inside ----

        private String nextCallId() {
            return "call-" + session.id + "-" + session.callCount.incrementAndGet();
        }

        private ToolOutcome runTool(Tool t) {
            state.check();
            String callId = nextCallId();
            ObjectNode args = node(t.arguments);
            event(EngineEvents.TOOL_START, data("toolCallId", callId, "toolName", t.toolName, "arguments", args,
                    "parentToolCallId", t.parent));
            ToolCall call = new ToolCall(session.id, t.agentId != null ? t.agentId : t.parent, t.toolName, args,
                    workingDirectory().toString());
            ToolDecision decision;
            try {
                decision = session.spec.toolGate().decide(call);
                if (decision == null) {
                    decision = ToolDecision.deny("the aisdlc guard failed: it gave no decision");
                }
            } catch (RuntimeException e) {
                problems.add(e);
                decision = ToolDecision.deny("the aisdlc guard failed: " + e.getMessage());
            }
            session.toolCalls.add(call);
            session.decisions.add(decision);
            if (decision.denied()) {
                event(EngineEvents.TOOL_COMPLETE, data("toolCallId", callId, "success", false,
                        "error", data("message", "Denied by preToolUse hook: " + decision.reason()),
                        "parentToolCallId", t.parent));
                return new ToolOutcome(callId, decision, null, false);
            }
            PermissionReply reply = null;
            if (t.askKind != null) {
                reply = ask(t.askKind, t.askFields, callId);
                if (!reply.allowed()) {
                    String why = reply.feedback() != null ? reply.feedback() : reply.kind().toString();
                    event(EngineEvents.TOOL_COMPLETE, data("toolCallId", callId, "success", false,
                            "error", data("message", "Permission denied: " + why), "parentToolCallId", t.parent));
                    return new ToolOutcome(callId, decision, reply, false);
                }
            }
            for (String line : t.outputs) {
                partial(callId, line);
            }
            String failure = t.failure;
            if (t.action != null) {
                try {
                    t.action.run();
                } catch (Exception e) {
                    failure = String.valueOf(e.getMessage());
                }
            }
            if (failure != null) {
                event(EngineEvents.TOOL_COMPLETE, data("toolCallId", callId, "success", false,
                        "error", data("message", failure), "parentToolCallId", t.parent));
            } else {
                event(EngineEvents.TOOL_COMPLETE, data("toolCallId", callId, "success", true,
                        "result", data("content", t.result), "parentToolCallId", t.parent));
            }
            return new ToolOutcome(callId, decision, reply, true);
        }

        private PermissionReply ask(String kind, Map<String, ?> fields, String toolCallId) {
            state.check();
            ObjectNode raw = node(fields);
            raw.put("kind", kind);
            if (toolCallId != null) {
                raw.put("toolCallId", toolCallId);
            }
            String requestId = "perm-" + session.id + "-" + session.requestCount.incrementAndGet();
            PermissionAsk ask = PermissionAsk.of(requestId, session.id, toolCallId, kind, raw);
            event(EngineEvents.PERMISSION_REQUESTED, data("requestId", requestId, "toolCallId", toolCallId,
                    "permissionRequest", raw));
            long t0 = System.nanoTime();
            CompletableFuture<PermissionReply> pending;
            try {
                CompletionStage<PermissionReply> stage = session.spec.permissionGate().ask(ask);
                pending = stage == null ? null : stage.toCompletableFuture();
            } catch (RuntimeException e) {
                problems.add(e);
                pending = null;
            }
            long returned = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
            PermissionReply reply;
            if (pending == null) {
                reply = PermissionReply.reject("the aisdlc permission check failed");
            } else {
                try {
                    CompletableFuture.anyOf(pending, state.stop).join();
                } catch (CompletionException e) {
                    // the gate's stage failed: read below
                }
                state.check();
                try {
                    reply = pending.join();
                } catch (CompletionException | CancellationException e) {
                    problems.add(e);
                    reply = null;
                }
                if (reply == null) {
                    reply = PermissionReply.reject("the aisdlc permission check failed");
                }
            }
            session.permissions.add(new PermissionRecord(ask, reply, returned));
            event(EngineEvents.PERMISSION_COMPLETED, data("requestId", requestId, "toolCallId", toolCallId,
                    "result", data("kind", resultKind(reply), "feedback", reply.feedback())));
            return reply;
        }

        private String resultKind(PermissionReply reply) {
            return switch (reply.kind()) {
                case ALLOW_ONCE -> "approved";
                case REJECT -> "denied-interactively-by-user";
                case USER_NOT_AVAILABLE -> "denied-no-approval-rule-and-could-not-request-from-user";
            };
        }
    }

    /**
     * A scripted tool call. {@link #run()} puts it through the session's {@link ToolGate}; when the gate gives no
     * decision, through the {@link PermissionGate} if {@link #asks} says so; then its partial output, its action and its
     * result. A call that is denied or not allowed does not run its action.
     */
    public final class Tool {

        private final Turn turn;
        private final String toolName;
        private final Map<String, Object> arguments = new LinkedHashMap<>();
        private final List<String> outputs = new ArrayList<>();
        private String parent;
        private String agentId;
        private String askKind;
        private Map<String, ?> askFields;
        private Action action;
        private String result = "";
        private String failure;

        private Tool(Turn turn, String toolName) {
            this.turn = turn;
            this.toolName = Objects.requireNonNull(toolName, "toolName");
        }

        /** The tool's arguments, as the model gave them ({@code command}, {@code path}, ...). */
        public Tool args(Map<String, ?> args) {
            arguments.putAll(args);
            return this;
        }

        public Tool arg(String name, Object value) {
            arguments.put(name, value);
            return this;
        }

        /** Makes it a subagent's call: the subagent's {@code task} call ID ({@link Turn#subagent}). */
        public Tool parent(String parentToolCallId) {
            this.parent = parentToolCallId;
            return this;
        }

        /** The agent ID the gate sees; by default the parent call ID, or null for the session's own agent. */
        public Tool agentId(String id) {
            this.agentId = id;
            return this;
        }

        /** After the gate, the engine asks permission: a request of this kind with these fields. */
        public Tool asks(String kind, Map<String, ?> fields) {
            this.askKind = Objects.requireNonNull(kind, "kind");
            this.askFields = fields;
            return this;
        }

        /** Output lines sent as {@code tool.execution_partial_result} while it runs. */
        public Tool output(String... lines) {
            outputs.addAll(Arrays.asList(lines));
            return this;
        }

        /** What it does when it may run: typically a fake agent's command on the workspace. */
        public Tool does(Action what) {
            this.action = what;
            return this;
        }

        /** The text of a successful result. */
        public Tool result(String text) {
            this.result = text;
            return this;
        }

        /** It runs and fails with this message. */
        public Tool fails(String message) {
            this.failure = message;
            return this;
        }

        public ToolOutcome run() {
            return turn.runTool(this);
        }
    }
}
