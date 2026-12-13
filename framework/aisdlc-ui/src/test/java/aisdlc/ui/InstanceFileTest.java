package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Section 3's instance.json, and when it names a live UI (8.5). */
class InstanceFileTest {

    @TempDir
    Path dir;

    @Test
    void writesReadsAndRemovesTheRecord() {
        InstanceFile f = new InstanceFile(UserHome.of(dir));
        assertThat(f.read()).isEmpty();
        f.write(new InstanceFile.Instance(4242, 51234, "1.2.3", "2026-12-13T10:00:00Z"));
        assertThat(f.path()).isEqualTo(dir.resolve("ui").resolve("instance.json"));
        assertThat(TextFiles.read(f.path()))
                .isEqualTo("{\n  \"pid\": 4242,\n  \"port\": 51234,\n  \"version\": \"1.2.3\",\n"
                        + "  \"startedAt\": \"2026-12-13T10:00:00Z\"\n}\n");
        assertThat(f.read()).contains(new InstanceFile.Instance(4242, 51234, "1.2.3", "2026-12-13T10:00:00Z"));
        assertThat(f.remove()).isTrue();
        assertThat(f.path()).doesNotExist();
    }

    @Test
    void anUnreadableRecordReadsAsNone() {
        InstanceFile f = new InstanceFile(UserHome.of(dir));
        TextFiles.write(f.path(), "not json");
        assertThat(f.read()).isEmpty();
    }

    @Test
    void onlyTheOwnerRemovesItAtShutdown() {
        InstanceFile f = new InstanceFile(UserHome.of(dir));
        f.write(new InstanceFile.Instance(1111, 5000, "v", "t"));
        assertThat(f.removeIfOwnedBy(2222)).isFalse();
        assertThat(Files.exists(f.path())).isTrue();
        assertThat(f.removeIfOwnedBy(1111)).isTrue();
        assertThat(Files.exists(f.path())).isFalse();
    }

    @Test
    void liveMeansTheProcessRunsAndItsPortAnswers() throws Exception {
        long me = ProcessHandle.current().pid();
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            int port = socket.getLocalPort();
            assertThat(InstanceFile.Liveness.system().alive(new InstanceFile.Instance(me, port, "v", "t"))).isTrue();
            // a process that is gone (an ID no process has)
            assertThat(InstanceFile.Liveness.system().alive(new InstanceFile.Instance(Long.MAX_VALUE, port, "v", "t")))
                    .isFalse();
        }
        int closed;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] {127, 0, 0, 1}))) {
            closed = s.getLocalPort();
        }
        // a live process ID, reused by something else, whose port does not answer
        assertThat(InstanceFile.Liveness.system().alive(new InstanceFile.Instance(me, closed, "v", "t"))).isFalse();
    }
}
