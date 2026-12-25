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
     * The one place where commands are registered (WP21; spec section 7, A-11 to A-25). Each entry is an object of a class
     * annotated with {@code @Command}. {@link #commandLine} then adds {@code pr open} under {@code pr} (A-14) and wraps
     * {@code questions answer|import} with {@code QuestionsImpact} (section 7).
     */
    static List<Object> commands() {
        return List.of(
                new ConfigCommand(),
                // slice 1a: stages 0 to 5
                new aisdlc.engine.cli.IngestCommand(),
                new aisdlc.engine.cli.InputCommand(),     // slice 2, DD-26
                new aisdlc.engine.cli.NoteCommand(),
                new aisdlc.engine.cli.KnowledgeCommand(), // slice 2, DD-28
                new aisdlc.engine.cli.NeedsCommand(),     // slice 2, DD-30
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
                new aisdlc.engine.cli.CleanupCommand(), // D-089: the scratch files, at the end of a session or a feature
                new aisdlc.engine.cli.PluginCommand(),
                new aisdlc.watch.cli.WatchCommand(),
                // slice 1b: plan, build, review (A-18, A-24, A-25; DD-20)
                new aisdlc.engine.cli.PlanCommand(),
                new aisdlc.engine.cli.TaskCommand(),
                new aisdlc.engine.cli.ReviewCommand(),
                new aisdlc.engine.cli.CommitCommand(),
                new aisdlc.build.cli.PrecheckCommand(),
                new aisdlc.build.cli.TestCommand(),
                // WP41: folders for agents during a build (the file tools do not create them)
                new aisdlc.engine.cli.MkdirCommand(),
                // slice 1b: PRs, the stack, the fix path, reports (A-14, A-18; DD-10, DD-18, N-2, N-3)
                new aisdlc.vcs.cli.PrCommand(),
                new aisdlc.vcs.cli.RestackCommand(),
                new aisdlc.engine.cli.FixCommand(),
                // DD-33: help with merges (a conflict paused for help, the base branch brought in, a linked repo cloned)
                new aisdlc.engine.cli.ConflictCommand(),
                new aisdlc.vcs.cli.SyncCommand(),
                new aisdlc.vcs.cli.CloneCommand(),
                new aisdlc.report.cli.ReportCommand(),
                // slice 2, DD-32: the retro (stage 12, and again after it)
                new aisdlc.engine.cli.RetroCommand(),
                // slice 1b: documentation and kits (A-12, A-13)
                new aisdlc.docs.cli.DocsCommand(),
                // slice 2: the internal dependency map (DD-29)
                new aisdlc.deps.cli.DepsCommand(),
                new aisdlc.lint.cli.LintKitCommand(),
                // A-29: the plain-English rules for instructions to the models
                new aisdlc.lint.cli.LintWritingCommand(),
                // slice 1b: install (A-17); doctor --probe finds aisdlc-probe through ServiceLoader
                new aisdlc.install.cli.SetupCommand(),
                new aisdlc.install.cli.DoctorCommand(),
                new aisdlc.install.cli.UpdateCommand()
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
        cmd.getSubcommands().get("pr").addSubcommand(new aisdlc.engine.cli.PrOpenCommand());
        aisdlc.engine.cli.QuestionsImpact.install(cmd.getSubcommands().get("questions"));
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
