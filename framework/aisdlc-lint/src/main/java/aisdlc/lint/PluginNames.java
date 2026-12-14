package aisdlc.lint;

import java.util.regex.Pattern;

/**
 * A plugin's name is a folder name under {@code <user home>\plugins} (review A10). It is a plain name: letters, digits,
 * {@code -}, {@code _} and {@code .}, starting with a letter or digit, with no path separator, no {@code ..} and no
 * trailing dot (Windows drops it).
 */
public final class PluginNames {

    private static final Pattern PLAIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    private PluginNames() {
    }

    public static boolean isValid(String name) {
        return name != null && PLAIN.matcher(name).matches() && !name.contains("..") && !name.endsWith(".");
    }

    /** What to say when {@link #isValid} is false. */
    public static String rule() {
        return "a plugin name is a plain name: letters, digits, - _ and ., starting with a letter or digit, no path separator and no ..";
    }
}
