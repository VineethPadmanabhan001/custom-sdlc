package aisdlc.vcs.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import aisdlc.vcs.AdoStub;
import aisdlc.vcs.GitCli;
import aisdlc.vcs.GitRemote;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** Common options and helpers of the vcs commands: {@code --feature}, {@code --json}, and the hidden {@code --repo}. */
abstract class VcsCommand implements Callable<Integer> {

    @Option(names = "--feature", paramLabel = "<feature>", description = "The feature (default: the only feature in .aisdlc/local).")
    protected String feature;

    @Option(names = "--json", description = "Print one JSON object instead of text.")
    protected boolean json;

    @Option(names = "--repo", hidden = true, description = "Repo root (default: the nearest folder with .git above the current folder).")
    protected Path repo;

    @Spec
    protected CommandSpec spec;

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

    /** {@code --feature}, else the only feature that has a state file here. */
    protected String resolveFeature() {
        if (feature != null && !feature.isBlank()) {
            return aisdlc.core.Feature.require(feature);
        }
        List<String> features = new StateStore(repoRoot()).list();
        if (features.size() == 1) {
            return features.get(0);
        }
        if (features.isEmpty()) {
            throw AisdlcException.usage("no feature is started here; run: aisdlc start <feature>, or pass --feature");
        }
        throw AisdlcException.usage("more than one feature is started (" + String.join(", ", features) + "); pass --feature <name>");
    }

    protected ProcessRunner runner() {
        return ProcessRunner.system();
    }

    protected Config config() {
        return Config.load(repoRoot());
    }

    protected AdoStub stub(String featureName, boolean fetch) {
        AdoStub stub = AdoStub.forFeature(repoRoot(), runner(), config(), featureName);
        return fetch ? stub : stub.withoutFetch();
    }

    protected GitRemote remote(String featureName) {
        Config c = config();
        return new GitRemote(new GitCli(repoRoot(), runner()), c.getString("branches.remote", "origin"),
                c.getString("branches.prefix", "aisdlc"), featureName);
    }

    /** A restack of this repo, pausing at a conflict when {@code conflicts.help} is on (DD-33). */
    protected aisdlc.vcs.Restack restackFor(String featureName) {
        return new aisdlc.vcs.Restack(new aisdlc.core.StateStore(repoRoot()), new GitCli(repoRoot(), runner()),
                new aisdlc.core.Git(repoRoot()), remote(featureName))
                .pauseOnConflict(aisdlc.vcs.Restack.helpOn(config().getString("conflicts.help", "on")));
    }

    /** Prints what a restack or a sync did, and the pause with its two ways on. */
    protected void printRestack(String featureName, aisdlc.vcs.Restack.Result result) {
        if (json) {
            java.util.Map<String, Object> o = new java.util.LinkedHashMap<>();
            o.put("feature", featureName);
            o.put("moved", result.moved());
            o.put("retargets", result.retargets());
            o.put("notes", result.notes());
            if (result.paused() != null) {
                o.put("paused", result.paused());
            }
            printJson(o);
            return;
        }
        for (aisdlc.vcs.Restack.Moved m : result.moved()) {
            println("Restacked " + m.phase() + " (" + m.branch() + ") onto " + m.onto() + (m.pushed() ? "; pushed with lease." : "; not on the remote yet, not pushed."));
        }
        result.retargets().forEach(n -> println(n.text()));
        result.notes().forEach(this::println);
        if (result.paused() != null) {
            println(result.paused().text());
        }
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
