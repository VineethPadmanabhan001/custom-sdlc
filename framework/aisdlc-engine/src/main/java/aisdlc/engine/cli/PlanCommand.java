package aisdlc.engine.cli;

import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.engine.ReviseRuns;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** {@code aisdlc plan revise [--split <task>] [--reason <r>]} (human-only, DD-20). */
@Command(mixinStandardHelpOptions = true, name = "plan", description = "Change the plan after it was written (human-only).",
        subcommands = {PlanCommand.Revise.class})
public class PlanCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "plan needs a subcommand: revise");
    }

    /**
     * {@code plan revise}: asks for a revise run. The next {@code step} answers {@code agent} planner with the reason; the
     * jar then checks the change (ticked tasks and ticks protected, every change names the revision) and records it in the
     * plan's revision log.
     */
    @Command(name = "revise", description = "Human-only. Ask for a plan revision: the planner revises plan.md for the review "
            + "comments in reviews/plan.md, or, with --split, replaces one task that is too big to finish. The next "
            + "`aisdlc step` runs it.")
    public static class Revise extends EngineCommand {

        @Option(names = "--split", paramLabel = "<task>", description = "Split this open task into smaller ones (for example "
                + "after a stop with too many failed attempts). Without it, the reason is the review comments.")
        String split;

        @Option(names = "--reason", paramLabel = "<r>", description = "Why; recorded in the revision log. The default names "
                + "the comments, or the task and its failed attempts.")
        String reason;

        @Override
        protected int run() {
            String f = resolveFeature();
            Engine engine = engine();
            ReviseRuns runs = new ReviseRuns(engine);
            String id = split != null ? runs.requestSplit(f, split, reason) : runs.requestComments(f, reason);
            FeatureState.PendingRevise p = engine.store().read(f).plan.pendingRevise;
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("revision", id);
                o.put("kind", p.kind);
                o.put("reason", p.reason);
                o.put("task", p.task);
                printJson(o);
                return 0;
            }
            println("Opened revision " + id + " (" + p.kind + "): " + p.reason);
            println("Next: `aisdlc step` (or the /aisdlc:next skill) runs the planner on it. plan.md stays locked for every "
                    + "other run.");
            return 0;
        }
    }
}
