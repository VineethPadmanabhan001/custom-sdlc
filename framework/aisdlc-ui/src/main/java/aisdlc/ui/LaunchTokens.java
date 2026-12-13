package aisdlc.ui;

import aisdlc.core.Clock;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import aisdlc.ui.security.Secrets;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The one-time launch tokens (sections 8.2, 8.3, 8.5). A token is 32 random bytes as hex, from {@code SecureRandom}. Only
 * its SHA-256 is kept:
 * <ul>
 *   <li>the <b>start token</b>, made when the server listens: in memory, one use, within 5 minutes;</li>
 *   <li><b>launch files</b>, {@code <user home>/ui/launch/<random>.json} holding {@code { "sha256", "expiresAt" }}, written by
 *       a second {@code aisdlc-ui} for the running one: one use, within 2 minutes (O-71).</li>
 * </ul>
 * Launch files are read only by {@link #consume} ({@code GET /launch}), which deletes each one it uses and each expired
 * one.
 */
@Component
public final class LaunchTokens {

    public static final Duration START_VALID = Duration.ofMinutes(5);
    public static final Duration FILE_VALID = Duration.ofMinutes(2);

    private record Start(byte[] sha256, Instant expiresAt, AtomicBoolean used) { }

    private final UserHome home;
    private final Clock clock;
    private final AtomicReference<Start> start = new AtomicReference<>();

    @Autowired
    public LaunchTokens(UiContext context) {
        this(context.home(), context.clock());
    }

    public LaunchTokens(UserHome home, Clock clock) {
        this.home = home;
        this.clock = clock;
    }

    /** A new token: 32 random bytes as lower-case hex. */
    public static String newToken() {
        return Ids.randomHex(32);
    }

    /** Makes the start token, replacing any earlier one, and returns it. Only its hash stays. */
    public String newStartToken() {
        String token = newToken();
        String hash = Ids.sha256(token);
        Secrets.remember(hash);
        start.set(new Start(hash.getBytes(StandardCharsets.US_ASCII), clock.now().plus(START_VALID), new AtomicBoolean()));
        return token;
    }

    /**
     * Second launch (8.5), run by the new {@code aisdlc-ui} process: writes a launch file for the running UI and returns
     * the token for its launch address.
     */
    public static String writeLaunchFile(UserHome home, Clock clock) {
        String token = newToken();
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("sha256", Ids.sha256(token));
        record.put("expiresAt", clock.isoPlusMinutes(FILE_VALID.toMinutes()));
        TextFiles.writeAtomic(home.launchFile(Ids.randomHex(16)), Json.pretty(record) + "\n");
        return token;
    }

    /**
     * Checks a token from {@code GET /launch} and uses it up: the start token first, then the launch files. False for a
     * token that is malformed, unknown, used or expired.
     */
    public boolean consume(String token) {
        if (token == null || !Secrets.VALUE.matcher(token).matches()) {
            return false;
        }
        String hash = Ids.sha256(token);
        byte[] hashBytes = hash.getBytes(StandardCharsets.US_ASCII);
        Start s = start.get();
        if (s != null && MessageDigest.isEqual(s.sha256(), hashBytes) && clock.now().isBefore(s.expiresAt())) {
            return s.used().compareAndSet(false, true);
        }
        return consumeLaunchFile(hashBytes);
    }

    /** Deletes every launch file: at start, so a file written for an earlier instance never opens this one. */
    public void clearLaunchFiles() {
        Path dir = home.launchDir();
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
            for (Path f : files) {
                Files.deleteIfExists(f);
            }
        } catch (IOException e) {
            // best effort: a file left behind expires within 2 minutes
        }
    }

    private boolean consumeLaunchFile(byte[] hashBytes) {
        Path dir = home.launchDir();
        if (!Files.isDirectory(dir)) {
            return false;
        }
        boolean found = false;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
            for (Path f : files) {
                JsonNode n = readQuietly(f);
                String sha = n == null ? null : n.path("sha256").asText(null);
                String expiresAt = n == null ? null : n.path("expiresAt").asText(null);
                if (sha == null || clock.isExpired(expiresAt)) {
                    Files.deleteIfExists(f); // unreadable or expired
                } else if (!found && MessageDigest.isEqual(sha.getBytes(StandardCharsets.US_ASCII), hashBytes)) {
                    found = Files.deleteIfExists(f); // whoever deletes it first used it
                }
            }
        } catch (IOException e) {
            return found;
        }
        return found;
    }

    private static JsonNode readQuietly(Path f) {
        try {
            return Json.readTree(f);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
