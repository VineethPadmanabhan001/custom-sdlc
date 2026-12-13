package aisdlc.engine.cli;

import aisdlc.engine.StepRegistry;
import aisdlc.engine.TaskCommits;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc task done <task> [--by-hand]} and {@code aisdlc task reset <task>} (spec section 7; DD-4, DD-24, O-49).
 * The work is done by {@link TaskCommits}; this class only reads the arguments and prints.
 */
@Command(mixinStandardHelpOptions = true, name = "task", description = "Finish a task (check, tick and commit in one "
        + "step), finish it by hand (human-only), or drop the attempt in flight.",
        subcommands = {TaskCommand.Done.class, TaskCommand.Reset.class})
public class TaskCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "task needs a subcommand: done or reset");
    }

    /** {@code task done <task> [--by-hand]}. */
    @Command(name = "done", mixinStandardHelpOptions = true, description = "Check that the last precheck on the current "
            + "tree is green, tick the task in plan.md and commit the code with plan.md, in one step (DD-4). Without "
            + "--by-hand it finishes a reported agent attempt whose tree is in place. --by-hand (human-only): you did the "
            + "task; the commit has no AI trailer, or AI-Assisted: partial when agents attempted it first.")
    public static class Done extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<task>", description = "The task ID, such as P1-T3.")
        String task;

        @Option(names = "--by-hand", description = "Human-only: the developer did the task (DD-24). It still needs a green "
                + "precheck on the tree.")
        boolean byHand;

        @Override
        protected int run() {
            String f = resolveFeature();
            TaskCommits commits = new TaskCommits(StepRegistry.standard(engine()));
            TaskCommits.Done d = byHand ? commits.byHand(f, task) : commits.done(f, task);
            if (wantsJson()) {
                Map<String, Object> m = new LinkedHashMap<>(d.toMap());
                m.put("feature", f);
                sayJson(m);
                return 0;
            }
            say("Committed " + d.task() + " as " + d.commit().substring(0, Math.min(10, d.commit().length())) + ": "
                    + d.subject());
            say("Ticked in plan.md; finished by " + d.finishedBy() + "; precheck " + d.precheck() + "; "
                    + (d.assisted() == null ? "no AI trailer." : "AI-Assisted: " + d.assisted() + "."));
            return 0;
        }
    }

    /** {@code task reset <task>}. */
    @Command(name = "reset", mixinStandardHelpOptions = true, description = "Drop the attempt in flight of a task (O-49): "
            + "the tree is saved under the attempt's ref (refs/aisdlc/attempts/...) and restored to the commit the task "
            + "started from, and a pending check is cleared. No count changes.")
    public static class Reset extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<task>", description = "The task ID (P1-T3), or another work ID "
                + "(P1-T3-violations).")
        String task;

        @Override
        protected int run() {
            String f = resolveFeature();
            String msg = new TaskCommits(StepRegistry.standard(engine())).reset(f, task);
            if (wantsJson()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("feature", f);
                m.put("work", task);
                m.put("message", msg);
                sayJson(m);
            } else {
                say(msg);
            }
            return 0;
        }
    }
}
