package aisdlc.vcs.cli;

import aisdlc.core.Git;
import aisdlc.core.StateStore;
import aisdlc.vcs.PrService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code aisdlc pr retarget [--branch <b>]}: prints which PR to retarget, and to which branch. */
@Command(name = "retarget", description = "Print which pull request to retarget and to which branch; record the prepared retarget.")
public class PrRetargetCommand extends VcsCommand {

    @Option(names = "--branch", paramLabel = "<b>", description = "Only the PR of this branch.")
    String branch;

    @Override
    protected int run() {
        String f = resolveFeature();
        List<PrService.RetargetNote> notes = new PrService(new StateStore(repoRoot()), stub(f, false), new Git(repoRoot())).retarget(f, branch);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("retargets", notes);
            printJson(o);
            return 0;
        }
        if (notes.isEmpty()) {
            println("Nothing to retarget. (Run aisdlc pr status first, so merges are known.)");
        }
        for (PrService.RetargetNote n : notes) {
            println(n.text());
        }
        return 0;
    }
}
