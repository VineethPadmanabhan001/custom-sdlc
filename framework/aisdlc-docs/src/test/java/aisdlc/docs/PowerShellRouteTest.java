package aisdlc.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.Clock;
import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PowerShellRouteTest {

    @TempDir
    Path tmp;

    private static final Pattern BODY_FILE = Pattern.compile("WriteAllBytes\\('((?:[^']|'')*)',");
    private static final Pattern URL = Pattern.compile("-Uri '((?:[^']|'')*)'");

    // ---- the command line ----

    @Test
    void theCommandLineIsAnInlineInvokeWebRequestWithTheSwitchesOfTheSpec() {
        List<String> cmd = PowerShellRoute.commandLine(URI.create("https://docs.spring.io/a/b.html"), tmp.resolve("b"), 20);
        assertThat(cmd.subList(0, 4)).containsExactly("powershell.exe", "-NoProfile", "-NonInteractive", "-Command");
        assertThat(cmd).hasSize(5);
        String script = cmd.get(4);
        assertThat(script).contains("Invoke-WebRequest -Uri 'https://docs.spring.io/a/b.html'")
                .contains("-UseBasicParsing")
                .contains("-UseDefaultCredentials")
                .contains("-MaximumRedirection 0")
                .contains("-Method Get")
                .contains("-TimeoutSec 20");
    }

    @Test
    void thereIsNoScriptFileAndNoDoubleQuote() {
        List<String> cmd = PowerShellRoute.commandLine(URI.create("https://docs.spring.io/a"), tmp.resolve("b"), 20);
        assertThat(String.join(" ", cmd)).doesNotContain(".ps1").doesNotContain("-File").doesNotContain("-ExecutionPolicy");
        assertThat(cmd.get(4)).doesNotContain("\"");
    }

    @Test
    void thereIsExactlyOneRequestAndNoOtherMethod() {
        String script = PowerShellRoute.script("https://docs.spring.io/a", "b", 20);
        assertThat(script.split("Invoke-WebRequest", -1)).hasSize(2);
        assertThat(script).doesNotContain("-Method Post").doesNotContain("-Method Put").doesNotContain("-Body")
                .doesNotContain("-OutFile").doesNotContain("Invoke-RestMethod").doesNotContain("Start-BitsTransfer");
    }

    @Test
    void aSingleQuoteInTheUrlCannotEndTheString() {
        List<String> cmd = PowerShellRoute.commandLine(URI.create("https://docs.spring.io/a'b;calc"), tmp.resolve("b"), 20);
        Matcher m = URL.matcher(cmd.get(4));
        assertThat(m.find()).isTrue();
        assertThat(m.group(1)).isEqualTo("https://docs.spring.io/a''b;calc");
        // the whole quoted URL is consumed by one string literal: no stray quote follows
        assertThat(cmd.get(4)).contains("'https://docs.spring.io/a''b;calc' -UseBasicParsing");
    }

    // ---- reading what the script prints ----

    private static final class Fake implements ProcessRunner {
        final List<String> urls = new ArrayList<>();
        final List<Request> requests = new ArrayList<>();
        final Function<String, String[]> serve; // url -> {status, location|null, type|null, body|null}

        Fake(Function<String, String[]> serve) {
            this.serve = serve;
        }

        @Override
        public Result run(Request request) {
            requests.add(request);
            String script = request.command().get(request.command().size() - 1);
            Matcher u = URL.matcher(script);
            assertThat(u.find()).isTrue();
            String url = u.group(1).replace("''", "'");
            urls.add(url);
            String[] r = serve.apply(url);
            StringBuilder out = new StringBuilder();
            if (r == null) {
                return Result.of(3, "AISDLC-ERROR The remote name could not be resolved");
            }
            if (r[3] != null) {
                Matcher b = BODY_FILE.matcher(script);
                assertThat(b.find()).isTrue();
                try {
                    Files.write(Path.of(b.group(1)), r[3].getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
            out.append("some noise line\n").append("AISDLC-STATUS ").append(r[0]).append("\n");
            if (r[1] != null) {
                out.append("AISDLC-LOCATION ").append(r[1]).append("\n");
            }
            if (r[2] != null) {
                out.append("AISDLC-TYPE ").append(r[2]).append("\n");
            }
            return Result.of(0, out.toString());
        }
    }

    @Test
    void aTextPageIsReadFromTheBodyFile() throws Exception {
        Fake fake = new Fake(u -> new String[] {"200", null, "text/html; charset=utf-8", "<p>hi</p>"});
        PowerShellRoute route = new PowerShellRoute(fake, 20, tmp);
        Hop hop = route.get(URI.create("https://docs.spring.io/a"), 1000);
        assertThat(hop.status()).isEqualTo(200);
        assertThat(hop.contentType()).isEqualTo("text/html; charset=utf-8");
        assertThat(new String(hop.body(), StandardCharsets.UTF_8)).isEqualTo("<p>hi</p>");
        assertThat(hop.bodyCut()).isFalse();
        // each run has a timeout and keeps stderr apart
        assertThat(fake.requests.get(0).timeout()).isPositive();
        assertThat(fake.requests.get(0).mergeStderr()).isFalse();
    }

    @Test
    void theBodyIsReadOnlyUpToTheLimit() throws Exception {
        Fake fake = new Fake(u -> new String[] {"200", null, "text/plain", "0123456789"});
        Hop hop = new PowerShellRoute(fake, 20, tmp).get(URI.create("https://docs.spring.io/a"), 4);
        assertThat(new String(hop.body(), StandardCharsets.UTF_8)).isEqualTo("0123");
        assertThat(hop.bodyCut()).isTrue();
    }

    @Test
    void aRedirectCarriesItsLocationAndNoBody() throws Exception {
        Fake fake = new Fake(u -> new String[] {"302", "/b", null, null});
        Hop hop = new PowerShellRoute(fake, 20, tmp).get(URI.create("https://docs.spring.io/a"), 1000);
        assertThat(hop.redirect()).isTrue();
        assertThat(hop.location()).isEqualTo("/b");
        assertThat(hop.body()).isEmpty();
    }

    @Test
    void aFailureOfThePowerShellCallIsAnIoException() {
        PowerShellRoute failing = new PowerShellRoute(new Fake(u -> null), 20, tmp);
        assertThatThrownBy(() -> failing.get(URI.create("https://docs.spring.io/a"), 100))
                .isInstanceOf(IOException.class).hasMessageContaining("could not be resolved");
        PowerShellRoute missing = new PowerShellRoute(r -> ProcessRunner.Result.notStarted("no such program"), 20, tmp);
        assertThatThrownBy(() -> missing.get(URI.create("https://docs.spring.io/a"), 100))
                .isInstanceOf(IOException.class).hasMessageContaining("could not be started");
        PowerShellRoute slow = new PowerShellRoute(r -> ProcessRunner.Result.timeout(""), 20, tmp);
        assertThatThrownBy(() -> slow.get(URI.create("https://docs.spring.io/a"), 100))
                .isInstanceOf(IOException.class).hasMessageContaining("in time");
        PowerShellRoute silent = new PowerShellRoute(r -> ProcessRunner.Result.of(0, "nothing useful"), 20, tmp);
        assertThatThrownBy(() -> silent.get(URI.create("https://docs.spring.io/a"), 100))
                .isInstanceOf(IOException.class).hasMessageContaining("no status");
    }

    // ---- the jar checks every hop of this route too ----

    private DocsWeb web(Fake fake) {
        AllowList list = AllowList.of(Map.of("core", List.of("docs.spring.io")), List.of("core"));
        return new DocsWeb(UrlPolicy.of(list, 300), new PowerShellRoute(fake, 20, tmp),
                new DocsLog(tmp.resolve("log.jsonl")), Clock.fixed(Instant.parse("2026-12-13T10:00:00Z")), 1000, 5);
    }

    @Test
    void everyHopIsCheckedBeforeItIsRequested() {
        Fake fake = new Fake(u -> switch (u) {
            case "https://docs.spring.io/a" -> new String[] {"301", "https://docs.spring.io/b", null, null};
            case "https://docs.spring.io/b" -> new String[] {"302", "https://example.com/evil", null, null};
            default -> new String[] {"200", null, "text/plain", "must not be read"};
        });
        DocsWeb.Result r = web(fake).fetch("https://docs.spring.io/a", null, null);
        assertThat(r.refused()).isTrue();
        assertThat(fake.urls).containsExactly("https://docs.spring.io/a", "https://docs.spring.io/b");
    }

    @Test
    void anOffListUrlStartsNoPowerShell() {
        Fake fake = new Fake(u -> new String[] {"200", null, "text/plain", "x"});
        assertThat(web(fake).fetch("https://example.com/a", null, null).refused()).isTrue();
        assertThat(web(fake).fetch("https://docs.spring.io/a?q=1", null, null).refused()).isTrue();
        assertThat(web(fake).fetch("http://docs.spring.io/a", null, null).refused()).isTrue();
        assertThat(fake.requests).isEmpty();
    }

    @Test
    void aPageThroughThePowerShellRouteBecomesText() {
        Fake fake = new Fake(u -> new String[] {"200", null, "text/html", "<nav>x</nav><p>body &amp; soul</p>"});
        DocsWeb.Result r = web(fake).fetch("https://docs.spring.io/a", null, null);
        assertThat(r.ok()).isTrue();
        assertThat(r.text()).isEqualTo("body & soul");
    }
}
