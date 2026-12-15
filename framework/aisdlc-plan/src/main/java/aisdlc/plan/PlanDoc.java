package aisdlc.plan;

import aisdlc.core.AisdlcException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed {@code plan.md} (section 6.1 of the 1b spec). The parse never fails: what is wrong is kept in the model and
 * reported by {@link PlanCheck}. Line numbers are 0-based indexes into {@link #rawLines()}, which keeps any
 * {@code \r} at line ends, so {@link PlanWriter} can change single lines and leave every other byte alone.
 */
public final class PlanDoc {

    /** The level 2 sections a plan must have, in order. */
    public static final List<String> SECTIONS =
            List.of("Approach", "Phases", "Deviations", "Risks", "Deferred and waived", "Revision log");
    /** The values of {@code Kind}; {@code scaffold} (slice 2, DD-30) is the first task in a new repo. */
    public static final List<String> KINDS = List.of("code", "contract-setup", "scaffold");
    /** A {@code Needs} entry (slice 2, DD-30): {@code <linked feature>#P<n>} or {@code <linked feature>#released}. */
    private static final Pattern NEED = Pattern.compile("^([a-z][a-z0-9-]*)#(?:[Pp](\\d+)|(released))$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TITLE = Pattern.compile("^#\\s+Plan\\s*:\\s*(.*)$");
    private static final Pattern H2 = Pattern.compile("^##\\s+(.+?)\\s*$");
    private static final Pattern H3 = Pattern.compile("^###\\s+(.+?)\\s*$");
    private static final Pattern PHASE = Pattern.compile("^P(\\d+)\\s*:\\s*(.*)$");
    private static final Pattern TASK_LINE = Pattern.compile("^[-*]\\s+\\[([ xX])]\\s+([A-Za-z0-9_-]+)\\s*:\\s*(.*)$");
    private static final Pattern TASK_ID = Pattern.compile("^P(\\d+)-T(\\d+)$");
    private static final Pattern KEY_LINE = Pattern.compile("^\\s+[-*]\\s+([A-Za-z][A-Za-z ]*?)\\s*:\\s*(.*)$");
    private static final Pattern REV = Pattern.compile("^(REV-\\d+)\\s*:\\s*(\\S+)\\s*(.*)$");
    private static final Pattern CHOSEN = Pattern.compile("(?i)^\\s*(?:[-*]\\s+)?(?:\\*\\*)?Chosen:(?:\\*\\*)?\\s*\\S.*$");
    private static final Pattern SEPARATOR_CELL = Pattern.compile("^:?-+:?$");

    /** One task. {@code phase} is the phase it sits in; {@code idPhase} the phase its ID names (-1 when the ID is malformed). */
    public record Task(String id, int phase, int idPhase, int number, String title, boolean ticked,
                       Map<String, String> keys, Map<String, Integer> keyLines, int line, int endLine) {

        public boolean hasKey(String key) {
            return keys.containsKey(norm(key));
        }

        /** The value of a key, stripped; empty when the key is absent. */
        public String key(String key) {
            String v = keys.get(norm(key));
            return v == null ? "" : v.strip();
        }

        /** {@code code} when the key is absent; else the lower-cased value (which may be unknown or empty). */
        public String kind() {
            return hasKey("Kind") ? key("Kind").toLowerCase(Locale.ROOT) : "code";
        }

        public boolean isContractSetup() {
            return "contract-setup".equals(kind());
        }

        /** Comma-separated values, braces respected, with {@code none} giving an empty list. */
        public List<String> list(String key) {
            return splitList(key(key));
        }

        public List<String> files() {
            return splitListKeepNone(key("Files"));
        }

        public List<String> requirements() {
            return list("Requirements");
        }

        public List<String> reliesOn() {
            return list("Relies on");
        }

        public List<String> operations() {
            return list("Operations");
        }

        public List<String> tests() {
            return list("Tests");
        }

        public List<String> supersededBy() {
            return list("Superseded by");
        }

        public String revision() {
            return key("Revision");
        }

        /**
         * The microskill IDs of the {@code Uses} key (slice 2, DD-28): {@code Uses: concurrency.parallel-calls (three
         * calls run side by side), resilience.timeouts}. Each entry is an ID with an optional reason in brackets; a comma
         * inside the brackets does not split. Empty for {@code none} or when the key is absent.
         */
        public List<String> uses() {
            return usesWithReasons().stream().map(Use::id).toList();
        }

        /** The entries of the {@code Uses} key, each ID with its reason (empty when the planner gave none). */
        public List<Use> usesWithReasons() {
            List<Use> out = new ArrayList<>();
            String value = key("Uses");
            if (value.isBlank() || value.equalsIgnoreCase("none")) {
                return out;
            }
            int depth = 0;
            StringBuilder cur = new StringBuilder();
            List<String> parts = new ArrayList<>();
            for (char c : value.toCharArray()) {
                if (c == '(' || c == '[' || c == '{') {
                    depth++;
                } else if ((c == ')' || c == ']' || c == '}') && depth > 0) {
                    depth--;
                }
                if (c == ',' && depth == 0) {
                    parts.add(cur.toString());
                    cur.setLength(0);
                } else {
                    cur.append(c);
                }
            }
            parts.add(cur.toString());
            for (String raw : parts) {
                String p = raw.strip();
                if (p.isEmpty()) {
                    continue;
                }
                String id = p;
                String reason = "";
                int open = p.indexOf('(');
                if (open >= 0) {
                    id = p.substring(0, open).strip();
                    int close = p.lastIndexOf(')');
                    reason = (close > open ? p.substring(open + 1, close) : p.substring(open + 1)).strip();
                }
                id = id.replace("`", "").strip();
                if (!id.isEmpty() && !id.equalsIgnoreCase("none")) {
                    out.add(new Use(id, reason));
                }
            }
            return out;
        }

        /** True for {@code Kind: scaffold}: the first task in a new repo (slice 2, DD-30). */
        public boolean isScaffold() {
            return "scaffold".equals(kind());
        }

        /**
         * The entries of the {@code Needs} key (slice 2, DD-30): {@code Needs: util-x#P1, util-y#released}. Empty for
         * {@code none} or when the key is absent. An entry the jar cannot read is kept, with {@link Need#valid()} false.
         */
        public List<Need> needs() {
            List<Need> out = new ArrayList<>();
            for (String raw : splitList(key("Needs"))) {
                String text = raw.replace("`", "").strip();
                if (text.isEmpty() || text.equalsIgnoreCase("none")) {
                    continue;
                }
                Matcher m = NEED.matcher(text);
                String f = m.matches() ? m.group(1).toLowerCase(Locale.ROOT) : null;
                int phase = f == null || m.group(2) == null ? 0 : phaseNumber(m.group(2));
                if (f != null && aisdlc.core.Feature.isValid(f) && (m.group(3) != null || phase > 0)) {
                    out.add(new Need(text, f, phase, m.group(3) != null));
                } else {
                    out.add(new Need(text, null, 0, false));
                }
            }
            return out;
        }

        public String finishedBy() {
            return key("Finished by");
        }

        /** A split task: it names the tasks that replace it, and counts as closed. */
        public boolean isSuperseded() {
            return !supersededBy().isEmpty();
        }

        /** Ticked or superseded: the build has no more to do with it. */
        public boolean isClosed() {
            return ticked || isSuperseded();
        }

        /** True when both tasks have the same title, box and keys (whitespace and key order do not matter). */
        public boolean sameContent(Task other) {
            return ticked == other.ticked && title.strip().equals(other.title.strip()) && keys.equals(other.keys)
                    && keys.keySet().stream().allMatch(k -> key(k).equals(other.key(k)));
        }
    }

    /** One entry of a task's {@code Uses} key: a microskill ID and the planner's reason. */
    public record Use(String id, String reason) {
    }

    /**
     * One entry of a task's {@code Needs} key (slice 2, DD-30): the linked feature and the phase of it the task waits for
     * ({@code P<n>}), or its release ({@code released}, phase 0). {@code feature} is null for an entry the jar cannot read.
     */
    public record Need(String text, String feature, int phase, boolean released) {

        /** True when the entry reads as {@code <linked feature>#P<n>} or {@code <linked feature>#released}. */
        public boolean valid() {
            return feature != null;
        }

        /** The entry in its plain form, {@code util-x#P1} or {@code util-x#released}; the text as written when not valid. */
        public String key() {
            return !valid() ? text : feature + "#" + (released ? "released" : "P" + phase);
        }
    }

    /** One phase: {@code ### P1: title}. */
    public record Phase(int number, String title, String goal, int line, List<Task> tasks) {
        public String id() {
            return "P" + number;
        }
    }

    /** One row of the {@code ## Deviations} table. */
    public record DeviationRow(String deviation, String side, String handling, List<String> tasks) {
    }

    /** One row of the {@code ## Deferred and waived} table. */
    public record DeferredRow(String item, String status, String reason, String agreedBy) {
        public boolean isDeferredOrWaived() {
            String s = status.toLowerCase(Locale.ROOT);
            return s.equals("deferred") || s.equals("waived");
        }
    }

    /** One entry of the revision log. */
    public record LogEntry(String id, String date, String kind, String reason, String askedBy, List<String> added,
                           List<String> changed, List<String> superseded) {
    }

    private boolean bom;
    private List<String> rawLines = new ArrayList<>();
    private String title;
    private int titleLine = -1;
    private final Map<String, int[]> sections = new LinkedHashMap<>();
    private final List<Phase> phases = new ArrayList<>();
    private final List<String> strayLines = new ArrayList<>();
    private final List<String> badPhaseHeadings = new ArrayList<>();
    private final List<DeviationRow> deviations = new ArrayList<>();
    private final List<DeferredRow> deferred = new ArrayList<>();
    private final List<LogEntry> revisionLog = new ArrayList<>();
    private boolean chosen;

    private PlanDoc() {
    }

    public static PlanDoc read(Path file) {
        try {
            return parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    public static PlanDoc parse(String text) {
        PlanDoc doc = new PlanDoc();
        doc.bom = text.startsWith("﻿");
        String body = doc.bom ? text.substring(1) : text;
        doc.rawLines = new ArrayList<>(Arrays.asList(body.split("\n", -1)));
        doc.scan();
        return doc;
    }

    // ---- access ----

    public boolean hasBom() {
        return bom;
    }

    /** The file's lines split on LF only; a CR before the LF stays at the end of its line. */
    public List<String> rawLines() {
        return rawLines;
    }

    /** The text after {@code # Plan:}, or null when there is no title line. */
    public String title() {
        return title;
    }

    public Set<String> sections() {
        return sections.keySet();
    }

    public boolean hasSection(String name) {
        return sections.containsKey(name);
    }

    /** The lines of a section's body (after the heading, before the next level 1 or 2 heading), stripped at the end. */
    public List<String> sectionLines(String name) {
        int[] r = sections.get(name);
        List<String> out = new ArrayList<>();
        if (r != null) {
            for (int i = r[0] + 1; i < r[1]; i++) {
                out.add(rawLines.get(i).stripTrailing());
            }
        }
        return out;
    }

    /** The section's body as text with blank lines at both ends dropped; null when the section is missing. */
    public String sectionText(String name) {
        if (!sections.containsKey(name)) {
            return null;
        }
        return String.join("\n", sectionLines(name)).strip();
    }

    /** Index of a section's heading line, or -1. */
    public int sectionHeadingLine(String name) {
        int[] r = sections.get(name);
        return r == null ? -1 : r[0];
    }

    /** End (exclusive) of a section's body, or -1. */
    public int sectionEndLine(String name) {
        int[] r = sections.get(name);
        return r == null ? -1 : r[1];
    }

    /** True when the Approach section has a {@code Chosen:} line with text after it. */
    public boolean hasChosen() {
        return chosen;
    }

    public List<Phase> phases() {
        return phases;
    }

    public Optional<Phase> phase(int number) {
        return phases.stream().filter(p -> p.number() == number).findFirst();
    }

    /** All tasks in file order (a duplicated ID appears twice). */
    public List<Task> tasks() {
        List<Task> out = new ArrayList<>();
        for (Phase p : phases) {
            out.addAll(p.tasks());
        }
        return out;
    }

    /** The first task with this ID. */
    public Optional<Task> task(String id) {
        return tasks().stream().filter(t -> t.id().equals(id)).findFirst();
    }

    /** Task lines found in the Phases section outside any phase. */
    public List<String> strayTaskLines() {
        return strayLines;
    }

    /** Level 3 headings in the Phases section that are not {@code P<n>: title}. */
    public List<String> badPhaseHeadings() {
        return badPhaseHeadings;
    }

    public List<DeviationRow> deviations() {
        return deviations;
    }

    public List<DeferredRow> deferred() {
        return deferred;
    }

    public List<LogEntry> revisionLog() {
        return revisionLog;
    }

    // ---- scanning ----

    private void scan() {
        // pass 1: headings of level 1 and 2, outside code fences
        List<String> names = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        boolean fence = false;
        for (int i = 0; i < rawLines.size(); i++) {
            String line = rawLines.get(i).stripTrailing();
            if (line.startsWith("```") || line.startsWith("~~~")) {
                fence = !fence;
                continue;
            }
            if (fence) {
                continue;
            }
            Matcher t = TITLE.matcher(line);
            if (title == null && t.matches()) {
                title = t.group(1).strip();
                titleLine = i;
            }
            Matcher h = H2.matcher(line);
            if (h.matches() && !line.startsWith("###")) {
                names.add(h.group(1));
                starts.add(i);
            } else if (line.startsWith("# ") && !names.isEmpty()) {
                // another level 1 heading ends the last section
                names.add(null);
                starts.add(i);
            }
        }
        for (int k = 0; k < names.size(); k++) {
            if (names.get(k) == null) {
                continue;
            }
            int end = k + 1 < starts.size() ? starts.get(k + 1) : rawLines.size();
            sections.putIfAbsent(names.get(k), new int[] {starts.get(k), end});
        }
        if (sections.containsKey("Approach")) {
            for (String l : sectionLines("Approach")) {
                if (CHOSEN.matcher(l).matches()) {
                    chosen = true;
                }
            }
        }
        scanPhases();
        scanDeviationTable();
        scanDeferredTable();
        scanRevisionLog();
    }

    private void scanPhases() {
        int[] r = sections.get("Phases");
        if (r == null) {
            return;
        }
        int phaseNumber = 0;
        String phaseTitle = null;
        String goal = "";
        int phaseLine = -1;
        List<Task> tasks = new ArrayList<>();
        Task open = null;
        String lastKey = null;
        boolean fence = false;
        for (int i = r[0] + 1; i <= r[1]; i++) {
            String line = i < r[1] ? rawLines.get(i).stripTrailing() : null;
            boolean phaseBoundary = line == null;
            Matcher h3 = line == null ? null : H3.matcher(line);
            Matcher tl = line == null ? null : TASK_LINE.matcher(line);
            if (line != null && (line.startsWith("```") || line.startsWith("~~~"))) {
                fence = !fence;
            }
            if (fence) {
                continue;
            }
            if (h3 != null && h3.matches()) {
                phaseBoundary = true;
            }
            if (phaseBoundary || tl.matches()) {
                open = closeTask(open, tasks);
                lastKey = null;
            }
            if (phaseBoundary) {
                if (phaseTitle != null) {
                    phases.add(new Phase(phaseNumber, phaseTitle, goal, phaseLine, tasks));
                    phaseTitle = null;
                    tasks = new ArrayList<>();
                }
                if (line == null) {
                    break;
                }
                Matcher p = PHASE.matcher(h3.group(1));
                if (p.matches()) {
                    phaseNumber = Integer.parseInt(p.group(1));
                    phaseTitle = p.group(2).strip();
                    phaseLine = i;
                    goal = "";
                } else {
                    badPhaseHeadings.add(h3.group(1));
                }
                continue;
            }
            if (tl.matches()) {
                if (phaseTitle == null) {
                    strayLines.add(line.strip());
                    continue;
                }
                String id = tl.group(2);
                Matcher idm = TASK_ID.matcher(id);
                int idPhase = idm.matches() ? Integer.parseInt(idm.group(1)) : -1;
                int number = idm.matches() ? Integer.parseInt(idm.group(2)) : -1;
                open = new Task(id, phaseNumber, idPhase, number, tl.group(3).strip(), !tl.group(1).equals(" "),
                        new LinkedHashMap<>(), new LinkedHashMap<>(), i, i);
                continue;
            }
            if (open != null) {
                Matcher k = KEY_LINE.matcher(line);
                if (k.matches()) {
                    String key = norm(k.group(1));
                    open.keys().putIfAbsent(key, k.group(2).strip());
                    open.keyLines().putIfAbsent(key, i);
                    lastKey = key;
                    open = withEnd(open, i);
                } else if (!line.isBlank() && Character.isWhitespace(line.charAt(0)) && lastKey != null) {
                    open.keys().put(lastKey, (open.keys().get(lastKey) + " " + line.strip()).strip());
                    open = withEnd(open, i);
                } else if (!line.isBlank()) {
                    open = closeTask(open, tasks);
                    lastKey = null;
                }
            } else if (phaseTitle != null && tasks.isEmpty() && line.strip().regionMatches(true, 0, "Goal:", 0, 5)) {
                goal = line.strip().substring(5).strip();
            }
        }
    }

    /** Tasks are records; the end line moves while the block is read, so the open task is replaced in place. */
    private static Task withEnd(Task t, int end) {
        return new Task(t.id(), t.phase(), t.idPhase(), t.number(), t.title(), t.ticked(), t.keys(), t.keyLines(), t.line(), end);
    }

    private static Task closeTask(Task open, List<Task> into) {
        if (open != null) {
            into.add(open);
        }
        return null;
    }

    private void scanDeviationTable() {
        for (List<String> cells : tableRows("Deviations", "deviation")) {
            if (cells.get(0).isBlank()) {
                continue;
            }
            deviations.add(new DeviationRow(cells.get(0), cell(cells, 1), cell(cells, 2), splitList(cell(cells, 3))));
        }
    }

    private void scanDeferredTable() {
        for (List<String> cells : tableRows("Deferred and waived", "item")) {
            if (cells.get(0).isBlank()) {
                continue;
            }
            deferred.add(new DeferredRow(cells.get(0), cell(cells, 1), cell(cells, 2), cell(cells, 3)));
        }
    }

    private static String cell(List<String> cells, int i) {
        return i < cells.size() ? cells.get(i) : "";
    }

    private List<List<String>> tableRows(String section, String headerFirstCell) {
        List<List<String>> rows = new ArrayList<>();
        for (String line : sectionLines(section)) {
            String t = line.strip();
            if (!t.startsWith("|")) {
                continue;
            }
            String inner = t.substring(1);
            if (inner.endsWith("|")) {
                inner = inner.substring(0, inner.length() - 1);
            }
            List<String> cells = new ArrayList<>();
            for (String c : inner.split("\\|", -1)) {
                cells.add(c.strip());
            }
            if (cells.stream().allMatch(c -> SEPARATOR_CELL.matcher(c).matches())) {
                continue;
            }
            if (cells.get(0).equalsIgnoreCase(headerFirstCell)) {
                continue;
            }
            rows.add(cells);
        }
        return rows;
    }

    private void scanRevisionLog() {
        List<String> lines = sectionLines("Revision log");
        String id = null;
        String date = "";
        String kind = "";
        Map<String, String> keys = new LinkedHashMap<>();
        for (int i = 0; i <= lines.size(); i++) {
            String line = i < lines.size() ? lines.get(i) : null;
            Matcher h = line == null ? null : H3.matcher(line);
            if (line == null || h.matches()) {
                if (id != null) {
                    revisionLog.add(new LogEntry(id, date, kind, keys.getOrDefault("reason", ""),
                            keys.getOrDefault("asked by", ""), splitList(keys.getOrDefault("added", "")),
                            splitList(keys.getOrDefault("changed", "")), splitList(keys.getOrDefault("superseded", ""))));
                }
                id = null;
                keys = new LinkedHashMap<>();
                if (line != null) {
                    Matcher r = REV.matcher(h.group(1));
                    if (r.matches()) {
                        id = r.group(1);
                        date = r.group(2);
                        kind = r.group(3).strip();
                    }
                }
                continue;
            }
            Matcher k = KEY_LINE.matcher(line.startsWith("-") ? "  " + line : line);
            if (id != null && k.matches()) {
                keys.putIfAbsent(norm(k.group(1)), k.group(2).strip());
            }
        }
    }

    // ---- helpers ----

    /** A phase number of a {@code Needs} entry; 0 when it is too large to be one. */
    private static int phaseNumber(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static String norm(String key) {
        return key.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** Splits on commas outside braces and brackets; drops empty parts; {@code none} (any case) gives an empty list. */
    static List<String> splitList(String value) {
        List<String> parts = splitListKeepNone(value);
        if (parts.size() == 1 && parts.get(0).equalsIgnoreCase("none")) {
            return new ArrayList<>();
        }
        return parts;
    }

    static List<String> splitListKeepNone(String value) {
        List<String> out = new ArrayList<>();
        if (value == null) {
            return out;
        }
        int depth = 0;
        StringBuilder cur = new StringBuilder();
        for (char c : value.toCharArray()) {
            if (c == '{' || c == '[') {
                depth++;
            } else if ((c == '}' || c == ']') && depth > 0) {
                depth--;
            }
            if (c == ',' && depth == 0) {
                addPart(out, cur);
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        addPart(out, cur);
        return out;
    }

    private static void addPart(List<String> out, StringBuilder cur) {
        String s = cur.toString().strip();
        if (s.length() >= 2 && s.startsWith("`") && s.endsWith("`")) {
            s = s.substring(1, s.length() - 1).strip();
        }
        if (!s.isEmpty()) {
            out.add(s);
        }
    }

    /** The IDs of a list, without duplicates, in order. */
    static Set<String> ids(List<String> values) {
        return new LinkedHashSet<>(values);
    }

    int titleLine() {
        return titleLine;
    }
}
