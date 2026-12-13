package aisdlc.ui;

import aisdlc.copilot.AgentSession;
import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineFactory;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.EngineLocator;
import aisdlc.copilot.EngineStatus;
import aisdlc.copilot.SessionSpec;
import aisdlc.core.InstallInfo;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * The UI process's one Copilot engine (section 5.3): the {@link EngineClient} the top bar and shutdown use, and the
 * {@code Supplier<CopilotEngine>} every repo's {@code StageRunner} starts at its first agent step ({@link UiRunners}).
 *
 * <p>Nothing happens at launch. The first {@link #get()} makes the engine, with the {@link EngineMaker} bean when there
 * is one (tests), else by locating the CLI (5.2) and picking the adapter by {@code ui.sdk}. The locator's warnings (a CLI
 * version {@code compatibility.yaml} does not list) are kept for the banner ({@link #warnings()}); they do not stop the UI.
 * A failure is not kept: the next agent step (or <b>Retry</b>) tries again. After {@link #stop()} no engine is made.
 */
@Component
public final class UiCopilot implements EngineClient, Supplier<CopilotEngine> {

    private final UiContext context;
    private final EngineMaker maker;
    private Tracked engine;
    private List<String> warnings = List.of();
    private boolean stopped;

    public UiCopilot(UiContext context, ObjectProvider<EngineMaker> maker) {
        this.context = context;
        EngineMaker given = maker.getIfAvailable();
        this.maker = given != null ? given : UiCopilot::locate;
    }

    /**
     * The engine, made on the first call; not started (the runner starts it).
     *
     * @throws EngineException when none can be made, naming the fix; {@code STOPPED} after {@link #stop()}
     */
    @Override
    public synchronized CopilotEngine get() {
        if (stopped) {
            throw new EngineException(EngineException.Kind.STOPPED, "the UI is shutting down");
        }
        if (engine == null) {
            CopilotEngine made = maker.make(context);
            if (made == null) {
                throw new EngineException(EngineException.Kind.NOT_FOUND,
                        "no Copilot engine could be made; run `aisdlc doctor --probe`");
            }
            engine = new Tracked(made);
        }
        return engine;
    }

    /** The locator's warnings for the banner; empty before the engine is made, or when all is as tested. */
    public synchronized List<String> warnings() {
        return warnings;
    }

    @Override
    public EngineLine status() {
        Tracked e;
        synchronized (this) {
            e = engine;
        }
        String sdk = context.settings().sdk();
        if (e == null || e.last == null) {
            return EngineLine.notStarted(sdk);
        }
        try {
            return line(e.status(), null);
        } catch (EngineException ex) {
            return line(e.last, firstLine(ex.getMessage()));
        } catch (RuntimeException ex) {
            return line(e.last, "the engine status could not be read");
        }
    }

    @Override
    public void stop() {
        Tracked e;
        synchronized (this) {
            stopped = true;
            e = engine;
        }
        if (e != null) {
            e.close();
        }
    }

    private static EngineLine line(EngineStatus s, String problem) {
        return new EngineLine(s.sdk(), s.engineVersion(), s.protocol(), s.authenticated(), problem);
    }

    private static String firstLine(String s) {
        return s == null ? null : s.lines().findFirst().orElse(null);
    }

    /** The real route: locate the CLI (5.2), then the adapter for {@code ui.sdk}. */
    private static CopilotEngine locate(UiContext context) {
        UiSettings s = context.settings();
        InstallInfo install = InstallInfo.read(context.home());
        Path platformHome = context.locations().platformHome();
        List<String> tested = platformHome == null ? List.of()
                : EngineLocator.testedCliVersions(platformHome.resolve("compatibility.yaml"));
        EngineLocator.Located found = EngineLocator.system().locate(
                new EngineLocator.Settings(s.sdk(), s.runtimeSource(), s.cliPath(), s.runtimeMode()), install, tested);
        return new Located(EngineFactory.create(s.sdk(), found.connection()), found.warnings());
    }

    /** An engine made by {@link #locate}, carrying the locator's warnings to {@link Tracked}. */
    private record Located(CopilotEngine engine, List<String> warnings) implements CopilotEngine {
        @Override
        public EngineStatus start() {
            return engine.start();
        }

        @Override
        public EngineStatus status() {
            return engine.status();
        }

        @Override
        public List<String> models() {
            return engine.models();
        }

        @Override
        public AgentSession open(SessionSpec spec, EngineListener listener) {
            return engine.open(spec, listener);
        }

        @Override
        public AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener, boolean pending) {
            return engine.resume(sessionId, spec, listener, pending);
        }

        @Override
        public void close() {
            engine.close();
        }
    }

    /** Remembers the status of the last {@link #start()}, so the top bar can show it without starting anything. */
    private final class Tracked implements CopilotEngine {
        private final CopilotEngine engine;
        private volatile EngineStatus last;

        Tracked(CopilotEngine engine) {
            this.engine = engine;
            if (engine instanceof Located l) {
                synchronized (UiCopilot.this) {
                    warnings = l.warnings();
                }
            }
        }

        @Override
        public EngineStatus start() {
            EngineStatus s = engine.start();
            last = s;
            return s;
        }

        @Override
        public EngineStatus status() {
            EngineStatus s = engine.status();
            last = s;
            return s;
        }

        @Override
        public List<String> models() {
            return engine.models();
        }

        @Override
        public AgentSession open(SessionSpec spec, EngineListener listener) {
            return engine.open(spec, listener);
        }

        @Override
        public AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener, boolean pending) {
            return engine.resume(sessionId, spec, listener, pending);
        }

        @Override
        public void close() {
            engine.close();
        }
    }
}
