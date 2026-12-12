package aisdlc.questions;

import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Locations;
import aisdlc.core.StateStore;
import aisdlc.core.Templates;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/** A temp repo with one started feature, a manual clock and the platform templates. */
final class TestRepo {

    static final String FEATURE = "order-status";

    final Path root;
    final Clock.Manual clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
    final Templates templates;
    final StateStore states;

    TestRepo(Path root) throws IOException {
        this.root = root;
        Path platform = root.resolveSibling(root.getFileName() + "-platform");
        copy("clarifications.md", platform);
        copy("questions-export.md", platform);
        this.templates = new Templates(root, Locations.of(platform, null));
        this.states = new StateStore(root, clock);
        states.create(FeatureState.create(FEATURE, FeatureState.MODE_FULL, clock));
    }

    QuestionService service() {
        return new QuestionService(root, FEATURE, clock, templates);
    }

    void setRound(int round, boolean batch) {
        states.update(FEATURE, s -> {
            s.grill.round = round;
            s.grill.batch = batch;
        });
    }

    Path featureDir() {
        return root.resolve("docs/aisdlc").resolve(FEATURE);
    }

    static NewQuestion q(String text, String answerer, boolean blocking, String stakes) {
        return new NewQuestion(text, "why " + text, "rec " + text, answerer, blocking, stakes, null, null);
    }

    private static void copy(String name, Path platform) throws IOException {
        Path dir = platform.resolve("templates");
        Files.createDirectories(dir);
        try (InputStream in = TestRepo.class.getResourceAsStream("/platform/templates/" + name)) {
            Files.write(dir.resolve(name), in.readAllBytes());
        }
    }
}
