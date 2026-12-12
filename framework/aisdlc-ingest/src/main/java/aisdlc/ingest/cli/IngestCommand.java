package aisdlc.ingest.cli;

import aisdlc.ingest.FeatureResolver;
import aisdlc.ingest.IngestService;
import aisdlc.ingest.Manifest;
import java.nio.file.Path;
import java.util.List;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code aisdlc ingest <docx> [--feature <f>]}: stage 1. */
@Command(name = "ingest", description = "Turn a Word design (.docx) into docs/aisdlc/<feature>/design/ (stage 1).")
public class IngestCommand extends CommandBase {

    @Parameters(index = "0", paramLabel = "<docx>", description = "The Word design, saved as .docx.")
    Path docx;

    @Option(names = "--feature", paramLabel = "<feature>", description = "The feature (default: the only feature in .aisdlc/local).")
    String feature;

    @Override
    protected int run() {
        Path root = repoRoot();
        String name = FeatureResolver.resolve(root, feature);
        Path file = docx.toAbsolutePath().normalize();
        IngestService.Result r = new IngestService(root).ingest(file, name);
        if (json) {
            printJson(r.toMap());
            return 0;
        }
        println("Ingested " + r.source() + " for feature " + name + " into " + r.designDir() + "/");
        println("  chunks: " + r.chunks().size() + " (" + r.count(Manifest.NEW) + " new, " + r.count(Manifest.CHANGED)
                + " changed, " + r.count(Manifest.UNCHANGED) + " unchanged), removed: " + r.removedChunks().size());
        println("  tables: " + r.tables() + ", images: " + r.images().size());
        for (Manifest.ChunkEntry c : r.chunks()) {
            if (!Manifest.UNCHANGED.equals(c.status) || r.count(Manifest.NEW) == r.chunks().size()) {
                println("  " + c.status + ": " + c.id);
            }
        }
        List<String> removed = r.removedChunks();
        for (String id : removed) {
            println("  removed: " + id);
        }
        for (Manifest.ImageEntry i : r.images()) {
            println("  image needs a description: " + i.file + " (in " + i.chunk + ")");
        }
        if (!r.stateRecorded()) {
            println("  note: no state for feature " + name + " yet, so the ingest was not recorded (aisdlc start " + name + ")");
        }
        return 0;
    }
}
