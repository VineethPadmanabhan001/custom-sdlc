package aisdlc.ui;

/**
 * <b>Seam for the runner side.</b> The UI process's one Copilot engine client (section 5.3), as the shell needs it: the
 * status for the top bar (9.1) and the stop at shutdown (8.6, step 2).
 *
 * <p>WP33 writes no implementation: the engine types are WP29's and the runner is WP32's. The package that builds the
 * {@code StageRunner}s (WP34, or WP40) declares one bean of this type over the {@code CopilotEngine} that
 * {@code EngineFactory.create(settings.sdk(), connection)} gives, the same one the runners' {@code Supplier<CopilotEngine>}
 * starts on first use. Without such a bean the top bar shows "engine not started" and shutdown has no client to stop.
 * Once the engine has started, {@link #status()} maps its {@code EngineStatus s} as
 * {@code new EngineLine(s.sdk(), s.engineVersion(), s.protocol(), s.authenticated(), null)}; an {@code EngineException}
 * gives its first line as {@code problem}.
 */
public interface EngineClient {

    /**
     * The engine as the top bar shows it. It must not start the engine: the client starts at the first agent step or
     * status page, not at launch (5.3). Before that, {@link EngineLine#notStarted(String)}.
     */
    EngineLine status();

    /**
     * Stops the client, which ends the CLI child (8.6, step 2; the adapter force-stops after 10 s). Running sessions are
     * left, and an open agent step stays open for <b>Resume</b> (6.4). Called once, after the waiting permission requests
     * have been answered.
     */
    void stop();
}
