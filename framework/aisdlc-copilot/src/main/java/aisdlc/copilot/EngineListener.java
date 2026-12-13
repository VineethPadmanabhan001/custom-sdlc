package aisdlc.copilot;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Receives a session's events (section 5.5), each as one JSON object of the session-log shape, the shape of the CLI's
 * {@code events.jsonl}:
 *
 * <pre>{ "type": "tool.execution_start", "id": "...", "timestamp": "...", "parentId": "...", "data": { ... } }</pre>
 *
 * <p>{@code data} uses the field names of the log ({@code toolCallId}, {@code toolName}, {@code arguments},
 * {@code parentToolCallId}, {@code agentName}, {@code model}, {@code success}), so 1a's {@code ActivityModel} folds both
 * (D-060). {@link EngineEvents} names the types the runner uses. {@code assistant.message_delta} never arrives (O-88).
 *
 * <p>Called on an engine thread, in the order the engine sent the events. It must return at once and must not throw;
 * an adapter drops an exception and goes on.
 */
@FunctionalInterface
public interface EngineListener {

    /** One event of the session {@code sessionId}. */
    void event(String sessionId, JsonNode event);
}
