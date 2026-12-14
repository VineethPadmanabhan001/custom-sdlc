package aisdlc.engine;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckResult;
import aisdlc.build.TestRunResult;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * A feature at stage 9 of phase P1 for the review tests: a temp repo on the phase branch with one code commit, a plan,
 * a clarifications file, a fake precheck, a fake {@code aisdlc test}, and an engine whose stage 9 is the real
 * {@link ReviewStage}.
 */
public final class ReviewFixture {

    public static final String P1 = "aisdlc/order-status/p1";
    public static final String APP = "src/main/java/App.java";

    public static final String PLAN = """
            # Plan: order-status

            ## Approach

            - Chosen: A, because it is the plain one.

            ## Phases

            ### P1: Contract tests and the order lookup

            - [x] P1-T1: Status of a known order
              - Files: src/main/**
              - Requirements: FR-01
              - Relies on: C-001
              - Operations: getOrderStatus
              - Tests: OrderStatusContractTest

            - [x] P1-T2: Status of an unknown order
              - Files: src/main/**
              - Requirements: FR-02
              - Relies on: none
              - Tests: OrderStatusContractTest#unknownOrder

            ## Deviations

            | Deviation | Side | Handling | Tasks |
            |---|---|---|---|

            ## Risks

            - None.

            ## Deferred and waived

            | Item | Status | Reason | Agreed by |
            |---|---|---|---|

            ## Revision log

            None.
            """;

    public static final String CLARIFICATIONS = """
            # Clarifications: order-status

            ## Clarifications

            ### C-001: Known orders
            - Decision: a known order returns its status.

            ## Corrections to the design

            None.

            ## Deviations from the contract

            None.

            ## Assumptions

            ### A-001: Orders are never deleted
            - Question: GQ-001

            ## Deferred

            None.

            ## Requirements

            - FR-01: Return the status of a known order.
            - FR-02: Answer 404 for an unknown order.
            """;

    /** A fake {@code aisdlc test} for the jar's re-runs: answers from a queue and keeps the calls. */
    public static final class FakeTests implements ReviewStage.TestRunner {
        public final Deque<String> results = new ArrayDeque<>();
        public final List<String> calls = new ArrayList<>();
        public int next = 100;

        public FakeTests green() {
            results.add("green");
            return this;
        }

        public FakeTests red() {
            results.add("red");
            return this;
        }

        @Override
        public TestRunResult run(String feature, String selector, String work, String step) {
            calls.add(selector + "|" + work);
            TestRunResult r = new TestRunResult();
            r.id = "T-" + (next++);
            r.selector = selector;
            r.work = work;
            r.step = step;
            r.result = results.isEmpty() ? "green" : results.poll();
            return r;
        }
    }

    public final TestEnv env;
    public final Fakes.Checks checks = new Fakes.Checks();
    public final FakeTests tests = new FakeTests();
    public final StepEngine steps;
    public final ReviewRecorder recorder;
    public final String baseCommit;

    public ReviewFixture(Path tmp) throws IOException {
        this(tmp, "");
    }

    public ReviewFixture(Path tmp, String configYaml) throws IOException {
        env = new TestEnv(tmp);
        env.start();
        if (!configYaml.isBlank()) {
            env.config(configYaml);
        }
        baseCommit = env.git.headCommit();
        env.git.createAndCheckout(P1, null);
        TextFiles.write(env.root.resolve(APP), "class App { }\n");
        env.git.add(APP);
        String code = env.git.commit("P1-T1: code");
        TextFiles.write(env.featureDir().resolve("plan.md"), PLAN);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), CLARIFICATIONS);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 9;
            s.phase = 1;
            for (String task : java.util.List.of("P1-T1", "P1-T2")) {
                // the plan's ticks, as the jar records them when it commits a task (A5: a tick needs its record)
                FeatureState.Work w = new FeatureState.Work();
                w.kind = "task";
                w.phase = "P1";
                w.status = "done";
                w.commit = code;
                w.finishedBy = "aisdlc:builder";
                s.work.put(task, w);
            }
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = "P1";
            p.title = "Contract tests and the order lookup";
            p.branch = P1;
            p.base = "aisdlc/order-status/plan";
            p.baseCommit = baseCommit;
            s.phases.add(p);
        });
        checks.engine = env.engine;
        steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(new ReviewStage(env.engine, tests))
                .withCheckRunner(checks));
        recorder = new ReviewRecorder(env.engine);
    }

    public Answer step() {
        return steps.step(TestEnv.FEATURE, "cli", false);
    }

    public Answer after(Answer a) {
        return steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
    }

    public FeatureState state() {
        return env.state();
    }

    public ReviewFindings findings() {
        return ReviewFindings.read(env.engine.paths(), TestEnv.FEATURE, "P1");
    }

    public String brief(Answer a) {
        return TextFiles.read(env.briefFile(a));
    }

    /** Records a finding the way the reviewer does, proven by a reference. */
    public ReviewRecorder.Recorded ref(String severity, String title, String task) {
        return recorder.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding(severity, title, "detail of " + title, task, null,
                APP + ":1", "FR-01"));
    }

    /** Records a finding proven by a red test run on the current tree. */
    public ReviewRecorder.Recorded proven(String severity, String title, String selector) {
        String run = redRun(selector);
        return recorder.record(TestEnv.FEATURE, new ReviewRecorder.NewFinding(severity, title, "detail of " + title, "P1-T2", run,
                null, null));
    }

    /** Writes the result file of a red {@code aisdlc test} run on the tree as it is now; returns its ID. */
    public String redRun(String selector) {
        return run(selector, "red");
    }

    public String run(String selector, String result) {
        BuildStore store = new BuildStore(env.engine.paths());
        TestRunResult r = new TestRunResult();
        r.id = store.nextTestId(TestEnv.FEATURE);
        r.at = "2026-12-13T10:00:00Z";
        r.selector = selector;
        r.treeHash = new TreeState(env.root).hash(TestEnv.FEATURE);
        r.branch = P1;
        r.result = result;
        store.write(TestEnv.FEATURE, r);
        return r.id;
    }

    /** Writes the result file of a precheck on the tree as it is now. */
    public PrecheckResult precheck(String result) {
        BuildStore store = new BuildStore(env.engine.paths());
        PrecheckResult r = new PrecheckResult();
        r.id = store.nextPrecheckId(TestEnv.FEATURE);
        r.at = "2026-12-13T10:00:00Z";
        r.feature = TestEnv.FEATURE;
        r.treeHash = new TreeState(env.root).hash(TestEnv.FEATURE);
        r.result = result;
        store.write(r);
        return r;
    }

    /** The builder's change for a fix. */
    public void fixCode(String text) {
        TextFiles.write(env.root.resolve(APP), text);
    }

    public String lastCommitMessage() {
        return env.git.run("log", "-1", "--format=%B").out().strip();
    }
}
