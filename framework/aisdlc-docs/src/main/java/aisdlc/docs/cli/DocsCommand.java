package aisdlc.docs.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.docs.DocsApi;
import aisdlc.docs.DocsWeb;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;

/**
 * {@code aisdlc docs api|web} (DD-21): the only way agents read documentation. Exit codes: 0 text printed; 3 the
 * request was refused (not on the allow list, a library the project does not use, a bad URL); 1 the request was
 * allowed but failed (HTTP error, Maven failure, no such class).
 */
@Command(name = "docs", description = "Read documentation: from the Maven mirror (api) or from the allow list (web).",
        subcommands = {DocsCommand.Api.class, DocsCommand.Web.class})
public class DocsCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new picocli.CommandLine.ParameterException(spec.commandLine(), "a subcommand is required: api or web");
    }

    /** Shared options and helpers. */
    abstract static class Base implements java.util.concurrent.Callable<Integer> {

        @Option(names = "--repo", hidden = true, description = "Repo root (default: the nearest folder with .git above the current folder).")
        Path repo;

        @Option(names = "--feature", hidden = true, description = "Feature to record in the docs log (default: the one named by the open agent step).")
        String feature;

        @Spec
        CommandSpec spec;

        ProcessRunner runner = ProcessRunner.system();

        Path repoRoot() {
            if (repo != null) {
                return repo.toAbsolutePath().normalize();
            }
            Path cwd = Path.of("").toAbsolutePath();
            Path found = Git.findRepoRoot(cwd);
            return found != null ? found : cwd;
        }

        PrintWriter out() {
            return spec.commandLine().getOut();
        }

        /** The feature and run of the open agent step, from {@code guard.json}; null fields when there is none. */
        String[] stepContext(Path root) {
            String f = feature;
            String step = null;
            Path guard = new Paths(root).guardState();
            if (Files.isRegularFile(guard)) {
                try {
                    JsonNode run = Json.readTree(guard).get("run");
                    if (run != null && run.isObject()) {
                        step = text(run, "id");
                        JsonNode agentStep = run.get("agentStep");
                        if (f == null && agentStep != null && agentStep.isObject()) {
                            f = text(agentStep, "feature");
                        }
                    }
                } catch (RuntimeException e) {
                    // the log line just has no step
                }
            }
            return new String[] {f, step};
        }

        private static String text(JsonNode node, String field) {
            JsonNode v = node.get(field);
            return v == null || v.isNull() ? null : v.asText();
        }

        Integer print(String text) {
            out().print(text.endsWith("\n") ? text : text + "\n");
            out().flush();
            return 0;
        }
    }

    @Command(name = "api", description = "Sources or Javadoc of a library, at the version the project uses (through Maven).")
    static class Api extends Base {

        @Parameters(index = "0", paramLabel = "<group:artifact[:version]>", description = "The library; a version is needed only for a library the project does not use.")
        String coordinate;

        @Parameters(index = "1", arity = "0..1", paramLabel = "<class>", description = "A class, such as com.example.Foo; without it the packages and public classes are listed.")
        String className;

        @Override
        public Integer call() {
            Path root = repoRoot();
            Config config = Config.load(root);
            String[] ctx = stepContext(root);
            DocsApi.Result r = DocsApi.forConfig(root, config, runner).lookup(coordinate, className, ctx[0]);
            if (r.ok()) {
                String[] gav = coordinate.split(":");
                return print(r.render(gav[0] + ":" + gav[1]));
            }
            throw r.refused() ? AisdlcException.refused("docs api: " + r.reason())
                    : AisdlcException.checkFailed("docs api: " + r.reason());
        }
    }

    @Command(name = "web", description = "A page from the documentation allow list (GET only, logged).")
    static class Web extends Base {

        @Parameters(index = "0", paramLabel = "<url>", description = "An https URL on the allow list. No query string, no user info, at most 300 characters.")
        String url;

        @Override
        public Integer call() {
            Path root = repoRoot();
            Config config = Config.load(root);
            String[] ctx = stepContext(root);
            DocsWeb.Result r = DocsWeb.forConfig(root, config, runner).fetch(url, ctx[0], ctx[1]);
            if (r.ok()) {
                return print(r.render());
            }
            throw r.refused() ? AisdlcException.refused("docs web: refused: " + r.reason())
                    : AisdlcException.checkFailed("docs web: " + r.reason());
        }
    }
}
