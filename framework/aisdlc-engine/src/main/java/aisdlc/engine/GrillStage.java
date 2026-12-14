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
        Map<String, Object> sync = pendingStaleSync(st);
        if (sync != null) {
            recheckContract(ctx, engine, feature); // a finding of a changed chunk is seen again, or resolved (A13)
        }
        if (completedRounds(st) == 0 || sync != null) {
            return agentRound(ctx, isBatch, sync); // after a re-ingest that changed chunks: one round on them (A13)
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
            return agentRound(ctx, false, null);
        }
        return ctx.done("Stage 4 (grill) is done: " + summary(svc) + " " + StepContext.nextHint(st));
    }

    private Answer agentRound(StepContext ctx, boolean batch, Map<String, Object> sync) {
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        String feature = ctx.feature();
        String agent = engine.config().getString("agents.grill", "aisdlc:griller");
        int round = engine.questions(feature).openRound(batch);
        Map<String, String> extra = sync == null ? null : Map.of("changedChunks", changedChunks(sync));
        String brief = ctx.briefs().write1a("grill-round", feature, round, null, extra);
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "griller", brief, "Run the " + agent
                + " agent on the brief: grilling round " + round + (batch ? " (batch)" : "")
                + (sync == null ? "" : ", on the design chunks the last ingest changed") + ".")
                .hideRole()
                .onIssue((st, a) -> {
                    st.grill.round = round;
                    st.grill.lastRoundAt = engine.clock().iso();
                    st.grill.asked = new ArrayList<>();
                });
        if (sync != null) {
            call.data(D_STALE, String.valueOf(sync.get("ingestedAt")));
        }
        return ctx.agent(call);
    }

    // ---- after a re-ingest (A13) ----

    /** The history event of a griller run that looked at the chunks a re-ingest changed. */
    static final String STALE_ROUND = "grill.stale-round";
    /** The open step's data key: the ingest whose changed chunks the run looks at. */
    static final String D_STALE = "staleFor";

    /**
     * The last re-ingest that changed chunks ({@code stale.synced} with chunks) after the last completed griller round
     * or stale run; null when there is none. One griller run on those chunks is due (A13).
     */
    static Map<String, Object> pendingStaleSync(FeatureState s) {
        Map<String, Object> pending = null;
        for (FeatureState.HistoryEntry h : s.history) {
            if (ROUND_DONE.equals(h.event) || STALE_ROUND.equals(h.event)) {
                pending = null;
            } else if (StaleSync.EVENT.equals(h.event) && h.detail != null && h.detail.get("chunks") instanceof List<?> l
                    && !l.isEmpty()) {
                pending = h.detail;
            }
        }
        return pending;
    }

    /** The chunks a re-ingest changed, for the brief. */
    static String changedChunks(Map<String, Object> sync) {
        List<String> lines = new ArrayList<>();
        if (sync.get("chunks") instanceof List<?> l) {
            l.forEach(c -> lines.add("- " + c));
        }
        lines.add("");
        lines.add("The design was ingested again at " + sync.get("ingestedAt") + ", and these chunks changed or went away.");
        return String.join("\n", lines);
    }

    /**
     * Runs the contract check again after a re-ingest, so a stale finding is seen again (open) or resolved. Nothing to do
     * without a pinned contract or findings; a check that cannot run is recorded, and its stale findings stay in the exit
     * checks.
     */
    static void recheckContract(StepContext ctx, Engine engine, String feature) {
        if (!Files.isRegularFile(engine.paths().pinFile()) || !Files.isRegularFile(engine.paths().findingsJson(feature))) {
            return;
        }
        try {
            new aisdlc.contract.ContractCheck(engine.root(), engine.clock()).run(feature);
            new StaleSync(engine).reopenStale(feature);
        } catch (AisdlcException e) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("why", e.getMessage());
            ctx.record("contract.recheck-failed", d);
        }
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
        recordStaleRun(ctx, step);
        return null;
    }

    /** A run on the chunks a re-ingest changed is recorded once it is reported, so it is not issued again (A13). */
    static void recordStaleRun(StepContext ctx, OpenStepView step) {
        String ingestedAt = step.dataString(D_STALE);
        if (ingestedAt != null) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("ingestedAt", ingestedAt);
            d.put("step", step.id());
            ctx.record(STALE_ROUND, d);
        }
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
        List<String> out = new ArrayList<>();
        if (Files.isRegularFile(engine.paths().questionsJson(feature))) {
            out.addAll(engine.questions(feature).exitCheck().failures());
        }
        for (String f : aisdlc.questions.ClarificationsCheck.staleFindingIds(engine.paths().findingsJson(feature))) {
            out.add("finding " + f + " is stale: its design chunk changed after a re-ingest, and the contract check has not "
                    + "run on it again (aisdlc step runs it)");
        }
        return out;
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
