package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionRules;
import aisdlc.questions.QuestionService;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Section 8.3, item 7. Questions raised since stage 5 (a builder or planner ran {@code aisdlc questions add}): an open
 * developer question not yet asked gets an {@code ask} (1a's shape, {@link StepContext#askQuestion}); BA and
 * API-designer questions not yet exported get a {@code human} {@code export-questions}. Their answers are late answers
 * ({@link LateAnswers}).
 *
 * <p>"Since stage 5" is told from the list of question IDs the lock of {@code clarifications.md} recorded
 * ({@link DocumentLocks#LOCKED_EVENT}): a question that was not in it was raised later. A state with no such record
 * (a rebuilt one) has none.
 */
public final class RaisedQuestions implements StepInterceptor {

    private final Engine engine;

    public RaisedQuestions(Engine engine) {
        this.engine = engine;
    }

    @Override
    public Optional<Answer> before(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode) || s.stage < 6 || Engine.isComplete(s)
                || s.documents.clarifications.lockedAt == null
                || !Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return Optional.empty();
        }
        Set<String> old = questionsAtLock(s);
        if (old == null) {
            return Optional.empty();
        }
        QuestionService svc = engine.questions(feature);
        for (Question q : svc.all()) {
            if (old.contains(q.id) || !QuestionRules.isOpen(q) || !Question.DEVELOPER.equals(q.answerer)
                    || s.grill.asked.contains(q.id)) {
                continue;
            }
            return Optional.of(ctx.askQuestion(q, st -> st.grill.asked.add(q.id)));
        }
        List<String> external = new ArrayList<>();
        for (Question q : svc.unexportedExternal()) {
            if (!old.contains(q.id)) {
                external.add(q.id);
            }
        }
        if (!external.isEmpty()) {
            return Optional.of(ctx.human("export-questions", "aisdlc questions export --format md --to " + ctx.featureRel()
                    + "questions-export.md" + ctx.featureFlag(), "Questions raised since the clarifications were locked are "
                    + "for a BA or an API designer (" + String.join(", ", external) + "). Export them and send the file."));
        }
        return Optional.empty();
    }

    /** The IDs of the questions that existed when {@code clarifications.md} was locked; null when the record is not there. */
    private static Set<String> questionsAtLock(FeatureState s) {
        for (int i = s.history.size() - 1; i >= 0; i--) {
            FeatureState.HistoryEntry h = s.history.get(i);
            if (!DocumentLocks.LOCKED_EVENT.equals(h.event) || h.detail == null) {
                continue;
            }
            Map<String, Object> d = h.detail;
            if (d.get("questions") instanceof List<?> l) {
                Set<String> out = new HashSet<>();
                l.forEach(x -> out.add(String.valueOf(x)));
                return out;
            }
        }
        return null;
    }

    /** An abandoned ask leaves its question open, to be asked again. */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (step.isAsk() && step.answer().ask != null && step.answer().ask.questionId != null) {
            String qid = step.answer().ask.questionId;
            ctx.update(st -> st.grill.asked.remove(qid));
        }
    }
}
