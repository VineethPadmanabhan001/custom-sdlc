package aisdlc.runner;

import aisdlc.copilot.EngineEvents;
import aisdlc.copilot.TurnResult;
import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Usage of the UI's agent steps (section 11; D-044): one line per session in
 * {@code .aisdlc/local/usage/<feature>.jsonl}, which agents cannot write (the guards protect {@code .aisdlc/local}). Only
 * the runner thread appends; WP36's usage page reads with {@link #read}.
 *
 * <p>The figures come from the session's {@code assistant.usage} events only (laptop check 9b): {@link Tally} sums them
 * as they arrive, subagents included, and keeps the model the session's own agent reported last, which feeds the
 * {@code AI-Model-Reported} trailer (6.2).
 */
public final class UsageRecorder {

    private final Paths paths;

    public UsageRecorder(Paths paths) {
        this.paths = Objects.requireNonNull(paths, "paths");
    }

    /** {@code .aisdlc/local/usage/<feature>.jsonl}. */
    public Path file(String feature) {
        return paths.usageFile(feature);
    }

    /** Appends one line. */
    public UsageLine record(UsageLine line) {
        Path f = file(line.feature());
        try {
            Files.createDirectories(f.getParent());
            Files.writeString(f, line.json() + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write " + paths.rel(f) + ": " + e.getMessage(), e);
        }
        return line;
    }

    /** The feature's lines, oldest first; none when there is no file. Lines that cannot be read are skipped. */
    public List<UsageLine> read(String feature) {
        Path f = file(feature);
        List<UsageLine> out = new ArrayList<>();
        if (!Files.isRegularFile(f)) {
            return out;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(f, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read " + paths.rel(f) + ": " + e.getMessage(), e);
        }
        for (String l : lines) {
            if (l.isBlank()) {
                continue;
            }
            try {
                out.add(UsageLine.of(Json.parse(l)));
            } catch (RuntimeException e) {
                // a damaged line is skipped
            }
        }
        return out;
    }

    /** The outcome word of a turn result (section 11). */
    public static String outcome(TurnResult.Outcome outcome) {
        if (outcome == null) {
            return UsageLine.ERROR;
        }
        return switch (outcome) {
            case IDLE -> UsageLine.IDLE;
            case ERROR -> UsageLine.ERROR;
            case ABORTED -> UsageLine.ABORTED;
            case TIMEOUT -> UsageLine.TIMEOUT;
            case ENGINE_STOPPED -> UsageLine.ENGINE_STOPPED;
        };
    }

    /**
     * One session's usage, summed as its events arrive (on the engine's threads; thread-safe). Only
     * {@code assistant.usage} events count.
     */
    public static final class Tally {

        private long inputTokens;
        private long outputTokens;
        private long cacheReadTokens;
        private long cacheWriteTokens;
        private long reasoningTokens;
        private double cost;
        private double credits;
        private boolean creditsSeen;
        private int events;
        private String reportedModel;
        private Long cacheTtlSeconds;
        private Long cachePolicyTtlSeconds;
        private String cacheExpiresAt;

        /** Takes one session event; anything but {@code assistant.usage} is ignored. Never throws. */
        public synchronized void event(JsonNode event) {
            if (!EngineEvents.ASSISTANT_USAGE.equals(EngineEvents.type(event))) {
                return;
            }
            JsonNode d = event.path("data");
            inputTokens += d.path("inputTokens").asLong(0);
            outputTokens += d.path("outputTokens").asLong(0);
            cacheReadTokens += d.path("cacheReadTokens").asLong(0);
            cacheWriteTokens += d.path("cacheWriteTokens").asLong(0);
            reasoningTokens += d.path("reasoningTokens").asLong(0);
            cost += EngineEvents.billedCost(d); // B-19: only the calls the user started are premium requests
            Double c = EngineEvents.credits(d); // B-21: every call is billed in AI credits
            if (c != null) {
                credits += c;
                creditsSeen = true;
            }
            events++;
            cacheLifetime(d);
            JsonNode parent = d.get("parentToolCallId");
            String model = d.path("model").asText("");
            if ((parent == null || parent.isNull() || parent.asText().isBlank()) && !model.isBlank()) {
                reportedModel = model;
            }
        }

        /**
         * The cache's lifetime (slice 2, DD-31 rule 8; T-26): the last values an event reported, at the event's top level
         * or under {@code usage}. CLI 1.0.96 writes {@code cacheTtlSeconds} and {@code cacheExpiresAt} in its session
         * log; whether the SDK's events carry them is a deferred model check.
         */
        private void cacheLifetime(JsonNode d) {
            for (JsonNode n : new JsonNode[] {d, d.path("usage")}) {
                if (n.path("cacheTtlSeconds").isNumber()) {
                    cacheTtlSeconds = n.path("cacheTtlSeconds").asLong();
                }
                if (n.path("cachePolicyTtlSeconds").isNumber()) {
                    cachePolicyTtlSeconds = n.path("cachePolicyTtlSeconds").asLong();
                }
                if (n.path("cacheExpiresAt").isTextual() && !n.path("cacheExpiresAt").asText().isBlank()) {
                    cacheExpiresAt = n.path("cacheExpiresAt").asText();
                }
            }
        }

        /**
         * The model of the last {@code assistant.usage} event that has no {@code parentToolCallId}: what the session's own
         * agent ran on (6.2). Null when it reported none.
         */
        public synchronized String reportedModel() {
            return reportedModel;
        }

        public synchronized int events() {
            return events;
        }

        /** The AI credits summed so far (B-21); null while no event reported any. */
        public synchronized Double credits() {
            return creditsSeen ? credits : null;
        }

        /** The session's line. {@code configuredModel} stands in when the agent reported no model. */
        public synchronized UsageLine line(String at, String feature, int stage, String step, String work, String agent,
                                           String sdkSession, String configuredModel, long durationMs, String outcome) {
            return new UsageLine(at, feature, stage, step, work, agent, sdkSession,
                    reportedModel != null ? reportedModel : configuredModel, inputTokens, outputTokens,
                    cacheReadTokens, cacheWriteTokens, reasoningTokens, cost, credits(), events, durationMs, "ui",
                    outcome, cacheTtlSeconds, cachePolicyTtlSeconds, cacheExpiresAt);
        }
    }
}
