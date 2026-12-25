package aisdlc.install.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import aisdlc.install.InstallEnvironment;
import aisdlc.install.ProbeHandler;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** WP24: the three commands through Picocli, with injected environments. */
class CommandsTest {

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    private CommandLine line(Object command) {
        CommandLine cl = new CommandLine(command);
        cl.setOut(new PrintWriter(out, true));
        cl.setErr(new PrintWriter(err, true));
        cl.setExecutionExceptionHandler((ex, c, p) -> {
            err.write(ex.getMessage() + "\n");
            return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
        });
        return cl;
    }

    @picocli.CommandLine.Command(name = "aisdlc", mixinStandardHelpOptions = true, scope = CommandLine.ScopeType.INHERIT)
    static class Root implements Runnable {
        public void run() {
        }
    }

    @Test
    void everyCommandHasHelpAsMainRegistersThem() {
        for (String name : List.of("setup", "doctor", "update")) {
            StringWriter o = new StringWriter();
            CommandLine cl = new CommandLine(new Root());
            cl.setColorScheme(CommandLine.Help.defaultColorScheme(CommandLine.Help.Ansi.OFF));
            cl.addSubcommand(new SetupCommand());
            cl.addSubcommand(new DoctorCommand());
            cl.addSubcommand(new UpdateCommand());
            cl.setOut(new PrintWriter(o, true));
            StringWriter e = new StringWriter();
            cl.setErr(new PrintWriter(e, true));
            assertThat(cl.execute(name, "--help")).as(name + ": " + e).isEqualTo(0);
            assertThat(o.toString()).contains("Usage:").contains(name);
            assertThat(o.toString()).doesNotContain("--sandbox").doesNotContain("--copilot");
        }
        StringWriter o = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
            cl.setColorScheme(CommandLine.Help.defaultColorScheme(CommandLine.Help.Ansi.OFF));
        cl.addSubcommand(new SetupCommand());
        cl.setOut(new PrintWriter(o, true));
        cl.execute("setup", "--help");
        assertThat(o.toString()).contains("--team", "--kit-url", "--from", "--standards");
    }

    @Test
    void updateKeepsItsOwnVersionOptionUnderMainsInheritedStandardOptions() {
        CommandLine cl = new CommandLine(new Root());
        cl.addSubcommand(new UpdateCommand());

        var parsed = cl.parseArgs("update", "--version", "2.0.0");

        assertThat(parsed.subcommand().matchedOption("--version").<String>getValue()).isEqualTo("2.0.0");
    }

    @Test
    void setupNeedsATeam() {
        assertThat(line(new SetupCommand()).execute()).isEqualTo(2);
        assertThat(err.toString()).contains("--team");
    }

    @Test
    void setupRunsThroughPicocliWithAnInjectedEnvironment(@TempDir Path tmp) {
        aisdlc.install.SandboxAccess sb = new aisdlc.install.SandboxAccess(tmp);

        int exit = line(new SetupCommand(sb.env())).execute("--team", "x", "--kit-url", sb.kitUrl(), "--from", sb.dist("3.0.0").toString());

        assertThat(exit).as(out.toString() + err).isEqualTo(0);
        assertThat(out.toString()).contains("version 3.0.0").contains("doctor: OK");
        assertThat(Files.isRegularFile(sb.userHomeDir().resolve("install.json"))).isTrue();
    }

    @Test
    void setupTakesTheTwoFoldersAndRefusesOneThatIsNotAFullPath(@TempDir Path tmp) {
        aisdlc.install.SandboxAccess sb = new aisdlc.install.SandboxAccess(tmp);
        Path clones = tmp.resolve("clones");

        // D-090: with an injected environment the user home is the environment's, and --user-home asks to store it
        int exit = line(new SetupCommand(sb.env())).execute("--team", "x", "--kit-url", sb.kitUrl(), "--from",
                sb.dist("3.0.0").toString(), "--user-home", sb.userHomeDir().toString(), "--clone-dir", clones.toString());

        assertThat(exit).as(out.toString() + err).isEqualTo(0);
        assertThat(out.toString()).contains("AISDLC_USER_HOME=" + sb.userHomeDir()).contains("clones of other repos go to " + clones);
        assertThat(aisdlc.core.InstallInfo.read(sb.userHomeDir().resolve("install.json")).cloneDirPath()).isEqualTo(clones);

        assertThat(line(new SetupCommand(sb.env())).execute("--team", "x", "--user-home", "relative")).isEqualTo(2);
        assertThat(err.toString()).contains("--user-home takes a full path");
        assertThat(line(new SetupCommand(sb.env())).execute("--team", "x", "--kit-url", sb.kitUrl(), "--from",
                sb.dist("3.0.0").toString(), "--clone-dir", "relative")).isEqualTo(2);
        assertThat(err.toString()).contains("--clone-dir takes a full path");
    }

    @Test
    void updateNeedsAVersionSource(@TempDir Path tmp) {
        aisdlc.install.SandboxAccess sb = new aisdlc.install.SandboxAccess(tmp);

        assertThat(line(new UpdateCommand(sb.env())).execute()).isEqualTo(2);
        assertThat(err.toString()).contains("--version").contains("--from");
    }

    @Test
    void doctorPrintsLinesOrJsonAndExitsOneOnAFailure(@TempDir Path tmp) {
        aisdlc.install.SandboxAccess sb = new aisdlc.install.SandboxAccess(tmp);
        sb.healthy();

        assertThat(line(new DoctorCommand(sb.env(), null)).execute()).isEqualTo(0);
        assertThat(out.toString()).contains("OK    java").contains("doctor: OK");

        out.getBuffer().setLength(0);
        sb.breakAutoUpdate();
        assertThat(line(new DoctorCommand(sb.env(), null)).execute("--json")).isEqualTo(1);
        JsonNode j = Json.parse(out.toString());
        assertThat(j.get("ok").asBoolean()).isFalse();
        assertThat(j.get("checks").size()).isGreaterThan(5);
    }

    @Test
    void doctorProbeGoesToTheRegisteredHandlerWithItsOptions(@TempDir Path tmp) {
        aisdlc.install.SandboxAccess sb = new aisdlc.install.SandboxAccess(tmp);
        List<ProbeHandler.Options> seen = new ArrayList<>();
        ProbeHandler handler = (env, options) -> {
            seen.add(options);
            env.say("probe ran");
            return 7;
        };

        int exit = line(new DoctorCommand(sb.env(), handler)).execute("--probe", "--allow-model-calls", "--docx", "x.docx", "--json");

        assertThat(exit).isEqualTo(7);
        assertThat(out.toString()).contains("probe ran");
        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).allowModelCalls()).isTrue();
        assertThat(seen.get(0).docx()).isEqualTo(Path.of("x.docx"));
        assertThat(seen.get(0).json()).isTrue();
    }

    @Test
    void doctorProbeWithoutAProbeModuleSaysSo(@TempDir Path tmp) {
        aisdlc.install.SandboxAccess sb = new aisdlc.install.SandboxAccess(tmp);

        assertThat(line(new DoctorCommand(sb.env(), null)).execute("--probe")).isEqualTo(2);
        assertThat(err.toString()).contains("no probe");
    }

    @Test
    void probeOptionsWithoutProbeAreRefused(@TempDir Path tmp) {
        aisdlc.install.SandboxAccess sb = new aisdlc.install.SandboxAccess(tmp);

        assertThat(line(new DoctorCommand(sb.env(), null)).execute("--allow-model-calls")).isEqualTo(2);
    }

    @Test
    void theRealEnvironmentInSandboxModeWritesNothingToTheRegistry(@TempDir Path tmp) {
        String[] keys = {"AISDLC_USER_HOME", "USERPROFILE", "COPILOT_HOME"};
        String[] old = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            old[i] = System.getProperty(keys[i]);
        }
        System.setProperty("AISDLC_USER_HOME", tmp.resolve("uh").toString());
        System.setProperty("USERPROFILE", tmp.resolve("profile").toString());
        System.setProperty("COPILOT_HOME", tmp.resolve("copilot").toString());
        try {
            // a program that does not exist: nothing is started when the environment is made or read
            InstallEnvironment env = InstallEnvironment.real(new PrintWriter(out), true, tmp.resolve("no-copilot.exe").toString());

            assertThat(env.userHome().root()).isEqualTo(tmp.resolve("uh").toAbsolutePath().normalize());
            assertThat(env.userProfile()).isEqualTo(tmp.resolve("profile").toAbsolutePath().normalize());
            assertThat(env.copilotHome()).isEqualTo(tmp.resolve("copilot").toAbsolutePath().normalize());
            assertThat(env.userEnv()).isInstanceOf(aisdlc.install.FileUserEnvironment.class);
            env.userEnv().set("COPILOT_AUTO_UPDATE", "false");
            assertThat(tmp.resolve("uh").resolve("user-env.json")).isRegularFile();
        } finally {
            for (int i = 0; i < keys.length; i++) {
                if (old[i] == null) {
                    System.clearProperty(keys[i]);
                } else {
                    System.setProperty(keys[i], old[i]);
                }
            }
        }
    }
}
