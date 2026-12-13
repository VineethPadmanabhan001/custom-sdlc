package aisdlc.copilot.current;

import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.CopilotEngineProvider;
import aisdlc.copilot.EngineConnection;

/**
 * Makes the {@link CurrentSdkEngine} for {@code ui.sdk: current} (O-57). Registered in
 * {@code META-INF/services/aisdlc.copilot.CopilotEngineProvider}, so {@code EngineFactory} finds it through
 * {@link java.util.ServiceLoader}. It names no SDK class: creating the engine starts nothing, and both connection kinds
 * ({@code cli} and {@code mirror}) are accepted.
 */
public final class CurrentSdkEngineProvider implements CopilotEngineProvider {

    @Override
    public String sdk() {
        return CURRENT;
    }

    @Override
    public CopilotEngine create(EngineConnection connection) {
        return new CurrentSdkEngine(connection);
    }
}
