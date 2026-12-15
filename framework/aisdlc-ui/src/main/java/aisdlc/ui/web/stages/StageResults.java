package aisdlc.ui.web.stages;

import java.util.HashMap;
import java.util.Map;

/**
 * What a button did, one fixed sentence per result code (UI redesign plan, step 3): a POST redirects to a stage's page
 * with {@code ?result=<code>}, and a code this class does not know shows nothing. A stage's own codes come first, because
 * "recorded" is an answer on stage 4 and a pull request's number on stages 7 and 10.
 */
public final class StageResults {

    private static final Map<String, String> ANY = new HashMap<>();
    private static final Map<Integer, Map<String, String>> OWN = new HashMap<>();

    static {
        ANY.put("started", "The run started.");
        ANY.put("created", "The feature was started. Its first stage is below.");
        ANY.put("checking", "Checking again.");
        ANY.put("retried", "The step runs again, in a new agent session.");
        ANY.put("resumed", "The open step was resumed.");
        ANY.put("stopping", "The agent is being stopped. The step stays open.");
        ANY.put("advanced", "Moved to the next stage. Its run started.");
        ANY.put("overridden", "Moved to the next stage past the failing checks. The override is recorded.");
        ANY.put("complete", "The feature is complete.");
        ANY.put("skipped", "The stage was skipped. The reason is recorded.");
        ANY.put("abandoned", "The open step was given up.");
        ANY.put("adopted", "The open step was given up, and its work kept.");
        ANY.put("mode-full", "The feature goes on in the full workflow.");
        ANY.put("ingested", "The design was read in.");
        ANY.put("inputs-done", "The inputs are marked complete. Press Continue to end this stage.");
        ANY.put("inputs-unchanged", "Nothing changed: the inputs were marked complete already, or stage 1 is over.");
        ANY.put("pinned", "The contract was pinned.");
        ANY.put("restacked", "The phases were moved onto their new base.");
        ANY.put("precheck-started", "The full check started. Its result shows here when it ends.");
        ANY.put("task-done", "The task is recorded as done by hand.");
        ANY.put("split", "The planner splits the task at the next step.");
        ANY.put("edit-accepted", "The hand edit was accepted. A plan revision is recorded.");
        ANY.put("needs-confirmed", "The needs of the task are confirmed. Press Continue to build it.");
        ANY.put("needs-unchanged", "Nothing changed: the needs of the task were confirmed already.");
        ANY.put("decided", "Your decision is recorded.");
        ANY.put("allowed", "The request was allowed once.");
        ANY.put("allowed-for-run", "The request was allowed, and so will be the ones like it for the rest of this run.");
        ANY.put("denied", "The request was denied. The agent sees your reason.");
        ANY.put("waived", "The waiver is recorded with your reason.");
        ANY.put("prechecked", "The full check ran again. Its result is below.");

        OWN.put(1, Map.of(
                "design-ingested", "The design was read in.",
                "url-added", "The page was fetched and added.",
                "note-added", "The note was added.",
                "removed", "The document was removed. Questions that cite it are marked stale.",
                "withdrawn", "The note was withdrawn. Questions that cite it are marked stale."));
        OWN.put(4, Map.of(
                "answered", "Your answer is recorded.",
                "accepted", "The recommended answer is recorded as your assumption.",
                "recorded", "The answer you entered for someone else is recorded."));
        Map<String, String> review = Map.of(
                "commented", "Your comment was added.",
                "sent-back", "The comments were sent back, and the run started.",
                "plan-revised", "A plan revision was opened for the comments, and the run started.",
                "raised", "Your comment became a question for you. Answer it in stage 4, Questions.");
        OWN.put(5, review);
        OWN.put(6, review);
        Map<String, String> pr = Map.of(
                "recorded", "The pull request's number is recorded.",
                "retargeted", "The new target is recorded.",
                "merged", "The merge is recorded.");
        OWN.put(7, pr);
        OWN.put(10, pr);
        OWN.put(9, Map.of("waived", "The waiver is recorded with your reason. The open findings that cite a waived rule are "
                + "closed."));
        OWN.put(8, Map.of("waived", "The waiver is recorded with your reason. The open findings that cite a waived rule are "
                + "closed."));
        OWN.put(12, Map.of(
                "nothing-new", "Nothing new to review: no model was called. The retro runs so far saw every reason the "
                        + "records hold, or they hold none.",
                "agent-running", "The records hold a new reason, so the retro agent runs. Its suggestions show here once it "
                        + "is done.",
                "stage-started", "The retro step started. With no new reason it is done at once, and no model is called."));
    }

    private StageResults() {
    }

    /** The sentence of a code on a stage's page, or null for a code it does not know. */
    public static String sentence(int stage, String code) {
        if (code == null) {
            return null;
        }
        String own = OWN.getOrDefault(stage, Map.of()).get(code);
        return own != null ? own : ANY.get(code);
    }
}
