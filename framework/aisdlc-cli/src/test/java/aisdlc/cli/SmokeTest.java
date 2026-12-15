package aisdlc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Git;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The real commands through {@link Main}, in a temp repo, for stages 0 to 3 (and the first answer of stage 4). */
class SmokeTest {

    @TempDir
    Path tmp;

    Path repo;
    Path home;
    String out;
    String err;

    @BeforeEach
    void setUp() throws IOException {
        repo = tmp.resolve("repo");
        Git git = Git.init(repo);
        Files.writeString(repo.resolve("README.md"), "# repo\n");
        git.add("README.md");
        git.commit("initial");
        home = tmp.resolve("home");
        copyTree(Path.of(System.getProperty("basedir", ".")).resolve("../platform").normalize(), home);
        Path yaml = home.resolve("platform.yaml");
        // the powershell form needs no jar, and this test does not run from one
        Files.writeString(yaml, Files.readString(yaml).replace("form: java ", "form: powershell "));
        System.setProperty("AISDLC_HOME", home.toString());
        // start lists the repo in <user home>/repos.json: keep it in the test's folder, not the developer's real one
        System.setProperty("AISDLC_USER_HOME", tmp.resolve("user-home").toString());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
        System.clearProperty("AISDLC_USER_HOME");
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target);
                }
            }
        }
    }

    private Path resource(String name) throws IOException {
        Path target = tmp.resolve("src").resolve(name);
        Files.createDirectories(target.getParent());
        try (InputStream in = SmokeTest.class.getResourceAsStream("/" + name)) {
            Files.copy(in, target);
        }
        return target;
    }

    private int run(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(repo.toString());
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        int code = Main.run(all.toArray(new String[0]), new PrintWriter(o), new PrintWriter(e));
        out = o.toString();
        err = e.toString();
        return code;
    }

    private JsonNode step() {
        assertThat(run("step")).as(err).isZero();
        return Json.parse(out);
    }

    @Test
    void helpListsEveryCommand() {
        StringWriter o = new StringWriter();
        assertThat(Main.run(new String[] {"--help"}, new PrintWriter(o), new PrintWriter(new StringWriter()))).isZero();
        for (String c : List.of("config", "ingest", "contract", "questions", "guard", "check", "start", "step", "status", "state",
                "mode", "close", "plugin", "watch", "input", "note")) {
            assertThat(plain(o.toString())).containsPattern("(?m)^\\s+" + c + "\\s");
        }
    }

    private static String plain(String s) {
        return s.replaceAll("\u001b\\[[0-9;]*m", "");
    }

    @Test
    void checkHasContractClarificationsAndState() {
        StringWriter o = new StringWriter();
        Main.run(new String[] {"check", "--help"}, new PrintWriter(o), new PrintWriter(new StringWriter()));
        assertThat(plain(o.toString())).contains("contract").contains("clarifications").contains("state");
    }

    @Test
    void stagesZeroToThreeThroughTheRealCommands() throws IOException {
        assertThat(run("start", "order-status")).as(err).isZero();
        assertThat(out).contains("aisdlc/order-status/plan").contains("powershell");
        assertThat(repo.resolve(".github/copilot/settings.local.json")).exists();
        assertThat(repo.resolve(".aisdlc/local/guard.json")).exists();
        assertThat(run("start", "order-status")).as("a second start is refused").isEqualTo(3);
        assertThat(tmp.resolve("user-home/repos.json")).as("the repo is listed in the test's user home").exists();

        // stage 0
        assertThat(step().path("kind").asText()).isEqualTo("done");
        assertThat(run("state", "advance")).as(out + err).isZero();

        // stage 1
        JsonNode human = step();
        assertThat(human.path("kind").asText()).isEqualTo("human");
        assertThat(human.path("human").path("action").asText()).isEqualTo("gather-inputs");
        assertThat(human.path("human").path("command").asText()).startsWith("aisdlc input done");
        assertThat(run("ingest", resource("order-status-api-design.docx").toString())).as(err).isZero();
        assertThat(out).contains("chunks: 13");
        assertThat(step().path("kind").asText()).as("stage 1 waits for input done (T-28)").isEqualTo("human");
        assertThat(run("input", "done")).as(out + err).isZero();
        assertThat(step().path("kind").asText()).isEqualTo("done");
        assertThat(run("state", "advance")).as(out + err).isZero();

        // stage 2
        assertThat(step().path("human").path("command").asText()).contains("contract pin");
        assertThat(run("contract", "pin", resource("orders-api.yaml").toString())).as(err).isZero();
        assertThat(step().path("kind").asText()).isEqualTo("done");
        assertThat(run("state", "advance")).as(out + err).isZero();

        // stage 3: the engine runs `check contract` itself
        assertThat(step().path("kind").asText()).isEqualTo("done");
        assertThat(repo.resolve("docs/aisdlc/order-status/findings.json")).exists();
        assertThat(run("check", "contract")).as(err).isZero();
        assertThat(out).contains("findings: 8 open");
        assertThat(run("state", "advance")).as(out + err).isZero();

        // stage 4: the first answer is an agent answer
        JsonNode agent = step();
        assertThat(agent.path("kind").asText()).isEqualTo("agent");
        assertThat(agent.path("agent").path("name").asText()).isEqualTo("aisdlc:griller");
        assertThat(agent.path("agent").path("model").asText()).isEqualTo("claude-sonnet-5.5");
        assertThat(agent.path("token").asText()).hasSize(32);
        assertThat(Files.exists(repo.resolve(agent.path("agent").path("brief").asText()))).isTrue();
        // stage 4 left before the agent reported: a warning, and the feature moves on (tried on a step that is given up)
        assertThat(run("step", "--abandon")).as(out + err).isZero();
        assertThat(run("state", "advance")).as(out + err).isZero();
        assertThat(out).contains("The exit check of stage 4 warns (1); warnings never stop a move:", "the questioning agent (griller) has not run");
        assertThat(run("state", "show")).isZero();
        assertThat(Json.parse(out).path("stage").asInt()).isEqualTo(5);
    }

    @Test
    void theQuestioningAgentsStepIsAnsweredOnlyWithItsToken() throws IOException {
        assertThat(run("start", "order-status")).as(err).isZero();
        assertThat(run("ingest", resource("order-status-api-design.docx").toString())).as(err).isZero();
        for (int stage = 0; stage < 4; stage++) {
            assertThat(run("state", "advance", "--override", "this test is about stage 4")).as(out + err).isZero();
        }
        JsonNode agent = step();
        assertThat(agent.path("agent").path("name").asText()).isEqualTo("aisdlc:griller");
        // a wrong token is refused with exit 3
        assertThat(run("step", "--after", agent.path("id").asText(), "--token", "nope")).isEqualTo(3);

        // status, state show, check state
        assertThat(run("status")).as(err).isZero();
        assertThat(out).contains("stage 4 (grill)").contains("Run: R-");
        assertThat(run("status", "--json")).isZero();
        assertThat(Json.parse(out).path("features").get(0).path("stage").asInt()).isEqualTo(4);
        assertThat(run("state", "show")).isZero();
        assertThat(Json.parse(out).path("feature").asText()).isEqualTo("order-status");
        assertThat(run("check", "state")).as(out + err).isZero();

        // a human ends the run
        assertThat(run("step", "--abandon")).as(err).isZero();
        assertThat(out).contains("Ended the open run");
        assertThat(run("config", "get", "branches.prefix")).isZero();
        assertThat(out).isEqualTo("aisdlc\n");
    }

    @Test
    void stepOptionsAreChecked() {
        assertThat(run("start", "order-status", "--mode", "understand")).as(err).isZero();
        assertThat(run("step", "--adopt")).isEqualTo(2);
        assertThat(run("step", "--token", "x")).isEqualTo(2);
        assertThat(run("step", "--abandon", "--after", "S-1")).isEqualTo(2);
        assertThat(run("step", "--front-end", "web")).isEqualTo(2);
        assertThat(run("step", "--after", "S-1")).as("no open step: refused").isEqualTo(3);
        assertThat(run("state", "skip", "1", "--reason", "no design document")).as(err).isZero();
        assertThat(run("state", "skip", "2")).as("a reason is required").isEqualTo(2);
        assertThat(run("mode", "full")).as(err).isZero();
        assertThat(out).contains("mode full");
    }

    @Test
    void pluginRenderWritesTheRenderedPluginAndRefusesANonEmptyTarget() throws IOException {
        Path yaml = home.resolve("platform.yaml");
        Files.writeString(yaml, Files.readString(yaml).replace("strong: claude-sonnet-5.5", "strong: claude-opus-5.5"));
        Path target = tmp.resolve("rendered");
        assertThat(run("plugin", "render", "--to", target.toString())).as(err).isZero();
        assertThat(out).contains("Rendered");
        assertThat(out).contains("griller: model claude-sonnet-5.5 -> claude-opus-5.5");
        assertThat(Files.readString(target.resolve("agents/griller.agent.md"))).contains("model: claude-opus-5.5");
        assertThat(target.resolve("agents/griller.agent.md")).exists();
        assertThat(target.resolve("plugin.json")).exists();
        assertThat(run("plugin", "render", "--to", target.toString())).isEqualTo(3);
    }

    @Test
    void closeEndsTheFeatureAndRemovesTheGuards() {
        assertThat(run("start", "order-status")).isZero();
        assertThat(run("close", "order-status")).as(err).isZero();
        assertThat(out).contains("guards were removed");
        assertThat(repo.resolve(".github/copilot/settings.local.json")).doesNotExist();
        assertThat(run("status")).isZero();
        assertThat(out).contains("No feature is started");
    }

    @Test
    void guardCommandIsRegisteredAndAnswersAllowForNoRun() {
        // reading stdin: with nothing to read the command still exits 0
        assertThat(Main.commandLine(new PrintWriter(new StringWriter()), new PrintWriter(new StringWriter())).getSubcommands())
                .containsKeys("guard", "check", "plugin", "questions", "contract", "ingest");
    }

    // ---- watch (D-060) ----

    private static String event(String type, String ts, java.util.Map<String, Object> data) {
        java.util.Map<String, Object> e = new java.util.LinkedHashMap<>();
        e.put("type", type);
        e.put("data", data);
        e.put("id", type + "-" + ts);
        e.put("timestamp", ts);
        e.put("parentId", null);
        return Json.compact(e) + "\n";
    }

    @Test
    void watchOncePrintsTheRepoSessionFromAFixture() throws IOException {
        Path copilot = tmp.resolve("copilot");
        Path dir = Files.createDirectories(copilot.resolve("session-state/fixture-1"));
        Files.writeString(dir.resolve("workspace.yaml"), "id: fixture-1\ncwd: " + repo + "\n");
        String log = event("session.start", "2026-12-13T10:00:00Z", java.util.Map.of("sessionId", "fixture-1"))
                + event("tool.execution_start", "2026-12-13T10:00:01Z", java.util.Map.of("toolCallId", "c1",
                        "toolName", "task", "arguments", java.util.Map.of("agent_type", "aisdlc:griller",
                                "description", "Round 1", "prompt", "BRIEF TEXT")))
                + event("subagent.started", "2026-12-13T10:00:02Z", java.util.Map.of("toolCallId", "c1",
                        "agentName", "aisdlc:griller", "agentDisplayName", "Griller", "model", "claude-sonnet-5.5"))
                + event("tool.execution_start", "2026-12-13T10:00:03Z", java.util.Map.of("toolCallId", "c2",
                        "toolName", "edit", "parentToolCallId", "c1", "arguments", java.util.Map.of(
                                "path", repo.resolve("docs/aisdlc/x.md").toString(), "new_str", "FILE BODY")))
                + "{ not json\n"
                + event("session.shutdown", "2026-12-13T10:00:09Z", java.util.Map.of());
        Files.writeString(dir.resolve("events.jsonl"), log);
        assertThat(run("watch", "--once", "--copilot-home", copilot.toString())).as(err).isZero();
        assertThat(out).contains("-- source: session log; session fixture-1 (not running)")
                .contains("task  aisdlc:griller: Round 1")
                .contains(">> griller started (claude-sonnet-5.5)")
                .containsPattern("griller +edit  docs/aisdlc/x\\.md")
                .contains("-- session ended")
                .doesNotContain("BRIEF").doesNotContain("FILE BODY");
        assertThat(run("watch", "--list", "--copilot-home", copilot.toString())).as(err).isZero();
        assertThat(out).contains("griller").contains("aisdlc:griller");
        assertThat(run("watch", "--once", "--copilot-home", tmp.resolve("none").toString())).isEqualTo(2);
        assertThat(err).contains("no Copilot session found");
    }

    @Test
    void theHookFeedWrittenByTheGuardIsReadByWatch() throws IOException {
        aisdlc.guard.GuardState.write(repo, null, null);
        String start = Json.compact(java.util.Map.of("sessionId", "main-1", "timestamp", 1797156001000L,
                "cwd", repo.toString(), "transcriptPath", tmp.resolve("x/main-1/events.jsonl").toString(),
                "agentName", "aisdlc:griller", "agentDisplayName", "Griller", "agentDescription", "d"));
        String call = Json.compact(java.util.Map.of("sessionId", "sub-1", "timestamp", 1797156002000L,
                "cwd", repo.toString(), "toolName", "create", "toolArgs", java.util.Map.of(
                        "path", repo.resolve("docs/q.md").toString(), "file_text", "SECRET BODY")));
        String stop = Json.compact(java.util.Map.of("sessionId", "main-1", "timestamp", 1797156005000L,
                "cwd", repo.toString(), "agentName", "aisdlc:griller", "stopReason", "end_turn",
                "response", "SECRET RESPONSE"));
        guard(start, "subagentStart");
        guard(call, "preToolUse");
        guard(stop, "subagentStop");
        assertThat(run("watch", "--once", "--source", "hooks", "--copilot-home", tmp.resolve("none").toString()))
                .as(err).isZero();
        assertThat(out).contains("-- source: hook feed")
                .contains(">> griller started")
                .containsPattern("griller +create  docs/q\\.md")
                .contains("<< griller finished: 1 tool call, 4.0s (end_turn)")
                .doesNotContain("SECRET");
        String feed = Files.readString(repo.resolve(".aisdlc/local/activity/agents.jsonl"))
                + Files.readString(repo.resolve(".aisdlc/local/activity/tools.jsonl"));
        assertThat(feed).doesNotContain("SECRET");
    }

    private void guard(String stdin, String event) {
        picocli.CommandLine cl = new picocli.CommandLine(new aisdlc.guard.cli.GuardCommand(
                new java.io.ByteArrayInputStream(stdin.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                aisdlc.core.Clock.system()));
        StringWriter o = new StringWriter();
        cl.setOut(new PrintWriter(o));
        assertThat(cl.execute("--event", event, "--repo", repo.toString())).isZero();
        assertThat(o.toString()).isEmpty();
    }
}
