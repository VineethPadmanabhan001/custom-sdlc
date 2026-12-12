package aisdlc.install;

import java.nio.file.Path;
import java.util.Locale;

/** Edits of the user {@code Path} value. Only an entry is added; nothing else in the value changes. */
public final class UserPath {

    public static final String NAME = "Path";

    private UserPath() {
    }

    /**
     * Adds {@code dir} to the end of the user {@code Path} unless an entry for it is there already (compared without
     * case and without a trailing separator).
     *
     * @return true when the value was changed
     */
    public static boolean add(UserEnvironment env, Path dir) {
        String entry = dir.toString();
        String current = env.get(NAME);
        if (contains(current, entry)) {
            return false;
        }
        String next;
        if (current == null || current.isBlank()) {
            next = entry;
        } else {
            next = current.endsWith(";") ? current + entry : current + ";" + entry;
        }
        env.set(NAME, next);
        return true;
    }

    public static boolean contains(String pathValue, String dir) {
        if (pathValue == null) {
            return false;
        }
        String want = norm(dir);
        for (String part : pathValue.split(";")) {
            if (!part.isBlank() && norm(part).equals(want)) {
                return true;
            }
        }
        return false;
    }

    private static String norm(String s) {
        String t = s.strip();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length() - 1);
        }
        t = t.replace('/', '\\');
        while (t.length() > 1 && t.endsWith("\\")) {
            t = t.substring(0, t.length() - 1);
        }
        return t.toLowerCase(Locale.ROOT);
    }
}
