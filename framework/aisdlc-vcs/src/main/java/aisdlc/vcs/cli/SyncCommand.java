package aisdlc.vcs.cli;

import aisdlc.vcs.Restack;
import picocli.CommandLine.Command;

/** {@code aisdlc sync} (DD-33, design section 16.2): bring the latest base branch into the feature's phases. */
@Command(name = "sync", description = "Bring the latest base branch (branches.base) into the feature: fetch it, rebase the lowest open phase onto it, and let the phases above follow. A conflict pauses for help. Human-only: the guard asks the developer.")
public class SyncCommand extends VcsCommand {

    @Override
    protected int run() {
        String f = resolveFeature();
        Restack.Result result = restackFor(f).sync(f, config().getString("branches.base", "main"));
        printRestack(f, result);
        return 0;
    }
}
