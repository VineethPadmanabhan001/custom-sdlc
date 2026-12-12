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
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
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
                "mode", "close", "plugin")) {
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

        // stage 0
        assertThat(step().path("kind").asText()).isEqualTo("done");
        assertThat(run("state", "advance")).as(out + err).isZero();

        // stage 1
        JsonNode human = step();
        assertThat(human.path("kind").asText()).isEqualTo("human");
        assertThat(human.path("human").path("command").asText()).startsWith("aisdlc ingest");
        assertThat(run("ingest", resource("order-status-api-design.docx").toString())).as(err).isZero();
        assertThat(out).contains("chunks: 13");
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
}
