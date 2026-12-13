package aisdlc.probe.checks;

import aisdlc.core.AisdlcException;
import aisdlc.core.Git;
import aisdlc.ingest.DocxReader;
import aisdlc.ingest.IngestService;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Check 10: does ingest read a real design export? Runs the jar's own {@code ingest} on the file given with
 * {@code --docx} into a temp repo inside the run folder (the file is only read), and reports the counts. Without
 * {@code --docx} the check is skipped: the sample was read on the laptop, the real export (Q-024) only exists here.
 * The file's name and content are never copied into the result.
 */
final class IngestProbe extends BaseProbe {

    IngestProbe() {
        super("10", "Ingest reads a real design export (.docx)", Mode.AUTO);
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        Path docx = ctx.options().docx();
        if (docx == null) {
            return Outcome.skipped("not run: give a real export with --docx <file> (the sample .docx was read on the laptop; a real"
                    + " Confluence export is what this check is for, Q-024)");
        }
        if (!Files.isRegularFile(docx)) {
            return Outcome.fail("the file given with --docx is not there");
        }
        String kind;
        try {
            kind = DocxReader.sniff(docx);
        } catch (RuntimeException e) {
            kind = "unknown";
        }
        Path repo = ctx.scratch("ingest-repo");
        try {
            Git.init(repo);
            IngestService.Result r = new IngestService(repo, ctx.env().clock()).ingest(docx, "probe-ingest");
            return Outcome.pass("the file reads as " + kind + ": " + r.chunks().size() + " chunks, " + r.tables() + " tables, "
                    + r.images().size() + " images, " + r.images().stream().filter(i -> i.needsDescription).count()
                    + " of them need a description");
        } catch (AisdlcException e) {
            return Outcome.fail("the file (" + kind + ") could not be ingested: " + hide(e.getMessage(), docx)
                    + ". Fallback of design check 10: add the Word re-save path (--via-word).");
        }
    }

    /** The message without the file's name or path (a design export is often named after its project). */
    private static String hide(String message, Path docx) {
        String m = message == null ? "" : message;
        m = m.replace(docx.toString(), "<file>");
        Path name = docx.getFileName();
        return name == null ? m : m.replace(name.toString(), "<file>");
    }
}
