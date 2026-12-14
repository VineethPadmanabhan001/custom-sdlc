package aisdlc.copilot;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The event types of section 5.5 by name, so the adapters, the runner and the fake engine spell them alike. Each event
 * is a JSON object of the session-log shape ({@link EngineListener}).
 */
public final class EngineEvents {

    public static final String SESSION_START = "session.start";
    public static final String SESSION_RESUME = "session.resume";
    /** The turn ended normally. */
    public static final String SESSION_IDLE = "session.idle";
    /** The turn ended with an error. */
    public static final String SESSION_ERROR = "session.error";
    /** The turn was aborted. */
    public static final String ABORT = "abort";
    public static final String SESSION_SHUTDOWN = "session.shutdown";
    public static final String USER_MESSAGE = "user.message";
    public static final String ASSISTANT_MESSAGE = "assistant.message";
    /** Dropped by the adapters (O-88). */
    public static final String ASSISTANT_MESSAGE_DELTA = "assistant.message_delta";
    /** {@code model}, {@code inputTokens}, {@code outputTokens}, {@code cacheReadTokens}, {@code cacheWriteTokens},
     *  {@code reasoningTokens}, {@code cost}, and {@code parentToolCallId} for a subagent (laptop check 9b). */
    public static final String ASSISTANT_USAGE = "assistant.usage";
    public static final String TOOL_START = "tool.execution_start";
    /** {@code toolCallId}, {@code partialOutput}: a shell command's output as it arrives (D-060). */
    public static final String TOOL_PARTIAL_RESULT = "tool.execution_partial_result";
    public static final String TOOL_COMPLETE = "tool.execution_complete";
    public static final String SUBAGENT_STARTED = "subagent.started";
    public static final String SUBAGENT_COMPLETED = "subagent.completed";
    public static final String SUBAGENT_FAILED = "subagent.failed";
    public static final String PERMISSION_REQUESTED = "permission.requested";
    public static final String PERMISSION_COMPLETED = "permission.completed";

    private EngineEvents() {
    }

    /** The event's {@code type}, or an empty string. */
    public static String type(JsonNode event) {
        return event == null ? "" : event.path("type").asText("");
    }

    /** True for the types that end a turn: {@code session.idle}, {@code session.error}, {@code abort}, {@code session.shutdown}. */
    public static boolean endsTurn(String type) {
        return SESSION_IDLE.equals(type) || SESSION_ERROR.equals(type) || ABORT.equals(type)
                || SESSION_SHUTDOWN.equals(type);
    }

    /** True for the types an adapter does not pass on: message deltas (O-88). */
    public static boolean dropped(String type) {
        return ASSISTANT_MESSAGE_DELTA.equals(type);
    }

    /**
     * The premium requests an {@code assistant.usage} event's data counts (B-19, laptop check L4). Every model call
     * carries {@code cost}, the model's multiplier, but only a call the user started is billed: the calls the agent makes
     * in its own tool loop have {@code initiator: "agent"}. Checked on CLI 1.0.96: a batch grilling session made 8 calls,
     * each with {@code cost} 1.0, one of them {@code initiator: "user"}, and the session's own total was 1 premium request.
     * An event with no {@code initiator} (an engine that does not say) counts, as before.
     */
    public static double billedCost(JsonNode data) {
        if (data == null) {
            return 0;
        }
        String initiator = data.path("initiator").asText("");
        return initiator.isEmpty() || "user".equals(initiator) ? data.path("cost").asDouble(0) : 0;
    }

    /** Nano AI units in one AI credit ({@code totalNanoAiu}; B-21). */
    public static final double NANO_AIU_PER_CREDIT = 1e9;

    /**
     * The AI credits an {@code assistant.usage} event's data reports (B-21): {@code copilotUsage.totalNanoAiu} divided by
     * {@link #NANO_AIU_PER_CREDIT}. Since 2026-06-01 Copilot bills tokens as AI credits (one credit is USD 0.01), and
     * every model call is billed, whoever started it. Checked on CLI 1.0.96: the calls' figures add up to the session's
     * own {@code accountingSnapshot.totalNanoAiu} (9 calls, 20.18 credits). Null when the event has no figure (an engine
     * that does not report credits, or a plan still billed in premium requests).
     */
    public static Double credits(JsonNode data) {
        if (data == null) {
            return null;
        }
        JsonNode nano = data.path("copilotUsage").path("totalNanoAiu");
        return nano.isNumber() ? nano.asDouble() / NANO_AIU_PER_CREDIT : null;
    }
}
