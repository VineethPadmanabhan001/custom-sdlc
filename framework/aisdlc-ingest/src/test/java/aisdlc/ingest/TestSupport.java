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
import java.util.List;
import java.util.function.Consumer;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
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

    /** Makes an .xlsx with POI. */
    static Path xlsx(Path file, Consumer<XSSFWorkbook> build) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (XSSFWorkbook book = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(file)) {
            build.accept(book);
            book.write(out);
        }
        return file;
    }

    /** Makes a .pptx with POI. */
    static Path pptx(Path file, Consumer<XMLSlideShow> build) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (XMLSlideShow show = new XMLSlideShow(); OutputStream out = Files.newOutputStream(file)) {
            build.accept(show);
            show.write(out);
        }
        return file;
    }

    /** Makes a .docx with POI. */
    static Path docx(Path file, Consumer<XWPFDocument> build) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (XWPFDocument doc = new XWPFDocument(); OutputStream out = Files.newOutputStream(file)) {
            build.accept(doc);
            doc.write(out);
        }
        return file;
    }

    /** Writes UTF-8 text, creating the folder. */
    static Path text(Path file, String content) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, content);
        return file;
    }

    /** A small PNG of one colour. */
    static byte[] png(int rgb) {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 4; y++) {
                img.setRGB(x, y, rgb);
            }
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try {
            javax.imageio.ImageIO.write(img, "png", out);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** The chunk IDs a document gives on a first read. */
    static List<String> chunkIds(Doc doc) {
        return SourceFiles.build(doc, List.of()).chunks().stream().map(c -> c.id).toList();
    }

    /** The text of each chunk file a document gives on a first read. */
    static List<String> chunkTexts(Doc doc) {
        return SourceFiles.build(doc, List.of()).chunkTexts();
    }
}
