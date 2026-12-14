package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The real process runner with a child JVM instead of Maven: lines arrive while the process runs, and the lock is held meanwhile. */
class RealProcessTest {

    @TempDir
    static Path shared;

    static Fixtures.SharedRepo sr;

    @BeforeAll
    static void createRepo() throws Exception {
        sr = new Fixtures.SharedRepo(shared.resolve("svc"), false);
    }

    @BeforeEach
    void setUp() {
        sr.reset();
    }

    /**
     * The wrapper scripts start the child JVM: only {@code {mvnw}} may be run (review finding A3). They are committed, so
     * they are not a change to the build settings.
     */
    private static void childWrapper(Path repo) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(StreamHelper.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        String cmd = "\"" + java + "\" -cp \"" + classes + "\" " + StreamHelper.class.getName();
        Files.writeString(repo.resolve("mvnw.cmd"), "@" + cmd + "\r\n");
        Files.writeString(repo.resolve("mvnw"), "#!/bin/sh\nexec " + cmd + "\n");
        repo.resolve("mvnw").toFile().setExecutable(true);
        Fixtures.commitAll(sr.git, "wrapper scripts that start the child JVM");
    }

    @Test
    void theListenerSeesLinesBeforeTheProcessEndsAndTheLockAndPointerExistMeanwhile() throws Exception {
        Path repo = sr.dir;
        Paths paths = new Paths(repo);
        List<String> seen = new CopyOnWriteArrayList<>();
        List<String> duringRun = new CopyOnWriteArrayList<>();
        long[] firstLineAt = {0};
        childWrapper(repo);
        PrecheckService service = new PrecheckService(repo,
                Fixtures.config(repo, "precheck.command", List.of("{mvnw}"), "contract.tests", "off"), ProcessRunner.system(),
                Clock.system(), MavenBuild.isWindows());
        PrecheckResult r = service.run(PrecheckRequest.of(Fixtures.FEATURE).listener(line -> {
            if (seen.isEmpty()) {
                firstLineAt[0] = System.nanoTime();
                try {
                    duringRun.add("pointer=" + Json.readTree(paths.currentBuild()).path("id").asText());
                    duringRun.add("lock=" + Files.exists(paths.buildLock()));
                    try {
                        BuildLock.acquire(paths.buildLock());
                        duringRun.add("second=allowed");
                    } catch (AisdlcException e) {
                        duringRun.add("second=exit" + e.exitCode());
                    }
                } catch (RuntimeException e) {
                    duringRun.add("error=" + e);
                }
            }
            seen.add(line);
        })).result();
        long endedAfterMs = (System.nanoTime() - firstLineAt[0]) / 1_000_000;

        assertThat(seen).containsExactly("[INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---", "[INFO] BUILD SUCCESS");
        assertThat(endedAfterMs).as("the first line came well before the process ended").isGreaterThan(1000);
        assertThat(duringRun).containsExactly("pointer=PC-0001", "lock=true", "second=exit3");
        assertThat(r.green()).isTrue();
        assertThat(Files.readAllLines(repo.resolve(r.maven.log))).containsExactlyElementsOf(seen);
        assertThat(paths.currentBuild()).doesNotExist();
        assertThat(paths.buildLock()).doesNotExist();
    }
}
