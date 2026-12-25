package aisdlc.ui;

import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.web.stages.StageFacts;
import aisdlc.ui.web.stages.StagePages;
import aisdlc.ui.web.stages.StageTexts;
import aisdlc.ui.web.timeline.TimelineModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What the shell shows beyond the URL (UI redesign plan, step 2): the feature header with its stage list, and the
 * "Needs you" count. Both read state files, so {@link ShellView} computes them only when a page is drawn.
 */
public final class ShellDetails {

    /** Run states in which an agent or a terminal has the turn, or an approval (counted on its own) waits. */
    private static final Set<RunView.Status> NOT_YOUR_TURN = Set.of(RunView.Status.STEPPING, RunView.Status.AGENT_RUNNING,
            RunView.Status.HELD_ELSEWHERE, RunView.Status.WAITING_FOR_APPROVAL);

    private ShellDetails() {
    }

    /**
     * One row of the stage list.
     *
     * @param stage  the engine's number
     * @param name   the display name
     * @param group  the group it is shown under
     * @param state  done, current, not-reached or skipped (the timeline's words)
     * @param href   its page
     * @param phase  the phase, on the current row of a phase stage; else null
     * @param line   what the stage came to, in a few words (gap G9), or null
     */
    public record StageItem(int stage, String name, String group, String state, String href, String phase, String line) {

        public boolean current() {
            return "current".equals(state);
        }

        /** The words a screen reader says for the row's icon. */
        public String stateText() {
            return switch (state) {
                case "done" -> "Done";
                case "current" -> "Current stage";
                case "skipped" -> "Skipped";
                default -> "Not started";
            };
        }
    }

    /**
     * The feature header.
     *
     * @param mode        the workflow's name, or null when the feature has no state
     * @param description quick mode's one line, or null
     * @param complete    true once the feature is complete
     * @param stages      the stage list, stage 1 on; empty when the feature has no state
     */
    public record FeatureHeader(String mode, String description, boolean complete, List<StageItem> stages) {

        public static final FeatureHeader NONE = new FeatureHeader(null, null, false, List.of());

        /** True when the item starts a new group in the list. */
        public boolean startsGroup(int index) {
            return index == 0 || !stages.get(index).group().equals(stages.get(index - 1).group());
        }
    }

    /**
     * "Needs you".
     *
     * @param count how many things wait for the developer: waiting approvals, and features of the page's repo whose
     *              next move is the developer's
     * @param href  where the first of them is, or null when there is none
     */
    public record NeedsYou(int count, String href) {

        public static final NeedsYou NOTHING = new NeedsYou(0, null);

        public String text() {
            return count == 0 ? "Nothing needs you" : "Needs you: " + count;
        }
    }

    /** The header of {@code feature}; {@link FeatureHeader#NONE} when it has no state or cannot be read. */
    public static FeatureHeader header(Engine engine, String base, String feature) {
        try {
            if (engine == null || !engine.store().exists(feature)) {
                return FeatureHeader.NONE;
            }
            FeatureState s = engine.store().read(feature);
            String description = s.quick == null || s.quick.description == null || s.quick.description.isBlank()
                    ? null : s.quick.description.strip();
            return new FeatureHeader(StageTexts.modeName(s.mode), description, Engine.isComplete(s), stages(s, base,
                    new StageFacts(engine, s)));
        } catch (RuntimeException e) {
            return FeatureHeader.NONE;
        }
    }

    /**
     * The stage list of a feature, stage 1 on.
     *
     * @param facts where each stage's line comes from; null for the features list, which shows the states only and must not
     *              read every document of every feature
     */
    public static List<StageItem> stages(FeatureState s, String base, StageFacts facts) {
        int now = s.stage == 0 && !Engine.isComplete(s) ? StagePages.now(s) : -1;
        List<StageItem> items = new ArrayList<>();
        for (TimelineModel.StageRow r : TimelineModel.rows(s)) {
            if (r.stage() < 1) {
                continue; // stage 0 sets the feature up; it has no place in the list (plan, step 3a)
            }
            // a feature at stage 0 is at the start of its first stage, as its page shows it (plan, step 3a)
            String state = r.stage() == now ? "current" : r.status();
            StageTexts.Text t = StageTexts.of(r.stage());
            items.add(new StageItem(r.stage(), t.name(), t.group(), state, base + "/stages/" + r.stage(), r.phase(),
                    facts == null || "not-reached".equals(state) || "skipped".equals(state) ? null
                            : facts.line(r.stage(), "P" + Math.max(1, s.phase), "current".equals(state))));
        }
        return List.copyOf(items);
    }

    /**
     * "Needs you" for a page of {@code repoId}: the waiting approvals of every repo, and the features of this repo that
     * are not complete and whose run waits for the developer. Without a repo, the approvals only.
     */
    public static NeedsYou needsYou(int approvals, String approvalHref, String repoId, Engine engine, StageRunner runner) {
        int count = approvals;
        String href = approvals > 0 ? approvalHref : null;
        if (engine == null || runner == null) {
            return new NeedsYou(count, href);
        }
        List<String> features;
        try {
            features = engine.store().list();
        } catch (RuntimeException e) {
            return new NeedsYou(count, href);
        }
        for (String f : features) {
            try {
                FeatureState s = engine.store().read(f);
                if (Engine.isComplete(s) && s.conflict == null || NOT_YOUR_TURN.contains(runner.view(f).status())) {
                    continue;
                }
                count++;
                if (href == null) {
                    href = "/r/" + repoId + "/f/" + f + "/";
                }
            } catch (RuntimeException e) {
                // a state that cannot be read is the timeline's to show, not the counter's
            }
        }
        return new NeedsYou(count, href);
    }
}
