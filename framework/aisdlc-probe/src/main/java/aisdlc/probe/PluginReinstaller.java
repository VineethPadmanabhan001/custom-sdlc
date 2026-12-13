package aisdlc.probe;

import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.ModelResolver;
import aisdlc.core.PluginRenderer;
import aisdlc.install.CopilotCli;
import aisdlc.install.InstallEnvironment;
import aisdlc.install.InstallRecord;
import aisdlc.install.ProcessLister;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Renders and installs the plugins again after a probe changed {@code models.*} (spec 15.3, section 15.1 step 4): the
 * agent files carry the model, so a new tier model means new agent files (D-058). The plugins are those {@code install.json}
 * lists. Nothing is done while a Copilot process runs: the installed folder cannot be replaced then (laptop check 5b); the
 * result says to close Copilot and run setup again. A failed {@code plugin install} falls back to {@code directory-settings},
 * as in setup.
 */
final class PluginReinstaller {

    private PluginReinstaller() {
    }

    /** The lines that say what happened. */
    static List<String> run(InstallEnvironment env, aisdlc.core.Locations locations) {
        List<String> lines = new ArrayList<>();
        Path recordFile = env.userHome().installJson();
        InstallRecord record = InstallRecord.read(recordFile);
        if (record == null || record.plugins.isEmpty()) {
            lines.add("The models changed, but install.json lists no plugin (aisdlc setup has not run), so no plugin was rendered again.");
            return lines;
        }
        CopilotCli cli = env.copilot();
        if (cli == null) {
            lines.add("The models changed, but the Copilot CLI was not found, so the plugins were not installed again."
                    + " Run: aisdlc setup --team <name>");
            return lines;
        }
        List<ProcessLister.Proc> running = env.processes().copilotProcesses();
        if (!running.isEmpty()) {
            lines.add("The models changed, but " + running.size() + " Copilot process(es) run, and an installed plugin cannot be replaced"
                    + " while one does. Close them, then run: aisdlc setup --team <name>");
            return lines;
        }
        Path repo = Git.findRepoRoot(env.workDir());
        Config config = Config.load(repo != null ? repo : env.userHome().root(), locations);
        PluginRenderer renderer = new PluginRenderer(new ModelResolver(config));
        for (InstallRecord.Plugin p : new ArrayList<>(record.plugins)) {
            Path source = sourceOf(record, p, locations);
            if (source == null || !Files.isDirectory(source)) {
                lines.add("Plugin " + p.name + ": its source folder was not found, so it was not rendered again.");
                continue;
            }
            Path folder = env.userHome().pluginDir(p.name);
            try {
                delete(folder);
                List<PluginRenderer.Change> changes = renderer.render(source, folder);
                cli.pluginUninstall(p.name);
                CopilotCli.Outcome install = cli.pluginInstall(folder);
                InstallRecord.Plugin updated = new InstallRecord.Plugin();
                updated.name = p.name;
                updated.folder = folder.toString();
                updated.at = env.clock().iso();
                updated.deprecated = install.warning();
                updated.mode = install.ok() ? InstallRecord.MODE_INSTALLED : InstallRecord.MODE_DIRECTORY_SETTINGS;
                record.putPlugin(updated);
                lines.add("Plugin " + p.name + ": rendered again (" + changes.size() + " agent model(s) changed) and "
                        + (install.ok() ? "installed again." : "NOT installed (" + install.reason() + "); it loads through"
                        + " directory settings: copilot --plugin-dir <folder>."));
            } catch (RuntimeException e) {
                lines.add("Plugin " + p.name + ": could not be rendered again (" + e.getClass().getSimpleName() + ").");
            }
        }
        record.write(recordFile);
        return lines;
    }

    private static Path sourceOf(InstallRecord record, InstallRecord.Plugin p, aisdlc.core.Locations locations) {
        if ("aisdlc".equals(p.name)) {
            return locations.platformFile("plugin");
        }
        if (record.team != null && p.name.equals(record.team.plugin) && record.team.dir != null) {
            return Path.of(record.team.dir).resolve("plugin");
        }
        return null;
    }

    private static void delete(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) walk.sorted(Comparator.reverseOrder())::iterator) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
