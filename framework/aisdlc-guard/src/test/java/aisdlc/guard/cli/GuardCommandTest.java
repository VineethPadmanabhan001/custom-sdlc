package aisdlc.guard.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.guard.GuardState;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class GuardCommandTest {

    @TempDir
    Path repo;

    final Clock clock = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"));
    StringWriter out;
    StringWriter err;

    @BeforeEach
    void setUp() {
        out = new StringWriter();
        err = new StringWriter();
    }

    private int run(String stdin, String... args) {
        CommandLine cl = new CommandLine(new GuardCommand(
                new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)), clock));
        cl.setOut(new PrintWriter(out, true));
        cl.setErr(new PrintWriter(err, true));
        return cl.execute(args);
    }

    private String hook(String tool, String command) {
        return Json.compact(java.util.Map.of("toolName", tool, "toolArgs", java.util.Map.of("command", command),
                "cwd", repo.toString().replace('\\', '/')));
    }

    private void activeRun() {
        GuardState.write(repo, new GuardState.Run("R-1", "2026-12-13T12:00:00Z", null), null);
    }

    @Test
    void deniesWithTheCliHookOutput() {
        activeRun();
        assertThat(run(hook("powershell", "git push"), "--event", "preToolUse")).isZero();
        var o = Json.parse(out.toString().trim());
        assertThat(o.get("permissionDecision").asText()).isEqualTo("deny");
        assertThat(o.get("permissionDecisionReason").asText()).contains("aisdlc step --abandon");
        assertThat(out.toString()).endsWith("\n").hasLineCount(1);
    }

    @Test
    void asksForHumanOnlyCommandsEvenWithoutARun() {
        GuardState.write(repo, null, null);
        assertThat(run(hook("powershell", "aisdlc state advance"), "--event", "preToolUse")).isZero();
        assertThat(Json.parse(out.toString().trim()).get("permissionDecision").asText()).isEqualTo("ask");
    }

    @Test
    void printsNothingForAllow() {
        activeRun();
        assertThat(run(hook("powershell", "git status"), "--event", "preToolUse")).isZero();
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void printsNothingWhenTheRepoHasNoGuardFile() throws Exception {
        Files.createDirectories(repo.resolve(".git"));
        assertThat(run(hook("powershell", "git push"), "--event", "preToolUse")).isZero();
        assertThat(out.toString()).isEmpty();
        assertThat(repo.resolve(".aisdlc")).doesNotExist();
    }

    @Test
    void otherEventsPrintNothing() {
        activeRun();
        assertThat(run(hook("powershell", "git push"), "--event", "subagentStart")).isZero();
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void oddInputWithARunDeniesAndLogs() throws Exception {
        activeRun();
        assertThat(run("this is not json", "--repo", repo.toString())).isZero();
        assertThat(Json.parse(out.toString().trim()).get("permissionDecision").asText()).isEqualTo("deny");
        String log = Files.readString(repo.resolve(".aisdlc/local/guard-errors.log"));
        assertThat(log).contains("not valid JSON").contains("this is not json");
    }

    @Test
    void oddInputWithoutARunAllowsAndLogs() throws Exception {
        GuardState.write(repo, null, null);
        assertThat(run("", "--repo", repo.toString())).isZero();
        assertThat(out.toString()).isEmpty();
        assertThat(Files.readString(repo.resolve(".aisdlc/local/guard-errors.log"))).contains("empty");
    }

    @Test
    void anInternalErrorNeverCrashesAndFailsClosedDuringARun() throws Exception {
        activeRun();
        CommandLine cl = new CommandLine(new GuardCommand(new java.io.InputStream() {
            @Override
            public int read() throws java.io.IOException {
                throw new java.io.IOException("boom");
            }
        }, clock));
        cl.setOut(new PrintWriter(out, true));
        int code = cl.execute("--repo", repo.toString());
        assertThat(code).isZero();
        assertThat(Json.parse(out.toString().trim()).get("permissionDecision").asText()).isEqualTo("deny");
        assertThat(Files.readString(repo.resolve(".aisdlc/local/guard-errors.log"))).contains("boom");
        assertThat(err.toString()).isEmpty();
    }

    @Test
    void findsTheRepoFromTheCallsFolder() throws Exception {
        activeRun();
        Path sub = Files.createDirectories(repo.resolve("src/main"));
        String raw = Json.compact(java.util.Map.of("toolName", "powershell", "toolArgs", java.util.Map.of("command", "curl x"),
                "cwd", sub.toString().replace('\\', '/')));
        assertThat(run(raw)).isZero();
        assertThat(Json.parse(out.toString().trim()).get("permissionDecision").asText()).isEqualTo("deny");
    }

    // ---- the hook feed of aisdlc watch (D-060) ----

    private java.util.List<JsonNode> feed(String name) {
        return aisdlc.core.ActivityFiles.readLines(repo.resolve(".aisdlc/local/activity").resolve(name));
    }

    private String subagentHook(boolean stop) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("sessionId", "main-session");
        m.put("timestamp", 1797156000123L);
        m.put("cwd", repo.toString());
        m.put("transcriptPath", repo.resolve("session-state/abc/events.jsonl").toString());
        m.put("agentName", "aisdlc:griller");
        m.put("agentDisplayName", "Griller");
        m.put("agentDescription", "Grills a design");
        if (stop) {
            m.put("agentId", "sub-1");
            m.put("agentType", "custom");
            m.put("stopReason", "end_turn");
            m.put("response", "SECRET RESPONSE TEXT");
        }
        return Json.compact(m);
    }

    @Test
    void subagentHooksRecordOneLineEachAndPrintNothing() {
        assertThat(run(subagentHook(false), "--event", "subagentStart", "--repo", repo.toString())).isZero();
        assertThat(run(subagentHook(true), "--event", "subagentStop", "--repo", repo.toString())).isZero();
        assertThat(out.toString()).isEmpty();
        var lines = feed("agents.jsonl");
        assertThat(lines).hasSize(2);
        JsonNode start = lines.get(0);
        assertThat(start.get("time").asText()).isEqualTo(java.time.Instant.ofEpochMilli(1797156000123L).toString());
        assertThat(start.get("event").asText()).isEqualTo("subagentStart");
        assertThat(start.get("sessionId").asText()).isEqualTo("main-session");
        assertThat(start.get("agent").asText()).isEqualTo("aisdlc:griller");
        assertThat(start.get("transcriptPath").asText()).endsWith("events.jsonl");
        assertThat(start.get("stopReason").isNull()).isTrue();
        assertThat(lines.get(1).get("stopReason").asText()).isEqualTo("end_turn");
        assertThat(lines.get(1).has("response")).isFalse();
        assertThat(lines.toString()).doesNotContain("SECRET");
    }

    @Test
    void aSubagentHookThatCannotWriteStillExitsZeroAndPrintsNothing() throws Exception {
        Files.createDirectories(repo.resolve(".aisdlc/local"));
        Files.writeString(repo.resolve(".aisdlc/local/activity"), "blocked");
        assertThat(run(subagentHook(false), "--event", "subagentStart", "--repo", repo.toString())).isZero();
        assertThat(run("not json", "--event", "subagentStop", "--repo", repo.toString())).isZero();
        assertThat(out.toString()).isEmpty();
        assertThat(err.toString()).isEmpty();
    }

    @Test
    void aDecidedCallIsRecordedWithItsSummaryOnly() {
        activeRun();
        String raw = Json.compact(java.util.Map.of("sessionId", "s-1", "timestamp", 1797156000000L, "toolName", "edit",
                "cwd", repo.toString(), "toolArgs", java.util.Map.of("path", repo.resolve("docs/a.md").toString(),
                        "old_str", "OLD BODY", "new_str", "NEW BODY")));
        assertThat(run(raw, "--event", "preToolUse")).isZero();
        assertThat(run(hook("powershell", "git push"), "--event", "preToolUse")).isZero();
        var lines = feed("tools.jsonl");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).get("tool").asText()).isEqualTo("edit");
        assertThat(lines.get(0).get("summary").asText()).isEqualTo("docs/a.md");
        assertThat(lines.get(0).get("decision").asText()).isEqualTo("allow");
        assertThat(lines.get(0).get("sessionId").asText()).isEqualTo("s-1");
        assertThat(lines.get(1).get("decision").asText()).isEqualTo("deny");
        assertThat(lines.get(1).get("summary").asText()).isEqualTo("git push");
        assertThat(lines.toString()).doesNotContain("BODY");
    }

    @Test
    void noToolFeedWithoutGuardJson() throws Exception {
        Files.createDirectories(repo.resolve(".git"));
        assertThat(run(hook("powershell", "git status"), "--event", "preToolUse")).isZero();
        assertThat(repo.resolve(".aisdlc/local/activity/tools.jsonl")).doesNotExist();
    }

    @Test
    void theDecisionStaysTheSameWhenTheFeedCannotBeWritten() throws Exception {
        activeRun();
        assertThat(run(hook("powershell", "git push"), "--event", "preToolUse")).isZero();
        String withFeed = out.toString();
        assertThat(feed("tools.jsonl")).hasSize(1);
        java.nio.file.Path dir = repo.resolve(".aisdlc/local/activity");
        try (var s = Files.list(dir)) {
            for (java.nio.file.Path p : s.toList()) {
                Files.delete(p);
            }
        }
        Files.delete(dir);
        Files.writeString(dir, "blocked");
        out = new StringWriter();
        assertThat(run(hook("powershell", "git push"), "--event", "preToolUse")).isZero();
        assertThat(out.toString()).isEqualTo(withFeed);
        assertThat(err.toString()).isEmpty();
        out = new StringWriter();
        assertThat(run(hook("powershell", "git status"), "--event", "preToolUse")).isZero();
        assertThat(out.toString()).isEmpty();
        assertThat(repo.resolve(".aisdlc/local/guard-errors.log")).doesNotExist();
    }
}
