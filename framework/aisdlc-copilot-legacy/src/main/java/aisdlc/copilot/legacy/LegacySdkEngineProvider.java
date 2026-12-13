package aisdlc.copilot.legacy;

import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.CopilotEngineProvider;
import aisdlc.copilot.EngineConnection;

/**
 * Makes {@link LegacySdkEngine} for {@code ui.sdk: legacy} (section 5.1). Registered in
 * {@code META-INF/services/aisdlc.copilot.CopilotEngineProvider}, so {@code EngineFactory} finds it through
 * {@link java.util.ServiceLoader} and no other module depends on this one. Uses no SDK class itself (section 1).
 */
public final class LegacySdkEngineProvider implements CopilotEngineProvider {

    public LegacySdkEngineProvider() {
        // ServiceLoader needs a public no-argument constructor
    }

    @Override
    public String sdk() {
        return LEGACY;
    }

    /**
     * A new engine for an installed CLI. Starts nothing.
     *
     * @throws aisdlc.copilot.EngineException {@code MIRROR_NEEDS_CURRENT} for a {@code mirror} connection (O-58)
     */
    @Override
    public CopilotEngine create(EngineConnection connection) {
        if (connection == null) {
            throw new IllegalArgumentException("an engine needs a connection");
        }
        return new LegacySdkEngine(connection);
    }
}
