package aisdlc.runner.activity;

import aisdlc.core.Json;
import aisdlc.watch.Item;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One item of the live panel (spec 10.2): what {@code aisdlc watch} would print, as data. Its text comes from
 * {@code Summaries}, so a long argument ({@code file_text}, {@code new_str}, {@code content}, {@code prompt}) never
 * appears. The sequence number is the SSE {@code id}.
 *
 * @param seq      the run's sequence number; later items have larger numbers
 * @param time     ISO-8601 time
 * @param agentKey {@code <sdk session id>.<agent key>}, with {@code main} for the session's own agent
 * @param label    the agent's label ({@code griller}); the main agent of a step carries the step's agent
 * @param kind     {@link Item.Kind#word()}: {@code tool}, {@code tool.done}, {@code message}, {@code tool.output} ...
 * @param tool     the tool's name, for tool items
 * @param summary  the short text
 * @param ok       true or false where it applies, else null
 * @param detail   more text; for {@code tool.output}, the tool call's ID
 * @param ms       how long a tool call or agent took, when known
 */
public record ItemView(long seq, String time, String agentKey, String label, String kind, String tool, String summary,
        Boolean ok, String detail, Long ms) {

    /** The {@link Item.Kind#word()} of partial output. */
    public static final String OUTPUT = Item.Kind.OUTPUT.word();

    /** True for a line of a running tool call's output (shown on agent streams only). */
    public boolean isOutput() {
        return OUTPUT.equals(kind);
    }

    /** The SSE data: keys in a fixed order. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", seq);
        m.put("time", time);
        m.put("agentKey", agentKey);
        m.put("label", label);
        m.put("kind", kind);
        m.put("tool", tool);
        m.put("summary", summary);
        m.put("ok", ok);
        m.put("detail", detail);
        m.put("ms", ms);
        return m;
    }

    /** One compact JSON line (the jar's {@code Json.compact}). */
    public String json() {
        return Json.compact(toMap());
    }
}
