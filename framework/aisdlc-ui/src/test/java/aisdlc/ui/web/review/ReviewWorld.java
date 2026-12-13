package aisdlc.ui.web.review;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.UserHome;
import aisdlc.engine.TestEnv;
import aisdlc.questions.Answer;
import aisdlc.runner.RunView;
import aisdlc.runner.RunnerHarness;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiContext;
import aisdlc.ui.UiSettings;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * A temp repo with the sample story, the runner harness (fake engine, fake agents, fake Maven) and a UI context on it,
 * for the review screens' tests. The story is driven to a stage with {@link #toStage}; the screens then see the same
 * files and the same runner a person would.
 */
final class ReviewWorld implements AutoCloseable {

    static final String FEATURE = TestEnv.FEATURE;

    final Path tmp;
    final RunnerHarness h;
    final UserHome home;
    final UiContext context;

    ReviewWorld() {
        try {
            tmp = Files.createTempDirectory("aisdlc-wp36");
            h = new RunnerHarness(tmp);
            home = UserHome.of(tmp.resolve("user-home"));
            // decisions (patches) are accepted at once; a question waits for the developer, as the UI's broker does
            h.asks.rule(a -> a.isChoice() ? aisdlc.runner.AskReply.choose("accept", null)
                    : aisdlc.runner.AskReply.waitForDeveloper());
            h.env.start();
            Files.createDirectories(home.root());
            Json.write(home.reposJson(), Map.of("repos", List.of(Map.of("path", h.env.root.toString()))));
            InstallInfo info = new InstallInfo();
            info.jar = h.env.jar.toString();
            info.platformHome = h.env.platformHome.toString();
            info.write(home.installJson());
            Locations locations = Locations.of(h.env.platformHome, null, home.root());
            context = new UiContext(home, locations, Clock.system(), UiSettings.load(locations).requireValid(), 0, null,
                    "test", false, url -> { },
                    new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8), c -> { });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    String repoId() {
        return RepoRegistry.idOf(h.env.root);
    }

    /** {@code /r/<repo>/f/order-status}. */
    String base() {
        return "/r/" + repoId() + "/f/" + FEATURE;
    }

    Path reviews(String doc) {
        return h.env.featureDir().resolve("reviews").resolve(doc + ".md");
    }

    /**
     * Drives the sample story to {@code stage} (5, 6 or 7), each stage's run done: 5 has {@code clarifications.md}, 6
     * has {@code plan.md}, 7 waits for the plan PR.
     */
    void toStage(int stage) throws Exception {
        TestEnv env = h.env;
        env.ingest();
        env.pin();
        env.checkContract();
        env.setStage(4);
        RunView v = h.startAndSettle();
        assertThat(v.status()).as(v.reason()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
        Thread.sleep(1100); // an answer counts for the next round when it is recorded in a later second
        env.questions().answer("GQ-001", "orderId, as the design says", null, Answer.UI);
        h.runner().answered(RunnerHarness.FEATURE, v.stepId());
        v = h.settle();
        assertThat(v.answerKind()).as(v.reason()).isEqualTo("done");
        for (int s = 5; s <= stage; s++) {
            v = h.next();
            assertThat(v.status()).as(v.reason()).isEqualTo(RunView.Status.IDLE);
        }
        assertThat(env.state().stage).isEqualTo(stage);
    }

    /** How many sessions the fake engine has opened for this agent. */
    long sessionsOf(String agent) {
        return h.copilot().sessions().stream().filter(s -> agent.equals(s.spec().agent())).count();
    }

    @Override
    public void close() {
        h.close();
        TestUi.deleteTree(tmp);
    }
}
