package aisdlc.runner.activity;

import aisdlc.core.Clock;
import aisdlc.watch.HookFeed;
import aisdlc.watch.SessionFinder;
import aisdlc.watch.SessionLog;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;

/**
 * Follows one terminal session (D-060, spec 10.3): its {@code events.jsonl}, read with {@link SessionLog#poll()} every
 * 500 ms into one {@code ActivityModel}, as {@code aisdlc watch} does; or, when there is no session log or
 * {@code watch.source} is {@code hooks}, the guard's hook feed, with a note saying so.
 *
 * <p>The feed polls only while someone is subscribed. The model keeps its place between subscribers, so a page that
 * comes back later gets the buffer and then what was written since. Read-only: nothing under the Copilot folder, or
 * anywhere else, is written. The log keeps a command's output only at its end, so a terminal session has no partial
 * output (D-060).
 */
public final class TerminalFeed implements AutoCloseable {

    /** How often the log is read while subscribed (spec 10.3). */
    public static final long POLL_MILLIS = 500;

    /** Where the items come from. */
    public enum Source {
        SESSION_LOG("session-log"), HOOKS("hooks");

        private final String word;

        Source(String word) {
            this.word = word;
        }

        public String word() {
            return word;
        }
    }

    private final Source source;
    private final String note;
    private final String sessionId;
    private final RunActivity activity;
    private final PollGate gate;
    private final Object pollLock = new Object();
    private final SessionLog log;
    private final HookFeed hooks;

    private TerminalFeed(Source source, String note, String sessionId, RunActivity activity, SessionLog log,
            HookFeed hooks, PollScheduler scheduler) {
        this.source = source;
        this.note = note;
        this.sessionId = sessionId;
        this.activity = activity;
        this.log = log;
        this.hooks = hooks;
        this.gate = new PollGate(scheduler, POLL_MILLIS, this::pollNow);
    }

    /** Follows a session found by {@code SessionFinder}. */
    public static TerminalFeed session(SessionFinder.Session session, int items, Clock clock, PollScheduler scheduler) {
        RunActivity activity = new RunActivity(null, items, RunActivity.DEFAULT_OUTPUT_LINES, clock);
        activity.openTrack(session.id(), null, null, session.cwd());
        return new TerminalFeed(Source.SESSION_LOG, null, session.id(), activity, new SessionLog(session.events()), null,
                scheduler);
    }

    /** Follows a session's log file by path (a session ID names the track). */
    public static TerminalFeed session(String sessionId, Path events, String cwd, int items, Clock clock,
            PollScheduler scheduler) {
        RunActivity activity = new RunActivity(null, items, RunActivity.DEFAULT_OUTPUT_LINES, clock);
        activity.openTrack(sessionId, null, null, cwd);
        return new TerminalFeed(Source.SESSION_LOG, null, sessionId, activity, new SessionLog(events), null, scheduler);
    }

    /**
     * Follows the hook feed of a repo instead (the fallback of 10.3). The note says why, for the page to show.
     *
     * @param why a short reason, such as {@code "watch.source is hooks"} or {@code "no session log was found"}
     */
    public static TerminalFeed hooks(Path repoRoot, String why, int items, Clock clock, PollScheduler scheduler) {
        RunActivity activity = new RunActivity(null, items, RunActivity.DEFAULT_OUTPUT_LINES, clock);
        HookFeed feed = new HookFeed(repoRoot);
        String id = "hooks";
        activity.openExternalTrack(id, feed::agents);
        return new TerminalFeed(Source.HOOKS, "Showing the guard's hook feed, which has less detail than the session log"
                + (why == null || why.isBlank() ? "" : " (" + why + ")") + ".", id, activity, null, feed, scheduler);
    }

    public Source source() {
        return source;
    }

    /** A sentence for the page when the hook feed is shown; null for a session log. */
    public String note() {
        return note;
    }

    /** The track's session ID ({@code hooks} for the hook feed). */
    public String sessionId() {
        return sessionId;
    }

    /** The items, agents and replay, for snapshots and the page without JavaScript. */
    public RunActivity activity() {
        return activity;
    }

    /** Reads what was appended since the last read, now. Safe to call from any thread. */
    public void pollNow() {
        synchronized (pollLock) {
            if (log != null) {
                for (JsonNode e : log.poll().events()) {
                    activity.event(sessionId, e);
                }
            } else {
                activity.acceptItems(sessionId, hooks.poll());
            }
        }
    }

    /**
     * Subscribes to the run's stream. The first subscriber starts the polling; the file is read at once so the
     * subscriber gets the history first.
     */
    public Subscription subscribe(long afterSeq, RunActivity.Listener listener) {
        return counted(() -> activity.subscribe(afterSeq, listener));
    }

    /** Subscribes to one agent's stream ({@link AgentView#key()}). */
    public Subscription subscribeAgent(String agentKey, long afterSeq, RunActivity.Listener listener) {
        return counted(() -> activity.subscribeAgent(agentKey, afterSeq, listener));
    }

    private Subscription counted(java.util.function.Supplier<Subscription> subscribe) {
        gate.acquire();
        Subscription inner;
        try {
            pollNow();
            inner = subscribe.get();
        } catch (RuntimeException e) {
            gate.release();
            throw e;
        }
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        return () -> {
            if (closed.compareAndSet(false, true)) {
                inner.close();
                gate.release();
            }
        };
    }

    /** True while the poll is scheduled, that is while there is a subscriber. */
    public boolean polling() {
        return gate.running();
    }

    public int subscribers() {
        return gate.holders();
    }

    /** Stops the polling whatever the subscribers do. */
    @Override
    public void close() {
        while (gate.holders() > 0) {
            gate.release();
        }
    }
}
