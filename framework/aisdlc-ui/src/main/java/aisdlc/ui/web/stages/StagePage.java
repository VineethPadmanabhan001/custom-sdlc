package aisdlc.ui.web.stages;

import aisdlc.ui.web.timeline.TimelineModel;
import java.util.List;

/**
 * One stage's page (UI redesign plan, step 3; ui-redesign.md section 3), as the model attribute {@code stagePage}: the
 * header, what the page is about (the current stage, a finished one, one not reached yet), and the card that leads on. The
 * stage's work area has a model of its own beside it.
 *
 * @param repoId      the repo's URL ID
 * @param feature     the feature
 * @param mode        the state's mode
 * @param stage       the stage the page shows, 1 to 12
 * @param last        the mode's last stage: 12, or 5 in mode understand
 * @param text        the stage's fixed words
 * @param heading     its title: the display name, with the phase on a phase stage
 * @param status      the state in two or three words
 * @param phase       the phase the page shows, {@code P1}, on a phase stage; else null
 * @param phases      the phases to choose from, when there is more than one
 * @param when        done, current, skipped or not-reached
 * @param complete    true once the feature is complete
 * @param now         where the workflow is, for a page of another stage
 * @param nowHref     that stage's page
 * @param facts       the header's facts
 * @param notes       what the stage carries: overrides, skips, grilling rounds, red until, an open fix
 * @param notices     what a developer should know about the feature
 * @param skippable   true when the stage can be skipped now
 * @param next        the card that leads on, or null
 */
public record StagePage(String repoId, String feature, String mode, int stage, int last, StageTexts.Text text,
                        String heading, Pill status, String phase, List<PhaseLink> phases, String when, boolean complete,
                        String now, String nowHref, List<Fact> facts, List<TimelineModel.Badge> notes,
                        List<Notice> notices, boolean skippable, Next next) {

    /** A short status; {@code tone} is ok, warn, brand, bad or empty. */
    public record Pill(String text, String tone) {
    }

    /** A phase to choose: its ID, its page and whether it is the one shown. */
    public record PhaseLink(String id, String href, boolean selected) {

        public String name() {
            return "Phase " + id.substring(1);
        }
    }

    /** A label and its value; {@code code} for a command, a branch or a hash. */
    public record Fact(String label, String text, boolean code) {
    }

    /** A notice: what, and what it means. */
    public record Notice(String id, String title, String text) {
    }

    /**
     * The card that leads on.
     *
     * @param title   what comes next
     * @param text    what it does
     * @param button  the button's words, or null when the workflow cannot move on now
     * @param blocked why it cannot, or null
     * @param warning what a developer should know before going on, or null: it never stops them
     * @param main    true when going on is the one thing left to do: the button is the page's main one
     * @param inTurn  true on stages 5 and 6 once the document is there: the button stands in "Your turn", at the top,
     *                because the document below is long
     */
    public record Next(String title, String text, String button, String blocked, String warning, boolean main,
                       boolean inTurn) {
    }

    /** A linked feature in another repo: where it is, and its page when this UI shows that repo. */
    public record Linked(String feature, String repo, String where, String href) {
    }

    public String base() {
        return "/r/" + repoId + "/f/" + feature;
    }

    /** The page's own address. */
    public String href() {
        return base() + "/stages/" + stage + (phase == null ? "" : "?phase=" + phase);
    }

    public boolean current() {
        return "current".equals(when);
    }

    public boolean done() {
        return "done".equals(when);
    }

    public boolean skipped() {
        return "skipped".equals(when);
    }

    public boolean notReached() {
        return "not-reached".equals(when);
    }
}
