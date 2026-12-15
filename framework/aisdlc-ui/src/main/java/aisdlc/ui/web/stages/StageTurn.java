package aisdlc.ui.web.stages;

import aisdlc.runner.RunView;
import aisdlc.ui.web.questions.QuestionsPage;
import aisdlc.ui.web.timeline.TimelineModel;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * "Your turn" in words (UI redesign plan, step 3; ui-redesign.md section 3): the one thing that waits for the developer on
 * the current stage, or that nothing does. Only the words: the forms are the template's, from {@link TimelineModel.Box}.
 * Pure, so each state's words are tested without a server.
 *
 * @param caps  the small heading: "Your turn", or "Nothing is needed from you"
 * @param yours true when the next move is the developer's: the card is in the warning colour
 * @param ask   what to do, or what goes on, one line
 * @param text  what it means, or null
 */
public record StageTurn(String caps, boolean yours, String ask, String text) {

    static final String YOURS = "Your turn";
    static final String NOT_YOURS = "Nothing is needed from you";

    private static StageTurn yours(String ask, String text) {
        return new StageTurn(YOURS, true, ask, text);
    }

    /**
     * @param stage     the feature's stage (0 to 13)
     * @param box       the run as the timeline reads it
     * @param questions the questions, when the run waits for an answer; else null
     */
    public static StageTurn of(int stage, TimelineModel.Box box, QuestionsPage questions, boolean inputsDone) {
        if (box.complete()) {
            return new StageTurn("Done", false, "This feature is complete.", box.continueIntoFull()
                    ? "You can continue it into the full workflow. Its plan comes next."
                    : "Nothing is left to do here. Its record stays.");
        }
        if (box.otherFeature() != null) {
            return yours("Another feature's run is open in this repo", "One feature runs at a time in a repo. Finish that "
                    + "run, or give it up on its own page, and then come back.");
        }
        return switch (RunView.Status.valueOf(box.status())) {
            case STEPPING -> new StageTurn(NOT_YOURS, false, "The tool is working on the next step.",
                    "This page shows the result as soon as it is there. A full check runs the whole build and its tests, so "
                            + "it can take many minutes.");
            case AGENT_RUNNING -> new StageTurn(NOT_YOURS, false, "The " + agent(box) + " agent is working.",
                    "You do not have to watch. The \"Needs you\" counter and this tab's title change when it needs you.");
            case WAITING_FOR_APPROVAL -> new StageTurn("Your turn: the agent is waiting", true, "The " + agent(box)
                    + " agent asks for your approval.", null);
            case WAITING_FOR_DEVELOPER -> box.decision() != null
                    ? yours("Decide this before the work goes on.", null) : questions(questions);
            case HELD_ELSEWHERE -> new StageTurn("Nothing is needed from you here", false,
                    "A terminal session is running this feature.", "A step runs in one place only, so the terminal and this "
                            + "page can never both drive it. You can watch it here. The buttons are in the terminal until the "
                            + "step ends.");
            case ENGINE_PROBLEM -> yours("The " + agent(box) + " agent stopped before it finished its step.",
                    "Nothing was recorded as done, and nothing is broken. Running the step again starts a new agent session "
                            + "with the same brief.");
            case NEEDS_RESUME -> yours("This step was cut off when the UI closed.",
                    "Resume picks it up where the agent's session left off.");
            case IDLE -> idle(stage, box, inputsDone);
        };
    }

    private static StageTurn idle(int stage, TimelineModel.Box box, boolean inputsDone) {
        if (box.human() != null) {
            return human(box.human(), inputsDone);
        }
        if (box.stopKind() != null || !box.stopOptions().isEmpty()) {
            return new StageTurn("Your turn: the work stopped", true, box.stopWork() == null
                    ? "The workflow stopped and needs your decision." : "The agents could not finish " + box.stopWork() + ".",
                    null);
        }
        if (box.main() == TimelineModel.Main.NEXT) {
            return switch (stage) {
                case 5 -> yours("Read the record. Send comments back, or continue.",
                        "A comment sent back runs the agent again. The record is locked when you continue.");
                case 6 -> yours("Read the plan. Send comments back, or continue.",
                        "When you continue, the tool checks the plan once more. The plan is locked when its pull request goes "
                                + "out.");
                default -> new StageTurn(NOT_YOURS, false, "This stage is done.", null);
            };
        }
        if (stage == 1 && !inputsDone) {
            return gather();
        }
        return yours(stage == 0 ? "Start the feature." : "Start this stage.", StageTexts.of(Math.max(1, stage)).agent()
                ? "The tool takes the next step. It starts an agent when the step needs one."
                : "The tool takes the next step. No AI model is used in this stage.");
    }

    private static StageTurn gather() {
        return yours("Add what the agents should read, then say the inputs are complete.", "You can still add an input later. "
                + "A late one can cost an extra agent run, so it is cheaper to add it now.");
    }

    private static StageTurn human(TimelineModel.HumanControl h, boolean inputsDone) {
        return switch (h.kind()) {
            case NEXT -> yours("This stage is done. Continue to the next one.", null);
            case GATHER_INPUTS -> inputsDone
                    ? yours("The inputs are complete. Continue to end this stage.", null) : gather();
            case INGEST -> yours("Point to the design document.", null);
            case PIN -> yours("Point to the contract file.", null);
            case EXPORT -> yours("Send the questions to the people who can answer them.",
                    "Export them as a file. Import the file when it comes back.");
            case CHECK_AGAIN -> yours(switch (h.action()) {
                case "commit-or-stash" -> "Commit or stash your own changes, then check again.";
                case "switch-branch", "switch-back" -> "Switch to the right branch, then check again.";
                case "resolve-conflict" -> "Resolve the merge conflict, then check again.";
                default -> "Run this in a terminal, then check again.";
            }, null);
            case PR -> yours("retarget".equals(h.action())
                    ? "Change the pull request's target in Azure DevOps, then record it here."
                    : "Open the pull request in Azure DevOps, then record its number here.", null);
            case RESTACK -> yours("Move the phases onto their new base.", "The tool rebases the open phase branches and "
                    + "pushes them. It refuses when someone else pushed to them in the meantime.");
            case PRECHECK -> yours("Run the full check.", "The tool runs the whole build and its tests. It can take many "
                    + "minutes.");
            case NEEDS -> yours(h.task() == null ? "A task waits for a linked feature."
                    : "Task " + h.task() + " waits for a linked feature.", "The tool cannot see a release in another repo, so "
                    + "it asks you. When it is out, confirm it and the build goes on.");
            case COMMAND -> yours("Run this in a terminal, then continue.", null);
        };
    }

    private static StageTurn questions(QuestionsPage q) {
        int open = q == null ? 0 : q.forYou().size();
        long blocking = q == null ? 0 : q.forYou().stream().filter(QuestionsPage.QuestionRow::blocking).count();
        String ask = open <= 1 ? "Answer 1 question." : "Answer " + open + " questions.";
        if (blocking > 0) {
            ask += open <= 1 ? " It blocks the plan." : blocking == 1 ? " One of them blocks the plan."
                    : " " + blocking + " of them block the plan.";
        }
        String text = q == null || q.external().isEmpty() ? null
                : q.external().size() + (q.external().size() == 1 ? " more is" : " more are") + " for other people: "
                        + (q.exported() == 0 ? "not exported yet." : q.exported() + " exported. Import the file when it "
                        + "comes back.");
        return yours(ask, text);
    }

    private static final Pattern HINT = Pattern.compile("\\s*Run /aisdlc:next \\(aisdlc state advance\\)[^.]*(?:\\.|, or to stage 11 after the "
            + "last one\\.|, the retro\\.)");
    private static final Pattern DONE = Pattern.compile("^Stage \\d+ \\([a-z -]+\\) is done: ");

    /**
     * The engine's message as the page shows it. The engine writes one message for both front ends, so the hint for a
     * terminal ("Run /aisdlc:next ...") and the stage's number are left out here: the page has a button and a heading.
     */
    static String said(String message) {
        if (message == null) {
            return null;
        }
        String s = DONE.matcher(HINT.matcher(message).replaceAll("").strip()).replaceFirst("").strip();
        return s.isEmpty() ? null : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String agent(TimelineModel.Box box) {
        return box.agentLabel() == null ? "" : box.agentLabel().toLowerCase(Locale.ROOT);
    }
}
