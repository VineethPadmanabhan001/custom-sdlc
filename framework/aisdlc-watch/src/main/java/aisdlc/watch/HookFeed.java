package aisdlc.watch;

import aisdlc.core.ActivityFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the hook feed that the guard writes under {@code .aisdlc/local/activity/} (see {@link ActivityFiles}): the
 * fallback source of {@code aisdlc watch} when the CLI's session log cannot be read. It has less detail: tool calls
 * with their summary and the guard's decision, and subagent starts and stops.
 *
 * <p>Agents are marked by time order: a tool call from another session ID than the main session's, made while
 * subagents run, belongs to the subagent that started last. The main session's ID comes from the
 * {@code transcriptPath} folder (else the {@code sessionId}) of the {@code agents.jsonl} lines.
 */
public final class HookFeed {

    private final ActivityFiles files;
    private final SessionLog agentsLog;
    private final SessionLog toolsLog;
    private final Agent main = Agent.main(null);
    private final List<Agent> subagents = new ArrayList<>();
    private final Map<String, Integer> labelUse = new HashMap<>();
    private String mainSessionId;
    private boolean started;
    private Instant lastTime;
    private int anon;

    public HookFeed(Path repoRoot) {
        this.files = new ActivityFiles(repoRoot);
        this.agentsLog = new SessionLog(files.agents());
        this.toolsLog = new SessionLog(files.tools());
        labelUse.put(Agent.MAIN, 1);
    }

    /** True when either feed file (or its rotated copy) exists. */
    public boolean exists() {
        return Files.isRegularFile(files.agents()) || Files.isRegularFile(files.tools())
                || Files.isRegularFile(ActivityFiles.rotated(files.agents()))
                || Files.isRegularFile(ActivityFiles.rotated(files.tools()));
    }

    public Path dir() {
        return files.dir();
    }

    /** The items written since the last poll; the first poll also reads the rotated copies. */
    public List<Item> poll() {
        List<JsonNode> lines = new ArrayList<>();
        if (!started) {
            started = true;
            lines.addAll(SessionLog.readAll(ActivityFiles.rotated(files.agents())));
            lines.addAll(SessionLog.readAll(ActivityFiles.rotated(files.tools())));
        }
        lines.addAll(agentsLog.poll().events());
        lines.addAll(toolsLog.poll().events());
        lines.sort(Comparator.comparing(HookFeed::timeOf, Comparator.nullsFirst(Comparator.naturalOrder())));
        List<Item> out = new ArrayList<>();
        for (JsonNode line : lines) {
            Item item = line.has("event") ? agentLine(line) : line.has("tool") ? toolLine(line) : null;
            if (item != null) {
                out.add(item);
            }
        }
        return out;
    }

    /** The main session first, then the subagents in the order they started. */
    public List<Agent> agents() {
        List<Agent> out = new ArrayList<>();
        out.add(main);
        out.addAll(subagents);
        return out;
    }

    public Instant lastTime() {
        return lastTime;
    }

    // ---- lines ----

    private Item agentLine(JsonNode line) {
        Instant time = time(line);
        String event = line.path("event").asText("");
        String name = text(line, "agent");
        if (mainSessionId == null) {
            mainSessionId = mainSessionOf(line);
        }
        if (event.equalsIgnoreCase("subagentStart")) {
            Agent a = new Agent("hook-" + (++anon), label(name), "", time);
            a.identify(a.label(), name, null, null, null);
            subagents.add(a);
            return new Item(time, a, Item.Kind.AGENT_STARTED, null, null, null, null, null);
        }
        if (event.equalsIgnoreCase("subagentStop")) {
            Agent a = null;
            for (int i = subagents.size() - 1; i >= 0 && a == null; i--) {
                Agent x = subagents.get(i);
                if (x.state() == Agent.State.RUNNING && (name == null || name.equals(x.name()))) {
                    a = x;
                }
            }
            if (a == null) {
                a = new Agent("hook-" + (++anon), label(name), "", null);
                a.identify(a.label(), name, null, null, null);
                subagents.add(a);
            }
            a.finish(time, null, null);
            Duration took = a.elapsed(time);
            String reason = text(line, "stopReason");
            int n = a.toolCalls();
            String detail = n + (n == 1 ? " tool call" : " tool calls")
                    + (took == null ? "" : ", " + Summaries.duration(took))
                    + (reason == null ? "" : " (" + reason + ")");
            return new Item(time, a, Item.Kind.AGENT_FINISHED, null, null, true, detail,
                    took == null ? null : took.toMillis());
        }
        return null;
    }

    private Item toolLine(JsonNode line) {
        Instant time = time(line);
        String session = text(line, "sessionId");
        Agent agent = main;
        if (mainSessionId == null || session == null || !mainSessionId.equals(session)) {
            for (int i = subagents.size() - 1; i >= 0; i--) {
                if (subagents.get(i).state() == Agent.State.RUNNING) {
                    agent = subagents.get(i);
                    break;
                }
            }
        }
        agent.countToolCall();
        String tool = orElse(text(line, "tool"), "tool");
        String summary = orElse(text(line, "summary"), "");
        String decision = orElse(text(line, "decision"), "allow").toLowerCase(Locale.ROOT);
        if (decision.equals("ask")) {
            return new Item(time, agent, Item.Kind.PERMISSION, tool, summary.isEmpty() ? tool : tool + "  " + summary,
                    null, "the guard asks", null);
        }
        boolean denied = decision.equals("deny");
        return new Item(time, agent, Item.Kind.TOOL, tool, summary, denied ? Boolean.FALSE : null,
                denied ? "denied by the guard" : null, null);
    }

    // ---- helpers ----

    private static String mainSessionOf(JsonNode line) {
        String tp = text(line, "transcriptPath");
        if (tp != null) {
            String norm = tp.replace('\\', '/');
            int end = norm.lastIndexOf('/');
            int start = end > 0 ? norm.lastIndexOf('/', end - 1) : -1;
            if (start >= 0 && end > start + 1) {
                return norm.substring(start + 1, end);
            }
        }
        return text(line, "sessionId");
    }

    private String label(String name) {
        String base = Agent.shortName(name);
        if (base == null || base.isBlank()) {
            base = "subagent";
        }
        base = base.trim().replaceAll("\\s+", "-");
        int n = labelUse.merge(base.toLowerCase(Locale.ROOT), 1, Integer::sum);
        return n == 1 ? base : base + "#" + n;
    }

    private Instant time(JsonNode line) {
        Instant t = timeOf(line);
        if (t != null) {
            lastTime = t;
            if (main.startedAt() == null) {
                main.startedAt(t);
            }
            return t;
        }
        return lastTime;
    }

    private static Instant timeOf(JsonNode line) {
        return ActivityModel.parseTime(line.path("time").asText(null));
    }

    private static String text(JsonNode o, String key) {
        JsonNode v = o.get(key);
        return v != null && v.isTextual() && !v.asText().isBlank() ? v.asText() : null;
    }

    private static String orElse(String a, String b) {
        return a != null ? a : b;
    }
}
