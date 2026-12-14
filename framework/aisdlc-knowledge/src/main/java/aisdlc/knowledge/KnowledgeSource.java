package aisdlc.knowledge;

import java.nio.file.Path;

/**
 * One knowledge source (design section 14.4.7): a {@code knowledge/} folder at the root of a git repo. The sources of
 * {@code knowledge.sources} come first, in their listed order; the team kit's folder is {@link #TEAM}, last.
 *
 * @param name   the source's name: its {@code knowledge.sources} name, or {@code team}
 * @param folder {@code <repo root>/knowledge}
 * @param commit the repo's commit at HEAD; null when the folder is not in a git repo of its own
 * @param order  its place in the search order, from 0; the earlier source wins a clash of IDs (DD-13)
 */
public record KnowledgeSource(String name, Path folder, String commit, int order) {

    /** The team kit's source name. */
    public static final String TEAM = "team";

    public KnowledgeSource {
        folder = folder.toAbsolutePath().normalize();
    }

    /** The repo root: the folder above {@code knowledge/}. */
    public Path root() {
        return folder.getParent();
    }
}
