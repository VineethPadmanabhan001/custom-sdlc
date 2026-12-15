package aisdlc.knowledge;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reads a microskill's {@code SKILL.md} (design section 14.4.2; slice 2 spec section 8.1, O-112). It never throws on a
 * bad file: what it cannot use becomes a {@link Problem}, with the codes of {@link KnowledgeCodes}.
 *
 * <p>What it checks in one file: the front matter (name, description, the {@code aisdlc-} metadata), the ID and that the
 * ID, the {@code name} and the folder agree, the fixed sections, the {@code Must} rules and their check lines, the size
 * caps, and everyday-word aliases. What needs more than one file ({@code requires}, duplicates) is checked by
 * {@link Catalogue} and {@code lint-kit}, through {@link RequiresGraph}.
 *
 * <p>The format:
 * <ul>
 *   <li>front matter: {@code name}, {@code description}, and under {@code metadata} the flat keys {@code aisdlc-id},
 *       {@code -kind}, {@code -aliases}, {@code -artifacts}, {@code -requires}, {@code -when-operations},
 *       {@code -when-files}, {@code -when-code}, {@code -owner}, {@code -sample}. List values are comma-separated text (a
 *       YAML list is read too);</li>
 *   <li>the sections {@code ## Use when}, {@code ## Questions}, {@code ## Must}, {@code ## How}, {@code ## Check} (each
 *       required, case ignored) and {@code ## References} (optional: a skill may have no reference files);</li>
 *   <li>{@code ## Must}: numbered lines {@code M1.} to {@code M12.}, in order; a line right below a rule continues it;</li>
 *   <li>{@code ## Check}: a line that starts {@code M1:} for each rule.</li>
 * </ul>
 */
public final class MicroskillParser {

    /** The result: the skill as far as it reads, and every problem found. */
    public record Parsed(Microskill skill, List<Problem> problems) {

        public Parsed {
            problems = List.copyOf(problems);
        }

        /** True when a problem with this code was found. */
        public boolean has(String code) {
            return problems.stream().anyMatch(p -> p.code().equals(code));
        }

        /** The problems that leave the skill out of the catalogue: safety and structure. */
        public List<Problem> blocking() {
            return problems.stream().filter(p -> KnowledgeCodes.isStructure(p.code()) || KnowledgeCodes.isSafety(p.code()))
                    .toList();
        }

        /** True when nothing leaves the skill out: no safety or structure problem in the file. */
        public boolean usable() {
            return blocking().isEmpty();
        }
    }

    /** The metadata keys this format knows. */
    public static final List<String> METADATA_KEYS = List.of("aisdlc-id", "aisdlc-kind", "aisdlc-aliases",
            "aisdlc-artifacts", "aisdlc-requires", "aisdlc-when-operations", "aisdlc-when-files", "aisdlc-when-code",
            "aisdlc-owner", "aisdlc-sample");

    /** The sections every skill must have; {@code references} is optional. */
    public static final List<String> REQUIRED_SECTIONS = List.of("use-when", "questions", "must", "how", "check");

    /** Front matter keys that would bring hooks or MCP servers. */
    static final Set<String> FORBIDDEN_KEYS = Set.of("hooks", "mcp-servers", "mcpservers", "mcp_servers");

    private static final Pattern HEADING = Pattern.compile("^ {0,3}##[ \\t]+(.+?)[ \\t#]*$");
    private static final Pattern RULE = Pattern.compile("^\\s*(?:[-*+]\\s+)?M(\\d+)\\.(?:\\s+(.*))?$");
    private static final Pattern CHECK = Pattern.compile("^\\s*(?:[-*+]\\s+)?M(\\d+):(?:\\s*(.*))?$");
    private static final Pattern KEY_LINE = Pattern.compile("^([A-Za-z0-9_-]+):[ \\t]*(.*)$");
    private static final Pattern NESTED_KEY_LINE = Pattern.compile("^[ \\t]+([A-Za-z0-9_-]+):[ \\t]*(.*)$");
    private static final Pattern MAJOR = Pattern.compile("\\d+");

    private MicroskillParser() {
    }

    /** Reads one {@code SKILL.md}. Never throws for a bad or missing file. */
    public static Parsed parse(Path skillMd) {
        Path file = skillMd.toAbsolutePath().normalize();
        Path folder = file.getParent();
        List<Problem> problems = new ArrayList<>();
        String text;
        if (!Files.isRegularFile(file)) {
            problems.add(new Problem(KnowledgeCodes.SECTION, "the folder has no SKILL.md"));
            return new Parsed(empty(folder, file), problems);
        }
        try {
            text = TextFiles.normalizeNewlines(TextFiles.read(file));
        } catch (RuntimeException e) {
            problems.add(new Problem(KnowledgeCodes.SECTION, "SKILL.md cannot be read: " + e.getMessage()));
            return new Parsed(empty(folder, file), problems);
        }

        // ---- front matter ----
        ObjectNode fm = null;
        String body = text;
        if (text.startsWith("---\n")) {
            int end = closingLine(text);
            if (end >= 0) {
                String block = text.substring(4, end);
                int bodyStart = text.indexOf('\n', end);
                body = bodyStart < 0 ? "" : text.substring(bodyStart + 1);
                fm = readBlock(block);
            }
        }
        if (fm == null) {
            problems.add(new Problem(KnowledgeCodes.SECTION, "SKILL.md has no front matter (a block between two '---' lines)"));
            fm = Json.mapper().createObjectNode();
        }
        JsonNode metaNode = fm.get("metadata");
        ObjectNode meta = metaNode != null && metaNode.isObject() ? (ObjectNode) metaNode : Json.mapper().createObjectNode();

        for (String key : iterable(fm)) {
            if (FORBIDDEN_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                problems.add(new Problem(KnowledgeCodes.SCRIPT, "front matter key '" + key
                        + "' is not allowed in a microskill (no hooks and no MCP servers)"));
            }
        }
        for (String key : iterable(meta)) {
            if (FORBIDDEN_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                problems.add(new Problem(KnowledgeCodes.SCRIPT, "metadata key '" + key
                        + "' is not allowed in a microskill (no hooks and no MCP servers)"));
            } else if (key.startsWith("aisdlc-") && !METADATA_KEYS.contains(key)) {
                problems.add(new Problem(KnowledgeCodes.SECTION, "metadata key '" + key + "' is not known; the keys are "
                        + String.join(", ", METADATA_KEYS)));
            }
        }

        String name = text(fm, "name");
        String description = text(fm, "description");
        String id = text(meta, "aisdlc-id");
        String kind = text(meta, "aisdlc-kind");
        String folderName = folder.getFileName() == null ? "" : folder.getFileName().toString();

        checkId(id, name, folderName, metaNode, problems);
        if (description == null || description.isBlank()) {
            problems.add(new Problem(KnowledgeCodes.SECTION, "front matter has no description"));
        }
        if (kind == null || kind.isBlank()) {
            problems.add(new Problem(KnowledgeCodes.SECTION, "metadata has no aisdlc-kind (integration or practice)"));
        } else if (!kind.equals(Microskill.KIND_INTEGRATION) && !kind.equals(Microskill.KIND_PRACTICE)) {
            problems.add(new Problem(KnowledgeCodes.SECTION, "aisdlc-kind '" + kind + "' must be integration or practice"));
        }

        boolean whenOperations = false;
        JsonNode ops = meta.get("aisdlc-when-operations");
        if (ops != null && !ops.isNull()) {
            String v = ops.asText("").strip();
            if (v.equalsIgnoreCase("any") || (ops.isBoolean() && ops.booleanValue())) {
                whenOperations = true;
            } else if (!v.isEmpty() && !v.equalsIgnoreCase("false") && !v.equalsIgnoreCase("none")) {
                problems.add(new Problem(KnowledgeCodes.SECTION, "aisdlc-when-operations '" + v
                        + "' must be \"any\", or be left out"));
            }
        }

        List<Microskill.Artifact> artifacts = new ArrayList<>();
        for (String raw : list(meta, "aisdlc-artifacts")) {
            Microskill.Artifact a = artifact(raw);
            if (a == null) {
                problems.add(new Problem(KnowledgeCodes.SECTION, "artifact '" + raw
                        + "' must be group:artifact or group:artifact:major (com.acme:carrier-client:2)"));
            } else {
                artifacts.add(a);
            }
        }

        List<String> aliases = list(meta, "aisdlc-aliases");
        for (String alias : aliases) {
            if (EverydayWords.isEveryday(alias)) {
                problems.add(new Problem(KnowledgeCodes.ALIAS, "alias '" + alias + "' is one everyday word, so it would"
                        + " match designs that have nothing to do with this skill; use a phrase or a system name"));
            }
        }

        // ---- sections ----
        Map<String, String> sections = sections(body, problems);
        List<Microskill.Rule> rules = rules(sections.get("must"), problems);
        List<Microskill.Check> checks = checks(sections.get("check"));
        if (sections.containsKey("check")) {
            checkPairs(rules, checks, problems);
        }
        checkSizes(sections, rules, countLines(text), problems);

        Microskill skill = new Microskill(id, name, description, kind, aliases, artifacts, list(meta, "aisdlc-requires"),
                whenOperations, list(meta, "aisdlc-when-files"), list(meta, "aisdlc-when-code"), blankToNull(text(meta,
                "aisdlc-owner")), isTrue(meta.get("aisdlc-sample")), sections, rules, checks, references(folder, file),
                folder, file, sha256(text));
        return new Parsed(skill, problems);
    }

    // ---- front matter -------------------------------------------------------------------------------------------

    private static int closingLine(String t) {
        int from = 4;
        while (from <= t.length()) {
            int nl = t.indexOf('\n', from);
            String line = nl < 0 ? t.substring(from) : t.substring(from, nl);
            if (line.stripTrailing().equals("---")) {
                return from;
            }
            if (nl < 0) {
                return -1;
            }
            from = nl + 1;
        }
        return -1;
    }

    /**
     * The block as YAML. When it is not valid YAML (a plain value that holds {@code ": "}, which the Copilot CLI
     * accepts), each {@code key: value} line is read on its own, with the indented lines under {@code metadata:}.
     */
    private static ObjectNode readBlock(String block) {
        try {
            JsonNode node = Json.parseYaml(block);
            if (node != null && node.isObject()) {
                return (ObjectNode) node;
            }
            if (node == null || node.isMissingNode() || node.isNull()) {
                return Json.mapper().createObjectNode();
            }
        } catch (RuntimeException e) {
            // fall through to the line reader
        }
        ObjectNode out = Json.mapper().createObjectNode();
        ObjectNode nested = null;
        for (String line : block.split("\n")) {
            Matcher top = KEY_LINE.matcher(line);
            if (top.matches()) {
                String value = top.group(2).strip();
                if (value.isEmpty()) {
                    nested = out.putObject(top.group(1));
                } else {
                    nested = null;
                    out.put(top.group(1), unquote(value));
                }
                continue;
            }
            Matcher inner = NESTED_KEY_LINE.matcher(line);
            if (inner.matches() && nested != null) {
                nested.put(inner.group(1), unquote(inner.group(2).strip()));
            }
        }
        return out;
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    private static void checkId(String id, String name, String folderName, JsonNode metaNode, List<Problem> problems) {
        if (metaNode == null || !metaNode.isObject()) {
            problems.add(new Problem(KnowledgeCodes.ID, "front matter has no metadata block with aisdlc-id"));
        } else if (id == null || id.isBlank()) {
            problems.add(new Problem(KnowledgeCodes.ID, "metadata has no aisdlc-id"));
        } else if (!SkillIds.isValid(id)) {
            problems.add(new Problem(KnowledgeCodes.ID, "ID '" + id + "' is not of the form " + SkillIds.rule()));
        }
        boolean validId = SkillIds.isValid(id);
        if (name == null || name.isBlank()) {
            problems.add(new Problem(KnowledgeCodes.ID, "front matter has no name"));
        } else if (validId && !name.equals(SkillIds.folderName(id))) {
            problems.add(new Problem(KnowledgeCodes.ID, "name '" + name + "' must be the ID with a hyphen for the dot: '"
                    + SkillIds.folderName(id) + "'"));
        } else if (!validId && !name.equals(folderName)) {
            problems.add(new Problem(KnowledgeCodes.ID, "name '" + name + "' differs from its folder '" + folderName + "'"));
        }
        if (validId && !folderName.equals(SkillIds.folderName(id))) {
            problems.add(new Problem(KnowledgeCodes.ID, "folder '" + folderName
                    + "' must be the ID with a hyphen for the dot: '" + SkillIds.folderName(id) + "'"));
        }
    }

    /** {@code group:artifact} or {@code group:artifact:major}; null when the text has neither form. */
    static Microskill.Artifact artifact(String raw) {
        String[] parts = raw.strip().split(":", -1);
        if (parts.length < 2 || parts.length > 3 || parts[0].isBlank() || parts[1].isBlank()
                || parts[0].contains(" ") || parts[1].contains(" ")) {
            return null;
        }
        Integer major = null;
        if (parts.length == 3) {
            if (!MAJOR.matcher(parts[2]).matches()) {
                return null;
            }
            try {
                major = Integer.valueOf(parts[2]);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new Microskill.Artifact(parts[0], parts[1], major);
    }

    // ---- sections -----------------------------------------------------------------------------------------------

    /** The fixed section of a heading's text, case and hyphens ignored; null when it is not one. */
    static String sectionKey(String heading) {
        String h = heading.strip().toLowerCase(Locale.ROOT).replaceAll("[:]+$", "").replaceAll("[\\s-]+", " ").strip();
        return switch (h) {
            case "use when" -> "use-when";
            case "questions" -> "questions";
            case "must" -> "must";
            case "how" -> "how";
            case "check" -> "check";
            case "references" -> "references";
            default -> null;
        };
    }

    private static Map<String, String> sections(String body, List<Problem> problems) {
        Map<String, StringBuilder> bodies = new LinkedHashMap<>();
        String current = null;
        boolean fenced = false;
        for (String line : body.split("\n", -1)) {
            String stripped = line.stripLeading();
            if (stripped.startsWith("```") || stripped.startsWith("~~~")) {
                fenced = !fenced;
            } else if (!fenced) {
                Matcher m = HEADING.matcher(line);
                if (m.matches()) {
                    String title = m.group(1).strip();
                    String key = sectionKey(title);
                    if (key == null) {
                        problems.add(new Problem(KnowledgeCodes.SECTION, "'## " + title + "' is not one of the fixed"
                                + " sections: " + String.join(", ", SectionCutter.HEADINGS.values())));
                        current = null;
                    } else {
                        if (bodies.containsKey(key)) {
                            problems.add(new Problem(KnowledgeCodes.SECTION, "'## " + SectionCutter.heading(key)
                                    + "' appears twice"));
                        } else {
                            bodies.put(key, new StringBuilder());
                        }
                        current = key;
                    }
                    continue;
                }
            }
            if (current != null) {
                bodies.get(current).append(line).append('\n');
            }
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, StringBuilder> e : bodies.entrySet()) {
            out.put(e.getKey(), trimBlankLines(e.getValue().toString()));
        }
        for (String key : REQUIRED_SECTIONS) {
            if (!out.containsKey(key)) {
                problems.add(new Problem(KnowledgeCodes.SECTION, "SKILL.md has no '## " + SectionCutter.heading(key)
                        + "' section"));
            } else if (out.get(key).isBlank()) {
                problems.add(new Problem(KnowledgeCodes.SECTION, "'## " + SectionCutter.heading(key) + "' is empty"));
            }
        }
        return out;
    }

    private static String trimBlankLines(String s) {
        String[] lines = s.split("\n", -1);
        int from = 0;
        int to = lines.length;
        while (from < to && lines[from].isBlank()) {
            from++;
        }
        while (to > from && lines[to - 1].isBlank()) {
            to--;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            sb.append(lines[i].stripTrailing());
            if (i < to - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private static List<Microskill.Rule> rules(String must, List<Problem> problems) {
        List<Microskill.Rule> rules = new ArrayList<>();
        if (must == null) {
            return rules;
        }
        List<String[]> numbered = numbered(must, RULE);
        for (String[] n : numbered) {
            rules.add(new Microskill.Rule("M" + n[0], n[1]));
        }
        if (rules.isEmpty()) {
            if (!must.isBlank()) {
                problems.add(new Problem(KnowledgeCodes.SECTION, "'## Must' has no numbered rule (a line such as 'M1. ...')"));
            }
            return rules;
        }
        for (int i = 0; i < rules.size(); i++) {
            if (!rules.get(i).id().equals("M" + (i + 1))) {
                problems.add(new Problem(KnowledgeCodes.SECTION, "the rules under '## Must' must be numbered M1, M2, ..."
                        + " in order; found " + String.join(", ", rules.stream().map(Microskill.Rule::id).toList())));
                break;
            }
        }
        for (Microskill.Rule r : rules) {
            if (r.text().isBlank()) {
                problems.add(new Problem(KnowledgeCodes.SECTION, r.id() + " under '## Must' has no text"));
            }
        }
        return rules;
    }

    private static List<Microskill.Check> checks(String check) {
        List<Microskill.Check> out = new ArrayList<>();
        if (check == null) {
            return out;
        }
        for (String[] n : numbered(check, CHECK)) {
            out.add(new Microskill.Check("M" + n[0], n[1]));
        }
        return out;
    }

    /**
     * The numbered lines of a section: {number, text}. A non-blank line right below a numbered line continues it; a blank
     * line ends it. A number with leading zeros reads as its value ({@code M01} is {@code M1}).
     */
    private static List<String[]> numbered(String section, Pattern pattern) {
        List<String[]> out = new ArrayList<>();
        String[] open = null;
        for (String line : section.split("\n", -1)) {
            Matcher m = pattern.matcher(line);
            if (m.matches()) {
                String number;
                try {
                    number = String.valueOf(Integer.parseInt(m.group(1)));
                } catch (NumberFormatException e) {
                    number = m.group(1);
                }
                open = new String[] {number, m.group(2) == null ? "" : m.group(2).strip()};
                out.add(open);
            } else if (line.isBlank()) {
                open = null;
            } else if (open != null) {
                open[1] = (open[1] + " " + line.strip()).strip();
            }
        }
        return out;
    }

    private static void checkPairs(List<Microskill.Rule> rules, List<Microskill.Check> checks, List<Problem> problems) {
        Set<String> checked = new java.util.LinkedHashSet<>();
        for (Microskill.Check c : checks) {
            checked.add(c.rule());
        }
        Set<String> ruleIds = new java.util.LinkedHashSet<>();
        for (Microskill.Rule r : rules) {
            ruleIds.add(r.id());
            if (!checked.contains(r.id())) {
                problems.add(new Problem(KnowledgeCodes.MUST_CHECK, r.id() + " has no check line ('" + r.id()
                        + ": ...') under '## Check'"));
            }
        }
        for (String c : checked) {
            if (!ruleIds.contains(c)) {
                problems.add(new Problem(KnowledgeCodes.MUST_CHECK, "the check line '" + c + ":' names no rule under '## Must'"));
            }
        }
    }

    private static void checkSizes(Map<String, String> sections, List<Microskill.Rule> rules, int fileLines,
                                   List<Problem> problems) {
        int useWhen = nonBlankLines(sections.get("use-when"));
        if (useWhen > KnowledgeCodes.MAX_USE_WHEN_LINES) {
            problems.add(new Problem(KnowledgeCodes.SIZE, "'## Use when' has " + useWhen + " lines; at most "
                    + KnowledgeCodes.MAX_USE_WHEN_LINES));
        }
        int questions = nonBlankLines(sections.get("questions"));
        if (questions > KnowledgeCodes.MAX_QUESTION_LINES) {
            problems.add(new Problem(KnowledgeCodes.SIZE, "'## Questions' has " + questions + " lines; at most "
                    + KnowledgeCodes.MAX_QUESTION_LINES));
        }
        if (rules.size() > KnowledgeCodes.MAX_MUST_RULES) {
            problems.add(new Problem(KnowledgeCodes.SIZE, "'## Must' has " + rules.size() + " rules; at most "
                    + KnowledgeCodes.MAX_MUST_RULES));
        }
        if (fileLines > KnowledgeCodes.MAX_FILE_LINES) {
            problems.add(new Problem(KnowledgeCodes.SIZE, "SKILL.md has " + fileLines + " lines; at most "
                    + KnowledgeCodes.MAX_FILE_LINES + " (put examples in reference files)"));
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private static List<String> references(Path folder, Path skillMd) {
        List<String> out = new ArrayList<>();
        if (folder == null || !Files.isDirectory(folder)) {
            return out;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> !p.toAbsolutePath().normalize().equals(skillMd))
                    .map(p -> folder.relativize(p.toAbsolutePath().normalize()).toString().replace('\\', '/'))
                    .filter(rel -> java.util.Arrays.stream(rel.split("/")).noneMatch(part -> part.startsWith(".")))
                    .sorted()
                    .forEach(out::add);
        } catch (IOException | RuntimeException e) {
            // a folder that cannot be listed has no reference files to offer
        }
        return out;
    }

    private static Microskill empty(Path folder, Path file) {
        return new Microskill(null, null, null, null, List.of(), List.of(), List.of(), false, List.of(), List.of(), null,
                false, Map.of(), List.of(), List.of(), List.of(), folder, file, null);
    }

    private static Iterable<String> iterable(ObjectNode node) {
        List<String> keys = new ArrayList<>();
        node.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    private static String text(JsonNode node, String key) {
        JsonNode n = node.get(key);
        return n == null || n.isNull() || !n.isValueNode() ? null : n.asText().strip();
    }

    /** A comma between two values; one inside braces belongs to a pattern, such as {@code src/{main,test}/**}. */
    private static final Pattern COMMA = Pattern.compile(",(?![^{}]*\\})");

    /** A list value, or a comma-separated text split into a list; empty when absent. */
    static List<String> list(JsonNode node, String key) {
        List<String> out = new ArrayList<>();
        JsonNode n = node.get(key);
        if (n == null || n.isNull()) {
            return out;
        }
        if (n.isArray()) {
            n.forEach(e -> {
                for (String part : COMMA.split(e.asText())) {
                    if (!part.isBlank()) {
                        out.add(part.strip());
                    }
                }
            });
        } else if (n.isValueNode()) {
            for (String part : COMMA.split(n.asText())) {
                if (!part.isBlank()) {
                    out.add(part.strip());
                }
            }
        }
        return out;
    }

    private static boolean isTrue(JsonNode n) {
        return n != null && (n.isBoolean() ? n.booleanValue() : n.isTextual() && n.asText().strip().equalsIgnoreCase("true"));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static int nonBlankLines(String s) {
        if (s == null) {
            return 0;
        }
        int n = 0;
        for (String line : s.split("\n", -1)) {
            if (!line.isBlank()) {
                n++;
            }
        }
        return n;
    }

    /** Lines in the text; a final line end does not start another line (as {@code lint-kit} counts). */
    static int countLines(String text) {
        if (text.isEmpty()) {
            return 0;
        }
        int n = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n' && i < text.length() - 1) {
                n++;
            }
        }
        return n;
    }

    /** The SHA-256 of the text as UTF-8, in lower-case hex. */
    static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
