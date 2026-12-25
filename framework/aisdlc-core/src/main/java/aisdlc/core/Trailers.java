package aisdlc.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The AI trailer block of a commit (D-042, R-14), one value per line, written after a blank line:
 *
 * <pre>
 * AI-Assisted: yes
 * AI-Tool: GitHub Copilot
 * AI-Agent: aisdlc:builder
 * AI-Model-Configured: claude-sonnet-5.5
 * AI-Task: P1-T3
 * AI-Framework: aisdlc 0.1.0
 * </pre>
 *
 * The line order is fixed. A line whose value is unknown (no model) is left out. {@code AI-Model-Reported} replaces
 * {@code AI-Model-Configured} when the front end reports the model itself (the UI). Commits the jar makes on its own (the
 * audit report, the generated contract-test setup, contract changes) carry no block: do not build one for them.
 */
public final class Trailers {

    public static final String ASSISTED = "AI-Assisted";
    public static final String TOOL = "AI-Tool";
    public static final String AGENT = "AI-Agent";
    public static final String MODEL_CONFIGURED = "AI-Model-Configured";
    public static final String MODEL_REPORTED = "AI-Model-Reported";
    public static final String TASK = "AI-Task";
    public static final String FRAMEWORK = "AI-Framework";
    public static final String TOOL_NAME = "GitHub Copilot";
    /**
     * DD-33: an agent that settled a rebase conflict in this commit, as {@code <agent> (<model>)}, one line each. The jar
     * adds it to the replayed commit's trailers ({@link #withConflictAgents}); the counts of agent work do not read it.
     */
    public static final String CONFLICT_AGENT = "AI-Conflict-Agent";

    private static final Pattern TRAILER_LINE = Pattern.compile("^([A-Za-z][A-Za-z0-9-]*):[ \\t]*(.*)$");

    private final String assisted;
    private final List<String> agents;
    private final String model;
    private final boolean modelReported;
    private final String task;
    private final String version;

    private Trailers(String assisted, List<String> agents, String model, boolean modelReported, String task, String version) {
        this.assisted = assisted;
        this.agents = List.copyOf(agents);
        this.model = model;
        this.modelReported = modelReported;
        this.task = task;
        this.version = versionText(version);
    }

    /** {@code AI-Assisted: yes}, for the agent and model of the attempt that made the change. */
    public static Trailers yes(String agent, String model, String task, String version) {
        return new Trailers("yes", agent == null ? List.of() : List.of(agent), model, false, task, version);
    }

    /** {@code AI-Assisted: partial}: the agent attempted the task, a person finished it by hand. */
    public static Trailers partial(String agent, String model, String task, String version) {
        return new Trailers("partial", agent == null ? List.of() : List.of(agent), model, false, task, version);
    }

    /** A documents commit: one {@code AI-Agent} line per agent that wrote, {@code AI-Task: docs}, no model line. */
    public static Trailers docs(List<String> agents, String version) {
        return new Trailers("yes", agents, null, false, "docs", version);
    }

    /** The same block with {@code AI-Model-Reported} in place of {@code AI-Model-Configured} (the UI). */
    public Trailers withReportedModel() {
        return new Trailers(assisted, agents, model, true, task, version);
    }

    /** The version as written in {@code AI-Framework}: the jar's version without a {@code -SNAPSHOT} suffix. */
    public static String versionText(String version) {
        if (version == null || version.isBlank()) {
            return "unknown";
        }
        String v = version.trim();
        return v.endsWith("-SNAPSHOT") ? v.substring(0, v.length() - "-SNAPSHOT".length()) : v;
    }

    /** The trailer lines joined with LF, with no leading blank line and no final line break. */
    public String block() {
        List<String> lines = new ArrayList<>();
        lines.add(ASSISTED + ": " + assisted);
        lines.add(TOOL + ": " + TOOL_NAME);
        for (String a : agents) {
            lines.add(AGENT + ": " + a);
        }
        if (model != null && !model.isBlank()) {
            lines.add((modelReported ? MODEL_REPORTED : MODEL_CONFIGURED) + ": " + model);
        }
        if (task != null && !task.isBlank()) {
            lines.add(TASK + ": " + task);
        }
        lines.add(FRAMEWORK + ": aisdlc " + version);
        return String.join("\n", lines);
    }

    /** The commit message: the message, a blank line, then the block. */
    public String appendTo(String message) {
        String m = message == null ? "" : message.stripTrailing();
        return m + "\n\n" + block();
    }

    @Override
    public String toString() {
        return block();
    }

    // ---- reading ----

    /**
     * The trailers of a commit message: the {@code Key: value} lines of its last paragraph, if that paragraph is made only
     * of such lines. Keys keep their case; a key may repeat. A message with no trailer block gives an empty map.
     */
    public static Map<String, List<String>> parse(String message) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (message == null) {
            return out;
        }
        String text = message.replace("\r\n", "\n").stripTrailing();
        int cut = text.lastIndexOf("\n\n");
        if (cut < 0) {
            return out;
        }
        String last = text.substring(cut + 2);
        Map<String, List<String>> found = new LinkedHashMap<>();
        for (String line : last.split("\n")) {
            Matcher m = TRAILER_LINE.matcher(line);
            if (!m.matches()) {
                return out;
            }
            found.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(m.group(2).trim());
        }
        return found;
    }

    /**
     * The message with one {@link #CONFLICT_AGENT} line for each agent not named yet: in the message's trailer block
     * when it has one, else in a block of its own after a blank line.
     */
    public static String withConflictAgents(String message, List<String> agents) {
        String text = message == null ? "" : message.replace("\r\n", "\n").stripTrailing();
        List<String> named = parse(text).getOrDefault(CONFLICT_AGENT, List.of());
        StringBuilder add = new StringBuilder();
        for (String a : agents == null ? List.<String>of() : agents) {
            String v = a == null ? "" : a.replaceAll("[\\r\\n]+", " ").strip();
            if (!v.isEmpty() && !named.contains(v) && add.indexOf(CONFLICT_AGENT + ": " + v + "\n") < 0) {
                add.append(CONFLICT_AGENT).append(": ").append(v).append('\n');
            }
        }
        if (add.isEmpty()) {
            return text + "\n";
        }
        boolean block = !parse(text).isEmpty();
        return text + (block ? "\n" : "\n\n") + add;
    }

    /** True when the message carries an {@code AI-Assisted} trailer (yes or partial): it counts as agent work (N-3). */
    public static boolean isAiAssisted(String message) {
        return parse(message).containsKey(ASSISTED);
    }
}
