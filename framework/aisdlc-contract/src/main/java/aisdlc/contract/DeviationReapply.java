package aisdlc.contract;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Ids;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.questions.ClarificationsDoc;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Section 10.4: when a newer contract is pinned, every {@code active} entry is looked at again, in key order.
 * <ul>
 *   <li><b>Already included:</b> the new pinned file has, at each location, the value the patch would produce, and the
 *       patch's sources are gone. The entry becomes {@code incorporated}.
 *   <li><b>Still needed and applies:</b> kept {@code active}.
 *   <li><b>No longer applies</b> (or leaves an invalid contract): {@code conflict}, and a {@code patch-conflict} finding
 *       in its feature's {@code findings.json}.
 * </ul>
 */
public final class DeviationReapply {

    private DeviationReapply() {
    }

    /** What happened to each active entry, by key; {@code conflicts} also holds the reason. */
    public record Outcome(List<String> kept, List<String> incorporated, Map<String, String> conflicts) {
        public boolean changed() {
            return !incorporated.isEmpty() || !conflicts.isEmpty();
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kept", kept);
            m.put("incorporated", incorporated);
            m.put("conflicts", conflicts);
            return m;
        }
    }

    /**
     * Sets the status of each active entry of {@code file} (in place). {@code oldPinned} is the contract the patches were
     * written against (null when it is not known: nothing is then judged "included").
     */
    public static Outcome classify(JsonNode oldPinned, JsonNode newPinned, DeviationsFile file) {
        List<String> kept = new ArrayList<>();
        List<String> incorporated = new ArrayList<>();
        Map<String, String> conflicts = new LinkedHashMap<>();
        JsonNode runningOld = oldPinned == null ? null : oldPinned.deepCopy();
        JsonNode runningNew = newPinned.deepCopy();
        JsonNode finalOld = oldPinned == null ? null : appliedAll(oldPinned, file);
        for (Map.Entry<String, DeviationsFile.Entry> e : file.active()) {
            DeviationsFile.Entry entry = e.getValue();
            JsonNode after = null;
            JsonNode alone = null;
            if (runningOld != null) {
                after = tryApply(runningOld, entry, e.getKey());
                alone = tryApply(oldPinned, entry, e.getKey());
            }
            if (after != null && isIncluded(runningOld, after, alone, finalOld, runningNew, entry.locations)) {
                entry.status = DeviationsFile.INCORPORATED;
                incorporated.add(e.getKey());
                runningOld = after;
                continue;
            }
            try {
                JsonNode next = JsonPatch.apply(runningNew, entry.opsNode(), e.getKey());
                List<String> bad = OpenApiModel.problems(next);
                if (!bad.isEmpty()) {
                    throw AisdlcException.checkFailed("after the patch the contract is not valid: " + String.join("; ", bad));
                }
                runningNew = next;
                kept.add(e.getKey());
            } catch (AisdlcException ex) {
                entry.status = DeviationsFile.CONFLICT;
                conflicts.put(e.getKey(), ex.getMessage());
            }
            if (after != null) {
                runningOld = after;
            }
        }
        return new Outcome(kept, incorporated, conflicts);
    }

    private static JsonNode tryApply(JsonNode tree, DeviationsFile.Entry entry, String key) {
        try {
            return JsonPatch.apply(tree, entry.opsNode(), key);
        } catch (AisdlcException ex) {
            return null;
        }
    }

    /** The old contract with every active entry applied in order; an entry that does not apply is skipped. */
    private static JsonNode appliedAll(JsonNode oldPinned, DeviationsFile file) {
        JsonNode tree = oldPinned.deepCopy();
        for (Map.Entry<String, DeviationsFile.Entry> e : file.active()) {
            JsonNode next = tryApply(tree, e.getValue(), e.getKey());
            if (next != null) {
                tree = next;
            }
        }
        return tree;
    }

    /**
     * Included: at every location the new contract has what the patch would produce (applied after the earlier entries,
     * alone, or together with all the others, because entries may share a location such as a {@code required} list),
     * and the patch does change something.
     */
    private static boolean isIncluded(JsonNode before, JsonNode after, JsonNode alone, JsonNode all, JsonNode now,
                                      List<String> locations) {
        boolean changes = false;
        for (String loc : locations) {
            JsonNode have = JsonPatch.valueAt(now, loc);
            boolean match = JsonPatch.same(have, JsonPatch.valueAt(after, loc))
                    || (alone != null && JsonPatch.same(have, JsonPatch.valueAt(alone, loc)))
                    || (all != null && JsonPatch.same(have, JsonPatch.valueAt(all, loc)));
            if (!match) {
                return false;
            }
            if (!JsonPatch.same(JsonPatch.valueAt(after, loc), JsonPatch.valueAt(before, loc))) {
                changes = true;
            }
        }
        return changes;
    }

    /**
     * Closes the {@code patch-conflict} findings of the feature whose deviation is settled: a new patch was accepted (its
     * entry in {@code deviations.yaml} is no longer {@code conflict}, or is gone), or {@code clarifications.md} no longer
     * asks for one (the item is gone, or its side is now {@code contract}). Writes {@code findings.json} only on a change.
     */
    public static void closeSettled(Paths paths, String feature) {
        FindingsFile file = FindingsFile.read(paths.findingsJson(feature));
        if (file != null && settle(paths, feature, file.findings)) {
            file.write(paths.findingsJson(feature), paths.findingsMd(feature), null);
        }
    }

    /** Sets those findings to {@code resolved} in the list; true when one changed. */
    static boolean settle(Paths paths, String feature, List<Finding> findings) {
        List<Finding> open = findings.stream().filter(f -> Finding.PATCH_CONFLICT.equals(f.kind)
                && !Finding.RESOLVED.equals(f.status)).toList();
        if (open.isEmpty()) {
            return false;
        }
        DeviationsFile devs = DeviationsFile.read(paths.deviationsFile());
        ClarificationsDoc doc = Files.isRegularFile(paths.clarificationsMd(feature))
                ? ClarificationsDoc.parse(TextFiles.read(paths.clarificationsMd(feature))) : null;
        boolean changed = false;
        for (Finding f : open) {
            DeviationsFile.Entry e = devs.deviations.get(String.valueOf(f.extra().get("deviation")));
            boolean conflict = e != null && DeviationsFile.CONFLICT.equals(e.status);
            if (!conflict || doc != null && !asksForAPatch(doc, e.clarification)) {
                f.status = Finding.RESOLVED;
                changed = true;
            }
        }
        return changed;
    }

    private static boolean asksForAPatch(ClarificationsDoc doc, String id) {
        return doc.items().stream().anyMatch(i -> i.kind() == 'D' && i.id().equals(id) && !"contract".equalsIgnoreCase(i.key("side")));
    }

    /** Adds (or opens again) a {@code patch-conflict} finding for the entry in its feature's {@code findings.json}. */
    static void addFinding(Paths paths, Clock clock, String key, DeviationsFile.Entry entry, String reason, PinFile pin) {
        if (entry.feature == null || entry.feature.isBlank()) {
            return;
        }
        FindingsFile file = FindingsFile.read(paths.findingsJson(entry.feature));
        if (file == null) {
            file = new FindingsFile();
            file.contract.name = pin.name();
            file.contract.sha256 = pin.sha256;
            file.generatedAt = clock.iso();
        }
        Finding f = new Finding();
        f.kind = Finding.PATCH_CONFLICT;
        f.design = new Finding.DesignRef("clarifications", entry.clarification, entry.title);
        f.contract = new Finding.ContractRef(entry.locations.isEmpty() ? "" : entry.locations.get(0), null);
        f.message = "The patch of deviation " + key + " no longer applies to the newly pinned contract " + pin.name()
                + ": " + reason + ". Ask the owner (" + entry.owner + ") whether the contract now says what the "
                + "deviation wanted, or write a new patch.";
        f.setExtra("deviation", key);
        for (Finding old : file.findings) {
            if (old.key().equals(f.key())) {
                old.message = f.message;
                old.status = Finding.OPEN;
                file.write(paths.findingsJson(entry.feature), paths.findingsMd(entry.feature), null);
                return;
            }
        }
        List<String> ids = new ArrayList<>();
        file.findings.forEach(x -> ids.add(x.id));
        f.id = Ids.next("F", ids, 3);
        f.status = Finding.OPEN;
        file.findings.add(f);
        file.write(paths.findingsJson(entry.feature), paths.findingsMd(entry.feature), null);
    }
}
