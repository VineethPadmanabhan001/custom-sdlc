package aisdlc.vcs.cli;

import aisdlc.core.FeatureState;
import aisdlc.vcs.AdoStub;
import aisdlc.vcs.PrService;
import aisdlc.core.Git;
import aisdlc.core.StateStore;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code aisdlc pr record <n> [--branch <b>] [--retargeted]} (human only). */
@Command(name = "record", description = "Record the number of the pull request you opened (human only).")
public class PrRecordCommand extends VcsCommand {

    @Parameters(index = "0", paramLabel = "<n>", description = "The pull request number.")
    int number;

    @Option(names = "--branch", paramLabel = "<b>", description = "The branch the PR is for (default: the current stage's branch).")
    String branch;

    @Option(names = "--retargeted", description = "Record that the last prepared retarget was done.")
    boolean retargeted;

    @Override
    protected int run() {
        String f = resolveFeature();
        AdoStub stub = stub(f, false);
        FeatureState.Pr pr = new PrService(new StateStore(repoRoot()), stub, new Git(repoRoot())).record(f, number, branch, retargeted);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("pr", pr);
            printJson(o);
        } else if (retargeted) {
            println("Recorded: PR " + pr.number + " (" + pr.branch + ") now targets " + pr.target + ".");
        } else {
            println("Recorded: PR " + pr.number + " for " + pr.branch + " (target " + pr.target + ").");
        }
        return 0;
    }
}
