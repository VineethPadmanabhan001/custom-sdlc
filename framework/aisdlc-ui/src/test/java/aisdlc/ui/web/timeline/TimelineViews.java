package aisdlc.ui.web.timeline;

import aisdlc.engine.Answer;
import aisdlc.runner.RunView;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.stages.StagePages;
import aisdlc.ui.web.stages.StageRequest;
import java.time.Instant;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * A test-only route that renders the real timeline page for a {@link RunView} the test gives, so every kind of answer
 * (each {@code human.action}, a stop with options, a decision, the banners) is shown without driving a run to it.
 */
@TestComponent
@Controller
public class TimelineViews {

    static volatile RunView next;

    private final StagePages pages;
    private final FeatureTargets targets;

    public TimelineViews(StagePages pages, FeatureTargets targets) {
        this.pages = pages;
        this.targets = targets;
    }

    @GetMapping("/r/{repo}/f/{feature}/test-timeline")
    public String page(@PathVariable("repo") String repo, @PathVariable("feature") String feature, Model model) {
        return pages.show(StageRequest.current(targets.require(repo, feature)), next, model);
    }

    /** An idle view whose last answer is {@code a}. */
    public static RunView idle(String feature, Answer a) {
        return new RunView(feature, RunView.Status.IDLE, a, null, null, null, Instant.now(), null);
    }

    static RunView of(String feature, RunView.Status status, Answer a, String agent, String reason) {
        return new RunView(feature, status, a, agent, null, reason, Instant.now(), null);
    }

    public static Answer human(String action, String command) {
        Answer a = new Answer();
        a.kind = Answer.HUMAN;
        a.id = "S-9";
        a.message = "Do this: " + action;
        a.human = new Answer.Human();
        a.human.action = action;
        a.human.command = command;
        return a;
    }
}
