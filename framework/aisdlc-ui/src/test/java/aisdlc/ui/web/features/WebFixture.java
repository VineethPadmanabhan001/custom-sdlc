package aisdlc.ui.web.features;

import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.core.Clock;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.UserHome;
import aisdlc.engine.HumanActions;
import aisdlc.runner.RunnerHarness;
import aisdlc.runner.RunnerSettings;
import aisdlc.runner.StageRunner;
import aisdlc.ui.EngineMaker;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.ScreenAskBroker;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiContext;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiSettings;
import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import aisdlc.ui.web.live.ScreenRunEvents;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * WP34's test support for the screens (features, timeline, live, approvals, sessions), beside {@code TestUi}: a UI
 * context with the real platform home (so the repos' engines can issue steps) and the system clock (the runner harness
 * runs on real time), an {@link EngineMaker} that gives the fake engine (no test starts a CLI), and helpers for
 * {@code install.json}, {@code repos.json} and a repo's runner wired to the screens' brokers.
 *
 * <pre>
 * &#64;SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class}, webEnvironment = RANDOM_PORT)
 * &#64;AutoConfigureMockMvc
 * </pre>
 */
public final class WebFixture {

    /** The framework's platform folder, as the engine's tests use it. */
    public static final Path PLATFORM = Path.of(System.getProperty("basedir", ".")).resolve("../platform")
            .toAbsolutePath().normalize();
    public static final Duration WAIT = Duration.ofSeconds(60);

    private WebFixture() {
    }

    /** The context of the screens' Spring tests. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean(destroyMethod = "close")
        TestUi.Fixture uiFixture() {
            return TestUi.Fixture.create();
        }

        @Bean
        UiContext uiContext(TestUi.Fixture f) {
            Locations locations = Locations.of(PLATFORM, null, f.home.root());
            UiSettings settings = UiSettings.load(locations).requireValid();
            return new UiContext(f.home, locations, Clock.system(), settings, 0, null, "test", false, f.browser, f.out,
                    ctx -> f.exits.add("exit"));
        }

        @Bean
        EngineMaker engineMaker() {
            return ctx -> new FakeCopilotEngine();
        }
    }

    /** {@code install.json} with a stable {@code aisdlc.jar}; returns the jar. */
    public static Path install(UserHome home) {
        try {
            Path jar = Files.createDirectories(home.binDir()).resolve("aisdlc.jar");
            Files.writeString(jar, "not a real jar");
            InstallInfo info = new InstallInfo();
            info.version = "1.0.0";
            info.jar = jar.toString();
            info.platformHome = PLATFORM.toString();
            info.write(home.installJson());
            return jar;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** No {@code install.json}. */
    public static void uninstall(UserHome home) {
        try {
            Files.deleteIfExists(home.installJson());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code repos.json} lists these repos (each needs an {@code .aisdlc} folder to be shown). */
    public static void listRepos(UserHome home, Path... roots) {
        List<Map<String, Object>> repos = new ArrayList<>();
        for (Path r : roots) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("path", r.toAbsolutePath().normalize().toString());
            repos.add(e);
        }
        Json.write(home.reposJson(), Map.of("repos", repos));
    }

    /** The repo's URL ID. */
    public static String id(Path root) {
        return RepoRegistry.idOf(root);
    }

    /**
     * The runner the screens use for the harness's repo: the harness's registry (fake Maven behind the real precheck)
     * and fake engine (the story's agents), with the screens' own permission broker, ask broker and events. It is put in
     * the repo's {@code UiEngines.perRepo} slot, where {@code UiRunners} finds it, with the harness's
     * {@code HumanActions}. Close it after the test.
     */
    public static StageRunner screenRunner(UiEngines engines, ScreenPermissionBroker broker, ScreenRunEvents events,
                                           RunnerHarness h) {
        Path root = h.env.root;
        String id = id(root);
        engines.perRepo(root, HumanActions.class, e -> h.actions);
        return engines.perRepo(root, StageRunner.class, e -> new StageRunner(h.registry, h.engineSupplier(),
                broker.forRepo(id), new ScreenAskBroker(), events.forRepo(id),
                RunnerSettings.defaults().withWatchMillis(100)));
    }

    /** Waits until the response's text meets {@code done}. */
    public static String await(MockHttpServletResponse res, Predicate<String> done) throws Exception {
        long end = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < end) {
            String s = res.getContentAsString();
            if (done.test(s)) {
                return s;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("the stream did not get there; it holds:\n" + res.getContentAsString());
    }

    /** Waits until the condition holds. */
    public static void until(java.util.function.BooleanSupplier ok, String what) throws InterruptedException {
        long end = System.nanoTime() + WAIT.toNanos();
        while (!ok.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("timed out waiting until " + what);
            }
            Thread.sleep(20);
        }
    }
}
