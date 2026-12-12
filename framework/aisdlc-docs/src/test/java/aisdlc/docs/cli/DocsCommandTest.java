package aisdlc.docs.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class DocsCommandTest {

    @TempDir
    Path repo;

    StringWriter out;
    StringWriter err;
    List<List<String>> mavenCalls;

    @BeforeEach
    void setUp() throws Exception {
        Files.createDirectories(repo.resolve(".git"));
        out = new StringWriter();
        err = new StringWriter();
        mavenCalls = new ArrayList<>();
    }

    /** Runs the command the way Main does: an AisdlcException becomes its exit code. */
    private int run(String... args) {
        CommandLine cmd = new CommandLine(new DocsCommand());
        cmd.setOut(new PrintWriter(out, true));
        cmd.setErr(new PrintWriter(err, true));
        cmd.setExecutionExceptionHandler((ex, c, pr) -> {
            if (ex instanceof AisdlcException a) {
                c.getErr().println(a.getMessage());
                return a.exitCode();
            }
            throw new IllegalStateException(ex);
        });
        // a runner for the api subcommand that never starts Maven
        ProcessRunner fake = request -> {
            mavenCalls.add(request.command());
            return ProcessRunner.Result.of(1, "[ERROR] offline in the test");
        };
        Object api = cmd.getSubcommands().get("api").getCommandSpec().userObject();
        ((DocsCommand.Base) api).runner = fake;
        return cmd.execute(args);
    }

    private List<String> logLines() throws Exception {
        Path log = repo.resolve(".aisdlc/local/docs-log.jsonl");
        return Files.isRegularFile(log) ? Files.readAllLines(log) : List.of();
    }

    @Test
    void aWebUrlNotOnTheListExitsWith3AndIsLogged() throws Exception {
        int code = run("web", "https://example.com/x", "--repo", repo.toString());
        assertThat(code).isEqualTo(3);
        assertThat(err.toString()).contains("refused");
        assertThat(out.toString()).isEmpty();
        assertThat(logLines()).hasSize(1);
        assertThat(logLines().get(0)).contains("\"kind\":\"web\"").contains("\"result\":\"refused\"");
    }

    @Test
    void httpIsRefusedFromTheCommandLine() throws Exception {
        assertThat(run("web", "http://127.0.0.1:8080/x", "--repo", repo.toString())).isEqualTo(3);
        assertThat(err.toString()).contains("https");
    }

    @Test
    void thereIsNoOptionToAllowHttpOrAnotherMethod() {
        assertThat(run("web", "https://example.com/x", "--allow-http", "--repo", repo.toString())).isEqualTo(2);
        assertThat(run("web", "https://example.com/x", "--method", "POST", "--repo", repo.toString())).isEqualTo(2);
        assertThat(run("web", "https://example.com/x", "-X", "POST", "--repo", repo.toString())).isEqualTo(2);
    }

    @Test
    void theFeatureAndStepComeFromTheOpenAgentStep() throws Exception {
        Files.createDirectories(repo.resolve(".aisdlc/local"));
        Files.writeString(repo.resolve(".aisdlc/local/guard.json"),
                "{\"schema\":1,\"run\":{\"id\":\"S-42\",\"leaseUntil\":\"2999-01-01T00:00:00Z\","
                        + "\"agentStep\":{\"agent\":\"aisdlc:builder\",\"stage\":8,\"feature\":\"order-status\"}}}");
        run("web", "https://example.com/x", "--repo", repo.toString());
        assertThat(logLines().get(0)).contains("\"feature\":\"order-status\"").contains("\"step\":\"S-42\"");
    }

    @Test
    void aBadApiCoordinateExitsWith3WithoutRunningMaven() throws Exception {
        assertThat(run("api", "not-a-coordinate", "--repo", repo.toString())).isEqualTo(3);
        assertThat(mavenCalls).isEmpty();
        assertThat(logLines()).hasSize(1);
        assertThat(logLines().get(0)).contains("\"kind\":\"api\"").contains("\"result\":\"refused\"");
    }

    @Test
    void aMavenFailureExitsWith1() {
        assertThat(run("api", "com.example:lib:1.0", "com.example.Foo", "--repo", repo.toString())).isEqualTo(1);
        assertThat(err.toString()).contains("docs api:");
        assertThat(mavenCalls).isNotEmpty();
    }

    @Test
    void aSubcommandIsRequired() {
        assertThat(run()).isEqualTo(2);
    }
}
