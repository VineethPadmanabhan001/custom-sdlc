package aisdlc.evals;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** The answer key: seeded issues with their match rules, and the deviations from the contract. */
public final class AnswerKey {

    /** One group of terms: a question must hit at least one term of every group of an issue or deviation. */
    public record Group(List<String> terms, List<Pattern> patterns) {
        boolean hits(String text) {
            for (Pattern p : patterns) {
                if (p.matcher(text).find()) {
                    return true;
                }
            }
            return false;
        }
    }

    /** True when the text hits at least one term of every group (false for no groups at all). */
    public static boolean matchesAll(List<Group> groups, String normalizedText) {
        if (groups.isEmpty()) {
            return false;
        }
        for (Group g : groups) {
            if (!g.hits(normalizedText)) {
                return false;
            }
        }
        return true;
    }

    public record Issue(int id, String title, String category, List<String> chunks, List<Group> groups) {
        /** True when the text hits at least one term of every group. */
        public boolean matches(String normalizedText) {
            return matchesAll(groups, normalizedText);
        }
    }

    /** One thing a finding must show: its kind, and a text that appears in its row key, pointer or message. */
    public record Expect(String kind, String contains) {
    }

    /**
     * A deviation between design and contract. {@code groups} are the optional match rules (same format and meaning as
     * an issue's); with none, a question can only be tied to the deviation through the findings it references.
     */
    public record Deviation(String id, String title, List<Expect> expect, List<Group> groups) {
        /** True when the text hits at least one term of every group; always false when the deviation has no rules. */
        public boolean matches(String normalizedText) {
            return matchesAll(groups, normalizedText);
        }
    }

    private final String sample;
    private final List<Issue> issues;
    private final List<Deviation> deviations;

    AnswerKey(String sample, List<Issue> issues, List<Deviation> deviations) {
        this.sample = sample;
        this.issues = List.copyOf(issues);
        this.deviations = List.copyOf(deviations);
    }

    public String sample() {
        return sample;
    }

    public List<Issue> issues() {
        return issues;
    }

    public List<Deviation> deviations() {
        return deviations;
    }

    public static AnswerKey load(Path file) {
        if (!Files.isRegularFile(file)) {
            throw AisdlcException.usage("answer key not found: " + file);
        }
        return parse(Json.readYamlTree(file), file.toString());
    }

    static AnswerKey parse(JsonNode root, String where) {
        if (TechnicalKey.TRACK.equals(root.path("track").asText(""))) {
            throw AisdlcException.usage(where + " is a key of the technical track; give it with --technical-key, and the "
                    + "functional key (answer-key.yaml or answer-key-2.yaml) with --key");
        }
        List<Issue> issues = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (JsonNode n : array(root, "issues", where)) {
            int id = n.path("id").asInt(-1);
            if (id < 1 || !seen.add(id)) {
                throw AisdlcException.usage(where + ": issue id missing or repeated: " + n.path("id"));
            }
            List<Group> groups = groups(array(n, "match", where + " issue " + id), where + " issue " + id);
            if (groups.isEmpty()) {
                throw AisdlcException.usage(where + ": issue " + id + " has no match rules");
            }
            List<String> chunks = new ArrayList<>();
            n.path("chunks").forEach(c -> chunks.add(c.asText()));
            issues.add(new Issue(id, text(n, "title"), text(n, "category"), chunks, groups));
        }
        List<Deviation> deviations = new ArrayList<>();
        for (JsonNode n : array(root, "deviations", where)) {
            List<Expect> expect = new ArrayList<>();
            for (JsonNode e : n.path("expect")) {
                expect.add(new Expect(text(e, "kind"), text(e, "contains")));
            }
            if (expect.isEmpty()) {
                throw AisdlcException.usage(where + ": deviation " + n.path("id").asText() + " expects nothing");
            }
            String devWhere = where + " deviation " + n.path("id").asText();
            List<Group> devGroups = n.has("match") ? groups(array(n, "match", devWhere), devWhere) : List.of();
            deviations.add(new Deviation(text(n, "id"), text(n, "title"), expect, devGroups));
        }
        return new AnswerKey(root.path("sample").asText(""), issues, deviations);
    }

    /** Reads a "match" list: a list of term groups. */
    static List<Group> groups(JsonNode match, String where) {
        List<Group> groups = new ArrayList<>();
        for (JsonNode g : match) {
            List<String> terms = new ArrayList<>();
            List<Pattern> patterns = new ArrayList<>();
            for (JsonNode t : g) {
                String term = t.asText();
                terms.add(term);
                patterns.add(compile(term, where));
            }
            if (terms.isEmpty()) {
                throw AisdlcException.usage(where + " has an empty term group");
            }
            groups.add(new Group(terms, patterns));
        }
        return groups;
    }

    static JsonNode array(JsonNode parent, String name, String where) {
        JsonNode n = parent.path(name);
        if (!n.isArray()) {
            throw AisdlcException.usage(where + ": \"" + name + "\" must be a list");
        }
        return n;
    }

    static String text(JsonNode n, String name) {
        String s = n.path(name).asText("");
        if (s.isBlank()) {
            throw AisdlcException.usage("answer key: \"" + name + "\" is missing in " + n);
        }
        return s;
    }

    private static final String SEP = "[\\s\\-_]+";

    /** One group from its terms, in the key's syntax; {@code where} names the file for a bad term. */
    public static Group group(List<String> terms, String where) {
        List<Pattern> patterns = new ArrayList<>();
        for (String t : terms) {
            patterns.add(compile(t, where));
        }
        return new Group(List.copyOf(terms), patterns);
    }

    /** Compiles one term (see the header of answer-key.yaml for the three forms). */
    static Pattern compile(String term, String where) {
        try {
            if (term.startsWith("re:")) {
                return Pattern.compile(term.substring(3), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            }
            boolean caseSensitive = term.startsWith("cs:");
            String plain = caseSensitive ? term.substring(3) : term;
            String[] tokens = plain.trim().split("[\\s\\-_]+");
            StringBuilder sb = new StringBuilder("(?<![\\p{L}\\p{N}])");
            for (int i = 0; i < tokens.length; i++) {
                if (i > 0) {
                    sb.append(SEP);
                }
                sb.append(Pattern.quote(tokens[i]));
            }
            return Pattern.compile(sb.toString(), caseSensitive ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException e) {
            throw AisdlcException.usage(where + ": bad term \"" + term + "\": " + e.getDescription());
        }
    }

    /** Straightens quotes and dashes and collapses odd spaces, so terms written in ASCII hit. */
    public static String normalize(String s) {
        if (s == null) {
            return "";
        }
        return s.replace('‘', '\'').replace('’', '\'').replace('“', '"').replace('”', '"')
                .replace(' ', ' ').replace('‐', '-').replace('‑', '-').replace('–', '-')
                .replace('—', '-');
    }
}
