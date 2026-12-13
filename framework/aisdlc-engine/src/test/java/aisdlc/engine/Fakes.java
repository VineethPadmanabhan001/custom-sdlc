package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** Fake handlers, interceptors and check runners for the dispatcher and the attempt loop. */
public final class Fakes {

    private Fakes() {
    }

    /** A precheck that answers from a queue, records what it was asked, and sees the mechanical marker. */
    public static final class Checks implements CheckRunner {
        public final Deque<Function<CheckRequest, CheckResult>> queue = new ArrayDeque<>();
        public final List<CheckRequest> requests = new ArrayList<>();
        public final Map<String, CheckResult> results = new LinkedHashMap<>();
        public final List<Boolean> markerSeen = new ArrayList<>();
        public Engine engine;
        public String feature;
        public int next = 1;

        public Checks then(Function<CheckRequest, CheckResult> f) {
            queue.add(f);
            return this;
        }

        public Checks green() {
            return then(r -> CheckResult.green(id(), r.treeHash()));
        }

        public Checks red(String summary) {
            return then(r -> CheckResult.red(id(), r.treeHash(), "test", summary, "[ERROR] " + summary + "\nexpected 200"));
        }

        public Checks infrastructure() {
            return then(r -> CheckResult.infrastructure(id(), r.treeHash(), "dependency", "Could not resolve dependencies"));
        }

        public Checks unaccepted(String... tests) {
            return then(r -> CheckResult.unaccepted(id(), r.treeHash(),
                    java.util.Arrays.stream(tests).map(t -> new Unaccepted("skipped", t)).toList()));
        }

        public Checks pending() {
            return then(r -> CheckResult.pending());
        }

        private String id() {
            return String.format("PC-%04d", next++);
        }

        @Override
        public CheckResult run(CheckRequest request) {
            requests.add(request);
            if (engine != null) {
                markerSeen.add(engine.store().read(request.feature()).mechanical != null);
            }
            if (queue.isEmpty()) {
                throw new AssertionError("no precheck result queued for " + request);
            }
            CheckResult r = queue.poll().apply(request);
            if (r.id() != null) {
                results.put(r.id(), r);
            }
            return r;
        }

        @Override
        public Optional<CheckResult> find(String feature, String precheckId) {
            return Optional.ofNullable(results.get(precheckId));
        }
    }

    /** A stage handler that answers what the test says and records the calls it gets. */
    public static class Handler implements StageHandler {
        public final int stage;
        public Function<StepContext, Answer> decide;
        public final List<String> calls = new ArrayList<>();
        public final List<AfterReport> reports = new ArrayList<>();
        public String problem;
        public List<String> exitFailures = List.of();

        public Handler(int stage) {
            this.stage = stage;
            this.decide = ctx -> ctx.done("fake stage " + stage + " is done");
        }

        @Override
        public int stage() {
            return stage;
        }

        @Override
        public void prepare(StepContext ctx) {
            calls.add("prepare");
        }

        @Override
        public Answer decide(StepContext ctx) {
            calls.add("decide");
            return decide.apply(ctx);
        }

        @Override
        public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
            calls.add("afterAgent:" + step.id());
            reports.add(report);
            return problem;
        }

        @Override
        public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
            calls.add("afterChoice:" + report.choice());
            reports.add(report);
        }

        @Override
        public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
            calls.add("onAbandon:" + adopt);
        }

        @Override
        public List<String> exitCheck(String feature, FeatureState s) {
            return exitFailures;
        }
    }

    /** An interceptor that answers when told to. */
    public static final class Interceptor implements StepInterceptor {
        public final String key;
        public Function<StepContext, Optional<Answer>> before = ctx -> Optional.empty();
        public int calls;

        public Interceptor(String key) {
            this.key = key;
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public Optional<Answer> before(StepContext ctx) {
            calls++;
            return before.apply(ctx);
        }
    }

    /**
     * Stage 8 with one task, {@code P1-T1}, built through the attempt loop. Its green commit does what {@code task done}
     * does in short: commit everything and mark the work done.
     */
    public static final class Build extends Handler implements AttemptOwner {
        public String workId = "P1-T1";
        public String kind = "task";
        public List<String> files = List.of("src/main/**");
        public boolean counted = true;
        public final List<AttemptLoop.Outcome> greens = new ArrayList<>();
        public final List<AttemptLoop.Outcome> reds = new ArrayList<>();
        public final List<AttemptLoop.AttemptInfo> infos = new ArrayList<>();
        public final Engine engine;

        public Build(Engine engine) {
            super(8);
            this.engine = engine;
            this.decide = ctx -> {
                FeatureState.Work w = ctx.state().work.get(workId);
                if (w != null && "done".equals(w.status)) {
                    return ctx.done("Phase P1 is built.");
                }
                return ctx.attempts().next(ctx, spec());
            };
        }

        @Override
        public AttemptLoop.WorkSpec workSpec(StepContext ctx, String id) {
            return spec();
        }

        public AttemptLoop.WorkSpec spec() {
            Build self = this;
            return new AttemptLoop.WorkSpec() {
                @Override
                public String id() {
                    return workId;
                }

                @Override
                public String kind() {
                    return kind;
                }

                @Override
                public String phase() {
                    return "P1";
                }

                @Override
                public String owner() {
                    return self.key();
                }

                @Override
                public String briefTemplate() {
                    return "fake-task";
                }

                @Override
                public Map<String, String> briefValues(StepContext ctx, AttemptLoop.AttemptInfo info) {
                    infos.add(info);
                    return Map.of("task", workId);
                }

                @Override
                public List<String> files() {
                    return files;
                }

                @Override
                public boolean counted() {
                    return counted;
                }

                @Override
                public Answer.Progress progress(StepContext ctx) {
                    return new Answer.Progress("P1", 0, 1);
                }

                @Override
                public Optional<Answer> onGreen(StepContext ctx, AttemptLoop.Outcome o) {
                    greens.add(o);
                    engine.git().run("add", "-A", "--", ".", ":(exclude)docs/aisdlc");
                    String sha = engine.git().commit(workId + ": fake task");
                    ctx.update(st -> {
                        FeatureState.Work w = st.work.get(workId);
                        w.status = "done";
                        w.commit = sha;
                        w.finishedBy = o.agent();
                    });
                    return Optional.empty();
                }

                @Override
                public Optional<Answer> onRed(StepContext ctx, AttemptLoop.Outcome o) {
                    reds.add(o);
                    return Optional.empty();
                }
            };
        }
    }

    /** The brief template the fake build uses, at the repo level of the templates. */
    public static final String TASK_TEMPLATE = "{{instructions}}\n\n# Task {{task}} of {{feature}} in {{featureDir}}\n\n"
            + "Attempt {{attempt}} of {{maxAttempts}}.\n\n## Previous attempt\n\n{{previousAttempt}}\n";

    public static void writeTaskTemplate(TestEnv env) {
        TextFiles.write(env.root.resolve(".aisdlc/templates/briefs/fake-task.md"), TASK_TEMPLATE);
        env.git.add(".aisdlc/templates/briefs/fake-task.md");
        env.git.commit("fake task template");
    }
}
