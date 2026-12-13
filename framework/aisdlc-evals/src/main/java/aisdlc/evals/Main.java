package aisdlc.evals;

import aisdlc.core.AisdlcException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/** Entry point of {@code aisdlc-evals.jar}. */
@Command(name = "aisdlc-evals", mixinStandardHelpOptions = true, subcommands = {GradeCommand.class, aisdlc.evals.build.GradeBuildCommand.class,
                aisdlc.evals.sdk.SdkRunCommand.class, aisdlc.evals.sdk.SnapshotCommand.class,
                aisdlc.evals.parity.ParityCommand.class},
        description = "Graders and the SDK engine for the evals: grade (batch grilling, slice 1a), grade-build (build-e2e, slice 1b)"
                + ", sdk-run, snapshot and parity (slice 1c).")
public final class Main implements Runnable {

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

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
        CommandLine cmd = new CommandLine(new Main());
        cmd.setOut(out);
        cmd.setErr(err);
        cmd.setExecutionExceptionHandler((ex, c, parseResult) -> {
            if (ex instanceof AisdlcException a) {
                err.print(a.getMessage() + "\n");
                err.flush();
                return a.exitCode();
            }
            err.print("internal error: " + ex + "\n");
            err.flush();
            return AisdlcException.INTERNAL;
        });
        return cmd.execute(args);
    }

    @Override
    public void run() {
        throw new CommandLine.ParameterException(spec.commandLine(), "a command is required: grade, grade-build, sdk-run, snapshot or parity");
    }
}
