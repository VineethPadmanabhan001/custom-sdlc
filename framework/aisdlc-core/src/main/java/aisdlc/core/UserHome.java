package aisdlc.core;

import java.nio.file.Path;
import java.util.function.Function;

/**
 * The user-level folder (design section 15; {@code <user home>} in the spec): env {@code AISDLC_USER_HOME}, else
 * {@code %LOCALAPPDATA%\aisdlc}. It holds what belongs to the developer's machine, not to a repo: the stable jar copy in
 * {@code bin}, the rendered plugins, {@code install.json}, {@code repos.json}, {@code platform.local.yaml} (the probe
 * layer of {@link Config}) and the probe results.
 */
public final class UserHome {

    public static final String ENV_USER_HOME = "AISDLC_USER_HOME";
    public static final String ENV_LOCAL_APP_DATA = "LOCALAPPDATA";

    private final Path root;

    private UserHome(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public static UserHome of(Path root) {
        return new UserHome(root);
    }

    /**
     * From an environment lookup (tests pass their own): {@code AISDLC_USER_HOME}, else {@code LOCALAPPDATA/aisdlc};
     * null when neither is set. There is no further fallback here, so a lookup that knows nothing finds no user home.
     */
    public static UserHome from(Function<String, String> env) {
        String explicit = env.apply(ENV_USER_HOME);
        if (explicit != null && !explicit.isBlank()) {
            return new UserHome(Path.of(explicit));
        }
        String local = env.apply(ENV_LOCAL_APP_DATA);
        if (local != null && !local.isBlank()) {
            return new UserHome(Path.of(local).resolve("aisdlc"));
        }
        return null;
    }

    /**
     * From the process environment (a system property of the same name wins, as in {@link Locations}). When
     * {@code LOCALAPPDATA} is not set (not Windows), falls back to {@code ~/.local/share/aisdlc}.
     */
    public static UserHome fromEnvironment() {
        UserHome h = from(UserHome::systemLookup);
        if (h != null) {
            return h;
        }
        return new UserHome(Path.of(System.getProperty("user.home", ".")).resolve(".local").resolve("share").resolve("aisdlc"));
    }

    static String systemLookup(String name) {
        String p = System.getProperty(name);
        return p != null && !p.isBlank() ? p : System.getenv(name);
    }

    public Path root() {
        return root;
    }

    /** {@code <user home>\bin}: holds the stable copy of the jar. */
    public Path binDir() {
        return root.resolve("bin");
    }

    /** {@code <user home>\bin\aisdlc.jar}, the copy the hooks name (O-11). */
    public Path stableJar() {
        return binDir().resolve("aisdlc.jar");
    }

    /** {@code <user home>\install.json}. */
    public Path installJson() {
        return root.resolve("install.json");
    }

    /** {@code <user home>\repos.json}: the repos {@code start} was run in. */
    public Path reposJson() {
        return root.resolve("repos.json");
    }

    /** {@code <user home>\platform.local.yaml}: the probe layer (O-10). */
    public Path platformLocalYaml() {
        return root.resolve("platform.local.yaml");
    }

    /** {@code <user home>\plugins}. */
    public Path pluginsDir() {
        return root.resolve("plugins");
    }

    /** {@code <user home>\plugins\<name>}: a rendered plugin. */
    public Path pluginDir(String name) {
        return pluginsDir().resolve(name);
    }

    /** {@code <user home>\probe}. */
    public Path probeDir() {
        return root.resolve("probe");
    }

    /** {@code <user home>\probe\<stamp>}, the stamp being {@code yyyyMMdd-HHmmss}. */
    public Path probeRun(String stamp) {
        return probeDir().resolve(stamp);
    }

    @Override
    public String toString() {
        return root.toString();
    }
}
