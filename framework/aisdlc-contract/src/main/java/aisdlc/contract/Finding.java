package aisdlc.contract;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One difference between the design's final API mapping and the pinned contract (a row of {@code findings.json}).
 * Keys the jar does not know, such as ones another module adds, are kept when the file is written again.
 */
@JsonPropertyOrder({"id", "kind", "design", "contract", "message", "status"})
public class Finding {

    public static final String OPEN = "open";
    public static final String RESOLVED = "resolved";
    /** Set by the step engine when the design chunk the finding points to changed or was removed in a re-ingest; the contract check does not touch it. */
    public static final String STALE = "stale";

    public static final String MISSING_IN_CONTRACT = "missing-in-contract";
    public static final String MISSING_IN_DESIGN = "missing-in-design";
    public static final String TYPE = "type";
    public static final String FORMAT = "format";
    public static final String REQUIRED = "required";
    public static final String ENUM = "enum";
    /** The path or the name of a path parameter differs (an addition to the kinds in the spec). */
    public static final String PATH = "path";
    /** A deviation's patch no longer applies to a newer pinned contract (DD-22, section 10.4). Written by {@code contract pin}. */
    public static final String PATCH_CONFLICT = "patch-conflict";

    public String id;
    public String kind;
    public DesignRef design;
    public ContractRef contract;
    public String message;
    public String status = OPEN;

    private final Map<String, Object> extra = new LinkedHashMap<>();

    @JsonPropertyOrder({"chunk", "rowKey", "text"})
    public static class DesignRef {
        public String chunk;
        public String rowKey;
        public String text;

        public DesignRef() {
        }

        public DesignRef(String chunk, String rowKey, String text) {
            this.chunk = chunk;
            this.rowKey = rowKey;
            this.text = text;
        }
    }

    @JsonPropertyOrder({"pointer", "text"})
    public static class ContractRef {
        public String pointer;
        public String text;

        public ContractRef() {
        }

        public ContractRef(String pointer, String text) {
            this.pointer = pointer;
            this.text = text;
        }
    }

    @JsonAnyGetter
    public Map<String, Object> extra() {
        return extra;
    }

    @JsonAnySetter
    public void setExtra(String key, Object value) {
        extra.put(key, value);
    }

    /**
     * What makes a finding the same finding on a later run: its kind, its design row key and its contract pointer. A field
     * that the design misses has no row, and two fields of one shared schema have the same pointer (a billing and a shipping
     * address), so there the field's own path tells them apart.
     */
    public String key() {
        String row = design == null ? null : design.rowKey == null && MISSING_IN_DESIGN.equals(kind) ? design.text : design.rowKey;
        return kind + "\u0000" + Objects.toString(row, "")
                + "\u0000" + (contract == null ? "" : Objects.toString(contract.pointer, ""));
    }
}
