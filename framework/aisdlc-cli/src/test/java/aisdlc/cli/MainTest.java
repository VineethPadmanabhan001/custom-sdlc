package aisdlc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

class MainTest {

    @TempDir
    Path tmp;

    private record Result(int code, String out, String err) {
    }

    private Result run(String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code = Main.run(args, new PrintWriter(out), new PrintWriter(err));
        return new Result(code, out.toString(), err.toString());
    }

    @Test
    void versionPrintsTheProjectVersion() {
        Result r = run("--version");
        assertThat(r.code()).isZero();
        assertThat(r.out()).startsWith("aisdlc ").doesNotContain("${");
        assertThat(r.out().trim()).isEqualTo("aisdlc " + Main.version());
        String pom = aisdlc.core.TextFiles.read(Path.of("..", "pom.xml"));
        assertThat(Main.version()).isEqualTo(pom.replaceFirst("(?s).*?<artifactId>aisdlc-parent</artifactId>\\s*<version>([^<]+)<.*", "$1"));
    }

    @Test
    void noCommandIsAUsageError() {
        assertThat(run().code()).isEqualTo(2);
        assertThat(run("nonsense").code()).isEqualTo(2);
    }

    @Test
    void configGetPrintsScalarsAsPlainText() throws Exception {
        Path repo = tmp.resolve("repo");
        Files.createDirectories(repo.resolve(".aisdlc"));
        Files.writeString(repo.resolve(".aisdlc/config.yaml"), "steps:\n  leaseMinutes: 99\n");
        Result r = run("config", "get", "steps.leaseMinutes", "--repo", repo.toString());
        assertThat(r.code()).isZero();
        assertThat(r.out()).isEqualTo("99\n");
        assertThat(run("config", "get", "branches.prefix", "--repo", repo.toString()).out()).isEqualTo("aisdlc\n");
    }

    @Test
    void configGetPrintsMapsAsJsonAndSupportsJsonFlag() {
        Result map = run("config", "get", "branches", "--repo", tmp.toString());
        assertThat(map.code()).isZero();
        assertThat(map.out()).isEqualTo("{\n  \"prefix\": \"aisdlc\",\n  \"base\": \"main\",\n  \"remote\": \"origin\"\n}\n");
        Result json = run("config", "get", "grill.maxRounds", "--json", "--repo", tmp.toString());
        assertThat(json.out()).isEqualTo("{\n  \"key\": \"grill.maxRounds\",\n  \"value\": 3\n}\n");
    }

    @Test
    void configGetUnknownKeyExits2() {
        Result r = run("config", "get", "no.such.key", "--repo", tmp.toString());
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("no.such.key");
        assertThat(r.out()).isEmpty();
    }

    @Test
    void configGetWarnsAboutPlatformOnlyKeysOnStderr() throws Exception {
        Files.createDirectories(tmp.resolve(".aisdlc"));
        Files.writeString(tmp.resolve(".aisdlc/config.yaml"), "guards:\n  form: java\n");
        Result r = run("config", "get", "guards.form", "--repo", tmp.toString());
        assertThat(r.code()).isZero();
        assertThat(r.out()).isEqualTo("java\n");
        assertThat(r.err()).contains("warning:").contains("guards.form");
    }

    @Test
    void configWithoutSubcommandIsAUsageError() {
        assertThat(run("config").code()).isEqualTo(2);
    }

    @Test
    void aisdlcExceptionExitCodesAndInternalErrorsAreMapped() {
        @Command(name = "boom")
        class Boom extends BaseCommand {
            @Override
            protected int run() {
                throw AisdlcException.refused("not allowed now");
            }
        }
        @Command(name = "crash")
        class Crash extends BaseCommand {
            @Override
            protected int run() {
                throw new IllegalStateException("oops");
            }
        }
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cmd = Main.commandLine(new PrintWriter(out), new PrintWriter(err));
        cmd.addSubcommand(new Boom());
        cmd.addSubcommand(new Crash());
        assertThat(cmd.execute("boom")).isEqualTo(3);
        assertThat(err.toString()).isEqualTo("not allowed now\n");
        err.getBuffer().setLength(0);
        assertThat(cmd.execute("crash")).isEqualTo(4);
        assertThat(err.toString()).contains("internal error").contains("oops");
    }

    @Test
    void registeredCommandsAreSubcommands() {
        CommandLine cmd = Main.commandLine(new PrintWriter(new StringWriter()), new PrintWriter(new StringWriter()));
        assertThat(cmd.getSubcommands()).containsKey("config");
    }
}
