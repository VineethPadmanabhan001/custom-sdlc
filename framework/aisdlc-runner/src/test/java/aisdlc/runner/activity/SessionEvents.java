package aisdlc.runner.activity;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Synthetic events in the session-log shape ({@code type}, {@code data}, {@code timestamp}). Never a real log. */
final class SessionEvents {

    static final Instant T0 = Instant.parse("2026-12-13T10:00:00Z");

    private final List<String> lines = new ArrayList<>();

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            if (kv[i + 1] != null) {
                m.put((String) kv[i], kv[i + 1]);
            }
        }
        return m;
    }

    SessionEvents add(String type, int seconds, Map<String, Object> data) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("type", type);
        e.put("data", data);
        e.put("id", "ev-" + (lines.size() + 1));
        e.put("timestamp", T0.plusSeconds(seconds).toString());
        lines.add(Json.compact(e));
        return this;
    }

    SessionEvents start(int s, String sessionId) {
        return add("session.start", s, map("sessionId", sessionId, "copilotVersion", "1.0.96", "selectedModel", "claude-sonnet-5.5"));
    }

    SessionEvents user(int s, String content) {
        return add("user.message", s, map("content", content));
    }

    SessionEvents says(int s, String content, String parent) {
        return add("assistant.message", s, map("content", content, "parentToolCallId", parent));
    }

    SessionEvents tool(int s, String id, String tool, Map<String, Object> args, String parent) {
        return add("tool.execution_start", s, map("toolCallId", id, "toolName", tool, "arguments", args, "parentToolCallId", parent));
    }

    SessionEvents done(int s, String id, String result, String parent) {
        return add("tool.execution_complete", s, map("toolCallId", id, "parentToolCallId", parent, "success", true,
                "result", map("content", result)));
    }

    SessionEvents partial(int s, String id, String text, String parent) {
        return add("tool.execution_partial_result", s, map("toolCallId", id, "partialOutput", text, "parentToolCallId", parent));
    }

    SessionEvents usage(int s, String model, int in, int out, String parent) {
        return add("assistant.usage", s, map("model", model, "inputTokens", in, "outputTokens", out, "parentToolCallId", parent));
    }

    SessionEvents subStarted(int s, String callId, String name, String model, String parent) {
        return add("subagent.started", s, map("toolCallId", callId, "agentName", name, "agentDisplayName", name, "model", model,
                "parentToolCallId", parent));
    }

    SessionEvents idle(int s) {
        return add("session.idle", s, map());
    }

    List<JsonNode> nodes() {
        List<JsonNode> out = new ArrayList<>();
        lines.forEach(l -> out.add(Json.parse(l)));
        return out;
    }

    /** The lines, each ended by a newline. */
    String text() {
        StringBuilder b = new StringBuilder();
        lines.forEach(l -> b.append(l).append('\n'));
        return b.toString();
    }

    List<String> lines() {
        return lines;
    }
}
