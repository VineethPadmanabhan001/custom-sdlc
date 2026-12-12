package aisdlc.cli;

import aisdlc.core.Git;
import aisdlc.core.Json;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * Base class for every command. It gives the {@code --json} flag (one JSON object instead of text), a hidden
 * {@code --repo <dir>} to name the repo root, and output helpers that always end lines with LF.
 * Throw {@link aisdlc.core.AisdlcException} to end with an exit code; {@link Main} prints the message to stderr.
 */
public abstract class BaseCommand implements Callable<Integer> {

    @Option(names = "--json", description = "Print one JSON object instead of text.")
    protected boolean json;

    @Option(names = "--repo", hidden = true, description = "Repo root (default: the nearest folder with .git above the current folder).")
    protected Path repo;

    @Spec
    protected CommandSpec spec;

    /** Runs the command and returns the exit code (0 ok). */
    protected abstract int run() throws Exception;

    @Override
    public final Integer call() throws Exception {
        return run();
    }

    protected Path repoRoot() {
        if (repo != null) {
            return repo.toAbsolutePath().normalize();
        }
        Path cwd = Path.of("").toAbsolutePath();
        Path found = Git.findRepoRoot(cwd);
        return found != null ? found : cwd;
    }

    protected PrintWriter out() {
        return spec.commandLine().getOut();
    }

    protected PrintWriter err() {
        return spec.commandLine().getErr();
    }

    /** Prints a line to stdout, ended by LF. */
    protected void println(String line) {
        out().print(line + "\n");
        out().flush();
    }

    /** Prints a line to stderr, ended by LF. */
    protected void printlnErr(String line) {
        err().print(line + "\n");
        err().flush();
    }

    /** Prints one pretty JSON object to stdout. */
    protected void printJson(Object value) {
        println(Json.pretty(value));
    }
}
