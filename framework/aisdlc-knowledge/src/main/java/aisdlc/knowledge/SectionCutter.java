package aisdlc.knowledge;

import aisdlc.core.AisdlcException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cuts a microskill into the levels of design section 14.4.3: the card (level 1: ID, description, {@code Use when},
 * {@code requires}), and any one section (level 2). References (level 3) are read whole by {@code knowledge show --ref}.
 */
public final class SectionCutter {

    /** The section keys, in the order of the format. */
    public static final List<String> KEYS = List.of("use-when", "questions", "must", "how", "check", "references");

    /** Each key's heading, as a skill writes it. */
    public static final Map<String, String> HEADINGS;

    static {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("use-when", "Use when");
        h.put("questions", "Questions");
        h.put("must", "Must");
        h.put("how", "How");
        h.put("check", "Check");
        h.put("references", "References");
        HEADINGS = java.util.Collections.unmodifiableMap(h);
    }

    /**
     * Level 1: what the planner sees for each candidate, and what {@code knowledge find} gives.
     *
     * @param id          the skill's ID
     * @param source      the source it came from
     * @param description its one-line description
     * @param useWhen     its {@code Use when} lines, as written
     * @param requires    the IDs it requires
     */
    public record Card(String id, String source, String description, String useWhen, List<String> requires) {

        public Card {
            requires = List.copyOf(requires);
        }

        /**
         * About four lines:
         * <pre>
         * integration.s3 (team): Store and read objects in S3 from a Spring Boot service.
         *   Use when: the service stores or reads files in S3.
         *   Requires: security.secrets, resilience.timeouts
         * </pre>
         * The {@code Requires} line is left out when there is nothing to name.
         */
        public String text() {
            StringBuilder sb = new StringBuilder();
            sb.append(id);
            if (source != null) {
                sb.append(" (").append(source).append(')');
            }
            sb.append(": ").append(description == null ? "" : description).append('\n');
            if (useWhen != null && !useWhen.isBlank()) {
                sb.append("  Use when: ").append(String.join(" ", useWhen.lines().map(String::strip)
                        .filter(l -> !l.isEmpty()).toList())).append('\n');
            }
            if (!requires.isEmpty()) {
                sb.append("  Requires: ").append(String.join(", ", requires)).append('\n');
            }
            return sb.toString();
        }
    }

    private SectionCutter() {
    }

    /** The card of a skill read from its file. */
    public static Card card(Microskill skill, String source) {
        return new Card(skill.id(), source, skill.description(), skill.section("use-when"), skill.requires());
    }

    /**
     * The card of a catalogue entry. {@code Use when} is read from its {@code SKILL.md}; when the file cannot be read
     * now, the card has the catalogue's fields only.
     */
    public static Card card(Catalogue.Entry entry) {
        MicroskillParser.Parsed parsed = MicroskillParser.parse(entry.skillMd());
        String useWhen = parsed.skill().section("use-when");
        return new Card(entry.id(), entry.source(), entry.description(), useWhen, entry.requires());
    }

    /** The heading of a section key ({@code must} gives {@code Must}). A key that is not one is a usage error. */
    public static String heading(String key) {
        String h = HEADINGS.get(key);
        if (h == null) {
            throw AisdlcException.usage("not a microskill section: " + key + " (one of " + String.join(", ", KEYS) + ")");
        }
        return h;
    }

    /**
     * Level 2: one section's text, without its heading; empty when the skill has no such section. A key that is not one
     * of {@link #KEYS} is a usage error.
     */
    public static String section(Microskill skill, String key) {
        heading(key);
        return skill.section(key);
    }

    /**
     * One section with its heading, for a brief: {@code ## Must}, a blank line, the text and a line end. Empty when the
     * skill has no such section.
     */
    public static String withHeading(Microskill skill, String key) {
        String body = section(skill, key);
        return body.isEmpty() ? "" : "## " + heading(key) + "\n\n" + body + "\n";
    }
}
