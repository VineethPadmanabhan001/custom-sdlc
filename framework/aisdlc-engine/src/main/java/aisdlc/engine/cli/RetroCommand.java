package aisdlc.engine.cli;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.engine.Answer;
import aisdlc.engine.Engine;
import aisdlc.engine.RetroEvidence;
import aisdlc.engine.RetroService;
import aisdlc.engine.StepEngine;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code aisdlc retro} (slice 2, DD-32, T-16; spec 10): the retro at any time after stage 12 (in mode understand once
 * stage 5 is done). It prints one JSON answer in the form of {@code aisdlc step}'s, so {@code /aisdlc:retro} carries it
 * out with the driver loop: an {@code agent} answer for {@code aisdlc:retro} only when the evidence holds a signal the
 * last retro run did not see, reported with {@code aisdlc step --after <id> --token <t>}; otherwise {@code done},
 * "nothing new to review", with the evidence summary. {@code --evidence} only shows the evidence, at any stage.
 *
 * <p>{@code aisdlc retro suggest --from <file>} records the retro agent's suggestions (the retro role's command).
 */
@Command(name = "retro", description = "The retro (stage 12): gather the evidence of how the knowledge served the feature and, "
        + "only on a new signal, hand out the retro agent's run as one JSON answer (report it with aisdlc step --after). "
        + "--evidence shows the evidence only. 'retro suggest --from <file>' records the agent's suggestions.",
        subcommands = {RetroCommand.Suggest.class})
public class RetroCommand extends EngineCommand {

    @Option(names = "--front-end", paramLabel = "<cli|ui>", defaultValue = "cli", description = "Who carries out the "
            + "answer (default: cli).")
    String frontEnd;

    @Option(names = "--evidence", description = "Show the evidence (signals, each new or seen, and context) and change "
            + "nothing.")
    boolean evidence;

    @Override
    protected int run() {
        Engine engine = engine();
        String f = resolveFeature();
        if (evidence) {
            showEvidence(engine, f);
            return 0;
        }
        Answer a = new StepEngine(engine).retro(f, frontEnd);
        println(Json.pretty(a));
        return 0;
    }

    private void showEvidence(Engine engine, String f) {
        FeatureState s = engine.store().read(f);
        RetroService service = new RetroService(engine);
        RetroEvidence.Gathered g = service.evidence().gather(f);
        List<String> seen = s.retro == null ? List.of() : s.retro.seen;
        int fresh = g.newSignals(seen).size();
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("stage", s.stage);
            o.put("complete", Engine.isComplete(s));
            o.put("reachable", RetroService.reachable(s));
            o.put("newSignals", fresh);
            o.putAll(g.toMap(seen));
            o.put("runs", s.retro == null ? 0 : s.retro.runs.size());
            o.put("report", s.retro == null ? null : s.retro.report);
            printJson(o);
            return;
        }
        println("Retro evidence for " + f + ": " + g.summary(seen) + ".");
        java.util.Set<String> was = new java.util.LinkedHashSet<>(seen);
        for (RetroEvidence.Item i : g.signals()) {
            println("  signal " + i.key() + (was.contains(i.key()) ? " (seen)" : " (new)") + ": " + i.text());
        }
        for (RetroEvidence.Item i : g.context()) {
            println("  context " + i.key() + ": " + i.text());
        }
        if (!RetroService.reachable(s)) {
            println("The retro runs at stage 12, or once a feature in mode understand is complete.");
        } else {
            println(fresh > 0 ? "A retro run would start: `aisdlc retro` (or /aisdlc:retro)." : "Nothing new to review.");
        }
        if (s.retro != null && s.retro.report != null) {
            println("Suggestions: " + s.retro.report);
        }
    }

    /** {@code retro suggest --from <file>}: the retro agent's suggestions, validated, reported, and the file deleted. */
    @Command(name = "suggest", description = "Record the retro agent's suggestions from a JSON array in a file inside the "
            + "feature folder ([] for none). The jar validates them, adds each skill's source and owner, writes "
            + ".aisdlc/local/retro/<feature>.md and .json, and deletes the file. A wrong item refuses the whole file.")
    public static class Suggest extends EngineCommand {

        @Option(names = "--from", required = true, paramLabel = "<file>", description = "The suggestions file, such as "
                + "docs/aisdlc/<feature>/retro-suggestions.json.")
        Path from;

        @Override
        protected int run() {
            String f = resolveFeature();
            RetroService.Suggested r = new RetroService(engine()).suggest(f, from);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", r.feature());
                o.put("added", r.added());
                o.put("fromMemory", r.fromMemory());
                o.put("total", r.total());
                o.put("report", r.report());
                o.put("json", r.json());
                printJson(o);
            } else {
                println("Recorded " + r.added() + " suggestion" + (r.added() == 1 ? "" : "s") + (r.fromMemory() > 0
                        ? " (" + r.fromMemory() + " from model memory)" : "") + " for " + r.feature() + ". The report: "
                        + r.report() + " (" + r.total() + " in all).");
            }
            return 0;
        }
    }
}
