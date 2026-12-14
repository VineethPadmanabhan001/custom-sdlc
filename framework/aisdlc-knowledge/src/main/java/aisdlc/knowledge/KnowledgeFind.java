package aisdlc.knowledge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * {@code aisdlc knowledge find}: a plain word search over each skill's ID, description and aliases (design section
 * 14.4.3). No model and no embeddings.
 *
 * <p>The words of the query and of each field are cut at anything that is not a letter or a digit, without case. A
 * query word matches a field word that it equals or starts ({@code time} matches {@code timeouts}). Every query word must
 * match somewhere; a few small words ({@link #SMALL_WORDS}) are dropped from the query first. The skills are ranked by
 * the number of field words their query words match, then by ID; at most {@code max} are given.
 */
public final class KnowledgeFind {

    /** The number of cards {@code find} gives by default. */
    public static final int DEFAULT_MAX = 10;

    /** Words dropped from a query, because nearly every description has them. */
    public static final Set<String> SMALL_WORDS = Set.of("a", "an", "and", "the", "to", "of", "for", "in", "on", "or",
            "with", "by", "at", "is", "how");

    /** One result: the skill, the count that ranked it, and its card. */
    public record Found(Catalogue.Entry skill, int matches, SectionCutter.Card card) { }

    private KnowledgeFind() {
    }

    /** The best matches for the words, at most {@link #DEFAULT_MAX}. */
    public static List<Found> find(Catalogue catalogue, String words) {
        return find(catalogue, words, DEFAULT_MAX);
    }

    /** The best matches for the words (one text, cut at spaces), at most {@code max}. */
    public static List<Found> find(Catalogue catalogue, String words, int max) {
        return find(catalogue, words == null ? List.of() : List.of(words.split("\\s+")), max);
    }

    /** The best matches for the words, at most {@code max}. No word left after the small words gives no result. */
    public static List<Found> find(Catalogue catalogue, List<String> words, int max) {
        List<String> query = new ArrayList<>();
        for (String w : words) {
            for (String part : tokens(w)) {
                if (!SMALL_WORDS.contains(part) && !query.contains(part)) {
                    query.add(part);
                }
            }
        }
        if (query.isEmpty() || max <= 0) {
            return List.of();
        }
        record Scored(Catalogue.Entry entry, int matches) { }
        List<Scored> scored = new ArrayList<>();
        for (Catalogue.Entry e : catalogue.skills()) {
            List<String> fieldWords = new ArrayList<>(tokens(e.id()));
            fieldWords.addAll(tokens(e.description()));
            for (String alias : e.aliases()) {
                fieldWords.addAll(tokens(alias));
            }
            int total = 0;
            boolean all = true;
            for (String q : query) {
                int n = (int) fieldWords.stream().filter(f -> f.startsWith(q)).count();
                if (n == 0) {
                    all = false;
                    break;
                }
                total += n;
            }
            if (all) {
                scored.add(new Scored(e, total));
            }
        }
        scored.sort(Comparator.comparingInt(Scored::matches).reversed().thenComparing(s -> s.entry().id()));
        return scored.stream().limit(max).map(s -> new Found(s.entry(), s.matches(), SectionCutter.card(s.entry()))).toList();
    }

    static List<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")).filter(t -> !t.isEmpty()).toList();
    }
}
