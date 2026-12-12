package aisdlc.watch;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One thing an agent did, ready to show: a start, an end, a tool call, a message, an approval, the session's end.
 *
 * @param time           when it happened (null when the log gave no time)
 * @param agent          who did it
 * @param kind           what it is
 * @param tool           the tool's name, for tool items
 * @param summary        the short text (a tool call's summary, a message's first characters)
 * @param ok             true or false where it applies (a tool's completion, an approval), else null
 * @param detail         more text: a model, an error's first line, a result's first line, an outcome
 * @param durationMillis how long a tool call or agent took, when known
 */
public record Item(Instant time, Agent agent, Kind kind, String tool, String summary, Boolean ok, String detail,
        Long durationMillis) {

    public enum Kind {
        AGENT_STARTED("agent.started"),
        AGENT_FINISHED("agent.finished"),
        AGENT_FAILED("agent.failed"),
        TOOL("tool"),
        TOOL_DONE("tool.done"),
        TOOL_FAILED("tool.failed"),
        MESSAGE("message"),
        PROMPT("prompt"),
        PERMISSION("permission.requested"),
        PERMISSION_DONE("permission.completed"),
        SESSION_ERROR("session.error"),
        SESSION_ABORTED("session.aborted"),
        SESSION_ENDED("session.ended"),
        /** A line of a precheck or test build (D-060); {@code summary} is the line. */
        BUILD("build.line");

        private final String word;

        Kind(String word) {
            this.word = word;
        }

        /** The word used in {@code --json} output. */
        public String word() {
            return word;
        }
    }

    /** The agent's label, such as {@code main} or {@code griller}. */
    public String agentLabel() {
        return agent == null ? Agent.MAIN : agent.label();
    }

    /** The {@code --json} form: {@code time}, {@code agent}, {@code kind}, {@code tool}, {@code summary}, {@code ok}, {@code detail}. */
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", time == null ? null : time.toString());
        m.put("agent", agentLabel());
        m.put("kind", kind.word());
        m.put("tool", tool);
        m.put("summary", summary);
        m.put("ok", ok);
        m.put("detail", detail);
        return m;
    }
}
