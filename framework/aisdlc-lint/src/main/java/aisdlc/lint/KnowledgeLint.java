package aisdlc.lint;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.knowledge.KnowledgeCodes;
import aisdlc.knowledge.MicroskillParser;
import aisdlc.knowledge.Problem;
import aisdlc.knowledge.RequiresGraph;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The knowledge rules of {@code lint-kit} (slice 2 spec section 8.4; design section 14.4.7, T-11), for a kit's
 * {@code knowledge/} folder or a knowledge-only repo. Each skill is read by {@link MicroskillParser}; this class adds
 * what needs the folder: file types and scripts, folders without a {@code SKILL.md}, duplicate IDs, {@code requires}
 * that do not resolve, cycles, and plain English.
 *
 * <p>Severity: a safety finding fails; a structure or quality finding warns. {@code --strict} (applied by
 * {@link KitLinter}) makes every finding a failure.
 */
final class KnowledgeLint {

    /** Extensions of scripts and programs: {@code knowledge-script}, not just a wrong file type. */
    static final Set<String> SCRIPT_TYPES = Set.of("ps1", "psm1", "psd1", "ps1xml", "sh", "bash", "zsh", "fish", "cmd",
            "bat", "com", "exe", "dll", "so", "dylib", "msi", "scr", "vbs", "vbe", "js", "mjs", "cjs", "ts", "jse", "wsf",
            "py", "pyw", "rb", "pl", "php", "lua", "jar", "class", "war", "groovy", "kts", "gradle", "reg", "lnk");

    /** File names that configure hooks or MCP servers. */
    static final Set<String> HOOK_FILES = Set.of("hooks.json", ".mcp.json", "mcp.json");

    /** Top-level keys of a JSON or YAML file that configure hooks or MCP servers. */
    static final Set<String> HOOK_KEYS = Set.of("hooks", "mcpservers", "mcp-servers", "mcp_servers");

    /** Files with no type that a git repo keeps for its own use; harmless anywhere. */
    static final Set<String> GIT_FILES = Set.of(".gitkeep", ".gitignore");

    private KnowledgeLint() {
    }

    /** Adds the findings for {@code <kit root>/knowledge}; nothing when the kit has no such folder. */
    static void check(KitLayout layout, LintOptions options, List<LintFinding> out) {
        Path root = layout.knowledgeRoot();
        if (!Files.isDirectory(root)) {
            return;
        }
        Path kit = layout.kitRoot();
        checkFiles(kit, root, out);

        Map<String, String> firstById = new LinkedHashMap<>();
        Map<String, List<String>> requires = new LinkedHashMap<>();
        Map<String, String> fileOf = new LinkedHashMap<>();
        for (Path folder : children(root)) {
            Path md = folder.resolve("SKILL.md");
            if (!Files.isRegularFile(md)) {
                out.add(warn(KnowledgeCodes.SECTION, rel(kit, folder) + "/", "a skill folder must hold a SKILL.md"
                        + " (each folder of knowledge/ is one microskill)"));
                continue;
            }
            String file = rel(kit, md);
            MicroskillParser.Parsed parsed = MicroskillParser.parse(md);
            for (Problem p : parsed.problems()) {
                out.add(finding(p.code(), file, p.message()));
            }
            String id = parsed.skill().id();
            if (id == null || id.isBlank()) {
                continue;
            }
            String first = firstById.putIfAbsent(id, file);
            if (first != null) {
                out.add(warn(KnowledgeCodes.DUPLICATE, file, "ID '" + id + "' is already used by " + first));
                continue;
            }
            requires.put(id, parsed.skill().requires());
            fileOf.put(id, file);
        }

        RequiresGraph graph = new RequiresGraph(requires);
        for (Map.Entry<String, List<String>> m : graph.missing(options.knownSkillIds()).entrySet()) {
            for (String id : m.getValue()) {
                out.add(warn(KnowledgeCodes.REQUIRES, fileOf.get(m.getKey()), "requires '" + id + "', which is not in this"
                        + " source" + (options.knownSkillIds().isEmpty() ? "" : " or another source on this machine")));
            }
        }
        for (Map.Entry<String, List<String>> c : graph.cycles().entrySet()) {
            out.add(warn(KnowledgeCodes.CYCLE, fileOf.get(c.getKey()), "its requires come back to it: "
                    + String.join(" -> ", c.getValue())));
        }

        checkWriting(kit, root, options, out);
    }

    /** Safety: only the allowed file types; no script, hook, MCP server configuration or link. */
    private static void checkFiles(Path kit, Path root, List<LintFinding> out) {
        List<Path> all;
        try (Stream<Path> walk = Files.walk(root)) {
            all = walk.sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (Path p : all) {
            if (p.equals(root)) {
                continue;
            }
            String rel = rel(kit, p);
            String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
            if (Files.isSymbolicLink(p)) {
                out.add(fail(KnowledgeCodes.FILE_TYPE, rel, "a link is not allowed under knowledge/"));
                continue;
            }
            if (Files.isDirectory(p)) {
                if (name.equals("hooks")) {
                    out.add(fail(KnowledgeCodes.SCRIPT, rel, "a hooks folder is not allowed under knowledge/"));
                }
                continue;
            }
            if (HOOK_FILES.contains(name)) {
                out.add(fail(KnowledgeCodes.SCRIPT, rel, name + " is not allowed under knowledge/ (no hooks and no MCP servers)"));
                continue;
            }
            if (GIT_FILES.contains(name)) {
                continue;
            }
            int dot = name.lastIndexOf('.');
            String type = dot > 0 ? name.substring(dot + 1) : "";
            if (SCRIPT_TYPES.contains(type)) {
                out.add(fail(KnowledgeCodes.SCRIPT, rel, "a script or program is not allowed under knowledge/; write a code"
                        + " sample as a .md file"));
            } else if (!KnowledgeCodes.FILE_TYPES.contains(type)) {
                out.add(fail(KnowledgeCodes.FILE_TYPE, rel, "only " + String.join(", ", KnowledgeCodes.FILE_TYPES)
                        + " files may be under knowledge/"));
            } else if (type.equals("json") || type.equals("yaml") || type.equals("yml")) {
                String key = hookKey(p, type);
                if (key != null) {
                    out.add(fail(KnowledgeCodes.SCRIPT, rel, "holds '" + key + "', which configures hooks or MCP servers;"
                            + " that is not allowed under knowledge/"));
                }
            }
        }
    }

    /** A top-level key of the file that configures hooks or MCP servers; null when there is none or it does not parse. */
    private static String hookKey(Path file, String type) {
        try {
            String text = TextFiles.read(file);
            JsonNode node = type.equals("json") ? Json.parse(text) : Json.parseYaml(text);
            if (node == null || !node.isObject()) {
                return null;
            }
            List<String> keys = new ArrayList<>();
            node.fieldNames().forEachRemaining(keys::add);
            return keys.stream().filter(k -> HOOK_KEYS.contains(k.toLowerCase(Locale.ROOT))).findFirst().orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Quality: every {@code .md} file of a skill folder is plain English (D-067). */
    private static void checkWriting(Path kit, Path root, LintOptions options, List<LintFinding> out) {
        for (Path folder : children(root)) {
            List<Path> files;
            try (Stream<Path> walk = Files.walk(folder)) {
                files = walk.filter(p -> Files.isRegularFile(p) && !Files.isSymbolicLink(p)
                        && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".md")).sorted().toList();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            for (Path file : files) {
                WritingCheck.Score score = WritingCheck.score(TextFiles.read(file));
                if (!score.meets(options.minWritingScore())) {
                    out.add(warn(LintCodes.WRITING, rel(kit, file), KitLinter.writingMessage(score, options.minWritingScore())));
                }
            }
        }
    }

    /** The sub-folders of {@code knowledge/}, by name, without hidden ones. */
    private static List<Path> children(Path root) {
        try (Stream<Path> s = Files.list(root)) {
            return s.filter(p -> Files.isDirectory(p) && !Files.isSymbolicLink(p))
                    .filter(p -> !p.getFileName().toString().startsWith("."))
                    .sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A finding of the code's group: safety fails, structure and quality warn. */
    static LintFinding finding(String code, String file, String message) {
        return KnowledgeCodes.isSafety(code) ? fail(code, file, message) : warn(code, file, message);
    }

    private static LintFinding fail(String code, String file, String message) {
        return LintFinding.fail(code, file, message);
    }

    private static LintFinding warn(String code, String file, String message) {
        return LintFinding.warn(code, file, message);
    }

    private static String rel(Path base, Path file) {
        return base.relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }
}
