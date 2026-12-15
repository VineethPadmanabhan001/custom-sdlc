package aisdlc.ui.web.review;

import aisdlc.core.FeatureState;
import aisdlc.engine.DocBlocks;
import aisdlc.engine.ReviewComments;
import aisdlc.ui.web.timeline.TimelineModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What a review page shows (slice 1c, section 9.8): the document's blocks with their comments, and what <b>Send back</b>
 * does at the feature's stage. Built from {@link ReviewComments#review} and the feature's state; nothing in it is HTML.
 *
 * @param repo       the repo's URL ID
 * @param feature    the feature
 * @param doc        {@code clarifications} or {@code plan}, as the URL spells it
 * @param file       {@code clarifications.md} or {@code plan.md}
 * @param exists     whether the document exists yet
 * @param stage      the feature's stage
 * @param action     what Send back does at that stage
 * @param hasComments whether {@code reviews/<doc>} holds anything
 * @param alreadySent whether the comments file is the one the last run was given (nothing new to send back)
 * @param blocks     the blocks, in order
 * @param unmatched  comments that match no block, and text written by hand
 * @param knowledge  the skills and their <b>Waive</b> buttons (slice 2, 8.7), or null for a feature with no knowledge
 */
public record ReviewPage(String repo, String feature, String doc, String file, boolean exists, int stage,
                         Action action, boolean hasComments, boolean alreadySent, List<BlockView> blocks,
                         List<ReviewComments.Comment> unmatched, ReviewKnowledge knowledge) {

    /** What <b>Send back</b> does (9.8's table). */
    public enum Action {
        /** The document is not at its review stage yet. */
        NOT_YET,
        /** Runs {@code step}: the planner (stage 6) or the griller (stage 5) takes the comments. */
        STEP,
        /** The plan is locked: {@code HumanActions.planRevise}, then {@code step}. */
        REVISE,
        /** {@code clarifications.md} is locked: no Send back; <b>Raise as a question</b>. */
        LOCKED
    }

    /**
     * One block, ready to show.
     *
     * @param index    its place in the document (from 0); the page's element IDs use it, never the anchor
     * @param kind     {@code heading}, {@code paragraph}, {@code list-item}, {@code table-row} or {@code code}
     * @param level    a heading's level, else 0
     * @param shown    the text to show: a heading's text, else the block's lines as they are in the file
     * @param anchor   the anchor comments name
     * @param line     its first line in the file
     * @param checked  a task's box: {@code [x]}, {@code [ ]}, or null
     * @param comments the comments on it
     */
    public record BlockView(int index, String kind, int level, String shown, String anchor, int line, String checked,
                            List<ReviewComments.Comment> comments) {

        public boolean heading() {
            return "heading".equals(kind);
        }

        /** True when the line has an ID of its own ({@code D-001}) that its text does not name. */
        public boolean namedApart() {
            return anchor != null && anchor.matches("[A-Z]+\\d*(-[A-Z]*\\d+)?") && !shown.contains(anchor);
        }
    }

    /** The action for a document at a stage (9.8). */
    static Action actionFor(String doc, int stage) {
        if ("plan".equals(doc)) {
            return stage < 6 ? Action.NOT_YET : stage == 6 ? Action.STEP : Action.REVISE;
        }
        return stage < 5 ? Action.NOT_YET : stage == 5 ? Action.STEP : Action.LOCKED;
    }

    static ReviewPage of(String repo, String feature, String doc, String file, boolean exists, FeatureState state,
                         ReviewComments.Review review, boolean hasComments, boolean alreadySent) {
        List<BlockView> views = new ArrayList<>();
        int i = 0;
        for (DocBlocks.Block b : review.blocks()) {
            String kind = b.kind().name().toLowerCase(Locale.ROOT).replace('_', '-');
            String shown = b.kind() == DocBlocks.Kind.HEADING ? b.text() : b.raw();
            String checked = b.checked() == null ? null : b.checked() ? "[x]" : "[ ]";
            views.add(new BlockView(i++, kind, b.kind() == DocBlocks.Kind.HEADING ? b.level() : 0, shown, b.anchor(),
                    b.line(), checked, review.on(b.anchor())));
        }
        return new ReviewPage(repo, feature, doc, file, exists, state.stage, actionFor(doc, state.stage), hasComments,
                alreadySent, views, review.unmatched(), null);
    }

    /** The same page with the feature's knowledge (slice 2, 8.7); null keeps it as it is. */
    ReviewPage withKnowledge(ReviewKnowledge k) {
        return new ReviewPage(repo, feature, doc, file, exists, stage, action, hasComments, alreadySent, blocks, unmatched,
                k);
    }

    /** The feature's own path, {@code /r/<repo>/f/<feature>}; both parts are checked names. */
    public String featurePath() {
        return "/r/" + repo + "/f/" + feature;
    }

    public String stageName() {
        return TimelineModel.stageName(stage);
    }

    public boolean step() {
        return action == Action.STEP;
    }

    public boolean revise() {
        return action == Action.REVISE;
    }

    public boolean locked() {
        return action == Action.LOCKED;
    }

    public boolean notYet() {
        return action == Action.NOT_YET;
    }

    /** Whether a block takes a comment: not for a locked {@code clarifications.md}, which takes questions. */
    public boolean canComment() {
        return exists && action != Action.LOCKED;
    }

    /** Whether a block can be raised as a question: {@code clarifications.md} after its lock. */
    public boolean canRaise() {
        return exists && action == Action.LOCKED;
    }

    /** Whether the Send back button is offered. */
    public boolean canSendBack() {
        return exists && hasComments && !alreadySent && (action == Action.STEP || action == Action.REVISE);
    }

    /** The page's own path; the repo ID, the feature and the document are checked names. */
    public String path() {
        return "/r/" + repo + "/f/" + feature + "/review/" + doc;
    }

    public String other() {
        return "plan".equals(doc) ? "clarifications" : "plan";
    }
}
