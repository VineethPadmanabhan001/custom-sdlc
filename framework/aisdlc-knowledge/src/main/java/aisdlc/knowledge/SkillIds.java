package aisdlc.knowledge;

import java.util.regex.Pattern;

/**
 * Microskill IDs (slice 2 spec section 3, T-8): {@code <domain>.<topic>}, each part {@code [a-z0-9]+(-[a-z0-9]+)*}. The
 * folder and the front matter {@code name} are the ID with a hyphen in place of the dot.
 */
public final class SkillIds {

    private static final String PART = "[a-z0-9]+(?:-[a-z0-9]+)*";
    private static final Pattern ID = Pattern.compile(PART + "\\." + PART);

    /** True when the text has the ID form. */
    public static boolean isValid(String id) {
        return id != null && ID.matcher(id).matches();
    }

    /** The folder and skill name for an ID: {@code integration.s3} gives {@code integration-s3}. */
    public static String folderName(String id) {
        return id.replace('.', '-');
    }

    /** The rule, for messages. */
    public static String rule() {
        return "<domain>.<topic>, each part lower-case letters and digits, joined by single hyphens";
    }

    private SkillIds() {
    }
}
