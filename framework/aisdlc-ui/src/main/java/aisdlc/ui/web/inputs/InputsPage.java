package aisdlc.ui.web.inputs;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.engine.Engine;
import aisdlc.engine.GatherInputs;
import aisdlc.ingest.InputService;
import aisdlc.ingest.InputModel;
import aisdlc.ingest.Manifest;
import aisdlc.questions.Notes;
import aisdlc.ui.web.timeline.TimelineModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The data of the Inputs screen (slice 2, 6.8): the design, each extra source and each note, read from the feature's
 * state, {@code design/manifest.json}, {@code inputs/<name>/manifest.json} and {@code notes.md}. It reads only: nothing is
 * written to show the page. Plain records, so the template shows each text with {@code th:text} and nothing else.
 *
 * @param repoId      the repo's URL ID
 * @param feature     the feature
 * @param mode        its mode
 * @param stage       its stage number
 * @param stageTitle  the stage's display title
 * @param doneAt      when the developer said the inputs are complete ({@code input done}), or null
 * @param canSayDone  true at stage 1 of mode full or understand before {@code input done}: the page offers
 *                    <b>Inputs complete</b>
 * @param moving      true while a step runs: the forms are refused until it settles
 * @param design      the design, or one whose {@code present} is false
 * @param sources     the extra sources, by name
 * @param notes       the notes, in order, withdrawn ones included
 * @param readProblem why the sources or the notes could not be read, or null
 * @param resultText  the sentence of the result code, or null
 * @param error       a refusal's one-line message, or null
 * @param draft       what the developer typed into the form that was refused, or null
 * @param report      what an <b>Add</b> of files or folders did, or null
 */
public record InputsPage(String repoId, String feature, String mode, int stage, String stageTitle, String doneAt,
                         boolean canSayDone, boolean moving, Design design, List<SourceRow> sources, List<NoteRow> notes,
                         String readProblem, String resultText, String error, Draft draft, AddReport report) {

    /** How many lines of a note the list shows. */
    static final int NOTE_LINES = 3;
    /** The longest of those lines, in characters. */
    static final int NOTE_LINE_CHARS = 160;

    /** The design document (DD-12): absent until {@code ingest}. */
    public record Design(boolean present, String fileName, String ingestedAt, int chunks, int tables,
                         int imagesNeedingDescription, String fingerprint) {

        /** {@code 23 sections, 4 tables, 2 pictures to describe}. */
        public String found() {
            return InputsPage.found(chunks, tables, imagesNeedingDescription);
        }
    }

    /**
     * An extra source. {@code origin} is its path, or its URL for a page; {@code changed} is null, "changed since it was
     * added" or "no longer at its path".
     */
    public record SourceRow(String name, String kind, String format, String origin, String repoPath, boolean url,
                            int chunks, int imagesNeedingDescription, String changed, String addedAt, String fetchedAt,
                            String fingerprint) {

        /** The format in words: {@code Document}, {@code Spreadsheet}, {@code Web page}. */
        public String type() {
            return url ? "Web page" : switch (format == null ? "" : format) {
                case "xlsx" -> "Spreadsheet";
                case "pptx" -> "Slides";
                case "md", "txt" -> "Text";
                case "html" -> "Saved web page";
                default -> "Document";
            };
        }

        /** What the agents read it for. */
        public String readFor() {
            return switch (kind == null ? "" : kind) {
                case "functional" -> "Functional";
                case "technical" -> "Technical";
                default -> "Functional and technical";
            };
        }

        public String found() {
            return InputsPage.found(chunks, 0, imagesNeedingDescription);
        }

        /** When it was added to the feature, or fetched. */
        public String since() {
            return addedAt != null ? addedAt : fetchedAt;
        }
    }

    /**
     * A note: its first lines ({@code more} when it has more, and then the whole {@code text}), and for a withdrawn one,
     * when and why.
     */
    public record NoteRow(String id, boolean active, String addedAt, String source, String firstLines, boolean more,
                          String text, String withdrawnAt, String reason) {

        /** "active", or "withdrawn" with when and why. */
        public String status() {
            return active ? Notes.ACTIVE : Notes.WITHDRAWN + " " + withdrawnAt + ": " + reason;
        }
    }

    /**
     * The text of a form that was refused, so it is shown again. {@code form} names the form: {@code design},
     * {@code add}, {@code url}, {@code note}, {@code remove} or {@code withdraw}; {@code target} is the source or note it
     * was about.
     */
    public record Draft(String form, String path, String kind, String name, String url, String text, String target,
                        String reason) {

        public boolean isFor(String f) {
            return f.equals(form);
        }

        /** The withdraw form of this note was refused. */
        public boolean withdrawOf(String id) {
            return "withdraw".equals(form) && id.equals(target);
        }
    }

    /** What one <b>Add</b> did: each source added (or added again), and each file or folder skipped with the reason. */
    public record AddReport(List<AddedRow> added, List<SkippedRow> skipped) {

        static AddReport of(InputService.AddResult r) {
            List<AddedRow> a = new ArrayList<>();
            for (InputService.Added x : r.added()) {
                a.add(new AddedRow(x.name(), x.kind(), x.format(), x.origin(), x.chunks(), x.reAdded(),
                        x.changedChunks().size(), x.removedChunks().size(), x.imagesNeedingDescription()));
            }
            List<SkippedRow> s = new ArrayList<>();
            for (InputService.Skipped x : r.skipped()) {
                s.add(new SkippedRow(x.path(), x.reason()));
            }
            return new AddReport(List.copyOf(a), List.copyOf(s));
        }
    }

    /** A source added: when it was added again, how many of its chunks changed or went. */
    public record AddedRow(String name, String kind, String format, String origin, int chunks, boolean reAdded,
                           int changedChunks, int removedChunks, int imagesNeedingDescription) {
    }

    /** A file or folder not added, and why. */
    public record SkippedRow(String path, String reason) {
    }

    static String found(int chunks, int tables, int images) {
        return chunks + (chunks == 1 ? " section" : " sections")
                + (tables == 0 ? "" : ", " + tables + (tables == 1 ? " table" : " tables"))
                + (images == 0 ? "" : ", " + images + (images == 1 ? " picture" : " pictures") + " to describe");
    }

    /** The start of a fingerprint, as the mock-ups show one; empty for none. */
    static String fingerprint(String sha256) {
        return sha256 == null ? "" : sha256.length() > 7 ? sha256.substring(0, 7) : sha256;
    }

    /** The screen's data. */
    public static InputsPage build(String repoId, String feature, Engine engine, boolean moving, String resultText,
                                   String error, Draft draft, AddReport report) {
        FeatureState s = engine.store().read(feature);
        GatherInputs inputs = new GatherInputs(engine);
        List<String> problems = new ArrayList<>();
        Design design = design(engine, feature, s, problems);
        List<SourceRow> sources = new ArrayList<>();
        try {
            for (InputModel.Source x : inputs.list(feature)) {
                sources.add(source(x));
            }
        } catch (AisdlcException e) {
            problems.add("The sources could not be read: " + e.getMessage());
        }
        List<NoteRow> notes = new ArrayList<>();
        try {
            for (Notes.Note n : inputs.notes(feature).all()) {
                notes.add(note(n));
            }
        } catch (AisdlcException e) {
            problems.add("notes.md could not be read: " + e.getMessage());
        }
        String doneAt = s.inputs == null ? null : s.inputs.doneAt;
        boolean canSayDone = s.stage == 1 && !FeatureState.MODE_QUICK.equals(s.mode) && doneAt == null;
        return new InputsPage(repoId, feature, s.mode, s.stage, TimelineModel.stageName(s.stage), doneAt, canSayDone,
                moving, design, List.copyOf(sources), List.copyOf(notes),
                problems.isEmpty() ? null : String.join(" ", problems), resultText, error, draft, report);
    }

    private static Design design(Engine engine, String feature, FeatureState s, List<String> problems) {
        Path file = engine.paths().designManifest(feature);
        if (!Files.isRegularFile(file)) {
            return new Design(false, null, null, 0, 0, 0, "");
        }
        String name = s.ingest == null ? null : s.ingest.source;
        String at = s.ingest == null ? null : s.ingest.at;
        try {
            Manifest m = Json.read(file, Manifest.class);
            int images = (int) m.images.stream().filter(i -> i.needsDescription).count();
            return new Design(true, name != null ? name : m.source == null ? null : m.source.fileName,
                    at != null ? at : m.ingestedAt, m.chunks.size(), m.chunks.stream().mapToInt(c -> c.tables.size()).sum(),
                    images, m.source == null ? "" : fingerprint(m.source.sha256));
        } catch (AisdlcException e) {
            problems.add("design/manifest.json could not be read: " + e.getMessage());
            return new Design(true, name, at, 0, 0, 0, "");
        }
    }

    private static SourceRow source(InputModel.Source x) {
        Manifest.Origin o = x.origin();
        boolean url = o != null && o.url != null;
        String origin = o == null ? null : url ? o.url : o.path;
        return new SourceRow(x.name(), x.kind(), x.format(), origin, o == null ? null : o.repoPath, url,
                x.chunks().size(), x.imagesNeedingDescription(), x.changed(), o == null ? null : o.addedAt,
                o == null ? null : o.fetchedAt, o == null ? "" : fingerprint(o.sha256));
    }

    private static NoteRow note(Notes.Note n) {
        String[] lines = n.text().strip().split("\n", -1);
        List<String> first = new ArrayList<>();
        boolean more = lines.length > NOTE_LINES;
        for (int i = 0; i < lines.length && first.size() < NOTE_LINES; i++) {
            String l = lines[i].stripTrailing();
            if (l.length() > NOTE_LINE_CHARS) {
                l = l.substring(0, NOTE_LINE_CHARS - 3).stripTrailing() + "...";
                more = true;
            }
            first.add(l);
        }
        return new NoteRow(n.id(), n.active(), n.addedAt(), n.source(), String.join("\n", first), more, n.text(),
                n.withdrawnAt(), n.reason());
    }
}
