package aisdlc.watch;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * One agent of a session: the main session ({@code main}) or a subagent, keyed by the {@code toolCallId} of the
 * {@code task} call that started it. The label is the short name ({@code aisdlc:griller} gives {@code griller}),
 * with {@code #2}, {@code #3} for later agents of the same name.
 */
public final class Agent {

    public enum State {
        RUNNING, DONE, FAILED;

        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final String MAIN = "main";

    private final String key;
    private String label;
    private String name;
    private String displayName;
    private String description;
    private String model;
    private final String parentKey;
    private State state = State.RUNNING;
    private Instant startedAt;
    private Instant endedAt;
    private int toolCalls;
    private Integer reportedToolCalls;
    private Long reportedMillis;
    private String failure;
    private long inputTokens;
    private long outputTokens;
    private long cacheReadTokens;
    private long cacheWriteTokens;
    private long reasoningTokens;
    private int usageEvents;

    Agent(String key, String label, String parentKey, Instant startedAt) {
        this.key = key;
        this.label = label;
        this.parentKey = parentKey;
        this.startedAt = startedAt;
    }

    static Agent main(Instant startedAt) {
        return new Agent("", MAIN, null, startedAt);
    }

    /** The {@code toolCallId} that started it; empty for the main session. */
    public String key() {
        return key;
    }

    public boolean isMain() {
        return key.isEmpty();
    }

    public String label() {
        return label;
    }

    /** The qualified name, such as {@code aisdlc:griller}; null for the main session or when not known. */
    public String name() {
        return name;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public String model() {
        return model;
    }

    /** The key of the agent that started this one (empty for the main session); null for the main session itself. */
    public String parentKey() {
        return parentKey;
    }

    public State state() {
        return state;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant endedAt() {
        return endedAt;
    }

    /** The tool calls: the count the CLI reported when the agent finished, else the calls seen so far. */
    public int toolCalls() {
        return reportedToolCalls != null ? reportedToolCalls : toolCalls;
    }

    public String failure() {
        return failure;
    }

    /** Input tokens of every {@code assistant.usage} event seen for this agent. */
    public long inputTokens() {
        return inputTokens;
    }

    public long outputTokens() {
        return outputTokens;
    }

    public long cacheReadTokens() {
        return cacheReadTokens;
    }

    public long cacheWriteTokens() {
        return cacheWriteTokens;
    }

    public long reasoningTokens() {
        return reasoningTokens;
    }

    /** Input plus output tokens (cache and reasoning counts are kept apart). */
    public long totalTokens() {
        return inputTokens + outputTokens;
    }

    /** How many {@code assistant.usage} events were added. */
    public int usageEvents() {
        return usageEvents;
    }

    /**
     * Time taken: the CLI's own duration when it reported one, else from start to end, else from start to
     * {@code until} while it runs. Null when the start is not known.
     */
    public Duration elapsed(Instant until) {
        if (reportedMillis != null && state != State.RUNNING) {
            return Duration.ofMillis(reportedMillis);
        }
        if (startedAt == null) {
            return null;
        }
        Instant end = endedAt != null ? endedAt : until;
        if (end == null || end.isBefore(startedAt)) {
            return null;
        }
        return Duration.between(startedAt, end);
    }

    /**
     * True when {@code query} names this agent, case-insensitive: {@code main} for the main session; for a subagent
     * its qualified name, display name, short name or label.
     */
    public boolean matches(String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String q = query.trim();
        if (isMain()) {
            return q.equalsIgnoreCase(MAIN);
        }
        return q.equalsIgnoreCase(name) || q.equalsIgnoreCase(displayName) || q.equalsIgnoreCase(shortName(name))
                || q.equalsIgnoreCase(label) || q.equalsIgnoreCase(baseLabel(label));
    }

    /** {@code aisdlc:griller} gives {@code griller}. */
    public static String shortName(String qualified) {
        if (qualified == null) {
            return null;
        }
        int i = qualified.lastIndexOf(':');
        return i >= 0 ? qualified.substring(i + 1) : qualified;
    }

    private static String baseLabel(String label) {
        int i = label.indexOf('#');
        return i > 0 ? label.substring(0, i) : label;
    }

    // ---- changes, made by the models that fold events ----

    void identify(String label, String name, String displayName, String description, String model) {
        this.label = label;
        this.name = blankToNull(name);
        this.displayName = blankToNull(displayName);
        this.description = blankToNull(description);
        if (model != null && !model.isBlank()) {
            this.model = model;
        }
    }

    void model(String model) {
        if (model != null && !model.isBlank()) {
            this.model = model;
        }
    }

    void startedAt(Instant at) {
        if (startedAt == null) {
            startedAt = at;
        }
    }

    void addUsage(long input, long output, long cacheRead, long cacheWrite, long reasoning) {
        inputTokens += Math.max(0, input);
        outputTokens += Math.max(0, output);
        cacheReadTokens += Math.max(0, cacheRead);
        cacheWriteTokens += Math.max(0, cacheWrite);
        reasoningTokens += Math.max(0, reasoning);
        usageEvents++;
    }

    void countToolCall() {
        toolCalls++;
    }

    void finish(Instant at, Integer reportedCalls, Long millis) {
        state = State.DONE;
        endedAt = at;
        reportedToolCalls = reportedCalls;
        reportedMillis = millis;
    }

    void fail(Instant at, String reason) {
        state = State.FAILED;
        endedAt = at;
        failure = reason;
    }

    void running() {
        state = State.RUNNING;
        endedAt = null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
