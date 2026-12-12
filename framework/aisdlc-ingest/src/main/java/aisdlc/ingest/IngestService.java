package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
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

/** {@code aisdlc ingest}: a Word design into {@code docs/aisdlc/<feature>/design/} (DD-12). */
public final class IngestService {

    private final Paths paths;
    private final Clock clock;

    public IngestService(Path repoRoot) {
        this(repoRoot, Clock.system());
    }

    public IngestService(Path repoRoot, Clock clock) {
        this.paths = new Paths(repoRoot);
        this.clock = clock;
    }

    /** What an ingest did. */
    public record Result(String feature, String source, String sha256, String designDir, List<Manifest.ChunkEntry> chunks,
                         List<String> removedChunks, int tables, List<Manifest.ImageEntry> images, boolean stateRecorded) {

        public long count(String status) {
            return chunks.stream().filter(c -> status.equals(c.status)).count();
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("feature", feature);
            m.put("source", source);
            m.put("sha256", sha256);
            m.put("designDir", designDir);
            Map<String, Object> counts = new LinkedHashMap<>();
            counts.put("chunks", chunks.size());
            counts.put("new", count(Manifest.NEW));
            counts.put("changed", count(Manifest.CHANGED));
            counts.put("unchanged", count(Manifest.UNCHANGED));
            counts.put("removed", removedChunks.size());
            counts.put("tables", tables);
            counts.put("images", images.size());
            m.put("counts", counts);
            List<Map<String, Object>> list = new ArrayList<>();
            for (Manifest.ChunkEntry c : chunks) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("id", c.id);
                e.put("status", c.status);
                list.add(e);
            }
            m.put("chunks", list);
            m.put("removedChunks", removedChunks);
            m.put("imagesNeedingDescription", images.stream().filter(i -> i.needsDescription).map(i -> i.file).toList());
            m.put("stateRecorded", stateRecorded);
            return m;
        }
    }

    public Result ingest(Path docx, String feature) {
        Feature.require(feature);
        Doc doc = DocxReader.read(docx);
        if (doc.blocks().isEmpty()) {
            throw AisdlcException.usage(docx.getFileName() + " has no headings, text or tables to ingest");
        }
        String sourceSha = Ids.sha256(docx);
        Manifest previous = readPrevious(feature);

        List<Doc.Block> blocks = doc.blocks();
        List<Sections.Section> sections = Sections.split(blocks);
        List<String> chunkTexts = new ArrayList<>();
        List<ChunkMatcher.Candidate> candidates = new ArrayList<>();
        for (Sections.Section s : sections) {
            String text = Markdown.render(blocks.subList(s.start(), s.end()), "../images");
            chunkTexts.add(text);
            candidates.add(new ChunkMatcher.Candidate(s.idBase(), s.heading(), s.level(), s.parent(), Ids.sha256(text)));
        }
        ChunkMatcher.Result match = ChunkMatcher.match(candidates, previous == null ? List.of() : previous.chunks);

        Manifest m = new Manifest();
        m.source.fileName = docx.getFileName().toString();
        m.source.sha256 = sourceSha;
        m.ingestedAt = clock.iso();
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
            m.chunks.add(e);
        }
        m.removedChunks.addAll(match.removed().stream()
                .filter(id -> m.chunks.stream().noneMatch(c -> c.id.equals(id))).toList());
        m.images.addAll(imageEntries(doc, sections, match.ids()));

        write(feature, doc, chunkTexts, m);
        boolean recorded = recordState(feature, docx, sourceSha, m);
        return new Result(feature, m.source.fileName, sourceSha, paths.rel(paths.designDir(feature)), m.chunks,
                m.removedChunks, tableCount, m.images, recorded);
    }

    private Manifest readPrevious(String feature) {
        Path file = paths.designManifest(feature);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        Manifest old;
        try {
            old = Json.read(file, Manifest.class);
        } catch (AisdlcException e) {
            throw AisdlcException.usage("cannot read the earlier " + paths.rel(file) + " (" + e.getMessage()
                    + "); delete it to ingest from scratch");
        }
        if (old.schema != Manifest.SCHEMA) {
            throw AisdlcException.usage(paths.rel(file) + " has schema " + old.schema + "; this jar reads " + Manifest.SCHEMA);
        }
        return old;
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

    private void write(String feature, Doc doc, List<String> chunkTexts, Manifest m) {
        TextFiles.write(paths.designMarkdown(feature), Markdown.render(doc.blocks(), "images"));
        Path chunks = paths.chunksDir(feature);
        clearFiles(chunks);
        for (int i = 0; i < m.chunks.size(); i++) {
            TextFiles.write(paths.chunkFile(feature, m.chunks.get(i).id), chunkTexts.get(i));
        }
        Path images = paths.imagesDir(feature);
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
        Json.write(paths.designManifest(feature), m);
    }

    private static void clearFiles(Path dir) {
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

    /** Records the ingest in the feature's state, when the feature has one. */
    private boolean recordState(String feature, Path docx, String sha, Manifest m) {
        StateStore store = new StateStore(paths.root(), clock);
        if (!store.exists(feature)) {
            return false;
        }
        store.update(feature, s -> {
            FeatureState.Ingest ing = new FeatureState.Ingest();
            ing.source = docx.getFileName().toString();
            ing.sha256 = sha;
            ing.at = m.ingestedAt;
            s.ingest = ing;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("source", ing.source);
            detail.put("sha256", sha);
            detail.put("chunks", m.chunks.size());
            detail.put("changed", m.chunks.stream().filter(c -> Manifest.CHANGED.equals(c.status)).count());
            detail.put("new", m.chunks.stream().filter(c -> Manifest.NEW.equals(c.status)).count());
            detail.put("removed", m.removedChunks.size());
            s.record(clock, "ingest", detail);
        });
        return true;
    }
}
