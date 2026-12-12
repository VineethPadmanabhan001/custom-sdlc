package aisdlc.questions;

import aisdlc.core.TextFiles;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed {@code clarifications.md}. Structure (from {@code templates/clarifications.md}): level 2 sections;
 * items {@code ### C-001: title}, {@code D-}, {@code A-}, {@code X-} with {@code - Key: value} lines; the
 * {@code ## Requirements} section is a bullet list {@code - FR-01: text. Changed by: C-003}.
 */
public final class ClarificationsDoc {

    public static final List<String> SECTIONS = List.of("Clarifications", "Corrections to the design",
            "Deviations from the contract", "Assumptions", "Deferred", "Requirements");

    /** One item. {@code kind} is C, D, A or X. Keys are stored lower case. */
    public record Item(String id, char kind, String title, String section, Map<String, String> keys) {

        public String key(String name) {
            String v = keys.get(name.toLowerCase());
            return v == null ? "" : v.strip();
        }
    }

    /** One line of the requirements list. */
    public record Requirement(String id, String text, List<String> changedBy) {
    }

    private static final Pattern SECTION = Pattern.compile("^##\\s+(.+?)\\s*$");
    private static final Pattern ITEM = Pattern.compile("^###\\s+([CDAX])-(\\d+)\\s*:\\s*(.*?)\\s*$");
    private static final Pattern KEY = Pattern.compile("^[-*]\\s+([A-Za-z][A-Za-z ]*?)\\s*:\\s*(.*)$");
    private static final Pattern REQ = Pattern.compile("^[-*]\\s+(FR-\\d+)\\s*:\\s*(.*)$");
    private static final Pattern CHANGED_BY = Pattern.compile("(?i)\\bChanged by\\s*:\\s*(.*?)\\.?\\s*$");

    private final Set<String> sections = new LinkedHashSet<>();
    private final List<Item> items = new ArrayList<>();
    private final List<Requirement> requirements = new ArrayList<>();

    public Set<String> sections() {
        return sections;
    }

    public List<Item> items() {
        return items;
    }

    public List<Requirement> requirements() {
        return requirements;
    }

    public static ClarificationsDoc parse(String markdown) {
        ClarificationsDoc doc = new ClarificationsDoc();
        String section = null;
        Item current = null;
        String lastKey = null;
        for (String raw : TextFiles.normalizeNewlines(markdown).split("\n", -1)) {
            String line = raw.stripTrailing();
            Matcher s = SECTION.matcher(line);
            if (s.matches()) {
                section = s.group(1);
                doc.sections.add(section);
                current = null;
                lastKey = null;
                continue;
            }
            Matcher it = ITEM.matcher(line);
            if (it.matches()) {
                current = new Item(it.group(1) + "-" + it.group(2), it.group(1).charAt(0), it.group(3), section,
                        new LinkedHashMap<>());
                doc.items.add(current);
                lastKey = null;
                continue;
            }
            if ("Requirements".equals(section)) {
                Matcher r = REQ.matcher(line);
                if (r.matches()) {
                    doc.requirements.add(requirement(r.group(1), r.group(2)));
                }
                continue;
            }
            if (current == null) {
                continue;
            }
            Matcher k = KEY.matcher(line);
            if (k.matches()) {
                lastKey = k.group(1).toLowerCase();
                current.keys().put(lastKey, k.group(2));
            } else if (lastKey != null && !line.isBlank()) {
                current.keys().put(lastKey, current.keys().get(lastKey) + " " + line.strip());
            }
        }
        return doc;
    }

    private static Requirement requirement(String id, String rest) {
        List<String> changedBy = new ArrayList<>();
        String text = rest;
        Matcher c = CHANGED_BY.matcher(rest);
        if (c.find()) {
            text = rest.substring(0, c.start()).strip();
            for (String part : c.group(1).split("[,;]")) {
                String p = part.strip();
                if (!p.isEmpty() && !p.equalsIgnoreCase("none")) {
                    changedBy.add(p);
                }
            }
        }
        return new Requirement(id, text, changedBy);
    }
}
