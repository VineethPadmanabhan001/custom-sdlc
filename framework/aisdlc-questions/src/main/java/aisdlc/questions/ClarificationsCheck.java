package aisdlc.questions;

import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** {@code aisdlc check clarifications}, the stage 5 exit check. */
public final class ClarificationsCheck {

    /** One failure. {@code code} is stable text for tools; {@code item} is the item or ID it is about (may be empty). */
    public record Failure(String code, String item, String message) {
    }

    /** The codes that only warn (DD-28): the command shows them and still passes, and stage 5 goes on without an override. */
    public static final java.util.Set<String> WARNING_CODES = java.util.Set.of("knowledge-unlisted");

    /** The result: the failures; the check passes when there are none. */
    public record Result(List<Failure> failures) {
        /** The failures that only warn ({@link #WARNING_CODES}). */
        public List<Failure> warnings() {
            return failures.stream().filter(f -> WARNING_CODES.contains(f.code())).toList();
        }

        /** The failures that count. */
        public List<Failure> blocking() {
            return failures.stream().filter(f -> !WARNING_CODES.contains(f.code())).toList();
        }

        public boolean ok() {
            return failures.isEmpty();
        }

        public List<String> messages() {
            List<String> out = new ArrayList<>();
            for (Failure f : failures) {
                out.add(f.message());
            }
            return out;
        }
    }

    private static final Pattern FINDING = Pattern.compile("F-\\d+");
    private static final Pattern FR = Pattern.compile("FR-\\d+");
    private static final Pattern GQ = Pattern.compile("GQ-\\d+");
    private static final List<String> SIDES = List.of("contract", "design", "assumption");

    private ClarificationsCheck() {
    }

    /** Reads the feature's files and checks {@code clarifications.md}; the technical track from the files (no knowledge). */
    public static Result check(Path repoRoot, String feature) {
        return check(repoRoot, feature, TechnicalSources.read(repoRoot, feature));
    }

    /**
     * As {@link #check(Path, String)}, with the technical track given (slice 2, DD-27). The TR checks run only when the
     * feature has a technical source, so a feature without one is checked exactly as before.
     */
    public static Result check(Path repoRoot, String feature, TechnicalSources technical) {
        Paths paths = new Paths(repoRoot);
        Path file = paths.clarificationsMd(feature);
        if (!Files.isRegularFile(file)) {
            List<Failure> out = new ArrayList<>();
            out.add(new Failure("missing-file", "clarifications.md", "clarifications.md does not exist in the feature folder"));
            out.addAll(staleItems(paths, feature));
            return new Result(out);
        }
        Result r = check(TextFiles.read(file), openFindingIds(paths.findingsJson(feature)),
                designRequirementIds(paths.chunksDir(feature)));
        if (technical.any()) {
            List<Failure> all = new ArrayList<>(r.failures());
            all.addAll(technical(ClarificationsDoc.parse(TextFiles.read(file)), technical));
            r = new Result(all);
        }
        List<Failure> stale = staleItems(paths, feature);
        if (stale.isEmpty()) {
            return r;
        }
        List<Failure> all = new ArrayList<>(r.failures());
        all.addAll(stale);
        return new Result(all);
    }

    /**
     * After a re-ingest (A13): a finding still marked stale, and a blocking question marked stale, fail the check. The
     * contract check runs again to settle a stale finding; the griller sets a stale question's status again.
     */
    static List<Failure> staleItems(Paths paths, String feature) {
        List<Failure> out = new ArrayList<>();
        for (String f : staleFindingIds(paths.findingsJson(feature))) {
            out.add(new Failure("finding-stale", f, "finding " + f + " is stale: its design chunk changed after a re-ingest, "
                    + "and the contract check has not run on it again"));
        }
        Path questions = paths.questionsJson(feature);
        if (Files.isRegularFile(questions)) {
            for (JsonNode q : Json.readTree(questions).path("questions")) {
                if (q.path("blocking").asBoolean(false) && Question.STALE.equals(q.path("status").asText())) {
                    String id = q.path("id").asText();
                    out.add(new Failure("question-stale", id, "blocking question " + id + " is stale: its design chunk or "
                            + "finding changed after a re-ingest; the griller sets its status again"));
                }
            }
        }
        return out;
    }

    /** IDs of findings whose status is {@code stale}; empty when there is no findings.json. */
    public static Set<String> staleFindingIds(Path findingsJson) {
        Set<String> ids = new LinkedHashSet<>();
        if (!Files.isRegularFile(findingsJson)) {
            return ids;
        }
        for (JsonNode f : Json.readTree(findingsJson).path("findings")) {
            if ("stale".equals(f.path("status").asText()) && !f.path("id").asText().isEmpty()) {
                ids.add(f.path("id").asText());
            }
        }
        return ids;
    }

    /** The check on given text and IDs (used by tests and by callers that already hold them). */
    public static Result check(String markdown, Set<String> openFindings, Set<String> designRequirementIds) {
        ClarificationsDoc doc = ClarificationsDoc.parse(markdown);
        List<Failure> out = new ArrayList<>();

        for (String s : ClarificationsDoc.SECTIONS) {
            if (!doc.sections().contains(s)) {
                out.add(new Failure("missing-section", s, "the section '## " + s + "' is missing"));
            }
        }

        Set<String> referenced = new LinkedHashSet<>();
        for (ClarificationsDoc.Item item : doc.items()) {
            if (item.title().toUpperCase().startsWith("EXAMPLE")) {
                out.add(new Failure("example-left", item.id(), item.id() + " is still the template's example; replace or remove it"));
            }
            Matcher m = FINDING.matcher(item.key("Findings"));
            while (m.find()) {
                referenced.add(m.group());
            }
            switch (item.kind()) {
                case 'D' -> deviation(item, out);
                case 'A' -> assumption(item, out);
                default -> { }
            }
        }

        for (String f : openFindings) {
            if (!referenced.contains(f)) {
                out.add(new Failure("finding-unreferenced", f, "open finding " + f
                        + " is not named by any item (put it under Findings in a clarification, deviation or assumption)"));
            }
        }

        Set<String> listed = new LinkedHashSet<>();
        for (ClarificationsDoc.Requirement r : doc.requirements()) {
            listed.add(r.id());
            if (r.text().toUpperCase().startsWith("EXAMPLE")) {
                out.add(new Failure("example-left", r.id(), r.id() + " in Requirements is still the template's example"));
            }
        }
        for (String fr : designRequirementIds) {
            if (!listed.contains(fr)) {
                out.add(new Failure("requirement-missing", fr, "requirement " + fr + " from the design is missing from '## Requirements'"));
            }
        }
        return new Result(out);
    }

    private static final List<String> TR_STATUSES = List.of("agreed", "assumption", "open");
    private static final Pattern NOTE = Pattern.compile("DN-\\d{3,}");
    private static final Pattern SOURCE_CHUNK = Pattern.compile("\\b([a-z0-9][a-z0-9-]*)/[a-z0-9][a-z0-9-]*\\b");

    /**
     * The technical requirements (DD-27, slice 2 spec 6.4): the section; each TR's source, status and answerer; every
     * active note traced to a TR (a withdrawn note is the developer's rejection, O-106); no TR resting on a withdrawn
     * note or a removed source; and every skill the jar matched listed under {@code ## Knowledge applied} (DD-28).
     */
    public static List<Failure> technical(ClarificationsDoc doc, TechnicalSources t) {
        List<Failure> out = new ArrayList<>();
        if (!doc.sections().contains(ClarificationsDoc.TECHNICAL)) {
            out.add(new Failure("missing-section", ClarificationsDoc.TECHNICAL, "the section '## "
                    + ClarificationsDoc.TECHNICAL + "' is missing; the feature has technical sources"));
        }
        Set<String> cited = new LinkedHashSet<>();
        for (ClarificationsDoc.Item tr : doc.technical()) {
            String id = tr.id();
            if (tr.title().toUpperCase().startsWith("EXAMPLE")) {
                out.add(new Failure("example-left", id, id + " is still the template's example; replace or remove it"));
            }
            String source = tr.key("Source");
            if (source.isBlank()) {
                out.add(new Failure("tr-source", id, "technical requirement " + id + " has no Source (a note, a source's "
                        + "chunk, a skill or a dependency)"));
            }
            String status = tr.key("Status").toLowerCase();
            if (!TR_STATUSES.contains(status)) {
                out.add(new Failure("tr-status", id, "technical requirement " + id
                        + (status.isEmpty() ? " has no Status" : " has Status '" + tr.key("Status") + "'")
                        + "; it must be agreed, assumption or open"));
            } else if (!"agreed".equals(status) && !Question.ANSWERERS.contains(tr.key("Answerer").toLowerCase())) {
                out.add(new Failure("tr-answerer", id, "technical requirement " + id + " is " + status
                        + " but names no Answerer (" + String.join(", ", Question.ANSWERERS) + ")"));
            }
            Matcher n = NOTE.matcher(source);
            while (n.find()) {
                cited.add(n.group());
                if (t.withdrawnNotes().contains(n.group())) {
                    out.add(new Failure("tr-stale", id, "technical requirement " + id + " rests on note " + n.group()
                            + ", which was withdrawn"));
                }
            }
            Matcher c = SOURCE_CHUNK.matcher(source);
            while (c.find()) {
                if (!t.sources().containsKey(c.group(1)) && !source.contains("dependency") ) {
                    out.add(new Failure("tr-stale", id, "technical requirement " + id + " rests on source '" + c.group(1)
                            + "', which the feature no longer has"));
                }
            }
        }
        for (String note : t.activeNotes()) {
            if (!cited.contains(note)) {
                out.add(new Failure("note-untraced", note, "note " + note + " is traced to no technical requirement (name "
                        + "it in a TR's Source, or the developer withdraws it)"));
            }
        }
        if (!t.knowledge().isEmpty()) {
            Set<String> listed = new LinkedHashSet<>(doc.knowledgeApplied());
            for (String skill : t.knowledge()) {
                if (!listed.contains(skill)) {
                    out.add(new Failure("knowledge-unlisted", skill, "skill " + skill + " matched the feature but is not "
                            + "listed under '## " + ClarificationsDoc.KNOWLEDGE + "'"));
                }
            }
        }
        return out;
    }

    private static void deviation(ClarificationsDoc.Item item, List<Failure> out) {
        if (isBlank(item.key("Owner"))) {
            out.add(new Failure("deviation-owner", item.id(), "deviation " + item.id() + " has no Owner"));
        }
        String side = item.key("Side").toLowerCase();
        if (!SIDES.contains(side)) {
            out.add(new Failure("deviation-side", item.id(), "deviation " + item.id()
                    + (side.isEmpty() ? " has no Side" : " has Side '" + item.key("Side") + "'")
                    + "; it must be contract, design or assumption"));
        }
    }

    private static void assumption(ClarificationsDoc.Item item, List<Failure> out) {
        if (!GQ.matcher(item.key("Question")).find()) {
            out.add(new Failure("assumption-question", item.id(), "assumption " + item.id()
                    + " has no Question (a GQ ID)"));
        }
        String stakes = item.key("Stakes").toLowerCase();
        if (!Question.STAKES.contains(stakes)) {
            out.add(new Failure("assumption-stakes", item.id(), "assumption " + item.id()
                    + (stakes.isEmpty() ? " has no Stakes" : " has Stakes '" + item.key("Stakes") + "'")
                    + "; it must be high, medium or low"));
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** IDs of findings whose status is {@code open}; empty when there is no findings.json. */
    static Set<String> openFindingIds(Path findingsJson) {
        Set<String> ids = new LinkedHashSet<>();
        if (!Files.isRegularFile(findingsJson)) {
            return ids;
        }
        JsonNode root = Json.readTree(findingsJson);
        for (JsonNode f : root.path("findings")) {
            if ("open".equals(f.path("status").asText("open")) && !f.path("id").asText().isEmpty()) {
                ids.add(f.path("id").asText());
            }
        }
        return ids;
    }

    /** Every {@code FR-nn} found in the ingested chunk files, sorted by number. */
    static Set<String> designRequirementIds(Path chunksDir) {
        Set<String> ids = new LinkedHashSet<>();
        if (!Files.isDirectory(chunksDir)) {
            return ids;
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.list(chunksDir)) {
            s.filter(p -> p.getFileName().toString().endsWith(".md")).sorted().forEach(files::add);
        } catch (IOException e) {
            throw aisdlc.core.AisdlcException.internal("cannot list " + chunksDir + ": " + e.getMessage(), e);
        }
        List<String> found = new ArrayList<>();
        for (Path p : files) {
            Matcher m = FR.matcher(TextFiles.read(p));
            while (m.find()) {
                found.add(m.group());
            }
        }
        found.sort((a, b) -> Integer.compare(Integer.parseInt(a.substring(3)), Integer.parseInt(b.substring(3))));
        ids.addAll(found);
        return ids;
    }
}
