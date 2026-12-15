package aisdlc.engine.cli;

import aisdlc.engine.HumanActions;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc needs done <task> [--reason <text>]} (slice 2, DD-30): human-only (DD-5). The developer confirms a home
 * task's {@code Needs} by hand: a linked feature's phase is built where the jar cannot read its state, or its library is
 * released. The guard asks the developer for it, and the jar refuses it while an agent step is open.
 */
@Command(mixinStandardHelpOptions = true, name = "needs", description = "Linked features: confirm a task's Needs by hand "
        + "(human-only).", subcommands = {NeedsCommand.Done.class})
public class NeedsCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "the needs command takes a subcommand: done");
    }

    /** {@code needs done <task> [--reason <text>]}: records {@code needs.confirmed}. */
    @Command(name = "done", description = "Human-only. Confirm the Needs of a task: the linked feature's phase is built, "
            + "or its library is released. The next aisdlc step can then start the task.")
    public static class Done extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<task>", description = "The task whose Needs is met, such as P2-T1.")
        String task;

        @Option(names = "--reason", paramLabel = "<text>", description = "Why it is met (for example, the release's "
                + "version); recorded.")
        String reason;

        @Override
        protected int run() {
            String f = resolveFeature();
            String line = new HumanActions(engine()).needsDone(f, task, reason);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("task", task);
                o.put("reason", reason);
                o.put("message", line);
                printJson(o);
            } else {
                println(line);
            }
            return 0;
        }
    }
}
