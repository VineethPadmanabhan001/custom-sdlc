package aisdlc.engine;

import aisdlc.contract.DeviationPatchService;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.questions.ClarificationsCheck;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Section 8.3, item 5, and section 8.9's late answers (DD-11, DD-20, N-17, N-19). A late answer is any answer recorded
 * after stage 5 was left, including the answers to questions a builder or planner raised since
 * ({@link RaisedQuestions}). One call of {@link #before} does the next of these:
 * <ol>
 *   <li><b>Marked as assumed:</b> the answer is what the build assumed. It is marked processed; nothing else happens.</li>
 *   <li><b>The griller run:</b> any other late answer. {@code agent} griller, brief {@code late-answer}, with
 *       {@code unlocked: ["clarifications.md", "deviation-patches.yaml"]}. It sets each status, marks an unmarked answer
 *       {@code --differs} or {@code --as-assumed}, and for a different one updates the record and its patches. After it
 *       {@code check clarifications} and the patch rules run (a failure gives one more run, then {@code stop}); the files
 *       become the accepted versions.</li>
 *   <li><b>The patch asks:</b> one {@code ask} of type {@code patch} for each new or changed patch. An accepted patch
 *       is merged into {@code deviations.yaml} and the effective contract; a rejected one (with its reason) sends the
 *       answers back to the griller.</li>
 *   <li><b>The revise run:</b> for each answer that differs, the jar opens a revision ({@code kind: late-answer}) that
 *       {@link ReviseRuns} runs. When the effective contract changed, {@code contract.redUntil} is set first (N-19);
 *       the revision's first new task becomes its {@code task}, and the contract change is committed with the plan
 *       change, without a precheck.</li>
 * </ol>
 * Before the planner has run (stage 6, no plan yet) a different answer needs no revise run: the plan is not written.
 */
public final class LateAnswers implements StepInterceptor {

    /** Griller runs a set of late answers gets when its checks fail. */
    static final int ATTEMPTS = 2;

    static final String HANDLED = "lateanswers.handled";
    static final String FAILED = "lateanswers.failed";
    static final String PATCH_REJECTED = "lateanswers.patch.rejected";
    static final String PROCESSED = "lateanswers.processed";
    static final String GAVE_UP = "lateanswers.gave-up";

    private final Engine engine;
    private final PatchWork work;

    public LateAnswers(Engine engine) {
        this.engine = engine;
        this.work = new PatchWork(engine);
    }

    private static boolean active(FeatureState s) {
        return !FeatureState.MODE_UNDERSTAND.equals(s.mode) && s.stage >= 6 && !Engine.isComplete(s)
                && s.documents.clarifications.lockedAt != null;
    }

    /**
     * The late answers not processed yet, in question order. Late means recorded after the last stage-5 griller run was
     * issued, or after stage 5 was left when no such run was (A20): that run's brief held the answers recorded before
     * it. A question counts as processed only for the answer recorded before it was processed: a second answer, recorded
     * later, is late again (A14). {@code lateAnswers.processed} keeps the IDs; the time comes from the history.
     */
    private List<Question> late(String feature, FeatureState s) {
        List<Question> out = new ArrayList<>();
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return out;
        }
        Map<String, String> processedAt = processedAt(s);
        for (Question q : engine.questions(feature).answersRecordedSince(lateSince(s))) {
            String at = processedAt.get(q.id);
            boolean processed = s.lateAnswers.processed.contains(q.id) && (at == null || !isAfter(q.answer.at, at));
            if (!processed) {
                out.add(q);
            }
        }
        return out;
    }

    /** The time after which an answer is late: the last stage-5 griller run's issue, if before the lock, else the lock. */
    static String lateSince(FeatureState s) {
        String locked = s.documents.clarifications.lockedAt;
        String lastRun = null;
        for (FeatureState.HistoryEntry h : s.history) {
            Map<String, Object> d = h.detail;
            if ("step.issued".equals(h.event) && d != null && "agent".equals(d.get("kind"))
                    && "stage-5".equals(d.get("owner")) && h.at != null && (locked == null || !isAfter(h.at, locked))) {
                lastRun = h.at;
            }
        }
        return lastRun != null ? lastRun : locked;
    }

    /** For each question, when it was last processed: a {@code lateanswers.processed} event, or a revision for it. */
    private static Map<String, String> processedAt(FeatureState s) {
        Map<String, String> at = new LinkedHashMap<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if (PROCESSED.equals(h.event) && h.detail != null && h.detail.get("questions") instanceof List<?> l) {
                for (Object id : l) {
                    at.merge(String.valueOf(id), h.at, (a, b) -> isAfter(b, a) ? b : a);
                }
            }
        }
        for (FeatureState.Revision r : s.plan.revisions) {
            if (r.question != null && r.at != null) {
                at.merge(r.question, r.at, (a, b) -> isAfter(b, a) ? b : a);
            }
        }
        return at;
    }

    private static boolean isAfter(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return java.time.Instant.parse(a).isAfter(java.time.Instant.parse(b));
    }

    private static boolean differs(Question q) {
        return q.answer != null && aisdlc.questions.Answer.DIFFERENT.equals(q.answer.vsAssumption);
    }

    private static boolean asAssumed(Question q) {
        return q.answer != null && aisdlc.questions.Answer.AS_ASSUMED.equals(q.answer.vsAssumption);
    }

    @Override
    public Optional<Answer> before(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        if (!active(s)) {
            return Optional.empty();
        }
        List<Question> late = late(feature, s);
        if (late.isEmpty() && s.lateAnswers.pending.isEmpty()) {
            return Optional.empty();
        }
        List<Question> unhandled = new ArrayList<>();
        for (Question q : late) {
            if (!s.lateAnswers.pending.contains(q.id)) {
                unhandled.add(q);
            }
        }
        // 1. answers marked as assumed need no run
        if (!unhandled.isEmpty() && unhandled.stream().allMatch(LateAnswers::asAssumed)) {
            List<String> ids = unhandled.stream().map(q -> q.id).toList();
            ctx.update(st -> {
                for (String id : ids) {
                    if (!st.lateAnswers.processed.contains(id)) {
                        st.lateAnswers.processed.add(id);
                    }
                }
                st.lateAnswers.pending.removeAll(ids);
            });
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("questions", ids);
            d.put("how", "as-assumed");
            ctx.record(PROCESSED, d);
            s = ctx.state();
            unhandled = List.of();
        }
        // 2. the griller run
        if (!unhandled.isEmpty()) {
            return Optional.of(grillerRun(ctx, s, unhandled));
        }
        // 3. the patches the griller wrote
        List<DeviationPatchService.Verdict> toAsk = work.toAsk(feature, s);
        if (!toAsk.isEmpty()) {
            DeviationPatchService.Verdict v = toAsk.get(0);
            List<Answer.Choice> choices = List.of(new Answer.Choice("accept", "Accept", false),
                    new Answer.Choice("reject", "Reject, and say why", true));
            return Optional.of(ctx.askChoice(new StepContext.ChoiceCall(Answer.ASK_PATCH,
                    "Accept the contract patch for deviation " + v.deviation() + "?", work.askDetail(v), choices,
                    "Show the developer the patch for " + v.deviation() + " (" + toAsk.size() + " to decide) and report the choice.")
                    .data("deviation", v.deviation())));
        }
        work.ensureEffective(feature, s);
        // 4. the revise runs
        return nextRevision(ctx, s);
    }

    /** The pending answers one at a time: as assumed are processed, a different one opens a revise run. */
    private Optional<Answer> nextRevision(StepContext ctx, FeatureState s) {
        String feature = ctx.feature();
        if (s.plan.pendingRevise != null) {
            return Optional.empty(); // ReviseRuns is next
        }
        QuestionService qs = engine.questions(feature);
        for (String id : new ArrayList<>(s.lateAnswers.pending)) {
            Optional<Question> q = qs.get(id);
            boolean noPlanYet = !ReviseRuns.planned(s);
            if (q.isEmpty() || !differs(q.get()) || noPlanYet) {
                ctx.update(st -> {
                    st.lateAnswers.pending.remove(id);
                    if (!st.lateAnswers.processed.contains(id)) {
                        st.lateAnswers.processed.add(id);
                    }
                });
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("questions", List.of(id));
                d.put("how", q.isPresent() && differs(q.get()) ? "no plan yet" : "as-assumed");
                ctx.record(PROCESSED, d);
                continue;
            }
            Question question = q.get();
            markRedUntil(ctx, feature, id);
            String reason = "Late answer to " + id + " (" + question.answer.by + ") differs from the assumption";
            new ReviseRuns(engine).open(feature, "late-answer", reason, id, null);
            return Optional.empty(); // ReviseRuns, item 6, runs it in this same call
        }
        return Optional.empty();
    }

    /** N-19: the effective contract changed since the branch's last commit, so the branch is red until the follow-up task. */
    private void markRedUntil(StepContext ctx, String feature, String question) {
        FeatureState s = ctx.state();
        if (s.contract == null || s.contract.redUntil != null || !work.enabled(s)) {
            return;
        }
        String name = s.contract.name;
        String eff = engine.paths().rel(engine.paths().effectiveContract(name));
        if (engine.git().exec("status", "--porcelain", "--", eff).out().isBlank()) {
            return;
        }
        ctx.update(st -> {
            FeatureState.RedUntil r = new FeatureState.RedUntil();
            r.since = engine.clock().iso();
            r.reason = "late answer " + question;
            st.contract.redUntil = r;
        });
    }

    // ---- the griller run ----

    private Answer grillerRun(StepContext ctx, FeatureState s, List<Question> questions) {
        String feature = ctx.feature();
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        DocumentLocks locks = new DocumentLocks(engine);
        String clarBlob = locks.blobOf(feature, DocumentLocks.CLARIFICATIONS);
        String patchBlob = locks.blobOf(feature, DocumentLocks.PATCHES);
        ctx.update(st -> {
            DocumentLocks.lockOf(st, DocumentLocks.CLARIFICATIONS).acceptedBlob = clarBlob;
            DocumentLocks.lockOf(st, DocumentLocks.PATCHES).acceptedBlob = patchBlob;
        });
        List<String> ids = questions.stream().map(q -> q.id).toList();
        AffectedWork affected = new AffectedWork(engine);
        List<String> qs = new ArrayList<>();
        List<String> impact = new ArrayList<>();
        for (Question q : questions) {
            qs.add(describe(q));
            impact.add(affected.text(affected.forQuestion(feature, q.id)));
        }
        List<String> failures = failuresForNextRun(s);
        Map<String, String> v = new LinkedHashMap<>();
        v.put("reason", "Late answer" + (questions.size() == 1 ? "" : "s") + " to " + String.join(", ", ids)
                + (failures.isEmpty() ? "." : ". The last run failed: " + String.join(" ", failures)));
        v.put("questions", String.join("\n", qs));
        v.put("affectedTasks", String.join("\n", impact));
        Path clar = engine.paths().clarificationsMd(feature);
        v.put("clarifications", Files.isRegularFile(clar) ? TextFiles.read(clar).strip() : "(there is no clarifications.md; "
                + "the feature is a quick change)");
        v.put("patchesFile", engine.paths().rel(engine.paths().deviationPatches(feature)));
        String brief = ctx.briefs().write("late-answer", feature, v);
        String agent = engine.config().getString("agents.late-answer", "aisdlc:griller");
        return ctx.agent(new StepContext.AgentCall(agent, "griller", brief, "Run the " + agent + " agent on the brief: "
                + "read the late answer" + (ids.size() == 1 ? "" : "s") + " to " + String.join(", ", ids) + " and update the record.")
                .reason(Briefs.oneLine(v.get("reason")))
                .unlocked(List.of(DocumentLocks.CLARIFICATIONS, DocumentLocks.PATCHES))
                .data("questions", ids));
    }

    private static String describe(Question q) {
        StringBuilder sb = new StringBuilder();
        sb.append("- ").append(q.id).append(" [status: ").append(q.status).append("; asked of ").append(q.answerer)
                .append("; stakes ").append(q.stakes).append("] ").append(Briefs.oneLine(q.question));
        sb.append("\n  Assumption used: ").append(Briefs.oneLine(q.recommended));
        sb.append("\n  New answer (").append(q.answer.by).append(", ").append(q.answer.source).append("): ")
                .append(Briefs.oneLine(q.answer.text));
        sb.append("\n  Mark: ").append(q.answer.vsAssumption == null ? "not set yet" : q.answer.vsAssumption);
        return sb.toString();
    }

    /** The failures since the last griller run of this owner: its failed checks and the patches the developer rejected. */
    private static List<String> failuresForNextRun(FeatureState s) {
        List<String> out = new ArrayList<>();
        for (int i = s.history.size() - 1; i >= 0; i--) {
            FeatureState.HistoryEntry h = s.history.get(i);
            Map<String, Object> d = h.detail == null ? Map.of() : h.detail;
            if ("step.issued".equals(h.event) && "agent".equals(d.get("kind")) && "LateAnswers".equals(d.get("owner"))) {
                break;
            }
            if (FAILED.equals(h.event) && d.get("failures") instanceof List<?> l) {
                l.forEach(x -> out.add(0, String.valueOf(x)));
            } else if (PATCH_REJECTED.equals(h.event)) {
                out.add(0, "the developer rejected the patch for " + d.get("deviation") + ": " + d.get("reason"));
            }
        }
        return out;
    }

    private static int failedRuns(FeatureState s) {
        int n = 0;
        for (int i = s.history.size() - 1; i >= 0; i--) {
            String e = s.history.get(i).event;
            if (HANDLED.equals(e) || PROCESSED.equals(e) || GAVE_UP.equals(e)) {
                break;
            }
            if (FAILED.equals(e)) {
                n++;
            }
        }
        return n;
    }

    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        List<String> ids = new ArrayList<>();
        if (step.data().get("questions") instanceof List<?> l) {
            l.forEach(x -> ids.add(String.valueOf(x)));
        }
        QuestionService qs = engine.questions(feature);
        List<String> problems = new ArrayList<>();
        for (String id : ids) {
            Optional<Question> q = qs.get(id);
            if (q.isPresent() && q.get().answer != null && q.get().answer.vsAssumption == null) {
                problems.add(id + ": the answer is not marked; run `aisdlc questions set-status " + id
                        + " <status> --differs` or `--as-assumed`");
            }
        }
        if (Files.isRegularFile(engine.paths().clarificationsMd(feature))) {
            problems.addAll(ClarificationsCheck.check(engine.root(), feature).messages());
        }
        if (work.enabled(s)) {
            problems.addAll(work.refusals(feature, s));
            problems.addAll(work.missing(feature, s));
        }
        DocumentLocks locks = new DocumentLocks(engine);
        if (problems.isEmpty()) {
            String clarBlob = locks.blobOf(feature, DocumentLocks.CLARIFICATIONS);
            String patchBlob = locks.blobOf(feature, DocumentLocks.PATCHES);
            ctx.update(st -> {
                DocumentLocks.lockOf(st, DocumentLocks.CLARIFICATIONS).acceptedBlob = clarBlob;
                DocumentLocks.lockOf(st, DocumentLocks.PATCHES).acceptedBlob = patchBlob;
                for (String id : ids) {
                    if (!st.lateAnswers.pending.contains(id)) {
                        st.lateAnswers.pending.add(id);
                    }
                }
            });
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("questions", ids);
            ctx.record(HANDLED, d);
            return null;
        }
        // the files go back to the accepted versions; the run's other effects (statuses, marks) stay
        locks.restore(feature, DocumentLocks.CLARIFICATIONS);
        locks.restore(feature, DocumentLocks.PATCHES);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("questions", ids);
        d.put("failures", problems);
        ctx.record(FAILED, d);
        if (failedRuns(ctx.state()) < ATTEMPTS) {
            return null;
        }
        ctx.record(GAVE_UP, new LinkedHashMap<>(Map.of("questions", ids)));
        return "The griller's run on the late answer" + (ids.size() == 1 ? "" : "s") + " to " + String.join(", ", ids)
                + " failed its checks " + ATTEMPTS + " times:\n  - " + String.join("\n  - ", problems)
                + "\nclarifications.md and deviation-patches.yaml were put back as they were. Mark the answers and fix the "
                + "record by hand (`aisdlc state accept-edit` keeps a hand edit), or run `aisdlc step` to try again.";
    }

    @Override
    public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
        String deviation = step.dataString("deviation");
        if (deviation == null) {
            return;
        }
        if ("accept".equals(report.choice())) {
            work.accept(ctx.feature(), ctx.state(), step.id(), deviation);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("deviation", deviation);
            d.put("step", step.id());
            ctx.record("patch.accepted", d);
        } else if ("reject".equals(report.choice())) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("deviation", deviation);
            d.put("reason", report.text() == null ? "" : Briefs.oneLine(report.text()));
            ctx.record(PATCH_REJECTED, d);
            // the answers go back to the griller, who sees the reason
            ctx.update(st -> st.lateAnswers.pending.clear());
        }
    }

    /** An abandoned griller run puts the two documents back, and an abandoned patch ask stays to be asked again. */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (adopt || !step.isAgent()) {
            return;
        }
        DocumentLocks locks = new DocumentLocks(engine);
        locks.restore(ctx.feature(), DocumentLocks.CLARIFICATIONS);
        locks.restore(ctx.feature(), DocumentLocks.PATCHES);
    }
}
