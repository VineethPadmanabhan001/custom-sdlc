package aisdlc.runner.activity;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.CurrentBuild;
import aisdlc.core.Clock;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildFeedTest {

    @TempDir
    Path repo;

    private final Clock clock = Clock.fixed(SessionEvents.T0);

    /**
     * 1b's fake Maven, in its shape: a {@link ProcessRunner} that writes the {@code current.json} pointer and the log
     * while the "process" runs, calls the listener per line, and takes the pointer away when it ends. Between lines it
     * calls {@code whileRunning}, which stands for the UI polling during the build.
     */
    private final class FakeMaven implements ProcessRunner {
        final String id;
        final List<String> lines;
        final Consumer<Integer> whileRunning;

        FakeMaven(String id, List<String> lines, Consumer<Integer> whileRunning) {
            this.id = id;
            this.lines = lines;
            this.whileRunning = whileRunning;
        }

        @Override
        public Result run(Request r) {
            Paths paths = new Paths(repo);
            Path log = paths.buildLog("order-status", id);
            new CurrentBuild(id, "precheck", "order-status", paths.rel(log), SessionEvents.T0.toString(), 4242)
                    .write(paths.currentBuild());
            try {
                Files.createDirectories(log.getParent());
                for (int i = 0; i < lines.size(); i++) {
                    Files.writeString(log, lines.get(i) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                    if (r.listener() != null) {
                        r.listener().line(lines.get(i));
                    }
                    whileRunning.accept(i);
                }
            } catch (IOException e) {
                throw new AssertionError(e);
            } finally {
                CurrentBuild.delete(paths.currentBuild());
            }
            return Result.of(0, String.join("\n", lines));
        }
    }

    private static final class Collect implements BuildFeed.Listener {
        final List<BuildFeed.Line> lines = new ArrayList<>();

        @Override
        public void line(BuildFeed.Line line) {
            lines.add(line);
        }

        List<String> texts() {
            return lines.stream().map(BuildFeed.Line::text).toList();
        }
    }

    @Test
    void seesTheLinesBeforeTheProcessEnds() {
        ManualScheduler scheduler = new ManualScheduler();
        BuildFeed feed = new BuildFeed(repo, 100, clock, scheduler);
        Collect c = new Collect();
        List<List<String>> seenWhileRunning = new ArrayList<>();
        FakeMaven maven = new FakeMaven("PC-0001", List.of("[INFO] Scanning", "[INFO] --- compiler:3.14.0:compile ---",
                "[INFO] Compiling 12 files", "[ERROR] bad thing", "[INFO] BUILD FAILURE"), i -> {
                    scheduler.tick();
                    seenWhileRunning.add(c.texts());
                });
        try (Subscription s = feed.subscribe(0, c)) {
            ProcessRunner.Result result = maven.run(ProcessRunner.Request.of(List.of("mvnw.cmd", "verify"), repo,
                    Duration.ofMinutes(1)));
            assertThat(result.ok()).isTrue();
            // while the process still ran, the lines written so far had come out
            assertThat(seenWhileRunning.get(0)).containsExactly("precheck PC-0001 started (order-status)", "[INFO] Scanning");
            assertThat(seenWhileRunning.get(2)).contains("[INFO] Compiling 12 files");
            assertThat(seenWhileRunning.get(3)).endsWith("[ERROR] bad thing");
            // the end of the process takes the pointer away; the next poll says the build finished
            scheduler.tick();
        }
        assertThat(c.texts()).containsExactly("precheck PC-0001 started (order-status)", "[INFO] Scanning",
                "[INFO] --- compiler:3.14.0:compile ---", "[INFO] Compiling 12 files", "[ERROR] bad thing",
                "[INFO] BUILD FAILURE", "precheck PC-0001 finished");
        assertThat(c.lines).extracting(BuildFeed.Line::label).containsOnly("build");
        assertThat(c.lines).extracting(BuildFeed.Line::seq).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L);
    }

    @Test
    void marksTheImportantLinesBy1b98sFilter() {
        ManualScheduler scheduler = new ManualScheduler();
        BuildFeed feed = new BuildFeed(repo, 100, clock, scheduler);
        Collect c = new Collect();
        FakeMaven maven = new FakeMaven("T-0002", List.of("[INFO] Downloading from central: x", "[WARNING] something",
                "[INFO] --- surefire:3.5.4:test (default-test) @ svc ---", "[INFO] Tests run: 3, Failures: 0",
                "[ERROR] boom", "[INFO] BUILD SUCCESS"), i -> scheduler.tick());
        try (Subscription s = feed.subscribe(0, c)) {
            maven.run(ProcessRunner.Request.of(List.of("mvnw.cmd", "verify"), repo, Duration.ofMinutes(1)));
            scheduler.tick();
        }
        List<String> important = c.lines.stream().filter(BuildFeed.Line::important).map(BuildFeed.Line::text).toList();
        assertThat(important).containsExactly("precheck T-0002 started (order-status)",
                "[INFO] --- surefire:3.5.4:test (default-test) @ svc ---", "[INFO] Tests run: 3, Failures: 0", "[ERROR] boom",
                "[INFO] BUILD SUCCESS", "precheck T-0002 finished");
        assertThat(c.texts()).contains("[INFO] Downloading from central: x", "[WARNING] something");
    }

    @Test
    void aLaterSubscriberGetsTheKeptLinesAndOneLineHasTheSseShape() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        BuildFeed feed = new BuildFeed(repo, 3, clock, scheduler);
        Path log = repo.resolve(".aisdlc/local/logs/order-status/PC-0003.log");
        Files.createDirectories(log.getParent());
        Files.writeString(log, "[ERROR] one\n[ERROR] two\n[ERROR] three\n[ERROR] four\n");
        new CurrentBuild("PC-0003", "precheck", "order-status", ".aisdlc/local/logs/order-status/PC-0003.log",
                SessionEvents.T0.toString(), 1).write(new Paths(repo).currentBuild());
        Collect first = new Collect();
        Subscription a = feed.subscribe(0, first);
        assertThat(first.texts()).containsExactly("[ERROR] two", "[ERROR] three", "[ERROR] four");
        Collect second = new Collect();
        Subscription b = feed.subscribe(first.lines.get(1).seq() - 1, second);
        assertThat(second.texts()).containsExactly("[ERROR] three", "[ERROR] four");
        assertThat(first.lines.get(0).json()).isEqualTo("{\"seq\":" + first.lines.get(0).seq()
                + ",\"time\":\"2026-12-13T10:00:00Z\",\"label\":\"build\",\"text\":\"[ERROR] two\",\"important\":true}");
        a.close();
        b.close();
    }

    @Test
    void pollsOnlyWhileSubscribed() throws Exception {
        ManualScheduler scheduler = new ManualScheduler();
        BuildFeed feed = new BuildFeed(repo, 100, clock, scheduler);
        assertThat(feed.polling()).isFalse();
        Subscription a = feed.subscribe(0, line -> { });
        Subscription b = feed.subscribe(0, line -> { });
        assertThat(feed.polling()).isTrue();
        assertThat(scheduler.started).isEqualTo(1);
        a.close();
        assertThat(feed.polling()).isTrue();
        b.close();
        assertThat(feed.polling()).isFalse();
        assertThat(scheduler.scheduled()).isZero();
        feed.close();
    }

    @Test
    void nothingHappensWithoutAPointer() {
        BuildFeed feed = new BuildFeed(repo, 100, clock, new ManualScheduler());
        assertThat(feed.pollNow()).isEmpty();
        assertThat(feed.lines(0)).isEmpty();
    }
}
