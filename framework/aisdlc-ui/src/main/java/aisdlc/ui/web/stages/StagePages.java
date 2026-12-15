package aisdlc.ui.web.stages;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.engine.DepsSteps;
import aisdlc.engine.DocumentVersions;
import aisdlc.engine.Engine;
import aisdlc.engine.GrillStage;
import aisdlc.engine.Links;
import aisdlc.engine.Stages;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.inputs.InputsPage;
import aisdlc.ui.web.live.LiveController;
import aisdlc.ui.web.live.WaitingRequests;
import aisdlc.ui.web.pr.PrPages;
import aisdlc.ui.web.progress.ProgressPages;
import aisdlc.ui.web.questions.FeatureAccess;
import aisdlc.ui.web.documents.DocumentsPage;
import aisdlc.ui.web.questions.QuestionsPage;
import aisdlc.ui.web.retro.RetroPage;
import aisdlc.ui.web.review.ReviewPages;
import aisdlc.ui.web.sessions.TerminalSessions;
import aisdlc.ui.web.timeline.PrecheckJobs;
import aisdlc.ui.web.timeline.TimelineModel;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

/**
 * Builds a stage's page (UI redesign plan, step 3): {@link StagePage} as {@code stagePage}; on the current stage the run's
 * box, "Your turn" and the agent activity; and the model of the stage's work area, under its own name: {@code inputs} (1),
 * {@code differences} (3), {@code questions} (4), {@code review} (5 and 6), {@code prs} (7 and 10), {@code progress} (8),
 * {@code findings} (9), {@code measures} (11) and {@code retro} (12). Stage 2 has none: its form is its "Your turn".
 *
 * <p>The screens' controllers show a refusal or a report through it too, so every POST answers with the page it came
 * from. It reads only. What it does not need for every page is optional, so that a screen's {@code @WebMvcTest} slice can
 * load it alone.
 */
@Component
public class StagePages {

    /** The template. */
    public static final String VIEW = "stage/page";

    /** The result codes of <b>Next</b> that left the stage; with them the page shows what its exit checks warned about. */
    static final List<String> ADVANCE_RESULTS = List.of("advanced", "overridden", "complete");

    /** The stage in which the griller agent asks. */
    static final int QUESTIONS = 4;

    /** What the Next card of stage 4 says while the griller never ran: {@code state advance} warns of the same. */
    static final String NOT_ASKED = "The questioning agent has not run yet, so nobody has looked for open questions in the "
            + "inputs. Run it first, or continue without questions.";

    private final FeatureTargets targets;
    private final ObjectProvider<TerminalSessions> sessions;
    private final ObjectProvider<PrecheckJobs> prechecks;
    private final ObjectProvider<WaitingRequests> waiting;

    public StagePages(FeatureTargets targets, ObjectProvider<TerminalSessions> sessions,
                      ObjectProvider<PrecheckJobs> prechecks, ObjectProvider<WaitingRequests> waiting) {
        this.targets = targets;
        this.sessions = sessions;
        this.prechecks = prechecks;
        this.waiting = waiting;
    }

    /** Fills the model; returns the template. 404 for a stage the feature's workflow does not have. */
    public String show(StageRequest r, Model model) {
        return show(r, view(r.target), model);
    }

    /** As the other, for a given view of the run: tests show each kind of answer through it. */
    public String show(StageRequest r, RunView view, Model model) {
        model.addAllAttributes(model(r, view));
        return VIEW;
    }

    /** What a feature waits for, in the words of its stage page, for the features list (UI redesign plan, step 10). */
    public StageTurn turn(FeatureTargets.Target t, FeatureState s) {
        RunView view = view(t);
        TimelineModel.Box box = TimelineModel.box(s, view);
        return StageTurn.of(s.stage, box, box.question() != null ? questions(t, view, null) : null, done(s));
    }

    /** The run's view; idle with nothing to say when the runner has none. */
    private RunView view(FeatureTargets.Target t) {
        StageRunner runner = targets.runner(t);
        RunView v = runner == null ? null : runner.view(t.feature());
        return v != null ? v : new RunView(t.feature(), RunView.Status.IDLE, null, null, null, null, Instant.now(), null);
    }

    private Map<String, Object> model(StageRequest r, RunView view) {
        FeatureTargets.Target t = r.target;
        FeatureState s = t.engine().store().read(t.feature());
        boolean complete = Engine.isComplete(s);
        int last = FeatureState.MODE_UNDERSTAND.equals(s.mode) ? Stages.LAST_UNDERSTAND : Stages.LAST;
        int now = now(s);
        int stage = r.stage == null ? now : r.stage;
        if (stage < 1 || stage > last) {
            throw new NotFoundException("this feature's workflow has no stage " + stage);
        }
        String nowPhase = "P" + Math.max(1, s.phase);
        String phase = !Stages.isPhaseStage(stage) ? null : phaseOf(s, r.phase) != null ? r.phase : nowPhase;
        TimelineModel.Box box = TimelineModel.box(s, view);
        String when = when(s, stage, phase, now, nowPhase, complete);
        boolean current = "current".equals(when);

        Map<String, Object> m = new LinkedHashMap<>();
        QuestionsPage questions = stage == QUESTIONS || current && box.question() != null ? questions(t, view, r.track) : null;
        StageRecord record = "not-reached".equals(when) ? null
                : StageRecord.of(t.engine(), s, t.repoId(), stage, phase, current);
        m.put("record", record);
        m.put("stagePage", page(t, s, stage, last, phase, when, now, nowPhase, complete, box, view, record));
        m.put("repoId", t.repoId());
        m.put("feature", t.feature());
        m.put("resultText", r.resultText != null ? r.resultText : StageResults.sentence(stage, r.resultCode));
        m.put("refusal", r.refusal);
        m.put("moved", r.moved);
        m.put("movedFailures", r.moved == null ? List.of() : r.moved.failures().stream().map(StageTexts::check).toList());
        m.put("overrideReason", r.overrideReason == null ? "" : r.overrideReason);
        m.put("advanceWarnings", r.resultCode != null && ADVANCE_RESULTS.contains(r.resultCode)
                ? TimelineModel.advanceWarnings(s) : List.of());
        // the run's box is on the current stage's page only: a page of another stage offers no button of the run
        if (current || complete && stage == now) {
            m.put("box", box);
            m.put("turn", StageTurn.of(s.stage, box, questions, done(s)));
            m.put("numbered", done(s).pullRequest());
            m.put("said", StageTurn.message(box));
            m.put("reason", StageTurn.reason(box.reason()));
            m.put("inputsDoneAt", s.inputs == null ? null : s.inputs.doneAt);
            m.put("leaseUntil", s.openStep == null ? null : s.openStep.leaseUntil);
            m.put("linked", box.human() != null && box.human().kind() == TimelineModel.HumanKind.NEEDS ? linked(t) : List.of());
            m.put("activity", activity(t, view, stage));
            PrecheckJobs jobs = prechecks.getIfAvailable();
            m.put("precheck", jobs == null ? null : jobs.status(t.repoId(), t.feature()).orElse(null));
            TerminalSessions ts = sessions.getIfAvailable();
            m.put("watchSession", view.status() == RunView.Status.HELD_ELSEWHERE && ts != null
                    ? ts.newestLive(t.root()).orElse(null) : null);
        }
        m.put("settled", view.settled());
        work(m, t, s, stage, phase, view, questions, r);
        m.putAll(r.parts);
        return m;
    }

    private static StageTurn.Done done(FeatureState s) {
        String phase = s.stage == 7 ? null : "P" + Math.max(1, s.phase);
        boolean numbered = s.prs.stream().anyMatch(p -> p.number != null && java.util.Objects.equals(p.phase, phase));
        return new StageTurn.Done(s.inputs != null && s.inputs.doneAt != null, s.contract != null && s.contract.pinnedSha256 != null,
                numbered);
    }

    // ---- the work area ----

    private void work(Map<String, Object> m, FeatureTargets.Target t, FeatureState s, int stage, String phase, RunView view,
                      QuestionsPage questions, StageRequest r) {
        Engine e = t.engine();
        switch (stage) {
            case 1 -> {
                if (!r.parts.containsKey("inputs")) {
                    m.put("inputs", InputsPage.build(t.repoId(), t.feature(), e, !view.settled(), null, null, null, null));
                }
            }
            case 3 -> m.put("differences", DifferencesPage.of(e, t.feature()));
            case 4 -> m.put("questions", questions);
            case 5, 6 -> {
                if (!r.parts.containsKey("review")) {
                    m.put("review", ReviewPages.load(e, t.repoId(), t.feature(), stage == 5 ? "clarifications" : "plan"));
                }
                String id = stage == 5 ? "clarifications" : "plan";
                m.put("version", DocumentVersions.of(s, id + ".md").size());
                m.put("compare", DocumentsPage.compare(s, "/r/" + t.repoId() + "/f/" + t.feature(), id));
                if (stage == Stages.LAST_UNDERSTAND && FeatureState.MODE_UNDERSTAND.equals(s.mode) && Engine.isComplete(s)) {
                    // mode understand has no stage 12: its retro runs on request once it is complete (O-115)
                    m.put("retro", RetroPage.build(t.repoId(), t.feature(), e, !view.settled(), null, null));
                }
            }
            case 7, 10 -> {
                if (!r.parts.containsKey("prs")) {
                    m.put("prs", PrPages.build(e, t.repoId(), t.feature(), null, null, null, null));
                }
                m.put("prLabel", stage == 7 ? "plan" : phase);
            }
            case 8 -> m.put("progress", ProgressPages.build(e, t.repoId(), t.feature(), view));
            case 9 -> m.put("findings", FindingsPage.of(e, s, phase));
            case 11 -> m.put("measures", MeasuresPage.of(e, t.feature()));
            case 12 -> m.put("retro", RetroPage.build(t.repoId(), t.feature(), e, !view.settled(), null, null));
            default -> {
                // stage 2 has no work area beside its "Your turn"
            }
        }
    }

    private static QuestionsPage questions(FeatureTargets.Target t, RunView view, String track) {
        return QuestionsPage.build(new FeatureAccess.Target(t.repoId(), t.feature(), t.engine()), view, null, null, null,
                null, QuestionsPage.track(track));
    }

    // ---- the header ----

    private StagePage page(FeatureTargets.Target t, FeatureState s, int stage, int last, String phase, String when, int now,
                           String nowPhase, boolean complete, TimelineModel.Box box, RunView view, StageRecord record) {
        StageTexts.Text text = StageTexts.of(stage);
        String base = "/r/" + t.repoId() + "/f/" + t.feature();
        List<StagePage.PhaseLink> phases = new ArrayList<>();
        if (phase != null && s.phases.size() > 1) {
            for (FeatureState.Phase p : s.phases) {
                phases.add(new StagePage.PhaseLink(p.id, base + "/stages/" + stage + "?phase=" + p.id, p.id.equals(phase)));
            }
        }
        FeatureState.Phase shown = phaseOf(s, phase);
        String heading = text.name() + (phase == null ? "" : ", phase " + phase.substring(1)
                + (shown == null || shown.title == null || shown.title.isBlank() ? "" : ": " + shown.title.strip()));
        String nowText = complete ? "The feature is complete." : "The workflow is now at stage " + now + ", "
                + StageTexts.name(now) + (Stages.isPhaseStage(now) ? ", phase " + nowPhase.substring(1) : "") + ".";
        List<TimelineModel.Badge> notes = new ArrayList<>();
        boolean skippable = false;
        for (TimelineModel.StageRow row : TimelineModel.rows(s, noDesignTable(t, s, box))) {
            if (row.stage() == stage) {
                for (TimelineModel.Badge b : row.badges()) {
                    // an override or a skip stands in the record's decisions, with its time, once the history has it
                    boolean told = record != null && record.decisions().stream().anyMatch(e -> "override".equals(b.kind())
                            ? "Override".equals(e.mark()) : "skipped".equals(b.kind()) && "Skip".equals(e.mark()));
                    if (!told) {
                        notes.add(b);
                    }
                }
                if (stage == QUESTIONS && "done".equals(when) && !GrillStage.ran(s)) {
                    notes.add(new TimelineModel.Badge("not-asked", "warn", "left before the questioning agent ran"));
                }
                skippable = row.skippable() && view.settled() && ("current".equals(when) || "not-reached".equals(when))
                        && (phase == null || phase.equals(nowPhase));
            }
        }
        return new StagePage(t.repoId(), t.feature(), s.mode, stage, last, text, heading, pill(when, stage, box), phase,
                phases, when, complete, nowText, base + "/", facts(s, stage, phase, text, shown, record), notes, notices(t, s),
                skippable, "current".equals(when) ? next(s, last, box, view) : null);
    }

    private static List<StagePage.Fact> facts(FeatureState s, int stage, String phase, StageTexts.Text text,
                                              FeatureState.Phase shown, StageRecord record) {
        List<StagePage.Fact> f = new ArrayList<>();
        f.add(new StagePage.Fact("Done by", text.doneBy(), false));
        if (!text.agent()) {
            f.add(new StagePage.Fact("Model", "None", false));
        }
        if (stage == 4 && s.grill.round > 0) {
            f.add(new StagePage.Fact("Round", String.valueOf(s.grill.round), false));
        }
        if (stage == 9 && shown != null && shown.review != null && shown.review.rounds > 0) {
            f.add(new StagePage.Fact("Round", String.valueOf(shown.review.rounds), false));
        }
        if (shown != null && shown.branch != null) {
            f.add(new StagePage.Fact("Branch", shown.branch, true));
        }
        if (record != null && record.ai() != null && !record.ai().models().isEmpty()) {
            f.add(new StagePage.Fact("Model", record.ai().models(), false));
        }
        StageVisits.Visit v = StageVisits.of(s, stage, phase);
        if (v != null && v.left() != StageVisits.Left.SKIPPED) {
            Times when = Times.local();
            if (v.openedAt() != null) {
                f.add(new StagePage.Fact("Stage opened", when.at(v.openedAt()), false));
            }
            if (v.closedAt() != null) {
                f.add(new StagePage.Fact("Closed", when.at(v.closedAt()), false));
            }
        }
        f.add(new StagePage.Fact("In the terminal", text.command(), true));
        return f;
    }

    /** The state in two or three words, beside "Stage 4 of 12". */
    static StagePage.Pill pill(String when, int stage, TimelineModel.Box box) {
        if (!"current".equals(when)) {
            return switch (when) {
                case "done" -> new StagePage.Pill("Done", "ok");
                case "skipped" -> new StagePage.Pill("Skipped", "");
                default -> new StagePage.Pill("Not started", "");
            };
        }
        return switch (RunView.Status.valueOf(box.status())) {
            case STEPPING -> new StagePage.Pill("Tool working", "brand");
            case AGENT_RUNNING -> new StagePage.Pill("Agent working", "brand");
            case WAITING_FOR_APPROVAL -> new StagePage.Pill("Agent waiting for you", "warn");
            case WAITING_FOR_DEVELOPER -> new StagePage.Pill("Waiting for you", "warn");
            case HELD_ELSEWHERE -> new StagePage.Pill("Running in a terminal", "brand");
            case ENGINE_PROBLEM -> new StagePage.Pill("Agent stopped, needs you", "warn");
            case NEEDS_RESUME -> new StagePage.Pill("Cut off, needs you", "warn");
            case IDLE -> {
                if (box.stopKind() != null || !box.stopOptions().isEmpty()) {
                    yield new StagePage.Pill("Stopped, needs you", "warn");
                }
                if (box.main() == TimelineModel.Main.NEXT) {
                    yield stage == 5 || stage == 6 ? new StagePage.Pill("Ready for your review", "warn")
                            : new StagePage.Pill("Done, ready to move on", "ok");
                }
                yield box.human() != null ? new StagePage.Pill("Waiting for you", "warn")
                        : new StagePage.Pill("Ready to start", "brand");
            }
        };
    }

    // ---- where a stage stands ----

    /**
     * The stage whose page shows where the feature is: its own; the last one once it is complete; and at stage 0, which has
     * no page, the first stage its workflow does not skip (1, or a later one for a quick change).
     */
    public static int now(FeatureState s) {
        int last = FeatureState.MODE_UNDERSTAND.equals(s.mode) ? Stages.LAST_UNDERSTAND : Stages.LAST;
        if (Engine.isComplete(s)) {
            return last;
        }
        int at = s.stage;
        while (s.stage == 0 && at < last && (at == 0 || skipped(s, at, null))) {
            at++;
        }
        return Math.max(1, at);
    }

    /** done, current, skipped or not-reached: a phase stage for the phase shown, which may be over or still to come. */
    static String when(FeatureState s, int stage, String phase, int now, String nowPhase, boolean complete) {
        boolean skipped = skipped(s, stage, phase);
        if (complete) {
            return skipped ? "skipped" : "done";
        }
        int at = now;
        if (phase != null && Stages.isPhaseStage(now) && !phase.equals(nowPhase)) {
            // another phase of the same loop: an earlier one is over, a later one is still to come
            at = StageVisits.phaseNumber(phase) < StageVisits.phaseNumber(nowPhase) ? Stages.LAST : 0;
        }
        if (stage == at) {
            return "current";
        }
        return skipped ? "skipped" : stage < at ? "done" : "not-reached";
    }

    private static boolean skipped(FeatureState s, int stage, String phase) {
        for (FeatureState.Skip k : s.skipped) {
            if (k.stage == stage && (phase == null || k.phase == null || k.phase.equals(phase))) {
                return true;
            }
        }
        return false;
    }

    private static FeatureState.Phase phaseOf(FeatureState s, String phase) {
        for (FeatureState.Phase p : s.phases) {
            if (phase != null && phase.equals(p.id)) {
                return p;
            }
        }
        return null;
    }

    // ---- the card that leads on ----

    /** What comes after the current stage, as the engine moves on (Lifecycle: skipped stages are passed). */
    static StagePage.Next next(FeatureState s, int last, TimelineModel.Box box, RunView view) {
        if (box.complete()) {
            return null;
        }
        int to = s.stage;
        int phase = Math.max(1, s.phase);
        boolean further = false;
        do {
            if (to == Stages.PHASE_LAST && phase < Math.max(1, s.phases.size())) {
                phase++;
                to = Stages.PHASE_FIRST;
                further = true;
            } else {
                to++;
            }
        } while (to <= last && skipped(s, to, Stages.isPhaseStage(to) ? "P" + phase : null));
        boolean end = to > last;
        String title;
        String text;
        String button;
        if (end) {
            title = "Last step: complete the feature";
            text = last == Stages.LAST_UNDERSTAND
                    ? "The record stays here. You can continue the feature into the full workflow afterwards."
                    : "The suggestions stay here afterwards, and the retro can still be run again when review comments "
                    + "arrive.";
            button = "Complete the feature";
        } else {
            title = "Next: " + to + " " + StageTexts.name(to) + (Stages.isPhaseStage(to) ? ", phase " + phase : "");
            text = further ? "You do not have to wait for the merge. Phase " + phase + " is built on its own branch on top of "
                    + "phase " + (phase - 1) + ", and gets its own pull request." : StageTexts.of(to).coming();
            button = further ? "Continue to phase " + phase : "Continue to stage " + to;
        }
        String blocked = box.showNext() ? null : switch (view.status()) {
            case WAITING_FOR_DEVELOPER -> "The run waits for you. Answer above, or give the step up, and then go on.";
            case ENGINE_PROBLEM, NEEDS_RESUME -> "A step is open. Finish it or give it up above, and then go on.";
            case HELD_ELSEWHERE -> "A terminal session has this step. You can go on once it ends.";
            default -> "You can go on once this step ends.";
        };
        return new StagePage.Next(title, text, box.showNext() ? button : null, blocked,
                s.stage == QUESTIONS && !GrillStage.ran(s) && s.openStep == null && view.settled() ? NOT_ASKED : null, box.nextHighlighted(),
                box.nextHighlighted() && box.showNext() && (s.stage == 5 || s.stage == 6));
    }

    // ---- what a developer should know ----

    private static List<StagePage.Notice> notices(FeatureTargets.Target t, FeatureState s) {
        List<StagePage.Notice> out = new ArrayList<>();
        if (depsMapNotBuilt(t, s)) {
            out.add(new StagePage.Notice("deps-map-badge", "Dependency map not built", "The tool could not read the "
                    + "internal libraries this service uses. Work goes on; agents know less about them."));
        }
        List<String> late = s.knowledge == null ? null : s.knowledge.newSinceClarifications;
        if (late != null && !late.isEmpty()) {
            out.add(new StagePage.Notice("new-knowledge", "New team knowledge since the clarifications",
                    String.join(", ", late) + (late.size() == 1
                            ? " was first matched after stage 5. Its rules reach the tasks it fits."
                            : " were first matched after stage 5. Their rules reach the tasks they fit.")));
        }
        return out;
    }

    /**
     * Slice 2, DD-29 (WP62): {@code deps.internalGroups} is set, the repo has a {@code pom.xml}, the map's moment has
     * passed, and there is no map or it failed. The page reads only; a configuration it cannot read shows no notice.
     */
    private static boolean depsMapNotBuilt(FeatureTargets.Target t, FeatureState s) {
        try {
            return new DepsSteps(t.engine()).notBuilt(s);
        } catch (AisdlcException e) {
            return false;
        }
    }

    /**
     * Stage 3's note (slice 2, T-7): the feature has no design once stage 1 is over (stage 3 then has no mapping table to
     * check), or the last answer says so.
     */
    private static boolean noDesignTable(FeatureTargets.Target t, FeatureState s, TimelineModel.Box box) {
        if (box.message() != null && box.message().contains(TimelineModel.NO_DESIGN_TABLE)) {
            return true;
        }
        return s.stage > 1 && !Files.isRegularFile(t.engine().paths().designManifest(t.feature()));
    }

    /** The features this one waits for, in their own repos (slice 2, DD-30; mock-up 24). */
    private List<StagePage.Linked> linked(FeatureTargets.Target t) {
        List<StagePage.Linked> out = new ArrayList<>();
        try {
            for (Links.Linked x : new Links(t.engine()).linkedFeatures(t.feature())) {
                int at = x.state().stage;
                String where = Engine.isComplete(x.state()) ? "Complete" : at < 1 ? "Just started" : "Stage " + at + ", "
                        + StageTexts.name(at) + (Stages.isPhaseStage(at) ? ", phase " + Math.max(1, x.state().phase) : "");
                out.add(new StagePage.Linked(x.feature(), String.valueOf(x.root()), where, targets.shows(x.root())
                        .map(r -> "/r/" + r.id() + "/f/" + x.feature() + "/").orElse(null)));
            }
        } catch (RuntimeException e) {
            return List.of(); // another repo's state that cannot be read: the message still says what is waited for
        }
        return out;
    }

    private StageActivity activity(FeatureTargets.Target t, RunView view, int stage) {
        WaitingRequests w = waiting.getIfAvailable();
        List<LiveController.Approval> approvals = w == null ? List.of() : w.of(t.repoId(), t.feature());
        return StageActivity.of(targets.runner(t), t.feature(), view, approvals, StageTexts.of(stage).noAgent());
    }
}
