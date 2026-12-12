package aisdlc.contract;

import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.StateStore;
import aisdlc.ingest.IngestService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;

/** Helpers shared by the contract tests. */
final class TestSupport {

    static final String DOCX = "order-status-api-design.docx";
    static final String YAML = "orders-api.yaml";
    static final String FEATURE = "order-status";
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"));

    private TestSupport() {
    }

    static Path resource(String name, Path dir) throws IOException {
        Path target = dir.resolve(name);
        try (InputStream in = TestSupport.class.getResourceAsStream("/" + name)) {
            if (in == null) {
                throw new IOException("missing test resource " + name);
            }
            Files.createDirectories(dir);
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    static String resourceText(String name) throws IOException {
        try (InputStream in = TestSupport.class.getResourceAsStream("/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** A repo with the feature started and the sample design ingested. */
    static void startAndIngest(Path repo) throws IOException {
        new StateStore(repo, CLOCK).create(FeatureState.create(FEATURE, FeatureState.MODE_FULL, CLOCK));
        new IngestService(repo, CLOCK).ingest(resource(DOCX, repo.resolve("input")), FEATURE);
    }

    /** Writes the contract text to a file and pins it. */
    static ContractPin.Result pin(Path repo, String yamlText) throws IOException {
        Path file = repo.resolve("input").resolve(YAML);
        Files.createDirectories(file.getParent());
        Files.writeString(file, yamlText, StandardCharsets.UTF_8);
        return new ContractPin(repo, CLOCK).pin(file, null, FEATURE);
    }
}
