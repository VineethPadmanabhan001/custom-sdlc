package aisdlc.ui.web.stages;

import aisdlc.contract.FindingsFile;
import aisdlc.contract.PinFile;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.engine.Engine;
import aisdlc.engine.GatherInputs;
import aisdlc.engine.RetroService;
import aisdlc.engine.ReviewFindings;
import aisdlc.ingest.Manifest;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.questions.Notes;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionRules;
import aisdlc.ui.web.trail.Trails;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Short facts about a feature's documents and records, each from the file that holds it (UI redesign plan, step 4): for the
 * stage record's "Read as input" and "Produced", and for each stage's one line in the stage list (gap G9). A file that is
 * not there or cannot be read gives null, and the line is left out. Reads only.
 */
public final class StageFacts {

    private final Engine engine;
    private final FeatureState s;
    private final String feature;
    private List<Question> questions;

    public StageFacts(Engine engine, FeatureState s) {
        this.engine = engine;
        this.s = s;
        this.feature = s.feature;
    }

    // ---- the documents ----

    /** {@code 23 sections, 9c1e04a}, or null without a design. */
    public String design() {
        Path file = engine.paths().designManifest(feature);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        return read(() -> {
            Manifest m = Json.read(file, Manifest.class);
            return count(m.chunks.size(), "section") + (m.source == null || m.source.sha256 == null ? "" : ", "
                    + FindingsPage.shortHash(m.source.sha256));
        });
    }

    /** How many documents beside the design. */
    public int documents() {
        Integer n = read(() -> new GatherInputs(engine).list(feature).size());
        return n == null ? 0 : n;
    }

    /** {@code 3 notes, 1 withdrawn}, or null without one. */
    public String notes() {
        return read(() -> {
            List<Notes.Note> all = new GatherInputs(engine).notes(feature).all();
            long gone = all.stream().filter(n -> !n.active()).count();
            return all.isEmpty() ? null : count(all.size(), "note") + (gone == 0 ? "" : ", " + gone + " withdrawn");
        });
    }

    /** The pinned contract's name, or null. */
    public String contractName() {
        PinFile p = pin();
        return p == null ? null : p.file;
    }

    /** {@code pinned, 3ffd02b}. */
    String contract() {
        PinFile p = pin();
        return p == null || p.sha256 == null ? null : "pinned, " + FindingsPage.shortHash(p.sha256);
    }

    private PinFile pin() {
        Path file = engine.paths().pinFile();
        return Files.isRegularFile(file) ? read(() -> PinFile.read(file)) : null;
    }

    /** {@code 6 differences}, or null before the comparison ran. */
    public String differences() {
        return read(() -> {
            FindingsFile f = FindingsFile.read(engine.paths().findingsJson(feature));
            return f == null ? null : f.findings.isEmpty() ? "no difference" : count(f.findings.size(), "difference");
        });
    }

    public List<Question> questions() {
        if (questions == null) {
            questions = Trails.questions(engine, feature);
        }
        return questions;
    }

    /** {@code 14 questions: 9 answered, 5 open}, or null without one. */
    public String questionsLine() {
        List<Question> q = questions();
        if (q.isEmpty()) {
            return null;
        }
        long answered = q.stream().filter(x -> x.answer != null).count();
        long open = q.stream().filter(QuestionRules::isOpen).filter(x -> x.answer == null).count();
        return count(q.size(), "question") + ": " + answered + " answered, " + open + " open";
    }

    /** {@code 12 requirements, 2 deviations}, or null before the record is written. */
    public String clarifications() {
        Path file = engine.paths().clarificationsMd(feature);
        return !Files.isRegularFile(file) ? null : read(() -> {
            ClarificationsDoc d = ClarificationsDoc.parse(TextFiles.read(file));
            long deviations = d.items().stream().filter(i -> i.kind() == 'D').count();
            int technical = d.technical().size();
            return count(d.requirements().size() + technical, "requirement")
                    + (deviations == 0 ? "" : ", " + count((int) deviations, "deviation"));
        });
    }

    /** {@code 2 phases, 9 tasks}, or null before the plan is written. */
    public String plan() {
        return read(() -> {
            PlanDoc p = planDoc();
            return p == null ? null : count(p.phases().size(), "phase") + ", " + count(p.tasks().size(), "task");
        });
    }

    PlanDoc planDoc() {
        Path file = engine.paths().planMd(feature);
        return Files.isRegularFile(file) ? read(() -> PlanDoc.read(file)) : null;
    }

    /** {@code locked, 3be9a12}, or {@code not locked yet}. */
    static String lock(FeatureState.DocLock lock) {
        return lock == null || lock.lockedAt == null || lock.acceptedBlob == null ? "not locked yet" : "locked, "
                + FindingsPage.shortHash(lock.acceptedBlob);
    }

    /** {@code 4 comments} on a document, or null. */
    public String comments(String document) {
        long n = Trails.comments(engine, feature).stream().filter(c -> document.equals(c.document())).count();
        return n == 0 ? null : count((int) n, "comment");
    }

    /** {@code 3 of 5 tasks done} in a phase, or null without a plan. */
    String tasks(String phase) {
        PlanDoc p = planDoc();
        if (p == null || phase == null) {
            return null;
        }
        for (PlanDoc.Phase x : p.phases()) {
            if (phase.equals(x.id())) {
                long done = x.tasks().stream().filter(PlanDoc.Task::isClosed).count();
                return done + " of " + count(x.tasks().size(), "task") + " done";
            }
        }
        return null;
    }

    /** {@code round 2, 3 findings}, or null before the first round. */
    public String review(String phase) {
        return phase == null ? null : read(() -> {
            ReviewFindings f = ReviewFindings.read(engine.paths(), feature, phase);
            return f == null || f.rounds.isEmpty() ? null : "round " + f.lastRound().n + ", "
                    + count(f.findings.size(), "finding");
        });
    }

    /** The pull request of the plan ({@code phase} null) or of a phase. */
    FeatureState.Pr pr(String phase) {
        FeatureState.Pr found = null;
        for (FeatureState.Pr p : s.prs) {
            if (java.util.Objects.equals(phase, p.phase)) {
                found = p;
            }
        }
        return found;
    }

    static String prLine(FeatureState.Pr pr) {
        if (pr == null) {
            return null;
        }
        String state = pr.merged != null ? ", merged" : "abandoned".equals(pr.outcome) ? ", not merged" : "";
        return pr.number == null ? "Prepared, not opened yet" : "Pull request " + pr.number + state;
    }

    private String retro() {
        return read(() -> {
            int n = new RetroService(engine).readReport(feature).suggestions.size();
            return n == 0 ? null : count(n, "suggestion");
        });
    }

    // ---- one line for each stage (G9) ----

    /**
     * What a stage came to, in a few words, for the stage list; null when there is nothing to say.
     *
     * @param yours true for the current stage when the developer's questions wait: the line says how many
     */
    public String line(int stage, String phase, boolean current) {
        return switch (stage) {
            case 1 -> {
                List<String> parts = new ArrayList<>();
                if (Files.isRegularFile(engine.paths().designManifest(feature))) {
                    parts.add("1 design");
                }
                if (documents() > 0) {
                    parts.add(count(documents(), "document"));
                }
                String notes = notes();
                if (notes != null) {
                    parts.add(notes);
                }
                yield parts.isEmpty() ? null : String.join(", ", parts);
            }
            case 2 -> contractName();
            case 3 -> {
                String d = differences();
                yield d == null ? null : "no difference".equals(d) ? "No difference" : d + " found";
            }
            case 4 -> {
                long yours = current ? questions().stream().filter(QuestionRules::isOpen).filter(q -> q.answer == null
                        && Question.DEVELOPER.equals(q.answerer)).count() : 0;
                yield yours > 0 ? yours + (yours == 1 ? " needs" : " need") + " your answer" : shortQuestions();
            }
            case 5 -> clarifications();
            case 6 -> plan();
            case 7 -> prLine(pr(null));
            case 8 -> tasks(phase);
            case 9 -> {
                String r = review(phase);
                yield r == null ? null : Character.toUpperCase(r.charAt(0)) + r.substring(1);
            }
            case 10 -> prLine(pr(phase));
            case 12 -> retro();
            default -> null;
        };
    }

    private String shortQuestions() {
        List<Question> q = questions();
        long open = q.stream().filter(QuestionRules::isOpen).filter(x -> x.answer == null).count();
        return q.isEmpty() ? null : count(q.size(), "question") + (open == 0 ? "" : ", " + open + " open");
    }

    // ---- helpers ----

    @FunctionalInterface
    private interface Read<T> {
        T get();
    }

    private static <T> T read(Read<T> r) {
        try {
            return r.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String count(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }
}
