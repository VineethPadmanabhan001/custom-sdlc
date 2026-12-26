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
@JsonPropertyOrder({"schema", "feature", "mode", "stage", "revision", "createdAt", "updatedAt", "phase", "quick",
    "branches", "skipped", "overrides", "ingest", "inputs", "knowledge", "retro", "contract", "grill", "clarify", "phases", "work",
    "prechecks",
    "acceptedSkips", "documents", "plan", "lateAnswers", "prs", "fix", "conflict", "mechanical", "completedAt", "rebuiltAt",
    "link", "needs", "run", "openStep", "history"})
public class FeatureState {

    /**
     * Schema 3 is slice 2's (O-114): stage 12 is the retro, and a feature is complete at stage 13. A schema-2 file at stage
     * 12 (complete under the old numbers) reads as stage 13; a schema-1 file reads with empty new fields (see
     * {@link StateStore} and {@link #migrate}). Every other field is kept as the file holds it.
     */
    public static final int SCHEMA = 3;

    /** The stage that meant "complete" in schemas 1 and 2: since schema 3 it is the retro (O-114). */
    static final int OLD_COMPLETE = 12;
    public static final String MODE_FULL = "full";
    public static final String MODE_UNDERSTAND = "understand";
    public static final String MODE_QUICK = "quick";

    /** The state keeps the last this many entries of {@link #prechecks}; the full results are files. */
    public static final int MAX_PRECHECKS = 200;

    public int schema = SCHEMA;
    public String feature;
    public String mode = MODE_FULL;
    public int stage;
    public long revision;
    public String createdAt;
    public String updatedAt;
    /** The current phase number (1-based); 0 before the first phase starts. */
    public int phase;
    /** Quick mode only: the description and whether the API changes. */
    public Quick quick;
    public Map<String, String> branches = new LinkedHashMap<>();
    public List<Skip> skipped = new ArrayList<>();
    public List<Override> overrides = new ArrayList<>();
    public Ingest ingest;
    /**
     * Slice 2 (DD-26): when the developer ended stage 1, and the SHA-256 of each file the jar wrote for the inputs and notes
     * (T-35). Null until the feature has an extra source, a note or {@code input done}, so a feature with no new input
     * writes the same state as before.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public Inputs inputs;
    /**
     * Slice 2 (DD-28): the knowledge the jar matched and used: the feature's matches, the waivers, the gaps, and each
     * task's skills. Null until the first match or waiver, so a feature with no knowledge writes the same state as before.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public Knowledge knowledge;
    /**
     * Slice 2, step 5 (DD-32): the retro's record: the signal keys a retro run was given, the runs, and the report files.
     * Null until the first retro run, so a feature without one writes the same state as before.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public Retro retro;
    public ContractRef contract;
    public Grill grill = new Grill();
    public Clarify clarify = new Clarify();
    public List<Phase> phases = new ArrayList<>();
    /** Work items by work ID ({@code P1-T2}, {@code P1-review}, {@code P1-fix-1}, ...), in creation order. */
    public Map<String, Work> work = new LinkedHashMap<>();
    /** An index of precheck results (last {@value #MAX_PRECHECKS}); the full result is a file under .aisdlc/local/prechecks. */
    public List<PrecheckEntry> prechecks = new ArrayList<>();
    public List<AcceptedSkip> acceptedSkips = new ArrayList<>();
    public Documents documents = new Documents();
    public PlanState plan = new PlanState();
    public LateAnswers lateAnswers = new LateAnswers();
    public List<Pr> prs = new ArrayList<>();
    public Fix fix;
    /** A rebase of {@code restack} or {@code sync} paused at a conflict (DD-33); null when none is. Absent from the file when null. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public Conflict conflict;
    public Mechanical mechanical;
    public String completedAt;
    public String rebuiltAt;
    public Run run;
    public OpenStep openStep;
    public List<HistoryEntry> history = new ArrayList<>();

    // ---- slice 2, step 6: linked features (DD-30). Optional: absent from the file when null or empty ----

    /** The home feature this feature is linked to ({@code start --linked-to}); null for a feature that is not linked. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public Link link;
    /** The developer's confirmations of tasks' {@code Needs} ({@code needs done}, human-only); empty for most features. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    public List<NeedConfirmation> needs = new ArrayList<>();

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

    /**
     * Brings a state read from a file to the current schema: every new list, map or object that the file lacks (or holds as
     * null) gets its empty value. A file of schema 1 or 2 at stage 12 in mode full or quick was complete, so it reads as
     * stage 13 (schema 3, O-114); mode understand completes after stage 5 and keeps its stage. Never changes anything else
     * the file holds. A state with a schema above {@link #SCHEMA} is left alone.
     */
    public FeatureState migrate() {
        if (schema < 3 && !MODE_UNDERSTAND.equals(mode)) {
            if (stage == OLD_COMPLETE) {
                stage = OLD_COMPLETE + 1;
            }
            if (fix != null && fix.returnTo != null && fix.returnTo.stage == OLD_COMPLETE) {
                fix.returnTo.stage = OLD_COMPLETE + 1; // a fix opened on a complete feature (O-20)
            }
        }
        if (schema < SCHEMA) {
            schema = SCHEMA;
        }
        if (phases == null) {
            phases = new ArrayList<>();
        }
        if (work == null) {
            work = new LinkedHashMap<>();
        }
        if (prechecks == null) {
            prechecks = new ArrayList<>();
        }
        if (acceptedSkips == null) {
            acceptedSkips = new ArrayList<>();
        }
        if (documents == null) {
            documents = new Documents();
        }
        documents.normalize();
        if (plan == null) {
            plan = new PlanState();
        }
        plan.normalize();
        if (lateAnswers == null) {
            lateAnswers = new LateAnswers();
        }
        lateAnswers.normalize();
        if (prs == null) {
            prs = new ArrayList<>();
        }
        for (Pr p : prs) {
            if (p.retargets == null) {
                p.retargets = new ArrayList<>();
            }
        }
        for (Phase p : phases) {
            if (p.review == null) {
                p.review = new PhaseReview();
            }
        }
        for (Work w : work.values()) {
            if (w.attempts == null) {
                w.attempts = new ArrayList<>();
            }
            if (w.redRuns == null) {
                w.redRuns = new ArrayList<>();
            }
        }
        if (skipped == null) {
            skipped = new ArrayList<>();
        }
        if (grill != null && grill.tracks == null) {
            grill.tracks = new LinkedHashMap<>();
        }
        if (grill != null && grill.due == null) {
            grill.due = new ArrayList<>();
        }
        if (inputs != null && inputs.hashes == null) {
            inputs.hashes = new LinkedHashMap<>();
        }
        if (knowledge != null) {
            knowledge.normalize();
        }
        if (retro != null) {
            retro.normalize();
        }
        if (overrides == null) {
            overrides = new ArrayList<>();
        }
        return this;
    }

    /** Adds a precheck index entry and keeps only the last {@value #MAX_PRECHECKS}. */
    public void addPrecheck(PrecheckEntry entry) {
        prechecks.add(entry);
        while (prechecks.size() > MAX_PRECHECKS) {
            prechecks.remove(0);
        }
    }

    /** The phase with this ID ({@code P1}), or null. */
    public Phase phaseById(String id) {
        for (Phase p : phases) {
            if (p.id != null && p.id.equals(id)) {
                return p;
            }
        }
        return null;
    }

    /** A deep copy. */
    public FeatureState copy() {
        return Json.mapper().convertValue(this, FeatureState.class);
    }

    @JsonPropertyOrder({"stage", "phase", "reason", "at"})
    public static class Skip {
        public int stage;
        /**
         * The phase ({@code P1}) a skip of stage 8, 9 or 10 applies to (O-46); null for any other stage, and for a skip
         * of a phase stage that applies to every phase. Absent from the file when null. Slice 1b's first build wrote the
         * phase as a {@code P<n>: } prefix of {@link #reason}; readers still honour that form.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public String phase;
        public String reason;
        public String at;

        public Skip() {
        }

        public Skip(int stage, String reason, String at) {
            this.stage = stage;
            this.reason = reason;
            this.at = at;
        }

        public Skip(int stage, String phase, String reason, String at) {
            this(stage, reason, at);
            this.phase = phase;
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

    @JsonPropertyOrder({"name", "pinnedSha256", "checkedSha256", "effectiveSha256", "redUntil"})
    public static class ContractRef {
        public String name;
        public String pinnedSha256;
        public String checkedSha256;
        /** Hash of the effective contract the tests last ran against (schema 2). */
        public String effectiveSha256;
        /** Set when a late contract change leaves tests red until a task is done (N-19). */
        public RedUntil redUntil;
    }

    @JsonPropertyOrder({"task", "since", "reason"})
    public static class RedUntil {
        public String task;
        public String since;
        public String reason;
    }

    // ---- schema 2 ----

    @JsonPropertyOrder({"description", "apiChange"})
    public static class Quick {
        public String description;
        public boolean apiChange;
    }

    @JsonPropertyOrder({"id", "title", "branch", "base", "baseCommit", "createdAt", "review"})
    public static class Phase {
        public String id;
        public String title;
        public String branch;
        public String base;
        /** The sha of the base tip when the phase was created or last restacked. */
        public String baseCommit;
        public String createdAt;
        public PhaseReview review = new PhaseReview();
    }

    @JsonPropertyOrder({"rounds", "lastRoundAt", "lastFixAt"})
    public static class PhaseReview {
        public int rounds;
        public String lastRoundAt;
        public String lastFixAt;
    }

    /** Values of {@link Work#kind}. */
    public static final List<String> WORK_KINDS = List.of("task", "contract-setup", "review-fix", "phase-fix", "violations");
    /** Values of {@link Work#status}. */
    public static final List<String> WORK_STATUSES = List.of("open", "done", "stopped", "by-hand", "partial", "superseded");
    /** Values of {@link Attempt#result}. */
    public static final List<String> ATTEMPT_RESULTS =
            List.of("green", "red", "unchanged", "outside-files", "infrastructure", "abandoned");

    @JsonPropertyOrder({"kind", "phase", "startCommit", "status", "failed", "pendingCheck", "attempts", "redRuns", "commit",
        "finishedBy"})
    public static class Work {
        public String kind;
        public String phase;
        public String startCommit;
        public String status = "open";
        /** Counted failed attempts. */
        public int failed;
        /** The check still to run after a reported agent step; a free-form object owned by the engine (null: none). */
        public Map<String, Object> pendingCheck;
        public List<Attempt> attempts = new ArrayList<>();
        /** Test runs that were red on purpose ({@code --expect-fail}), kept as evidence. */
        public List<String> redRuns = new ArrayList<>();
        public String commit;
        public String finishedBy;
    }

    @JsonPropertyOrder({"n", "step", "agent", "model", "reportedModel", "issuedAt", "reportedAt", "result", "counted",
        "precheck", "ref", "summary"})
    public static class Attempt {
        public int n;
        public String step;
        public String agent;
        /** The configured model ({@code AI-Model-Configured}). */
        public String model;
        /**
         * The model the front end saw the agent run on ({@code AfterReport.reportedModel}, the UI only); null in the CLI.
         * When set, the commit says {@code AI-Model-Reported} with it. Absent from the file when null.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public String reportedModel;
        public String issuedAt;
        public String reportedAt;
        public String result;
        public boolean counted;
        public String precheck;
        public String ref;
        public String summary;
    }

    @JsonPropertyOrder({"id", "at", "treeHash", "result", "counted", "work"})
    public static class PrecheckEntry {
        public String id;
        public String at;
        public String treeHash;
        public String result;
        public boolean counted;
        public String work;
    }

    @JsonPropertyOrder({"test", "reason", "at", "step"})
    public static class AcceptedSkip {
        public String test;
        public String reason;
        public String at;
        public String step;
    }

    @JsonPropertyOrder({"plan", "clarifications", "patches", "pendingAgents"})
    public static class Documents {
        public DocLock plan = new DocLock();
        public DocLock clarifications = new DocLock();
        public DocLock patches = new DocLock();
        /** Agents that wrote documents not yet committed; the next documents commit carries their trailers. */
        public List<String> pendingAgents = new ArrayList<>();

        void normalize() {
            if (plan == null) {
                plan = new DocLock();
            }
            if (clarifications == null) {
                clarifications = new DocLock();
            }
            if (patches == null) {
                patches = new DocLock();
            }
            if (pendingAgents == null) {
                pendingAgents = new ArrayList<>();
            }
        }
    }

    @JsonPropertyOrder({"acceptedBlob", "lockedAt"})
    public static class DocLock {
        /** The git blob id of the version the jar last accepted (null: none yet). */
        public String acceptedBlob;
        /** When the document was locked (null: not locked). */
        public String lockedAt;
    }

    @JsonPropertyOrder({"attempts", "commentsSha256", "reviewedAt", "reviewSentAt", "revisions", "pendingRevise"})
    public static class PlanState {
        public int attempts;
        public String commentsSha256;
        /** When the plan review's reviewer run ended (D-095); null: the plan was not reviewed. */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public String reviewedAt;
        /** When the planner run on the plan review's findings was issued; null: none was. */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public String reviewSentAt;
        public List<Revision> revisions = new ArrayList<>();
        public PendingRevise pendingRevise;

        void normalize() {
            if (revisions == null) {
                revisions = new ArrayList<>();
            }
            for (Revision r : revisions) {
                r.normalize();
            }
        }
    }

    @JsonPropertyOrder({"id", "kind", "reason", "by", "question", "task", "at", "added", "changed", "superseded"})
    public static class Revision {
        public String id;
        /** comments | late-answer | split | hand-edit */
        public String kind;
        public String reason;
        /** developer | jar */
        public String by;
        public String question;
        public String task;
        public String at;
        public List<String> added = new ArrayList<>();
        public List<String> changed = new ArrayList<>();
        public List<String> superseded = new ArrayList<>();

        void normalize() {
            if (added == null) {
                added = new ArrayList<>();
            }
            if (changed == null) {
                changed = new ArrayList<>();
            }
            if (superseded == null) {
                superseded = new ArrayList<>();
            }
        }
    }

    @JsonPropertyOrder({"id", "kind", "reason", "question", "task", "attempts"})
    public static class PendingRevise {
        public String id;
        public String kind;
        public String reason;
        public String question;
        public String task;
        public int attempts;
    }

    @JsonPropertyOrder({"processed", "pending"})
    public static class LateAnswers {
        public List<String> processed = new ArrayList<>();
        public List<String> pending = new ArrayList<>();

        void normalize() {
            if (processed == null) {
                processed = new ArrayList<>();
            }
            if (pending == null) {
                pending = new ArrayList<>();
            }
        }
    }

    @JsonPropertyOrder({"kind", "phase", "branch", "target", "preparedAt", "headCommit", "file", "link", "number",
        "recordedAt", "retargets", "merged", "outcome", "completedIntoPhaseBranch"})
    public static class Pr {
        /** plan | phase */
        public String kind;
        /** The phase ID for a phase PR; null for the plan PR. */
        public String phase;
        public String branch;
        public String target;
        public String preparedAt;
        public String headCommit;
        public String file;
        public String link;
        public Integer number;
        public String recordedAt;
        public List<Retarget> retargets = new ArrayList<>();
        public Merged merged;
        /** as-is | minor | major | abandoned | null */
        public String outcome;
        public boolean completedIntoPhaseBranch;
    }

    @JsonPropertyOrder({"target", "preparedAt", "recordedAt"})
    public static class Retarget {
        public String target;
        public String preparedAt;
        public String recordedAt;
    }

    @JsonPropertyOrder({"at", "commit", "by"})
    public static class Merged {
        public String at;
        public String commit;
        /** message | developer */
        public String by;
    }

    @JsonPropertyOrder({"phase", "n", "commentsSha256", "startedAt", "returnTo"})
    public static class Fix {
        public String phase;
        public int n;
        public String commentsSha256;
        public String startedAt;
        public ReturnTo returnTo;
    }

    /**
     * A rebase paused at a conflict (DD-33, design section 16.1). {@code restack} and {@code sync} write it when a rebase
     * stops; {@code ConflictPath} in the engine carries it through the stops, the precheck and the push; {@code conflict
     * undo} or the push clears it. No schema change: it is absent from the file when null.
     */
    @JsonPropertyOrder({"n", "op", "phase", "branch", "ontoName", "onto", "oldBase", "savedTip", "lease", "retarget",
        "returnTo", "status", "stop", "files", "runs", "idleRuns", "agents", "questions", "precheck", "fixWork",
        "startedAt"})
    public static class Conflict {
        /** Values of {@link #op}. */
        public static final String OP_RESTACK = "restack";
        public static final String OP_ONTO = "onto";
        public static final String OP_SYNC = "sync";
        /** Values of {@link #status}: the rebase is paused at a stop; it is complete and waits for its precheck. */
        public static final String RESOLVING = "resolving";
        public static final String CHECKING = "checking";

        /** The conflict's number in the feature: its saved tip is {@code refs/aisdlc/conflicts/<feature>/<n>}. */
        public int n;
        /** {@link #OP_RESTACK}, {@link #OP_ONTO} or {@link #OP_SYNC}. */
        public String op;
        public String phase;
        public String branch;
        /** The branch the phase follows: the phase below, or the base branch after {@code --onto} and {@code sync}. */
        public String ontoName;
        /** The commit the branch is rebased onto. */
        public String onto;
        /** The phase's recorded base before the rebase. */
        public String oldBase;
        /** The branch's tip before the rebase; {@code conflict undo} puts the branch back on it. */
        public String savedTip;
        /** The remote-tracking commit the push's lease expects; null when the branch was never pushed. */
        public String lease;
        /** True after {@code --onto} and {@code sync}: the phase's base becomes {@link #ontoName}. */
        public boolean retarget;
        /** The branch to switch back to when the restack ends. */
        public String returnTo;
        /** {@link #RESOLVING} or {@link #CHECKING}. */
        public String status;
        /** The commit being replayed at this stop ({@code REBASE_HEAD}). */
        public String stop;
        /** The files in conflict at this stop. */
        public List<String> files = new ArrayList<>();
        /** Resolver runs at this stop. */
        public int runs;
        /** Resolver runs at this stop that left markers and asked nothing. */
        public int idleRuns;
        /**
         * The agents that settled files at this stop, as {@code <agent> (<model>)}. The jar names them in the stop's
         * commit ({@link Trailers#CONFLICT_AGENT}) when it continues the rebase.
         */
        public List<String> agents = new ArrayList<>();
        public List<ConflictQuestion> questions = new ArrayList<>();
        /** The ID of the precheck after the rebase (DD-33); null before it ran. */
        public String precheck;
        /** The merge-fix work ({@code P<n>-merge-<k>}) after a red precheck; null before. */
        public String fixWork;
        public String startedAt;
    }

    /** A question the resolver recorded with {@code aisdlc conflict ask} (DD-33). Kept with the conflict, never in {@code questions.json}. */
    @JsonPropertyOrder({"id", "stop", "file", "question", "why", "recommended", "options", "askedAt", "choice", "answer",
        "answeredAt"})
    public static class ConflictQuestion {
        /** {@code CQ-<n>}, counted within the conflict. */
        public String id;
        /** The stop it was asked at. */
        public String stop;
        public String file;
        public String question;
        public String why;
        public String recommended;
        public List<String> options = new ArrayList<>();
        public String askedAt;
        /** The choice the developer picked: {@code recommended}, {@code option-<n>} or {@code own}. */
        public String choice;
        /** The answer in words: the recommended text, the option's text, or the developer's own text. */
        public String answer;
        public String answeredAt;
    }

    @JsonPropertyOrder({"branch", "stage"})
    public static class ReturnTo {
        public String branch;
        public int stage;
    }

    /** A precheck or test run in progress (the mechanical marker of section 8.3). */
    @JsonPropertyOrder({"kind", "id", "startedAt", "pid"})
    public static class Mechanical {
        /** precheck | test */
        public String kind;
        public String id;
        public String startedAt;
        public long pid;
    }

    @JsonPropertyOrder({"round", "batch", "lastRoundAt", "asked"})
    public static class Grill {
        public int round;
        public boolean batch;
        public String lastRoundAt;
        public List<String> asked = new ArrayList<>();
        /**
         * Slice 2 (DD-27): per track ({@code functional}, {@code technical}), its last run. Empty, and absent from the file,
         * for a feature whose rounds ran before slice 2; such rounds count as functional.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        public Map<String, Track> tracks = new LinkedHashMap<>();
        /** Slice 2: the tracks of the round under way that have not reported yet, in order; empty between rounds. */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        public List<String> due = new ArrayList<>();
    }

    /** The last run of one grilling track (DD-27). */
    @JsonPropertyOrder({"round", "issuedAt", "reportedAt", "sources", "attempts"})
    public static class Track {
        public int round;
        public String issuedAt;
        public String reportedAt;
        /** A SHA-256 over the track's sources as the run saw them; another value means a new or changed source. */
        public String sources;
        /** Quick mode's technical run: the runs on the same sources (a failed check gives one more, O-113). */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
        public int attempts;
    }

    /** Slice 2 (DD-26): stage 1's end, and the hashes of the jar-written input files (T-35). */
    @JsonPropertyOrder({"doneAt", "hashes"})
    public static class Inputs {
        public String doneAt;
        /** Path relative to the feature folder, with forward slashes, to the SHA-256 the jar last wrote. */
        public Map<String, String> hashes = new LinkedHashMap<>();
    }

    // ---- slice 2, step 6: linked features (DD-30) ----

    /** A linked feature's home: the path of the home repo's clone, its repo ID, the home feature, and when it was linked. */
    @JsonPropertyOrder({"homeRepo", "homeRepoId", "homeFeature", "at"})
    public static class Link {
        public String homeRepo;
        public String homeRepoId;
        public String homeFeature;
        public String at;
    }

    /** One {@code Needs} entry of a task ({@code util-x#P1}, {@code util-x#released}) the developer confirmed by hand. */
    @JsonPropertyOrder({"task", "need", "reason", "at"})
    public static class NeedConfirmation {
        public String task;
        public String need;
        public String reason;
        public String at;
    }

    // ---- slice 2, step 3: the knowledge base (DD-28) ----

    /**
     * The knowledge of one feature (DD-28; slice 2 spec 8.3). Written only by the jar.
     *
     * <ul>
     *   <li>{@code applied}: the feature's rule matches (layer 1), each skill of their {@code requires} chain included;</li>
     *   <li>{@code waivers}: the developer's waivers ({@code knowledge waive}, human-only);</li>
     *   <li>{@code gaps}: skills a task's diff matched that its brief did not carry (layer 4);</li>
     *   <li>{@code flags}: the griller's knowledge flags (slice 2, step 5);</li>
     *   <li>{@code tasks}: each task's rule matches, its {@code Uses}, and the skills its brief carries;</li>
     *   <li>{@code reviews}: per phase, the skills the last review brief carried and the commits it drew from;</li>
     *   <li>{@code newSinceClarifications}: skills first matched after the clarifications (T-22);</li>
     *   <li>{@code notices}: lines for the message of the next answer, then cleared.</li>
     * </ul>
     */
    @JsonPropertyOrder({"applied", "waivers", "gaps", "flags", "tasks", "reviews", "newSinceClarifications", "notices"})
    public static class Knowledge {
        public List<Applied> applied = new ArrayList<>();
        public List<Waiver> waivers = new ArrayList<>();
        public List<Gap> gaps = new ArrayList<>();
        public List<Map<String, Object>> flags = new ArrayList<>();
        public Map<String, TaskKnowledge> tasks = new LinkedHashMap<>();
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        public Map<String, ReviewKnowledge> reviews = new LinkedHashMap<>();
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        public List<String> newSinceClarifications = new ArrayList<>();
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        public List<String> notices = new ArrayList<>();

        void normalize() {
            if (applied == null) {
                applied = new ArrayList<>();
            }
            if (waivers == null) {
                waivers = new ArrayList<>();
            }
            if (gaps == null) {
                gaps = new ArrayList<>();
            }
            if (flags == null) {
                flags = new ArrayList<>();
            }
            if (tasks == null) {
                tasks = new LinkedHashMap<>();
            }
            for (TaskKnowledge t : tasks.values()) {
                if (t != null) {
                    t.normalize();
                }
            }
            if (reviews == null) {
                reviews = new LinkedHashMap<>();
            }
            if (newSinceClarifications == null) {
                newSinceClarifications = new ArrayList<>();
            }
            if (notices == null) {
                notices = new ArrayList<>();
            }
        }

        /** The feature's match of a skill, or null. */
        public Applied applied(String id) {
            for (Applied a : applied) {
                if (a.id != null && a.id.equals(id)) {
                    return a;
                }
            }
            return null;
        }
    }

    /** One skill the rules matched for the feature (layer 1). {@code matchedBy}: name, alias, artifact or requires. */
    @JsonPropertyOrder({"id", "source", "sha256", "matchedBy", "where", "at", "drift"})
    public static class Applied {
        public String id;
        public String source;
        /** The SHA-256 of its {@code SKILL.md} when it was first matched. */
        public String sha256;
        public String matchedBy;
        /** Where it matched, in plain words: the input and the name, alias or artifact; or the skill that requires it. */
        public String where;
        public String at;
        /** For an artifact match whose major version differs from the skill's (DD-32, T-16); absent otherwise. */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public Drift drift;
    }

    /** A build uses another major version of an artifact than the one a skill was written for. */
    @JsonPropertyOrder({"artifact", "major", "version"})
    public static class Drift {
        public String artifact;
        public int major;
        public String version;
    }

    /** The developer's waiver (human-only): {@code task} null for the whole feature, {@code rule} null for the whole skill. */
    @JsonPropertyOrder({"id", "reason", "task", "rule", "at"})
    public static class Waiver {
        public String id;
        public String reason;
        public String task;
        public String rule;
        public String at;

        /** True when this waiver covers the skill in the task ({@code task} null: the feature's own use). */
        public boolean coversSkill(String skill, String forTask) {
            return id != null && id.equals(skill) && rule == null && (task == null || task.equals(forTask));
        }
    }

    /** A skill a task's diff matched that its brief did not carry (layer 4). It only warns. */
    @JsonPropertyOrder({"task", "id", "source", "matchedBy", "where", "at"})
    public static class Gap {
        public String task;
        public String id;
        public String source;
        public String matchedBy;
        public String where;
        public String at;
    }

    /** One task's knowledge: its rule matches, the planner's {@code Uses}, and the skills its brief carries. */
    @JsonPropertyOrder({"rules", "uses", "brief", "commits", "at"})
    public static class TaskKnowledge {
        public List<Match> rules = new ArrayList<>();
        public List<String> uses = new ArrayList<>();
        public List<BriefSkill> brief = new ArrayList<>();
        /** Each source the brief drew from, to its commit (null when the source is not a git repo). */
        public Map<String, String> commits = new LinkedHashMap<>();
        public String at;

        void normalize() {
            if (rules == null) {
                rules = new ArrayList<>();
            }
            if (uses == null) {
                uses = new ArrayList<>();
            }
            if (brief == null) {
                brief = new ArrayList<>();
            }
            if (commits == null) {
                commits = new LinkedHashMap<>();
            }
        }
    }

    /** One rule match of a task: {@code matchedBy} tr, operations, files or late (a feature match after the clarifications). */
    @JsonPropertyOrder({"id", "source", "matchedBy", "where"})
    public static class Match {
        public String id;
        public String source;
        public String matchedBy;
        public String where;
    }

    /** A skill a brief carried: {@code origin} rule, planner or requires (a task); used or gap (a review). */
    @JsonPropertyOrder({"id", "source", "sha256", "origin"})
    public static class BriefSkill {
        public String id;
        public String source;
        public String sha256;
        public String origin;
    }

    /** The last review brief of a phase: its skills, those changed since the build (T-12), and the commits it drew from. */
    @JsonPropertyOrder({"round", "skills", "changed", "commits", "at"})
    public static class ReviewKnowledge {
        public int round;
        public List<BriefSkill> skills = new ArrayList<>();
        public List<String> changed = new ArrayList<>();
        public Map<String, String> commits = new LinkedHashMap<>();
        public String at;
    }

    /** {@link #knowledge}, made when missing. */
    public Knowledge knowledgeOrNew() {
        if (knowledge == null) {
            knowledge = new Knowledge();
        }
        knowledge.normalize();
        return knowledge;
    }

    // ---- slice 2, step 5: the retro (DD-32) ----

    /**
     * The retro of one feature (DD-32; slice 2 spec 10). Written only by the jar.
     *
     * <ul>
     *   <li>{@code seen}: the key of each signal a reported retro run was given; a signal whose key is not here is new,
     *       and only a new signal starts a run (T-16);</li>
     *   <li>{@code runs}: each retro agent run, with its step, when it was issued and reported, and its signal counts;</li>
     *   <li>{@code report} and {@code json}: the report files, relative to the repo root, once {@code retro suggest} wrote
     *       them.</li>
     * </ul>
     */
    @JsonPropertyOrder({"seen", "runs", "report", "json"})
    public static class Retro {
        public List<String> seen = new ArrayList<>();
        public List<RetroRun> runs = new ArrayList<>();
        public String report;
        public String json;

        void normalize() {
            if (seen == null) {
                seen = new ArrayList<>();
            }
            if (runs == null) {
                runs = new ArrayList<>();
            }
        }

        /** The run of this step, or null. */
        public RetroRun run(String step) {
            for (RetroRun r : runs) {
                if (r.step != null && r.step.equals(step)) {
                    return r;
                }
            }
            return null;
        }
    }

    /**
     * One retro agent run: its step, when it was issued and reported ({@code reportedAt} null while it runs), how many
     * signals the evidence held and how many of them were new, the keys of the new ones, and how many suggestions
     * {@code retro suggest} recorded during it (null until it ran).
     */
    @JsonPropertyOrder({"step", "issuedAt", "reportedAt", "signals", "newSignals", "keys", "suggestions"})
    public static class RetroRun {
        public String step;
        public String issuedAt;
        public String reportedAt;
        public int signals;
        public int newSignals;
        public List<String> keys = new ArrayList<>();
        public Integer suggestions;
    }

    /** {@link #retro}, made when missing. */
    public Retro retroOrNew() {
        if (retro == null) {
            retro = new Retro();
        }
        retro.normalize();
        return retro;
    }

    /** {@link #inputs}, made when missing. */
    public Inputs inputsOrNew() {
        if (inputs == null) {
            inputs = new Inputs();
        }
        if (inputs.hashes == null) {
            inputs.hashes = new LinkedHashMap<>();
        }
        return inputs;
    }

    @JsonPropertyOrder({"attempts", "commentsSha256"})
    public static class Clarify {
        public int attempts;
        /**
         * The SHA-256 of {@code reviews/clarifications.md} that the last griller run of stage 5 was given (slice 1c, O-78);
         * null when none was. Optional, so the schema stays 2: absent from the file when null, and a 1b jar that writes the
         * file drops it, which costs one comments run at most.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public String commentsSha256;
    }

    @JsonPropertyOrder({"id", "startedAt", "leaseUntil", "frontEnd"})
    public static class Run {
        public String id;
        public String startedAt;
        public String leaseUntil;
        public String frontEnd;
    }

    @JsonPropertyOrder({"id", "kind", "tokenSha256", "issuedAt", "leaseUntil", "frontEnd", "pid", "sdkSessionId", "answer"})
    public static class OpenStep {
        public String id;
        public String kind;
        public String tokenSha256;
        public String issuedAt;
        public String leaseUntil;
        public String frontEnd;
        /**
         * The process of the UI that holds the step (N-5, slice 1c); null on the CLI's steps and when not known. Optional,
         * so the schema stays 2: absent from the file when null.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public Long pid;
        /**
         * The SDK session the UI runs the step's agent in (DD-9, O-63, slice 1c); null otherwise. Optional: absent from the
         * file when null. A 1b jar that writes the file drops it, which loses only the resume shortcut.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        public String sdkSessionId;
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
