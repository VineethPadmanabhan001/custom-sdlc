package aisdlc.runner.activity;

import aisdlc.core.Clock;
import aisdlc.watch.ActivityModel;
import aisdlc.watch.Agent;
import aisdlc.watch.Item;
import aisdlc.watch.SessionFinder;
import aisdlc.watch.SessionLog;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * The live activity of one feature run (spec 10.2). It keeps:
 * <ul>
 *   <li>one {@link ActivityModel} per SDK session, a <em>track</em>, fed the session events the engine delivers;</li>
 *   <li>the run's items in a ring buffer of {@code ui.activity.items}, each with a sequence number (the SSE {@code id});</li>
 *   <li>for each tool call, the last {@code ui.activity.outputLines} lines of its output.</li>
 * </ul>
 * Output lines ({@code tool.output}) and usage events are not in the run's stream: they go to the listeners'
 * {@link Listener#output} and {@link Listener#usage}, and to {@link #agentItems} for one agent's own stream. All items
 * share one counter, so one {@code Last-Event-ID} serves every stream.
 *
 * <p>Thread safety: one lock. {@link #event} may be called from any thread; listeners are called with the lock held,
 * in order, and must return at once (queue the SSE write).
 *
 * <p>Secrets: {@link #addSecret} registers text (a step token) that is replaced by {@code ***} in every view. The
 * runner never puts a token into an event, so this is a second line of defence.
 */
public final class RunActivity {

    public static final int DEFAULT_ITEMS = 2000;
    public static final int DEFAULT_OUTPUT_LINES = 500;
    /** Output is kept for the most recent tool calls only, so memory stays bounded. */
    static final int MAX_OUTPUT_CALLS = 100;
    private static final String REDACTED = "***";

    /** Gets what happens in the run. Methods are called under the run's lock: return at once. */
    public interface Listener {

        /** An item of the run's stream (not output, not usage). */
        void item(ItemView item);

        /** The agent list, after anything that changes it (a new track or subagent, a tool call, an end). */
        default void agents(List<AgentView> agents) {
        }

        /** One line of a running tool call's output. */
        default void output(ItemView line) {
        }

        /** An agent's totals after a usage event. */
        default void usage(AgentView agent) {
        }
    }

    private static final class Track {
        final String sessionId;
        String agentName;
        String label = Agent.MAIN;
        String stepId;
        final ActivityModel model;
        Supplier<List<Agent>> agents;
        final Instant openedAt;
        Instant finishedAt;
        boolean finished;
        boolean failed;
        int events;

        Track(String sessionId, ActivityModel model, Instant openedAt) {
            this.sessionId = sessionId;
            this.model = model;
            this.openedAt = openedAt;
            this.agents = model == null ? List::of : model::agents;
        }

        void identify(String agentName, String stepId) {
            if (agentName != null && !agentName.isBlank()) {
                this.agentName = agentName;
                this.label = Agent.shortName(agentName);
            }
            if (stepId != null && !stepId.isBlank()) {
                this.stepId = stepId;
            }
        }
    }

    private final Object lock = new Object();
    private final String feature;
    private final int maxItems;
    private final int outputLines;
    private final Clock clock;
    private final Map<String, Track> tracks = new LinkedHashMap<>();
    private final Deque<ItemView> ring = new ArrayDeque<>();
    private final Map<String, Deque<ItemView>> outputs = new LinkedHashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final List<String> secrets = new CopyOnWriteArrayList<>();
    private long seq;

    /**
     * @param feature     the feature the run belongs to (for the caller's use; may be null)
     * @param maxItems    {@code ui.activity.items}
     * @param outputLines {@code ui.activity.outputLines}
     */
    public RunActivity(String feature, int maxItems, int outputLines, Clock clock) {
        this.feature = feature;
        this.maxItems = Math.max(1, maxItems);
        this.outputLines = Math.max(1, outputLines);
        this.clock = clock;
    }

    public RunActivity(String feature, Clock clock) {
        this(feature, DEFAULT_ITEMS, DEFAULT_OUTPUT_LINES, clock);
    }

    public String feature() {
        return feature;
    }

    /** Text to hide in every view from now on (a step token). Blank text is ignored. */
    public void addSecret(String secret) {
        if (secret != null && !secret.isBlank()) {
            secrets.add(secret);
        }
    }

    // ---- tracks ----

    /**
     * Opens the track of an agent step's SDK session, or updates it. The session's own agent is then labelled with
     * the step's agent ({@code aisdlc:griller} gives {@code griller}), not {@code main}.
     *
     * @param agentName the step's agent, qualified or short; null keeps {@code main}
     * @param stepId    the engine's step ID (never the token); may be null
     */
    public void openTrack(String sessionId, String agentName, String stepId) {
        openTrack(sessionId, agentName, stepId, null);
    }

    /** As {@link #openTrack(String, String, String)}, with the session's working folder for relative paths. */
    public void openTrack(String sessionId, String agentName, String stepId, String cwd) {
        synchronized (lock) {
            Track t = tracks.get(sessionId);
            if (t == null) {
                t = new Track(sessionId, new ActivityModel(cwd), clock.now());
                tracks.put(sessionId, t);
            }
            t.identify(agentName, stepId);
            fireAgents();
        }
    }

    /**
     * Opens a track whose items come from somewhere else than session events (the hook feed of a terminal session);
     * its items go in through {@link #acceptItems}.
     */
    void openExternalTrack(String sessionId, Supplier<List<Agent>> agents) {
        synchronized (lock) {
            Track t = new Track(sessionId, null, clock.now());
            t.agents = agents;
            tracks.put(sessionId, t);
        }
    }

    /**
     * The agent step's turn has ended. The track's own agent shows {@code done}, or {@code failed} when {@code ok} is
     * false.
     */
    public void endTrack(String sessionId, boolean ok) {
        synchronized (lock) {
            Track t = trackFor(sessionId);
            if (!t.finished) {
                t.finished = true;
                t.finishedAt = clock.now();
            }
            t.failed = !ok;
            fireAgents();
        }
    }

    /**
     * Rebuilds a track after a UI restart from the CLI child's {@code session-state/<id>/events.jsonl} (O-80).
     *
     * @return the number of events folded, or -1 when there is no such log (the caller shows a note)
     */
    public int rebuild(SessionFinder finder, String sessionId, String agentName, String stepId) {
        Optional<SessionFinder.Session> s = finder.byId(sessionId);
        return s.map(x -> rebuild(sessionId, agentName, stepId, x.events(), x.cwd())).orElse(-1);
    }

    /** As above, from a given log. A track that has folded events already is left as it is. */
    public int rebuild(String sessionId, String agentName, String stepId, Path eventsJsonl, String cwd) {
        if (eventsJsonl == null || !Files.isRegularFile(eventsJsonl)) {
            return -1;
        }
        List<JsonNode> events = SessionLog.readAll(eventsJsonl);
        synchronized (lock) {
            Track t = tracks.get(sessionId);
            if (t == null) {
                openTrack(sessionId, agentName, stepId, cwd);
                t = tracks.get(sessionId);
            } else {
                t.identify(agentName, stepId);
            }
            if (t.events > 0 || t.model == null) {
                return 0;
            }
            for (JsonNode e : events) {
                fold(t, e);
            }
            fireAgents();
            return events.size();
        }
    }

    // ---- events in ----

    /**
     * Folds one session event (the session-log shape) into the session's track. This is the shape of
     * {@code EngineListener.event}, so {@code runActivity::event} can be handed to the engine as it is. A session not
     * opened yet gets a track labelled {@code main}.
     *
     * @return the views of the items the event made (often none)
     */
    public List<ItemView> event(String sessionId, JsonNode event) {
        synchronized (lock) {
            Track t = trackFor(sessionId);
            if (t.model == null) {
                return List.of();
            }
            List<ItemView> out = fold(t, event);
            fireAgentsIfChanged(out);
            return out;
        }
    }

    /** Items made elsewhere (the hook feed) for a track opened with {@link #openExternalTrack}. */
    List<ItemView> acceptItems(String sessionId, List<Item> items) {
        synchronized (lock) {
            Track t = tracks.get(sessionId);
            if (t == null) {
                return List.of();
            }
            List<ItemView> out = publish(t, items);
            fireAgentsIfChanged(out);
            return out;
        }
    }

    private List<ItemView> fold(Track t, JsonNode event) {
        t.events++;
        return publish(t, t.model.accept(event));
    }

    private Track trackFor(String sessionId) {
        Track t = tracks.get(sessionId);
        if (t == null) {
            t = new Track(sessionId, new ActivityModel(null), clock.now());
            tracks.put(sessionId, t);
        }
        return t;
    }

    private List<ItemView> publish(Track t, List<Item> items) {
        List<ItemView> out = new ArrayList<>(items.size());
        for (Item item : items) {
            ItemView v = view(t, item);
            out.add(v);
            if (v.isOutput()) {
                storeOutput(t.sessionId, v);
                for (Listener l : listeners) {
                    l.output(v);
                }
            } else if (item.kind() == Item.Kind.USAGE) {
                AgentView a = agentView(t, item.agent(), clock.now());
                for (Listener l : listeners) {
                    l.usage(a);
                }
            } else {
                ring.addLast(v);
                while (ring.size() > maxItems) {
                    ring.removeFirst();
                }
                for (Listener l : listeners) {
                    l.item(v);
                }
            }
        }
        return out;
    }

    private ItemView view(Track t, Item item) {
        Agent a = item.agent();
        String label = a == null || a.isMain() ? t.label : a.label();
        Instant time = item.time() != null ? item.time() : clock.now();
        return new ItemView(++seq, time.toString(), AgentView.keyOf(t.sessionId, a == null ? "" : a.key()), label,
                item.kind().word(), item.tool(), clean(item.summary()), item.ok(), clean(item.detail()),
                item.durationMillis());
    }

    private String clean(String s) {
        if (s == null) {
            return null;
        }
        String out = s;
        for (String secret : secrets) {
            out = out.replace(secret, REDACTED);
        }
        return out;
    }

    private void storeOutput(String sessionId, ItemView v) {
        String callKey = sessionId + "|" + v.detail();
        Deque<ItemView> lines = outputs.remove(callKey);
        if (lines == null) {
            lines = new ArrayDeque<>();
        }
        outputs.put(callKey, lines); // most recently used last
        lines.addLast(v);
        while (lines.size() > outputLines) {
            lines.removeFirst();
        }
        while (outputs.size() > MAX_OUTPUT_CALLS) {
            outputs.remove(outputs.keySet().iterator().next());
        }
    }

    private void fireAgentsIfChanged(List<ItemView> made) {
        for (ItemView v : made) {
            if (!v.isOutput() && !"message".equals(v.kind()) && !"prompt".equals(v.kind())
                    && !"tool.done".equals(v.kind()) && !"build.line".equals(v.kind())) {
                fireAgents();
                return;
            }
        }
    }

    private void fireAgents() {
        if (listeners.isEmpty()) {
            return;
        }
        List<AgentView> now = agents();
        for (Listener l : listeners) {
            l.agents(now);
        }
    }

    // ---- reading ----

    /**
     * Every agent of the run: the newest track first; in a track, the session's own agent, then its subagents in the
     * order they started.
     */
    public List<AgentView> agents() {
        synchronized (lock) {
            Instant now = clock.now();
            List<Track> newestFirst = new ArrayList<>(tracks.values());
            Collections.reverse(newestFirst);
            List<AgentView> out = new ArrayList<>();
            for (Track t : newestFirst) {
                for (Agent a : t.agents.get()) {
                    out.add(agentView(t, a, now));
                }
            }
            return out;
        }
    }

    public Optional<AgentView> agent(String key) {
        return agents().stream().filter(a -> a.key().equals(key)).findFirst();
    }

    private AgentView agentView(Track t, Agent a, Instant now) {
        boolean main = a == null || a.isMain();
        Agent agent = a == null ? (t.model != null ? t.model.main() : null) : a;
        String state;
        Instant until = t.finished ? t.finishedAt : now;
        if (main) {
            state = t.failed ? "failed" : t.finished || t.model != null && t.model.ended() ? "done"
                    : agent != null ? agent.state().word() : "running";
        } else {
            state = agent.state().word();
        }
        Instant start = agent != null && agent.startedAt() != null ? agent.startedAt() : main ? t.openedAt : null;
        Long took = null;
        if (agent != null && start != null) {
            Duration d = agent.startedAt() != null ? agent.elapsed(until) : tookFrom(start, until, agent);
            took = d == null ? null : d.toMillis();
        }
        return new AgentView(AgentView.keyOf(t.sessionId, main ? "" : agent.key()),
                main ? t.label : agent.label(), main ? t.agentName : agent.name(), agent == null ? null : agent.model(),
                state, agent == null ? 0 : agent.toolCalls(), start == null ? null : start.toString(), took,
                t.sessionId, t.stepId, agent == null ? 0 : agent.inputTokens(), agent == null ? 0 : agent.outputTokens(),
                agent == null ? 0 : agent.cacheReadTokens(), agent == null ? 0 : agent.cacheWriteTokens(),
                agent == null ? 0 : agent.reasoningTokens());
    }

    private static Duration tookFrom(Instant start, Instant until, Agent agent) {
        Instant end = agent.endedAt() != null ? agent.endedAt() : until;
        return end == null || end.isBefore(start) ? null : Duration.between(start, end);
    }

    /** The newest sequence number given, or 0. */
    public long lastSeq() {
        synchronized (lock) {
            return seq;
        }
    }

    /** The run's items with a sequence number above {@code afterSeq}, oldest first: what a reconnect with {@code Last-Event-ID} gets. */
    public List<ItemView> items(long afterSeq) {
        synchronized (lock) {
            List<ItemView> out = new ArrayList<>();
            for (ItemView v : ring) {
                if (v.seq() > afterSeq) {
                    out.add(v);
                }
            }
            return out;
        }
    }

    /** The last {@code n} items of the run (the page without JavaScript shows 200). */
    public List<ItemView> snapshot(int n) {
        synchronized (lock) {
            List<ItemView> all = new ArrayList<>(ring);
            return all.subList(Math.max(0, all.size() - Math.max(0, n)), all.size());
        }
    }

    /**
     * One agent's own stream after {@code afterSeq}, oldest first: its items and the output lines of its tool calls
     * (kind {@code tool.output}, {@code detail} the call's ID). {@code agentKey} is {@link AgentView#key()}.
     */
    public List<ItemView> agentItems(String agentKey, long afterSeq) {
        synchronized (lock) {
            List<ItemView> out = new ArrayList<>();
            for (ItemView v : ring) {
                if (v.seq() > afterSeq && v.agentKey().equals(agentKey)) {
                    out.add(v);
                }
            }
            for (Deque<ItemView> lines : outputs.values()) {
                for (ItemView v : lines) {
                    if (v.seq() > afterSeq && v.agentKey().equals(agentKey)) {
                        out.add(v);
                    }
                }
            }
            out.sort(Comparator.comparingLong(ItemView::seq));
            return out;
        }
    }

    /** The kept output lines of one tool call, oldest first. */
    public List<ItemView> outputOf(String sessionId, String toolCallId) {
        synchronized (lock) {
            Deque<ItemView> lines = outputs.get(sessionId + "|" + toolCallId);
            return lines == null ? List.of() : new ArrayList<>(lines);
        }
    }

    // ---- listeners ----

    /**
     * Registers a listener for the whole run. The items after {@code afterSeq} still in the buffer come first, then
     * the agent list, then everything new, with nothing lost between (the lock is held).
     */
    public Subscription subscribe(long afterSeq, Listener listener) {
        synchronized (lock) {
            for (ItemView v : items(afterSeq)) {
                listener.item(v);
            }
            listener.agents(agents());
            listeners.add(listener);
        }
        return () -> listeners.remove(listener);
    }

    /**
     * Registers a listener for one agent ({@link AgentView#key()}): its items and its tool calls' output lines, after
     * {@code afterSeq} first, then what is new. Agent and usage events are passed on for that agent's track only.
     */
    public Subscription subscribeAgent(String agentKey, long afterSeq, Listener listener) {
        Listener filtered = new Listener() {
            @Override
            public void item(ItemView item) {
                if (item.agentKey().equals(agentKey)) {
                    listener.item(item);
                }
            }

            @Override
            public void agents(List<AgentView> agents) {
                listener.agents(agents.stream().filter(a -> a.key().equals(agentKey)).toList());
            }

            @Override
            public void output(ItemView line) {
                if (line.agentKey().equals(agentKey)) {
                    listener.output(line);
                }
            }

            @Override
            public void usage(AgentView agent) {
                if (agent.key().equals(agentKey)) {
                    listener.usage(agent);
                }
            }
        };
        synchronized (lock) {
            for (ItemView v : agentItems(agentKey, afterSeq)) {
                if (v.isOutput()) {
                    listener.output(v);
                } else {
                    listener.item(v);
                }
            }
            filtered.agents(agents());
            listeners.add(filtered);
        }
        return () -> listeners.remove(filtered);
    }
}
