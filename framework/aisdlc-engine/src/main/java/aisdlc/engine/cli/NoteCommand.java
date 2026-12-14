package aisdlc.engine.cli;

import aisdlc.engine.GatherInputs;
import aisdlc.questions.Notes;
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

/** {@code aisdlc note add|withdraw|list} (slice 2, DD-26): the developer's own direction, written only by the jar. */
@Command(mixinStandardHelpOptions = true, name = "note", description = "Add a developer note (the developer's own direction, "
        + "DN-001...), withdraw one, or list them. The developer's commands; agents may only list.",
        subcommands = {NoteCommand.Add.class, NoteCommand.Withdraw.class, NoteCommand.ListNotes.class})
public class NoteCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "note needs a subcommand: add, withdraw or list");
    }

    /** {@code note add --from <file>}: the text through a file, so no shell changes it (D-061). */
    @Command(name = "add", description = "Add a note. The text comes from a file inside the feature folder, which is "
            + "deleted once the note is recorded, so no shell changes the words.")
    public static class Add extends EngineCommand {

        @Option(names = "--from", required = true, paramLabel = "<file>", description = "A text file inside the feature folder.")
        Path from;

        @Override
        protected int run() {
            String f = resolveFeature();
            Notes.Note n = new GatherInputs(engine()).noteFromFile(f, from, Notes.CHAT);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("note", n.id());
                printJson(o);
            } else {
                println("Added " + n.id() + ": " + n.firstLine(80));
            }
            return 0;
        }
    }

    /** {@code note withdraw <DN-id> --reason <text>}. */
    @Command(name = "withdraw", description = "Withdraw a note. It stays in the record, marked withdrawn; questions that "
            + "cite it become stale. Add a new note to replace it.")
    public static class Withdraw extends EngineCommand {

        @Parameters(index = "0", paramLabel = "<DN-id>", description = "The note.")
        String id;

        @Option(names = "--reason", required = true, paramLabel = "<text>", description = "Why; recorded.")
        String reason;

        @Override
        protected int run() {
            String f = resolveFeature();
            Notes.Note n = new GatherInputs(engine()).noteWithdraw(f, id, reason);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("withdrawn", n.id());
                printJson(o);
            } else {
                println("Withdrew " + n.id() + ".");
            }
            return 0;
        }
    }

    /** {@code note list}: read only; agents may run it. */
    @Command(name = "list", description = "List the notes and their status.")
    public static class ListNotes extends EngineCommand {

        @Override
        protected int run() {
            String f = resolveFeature();
            List<Notes.Note> all = new GatherInputs(engine()).notes(f).all();
            if (json) {
                List<Map<String, Object>> out = new ArrayList<>();
                for (Notes.Note n : all) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", n.id());
                    m.put("status", n.active() ? Notes.ACTIVE : Notes.WITHDRAWN);
                    m.put("addedAt", n.addedAt());
                    m.put("source", n.source());
                    m.put("text", n.text());
                    if (!n.active()) {
                        m.put("withdrawnAt", n.withdrawnAt());
                        m.put("reason", n.reason());
                    }
                    out.add(m);
                }
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("notes", out);
                printJson(o);
                return 0;
            }
            if (all.isEmpty()) {
                println("No notes.");
            }
            for (Notes.Note n : all) {
                println(n.id() + " (" + (n.active() ? "active" : "withdrawn: " + n.reason()) + "): " + n.firstLine(100));
            }
            return 0;
        }
    }
}
