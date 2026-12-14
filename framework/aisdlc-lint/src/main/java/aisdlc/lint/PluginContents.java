package aisdlc.lint;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What a team kit's plugin may hold (review A18): {@code plugin.json}, {@code skills/} and {@code agents/} with their
 * references, and Markdown files at its root. Everything else is refused: {@code hooks.json} and {@code .mcp.json}
 * anywhere, scripts, jars, links. {@code lint-kit --team} reports what is outside; setup and update copy only
 * {@link #allowed}, so what is installed is what was linted.
 *
 * @param allowed    the files to lint and install, relative to the plugin folder, with {@code /}
 * @param violations the files that must not be there
 */
public record PluginContents(List<String> allowed, List<Violation> violations) {

    /** A file that is not allowed; {@code hook} is true for {@code hooks.json} and {@code .mcp.json}. */
    public record Violation(String path, boolean hook, String reason) { }

    /** File kinds a skill or an agent may keep as references. */
    private static final Set<String> REFERENCE_KINDS = Set.of("md", "txt", "json", "yaml", "yml", "csv");
    /**
     * Top-level entries of a kit that has no {@code plugin/} folder: they belong to the kit, not to the plugin. The
     * {@code knowledge/} folder is the kit's (slice 2): its own rules check it, and it is never copied into the plugin.
     */
    private static final Set<String> KIT_ENTRIES = Set.of(".git", "team.yaml", "instructions", "templates",
            KitLayout.BUDGET_FILE, ".gitignore", ".gitattributes", KitLayout.KNOWLEDGE_DIR);

    public static PluginContents of(KitLayout layout) {
        Path root = layout.pluginRoot();
        boolean flat = root.equals(layout.kitRoot());
        List<String> allowed = new ArrayList<>();
        List<Violation> violations = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : (Iterable<Path>) walk.sorted()::iterator) {
                if (p.equals(root)) {
                    continue;
                }
                String rel = root.relativize(p).toString().replace('\\', '/');
                String first = rel.contains("/") ? rel.substring(0, rel.indexOf('/')) : rel;
                if (flat && KIT_ENTRIES.contains(first)) {
                    continue;
                }
                boolean link = Files.isSymbolicLink(p);
                if (Files.isDirectory(p) && !link) {
                    continue;
                }
                String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (name.equals("hooks.json") || name.equals(".mcp.json")) {
                    violations.add(new Violation(rel, true, "a team kit must not have " + name + " (hooks and MCP servers)"));
                } else if (link) {
                    violations.add(new Violation(rel, false, "a link is not allowed in a team kit's plugin"));
                } else if (first.equals("hooks")) {
                    // reported once, as the folder, by the hooks check
                    continue;
                } else if (isAllowed(rel, first, name)) {
                    allowed.add(rel);
                } else {
                    violations.add(new Violation(rel, false, "a team kit's plugin may hold plugin.json, skills, agents and"
                            + " their references only"));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new PluginContents(List.copyOf(allowed), List.copyOf(violations));
    }

    private static boolean isAllowed(String rel, String first, String name) {
        if (!rel.contains("/")) {
            return name.equals("plugin.json") || name.equals(KitLayout.BUDGET_FILE) || name.endsWith(".md");
        }
        if (first.equals("skills") || first.equals("agents")) {
            int dot = name.lastIndexOf('.');
            return dot > 0 && REFERENCE_KINDS.contains(name.substring(dot + 1));
        }
        return false;
    }
}
