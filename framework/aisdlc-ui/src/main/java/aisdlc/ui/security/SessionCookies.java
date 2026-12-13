package aisdlc.ui.security;

import aisdlc.core.Ids;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The {@code aisdlc_ui} cookie (section 8.3): 32 random bytes as hex, set by {@code GET /launch}. The server keeps only
 * the SHA-256 of each value it issued, in memory, so a restart of the UI makes every cookie invalid.
 */
@Component
public final class SessionCookies {

    public static final String NAME = "aisdlc_ui";

    private final Set<String> issued = ConcurrentHashMap.newKeySet();

    /** Issues a new value and keeps its hash. */
    public String issue() {
        String value = Ids.randomHex(32);
        String hash = Ids.sha256(value);
        Secrets.remember(hash);
        issued.add(hash);
        return value;
    }

    /** True when the value is one this process issued. */
    public boolean valid(String value) {
        return value != null && Secrets.VALUE.matcher(value).matches() && issued.contains(Ids.sha256(value));
    }

    /** True when the request carries a valid {@code aisdlc_ui} cookie. */
    public boolean present(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie c : cookies) {
            if (NAME.equals(c.getName()) && valid(c.getValue())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The {@code Set-Cookie} value: {@code HttpOnly}, {@code SameSite=Strict}, {@code Path=/}, no {@code Max-Age} (a session
     * cookie), and not {@code Secure}, because the page is plain http on loopback.
     */
    public static String header(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).sameSite("Strict").path("/").build().toString();
    }
}
