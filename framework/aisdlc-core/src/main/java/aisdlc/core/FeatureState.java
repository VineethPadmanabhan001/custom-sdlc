package aisdlc.core;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The machine state of one feature ({@code .aisdlc/local/<feature>.json}, DD-9), written only by the jar through
 * {@link StateStore}. Fields are public and the key order is fixed. Unknown keys in a file are dropped on the next write.
 */
@JsonPropertyOrder({"schema", "feature", "mode", "stage", "revision", "createdAt", "updatedAt", "branches", "skipped",
    "overrides", "ingest", "contract", "grill", "clarify", "run", "openStep", "history"})
public class FeatureState {

    public static final int SCHEMA = 1;
    public static final String MODE_FULL = "full";
    public static final String MODE_UNDERSTAND = "understand";

    public int schema = SCHEMA;
    public String feature;
    public String mode = MODE_FULL;
    public int stage;
    public long revision;
    public String createdAt;
    public String updatedAt;
    public Map<String, String> branches = new LinkedHashMap<>();
    public List<Skip> skipped = new ArrayList<>();
    public List<Override> overrides = new ArrayList<>();
    public Ingest ingest;
    public ContractRef contract;
    public Grill grill = new Grill();
    public Clarify clarify = new Clarify();
    public Run run;
    public OpenStep openStep;
    public List<HistoryEntry> history = new ArrayList<>();

    public FeatureState() {
    }

    /** A new state at stage 0 with revision 0 (the store sets revision 1 on the first write). */
    public static FeatureState create(String feature, String mode, Clock clock) {
        FeatureState s = new FeatureState();
        s.feature = Feature.require(feature);
        s.mode = mode;
        s.createdAt = clock.iso();
        s.updatedAt = s.createdAt;
        return s;
    }

    /** Appends a history entry. */
    public HistoryEntry record(Clock clock, String event, Map<String, Object> detail) {
        HistoryEntry h = new HistoryEntry(clock.iso(), event, detail == null ? new LinkedHashMap<>() : detail);
        history.add(h);
        return h;
    }

    /** A deep copy. */
    public FeatureState copy() {
        return Json.mapper().convertValue(this, FeatureState.class);
    }

    @JsonPropertyOrder({"stage", "reason", "at"})
    public static class Skip {
        public int stage;
        public String reason;
        public String at;

        public Skip() {
        }

        public Skip(int stage, String reason, String at) {
            this.stage = stage;
            this.reason = reason;
            this.at = at;
        }
    }

    @JsonPropertyOrder({"stage", "check", "reason", "at"})
    public static class Override {
        public int stage;
        public String check;
        public String reason;
        public String at;

        public Override() {
        }

        public Override(int stage, String check, String reason, String at) {
            this.stage = stage;
            this.check = check;
            this.reason = reason;
            this.at = at;
        }
    }

    @JsonPropertyOrder({"source", "sha256", "at"})
    public static class Ingest {
        public String source;
        public String sha256;
        public String at;
    }

    @JsonPropertyOrder({"name", "pinnedSha256", "checkedSha256"})
    public static class ContractRef {
        public String name;
        public String pinnedSha256;
        public String checkedSha256;
    }

    @JsonPropertyOrder({"round", "batch", "lastRoundAt", "asked"})
    public static class Grill {
        public int round;
        public boolean batch;
        public String lastRoundAt;
        public List<String> asked = new ArrayList<>();
    }

    @JsonPropertyOrder({"attempts"})
    public static class Clarify {
        public int attempts;
    }

    @JsonPropertyOrder({"id", "startedAt", "leaseUntil", "frontEnd"})
    public static class Run {
        public String id;
        public String startedAt;
        public String leaseUntil;
        public String frontEnd;
    }

    @JsonPropertyOrder({"id", "kind", "tokenSha256", "issuedAt", "leaseUntil", "frontEnd", "answer"})
    public static class OpenStep {
        public String id;
        public String kind;
        public String tokenSha256;
        public String issuedAt;
        public String leaseUntil;
        public String frontEnd;
        public Map<String, Object> answer = new LinkedHashMap<>();
    }

    @JsonPropertyOrder({"at", "event", "detail"})
    public static class HistoryEntry {
        public String at;
        public String event;
        public Map<String, Object> detail = new LinkedHashMap<>();

        public HistoryEntry() {
        }

        public HistoryEntry(String at, String event, Map<String, Object> detail) {
            this.at = at;
            this.event = event;
            this.detail = detail;
        }
    }
}
