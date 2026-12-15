package aisdlc.contract;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.ingest.DesignModel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * {@code aisdlc check contract}: compares the design's final API mapping with the pinned contract's response for the
 * main GET operation and writes {@code findings.json} and {@code findings.md}. Findings keep their IDs across runs.
 */
public final class ContractCheck {

    private final Paths paths;
    private final Clock clock;

    public ContractCheck(Path repoRoot) {
        this(repoRoot, Clock.system());
    }

    public ContractCheck(Path repoRoot, Clock clock) {
        this.paths = new Paths(repoRoot);
        this.clock = clock;
    }

    /** What a run did. {@code notes} say how the operation was chosen when the choice was not certain. */
    public record Result(String feature, String contractName, String contractSha256, String operation, String response,
                         List<Finding> findings, int fieldsInDesign, int fieldsInContract, List<String> notes,
                         boolean stateRecorded) {

        public long open() {
            return findings.stream().filter(f -> Finding.OPEN.equals(f.status)).count();
        }

        public long resolved() {
            return findings.stream().filter(f -> Finding.RESOLVED.equals(f.status)).count();
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("feature", feature);
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", contractName);
            c.put("sha256", contractSha256);
            m.put("contract", c);
            m.put("operation", operation);
            m.put("response", response);
            Map<String, Object> counts = new LinkedHashMap<>();
            counts.put("findings", findings.size());
            counts.put("open", open());
            counts.put("resolved", resolved());
            counts.put("fieldsInDesign", fieldsInDesign);
            counts.put("fieldsInContract", fieldsInContract);
            m.put("counts", counts);
            m.put("findings", findings);
            m.put("notes", notes);
            m.put("stateRecorded", stateRecorded);
            return m;
        }
    }

    public Result run(String feature) {
        Feature.require(feature);
        List<String> problems = new ContractPin(paths.root(), clock).verify();
        if (!problems.isEmpty()) {
            throw AisdlcException.usage("the pinned contract is not usable: " + String.join("; ", problems));
        }
        PinFile pin = PinFile.read(paths.pinFile());
        OpenApiModel model = OpenApiModel.load(paths.contractDir().resolve(pin.file));
        DesignModel design = DesignModel.load(paths.featureDir(feature));
        Optional<DesignFields.Table> table = DesignFields.read(design);
        if (table.isEmpty()) {
            throw AisdlcException.checkFailed("the design has no final API mapping: no table whose header starts with "
                    + "'API field' (ingest the design first, or check the table's header)");
        }
        List<String> notes = new ArrayList<>();
        OpenApiModel.Operation op = mainGet(model, table.get().endpoint(), notes);
        OpenApiModel.Response response = op.successResponse().orElseThrow();

        List<Finding> now = ContractComparer.compare(table.get(), op, response);
        FindingsFile file = FindingsFile.read(paths.findingsJson(feature));
        List<Finding> earlier = file == null ? new ArrayList<>() : file.findings;
        FindingsFile out = new FindingsFile();
        out.generatedAt = clock.iso();
        out.contract.name = pin.name();
        out.contract.sha256 = pin.sha256;
        out.findings = FindingsFile.merge(earlier, now);
        DeviationReapply.settle(paths, feature, out.findings);
        out.write(paths.findingsJson(feature), paths.findingsMd(feature), op.label() + ", response " + response.status());

        boolean recorded = record(feature, pin, out);
        int contractFields = OpenApiModel.leaves(response.schema()).size();
        return new Result(feature, pin.name(), pin.sha256, op.label(), response.status(), out.findings,
                table.get().fields().size(), contractFields, notes, recorded);
    }

    /** The GET operation with a success schema that the design describes; the only one, or the first, when it names none. */
    private static OpenApiModel.Operation mainGet(OpenApiModel model, String designPath, List<String> notes) {
        List<OpenApiModel.Operation> gets = model.operations().stream()
                .filter(o -> o.method().equals("get") && o.successResponse().isPresent()).toList();
        if (gets.isEmpty()) {
            throw AisdlcException.checkFailed("the contract has no GET operation with a success response schema");
        }
        if (designPath != null) {
            String wanted = normalize(designPath);
            for (OpenApiModel.Operation o : gets) {
                if (normalize(o.path()).equals(wanted)) {
                    return o;
                }
            }
            notes.add("the design's endpoint GET " + designPath + " is not in the contract; compared with " + gets.get(0).label());
        } else if (gets.size() > 1) {
            notes.add("the design names no endpoint; compared with the first of " + gets.size() + " GET operations: "
                    + gets.stream().map(OpenApiModel.Operation::label).collect(Collectors.joining(", ")));
        }
        return gets.get(0);
    }

    private static String normalize(String path) {
        return path.replaceAll("\\{[^/}]*}", "{}");
    }

    private boolean record(String feature, PinFile pin, FindingsFile out) {
        StateStore store = new StateStore(paths.root(), clock);
        if (!store.exists(feature)) {
            return false;
        }
        store.update(feature, s -> {
            FeatureState.ContractRef c = s.contract == null ? new FeatureState.ContractRef() : s.contract;
            c.name = pin.name();
            c.pinnedSha256 = pin.sha256;
            c.checkedSha256 = pin.sha256;
            s.contract = c;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("name", pin.name());
            detail.put("findings", out.findings.size());
            detail.put("open", out.countByStatus(Finding.OPEN));
            s.record(clock, "check.contract", detail);
        });
        return true;
    }

    /** Reads {@code findings.json} of the feature, or null when the check has not run. */
    public static FindingsFile readFindings(Path repoRoot, String feature) {
        return FindingsFile.read(new Paths(repoRoot).findingsJson(feature));
    }

    /** True when {@code findings.json} exists and was made from the contract that is pinned now. */
    public static boolean isUpToDate(Path repoRoot, String feature) {
        Paths p = new Paths(repoRoot);
        FindingsFile f = FindingsFile.read(p.findingsJson(feature));
        PinFile pin = PinFile.read(p.pinFile());
        return f != null && pin != null && pin.sha256 != null && pin.sha256.equals(f.contract.sha256);
    }
}
