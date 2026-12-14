package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.TurnResult;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Usage recording (section 11): the sums over a session's {@code assistant.usage} events, subagents included; the model
 * the session's own agent reported last; one line per session in {@code .aisdlc/local/usage/<feature>.jsonl}, in the
 * order of section 11, with no text of a prompt or message.
 */
class UsageRecorderTest {

    @TempDir
    Path tmp;

    static JsonNode event(String type, Map<String, ?> data) {
        return Json.mapper().valueToTree(Map.of("type", type, "id", "e", "timestamp", "2026-12-13T10:00:00Z", "data", data));
    }

    @Test
    void theTallySumsEveryUsageEventAndKeepsTheMainAgentsModel() {
        UsageRecorder.Tally t = new UsageRecorder.Tally();
        t.event(event("assistant.usage", Map.of("model", "claude-sonnet-5.5", "inputTokens", 1000, "outputTokens", 200,
                "cacheReadTokens", 300, "cacheWriteTokens", 4, "reasoningTokens", 5, "cost", 1.0)));
        t.event(event("assistant.usage", Map.of("model", "claude-haiku-4.5", "inputTokens", 10, "outputTokens", 2,
                "parentToolCallId", "call-1", "cost", 0.25)));
        t.event(event("assistant.message", Map.of("content", "secret words")));
        t.event(event("tool.execution_start", Map.of("toolCallId", "x")));
        t.event(null);
        assertThat(t.reportedModel()).isEqualTo("claude-sonnet-5.5");
        assertThat(t.events()).isEqualTo(2);
        UsageLine line = t.line("2026-12-13T10:01:00Z", "order-status", 8, "S-1", "P1-T2", "aisdlc:builder", "sess-1",
                "configured", 1234, "idle");
        assertThat(line.inputTokens()).isEqualTo(1010);
        assertThat(line.outputTokens()).isEqualTo(202);
        assertThat(line.cacheReadTokens()).isEqualTo(300);
        assertThat(line.cacheWriteTokens()).isEqualTo(4);
        assertThat(line.reasoningTokens()).isEqualTo(5);
        assertThat(line.cost()).isEqualTo(1.25);
        assertThat(line.model()).isEqualTo("claude-sonnet-5.5");
        assertThat(line.frontEnd()).isEqualTo("ui");
        assertThat(line.json()).doesNotContain("secret words");

        UsageRecorder.Tally none = new UsageRecorder.Tally();
        assertThat(none.reportedModel()).isNull();
        assertThat(none.line("t", "f", 4, "S-2", null, "a", "s", "configured", 0, "error").model()).isEqualTo("configured");
    }

    @Test
    void onlyTheCallsTheUserStartedArePremiumRequests() {
        // B-19, as CLI 1.0.96 reported a batch grilling session: 8 calls of cost 1.0, one started by the user; 1 request
        UsageRecorder.Tally t = new UsageRecorder.Tally();
        t.event(event("assistant.usage", Map.of("model", "claude-sonnet-5.5", "inputTokens", 100, "cost", 1.0,
                "initiator", "user")));
        for (int i = 0; i < 7; i++) {
            t.event(event("assistant.usage", Map.of("model", "claude-sonnet-5.5", "inputTokens", 100, "cost", 1.0,
                    "initiator", "agent")));
        }
        UsageLine line = t.line("t", "f", 4, "S-1", null, "aisdlc:griller", "s", "configured", 10, "idle");
        assertThat(line.cost()).isEqualTo(1.0);
        assertThat(line.inputTokens()).as("tokens still count every call").isEqualTo(800);
        assertThat(t.events()).isEqualTo(8);
    }

    @Test
    void everyCallsAiCreditsAreSummedAndALineWithoutThemHasNone() throws Exception {
        // B-21, as CLI 1.0.96 reported a griller session through SDK 1.0.34: 9 calls (1 user, 8 agent), 20.1778 credits
        UsageRecorder.Tally t = new UsageRecorder.Tally();
        t.event(event("assistant.usage", Map.of("model", "claude-sonnet-5.5", "cost", 1.0, "initiator", "user",
                "copilotUsage", Map.of("totalNanoAiu", 2_608_950_000L))));
        for (int i = 0; i < 8; i++) {
            t.event(event("assistant.usage", Map.of("model", "claude-sonnet-5.5", "cost", 1.0, "initiator", "agent",
                    "copilotUsage", Map.of("totalNanoAiu", 2_196_106_250L))));
        }
        UsageLine line = t.line("t", "credits-f", 4, "S-1", null, "aisdlc:griller", "s", "configured", 10, "idle");
        assertThat(line.cost()).as("premium requests: the user's call only").isEqualTo(1.0);
        assertThat(line.aiCredits()).as("credits: every call").isCloseTo(20.1778, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(line.json()).contains("\"cost\":1.0,\"aiCredits\":20.17");

        UsageRecorder.Tally none = new UsageRecorder.Tally();
        none.event(event("assistant.usage", Map.of("model", "m", "cost", 1.0)));
        UsageLine old = none.line("t", "credits-f", 4, "S-2", null, "a", "s", "m", 0, "idle");
        assertThat(old.aiCredits()).isNull();
        assertThat(old.json()).doesNotContain("aiCredits");

        UsageRecorder r = new UsageRecorder(new Paths(tmp));
        r.record(line);
        r.record(old);
        assertThat(r.read("credits-f")).extracting(UsageLine::aiCredits).containsExactly(line.aiCredits(), null);
    }

    @Test
    void theCacheLifetimeIsKeptWhenAnEventReportsItAndAbsentOtherwise() throws Exception {
        // slice 2 (DD-31 rule 8; T-26): SDK 1.0.34's usage event has the fields; CLI 1.0.96's log nests them under usage
        UsageRecorder.Tally t = new UsageRecorder.Tally();
        t.event(event("assistant.usage", Map.of("model", "m", "cacheReadTokens", 10, "cacheTtlSeconds", 300,
                "cachePolicyTtlSeconds", 300, "cacheExpiresAt", "2026-12-13T10:05:00.000Z")));
        t.event(event("assistant.usage", Map.of("model", "m", "usage", Map.of("cacheTtlSeconds", 600,
                "cacheExpiresAt", "2026-12-13T10:15:00.000Z"))));
        UsageLine line = t.line("t", "cache-f", 8, "S-1", "P1-T1", "aisdlc:builder", "s", "m", 10, "idle");
        assertThat(line.cacheTtlSeconds()).as("the last value reported").isEqualTo(600L);
        assertThat(line.cachePolicyTtlSeconds()).isEqualTo(300L);
        assertThat(line.cacheExpiresAt()).isEqualTo("2026-12-13T10:15:00.000Z");
        assertThat(line.json()).endsWith("\"outcome\":\"idle\",\"cacheTtlSeconds\":600,\"cachePolicyTtlSeconds\":300,"
                + "\"cacheExpiresAt\":\"2026-12-13T10:15:00.000Z\"}");

        UsageRecorder.Tally none = new UsageRecorder.Tally();
        none.event(event("assistant.usage", Map.of("model", "m", "cost", 1.0)));
        UsageLine plain = none.line("t", "cache-f", 8, "S-2", null, "a", "s", "m", 0, "idle");
        assertThat(plain.json()).doesNotContain("cacheTtlSeconds").doesNotContain("cacheExpiresAt");

        UsageRecorder r = new UsageRecorder(new Paths(tmp));
        r.record(line);
        r.record(plain);
        assertThat(r.read("cache-f")).containsExactly(line, plain);
    }

    @Test
    void aLineIsAppendedInTheOrderOfSection11AndReadBack() throws Exception {
        UsageRecorder r = new UsageRecorder(new Paths(tmp));
        UsageLine a = new UsageLine("2026-12-13T10:00:00Z", "order-status", 4, "S-1", null, "aisdlc:griller", "s-1",
                "claude-sonnet-5.5", 1, 2, 3, 4, 5, 0.5, 1, 60, "ui", "idle");
        UsageLine b = new UsageLine("2026-12-13T10:05:00Z", "order-status", 8, "S-2", "P1-T2", "aisdlc:builder", "s-2",
                "claude-sonnet-5.5", 10, 20, 30, 40, 50, 1.5, 2, 600, "ui", "aborted");
        r.record(a);
        r.record(b);
        Path file = tmp.resolve(".aisdlc/local/usage/order-status.jsonl");
        assertThat(r.file("order-status")).isEqualTo(file);
        String first = Files.readAllLines(file).get(0);
        assertThat(first).startsWith("{\"at\":\"2026-12-13T10:00:00Z\",\"feature\":\"order-status\",\"stage\":4,"
                + "\"step\":\"S-1\",\"work\":null,\"agent\":\"aisdlc:griller\",\"sdkSession\":\"s-1\","
                + "\"model\":\"claude-sonnet-5.5\",\"inputTokens\":1,\"outputTokens\":2,\"cacheReadTokens\":3,"
                + "\"cacheWriteTokens\":4,\"reasoningTokens\":5,\"cost\":0.5,\"usageEvents\":1,\"durationMs\":60,"
                + "\"frontEnd\":\"ui\",\"outcome\":\"idle\"}");
        assertThat(r.read("order-status")).containsExactly(a, b);
        assertThat(r.read("other")).isEmpty();
    }

    @Test
    void theOutcomeWords() {
        assertThat(UsageRecorder.outcome(TurnResult.Outcome.IDLE)).isEqualTo("idle");
        assertThat(UsageRecorder.outcome(TurnResult.Outcome.ERROR)).isEqualTo("error");
        assertThat(UsageRecorder.outcome(TurnResult.Outcome.ABORTED)).isEqualTo("aborted");
        assertThat(UsageRecorder.outcome(TurnResult.Outcome.TIMEOUT)).isEqualTo("timeout");
        assertThat(UsageRecorder.outcome(TurnResult.Outcome.ENGINE_STOPPED)).isEqualTo("engine-stopped");
    }
}
