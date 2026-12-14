package aisdlc.knowledge;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.UserHome;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds the knowledge sources on this machine (design section 14.4.7; slice 2 spec section 8.5). It reads folders and
 * runs {@code git rev-parse HEAD}; it clones nothing (setup and update do that).
 */
public final class KnowledgeSources {

    /** The folder of a source repo that holds the microskills. */
    public static final String FOLDER = "knowledge";

    /** The sources found, in search order, and a warning for each one that was skipped. */
    public record Located(List<KnowledgeSource> sources, List<String> warnings) {
        public Located {
            sources = List.copyOf(sources);
            warnings = List.copyOf(warnings);
        }
    }

    private KnowledgeSources() {
    }

    /**
     * The sources of {@code knowledge.sources}, in their listed order, each read from its clone
     * ({@code home.knowledgeSourceDir(name)/knowledge}), then the team kit's {@code knowledge/} as {@code team}, last. A
     * source whose clone is missing is skipped with a warning; so is an entry with no usable name, or a name used
     * twice. A team kit with no {@code knowledge/} folder is skipped without one (most kits have none yet).
     *
     * @param config  the merged configuration ({@code knowledge.sources})
     * @param home    the user home; null when there is none (then only the team kit is found)
     * @param teamDir the team kit's root; null when there is no team kit
     */
    public static Located locate(Config config, UserHome home, Path teamDir) {
        List<KnowledgeSource> out = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        int index = 0;
        for (Object entry : config.getList("knowledge.sources")) {
            index++;
            if (!(entry instanceof Map<?, ?> map)) {
                warnings.add("knowledge.sources entry " + index + " is not a { name, url } map; skipped");
                continue;
            }
            Object rawName = map.get("name");
            String name = rawName == null ? null : String.valueOf(rawName).strip();
            if (name == null || name.isEmpty()) {
                warnings.add("knowledge.sources entry " + index + " has no name; skipped");
                continue;
            }
            if (name.equals(KnowledgeSource.TEAM)) {
                warnings.add("knowledge source '" + name + "': the name 'team' is the team kit's; skipped");
                continue;
            }
            if (!names.add(name)) {
                warnings.add("knowledge source '" + name + "' is listed twice; the second entry is skipped");
                continue;
            }
            if (home == null) {
                warnings.add("knowledge source '" + name + "' skipped: there is no user home to find its clone in");
                continue;
            }
            Path repo;
            try {
                repo = home.knowledgeSourceDir(name);
            } catch (AisdlcException e) {
                warnings.add("knowledge source '" + name + "' skipped: the name must be lower-case letters, digits and"
                        + " hyphens, at most 40 characters, and not 'catalogue'");
                continue;
            }
            Path folder = repo.resolve(FOLDER);
            if (!Files.isDirectory(folder)) {
                warnings.add("knowledge source '" + name + "' skipped: no clone with a knowledge folder at " + repo
                        + " (aisdlc setup or update clones it)");
                continue;
            }
            out.add(new KnowledgeSource(name, folder, commit(repo), out.size()));
        }
        if (teamDir != null) {
            Path folder = teamDir.resolve(FOLDER);
            if (Files.isDirectory(folder)) {
                out.add(new KnowledgeSource(KnowledgeSource.TEAM, folder, commit(teamDir), out.size()));
            }
        }
        return new Located(out, warnings);
    }

    /** A source made from any folder (a test, or {@code lint-kit} on a checkout): its commit is read the same way. */
    public static KnowledgeSource of(String name, Path repoRoot, int order) {
        Path root = repoRoot.toAbsolutePath().normalize();
        return new KnowledgeSource(name, root.resolve(FOLDER), commit(root), order);
    }

    /** The repo's commit at HEAD when the folder is a git repo of its own (it holds {@code .git}); else null. */
    public static String commit(Path repoRoot) {
        if (repoRoot == null || !Files.exists(repoRoot.resolve(".git"))) {
            return null;
        }
        try {
            return new Git(repoRoot).headCommit();
        } catch (AisdlcException e) {
            return null;
        }
    }
}
