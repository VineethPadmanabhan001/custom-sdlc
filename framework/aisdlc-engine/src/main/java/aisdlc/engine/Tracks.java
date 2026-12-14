package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.ingest.InputModel;
import aisdlc.questions.Notes;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import aisdlc.questions.TechnicalSources;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The two requirement tracks of grilling (slice 2, DD-27, T-5, D-074; spec 6.2 and 6.3): which sources feed each, and
 * whether a track has work in a later round. A track runs only while it has work, so a round waiting on the BA costs one
 * griller run, not two (O-108).
 */
final class Tracks {

    static final String FUNCTIONAL = Question.FUNCTIONAL;
    static final String TECHNICAL = Question.TECHNICAL;
    static final List<String> ORDER = List.of(FUNCTIONAL, TECHNICAL);

    private final Engine engine;
    private final String feature;
    /** True when the skills the jar matched for the feature count as technical sources (full mode's grilling, DD-27). */
    private final boolean knowledge;

    /** The tracks without the knowledge matches: quick mode's technical run needs a note or a document (D-074). */
    Tracks(Engine engine, String feature) {
        this(engine, feature, false);
    }

    private Tracks(Engine engine, String feature, boolean knowledge) {
        this.engine = engine;
        this.feature = feature;
        this.knowledge = knowledge;
    }

    /**
     * The tracks of a grilling round: a skill the jar matched for the feature is a technical source (DD-27, DD-28), so a
     * feature whose only technical input is a matched skill gets a technical run.
     */
    static Tracks withKnowledge(Engine engine, String feature) {
        return new Tracks(engine, feature, true);
    }

    /** The functional track has a source: the design, or an extra document of kind functional or both. */
    boolean hasFunctional() {
        return Files.isRegularFile(engine.paths().designManifest(feature)) || technical().functionalDocuments();
    }

    /** The technical track has a source: an active note, a document of kind technical or both (DD-27). */
    boolean hasTechnical() {
        return technical().any();
    }

    TechnicalSources technical() {
        return knowledge ? new KnowledgeLayers(engine).technicalSources(feature, false)
                : TechnicalSources.read(engine.root(), feature);
    }

    boolean has(String track) {
        return FUNCTIONAL.equals(track) ? hasFunctional() : hasTechnical();
    }

    /**
     * A digest of the track's sources as they are now; null when the track has none of its own beyond the design (the
     * design's changes reach the functional run through the re-ingest path, A13).
     */
    String sources(String track) {
        List<String> parts = new ArrayList<>();
        for (InputModel.Source s : InputModel.load(engine.root(), feature)) {
            boolean functional = "functional".equals(s.kind()) || "both".equals(s.kind());
            boolean technical = "technical".equals(s.kind()) || "both".equals(s.kind());
            if (FUNCTIONAL.equals(track) ? functional : technical) {
                Path m = engine.paths().inputManifest(feature, s.name());
                parts.add("source " + s.name() + " " + (Files.isRegularFile(m) ? Ids.sha256(m) : "-"));
            }
        }
        if (TECHNICAL.equals(track)) {
            for (Notes.Note n : Notes.load(engine.root(), feature).active()) {
                parts.add("note " + n.id() + " " + Ids.sha256(n.text()));
            }
            if (knowledge && engine.store().exists(feature)) { // slice 2, DD-28: a new matched skill is a new source
                FeatureState s = engine.store().read(feature);
                for (FeatureState.Applied a : new KnowledgeLayers(engine).featureSkills(s)) {
                    parts.add("skill " + a.id + " " + a.sha256);
                }
            }
        }
        return parts.isEmpty() ? null : Ids.sha256(String.join("\n", parts));
    }

    /** True when the track's sources differ from those its last run saw (a new, changed or removed source or note). */
    boolean sourcesChanged(FeatureState s, String track) {
        FeatureState.Track t = s.grill.tracks.get(track);
        String now = sources(track);
        String then = t == null ? null : t.sources;
        return !java.util.Objects.equals(now, then) && (now != null || then != null);
    }

    /** True when a question of the track was answered since the track's last run was issued. */
    boolean newAnswers(FeatureState s, String track) {
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            return false;
        }
        QuestionService svc = engine.questions(feature);
        FeatureState.Track t = s.grill.tracks.get(track);
        List<Question> answered;
        if (t != null && t.issuedAt != null) {
            answered = svc.answersRecordedSince(t.issuedAt);
        } else if (FUNCTIONAL.equals(track) && s.grill.tracks.isEmpty()) {
            answered = svc.answersSinceLastRound(); // rounds run before slice 2 were functional
        } else {
            answered = svc.answersRecordedSince(null);
        }
        return answered.stream().anyMatch(q -> track.equals(q.track()));
    }

    /** The tracks due in round 1: each with a source. */
    List<String> firstRound() {
        List<String> due = new ArrayList<>();
        for (String t : ORDER) {
            if (has(t)) {
                due.add(t);
            }
        }
        return due;
    }

    /** The tracks due in a later round: each with a source and with work (new answers, or new or changed sources). */
    List<String> laterRound(FeatureState s) {
        List<String> due = new ArrayList<>();
        for (String t : ORDER) {
            if (has(t) && (newAnswers(s, t) || sourcesChanged(s, t))) {
                due.add(t);
            }
        }
        return due;
    }

    /** True when some track's sources changed since its last run (a later round is due even with no answer). */
    boolean anySourcesChanged(FeatureState s) {
        for (String t : ORDER) {
            if (has(t) && sourcesChanged(s, t)) {
                return true;
            }
        }
        return false;
    }
}
