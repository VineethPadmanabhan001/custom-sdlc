package aisdlc.core;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validator for feature names: lower case, {@code [a-z0-9-]}, 2 to 40 characters, starting with a letter.
 * The names {@code guard} and {@code contract} are reserved: they would clash with
 * {@code .aisdlc/local/guard.json} and {@code docs/aisdlc/contract/}.
 */
public final class Feature {

    public static final int MIN_LENGTH = 2;
    public static final int MAX_LENGTH = 40;
    private static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");
    private static final Set<String> RESERVED = Set.of("guard", "contract");

    private Feature() {
    }

    public static boolean isValid(String name) {
        return name != null && NAME.matcher(name).matches() && !RESERVED.contains(name);
    }

    /** Returns the name when valid, else throws a usage error (exit 2) that says what is wrong. */
    public static String require(String name) {
        if (name == null || name.isEmpty()) {
            throw AisdlcException.usage("a feature name is required");
        }
        if (RESERVED.contains(name)) {
            throw AisdlcException.usage("feature name '" + name + "' is reserved; choose another");
        }
        if (!NAME.matcher(name).matches()) {
            throw AisdlcException.usage("feature name '" + name + "' is not valid: use lower case letters, digits and "
                    + "hyphens, " + MIN_LENGTH + " to " + MAX_LENGTH + " characters, starting with a letter");
        }
        return name;
    }
}
