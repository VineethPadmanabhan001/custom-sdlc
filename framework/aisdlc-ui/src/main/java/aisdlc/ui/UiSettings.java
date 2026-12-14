package aisdlc.ui;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Locations;
import aisdlc.runner.SessionSpecs;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * The UI's {@code ui.*} settings (slice 1c, section 4). Every {@code ui.*} key is platform-only (O-74), so they come from
 * the built-in defaults, {@code platform.yaml} and the probe layer {@code platform.local.yaml} only. A team or repo file
 * cannot set them. Each repo's own configuration is read through that repo's {@code Engine.config()}, as the CLI does.
 *
 * <p>{@link #requireValid()} refuses {@code ui.runtime.source: mirror} with {@code ui.sdk: legacy} (O-58) and values that
 * are not one of the allowed words, naming the fix.
 */
public record UiSettings(int port, boolean openBrowser, String sdk, String runtimeSource, String cliPath,
                         String runtimeMode, int agentStepTimeoutMinutes, List<String> disabledMcpServers,
                         int activityItems, int activityOutputLines, List<String> warnings, String pluginFolders) {

    public static final String SDK_LEGACY = "legacy";
    public static final String SDK_CURRENT = "current";
    public static final String SOURCE_CLI = "cli";
    public static final String SOURCE_MIRROR = "mirror";
    public static final String MODE_IN_PROCESS = "in-process";
    public static final String MODE_SPAWNED = "spawned";

    private static final Set<String> SDKS = Set.of(SDK_LEGACY, SDK_CURRENT);
    private static final Set<String> SOURCES = Set.of(SOURCE_CLI, SOURCE_MIRROR);
    private static final Set<String> MODES = Set.of(MODE_IN_PROCESS, MODE_SPAWNED);
    private static final Set<String> PLUGIN_FOLDERS = Set.of(SessionSpecs.PLUGIN_FOLDERS_INSTALL,
            SessionSpecs.PLUGIN_FOLDERS_NONE);

    public UiSettings {
        disabledMcpServers = List.copyOf(disabledMcpServers);
        warnings = List.copyOf(warnings);
        pluginFolders = pluginFolders == null || pluginFolders.isBlank() ? SessionSpecs.PLUGIN_FOLDERS_INSTALL
                : pluginFolders.strip();
    }

    /** The settings before {@code ui.runtime.pluginFolders} (M8): the plugin folders of {@code install.json}. */
    public UiSettings(int port, boolean openBrowser, String sdk, String runtimeSource, String cliPath,
                      String runtimeMode, int agentStepTimeoutMinutes, List<String> disabledMcpServers,
                      int activityItems, int activityOutputLines, List<String> warnings) {
        this(port, openBrowser, sdk, runtimeSource, cliPath, runtimeMode, agentStepTimeoutMinutes, disabledMcpServers,
                activityItems, activityOutputLines, warnings, SessionSpecs.PLUGIN_FOLDERS_INSTALL);
    }

    /**
     * Reads the platform levels only: the platform home's {@code platform.yaml} and the user home's
     * {@code platform.local.yaml}, over the built-in defaults. The team kit is left out, and no repo file is read.
     */
    public static UiSettings load(Locations locations) {
        Locations platformOnly = Locations.of(locations.platformHome(), null, locations.userHome());
        // Config reads a repo level too. No repo is meant here, so it is pointed at a folder that holds none; whatever a
        // file there held, every ui.* key is platform-only and would be dropped from it.
        Path noRepo = locations.userHome() != null ? locations.userHome().resolve("ui")
                : Path.of(System.getProperty("java.io.tmpdir"), "aisdlc-ui-no-repo");
        return of(Config.load(noRepo, platformOnly));
    }

    /** The {@code ui.*} values of an already merged configuration. */
    public static UiSettings of(Config c) {
        return new UiSettings(
                c.getInt("ui.port", 0),
                c.getBool("ui.openBrowser", true),
                trimmed(c.getString("ui.sdk", SDK_LEGACY)),
                trimmed(c.getString("ui.runtime.source", SOURCE_CLI)),
                trimmed(c.getString("ui.runtime.cliPath", "")),
                trimmed(c.getString("ui.runtime.mode", MODE_IN_PROCESS)),
                c.getInt("ui.agentStep.timeoutMinutes", 0),
                c.getStringList("ui.disabledMcpServers"),
                c.getInt("ui.activity.items", 2000),
                c.getInt("ui.activity.outputLines", 500),
                c.warnings(),
                trimmed(c.getString(SessionSpecs.PLUGIN_FOLDERS_KEY, SessionSpecs.PLUGIN_FOLDERS_INSTALL)));
    }

    /**
     * Refuses settings the UI cannot start with (exit 2), naming the key and the fix. Section 4: {@code mirror} needs
     * {@code ui.sdk: current}, because no engine JAR exists for the 1.0.34 SDK (O-58).
     *
     * @return this, for chaining
     */
    public UiSettings requireValid() {
        if (port < 0 || port > 65535) {
            throw AisdlcException.usage("ui.port must be 0 (a free port) or a port number up to 65535, found " + port);
        }
        if (!SDKS.contains(sdk)) {
            throw AisdlcException.usage("ui.sdk must be 'legacy' or 'current', found '" + sdk
                    + "'; run `aisdlc doctor --probe`, which writes it");
        }
        if (!SOURCES.contains(runtimeSource)) {
            throw AisdlcException.usage("ui.runtime.source must be 'cli' or 'mirror', found '" + runtimeSource + "'");
        }
        if (SOURCE_MIRROR.equals(runtimeSource)) {
            if (SDK_LEGACY.equals(sdk)) {
                throw AisdlcException.usage("ui.runtime.source: mirror needs ui.sdk: current; no engine JAR exists for "
                        + "the legacy (1.0.34) SDK. Set ui.sdk: current in platform.yaml, or ui.runtime.source: cli; "
                        + "`aisdlc doctor --probe` checks the pair");
            }
            if (!MODES.contains(runtimeMode)) {
                throw AisdlcException.usage("ui.runtime.mode must be 'in-process' or 'spawned', found '" + runtimeMode
                        + "'");
            }
        }
        if (agentStepTimeoutMinutes < 0) {
            throw AisdlcException.usage("ui.agentStep.timeoutMinutes must be 0 (the lease) or more, found "
                    + agentStepTimeoutMinutes);
        }
        if (activityItems < 1 || activityOutputLines < 1) {
            throw AisdlcException.usage("ui.activity.items and ui.activity.outputLines must be 1 or more");
        }
        if (!PLUGIN_FOLDERS.contains(pluginFolders.toLowerCase(java.util.Locale.ROOT))) {
            throw AisdlcException.usage(SessionSpecs.PLUGIN_FOLDERS_KEY + " must be 'install' or 'none', found '"
                    + pluginFolders + "'");
        }
        return this;
    }

    private static String trimmed(String s) {
        return s == null ? "" : s.trim();
    }
}
