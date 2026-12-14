package aisdlc.copilot;

import java.time.Duration;
import java.util.List;

/**
 * The Copilot engine as the UI, the runner and the evals see it (slice 1c, section 5.1). One adapter class per SDK
 * implements it ({@code LegacySdkEngine}, {@code CurrentSdkEngine}); {@link EngineFactory} picks one by {@code ui.sdk}.
 * The test-jar's {@code FakeCopilotEngine} implements it for tests (section 13.1).
 *
 * <p><b>Life cycle.</b> Creating an engine starts nothing. {@link #start()} starts the runtime (the Copilot CLI child, or
 * the in-process engine for {@code mirror}); it is called at the first agent step or status page, not at launch
 * (section 5.3). Every other method needs a started engine. After the CLI child exits, {@code start()} may be called
 * again (the runner's <b>Retry</b>, section 6.5). {@link #close()} is final.
 *
 * <p><b>Threads.</b> Methods may be called from any thread, but never from an engine callback ({@link EngineListener},
 * {@link ToolGate}, {@link PermissionGate}): those run on the engine's threads and must return at once (section 1).
 *
 * <p><b>Errors.</b> Every failure the caller can act on is an {@link EngineException} whose message names the fix.
 */
public interface CopilotEngine extends AutoCloseable {

    /** How long {@link #close()} waits for a clean stop before it force-stops the runtime (section 5.1). */
    Duration STOP_GRACE = Duration.ofSeconds(10);

    /**
     * Starts the runtime and checks it: the SDK checks the protocol here, then the adapter reads the sign-in and the
     * status (section 5.3). Calling it on a started engine starts nothing and returns the status.
     *
     * @return what the engine reports: SDK, engine version, protocol, sign-in
     * @throws EngineException {@code NOT_FOUND}, {@code PROTOCOL}, {@code NOT_SIGNED_IN} or {@code START_FAILED}, with
     *                         the fix in the message; the engine is then not started, and {@code start()} may be tried
     *                         again. {@code STOPPED} after {@link #close()}.
     */
    EngineStatus start();

    /**
     * The status read at the last {@link #start()}; an adapter may refresh it.
     *
     * @throws EngineException {@code STOPPED} when the engine is not started, its CLI child exited, or it was closed
     */
    EngineStatus status();

    /**
     * The IDs of the models the engine offers (for {@code doctor --probe} check 9: the tier models must be among them).
     *
     * @throws EngineException {@code STOPPED} when the engine is not started
     */
    List<String> models();

    /**
     * Opens a new session with every option of the spec (section 5.4) and the spec's agent selected. The listener gets
     * each of the session's events from now on (section 5.5).
     *
     * @throws EngineException {@code AGENT_NOT_FOUND} when the spec's agent is not loaded; {@code STOPPED} when the engine
     *                         is not started; {@code START_FAILED} when the engine refuses the session for another reason
     */
    AgentSession open(SessionSpec spec, EngineListener listener);

    /**
     * Resumes a session the engine kept, supplying every option of the spec again, as a cold resume needs (section 5.6).
     * With {@code continuePendingWork} the engine carries on a turn that was interrupted. The caller then drives the
     * session with {@link AgentSession#send}, as for a new session. The first {@code send} waits for the continued turn
     * to end before its prompt goes, and returns at the end of the prompt's own turn: the continued turn's end never
     * ends it (M9, {@link ContinuedTurn}).
     *
     * @throws EngineException {@code START_FAILED} when the session is unknown or cannot be resumed (the runner then opens
     *                         a new session, section 6.4); {@code AGENT_NOT_FOUND}; {@code STOPPED}
     */
    AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener, boolean continuePendingWork);

    /**
     * Stops the runtime, which ends the CLI child; force-stops it after {@link #STOP_GRACE}. A {@code send} that is
     * waiting returns {@link TurnResult.Outcome#ENGINE_STOPPED}. Sessions are left as they are, so they can be resumed
     * after the next start of the UI (section 8.6). Safe to call more than once, and before {@link #start()}. Never
     * throws.
     */
    @Override
    void close();
}
