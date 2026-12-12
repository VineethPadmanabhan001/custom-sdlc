package aisdlc.questions.cli;

import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.questions.QuestionService;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * Common options and output helpers for the questions commands: {@code --feature}, {@code --json}, and the hidden
 * {@code --repo} (same meaning as in the main program). Throw {@link aisdlc.core.AisdlcException} to end with a code.
 */
abstract class QuestionsBase implements Callable<Integer> {

    @Option(names = "--feature", description = "Feature name (default: the only feature started here).")
    protected String feature;

    @Option(names = "--json", description = "Print one JSON object instead of text.")
    protected boolean json;

    @Option(names = "--repo", hidden = true, description = "Repo root (default: the nearest folder with .git above the current folder).")
    protected Path repo;

    @Spec
    protected CommandSpec spec;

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

    protected QuestionService service() {
        Path root = repoRoot();
        return new QuestionService(root, FeatureResolver.resolve(root, feature));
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
