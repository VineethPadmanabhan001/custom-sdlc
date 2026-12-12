package probe;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.copilot.CopilotClient;
import com.microsoft.copilot.CopilotSession;
import com.microsoft.copilot.generated.AssistantMessageEvent;
import com.microsoft.copilot.generated.AssistantUsageEvent;
import com.microsoft.copilot.generated.SessionCustomAgentsUpdatedEvent;
import com.microsoft.copilot.generated.SessionEvent;
import com.microsoft.copilot.generated.SessionSkillsLoadedEvent;
import com.microsoft.copilot.generated.SkillInvokedEvent;
import com.microsoft.copilot.generated.SubagentStartedEvent;
import com.microsoft.copilot.rpc.GetAuthStatusResponse;
import com.microsoft.copilot.rpc.GetStatusResponse;
import com.microsoft.copilot.rpc.MessageOptions;
import com.microsoft.copilot.rpc.PermissionHandler;
import com.microsoft.copilot.rpc.PermissionRequestResult;
import com.microsoft.copilot.rpc.PingResponse;

import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Spike probe for the Copilot Java SDK (design.md section 9, checks 1, 2, 4 and 9).
 * A plain console program. Every step is printed and copied to out/sdk-probe-MODE-TIME.txt.
 * Every prompt is a few words, to save credits.
 */
public final class SdkProbe {

    // ------------------------------------------------------------------ constants
    static final String[] WANT_MODELS = {"claude-opus-5.5", "claude-sonnet-5.5", "claude-haiku-5.5"};
    static final String SKILL = "spike-hello";
    static final String SKILL_OK = "SPIKE-SKILL-OK";
    static final String PLUGIN_NAME = "aisdlc-spike";
    static final String AGENT = "marker-echo";
    static final String AGENT_CONTROL = "marker-echo-control";
    static final String MARKER = "SPIKE-MARKER-7Q2";
    static final int MAX_TURN_SECONDS = 200;

    static final ObjectMapper JSON = newMapper();

    private static ObjectMapper newMapper() {
        ObjectMapper m = new ObjectMapper();
        try {
            m.findAndRegisterModules();
        } catch (Throwable t) {
            // Dates may print in a plainer form. Not important.
        }
        return m;
    }

    // ------------------------------------------------------------------ output
    static PrintWriter file;
    static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    static synchronized void log(String s) {
        System.out.println(s);
        if (file != null) {
            file.println(s);
            file.flush();
        }
    }

    static void section(String title) {
        log("");
        log("==== " + title + " ====");
    }

    static void note(String s) {
        log("  " + s);
    }

    static void failure(String step, Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        log("  !! FAILED: " + step);
        for (String line : sw.toString().split("\\R")) {
            log("  !!   " + line);
        }
    }

    static String cut(String s, int max) {
        if (s == null) {
            return "null";
        }
        String flat = s.replaceAll("\\s*\\R\\s*", " / ").trim();
        return flat.length() <= max ? flat : flat.substring(0, max) + "...(" + flat.length() + " chars)";
    }

    static String json(Object o, int max) {
        try {
            return cut(JSON.writeValueAsString(o), max);
        } catch (Throwable t) {
            return "(not printable: " + t + ")";
        }
    }

    /** Hides a user name and password inside a URL such as http://user:pass@host:port. */
    static String redactUrl(String v) {
        return v == null ? null : v.replaceAll("(?<=//)[^/@\\s]+@", "***@");
    }

    // ------------------------------------------------------------------ results
    static final Map<String, String> RESULT = new LinkedHashMap<>();

    static void result(String key, String status, String text) {
        RESULT.put(key, status + "  " + text);
        log("  >> " + key + ": " + status + "  " + text);
    }

    // ------------------------------------------------------------------ arguments
    static final class Args {
        String mode = "X";
        Path skills = Path.of("..", "cli", "plugin", "skills");
        Path agents = Path.of("..", "cli", "plugin", "agents");
        Path repo;
        Path instructions;
        Path out = Path.of("out");
        List<Path> plugins = new ArrayList<>();
        String connection = "inprocess";
        String cliPath;
        boolean approveAll;
        boolean skipPrompts;
        boolean noControl;
        String model;
        String resumeId;
    }

    static Args parse(String[] argv) {
        Args a = new Args();
        for (int i = 0; i < argv.length; i++) {
            String k = argv[i];
            switch (k) {
                case "--mode" -> a.mode = argv[++i];
                case "--skills" -> a.skills = Path.of(argv[++i]);
                case "--agents" -> a.agents = Path.of(argv[++i]);
                case "--repo" -> a.repo = Path.of(argv[++i]);
                case "--instructions" -> a.instructions = Path.of(argv[++i]);
                case "--out" -> a.out = Path.of(argv[++i]);
                case "--plugin" -> a.plugins.add(Path.of(argv[++i]));
                case "--connection" -> a.connection = argv[++i];
                case "--cli-path" -> a.cliPath = argv[++i];
                case "--model" -> a.model = argv[++i];
                case "--resume-id" -> a.resumeId = argv[++i];
                case "--approve-all" -> a.approveAll = true;
                case "--skip-prompts" -> a.skipPrompts = true;
                case "--no-control" -> a.noControl = true;
                default -> throw new IllegalArgumentException("Unknown argument: " + k);
            }
        }
        if (a.repo == null) {
            throw new IllegalArgumentException("--repo <scratch repo folder> is required");
        }
        if ("installed".equalsIgnoreCase(a.connection) && (a.cliPath == null || a.cliPath.isBlank())) {
            throw new IllegalArgumentException("--connection installed needs --cli-path <copilot.exe>");
        }
        a.skills = a.skills.toAbsolutePath().normalize();
        a.agents = a.agents.toAbsolutePath().normalize();
        a.repo = a.repo.toAbsolutePath().normalize();
        a.instructions = (a.instructions == null ? a.repo : a.instructions).toAbsolutePath().normalize();
        a.out = a.out.toAbsolutePath().normalize();
        a.plugins.replaceAll(p -> p.toAbsolutePath().normalize());
        return a;
    }

    // ------------------------------------------------------------------ per-session state
    static final class Turn {
        final String label;
        final List<String> texts = new CopyOnWriteArrayList<>();
        final Set<String> subagents = ConcurrentHashMap.newKeySet();
        final Set<String> skillsInvoked = ConcurrentHashMap.newKeySet();
        volatile int usageEvents;
        volatile int usageWithModelAndTokens;
        volatile String sessionId;

        Turn(String label) {
            this.label = label;
        }
    }

    static void onEvent(Turn t, SessionEvent ev) {
        String detail;
        try {
            detail = describe(t, ev);
        } catch (Throwable x) {
            detail = "(could not describe: " + x + ")";
        }
        log("  [" + LocalDateTime.now().format(CLOCK) + "] " + t.label + " EVENT " + ev.getType() + " " + detail);
    }

    static String describe(Turn t, SessionEvent ev) {
        if (ev instanceof AssistantUsageEvent e) {
            var d = e.getData();
            t.usageEvents++;
            if (d.model() != null && (d.inputTokens() != null || d.outputTokens() != null)) {
                t.usageWithModelAndTokens++;
            }
            return "model=" + d.model() + " in=" + d.inputTokens() + " out=" + d.outputTokens() + " cacheRead="
                    + d.cacheReadTokens() + " reasoning=" + d.reasoningTokens() + " cost=" + d.cost()
                    + " initiator=" + d.initiator();
        }
        if (ev instanceof AssistantMessageEvent e) {
            var d = e.getData();
            if (d.content() != null && !d.content().isBlank()) {
                t.texts.add(d.content());
            }
            return "model=" + d.model() + " text=" + cut(d.content(), 200);
        }
        if (ev instanceof SubagentStartedEvent e) {
            var d = e.getData();
            t.subagents.add(String.valueOf(d.agentName()));
            return "agent=" + d.agentName() + " model=" + d.model() + " type=" + d.agentType();
        }
        if (ev instanceof SkillInvokedEvent e) {
            var d = e.getData();
            t.skillsInvoked.add(String.valueOf(d.name()));
            return "skill=" + d.name() + " trigger=" + d.trigger() + " model=" + d.model() + " path=" + d.path();
        }
        if (ev instanceof SessionSkillsLoadedEvent e) {
            var d = e.getData();
            String names = d.skills() == null ? "none" : d.skills().stream()
                    .map(s -> s.name() + "(" + s.source() + ",enabled=" + s.enabled() + ")")
                    .collect(Collectors.joining(", "));
            JsonNode dj = JSON.valueToTree(d);
            return "skills=[" + names + "] warnings=" + dj.path("warnings") + " errors=" + dj.path("errors");
        }
        if (ev instanceof SessionCustomAgentsUpdatedEvent e) {
            var d = e.getData();
            String names = d.agents() == null ? "none" : d.agents().stream()
                    .map(s -> s.name() + "(" + s.source() + ",model=" + s.model() + ")")
                    .collect(Collectors.joining(", "));
            return "agents=[" + names + "] warnings=" + d.warnings() + " errors=" + d.errors();
        }
        return json(ev, 300);
    }

    // ------------------------------------------------------------------ helpers
    static <T> T await(CompletableFuture<T> f, int seconds) throws Exception {
        try {
            return f.get(seconds, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception ex) {
                throw ex;
            }
            throw e;
        }
    }

    static PermissionHandler permissions(Args a) {
        return (request, invocation) -> {
            String kind = request.getKind();
            boolean ok = a.approveAll || "read".equals(kind);
            log("  PERMISSION request kind=" + kind + " -> " + (ok ? "approved" : "refused (rerun with --approve-all to allow)"));
            return CompletableFuture.completedFuture(
                    ok ? PermissionRequestResult.approveOnce() : PermissionRequestResult.reject("refused by the probe"));
        };
    }

    static void stopClient(CopilotClient c, String what) {
        try {
            await(c.stop(), 60);
            note(what + ": client stopped");
        } catch (Throwable t) {
            failure(what + ": stop", t);
        }
    }

    static List<String> dirs(Path p) {
        return List.of(p.toString());
    }

    /** Names (and a few fields) of the skills the session reports. */
    static List<String> listSkills(CopilotSession s) {
        List<String> names = new ArrayList<>();
        try {
            try {
                await(s.getRpc().skills.ensureLoaded(), 60);
            } catch (Throwable t) {
                note("skills.ensureLoaded failed (continuing): " + t);
            }
            var res = await(s.getRpc().skills.list(), 60);
            JsonNode arr = JSON.valueToTree(res).path("skills");
            for (JsonNode n : arr) {
                names.add(n.path("name").asText());
                note("skill: " + n.path("name").asText() + " | source=" + n.path("source").asText() + " | enabled="
                        + n.path("enabled").asText() + " | userInvocable=" + n.path("userInvocable").asText()
                        + " | path=" + n.path("path").asText());
            }
            if (arr.size() == 0) {
                note("skills.list returned no skills");
            }
            Object diag = SdkAdapter.skillsDiagnostics(s);
            note("skills diagnostics: " + json(diag, 400));
        } catch (Throwable t) {
            failure("skills.list", t);
        }
        return names;
    }

    static List<String> listAgents(CopilotSession s) {
        List<String> names = new ArrayList<>();
        try {
            var agents = await(s.listAgents(), 60);
            JsonNode arr = JSON.valueToTree(agents);
            for (JsonNode n : arr) {
                names.add(n.path("name").asText());
                note("agent: " + n.path("name").asText() + " | source=" + n.path("source").asText() + " | model="
                        + n.path("model").asText() + " | path=" + n.path("path").asText());
            }
            if (arr.size() == 0) {
                note("listAgents returned no agents");
            }
            var current = await(s.getCurrentAgent(), 60);
            note("current agent: " + (current == null ? "(none, default agent)" : json(current, 200)));
        } catch (Throwable t) {
            failure("listAgents", t);
        }
        return names;
    }

    static boolean hasName(List<String> names, String want) {
        for (String n : names) {
            if (n != null && (n.equals(want) || n.endsWith(":" + want) || n.endsWith("/" + want))) {
                return true;
            }
        }
        return false;
    }

    /** Sends one tiny prompt. Returns all assistant text seen (final reply plus any other message), or null on failure. */
    static String send(CopilotSession s, Turn t, String prompt) {
        t.texts.clear();
        log("  PROMPT (" + t.label + "): " + prompt);
        try {
            long t0 = System.currentTimeMillis();
            AssistantMessageEvent last = await(
                    s.sendAndWait(new MessageOptions().setPrompt(prompt), MAX_TURN_SECONDS * 1000L), MAX_TURN_SECONDS + 20);
            StringBuilder all = new StringBuilder();
            if (last != null && last.getData() != null && last.getData().content() != null) {
                all.append(last.getData().content());
            }
            for (String x : t.texts) {
                all.append('\n').append(x);
            }
            log("  REPLY (" + t.label + ", " + (System.currentTimeMillis() - t0) + " ms): " + cut(all.toString(), 400));
            return all.toString();
        } catch (Throwable x) {
            failure("send (" + t.label + ")", x);
            return null;
        }
    }

    static void closeSession(CopilotSession s, Turn t) {
        try {
            if (s != null) {
                s.close();
            }
        } catch (Throwable x) {
            failure("session close (" + t.label + ")", x);
        }
    }

    static boolean has(String text, String needle) {
        return text != null && text.contains(needle);
    }

    // ------------------------------------------------------------------ step 0: environment
    static void stepEnvironment(Args a) {
        section("STEP 0: environment");
        note("probe mode label: " + a.mode + " | connection: " + a.connection);
        note("java: " + System.getProperty("java.version") + " | " + System.getProperty("java.vendor") + " | "
                + System.getProperty("java.home"));
        note("os: " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                + System.getProperty("os.arch"));
        note("user.home: " + System.getProperty("user.home") + " | java.io.tmpdir: " + System.getProperty("java.io.tmpdir"));
        note("cwd: " + Path.of("").toAbsolutePath());
        note("skills folder: " + a.skills + " | exists=" + Files.isDirectory(a.skills));
        note("agents folder: " + a.agents + " | exists=" + Files.isDirectory(a.agents));
        note("repo (working directory): " + a.repo + " | exists=" + Files.isDirectory(a.repo));
        note("instructions folder: " + a.instructions + " | exists=" + Files.isDirectory(a.instructions));
        note("plugin folders: " + (a.plugins.isEmpty() ? "(none)" : a.plugins.toString()));
        listFolder("skills", a.skills);
        listFolder("agents", a.agents);
        Path instr = a.repo.resolve(".github").resolve("copilot-instructions.md");
        note("repo instruction file: " + instr + " | exists=" + Files.isRegularFile(instr));

        log("  -- environment variables that matter (values of proxy variables have any user:password hidden)");
        String[] plain = {"COPILOT_CLI_PATH", "COPILOT_HOME", "COPILOT_TELEMETRY_DISABLED", "COPILOT_GITHUB_TELEMETRY_DISABLED",
                "COPILOT_SDK_DEFAULT_CONNECTION", "HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY", "ALL_PROXY", "http_proxy",
                "https_proxy", "no_proxy", "NODE_EXTRA_CA_CERTS", "SSL_CERT_FILE", "SSL_CERT_DIR", "REQUESTS_CA_BUNDLE",
                "CURL_CA_BUNDLE", "NODE_TLS_REJECT_UNAUTHORIZED", "NODE_OPTIONS", "JAVA_TOOL_OPTIONS", "LOADER_PATH"};
        for (String k : plain) {
            String v = System.getenv(k);
            note(k + " = " + (v == null ? "(not set)" : redactUrl(v)));
        }
        log("  -- variables that would override the CLI sign-in (value never printed)");
        for (String k : new String[]{"COPILOT_GITHUB_TOKEN", "GH_TOKEN", "GITHUB_TOKEN", "COPILOT_SDK_AUTH_TOKEN"}) {
            note(k + " = " + (System.getenv(k) == null ? "(not set)" : "(SET)"));
        }
        for (String k : new String[]{"https.proxyHost", "http.proxyHost", "javax.net.ssl.trustStore", "loader.path",
                "jna.tmpdir", "jna.boot.library.path"}) {
            String v = System.getProperty(k);
            note("java property " + k + " = " + (v == null ? "(not set)" : redactUrl(v)));
        }
        if (!"true".equalsIgnoreCase(String.valueOf(System.getenv("COPILOT_TELEMETRY_DISABLED")))) {
            note("WARNING: COPILOT_TELEMETRY_DISABLED is not 'true'. In-process mode reads it from this process's own environment, so set it before starting Java (run-probe.ps1 does).");
        }
        String where = findOnPath();
        note("copilot on PATH: " + (where == null ? "(not found)" : where) + " (the SDK's last-resort source)");
        note("CLI 1.0.96 is the CLI you are signed in with; the engine inside the SDK has its own version (see STEP 2).");
    }

    static void listFolder(String what, Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir, 2)) {
            List<String> found = s.filter(Files::isRegularFile).map(p -> dir.relativize(p).toString()).sorted()
                    .collect(Collectors.toList());
            note(what + " files: " + found);
        } catch (Throwable t) {
            note("could not list " + what + ": " + t);
        }
    }

    static String findOnPath() {
        String path = System.getenv("PATH");
        if (path == null) {
            return null;
        }
        for (String dir : path.split(java.io.File.pathSeparator)) {
            for (String name : new String[]{"copilot.exe", "copilot.cmd", "copilot.bat", "copilot"}) {
                try {
                    Path p = Path.of(dir, name);
                    if (Files.isRegularFile(p)) {
                        return p.toString();
                    }
                } catch (Throwable ignored) {
                    // bad PATH entry
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ step 1: where is the engine
    static String classifier = "win32-x64";

    static void stepEngine(Args a) {
        if ("installed".equalsIgnoreCase(a.connection)) {
            stepInstalledCli(a);
            return;
        }
        section("STEP 1: where the SDK finds the engine (before the client starts)");
        ClassLoader cl = CopilotClient.class.getClassLoader();
        note("SDK class loader: " + cl);
        try {
            URL where = CopilotClient.class.getProtectionDomain().getCodeSource().getLocation();
            note("SDK loaded from: " + where);
        } catch (Throwable t) {
            note("SDK location unknown: " + t);
        }
        String cp = System.getProperty("java.class.path", "");
        note("java.class.path (first 400 chars): " + cut(cp, 400));

        Class<?> detector = null;
        Class<?> loader = null;
        try {
            detector = Class.forName("com.microsoft.copilot.ffi.PlatformDetector");
            classifier = String.valueOf(detector.getMethod("detectClassifier").invoke(null));
        } catch (Throwable t) {
            note("could not ask the SDK for the platform classifier (using " + classifier + "): " + t);
        }
        note("platform classifier: " + classifier);
        try {
            loader = Class.forName("com.microsoft.copilot.ffi.NativeRuntimeLoader");
        } catch (Throwable t) {
            failure("find NativeRuntimeLoader (an internal class; the name may differ in this SDK version)", t);
        }

        showResource(cl, "copilot-runtime.properties", true);
        showResource(cl, "native/" + classifier + "/platform.properties", true);
        showResource(cl, "native/" + classifier + "/runtime.node", false);
        showResource(cl, "native/" + classifier + "/copilot.exe", false);
        showResource(cl, "native/" + classifier + "/runtime-assets.list", false);

        String cli = System.getenv("COPILOT_CLI_PATH");
        if (cli != null && !cli.isBlank()) {
            Path p = Path.of(cli);
            note("COPILOT_CLI_PATH is set. file exists=" + Files.isRegularFile(p) + " | runtime.node beside it="
                    + Files.isRegularFile(p.toAbsolutePath().getParent().resolve("runtime.node")));
            note("(the SDK wants COPILOT_CLI_PATH to be an existing non-empty FILE with runtime.node in the same folder: copilot.exe in older engines, copilot-runtime.exe in 2.0.12)");
        }

        if (loader == null) {
            result("1a engine found", "UNKNOWN", "could not call the SDK's loader; see the error above. STEP 2 still tells you if it starts");
            return;
        }
        Path runtimeNode = null;
        try {
            Object r = loader.getMethod("resolve").invoke(null);
            runtimeNode = (Path) r;
            note("NativeRuntimeLoader.resolve() -> " + runtimeNode);
            note("   (a path under .copilot\\runtime-cache means it was unpacked from a JAR on the class path;"
                    + " a path from COPILOT_CLI_PATH means the installed option)");
        } catch (InvocationTargetException e) {
            failure("NativeRuntimeLoader.resolve()", e.getCause() == null ? e : e.getCause());
        } catch (Throwable t) {
            failure("NativeRuntimeLoader.resolve()", t);
        }
        Path entry = null;
        try {
            Object r = loader.getMethod("resolveEntrypoint").invoke(null);
            entry = (Path) r;
            note("NativeRuntimeLoader.resolveEntrypoint() -> " + entry + " (the executable the in-process engine starts as its embedded host)");
        } catch (InvocationTargetException e) {
            note("NativeRuntimeLoader.resolveEntrypoint() found no copilot.exe: " + (e.getCause() == null ? e : e.getCause()).getMessage() + " (fine for engine 2.0.12, which has none; in-process start needs it only when COPILOT_CLI_PATH is set)");
        } catch (Throwable t) {
            note("NativeRuntimeLoader.resolveEntrypoint() not callable: " + t);
        }
        try {
            Object r = loader.getMethod("resolveRuntimeWrapper").invoke(null);
            note("NativeRuntimeLoader.resolveRuntimeWrapper() -> " + r + " (the executable the SDK would spawn for --connection stdio)");
        } catch (InvocationTargetException e) {
            note("resolveRuntimeWrapper failed: " + (e.getCause() == null ? e : e.getCause()));
        } catch (Throwable t) {
            note("resolveRuntimeWrapper not callable: " + t);
        }
        try {
            Object r = loader.getMethod("findRuntimeOnPath").invoke(null);
            note("PATH fallback (copilot on PATH with runtime.node beside it): " + r);
        } catch (Throwable t) {
            note("PATH fallback check not available: " + t);
        }
        if (runtimeNode != null) {
            listTree("engine folder", runtimeNode.getParent(), 3);
        }
        if (runtimeNode != null && Files.isRegularFile(runtimeNode)) {
            result("1a engine found", "PASS", "runtime.node is on disk (" + runtimeNode.getParent() + ")"
                    + (entry == null ? "; no copilot.exe, which engine 2.0.12 does not carry" : "; copilot.exe present"));
        } else {
            result("1a engine found", "FAIL", "runtime.node missing; see errors above");
        }
    }

    // ------------------------------------------------------------------ mode D: the installed CLI
    static void stepInstalledCli(Args a) {
        section("STEP 1: the installed Copilot CLI (mode D: no engine JAR is used)");
        note("SDK flavour: " + SdkAdapter.FLAVOR);
        note("SDK class loader: " + CopilotClient.class.getClassLoader());
        try {
            note("SDK loaded from: " + CopilotClient.class.getProtectionDomain().getCodeSource().getLocation());
        } catch (Throwable t) {
            note("SDK location unknown: " + t);
        }
        note("class path has an engine JAR: " + System.getProperty("java.class.path", "").contains("copilot-sdk-runtime")
                + " (must be false in mode D)");
        Path cli = Path.of(a.cliPath);
        note("CLI path: " + cli + " | is a file=" + Files.isRegularFile(cli));
        if (!Files.isRegularFile(cli)) {
            result("1a engine found", "FAIL", "the installed CLI path is not a file");
            return;
        }
        String name = cli.getFileName().toString().toLowerCase();
        if (!name.endsWith(".exe")) {
            note("NOTE: this is not an .exe (" + name + "). The SDK starts the path directly. A .cmd or .ps1 shim may not start;"
                    + " a .js file is run with node. If start fails here, try the real copilot.exe or the .js file the shim calls.");
        }
        String version = runForOutput(a, 30, a.cliPath, "--version");
        note("`copilot --version` says: " + cut(version, 200));
        result("1a engine found", "PASS", "installed CLI present; reports: " + cut(version, 80));
        rawProtocol(a);
    }

    static String lastCliProtocol = "unknown";
    static String gConnection = "";

    /** Runs a command, returns its combined output (or an error text). Does not start Copilot sessions. */
    static String runForOutput(Args a, int seconds, String... command) {
        try {
            List<String> cmd = new ArrayList<>(List.of(command));
            if (command[0].toLowerCase().endsWith(".cmd") || command[0].toLowerCase().endsWith(".bat")) {
                cmd.add(0, "/c");
                cmd.add(0, "cmd");
            } else if (command[0].toLowerCase().endsWith(".js")) {
                cmd.add(0, "node");
            }
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            Thread reader = null;
            StringBuilder sb = new StringBuilder();
            reader = new Thread(() -> {
                try (InputStream in = p.getInputStream()) {
                    sb.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                } catch (Throwable ignored) {
                    // process ended
                }
            });
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "(timed out after " + seconds + " s) " + sb;
            }
            reader.join(2000);
            return sb.toString().trim();
        } catch (Throwable t) {
            return "(could not run: " + t + ")";
        }
    }

    /**
     * Independent of the SDK: start the installed CLI the way the SDK does (--server --stdio), send one JSON-RPC
     * "ping" with Content-Length framing, and read the protocol version out of the answer. This works even when the
     * SDK would refuse to connect, so the number is always printed.
     */
    static void rawProtocol(Args a) {
        log("  -- raw protocol check: start the CLI with --server --no-auto-update --stdio and send one ping (no model call)");
        Process p = null;
        try {
            List<String> cmd = new ArrayList<>();
            String lower = a.cliPath.toLowerCase();
            if (lower.endsWith(".cmd") || lower.endsWith(".bat")) {
                cmd.add("cmd");
                cmd.add("/c");
            } else if (lower.endsWith(".js")) {
                cmd.add("node");
            }
            cmd.add(a.cliPath);
            cmd.addAll(List.of("--server", "--no-auto-update", "--stdio"));
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(a.repo.toFile());
            p = pb.start();
            final Process proc = p;
            StringBuilder err = new StringBuilder();
            Thread errReader = new Thread(() -> {
                try (InputStream in = proc.getErrorStream()) {
                    err.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                } catch (Throwable ignored) {
                    // ended
                }
            });
            errReader.setDaemon(true);
            errReader.start();
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"params\":{\"message\":\"probe\"}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            var os = p.getOutputStream();
            os.write(("Content-Length: " + bytes.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            os.write(bytes);
            os.flush();
            var future = CompletableFuture.supplyAsync(() -> readFrame(proc.getInputStream()));
            String reply;
            try {
                reply = future.get(30, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException te) {
                reply = null;
            }
            if (reply == null) {
                note("no answer to ping within 30 s. stderr so far: " + cut(err.toString(), 400));
                lastCliProtocol = "unknown (no answer)";
            } else {
                note("ping answer: " + cut(reply, 400));
                JsonNode n = JSON.readTree(reply);
                JsonNode v = n.path("result").path("protocolVersion");
                if (v.isMissingNode() || v.isNull()) {
                    lastCliProtocol = "not reported" + (n.has("error") ? " (error: " + n.path("error").path("message").asText() + ")" : "");
                } else {
                    lastCliProtocol = v.asText();
                }
            }
        } catch (Throwable t) {
            failure("raw protocol check", t);
            lastCliProtocol = "unknown (" + t.getClass().getSimpleName() + ")";
        } finally {
            if (p != null) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
        }
        result("1x CLI protocol version", "INFO", "the installed CLI reports protocol version: " + lastCliProtocol
                + " (SDK 2.0.12 accepts 4 only; legacy SDK 1.0.34 accepts 2 to 3)");
    }

    /** Reads one Content-Length framed message; returns its body or null. */
    static String readFrame(InputStream in) {
        try {
            int length = -1;
            StringBuilder line = new StringBuilder();
            while (true) {
                int c = in.read();
                if (c < 0) {
                    return null;
                }
                if (c == '\n') {
                    String l = line.toString().trim();
                    line.setLength(0);
                    if (l.isEmpty()) {
                        if (length >= 0) {
                            break;
                        }
                    } else if (l.toLowerCase().startsWith("content-length:")) {
                        length = Integer.parseInt(l.substring(15).trim());
                    }
                } else {
                    line.append((char) c);
                }
            }
            byte[] buf = in.readNBytes(length);
            return new String(buf, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    static void showResource(ClassLoader cl, String name, boolean printContent) {
        try {
            URL u = cl.getResource(name);
            if (u == null) {
                note("resource " + name + " : NOT on the class path");
                return;
            }
            note("resource " + name + " : " + u);
            if (printContent) {
                try (InputStream in = u.openStream()) {
                    String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    note("   content: " + cut(text, 300));
                }
            }
        } catch (Throwable t) {
            note("resource " + name + " : error " + t);
        }
    }

    static void listTree(String what, Path root, int depth) {
        if (root == null || !Files.isDirectory(root)) {
            note(what + ": " + root + " (not a folder)");
            return;
        }
        try (Stream<Path> s = Files.walk(root, depth)) {
            List<Path> all = s.sorted().collect(Collectors.toList());
            note(what + ": " + root + " (" + all.size() + " entries, showing up to 40)");
            int n = 0;
            for (Path p : all) {
                if (n++ >= 40) {
                    note("   ...");
                    break;
                }
                long size = Files.isRegularFile(p) ? Files.size(p) : -1;
                note("   " + root.relativize(p) + (size >= 0 ? "  (" + size + " bytes)" : "/"));
            }
        } catch (Throwable t) {
            note(what + ": could not list " + root + ": " + t);
        }
    }

    static void afterStartFootprint() {
        log("  -- files and processes the start left behind");
        listTree("runtime-cache", Path.of(System.getProperty("user.home"), ".copilot", "runtime-cache"), 5);
        try {
            Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
            try (Stream<Path> s = Files.list(tmp)) {
                List<Path> jna = s.filter(p -> p.getFileName().toString().startsWith("jna-")).collect(Collectors.toList());
                note("JNA temp folders in " + tmp + ": " + (jna.isEmpty() ? "(none)" : jna.toString()));
                for (Path j : jna) {
                    listTree("JNA folder", j, 2);
                }
            }
        } catch (Throwable t) {
            note("could not look for JNA temp folders: " + t);
        }
        try {
            List<ProcessHandle> kids = ProcessHandle.current().descendants().collect(Collectors.toList());
            note("child processes of this JVM: " + kids.size());
            for (ProcessHandle h : kids) {
                note("   pid " + h.pid() + " | " + h.info().command().orElse("(command hidden)") + " | "
                        + redactUrl(String.join(" ", h.info().arguments().orElse(new String[0]))));
            }
        } catch (Throwable t) {
            note("could not list child processes: " + t);
        }
    }

    // ------------------------------------------------------------------ step 2: start, protocol, auth, models
    static CopilotClient stepStart(Args a) {
        section("STEP 2: start the client (telemetry off), protocol check");
        CopilotClient client = SdkAdapter.newClient(a);
        try {
            long t0 = System.currentTimeMillis();
            await(client.start(), 180);
            note("client.start() finished in " + (System.currentTimeMillis() - t0) + " ms"
                    + " (this includes the SDK's protocol-version check)");
        } catch (Throwable t) {
            failure("client.start()", t);
            StringBuilder all = new StringBuilder();
            for (Throwable c = t; c != null; c = c.getCause()) {
                all.append(c.getMessage()).append(' ');
            }
            String msg = all.toString();
            var reported = java.util.regex.Pattern.compile("server reports version (\\d+)").matcher(msg);
            var range = java.util.regex.Pattern.compile("supports versions (\\d+)-(\\d+)").matcher(msg);
            if (msg.contains("protocol version mismatch")) {
                String got = reported.find() ? reported.group(1) : "not reported by the server";
                String want = range.find() ? range.group(1) + " to " + range.group(2) : "unknown";
                lastCliProtocol = got;
                note("PROTOCOL: the server reports version " + got + "; this SDK accepts " + want);
                result("1b client starts", "FAIL", "protocol mismatch: server reports " + got + ", SDK accepts " + want
                        + ("installed".equalsIgnoreCase(a.connection)
                        ? ". Try the other SDK (-Sdk legacy) or the SDK's own engine (modes A, B, C)"
                        : ". Set copilot.version so SDK and engine match"));
                result("1x CLI protocol version", "INFO", "server reports protocol " + got + "; SDK accepts " + want);
            } else {
                result("1b client starts", "FAIL", "start failed. If the error says access denied, blocked, or cannot load a DLL, suspect application control (Q-019)");
            }
            afterStartFootprint();
            return null;
        }
        try {
            GetStatusResponse st = await(client.getStatus(), 30);
            note("engine version: " + st.getVersion() + " | protocol version reported by engine: " + st.getProtocolVersion());
            note("host diagnostics: " + json(st.getHostDiagnostics(), 400));
            PingResponse ping = await(client.ping("probe"), 30);
            note("ping: " + json(ping, 200));
            lastCliProtocol = String.valueOf(st.getProtocolVersion());
            result("1x CLI protocol version", "INFO", "the runtime reports protocol " + st.getProtocolVersion() + " and version " + st.getVersion());
            result("1b client starts", "PASS", "started; protocol check passed (engine " + st.getVersion() + ", protocol "
                    + st.getProtocolVersion() + ")");
        } catch (Throwable t) {
            failure("status/ping", t);
            result("1b client starts", "PASS", "started, but status or ping failed; see error");
        }
        afterStartFootprint();
        return client;
    }


    static void doAuth(CopilotClient client) {
        section("STEP 3: sign-in status, before any prompt");
        try {
            GetAuthStatusResponse st = await(client.getAuthStatus(), 30);
            String login = st.getLogin();
            String shown = login == null ? "null" : (login.length() <= 2 ? "**" : login.substring(0, 2) + "***");
            note("isAuthenticated=" + st.isAuthenticated() + " | authType=" + st.getAuthType() + " | host=" + st.getHost()
                    + " | login=" + shown + " (shortened; compare with the account you use in the CLI)");
            note("statusMessage: " + st.getStatusMessage());
            note("authType meanings from the SDK source: user = stored sign-in (the CLI's), env = token variable,"
                    + " gh-cli = the GitHub CLI, token/hmac/api-key = other");
            boolean tokenVar = System.getenv("COPILOT_GITHUB_TOKEN") != null || System.getenv("GH_TOKEN") != null
                    || System.getenv("GITHUB_TOKEN") != null;
            if (!st.isAuthenticated()) {
                result("1c sign-in reused", "FAIL", "not authenticated before any prompt. The engine does not see the CLI's sign-in");
            } else if ("user".equals(st.getAuthType()) && !tokenVar) {
                result("1c sign-in reused", "PASS", "authenticated as a stored user (authType=user), no token variable set. Confirm the login matches the CLI's");
            } else {
                result("1c sign-in reused", "UNKNOWN", "authenticated, but authType=" + st.getAuthType()
                        + (tokenVar ? " and a token variable is set" : "") + ". That is not clearly the CLI's stored sign-in");
            }
        } catch (Throwable t) {
            failure("getAuthStatus", t);
            result("1c sign-in reused", "UNKNOWN", "getAuthStatus failed");
        }
    }

    static String chosenModel;

    static void doModels(CopilotClient client, Args a) {
        section("STEP 4: listModels (check 2, SDK half)");
        try {
            List<String[]> models = SdkAdapter.models(client);
            List<String> ids = new ArrayList<>();
            note(models.size() + " models:");
            for (String[] m : models) {
                ids.add(m[0]);
                note("   " + m[0] + " | name=" + m[1] + " | vendor=" + m[2] + " | policy=" + m[3]);
            }
            List<String> missing = new ArrayList<>();
            for (String w : WANT_MODELS) {
                boolean present = ids.contains(w);
                note("expected " + w + " : " + (present ? "PRESENT" : "MISSING"));
                if (!present) {
                    missing.add(w);
                }
            }
            if (missing.isEmpty()) {
                result("2 model IDs (SDK listModels)", "PASS", "all three IDs are listed");
            } else {
                result("2 model IDs (SDK listModels)", "FAIL", "missing: " + missing + ". Use the IDs in the list above");
            }
            if (a.model != null) {
                chosenModel = a.model;
            } else if (ids.contains("claude-haiku-5.5")) {
                chosenModel = "claude-haiku-5.5";
            } else if (ids.contains("claude-sonnet-5.5")) {
                chosenModel = "claude-sonnet-5.5";
            } else {
                chosenModel = null;
            }
            note("model for the test sessions: " + (chosenModel == null ? "(none chosen; the default is used)" : chosenModel));
        } catch (Throwable t) {
            failure("listModels", t);
            result("2 model IDs (SDK listModels)", "UNKNOWN", "listModels failed");
        }
    }

    // ------------------------------------------------------------------ step 5: sessions
    static String skillSessionId;
    static String skillForm;
    static Turn skillTurn;

    static void doSkillSession(CopilotClient client, Args a) {
        section("STEP 5: session with explicit skill, agent and instruction folders; the skill " + SKILL + " (check 9)");
        Turn t = new Turn("S1-skill");
        skillTurn = t;
        CopilotSession s = null;
        try {
            s = SdkAdapter.create(client, a, t, chosenModel, null);
            t.sessionId = s.getSessionId();
            skillSessionId = t.sessionId;
            note("session id: " + skillSessionId + "   (use it with -ResumeId in run-probe.ps1 for a resume in a fresh JVM)");
        } catch (Throwable x) {
            failure("createSession (skill session)", x);
            result("9a same folders loaded", "FAIL", "session could not be created with these folders");
            result("9b skill behaviour", "UNKNOWN", "no session");
            return;
        }
        List<String> skills = listSkills(s);
        List<String> agents = listAgents(s);
        boolean skillListed = hasName(skills, SKILL);
        boolean agentListed = hasName(agents, AGENT);
        note("context attribution (custom-instructions tokens show whether repo instructions were loaded): "
                + safeAttribution(s));
        if (skillListed && agentListed) {
            result("9a same folders loaded", "PASS", "skill " + SKILL + " and agent " + AGENT + " are listed by the SDK session");
        } else {
            result("9a same folders loaded", "FAIL", (skillListed ? "" : "skill " + SKILL + " not listed. ")
                    + (agentListed ? "" : "agent " + AGENT + " not listed (does the SDK want *.agent.md? check the file name)"));
        }

        if (a.skipPrompts) {
            result("9b skill behaviour", "UNKNOWN", "skipped (--skip-prompts)");
        } else {
            // The skill has disable-model-invocation: true, so plain words may not load it. The SDK has an
            // explicit way (session.commands.invoke, experimental). Each form runs in its own session so that
            // an earlier reply in the history cannot make a later form look like it worked.
            Map<String, String> forms = new LinkedHashMap<>();
            String r1 = runSkillForm(s, t, "invoke");
            forms.put("invoke", r1 == null ? "ERROR" : (has(r1, SKILL_OK) ? "PASS" : "FAIL"));
            List<String> more = new ArrayList<>(List.of("slash"));
            if (!a.plugins.isEmpty()) {
                more.add("plugin-slash");
            }
            more.add("plain");
            for (String form : more) {
                forms.put(form, skillFormInFreshSession(client, a, form));
            }
            note("skill invocation forms: " + forms);
            note("  invoke       = session.commands.invoke(name) then send the prompt it returns (the way a UI would)");
            note("  slash        = send the text /" + SKILL + " as a prompt");
            note("  plugin-slash = send /" + PLUGIN_NAME + ":" + SKILL + " (only when --plugin is given)");
            note("  plain        = send 'Use the skill " + SKILL + ".'");
            for (var e : forms.entrySet()) {
                if ("PASS".equals(e.getValue())) {
                    skillForm = e.getKey();
                    break;
                }
            }
            if (skillForm != null) {
                result("9b skill behaviour", "PASS", "returned " + SKILL_OK + ". Forms that worked: "
                        + forms.entrySet().stream().filter(e -> "PASS".equals(e.getValue())).map(Map.Entry::getKey).collect(Collectors.toList())
                        + "; did not: " + forms.entrySet().stream().filter(e -> !"PASS".equals(e.getValue())).map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.toList()));
            } else if (forms.values().stream().allMatch("ERROR"::equals)) {
                result("9b skill behaviour", "UNKNOWN", "every form errored; see errors");
            } else {
                result("9b skill behaviour", "FAIL", "no form returned " + SKILL_OK + ": " + forms);
            }
            try {
                note("skills invoked so far: " + json(await(s.getRpc().skills.getInvoked(), 30), 300));
            } catch (Throwable x) {
                note("skills.getInvoked failed: " + x);
            }
        }
        try {
            note("usage metrics for this session (the 'session-end metrics' fallback): "
                    + json(await(s.getRpc().usage.getMetrics(), 30), 600));
        } catch (Throwable x) {
            note("usage.getMetrics failed: " + x);
        }
        if (a.skipPrompts) {
            result("9c usage events", "UNKNOWN", "skipped (--skip-prompts)");
        } else if (t.usageWithModelAndTokens > 0) {
            result("9c usage events", "PASS", t.usageWithModelAndTokens + " assistant.usage events carried model and token counts for this session");
        } else if (t.usageEvents > 0) {
            result("9c usage events", "FAIL", "assistant.usage events arrived but without model or tokens");
        } else {
            result("9c usage events", "FAIL", "no assistant.usage event arrived; use usage.getMetrics (printed above) instead");
        }
        closeSession(s, t);
    }

    /**
     * Runs the skill in one of four ways (see the notes printed by the caller). Returns the reply text, or null on error.
     * The "invoke" form uses experimental SDK calls (session.commands); the pom turns on the compile flag for them.
     */
    static String runSkillForm(CopilotSession s, Turn t, String form) {
        switch (form) {
            case "slash":
                return send(s, t, "/" + SKILL);
            case "plugin-slash":
                return send(s, t, "/" + PLUGIN_NAME + ":" + SKILL);
            case "plain":
                return send(s, t, "Use the skill " + SKILL + ".");
            default:
                break;
        }
        try {
            t.texts.clear();
            String prompt = SdkAdapter.skillPrompt(s, t, SKILL);
            if (prompt != null) {
                return send(s, t, prompt);
            }
            // Another result kind: the runtime may already have run the skill; wait briefly for a reply.
            for (int i = 0; i < 120 && t.texts.isEmpty(); i++) {
                Thread.sleep(500);
            }
            String all = String.join("\n", t.texts);
            log("  REPLY (" + t.label + ", after invoke): " + cut(all, 400));
            return all;
        } catch (Throwable x) {
            failure("skill form invoke (" + t.label + ")", x);
            return null;
        }
    }

    /** One skill form in a brand-new session. Returns PASS, FAIL or ERROR. */
    static String skillFormInFreshSession(CopilotClient client, Args a, String form) {
        Turn t = new Turn("skill-" + form);
        CopilotSession s = null;
        try {
            s = SdkAdapter.create(client, a, t, chosenModel, null);
            t.sessionId = s.getSessionId();
            String reply = runSkillForm(s, t, form);
            note("skill form " + form + ": skill events " + t.skillsInvoked);
            return reply == null ? "ERROR" : (has(reply, SKILL_OK) ? "PASS" : "FAIL");
        } catch (Throwable x) {
            failure("skill form " + form + ": createSession", x);
            return "ERROR";
        } finally {
            closeSession(s, t);
        }
    }

    static String safeAttribution(CopilotSession s) {
        try {
            var r = await(s.getRpc().metadata.getContextAttribution(), 30);
            JsonNode n = JSON.valueToTree(r).path("contextAttribution").path("categories");
            return n.isMissingNode() ? json(r, 300) : n.toString();
        } catch (Throwable t) {
            return "(not available: " + t + ")";
        }
    }

    // ------------------------------------------------------------------ step 6: agent and instructions (check 4)
    static String markerVerdict(String reply) {
        if (reply == null) {
            return "error";
        }
        if (has(reply, MARKER)) {
            return "marker";
        }
        if (has(reply, "NO-MARKER")) {
            return "no-marker";
        }
        return "other";
    }

    static String delegatePrompt(String agent) {
        return "Start the agent named " + agent + " as a subagent. Give it this prompt: Do as instructed. "
                + "Do not answer for it. When it returns, reply with one line: SUBAGENT-REPLY: then its reply, word for word.";
    }

    static void doAgentTests(CopilotClient client, Args a) {
        section("STEP 6: agent " + AGENT + " and the repo's instruction file (check 4, SDK half)");
        if (a.skipPrompts) {
            result("4 selected agent echoes marker", "UNKNOWN", "skipped (--skip-prompts)");
            result("4 subagent echoes marker", "UNKNOWN", "skipped (--skip-prompts)");
            return;
        }
        note("The SDK has two ways to run a named agent: select it as the session's own agent (agents.selected), or ask the main"
                + " agent to start it as a subagent. The probe tries both, for " + AGENT + " and for the control agent "
                + AGENT_CONTROL + " (no include-custom-instructions).");
        String selected = runAgent(client, a, AGENT, true);
        String delegated = runAgent(client, a, AGENT, false);
        String selectedCtl = null;
        String delegatedCtl = null;
        if (!a.noControl) {
            selectedCtl = runAgent(client, a, AGENT_CONTROL, true);
            delegatedCtl = runAgent(client, a, AGENT_CONTROL, false);
        }
        note("outcomes: selected " + AGENT + "=" + selected + " | subagent " + AGENT + "=" + delegated
                + " | selected control=" + selectedCtl + " | subagent control=" + delegatedCtl);

        result("4 selected agent echoes marker",
                "marker".equals(selected) ? "PASS" : ("error".equals(selected) ? "UNKNOWN" : "FAIL"),
                "agent selected as the session's own agent replied: " + selected);
        String d = delegated;
        if ("marker".equals(d) && lastSubagentSeen) {
            result("4 subagent echoes marker", "PASS", "subagent " + AGENT + " started and the marker came back");
        } else if ("marker".equals(d)) {
            result("4 subagent echoes marker", "UNKNOWN", "marker came back but no subagent.started event for " + AGENT
                    + ": the main agent may have answered itself");
        } else {
            result("4 subagent echoes marker", "error".equals(d) ? "UNKNOWN" : "FAIL", "reply was: " + d);
        }
        if (!a.noControl) {
            String c = selectedCtl + " (selected), " + delegatedCtl + " (subagent)";
            if ("no-marker".equals(selectedCtl) || "no-marker".equals(delegatedCtl)) {
                note("CONTROL: without the flag the agent did NOT see the marker, so include-custom-instructions has an effect: " + c);
            } else {
                note("CONTROL: the control agent also saw the marker (" + c + "). Then the repo instructions reach agents"
                        + " without the flag in the SDK, and a pass above does not prove the flag.");
            }
        }
    }

    static boolean lastSubagentSeen;

    static String runAgent(CopilotClient client, Args a, String agent, boolean asSelected) {
        String label = (asSelected ? "selected-" : "subagent-") + agent;
        Turn t = new Turn(label);
        CopilotSession s = null;
        try {
            s = SdkAdapter.create(client, a, t, chosenModel, asSelected ? agent : null);
            t.sessionId = s.getSessionId();
            note(label + ": session " + t.sessionId);
            try {
                var cur = await(s.getCurrentAgent(), 30);
                note(label + ": current agent after create: " + (cur == null ? "(none)" : json(cur, 160)));
                if (asSelected && (cur == null || !json(cur, 400).contains(agent))) {
                    note(label + ": agent was not selected by agents.selected; calling session.selectAgent(\"" + agent + "\")");
                    note(label + ": selectAgent -> " + json(await(s.selectAgent(agent), 30), 160));
                }
            } catch (Throwable x) {
                failure(label + ": select agent", x);
            }
            String reply = asSelected ? send(s, t, "Do as instructed.") : send(s, t, delegatePrompt(agent));
            if (!asSelected && AGENT.equals(agent)) {
                lastSubagentSeen = t.subagents.contains(agent);
                note(label + ": subagent.started events for: " + t.subagents);
            }
            return markerVerdict(reply);
        } catch (Throwable x) {
            failure(label + ": createSession", x);
            return "error";
        } finally {
            closeSession(s, t);
        }
    }

    // ------------------------------------------------------------------ step 7: cold resume
    static boolean[] resumeOutcome(String label, Args a, String id, boolean supply) {
        boolean[] out = new boolean[]{false, false, false, false}; // started, skill listed, agent listed, skill works
        CopilotClient c = SdkAdapter.newClient(a);
        Turn t = new Turn(label);
        CopilotSession s = null;
        try {
            await(c.start(), 180);
            out[0] = true;
            note(label + ": resuming " + id + (supply ? " WITH folders and working directory" : " WITHOUT folders (only the permission handler and telemetry off)"));
            s = SdkAdapter.resume(c, a, t, id, supply);
            out[1] = hasName(listSkills(s), SKILL);
            out[2] = hasName(listAgents(s), AGENT);
            note(label + ": skill listed=" + out[1] + " | agent listed=" + out[2]);
            if (!a.skipPrompts) {
                out[3] = has(runSkillForm(s, t, skillForm != null ? skillForm : "invoke"), SKILL_OK);
                note(label + ": skill reply contains " + SKILL_OK + "=" + out[3]);
            }
        } catch (Throwable x) {
            failure(label, x);
        } finally {
            closeSession(s, t);
            stopClient(c, label);
        }
        return out;
    }

    static void doResume(Args a, String id) {
        section("STEP 7: cold resume by session id (check 9)");
        if (id == null) {
            result("9d cold resume", "UNKNOWN", "no session id (the skill session was not created)");
            return;
        }
        note("Each resume uses a NEW client. In-process mode keeps the native library loaded, so for a fully cold test"
                + " also run the probe again with -ResumeId " + id + " in a fresh JVM.");
        boolean[] r1 = resumeOutcome("R1-no-options", a, id, false);
        boolean[] r2 = resumeOutcome("R2-with-options", a, id, true);
        boolean ok1 = r1[1] && r1[2] && (a.skipPrompts || r1[3]);
        boolean ok2 = r2[1] && r2[2] && (a.skipPrompts || r2[3]);
        note("resume without options: started=" + r1[0] + " skillListed=" + r1[1] + " agentListed=" + r1[2] + " skillWorks=" + r1[3]);
        note("resume with options:    started=" + r2[0] + " skillListed=" + r2[1] + " agentListed=" + r2[2] + " skillWorks=" + r2[3]);
        if (ok1 && ok2) {
            result("9d cold resume", "PASS", "NO: skill and agent are available after resume even without the options. Supplying them is still harmless");
        } else if (!ok1 && ok2) {
            result("9d cold resume", "PASS", "YES: the options must be supplied again on resume (the design's fallback). Without them: skillListed="
                    + r1[1] + " agentListed=" + r1[2] + " skillWorks=" + r1[3]);
        } else if (!r2[0] || !(r2[1] || r2[2])) {
            result("9d cold resume", "FAIL", "resume with options did not give back the skill and agent; see errors above");
        } else {
            result("9d cold resume", "UNKNOWN", "mixed result; read the lines above");
        }
    }

    // ------------------------------------------------------------------ summary
    static String statusOf(String key) {
        String v = RESULT.get(key);
        return v == null ? "UNKNOWN" : v.substring(0, v.indexOf(' '));
    }

    static String roll(String... keys) {
        boolean anyFail = false;
        boolean allPass = true;
        for (String k : keys) {
            String s = statusOf(k);
            if (s.equals("FAIL")) {
                anyFail = true;
            }
            if (!s.equals("PASS")) {
                allPass = false;
            }
        }
        return anyFail ? "FAIL" : (allPass ? "PASS" : "UNKNOWN");
    }

    static void summary() {
        section("SUMMARY");
        for (var e : RESULT.entrySet()) {
            log("  " + e.getKey() + ": " + e.getValue());
        }
        log("");
        log("  CHECK 1  SDK starts on this machine (a, b, c; d is the proxy and CA test) ..... "
                + roll("1a engine found", "1b client starts", "1c sign-in reused", "1d model turn"));
        log("           1d model turn: " + statusOf("1d model turn")
                + " (a real turn through the proxy and CA; run again with and without the proxy and CA settings)");
        log("           Not covered here: the mirror serving the engine JAR (see run-probe.ps1 -Mode Fetch)");
        log("           SDK flavour: " + SdkAdapter.FLAVOR + " | connection: " + gConnection + " | protocol version the runtime reported: " + lastCliProtocol);
        log("  CHECK 2  SDK listModels has the three IDs ........................................ " + statusOf("2 model IDs (SDK listModels)"));
        log("  CHECK 4  SDK half: agent echoes the repo marker ................................... "
                + (statusOf("4 selected agent echoes marker").equals("PASS") || statusOf("4 subagent echoes marker").equals("PASS")
                ? "PASS" : roll("4 selected agent echoes marker", "4 subagent echoes marker")));
        log("  CHECK 9  same folders, usage events, cold resume ................................... "
                + roll("9a same folders loaded", "9b skill behaviour", "9c usage events", "9d cold resume"));
        log("  (PASS and FAIL are what this run saw. UNKNOWN means this run could not tell. Read the detail above before you decide.)");
    }

    // ------------------------------------------------------------------ main
    public static void main(String[] argv) {
        Args a;
        try {
            a = parse(argv);
        } catch (Throwable t) {
            System.err.println("Argument error: " + t.getMessage());
            System.err.println("Usage: --repo <scratch repo> [--mode A|B|C] [--skills <dir>] [--agents <dir>] [--instructions <dir>]"
                    + " [--plugin <dir>] [--out <dir>] [--connection inprocess|stdio|installed] [--model <id>] [--resume-id <id>]"
                    + " [--cli-path <copilot.exe>] [--approve-all] [--skip-prompts] [--no-control]");
            System.exit(2);
            return;
        }
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        try {
            Files.createDirectories(a.out);
            Path f = a.out.resolve("sdk-probe-" + a.mode + "-" + stamp + (a.resumeId != null ? "-resume" : "") + ".txt");
            file = new PrintWriter(Files.newBufferedWriter(f, StandardCharsets.UTF_8));
            log("SDK probe output file: " + f);
        } catch (Throwable t) {
            System.err.println("Could not open the output file: " + t);
        }
        gConnection = a.connection;
        log("SDK probe started " + LocalDateTime.now() + " | SDK flavour: " + SdkAdapter.FLAVOR + " | connection: " + a.connection);
        CopilotClient client = null;
        try {
            stepEnvironment(a);
            stepEngine(a);
            client = stepStart(a);
            if (client != null) {
                doAuth(client);
                doModels(client, a);
                if (a.resumeId != null) {
                    doResume(a, a.resumeId);
                } else {
                    doSkillSession(client, a);
                    doAgentTests(client, a);
                    if (a.skipPrompts) {
                        result("1d model turn", "UNKNOWN", "skipped (--skip-prompts)");
                    } else {
                        boolean turned = skillTurn != null && (skillTurn.usageEvents > 0 || !skillTurn.texts.isEmpty());
                        result("1d model turn", turned ? "PASS" : "FAIL",
                                turned ? "a model reply came back (through whatever proxy and CA settings this run had)"
                                        : "no model reply; if auth was fine, suspect the proxy or CA (Q-018)");
                    }
                    stopClient(client, "main client");
                    client = null;
                    if (a.skipPrompts) {
                        result("9d cold resume", "UNKNOWN", "skipped (--skip-prompts): a session is saved only after its first message");
                    } else {
                        doResume(a, skillSessionId);
                    }
                }
            } else {
                note("Client did not start, so later steps are skipped.");
            }
        } catch (Throwable t) {
            failure("probe", t);
        } finally {
            if (client != null) {
                stopClient(client, "main client");
            }
            summary();
            log("");
            log("Done. Clean up afterwards: see README.md, section 'Clean up'.");
            if (file != null) {
                file.close();
            }
        }
        System.exit(0);
    }
}
