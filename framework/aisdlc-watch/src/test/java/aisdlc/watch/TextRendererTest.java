package aisdlc.watch;

import static aisdlc.watch.Events.map;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class TextRendererTest {

    private final TextRenderer plain = new TextRenderer(ZoneOffset.UTC, false);
    private final TextRenderer verbose = new TextRenderer(ZoneOffset.UTC, true);

    private List<Item> items() {
        return new ActivityModel(null).acceptAll(new Events()
                .user(0, "please grill")
                .tool(1, "call-1", "task", map("agent_type", "aisdlc:griller", "description", "Round 1"), null)
                .subStarted(2, "call-1", "aisdlc:griller", "Griller", "claude-sonnet-5.5", null)
                .tool(3, "t1", "powershell", map("command", "mvn verify", "description", "Run the build"), "call-1")
                .failed(4, "t1", "BUILD FAILURE", "call-1")
                .tool(5, "t2", "view", map("path", "a.md"), "call-1")
                .done(6, "t2", "line one", "call-1")
                .says(7, "Done with été ✓", "call-1")
                .subCompleted(192, "call-1", "aisdlc:griller", 14)
                .subStarted(193, "call-2", "aisdlc:griller", "Griller", null, null)
                .subFailed(194, "call-2", "aisdlc:griller", "quota")
                .add("permission.requested", 195, map("permissionRequest", map("kind", "url", "url", "https://x.org")))
                .add("permission.completed", 196, map("approved", false))
                .shutdown(200)
                .nodes());
    }

    @Test
    void eachKindHasItsLine() {
        List<String> lines = items().stream().filter(plain::shows).map(plain::line).toList();
        assertThat(lines).containsExactly(
                "10:00:00  main           you: please grill",
                "10:00:01  main           task  aisdlc:griller: Round 1",
                "10:00:02  griller        >> griller started (claude-sonnet-5.5)",
                "10:00:03  griller        powershell  Run the build",
                "10:00:04  griller        FAILED powershell: BUILD FAILURE",
                "10:00:05  griller        view  a.md",
                "10:00:07  griller        says: Done with ?t? ?",
                "10:03:12  griller        << griller finished: 14 tool calls, 3m 10s",
                "10:03:13  griller#2      >> griller#2 started",
                "10:03:14  griller#2      !! griller#2 failed: quota",
                "10:03:15  main           waiting for your approval: url: https://x.org",
                "10:03:16  main           approval: denied",
                "10:03:20  main           -- session ended");
    }

    @Test
    void verboseAddsEveryCompletionWithItsDuration() {
        List<String> lines = items().stream().filter(verbose::shows).map(verbose::line).toList();
        assertThat(lines).contains("10:00:06  griller        done view (1.0s): line one",
                "10:00:04  griller        FAILED powershell (1.0s): BUILD FAILURE");
    }

    @Test
    void linesAreAsciiAndUseTheLocalZone() {
        TextRenderer other = new TextRenderer(ZoneId.of("Europe/Amsterdam"), false);
        String line = other.line(items().get(0));
        assertThat(line).startsWith("11:00:00  main");
        assertThat(TextRenderer.ascii("aé\tb\n😀")).isEqualTo("a? b ?");
    }

    @Test
    void theTableListsEveryAgent() {
        ActivityModel m = new ActivityModel(null);
        m.acceptAll(new Events()
                .start(0, "s")
                .subStarted(2, "c1", "aisdlc:griller", "Griller", "claude-sonnet-5.5", null)
                .tool(3, "t", "view", map("path", "a"), "c1")
                .subCompleted(192, "c1", "aisdlc:griller", null)
                .subStarted(193, "c2", "explore", "Explore", "claude-haiku-5", null)
                .nodes());
        List<String> table = plain.table(m.agents(), Events.T0.plusSeconds(200));
        assertThat(table.get(0)).startsWith("AGENT").contains("NAME").contains("MODEL").contains("STATE")
                .contains("TOOLS").contains("STARTED").contains("TIME");
        assertThat(table.get(1)).startsWith("main").contains("running");
        assertThat(table.get(2)).contains("griller").contains("aisdlc:griller").contains("claude-sonnet-5.5")
                .contains("done").contains(" 1 ").contains("10:00:02").endsWith("3m 10s");
        assertThat(table.get(3)).contains("explore").contains("running").endsWith("7.0s");
        assertThat(table).hasSize(4);
    }

    @Test
    void durationsReadWell() {
        assertThat(Summaries.duration(java.time.Duration.ofMillis(400))).isEqualTo("0.4s");
        assertThat(Summaries.duration(java.time.Duration.ofSeconds(42))).isEqualTo("42s");
        assertThat(Summaries.duration(java.time.Duration.ofSeconds(190))).isEqualTo("3m 10s");
        assertThat(Summaries.duration(java.time.Duration.ofMinutes(65))).isEqualTo("1h 05m");
        assertThat(Summaries.duration(null)).isEmpty();
    }
}
