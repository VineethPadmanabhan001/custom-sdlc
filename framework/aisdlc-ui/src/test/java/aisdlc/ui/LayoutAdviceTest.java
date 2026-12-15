package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.ui.web.features.FeatureTargets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;

/**
 * The shell's advice (UI redesign plan, step 2). It runs before every handler, POSTs and event streams included, so it
 * reads no state file itself: the feature header and "Needs you" are read only when a drawn page asks for them.
 */
class LayoutAdviceTest {

    private final DefaultListableBeanFactory none = new DefaultListableBeanFactory();

    private LayoutAdvice advice() {
        return new LayoutAdvice(none.getBeanProvider(UiContext.class), none.getBeanProvider(RepoRegistry.class),
                none.getBeanProvider(WaitingApprovals.class), none.getBeanProvider(EngineClient.class),
                none.getBeanProvider(UiEngines.class), none.getBeanProvider(FeatureTargets.class));
    }

    @Test
    void theShellReadsNoStateUntilAPageAsks() {
        MockHttpServletRequest post = new MockHttpServletRequest("POST", "/r/0123456789ab/f/order-status/next");
        post.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
                Map.of("repo", "0123456789ab", "feature", "order-status"));
        ShellView shell = advice().shell(post);
        assertThat(shell.header().computed()).isFalse();
        assertThat(shell.needs().computed()).isFalse();

        assertThat(shell.needsYou()).isEqualTo(ShellDetails.NeedsYou.NOTHING);
        assertThat(shell.needs().computed()).isTrue();
        assertThat(shell.header().computed()).isFalse();
    }

    @Test
    void theFeatureViewComesFromTheAddress() {
        assertThat(LayoutAdvice.viewOf("/r/a/f/b/", "a", "b")).isEqualTo(ShellView.WORKFLOW);
        assertThat(LayoutAdvice.viewOf("/r/a/f/b/questions", "a", "b")).isEqualTo(ShellView.WORKFLOW);
        assertThat(LayoutAdvice.viewOf("/r/a/f/b/progress", "a", "b")).isEqualTo(ShellView.WORKFLOW);
        assertThat(LayoutAdvice.viewOf("/r/a/f/b/pr", "a", "b")).isEqualTo(ShellView.PULL_REQUESTS);
        assertThat(LayoutAdvice.viewOf("/r/a/f/b/pr/record", "a", "b")).isEqualTo(ShellView.PULL_REQUESTS);
        assertThat(LayoutAdvice.viewOf("/r/a/f/b/usage", "a", "b")).isEqualTo(ShellView.USAGE);
        assertThat(LayoutAdvice.viewOf("/", null, null)).isEqualTo(ShellView.WORKFLOW);
    }

    @Test
    void needsYouSaysNothingOrCounts() {
        assertThat(ShellDetails.NeedsYou.NOTHING.text()).isEqualTo("Nothing needs you");
        assertThat(new ShellDetails.NeedsYou(3, "/").text()).isEqualTo("Needs you: 3");
        assertThat(ShellDetails.needsYou(2, "/r/a/f/b/live", "a", null, null))
                .isEqualTo(new ShellDetails.NeedsYou(2, "/r/a/f/b/live"));
    }

    @Test
    void theEngineDotFollowsTheEngine() {
        assertThat(EngineLine.notStarted("legacy").tone()).isEmpty();
        assertThat(new EngineLine("legacy", "1.0.96", 3, true, null).tone()).isEqualTo("ok");
        assertThat(new EngineLine("legacy", "1.0.96", 3, false, null).tone()).isEqualTo("warn");
        assertThat(new EngineLine("legacy", null, null, null, "no CLI").tone()).isEqualTo("bad");
    }
}
