package aisdlc.copilot;

/**
 * Decides on each tool call before it runs: the guards as a Java callback (section 7.1; WP32's {@code GuardToolGate}).
 * The adapter registers it as the session's {@code preToolUse} hook.
 *
 * <p>Synchronous and fast: it runs on an engine thread. It returns {@link ToolDecision.Kind#NO_DECISION} for an allowed
 * call, so the engine's permission handler still asks (O-60); there is no "allow".
 *
 * <p><b>It fails closed.</b> When it throws or returns null, the adapter denies the call, with a reason that starts
 * {@code the aisdlc guard failed}, as the file guard does when a hook errors (laptop check 7a).
 */
@FunctionalInterface
public interface ToolGate {

    ToolDecision decide(ToolCall call);
}
