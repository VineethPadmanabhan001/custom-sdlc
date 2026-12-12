package aisdlc.watch;

import static aisdlc.watch.Events.map;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ActivityModelTest {

    @TempDir
    Path cwd;

    private List<Item> fold(Events e) {
        return new ActivityModel(cwd.toString()).acceptAll(e.nodes());
    }

    /** main starts griller, griller starts explore (nested), each makes a tool call. */
    private Events nested() {
        return new Events()
                .start(0, "s-1")
                .user(1, "/aisdlc:grill please")
                .tool(2, "call-1", "task", map("agent_type", "aisdlc:griller", "description", "Grill round 1",
                        "prompt", "LONG BRIEF"), null)
                .subStarted(3, "call-1", "aisdlc:griller", "Griller", "claude-sonnet-5.5", null)
                .tool(4, "g-1", "view", map("path", cwd.resolve("docs/design.md").toString()), "call-1")
                .tool(5, "call-2", "task", map("agent_type", "explore", "description", "Find mappings"), "call-1")
                .subStarted(6, "call-2", "explore", "Explore", "claude-haiku-5", "call-1")
                .tool(7, "e-1", "grep", map("pattern", "status", "path", cwd.toString()), "call-2")
                .done(8, "e-1", "3 matches", "call-2")
                .subCompleted(9, "call-2", "explore", 1)
                .says(10, "I found the mappings.", "call-1")
                .subCompleted(193, "call-1", "aisdlc:griller", 14)
                .done(194, "call-1", "done", null);
    }

    @Test
    void groupsEveryEventByItsAgentIncludingNestedOnes() {
        ActivityModel m = new ActivityModel(cwd.toString());
        List<Item> items = m.acceptAll(nested().nodes());
        assertThat(items).extracting(i -> i.agentLabel() + " " + i.kind().word())
                .containsExactly(
                        "main prompt",
                        "main tool",
                        "griller agent.started",
                        "griller tool",
                        "griller tool",
                        "explore agent.started",
                        "explore tool",
                        "explore tool.done",
                        "explore agent.finished",
                        "griller message",
                        "griller agent.finished",
                        "main tool.done");
        assertThat(m.agents()).extracting(Agent::label).containsExactly("main", "griller", "explore");
        Agent griller = m.agents().get(1);
        Agent explore = m.agents().get(2);
        assertThat(griller.name()).isEqualTo("aisdlc:griller");
        assertThat(griller.parentKey()).isEmpty();
        assertThat(explore.parentKey()).isEqualTo("call-1");
        assertThat(explore.model()).isEqualTo("claude-haiku-5");
        assertThat(griller.state()).isEqualTo(Agent.State.DONE);
        assertThat(griller.toolCalls()).isEqualTo(14);
        assertThat(m.main().toolCalls()).isEqualTo(1);
        assertThat(m.sessionId()).isEqualTo("s-1");
        assertThat(m.copilotVersion()).isEqualTo("1.0.96");
        assertThat(m.ended()).isFalse();
    }

    @Test
    void theFinishLineHasTheToolCallsAndTheTimeTaken() {
        List<Item> items = fold(nested());
        Item finished = items.stream().filter(i -> i.kind() == Item.Kind.AGENT_FINISHED && i.agentLabel().equals("griller"))
                .findFirst().orElseThrow();
        assertThat(finished.detail()).isEqualTo("14 tool calls, 3m 10s");
        Item started = items.stream().filter(i -> i.kind() == Item.Kind.AGENT_STARTED).findFirst().orElseThrow();
        assertThat(started.detail()).isEqualTo("claude-sonnet-5.5");
    }

    @Test
    void summariesNeverCarryLongArguments() {
        List<Item> items = fold(nested());
        assertThat(items).extracting(Item::summary).doesNotContain("LONG BRIEF")
                .contains("aisdlc:griller: Grill round 1", "docs/design.md", "status in .");
        assertThat(items.toString()).doesNotContain("LONG BRIEF");
    }

    @Test
    void labelsAreUniqueAndTheAgentFilterMatchesNamesAndLabels() {
        ActivityModel m = new ActivityModel(null);
        m.acceptAll(new Events()
                .subStarted(1, "a", "aisdlc:griller", "Griller", "m", null)
                .subCompleted(2, "a", "aisdlc:griller", 0)
                .subStarted(3, "b", "aisdlc:griller", "Griller", "m", null)
                .nodes());
        List<Agent> agents = m.agents();
        assertThat(agents).extracting(Agent::label).containsExactly("main", "griller", "griller#2");
        Agent second = agents.get(2);
        assertThat(second.matches("GRILLER")).isTrue();
        assertThat(second.matches("aisdlc:griller")).isTrue();
        assertThat(second.matches("griller#2")).isTrue();
        assertThat(second.matches("Griller")).isTrue();
        assertThat(second.matches("explore")).isFalse();
        assertThat(second.matches("main")).isFalse();
        assertThat(agents.get(0).matches("Main")).isTrue();
        assertThat(agents.get(1).toolCalls()).isZero();
        assertThat(second.state()).isEqualTo(Agent.State.RUNNING);
    }

    @Test
    void failuresCarryTheFirstLineOfTheError() {
        List<Item> items = fold(new Events()
                .tool(1, "t1", "powershell", map("command", "mvn verify", "description", "Run the build"), null)
                .failed(3, "t1", "BUILD FAILURE\nmore detail", null)
                .subStarted(4, "c", "aisdlc:griller", "Griller", "m", null)
                .subFailed(5, "c", "aisdlc:griller", "model unavailable\nstack"));
        Item failed = items.get(1);
        assertThat(failed.kind()).isEqualTo(Item.Kind.TOOL_FAILED);
        assertThat(failed.tool()).isEqualTo("powershell");
        assertThat(failed.ok()).isFalse();
        assertThat(failed.detail()).isEqualTo("BUILD FAILURE");
        assertThat(failed.durationMillis()).isEqualTo(2000L);
        Item agentFailed = items.get(3);
        assertThat(agentFailed.kind()).isEqualTo(Item.Kind.AGENT_FAILED);
        assertThat(agentFailed.detail()).isEqualTo("model unavailable");
        assertThat(agentFailed.agent().state()).isEqualTo(Agent.State.FAILED);
    }

    @Test
    void completionsCarryTheResultsFirstLineAndDuration() {
        List<Item> items = fold(new Events()
                .tool(1, "t1", "view", map("path", "a.md"), null)
                .done(2, "t1", "\n  1. first line\n2. second", null));
        Item done = items.get(1);
        assertThat(done.kind()).isEqualTo(Item.Kind.TOOL_DONE);
        assertThat(done.ok()).isTrue();
        assertThat(done.detail()).isEqualTo("1. first line");
        assertThat(done.summary()).isEqualTo("a.md");
        assertThat(done.durationMillis()).isEqualTo(1000L);
    }

    @Test
    void messagesAndPromptsAreCut() {
        List<Item> items = fold(new Events()
                .user(1, "x".repeat(300))
                .says(2, "y ".repeat(200), null)
                .says(3, "", null)
                .add("user.message", 4, map("content", "a subagent brief", "parentToolCallId", "c"))
                .add("user.message", 5, map("content", "a brief", "source", "agent-0000-1111", "parentAgentTaskId", "x")));
        assertThat(items).hasSize(2);
        assertThat(items.get(0).kind()).isEqualTo(Item.Kind.PROMPT);
        assertThat(items.get(0).summary()).hasSize(120);
        assertThat(items.get(1).summary()).hasSize(160).endsWith("...");
    }

    @Test
    void permissionsShowTheCallAndThenTheOutcome() {
        List<Item> items = fold(new Events()
                .tool(1, "t1", "powershell", map("command", "rm x", "description", "Remove x"), null)
                .add("permission.requested", 2, map("permissionRequest", map("kind", "shell", "toolCallId", "t1",
                        "fullCommandText", "rm x")))
                .add("permission.completed", 3, map("toolCallId", "t1", "result", map("kind", "approved")))
                .add("permission.requested", 4, map("permissionRequest", map("kind", "write", "fileName", "b.md")))
                .add("permission.completed", 5, map("result", map("kind", "denied-interactively-by-user"))));
        assertThat(items.get(1).kind()).isEqualTo(Item.Kind.PERMISSION);
        assertThat(items.get(1).summary()).isEqualTo("powershell  Remove x");
        assertThat(items.get(2).detail()).isEqualTo("approved");
        assertThat(items.get(2).ok()).isTrue();
        assertThat(items.get(3).summary()).isEqualTo("write: b.md");
        assertThat(items.get(4).ok()).isFalse();
    }

    @Test
    void theShutdownEndsTheSession() {
        ActivityModel m = new ActivityModel(null);
        List<Item> items = m.acceptAll(new Events().start(0, "s").shutdown(5).nodes());
        assertThat(m.ended()).isTrue();
        assertThat(items).extracting(Item::kind).containsExactly(Item.Kind.SESSION_ENDED);
        assertThat(m.main().state()).isEqualTo(Agent.State.DONE);
        m.acceptAll(new Events().add("session.resume", 9, map()).nodes());
        assertThat(m.ended()).isFalse();
    }

    @Test
    void unknownTypesAndFieldsAreIgnored() {
        List<Item> items = fold(new Events()
                .add("hook.start", 1, map("hookType", "preToolUse"))
                .add("session.usage_record", 2, map("tokens", 5))
                .add("something.new", 3, map("x", map("y", 1)))
                .add("tool.execution_start", 4, map("toolCallId", "t", "toolName", "view", "extra", 1)));
        assertThat(items).hasSize(1);
        assertThat(items.get(0).tool()).isEqualTo("view");
    }

    @Test
    void eventsOfAnUnseenSubagentStayTogether() {
        ActivityModel m = new ActivityModel(null);
        List<Item> items = m.acceptAll(new Events()
                .tool(1, "x1", "view", map("path", "a"), "ghost")
                .tool(2, "x2", "view", map("path", "b"), "ghost")
                .nodes());
        assertThat(items).extracting(Item::agentLabel).containsExactly("subagent", "subagent");
        assertThat(m.agents()).hasSize(2);
    }

    @Test
    void jsonFormHasTheFixedFields() {
        Item i = fold(new Events().tool(1, "t", "view", map("path", "a.md"), null)).get(0);
        assertThat(i.toJson()).containsOnlyKeys("time", "agent", "kind", "tool", "summary", "ok", "detail");
        assertThat(i.toJson().get("time")).isEqualTo(Events.ts(1));
        assertThat(i.toJson().get("agent")).isEqualTo("main");
        assertThat(i.toJson().get("kind")).isEqualTo("tool");
    }
}
