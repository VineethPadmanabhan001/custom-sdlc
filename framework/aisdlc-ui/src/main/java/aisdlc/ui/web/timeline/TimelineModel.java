package aisdlc.ui.web.timeline;

import aisdlc.core.FeatureState;
import aisdlc.engine.Answer;
import aisdlc.engine.Engine;
import aisdlc.engine.IngestStage;
import aisdlc.engine.NeedsCheck;
import aisdlc.engine.Stages;
import aisdlc.runner.RunView;
import aisdlc.watch.Agent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the timeline shows (section 9.4), made from the feature's state and its {@link RunView}: one row per stage of the
 * mode with its status and badges, and the current stage's box. Pure: it reads nothing and writes nothing, so its rules
 * are tested without a server.
 */
public final class TimelineModel {

    /** The main button (9.4): one of these, or none while something moves. */
    public enum Main { RUN, CONTINUE, CHECK_AGAIN, RESUME, RETRY, NEXT }

    /** How a {@code human} answer's action is shown (6.7, "Other human actions"). */
    public enum HumanKind {
        /** {@code advance}: <b>Next</b>. */
        NEXT,
        /**
         * {@code gather-inputs} (slice 2, stage 1): the inputs so far, the design's path field (optional), a link to the
         * Inputs screen, and <b>Inputs complete</b>.
         */
        GATHER_INPUTS,
        /** {@code run-command} for ingest: a path field and a button. */
        INGEST,
        /** {@code run-command} for the contract pin: a path field, a name and a button. */
        PIN,
        /** Any other command: the command with a copy button. */
        COMMAND,
        /** {@code export-questions}: <b>Export</b> on the Q&amp;A screen. */
        EXPORT,
        /**
         * {@code commit-or-stash}, {@code switch-branch}, {@code switch-back}, and DD-33's {@code resolve-conflict}: the
         * command, and <b>Check again</b>.
         */
        CHECK_AGAIN,
        /** {@code open-pr}, {@code retarget}: the PR panel. */
        PR,
        /** {@code restack}: <b>Restack</b>. */
        RESTACK,
        /** {@code run-precheck}: <b>Run the precheck</b>, with the build lines. */
        PRECHECK,
        /**
         * {@code needs} (slice 2, DD-30): a task waits for a linked feature. The message, and <b>Confirm</b> with an
         * optional reason ({@code needs done <task>}, human-only).
         */
        NEEDS
    }

    /** How one of a {@code stop}'s options is shown (6.7). */
    public enum OptionKind {
        /** {@code aisdlc plan revise --split <task>}: a reason and a button. */
        SPLIT,
        /** {@code aisdlc task done <task> --by-hand}: a button. */
        TASK_DONE,
        /** {@code aisdlc state accept-edit <file> --reason "<why>"}: a reason and a button. */
        ACCEPT_EDIT,
        /** {@code aisdlc state advance ... --override "<reason>"}: <b>Go on anyway</b> with a reason. */
        OVERRIDE,
        /** Another command: shown with a copy button. */
        COMMAND,
        /** Words for people. */
        TEXT
    }

    /** A badge of a stage row. */
    public record Badge(String kind, String css, String text) {
    }

    /** One stage of the feature's mode. {@code status}: done, current, skipped or not-reached. */
    public record StageRow(int stage, String name, String status, String phase, List<Badge> badges, boolean skippable) {

        public boolean current() {
            return "current".equals(status);
        }
    }

    /** A typed ask's decision panel (6.2). */
    public record Decision(String stepId, String type, String prompt, String detail, List<Choice> choices) {
    }

    /** One choice of a decision. */
    public record Choice(String value, String label, boolean needsText) {
    }

    /** A question the run waits for: answered on the Q&amp;A screen. */
    public record Question(String stepId, String questionId, String question, String recommended) {
    }

    /** A {@code human} answer's control. {@code task}: the task of a {@code needs} answer, else null. */
    public record HumanControl(String action, HumanKind kind, String command, String onto, String task) {
    }

    /** One option of a {@code stop}. */
    public record StopOption(OptionKind kind, String text, String task, String file) {
    }

    /** The current stage's box. */
    public record Box(String status, String reason, String agentLabel, String stepId, String answerKind, String message,
                      String answerReason, Decision decision, Question question, HumanControl human, String stopKind,
                      String stopWork, List<StopOption> stopOptions, Main main, boolean showNext, boolean canStopAgent,
                      boolean canAbandon, String otherFeature, boolean continueIntoFull, boolean complete,
                      boolean paused) {

        public boolean moving() {
            return "STEPPING".equals(status) || "AGENT_RUNNING".equals(status) || "WAITING_FOR_APPROVAL".equals(status);
        }

        public boolean agentWorking() {
            return agentLabel != null && ("AGENT_RUNNING".equals(status) || "WAITING_FOR_APPROVAL".equals(status));
        }

        public boolean nextHighlighted() {
            return main == Main.NEXT;
        }
    }

    private static final Pattern SPLIT = Pattern.compile("^aisdlc plan revise --split (\\S+)");
    private static final Pattern TASK_DONE = Pattern.compile("^aisdlc task done (\\S+) --by-hand");
    private static final Pattern ACCEPT_EDIT = Pattern.compile("^aisdlc state accept-edit (\\S+) --reason");
    private static final Pattern OVERRIDE = Pattern.compile("^aisdlc state advance\\b.*--override");
    private static final Pattern ONTO = Pattern.compile("--onto\\s+(\\S+)");
    private static final Pattern NEEDS_DONE = Pattern.compile("^aisdlc needs done (\\S+)");
    private static final List<String> CHECK_AGAIN = List.of("commit-or-stash", "switch-branch", "switch-back",
            "resolve-conflict"); // DD-33: settle the files by hand, then check again

    /** The title stage 1 shows (slice 2, 5.5; O-96): {@code Stages.name(1)} stays {@code ingest} in the engine. */
    public static final String GATHER_INPUTS_TITLE = "Gather inputs";
    /** The badge of stage 3 for a feature without a design (slice 2, T-7). */
    public static final String NO_DESIGN_TABLE = "no design mapping table";
    /**
     * The badge of the current stage when a skill was first matched after the clarifications (slice 2, 8.3; T-22), as
     * {@code status} says it.
     */
    public static final String NEW_KNOWLEDGE = "new knowledge since the clarifications";
    /** The history event of Next ({@code state advance}); its {@code warnings} are what the exit checks only warn about. */
    static final String ADVANCED = "state.advance";
    /** The stage whose row shows the grilling rounds. */
    static final int GRILL = 4;
    /** The stage that compares the design with the contract. */
    static final int CONTRACT = 3;
    /** The history event of a completed grilling round. */
    static final String ROUND_COMPLETED = "grill.round.completed";

    private TimelineModel() {
    }

    // ---- rows ----

    /** The title a stage shows: stage 1 is "Gather inputs"; the others keep their engine names. */
    public static String stageName(int stage) {
        return stage == 1 ? GATHER_INPUTS_TITLE : Stages.name(stage);
    }

    /** As {@link #rows(FeatureState, boolean)}, for a feature that has its design. */
    public static List<StageRow> rows(FeatureState s) {
        return rows(s, false);
    }

    /**
     * One row per stage of the feature's mode: 0 to 5 in mode understand, 0 to 12 otherwise (12 is the retro since
     * slice 2; the feature is complete at 13, which has no row).
     *
     * @param noDesignTable true when the feature has no design (no {@code design/manifest.json}) once stage 1 is over:
     *                      stage 3's row then carries the badge "no design mapping table"
     */
    public static List<StageRow> rows(FeatureState s, boolean noDesignTable) {
        boolean understand = FeatureState.MODE_UNDERSTAND.equals(s.mode);
        boolean complete = Engine.isComplete(s);
        int last = understand ? Stages.LAST_UNDERSTAND : Stages.LAST;
        String phase = "P" + Math.max(1, s.phase);
        List<StageRow> out = new ArrayList<>();
        for (int stage = 0; stage <= last; stage++) {
            boolean skipped = skipped(s, stage, understand, phase);
            String status;
            if (complete || stage < s.stage) {
                status = skipped ? "skipped" : "done";
            } else if (stage == s.stage) {
                status = "current";
            } else {
                status = skipped ? "skipped" : "not-reached";
            }
            List<Badge> badges = new ArrayList<>();
            for (FeatureState.Override o : s.overrides) {
                if (o.stage == stage) {
                    badges.add(new Badge("override", "warn", "override: " + nz(o.check) + "; reason: " + nz(o.reason)
                            + " (" + nz(o.at) + ")"));
                }
            }
            for (FeatureState.Skip k : s.skipped) {
                if (k.stage == stage) {
                    badges.add(new Badge("skipped", "info", "skipped" + (k.phase == null ? "" : " in " + k.phase) + ": "
                            + nz(k.reason)));
                }
            }
            if (stage == CONTRACT && noDesignTable && !"skipped".equals(status)) {
                badges.add(new Badge("no-design", "warn", NO_DESIGN_TABLE));
            }
            if (stage == GRILL) {
                badges.addAll(rounds(s));
            }
            if ("current".equals(status)) {
                FeatureState.RedUntil red = s.contract == null ? null : s.contract.redUntil;
                if (red != null) {
                    badges.add(new Badge("red-until", "bad", "red until " + nz(red.task)));
                }
                if (s.fix != null) {
                    badges.add(new Badge("fix", "warn", "fix open: " + nz(s.fix.phase) + " (fix " + s.fix.n + ")"));
                }
                if (s.knowledge != null && s.knowledge.newSinceClarifications != null
                        && !s.knowledge.newSinceClarifications.isEmpty()) {
                    badges.add(new Badge("new-knowledge", "warn", NEW_KNOWLEDGE + ": "
                            + String.join(", ", s.knowledge.newSinceClarifications)));
                }
            }
            boolean phaseRow = Stages.isPhaseStage(stage) && !understand && "current".equals(status);
            boolean skippable = !complete && stage >= s.stage && !"skipped".equals(status);
            out.add(new StageRow(stage, stageName(stage), status, phaseRow ? phase : null, badges, skippable));
        }
        return out;
    }

    /**
     * What the exit checks of the last <b>Next</b> only warned about (slice 2, O-109: {@code Lifecycle.Moved.warnings()},
     * which {@code state advance} records in the history): shown after the redirect, with the result. Empty when the
     * last advance warned about nothing, or there is none.
     */
    public static List<String> advanceWarnings(FeatureState s) {
        for (int i = s.history.size() - 1; i >= 0; i--) {
            FeatureState.HistoryEntry h = s.history.get(i);
            if (!ADVANCED.equals(h.event)) {
                continue;
            }
            List<String> out = new ArrayList<>();
            if (h.detail != null && h.detail.get("warnings") instanceof List<?> l) {
                for (Object w : l) {
                    if (w != null) {
                        out.add(w.toString());
                    }
                }
            }
            return out;
        }
        return List.of();
    }

    /**
     * One badge per completed grilling round, naming the tracks that ran in it (slice 2, DD-27): the round's
     * {@code tracks} in the history, which is there only when the technical track took part; else "functional".
     */
    static List<Badge> rounds(FeatureState s) {
        List<Badge> out = new ArrayList<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if (!ROUND_COMPLETED.equals(h.event) || h.detail == null) {
                continue;
            }
            Map<String, Object> d = h.detail;
            Object round = d.get("round");
            List<String> tracks = new ArrayList<>();
            if (d.get("tracks") instanceof List<?> l) {
                for (Object t : l) {
                    if (t != null) {
                        tracks.add(t.toString());
                    }
                }
            }
            if (tracks.isEmpty()) {
                tracks.add("functional");
            }
            out.add(new Badge("round", "info", "round " + (round == null ? "?" : round) + ": "
                    + String.join(" and ", tracks)));
        }
        return out;
    }

    private static boolean skipped(FeatureState s, int stage, boolean understand, String phase) {
        for (FeatureState.Skip k : s.skipped) {
            if (k.stage != stage) {
                continue;
            }
            if (!Stages.isPhaseStage(stage) || understand || k.phase == null || k.phase.equals(phase)) {
                return true;
            }
        }
        return false;
    }

    // ---- the current stage's box ----

    /** The box of the current stage, from the state and the run's view. */
    public static Box box(FeatureState s, RunView v) {
        boolean complete = Engine.isComplete(s);
        RunView.Status st = v.status();
        Answer a = v.answer();
        String kind = a == null ? null : a.kind;
        Decision decision = null;
        Question question = null;
        if (st == RunView.Status.WAITING_FOR_DEVELOPER && a != null && Answer.ASK.equals(kind) && a.ask != null) {
            if (a.isChoice()) {
                List<Choice> choices = new ArrayList<>();
                if (a.ask.choices != null) {
                    for (Answer.Choice c : a.ask.choices) {
                        choices.add(new Choice(c.value, c.label == null ? c.value : c.label, c.needsText()));
                    }
                }
                decision = new Decision(a.id, a.ask.type, a.ask.prompt, a.ask.detail, choices);
            } else {
                question = new Question(a.id, a.ask.questionId, a.ask.question, a.ask.recommended);
            }
        }
        boolean idle = st == RunView.Status.IDLE;
        HumanControl human = idle && Answer.HUMAN.equals(kind) && a.human != null ? human(a.human) : null;
        List<StopOption> options = new ArrayList<>();
        String stopKind = null;
        String stopWork = null;
        if (idle && Answer.STOP.equals(kind)) {
            if (a.stop != null) {
                stopKind = a.stop.kind;
                stopWork = a.stop.work;
                if (a.stop.options != null) {
                    for (String o : a.stop.options) {
                        options.add(option(o));
                    }
                }
            }
        }
        boolean shown = idle && kind != null && !Answer.AGENT.equals(kind) && !Answer.ASK.equals(kind);
        // review X1: a restack paused at a conflict goes on with Run, also on a complete feature, and never with Next
        boolean paused = s.conflict != null;
        Main main = main(st, kind, human, complete && !paused);
        if (paused && idle && (main == null || main == Main.NEXT)) {
            main = Main.RUN;
        }
        boolean agentStatus = st == RunView.Status.AGENT_RUNNING || st == RunView.Status.WAITING_FOR_APPROVAL;
        boolean canAbandon = st == RunView.Status.HELD_ELSEWHERE || st == RunView.Status.ENGINE_PROBLEM
                || st == RunView.Status.NEEDS_RESUME || st == RunView.Status.WAITING_FOR_DEVELOPER || agentStatus
                || s.openStep != null || s.run != null && !complete;
        boolean intoFull = complete && FeatureState.MODE_UNDERSTAND.equals(s.mode);
        return new Box(st.name(), v.reason(), agentStatus || st == RunView.Status.ENGINE_PROBLEM ? label(v.agent()) : null,
                v.stepId(), kind, shown || question != null || decision != null ? a.message : null,
                shown ? a.reason : null, decision, question, human, stopKind, stopWork, options, main,
                !complete && !paused && st.settled() && (s.openStep == null || idle), agentStatus, canAbandon, v.otherFeature(),
                intoFull, complete, paused);
    }

    static Main main(RunView.Status st, String kind, HumanControl human, boolean complete) {
        return switch (st) {
            case NEEDS_RESUME -> Main.RESUME;
            case ENGINE_PROBLEM -> Main.RETRY;
            case IDLE -> {
                if (complete) {
                    yield null;
                }
                if (Answer.DONE.equals(kind)) {
                    yield Main.NEXT;
                }
                if (Answer.HUMAN.equals(kind)) {
                    if (human != null && human.kind() == HumanKind.NEXT) {
                        yield Main.NEXT;
                    }
                    yield human != null && human.kind() == HumanKind.CHECK_AGAIN ? Main.CHECK_AGAIN : Main.CONTINUE;
                }
                yield Answer.STOP.equals(kind) ? Main.CONTINUE : Main.RUN;
            }
            default -> null;
        };
    }

    /** The control of a {@code human} answer (6.7). */
    public static HumanControl human(Answer.Human h) {
        String action = h.action == null ? "" : h.action;
        String command = h.command;
        String cmd = command == null ? "" : command.strip();
        HumanKind kind;
        if ("advance".equals(action)) {
            kind = HumanKind.NEXT;
        } else if (IngestStage.ACTION.equals(action)) {
            kind = HumanKind.GATHER_INPUTS;
        } else if ("run-command".equals(action)) {
            kind = cmd.startsWith("aisdlc ingest") ? HumanKind.INGEST
                    : cmd.startsWith("aisdlc contract pin") ? HumanKind.PIN : HumanKind.COMMAND;
        } else if ("export-questions".equals(action)) {
            kind = HumanKind.EXPORT;
        } else if (CHECK_AGAIN.contains(action)) {
            kind = HumanKind.CHECK_AGAIN;
        } else if ("open-pr".equals(action) || "retarget".equals(action)) {
            kind = HumanKind.PR;
        } else if ("restack".equals(action)) {
            kind = HumanKind.RESTACK;
        } else if ("run-precheck".equals(action)) {
            kind = HumanKind.PRECHECK;
        } else if (NeedsCheck.ACTION.equals(action)) {
            kind = HumanKind.NEEDS;
        } else {
            kind = HumanKind.COMMAND;
        }
        String onto = null;
        if (kind == HumanKind.RESTACK) {
            Matcher m = ONTO.matcher(cmd);
            onto = m.find() ? m.group(1) : null;
        }
        String task = null;
        if (kind == HumanKind.NEEDS) {
            Matcher m = NEEDS_DONE.matcher(cmd);
            task = m.find() ? m.group(1) : null;
        }
        return new HumanControl(action, kind, command, onto, task);
    }

    /** How a {@code stop} option is shown (6.7). */
    public static StopOption option(String text) {
        String t = text == null ? "" : text.strip();
        Matcher m = SPLIT.matcher(t);
        if (m.find()) {
            return new StopOption(OptionKind.SPLIT, t, m.group(1), null);
        }
        m = TASK_DONE.matcher(t);
        if (m.find()) {
            return new StopOption(OptionKind.TASK_DONE, t, m.group(1), null);
        }
        m = ACCEPT_EDIT.matcher(t);
        if (m.find()) {
            return new StopOption(OptionKind.ACCEPT_EDIT, t, null, m.group(1));
        }
        if (OVERRIDE.matcher(t).find()) {
            return new StopOption(OptionKind.OVERRIDE, t, null, null);
        }
        if (t.startsWith("aisdlc ") || t.startsWith("git ")) {
            return new StopOption(OptionKind.COMMAND, t, null, null);
        }
        return new StopOption(OptionKind.TEXT, t, null, null);
    }

    /** {@code aisdlc:griller} gives {@code griller}. */
    static String label(String agent) {
        return agent == null || agent.isBlank() ? null : Agent.shortName(agent);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
