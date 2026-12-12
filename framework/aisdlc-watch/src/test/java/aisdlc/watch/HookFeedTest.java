package aisdlc.watch;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ActivityFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HookFeedTest {

    @TempDir
    Path repo;

    private final TextRenderer renderer = new TextRenderer(ZoneOffset.UTC, false);

    private void agent(int s, String event, String name, String stopReason) {
        ActivityFiles.append(new ActivityFiles(repo).agents(), ActivityFiles.agentLine(Events.ts(s), event, "main-id",
                name, repo.resolve("copilot/session-state/main-id/events.jsonl").toString(), stopReason));
    }

    private void tool(int s, String session, String tool, String summary, String decision) {
        ActivityFiles.append(new ActivityFiles(repo).tools(),
                ActivityFiles.toolLine(Events.ts(s), session, tool, summary, decision));
    }

    @Test
    void marksAgentsByTimeOrderAndSessionId() {
        tool(1, "main-id", "powershell", "Run the build", "allow");
        agent(2, "subagentStart", "aisdlc:griller", null);
        tool(3, "sub-1", "view", "docs/a.md", "allow");
        tool(4, "main-id", "view", "README.md", "allow");
        tool(5, "sub-1", "powershell", "git push", "deny");
        tool(6, "sub-1", "powershell", "aisdlc state advance", "ask");
        agent(190, "subagentStop", "aisdlc:griller", "end_turn");
        tool(191, "main-id", "view", "b.md", "allow");
        HookFeed feed = new HookFeed(repo);
        assertThat(feed.exists()).isTrue();
        List<String> lines = feed.poll().stream().map(renderer::line).toList();
        assertThat(lines).containsExactly(
                "10:00:01  main           powershell  Run the build",
                "10:00:02  griller        >> griller started",
                "10:00:03  griller        view  docs/a.md",
                "10:00:04  main           view  README.md",
                "10:00:05  griller        DENIED powershell  git push",
                "10:00:06  griller        waiting for your approval: powershell  aisdlc state advance",
                "10:03:10  griller        << griller finished: 3 tool calls, 3m 8s (end_turn)",
                "10:03:11  main           view  b.md");
        assertThat(feed.agents()).extracting(Agent::label).containsExactly("main", "griller");
        assertThat(feed.agents().get(1).state()).isEqualTo(Agent.State.DONE);
    }

    @Test
    void pollReturnsOnlyNewLinesAndReadsTheRotatedFileFirst() throws Exception {
        Path tools = new ActivityFiles(repo).tools();
        Files.createDirectories(tools.getParent());
        Files.writeString(ActivityFiles.rotated(tools), aisdlc.core.Json.compact(
                ActivityFiles.toolLine(Events.ts(0), "x", "view", "old.md", "allow")) + "\n");
        tool(1, "x", "view", "new.md", "allow");
        HookFeed feed = new HookFeed(repo);
        assertThat(feed.poll()).extracting(Item::summary).containsExactly("old.md", "new.md");
        assertThat(feed.poll()).isEmpty();
        tool(2, "x", "edit", "c.md", "allow");
        assertThat(feed.poll()).extracting(Item::summary).containsExactly("c.md");
    }

    @Test
    void anEmptyRepoHasNoFeed() {
        HookFeed feed = new HookFeed(repo);
        assertThat(feed.exists()).isFalse();
        assertThat(feed.poll()).isEmpty();
        assertThat(feed.agents()).hasSize(1);
    }
}
