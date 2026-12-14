package aisdlc.knowledge;

import java.util.List;

/**
 * The problem codes of a microskill and of a {@code knowledge/} folder, in the three groups of the slice 2 spec, section
 * 8.4 (design section 14.4.7, T-11). {@code lint-kit} reports them; the catalogue leaves out a skill with a structure or
 * safety problem. The quality group of {@code lint-kit} also holds its {@code writing} code, which this module does not
 * check.
 */
public final class KnowledgeCodes {

    /** Safety: a file under {@code knowledge/} whose type is not one of {@link #FILE_TYPES}, or a link. */
    public static final String FILE_TYPE = "knowledge-file-type";
    /** Safety: a script, a hook or an MCP server configuration, as a file or as a front matter key. */
    public static final String SCRIPT = "knowledge-script";

    /** Structure: a missing, misnamed, repeated or empty fixed section, or front matter that cannot be used. */
    public static final String SECTION = "knowledge-section";
    /** Structure: the ID's form, or the ID, the {@code name} and the folder disagree. */
    public static final String ID = "knowledge-id";
    /** Structure: the same ID or folder name twice. */
    public static final String DUPLICATE = "knowledge-duplicate";
    /** Structure: a {@code requires} entry that names no skill. */
    public static final String REQUIRES = "knowledge-requires";
    /** Structure: a {@code requires} chain that comes back to where it started. */
    public static final String CYCLE = "knowledge-cycle";
    /** Structure: a {@code Mn.} rule with no {@code Mn:} check line, or a check line with no rule. */
    public static final String MUST_CHECK = "knowledge-must-check";

    /** Quality: over a size cap ({@link #MAX_USE_WHEN_LINES}, {@link #MAX_QUESTION_LINES}, {@link #MAX_MUST_RULES}, {@link #MAX_FILE_LINES}). */
    public static final String SIZE = "knowledge-size";
    /** Quality: an alias that is one everyday word ({@link EverydayWords}). */
    public static final String ALIAS = "knowledge-alias";

    public static final List<String> SAFETY = List.of(FILE_TYPE, SCRIPT);
    public static final List<String> STRUCTURE = List.of(SECTION, ID, DUPLICATE, REQUIRES, CYCLE, MUST_CHECK);
    public static final List<String> QUALITY = List.of(SIZE, ALIAS);

    /** The file types a {@code knowledge/} folder may hold (design section 14.4.7; code samples go in {@code .md}). */
    public static final List<String> FILE_TYPES = List.of("md", "txt", "json", "yaml", "yml", "csv");

    public static final int MAX_USE_WHEN_LINES = 3;
    public static final int MAX_QUESTION_LINES = 8;
    public static final int MAX_MUST_RULES = 12;
    public static final int MAX_FILE_LINES = 100;

    public static boolean isSafety(String code) {
        return SAFETY.contains(code);
    }

    public static boolean isStructure(String code) {
        return STRUCTURE.contains(code);
    }

    public static boolean isQuality(String code) {
        return QUALITY.contains(code);
    }

    private KnowledgeCodes() {
    }
}
