package aisdlc.contract;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionsFile;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks the griller's {@code deviation-patches.yaml} against the rules of N-9 (section 10.2) and merges the accepted
 * patches into {@code deviations.yaml} (O-1). {@link #review} changes nothing; {@link #accept} writes. The step engine
 * calls {@code review} to build the {@code patch} ask (each accepted verdict's {@code diff} is its {@code ask.detail}),
 * and {@code accept} after the developer agrees.
 */
public final class DeviationPatchService {

    /** Refusal codes. */
    public static final String STRUCTURE = "structure";
    public static final String DUPLICATE = "duplicate";
    public static final String UNKNOWN_DEVIATION = "unknown-deviation";
    public static final String NO_OWNER = "no-owner";
    public static final String SIDE_CONTRACT = "side-contract";
    public static final String SIDE_UNKNOWN = "side-unknown";
    public static final String ASSUMPTION_NO_QUESTION = "assumption-no-question";
    public static final String OUTSIDE_LOCATIONS = "outside-locations";
    public static final String DOES_NOT_APPLY = "does-not-apply";
    public static final String INVALID_CONTRACT = "invalid-contract";
    /** A location above a schema property or an operation (review finding A12). */
    public static final String LOCATION_TOO_BROAD = "location-too-broad";

    private static final Pattern D_ID = Pattern.compile("^D-\\d+$");
    private static final Pattern Q_ID = Pattern.compile("GQ-\\d+");
    private static final Pattern F_ID = Pattern.compile("F-\\d+");

    private final Paths paths;
    private final Clock clock;
    private final Config config;

    public DeviationPatchService(Path repoRoot) {
        this(repoRoot, Clock.system(), null);
    }

    public DeviationPatchService(Path repoRoot, Clock clock) {
        this(repoRoot, clock, null);
    }

    public DeviationPatchService(Path repoRoot, Clock clock, Config config) {
        this.paths = new Paths(repoRoot);
        this.clock = clock;
        this.config = config != null ? config : Config.load(repoRoot);
    }

    public record Refusal(String code, String message) {
    }

    /**
     * The verdict on one patch. {@code entry} and {@code diff} are set only when it is accepted; {@code diff} is the plain
     * difference for the developer ({@link PatchDiff}).
     */
    public record Verdict(String deviation, String key, boolean accepted, List<Refusal> refusals, String diff,
                          DeviationsFile.Entry entry) {
        public String refusalText() {
            StringBuilder sb = new StringBuilder();
            for (Refusal r : refusals) {
                sb.append("- ").append(r.code()).append(": ").append(r.message()).append('\n');
            }
            return sb.toString();
        }
    }

    public record Review(String feature, String contract, List<Verdict> verdicts, List<String> warnings) {
        public List<Verdict> accepted() {
            return verdicts.stream().filter(Verdict::accepted).toList();
        }

        public List<Verdict> refused() {
            return verdicts.stream().filter(v -> !v.accepted()).toList();
        }
    }

    public record Merged(List<String> merged, List<Verdict> refused, String effectiveFile, String effectiveSha256) {
    }

    /** Checks every patch in the feature's patch file; writes nothing. No patches when the file is missing. */
    public Review review(String feature) {
        return evaluate(feature, DeviationPatches.read(paths.deviationPatches(feature)), null);
    }

    /**
     * Merges the accepted patches ({@code deviationIds}: only these; null: all that pass) into {@code deviations.yaml}
     * and writes the effective contract again. Patches are checked again here. Returns what was merged and what was refused.
     */
    public Merged accept(String feature, String step, Collection<String> deviationIds) {
        List<DeviationPatches.Patch> all = DeviationPatches.read(paths.deviationPatches(feature));
        List<DeviationPatches.Patch> chosen = new ArrayList<>();
        for (DeviationPatches.Patch p : all) {
            if (deviationIds == null || (p.deviation() != null && deviationIds.contains(p.deviation()))) {
                chosen.add(p);
            }
        }
        Review review = evaluate(feature, chosen, step);
        List<Verdict> accepted = review.accepted();
        if (accepted.isEmpty()) {
            return new Merged(List.of(), review.refused(), null, null);
        }
        PinFile pin = PinFile.read(paths.pinFile());
        DeviationsFile file = DeviationsFile.read(paths.deviationsFile());
        file.contract = pin.name();
        List<String> merged = new ArrayList<>();
        for (Verdict v : accepted) {
            file.deviations.put(v.key(), v.entry());
            merged.add(v.key());
        }
        file.write(paths.deviationsFile());
        DeviationReapply.closeSettled(paths, feature);
        EffectiveContract.Result eff = new EffectiveContract(paths.root(), clock, config).write(feature);
        StateStore store = new StateStore(paths.root(), clock);
        if (store.exists(feature)) {
            store.update(feature, s -> {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("merged", merged);
                detail.put("refused", review.refused().stream().map(Verdict::deviation).toList());
                s.record(clock, "contract.patches", detail);
            });
        }
        return new Merged(merged, review.refused(), eff.file(), eff.sha256());
    }

    /**
     * The {@code D-} items of the feature with {@code Side: design} that have no entry in {@code deviations.yaml}, in any
     * status (section 10.2: a design-side deviation with no patch fails while contract tests are not off). Empty when off.
     */
    public List<String> missingPatches(String feature) {
        List<String> missing = new ArrayList<>();
        if (new EffectiveContract(paths.root(), clock, config).isOff() || !Files.isRegularFile(paths.clarificationsMd(feature))) {
            return missing;
        }
        ClarificationsDoc doc = ClarificationsDoc.parse(TextFiles.read(paths.clarificationsMd(feature)));
        DeviationsFile file = DeviationsFile.read(paths.deviationsFile());
        for (ClarificationsDoc.Item item : doc.items()) {
            if (item.kind() == 'D' && "design".equalsIgnoreCase(item.key("side"))
                    && !file.deviations.containsKey(DeviationsFile.key(feature, item.id()))) {
                missing.add(item.id());
            }
        }
        return missing;
    }

    // ---- the rules ----

    private Review evaluate(String feature, List<DeviationPatches.Patch> patches, String step) {
        EffectiveContract eff = new EffectiveContract(paths.root(), clock, config);
        if (eff.isOff()) {
            throw AisdlcException.refused("contract.tests is off: no patches are kept and there is no effective contract (DD-22)");
        }
        List<String> pinProblems = new ContractPin(paths.root(), clock, config).verify();
        if (!pinProblems.isEmpty()) {
            throw AisdlcException.usage("the pinned contract is not usable: " + String.join("; ", pinProblems));
        }
        PinFile pin = PinFile.read(paths.pinFile());
        JsonNode pinned = Json.readYamlTree(paths.contractDir().resolve(pin.file));
        ClarificationsDoc doc = Files.isRegularFile(paths.clarificationsMd(feature))
                ? ClarificationsDoc.parse(TextFiles.read(paths.clarificationsMd(feature))) : null;
        QuestionsFile questions = loadQuestions(feature);
        DeviationsFile existing = DeviationsFile.read(paths.deviationsFile());
        List<String> warnings = new ArrayList<>();

        // phase 1: the rules that need no contract
        Map<String, DeviationsFile.Entry> pending = new TreeMap<>();
        List<List<Refusal>> refusals = new ArrayList<>();
        String[] keys = new String[patches.size()];
        Set<String> seen = new HashSet<>();
        for (int n = 0; n < patches.size(); n++) {
            DeviationPatches.Patch p = patches.get(n);
            List<Refusal> r = new ArrayList<>();
            DeviationsFile.Entry entry = rules(feature, p, doc, questions, step, pinned, r);
            if (p.deviation() != null && !seen.add(p.deviation())) {
                r.add(new Refusal(DUPLICATE, "the patch file has a second patch for " + p.deviation()));
            }
            refusals.add(r);
            if (p.deviation() != null) {
                keys[n] = DeviationsFile.key(feature, p.deviation());
            }
            if (r.isEmpty()) {
                pending.put(keys[n], entry);
            }
        }

        // phase 2: apply everything in key order, new patches replacing old entries with the same key
        TreeMap<String, DeviationsFile.Entry> all = new TreeMap<>(existing.deviations);
        pending.keySet().forEach(all::remove);
        all.putAll(pending);
        JsonNode tree = pinned.deepCopy();
        Map<String, List<Refusal>> failed = new LinkedHashMap<>();
        Map<String, JsonNode[]> change = new LinkedHashMap<>();   // a new patch's contract just before and just after it
        for (Map.Entry<String, DeviationsFile.Entry> e : all.entrySet()) {
            if (!e.getValue().isActive()) {
                continue;
            }
            boolean isNew = pending.containsKey(e.getKey());
            try {
                JsonNode next = JsonPatch.apply(tree, e.getValue().opsNode(), e.getKey());
                List<String> bad = OpenApiModel.problems(next);
                if (!bad.isEmpty()) {
                    throw new Failure(INVALID_CONTRACT, "after the patch the contract is not valid: " + String.join("; ", bad));
                }
                if (isNew) {
                    change.put(e.getKey(), new JsonNode[] {tree, next});
                }
                tree = next;
            } catch (JsonPatch.PatchException | Failure ex) {
                if (isNew) {
                    String code = ex instanceof Failure f ? f.code : DOES_NOT_APPLY;
                    failed.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(new Refusal(code, ex.getMessage()));
                } else {
                    warnings.add("the active entry " + e.getKey() + " does not apply to the pinned contract: " + ex.getMessage()
                            + " (run aisdlc contract pin to check it again)");
                }
            }
        }

        List<Verdict> verdicts = new ArrayList<>();
        for (int n = 0; n < patches.size(); n++) {
            DeviationPatches.Patch p = patches.get(n);
            String key = keys[n];
            List<Refusal> r = new ArrayList<>(refusals.get(n));
            if (r.isEmpty() && failed.containsKey(key)) {
                r.addAll(failed.get(key));
            }
            if (r.isEmpty()) {
                JsonNode[] c = change.get(key);
                String diff = c != null ? PatchDiff.renderChange(c[0], c[1], p) : PatchDiff.render(pinned, tree, p);
                verdicts.add(new Verdict(p.deviation(), key, true, List.of(), diff, pending.get(key)));
            } else {
                verdicts.add(new Verdict(p.deviation(), key, false, r, null, null));
            }
        }
        return new Review(feature, pin.name(), verdicts, warnings);
    }

    private static final class Failure extends RuntimeException {
        final String code;

        Failure(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    private DeviationsFile.Entry rules(String feature, DeviationPatches.Patch p, ClarificationsDoc doc, QuestionsFile questions,
                                       String step, JsonNode pinned, List<Refusal> out) {
        for (String problem : p.problems()) {
            out.add(new Refusal(STRUCTURE, problem));
        }
        if (p.deviation() == null) {
            return null;
        }
        ClarificationsDoc.Item item = null;
        if (!D_ID.matcher(p.deviation()).matches()) {
            out.add(new Refusal(UNKNOWN_DEVIATION, "'" + p.deviation() + "' is not a deviation ID (D-001 and so on)"));
        } else if (doc == null) {
            out.add(new Refusal(UNKNOWN_DEVIATION, "clarifications.md does not exist, so " + p.deviation() + " is not declared"));
        } else {
            for (ClarificationsDoc.Item i : doc.items()) {
                if (i.kind() == 'D' && i.id().equals(p.deviation())) {
                    item = i;
                }
            }
            if (item == null) {
                out.add(new Refusal(UNKNOWN_DEVIATION, "clarifications.md has no item " + p.deviation()));
            }
        }
        if (item == null) {
            return null;
        }
        if (item.key("owner").isBlank()) {
            out.add(new Refusal(NO_OWNER, p.deviation() + " has no Owner in clarifications.md"));
        }
        String side = item.key("side").toLowerCase(java.util.Locale.ROOT);
        String question = firstMatch(Q_ID, item.key("questions").isBlank() ? item.key("question") : item.key("questions"));
        switch (side) {
            case "design":
                break;
            case "assumption":
                if (question == null) {
                    out.add(new Refusal(ASSUMPTION_NO_QUESTION, p.deviation() + " has Side: assumption but names no Question"));
                }
                break;
            case "contract":
                out.add(new Refusal(SIDE_CONTRACT, p.deviation() + " has Side: contract; the contract's owner changes the "
                        + "contract, so the build follows it and no patch is kept"));
                break;
            default:
                out.add(new Refusal(SIDE_UNKNOWN, p.deviation() + " has Side '" + item.key("side")
                        + "'; it must be design or assumption for a patch"));
        }
        if (p.ops() != null && p.problems().isEmpty()) {
            int i = 0;
            for (JsonNode op : p.ops()) {
                for (String pointer : JsonPatch.pointers(op)) {
                    boolean inside = false;
                    for (String loc : p.locations()) {
                        inside |= JsonPatch.isAtOrUnder(pointer, loc);
                    }
                    if (!inside) {
                        out.add(new Refusal(OUTSIDE_LOCATIONS, "op " + i + " (" + op.get("op").asText() + ") touches " + pointer
                                + ", which is not at or under any of the locations of " + p.deviation()));
                    }
                }
                i++;
            }
            for (String problem : DeviationPatches.tooBroadLocations(pinned, p.locations(), p.ops())) {
                out.add(new Refusal(LOCATION_TOO_BROAD, problem));
            }
        }
        if (!out.isEmpty()) {
            return null;
        }
        DeviationsFile.Entry e = new DeviationsFile.Entry();
        e.feature = feature;
        e.clarification = p.deviation();
        e.title = item.title();
        Matcher f = F_ID.matcher(item.key("findings"));
        while (f.find()) {
            e.findings.add(f.group());
        }
        e.question = question;
        e.owner = item.key("owner");
        e.side = side;
        e.answer = side.equals("assumption") ? "assumption" : answerSource(item, question, questions);
        e.status = DeviationsFile.ACTIVE;
        e.acceptedAt = clock.iso();
        e.acceptedStep = step;
        e.locations = new ArrayList<>(p.locations());
        p.ops().forEach(e.ops::add);
        return e;
    }

    private static String answerSource(ClarificationsDoc.Item item, String question, QuestionsFile questions) {
        if (question != null && questions != null) {
            Question q = questions.find(question);
            if (q != null && q.answer != null && q.answer.source != null && !q.answer.source.isBlank()) {
                return q.answer.source;
            }
        }
        String source = item.key("source");
        return source.isBlank() ? "recorded in clarifications.md" : source;
    }

    /** Read tolerantly: only the answers' sources are used, so a questions file that fails the full checks does not matter here. */
    private QuestionsFile loadQuestions(String feature) {
        Path file = paths.questionsJson(feature);
        try {
            return Files.isRegularFile(file) ? Json.read(file, QuestionsFile.class) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String firstMatch(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group() : null;
    }
}
