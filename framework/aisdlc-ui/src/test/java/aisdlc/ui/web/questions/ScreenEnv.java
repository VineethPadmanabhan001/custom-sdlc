package aisdlc.ui.web.questions;

import aisdlc.core.Locations;
import aisdlc.core.UserHome;
import aisdlc.engine.TestEnv;
import aisdlc.ui.FakeBrowser;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiContext;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiSettings;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.stages.StageController;
import aisdlc.ui.web.stages.StagePages;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * What the screens of WP35 need around a controller in a {@code @WebMvcTest} slice: a temp git repo with a started feature
 * (the engine test-jar's {@link TestEnv}), the platform home, a user home, and the UI's own {@link UiContext},
 * {@link RepoRegistry} and {@link UiEngines} on them, and the stage pages that show every screen's work (UI redesign,
 * step 3). The repo is the launch repo, so its URL ID is {@link Holder#repoId}.
 * The runner is not here: a test mocks {@code UiRunners}.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({RepoRegistry.class, UiEngines.class, FeatureTargets.class, StagePages.class, StageController.class})
public class ScreenEnv {

    /** The temp folder, the engine's test environment and the repo's URL ID. */
    public static final class Holder implements AutoCloseable {
        public final Path tmp;
        public final TestEnv env;
        public final UserHome home;
        public final String repoId;

        Holder() {
            try {
                this.tmp = Files.createTempDirectory("aisdlc-ui-screen");
                this.env = new TestEnv(tmp);
                this.home = UserHome.of(tmp.resolve("user-home"));
                this.repoId = RepoRegistry.idOf(env.root);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private boolean started;

        /**
         * A started feature with no question, at stage 0 (the repo is made once, and each test starts from here, which is
         * much faster than a new git repo for each test).
         */
        public void fresh() throws IOException {
            if (!started) {
                env.start();
                started = true;
            }
            Files.deleteIfExists(env.engine.paths().questionsJson(TestEnv.FEATURE));
            Files.deleteIfExists(env.engine.paths().questionsMd(TestEnv.FEATURE));
            env.engine.store().update(TestEnv.FEATURE, st -> {
                st.stage = 0;
                st.phase = 0;
                st.phases.clear();
                st.work.clear();
                st.prs.clear();
                st.prechecks.clear();
                st.contract = null;
                st.fix = null;
                st.openStep = null;
                st.run = null;
            });
        }

        public String base() {
            return "/r/" + repoId + "/f/" + TestEnv.FEATURE;
        }

        @Override
        public void close() {
            TestUi.deleteTree(tmp);
        }
    }

    @Bean(destroyMethod = "close")
    Holder screenHolder() {
        return new Holder();
    }

    @Bean(UiContext.BEAN)
    UiContext uiContext(Holder h) {
        Locations locations = Locations.of(h.env.platformHome, null, h.home.root());
        UiSettings settings = UiSettings.load(locations).requireValid();
        return new UiContext(h.home, locations, h.env.clock, settings, 0, h.env.root, "test", false, new FakeBrowser(),
                new PrintStream(new java.io.ByteArrayOutputStream()), ctx -> { });
    }
}
