package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.InstallInfo;
import aisdlc.core.Locations;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** {@code aisdlc update [--version <v>] [--from <dir>]} (spec 15.4). */
public final class UpdateService {

    /** One of {@code version} and {@code from} is given. */
    public record Options(String version, Path from) { }

    private final InstallEnvironment env;

    public UpdateService(InstallEnvironment env) {
        this.env = env;
    }

    public int run(Options o) {
        InstallInfo old = InstallInfo.read(env.userHome().installJson());
        if (old == null) {
            throw AisdlcException.usage("nothing is installed yet (no " + env.userHome().installJson()
                    + "). Run: aisdlc setup --team <name>");
        }
        if (o.from() == null && (o.version() == null || o.version().isBlank())) {
            throw AisdlcException.usage("give the version to install: --version <v> (from the feed) or --from <dir>");
        }
        if (o.from() != null && o.version() != null && !o.version().isBlank()) {
            throw AisdlcException.usage("give --version or --from, not both");
        }
        if (o.from() == null) {
            // the version names a folder that is deleted and filled: a plain name only (review A10)
            VersionSource.requireSafeVersion(o.version());
        }
        if (env.copilot() == null) {
            throw AisdlcException.refused("the Copilot CLI was not found on the PATH");
        }
        // 1. no Copilot process
        List<ProcessLister.Proc> running = env.processes().copilotProcesses();
        if (!running.isEmpty()) {
            throw AisdlcException.refused("Copilot is running (process " + running.stream().map(p -> String.valueOf(p.pid())).toList()
                    + "). The installed plugin folder cannot be replaced while it runs: close every Copilot session and run update again.");
        }
        // 1b. no UI (1c 14.3, O-94): its jar is in use, and a run of its own may be open
        UiInstance ui = UiInstance.running(env);
        if (ui != null) {
            throw AisdlcException.refused("the aisdlc UI is running (process " + ui.pid() + ", port " + ui.port()
                    + "). Its jar cannot be replaced while it runs: close the console window it runs in (or press Stop the UI)"
                    + " and run update again. If no UI is running, delete " + env.userHome().uiInstanceFile() + ".");
        }
        // 2. no open run
        List<String> notes = new ArrayList<>();
        RepoRegistry registry = new RepoRegistry(env.userHome(), env.clock());
        List<RepoRegistry.OpenRun> open = registry.openRuns(notes);
        if (!open.isEmpty()) {
            StringBuilder sb = new StringBuilder("a driver run is still open, so update would change the tool under it:");
            for (RepoRegistry.OpenRun r : open) {
                sb.append("\n  ").append(r.feature()).append(" in ").append(r.repo()).append(" (since ").append(r.since())
                        .append("): finish it, or end it with `aisdlc step --abandon --feature ").append(r.feature())
                        .append("` in that repo");
            }
            throw AisdlcException.refused(sb.toString());
        }
        notes.forEach(n -> env.say("WARN  " + n));

        // 3. the version
        VersionSource src;
        if (o.from() != null) {
            src = VersionSource.unpack(o.from(), env.userHome(), InstallInfo.SOURCE_FROM, true);
        } else {
            Path downloads = env.userHome().root().resolve("downloads").toAbsolutePath().normalize();
            Path download = downloads.resolve(o.version()).normalize();
            if (!downloads.equals(download.getParent())) {
                throw AisdlcException.usage("not a usable version: '" + o.version() + "'");
            }
            Dirs.deleteRecursively(download);
            MavenFeed.forEnvironment(env).fetch(o.version(), download);
            try {
                src = VersionSource.unpack(download, env.userHome(), InstallInfo.SOURCE_MAVEN, true);
            } finally {
                Dirs.deleteRecursively(download);
            }
        }
        env.say("OK    version " + src.version() + " (" + src.source() + ") unpacked to " + src.platformHome()
                + (old.version == null ? "" : "; was " + old.version));
        Config config = Config.load(env.userHome().root(), new Locations(src.platformHome(), null, env.userHome().root()));

        // 3b. the engine JAR, with ui.runtime.source: mirror (14.2); nothing with cli
        UiRuntime.fetchIfMirror(env, config, src.platformHome());

        // 5. the command: before the state files are migrated, so a failure here changes no state (review M4)
        Path teamDir = old.team == null ? null : Path.of(old.team.dir);
        new BinFolder(env.userHome()).activate(src, teamDir);
        env.say("OK    command files rewritten for " + src.version() + "; stable jar replaced");
        // install.json follows the jars at once, so a later failure leaves an install that says what is there
        old.version = src.version();
        old.platformHome = src.platformHome().toString();
        old.jar = env.userHome().stableJar().toString();
        old.installedAt = env.clock().iso();
        old.source = src.source();
        old.write(env.userHome().installJson());

        // 4. state files
        RepoRegistry.Migration m = registry.migrate();
        m.migrated().forEach(s -> env.say("OK    state migrated: " + s));
        m.warnings().forEach(s -> env.say("WARN  " + s));
        if (m.migrated().isEmpty()) {
            env.say("OK    no state file needed migrating");
        }

        // 6. the platform plugin again
        InstallInfo rec = new InstallInfo();
        rec.cloneDir = old.cloneDir; // the developer's folder for clones, chosen at setup, stays (D-090)
        PluginPublisher publisher = new PluginPublisher(env, config);
        PluginPublisher.Published platform = publisher.publish("aisdlc", src.platformHome().resolve("plugin"));
        publisher.report(platform);
        rec.putPlugin(platform.plugin());

        // 7. the team kit
        aisdlc.lint.LintResult kitLint = null;
        if (old.team != null) {
            List<String> warnings = new ArrayList<>();
            TeamKit.Ready kit = new TeamKit(env).moveToLatest(Path.of(old.team.dir), old.team.tag,
                    src.platformHome().resolve("plugin"), TeamKit.limits(config), warnings);
            InstallInfo.Team t = copyOf(old.team);
            if (kit != null) {
                if (!kit.tag().equals(old.team.tag)) {
                    env.say("OK    team kit moved from " + old.team.tag + " to " + kit.tag());
                } else {
                    env.say("OK    team kit stays on " + kit.tag());
                }
                t.tag = kit.tag();
                t.commit = kit.commit();
                t.plugin = kit.pluginName();
                kitLint = kit.lint();
                PluginPublisher.Published teamPlugin = publisher.publishKit(kit.pluginName(), aisdlc.lint.KitLayout.of(kit.dir()));
                publisher.report(teamPlugin);
                rec.putPlugin(teamPlugin.plugin());
            } else {
                warnings.forEach(w -> env.say("WARN  " + w));
                // the kit stays as it was: render and install the old tag's plugin again, so it matches the new models
                Path pluginSource = aisdlc.lint.KitLayout.of(Path.of(old.team.dir)).pluginRoot();
                if (Files.isDirectory(pluginSource)) {
                    PluginPublisher.Published teamPlugin = publisher.publishKit(old.team.plugin, aisdlc.lint.KitLayout.of(Path.of(old.team.dir)));
                    publisher.report(teamPlugin);
                    rec.putPlugin(teamPlugin.plugin());
                }
            }
            rec.team = t;
        }

        // 7b. the knowledge sources, the catalogue (DD-28, spec 8.5), and the open features a changed skill touches (T-12)
        KnowledgeInstall knowledge = new KnowledgeInstall(env);
        aisdlc.knowledge.Catalogue catalogue = knowledge.install(src.platformHome(), teamDir,
                old.team == null ? null : old.team.repo, kitLint);
        if (catalogue != null) {
            try {
                knowledge.affectedFeatures(catalogue);
            } catch (RuntimeException e) {
                env.say("WARN  the open features that use a changed skill could not be listed: " + e.getMessage());
            }
        }

        // 8. install.json, then doctor
        rec.version = src.version();
        rec.platformHome = src.platformHome().toString();
        rec.jar = env.userHome().stableJar().toString();
        rec.installedAt = env.clock().iso();
        rec.source = src.source();
        rec.copilot = new SetupService(env).copilotRecord();
        rec.write(env.userHome().installJson());
        env.say("OK    " + env.userHome().installJson() + " written");
        env.say("");
        DoctorReport report = new Doctor(env, new Locations(src.platformHome(), teamDir, env.userHome().root())).run();
        env.say(report.text().stripTrailing());
        return report.exitCode();
    }

    private static InstallInfo.Team copyOf(InstallInfo.Team t) {
        InstallInfo.Team c = new InstallInfo.Team();
        c.name = t.name;
        c.dir = t.dir;
        c.repo = t.repo;
        c.tag = t.tag;
        c.commit = t.commit;
        c.plugin = t.plugin;
        return c;
    }
}
