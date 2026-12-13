package aisdlc.runner;

import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.engine.FakeMaven;
import aisdlc.engine.HumanActions;
import aisdlc.engine.Lifecycle;
import aisdlc.engine.PrecheckCheckRunner;
import aisdlc.engine.SampleStory;
import aisdlc.engine.StepRegistry;
import aisdlc.engine.TestEnv;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * A stage runner on a temp repo with no model (slice 1c, 13.2): {@link SampleStory}'s service with a bare
 * {@code origin}, the real stage handlers with a {@link FakeMaven} behind the real precheck, a
 * {@link FakeCopilotEngine} playing {@link StoryAgents}, and test brokers: {@link ScriptedAsks} (every ask waits, as in
 * the UI, until a test changes the rule) and {@link TestPermissions} (the developer at the screen). Every
 * {@link RunEvents} call is kept in {@link #events}.
 *
 * <pre>
 * try (RunnerHarness h = new RunnerHarness(tmp)) {
 *     h.env.readyForGrill();
 *     RunView v = h.startAndSettle();               // the griller ran; GQ-001 waits for the developer
 *     ...
 * }
 * </pre>
 *
 * The constructor sets the {@code AISDLC_HOME} system property (B-9); {@link #close()} clears it.
 */
public final class RunnerHarness implements AutoCloseable {

    public static final String FEATURE = TestEnv.FEATURE;
    /** How long a step may take to settle in a test. */
    public static final Duration WAIT = Duration.ofSeconds(60);

    public final TestEnv env;
    public final Path origin;
    public final FakeMaven maven;
    public final StepRegistry registry;
    public final HumanActions actions;
    public final RecordingEvents events = new RecordingEvents();
    public final ScriptedAsks asks = ScriptedAsks.waiting();
    public final TestPermissions permissions = new TestPermissions();
    private final List<StageRunner> made = new ArrayList<>();
    private volatile FakeCopilotEngine copilot;
    private volatile StageRunner runner;
    private RunnerSettings settings;

    /** With the default settings, and a running step's check every 100 ms. */
    public RunnerHarness(Path tmp) {
        this(tmp, RunnerSettings.defaults().withWatchMillis(100));
    }

    public RunnerHarness(Path tmp, RunnerSettings settings) {
        try {
            this.env = new TestEnv(tmp, true); // real time: Surefire reports count only when newer than a run
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        this.origin = SampleStory.service(env, tmp);
        this.maven = new FakeMaven(env.root);
        this.registry = StepRegistry.standard(env.engine).withCheckRunner(new PrecheckCheckRunner(env.engine, maven));
        this.actions = new HumanActions(registry, maven);
        this.settings = settings;
        this.copilot = StoryAgents.register(new FakeCopilotEngine(env.clock), env);
        this.runner = newRunner(settings);
    }

    /** The runner in use (a new one after {@link #restart()}). */
    public StageRunner runner() {
        return runner;
    }

    /** The fake engine the runner's supplier gives now. */
    public FakeCopilotEngine copilot() {
        return copilot;
    }

    /** From now on the runner's supplier gives this engine. */
    public RunnerHarness copilot(FakeCopilotEngine fake) {
        this.copilot = fake;
        return this;
    }

    /** What the runners of this harness are given as the engine supplier. */
    public Supplier<aisdlc.copilot.CopilotEngine> engineSupplier() {
        return () -> copilot;
    }

    /** A new runner on the same repo and brokers, with these settings; it becomes {@link #runner()}. */
    public StageRunner newRunner(RunnerSettings s) {
        this.settings = s;
        StageRunner r = new StageRunner(registry, engineSupplier(), permissions, asks, events, s);
        made.add(r);
        this.runner = r;
        return r;
    }

    /**
     * The UI stops and starts again (8.6, 6.4): the engine is closed, which ends a running turn with
     * {@code ENGINE_STOPPED}; the old runner settles and is closed, with its tokens; a new fake engine that knows the old
     * sessions, and a new runner, take over.
     */
    public StageRunner restart() {
        FakeCopilotEngine old = copilot;
        old.close();
        runner.awaitSettled(FEATURE, WAIT);
        runner.close();
        FakeCopilotEngine fresh = StoryAgents.register(new FakeCopilotEngine(env.clock), env);
        for (FakeCopilotEngine.Session s : old.sessions()) {
            fresh.knownSession(s.id());
        }
        this.copilot = fresh;
        return newRunner(settings);
    }

    // ---- driving the story's feature ----

    public RunView start() {
        return runner.start(FEATURE, false);
    }

    public RunView settle() {
        return runner.awaitSettled(FEATURE, WAIT);
    }

    /** {@link #start()}, then waits until the run settles. */
    public RunView startAndSettle() {
        start();
        return settle();
    }

    /** <b>Next</b>: the advance must succeed; then waits until the next stage's run settles. */
    public RunView next() {
        Lifecycle.Moved m = runner.next(FEATURE, null);
        if (!m.ok()) {
            throw new AssertionError("advance from stage " + m.from() + " was " + m.status() + ": " + m.failures());
        }
        return settle();
    }

    public RunView view() {
        return runner.view(FEATURE);
    }

    @Override
    public void close() {
        for (StageRunner r : made) {
            r.close();
        }
        copilot.close();
        System.clearProperty("AISDLC_HOME");
    }
}
