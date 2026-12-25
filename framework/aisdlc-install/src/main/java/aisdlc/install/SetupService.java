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
 * <p><b>The folders a developer may choose (D-090)</b>, for a machine whose system drive is short of space:
 * <ul>
 *   <li>{@code --user-home <folder>}: the user home itself, with the jars, the plugins, the knowledge sources and the cache
 *       of library sources. Setup then also stores {@code AISDLC_USER_HOME} in the user environment, a third variable, and
 *       only on this request. An install in an earlier folder is left as it is: its {@code repos.json}, its probe layer
 *       and, when it lies in that folder, the installed version are copied over, and its {@code bin} is taken off the user
 *       {@code Path}.</li>
 *   <li>{@code --clone-dir <folder>}: where the clones aisdlc makes of other repos go, in place of beside each repo. It is
 *       kept in {@code install.json}, so it needs no variable and holds at once.</li>
 * </ul>
 *
 * <p>Order: the checks that can stop setup (the version, the team kit and its lint) come before the first change to the
 * machine, so a failing kit leaves the user environment as it was.
 */
public final class SetupService {

    /** The word that takes the folder for clones away again: clones go beside each repo, as without the option. */
    public static final String CLONES_BESIDE = "beside";

    /**
     * The options of {@code setup}. {@code from} is null on the image. {@code keepUserHome}: the developer named the user
     * home with {@code --user-home}, so setup stores it. {@code cloneDir}: null leaves the folder for clones as it is, a
     * full path sets it, and {@link #CLONES_BESIDE} takes it away.
     */
    public record Options(String team, String kitUrl, Path from, boolean standards, boolean keepUserHome, String cloneDir) {

        public Options(String team, String kitUrl, Path from, boolean standards) {
            this(team, kitUrl, from, standards, false, null);
        }
    }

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
        Path cloneDir = cloneDirOf(o.cloneDir());
        InstallInfo before = InstallInfo.read(env.userHome().installJson());
        // 0. a user home the developer named: what an install in an earlier folder knew comes along (D-090)
        Path earlier = o.keepUserHome() ? earlierHome() : null;
        if (earlier != null) {
            carryOver(earlier);
        }
        // 1. the version
        VersionSource src = o.from() != null
                ? VersionSource.unpack(o.from(), env.userHome(), InstallInfo.SOURCE_FROM)
                : VersionSource.fromImage(env.locations());
        if (earlier != null && src.platformHome().toAbsolutePath().normalize().startsWith(earlier)) {
            // the installed version lies in the earlier folder: it comes along, or the command files would point back there
            src = src.copiedInto(env.userHome());
            env.say("OK    version " + src.version() + " copied from the earlier folder " + earlier);
        }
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
        if (o.keepUserHome()) {
            keepUserHome(earlier);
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
        if (o.cloneDir() == null) {
            rec.cloneDir = before == null ? null : before.cloneDir;
        } else {
            rec.cloneDir = cloneDir == null ? null : cloneDir.toString();
            env.say(cloneDir == null ? "OK    clones of other repos go beside each repo"
                    : "OK    clones of other repos go to " + cloneDir + "\\<repo>; clones made before stay where they are");
        }
        rec.write(env.userHome().installJson());
        env.say("OK    " + env.userHome().installJson() + " written");
        env.say("");
        DoctorReport report = new Doctor(env, new Locations(src.platformHome(), teamDir, env.userHome().root())).run();
        env.say(report.text().stripTrailing());
        return report.exitCode();
    }

    /** The folder of {@code --clone-dir}: null for none given and for {@link #CLONES_BESIDE}; a full path otherwise (exit 2). */
    private static Path cloneDirOf(String option) {
        if (option == null || option.strip().equalsIgnoreCase(CLONES_BESIDE)) {
            return null;
        }
        Path p;
        try {
            p = Path.of(option.strip());
        } catch (java.nio.file.InvalidPathException e) {
            p = null;
        }
        if (p == null || !p.isAbsolute()) {
            throw AisdlcException.usage("--clone-dir takes a full path such as D:\\aisdlc-clones, or the word " + CLONES_BESIDE
                    + " for the folder beside each repo; found: " + option);
        }
        return p.normalize();
    }

    /**
     * The folder an earlier setup used, when it is another one than this and something is installed there: the user
     * environment's {@code AISDLC_USER_HOME}, else {@code %LOCALAPPDATA%\aisdlc}. Null otherwise.
     */
    private Path earlierHome() {
        String stored;
        try {
            stored = env.userEnv().get(aisdlc.core.UserHome.ENV_USER_HOME);
        } catch (RuntimeException e) {
            stored = null;
        }
        Path earlier = null;
        if (stored != null && !stored.isBlank() && !stored.contains("%")) {
            earlier = Path.of(stored.strip());
        } else {
            String local = env.env().apply(aisdlc.core.UserHome.ENV_LOCAL_APP_DATA);
            if (local != null && !local.isBlank()) {
                earlier = Path.of(local).resolve("aisdlc");
            }
        }
        if (earlier == null || !earlier.isAbsolute()) {
            return null;
        }
        earlier = earlier.toAbsolutePath().normalize();
        return earlier.equals(env.userHome().root()) || !Files.isRegularFile(earlier.resolve("install.json")) ? null : earlier;
    }

    /** Copies the list of repos and the probe layer from the earlier folder, where this one has none yet. */
    private void carryOver(Path earlier) {
        aisdlc.core.UserHome from = aisdlc.core.UserHome.of(earlier);
        Path[][] pairs = {{from.reposJson(), env.userHome().reposJson()}, {from.platformLocalYaml(), env.userHome().platformLocalYaml()}};
        for (Path[] pair : pairs) {
            if (!Files.isRegularFile(pair[0]) || Files.exists(pair[1])) {
                continue;
            }
            try {
                Files.createDirectories(pair[1].getParent());
                Files.copy(pair[0], pair[1]);
                env.say("OK    " + pair[0].getFileName() + " copied from the earlier folder " + earlier);
            } catch (IOException e) {
                env.say("WARN  could not copy " + pair[0] + " (" + e.getMessage() + "); copy it to " + pair[1].getParent()
                        + " yourself");
            }
        }
    }

    /** Stores {@code AISDLC_USER_HOME}, and takes the earlier folder's {@code bin} off the user {@code Path}. */
    private void keepUserHome(Path earlier) {
        String want = env.userHome().root().toString();
        String stored = env.userEnv().get(aisdlc.core.UserHome.ENV_USER_HOME);
        if (stored != null && stored.strip().equalsIgnoreCase(want)) {
            env.say("OK    AISDLC_USER_HOME=" + want + " is set already");
        } else {
            env.userEnv().set(aisdlc.core.UserHome.ENV_USER_HOME, want);
            env.say("OK    AISDLC_USER_HOME=" + want + " set in the user environment (" + env.userEnv().describe()
                    + "); open a new terminal and start VS Code again, so that every program uses this folder");
        }
        if (earlier == null) {
            return;
        }
        Path oldBin = aisdlc.core.UserHome.of(earlier).binDir();
        if (UserPath.remove(env.userEnv(), oldBin)) {
            env.say("OK    " + oldBin + " taken off the user Path");
        }
        env.say("INFO  the earlier folder " + earlier + " is not used any more. Keep it while a feature that was started "
                + "before this setup is open: the guard of its repo names the jar in " + oldBin + ". Delete it after that, "
                + "when no aisdlc program runs.");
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
