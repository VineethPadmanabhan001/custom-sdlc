package aisdlc.probe;

import aisdlc.core.Json;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builds the lines of a {@code -p --output-format json} output, in the shape of the CLI's event log (synthetic). */
public final class Jsonl {

    private final StringBuilder b = new StringBuilder();

    private Jsonl add(String type, Map<String, Object> data) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("type", type);
        e.put("data", data);
        b.append(Json.compact(e)).append('\n');
        return this;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            if (kv[i + 1] != null) {
                m.put((String) kv[i], kv[i + 1]);
            }
        }
        return m;
    }

    public Jsonl user(String content) {
        return add("user.message", map("content", content));
    }

    public Jsonl sub(String callId, String agent, String model) {
        return add("subagent.started", map("toolCallId", callId, "agentName", agent, "model", model));
    }

    public Jsonl subDone(String callId, String reply) {
        return add("tool.execution_complete", map("toolCallId", callId, "success", true, "result", map("content", reply)));
    }

    public Jsonl said(String content) {
        return add("assistant.message", map("content", content));
    }

    public Jsonl model(String model) {
        return add("session.model_change", map("newModel", model));
    }

    public String text() {
        return b.toString();
    }
}
