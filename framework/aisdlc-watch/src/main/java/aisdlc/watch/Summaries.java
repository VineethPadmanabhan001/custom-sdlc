package aisdlc.watch;

import aisdlc.core.ToolSummaries;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.Locale;

/**
 * The short texts of {@code aisdlc watch}. Tool calls use the shared rules of {@link ToolSummaries} (the guard's hook
 * feed uses the same ones); this class adds messages, prompts, errors, results, approvals and durations. Fields are
 * read tolerantly: the CLI's log is not a documented interface.
 */
public final class Summaries {

    /** An agent's message: its first characters. */
    public static final int MESSAGE = 160;

    /** The developer's prompt, an error's or a result's first line, a summary. */
    public static final int SHORT = ToolSummaries.MAX;

    private static final String[] TEXT_KEYS = {"message", "content", "text", "textResultForLlm", "detailedContent",
        "output", "error", "detail", "reason", "value"};

    private Summaries() {
    }

    /** A tool call's summary (see {@link ToolSummaries}). */
    public static String tool(String tool, JsonNode args, String cwd) {
        return ToolSummaries.summarize(tool, args, cwd);
    }

    /** An agent's message: folded, cut at {@link #MESSAGE} characters. */
    public static String message(String content) {
        return ToolSummaries.cut(ToolSummaries.fold(content), MESSAGE);
    }

    /** The developer's prompt: folded, cut at {@link #SHORT} characters. */
    public static String prompt(String content) {
        return ToolSummaries.cut(ToolSummaries.fold(content), SHORT);
    }

    /** The first line of an error in an event's data ({@code error}, {@code result.error}, {@code message} ...). */
    public static String error(JsonNode data) {
        if (data == null) {
            return "";
        }
        for (JsonNode n : new JsonNode[] {data.get("error"), data.path("result").get("error"), data.get("errorMessage"),
            data.get("message"), data.get("reason"), data.get("result")}) {
            String t = textOf(n, 0);
            if (!t.isBlank()) {
                return ToolSummaries.firstLine(t, SHORT);
            }
        }
        return "";
    }

    /** The first line of a tool's result ({@code result} as text, or its {@code content} and the like). */
    public static String result(JsonNode data) {
        if (data == null) {
            return "";
        }
        for (JsonNode n : new JsonNode[] {data.get("result"), data.get("output"), data.get("content")}) {
            String t = textOf(n, 0);
            if (!t.isBlank()) {
                return ToolSummaries.firstLine(t, SHORT);
            }
        }
        return "";
    }

    /**
     * The outcome of an approval, from {@code permission.completed}: {@code approved}, {@code denied} or the CLI's own
     * word, cut short.
     */
    public static String outcome(JsonNode data) {
        if (data == null) {
            return "";
        }
        JsonNode approved = data.get("approved");
        if (approved != null && approved.isBoolean()) {
            return approved.asBoolean() ? "approved" : "denied";
        }
        for (JsonNode n : new JsonNode[] {data.path("result").get("kind"), data.get("result"), data.get("outcome"),
            data.get("decision"), data.get("status"), data.get("kind")}) {
            String t = n == null ? "" : n.isTextual() ? n.asText() : n.isObject() ? textOf(n.get("kind"), 0) : "";
            if (!t.isBlank()) {
                return ToolSummaries.cut(ToolSummaries.fold(t), 60);
            }
        }
        return "";
    }

    /** True for approved, false for denied, null when the outcome's word does not say. */
    public static Boolean approved(String outcome) {
        String o = outcome == null ? "" : outcome.toLowerCase(Locale.ROOT);
        if (o.contains("denied") || o.contains("deny") || o.contains("reject") || o.contains("cancel")) {
            return Boolean.FALSE;
        }
        if (o.contains("approved") || o.contains("allow") || o.contains("granted") || o.equals("yes")) {
            return Boolean.TRUE;
        }
        return null;
    }

    /** {@code 0.4s}, {@code 12s}, {@code 3m 10s}, {@code 1h 05m}. */
    public static String duration(Duration d) {
        if (d == null) {
            return "";
        }
        long ms = Math.max(0, d.toMillis());
        if (ms < 10_000) {
            return String.format(Locale.ROOT, "%.1fs", ms / 1000.0);
        }
        long s = Math.round(ms / 1000.0);
        if (s < 60) {
            return s + "s";
        }
        if (s < 3600) {
            return (s / 60) + "m " + (s % 60) + "s";
        }
        return (s / 3600) + "h " + String.format(Locale.ROOT, "%02dm", (s % 3600) / 60);
    }

    /** A text, or the first text found in an object's usual fields or an array's first items. */
    static String textOf(JsonNode n, int depth) {
        if (n == null || n.isNull() || n.isMissingNode() || depth > 3) {
            return "";
        }
        if (n.isTextual()) {
            return n.asText();
        }
        if (n.isObject()) {
            for (String k : TEXT_KEYS) {
                String t = textOf(n.get(k), depth + 1);
                if (!t.isBlank()) {
                    return t;
                }
            }
            return "";
        }
        if (n.isArray()) {
            for (JsonNode x : n) {
                String t = textOf(x, depth + 1);
                if (!t.isBlank()) {
                    return t;
                }
            }
        }
        return "";
    }
}
