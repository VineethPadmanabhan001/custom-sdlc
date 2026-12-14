package aisdlc.contract;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code aisdlc contract effective} (DD-22, section 10.4): the pinned contract with the ops of every {@code active}
 * entry of {@code deviations.yaml} applied in key order, written to {@code docs/aisdlc/contract/<name>.effective.yaml}
 * after a three-line header. It is written even when no entry is active (then it equals the pinned file), so the tests
 * always read one path. With {@code contract.tests} off nothing is written.
 */
public final class EffectiveContract {

    private final Paths paths;
    private final Clock clock;
    private final Config config;

    public EffectiveContract(Path repoRoot) {
        this(repoRoot, Clock.system(), null);
    }

    public EffectiveContract(Path repoRoot, Clock clock) {
        this(repoRoot, clock, null);
    }

    /** {@code config} may be null: it is then loaded from the repo when needed. */
    public EffectiveContract(Path repoRoot, Clock clock, Config config) {
        this.paths = new Paths(repoRoot);
        this.clock = clock;
        this.config = config != null ? config : Config.load(repoRoot);
    }

    /** The tree and the keys of the entries that were applied. */
    public record Applied(JsonNode tree, List<String> keys) {
    }

    /** What a run did. {@code file} is relative to the repo root; null with {@code written} false (mode off). */
    public record Result(String name, String file, String sha256, String pinnedSha256, String deviationsSha256,
                         List<String> applied, boolean written, String mode) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("mode", mode);
            m.put("written", written);
            m.put("name", name);
            m.put("file", file);
            m.put("sha256", sha256);
            m.put("pinnedSha256", pinnedSha256);
            m.put("deviationsSha256", deviationsSha256);
            m.put("applied", applied);
            return m;
        }
    }

    /** The mode of contract tests: {@code on}, {@code report} or {@code off}. */
    public static String modeOf(Config config) {
        String v = config.getString("contract.tests", "on");
        return v == null || v.isBlank() ? "on" : v.strip().toLowerCase(java.util.Locale.ROOT);
    }

    public String mode() {
        return modeOf(config);
    }

    public boolean isOff() {
        return mode().equals("off");
    }

    /**
     * Applies the {@code active} entries to a copy of {@code pinned}, in key order. A failing entry stops the run with
     * an error that names it and the op.
     */
    public static Applied apply(JsonNode pinned, DeviationsFile file) {
        JsonNode tree = pinned.deepCopy();
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, DeviationsFile.Entry> e : file.active()) {
            try {
                tree = JsonPatch.apply(tree, e.getValue().opsNode(), e.getKey());
            } catch (AisdlcException ex) {
                throw AisdlcException.checkFailed(ex.getMessage() + ". The deviation no longer applies to the pinned "
                        + "contract; run aisdlc contract pin to check the deviations again");
            }
            keys.add(e.getKey());
        }
        return new Applied(tree, keys);
    }

    /**
     * Writes the effective file. {@code feature} (may be null) is the feature whose state records
     * {@code contract.effectiveSha256}.
     */
    public Result write(String feature) {
        String mode = mode();
        if (mode.equals("off")) {
            return new Result(null, null, null, null, null, List.of(), false, mode);
        }
        Generated g = generate();
        TextFiles.writeAtomic(g.file(), g.text());
        String sha = Ids.sha256(g.file());
        if (feature != null) {
            record(feature, g.pin(), sha, g.applied());
        }
        return new Result(g.pin().name(), paths.rel(g.file()), sha, g.pin().sha256, g.deviationsSha(), g.applied(), true, mode);
    }

    /** The text the effective file must hold now, and what went into it. */
    private record Generated(PinFile pin, Path file, String text, List<String> applied, String deviationsSha) {
    }

    private Generated generate() {
        List<String> problems = new ContractPin(paths.root(), clock, config).verify();
        if (!problems.isEmpty()) {
            throw AisdlcException.usage("the pinned contract is not usable: " + String.join("; ", problems));
        }
        PinFile pin = PinFile.read(paths.pinFile());
        DeviationsFile devs = DeviationsFile.read(paths.deviationsFile());
        if (!devs.active().isEmpty() && devs.contract != null && !devs.contract.equals(pin.name())) {
            throw AisdlcException.checkFailed("deviations.yaml belongs to contract " + devs.contract + ", but "
                    + pin.name() + " is pinned; pin the contract again with its old name, or check the deviations");
        }
        JsonNode pinned = Json.readYamlTree(paths.contractDir().resolve(pin.file));
        Applied applied = apply(pinned, devs);
        List<String> bad = OpenApiModel.problems(applied.tree());
        if (!bad.isEmpty()) {
            throw AisdlcException.checkFailed("the effective contract is not valid: " + String.join("; ", bad));
        }
        // the hash of the text with LF line endings, so a checkout with CRLF names the same file
        String deviationsSha = Files.isRegularFile(paths.deviationsFile())
                ? Ids.sha256(TextFiles.normalizeNewlines(TextFiles.read(paths.deviationsFile()))) : "none";
        String header = "# Generated by aisdlc contract effective. Do not edit.\n"
                + "# pinned: " + pin.file + " sha256 " + pin.sha256 + "; deviations.yaml sha256 " + deviationsSha + "\n"
                + "# applied: " + (applied.keys().isEmpty() ? "none" : String.join(", ", applied.keys())) + "\n";
        return new Generated(pin, paths.effectiveContract(pin.name()), header + Json.toYaml(applied.tree()), applied.keys(),
                deviationsSha);
    }

    /**
     * Review finding A19: problems with the effective file on disk. It must hold exactly what {@link #write} would write
     * now (line endings aside), so a hand edit, or a {@code deviations.yaml} that no longer matches the hash the file
     * names, is found. Empty when it matches, when contract tests are off, or when there is no effective file yet.
     */
    public List<String> verify() {
        if (isOff()) {
            return List.of();
        }
        PinFile pin;
        try {
            pin = PinFile.read(paths.pinFile());
        } catch (AisdlcException e) {
            return List.of("pin.json cannot be read, so the effective contract cannot be checked: " + e.getMessage());
        }
        if (pin == null || pin.file == null) {
            return Files.isDirectory(paths.contractDir()) && hasEffectiveFile()
                    ? List.of("an effective contract exists but no contract is pinned (pin.json is missing)") : List.of();
        }
        Path file = paths.effectiveContract(pin.name());
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        Generated g;
        try {
            g = generate();
        } catch (AisdlcException e) {
            return List.of("the effective contract cannot be generated again: " + e.getMessage());
        }
        String onDisk = TextFiles.normalizeNewlines(TextFiles.read(file));
        if (onDisk.equals(g.text())) {
            return List.of();
        }
        java.util.regex.Matcher m = HEADER.matcher(onDisk);
        if (m.find() && !m.group(2).equals(g.deviationsSha())) {
            return List.of("deviations.yaml changed since the effective contract was generated: the effective contract names "
                    + "sha256 " + m.group(2) + ", deviations.yaml now has " + g.deviationsSha() + ". Only the jar writes "
                    + "deviations.yaml: check what changed it, then run aisdlc contract effective");
        }
        if (m.find(0) && !m.group(1).equals(pin.sha256)) {
            return List.of("the contract was pinned again after the effective contract was generated; run aisdlc contract effective");
        }
        return List.of(paths.rel(file) + " was edited by hand: it is not what aisdlc contract effective generates from the "
                + "pinned contract and deviations.yaml. Run aisdlc contract effective to write it again");
    }

    /** The second header line: the pinned file's hash and the hash of deviations.yaml. */
    private static final java.util.regex.Pattern HEADER =
            java.util.regex.Pattern.compile("(?m)^# pinned: \\S+ sha256 (\\S+); deviations\\.yaml sha256 (\\S+)$");

    private boolean hasEffectiveFile() {
        try (var files = Files.list(paths.contractDir())) {
            return files.anyMatch(f -> f.getFileName().toString().endsWith(".effective.yaml"));
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private void record(String feature, PinFile pin, String sha, List<String> applied) {
        StateStore store = new StateStore(paths.root(), clock);
        if (!store.exists(feature)) {
            return;
        }
        store.update(feature, s -> {
            FeatureState.ContractRef c = s.contract == null ? new FeatureState.ContractRef() : s.contract;
            c.effectiveSha256 = sha;
            s.contract = c;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("name", pin.name());
            detail.put("sha256", sha);
            detail.put("applied", applied);
            s.record(clock, "contract.effective", detail);
        });
    }

    /** The hash of the effective file as it is on disk now; null when there is none. */
    public String currentSha256() {
        PinFile pin;
        try {
            pin = PinFile.read(paths.pinFile());
        } catch (AisdlcException e) {
            return null;
        }
        if (pin == null) {
            return null;
        }
        Path file = paths.effectiveContract(pin.name());
        return Files.isRegularFile(file) ? Ids.sha256(file) : null;
    }
}
