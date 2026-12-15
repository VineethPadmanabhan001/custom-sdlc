package aisdlc.ui.web.timeline;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.engine.HumanActions;
import aisdlc.engine.Lifecycle;
import aisdlc.runner.StageRunner;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.features.FeaturesController;
import aisdlc.ui.web.inputs.InputPaths;
import aisdlc.ui.web.stages.Confirmation;
import aisdlc.ui.web.stages.StagePages;
import aisdlc.ui.web.stages.StageRequest;
import aisdlc.ui.web.stages.StageTexts;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/**
 * The buttons of the run (sections 9.4, 6.2, 6.3, 6.5, 6.7; WP34), on the current stage's page. The page itself is
 * {@link aisdlc.ui.web.stages.StageController}'s since the UI redesign's step 3.
 *
 * <ul>
 *   <li><b>Run</b>, <b>Continue</b> ({@code POST .../run}) and <b>Check again</b> ({@code .../check-again}):
 *       {@code StageRunner.start}. <b>Retry</b>, <b>Resume</b>, <b>Stop agent</b>: the runner's own calls.</li>
 *   <li><b>Next</b> ({@code .../next}): {@code StageRunner.next} (O-87), then the next stage runs at once. Failing exit
 *       checks are shown with status 422 and a reason field for <b>Go on anyway</b> ({@code override=yes},
 *       {@code reason}); a blocking check refuses.</li>
 *   <li><b>Skip</b> ({@code .../skip}, {@code stage}, {@code reason}), <b>Abandon</b> ({@code .../abandon},
 *       {@code adopt=yes} for <b>Keep its work</b>), and the {@code human} and {@code stop} controls
 *       ({@code .../human/{action}}): {@code HumanActions}, the same services as the CLI commands.</li>
 * </ul>
 *
 * The human-only commands (DD-5) sit behind a confirmation: {@code data-confirm} sets {@code confirm=yes}; without
 * JavaScript a confirmation page posts the same fields again. A POST redirects to the current stage with
 * {@code ?result=<code>}; a refusal shows that page with status 422 and its one-line message. The decision panel
 * posts to WP35's {@code .../decisions/{stepId}}.
 */
@Controller
public class TimelineController {

    private static final String BASE = "/r/{repo}/f/{feature}";

    private final FeatureTargets targets;
    private final PrecheckJobs prechecks;
    private final StagePages pages;

    public TimelineController(FeatureTargets targets, PrecheckJobs prechecks, StagePages pages) {
        this.targets = targets;
        this.prechecks = prechecks;
        this.pages = pages;
    }

    /** A refused click: shown on the timeline with status 422. */
    private static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final transient Lifecycle.Moved moved;

        Refused(String message, Lifecycle.Moved moved) {
            super(message);
            this.moved = moved;
        }
    }

    /** The current stage's page with the refusal (422), its failed checks and the reason typed so far. */
    private String refused(FeatureTargets.Target t, Model model, HttpServletResponse response, String message,
                           Lifecycle.Moved moved, String reason) {
        response.setStatus(FeaturesController.REFUSED);
        return pages.show(StageRequest.current(t).refusal(message).moved(moved, reason), model);
    }

    private static String done(FeatureTargets.Target t, String code) {
        return "redirect:/r/" + t.repoId() + "/f/" + t.feature() + "/?result=" + code;
    }

    /** Runs a button's work; an {@code AisdlcException} or a bad value becomes the timeline with status 422. */
    private String act(FeatureTargets.Target t, Model model, HttpServletResponse response, String reason, Work work) {
        try {
            return done(t, work.run());
        } catch (Refused e) {
            return refused(t, model, response, e.getMessage(), e.moved, reason);
        } catch (AisdlcException | IllegalArgumentException | IllegalStateException e) {
            return refused(t, model, response, FeaturesController.oneLine(e.getMessage()), null, reason);
        }
    }

    @FunctionalInterface
    private interface Work {
        /** Does the work; returns the result code. */
        String run();
    }

    /** The confirmation page, for a human-only button posted without JavaScript (B-7). */
    private String confirm(FeatureTargets.Target t, Model model, String action, String question, String what, String yes,
                           Map<String, String> fields) {
        String base = "/r/" + t.repoId() + "/f/" + t.feature();
        Confirmation c = Confirmation.of(question, base + "/" + action, fields, yes, base + "/", "the stage");
        if (what != null) {
            c = c.fact("What happens", what);
        }
        if (fields.get("reason") != null) {
            c = c.fact("Your reason", fields.get("reason"));
        }
        model.addAttribute("c", c);
        return Confirmation.VIEW;
    }

    private static boolean confirmed(String confirm) {
        return "yes".equals(confirm);
    }

    /** The buttons of {@code HumanActions} wait until the run is settled: they are refused while it moves. */
    private static void requireSettled(StageRunner runner, String feature) {
        if (!runner.view(feature).settled()) {
            throw AisdlcException.refused("a step of " + feature + " is running; wait for it to settle, or stop it");
        }
    }

    // ---- the runner's buttons ----

    @PostMapping(BASE + "/run")
    public String run(@PathVariable("repo") String repoId, @PathVariable("feature") String feature, Model model,
                      HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        return act(t, model, response, null, () -> {
            targets.runner(t).start(feature, false);
            return "started";
        });
    }

    @PostMapping(BASE + "/check-again")
    public String checkAgain(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                             Model model, HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        return act(t, model, response, null, () -> {
            targets.runner(t).start(feature, false);
            return "checking";
        });
    }

    @PostMapping(BASE + "/retry")
    public String retry(@PathVariable("repo") String repoId, @PathVariable("feature") String feature, Model model,
                        HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        return act(t, model, response, null, () -> {
            targets.runner(t).retry(feature);
            return "retried";
        });
    }

    @PostMapping(BASE + "/resume")
    public String resume(@PathVariable("repo") String repoId, @PathVariable("feature") String feature, Model model,
                         HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        return act(t, model, response, null, () -> {
            targets.runner(t).resume(feature);
            return "resumed";
        });
    }

    @PostMapping(BASE + "/stop-agent")
    public String stopAgent(@PathVariable("repo") String repoId, @PathVariable("feature") String feature, Model model,
                            HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        return act(t, model, response, null, () -> {
            targets.runner(t).stopAgent(feature);
            return "stopping";
        });
    }

    /**
     * <b>Next</b> (9.4, DD-8, O-87). {@code override=yes} with {@code reason}: <b>Go on anyway</b> past failing exit
     * checks, recorded with the reason. A blocking check refuses even then.
     */
    @PostMapping(BASE + "/next")
    public String next(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                       @RequestParam(name = "override", required = false) String override,
                       @RequestParam(name = "reason", required = false) String reason,
                       @RequestParam(name = "confirm", required = false) String confirm,
                       Model model, HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        boolean goOn = "yes".equals(override);
        String why = reason == null ? "" : reason.strip();
        if (goOn && why.isEmpty()) {
            return refused(t, model, response, "going on anyway needs a reason", null, why);
        }
        if (!confirmed(confirm)) {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("override", goOn ? "yes" : null);
            f.put("reason", goOn ? why : null);
            return confirm(t, model, "next", goOn ? "Go on to the next stage although its checks fail?"
                    : "Move to the next stage?", goOn ? "The override is recorded with your reason, and shows in the audit "
                    + "report." : "The checks of this stage run first. A failed check is shown, and you can go on with a "
                    + "reason.", goOn ? "Go on anyway" : "Continue", f);
        }
        return act(t, model, response, why, () -> {
            Lifecycle.Moved m = targets.runner(t).next(feature, goOn ? why : null);
            if ("blocked".equals(m.status())) {
                throw new Refused("A check that your team made a blocking one has failed, so the stage cannot be left, not "
                        + "even with a reason. Fix what it names first.", m);
            }
            if (!m.ok()) {
                throw new Refused("The checks of stage " + m.from() + " (" + StageTexts.name(m.from()) + ") failed. Fix "
                        + "what they name, or go on anyway with a reason, which is recorded.", m);
            }
            return m.complete() ? "complete" : goOn ? "overridden" : "advanced";
        });
    }

    /** <b>Skip</b> a stage, with a reason (6.7: {@code state skip <stage> --reason}). */
    @PostMapping(BASE + "/skip")
    public String skip(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                       @RequestParam(name = "stage", required = false) String stage,
                       @RequestParam(name = "reason", required = false) String reason,
                       @RequestParam(name = "confirm", required = false) String confirm,
                       Model model, HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        int n;
        try {
            n = Integer.parseInt(stage == null ? "" : stage.strip());
        } catch (NumberFormatException e) {
            return refused(t, model, response, "choose the stage to skip", null, null);
        }
        String why = reason == null ? "" : reason.strip();
        if (why.isEmpty()) {
            return refused(t, model, response, "skipping a stage needs a reason", null, null);
        }
        if (!confirmed(confirm)) {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("stage", Integer.toString(n));
            f.put("reason", why);
            return confirm(t, model, "skip", "Skip stage " + n + ", " + StageTexts.name(n) + "?", "The skip is recorded with "
                    + "your reason, and shows in the audit report.", "Skip the stage", f);
        }
        return act(t, model, response, null, () -> {
            StageRunner runner = targets.runner(t);
            requireSettled(runner, feature);
            targets.actions(t).skip(feature, n, why);
            return "skipped";
        });
    }

    /** <b>Abandon</b> the open run ({@code step --abandon [--adopt]}, N-20); {@code adopt=yes} keeps its work. */
    @PostMapping(BASE + "/abandon")
    public String abandon(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                          @RequestParam(name = "adopt", required = false) String adopt,
                          @RequestParam(name = "confirm", required = false) String confirm,
                          Model model, HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        boolean keep = "yes".equals(adopt);
        if (!confirmed(confirm)) {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("adopt", keep ? "yes" : null);
            return confirm(t, model, "abandon", "Give up the open step" + (keep ? ", and keep its work?" : "?"), "The step is "
                    + "closed and its run ends. When a terminal session has it, do this only once that session has really "
                    + "ended.", "Give up the step", f);
        }
        return act(t, model, response, null, () -> {
            targets.runner(t).abandon(feature, keep);
            return keep ? "adopted" : "abandoned";
        });
    }

    // ---- the human and stop controls (6.7) ----

    /**
     * A button that runs a jar command (6.7): {@code mode-full}, {@code ingest} ({@code path}), {@code input-done}
     * (slice 2: <b>Inputs complete</b>), {@code pin} ({@code path}, {@code name}), {@code restack} ({@code onto}),
     * {@code precheck}, {@code task-done} ({@code task}), {@code split} ({@code task}, {@code reason}) and
     * {@code accept-edit} ({@code file}, {@code reason}). A path is one on this machine: quotes around it are removed, and
     * a relative one is read from the repo's root.
     */
    @PostMapping(BASE + "/human/{action}")
    public String human(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                        @PathVariable("action") String action,
                        @RequestParam(name = "path", required = false) String path,
                        @RequestParam(name = "name", required = false) String name,
                        @RequestParam(name = "onto", required = false) String onto,
                        @RequestParam(name = "task", required = false) String task,
                        @RequestParam(name = "file", required = false) String file,
                        @RequestParam(name = "reason", required = false) String reason,
                        @RequestParam(name = "confirm", required = false) String confirm,
                        Model model, HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        String p = trim(InputPaths.unquote(path));
        String why = trim(reason);
        String question;
        String what = null;
        String yes;
        switch (action) {
            case "mode-full" -> {
                question = "Continue this feature into the full workflow?";
                what = "Its plan comes next. The clarifications record is locked when the plan stage starts.";
                yes = "Continue";
            }
            case "ingest" -> {
                if (p == null) {
                    return refused(t, model, response, "give the path of the design (.docx) on this machine", null, null);
                }
                question = "Read in the design at " + p + "?";
                yes = "Read it in";
            }
            case "input-done" -> {
                question = "Say the inputs are complete?";
                what = "This stage ends at the next step, and the griller agent works from these inputs.";
                yes = "The inputs are complete";
            }
            case "pin" -> {
                if (p == null) {
                    return refused(t, model, response, "give the path of the contract (.yaml) on this machine", null,
                            null);
                }
                question = "Pin the contract at " + p + "?";
                what = "It is copied into the repo, with its path and a fingerprint.";
                yes = "Pin the contract";
            }
            case "restack" -> {
                question = "Move the phases" + (trim(onto) == null ? " onto their new base?" : " onto " + trim(onto) + "?");
                what = "The tool rebases the open phase branches and pushes them. It refuses when someone else pushed to them "
                        + "in the meantime.";
                yes = "Move the phases";
            }
            case "precheck" -> {
                question = "Run the full check now?";
                what = "It runs the whole build and its tests, and can take many minutes.";
                yes = "Run the full check";
            }
            case "task-done" -> {
                if (trim(task) == null) {
                    return refused(t, model, response, "name the task", null, null);
                }
                question = "Mark " + trim(task) + " as done by hand?";
                what = "It needs a green full check of the code. The record says you did the task.";
                yes = "Mark it done";
            }
            case "split" -> {
                if (trim(task) == null || why == null) {
                    return refused(t, model, response, "splitting a task needs the task and a reason", null, null);
                }
                question = "Ask the planner to split " + trim(task) + "?";
                what = "It is recorded as a plan revision, with your reason.";
                yes = "Split the task";
            }
            case "accept-edit" -> {
                if (trim(file) == null || why == null) {
                    return refused(t, model, response, "accepting a hand edit needs the file and a reason", null, null);
                }
                question = "Accept the hand edit of " + trim(file) + "?";
                what = "The edit stays, and is recorded with your reason.";
                yes = "Accept the edit";
            }
            default -> {
                return refused(t, model, response, "there is no button '" + action + "'", null, null);
            }
        }
        if (!confirmed(confirm)) {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("path", p);
            f.put("name", trim(name));
            f.put("onto", trim(onto));
            f.put("task", trim(task));
            f.put("file", trim(file));
            f.put("reason", why);
            return confirm(t, model, "human/" + action, question, what, yes, f);
        }
        return act(t, model, response, null, () -> {
            StageRunner runner = targets.runner(t);
            requireSettled(runner, feature);
            HumanActions actions = targets.actions(t);
            switch (action) {
                case "mode-full" -> actions.modeFull(feature);
                case "ingest" -> actions.ingest(feature, InputPaths.resolve(t.root(), p));
                case "input-done" -> {
                    boolean before = inputsDone(t);
                    actions.inputDone(feature);
                    return !before && inputsDone(t) ? "inputs-done" : "inputs-unchanged";
                }
                case "pin" -> actions.contractPin(feature, InputPaths.resolve(t.root(), p), trim(name));
                case "restack" -> actions.restack(feature, trim(onto));
                case "precheck" -> prechecks.start(t.repoId(), feature, actions);
                case "task-done" -> actions.taskDoneByHand(feature, trim(task));
                case "split" -> actions.planSplit(feature, trim(task), why);
                case "accept-edit" -> actions.acceptEdit(feature, trim(file), why);
                default -> throw new IllegalArgumentException("there is no button '" + action + "'");
            }
            return switch (action) {
                case "mode-full" -> "mode-full";
                case "ingest" -> "ingested";
                case "pin" -> "pinned";
                case "restack" -> "restacked";
                case "precheck" -> "precheck-started";
                case "task-done" -> "task-done";
                case "split" -> "split";
                default -> "edit-accepted";
            };
        });
    }

    /**
     * <b>Confirm</b> on a {@code needs} answer (slice 2, DD-30; WP66): {@code needs done <task> [--reason <text>]}, a
     * human-only command, through {@link HumanActions#needsDone}. Without {@code confirm=yes} the answer is the
     * confirmation page. A confirmation redirects (303) to the timeline with {@code needs-confirmed}, or
     * {@code needs-unchanged} when every need of the task was confirmed already. A refusal (no task, an unknown task, a
     * task with no {@code Needs}, an open agent step, a step that runs) is the timeline with status 422 and its message.
     */
    @PostMapping(BASE + "/human/needs-done")
    public ModelAndView needsDone(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                                  @RequestParam(name = "task", required = false) String task,
                                  @RequestParam(name = "reason", required = false) String reason,
                                  @RequestParam(name = "confirm", required = false) String confirm,
                                  Model model, HttpServletResponse response) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        String id = trim(task);
        String why = trim(reason);
        if (id == null) {
            return new ModelAndView(refused(t, model, response, "name the task whose needs are met", null, null));
        }
        if (!confirmed(confirm)) {
            Map<String, String> f = new LinkedHashMap<>();
            f.put("task", id);
            f.put("reason", why);
            return new ModelAndView(confirm(t, model, "human/needs-done", "Confirm that the needs of " + id + " are met?",
                    "Do this when the linked feature's phase is built, or its library is released. The confirmation is "
                            + "recorded, and the build goes on.", "Confirm", f));
        }
        try {
            requireSettled(targets.runner(t), feature);
            int before = confirmations(t);
            targets.actions(t).needsDone(feature, id, why);
            String code = confirmations(t) > before ? "needs-confirmed" : "needs-unchanged";
            RedirectView view = new RedirectView("/r/" + t.repoId() + "/f/" + t.feature() + "/?result=" + code, false,
                    false, false);
            view.setStatusCode(HttpStatus.SEE_OTHER);
            return new ModelAndView(view);
        } catch (AisdlcException | IllegalArgumentException | IllegalStateException e) {
            return new ModelAndView(refused(t, model, response, FeaturesController.oneLine(e.getMessage()), null, null));
        }
    }

    /** How many needs the developer has confirmed in the feature. */
    private static int confirmations(FeatureTargets.Target t) {
        FeatureState s = t.engine().store().read(t.feature());
        return s.needs == null ? 0 : s.needs.size();
    }

    /** True when the developer has said the inputs are complete ({@code inputs.doneAt}). */
    private static boolean inputsDone(FeatureTargets.Target t) {
        FeatureState s = t.engine().store().read(t.feature());
        return s.inputs != null && s.inputs.doneAt != null;
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
