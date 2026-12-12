package aisdlc.plan;

import aisdlc.core.AisdlcException;
import aisdlc.core.Ids;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Changes {@code plan.md} the three ways the jar may, and no other: the box of one task line, one {@code Finished by}
 * line, and an appended revision log entry. Every other byte (including line endings and a BOM) stays as it was.
 *
 * <p>The static methods work on text; the instance methods read the file, change it and write it back (temp file, then
 * rename), only when the text changed.
 */
public final class PlanWriter {

    private static final Pattern BOX = Pattern.compile("^([-*]\\s+\\[)[ xX](].*)$", Pattern.DOTALL);
    private static final Pattern FINISHED = Pattern.compile("^(\\s+[-*]\\s+Finished by\\s*:\\s*)(.*?)(\\r?)$", Pattern.DOTALL);
    private static final Pattern BULLET_INDENT = Pattern.compile("^(\\s+[-*]\\s+)");

    private final Path file;

    public PlanWriter(Path planFile) {
        this.file = planFile;
    }

    // ---- file level ----

    /** Ticks or unticks one task. Returns true when the file changed. */
    public boolean tick(String taskId, boolean ticked) {
        return apply(text -> tick(text, taskId, ticked));
    }

    /** Sets the task's {@code Finished by} line (adds it when missing). Returns true when the file changed. */
    public boolean finishedBy(String taskId, String value) {
        return apply(text -> finishedBy(text, taskId, value));
    }

    /** Appends a revision log entry. Returns true when the file changed. */
    public boolean appendRevision(RevisionEntry entry) {
        return apply(text -> appendRevision(text, entry));
    }

    private boolean apply(java.util.function.UnaryOperator<String> change) {
        String before;
        try {
            before = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read " + file + ": " + e.getMessage(), e);
        }
        String after = change.apply(before);
        if (after.equals(before)) {
            return false;
        }
        writeBytes(file, after);
        return true;
    }

    private static void writeBytes(Path target, String text) {
        try {
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp-" + Ids.randomHex(4));
            Files.write(tmp, text.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write " + target + ": " + e.getMessage(), e);
        }
    }

    // ---- text level ----

    /** Sets the box of the first task with this ID to {@code [x]} or {@code [ ]}. A usage error when there is no such task. */
    public static String tick(String text, String taskId, boolean ticked) {
        PlanDoc doc = PlanDoc.parse(text);
        PlanDoc.Task t = require(doc, taskId);
        List<String> lines = new ArrayList<>(doc.rawLines());
        Matcher m = BOX.matcher(lines.get(t.line()));
        if (!m.matches()) {
            throw AisdlcException.internal("task line of " + taskId + " has no box");
        }
        lines.set(t.line(), m.group(1) + (ticked ? "x" : " ") + m.group(2));
        return join(doc, lines);
    }

    /** Sets or adds the {@code Finished by} line of a task. */
    public static String finishedBy(String text, String taskId, String value) {
        if (value == null || value.isBlank() || value.contains("\n")) {
            throw AisdlcException.internal("Finished by needs a one-line value");
        }
        PlanDoc doc = PlanDoc.parse(text);
        PlanDoc.Task t = require(doc, taskId);
        List<String> lines = new ArrayList<>(doc.rawLines());
        Integer at = t.keyLines().get("finished by");
        if (at != null) {
            Matcher m = FINISHED.matcher(lines.get(at));
            if (m.matches()) {
                lines.set(at, m.group(1) + value.strip() + m.group(3));
            }
        } else {
            String prefix = "  - ";
            if (!t.keyLines().isEmpty()) {
                Matcher b = BULLET_INDENT.matcher(lines.get(t.keyLines().values().iterator().next()));
                if (b.find()) {
                    prefix = b.group(1);
                }
            }
            lines.add(t.endLine() + 1, prefix + "Finished by: " + value.strip() + eol(lines.get(t.line())));
        }
        return join(doc, lines);
    }

    /** Appends a revision log entry. "None." under the heading is replaced by the first entry. */
    public static String appendRevision(String text, RevisionEntry entry) {
        PlanDoc doc = PlanDoc.parse(text);
        List<String> lines = new ArrayList<>(doc.rawLines());
        String cr = lines.size() > 1 ? eol(lines.get(0)) : "";
        List<String> entryLines = new ArrayList<>();
        for (String l : entry.lines()) {
            entryLines.add(l + cr);
        }
        int head = doc.sectionHeadingLine("Revision log");
        if (head < 0) {
            int last = lastNonBlank(lines, lines.size());
            List<String> add = new ArrayList<>();
            add.add(cr);
            add.add("## Revision log" + cr);
            add.add(cr);
            add.addAll(entryLines);
            lines.addAll(last + 1, add);
            return join(doc, lines);
        }
        int end = doc.sectionEndLine("Revision log");
        int last = lastNonBlank(lines, end);
        if (last <= head) {
            List<String> add = new ArrayList<>();
            add.add(cr);
            add.addAll(entryLines);
            lines.addAll(head + 1, add);
        } else if (last == firstNonBlank(lines, head + 1, end) && lines.get(last).strip().equals("None.")) {
            lines.remove(last);
            lines.addAll(last, entryLines);
        } else {
            List<String> add = new ArrayList<>();
            add.add(cr);
            add.addAll(entryLines);
            lines.addAll(last + 1, add);
        }
        return join(doc, lines);
    }

    // ---- helpers ----

    private static PlanDoc.Task require(PlanDoc doc, String taskId) {
        return doc.task(taskId).orElseThrow(() -> AisdlcException.usage("plan.md has no task " + taskId));
    }

    private static String join(PlanDoc doc, List<String> lines) {
        return (doc.hasBom() ? "﻿" : "") + String.join("\n", lines);
    }

    private static String eol(String line) {
        return line.endsWith("\r") ? "\r" : "";
    }

    /** Index of the last non-blank line before {@code end}, or -1. */
    private static int lastNonBlank(List<String> lines, int end) {
        for (int i = Math.min(end, lines.size()) - 1; i >= 0; i--) {
            if (!lines.get(i).isBlank()) {
                return i;
            }
        }
        return -1;
    }

    private static int firstNonBlank(List<String> lines, int from, int end) {
        for (int i = from; i < Math.min(end, lines.size()); i++) {
            if (!lines.get(i).isBlank()) {
                return i;
            }
        }
        return -1;
    }
}
