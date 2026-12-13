package aisdlc.probe;

import aisdlc.core.Clock;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import aisdlc.docs.Route;
import aisdlc.install.InstallEnvironment;
import aisdlc.install.MemoryUserEnvironment;
import aisdlc.install.ProbeHandler;
import aisdlc.install.ProcessLister;
import aisdlc.install.ProtocolPing;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * A whole machine in a temp folder: user home, profile, platform home with the real {@code compatibility.yaml}, a fake
 * runner and a fake user environment. Nothing here reaches the real machine, the real Copilot CLI or the network.
 *
 * <p>The profile folder is named {@link #USER} and the computer {@link #HOST}, so a test can look for them in what the
 * probes wrote.
 */
public final class Fx {

    public static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    public static final String USER = "jdoe-fixture";
    public static final String HOST = "VDIHOST77";
    public static final String COMPANY = "acmecorp-fixture";
    public static final String MIRROR_HOST = "nexus." + COMPANY + ".test";
    public static final Path REAL_PLATFORM = Path.of("..", "platform").toAbsolutePath().normalize();

    public final Path root;
    public final Path homeDir;
    public final Path profile;
    public final Path platform;
    public final Path work;
    public final Path bin;
    public final FakeRunner runner = new FakeRunner();
    public final MemoryUserEnvironment userEnv = new MemoryUserEnvironment();
    public final Map<String, String> envMap = new HashMap<>();
    public final StringWriter out = new StringWriter();
    public ProtocolPing ping = l -> ProtocolPing.Result.ok(3);
    public ProcessLister processes = List::of;
    public List<String> copilot = List.of("copilot");
    public Tuning tuning = new Tuning(2, 5, 5, 1, 3);
    public Route javaRoute = (u, m) -> {
        throw new IOException("no route in this test");
    };
    public Function<ProbeContext, Route> powershellRoute = ctx -> new aisdlc.docs.PowerShellRoute(ctx.runner(), 5, ctx.runDir());

    public Fx(Path root) {
        this.root = root;
        this.homeDir = root.resolve("uh");
        this.profile = root.resolve(USER);
        this.platform = root.resolve("platform");
        this.work = root.resolve("work");
        this.bin = root.resolve("bin");
        try {
            Files.createDirectories(work);
            Files.createDirectories(profile);
            Files.createDirectories(bin);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        touch(bin.resolve("java.exe"));
        touch(bin.resolve("mvn.cmd"));
        envMap.put("PATH", bin.toString());
        envMap.put("AISDLC_HOME", platform.toString());
        envMap.put("AISDLC_USER_HOME", homeDir.toString());
        envMap.put("USERPROFILE", profile.toString());
        envMap.put("COPILOT_HOME", profile.resolve(".copilot").toString());
        envMap.put("USERNAME", USER);
        envMap.put("COMPUTERNAME", HOST);
        writePlatform();
    }

    // ---- the platform home ----

    private void writePlatform() {
        TextFiles.write(platform.resolve("platform.yaml"), """
                guards:
                  form: java
                  webTools: ["web_fetch", "fetch_copilot_cli_documentation", "github-mcp-server-*"]
                network:
                  route: java
                  docs: { maxChars: 60000, maxUrlLength: 300, maxRedirects: 5, timeoutSeconds: 5 }
                  docsGroups: [core]
                  docsHosts:
                    core:
                      - docs.one-fixture.test
                      - docs.two-fixture.test/guide/
                    data:
                      - data.three-fixture.test
                models:
                  tiers:
                    strong: claude-sonnet-5.5
                    standard: claude-sonnet-5.5
                  agents:
                    planner: strong
                    builder: standard
                precheck:
                  inStep: true
                build:
                  javaHome: ""
                """);
        try {
            Files.copy(REAL_PLATFORM.resolve("compatibility.yaml"), platform.resolve("compatibility.yaml"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A one-agent plugin in the platform home, for the tests that render the plugin again. */
    public void writePlugin() {
        TextFiles.write(platform.resolve("plugin").resolve("plugin.json"), "{ \"name\": \"aisdlc\" }\n");
        TextFiles.write(platform.resolve("plugin").resolve("agents").resolve("planner.agent.md"),
                "---\nname: planner\ndescription: Works only from an aisdlc brief.\nmodel: claude-sonnet-5.5\n---\nPlan.\n");
    }

    /** The real validator probe project, copied into the platform home. */
    public void writeValidatorProbe() {
        Path from = REAL_PLATFORM.resolve("probes").resolve("validator-probe");
        Path to = platform.resolve("probes").resolve("validator-probe");
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code <profile>\.m2\settings.xml} with a catch-all mirror at {@code url}. */
    public void writeMirror(String url) {
        TextFiles.write(profile.resolve(".m2").resolve("settings.xml"), "<settings><mirrors><mirror><id>m</id><mirrorOf>*</mirrorOf>"
                + "<url>" + url + "</url></mirror></mirrors></settings>\n");
    }

    public static void touch(Path file) {
        TextFiles.write(file, "");
    }

    // ---- the parts ----

    public UserHome userHome() {
        return UserHome.of(homeDir);
    }

    public InstallEnvironment env() {
        return new InstallEnvironment(userHome(), profile, runner, userEnv, Clock.fixed(NOW), envMap::get, copilot,
                l -> ping.ping(l), () -> processes.copilotProcesses(), 17, work, new PrintWriter(out, true));
    }

    public Routes routes() {
        return new Routes() {
            @Override
            public Route java(int timeoutSeconds) {
                return javaRoute;
            }

            @Override
            public Route powershell(aisdlc.core.ProcessRunner r, int timeoutSeconds, Path workDir) {
                return new aisdlc.docs.PowerShellRoute(r, timeoutSeconds, workDir);
            }
        };
    }

    public ProbeHandler.Options options(boolean modelCalls, Path docx) {
        return new ProbeHandler.Options(modelCalls, docx, false);
    }

    /** A context for one probe, with its own run folder. */
    public ProbeContext ctx() {
        return ctx(options(true, null));
    }

    public ProbeContext ctx(ProbeHandler.Options options) {
        Path run = userHome().probeRun("test-run");
        try {
            Files.createDirectories(run);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        InstallEnvironment env = env();
        Redactor r = Redactor.forEnvironment(env);
        r.folder(run, "<run folder>");
        return new ProbeContext(env, options, run, r, routes(), tuning);
    }

    public ProbeRunner runner(List<Probe> probes, ProbeHandler.Options options) {
        return new ProbeRunner(env(), options, probes, routes(), tuning);
    }

    public String said() {
        return out.toString();
    }

    /** The only run folder of a finished run. */
    public Path runFolder() {
        try (Stream<Path> s = Files.list(userHome().probeDir())) {
            return s.filter(Files::isDirectory).sorted().reduce((a, b) -> b).orElseThrow();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every file under the folders, as relative paths, for before-and-after comparisons. */
    public static List<String> files(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).map(p -> dir.relativize(p).toString().replace('\\', '/')).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
