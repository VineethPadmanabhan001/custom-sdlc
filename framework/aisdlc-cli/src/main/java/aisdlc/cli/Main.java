package aisdlc.cli;

import aisdlc.core.AisdlcException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/** Entry point of {@code aisdlc.jar}. */
@Command(name = "aisdlc", mixinStandardHelpOptions = true, versionProvider = Main.Version.class,
        scope = CommandLine.ScopeType.INHERIT, // every subcommand gets --help and --version
        description = "Spec-driven development lifecycle tool.")
public final class Main implements Runnable {

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

    /**
     * The one place where commands are registered. Each entry is an object of a class annotated with
     * {@code @Command}. Other modules add their command classes here (one line each).
     */
    static List<Object> commands() {
        return List.of(
                new ConfigCommand(),
                // stage 1: the ingest module's command, followed by marking stale items after a re-ingest
                new aisdlc.engine.cli.IngestCommand(),
                new aisdlc.contract.cli.ContractCommand(),
                new aisdlc.questions.cli.QuestionsCommand(),
                new aisdlc.guard.cli.GuardCommand(),
                new aisdlc.engine.cli.CheckCommand(),
                new aisdlc.engine.cli.StartCommand(),
                new aisdlc.engine.cli.StepCommand(),
                new aisdlc.engine.cli.StatusCommand(),
                new aisdlc.engine.cli.StateCommand(),
                new aisdlc.engine.cli.ModeCommand(),
                new aisdlc.engine.cli.CloseCommand(),
                new aisdlc.engine.cli.PluginCommand(),
                new aisdlc.watch.cli.WatchCommand()
        );
    }

    public static void main(String[] args) {
        PrintWriter out = new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8), true);
        PrintWriter err = new PrintWriter(new OutputStreamWriter(System.err, StandardCharsets.UTF_8), true);
        int code = run(args, out, err);
        out.flush();
        err.flush();
        System.exit(code);
    }

    /** Runs a command line and returns the exit code; used by {@link #main} and by tests. */
    public static int run(String[] args, PrintWriter out, PrintWriter err) {
        return commandLine(out, err).execute(args);
    }

    static CommandLine commandLine(PrintWriter out, PrintWriter err) {
        CommandLine cmd = new CommandLine(new Main());
        for (Object c : commands()) {
            cmd.addSubcommand(c);
        }
        cmd.setOut(out);
        cmd.setErr(err);
        cmd.setExecutionExceptionHandler((ex, c, parseResult) -> {
            if (ex instanceof AisdlcException a) {
                err.print(a.getMessage() + "\n");
                err.flush();
                return a.exitCode();
            }
            err.print("internal error: " + ex + "\n");
            if (System.getenv("AISDLC_DEBUG") != null) {
                ex.printStackTrace(err);
            }
            err.flush();
            return AisdlcException.INTERNAL;
        });
        return cmd;
    }

    @Override
    public void run() {
        throw new CommandLine.ParameterException(spec.commandLine(), "a command is required");
    }

    /** Reads the version that Maven wrote into the jar. */
    public static final class Version implements CommandLine.IVersionProvider {
        @Override
        public String[] getVersion() {
            return new String[] {"aisdlc " + version()};
        }
    }

    static String version() {
        try (InputStream in = Main.class.getResourceAsStream("/aisdlc-version.properties")) {
            if (in != null) {
                Properties p = new Properties();
                p.load(in);
                String v = p.getProperty("version");
                if (v != null && !v.contains("${")) {
                    return v.trim();
                }
            }
        } catch (IOException e) {
            // fall through
        }
        return "dev";
    }
}
