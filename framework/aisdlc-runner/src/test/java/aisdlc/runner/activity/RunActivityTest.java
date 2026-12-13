package aisdlc.runner.activity;

import static aisdlc.runner.activity.SessionEvents.map;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.watch.SessionFinder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunActivityTest {

    @TempDir
    Path dir;

    private final Clock clock = Clock.fixed(SessionEvents.T0.plusSeconds(100));

    private RunActivity activity(int items, int outputLines) {
        return new RunActivity("order-status", items, outputLines, clock);
    }

    /** Feeds the events to the session, as the engine's listener would. */
    private void feed(RunActivity a, String session, SessionEvents events) {
        events.nodes().forEach(n -> a.event(session, n));
    }

    private static final class Recorder implements RunActivity.Listener {
        final List<ItemView> items = new ArrayList<>();
        final List<ItemView> output = new ArrayList<>();
        final List<AgentView> usage = new ArrayList<>();
        int agentLists;

        @Override
        public void item(ItemView item) {
            items.add(item);
        }

        @Override
        public void agents(List<AgentView> agents) {
            agentLists++;
        }

        @Override
        public void output(ItemView line) {
            output.add(line);
        }

        @Override
        public void usage(AgentView agent) {
            usage.add(agent);
        }
    }

    @Test
    void itemsGetIncreasingSequenceNumbers() {
        RunActivity a = activity(100, 10);
        SessionEvents ev = new SessionEvents().start(0, "s1").user(1, "go");
        for (int i = 0; i < 5; i++) {
            ev.says(2 + i, "message " + i, null);
        }
        feed(a, "s1", ev);
        List<ItemView> items = a.items(0);
        assertThat(items).hasSize(6);
        assertThat(items).extracting(ItemView::seq).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(a.lastSeq()).isEqualTo(6);
        assertThat(items.get(0).kind()).isEqualTo("prompt");
        assertThat(items.get(1).time()).isEqualTo(SessionEvents.T0.plusSeconds(2).toString());
    }

    @Test
    void theRingBufferKeepsTheNewestItemsOnly() {
        RunActivity a = activity(5, 10);
        SessionEvents ev = new SessionEvents().start(0, "s1");
        for (int i = 1; i <= 12; i++) {
            ev.says(i, "message " + i, null);
        }
        feed(a, "s1", ev);
        assertThat(a.items(0)).extracting(ItemView::summary)
                .containsExactly("message 8", "message 9", "message 10", "message 11", "message 12");
        assertThat(a.items(0)).extracting(ItemView::seq).containsExactly(8L, 9L, 10L, 11L, 12L);
        assertThat(a.snapshot(2)).extracting(ItemView::summary).containsExactly("message 11", "message 12");
        assertThat(a.snapshot(200)).hasSize(5);
    }

    @Test
    void aReconnectGetsEveryLaterItemStillInTheBuffer() {
        RunActivity a = activity(5, 10);
        SessionEvents ev = new SessionEvents().start(0, "s1");
        for (int i = 1; i <= 8; i++) {
            ev.says(i, "message " + i, null);
        }
        feed(a, "s1", ev);
        assertThat(a.items(6)).extracting(ItemView::seq).containsExactly(7L, 8L);
        assertThat(a.items(8)).isEmpty();
        // an id older than the buffer gets all that is left
        assertThat(a.items(1)).extracting(ItemView::seq).containsExactly(4L, 5L, 6L, 7L, 8L);
        Recorder r = new Recorder();
        try (Subscription s = a.subscribe(6, r)) {
            assertThat(r.items).extracting(ItemView::seq).containsExactly(7L, 8L);
            assertThat(r.agentLists).isEqualTo(1);
            feed(a, "s1", new SessionEvents().says(20, "later", null));
            assertThat(r.items).extracting(ItemView::summary).containsExactly("message 7", "message 8", "later");
        }
        feed(a, "s1", new SessionEvents().says(21, "after close", null));
        assertThat(r.items).hasSize(3);
    }

    @Test
    void theMainAgentIsRelabelledWithTheStepsAgent() {
        RunActivity a = activity(100, 10);
        a.openTrack("s1", "aisdlc:griller", "step-4");
        feed(a, "s1", new SessionEvents().start(0, "s1").user(1, "go")
                .tool(2, "c1", "task", map("agent_type", "aisdlc:builder", "description", "build it"), null)
                .subStarted(3, "c1", "aisdlc:builder", "claude-sonnet-5.5", null)
                .tool(4, "t1", "view", map("path", "a.md"), "c1")
                .says(5, "I am the builder", "c1")
                .says(6, "I am the griller", null));
        List<AgentView> agents = a.agents();
        assertThat(agents).extracting(AgentView::label).containsExactly("griller", "builder");
        assertThat(agents.get(0).key()).isEqualTo("s1.main");
        assertThat(agents.get(0).name()).isEqualTo("aisdlc:griller");
        assertThat(agents.get(0).stepId()).isEqualTo("step-4");
        assertThat(agents.get(0).session()).isEqualTo("s1");
        assertThat(agents.get(0).model()).isEqualTo("claude-sonnet-5.5");
        assertThat(agents.get(0).state()).isEqualTo("running");
        assertThat(agents.get(1).key()).isEqualTo("s1.c1");
        assertThat(agents.get(1).toolCalls()).isEqualTo(1);
        assertThat(agents.get(1).stepId()).isEqualTo("step-4");
        List<ItemView> items = a.items(0);
        assertThat(items).filteredOn(i -> i.summary() != null && i.summary().contains("griller")).extracting(ItemView::label)
                .containsOnly("griller");
        assertThat(items).filteredOn(i -> "I am the builder".equals(i.summary())).extracting(ItemView::label).containsOnly("builder");
        assertThat(items).filteredOn(i -> "prompt".equals(i.kind())).extracting(ItemView::agentKey).containsExactly("s1.main");
        assertThat(items).extracting(ItemView::label).doesNotContain("main");
    }

    @Test
    void aTrackWithoutAStepAgentKeepsMain() {
        RunActivity a = activity(100, 10);
        feed(a, "s9", new SessionEvents().start(0, "s9").user(1, "hello"));
        assertThat(a.agents()).extracting(AgentView::label).containsExactly("main");
        assertThat(a.items(0).get(0).label()).isEqualTo("main");
    }

    @Test
    void theNewestTrackIsFirstAndAnEndedTrackShowsDoneOrFailed() {
        RunActivity a = activity(100, 10);
        a.openTrack("s1", "aisdlc:griller", "step-1");
        feed(a, "s1", new SessionEvents().start(0, "s1").user(1, "go"));
        a.openTrack("s2", "aisdlc:builder", "step-2");
        feed(a, "s2", new SessionEvents().start(2, "s2").user(3, "go"));
        assertThat(a.agents()).extracting(AgentView::label).containsExactly("builder", "griller");
        a.endTrack("s1", true);
        a.endTrack("s2", false);
        assertThat(a.agent("s1.main").orElseThrow().state()).isEqualTo("done");
        assertThat(a.agent("s2.main").orElseThrow().state()).isEqualTo("failed");
        assertThat(a.agent("s1.main").orElseThrow().tookMs()).isNotNull();
        assertThat(a.agent("nope")).isEmpty();
    }

    @Test
    void outputLinesAreKeptPerToolCallAndStayOutOfTheRunsStream() {
        RunActivity a = activity(100, 3);
        a.openTrack("s1", "aisdlc:builder", "step-1");
        Recorder r = new Recorder();
        a.subscribe(0, r);
        feed(a, "s1", new SessionEvents().start(0, "s1")
                .tool(1, "t1", "powershell", map("command", "mvn verify"), null)
                .partial(2, "t1", "line 1\nline 2\nline 3\nline 4\nline 5\n", null)
                .tool(3, "t2", "powershell", map("command", "git status"), null)
                .partial(4, "t2", "clean", null)
                .done(5, "t1", "ok", null));
        assertThat(a.items(0)).extracting(ItemView::kind).doesNotContain("tool.output");
        assertThat(r.items).extracting(ItemView::kind).doesNotContain("tool.output");
        assertThat(r.output).extracting(ItemView::summary).containsExactly("line 1", "line 2", "line 3", "line 4", "line 5", "clean");
        assertThat(a.outputOf("s1", "t1")).extracting(ItemView::summary).containsExactly("line 3", "line 4", "line 5");
        assertThat(a.outputOf("s1", "t2")).extracting(ItemView::summary).containsExactly("clean");
        assertThat(a.outputOf("s1", "nope")).isEmpty();
        List<ItemView> mine = a.agentItems("s1.main", 0);
        assertThat(mine).extracting(ItemView::seq).isSorted();
        assertThat(mine).extracting(ItemView::kind).contains("tool", "tool.output", "tool.done");
        assertThat(mine.stream().filter(ItemView::isOutput).map(ItemView::detail)).containsOnly("t1", "t2");
        assertThat(a.agentItems("s1.other", 0)).isEmpty();
    }

    @Test
    void anAgentStreamHasOnlyThatAgentsItemsAndOutput() {
        RunActivity a = activity(100, 10);
        a.openTrack("s1", "aisdlc:griller", "step-1");
        feed(a, "s1", new SessionEvents().start(0, "s1")
                .tool(1, "c1", "task", map("agent_type", "aisdlc:builder"), null)
                .subStarted(2, "c1", "aisdlc:builder", "m", null)
                .tool(3, "t1", "powershell", map("command", "mvn verify"), "c1")
                .partial(4, "t1", "early", "c1")
                .says(5, "main speaks", null));
        Recorder r = new Recorder();
        try (Subscription s = a.subscribeAgent("s1.c1", 0, r)) {
            assertThat(r.items).extracting(ItemView::kind).containsExactly("agent.started", "tool");
            assertThat(r.output).extracting(ItemView::summary).containsExactly("early");
            feed(a, "s1", new SessionEvents().partial(6, "t1", "late", "c1").says(7, "main again", null)
                    .says(8, "builder speaks", "c1"));
            assertThat(r.output).extracting(ItemView::summary).containsExactly("early", "late");
            assertThat(r.items).extracting(ItemView::summary).contains("builder speaks").doesNotContain("main again");
        }
    }

    @Test
    void usageGivesTheAgentsTokenTotalsAndAUsageEvent() {
        RunActivity a = activity(100, 10);
        a.openTrack("s1", "aisdlc:griller", "step-1");
        Recorder r = new Recorder();
        a.subscribe(0, r);
        feed(a, "s1", new SessionEvents().start(0, "s1").user(1, "go").usage(2, "claude-sonnet-5.5", 1000, 200, null)
                .usage(3, "claude-sonnet-5.5", 500, 100, null));
        AgentView main = a.agent("s1.main").orElseThrow();
        assertThat(main.inputTokens()).isEqualTo(1500);
        assertThat(main.outputTokens()).isEqualTo(300);
        assertThat(r.usage).hasSize(2);
        assertThat(r.usage.get(1).inputTokens()).isEqualTo(1500);
        assertThat(r.items).extracting(ItemView::kind).doesNotContain("usage");
        assertThat(a.items(0)).extracting(ItemView::kind).doesNotContain("usage");
    }

    @Test
    void sessionIdleIsNotShown() {
        RunActivity a = activity(100, 10);
        feed(a, "s1", new SessionEvents().start(0, "s1").user(1, "go").idle(2));
        assertThat(a.items(0)).extracting(ItemView::kind).containsExactly("prompt");
    }

    @Test
    void longArgumentsNeverAppearInAnItemView() {
        RunActivity a = activity(100, 10);
        String huge = "SECRETBODY-" + "x".repeat(6000);
        feed(a, "s1", new SessionEvents().start(0, "s1")
                .tool(1, "c1", "create", map("path", "src/A.java", "file_text", huge), null)
                .tool(2, "c2", "edit", map("path", "src/A.java", "old_str", "OLDTEXT", "new_str", huge), null)
                .tool(3, "c3", "write", map("path", "src/B.java", "content", huge), null)
                .tool(4, "c4", "task", map("agent_type", "aisdlc:builder", "description", "short", "prompt", huge), null)
                .tool(5, "c5", "powershell", map("command", "echo hi", "description", "greet"), null)
                .done(6, "c1", "created", null));
        List<ItemView> items = a.items(0);
        assertThat(items).hasSize(6);
        for (ItemView v : items) {
            assertThat(v.json()).doesNotContain("SECRETBODY").doesNotContain("OLDTEXT");
            assertThat(v.json().length()).isLessThan(600);
        }
        assertThat(items).extracting(ItemView::tool).contains("create", "edit", "write", "task", "powershell");
    }

    @Test
    void aRegisteredSecretNeverAppearsInAView() {
        RunActivity a = activity(100, 10);
        a.addSecret("tok-12345678");
        a.addSecret("  ");
        feed(a, "s1", new SessionEvents().start(0, "s1")
                .tool(1, "c1", "powershell", map("command", "aisdlc step --token tok-12345678"), null)
                .says(2, "the token is tok-12345678", null)
                .partial(3, "c1", "echo tok-12345678", null));
        for (ItemView v : a.agentItems("s1.main", 0)) {
            assertThat(v.json()).doesNotContain("tok-12345678");
        }
        assertThat(a.items(0)).extracting(ItemView::summary).anyMatch(s -> s.contains("***"));
        assertThat(a.agents().toString()).doesNotContain("tok-12345678");
    }

    @Test
    void aTrackIsRebuiltFromTheSessionLogAfterARestart() throws Exception {
        Path copilot = dir.resolve("copilot");
        Path repo = dir.resolve("repo");
        Files.createDirectories(repo);
        Path session = copilot.resolve("session-state/sdk-7");
        Files.createDirectories(session);
        Files.writeString(session.resolve("events.jsonl"), new SessionEvents().start(0, "sdk-7").user(1, "go")
                .tool(2, "t1", "view", map("path", "a.md"), null).done(3, "t1", "ok", null)
                .usage(4, "claude-sonnet-5.5", 70, 8, null).says(5, "finished", null).text());
        Files.writeString(session.resolve("workspace.yaml"), "cwd: " + repo.toString().replace('\\', '/') + "\n");
        RunActivity a = activity(100, 10);
        SessionFinder finder = new SessionFinder(copilot, repo);
        int n = a.rebuild(finder, "sdk-7", "aisdlc:builder", "step-9");
        assertThat(n).isEqualTo(6);
        assertThat(a.items(0)).extracting(ItemView::kind).containsExactly("prompt", "tool", "tool.done", "message");
        AgentView main = a.agent("sdk-7.main").orElseThrow();
        assertThat(main.label()).isEqualTo("builder");
        assertThat(main.toolCalls()).isEqualTo(1);
        assertThat(main.inputTokens()).isEqualTo(70);
        // a second rebuild does not fold the events again
        assertThat(a.rebuild(finder, "sdk-7", "aisdlc:builder", "step-9")).isZero();
        assertThat(a.items(0)).hasSize(4);
        // no log: -1, the caller shows a note
        assertThat(a.rebuild(finder, "sdk-8", "aisdlc:builder", "step-9")).isEqualTo(-1);
        assertThat(a.rebuild("sdk-8", null, null, dir.resolve("none.jsonl"), null)).isEqualTo(-1);
    }

    @Test
    void jsonHasTheFieldsOfSection105() {
        RunActivity a = activity(100, 10);
        a.openTrack("s1", "aisdlc:griller", "step-1");
        feed(a, "s1", new SessionEvents().start(0, "s1").tool(1, "c1", "powershell", map("command", "aisdlc questions add"), null));
        ItemView v = a.items(0).get(0);
        assertThat(v.json()).startsWith("{\"seq\":1,\"time\":\"2026-12-13T10:00:01Z\",\"agentKey\":\"s1.main\",\"label\":\"griller\","
                + "\"kind\":\"tool\",\"tool\":\"powershell\",\"summary\":\"aisdlc questions add\",\"ok\":null,\"detail\":null,\"ms\":null}");
        assertThat(a.agents().get(0).json()).contains("\"key\":\"s1.main\"").contains("\"stepId\":\"step-1\"")
                .doesNotContain("\n");
    }
}
