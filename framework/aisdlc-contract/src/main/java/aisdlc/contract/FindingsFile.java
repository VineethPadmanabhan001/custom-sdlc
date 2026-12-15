package aisdlc.contract;

import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code findings.json}: the findings of {@code check contract}, with IDs that stay the same across runs. */
@JsonPropertyOrder({"schema", "generatedAt", "contract", "findings"})
public class FindingsFile {

    public static final int SCHEMA = 1;

    public int schema = SCHEMA;
    public String generatedAt;
    public ContractInfo contract = new ContractInfo();
    public List<Finding> findings = new ArrayList<>();

    @JsonPropertyOrder({"name", "sha256"})
    public static class ContractInfo {
        public String name;
        public String sha256;
    }

    /** Reads the file, or returns null when there is none. */
    public static FindingsFile read(Path file) {
        return Files.isRegularFile(file) ? Json.read(file, FindingsFile.class) : null;
    }

    public long countByStatus(String status) {
        return findings.stream().filter(f -> status.equals(f.status)).count();
    }

    /**
     * Merges this run's findings into the earlier ones. A finding with the same kind, row key and pointer keeps its ID
     * (and any status other than {@code resolved}); one that came back after being resolved is open again; one that no
     * longer appears becomes {@code resolved}; a new one gets the next ID. A {@code patch-conflict} finding is not one the
     * comparison makes, so it stays as it is ({@link DeviationReapply#settle} closes it).
     *
     * @return the merged list: earlier findings in their order, then the new ones
     */
    static List<Finding> merge(List<Finding> earlier, List<Finding> now) {
        List<Finding> out = new ArrayList<>(earlier);
        Map<String, Finding> byKey = new HashMap<>();
        for (Finding f : earlier) {
            byKey.putIfAbsent(f.key(), f);
        }
        Set<String> seen = new HashSet<>();
        List<String> ids = new ArrayList<>();
        earlier.forEach(f -> ids.add(f.id));
        for (Finding f : now) {
            Finding old = byKey.get(f.key());
            seen.add(f.key());
            if (old != null) {
                old.design = f.design;
                old.contract = f.contract;
                old.message = f.message;
                if (Finding.RESOLVED.equals(old.status)) {
                    old.status = Finding.OPEN;
                }
            } else {
                f.id = Ids.next("F", ids, 3);
                f.status = Finding.OPEN;
                ids.add(f.id);
                byKey.put(f.key(), f);
                out.add(f);
            }
        }
        for (Finding f : earlier) {
            if (!seen.contains(f.key()) && !Finding.PATCH_CONFLICT.equals(f.kind)) {
                f.status = Finding.RESOLVED;
            }
        }
        return out;
    }

    /** The human-readable form, {@code findings.md}. */
    public String toMarkdown(String operation) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Contract findings\n\n");
        sb.append("Contract: ").append(contract.name).append(" (sha256 ").append(contract.sha256, 0, Math.min(12, contract.sha256.length()))
                .append(")\n");
        if (operation != null) {
            sb.append("Compared with: ").append(operation).append("\n");
        }
        sb.append("Generated: ").append(generatedAt).append("\n\n");
        sb.append("Open: ").append(countByStatus(Finding.OPEN)).append(", resolved: ").append(countByStatus(Finding.RESOLVED));
        long other = findings.size() - countByStatus(Finding.OPEN) - countByStatus(Finding.RESOLVED);
        if (other > 0) {
            sb.append(", other: ").append(other);
        }
        sb.append("\n");
        for (Finding f : findings) {
            sb.append("\n## ").append(f.id).append(" ").append(f.kind).append(" (").append(f.status).append(")\n\n");
            sb.append(f.message).append("\n\n");
            if (f.design != null) {
                sb.append("- Design: chunk `").append(f.design.chunk).append("`");
                if (f.design.rowKey != null) {
                    sb.append(", row `").append(f.design.rowKey).append("`");
                }
                sb.append(f.design.text == null ? "" : ": " + f.design.text).append("\n");
            }
            if (f.contract != null) {
                sb.append("- Contract: `").append(f.contract.pointer).append("`");
                sb.append(f.contract.text == null ? "" : ": " + f.contract.text).append("\n");
            }
        }
        return sb.toString();
    }

    public void write(Path json, Path md, String operation) {
        Json.write(json, this);
        TextFiles.write(md, toMarkdown(operation));
    }
}
