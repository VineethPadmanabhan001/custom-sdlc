package aisdlc.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which handler runs each stage, which interceptors run before it and in what order (section 8.3), and which
 * {@link CheckRunner} the {@link AttemptLoop} uses. Immutable: the {@code with...} methods return a changed copy.
 *
 * <p><b>How a handler is registered.</b> {@link #standard} names every class: the stage handlers {@code StartStage}
 * ... {@code FinishStage} and {@code RetroStage} (slice 2), the interceptors in section 8.3's order, and {@code PrecheckCheckRunner}. Each is built
 * through a public constructor that takes the {@link Engine}. The later packages replace their stub files (same class
 * name, same constructor), so no file of WP17 changes when they land. Tests (and the UI) build a registry with
 * {@link #with(StageHandler)}, {@link #withInterceptor} and {@link #withCheckRunner}.
 */
public final class StepRegistry {

    private final Engine engine;
    private final Map<Integer, StageHandler> handlers;
    private final List<StepInterceptor> interceptors;
    private final CheckRunner checkRunner;
    private AttemptLoop attempts;

    private StepRegistry(Engine engine, Map<Integer, StageHandler> handlers, List<StepInterceptor> interceptors,
                         CheckRunner checkRunner) {
        this.engine = engine;
        this.handlers = handlers;
        this.interceptors = interceptors;
        this.checkRunner = checkRunner;
    }

    /** The registry the commands use: every stage of the workflow, the checks of section 8.3, the real precheck. */
    public static StepRegistry standard(Engine engine) {
        Map<Integer, StageHandler> h = new TreeMap<>();
        for (StageHandler x : List.of(new StartStage(engine), new IngestStage(engine), new PinStage(engine),
                new ContractStage(engine), new GrillStage(engine), new ClarifyStage(engine), new PlanStage(engine),
                new PlanPrStage(engine), new BuildStage(engine), new ReviewStage(engine), new PhasePrStage(engine),
                new FinishStage(engine), new RetroStage(engine))) {
            h.put(x.stage(), x);
        }
        List<StepInterceptor> i = List.of(
                new MechanicalStep(engine),     // 1. a precheck is running                      (WP17)
                new PendingChecks(engine),      // 2. a reported attempt has a pending check     (WP17)
                new ConflictPath(engine),       // 2b. a restack paused at a conflict            (DD-33)
                new DocumentLocks(engine),      // 3. a locked document was edited by hand       (WP18)
                new InputWatch(engine),         // 3b. notes.md or inputs/ edited by hand        (slice 2, T-35)
                new FixPath(engine),            // 4. a phase fix is pending                     (WP21)
                new LateAnswers(engine),        // 5. late answers                               (WP18)
                new ReviseRuns(engine),         // 6. a revise run is pending                    (WP18)
                new RaisedQuestions(engine));   // 7. questions raised since stage 5             (WP18)
        return new StepRegistry(engine, h, i, new PrecheckCheckRunner(engine));
    }

    public Engine engine() {
        return engine;
    }

    /** The handler of a stage, or null when there is none (stage 13, complete, has none). */
    public StageHandler handler(int stage) {
        return handlers.get(stage);
    }

    /** True when the stage's handler is a stub of a later package (it answers {@code stop}). */
    public boolean isStub(int stage) {
        return handlers.get(stage) instanceof StubStage;
    }

    /** The interceptors, in the order they run. */
    public List<StepInterceptor> interceptors() {
        return interceptors;
    }

    public CheckRunner checkRunner() {
        return checkRunner;
    }

    /** The attempt loop of this registry (it uses this registry's check runner and owners). */
    public synchronized AttemptLoop attempts() {
        if (attempts == null) {
            attempts = new AttemptLoop(engine, this);
        }
        return attempts;
    }

    /**
     * The owner with this key: {@value AttemptLoop#KEY} is the attempt loop, {@code stage-<n>} a stage handler,
     * anything else an interceptor or a handler with its own key. Null when unknown.
     */
    public StepOwner owner(String key) {
        if (key == null) {
            return null;
        }
        if (AttemptLoop.KEY.equals(key)) {
            return attempts();
        }
        for (StageHandler h : handlers.values()) {
            if (key.equals(h.key())) {
                return h;
            }
        }
        for (StepInterceptor i : interceptors) {
            if (key.equals(i.key())) {
                return i;
            }
        }
        return null;
    }

    // ---- changed copies ----

    /** A copy with {@code handler} in place of the handler of its stage. */
    public StepRegistry with(StageHandler handler) {
        Map<Integer, StageHandler> h = new TreeMap<>(handlers);
        h.put(handler.stage(), handler);
        return new StepRegistry(engine, h, interceptors, checkRunner);
    }

    /** A copy with {@code interceptor} in place of the one with the same key, or added at the end when none has it. */
    public StepRegistry withInterceptor(StepInterceptor interceptor) {
        List<StepInterceptor> list = new ArrayList<>(interceptors);
        boolean replaced = false;
        for (int n = 0; n < list.size(); n++) {
            if (list.get(n).key().equals(interceptor.key())) {
                list.set(n, interceptor);
                replaced = true;
            }
        }
        if (!replaced) {
            list.add(interceptor);
        }
        return new StepRegistry(engine, handlers, List.copyOf(list), checkRunner);
    }

    /** A copy with exactly these interceptors, in this order. */
    public StepRegistry withInterceptors(List<StepInterceptor> list) {
        return new StepRegistry(engine, handlers, List.copyOf(list), checkRunner);
    }

    /** A copy whose attempt loop uses {@code runner} (tests pass a fake). */
    public StepRegistry withCheckRunner(CheckRunner runner) {
        return new StepRegistry(engine, handlers, interceptors, runner);
    }
}
