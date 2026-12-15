package aisdlc.ui;

import static aisdlc.ui.TestUi.signedInGet;
import static aisdlc.ui.TestUi.signedInPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Section 8.6 (WP33 proof): <b>Stop the UI</b> answers every waiting permission request with
 * {@code USER_NOT_AVAILABLE}, then stops the engine client, then removes {@code instance.json}, and the process ends.
 * The engine client is a recording one; the reply type stands for WP29's {@code PermissionReply}.
 */
@SpringBootTest(classes = {UiApplication.class, TestUi.Config.class, ShutdownTest.Engine.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ShutdownTest {

    /** The preview, and the markup contract of the page after Stop the UI (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("stopped");

    enum Reply { ALLOW_ONCE, USER_NOT_AVAILABLE }

    /** What happened, in order. */
    static final class Steps {
        final List<String> list = new CopyOnWriteArrayList<>();
    }

    /** A recording engine client. */
    static final class RecordingEngine implements EngineClient {
        final Steps steps;

        RecordingEngine(Steps steps) {
            this.steps = steps;
        }

        @Override
        public EngineLine status() {
            return new EngineLine("legacy", "1.0.96", 3, true, null);
        }

        @Override
        public void stop() {
            steps.list.add("engine stopped");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Engine {
        @Bean
        Steps shutdownSteps() {
            return new Steps();
        }

        @Bean
        @Primary // over the real UiCopilot
        RecordingEngine recordingEngine(Steps shutdownSteps) {
            return new RecordingEngine(shutdownSteps);
        }
    }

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
    Steps steps;

    @Test
    void stopAnswersWaitingRequestsUserNotAvailableThenStopsTheEngineThenRemovesTheInstanceFile() throws Exception {
        int port = serverPort.get();
        String cookie = cookies.issue();
        InstanceFile instance = new InstanceFile(fixture.home);
        assertThat(instance.read()).hasValueSatisfying(i -> {
            assertThat(i.pid()).isEqualTo(ProcessHandle.current().pid());
            assertThat(i.port()).isEqualTo(port);
            assertThat(i.version()).isEqualTo("test");
        });

        // the top bar shows the engine client's status
        String page = mvc.perform(signedInGet("/r/000000000000/f/order-status/test-page", port, cookie))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("SDK legacy \u00b7 CLI 1.0.96 \u00b7 protocol 3 \u00b7 signed in");

        CompletableFuture<Reply> one = new CompletableFuture<>();
        CompletableFuture<Reply> two = new CompletableFuture<>();
        one.thenRun(() -> steps.list.add("request answered"));
        two.thenRun(() -> steps.list.add("request answered"));
        approvals.add("req-1", "0123456789ab", "order-status", one, Reply.USER_NOT_AVAILABLE);
        approvals.add("req-2", "0123456789ab", "other", two, Reply.USER_NOT_AVAILABLE);

        // without the confirmation nothing stops
        mvc.perform(signedInPost("/shutdown", port, cookie)).andExpect(status().isOk());
        assertThat(one).isNotDone();
        assertThat(steps.list).isEmpty();

        String stopped = PAGES.keep("POST /shutdown", mvc.perform(signedInPost("/shutdown", port, cookie).param("confirm", "yes"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(stopped).contains("The aisdlc UI has stopped", "data-ui-stopped=\"true\"");

        assertThat(one).isCompletedWithValue(Reply.USER_NOT_AVAILABLE);
        assertThat(two).isCompletedWithValue(Reply.USER_NOT_AVAILABLE);
        assertThat(steps.list).containsExactly("request answered", "request answered", "engine stopped");
        assertThat(instance.path()).doesNotExist();

        // a request that comes after is answered at once
        CompletableFuture<Reply> late = new CompletableFuture<>();
        approvals.add("req-3", "0123456789ab", "order-status", late, Reply.USER_NOT_AVAILABLE);
        assertThat(late).isCompletedWithValue(Reply.USER_NOT_AVAILABLE);

        // the process ends a moment later (here: the recording exit), once
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (fixture.exits.isEmpty() && System.nanoTime() < end) {
            Thread.sleep(20);
        }
        assertThat(fixture.exits).containsExactly("exit");
        assertThat(steps.list).containsOnlyOnce("engine stopped");
    }
}
