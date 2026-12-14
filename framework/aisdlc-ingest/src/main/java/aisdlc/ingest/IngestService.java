package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

        SourceFiles.Built built = SourceFiles.build(doc, previous == null ? List.of() : previous.chunks);
        Manifest m = new Manifest();
        m.source.fileName = docx.getFileName().toString();
        m.source.sha256 = sourceSha;
        m.ingestedAt = clock.iso();
        m.chunks.addAll(built.chunks());
        m.removedChunks.addAll(built.removed());
        m.images.addAll(built.images());

        SourceFiles.write(paths.designDir(feature), paths.designMarkdown(feature), paths.designManifest(feature), doc,
                built.chunkTexts(), m);
        boolean recorded = recordState(feature, docx, sourceSha, m);
        return new Result(feature, m.source.fileName, sourceSha, paths.rel(paths.designDir(feature)), m.chunks,
                m.removedChunks, built.tables(), m.images, recorded);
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
