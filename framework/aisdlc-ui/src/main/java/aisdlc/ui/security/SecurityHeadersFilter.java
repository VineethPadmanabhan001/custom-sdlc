package aisdlc.ui.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The headers on every answer (section 8.4), refusals and error pages included. They are set before anything else runs,
 * so a page, an asset, an SSE stream and a {@code sendError} all carry them.
 *
 * <p>{@code Referrer-Policy} is {@code same-origin}, not the {@code no-referrer} of 8.4 (WP33 departure 1): under
 * {@code no-referrer} the Fetch standard makes a browser send {@code Origin: null} on a same-origin form POST, and no
 * {@code Referer}, so the Origin check would refuse every form of the UI. {@code same-origin} still sends no referrer to any
 * other site.
 */
public final class SecurityHeadersFilter extends OncePerRequestFilter {

    public static final String CSP = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
            + "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";
    public static final String REFERRER_POLICY = "same-origin";

    /** Every header, in the order set. {@code Cache-Control: no-store} goes on every answer, assets too. */
    public static final Map<String, String> HEADERS = headers();

    private static Map<String, String> headers() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Security-Policy", CSP);
        h.put("X-Content-Type-Options", "nosniff");
        h.put("X-Frame-Options", "DENY");
        h.put("Referrer-Policy", REFERRER_POLICY);
        h.put("Cache-Control", "no-store");
        return java.util.Collections.unmodifiableMap(h);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        for (Map.Entry<String, String> e : HEADERS.entrySet()) {
            response.setHeader(e.getKey(), e.getValue());
        }
        chain.doFilter(request, response);
    }
}
