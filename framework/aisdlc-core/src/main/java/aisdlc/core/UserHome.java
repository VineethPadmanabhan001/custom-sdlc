package aisdlc.core;

import java.nio.file.Path;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The user-level folder (design section 15; {@code <user home>} in the spec): env {@code AISDLC_USER_HOME}, else
 * {@code %LOCALAPPDATA%\aisdlc}. It holds what belongs to the developer's machine, not to a repo: the stable jar copies in
 * {@code bin}, the rendered plugins, {@code install.json}, {@code repos.json}, {@code platform.local.yaml} (the probe
 * layer of {@link Config}), the probe results, and from slice 1c the UI's {@code ui} and {@code runtime} folders.
 *
 * <p>A developer moves it to another drive with {@code aisdlc setup --user-home <folder>} (D-090): setup stores
 * {@code AISDLC_USER_HOME} in the user environment, and the command files in {@code bin} name their own folder when the
 * variable is not set.
 */
public final class UserHome {

    public static final String ENV_USER_HOME = "AISDLC_USER_HOME";
    public static final String ENV_LOCAL_APP_DATA = "LOCALAPPDATA";

    private static final Pattern LAUNCH_ID = Pattern.compile("^[A-Za-z0-9_-]{1,128}$");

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

    // ---- slice 1c: the UI (1c spec section 3). Paths under ui are written with '/' here: a backslash before 'u' would be
    // a unicode escape in Java source. ----

    /** {@code <user home>\bin\aisdlc-ui.jar}: the stable copy of the UI jar, like {@link #stableJar()} (O-11). */
    public Path uiJar() {
        return binDir().resolve("aisdlc-ui.jar");
    }

    /** {@code <user home>\runtime}: the engine folder {@code aisdlc-ui.cmd} passes as {@code loader.path} (O-81). */
    public Path runtimeDir() {
        return root.resolve("runtime");
    }

    /** {@code <user home>/ui}: the running UI's files. */
    public Path uiDir() {
        return root.resolve("ui");
    }

    /**
     * {@code <user home>/ui/instance.json}: {@code { "pid", "port", "version", "startedAt" }} of the running UI. Removed at
     * a clean shutdown.
     */
    public Path uiInstanceFile() {
        return uiDir().resolve("instance.json");
    }

    /** {@code <user home>/ui/ui.log}: the UI's log, rolled at 5 MB, 3 kept. */
    public Path uiLog() {
        return uiDir().resolve("ui.log");
    }

    /** {@code <user home>/ui/launch}: launch token files for the running UI, from a second launch (O-71). */
    public Path launchDir() {
        return uiDir().resolve("launch");
    }

    /**
     * {@code <user home>/ui/launch/<id>.json}: one launch token file, {@code { "sha256", "expiresAt" }} (O-71). The id is
     * the random part of the name: letters, digits, underscore and hyphen only, so it never leaves the folder.
     */
    public Path launchFile(String id) {
        if (id == null || !LAUNCH_ID.matcher(id).matches()) {
            throw AisdlcException.internal("a launch file id must be letters, digits, '_' or '-': " + id);
        }
        return launchDir().resolve(id + ".json");
    }

    /** {@code <user home>\probe\<stamp>}, the stamp being {@code yyyyMMdd-HHmmss}. */
    public Path probeRun(String stamp) {
        return probeDir().resolve(stamp);
    }

    @Override
    public String toString() {
        return root.toString();
    }

    // ---- slice 2 ----

    /** {@code <user home>/knowledge/}: the knowledge sources and the catalogue (DD-28). */
    public Path knowledgeDir() {
        return root.resolve("knowledge");
    }

    /** {@code <user home>/knowledge/<name>/}: one knowledge source, a git clone at a release tag. */
    public Path knowledgeSourceDir(String name) {
        if (name == null || !name.matches("[a-z0-9][a-z0-9-]{0,39}") || name.equals("catalogue")) {
            throw AisdlcException.usage("not a knowledge source name: " + name);
        }
        return knowledgeDir().resolve(name);
    }

    /** {@code <user home>/knowledge/catalogue.json}: one catalogue over every source, built at setup and update. */
    public Path catalogueFile() {
        return knowledgeDir().resolve("catalogue.json");
    }

    /** {@code <user home>/cache/deps/}: what {@code deps map} derives from jars (DD-29). */
    public Path depsCacheDir() {
        return root.resolve("cache").resolve("deps");
    }
}
