package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Paths;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The record of the permission requests (UI redesign, step 5): one entry a request, as it stands; damaged lines skipped. */
class ApprovalLogTest {

    private static final String F = "order-status";

    @TempDir
    Path tmp;

    private static ApprovalLog.Line line(String id, String at, String decision, String note) {
        return new ApprovalLog.Line(at, "T0", id, 8, "S-1", "P1-T2", "aisdlc:builder", "shell", "aisdlc test", "Run the tests",
                decision, note);
    }

    @Test
    void aRequestIsReadOnceWithItsLastDecisionInTheOrderTheyWereAsked() {
        ApprovalLog log = new ApprovalLog(new Paths(tmp));
        assertThat(log.read(F)).isEmpty();
        log.record(F, line("r1", "T0", "WAITING", null));
        log.record(F, line("r2", "T1", "REFUSED_BY_GUARD", "no"));
        log.record(F, line("r1", "T2", "DENIED", "not now\nplease"));
        List<ApprovalLog.Line> read = log.read(F);
        assertThat(read).extracting(ApprovalLog.Line::id).containsExactly("r1", "r2");
        assertThat(read.get(0)).isEqualTo(line("r1", "T2", "DENIED", "not now\nplease"));
        assertThat(read.get(0).byDeveloper()).isTrue();
        assertThat(read.get(1).byDeveloper()).isFalse();
    }

    @Test
    void aDamagedLineIsSkipped() throws Exception {
        ApprovalLog log = new ApprovalLog(new Paths(tmp));
        log.record(F, line("r1", "T0", "ALLOWED_ONCE", null));
        Files.writeString(log.file(F), "{ cut off\n[1]\n{\"id\": 3}\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        log.record(F, line("r2", "T1", "ALLOWED_ONCE", null));
        assertThat(log.read(F)).extracting(ApprovalLog.Line::id).containsExactly("r1", "r2");
    }
}
