package aisdlc.engine.cli;

import aisdlc.core.Feature;
import aisdlc.engine.Cleanup;
import aisdlc.engine.HumanActions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code aisdlc cleanup [<feature>] [--dry-run]} (D-089): removes the scratch files aisdlc left on this machine. Without a
 * feature, of every feature of the repo (the end of a work session); with one, of that feature, all of them once it is
 * finished. Human-only (DD-5): the guard asks the developer. {@code --dry-run} only lists, and an agent may run it.
 */
@Command(name = "cleanup", description = "Remove the scratch files aisdlc left on this machine: build logs, PR text drafts, "
        + "leftover files of ended steps, Copilot's logs of a finished feature's web UI runs. Without <feature>, every "
        + "feature (the end of a work session); the record, the branches and the clones stay. Human-only: the guard asks "
        + "the developer. --dry-run only lists.")
public class CleanupCommand extends EngineCommand {

    @Parameters(index = "0", arity = "0..1", paramLabel = "<feature>", description = "One feature (default: every feature of the repo).")
    String name;

    @Option(names = "--dry-run", description = "List what would be removed, and remove nothing.")
    boolean dryRun;

    @Override
    protected int run() {
        String f = name == null ? null : Feature.require(name);
        Cleanup cleanup = new Cleanup(engine());
        if (dryRun) {
            Cleanup.Plan plan = f == null ? cleanup.planAll() : cleanup.plan(f);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("dryRun", true);
                List<Map<String, Object>> items = new ArrayList<>();
                for (Cleanup.Item i : plan.items()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("path", i.path().toString());
                    m.put("bytes", i.bytes());
                    m.put("feature", i.feature());
                    m.put("what", i.what());
                    items.add(m);
                }
                o.put("items", items);
                o.put("notes", plan.notes());
                o.put("message", plan.text());
                printJson(o);
            } else {
                println(plan.text());
                if (!plan.isEmpty()) {
                    println("To remove them: aisdlc cleanup" + (f == null ? "" : " " + f));
                }
            }
            return 0;
        }
        Cleanup.Result r = new HumanActions(engine()).cleanup(f);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("files", r.files());
            o.put("bytes", r.bytes());
            o.put("failed", r.failed());
            o.put("message", r.text());
            printJson(o);
        } else {
            println(r.text());
        }
        return 0;
    }
}
