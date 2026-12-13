package aisdlc.watch;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Folds the events of one session log ({@code events.jsonl}) into agents and items (D-060). Free of terminal concerns:
 * the UI of slice 1c can use it as it is.
 *
 * <p>Grouping: {@code subagent.started} names a subagent, keyed by its {@code toolCallId} (the {@code task} call that
 * started it). Every tool call, message and approval whose {@code data.parentToolCallId} is that key belongs to it;
 * nested subagents follow the same rule; events without a parent belong to the main session. Unknown event types
 * and fields are ignored.
 */
public final class ActivityModel {

    /** Output lines are cut to this many characters (spec 10.1). */
    public static final int OUTPUT_LINE = 400;

    private record Call(String tool, String summary, Agent agent, Instant startedAt) {
    }

    private final Agent main;
    private final Map<String, Agent> subagents = new LinkedHashMap<>();
    private final Map<String, Call> calls = new HashMap<>();
    private final Map<String, Integer> labelUse = new HashMap<>();
    private String cwd;
    private String sessionId;
    private String copilotVersion;
    private Instant firstTime;
    private Instant lastTime;
    private boolean ended;
    private boolean idle;
    private int turns;

    /** @param cwd the session's working folder (from {@code workspace.yaml}), for relative paths; may be null */
    public ActivityModel(String cwd) {
        this.cwd = cwd;
        this.main = Agent.main(null);
        labelUse.put(Agent.MAIN, 1);
    }

    /** Folds events in order and returns the items they make. */
    public List<Item> acceptAll(List<JsonNode> events) {
        List<Item> out = new ArrayList<>();
        for (JsonNode e : events) {
            out.addAll(accept(e));
        }
        return out;
    }

    /** Folds one event and returns the items it makes (often none). */
    public List<Item> accept(JsonNode event) {
        if (event == null || !event.isObject()) {
            return List.of();
        }
        String type = event.path("type").asText("");
        JsonNode data = event.path("data");
        Instant time = parseTime(event.path("timestamp").asText(null));
        if (time != null) {
            lastTime = time;
            if (firstTime == null) {
                firstTime = time;
                main.startedAt(time);
            }
        } else {
            time = lastTime;
        }
        List<Item> out = new ArrayList<>(1);
        switch (type) {
            case "session.start", "session.resume" -> sessionStart(data);
            case "session.model_change" -> main.model(text(data, "newModel", "model", "selectedModel"));
            case "user.message" -> userMessage(time, data, out);
            case "assistant.message" -> assistantMessage(time, data, out);
            case "tool.execution_start" -> toolStart(time, data, out);
            case "tool.execution_partial_result" -> partialResult(time, data, out);
            case "tool.execution_complete" -> toolComplete(time, data, out);
            case "assistant.usage" -> usage(time, data, out);
            case "session.idle" -> {
                // the turn ended; nothing to show
                idle = true;
                turns++;
            }
            case "subagent.started" -> subagentStarted(time, data, out);
            case "subagent.completed" -> subagentCompleted(time, data, out);
            case "subagent.failed" -> subagentFailed(time, data, out);
            case "permission.requested" -> permissionRequested(time, data, out);
            case "permission.completed" -> permissionCompleted(time, data, out);
            case "session.error" -> out.add(new Item(time, main, Item.Kind.SESSION_ERROR, null, null, false,
                    Summaries.error(data), null));
            case "abort" -> out.add(new Item(time, main, Item.Kind.SESSION_ABORTED, null, null, null,
                    Summaries.error(data), null));
            case "session.shutdown" -> {
                ended = true;
                main.finish(time, null, null);
                out.add(new Item(time, main, Item.Kind.SESSION_ENDED, null, null, null, null, null));
            }
            default -> {
                // other event types are not shown
            }
        }
        return out;
    }

    // ---- event handlers ----

    private void sessionStart(JsonNode data) {
        String id = text(data, "sessionId");
        if (id != null) {
            sessionId = id;
        }
        String version = text(data, "copilotVersion");
        if (version != null) {
            copilotVersion = version;
        }
        main.model(text(data, "selectedModel", "model"));
        if (cwd == null || cwd.isBlank()) {
            String c = text(data.path("context"), "cwd");
            cwd = c != null ? c : text(data, "cwd");
        }
        if (ended) {
            ended = false;
            main.running();
        }
    }

    private void userMessage(Instant time, JsonNode data, List<Item> out) {
        idle = false;
        String source = text(data, "source");
        if (text(data, "parentToolCallId") != null
                || source != null && source.toLowerCase(java.util.Locale.ROOT).startsWith("agent")) {
            return; // a subagent's brief (CLI 1.0.96 marks it source "agent-<id>"): not the developer's words
        }
        String content = text(data, "content", "text", "message");
        if (content != null) {
            out.add(new Item(time, main, Item.Kind.PROMPT, null, Summaries.prompt(content), null, null, null));
        }
    }

    private void assistantMessage(Instant time, JsonNode data, List<Item> out) {
        idle = false;
        String content = text(data, "content", "text");
        if (content != null) {
            out.add(new Item(time, agentOf(data, time), Item.Kind.MESSAGE, null, Summaries.message(content), null,
                    null, null));
        }
    }

    private void toolStart(Instant time, JsonNode data, List<Item> out) {
        idle = false;
        String id = text(data, "toolCallId");
        String tool = orElse(text(data, "toolName", "name"), "tool");
        String summary = Summaries.tool(tool, data.get("arguments"), cwd);
        Agent agent = agentOf(data, time);
        agent.countToolCall();
        if (id != null) {
            calls.put(id, new Call(tool, summary, agent, time));
        }
        out.add(new Item(time, agent, Item.Kind.TOOL, tool, summary, null, null, null));
    }

    /** One {@code OUTPUT} item for each line of a running call's output; blank lines and a final line break are dropped. */
    private void partialResult(Instant time, JsonNode data, List<Item> out) {
        String id = text(data, "toolCallId");
        String chunk = text(data, "partialOutput", "output", "content", "text");
        if (chunk == null) {
            return;
        }
        Call call = id == null ? null : calls.get(id);
        Agent agent = call != null ? call.agent() : agentOf(data, time);
        String tool = call != null ? call.tool() : null;
        for (String line : chunk.split("\r?\n", -1)) {
            if (line.isBlank()) {
                continue;
            }
            String t = line.stripTrailing();
            out.add(new Item(time, agent, Item.Kind.OUTPUT, tool,
                    t.length() > OUTPUT_LINE ? t.substring(0, OUTPUT_LINE) : t, null, id, null));
        }
    }

    private void usage(Instant time, JsonNode data, List<Item> out) {
        Agent agent = agentOf(data, time);
        long in = number(data, "inputTokens", "input_tokens");
        long outTokens = number(data, "outputTokens", "output_tokens");
        long cacheRead = number(data, "cacheReadTokens", "cache_read_tokens");
        long cacheWrite = number(data, "cacheWriteTokens", "cache_write_tokens");
        long reasoning = number(data, "reasoningTokens", "reasoning_tokens");
        String model = text(data, "model");
        agent.addUsage(in, outTokens, cacheRead, cacheWrite, reasoning);
        if (agent.model() == null) {
            agent.model(model);
        }
        String summary = "in " + in + ", out " + outTokens
                + (cacheRead > 0 ? ", cache read " + cacheRead : "")
                + (cacheWrite > 0 ? ", cache write " + cacheWrite : "")
                + (reasoning > 0 ? ", reasoning " + reasoning : "");
        out.add(new Item(time, agent, Item.Kind.USAGE, null, summary, null, model, null));
    }

    private void toolComplete(Instant time, JsonNode data, List<Item> out) {
        String id = text(data, "toolCallId");
        Call call = id == null ? null : calls.remove(id);
        String tool = call != null ? call.tool() : orElse(text(data, "toolName", "name"), "tool");
        Agent agent = call != null ? call.agent() : agentOf(data, time);
        JsonNode success = data.get("success");
        String error = Summaries.error(data);
        boolean ok = success != null && success.isBoolean() ? success.asBoolean()
                : data.get("error") == null || data.get("error").isNull();
        Long millis = call != null && call.startedAt() != null && time != null
                ? Math.max(0, Duration.between(call.startedAt(), time).toMillis()) : null;
        String summary = call != null ? call.summary() : null;
        if (ok) {
            out.add(new Item(time, agent, Item.Kind.TOOL_DONE, tool, summary, true, Summaries.result(data), millis));
        } else {
            out.add(new Item(time, agent, Item.Kind.TOOL_FAILED, tool, summary, false,
                    error.isBlank() ? "failed" : error, millis));
        }
    }

    private void subagentStarted(Instant time, JsonNode data, List<Item> out) {
        String key = text(data, "toolCallId");
        String name = text(data, "agentName");
        String display = text(data, "agentDisplayName");
        String model = text(data, "model");
        Agent agent = key == null ? null : subagents.get(key);
        if (agent != null && agent.name() != null) {
            agent.model(model);
            return; // seen already
        }
        String label = uniqueLabel(name, display);
        if (agent == null) {
            Call task = key == null ? null : calls.get(key);
            String parent = task != null ? task.agent().key() : orElse(text(data, "parentToolCallId"), "");
            agent = new Agent(key == null ? "anon-" + subagents.size() : key, label, parent, time);
            subagents.put(agent.key(), agent);
        }
        agent.identify(label, name, display, text(data, "agentDescription"), model);
        agent.startedAt(time);
        out.add(new Item(time, agent, Item.Kind.AGENT_STARTED, null, null, null, agent.model(), null));
    }

    private void subagentCompleted(Instant time, JsonNode data, List<Item> out) {
        Agent agent = subagentFor(data, time);
        agent.model(text(data, "model"));
        JsonNode total = data.get("totalToolCalls");
        Integer reported = total != null && total.canConvertToInt() && total.isNumber() ? total.asInt() : null;
        JsonNode dur = firstNode(data, "durationMs", "totalDurationMs", "duration_ms");
        Long millis = dur != null && dur.isNumber() ? dur.asLong() : null;
        agent.finish(time, reported, millis);
        Duration took = agent.elapsed(time);
        int n = agent.toolCalls();
        String detail = n + (n == 1 ? " tool call" : " tool calls")
                + (took == null ? "" : ", " + Summaries.duration(took));
        out.add(new Item(time, agent, Item.Kind.AGENT_FINISHED, null, null, true, detail,
                took == null ? null : took.toMillis()));
    }

    private void subagentFailed(Instant time, JsonNode data, List<Item> out) {
        Agent agent = subagentFor(data, time);
        String reason = Summaries.error(data);
        agent.fail(time, reason.isBlank() ? "failed" : reason);
        Duration took = agent.elapsed(time);
        out.add(new Item(time, agent, Item.Kind.AGENT_FAILED, null, null, false, agent.failure(),
                took == null ? null : took.toMillis()));
    }

    private void permissionRequested(Instant time, JsonNode data, List<Item> out) {
        JsonNode req = data.has("permissionRequest") ? data.get("permissionRequest")
                : data.has("request") ? data.get("request") : data;
        String callId = orElse(text(req, "toolCallId"), text(data, "toolCallId"));
        Call call = callId == null ? null : calls.get(callId);
        Agent agent = text(data, "parentToolCallId") != null || call == null ? agentOf(data, time) : call.agent();
        String summary;
        if (call != null) {
            summary = call.summary().isEmpty() ? call.tool() : call.tool() + "  " + call.summary();
        } else {
            String what = orElse(text(req, "intention", "fullCommandText", "commandText", "command", "path",
                    "fileName", "url", "message", "toolName"), text(data, "toolName", "kind"));
            String kind = text(req, "kind");
            summary = what == null ? orElse(kind, "a tool call")
                    : aisdlc.core.ToolSummaries.cut(aisdlc.core.ToolSummaries.fold(
                            kind != null && !what.equals(kind) ? kind + ": " + what : what), Summaries.SHORT);
        }
        out.add(new Item(time, agent, Item.Kind.PERMISSION, call != null ? call.tool() : null, summary, null, null,
                null));
    }

    private void permissionCompleted(Instant time, JsonNode data, List<Item> out) {
        String callId = text(data, "toolCallId");
        Call call = callId == null ? null : calls.get(callId);
        Agent agent = text(data, "parentToolCallId") != null || call == null ? agentOf(data, time) : call.agent();
        String outcome = Summaries.outcome(data);
        out.add(new Item(time, agent, Item.Kind.PERMISSION_DONE, call != null ? call.tool() : null, null,
                Summaries.approved(outcome), outcome.isBlank() ? "answered" : outcome, null));
    }

    // ---- agents ----

    private Agent agentOf(JsonNode data, Instant time) {
        String parent = text(data, "parentToolCallId");
        if (parent == null) {
            return main;
        }
        Agent a = subagents.get(parent);
        if (a == null) {
            // a subagent whose start was not seen: keep its events together under a placeholder
            a = new Agent(parent, uniqueLabel(null, null), "", time);
            subagents.put(parent, a);
        }
        return a;
    }

    private Agent subagentFor(JsonNode data, Instant time) {
        String key = text(data, "toolCallId");
        Agent a = key == null ? null : subagents.get(key);
        if (a == null) {
            String name = text(data, "agentName");
            for (Agent x : subagents.values()) {
                if (x.state() == Agent.State.RUNNING && name != null && name.equals(x.name())) {
                    a = x;
                }
            }
        }
        if (a == null) {
            a = new Agent(key == null ? "anon-" + subagents.size() : key,
                    uniqueLabel(text(data, "agentName"), text(data, "agentDisplayName")), "", null);
            a.identify(a.label(), text(data, "agentName"), text(data, "agentDisplayName"), null, text(data, "model"));
            subagents.put(a.key(), a);
        }
        return a;
    }

    private String uniqueLabel(String name, String display) {
        String base = Agent.shortName(name);
        if (base == null || base.isBlank()) {
            base = display;
        }
        if (base == null || base.isBlank()) {
            base = "subagent";
        }
        base = base.trim().replaceAll("\\s+", "-").replaceAll("[^\\x21-\\x7E]", "?");
        int n = labelUse.merge(base.toLowerCase(java.util.Locale.ROOT), 1, Integer::sum);
        return n == 1 ? base : base + "#" + n;
    }

    // ---- reading ----

    /** The main session first, then the subagents in the order they started. */
    public List<Agent> agents() {
        List<Agent> out = new ArrayList<>();
        out.add(main);
        out.addAll(subagents.values());
        return out;
    }

    public Agent main() {
        return main;
    }

    /** True after {@code session.idle} (the turn ended) until the next message, tool call or prompt. */
    public boolean idle() {
        return idle;
    }

    /** How many turns have ended ({@code session.idle} events read). */
    public int turns() {
        return turns;
    }

    /** True once {@code session.shutdown} has been read (and no later start). */
    public boolean ended() {
        return ended;
    }

    public String sessionId() {
        return sessionId;
    }

    public String copilotVersion() {
        return copilotVersion;
    }

    public String cwd() {
        return cwd;
    }

    public Instant firstTime() {
        return firstTime;
    }

    public Instant lastTime() {
        return lastTime;
    }

    // ---- helpers ----

    /** An ISO-8601 time, or null. */
    static Instant parseTime(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(s.trim());
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(s.trim()).toInstant();
            } catch (DateTimeParseException e2) {
                return null;
            }
        }
    }

    private static String text(JsonNode o, String... keys) {
        if (o == null || !o.isObject()) {
            return null;
        }
        for (String k : keys) {
            JsonNode v = o.get(k);
            if (v != null && v.isTextual() && !v.asText().isBlank()) {
                return v.asText();
            }
        }
        return null;
    }

    private static long number(JsonNode o, String... keys) {
        for (String k : keys) {
            JsonNode v = o.get(k);
            if (v != null && v.isNumber()) {
                return Math.max(0, v.asLong());
            }
        }
        return 0;
    }

    private static JsonNode firstNode(JsonNode o, String... keys) {
        for (String k : keys) {
            JsonNode v = o.get(k);
            if (v != null && !v.isNull()) {
                return v;
            }
        }
        return null;
    }

    private static String orElse(String a, String b) {
        return a != null ? a : b;
    }
}
