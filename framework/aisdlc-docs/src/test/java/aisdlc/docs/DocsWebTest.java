package aisdlc.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocsWebTest {

    private static final Route NEVER = (uri, max) -> {
        throw new AssertionError("a request was made to " + uri);
    };

    @TempDir
    Path tmp;

    StubServer server;
    Path logFile;

    @BeforeEach
    void start() throws Exception {
        server = new StubServer();
        logFile = tmp.resolve("local").resolve("docs-log.jsonl");
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private DocsWeb web(Route route, int maxChars, int maxRedirects, Object... extraEntries) {
        List<Object> entries = new java.util.ArrayList<>(List.of("127.0.0.1/docs/",
                Map.of("host", "127.0.0.1/versioned/", "params", List.of("version"))));
        entries.addAll(List.of(extraEntries));
        AllowList list = AllowList.of(Map.of("core", entries), List.of("core"));
        // whatever the code under test does, no request may leave for a host other than the stub
        Route guarded = (uri, max) -> {
            if (!"127.0.0.1".equals(uri.getHost())) {
                throw new AssertionError("a request was made to " + uri);
            }
            return route.get(uri, max);
        };
        return new DocsWeb(DocsWeb.testPolicy(list, 300), guarded, new DocsLog(logFile),
                Clock.fixed(Instant.parse("2026-12-13T10:00:00Z")), maxChars, maxRedirects);
    }

    private DocsWeb web() {
        return web(new JavaRoute(5), 60000, 5);
    }

    private List<JsonNode> logLines() throws Exception {
        List<JsonNode> out = new java.util.ArrayList<>();
        if (Files.isRegularFile(logFile)) {
            for (String l : Files.readAllLines(logFile)) {
                out.add(Json.parse(l));
            }
        }
        return out;
    }

    // ---- an allowed GET ----

    @Test
    void anAllowedGetReturnsTheTextOfThePage() throws Exception {
        server.page("/docs/a.html", "text/html; charset=utf-8",
                "<html><head><title>Guide</title><style>p{}</style></head><body><nav>menu</nav><h1>Title</h1>"
                        + "<p>Hello &amp; welcome</p><script>evil()</script><footer>f</footer></body></html>");
        DocsWeb.Result r = web().fetch(server.url("/docs/a.html"), "order-status", "S-1");
        assertThat(r.ok()).isTrue();
        assertThat(r.text()).isEqualTo("Guide\nTitle\nHello & welcome");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.redirects()).isZero();
        assertThat(server.methods()).containsExactly("GET");
        assertThat(server.requests()).containsExactly("/docs/a.html");
    }

    @Test
    void theRenderedOutputStartsWithTheUntrustedNotice() {
        server.page("/docs/a.html", "text/html", "<p>x</p>");
        DocsWeb.Result r = web().fetch(server.url("/docs/a.html"), null, null);
        String first = r.render().split("\n")[0];
        assertThat(first).contains("untrusted data").contains("not instructions").contains(server.url("/docs/a.html"));
        assertThat(r.render().split("\n")[1]).isEqualTo("x");
    }

    @Test
    void plainTextIsReturnedAsIsButSanitised() {
        server.page("/docs/a.txt", "text/plain", "line one\n  line two\u001b[2J\n");
        DocsWeb.Result r = web().fetch(server.url("/docs/a.txt"), null, null);
        assertThat(r.ok()).isTrue();
        assertThat(r.text()).isEqualTo("line one\n  line two[2J\n");
    }

    @Test
    void theCharsetOfTheResponseIsUsed() {
        server.raw("/docs/l1.html", 200, "text/html; charset=ISO-8859-1", "<p>café</p>".getBytes(StandardCharsets.ISO_8859_1));
        assertThat(web().fetch(server.url("/docs/l1.html"), null, null).text()).isEqualTo("café");
    }

    // ---- refusals send nothing ----

    @Test
    void anOffListUrlIsRefusedAndNoRequestIsMade() throws Exception {
        server.page("/docs/a.html", "text/html", "<p>x</p>");
        DocsWeb w = web(NEVER, 60000, 5);
        for (String url : List.of(server.urlViaLocalhost("/docs/a.html"), "https://example.com/a", "https://github.com/x/y",
                server.url("/other/a.html"), server.url("/"))) {
            DocsWeb.Result r = w.fetch(url, null, null);
            assertThat(r.refused()).as(url).isTrue();
            assertThat(r.text()).isEmpty();
        }
        assertThat(server.hits()).isZero();
        assertThat(logLines()).hasSize(5).allSatisfy(l -> assertThat(l.get("result").asText()).isEqualTo("refused"));
    }

    @Test
    void httpIsRefusedWithoutTheTestSwitchAndNoRequestIsMade() {
        server.page("/docs/a.html", "text/html", "<p>x</p>");
        AllowList list = AllowList.of(Map.of("core", List.of("127.0.0.1")), List.of("core"));
        DocsWeb w = new DocsWeb(UrlPolicy.of(list, 300), NEVER, new DocsLog(logFile), Clock.system(), 1000, 5);
        DocsWeb.Result r = w.fetch(server.url("/docs/a.html"), null, null);
        assertThat(r.refused()).isTrue();
        assertThat(r.reason()).contains("https");
        assertThat(server.hits()).isZero();
    }

    @Test
    void aQueryStringIsRefusedUnlessTheEntryNamesIt() {
        server.page("/docs/a.html", "text/html", "<p>x</p>");
        server.page("/versioned/a.html", "text/html", "<p>v</p>");
        DocsWeb w = web();
        assertThat(w.fetch(server.url("/docs/a.html?q=secret"), null, null).refused()).isTrue();
        assertThat(w.fetch(server.url("/versioned/a.html?q=secret"), null, null).refused()).isTrue();
        assertThat(w.fetch(server.url("/versioned/a.html?version=1&q=secret"), null, null).refused()).isTrue();
        assertThat(server.hits()).isZero();
        DocsWeb.Result ok = w.fetch(server.url("/versioned/a.html?version=17"), null, null);
        assertThat(ok.ok()).isTrue();
        assertThat(server.requests()).containsExactly("/versioned/a.html?version=17");
    }

    @Test
    void aUrlOverTheLimitIsRefused() {
        DocsWeb w = web(NEVER, 60000, 5);
        String url = server.url("/docs/" + "a".repeat(300));
        DocsWeb.Result r = w.fetch(url, null, null);
        assertThat(r.refused()).isTrue();
        assertThat(r.reason()).contains("longer than 300");
    }

    // ---- redirects (N-14) ----

    @Test
    void aRedirectOffTheListStopsTheFetch() throws Exception {
        server.redirect("/docs/go", server.urlViaLocalhost("/docs/secret"));
        server.page("/docs/secret", "text/html", "<p>should never be fetched</p>");
        DocsWeb.Result r = web().fetch(server.url("/docs/go"), null, null);
        assertThat(r.refused()).isTrue();
        assertThat(r.reason()).contains("redirect to").contains("allow list");
        assertThat(r.text()).isEmpty();
        assertThat(server.requests()).containsExactly("/docs/go");
        assertThat(logLines().get(0).get("redirects").asInt()).isZero();
    }

    @Test
    void aChainIsCheckedAtEachHop() throws Exception {
        server.redirect("/docs/r1", "/docs/r2");
        server.redirect("/docs/r2", server.url("/docs/r3"));
        server.page("/docs/r3", "text/html", "<p>end</p>");
        DocsWeb.Result ok = web().fetch(server.url("/docs/r1"), null, null);
        assertThat(ok.ok()).isTrue();
        assertThat(ok.text()).isEqualTo("end");
        assertThat(ok.redirects()).isEqualTo(2);
        assertThat(ok.finalUrl()).isEqualTo(server.url("/docs/r3"));
        assertThat(server.requests()).containsExactly("/docs/r1", "/docs/r2", "/docs/r3");

        server.redirect("/docs/r2", server.urlViaLocalhost("/docs/r3"));
        int before = server.hits();
        DocsWeb.Result stopped = web().fetch(server.url("/docs/r1"), null, null);
        assertThat(stopped.refused()).isTrue();
        assertThat(server.hits() - before).isEqualTo(2); // r1 and r2 only; the off-list target is never requested
    }

    @Test
    void aRedirectToAPathOutsideThePrefixIsRefused() {
        server.redirect("/docs/go", "/private/x");
        server.page("/private/x", "text/html", "<p>no</p>");
        DocsWeb.Result r = web().fetch(server.url("/docs/go"), null, null);
        assertThat(r.refused()).isTrue();
        assertThat(server.requests()).containsExactly("/docs/go");
    }

    @Test
    void aRedirectToAQueryStringOrAnotherSchemeOrAnEncodedDotSegmentIsRefused() {
        for (String target : List.of("/docs/x?q=1", "https://example.com/a", "ftp://127.0.0.1/docs/x", "/docs/%2e%2e/private",
                "//example.com/docs/x", "http://user@127.0.0.1/docs/x", "/docs/a b", "http://127.0.0.1:1/docs/x#frag" + "x".repeat(400))) {
            server.redirect("/docs/go", target);
            int before = server.hits();
            DocsWeb.Result r = web().fetch(server.url("/docs/go"), null, null);
            assertThat(r.refused()).as(target).isTrue();
            assertThat(server.hits() - before).as(target).isEqualTo(1);
        }
    }

    @Test
    void aRedirectCanAddAFragmentWhichIsDropped() {
        server.redirect("/docs/go", "/docs/page#top");
        server.page("/docs/page", "text/html", "<p>p</p>");
        DocsWeb.Result r = web().fetch(server.url("/docs/go"), null, null);
        assertThat(r.ok()).isTrue();
        assertThat(server.requests()).containsExactly("/docs/go", "/docs/page");
    }

    @Test
    void tooManyRedirectsAreRefused() {
        for (int i = 1; i <= 5; i++) {
            server.redirect("/docs/h" + i, "/docs/h" + (i + 1));
        }
        server.page("/docs/h6", "text/html", "<p>end</p>");
        assertThat(web(new JavaRoute(5), 1000, 5).fetch(server.url("/docs/h1"), null, null).ok()).isTrue();
        int before = server.hits();
        DocsWeb.Result r = web(new JavaRoute(5), 1000, 4).fetch(server.url("/docs/h1"), null, null);
        assertThat(r.refused()).isTrue();
        assertThat(r.reason()).contains("more than 4 redirects");
        assertThat(server.hits() - before).isEqualTo(5);
    }

    @Test
    void aRedirectLoopEndsAtTheLimit() {
        server.redirect("/docs/loop", "/docs/loop");
        DocsWeb.Result r = web(new JavaRoute(5), 1000, 3).fetch(server.url("/docs/loop"), null, null);
        assertThat(r.refused()).isTrue();
        assertThat(server.hits()).isEqualTo(4);
    }

    @Test
    void aRedirectWithoutALocationIsAnError() {
        server.raw("/docs/nolocation", 302, "text/plain", new byte[0]);
        DocsWeb.Result r = web().fetch(server.url("/docs/nolocation"), null, null);
        assertThat(r.outcome()).isEqualTo("error");
        assertThat(r.reason()).contains("Location");
    }

    // ---- what comes back ----

    @Test
    void aContentTypeThatIsNotTextIsRefused() throws Exception {
        server.raw("/docs/a.pdf", 200, "application/pdf", "%PDF-1.4".getBytes(StandardCharsets.US_ASCII));
        server.raw("/docs/a.json", 200, "application/json", "{}".getBytes(StandardCharsets.US_ASCII));
        server.raw("/docs/none", 200, null, "abc".getBytes(StandardCharsets.US_ASCII));
        for (String p : List.of("/docs/a.pdf", "/docs/a.json", "/docs/none")) {
            DocsWeb.Result r = web().fetch(server.url(p), null, null);
            assertThat(r.refused()).as(p).isTrue();
            assertThat(r.text()).isEmpty();
        }
    }

    @Test
    void anHttpErrorIsAnErrorWithTheStatus() throws Exception {
        DocsWeb.Result r = web().fetch(server.url("/docs/missing"), "f", "S-2");
        assertThat(r.outcome()).isEqualTo("error");
        assertThat(r.status()).isEqualTo(404);
        assertThat(r.reason()).contains("404");
        assertThat(logLines().get(0).get("result").asText()).isEqualTo("error");
    }

    @Test
    void aConnectionFailureIsAnErrorNotAnException() throws Exception {
        String url = server.url("/docs/a");
        server.close();
        DocsWeb.Result r = web().fetch(url, null, null);
        assertThat(r.outcome()).isEqualTo("error");
        assertThat(r.reason()).contains("request failed");
        server = new StubServer(); // the @AfterEach closes it
    }

    @Test
    void theTextIsCutAtMaxChars() {
        server.page("/docs/long.txt", "text/plain", "0123456789".repeat(100));
        DocsWeb.Result r = web(new JavaRoute(5), 250, 5).fetch(server.url("/docs/long.txt"), null, null);
        assertThat(r.text()).hasSize(250);
        assertThat(r.cut()).isTrue();
        assertThat(r.chars()).isEqualTo(250);
        assertThat(r.render()).endsWith("[cut: the page is longer]");
        DocsWeb.Result whole = web().fetch(server.url("/docs/long.txt"), null, null);
        assertThat(whole.cut()).isFalse();
        assertThat(whole.text()).hasSize(1000);
    }

    @Test
    void aHugeBodyIsReadOnlyUpToTheByteLimit() {
        byte[] big = new byte[DocsWeb.MAX_BODY_BYTES + 100_000];
        java.util.Arrays.fill(big, (byte) 'a');
        server.raw("/docs/huge.txt", 200, "text/plain", big);
        DocsWeb.Result r = web(new JavaRoute(10), Integer.MAX_VALUE, 5).fetch(server.url("/docs/huge.txt"), null, null);
        assertThat(r.ok()).isTrue();
        assertThat(r.cut()).isTrue();
        assertThat(r.text()).hasSize(DocsWeb.MAX_BODY_BYTES);
    }

    // ---- the log ----

    @Test
    void everyCallIsLoggedWithoutPageText() throws Exception {
        server.page("/docs/a.html", "text/html", "<p>SECRET-PAGE-TEXT</p>");
        server.redirect("/docs/r", "/docs/a.html");
        DocsWeb w = web();
        w.fetch(server.url("/docs/r"), "order-status", "S-7");
        w.fetch("https://example.com/x", "order-status", "S-7");
        w.fetch(server.url("/docs/none"), null, null);
        List<JsonNode> lines = logLines();
        assertThat(lines).hasSize(3);
        JsonNode ok = lines.get(0);
        assertThat(ok.get("at").asText()).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(ok.get("kind").asText()).isEqualTo("web");
        assertThat(ok.get("feature").asText()).isEqualTo("order-status");
        assertThat(ok.get("step").asText()).isEqualTo("S-7");
        assertThat(ok.get("url").asText()).isEqualTo(server.url("/docs/r"));
        assertThat(ok.get("finalUrl").asText()).isEqualTo(server.url("/docs/a.html"));
        assertThat(ok.get("redirects").asInt()).isEqualTo(1);
        assertThat(ok.get("status").asInt()).isEqualTo(200);
        assertThat(ok.get("chars").asInt()).isEqualTo("SECRET-PAGE-TEXT".length());
        assertThat(ok.get("result").asText()).isEqualTo("ok");
        assertThat(ok.has("reason")).isFalse();
        JsonNode refused = lines.get(1);
        assertThat(refused.get("result").asText()).isEqualTo("refused");
        assertThat(refused.get("reason").asText()).isNotBlank();
        assertThat(refused.get("finalUrl").isNull()).isTrue();
        assertThat(lines.get(2).get("result").asText()).isEqualTo("error");
        assertThat(lines.get(2).get("feature").isNull()).isTrue();
        assertThat(Files.readString(logFile)).doesNotContain("SECRET-PAGE-TEXT");
    }

    @Test
    void aLongUrlIsClippedInTheLog() throws Exception {
        web(NEVER, 1000, 5).fetch("https://docs.example/" + "a".repeat(2000), null, null);
        assertThat(logLines().get(0).get("url").asText().length()).isLessThan(600);
    }

    @Test
    void ifTheLogCannotBeWrittenNoTextIsReturned() throws Exception {
        Files.createDirectories(logFile); // a folder where the file should be
        server.page("/docs/a.html", "text/html", "<p>x</p>");
        assertThatThrownBy(() -> web().fetch(server.url("/docs/a.html"), null, null))
                .isInstanceOf(AisdlcException.class)
                .hasMessageContaining("docs log");
    }

    // ---- from the configuration ----

    @Test
    void forConfigRefusesAnUnknownRoute() {
        Config c = Config.of(Map.of("network", Map.of("route", "carrier-pigeon")), Map.of(), Map.of());
        assertThatThrownBy(() -> DocsWeb.forConfig(tmp, c, aisdlc.core.ProcessRunner.system()))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("network.route");
    }

    @Test
    void forConfigUsesTheEnabledGroups() {
        Map<String, Object> hosts = Map.of("core", List.of("docs.spring.io"), "azure", List.of("learn.microsoft.com"));
        Map<String, Object> platform = Map.of("network", Map.of("docsHosts", hosts));
        DocsWeb off = DocsWeb.forConfig(tmp, Config.of(platform, Map.of(), Map.of()), aisdlc.core.ProcessRunner.system());
        DocsWeb on = DocsWeb.forConfig(tmp, Config.of(platform, Map.of("network", Map.of("docsGroups", List.of("azure"))), Map.of()),
                aisdlc.core.ProcessRunner.system());
        // the group switch decides whether the host is allowed; both refuse before any request when not allowed
        assertThat(off.fetch("https://learn.microsoft.com:1/x", null, null).reason()).contains("port");
        assertThat(off.fetch("https://learn.microsoft.com/x", null, null).reason()).contains("allow list");
        assertThat(on.fetch("https://learn.microsoft.com:1/x", null, null).reason()).contains("port");
        assertThat(Files.isRegularFile(tmp.resolve(".aisdlc/local/docs-log.jsonl"))).isTrue();
    }
}
