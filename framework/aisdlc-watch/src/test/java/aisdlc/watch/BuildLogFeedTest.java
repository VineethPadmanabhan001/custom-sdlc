package aisdlc.watch;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildLogFeedTest {

    @TempDir
    Path repo;

    private final Clock clock = Clock.fixed(Events.T0);
    private final TextRenderer renderer = new TextRenderer(java.time.ZoneOffset.UTC, false);

    private Path logFile(String id) {
        return repo.resolve(".aisdlc/local/logs/order-status/" + id + ".log");
    }

    private void pointer(String id, String kind, String file) throws Exception {
        Path p = repo.resolve(".aisdlc/local/logs/current.json");
        Files.createDirectories(p.getParent());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("kind", kind);
        m.put("feature", "order-status");
        m.put("file", file);
        m.put("startedAt", Events.ts(0));
        m.put("pid", 1);
        Files.writeString(p, Json.compact(m));
    }

    private void append(String id, String text) throws Exception {
        Path f = logFile(id);
        Files.createDirectories(f.getParent());
        Files.write(f, text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private List<String> texts(List<Item> items) {
        return items.stream().map(i -> renderer.text(i)).toList();
    }

    @Test
    void theDefaultKeepsErrorsTestSummariesBuildLinesAndPluginHeaders() {
        assertThat(BuildLogFeed.interesting("[ERROR] boom")).isTrue();
        assertThat(BuildLogFeed.interesting("[INFO] Tests run: 3, Failures: 0")).isTrue();
        assertThat(BuildLogFeed.interesting("[INFO] BUILD SUCCESS")).isTrue();
        assertThat(BuildLogFeed.interesting("[INFO] --- surefire:3.5.4:test (default-test) @ svc ---")).isTrue();
        assertThat(BuildLogFeed.interesting("[INFO] Downloading from central: x")).isFalse();
        assertThat(BuildLogFeed.interesting("[WARNING] something")).isFalse();
    }

    @Test
    void nothingHappensWithoutAPointer() {
        BuildLogFeed feed = new BuildLogFeed(repo, false, 20, clock);
        assertThat(feed.poll()).isEmpty();
        assertThat(feed.snapshot(5)).isEmpty();
    }

    @Test
    void aBuildIsFollowedLineByLineAndFinishedWhenThePointerGoes() throws Exception {
        BuildLogFeed feed = new BuildLogFeed(repo, false, 20, clock);
        append("PC-0001", "[INFO] Scanning\n");
        pointer("PC-0001", "precheck", ".aisdlc/local/logs/order-status/PC-0001.log");
        assertThat(texts(feed.poll())).containsExactly("precheck PC-0001 started (order-status)");
        assertThat(feed.poll()).isEmpty();
        append("PC-0001", "[INFO] --- compiler:3.14.0:compile ---\n[ERROR] bad");
        assertThat(texts(feed.poll())).containsExactly("[INFO] --- compiler:3.14.0:compile ---");
        append("PC-0001", " thing\n[INFO] BUILD FAILURE\n");
        Files.delete(repo.resolve(".aisdlc/local/logs/current.json"));
        List<Item> last = feed.poll();
        assertThat(texts(last)).containsExactly("[ERROR] bad thing", "[INFO] BUILD FAILURE", "precheck PC-0001 finished");
        assertThat(last.get(0).kind()).isEqualTo(Item.Kind.BUILD);
        assertThat(last.get(0).agentLabel()).isEqualTo("build");
        assertThat(feed.poll()).isEmpty();
    }

    @Test
    void whenFirstSeenOnlyTheLastShownLinesComeOut() throws Exception {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 30; i++) {
            b.append("[ERROR] problem ").append(i).append("\n[INFO] noise ").append(i).append('\n');
        }
        append("PC-0001", b.toString());
        pointer("PC-0001", "precheck", ".aisdlc/local/logs/order-status/PC-0001.log");
        List<String> first = texts(new BuildLogFeed(repo, false, 3, clock).poll());
        assertThat(first).containsExactly("precheck PC-0001 started (order-status)", "[ERROR] problem 28", "[ERROR] problem 29", "[ERROR] problem 30");
        List<String> verbose = texts(new BuildLogFeed(repo, true, 2, clock).poll());
        assertThat(verbose).containsExactly("precheck PC-0001 started (order-status)", "[ERROR] problem 30", "[INFO] noise 30");
    }

    @Test
    void aNewBuildReplacesTheOldOneAndTheSnapshotIsTheTail() throws Exception {
        BuildLogFeed feed = new BuildLogFeed(repo, false, 20, clock);
        append("PC-0001", "[ERROR] one\n");
        pointer("PC-0001", "precheck", ".aisdlc/local/logs/order-status/PC-0001.log");
        feed.poll();
        append("T-0001", "[ERROR] two\n[ERROR] three\n");
        pointer("T-0001", "test", ".aisdlc/local/logs/order-status/T-0001.log");
        assertThat(texts(feed.poll())).containsExactly("precheck PC-0001 finished", "test T-0001 started (order-status)",
                "[ERROR] two", "[ERROR] three");
        assertThat(texts(new BuildLogFeed(repo, false, 20, clock).snapshot(2))).containsExactly("[ERROR] two", "[ERROR] three");
    }

    @Test
    void aPointerToAFileOutsideTheRepoIsNotFollowed() throws Exception {
        Path outside = Files.createTempFile("build", ".log");
        try {
            Files.writeString(outside, "[ERROR] secret\n");
            pointer("PC-0001", "precheck", "../../../../" + outside.toAbsolutePath().toString().replace('\\', '/').replaceFirst("^[A-Za-z]:", ""));
            assertThat(new BuildLogFeed(repo, true, 20, clock).poll()).isEmpty();
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void aShrinkingLogIsReadAgainAndAnUnreadablePointerChangesNothing() throws Exception {
        BuildLogFeed feed = new BuildLogFeed(repo, false, 20, clock);
        append("PC-0001", "[ERROR] a long first line of output\n");
        pointer("PC-0001", "precheck", ".aisdlc/local/logs/order-status/PC-0001.log");
        feed.poll();
        Files.writeString(logFile("PC-0001"), "[ERROR] b\n");
        assertThat(texts(feed.poll())).containsExactly("[ERROR] b");
        Files.writeString(repo.resolve(".aisdlc/local/logs/current.json"), "{ not json");
        append("PC-0001", "[ERROR] c\n");
        assertThat(texts(feed.poll())).containsExactly("[ERROR] c");
        Files.delete(repo.resolve(".aisdlc/local/logs/current.json"));
        assertThat(texts(feed.poll())).containsExactly("precheck PC-0001 finished");
    }
}
