package aisdlc.ui.web.questions;

import aisdlc.core.FeatureState;
import aisdlc.engine.Answer;
import aisdlc.engine.Stages;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionRules;
import aisdlc.questions.QuestionService;
import aisdlc.runner.RunView;
import aisdlc.ui.web.timeline.TimelineModel;
import java.util.ArrayList;
import java.util.List;

/**
 * The data of the Q&amp;A screen (9.6), read from {@code questions.json}, the feature's state and the runner's view. Plain
 * records, so the template shows each text with {@code th:text} and nothing else.
 *
 * @param repoId       the repo's URL ID
 * @param feature      the feature
 * @param stage        the feature's stage number
 * @param stageName    its name
 * @param late         true from stage 6: an answer now is a late answer (DD-11), and the form asks how it compares with
 *                     the assumption
 * @param runStatus    the run's status in words, or null when the runner has no view
 * @param decision     the typed ask that waits for the developer (patch, files or tests), or null
 * @param forYou       the developer's open questions; the open {@code ask} first
 * @param external     the open questions for a BA, an API designer or a tech lead
 * @param received     how many answers a BA, an API designer or a tech lead gave (they are listed under
 *                     {@code answered})
 * @param exported     how many of the open external questions were exported
 * @param answered     every question with a recorded answer
 * @param others       questions without an answer that are no longer open: deferred, stale, follow-up
 * @param resultText   the sentence of the result code in the address, or null
 * @param error        a refusal's one-line message, or null
 * @param draft        what the developer typed into a form that was refused, so it can be shown again, or null
 * @param importReport what an import did, or null
 * @param track        the track filter (slice 2, DD-27): {@code functional}, {@code technical}, or null for all. The
 *                     question the run waits for is shown whatever the filter
 * @param counts       how many questions there are: all, functional, technical
 */
public record QuestionsPage(String repoId, String feature, int stage, String stageName, boolean late, String runStatus,
                            Decision decision, List<QuestionRow> forYou, List<QuestionRow> external, int received,
                            int exported, List<QuestionRow> answered, List<QuestionRow> others, String resultText,
                            String error, Draft draft, ImportReport importReport, String track, TrackCounts counts) {

    /** How many questions each filter shows. */
    public record TrackCounts(int all, int functional, int technical) {
    }

    /** One question as the screen shows it; {@code track} is {@code functional} or {@code technical}. */
    public record QuestionRow(String id, int round, String track, String text, String why, String recommended,
                              String answerer, boolean blocking, String stakes, List<String> chunks,
                              List<String> findings, List<String> notes, String status, String statusNote,
                              String exportedAt, AnswerRow answer, boolean openAsk) {

        /** "chunk-a, chunk-b" or empty. */
        public String chunkList() {
            return String.join(", ", chunks);
        }

        public String findingList() {
            return String.join(", ", findings);
        }

        /** "DN-001, DN-002" or empty. */
        public String noteList() {
            return String.join(", ", notes);
        }

        /** {@code High stakes}. */
        public String stakesText() {
            return stakes == null || stakes.isBlank() ? "Stakes not said"
                    : Character.toUpperCase(stakes.charAt(0)) + stakes.substring(1) + " stakes";
        }

        public boolean external() {
            return !Question.DEVELOPER.equals(answerer);
        }

        /** The answerer in words: "the BA", "the API designer", "the tech lead", "you". */
        public String role() {
            return switch (answerer == null ? "" : answerer) {
                case Question.BA -> "the BA";
                case Question.API_DESIGNER -> "the API designer";
                case Question.TECH_LEAD -> "the tech lead";
                case Question.DEVELOPER -> "you";
                default -> answerer;
            };
        }
    }

    /** A recorded answer: the words as typed, who gave them, where, and how they compare with the assumption. */
    public record AnswerRow(String text, String by, String source, String at, String vsAssumption) {
    }

    /** A typed ask that waits: its prompt and detail, and the choices that are buttons. */
    public record Decision(String stepId, String prompt, String detail, List<ChoiceRow> choices) {
    }

    public record ChoiceRow(String value, String label, boolean needsText) {
    }

    /** The text of a form that was refused: the question's ID and what was typed. */
    public record Draft(String id, String text, String by, String vsAssumption) {
    }

    /** What an import did, list by list (imported, unchanged, pending, skipped). */
    public record ImportReport(List<String> imported, List<String> unchanged, List<String> pending,
                               List<String> skipped) {

        public static ImportReport of(QuestionService.Imported r) {
            return new ImportReport(List.copyOf(r.imported()), List.copyOf(r.unchanged()), List.copyOf(r.pending()),
                    List.copyOf(r.skipped()));
        }
    }

    /** The screen's data with every track shown. */
    public static QuestionsPage build(FeatureAccess.Target t, RunView view, String result, String error, Draft draft,
                                      ImportReport report) {
        return build(t, view, result, error, draft, report, null);
    }

    /** The track filter of the address: {@code functional} or {@code technical}; anything else shows all. */
    public static String track(String param) {
        return param != null && Question.TRACKS.contains(param) ? param : null;
    }

    /**
     * The screen's data.
     *
     * @param view   the runner's view of the feature, or null
     * @param result the result code of the address, as sent (unknown codes are ignored)
     * @param track  {@code functional} or {@code technical} to show that track only; null for all
     */
    public static QuestionsPage build(FeatureAccess.Target t, RunView view, String result, String error, Draft draft,
                                      ImportReport report, String track) {
        FeatureState state = t.engine().store().read(t.feature());
        QuestionService service = t.engine().questions(t.feature());
        String openAskId = openQuestionAsk(view);
        List<QuestionRow> forYou = new ArrayList<>();
        List<QuestionRow> external = new ArrayList<>();
        List<QuestionRow> answered = new ArrayList<>();
        List<QuestionRow> others = new ArrayList<>();
        int received = 0;
        int exported = 0;
        String filter = track(track);
        int all = 0;
        int technical = 0;
        for (Question q : service.all()) {
            all++;
            if (Question.TECHNICAL.equals(q.track())) {
                technical++;
            }
            boolean openAsk = q.id.equals(openAskId);
            if (filter != null && !filter.equals(q.track()) && !openAsk) {
                continue;
            }
            QuestionRow row = row(q, openAsk);
            if (q.answer != null) {
                answered.add(row);
                if (!Question.DEVELOPER.equals(q.answerer)) {
                    received++;
                }
            } else if (QuestionRules.isOpen(q)) {
                if (Question.DEVELOPER.equals(q.answerer)) {
                    if (row.openAsk()) {
                        forYou.add(0, row);
                    } else {
                        forYou.add(row);
                    }
                } else {
                    external.add(row);
                    if (q.exportedAt != null) {
                        exported++;
                    }
                }
            } else {
                others.add(row);
            }
        }
        return new QuestionsPage(t.repoId(), t.feature(), state.stage, TimelineModel.stageName(state.stage),
                state.stage > Stages.LAST_UNDERSTAND, view == null ? null : view.status().name(), decision(view), forYou,
                external, received, exported, answered, others,
                result, error, draft, report, filter,
                new TrackCounts(all, all - technical, technical));
    }

    private static QuestionRow row(Question q, boolean openAsk) {
        AnswerRow a = q.answer == null ? null
                : new AnswerRow(q.answer.text, q.answer.by, q.answer.source, q.answer.at, q.answer.vsAssumption);
        List<String> chunks = q.refs == null || q.refs.chunks == null ? List.of() : List.copyOf(q.refs.chunks);
        List<String> findings = q.refs == null || q.refs.findings == null ? List.of() : List.copyOf(q.refs.findings);
        List<String> notes = q.refs == null || q.refs.notes == null ? List.of() : List.copyOf(q.refs.notes);
        return new QuestionRow(q.id, q.round, q.track(), q.question, q.why, q.recommended, q.answerer, q.blocking,
                q.stakes, chunks, findings, notes, q.status, q.statusNote, q.exportedAt, a, openAsk);
    }

    /** The question the run waits for: an open {@code ask} without a type, in the status that waits for the developer. */
    static String openQuestionAsk(RunView view) {
        Answer ask = view == null || view.status() != RunView.Status.WAITING_FOR_DEVELOPER ? null : view.answer();
        if (ask == null || !Answer.ASK.equals(ask.kind) || ask.ask == null || ask.ask.type != null) {
            return null;
        }
        return ask.ask.questionId;
    }

    /** The typed ask the run waits for, or null. */
    static Decision decision(RunView view) {
        Answer ask = view == null || view.status() != RunView.Status.WAITING_FOR_DEVELOPER ? null : view.answer();
        if (ask == null || !ask.isChoice()) {
            return null;
        }
        List<ChoiceRow> choices = new ArrayList<>();
        if (ask.ask.choices != null) {
            for (Answer.Choice c : ask.ask.choices) {
                choices.add(new ChoiceRow(c.value, c.label == null || c.label.isBlank() ? c.value : c.label, c.needsText()));
            }
        }
        return new Decision(ask.id, ask.ask.prompt, ask.ask.detail, choices);
    }
}
