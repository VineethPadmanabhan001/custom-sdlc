package aisdlc.copilot;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One tool call as the {@code preToolUse} hook gives it (section 7.1). {@link ToolGate} turns it into the CLI's hook JSON
 * {@code { sessionId, timestamp, cwd, toolName, toolArgs }} and runs 1a's guard rules on it.
 *
 * @param sessionId the session that makes the call
 * @param agentId   the agent that makes it, as the engine names it; null for the session's own agent when the engine
 *                  gives none
 * @param toolName  the tool, such as {@code powershell}, {@code edit}, {@code view}
 * @param toolArgs  the tool's arguments (a JSON object); never null, an empty object when the engine gives none
 * @param cwd       the session's working folder
 */
public record ToolCall(String sessionId, String agentId, String toolName, JsonNode toolArgs, String cwd) {

    public ToolCall {
        if (toolArgs == null || toolArgs.isNull() || toolArgs.isMissingNode()) {
            toolArgs = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        }
    }
}
