package aisdlc.vcs.cli;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.StateStore;
import aisdlc.vcs.PrService;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code aisdlc pr merged <n> [--outcome as-is|minor|major|abandoned]} (human only). */
@Command(name = "merged", description = "Record that a pull request was merged, and the reviewers' verdict (human only).")
public class PrMergedCommand extends VcsCommand {

    @Parameters(index = "0", paramLabel = "<n>", description = "The pull request number.")
    int number;

    @Option(names = "--outcome", paramLabel = "<outcome>", description = "as-is, minor, major or abandoned.")
    String outcome;

    @Override
    protected int run() {
        String f = resolveFeature();
        FeatureState.Pr pr = new PrService(new StateStore(repoRoot()), stub(f, false), new Git(repoRoot())).merged(f, number, outcome);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("pr", pr);
            printJson(o);
        } else {
            println("Recorded: PR " + number + (pr.merged != null ? " merged" : " not merged") + (pr.outcome != null ? ", outcome " + pr.outcome : "")
                    + ".");
            if (pr.completedIntoPhaseBranch) {
                println("Warning: it was completed into the phase branch " + pr.target + ". Phase branches have no branch policy.");
            }
        }
        return 0;
    }
}
