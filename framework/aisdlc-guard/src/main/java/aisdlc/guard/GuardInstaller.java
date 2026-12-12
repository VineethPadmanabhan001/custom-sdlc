package aisdlc.guard;

import aisdlc.core.AisdlcException;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Installs and removes the repo's guards (DD-23): a {@code preToolUse} hook and permission allow rules in
 * {@code .github/copilot/settings.local.json}, which is excluded from git together with {@code .aisdlc/local/}.
 *
 * <p>The file is merged, never replaced: other entries are kept. Our hook entry carries {@code "aisdlc": true}, so
 * {@link #remove} finds it. The allow rules we added are recorded in {@code .aisdlc/local/guard-install.txt} (one rule per line, not JSON, so nothing mistakes it for a feature state), so
 * {@link #remove} takes out only those (a rule the developer had before stays).
 */
public final class GuardInstaller {

    /** Marker key on our hook entry. */
    public static final String MARK = "aisdlc";

    /** Seconds the CLI waits for the hook. */
    public static final int TIMEOUT_SEC = 20;

    /**
     * The permission allow rules for the agents' working set: git reads, the Maven wrapper, edits in the repo, and the
     * agents' own {@code aisdlc} commands. Human-only commands are never here. {@code step} and
     * {@code questions answer} are left out on purpose: the developer approves them at the CLI's prompt, so a rule can
     * never let {@code step --abandon} through.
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
    private static final String RECORD_REL = Paths.LOCAL_REL + "/guard-install.txt";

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

        ObjectNode permissions = objectChild(settings, "permissions");
        ArrayNode allow = arrayChild(permissions, "allow");
        List<String> added = new ArrayList<>(readRecorded(root));
        for (String rule : ALLOW_RULES) {
            if (!contains(allow, rule)) {
                allow.add(rule);
                if (!added.contains(rule)) {
                    added.add(rule);
                }
            }
        }
        Json.write(paths.copilotLocalSettings(), settings);
        TextFiles.write(root.resolve(RECORD_REL), String.join("\n", added) + (added.isEmpty() ? "" : "\n"));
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
            JsonNode permissions = settings.get("permissions");
            if (permissions instanceof ObjectNode pe && pe.get("allow") instanceof ArrayNode allow) {
                List<String> ours = Files.isRegularFile(root.resolve(RECORD_REL)) ? readRecorded(root) : ALLOW_RULES;
                for (int i = allow.size() - 1; i >= 0; i--) {
                    if (allow.get(i).isTextual() && ours.contains(allow.get(i).asText())) {
                        allow.remove(i);
                    }
                }
                if (allow.isEmpty()) {
                    pe.remove("allow");
                }
                if (pe.isEmpty()) {
                    settings.remove("permissions");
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
        try {
            Files.deleteIfExists(root.resolve(RECORD_REL));
        } catch (IOException e) {
            throw AisdlcException.internal("cannot delete " + RECORD_REL + ": " + e.getMessage(), e);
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
            String p = script.toAbsolutePath().toString();
            e.put("powershell", p.matches(".*[\\s()&;'\\[\\]$`].*") ? "& '" + p.replace("'", "''") + "'" : p);
        }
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

    private static boolean contains(ArrayNode list, String text) {
        for (JsonNode n : list) {
            if (n.isTextual() && n.asText().equals(text)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> readRecorded(Path root) {
        Path f = root.resolve(RECORD_REL);
        List<String> out = new ArrayList<>();
        if (!Files.isRegularFile(f)) {
            return out;
        }
        for (String line : TextFiles.read(f).split("\n")) {
            if (!line.isBlank()) {
                out.add(line.trim());
            }
        }
        return out;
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
