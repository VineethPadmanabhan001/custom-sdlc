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
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * {@code aisdlc contract pin}: copies a local contract file (the ADO adapter is a stub) into
 * {@code docs/aisdlc/contract/<name>.yaml} and writes {@code pin.json}.
 */
public final class ContractPin {

    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");

    private final Paths paths;
    private final Clock clock;
    private Config config;

    public ContractPin(Path repoRoot) {
        this(repoRoot, Clock.system());
    }

    public ContractPin(Path repoRoot, Clock clock) {
        this(repoRoot, clock, null);
    }

    /** {@code config} (may be null: loaded from the repo when needed) decides the contract-test mode (DD-22). */
    public ContractPin(Path repoRoot, Clock clock, Config config) {
        this.paths = new Paths(repoRoot);
        this.clock = clock;
        this.config = config;
    }

    private Config config() {
        if (config == null) {
            config = Config.load(paths.root());
        }
        return config;
    }

    /**
     * What a pin did. {@code effectiveFile} is the effective contract written again (null when contract tests are off);
     * {@code deviations} says what happened to each active deviation entry (null when there were none).
     */
    public record Result(String name, String file, String sha256, String sourcePath, String version, int operations,
                         boolean stateRecorded, String effectiveFile, DeviationReapply.Outcome deviations) {

        public Result(String name, String file, String sha256, String sourcePath, String version, int operations,
                      boolean stateRecorded) {
            this(name, file, sha256, sourcePath, version, operations, stateRecorded, null, null);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("file", file);
            m.put("sha256", sha256);
            m.put("source", sourcePath);
            m.put("openapi", version);
            m.put("operations", operations);
            m.put("stateRecorded", stateRecorded);
            m.put("effective", effectiveFile);
            if (deviations != null) {
                m.put("deviations", deviations.toMap());
            }
            return m;
        }
    }

    /**
     * Pins the file. {@code name} may be null (the file's base name is used); {@code feature} may be null, then the pin
     * is not recorded in any state. Exit 2 when the file is missing or is not OpenAPI 3.0/3.1 or Swagger 2.0.
     */
    public Result pin(Path source, String name, String feature) {
        if (!Files.isRegularFile(source)) {
            throw AisdlcException.usage("contract file not found: " + source);
        }
        String pinName = name != null && !name.isBlank() ? validName(name) : nameFromFile(source);
        String text = TextFiles.read(source);
        boolean isJson = source.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json") || text.stripLeading().startsWith("{");
        JsonNode tree;
        try {
            tree = isJson ? Json.parse(text) : Json.parseYaml(text);
        } catch (AisdlcException e) {
            throw AisdlcException.usage(source.getFileName() + " cannot be read: " + e.getMessage());
        }
        List<String> problems = OpenApiModel.problems(tree);
        if (!problems.isEmpty()) {
            throw AisdlcException.usage(source.getFileName() + " is not an OpenAPI 3.0/3.1 or Swagger 2.0 file: "
                    + String.join("; ", problems));
        }
        OpenApiModel model = OpenApiModel.parse(tree);

        boolean testsOff = new EffectiveContract(paths.root(), clock, config()).isOff();
        DeviationsFile devs = testsOff ? new DeviationsFile() : DeviationsFile.read(paths.deviationsFile());
        JsonNode oldPinned = devs.contract != null && Files.isRegularFile(paths.contractFile(devs.contract))
                ? Json.readYamlTree(paths.contractFile(devs.contract)) : null;

        Path target = paths.contractFile(pinName);
        TextFiles.write(target, isJson ? Json.toYaml(tree) : text);
        String sha = Ids.sha256(target);
        PinFile pin = new PinFile();
        pin.source.kind = "local";
        pin.source.path = source.toAbsolutePath().normalize().toString().replace('\\', '/');
        pin.file = pinName + ".yaml";
        pin.sha256 = sha;
        pin.pinnedAt = clock.iso();
        Json.write(paths.pinFile(), pin);

        DeviationReapply.Outcome outcome = null;
        if (!devs.active().isEmpty()) {
            outcome = DeviationReapply.classify(oldPinned, tree, devs);
            devs.contract = pinName;
            devs.write(paths.deviationsFile());
            for (Map.Entry<String, String> c : outcome.conflicts().entrySet()) {
                DeviationReapply.addFinding(paths, clock, c.getKey(), devs.deviations.get(c.getKey()), c.getValue(), pin);
            }
        } else if (!testsOff && Files.isRegularFile(paths.deviationsFile()) && !pinName.equals(devs.contract)) {
            devs.contract = pinName;
            devs.write(paths.deviationsFile());
        }
        EffectiveContract.Result effective = new EffectiveContract(paths.root(), clock, config()).write(feature);
        boolean recorded = feature != null && record(feature, pinName, sha);
        return new Result(pinName, paths.rel(target), sha, pin.source.path, model.version(), model.operations().size(), recorded,
                effective.file(), outcome);
    }

    private boolean record(String feature, String name, String sha) {
        StateStore store = new StateStore(paths.root(), clock);
        if (!store.exists(feature)) {
            return false;
        }
        store.update(feature, s -> {
            FeatureState.ContractRef c = s.contract == null ? new FeatureState.ContractRef() : s.contract;
            if (!name.equals(c.name)) {
                c.checkedSha256 = null;
            }
            c.name = name;
            c.pinnedSha256 = sha;
            s.contract = c;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("name", name);
            detail.put("sha256", sha);
            s.record(clock, "contract.pin", detail);
        });
        return true;
    }

    /**
     * Problems with the pinned contract, for the stage's exit check: no pin, the pinned file missing or changed since
     * the pin, or not OpenAPI. Empty when the pin is sound.
     */
    public List<String> verify() {
        List<String> problems = new ArrayList<>();
        PinFile pin;
        try {
            pin = PinFile.read(paths.pinFile());
        } catch (AisdlcException e) {
            problems.add("pin.json cannot be read: " + e.getMessage());
            return problems;
        }
        if (pin == null) {
            problems.add("no pinned contract; run: aisdlc contract pin <path-to-yaml-or-json>");
            return problems;
        }
        Path file = paths.contractDir().resolve(pin.file == null ? "" : pin.file);
        if (pin.file == null || !Files.isRegularFile(file)) {
            problems.add("the pinned file " + pin.file + " is missing in " + paths.rel(paths.contractDir()));
            return problems;
        }
        // the pin hashes the file as written, with LF line endings; a checkout with CRLF is the same file
        if (!Ids.sha256(file).equals(pin.sha256)
                && !Ids.sha256(TextFiles.normalizeNewlines(TextFiles.read(file))).equals(pin.sha256)) {
            problems.add(pin.file + " changed after it was pinned; pin it again");
        }
        try {
            problems.addAll(OpenApiModel.problems(Json.readYamlTree(file)));
        } catch (AisdlcException e) {
            problems.add(pin.file + " cannot be read: " + e.getMessage());
        }
        return problems;
    }

    static String validName(String name) {
        if (!NAME.matcher(name).matches()) {
            throw AisdlcException.usage("contract name '" + name + "' is not valid: use letters, digits, '.', '_' and '-', "
                    + "starting with a letter or digit, at most 64 characters");
        }
        return name;
    }

    static String nameFromFile(Path source) {
        String base = source.getFileName().toString();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        String clean = base.replaceAll("[^A-Za-z0-9._-]+", "-").replaceAll("^[^A-Za-z0-9]+", "");
        if (clean.length() > 64) {
            clean = clean.substring(0, 64);
        }
        if (clean.isEmpty()) {
            throw AisdlcException.usage("cannot make a contract name from " + source.getFileName() + "; give one with --name");
        }
        return clean;
    }
}
