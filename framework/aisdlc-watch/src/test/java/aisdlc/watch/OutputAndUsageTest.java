package aisdlc.watch;

import static aisdlc.watch.Events.map;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Partial output, usage and session.idle in the model (spec 10.1), and how the terminal text treats them. */
class OutputAndUsageTest {

    private static Events fixture() {
        return new Events()
                .start(0, "s-1")
                .user(1, "run the build")
                .tool(2, "t1", "powershell", map("command", "mvn verify"), null)
                .add("tool.execution_partial_result", 3, map("toolCallId", "t1", "partialOutput", "[INFO] one\n[INFO] two\n"))
                .add("tool.execution_partial_result", 4, map("toolCallId", "t1", "partialOutput", "x".repeat(900) + "\r\n\r\n[INFO] three"))
                .done(5, "t1", "ok", null)
                .add("assistant.usage", 6, map("model", "claude-sonnet-5.5", "inputTokens", 1200, "outputTokens", 300,
                        "cacheReadTokens", 50, "cacheWriteTokens", 7, "reasoningTokens", 11, "cost", 1))
                .add("session.idle", 7, map());
    }

    @Test
    void partialResultsGiveOneOutputItemPerLineCutTo400() {
        ActivityModel model = new ActivityModel(null);
        List<Item> items = model.acceptAll(fixture().nodes());
        List<Item> output = items.stream().filter(i -> i.kind() == Item.Kind.OUTPUT).toList();
        assertThat(output).extracting(Item::summary).hasSize(4);
        assertThat(output.get(0).summary()).isEqualTo("[INFO] one");
        assertThat(output.get(1).summary()).isEqualTo("[INFO] two");
        assertThat(output.get(2).summary()).hasSize(ActivityModel.OUTPUT_LINE);
        assertThat(output.get(3).summary()).isEqualTo("[INFO] three");
        assertThat(output).allSatisfy(i -> {
            assertThat(i.detail()).isEqualTo("t1");
            assertThat(i.tool()).isEqualTo("powershell");
            assertThat(i.agentLabel()).isEqualTo("main");
        });
    }

    @Test
    void outputOfASubagentsCallBelongsToTheSubagent() {
        List<Item> items = new ActivityModel(null).acceptAll(new Events()
                .tool(1, "call-1", "task", map("agent_type", "aisdlc:builder"), null)
                .subStarted(2, "call-1", "aisdlc:builder", "Builder", "m", null)
                .tool(3, "t1", "powershell", map("command", "x"), "call-1")
                .add("tool.execution_partial_result", 4, map("toolCallId", "t1", "partialOutput", "line"))
                .nodes());
        Item out = items.stream().filter(i -> i.kind() == Item.Kind.OUTPUT).findFirst().orElseThrow();
        assertThat(out.agentLabel()).isEqualTo("builder");
    }

    @Test
    void usageGivesAnItemAndAddsToTheAgentsTotals() {
        ActivityModel model = new ActivityModel(null);
        List<Item> items = model.acceptAll(fixture().nodes());
        Item usage = items.stream().filter(i -> i.kind() == Item.Kind.USAGE).findFirst().orElseThrow();
        assertThat(usage.summary()).isEqualTo("in 1200, out 300, cache read 50, cache write 7, reasoning 11");
        assertThat(usage.detail()).isEqualTo("claude-sonnet-5.5");
        model.acceptAll(new Events().add("assistant.usage", 8, map("model", "claude-sonnet-5.5", "inputTokens", 10, "outputTokens", 5)).nodes());
        Agent main = model.main();
        assertThat(main.inputTokens()).isEqualTo(1210);
        assertThat(main.outputTokens()).isEqualTo(305);
        assertThat(main.cacheReadTokens()).isEqualTo(50);
        assertThat(main.cacheWriteTokens()).isEqualTo(7);
        assertThat(main.reasoningTokens()).isEqualTo(11);
        assertThat(main.totalTokens()).isEqualTo(1515);
        assertThat(main.usageEvents()).isEqualTo(2);
        assertThat(main.model()).isEqualTo("claude-sonnet-5.5");
    }

    @Test
    void usageOfASubagentCountsForTheSubagentOnly() {
        ActivityModel model = new ActivityModel(null);
        model.acceptAll(new Events()
                .tool(1, "call-1", "task", map("agent_type", "aisdlc:builder"), null)
                .subStarted(2, "call-1", "aisdlc:builder", "Builder", "m", null)
                .add("assistant.usage", 3, map("model", "m", "inputTokens", 100, "outputTokens", 20, "parentToolCallId", "call-1"))
                .nodes());
        assertThat(model.main().inputTokens()).isZero();
        assertThat(model.agents().get(1).inputTokens()).isEqualTo(100);
    }

    @Test
    void sessionIdleEndsTheTurnAndShowsNothing() {
        ActivityModel model = new ActivityModel(null);
        List<Item> before = model.acceptAll(fixture().nodes());
        assertThat(model.idle()).isTrue();
        assertThat(model.turns()).isEqualTo(1);
        assertThat(before).extracting(Item::kind).doesNotContain(Item.Kind.SESSION_ENDED);
        List<Item> idleOnly = model.acceptAll(new Events().add("session.idle", 9, map()).nodes());
        assertThat(idleOnly).isEmpty();
        assertThat(model.turns()).isEqualTo(2);
        model.acceptAll(new Events().user(10, "again").nodes());
        assertThat(model.idle()).isFalse();
        assertThat(model.main().state()).isEqualTo(Agent.State.RUNNING);
    }

    @Test
    void theTerminalTextHidesOutputAndShowsUsageOnlyWithVerbose() {
        List<Item> items = new ActivityModel(null).acceptAll(fixture().nodes());
        TextRenderer plain = new TextRenderer(ZoneOffset.UTC, false);
        TextRenderer verbose = new TextRenderer(ZoneOffset.UTC, true);
        assertThat(items.stream().filter(plain::shows).map(Item::kind)).doesNotContain(Item.Kind.OUTPUT, Item.Kind.USAGE);
        assertThat(items.stream().filter(verbose::shows).map(Item::kind)).contains(Item.Kind.USAGE)
                .doesNotContain(Item.Kind.OUTPUT);
        Item usage = items.stream().filter(i -> i.kind() == Item.Kind.USAGE).findFirst().orElseThrow();
        assertThat(verbose.line(usage)).isEqualTo("10:00:06  main           usage: in 1200, out 300, cache read 50, "
                + "cache write 7, reasoning 11 (claude-sonnet-5.5)");
    }
}
