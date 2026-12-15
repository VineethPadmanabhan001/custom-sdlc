package aisdlc.ui.web.help;

import aisdlc.ui.web.stages.StageTexts;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * <b>How a feature moves</b> (UI redesign plan, step 10; mock-up 0): {@code GET /how-it-works}, one page that says for each of
 * the 12 stages who does the work, what the developer does, what comes out and what proof is kept. Fixed texts: which model an
 * agent uses is the team's setting, so the page names none.
 */
@Controller
public class HelpController {

    /** What the developer does at a stage. */
    public enum Part { ACT, REVIEW, AUTOMATIC }

    /** One stage. */
    public record Row(int stage, String who, Part part, String you, String get, String proof) {

        /** {@code 8 Build, for each phase}. */
        public String name() {
            return stage + " " + StageTexts.name(stage) + (stage == 8 || stage == 9 ? ", for each phase" : "");
        }

        public String partText() {
            return switch (part) {
                case ACT -> "You act";
                case REVIEW -> "You review";
                case AUTOMATIC -> "Automatic";
            };
        }
    }

    static final List<Row> ROWS = List.of(
            new Row(1, "You, with the tool. No AI.", Part.ACT,
                    "Add the design, other documents and your notes. Press Inputs are complete.",
                    "Every source split into sections the agents can cite.",
                    "A fingerprint of each source. Each note with its time."),
            new Row(2, "The tool. No AI.", Part.ACT,
                    "Point to the contract file, once.",
                    "A copy of the contract, so it cannot shift under the work.",
                    "The contract's path and its fingerprint."),
            new Row(3, "The tool. No AI.", Part.AUTOMATIC,
                    "Nothing. Read the differences if you like.",
                    "A list of where the design and the contract disagree.",
                    "Each difference, numbered, with both sides quoted."),
            new Row(4, "Griller agent. Then you.", Part.ACT,
                    "Answer your questions. Send the others out as a file, and import the file that comes back.",
                    "Every unclear point answered, or carried openly as an assumption.",
                    "Each answer in the answerer's own words, with who and when. What each agent run was given."),
            new Row(5, "Griller agent.", Part.REVIEW,
                    "Read it. Comment where it is wrong and send it back, or continue.",
                    "The working spec: every requirement traced to its source.",
                    "The record's fingerprint once locked, each version of it, and your comments."),
            new Row(6, "Planner agent.", Part.REVIEW,
                    "Read it. Comment and send it back, or continue.",
                    "Phases and tasks. Every requirement covered by a task, or the gap shown.",
                    "The plan's fingerprint once locked, each version of it, and any override with your reason."),
            new Row(7, "The tool prepares it. You open it.", Part.ACT,
                    "Open the prepared pull request in Azure DevOps. Record its number.",
                    "People review the plan where they review everything else.",
                    "The pull request's number, and the audit report committed with it."),
            new Row(8, "Builder agent. A second builder agent takes over when the first keeps failing.", Part.ACT,
                    "Approve a command when the agent asks. Step in only if a task stops after its last attempt.",
                    "Code and tests, one commit for each task, each on a green check.",
                    "Every attempt, what it changed, and every check with its test output."),
            new Row(9, "Reviewer agent, with no memory of the build.", Part.REVIEW,
                    "Read the findings. Nothing to do when it is clean.",
                    "Findings fixed by the builder, in a limited number of rounds.",
                    "Each finding with its proof: a test run, or a file and line against a named requirement."),
            new Row(10, "The tool prepares it. You open it.", Part.ACT,
                    "Open it in Azure DevOps, record its number, and record the merge.",
                    "The phase approved by people under your branch policy.",
                    "The pull request, the merge commit and the reviewers' verdict."),
            new Row(11, "The tool. No AI.", Part.AUTOMATIC,
                    "Nothing.",
                    "The measures: lead time, attempts, overrides, changes made by hand.",
                    "The report, built from the records above."),
            new Row(12, "Retro agent, only when there is something to learn.", Part.REVIEW,
                    "Read its suggestions for the team's knowledge.",
                    "Suggested changes, for their owners to accept or not.",
                    "The evidence behind each suggestion."));

    @GetMapping("/how-it-works")
    public String page(Model model) {
        model.addAttribute("rows", ROWS);
        return "help/page";
    }
}
