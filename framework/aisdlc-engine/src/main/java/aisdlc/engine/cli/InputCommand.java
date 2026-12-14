package aisdlc.engine.cli;

import aisdlc.core.Config;
import aisdlc.core.ProcessRunner;
import aisdlc.docs.DocsWeb;
import aisdlc.engine.GatherInputs;
import aisdlc.ingest.InputModel;
import aisdlc.ingest.InputService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** {@code aisdlc input add|remove|list|done} (slice 2, DD-26): the inputs of stage 1, "Gather inputs". */
@Command(mixinStandardHelpOptions = true, name = "input", description = "Add documents, folders or allow-listed URLs as "
        + "inputs, remove one, list them, or say the inputs are complete (stage 1). The developer's commands; agents may "
        + "only list.", subcommands = {InputCommand.Add.class, InputCommand.Remove.class, InputCommand.ListInputs.class,
            InputCommand.Done.class})
public class InputCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "input needs a subcommand: add, remove, list or done");
    }

    /** {@code input add <file|folder|url>... [--kind] [--name]}. */
    @Command(name = "add", description = "Add .docx, .md, .txt, .html, .xlsx or .pptx files, the top-level files of a "
            + "folder, or a URL on the documentation allow list. Each becomes a source of its own. A path in quotes is "
            + "accepted.")
    public static class Add extends EngineCommand {

        @Parameters(arity = "1..*", paramLabel = "<file|folder|url>", description = "What to add.")
        List<String> items = new ArrayList<>();

        @Option(names = "--kind", paramLabel = "<kind>", description = "functional, technical or both (the default): "
                + "which griller run reads it.")
        String kind;

        @Option(names = "--name", paramLabel = "<name>", description = "The source's name, for a single file.")
        String name;

        @Override
        protected int run() {
            String f = resolveFeature();
            GatherInputs gi = new GatherInputs(engine());
            List<String> paths = new ArrayList<>();
            List<InputService.Added> added = new ArrayList<>();
            for (String item : items) {
                if (GatherInputs.isUrl(item)) {
                    Config config = engine().config();
                    added.add(gi.addUrl(f, item.strip(), kind, name, DocsWeb.forConfig(repoRoot(), config,
                            ProcessRunner.system())));
                } else {
                    paths.add(item);
                }
            }
            List<InputService.Skipped> skipped = new ArrayList<>();
            if (!paths.isEmpty()) {
                InputService.AddResult r = gi.addFiles(f, paths, kind, name, Path.of("").toAbsolutePath());
                added.addAll(r.added());
                skipped.addAll(r.skipped());
            }
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("added", new InputService.AddResult(added, skipped).toMap().get("added"));
                o.put("skipped", new InputService.AddResult(added, skipped).toMap().get("skipped"));
                printJson(o);
                return 0;
            }
            println(added.isEmpty() ? "Added nothing." : "Added:");
            for (InputService.Added a : added) {
                println("  " + a.name() + " (" + a.format() + ", " + a.kind() + ", " + a.chunks() + " chunk(s)"
                        + (a.reAdded() ? ", added again" : "") + "): " + a.origin());
                if (!a.changedChunks().isEmpty() || !a.removedChunks().isEmpty()) {
                    println("    changed or removed chunks: " + String.join(", ", concat(a.changedChunks(), a.removedChunks()))
                            + " (their questions are now stale)");
                }
                if (a.imagesNeedingDescription() > 0) {
                    println("    " + a.imagesNeedingDescription() + " picture(s) need a description from a person");
                }
            }
            if (!skipped.isEmpty()) {
                println("Skipped:");
                for (InputService.Skipped s : skipped) {
                    println("  " + s.path() + ": " + s.reason());
                }
            }
            return 0;
        }

        private static List<String> concat(List<String> a, List<String> b) {
            List<String> out = new ArrayList<>(a);
            out.addAll(b);
            return out;
        }
    }

    /** {@code input remove <name>}. */
    @Command(name = "remove", description = "Remove a source added by mistake. Questions that cite its chunks become stale.")
    public static class Remove extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<name>", description = "The source's name (see aisdlc input list).")
        String name;

        @Override
        protected int run() {
            String f = resolveFeature();
            InputService.Removed r = new GatherInputs(engine()).remove(f, name);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("removed", r.name());
                o.put("chunks", r.qualifiedChunkIds());
                printJson(o);
            } else {
                println("Removed source " + r.name() + " (" + r.qualifiedChunkIds().size() + " chunk(s)).");
            }
            return 0;
        }
    }

    /** {@code input list}: read only; agents may run it. */
    @Command(name = "list", description = "List the feature's inputs: the design, each extra source, each note.")
    public static class ListInputs extends EngineCommand {

        @Override
        protected int run() {
            String f = resolveFeature();
            GatherInputs gi = new GatherInputs(engine());
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                List<Map<String, Object>> sources = new ArrayList<>();
                for (InputModel.Source s : gi.list(f)) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", s.name());
                    m.put("kind", s.kind());
                    m.put("format", s.format());
                    m.put("origin", s.origin() == null ? null : s.origin().url != null ? s.origin().url : s.origin().path);
                    m.put("chunks", s.chunks().stream().map(InputModel.Chunk::id).toList());
                    m.put("changed", s.changed());
                    sources.add(m);
                }
                o.put("sources", sources);
                o.put("summary", gi.summary(f));
                printJson(o);
                return 0;
            }
            List<String> lines = gi.summary(f);
            println(lines.isEmpty() ? "No input yet." : "Inputs of " + f + ":");
            lines.forEach(l -> println("  " + l));
            return 0;
        }
    }

    /** {@code input done}: ends stage 1 (T-28). */
    @Command(name = "done", description = "Say the inputs are complete. Stage 1 ends at the next aisdlc step. Refused when "
            + "the feature has no input at all.")
    public static class Done extends EngineCommand {

        @Override
        protected int run() {
            String f = resolveFeature();
            String msg = new GatherInputs(engine()).done(f);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("message", msg);
                printJson(o);
            } else {
                println(msg);
            }
            return 0;
        }
    }
}
