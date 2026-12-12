package aisdlc.ingest.cli;

import aisdlc.core.Git;
import aisdlc.core.Json;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * Shared parts of the commands of the ingest and contract modules (these modules do not depend on aisdlc-cli):
 * {@code --json}, a hidden {@code --repo <dir>}, and LF-ended output. Commands throw
 * {@link aisdlc.core.AisdlcException} to end with an exit code.
 */
public abstract class CommandBase implements Callable<Integer> {

    @Option(names = "--json", description = "Print one JSON object instead of text.")
    protected boolean json;

    @Option(names = "--repo", hidden = true, description = "Repo root (default: the nearest folder with .git above the current folder).")
    protected Path repo;

    @Spec
    protected CommandSpec spec;

    /** Runs the command and returns the exit code. */
    protected abstract int run();

    @Override
    public final Integer call() {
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

    protected void println(String line) {
        out().print(line + "\n");
        out().flush();
    }

    protected void printJson(Object value) {
        println(Json.pretty(value));
    }
}
