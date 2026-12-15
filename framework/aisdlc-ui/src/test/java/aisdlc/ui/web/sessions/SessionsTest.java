package aisdlc.ui.web.sessions;

import static aisdlc.ui.TestUi.signedInGet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import aisdlc.ui.web.features.WebFixture;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Terminal sessions (D-060, 10.3; WP34's proof) from fixture session folders: the repo's sessions, live ones first, and
 * none of another repo's; a session's page and its stream, which follows the growing log and replays after
 * {@code Last-Event-ID}; the hook feed when {@code watch.source} is {@code hooks}; agent text escaped. Nothing under the
 * Copilot folder is written.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SessionsTest {

    /** The preview, and the markup contract of a terminal session's page (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("terminal");

    static final String AGENT_TEXT = "<img src=x onerror=alert(1)>";

    @Autowired
    MockMvc mvc;
    @Autowired
    ServerPort port;
    @Autowired
    SessionCookies cookies;
    @Autowired
    TestUi.Fixture fixture;
    @Autowired
    TerminalSessions sessions;

    @TempDir
    Path tmp;

    private String cookie;
    private Path root;
    private Path copilot;
    private String repo;
    private int event;

    @BeforeEach
    void setUp() throws Exception {
        cookie = cookies.issue();
        root = Files.createDirectories(tmp.resolve("repo").resolve(".aisdlc")).getParent();
        copilot = tmp.resolve("copilot");
        config("");
        WebFixture.listRepos(fixture.home, root);
        repo = WebFixture.id(root);
        Path old = session("s-old", root, false, List.of(
                ev("session.start", Map.of("sessionId", "s-old")),
                ev("user.message", Map.of("content", "an older run"))));
        Files.setLastModifiedTime(old.resolve("events.jsonl"), FileTime.from(Instant.now().minusSeconds(3600)));
        session("s-live", root, true, List.of(
                ev("session.start", Map.of("sessionId", "s-live")),
                ev("user.message", Map.of("content", "grill the feature")),
                ev("tool.execution_start", Map.of("toolCallId", "c1", "toolName", "powershell",
                        "arguments", Map.of("command", "aisdlc questions list"))),
                ev("tool.execution_complete", Map.of("toolCallId", "c1", "success", true,
                        "result", Map.of("content", "GQ-001"))),
                ev("assistant.message", Map.of("content", AGENT_TEXT))));
        session("s-elsewhere", tmp.resolve("another-repo"), true, List.of(ev("session.start", Map.of())));
    }

    @AfterEach
    void tearDown() {
        WebFixture.listRepos(fixture.home);
    }

    private void config(String extra) {
        TextFiles.write(root.resolve(".aisdlc/config.yaml"), "watch:\n  copilotHome: '" + copilot + "'\n" + extra);
    }

    private String ev(String type, Map<String, Object> data) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("type", type);
        e.put("data", data);
        e.put("id", "ev-" + (++event));
        e.put("timestamp", Instant.parse("2026-12-13T10:00:00Z").plusSeconds(event).toString());
        return Json.compact(e);
    }

    private Path session(String id, Path cwd, boolean live, List<String> lines) throws Exception {
        Path dir = Files.createDirectories(copilot.resolve("session-state").resolve(id));
        TextFiles.write(dir.resolve("workspace.yaml"), "id: " + id + "\ncwd: '" + cwd + "'\n");
        Files.writeString(dir.resolve("events.jsonl"), String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        if (live) {
            TextFiles.write(dir.resolve("inuse.4242.lock"), "");
        }
        return dir;
    }

    private String page(String path) throws Exception {
        return PAGES.keep(path, mvc.perform(signedInGet(path, port.get(), cookie)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    @Test
    void theRepoSessionsAreListedLiveFirst() throws Exception {
        String html = page("/r/" + repo + "/sessions");
        assertThat(html).contains("href=\"/r/" + repo + "/sessions/s-live\"", "href=\"/r/" + repo + "/sessions/s-old\"");
        assertThat(html.indexOf("sessions/s-live")).isLessThan(html.indexOf("sessions/s-old"));
        assertThat(html).contains(">live<", ">ended<").doesNotContain("s-elsewhere");
        // the newest live one is what Watch it opens
        assertThat(sessions.newestLive(root)).contains("s-live");
    }

    @Test
    void aSessionPageShowsItsItemsEscapedAndItsStreamFollowsTheLog() throws Exception {
        String html = page("/r/" + repo + "/sessions/s-live");
        assertThat(html).contains("id=\"terminal\"", "data-stream=\"/r/" + repo + "/sessions/s-live/stream\"",
                "aisdlc questions list", "&lt;img src=x onerror=alert(1)&gt;", "/live.js").doesNotContain(AGENT_TEXT);

        MockHttpServletResponse res = mvc.perform(signedInGet("/r/" + repo + "/sessions/s-live/stream", port.get(), cookie))
                .andExpect(request().asyncStarted()).andReturn().getResponse();
        String text = WebFixture.await(res, s -> s.contains("event:agents") && s.contains("aisdlc questions list"));
        assertThat(text).containsPattern("id:\\d+\nevent:item\ndata:\\{\"seq\":\\d+,");
        assertThat(text).contains("\"summary\":\"" + AGENT_TEXT + "\"");

        // the log grows: the stream sends what was appended
        Files.writeString(copilot.resolve("session-state/s-live/events.jsonl"),
                ev("assistant.message", Map.of("content", "a later word")) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.APPEND);
        text = WebFixture.await(res, s -> s.contains("a later word"));

        // a reconnect with Last-Event-ID gets only the later items
        List<Long> ids = text.lines().filter(l -> l.startsWith("id:")).map(l -> Long.parseLong(l.substring(3))).toList();
        long last = ids.get(ids.size() - 1);
        MockHttpServletResponse again = mvc.perform(signedInGet("/r/" + repo + "/sessions/s-live/stream", port.get(),
                cookie).header("Last-Event-ID", Long.toString(last - 1))).andExpect(request().asyncStarted()).andReturn()
                .getResponse();
        String replay = WebFixture.await(again, s -> s.contains("event:item"));
        assertThat(replay).contains("a later word").doesNotContain("grill the feature");
    }

    @Test
    void anotherReposSessionOrAnUnknownOneIs404() throws Exception {
        mvc.perform(signedInGet("/r/" + repo + "/sessions/s-elsewhere", port.get(), cookie))
                .andExpect(status().isNotFound());
        mvc.perform(signedInGet("/r/" + repo + "/sessions/no-such-session", port.get(), cookie))
                .andExpect(status().isNotFound());
        mvc.perform(signedInGet("/r/" + repo + "/sessions/..%2Fx", port.get(), cookie))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isIn(400, 404));
        mvc.perform(signedInGet("/r/000000000000/sessions", port.get(), cookie)).andExpect(status().isNotFound());
    }

    @Test
    void withWatchSourceHooksTheHookFeedIsReadAndThePageSaysSo() throws Exception {
        config("  source: hooks\n");
        String list = page("/r/" + repo + "/sessions");
        assertThat(list).contains("watch.source: hooks", "href=\"/r/" + repo + "/sessions/hooks\"")
                .doesNotContain("sessions/s-live");
        String html = page("/r/" + repo + "/sessions/hooks");
        assertThat(html).contains("Showing the guard&#39;s hook feed", "watch.source is hooks");
    }
}
