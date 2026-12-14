package aisdlc.guard;

import aisdlc.core.AisdlcException;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Installs and removes the repo's guards (DD-23): a {@code preToolUse} hook in
 * {@code .github/copilot/settings.local.json}, which is excluded from git together with {@code .aisdlc/local/}.
 *
 * <p>The file is merged, never replaced: other entries are kept. Our hook entry carries {@code "aisdlc": true}, so
 * {@link #remove} finds it. No permission rules are written: on CLI 1.0.96 a repo cannot set them (laptop check 8c);
 * {@link #ALLOW_RULES} is kept for the per-run {@code --allow-tool} flags of the CLI driver.
 *
 * <p>Form {@code java} (exec of {@code java -jar aisdlc.jar guard ...}) is the robust one: it needs no script file,
 * which a blocking execution policy stops (check 7a). Form {@code powershell} runs {@code guards/guard.ps1}, for
 * machines where scripts may run; from the stable jar it names the stable copy beside it ({@link #STABLE_SCRIPT}).
 *
 * <p>For {@code aisdlc watch} (D-060) it also registers {@code subagentStart} and {@code subagentStop} hooks, marked
 * the same way, always as an exec of {@code java -jar aisdlc.jar guard --event <event>} whatever the form; when the
 * jar is not known they are left out.
 */
public final class GuardInstaller {

    /** Marker key on our hook entry. */
    public static final String MARK = "aisdlc";

    /** Seconds the CLI waits for the hook. */
    public static final int TIMEOUT_SEC = 20;

    /**
     * The stable copy of {@code guards/guard.ps1} in {@code <user home>\bin}, beside the stable jar (O-11). The
     * PowerShell form names it when this code runs from the stable jar, so a repo keeps the current guard after
     * {@code update}.
     */
    public static final String STABLE_SCRIPT = "aisdlc-guard.ps1";

    /**
     * The permission allow rules for the agents' working set: git reads, the Maven wrapper, edits in the repo, and the
     * agents' own {@code aisdlc} commands. Human-only commands are never here. {@code step} and
     * {@code questions answer} are left out on purpose, so a rule can never let {@code step --abandon} through.
     * NOT written to the repo's settings (1.0.96 ignores permission rules there); the CLI driver passes them as
     * {@code --allow-tool} flags, one per rule.
     */
    public static final List<String> ALLOW_RULES = List.of(
            "shell(git status)",
            "shell(git diff:*)",
            "shell(git log:*)",
            "shell(git show:*)",
            "shell(mvn:*)",
            "shell(mvnw:*)",
            "shell(./mvnw:*)",
            "shell(aisdlc test:*)",
            "shell(aisdlc status:*)",
            "shell(aisdlc docs:*)",
            "shell(aisdlc config get:*)",
            "shell(aisdlc questions add:*)",
            "shell(aisdlc questions set-status:*)",
            "shell(aisdlc review record:*)",
            "write");

    private static final String HOOK_EVENT = "preToolUse";

    /** The hook events that feed {@code aisdlc watch}; they only record, they never decide. */
    public static final List<String> WATCH_EVENTS = List.of(ActivityFeed.SUBAGENT_START, ActivityFeed.SUBAGENT_STOP);

    private final Locations locations;
    private final Path jarPath;

    /**
     * @param locations where the platform home is (for the {@code guards/guard.ps1} path)
     * @param jarPath   the {@code aisdlc.jar} the java form runs; null when not running from a jar
     */
    public GuardInstaller(Locations locations, Path jarPath) {
        this.locations = locations;
        this.jarPath = jarPath;
    }

    /** An installer for the running jar and the environment's platform home. */
    public static GuardInstaller forRunningJar() {
        return new GuardInstaller(Locations.fromEnvironment(), runningJar());
    }

    /** The jar this code runs from, or null when it runs from a folder of classes. */
    public static Path runningJar() {
        try {
            var source = GuardInstaller.class.getProtectionDomain().getCodeSource();
            if (source == null) {
                return null;
            }
            Path p = Path.of(source.getLocation().toURI());
            return Files.isRegularFile(p) ? p.toAbsolutePath() : null;
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    public void install(Path repoRoot, GuardForm form) {
        Path root = repoRoot.toAbsolutePath().normalize();
        requireRepo(root);
        ObjectNode entry = hookEntry(form);
        Paths paths = new Paths(root);
        ObjectNode settings = readSettings(paths.copilotLocalSettings());

        ObjectNode hooks = objectChild(settings, "hooks");
        ArrayNode pre = arrayChild(hooks, HOOK_EVENT);
        removeMarked(pre);
        pre.add(entry);
        for (String ev : WATCH_EVENTS) {
            ObjectNode watchEntry = jarEntry(ev);
            boolean existed = hooks.has(ev);
            ArrayNode list = arrayChild(hooks, ev);
            removeMarked(list);
            if (watchEntry != null) {
                list.add(watchEntry);
            } else if (list.isEmpty() && !existed) {
                hooks.remove(ev);
            }
        }

        Json.write(paths.copilotLocalSettings(), settings);
        addExcludes(root);
    }

    public void remove(Path repoRoot) {
        Path root = repoRoot.toAbsolutePath().normalize();
        Paths paths = new Paths(root);
        Path file = paths.copilotLocalSettings();
        if (Files.isRegularFile(file)) {
            ObjectNode settings = readSettings(file);
            JsonNode hooks = settings.get("hooks");
            if (hooks instanceof ObjectNode ho) {
                List<String> events = new ArrayList<>();
                ho.fieldNames().forEachRemaining(events::add);
                for (String ev : events) {
                    if (ho.get(ev) instanceof ArrayNode arr) {
                        removeMarked(arr);
                        if (arr.isEmpty()) {
                            ho.remove(ev);
                        }
                    }
                }
                if (ho.isEmpty()) {
                    settings.remove("hooks");
                }
            }
            try {
                if (settings.isEmpty()) {
                    Files.deleteIfExists(file);
                } else {
                    Json.write(file, settings);
                }
            } catch (IOException e) {
                throw AisdlcException.internal("cannot update " + file + ": " + e.getMessage(), e);
            }
        }
        if (Files.exists(root.resolve(".git"))) {
            addExcludes(root);
        }
    }

    // ---- the hook entry ----

    ObjectNode hookEntry(GuardForm form) {
        ObjectNode e = Json.mapper().createObjectNode();
        e.put("type", "command");
        e.put("cwd", ".");
        e.put("timeoutSec", TIMEOUT_SEC);
        if (form == GuardForm.JAVA) {
            if (jarPath == null || !Files.isRegularFile(jarPath)) {
                throw AisdlcException.usage("the java guard form needs the running aisdlc.jar, and this code is not "
                        + "running from a jar (found: " + jarPath + ")");
            }
            e.put("exec", "java");
            ArrayNode args = e.putArray("args");
            args.add("-jar");
            args.add(jarPath.toAbsolutePath().toString());
            args.add("guard");
            args.add("--event");
            args.add(HOOK_EVENT);
        } else {
            Path script = locations.platformFile("guards/guard.ps1");
            if (script == null || !Files.isRegularFile(script)) {
                throw AisdlcException.usage("the guard script is missing: " + script
                        + " (set AISDLC_HOME to the platform home)");
            }
            String p = stableScript(script).toAbsolutePath().toString();
            e.put("powershell", p.matches(".*[\\s()&;'\\[\\]$`].*") ? "& '" + p.replace("'", "''") + "'" : p);
        }
        e.put(MARK, true);
        return e;
    }

    /**
     * The script the PowerShell form names. When this code runs from the stable jar ({@code <user home>\bin\aisdlc.jar},
     * O-11), the platform's script is copied beside it as {@link #STABLE_SCRIPT} (when the copy differs) and the copy is
     * named: {@code update} replaces the stable jar and, with it, this copy. Otherwise (a jar elsewhere, no user home, a
     * copy that cannot be written) the platform's own script is named, as before.
     */
    Path stableScript(Path script) {
        if (jarPath == null || locations.userHome() == null) {
            return script;
        }
        UserHome home = UserHome.of(locations.userHome());
        try {
            if (!Files.isRegularFile(home.stableJar()) || !Files.isSameFile(jarPath, home.stableJar())) {
                return script;
            }
            Path copy = home.binDir().resolve(STABLE_SCRIPT);
            if (!Files.isRegularFile(copy) || Files.mismatch(copy, script) != -1L) {
                Files.copy(script, copy, StandardCopyOption.REPLACE_EXISTING);
            }
            return copy;
        } catch (IOException | RuntimeException ex) {
            return script;
        }
    }

    /** An exec of the jar for a watch event, or null when the jar is not known. */
    ObjectNode jarEntry(String event) {
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            return null;
        }
        ObjectNode e = Json.mapper().createObjectNode();
        e.put("type", "command");
        e.put("cwd", ".");
        e.put("timeoutSec", TIMEOUT_SEC);
        e.put("exec", "java");
        ArrayNode args = e.putArray("args");
        args.add("-jar");
        args.add(jarPath.toAbsolutePath().toString());
        args.add("guard");
        args.add("--event");
        args.add(event);
        e.put(MARK, true);
        return e;
    }

    // ---- settings file ----

    private static ObjectNode readSettings(Path file) {
        if (!Files.isRegularFile(file)) {
            return Json.mapper().createObjectNode();
        }
        String text = TextFiles.read(file);
        if (text.isBlank()) {
            return Json.mapper().createObjectNode();
        }
        try {
            JsonNode n = Json.mapper().readTree(text);
            if (n instanceof ObjectNode o) {
                return o;
            }
        } catch (IOException e) {
            // falls through to the refusal below
        }
        throw AisdlcException.refused(file + " is not a JSON object; fix or remove it, then run the command again."
                + " Nothing was changed.");
    }

    private static ObjectNode objectChild(ObjectNode parent, String name) {
        JsonNode c = parent.get(name);
        if (c == null || c.isNull()) {
            return parent.putObject(name);
        }
        if (c instanceof ObjectNode o) {
            return o;
        }
        throw AisdlcException.refused("'" + name + "' in the local Copilot settings is not an object; fix it first."
                + " Nothing was changed.");
    }

    private static ArrayNode arrayChild(ObjectNode parent, String name) {
        JsonNode c = parent.get(name);
        if (c == null || c.isNull()) {
            return parent.putArray(name);
        }
        if (c instanceof ArrayNode a) {
            return a;
        }
        throw AisdlcException.refused("'" + name + "' in the local Copilot settings is not a list; fix it first."
                + " Nothing was changed.");
    }

    private static void removeMarked(ArrayNode list) {
        for (int i = list.size() - 1; i >= 0; i--) {
            JsonNode n = list.get(i);
            if (n.isObject() && n.path(MARK).asBoolean(false)) {
                list.remove(i);
            }
        }
    }

    private static void requireRepo(Path root) {
        if (!Files.exists(root.resolve(".git"))) {
            throw AisdlcException.usage(root + " is not a git repository (no .git); the guards go into its local settings");
        }
    }

    private static void addExcludes(Path root) {
        Git git = new Git(root);
        for (String line : Paths.EXCLUDES) {
            git.addExclude(line);
        }
    }
}
