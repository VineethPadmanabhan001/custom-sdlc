package aisdlc.ui.web.knowledge;

import aisdlc.core.AisdlcException;
import aisdlc.engine.HumanActions;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.questions.FeatureAccess;
import aisdlc.ui.web.stages.StageTexts;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/**
 * <b>Waive</b> (slice 2, 8.7; DD-28, D-073): {@code POST /r/{repo}/f/{feature}/knowledge/waive}, the button of
 * {@code aisdlc knowledge waive <id> --reason <text> [--task <task>] [--rule <Mn>]}, a human-only command (DD-5). It runs
 * {@link HumanActions#knowledgeWaive}; the controller writes no file.
 *
 * <table>
 *   <caption>The fields</caption>
 *   <tr><td>{@code id}</td><td>the skill's ID</td></tr>
 *   <tr><td>{@code reason}</td><td>why; required, and recorded</td></tr>
 *   <tr><td>{@code task}</td><td>optional: the waiver covers this task only (else the whole feature)</td></tr>
 *   <tr><td>{@code rule}</td><td>optional: the waiver covers this {@code Must} rule only, and closes the findings that
 *       cite it</td></tr>
 *   <tr><td>{@code back}</td><td>the page the form is on: {@code clarifications} or {@code plan} (the review pages), or
 *       {@code progress} (anything else)</td></tr>
 *   <tr><td>{@code confirm}</td><td>{@code yes} once confirmed; without it the answer is a confirmation page</td></tr>
 * </table>
 *
 * <p>A waiver that works redirects (303) to the page it came from with {@code ?result=waived}. A refusal (an empty reason,
 * an unknown skill, task or rule, an open agent step) is the waive page with status 422, its one-line message and the
 * reason as typed, so it can be sent again. Refused while a step runs, as every human action (B-14).
 */
@Controller
public class KnowledgeController {

    static final String WAIVE = "/r/{repo}/f/{feature}/knowledge/waive";
    static final String PAGE = "knowledge/waive";
    static final int REFUSED = 422;

    /** The result code of a waiver, on the page it goes back to. */
    public static final String RESULT = "waived";

    /** The pages a waiver is made from, each with its path under the feature and its name. */
    enum Back {
        CLARIFICATIONS("clarifications", 5),
        PLAN("plan", 6),
        PROGRESS("progress", 8),
        REVIEW("review", 9);

        final String name;
        final String path;
        final String label;

        Back(String name, int stage) {
            this.name = name;
            this.path = "/stages/" + stage;
            this.label = StageTexts.name(stage);
        }

        /** The page a {@code back} value names; the build's for any other value, so no address comes from the form. */
        static Back of(String value) {
            for (Back b : values()) {
                if (b.name.equals(value)) {
                    return b;
                }
            }
            return PROGRESS;
        }
    }

    private final FeatureTargets targets;

    public KnowledgeController(FeatureTargets targets) {
        this.targets = targets;
    }

    @PostMapping(WAIVE)
    public ModelAndView waive(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                              @RequestParam(name = "id", required = false) String id,
                              @RequestParam(name = "reason", required = false) String reason,
                              @RequestParam(name = "task", required = false) String task,
                              @RequestParam(name = "rule", required = false) String rule,
                              @RequestParam(name = "back", required = false) String back,
                              @RequestParam(name = "confirm", required = false) String confirm) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        Back to = Back.of(back);
        String skill = blankToNull(id);
        String forTask = blankToNull(task);
        String forRule = blankToNull(rule);
        String typed = reason == null ? "" : reason;
        if (skill == null) {
            return page(t, to, "", forTask, forRule, typed, "name the skill to waive");
        }
        if (typed.isBlank()) {
            return page(t, to, skill, forTask, forRule, typed, "a waiver needs a reason: it is recorded with the waiver");
        }
        if (!"yes".equals(confirm)) {
            return page(t, to, skill, forTask, forRule, typed, null);
        }
        try {
            requireSettled(t);
            targets.actions(t).knowledgeWaive(feature, skill, typed.strip(), forTask, forRule);
        } catch (AisdlcException e) {
            if (e.exitCode() == AisdlcException.INTERNAL) {
                throw e;
            }
            return page(t, to, skill, forTask, forRule, typed, e.getMessage());
        } catch (IllegalArgumentException e) {
            return page(t, to, skill, forTask, forRule, typed, e.getMessage());
        }
        RedirectView view = new RedirectView("/r/" + t.repoId() + "/f/" + t.feature() + to.path + "?result=" + RESULT,
                false, false, false);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return new ModelAndView(view);
    }

    /** The waive page: the confirmation ({@code error} null, status 200), or the refusal (status 422). */
    private static ModelAndView page(FeatureTargets.Target t, Back to, String id, String task, String rule, String reason,
                                     String error) {
        ModelAndView mav = new ModelAndView(PAGE);
        mav.addObject("w", new WaivePage(t.repoId(), t.feature(), id, task, rule, reason, to.name, to.path, to.label,
                WaivePage.question(id.isEmpty() ? "(no skill)" : id, task, rule), WaivePage.facts(t.engine(), id, task, rule),
                error == null ? null : FeatureAccess.oneLine(error)));
        if (error != null) {
            mav.setStatus(HttpStatusCode.valueOf(REFUSED));
        }
        return mav;
    }

    /** As every human action: refused while a step of the feature runs (B-14). */
    private void requireSettled(FeatureTargets.Target t) {
        if (!targets.runner(t).view(t.feature()).settled()) {
            throw AisdlcException.refused("a step of " + t.feature() + " is running; wait for it to settle, or stop it");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
