package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import aisdlc.plan.PlanDoc;
import aisdlc.plan.PlanInputs;
import aisdlc.plan.PlanWriter;
import aisdlc.plan.ReviseCheck;
import aisdlc.plan.RevisionEntry;
import aisdlc.questions.Question;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Section 8.3 item 6, and section 8.9's revise runs (DD-20). A revise run is open while {@code plan.pendingRevise} is
 * set. Three things set it: {@code plan revise} (the developer's comments on the plan), {@code plan revise --split
 * <task>}, and the jar after a late answer that differs from the assumption ({@link LateAnswers}).
 *
 * <p>The step answers {@code agent} planner (brief {@code plan-revise}) with {@code unlocked: ["plan.md"]}. When the
 * planner is done, {@link ReviseCheck} compares the file with the accepted version taken just before the run:
 * <ul>
 *   <li>passes: the jar appends the revision log entry, takes the new text as the accepted version, brings the state's
 *       {@code phases} up to date, and commits {@code plan.md} on the branch the agent worked on (the top of the stack
 *       in stages 8 to 10) with {@code AI-Agent: aisdlc:planner} and {@code AI-Task: REV-nnn};</li>
 *   <li>fails: a second run gets the failures; after that the jar puts the accepted file back, keeps the rejected text
 *       under {@code .aisdlc/local/rejected/}, and answers {@code stop} {@code invalid-result}. The revision stays
 *       pending with its attempts reset, so the next {@code step} tries again.</li>
 * </ul>
 */
public final class ReviseRuns implements StepInterceptor {

    /** How many planner runs a revision gets. */
    static final int ATTEMPTS = 2;

    private static final Pattern REV_NUMBER = Pattern.compile("^REV-(\\d+)$");

    private final Engine engine;

    public ReviseRuns(Engine engine) {
        this.engine = engine;
    }

    // ---- asking for a revise run ----

    /**
     * {@code plan revise} (human-only): the comments in {@code reviews/plan.md} are the reason. The comments' hash is
     * recorded, so stage 6 does not run the planner again for the same comments.
     *
     * @return the new revision's ID
     */
    public String requestComments(String feature, String reason) {
        requestable(feature);
        Path comments = engine.paths().planReviewComments(feature);
        if (!Files.isRegularFile(comments) || TextFiles.read(comments).isBlank()) {
            throw AisdlcException.usage("there are no review comments: write them to " + engine.paths().rel(comments)
                    + " first (free Markdown), then run `aisdlc plan revise` again");
        }
        String hash = Ids.sha256(comments);
        String why = reason == null || reason.isBlank() ? "Review comments on the plan" : reason.strip();
        String id = open(feature, "comments", why, null, null);
        engine.store().update(feature, st -> st.plan.commentsSha256 = hash);
        return id;
    }

    /**
     * {@code plan revise --split <task>} (human-only): the task was too big to finish. The reason names its failed attempts.
     *
     * @return the new revision's ID
     */
    public String requestSplit(String feature, String task, String reason) {
        requestable(feature);
        PlanDoc plan = PlanDoc.read(engine.paths().planMd(feature));
        PlanDoc.Task t = plan.task(task).orElseThrow(() -> AisdlcException.usage("plan.md has no task " + task));
        if (t.ticked()) {
            throw AisdlcException.usage("task " + task + " is done (ticked); only an open task can be split");
        }
        if (t.isSuperseded()) {
            throw AisdlcException.usage("task " + task + " is split already (Superseded by " + String.join(", ", t.supersededBy()) + ")");
        }
        FeatureState s = engine.store().read(feature);
        FeatureState.Work w = s.work.get(task);
        int failed = w == null ? 0 : w.failed;
        String why = reason == null || reason.isBlank() ? "Split " + task + ": too big to finish (" + failed
                + " failed attempt" + (failed == 1 ? "" : "s") + ")" : reason.strip();
        return open(feature, "split", why, null, task);
    }

    /** The checks every request shares; a refusal is exit 3, a usage problem exit 2. */
    private void requestable(String feature) {
        FeatureState s = engine.store().read(feature);
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            throw AisdlcException.refused("feature " + feature + " is in mode understand; it has no plan");
        }
        if (Engine.isComplete(s)) {
            throw AisdlcException.refused("feature " + feature + " is complete");
        }
        if (s.stage < 6) {
            throw AisdlcException.refused("the plan comes at stage 6; feature " + feature + " is at stage " + s.stage);
        }
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("a step is open (" + s.openStep.kind + " " + s.openStep.id
                    + "); report it with `aisdlc step --after`, or a human ends it with `aisdlc step --abandon`");
        }
        if (s.plan.pendingRevise != null) {
            throw AisdlcException.refused("revision " + s.plan.pendingRevise.id + " is waiting for its run already; "
                    + "`aisdlc step` starts it");
        }
        if (!planned(s) || !Files.isRegularFile(engine.paths().planMd(feature))) {
            throw AisdlcException.refused("the planner has not written the plan yet. `aisdlc step` runs the planner");
        }
    }

    /** True once the planner has run (the template alone is not a plan), or the feature is past stage 6. */
    static boolean planned(FeatureState s) {
        return s.plan.attempts > 0 || s.stage > 6;
    }

    /**
     * Opens a revision: sets {@code plan.pendingRevise} with the next {@code REV-} ID. For the jar's own use as well
     * ({@link LateAnswers}).
     *
     * @return the new revision's ID
     */
    String open(String feature, String kind, String reason, String question, String task) {
        String[] id = new String[1];
        engine.store().update(feature, st -> {
            FeatureState.PendingRevise p = new FeatureState.PendingRevise();
            p.id = nextRevisionId(st);
            p.kind = kind;
            p.reason = reason;
            p.question = question;
            p.task = task;
            p.attempts = 0;
            st.plan.pendingRevise = p;
            id[0] = p.id;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("revision", p.id);
            d.put("kind", kind);
            d.put("reason", reason);
            if (question != null) {
                d.put("question", question);
            }
            if (task != null) {
                d.put("task", task);
            }
            st.record(engine.clock(), "plan.revise.requested", d);
        });
        return id[0];
    }

    /** {@code REV-<n+1>}: one more than the highest ID in the log, the state's revisions and the pending run. */
    static String nextRevisionId(FeatureState s) {
        int max = 0;
        for (FeatureState.Revision r : s.plan.revisions) {
            max = Math.max(max, number(r.id));
        }
        if (s.plan.pendingRevise != null) {
            max = Math.max(max, number(s.plan.pendingRevise.id));
        }
        return String.format("REV-%03d", max + 1);
    }

    private static int number(String id) {
        if (id == null) {
            return 0;
        }
        Matcher m = REV_NUMBER.matcher(id);
        return m.matches() ? Integer.parseInt(m.group(1)) : 0;
    }

    // ---- the step ----

    @Override
    public Optional<Answer> before(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        FeatureState.PendingRevise p = s.plan.pendingRevise;
        if (p == null || FeatureState.MODE_UNDERSTAND.equals(s.mode) || Engine.isComplete(s)) {
            return Optional.empty();
        }
        Path planFile = engine.paths().planMd(feature);
        if (!Files.isRegularFile(planFile)) {
            return Optional.of(ctx.stop(Answer.STOP_CHECK_FAILED, "plan.md is missing, so revision " + p.id + " cannot run.",
                    "plan.md is missing", null, List.of("put plan.md back, then run `aisdlc step`")));
        }
        String top = s.stage == Stages.FINISH || s.stage == Stages.RETRO ? topPhaseBranch(s) : null; // the code is there
        Optional<Answer> pre = ctx.checkBeforeAgent(top);
        if (pre.isPresent()) {
            return pre;
        }
        DocumentLocks locks = new DocumentLocks(engine);
        if (p.attempts == 0) {
            // the baseline of this revision: the plan as it is now (the jar's ticks included)
            String blob = locks.blobOf(feature, DocumentLocks.PLAN);
            s = ctx.update(st -> DocumentLocks.lockOf(st, DocumentLocks.PLAN).acceptedBlob = blob);
            p = s.plan.pendingRevise;
        }
        List<String> failures = List.of();
        if (p.attempts > 0) {
            ReviseCheck.Result r = ReviseCheck.check(locks.acceptedText(s, DocumentLocks.PLAN), TextFiles.read(planFile),
                    options(s, p), PlanInputs.gather(engine.root(), feature));
            failures = r.messages();
        }
        PlanDoc plan = PlanDoc.read(planFile);
        Map<String, String> v = new LinkedHashMap<>();
        v.put("revision", p.id);
        v.put("reason", Briefs.oneLine(p.reason));
        v.put("reasonDetail", reasonDetail(feature, s, p, plan));
        v.put("currentPhase", s.stage >= Stages.PHASE_FIRST && s.phase > 0 ? "P" + s.phase : "none yet (the build has not started)");
        v.put("allowedPhases", allowedText(s));
        v.put("lockedTasks", lockedTasks(plan));
        v.put("failures", Briefs.bullets(failures));
        v.put("planFile", engine.paths().rel(planFile));
        String brief = ctx.briefs().write("plan-revise", feature, v);
        String agent = engine.config().getString("agents.plan", "aisdlc:planner");
        String id = p.id;
        int attempt = p.attempts + 1;
        return Optional.of(ctx.agent(new StepContext.AgentCall(agent, "planner", brief, "Run the " + agent + " agent on the brief: "
                + "revise plan.md (" + id + ", run " + attempt + " of " + ATTEMPTS + ").")
                .work(id).reason(Briefs.oneLine(p.reason)).unlocked(List.of(DocumentLocks.PLAN)).data("revision", id)
                .branch(top)
                .onIssue((st, a) -> {
                    if (st.plan.pendingRevise != null) {
                        st.plan.pendingRevise.attempts++;
                    }
                })));
    }

    /**
     * In stage 11 the revision runs on the top of the stack, the last phase's branch (A15): a phase it adds branches from
     * there, so the new phase's branch holds the revised plan. Null when that branch is not recorded (the stage's own
     * branch then).
     */
    private static String topPhaseBranch(FeatureState s) {
        String top = null;
        for (FeatureState.Phase p : s.phases) {
            if (p.branch != null) {
                top = p.branch;
            }
        }
        return top;
    }

    /** Where new tasks may go (O-22): any phase before the build; the current phase in stage 8; the next phase after. */
    private static Set<Integer> allowedPhases(FeatureState s) {
        if (s.stage < Stages.PHASE_FIRST) {
            return null;
        }
        return ReviseCheck.allowedPhases(Math.max(1, s.phase), s.stage == Stages.PHASE_FIRST);
    }

    private static String allowedText(FeatureState s) {
        if (s.stage < Stages.PHASE_FIRST) {
            return "any phase (the build has not started); a new phase takes the next number";
        }
        int cur = Math.max(1, s.phase);
        if (s.stage == Stages.PHASE_FIRST) {
            return "P" + cur + " (the current phase), and no other";
        }
        return "P" + (cur + 1) + " (the next phase; it may be a new phase), and no other";
    }

    private static ReviseCheck.Options options(FeatureState s, FeatureState.PendingRevise p) {
        return new ReviseCheck.Options(p.id, allowedPhases(s), "split".equals(p.kind) ? p.task : null, true,
                "late-answer".equals(p.kind), true);
    }

    private String reasonDetail(String feature, FeatureState s, FeatureState.PendingRevise p, PlanDoc plan) {
        StringBuilder sb = new StringBuilder();
        switch (p.kind) {
            case "comments" -> {
                Path c = engine.paths().planReviewComments(feature);
                sb.append("The developer's review comments, from ").append(engine.paths().rel(c)).append(":\n\n")
                        .append(Files.isRegularFile(c) ? TextFiles.read(c).strip() : "(the file is gone)");
            }
            case "split" -> {
                PlanDoc.Task t = p.task == null ? null : plan.task(p.task).orElse(null);
                FeatureState.Work w = p.task == null ? null : s.work.get(p.task);
                sb.append("Task ").append(p.task).append(t == null ? "" : ": " + t.title()).append(" is too big to finish. ");
                if (w != null) {
                    sb.append("It has ").append(w.failed).append(" failed attempt(s).");
                    for (FeatureState.Attempt a : w.attempts) {
                        if (a.summary != null && !a.summary.isBlank()) {
                            sb.append("\n- Attempt ").append(a.n).append(" (").append(a.result).append("): ").append(a.summary);
                        }
                    }
                }
                sb.append("\nSplit it into smaller tasks that can each be finished: add them with new IDs in the same phase, "
                        + "and mark ").append(p.task).append(" with `Superseded by: <the new IDs>`.");
            }
            case "late-answer" -> {
                Question q = p.question == null ? null : engine.questions(feature).get(p.question).orElse(null);
                if (q != null) {
                    sb.append(q.id).append(": ").append(Briefs.oneLine(q.question)).append("\nAssumed: ")
                            .append(Briefs.oneLine(q.recommended));
                    if (q.answer != null) {
                        sb.append("\nAnswer (").append(q.answer.by).append(", ").append(q.answer.source).append("), which differs: ")
                                .append(Briefs.oneLine(q.answer.text));
                    }
                }
                sb.append("\nAdd at least one task, naming ").append(p.id).append(", that makes the code match the answer. "
                        + "Relate it to the clarification that records the answer.");
                if (s.contract != null && s.contract.redUntil != null && s.contract.redUntil.task == null) {
                    sb.append("\nThe effective contract changed with this answer, so the branch is red until the first task "
                            + "you add is done: put that task first.");
                }
            }
            default -> sb.append(p.reason);
        }
        return sb.toString();
    }

    private static String lockedTasks(PlanDoc plan) {
        List<String> lines = new ArrayList<>();
        for (PlanDoc.Task t : plan.tasks()) {
            if (t.isClosed()) {
                lines.add(t.id() + ": " + t.title() + (t.ticked() ? " (done)" : " (superseded)"));
            }
        }
        return Briefs.bullets(lines);
    }

    // ---- after the run ----

    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        FeatureState.PendingRevise p = s.plan.pendingRevise;
        if (p == null) {
            return null;
        }
        DocumentLocks locks = new DocumentLocks(engine);
        Path planFile = engine.paths().planMd(feature);
        if (!Files.isRegularFile(planFile)) {
            locks.restore(feature, DocumentLocks.PLAN);
            return "plan.md is missing after the revise run for " + p.id + "; the accepted version was put back";
        }
        String revised = TextFiles.read(planFile);
        ReviseCheck.Result r = ReviseCheck.check(locks.acceptedText(s, DocumentLocks.PLAN), revised, options(s, p),
                PlanInputs.gather(engine.root(), feature));
        if (r.ok()) {
            accept(ctx, s, p, r);
            return null;
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("revision", p.id);
        d.put("attempt", p.attempts);
        d.put("failures", r.messages());
        ctx.record("plan.revise.failed", d);
        if (p.attempts < ATTEMPTS) {
            return null;
        }
        Path rejected = engine.paths().rejectedPlan(feature, p.id);
        TextFiles.write(rejected, revised);
        locks.restore(feature, DocumentLocks.PLAN);
        ctx.update(st -> {
            if (st.plan.pendingRevise != null) {
                st.plan.pendingRevise.attempts = 0;
            }
        });
        return "The planner's revision " + p.id + " failed its checks twice:\n  - " + String.join("\n  - ", r.messages())
                + "\nThe accepted plan.md was put back, and the rejected text is kept in " + engine.paths().rel(rejected)
                + ". The revision is still pending: `aisdlc step` tries it again, or a human changes the reason first.";
    }

    private void accept(StepContext ctx, FeatureState before, FeatureState.PendingRevise p, ReviseCheck.Result r) {
        String feature = ctx.feature();
        DocumentLocks locks = new DocumentLocks(engine);
        Path planFile = engine.paths().planMd(feature);
        FeatureState.Revision rev = new FeatureState.Revision();
        rev.id = p.id;
        rev.kind = p.kind;
        rev.reason = p.reason;
        rev.by = "late-answer".equals(p.kind) ? "jar" : "developer";
        rev.question = p.question;
        rev.task = p.task;
        rev.at = engine.clock().iso();
        rev.added = new ArrayList<>(r.added());
        rev.changed = new ArrayList<>(r.changed());
        rev.superseded = new ArrayList<>(r.superseded());
        new PlanWriter(planFile).appendRevision(RevisionEntry.from(rev, null));
        String blob = locks.blobOf(feature, DocumentLocks.PLAN);
        String firstAdded = r.added().isEmpty() ? null : r.added().get(0);
        engine.store().update(feature, st -> {
            st.plan.revisions.add(rev);
            st.plan.pendingRevise = null;
            DocumentLocks.lockOf(st, DocumentLocks.PLAN).acceptedBlob = blob;
            if (p.question != null) {
                st.lateAnswers.pending.remove(p.question);
                if (!st.lateAnswers.processed.contains(p.question)) {
                    st.lateAnswers.processed.add(p.question);
                }
            }
            if (st.contract != null && st.contract.redUntil != null && st.contract.redUntil.task == null && firstAdded != null) {
                st.contract.redUntil.task = firstAdded;
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("revision", p.id);
            d.put("kind", p.kind);
            d.put("added", rev.added);
            d.put("changed", rev.changed);
            d.put("superseded", rev.superseded);
            if (!r.removed().isEmpty()) {
                d.put("removed", new ArrayList<>(r.removed()));
            }
            if (!r.warnings().isEmpty()) {
                // what check plan still reports (failures the plan had before the run): kept, not thrown away (A11)
                d.put("planCheck", r.warnings().stream().map(w -> "[" + w.code() + "] " + w.message()).toList());
            }
            st.record(engine.clock(), "plan.revised", d);
        });
        syncPhases(engine, feature);
        markSuperseded(engine, feature, r.superseded());
        commit(feature, rev, ctx.state());
        buildAddedPhase(feature, before, rev);
    }

    /**
     * A15: a revision in stage 11 (finish) or 12 (the retro, slice 2) that added tasks to a phase after the current one:
     * the feature goes back to stage 8 of that phase, so the new phase is built, reviewed and gets its PR. From stage 10
     * the phase rules of {@code state advance} reach the new phase already.
     */
    private void buildAddedPhase(String feature, FeatureState before, FeatureState.Revision rev) {
        if ((before.stage != Stages.FINISH && before.stage != Stages.RETRO) || rev.added.isEmpty()) {
            return;
        }
        int newPhase = 0;
        for (String id : rev.added) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^P(\\d+)-").matcher(id);
            if (m.find()) {
                newPhase = Math.max(newPhase, Integer.parseInt(m.group(1)));
            }
        }
        int from = Math.max(1, before.phase);
        if (newPhase <= from) {
            return;
        }
        int phase = from + 1;
        engine.store().update(feature, st -> {
            if (st.stage != before.stage) {
                return;
            }
            st.stage = Stages.PHASE_FIRST;
            st.phase = phase;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("phase", "P" + phase);
            d.put("revision", rev.id);
            d.put("from", before.stage);
            st.record(engine.clock(), "phase.added", d);
        });
    }

    /**
     * Commits what the revision left: the contract folder first, when a late answer changed it (N-19; no AI trailer, the
     * jar made it, and no precheck), then {@code plan.md} with the planner's trailers.
     */
    private void commit(String feature, FeatureState.Revision rev, FeatureState s) {
        String contractRel = aisdlc.core.Paths.CONTRACT_REL;
        if ("late-answer".equals(rev.kind) && !engine.git().exec("status", "--porcelain", "--", contractRel).out().isBlank()) {
            String suffix = s.contract != null && s.contract.redUntil != null && s.contract.redUntil.task != null
                    ? " (red until " + s.contract.redUntil.task + ")" : "";
            engine.git().run("add", "--", contractRel);
            engine.git().commitOnly(feature + ": contract deviations" + suffix, contractRel);
        }
        String planRel = engine.paths().rel(engine.paths().planMd(feature));
        String agent = engine.config().getString("agents.plan", "aisdlc:planner");
        String message = Trailers.yes(agent, null, rev.id, DocumentLocks.version()).appendTo(feature + ": plan revision " + rev.id);
        engine.git().run("add", "--", planRel);
        engine.git().commitOnly(message, planRel);
    }

    /** Taking back what the owner recorded: the plan goes back to the baseline and the run does not count (N-20). */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (adopt) {
            return;
        }
        String feature = ctx.feature();
        new DocumentLocks(engine).restore(feature, DocumentLocks.PLAN);
        ctx.update(st -> {
            if (st.plan.pendingRevise != null && st.plan.pendingRevise.attempts > 0) {
                st.plan.pendingRevise.attempts--;
            }
        });
    }

    // ---- the plan's phases and tasks in the state ----

    /**
     * Brings the state's {@code phases} in line with the plan: one entry per phase of {@code plan.md} (ID and title). The
     * branch, base and base commit stay empty until the phase branch is made ({@code Branches.createPhaseBranch}).
     * {@code state advance} counts the phases from this list.
     */
    static void syncPhases(Engine engine, String feature) {
        Path file = engine.paths().planMd(feature);
        if (!Files.isRegularFile(file)) {
            return;
        }
        PlanDoc plan = PlanDoc.read(file);
        if (plan.phases().isEmpty()) {
            return;
        }
        engine.store().update(feature, st -> {
            for (PlanDoc.Phase ph : plan.phases()) {
                FeatureState.Phase p = st.phaseById(ph.id());
                if (p == null) {
                    p = new FeatureState.Phase();
                    p.id = ph.id();
                    st.phases.add(p);
                }
                if (ph.title() != null && !ph.title().isBlank()) {
                    p.title = ph.title();
                }
            }
            st.phases.sort(Comparator.comparingInt(x -> {
                try {
                    return Integer.parseInt(x.id.substring(1));
                } catch (RuntimeException e) {
                    return Integer.MAX_VALUE;
                }
            }));
        });
    }

    /** A task that a split replaced is {@code superseded} in the state, when the build had started on it. */
    static void markSuperseded(Engine engine, String feature, List<String> tasks) {
        if (tasks.isEmpty()) {
            return;
        }
        engine.store().update(feature, st -> {
            for (String id : tasks) {
                FeatureState.Work w = st.work.get(id);
                if (w != null) {
                    w.status = "superseded";
                    w.pendingCheck = null;
                }
            }
        });
    }

    /**
     * The accepted plan with the ticks and {@code Finished by} lines the jar wrote since (a task with a {@code done},
     * {@code by-hand} or {@code partial} record), so a comparison with a hand edit sees only the hand edit.
     */
    static String withJarMarks(String base, String revised, FeatureState s) {
        if (base == null) {
            return revised;
        }
        PlanDoc was = PlanDoc.parse(base);
        PlanDoc now = PlanDoc.parse(revised);
        String text = base;
        for (PlanDoc.Task t : now.tasks()) {
            FeatureState.Work w = s.work.get(t.id());
            boolean jar = w != null && List.of("done", "by-hand", "partial").contains(w.status);
            PlanDoc.Task old = was.task(t.id()).orElse(null);
            if (!jar || old == null) {
                continue;
            }
            if (t.ticked() && !old.ticked()) {
                text = PlanWriter.tick(text, t.id(), true);
            }
            if (!t.finishedBy().isEmpty() && !t.finishedBy().equals(old.finishedBy())) {
                text = PlanWriter.finishedBy(text, t.id(), t.finishedBy());
            }
        }
        return text;
    }
}
