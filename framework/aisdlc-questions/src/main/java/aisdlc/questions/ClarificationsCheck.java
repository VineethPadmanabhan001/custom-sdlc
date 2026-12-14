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

    /** The result: the failures; the check passes when there are none. */
    public record Result(List<Failure> failures) {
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

    /** Reads the feature's files and checks {@code clarifications.md}. */
    public static Result check(Path repoRoot, String feature) {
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
