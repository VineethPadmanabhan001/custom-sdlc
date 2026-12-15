package aisdlc.lint;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code lint-kit}: checks a plugin or a team kit (spec section 15.6), and from slice 2 the kit's {@code knowledge/}
 * folder or a knowledge-only repo ({@link KnowledgeLint}). It reads files only, and it never runs anything.
 */
public final class KitLinter {

    /** Tool names an agent must not list (DD-15). {@code github-mcp-server} matches as a prefix. */
    static final Set<String> WEB_TOOLS = Set.of("web", "web_fetch", "web_search", "fetch",
            "fetch_copilot_cli_documentation");
    static final String WEB_TOOL_PREFIX = "github-mcp-server";
    static final String BRIEF_PHRASE = "works only from an aisdlc brief";

    private static final Pattern LINK = Pattern.compile("!?\\[[^\\]\\n]*\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)");
    private static final Pattern INLINE_CODE = Pattern.compile("`[^`\\n]*`");

    private enum Kind { SKILL, AGENT }

    /** A skill or an agent file read from the plugin folder. */
    private record Unit(Kind kind, String expectedName, Path file, String rel, String pluginRel, FrontMatter fm,
                        int lines) {
        String name() {
            return fm.text("name");
        }
    }

    /** The result of {@link #updateBudget}. */
    public record BudgetUpdate(Path file, List<String> changes) { }

    public LintResult lint(Path dir, LintOptions options) {
        KitLayout layout = layoutOf(dir);
        List<LintFinding> out = new ArrayList<>();
        if (layout.knowledgeOnly()) {
            // a knowledge-only repo (design section 14.4.7): no plugin, so only the knowledge rules
            KnowledgeLint.check(layout, options, out);
            return result(layout, options, out, true);
        }

        ObjectNode pluginJson = checkPluginJson(layout, out);
        List<Unit> units = scan(layout);

        for (Unit u : units) {
            checkUnit(u, layout, out);
        }
        checkDuplicates(units, out);
        checkBudget(units, layout, options, out);
        checkWriting(layout, options, out);

        if (options.team()) {
            checkHooks(layout, pluginJson, out);
            checkContents(layout, units, out);
            checkPlatformNames(units, pluginJson, layout, options, out);
            checkTeamYaml(layout, out);
        }
        KnowledgeLint.check(layout, options, out);
        return result(layout, options, out, false);
    }

    /** With {@code --strict}, every warning becomes a failure (slice 2 spec section 8.4). */
    private static LintResult result(KitLayout layout, LintOptions options, List<LintFinding> out, boolean knowledgeOnly) {
        List<LintFinding> findings = out;
        if (options.strict()) {
            findings = out.stream().map(f -> f.severity() == LintFinding.Severity.WARN
                    ? LintFinding.fail(f.code(), f.file(), f.message()) : f).toList();
        }
        return new LintResult(layout.kitRoot(), options.team(), List.copyOf(findings), knowledgeOnly);
    }

    // ---- plugin.json -------------------------------------------------------------------------------------------

    private ObjectNode checkPluginJson(KitLayout layout, List<LintFinding> out) {
        Path file = layout.pluginRoot().resolve("plugin.json");
        String rel = rel(layout.kitRoot(), file);
        if (!Files.isRegularFile(file)) {
            out.add(LintFinding.fail(LintCodes.PLUGIN_JSON, rel, "plugin.json is missing"));
            return null;
        }
        JsonNode node;
        try {
            node = Json.parse(TextFiles.read(file));
        } catch (RuntimeException e) {
            out.add(LintFinding.fail(LintCodes.PLUGIN_JSON, rel, "plugin.json is not valid JSON: " + e.getMessage()));
            return null;
        }
        if (node == null || !node.isObject()) {
            out.add(LintFinding.fail(LintCodes.PLUGIN_JSON, rel, "plugin.json must hold a JSON object"));
            return null;
        }
        JsonNode name = node.get("name");
        if (name == null || !name.isTextual() || name.asText().isBlank()) {
            out.add(LintFinding.fail(LintCodes.PLUGIN_JSON, rel, "plugin.json has no \"name\""));
        } else if (!PluginNames.isValid(name.asText())) {
            out.add(LintFinding.fail(LintCodes.PLUGIN_JSON, rel, "plugin.json name '" + name.asText() + "' is not usable: "
                    + PluginNames.rule()));
        }
        return (ObjectNode) node;
    }

    // ---- scanning ----------------------------------------------------------------------------------------------

    private List<Unit> scan(KitLayout layout) {
        List<Unit> units = new ArrayList<>();
        Path skills = layout.pluginRoot().resolve("skills");
        if (Files.isDirectory(skills)) {
            for (Path folder : sorted(skills)) {
                Path file = folder.resolve("SKILL.md");
                // A folder without SKILL.md holds reference files (such as skills/references/), not a skill.
                if (Files.isDirectory(folder) && Files.isRegularFile(file)) {
                    units.add(unit(Kind.SKILL, folder.getFileName().toString(), file, layout));
                }
            }
        }
        Path agents = layout.pluginRoot().resolve("agents");
        if (Files.isDirectory(agents)) {
            // every Markdown file under agents/ is an agent (PluginRenderer treats it as one), not only *.agent.md
            for (Path file : markdownUnder(agents)) {
                String name = file.getFileName().toString();
                String expected = name.endsWith(".agent.md") ? name.substring(0, name.length() - ".agent.md".length())
                        : name.substring(0, name.length() - ".md".length());
                units.add(unit(Kind.AGENT, expected, file, layout));
            }
        }
        return units;
    }

    private Unit unit(Kind kind, String expectedName, Path file, KitLayout layout) {
        String text = TextFiles.read(file);
        return new Unit(kind, expectedName, file, rel(layout.kitRoot(), file), rel(layout.pluginRoot(), file),
                FrontMatter.parse(text), countLines(text));
    }

    // ---- one skill or agent ------------------------------------------------------------------------------------

    private void checkUnit(Unit u, KitLayout layout, List<LintFinding> out) {
        FrontMatter fm = u.fm();
        String what = u.kind() == Kind.SKILL ? "skill" : "agent";
        if (!fm.present()) {
            out.add(LintFinding.fail(LintCodes.FRONTMATTER, u.rel(), what + " has no front matter"));
            checkLinks(u, out);
            return;
        }
        String name = u.name();
        if (name == null || name.isBlank()) {
            out.add(LintFinding.fail(LintCodes.FRONTMATTER, u.rel(), what + " front matter has no name"));
        } else if (!name.equals(u.expectedName())) {
            out.add(LintFinding.fail(LintCodes.NAME_MISMATCH, u.rel(), "name '" + name + "' differs from "
                    + (u.kind() == Kind.SKILL ? "its folder" : "its file name") + " '" + u.expectedName() + "'"));
        }
        String description = fm.text("description");
        if (description == null || description.isBlank()) {
            out.add(LintFinding.fail(LintCodes.FRONTMATTER, u.rel(), what + " front matter has no description"));
        }
        if (u.kind() == Kind.SKILL) {
            if (!fm.isTrue("disable-model-invocation")) {
                out.add(LintFinding.fail(LintCodes.SKILL_MODEL_INVOCABLE, u.rel(),
                        "skill must set disable-model-invocation: true"));
            }
        } else {
            checkAgent(u, description, out);
        }
        checkLinks(u, out);
    }

    private void checkAgent(Unit u, String description, List<LintFinding> out) {
        FrontMatter fm = u.fm();
        String model = fm.text("model");
        if (model == null || model.isBlank()) {
            out.add(LintFinding.fail(LintCodes.AGENT_MODEL, u.rel(), "agent has no model"));
        }
        if (!fm.isTrue("include-custom-instructions")) {
            out.add(LintFinding.fail(LintCodes.AGENT_INSTRUCTIONS, u.rel(),
                    "agent must set include-custom-instructions: true"));
        }
        JsonNode toolsNode = fm.values().get("tools");
        List<String> tools = fm.list("tools");
        if (toolsNode == null || toolsNode.isNull()) {
            out.add(LintFinding.fail(LintCodes.AGENT_WEB_TOOL, u.rel(),
                    "agent has no tools list; list the tools it may use (no tools line gives it every tool, web included)"));
        } else if (tools.contains("*")) {
            out.add(LintFinding.fail(LintCodes.AGENT_WEB_TOOL, u.rel(),
                    "agent lists the tool '*', which is every tool, web included; list the tools it may use"));
        }
        for (String tool : tools) {
            if (isWebTool(tool)) {
                out.add(LintFinding.fail(LintCodes.AGENT_WEB_TOOL, u.rel(), "agent lists the web tool '" + tool + "'"));
            }
        }
        if (description == null || !description.toLowerCase().contains(BRIEF_PHRASE)) {
            out.add(LintFinding.fail(LintCodes.AGENT_NOT_BRIEF_LIMITED, u.rel(),
                    "description must say \"Works only from an aisdlc brief\""));
        }
    }

    static boolean isWebTool(String tool) {
        String t = tool.strip().toLowerCase();
        return WEB_TOOLS.contains(t) || t.startsWith(WEB_TOOL_PREFIX);
    }

    // ---- links -------------------------------------------------------------------------------------------------

    private void checkLinks(Unit u, List<LintFinding> out) {
        boolean fenced = false;
        Set<String> reported = new LinkedHashSet<>();
        for (String line : u.fm().body().split("\n", -1)) {
            String stripped = line.stripLeading();
            if (stripped.startsWith("```") || stripped.startsWith("~~~")) {
                fenced = !fenced;
                continue;
            }
            if (fenced) {
                continue;
            }
            Matcher m = LINK.matcher(INLINE_CODE.matcher(line).replaceAll(""));
            while (m.find()) {
                String target = linkPath(m.group(1));
                if (target == null || !reported.add(target)) {
                    continue;
                }
                Path resolved = u.file().getParent().resolve(target).normalize();
                if (!Files.exists(resolved)) {
                    out.add(LintFinding.fail(LintCodes.MISSING_FILE, u.rel(), "links to '" + target
                            + "', which does not exist"));
                }
            }
        }
    }

    /** The file part of a relative link, or null when the link is not a relative file link. */
    private static String linkPath(String raw) {
        String t = raw;
        if (t.startsWith("<") && t.endsWith(">")) {
            t = t.substring(1, t.length() - 1);
        }
        String lower = t.toLowerCase();
        if (t.isEmpty() || t.startsWith("#") || t.startsWith("/") || t.startsWith("\\") || lower.matches("^[a-z][a-z0-9+.-]*:.*")
                || t.contains("{{") || t.contains("<") || t.contains("$")) {
            return null;
        }
        int cut = t.length();
        for (char c : new char[] {'#', '?'}) {
            int i = t.indexOf(c);
            if (i >= 0) {
                cut = Math.min(cut, i);
            }
        }
        t = t.substring(0, cut);
        if (t.isEmpty()) {
            return null;
        }
        try {
            t = URLDecoder.decode(t.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            // keep the text as it is
        }
        return t;
    }

    // ---- duplicates --------------------------------------------------------------------------------------------

    private void checkDuplicates(List<Unit> units, List<LintFinding> out) {
        for (Kind kind : Kind.values()) {
            Map<String, Unit> seen = new LinkedHashMap<>();
            for (Unit u : units) {
                String name = u.name();
                if (u.kind() != kind || name == null || name.isBlank()) {
                    continue;
                }
                Unit first = seen.putIfAbsent(name, u);
                if (first != null) {
                    out.add(LintFinding.fail(LintCodes.DUPLICATE_NAME, u.rel(),
                            "name '" + name + "' is already used by " + first.rel()));
                }
            }
        }
    }

    // ---- budget ------------------------------------------------------------------------------------------------

    /** The entries of {@code lint-budget.json}: plugin-relative path to line count. Null when the file is bad. */
    private Map<String, Integer> readBudget(Path file, String rel, List<LintFinding> out) {
        Map<String, Integer> entries = new TreeMap<>();
        if (!Files.isRegularFile(file)) {
            return entries;
        }
        try {
            JsonNode files = Json.parse(TextFiles.read(file)).get("files");
            if (files != null && files.isObject()) {
                files.fields().forEachRemaining(e -> {
                    if (e.getValue().canConvertToInt()) {
                        entries.put(e.getKey().replace('\\', '/'), e.getValue().intValue());
                    } else if (out != null) {
                        out.add(LintFinding.fail(LintCodes.BODY_BUDGET, rel, "budget for '" + e.getKey()
                                + "' is not a number"));
                    }
                });
            }
        } catch (RuntimeException e) {
            if (out != null) {
                out.add(LintFinding.fail(LintCodes.BODY_BUDGET, rel, "lint-budget.json cannot be read: " + e.getMessage()));
            }
            return null;
        }
        return entries;
    }

    private void checkBudget(List<Unit> units, KitLayout layout, LintOptions options, List<LintFinding> out) {
        Path budgetFile = layout.budgetFile();
        String budgetRel = rel(layout.kitRoot(), budgetFile);
        Map<String, Integer> entries = readBudget(budgetFile, budgetRel, out);
        if (entries == null) {
            entries = Map.of();
        }
        Set<String> covered = new LinkedHashSet<>();
        for (Map.Entry<String, Integer> e : entries.entrySet()) {
            Path file = layout.pluginRoot().resolve(e.getKey()).normalize();
            if (!Files.isRegularFile(file)) {
                out.add(LintFinding.warn(LintCodes.BODY_BUDGET, budgetRel, "budget entry '" + e.getKey()
                        + "' names a file that does not exist"));
                continue;
            }
            covered.add(e.getKey());
            int lines = countLines(TextFiles.read(file));
            if (lines > e.getValue()) {
                out.add(LintFinding.fail(LintCodes.BODY_BUDGET, rel(layout.kitRoot(), file),
                        lines + " lines, over its budget of " + e.getValue() + " in " + KitLayout.BUDGET_FILE));
            }
        }
        for (Unit u : units) {
            if (covered.contains(u.pluginRel())) {
                continue;
            }
            int max = u.kind() == Kind.SKILL ? options.maxSkillLines() : options.maxAgentLines();
            if (u.lines() > max) {
                out.add(LintFinding.fail(LintCodes.BODY_BUDGET, u.rel(), u.lines() + " lines, over the limit of " + max
                        + " (lint.maxLines." + (u.kind() == Kind.SKILL ? "skill" : "agent") + ")"));
            }
        }
    }

    /**
     * Lowers budget entries to the files' current sizes. It never raises one: an entry below the current size stays
     * (and the file still fails the lint). A skill or agent file without an entry gets one at its current size when
     * that is within the default limit, which lowers its ceiling. An entry for a file that no longer exists is removed.
     * Writes {@code lint-budget.json} only when something changed.
     */
    public BudgetUpdate updateBudget(Path dir, LintOptions options) {
        KitLayout layout = layoutOf(dir);
        Path budgetFile = layout.budgetFile();
        Map<String, Integer> entries = readBudget(budgetFile, rel(layout.kitRoot(), budgetFile), null);
        if (entries == null) {
            throw AisdlcException.usage(budgetFile + " cannot be read; fix or remove it first");
        }
        Map<String, Integer> updated = new TreeMap<>(entries);
        List<String> changes = new ArrayList<>();
        for (Map.Entry<String, Integer> e : entries.entrySet()) {
            Path file = layout.pluginRoot().resolve(e.getKey()).normalize();
            if (!Files.isRegularFile(file)) {
                updated.remove(e.getKey());
                changes.add("removed " + e.getKey() + " (file not found)");
                continue;
            }
            int lines = countLines(TextFiles.read(file));
            if (lines < e.getValue()) {
                updated.put(e.getKey(), lines);
                changes.add("lowered " + e.getKey() + ": " + e.getValue() + " -> " + lines);
            }
        }
        for (Unit u : scan(layout)) {
            if (entries.containsKey(u.pluginRel())) {
                continue;
            }
            int max = u.kind() == Kind.SKILL ? options.maxSkillLines() : options.maxAgentLines();
            if (u.lines() <= max) {
                updated.put(u.pluginRel(), u.lines());
                changes.add("added " + u.pluginRel() + ": " + u.lines());
            }
        }
        if (!changes.isEmpty()) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("files", updated);
            Json.write(budgetFile, doc);
        }
        return new BudgetUpdate(budgetFile, changes);
    }

    // ---- team kits ---------------------------------------------------------------------------------------------

    private void checkHooks(KitLayout layout, ObjectNode pluginJson, List<LintFinding> out) {
        if (pluginJson != null && pluginJson.has("hooks")) {
            out.add(LintFinding.fail(LintCodes.PLUGIN_HOOKS, rel(layout.kitRoot(), layout.pluginRoot().resolve("plugin.json")),
                    "a team kit's plugin.json must not have \"hooks\""));
        }
        for (Path root : new LinkedHashSet<>(List.of(layout.pluginRoot(), layout.kitRoot()))) {
            if (Files.isDirectory(root.resolve("hooks"))) {
                out.add(LintFinding.fail(LintCodes.PLUGIN_HOOKS, rel(layout.kitRoot(), root.resolve("hooks")),
                        "a team kit must not have a hooks folder"));
            }
        }
    }

    /**
     * The allow-list (review A18): the plugin holds plugin.json, skills, agents and their references. Setup and update
     * copy only {@link PluginContents#allowed}. An agent must not bring its own hooks or MCP servers.
     */
    private void checkContents(KitLayout layout, List<Unit> units, List<LintFinding> out) {
        for (PluginContents.Violation v : PluginContents.of(layout).violations()) {
            String code = v.hook() ? LintCodes.PLUGIN_HOOKS : LintCodes.PLUGIN_CONTENT;
            out.add(LintFinding.fail(code, rel(layout.kitRoot(), layout.pluginRoot().resolve(v.path())), v.reason()));
        }
        for (Unit u : units) {
            if (u.kind() == Kind.AGENT) {
                for (String key : List.of("hooks", "mcp-servers", "mcpServers")) {
                    if (u.fm().values().has(key)) {
                        out.add(LintFinding.fail(LintCodes.PLUGIN_HOOKS, u.rel(),
                                "a team kit's agent must not have '" + key + "' (hooks and MCP servers)"));
                    }
                }
            }
        }
    }

    private void checkPlatformNames(List<Unit> units, ObjectNode pluginJson, KitLayout layout, LintOptions options,
                                    List<LintFinding> out) {
        Path platform = options.platformPlugin();
        if (platform == null || !Files.isDirectory(platform)) {
            out.add(LintFinding.warn(LintCodes.PLATFORM_NAME_REUSE, "plugin.json",
                    "the platform plugin was not found, so its names could not be compared"));
            return;
        }
        KitLayout platformLayout = KitLayout.of(platform);
        Set<String> skillNames = new LinkedHashSet<>();
        Set<String> agentNames = new LinkedHashSet<>();
        for (Unit p : scan(platformLayout)) {
            String name = p.name() == null || p.name().isBlank() ? p.expectedName() : p.name();
            (p.kind() == Kind.SKILL ? skillNames : agentNames).add(name);
        }
        for (Unit u : units) {
            String name = u.name();
            if (name == null) {
                continue;
            }
            if ((u.kind() == Kind.SKILL ? skillNames : agentNames).contains(name)) {
                out.add(LintFinding.fail(LintCodes.PLATFORM_NAME_REUSE, u.rel(), (u.kind() == Kind.SKILL ? "skill" : "agent")
                        + " name '" + name + "' is used by the platform plugin (DD-13)"));
            }
        }
        Path platformJson = platformLayout.pluginRoot().resolve("plugin.json");
        if (pluginJson != null && Files.isRegularFile(platformJson)) {
            try {
                String platformName = Json.parse(TextFiles.read(platformJson)).path("name").asText("");
                String own = pluginJson.path("name").asText("");
                if (!platformName.isBlank() && platformName.equals(own)) {
                    out.add(LintFinding.fail(LintCodes.PLATFORM_NAME_REUSE, rel(layout.kitRoot(),
                            layout.pluginRoot().resolve("plugin.json")), "plugin name '" + own + "' is the platform plugin's"));
                }
            } catch (RuntimeException e) {
                // an unreadable platform plugin.json is not this kit's fault
            }
        }
    }

    private void checkTeamYaml(KitLayout layout, List<LintFinding> out) {
        Path file = layout.kitRoot().resolve("team.yaml");
        if (!Files.isRegularFile(file)) {
            out.add(LintFinding.warn(LintCodes.TEAM_YAML, "team.yaml", "the kit has no team.yaml"));
            return;
        }
        Map<String, Object> team;
        try {
            team = Json.readYamlMap(file);
        } catch (RuntimeException e) {
            out.add(LintFinding.fail(LintCodes.TEAM_YAML, "team.yaml", "team.yaml does not parse: " + e.getMessage()));
            return;
        }
        for (String w : Config.of(Map.of(), team, Map.of()).warnings()) {
            out.add(LintFinding.warn(LintCodes.TEAM_YAML, "team.yaml", w));
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    // ---- writing (A-29) ----------------------------------------------------------------------------------------

    /**
     * The kit's instructions to the models: every Markdown file under {@code skills/} and {@code agents/}, and a team
     * kit's {@code instructions/}. Each must score at least {@link LintOptions#minWritingScore()} percent
     * ({@link WritingCheck}).
     */
    private void checkWriting(KitLayout layout, LintOptions options, List<LintFinding> out) {
        List<Path> files = new ArrayList<>();
        for (Path folder : List.of(layout.pluginRoot().resolve("skills"), layout.pluginRoot().resolve("agents"),
                layout.kitRoot().resolve("instructions"))) {
            if (!Files.isDirectory(folder)) {
                continue;
            }
            try (Stream<Path> s = Files.walk(folder)) {
                s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".md")).sorted().forEach(files::add);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        Path instructions = layout.kitRoot().resolve("instructions").toAbsolutePath().normalize();
        for (Path file : files) {
            String text = TextFiles.read(file);
            WritingCheck.Score score = WritingCheck.score(text);
            if (!score.meets(options.minWritingScore())) {
                out.add(LintFinding.fail(LintCodes.WRITING, rel(layout.kitRoot(), file), writingMessage(score,
                        options.minWritingScore())));
            }
            int lines = countLines(text);
            if (file.toAbsolutePath().normalize().startsWith(instructions) && lines > LintCodes.INSTRUCTION_LINES) {
                out.add(LintFinding.warn(LintCodes.INSTRUCTIONS_BUDGET, rel(layout.kitRoot(), file), lines
                        + " lines, over " + LintCodes.INSTRUCTION_LINES + ": every brief inlines this file in full. Write a "
                        + "standard that holds only for some features as a microskill instead (DD-31, rule 6)"));
            }
        }
    }

    /** The score, then the first three sentences that fail, with their rules. */
    static String writingMessage(WritingCheck.Score score, double min) {
        StringBuilder sb = new StringBuilder();
        sb.append(score.percent()).append("% of its sentences (").append(score.passing()).append(" of ")
                .append(score.sentences()).append(") follow the writing rules; at least ").append(min)
                .append("% must (aisdlc lint-writing shows each one)");
        score.findings().stream().limit(3).forEach(f -> sb.append("; line ").append(f.line()).append(" ")
                .append(String.join(", ", f.codes())).append(": \"").append(f.text()).append('"'));
        return sb.toString();
    }

    private static KitLayout layoutOf(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            throw AisdlcException.usage("folder not found: " + dir);
        }
        return KitLayout.of(dir);
    }

    /** Every {@code .md} file under the folder, at any depth, in name order. */
    private static List<Path> markdownUnder(Path folder) {
        try (Stream<Path> s = Files.walk(folder)) {
            return s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".md")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Path> sorted(Path folder) {
        try (Stream<Path> s = Files.list(folder)) {
            return s.sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String rel(Path base, Path file) {
        return base.relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    /** Lines in the text; a final line end does not start another line. */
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
}
