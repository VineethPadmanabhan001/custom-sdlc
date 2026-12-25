package aisdlc.install;

import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Locations;
import aisdlc.core.ProcessRunner;
import aisdlc.core.UserHome;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

/**
 * Everything setup, doctor and update touch outside their own folders, as injectable parts. The real set is made by
 * {@link #real}; every test builds its own with a temp user home, a fake runner and a fake user environment, so no
 * test reaches the real machine.
 *
 * @param userHome      {@code <user home>} ({@code AISDLC_USER_HOME}, else {@code %LOCALAPPDATA%\aisdlc})
 * @param userProfile   the developer's profile folder ({@code %USERPROFILE%}): the team kit goes to {@code .aisdlc\teams},
 *                      Maven's settings are in {@code .m2}, and the Copilot home defaults to {@code .copilot}
 * @param runner        starts git, Maven, the Copilot CLI and PowerShell
 * @param userEnv       the user-level environment variables
 * @param clock         the time
 * @param env           environment lookup ({@code AISDLC_HOME}, {@code COPILOT_HOME}, {@code PATH}, ...)
 * @param copilotLaunch the command that starts the Copilot CLI; null when it was not found
 * @param ping          the raw protocol ping
 * @param processes     the running Copilot processes
 * @param javaFeature   the feature number of the Java that runs the jar
 * @param workDir       the folder the command was started in (doctor looks for a repo from it)
 * @param out           where the progress lines go
 * @param space         the room left on a folder's drive, for doctor's folder lines (D-090)
 */
public record InstallEnvironment(UserHome userHome, Path userProfile, ProcessRunner runner, UserEnvironment userEnv,
                                 Clock clock, Function<String, String> env, List<String> copilotLaunch,
                                 ProtocolPing ping, ProcessLister processes, int javaFeature, Path workDir,
                                 PrintWriter out, DiskSpace space) {

    /** Without a look at the drives ({@link DiskSpace#UNKNOWN}): doctor shows the folders and warns about none. */
    public InstallEnvironment(UserHome userHome, Path userProfile, ProcessRunner runner, UserEnvironment userEnv,
                              Clock clock, Function<String, String> env, List<String> copilotLaunch, ProtocolPing ping,
                              ProcessLister processes, int javaFeature, Path workDir, PrintWriter out) {
        this(userHome, userProfile, runner, userEnv, clock, env, copilotLaunch, ping, processes, javaFeature, workDir, out,
                DiskSpace.UNKNOWN);
    }

    public static final String ENV_COPILOT = "AISDLC_COPILOT";
    public static final String ENV_COPILOT_HOME = "COPILOT_HOME";

    /** The process environment; a system property of the same name wins (as in {@link Locations}). */
    public static String systemLookup(String name) {
        String p = System.getProperty(name);
        return p != null && !p.isBlank() ? p : System.getenv(name);
    }

    /**
     * The real set. {@code sandbox} writes the user variables to {@code <user home>/user-env.json} instead of the
     * registry; {@code copilotOption} names the CLI explicitly (else {@code AISDLC_COPILOT}, then
     * {@code ui.runtime.cliPath}, then the {@code PATH}).
     */
    public static InstallEnvironment real(PrintWriter out, boolean sandbox, String copilotOption) {
        Function<String, String> env = InstallEnvironment::systemLookup;
        UserHome home = UserHome.fromEnvironment();
        ProcessRunner runner = ProcessRunner.system();
        UserEnvironment userEnv;
        if (sandbox) {
            userEnv = new FileUserEnvironment(home.root().resolve("user-env.json"));
        } else if (!System.getProperty("os.name", "").toLowerCase().contains("windows")) {
            throw aisdlc.core.AisdlcException.refused(
                    "the user environment can be changed on Windows only; run with --sandbox to write the variables to "
                            + home.root().resolve("user-env.json"));
        } else {
            userEnv = new WindowsUserEnvironment(runner);
        }
        Path workDir = Path.of("").toAbsolutePath();
        return new InstallEnvironment(home, userProfile(env), runner, userEnv, Clock.system(), env,
                locateCopilot(env, copilotOption, workDir, home), ProtocolPing.system(), ProcessLister.system(),
                Runtime.version().feature(), workDir, out, DiskSpace.system());
    }

    /** {@code USERPROFILE}, else the JVM's {@code user.home}. */
    public static Path userProfile(Function<String, String> env) {
        String p = env.apply("USERPROFILE");
        return Path.of(p != null && !p.isBlank() ? p : System.getProperty("user.home", ".")).toAbsolutePath().normalize();
    }

    static List<String> locateCopilot(Function<String, String> env, String option, Path workDir, UserHome home) {
        String explicit = option != null && !option.isBlank() ? option : env.apply(ENV_COPILOT);
        if (explicit == null || explicit.isBlank()) {
            try {
                Config c = Config.load(home.root(), Locations.from(env));
                explicit = c.getString("ui.runtime.cliPath");
            } catch (RuntimeException e) {
                explicit = null;
            }
        }
        if (explicit != null && !explicit.isBlank()) {
            return Executables.launch(Path.of(explicit));
        }
        Path found = Executables.find("copilot", env.apply("PATH") != null ? env.apply("PATH") : env.apply("Path"));
        return found == null ? null : Executables.launch(found);
    }

    /** Platform home and team kit, from {@code AISDLC_HOME}, {@code AISDLC_TEAM_DIR} and the user home. */
    public Locations locations() {
        Locations base = Locations.from(env);
        return new Locations(base.platformHome(), base.teamDir(), userHome.root());
    }

    /** The Copilot home: {@code COPILOT_HOME}, else {@code <profile>\.copilot}. */
    public Path copilotHome() {
        String h = env.apply(ENV_COPILOT_HOME);
        return h != null && !h.isBlank() ? Path.of(h).toAbsolutePath().normalize() : userProfile.resolve(".copilot");
    }

    /** The Copilot CLI, or null when it was not found. */
    public CopilotCli copilot() {
        return copilotLaunch == null ? null : new CopilotCli(runner, copilotLaunch);
    }

    /** The same set with another output. */
    public InstallEnvironment withOut(PrintWriter newOut) {
        return new InstallEnvironment(userHome, userProfile, runner, userEnv, clock, env, copilotLaunch, ping, processes,
                javaFeature, workDir, newOut, space);
    }

    public void say(String line) {
        if (out != null) {
            out.print(line + "\n");
            out.flush();
        }
    }
}
