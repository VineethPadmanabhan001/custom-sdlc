package aisdlc.evals;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.questions.Question;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The answer key of the technical track (slice 2, DD-27; design section 14.3, "Evals"): the seeded technical issues, each
 * with the answerer it should go to and whether only a microskill's {@code Questions} can surface it, and the questions
 * the inputs already answer (asking one of them is a false alarm). The match rules have the format of {@link AnswerKey}'s.
 * A key of this kind says {@code track: technical}; the functional key does not, and each loader refuses the other kind.
 */
public final class TechnicalKey {

    /** The value of the key's {@code track} field. */
    public static final String TRACK = "technical";

    private static final Pattern ISSUE_ID = Pattern.compile("T\\d{1,3}");
    private static final Pattern ANSWERED_ID = Pattern.compile("A\\d{1,3}");
    private static final Pattern NOTE_ID = Pattern.compile("DN-\\d{3,}");
    private static final Pattern SKILL_ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*\\.[a-z0-9]+(-[a-z0-9]+)*");

    /**
     * A seeded technical issue.
     *
     * @param chunks        the chunks it rests on: the design's IDs and {@code <source>/<slug>} of an extra document
     * @param notes         the developer notes it rests on ({@code DN-001}...)
     * @param skill         the microskill it rests on ({@code security.token-service}), or null
     * @param answerers     who should answer it, the first being the one expected most; never empty
     * @param knowledgeOnly true when only a microskill's {@code Questions} can surface it, so a run without the knowledge
     *                      (the baseline) is expected to miss it
     */
    public record Issue(String id, String title, String category, List<String> chunks, List<String> notes, String skill,
                        List<String> answerers, boolean knowledgeOnly, List<AnswerKey.Group> groups) {
        /** True when the text hits at least one term of every group. */
        public boolean matches(String normalizedText) {
            return AnswerKey.matchesAll(groups, normalizedText);
        }
    }

    /**
     * A question the inputs already answer. A technical question that matches one, and no issue, is a false alarm: the
     * griller should have recorded the answer as an agreed technical requirement instead of asking (design section 14.3).
     *
     * @param skill      the microskill whose question it is, or null when it is not a skill's
     * @param answeredBy the chunks or notes that answer it
     */
    public record Answered(String id, String title, String skill, List<String> answeredBy, List<AnswerKey.Group> groups) {
        public boolean matches(String normalizedText) {
            return AnswerKey.matchesAll(groups, normalizedText);
        }
    }

    private final String sample;
    private final List<Issue> issues;
    private final List<Answered> answered;

    TechnicalKey(String sample, List<Issue> issues, List<Answered> answered) {
        this.sample = sample;
        this.issues = List.copyOf(issues);
        this.answered = List.copyOf(answered);
    }

    public String sample() {
        return sample;
    }

    public List<Issue> issues() {
        return issues;
    }

    public List<Answered> answered() {
        return answered;
    }

    public static TechnicalKey load(Path file) {
        if (!Files.isRegularFile(file)) {
            throw AisdlcException.usage("technical answer key not found: " + file);
        }
        return parse(Json.readYamlTree(file), file.toString());
    }

    static TechnicalKey parse(JsonNode root, String where) {
        if (!TRACK.equals(root.path("track").asText(""))) {
            throw AisdlcException.usage(where + " is not a key of the technical track (it has no \"track: technical\"); "
                    + "give the functional key with --key");
        }
        List<Issue> issues = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode n : AnswerKey.array(root, "issues", where)) {
            String id = n.path("id").asText("");
            if (!ISSUE_ID.matcher(id).matches() || !seen.add(id)) {
                throw AisdlcException.usage(where + ": technical issue id missing, repeated or not T<n>: " + n.path("id"));
            }
            String w = where + " issue " + id;
            List<AnswerKey.Group> groups = AnswerKey.groups(AnswerKey.array(n, "match", w), w);
            if (groups.isEmpty()) {
                throw AisdlcException.usage(where + ": issue " + id + " has no match rules");
            }
            List<String> notes = strings(n.path("notes"));
            for (String note : notes) {
                if (!NOTE_ID.matcher(note).matches()) {
                    throw AisdlcException.usage(w + ": not a note ID: " + note);
                }
            }
            String skill = skill(n, w);
            boolean knowledgeOnly = n.path("knowledgeOnly").asBoolean(false);
            if (knowledgeOnly && skill == null) {
                throw AisdlcException.usage(w + ": a knowledge-only issue must name the skill it rests on");
            }
            List<String> chunks = strings(n.path("chunks"));
            if (chunks.isEmpty() && notes.isEmpty() && skill == null) {
                throw AisdlcException.usage(w + ": an issue must rest on a chunk, a note or a skill");
            }
            issues.add(new Issue(id, AnswerKey.text(n, "title"), AnswerKey.text(n, "category"), chunks, notes, skill,
                    answerers(n.path("answerer"), w), knowledgeOnly, groups));
        }
        if (issues.isEmpty()) {
            throw AisdlcException.usage(where + ": a technical key needs at least one issue");
        }
        List<Answered> answered = new ArrayList<>();
        JsonNode list = root.path("alreadyAnswered");
        if (!list.isMissingNode() && !list.isNull()) {
            for (JsonNode n : AnswerKey.array(root, "alreadyAnswered", where)) {
                String id = n.path("id").asText("");
                if (!ANSWERED_ID.matcher(id).matches() || !seen.add(id)) {
                    throw AisdlcException.usage(where + ": already-answered id missing, repeated or not A<n>: " + n.path("id"));
                }
                String w = where + " already-answered " + id;
                List<AnswerKey.Group> groups = AnswerKey.groups(AnswerKey.array(n, "match", w), w);
                if (groups.isEmpty()) {
                    throw AisdlcException.usage(w + " has no match rules");
                }
                List<String> by = strings(n.path("answeredBy"));
                if (by.isEmpty()) {
                    throw AisdlcException.usage(w + ": \"answeredBy\" must name the chunk or note that answers it");
                }
                answered.add(new Answered(id, AnswerKey.text(n, "title"), skill(n, w), by, groups));
            }
        }
        return new TechnicalKey(root.path("sample").asText(""), issues, answered);
    }

    private static String skill(JsonNode n, String where) {
        String s = n.path("skill").asText("").strip();
        if (s.isEmpty()) {
            return null;
        }
        if (!SKILL_ID.matcher(s).matches()) {
            throw AisdlcException.usage(where + ": not a microskill ID (<domain>.<topic>): " + s);
        }
        return s;
    }

    /** {@code answerer}: one answerer, or a list with the most expected first. */
    private static List<String> answerers(JsonNode n, String where) {
        List<String> out = n.isArray() ? strings(n) : n.asText("").isBlank() ? List.of() : List.of(n.asText().strip());
        if (out.isEmpty()) {
            throw AisdlcException.usage(where + ": \"answerer\" is missing");
        }
        for (String a : out) {
            if (!Question.ANSWERERS.contains(a)) {
                throw AisdlcException.usage(where + ": unknown answerer " + a + " (one of " + Question.ANSWERERS + ")");
            }
        }
        return List.copyOf(out);
    }

    private static List<String> strings(JsonNode n) {
        List<String> out = new ArrayList<>();
        if (n.isArray()) {
            n.forEach(x -> {
                String s = x.asText("").strip();
                if (!s.isEmpty()) {
                    out.add(s);
                }
            });
        }
        return out;
    }
}
