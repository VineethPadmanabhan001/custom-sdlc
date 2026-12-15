package aisdlc.ui.security;

import static aisdlc.ui.TestUi.fromPage;
import static aisdlc.ui.TestUi.signedIn;
import static aisdlc.ui.TestUi.signedInGet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.LaunchTokens;
import aisdlc.ui.RawHttp;
import aisdlc.ui.TestPages;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiStartup;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Section 13.2's security row (WP33), on one server on a free port of 127.0.0.1: every route without the cookie gets 401
 * (the routes come from the handler mapping, so new ones are covered); the token works once, and an expired one gets
 * 401; the cookie's attributes; a wrong Host; a change with no Origin or a foreign one; every header; the address is
 * 127.0.0.1 although {@code server.address} names another; no secret in a log line, with Spring's request logging at
 * DEBUG.
 */
@SpringBootTest(classes = {UiApplication.class, TestUi.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.2", "logging.level.org.springframework.web=DEBUG"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class SecurityTest {

    private static final Pattern PATH_VARIABLE = Pattern.compile("\\{\\*?([^}:]+)(?::[^}]*)?}");

    @Autowired
    MockMvc mvc;
    @Autowired
    ServerPort serverPort;
    @Autowired
    SessionCookies cookies;
    @Autowired
    LaunchTokens tokens;
    @Autowired
    TestUi.Fixture fixture;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;
    @Autowired
    ServletWebServerApplicationContext context;

    private int port() {
        return serverPort.get();
    }

    private String host() {
        return "127.0.0.1:" + port();
    }

    private String origin() {
        return "http://" + host();
    }

    // ---- 127.0.0.1 only (8.2) ----

    @Test
    void theServerListensOn127001OnlyWhateverTheProperties() throws Exception {
        // another loopback address: if the code ever stopped fixing the address, this test would still not listen
        // beyond the machine (tests bind only to loopback)
        assertThat(context.getEnvironment().getProperty("server.address")).isEqualTo("127.0.0.2");
        TomcatWebServer tomcat = (TomcatWebServer) context.getWebServer();
        Object address = tomcat.getTomcat().getConnector().getProperty("address");
        assertThat(address).isInstanceOf(InetAddress.class);
        assertThat(((InetAddress) address).getHostAddress()).isEqualTo("127.0.0.1");
        assertThat(port()).isEqualTo(tomcat.getPort()).isPositive();
        assertThat(RawHttp.get(port(), "/health", host(), cookies.issue()).status()).isEqualTo(200);
    }

    @Test
    void atStartTheBrowserGotTheLaunchAddressAndTheConsoleNoToken() {
        assertThat(fixture.browser.opened().get(0)).matches("http://127\\.0\\.0\\.1:" + port() + "/launch\\?t=[0-9a-f]{64}");
        String token = fixture.browser.opened().get(0).substring(fixture.browser.opened().get(0).indexOf("?t=") + 3);
        assertThat(fixture.out()).contains(UiStartup.runningLine(port())).doesNotContain(token)
                .doesNotContainPattern("[0-9a-f]{64}");
    }

    // ---- every route needs the cookie (8.4, O-70) ----

    @Test
    void everyMappedRouteWithoutTheCookieGets401() throws Exception {
        Set<String> checked = new TreeSet<>();
        List<String> wrong = new ArrayList<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            List<RequestMethod> tried = methods.isEmpty() ? List.of(RequestMethod.GET, RequestMethod.POST)
                    : new ArrayList<>(methods);
            for (String pattern : info.getPatternValues()) {
                String path = fill(pattern);
                for (RequestMethod m : tried) {
                    MockHttpServletRequestBuilder b = request(HttpMethod.valueOf(m.name()), path).header("Host", host());
                    if (m != RequestMethod.GET) {
                        b.header("Origin", origin());
                    }
                    int status = mvc.perform(b).andReturn().getResponse().getStatus();
                    checked.add(m + " " + pattern);
                    if (status != 401) {
                        wrong.add(m + " " + path + " -> " + status);
                    }
                }
            }
        }
        assertThat(wrong).isEmpty();
        assertThat(checked).contains("GET /health", "POST /shutdown", "GET /notifications/stream", "GET /launch",
                "GET /error", "GET /r/{repo}/f/{feature}/test-page");
        // slice 2's Inputs screen and Inputs complete (6.8)
        assertThat(checked).contains("GET /r/{repo}/f/{feature}/inputs", "POST /r/{repo}/f/{feature}/inputs/design",
                "POST /r/{repo}/f/{feature}/inputs/add", "POST /r/{repo}/f/{feature}/inputs/url",
                "POST /r/{repo}/f/{feature}/inputs/note", "POST /r/{repo}/f/{feature}/inputs/remove",
                "POST /r/{repo}/f/{feature}/inputs/withdraw", "POST /r/{repo}/f/{feature}/human/{action}");
        // slice 2's knowledge waive (8.7)
        assertThat(checked).contains("POST /r/{repo}/f/{feature}/knowledge/waive");
        // slice 2's Retro screen and Run again (10.5)
        assertThat(checked).contains("GET /r/{repo}/f/{feature}/retro", "POST /r/{repo}/f/{feature}/retro/run");
        // slice 2's Confirm of a needs answer (DD-30)
        assertThat(checked).contains("POST /r/{repo}/f/{feature}/human/needs-done");
        // the stage pages and the measures export (UI redesign, step 3)
        assertThat(checked).contains("GET /r/{repo}/f/{feature}/", "GET /r/{repo}/f/{feature}/stages/{stage}",
                "GET /r/{repo}/f/{feature}/measures.json");
        // the proofs behind the stage record (UI redesign, step 4)
        assertThat(checked).contains("GET /r/{repo}/f/{feature}/briefs/{id}", "GET /r/{repo}/f/{feature}/runs/{step}",
                "GET /r/{repo}/f/{feature}/checks/{id}", "GET /r/{repo}/f/{feature}/tests/{id}",
                "GET /r/{repo}/f/{feature}/attempts/{work}/{n}");
        // the audit trail and its export (step 6)
        assertThat(checked).contains("GET /r/{repo}/f/{feature}/audit", "GET /r/{repo}/f/{feature}/audit/export");
        // the documents (step 7)
        assertThat(checked).contains("GET /r/{repo}/f/{feature}/documents", "GET /r/{repo}/f/{feature}/documents/{id}",
                "GET /r/{repo}/f/{feature}/documents/{id}/compare");
        // the help page (step 10)
        assertThat(checked).contains("GET /how-it-works");
    }

    @Test
    void theRetroRoutesNeedTheCookieTheHostAndTheOrigin() throws Exception {
        String cookie = cookies.issue();
        String feature = "/r/0123456789ab/f/order-status";
        String path = feature + "/retro/run";
        // no cookie
        mvc.perform(post(path).param("confirm", "yes").header("Host", host()).header("Origin", origin()))
                .andExpect(status().isUnauthorized());
        // no Origin, or a foreign one
        mvc.perform(signedIn(post(path), port(), cookie).param("confirm", "yes")).andExpect(status().isForbidden());
        mvc.perform(signedIn(post(path), port(), cookie).param("confirm", "yes")
                .header("Origin", "http://attacker.example")).andExpect(status().isForbidden());
        // a name that rebinds to this port
        mvc.perform(post(path).param("confirm", "yes").header("Host", "attacker.example:" + port())
                        .header("Origin", origin()).cookie(new jakarta.servlet.http.Cookie(SessionCookies.NAME, cookie)))
                .andExpect(status().is(421));
        // from the UI's own page it passes the filters: the repo is not one the UI shows, so 404
        mvc.perform(fromPage(post(path), port(), cookie).param("confirm", "yes")).andExpect(status().isNotFound());
        // the page: the cookie and the Host header
        mvc.perform(get(feature + "/retro").header("Host", host())).andExpect(status().isUnauthorized());
        mvc.perform(get(feature + "/retro").header("Host", "attacker.example:" + port())
                .cookie(new jakarta.servlet.http.Cookie(SessionCookies.NAME, cookie))).andExpect(status().is(421));
        mvc.perform(signedInGet(feature + "/retro", port(), cookie)).andExpect(status().isNotFound());
    }

    @Test
    void theKnowledgeWaiveRouteNeedsTheCookieTheHostAndTheOrigin() throws Exception {
        String cookie = cookies.issue();
        String path = "/r/0123456789ab/f/order-status/knowledge/waive";
        // no cookie
        mvc.perform(post(path).param("id", "resilience.timeouts").param("reason", "x").param("confirm", "yes")
                .header("Host", host()).header("Origin", origin())).andExpect(status().isUnauthorized());
        // no Origin, or a foreign one
        mvc.perform(signedIn(post(path), port(), cookie).param("id", "resilience.timeouts").param("reason", "x")
                .param("confirm", "yes")).andExpect(status().isForbidden());
        mvc.perform(signedIn(post(path), port(), cookie).param("id", "resilience.timeouts").param("reason", "x")
                .param("confirm", "yes").header("Origin", "http://attacker.example")).andExpect(status().isForbidden());
        // a name that rebinds to this port
        mvc.perform(post(path).param("id", "resilience.timeouts").param("reason", "x").param("confirm", "yes")
                        .header("Host", "attacker.example:" + port()).header("Origin", origin())
                        .cookie(new jakarta.servlet.http.Cookie(SessionCookies.NAME, cookie)))
                .andExpect(status().is(421));
        // from the UI's own page it passes the filters: the repo is not one the UI shows, so 404
        mvc.perform(fromPage(post(path), port(), cookie).param("id", "resilience.timeouts").param("reason", "x")
                .param("confirm", "yes")).andExpect(status().isNotFound());
    }

    @Test
    void theInputsRoutesNeedTheCookieTheHostAndTheOrigin() throws Exception {
        String cookie = cookies.issue();
        String feature = "/r/0123456789ab/f/order-status";
        List<String> changes = List.of(feature + "/inputs/design", feature + "/inputs/add", feature + "/inputs/url",
                feature + "/inputs/note", feature + "/inputs/remove", feature + "/inputs/withdraw",
                feature + "/human/input-done", feature + "/human/needs-done"); // slice 2, DD-30: Confirm
        for (String path : changes) {
            // no cookie
            mvc.perform(post(path).param("confirm", "yes").header("Host", host()).header("Origin", origin()))
                    .andExpect(status().isUnauthorized());
            // no Origin, or a foreign one
            mvc.perform(signedIn(post(path), port(), cookie).param("confirm", "yes")).andExpect(status().isForbidden());
            mvc.perform(signedIn(post(path), port(), cookie).param("confirm", "yes")
                    .header("Origin", "http://attacker.example")).andExpect(status().isForbidden());
            // a name that rebinds to this port
            mvc.perform(post(path).param("confirm", "yes").header("Host", "attacker.example:" + port())
                            .header("Origin", origin()).cookie(new jakarta.servlet.http.Cookie(SessionCookies.NAME, cookie)))
                    .andExpect(status().is(421));
            // from the UI's own page it passes the filters: the repo is not one the UI shows, so 404
            mvc.perform(fromPage(post(path), port(), cookie).param("confirm", "yes")).andExpect(status().isNotFound());
        }
        mvc.perform(get(feature + "/inputs").header("Host", host())).andExpect(status().isUnauthorized());
        mvc.perform(get(feature + "/inputs").header("Host", "attacker.example:" + port())
                .cookie(new jakarta.servlet.http.Cookie(SessionCookies.NAME, cookie))).andExpect(status().is(421));
        mvc.perform(signedInGet(feature + "/inputs", port(), cookie)).andExpect(status().isNotFound());
    }

    private static String fill(String pattern) {
        Matcher m = PATH_VARIABLE.matcher(pattern);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = switch (name) {
                case "repo" -> "0123456789ab";
                case "feature" -> "order-status";
                default -> "x";
            };
            m.appendReplacement(sb, value);
        }
        m.appendTail(sb);
        return sb.toString();
    }

    @Test
    void assetsNeedTheCookieTooButNotTheFavicon() throws Exception {
        mvc.perform(get("/app.js").header("Host", host())).andExpect(status().isUnauthorized());
        mvc.perform(get("/app.css").header("Host", host())).andExpect(status().isUnauthorized());
        String cookie = cookies.issue();
        mvc.perform(signedInGet("/app.js", port(), cookie)).andExpect(status().isOk());
        mvc.perform(signedInGet("/app.css", port(), cookie)).andExpect(status().isOk());
        // no favicon is served; it is not refused for want of a cookie
        assertThat(mvc.perform(get("/favicon.ico").header("Host", host())).andReturn().getResponse().getStatus())
                .isNotEqualTo(401);
    }

    @Test
    void openPathsAreMatchedExactly() throws Exception {
        for (String path : List.of("/launch/", "/launch;x=1", "/Launch", "/favicon.ico/x", "/%6Caunch")) {
            assertThat(mvc.perform(get(path).header("Host", host())).andReturn().getResponse().getStatus())
                    .as(path).isEqualTo(401);
        }
    }

    // ---- token and cookie (8.3) ----

    @Test
    void theTokenWorksOnceAndSetsASessionCookie() throws Exception {
        String token = tokens.newStartToken();
        MvcResult r = mvc.perform(get("/launch").param("t", token).header("Host", host()))
                .andExpect(status().isSeeOther()).andExpect(header().string("Location", "/")).andReturn();
        List<String> setCookies = r.getResponse().getHeaders("Set-Cookie");
        assertThat(setCookies).hasSize(1);
        String setCookie = setCookies.get(0);
        assertThat(setCookie).matches("aisdlc_ui=[0-9a-f]{64}; Path=/; HttpOnly; SameSite=Strict");
        assertThat(setCookie).doesNotContainIgnoringCase("Max-Age").doesNotContainIgnoringCase("Expires")
                .doesNotContainIgnoringCase("Secure").doesNotContainIgnoringCase("Domain");
        String value = setCookie.substring("aisdlc_ui=".length(), setCookie.indexOf(';'));
        assertThat(cookies.valid(value)).isTrue();

        mvc.perform(get("/launch").param("t", token).header("Host", host()))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(signedInGet("/health", port(), value)).andExpect(status().isOk());
    }

    @Test
    void anExpiredUnknownOrMalformedTokenGets401() throws Exception {
        String token = tokens.newStartToken();
        fixture.clock.advance(Duration.ofMinutes(5));
        for (String t : List.of(token, LaunchTokens.newToken(), "abc", "")) {
            mvc.perform(get("/launch").param("t", t).header("Host", host()))
                    .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist("Set-Cookie"));
        }
        mvc.perform(get("/launch").header("Host", host())).andExpect(status().isUnauthorized());
    }

    @Test
    void aLaunchFileFromASecondLaunchWorksOnce() throws Exception {
        String token = LaunchTokens.writeLaunchFile(fixture.home, fixture.clock);
        mvc.perform(get("/launch").param("t", token).header("Host", host())).andExpect(status().isSeeOther())
                .andExpect(header().exists("Set-Cookie"));
        mvc.perform(get("/launch").param("t", token).header("Host", host())).andExpect(status().isUnauthorized());
        String expired = LaunchTokens.writeLaunchFile(fixture.home, fixture.clock);
        fixture.clock.advance(Duration.ofMinutes(2));
        mvc.perform(get("/launch").param("t", expired).header("Host", host())).andExpect(status().isUnauthorized());
    }

    @Test
    void aCookieThisProcessDidNotIssueGets401() throws Exception {
        mvc.perform(signedInGet("/health", port(), LaunchTokens.newToken())).andExpect(status().isUnauthorized());
        mvc.perform(signedInGet("/health", port(), "x")).andExpect(status().isUnauthorized());
    }

    @Test
    void overRealHttpTheLaunchSetsTheCookieAndA401PageNamesTheCommand() throws Exception {
        String token = tokens.newStartToken();
        RawHttp.Response launch = RawHttp.get(port(), "/launch?t=" + token, host(), null);
        assertThat(launch.status()).isEqualTo(303);
        assertThat(launch.header("Location")).isIn("/", origin() + "/");
        String cookie = launch.header("Set-Cookie");
        assertThat(cookie).startsWith("aisdlc_ui=").contains("HttpOnly", "SameSite=Strict", "Path=/");
        String value = cookie.substring("aisdlc_ui=".length(), cookie.indexOf(';'));
        assertThat(RawHttp.get(port(), "/health", host(), value).body()).contains("\"status\":\"up\"");

        RawHttp.Response again = RawHttp.get(port(), "/launch?t=" + token, host(), null);
        assertThat(again.status()).isEqualTo(401);
        assertThat(again.body()).contains("aisdlc-ui").doesNotContain(token);
        assertThat(again.headers("Set-Cookie")).isEmpty();
    }

    // ---- Host (8.4) ----

    @Test
    void aWrongHostGets421() throws Exception {
        String cookie = cookies.issue();
        for (String h : List.of("localhost:" + port(), "127.0.0.1:" + (port() + 1), "127.0.0.1",
                "attacker.example:" + port(), "attacker.example", "127.0.0.1:" + port() + ".attacker.example")) {
            mvc.perform(get("/health").header("Host", h).cookie(new jakarta.servlet.http.Cookie("aisdlc_ui", cookie)))
                    .andExpect(status().is(421));
        }
        mvc.perform(get("/launch").param("t", tokens.newStartToken()).header("Host", "attacker.example:" + port()))
                .andExpect(status().is(421)).andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void aRebindingNameGets421OverRealHttp() throws Exception {
        RawHttp.Response r = RawHttp.get(port(), "/health", "attacker.example:" + port(), cookies.issue());
        assertThat(r.status()).isEqualTo(421);
        assertThat(r.body()).doesNotContain("\"status\"");
        assertHeaders(r.headers());
    }

    // ---- Origin on every change (8.4) ----

    @Test
    void aChangeWithoutOriginOrWithAForeignOneGets403() throws Exception {
        String cookie = cookies.issue();
        List<Map<String, String>> refused = List.of(
                Map.of(),
                Map.of("Origin", "http://attacker.example"),
                Map.of("Origin", "null"),
                Map.of("Origin", "http://localhost:" + port()),
                Map.of("Origin", "http://127.0.0.1:" + (port() + 1)),
                Map.of("Origin", "https://" + host()),
                Map.of("Referer", "http://attacker.example/" + host()),
                Map.of("Referer", "http://127.0.0.1:" + port() + "0/x"),
                Map.of("Referer", origin() + ".attacker.example/"));
        for (Map<String, String> h : refused) {
            MockHttpServletRequestBuilder b = signedIn(post("/shutdown"), port(), cookie);
            h.forEach(b::header);
            mvc.perform(b).andExpect(status().isForbidden());
        }
        // two Origin headers, one of them ours
        mvc.perform(signedIn(post("/shutdown"), port(), cookie).header("Origin", origin(), "http://attacker.example"))
                .andExpect(status().isForbidden());
        // every method but GET
        mvc.perform(signedIn(request(HttpMethod.HEAD, "/health"), port(), cookie)).andExpect(status().isForbidden());
        mvc.perform(signedIn(request(HttpMethod.DELETE, "/health"), port(), cookie)).andExpect(status().isForbidden());
    }

    @Test
    void aChangeFromTheUisOwnPagePasses() throws Exception {
        String cookie = cookies.issue();
        // POST /shutdown without confirm=yes only asks: nothing stops
        mvc.perform(fromPage(post("/shutdown"), port(), cookie)).andExpect(status().isOk());
        mvc.perform(signedIn(post("/shutdown"), port(), cookie).header("Referer", origin() + "/r/x/"))
                .andExpect(status().isOk());
        mvc.perform(signedIn(post("/shutdown"), port(), cookie).header("Referer", origin()))
                .andExpect(status().isOk());
    }

    // ---- headers (8.4) ----

    @Test
    void everyAnswerCarriesTheHeaders() throws Exception {
        String cookie = cookies.issue();
        List<MockHttpServletResponse> answers = new ArrayList<>();
        answers.add(mvc.perform(signedInGet("/r/0123456789ab/f/order-status/test-page", port(), cookie)).andReturn()
                .getResponse()); // a page
        answers.add(mvc.perform(signedInGet("/app.js", port(), cookie)).andReturn().getResponse()); // an asset
        answers.add(mvc.perform(signedInGet("/health", port(), cookie)).andReturn().getResponse()); // JSON
        answers.add(mvc.perform(signedInGet("/notifications/stream", port(), cookie)).andReturn().getResponse()); // SSE
        answers.add(mvc.perform(get("/health").header("Host", host())).andReturn().getResponse()); // 401
        answers.add(mvc.perform(get("/health").header("Host", "x")).andReturn().getResponse()); // 421
        answers.add(mvc.perform(signedIn(post("/shutdown"), port(), cookie)).andReturn().getResponse()); // 403
        answers.add(mvc.perform(get("/launch").param("t", tokens.newStartToken()).header("Host", host())).andReturn()
                .getResponse()); // 303
        for (MockHttpServletResponse a : answers) {
            Map<String, List<String>> h = new LinkedHashMap<>();
            for (String name : a.getHeaderNames()) {
                h.put(name.toLowerCase(java.util.Locale.ROOT), a.getHeaders(name));
            }
            assertHeaders(h);
        }
    }

    @Test
    void errorPagesOverRealHttpCarryTheHeadersAndNoDetail() throws Exception {
        String cookie = cookies.issue();
        RawHttp.Response unauthorized = RawHttp.get(port(), "/health", host(), null);
        assertThat(unauthorized.status()).isEqualTo(401);
        assertHeaders(unauthorized.headers());

        RawHttp.Response notFound = RawHttp.get(port(), "/no/such/page", host(), cookie);
        assertThat(notFound.status()).isEqualTo(404);
        assertThat(notFound.body()).contains("Not found");
        // the redesign's error page (step 2): the top bar and one card, and nothing of the request
        assertThat(notFound.body()).contains("<header class=\"topbar\">", "class=\"card error-card\"", "Error 404")
                .doesNotContain("/no/such/page").doesNotContain("Settings");
        assertHeaders(notFound.headers());

        // a repo ID the UI does not show: 404, the same page
        RawHttp.Response unknownRepo = RawHttp.get(port(), "/r/000000000000/test-repo", host(), cookie);
        assertThat(unknownRepo.status()).isEqualTo(404);
        assertThat(unknownRepo.body()).contains("Not found").doesNotContain("no repo with ID");

        RawHttp.Response failure = RawHttp.get(port(), "/test-failure", host(), cookie);
        assertThat(failure.status()).isEqualTo(500);
        assertThat(failure.body()).contains("Something went wrong").doesNotContain(TestPages.FAILURE)
                .doesNotContain("IllegalStateException").doesNotContain("at aisdlc.").doesNotContain("/test-failure");
        assertHeaders(failure.headers());

        // a client that asks for JSON gets status and reason only
        RawHttp.Response json = RawHttp.get(port(), "/test-failure", host(), cookie, "application/json");
        assertThat(json.status()).isEqualTo(500);
        assertThat(json.body()).contains("\"status\":500").doesNotContain(TestPages.FAILURE)
                .doesNotContain("\"path\"").doesNotContain("\"trace\"").doesNotContain("\"message\"")
                .doesNotContain("\"exception\"");
        assertHeaders(json.headers());
    }

    private static void assertHeaders(Map<String, List<String>> h) {
        assertThat(h.get("content-security-policy")).containsExactly(SecurityHeadersFilter.CSP);
        assertThat(SecurityHeadersFilter.CSP).isEqualTo("default-src 'self'; script-src 'self'; style-src 'self'; "
                + "img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
        assertThat(h.get("x-content-type-options")).containsExactly("nosniff");
        assertThat(h.get("x-frame-options")).containsExactly("DENY");
        assertThat(h.get("referrer-policy")).containsExactly("same-origin");
        assertThat(h.get("cache-control")).containsExactly("no-store");
        assertThat(h.keySet()).noneMatch(n -> n.startsWith("access-control-"));
    }

    @Test
    void noCorsHeaderIsEverSent() throws Exception {
        String cookie = cookies.issue();
        MvcResult get = mvc.perform(signedInGet("/health", port(), cookie).header("Origin", "http://attacker.example"))
                .andExpect(status().isOk()).andReturn();
        assertThat(get.getResponse().getHeaderNames()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
        MvcResult preflight = mvc.perform(signedIn(options("/health"), port(), cookie)
                .header("Origin", "http://attacker.example").header("Access-Control-Request-Method", "POST"))
                .andReturn();
        assertThat(preflight.getResponse().getStatus()).isEqualTo(403);
        assertThat(preflight.getResponse().getHeaderNames()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
        MvcResult own = mvc.perform(fromPage(options("/health"), port(), cookie)
                .header("Access-Control-Request-Method", "POST")).andReturn();
        assertThat(own.getResponse().getHeaderNames()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
    }

    // ---- no secret in any log line (section 1) ----

    @Test
    void noSecretInAnyLogLineWithRequestLoggingAtDebug(CapturedOutput output) throws Exception {
        String token = tokens.newStartToken();
        MvcResult r = mvc.perform(get("/launch").param("t", token).header("Host", host())).andReturn();
        String setCookie = r.getResponse().getHeader("Set-Cookie");
        String value = setCookie.substring("aisdlc_ui=".length(), setCookie.indexOf(';'));
        mvc.perform(signedInGet("/health", port(), value)).andExpect(status().isOk());
        RawHttp.get(port(), "/launch?t=" + token, host(), null); // used: 401, over the real server
        RawHttp.get(port(), "/health", host(), value);
        String all = output.getAll();
        // request logging was on, so this is not an empty check
        assertThat(all).contains("\"/health\"");
        assertThat(all).doesNotContain(token).doesNotContain(value);
        assertThat(fixture.out()).doesNotContain(token).doesNotContain(value);
    }
}
