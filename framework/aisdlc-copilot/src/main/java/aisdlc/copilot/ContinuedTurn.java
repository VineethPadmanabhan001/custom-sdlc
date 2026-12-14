package aisdlc.copilot;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The turn a session resumed with {@code continuePendingWork} carries on by itself (review fix M9). The runner then sends
 * the hand-off prompt; if the prompt's turn ended at the first {@code session.idle}, the continued turn's idle would end
 * it while the agent still works, and the step would be reported too early. So an adapter's {@link AgentSession#send}
 * waits for the continued turn first:
 *
 * <ol>
 *   <li>From the resume, every event of the session goes through {@link #event}. A work event ({@link #WORK}) shows that
 *       a continued turn runs.</li>
 *   <li>{@code send} waits while {@link #waiting()}: for a work event, at most {@link #GRACE} after the first call; once
 *       work showed, until the continued turn ends ({@code session.idle} or {@code session.error}). With no work in that
 *       time, nothing was pending, and the prompt goes at once.</li>
 *   <li>An end of a turn in this phase belongs to the continued turn: it never ends the prompt's turn.</li>
 * </ol>
 *
 * Thread-safe: events come on the engine's threads, {@code send} waits on the caller's.
 */
public final class ContinuedTurn {

    /** How long {@code send} waits for a continued turn to show itself before the prompt goes. */
    public static final Duration GRACE = Duration.ofSeconds(2);

    /** The event types that show an agent at work. */
    public static final Set<String> WORK = Set.of("assistant.turn_start", "assistant.reasoning",
            EngineEvents.ASSISTANT_MESSAGE, EngineEvents.ASSISTANT_USAGE, EngineEvents.TOOL_START,
            EngineEvents.TOOL_PARTIAL_RESULT, EngineEvents.TOOL_COMPLETE, EngineEvents.SUBAGENT_STARTED,
            EngineEvents.PERMISSION_REQUESTED);

    private final Duration grace;
    private final CompletableFuture<String> end = new CompletableFuture<>();
    private volatile boolean on = true;
    private volatile boolean work;
    private volatile long firstWait;

    public ContinuedTurn(Duration grace) {
        this.grace = grace == null || grace.isNegative() ? GRACE : grace;
    }

    /**
     * One event of the session (an engine thread; returns at once).
     *
     * @return true when it ends a turn during this phase: the adapter must not end the prompt's turn with it
     */
    public boolean event(String type) {
        if (!on) {
            return false;
        }
        if (WORK.contains(type)) {
            work = true;
            return false;
        }
        if (!EngineEvents.endsTurn(type)) {
            return false;
        }
        // an idle before any work is the resume's own: the continued turn may still begin
        if (work || EngineEvents.ABORT.equals(type) || EngineEvents.SESSION_SHUTDOWN.equals(type)) {
            finish(type);
        }
        return true;
    }

    /**
     * True while the prompt must wait. The first call starts the grace; once it passed with no work, the phase is over
     * (nothing was pending) and this returns false from then on.
     */
    public boolean waiting() {
        if (!on) {
            return false;
        }
        long now = System.nanoTime();
        if (firstWait == 0) {
            firstWait = now == 0 ? 1 : now;
        }
        if (!work && now - firstWait >= grace.toNanos()) {
            finish(null);
            return false;
        }
        return true;
    }

    /** True once a work event came in this phase. */
    public boolean workSeen() {
        return work;
    }

    /** The event type that ended the continued turn; null while it runs, or when nothing was pending. */
    public String endedBy() {
        return end.getNow(null);
    }

    /** Ends the phase at once (the turn was stopped before any work showed): the prompt does not wait any more. */
    public void cancel() {
        finish(null);
    }

    /** Waits at most {@code nanos} for the continued turn to end. */
    public void awaitEnd(long nanos) {
        try {
            end.get(Math.max(1, nanos), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // the caller looks again
        }
    }

    private void finish(String type) {
        on = false;
        end.complete(type);
    }
}
