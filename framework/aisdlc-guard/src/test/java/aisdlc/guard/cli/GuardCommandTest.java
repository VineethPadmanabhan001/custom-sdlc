package aisdlc.guard.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.guard.GuardState;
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
}
