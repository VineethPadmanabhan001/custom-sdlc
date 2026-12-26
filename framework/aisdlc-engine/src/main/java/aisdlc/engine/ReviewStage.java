package aisdlc.engine;

import aisdlc.build.TestRequest;
import aisdlc.build.TestRunResult;
import aisdlc.build.TestService;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import aisdlc.plan.PlanDoc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Stage 9, review (spec section 8.6, design section 2 stage 9, DD-4, N-7, R-26): the review loop of one phase.
 *
 * <p><b>The loop.</b>
 * <ol>
 *   <li>A reviewer round starts when no round has run yet, or when a fix was committed after the last round. With fewer
 *       than {@code review.maxRounds} rounds: an {@code agent} answer for the reviewer ({@code agents.review}, brief
 *       {@code review}). Otherwise {@code stop} {@code review-rounds}, unless nothing blocking is left open.</li>
 *   <li>After the reviewer ({@link #afterAgent}): files it changed outside the feature and contract folders are saved under
 *       {@code refs/aisdlc/attempts/<feature>/P<n>-review-round-<r>/1} and restored, and the round is marked {@code treeChanged}
 *       (O-23). A blocking finding of an earlier round that is still open after a fix counts as a failed fix attempt
 *       (DD-4, N-7).</li>
 *   <li>No open blocking finding: {@code done}. Otherwise a fix attempt on the work {@code P<n>-review}
 *       ({@link AttemptLoop}, brief {@code review-fix}): the builder, then the escalation agent, counted like a task's
 *       attempts. The work spans the phase's rounds, so its failures add up.</li>
 *   <li>A green fix is committed ({@link CommitService}, trailers {@code AI-Task: P<n>-review-<r>}). Then the jar runs
 *       each open blocking finding's proving test again (not counted); a test that now passes resolves its finding
 *       ({@code by: jar}). Then the next reviewer round.</li>
 *   <li>A red fix attempt counts, is saved and restored; the next step is another fix attempt in the same round (O-5):
 *       rounds count reviewer runs.</li>
 * </ol>
 * The reviewer records its findings with {@code aisdlc review record} ({@link ReviewRecorder}) into
 * {@code reviews/p<n>.json} ({@link ReviewFindings}).
 *
 * <p><b>Turned off</b> (D-095): with {@code review.code: off}, a phase that no reviewer has read yet gets no round. The
 * stage is {@code done} at once, and the phase is recorded as skipped, with the setting as the reason, so the audit
 * report shows that nobody reviewed its code. A phase whose review has started is finished as usual.
 */
public final class ReviewStage implements StageHandler, AttemptOwner {

    /** Keys of the reviewer step's data. */
    static final String D_PHASE = "phase";
    static final String D_ROUND = "round";
    static final String D_BASE = "base";
    static final String D_HEAD = "head";

    /** Runs {@code aisdlc test <selector>} for the jar (the proving tests of findings). Tests pass a fake. */
    @FunctionalInterface
    public interface TestRunner {
        /** Runs the selector (null: all unit tests) and returns the recorded result. Never counted. */
        TestRunResult run(String feature, String selector, String work, String step);
    }

    private final Engine engine;
    private final TestRunner tests;

    public ReviewStage(Engine engine) {
        this(engine, (feature, selector, work, step) -> new TestService(engine.root(), engine.config(), ProcessRunner.system(),
                engine.clock()).run(TestRequest.of(feature).selector(selector).context(work, step)));
    }

    public ReviewStage(Engine engine, TestRunner tests) {
        this.engine = engine;
        this.tests = tests;
    }

    @Override
    public int stage() {
        return 9;
    }

    // ---- deciding ----

    @Override
    public Answer decide(StepContext ctx) {
        FeatureState s = ctx.state();
        String pid = phaseId(s);
        ReviewFindings f = ReviewFindings.read(engine.paths(), ctx.feature(), pid);
        int rounds = rounds(s, pid, f);
        int max = maxRounds(ctx);
        if (rounds == 0 && codeReviewOff(engine)) {
            if (!skippedAsOff(s, pid)) {
                ctx.update(st -> {
                    st.skipped.add(new FeatureState.Skip(stage(), pid, OFF_REASON, engine.clock().iso()));
                    st.record(engine.clock(), "review.off", detail("phase", pid, "setting", "review.code"));
                });
            }
            return ctx.done("Review of " + pid + " is skipped: the code review is turned off (review.code: off). Nobody "
                    + "reviewed this phase's code, and its audit report says so. " + ctx.nextHint());
        }
        if (rounds == 0 || fixAfterLastRound(s, pid, f)) {
            if (rounds >= max) {
                if (f.openBlocking().isEmpty()) {
                    return ctx.done("Review of " + pid + " is done: no blocking finding is open after " + rounds
                            + " round(s). " + ctx.nextHint());
                }
                return stopRounds(ctx, pid, f, rounds);
            }
            return reviewerRound(ctx, s, pid, f, rounds + 1);
        }
        if (f.openBlocking().isEmpty()) {
            return ctx.done("Review of " + pid + " is done: no blocking finding is open after " + rounds + " round(s). "
                    + ctx.nextHint());
        }
        return ctx.attempts().next(ctx, spec(pid));
    }

    private Answer stopRounds(StepContext ctx, String pid, ReviewFindings f, int rounds) {
        List<String> open = f.openBlocking().stream().map(x -> x.id).toList();
        return ctx.stop(Answer.STOP_REVIEW_ROUNDS, "The review of " + pid + " needs the developer: " + rounds
                + " rounds ran and blocking findings are still open (" + String.join(", ", open) + ").",
                rounds + " review rounds ran (review.maxRounds); open blocking findings: " + String.join(", ", open)
                        + ". The findings are in " + engine.featureRel(ctx.feature()) + "reviews/p" + ReviewFindings.phaseNumber(pid)
                        + ".md.", pid + "-review",
                List.of("fix the findings by hand, run `aisdlc precheck`, then `aisdlc commit`", "aisdlc state advance"
                        + ctx.featureFlag() + " --override \"<reason>\"  (the findings stay on record)"));
    }

    private static String phaseId(FeatureState s) {
        return "P" + Math.max(1, s.phase);
    }

    /** The reason recorded for a phase that was not reviewed because of the setting (D-095). */
    static final String OFF_REASON = "The code review is turned off for this repo (review.code: off)";

    /** True when {@code review.code} is off (D-095). */
    static boolean codeReviewOff(Engine engine) {
        return "off".equalsIgnoreCase(engine.config().getString("review.code", "on"));
    }

    private boolean skippedAsOff(FeatureState s, String pid) {
        return s.skipped.stream().anyMatch(k -> k.stage == stage() && pid.equals(k.phase) && OFF_REASON.equals(k.reason));
    }

    private static FeatureState.PhaseReview phaseReview(FeatureState s, String pid) {
        FeatureState.Phase p = s.phaseById(pid);
        return p == null ? new FeatureState.PhaseReview() : p.review;
    }

    private static int rounds(FeatureState s, String pid, ReviewFindings f) {
        return Math.max(phaseReview(s, pid).rounds, f.rounds.size());
    }

    private static int maxRounds(StepContext ctx) {
        return Math.max(1, ctx.config().getInt("review.maxRounds", 3));
    }

    /** True when a fix was committed that the last round has not seen (its head does not contain the fix commit). */
    private boolean fixAfterLastRound(FeatureState s, String pid, ReviewFindings f) {
        FeatureState.Work w = s.work.get(workId(pid));
        if (w == null || w.commit == null) {
            return false;
        }
        ReviewFindings.Round last = f.lastRound();
        if (last == null || last.head == null) {
            return true;
        }
        return engine.git().exec("merge-base", "--is-ancestor", w.commit, last.head).exitCode() != 0;
    }

    static String workId(String pid) {
        return pid + "-review";
    }

    // ---- the reviewer round ----

    private Answer reviewerRound(StepContext ctx, FeatureState s, String pid, ReviewFindings f, int round) {
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        int max = maxRounds(ctx);
        String base = diffBase(ctx, s, pid);
        String head = engine.git().headCommit();
        Map<String, String> v = new LinkedHashMap<>();
        v.put("phase", pid);
        v.put("round", String.valueOf(round));
        v.put("maxRounds", String.valueOf(max));
        v.put("diffBase", base);
        v.put("diffHead", head);
        v.put("diffStat", diffStat(ctx, base, head));
        v.put("phaseTasks", phaseTasks(ctx, s, pid));
        v.put("clarifications", clarifications(ctx, s));
        v.put("earlierFindings", f.forBrief(false, "(none: this is round 1)"));
        // slice 2, DD-28: Must and Check of the phase's skills and gap skills; "changed since the build" (T-12)
        v.putAll(new KnowledgeBriefs(engine).review(ctx.feature(), pid, round, plan(ctx.feature())));
        String brief = ctx.briefs().write("review", ctx.feature(), v);
        String agent = ctx.config().getString("agents.review", "aisdlc:reviewer");
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "reviewer", brief,
                "Run the " + agent + " agent on the brief: review of " + pid + ", round " + round + " of " + max + ".")
                .data(D_PHASE, pid).data(D_ROUND, round).data(D_BASE, base).data(D_HEAD, head);
        return ctx.agent(call);
    }

    /** The first commit of the phase's diff: the recorded base of the phase, else where the base branch and HEAD part. */
    private String diffBase(StepContext ctx, FeatureState s, String pid) {
        Git git = engine.git();
        FeatureState.Phase p = s.phaseById(pid);
        if (p != null && p.baseCommit != null && !p.baseCommit.isBlank()
                && git.exec("cat-file", "-e", p.baseCommit + "^{commit}").exitCode() == 0) {
            return p.baseCommit;
        }
        String ref = p != null && p.base != null && !p.base.isBlank() ? p.base : ctx.config().getString("branches.base", "main");
        for (String candidate : List.of(ref, "origin/" + ref)) {
            Git.Result r = git.exec("merge-base", candidate, "HEAD");
            if (r.exitCode() == 0 && !r.out().isBlank()) {
                return r.out().trim();
            }
        }
        Git.Result root = git.exec("rev-list", "--max-parents=0", "HEAD");
        return root.out().isBlank() ? git.headCommit() : root.out().trim().split("\n")[0];
    }

    private String diffStat(StepContext ctx, String base, String head) {
        try {
            String stat = ctx.trees().diffStat(base, head).stripTrailing();
            return "```text\n" + (stat.isBlank() ? "(no changes between the two commits)" : stat) + "\n```";
        } catch (AisdlcException e) {
            return "(the diff stat is not available: " + Briefs.oneLine(e.getMessage()) + ")";
        }
    }

    /** The phase's tasks with the keys the reviewer checks them against. */
    private String phaseTasks(StepContext ctx, FeatureState s, String pid) {
        Path plan = engine.paths().planMd(ctx.feature());
        if (!Files.isRegularFile(plan)) {
            return "(the feature has no plan.md)";
        }
        PlanDoc doc = PlanDoc.parse(TextFiles.read(plan));
        Optional<PlanDoc.Phase> phase = doc.phase(ReviewFindings.phaseNumber(pid));
        if (phase.isEmpty()) {
            return "(plan.md has no phase " + pid + ")";
        }
        List<String> blocks = new ArrayList<>();
        for (PlanDoc.Task t : phase.get().tasks()) {
            String state = t.isSuperseded() ? "superseded" : t.ticked() ? "done" : "not done";
            StringBuilder sb = new StringBuilder();
            sb.append(t.id()).append(": ").append(t.title()).append(" (").append(state).append(")");
            for (String key : List.of("Kind", "Files", "Requirements", "Relies on", "Operations", "Tests")) {
                if (t.hasKey(key)) {
                    sb.append("\n  ").append(key).append(": ").append(t.key(key));
                }
            }
            blocks.add(sb.toString());
        }
        return Briefs.bullets(blocks);
    }

    private PlanDoc plan(String feature) {
        Path file = engine.paths().planMd(feature);
        return Files.isRegularFile(file) ? PlanDoc.parse(TextFiles.read(file)) : null;
    }

    private String clarifications(StepContext ctx, FeatureState s) {
        Path file = engine.paths().clarificationsMd(ctx.feature());
        if (Files.isRegularFile(file)) {
            return TextFiles.read(file).strip();
        }
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return "Quick mode: this feature has no clarifications.md. The change asked for (requirement QR-01): "
                    + (s.quick == null || s.quick.description == null ? "(no description)" : Briefs.oneLine(s.quick.description));
        }
        return "(the feature has no clarifications.md)";
    }

    // ---- after the reviewer ----

    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        String pid = step.dataString(D_PHASE);
        int round = step.dataInt(D_ROUND, 0);
        if (pid == null || round < 1) {
            return "the reviewer step " + step.id() + " carries no phase or round";
        }
        String ref = ctx.attempts().saveAndRestoreOutside(ctx.feature(), aisdlc.core.Paths.attemptRef(ctx.feature(), pid
                + "-review-round-" + round, 1));
        ReviewFindings f;
        try {
            f = ReviewFindings.read(engine.paths(), ctx.feature(), pid);
        } catch (AisdlcException e) {
            return "reviews/p" + ReviewFindings.phaseNumber(pid) + ".json cannot be read: " + e.getMessage();
        }
        String now = engine.clock().iso();
        ReviewFindings.Round r = new ReviewFindings.Round();
        r.n = round;
        r.at = now;
        r.step = step.id();
        r.agent = step.answer().agent == null ? null : step.answer().agent.name;
        r.base = step.dataString(D_BASE);
        r.head = engine.git().headCommit();
        r.treeChanged = ref != null;
        f.rounds.removeIf(x -> x.n == round);
        f.rounds.add(r);
        f.write(engine.paths(), ctx.feature());

        // a blocking finding of an earlier round that a fix did not clear counts as a failed fix attempt (DD-4, N-7)
        List<String> survived = new ArrayList<>();
        if (round > 1) {
            for (ReviewFindings.Finding x : f.findings) {
                if (x.isBlocking() && x.isOpen() && x.round < round) {
                    survived.add(x.id);
                }
            }
        }
        ctx.update(st -> {
            FeatureState.Phase p = ensurePhase(st, pid);
            p.review.rounds = Math.max(p.review.rounds, round);
            p.review.lastRoundAt = now;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("phase", pid);
            d.put("round", round);
            d.put("findings", f.findings.size());
            d.put("openBlocking", f.openBlocking().size());
            d.put("treeChanged", r.treeChanged);
            if (ref != null) {
                d.put("ref", ref);
            }
            st.record(engine.clock(), "review.round", d);
            FeatureState.Work w = st.work.get(workId(pid));
            if (!survived.isEmpty() && w != null) {
                w.failed++;
                Map<String, Object> sd = new LinkedHashMap<>();
                sd.put("work", workId(pid));
                sd.put("round", round);
                sd.put("findings", survived);
                sd.put("failed", w.failed);
                st.record(engine.clock(), "review.fix-survived", sd);
            }
        });
        return null;
    }

    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (adopt || !step.isAgent() || !"reviewer".equals(step.role())) {
            return;
        }
        String pid = step.dataString(D_PHASE);
        int round = step.dataInt(D_ROUND, 0);
        if (pid == null || round < 1) {
            return;
        }
        ReviewFindings f = ReviewFindings.read(engine.paths(), ctx.feature(), pid);
        int before = f.findings.size();
        f.discardRound(round);
        if (before != f.findings.size() || Files.isRegularFile(engine.paths().reviewFindingsJson(ctx.feature(),
                ReviewFindings.phaseNumber(pid)))) {
            f.write(engine.paths(), ctx.feature());
        }
    }

    static FeatureState.Phase ensurePhase(FeatureState st, String pid) {
        FeatureState.Phase p = st.phaseById(pid);
        if (p == null) {
            p = new FeatureState.Phase();
            p.id = pid;
            st.phases.add(p);
        }
        if (p.review == null) {
            p.review = new FeatureState.PhaseReview();
        }
        return p;
    }

    // ---- the exit check ----

    /**
     * No open blocking finding, and at least one reviewer round has run on the phase (A-28): a phase nobody reviewed has no
     * findings either, so without the second rule {@code state advance} would pass it. A developer who means to skip the
     * review says so: {@code state skip 9 --reason}, or {@code --override} with a reason.
     */
    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        String pid = phaseId(s);
        List<String> out = new ArrayList<>();
        ReviewFindings f = ReviewFindings.read(engine.paths(), feature, pid);
        if (rounds(s, pid, f) == 0 && codeReviewOff(engine)) {
            return out; // D-095: turned off by the setting; the step records the phase as skipped
        }
        if (rounds(s, pid, f) == 0) {
            out.add("phase " + pid + " has not been reviewed: no reviewer round has run (run the review, or skip it with "
                    + "`aisdlc state skip 9 --reason \"<why>\"`)");
        }
        for (ReviewFindings.Finding x : f.openBlocking()) {
            out.add("phase " + pid + " has an open blocking finding: " + x.id + " " + Briefs.oneLine(x.title));
        }
        return out;
    }

    // ---- the fix attempts (AttemptOwner) ----

    @Override
    public AttemptLoop.WorkSpec workSpec(StepContext ctx, String workId) {
        String pid = workId.endsWith("-review") ? workId.substring(0, workId.length() - "-review".length()) : workId;
        return spec(pid);
    }

    private AttemptLoop.WorkSpec spec(String pid) {
        ReviewStage self = this;
        return new AttemptLoop.WorkSpec() {
            @Override
            public String id() {
                return workId(pid);
            }

            @Override
            public String kind() {
                return "review-fix";
            }

            @Override
            public String phase() {
                return pid;
            }

            @Override
            public String owner() {
                return self.key();
            }

            @Override
            public String briefTemplate() {
                return "review-fix";
            }

            @Override
            public Map<String, String> briefValues(StepContext ctx, AttemptLoop.AttemptInfo info) {
                FeatureState s = ctx.state();
                ReviewFindings f = ReviewFindings.read(engine.paths(), ctx.feature(), pid);
                Map<String, String> v = new LinkedHashMap<>();
                v.put("phase", pid);
                v.put("round", String.valueOf(rounds(s, pid, f)));
                v.put("findings", f.forBrief(true, "(none)"));
                v.putAll(new KnowledgeBriefs(engine).reviewFix(ctx.feature(), f)); // slice 2: the cited skills' Must and How
                return v;
            }

            @Override
            public String message(AttemptLoop.AttemptInfo info) {
                return "Run the " + info.agent() + " agent on the brief: fix the blocking review findings of " + pid
                        + ", attempt " + info.attempt() + (info.of() == null ? "" : " of " + info.of())
                        + (info.escalated() ? " (escalated)" : "") + ".";
            }

            @Override
            public Optional<Answer> onGreen(StepContext ctx, AttemptLoop.Outcome o) {
                return self.greenFix(ctx, pid, o);
            }

            @Override
            public Optional<Answer> onRed(StepContext ctx, AttemptLoop.Outcome o) {
                ctx.record("review.fix-failed", detail("work", workId(pid), "attempt", o.n(), "result", o.result(), "failed",
                        o.failed()));
                return Optional.empty();
            }
        };
    }

    /** A green fix attempt: commit it, then let the proving tests resolve their findings. Safe to call again. */
    private Optional<Answer> greenFix(StepContext ctx, String pid, AttemptLoop.Outcome o) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        ReviewFindings f = ReviewFindings.read(engine.paths(), feature, pid);
        int round = rounds(s, pid, f);
        FeatureState.Work w = s.work.get(workId(pid));
        String head = engine.git().headCommit();
        boolean committed = w != null && w.commit != null && w.commit.equals(head)
                && engine.git().changesOutside(List.of(engine.featureRel(feature))).isEmpty();
        String sha = head;
        if (!committed) {
            String agent = o.agent();
            String model = o.reportedModel() != null ? o.reportedModel() : o.model();
            Trailers t = Trailers.yes(agent, model, pid + "-review-" + round, CommitService.version());
            if (o.reportedModel() != null) {
                t = t.withReportedModel();
            }
            sha = new CommitService(engine).commit(new CommitService.Request(feature, pid + ": review fixes, round " + round, t,
                    o.check())).sha();
        }
        String commit = sha;
        String now = engine.clock().iso();
        ctx.update(st -> {
            FeatureState.Work x = st.work.get(workId(pid));
            x.commit = commit;
            x.finishedBy = o.agent();
            FeatureState.Phase p = ensurePhase(st, pid);
            p.review.lastFixAt = now;
            st.record(engine.clock(), "review.fix-committed", detail("work", workId(pid), "round", round, "commit", commit,
                    "attempt", o.n()));
        });
        resolveByTests(ctx, pid, round, o.stepId());
        return Optional.empty();
    }

    /** Runs each open blocking finding's proving test again; a test that passes now resolves its finding (by the jar). */
    private void resolveByTests(StepContext ctx, String pid, int round, String stepId) {
        String feature = ctx.feature();
        ReviewFindings f = ReviewFindings.read(engine.paths(), feature, pid);
        boolean changed = false;
        for (ReviewFindings.Finding x : f.openBlocking()) {
            if (x.proof == null || !ReviewFindings.PROOF_TEST.equals(x.proof.kind)) {
                continue;
            }
            TestRunResult r = null;
            String problem = null;
            ctx.update(st -> {
                FeatureState.Mechanical m = new FeatureState.Mechanical();
                m.kind = "test";
                m.startedAt = engine.clock().iso();
                m.pid = ProcessHandle.current().pid();
                st.mechanical = m;
            });
            try {
                r = tests.run(feature, x.proof.selector, workId(pid), stepId);
            } catch (AisdlcException e) {
                problem = e.getMessage();
            } finally {
                ctx.update(st -> st.mechanical = null);
            }
            Map<String, Object> d = detail("finding", x.id, "selector", x.proof.selector, "run", r == null ? null : r.id,
                    "result", r == null ? "not run" : r.result);
            if (problem != null) {
                d.put("problem", problem);
            }
            ctx.record("review.retest", d);
            if (r != null && r.green()) {
                f.setStatus(x, ReviewFindings.RESOLVED, "jar", "the proving test " + (x.proof.selector == null ? "(all tests)"
                        : x.proof.selector) + " passes now (run " + r.id + ")", round, engine.clock().iso());
                changed = true;
            }
        }
        if (changed) {
            f.write(engine.paths(), feature);
        }
    }

    /**
     * Notes that a fix was committed by other means than the loop (a person's {@code aisdlc commit} in stage 9): the next
     * {@code step} then starts a reviewer round, as after a fix of the loop.
     */
    static void noteFixCommitted(Engine engine, String feature, String pid, String sha) {
        String now = engine.clock().iso();
        engine.store().update(feature, st -> {
            FeatureState.Work w = st.work.get(workId(pid));
            if (w == null) {
                w = new FeatureState.Work();
                w.kind = "review-fix";
                w.phase = pid;
                w.status = "open";
                st.work.put(workId(pid), w);
            }
            w.commit = sha;
            FeatureState.Phase p = ensurePhase(st, pid);
            p.review.lastFixAt = now;
            st.record(engine.clock(), "review.fix-committed", detail("work", workId(pid), "commit", sha, "by", "developer"));
        });
    }

    private static Map<String, Object> detail(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }
}
