package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The versions of {@code clarifications.md} and {@code plan.md} (UI redesign plan, step 8; gap G6): when an agent step that
 * wrote one of them is reported, its text goes into the repo's object store, as the lock keeps the accepted one, and the
 * history gets a {@value #WRITTEN} event with the document, its version, its blob and the step. The step engine does it, so a
 * run from a terminal keeps its versions too.
 *
 * <p>A ref for each version, {@code refs/aisdlc/docs/<feature>/<document>/<n>}, keeps the blob: a draft that was sent back is
 * in no commit, and {@code git gc} would delete it. The refs stay on this machine: no refspec of the tool names them.
 *
 * <p>The tool's own ticks in {@code plan.md} are not a new version ({@link DocumentLocks#fingerprint}). Keeping versions is
 * extra: when git cannot do it, the step goes on without.
 */
public final class DocumentVersions {

    /** The history event. */
    public static final String WRITTEN = "document.written";
    /** The documents whose versions are kept. */
    public static final List<String> DOCUMENTS = List.of(DocumentLocks.CLARIFICATIONS, DocumentLocks.PLAN);

    private static final Pattern BLOB = Pattern.compile("[0-9a-f]{40,64}");

    /** One version of a document, as the history names it. */
    public record Version(String document, int n, String blob, String step, String at) {
    }

    private final Engine engine;

    public DocumentVersions(Engine engine) {
        this.engine = engine;
    }

    /** The kept versions of a document, the oldest first. A line of the history that names no real blob is left out. */
    public static List<Version> of(FeatureState s, String document) {
        List<Version> out = new ArrayList<>();
        for (FeatureState.HistoryEntry h : s.history) {
            Map<String, Object> d = h.detail;
            if (WRITTEN.equals(h.event) && d != null && document.equals(d.get("document")) && d.get("version") instanceof Number n
                    && d.get("blob") instanceof String b && BLOB.matcher(b).matches()) {
                out.add(new Version(document, n.intValue(), b, d.get("step") == null ? null : d.get("step").toString(), h.at));
            }
        }
        return out;
    }

    /**
     * The documents an agent step changed, stored but not yet recorded: called when the step is reported, before the stage
     * looks at its result, since a result that is refused may put the file back. Only the document the step's agent writes
     * is looked at: the tool's own entry in the other one is not that agent's work.
     */
    List<Version> written(String feature, FeatureState s, FeatureState.OpenStep step, String role) {
        List<Version> out = new ArrayList<>();
        for (String doc : DOCUMENTS) {
            if (!(doc.equals(DocumentLocks.PLAN) ? "planner" : "griller").equals(role)) {
                continue;
            }
            try {
                Path file = doc.equals(DocumentLocks.PLAN) ? engine.paths().planMd(feature) : engine.paths().clarificationsMd(feature);
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                List<Version> before = of(s, doc);
                DocumentLocks locks = new DocumentLocks(engine);
                String last = before.isEmpty() ? s.history.stream().anyMatch(h -> "state.rebuilt".equals(h.event))
                        ? DocumentLocks.lockOf(s, doc).acceptedBlob : null : before.get(before.size() - 1).blob();
                if (last != null && DocumentLocks.fingerprint(doc, locks.textOfBlob(last)).equals(DocumentLocks.fingerprint(doc,
                        TextFiles.read(file)))) {
                    continue;
                }
                String blob = locks.blobOf(feature, doc);
                if (blob != null && BLOB.matcher(blob).matches()) {
                    out.add(new Version(doc, next(feature, doc, before), blob, step.id, null));
                }
            } catch (RuntimeException e) {
                // a version that cannot be kept never stops the step
            }
        }
        return out;
    }

    /** The next number: after the last recorded one, and after any ref that a rebuilt state no longer knows. */
    private int next(String feature, String doc, List<Version> before) {
        int n = before.isEmpty() ? 0 : before.get(before.size() - 1).n();
        Git.Result r = engine.git().exec("for-each-ref", "--format=%(refname)", ref(feature, doc, ""));
        if (r.exitCode() == 0) {
            for (String line : r.out().split("\\R")) {
                String last = line.substring(line.lastIndexOf('/') + 1).strip();
                if (last.matches("\\d{1,6}")) {
                    n = Math.max(n, Integer.parseInt(last));
                }
            }
        }
        return n + 1;
    }

    /** Keeps the versions with a ref each, and returns their events for the history. */
    List<Map<String, Object>> keep(String feature, List<Version> versions) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Version v : versions) {
            if (engine.git().exec("update-ref", ref(feature, v.document(), String.valueOf(v.n())), v.blob()).exitCode() != 0) {
                continue;
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("document", v.document());
            d.put("version", v.n());
            d.put("blob", v.blob());
            d.put("step", v.step());
            out.add(d);
        }
        return out;
    }

    private static String ref(String feature, String doc, String n) {
        return "refs/aisdlc/docs/" + feature + "/" + doc + "/" + n;
    }
}
