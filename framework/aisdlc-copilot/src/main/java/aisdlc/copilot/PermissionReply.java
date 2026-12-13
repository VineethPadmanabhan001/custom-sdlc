package aisdlc.copilot;

import java.util.Objects;

/**
 * The answer to a {@link PermissionAsk} (section 7.2). There is no "approve for the session": "allow for the rest of
 * this run" is the runner's memory (section 7.3), and each later request still comes here as {@code ALLOW_ONCE}.
 *
 * @param kind     the answer
 * @param feedback the developer's reason for a {@code REJECT}, which the agent sees; may be null
 */
public record PermissionReply(Kind kind, String feedback) {

    /** The answers the engine is given (section 5.1). */
    public enum Kind {
        /** This one request. */
        ALLOW_ONCE,
        /** Refused, with the feedback. */
        REJECT,
        /** Nobody can answer: the UI is shutting down (O-66). */
        USER_NOT_AVAILABLE
    }

    public PermissionReply {
        Objects.requireNonNull(kind, "kind");
    }

    public static PermissionReply allowOnce() {
        return new PermissionReply(Kind.ALLOW_ONCE, null);
    }

    public static PermissionReply reject(String feedback) {
        return new PermissionReply(Kind.REJECT, feedback);
    }

    public static PermissionReply userNotAvailable() {
        return new PermissionReply(Kind.USER_NOT_AVAILABLE, null);
    }

    public boolean allowed() {
        return kind == Kind.ALLOW_ONCE;
    }
}
