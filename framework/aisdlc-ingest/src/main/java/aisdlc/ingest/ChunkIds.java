package aisdlc.ingest;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Chunk IDs (DD-12): the heading text without its number, lower case, {@code [a-z0-9-]}, at most 60 characters. */
public final class ChunkIds {

    public static final int MAX_LENGTH = 60;
    public static final String PREAMBLE = "preamble";

    private static final Pattern NUMBER_PREFIX = Pattern.compile("^\\d{1,2}(\\.\\d{1,2})*[.)]?\\s+");

    private ChunkIds() {
    }

    /** {@code 5.2 Status derivation} gives {@code Status derivation}. */
    public static String withoutNumber(String heading) {
        return NUMBER_PREFIX.matcher(heading.strip()).replaceFirst("");
    }

    /** The ID a heading gives on its own: {@code 5.2 Status derivation} gives {@code status-derivation}. */
    public static String slug(String heading) {
        String text = Normalizer.normalize(withoutNumber(heading), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String s = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return s.isEmpty() ? "section" : cap(s);
    }

    /** Cuts to 60 characters, not ending in a hyphen. */
    static String cap(String id) {
        String s = id.length() > MAX_LENGTH ? id.substring(0, MAX_LENGTH) : id;
        return s.replaceAll("-+$", "");
    }

    /**
     * An ID for {@code base} that is not in {@code taken}: first {@code base} itself, then the parent's ID as a prefix
     * (the rule for a heading used twice), then a numeric suffix.
     */
    static String unique(String base, String parentId, Set<String> taken) {
        if (!taken.contains(base)) {
            return base;
        }
        String candidate = parentId == null ? base : cap(parentId + "-" + base);
        if (!taken.contains(candidate)) {
            return candidate;
        }
        for (int k = 2; ; k++) {
            String suffix = "-" + k;
            String c = cap(candidate.length() + suffix.length() > MAX_LENGTH
                    ? candidate.substring(0, MAX_LENGTH - suffix.length()) : candidate) + suffix;
            if (!taken.contains(c)) {
                return c;
            }
        }
    }

    /** True for a valid chunk ID. */
    public static boolean isValid(String id) {
        return id != null && id.length() <= MAX_LENGTH && id.matches("[a-z0-9]+(-[a-z0-9]+)*");
    }
}
