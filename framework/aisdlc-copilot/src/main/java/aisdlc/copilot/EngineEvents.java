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
}
