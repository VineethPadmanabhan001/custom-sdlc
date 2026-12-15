package aisdlc.ui.web.stages;

import aisdlc.core.FeatureState;
import aisdlc.engine.Stages;
import aisdlc.runner.RunView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The fixed words of each stage, in one place so the wording is reviewed once (UI redesign plan, steps 2 and 3;
 * ui-redesign.md section 2). The numbers are the engine's ({@code Stages}): 0 is start, 12 the retro. The engine's code
 * names, the routes and the CLI do not change; only what a person reads does.
 */
public final class StageTexts {

    public static final String UNDERSTAND = "Understand";
    public static final String PLAN = "Plan";
    public static final String BUILD = "Build, once per phase";
    public static final String CLOSE = "Close";

    /**
     * One stage's words.
     *
     * @param stage    the engine's number
     * @param name     the display name
     * @param group    the group the stage list shows it under, or null for stage 0
     * @param what     what the stage does, one paragraph
     * @param doneBy   who does it
     * @param command  what a developer runs for it in a terminal
     * @param coming   what the stage will do, for the Next card of the stage before it
     * @param noAgent  why no agent works in it, or null for a stage with an agent
     * @param finished what a person can still do on its page once it is over
     */
    public record Text(int stage, String name, String group, String what, String doneBy, String command, String coming,
                       String noAgent, String finished) {

        /** True for a stage an agent works in. */
        public boolean agent() {
            return noAgent == null;
        }
    }

    private static final String NOTHING = "Nothing here can be changed.";

    /** What a run does, in words, by {@code RunView.Status} name: what to do about it is on the current stage's page. */
    public static Map<String, String> runWords() {
        Map<String, String> m = new LinkedHashMap<>();
        for (RunView.Status s : RunView.Status.values()) {
            m.put(s.name(), switch (s) {
                case IDLE -> "No agent is running.";
                case STEPPING -> "The tool is working.";
                case AGENT_RUNNING -> "An agent is working.";
                case WAITING_FOR_APPROVAL -> "An agent waits for your approval.";
                case WAITING_FOR_DEVELOPER -> "The workflow waits for you, on the current stage's page.";
                case HELD_ELSEWHERE -> "A terminal session is running this feature.";
                case ENGINE_PROBLEM -> "The agent stopped. The current stage's page says why.";
                case NEEDS_RESUME -> "A step was cut off when the UI closed. Finish it on the current stage's page.";
            });
        }
        return m;
    }

    /** {@code 4 Questions}; before the first stage {@code Start}, after the last one {@code Completion}. */
    public static String numbered(int stage) {
        return stage < 1 ? "Start" : stage > Stages.LAST ? "Completion" : stage + " " + name(stage);
    }

    private static final List<Text> TEXTS = List.of(
            new Text(0, "Start", null, null, null, null, null, "No agent works in this stage.", NOTHING),
            new Text(1, "Gather inputs", UNDERSTAND,
                    "Give the workflow everything it should work from: the design document, other work documents, and your "
                            + "own direction as notes. Agents treat documents as evidence and your notes as direction. No "
                            + "AI model is used at this stage.",
                    "You and the tool", "/aisdlc:ingest", "You give the workflow its documents and notes.",
                    "No agent works in this stage. The first agent run is in stage 4, Questions.",
                    "You can still add an input or a note. It counts as a late input, and the workflow asks you whether it "
                            + "changes what is built."),
            new Text(2, "Pin the API contract", UNDERSTAND,
                    "The API contract is the agreed shape of the API. Pinning copies it into the repo, with a fingerprint. "
                            + "From then on the design is compared with, and the code is tested against, a contract that "
                            + "cannot shift under the work.",
                    "You and the tool", "aisdlc contract pin",
                    "You point the tool to the API contract, or skip the stage when the service has none. No AI model is "
                            + "used.",
                    "No agent works in this stage.", NOTHING),
            new Text(3, "Check design against contract", UNDERSTAND,
                    "The tool compares the design's API mapping table with the pinned contract, field by field: names, "
                            + "allowed values, types and required fields. A difference is not an error to fix here. Each "
                            + "one becomes a question in the next stage, so a person decides which side is right.",
                    "The tool", "/aisdlc:check-contract",
                    "The tool compares the design with the contract, field by field. No AI model is used.",
                    "No agent works in this stage. It is a fixed comparison, the same every time.", NOTHING),
            new Text(4, "Questions", UNDERSTAND,
                    "An agent reads the design, your notes and the contract differences, and writes down everything that "
                            + "must be settled before a plan can be made. You answer your questions here. Questions for a "
                            + "BA or an API designer go out as a file and come back as a file.",
                    "Griller agent, then you", "/aisdlc:grill",
                    "This is the first stage that uses an AI model. The griller agent reads the design, your notes and the "
                            + "differences, and writes the questions to settle.",
                    null, "You can still record an answer. It is a late answer, and is compared with what was assumed."),
            new Text(5, "Clarifications record", UNDERSTAND,
                    "The griller agent turns the design, your notes and every answer into one record: the working spec. The "
                            + "plan and the build follow this record, so read it before it is locked. Each line shows where "
                            + "it came from.",
                    "Griller agent, reviewed by you", "/aisdlc:clarify",
                    "The agent turns the answers into the working spec. With a blocking question open you can still go on: "
                            + "it is carried as an assumption, and recorded as an override with your reason.",
                    null, "The record is locked. You can still raise a line of it as a question."),
            new Text(6, "Plan", PLAN,
                    "The planner agent turns the clarifications record into phases and tasks. Each phase becomes one pull "
                            + "request. Every requirement must be covered by a task, or waived by a person with a reason.",
                    "Planner agent, reviewed by you", "/aisdlc:plan",
                    "The planner agent turns the record into phases and tasks. The record is locked when you continue.",
                    null, "The plan is locked. Sending comments back opens a recorded plan revision."),
            new Text(7, "Plan pull request", PLAN,
                    "The plan goes to people for review, where your team reviews everything else. The tool commits the "
                            + "feature's documents with an audit report and pushes the branch. It never opens, approves or "
                            + "merges a pull request: a person does.",
                    "The tool, then you", "/aisdlc:open-pr",
                    "The tool checks the plan once more, commits the feature's documents and prepares the plan's pull "
                            + "request.",
                    "No agent works in this stage.",
                    "You can still record the pull request's number and its merge."),
            new Text(8, "Build", BUILD,
                    "The builder agent takes the plan's tasks one at a time: first a failing test, then the code. After "
                            + "each attempt the tool itself runs the full build and tests. A task is done only when that "
                            + "check is green, and the tool makes the commit. The agent cannot mark its own work as passed.",
                    "Builder agent", "/aisdlc:build",
                    "You do not have to wait for the merge. Once the number is recorded, the build can start on its own "
                            + "branch on top of the plan branch.",
                    null, NOTHING),
            new Text(9, "Code review", BUILD,
                    "A second agent reviews the phase's changes against the plan and the clarifications record. It starts "
                            + "with no memory of the build, so it judges the code, not the builder's account of it. A "
                            + "finding counts only with proof. The builder fixes blocking findings; there are at most 3 "
                            + "rounds.",
                    "Reviewer agent, then builder for fixes", "/aisdlc:review",
                    "A second agent, with no memory of the build, reviews the phase's changes.", null, NOTHING),
            new Text(10, "Phase pull request", BUILD,
                    "Each phase goes to people as one pull request, small enough to review. The tool commits the phase's "
                            + "audit report and pushes the branch. A person opens the pull request, and people approve and "
                            + "merge it under your branch policy. No agent can.",
                    "The tool, then you", "/aisdlc:open-pr",
                    "The tool commits the phase's audit report, pushes the branch and prepares the phase's pull request.",
                    "No agent works in this stage.", "You can still record the pull request's number and its merge."),
            new Text(11, "Finish and report", CLOSE,
                    "The tool builds the feature's measures from the records it kept along the way. Nobody types a number "
                            + "in. Use them to see where the time went, and to compare features of the same kind.",
                    "The tool", "aisdlc report --measures",
                    "The tool works out the feature's measures from its records. No AI model is used.",
                    "No agent works in this stage.", "The figures are worked out again each time this page opens."),
            new Text(12, "Retro", CLOSE,
                    "The retro agent looks at how the team's shared knowledge served this feature, and suggests changes to "
                            + "it. It changes nothing itself: the owner of each item decides. It runs only when the records "
                            + "hold a reason to, so a feature with nothing to learn costs nothing.",
                    "Retro agent", "/aisdlc:retro",
                    "The tool gathers what the records say about the team's shared knowledge. It calls a model only when "
                            + "they hold a reason to.",
                    null, "You can run the retro again when there is something new, such as review comments."));

    private StageTexts() {
    }

    /** The stage's words; a number outside 0 to 12 gets "Stage n" and no group. */
    public static Text of(int stage) {
        return stage >= 0 && stage < TEXTS.size() ? TEXTS.get(stage)
                : new Text(stage, "Stage " + stage, null, null, null, null, null, null, NOTHING);
    }

    /** The display name: "Questions" for stage 4. */
    public static String name(int stage) {
        return of(stage).name();
    }

    /** "complete" for a complete feature's number, else the display name in lower case: for a sentence or a table. */
    public static String where(int stage) {
        return stage == Stages.COMPLETE ? "Complete" : stage + " " + name(stage);
    }

    /** The workflow's name as the start form says it: "Full workflow", "Understand only", "Quick change". */
    public static String modeName(String mode) {
        if (FeatureState.MODE_FULL.equals(mode)) {
            return "Full workflow";
        }
        if (FeatureState.MODE_UNDERSTAND.equals(mode)) {
            return "Understand only";
        }
        if (FeatureState.MODE_QUICK.equals(mode)) {
            return "Quick change";
        }
        return mode == null ? "" : mode;
    }

    /** The text as a sentence: a capital first, except for a file's name, which is spelled as it is. */
    static String sentence(String s) {
        return s.isEmpty() || s.matches("(?s)[\\w/-]+\\.[a-z]{2,5}\\b.*") ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * A failed check as a page shows it. The engine writes one text for both front ends, with the command that helps; the
     * page has a button or a form for each of them, so the commands are left out.
     */
    public static String check(String failure) {
        return sentence(plain(failure));
    }

    /** As {@link #check}, inside a sentence: no capital. */
    public static String plain(String failure) {
        return failure.replaceAll("\\s*\\(aisdlc [^()]*\\)", "")
                .replaceAll(";? ?[Oo]pen it in ADO, then: aisdlc pr record .*$", "; open it in Azure DevOps, then record its number here")
                .replaceAll("; run:? `?aisdlc .*$", "").replaceAll(" with `aisdlc [^`]*`", "").replaceAll("\\bPR\\b", "pull request").strip();
    }
}
