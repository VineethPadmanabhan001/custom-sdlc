package aisdlc.ui.web.progress;

import aisdlc.core.AisdlcException;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.questions.FeatureAccess;
import aisdlc.ui.web.stages.Confirmation;
import aisdlc.ui.web.stages.OldAddresses;
import aisdlc.ui.web.stages.StagePages;
import aisdlc.ui.web.stages.StageRequest;
import aisdlc.ui.web.stages.StageTexts;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

/**
 * The progress screen (9.9): per phase its branch, PR, review rounds and open findings; per task its ticks, attempts and
 * last result; "red until"; an open fix; and the run, with <b>Resume</b> when the UI's own step needs it (D-044).
 *
 * <p>The page writes nothing. Two buttons run jar commands through {@code HumanActions} (6.7): <b>Run the check again</b>
 * ({@code precheck --force}; its build lines show on the live run panel) and <b>Done by hand</b>
 * ({@code task done --by-hand}). Each asks first: with JavaScript the browser asks, without it this page shows a
 * confirmation. <b>Resume</b> is a form to the timeline's {@code POST .../resume} (WP34).
 */
@Controller
public class ProgressController {

    static final Pattern TASK_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,60}$");

    private final FeatureTargets targets;
    private final ProgressActions actions;
    private final StagePages pages;

    public ProgressController(FeatureTargets targets, ProgressActions actions, StagePages pages) {
        this.targets = targets;
        this.actions = actions;
        this.pages = pages;
    }

    /** The old address of the progress screen: stage 8 shows it since the UI redesign's step 3. */
    @GetMapping("/r/{repo}/f/{feature}/progress")
    public ModelAndView page(@PathVariable String repo, @PathVariable String feature, HttpServletRequest request) {
        return OldAddresses.to(targets.require(repo, feature), 8, null, request);
    }

    /** {@code precheck --force}: the full Maven check of the tree again. */
    @PostMapping("/r/{repo}/f/{feature}/progress/precheck")
    public String precheck(@PathVariable String repo, @PathVariable String feature,
                           @RequestParam(name = "confirm", required = false) String confirm, Model model,
                           HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        if (!"yes".equals(confirm)) {
            return confirmation(t, model, "Run the full check again?", "It runs the whole build and its tests, which can take "
                    + "many minutes. Its result is recorded.", "/progress/precheck", "Run the full check");
        }
        try {
            StageRunner runner = runner(t);
            requireNoRun(runner, t);
            actions.forRepo(runner).precheckForce(t.feature(), null);
        } catch (AisdlcException e) {
            return refuse(t, model, response, e);
        }
        return done(t, "prechecked");
    }

    /** {@code task done <task> --by-hand}: the developer did the task (DD-24). */
    @PostMapping("/r/{repo}/f/{feature}/progress/tasks/{task}/done-by-hand")
    public String doneByHand(@PathVariable String repo, @PathVariable String feature, @PathVariable String task,
                             @RequestParam(name = "confirm", required = false) String confirm, Model model,
                             HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        if (!TASK_ID.matcher(task).matches()) {
            return refuse(t, model, response, AisdlcException.usage("That is not a task ID."));
        }
        if (!"yes".equals(confirm)) {
            return confirmation(t, model, "Record " + task + " as done by you?", "It needs a green full check of the code. The "
                    + "commit is not marked as AI-written.", "/progress/tasks/" + task + "/done-by-hand", "Record it");
        }
        try {
            StageRunner runner = runner(t);
            requireNoRun(runner, t);
            actions.forRepo(runner).taskDoneByHand(t.feature(), task);
        } catch (AisdlcException e) {
            return refuse(t, model, response, e);
        }
        return done(t, "task-done");
    }

    // ---- helpers ----

    /** Nothing may change the tree while an agent works on it. */
    private static void requireNoRun(StageRunner runner, FeatureTargets.Target t) {
        RunView v = runner.view(t.feature());
        if (v != null && !v.settled()) {
            throw AisdlcException.refused("A step is running. Wait for it to end, or stop the agent, first.");
        }
    }

    private StageRunner runner(FeatureTargets.Target t) {
        return targets.runner(t);
    }

    private static String done(FeatureTargets.Target t, String code) {
        return "redirect:/r/" + t.repoId() + "/f/" + t.feature() + "/stages/8?result=" + code;
    }

    private String refuse(FeatureTargets.Target t, Model model, HttpServletResponse response, AisdlcException e) {
        response.setStatus(422);
        return pages.show(StageRequest.of(t, 8).refusal(FeatureAccess.oneLine(e.getMessage())), model);
    }

    private static String confirmation(FeatureTargets.Target t, Model model, String question, String what, String path,
                                       String yes) {
        String base = "/r/" + t.repoId() + "/f/" + t.feature();
        model.addAttribute("c", Confirmation.of(question, base + path, Map.of(), yes, base + "/stages/8", StageTexts.name(8))
                .fact("What happens", what));
        return Confirmation.VIEW;
    }
}
