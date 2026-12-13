package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.InstallInfo;
import aisdlc.core.ModelResolver;
import aisdlc.core.PluginRenderer;
import java.nio.file.Path;
import java.util.List;

/**
 * Renders a plugin into {@code <user home>\plugins\<name>} (PluginRenderer, D-058) and installs it into the Copilot CLI
 * (spec 15.1 step 4). The folder handed to {@code plugin install} is always the rendered one, named after the plugin
 * (laptop check 5b: the CLI names its copy after the source folder; O-12).
 *
 * <p>An install copies the folder, so an installed plugin is replaced by uninstalling it first. A failed uninstall is
 * ignored (the plugin may not be installed yet). When the install itself fails, the plugin is recorded with mode
 * {@code directory-settings} and the caller prints how to load the rendered folder by hand: the design's fallback
 * (section 9, item 5).
 */
final class PluginPublisher {

    private final InstallEnvironment env;
    private final ModelResolver models;

    PluginPublisher(InstallEnvironment env, Config config) {
        this.env = env;
        this.models = new ModelResolver(config);
    }

    /** What was published: the record for {@code install.json}, plus the lines to show. */
    record Published(InstallInfo.Plugin plugin, List<PluginRenderer.Change> changes, boolean installed, String failure) { }

    Published publish(String name, Path source) {
        Path folder = env.userHome().pluginDir(name);
        Dirs.deleteRecursively(folder);
        List<PluginRenderer.Change> changes = new PluginRenderer(models).render(source, folder);
        CopilotCli cli = env.copilot();
        if (cli == null) {
            throw AisdlcException.refused("the Copilot CLI was not found");
        }
        InstallInfo.Plugin p = new InstallInfo.Plugin();
        p.name = name;
        p.folder = folder.toString();
        p.at = env.clock().iso();
        cli.pluginUninstall(name);
        CopilotCli.Outcome install = cli.pluginInstall(folder);
        p.deprecated = install.warning();
        if (install.ok()) {
            p.mode = InstallInfo.MODE_INSTALLED;
            return new Published(p, changes, true, null);
        }
        p.mode = InstallInfo.MODE_DIRECTORY_SETTINGS;
        return new Published(p, changes, false, install.reason());
    }

    /** The lines that tell the developer what happened to one plugin. */
    void report(Published pub) {
        InstallInfo.Plugin p = pub.plugin();
        for (PluginRenderer.Change c : pub.changes()) {
            env.say("      model of agent " + c.agent() + ": " + c.from() + " -> " + c.to());
        }
        if (pub.installed()) {
            env.say("OK    plugin " + p.name + " installed from " + p.folder);
        } else {
            env.say("WARN  plugin " + p.name + " was not installed (" + pub.failure() + "). Fallback: mode directory-settings;"
                    + " the rendered folder is " + p.folder + ". Load it with: copilot --plugin-dir \"" + p.folder + "\"");
        }
        if (p.deprecated != null) {
            env.say("WARN  the Copilot CLI says: " + p.deprecated
                    + " (Q-042: local installs stay while the CLI is pinned at 1.0.96; check before any CLI upgrade)");
        }
    }
}
