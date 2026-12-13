package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Sections 8.2, 8.3 and 8.5: one-time tokens, the start token's 5 minutes, launch files' 2 minutes. */
class LaunchTokensTest {

    @TempDir
    Path dir;

    private final Clock.Manual clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));

    private List<Path> launchFiles(UserHome home) throws IOException {
        if (!Files.isDirectory(home.launchDir())) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(home.launchDir())) {
            return s.toList();
        }
    }

    @Test
    void aTokenIs32RandomBytesAsHex() {
        String a = LaunchTokens.newToken();
        assertThat(a).matches("[0-9a-f]{64}");
        assertThat(LaunchTokens.newToken()).isNotEqualTo(a);
    }

    @Test
    void theStartTokenWorksOnce() {
        LaunchTokens t = new LaunchTokens(UserHome.of(dir), clock);
        String token = t.newStartToken();
        assertThat(t.consume(token)).isTrue();
        assertThat(t.consume(token)).isFalse();
    }

    @Test
    void theStartTokenExpiresAfterFiveMinutes() {
        LaunchTokens t = new LaunchTokens(UserHome.of(dir), clock);
        String token = t.newStartToken();
        clock.advance(Duration.ofMinutes(5));
        assertThat(t.consume(token)).isFalse();
    }

    @Test
    void aNewStartTokenReplacesTheOldOne() {
        LaunchTokens t = new LaunchTokens(UserHome.of(dir), clock);
        String first = t.newStartToken();
        String second = t.newStartToken();
        assertThat(t.consume(first)).isFalse();
        assertThat(t.consume(second)).isTrue();
    }

    @Test
    void theStartTokenWorksJustBeforeItsFiveMinutes() {
        LaunchTokens t = new LaunchTokens(UserHome.of(dir), clock);
        String token = t.newStartToken();
        clock.advance(Duration.ofMinutes(5).minusSeconds(1));
        assertThat(t.consume(token)).isTrue();
    }

    @Test
    void malformedAndUnknownTokensAreRefused() {
        LaunchTokens t = new LaunchTokens(UserHome.of(dir), clock);
        t.newStartToken();
        assertThat(t.consume(null)).isFalse();
        assertThat(t.consume("")).isFalse();
        assertThat(t.consume("abc")).isFalse();
        assertThat(t.consume("../../etc")).isFalse();
        assertThat(t.consume(LaunchTokens.newToken())).isFalse();
        assertThat(t.consume(LaunchTokens.newToken().toUpperCase())).isFalse();
    }

    @Test
    void aLaunchFileHoldsOnlyTheHashAndWorksOnceWithinTwoMinutes() throws IOException {
        UserHome home = UserHome.of(dir);
        String token = LaunchTokens.writeLaunchFile(home, clock);
        List<Path> files = launchFiles(home);
        assertThat(files).hasSize(1);
        assertThat(files.get(0).getFileName().toString()).matches("[0-9a-f]{32}\\.json");
        String text = TextFiles.read(files.get(0));
        assertThat(text).doesNotContain(token);
        JsonNode n = Json.parse(text);
        assertThat(n.path("sha256").asText()).isEqualTo(Ids.sha256(token));
        assertThat(n.path("expiresAt").asText()).isEqualTo("2026-12-13T10:02:00Z");

        LaunchTokens running = new LaunchTokens(home, clock);
        clock.advance(Duration.ofSeconds(119));
        assertThat(running.consume(token)).isTrue();
        assertThat(launchFiles(home)).isEmpty(); // used: deleted
        assertThat(running.consume(token)).isFalse();
    }

    @Test
    void anExpiredLaunchFileIsRefusedAndDeleted() throws IOException {
        UserHome home = UserHome.of(dir);
        String old = LaunchTokens.writeLaunchFile(home, clock);
        clock.advance(Duration.ofMinutes(2));
        String fresh = LaunchTokens.writeLaunchFile(home, clock);
        LaunchTokens running = new LaunchTokens(home, clock);
        assertThat(running.consume(old)).isFalse();
        assertThat(launchFiles(home)).hasSize(1); // the expired one went; the fresh one stays
        assertThat(running.consume(fresh)).isTrue();
        assertThat(launchFiles(home)).isEmpty();
    }

    @Test
    void anUnreadableLaunchFileIsDeleted() throws IOException {
        UserHome home = UserHome.of(dir);
        TextFiles.write(home.launchFile("junk"), "not json");
        assertThat(new LaunchTokens(home, clock).consume(LaunchTokens.newToken())).isFalse();
        assertThat(launchFiles(home)).isEmpty();
    }

    @Test
    void theStartClearsLaunchFilesOfAnEarlierInstance() throws IOException {
        UserHome home = UserHome.of(dir);
        String token = LaunchTokens.writeLaunchFile(home, clock);
        LaunchTokens running = new LaunchTokens(home, clock);
        running.clearLaunchFiles();
        assertThat(launchFiles(home)).isEmpty();
        assertThat(running.consume(token)).isFalse();
    }
}
