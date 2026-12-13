package aisdlc.runner.activity;

import aisdlc.core.Json;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One agent of the live run panel (spec 10.2, 9.5): an agent step's session, or a subagent under it.
 *
 * @param key        {@code <sdk session id>.<agent key>} (the URL form is this, URL-encoded); the session's own agent
 *                   ends in {@code .main}
 * @param label      the short name ({@code griller}), with {@code #2} for a later agent of the same name; the main agent
 *                   of an agent step carries the step's agent, not {@code main}
 * @param name       the qualified name ({@code aisdlc:griller}), or null
 * @param model      the model, or null
 * @param state      {@code running}, {@code done} or {@code failed}
 * @param toolCalls  tool calls so far
 * @param startedAt  ISO-8601 time, or null
 * @param tookMs     time taken (so far, while running), or null
 * @param session    the SDK session ID
 * @param stepId     the engine's step ID of the agent step this session belongs to, or null (never a token)
 */
public record AgentView(String key, String label, String name, String model, String state, int toolCalls,
        String startedAt, Long tookMs, String session, String stepId, long inputTokens, long outputTokens,
        long cacheReadTokens, long cacheWriteTokens, long reasoningTokens) {

    /** The key of {@code agentKey} (an {@code ActivityModel} agent key, empty for the main agent) in a session. */
    public static String keyOf(String sessionId, String agentKey) {
        return sessionId + "." + (agentKey == null || agentKey.isEmpty() ? "main" : agentKey);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("name", name);
        m.put("model", model);
        m.put("state", state);
        m.put("toolCalls", toolCalls);
        m.put("startedAt", startedAt);
        m.put("tookMs", tookMs);
        m.put("session", session);
        m.put("stepId", stepId);
        m.put("inputTokens", inputTokens);
        m.put("outputTokens", outputTokens);
        m.put("cacheReadTokens", cacheReadTokens);
        m.put("cacheWriteTokens", cacheWriteTokens);
        m.put("reasoningTokens", reasoningTokens);
        return m;
    }

    /** One compact JSON line. */
    public String json() {
        return Json.compact(toMap());
    }
}
