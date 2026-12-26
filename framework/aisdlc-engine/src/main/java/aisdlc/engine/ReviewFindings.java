package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The reviewer's findings for one phase (spec section 6.3): {@code reviews/p<n>.json}, owned by the jar, and its
 * rendering {@code reviews/p<n>.md}. Only {@code aisdlc review record} ({@link ReviewRecorder}) and the review stage
 * ({@link ReviewStage}) write them. Finding IDs ({@code RF-001}) are unique in the feature: the next ID is one more than
 * the highest in any phase's file.
 *
 * <p>The plan review (D-095) keeps its findings the same way, under the phase ID {@link #PLAN}: {@code
 * reviews/plan-review.json} and {@code reviews/plan-review.md}, with IDs {@code PF-001}. It has one round, and
 * {@link #planner} says what the planner did with the findings.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({"schema", "phase", "rounds", "planner", "findings"})
public class ReviewFindings {

    /** The phase ID of the plan review's findings (D-095). */
    public static final String PLAN = "plan";

    public static final int SCHEMA = 1;
    public static final String BLOCKING = "blocking";
    public static final String NON_BLOCKING = "non-blocking";
    public static final String OPEN = "open";
    public static final String RESOLVED = "resolved";
    public static final String PROOF_TEST = "test";
    public static final String PROOF_REFERENCE = "reference";

    private static final Pattern RF = Pattern.compile("(?:RF|PF)-(\\d+)");
    private static final Pattern FILE = Pattern.compile("p(\\d+)\\.json");

    public int schema = SCHEMA;
    /** {@code P1}. */
    public String phase;
    public List<Round> rounds = new ArrayList<>();
    /** The plan review only: the planner run that answered the findings; null while none ran. */
    public Planner planner;
    public List<Finding> findings = new ArrayList<>();

    /** The planner run on the plan review's findings. Nobody checks the findings again after it (D-095). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"at", "step", "agent", "planChanged"})
    public static class Planner {
        public String at;
        public String step;
        public String agent;
        public boolean planChanged;
    }

    /** One reviewer round. {@code base} and {@code head} are the commits of the diff the reviewer read. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"n", "at", "step", "agent", "base", "head", "treeChanged"})
    public static class Round {
        public int n;
        public String at;
        public String step;
        public String agent;
        public String base;
        public String head;
        public boolean treeChanged;
    }

    /** What proves a finding (R-26): a red test run, or a file and line against a named ID. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"kind", "testRun", "selector", "file", "line", "against"})
    public static class Proof {
        /** test | reference */
        public String kind;
        public String testRun;
        public String selector;
        public String file;
        public Integer line;
        public String against;

        /** One line for people. */
        @JsonIgnore
        public String describe() {
            if (PROOF_TEST.equals(kind)) {
                return "red test run " + testRun + (selector == null ? "" : " (" + selector + ")");
            }
            return "reference " + file + ":" + line + " against " + against;
        }
    }

    /** One change of a finding's status. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"round", "status", "by", "note", "at"})
    public static class Event {
        public int round;
        public String status;
        /** reviewer | jar */
        public String by;
        public String note;
        public String at;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"id", "round", "severity", "title", "detail", "task", "rule", "proof", "status", "history"})
    public static class Finding {
        public String id;
        public int round;
        /** blocking | non-blocking */
        public String severity;
        public String title;
        public String detail;
        public String task;
        /** The microskill rule the finding cites, {@code <id>:<Mn>} (slice 2, DD-28); absent otherwise. */
        public String rule;
        public Proof proof;
        /** open | resolved */
        public String status = OPEN;
        public List<Event> history = new ArrayList<>();

        @JsonIgnore
        public boolean isOpen() {
            return OPEN.equals(status);
        }

        @JsonIgnore
        public boolean isBlocking() {
            return BLOCKING.equals(severity);
        }
    }

    public ReviewFindings() {
    }

    public ReviewFindings(String phase) {
        this.phase = phase;
    }

    // ---- reading and writing ----

    /** The phase number of an ID such as {@code P2}. */
    public static int phaseNumber(String phaseId) {
        if (phaseId == null || !phaseId.matches("P\\d+")) {
            throw AisdlcException.internal("not a phase ID: " + phaseId);
        }
        return Integer.parseInt(phaseId.substring(1));
    }

    /** True for the plan review's findings. */
    public static boolean isPlan(String phaseId) {
        return PLAN.equals(phaseId);
    }

    /** {@code reviews/p<n>.json}, or {@code reviews/plan-review.json} for {@link #PLAN}. */
    public static Path jsonFile(Paths paths, String feature, String phaseId) {
        return isPlan(phaseId) ? paths.planReviewJson(feature) : paths.reviewFindingsJson(feature, phaseNumber(phaseId));
    }

    /** {@code reviews/p<n>.md}, or {@code reviews/plan-review.md} for {@link #PLAN}. */
    public static Path mdFile(Paths paths, String feature, String phaseId) {
        return isPlan(phaseId) ? paths.planReviewMd(feature) : paths.reviewFindingsMd(feature, phaseNumber(phaseId));
    }

    /** The findings of a phase, or an empty set when the file does not exist yet. A damaged file is a usage error (exit 2). */
    public static ReviewFindings read(Paths paths, String feature, String phaseId) {
        Path file = jsonFile(paths, feature, phaseId);
        if (!Files.isRegularFile(file)) {
            return new ReviewFindings(phaseId);
        }
        ReviewFindings f = Json.read(file, ReviewFindings.class);
        if (f.rounds == null) {
            f.rounds = new ArrayList<>();
        }
        if (f.findings == null) {
            f.findings = new ArrayList<>();
        }
        for (Finding x : f.findings) {
            if (x.history == null) {
                x.history = new ArrayList<>();
            }
            if (x.status == null) {
                x.status = OPEN;
            }
        }
        if (f.phase == null) {
            f.phase = phaseId;
        }
        return f;
    }

    /** Writes {@code reviews/p<n>.json} and renders {@code reviews/p<n>.md} again. */
    public void write(Paths paths, String feature) {
        Json.write(jsonFile(paths, feature, phase), this);
        TextFiles.writeAtomic(mdFile(paths, feature, phase), render(feature));
    }

    /** The next finding ID: one more than the highest {@code RF-} number in any phase's file of the feature, or in this one. */
    public String nextId(Paths paths, String feature) {
        int max = 0;
        for (Finding f : findings) {
            max = Math.max(max, number(f.id));
        }
        if (isPlan(phase)) {
            return String.format("PF-%03d", max + 1); // the plan review's own numbers
        }
        Path dir = paths.reviewsDir(feature);
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                for (Path p : s.toList()) {
                    Matcher m = FILE.matcher(p.getFileName().toString());
                    if (!m.matches() || p.equals(paths.reviewFindingsJson(feature, phaseNumber(phase)))) {
                        continue;
                    }
                    try {
                        ReviewFindings other = Json.read(p, ReviewFindings.class);
                        if (other.findings != null) {
                            for (Finding f : other.findings) {
                                max = Math.max(max, number(f.id));
                            }
                        }
                    } catch (AisdlcException e) {
                        // a damaged file of another phase does not stop this one
                    }
                }
            } catch (IOException e) {
                throw AisdlcException.internal("cannot read " + dir + ": " + e.getMessage(), e);
            }
        }
        return String.format("RF-%03d", max + 1);
    }

    private static int number(String id) {
        if (id == null) {
            return 0;
        }
        Matcher m = RF.matcher(id);
        return m.matches() ? Integer.parseInt(m.group(1)) : 0;
    }

    // ---- queries and changes ----

    public Finding find(String id) {
        for (Finding f : findings) {
            if (f.id.equals(id)) {
                return f;
            }
        }
        return null;
    }

    public List<Finding> openBlocking() {
        return findings.stream().filter(f -> f.isOpen() && f.isBlocking()).toList();
    }

    public Round lastRound() {
        return rounds.isEmpty() ? null : rounds.get(rounds.size() - 1);
    }

    /** Sets a finding's status and appends the change to its history. */
    public void setStatus(Finding f, String status, String by, String note, int round, String at) {
        Event e = new Event();
        e.round = round;
        e.status = status;
        e.by = by;
        e.note = note;
        e.at = at;
        f.history.add(e);
        f.status = status;
    }

    /**
     * Drops what a reviewer round wrote: the findings it created, and the history entries it added to earlier ones (their
     * status goes back to what the entry before said, or {@code open}). Used when the round's step is abandoned (N-20).
     */
    public void discardRound(int round) {
        findings.removeIf(f -> f.round == round);
        for (Finding f : findings) {
            if (f.history.removeIf(e -> e.round == round)) {
                f.status = f.history.isEmpty() ? OPEN : f.history.get(f.history.size() - 1).status;
            }
        }
    }

    // ---- the Markdown rendering ----

    /** The text of {@code reviews/p<n>.md}. */
    public String render(String feature) {
        if (isPlan(phase)) {
            return renderPlan(feature);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("# Review findings: ").append(phase).append(" of ").append(feature).append("\n\n");
        sb.append("Written by aisdlc from `reviews/p").append(phaseNumber(phase)).append(".json`. Do not edit.\n\n");
        long open = findings.stream().filter(Finding::isOpen).count();
        long blocking = openBlocking().size();
        sb.append("Rounds: ").append(rounds.size()).append(". Findings: ").append(findings.size()).append(", open: ").append(open)
                .append(" (blocking: ").append(blocking).append(").\n\n");
        if (!rounds.isEmpty()) {
            sb.append("## Rounds\n\n| Round | At | Agent | Base | Head | Tree changed |\n|---|---|---|---|---|---|\n");
            for (Round r : rounds) {
                sb.append("| ").append(r.n).append(" | ").append(nz(r.at)).append(" | ").append(nz(r.agent)).append(" | ")
                        .append(shortSha(r.base)).append(" | ").append(shortSha(r.head)).append(" | ")
                        .append(r.treeChanged ? "yes" : "no").append(" |\n");
            }
            sb.append('\n');
        }
        sb.append("## Findings\n\n");
        if (findings.isEmpty()) {
            sb.append("None.\n");
        }
        for (Finding f : findings) {
            sb.append("### ").append(f.id).append(": ").append(Briefs.oneLine(f.title)).append("\n\n");
            sb.append("- Severity: ").append(f.severity).append("\n");
            sb.append("- Status: ").append(f.status).append("\n");
            sb.append("- Round: ").append(f.round).append("\n");
            if (f.task != null) {
                sb.append("- Task: ").append(f.task).append("\n");
            }
            if (f.rule != null) {
                sb.append("- Rule: ").append(f.rule).append("\n");
            }
            if (f.proof != null) {
                sb.append("- Proof: ").append(f.proof.describe()).append("\n");
            }
            sb.append("- Detail: ").append(Briefs.oneLine(f.detail)).append("\n");
            for (Event e : f.history) {
                sb.append("- Round ").append(e.round).append(", ").append(e.by).append(": ").append(e.status);
                if (e.note != null && !e.note.isBlank()) {
                    sb.append(": ").append(Briefs.oneLine(e.note));
                }
                sb.append("\n");
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** The text of {@code reviews/plan-review.md} (D-095). */
    private String renderPlan(String feature) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Plan review: ").append(feature).append("\n\n");
        sb.append("Written by aisdlc from `reviews/plan-review.json`. Do not edit.\n\n");
        sb.append("A reviewer agent read the plan once, before its pull request, and looked for what would go wrong if "
                + "the plan were built as written. Its findings never stop the workflow: you decide.\n\n");
        Round r = lastRound();
        if (r != null) {
            sb.append("- Reviewed: ").append(nz(r.at)).append(", by ").append(nz(r.agent)).append(" (step ").append(nz(r.step))
                    .append(").\n");
        }
        long blocking = findings.stream().filter(Finding::isBlocking).count();
        sb.append("- Findings: ").append(findings.size()).append(" (blocking: ").append(blocking).append(").\n");
        if (planner != null) {
            sb.append("- The planner answered them: ").append(nz(planner.at)).append(", by ").append(nz(planner.agent))
                    .append(" (step ").append(nz(planner.step)).append("). plan.md ").append(planner.planChanged
                    ? "changed" : "did not change").append(".\n");
            sb.append("- Nobody checked the findings again after that run. Read the plan against each one before you "
                    + "approve its pull request.\n");
        } else if (!findings.isEmpty()) {
            sb.append("- The planner has not answered them yet.\n");
        }
        sb.append("\n## Findings\n\n");
        if (findings.isEmpty()) {
            sb.append("None.\n");
        }
        for (Finding f : findings) {
            sb.append("### ").append(f.id).append(": ").append(Briefs.oneLine(f.title)).append("\n\n");
            sb.append("- Severity: ").append(f.severity).append("\n");
            if (f.task != null) {
                sb.append("- Task: ").append(f.task).append("\n");
            }
            if (f.proof != null) {
                sb.append("- Proof: ").append(f.proof.describe()).append("\n");
            }
            sb.append("- Detail: ").append(Briefs.oneLine(f.detail)).append("\n\n");
        }
        return sb.toString();
    }

    /** The plan review's findings for the planner's brief: one block each, with the proof. */
    public String forPlanner() {
        List<String> blocks = new ArrayList<>();
        for (Finding f : findings) {
            blocks.add(f.id + " [" + f.severity + (f.task == null ? "" : ", task " + f.task) + "] " + Briefs.oneLine(f.title)
                    + "\n  Detail: " + Briefs.oneLine(f.detail) + (f.proof == null ? "" : "\n  Proof: " + f.proof.describe()));
        }
        return Briefs.bullets(blocks);
    }

    /** The findings for a brief: every finding with its severity, status, proof, detail and history. Empty: a line saying so. */
    public String forBrief(boolean onlyOpenBlocking, String none) {
        List<String> blocks = new ArrayList<>();
        for (Finding f : findings) {
            if (onlyOpenBlocking && !(f.isOpen() && f.isBlocking())) {
                continue;
            }
            StringBuilder sb = new StringBuilder();
            sb.append(f.id).append(" [").append(f.severity).append(", ").append(f.status).append(", round ").append(f.round)
                    .append(f.task == null ? "" : ", task " + f.task).append("] ").append(Briefs.oneLine(f.title));
            sb.append("\n  Detail: ").append(Briefs.oneLine(f.detail));
            if (f.rule != null) {
                sb.append("\n  Rule: ").append(f.rule);
            }
            if (f.proof != null) {
                sb.append("\n  Proof: ").append(f.proof.describe());
            }
            for (Event e : f.history) {
                sb.append("\n  Round ").append(e.round).append(" (").append(e.by).append("): ").append(e.status)
                        .append(e.note == null || e.note.isBlank() ? "" : ": " + Briefs.oneLine(e.note));
            }
            blocks.add(sb.toString());
        }
        return blocks.isEmpty() ? none : Briefs.bullets(blocks);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String shortSha(String s) {
        return s == null ? "" : s.length() > 10 ? s.substring(0, 10) : s;
    }
}
