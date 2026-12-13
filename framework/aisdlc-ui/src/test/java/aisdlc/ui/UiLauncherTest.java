package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Ids;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import ch.qos.logback.classic.LoggerContext;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;

/**
 * Section 8 (WP33 proofs): {@code aisdlc-ui}'s arguments and refusals; with a fake browser opener the start token is not
 * printed without {@code --no-browser}; a second launch writes a launch file, opens the running instance and exits; a
 * stale {@code instance.json} is removed. Two tests start the real server, in this JVM, on 127.0.0.1, and stop it.
 */
class UiLauncherTest {

    @TempDir
    Path dir;

    private final FakeBrowser browser = new FakeBrowser();
    private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    private final List<String> exits = new java.util.concurrent.CopyOnWriteArrayList<>();
    private ConfigurableApplicationContext running;

    @AfterEach
    void stopTheServer() {
        if (running != null) {
            running.close();
            running = null;
            // the launch sent the log to the temp user home; let go of that file
            LoggingSystem.get(getClass().getClassLoader()).cleanUp();
            ((LoggerContext) LoggerFactory.getILoggerFactory()).reset();
        }
        System.clearProperty("logging.level.org.springframework.web");
    }

    private Path home() {
        return dir.resolve("user-home");
    }

    private Map<String, String> env() {
        Map<String, String> env = new HashMap<>();
        env.put(UserHome.ENV_USER_HOME, home().toString());
        env.put(Locations.ENV_HOME, dir.resolve("platform").toString());
        return env;
    }

    private UiLauncher launcher(Path cwd, InstanceFile.Liveness liveness, FakeBrowser opener) {
        Map<String, String> env = env();
        return new UiLauncher(env::get, cwd, Clock.system(), opener, new PrintStream(outBytes, true, StandardCharsets.UTF_8),
                new PrintStream(errBytes, true, StandardCharsets.UTF_8), liveness, ctx -> exits.add("exit"))
                .withInitializer(ctx -> ctx.getBeanFactory().registerSingleton("mainClassesOnly", new MainClassesOnly()));
    }

    private UiLauncher launcher(Path cwd) {
        return launcher(cwd, i -> false, browser);
    }

    private String out() {
        return outBytes.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    private Path gitRepo(String name) throws IOException {
        Path repo = Files.createDirectories(dir.resolve(name));
        Files.createDirectories(repo.resolve(".git"));
        return repo;
    }

    /** The launched application scans aisdlc.ui; the test classes there (other tests' apps and pages) stay out. */
    static final class MainClassesOnly extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            return reader.getResource().getURL().toString().contains("/test-classes/");
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof MainClassesOnly;
        }

        @Override
        public int hashCode() {
            return MainClassesOnly.class.hashCode();
        }
    }

    // ---- arguments ----

    @Test
    void parsesTheArguments() {
        UiLauncher.Options o = UiLauncher.Options.parse(new String[] {"--repo", "x", "--port", "8123", "--no-browser"});
        assertThat(o.repo()).isEqualTo(Path.of("x"));
        assertThat(o.port()).isEqualTo(8123);
        assertThat(o.noBrowser()).isTrue();
        assertThat(UiLauncher.Options.parse(new String[] {"--repo=y", "--port=0"}).port()).isZero();
        assertThat(UiLauncher.Options.parse(new String[0])).isEqualTo(new UiLauncher.Options(null, null, false, false,
                false));
    }

    @Test
    void aBadArgumentIsAUsageError() throws IOException {
        for (String[] args : List.of(new String[] {"--server.address=0.0.0.0"}, new String[] {"--port", "x"},
                new String[] {"--port", "70000"}, new String[] {"--repo"}, new String[] {"--no-browser=yes"},
                new String[] {"extra"})) {
            assertThatThrownBy(() -> UiLauncher.Options.parse(args)).isInstanceOf(AisdlcException.class)
                    .satisfies(e -> assertThat(((AisdlcException) e).exitCode()).isEqualTo(AisdlcException.USAGE));
        }
        UiLauncher.Outcome o = launcher(gitRepo("svc")).launch(new String[] {"--spring.main.sources=x"});
        assertThat(o).isEqualTo(new UiLauncher.Exited(2));
        assertThat(err()).contains("unknown argument", UiLauncher.USAGE);
    }

    @Test
    void versionPrintsTheVersionAndStartsNoServer() throws IOException {
        UiLauncher.Outcome o = launcher(gitRepo("svc")).launch(new String[] {"--version"});
        assertThat(o).isEqualTo(new UiLauncher.Exited(0));
        assertThat(out()).isEqualTo("aisdlc-ui " + UiLauncher.version() + System.lineSeparator());
        assertThat(UiLauncher.version()).isEqualTo(System.getProperty("aisdlc.version", "dev"));
        assertThat(home().resolve("ui")).doesNotExist();
        assertThat(browser.opened()).isEmpty();
    }

    @Test
    void mirrorWithLegacyIsRefusedBeforeAnythingStarts() throws IOException {
        TextFiles.write(dir.resolve("platform/platform.yaml"), "ui:\n  sdk: legacy\n  runtime:\n    source: mirror\n");
        UiLauncher.Outcome o = launcher(gitRepo("svc")).launch(new String[0]);
        assertThat(o).isEqualTo(new UiLauncher.Exited(2));
        assertThat(err()).contains("ui.runtime.source: mirror needs ui.sdk: current");
        assertThat(home().resolve("ui")).doesNotExist();
    }

    @Test
    void aRepoThatIsNoFolderOrNoGitRepoIsRefused() throws IOException {
        Path plain = Files.createDirectories(dir.resolve("plain"));
        assertThat(launcher(plain).launch(new String[] {"--repo", dir.resolve("missing").toString()}))
                .isEqualTo(new UiLauncher.Exited(2));
        assertThat(err()).contains("is not a folder");
        assertThat(launcher(plain).launch(new String[] {"--repo", plain.toString()})).isEqualTo(new UiLauncher.Exited(2));
        assertThat(err()).contains("is not inside a git repo");
    }

    @Test
    void theLaunchRepoIsTheGitRepoOfRepoOrOfTheCurrentFolder() throws IOException {
        Path repo = gitRepo("svc");
        Path sub = Files.createDirectories(repo.resolve("src/main"));
        assertThat(launcher(sub).launchRepo(null)).isEqualTo(repo);
        assertThat(launcher(dir).launchRepo(Path.of("svc/src"))).isEqualTo(repo);
        assertThat(launcher(Files.createDirectories(dir.resolve("plain"))).launchRepo(null)).isNull();
    }

    @Test
    void thePlatformHomeIsAisdlcHomeElseInstallJsonNotTheJarsFolder() {
        UiLauncher l = launcher(dir);
        InstallInfo info = new InstallInfo();
        info.platformHome = dir.resolve("installed-platform").toString();
        info.team = new InstallInfo.Team();
        info.team.dir = dir.resolve("team").toString();
        assertThat(l.locations(UserHome.of(home()), info).platformHome()).isEqualTo(dir.resolve("platform"));
        UiLauncher noEnv = new UiLauncher(name -> null, dir, Clock.system(), browser, System.out, System.err,
                i -> false, ctx -> { });
        Locations fromInstall = noEnv.locations(UserHome.of(home()), info);
        assertThat(fromInstall.platformHome()).isEqualTo(dir.resolve("installed-platform"));
        assertThat(fromInstall.teamDir()).isEqualTo(dir.resolve("team"));
        assertThat(fromInstall.userHome()).isEqualTo(home().toAbsolutePath().normalize());
        assertThat(noEnv.locations(UserHome.of(home()), null).platformHome()).isNull();
    }

    @Test
    void springReadsItsConfigurationFromTheJarOnly() {
        Map<String, Object> p = UiLauncher.springProperties(UserHome.of(home()));
        assertThat(p).containsEntry("spring.config.location", "optional:classpath:/");
        assertThat((String) p.get("aisdlc.ui.log")).endsWith("user-home/ui/ui.log").doesNotContain("\\");
    }

    // ---- second launch, without a server here (8.5) ----

    @Test
    void aSecondLaunchWritesALaunchFileOpensTheRunningUiAndExits() throws IOException {
        new InstanceFile(UserHome.of(home())).write(new InstanceFile.Instance(4242, 51234, "v", "t"));
        UiLauncher.Outcome o = launcher(gitRepo("svc"), i -> i.port() == 51234, browser).launch(new String[0]);
        assertThat(o).isEqualTo(new UiLauncher.Exited(0));
        assertThat(browser.last()).matches("http://127\\.0\\.0\\.1:51234/launch\\?t=[0-9a-f]{64}");
        String token = browser.lastToken();
        List<Path> files = launchFiles();
        assertThat(files).hasSize(1);
        JsonNode file = Json.readTree(files.get(0));
        assertThat(file.path("sha256").asText()).isEqualTo(Ids.sha256(token));
        assertThat(file.path("expiresAt").asText()).isNotBlank();
        assertThat(TextFiles.read(files.get(0))).doesNotContain(token);
        assertThat(out()).contains("already running at http://127.0.0.1:51234/").doesNotContain(token);
        // the running UI's record is left alone
        assertThat(new InstanceFile(UserHome.of(home())).read()).isPresent();
    }

    @Test
    void aSecondLaunchWithNoBrowserPrintsTheAddress() throws IOException {
        new InstanceFile(UserHome.of(home())).write(new InstanceFile.Instance(4242, 51234, "v", "t"));
        UiLauncher.Outcome o = launcher(gitRepo("svc"), i -> true, browser).launch(new String[] {"--no-browser"});
        assertThat(o).isEqualTo(new UiLauncher.Exited(0));
        assertThat(browser.opened()).isEmpty();
        assertThat(out()).containsPattern("http://127\\.0\\.0\\.1:51234/launch\\?t=[0-9a-f]{64}");
        assertThat(launchFiles()).hasSize(1);
    }

    private List<Path> launchFiles() throws IOException {
        Path d = UserHome.of(home()).launchDir();
        if (!Files.isDirectory(d)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(d)) {
            return s.toList();
        }
    }

    // ---- the real server ----

    @Test
    void theLauncherOpensTheBrowserPrintsNoTokenAndASecondLaunchOpensTheRunningUi() throws Exception {
        // Spring's request logging at DEBUG would write /launch?t=...: the UI log must still hold no secret
        System.setProperty("logging.level.org.springframework.web", "DEBUG");
        LoggingSystem.get(getClass().getClassLoader()).cleanUp();
        Path repo = gitRepo("svc");
        UiLauncher.Outcome o = launcher(Files.createDirectories(repo.resolve("sub")), InstanceFile.Liveness.system(),
                browser).launch(new String[0]);
        assertThat(o).as("err: %s", err()).isInstanceOf(UiLauncher.Running.class);
        running = ((UiLauncher.Running) o).context();
        int port = ((UiLauncher.Running) o).port();
        String host = "127.0.0.1:" + port;

        // the browser got the launch address; the console one line, without the token
        assertThat(browser.opened()).singleElement().asString()
                .matches("http://127\\.0\\.0\\.1:" + port + "/launch\\?t=[0-9a-f]{64}");
        String token = browser.lastToken();
        assertThat(out().lines()).containsExactly(UiStartup.runningLine(port));
        assertThat(out()).doesNotContain(token);
        assertThat(running.getBean(UiContext.class).launchRepo()).isEqualTo(repo);

        InstanceFile.Instance instance = new InstanceFile(UserHome.of(home())).read().orElseThrow();
        assertThat(instance.pid()).isEqualTo(ProcessHandle.current().pid());
        assertThat(instance.port()).isEqualTo(port);
        assertThat(instance.version()).isEqualTo(UiLauncher.version());

        // the start token opens the UI once
        RawHttp.Response launch = RawHttp.get(port, "/launch?t=" + token, host, null);
        assertThat(launch.status()).isEqualTo(303);
        String setCookie = launch.header("Set-Cookie");
        String cookie = setCookie.substring("aisdlc_ui=".length(), setCookie.indexOf(';'));
        assertThat(RawHttp.get(port, "/health", host, cookie).status()).isEqualTo(200);
        assertThat(RawHttp.get(port, "/launch?t=" + token, host, null).status()).isEqualTo(401);

        // a second aisdlc-ui: a launch file, the browser at the running UI, exit 0
        FakeBrowser second = new FakeBrowser();
        outBytes.reset();
        UiLauncher.Outcome again = launcher(repo, InstanceFile.Liveness.system(), second).launch(new String[0]);
        assertThat(again).isEqualTo(new UiLauncher.Exited(0));
        assertThat(second.last()).matches("http://127\\.0\\.0\\.1:" + port + "/launch\\?t=[0-9a-f]{64}");
        assertThat(launchFiles()).hasSize(1);
        assertThat(out()).contains("already running").doesNotContain(second.lastToken());
        RawHttp.Response handOver = RawHttp.get(port, "/launch?t=" + second.lastToken(), host, null);
        assertThat(handOver.status()).isEqualTo(303);
        assertThat(launchFiles()).isEmpty();
        String cookie2 = handOver.header("Set-Cookie").substring("aisdlc_ui=".length(),
                handOver.header("Set-Cookie").indexOf(';'));

        running.close();
        running = null;
        // a clean stop removes instance.json
        assertThat(UserHome.of(home()).uiInstanceFile()).doesNotExist();

        // the UI log: written, Spring's request lines in it, and no secret
        String log = TextFiles.read(UserHome.of(home()).uiLog());
        assertThat(log).contains("listening on 127.0.0.1:" + port).contains("\"/health\"");
        for (String secret : List.of(token, cookie, second.lastToken(), cookie2)) {
            assertThat(log).doesNotContain(secret);
        }
        LoggingSystem.get(getClass().getClassLoader()).cleanUp();
        ((LoggerContext) LoggerFactory.getILoggerFactory()).reset();
    }

    @Test
    void aStaleInstanceFileIsRemovedAndNoBrowserPrintsTheLaunchAddress() throws Exception {
        UserHome home = UserHome.of(home());
        new InstanceFile(home).write(new InstanceFile.Instance(Long.MAX_VALUE, 1, "old", "2026-01-01T00:00:00Z"));
        Path repo = gitRepo("svc");
        UiLauncher.Outcome o = launcher(dir, InstanceFile.Liveness.system(), browser)
                .launch(new String[] {"--no-browser", "--repo", repo.toString()});
        assertThat(o).as("err: %s", err()).isInstanceOf(UiLauncher.Running.class);
        running = ((UiLauncher.Running) o).context();
        int port = ((UiLauncher.Running) o).port();

        assertThat(browser.opened()).isEmpty();
        assertThat(out().lines()).hasSize(2);
        assertThat(out().lines().findFirst().orElseThrow())
                .matches("Open this address in your browser: http://127\\.0\\.0\\.1:" + port + "/launch\\?t=[0-9a-f]{64}");
        assertThat(out()).contains(UiStartup.runningLine(port));
        InstanceFile.Instance now = new InstanceFile(home).read().orElseThrow();
        assertThat(now.pid()).isEqualTo(ProcessHandle.current().pid());
        assertThat(now.port()).isEqualTo(port);
        assertThat(Objects.requireNonNull(running.getBean(UiContext.class)).launchRepo()).isEqualTo(repo);
    }
}
