package aisdlc.ui.web.pr;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.questions.FeatureAccess;
import aisdlc.ui.web.stages.Confirmation;
import aisdlc.ui.web.stages.StagePages;
import aisdlc.ui.web.stages.StageRequest;
import aisdlc.ui.web.stages.StageTexts;
import aisdlc.vcs.PrService;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The PR panel (DD-18; section 9.7): each PR of the feature with its branch, target, number, merge state and outcome; the
 * prepared PR to open in ADO, with its title and description and a copy button for each; and the forms that record what the
 * developer did there. The jar never calls ADO: the developer opens, retargets and merges, and tells the jar here.
 *
 * <p>Writes go through {@code HumanActions} ({@code pr record}, {@code pr merged}, {@code restack}) and
 * {@code PrService.status}, never to a file of this controller's own. Each of the four human-only buttons asks first: with
 * JavaScript the browser asks, without it a confirmation page does. A POST redirects to the panel with a fixed result code;
 * <b>Check merges</b> and <b>Restack</b> answer with the panel and their report (status 200); a refusal answers with the panel,
 * status 422 and one line.
 */
@Controller
public class PrController {

    static final String PAGE = "pr/index";

    static final Map<String, String> RESULTS = Map.of(
            "recorded", "The pull request's number is recorded.",
            "retargeted", "The new target is recorded.",
            "merged", "The merge is recorded.",
            "undone", "The paused restack is undone. Nothing of it was pushed.");

    /** The value of {@code from} on a form of a stage's page; any other value is the Pull requests tab. */
    static final String STAGE = "stage";

    private final FeatureTargets targets;
    private final PrActions actions;
    private final StagePages pages;

    public PrController(FeatureTargets targets, PrActions actions, StagePages pages) {
        this.targets = targets;
        this.actions = actions;
        this.pages = pages;
    }

    /** The page a form was on: the tab, or stage 7 or 10 with the phase of its pull request. */
    private record From(boolean stage, String label) {

        int number() {
            return label != null && label.matches("P\\d{1,4}") ? 10 : 7;
        }

        String phase() {
            return number() == 10 ? label : null;
        }

        /** The page's address under the feature, with {@code ?result=<code>} when there is one. */
        String path(String code) {
            if (!stage) {
                return "/pr" + (code == null ? "" : "?result=" + code);
            }
            String phase = phase();
            return "/stages/" + number() + (phase == null ? "" : "?phase=" + phase)
                    + (code == null ? "" : (phase == null ? "?" : "&") + "result=" + code);
        }

        String name() {
            return stage ? StageTexts.name(number()) : "the pull requests";
        }
    }

    /** Where the form was, from its {@code from} and the pull request it is about. */
    private static From from(FeatureTargets.Target t, String from, java.util.function.Predicate<FeatureState.Pr> which) {
        String label = "plan";
        for (FeatureState.Pr pr : t.engine().store().read(t.feature()).prs) {
            if (which.test(pr) && pr.phase != null) {
                label = pr.phase;
            }
        }
        return new From(STAGE.equals(from), label);
    }

    @GetMapping("/r/{repo}/f/{feature}/pr")
    public String page(@PathVariable String repo, @PathVariable String feature,
                       @RequestParam(name = "result", required = false) String result, Model model) {
        FeatureTargets.Target t = targets.require(repo, feature);
        return show(t, new From(false, null), model, null, null, FeatureAccess.sentence(RESULTS, result), null);
    }

    /** {@code pr record <n> --branch <b>}: the number of the PR the developer opened. */
    @PostMapping("/r/{repo}/f/{feature}/pr/record")
    public String record(@PathVariable String repo, @PathVariable String feature,
                         @RequestParam(name = "branch", required = false) String branch,
                         @RequestParam(name = "number", required = false) String number,
                         @RequestParam(name = "from", required = false) String from,
                         @RequestParam(name = "confirm", required = false) String confirm, Model model,
                         HttpServletResponse response) {
        return recordOrRetarget(repo, feature, branch, number, from, confirm, false, model, response);
    }

    /** {@code pr record <n> --branch <b> --retargeted}: the retarget the jar prepared was done in ADO. */
    @PostMapping("/r/{repo}/f/{feature}/pr/retargeted")
    public String retargeted(@PathVariable String repo, @PathVariable String feature,
                             @RequestParam(name = "branch", required = false) String branch,
                             @RequestParam(name = "number", required = false) String number,
                             @RequestParam(name = "from", required = false) String from,
                             @RequestParam(name = "confirm", required = false) String confirm, Model model,
                             HttpServletResponse response) {
        return recordOrRetarget(repo, feature, branch, number, from, confirm, true, model, response);
    }

    /** {@code pr merged <n> --outcome <o>}: the PR was merged (or abandoned), and the reviewers' verdict. */
    @PostMapping("/r/{repo}/f/{feature}/pr/merged")
    public String merged(@PathVariable String repo, @PathVariable String feature,
                         @RequestParam(name = "number", required = false) String number,
                         @RequestParam(name = "outcome", required = false) String outcome,
                         @RequestParam(name = "from", required = false) String fromPage,
                         @RequestParam(name = "confirm", required = false) String confirm, Model model,
                         HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        From from = from(t, fromPage, pr -> pr.number != null && String.valueOf(pr.number).equals(number));
        try {
            int n = number(number);
            String o = FeatureAccess.blankToNull(outcome);
            if (o != null && !PrService.OUTCOMES.contains(o)) {
                throw AisdlcException.usage("The outcome is one of " + String.join(", ", PrService.OUTCOMES) + ".");
            }
            if (!"yes".equals(confirm)) {
                Map<String, String> fields = new LinkedHashMap<>();
                fields.put("number", String.valueOf(n));
                if (o != null) {
                    fields.put("outcome", o);
                }
                return confirmation(t, from, model, "abandoned".equals(o) ? "Record that pull request " + n + " was not merged?"
                        : "Record that pull request " + n + " was merged?", "Only you can say so: the tool never looks into "
                        + "Azure DevOps. The verdict counts in the feature's measures.", "/pr/merged", "Record it", fields,
                        o == null ? null : PrPage.outcomeText(o));
            }
            actions.human(t.engine()).prMerged(t.feature(), n, o);
        } catch (AisdlcException e) {
            return refuse(t, from, model, response, e);
        }
        return redirect(t, from, "merged");
    }

    /** {@code restack --onto <target>}: after the PR below merged, the lowest open phase moves onto the new target. */
    @PostMapping("/r/{repo}/f/{feature}/pr/restack")
    public String restack(@PathVariable String repo, @PathVariable String feature,
                          @RequestParam(name = "onto", required = false) String onto,
                          @RequestParam(name = "from", required = false) String fromPage,
                          @RequestParam(name = "confirm", required = false) String confirm, Model model,
                          HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        FeatureState before = t.engine().store().read(t.feature());
        From from = from(t, fromPage, pr -> onto != null && onto.equals(PrPage.dueOnto(before, pr)));
        try {
            if (onto == null || !PrPage.dueTargets(before).contains(onto)) {
                throw AisdlcException.usage("No merged pull request below asks for a move onto that branch.");
            }
            if (!"yes".equals(confirm)) {
                return confirmation(t, from, model, "Move the lowest open phase onto " + onto + "?", "The tool rebases the "
                        + "phase's branch and pushes it. It refuses when someone else pushed to it in the meantime. Commit or "
                        + "stash your own changes first.", "/pr/restack", "Move it", Map.of("onto", onto));
            }
            PrPage.RestackReport report = PrPage.RestackReport.of(actions.human(t.engine()).restack(t.feature(), onto));
            return show(t, from, model, null, report, null, null);
        } catch (AisdlcException e) {
            return refuse(t, from, model, response, e);
        }
    }

    /**
     * {@code sync} (DD-33): <b>Bring in the latest base branch</b>. The lowest open phase is rebased onto the fetched base
     * branch and the phases above follow; a conflict pauses for help.
     */
    @PostMapping("/r/{repo}/f/{feature}/pr/sync")
    public String sync(@PathVariable String repo, @PathVariable String feature,
                       @RequestParam(name = "from", required = false) String fromPage,
                       @RequestParam(name = "confirm", required = false) String confirm, Model model,
                       HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        String base = t.engine().config().getString("branches.base", "main");
        From from = from(t, fromPage, pr -> pr.phase != null);
        try {
            if (!"yes".equals(confirm)) {
                return confirmation(t, from, model, "Bring the latest " + base + " into this feature?", "The tool fetches "
                        + base + ", rebases the lowest open phase onto it, and the phases above follow. It pushes each branch "
                        + "it moved. When a conflict stops it, it pauses, and an agent settles it when the workflow runs. "
                        + "Commit or stash your own changes first.", "/pr/sync", "Bring it in", Map.of());
            }
            PrPage.RestackReport report = PrPage.RestackReport.of(actions.human(t.engine()).sync(t.feature()));
            return show(t, from, model, null, report, null, null);
        } catch (AisdlcException e) {
            return refuse(t, from, model, response, e);
        }
    }

    /** {@code conflict undo} (DD-33; human-only): give up the paused restack. */
    @PostMapping("/r/{repo}/f/{feature}/pr/conflict-undo")
    public String conflictUndo(@PathVariable String repo, @PathVariable String feature,
                               @RequestParam(name = "from", required = false) String fromPage,
                               @RequestParam(name = "confirm", required = false) String confirm, Model model,
                               HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        FeatureState before = t.engine().store().read(t.feature());
        From from = from(t, fromPage, pr -> before.conflict != null && before.conflict.branch.equals(pr.branch));
        try {
            if (before.conflict == null) {
                throw AisdlcException.usage("No restack is paused at a conflict.");
            }
            if (!"yes".equals(confirm)) {
                return confirmation(t, from, model, "Give up the paused restack of " + before.conflict.branch + "?",
                        "The tool aborts the rebase, or puts the branch back where it was, and pushes nothing of it. Phases "
                        + "it moved earlier keep their new base. An open question of the conflict is ended. The rebased "
                        + "commits are kept under a git ref, and anything left in the files in a git stash; the result "
                        + "names both.", "/pr/conflict-undo", "Give it up", Map.of());
            }
            var undone = actions.human(t.engine()).conflictUndo(t.feature());
            return show(t, from, model, null, null, undone.text(), null);
        } catch (AisdlcException e) {
            return refuse(t, from, model, response, e);
        }
    }

    /** {@code pr status}: <b>Check merges</b>. */
    @PostMapping("/r/{repo}/f/{feature}/pr/status")
    public String status(@PathVariable String repo, @PathVariable String feature,
                         @RequestParam(name = "from", required = false) String fromPage,
                         @RequestParam(name = "label", required = false) String label, Model model,
                         HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        From from = from(t, fromPage, pr -> pr.phase != null && pr.phase.equals(label));
        try {
            PrPage.StatusReport report = PrPage.StatusReport.of(actions.status(t.engine(), t.feature()));
            return show(t, from, model, report, null, null, null);
        } catch (AisdlcException e) {
            return refuse(t, from, model, response, e);
        }
    }

    // ---- helpers ----

    private String recordOrRetarget(String repo, String feature, String branch, String number, String fromPage,
                                    String confirm, boolean retargeted, Model model, HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repo, feature);
        From from = from(t, fromPage, pr -> branch != null && branch.equals(pr.branch));
        try {
            int n = number(number);
            FeatureState state = t.engine().store().read(t.feature());
            if (branch == null || PrPage.prOf(state, branch) == null) {
                throw AisdlcException.usage("No pull request is prepared for that branch.");
            }
            if (!"yes".equals(confirm)) {
                Map<String, String> fields = new LinkedHashMap<>();
                fields.put("branch", branch);
                fields.put("number", String.valueOf(n));
                return confirmation(t, from, model, retargeted ? "Record that the target of pull request " + n + " was changed?"
                        : "Record " + n + " as the pull request of " + branch + "?", retargeted
                        ? "Do this after you changed the target in Azure DevOps." : "The number is the one Azure DevOps gave "
                        + "the pull request you opened.", retargeted ? "/pr/retargeted" : "/pr/record", "Record it", fields);
            }
            actions.human(t.engine()).prRecord(t.feature(), n, branch, retargeted);
        } catch (AisdlcException e) {
            return refuse(t, from, model, response, e);
        }
        return redirect(t, from, retargeted ? "retargeted" : "recorded");
    }

    static int number(String s) {
        try {
            int n = Integer.parseInt(s == null ? "" : s.strip());
            if (n >= 1) {
                return n;
            }
        } catch (NumberFormatException e) {
            // refused below
        }
        throw AisdlcException.usage("A pull request's number is a whole number of 1 or more.");
    }

    private static String redirect(FeatureTargets.Target t, From from, String code) {
        return "redirect:/r/" + t.repoId() + "/f/" + t.feature() + from.path(code);
    }

    private String refuse(FeatureTargets.Target t, From from, Model model, HttpServletResponse response,
                          AisdlcException e) {
        response.setStatus(422);
        return show(t, from, model, null, null, null, FeatureAccess.oneLine(e.getMessage()));
    }

    /** The page the form was on, with what was found, done, said or refused. */
    private String show(FeatureTargets.Target t, From from, Model model, PrPage.StatusReport report,
                        PrPage.RestackReport restack, String said, String error) {
        PrPage page = PrPages.build(t.engine(), t.repoId(), t.feature(), report, restack, said, error);
        if (from.stage()) {
            return pages.show(StageRequest.of(t, from.number()).phase(from.phase()).said(said).refusal(error)
                    .part("prs", page), model);
        }
        model.addAttribute("page", page);
        model.addAttribute("tab", PrTab.of(t.engine(), t.engine().store().read(t.feature()), page));
        return PAGE;
    }

    private static String confirmation(FeatureTargets.Target t, From from, Model model, String question, String what,
                                       String path, String yes, Map<String, String> fields) {
        return confirmation(t, from, model, question, what, path, yes, fields, null);
    }

    private static String confirmation(FeatureTargets.Target t, From from, Model model, String question, String what,
                                       String path, String yes, Map<String, String> fields, String verdict) {
        String base = "/r/" + t.repoId() + "/f/" + t.feature();
        Map<String, String> all = new LinkedHashMap<>(fields);
        all.put("from", from.stage() ? STAGE : "tab");
        Confirmation c = Confirmation.of(question, base + path, all, yes, base + from.path(null), from.name());
        if (verdict != null) {
            c = c.fact("How the review went", verdict);
        }
        model.addAttribute("c", c.fact("What happens", what));
        return Confirmation.VIEW;
    }
}
