package aisdlc.ui;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Git;
import aisdlc.core.InstallInfo;
import aisdlc.core.Locations;
import aisdlc.core.UserHome;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * {@code aisdlc-ui [--repo <dir>] [--port <n>] [--no-browser]} (section 8.1), and {@code aisdlc-ui --version}.
 *
 * <p>The start (8.2):
 * <ol>
 *   <li>read {@link UiSettings}; refuse {@code mirror} with {@code legacy} (section 4);</li>
 *   <li>if {@code instance.json} names a live UI, hand over to it (8.5) and exit 0; a stale one is removed;</li>
 *   <li>start Spring Boot on 127.0.0.1, port {@code --port} or {@code ui.port} (0 is a free port). {@link UiStartup} does
 *       the rest once the server listens.</li>
 * </ol>
 * The command-line arguments never reach Spring, and Spring reads its configuration from the jar only
 * ({@code spring.config.location}), so neither an argument nor a file in the repo can change the server.
 */
public final class UiLauncher {

    public static final String USAGE = "usage: aisdlc-ui [--repo <dir>] [--port <n>] [--no-browser]\n"
            + "       aisdlc-ui --version";
    /** The profile that sends the log to {@code <user home>/ui/ui.log} ({@code logback-spring.xml}). */
    public static final String LOG_PROFILE = "aisdlc-ui-file";

    /** The parsed arguments. */
    public record Options(Path repo, Integer port, boolean noBrowser, boolean version, boolean help) {

        /** Parses the arguments; a usage error (exit 2) for anything else. */
        public static Options parse(String[] args) {
            Path repo = null;
            Integer port = null;
            boolean noBrowser = false;
            boolean version = false;
            boolean help = false;
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                String value = null;
                int eq = a.indexOf('=');
                if (a.startsWith("--") && eq > 0) {
                    value = a.substring(eq + 1);
                    a = a.substring(0, eq);
                }
                switch (a) {
                    case "--repo" -> {
                        if (value == null) {
                            value = next(args, ++i, a);
                        }
                        if (value.isBlank()) {
                            throw AisdlcException.usage("--repo needs a folder\n" + USAGE);
                        }
                        repo = Path.of(value);
                    }
                    case "--port" -> {
                        if (value == null) {
                            value = next(args, ++i, a);
                        }
                        port = port(value);
                    }
                    case "--no-browser" -> noBrowser = flag(a, value);
                    case "--version" -> version = flag(a, value);
                    case "--help", "-h" -> help = flag(a, value);
                    default -> throw AisdlcException.usage("unknown argument: " + args[i] + "\n" + USAGE);
                }
            }
            return new Options(repo, port, noBrowser, version, help);
        }

        private static String next(String[] args, int i, String name) {
            if (i >= args.length) {
                throw AisdlcException.usage(name + " needs a value\n" + USAGE);
            }
            return args[i];
        }

        private static boolean flag(String name, String value) {
            if (value != null) {
                throw AisdlcException.usage(name + " takes no value\n" + USAGE);
            }
            return true;
        }

        private static int port(String value) {
            try {
                int p = Integer.parseInt(value.trim());
                if (p >= 0 && p <= 65535) {
                    return p;
                }
            } catch (NumberFormatException e) {
                // below
            }
            throw AisdlcException.usage("--port must be 0 (a free port) or a port number up to 65535, found '" + value
                    + "'");
        }
    }

    /** How a launch ended. */
    public sealed interface Outcome permits Exited, Running { }

    /** Nothing keeps running: exit with this code. */
    public record Exited(int code) implements Outcome { }

    /** The server runs on this port until it is stopped. */
    public record Running(ConfigurableApplicationContext context, int port) implements Outcome { }

    private final Function<String, String> env;
    private final Path cwd;
    private final Clock clock;
    private final BrowserOpener browser;
    private final PrintStream out;
    private final PrintStream err;
    private final InstanceFile.Liveness liveness;
    private final UiContext.UiExit exit;
    private final List<ApplicationContextInitializer<ConfigurableApplicationContext>> initializers = new ArrayList<>();

    /**
     * @param env      the environment lookup ({@code AISDLC_USER_HOME}, {@code AISDLC_HOME}, {@code AISDLC_TEAM_DIR})
     * @param cwd      the current folder; its git repo is the default launch repo
     * @param clock    the clock
     * @param browser  opens the browser
     * @param out      the console
     * @param err      the console's error stream
     * @param liveness whether an {@code instance.json} names a running UI
     * @param exit     ends the process after {@code POST /shutdown}
     */
    public UiLauncher(Function<String, String> env, Path cwd, Clock clock, BrowserOpener browser, PrintStream out,
                      PrintStream err, InstanceFile.Liveness liveness, UiContext.UiExit exit) {
        this.env = env;
        this.cwd = cwd.toAbsolutePath().normalize();
        this.clock = clock;
        this.browser = browser;
        this.out = out;
        this.err = err;
        this.liveness = liveness;
        this.exit = exit;
    }

    /** The launcher of {@code aisdlc-ui}: the process's environment, folder, console and browser. */
    public static UiLauncher system() {
        return new UiLauncher(UiLauncher::systemLookup, Path.of("").toAbsolutePath(), Clock.system(),
                BrowserOpener.system(), System.out, System.err, InstanceFile.Liveness.system(),
                context -> System.exit(SpringApplication.exit(context)));
    }

    /** Adds an initializer to the application context; for tests. */
    public UiLauncher withInitializer(ApplicationContextInitializer<ConfigurableApplicationContext> initializer) {
        initializers.add(initializer);
        return this;
    }

    /** Runs the command. On {@link Running} the server is up; the caller must not exit. */
    public Outcome launch(String[] args) {
        try {
            Options o = Options.parse(args);
            if (o.version()) {
                out.println("aisdlc-ui " + version());
                out.flush();
                return new Exited(0);
            }
            if (o.help()) {
                out.println(USAGE);
                out.flush();
                return new Exited(0);
            }
            UserHome home = userHome();
            Locations locations = locations(home, InstallInfo.read(home));
            UiSettings settings = UiSettings.load(locations).requireValid();
            Path repo = launchRepo(o.repo());
            boolean printUrl = o.noBrowser() || !settings.openBrowser();

            InstanceFile instance = new InstanceFile(home);
            Optional<InstanceFile.Instance> running = instance.read();
            if (running.isPresent() && liveness.alive(running.get())) {
                return secondLaunch(home, running.get(), printUrl);
            }
            if (Files.exists(instance.path())) {
                instance.remove(); // stale: its process is gone (8.5)
            }

            int port = o.port() != null ? o.port() : settings.port();
            UiContext context = new UiContext(home, locations, clock, settings, port, repo, version(), printUrl,
                    browser, out, exit);
            return start(context);
        } catch (AisdlcException e) {
            err.println("aisdlc-ui: " + e.getMessage());
            err.flush();
            return new Exited(e.exitCode());
        } catch (RuntimeException e) {
            // Spring could not start (a port in use, say); the details are in ui.log
            err.println("aisdlc-ui: the UI could not start: " + firstLine(e));
            err.flush();
            return new Exited(AisdlcException.INTERNAL);
        }
    }

    /** Second launch (8.5): a launch file for the running UI, the browser at its address, exit 0. */
    private Outcome secondLaunch(UserHome home, InstanceFile.Instance running, boolean printUrl) {
        String token = LaunchTokens.writeLaunchFile(home, clock);
        String url = UiStartup.launchAddress(running.port(), token);
        String address = UiStartup.address(running.port());
        if (printUrl) {
            out.println("Open this address in your browser: " + url);
            out.println("aisdlc UI is already running at " + address);
        } else {
            try {
                browser.open(url);
                out.println("aisdlc UI is already running at " + address + "; opened it in your browser");
            } catch (Exception e) {
                out.println("aisdlc UI is already running at " + address + ", but the browser could not be opened. "
                        + "Run `aisdlc-ui --no-browser` to print an address to open.");
            }
        }
        out.flush();
        return new Exited(0);
    }

    private Outcome start(UiContext context) {
        SpringApplication app = new SpringApplication(UiApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setAdditionalProfiles(LOG_PROFILE);
        app.setDefaultProperties(springProperties(context.home()));
        app.addInitializers(ctx -> ctx.getBeanFactory().registerSingleton(UiContext.BEAN, context));
        for (ApplicationContextInitializer<ConfigurableApplicationContext> i : initializers) {
            app.addInitializers(i);
        }
        ConfigurableApplicationContext ctx = app.run(); // no arguments: none may set a property
        int port = ((WebServerApplicationContext) ctx).getWebServer().getPort();
        return new Running(ctx, port);
    }

    /**
     * Spring's default properties: configuration from the jar only, so an {@code application.properties} or a
     * {@code config} folder in the working folder (the repo, where agents write) is never read; and the log file.
     */
    static Map<String, Object> springProperties(UserHome home) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("spring.config.location", "optional:classpath:/");
        p.put("aisdlc.ui.log", home.uiLog().toString().replace('\\', '/'));
        return p;
    }

    private UserHome userHome() {
        UserHome h = UserHome.from(env);
        if (h != null) {
            return h;
        }
        return UserHome.of(Path.of(System.getProperty("user.home", ".")).resolve(".local").resolve("share")
                .resolve("aisdlc"));
    }

    /**
     * The platform home is {@code AISDLC_HOME} ({@code aisdlc-ui.cmd} sets it), else {@code install.json}'s
     * {@code platformHome}. Not the folder above the running jar: the stable UI jar sits in the user home's {@code bin}.
     * The team kit is {@code AISDLC_TEAM_DIR}, else {@code install.json}'s team folder.
     */
    Locations locations(UserHome home, InstallInfo install) {
        Path platformHome = path(env.apply(Locations.ENV_HOME));
        if (platformHome == null && install != null) {
            platformHome = install.platformHomePath();
        }
        Path teamDir = path(env.apply(Locations.ENV_TEAM));
        if (teamDir == null && install != null && install.team != null) {
            teamDir = path(install.team.dir);
        }
        return Locations.of(platformHome, teamDir, home.root());
    }

    /** {@code --repo}'s git repo; else the current folder's git repo; else none. */
    Path launchRepo(Path given) {
        if (given == null) {
            return Git.findRepoRoot(cwd);
        }
        Path dir = cwd.resolve(given).toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) {
            throw AisdlcException.usage("--repo: " + dir + " is not a folder");
        }
        Path root = Git.findRepoRoot(dir);
        if (root == null) {
            throw AisdlcException.usage("--repo: " + dir + " is not inside a git repo");
        }
        return root;
    }

    /**
     * The UI's version: the jar manifest's {@code Implementation-Version}; in a build, Surefire's {@code aisdlc.version};
     * else {@code dev}.
     */
    public static String version() {
        Package p = UiApplication.class.getPackage();
        String v = p == null ? null : p.getImplementationVersion();
        if (v == null || v.isBlank()) {
            v = launchedJarVersion();
        }
        if (v == null || v.isBlank()) {
            v = System.getProperty("aisdlc.version");
        }
        return v == null || v.isBlank() ? "dev" : v.trim();
    }

    /** {@code java -jar aisdlc-ui.jar}: the class path is that one jar, whose manifest names the version. */
    private static String launchedJarVersion() {
        String cp = System.getProperty("java.class.path", "");
        if (cp.isBlank() || cp.contains(File.pathSeparator) || !cp.endsWith(".jar")) {
            return null;
        }
        try (JarFile jar = new JarFile(cp)) {
            Manifest m = jar.getManifest();
            if (m == null || !"aisdlc-ui".equals(m.getMainAttributes().getValue("Implementation-Title"))) {
                return null;
            }
            return m.getMainAttributes().getValue("Implementation-Version");
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static String systemLookup(String name) {
        String p = System.getProperty(name);
        return p != null && !p.isBlank() ? p : System.getenv(name);
    }

    private static Path path(String s) {
        return s == null || s.isBlank() ? null : Path.of(s.trim()).toAbsolutePath().normalize();
    }

    private static String firstLine(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String m = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
        return m.lines().findFirst().orElse(m);
    }
}
