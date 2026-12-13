package aisdlc.evals.sdk;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.evals.AnswerKey;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The developer's scripted answers for the several-rounds eval ({@code --answers}; slice 1c 12.1, 12.2). A file such as
 * {@code evals/grill/answers-1.yaml}:
 *
 * <pre>
 * schema: 1
 * answers:
 *   - issue: 4                  # an issue (or deviation, C1) of the answer key: its rules and its chunks find the question
 *     answer: "Omit the field."
 *   - chunks: [api-flow]        # or the entry's own rules ("match" is a list of term groups, as in the key)
 *     match: [['5xx', 'time-out']]
 *     accept: true              # the recommended answer
 * </pre>
 *
 * <p><b>How a question finds its entry</b> (the key's rules for the issue: key terms and chunk IDs):
 * <ol>
 *   <li>An entry matches by <b>terms</b> when its rules (the issue's groups from the key, or its own {@code match}) match the
 *       question's text ({@code question} plus {@code why}, as the grader reads it): the first such entry wins.</li>
 *   <li>Otherwise an entry matches by <b>chunk</b> when one of its chunks (the issue's, or its own {@code chunks}) is in the
 *       question's {@code refs.chunks}. A chunk is often shared by several issues, so this counts only when exactly one entry
 *       matches that way.</li>
 *   <li>Otherwise there is no entry, and the caller falls back to the recommended answer.</li>
 * </ol>
 */
public final class ScriptedAnswers {

    /** How an entry matched a question. */
    public enum How { TERMS, CHUNK }

    /**
     * One entry.
     *
     * @param label  {@code issue 4}, {@code deviation C1} or {@code entry 3}: what the log says
     * @param chunks the chunks that point at it
     * @param groups the term rules; empty when the entry has none
     * @param answer the developer's words; null with {@code accept}
     * @param accept true to accept the recommended answer
     */
    public record Entry(String label, List<String> chunks, List<AnswerKey.Group> groups, String answer, boolean accept) {
    }

    /** The entry a question found, and how. */
    public record Match(Entry entry, How how) {
    }

    private final List<Entry> entries;

    ScriptedAnswers(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    /** No scripted answers: every question gets its recommended answer. */
    public static ScriptedAnswers none() {
        return new ScriptedAnswers(List.of());
    }

    public List<Entry> entries() {
        return entries;
    }

    /**
     * Reads the file.
     *
     * @param key the answer key, for entries that name an {@code issue}; may be null when no entry does
     * @throws AisdlcException (usage) for a file that is missing or wrong
     */
    public static ScriptedAnswers load(Path file, AnswerKey key) {
        if (!Files.isRegularFile(file)) {
            throw AisdlcException.usage("answers file not found: " + file);
        }
        return parse(Json.readYamlTree(file), key, file.toString());
    }

    public static ScriptedAnswers parse(JsonNode root, AnswerKey key, String where) {
        JsonNode list = root.path("answers");
        if (!list.isArray()) {
            throw AisdlcException.usage(where + ": \"answers\" must be a list");
        }
        List<Entry> out = new ArrayList<>();
        int n = 0;
        for (JsonNode e : list) {
            n++;
            String at = where + " entry " + n;
            List<String> chunks = new ArrayList<>();
            List<AnswerKey.Group> groups = new ArrayList<>();
            String label = "entry " + n;
            String issue = e.path("issue").asText("").strip();
            if (!issue.isEmpty()) {
                if (key == null) {
                    throw AisdlcException.usage(at + " names issue " + issue + ": give the answer key (--key) so its rules can be used");
                }
                label = addIssue(issue, key, chunks, groups, at);
            }
            for (JsonNode c : e.path("chunks")) {
                chunks.add(c.asText());
            }
            JsonNode match = e.path("match");
            if (!match.isMissingNode() && !match.isNull()) {
                if (!match.isArray()) {
                    throw AisdlcException.usage(at + ": \"match\" must be a list of term groups");
                }
                for (JsonNode g : match) {
                    List<String> terms = new ArrayList<>();
                    for (JsonNode t : g.isArray() ? g : List.of(g)) {
                        terms.add(t.asText());
                    }
                    if (terms.isEmpty()) {
                        throw AisdlcException.usage(at + " has an empty term group");
                    }
                    groups.add(AnswerKey.group(terms, at));
                }
            }
            if (groups.isEmpty() && chunks.isEmpty()) {
                throw AisdlcException.usage(at + " says nothing about which question it answers (give issue, match or chunks)");
            }
            boolean accept = e.path("accept").asBoolean(false);
            String answer = e.path("answer").asText("").strip();
            if (accept == !answer.isEmpty()) {
                throw AisdlcException.usage(at + " needs exactly one of \"answer\" (the developer's words) and \"accept: true\"");
            }
            out.add(new Entry(label, chunks, groups, accept ? null : answer, accept));
        }
        return new ScriptedAnswers(out);
    }

    private static String addIssue(String issue, AnswerKey key, List<String> chunks, List<AnswerKey.Group> groups, String at) {
        for (AnswerKey.Issue i : key.issues()) {
            if (String.valueOf(i.id()).equals(issue)) {
                chunks.addAll(i.chunks());
                groups.addAll(i.groups());
                return "issue " + i.id();
            }
        }
        for (AnswerKey.Deviation d : key.deviations()) {
            if (d.id().equalsIgnoreCase(issue)) {
                groups.addAll(d.groups());
                return "deviation " + d.id();
            }
        }
        throw AisdlcException.usage(at + ": the answer key has no issue or deviation '" + issue + "'");
    }

    /**
     * Finds the entry for a question.
     *
     * @param matchText the question's text as the grader reads it (question and why)
     * @param chunks    the question's {@code refs.chunks}; may be empty
     */
    public Optional<Match> find(String matchText, Collection<String> chunks) {
        String text = AnswerKey.normalize(matchText);
        for (Entry e : entries) {
            if (AnswerKey.matchesAll(e.groups(), text)) {
                return Optional.of(new Match(e, How.TERMS));
            }
        }
        Entry only = null;
        int found = 0;
        for (Entry e : entries) {
            if (chunks != null && e.chunks().stream().anyMatch(chunks::contains)) {
                only = e;
                found++;
            }
        }
        return found == 1 ? Optional.of(new Match(only, How.CHUNK)) : Optional.empty();
    }
}
