package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import aisdlc.probe.Fx;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import aisdlc.probe.Status;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Check 10: ingest of a real export, into a temp repo in the run folder. */
class IngestProbeTest {

    private static final Path SAMPLE = Path.of("..", "..", "docs", "sample-design", "order-status-api-design.docx").toAbsolutePath().normalize();

    @Test
    void withoutDocxTheCheckIsSkippedAndSaysWhy(@TempDir Path tmp) {
        Outcome o = new IngestProbe().run(new Fx(tmp).ctx());

        assertThat(o.status()).isEqualTo(Status.SKIPPED);
        assertThat(o.evidence()).contains("--docx <file>").contains("Q-024");
    }

    @Test
    void aRealDocxIsIngestedIntoTheRunFolder(@TempDir Path tmp) {
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(SAMPLE), "the sample design is not beside the framework");
        Fx fx = new Fx(tmp);
        ProbeContext ctx = fx.ctx(fx.options(false, SAMPLE));

        Outcome o = new IngestProbe().run(ctx);

        assertThat(o.status()).as(o.evidence()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("chunks").contains("7 tables");
        assertThat(ctx.runDir().resolve("ingest-repo/docs/aisdlc/probe-ingest")).isDirectory();
        // nothing is written beside the run folder
        assertThat(fx.work).isEmptyDirectory();
    }

    @Test
    void aFileThatIsNotAWordFileFailsAndItsNameIsNotInTheEvidence(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Path fake = tmp.resolve("secret-project-design.docx");
        TextFiles.write(fake, "<html><body>this is Word HTML, not a docx</body></html>");

        Outcome o = new IngestProbe().run(fx.ctx(fx.options(false, fake)));

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).doesNotContain("secret-project").contains("--via-word");
    }

    @Test
    void aMissingFileFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);

        Outcome o = new IngestProbe().run(fx.ctx(fx.options(false, tmp.resolve("nothing.docx"))));

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).doesNotContain("nothing.docx");
    }
}
