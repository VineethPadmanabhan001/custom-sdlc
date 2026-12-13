package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ProcessRunner;
import aisdlc.docs.Hop;
import aisdlc.docs.JavaRoute;
import aisdlc.docs.Route;
import aisdlc.probe.Fx;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import aisdlc.probe.Status;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Check 16: both routes, with a stub mirror on 127.0.0.1 (the real {@link JavaRoute} talks to it) and a fake catalogue. The
 * PowerShell route is exercised through its real class with a fake runner, so its command line is what is tested.
 */
class NetworkProbeTest {

    private HttpServer mirror;
    private final AtomicInteger mirrorStatus = new AtomicInteger(200);
    private final List<String> mirrorRequests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startMirror() throws IOException {
        mirror = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mirror.createContext("/", ex -> {
            mirrorRequests.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath());
            byte[] body = "<html>repository</html>".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html");
            ex.sendResponseHeaders(mirrorStatus.get(), body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        mirror.start();
    }

    @AfterEach
    void stopMirror() {
        mirror.stop(0);
    }

    private URI mirrorUrl() {
        return URI.create("http://127.0.0.1:" + mirror.getAddress().getPort() + "/repository/maven-public/");
    }

    /** Pages by host; a host not listed throws. */
    private static final class Catalogue implements Route {
        final Map<String, Hop> pages = new java.util.LinkedHashMap<>();
        final List<String> requested = new CopyOnWriteArrayList<>();
        IOException failure;
        private final JavaRoute real = new JavaRoute(5);

        Catalogue html(String host) {
            pages.put(host, new Hop(200, null, "text/html; charset=utf-8",
                    "<html><body><h1>Guide</h1><p>Some readable text.</p></body></html>".getBytes(StandardCharsets.UTF_8), false));
            return this;
        }

        @Override
        public Hop get(URI uri, int max) throws IOException {
            if ("127.0.0.1".equals(uri.getHost())) {
                return real.get(uri, max);
            }
            requested.add("GET " + uri);
            if (failure != null) {
                throw failure;
            }
            Hop h = pages.get(uri.getHost());
            if (h == null) {
                throw new IOException("no page for " + uri.getHost());
            }
            return h;
        }
    }

    private Catalogue allReadable() {
        return new Catalogue().html("docs.one-fixture.test").html("docs.two-fixture.test").html("data.three-fixture.test");
    }

    private Fx fx(Path tmp, Route java) {
        Fx fx = new Fx(tmp);
        fx.writeMirror(mirrorUrl().toString());
        fx.javaRoute = java;
        return fx;
    }

    // ---- the Java route ----

    @Test
    void whenJavaReachesTheMirrorAndThePagesTheRouteIsJava(@TempDir Path tmp) {
        Catalogue cat = allReadable();
        Fx fx = fx(tmp, cat);

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.status()).as(o.evidence()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(Map.entry("network.route", "java"));
        assertThat(o.evidence()).contains("java route: mirror answered HTTP 200; 3 of 3 catalogue pages readable");
        assertThat(mirrorRequests).containsExactly("GET /repository/maven-public/");
        // every catalogue site is tried, the groups the repo has not enabled included, each by its allow-list URL
        assertThat(cat.requested).containsExactly("GET https://docs.one-fixture.test/", "GET https://docs.two-fixture.test/guide/",
                "GET https://data.three-fixture.test/");
        assertThat(fx.runner.callsWith("powershell.exe")).isEmpty();
    }

    @Test
    void theResultNamesNoHostNotTheMirrorNorTheSites(@TempDir Path tmp) {
        Catalogue cat = allReadable();
        cat.pages.remove("docs.two-fixture.test");
        Fx fx = fx(tmp, cat);

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.evidence()).contains("unreadable: core[2] (IOException)").doesNotContain("fixture").doesNotContain("127.0.0.1")
                .doesNotContain("http");
    }

    @Test
    void aMirrorThatAsksForALoginStillCountsAsReached(@TempDir Path tmp) {
        mirrorStatus.set(401);
        Fx fx = fx(tmp, allReadable());

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.settings()).containsEntry("network.route", "java");
        assertThat(o.evidence()).contains("mirror answered HTTP 401 (it asks for a login; Maven sends the credentials of settings.xml)");
    }

    @Test
    void aSiteWithNoReadableTextIsListedButTheRouteStaysJava(@TempDir Path tmp) {
        Catalogue cat = allReadable();
        cat.pages.put("docs.two-fixture.test", new Hop(404, null, "text/html", null, false));
        cat.pages.put("data.three-fixture.test", new Hop(200, null, "application/pdf", new byte[] {1}, false));
        Fx fx = fx(tmp, cat);

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsEntry("network.route", "java");
        assertThat(o.evidence()).contains("1 of 3 catalogue pages readable").contains("core[2] (HTTP 404)")
                .contains("data[1] (refused: content type 'application/pdf' is not text)");
    }

    @Test
    void aRedirectOutsideTheAllowListIsSaidSoWithoutTheTarget(@TempDir Path tmp) {
        Catalogue cat = allReadable();
        cat.pages.put("docs.one-fixture.test", new Hop(302, "https://login.elsewhere-fixture.test/sso", null, null, false));
        Fx fx = fx(tmp, cat);

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.evidence()).contains("core[1] (redirect outside the allow list)").doesNotContain("elsewhere");
        assertThat(cat.requested).noneMatch(r -> r.contains("elsewhere"));
    }

    @Test
    void withNoMirrorInSettingsXmlThePagesDecide(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.javaRoute = allReadable();

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.settings()).containsEntry("network.route", "java");
        assertThat(o.evidence()).contains("not configured (no mirror with mirrorOf * in settings.xml), so not tried");
    }

    // ---- the PowerShell route ----

    /** A fake PowerShell: answers each hop as the script would, and writes the body file for a 200. */
    private static void powershellServes(Fx fx, int status, String type, boolean text) {
        Pattern body = Pattern.compile("WriteAllBytes\\('([^']+)'");
        fx.runner.on(c -> c.get(0).equals("powershell.exe") && c.size() > 4 && c.get(4).contains("Invoke-WebRequest"), r -> {
            Matcher m = body.matcher(r.command().get(4));
            if (text && m.find()) {
                try {
                    Files.writeString(Path.of(m.group(1)), "<html><body><p>readable</p></body></html>");
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
            return ProcessRunner.Result.of(0, "AISDLC-STATUS " + status + "\nAISDLC-TYPE " + type + "\n");
        });
    }

    @Test
    void whenJavaFailsThePowerShellRouteIsTriedAndPicked(@TempDir Path tmp) {
        Catalogue cat = allReadable();
        cat.failure = new IOException("proxy sign-in needed");
        Fx fx = fx(tmp, cat);
        mirrorStatus.set(407);
        powershellServes(fx, 200, "text/html", true);

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.status()).as(o.evidence()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(Map.entry("network.route", "powershell"));
        assertThat(o.evidence()).contains("java route: mirror failed with HTTP 407").contains("powershell route: mirror answered HTTP 200")
                .contains("3 of 3 catalogue pages readable").contains("the jar fetches through PowerShell 5.1");
        // the command line of the route: inline, default credentials, no redirects followed by PowerShell, GET only
        List<ProcessRunner.Request> ps = fx.runner.callsWith("powershell.exe");
        assertThat(ps).hasSize(4);
        for (ProcessRunner.Request r : ps) {
            List<String> cmd = r.command();
            assertThat(cmd.subList(0, 4)).containsExactly("powershell.exe", "-NoProfile", "-NonInteractive", "-Command");
            assertThat(cmd.get(4)).contains("Invoke-WebRequest").contains("-UseBasicParsing").contains("-UseDefaultCredentials")
                    .contains("-MaximumRedirection 0").contains("-Method Get");
            assertThat(cmd).noneMatch(a -> a.endsWith(".ps1"));
        }
    }

    @Test
    void whenNeitherRouteWorksNothingIsSetAndBothAreReported(@TempDir Path tmp) {
        Catalogue cat = allReadable();
        cat.failure = new java.net.UnknownHostException("blocked");
        Fx fx = fx(tmp, cat);
        mirrorStatus.set(407);
        fx.runner.on(c -> c.get(0).equals("powershell.exe"), ProcessRunner.Result.of(3, "AISDLC-ERROR no response\n"));

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("java route:").contains("powershell route:").contains("Neither route works")
                .contains("UnknownHostException").doesNotContain("blocked");
    }

    @Test
    void aRouteThatGetsNoPageInARowIsAbandonedEarly(@TempDir Path tmp) {
        Catalogue cat = new Catalogue();
        cat.failure = new IOException("timed out");
        Fx fx = new Fx(tmp);
        fx.javaRoute = cat;
        fx.tuning = new aisdlc.probe.Tuning(2, 5, 5, 1, 2);
        fx.runner.on(c -> c.get(0).equals("powershell.exe"), ProcessRunner.Result.notStarted("not found"));

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(cat.requested).hasSize(2);
        assertThat(o.evidence()).contains("stopped early: no page in a row");
    }

    // ---- logs, web tools ----

    @Test
    void theDocsLogsStayInTheRunFolder(@TempDir Path tmp) throws IOException {
        Fx fx = fx(tmp, allReadable());
        ProbeContext ctx = fx.ctx();

        new NetworkProbe().run(ctx);

        assertThat(ctx.runDir().resolve("logs/docs-java.jsonl")).exists();
        assertThat(Files.readAllLines(ctx.runDir().resolve("logs/docs-java.jsonl"))).hasSize(3);
        assertThat(fx.work.resolve(".aisdlc")).doesNotExist();
    }

    @Test
    void theWebToolNamesAreComparedWithTheGuardsList(@TempDir Path tmp) {
        Fx fx = fx(tmp, allReadable());
        fx.runner.onArgs(ProcessRunner.Result.of(1, "error: unknown tool 'no_such_tool'\nDisabled tools: create, edit, view, web_fetch,"
                + " fetch_copilot_cli_documentation, github-mcp-server-get_commit, github-mcp-server-search_code\n"), "--available-tools");

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("The CLI names 4 web tools, all covered by guards.webTools");
        assertThat(fx.runner.callsWith("--available-tools").get(0).command())
                .containsExactly("copilot", "--no-auto-update", "--available-tools", "no_such_tool");
    }

    @Test
    void aWebToolTheGuardDoesNotKnowFailsTheCheckButTheRouteIsStillSet(@TempDir Path tmp) {
        Fx fx = fx(tmp, allReadable());
        fx.runner.onArgs(ProcessRunner.Result.of(1, "Disabled tools: create, web_fetch, web_scrape_fixture, view\n"), "--available-tools");

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).containsEntry("network.route", "java");
        assertThat(o.evidence()).contains("Web tools the guard does not know: web_scrape_fixture").contains("guards.webTools");
    }

    @Test
    void anAnswerWithoutAToolListIsSaidNotGuessed(@TempDir Path tmp) {
        Fx fx = fx(tmp, allReadable());
        fx.runner.onArgs(ProcessRunner.Result.of(1, "error: something else\n"), "--available-tools");

        Outcome o = new NetworkProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("Web tool names not read").contains("VDI notes C3");
    }

    @Test
    void theToolNamesAreReadFromTheTextAfterDisabledTools() {
        Set<String> names = NetworkProbe.webToolNames("You can search for help.\nDisabled tools: create, edit, web_fetch, search_x_y,"
                + " github-mcp-server-issue_read, read_powershell, fetch_copilot_cli_documentation");

        assertThat(names).containsExactly("web_fetch", "search_x_y", "github-mcp-server-issue_read", "fetch_copilot_cli_documentation");
        assertThat(NetworkProbe.webToolNames("nothing here")).isNull();
        assertThat(NetworkProbe.covers("github-mcp-server-*", "github-mcp-server-get_commit")).isTrue();
        assertThat(NetworkProbe.covers("web_fetch", "web_fetch_2")).isFalse();
    }

}
