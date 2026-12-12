package aisdlc.watch;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Synthetic events in the shapes of the CLI's {@code events.jsonl} (spec, "Watch"). Never a copy of a real log.
 * Times count seconds from {@link #T0}.
 */
public final class Events {

    public static final Instant T0 = Instant.parse("2026-12-13T10:00:00Z");

    private final List<String> lines = new ArrayList<>();
    private int n;

    public static String ts(int seconds) {
        return T0.plusSeconds(seconds).toString();
    }

    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            if (kv[i + 1] != null) {
                m.put((String) kv[i], kv[i + 1]);
            }
        }
        return m;
    }

    public Events add(String type, int seconds, Map<String, Object> data) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("type", type);
        e.put("data", data);
        e.put("id", "ev-" + (++n));
        e.put("timestamp", ts(seconds));
        e.put("parentId", n > 1 ? "ev-" + (n - 1) : null);
        lines.add(Json.compact(e));
        return this;
    }

    public Events raw(String line) {
        lines.add(line);
        return this;
    }

    public Events start(int s, String sessionId) {
        return add("session.start", s, map("sessionId", sessionId, "copilotVersion", "1.0.96"));
    }

    public Events user(int s, String content) {
        return add("user.message", s, map("content", content));
    }

    public Events says(int s, String content, String parent) {
        return add("assistant.message", s, map("content", content, "parentToolCallId", parent));
    }

    public Events tool(int s, String id, String tool, Map<String, Object> args, String parent) {
        return add("tool.execution_start", s, map("toolCallId", id, "toolName", tool, "arguments", args,
                "parentToolCallId", parent));
    }

    public Events done(int s, String id, String result, String parent) {
        return add("tool.execution_complete", s, map("toolCallId", id, "parentToolCallId", parent, "success", true,
                "result", map("content", result)));
    }

    public Events failed(int s, String id, String error, String parent) {
        return add("tool.execution_complete", s, map("toolCallId", id, "parentToolCallId", parent, "success", false,
                "error", map("message", error)));
    }

    public Events subStarted(int s, String callId, String name, String display, String model, String parent) {
        return add("subagent.started", s, map("toolCallId", callId, "agentName", name, "agentDisplayName", display,
                "agentDescription", "does things", "model", model, "parentToolCallId", parent));
    }

    public Events subCompleted(int s, String callId, String name, Integer total) {
        return add("subagent.completed", s, map("toolCallId", callId, "agentName", name, "totalToolCalls", total));
    }

    public Events subFailed(int s, String callId, String name, String error) {
        return add("subagent.failed", s, map("toolCallId", callId, "agentName", name, "error", error));
    }

    public Events shutdown(int s) {
        return add("session.shutdown", s, map());
    }

    public List<String> lines() {
        return lines;
    }

    /** The lines, each ended by a newline. */
    public String text() {
        StringBuilder b = new StringBuilder();
        lines.forEach(l -> b.append(l).append('\n'));
        return b.toString();
    }

    public List<JsonNode> nodes() {
        List<JsonNode> out = new ArrayList<>();
        lines.forEach(l -> out.add(Json.parse(l)));
        return out;
    }
}
