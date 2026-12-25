package aisdlc.install;

import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineLocator;
import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.ProcessRunner;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

/**
 * {@code aisdlc doctor} (spec 15.2): one line per check, {@code OK}, {@code WARN}, {@code FAIL} or {@code INFO}. It makes
 * no model call and changes nothing. WP25's probe builds on the same parts: {@link CopilotCli}, {@link ProtocolPing},
 * {@link InstallInfo} and {@link #compatibility()}.
 */
public final class Doctor {

    private static final Pattern JAVA_VERSION = Pattern.compile("Java version:\\s*(\\d+)");
    private static final Pattern MAVEN_HOME = Pattern.compile("Maven home:\\s*(.+)");
    private static final int SERVICE_JAVA_DEFAULT = 25;

    private final InstallEnvironment env;
    private final Locations locations;
    private final Config config;
    private final String configProblem;
    private final JsonNode compat;
    private final InstallInfo record;
    private final Path repoRoot;

    public Doctor(InstallEnvironment env) {
        this(env, env.locations());
    }

    /** With the platform home and team kit to check named (setup and update check the version they just installed). */
    public Doctor(InstallEnvironment env, Locations locations) {
        this.env = env;
        this.locations = locations;
        this.repoRoot = Git.findRepoRoot(env.workDir());
        Config c = null;
        String problem = null;
        try {
            c = Config.load(repoRoot != null ? repoRoot : env.userHome().root(), locations);
        } catch (RuntimeException e) {
            problem = e.getMessage();
        }
        this.config = c;
        this.configProblem = problem;
        this.compat = readCompat(locations);
        this.record = InstallInfo.read(env.userHome().installJson());
    }

    private static JsonNode readCompat(Locations loc) {
        Path f = loc.platformFile("compatibility.yaml");
        if (f == null || !Files.isRegularFile(f)) {
            return null;
        }
        try {
            return Json.readYamlTree(f);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** {@code platform/compatibility.yaml} as a tree, or null when there is none. */
    public JsonNode compatibility() {
        return compat;
    }

    public DoctorReport run() {
        List<DoctorCheck> checks = new ArrayList<>();
        checks.add(javaCheck());
        String[] mavenHome = new String[1];
        checks.add(serviceJdkCheck(mavenHome));
        CopilotCli cli = env.copilot();
        String copilotVersion = null;
        if (cli == null) {
            checks.add(DoctorCheck.fail("copilot", "Copilot CLI", "not found on the PATH (set AISDLC_COPILOT to its path)"));
        } else {
            var v = cli.version();
            if (v.isPresent()) {
                copilotVersion = v.get();
                checks.add(DoctorCheck.ok("copilot", "Copilot CLI version", copilotVersion));
            } else {
                checks.add(DoctorCheck.fail("copilot", "Copilot CLI version", "`copilot --no-auto-update --version` gave no version"));
            }
            checks.add(protocolCheck(cli));
        }
        checks.add(versionsCheck(copilotVersion));
        checks.addAll(pathChecks());
        checks.addAll(new FolderChecks(env, record).run());
        checks.addAll(pluginChecks(cli));
        checks.add(settingsCheck());
        checks.add(mirrorCheck(mavenHome[0]));
        checks.add(configCheck());
        checks.add(guardsCheck());
        Path knowledgeTeam = knowledgeTeamDir();
        checks.addAll(new KnowledgeChecks(env, knowledgeConfig(knowledgeTeam), knowledgeTeam, record).run());
        checks.addAll(uiChecks());
        return new DoctorReport(checks);
    }

    /** The team kit whose knowledge folder doctor lists: the one of the locations, else install.json's. */
    private Path knowledgeTeamDir() {
        if (locations.teamDir() != null) {
            return locations.teamDir();
        }
        return record != null && record.team != null && record.team.dir != null ? Path.of(record.team.dir) : null;
    }

    /**
     * The configuration with that team kit's level, where {@code knowledge.sources} is set: doctor's own when its
     * locations name the same kit (the usual case: {@code aisdlc.cmd} sets {@code AISDLC_TEAM_DIR}).
     */
    private Config knowledgeConfig(Path teamDir) {
        if (config == null || teamDir == null || teamDir.equals(locations.teamDir())) {
            return config;
        }
        try {
            return Config.load(repoRoot != null ? repoRoot : env.userHome().root(),
                    new Locations(locations.platformHome(), teamDir, env.userHome().root()));
        } catch (RuntimeException e) {
            return config;
        }
    }

    // ---- the UI (1c spec 14.4) -----------------------------------------------------------------------------------

    /** The raw ping's answer, kept for the UI's SDK check: null when no ping ran (no CLI). */
    private ProtocolPing.Result ping;

    private List<DoctorCheck> uiChecks() {
        List<DoctorCheck> out = new ArrayList<>();
        out.add(uiJarCheck());
        out.add(uiSdkCheck());
        out.add(uiEngineCheck());
        out.add(uiRunningCheck());
        return out;
    }

    /** {@code <user home>\bin\aisdlc-ui.jar} exists and has the tool jar's version (the version of this install). */
    private DoctorCheck uiJarCheck() {
        String title = "The UI jar is present and has the tool jar's version";
        Path jar = env.userHome().uiJar();
        if (!Files.isRegularFile(jar)) {
            return DoctorCheck.fail("ui-jar", title, jar + " is missing; run: aisdlc setup --team <name>");
        }
        String want = record != null && record.version != null ? record.version : compat == null ? null : compat.path("release").asText(null);
        String have = JarVersion.of(jar);
        if (have == null) {
            return DoctorCheck.warn("ui-jar", title, jar + " is there, but its manifest names no version (is it a jar of aisdlc-ui?)");
        }
        if (want == null) {
            return DoctorCheck.ok("ui-jar", title, "version " + have + " (no install.json or compatibility.yaml to compare with)");
        }
        return have.equals(want) ? DoctorCheck.ok("ui-jar", title, "version " + have)
                : DoctorCheck.fail("ui-jar", title, jar + " is version " + have + ", but " + want + " is installed; run: aisdlc update");
    }

    /** {@code ui.sdk}'s protocol range (compatibility.yaml) holds the protocol of the raw ping. */
    private DoctorCheck uiSdkCheck() {
        String title = "ui.sdk accepts the Copilot CLI's protocol";
        String sdk = config == null ? "legacy" : config.getString("ui.sdk", "legacy").strip().toLowerCase(java.util.Locale.ROOT);
        if (ping == null || !ping.ok() || ping.protocolVersion() == null) {
            return DoctorCheck.info("ui-sdk", title, "not checked: the raw ping gave no protocol");
        }
        int v = ping.protocolVersion();
        if (compat == null) {
            return DoctorCheck.info("ui-sdk", title, "ui.sdk is " + sdk + ", the CLI speaks protocol " + v + "; no compatibility.yaml to compare with");
        }
        JsonNode range = compat.path("protocols").path(sdk);
        if (!range.isArray()) {
            return DoctorCheck.warn("ui-sdk", title, "ui.sdk is '" + sdk + "', which is neither legacy nor current; run: aisdlc doctor --probe");
        }
        return contains(range, v)
                ? DoctorCheck.ok("ui-sdk", title, "ui.sdk is " + sdk + ", which accepts protocols " + range + "; the CLI speaks " + v)
                : DoctorCheck.warn("ui-sdk", title, "ui.sdk is " + sdk + ", which accepts protocols " + range + ", but the CLI speaks "
                        + v + ": the UI cannot drive it. Run: aisdlc doctor --probe (check 1 writes ui.sdk), or set ui.sdk and"
                        + " ui.runtime.source in platform.local.yaml");
    }

    /** {@code cli}: the UI's locator finds the CLI. {@code mirror}: ui.sdk is current and runtime\ holds the matching engine JAR. */
    private DoctorCheck uiEngineCheck() {
        String title = "The UI's engine source";
        String sdk = config == null ? "legacy" : config.getString("ui.sdk", "legacy").strip();
        String source = config == null ? "cli" : config.getString("ui.runtime.source", "cli").strip();
        String cliPath = config == null ? "" : config.getString("ui.runtime.cliPath", "").strip();
        String mode = config == null ? "in-process" : config.getString("ui.runtime.mode", "in-process").strip();
        java.util.Map<String, String> pathOnly = new java.util.LinkedHashMap<>();
        String path = env.env().apply("PATH") != null ? env.env().apply("PATH") : env.env().apply("Path");
        if (path != null) {
            pathOnly.put("PATH", path);
        }
        EngineLocator locator = new EngineLocator(env.runner(), pathOnly);
        EngineLocator.Located found;
        try {
            found = locator.locate(new EngineLocator.Settings(sdk, source, cliPath, mode), record,
                    compat == null ? List.of() : testedVersions());
        } catch (EngineException e) {
            return DoctorCheck.fail("ui-engine", title, "ui.runtime.source " + source + ": " + e.getMessage());
        }
        if (!found.connection().isMirror()) {
            String text = "ui.runtime.source cli: the Copilot CLI is found by " + found.foundBy()
                    + (found.cliVersion() == null ? "" : " (version " + found.cliVersion() + ")");
            return found.warnings().isEmpty() ? DoctorCheck.ok("ui-engine", title, text)
                    : DoctorCheck.warn("ui-engine", title, text + "; " + String.join(" ", found.warnings()));
        }
        String version = UiRuntime.currentSdkVersion(compat);
        Path runtime = env.userHome().runtimeDir();
        if (version == null) {
            return DoctorCheck.fail("ui-engine", title, "ui.runtime.source mirror: compatibility.yaml names no current SDK (sdk.current),"
                    + " so the engine JAR to look for is not known");
        }
        Path jar = runtime.resolve(UiRuntime.engineJarName(version));
        if (!Files.isRegularFile(jar)) {
            List<Path> others = UiRuntime.engineJars(runtime);
            return DoctorCheck.fail("ui-engine", title, "ui.runtime.source mirror: " + runtime + " has no " + jar.getFileName()
                    + (others.isEmpty() ? "" : " (it holds " + others.stream().map(p -> p.getFileName().toString()).toList() + ")")
                    + "; run: aisdlc update");
        }
        List<Path> jars = UiRuntime.engineJars(runtime);
        return jars.size() == 1
                ? DoctorCheck.ok("ui-engine", title, "ui.runtime.source mirror, ui.sdk current: " + jar.getFileName() + " is in " + runtime)
                : DoctorCheck.warn("ui-engine", title, runtime + " holds more than one engine JAR "
                        + jars.stream().map(p -> p.getFileName().toString()).toList() + "; keep " + jar.getFileName());
    }

    private List<String> testedVersions() {
        List<String> out = new ArrayList<>();
        for (JsonNode v : compat.path("copilotCli")) {
            out.add(v.asText());
        }
        return out;
    }

    /** {@code info}: the port and process when {@code instance.json} names a live process. */
    private DoctorCheck uiRunningCheck() {
        String title = "The UI is running";
        UiInstance i = UiInstance.running(env);
        if (i != null) {
            return DoctorCheck.info("ui-running", title, "yes: process " + i.pid() + ", port " + i.port()
                    + (i.version().isBlank() ? "" : ", version " + i.version()));
        }
        return DoctorCheck.info("ui-running", title, UiInstance.read(env.userHome().uiInstanceFile()) == null ? "no"
                : "no (instance.json names a process that is gone; the UI removes it at its next start)");
    }

    // ---- Java ---------------------------------------------------------------------------------------------------

    private DoctorCheck javaCheck() {
        int f = env.javaFeature();
        String title = "Java for the jar is 17 or later";
        return f >= 17 ? DoctorCheck.ok("java", title, "Java " + f)
                : DoctorCheck.fail("java", title, "Java " + f + " runs the jar; install Java 17 or later");
    }

    private DoctorCheck serviceJdkCheck(String[] mavenHomeOut) {
        String title = "The service build uses JDK 25 (R-25)";
        int want = SERVICE_JAVA_DEFAULT;
        if (compat != null && compat.path("java").path("service").canConvertToInt()) {
            want = compat.path("java").path("service").asInt(SERVICE_JAVA_DEFAULT);
        }
        Path wrapper = repoRoot == null ? null : wrapper(repoRoot);
        if (wrapper == null) {
            return DoctorCheck.info("service-jdk", title, "not in a repo with a Maven wrapper, so not checked here");
        }
        ProcessRunner.Request req = ProcessRunner.Request.of(withArgs(Executables.launch(wrapper), "-v"), repoRoot,
                Duration.ofSeconds(120));
        String javaHome = config == null ? null : config.getString("build.javaHome");
        if (javaHome != null && !javaHome.isBlank()) {
            req = req.withEnv("JAVA_HOME", javaHome);
        }
        ProcessRunner.Result r = env.runner().run(req);
        if (!r.ok()) {
            return DoctorCheck.fail("service-jdk", title, "`" + wrapper.getFileName() + " -v` failed: "
                    + (r.notStarted() ? r.startError() : r.timedOut() ? "timed out" : lastLine(r.out())));
        }
        Matcher home = MAVEN_HOME.matcher(r.out());
        if (home.find()) {
            mavenHomeOut[0] = home.group(1).strip();
        }
        Matcher m = JAVA_VERSION.matcher(r.out());
        if (!m.find()) {
            return DoctorCheck.fail("service-jdk", title, "`mvnw -v` printed no \"Java version\" line");
        }
        int found = Integer.parseInt(m.group(1));
        return found == want ? DoctorCheck.ok("service-jdk", title, "Java " + found + " (" + wrapper.getFileName() + ")")
                : DoctorCheck.fail("service-jdk", title, "the wrapper uses Java " + found + ", not " + want
                        + "; set build.javaHome in platform.yaml or JAVA_HOME");
    }

    private static Path wrapper(Path repo) {
        for (String n : List.of("mvnw.cmd", "mvnw")) {
            Path p = repo.resolve(n);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    private static List<String> withArgs(List<String> cmd, String... args) {
        List<String> all = new ArrayList<>(cmd);
        all.addAll(List.of(args));
        return all;
    }

    // ---- Copilot CLI --------------------------------------------------------------------------------------------

    private DoctorCheck protocolCheck(CopilotCli cli) {
        String title = "Copilot CLI protocol (raw ping, no model call)";
        ProtocolPing.Result p = env.ping().ping(cli.launchCommand());
        this.ping = p;
        if (!p.ok() || p.protocolVersion() == null) {
            return DoctorCheck.warn("copilot-protocol", title, p.message());
        }
        int v = p.protocolVersion();
        if (compat == null) {
            return DoctorCheck.info("copilot-protocol", title, "protocol " + v + "; no compatibility.yaml to compare with");
        }
        if (contains(compat.path("protocols").path("legacy"), v)) {
            return DoctorCheck.ok("copilot-protocol", title, "protocol " + v + ": the legacy SDK ("
                    + compat.path("sdk").path("legacy").asText("") + ") drives it");
        }
        if (contains(compat.path("protocols").path("current"), v)) {
            return DoctorCheck.ok("copilot-protocol", title, "protocol " + v + ": the current SDK ("
                    + compat.path("sdk").path("current").asText("") + ") drives it");
        }
        return DoctorCheck.warn("copilot-protocol", title, "protocol " + v + " is outside the SDK ranges in compatibility.yaml"
                + " (legacy " + compat.path("protocols").path("legacy") + ", current " + compat.path("protocols").path("current")
                + "); the UI cannot drive this CLI");
    }

    private static boolean contains(JsonNode list, int v) {
        for (JsonNode n : list) {
            if (n.asInt(Integer.MIN_VALUE) == v) {
                return true;
            }
        }
        return false;
    }

    private DoctorCheck versionsCheck(String copilotVersion) {
        String title = "Versions tested";
        if (compat == null) {
            return DoctorCheck.warn("versions", title, "no compatibility.yaml in the platform home; nothing to compare with");
        }
        List<String> problems = new ArrayList<>();
        if (copilotVersion != null) {
            boolean tested = false;
            for (JsonNode v : compat.path("copilotCli")) {
                tested |= v.asText().equals(copilotVersion);
            }
            if (!tested) {
                problems.add("Copilot CLI " + copilotVersion + " is not among the tested " + compat.path("copilotCli"));
            }
        }
        String release = compat.path("release").asText("");
        if (record != null && record.version != null && !release.isEmpty()
                && !stripSnapshot(record.version).equals(release)) {
            problems.add("installed version " + record.version + " differs from the platform's release " + release);
        }
        int tool = compat.path("java").path("tool").asInt(0);
        if (tool > 0 && env.javaFeature() > tool) {
            problems.add("the jar runs on Java " + env.javaFeature() + "; it was tested on " + tool);
        }
        return problems.isEmpty()
                ? DoctorCheck.ok("versions", title, "matches compatibility.yaml (release " + release + ")")
                : DoctorCheck.warn("versions", title, String.join("; ", problems));
    }

    private static String stripSnapshot(String v) {
        return v.endsWith("-SNAPSHOT") ? v.substring(0, v.length() - "-SNAPSHOT".length()) : v;
    }

    // ---- paths --------------------------------------------------------------------------------------------------

    private List<DoctorCheck> pathChecks() {
        List<DoctorCheck> out = new ArrayList<>();
        Path bin = env.userHome().binDir();
        String userPath;
        try {
            userPath = env.userEnv().get(UserPath.NAME);
        } catch (RuntimeException e) {
            userPath = null;
            out.add(DoctorCheck.warn("path-env", "aisdlc.cmd is on the user Path", "cannot read the user Path: " + e.getMessage()));
        }
        if (out.isEmpty()) {
            boolean onPath = UserPath.contains(userPath, bin.toString());
            boolean cmd = Files.isRegularFile(bin.resolve(CmdFiles.AISDLC_CMD));
            String title = "aisdlc.cmd is on the user Path";
            if (onPath && cmd) {
                out.add(DoctorCheck.ok("path-env", title, bin.toString()));
            } else {
                out.add(DoctorCheck.fail("path-env", title, (onPath ? "" : bin + " is not on the user Path. ")
                        + (cmd ? "" : bin.resolve(CmdFiles.AISDLC_CMD) + " is missing. ") + "Run: aisdlc setup --team <name>"));
            }
        }
        Path home = locations.platformHome();
        if (home != null && Files.isReadable(home.resolve("platform.yaml"))) {
            out.add(DoctorCheck.ok("platform-home", "Platform home is readable", home.toString()));
        } else {
            out.add(DoctorCheck.fail("platform-home", "Platform home is readable",
                    home == null ? "AISDLC_HOME is not set and the jar is not in a platform home" : home + " has no readable platform.yaml"));
        }
        Path jar = env.userHome().stableJar();
        out.add(Files.isRegularFile(jar) ? DoctorCheck.ok("stable-jar", "The stable jar is present", jar.toString())
                : DoctorCheck.fail("stable-jar", "The stable jar is present", jar + " is missing; run: aisdlc setup --team <name>"));
        if (record != null && record.team != null) {
            Path dir = Path.of(record.team.dir);
            out.add(Files.isRegularFile(dir.resolve("team.yaml"))
                    ? DoctorCheck.ok("team-kit", "The team kit folder is present", dir + " at " + record.team.tag)
                    : DoctorCheck.fail("team-kit", "The team kit folder is present", dir + " has no team.yaml; run: aisdlc setup --team "
                    + record.team.name));
        } else if (locations.teamDir() != null) {
            Path dir = locations.teamDir();
            out.add(Files.isDirectory(dir) ? DoctorCheck.ok("team-kit", "The team kit folder is present", dir.toString())
                    : DoctorCheck.fail("team-kit", "The team kit folder is present", dir + " is missing"));
        } else {
            out.add(DoctorCheck.info("team-kit", "The team kit folder is present", "no team kit is installed"));
        }
        return out;
    }

    // ---- plugins ------------------------------------------------------------------------------------------------

    private List<DoctorCheck> pluginChecks(CopilotCli cli) {
        List<DoctorCheck> out = new ArrayList<>();
        String title = "Plugins are installed in the Copilot CLI";
        if (cli == null) {
            out.add(DoctorCheck.warn("plugins", title, "not checked: the Copilot CLI was not found"));
            return out;
        }
        CopilotCli.Outcome list = cli.pluginList();
        if (!list.ok()) {
            out.add(DoctorCheck.fail("plugins", title, "`copilot plugin list` failed: " + list.reason()));
            return out;
        }
        List<String> wanted = new ArrayList<>(List.of("aisdlc"));
        if (record != null && record.team != null && record.team.plugin != null) {
            wanted.add(record.team.plugin);
        }
        List<String> missing = new ArrayList<>();
        List<String> byDirectory = new ArrayList<>();
        for (String name : wanted) {
            InstallInfo.Plugin p = record == null ? null : record.plugin(name);
            if (p != null && InstallInfo.MODE_DIRECTORY_SETTINGS.equals(p.mode)) {
                byDirectory.add(name);
            } else if (!CopilotCli.lists(list.output(), name)) {
                missing.add(name);
            }
        }
        if (!missing.isEmpty()) {
            out.add(DoctorCheck.fail("plugins", title, "not in `copilot plugin list`: " + String.join(", ", missing)
                    + ". Run: aisdlc setup --team <name>"));
        } else if (!byDirectory.isEmpty()) {
            out.add(DoctorCheck.warn("plugins", title, String.join(", ", byDirectory)
                    + " was not installed by `plugin install`; it loads through the directory-settings fallback"
                    + " (copilot --plugin-dir <folder>)"));
        } else {
            out.add(DoctorCheck.ok("plugins", title, String.join(", ", wanted) + " listed"));
        }
        String warning = list.warning();
        if (warning == null && record != null) {
            for (InstallInfo.Plugin p : record.plugins) {
                if (p.deprecated != null) {
                    warning = p.deprecated;
                    break;
                }
            }
        }
        if (warning != null) {
            out.add(DoctorCheck.warn("plugin-deprecation", "Local plugin installs are deprecated (Q-042)",
                    "the Copilot CLI says: " + warning + " Keep the CLI at its tested version, and check before upgrading it."));
        }
        return out;
    }

    // ---- settings, mirror, configuration, guards -----------------------------------------------------------------

    private DoctorCheck settingsCheck() {
        String title = "COPILOT_AUTO_UPDATE=false in the user environment";
        String v;
        try {
            v = env.userEnv().get("COPILOT_AUTO_UPDATE");
        } catch (RuntimeException e) {
            return DoctorCheck.warn("auto-update", title, "cannot read the user environment: " + e.getMessage());
        }
        return v != null && v.strip().equalsIgnoreCase("false") ? DoctorCheck.ok("auto-update", title, "set")
                : DoctorCheck.fail("auto-update", title, (v == null ? "not set" : "is '" + v + "'")
                + "; the CLI could update itself from github.com. Run: aisdlc setup --team <name>");
    }

    private DoctorCheck mirrorCheck(String mavenHomeFromWrapper) {
        String title = "Maven mirror with mirrorOf *";
        List<Path> files = new ArrayList<>();
        files.add(env.userProfile().resolve(".m2").resolve("settings.xml"));
        String mh = mavenHomeFromWrapper;
        if (mh == null || mh.isBlank()) {
            for (String n : List.of("MAVEN_HOME", "M2_HOME")) {
                String v = env.env().apply(n);
                if (v != null && !v.isBlank()) {
                    mh = v;
                    break;
                }
            }
        }
        if (mh != null && !mh.isBlank()) {
            files.add(Path.of(mh).resolve("conf").resolve("settings.xml"));
        }
        List<String> seen = new ArrayList<>();
        for (Path f : files) {
            if (!Files.isRegularFile(f)) {
                continue;
            }
            seen.add(f.toString());
            if (hasCatchAllMirror(f)) {
                return DoctorCheck.ok("maven-mirror", title, f.toString());
            }
        }
        return DoctorCheck.warn("maven-mirror", title, seen.isEmpty()
                ? "no settings.xml found (looked in " + files + "); the VDI needs a mirror with mirrorOf *"
                : "no mirror with mirrorOf * in " + seen);
    }

    static boolean hasCatchAllMirror(Path settings) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setExpandEntityReferences(false);
            Document d = f.newDocumentBuilder().parse(settings.toFile());
            NodeList nodes = d.getElementsByTagName("mirrorOf");
            for (int i = 0; i < nodes.getLength(); i++) {
                if (nodes.item(i).getTextContent().strip().equals("*")) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private DoctorCheck configCheck() {
        String title = "Configuration loads without warnings";
        if (config == null) {
            return DoctorCheck.fail("config", title, configProblem);
        }
        List<String> w = config.warnings();
        return w.isEmpty() ? DoctorCheck.ok("config", title, "")
                : DoctorCheck.warn("config", title, String.join("; ", w));
    }

    private DoctorCheck guardsCheck() {
        String form = config == null ? "java" : config.getString("guards.form", "java");
        String title = "Guards: guards.form is " + form;
        if (form.equals("java")) {
            String path = env.env().apply("PATH") != null ? env.env().apply("PATH") : env.env().apply("Path");
            Path java = Executables.find("java", path);
            return java != null ? DoctorCheck.ok("guards", title, "java found at " + java)
                    : DoctorCheck.fail("guards", title, "the java form runs `java -jar`, but java is not on the PATH");
        }
        Path script = locations.platformFile("guards/guard.ps1");
        return script != null && Files.isRegularFile(script) ? DoctorCheck.ok("guards", title, script.toString())
                : DoctorCheck.fail("guards", title, "guards/guard.ps1 is missing from the platform home");
    }

    private static String lastLine(String out) {
        if (out == null || out.isBlank()) {
            return "no output";
        }
        String[] lines = out.strip().split("\n");
        return lines[lines.length - 1].strip();
    }

}
