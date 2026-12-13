package aisdlc.ui.web.pr;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.engine.Engine;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiEngines;
import aisdlc.ui.web.questions.FeatureAccess;
import aisdlc.vcs.PrService;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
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
            "recorded", "The PR number is recorded.",
            "retargeted", "The retarget is recorded.",
            "merged", "The merge is recorded.");

    /** The longest PR file read, in characters. */
    static final int MAX_FILE = 200_000;

    private final RepoRegistry repos;
    private final UiEngines engines;
    private final PrActions actions;

    public PrController(RepoRegistry repos, UiEngines engines, PrActions actions) {
        this.repos = repos;
        this.engines = engines;
        this.actions = actions;
    }

    @GetMapping("/r/{repo}/f/{feature}/pr")
    public String page(@PathVariable String repo, @PathVariable String feature,
                       @RequestParam(name = "result", required = false) String result, Model model) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        model.addAttribute("page", build(t, null, null, FeatureAccess.sentence(RESULTS, result), null));
        return PAGE;
    }

    /** {@code pr record <n> --branch <b>}: the number of the PR the developer opened. */
    @PostMapping("/r/{repo}/f/{feature}/pr/record")
    public String record(@PathVariable String repo, @PathVariable String feature,
                         @RequestParam(name = "branch", required = false) String branch,
                         @RequestParam(name = "number", required = false) String number,
                         @RequestParam(name = "confirm", required = false) String confirm, Model model,
                         HttpServletResponse response) {
        return recordOrRetarget(repo, feature, branch, number, confirm, false, model, response);
    }

    /** {@code pr record <n> --branch <b> --retargeted}: the retarget the jar prepared was done in ADO. */
    @PostMapping("/r/{repo}/f/{feature}/pr/retargeted")
    public String retargeted(@PathVariable String repo, @PathVariable String feature,
                             @RequestParam(name = "branch", required = false) String branch,
                             @RequestParam(name = "number", required = false) String number,
                             @RequestParam(name = "confirm", required = false) String confirm, Model model,
                             HttpServletResponse response) {
        return recordOrRetarget(repo, feature, branch, number, confirm, true, model, response);
    }

    /** {@code pr merged <n> --outcome <o>}: the PR was merged (or abandoned), and the reviewers' verdict. */
    @PostMapping("/r/{repo}/f/{feature}/pr/merged")
    public String merged(@PathVariable String repo, @PathVariable String feature,
                         @RequestParam(name = "number", required = false) String number,
                         @RequestParam(name = "outcome", required = false) String outcome,
                         @RequestParam(name = "confirm", required = false) String confirm, Model model,
                         HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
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
                return confirmation(t, model, "Record PR " + n + " as merged",
                        "Record that PR " + n + " was merged" + (o == null ? "" : ", with the outcome " + o) + "? Only you "
                                + "can say so; the jar does not look at ADO.", "/pr/merged", fields);
            }
            actions.human(t.engine()).prMerged(t.feature(), n, o);
        } catch (AisdlcException e) {
            return refuse(t, model, response, e);
        }
        return FeatureAccess.redirect(t, "/pr", "merged");
    }

    /** {@code restack --onto <target>}: after the PR below merged, the lowest open phase moves onto the new target. */
    @PostMapping("/r/{repo}/f/{feature}/pr/restack")
    public String restack(@PathVariable String repo, @PathVariable String feature,
                          @RequestParam(name = "onto", required = false) String onto,
                          @RequestParam(name = "confirm", required = false) String confirm, Model model,
                          HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        try {
            if (onto == null || !PrPage.dueTargets(t.engine().store().read(t.feature())).contains(onto)) {
                throw AisdlcException.usage("No merged PR below asks for a restack onto that branch.");
            }
            if (!"yes".equals(confirm)) {
                return confirmation(t, model, "Restack onto " + onto,
                        "Rebase the lowest open phase onto " + onto + " and push it with lease? The working tree must be "
                                + "clean.", "/pr/restack", Map.of("onto", onto));
            }
            PrPage.RestackReport report = PrPage.RestackReport.of(actions.human(t.engine()).restack(t.feature(), onto));
            model.addAttribute("page", build(t, null, report, null, null));
            return PAGE;
        } catch (AisdlcException e) {
            return refuse(t, model, response, e);
        }
    }

    /** {@code pr status}: <b>Check merges</b>. */
    @PostMapping("/r/{repo}/f/{feature}/pr/status")
    public String status(@PathVariable String repo, @PathVariable String feature, Model model,
                         HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        try {
            PrPage.StatusReport report = PrPage.StatusReport.of(actions.status(t.engine(), t.feature()));
            model.addAttribute("page", build(t, report, null, null, null));
            return PAGE;
        } catch (AisdlcException e) {
            return refuse(t, model, response, e);
        }
    }

    // ---- helpers ----

    private String recordOrRetarget(String repo, String feature, String branch, String number, String confirm,
                                    boolean retargeted, Model model, HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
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
                return confirmation(t, model, retargeted ? "Record the retarget of PR " + n : "Record PR " + n,
                        retargeted ? "Record that PR " + n + " was retargeted in ADO?" : "Record " + n + " as the number of "
                                + "the PR of " + branch + "?", retargeted ? "/pr/retargeted" : "/pr/record", fields);
            }
            actions.human(t.engine()).prRecord(t.feature(), n, branch, retargeted);
        } catch (AisdlcException e) {
            return refuse(t, model, response, e);
        }
        return FeatureAccess.redirect(t, "/pr", retargeted ? "retargeted" : "recorded");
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
        throw AisdlcException.usage("A PR number is a whole number of 1 or more.");
    }

    private String refuse(FeatureAccess.Target t, Model model, HttpServletResponse response, AisdlcException e) {
        response.setStatus(422);
        model.addAttribute("page", build(t, null, null, null, FeatureAccess.oneLine(e.getMessage())));
        return PAGE;
    }

    private static String confirmation(FeatureAccess.Target t, Model model, String title, String question, String path,
                                       Map<String, String> fields) {
        model.addAttribute("confirmation", new FeatureAccess.Confirmation(title, question, t.base() + path, fields,
                t.base() + "/pr"));
        return "questions/confirm";
    }

    private PrPage build(FeatureAccess.Target t, PrPage.StatusReport report, PrPage.RestackReport restack,
                         String resultText, String error) {
        Engine engine = t.engine();
        FeatureState state = engine.store().read(t.feature());
        Function<FeatureState.Pr, String> files = pr -> prFile(engine, t.feature(), pr);
        return PrPage.of(t.repoId(), state, files, report, restack, resultText, error);
    }

    /** The PR file of a PR (title, blank line, description), or null when there is none. */
    private static String prFile(Engine engine, String feature, FeatureState.Pr pr) {
        try {
            Path file = engine.paths().prFile(feature, Paths.shortName(pr.branch));
            if (!Files.isRegularFile(file)) {
                return null;
            }
            String text = TextFiles.read(file);
            return text.length() <= MAX_FILE ? text : text.substring(0, MAX_FILE);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
