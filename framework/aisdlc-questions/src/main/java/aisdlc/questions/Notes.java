package aisdlc.questions;

import aisdlc.core.AisdlcException;
import aisdlc.core.Ids;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The developer's notes, {@code docs/aisdlc/<f>/notes.md} (slice 2, DD-26): the model, the parser and the writer. Only
 * the jar writes the file (the engine's {@code NoteService}), and a note is never edited or deleted: a wrong one is
 * withdrawn.
 *
 * <pre>
 * ## DN-001
 * - Added: 2026-12-14T10:02:11Z
 * - Source: developer, in chat
 * - Status: active          (or: withdrawn 2026-12-14T11:00:00Z: the reason)
 *
 * The text, as given.
 * </pre>
 */
public final class Notes {

    public static final String ACTIVE = "active";
    public static final String WITHDRAWN = "withdrawn";
    /** The source of a note added with {@code note add} (as {@code questions answer}, DD-5). */
    public static final String CHAT = "developer, in chat";
    /** The source of a note typed in the UI's notes box. */
    public static final String UI = "developer, in the UI";

    private static final Pattern HEAD = Pattern.compile("^## (DN-\\d{3,})\\s*$");
    private static final Pattern KEY = Pattern.compile("^- (Added|Source|Status): (.*)$");
    private static final Pattern WITHDRAWN_LINE = Pattern.compile("^withdrawn (\\S+): (.*)$");

    /** One note. {@code withdrawnAt} and {@code reason} are null for an active note. */
    public record Note(String id, String addedAt, String source, String text, String withdrawnAt, String reason) {
        public boolean active() {
            return withdrawnAt == null;
        }

        /** The first line of the text, cut to {@code max} characters. */
        public String firstLine(int max) {
            String s = text.strip().split("\n", 2)[0].strip();
            return s.length() <= max ? s : s.substring(0, max - 3).stripTrailing() + "...";
        }
    }

    private final List<Note> notes;

    private Notes(List<Note> notes) {
        this.notes = notes;
    }

    public List<Note> all() {
        return List.copyOf(notes);
    }

    public List<Note> active() {
        return notes.stream().filter(Note::active).toList();
    }

    public Optional<Note> get(String id) {
        return notes.stream().filter(n -> n.id().equals(id)).findFirst();
    }

    /** The notes of a feature; none when the file does not exist. */
    public static Notes load(Path repoRoot, String feature) {
        Path file = new Paths(repoRoot).notesMd(feature);
        return Files.isRegularFile(file) ? parse(TextFiles.read(file)) : new Notes(new ArrayList<>());
    }

    /** Parses the file the jar wrote. A block it cannot read fails, because nobody else may write the file. */
    public static Notes parse(String markdown) {
        List<Note> out = new ArrayList<>();
        String[] lines = TextFiles.normalizeNewlines(markdown).split("\n", -1);
        int i = 0;
        while (i < lines.length) {
            Matcher h = HEAD.matcher(lines[i]);
            if (!h.matches()) {
                i++;
                continue;
            }
            String id = h.group(1);
            String added = null;
            String source = null;
            String status = null;
            int j = i + 1;
            while (j < lines.length && KEY.matcher(lines[j]).matches()) {
                Matcher k = KEY.matcher(lines[j]);
                k.matches();
                switch (k.group(1)) {
                    case "Added" -> added = k.group(2).strip();
                    case "Source" -> source = k.group(2).strip();
                    default -> status = k.group(2).strip();
                }
                j++;
            }
            int end = j;
            while (end < lines.length && !HEAD.matcher(lines[end]).matches()) {
                end++;
            }
            String text = String.join("\n", java.util.Arrays.asList(lines).subList(j, end)).strip();
            if (added == null || source == null || status == null) {
                throw AisdlcException.refused("notes.md: note " + id + " lacks its Added, Source or Status line; the file is "
                        + "written only by the jar (aisdlc note add)");
            }
            String withdrawnAt = null;
            String reason = null;
            Matcher w = WITHDRAWN_LINE.matcher(status);
            if (w.matches()) {
                withdrawnAt = w.group(1);
                reason = w.group(2);
            } else if (!ACTIVE.equals(status)) {
                throw AisdlcException.refused("notes.md: note " + id + " has status '" + status + "'");
            }
            out.add(new Note(id, added, source, text, withdrawnAt, reason));
            i = end;
        }
        return new Notes(out);
    }

    /** A copy with one more note, numbered after the highest. */
    public Notes plus(String text, String source, String at) {
        String clean = clean(text);
        if (clean.isEmpty()) {
            throw AisdlcException.usage("the note is empty");
        }
        List<String> ids = notes.stream().map(Note::id).toList();
        List<Note> next = new ArrayList<>(notes);
        next.add(new Note(Ids.next("DN", ids, 3), at, source, clean, null, null));
        return new Notes(next);
    }

    /** A copy with one note withdrawn. */
    public Notes withdrawn(String id, String reason, String at) {
        if (reason == null || reason.isBlank()) {
            throw AisdlcException.usage("note withdraw needs --reason <why>");
        }
        Note n = get(id).orElseThrow(() -> AisdlcException.usage("no note " + id + "; run: aisdlc note list"));
        if (!n.active()) {
            throw AisdlcException.refused("note " + id + " was withdrawn already (" + n.withdrawnAt() + ")");
        }
        List<Note> next = new ArrayList<>();
        for (Note x : notes) {
            next.add(x.id().equals(id) ? new Note(x.id(), x.addedAt(), x.source(), x.text(), at,
                    reason.replaceAll("\\s*\\R\\s*", " ").strip()) : x);
        }
        return new Notes(next);
    }

    /** The file's text. */
    public String render(String feature) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Notes: ").append(feature).append("\n\n");
        sb.append("The developer's own direction. Written only by the jar (aisdlc note add). A note is never edited: a wrong "
                + "one is withdrawn, and a new one replaces it.\n");
        for (Note n : notes) {
            sb.append("\n## ").append(n.id()).append("\n");
            sb.append("- Added: ").append(n.addedAt()).append("\n");
            sb.append("- Source: ").append(n.source()).append("\n");
            sb.append("- Status: ").append(n.active() ? ACTIVE : "withdrawn " + n.withdrawnAt() + ": " + n.reason())
                    .append("\n\n");
            sb.append(n.text()).append("\n");
        }
        return sb.toString();
    }

    /** The text as given: a byte-order mark and the trailing line breaks dropped, CRLF as LF; lines starting {@code ## DN-} indented. */
    static String clean(String text) {
        String t = text == null ? "" : TextFiles.normalizeNewlines(text);
        if (t.startsWith("﻿")) {
            t = t.substring(1);
        }
        t = t.replaceAll("(?m)^## (DN-)", " ## $1");
        return t.strip();
    }
}
