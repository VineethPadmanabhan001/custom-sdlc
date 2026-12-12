package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs real child JVMs of {@link Helper}; no network, no Maven. */
class ProcessRunnerTest {

    @TempDir
    Path tmp;

    static ProcessRunner.Request helper(Path dir, Duration timeout, String... args) throws URISyntaxException {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classes = Path.of(ProcessRunnerTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        List<String> cmd = new ArrayList<>(List.of(java, "-cp", classes, Helper.class.getName()));
        cmd.addAll(List.of(args));
        return ProcessRunner.Request.of(cmd, dir, timeout);
    }

    public static final class Helper {
        public static void main(String[] args) throws Exception {
            switch (args[0]) {
                case "lines" -> {
                    System.out.println("first");
                    System.out.flush();
                    Thread.sleep(2500);
                    System.out.println("second");
                }
                case "both" -> {
                    System.out.println("to out");
                    System.err.println("to err");
                    System.exit(3);
                }
                case "env" -> System.out.println(System.getenv("AISDLC_TEST_VAR") + "|" + System.getenv("AISDLC_TEST_GONE"));
                case "cwd" -> System.out.println(new File(".").getCanonicalPath());
                case "many" -> {
                    for (int i = 1; i <= 1000; i++) {
                        System.out.println("line " + i);
                    }
                    System.out.println("x".repeat(20000));
                }
                case "stdin" -> System.out.println("stdin:" + System.in.read());
                case "tree" -> {
                    String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
                    Process child = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), Helper.class.getName(), "sleep")
                            .redirectErrorStream(true).start();
                    System.out.println("child " + child.pid());
                    System.out.flush();
                    Thread.sleep(60000);
                }
                case "sleep" -> Thread.sleep(60000);
                default -> throw new IllegalArgumentException(args[0]);
            }
        }
    }

    @Test
    void capturesOutputAndExitCode() throws Exception {
        ProcessRunner.Result r = ProcessRunner.system().run(helper(tmp, Duration.ofSeconds(60), "both"));
        assertThat(r.exitCode()).isEqualTo(3);
        assertThat(r.ok()).isFalse();
        assertThat(r.timedOut()).isFalse();
        // stderr is merged into the same stream by default
        assertThat(r.outLines()).containsExactlyInAnyOrder("to out", "to err");
        assertThat(r.err()).isEmpty();
        assertThat(r.lineCount()).isEqualTo(2);
    }

    @Test
    void stderrCanBeKeptApart() throws Exception {
        ProcessRunner.Result r = ProcessRunner.system().run(helper(tmp, Duration.ofSeconds(60), "both").separateStderr());
        assertThat(r.out()).isEqualTo("to out");
        assertThat(r.err()).isEqualTo("to err");
    }

    @Test
    void theListenerAndTheLogSeeLinesBeforeTheProcessEnds() throws Exception {
        Path log = tmp.resolve("logs/deep/run.log");
        List<String> seen = new CopyOnWriteArrayList<>();
        AtomicLong firstSeenAt = new AtomicLong();
        AtomicLong logHadFirstAt = new AtomicLong();
        long[] pid = new long[1];
        ProcessRunner.Request req = helper(tmp, Duration.ofSeconds(60), "lines")
                .withLog(log)
                .withOnStart(p -> pid[0] = p)
                .withListener(line -> {
                    if (seen.isEmpty()) {
                        firstSeenAt.set(System.nanoTime());
                        try {
                            if (Files.readString(log).contains("first")) {
                                logHadFirstAt.set(System.nanoTime());
                            }
                        } catch (java.io.IOException e) {
                            // leave logHadFirstAt unset
                        }
                    }
                    seen.add(line);
                });
        long before = System.nanoTime();
        ProcessRunner.Result r = ProcessRunner.system().run(req);
        long after = System.nanoTime();
        assertThat(r.ok()).isTrue();
        assertThat(seen).containsExactly("first", "second");
        assertThat(Files.readAllLines(log)).containsExactly("first", "second");
        assertThat(pid[0]).isPositive();
        // the first line arrived well before the process ended (it sleeps 2.5 s after printing it)
        assertThat(firstSeenAt.get()).isGreaterThan(0);
        assertThat(after - firstSeenAt.get()).isGreaterThan(Duration.ofMillis(1500).toNanos());
        assertThat(logHadFirstAt.get()).as("the log already held the first line when the listener saw it").isGreaterThan(0);
        assertThat(firstSeenAt.get() - before).isGreaterThan(0);
    }

    @Test
    void outputIsBoundedByTailLinesAndLineLength() throws Exception {
        ProcessRunner.Result r = ProcessRunner.system().run(helper(tmp, Duration.ofSeconds(60), "many").withTailLines(5));
        List<String> tail = r.outLines();
        assertThat(tail).hasSize(5);
        assertThat(tail.get(0)).isEqualTo("line 997");
        assertThat(tail.get(3)).isEqualTo("line 1000");
        assertThat(tail.get(4)).hasSize(ProcessRunner.MAX_LINE_CHARS);
        assertThat(r.lineCount()).isEqualTo(1001);
    }

    @Test
    void environmentIsAddedAndRemovedAndTheFolderIsSet() throws Exception {
        ProcessRunner.Request req = helper(tmp, Duration.ofSeconds(60), "env")
                .withEnv("AISDLC_TEST_VAR", "set").withEnv("AISDLC_TEST_GONE", null);
        assertThat(ProcessRunner.system().run(req).out()).isEqualTo("set|null");
        ProcessRunner.Result cwd = ProcessRunner.system().run(helper(tmp, Duration.ofSeconds(60), "cwd"));
        assertThat(Path.of(cwd.out()).toRealPath()).isEqualTo(tmp.toRealPath());
    }

    @Test
    void standardInputIsClosed() throws Exception {
        assertThat(ProcessRunner.system().run(helper(tmp, Duration.ofSeconds(60), "stdin")).out()).isEqualTo("stdin:-1");
    }

    @Test
    void aTimeoutKillsTheWholeProcessTree() throws Exception {
        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        long start = System.nanoTime();
        ProcessRunner.Result r = ProcessRunner.system().run(
                helper(tmp, Duration.ofSeconds(4), "tree").withListener(lines::add));
        long tookMs = (System.nanoTime() - start) / 1_000_000;
        assertThat(r.timedOut()).isTrue();
        assertThat(r.ok()).isFalse();
        assertThat(r.exitCode()).isEqualTo(-1);
        assertThat(tookMs).isLessThan(30_000);
        assertThat(lines).hasSize(1);
        long childPid = Long.parseLong(lines.get(0).substring("child ".length()));
        Optional<ProcessHandle> child = ProcessHandle.of(childPid);
        // the child may need a moment to disappear from the process table
        for (int i = 0; i < 50 && child.isPresent() && child.get().isAlive(); i++) {
            Thread.sleep(100);
        }
        assertThat(child.map(ProcessHandle::isAlive).orElse(false)).as("the child process is gone").isFalse();
    }

    @Test
    void aProgramThatCannotStartGivesAResultNotAnException() {
        ProcessRunner.Result r = ProcessRunner.system().run(ProcessRunner.Request.of(
                List.of("aisdlc-no-such-program-xyz"), tmp, Duration.ofSeconds(5)));
        assertThat(r.notStarted()).isTrue();
        assertThat(r.ok()).isFalse();
        assertThat(r.startError()).isNotBlank();
    }

    @Test
    void aRequestNeedsACommandAndATimeout() {
        assertThatThrownBy(() -> ProcessRunner.Request.of(List.of(), tmp, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProcessRunner.Request.of(List.of("x"), tmp, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProcessRunner.Request.of(List.of("x"), tmp, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aLambdaIsAFakeRunner() {
        List<ProcessRunner.Request> seen = new ArrayList<>();
        ProcessRunner fake = req -> {
            seen.add(req);
            return ProcessRunner.Result.success("BUILD SUCCESS");
        };
        ProcessRunner.Result r = fake.run(ProcessRunner.Request.of(List.of("mvnw.cmd", "verify"), tmp, Duration.ofMinutes(30)));
        assertThat(r.ok()).isTrue();
        assertThat(r.outLines()).containsExactly("BUILD SUCCESS");
        assertThat(seen.get(0).command()).containsExactly("mvnw.cmd", "verify");
        assertThat(ProcessRunner.Result.timeout("partial").timedOut()).isTrue();
        assertThat(ProcessRunner.Result.notStarted("no such file").notStarted()).isTrue();
        assertThat(ProcessRunner.Result.of(1, "a\nb").lineCount()).isEqualTo(2);
    }
}
