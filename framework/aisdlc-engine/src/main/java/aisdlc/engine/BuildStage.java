package aisdlc.engine;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckResult;
import aisdlc.contract.ContractSetup;
import aisdlc.contract.EffectiveContract;
import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.plan.ContractOperations;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.vcs.Branches;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Stage 8, the build of phase N (spec section 8.4; DD-4, DD-10, DD-19, O-7, O-28, N-19, N-22).
 *
 * <p>Each {@code step} does, in order:
 * <ol>
 *   <li><b>The phase branch</b> (full mode): when {@code <prefix>/<feature>/p<N>} is missing, it is made from the tip of
 *       the branch below (the plan branch for P1) through {@link Branches#createPhaseBranch}, which switches to it and
 *       records {@code baseCommit} for restack (A-14). The tree must be clean outside the feature and contract folders.
 *       Quick mode builds on the plan branch and makes none (DD-24).</li>
 *   <li><b>A report-mode violations attempt</b> opened by the last task commit of this phase (below) runs first.</li>
 *   <li><b>The next task</b> of the phase in plan order that is neither ticked nor superseded; the task named by
 *       {@code contract.redUntil} goes first when it is in this phase (N-19: the follow-up task runs next). None left:
 *       {@code done}.</li>
 *   <li><b>{@code Kind: contract-setup}</b> (O-7): the jar runs {@code contract setup}, then a precheck that is not
 *       counted. Green: tick and commit, with no AI trailer, and go on to the next task in the same call. Red or
 *       infrastructure: {@code stop}; the generated files stay in the tree, so the developer can fix them and run
 *       {@code step} again (the generation is repeatable), or drop them with {@code task reset}.</li>
 *   <li><b>Any other task:</b> the {@link AttemptLoop} with this stage as the work's owner (section 8.5). A green attempt
 *       whose precheck ran every test the task names (WP41, {@link TaskTests}; else red {@code task-tests}) is committed
 *       by {@link TaskCommits#agentDone} ({@code task done}: check, tick, {@code Finished by}, commit with the trailers
 *       of the green attempt's agent and model).</li>
 * </ol>
 *
 * <p><b>Report mode</b> (N-22, O-28): when a task's green precheck recorded contract violations on the task's own
 * operations, the commit opens one extra attempt, work {@code <task>-violations}, with the violations in the brief. It
 * is never counted. Green: committed as {@code <task>: contract violations}. Red (or unchanged, or rejected files): the
 * loop restores the tree to the task commit, and the work is left {@code stopped}; the build goes on.
 *
 * <p><b>Exit check:</b> every task of the phase ticked or superseded. Contract coverage of the phase's operations (all
 * operations in the last phase, N-17), read from the last green precheck on the phase's branch, is a failure only with
 * {@code checks.coverage.blocking: true} (O-35).
 */
public final class BuildStage implements StageHandler, AttemptOwner {

    /** The brief of a task attempt and of a violations attempt (section 8.12). */
    public static final String TEMPLATE = "build-task";
    /** The suffix of a report-mode violations work ID. */
    public static final String VIOLATIONS = "-violations";

    private final Engine engine;

    public BuildStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return Stages.PHASE_FIRST;
    }

    /**
     * Gives every phase of the plan an entry in the state's {@code phases} (id and title), so the lifecycle knows how
     * many phases there are (from stage 10 it moves to the next phase or to stage 11).
     */
    @Override
    public void prepare(StepContext ctx) {
        PlanDoc doc = plan(ctx.feature());
        if (doc == null) {
            return;
        }
        FeatureState s = ctx.state();
        if (doc.phases().stream().allMatch(p -> s.phaseById(p.id()) != null)) {
            return;
        }
        ctx.update(st -> {
            for (PlanDoc.Phase p : doc.phases()) {
                if (st.phaseById(p.id()) == null) {
                    FeatureState.Phase x = new FeatureState.Phase();
                    x.id = p.id();
                    x.title = p.title();
                    st.phases.add(x);
                }
            }
            st.phases.sort(Comparator.comparingInt(Branches::numberOf));
        });
    }

    @Override
    public Answer decide(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        int n = Math.max(1, s.phase);
        String phaseId = "P" + n;
        PlanDoc doc = plan(feature);
        if (doc == null) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "There is no plan to build.", "plan.md is missing ("
                    + engine.paths().rel(engine.paths().planMd(feature)) + "); the plan stage (6) writes it", null, List.of());
        }
        Optional<PlanDoc.Phase> phase = doc.phase(n);
        if (phase.isEmpty()) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "plan.md has no phase " + phaseId + ".", "the feature is at phase "
                    + phaseId + " but plan.md names no such phase; fix the plan with a revise run", null,
                    List.of("aisdlc plan revise --reason \"<why>\""));
        }
        if (!FeatureState.MODE_QUICK.equals(s.mode)) {
            Optional<Answer> branch = phaseBranch(ctx, s, n, phase.get().title());
            if (branch.isPresent()) {
                return branch.get();
            }
            s = ctx.state();
        }
        String violations = openViolations(s, phaseId);
        if (violations != null) {
            return ctx.attempts().next(ctx, spec(doc, taskOf(doc, violations), true));
        }
        PlanDoc.Task task = nextTask(phase.get(), s);
        if (task == null) {
            // slice 2, DD-30: a linked feature installs the phase's library locally, once, after its green precheck
            String installed = "";
            Optional<InstallStep.Ran> ran = new InstallStep(engine).afterPhase(ctx, phaseId);
            if (ran.isPresent() && ran.get().ok()) {
                installed = ran.get().line() + " ";
            } else if (ran.isPresent()) {
                ctx.warn(ran.get().line());
            }
            return ctx.done("Phase " + phaseId + " is built: every task is ticked or superseded. " + installed
                    + ctx.nextHint());
        }
        // slice 2, DD-30: a task whose Needs is not met waits for the developer (a linked feature first)
        Optional<Answer> waits = new NeedsCheck(engine).waiting(ctx, s, task);
        if (waits.isPresent()) {
            return waits.get();
        }
        if (task.isContractSetup()) {
            Answer a = contractSetup(ctx, task);
            return a != null ? a : decide(ctx);
        }
        return ctx.attempts().next(ctx, spec(doc, task, false));
    }

    @Override
    public AttemptLoop.WorkSpec workSpec(StepContext ctx, String workId) {
        PlanDoc doc = plan(ctx.feature());
        if (doc == null) {
            throw AisdlcException.checkFailed("plan.md is missing; work " + workId + " cannot be checked");
        }
        boolean v = workId.endsWith(VIOLATIONS);
        return spec(doc, taskOf(doc, v ? workId.substring(0, workId.length() - VIOLATIONS.length()) : workId), v);
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        PlanDoc doc = plan(feature);
        if (doc == null) {
            return List.of("plan.md is missing");
        }
        int n = Math.max(1, s.phase);
        Optional<PlanDoc.Phase> phase = doc.phase(n);
        if (phase.isEmpty()) {
            return List.of("plan.md has no phase P" + n);
        }
        List<String> out = new ArrayList<>();
        for (PlanDoc.Task t : phase.get().tasks()) {
            if (!t.isClosed()) {
                out.add("task " + t.id() + " is not ticked: " + t.title());
            }
        }
        for (String t : CheckboxCheck.unrecordedTicks(doc, s)) {
            out.add("task " + t + " is ticked, but the jar did not tick it; only the jar ticks a task, when it commits it");
        }
        Config cfg = engine.config();
        if (cfg.getBool("checks.coverage.blocking", false) && !"off".equals(EffectiveContract.modeOf(cfg))) {
            out.addAll(coverageGaps(feature, s, doc, phase.get()));
        }
        return out;
    }

    // ---- the phase branch ----

    private Optional<Answer> phaseBranch(StepContext ctx, FeatureState s, int n, String title) {
        String feature = ctx.feature();
        String prefix = ctx.config().getString("branches.prefix", "aisdlc");
        String branch = Paths.phaseBranch(prefix, feature, n);
        Git git = engine.git();
        FeatureState.Phase p = s.phaseById("P" + n);
        if (git.branchExists(branch)) {
            boolean recorded = p != null && branch.equals(p.branch) && p.base != null && p.baseCommit != null;
            if (!recorded && branch.equals(git.currentBranch())) {
                Branches.createPhaseBranch(git, engine.store(), prefix, feature, n, title);
            }
            return Optional.empty();
        }
        List<String> outside = git.changesOutside(List.of(ctx.featureRel(), Paths.CONTRACT_REL + "/"));
        if (!outside.isEmpty()) {
            String shown = String.join(", ", outside.subList(0, Math.min(5, outside.size())))
                    + (outside.size() > 5 ? " and " + (outside.size() - 5) + " more" : "");
            return Optional.of(ctx.human("commit-or-stash",
                    "git stash push --include-untracked   (or: git add -A && git commit -m \"<message>\")",
                    "The working tree has changes outside " + ctx.featureRel() + " (" + shown + "). Commit or stash them "
                            + "first; then the branch of phase P" + n + " is made."));
        }
        String base = n == 1 ? s.branches.get("plan") : Paths.phaseBranch(prefix, feature, n - 1);
        if (base == null || !git.branchExists(base)) {
            return Optional.of(ctx.stop(Answer.STOP_CHECK_FAILED, "The branch below phase P" + n + " is missing.",
                    "phase P" + n + " branches from " + (base == null ? "the plan branch, which the state does not record"
                    : base + ", which does not exist") + " (DD-10)", null, List.of()));
        }
        FeatureState.Phase made = Branches.createPhaseBranch(git, engine.store(), prefix, feature, n, title);
        ctx.record("phase.branch", AttemptLoop.detail("phase", "P" + n, "branch", made.branch, "base", made.base,
                "baseCommit", made.baseCommit));
        return Optional.empty();
    }

    // ---- the next task ----

    /** The redUntil task of this phase when it is open (N-19), else the first open task in plan order; null when none. */
    static PlanDoc.Task nextTask(PlanDoc.Phase phase, FeatureState s) {
        String red = s.contract != null && s.contract.redUntil != null ? s.contract.redUntil.task : null;
        if (red != null) {
            for (PlanDoc.Task t : phase.tasks()) {
                if (t.id().equals(red) && !t.isClosed()) {
                    return t;
                }
            }
        }
        for (PlanDoc.Task t : phase.tasks()) {
            if (!t.isClosed()) {
                return t;
            }
        }
        return null;
    }

    private static String openViolations(FeatureState s, String phaseId) {
        for (Map.Entry<String, FeatureState.Work> e : s.work.entrySet()) {
            FeatureState.Work w = e.getValue();
            if ("violations".equals(w.kind) && phaseId.equals(w.phase) && "open".equals(w.status)) {
                return e.getKey().substring(0, e.getKey().length() - VIOLATIONS.length());
            }
        }
        return null;
    }

    // ---- the contract-test setup (O-7) ----

    /** Null when the setup was committed and the stage goes on; else the answer that ends the call. */
    private Answer contractSetup(StepContext ctx, PlanDoc.Task task) {
        String feature = ctx.feature();
        String id = task.id();
        FeatureState s = ctx.state();
        FeatureState.Work w = s.work.get(id);
        Git git = engine.git();
        String head = git.headCommit();
        if (w != null && !"open".equals(w.status)) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "Work " + id + " is " + w.status + ", but plan.md does not tick it.",
                    "the state and plan.md disagree about " + id + "; aisdlc check state shows the difference", id, List.of());
        }
        boolean resuming = w != null && head != null && head.equals(w.startCommit);
        if (resuming) {
            String expected = ctx.expectedBranch();
            if (expected != null && !expected.equals(git.currentBranch())) {
                return ctx.human("switch-branch", "git switch " + expected, "You are on branch " + git.currentBranch()
                        + ", but this feature works on " + expected + ". Switch first.");
            }
        } else {
            Optional<Answer> pre = ctx.checkBeforeAgent();
            if (pre.isPresent()) {
                return pre.get();
            }
        }
        if ("off".equals(EffectiveContract.modeOf(ctx.config()))) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "Task " + id + " generates the contract-test setup, but contract tests "
                    + "are off.", "contract.tests is off, so there is no setup to generate (DD-22). Revise the plan, or "
                    + "tick the task by hand after a green precheck.", id,
                    List.of("aisdlc plan revise --reason \"<why>\"", "aisdlc task done " + id + " --by-hand"));
        }
        ctx.update(st -> {
            FeatureState.Work x = st.work.get(id);
            if (x == null) {
                x = new FeatureState.Work();
                x.kind = "contract-setup";
                x.phase = "P" + task.phase();
                x.status = "open";
                st.work.put(id, x);
            }
            x.startCommit = head;
        });
        ContractSetup.Result generated;
        try {
            generated = new ContractSetup(engine.root(), engine.clock(), ctx.config(), engine.locations()).generate(null);
        } catch (AisdlcException e) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "The contract-test setup of " + id + " could not be generated.",
                    e.getMessage(), id, List.of("aisdlc contract setup --module <service folder>",
                            "aisdlc task done " + id + " --by-hand"));
        }
        ctx.record("contract-setup.generated", AttemptLoop.detail("task", id, "module", generated.module(), "package",
                generated.testPackage(), "mode", generated.mode(), "dependencyAdded", generated.dependencyAdded()));
        CheckRunner.CheckResult c = precheck(ctx, id, head);
        if (c == null || c.isPending()) {
            return ctx.human("run-precheck", "aisdlc precheck" + ctx.featureFlag(), "The precheck runs outside the step "
                    + "here (precheck.inStep is false). Run it in a terminal; then type the skill again: a green result "
                    + "commits the generated contract-test setup of " + id + ".");
        }
        if (c.isInfrastructure()) {
            return ctx.stop(Answer.STOP_INFRASTRUCTURE, "The precheck of the generated contract-test setup failed before it "
                    + "could judge it (" + c.failureKind() + ").", Briefs.oneLine(c.summary()) + ". Fix the cause (for "
                    + "example the Maven mirror or the JDK), then run `aisdlc step` again.", id,
                    List.of("aisdlc step", "aisdlc task reset " + id));
        }
        if (!TaskCommits.acceptable(c, ctx.state())) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "The generated contract-test setup of " + id + " is red ("
                    + c.id() + (c.failureKind() == null ? "" : ", " + c.failureKind()) + ").", Briefs.oneLine(c.summary())
                    + ". The generated files stay in the tree: fix them by hand and run `aisdlc step` again, or drop them "
                    + "with `aisdlc task reset " + id + "`.", id,
                    List.of("aisdlc step", "aisdlc task reset " + id, "aisdlc task done " + id + " --by-hand"));
        }
        new TaskCommits(ctx.registry()).setupDone(feature, id, c);
        return null;
    }

    /** The uncounted precheck of the generated setup, with the {@code mechanical} marker set around it. */
    private CheckRunner.CheckResult precheck(StepContext ctx, String workId, String start) {
        String hash = ctx.trees().hash(ctx.feature());
        ctx.update(st -> {
            FeatureState.Mechanical m = new FeatureState.Mechanical();
            m.kind = "precheck";
            m.startedAt = engine.clock().iso();
            m.pid = ProcessHandle.current().pid();
            st.mechanical = m;
        });
        try {
            return ctx.registry().checkRunner().run(new CheckRunner.CheckRequest(ctx.feature(), workId, 0, null, start, hash,
                    false));
        } finally {
            ctx.update(st -> st.mechanical = null);
        }
    }

    // ---- the work spec ----

    private AttemptLoop.WorkSpec spec(PlanDoc doc, PlanDoc.Task task, boolean violations) {
        return new TaskWork(doc, task, violations);
    }

    private static PlanDoc.Task taskOf(PlanDoc doc, String taskId) {
        return doc.task(taskId).orElseThrow(() -> AisdlcException.checkFailed("plan.md has no task " + taskId
                + " any more; a human can drop its attempt with: aisdlc task reset " + taskId));
    }

    /** A task attempt, or the report-mode violations attempt after the task's commit. */
    private final class TaskWork implements AttemptLoop.WorkSpec {

        private final PlanDoc doc;
        private final PlanDoc.Task task;
        private final boolean violations;

        TaskWork(PlanDoc doc, PlanDoc.Task task, boolean violations) {
            this.doc = doc;
            this.task = task;
            this.violations = violations;
        }

        @Override
        public String id() {
            return violations ? task.id() + VIOLATIONS : task.id();
        }

        @Override
        public String kind() {
            return violations ? "violations" : "task";
        }

        @Override
        public String phase() {
            return "P" + task.phase();
        }

        @Override
        public String owner() {
            return key();
        }

        @Override
        public String briefTemplate() {
            return TEMPLATE;
        }

        @Override
        public List<String> files() {
            return task.files();
        }

        /** The task's {@code Tests} (WP41); none for the violations attempt, which the task's commit already checked. */
        @Override
        public List<String> tests() {
            return violations || task.isContractSetup() ? List.of() : task.tests();
        }

        @Override
        public boolean counted() {
            return !violations;
        }

        @Override
        public Answer.Progress progress(StepContext ctx) {
            PlanDoc.Phase p = doc.phase(task.phase()).orElse(null);
            if (p == null) {
                return null;
            }
            int total = 0;
            int done = 0;
            for (PlanDoc.Task t : p.tasks()) {
                if (!t.isSuperseded()) {
                    total++;
                    if (t.ticked()) {
                        done++;
                    }
                }
            }
            return new Answer.Progress(phase(), done, total);
        }

        @Override
        public String message(AttemptLoop.AttemptInfo info) {
            if (violations) {
                return "Run the " + info.agent() + " agent on the brief: the contract violations of " + task.id()
                        + " (one extra attempt, not counted).";
            }
            return AttemptLoop.WorkSpec.super.message(info);
        }

        @Override
        public List<String> infrastructureOptions() {
            return List.of("aisdlc task reset " + id());
        }

        @Override
        public Map<String, String> briefValues(StepContext ctx, AttemptLoop.AttemptInfo info) {
            String v = "none";
            if (violations) {
                List<TaskCommits.Violation> list = taskViolations(ctx, task);
                v = list.isEmpty() ? "none" : Briefs.bullets(list.stream().map(TaskCommits.Violation::line).toList());
            }
            Map<String, String> values = values(ctx, doc, task, v);
            // slice 2, DD-28: the task's skills, from the jar's own result (rule matches, Uses, requires, less waivers)
            values.putAll(new KnowledgeBriefs(engine).build(ctx.feature(), task));
            return values;
        }

        @Override
        public Optional<Answer> onGreen(StepContext ctx, AttemptLoop.Outcome o) {
            TaskCommits commits = new TaskCommits(ctx.registry());
            if (violations) {
                commits.violationsDone(ctx.feature(), task.id(), o);
                return Optional.empty();
            }
            TaskCommits.Done d = commits.agentDone(ctx.feature(), task.id(), o);
            gapCheck(ctx, task, o, d);
            openViolationsAttempt(ctx, task, d);
            return Optional.empty();
        }

        @Override
        public Optional<Answer> onRed(StepContext ctx, AttemptLoop.Outcome o) {
            if (violations) {
                String id = id();
                ctx.update(st -> {
                    FeatureState.Work x = st.work.get(id);
                    if (x != null && "open".equals(x.status)) {
                        x.status = "stopped";
                        st.record(engine.clock(), "violations.left", AttemptLoop.detail("work", id, "result", o.result(),
                                "ref", o.ref()));
                    }
                });
            }
            return Optional.empty();
        }
    }

    // ---- layer 4 of the knowledge base (DD-28): the gap check on the task's committed diff ----

    /** Matches the skills' file and code rules against the task's commit; a gap only warns, so a problem is recorded. */
    private void gapCheck(StepContext ctx, PlanDoc.Task task, AttemptLoop.Outcome o, TaskCommits.Done d) {
        try {
            new GapCheck(engine).check(ctx.feature(), task.id(), o.startCommit(), d.commit());
        } catch (RuntimeException e) {
            ctx.record("knowledge.gap-check-failed", AttemptLoop.detail("task", task.id(), "why", e.getMessage()));
        }
    }

    // ---- report mode (N-22, O-28) ----

    /** After a task's commit in report mode: opens {@code <task>-violations} when its precheck has violations on its operations. */
    private void openViolationsAttempt(StepContext ctx, PlanDoc.Task task, TaskCommits.Done done) {
        if (!"report".equals(EffectiveContract.modeOf(ctx.config()))) {
            return;
        }
        List<TaskCommits.Violation> list = taskViolations(ctx, task);
        if (list.isEmpty()) {
            return;
        }
        String id = task.id() + VIOLATIONS;
        ctx.update(st -> {
            if (st.work.containsKey(id)) {
                return;
            }
            FeatureState.Work x = new FeatureState.Work();
            x.kind = "violations";
            x.phase = "P" + task.phase();
            x.status = "open";
            x.startCommit = done.commit();
            st.work.put(id, x);
            st.record(engine.clock(), "violations.opened", AttemptLoop.detail("work", id, "task", task.id(), "violations",
                    list.size(), "commit", done.commit()));
        });
    }

    /** The contract violations of the task's green precheck that fall on the task's own operations. */
    private List<TaskCommits.Violation> taskViolations(StepContext ctx, PlanDoc.Task task) {
        FeatureState s = ctx.state();
        FeatureState.Work w = s.work.get(task.id());
        String precheck = null;
        if (w != null) {
            for (FeatureState.Attempt a : w.attempts) {
                if ("green".equals(a.result) && a.precheck != null) {
                    precheck = a.precheck;
                }
            }
        }
        if (precheck == null || !(ctx.registry().checkRunner() instanceof TaskCommits.Prechecks p)) {
            return List.of();
        }
        Set<String> labels = operationLabels(ctx.feature(), s, task.operations());
        return p.violations(ctx.feature(), precheck).stream().filter(v -> labels.contains(v.operation())).toList();
    }

    /**
     * The {@code METHOD /path} labels of a task's {@code Operations} entries: an entry in that form as it is, an
     * operationId through the effective contract (the pinned one when there is none).
     */
    Set<String> operationLabels(String feature, FeatureState s, List<String> entries) {
        Set<String> names = new LinkedHashSet<>();
        for (String e : entries) {
            names.add(normalize(e));
        }
        Set<String> labels = new LinkedHashSet<>();
        for (String n : names) {
            if (n.contains(" /")) {
                labels.add(n);
            }
        }
        Path contract = contractFile(s);
        if (contract != null) {
            try {
                for (ContractOperations.Operation op : ContractOperations.read(contract)) {
                    if (op.namedBy(names)) {
                        labels.add(op.methodPath());
                    }
                }
            } catch (AisdlcException e) {
                // an unreadable contract names nothing more
            }
        }
        return labels;
    }

    private Path contractFile(FeatureState s) {
        if (s.contract == null || s.contract.name == null) {
            return null;
        }
        Path effective = engine.paths().effectiveContract(s.contract.name);
        if (Files.isRegularFile(effective)) {
            return effective;
        }
        Path pinned = engine.paths().contractFile(s.contract.name);
        return Files.isRegularFile(pinned) ? pinned : null;
    }

    static String normalize(String entry) {
        String e = entry.strip();
        int sp = e.indexOf(' ');
        if (sp > 0 && e.substring(sp).strip().startsWith("/")) {
            return e.substring(0, sp).toUpperCase(Locale.ROOT) + " " + e.substring(sp).strip();
        }
        return e;
    }

    // ---- coverage (N-17) ----

    /** True for a failure of the exit check that is a coverage gap (listed only with checks.coverage.blocking: true). */
    static boolean isCoverageFailure(String failure) {
        return failure != null && failure.startsWith("contract coverage: ");
    }

    private List<String> coverageGaps(String feature, FeatureState s, PlanDoc doc, PlanDoc.Phase phase) {
        String branch = StepContext.expectedBranch(engine, s);
        PrecheckResult last = null;
        for (PrecheckResult r : new BuildStore(engine.paths()).recentPrechecks(feature, 50)) {
            if (r.green() && (branch == null || branch.equals(r.branch))) {
                last = r;
                break;
            }
        }
        if (last == null) {
            return List.of("contract coverage: no green precheck on " + branch + " to read the coverage from");
        }
        boolean lastPhase = phase.number() >= doc.phases().size();
        Set<String> labels = null;
        if (!lastPhase) {
            List<String> ops = new ArrayList<>();
            phase.tasks().forEach(t -> ops.addAll(t.operations()));
            labels = operationLabels(feature, s, ops);
        }
        List<String> out = new ArrayList<>();
        for (String op : last.contract.uncoveredOperations) {
            if (labels == null || labels.contains(op)) {
                out.add("contract coverage: no contract test calls " + op + " (" + last.id + ")");
            }
        }
        for (String r : last.contract.uncoveredResponses) {
            int cut = r.lastIndexOf(' ');
            String op = cut > 0 ? r.substring(0, cut) : r;
            if (labels == null || labels.contains(op)) {
                out.add("contract coverage: no contract test gets the response " + r + " (" + last.id + ")");
            }
        }
        return out;
    }

    // ---- the brief (section 8.12) ----

    private Map<String, String> values(StepContext ctx, PlanDoc doc, PlanDoc.Task task, String violations) {
        FeatureState s = ctx.state();
        ClarificationsDoc clar = clarifications(ctx.feature());
        Map<String, String> v = new LinkedHashMap<>();
        v.put("task", task.id());
        v.put("taskBlock", block(doc, task));
        v.put("files", String.join(", ", task.files()));
        v.put("requirements", requirements(s, clar, task));
        v.put("reliesOn", reliesOn(clar, task));
        v.put("operations", listOrNone(task.operations()));
        v.put("tests", listOrNone(task.tests()));
        v.put("contractTests", EffectiveContract.modeOf(ctx.config()));
        v.put("violations", violations);
        v.put("redUntil", redUntil(s, task));
        String branch = ctx.expectedBranch();
        v.put("branch", branch == null ? engine.git().currentBranch() : branch);
        return v;
    }

    /** The task's lines as the plan holds them. */
    static String block(PlanDoc doc, PlanDoc.Task task) {
        List<String> lines = new ArrayList<>();
        for (int i = task.line(); i <= task.endLine() && i < doc.rawLines().size(); i++) {
            String l = doc.rawLines().get(i);
            lines.add(l.endsWith("\r") ? l.substring(0, l.length() - 1) : l);
        }
        return String.join("\n", lines);
    }

    private static String requirements(FeatureState s, ClarificationsDoc clar, PlanDoc.Task task) {
        List<String> lines = new ArrayList<>();
        for (String id : task.requirements()) {
            String text = null;
            if (clar != null) {
                for (ClarificationsDoc.Requirement r : clar.requirements()) {
                    if (r.id().equals(id)) {
                        text = r.text();
                    }
                }
            }
            if (text == null && id.startsWith("QR-") && s.quick != null) {
                text = s.quick.description;
            }
            lines.add(id + (text == null || text.isBlank() ? "" : ": " + Briefs.oneLine(text)));
        }
        return lines.isEmpty() ? "none" : String.join("; ", lines);
    }

    private static String reliesOn(ClarificationsDoc clar, PlanDoc.Task task) {
        List<String> lines = new ArrayList<>();
        for (String id : task.reliesOn()) {
            ClarificationsDoc.Item item = null;
            if (clar != null) {
                for (ClarificationsDoc.Item x : clar.items()) {
                    if (x.id().equals(id)) {
                        item = x;
                    }
                }
            }
            if (item == null) {
                lines.add(id + ": (not found in clarifications.md)");
                continue;
            }
            StringBuilder sb = new StringBuilder(id).append(" (").append(item.section()).append("): ").append(item.title());
            for (Map.Entry<String, String> k : item.keys().entrySet()) {
                String key = k.getKey().isEmpty() ? k.getKey()
                        : Character.toUpperCase(k.getKey().charAt(0)) + k.getKey().substring(1);
                sb.append("\n  - ").append(key).append(": ").append(Briefs.oneLine(k.getValue()));
            }
            lines.add(sb.toString());
        }
        return lines.isEmpty() ? "none" : Briefs.bullets(lines);
    }

    private static String redUntil(FeatureState s, PlanDoc.Task task) {
        if (s.contract == null || s.contract.redUntil == null || !task.id().equals(s.contract.redUntil.task)) {
            return "none";
        }
        FeatureState.RedUntil r = s.contract.redUntil;
        return "The contract changed" + (r.reason == null ? "" : " (" + r.reason + ")") + (r.since == null ? ""
                : ", since " + r.since) + ". The contract tests are red until " + task.id() + " is done.";
    }

    private static String listOrNone(List<String> items) {
        return items.isEmpty() ? "none" : String.join(", ", items);
    }

    // ---- files ----

    private PlanDoc plan(String feature) {
        Path f = engine.paths().planMd(feature);
        return Files.isRegularFile(f) ? PlanDoc.read(f) : null;
    }

    private ClarificationsDoc clarifications(String feature) {
        Path f = engine.paths().clarificationsMd(feature);
        return Files.isRegularFile(f) ? ClarificationsDoc.parse(TextFiles.read(f)) : null;
    }
}
