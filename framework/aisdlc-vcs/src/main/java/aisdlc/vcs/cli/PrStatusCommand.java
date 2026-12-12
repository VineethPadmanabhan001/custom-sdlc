package aisdlc.vcs.cli;

import aisdlc.core.Git;
import aisdlc.core.StateStore;
import aisdlc.vcs.PrService;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code aisdlc pr status [--no-fetch]}. */
@Command(name = "status", description = "Fetch, find merged pull requests, and show each PR's number, target and state.")
public class PrStatusCommand extends VcsCommand {

    @Option(names = "--no-fetch", description = "Look only at what is already fetched.")
    boolean noFetch;

    @Override
    protected int run() {
        String f = resolveFeature();
        PrService.StatusReport report = new PrService(new StateStore(repoRoot()), stub(f, !noFetch), new Git(repoRoot())).status(f);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("prs", report.rows());
            o.put("warnings", report.warnings());
            printJson(o);
            return 0;
        }
        if (report.rows().isEmpty()) {
            println("No pull requests are prepared for " + f + ".");
        }
        for (PrService.Row r : report.rows()) {
            println(String.format("%-7s %-5s -> %-30s %-9s%s%s", r.number() == null ? "(none)" : "#" + r.number(),
                    r.phase() == null ? "plan" : r.phase(), r.target(), r.state(),
                    r.mergeCommit() == null ? "" : "  merge " + r.mergeCommit().substring(0, Math.min(8, r.mergeCommit().length())),
                    r.pendingRetarget() == null ? "" : "  (retarget to " + r.pendingRetarget() + " prepared, not recorded)"));
        }
        for (String w : report.warnings()) {
            println("Warning: " + w);
        }
        return 0;
    }
}
