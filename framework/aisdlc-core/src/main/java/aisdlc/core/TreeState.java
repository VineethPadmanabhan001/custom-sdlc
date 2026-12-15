package aisdlc.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The state of the working tree as git sees it, without touching the real index (spec sections 8.5 and 9.2): the tree
 * hash, saving an attempt under a ref, and restoring the tree to a start commit.
 *
 * <p>Every operation leaves out the feature folder ({@code docs/aisdlc/<feature>}), which the agents may legitimately
 * change (questions raised during an attempt must survive a restore). {@code .aisdlc/local} is always ignored by git in
 * a started repo ({@code aisdlc start} adds it to {@code .git/info/exclude}); it holds this class's own temporary index,
 * and a restore never cleans it even in a repo that does not ignore it. Ignored files are never part of a
 * hash or a snapshot and are never deleted by a restore. The contract folder is part of all three.
 */
public final class TreeState {

    /** A saved attempt: the ref, the snapshot commit, and its tree. */
    public record Saved(String ref, String commit, String tree) {
    }

    private final Git git;
    private final Paths paths;

    public TreeState(Path repoRoot) {
        this.git = new Git(repoRoot);
        this.paths = new Paths(repoRoot);
    }

    public Git git() {
        return git;
    }

    // ---- hash ----

    /**
     * The git tree ID of HEAD plus every change in the tree outside the feature folder: modified, deleted and untracked
     * files; ignored files left out. {@code feature} may be null to leave out no feature folder.
     */
    public String hash(String feature) {
        Path index = paths.treeIndex();
        try {
            Files.createDirectories(index.getParent());
            return buildTree(feature, index);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot prepare " + index + ": " + e.getMessage(), e);
        } finally {
            try {
                Files.deleteIfExists(index);
            } catch (IOException e) {
                // leave it: the next run replaces it
            }
        }
    }

    private String buildTree(String feature, Path index) throws IOException {
        Files.deleteIfExists(index);
        Map<String, String> env = Map.of("GIT_INDEX_FILE", index.toString());
        if (git.headCommit() != null) {
            check(git.execWithEnv(env, "read-tree", "HEAD"), "read-tree");
        }
        List<String> add = new ArrayList<>(List.of("add", "-A", "--", "."));
        // .aisdlc/local is not excluded here: git refuses an exclude that names an ignored path, and the folder is ignored
        add.addAll(featureExclude(feature));
        check(git.execWithEnv(env, add.toArray(new String[0])), "add");
        Git.Result r = git.execWithEnv(env, "write-tree");
        check(r, "write-tree");
        return r.out().trim();
    }

    /** The tree ID of a commit (or any tree-ish). */
    public String treeOf(String commit) {
        Git.Result r = git.exec("rev-parse", "--verify", "-q", commit + "^{tree}");
        check(r, "rev-parse " + commit);
        return r.out().trim();
    }

    /** True when the tree outside the feature folder is the tree of {@code startCommit}: nothing was changed. */
    public boolean unchangedSince(String startCommit, String feature) {
        return hash(feature).equals(treeOf(startCommit));
    }

    // ---- snapshot ----

    /**
     * Saves the tree under {@code refs/aisdlc/attempts/<feature>/<work id>/<n>}: a commit of the tree hash's tree, with
     * {@code startCommit} as its parent. The ref is local and is never pushed.
     */
    public Saved snapshot(String workId, int n, String startCommit, String feature) {
        String ref = Paths.attemptRef(feature, workId, n);
        String tree = hash(feature);
        Map<String, String> env = Map.of(
                "GIT_AUTHOR_NAME", "aisdlc", "GIT_AUTHOR_EMAIL", "aisdlc@aisdlc.invalid",
                "GIT_COMMITTER_NAME", "aisdlc", "GIT_COMMITTER_EMAIL", "aisdlc@aisdlc.invalid");
        Git.Result c = git.execWithEnv(env, "commit-tree", tree, "-p", startCommit, "-m",
                "aisdlc attempt " + n + " of " + workId);
        check(c, "commit-tree");
        String commit = c.out().trim();
        check(git.exec("update-ref", ref, commit), "update-ref");
        return new Saved(ref, commit, tree);
    }

    public boolean refExists(String ref) {
        return git.exec("show-ref", "--verify", "--quiet", ref).exitCode() == 0;
    }

    /** The commit a ref points at, or null. */
    public String resolve(String ref) {
        Git.Result r = git.exec("rev-parse", "--verify", "-q", ref);
        return r.exitCode() == 0 ? r.out().trim() : null;
    }

    public void deleteRef(String ref) {
        git.exec("update-ref", "-d", ref);
    }

    // ---- restore ----

    /**
     * Puts the tree back to {@code startCommit}: tracked files are restored, files added since are removed, untracked
     * files are deleted. The feature folder, {@code .aisdlc/local} and ignored files are not touched.
     */
    public void restore(String startCommit, String feature) {
        List<String> keep = new ArrayList<>();
        if (feature != null) {
            keep.add(Paths.DOCS_REL + "/" + Feature.require(feature) + "/");
        }
        restore(startCommit, keep);
    }

    /**
     * Puts tracked files back to {@code commit} and deletes untracked files, except under {@code keep} (folder prefixes,
     * relative to the repo, with or without a trailing slash) and {@code .aisdlc/local}; ignored files stay.
     *
     * <p>Untracked files are deleted one by one, then the folders they leave empty, up to the repo root. A
     * {@code git clean -fd} with an exclude would remove a whole untracked parent folder (such as {@code docs/} before the
     * first documents commit) together with the kept folder inside it (A-20).
     */
    public void restore(String commit, List<String> keep) {
        List<String> prefixes = new ArrayList<>();
        for (String k : keep) {
            String p = k.replace('\\', '/');
            prefixes.add(p.endsWith("/") ? p : p + "/");
        }
        prefixes.add(Paths.LOCAL_REL + "/");
        List<String> restore = new ArrayList<>(List.of("restore", "--source=" + commit, "--staged", "--worktree", "--", "."));
        for (String p : prefixes) {
            restore.add(":(exclude)" + p.substring(0, p.length() - 1));
        }
        check(git.exec(restore.toArray(new String[0])), "restore");
        Git.Result u = git.exec("ls-files", "--others", "--exclude-standard", "-z");
        check(u, "ls-files --others");
        Path root = git.root().toAbsolutePath().normalize();
        for (String rel : u.out().split("\0")) {
            String p = rel.replace('\\', '/');
            if (p.isEmpty() || prefixes.stream().anyMatch(p::startsWith)) {
                continue;
            }
            Path file = root.resolve(p).normalize();
            if (!file.startsWith(root)) {
                continue;
            }
            try {
                Files.deleteIfExists(file);
                Path dir = file.getParent();
                while (dir != null && !dir.equals(root) && dir.startsWith(root) && isEmptyDir(dir)) {
                    Files.delete(dir);
                    dir = dir.getParent();
                }
            } catch (IOException e) {
                throw AisdlcException.internal("cannot remove " + p + " while restoring the tree: " + e.getMessage(), e);
            }
        }
    }

    private static boolean isEmptyDir(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (java.util.stream.Stream<Path> s = Files.list(dir)) {
            return s.findAny().isEmpty();
        }
    }

    // ---- diffs for briefs ----

    /** {@code git diff --stat <from> <to>}. */
    public String diffStat(String from, String to) {
        Git.Result r = git.exec("diff", "--stat", from, to);
        check(r, "diff --stat");
        return r.out();
    }

    /** The first {@code maxLines} lines of {@code git diff <from> <to>}. */
    public String diff(String from, String to, int maxLines) {
        Git.Result r = git.exec("diff", from, to);
        check(r, "diff");
        String[] lines = r.out().split("\n", -1);
        if (lines.length <= maxLines) {
            return r.out();
        }
        return String.join("\n", List.of(lines).subList(0, maxLines)) + "\n";
    }

    private static List<String> featureExclude(String feature) {
        return feature == null ? List.of() : List.of(":(exclude)" + Paths.DOCS_REL + "/" + Feature.require(feature));
    }

    private static void check(Git.Result r, String what) {
        if (r.exitCode() != 0) {
            throw AisdlcException.internal("git " + what + " failed: " + r.err().trim());
        }
    }
}
