package aisdlc.ui.web.progress;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.engine.ReviewFindings;
import aisdlc.plan.PlanDoc;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiRunners;
import aisdlc.ui.web.knowledge.KnowledgeController;
import aisdlc.ui.web.questions.FeatureAccess;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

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

    static final String PAGE = "progress/index";
    static final Pattern TASK_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,60}$");

    static final Map<String, String> RESULTS = Map.of(
            "prechecked", "The check ran again on the tree. Its result is under \"The last check\".",
            "task-done", "The task is recorded as done by hand.",
            KnowledgeController.RESULT, "The waiver is recorded with your reason. The open findings that cite a waived "
                    + "rule are closed.");

    private final RepoRegistry repos;
    private final UiEngines engines;
    private final UiRunners runners;
    private final ProgressActions actions;

    public ProgressController(RepoRegistry repos, UiEngines engines, UiRunners runners, ProgressActions actions) {
        this.repos = repos;
        this.engines = engines;
        this.runners = runners;
        this.actions = actions;
    }

    @GetMapping("/r/{repo}/f/{feature}/progress")
    public String page(@PathVariable String repo, @PathVariable String feature,
                       @RequestParam(name = "result", required = false) String result, Model model) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        model.addAttribute("page", build(t, view(t), FeatureAccess.sentence(RESULTS, result), null));
        return PAGE;
    }

    /** {@code precheck --force}: the full Maven check of the tree again. */
    @PostMapping("/r/{repo}/f/{feature}/progress/precheck")
    public String precheck(@PathVariable String repo, @PathVariable String feature,
                           @RequestParam(name = "confirm", required = false) String confirm, Model model,
                           HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        if (!"yes".equals(confirm)) {
            return confirmation(t, model, "Run the check again",
                    "Run the full Maven check on the tree again? It takes as long as a precheck does, and its result is "
                            + "recorded.", "/progress/precheck", Map.of());
        }
        try {
            StageRunner runner = runner(t);
            requireNoRun(runner, t);
            actions.forRepo(runner).precheckForce(t.feature(), null);
        } catch (AisdlcException e) {
            return refuse(t, model, response, e);
        }
        return FeatureAccess.redirect(t, "/progress", "prechecked");
    }

    /** {@code task done <task> --by-hand}: the developer did the task (DD-24). */
    @PostMapping("/r/{repo}/f/{feature}/progress/tasks/{task}/done-by-hand")
    public String doneByHand(@PathVariable String repo, @PathVariable String feature, @PathVariable String task,
                             @RequestParam(name = "confirm", required = false) String confirm, Model model,
                             HttpServletResponse response) {
        FeatureAccess.Target t = FeatureAccess.resolve(repos, engines, repo, feature);
        if (!TASK_ID.matcher(task).matches()) {
            return refuse(t, model, response, AisdlcException.usage("That is not a task ID."));
        }
        if (!"yes".equals(confirm)) {
            return confirmation(t, model, "Task " + task + " done by hand",
                    "Record " + task + " as done by you? It needs a green check on the tree, and it is committed with no "
                            + "AI trailer.", "/progress/tasks/" + task + "/done-by-hand", Map.of());
        }
        try {
            StageRunner runner = runner(t);
            requireNoRun(runner, t);
            actions.forRepo(runner).taskDoneByHand(t.feature(), task);
        } catch (AisdlcException e) {
            return refuse(t, model, response, e);
        }
        return FeatureAccess.redirect(t, "/progress", "task-done");
    }

    // ---- helpers ----

    /** Nothing may change the tree while an agent works on it. */
    private static void requireNoRun(StageRunner runner, FeatureAccess.Target t) {
        RunView v = runner.view(t.feature());
        if (v != null && !v.settled()) {
            throw AisdlcException.refused("A run is going (" + v.status() + "). Wait for it to settle, or stop it on the "
                    + "timeline, first.");
        }
    }

    private StageRunner runner(FeatureAccess.Target t) {
        return runners.forRepoId(t.repoId());
    }

    private RunView view(FeatureAccess.Target t) {
        StageRunner runner = runner(t);
        return runner == null ? null : runner.view(t.feature());
    }

    private String refuse(FeatureAccess.Target t, Model model, HttpServletResponse response, AisdlcException e) {
        response.setStatus(422);
        model.addAttribute("page", build(t, view(t), null, FeatureAccess.oneLine(e.getMessage())));
        return PAGE;
    }

    private static String confirmation(FeatureAccess.Target t, Model model, String title, String question, String path,
                                       Map<String, String> fields) {
        model.addAttribute("confirmation", new FeatureAccess.Confirmation(title, question, t.base() + path,
                new LinkedHashMap<>(fields), t.base() + "/progress"));
        return "questions/confirm";
    }

    private ProgressPage build(FeatureAccess.Target t, RunView view, String resultText, String error) {
        Engine engine = t.engine();
        PlanDoc plan = null;
        String planProblem = null;
        Path planFile = engine.paths().planMd(t.feature());
        if (!Files.isRegularFile(planFile)) {
            planProblem = "There is no plan.md yet, so tasks show only what the state knows of them.";
        } else {
            try {
                plan = PlanDoc.read(planFile);
            } catch (RuntimeException e) {
                planProblem = "plan.md cannot be read, so tasks show only what the state knows of them.";
            }
        }
        int perAgent = 2;
        String escalation = "aisdlc:builder-opus";
        try {
            perAgent = engine.config().getInt("build.attemptsPerAgent", 2);
            escalation = engine.config().getString("agents.build-escalation", escalation);
        } catch (RuntimeException e) {
            // the defaults of the engine stay
        }
        FeatureState state = engine.state(t.feature());
        Function<String, ReviewFindings> findings = phase -> findings(engine, t, phase);
        return ProgressPage.of(t.repoId(), state, plan, planProblem, findings, perAgent, escalation, view, resultText, error)
                .withKnowledge(state, findings);
    }

    private static ReviewFindings findings(Engine engine, FeatureAccess.Target t, String phaseId) {
        try {
            return ReviewFindings.read(engine.paths(), t.feature(), phaseId);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
