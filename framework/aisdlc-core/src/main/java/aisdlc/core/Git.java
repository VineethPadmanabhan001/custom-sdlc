package aisdlc.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Calls {@code git} through {@link ProcessBuilder} in one repo. No network commands are used. */
public final class Git {

    /** One entry of {@code git status}: the two status letters, the path, and the old path of a rename or copy. */
    public record StatusEntry(String xy, String path, String origPath) {
        @Override
        public String toString() {
            return xy + " " + path;
        }
    }

    /** The outcome of a git call. */
    public record Result(int exitCode, String out, String err) {
    }

    private static final long TIMEOUT_SECONDS = 120;

    private final Path root;

    public Git(Path repoRoot) {
        this.root = repoRoot.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    /** Creates a repo for tests and tools: initial branch {@code main}, a local placeholder identity. */
    public static Git init(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + dir + ": " + e.getMessage(), e);
        }
        Git git = new Git(dir);
        git.run("init", "-q");
        git.run("symbolic-ref", "HEAD", "refs/heads/main");
        git.run("config", "user.name", "aisdlc");
        git.run("config", "user.email", "aisdlc.invalid");
        git.run("config", "commit.gpgsign", "false");
        git.run("config", "core.autocrlf", "false");
        return git;
    }

    /** The nearest folder at or above {@code start} that holds a {@code .git}, or null. */
    public static Path findRepoRoot(Path start) {
        Path p = start.toAbsolutePath().normalize();
        while (p != null) {
            if (Files.exists(p.resolve(".git"))) {
                return p;
            }
            p = p.getParent();
        }
        return null;
    }

    /** The current branch name; {@code HEAD} when detached. Works in a repo with no commit yet. */
    public String currentBranch() {
        Result r = exec("symbolic-ref", "--short", "-q", "HEAD");
        if (r.exitCode() == 0) {
            return r.out().trim();
        }
        return "HEAD";
    }

    public boolean branchExists(String branch) {
        return exec("show-ref", "--verify", "--quiet", "refs/heads/" + branch).exitCode() == 0;
    }

    /** Creates {@code branch} at {@code from} (a branch, tag or commit; null for the current commit) and switches to it. */
    public void createAndCheckout(String branch, String from) {
        if (from == null || from.isBlank()) {
            run("checkout", "-q", "-b", branch);
        } else {
            run("checkout", "-q", "-b", branch, from);
        }
    }

    public void checkout(String branch) {
        run("checkout", "-q", branch);
    }

    /** Status entries; files ignored through {@code .gitignore} or {@code info/exclude} do not appear. */
    public List<StatusEntry> statusEntries() {
        String out = run("status", "--porcelain=v1", "-z", "-uall").out();
        List<StatusEntry> entries = new ArrayList<>();
        String[] parts = out.split("\0");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.length() < 4) {
                continue;
            }
            String xy = p.substring(0, 2);
            String path = p.substring(3);
            String orig = null;
            if ((xy.charAt(0) == 'R' || xy.charAt(0) == 'C' || xy.charAt(1) == 'R' || xy.charAt(1) == 'C')
                    && i + 1 < parts.length) {
                orig = parts[++i];
            }
            entries.add(new StatusEntry(xy, path, orig));
        }
        return entries;
    }

    /** {@code git status --porcelain} lines in the form {@code "XY path"}. */
    public List<String> statusPorcelain() {
        List<String> lines = new ArrayList<>();
        for (StatusEntry e : statusEntries()) {
            lines.add(e.toString());
        }
        return lines;
    }

    /**
     * True when every change in the tree (staged, unstaged, untracked) is inside one of the given path prefixes,
     * for example {@code docs/aisdlc/order-status/}. Prefixes use forward slashes; a prefix without a trailing slash
     * matches the folder or file of that name.
     */
    public boolean isCleanExcept(List<String> pathPrefixes) {
        for (StatusEntry e : statusEntries()) {
            if (!covered(e.path(), pathPrefixes) || (e.origPath() != null && !covered(e.origPath(), pathPrefixes))) {
                return false;
            }
        }
        return true;
    }

    /** The changed paths that are not inside the given prefixes. */
    public List<String> changesOutside(List<String> pathPrefixes) {
        List<String> out = new ArrayList<>();
        for (StatusEntry e : statusEntries()) {
            if (!covered(e.path(), pathPrefixes)) {
                out.add(e.toString());
            }
        }
        return out;
    }

    private static boolean covered(String path, List<String> prefixes) {
        for (String raw : prefixes) {
            String prefix = raw.replace('\\', '/');
            if (prefix.endsWith("/")) {
                if (path.startsWith(prefix)) {
                    return true;
                }
            } else if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    /** The commit at HEAD, or null in a repo with no commit. */
    public String headCommit() {
        Result r = exec("rev-parse", "--verify", "-q", "HEAD");
        return r.exitCode() == 0 ? r.out().trim() : null;
    }

    /**
     * Adds a line to {@code .git/info/exclude} (found through {@code git rev-parse --git-path}, so worktrees work),
     * unless the line is already there. The file is written with LF line endings.
     */
    public void addExclude(String line) {
        String where = run("rev-parse", "--git-path", "info/exclude").out().trim();
        Path file = root.resolve(where).normalize();
        String existing = Files.exists(file) ? TextFiles.read(file) : "";
        for (String l : existing.split("\r?\n")) {
            if (l.equals(line)) {
                return;
            }
        }
        String text = existing;
        if (!text.isEmpty() && !text.endsWith("\n")) {
            text += "\n";
        }
        TextFiles.write(file, text + line + "\n");
    }

    /** {@code git add -- <paths>}. */
    public void add(String... paths) {
        List<String> args = new ArrayList<>(List.of("add", "--"));
        args.addAll(List.of(paths));
        run(args.toArray(new String[0]));
    }

    /**
     * {@code git commit -F <file>} of what is staged; returns the new commit. The message goes through a UTF-8 file,
     * never {@code -m}: on Windows an argument with a double quote is split, so a title such as
     * {@code Return "not found"} would become a pathspec (A7).
     */
    public String commit(String message) {
        return commitWith(message, "--allow-empty");
    }

    /**
     * {@code git commit -F <file> -- <paths>}: commits only those paths, with the message from a UTF-8 file (never
     * {@code -m}, see {@link #commit}); returns the new commit.
     */
    public String commitOnly(String message, String... paths) {
        List<String> args = new ArrayList<>(List.of("--"));
        args.addAll(List.of(paths));
        return commitWith(message, args.toArray(new String[0]));
    }

    private String commitWith(String message, String... more) {
        Path file;
        try {
            file = Files.createTempFile("aisdlc-commit-", ".txt");
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write the commit message to a file: " + e.getMessage(), e);
        }
        try {
            Files.writeString(file, message, StandardCharsets.UTF_8);
            List<String> args = new ArrayList<>(List.of("commit", "-q", "-F", file.toAbsolutePath().toString()));
            args.addAll(List.of(more));
            run(args.toArray(new String[0]));
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write the commit message to a file: " + e.getMessage(), e);
        } finally {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // a temp file left behind is harmless
            }
        }
        return headCommit();
    }

    /** Runs git and returns its result; a non-zero exit is not an error here. */
    public Result exec(String... args) {
        return execWithEnv(java.util.Map.of(), args);
    }

    /** Like {@link #exec}, with extra environment variables (for example {@code GIT_INDEX_FILE}). */
    public Result execWithEnv(java.util.Map<String, String> env, String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.add("-c");
        cmd.add("core.quotepath=false");
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(root.toFile());
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        pb.environment().put("GIT_OPTIONAL_LOCKS", "0");
        pb.environment().putAll(env);
        try {
            Process p = pb.start();
            p.getOutputStream().close();
            CompletableFuture<String> err = CompletableFuture.supplyAsync(() -> drain(p.getErrorStream()));
            CompletableFuture<String> out = CompletableFuture.supplyAsync(() -> drain(p.getInputStream()));
            if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw AisdlcException.internal("git " + String.join(" ", args) + " did not finish in "
                        + TIMEOUT_SECONDS + " seconds");
            }
            return new Result(p.exitValue(), out.get(10, TimeUnit.SECONDS), err.get(10, TimeUnit.SECONDS));
        } catch (IOException e) {
            throw AisdlcException.internal("cannot run git (is it on the PATH?): " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw AisdlcException.internal("interrupted while running git");
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw AisdlcException.internal("cannot read git output: " + e.getMessage(), e);
        }
    }

    /** Runs git and returns its result; a non-zero exit is an internal error (exit 4) with git's message. */
    public Result run(String... args) {
        Result r = exec(args);
        if (r.exitCode() != 0) {
            throw AisdlcException.internal("git " + String.join(" ", args) + " failed: " + r.err().trim());
        }
        return r;
    }

    private static String drain(InputStream in) {
        try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
