package aisdlc.runner;

import aisdlc.copilot.ToolCall;
import aisdlc.copilot.ToolDecision;
import aisdlc.copilot.ToolGate;
import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.guard.GuardDecision;
import aisdlc.guard.GuardRules;
import aisdlc.guard.HookInput;
import aisdlc.guard.RepoContext;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Function;

/**
 * The guards as a Java callback (section 7.1; design 4.4, DD-15 layer 5): the session's {@code preToolUse} hook. Each
 * tool call becomes the CLI's hook JSON {@code { sessionId, timestamp, cwd, toolName, toolArgs }}, is parsed with 1a's
 * {@link HookInput#parse}, and is decided by {@link GuardRules#decide} on the repo's {@code guard.json}, the same rules
 * as the installed file guard.
 *
 * <table>
 *   <caption>The mapping</caption>
 *   <tr><th>{@code GuardRules}</th><th>{@code ToolDecision}</th></tr>
 *   <tr><td>{@code deny(reason)}</td><td>{@code DENY(reason)}</td></tr>
 *   <tr><td>{@code ask(reason)}: a human-only command</td><td>{@code DENY("only the developer may run this; use the
 *       button in the aisdlc UI. " + reason)}</td></tr>
 *   <tr><td>{@code allow}</td><td>{@code NO_DECISION}: never an allow (O-60), so the permission handler still runs</td></tr>
 *   <tr><td>any exception</td><td>{@code DENY("the aisdlc guard failed: ...")}: it fails closed (laptop check 7a)</td></tr>
 * </table>
 *
 * <p>It is synchronous and fast: it reads {@code guard.json} once per call and returns. Thread-safe.
 */
public final class GuardToolGate implements ToolGate {

    /** Put before the guard's reason when it answers {@code ask}: agents cannot run human-only commands in the UI. */
    public static final String HUMAN_ONLY = "only the developer may run this; use the button in the aisdlc UI. ";
    /** The start of the reason when the guard itself failed. */
    public static final String FAILED = "the aisdlc guard failed: ";

    private final Path repoRoot;
    private final Clock clock;
    private final Function<Path, RepoContext> context;

    /**
     * @param repoRoot the repo the sessions work in
     * @param clock    the engine's clock (the run's lease is checked against it)
     */
    public GuardToolGate(Path repoRoot, Clock clock) {
        this(repoRoot, clock, root -> RepoContext.of(root, clock));
    }

    /** For tests: how the repo's guard state is read. */
    GuardToolGate(Path repoRoot, Clock clock, Function<Path, RepoContext> context) {
        this.repoRoot = Objects.requireNonNull(repoRoot, "repoRoot").toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock, "clock");
        this.context = Objects.requireNonNull(context, "context");
    }

    @Override
    public ToolDecision decide(ToolCall call) {
        try {
            HookInput input = HookInput.parse(hookJson(call));
            GuardDecision d = GuardRules.decide(input, context.apply(repoRoot));
            return map(d);
        } catch (RuntimeException | Error e) {
            if (e instanceof VirtualMachineError v) {
                throw v;
            }
            return ToolDecision.deny(FAILED + message(e));
        }
    }

    /** The CLI's hook JSON for a tool call (7.1, step 1). The working folder is the call's, else the repo root. */
    String hookJson(ToolCall call) {
        Objects.requireNonNull(call, "call");
        ObjectNode o = Json.mapper().createObjectNode();
        o.put("sessionId", call.sessionId() == null ? "" : call.sessionId());
        o.put("timestamp", clock.now().toEpochMilli());
        o.put("cwd", call.cwd() == null || call.cwd().isBlank() ? repoRoot.toString() : call.cwd());
        o.put("toolName", call.toolName() == null ? "" : call.toolName());
        o.set("toolArgs", call.toolArgs());
        return Json.compact(o);
    }

    /** The guard's decision as the callback's (7.1, step 3). Null fails closed. */
    public static ToolDecision map(GuardDecision d) {
        if (d == null) {
            return ToolDecision.deny(FAILED + "it gave no decision");
        }
        return switch (d.kind()) {
            case ALLOW -> ToolDecision.noDecision();
            case DENY -> ToolDecision.deny(d.reason());
            case ASK -> ToolDecision.deny(HUMAN_ONLY + (d.reason() == null ? "" : d.reason()));
        };
    }

    private static String message(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m.lines().findFirst().orElse(m).strip();
    }
}
