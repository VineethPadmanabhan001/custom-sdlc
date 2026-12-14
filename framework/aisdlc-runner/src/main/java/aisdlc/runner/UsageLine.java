package aisdlc.runner;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One line of {@code .aisdlc/local/usage/<feature>.jsonl} (section 11): one agent step's session, from its start to the
 * end of its turn. The token fields and {@code cost} are sums over the session's {@code assistant.usage} events,
 * subagents included. No prompt or message text is in it.
 *
 * @param at               when the session ended (ISO-8601)
 * @param feature          the feature
 * @param stage            the stage the step was issued in
 * @param step             the engine's step ID (never the token)
 * @param work             the work item ({@code P1-T2}), or null
 * @param agent            the qualified agent ({@code aisdlc:builder})
 * @param sdkSession       the SDK session ID
 * @param model            the model the session's own agent reported last; the configured model when it reported none
 * @param cost             premium requests: the calls the user started ({@link aisdlc.copilot.EngineEvents#billedCost})
 * @param aiCredits        AI credits, the sum of every call's {@code copilotUsage.totalNanoAiu} (B-21); null when the
 *                         engine reported none
 * @param usageEvents      how many {@code assistant.usage} events were summed
 * @param durationMs       from the prompt to the end of the turn
 * @param frontEnd         {@code ui}
 * @param outcome          {@code idle}, {@code error}, {@code aborted}, {@code timeout} or {@code engine-stopped}
 * @param cacheTtlSeconds  the cache's lifetime the last usage event reported (slice 2, T-26), or null
 * @param cachePolicyTtlSeconds the cache policy's lifetime the last usage event reported, or null
 * @param cacheExpiresAt   when the cache expires, as the last usage event reported it, or null
 */
public record UsageLine(String at, String feature, int stage, String step, String work, String agent, String sdkSession,
                        String model, long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens,
                        long reasoningTokens, double cost, Double aiCredits, int usageEvents, long durationMs,
                        String frontEnd, String outcome, Long cacheTtlSeconds, Long cachePolicyTtlSeconds,
                        String cacheExpiresAt) {

    /**
     * A line without the cache's lifetime (slice 2, DD-31 rule 8; T-26): the engine reported none, or the line was
     * written before slice 2.
     */
    public UsageLine(String at, String feature, int stage, String step, String work, String agent, String sdkSession,
                     String model, long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens,
                     long reasoningTokens, double cost, Double aiCredits, int usageEvents, long durationMs,
                     String frontEnd, String outcome) {
        this(at, feature, stage, step, work, agent, sdkSession, model, inputTokens, outputTokens, cacheReadTokens,
                cacheWriteTokens, reasoningTokens, cost, aiCredits, usageEvents, durationMs, frontEnd, outcome, null, null,
                null);
    }

    /** A line with no AI credits (lines written before B-21, and engines that report none). */
    public UsageLine(String at, String feature, int stage, String step, String work, String agent, String sdkSession,
                     String model, long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens,
                     long reasoningTokens, double cost, int usageEvents, long durationMs, String frontEnd,
                     String outcome) {
        this(at, feature, stage, step, work, agent, sdkSession, model, inputTokens, outputTokens, cacheReadTokens,
                cacheWriteTokens, reasoningTokens, cost, null, usageEvents, durationMs, frontEnd, outcome);
    }

    public static final String IDLE = "idle";
    public static final String ERROR = "error";
    public static final String ABORTED = "aborted";
    public static final String TIMEOUT = "timeout";
    public static final String ENGINE_STOPPED = "engine-stopped";

    /** The line's fields in section 11's order. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", at);
        m.put("feature", feature);
        m.put("stage", stage);
        m.put("step", step);
        m.put("work", work);
        m.put("agent", agent);
        m.put("sdkSession", sdkSession);
        m.put("model", model);
        m.put("inputTokens", inputTokens);
        m.put("outputTokens", outputTokens);
        m.put("cacheReadTokens", cacheReadTokens);
        m.put("cacheWriteTokens", cacheWriteTokens);
        m.put("reasoningTokens", reasoningTokens);
        m.put("cost", cost);
        if (aiCredits != null) {
            m.put("aiCredits", aiCredits);
        }
        m.put("usageEvents", usageEvents);
        m.put("durationMs", durationMs);
        m.put("frontEnd", frontEnd);
        m.put("outcome", outcome);
        if (cacheTtlSeconds != null) {
            m.put("cacheTtlSeconds", cacheTtlSeconds);
        }
        if (cachePolicyTtlSeconds != null) {
            m.put("cachePolicyTtlSeconds", cachePolicyTtlSeconds);
        }
        if (cacheExpiresAt != null) {
            m.put("cacheExpiresAt", cacheExpiresAt);
        }
        return m;
    }

    /** The line as written: one compact JSON object. */
    public String json() {
        return Json.compact(toMap());
    }

    /** Reads one written line; unknown fields are ignored, missing ones are zero or null. */
    public static UsageLine of(JsonNode n) {
        return new UsageLine(text(n, "at"), text(n, "feature"), n.path("stage").asInt(0), text(n, "step"),
                text(n, "work"), text(n, "agent"), text(n, "sdkSession"), text(n, "model"),
                n.path("inputTokens").asLong(0), n.path("outputTokens").asLong(0), n.path("cacheReadTokens").asLong(0),
                n.path("cacheWriteTokens").asLong(0), n.path("reasoningTokens").asLong(0), n.path("cost").asDouble(0),
                n.path("aiCredits").isNumber() ? n.path("aiCredits").asDouble() : null,
                n.path("usageEvents").asInt(0), n.path("durationMs").asLong(0), text(n, "frontEnd"),
                text(n, "outcome"), number(n, "cacheTtlSeconds"), number(n, "cachePolicyTtlSeconds"),
                text(n, "cacheExpiresAt"));
    }

    private static Long number(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v != null && v.isNumber() ? v.asLong() : null;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
}
