package aisdlc.copilot;

import java.util.Objects;

/**
 * What {@link ToolGate} decided. There is no "allow" (O-60): an allowed call gets {@link Kind#NO_DECISION}, so the
 * adapter returns no hook output and the engine's permission handler still runs. Never the SDK's {@code allow()}, which
 * could approve the call and skip the permission handler.
 *
 * @param kind   {@code NO_DECISION} or {@code DENY}
 * @param reason why it was denied, which the agent sees; null for {@code NO_DECISION}
 */
public record ToolDecision(Kind kind, String reason) {

    /** The decisions a gate can make (section 5.1). */
    public enum Kind {
        /** No decision: the call goes on to the engine's own checks and the permission handler. */
        NO_DECISION,
        /** The call is refused, with the reason. */
        DENY
    }

    private static final ToolDecision NONE = new ToolDecision(Kind.NO_DECISION, null);

    public ToolDecision {
        Objects.requireNonNull(kind, "kind");
        if (kind == Kind.NO_DECISION) {
            reason = null;
        } else if (reason == null || reason.isBlank()) {
            reason = "denied by the aisdlc guard";
        }
    }

    /** An allowed call: no decision. */
    public static ToolDecision noDecision() {
        return NONE;
    }

    /** A refused call. */
    public static ToolDecision deny(String reason) {
        return new ToolDecision(Kind.DENY, reason);
    }

    public boolean denied() {
        return kind == Kind.DENY;
    }
}
