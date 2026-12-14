package aisdlc.knowledge;

import aisdlc.core.Git;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builds microskills and knowledge sources in a temp folder for the tests. */
final class Fx {

    private Fx() {
    }

    static final String BODY = """
            # A skill

            ## Use when
            The service calls the system.

            ## Questions
            - What does the service do when the system is down?

            ## Must
            M1. Use the approved client.
            M2. Set a timeout on every call.

            ## How
            Use the client library with its default settings.

            ## Check
            M1: The code uses the approved client.
            M2: Each call has a timeout.
            """;

    /** The metadata of a clean skill: an ID and a kind. Add or replace keys with {@link #with}. */
    static Map<String, String> meta(String id) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("aisdlc-id", id);
        m.put("aisdlc-kind", "integration");
        return m;
    }

    static Map<String, String> with(Map<String, String> meta, String key, String value) {
        Map<String, String> m = new LinkedHashMap<>(meta);
        if (value == null) {
            m.remove(key);
        } else {
            m.put(key, value);
        }
        return m;
    }

    /** A SKILL.md: front matter with the name from the ID, then the body. */
    static String md(String id, Map<String, String> meta, String body) {
        StringBuilder sb = new StringBuilder("---\n");
        sb.append("name: ").append(id.replace('.', '-')).append('\n');
        sb.append("description: Works with ").append(id).append(" in a Spring Boot service.\n");
        sb.append("metadata:\n");
        meta.forEach((k, v) -> sb.append("  ").append(k).append(": \"").append(v).append("\"\n"));
        sb.append("---\n");
        sb.append(body);
        return sb.toString();
    }

    static String md(String id) {
        return md(id, meta(id), BODY);
    }

    /** Writes a skill in {@code <knowledge>/<id with a hyphen>/SKILL.md}; returns that file. */
    static Path skill(Path knowledge, String id, Map<String, String> meta, String body) {
        Path file = knowledge.resolve(id.replace('.', '-')).resolve("SKILL.md");
        write(file, md(id, meta, body));
        return file;
    }

    static Path skill(Path knowledge, String id) {
        return skill(knowledge, id, meta(id), BODY);
    }

    /** A skill that requires others. */
    static Path requiring(Path knowledge, String id, String requires) {
        return skill(knowledge, id, with(meta(id), "aisdlc-requires", requires), BODY);
    }

    static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static KnowledgeSource source(String name, Path repoRoot, int order) {
        return KnowledgeSources.of(name, repoRoot, order);
    }

    /** Commits everything in a work repo, then makes a bare clone of it beside it, as a source's real repo. */
    static Path bare(Path work, Path bare) {
        Git git = Files.isDirectory(work.resolve(".git")) ? new Git(work) : Git.init(work);
        git.run("add", "-A");
        git.commit("knowledge");
        new Git(work).run("clone", "-q", "--bare", work.toString(), bare.toString());
        return bare;
    }

    /** Clones a repo into a folder, as setup clones a source into the user home. */
    static void cloneInto(Path from, Path to) {
        new Git(from.getParent()).run("clone", "-q", from.toString(), to.toString());
    }
}
