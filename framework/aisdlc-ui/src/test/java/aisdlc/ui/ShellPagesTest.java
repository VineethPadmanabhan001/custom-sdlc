package aisdlc.ui;

import static aisdlc.ui.TestUi.signedInGet;
import static aisdlc.ui.TestUi.signedInPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.core.Json;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The layout (9.1), the notifications stream (9.11), health and the shutdown page, through the filters. Includes 13.2's
 * escaping row: an agent message and a question come out escaped in HTML and as plain JSON strings in SSE.
 */
@SpringBootTest(classes = {UiApplication.class, TestUi.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ShellPagesTest {

    /** The preview of the shell pages (UI redesign, step 0); no markup contract of its own. */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector();

    private static final String FEATURE = "order-status";

    @Autowired
    MockMvc mvc;
    @Autowired
    ServerPort serverPort;
    @Autowired
    SessionCookies cookies;
    @Autowired
    TestUi.Fixture fixture;
    @Autowired
    WaitingApprovals approvals;
    @Autowired
    Notifications notifications;
    @Autowired
    SseChannels channels;
    @Autowired
    TestPages pages;

    private String cookie;
    private Path repo;
    private String repoId;

    @BeforeEach
    void setUp() throws Exception {
        cookie = cookies.issue();
        repo = Files.createDirectories(fixture.dir.resolve("service").resolve(".aisdlc")).getParent();
        Json.write(fixture.home.reposJson(), Map.of("repos", List.of(Map.of("path", repo.toString()))));
        repoId = RepoRegistry.idOf(repo);
    }

    private int port() {
        return serverPort.get();
    }

    private String page(String path) throws Exception {
        return PAGES.keep(path, mvc.perform(signedInGet(path, port(), cookie)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    // ---- the layout ----

    @Test
    void theLayoutShowsTheRepoTheFeatureTheEngineAndLinksTheFeaturesScreens() throws Exception {
        String html = page("/r/" + repoId + "/f/" + FEATURE + "/test-page");
        assertThat(html).contains("<span class=\"repo\">" + repo.toString().replace("&", "&amp;") + "</span>");
        assertThat(html).contains("<span class=\"feature\">" + FEATURE + "</span>");
        assertThat(html).contains("<span class=\"engine\">SDK legacy \u00b7 engine not started</span>");
        assertThat(html).contains("data-repo=\"" + repoId + "\"", "data-feature=\"" + FEATURE + "\"");
        String base = "/r/" + repoId + "/f/" + FEATURE;
        // the feature's views as tabs (UI redesign, step 2); this page is a page of the workflow
        assertThat(html).contains("<nav class=\"tabs\" aria-label=\"Feature views\">");
        assertThat(html).containsPattern("href=\"" + base + "/\"\\s+aria-current=\"page\">Workflow</a>");
        assertThat(html).contains("href=\"" + base + "/pr\"", "href=\"" + base + "/usage\"");
        // a feature with no state has no stage list
        assertThat(html).doesNotContain("class=\"stage-nav\"");
        assertThat(html).contains("<link rel=\"stylesheet\" href=\"/app.css\">", "<script src=\"/app.js\" defer></script>");
        // Stop the UI is in the Settings menu, a details element that opens without JavaScript
        assertThat(html).contains("<details class=\"settings\">", "action=\"/shutdown\"", "data-confirm=\"Stop the aisdlc UI?",
                "href=\"/r/" + repoId + "/sessions\"", "Terminal sessions");
        assertThat(html).containsPattern("id=\"approval-banner\"[^>]*hidden");
        // "Needs you" is its own element: nothing waits here
        assertThat(html).contains("<span class=\"needs-none\">Nothing needs you</span>").doesNotContain("class=\"needs-you\"");
        assertThat(html).contains("aisdlc UI test");
    }

    @Test
    void agentTextAndAQuestionComeOutEscaped() throws Exception {
        String html = page("/r/" + repoId + "/f/" + FEATURE + "/test-page");
        assertThat(html).contains("<p id=\"message\">&lt;img src=x onerror=alert(1)&gt;</p>");
        assertThat(html).contains("<pre id=\"question\">Is &lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt; allowed?</pre>");
        assertThat(html).contains("<title>Test &lt;b&gt;page&lt;/b&gt; - aisdlc</title>");
        assertThat(html).doesNotContain("<img").doesNotContain("<script>alert").doesNotContain("<b>page");
    }

    @Test
    void anUnknownRepoOrABadFeatureIsLeftOutOfTheLayout() throws Exception {
        String html = page("/r/000000000000/f/" + FEATURE + "/test-page");
        assertThat(html).doesNotContain("class=\"repo\"").doesNotContain("class=\"feature-head\"")
                .doesNotContain("data-repo=");
        String bad = page("/r/" + repoId + "/f/Not_A_Feature/test-page");
        assertThat(bad).contains("class=\"repo\"").doesNotContain("class=\"feature\"")
                .doesNotContain("class=\"feature-head\"");
    }

    @Test
    void aWaitingApprovalShowsTheBannerOnEveryPageAndMarksTheTitle() throws Exception {
        CompletableFuture<String> reply = new CompletableFuture<>();
        approvals.add("req-banner", repoId, FEATURE, reply, "USER_NOT_AVAILABLE");
        try {
            String html = page("/r/000000000000/f/other/test-page");
            assertThat(html).containsPattern("<title>\\(!\\) Test");
            assertThat(html).doesNotContainPattern("id=\"approval-banner\"[^>]*hidden");
            assertThat(html).contains("href=\"/r/" + repoId + "/f/" + FEATURE + "/live\">An agent is waiting for your approval");
        } finally {
            reply.complete("ALLOW_ONCE");
        }
        assertThat(page("/r/" + repoId + "/f/" + FEATURE + "/test-page")).doesNotContain("(!)");
    }

    // ---- health and the shutdown page ----

    @Test
    void healthSaysUpAndTheVersion() throws Exception {
        MockHttpServletResponse r = mvc.perform(signedInGet("/health", port(), cookie)).andExpect(status().isOk())
                .andReturn().getResponse();
        assertThat(r.getContentType()).startsWith("application/json");
        assertThat(r.getContentAsString()).isEqualTo("{\"status\":\"up\",\"version\":\"test\"}");
    }

    @Test
    void shutdownWithoutConfirmationOnlyAsks() throws Exception {
        String html = mvc.perform(signedInPost("/shutdown", port(), cookie)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(html).contains("Stop the aisdlc UI?", "name=\"confirm\" value=\"yes\"");
        assertThat(fixture.exits).isEmpty();
        assertThat(fixture.home.uiInstanceFile()).exists();
    }

    // ---- the notifications stream (9.11, 10.5) ----

    @Test
    void theStreamSendsTheApprovalsAtOnceThenEachChangeAndRunStates() throws Exception {
        MvcResult r = mvc.perform(signedInGet("/notifications/stream", port(), cookie))
                .andExpect(request().asyncStarted()).andReturn();
        MockHttpServletResponse res = r.getResponse();
        await(res, s -> s.contains("event:approvals"));
        assertThat(res.getContentType()).startsWith("text/event-stream");
        assertThat(res.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(res.getContentAsString()).containsPattern("id:\\d+\nevent:approvals\ndata:\\{\"waiting\":0}\n\n");

        CompletableFuture<String> reply = new CompletableFuture<>();
        approvals.add("req-stream", repoId, FEATURE, reply, "USER_NOT_AVAILABLE");
        await(res, s -> s.contains("\"waiting\":1"));
        assertThat(res.getContentAsString()).contains(
                "event:approvals\ndata:{\"waiting\":1,\"repo\":\"" + repoId + "\",\"feature\":\"" + FEATURE + "\"}\n\n");

        notifications.runChanged(repoId, FEATURE, "AGENT_RUNNING");
        await(res, s -> s.contains("event:run"));
        assertThat(res.getContentAsString()).contains("event:run\ndata:{\"repo\":\"" + repoId + "\",\"feature\":\""
                + FEATURE + "\",\"status\":\"AGENT_RUNNING\"}\n\n");

        channels.heartbeatAll();
        await(res, s -> s.contains(":keep-alive\n\n"));

        reply.complete("ALLOW_ONCE");
        await(res, s -> s.lastIndexOf("\"waiting\":0") > s.indexOf("\"waiting\":1"));

        // only IDs, names and status words go out
        int before = res.getContentAsString().length();
        notifications.runChanged(repoId, "<img src=x>", "AGENT_RUNNING");
        notifications.runChanged("../../x", FEATURE, "AGENT_RUNNING");
        notifications.runChanged(repoId, FEATURE, "<b>");
        channels.heartbeatAll();
        await(res, s -> s.length() > before);
        assertThat(res.getContentAsString().substring(before)).isEqualTo(":keep-alive\n\n");

        // ids rise
        List<Long> ids = res.getContentAsString().lines().filter(l -> l.startsWith("id:"))
                .map(l -> Long.parseLong(l.substring(3))).toList();
        assertThat(ids).hasSizeGreaterThanOrEqualTo(4).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void agentTextGoesOutInSseAsAPlainJsonStringOnOneLine() throws Exception {
        MvcResult r = mvc.perform(signedInGet("/test-stream", port(), cookie)).andExpect(request().asyncStarted())
                .andReturn();
        MockHttpServletResponse res = r.getResponse();
        Map<String, Object> item = new java.util.LinkedHashMap<>();
        item.put("summary", TestPages.AGENT_MESSAGE);
        item.put("question", TestPages.QUESTION + "\nsecond line");
        pages.stream().broadcast("7", "item", Json.compact(item));
        await(res, s -> s.contains("event:item"));
        assertThat(res.getContentAsString()).isEqualTo("id:7\nevent:item\ndata:{\"summary\":\"<img src=x onerror=alert(1)>\","
                + "\"question\":\"Is </script><script>alert(1)</script> allowed?\\nsecond line\"}\n\n");
        // a line break in the data would end the event early: refused
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> pages.stream().broadcast("8", "item", "{\n}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void await(MockHttpServletResponse res, Predicate<String> done) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < end) {
            if (done.test(res.getContentAsString())) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("the stream did not get there; it holds:\n" + res.getContentAsString());
    }
}
