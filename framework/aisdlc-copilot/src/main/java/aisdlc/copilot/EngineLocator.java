package aisdlc.copilot;

import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the engine (section 5.2) and makes the {@link EngineConnection} for {@link EngineFactory#create}. The caller
 * reads the settings ({@code ui.sdk}, {@code ui.runtime.*}), {@code install.json} and {@code compatibility.yaml}; the
 * locator takes them as values, so it depends on no UI class.
 *
 * <ul>
 *   <li><b>{@code ui.runtime.source: cli}</b> (the default, D-053). The CLI is the first that exists of
 *       {@code ui.runtime.cliPath}; {@code install.json}'s {@code copilot.path}; {@code copilot.exe}, then
 *       {@code copilot.cmd}, on {@code PATH}. None: {@code NOT_FOUND}. Then {@code <cli> --no-auto-update --version} runs
 *       through {@link ProcessRunner} (30 s); a version not in {@code compatibility.yaml}'s {@code copilotCli} gives a
 *       warning for the banner, and does not stop the UI.</li>
 *   <li><b>{@code ui.runtime.source: mirror}</b>. Needs {@code ui.sdk: current} ({@code MIRROR_NEEDS_CURRENT}, O-58);
 *       {@code ui.runtime.mode} is {@code in-process} (the default) or {@code spawned}.</li>
 * </ul>
 *
 * The connection's environment is {@link ChildEnvironment#of} the environment the locator was given.
 */
public final class EngineLocator {

    /** How long {@code --version} may take (section 5.2). */
    public static final Duration VERSION_TIMEOUT = Duration.ofSeconds(30);

    /** Where a CLI was found ({@link Located#foundBy()}). */
    public static final String BY_SETTING = "ui.runtime.cliPath";
    public static final String BY_INSTALL = "install.json";
    public static final String BY_PATH = "PATH";
    public static final String BY_MIRROR = "mirror";

    private static final Pattern VERSION = Pattern.compile("(\\d+\\.\\d+\\.\\d+(?:[-+][0-9A-Za-z.-]+)?)");

    /**
     * The settings the locator reads, as the caller found them ({@code ui.sdk}, {@code ui.runtime.source},
     * {@code ui.runtime.cliPath}, {@code ui.runtime.mode}). Blank values take the defaults of section 4: source
     * {@code cli}, mode {@code in-process}.
     */
    public record Settings(String sdk, String source, String cliPath, String mode) {
    }

    /**
     * What was found.
     *
     * @param connection the connection for {@link EngineFactory#create}
     * @param foundBy    {@link #BY_SETTING}, {@link #BY_INSTALL}, {@link #BY_PATH} or {@link #BY_MIRROR}
     * @param cliVersion the version {@code --version} printed, or null ({@code mirror}, or it could not be read)
     * @param warnings   lines for the UI's warning banner; they do not stop the UI. Empty when all is as tested
     */
    public record Located(EngineConnection connection, String foundBy, String cliVersion, List<String> warnings) {

        public Located {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    private final ProcessRunner runner;
    private final Map<String, String> environment;
    private final boolean windows;

    /**
     * @param runner      runs {@code --version}; tests pass a fake
     * @param environment the UI process's environment: {@code PATH} is searched in it, and the child's environment is
     *                    made from it
     */
    public EngineLocator(ProcessRunner runner, Map<String, String> environment) {
        this(runner, environment, File.separatorChar == '\\');
    }

    EngineLocator(ProcessRunner runner, Map<String, String> environment, boolean windows) {
        this.runner = Objects.requireNonNull(runner, "runner");
        this.environment = environment == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(environment));
        this.windows = windows;
    }

    /** The real locator: {@link ProcessRunner#system()} and this process's environment. */
    public static EngineLocator system() {
        return new EngineLocator(ProcessRunner.system(), System.getenv());
    }

    /**
     * Finds the engine.
     *
     * @param settings          the {@code ui.*} values
     * @param install           {@code install.json}, or null when there is none
     * @param testedCliVersions {@code compatibility.yaml}'s {@code copilotCli} ({@link #testedCliVersions(Path)})
     * @throws EngineException {@code MIRROR_NEEDS_CURRENT} for {@code mirror} without {@code ui.sdk: current};
     *                         {@code NOT_FOUND} when no CLI is found; {@code START_FAILED} for a source or mode that is
     *                         not one of section 4's values
     */
    public Located locate(Settings settings, InstallInfo install, List<String> testedCliVersions) {
        Settings s = settings == null ? new Settings(null, null, null, null) : settings;
        String source = blank(s.source()) ? EngineConnection.SOURCE_CLI : s.source().strip().toLowerCase(Locale.ROOT);
        if (EngineConnection.SOURCE_MIRROR.equals(source)) {
            return mirror(s);
        }
        if (!EngineConnection.SOURCE_CLI.equals(source)) {
            throw new EngineException(EngineException.Kind.START_FAILED, "ui.runtime.source is '" + s.source()
                    + "'; it must be cli or mirror. Set it in platform.yaml (cli is the default).");
        }
        return cli(s, install, testedCliVersions == null ? List.of() : testedCliVersions);
    }

    private Located mirror(Settings s) {
        String sdk = blank(s.sdk()) ? "" : s.sdk().strip().toLowerCase(Locale.ROOT);
        if (!CopilotEngineProvider.CURRENT.equals(sdk)) {
            throw mirrorNeedsCurrent(sdk);
        }
        String mode = blank(s.mode()) ? EngineConnection.MODE_IN_PROCESS : s.mode().strip().toLowerCase(Locale.ROOT);
        if (!EngineConnection.MODE_IN_PROCESS.equals(mode) && !EngineConnection.MODE_SPAWNED.equals(mode)) {
            throw new EngineException(EngineException.Kind.START_FAILED, "ui.runtime.mode is '" + s.mode()
                    + "'; with ui.runtime.source: mirror it must be in-process or spawned.");
        }
        return new Located(EngineConnection.mirror(mode, ChildEnvironment.of(environment)), BY_MIRROR, null, List.of());
    }

    private Located cli(Settings s, InstallInfo install, List<String> tested) {
        List<String> warnings = new ArrayList<>();
        Path cli = null;
        String by = null;
        if (!blank(s.cliPath())) {
            Path set = pathOf(s.cliPath());
            if (set != null && Files.isRegularFile(set)) {
                cli = set;
                by = BY_SETTING;
            } else {
                warnings.add("ui.runtime.cliPath names " + s.cliPath().strip() + ", which does not exist; "
                        + "the Copilot CLI was looked for in install.json and on PATH instead.");
            }
        }
        if (cli == null && install != null) {
            Path recorded;
            try {
                recorded = install.cliPath();
            } catch (InvalidPathException e) {
                recorded = null;
            }
            if (recorded != null && Files.isRegularFile(recorded)) {
                cli = recorded;
                by = BY_INSTALL;
            }
        }
        if (cli == null) {
            cli = onPath();
            by = BY_PATH;
        }
        if (cli == null) {
            throw new EngineException(EngineException.Kind.NOT_FOUND,
                    "the Copilot CLI was not found (ui.runtime.cliPath, install.json, PATH): "
                            + "install the Copilot CLI or set `ui.runtime.cliPath`.");
        }
        cli = cli.toAbsolutePath().normalize();
        String version = version(cli, warnings);
        if (version != null) {
            if (tested.isEmpty()) {
                warnings.add("Copilot CLI " + version + " was not compared with the tested versions: "
                        + "compatibility.yaml has none. Run `aisdlc doctor --probe` to check it.");
            } else if (!tested.contains(version)) {
                warnings.add("Copilot CLI " + version + " is not a version this release was tested with ("
                        + String.join(", ", tested) + "). The UI goes on; run `aisdlc doctor --probe` to check it.");
            }
        }
        return new Located(EngineConnection.cli(cli, ChildEnvironment.of(environment)), by, version, warnings);
    }

    /** {@code copilot.exe} on every {@code PATH} folder, then {@code copilot.cmd} (elsewhere than Windows: {@code copilot}). */
    private Path onPath() {
        String path = variable("PATH");
        if (blank(path)) {
            return null;
        }
        List<String> names = windows ? List.of("copilot.exe", "copilot.cmd") : List.of("copilot");
        String separator = windows ? ";" : File.pathSeparator;
        for (String name : names) {
            for (String dir : path.split(Pattern.quote(separator))) {
                String d = dir.strip();
                if (d.length() >= 2 && d.startsWith("\"") && d.endsWith("\"")) {
                    d = d.substring(1, d.length() - 1);
                }
                if (d.isEmpty()) {
                    continue;
                }
                Path candidate = pathOf(d);
                if (candidate != null) {
                    candidate = candidate.resolve(name);
                    if (Files.isRegularFile(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    /** {@code <cli> --no-auto-update --version}; a failure is a warning, not an error. */
    private String version(Path cli, List<String> warnings) {
        List<String> cmd = new ArrayList<>(launch(cli));
        cmd.add("--no-auto-update");
        cmd.add("--version");
        ProcessRunner.Result r;
        try {
            r = runner.run(ProcessRunner.Request.of(cmd, null, VERSION_TIMEOUT)
                    .withEnv(ChildEnvironment.TELEMETRY_DISABLED, "true")
                    .withEnv(ChildEnvironment.AUTO_UPDATE, "false"));
        } catch (RuntimeException e) {
            warnings.add("The Copilot CLI's version could not be read (" + e.getMessage() + ").");
            return null;
        }
        String why = null;
        if (r == null) {
            why = "no result";
        } else if (r.notStarted()) {
            why = r.startError();
        } else if (r.timedOut()) {
            why = "no answer within " + VERSION_TIMEOUT.toSeconds() + " seconds";
        } else if (r.exitCode() != 0) {
            why = "exit " + r.exitCode();
        }
        if (why == null) {
            Matcher m = VERSION.matcher(r.out() == null ? "" : r.out());
            if (m.find()) {
                return m.group(1);
            }
            why = "no version number in its output";
        }
        warnings.add("The Copilot CLI's version could not be read (" + why + "); it was not compared with the "
                + "tested versions. Run `aisdlc doctor --probe` to check it.");
        return null;
    }

    /** The command that starts the CLI: a {@code .cmd} or {@code .bat} file runs through {@code cmd.exe /c}. */
    static List<String> launch(Path program) {
        String n = program.getFileName().toString().toLowerCase(Locale.ROOT);
        if (n.endsWith(".cmd") || n.endsWith(".bat")) {
            return List.of("cmd.exe", "/c", program.toString());
        }
        return List.of(program.toString());
    }

    /**
     * {@code compatibility.yaml}'s {@code copilotCli}: the CLI versions the release was tested with. Empty when the file
     * is missing or cannot be read.
     */
    public static List<String> testedCliVersions(Path compatibilityYaml) {
        List<String> out = new ArrayList<>();
        if (compatibilityYaml == null || !Files.isRegularFile(compatibilityYaml)) {
            return out;
        }
        try {
            JsonNode tree = Json.readYamlTree(compatibilityYaml);
            if (tree != null) {
                for (JsonNode v : tree.path("copilotCli")) {
                    if (v.isValueNode() && !v.asText().isBlank()) {
                        out.add(v.asText().strip());
                    }
                }
            }
        } catch (RuntimeException e) {
            return new ArrayList<>();
        }
        return out;
    }

    /** {@code mirror} with any SDK but {@code current} (section 4, O-58): the message names the fix. */
    static EngineException mirrorNeedsCurrent(String sdk) {
        return new EngineException(EngineException.Kind.MIRROR_NEEDS_CURRENT,
                "ui.runtime.source: mirror needs ui.sdk: current, but ui.sdk is '" + (sdk == null ? "" : sdk)
                        + "'. There is no engine JAR for the legacy SDK. Set ui.sdk: current, or "
                        + "ui.runtime.source: cli to use the installed Copilot CLI; then run `aisdlc doctor --probe`.");
    }

    private String variable(String name) {
        String v = environment.get(name);
        if (v != null) {
            return v;
        }
        for (Map.Entry<String, String> e : environment.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static Path pathOf(String s) {
        try {
            return Path.of(s.strip());
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
