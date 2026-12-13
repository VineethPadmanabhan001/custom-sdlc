package aisdlc.copilot;

import java.util.Objects;

/**
 * A failure of the engine the developer can act on. The message is shown as it is, so it names the fix (sections 5.2,
 * 5.3, 6.5). It never holds a token or the child's environment.
 */
public final class EngineException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** What went wrong (section 5.1). */
    public enum Kind {
        /** No Copilot CLI was found (section 5.2), or no engine adapter answers to {@code ui.sdk}. */
        NOT_FOUND,
        /** The SDK does not accept the protocol the CLI speaks. */
        PROTOCOL,
        /** The CLI is not signed in. */
        NOT_SIGNED_IN,
        /** The runtime could not be started, a session could not be opened or resumed, or a setting is wrong. */
        START_FAILED,
        /** The engine is not started, its CLI child exited, or it was closed. */
        STOPPED,
        /** The selected agent is not loaded. */
        AGENT_NOT_FOUND,
        /** {@code ui.runtime.source: mirror} with {@code ui.sdk: legacy} (section 4, O-58). */
        MIRROR_NEEDS_CURRENT
    }

    private final Kind kind;

    public EngineException(Kind kind, String message) {
        super(message);
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    public EngineException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    public Kind kind() {
        return kind;
    }
}
