package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionRules;
import aisdlc.questions.QuestionService;
import aisdlc.questions.QuestionsFile;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Stage 4, grill (slice 1a's loop): a griller round, then the developer's questions one at a time, then the export of
 * the others' questions, then another round while answers came in and rounds are left.
 */
public final class GrillStage implements StageHandler {

    static final String ROUND_DONE = "grill.round.completed";

    private final Engine engine;

    public GrillStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return 4;
    }

    @Override
    public Answer decide(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState st = ctx.state();
        if (ctx.batch() && !st.grill.batch) {
            st = ctx.update(x -> x.grill.batch = true);
        }
        boolean isBatch = st.grill.batch;
        if (completedRounds(st) == 0) {
            return agentRound(ctx, isBatch);
        }
        QuestionService svc = engine.questions(feature);
        if (isBatch) {
            return ctx.done("Batch grilling is done: " + summary(svc) + " " + StepContext.nextHint(st));
        }
        Optional<Question> next = svc.nextDeveloperQuestion(st.grill.asked);
        if (next.isPresent()) {
            Question q = next.get();
            return ctx.askQuestion(q, x -> x.grill.asked.add(q.id));
        }
        List<Question> external = svc.unexportedExternal();
        if (!external.isEmpty()) {
            List<String> ids = external.stream().map(q -> q.id).toList();
            return ctx.human("export-questions", "aisdlc questions export --format md --to " + ctx.featureRel()
                    + "questions-export.md" + ctx.featureFlag(), "Questions for a BA or an API designer are waiting to be "
                    + "sent out (" + String.join(", ", ids) + "). Export them and send the file.");
        }
        int max = engine.config().getInt("grill.maxRounds", 3);
        if (!svc.answersSinceLastRound().isEmpty() && completedRounds(st) < max) {
            return agentRound(ctx, false);
        }
        return ctx.done("Stage 4 (grill) is done: " + summary(svc) + " " + StepContext.nextHint(st));
    }

    private Answer agentRound(StepContext ctx, boolean batch) {
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        String feature = ctx.feature();
        String agent = engine.config().getString("agents.grill", "aisdlc:griller");
        int round = engine.questions(feature).openRound(batch);
        String brief = ctx.briefs().write1a("grill-round", feature, round, null, null);
        return ctx.agent(new StepContext.AgentCall(agent, "griller", brief, "Run the " + agent
                + " agent on the brief: grilling round " + round + (batch ? " (batch)" : "") + ".")
                .hideRole()
                .onIssue((st, a) -> {
                    st.grill.round = round;
                    st.grill.lastRoundAt = engine.clock().iso();
                    st.grill.asked = new ArrayList<>();
                }));
    }

    /** After a griller round: {@code questions.json} must be valid; the round is recorded as completed. */
    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        int round = s.grill.round;
        Map<String, Object> detail = new LinkedHashMap<>();
        try {
            QuestionsFile f = engine.questions(feature).load();
            detail.put("round", round);
            detail.put("questionsAdded", f.questions.stream().filter(q -> q.round == round).count());
            detail.put("blocking", f.questions.stream().filter(q -> q.round == round && q.blocking).count());
        } catch (AisdlcException e) {
            return "questions.json is not valid after round " + round + ": " + e.getMessage();
        }
        ctx.record(ROUND_DONE, detail);
        return null;
    }

    /** An abandoned or expired ask leaves its question open, to be asked again. */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (step.isAsk() && step.answer().ask != null && step.answer().ask.questionId != null) {
            String qid = step.answer().ask.questionId;
            ctx.update(st -> st.grill.asked.remove(qid));
        }
    }

    /** No open blocking question; one carried as an assumption needs an override (N-21). */
    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return List.of();
        }
        return new ArrayList<>(engine.questions(feature).exitCheck().failures());
    }

    static int completedRounds(FeatureState s) {
        int n = 0;
        for (FeatureState.HistoryEntry h : s.history) {
            if (ROUND_DONE.equals(h.event)) {
                n++;
            }
        }
        return n;
    }

    private static String summary(QuestionService svc) {
        QuestionsFile f = svc.load();
        long blocking = f.questions.stream().filter(q -> q.blocking).count();
        long open = f.questions.stream().filter(QuestionRules::isOpen).count();
        return f.questions.size() + " question(s), " + blocking + " blocking, " + open + " open.";
    }
}
