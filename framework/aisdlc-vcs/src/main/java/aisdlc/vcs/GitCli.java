package aisdlc.vcs;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Runs git through {@link ProcessRunner} in one repo (spec 11.2): {@code GIT_TERMINAL_PROMPT=0}, no editor, a
 * five-minute timeout, standard error kept apart. Every git call of this module goes through it, so a test can pass a
 * fake runner and see the exact command lines.
 */
public final class GitCli {

    /** The timeout of every git call (spec 11.2). */
    public static final Duration TIMEOUT = Duration.ofMinutes(5);

    private final Path root;
    private final ProcessRunner runner;

    public GitCli(Path repoRoot, ProcessRunner runner) {
        this.root = repoRoot.toAbsolutePath().normalize();
        this.runner = runner;
    }

    public Path root() {
        return root;
    }

    /** Runs {@code git <args>}; a non-zero exit is not an error here. */
    public ProcessRunner.Result run(String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        ProcessRunner.Request request = ProcessRunner.Request.of(cmd, root, TIMEOUT)
                .withEnv("GIT_TERMINAL_PROMPT", "0")
                .withEnv("GIT_EDITOR", "true")
                .separateStderr();
        return runner.run(request);
    }

    /** Runs git and returns its trimmed output; a failure is an internal error (exit 4) with git's message. */
    public String out(String... args) {
        ProcessRunner.Result r = run(args);
        if (!r.ok()) {
            throw AisdlcException.internal("git " + String.join(" ", args) + " failed: " + message(r));
        }
        return r.out().trim();
    }

    /** The trimmed output when git exits 0 and prints something, else empty. */
    public Optional<String> tryOut(String... args) {
        ProcessRunner.Result r = run(args);
        if (!r.ok() || r.out().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(r.out().trim());
    }

    public boolean succeeds(String... args) {
        return run(args).ok();
    }

    /** The commit a ref names, or empty. */
    public Optional<String> commitOf(String ref) {
        return tryOut("rev-parse", "--verify", "-q", ref + "^{commit}");
    }

    /** The commit of the local branch, or empty. */
    public Optional<String> branchTip(String branch) {
        return commitOf("refs/heads/" + branch);
    }

    /** The commit of the remote-tracking branch {@code <remote>/<branch>}, or empty. */
    public Optional<String> trackingTip(String remote, String branch) {
        return commitOf("refs/remotes/" + remote + "/" + branch);
    }

    /** True when {@code ancestor} is an ancestor of (or the same as) {@code descendant}. */
    public boolean isAncestor(String ancestor, String descendant) {
        return succeeds("merge-base", "--is-ancestor", ancestor, descendant);
    }

    /** Git's own words for a failed run. */
    public static String message(ProcessRunner.Result r) {
        if (r.timedOut()) {
            return "git did not finish in " + TIMEOUT.toMinutes() + " minutes";
        }
        if (r.notStarted()) {
            return "cannot run git (is it on the PATH?): " + r.startError();
        }
        String err = r.err().trim();
        return err.isEmpty() ? r.out().trim() : err;
    }
}
