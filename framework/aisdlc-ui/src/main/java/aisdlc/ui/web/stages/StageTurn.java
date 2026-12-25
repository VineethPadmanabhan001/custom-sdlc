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

    /**
     * What the developer did since the engine asked for it: the engine looks again only at the next step.
     *
     * @param inputs      the inputs are said to be complete
     * @param contract    the contract is pinned
     * @param pullRequest the pull request of the stage has its number
     */
    public record Done(boolean inputs, boolean contract, boolean pullRequest) {

        static final Done NOTHING = new Done(false, false, false);
    }

    static final String YOURS = "Your turn";
    static final String NOT_YOURS = "Nothing is needed from you";

    private static StageTurn yours(String ask, String text) {
        return new StageTurn(YOURS, true, ask, text);
    }

    /**
     * @param stage     the feature's stage (0 to 13)
     * @param box       the run as the timeline reads it
     * @param questions the questions, when the run waits for an answer; else null
     * @param done      what the stage has already, since the last step was answered before it was done
     */
    public static StageTurn of(int stage, TimelineModel.Box box, QuestionsPage questions, Done done) {
        if (box.complete() && !box.paused()) {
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
            case IDLE -> idle(stage, box, done);
        };
    }

    private static StageTurn idle(int stage, TimelineModel.Box box, Done done) {
        if (box.human() != null) {
            return human(box.human(), done);
        }
        if (box.paused() && box.stopKind() == null && box.stopOptions().isEmpty()) {
            return yours("A restack is paused at a conflict. Run to settle it.", "An agent settles the files and asks you "
                    + "what it cannot decide. Then the full build runs, which can take many minutes, and the branch is "
                    + "pushed. To give up instead, use the pull requests card of this feature.");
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
        if (stage == 1 && !done.inputs()) {
            return gather();
        }
        if (box.reason() != null && LEASE.matcher(box.reason()).find()) {
            return yours("The last agent run did not finish its step. Run it again.", "Its time ran out before it reported. "
                    + "The tool starts the step again, with a new agent session.");
        }
        return yours(stage == 0 ? "Start the feature." : "Start this stage.", StageTexts.of(Math.max(1, stage)).agent()
                ? "The tool takes the next step. It starts an agent when the step needs one."
                : "The tool takes the next step. No AI model is used in this stage.");
    }

    private static StageTurn gather() {
        return yours("Add what the agents should read, then say the inputs are complete.", "You can still add an input later. "
                + "A late one can cost an extra agent run, so it is cheaper to add it now.");
    }

    private static StageTurn human(TimelineModel.HumanControl h, Done done) {
        return switch (h.kind()) {
            case NEXT -> yours("This stage is done. Continue to the next one.", null);
            case GATHER_INPUTS -> done.inputs()
                    ? yours("The inputs are complete. Continue to end this stage.", null) : gather();
            case INGEST -> yours("Point to the design document.", null);
            case PIN -> yours(done.contract() ? "The contract is pinned. Continue to end this stage."
                    : "Point to the contract file.", null);
            case EXPORT -> yours("Send the questions to the people who can answer them.",
                    "Export them as a file. Import the file when it comes back.");
            case CHECK_AGAIN -> yours(switch (h.action()) {
                case "commit-or-stash" -> "Commit or stash your own changes, then check again.";
                case "switch-branch", "switch-back" -> "Switch to the right branch, then check again.";
                case "resolve-conflict" -> "Settle the conflict in the files named, then check again.";
                default -> "Run this in a terminal, then check again.";
            }, null);
            case PR -> yours("retarget".equals(h.action())
                    ? "Change the pull request's target in Azure DevOps, then record it here." : done.pullRequest()
                    ? "The pull request's number is recorded. Continue to end this stage."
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
    /** The engine writes "1 question(s)"; the page writes "1 question" and "2 questions". */
    private static final Pattern ONE = Pattern.compile("(\\b1 (?:[a-z]+ )?[a-z]+)\\(s\\)");
    private static final Pattern MANY = Pattern.compile("(\\b\\d+ (?:[a-z]+ )?[a-z]+)\\(s\\)");
    private static final Pattern DONE = Pattern.compile("^Stage \\d+ \\([a-z -]+\\) is done: ");

    /**
     * The engine's message as the page shows it. The engine writes one message for both front ends, so the hint for a
     * terminal ("Run /aisdlc:next ...") and the stage's number are left out here: the page has a button and a heading.
     */
    static String message(TimelineModel.Box box) {
        if (box.question() != null) {
            return null; // "Ask the developer ...": the question stands on the page
        }
        if (box.human() != null) {
            switch (box.human().kind()) {
                // the card says what to do, and its forms do it: the engine's text names the commands for a terminal
                case NEXT, GATHER_INPUTS, INGEST, PIN, EXPORT -> {
                    return null;
                }
                case PR -> {
                    if (!"retarget".equals(box.human().action())) {
                        return null;
                    }
                }
                default -> {
                    // the others tell what the card cannot: which branch, which files, why
                }
            }
        }
        return said(box.message());
    }

    static String said(String message) {
        if (message == null) {
            return null;
        }
        String s = DONE.matcher(HINT.matcher(message).replaceAll("").strip()).replaceFirst("").strip();
        s = ONE.matcher(s).replaceAll("$1");
        s = MANY.matcher(s).replaceAll("$1s");
        return s.isEmpty() ? null : StageTexts.sentence(s);
    }

    private static final Pattern LEASE = Pattern.compile("^the lease of step \\S+ ran out");
    private static final Pattern HELD = Pattern.compile("^a step is running elsewhere: (\\w+) step (\\S+) on the \\S+ front end "
            + "since (\\S+) \\(lease until \\S+\\)$");
    private static final Pattern MECHANICAL = Pattern.compile("^a (\\S+) has been running since (\\S+) \\(process (\\d+)\\)$");

    /**
     * The runner's one-line reason as the page shows it: its step IDs and leases mean nothing to the reader, and what they
     * mean for the reader stands above it already. Null leaves the line out; a reason this does not know is shown as it is.
     */
    static String reason(String reason) {
        if (reason == null || LEASE.matcher(reason).find() || reason.startsWith("step ") && reason.contains("does not hold it")) {
            return null;
        }
        java.util.regex.Matcher held = HELD.matcher(reason);
        if (held.matches()) {
            return "The open step is " + held.group(2) + ("agent".equals(held.group(1)) ? ", for an agent" : "") + ", since "
                    + Times.local().at(held.group(3)) + ".";
        }
        java.util.regex.Matcher m = MECHANICAL.matcher(reason);
        if (m.matches()) {
            return ("precheck".equals(m.group(1)) ? "A full check" : "A step of the tool (" + m.group(1) + ")")
                    + " has been running since " + Times.local().at(m.group(2)) + ", in process " + m.group(3) + ".";
        }
        String s = reason.replaceFirst("^step \\S+ was abandoned from a terminal$", "The step was given up from a terminal.")
                .replaceFirst("^step \\S+ was taken over by another UI process$", "Another running UI took the step over.")
                .replaceFirst("^step \\S+ is no longer open$", "The step is no longer open.");
        return s.isEmpty() ? null : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String agent(TimelineModel.Box box) {
        return box.agentLabel() == null ? "" : box.agentLabel().toLowerCase(Locale.ROOT);
    }
}
