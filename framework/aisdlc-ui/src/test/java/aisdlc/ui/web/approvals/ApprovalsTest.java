package aisdlc.ui.web.approvals;

import static aisdlc.ui.TestUi.signedInGet;
import static aisdlc.ui.TestUi.signedInPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.copilot.PermissionReply;
import aisdlc.runner.GuardToolGate;
import aisdlc.runner.PendingPermission;
import aisdlc.runner.PermissionPolicy;
import aisdlc.runner.RunView;
import aisdlc.runner.RunnerHarness;
import aisdlc.runner.StageRunner;
import aisdlc.runner.StoryAgents;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiEngines;
import aisdlc.ui.WaitingApprovals;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import aisdlc.ui.web.features.WebFixture;
import aisdlc.ui.web.live.ScreenRunEvents;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Approvals (7.2, 7.3; WP34's proof), through the screens and a runner with the fake engine and the story's griller:
 * <b>Allow once</b> completes the request with {@code ALLOW_ONCE}; <b>Allow for this run</b> keeps the
 * scope and the next matching request is allowed without the screen; <b>Deny</b> sends the reason; a human-only command
 * never reaches the screen; refused clicks show the panel with status 422.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class ApprovalsTest {

    /** The preview, and the markup contract of the live panel with a waiting approval (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("live");

    static final String F = RunnerHarness.FEATURE;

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
    WaitingApprovals approvals;

    @TempDir
    Path tmp;

    private String cookie;
    private RunnerHarness h;
    private StageRunner runner;
    private String repo;
    private String base;
    private final List<FakeCopilotEngine.ToolOutcome> outcomes = new CopyOnWriteArrayList<>();
    private final List<PendingPermission.State> states = new CopyOnWriteArrayList<>();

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
        events.listen(repo, F, new ScreenRunEvents.Listener() {
            @Override
            public void permission(PendingPermission p) {
                states.add(p.state());
            }
        });
    }

    @AfterEach
    void tearDown() {
        runner.close();
        h.close();
        WebFixture.listRepos(fixture.home);
    }

    private MockHttpServletRequestBuilder answer(String requestId, String decision) {
        return signedInPost("/approvals/" + requestId, port.get(), cookie).param("decision", decision)
                .param("repo", repo).param("feature", F);
    }

    private String page(String path) throws Exception {
        return PAGES.keep(path, mvc.perform(signedInGet(path, port.get(), cookie)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    /** The griller asks to run these shell commands, each through the guards and the permission handler, then works. */
    private void grillerAsks(String... commands) {
        FakeCopilotEngine.Script story = StoryAgents.script(h.env);
        h.copilot().agent("aisdlc:griller", turn -> {
            for (String c : commands) {
                outcomes.add(turn.tool("powershell").arg("command", c)
                        .asks("shell", Map.of("fullCommandText", c, "intention", "Show the <b>status</b>")).run());
            }
            story.play(turn);
        });
    }

    private ScreenPermissionBroker.Pending firstWaiting() throws InterruptedException {
        WebFixture.until(() -> !broker.pending(repo, F).isEmpty(), "a request waits");
        ScreenPermissionBroker.Pending p = broker.pending(repo, F).get(0);
        WebFixture.until(() -> events.waiting(repo, F, p.requestId()).isPresent(), "its event came");
        return p;
    }

    @Test
    void allowOnceCompletesTheRequestWithAllowOnce() throws Exception {
        grillerAsks("aisdlc status");
        runner.start(F, false);
        ScreenPermissionBroker.Pending p = firstWaiting();
        assertThat(runner.view(F).status()).isEqualTo(RunView.Status.WAITING_FOR_APPROVAL);

        // the panel shows it at the top with its three buttons; every page shows the banner
        String html = page(base + "/live");
        assertThat(html).contains("data-request=\"" + p.requestId() + "\"", "aisdlc status",
                "Show the &lt;b&gt;status&lt;/b&gt;", "Allow once",
                "Allow for this run: all `aisdlc status` calls", "Deny",
                "action=\"/approvals/" + p.requestId() + "\"", "name=\"scope\" value=\"aisdlc:status\"");
        assertThat(html).doesNotContain("<b>status</b>");
        String timeline = page(base + "/");
        assertThat(timeline).contains("<title>(!) ").doesNotContainPattern("id=\"approval-banner\"[^>]*hidden");
        assertThat(approvals.count()).isEqualTo(1);
        // the current stage's "Your turn" holds the same request, and its answer comes back there (UI redesign, step 3)
        assertThat(timeline).contains("Your turn: the agent is waiting", "data-request=\"" + p.requestId() + "\"",
                "name=\"back\" value=\"stage\"", "data-stream=\"" + base + "/live/stream\"", "/live.js");
        assertThat(mvc.perform(answer(p.requestId(), "perhaps").param("back", "stage")).andExpect(status().is(422))
                .andReturn().getResponse().getContentAsString()).contains("id=\"current\"", "id=\"refusal\"");

        mvc.perform(answer(p.requestId(), "once"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/live?result=allowed"));
        RunView v = runner.awaitSettled(F, WebFixture.WAIT);
        assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
        assertThat(outcomes.get(0).reply()).isEqualTo(PermissionReply.allowOnce());
        assertThat(outcomes.get(0).ran()).isTrue();
        assertThat(approvals.count()).isZero();
        assertThat(states).containsExactly(PendingPermission.State.WAITING, PendingPermission.State.ALLOWED_ONCE);
        assertThat(page(base + "/live?result=allowed")).contains("The request was allowed once.")
                .doesNotContain("data-request=\"" + p.requestId() + "\"");

        // a second click finds nothing waiting: the panel, with status 422
        String again = mvc.perform(answer(p.requestId(), "once")).andExpect(status().is(422)).andReturn()
                .getResponse().getContentAsString();
        assertThat(again).contains("this request no longer waits");
    }

    @Test
    void allowForTheRunKeepsTheScopeAndTheNextMatchingRequestSkipsTheScreen() throws Exception {
        grillerAsks("aisdlc status", "aisdlc status --json");
        runner.start(F, false);
        ScreenPermissionBroker.Pending p = firstWaiting();
        assertThat(p.offer().scopes()).extracting(s -> s.key()).containsExactly("aisdlc:status");

        mvc.perform(answer(p.requestId(), "run").param("scope", "aisdlc:status"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/live?result=allowed-for-run"));
        runner.awaitSettled(F, WebFixture.WAIT);
        assertThat(outcomes).extracting(o -> o.reply().kind()).containsExactly(PermissionReply.Kind.ALLOW_ONCE,
                PermissionReply.Kind.ALLOW_ONCE);
        assertThat(states).containsExactly(PendingPermission.State.WAITING, PendingPermission.State.ALLOWED_FOR_RUN,
                PendingPermission.State.ALLOWED_BY_CHOICE);
        assertThat(runner.permissions().remembered(F)).containsExactly("aisdlc:status");
        assertThat(approvals.count()).isZero();
    }

    @Test
    void denySendsTheReasonAndBadClicksAreRefused() throws Exception {
        grillerAsks("aisdlc status");
        runner.start(F, false);
        ScreenPermissionBroker.Pending p = firstWaiting();

        // a decision that is none of the three, and a scope the request does not offer: 422, and it still waits
        assertThat(mvc.perform(answer(p.requestId(), "always")).andExpect(status().is(422)).andReturn().getResponse()
                .getContentAsString()).contains("choose Allow once, Allow for this run, or Deny");
        assertThat(mvc.perform(answer(p.requestId(), "run").param("scope", "write:repo")).andExpect(status().is(422))
                .andReturn().getResponse().getContentAsString()).contains("choose one of the scopes offered");
        assertThat(p.reply()).isNotDone();

        mvc.perform(answer(p.requestId(), "deny").param("reason", "not now,\nplease"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/live?result=denied"));
        runner.awaitSettled(F, WebFixture.WAIT);
        assertThat(outcomes.get(0).reply()).isEqualTo(PermissionReply.reject("not now, please"));
        assertThat(outcomes.get(0).ran()).isFalse();
        assertThat(states).containsExactly(PendingPermission.State.WAITING, PendingPermission.State.DENIED);

        // a request the UI does not know, with no feature to show: 404
        mvc.perform(signedInPost("/approvals/perm-nobody", port.get(), cookie).param("decision", "once"))
                .andExpect(status().isNotFound());
    }

    @Test
    void aHumanOnlyCommandNeverReachesTheScreen() throws Exception {
        List<PermissionReply> replies = new CopyOnWriteArrayList<>();
        FakeCopilotEngine.Script story = StoryAgents.script(h.env);
        h.copilot().agent("aisdlc:griller", turn -> {
            replies.add(turn.permission("shell", Map.of("fullCommandText", "aisdlc state advance")));
            outcomes.add(turn.tool("powershell").arg("command", "aisdlc state skip 5 --reason quicker").run());
            story.play(turn);
        });
        runner.start(F, false);
        RunView v = runner.awaitSettled(F, WebFixture.WAIT);
        assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
        // the permission request: refused by the guard before the broker; the tool call: denied by the guard callback
        assertThat(replies.get(0).kind()).isEqualTo(PermissionReply.Kind.REJECT);
        assertThat(replies.get(0).feedback()).startsWith(PermissionPolicy.REFUSED).contains(GuardToolGate.HUMAN_ONLY.strip());
        assertThat(outcomes.get(0).denied()).isTrue();
        // one for the request, one for the tool call (review m12: the gate's denials are reported too)
        assertThat(states).containsExactly(PendingPermission.State.REFUSED_BY_GUARD,
                PendingPermission.State.REFUSED_BY_GUARD);
        assertThat(broker.pending(repo, F)).isEmpty();
        assertThat(approvals.count()).isZero();
        String html = page(base + "/live");
        assertThat(html).doesNotContain("data-request=").doesNotContain("class=\"approval panel\"");
        assertThat(html).containsPattern("id=\"no-approvals\"(?![^>]*hidden)");
    }
}
