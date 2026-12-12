package aisdlc.ingest;

import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.StateStore;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

/** Helpers shared by the ingest tests. */
final class TestSupport {

    static final String SAMPLE = "order-status-api-design.docx";
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"));

    private TestSupport() {
    }

    /** Copies a test resource into the folder and returns the new file. */
    static Path resource(String name, Path dir) throws IOException {
        Path target = dir.resolve(name);
        try (InputStream in = TestSupport.class.getResourceAsStream("/" + name)) {
            if (in == null) {
                throw new IOException("missing test resource " + name);
            }
            Files.createDirectories(dir);
            Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    /** Opens the sample with POI, lets the test change it, and saves it under another name. */
    static Path editedSample(Path dir, String fileName, java.util.function.Consumer<XWPFDocument> change) throws IOException {
        Path source = resource(SAMPLE, dir.resolve("src"));
        Path target = dir.resolve(fileName);
        try (InputStream in = Files.newInputStream(source); XWPFDocument doc = new XWPFDocument(in)) {
            change.accept(doc);
            try (OutputStream out = Files.newOutputStream(target)) {
                doc.write(out);
            }
        }
        return target;
    }

    static void startFeature(Path repo, String feature) {
        new StateStore(repo, CLOCK).create(FeatureState.create(feature, FeatureState.MODE_FULL, CLOCK));
    }
}
