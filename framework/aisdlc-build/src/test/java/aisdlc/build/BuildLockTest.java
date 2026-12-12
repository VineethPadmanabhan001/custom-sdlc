package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildLockTest {

    @TempDir
    Path tmp;

    @Test
    void secondRunIsRefusedWithExit3WhileTheFirstHoldsTheLock() {
        Path file = tmp.resolve("local/build.lock");
        try (BuildLock first = BuildLock.acquire(file)) {
            assertThat(file).exists();
            assertThat(BuildLock.holder(file)).isEqualTo(ProcessHandle.current().pid());
            assertThat(BuildLock.held(file)).isTrue();
            assertThatThrownBy(() -> BuildLock.acquire(file)).isInstanceOfSatisfying(AisdlcException.class,
                    e -> assertThat(e.exitCode()).isEqualTo(AisdlcException.REFUSED));
        }
        assertThat(file).doesNotExist();
        BuildLock.acquire(file).close();
    }

    @Test
    void aLockOfAProcessThatIsGoneIsTakenOver() throws Exception {
        Path file = tmp.resolve("build.lock");
        Files.writeString(file, "2147483646\n");
        assertThat(BuildLock.held(file)).isFalse();
        try (BuildLock lock = BuildLock.acquire(file)) {
            assertThat(BuildLock.holder(file)).isEqualTo(ProcessHandle.current().pid());
        }
    }

    @Test
    void aLockWithNoReadablePidIsRespectedWhenFreshAndTakenOverWhenOld() throws Exception {
        Path file = tmp.resolve("build.lock");
        Files.writeString(file, "");
        assertThatThrownBy(() -> BuildLock.acquire(file)).isInstanceOf(AisdlcException.class);
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.from(Instant.now().minusSeconds(120)));
        BuildLock.acquire(file).close();
    }

    @Test
    void closingTwiceOrAfterSomeoneElseTookTheFileLeavesTheOthersLock() throws Exception {
        Path file = tmp.resolve("build.lock");
        BuildLock lock = BuildLock.acquire(file);
        Files.writeString(file, "99999999\n");
        lock.close();
        lock.close();
        assertThat(file).exists();
    }
}
