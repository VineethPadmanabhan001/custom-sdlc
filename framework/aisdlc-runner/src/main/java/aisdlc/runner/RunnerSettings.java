package aisdlc.runner;

import aisdlc.core.Config;
import aisdlc.core.UserHome;
import aisdlc.runner.activity.RunActivity;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * What a {@link StageRunner} needs to know about the machine (sections 4, 5.4, 10.2). The UI builds it from its
 * {@code UiSettings} ({@code ui.*}, platform-only, O-74) and {@code install.json}; the evals from their command line.
 *
 * @param agentStepTimeout    how long an agent's turn may take ({@code ui.agentStep.timeoutMinutes}); null or zero means
 *                            the repo's {@code steps.leaseMinutes} (O-89)
 * @param disabledMcpServers  {@code ui.disabledMcpServers} (O-68)
 * @param activityItems       {@code ui.activity.items}: the run's ring buffer (B-4)
 * @param activityOutputLines {@code ui.activity.outputLines}: lines kept per tool call (B-4)
 * @param pluginDirs          the rendered platform and team kit plugin folders: {@code install.json}'s for the UI
 *                            ({@link SessionSpecs#pluginFolders(UserHome)}, O-59), the {@code --plugin-dir} for the evals
 * @param copilotHome         the Copilot home whose {@code session-state/<id>/events.jsonl} rebuilds the live panel after a
 *                            UI restart (O-80); null: not rebuilt. Only read, never written
 * @param watchMillis         how often a running agent step checks that its step is still open (a terminal may abandon
 *                            it, 6.3)
 */
public record RunnerSettings(Duration agentStepTimeout, List<String> disabledMcpServers, int activityItems,
                             int activityOutputLines, List<Path> pluginDirs, Path copilotHome, long watchMillis) {

    /** {@code ui.disabledMcpServers}' default (O-68). */
    public static final List<String> DEFAULT_DISABLED_MCP_SERVERS = List.of("github-mcp-server", "githubiq");
    public static final long DEFAULT_WATCH_MILLIS = 2000;

    public RunnerSettings {
        if (agentStepTimeout != null && agentStepTimeout.isNegative()) {
            throw new IllegalArgumentException("the agent step timeout must not be negative");
        }
        disabledMcpServers = disabledMcpServers == null ? List.of() : List.copyOf(disabledMcpServers);
        pluginDirs = pluginDirs == null ? List.of() : List.copyOf(pluginDirs);
        activityItems = Math.max(1, activityItems);
        activityOutputLines = Math.max(1, activityOutputLines);
        watchMillis = Math.max(10, watchMillis);
    }

    /** The defaults of section 4: the lease as the timeout, the two MCP servers disabled, 2000 items, 500 lines; no plugin folder. */
    public static RunnerSettings defaults() {
        return new RunnerSettings(null, DEFAULT_DISABLED_MCP_SERVERS, RunActivity.DEFAULT_ITEMS,
                RunActivity.DEFAULT_OUTPUT_LINES, List.of(), null, DEFAULT_WATCH_MILLIS);
    }

    /**
     * The UI's settings, as {@code UiSettings} holds them.
     *
     * @param agentStepTimeoutMinutes {@code ui.agentStep.timeoutMinutes}; 0 for the lease
     */
    public static RunnerSettings of(int agentStepTimeoutMinutes, List<String> disabledMcpServers, int activityItems,
                                    int activityOutputLines, List<Path> pluginDirs) {
        return new RunnerSettings(agentStepTimeoutMinutes <= 0 ? null : Duration.ofMinutes(agentStepTimeoutMinutes),
                disabledMcpServers, activityItems, activityOutputLines, pluginDirs, null, DEFAULT_WATCH_MILLIS);
    }

    /**
     * The {@code ui.*} keys of a merged configuration, and the plugin folders of {@code install.json} in {@code home}
     * (none when {@code home} is null, or when {@code ui.runtime.pluginFolders} is {@code none}: M8).
     */
    public static RunnerSettings of(Config config, UserHome home) {
        return of(config.getInt("ui.agentStep.timeoutMinutes", 0),
                config.has("ui.disabledMcpServers") ? config.getStringList("ui.disabledMcpServers")
                        : DEFAULT_DISABLED_MCP_SERVERS,
                config.getInt("ui.activity.items", RunActivity.DEFAULT_ITEMS),
                config.getInt("ui.activity.outputLines", RunActivity.DEFAULT_OUTPUT_LINES),
                home == null ? List.of() : SessionSpecs.pluginFolders(home,
                        config.getString(SessionSpecs.PLUGIN_FOLDERS_KEY, SessionSpecs.PLUGIN_FOLDERS_INSTALL)));
    }

    public RunnerSettings withAgentStepTimeout(Duration timeout) {
        return new RunnerSettings(timeout, disabledMcpServers, activityItems, activityOutputLines, pluginDirs,
                copilotHome, watchMillis);
    }

    public RunnerSettings withPluginDirs(List<Path> dirs) {
        return new RunnerSettings(agentStepTimeout, disabledMcpServers, activityItems, activityOutputLines, dirs,
                copilotHome, watchMillis);
    }

    public RunnerSettings withDisabledMcpServers(List<String> servers) {
        return new RunnerSettings(agentStepTimeout, servers, activityItems, activityOutputLines, pluginDirs,
                copilotHome, watchMillis);
    }

    public RunnerSettings withActivity(int items, int outputLines) {
        return new RunnerSettings(agentStepTimeout, disabledMcpServers, items, outputLines, pluginDirs, copilotHome,
                watchMillis);
    }

    public RunnerSettings withCopilotHome(Path home) {
        return new RunnerSettings(agentStepTimeout, disabledMcpServers, activityItems, activityOutputLines, pluginDirs,
                home, watchMillis);
    }

    public RunnerSettings withWatchMillis(long millis) {
        return new RunnerSettings(agentStepTimeout, disabledMcpServers, activityItems, activityOutputLines, pluginDirs,
                copilotHome, millis);
    }

    /** The turn's timeout for a repo: {@link #agentStepTimeout()}, or {@code steps.leaseMinutes} (default 240) when unset. */
    public Duration agentStepTimeout(Config repoConfig) {
        if (agentStepTimeout != null && !agentStepTimeout.isZero()) {
            return agentStepTimeout;
        }
        int lease = repoConfig == null ? 240 : repoConfig.getInt("steps.leaseMinutes", 240);
        return Duration.ofMinutes(Math.max(1, lease));
    }
}
