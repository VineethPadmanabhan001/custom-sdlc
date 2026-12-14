package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * What the design and every extra source share (DD-12): the chunks of a read {@link Doc} with their IDs, statuses,
 * tables and images, matched against the previous manifest; and the files that hold them in a source folder
 * ({@code design/} or {@code inputs/<name>/}): the whole text, {@code chunks/<id>.md}, {@code images/} and
 * {@code manifest.json}.
 */
final class SourceFiles {

    /** Chunk entries in document order, the text of each chunk file, the removed chunk IDs, the images. */
    record Built(List<Manifest.ChunkEntry> chunks, List<String> chunkTexts, List<String> removed,
                 List<Manifest.ImageEntry> images, int tables) {
    }

    private SourceFiles() {
    }

    /** Splits the document into chunks and gives each its ID and status against the previous chunks (empty at first). */
    static Built build(Doc doc, List<Manifest.ChunkEntry> previous) {
        List<Doc.Block> blocks = doc.blocks();
        List<Sections.Section> sections = Sections.split(blocks);
        List<String> chunkTexts = new ArrayList<>();
        List<ChunkMatcher.Candidate> candidates = new ArrayList<>();
        for (Sections.Section s : sections) {
            String text = Markdown.render(blocks.subList(s.start(), s.end()), "../images");
            chunkTexts.add(text);
            candidates.add(new ChunkMatcher.Candidate(s.idBase(), s.heading(), s.level(), s.parent(), Ids.sha256(text)));
        }
        ChunkMatcher.Result match = ChunkMatcher.match(candidates, previous);

        List<Manifest.ChunkEntry> chunks = new ArrayList<>();
        int tableCount = 0;
        for (int i = 0; i < sections.size(); i++) {
            Sections.Section s = sections.get(i);
            Manifest.ChunkEntry e = new Manifest.ChunkEntry();
            e.id = match.ids().get(i);
            e.heading = s.heading();
            e.level = s.level();
            e.parent = s.parent() >= 0 ? match.ids().get(s.parent()) : null;
            e.file = "chunks/" + e.id + ".md";
            e.sha256 = candidates.get(i).sha256();
            e.status = match.statuses().get(i);
            int index = 0;
            for (int b = s.start(); b < s.ownEnd(); b++) {
                if (blocks.get(b) instanceof Doc.Table t) {
                    e.tables.add(tableEntry(++index, t));
                }
            }
            tableCount += e.tables.size();
            chunks.add(e);
        }
        List<String> removed = match.removed().stream()
                .filter(id -> chunks.stream().noneMatch(c -> c.id.equals(id))).toList();
        return new Built(chunks, chunkTexts, removed, imageEntries(doc, sections, match.ids()), tableCount);
    }

    private static Manifest.TableEntry tableEntry(int index, Doc.Table t) {
        Manifest.TableEntry te = new Manifest.TableEntry();
        te.index = index;
        for (Doc.Cell c : t.rows().get(0)) {
            te.header.add(c.plain());
        }
        Map<String, Integer> seen = new HashMap<>();
        for (int r = 1; r < t.rows().size(); r++) {
            List<String> cells = t.rows().get(r).stream().map(Doc.Cell::plain).toList();
            Manifest.RowEntry re = new Manifest.RowEntry();
            String key = cells.get(0).isBlank() ? "row-" + r : cells.get(0);
            int n = seen.merge(key, 1, Integer::sum);
            re.key = n == 1 ? key : key + "#" + n;
            re.cells.addAll(cells);
            re.sha256 = Ids.sha256(String.join("\u001f", cells));
            te.rows.add(re);
        }
        return te;
    }

    /** One entry per picture, owned by the chunk whose own text first shows it. */
    private static List<Manifest.ImageEntry> imageEntries(Doc doc, List<Sections.Section> sections, List<String> ids) {
        Map<Integer, String> owner = new LinkedHashMap<>();
        for (int b = 0; b < doc.blocks().size(); b++) {
            String chunk = null;
            for (int i = 0; i < sections.size(); i++) {
                if (b >= sections.get(i).start() && b < sections.get(i).ownEnd()) {
                    chunk = ids.get(i);
                }
            }
            for (int n : doc.blocks().get(b).images()) {
                owner.putIfAbsent(n, chunk);
            }
        }
        List<Manifest.ImageEntry> out = new ArrayList<>();
        for (Doc.Image img : doc.images()) {
            Manifest.ImageEntry e = new Manifest.ImageEntry();
            e.file = "images/" + img.fileName();
            e.sha256 = img.sha256();
            e.chunk = owner.get(img.number());
            e.needsDescription = true;
            out.add(e);
        }
        return out;
    }

    /**
     * Writes a source folder: {@code textFile} (the whole document, image links to {@code images}), the chunk files
     * (old ones cleared first), the images (old ones cleared first) and, last, the manifest.
     */
    static void write(Path dir, Path textFile, Path manifestFile, Doc doc, List<String> chunkTexts, Manifest m) {
        TextFiles.write(textFile, Markdown.render(doc.blocks(), "images"));
        Path chunks = dir.resolve("chunks");
        clearFiles(chunks);
        for (int i = 0; i < m.chunks.size(); i++) {
            TextFiles.write(chunks.resolve(m.chunks.get(i).id + ".md"), chunkTexts.get(i));
        }
        Path images = dir.resolve("images");
        clearFiles(images);
        try {
            if (!doc.images().isEmpty()) {
                Files.createDirectories(images);
            }
            for (Doc.Image img : doc.images()) {
                Files.write(images.resolve(img.fileName()), img.data());
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write images to " + images + ": " + e.getMessage(), e);
        }
        Json.write(manifestFile, m);
    }

    /** Deletes the regular files directly in the folder, if it exists. */
    static void clearFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                Files.delete(p);
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot clear " + dir + ": " + e.getMessage(), e);
        }
    }
}
