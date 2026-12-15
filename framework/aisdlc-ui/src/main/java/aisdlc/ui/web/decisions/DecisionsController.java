package aisdlc.ui.web.decisions;

import aisdlc.core.AisdlcException;
import aisdlc.engine.Answer;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.questions.FeatureAccess;
import aisdlc.ui.web.stages.StagePages;
import aisdlc.ui.web.stages.StageRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The developer's decision on a typed ask ({@code patch}, {@code files}, {@code tests}; 1b 8.1), posted by the timeline's
 * decision panel and by the Q&amp;A screen's: {@code POST /r/{repo}/f/{feature}/decisions/{stepId}} with the fields
 * {@code choice} and {@code text} (WP34 and WP35 agree on exactly this). It calls
 * {@link StageRunner#choose(String, String, String, String)}, which reports the choice with {@code after} and carries the
 * run on.
 *
 * <p>A refusal never reaches the runner: the step is not the decision the run waits for, the choice is not one of its
 * choices, or a choice that needs a text got none. It renders the current stage's page with
 * status 422 and one line. On success the browser goes to that page with {@code ?result=decided}.
 */
@Controller
public class DecisionsController {

    private final FeatureTargets targets;
    private final StagePages pages;

    public DecisionsController(FeatureTargets targets, StagePages pages) {
        this.targets = targets;
        this.pages = pages;
    }

    @PostMapping("/r/{repo}/f/{feature}/decisions/{stepId}")
    public String decide(@PathVariable String repo, @PathVariable String feature, @PathVariable String stepId,
                         @RequestParam(name = "choice", required = false) String choice,
                         @RequestParam(name = "text", required = false) String text, Model model,
                         HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        StageRunner runner = targets.runner(t);
        RunView view = runner == null ? null : runner.view(feature);
        try {
            Answer.Choice picked = check(view, stepId, choice, text);
            runner.choose(feature, stepId, picked.value, text);
        } catch (AisdlcException e) {
            response.setStatus(422);
            return pages.show(StageRequest.current(t).refusal(FeatureAccess.oneLine(e.getMessage())), model);
        }
        return "redirect:/r/" + t.repoId() + "/f/" + t.feature() + "/?result=decided";
    }

    /** The choice picked, when the run waits for this decision and the choice can be taken as sent. */
    static Answer.Choice check(RunView view, String stepId, String choice, String text) {
        Answer ask = view == null ? null : view.answer();
        if (view == null || view.status() != RunView.Status.WAITING_FOR_DEVELOPER || ask == null || !ask.isChoice()
                || !stepId.equals(ask.id)) {
            throw AisdlcException.refused("This decision is not open any more: the run does not wait for step " + stepId
                    + ". Reload the page.");
        }
        Answer.Choice picked = ask.ask.choice(choice);
        if (picked == null) {
            throw AisdlcException.usage("Pick one of the choices offered.");
        }
        if (picked.needsText() && (text == null || text.isBlank())) {
            throw AisdlcException.usage("The choice '" + picked.label + "' needs a text: write the reason first.");
        }
        return picked;
    }
}
