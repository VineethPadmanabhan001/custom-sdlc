package aisdlc.questions.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code aisdlc questions answer <id> --text <t> | --text-file <f> | --accept-recommended}. The source is always
 * "developer, in chat".
 *
 * <p>{@code --text-file} is the form the driver uses: a shell may change text on a command line ({@code $} in
 * PowerShell, {@code %} in a {@code .cmd} shim), and the developer's words must be recorded exactly as given. The
 * file must be inside the feature folder; it is deleted once the answer is recorded.
 */
@Command(name = "answer", description = "Record the developer's answer, in the developer's own words.")
public class AnswerCommand extends QuestionsBase {

    @Parameters(index = "0", paramLabel = "<id>", description = "Question ID, such as GQ-003.")
    String id;

    @Option(names = "--text", description = "The answer, as the developer gave it.")
    String text;

    @Option(names = "--text-file", paramLabel = "<file>",
            description = "A UTF-8 file inside the feature folder holding the answer, exactly as the developer gave it. "
                    + "Deleted once recorded.")
    Path textFile;

    @Option(names = "--accept-recommended", description = "Take the recommended answer as an assumption.")
    boolean acceptRecommended;

    @Option(names = "--vs-assumption", description = "For a late answer: as-assumed or different.")
    String vsAssumption;

    @Override
    protected int run() {
        int given = (text != null ? 1 : 0) + (textFile != null ? 1 : 0) + (acceptRecommended ? 1 : 0);
        if (given != 1) {
            throw AisdlcException.usage("give exactly one of --text <answer>, --text-file <file> or --accept-recommended");
        }
        if (acceptRecommended && vsAssumption != null) {
            throw AisdlcException.usage("--vs-assumption goes with --text or --text-file");
        }
        Path root = repoRoot();
        String name = FeatureResolver.resolve(root, feature);
        QuestionService svc = new QuestionService(root, name);
        Path file = textFile != null ? fileInFeatureFolder(root, name, textFile) : null;
        String words = file != null ? readAnswer(file) : text;
        Question q = acceptRecommended ? svc.acceptRecommended(id) : svc.answer(id, words, vsAssumption);
        if (file != null) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // the answer is recorded; a file left behind is harmless
            }
        }
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", q.id);
            o.put("status", q.status);
            o.put("answer", q.answer);
            printJson(o);
        } else if (acceptRecommended) {
            println("Recorded the recommended answer for " + q.id + " as an assumption");
        } else {
            println("Recorded the answer for " + q.id);
        }
        return 0;
    }

    private static Path fileInFeatureFolder(Path root, String name, Path given) {
        Path file = given.isAbsolute() ? given : root.resolve(given);
        Path real;
        Path dir;
        try {
            if (!Files.isRegularFile(file)) {
                throw AisdlcException.usage("no such file: " + given);
            }
            real = file.toRealPath();
            Path featureDir = new Paths(root).featureDir(Feature.require(name));
            dir = Files.isDirectory(featureDir) ? featureDir.toRealPath() : featureDir.toAbsolutePath().normalize();
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + given + ": " + e.getMessage());
        }
        if (!real.startsWith(dir)) {
            throw AisdlcException.usage("--text-file must be inside the feature folder (" + new Paths(root).rel(dir) + ")");
        }
        // the file is deleted once read: only an answer file the driver wrote, never a document of the feature
        if (!dir.equals(real.getParent()) || !real.getFileName().toString().matches("answer-[^/\\\\]+\\.txt")) {
            throw AisdlcException.usage("--text-file must be an answer-<id>.txt file directly in the feature folder ("
                    + new Paths(root).rel(dir) + "), not " + given);
        }
        return real;
    }

    /** The file's text without a byte-order mark and without the line breaks after the last word. */
    static String readAnswer(Path file) {
        String s = TextFiles.read(file);
        if (s.startsWith("﻿")) {
            s = s.substring(1);
        }
        s = s.replaceAll("[\\r\\n]+$", "");
        if (s.isBlank()) {
            throw AisdlcException.usage("the answer file is empty: " + file.getFileName());
        }
        return s;
    }
}
