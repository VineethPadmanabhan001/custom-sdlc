package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Names of extra sources (O-99): {@code [a-z0-9][a-z0-9-]*}, at most 40 characters. The name is the source's folder
 * under {@code inputs/} and the first part of its chunk IDs ({@code <name>/<slug>}). {@code design} is reserved.
 */
public final class InputNames {

    /** The most characters in a name. */
    public static final int MAX_LENGTH = 40;
    /** The name no extra source may have: the design's chunk IDs carry no prefix. */
    public static final String RESERVED = "design";
    /** The name given when a file name has no letter or digit. */
    public static final String FALLBACK = "source";

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]*");

    private InputNames() {
    }

    /** True for a name that matches the rule and is not {@code design}. */
    public static boolean isValid(String name) {
        return name != null && name.length() <= MAX_LENGTH && NAME.matcher(name).matches() && !RESERVED.equals(name);
    }

    /** Returns the name of {@code --name} when valid, else exit 2 naming the rule. */
    public static String require(String name) {
        if (name == null || name.isBlank()) {
            throw AisdlcException.usage("--name needs a value: lower-case letters, digits and hyphens, at most "
                    + MAX_LENGTH + " characters");
        }
        if (RESERVED.equals(name)) {
            throw AisdlcException.usage("'design' is reserved for the ingested design; choose another name");
        }
        if (!isValid(name)) {
            throw AisdlcException.usage("'" + name + "' is not a valid source name: use lower-case letters, digits and "
                    + "hyphens, starting with a letter or digit ([a-z0-9][a-z0-9-]*), at most " + MAX_LENGTH
                    + " characters");
        }
        return name;
    }

    /**
     * The name a file gives: its base name without the extension, lower case, accents stripped, each run of other
     * characters a hyphen, hyphens trimmed, cut to 40 characters (not ending in a hyphen); {@code source} when nothing
     * is left. {@code IA-12 Interface Agreement.docx} gives {@code ia-12-interface-agreement}.
     */
    public static String fromFile(String fileName) {
        String base = fileName == null ? "" : fileName;
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        base = base.substring(slash + 1);
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        return slug(base);
    }

    /** As {@link #fromFile} for any text, with no extension taken off. */
    public static String slug(String text) {
        String plain = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String s = plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        s = cut(s, MAX_LENGTH);
        return s.isEmpty() ? FALLBACK : s;
    }

    /**
     * {@code base} when it is free, else {@code base-2}, {@code base-3}... (the base cut so the whole stays within 40
     * characters). {@code design} always counts as taken.
     */
    public static String unique(String base, Set<String> taken) {
        if (!taken.contains(base) && !RESERVED.equals(base)) {
            return base;
        }
        for (int k = 2; ; k++) {
            String suffix = "-" + k;
            String candidate = cut(base, MAX_LENGTH - suffix.length()) + suffix;
            if (!taken.contains(candidate)) {
                return candidate;
            }
        }
    }

    private static String cut(String s, int max) {
        String c = s.length() > max ? s.substring(0, max) : s;
        return c.replaceAll("-+$", "");
    }
}
