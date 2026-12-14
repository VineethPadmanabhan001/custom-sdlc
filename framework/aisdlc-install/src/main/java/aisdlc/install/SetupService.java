package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.InstallInfo;
import aisdlc.core.Locations;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * {@code aisdlc setup --team <name>} (spec 15.1). Setup changes two things in the user environment, the {@code Path}
 * (one entry added) and {@code COPILOT_AUTO_UPDATE=false}, and installs the plugins into the Copilot CLI. Nothing else
 * user-wide (DD-23): no instructions (except with {@code --standards}), no default model, no hooks, no URL or permission
 * rules.
 *
 * <p>Order: the checks that can stop setup (the version, the team kit and its lint) come before the first change to the
 * machine, so a failing kit leaves the user environment as it was.
 */
public final class SetupService {

    /** The options of {@code setup}. {@code from} is null on the image. */
    public record Options(String team, String kitUrl, Path from, boolean standards) { }

    private final InstallEnvironment env;

    public SetupService(InstallEnvironment env) {
        this.env = env;
    }

    /** Runs setup and then {@code doctor}; returns the exit code (doctor's). */
    public int run(Options o) {
        if (env.copilot() == null) {
            throw AisdlcException.refused("the Copilot CLI was not found on the PATH. Install it first, or set AISDLC_COPILOT to its path.");
        }
        if (o.team() != null) {
            TeamKit.requireValidName(o.team());
        }
        // 1. the version
        VersionSource src = o.from() != null
                ? VersionSource.unpack(o.from(), env.userHome(), InstallInfo.SOURCE_FROM)
                : VersionSource.fromImage(env.locations());
        env.say("OK    version " + src.version() + " (" + src.source() + "), platform home " + src.platformHome());
        Config config = Config.load(env.userHome().root(), new Locations(src.platformHome(), null, env.userHome().root()));

        // 5 (first part). the team kit: clone, tag, lint. Nothing is changed on the machine before this passes.
        TeamKit.Ready kit = null;
        Path teamDir = null;
        String kitRepo = null;
        if (o.team() != null) {
            kitRepo = o.kitUrl() != null && !o.kitUrl().isBlank() ? o.kitUrl() : config.getString("teams." + o.team() + ".repo");
            if (kitRepo == null || kitRepo.isBlank()) {
                throw AisdlcException.usage("no repository for team '" + o.team() + "': set teams." + o.team()
                        + ".repo in platform.yaml, or give --kit-url <git url>");
            }
            kit = new TeamKit(env).prepare(o.team(), kitRepo, src.platformHome().resolve("plugin"), TeamKit.limits(config));
            teamDir = kit.dir();
            env.say("OK    team kit " + o.team() + " at " + kit.tag() + " (" + shortSha(kit.commit()) + "), lint-kit passed");
        }

        // 1b. the engine JAR, with ui.runtime.source: mirror (14.2); nothing with cli. Before the machine changes.
        UiRuntime.fetchIfMirror(env, config, src.platformHome());

        // 2. the command on the PATH
        new BinFolder(env.userHome()).activate(src, teamDir);
        env.say("OK    " + env.userHome().binDir().resolve(CmdFiles.AISDLC_CMD) + " and aisdlc-ui.cmd written; stable jar "
                + env.userHome().stableJar());
        env.say(Files.isRegularFile(env.userHome().uiJar())
                ? "OK    stable UI jar " + env.userHome().uiJar() + "; folders " + env.userHome().runtimeDir() + " and "
                        + env.userHome().uiDir()
                : "WARN  this version has no aisdlc-ui-<version>.jar, so there is no UI jar in " + env.userHome().binDir()
                        + "; folders " + env.userHome().runtimeDir() + " and " + env.userHome().uiDir() + " were made");
        if (UserPath.add(env.userEnv(), env.userHome().binDir())) {
            env.say("OK    " + env.userHome().binDir() + " added to the user Path (" + env.userEnv().describe()
                    + "); open a new terminal to use `aisdlc`");
        } else {
            env.say("OK    " + env.userHome().binDir() + " is on the user Path already");
        }

        // 3. auto-update off; telemetry
        String current = env.userEnv().get("COPILOT_AUTO_UPDATE");
        if (current == null || !current.strip().equalsIgnoreCase("false")) {
            env.userEnv().set("COPILOT_AUTO_UPDATE", "false");
            env.say("OK    COPILOT_AUTO_UPDATE=false set in the user environment");
        } else {
            env.say("OK    COPILOT_AUTO_UPDATE=false is set already");
        }
        env.say("INFO  telemetry: nothing to set on Copilot CLI 1.0.96 (it has no switch; Q-040, D-059)");

        // 4. the platform plugin, and the kit's
        InstallInfo rec = new InstallInfo();
        PluginPublisher publisher = new PluginPublisher(env, config);
        PluginPublisher.Published platform = publisher.publish("aisdlc", src.platformHome().resolve("plugin"));
        publisher.report(platform);
        rec.putPlugin(platform.plugin());
        if (kit != null) {
            PluginPublisher.Published teamPlugin = publisher.publishKit(kit.pluginName(), aisdlc.lint.KitLayout.of(kit.dir()));
            publisher.report(teamPlugin);
            rec.putPlugin(teamPlugin.plugin());
        }

        // 5b. the knowledge sources and the catalogue (DD-28, spec 8.5): after the team kit; a source never stops setup
        new KnowledgeInstall(env).install(src.platformHome(), teamDir, kitRepo, kit == null ? null : kit.lint());

        // 6. the PAT
        env.say("INFO  ADO token: skipped while the ADO stub is in place (Q-031)");

        // 7. --standards
        if (o.standards()) {
            standards(src);
        }

        // 8. install.json, then doctor
        rec.version = src.version();
        rec.platformHome = src.platformHome().toString();
        rec.jar = env.userHome().stableJar().toString();
        rec.installedAt = env.clock().iso();
        rec.source = src.source();
        if (kit != null) {
            InstallInfo.Team t = new InstallInfo.Team();
            t.name = o.team();
            t.dir = kit.dir().toString();
            t.repo = kitRepo;
            t.tag = kit.tag();
            t.commit = kit.commit();
            t.plugin = kit.pluginName();
            rec.team = t;
        }
        rec.copilot = copilotRecord();
        rec.write(env.userHome().installJson());
        env.say("OK    " + env.userHome().installJson() + " written");
        env.say("");
        DoctorReport report = new Doctor(env, new Locations(src.platformHome(), teamDir, env.userHome().root())).run();
        env.say(report.text().stripTrailing());
        return report.exitCode();
    }

    InstallInfo.Copilot copilotRecord() {
        InstallInfo.Copilot c = new InstallInfo.Copilot();
        c.path = env.copilotLaunch().get(env.copilotLaunch().size() - 1);
        c.version = env.copilot().version().orElse(null);
        return c;
    }

    /**
     * {@code --standards} (O-14): writes {@code standards.instructions.md}, with {@code applyTo} for Java and POM files,
     * into the Copilot CLI's personal instructions folder. The folder is not confirmed for 1.0.96; the line printed
     * says so and names the manual step.
     */
    private void standards(VersionSource src) {
        Path source = src.platformHome().resolve("instructions").resolve("standards.instructions.md");
        if (!Files.isRegularFile(source)) {
            env.say("WARN  --standards: " + source + " is missing; nothing written");
            return;
        }
        String text = TextFiles.normalizeNewlines(TextFiles.read(source));
        if (!text.startsWith("---\n") || !text.contains("applyTo:")) {
            text = "---\napplyTo: \"**/*.java,**/pom.xml\"\n---\n" + text;
        }
        Path target = env.copilotHome().resolve("instructions").resolve("standards.instructions.md");
        try {
            Files.createDirectories(target.getParent());
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + target.getParent() + ": " + e.getMessage(), e);
        }
        TextFiles.write(target, text);
        env.say("OK    standards written to " + target + " (applyTo **/*.java and **/pom.xml)");
        env.say("INFO  whether Copilot CLI 1.0.96 reads personal instructions from that folder is unconfirmed;"
                + " if a session does not show them, copy the file to the folder `aisdlc doctor --probe` names");
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(8, sha.length()));
    }
}
