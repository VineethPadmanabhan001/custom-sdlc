package aisdlc.ui.security;

import aisdlc.ui.LaunchTokens;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * {@code GET /launch?t=<token>} (section 8.3). A good token is used up; the answer sets the {@code aisdlc_ui} cookie and
 * sends the browser to {@code /} with {@code 303}, so the token leaves the address bar. A used, unknown or expired token
 * gets {@code 401}, whose page says to start the UI with {@code aisdlc-ui}.
 */
@Controller
public class LaunchController {

    private final LaunchTokens tokens;
    private final SessionCookies cookies;

    public LaunchController(LaunchTokens tokens, SessionCookies cookies) {
        this.tokens = tokens;
        this.cookies = cookies;
    }

    @GetMapping("/launch")
    public void launch(@RequestParam(name = "t", required = false) String token, HttpServletResponse response)
            throws IOException {
        if (!tokens.consume(token)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        response.addHeader(HttpHeaders.SET_COOKIE, SessionCookies.header(cookies.issue()));
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader(HttpHeaders.LOCATION, "/");
    }
}
