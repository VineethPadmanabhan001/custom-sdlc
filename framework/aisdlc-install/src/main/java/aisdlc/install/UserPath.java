package aisdlc.install;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Edits of the user {@code Path} value. An entry is added, and the entry of an earlier aisdlc folder is taken out when the
 * developer moves the folder ({@code setup --user-home}, D-090); nothing else in the value changes.
 */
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

    /**
     * Takes every entry for {@code dir} out of the user {@code Path} (compared as in {@link #add}); the other entries keep
     * their text and their order.
     *
     * @return true when the value was changed
     */
    public static boolean remove(UserEnvironment env, Path dir) {
        String current = env.get(NAME);
        if (!contains(current, dir.toString())) {
            return false;
        }
        String want = norm(dir.toString());
        StringBuilder next = new StringBuilder();
        for (String part : current.split(";")) {
            if (part.isBlank() || norm(part).equals(want)) {
                continue;
            }
            if (next.length() > 0) {
                next.append(';');
            }
            next.append(part);
        }
        env.set(NAME, next.toString());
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
