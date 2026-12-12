package aisdlc.engine.cli;

import aisdlc.core.StateStore;
import aisdlc.engine.Engine;
import aisdlc.engine.StaleSync;
import picocli.CommandLine.Command;

/**
 * {@code aisdlc ingest}: the ingest of the ingest module, followed by the engine's marking of findings and questions that
 * point to a changed or removed chunk as stale (the ingest does not know about questions).
 */
@Command(name = "ingest", description = "Turn a Word design (.docx) into docs/aisdlc/<feature>/design/ (stage 1). "
        + "After a re-ingest, findings and questions that point to a changed or removed chunk are marked stale.")
public class IngestCommand extends aisdlc.ingest.cli.IngestCommand {

    @Override
    protected int run() {
        int code = super.run();
        if (code != 0) {
            return code;
        }
        Engine engine = engine();
        StateStore store = engine.store();
        for (String f : store.list()) {
            StaleSync.Result r = new StaleSync(engine).sync(f);
            if (r.ran() && (!r.questions().isEmpty() || !r.findings().isEmpty()) && !json) {
                println("  marked stale: " + r.questions().size() + " question(s) " + r.questions() + ", " + r.findings().size()
                        + " finding(s) " + r.findings() + " (they point to a changed or removed chunk)");
            }
        }
        return 0;
    }

    private Engine engine() {
        return Engine.forRepo(repoRoot());
    }
}
