package aisdlc.engine.cli;

import aisdlc.core.FeatureState;
import aisdlc.engine.ConflictPath;
import aisdlc.engine.HumanActions;
import aisdlc.vcs.Restack;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc conflict ask|status|undo} (DD-33, design section 16.1): a restack or a sync paused at a conflict.
 * {@code ask} is the resolver's (the builder role may run it); {@code undo} is human-only (DD-5).
 */
@Command(mixinStandardHelpOptions = true, name = "conflict", description = "A restack or sync paused at a conflict: "
        + "ask (the resolver records a question), status, undo (human-only).",
        subcommands = {ConflictCommand.Ask.class, ConflictCommand.Status.class, ConflictCommand.Undo.class})
public class ConflictCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "the conflict command takes a subcommand: ask, status or undo");
    }

    /**
     * {@code conflict ask --question <q> [--why <w>] [--recommended <a>] [--option <o>]... [--about <file>]}: the
     * resolver records one question; the next step asks the developer.
     */
    @Command(name = "ask", description = "For the resolver: record one question about the paused conflict. The next aisdlc "
            + "step asks the developer, and a later run carries the answer.")
    public static class Ask extends EngineCommand {

        @Option(names = "--question", required = true, paramLabel = "<text>", description = "The question, in plain words.")
        String question;

        @Option(names = "--why", paramLabel = "<text>", description = "Why it matters: what each side of the conflict wants.")
        String why;

        @Option(names = "--recommended", paramLabel = "<text>", description = "The answer you recommend.")
        String recommended;

        @Option(names = "--option", paramLabel = "<text>", description = "Another answer the developer may pick; at most five.")
        List<String> options;

        @Option(names = "--about", paramLabel = "<file>", description = "The conflicted file the question is about.")
        String about;

        @Override
        protected int run() {
            String f = resolveFeature();
            String id = new ConflictPath(engine()).ask(f, new ConflictPath.NewQuestion(question, why, recommended,
                    options == null ? List.of() : options, about));
            if (json) {
                printJson(Map.of("feature", f, "id", id));
            } else {
                println("Recorded " + id + ". End your run: aisdlc asks the developer, and a later run carries the answer.");
            }
            return 0;
        }
    }

    /** {@code conflict status}: the paused restack, its stop, files, questions and answers. */
    @Command(name = "status", description = "Show the restack paused at a conflict: the stop, the files, the questions and "
            + "the answers.")
    public static class Status extends EngineCommand {

        @Override
        protected int run() {
            String f = resolveFeature();
            Optional<FeatureState.Conflict> c = new ConflictPath(engine()).status(f);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("conflict", c.orElse(null));
                printJson(o);
                return 0;
            }
            if (c.isEmpty()) {
                println("No restack of " + f + " is paused at a conflict.");
                return 0;
            }
            FeatureState.Conflict x = c.get();
            println("Paused: " + x.branch + " (" + x.phase + ") onto " + x.ontoName + ", by " + x.op + ", since "
                    + x.startedAt + ".");
            if (FeatureState.Conflict.CHECKING.equals(x.status)) {
                println("The rebase is complete. The precheck comes next" + (x.fixWork == null ? "" : ", and the fix "
                        + x.fixWork) + ".");
            } else {
                println("Stopped at commit " + (x.stop == null ? "?" : x.stop.substring(0, Math.min(10, x.stop.length())))
                        + ", in conflict: " + String.join(", ", x.files) + ". Resolver runs here: " + x.runs + ".");
            }
            for (FeatureState.ConflictQuestion q : x.questions) {
                println(q.id + ": " + q.question + " | " + (q.answer == null ? "not answered yet" : "answer: " + q.answer));
            }
            println(Restack.CONTINUE_TEXT + " To give up: aisdlc conflict undo.");
            return 0;
        }
    }

    /** {@code conflict undo} (human-only): abort the paused rebase, or put the branch back on its saved tip. */
    @Command(name = "undo", description = "Human-only. Give up the paused restack: abort the rebase, or put the branch back "
            + "where it was. Phases moved earlier keep their new base.")
    public static class Undo extends EngineCommand {

        @Override
        protected int run() {
            String f = resolveFeature();
            Restack.Undone u = new HumanActions(engine()).conflictUndo(f);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("undone", u);
                printJson(o);
                return 0;
            }
            println(u.text());
            return 0;
        }
    }
}
