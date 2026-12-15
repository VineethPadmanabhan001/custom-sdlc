package aisdlc.runner;

import aisdlc.copilot.AgentSession;
import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolCall;
import aisdlc.copilot.ToolDecision;
import aisdlc.copilot.ToolGate;
import aisdlc.copilot.TurnResult;
import aisdlc.core.AisdlcException;
import aisdlc.core.ConflictException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.engine.AfterReport;
import aisdlc.engine.Answer;
import aisdlc.engine.Engine;
import aisdlc.engine.HandOff;
import aisdlc.engine.Lifecycle;
import aisdlc.engine.OpenStepView;
import aisdlc.engine.StepEngine;
import aisdlc.engine.StepRegistry;
import aisdlc.guard.GuardState;
import aisdlc.questions.QuestionService;
import aisdlc.runner.activity.AgentView;
import aisdlc.runner.activity.BuildFeed;
import aisdlc.runner.activity.ItemView;
import aisdlc.runner.activity.PollScheduler;
import aisdlc.runner.activity.RunActivity;
import aisdlc.runner.activity.Subscription;
import aisdlc.watch.SessionFinder;
import com.fasterxml.jackson.databind.JsonNode;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.time.Instant;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The stage runner (DD-19; slice 1c, section 6): it carries out the step engine's answers in-process, with an SDK
 * session for each {@code agent} answer. Headless: the UI and the evals share it.
 *
 * <p><b>One per repo, one runner thread per repo</b> (6.1). The engine allows one open run per repo, so every
 * step-engine call and every agent turn of the repo runs on this runner's own thread, one at a time. The controller
 * methods ({@link #start}, {@link #answered}, {@link #choose}, {@link #retry}, {@link #resume}) only queue work and
 * return the view at once; {@link #stopAgent} aborts at once; {@link #abandon} and {@link #next} wait for their result.
 * {@link RunEvents} hear about every change on a second thread, in order. Headless callers wait with
 * {@link #awaitSettled}.
 *
 * <p><b>What each answer becomes</b> (6.2):
 * <ul>
 *   <li>{@code agent}: the token stays in this object's memory only. One session opens with the agent selected, the
 *       tier model and {@link HandOff#prompt}; {@code attachSession} records it; the turn runs to its end (timeout
 *       {@code ui.agentStep.timeoutMinutes}, else the lease); its usage line is written (section 11); an idle turn is
 *       reported with {@code AfterReport(null, null, reportedModel)}; any other end leaves the step open
 *       ({@code ENGINE_PROBLEM}, 6.5).</li>
 *   <li>{@code ask}: the {@link AskBroker} answers. {@code WAIT} parks the run ({@code WAITING_FOR_DEVELOPER}) until
 *       {@link #answered} or {@link #choose}.</li>
 *   <li>{@code human}, {@code stop}, {@code done}: the run ends; the permission policy drops the run's choices and tells
 *       the broker.</li>
 * </ul>
 *
 * <p><b>Tokens</b> (6.3) are never written, logged, shown or sent: views copy the answer without its token, every token
 * is registered with the run's {@link RunActivity} ({@code addSecret}, B-4), and log lines and reasons are masked as
 * well. After a restart, an open step this object does not hold shows {@code NEEDS_RESUME}; {@link #resume} re-issues it
 * ({@code StepEngine.reissue}, 6.4).
 */
public final class StageRunner implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(StageRunner.class.getName());
    private static final AtomicInteger NUMBER = new AtomicInteger();
    private static final int MAX_SECRETS = 1000;
    private static final String MASK = "***";

    private final Engine repo;
    private final StepRegistry registry;
    private final StepEngine steps;
    private final Supplier<CopilotEngine> engines;
    private final AskBroker asks;
    private final RunEvents events;
    private final RunnerSettings settings;
    private final SessionSpecs specs;
    private final GuardToolGate toolGate;
    private final PermissionPolicy policy;
    private final UsageRecorder usage;
    private final ApprovalLog approvals;
    private final BuildFeed builds;
    private final PollScheduler scheduler;
    private final long pid = ProcessHandle.current().pid();
    private final ExecutorService worker;
    private final ExecutorService dispatcher;
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private final Deque<String> secrets = new ConcurrentLinkedDeque<>();
    private final Object settle = new Object();
    private volatile Thread workerThread;
    private volatile boolean closed;

    /**
     * The runner of one repo, with the commands' registry ({@link StepRegistry#standard}).
     *
     * @param repo        the repo's engine ({@code UiEngines.forRepo}: the stable jar, O-75)
     * @param engine      gives the one Copilot engine of the process; it is started at the first agent step (5.3), and
     *                    again on <b>Retry</b> after its CLI exited
     * @param permissions decides the permission requests that reach the developer (7.2)
     * @param asks        answers {@code ask} answers (6.2)
     * @param events      hears about every change; {@link RunEvents#NONE} for none
     * @param settings    the machine's settings
     */
    public StageRunner(Engine repo, Supplier<CopilotEngine> engine, PermissionBroker permissions, AskBroker asks,
                       RunEvents events, RunnerSettings settings) {
        this(StepRegistry.standard(repo), engine, permissions, asks, events, settings);
    }

    /** As above, on a given registry (tests and the evals pass one with a fake or a real check runner). */
    public StageRunner(StepRegistry registry, Supplier<CopilotEngine> engine, PermissionBroker permissions,
                       AskBroker asks, RunEvents events, RunnerSettings settings) {
        this(registry, engine, permissions, asks, events, settings, PollScheduler.system());
    }

    StageRunner(StepRegistry registry, Supplier<CopilotEngine> engine, PermissionBroker permissions, AskBroker asks,
                RunEvents events, RunnerSettings settings, PollScheduler scheduler) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.repo = registry.engine();
        this.steps = new StepEngine(repo, registry);
        this.engines = Objects.requireNonNull(engine, "engine");
        this.asks = asks == null ? AskBroker.WAIT : asks;
        this.events = events == null ? RunEvents.NONE : events;
        this.settings = settings == null ? RunnerSettings.defaults() : settings;
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.specs = new SessionSpecs(repo, this.settings);
        this.toolGate = new GuardToolGate(repo.root(), repo.clock());
        this.policy = new PermissionPolicy(repo.root(), repo.clock(), Objects.requireNonNull(permissions, "permissions"),
                this::permissionSeen, () -> ReadRule.of(repo.config(), repo.git()));
        this.usage = new UsageRecorder(repo.paths());
        this.approvals = new ApprovalLog(repo.paths());
        this.builds = new BuildFeed(repo.root(), BuildFeed.DEFAULT_KEEP, repo.clock(), scheduler);
        int n = NUMBER.incrementAndGet();
        String name = repo.root().getFileName() == null ? "repo" : repo.root().getFileName().toString();
        this.worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "aisdlc-runner-" + n + "-" + name);
            t.setDaemon(true);
            workerThread = t;
            return t;
        });
        this.dispatcher = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "aisdlc-runner-events-" + n);
            t.setDaemon(true);
            return t;
        });
    }

    // ---- the per-feature state, in memory only ----

    /** A step this runner holds: its ID, its token, and the answer without the token. */
    private static final class Held {
        final String id;
        final String token;
        final Answer answer;
        volatile boolean turnDone;
        volatile String reportedModel;
        volatile String sessionId;

        Held(String id, String token, Answer answer) {
            this.id = id;
            this.token = token;
            this.answer = answer;
        }

        boolean agent() {
            return Answer.AGENT.equals(answer.kind);
        }

        boolean question() {
            return Answer.ASK.equals(answer.kind) && !answer.isChoice();
        }

        boolean choice() {
            return answer.isChoice();
        }

        String agentName() {
            return answer.agent == null ? null : SessionSpecs.qualified(answer.agent.name);
        }
    }

    /** One feature in this runner. */
    private final class Run {
        final String feature;
        final RunActivity activity;
        final AtomicInteger pending = new AtomicInteger();
        RunView view;
        int approvals;
        volatile Held held;
        volatile AgentSession session;
        volatile boolean batch;
        volatile boolean stopRequested;
        volatile boolean abandonRequested;
        volatile String lost;

        Run(String feature) {
            this.feature = feature;
            this.activity = new RunActivity(feature, settings.activityItems(), settings.activityOutputLines(),
                    repo.clock());
            for (String s : secrets) {
                activity.addSecret(s);
            }
            activity.subscribe(0, new RunActivity.Listener() {
                @Override
                public void item(ItemView item) {
                    emit(() -> events.item(feature, item));
                }

                @Override
                public void agents(List<AgentView> agents) {
                    emit(() -> events.agents(feature, agents));
                }
            });
        }

        synchronized RunView current() {
            return view;
        }

        boolean busy() {
            RunView v = current();
            return pending.get() > 0 || v != null && !v.settled();
        }
    }

    private Run run(String feature) {
        Feature.require(feature);
        return runs.computeIfAbsent(feature, Run::new);
    }

    // ---- controller calls ----

    /**
     * <b>Run</b>, <b>Continue</b>, <b>Check again</b>: asks the engine for the next step on the runner thread, then carries
     * out the answers (6.2) until one waits, ends the run, or fails. A held step is carried on (a parked ask is asked
     * again; a failed agent step runs again); an open step this runner does not hold shows {@code NEEDS_RESUME}.
     *
     * @param batch {@code step --batch} (stage 4); only the evals ask for it (6.2)
     * @return the view at once: {@code STEPPING}, or the current one when the run is already moving
     */
    public RunView start(String feature, boolean batch) {
        Run run = run(feature);
        queueIfSettled(run, heldAnswer(run), () -> {
            run.batch = batch;
            run.stopRequested = false;
        }, () -> driveFromStep(run));
        return current(run);
    }

    /**
     * The developer recorded the answer to the open question (the Q&A screen): the runner reports it with
     * {@code after}, then carries on. A step ID that is not the question this run waits for leaves everything as it
     * is, with a reason.
     */
    public RunView answered(String feature, String stepId) {
        Run run = run(feature);
        Held h = run.held;
        if (h == null || !h.id.equals(stepId) || !h.question()) {
            return note(feature, "step " + stepId + " is not the question this run waits for");
        }
        queueIfSettled(run, h.answer, null, () -> {
            if (run.held != h) {
                settleOn(run, "step " + stepId + " is no longer the open question");
                return;
            }
            drive(run, reportAsk(run, h, AfterReport.NONE));
        });
        return current(run);
    }

    /**
     * The developer's decision on a typed ask ({@code patch}, {@code files}, {@code tests}; 1b 8.1): reported with
     * {@code AfterReport(choice, text, null)}. No text file is needed in-process. A choice that is not offered, or one
     * that needs a text without it, is refused at once (the view keeps its status, with the reason).
     */
    public RunView choose(String feature, String stepId, String choice, String text) {
        Run run = run(feature);
        Held h = run.held;
        if (h == null || !h.id.equals(stepId) || !h.choice()) {
            return note(feature, "step " + stepId + " is not the decision this run waits for");
        }
        Answer.Choice c = h.answer.ask.choice(choice);
        if (c == null) {
            return note(feature, "'" + choice + "' is not a choice of step " + stepId);
        }
        if (c.needsText() && (text == null || text.isBlank())) {
            return note(feature, "the choice '" + c.value + "' needs a text");
        }
        String t = text == null || text.isBlank() ? null : text;
        queueIfSettled(run, h.answer, null, () -> {
            if (run.held != h) {
                settleOn(run, "step " + stepId + " is no longer the open decision");
                return;
            }
            drive(run, reportAsk(run, h, AfterReport.choice(c.value, t)));
        });
        return current(run);
    }

    /**
     * <b>Retry</b> (6.5): a new session for the same open agent step (the engine is started again if its CLI exited); a
     * turn that ended idle but whose report failed is reported again; a held ask is asked again. With nothing held, as
     * {@link #start}. An agent step's lease is renewed first; a step whose lease already ran out is not run again: the
     * run ends, and <b>Run</b> starts afresh (B2).
     */
    public RunView retry(String feature) {
        Run run = run(feature);
        queueIfSettled(run, heldAnswer(run), () -> run.stopRequested = false, () -> {
            Held h = run.held;
            if (h == null) {
                driveFromStep(run);
                return;
            }
            String gone = goneReason(run.feature, h);
            if (gone != null) {
                lostStep(run, gone);
                return;
            }
            if (h.agent() && h.turnDone) {
                String over = renew(run, h);
                drive(run, over != null ? lostStep(run, over) : report(run, h));
            } else if (h.agent()) {
                drive(run, runAgent(run, h, null));
            } else {
                drive(run, carryAsk(run, h));
            }
        });
        return current(run);
    }

    /**
     * <b>Resume</b> after a UI restart (6.4): {@code StepEngine.reissue} gives the open step a new token (the old one
     * stops working); an agent step's session is resumed with every option and {@code continuePendingWork}, and sent the
     * hand-off prompt again; if that fails, a new session opens for the same step and brief, and {@code step.session} is
     * recorded again. Then as 6.2. A held ask is asked again.
     */
    public RunView resume(String feature) {
        Run run = run(feature);
        queueIfSettled(run, current(run).answer(), () -> run.stopRequested = false, () -> {
            Answer a;
            try {
                a = withConflictRetry(() -> engineCall(run, () -> steps.reissue(feature, StepEngine.FRONT_UI, pid)));
            } catch (AisdlcException e) {
                resumeRefused(run, e);
                return;
            }
            Held h = hold(run, a);
            if (h.agent()) {
                String sdk = openSessionId(feature);
                rebuildActivity(run, h, sdk);
                drive(run, runAgent(run, h, sdk));
            } else {
                drive(run, carryAsk(run, h));
            }
        });
        return current(run);
    }

    /**
     * <b>Stop agent</b> (6.5): aborts the running turn at once. The step stays open; the view becomes
     * {@code ENGINE_PROBLEM} when the turn has ended, with <b>Retry</b> and <b>Abandon</b>.
     */
    public RunView stopAgent(String feature) {
        Run run = run(feature);
        AgentSession s = run.session;
        if (s == null) {
            return note(feature, "no agent is running for " + feature);
        }
        run.stopRequested = true;
        try {
            s.abort();
        } catch (RuntimeException e) {
            log(Level.WARNING, feature + ": the agent could not be stopped: " + firstLine(e));
        }
        return current(run);
    }

    /**
     * <b>Abandon</b> (a human button, behind its confirmation; N-20): {@code StepEngine.abandon}. A running agent is
     * aborted first. The run's permission choices are dropped. Waits for the engine's line.
     *
     * @param adopt <b>Keep its work</b>
     * @return the engine's line for people
     */
    public String abandon(String feature, boolean adopt) {
        Run run = run(feature);
        run.abandonRequested = true;
        AgentSession s = run.session;
        if (s != null) {
            try {
                s.abort();
            } catch (RuntimeException e) {
                // the abandon goes on
            }
        }
        try {
            return call(run, () -> {
                String line = withConflictRetry(() -> engineCall(run, () -> steps.abandon(feature, adopt)));
                run.held = null;
                policy.runEnded(feature);
                setView(run, RunView.Status.IDLE, null, null, null, line, null);
                return line;
            });
        } finally {
            run.abandonRequested = false;
        }
    }

    /**
     * <b>Next</b> (9.4, O-87): {@code state advance [--override <reason>]} on the runner thread, then, when the feature
     * moved, the next stage's run starts at once, as the CLI's {@code next} skill does. A failing exit check returns
     * {@code failed} with its failures (nothing changes) unless a reason is given; a blocking check returns
     * {@code blocked}.
     *
     * @throws AisdlcException (refused) while the feature's run is moving
     */
    public Lifecycle.Moved next(String feature, String overrideReason) {
        Run run = run(feature);
        CompletableFuture<Lifecycle.Moved> moved = new CompletableFuture<>();
        Runnable task = () -> {
            Lifecycle.Moved m;
            try {
                m = withConflictRetry(() -> new Lifecycle(repo, registry).advance(feature, overrideReason));
            } catch (Throwable t) {
                moved.completeExceptionally(t);
                return;
            }
            if (m.ok()) {
                run.stopRequested = false;
                setView(run, RunView.Status.STEPPING, null, null, null, null, null);
            }
            moved.complete(m); // the caller goes on; the run of the next stage goes on here
            if (m.ok()) {
                driveFromStep(run);
            }
        };
        if (Thread.currentThread() == workerThread) {
            task.run();
        } else {
            synchronized (run) {
                if (run.busy()) {
                    throw AisdlcException.refused("a step of " + feature + " is running; wait for it to settle, or "
                            + "stop it");
                }
                run.pending.incrementAndGet();
            }
            execute(run, task);
        }
        return get(moved);
    }

    /**
     * The feature's view (6.1). While the runner works on the feature, its view in memory; otherwise read from the
     * state: the CLI's open step or precheck gives {@code HELD_ELSEWHERE}, an open {@code ui} step this runner does not
     * hold {@code NEEDS_RESUME}, else {@code IDLE} with the last terminal answer. Reads only.
     */
    public RunView view(String feature) {
        Run run = run(feature);
        RunView mem = run.current();
        if (mem != null && run.busy()) {
            return mem;
        }
        return derived(run, mem);
    }

    /** The feature's live activity (10.2): one per feature for the life of this runner, so one sequence serves every stream. */
    public RunActivity activity(String feature) {
        return run(feature).activity;
    }

    /**
     * The repo's build lines (10.4): followed while the runner works (its step-engine calls and agent turns), and while
     * someone subscribes; the runner sends them as {@link RunEvents#build}.
     */
    public BuildFeed builds() {
        return builds;
    }

    /** The permission policy: the choices made for each run, and the requests that wait. */
    public PermissionPolicy permissions() {
        return policy;
    }

    /** The registry the runner's step engine uses; {@code new HumanActions(runner.registry(), maven)} shares it. */
    public StepRegistry registry() {
        return registry;
    }

    public Engine repo() {
        return repo;
    }

    /**
     * Waits until the feature's run has settled: nothing queued or running for it, and a
     * {@linkplain RunView.Status#settled() settled} status. Every event of the run has been delivered when it returns.
     * For headless callers (the evals, tests).
     *
     * @throws IllegalStateException when the run does not settle in time
     */
    public RunView awaitSettled(String feature, Duration timeout) {
        return await(feature, RunView::settled, timeout);
    }

    /**
     * Waits until nothing is queued or running for the feature and its view meets {@code until}; then every event has
     * been delivered.
     *
     * @throws IllegalStateException when that does not happen in time
     */
    public RunView await(String feature, Predicate<RunView> until, Duration timeout) {
        Run run = run(feature);
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            RunView v = view(feature);
            // a settled view counts only when nothing is queued for the feature (start() queues behind it)
            if (until.test(v) && (!v.settled() || run.pending.get() == 0)) {
                flushEvents();
                return v;
            }
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                throw new IllegalStateException("the run of " + feature + " did not reach the wanted state within "
                        + timeout + "; it is " + v.status() + (v.reason() == null ? "" : ": " + mask(v.reason())));
            }
            synchronized (settle) {
                try {
                    settle.wait(Math.max(1, Math.min(TimeUnit.NANOSECONDS.toMillis(left), 50)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted while waiting for the run of " + feature, e);
                }
            }
        }
    }

    /**
     * Stops the runner's threads once the current work is done. Running sessions are left as they are (8.6): the UI
     * closes the engine, which ends their turns, and the open step stays open for <b>Resume</b>.
     */
    @Override
    public void close() {
        closed = true;
        worker.shutdown();
        dispatcher.shutdown();
        builds.close();
    }

    // ---- driving (runner thread only) ----

    private void driveFromStep(Run run) {
        Answer a;
        try {
            a = withConflictRetry(() -> engineCall(run, () -> steps.step(run.feature, StepEngine.FRONT_UI, run.batch)));
        } catch (AisdlcException e) {
            stepRefused(run, e);
            return;
        }
        drive(run, a);
    }

    /** Carries out answers until one parks, ends the run, or fails (6.2). */
    private void drive(Run run, Answer first) {
        Answer a = first;
        while (a != null && !closed) {
            if (run.abandonRequested) {
                return; // the abandon, queued behind this, takes over
            }
            if (Boolean.TRUE.equals(a.open)) {
                a = reopen(run, a);
                continue;
            }
            String kind = a.kind == null ? "" : a.kind;
            switch (kind) {
                case Answer.AGENT -> {
                    Held h = hold(run, a);
                    if (run.stopRequested) {
                        run.stopRequested = false;
                        a = problem(run, h, "stopped by the developer before the agent started; Retry runs it");
                    } else {
                        a = runAgent(run, h, null);
                    }
                }
                case Answer.ASK -> a = carryAsk(run, hold(run, a));
                case Answer.HUMAN, Answer.STOP, Answer.DONE -> {
                    finish(run, a);
                    a = null;
                }
                default -> {
                    setView(run, RunView.Status.IDLE, a, null, null, "the engine gave an answer of an unknown kind: "
                            + kind, null);
                    a = null;
                }
            }
        }
    }

    /** An open answer shown again without its token: carried on when held, else {@code NEEDS_RESUME} (6.4). */
    private Answer reopen(Run run, Answer a) {
        Held h = run.held;
        if (h != null && h.id.equals(a.id)) {
            if (h.agent()) {
                return h.turnDone ? report(run, h) : runAgent(run, h, null);
            }
            return carryAsk(run, h);
        }
        run.held = null;
        setView(run, RunView.Status.NEEDS_RESUME, a, a.agent == null ? null : SessionSpecs.qualified(a.agent.name),
                null, "step " + a.id + " is open on the UI, but this UI does not hold it (the UI restarted). Resume it, "
                        + "or abandon it.", null);
        return null;
    }

    /**
     * One agent step in one session (6.2), resumed first when {@code resumeSessionId} is given (6.4). The step's lease is
     * renewed first, and while the turn runs (B2); a step whose lease already ran out does not run.
     */
    private Answer runAgent(Run run, Held h, String resumeSessionId) {
        String feature = run.feature;
        Answer a = h.answer;
        String agentName = h.agentName();
        String over = renew(run, h);
        if (over != null) {
            return lostStep(run, over);
        }
        h.turnDone = false;
        setView(run, RunView.Status.STEPPING, a, agentName, null, "starting " + agentName, null);
        CopilotEngine engine;
        try {
            engine = engines.get();
            if (engine == null) {
                throw new EngineException(EngineException.Kind.NOT_FOUND,
                        "no Copilot engine is set up for this runner; run `aisdlc doctor --probe`");
            }
            engine.start();
        } catch (EngineException e) {
            return problem(run, h, fix(e, a));
        } catch (RuntimeException e) {
            return problem(run, h, "the Copilot engine could not be started: " + firstLine(e));
        }
        SessionSpec spec;
        String prompt;
        try {
            spec = specs.forAgent(a, reportingGate(feature), policy.gate(feature));
            prompt = HandOff.prompt(a.agent.brief);
        } catch (RuntimeException e) {
            return problem(run, h, firstLine(e));
        }
        String resumeId = resumeSessionId;
        for (int attempt = 0; ; attempt++) {
            UsageRecorder.Tally tally = new UsageRecorder.Tally();
            EngineListener listener = (sid, ev) -> listen(run, tally, sid, ev);
            AgentSession session = null;
            boolean resumed = false;
            if (resumeId != null) {
                try {
                    session = engine.resume(resumeId, spec, listener, true);
                    resumed = true;
                } catch (EngineException e) {
                    if (e.kind() == EngineException.Kind.STOPPED || e.kind() == EngineException.Kind.AGENT_NOT_FOUND) {
                        return problem(run, h, fix(e, a));
                    }
                    log(Level.INFO, feature + ": session " + resumeId + " could not be resumed (" + firstLine(e)
                            + "); a new session opens for step " + h.id);
                } catch (RuntimeException e) {
                    log(Level.INFO, feature + ": session " + resumeId + " could not be resumed (" + firstLine(e)
                            + "); a new session opens for step " + h.id);
                }
                resumeId = null;
            }
            if (session == null) {
                try {
                    session = engine.open(spec, listener);
                } catch (EngineException e) {
                    return problem(run, h, fix(e, a));
                } catch (RuntimeException e) {
                    return problem(run, h, "the session could not be opened: " + firstLine(e));
                }
                AgentSession opened = session;
                try {
                    engineCall(run, () -> {
                        steps.attachSession(feature, h.id, opened.id(), pid);
                        return null;
                    });
                } catch (AisdlcException e) {
                    opened.close();
                    String gone = goneReason(feature, h);
                    return gone != null ? lostStep(run, gone + ": " + firstLine(e)) : problem(run, h, firstLine(e));
                }
            }
            h.sessionId = session.id();
            TurnResult r = turn(run, h, session, tally, prompt, agentName);
            String lost = run.lost;
            if (lost != null) {
                run.stopRequested = false;
                return lostStep(run, lost);
            }
            boolean stopped = run.stopRequested;
            run.stopRequested = false;
            if (r.idle()) {
                h.turnDone = true;
                h.reportedModel = tally.reportedModel();
                return report(run, h);
            }
            if (resumed && r.outcome() == TurnResult.Outcome.ERROR && !stopped && attempt == 0) {
                log(Level.INFO, feature + ": the resumed session " + session.id() + " failed (" + firstLine(r.error())
                        + "); a new session opens for step " + h.id);
                continue;
            }
            String why = stopped ? "stopped by the developer: " + firstLine(r.error()) : firstLine(r.error());
            return problem(run, h, why);
        }
    }

    /** Sends the prompt and waits for the end of the turn; records the session's usage line. */
    private TurnResult turn(Run run, Held h, AgentSession session, UsageRecorder.Tally tally, String prompt,
                            String agentName) {
        run.lost = null;
        synchronized (run) {
            run.approvals = 0;
        }
        run.activity.openTrack(session.id(), agentName, h.id, repo.root().toString());
        run.session = session;
        setView(run, RunView.Status.AGENT_RUNNING, h.answer, agentName, session.id(), null, null);
        long t0 = System.nanoTime();
        TurnResult r;
        PollScheduler.Handle watch = watch(run, h, session);
        try {
            if (run.stopRequested || run.abandonRequested) {
                r = TurnResult.aborted(null); // stopped before the prompt went out
            } else {
                r = session.send(prompt, settings.agentStepTimeout(repo.config()));
            }
            if (r == null) {
                r = TurnResult.error("the engine gave no result for the turn", null);
            }
        } catch (RuntimeException e) {
            r = TurnResult.error("the session failed: " + firstLine(e), null);
        } finally {
            watch.cancel();
            run.session = null;
        }
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        run.activity.endTrack(session.id(), r.idle());
        try {
            session.close();
        } catch (RuntimeException e) {
            // closing never stops the run
        }
        policy.turnEnded(run.feature); // m11: its requests still waiting are dead; a late click changes nothing
        Answer a = h.answer;
        try {
            UsageLine line = tally.line(repo.clock().iso(), run.feature, a.stage == null ? -1 : a.stage, h.id,
                    a.agent == null ? null : a.agent.work, agentName, session.id(),
                    a.agent == null ? null : a.agent.model, ms, UsageRecorder.outcome(r.outcome()));
            usage.record(line);
            emit(() -> events.usage(run.feature, line));
        } catch (RuntimeException e) {
            log(Level.WARNING, run.feature + ": the usage line of step " + h.id + " was not written: " + firstLine(e));
        }
        return r;
    }

    /**
     * While an agent step runs: an abort that was asked for is sent again on every tick until the turn ends (an abort
     * that reaches the session just before its turn has begun does nothing), and the step is checked to be still open
     * (a terminal may abandon it, 6.3). Its lease is renewed once less than half of it is left (B2); a lease that ran
     * out stops the turn.
     */
    private PollScheduler.Handle watch(Run run, Held h, AgentSession session) {
        try {
            return scheduler.every(() -> {
                if (run.session != session) {
                    return;
                }
                if (run.lost != null || run.stopRequested || run.abandonRequested) {
                    session.abort();
                    return;
                }
                String why = goneReason(run.feature, h);
                if (why == null && run.session == session) {
                    why = renewIfDue(run, h);
                }
                if (why != null && run.session == session) {
                    run.lost = why;
                    session.abort();
                }
            }, settings.watchMillis());
        } catch (RuntimeException e) {
            return () -> { };
        }
    }

    /** Reports an agent step whose turn ended idle (6.2). */
    private Answer report(Run run, Held h) {
        setView(run, RunView.Status.STEPPING, h.answer, h.agentName(), h.sessionId, null, null);
        AfterReport report = new AfterReport(null, null, h.reportedModel);
        try {
            Answer next = after(run, h, report);
            run.held = null;
            return next;
        } catch (AisdlcException e) {
            String gone = goneReason(run.feature, h);
            if (gone != null) {
                return lostStep(run, gone + ": " + firstLine(e));
            }
            return problem(run, h, "the report of step " + h.id + " was not accepted: " + firstLine(e));
        }
    }

    /**
     * The {@link AskBroker} answers an ask (6.2); {@code WAIT} parks the run. A question that already has an answer (the
     * Q&A screen recorded it while the runner could not hear it, as after a restart) is reported at once (M3).
     */
    private Answer carryAsk(Run run, Held h) {
        if (h.question() && answeredAlready(run, h)) {
            return reportAsk(run, h, AfterReport.NONE);
        }
        AskReply reply;
        try {
            reply = asks.onAsk(run.feature, RunView.withoutToken(h.answer));
        } catch (RuntimeException e) {
            log(Level.WARNING, run.feature + ": the ask broker failed: " + firstLine(e));
            reply = null;
        }
        if (reply == null || reply.waits()) {
            setView(run, RunView.Status.WAITING_FOR_DEVELOPER, h.answer, null, null, null, null);
            return null;
        }
        AfterReport report;
        try {
            report = switch (reply.kind()) {
                case ANSWER -> {
                    questions(run).answer(questionOf(h), reply.text(), null, aisdlc.questions.Answer.UI);
                    yield AfterReport.NONE;
                }
                case ACCEPT_RECOMMENDED -> {
                    questions(run).acceptRecommended(questionOf(h), aisdlc.questions.Answer.UI);
                    yield AfterReport.NONE;
                }
                case CHOOSE -> AfterReport.choice(reply.choice(), reply.text());
                case WAIT -> AfterReport.NONE;
            };
        } catch (AisdlcException e) {
            setView(run, RunView.Status.WAITING_FOR_DEVELOPER, h.answer, null, null, firstLine(e), null);
            return null;
        }
        return reportAsk(run, h, report);
    }

    /** Reports an ask; a refusal that leaves the ask open parks the run again, with the engine's message. */
    private Answer reportAsk(Run run, Held h, AfterReport report) {
        setView(run, RunView.Status.STEPPING, h.answer, null, null, null, null);
        try {
            Answer next = after(run, h, report);
            run.held = null;
            return next;
        } catch (AisdlcException e) {
            String gone = goneReason(run.feature, h);
            if (gone != null) {
                return lostStep(run, gone + ": " + firstLine(e));
            }
            setView(run, RunView.Status.WAITING_FOR_DEVELOPER, h.answer, null, null, firstLine(e), null);
            return null;
        }
    }

    /**
     * {@code StepEngine.after}. A {@link ConflictException} (6.1): when the step is still open, the report is made once
     * more; when it is not, the report went through, and the next answer is read with {@code step}.
     */
    private Answer after(Run run, Held h, AfterReport report) {
        try {
            return engineCall(run, () -> steps.after(run.feature, h.id, h.token, StepEngine.FRONT_UI, run.batch, report));
        } catch (ConflictException e) {
            log(Level.INFO, run.feature + ": the state changed while step " + h.id + " was reported; reading it again");
            if (goneReason(run.feature, h) == null) {
                return engineCall(run, () -> steps.after(run.feature, h.id, h.token, StepEngine.FRONT_UI, run.batch,
                        report));
            }
            return engineCall(run, () -> steps.step(run.feature, StepEngine.FRONT_UI, run.batch));
        }
    }

    /** {@code human}, {@code stop}, {@code done}: the run ends (6.2, 7.3). */
    private void finish(Run run, Answer a) {
        run.held = null;
        policy.runEnded(run.feature);
        setView(run, RunView.Status.IDLE, a, null, null, null, null);
    }

    /** The step stays open: {@code ENGINE_PROBLEM}, with <b>Retry</b> and <b>Abandon</b> (6.5). */
    private Answer problem(Run run, Held h, String reason) {
        setView(run, RunView.Status.ENGINE_PROBLEM, h.answer, h.agent() ? h.agentName() : null, h.sessionId, reason,
                null);
        return null;
    }

    /** The step this runner held is no longer open (abandoned from a terminal, expired, taken over): the run ends here. */
    private Answer lostStep(Run run, String reason) {
        run.held = null;
        policy.runEnded(run.feature);
        setView(run, RunView.Status.IDLE, null, null, null, reason, null);
        return null;
    }

    private Held hold(Run run, Answer a) {
        Held h = new Held(a.id, a.token, RunView.withoutToken(a));
        if (a.token != null && !a.token.isBlank()) {
            secrets.addLast(a.token);
            while (secrets.size() > MAX_SECRETS) {
                secrets.pollFirst();
            }
            for (Run r : runs.values()) {
                r.activity.addSecret(a.token);
            }
        }
        run.held = h;
        return h;
    }

    private void stepRefused(Run run, AisdlcException e) {
        String msg = e.getMessage();
        FeatureState s = tryRead(run.feature);
        if (s != null && s.openStep != null && !StepEngine.FRONT_UI.equals(s.openStep.frontEnd)) {
            OpenStepView os = OpenStepView.of(s.openStep);
            setView(run, RunView.Status.HELD_ELSEWHERE, os.answer(), agentOf(os.answer()), null, msg, null);
            return;
        }
        if (s != null && s.mechanical != null && e.exitCode() == AisdlcException.REFUSED) {
            setView(run, RunView.Status.HELD_ELSEWHERE, null, null, null, msg, null);
            return;
        }
        String other = e.exitCode() == AisdlcException.REFUSED ? otherRun(run.feature) : null;
        setView(run, RunView.Status.IDLE, null, null, null, msg, other);
    }

    private void resumeRefused(Run run, AisdlcException e) {
        FeatureState s = tryRead(run.feature);
        if (s != null && s.openStep != null) {
            OpenStepView os = OpenStepView.of(s.openStep);
            boolean cli = !StepEngine.FRONT_UI.equals(os.frontEnd());
            setView(run, cli ? RunView.Status.HELD_ELSEWHERE : RunView.Status.NEEDS_RESUME, os.answer(),
                    agentOf(os.answer()), cli ? null : s.openStep.sdkSessionId, e.getMessage(), null);
            return;
        }
        run.held = null;
        setView(run, RunView.Status.IDLE, null, null, null, e.getMessage(), null);
    }

    // ---- reading the state ----

    private RunView derived(Run run, RunView mem) {
        String feature = run.feature;
        FeatureState s;
        try {
            s = repo.store().read(feature);
        } catch (AisdlcException e) {
            return mem != null ? mem : new RunView(feature, RunView.Status.IDLE, null, null, null, e.getMessage(),
                    repo.clock().now(), null);
        }
        if (s.openStep != null) {
            OpenStepView os = OpenStepView.of(s.openStep);
            if (!StepEngine.FRONT_UI.equals(os.frontEnd())) {
                return view(feature, mem, RunView.Status.HELD_ELSEWHERE, os.answer(), agentOf(os.answer()), null,
                        "a step is running elsewhere: " + os.kind() + " step " + os.id() + " on the " + os.frontEnd()
                                + " front end since " + os.issuedAt() + " (lease until " + os.leaseUntil() + ")", null);
            }
            Held h = run.held;
            boolean expired = repo.clock().isExpired(os.leaseUntil());
            // B2: a step held here whose lease ran out is over too; Retry would not run it
            if (!expired && h != null && h.id.equals(os.id()) && tokenMatches(h, s.openStep) && mem != null) {
                return mem;
            }
            if (expired) {
                return view(feature, mem, RunView.Status.IDLE, null, null, null, "the lease of step " + os.id()
                        + " ran out; Run starts afresh", null);
            }
            return view(feature, mem, RunView.Status.NEEDS_RESUME, os.answer(), agentOf(os.answer()),
                    s.openStep.sdkSessionId, "step " + os.id() + " is open on the UI, but this UI does not hold it (the "
                            + "UI restarted). Resume it, or abandon it.", null);
        }
        if (s.mechanical != null && otherLiveProcess(s.mechanical.pid)) {
            return view(feature, mem, RunView.Status.HELD_ELSEWHERE, null, null, null, "a "
                    + (s.mechanical.kind == null ? "precheck" : s.mechanical.kind) + " has been running since "
                    + s.mechanical.startedAt + " (process " + s.mechanical.pid + ")", null);
        }
        if (mem != null && mem.status() == RunView.Status.IDLE) {
            return mem;
        }
        return view(feature, mem, RunView.Status.IDLE, null, null, null, null, null);
    }

    private RunView view(String feature, RunView mem, RunView.Status status, Answer answer, String agent,
                         String session, String reason, String other) {
        Instant since = mem != null && mem.status() == status ? mem.since() : repo.clock().now();
        return new RunView(feature, status, answer, agent, session, mask(reason), since, other);
    }

    /** Null while the step is open with this runner's token; else why it is not. */
    private String goneReason(String feature, Held h) {
        FeatureState s = tryRead(feature);
        if (s == null) {
            return null; // a read problem is no proof the step is gone
        }
        if (s.openStep != null && h.id.equals(s.openStep.id) && tokenMatches(h, s.openStep)) {
            return null;
        }
        String event = null;
        for (FeatureState.HistoryEntry e : s.history) {
            if (e.detail != null && h.id.equals(String.valueOf(e.detail.get("id")))) {
                event = e.event;
            }
        }
        if (s.openStep != null && h.id.equals(s.openStep.id)) {
            return "step " + h.id + " was taken over by another UI process";
        }
        if ("step.abandoned".equals(event) || "step.adopted".equals(event)) {
            return "step " + h.id + " was abandoned from a terminal";
        }
        if ("step.expired".equals(event)) {
            return "the lease of step " + h.id + " ran out";
        }
        return "step " + h.id + " is no longer open";
    }

    /**
     * Renews the held step's lease, the run's and {@code guard.json}'s (B2). Null when renewed, or when the renewal failed
     * for a passing reason (the state lock was busy: the watch tries again). Else why the step can no longer run: it is
     * gone, or its lease ran out ("Run starts afresh").
     */
    private String renew(Run run, Held h) {
        try {
            engineCall(run, () -> steps.renewLease(run.feature, h.id, h.token, pid));
            return null;
        } catch (AisdlcException e) {
            String gone = goneReason(run.feature, h);
            if (gone != null) {
                return gone;
            }
            FeatureState s = tryRead(run.feature);
            if (s != null && s.openStep != null && repo.clock().isExpired(s.openStep.leaseUntil)) {
                return "the lease of step " + h.id + " ran out; Run starts afresh";
            }
            log(Level.INFO, run.feature + ": the lease of step " + h.id + " was not renewed (" + firstLine(e)
                    + "); it is tried again while the agent works");
            return null;
        }
    }

    /**
     * While a turn runs: renews the lease once less than half of it is left, in the state or in {@code guard.json}
     * (B2). Null, or why the step is over.
     */
    private String renewIfDue(Run run, Held h) {
        FeatureState s = tryRead(run.feature);
        if (s == null || s.openStep == null) {
            return null; // goneReason has looked already
        }
        GuardState.Run guard;
        try {
            guard = GuardState.read(repo.root()).run();
        } catch (RuntimeException e) {
            guard = null;
        }
        boolean due = leaseDue(s.openStep.leaseUntil) || s.run == null || leaseDue(s.run.leaseUntil) || guard == null
                || leaseDue(guard.leaseUntil());
        return due ? renew(run, h) : null;
    }

    /** True when less than half of {@code steps.leaseMinutes} is left before {@code leaseUntil}, or it is unreadable. */
    private boolean leaseDue(String leaseUntil) {
        if (leaseUntil == null || leaseUntil.isBlank()) {
            return true;
        }
        try {
            long lease = Math.max(1, repo.config().getInt("steps.leaseMinutes", 240));
            Duration left = Duration.between(repo.clock().now(), Instant.parse(leaseUntil));
            return left.toSeconds() < lease * 60 / 2;
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static boolean tokenMatches(Held h, FeatureState.OpenStep os) {
        return h.token != null && Ids.sha256(h.token).equals(os.tokenSha256);
    }

    private FeatureState tryRead(String feature) {
        try {
            return repo.store().read(feature);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String openSessionId(String feature) {
        FeatureState s = tryRead(feature);
        return s == null || s.openStep == null ? null : s.openStep.sdkSessionId;
    }

    /** The feature whose run is open in the repo, other than {@code feature}; null when none. */
    private String otherRun(String feature) {
        try {
            for (String other : repo.store().list()) {
                if (other.equals(feature)) {
                    continue;
                }
                FeatureState o = repo.store().read(other);
                if (o.run != null && !repo.clock().isExpired(o.run.leaseUntil)) {
                    return other;
                }
            }
        } catch (RuntimeException e) {
            // no link then
        }
        return null;
    }

    private boolean otherLiveProcess(long other) {
        if (other <= 0 || other == pid) {
            return false;
        }
        return ProcessHandle.of(other).map(ProcessHandle::isAlive).orElse(false);
    }

    private void rebuildActivity(Run run, Held h, String sdkSessionId) {
        if (sdkSessionId == null || settings.copilotHome() == null) {
            return;
        }
        try {
            run.activity.rebuild(new SessionFinder(settings.copilotHome(), repo.root()), sdkSessionId, h.agentName(),
                    h.id);
        } catch (RuntimeException e) {
            log(Level.INFO, run.feature + ": the live panel's history of session " + sdkSessionId
                    + " could not be rebuilt: " + firstLine(e));
        }
    }

    private QuestionService questions(Run run) {
        return repo.questions(run.feature);
    }

    /** True when the held question has an answer recorded; a read problem counts as none (the run then waits). */
    private boolean answeredAlready(Run run, Held h) {
        try {
            return questions(run).get(questionOf(h)).map(q -> q.answer != null).orElse(false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String questionOf(Held h) {
        if (h.answer.ask == null || h.answer.ask.questionId == null) {
            throw AisdlcException.usage("step " + h.id + " is a decision, not a question: answer it with a choice");
        }
        return h.answer.ask.questionId;
    }

    private static String agentOf(Answer a) {
        return a == null || a.agent == null ? null : SessionSpecs.qualified(a.agent.name);
    }

    private static Answer heldAnswer(Run run) {
        Held h = run.held;
        if (h != null) {
            return h.answer;
        }
        RunView v = run.current();
        return v == null ? null : v.answer();
    }

    /** The fix for an engine problem (6.5): the engine's own message, or the agent's for {@code AGENT_NOT_FOUND}. */
    private static String fix(EngineException e, Answer a) {
        if (e.kind() == EngineException.Kind.AGENT_NOT_FOUND) {
            String name = a == null || a.agent == null ? "?" : SessionSpecs.qualified(a.agent.name);
            return "the agent `" + name + "` was not found; run `aisdlc setup` or check `agents." + agentsKey(a) + "`";
        }
        return firstLine(e);
    }

    /** The {@code agents.*} key the answer's agent comes from. */
    static String agentsKey(Answer a) {
        if (a == null || a.agent == null) {
            return "<stage>";
        }
        if (Boolean.TRUE.equals(a.agent.escalated)) {
            return "build-escalation";
        }
        int stage = a.stage == null ? -1 : a.stage;
        return switch (stage) {
            case 4 -> "grill";
            case 5 -> "clarify";
            case 6 -> "plan";
            case 8 -> "build";
            case 9 -> "review";
            case 12 -> "retro";
            default -> "<stage>";
        };
    }

    // ---- views, events, logs ----

    private RunView current(Run run) {
        RunView v = run.current();
        return v != null ? v : derived(run, null);
    }

    /** The feature's view with a reason, not kept: a refused button click. */
    private RunView note(String feature, String reason) {
        RunView v = view(feature);
        return new RunView(v.feature(), v.status(), v.answer(), v.agent(), v.sdkSessionId(), mask(reason), v.since(),
                v.otherFeature());
    }

    /** A task found nothing to do: the view settles where it was, with the reason. */
    private void settleOn(Run run, String reason) {
        Held h = run.held;
        if (h != null && !h.agent()) {
            setView(run, RunView.Status.WAITING_FOR_DEVELOPER, h.answer, null, null, reason, null);
        } else if (h != null) {
            setView(run, RunView.Status.ENGINE_PROBLEM, h.answer, h.agentName(), h.sessionId, reason, null);
        } else {
            setView(run, RunView.Status.IDLE, null, null, null, reason, null);
        }
    }

    private RunView setView(Run run, RunView.Status status, Answer answer, String agent, String sessionId,
                            String reason, String other) {
        RunView v;
        synchronized (run) {
            RunView old = run.view;
            Instant since = old != null && old.status() == status ? old.since() : repo.clock().now();
            v = new RunView(run.feature, status, answer, agent, sessionId, mask(reason), since, other);
            run.view = v;
            RunView out = v;
            emit(() -> events.answer(run.feature, out));
        }
        log(status == RunView.Status.ENGINE_PROBLEM ? Level.WARNING : Level.DEBUG, describe(v));
        notifySettle();
        return v;
    }

    private static String describe(RunView v) {
        StringBuilder sb = new StringBuilder(v.feature()).append(": ").append(v.status());
        if (v.stepId() != null) {
            sb.append(" (").append(v.answerKind()).append(" step ").append(v.stepId()).append(')');
        }
        if (v.agent() != null) {
            sb.append(' ').append(v.agent());
        }
        if (v.sdkSessionId() != null) {
            sb.append(" in session ").append(v.sdkSessionId());
        }
        if (v.reason() != null) {
            sb.append(": ").append(v.reason());
        }
        return sb.toString();
    }

    /**
     * The guards' tool gate for one feature's session. Each call it denies is reported as a {@link PendingPermission}
     * in state {@code REFUSED_BY_GUARD} (review m12), as a refused permission request is: the live panel shows it, and
     * the evals log it {@code by: guard}. On an engine thread: returns at once; the report never changes the decision.
     */
    private ToolGate reportingGate(String feature) {
        AtomicInteger calls = new AtomicInteger();
        return call -> {
            ToolDecision d = toolGate.decide(call);
            if (d != null && d.denied()) {
                try {
                    permissionSeen(feature, guardRefusal(feature, call, d, "guard-" + Ids.randomHex(6) + "-"
                            + calls.incrementAndGet()));
                } catch (RuntimeException e) {
                    // the decision is what matters
                }
            }
            return d;
        };
    }

    /** A tool call the guard denied, as a request refused by the guard: its kind, command, path or URL, and the reason. */
    private PendingPermission guardRefusal(String feature, ToolCall call, ToolDecision d, String id) {
        JsonNode args = call.toolArgs();
        return new PendingPermission(id, feature, call.sessionId(), null, toolKind(call.toolName()), call.toolName(),
                text(args, "command"), text(args, "path"), text(args, "url"), null, List.of(),
                PendingPermission.State.REFUSED_BY_GUARD, PermissionPolicy.REFUSED + (d.reason() == null ? "" : d.reason()),
                repo.clock().now());
    }

    /** The permission kind a tool stands for: the reverse of {@code PermissionPolicy.toolName}; else {@code tool}. */
    static String toolKind(String toolName) {
        String t = toolName == null ? "" : toolName.strip().toLowerCase(java.util.Locale.ROOT);
        return switch (t) {
            case "powershell", "bash", "shell" -> "shell";
            case "edit", "create", "write" -> "write";
            case "view", "read" -> "read";
            case "web_fetch", "fetch" -> "url";
            default -> "tool";
        };
    }

    private static String text(JsonNode args, String field) {
        JsonNode v = args == null ? null : args.get(field);
        return v == null || v.isNull() || !v.isValueNode() ? null : v.asText();
    }

    /** A permission request of a run: the event, and {@code WAITING_FOR_APPROVAL} while one waits (on any thread). */
    private void permissionSeen(String feature, PendingPermission p) {
        Run run = runs.get(feature);
        PendingPermission masked = new PendingPermission(p.requestId(), p.feature(), p.sessionId(), p.toolCallId(),
                p.kind(), p.toolName(), mask(p.command()), mask(p.path()), mask(p.url()), mask(p.intention()),
                p.scopes(), p.state(), mask(p.note()), p.since());
        emit(() -> events.permission(feature, masked));
        record(run, masked);
        if (run == null) {
            return;
        }
        synchronized (run) {
            RunView v = run.view;
            if (p.state() == PendingPermission.State.WAITING) {
                run.approvals++;
                if (v != null && v.status() == RunView.Status.AGENT_RUNNING) {
                    setView(run, RunView.Status.WAITING_FOR_APPROVAL, v.answer(), v.agent(), v.sdkSessionId(),
                            v.reason(), v.otherFeature());
                }
            } else if (p.state() != PendingPermission.State.REFUSED_BY_GUARD
                    && p.state() != PendingPermission.State.ALLOWED_BY_CHOICE
                    && p.state() != PendingPermission.State.ALLOWED_BY_RULE && run.approvals > 0) {
                run.approvals--;
                if (run.approvals == 0 && v != null && v.status() == RunView.Status.WAITING_FOR_APPROVAL) {
                    setView(run, RunView.Status.AGENT_RUNNING, v.answer(), v.agent(), v.sdkSessionId(), v.reason(),
                            v.otherFeature());
                }
            }
        }
    }

    /** Keeps the request and its decision ({@link ApprovalLog}). A record that cannot be written never stops the agent. */
    private void record(Run run, PendingPermission p) {
        Held h = run == null ? null : run.held;
        Answer a = h == null ? null : h.answer;
        String target = p.command() != null ? p.command() : p.path() != null ? p.path() : p.url() != null ? p.url()
                : p.toolName();
        String asked = p.since() == null ? null : p.since().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
        try {
            approvals.record(p.feature(), new ApprovalLog.Line(p.state().answered() ? repo.clock().iso() : asked, asked,
                    p.requestId(), a == null || a.stage == null ? -1 : a.stage, h == null ? null : h.id,
                    a == null || a.agent == null ? null : a.agent.work, h == null ? null : h.agentName(), p.kind(), target,
                    p.intention(), p.state().name(), p.note()));
        } catch (RuntimeException e) {
            log(Level.WARNING, p.feature() + ": the approval record was not written: " + firstLine(e));
        }
    }

    /** A session event: the usage tally and the live activity. On an engine thread: returns at once, never throws. */
    private static void listen(Run run, UsageRecorder.Tally tally, String sessionId, JsonNode event) {
        try {
            tally.event(event);
        } catch (RuntimeException e) {
            // the tally never stops the stream
        }
        try {
            run.activity.event(sessionId, event);
        } catch (RuntimeException e) {
            // nor does the live panel
        }
    }

    private void emit(Runnable r) {
        try {
            dispatcher.execute(() -> {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    log(Level.WARNING, "a run event listener failed: " + firstLine(e));
                }
            });
        } catch (RejectedExecutionException e) {
            // closed: nobody listens any more
        }
    }

    private void flushEvents() {
        try {
            dispatcher.submit(() -> { }).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | RejectedExecutionException e) {
            // best effort
        }
    }

    private void notifySettle() {
        synchronized (settle) {
            settle.notifyAll();
        }
    }

    private String mask(String s) {
        if (s == null) {
            return null;
        }
        String out = s;
        for (String secret : secrets) {
            if (out.contains(secret)) {
                out = out.replace(secret, MASK);
            }
        }
        return out;
    }

    private void log(Level level, String message) {
        if (LOG.isLoggable(level)) {
            LOG.log(level, mask(message));
        }
    }

    private static String firstLine(Throwable e) {
        String m = e.getMessage();
        return firstLine(m == null || m.isBlank() ? e.getClass().getSimpleName() : m);
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        String t = s.strip();
        int nl = t.indexOf('\n');
        return (nl < 0 ? t : t.substring(0, nl)).strip();
    }

    // ---- the runner thread ----

    /**
     * Queues the task unless the feature's run is moving (a task queued or running, or an unsettled view): then nothing
     * is queued. The check, the reservation and the {@code STEPPING} view happen at once, so a double click queues one
     * task.
     *
     * @param prepare runs first, under the same lock (may be null)
     * @return true when the task was queued
     */
    private boolean queueIfSettled(Run run, Answer shown, Runnable prepare, Runnable task) {
        synchronized (run) {
            if (run.busy()) {
                return false;
            }
            if (closed) {
                throw AisdlcException.refused("the stage runner of " + repo.root() + " is closed");
            }
            run.pending.incrementAndGet();
            if (prepare != null) {
                prepare.run();
            }
            setView(run, RunView.Status.STEPPING, shown, null, null, null, null);
        }
        execute(run, task);
        return true;
    }

    /** Queues the task. */
    private void submit(Run run, Runnable task) {
        if (closed) {
            throw AisdlcException.refused("the stage runner of " + repo.root() + " is closed");
        }
        run.pending.incrementAndGet();
        execute(run, task);
    }

    /** Runs a task whose place in {@code run.pending} is already counted; the count drops when it ends. */
    private void execute(Run run, Runnable task) {
        try {
            worker.execute(() -> {
                Subscription followed = followBuilds(run);
                try {
                    task.run();
                } catch (Throwable t) {
                    unexpected(run, t);
                } finally {
                    unfollow(followed);
                    synchronized (run) {
                        if (run.pending.decrementAndGet() == 0) {
                            RunView v = run.view;
                            if (v != null && !v.settled()) {
                                settleOn(run, "the runner stopped before the step settled");
                            }
                        }
                    }
                    notifySettle();
                }
            });
        } catch (RejectedExecutionException e) {
            run.pending.decrementAndGet();
            throw AisdlcException.refused("the stage runner of " + repo.root() + " is closed");
        }
    }

    /** The future's value; its exception as it was thrown. */
    private static <T> T get(CompletableFuture<T> f) {
        try {
            return f.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw AisdlcException.refused("interrupted while waiting for the runner");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw AisdlcException.internal(firstLine(cause), cause);
        }
    }

    private void unexpected(Run run, Throwable t) {
        String why = "the runner failed: " + firstLine(t);
        log(Level.WARNING, run.feature + ": " + why + " (" + t.getClass().getName() + ")");
        Held h = run.held;
        if (h != null && h.agent()) {
            setView(run, RunView.Status.ENGINE_PROBLEM, h.answer, h.agentName(), h.sessionId, why, null);
        } else if (h != null) {
            setView(run, RunView.Status.WAITING_FOR_DEVELOPER, h.answer, null, null, why, null);
        } else {
            setView(run, RunView.Status.IDLE, null, null, null, why, null);
        }
        if (t instanceof VirtualMachineError v) {
            throw v;
        }
    }

    /**
     * Runs the call on the runner thread and waits for it, until its task has ended (so the run is no longer counted as
     * moving when this returns); on the runner thread itself, runs it at once.
     */
    private <T> T call(Run run, Callable<T> c) {
        if (Thread.currentThread() == workerThread) {
            try {
                return c.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw AisdlcException.internal(firstLine(e), e);
            }
        }
        CompletableFuture<T> f = new CompletableFuture<>();
        CompletableFuture<Void> ended = new CompletableFuture<>();
        submit(run, () -> {
            try {
                f.complete(c.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        // a marker task behind it: when it runs, the call's task has ended and its place in run.pending is given back
        try {
            worker.execute(() -> ended.complete(null));
        } catch (RejectedExecutionException e) {
            ended.complete(null);
        }
        T value = get(f);
        get(ended);
        return value;
    }

    /** A step-engine call (the build lines of the task are followed around it, 10.4). */
    private <T> T engineCall(Run run, Supplier<T> call) {
        return call.get();
    }

    /** Stops following the build lines of a task: the last lines are read first. */
    private void unfollow(Subscription sub) {
        if (sub == null) {
            return;
        }
        try {
            builds.pollNow();
        } catch (RuntimeException e) {
            // best effort
        }
        sub.close();
    }

    private Subscription followBuilds(Run run) {
        try {
            builds.pollNow();
            List<BuildFeed.Line> kept = builds.lines(0);
            long last = kept.isEmpty() ? 0 : kept.get(kept.size() - 1).seq();
            return builds.subscribe(last, line -> emit(() -> events.build(run.feature, line)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** {@link ConflictException} from the state store (6.1): read again and retry once; then the message shows. */
    private static <T> T withConflictRetry(Supplier<T> call) {
        try {
            return call.get();
        } catch (ConflictException e) {
            return call.get();
        }
    }

    // ---- for tests in this package ----

    /** The name of the runner thread, once it ran something. */
    String runnerThreadName() {
        Thread t = workerThread;
        return t == null ? null : t.getName();
    }

    /** The token of the step held for the feature: white-box tests look for it in every output. */
    String heldTokenForTest(String feature) {
        Run run = runs.get(feature);
        Held h = run == null ? null : run.held;
        return h == null ? null : h.token;
    }
}
