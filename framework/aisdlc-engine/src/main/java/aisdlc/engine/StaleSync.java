package aisdlc.engine;

import aisdlc.contract.Finding;
import aisdlc.contract.FindingsFile;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.ingest.Manifest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * After a re-ingest, marks the findings and questions that point to a changed or removed chunk as stale. The ingest does
 * not do this itself. The work is recorded in the history, so one ingest is handled once.
 */
public final class StaleSync {

    /** What a sync marked. */
    public record Result(boolean ran, List<String> questions, List<String> findings, int chunks) {
        static Result none() {
            return new Result(false, List.of(), List.of(), 0);
        }
    }

    static final String EVENT = "stale.synced";
    private static final Pattern COMPARED = Pattern.compile("(?m)^Compared with: (.*)$");

    private final Engine engine;

    public StaleSync(Engine engine) {
        this.engine = engine;
    }

    public Result sync(String feature) {
        Path manifestFile = engine.paths().designManifest(feature);
        if (!Files.isRegularFile(manifestFile) || !engine.store().exists(feature)) {
            return Result.none();
        }
        Manifest manifest = Json.read(manifestFile, Manifest.class);
        FeatureState state = engine.store().read(feature);
        for (FeatureState.HistoryEntry h : state.history) {
            if (EVENT.equals(h.event) && manifest.ingestedAt != null && manifest.ingestedAt.equals(h.detail.get("ingestedAt"))) {
                return Result.none();
            }
        }
        Set<String> affected = new LinkedHashSet<>();
        for (Manifest.ChunkEntry c : manifest.chunks) {
            if (Manifest.CHANGED.equals(c.status)) {
                affected.add(c.id);
            }
        }
        affected.addAll(manifest.removedChunks);

        List<String> staleFindings = new ArrayList<>();
        List<String> staleQuestions = new ArrayList<>();
        if (!affected.isEmpty()) {
            staleFindings = markFindings(feature, affected);
            if (Files.isRegularFile(engine.paths().questionsJson(feature))) {
                var svc = engine.questions(feature);
                staleQuestions.addAll(svc.markStaleByChunk(affected));
                if (!staleFindings.isEmpty()) {
                    staleQuestions.addAll(svc.markStaleByFinding(staleFindings));
                }
            }
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("ingestedAt", manifest.ingestedAt);
        detail.put("chunks", new ArrayList<>(affected));
        detail.put("findings", staleFindings);
        detail.put("questions", staleQuestions);
        engine.store().update(feature, s -> s.record(engine.clock(), EVENT, detail));
        return new Result(true, staleQuestions, staleFindings, affected.size());
    }

    /**
     * After the contract check ran again: a finding still marked stale was seen again by the check (one that is gone
     * became resolved), so it is open again.
     *
     * @return the IDs reopened
     */
    public List<String> reopenStale(String feature) {
        Path json = engine.paths().findingsJson(feature);
        FindingsFile file = FindingsFile.read(json);
        List<String> reopened = new ArrayList<>();
        if (file == null) {
            return reopened;
        }
        for (Finding f : file.findings) {
            if (Finding.STALE.equals(f.status)) {
                f.status = Finding.OPEN;
                reopened.add(f.id);
            }
        }
        if (!reopened.isEmpty()) {
            write(feature, file);
        }
        return reopened;
    }

    private List<String> markFindings(String feature, Set<String> chunks) {
        Path json = engine.paths().findingsJson(feature);
        FindingsFile file = FindingsFile.read(json);
        List<String> marked = new ArrayList<>();
        if (file == null) {
            return marked;
        }
        for (Finding f : file.findings) {
            if (Finding.OPEN.equals(f.status) && f.design != null && f.design.chunk != null && chunks.contains(f.design.chunk)) {
                f.status = Finding.STALE;
                marked.add(f.id);
            }
        }
        if (!marked.isEmpty()) {
            write(feature, file);
        }
        return marked;
    }

    private void write(String feature, FindingsFile file) {
        String operation = null;
        Path md = engine.paths().findingsMd(feature);
        if (Files.isRegularFile(md)) {
            Matcher m = COMPARED.matcher(aisdlc.core.TextFiles.read(md));
            if (m.find()) {
                operation = m.group(1);
            }
        }
        file.write(engine.paths().findingsJson(feature), md, operation);
    }
}
