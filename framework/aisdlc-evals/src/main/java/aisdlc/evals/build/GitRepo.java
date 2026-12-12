package aisdlc.evals.build;

import aisdlc.core.ProcessRunner;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Read-only git questions about one repository, asked through the {@link ProcessRunner}. */
final class GitRepo {

    /** One commit: its ID, subject (first line) and full message. */
    record Commit(String sha, String subject, String message) {
    }

    private static final Duration TIMEOUT = Duration.ofMinutes(2);
    private static final int TAIL = 400_000;

    private final ProcessRunner runner;
    private final Path dir;

    GitRepo(ProcessRunner runner, Path dir) {
        this.runner = runner;
        this.dir = dir;
    }

    Path dir() {
        return dir;
    }

    private ProcessRunner.Result run(String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.add("-C");
        cmd.add(dir.toString());
        cmd.addAll(List.of(args));
        return runner.run(ProcessRunner.Request.of(cmd, dir, TIMEOUT).withTailLines(TAIL).separateStderr()
                .withEnv("GIT_TERMINAL_PROMPT", "0"));
    }

    boolean exists() {
        return run("rev-parse", "--git-dir").ok();
    }

    /** The commit a ref points to, or empty. */
    Optional<String> commitOf(String ref) {
        ProcessRunner.Result r = run("rev-parse", "--verify", "--quiet", ref + "^{commit}");
        return r.ok() && !r.out().isBlank() ? Optional.of(r.out().strip()) : Optional.empty();
    }

    boolean isAncestor(String ancestor, String descendant) {
        return run("merge-base", "--is-ancestor", ancestor, descendant).ok();
    }

    /** The short names of the branches under {@code refs/heads/}. */
    List<String> branches() {
        ProcessRunner.Result r = run("for-each-ref", "--format=%(refname:short)", "refs/heads/");
        List<String> out = new ArrayList<>();
        if (r.ok()) {
            for (String line : r.out().split("\n")) {
                if (!line.isBlank()) {
                    out.add(line.strip());
                }
            }
        }
        return out;
    }

    /** The text of a file at a ref, or empty when the ref or the file is missing. */
    Optional<String> show(String ref, String path) {
        ProcessRunner.Result r = run("show", ref + ":" + path);
        return r.ok() ? Optional.of(r.out()) : Optional.empty();
    }

    /** The commits in {@code range} (for example {@code a..b}), newest first. */
    List<Commit> log(String range) {
        ProcessRunner.Result r = run("log", "--format=%H%x1f%B%x1e", range);
        List<Commit> out = new ArrayList<>();
        if (!r.ok()) {
            return out;
        }
        for (String rec : r.out().split("\u001e")) {
            String t = rec.strip();
            if (t.isEmpty()) {
                continue;
            }
            int sep = t.indexOf('\u001f');
            if (sep < 0) {
                continue;
            }
            String sha = t.substring(0, sep).strip();
            String message = t.substring(sep + 1).replace("\r", "").strip();
            int nl = message.indexOf('\n');
            out.add(new Commit(sha, nl < 0 ? message : message.substring(0, nl).strip(), message));
        }
        return out;
    }
}
