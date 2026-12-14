package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.Trailers;
import aisdlc.plan.PlanDoc;
import aisdlc.plan.PlanWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

/**
 * {@code task done} and {@code task reset} (DD-4, DD-24, O-49; spec sections 7, 8.5 and 11.1): the check, the tick and the
 * commit of a task in one step, and the other commits of the build stage.
 *
 * <p><b>Every commit here</b> first checks that the last precheck on the current tree (section 9.2) is green, or red only
 * for items the developer has accepted since ({@code acceptedSkips}). Nothing can change between that check and the
 * commit, so every code commit is a tree that passed the precheck. It then ticks the task in {@code plan.md} (through
 * {@link PlanWriter}, which changes only the box and the {@code Finished by} line) and commits the code together with
 * {@code plan.md}:
 * <ul>
 *   <li>staged: every change outside the feature folder, and {@code plan.md}. The other feature documents (questions
 *       raised during the attempt, for example) stay for the documents commit of the PR stage (section 8.7). The contract
 *       folder stays out of an agent's or a person's task commit (agents may not edit it; its uncommitted changes are the
 *       jar's documents), and goes into the generated contract-setup commit, which the jar made;</li>
 *   <li>the message is {@code <task>: <title>}, with the trailers of section 11.1: {@code AI-Assisted: yes} from the
 *       green attempt's agent and model; none for a task done by hand with no agent attempt; {@code AI-Assisted: partial}
 *       with the last attempt's agent and model when agents attempted it first; none for the generated setup.</li>
 * </ul>
 * After the commit the work is recorded ({@code status}, {@code commit}, {@code finishedBy}), the accepted blob of a
 * locked {@code plan.md} follows the tick (a tick is a change the jar accepts, so it is no hand edit, section 8.9), and a
 * {@code contract.redUntil} naming the task is cleared (N-19).
 *
 * <p>The repeatable parts are safe to call again: a task already committed is returned as it is, and a commit made by a
 * call that was cut off before the state was written is found again from {@code HEAD}.
 */
public final class TaskCommits {

    /**
     * What the build needs from the precheck beyond {@link CheckRunner}: the newest result on a tree (for {@code task done}
     * typed by a person) and a result's contract violations (report mode, N-22). {@link PrecheckCheckRunner} implements it;
     * a runner that does not is asked through the state's {@code prechecks} index, and has no violations.
     */
    public interface Prechecks {

        /** The newest precheck result recorded for this tree hash, with the accepted skips applied; empty when none. */
        Optional<CheckRunner.CheckResult> latestOnTree(String feature, String treeHash);

        /** The contract violations a result recorded (report mode lists them without failing). */
        default List<Violation> violations(String feature, String precheckId) {
            return List.of();
        }
    }

    /** One contract violation of a precheck (section 6.4's {@code contract.violations[]}). */
    public record Violation(String operation, int status, String test, String message) {

        /** One line for a brief. */
        public String line() {
            return operation + " -> " + status + (test == null || test.isBlank() ? "" : " (" + test + ")") + ": " + message;
        }
    }

    /**
     * A finished commit of the build stage.
     *
     * @param task       the task ({@code P1-T3})
     * @param work       the work ID ({@code P1-T3} or {@code P1-T3-violations})
     * @param commit     the new commit
     * @param status     the work's status: done, by-hand or partial
     * @param finishedBy who finished it: the agent, {@code developer}, {@code partial} or {@code aisdlc}
     * @param assisted   the {@code AI-Assisted} value, or null when the commit has no trailer
     * @param precheck   the precheck the commit relied on
     * @param subject    the commit's first line
     */
    public record Done(String task, String work, String commit, String status, String finishedBy, String assisted,
                       String precheck, String subject) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("task", task);
            m.put("work", work);
            m.put("commit", commit);
            m.put("status", status);
            m.put("finishedBy", finishedBy);
            m.put("aiAssisted", assisted);
            m.put("precheck", precheck);
            m.put("subject", subject);
            return m;
        }
    }

    /** {@code Finished by} of a task the developer did. */
    public static final String BY_DEVELOPER = "developer";
    /** {@code Finished by} of a task an agent started and the developer finished. */
    public static final String BY_PARTIAL = "partial";
    /** {@code finishedBy} of the generated contract-test setup: the jar made it. */
    public static final String BY_JAR = "aisdlc";

    private final StepRegistry registry;
    private final Engine engine;
    private final String version;

    /** With the jar's version in {@code AI-Framework}. */
    public TaskCommits(StepRegistry registry) {
        this(registry, jarVersion());
    }

    public TaskCommits(StepRegistry registry, String version) {
        this.registry = registry;
        this.engine = registry.engine();
        this.version = version;
    }

    /** The jar's version: the {@code aisdlc-version.properties} Maven writes into the jar, else the manifest, else {@code dev}. */
    public static String jarVersion() {
        try (InputStream in = TaskCommits.class.getResourceAsStream("/aisdlc-version.properties")) {
            if (in != null) {
                Properties p = new Properties();
                p.load(in);
                String v = p.getProperty("version");
                if (v != null && !v.isBlank() && !v.contains("${")) {
                    return v.trim();
                }
            }
        } catch (IOException e) {
            // fall through
        }
        String v = TaskCommits.class.getPackage() == null ? null : TaskCommits.class.getPackage().getImplementationVersion();
        return v == null || v.isBlank() ? "dev" : v;
    }

    // ---- the step loop's commits ----

    /**
     * {@code task done} after a green attempt (section 8.5, item 6): the check, the tick with {@code Finished by: <agent>},
     * and the commit with {@code AI-Assisted: yes} from the attempt's agent and model ({@code AI-Model-Reported} when the
     * front end reported the model). {@code check} is the attempt's precheck; when it is not for the current tree, the
     * newest result on the tree is used.
     */
    public Done agentDone(String feature, String taskId, AttemptLoop.Outcome o) {
        FeatureState s = engine.store().read(feature);
        PlanDoc.Task t = task(feature, taskId);
        FeatureState.Work w = s.work.get(taskId);
        Optional<Done> already = already(feature, s, t, w, taskId);
        if (already.isPresent()) {
            return already.get();
        }
        CheckRunner.CheckResult green = requireGreen(feature, s, o.check());
        Trailers trailers = yes(o.agent(), o.model(), o.reportedModel(), taskId);
        return commitTask(feature, t, w, taskId, green, trailers, o.agent(), "done", false);
    }

    /**
     * The commit of the generated contract-test setup (O-7): no trailer (the jar made it), message
     * {@code <task>: contract-test setup (generated)}, the contract folder included. {@code check} is the uncounted
     * precheck the stage ran after generating.
     */
    public Done setupDone(String feature, String taskId, CheckRunner.CheckResult check) {
        FeatureState s = engine.store().read(feature);
        PlanDoc.Task t = task(feature, taskId);
        FeatureState.Work w = s.work.get(taskId);
        Optional<Done> already = already(feature, s, t, w, taskId);
        if (already.isPresent()) {
            return already.get();
        }
        CheckRunner.CheckResult green = requireGreen(feature, s, check);
        return commit(feature, t, w, taskId, taskId, green, null, taskId + ": contract-test setup (generated)", true, true,
                BY_JAR, "done", null);
    }

    /**
     * The commit of a green report-mode violations attempt (N-22, O-28): {@code <task>: contract violations}, with
     * {@code AI-Task: <task>-violations}. Nothing is ticked: the task was committed before.
     */
    public Done violationsDone(String feature, String taskId, AttemptLoop.Outcome o) {
        String workId = o.workId();
        FeatureState s = engine.store().read(feature);
        FeatureState.Work w = s.work.get(workId);
        if (w != null && "done".equals(w.status) && w.commit != null) {
            return new Done(taskId, workId, w.commit, w.status, w.finishedBy, "yes", null, taskId + ": contract violations");
        }
        CheckRunner.CheckResult green = requireGreen(feature, s, o.check());
        Trailers trailers = yes(o.agent(), o.model(), o.reportedModel(), workId);
        String subject = taskId + ": contract violations";
        Git git = engine.git();
        stage(feature, false, false);
        String sha = git.commit(trailers.appendTo(subject));
        engine.store().update(feature, st -> {
            FeatureState.Work x = st.work.get(workId);
            if (x != null) {
                x.status = "done";
                x.commit = sha;
                x.finishedBy = o.agent();
            }
            st.record(engine.clock(), "work.committed", AttemptLoop.detail("work", workId, "task", taskId, "commit", sha,
                    "precheck", green.id()));
        });
        return new Done(taskId, workId, sha, "done", o.agent(), "yes", green.id(), subject);
    }

    // ---- the commands ----

    /**
     * {@code aisdlc task done <task>}: the same commit for a reported agent attempt whose tree is still in place (its check
     * is pending, for example after a precheck run by hand). Refused unless the tree changed since the task started,
     * touching a file the task lists (N-1), the last precheck on the tree is green, and every test the task names passed
     * in it (WP41, {@link TaskTests}). The attempt is recorded green. {@code --by-hand} is the human's call: not checked.
     */
    public Done done(String feature, String taskId) {
        FeatureState s = engine.store().read(feature);
        PlanDoc.Task t = task(feature, taskId);
        refuseClosed(t);
        refuseBusy(feature, s);
        requirePhaseAndBranch(feature, s, t);
        FeatureState.Work w = s.work.get(taskId);
        if (w == null || w.attempts.isEmpty() || w.pendingCheck == null) {
            throw AisdlcException.refused("no reported agent attempt on " + taskId + " is waiting for its check; to finish "
                    + "the task yourself, a human runs: aisdlc task done " + taskId + " --by-hand");
        }
        if (!"open".equals(w.status)) {
            throw AisdlcException.refused("work " + taskId + " is " + w.status + "; it takes no commit");
        }
        int n = AttemptLoop.intOf(w.pendingCheck.get(AttemptLoop.PC_ATTEMPT));
        FeatureState.Attempt a = AttemptLoop.attempt(w, n);
        if (a == null) {
            throw AisdlcException.internal("the pending attempt " + n + " of " + taskId + " is missing from the state");
        }
        List<String> changed = registry.attempts().changedFiles(feature, w.startCommit);
        if (changed.isEmpty()) {
            throw AisdlcException.refused(taskId + " has no change since the commit it started on (" + shortSha(w.startCommit)
                    + "); an attempt that changes nothing fails (N-1)");
        }
        if (changed.stream().noneMatch(p -> AttemptLoop.matchesAny(t.files(), p))) {
            throw AisdlcException.refused("no changed file matches the Files of " + taskId + " (" + String.join(", ", t.files())
                    + "); task done needs a change to a file the task lists (N-1). Changed: " + String.join(", ", changed));
        }
        CheckRunner.CheckResult green = requireGreen(feature, s, null);
        List<String> missing = t.isContractSetup() ? List.of() : TaskTests.missing(t.tests(), green.passed());
        if (!missing.isEmpty()) {
            throw AisdlcException.refused("the precheck " + green.id() + " passes, but these tests " + taskId
                    + " names did not run: " + String.join(", ", missing) + ". A task is not done until the tests it "
                    + "names have run; the next `aisdlc step` counts the attempt as red (task-tests). If the plan "
                    + "names a wrong test, a human can finish the task with: aisdlc task done " + taskId + " --by-hand");
        }
        Trailers trailers = yes(a.agent, a.model, AttemptLoop.reportedModel(a, w.pendingCheck), taskId);
        Done d = commitTask(feature, t, w, taskId, green, trailers, a.agent, "done", false);
        engine.store().update(feature, st -> {
            FeatureState.Work x = st.work.get(taskId);
            FeatureState.Attempt y = AttemptLoop.attempt(x, n);
            if (y != null) {
                y.result = "green";
                y.counted = true;
                y.precheck = green.id();
                y.summary = "green (" + green.id() + "), committed with aisdlc task done";
            }
            x.pendingCheck = null;
            st.record(engine.clock(), "attempt.green", AttemptLoop.detail("work", taskId, "attempt", n, "precheck", green.id(),
                    "by", "task done"));
        });
        return d;
    }

    /**
     * {@code aisdlc task done <task> --by-hand} (human-only, DD-24): the developer did the task. It still needs a green
     * precheck on the tree. With no agent attempt the commit has no trailer and the task is finished by {@code developer};
     * after agent attempts it carries {@code AI-Assisted: partial} with the last attempt's agent and model, and the task
     * is {@code partial} (N-17, R-14). A pending check of the task is dropped: the developer's tree replaces the attempt's.
     */
    public Done byHand(String feature, String taskId) {
        FeatureState s = engine.store().read(feature);
        PlanDoc.Task t = task(feature, taskId);
        refuseClosed(t);
        refuseBusy(feature, s);
        requirePhaseAndBranch(feature, s, t);
        FeatureState.Work w = s.work.get(taskId);
        if (w != null && !List.of("open", "stopped").contains(w.status)) {
            throw AisdlcException.refused("work " + taskId + " is " + w.status + " already");
        }
        CheckRunner.CheckResult green = requireGreen(feature, s, null);
        FeatureState.Attempt last = w == null || w.attempts.isEmpty() ? null : w.attempts.get(w.attempts.size() - 1);
        boolean partial = last != null;
        Trailers trailers = partial ? Trailers.partial(last.agent, last.model, taskId, version) : null;
        String by = partial ? BY_PARTIAL : BY_DEVELOPER;
        String status = partial ? "partial" : "by-hand";
        String subject = taskId + ": " + t.title().strip();
        return commit(feature, t, w, taskId, taskId, green, trailers, subject, true, t.isContractSetup(), by, status,
                st -> {
                    FeatureState.Work x = st.work.get(taskId);
                    if (x != null && x.pendingCheck != null) {
                        int n = AttemptLoop.intOf(x.pendingCheck.get(AttemptLoop.PC_ATTEMPT));
                        FeatureState.Attempt y = AttemptLoop.attempt(x, n);
                        if (y != null && y.result == null) {
                            y.result = "abandoned";
                            y.counted = false;
                            y.summary = "not checked: the developer finished the task by hand";
                        }
                        x.pendingCheck = null;
                    }
                });
    }

    /**
     * {@code aisdlc task reset <task>} (O-49): drops the attempt in flight, as a retry does. The tree is saved under the
     * attempt's ref and restored to the commit the work started from; the pending check is cleared; no count changes.
     */
    public String reset(String feature, String workId) {
        return registry.attempts().reset(feature, workId);
    }

    // ---- the parts ----

    private Done commitTask(String feature, PlanDoc.Task t, FeatureState.Work w, String taskId, CheckRunner.CheckResult green,
                            Trailers trailers, String agent, String status, boolean includeContract) {
        return commit(feature, t, w, taskId, taskId, green, trailers, taskId + ": " + t.title().strip(), true,
                includeContract, agent, status, null);
    }

    /**
     * Ticks (when {@code tick}), stages, commits and records. {@code by} goes into {@code Finished by} (not for the jar's
     * own setup commit) and {@code work.finishedBy}.
     */
    private Done commit(String feature, PlanDoc.Task t, FeatureState.Work w, String taskId, String workId,
                        CheckRunner.CheckResult green, Trailers trailers, String subject, boolean tick, boolean includeContract,
                        String by, String status, java.util.function.Consumer<FeatureState> more) {
        Path plan = engine.paths().planMd(feature);
        byte[] untickedPlan = null;
        if (tick) {
            untickedPlan = readBytes(plan);
            PlanWriter writer = new PlanWriter(plan);
            writer.tick(taskId, true);
            if (!BY_JAR.equals(by)) {
                writer.finishedBy(taskId, by);
            }
        }
        String message = trailers == null ? subject : trailers.appendTo(subject);
        String before = engine.git().headCommit();
        String sha;
        try {
            stage(feature, tick, includeContract);
            sha = engine.git().commit(message);
        } catch (RuntimeException e) {
            if (untickedPlan != null) {
                undoTick(feature, plan, untickedPlan); // the commit failed: the tick goes too, so the next step tries again (A7)
            }
            throw e;
        }
        String blob = tick ? blob(plan) : null;
        String precheckId = green == null ? null : green.id();
        engine.store().update(feature, st -> {
            FeatureState.Work x = st.work.get(workId);
            if (x == null) {
                x = new FeatureState.Work();
                x.kind = t.isContractSetup() ? "contract-setup" : "task";
                x.phase = "P" + t.phase();
                x.startCommit = before;
                st.work.put(workId, x);
            }
            x.status = status;
            x.commit = sha;
            x.finishedBy = by;
            if (blob != null && (st.documents.plan.acceptedBlob != null || st.documents.plan.lockedAt != null)) {
                st.documents.plan.acceptedBlob = blob;
            }
            if (st.contract != null && st.contract.redUntil != null && taskId.equals(st.contract.redUntil.task)) {
                st.record(engine.clock(), "contract.red-until.cleared", AttemptLoop.detail("task", taskId, "since",
                        st.contract.redUntil.since, "reason", st.contract.redUntil.reason));
                st.contract.redUntil = null;
            }
            if (more != null) {
                more.accept(st);
            }
            st.record(engine.clock(), "task.done", AttemptLoop.detail("task", taskId, "work", workId, "commit", sha,
                    "status", status, "finishedBy", by, "precheck", precheckId,
                    "aiAssisted", trailers == null ? null : assisted(trailers)));
        });
        return new Done(taskId, workId, sha, status, by, trailers == null ? null : assisted(trailers), precheckId, subject);
    }

    /**
     * Stages what a task commit holds: every change outside the feature folder (and outside the contract folder unless
     * {@code includeContract}), plus {@code plan.md} when {@code withPlan}. Anything already staged in the folders left
     * out is unstaged first, so it waits for the documents commit.
     */
    private void stage(String feature, boolean withPlan, boolean includeContract) {
        Git git = engine.git();
        String featureDir = Paths.DOCS_REL + "/" + feature;
        List<String> leftOut = new ArrayList<>(List.of(featureDir));
        if (!includeContract) {
            leftOut.add(Paths.CONTRACT_REL);
        }
        for (String dir : leftOut) {
            Git.Result staged = git.exec("diff", "--cached", "--name-only", "-z", "--", dir);
            if (staged.exitCode() == 0) {
                for (String p : staged.out().split("\0")) {
                    if (!p.isBlank()) {
                        git.run("restore", "--staged", "--", p);
                    }
                }
            }
        }
        List<String> add = new ArrayList<>(List.of("add", "-A", "--", "."));
        for (String dir : leftOut) {
            add.add(":(exclude)" + dir);
        }
        git.run(add.toArray(new String[0]));
        if (withPlan) {
            git.run("add", "--", featureDir + "/plan.md");
        }
    }

    /** The commit made already, or found again at HEAD after a call that was cut off; empty when there is none. */
    private Optional<Done> already(String feature, FeatureState s, PlanDoc.Task t, FeatureState.Work w, String taskId) {
        if (w != null && w.commit != null && List.of("done", "by-hand", "partial").contains(w.status)) {
            return Optional.of(new Done(taskId, taskId, w.commit, w.status, w.finishedBy, null, null, null));
        }
        if (!t.ticked() || w == null) {
            return Optional.empty();
        }
        Git git = engine.git();
        String head = git.headCommit();
        Git.Result subject = git.exec("log", "-1", "--format=%s", "HEAD");
        if (head == null || head.equals(w.startCommit) || subject.exitCode() != 0
                || !subject.out().strip().startsWith(taskId + ": ")) {
            return Optional.empty();
        }
        String message = git.exec("log", "-1", "--format=%B", "HEAD").out();
        Map<String, List<String>> tr = Trailers.parse(message);
        String agent = tr.containsKey(Trailers.AGENT) ? tr.get(Trailers.AGENT).get(0) : BY_JAR;
        engine.store().update(feature, st -> {
            FeatureState.Work x = st.work.get(taskId);
            x.status = "done";
            x.commit = head;
            x.finishedBy = agent;
            st.record(engine.clock(), "task.done", AttemptLoop.detail("task", taskId, "work", taskId, "commit", head,
                    "status", "done", "finishedBy", agent, "found", "HEAD"));
        });
        return Optional.of(new Done(taskId, taskId, head, "done", agent, null, null, subject.out().strip()));
    }

    /**
     * The precheck the commit relies on: {@code known} when it ran on the current tree, else the newest result on the tree.
     * Refused (exit 3) unless it is green, or red only for skipped, missing or test-configuration items all accepted since.
     */
    CheckRunner.CheckResult requireGreen(String feature, FeatureState s, CheckRunner.CheckResult known) {
        String hash = new aisdlc.core.TreeState(engine.root()).hash(feature);
        CheckRunner.CheckResult c = known != null && hash.equals(known.treeHash()) ? known : latestOnTree(feature, s, hash);
        if (c == null) {
            throw AisdlcException.refused("no precheck has run on the current tree; run `aisdlc precheck` first. A commit of "
                    + "code needs a green precheck on the tree it commits (DD-4)");
        }
        if (!acceptable(c, s)) {
            throw AisdlcException.refused("the last precheck on the current tree (" + c.id() + ") is " + c.result()
                    + (c.failureKind() == null ? "" : " (" + c.failureKind() + ")") + ": " + Briefs.oneLine(c.summary())
                    + ". A commit of code needs a green precheck on the tree it commits (DD-4)");
        }
        return c;
    }

    /** Green, or red only for unaccepted items that are all in {@code acceptedSkips} now. */
    static boolean acceptable(CheckRunner.CheckResult c, FeatureState s) {
        if (c.isGreen()) {
            return true;
        }
        if (!c.isRed() || !c.onlyUnaccepted() || c.unaccepted().isEmpty()) {
            return false;
        }
        Set<String> ok = new HashSet<>();
        for (FeatureState.AcceptedSkip a : s.acceptedSkips) {
            ok.add(a.test);
        }
        return c.unaccepted().stream().allMatch(u -> ok.contains(u.id()));
    }

    /** The newest result on the tree: from the runner when it can tell, else through the state's index. */
    CheckRunner.CheckResult latestOnTree(String feature, FeatureState s, String hash) {
        CheckRunner runner = registry.checkRunner();
        if (runner instanceof Prechecks p) {
            return p.latestOnTree(feature, hash).orElse(null);
        }
        for (int i = s.prechecks.size() - 1; i >= 0; i--) {
            FeatureState.PrecheckEntry e = s.prechecks.get(i);
            if (hash.equals(e.treeHash)) {
                return runner.find(feature, e.id).orElse(null);
            }
        }
        return null;
    }

    /** {@code AI-Assisted: yes} for an agent's green attempt; {@code AI-Model-Reported} when the front end reported the model. */
    private Trailers yes(String agent, String model, String reportedModel, String task) {
        boolean reported = reportedModel != null && !reportedModel.isBlank();
        Trailers t = Trailers.yes(agent, reported ? reportedModel : model, task, version);
        return reported ? t.withReportedModel() : t;
    }

    private static String assisted(Trailers t) {
        Map<String, List<String>> m = Trailers.parse("x\n\n" + t.block());
        List<String> v = m.get(Trailers.ASSISTED);
        return v == null || v.isEmpty() ? null : v.get(0);
    }

    private PlanDoc.Task task(String feature, String taskId) {
        Path plan = engine.paths().planMd(feature);
        if (!Files.isRegularFile(plan)) {
            throw AisdlcException.usage("feature " + feature + " has no plan.md (" + engine.paths().rel(plan) + ")");
        }
        return PlanDoc.read(plan).task(taskId)
                .orElseThrow(() -> AisdlcException.usage("plan.md of " + feature + " has no task " + taskId));
    }

    private static void refuseClosed(PlanDoc.Task t) {
        if (t.isSuperseded()) {
            throw AisdlcException.refused(t.id() + " is superseded by " + String.join(", ", t.supersededBy()));
        }
        if (t.ticked()) {
            throw AisdlcException.refused(t.id() + " is ticked already");
        }
    }

    /** No step may be open (an agent may be at work) and no precheck running. */
    private void refuseBusy(String feature, FeatureState s) {
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("a step is open (" + s.openStep.kind + " " + s.openStep.id + "); report it with "
                    + "`aisdlc step --after`, or a human ends it with `aisdlc step --abandon`");
        }
        if (s.mechanical != null && MechanicalStep.alive(s.mechanical.pid)) {
            throw AisdlcException.refused("a " + (s.mechanical.kind == null ? "precheck" : s.mechanical.kind)
                    + " has been running since " + s.mechanical.startedAt + "; wait for it to end");
        }
    }

    /** The task is of the current phase, in stages 8 to 10, and the branch is that phase's (the plan branch in quick mode). */
    private void requirePhaseAndBranch(String feature, FeatureState s, PlanDoc.Task t) {
        if (s.stage < Stages.PHASE_FIRST || s.stage > Stages.PHASE_LAST) {
            throw AisdlcException.refused("tasks are done in the build stage of their phase; feature " + feature + " is at stage "
                    + s.stage + " (" + Stages.name(s.stage) + ")");
        }
        int phase = Math.max(1, s.phase);
        if (t.phase() != phase) {
            throw AisdlcException.refused(t.id() + " belongs to phase P" + t.phase() + "; the current phase is P" + phase);
        }
        String expected = StepContext.expectedBranch(engine, s);
        String current = engine.git().currentBranch();
        if (expected != null && !expected.equals(current)) {
            throw AisdlcException.refused("you are on branch " + current + ", but " + t.id() + " is built on " + expected
                    + (engine.git().branchExists(expected) ? "; switch first: git switch " + expected
                    : "; it does not exist yet: run `aisdlc step` to create it"));
        }
    }

    private static byte[] readBytes(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (java.io.IOException e) {
            throw AisdlcException.internal("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /** Puts plan.md back as it was before the tick, and takes it out of the index. */
    private void undoTick(String feature, Path plan, byte[] text) {
        try {
            Files.write(plan, text);
        } catch (java.io.IOException e) {
            throw AisdlcException.internal("the commit failed, and plan.md cannot be put back: " + e.getMessage(), e);
        }
        engine.git().exec("reset", "-q", "--", Paths.DOCS_REL + "/" + feature + "/plan.md");
    }

    private String blob(Path file) {
        Git.Result r = engine.git().exec("hash-object", "-w", "--", engine.paths().rel(file));
        return r.exitCode() == 0 ? r.out().trim() : null;
    }

    private static String shortSha(String sha) {
        return sha == null ? "none" : sha.substring(0, Math.min(10, sha.length()));
    }
}
