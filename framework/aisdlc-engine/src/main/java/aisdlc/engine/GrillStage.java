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
 *
 * <p><b>Two tracks</b> (slice 2, DD-27, T-5, D-074). A round has a functional run (today's run, brief {@code grill-round})
 * and a technical run (brief {@code grill-technical}), each in a fresh context and each only while its track has work
 * ({@link Tracks}). {@code grill.due} holds the runs of the round under way; the round is complete
 * ({@code grill.round.completed}) when the last of them reports. A feature with no technical source runs exactly as
 * before: one functional run per round.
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
            return agentRound(ctx, isBatch, sync, List.of(Tracks.FUNCTIONAL)); // one round on the changed chunks (A13)
        }
        if (!st.grill.due.isEmpty()) {
            return agentRun(ctx, st.grill.due.get(0), isBatch, null, st.grill.round, null); // the round's next run
        }
        if (completedRounds(st) == 0) {
            // D-089: the first question is the jar's, one tier or two, so the griller's first round knows where the APIs go
            Optional<Answer> structure = new LibraryWork(engine).structure(ctx);
            if (structure.isPresent()) {
                return structure.get();
            }
        }
        Tracks tracks = Tracks.withKnowledge(engine, feature);
        KnowledgeLayers knowledge = new KnowledgeLayers(engine);
        if (completedRounds(st) == 0) {
            knowledge.refresh(feature, true, false); // slice 2, DD-28: the feature's matches, before the first round
            List<String> due = tracks.firstRound();
            if (due.isEmpty()) {
                return ctx.done("Stage 4 (grill) is done: nothing to grill. The feature has no design, no document and no "
                        + "note. " + StepContext.nextHint(st));
            }
            return agentRound(ctx, isBatch, null, due);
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
        knowledge.refresh(feature, false, false); // a skill a new input names is a new technical source (DD-28)
        boolean sourcesChanged = tracks.anySourcesChanged(st); // a new or changed source runs a round (DD-27)
        if ((!svc.answersSinceLastRound().isEmpty() && completedRounds(st) < max) || sourcesChanged) {
            List<String> due = tracks.laterRound(st);
            if (!due.isEmpty()) {
                return agentRound(ctx, false, null, due);
            }
        }
        return ctx.done("Stage 4 (grill) is done: " + summary(svc) + " " + StepContext.nextHint(st));
    }

    /** Opens a round and issues its first due run. */
    private Answer agentRound(StepContext ctx, boolean batch, Map<String, Object> sync, List<String> due) {
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        int round = engine.questions(ctx.feature()).openRound(batch);
        return agentRun(ctx, due.get(0), batch, sync, round, due);
    }

    /**
     * One griller run of a round: {@code track}'s brief. {@code due} is given for a round's first run (it starts the
     * round's bookkeeping), and null for a later run of the same round.
     */
    private Answer agentRun(StepContext ctx, String track, boolean batch, Map<String, Object> sync, int round,
                            List<String> due) {
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        String feature = ctx.feature();
        String agent = engine.config().getString("agents.grill", "aisdlc:griller");
        boolean technical = Tracks.TECHNICAL.equals(track);
        Tracks tracks = Tracks.withKnowledge(engine, feature);
        String sources = tracks.sources(track);
        String brief;
        if (technical) {
            brief = ctx.briefs().writeTechnical(feature, round);
        } else {
            Map<String, String> extra = new java.util.LinkedHashMap<>();
            if (sync != null) {
                extra.put("changedChunks", changedChunks(sync));
            }
            brief = ctx.briefs().writeFunctional(feature, round, extra);
        }
        boolean several = due != null ? due.size() > 1 : true;
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "griller", brief, "Run the " + agent
                + " agent on the brief: grilling round " + round + (batch ? " (batch)" : "")
                + (several ? ", " + track + " run" : "")
                + (sync == null ? "" : ", on the design chunks the last ingest changed") + ".")
                .hideRole()
                .onIssue((st, a) -> {
                    String now = engine.clock().iso();
                    if (due != null) {
                        st.grill.round = round;
                        st.grill.lastRoundAt = now;
                        st.grill.asked = new ArrayList<>();
                        st.grill.due = new ArrayList<>(due);
                    }
                    FeatureState.Track t = st.grill.tracks.computeIfAbsent(track, k -> new FeatureState.Track());
                    t.round = round;
                    t.issuedAt = now;
                    t.sources = sources;
                });
        call.data(D_TRACK, track);
        if (sync != null) {
            call.data(D_STALE, String.valueOf(sync.get("ingestedAt")));
        }
        return ctx.agent(call);
    }

    /** The open step's data key: the run's track (DD-27); {@code questions add} sets it on every question the run adds. */
    static final String D_TRACK = "track";
    /** The history event of one griller run of a round (slice 2). */
    static final String RUN_DONE = "grill.run.completed";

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

    /**
     * After a griller round: the griller's knowledge flags are read (slice 2, spec 10.4); {@code questions.json} must be
     * valid; the round is recorded as completed.
     */
    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        String feature = ctx.feature();
        new KnowledgeFlags(engine).collect(feature, step.id());
        FeatureState s = ctx.state();
        int round = s.grill.round;
        Map<String, Object> detail = new LinkedHashMap<>();
        String track = step.dataString(D_TRACK) == null ? Tracks.FUNCTIONAL : step.dataString(D_TRACK);
        Map<String, Object> run = new LinkedHashMap<>();
        try {
            QuestionsFile f = engine.questions(feature).load();
            detail.put("round", round);
            detail.put("questionsAdded", f.questions.stream().filter(q -> q.round == round).count());
            detail.put("blocking", f.questions.stream().filter(q -> q.round == round && q.blocking).count());
            run.put("round", round);
            run.put("track", track);
            run.put("questionsAdded", f.questions.stream().filter(q -> q.round == round && track.equals(q.track())).count());
        } catch (AisdlcException e) {
            return "questions.json is not valid after round " + round + ": " + e.getMessage();
        }
        List<String> ran = new ArrayList<>();
        boolean[] complete = {false};
        boolean[] several = {false};
        ctx.update(st -> {
            FeatureState.Track t = st.grill.tracks.computeIfAbsent(track, k -> new FeatureState.Track());
            t.reportedAt = engine.clock().iso();
            several[0] = st.grill.due.size() > 1;
            st.grill.due.remove(track);
            complete[0] = st.grill.due.isEmpty();
            for (Map.Entry<String, FeatureState.Track> e : st.grill.tracks.entrySet()) {
                if (e.getValue().round == round) {
                    ran.add(e.getKey());
                }
            }
        });
        boolean twoTracks = several[0] || ran.size() > 1 || Tracks.TECHNICAL.equals(track);
        if (twoTracks) {
            ctx.record(RUN_DONE, run);
        }
        if (complete[0]) {
            if (twoTracks) {
                detail.put("tracks", ran);
            }
            ctx.record(ROUND_DONE, detail);
        }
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

    /**
     * An abandoned or expired ask leaves its question open, to be asked again. An abandoned griller run before any run of
     * its round reported ends the round's bookkeeping, so the next step opens a new round, as before slice 2; one
     * abandoned after a run of the round reported is issued again within the round.
     */
    /** The structure question's answer (D-089), the one choice this stage asks. */
    @Override
    public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
        if (LibraryWork.isStructureAsk(step)) {
            new LibraryWork(engine).afterStructure(ctx, step, report);
        }
    }

    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (LibraryWork.isStructureAsk(step)) {
            return; // nothing was recorded: the question is asked again
        }
        if (step.isAsk() && step.answer().ask != null && step.answer().ask.questionId != null) {
            String qid = step.answer().ask.questionId;
            ctx.update(st -> st.grill.asked.remove(qid));
            return;
        }
        ctx.update(st -> {
            boolean reported = st.grill.tracks.values().stream().anyMatch(t -> t.round == st.grill.round
                    && t.reportedAt != null && t.issuedAt != null && t.reportedAt.compareTo(t.issuedAt) >= 0);
            if (!reported) {
                st.grill.due = new ArrayList<>();
            }
        });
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

    /**
     * Warns when the stage is left although the questioning agent never ran for the feature (the user, 2026-12-15: nothing
     * told a developer). It only warns. No warning once a run was reported, also one that found nothing to ask. A workflow
     * that skips stage 4 (a quick change) never runs this check.
     */
    @Override
    public List<String> exitWarnings(String feature, FeatureState s) {
        if (ran(s)) {
            return List.of();
        }
        return List.of(Tracks.withKnowledge(engine, feature).firstRound().isEmpty()
                ? "the questioning agent (griller) has not run: this feature has no design, no document and no note it could "
                        + "ask about. Add them in stage 1, or go on without questions"
                : "the questioning agent (griller) has not run, so nobody has looked for open questions in this feature's "
                        + "inputs. Run it first (aisdlc step, or Run in the UI), or go on without questions");
    }

    /**
     * True when a griller run of stage 4 was reported. A state rebuilt from the files has lost its history (and says so
     * with {@code rebuiltAt}), so it counts as run: a warning must not be wrong.
     */
    public static boolean ran(FeatureState s) {
        return s.rebuiltAt != null || completedRounds(s) > 0
                || s.grill.tracks.values().stream().anyMatch(t -> t.reportedAt != null);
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
