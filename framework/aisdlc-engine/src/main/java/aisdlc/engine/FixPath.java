package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Ids;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import aisdlc.report.AuditReport;
import aisdlc.vcs.PushFailedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The phase-fix path (spec section 8.8; design DD-10 "fixing a phase after human review", N-2, N-23, O-20): section
 * 8.3, item 4. Review comments on a phase's PR arrive in ADO; the developer brings them into
 * {@code reviews/<short>-pr.md} and runs {@code aisdlc fix --phase p1} ({@link #start}).
 *
 * <p>While {@code fix} is set, every {@code step} goes here first (after a running precheck, a pending check and a
 * hand-edited lock):
 * <ol>
 *   <li><b>The branch.</b> Not on the phase's branch: switch to it when the tree is clean outside the feature and
 *       contract folders; otherwise {@code human} {@code commit-or-stash} (N-10).</li>
 *   <li><b>The attempts</b> on work {@code P<n>-fix-<k>} through the {@link AttemptLoop} (brief {@code phase-fix}, with the
 *       comments): the builder, then the escalation agent, counted like a task's; after four failures {@code stop}
 *       {@code attempts-exhausted}, and the developer finishes by hand with {@code aisdlc commit}.</li>
 *   <li><b>Green:</b> the fix is committed ({@code P<n>: fixes from PR review}, {@code AI-Task: P<n>-fix-<k>}) with the
 *       phase's audit report {@code reports/p<n>.md} refreshed in the same commit (N-23), and with the comments file.</li>
 *   <li><b>Then</b> the branch is pushed, {@code fix} is cleared and the answer is {@code human} {@code restack}: run
 *       {@code aisdlc restack} so the phases above pick up the fix, then switch back to {@code returnTo.branch}. On a
 *       complete feature the guards that {@code fix} put back are removed again when no feature is open (O-20).</li>
 * </ol>
 * These commits are rework after the PR opened (N-3): the measures count them from the PR's {@code headCommit}.
 */
public final class FixPath implements StepInterceptor, AttemptOwner {

    /** The brief of a phase-fix attempt (section 8.12). */
    public static final String TEMPLATE = "phase-fix";

    private static final Pattern PHASE = Pattern.compile("^[pP](\\d+)$");
    private static final Pattern FIX_WORK = Pattern.compile("^(P\\d+)-fix-(\\d+)$");

    private final Engine engine;

    public FixPath(Engine engine) {
        this.engine = engine;
    }

    // ---- aisdlc fix --phase <pN> [--comments <file>] ----

    /** What {@link #start} recorded. */
    public record Started(String feature, String phase, String work, String branch, String comments, String returnTo,
                          boolean guardsInstalled) {
    }

    /**
     * {@code aisdlc fix --phase <pN> [--comments <file>]}: records the fix (with {@code returnTo}: the branch and stage
     * now), copies the comments to {@code reviews/<short>-pr.md} when {@code --comments} names another file, and on a
     * complete feature installs the repo's guards again (O-20). The next {@code step} runs it.
     */
    public Started start(String feature, String phaseArg, Path comments) {
        ConflictPath.refuseMidRebase(engine, "fix");
        FeatureState s = engine.store().read(feature);
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            throw AisdlcException.refused("feature " + feature + " is in mode understand: it has no phase to fix");
        }
        Matcher m = PHASE.matcher(phaseArg == null ? "" : phaseArg.strip());
        if (!m.matches() || Integer.parseInt(m.group(1)) < 1) {
            throw AisdlcException.usage("--phase takes a phase such as p1, not '" + phaseArg + "'");
        }
        String pid = "P" + Integer.parseInt(m.group(1));
        if (s.fix != null) {
            throw AisdlcException.refused("a fix of " + s.fix.phase + " is open already (" + s.fix.phase + "-fix-" + s.fix.n
                    + "); finish it with `aisdlc step` first");
        }
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("a step is open (" + s.openStep.kind + " " + s.openStep.id + "); report it with "
                    + "`aisdlc step --after`, or a human ends it with `aisdlc step --abandon`");
        }
        if (s.mechanical != null && MechanicalStep.alive(s.mechanical.pid)) {
            throw AisdlcException.refused("a " + (s.mechanical.kind == null ? "precheck" : s.mechanical.kind)
                    + " has been running since " + s.mechanical.startedAt + "; wait for it to end");
        }
        String branch = branchOf(s, pid);
        if (branch == null || !engine.git().branchExists(branch)) {
            throw AisdlcException.refused("phase " + pid + " has no branch" + (branch == null ? "" : " (" + branch + ")")
                    + "; a fix works on a phase whose PR was opened");
        }
        FeatureState.Pr pr = PrSteps.prOf(s, branch);
        if (pr == null) {
            throw AisdlcException.refused("phase " + pid + " has no PR yet (" + branch + "); review comments before the PR "
                    + "are stage 9's. Prepare its PR first: aisdlc pr open --kind phase --phase " + pid.toLowerCase(Locale.ROOT));
        }
        Path target = engine.paths().prComments(feature, Paths.shortName(branch));
        if (comments != null) {
            Path from = comments.isAbsolute() ? comments : engine.root().resolve(comments);
            if (!Files.isRegularFile(from)) {
                throw AisdlcException.usage("no such comments file: " + comments);
            }
            if (!samePath(from, target)) {
                TextFiles.write(target, TextFiles.read(from));
            }
        } else if (!Files.isRegularFile(target)) {
            throw AisdlcException.usage("put the PR comments into " + engine.paths().rel(target) + " first, or pass "
                    + "--comments <file>");
        }
        if (TextFiles.read(target).isBlank()) {
            throw AisdlcException.usage(engine.paths().rel(target) + " is empty: it should hold the PR comments to fix");
        }
        int n = nextNumber(s, pid);
        String work = pid + "-fix-" + n;
        String sha = Ids.sha256(target);
        String now = engine.clock().iso();
        String current = engine.git().currentBranch();
        int stage = s.stage;
        boolean complete = Engine.isComplete(s);
        engine.store().update(feature, st -> {
            FeatureState.Fix f = new FeatureState.Fix();
            f.phase = pid;
            f.n = n;
            f.commentsSha256 = sha;
            f.startedAt = now;
            f.returnTo = new FeatureState.ReturnTo();
            f.returnTo.branch = current;
            f.returnTo.stage = stage;
            st.fix = f;
            st.record(engine.clock(), "fix.started", AttemptLoop.detail("phase", pid, "work", work, "branch", branch,
                    "comments", engine.paths().rel(target), "returnTo", current, "stage", stage, "complete", complete));
        });
        if (complete) {
            new Guards(engine).install();
        }
        return new Started(feature, pid, work, branch, engine.paths().rel(target), current, complete);
    }

    private static boolean samePath(Path a, Path b) {
        try {
            return Files.exists(b) && Files.isSameFile(a, b);
        } catch (java.io.IOException e) {
            return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
        }
    }

    /** The next fix number of a phase: one more than its fixes so far. */
    private static int nextNumber(FeatureState s, String pid) {
        int max = 0;
        for (String id : s.work.keySet()) {
            Matcher m = FIX_WORK.matcher(id);
            if (m.matches() && m.group(1).equals(pid)) {
                max = Math.max(max, Integer.parseInt(m.group(2)));
            }
        }
        return max + 1;
    }

    /** The branch of a phase: its recorded branch; in quick mode the plan branch, which holds the code (DD-24). */
    String branchOf(FeatureState s, String pid) {
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return s.branches.get("plan");
        }
        FeatureState.Phase p = s.phaseById(pid);
        if (p != null && p.branch != null && !p.branch.isBlank()) {
            return p.branch;
        }
        return Paths.phaseBranch(engine.config().getString("branches.prefix", "aisdlc"), s.feature,
                Integer.parseInt(pid.substring(1)));
    }

    // ---- the interceptor ----

    @Override
    public Optional<Answer> before(StepContext ctx) {
        FeatureState s = ctx.state();
        FeatureState.Fix f = s.fix;
        if (f == null) {
            return Optional.empty();
        }
        String work = workId(f);
        String branch = branchOf(s, f.phase);
        FeatureState.Work w = s.work.get(work);
        if (w != null && w.commit != null && !"open".equals(w.status) && !"stopped".equals(w.status)) {
            return Optional.of(finish(ctx, f, branch, w));
        }
        Git git = engine.git();
        String current = git.currentBranch();
        if (!branch.equals(current)) {
            List<String> outside = git.changesOutside(List.of(ctx.featureRel(), Paths.CONTRACT_REL + "/"));
            if (!outside.isEmpty()) {
                String shown = String.join(", ", outside.subList(0, Math.min(5, outside.size())))
                        + (outside.size() > 5 ? " and " + (outside.size() - 5) + " more" : "");
                return Optional.of(ctx.human("commit-or-stash",
                        "git stash push --include-untracked   (or: git add -A && git commit -m \"<message>\")",
                        "The fix of " + f.phase + " works on " + branch + ", but the tree has changes outside "
                                + ctx.featureRel() + " (" + shown + "). Commit or stash them; then the jar switches."));
            }
            Git.Result r = git.exec("checkout", "-q", branch);
            if (r.exitCode() != 0) {
                return Optional.of(ctx.human("commit-or-stash", "git stash push --include-untracked",
                        "The jar could not switch to " + branch + " for the fix of " + f.phase + ": "
                                + Briefs.oneLine(r.err()) + ". Commit or stash the changes it names, then type the skill again."));
            }
            ctx.record("fix.switched", AttemptLoop.detail("work", work, "from", current, "to", branch));
        }
        return Optional.of(ctx.attempts().next(ctx, spec(f, branch)));
    }

    /** Pushes the committed fix, clears {@code fix} and hands over the restack. */
    private Answer finish(StepContext ctx, FeatureState.Fix f, String branch, FeatureState.Work w) {
        String feature = ctx.feature();
        String work = workId(f);
        try {
            new PrSteps(engine).stub(feature).push(branch);
        } catch (PushFailedException e) {
            return ctx.stop(Answer.STOP_INFRASTRUCTURE, "The fix of " + f.phase + " is committed, but " + branch
                    + " could not be pushed.", Briefs.oneLine(e.getMessage()) + ". Fix the cause, then run `aisdlc step` "
                    + "again: it pushes again.", work, List.of("aisdlc step"));
        }
        String returnTo = f.returnTo == null || f.returnTo.branch == null ? branch : f.returnTo.branch;
        boolean complete = Engine.isComplete(ctx.state());
        List<String> above = phasesAbove(ctx.state(), f.phase);
        ctx.update(st -> {
            st.fix = null;
            Map<String, Object> d = AttemptLoop.detail("work", work, "commit", w.commit, "branch", branch, "returnTo", returnTo);
            st.record(engine.clock(), "fix.done", d);
        });
        String restack = above.isEmpty() ? "No phase is stacked above " + f.phase + ", so `aisdlc restack` has nothing to "
                + "move; run it anyway to check"
                : "Run `aisdlc restack` so the phases above (" + String.join(", ", above) + ") pick up the fix";
        String back = returnTo.equals(branch) ? "" : ", then `git switch " + returnTo + "`";
        Answer a = ctx.human("restack", "aisdlc restack" + ctx.featureFlag(), "The fix of " + f.phase + " (" + work + ") is "
                + "committed as " + shortSha(w.commit) + " with its refreshed audit report, and " + branch + " is pushed: "
                + "the PR shows it. " + restack + back + ".");
        if (complete) {
            new Guards(engine).removeIfNoOpenFeature();
        }
        return a;
    }

    private List<String> phasesAbove(FeatureState s, String pid) {
        List<String> out = new ArrayList<>();
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return out;
        }
        int n = Integer.parseInt(pid.substring(1));
        for (FeatureState.Phase p : s.phases) {
            if (p.branch != null && p.id != null && Integer.parseInt(p.id.substring(1)) > n
                    && engine.git().branchExists(p.branch)) {
                out.add(p.id);
            }
        }
        return out;
    }

    static String workId(FeatureState.Fix f) {
        return f.phase + "-fix-" + f.n;
    }

    // ---- the attempts (AttemptOwner) ----

    @Override
    public AttemptLoop.WorkSpec workSpec(StepContext ctx, String workId) {
        FeatureState s = ctx.state();
        FeatureState.Fix f = s.fix;
        if (f != null && workId(f).equals(workId)) {
            return spec(f, branchOf(s, f.phase));
        }
        Matcher m = FIX_WORK.matcher(workId);
        if (!m.matches()) {
            throw AisdlcException.internal("work " + workId + " is not a phase fix");
        }
        FeatureState.Fix gone = new FeatureState.Fix();
        gone.phase = m.group(1);
        gone.n = Integer.parseInt(m.group(2));
        return spec(gone, branchOf(s, gone.phase));
    }

    private AttemptLoop.WorkSpec spec(FeatureState.Fix f, String branch) {
        FixPath self = this;
        String work = workId(f);
        return new AttemptLoop.WorkSpec() {
            @Override
            public String id() {
                return work;
            }

            @Override
            public String kind() {
                return "phase-fix";
            }

            @Override
            public String phase() {
                return f.phase;
            }

            @Override
            public String owner() {
                return self.key();
            }

            @Override
            public String briefTemplate() {
                return TEMPLATE;
            }

            @Override
            public String branch() {
                return branch;
            }

            @Override
            public Map<String, String> briefValues(StepContext ctx, AttemptLoop.AttemptInfo info) {
                Map<String, String> v = new LinkedHashMap<>();
                v.put("phase", f.phase);
                v.put("branch", branch);
                Path comments = engine.paths().prComments(ctx.feature(), Paths.shortName(branch));
                v.put("comments", Files.isRegularFile(comments) ? TextFiles.read(comments).strip()
                        : "(the comments file " + engine.paths().rel(comments) + " is missing)");
                return v;
            }

            @Override
            public String message(AttemptLoop.AttemptInfo info) {
                return "Run the " + info.agent() + " agent on the brief: fix the PR comments of " + f.phase + ", attempt "
                        + info.attempt() + (info.of() == null ? "" : " of " + info.of())
                        + (info.escalated() ? " (escalated)" : "") + ".";
            }

            @Override
            public List<String> exhaustedOptions() {
                return List.of("finish the fix by hand on " + branch + ", run `aisdlc precheck`, then `aisdlc commit`");
            }

            @Override
            public Optional<Answer> onGreen(StepContext ctx, AttemptLoop.Outcome o) {
                self.commitFix(ctx, f, branch, o);
                return Optional.empty();
            }

            @Override
            public Optional<Answer> onRed(StepContext ctx, AttemptLoop.Outcome o) {
                ctx.record("fix.attempt-failed", AttemptLoop.detail("work", work, "attempt", o.n(), "result", o.result(),
                        "failed", o.failed()));
                return Optional.empty();
            }
        };
    }

    /** A green attempt: the fix and the refreshed audit report in one commit. Safe to call again. */
    private void commitFix(StepContext ctx, FeatureState.Fix f, String branch, AttemptLoop.Outcome o) {
        String feature = ctx.feature();
        String work = workId(f);
        FeatureState.Work w = ctx.state().work.get(work);
        if (w != null && w.commit != null) {
            return;
        }
        Git git = engine.git();
        String head = git.headCommit();
        String sha = null;
        if (head != null && w != null && !head.equals(w.startCommit)) {
            java.util.Map<String, List<String>> tr = Trailers.parse(git.exec("log", "-1", "--format=%B", "HEAD").out());
            if (tr.containsKey(Trailers.TASK) && tr.get(Trailers.TASK).contains(work)) {
                sha = head; // committed by a call that was cut off before the state was written
            }
        }
        if (sha == null) {
            List<String> also = refreshReport(feature, branch);
            String model = o.reportedModel() != null ? o.reportedModel() : o.model();
            Trailers t = Trailers.yes(o.agent(), model, work, TaskCommits.jarVersion());
            if (o.reportedModel() != null) {
                t = t.withReportedModel();
            }
            sha = new CommitService(engine).commit(new CommitService.Request(feature, f.phase + ": fixes from PR review", t,
                    o.check(), also)).sha();
        }
        String commit = sha;
        ctx.update(st -> {
            FeatureState.Work x = st.work.get(work);
            x.status = "done";
            x.commit = commit;
            x.finishedBy = o.agent();
            st.record(engine.clock(), "fix.committed", AttemptLoop.detail("work", work, "commit", commit, "attempt", o.n(),
                    "precheck", o.precheck()));
        });
    }

    /** Renders the phase's audit report again; the files to commit with the fix: the report and the comments. */
    private List<String> refreshReport(String feature, String branch) {
        List<String> out = new ArrayList<>();
        Path report = new AuditReport(new PrSteps(engine).reportEnv()).write(feature, branch);
        out.add(engine.paths().rel(report));
        Path comments = engine.paths().prComments(feature, Paths.shortName(branch));
        if (Files.isRegularFile(comments)) {
            out.add(engine.paths().rel(comments));
        }
        return out;
    }

    // ---- aisdlc commit while a fix is open ----

    /**
     * A person's {@code aisdlc commit} while a fix is open (the fix finished by hand): it must run on the phase's branch,
     * and the phase's audit report is refreshed into the same commit. Returns the files to stage with the code.
     */
    static List<String> beforePersonsCommit(Engine engine, String feature, FeatureState s) {
        FixPath fp = new FixPath(engine);
        String branch = fp.branchOf(s, s.fix.phase);
        String current = engine.git().currentBranch();
        if (!branch.equals(current)) {
            throw AisdlcException.refused("the fix of " + s.fix.phase + " is committed on " + branch + ", but you are on "
                    + current + "; switch first: git switch " + branch);
        }
        return fp.refreshReport(feature, branch);
    }

    /** Records a fix committed by a person: the next {@code step} pushes it and hands over the restack. */
    static void noteFixCommitted(Engine engine, String feature, String work, String sha, boolean agentsTried) {
        engine.store().update(feature, st -> {
            FeatureState.Work w = st.work.get(work);
            if (w == null) {
                w = new FeatureState.Work();
                w.kind = "phase-fix";
                w.phase = work.substring(0, work.indexOf('-'));
                st.work.put(work, w);
            }
            w.status = agentsTried ? "partial" : "by-hand";
            w.commit = sha;
            w.finishedBy = agentsTried ? TaskCommits.BY_PARTIAL : TaskCommits.BY_DEVELOPER;
            w.pendingCheck = null;
            st.record(engine.clock(), "fix.committed", AttemptLoop.detail("work", work, "commit", sha, "by", "developer"));
        });
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(10, sha.length()));
    }
}
