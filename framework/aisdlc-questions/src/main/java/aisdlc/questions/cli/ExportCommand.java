package aisdlc.questions.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.TextFiles;
import aisdlc.questions.QuestionService;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code aisdlc questions export --format md [--to <file>]}: the open BA and API-designer questions. */
@Command(name = "export", description = "Write the open BA and API-designer questions to a file to send out.")
public class ExportCommand extends QuestionsBase {

    @Option(names = "--format", required = true, description = "md (the only format).")
    String format;

    @Option(names = "--to", description = "File to write (default: print to the screen).")
    Path to;

    @Override
    protected int run() {
        if (!"md".equalsIgnoreCase(format)) {
            throw AisdlcException.usage("--format must be md");
        }
        QuestionService.Exported e = new QuestionService(repoRoot(), FeatureResolver.resolve(repoRoot(), feature)).export();
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("ids", e.ids());
        if (e.ids().isEmpty()) {
            if (json) {
                printJson(o);
            } else {
                println("No open BA or API-designer questions to export.");
            }
            return 0;
        }
        if (to != null) {
            Path file = to.toAbsolutePath().normalize();
            TextFiles.write(file, e.markdown());
            o.put("file", file.toString());
            if (json) {
                printJson(o);
            } else {
                println("Wrote " + e.ids().size() + " question(s) to " + file + ": " + String.join(", ", e.ids()));
            }
        } else if (json) {
            o.put("markdown", e.markdown());
            printJson(o);
        } else {
            out().print(e.markdown());
            out().flush();
        }
        return 0;
    }
}
