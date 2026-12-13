package aisdlc.ui;

import aisdlc.copilot.CopilotEngine;

/**
 * Makes the UI process's one {@link CopilotEngine} (section 5.3). {@link UiCopilot} calls it once, at the first agent
 * step or status page, never at launch. Without a bean of this type, {@code UiCopilot} locates the CLI
 * ({@code EngineLocator}, 5.2) and picks the adapter by {@code ui.sdk} ({@code EngineFactory}). Tests declare one that
 * returns the fake engine ({@code FakeCopilotEngine}, 13.1), so no test starts a CLI.
 */
@FunctionalInterface
public interface EngineMaker {

    /**
     * A new engine, not started.
     *
     * @throws aisdlc.copilot.EngineException when no engine can be made; its message names the fix
     */
    CopilotEngine make(UiContext context);
}
