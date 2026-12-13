package aisdlc.ui.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Every request's checks (section 8.4; O-70), in this order:
 * <ol>
 *   <li><b>Host.</b> The {@code Host} header must be {@code 127.0.0.1:<port>}; anything else gets {@code 421}. This stops
 *       DNS rebinding.</li>
 *   <li><b>Origin</b>, on every method but GET. {@code Origin} must be {@code http://127.0.0.1:<port>}; when it is absent,
 *       {@code Referer} must be that origin or start with it and a slash. Otherwise {@code 403}. With
 *       {@code SameSite=Strict} this stops cross-site form posts; no CSRF token is added.</li>
 *   <li><b>Cookie</b>, on every route but {@code /launch} and {@code /favicon.ico}: pages, assets, SSE and actions. Without
 *       a valid {@code aisdlc_ui} cookie, {@code 401}.</li>
 * </ol>
 * The open paths are matched on the raw request URI, exactly, so no spelling of another route ({@code /launch;x},
 * {@code //launch}, an encoded letter) slips past the cookie check. A refusal is answered with {@code sendError}, so the
 * page is {@code templates/error/<status>.html}, and it sets no cookie. Nothing here sends a CORS header.
 */
public final class AccessFilter extends OncePerRequestFilter {

    /** The routes that need no cookie (O-70). */
    public static final Set<String> OPEN_PATHS = Set.of("/launch", "/favicon.ico");
    public static final int MISDIRECTED = 421;

    private final ServerPort port;
    private final SessionCookies cookies;

    public AccessFilter(ServerPort port, SessionCookies cookies) {
        this.port = port;
        this.cookies = cookies;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String host = port.host();
        List<String> hosts = Collections.list(request.getHeaders("Host"));
        if (host == null || hosts.size() != 1 || !host.equals(hosts.get(0))) {
            response.sendError(MISDIRECTED);
            return;
        }
        if (!"GET".equals(request.getMethod()) && !fromOwnPage(request, port.origin())) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        if (!OPEN_PATHS.contains(request.getRequestURI()) && !cookies.present(request)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        chain.doFilter(request, response);
    }

    /** {@code Origin} is the UI's own; or, with no {@code Origin}, {@code Referer} is on the UI's own origin. */
    static boolean fromOwnPage(HttpServletRequest request, String origin) {
        List<String> origins = Collections.list(request.getHeaders("Origin"));
        if (origins.size() > 1) {
            return false;
        }
        if (origins.size() == 1) {
            return origin.equals(origins.get(0));
        }
        List<String> referers = Collections.list(request.getHeaders("Referer"));
        if (referers.size() != 1) {
            return false;
        }
        String referer = referers.get(0);
        return referer.equals(origin) || referer.startsWith(origin + "/");
    }
}
