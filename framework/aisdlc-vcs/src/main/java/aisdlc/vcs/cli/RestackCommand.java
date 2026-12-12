package aisdlc.vcs.cli;

import aisdlc.core.Git;
import aisdlc.core.StateStore;
import aisdlc.vcs.GitCli;
import aisdlc.vcs.Restack;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code aisdlc restack [--onto <target>]}. */
@Command(name = "restack", description = "Rebase the phases above a changed phase (force-push with lease), or onto the base branch after a merge.")
public class RestackCommand extends VcsCommand {

    @Option(names = "--onto", paramLabel = "<target>", description = "After the PR below merged: move the lowest open phase onto this branch.")
    String onto;

    @Override
    protected int run() {
        String f = resolveFeature();
        Restack restack = new Restack(new StateStore(repoRoot()), new GitCli(repoRoot(), runner()), new Git(repoRoot()), remote(f));
        Restack.Result result = onto == null ? restack.restack(f) : restack.restackOnto(f, onto);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("moved", result.moved());
            o.put("retargets", result.retargets());
            o.put("notes", result.notes());
            printJson(o);
            return 0;
        }
        for (Restack.Moved m : result.moved()) {
            println("Restacked " + m.phase() + " (" + m.branch() + ") onto " + m.onto() + (m.pushed() ? "; pushed with lease." : "; not on the remote yet, not pushed."));
        }
        result.retargets().forEach(n -> println(n.text()));
        result.notes().forEach(this::println);
        return 0;
    }
}
