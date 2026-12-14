package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * A git clone held at its highest release tag: the one code path of the team kit (DD-16, N-16) and of each knowledge
 * source (DD-28, design section 14.4.7). Git runs through the {@link ProcessRunner} with the developer's own git sign-in,
 * so a test clones from a local bare repo.
 */
final class ReleaseRepo {

    private static final Duration CLONE_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration GIT_TIMEOUT = Duration.ofMinutes(3);

    /** Where a work tree stands: the branch it is on, or else the commit of its detached head. */
    record Position(String branch, String commit) { }

    private final InstallEnvironment env;
    private final String what;

    /**
     * @param what how messages name the repo: "the team kit", "knowledge source 'shared'"
     */
    ReleaseRepo(InstallEnvironment env, String what) {
        this.env = env;
        this.what = what;
    }

    static boolean isClone(Path dir) {
        return Files.isDirectory(dir.resolve(".git"));
    }

    /** Clones the URL into {@code dir} (its parent is made first). */
    ProcessRunner.Result cloneInto(String url, Path dir) {
        try {
            Files.createDirectories(dir.getParent());
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + dir.getParent() + ": " + e.getMessage(), e);
        }
        return git(dir.getParent(), CLONE_TIMEOUT, "clone", "--quiet", "--", url, dir.toString());
    }

    /** Fetches the remote's tags (a tag moved on the remote moves here too). */
    ProcessRunner.Result fetchTags(Path dir) {
        return git(dir, GIT_TIMEOUT, "fetch", "--tags", "--force", "--quiet", "origin");
    }

    /** The URL of {@code origin}, or null when it cannot be read. */
    String originUrl(Path dir) {
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "remote", "get-url", "origin");
        return r.ok() && !r.out().isBlank() ? r.out().strip() : null;
    }

    ProcessRunner.Result setOriginUrl(Path dir, String url) {
        return git(dir, GIT_TIMEOUT, "remote", "set-url", "origin", url);
    }

    /** The highest release tag; refused when the tags cannot be listed or none is a release. */
    SemVer highestTag(Path dir) {
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "tag", "--list");
        if (!r.ok()) {
            throw AisdlcException.refused("cannot list the tags of " + what + ": " + tail(r));
        }
        return SemVer.highestRelease(lines(r.out())).orElseThrow(() -> AisdlcException.refused(
                what + " has no release tag (a semantic version such as v1.0.0); ask its owner to tag a release"));
    }

    /** The highest release tag on the commit checked out, or null when none is (or git cannot say). */
    String tagAtHead(Path dir) {
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "tag", "--points-at", "HEAD");
        if (!r.ok()) {
            return null;
        }
        return SemVer.highestRelease(lines(r.out())).map(SemVer::tag).orElse(null);
    }

    void checkout(Path dir, String tag) {
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "-c", "advice.detachedHead=false", "checkout", "--quiet",
                "refs/tags/" + tag);
        if (!r.ok()) {
            throw AisdlcException.refused("cannot check out " + tag + " of " + what + ": " + tail(r));
        }
    }

    /** The commit checked out, or null when git cannot say. */
    String head(Path dir) {
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "rev-parse", "HEAD");
        return r.ok() ? r.out().strip() : null;
    }

    Position position(Path dir) {
        ProcessRunner.Result branch = git(dir, GIT_TIMEOUT, "symbolic-ref", "--quiet", "--short", "HEAD");
        return new Position(branch.ok() && !branch.out().isBlank() ? branch.out().strip() : null, head(dir));
    }

    /** Puts the work tree back where it was; a failure to do so is a warning (the original error is the one to report). */
    void restore(Path dir, Position was) {
        String target = was.branch() != null ? was.branch() : was.commit();
        if (target == null) {
            return;
        }
        ProcessRunner.Result r = git(dir, GIT_TIMEOUT, "-c", "advice.detachedHead=false", "checkout", "--quiet", target);
        if (!r.ok()) {
            env.say("WARN  could not put " + what + " back where it was (" + tail(r) + "); check " + dir);
        }
    }

    private ProcessRunner.Result git(Path workDir, Duration timeout, String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        return env.runner().run(ProcessRunner.Request.of(cmd, workDir, timeout));
    }

    private static List<String> lines(String out) {
        List<String> tags = new ArrayList<>();
        for (String line : out.split("\n")) {
            if (!line.isBlank()) {
                tags.add(line.strip());
            }
        }
        return tags;
    }

    /** The last line git printed, or why it did not run. */
    static String tail(ProcessRunner.Result r) {
        if (r.notStarted()) {
            return "cannot start git: " + r.startError();
        }
        if (r.timedOut()) {
            return "timed out";
        }
        String[] lines = r.out().strip().split("\n");
        return lines.length == 0 || lines[lines.length - 1].isBlank() ? "exit " + r.exitCode() : lines[lines.length - 1].strip();
    }

    static boolean isEmptyDir(Path dir) {
        try (var s = Files.list(dir)) {
            return s.findAny().isEmpty();
        } catch (IOException e) {
            return false;
        }
    }
}
