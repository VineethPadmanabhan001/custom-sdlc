package aisdlc.ui;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Test-only routes, imported by {@link TestUi.Config}: a screen in the layout with agent text in it, a route that fails,
 * and a stream. Being routes, they also show that a new route is covered by the access filter without anyone listing it.
 */
@TestComponent
@Controller
public class TestPages {

    /** Text from an agent and from a question, which must come out escaped (13.2, "Escaping"). */
    public static final String AGENT_MESSAGE = "<img src=x onerror=alert(1)>";
    public static final String QUESTION = "Is </script><script>alert(1)</script> allowed?";
    public static final String TITLE = "Test <b>page</b>";
    public static final String FAILURE = "internal detail that must not be shown";

    private final SseChannel stream;
    private final RepoRegistry repos;

    public TestPages(SseChannels channels, RepoRegistry repos) {
        this.stream = channels.create("test");
        this.repos = repos;
    }

    /** The test stream's channel. */
    public SseChannel stream() {
        return stream;
    }

    @GetMapping("/r/{repo}/f/{feature}/test-page")
    public String page(@PathVariable String repo, @PathVariable String feature, Model model) {
        model.addAttribute("title", TITLE);
        model.addAttribute("message", AGENT_MESSAGE);
        model.addAttribute("question", QUESTION);
        return "test/page";
    }

    /** A page of one repo: an unknown repo ID is a 404. */
    @GetMapping("/r/{repo}/test-repo")
    public String repoPage(@PathVariable String repo, Model model) {
        model.addAttribute("title", repos.require(repo).path());
        model.addAttribute("message", "");
        model.addAttribute("question", "");
        return "test/page";
    }

    @GetMapping("/test-failure")
    public String failure() {
        throw new IllegalStateException(FAILURE);
    }

    @GetMapping("/test-stream")
    public SseEmitter testStream() {
        return stream.subscribe(null);
    }
}
