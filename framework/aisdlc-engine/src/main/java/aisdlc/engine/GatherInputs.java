package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import aisdlc.docs.DocsWeb;
import aisdlc.ingest.InputModel;
import aisdlc.ingest.InputService;
import aisdlc.ingest.InputSettings;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Notes;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import aisdlc.questions.TechnicalSources;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Stage 1, "Gather inputs" (slice 2, DD-26; spec section 5): the developer's commands {@code input add}, {@code input
 * remove}, {@code input done}, {@code note add} and {@code note withdraw}, with everything the jar does around them:
 * <ul>
 *   <li>the history ({@code input.added}, {@code input.removed}, {@code inputs.done}, {@code note.added},
 *       {@code note.withdrawn});</li>
 *   <li>the hashes of the files it wrote ({@code inputs.hashes}), which {@link InputWatch} compares (T-35);</li>
 *   <li>questions marked stale when a source they cite changed or went away, or a note was withdrawn (T-33);</li>
 *   <li>after stage 5's lock, one raised developer question per late change (O-107), answered through the late-answer
 *       path that exists.</li>
 * </ul>
 * None of these commands is among an agent's commands, so the guard refuses them during an agent step.
 */
public final class GatherInputs {

    /** History events. */
    static final String ADDED = "input.added";
    static final String REMOVED = "input.removed";
    static final String DONE = "inputs.done";
    static final String NOTE_ADDED = "note.added";
    static final String NOTE_WITHDRAWN = "note.withdrawn";
    static final String LATE = "input.late";

    private final Engine engine;

    public GatherInputs(Engine engine) {
        this.engine = engine;
    }

    private InputService service() {
        return new InputService(engine.root(), engine.clock(), InputSettings.of(engine.config()));
    }

    // ---- sources ----

    /** {@code input add} for files and folders; URLs go to {@link #addUrl}. */
    public InputService.AddResult addFiles(String feature, List<String> paths, String kind, String name, Path base) {
        requireFeature(feature);
        InputService.AddResult r = service().add(feature, paths, kind, name, base);
        for (InputService.Added a : r.added()) {
            recorded(feature, a);
        }
        return r;
    }

    /**
     * {@code input add <url>} (O-105): only a page on the documentation allow list is fetched, through {@code docs web};
     * an ADO page and anything else is refused with what to do instead.
     */
    public InputService.Added addUrl(String feature, String url, String kind, String name, DocsWeb web) {
        requireFeature(feature);
        String host = hostOf(url);
        if (host != null && (host.equals("dev.azure.com") || host.endsWith(".visualstudio.com"))) {
            throw AisdlcException.refused("an ADO page is not fetched while the ADO adapter is a stub: export the page "
                    + "(Word, or save it as HTML), then run: aisdlc input add <file>");
        }
        DocsWeb.Result fetched = web.fetch(url, feature, null);
        if (!fetched.ok()) {
            throw AisdlcException.refused("the page was not fetched (" + (fetched.reason() == null ? fetched.outcome()
                    : fetched.reason()) + "). Only pages on the documentation allow list are fetched. Save the page "
                    + "(Word export, or save as HTML), then run: aisdlc input add <file>");
        }
        InputService.Added a = service().addText(feature, url, fetched.text(), kind, name);
        recorded(feature, a);
        return a;
    }

    /**
     * The input source a linked feature gets from its home feature at {@code start --linked-to} (slice 2, DD-30): text
     * the jar wrote from the home's files, kind technical, recorded as any source ({@code input.added}, the hashes).
     */
    public InputService.Added addLinked(String feature, String name, String text, Path originFile, String label) {
        requireFeature(feature);
        InputService.Added a = service().addDerived(feature, name, Links.SOURCE_KIND, text, originFile, label);
        recorded(feature, a);
        return a;
    }

    private void recorded(String feature, InputService.Added a) {
        List<String> stale = new ArrayList<>();
        List<String> gone = new ArrayList<>(a.changedChunks());
        gone.addAll(a.removedChunks());
        if (!gone.isEmpty() && Files.isRegularFile(engine.paths().questionsJson(feature))) {
            stale.addAll(engine.questions(feature).markStaleByChunk(gone));
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("name", a.name());
        d.put("kind", a.kind());
        d.put("format", a.format());
        d.put("chunks", a.chunks());
        d.put("reAdded", a.reAdded());
        if (!gone.isEmpty()) {
            d.put("changedChunks", gone);
        }
        if (!stale.isEmpty()) {
            d.put("staleQuestions", stale);
        }
        engine.store().update(feature, st -> {
            st.record(engine.clock(), ADDED, d);
            rehash(feature, st);
        });
        late(feature, track(a.kind()), "Source " + a.name() + " was " + (a.reAdded() ? "added again" : "added")
                + " after the clarifications were locked");
    }

    /** {@code input remove <name>}: the source goes, and the questions citing its chunks become stale. */
    public InputService.Removed remove(String feature, String name) {
        requireFeature(feature);
        String kind = InputModel.find(engine.root(), feature, name).map(InputModel.Source::kind).orElse("both");
        InputService.Removed r = service().remove(feature, name);
        List<String> stale = new ArrayList<>();
        if (!r.qualifiedChunkIds().isEmpty() && Files.isRegularFile(engine.paths().questionsJson(feature))) {
            stale.addAll(engine.questions(feature).markStaleByChunk(r.qualifiedChunkIds()));
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("name", name);
        d.put("chunks", r.qualifiedChunkIds().size());
        if (!stale.isEmpty()) {
            d.put("staleQuestions", stale);
        }
        engine.store().update(feature, st -> {
            st.record(engine.clock(), REMOVED, d);
            rehash(feature, st);
        });
        late(feature, track(kind), "Source " + name + " was removed after the clarifications were locked");
        return r;
    }

    public List<InputModel.Source> list(String feature) {
        return InputModel.load(engine.root(), feature);
    }

    // ---- notes ----

    /** {@code note add --from <file>}: the file must be inside the feature folder; it is read, then deleted. */
    public Notes.Note noteFromFile(String feature, Path file, String source) {
        requireFeature(feature);
        Path abs = (file.isAbsolute() ? file : engine.root().resolve(file)).normalize();
        Path dir = engine.paths().featureDir(feature).toAbsolutePath().normalize();
        if (!abs.toAbsolutePath().normalize().startsWith(dir)) {
            throw AisdlcException.usage("--from must name a file inside " + engine.featureRel(feature)
                    + " (write the note there first)");
        }
        if (!Files.isRegularFile(abs)) {
            throw AisdlcException.usage("no such file: " + engine.paths().rel(abs));
        }
        Notes.Note n = noteAdd(feature, TextFiles.read(abs), source);
        try {
            Files.deleteIfExists(abs);
        } catch (IOException e) {
            throw AisdlcException.internal("the note was added, but " + abs + " could not be deleted: " + e.getMessage(), e);
        }
        return n;
    }

    /** Adds a note as given; {@code source} is {@link Notes#CHAT} or {@link Notes#UI}. */
    public Notes.Note noteAdd(String feature, String text, String source) {
        requireFeature(feature);
        Notes.Note[] added = new Notes.Note[1];
        engine.store().update(feature, st -> {
            Notes next = Notes.load(engine.root(), feature).plus(text, source, engine.clock().iso());
            added[0] = next.all().get(next.all().size() - 1);
            TextFiles.write(engine.paths().notesMd(feature), next.render(feature));
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("note", added[0].id());
            d.put("source", source);
            st.record(engine.clock(), NOTE_ADDED, d);
            rehash(feature, st);
        });
        late(feature, Question.TECHNICAL, "Note " + added[0].id() + " was added after the clarifications were locked: "
                + added[0].firstLine(120));
        return added[0];
    }

    /** {@code note withdraw <id> --reason}: the note stays in the record, withdrawn; its questions become stale. */
    public Notes.Note noteWithdraw(String feature, String id, String reason) {
        requireFeature(feature);
        Notes.Note[] out = new Notes.Note[1];
        engine.store().update(feature, st -> {
            Notes next = Notes.load(engine.root(), feature).withdrawn(id, reason, engine.clock().iso());
            out[0] = next.get(id).orElseThrow();
            TextFiles.write(engine.paths().notesMd(feature), next.render(feature));
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("note", id);
            d.put("reason", out[0].reason());
            st.record(engine.clock(), NOTE_WITHDRAWN, d);
            rehash(feature, st);
        });
        if (Files.isRegularFile(engine.paths().questionsJson(feature))) {
            engine.questions(feature).markStaleByNote(List.of(id));
        }
        late(feature, Question.TECHNICAL, "Note " + id + " was withdrawn after the clarifications were locked ("
                + out[0].reason() + ")");
        return out[0];
    }

    public Notes notes(String feature) {
        return Notes.load(engine.root(), feature);
    }

    // ---- the end of stage 1 ----

    /**
     * {@code input done} (T-28, D-077): ends stage 1. Refused with no source at all; in quick mode, and after stage 1,
     * it changes nothing and says so.
     */
    public String done(String feature) {
        FeatureState s = requireFeature(feature);
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return "Quick mode has no stage 1, so there is nothing to end. The plan uses the notes and documents added "
                    + "before it runs.";
        }
        if (s.stage > 1) {
            return "Stage 1 is over already (the feature is at stage " + s.stage + "). An input added now is a late input.";
        }
        int sources = sourceCount(feature);
        if (sources == 0) {
            throw AisdlcException.refused("add an input first: the design (aisdlc ingest <design.docx>), a document "
                    + "(aisdlc input add <file|folder>) or a note (aisdlc note add --from <file>)");
        }
        if (s.inputs != null && s.inputs.doneAt != null) {
            return "The inputs were marked complete already (" + s.inputs.doneAt + "). Run aisdlc step.";
        }
        engine.store().update(feature, st -> {
            st.inputsOrNew().doneAt = engine.clock().iso();
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("sources", sources);
            st.record(engine.clock(), DONE, d);
        });
        return "The inputs are complete (" + sources + " source(s)). Stage 1 ends at the next aisdlc step.";
    }

    /** The design, each extra source and each active note. */
    public int sourceCount(String feature) {
        int n = Files.isRegularFile(engine.paths().designManifest(feature)) ? 1 : 0;
        n += list(feature).size();
        n += notes(feature).active().size();
        return n;
    }

    /** The inputs so far, one line each, for the stage 1 answer and {@code input list}. */
    public List<String> summary(String feature) {
        List<String> out = new ArrayList<>();
        if (Files.isRegularFile(engine.paths().designManifest(feature))) {
            FeatureState s = engine.state(feature);
            out.add("the design" + (s.ingest == null || s.ingest.source == null ? "" : " (" + s.ingest.source + ")"));
        }
        for (InputModel.Source x : list(feature)) {
            out.add(x.name() + " (" + x.format() + ", " + x.kind() + ", " + x.chunks().size() + " chunk(s)"
                    + (x.changed() == null ? "" : ", " + x.changed()) + ")");
        }
        for (Notes.Note n : notes(feature).active()) {
            out.add(n.id() + ": " + n.firstLine(80));
        }
        return out;
    }

    // ---- shared ----

    /** The technical track's sources read from the files (no knowledge before slice 2 step 3). */
    public TechnicalSources technical(String feature) {
        return TechnicalSources.read(engine.root(), feature);
    }

    /** Recomputes {@code inputs.hashes}: every file under {@code inputs/}, and {@code notes.md}. */
    void rehash(String feature, FeatureState st) {
        st.inputsOrNew().hashes = currentHashes(feature);
    }

    /** The SHA-256 of each file the jar writes for the inputs, keyed by its path in the feature folder. */
    Map<String, String> currentHashes(String feature) {
        Map<String, String> h = new TreeMap<>(service().fileHashes(feature));
        Path notes = engine.paths().notesMd(feature);
        if (Files.isRegularFile(notes)) {
            h.put("notes.md", Ids.sha256(notes));
        }
        return new LinkedHashMap<>(h);
    }

    /**
     * A late input (O-107): after stage 5's lock in mode full or quick, one non-blocking developer question, so the
     * change reaches the record and the plan through the late-answer path. Before the lock, the next grilling round sees
     * the change (DD-27).
     */
    private void late(String feature, String track, String what) {
        FeatureState s = engine.state(feature);
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode) || s.documents.clarifications.lockedAt == null
                || Engine.isComplete(s)) {
            return;
        }
        QuestionService svc = engine.questions(feature);
        List<Question> added = svc.add(List.of(new NewQuestion(what + ". Does it change what is built?",
                "The clarifications and the plan were written before this input. If it changes what is built, the record "
                        + "and the plan need an update.",
                "Yes: update the record and the plan where it applies.", Question.DEVELOPER, false, "medium",
                List.of(), List.of(), List.of(), track)));
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("question", added.get(0).id);
        d.put("what", what);
        engine.store().update(feature, st -> st.record(engine.clock(), LATE, d));
    }

    private static String track(String kind) {
        return "functional".equals(kind) ? Question.FUNCTIONAL : Question.TECHNICAL;
    }

    private FeatureState requireFeature(String feature) {
        if (!engine.store().exists(feature)) {
            throw AisdlcException.usage("no feature " + feature + "; start it first: aisdlc start " + feature);
        }
        return engine.store().read(feature);
    }

    private static String hostOf(String url) {
        try {
            String h = java.net.URI.create(url.strip()).getHost();
            return h == null ? null : h.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** True for an argument of {@code input add} that is a URL rather than a path. */
    public static boolean isUrl(String arg) {
        String a = arg == null ? "" : arg.strip().toLowerCase(Locale.ROOT);
        return a.startsWith("http://") || a.startsWith("https://");
    }
}
