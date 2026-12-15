package aisdlc.ui.web.retro;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.engine.Answer;
import aisdlc.engine.Engine;
import aisdlc.engine.RetroService;
import aisdlc.engine.StepEngine;
import aisdlc.runner.StageRunner;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.questions.FeatureAccess;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/**
 * The Retro screen (slice 2, 10.5; DD-32): {@code GET /r/{repo}/f/{feature}/retro} shows the evidence as signals and
 * context, the suggestions (those from the model's memory last, marked) with a copy button for each proposed text, and
 * the runs so far ({@link RetroPage}). The controller writes no file.
 *
 * <p><b>Run again</b> ({@code POST .../retro/run}, {@code confirm=yes}; without it a confirmation page) runs the retro
 * as {@code aisdlc retro} does, and calls a model only on a new signal (T-16):
 * <ul>
 *   <li>at stage 12 the retro is the stage's own step: the runner's {@code start}, as <b>Run</b> on the timeline
 *       ({@code ?result=stage-started});</li>
 *   <li>on a complete feature (in mode understand too, O-115): {@code StepEngine.retro(feature, "ui")}. A {@code done}
 *       answer called no model ({@code ?result=nothing-new}). An {@code agent} answer is an open UI step that the runner
 *       does not hold yet, so the runner's {@code resume} takes it, as it takes any such step (6.4, DD-19): a new token,
 *       then the agent's session ({@code ?result=agent-running}). Any other answer ({@code human}: commit or stash
 *       first) is shown as a refusal.</li>
 * </ul>
 * A refusal is the page with status 422 and its one-line message: before stage 12 (mode understand: before it is
 * complete), while a fix is open, while another feature's run is open, while a step of this feature is open, and while a
 * step runs (B-14), as every human action of this UI.
 */
@Controller
public class RetroController {

    private static final String BASE = "/r/{repo}/f/{feature}/retro";
    static final String PAGE = "retro/index";
    static final String CONFIRM = "retro/confirm";
    static final int REFUSED = 422;

    /** The result codes of this screen, each with its fixed sentence. */
    static final Map<String, String> RESULTS = Map.of(
            "nothing-new", "Nothing new to review: no model was called. The retro runs so far saw every signal of the "
                    + "evidence, or it holds none.",
            "agent-running", "A signal is new, so the retro agent runs. Follow it on the timeline or the Live screen; its "
                    + "suggestions show here once it reports.",
            "stage-started", "The retro step of stage 12 started, as Run on the timeline does. With no new signal it is "
                    + "done at once, and no model is called. The timeline shows its answer; Next completes the feature.");

    private final FeatureTargets targets;

    public RetroController(FeatureTargets targets) {
        this.targets = targets;
    }

    @GetMapping(BASE)
    public ModelAndView page(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                             @RequestParam(name = "result", required = false) String result) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        return show(t, FeatureAccess.sentence(RESULTS, result), null);
    }

    /** <b>Run again</b>: the retro, which calls a model only on a new signal. */
    @PostMapping(BASE + "/run")
    public ModelAndView run(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                            @RequestParam(name = "confirm", required = false) String confirm) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        if (!"yes".equals(confirm)) {
            return confirm(t, "run", "Run the retro again? It gathers the evidence again, and calls the model only when "
                    + "a signal is new: one that no retro run has seen.");
        }
        String code;
        try {
            requireSettled(t);
            code = runRetro(t);
        } catch (AisdlcException e) {
            if (e.exitCode() == AisdlcException.INTERNAL) {
                throw e;
            }
            return refused(t, e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return refused(t, e.getMessage());
        }
        RedirectView view = new RedirectView("/r/" + t.repoId() + "/f/" + t.feature() + "/retro?result=" + code, false,
                false, false);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return new ModelAndView(view);
    }

    /** Runs the retro; returns the result code. */
    private String runRetro(FeatureTargets.Target t) {
        String feature = t.feature();
        FeatureState s = t.engine().store().read(feature);
        if (s.openStep != null) {
            throw AisdlcException.refused("step " + s.openStep.id + " (" + s.openStep.kind + ") is open on the "
                    + s.openStep.frontEnd + " front end; retry, resume or abandon it on the timeline first");
        }
        StageRunner runner = targets.runner(t);
        if (!Engine.isComplete(s) && RetroService.reachable(s)) {
            runner.start(feature, false); // stage 12: the stage's own step, as Run on the timeline
            return "stage-started";
        }
        Answer a = targets.steps(t).retro(feature, StepEngine.FRONT_UI);
        String kind = a.kind == null ? "" : a.kind;
        switch (kind) {
            case Answer.DONE -> {
                return "nothing-new";
            }
            case Answer.AGENT -> {
                runner.resume(feature); // the runner takes the open UI step it does not hold, and runs the agent
                return "agent-running";
            }
            default -> {
                String command = a.human == null ? null : a.human.command;
                throw AisdlcException.refused("the retro did not start: " + (a.message == null ? kind : a.message)
                        + (command == null ? "" : " Command: " + command));
            }
        }
    }

    // ---- helpers ----

    private ModelAndView refused(FeatureTargets.Target t, String message) {
        ModelAndView mav = show(t, null, FeatureAccess.oneLine(message));
        mav.setStatus(HttpStatusCode.valueOf(REFUSED));
        return mav;
    }

    private ModelAndView show(FeatureTargets.Target t, String resultText, String error) {
        ModelAndView mav = new ModelAndView(PAGE);
        mav.addObject("page", RetroPage.build(t.repoId(), t.feature(), t.engine(), !settled(t), resultText, error));
        return mav;
    }

    /** The confirmation page of a form posted without JavaScript: the same form again, with {@code confirm=yes}. */
    private static ModelAndView confirm(FeatureTargets.Target t, String action, String question) {
        ModelAndView mav = new ModelAndView(CONFIRM);
        mav.addObject("repoId", t.repoId());
        mav.addObject("feature", t.feature());
        mav.addObject("action", action);
        mav.addObject("question", question);
        return mav;
    }

    private boolean settled(FeatureTargets.Target t) {
        return targets.runner(t).view(t.feature()).settled();
    }

    /** As every human action: refused while a step of the feature runs (B-14). */
    private void requireSettled(FeatureTargets.Target t) {
        if (!settled(t)) {
            throw AisdlcException.refused("a step of " + t.feature() + " is running; wait for it to settle, or stop it");
        }
    }
}
