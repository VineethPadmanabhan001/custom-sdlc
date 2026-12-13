package aisdlc.ui.security;

import aisdlc.core.Ids;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The SHA-256 of every launch token and cookie value this process issued, so {@link SecretLogFilter} can tell a secret
 * from any other 64-character hex string (a file hash, say) without keeping the secret itself (section 1, "Secrets stay
 * out of sight"). Hashes only; never a value.
 */
public final class Secrets {

    /** 32 random bytes as lower-case hex: the form of the launch token and the cookie value (8.2, 8.3). */
    public static final Pattern VALUE = Pattern.compile("^[0-9a-f]{64}$");

    private static final Pattern HEX_64 = Pattern.compile("(?<![0-9A-Fa-f])[0-9a-f]{64}(?![0-9A-Fa-f])");
    /** The two ways the UI's own secrets travel: the launch address's {@code t=} and the {@code aisdlc_ui} cookie. */
    private static final Pattern NAMED = Pattern.compile("(?i)(?:\\bt=|aisdlc_ui=)[0-9a-f]{16,}");
    private static final Set<String> HASHES = ConcurrentHashMap.newKeySet();

    private Secrets() {
    }

    /** Records the SHA-256 (lower-case hex) of a value just issued. */
    public static void remember(String sha256) {
        HASHES.add(sha256);
    }

    /**
     * True when the text holds a launch token or cookie value: after {@code t=} or {@code aisdlc_ui=}, whatever the value,
     * or as any 64-character hex string whose SHA-256 this process recorded.
     */
    public static boolean in(String text) {
        if (text == null || text.length() < 16) {
            return false;
        }
        if (NAMED.matcher(text).find()) {
            return true;
        }
        if (HASHES.isEmpty()) {
            return false;
        }
        Matcher m = HEX_64.matcher(text);
        while (m.find()) {
            if (HASHES.contains(Ids.sha256(m.group()))) {
                return true;
            }
        }
        return false;
    }
}
