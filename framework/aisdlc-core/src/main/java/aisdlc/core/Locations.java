package aisdlc.core;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * Where the platform home and the team kit are.
 *
 * <p>Platform home: env {@code AISDLC_HOME}, else the folder above the running jar's folder (the jar sits in a
 * {@code bin} folder of the platform home). It holds {@code platform.yaml}, {@code instructions/}, {@code templates/},
 * {@code guards/} and {@code plugin/}. Team kit: env {@code AISDLC_TEAM_DIR} (optional); holds {@code team.yaml},
 * {@code instructions/} and {@code templates/}. Either may be null.
 */
public record Locations(Path platformHome, Path teamDir) {

    public static final String ENV_HOME = "AISDLC_HOME";
    public static final String ENV_TEAM = "AISDLC_TEAM_DIR";

    /** From the environment; a system property of the same name wins (the jar can be started with -DAISDLC_HOME=..., and tests use it). */
    public static Locations fromEnvironment() {
        return from(name -> {
            String p = System.getProperty(name);
            return p != null && !p.isBlank() ? p : System.getenv(name);
        });
    }

    /** Resolves from an environment lookup (tests pass their own). */
    public static Locations from(Function<String, String> env) {
        String home = env.apply(ENV_HOME);
        Path homePath = (home != null && !home.isBlank()) ? Path.of(home).toAbsolutePath().normalize() : jarHome();
        String team = env.apply(ENV_TEAM);
        Path teamPath = (team != null && !team.isBlank()) ? Path.of(team).toAbsolutePath().normalize() : null;
        return new Locations(homePath, teamPath);
    }

    public static Locations of(Path platformHome, Path teamDir) {
        return new Locations(platformHome, teamDir);
    }

    /** The folder above the running jar's folder, or null when not running from a jar. */
    static Path jarHome() {
        try {
            var source = Locations.class.getProtectionDomain().getCodeSource();
            if (source == null) {
                return null;
            }
            Path jar = Path.of(source.getLocation().toURI());
            if (!Files.isRegularFile(jar)) {
                return null;
            }
            Path folder = jar.toAbsolutePath().getParent();
            return folder == null ? null : folder.getParent();
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    /** A file under the platform home, or null when there is no platform home. */
    public Path platformFile(String relative) {
        return platformHome == null ? null : platformHome.resolve(relative);
    }

    /** A file under the team kit, or null when there is no team kit. */
    public Path teamFile(String relative) {
        return teamDir == null ? null : teamDir.resolve(relative);
    }
}
