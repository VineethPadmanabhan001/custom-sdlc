package aisdlc.engine;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * What {@code aisdlc step} prints: the single next step (DD-19). Empty fields are left out of the JSON.
 *
 * <p>Slice 1b adds (spec section 8.1; all absent when not used): {@code agent.role|work|attempt|of|escalated|reason},
 * {@code progress}, the typed asks ({@code ask.type|prompt|detail|choices|report}), {@code human.pr}, and the
 * {@code stop} object ({@code kind}, {@code work}, {@code options}). An {@code ask} without {@code type} is 1a's question
 * ask, recorded with {@code questions answer}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({"kind", "id", "token", "open", "feature", "stage", "message", "agent", "ask", "human", "reason", "stop",
    "progress"})
public class Answer {

    public static final String AGENT = "agent";
    public static final String ASK = "ask";
    public static final String HUMAN = "human";
    public static final String STOP = "stop";
    public static final String DONE = "done";

    /** Values of {@code ask.type}; absent for a question. */
    public static final String ASK_PATCH = "patch";
    public static final String ASK_FILES = "files";
    public static final String ASK_TESTS = "tests";
    /** DD-33: a question the resolver recorded at a paused rebase, or a file one side deleted. */
    public static final String ASK_CONFLICT = "conflict";
    /** D-089: the grilling's first question, one tier or two tier (where the feature's APIs go). */
    public static final String ASK_STRUCTURE = "structure";

    /** Values of {@code stop.kind}. */
    public static final String STOP_ATTEMPTS_EXHAUSTED = "attempts-exhausted";
    public static final String STOP_INFRASTRUCTURE = "infrastructure";
    public static final String STOP_REVIEW_ROUNDS = "review-rounds";
    public static final String STOP_HAND_EDIT = "hand-edit";
    public static final String STOP_INVALID_RESULT = "invalid-result";
    public static final String STOP_CHECK_FAILED = "check-failed";

    /**
     * Values of {@code human.action} (1a's and 1b's; slice 2's {@code gather-inputs} and {@code needs}; DD-33's
     * {@code resolve-conflict}).
     */
    public static final List<String> HUMAN_ACTIONS = List.of("advance", "run-command", "gather-inputs", "export-questions", "commit-or-stash",
            "switch-branch", "open-pr", "restack", "retarget", "run-precheck", "switch-back", "needs", "resolve-conflict");

    public String kind;
    public String id;
    /** Only in the answer to the front end that asked, and only the first time. */
    public String token;
    /** True when this is an answer that was open already (shown again without its token). */
    public Boolean open;
    public String feature;
    public Integer stage;
    public String message;
    public Agent agent;
    public Ask ask;
    public Human human;
    public String reason;
    public Stop stop;
    public Progress progress;

    /** An {@code agent} answer's agent. {@code role} and the attempt fields are set for slice 1b steps only. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"name", "model", "brief", "role", "work", "attempt", "of", "escalated", "reason"})
    public static class Agent {
        public String name;
        public String model;
        public String brief;
        /** griller | planner | builder | reviewer: from the stage's purpose, not the agent's name (O-37). */
        public String role;
        /** The work ID the attempt counts for ({@code P1-T2}, {@code P1-review}, {@code P1-fix-1}). */
        public String work;
        /** This attempt's number among the counted ones (failed attempts + 1). */
        public Integer attempt;
        /** How many counted attempts the work may have ({@code 2 * build.attemptsPerAgent}). */
        public Integer of;
        /** True when the escalation agent runs; absent otherwise. */
        public Boolean escalated;
        /** Why the run was opened (revise and late-answer runs). */
        public String reason;
    }

    /**
     * An {@code ask}. A question (no {@code type}) carries 1a's fields; a choice ({@code type} patch, files or tests)
     * carries {@code prompt}, {@code detail}, {@code choices} and {@code report}.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"type", "questionId", "question", "why", "recommended", "blocking", "stakes", "record", "prompt",
        "detail", "choices", "report"})
    public static class Ask {
        public String type;
        public String questionId;
        public String question;
        public String why;
        public String recommended;
        public Boolean blocking;
        public String stakes;
        public String record;
        public String prompt;
        public String detail;
        public List<Choice> choices;
        /** The command form to report the choice with ({@code step --after ... --choice <value> [--text-file <f>]}). */
        public String report;

        /** The choice with this value, or null. */
        public Choice choice(String value) {
            if (choices == null || value == null) {
                return null;
            }
            for (Choice c : choices) {
                if (value.equals(c.value)) {
                    return c;
                }
            }
            return null;
        }
    }

    /** One choice of a typed ask. {@code needsText}: the report must carry a text (a reason) with {@code --text-file}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"value", "label", "needsText"})
    public static class Choice {
        public String value;
        public String label;
        public Boolean needsText;

        public Choice() {
        }

        public Choice(String value, String label, boolean needsText) {
            this.value = value;
            this.label = label;
            this.needsText = needsText ? Boolean.TRUE : null;
        }

        public boolean needsText() {
            return Boolean.TRUE.equals(needsText);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"action", "command", "pr"})
    public static class Human {
        public String action;
        public String command;
        public Pr pr;
    }

    /** The PR a {@code human} {@code open-pr} answer hands over. {@code link} is null when the remote is not ADO (O-41). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"branch", "target", "link", "title", "descriptionFile"})
    public static class Pr {
        public String branch;
        public String target;
        @JsonInclude(JsonInclude.Include.ALWAYS)
        public String link;
        public String title;
        public String descriptionFile;
    }

    /** What a {@code stop} is about: its kind, the work it concerns, and the commands the developer may choose from. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"kind", "work", "options"})
    public static class Stop {
        public String kind;
        public String work;
        public List<String> options;

        public Stop() {
        }

        public Stop(String kind, String work, List<String> options) {
            this.kind = kind;
            this.work = work;
            this.options = options == null || options.isEmpty() ? null : new ArrayList<>(options);
        }
    }

    /** Where the build stands, for the front end to show. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"phase", "tasksDone", "tasksTotal"})
    public static class Progress {
        public String phase;
        public Integer tasksDone;
        public Integer tasksTotal;

        public Progress() {
        }

        public Progress(String phase, int tasksDone, int tasksTotal) {
            this.phase = phase;
            this.tasksDone = tasksDone;
            this.tasksTotal = tasksTotal;
        }
    }

    static Answer of(String kind, String feature, int stage, String message) {
        Answer a = new Answer();
        a.kind = kind;
        a.feature = feature;
        a.stage = stage;
        a.message = message;
        return a;
    }

    /** True for a typed ask (a choice), false for a question ask or another kind. */
    @JsonIgnore
    public boolean isChoice() {
        return ASK.equals(kind) && ask != null && ask.type != null;
    }
}
