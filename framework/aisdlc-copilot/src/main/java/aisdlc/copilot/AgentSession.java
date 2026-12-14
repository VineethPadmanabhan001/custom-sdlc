package aisdlc.copilot;

import java.time.Duration;
import java.util.List;

/**
 * One SDK session: one agent step of the runner (section 6.2), or {@code doctor --probe} check 9's session (section
 * 14.5). Made by {@link CopilotEngine#open} or {@link CopilotEngine#resume}.
 */
public interface AgentSession extends AutoCloseable {

    /** The SDK's session ID. The runner records it with {@code StepEngine.attachSession} (DD-9, O-63). */
    String id();

    /**
     * Sends the prompt and waits for the end of the turn. One turn at a time: the caller's thread blocks, while events go
     * to the session's {@link EngineListener} on the engine's threads. In a session resumed with
     * {@code continuePendingWork}, the first call waits for the continued turn to end before the prompt goes (M9); the
     * timeout, {@link #abort()} and a stopped engine apply to that wait too.
     *
     * <ul>
     *   <li>{@code session.idle}: {@link TurnResult.Outcome#IDLE}, with the last message of the session's own agent
     *       (an {@code assistant.message} without {@code parentToolCallId}).</li>
     *   <li>{@code session.error}: {@code ERROR}, with the error's message.</li>
     *   <li>{@code abort}, after {@link #abort()} or {@link #close()}: {@code ABORTED}.</li>
     *   <li>No end of the turn within {@code timeout}: {@code TIMEOUT}. The session has then already asked the engine to
     *       abort the turn, as {@link #abort()} does, so no agent goes on working unwatched (O-89).</li>
     *   <li>The CLI child exited, or the engine was closed: {@code ENGINE_STOPPED}. Also returned at once when the engine
     *       had stopped before the call.</li>
     * </ul>
     *
     * @throws IllegalStateException when a turn is already running, or the session was closed
     */
    TurnResult send(String prompt, Duration timeout);

    /**
     * Asks the engine to stop the running turn and returns at once; the waiting {@link #send} returns {@code ABORTED}.
     * Does nothing when no turn runs. Safe to call more than once.
     */
    void abort();

    /**
     * The agents the session has loaded, as the engine lists them, in its order and with repeats kept: the qualified
     * name ({@code aisdlc:griller}) when the engine names a plugin, else the name. {@code doctor --probe} check 9 reads it
     * to find the griller and a clash with an installed copy (section 14.5, O-59).
     */
    List<String> agents();

    /**
     * Ends the session: a running turn is aborted first ({@code send} returns {@code ABORTED}); then no more events
     * come. The engine keeps the session's state, so it can be resumed. Safe to call more than once. Never throws.
     */
    @Override
    void close();
}
