package aisdlc.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Template lookup and rendering. A name such as {@code briefs/grill-round.md} resolves to the repo's
 * {@code .aisdlc/templates/<name>}, else the team kit's {@code templates/<name>}, else the platform's.
 * Rendering replaces {@code {{key}}} placeholders and nothing else; there is no logic in templates.
 */
public final class Templates {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z0-9_.-]+)\\s*}}");

    private final Paths paths;
    private final Locations locations;

    public Templates(Path repoRoot, Locations locations) {
        this.paths = new Paths(repoRoot);
        this.locations = locations;
    }

    /** Templates for a repo, with locations from the environment. */
    public static Templates of(Path repoRoot) {
        return new Templates(repoRoot, Locations.fromEnvironment());
    }

    /** The file that wins for this name, or null when no level has it. */
    public Path find(String name) {
        checkName(name);
        Path[] candidates = {
            paths.repoTemplatesDir().resolve(name),
            locations.teamFile("templates/" + name),
            locations.platformFile("templates/" + name)
        };
        for (Path c : candidates) {
            if (c != null && Files.isRegularFile(c)) {
                return c;
            }
        }
        return null;
    }

    public boolean exists(String name) {
        return find(name) != null;
    }

    /** The file that wins for this name; an internal error (exit 4) when no level has it. */
    public Path resolve(String name) {
        Path p = find(name);
        if (p == null) {
            throw AisdlcException.internal("template '" + name + "' not found in .aisdlc/templates, the team kit or the platform home");
        }
        return p;
    }

    public String read(String name) {
        return TextFiles.read(resolve(name));
    }

    /**
     * Reads the template and replaces each {@code {{key}}} that has an entry in {@code values}. A placeholder with no
     * entry stays as it is. Replacement is one pass: text inside a value is never expanded again.
     */
    public String render(String name, Map<String, String> values) {
        return renderText(read(name), values);
    }

    public static String renderText(String text, Map<String, String> values) {
        Matcher m = PLACEHOLDER.matcher(TextFiles.normalizeNewlines(text));
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = values.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static void checkName(String name) {
        if (name == null || name.isBlank() || name.startsWith("/") || name.startsWith("\\")
                || name.contains("..") || name.contains(":") || name.contains("\\")) {
            throw AisdlcException.internal("invalid template name: " + name);
        }
    }
}
