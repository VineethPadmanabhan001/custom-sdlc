package aisdlc.ui.web.live;

import static aisdlc.ui.TestUi.signedInGet;
import static aisdlc.ui.TestUi.signedInPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.core.Json;
import aisdlc.runner.RunView;
import aisdlc.runner.RunnerHarness;
import aisdlc.runner.StageRunner;
import aisdlc.runner.StoryAgents;
import aisdlc.runner.activity.AgentView;
import aisdlc.ui.SseChannels;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiEngines;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import aisdlc.ui.web.features.WebFixture;
import aisdlc.ui.web.timeline.PrecheckJobs;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The live run panel (9.5, 10.5; WP34's proof, and 13.2's escaping and SSE rows for it): the run's stream sends the
 * run's view, items with their sequence as the SSE id, the agents and the permission requests, each as one JSON line
 * with agent text as plain JSON strings and no token; a reconnect with {@code Last-Event-ID} gets only later items; the
 * agent stream is filtered to one agent and carries its shell output as {@code output}; the page without JavaScript
 * shows the snapshot, escaped.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class LiveStreamTest {

    /** The preview, and the markup contract of one agent's page (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("live-agent");

    static final String F = RunnerHarness.FEATURE;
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
    UiEngines engines;
    @Autowired
    ScreenPermissionBroker broker;
    @Autowired
    ScreenRunEvents events;
    @Autowired
    SseChannels channels;
    @Autowired
    PrecheckJobs prechecks;

    @TempDir
    Path tmp;

    private String cookie;
    private RunnerHarness h;
    private StageRunner runner;
    private String repo;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        cookie = cookies.issue();
        WebFixture.install(fixture.home);
        h = new RunnerHarness(tmp);
        h.env.readyForGrill();
        WebFixture.listRepos(fixture.home, h.env.root);
        repo = WebFixture.id(h.env.root);
        base = "/r/" + repo + "/f/" + F;
        runner = WebFixture.screenRunner(engines, broker, events, h);
        FakeCopilotEngine.Script story = StoryAgents.script(h.env);
        h.copilot().agent("aisdlc:griller", turn -> {
            turn.message(AGENT_TEXT);
            turn.tool("powershell").arg("command", "aisdlc status").output("first line", "second <line>").run();
            String sub = turn.subagent("explore", StoryAgents.MODEL);
            turn.tool("view").parent(sub).arg("path", "docs/sub-only.md").result("x").run();
            turn.subagentDone(sub);
            turn.tool("powershell").arg("command", "aisdlc status --json")
                    .asks("shell", Map.of("fullCommandText", "aisdlc status --json")).run();
            story.play(turn);
        });
    }

    @AfterEach
    void tearDown() {
        runner.close();
        h.close();
        WebFixture.listRepos(fixture.home);
    }

    private MockHttpServletResponse stream(String path, String lastEventId) throws Exception {
        var b = signedInGet(path, port.get(), cookie);
        if (lastEventId != null) {
            b.header("Last-Event-ID", lastEventId);
        }
        return mvc.perform(b).andExpect(request().asyncStarted()).andReturn().getResponse();
    }

    private String page(String path) throws Exception {
        return PAGES.keep(path, mvc.perform(signedInGet(path, port.get(), cookie)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    /** Runs the griller: the permission request waits until it is allowed once; then GQ-001 waits for the developer. */
    private RunView run() throws Exception {
        runner.start(F, false);
        RunView waiting = runner.await(F, x -> x.status() == RunView.Status.WAITING_FOR_APPROVAL || x.settled(),
                WebFixture.WAIT);
        assertThat(waiting.status()).as("%s", waiting).isEqualTo(RunView.Status.WAITING_FOR_APPROVAL);
        WebFixture.until(() -> !broker.pending(repo, F).isEmpty(), "the request waits");
        ScreenPermissionBroker.Pending p = broker.pending(repo, F).get(0);
        WebFixture.until(() -> events.waiting(repo, F, p.requestId()).isPresent(), "its event came");
        assertThat(broker.answer(p.requestId(), ScreenPermissionBroker.Decision.ONCE, null, null))
                .isEqualTo(ScreenPermissionBroker.Outcome.ALLOWED_ONCE);
        RunView v = runner.awaitSettled(F, WebFixture.WAIT);
        assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
        return v;
    }

    @Test
    void theRunStreamSendsTheViewItemsAgentsAndPermissions() throws Exception {
        MockHttpServletResponse res = stream(base + "/live/stream", null);
        WebFixture.await(res, s -> s.contains("event:answer"));
        assertThat(res.getContentType()).startsWith("text/event-stream");
        run();
        String text = WebFixture.await(res, s -> s.contains("\"state\":\"ALLOWED_ONCE\"")
                && s.contains("WAITING_FOR_DEVELOPER") && s.contains("Done: the griller"));

        assertThat(text).containsPattern("id:\\d+\nevent:item\ndata:\\{\"seq\":\\d+,");
        assertThat(text).contains("event:agents\ndata:[{\"key\":\"fake-session-");
        assertThat(text).contains("\"label\":\"griller\"", "\"label\":\"explore\"");
        assertThat(text).contains("event:permission\ndata:{\"requestId\":\"perm-", "\"state\":\"WAITING\"",
                "\"command\":\"aisdlc status --json\"", "\"scopes\":[{\"key\":\"aisdlc:status\"");
        assertThat(text).contains("event:answer\ndata:{\"feature\":\"" + F + "\",\"status\":\"AGENT_RUNNING\"");
        // agent text goes out as a plain JSON string; output lines only on agent streams; never a token
        assertThat(text).contains("\"summary\":\"" + AGENT_TEXT + "\"");
        assertThat(text).doesNotContain("event:output").doesNotContain("\"token\"");
        for (String line : text.split("\n")) {
            if (line.startsWith("data:")) {
                assertThat(Json.parse(line.substring(5))).as(line).isNotNull();
            }
        }
        channels.heartbeatAll();
        WebFixture.await(res, s -> s.contains(":keep-alive\n\n"));

        // a reconnect with Last-Event-ID gets the later items only
        List<Long> ids = text.lines().filter(l -> l.startsWith("id:")).map(l -> Long.parseLong(l.substring(3))).toList();
        assertThat(ids).hasSizeGreaterThan(4).isSorted().doesNotHaveDuplicates();
        long mid = ids.get(ids.size() / 2);
        MockHttpServletResponse again = stream(base + "/live/stream", Long.toString(mid));
        String replay = WebFixture.await(again, s -> s.contains("event:item"));
        List<Long> replayed = replay.lines().filter(l -> l.startsWith("id:")).map(l -> Long.parseLong(l.substring(3)))
                .toList();
        assertThat(replayed).isNotEmpty().allMatch(id -> id > mid);
        assertThat(replay).contains("event:answer\ndata:{\"feature\":\"" + F + "\",\"status\":\"WAITING_FOR_DEVELOPER\"");
    }

    @Test
    void theAgentStreamIsFilteredToOneAgentAndCarriesItsOutput() throws Exception {
        run();
        List<AgentView> agents = runner.activity(F).agents();
        AgentView main = agents.stream().filter(a -> a.key().endsWith(".main")).findFirst().orElseThrow();
        AgentView sub = agents.stream().filter(a -> "explore".equals(a.label())).findFirst().orElseThrow();
        assertThat(main.label()).isEqualTo("griller");

        MockHttpServletResponse res = stream(base + "/live/agents/" + main.key() + "/stream", null);
        String text = WebFixture.await(res, s -> s.contains("event:output") && s.contains("event:agents")
                && s.contains("Done: the griller"));
        assertThat(text).containsPattern("id:\\d+\nevent:output\ndata:\\{\"seq\":\\d+,[^\n]*\"kind\":\"tool.output\"");
        assertThat(text).contains("\"summary\":\"first line\"", "\"summary\":\"second <line>\"");
        assertThat(text).contains("event:agents\ndata:[{\"key\":\"" + main.key() + "\"").doesNotContain(sub.key() + "\"");
        assertThat(text).doesNotContain("sub-only.md");

        // the page without JavaScript: the output lines under the tool call that started them, escaped
        String html = page(base + "/live/agents/" + main.key());
        assertThat(html).contains("id=\"live-agent\"", "aisdlc status", "<span class=\"line\"", "first line",
                "second &lt;line&gt;").doesNotContain("second <line>");
        int tool = html.indexOf("aisdlc status");
        int out = html.indexOf("first line");
        assertThat(tool).isPositive().isLessThan(out);
        assertThat(html.substring(tool, out)).contains("class=\"output mono block\"");
        assertThat(html).doesNotContain("sub-only.md");
        assertThat(page(base + "/live/agents/" + sub.key())).contains("sub-only.md");
        mvc.perform(signedInGet(base + "/live/agents/nobody.main", port.get(), cookie)).andExpect(status().isNotFound());
    }

    @Test
    void runThePrecheckRunsTheForcedPrecheckOffTheRequestThread() throws Exception {
        String timeline = base + "/";
        mvc.perform(signedInPost(base + "/human/precheck", port.get(), cookie).param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", timeline + "?result=precheck-started"));
        assertThat(prechecks.awaitIdle(WebFixture.WAIT.toMillis())).isTrue();
        assertThat(h.maven.runs()).isEqualTo(1);
        assertThat(h.env.state().prechecks).hasSize(1);
        assertThat(h.env.state().prechecks.get(0).result).isEqualTo("green");
        assertThat(page(timeline + "?result=precheck-started"))
                .contains("The full check started. Its result shows here when it ends.")
                .containsPattern("<p class=\"precheck-status\">The full check \\S+ is green\\.</p>");
    }

    @Test
    void thePanelWithoutJavaScriptShowsASnapshotWithRefresh() throws Exception {
        run();
        String html = page(base + "/live");
        assertThat(html).contains("id=\"live\"", "data-stream=\"" + base + "/live/stream\"", "/live.js",
                "class=\"refresh\"", "Show all lines", "Back to the current stage");
        assertThat(html).contains("&lt;img src=x onerror=alert(1)&gt;").doesNotContain(AGENT_TEXT);
        AgentView main = runner.activity(F).agents().stream().filter(a -> a.key().endsWith(".main")).findFirst()
                .orElseThrow();
        assertThat(html).contains("href=\"" + base + "/live/agents/" + main.key() + "\"", ">griller</a>");
        assertThat(html).contains("data-status=\"WAITING_FOR_DEVELOPER\">The workflow waits for you");
        assertThat(html).containsPattern("id=\"no-approvals\"(?![^>]*hidden)");
        mvc.perform(signedInGet("/r/" + repo + "/f/no-such-feature/live", port.get(), cookie))
                .andExpect(status().isNotFound());
    }
}
