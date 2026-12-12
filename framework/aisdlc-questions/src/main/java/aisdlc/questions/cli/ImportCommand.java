package aisdlc.questions.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.TextFiles;
import aisdlc.questions.QuestionService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/** {@code aisdlc questions import <file>}: human-only; records returned answers with source "import". */
@Command(name = "import", description = "Record the answers in a returned questions file (human-only).")
public class ImportCommand extends QuestionsBase {

    @Parameters(index = "0", paramLabel = "<file>", description = "The returned Markdown file.")
    Path file;

    @Override
    protected int run() {
        Path path = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) {
            throw AisdlcException.usage("no such file: " + file);
        }
        QuestionService.Imported r = service().importAnswers(TextFiles.read(path));
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("imported", r.imported());
            o.put("unchanged", r.unchanged());
            o.put("pending", r.pending());
            o.put("skipped", r.skipped());
            printJson(o);
            return 0;
        }
        println("Imported " + r.imported().size() + " answer(s)" + (r.imported().isEmpty() ? "" : ": " + String.join(", ", r.imported())));
        if (!r.unchanged().isEmpty()) {
            println("Already recorded: " + String.join(", ", r.unchanged()));
        }
        if (!r.pending().isEmpty()) {
            println("Still unanswered: " + String.join(", ", r.pending()));
        }
        for (String s : r.skipped()) {
            println("Skipped " + s);
        }
        return 0;
    }
}
