package aisdlc.probe.checks;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The lines of a {@code -p --output-format json} run, read as the CLI's events: {@code {"type": ..., "data": {...}}}
 * (the shape of {@code session-state/<id>/events.jsonl}, which {@code aisdlc watch} reads). A line that is not JSON, or
 * was cut by the runner's line limit, is skipped. {@link #readable()} says whether any event was found, so a probe can
 * tell "the subagent did not run" from "the output has a shape this reader does not know".
 */
final class EventLog {

    /** One event. {@code data} is the {@code data} object, or the whole line when it has none. */
    record Event(String type, JsonNode data) {

        String text(String field) {
            JsonNode n = data.get(field);
            return n == null || n.isNull() ? null : n.asText();
        }
    }

    /** A subagent that started: the tool call that started it, its name and the model it ran on (null when not named). */
    record Sub(String callId, String agent, String model) {

        boolean is(String bareName) {
            return agent != null && (agent.equals(bareName) || agent.endsWith(":" + bareName));
        }
    }

    private static final List<String> MODEL_FIELDS = List.of("model", "newModel", "selectedModel", "modelId");

    private final List<Event> events;
    private final String raw;

    private EventLog(List<Event> events, String raw) {
        this.events = events;
        this.raw = raw;
    }

    static EventLog parse(String output) {
        List<Event> events = new ArrayList<>();
        for (String line : (output == null ? "" : output).split("\n")) {
            String l = line.strip();
            if (!l.startsWith("{")) {
                continue;
            }
            try {
                JsonNode n = Json.parse(l);
                String type = n.path("type").asText("");
                if (type.isEmpty()) {
                    continue;
                }
                JsonNode data = n.has("data") && n.get("data").isObject() ? n.get("data") : n;
                events.add(new Event(type, data));
            } catch (RuntimeException e) {
                // not a complete JSON line
            }
        }
        return new EventLog(events, output == null ? "" : output);
    }

    boolean readable() {
        return !events.isEmpty();
    }

    List<Event> events() {
        return events;
    }

    String raw() {
        return raw;
    }

    List<Sub> subagents() {
        List<Sub> out = new ArrayList<>();
        for (Event e : events) {
            if (e.type().equals("subagent.started")) {
                out.add(new Sub(e.text("toolCallId"), e.text("agentName"), e.text("model")));
            }
        }
        return out;
    }

    Optional<Sub> subagent(String bareName) {
        return subagents().stream().filter(s -> s.is(bareName)).findFirst();
    }

    /** Every model ID the events name, in order of appearance. */
    Set<String> models() {
        Set<String> out = new LinkedHashSet<>();
        for (Event e : events) {
            collectModels(e.data(), 0, out);
        }
        return out;
    }

    private static void collectModels(JsonNode n, int depth, Set<String> out) {
        if (n == null || depth > 3) {
            return;
        }
        if (n.isObject()) {
            n.fields().forEachRemaining(f -> {
                if (MODEL_FIELDS.contains(f.getKey()) && f.getValue().isTextual() && !f.getValue().asText().isBlank()) {
                    out.add(f.getValue().asText());
                } else {
                    collectModels(f.getValue(), depth + 1, out);
                }
            });
        } else if (n.isArray()) {
            n.forEach(c -> collectModels(c, depth + 1, out));
        }
    }

    /**
     * What a subagent gave back: the result of the tool call that started it, else the messages it wrote itself. Empty
     * when the output holds neither.
     */
    Optional<String> reply(String callId) {
        if (callId == null) {
            return Optional.empty();
        }
        StringBuilder messages = new StringBuilder();
        for (Event e : events) {
            if (e.type().equals("tool.execution_complete") && callId.equals(e.text("toolCallId"))) {
                String content = nested(e.data(), "result", "content");
                if (content == null) {
                    content = nested(e.data(), "error", "message");
                }
                if (content != null && !content.isBlank()) {
                    return Optional.of(content);
                }
            } else if (e.type().equals("assistant.message") && callId.equals(e.text("parentToolCallId"))) {
                String c = e.text("content");
                if (c != null) {
                    messages.append(c).append('\n');
                }
            }
        }
        return messages.length() == 0 ? Optional.empty() : Optional.of(messages.toString().strip());
    }

    private static String nested(JsonNode n, String a, String b) {
        JsonNode v = n.path(a).path(b);
        if (v.isMissingNode() || v.isNull()) {
            JsonNode direct = n.path(a);
            return direct.isTextual() ? direct.asText() : null;
        }
        return v.isTextual() ? v.asText() : v.toString();
    }
}
