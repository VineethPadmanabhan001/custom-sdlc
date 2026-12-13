package aisdlc.evals.sdk;

import aisdlc.copilot.AgentSession;
import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.EngineEvents;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.EngineStatus;
import aisdlc.copilot.SessionSpec;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The budget of an SDK eval run (design section 6, "Budget"; spec 12.1): {@code --max-sessions} and {@code --max-cost}.
 * {@link #wrap} puts the limits around the engine the runner uses.
 *
 * <ul>
 *   <li><b>{@code --max-sessions n}</b>: a session that would be the {@code n+1}th is not opened. The runner then shows an
 *       engine problem naming the limit, and the run ends there.</li>
 *   <li><b>{@code --max-cost x}</b>: the {@code cost} of every {@code assistant.usage} event is summed. When the sum passes
 *       {@code x}, the running turn is aborted (from another thread: engine callbacks never call the engine), and no
 *       further session is opened.</li>
 * </ul>
 *
 * 0 means no limit. {@link #stoppedBy()} says which limit ended the run, or null.
 */
public final class RunLimits {

    private final int maxSessions;
    private final double maxCost;
    private int sessions;
    private double cost;
    private String stoppedBy;

    public RunLimits(int maxSessions, double maxCost) {
        this.maxSessions = Math.max(0, maxSessions);
        this.maxCost = Math.max(0, maxCost);
    }

    /** No limits. */
    public static RunLimits none() {
        return new RunLimits(0, 0);
    }

    /** The sessions opened or resumed so far. */
    public synchronized int sessions() {
        return sessions;
    }

    /** The reported cost so far, summed over every session's {@code assistant.usage} events. */
    public synchronized double cost() {
        return cost;
    }

    /** {@code max-sessions} or {@code max-cost} when a limit stopped the run; else null. */
    public synchronized String stoppedBy() {
        return stoppedBy;
    }

    /** The engine, with these limits applied to its sessions. */
    public CopilotEngine wrap(CopilotEngine inner) {
        return new Limited(inner);
    }

    private synchronized void admit() {
        if (maxCost > 0 && cost > maxCost) {
            stoppedBy = "max-cost";
            throw new EngineException(EngineException.Kind.START_FAILED, "the eval stopped: the reported cost "
                    + format(cost) + " passed --max-cost " + format(maxCost) + ", so no further session is opened");
        }
        if (maxSessions > 0 && sessions >= maxSessions) {
            stoppedBy = "max-sessions";
            throw new EngineException(EngineException.Kind.START_FAILED, "the eval stopped: " + sessions
                    + " session(s) were opened, and --max-sessions is " + maxSessions);
        }
        sessions++;
    }

    /** Adds the event's cost; true when the sum has just passed the cap. */
    private synchronized boolean add(JsonNode event) {
        if (!EngineEvents.ASSISTANT_USAGE.equals(EngineEvents.type(event))) {
            return false;
        }
        cost += EngineEvents.billedCost(event.path("data")); // B-19: premium requests, not every call's multiplier
        if (maxCost > 0 && cost > maxCost) {
            stoppedBy = "max-cost";
            return true;
        }
        return false;
    }

    private static String format(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private final class Limited implements CopilotEngine {

        private final CopilotEngine inner;

        Limited(CopilotEngine inner) {
            this.inner = inner;
        }

        @Override
        public EngineStatus start() {
            return inner.start();
        }

        @Override
        public EngineStatus status() {
            return inner.status();
        }

        @Override
        public List<String> models() {
            return inner.models();
        }

        @Override
        public AgentSession open(SessionSpec spec, EngineListener listener) {
            admit();
            AtomicReference<AgentSession> session = new AtomicReference<>();
            AgentSession s = inner.open(spec, counting(listener, session));
            session.set(s);
            return s;
        }

        @Override
        public AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener, boolean continuePendingWork) {
            admit();
            AtomicReference<AgentSession> session = new AtomicReference<>();
            AgentSession s = inner.resume(sessionId, spec, counting(listener, session), continuePendingWork);
            session.set(s);
            return s;
        }

        @Override
        public void close() {
            inner.close();
        }
    }

    private EngineListener counting(EngineListener next, AtomicReference<AgentSession> session) {
        return (id, event) -> {
            boolean over;
            try {
                over = add(event);
            } catch (RuntimeException e) {
                over = false;
            }
            if (over) {
                Thread t = new Thread(() -> {
                    AgentSession s = session.get();
                    if (s != null) {
                        s.abort();
                    }
                }, "aisdlc-eval-max-cost");
                t.setDaemon(true);
                t.start();
            }
            next.event(id, event);
        };
    }
}
