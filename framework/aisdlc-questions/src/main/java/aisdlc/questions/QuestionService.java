package aisdlc.questions;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.Templates;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Questions for one feature: the commands' logic and the API the step engine calls. Every change takes the state
 * lock, loads and validates {@code questions.json}, and writes it and {@code questions.md} back.
 */
public final class QuestionService {

    /** The history event of a recorded answer: {@code id}, {@code by}, {@code source}. */
    public static final String ANSWERED = "question.answered";

    /** The Markdown for an export and the IDs it holds. */
    public record Exported(String markdown, List<String> ids) {
    }

    /** What an import did. */
    public record Imported(List<String> imported, List<String> unchanged, List<String> pending, List<String> skipped) {
    }

    private final Paths paths;
    private final String feature;
    private final Clock clock;
    private final Templates templates;
    private final StateStore stateStore;
    private final QuestionStore store;

    public QuestionService(Path repoRoot, String feature) {
        this(repoRoot, feature, Clock.system(), Templates.of(repoRoot));
    }

    public QuestionService(Path repoRoot, String feature, Clock clock, Templates templates) {
        this.paths = new Paths(repoRoot);
        this.feature = feature;
        this.clock = clock;
        this.templates = templates;
        this.stateStore = new StateStore(repoRoot, clock);
        this.store = new QuestionStore(paths, feature);
    }

    public String feature() {
        return feature;
    }

    // ---- reading (for commands and for the engine) ----

    /** The validated content; an empty file object when no question was recorded yet. */
    public QuestionsFile load() {
        return store.load();
    }

    public Optional<Question> get(String id) {
        return Optional.ofNullable(load().find(id));
    }

    /** All questions in the engine's asking order. */
    public List<Question> all() {
        List<Question> out = new ArrayList<>(load().questions);
        out.sort(QuestionRules.ORDER);
        return out;
    }

    /** Open questions (no answer yet) for each answerer: keys {@code developer}, {@code ba}, {@code api-designer}. */
    public Map<String, List<Question>> openByAnswerer() {
        Map<String, List<Question>> out = new LinkedHashMap<>();
        for (String a : Question.ANSWERERS) {
            out.put(a, new ArrayList<>());
        }
        for (Question q : all()) {
            if (QuestionRules.isOpen(q)) {
                out.get(q.answerer).add(q);
            }
        }
        return out;
    }

    /** The next open developer question: blocking first, stakes high to low, then ID. */
    public Optional<Question> nextDeveloperQuestion() {
        return nextDeveloperQuestion(Set.of());
    }

    /** Same, skipping the IDs in {@code skip}. */
    public Optional<Question> nextDeveloperQuestion(Collection<String> skip) {
        for (Question q : all()) {
            if (QuestionRules.isOpen(q) && Question.DEVELOPER.equals(q.answerer) && !skip.contains(q.id)) {
                return Optional.of(q);
            }
        }
        return Optional.empty();
    }

    /** True when the question has an answer recorded after {@code isoTime} (strictly later). */
    public boolean answerRecordedSince(String questionId, String isoTime) {
        Question q = load().find(questionId);
        return q != null && q.answer != null && isAfter(q.answer.at, isoTime);
    }

    /** Questions with an answer recorded after {@code isoTime} (strictly later). */
    public List<Question> answersRecordedSince(String isoTime) {
        List<Question> out = new ArrayList<>();
        for (Question q : all()) {
            if (q.answer != null && isAfter(q.answer.at, isoTime)) {
                out.add(q);
            }
        }
        return out;
    }

    /** Answers recorded since the last round opened. With no round yet, none. */
    public List<Question> answersSinceLastRound() {
        Round last = load().lastRound();
        return last == null ? new ArrayList<>() : answersRecordedSince(last.at);
    }

    /** Open BA and API-designer questions that were never exported. */
    public List<Question> unexportedExternal() {
        List<Question> out = new ArrayList<>();
        for (Question q : all()) {
            if (QuestionRules.isOpen(q) && QuestionRules.isExternal(q) && q.exportedAt == null) {
                out.add(q);
            }
        }
        return out;
    }

    /**
     * The stage 4 exit check, decided from how each blocking question's answer was recorded, never only from a status
     * the griller can set (A6):
     * <ul>
     *   <li>stale (its design chunk or finding changed after a re-ingest, A13): a failure until the griller sets its
     *       status again;</li>
     *   <li>no answer recorded, whatever the status ({@code open}, {@code deferred}): open;</li>
     *   <li>the answer is the accepted recommendation ({@link #isAcceptedRecommendation}), or the status is
     *       {@code assumption}: carried as an assumption, which needs an override (N-21).</li>
     * </ul>
     */
    public ExitCheck exitCheck() {
        List<String> open = new ArrayList<>();
        List<String> assumed = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        for (Question q : all()) {
            if (!q.blocking) {
                continue;
            }
            if (Question.STALE.equals(q.status)) {
                stale.add(q.id);
            } else if (q.answer == null) {
                open.add(q.id);
            } else if (Question.ASSUMPTION.equals(q.status) || isAcceptedRecommendation(q)) {
                assumed.add(q.id);
            }
        }
        return new ExitCheck(open, assumed, stale);
    }

    /**
     * True when the recorded answer is the recommendation the developer accepted: {@link #acceptRecommended} writes the
     * recommended text, by {@code developer}. The griller cannot change an answer, so a status it sets does not hide it.
     */
    public static boolean isAcceptedRecommendation(Question q) {
        return q.answer != null && Question.DEVELOPER.equals(q.answer.by) && q.recommended != null
                && q.recommended.equals(q.answer.text)
                && (Answer.CHAT.equals(q.answer.source) || Answer.UI.equals(q.answer.source));
    }

    // ---- changing ----

    /**
     * Opens a new round: its number is the last one plus one (1 for the first). The engine calls this and sets
     * {@code grill.round} in the state to the returned number.
     */
    public int openRound(boolean batch) {
        return mutate(f -> {
            Round last = f.lastRound();
            int n = last == null ? 1 : last.n + 1;
            f.rounds.add(new Round(n, clock.iso(), batch));
            return n;
        });
    }

    /** Adds questions, all or none. Round: {@code grill.round} of the feature state (0 means 1). */
    public List<Question> add(List<NewQuestion> items) {
        if (items.isEmpty()) {
            throw AisdlcException.usage("no question to add");
        }
        for (int i = 0; i < items.size(); i++) {
            items.get(i).validate(items.size() == 1 ? "" : "item " + (i + 1));
            checkRefs(items.get(i), items.size() == 1 ? "" : "item " + (i + 1));
        }
        FeatureState state = stateStore.read(feature);
        int round = Math.max(1, state.grill.round);
        String runTrack = openGrillTrack(state);
        return mutate(f -> {
            if (f.round(round) == null) {
                f.rounds.add(new Round(round, clock.iso(), state.grill.batch));
            }
            List<Question> added = new ArrayList<>();
            for (NewQuestion n : items) {
                Question q = new Question();
                List<String> ids = new ArrayList<>();
                f.questions.forEach(x -> ids.add(x.id));
                q.id = Ids.next("GQ", ids, 3);
                q.round = round;
                q.question = n.question().strip();
                q.why = n.why().strip();
                q.recommended = n.recommended().strip();
                q.answerer = n.answerer();
                q.blocking = n.blocking();
                q.stakes = n.stakes();
                q.refs = new Refs(new ArrayList<>(new LinkedHashSet<>(n.chunks())),
                        new ArrayList<>(new LinkedHashSet<>(n.findings())), new ArrayList<>(new LinkedHashSet<>(n.notes())));
                q.track = Question.storedTrack(runTrack != null ? runTrack : n.track());
                f.questions.add(q);
                added.add(q);
            }
            return added;
        });
    }

    /**
     * The track of the griller run open now (slice 2, DD-27): the jar sets every question a run adds to that run's track,
     * whatever the file says. Null when no griller run with a track is open (the file's track then counts).
     */
    static String openGrillTrack(FeatureState state) {
        if (state.openStep == null || state.openStep.answer == null) {
            return null;
        }
        Object engine = state.openStep.answer.get("_engine");
        if (engine instanceof Map<?, ?> e && e.get("data") instanceof Map<?, ?> d && d.get("track") instanceof String t
                && Question.TRACKS.contains(t)) {
            return t;
        }
        return null;
    }

    /** Sets a status the griller may set. Does not touch the answer. */
    public Question setStatus(String id, String status, String note) {
        return setStatus(id, status, note, null);
    }

    /**
     * Sets a status the griller may set, and for a late answer how it compares with the assumption
     * ({@code as-assumed} or {@code different}, slice 1b section 7). The comparison is written to
     * {@code answer.vsAssumption} only when that is still empty: a mark the developer or an earlier run recorded stays
     * as it is. It needs a recorded answer. {@code vsAssumption} null leaves the answer alone.
     */
    public Question setStatus(String id, String status, String note, String vsAssumption) {
        if (!Question.SETTABLE.contains(status)) {
            throw AisdlcException.usage("status must be one of " + Question.SETTABLE + ", not '" + status + "'");
        }
        if (vsAssumption != null && !Answer.AS_ASSUMED.equals(vsAssumption) && !Answer.DIFFERENT.equals(vsAssumption)) {
            throw AisdlcException.usage("the comparison must be as-assumed or different, not '" + vsAssumption + "'");
        }
        return mutate(f -> {
            Question q = require(f, id);
            if (q.answer == null && !Question.DEFERRED.equals(status)) {
                throw AisdlcException.refused(id + " has no recorded answer, so it cannot be set to '" + status
                        + "'. Only 'deferred' can be set without an answer.");
            }
            if (vsAssumption != null) {
                if (q.answer == null) {
                    throw AisdlcException.refused(id + " has no recorded answer, so there is nothing to compare with the assumption");
                }
                if (q.answer.vsAssumption == null) {
                    q.answer.vsAssumption = vsAssumption;
                }
            }
            q.status = status;
            q.statusNote = note == null || note.isBlank() ? null : note.strip();
            return q;
        });
    }

    /** Records the developer's answer from chat, as given. The status stays as it is. */
    public Question answer(String id, String text, String vsAssumption) {
        return answer(id, text, vsAssumption, Answer.CHAT);
    }

    /**
     * Records the developer's own answer, as given, with the place it was given: {@link Answer#CHAT} (the CLI's
     * {@code questions answer}) or {@link Answer#UI} (the UI's Q&A screen, slice 1c, O-76). {@code by} is
     * {@code developer}. The status stays as it is. Any other source is refused: an answer for someone else goes
     * through {@link #answerFor}, a returned file through {@link #importAnswers}.
     */
    public Question answer(String id, String text, String vsAssumption, String source) {
        if (!Answer.CHAT.equals(source) && !Answer.UI.equals(source)) {
            throw AisdlcException.usage("the developer's own answer is recorded with source '" + Answer.CHAT + "' or '"
                    + Answer.UI + "', not '" + source + "'");
        }
        requireText(text);
        requireComparison(vsAssumption, "--vs-assumption");
        return mutate(f -> {
            Question q = require(f, id);
            q.answer = new Answer(text, Question.DEVELOPER, source, clock.iso(), vsAssumption);
            return q;
        }, q -> List.of(q));
    }

    /**
     * Records an answer someone else gave (a BA or an API designer), entered for them on the UI's Q&A screen (slice 1c,
     * DD-5, O-76): {@code by} is their name, as given (it must not be empty), and the source is
     * {@link Answer#UI_ENTRY}. The words are kept as given; the status stays as it is. It is the UI's form of
     * {@code questions import}, so it is human-only: only a person on the Q&A screen calls it.
     *
     * @param vsAssumption for a late answer, {@code as-assumed} or {@code different}; null when nobody said
     */
    public Question answerFor(String id, String text, String by, String vsAssumption) {
        requireText(text);
        if (by == null || by.isBlank()) {
            throw AisdlcException.usage("an answer entered for someone else needs the name of the person who gave it");
        }
        requireComparison(vsAssumption, "the comparison with the assumption");
        String name = by.strip();
        return mutate(f -> {
            Question q = require(f, id);
            q.answer = new Answer(text, name, Answer.UI_ENTRY, clock.iso(), vsAssumption);
            return q;
        }, q -> List.of(q));
    }

    private static void requireText(String text) {
        if (text == null || text.isBlank()) {
            throw AisdlcException.usage("the answer text must not be empty");
        }
    }

    private static void requireComparison(String vsAssumption, String what) {
        if (vsAssumption != null && !Answer.AS_ASSUMED.equals(vsAssumption) && !Answer.DIFFERENT.equals(vsAssumption)) {
            throw AisdlcException.usage(what + " must be as-assumed or different");
        }
    }

    /** Records the recommended answer as the developer's acceptance in chat and sets the status to assumption. */
    public Question acceptRecommended(String id) {
        return acceptRecommended(id, Answer.CHAT);
    }

    /**
     * Records the recommended answer as the developer's acceptance and sets the status to assumption. {@code source} says
     * where it was given: {@link Answer#CHAT} or {@link Answer#UI} (B-12).
     */
    public Question acceptRecommended(String id, String source) {
        if (source == null || source.isBlank()) {
            throw AisdlcException.usage("the source of an acceptance must not be empty");
        }
        return mutate(f -> {
            Question q = require(f, id);
            q.answer = new Answer(q.recommended, Question.DEVELOPER, source, clock.iso(), null);
            q.status = Question.ASSUMPTION;
            q.statusNote = null;
            return q;
        }, q -> List.of(q));
    }

    /** Builds the export of open BA and API-designer questions, and marks them exported. */
    public Exported export() {
        return mutate(f -> {
            List<Question> out = new ArrayList<>();
            for (Question q : f.questions) {
                if (QuestionRules.isOpen(q) && QuestionRules.isExternal(q)) {
                    out.add(q);
                }
            }
            out.sort(QuestionRules.ORDER);
            if (out.isEmpty()) {
                return new Exported("", List.of());
            }
            String md = QuestionsExchange.render(templates.read("questions-export.md"), feature, out);
            String now = clock.iso();
            List<String> ids = new ArrayList<>();
            for (Question q : out) {
                q.exportedAt = now;
                ids.add(q.id);
            }
            return new Exported(md, ids);
        });
    }

    /**
     * Records the answers in a returned file, with source {@code import}. An unknown ID stops the import before any
     * change (exit 2). A section with an answer but no name is skipped and reported.
     */
    public Imported importAnswers(String markdown) {
        List<QuestionsExchange.Returned> sections = QuestionsExchange.parse(markdown);
        List<Question> answered = new ArrayList<>();
        return mutate(f -> {
            List<String> unknown = new ArrayList<>();
            for (QuestionsExchange.Returned r : sections) {
                if (f.find(r.id()) == null) {
                    unknown.add(r.id());
                }
            }
            if (!unknown.isEmpty()) {
                throw AisdlcException.usage("the file answers questions this feature does not have: "
                        + String.join(", ", unknown) + ". Nothing was imported.");
            }
            List<String> imported = new ArrayList<>();
            List<String> unchanged = new ArrayList<>();
            List<String> pending = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (QuestionsExchange.Returned r : sections) {
                if (!seen.add(r.id())) {
                    skipped.add(r.id() + ": appears twice in the file; the second section was ignored");
                    continue;
                }
                if (r.text().isBlank()) {
                    pending.add(r.id());
                    continue;
                }
                if (r.by().isBlank()) {
                    skipped.add(r.id() + ": has an answer but no 'Answered by' name; it was not recorded");
                    continue;
                }
                Question q = f.find(r.id());
                if (q.answer != null && Answer.IMPORT.equals(q.answer.source) && q.answer.text.equals(r.text())
                        && q.answer.by.equals(r.by())) {
                    unchanged.add(r.id());
                    continue;
                }
                q.answer = new Answer(r.text(), r.by(), Answer.IMPORT, clock.iso(), r.vsAssumption());
                imported.add(r.id());
                answered.add(q);
            }
            return new Imported(imported, unchanged, pending, skipped);
        }, r -> answered);
    }

    /** Marks questions that point to any of the chunks stale. Returns the IDs marked. */
    public List<String> markStaleByChunk(Collection<String> chunkIds) {
        return markStale(q -> q.refs.chunks.stream().anyMatch(chunkIds::contains),
                "design chunk changed or removed: " + String.join(", ", chunkIds));
    }

    /** Marks questions that point to any of the notes stale (a withdrawn note, slice 2). Returns the IDs marked. */
    public List<String> markStaleByNote(Collection<String> noteIds) {
        return markStale(q -> q.refs.notes != null && q.refs.notes.stream().anyMatch(noteIds::contains),
                "note withdrawn: " + String.join(", ", noteIds));
    }

    /** Marks questions that point to any of the findings stale. Returns the IDs marked. */
    public List<String> markStaleByFinding(Collection<String> findingIds) {
        return markStale(q -> q.refs.findings.stream().anyMatch(findingIds::contains),
                "finding changed or resolved: " + String.join(", ", findingIds));
    }

    private List<String> markStale(java.util.function.Predicate<Question> hit, String note) {
        return mutate(f -> {
            List<String> ids = new ArrayList<>();
            for (Question q : f.questions) {
                if (!Question.STALE.equals(q.status) && hit.test(q)) {
                    q.status = Question.STALE;
                    q.statusNote = note;
                    ids.add(q.id);
                }
            }
            return ids;
        });
    }

    // ---- helpers ----

    private <T> T mutate(Function<QuestionsFile, T> change) {
        return stateStore.locked(() -> {
            QuestionsFile f = store.load();
            T result = change.apply(f);
            store.save(f);
            return result;
        });
    }

    /**
     * As {@link #mutate(Function)}, for a change that records answers: each is also a {@value #ANSWERED} event in the
     * state's history (who gave it, and where), so a later answer does not hide that there was an earlier one (UI
     * redesign plan, step 5). Both are written under one lock; a change that is refused records nothing.
     */
    private <T> T mutate(Function<QuestionsFile, T> change, Function<T, List<Question>> answered) {
        if (!stateStore.exists(feature)) {
            return mutate(change);
        }
        List<T> out = new ArrayList<>(1);
        stateStore.update(feature, state -> {
            QuestionsFile f = store.load();
            T result = change.apply(f);
            store.save(f);
            for (Question q : answered.apply(result)) {
                Map<String, Object> d = new java.util.LinkedHashMap<>();
                d.put("id", q.id);
                d.put("by", q.answer.by);
                d.put("source", q.answer.source);
                state.record(clock, ANSWERED, d);
            }
            out.add(result);
        });
        return out.get(0);
    }

    private static Question require(QuestionsFile f, String id) {
        Question q = f.find(id);
        if (q == null) {
            throw AisdlcException.usage("no question " + id + "; run: aisdlc questions list");
        }
        return q;
    }

    private void checkRefs(NewQuestion n, String label) {
        String p = label.isEmpty() ? "" : label + ": ";
        Path chunks = paths.chunksDir(feature);
        for (String c : n.chunks()) {
            int slash = c.indexOf('/');
            if (slash > 0) {
                Path file = paths.inputDir(feature, c.substring(0, slash)).resolve("chunks").resolve(c.substring(slash + 1) + ".md");
                if (!Files.isRegularFile(file)) {
                    throw AisdlcException.usage(p + "no chunk '" + c + "' (see inputs/" + c.substring(0, slash) + "/chunks/)");
                }
            } else if (Files.isDirectory(chunks) && !Files.isRegularFile(paths.chunkFile(feature, c))) {
                throw AisdlcException.usage(p + "no design chunk '" + c + "' (see design/chunks/)");
            }
        }
        if (!n.notes().isEmpty()) {
            Path notes = paths.notesMd(feature);
            String text = Files.isRegularFile(notes) ? aisdlc.core.TextFiles.read(notes) : "";
            for (String x : n.notes()) {
                if (!java.util.regex.Pattern.compile("(?m)^## " + java.util.regex.Pattern.quote(x) + "\\s*$").matcher(text).find()) {
                    throw AisdlcException.usage(p + "no note '" + x + "' in notes.md");
                }
            }
        }
        Path findings = paths.findingsJson(feature);
        if (!n.findings().isEmpty() && Files.isRegularFile(findings)) {
            Set<String> known = findingIds(findings);
            for (String x : n.findings()) {
                if (!known.contains(x)) {
                    throw AisdlcException.usage(p + "no finding '" + x + "' in findings.json");
                }
            }
        }
    }

    private static Set<String> findingIds(Path file) {
        Set<String> ids = new HashSet<>();
        JsonNode root = Json.readTree(file);
        for (JsonNode n : root.path("findings")) {
            ids.add(n.path("id").asText());
        }
        return ids;
    }

    private static boolean isAfter(String at, String since) {
        if (at == null) {
            return false;
        }
        if (since == null || since.isBlank()) {
            return true;
        }
        return Instant.parse(at).isAfter(Instant.parse(since));
    }
}
