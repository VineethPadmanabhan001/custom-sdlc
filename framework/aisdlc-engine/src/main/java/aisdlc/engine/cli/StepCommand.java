package aisdlc.engine.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.engine.Answer;
import aisdlc.engine.Engine;
import aisdlc.engine.StepEngine;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code aisdlc step}: the single next step of the stage, as one JSON answer (DD-19). */
@Command(name = "step", description = "Print the next step as one JSON answer (agent, ask, human, stop or done). "
        + "Report a finished step with --after <id> --token <t>; a choice with --choice <value> [--text-file <f>]. "
        + "A human ends a stuck run with --abandon [--adopt].")
public class StepCommand extends EngineCommand {

    @Option(names = "--front-end", paramLabel = "<cli|ui>", defaultValue = "cli", description = "Who carries out the answer (default: cli).")
    String frontEnd;

    @Option(names = "--batch", description = "Stage 4: write the questions of round 1 and ask nothing.")
    boolean batch;

    @Option(names = "--after", paramLabel = "<id>", description = "Report that step <id> is finished; then print the next answer.")
    String after;

    @Option(names = "--token", paramLabel = "<t>", description = "The one-time token of the step named by --after.")
    String token;

    @Option(names = "--choice", paramLabel = "<value>", description = "With --after, for an ask with choices: the value the developer picked.")
    String choice;

    @Option(names = "--text-file", paramLabel = "<file>", description = "With --choice: a file inside the feature folder "
            + "holding the developer's text (a reason). The jar reads it and deletes it.")
    Path textFile;

    @Option(names = "--abandon", description = "Human-only: end the open run at once.")
    boolean abandon;

    @Option(names = "--adopt", description = "With --abandon: keep the agent's work and check it as if it had been reported.")
    boolean adopt;

    @Override
    protected int run() {
        if (abandon && after != null) {
            throw AisdlcException.usage("--abandon and --after cannot be used together");
        }
        if (adopt && !abandon) {
            throw AisdlcException.usage("--adopt goes with --abandon");
        }
        if (token != null && after == null) {
            throw AisdlcException.usage("--token goes with --after <id>");
        }
        if ((choice != null || textFile != null) && after == null) {
            throw AisdlcException.usage("--choice and --text-file go with --after <id> --token <t>");
        }
        if (textFile != null && choice == null) {
            throw AisdlcException.usage("--text-file goes with --choice <value>");
        }
        Engine engine = engine();
        String f = resolveFeature();
        StepEngine steps = new StepEngine(engine);
        if (abandon) {
            String msg = steps.abandon(f, adopt);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("abandoned", true);
                o.put("adopted", adopt);
                o.put("message", msg);
                printJson(o);
            } else {
                println(msg);
            }
            return 0;
        }
        Answer a;
        if (after == null) {
            a = steps.step(f, frontEnd, batch);
        } else if (choice != null) {
            a = steps.after(f, after, token, frontEndGiven(), batch, choice, textFile);
        } else {
            a = steps.after(f, after, token, frontEndGiven(), batch);
        }
        println(Json.pretty(a));
        return 0;
    }

    /** With --after, the front end defaults to the one the step was issued to. */
    private String frontEndGiven() {
        return spec.commandLine().getParseResult().hasMatchedOption("--front-end") ? frontEnd : null;
    }
}
