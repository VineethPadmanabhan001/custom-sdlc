package aisdlc.ui;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import aisdlc.core.Clock;
import aisdlc.core.Locations;
import aisdlc.core.UserHome;
import aisdlc.ui.security.SessionCookies;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Test support for the UI's Spring tests. Screens' tests (WP34 to WP36, WP40) may use it too.
 * <ul>
 *   <li>{@link Config}: a {@link UiContext} on a temp user home, with a {@link FakeBrowser}, a captured console, a manual
 *       clock and a recording exit. Use it as {@code @SpringBootTest(classes = {UiApplication.class, TestUi.Config.class})}.
 *       Always name the classes: the test sources hold more than one {@code @SpringBootConfiguration}.</li>
 *   <li>{@link #signedIn}, {@link #fromPage}: a MockMvc request that passes the access filter: the Host header, the
 *       cookie, and for a change the Origin.</li>
 * </ul>
 */
public final class TestUi {

    private TestUi() {
    }

    /** Everything a test may look at. */
    public static final class Fixture implements AutoCloseable {
        public final Path dir;
        public final UserHome home;
        public final Clock.Manual clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
        public final FakeBrowser browser = new FakeBrowser();
        public final List<String> exits = new CopyOnWriteArrayList<>();
        private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        public final PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);

        private Fixture(Path dir) {
            this.dir = dir;
            this.home = UserHome.of(dir.resolve("user-home"));
        }

        public static Fixture create() {
            try {
                return new Fixture(Files.createTempDirectory("aisdlc-ui-test"));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** The context: port 0, no launch repo, the browser opened (not printed). */
        public UiContext context() {
            Locations locations = Locations.of(null, null, home.root());
            UiSettings settings = UiSettings.load(locations).requireValid();
            return new UiContext(home, locations, clock, settings, 0, null, "test", false, browser, out,
                    ctx -> exits.add("exit"));
        }

        /** What went to the console so far. */
        public String out() {
            return outBytes.toString(StandardCharsets.UTF_8);
        }

        @Override
        public void close() {
            deleteTree(dir);
        }
    }

    /** The shell's context for a test, plus {@link TestPages}. */
    @TestConfiguration(proxyBeanMethods = false)
    @Import(TestPages.class)
    public static class Config {

        @Bean(destroyMethod = "close")
        Fixture uiFixture() {
            return Fixture.create();
        }

        @Bean
        UiContext uiContext(Fixture fixture) {
            return fixture.context();
        }
    }

    /** A request that passes the Host and cookie checks. */
    public static MockHttpServletRequestBuilder signedIn(MockHttpServletRequestBuilder b, int port, String cookie) {
        return b.header("Host", "127.0.0.1:" + port).cookie(new Cookie(SessionCookies.NAME, cookie));
    }

    /** A signed-in change from the UI's own page: Host, cookie and Origin. */
    public static MockHttpServletRequestBuilder fromPage(MockHttpServletRequestBuilder b, int port, String cookie) {
        return signedIn(b, port, cookie).header("Origin", "http://127.0.0.1:" + port);
    }

    public static MockHttpServletRequestBuilder signedInGet(String path, int port, String cookie) {
        return signedIn(get(path), port, cookie);
    }

    public static MockHttpServletRequestBuilder signedInPost(String path, int port, String cookie) {
        return fromPage(post(path), port, cookie);
    }

    /** Deletes a folder and everything in it; best effort. */
    public static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    // a file still open (Windows); left for the OS
                }
            });
        } catch (IOException e) {
            // left for the OS
        }
    }
}
