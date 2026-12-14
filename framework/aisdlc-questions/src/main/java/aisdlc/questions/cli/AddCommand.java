package aisdlc.questions.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code aisdlc questions add}: with flags, or {@code --from <file.json>} (an array, inside the feature folder). */
@Command(name = "add", description = "Record one question, or several from a JSON file in the feature folder.")
public class AddCommand extends QuestionsBase {

    private static final Set<String> FIELDS = Set.of("question", "why", "recommended", "answerer", "blocking", "stakes",
            "chunks", "findings", "refs", "notes", "track");

    @Option(names = "--question", description = "The question, in plain words.")
    String question;

    @Option(names = "--why", description = "What goes wrong if it stays unanswered.")
    String why;

    @Option(names = "--recommended", description = "The answer to build on if nobody replies.")
    String recommended;

    @Option(names = "--answerer", description = "developer, ba, api-designer or tech-lead.")
    String answerer;

    @Option(names = "--blocking", description = "true or false.")
    String blocking;

    @Option(names = "--stakes", description = "high, medium or low.")
    String stakes;

    @Option(names = "--chunk", description = "A design chunk ID the question is about (repeat for more).")
    List<String> chunks = new ArrayList<>();

    @Option(names = "--finding", description = "A finding ID the question covers (repeat for more).")
    List<String> findings = new ArrayList<>();

    @Option(names = "--note", description = "A developer note ID (DN-001) the question is about (repeat for more).")
    List<String> notes = new ArrayList<>();

    @Option(names = "--track", description = "functional (the default) or technical. In a griller run the jar sets the "
            + "run's own track.")
    String track;

    @Option(names = "--from", description = "A JSON array of questions, in a file inside the feature folder. It is "
            + "deleted once the questions are recorded.")
    Path from;

    /** The --from file as read, deleted once its questions are recorded. */
    private Path fromFile;

    @Override
    protected int run() {
        Path root = repoRoot();
        String name = FeatureResolver.resolve(root, feature);
        List<NewQuestion> items;
        if (from != null) {
            if (question != null || why != null || recommended != null || answerer != null || blocking != null
                    || stakes != null || !chunks.isEmpty() || !findings.isEmpty() || !notes.isEmpty() || track != null) {
                throw AisdlcException.usage("use either --from or the question flags, not both");
            }
            items = readFile(root, name);
        } else {
            items = List.of(new NewQuestion(question, why, recommended, answerer, parseBool(blocking, "--blocking"),
                    stakes, chunks, findings, notes, track));
        }
        List<Question> added = new QuestionService(root, name).add(items);
        if (fromFile != null) {
            // the file has done its job; left behind, it would go into the documents commit (review, FP2)
            try {
                Files.deleteIfExists(fromFile);
            } catch (IOException e) {
                println("Could not delete " + from + ": " + e.getMessage() + ". Delete it before the documents are committed.");
            }
        }
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", name);
            o.put("round", added.get(0).round);
            o.put("added", added.stream().map(q -> q.id).toList());
            printJson(o);
        } else {
            for (Question q : added) {
                println("Added " + q.id + " (round " + q.round + ", " + (q.track == null ? "" : q.track + ", ") + q.answerer + ", "
                        + (q.blocking ? "blocking" : "not blocking") + ", stakes " + q.stakes + ")");
            }
        }
        return 0;
    }

    private static boolean parseBool(String value, String flag) {
        if (value == null) {
            throw AisdlcException.usage(flag + " is required (true or false)");
        }
        if (value.equalsIgnoreCase("true")) {
            return true;
        }
        if (value.equalsIgnoreCase("false")) {
            return false;
        }
        throw AisdlcException.usage(flag + " must be true or false, not '" + value + "'");
    }

    private List<NewQuestion> readFile(Path root, String name) {
        Paths paths = new Paths(root);
        Path file = from.isAbsolute() ? from : (Files.exists(from.toAbsolutePath()) ? from.toAbsolutePath() : root.resolve(from));
        Path real;
        Path dir;
        try {
            if (!Files.isRegularFile(file)) {
                throw AisdlcException.usage("no such file: " + from);
            }
            real = file.toRealPath();
            Path featureDir = paths.featureDir(Feature.require(name));
            dir = Files.isDirectory(featureDir) ? featureDir.toRealPath() : featureDir.toAbsolutePath().normalize();
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + from + ": " + e.getMessage());
        }
        if (!real.startsWith(dir)) {
            throw AisdlcException.usage("--from file must be inside the feature folder (" + paths.rel(dir) + ")");
        }
        fromFile = real;
        JsonNode root0 = Json.parse(TextFiles.read(real));
        JsonNode array = root0.isObject() ? Json.mapper().createArrayNode().add(root0) : root0;
        if (!array.isArray() || array.isEmpty()) {
            throw AisdlcException.usage(from + " must hold a JSON array with at least one question");
        }
        List<NewQuestion> out = new ArrayList<>();
        int i = 0;
        for (JsonNode n : array) {
            i++;
            out.add(fromNode(n, "item " + i));
        }
        return out;
    }

    private static NewQuestion fromNode(JsonNode n, String label) {
        if (!n.isObject()) {
            throw AisdlcException.usage(label + ": must be an object");
        }
        n.fieldNames().forEachRemaining(f -> {
            if (!FIELDS.contains(f)) {
                throw AisdlcException.usage(label + ": field '" + f + "' is not allowed (allowed: "
                        + String.join(", ", new java.util.TreeSet<>(FIELDS)) + ")");
            }
        });
        List<String> chunks = new ArrayList<>(strings(n.get("chunks"), label + ": chunks"));
        List<String> findings = new ArrayList<>(strings(n.get("findings"), label + ": findings"));
        List<String> notes = new ArrayList<>(strings(n.get("notes"), label + ": notes"));
        JsonNode refs = n.get("refs");
        if (refs != null && refs.isObject()) {
            chunks.addAll(strings(refs.get("chunks"), label + ": refs.chunks"));
            findings.addAll(strings(refs.get("findings"), label + ": refs.findings"));
            notes.addAll(strings(refs.get("notes"), label + ": refs.notes"));
        }
        JsonNode b = n.get("blocking");
        boolean blocking;
        if (b == null || b.isNull()) {
            throw AisdlcException.usage(label + ": blocking is required (true or false)");
        } else if (b.isBoolean()) {
            blocking = b.asBoolean();
        } else {
            blocking = parseBool(b.asText(), label + ": blocking");
        }
        return new NewQuestion(text(n, "question"), text(n, "why"), text(n, "recommended"), text(n, "answerer"),
                blocking, text(n, "stakes"), chunks, findings, notes, text(n, "track"));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static List<String> strings(JsonNode n, String label) {
        List<String> out = new ArrayList<>();
        if (n == null || n.isNull()) {
            return out;
        }
        if (!n.isArray()) {
            throw AisdlcException.usage(label + " must be an array of strings");
        }
        for (JsonNode e : n) {
            out.add(e.asText());
        }
        return out;
    }
}
