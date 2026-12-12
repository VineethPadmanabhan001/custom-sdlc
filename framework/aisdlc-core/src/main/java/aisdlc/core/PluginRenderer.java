package aisdlc.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Copies the platform plugin to an install folder, writing each agent's model from the platform's tiers (D-058).
 *
 * <p>Only the {@code model:} line in an agent file's front matter changes. An agent the platform does not map keeps
 * the model its file names. Setup and update install the rendered copy, so the CLI and the UI read the same model.
 */
public final class PluginRenderer {

    private static final Pattern NAME = Pattern.compile("(?m)^name:\\s*(\\S+)\\s*$");
    private static final Pattern MODEL = Pattern.compile("(?m)^model:[ \\t]*(\\S+)[ \\t]*$");

    /** One agent file whose model was written. */
    public record Change(String agent, String from, String to) { }

    private final ModelResolver resolver;

    public PluginRenderer(ModelResolver resolver) {
        this.resolver = resolver;
    }

    /**
     * Renders {@code source} into {@code target}. The target must not exist, or must be empty.
     *
     * @return the agent files whose model differs from the source
     */
    public List<Change> render(Path source, Path target) {
        if (!Files.isDirectory(source)) {
            throw AisdlcException.usage("plugin folder not found: " + source);
        }
        try {
            if (Files.exists(target)) {
                try (Stream<Path> s = Files.list(target)) {
                    if (s.findAny().isPresent()) {
                        throw AisdlcException.refused("target folder is not empty: " + target);
                    }
                }
            }
            List<Change> changes = new ArrayList<>();
            try (Stream<Path> walk = Files.walk(source)) {
                for (Path p : (Iterable<Path>) walk::iterator) {
                    Path rel = source.relativize(p);
                    Path out = target.resolve(rel.toString());
                    if (Files.isDirectory(p)) {
                        Files.createDirectories(out);
                    } else if (isAgentFile(rel)) {
                        String text = Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
                        String rendered = renderAgent(text, rel, changes);
                        TextFiles.write(out, rendered);
                    } else {
                        Files.createDirectories(out.getParent());
                        Files.copy(p, out);
                    }
                }
            }
            return changes;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Returns the agent text with its model line set from the platform tiers. */
    String renderAgent(String text, Path rel, List<Change> changes) {
        String frontMatter = frontMatter(text, rel);
        Matcher name = NAME.matcher(frontMatter);
        String agent = name.find() ? name.group(1) : stripSuffix(rel.getFileName().toString());
        Matcher model = MODEL.matcher(frontMatter);
        if (!model.find()) {
            throw AisdlcException.usage("agent file has no model line: " + rel);
        }
        String from = model.group(1);
        String to = resolver.resolve(agent, from);
        if (to.equals(from)) {
            return text;
        }
        changes.add(new Change(agent, from, to));
        String newFront = frontMatter.substring(0, model.start(1)) + to + frontMatter.substring(model.end(1));
        return newFront + text.substring(frontMatter.length());
    }

    /** The front matter of an LF-only text, without the closing fence. */
    private static String frontMatter(String text, Path rel) {
        if (!text.startsWith("---\n")) {
            throw AisdlcException.usage("agent file has no front matter: " + rel);
        }
        int end = text.indexOf("\n---", 4);
        if (end < 0) {
            throw AisdlcException.usage("agent file front matter is not closed: " + rel);
        }
        return text.substring(0, end);
    }

    private static boolean isAgentFile(Path rel) {
        return rel.getNameCount() >= 2 && rel.getName(rel.getNameCount() - 2).toString().equals("agents")
                && rel.getFileName().toString().endsWith(".md");
    }

    private static String stripSuffix(String fileName) {
        return fileName.replaceFirst("(\\.agent)?\\.md$", "");
    }
}
