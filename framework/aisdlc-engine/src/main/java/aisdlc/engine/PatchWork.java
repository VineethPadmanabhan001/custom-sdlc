package aisdlc.engine;

import aisdlc.contract.DeviationPatchService;
import aisdlc.contract.DeviationPatches;
import aisdlc.contract.DeviationsFile;
import aisdlc.contract.EffectiveContract;
import aisdlc.contract.JsonPatch;
import aisdlc.contract.OpenApiModel;
import aisdlc.contract.PatchDiff;
import aisdlc.contract.PinFile;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.questions.ClarificationsDoc;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * What stage 5 ({@link ClarifyPatches}) and the late-answer runs ({@link LateAnswers}) share about the griller's
 * {@code deviation-patches.yaml}: which patches are refused, which still need the developer's accept, how an accepted
 * one is merged, and how the quick mode (agreement A-1) checks patches that have no clarifications item.
 *
 * <p>Everything here reads the files fresh, so it gives the same answer in a later process.
 */
final class PatchWork {

    private static final Pattern D_ID = Pattern.compile("^D-\\d+$");

    private final Engine engine;

    PatchWork(Engine engine) {
        this.engine = engine;
    }

    /** True when patches matter: contract tests are not off and a contract is pinned. */
    boolean enabled(FeatureState s) {
        if (s.contract == null || s.contract.name == null || s.contract.name.isBlank()) {
            return false;
        }
        return !"off".equals(EffectiveContract.modeOf(engine.config()));
    }

    static boolean quick(FeatureState s) {
        return FeatureState.MODE_QUICK.equals(s.mode);
    }

    private DeviationPatchService service() {
        return new DeviationPatchService(engine.root(), engine.clock(), engine.config());
    }

    /** The verdicts on every patch in the file; empty when there is no file. May throw when the file is not valid YAML. */
    List<DeviationPatchService.Verdict> verdicts(String feature, FeatureState s) {
        if (quick(s)) {
            return quickReview(feature, null);
        }
        return service().review(feature).verdicts();
    }

    /** The reasons patches are refused, one line each: {@code D-001: code: message}. Never throws. */
    List<String> refusals(String feature, FeatureState s) {
        List<String> out = new ArrayList<>();
        if (!enabled(s)) {
            return out;
        }
        try {
            for (DeviationPatchService.Verdict v : verdicts(feature, s)) {
                if (!v.accepted()) {
                    for (DeviationPatchService.Refusal r : v.refusals()) {
                        out.add("patch " + v.deviation() + " is refused: " + r.code() + ": " + r.message());
                    }
                }
            }
        } catch (AisdlcException e) {
            out.add(e.getMessage());
        }
        return out;
    }

    /** {@code Side: design} deviations of {@code clarifications.md} that have no patch, in the file or already merged. */
    List<String> missing(String feature, FeatureState s) {
        List<String> out = new ArrayList<>();
        if (!enabled(s) || quick(s) || !Files.isRegularFile(engine.paths().clarificationsMd(feature))) {
            return out;
        }
        Set<String> patched = new HashSet<>();
        try {
            DeviationPatches.read(engine.paths().deviationPatches(feature)).forEach(p -> patched.add(p.deviation()));
        } catch (AisdlcException e) {
            return out; // the refusal text of the broken file is the failure
        }
        DeviationsFile merged = DeviationsFile.read(engine.paths().deviationsFile());
        ClarificationsDoc doc = ClarificationsDoc.parse(TextFiles.read(engine.paths().clarificationsMd(feature)));
        for (ClarificationsDoc.Item item : doc.items()) {
            if (item.kind() == 'D' && "design".equalsIgnoreCase(item.key("side")) && !patched.contains(item.id())
                    && !merged.deviations.containsKey(DeviationsFile.key(feature, item.id()))) {
                out.add(item.id() + " has Side: design but no patch in " + engine.paths().rel(engine.paths().deviationPatches(feature)));
            }
        }
        return out;
    }

    /** The patches that pass the rules and are not yet merged as they stand now (new, or changed since they were accepted). */
    List<DeviationPatchService.Verdict> toAsk(String feature, FeatureState s) {
        List<DeviationPatchService.Verdict> out = new ArrayList<>();
        if (!enabled(s)) {
            return out;
        }
        DeviationsFile merged = DeviationsFile.read(engine.paths().deviationsFile());
        for (DeviationPatchService.Verdict v : verdicts(feature, s)) {
            if (!v.accepted()) {
                continue;
            }
            DeviationsFile.Entry have = merged.deviations.get(v.key());
            if (have == null || !have.isActive() || !same(have, v.entry())) {
                out.add(v);
            }
        }
        return out;
    }

    private static boolean same(DeviationsFile.Entry a, DeviationsFile.Entry b) {
        return a.locations.equals(b.locations) && a.ops.equals(b.ops);
    }

    /** The plain text a patch ask shows: who owns the deviation, then the difference the patch makes. */
    String askDetail(DeviationPatchService.Verdict v) {
        DeviationsFile.Entry e = v.entry();
        String head = e == null ? "" : v.deviation() + ": " + e.title + "\nOwner: " + e.owner + ". Side: " + e.side + ".\n\n";
        return head + (v.diff() == null ? "" : v.diff());
    }

    /**
     * Merges one accepted patch into {@code deviations.yaml} and writes the effective contract again. The patch is
     * checked again; a refusal now (the files changed since the ask) is an error and nothing is written.
     */
    void accept(String feature, FeatureState s, String stepId, String deviation) {
        if (quick(s)) {
            List<DeviationPatchService.Verdict> all = quickReview(feature, stepId);
            DeviationPatchService.Verdict v = all.stream().filter(x -> deviation.equals(x.deviation())).findFirst().orElse(null);
            if (v == null || !v.accepted()) {
                throw AisdlcException.refused("the patch for " + deviation + " is not acceptable now: "
                        + (v == null ? "it is no longer in the patch file" : v.refusalText().strip()));
            }
            PinFile pin = PinFile.read(engine.paths().pinFile());
            DeviationsFile file = DeviationsFile.read(engine.paths().deviationsFile());
            file.contract = pin.name();
            file.deviations.put(v.key(), v.entry());
            file.write(engine.paths().deviationsFile());
            aisdlc.contract.DeviationReapply.closeSettled(engine.paths(), feature);
            new EffectiveContract(engine.root(), engine.clock(), engine.config()).write(feature);
            return;
        }
        DeviationPatchService.Merged m = service().accept(feature, stepId, List.of(deviation));
        if (m.merged().isEmpty()) {
            String why = m.refused().isEmpty() ? "it is no longer in the patch file" : m.refused().get(0).refusalText().strip();
            throw AisdlcException.refused("the patch for " + deviation + " is not acceptable now: " + why);
        }
    }

    /** Makes sure the effective file exists and is current once every patch is accepted (it equals the pinned file with none). */
    void ensureEffective(String feature, FeatureState s) {
        if (!enabled(s)) {
            return;
        }
        EffectiveContract eff = new EffectiveContract(engine.root(), engine.clock(), engine.config());
        if (eff.currentSha256() == null || s.contract.effectiveSha256 == null) {
            eff.write(feature);
        }
    }

    // ---- quick mode (A-1) ----

    /**
     * The rules of N-9 for quick mode, where the feature has no {@code clarifications.md}: a patch needs no
     * clarifications item. The jar records it with owner {@code developer}, side {@code design} and the patch's own
     * {@code title}. Every other rule of section 10.2 applies.
     */
    List<DeviationPatchService.Verdict> quickReview(String feature, String step) {
        Paths paths = engine.paths();
        List<DeviationPatches.Patch> patches = DeviationPatches.read(paths.deviationPatches(feature));
        List<String> titles = patchTitles(paths.deviationPatches(feature));
        PinFile pin = PinFile.read(paths.pinFile());
        JsonNode pinned = Json.readYamlTree(paths.contractDir().resolve(pin.file));
        DeviationsFile existing = DeviationsFile.read(paths.deviationsFile());

        Map<String, DeviationsFile.Entry> pending = new TreeMap<>();
        List<List<DeviationPatchService.Refusal>> refusals = new ArrayList<>();
        String[] keys = new String[patches.size()];
        Set<String> seen = new HashSet<>();
        for (int n = 0; n < patches.size(); n++) {
            DeviationPatches.Patch p = patches.get(n);
            List<DeviationPatchService.Refusal> r = new ArrayList<>();
            for (String problem : p.problems()) {
                r.add(new DeviationPatchService.Refusal(DeviationPatchService.STRUCTURE, problem));
            }
            if (p.deviation() != null) {
                if (!D_ID.matcher(p.deviation()).matches()) {
                    r.add(new DeviationPatchService.Refusal(DeviationPatchService.UNKNOWN_DEVIATION,
                            "'" + p.deviation() + "' is not a deviation ID (D-001 and so on)"));
                }
                if (!seen.add(p.deviation())) {
                    r.add(new DeviationPatchService.Refusal(DeviationPatchService.DUPLICATE,
                            "the patch file has a second patch for " + p.deviation()));
                }
                keys[n] = DeviationsFile.key(feature, p.deviation());
            }
            if (r.isEmpty() && p.ops() != null) {
                int i = 0;
                for (JsonNode op : p.ops()) {
                    for (String pointer : JsonPatch.pointers(op)) {
                        boolean inside = false;
                        for (String loc : p.locations()) {
                            inside |= JsonPatch.isAtOrUnder(pointer, loc);
                        }
                        if (!inside) {
                            r.add(new DeviationPatchService.Refusal(DeviationPatchService.OUTSIDE_LOCATIONS, "op " + i + " ("
                                    + op.get("op").asText() + ") touches " + pointer + ", which is not at or under any of the "
                                    + "locations of " + p.deviation()));
                        }
                    }
                    i++;
                }
                // review A12 (FP4): the same location-too-broad rule as full mode
                for (String problem : DeviationPatches.tooBroadLocations(pinned, p.locations(), p.ops())) {
                    r.add(new DeviationPatchService.Refusal(DeviationPatchService.LOCATION_TOO_BROAD, problem));
                }
            }
            refusals.add(r);
            if (r.isEmpty()) {
                DeviationsFile.Entry e = new DeviationsFile.Entry();
                e.feature = feature;
                e.clarification = p.deviation();
                String title = n < titles.size() ? titles.get(n) : null;
                e.title = title == null || title.isBlank() ? "Quick change: deviation " + p.deviation() : title.strip();
                e.owner = "developer";
                e.side = "design";
                e.answer = "developer, quick change";
                e.status = DeviationsFile.ACTIVE;
                e.acceptedAt = engine.clock().iso();
                e.acceptedStep = step;
                e.locations = new ArrayList<>(p.locations());
                p.ops().forEach(e.ops::add);
                pending.put(keys[n], e);
            }
        }
        TreeMap<String, DeviationsFile.Entry> all = new TreeMap<>(existing.deviations);
        pending.keySet().forEach(all::remove);
        all.putAll(pending);
        JsonNode tree = pinned.deepCopy();
        Map<String, JsonNode[]> change = new HashMap<>(); // each accepted patch: the tree just before and just after it
        Map<String, List<DeviationPatchService.Refusal>> failed = new LinkedHashMap<>();
        for (Map.Entry<String, DeviationsFile.Entry> e : all.entrySet()) {
            if (!e.getValue().isActive() || !pending.containsKey(e.getKey())) {
                if (e.getValue().isActive()) {
                    try {
                        tree = JsonPatch.apply(tree, e.getValue().opsNode(), e.getKey());
                    } catch (AisdlcException ignored) {
                        // an old entry that no longer applies is the pin command's business
                    }
                }
                continue;
            }
            try {
                JsonNode next = JsonPatch.apply(tree, e.getValue().opsNode(), e.getKey());
                List<String> bad = OpenApiModel.problems(next);
                if (!bad.isEmpty()) {
                    failed.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(new DeviationPatchService.Refusal(
                            DeviationPatchService.INVALID_CONTRACT, "after the patch the contract is not valid: " + String.join("; ", bad)));
                } else {
                    change.put(e.getKey(), new JsonNode[] {tree, next});
                    tree = next;
                }
            } catch (AisdlcException ex) {
                failed.computeIfAbsent(e.getKey(), k -> new ArrayList<>())
                        .add(new DeviationPatchService.Refusal(DeviationPatchService.DOES_NOT_APPLY, ex.getMessage()));
            }
        }
        List<DeviationPatchService.Verdict> out = new ArrayList<>();
        for (int n = 0; n < patches.size(); n++) {
            DeviationPatches.Patch p = patches.get(n);
            List<DeviationPatchService.Refusal> r = new ArrayList<>(refusals.get(n));
            if (r.isEmpty() && keys[n] != null && failed.containsKey(keys[n])) {
                r.addAll(failed.get(keys[n]));
            }
            if (r.isEmpty()) {
                // review A12 (FP4): the patch's own change, as in full mode
                JsonNode[] c = change.get(keys[n]);
                String diff = c != null ? PatchDiff.renderChange(c[0], c[1], p) : PatchDiff.render(pinned, tree, p);
                out.add(new DeviationPatchService.Verdict(p.deviation(), keys[n], true, List.of(), diff,
                        pending.get(keys[n])));
            } else {
                out.add(new DeviationPatchService.Verdict(p.deviation(), keys[n], false, r, null, null));
            }
        }
        return out;
    }

    /** The {@code title} of each entry of the patch file's {@code patches} list, by position; null where there is none. */
    private static List<String> patchTitles(Path file) {
        List<String> out = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        JsonNode root = Json.readYamlTree(file);
        JsonNode list = root == null ? null : root.get("patches");
        if (list != null && list.isArray()) {
            for (JsonNode p : list) {
                out.add(p.isObject() && p.has("title") && p.get("title").isTextual() ? p.get("title").asText() : null);
            }
        }
        return out;
    }
}
