package aisdlc.guard;

import aisdlc.core.ActivityFiles;
import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.core.ToolSummaries;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/**
 * Writes the hook feed of {@code aisdlc watch} (D-060), the fallback when the CLI's own session log cannot be read.
 * Two writers: {@link #logAgent} for the {@code subagentStart} and {@code subagentStop} hooks, and {@link #logTool}
 * after a {@code preToolUse} decision in the java form. Line shapes and paths are in {@link ActivityFiles}.
 *
 * <p>Neither method ever throws, and neither can change a guard decision: they run after it is printed. Only
 * summaries are written, never file contents, and never the {@code response} of a stopped subagent.
 */
public final class ActivityFeed {

    public static final String SUBAGENT_START = "subagentStart";
    public static final String SUBAGENT_STOP = "subagentStop";

    private ActivityFeed() {
    }

    /** True for the two hook events that {@link #logAgent} records. */
    public static boolean isSubagentEvent(String event) {
        return SUBAGENT_START.equalsIgnoreCase(event) || SUBAGENT_STOP.equalsIgnoreCase(event);
    }

    /**
     * Appends one line to {@code agents.jsonl} for a {@code subagentStart} or {@code subagentStop} hook call.
     *
     * @return true when the line was written
     */
    public static boolean logAgent(Path repoRoot, String event, String rawInput, Clock clock) {
        try {
            JsonNode in = parse(rawInput);
            String ev = SUBAGENT_STOP.equalsIgnoreCase(event) ? SUBAGENT_STOP : SUBAGENT_START;
            String agent = text(in, "agentName", "agent_name", "agentDisplayName", "agentType", "agent");
            String stopReason = ev.equals(SUBAGENT_STOP) ? text(in, "stopReason", "stop_reason", "reason") : null;
            var line = ActivityFiles.agentLine(time(in, clock), ev, text(in, "sessionId", "session_id"), agent,
                    text(in, "transcriptPath", "transcript_path"), stopReason);
            return ActivityFiles.append(new ActivityFiles(repoRoot).agents(), line);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Appends one line to {@code tools.jsonl} for a decided {@code preToolUse} call, only when the repo has
     * {@code guard.json}.
     *
     * @return true when the line was written
     */
    public static boolean logTool(Path repoRoot, HookInput input, GuardDecision decision, Clock clock) {
        try {
            if (!Files.isRegularFile(GuardState.file(repoRoot))) {
                return false;
            }
            JsonNode in = parse(input.raw());
            String summary = ToolSummaries.summarize(input.toolName(), input.toolArgs(), input.cwd());
            var line = ActivityFiles.toolLine(time(in, clock), input.sessionId().isEmpty() ? null : input.sessionId(),
                    input.toolName(), summary, decision.kind().word());
            return ActivityFiles.append(new ActivityFiles(repoRoot).tools(), line);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- helpers ----

    private static JsonNode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Json.mapper().createObjectNode();
        }
        try {
            String s = raw.startsWith("\uFEFF") ? raw.substring(1) : raw;
            JsonNode n = Json.mapper().readTree(s);
            return n != null && n.isObject() ? n : Json.mapper().createObjectNode();
        } catch (Exception e) {
            return Json.mapper().createObjectNode();
        }
    }

    /** The hook's {@code timestamp} (epoch milliseconds, or ISO text) as ISO-8601 UTC; else the clock's time. */
    static String time(JsonNode in, Clock clock) {
        JsonNode t = in.get("timestamp");
        try {
            if (t != null && t.isNumber() && t.asLong() > 0) {
                return Instant.ofEpochMilli(t.asLong()).toString();
            }
            if (t != null && t.isTextual() && !t.asText().isBlank()) {
                String s = t.asText().trim();
                return s.chars().allMatch(Character::isDigit) ? Instant.ofEpochMilli(Long.parseLong(s)).toString()
                        : Instant.parse(s).toString();
            }
        } catch (RuntimeException e) {
            // falls back to the clock
        }
        return clock.now().toString();
    }

    private static String text(JsonNode o, String... keys) {
        for (String k : keys) {
            JsonNode v = o.get(k);
            if (v != null && v.isTextual() && !v.asText().isBlank()) {
                return v.asText();
            }
        }
        return null;
    }
}
