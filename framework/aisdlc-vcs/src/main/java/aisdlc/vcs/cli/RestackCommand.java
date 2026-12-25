package aisdlc.vcs.cli;

import aisdlc.vcs.Restack;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code aisdlc restack [--onto <target>]}. */
@Command(name = "restack", description = "Rebase the phases above a changed phase (force-push with lease), or onto the base branch after a merge. A conflict pauses for help (conflicts.help). Human-only: the guard asks the developer.")
public class RestackCommand extends VcsCommand {

    @Option(names = "--onto", paramLabel = "<target>", description = "After the PR below merged: move the lowest open phase onto this branch.")
    String onto;

    @Override
    protected int run() {
        String f = resolveFeature();
        Restack restack = restackFor(f);
        Restack.Result result = onto == null ? restack.restack(f) : restack.restackOnto(f, onto);
        printRestack(f, result);
        return 0;
    }
}
