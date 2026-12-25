package aisdlc.vcs;

import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * A clone of another repo of this repo's Azure DevOps project, next to this one or in the developer's folder for clones
 * ({@link #folderFor}; DD-33, design section 16.3; DD-34; D-090). The one place for {@code aisdlc clone} and the library
 * work of the engine:
 * <ul>
 *   <li>the address is this repo's remote with only the repo name changed ({@link AdoLinks#siblingCloneUrl}), so it
 *       cannot leave the remote's host, organisation or project;</li>
 *   <li>a folder that holds a clone of that repo already (its remote names the same repo, in any address form) is used
 *       as it is;</li>
 *   <li>a clone that fails, or that git's time limit cuts off, leaves no folder behind (review W17): the next try does
 *       not take a half-made folder for a clone.</li>
 * </ul>
 * Only the jar clones. Agents never do: no agent role may run {@code aisdlc clone}, and the guard refuses {@code git clone}.
 */
public final class SiblingClone {

    /** What {@link #ensure} found or did. */
    public enum Kind {
        /** Cloned now. */
        CLONED,
        /** The folder holds a clone of this repo already. */
        FOUND,
        /** This repo has no such remote. */
        NO_REMOTE,
        /** This repo's remote is not an Azure DevOps address, so the library's address cannot be built. */
        NOT_ADO,
        /** The folder exists, and is not a clone of the repo. */
        OTHER_FOLDER,
        /** git could not clone. */
        FAILED
    }

    /** {@code problem} is git's message or the reason, for the kinds that are not {@link #ok}. */
    public record Result(Kind kind, String repo, String url, Path folder, String problem) {
        public boolean ok() {
            return kind == Kind.CLONED || kind == Kind.FOUND;
        }
    }

    private SiblingClone() {
    }

    /** {@code <parent folder of root>\<repo>}. */
    public static Path besideRepo(Path root, String repo) {
        return root.toAbsolutePath().normalize().getParent().resolve(repo).normalize();
    }

    /**
     * Where a clone of {@code repo} goes when no folder is named: {@code <cloneDir>\<repo>} when the developer chose a
     * folder for clones ({@code aisdlc setup --clone-dir}, D-090), else beside this repo.
     */
    public static Path folderFor(Path root, String repo, Path cloneDir) {
        return cloneDir == null ? besideRepo(root, repo) : cloneDir.toAbsolutePath().normalize().resolve(repo).normalize();
    }

    /**
     * Makes sure {@code folder} holds a clone of {@code repo}: finds it, or clones it from the address built from this
     * repo's remote {@code remoteName}.
     */
    public static Result ensure(Path root, ProcessRunner runner, String remoteName, String repo, Path folder) {
        GitCli here = new GitCli(root, runner);
        Optional<String> origin = here.tryOut("remote", "get-url", remoteName);
        String url = origin.flatMap(o -> AdoLinks.siblingCloneUrl(o, repo)).orElse(null);
        if (Files.exists(folder)) {
            if (!Files.exists(folder.resolve(".git"))) {
                return new Result(Kind.OTHER_FOLDER, repo, url, folder, folder + " exists, and it is not a git clone");
            }
            GitCli there = new GitCli(folder, runner);
            for (String name : List.of(remoteName, "origin")) {
                Optional<String> theirs = there.tryOut("remote", "get-url", name);
                if (theirs.isPresent() && namesRepo(theirs.get(), repo)) {
                    return new Result(Kind.FOUND, repo, theirs.get(), folder, null);
                }
            }
            return new Result(Kind.OTHER_FOLDER, repo, url, folder, folder + " is a clone of another repo, not of " + repo);
        }
        if (origin.isEmpty()) {
            return new Result(Kind.NO_REMOTE, repo, null, folder, "this repo has no remote '" + remoteName + "'");
        }
        if (url == null) {
            return new Result(Kind.NOT_ADO, repo, null, folder, "this repo's remote is not an Azure DevOps address");
        }
        var r = here.run("clone", "--quiet", url, folder.toString());
        if (!r.ok()) {
            deleteTree(folder);
            return new Result(Kind.FAILED, repo, url, folder, GitCli.message(r) + (r.timedOut() ? " (git timed out)" : ""));
        }
        return new Result(Kind.CLONED, repo, url, folder, null);
    }

    /** True when the remote address ends in the repo's name (case ignored, with or without {@code .git}). */
    static boolean namesRepo(String address, String repo) {
        String a = address.strip().replace('\\', '/');
        while (a.endsWith("/")) {
            a = a.substring(0, a.length() - 1);
        }
        int cut = Math.max(a.lastIndexOf('/'), a.lastIndexOf(':'));
        String last = a.substring(cut + 1);
        if (last.toLowerCase(Locale.ROOT).endsWith(".git")) {
            last = last.substring(0, last.length() - 4);
        }
        return last.equalsIgnoreCase(repo);
    }

    /** Removes a half-made clone: only the folder this class was about to create. Git's object files are read-only. */
    private static void deleteTree(Path folder) {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                p.toFile().setWritable(true);
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    // best effort; a folder left behind is named in the next try's message
                }
            });
        } catch (IOException | RuntimeException e) {
            // best effort
        }
    }
}
