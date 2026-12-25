package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.TreeState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The attempt rules of section 8.5 (DD-4, N-1, N-6, N-7, R-19), for every kind of work that counts attempts: tasks
 * (WP19), review fixes (WP20), phase fixes and report-mode violations (WP21, WP19).
 *
 * <p><b>How an owner uses it.</b> The owner ({@link AttemptOwner}: {@code BuildStage}, {@code ReviewStage},
 * {@code FixPath}) picks the work and calls {@link #next} with its {@link WorkSpec}. The loop answers {@code agent}
 * (the builder, or the escalation agent after {@code build.attemptsPerAgent} counted failures) or {@code stop}
 * {@code attempts-exhausted}. The loop owns the agent step it issues: the report goes to the loop, which sets the
 * work's {@code pendingCheck}; the next {@code decide} (in the same {@code step --after} call) reaches interceptor 2,
 * {@link PendingChecks}, which calls {@link #resume}. Resume runs the checks one by one, keeping its place in
 * {@code pendingCheck.at}, so a call cut off by the CLI picks up where it stopped:
 * <ol>
 *   <li>{@code check}: an unchanged tree (its hash equals {@code startCommit}'s tree) is a counted failure, and nothing
 *       is saved (N-1). When the spec lists {@link WorkSpec#files()} and no changed file matches them: an {@code ask}
 *       of type {@code files}. Accept: on; reject: {@code outside-files}, counted, saved and restored.</li>
 *   <li>{@code precheck}: the {@link CheckRunner}, with {@code mechanical} set around it. Infrastructure: {@code stop}
 *       {@code infrastructure}, not counted; {@code pendingCheck} stays, so the next {@code step} runs the check again.
 *       Pending ({@code precheck.inStep: false}): {@code human} {@code run-precheck}. Red only because of unaccepted
 *       skipped or missing tests or test-config changes: an {@code ask} of type {@code tests}; accept (with a reason)
 *       records {@code acceptedSkips} and counts as green; reject counts as red. Other red: counted, saved under
 *       {@code refs/aisdlc/attempts/<feature>/<work>/<n>} and the tree restored to {@code startCommit}.</li>
 *   <li>{@code green}: first the task-tests check (WP41): every test the work names ({@link WorkSpec#tests()}, a task's
 *       {@code Tests}) must have passed in the precheck ({@link TaskTests}); one that did not makes the attempt red,
 *       kind {@code task-tests}, counted, saved and restored, and the next brief names the tests. Then
 *       {@link WorkSpec#onGreen} ({@code task done}: tick, {@code Finished by}, commit with trailers; or
 *       {@code commit}). It stays pending until that callback returns, so a failed commit is tried again.</li>
 * </ol>
 * After a failure {@link WorkSpec#onRed} is called and resume returns empty, so the owner's {@code decide} runs and
 * calls {@link #next} for the next attempt; its brief carries the failed attempt's summary.
 *
 * <p>{@code step --abandon} saves the tree under {@code refs/aisdlc/attempts/<feature>/<work>/<n>-abandoned}, restores it, and
 * counts nothing (N-20); {@code --abandon --adopt} sets the pending check as a report would. An expired lease counts as
 * abandoned.
 */
public final class AttemptLoop implements StepOwner {

    /** The owner key of the steps this loop issues. */
    public static final String KEY = "attempts";

    /** Keys of the open step's data. */
    static final String D_WORK = "work";
    static final String D_ATTEMPT = "attempt";
    static final String D_WORK_OWNER = "workOwner";
    static final String D_TYPE = "type";
    static final String D_START_TREE = "startTree";

    /** Keys of {@code work.<id>.pendingCheck}. */
    public static final String PC_OWNER = "owner";
    public static final String PC_ATTEMPT = "attempt";
    public static final String PC_STEP = "step";
    public static final String PC_AT = "at";
    /** Kept for states written before {@code Attempt.reportedModel} existed; the attempt holds it now. */
    public static final String PC_REPORTED_MODEL = "reportedModel";
    public static final String PC_FILES = "files";
    public static final String PC_PRECHECK = "precheck";
    public static final String PC_UNACCEPTED = "unaccepted";
    public static final String PC_SINCE = "since";
    /** The tree hash when the attempt was issued: HEAD plus the contract folder's uncommitted changes, if any. */
    public static final String PC_START_TREE = "startTree";
    /** The tests the task names that did not pass in its green precheck (a red attempt of kind {@code task-tests}). */
    public static final String PC_TASK_TESTS = "taskTestsMissing";

    /** Values of {@code pendingCheck.at}: where the checks of an attempt stand. */
    public static final String AT_CHECK = "check";
    public static final String AT_FILES_ASK = "files-ask";
    public static final String AT_PRECHECK = "precheck";
    public static final String AT_TESTS_ASK = "tests-ask";
    public static final String AT_GREEN = "green";
    public static final String AT_RED = "red";
    public static final String AT_OUTSIDE = "outside-files";

    /** Lines of the failed attempt's diff a brief carries. */
    public static final int DIFF_LINES = 200;

    /** How the summary of a red attempt of kind {@code task-tests} starts (the audit report shows the summary). */
    public static final String TASK_TESTS_PREFIX = "red (" + TaskTests.KIND + "): ";

    /**
     * One work item, as its owner describes it. The loop asks for it again on every call (see
     * {@link AttemptOwner#workSpec}), so it holds no state of its own beyond what it reads.
     */
    public interface WorkSpec {

        /** The work ID: {@code P1-T2}, {@code P1-review}, {@code P1-fix-1}, {@code P1-T2-violations}. */
        String id();

        /** {@code task}, {@code review-fix}, {@code phase-fix} or {@code violations} ({@code FeatureState.WORK_KINDS}). */
        String kind();

        /** The phase ID, {@code P1}. */
        String phase();

        /** The key of the {@link AttemptOwner} that gives this spec ({@link StepOwner#key()}). */
        String owner();

        /** The brief template under {@code briefs/}, without {@code .md}: {@code build-task}, {@code review-fix}, ... */
        String briefTemplate();

        /**
         * The owner's placeholders for the brief (section 8.12). The loop adds the common ones ({@code instructions},
         * {@code feature}, {@code featureDir}) and {@code attempt}, {@code maxAttempts} and {@code previousAttempt};
         * a value given here wins.
         */
        Map<String, String> briefValues(StepContext ctx, AttemptInfo info);

        /** The role the agent gets ({@code guard.json}, O-37). */
        default String role() {
            return "builder";
        }

        /** The task's {@code Files} globs; empty means no outside-files check (fixes). */
        default List<String> files() {
            return List.of();
        }

        /**
         * The tests the work names (a task's {@code Tests}, WP41). After a green precheck each must have passed in it
         * ({@link TaskTests}); otherwise the attempt is red, kind {@value TaskTests#KIND}. Empty: no check (fixes,
         * report-mode violations, {@code Tests: none}).
         */
        default List<String> tests() {
            return List.of();
        }

        /** False for work that is never counted (report-mode violations, N-22): failures add nothing to {@code failed}. */
        default boolean counted() {
            return true;
        }

        /** The branch the agent must work on; null: the stage's expected branch. */
        default String branch() {
            return null;
        }

        /** The progress shown with the agent answer, or null. */
        default Answer.Progress progress(StepContext ctx) {
            return null;
        }

        /** One line for the developer with the agent answer. */
        default String message(AttemptInfo info) {
            return "Run the " + info.agent() + " agent on the brief: " + id() + ", attempt " + info.attempt()
                    + (info.of() == null ? "" : " of " + info.of()) + (info.escalated() ? " (escalated)" : "") + ".";
        }

        /** The commands offered with {@code stop} {@code attempts-exhausted} (O-50: no more attempts can be granted). */
        default List<String> exhaustedOptions() {
            if ("task".equals(kind())) {
                return List.of("aisdlc plan revise --split " + id(), "aisdlc task done " + id() + " --by-hand");
            }
            return List.of("finish the fix by hand, then: aisdlc commit");
        }

        /** What the developer can do once the attempts are spent, the end of the {@code attempts-exhausted} reason. */
        default String exhaustedHint() {
            return "split it or finish it by hand";
        }

        /** The commands offered with {@code stop} {@code infrastructure}. */
        default List<String> infrastructureOptions() {
            if ("task".equals(kind())) {
                return List.of("aisdlc task reset " + id());
            }
            return List.of();
        }

        /**
         * The attempt is green (or its unaccepted items were accepted). Do the work's commit: {@code task done} or
         * {@code commit}, with trailers from {@link Outcome#agent()}, {@link Outcome#model()} and
         * {@link Outcome#reportedModel()}, and set the work's status. Empty: the owner's {@code decide} runs next. An
         * exception leaves the check pending at {@code green}, so the next {@code step} calls this again: make it safe
         * to repeat.
         */
        Optional<Answer> onGreen(StepContext ctx, Outcome outcome);

        /** A failed attempt was recorded (and saved and restored). Empty: the owner's {@code decide} runs next. */
        default Optional<Answer> onRed(StepContext ctx, Outcome outcome) {
            return Optional.empty();
        }
    }

    /**
     * What the brief and message of a new attempt know.
     *
     * @param workId          the work
     * @param n               the attempt's number in {@code work.attempts} (refs use it)
     * @param attempt         the counted attempt this is (failed + 1)
     * @param of              the counted attempts allowed, or null for uncounted work
     * @param agent           the agent that runs it
     * @param model           its model
     * @param escalated       true when it is the escalation agent
     * @param previousAttempt the previous failed attempt's summary (diff stat, diff, precheck failure), or a line
     *                        saying there is none
     */
    public record AttemptInfo(String workId, int n, int attempt, Integer of, String agent, String model, boolean escalated,
                              String previousAttempt) {
    }

    /**
     * The end of one attempt.
     *
     * @param workId        the work
     * @param n             the attempt's number
     * @param result        {@code green}, {@code red}, {@code unchanged} or {@code outside-files}
     * @param counted       whether it counted
     * @param failed        the work's counted failures after it
     * @param agent         the agent that made it
     * @param model         the configured model
     * @param reportedModel the model the UI reported, or null
     * @param stepId        the agent step
     * @param startCommit   the commit it started from
     * @param precheck      the precheck ID, or null
     * @param check         the precheck result, or null
     * @param ref           the ref the failed attempt was saved under, or null
     */
    public record Outcome(String workId, int n, String result, boolean counted, int failed, String agent, String model,
                          String reportedModel, String stepId, String startCommit, String precheck,
                          CheckRunner.CheckResult check, String ref) {

        public boolean green() {
            return "green".equals(result);
        }
    }

    private final Engine engine;
    private final StepRegistry registry;

    AttemptLoop(Engine engine, StepRegistry registry) {
        this.engine = engine;
        this.registry = registry;
    }

    @Override
    public String key() {
        return KEY;
    }

    /** {@code build.attemptsPerAgent}: counted failures on each agent before the next (default 2). */
    public int perAgent() {
        return Math.max(1, engine.config().getInt("build.attemptsPerAgent", 2));
    }

    /** The counted attempts a work may have: twice {@link #perAgent()} (DD-4). */
    public int maxAttempts() {
        return 2 * perAgent();
    }

    /** True when the step was issued by this loop. */
    public static boolean isAttemptStep(OpenStepView step) {
        return step != null && KEY.equals(step.owner());
    }

    // ---- issuing ----

    /**
     * The next attempt on a work item: {@code agent}, or {@code stop} {@code attempts-exhausted}, or the {@code human}
     * answer of the N-10 checks. Creates the work entry on the first call. Each attempt starts from HEAD (the tree is
     * clean then), which is recorded as the work's {@code startCommit}.
     */
    public Answer next(StepContext ctx, WorkSpec spec) {
        FeatureState s = ctx.state();
        FeatureState.Work w = s.work.get(spec.id());
        if (w != null && w.pendingCheck != null) {
            Optional<Answer> pending = resume(ctx);
            if (pending.isPresent()) {
                return pending.get();
            }
            s = ctx.state();
            w = s.work.get(spec.id());
        }
        int max = maxAttempts();
        if (w != null && "stopped".equals(w.status)) {
            return exhausted(ctx, spec, w.failed);
        }
        if (w != null && !"open".equals(w.status)) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "Work " + spec.id() + " is " + w.status + ".", "work " + spec.id()
                    + " is " + w.status + "; it takes no more attempts", spec.id(), List.of());
        }
        int failed = w == null ? 0 : w.failed;
        if (spec.counted() && failed >= max) {
            ctx.update(st -> {
                FeatureState.Work x = st.work.get(spec.id());
                x.status = "stopped";
                st.record(engine.clock(), "work.stopped", detail("work", spec.id(), "failed", x.failed));
            });
            return exhausted(ctx, spec, failed);
        }
        Optional<Answer> pre = ctx.checkBeforeAgent(spec.branch());
        if (pre.isPresent()) {
            return pre.get();
        }
        boolean escalated = spec.counted() && failed >= perAgent();
        String agent = escalated ? ctx.config().getString("agents.build-escalation", "aisdlc:builder-opus")
                : ctx.config().getString("agents.build", "aisdlc:builder");
        String model = ctx.briefs().model(agent);
        String head = engine.git().headCommit();
        String startTree = ctx.trees().hash(ctx.feature());
        int n = (w == null ? 0 : w.attempts.size()) + 1;
        int attemptNo = spec.counted() ? failed + 1 : n;
        Integer of = spec.counted() ? max : null;
        String previous = previousAttempt(ctx.feature(), w);
        AttemptInfo info = new AttemptInfo(spec.id(), n, attemptNo, of, agent, model, escalated, previous);
        Map<String, String> values = new LinkedHashMap<>();
        values.put("attempt", String.valueOf(attemptNo));
        values.put("maxAttempts", of == null ? String.valueOf(attemptNo) : String.valueOf(of));
        values.put("previousAttempt", previous);
        Map<String, String> own = spec.briefValues(ctx, info);
        if (own != null) {
            values.putAll(own);
        }
        String brief = ctx.briefs().write(spec.briefTemplate(), ctx.feature(), values);
        StepContext.AgentCall call = new StepContext.AgentCall(agent, spec.role(), brief, spec.message(info))
                .model(model)
                .work(spec.id())
                .attempt(attemptNo, of, escalated)
                .progress(spec.progress(ctx))
                .branch(spec.branch())
                .data(D_WORK, spec.id())
                .data(D_ATTEMPT, n)
                .data(D_WORK_OWNER, spec.owner())
                .data(D_START_TREE, startTree)
                .onIssue((st, issued) -> {
                    FeatureState.Work x = st.work.get(spec.id());
                    if (x == null) {
                        x = new FeatureState.Work();
                        x.kind = spec.kind();
                        x.phase = spec.phase();
                        x.status = "open";
                        st.work.put(spec.id(), x);
                    }
                    if (x.startCommit != null && !x.startCommit.equals(head)) {
                        st.record(engine.clock(), "work.start-moved", detail("work", spec.id(), "from", x.startCommit, "to", head));
                    }
                    x.startCommit = head;
                    FeatureState.Attempt a = new FeatureState.Attempt();
                    a.n = n;
                    a.step = issued.id;
                    a.agent = agent;
                    a.model = model;
                    a.issuedAt = engine.clock().iso();
                    x.attempts.add(a);
                });
        return ctx.withOwner(KEY).agent(call);
    }

    private Answer exhausted(StepContext ctx, WorkSpec spec, int failed) {
        return ctx.stop(Answer.STOP_ATTEMPTS_EXHAUSTED, "Work " + spec.id() + " needs the developer: " + failed
                + " attempts failed.", spec.id() + " failed " + failed + " counted attempts (" + perAgent() + " on "
                + ctx.config().getString("agents.build", "aisdlc:builder") + ", then " + perAgent() + " on "
                + ctx.config().getString("agents.build-escalation", "aisdlc:builder-opus")
                + "). It gets no more attempts: " + spec.exhaustedHint() + ".", spec.id(), spec.exhaustedOptions());
    }

    // ---- the report ----

    /** The agent reported its attempt (or a human adopted it): the checks are now pending. */
    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        String workId = step.dataString(D_WORK);
        int n = step.dataInt(D_ATTEMPT, 0);
        String owner = step.dataString(D_WORK_OWNER);
        String reported = report == null ? null : report.reportedModel();
        ctx.update(st -> {
            FeatureState.Work w = st.work.get(workId);
            if (w == null) {
                throw AisdlcException.internal("work " + workId + " of step " + step.id() + " is missing from the state");
            }
            FeatureState.Attempt a = attempt(w, n);
            if (a != null) {
                a.reportedAt = engine.clock().iso();
                a.reportedModel = reported;
            }
            Map<String, Object> pc = new LinkedHashMap<>();
            pc.put(PC_OWNER, owner);
            pc.put(PC_ATTEMPT, n);
            pc.put(PC_STEP, step.id());
            pc.put(PC_AT, AT_CHECK);
            pc.put(PC_SINCE, engine.clock().iso());
            if (step.dataString(D_START_TREE) != null) {
                pc.put(PC_START_TREE, step.dataString(D_START_TREE));
            }
            if (reported != null) {
                pc.put(PC_REPORTED_MODEL, reported);
            }
            w.pendingCheck = pc;
        });
        return null;
    }

    /** The developer's choice on a {@code files} or {@code tests} ask. */
    @Override
    public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
        String workId = step.dataString(D_WORK);
        int n = step.dataInt(D_ATTEMPT, 0);
        String type = step.dataString(D_TYPE);
        boolean accept = "accept".equals(report.choice());
        ctx.update(st -> {
            FeatureState.Work w = st.work.get(workId);
            Map<String, Object> pc = w == null ? null : w.pendingCheck;
            String at = pc == null ? null : String.valueOf(pc.get(PC_AT));
            if (pc == null || intOf(pc.get(PC_ATTEMPT)) != n
                    || !(Answer.ASK_FILES.equals(type) ? AT_FILES_ASK : AT_TESTS_ASK).equals(at)) {
                throw AisdlcException.refused("the check this choice was for is no longer pending (work " + workId
                        + ", attempt " + n + "); run `aisdlc step`");
            }
            if (Answer.ASK_FILES.equals(type)) {
                pc.put(PC_AT, accept ? AT_PRECHECK : AT_OUTSIDE);
            } else {
                if (accept) {
                    for (String id : stringList(pc.get(PC_UNACCEPTED))) {
                        FeatureState.AcceptedSkip k = new FeatureState.AcceptedSkip();
                        k.test = id;
                        k.reason = report.text();
                        k.at = engine.clock().iso();
                        k.step = step.id();
                        st.acceptedSkips.add(k);
                    }
                }
                pc.put(PC_AT, accept ? AT_GREEN : AT_RED);
            }
            st.record(engine.clock(), "attempt.choice", detail("work", workId, "attempt", n, "ask", type, "choice",
                    report.choice()));
        });
    }

    /**
     * An attempt step was abandoned (or its lease expired): the tree is saved under
     * {@code refs/aisdlc/attempts/<feature>/<work>/<n>-abandoned} when it changed, and restored; nothing is counted. With
     * {@code adopt} the engine has already called {@link #afterAgent}, so the checks are pending and nothing is undone.
     * An abandoned ask leaves its check pending: the next {@code step} asks again.
     */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (!step.isAgent() || adopt) {
            return;
        }
        String workId = step.dataString(D_WORK);
        int n = step.dataInt(D_ATTEMPT, 0);
        FeatureState.Work w = ctx.state().work.get(workId);
        if (w == null || w.startCommit == null) {
            return;
        }
        String ref = saveAndRestore(ctx.feature(), Paths.attemptRef(ctx.feature(), workId, n) + "-abandoned", w.startCommit,
                step.dataString(D_START_TREE));
        ctx.update(st -> {
            FeatureState.Attempt a = attempt(st.work.get(workId), n);
            if (a != null) {
                a.result = "abandoned";
                a.counted = false;
                a.ref = ref;
                a.summary = ref == null ? "abandoned; nothing had changed" : "abandoned; saved under " + ref;
            }
        });
    }

    // ---- the checks ----

    /**
     * Runs the pending check of the work that has one (section 8.3, item 2): see the class comment for the order.
     *
     * @return an answer that needs a front end ({@code ask}, {@code stop}, {@code human}, or the owner's answer after a
     *         commit), or empty when nothing is pending or the attempt ended and the stage's handler should go on
     */
    public Optional<Answer> resume(StepContext ctx) {
        StepContext as = ctx.withOwner(KEY);
        for (int guard = 0; guard < 10; guard++) {
            FeatureState s = ctx.state();
            String workId = pendingWork(s);
            if (workId == null) {
                return Optional.empty();
            }
            FeatureState.Work w = s.work.get(workId);
            Map<String, Object> pc = w.pendingCheck;
            String ownerKey = String.valueOf(pc.get(PC_OWNER));
            StepOwner owner = registry.owner(ownerKey);
            if (!(owner instanceof AttemptOwner ao)) {
                return Optional.of(ctx.stop(Answer.STOP_INVALID_RESULT, "Work " + workId + " has a check pending, but its owner "
                        + ownerKey + " is not known.", "no handler named " + ownerKey + " is registered for work " + workId
                        + "; a human can drop the attempt with: aisdlc task reset " + workId, workId, List.of()));
            }
            WorkSpec spec = ao.workSpec(ctx, workId);
            int n = intOf(pc.get(PC_ATTEMPT));
            String at = String.valueOf(pc.get(PC_AT));
            if (AT_CHECK.equals(at) || AT_PRECHECK.equals(at) || AT_GREEN.equals(at)) {
                Optional<Answer> moved = placeMoved(as, spec, w, at);
                if (moved.isPresent()) {
                    return moved;
                }
            }
            Optional<Answer> out;
            switch (at) {
                case AT_CHECK -> {
                    out = check(as, spec, w, n);
                    if (out == null) {
                        continue;
                    }
                }
                case AT_FILES_ASK -> out = Optional.of(askFiles(as, spec, n, stringList(pc.get(PC_FILES))));
                case AT_PRECHECK -> {
                    out = precheck(as, spec, w, n);
                    if (out == null) {
                        continue;
                    }
                }
                case AT_TESTS_ASK -> out = Optional.of(askTests(as, spec, n, stringList(pc.get(PC_UNACCEPTED))));
                case AT_GREEN -> out = green(as, spec, w, n);
                case AT_RED -> out = failed(as, spec, w, n, "red");
                case AT_OUTSIDE -> out = failed(as, spec, w, n, "outside-files");
                default -> throw AisdlcException.internal("work " + workId + " has an unknown pending check: " + at);
            }
            return out;
        }
        throw AisdlcException.internal("the pending check did not settle");
    }

    /**
     * A21: the loop checks, prechecks and commits only where the attempt was issued: on the expected branch, with HEAD at
     * the attempt's start commit, or past it only by commits the jar made (their IDs are in the history). Otherwise a
     * {@code stop}; nothing is checked or committed, and the check waits until the branch is put back.
     */
    private Optional<Answer> placeMoved(StepContext ctx, WorkSpec spec, FeatureState.Work w, String at) {
        String expected = spec.branch() != null ? spec.branch() : ctx.expectedBranch();
        String current = engine.git().currentBranch();
        String head = engine.git().headCommit();
        String start = w.startCommit;
        boolean branchOk = expected == null || expected.equals(current);
        boolean headOk = start == null || start.equals(head) || jarCommitsOnly(ctx.state(), start, head, spec.id(), at);
        if (branchOk && headOk) {
            return Optional.empty();
        }
        String what = !branchOk ? "the branch is " + current + ", not " + expected
                : "HEAD is " + head + ", which is neither the attempt's start " + start + " nor a commit the jar made after it";
        List<String> options = new ArrayList<>();
        if (!branchOk) {
            options.add("git switch " + expected);
        }
        if (!headOk) {
            options.add("put " + (expected == null ? "the branch" : expected) + " back at " + start
                    + " (for example: git reset --keep " + start + ")");
        }
        options.add("aisdlc task reset " + spec.id());
        return Optional.of(ctx.stop(Answer.STOP_CHECK_FAILED, "The attempt on " + spec.id() + " is not where it started: "
                + what + ".", "the precheck and the commit run only on " + expected + " from " + start + ". An agent may "
                + "have switched the branch or moved HEAD (switch, checkout, reset, revert, cherry-pick). Nothing was checked "
                + "or committed; the check waits until the branch is put back.", spec.id(), options));
    }

    /**
     * True when {@code head} is a descendant of {@code start} and every commit between was made by the jar: its ID is in
     * the history, or (at the green step) it is the one commit of this work, cut off before the state recorded it.
     */
    private boolean jarCommitsOnly(FeatureState s, String start, String head, String workId, String at) {
        if (engine.git().exec("merge-base", "--is-ancestor", start, head).exitCode() != 0) {
            return false;
        }
        aisdlc.core.Git.Result list = engine.git().exec("rev-list", start + ".." + head);
        if (list.exitCode() != 0) {
            return false;
        }
        List<String> commits = list.out().lines().map(String::trim).filter(l -> !l.isEmpty()).toList();
        java.util.Set<String> recorded = new java.util.HashSet<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if (h.detail != null && h.detail.get("commit") instanceof String c) {
                recorded.add(c);
            }
        }
        if (recorded.containsAll(commits)) {
            return true;
        }
        if (AT_GREEN.equals(at) && commits.size() == 1) {
            aisdlc.core.Git.Result c = engine.git().exec("log", "-1", "--format=%P%n%s", head);
            List<String> lines = c.out().lines().toList();
            return c.exitCode() == 0 && lines.size() >= 2 && start.equals(lines.get(0).trim())
                    && lines.get(1).startsWith(workId + ": ");
        }
        return false;
    }

    /** The first work with a pending check, or null. */
    static String pendingWork(FeatureState s) {
        for (Map.Entry<String, FeatureState.Work> e : s.work.entrySet()) {
            if (e.getValue().pendingCheck != null) {
                return e.getKey();
            }
        }
        return null;
    }

    /** Step 1: unchanged, then the files check. Null: go on to the precheck (the place was moved). */
    private Optional<Answer> check(StepContext ctx, WorkSpec spec, FeatureState.Work w, int n) {
        TreeState trees = ctx.trees();
        String startTree = str(w.pendingCheck.get(PC_START_TREE));
        String base = startTree != null ? startTree : trees.treeOf(w.startCommit);
        if (trees.hash(ctx.feature()).equals(base)) {
            return failed(ctx, spec, w, n, "unchanged");
        }
        List<String> files = spec.files();
        if (files != null && !files.isEmpty()) {
            List<String> changed = changedFiles(ctx.feature(), w.startCommit);
            boolean listed = changed.stream().anyMatch(p -> matchesAny(files, p));
            if (!listed) {
                moveTo(ctx, spec.id(), AT_FILES_ASK, pc -> pc.put(PC_FILES, changed));
                return Optional.of(askFiles(ctx, spec, n, changed));
            }
        }
        moveTo(ctx, spec.id(), AT_PRECHECK, null);
        return null;
    }

    /** Step 2: the precheck. Null: the place moved to green or red, go on. */
    private Optional<Answer> precheck(StepContext ctx, WorkSpec spec, FeatureState.Work w, int n) {
        String feature = ctx.feature();
        String hash = ctx.trees().hash(feature);
        String stepId = String.valueOf(w.pendingCheck.get(PC_STEP));
        CheckRunner.CheckResult r;
        ctx.update(st -> {
            FeatureState.Mechanical m = new FeatureState.Mechanical();
            m.kind = "precheck";
            m.startedAt = engine.clock().iso();
            m.pid = ProcessHandle.current().pid();
            st.mechanical = m;
        });
        try {
            r = registry.checkRunner().run(new CheckRunner.CheckRequest(feature, spec.id(), n, stepId, w.startCommit, hash,
                    spec.counted()));
        } finally {
            ctx.update(st -> st.mechanical = null);
        }
        if (r == null || r.isPending()) {
            return Optional.of(ctx.human("run-precheck", "aisdlc precheck" + ctx.featureFlag(), "The precheck runs outside "
                    + "the step here (precheck.inStep is false). Run it in a terminal; it can take many minutes. Then type "
                    + "the skill again: the result counts for " + spec.id() + "."));
        }
        CheckRunner.CheckResult result = r;
        ctx.update(st -> {
            FeatureState.Work x = st.work.get(spec.id());
            FeatureState.Attempt a = attempt(x, n);
            if (a != null) {
                a.precheck = result.id();
            }
            if (result.isInfrastructure()) {
                if (a != null) {
                    a.result = "infrastructure";
                    a.counted = false;
                    a.summary = oneLine("infrastructure (" + result.failureKind() + "): " + result.summary());
                }
                st.record(engine.clock(), "attempt.infrastructure", detail("work", spec.id(), "attempt", n, "precheck",
                        result.id(), "kind", result.failureKind()));
            } else if (x.pendingCheck != null) {
                x.pendingCheck.put(PC_PRECHECK, result.id());
                if (result.isGreen()) {
                    x.pendingCheck.put(PC_AT, AT_GREEN);
                } else if (result.onlyUnaccepted() && !result.unaccepted().isEmpty()) {
                    x.pendingCheck.put(PC_AT, AT_TESTS_ASK);
                    x.pendingCheck.put(PC_UNACCEPTED, result.unaccepted().stream().map(CheckRunner.Unaccepted::id).toList());
                    x.pendingCheck.put("unacceptedKinds", result.unaccepted().stream().map(CheckRunner.Unaccepted::toString).toList());
                } else {
                    x.pendingCheck.put(PC_AT, AT_RED);
                }
            }
        });
        if (result.isInfrastructure()) {
            return Optional.of(ctx.stop(Answer.STOP_INFRASTRUCTURE, "The precheck failed before it could judge the code ("
                    + result.failureKind() + "). This does not count against " + spec.id() + ".", oneLine(result.summary())
                    + ". Fix the cause (for example the Maven mirror or the JDK), then run `aisdlc step` again: it runs the "
                    + "check again on the same tree.", spec.id(), spec.infrastructureOptions()));
        }
        if (result.isRed() && result.onlyUnaccepted() && !result.unaccepted().isEmpty()) {
            return Optional.of(askTests(ctx, spec, n, result.unaccepted().stream().map(CheckRunner.Unaccepted::id).toList()));
        }
        return null;
    }

    /**
     * Step 3: green. First the task-tests check (WP41): every test the work names must have passed in the precheck, or
     * the attempt is red, kind {@value TaskTests#KIND} (counted, saved and restored). Then the owner commits; the check
     * stays pending until it returns. An accepted {@code tests} ask arrives here too, so a named test that was only
     * skipped still fails the check: it did not run.
     */
    private Optional<Answer> green(StepContext ctx, WorkSpec spec, FeatureState.Work w, int n) {
        Map<String, Object> pc = w.pendingCheck;
        String precheckId = pc.get(PC_PRECHECK) == null ? null : String.valueOf(pc.get(PC_PRECHECK));
        List<String> named = spec.tests();
        if (named != null && !named.isEmpty() && precheckId != null) {
            CheckRunner.CheckResult ran = registry.checkRunner().find(ctx.feature(), precheckId).orElse(null);
            List<String> missing = ran == null ? List.of() : TaskTests.missing(named, ran.passed());
            if (!missing.isEmpty()) {
                moveTo(ctx, spec.id(), AT_RED, p -> p.put(PC_TASK_TESTS, new ArrayList<>(missing)));
                return failed(ctx, spec, ctx.state().work.get(spec.id()), n, "red");
            }
        }
        FeatureState.Attempt a = attempt(w, n);
        ctx.update(st -> {
            FeatureState.Attempt x = attempt(st.work.get(spec.id()), n);
            if (x != null) {
                x.result = "green";
                x.counted = spec.counted();
                x.summary = "green" + (precheckId == null ? "" : " (" + precheckId + ")");
            }
        });
        CheckRunner.CheckResult check = precheckId == null ? null
                : registry.checkRunner().find(ctx.feature(), precheckId).orElse(null);
        Outcome o = new Outcome(spec.id(), n, "green", spec.counted(), w.failed, a == null ? null : a.agent,
                a == null ? null : a.model, reportedModel(a, pc), str(pc.get(PC_STEP)), w.startCommit, precheckId,
                check, null);
        Optional<Answer> answer = spec.onGreen(ctx, o);
        ctx.update(st -> {
            FeatureState.Work x = st.work.get(spec.id());
            if (x != null && x.pendingCheck != null && intOf(x.pendingCheck.get(PC_ATTEMPT)) == n) {
                x.pendingCheck = null;
            }
            st.record(engine.clock(), "attempt.green", detail("work", spec.id(), "attempt", n, "precheck", precheckId));
        });
        return answer == null ? Optional.empty() : answer;
    }

    /** A failed attempt: recorded, counted when the work counts, saved and restored unless nothing changed. */
    private Optional<Answer> failed(StepContext ctx, WorkSpec spec, FeatureState.Work w, int n, String result) {
        Map<String, Object> pc = w.pendingCheck;
        String precheckId = pc.get(PC_PRECHECK) == null ? null : String.valueOf(pc.get(PC_PRECHECK));
        String ref = null;
        if (!"unchanged".equals(result)) {
            ref = saveAndRestore(ctx.feature(), Paths.attemptRef(ctx.feature(), spec.id(), n), w.startCommit, str(pc.get(PC_START_TREE)));
        }
        String savedRef = ref;
        CheckRunner.CheckResult check = precheckId == null ? null
                : registry.checkRunner().find(ctx.feature(), precheckId).orElse(null);
        List<String> taskTests = stringList(pc.get(PC_TASK_TESTS));
        boolean testsMissing = "red".equals(result) && !taskTests.isEmpty();
        String kind = !"red".equals(result) ? null : testsMissing ? TaskTests.KIND : check == null ? null : check.failureKind();
        String summary = switch (result) {
            case "unchanged" -> "changed nothing outside the feature folder";
            case "outside-files" -> "changed only files outside the task's Files: " + String.join(", ", stringList(pc.get(PC_FILES)));
            default -> testsMissing
                    ? TASK_TESTS_PREFIX + "the precheck" + (precheckId == null ? "" : " " + precheckId) + " was green, but "
                            + "these tests the task names did not run: " + String.join(", ", taskTests)
                    : "red" + (check == null ? "" : " (" + check.failureKind() + "): " + check.summary());
        };
        FeatureState done = ctx.update(st -> {
            FeatureState.Work x = st.work.get(spec.id());
            FeatureState.Attempt a = attempt(x, n);
            if (a != null) {
                a.result = result;
                a.counted = spec.counted();
                a.ref = savedRef;
                a.summary = oneLine(summary);
            }
            if (spec.counted()) {
                x.failed++;
            }
            x.pendingCheck = null;
            Map<String, Object> d = detail("work", spec.id(), "attempt", n, "result", result, "counted", spec.counted(),
                    "failed", x.failed, "ref", savedRef);
            if (kind != null) {
                d.put("kind", kind);
            }
            if (testsMissing) {
                d.put("precheck", precheckId);
                d.put("missingTests", taskTests);
            }
            st.record(engine.clock(), "attempt.failed", d);
        });
        FeatureState.Work x = done.work.get(spec.id());
        FeatureState.Attempt a = attempt(x, n);
        Outcome o = new Outcome(spec.id(), n, result, spec.counted(), x.failed, a == null ? null : a.agent,
                a == null ? null : a.model, reportedModel(a, pc), str(pc.get(PC_STEP)), w.startCommit, precheckId,
                check, savedRef);
        Optional<Answer> answer = spec.onRed(ctx, o);
        return answer == null ? Optional.empty() : answer;
    }

    private void moveTo(StepContext ctx, String workId, String at, java.util.function.Consumer<Map<String, Object>> more) {
        ctx.update(st -> {
            Map<String, Object> pc = st.work.get(workId).pendingCheck;
            pc.put(PC_AT, at);
            if (more != null) {
                more.accept(pc);
            }
        });
    }

    private Answer askFiles(StepContext ctx, WorkSpec spec, int n, List<String> changed) {
        String detail = "Changed files:\n" + Briefs.bullets(changed) + "\n\nThe task's Files:\n" + Briefs.bullets(spec.files());
        return ctx.askChoice(new StepContext.ChoiceCall(Answer.ASK_FILES, "Attempt " + n + " on " + spec.id()
                + " changed only files that the task does not list. Accept these changes?", detail,
                List.of(new Answer.Choice("accept", "Accept the changes and run the precheck", false),
                        new Answer.Choice("reject", "Reject them: the attempt fails (counted) and the tree is restored", false)),
                "Ask the developer whether to accept changes outside the task's files (" + spec.id() + ").")
                .data(D_WORK, spec.id()).data(D_ATTEMPT, n).data(D_WORK_OWNER, spec.owner()));
    }

    private Answer askTests(StepContext ctx, WorkSpec spec, int n, List<String> items) {
        FeatureState.Work w = ctx.state().work.get(spec.id());
        List<String> shown = w.pendingCheck == null || w.pendingCheck.get("unacceptedKinds") == null ? items
                : stringList(w.pendingCheck.get("unacceptedKinds"));
        return ctx.askChoice(new StepContext.ChoiceCall(Answer.ASK_TESTS, "The precheck of attempt " + n + " on " + spec.id()
                + " is red only because of skipped tests, missing tests or test-configuration changes. Accept them?",
                Briefs.bullets(shown),
                List.of(new Answer.Choice("accept", "Accept them, and say why (recorded)", true),
                        new Answer.Choice("reject", "Reject: the attempt counts as red and the tree is restored", false)),
                "Ask the developer whether to accept skipped or missing tests (" + spec.id() + ").")
                .data(D_WORK, spec.id()).data(D_ATTEMPT, n).data(D_WORK_OWNER, spec.owner()));
    }

    // ---- task reset (O-49) ----

    /**
     * Drops the attempt in flight of a work item, as {@code task reset} does (O-49): the tree is saved like a retry's
     * and restored, the pending check is cleared, and no count changes.
     *
     * @return one line for people
     */
    public String reset(String feature, String workId) {
        FeatureState s = engine.store().read(feature);
        FeatureState.Work w = s.work.get(workId);
        if (w == null) {
            throw AisdlcException.usage("work " + workId + " has no attempts in feature " + feature);
        }
        OpenStepView open = OpenStepView.of(s.openStep);
        if (open != null && workId.equals(open.work())) {
            throw AisdlcException.refused("a step of " + workId + " is open (" + open.id() + "); a human ends it first with "
                    + "aisdlc step --abandon");
        }
        if ("done".equals(w.status) || "superseded".equals(w.status)) {
            throw AisdlcException.refused("work " + workId + " is " + w.status + "; task reset drops only an attempt in "
                    + "flight, and restoring its start would undo committed work");
        }
        String phaseNow = "P" + Math.max(1, s.phase);
        if (w.phase != null && !w.phase.equals(phaseNow)) {
            throw AisdlcException.refused("work " + workId + " belongs to phase " + w.phase + "; the current phase is "
                    + phaseNow);
        }
        String expected = StepContext.expectedBranch(engine, s);
        String current = engine.git().currentBranch();
        if (w.startCommit != null && expected != null && !expected.equals(current)) {
            throw AisdlcException.refused("you are on branch " + current + ", but " + workId + " is built on " + expected
                    + "; switch first: git switch " + expected);
        }
        String ref = null;
        if (w.startCommit != null) {
            int n = w.attempts.isEmpty() ? 1 : w.attempts.get(w.attempts.size() - 1).n;
            String name = Paths.attemptRef(feature, workId, n);
            if (new TreeState(engine.root()).refExists(name)) {
                name = name + "-reset";
            }
            ref = saveAndRestore(feature, name, w.startCommit,
                    w.pendingCheck == null ? null : str(w.pendingCheck.get(PC_START_TREE)));
        }
        String savedRef = ref;
        engine.store().update(feature, st -> {
            FeatureState.Work x = st.work.get(workId);
            x.pendingCheck = null;
            st.record(engine.clock(), "work.reset", detail("work", workId, "ref", savedRef));
        });
        return "Reset " + workId + ": " + (savedRef == null ? "nothing had changed" : "the tree was saved under " + savedRef
                + " and restored") + "; the pending check is cleared and no count changed.";
    }

    // ---- trees ----

    /**
     * Saves the tree (outside the feature folder) under {@code ref} as a commit whose parent is {@code startCommit},
     * then restores the tree to how it was when the attempt was issued: {@code startCommit}, plus the contract folder's
     * uncommitted state of then (N-10 allows it; {@code startTree} holds it). Does nothing when nothing changed. A ref
     * that exists already is kept (a repeated call after a cut-off does not overwrite the saved attempt); one that started
     * from another commit belongs to an earlier attempt of that number, so this one gets the next free name.
     *
     * @param startTree the tree hash when the attempt was issued; null: the tree of {@code startCommit}
     * @return the ref, or null when nothing changed
     */
    public String saveAndRestore(String feature, String ref, String startCommit, String startTree) {
        TreeState trees = new TreeState(engine.root());
        String start = startCommit != null ? startCommit : engine.git().headCommit();
        String startCommitTree = trees.treeOf(start);
        String base = startTree != null ? startTree : startCommitTree;
        String tree = trees.hash(feature);
        if (tree.equals(base)) {
            return trees.refExists(ref) && startsFrom(ref, start) ? ref : null;
        }
        String wanted = ref;
        for (int i = 2; trees.refExists(ref) && !startsFrom(ref, start); i++) {
            ref = wanted + "-" + i; // a state rebuilt from its files counts the attempts from 1 again
        }
        if (!trees.refExists(ref)) {
            String commit = commitTree(tree, start, "aisdlc saved tree " + ref);
            check(engine.git().exec("update-ref", ref, commit), "update-ref " + ref);
        }
        restoreTree(start, List.of(Paths.DOCS_REL + "/" + feature + "/"));
        if (!base.equals(startCommitTree)) {
            String then = commitTree(base, start, "aisdlc tree at the attempt's start");
            Git.Result ls = engine.git().exec("ls-tree", "--name-only", then, "--", Paths.CONTRACT_REL);
            if (ls.exitCode() == 0 && !ls.out().isBlank()) {
                check(engine.git().exec("restore", "--source=" + then, "--worktree", "--", Paths.CONTRACT_REL),
                        "restore " + Paths.CONTRACT_REL);
            }
        }
        return ref;
    }

    private boolean startsFrom(String ref, String start) {
        String parent = new TreeState(engine.root()).resolve(ref + "^");
        return parent != null && parent.equals(engine.git().exec("rev-parse", "--verify", "-q", start + "^{commit}").out().trim());
    }

    /**
     * For an agent step that is not an attempt (griller, planner, reviewer): when files outside the feature and contract
     * folders changed, saves the tree under {@code ref} (parent HEAD) and restores those files to HEAD. The two folders
     * are left alone: N-10 allows uncommitted changes there before an agent starts.
     *
     * @return the ref, or null when nothing changed
     */
    public String saveAndRestoreOutside(String feature, String ref) {
        Git git = engine.git();
        String head = git.headCommit();
        if (head == null || git.changesOutside(List.of(engine.featureRel(feature), Paths.CONTRACT_REL + "/")).isEmpty()) {
            return null;
        }
        TreeState trees = new TreeState(engine.root());
        if (!trees.refExists(ref)) {
            check(git.exec("update-ref", ref, commitTree(trees.hash(feature), head, "aisdlc saved tree " + ref)), "update-ref " + ref);
        }
        restoreTree(head, List.of(Paths.DOCS_REL + "/" + feature + "/", Paths.CONTRACT_REL + "/"));
        return ref;
    }

    /**
     * Puts tracked files back to {@code commit} and deletes untracked files, except under {@code keep} (folder
     * prefixes with a trailing slash) and {@code .aisdlc/local}; ignored files stay. {@link TreeState#restore(String, List)}
     * does it file by file, so an untracked parent folder of a kept folder (such as {@code docs/}) is never removed.
     */
    void restoreTree(String commit, List<String> keep) {
        new TreeState(engine.root()).restore(commit, keep);
    }

    private String commitTree(String tree, String parent, String message) {
        Map<String, String> env = Map.of("GIT_AUTHOR_NAME", "aisdlc", "GIT_AUTHOR_EMAIL", "aisdlc@aisdlc.invalid",
                "GIT_COMMITTER_NAME", "aisdlc", "GIT_COMMITTER_EMAIL", "aisdlc@aisdlc.invalid");
        Git.Result c = engine.git().execWithEnv(env, "commit-tree", tree, "-p", parent, "-m", message);
        check(c, "commit-tree");
        return c.out().trim();
    }

    private static void check(Git.Result r, String what) {
        if (r.exitCode() != 0) {
            throw AisdlcException.internal("git " + what + " failed: " + r.err().trim());
        }
    }

    /**
     * The files changed since {@code startCommit} outside the feature folder, the contract folder (agents may not edit
     * it) and {@code .aisdlc/local}: modified,
     * deleted and untracked (ignored files left out), with forward slashes, sorted.
     */
    public List<String> changedFiles(String feature, String startCommit) {
        Git git = engine.git();
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        Git.Result d = git.exec("diff", "--name-only", startCommit);
        if (d.exitCode() != 0) {
            throw AisdlcException.internal("git diff --name-only failed: " + d.err().trim());
        }
        Git.Result u = git.exec("ls-files", "--others", "--exclude-standard");
        for (String text : List.of(d.out(), u.exitCode() == 0 ? u.out() : "")) {
            for (String line : text.split("\n")) {
                String p = line.trim().replace('\\', '/');
                if (!p.isEmpty() && !p.startsWith(Paths.DOCS_REL + "/" + feature + "/") && !p.startsWith(Paths.LOCAL_REL + "/")
                        && !p.startsWith(Paths.CONTRACT_REL + "/")) {
                    out.add(p);
                }
            }
        }
        return new ArrayList<>(out);
    }

    /**
     * True when {@code path} matches one of the globs (the plan's {@code Files} key, O-48): {@code **} any folders,
     * {@code *} and {@code ?} within one name; a glob without wildcards matches that file or anything under that folder.
     */
    public static boolean matchesAny(List<String> globs, String path) {
        String p = path.replace('\\', '/');
        for (String g : globs) {
            if (g == null || g.isBlank()) {
                continue;
            }
            if (globRegex(g.trim()).matcher(p).matches()) {
                return true;
            }
        }
        return false;
    }

    static Pattern globRegex(String glob) {
        String g = glob.replace('\\', '/');
        if (g.startsWith("./")) {
            g = g.substring(2);
        }
        boolean plain = !g.contains("*") && !g.contains("?");
        StringBuilder re = new StringBuilder();
        for (int i = 0; i < g.length(); i++) {
            char c = g.charAt(i);
            if (c == '*') {
                if (i + 1 < g.length() && g.charAt(i + 1) == '*') {
                    boolean slashAfter = i + 2 < g.length() && g.charAt(i + 2) == '/';
                    re.append(slashAfter ? "(?:.*/)?" : ".*");
                    i += slashAfter ? 2 : 1;
                } else {
                    re.append("[^/]*");
                }
            } else if (c == '?') {
                re.append("[^/]");
            } else {
                re.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (plain) {
            String base = re.toString();
            return Pattern.compile(base.endsWith("/") ? base + ".*" : base + "(?:/.*)?");
        }
        return Pattern.compile(re.toString());
    }

    // ---- the previous attempt, for the brief ----

    /**
     * The summary of the last failed attempt of a work (section 8.5): its result, {@code git diff --stat}, the first
     * {@value #DIFF_LINES} lines of its diff, and the precheck's failure summary and excerpt.
     */
    public String previousAttempt(String feature, FeatureState.Work w) {
        FeatureState.Attempt last = null;
        if (w != null) {
            for (FeatureState.Attempt a : w.attempts) {
                if ("red".equals(a.result) || "unchanged".equals(a.result) || "outside-files".equals(a.result)) {
                    last = a;
                }
            }
        }
        if (last == null) {
            return "(none: this is the first attempt)";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Attempt ").append(last.n).append(" by ").append(last.agent)
                .append(last.model == null ? "" : " (" + last.model + ")").append(": ").append(last.result).append('.');
        if ("unchanged".equals(last.result)) {
            sb.append(" It changed nothing outside the feature folder, so it counted as a failed attempt.");
        } else if ("outside-files".equals(last.result)) {
            sb.append(" It changed only files the task does not list, and the developer rejected them.");
        }
        if (last.summary != null) {
            sb.append("\n\nSummary: ").append(last.summary);
        }
        if ("red".equals(last.result) && last.summary != null && last.summary.startsWith(TASK_TESTS_PREFIX)) {
            String names = last.summary.substring(last.summary.indexOf("did not run: ") + "did not run: ".length());
            sb.append("\n\nThe precheck was green, but the task is not done: these tests the task names did not run: ")
                    .append(names).append(". Write them as the plan says (the task's Tests), with those class and method "
                    + "names, so that they run and pass in the precheck.");
        }
        TreeState trees = new TreeState(engine.root());
        if (last.ref != null && trees.refExists(last.ref)) {
            sb.append("\n\nIts tree is saved under `").append(last.ref).append("`; the working tree was restored.");
            sb.append("\n\nChanges (git diff --stat):\n\n```text\n").append(trees.diffStat(last.ref + "^", last.ref).stripTrailing())
                    .append("\n```");
            sb.append("\n\nThe diff (first ").append(DIFF_LINES).append(" lines):\n\n```diff\n")
                    .append(trees.diff(last.ref + "^", last.ref, DIFF_LINES).stripTrailing()).append("\n```");
        }
        if (last.precheck != null) {
            Optional<CheckRunner.CheckResult> r = registry.checkRunner().find(feature, last.precheck);
            if (r.isPresent()) {
                CheckRunner.CheckResult c = r.get();
                sb.append("\n\nPrecheck ").append(c.id()).append(": ").append(c.result())
                        .append(c.failureKind() == null ? "" : " (" + c.failureKind() + ")").append(": ")
                        .append(c.summary() == null ? "" : c.summary());
                if (c.excerpt() != null && !c.excerpt().isBlank()) {
                    sb.append("\n\n```text\n").append(c.excerpt().stripTrailing()).append("\n```");
                }
            } else {
                sb.append("\n\nPrecheck ").append(last.precheck).append(": its result file was not found.");
            }
        }
        return sb.toString();
    }

    // ---- small helpers ----

    /**
     * The model the front end reported for an attempt: {@link FeatureState.Attempt#reportedModel}, else the copy in the
     * pending check (where a state written before that field existed keeps it).
     */
    static String reportedModel(FeatureState.Attempt a, Map<String, Object> pendingCheck) {
        if (a != null && a.reportedModel != null) {
            return a.reportedModel;
        }
        return pendingCheck == null ? null : str(pendingCheck.get(PC_REPORTED_MODEL));
    }

    static FeatureState.Attempt attempt(FeatureState.Work w, int n) {
        if (w == null) {
            return null;
        }
        for (FeatureState.Attempt a : w.attempts) {
            if (a.n == n) {
                return a;
            }
        }
        return null;
    }

    static int intOf(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return o == null ? -1 : Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static List<String> stringList(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) {
                if (x != null) {
                    out.add(String.valueOf(x));
                }
            }
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replaceAll("\\s*\\R\\s*", " ").strip();
    }

    static Map<String, Object> detail(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }
}
