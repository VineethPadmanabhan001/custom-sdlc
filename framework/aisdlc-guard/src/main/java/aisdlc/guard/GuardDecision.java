package aisdlc.guard;

import aisdlc.core.Json;
import java.util.LinkedHashMap;
import java.util.Map;

/** The answer of the guard to one tool call: allow, deny with a reason, or ask the developer with a reason. */
public record GuardDecision(Kind kind, String reason) {

    public enum Kind {
        ALLOW, DENY, ASK;

        /** The lower-case word used in the CLI's hook output and in the test vectors. */
        public String word() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private static final GuardDecision ALLOW = new GuardDecision(Kind.ALLOW, "");

    public static GuardDecision allow() {
        return ALLOW;
    }

    public static GuardDecision deny(String reason) {
        return new GuardDecision(Kind.DENY, reason);
    }

    public static GuardDecision ask(String reason) {
        return new GuardDecision(Kind.ASK, reason);
    }

    public boolean isAllow() {
        return kind == Kind.ALLOW;
    }

    /**
     * The text the CLI expects on stdout from a {@code preToolUse} hook, on one line:
     * {@code {"permissionDecision":"deny","permissionDecisionReason":"..."}}. Null for allow (an allow prints nothing,
     * so the CLI's own permission prompts still happen).
     */
    public String toHookOutput() {
        if (kind == Kind.ALLOW) {
            return null;
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("permissionDecision", kind.word());
        o.put("permissionDecisionReason", reason);
        return Json.compact(o);
    }
}
