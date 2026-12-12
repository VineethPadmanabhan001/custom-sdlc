package aisdlc.watch.cli;

import static aisdlc.watch.Events.map;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ActivityFiles;
import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.watch.Events;
import aisdlc.watch.Sleeper;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class WatchCommandTest {

    @TempDir
    Path tmp;

    Path home;
    Path repo;
    String out;
    String err;
    final Deque<ThrowingRunnable> script = new ArrayDeque<>();
    final List<Long> sleeps = new ArrayList<>();

    interface ThrowingRunnable {
        void run() throws Exception;
    }

    @BeforeEach
    void setUp() throws Exception {
        home = tmp.resolve("copilot");
        repo = Files.createDirectories(tmp.resolve("repo"));
    }

    /** Each sleep runs the next scripted step; when none is left the watch is stopped (as by Ctrl+C). */
    private final Sleeper sleeper = ms -> {
        sleeps.add(ms);
        ThrowingRunnable next = script.poll();
        if (next == null) {
            throw new InterruptedException("stop");
        }
        try {
            next.run();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    };

    private int run(String... args) {
        WatchCommand cmd = new WatchCommand(n -> null, sleeper,
                Clock.fixed(Events.T0.plusSeconds(600)), ZoneOffset.UTC);
        cmd.pollsPerScan = 1;
        CommandLine cl = new CommandLine(cmd);
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        cl.setOut(new PrintWriter(o));
        cl.setErr(new PrintWriter(e));
        cl.setExecutionExceptionHandler((ex, c, parsed) -> {
            if (ex instanceof AisdlcException a) {
                c.getErr().print(a.getMessage() + "\n");
                c.getErr().flush();
                return a.exitCode();
            }
            throw ex;
        });
        List<String> all = new ArrayList<>(Arrays.asList(args));
        all.addAll(List.of("--repo", repo.toString(), "--copilot-home", home.toString()));
        int code = cl.execute(all.toArray(new String[0]));
        out = o.toString();
        err = e.toString();
        return code;
    }

    private List<String> lines() {
        return out.lines().toList();
    }

    private Path session(String id, Events events, boolean live, int minutes) throws Exception {
        Path dir = Files.createDirectories(home.resolve("session-state").resolve(id));
        Files.writeString(dir.resolve("workspace.yaml"), "id: " + id + "\ncwd: " + repo + "\n");
        Path log = dir.resolve("events.jsonl");
        Files.writeString(log, events.text());
        Files.setLastModifiedTime(log, FileTime.from(Events.T0.plusSeconds(60L * minutes)));
        if (live) {
            Files.writeString(dir.resolve("inuse.4242.lock"), "");
        }
        return dir;
    }

    private Events grill() {
        return new Events()
                .start(0, "s1")
                .user(1, "/aisdlc:grill")
                .tool(2, "call-1", "task", map("agent_type", "aisdlc:griller", "description", "Round 1",
                        "prompt", "SECRET BRIEF"), null)
                .subStarted(3, "call-1", "aisdlc:griller", "Griller", "claude-sonnet-5.5", null)
                .tool(4, "g1", "create", map("path", repo.resolve("docs/q.json").toString(),
                        "file_text", "SECRET CONTENT"), "call-1")
                .done(5, "g1", "Created file", "call-1")
                .tool(6, "g2", "powershell", map("command", "aisdlc questions add", "description", "Add a question"),
                        "call-1")
                .failed(7, "g2", "exit 2\nusage", "call-1")
                .says(8, "Round 1 is done.", "call-1")
                .subCompleted(193, "call-1", "aisdlc:griller", 2)
                .done(194, "call-1", "ok", null);
    }

    private static void append(Path f, String text) throws Exception {
        Files.write(f, text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
    }

    // ---- --once ----

    @Test
    void onceShowsTheNewestSessionAndSaysWhichSource() throws Exception {
        session("old", new Events().start(0, "old").user(1, "older prompt"), false, 1);
        session("s1", grill(), false, 5);
        assertThat(run("--once")).as(err).isZero();
        List<String> l = lines();
        assertThat(l.get(0)).startsWith("-- source: session log; session s1 (not running) in ");
        assertThat(l.subList(1, l.size())).containsExactly(
                "10:00:01  main           you: /aisdlc:grill",
                "10:00:02  main           task  aisdlc:griller: Round 1",
                "10:00:03  griller        >> griller started (claude-sonnet-5.5)",
                "10:00:04  griller        create  docs/q.json",
                "10:00:06  griller        powershell  Add a question",
                "10:00:07  griller        FAILED powershell: exit 2",
                "10:00:08  griller        says: Round 1 is done.",
                "10:03:13  griller        << griller finished: 2 tool calls, 3m 10s");
        assertThat(out).doesNotContain("SECRET");
    }

    @Test
    void lastLimitsTheItemsAndVerboseAddsCompletions() throws Exception {
        session("s1", grill(), false, 5);
        assertThat(run("--once", "--last", "2")).isZero();
        assertThat(lines()).hasSize(3);
        assertThat(lines().get(2)).contains("<< griller finished");
        assertThat(run("--once", "--verbose")).isZero();
        assertThat(out).contains("griller        done create (1.0s): Created file")
                .contains("main           done task (3m 12s): ok")
                .contains("FAILED powershell (1.0s): exit 2");
        assertThat(run("--once", "--last", "-1")).isEqualTo(2);
    }

    @Test
    void agentShowsOneAgentsItems() throws Exception {
        session("s1", grill(), false, 5);
        assertThat(run("--once", "--agent", "Griller")).isZero();
        assertThat(lines().subList(1, lines().size())).allMatch(x -> x.contains("  griller "));
        assertThat(lines()).hasSize(7);
        assertThat(run("--once", "--agent", "main")).isZero();
        assertThat(lines().subList(1, lines().size())).allMatch(x -> x.contains("  main "));
    }

    @Test
    void jsonPrintsOneObjectPerItem() throws Exception {
        session("s1", grill(), false, 5);
        assertThat(run("--once", "--json")).isZero();
        List<JsonNode> objs = lines().stream().map(Json::parse).toList();
        assertThat(objs.get(0).get("kind").asText()).isEqualTo("status");
        JsonNode create = objs.stream().filter(o -> "create".equals(o.path("tool").asText())).findFirst().orElseThrow();
        assertThat(create.get("agent").asText()).isEqualTo("griller");
        assertThat(create.get("kind").asText()).isEqualTo("tool");
        assertThat(create.get("summary").asText()).isEqualTo("docs/q.json");
        assertThat(create.get("time").asText()).isEqualTo(Events.ts(4));
        assertThat(create.has("ok")).isTrue();
        assertThat(create.has("detail")).isTrue();
        JsonNode failed = objs.stream().filter(o -> "tool.failed".equals(o.path("kind").asText())).findFirst().orElseThrow();
        assertThat(failed.get("ok").asBoolean()).isFalse();
        assertThat(failed.get("detail").asText()).isEqualTo("exit 2");
    }

    @Test
    void listShowsTheAgentsTable() throws Exception {
        session("s1", grill(), true, 5);
        assertThat(run("--list")).isZero();
        List<String> l = lines();
        assertThat(l.get(0)).contains("(live)");
        assertThat(l.get(1)).startsWith("AGENT");
        assertThat(l.get(2)).startsWith("main").contains("running");
        assertThat(l.get(3)).startsWith("griller").contains("aisdlc:griller").contains("claude-sonnet-5.5")
                .contains("done").endsWith("3m 10s");
        assertThat(run("--list", "--json")).isZero();
        JsonNode o = Json.parse(out);
        assertThat(o.get("source").asText()).isEqualTo("session-log");
        assertThat(o.get("session").asText()).isEqualTo("s1");
        assertThat(o.get("agents")).hasSize(2);
        assertThat(o.at("/agents/1/state").asText()).isEqualTo("done");
        assertThat(o.at("/agents/1/toolCalls").asInt()).isEqualTo(2);
        assertThat(run("--list", "--agent", "griller")).isZero();
        assertThat(lines()).hasSize(3);
    }

    @Test
    void sessionNamesAFolderEvenOfAnotherRepo() throws Exception {
        Path dir = session("elsewhere", new Events().start(0, "e").user(1, "hello"), false, 1);
        Files.writeString(dir.resolve("workspace.yaml"), "id: elsewhere\ncwd: " + tmp.resolve("other") + "\n");
        assertThat(run("--once", "--session", "elsewhere")).isZero();
        assertThat(out).contains("you: hello");
        assertThat(run("--once", "--session", "../elsewhere")).isEqualTo(2);
        assertThat(run("--once", "--session", "x", "--source", "hooks")).isEqualTo(2);
    }

    @Test
    void onceExitsTwoWhenNothingIsFound() {
        assertThat(run("--once")).isEqualTo(2);
        assertThat(err).contains("no Copilot session found");
        assertThat(run("--once", "--source", "hooks")).isEqualTo(2);
        assertThat(run("--once", "--source", "nonsense")).isEqualTo(2);
    }

    @Test
    void theHookFeedIsTheFallback() throws Exception {
        ActivityFiles f = new ActivityFiles(repo);
        ActivityFiles.append(f.agents(), ActivityFiles.agentLine(Events.ts(1), "subagentStart", "m", "aisdlc:griller",
                null, null));
        ActivityFiles.append(f.tools(), ActivityFiles.toolLine(Events.ts(2), "sub", "edit", "docs/a.md", "allow"));
        assertThat(run("--once")).as(err).isZero();
        assertThat(lines().get(0)).startsWith("-- source: hook feed");
        assertThat(lines()).contains("10:00:02  griller        edit  docs/a.md");
        session("s1", grill(), false, 5);
        assertThat(run("--once")).isZero();
        assertThat(lines().get(0)).startsWith("-- source: session log");
        assertThat(run("--once", "--source", "hooks")).isZero();
        assertThat(lines().get(0)).startsWith("-- source: hook feed");
        assertThat(run("--list", "--source", "hooks")).isZero();
        assertThat(out).contains("griller").contains("running");
    }

    // ---- following ----

    @Test
    void followPrintsALineOnlyWhenItIsCompleteThenWaitsForTheNextSession() throws Exception {
        Path s1 = session("s1", new Events().start(0, "s1").user(1, "first"), true, 1);
        Path log = s1.resolve("events.jsonl");
        String line = new Events().tool(2, "t1", "view", map("path", "README.md"), null).lines().get(0) + "\n";
        script.add(() -> append(log, line.substring(0, 20)));
        script.add(() -> append(log, line.substring(20)));
        script.add(() -> append(log, new Events().shutdown(3).text()));
        script.add(() -> session("s2", new Events().start(0, "s2").user(9, "second"), true, 9));
        assertThat(run()).as(err).isZero();
        assertThat(lines()).containsExactly(
                "-- source: session log; session s1 (live) in " + repo,
                "10:00:01  main           you: first",
                "10:00:02  main           view  README.md",
                "10:00:03  main           -- session ended",
                "-- waiting for the next live session in " + repo + " (Ctrl+C to stop)",
                "-- source: session log; session s2 (live) in " + repo,
                "10:00:09  main           you: second");
        assertThat(sleeps).startsWith(500L, 500L, 500L, 500L, 500L);
    }

    @Test
    void withNoLiveSessionItSaysSoAndWaits() throws Exception {
        session("dead", new Events().start(0, "dead").user(1, "old"), false, 1);
        script.add(() -> session("s1", new Events().start(0, "s1").user(5, "new"), true, 5));
        assertThat(run("--last", "5")).isZero();
        assertThat(lines()).containsExactly(
                "-- no live Copilot session for " + repo + " yet; waiting (Ctrl+C to stop)",
                "-- source: session log; session s1 (live) in " + repo,
                "10:00:05  main           you: new");
    }

    @Test
    void aShrinkingLogIsReadAgain() throws Exception {
        Path s1 = session("s1", new Events().start(0, "s1").user(1, "one").user(2, "two"), true, 1);
        script.add(() -> Files.writeString(s1.resolve("events.jsonl"), new Events().user(7, "rewritten").text()));
        assertThat(run()).isZero();
        assertThat(lines()).containsExactly(
                "-- source: session log; session s1 (live) in " + repo,
                "10:00:01  main           you: one",
                "10:00:02  main           you: two",
                "-- the session log got shorter; reading it again from the start",
                "10:00:07  main           you: rewritten");
    }

    @Test
    void aSessionWhoseLockGoesAwayCountsAsEnded() throws Exception {
        Path s1 = session("s1", new Events().start(0, "s1").user(1, "one"), true, 1);
        script.add(() -> Files.delete(s1.resolve("inuse.4242.lock")));
        assertThat(run()).isZero();
        assertThat(out).contains("-- the CLI no longer holds session s1 (no shutdown event)")
                .contains("-- waiting for the next live session");
    }

    @Test
    void followTheHookFeed() throws Exception {
        ActivityFiles f = new ActivityFiles(repo);
        ActivityFiles.append(f.tools(), ActivityFiles.toolLine(Events.ts(1), "m", "view", "a.md", "allow"));
        script.add(() -> ActivityFiles.append(f.tools(),
                ActivityFiles.toolLine(Events.ts(2), "m", "edit", "b.md", "deny")));
        assertThat(run("--source", "hooks", "--json")).isZero();
        List<JsonNode> objs = lines().stream().map(Json::parse).toList();
        assertThat(objs).hasSize(3);
        assertThat(objs.get(0).get("summary").asText()).startsWith("source: hook feed");
        assertThat(objs.get(1).get("summary").asText()).isEqualTo("a.md");
        assertThat(objs.get(2).get("ok").asBoolean()).isFalse();
    }

    // ---- build lines (D-060) ----

    private static final String BUILD_LOG = "[INFO] Downloading from central: https://mirror.invalid/a.pom\n"
            + "[INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---\n"
            + "[WARNING] something harmless\n"
            + "[ERROR] Tests run: 3, Failures: 1, Errors: 0, Skipped: 0\n";

    private Path buildPointer(String id, String kind) throws Exception {
        Path logs = repo.resolve(".aisdlc/local/logs");
        Files.createDirectories(logs.resolve("order-status"));
        Path log = logs.resolve("order-status/" + id + ".log");
        if (!Files.exists(log)) {
            Files.writeString(log, "");
        }
        Files.writeString(logs.resolve("current.json"), Json.compact(map("id", id, "kind", kind, "feature", "order-status",
                "file", ".aisdlc/local/logs/order-status/" + id + ".log", "startedAt", Events.ts(0), "pid", 4242)));
        return log;
    }

    @Test
    void followPrintsBuildLinesFromAGrowingLogAndTheirEnd() throws Exception {
        session("s1", new Events().start(0, "s1").user(1, "first"), true, 1);
        script.add(() -> append(buildPointer("PC-0001", "precheck"), BUILD_LOG));
        script.add(() -> append(repo.resolve(".aisdlc/local/logs/order-status/PC-0001.log"), "[ERROR] par"));
        script.add(() -> append(repo.resolve(".aisdlc/local/logs/order-status/PC-0001.log"), "tial line\n[INFO] BUILD FAILURE\n"));
        script.add(() -> Files.delete(repo.resolve(".aisdlc/local/logs/current.json")));
        assertThat(run()).as(err).isZero();
        assertThat(lines()).containsExactly(
                "-- source: session log; session s1 (live) in " + repo,
                "10:00:01  main           you: first",
                "10:10:00  build          precheck PC-0001 started (order-status)",
                "10:10:00  build          [INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---",
                "10:10:00  build          [ERROR] Tests run: 3, Failures: 1, Errors: 0, Skipped: 0",
                "10:10:00  build          [ERROR] partial line",
                "10:10:00  build          [INFO] BUILD FAILURE",
                "10:10:00  build          precheck PC-0001 finished");
    }

    @Test
    void verboseShowsEveryBuildLine() throws Exception {
        session("s1", new Events().start(0, "s1"), true, 1);
        script.add(() -> append(buildPointer("T-0001", "test"), BUILD_LOG));
        assertThat(run("--verbose", "--last", "50")).isZero();
        assertThat(lines()).contains(
                "10:10:00  build          test T-0001 started (order-status)",
                "10:10:00  build          [INFO] Downloading from central: https://mirror.invalid/a.pom",
                "10:10:00  build          [WARNING] something harmless");
    }

    @Test
    void onceShowsTheLastLinesOfTheBuildThatIsRunning() throws Exception {
        session("s1", new Events().start(0, "s1").user(1, "first"), false, 1);
        append(buildPointer("PC-0002", "precheck"), BUILD_LOG);
        assertThat(run("--once")).as(err).isZero();
        assertThat(lines()).endsWith(
                "10:10:00  build          [INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---",
                "10:10:00  build          [ERROR] Tests run: 3, Failures: 1, Errors: 0, Skipped: 0");
        assertThat(run("--once", "--last", "1")).isZero();
        assertThat(lines().stream().filter(l -> l.contains("  build  ")).toList()).hasSize(1);
        assertThat(run("--once", "--agent", "build")).isZero();
        assertThat(lines().subList(1, lines().size())).allMatch(l -> l.contains("  build  "));
        assertThat(run("--once", "--agent", "main")).isZero();
        assertThat(out).doesNotContain("  build  ");
        assertThat(run("--once", "--json")).isZero();
        JsonNode last = Json.parse(lines().get(lines().size() - 1));
        assertThat(last.get("agent").asText()).isEqualTo("build");
        assertThat(last.get("kind").asText()).isEqualTo("build.line");
        assertThat(last.get("summary").asText()).startsWith("[ERROR] Tests run: 3");
    }

    @Test
    void buildLinesAlsoFollowWhileNoSessionIsLive() throws Exception {
        script.add(() -> append(buildPointer("PC-0003", "precheck"), "[INFO] BUILD SUCCESS\n"));
        assertThat(run()).isZero();
        assertThat(lines()).contains("-- no live Copilot session for " + repo + " yet; waiting (Ctrl+C to stop)",
                "10:10:00  build          [INFO] BUILD SUCCESS");
    }
}
