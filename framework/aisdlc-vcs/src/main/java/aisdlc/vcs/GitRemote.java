package aisdlc.vcs;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The network side of git for one feature (spec 11.2). It pushes only branches under {@code <prefix>/<feature>/}; any
 * other branch is refused in code (DD-15 layer 4). Only {@link #pushForceWithLease} forces, and only with a lease on
 * the sha the caller expects the remote branch to be at.
 */
public final class GitRemote {

    private static final Pattern SAFE_REF = Pattern.compile("^[A-Za-z0-9_][A-Za-z0-9._/-]*$");

    private final GitCli git;
    private final String remote;
    private final String prefix;
    private final String feature;

    public GitRemote(GitCli git, String remote, String branchPrefix, String feature) {
        this.git = git;
        this.remote = remote;
        this.prefix = branchPrefix;
        this.feature = feature;
    }

    public String remoteName() {
        return remote;
    }

    /** True when the branch is one of this feature's own: it starts with {@code <prefix>/<feature>/}. */
    public static boolean isFeatureBranch(String prefix, String feature, String branch) {
        return branch != null && branch.startsWith(prefix + "/" + feature + "/") && branch.length() > (prefix + "/" + feature + "/").length()
                && SAFE_REF.matcher(branch).matches() && !branch.contains("..") && !branch.endsWith("/") && !branch.contains("//");
    }

    public boolean ownsBranch(String branch) {
        return isFeatureBranch(prefix, feature, branch);
    }

    /** {@code git push -u <remote> <branch>}. */
    public void push(String branch) {
        requireOwn(branch);
        ProcessRunner.Result r = git.run("push", "-u", remote, branch);
        if (!r.ok()) {
            throw new PushFailedException("git push " + remote + " " + branch + " failed: " + GitCli.message(r), false);
        }
    }

    /**
     * {@code git push --force-with-lease=<branch>:<expected sha> <remote> <branch>}. A null or blank {@code expectedSha}
     * says the branch must not exist on the remote yet. A stale lease is reported through
     * {@link PushFailedException#staleLease()}.
     */
    public void pushForceWithLease(String branch, String expectedSha) {
        requireOwn(branch);
        String lease = "--force-with-lease=" + branch + ":" + (expectedSha == null ? "" : expectedSha.trim());
        ProcessRunner.Result r = git.run("push", lease, remote, branch);
        if (!r.ok()) {
            String msg = GitCli.message(r);
            boolean stale = msg.contains("stale info") || msg.contains("[rejected]") || msg.contains("fetch first");
            throw new PushFailedException("git push (force with lease) of " + branch + " to " + remote + " was refused: " + msg
                    + (stale ? "\nThe remote branch has commits this clone has not seen. Nothing was overwritten." : ""), stale);
        }
    }

    /**
     * {@code git fetch <remote> +refs/heads/<branch>:refs/remotes/<remote>/<branch>}. Returns git's message when the fetch
     * failed, empty when it worked. Any branch may be fetched.
     */
    public Optional<String> fetch(String branch) {
        if (branch == null || !SAFE_REF.matcher(branch).matches() || branch.contains("..")) {
            throw AisdlcException.usage("not a branch name: " + branch);
        }
        ProcessRunner.Result r = git.run("fetch", "-q", remote, "+refs/heads/" + branch + ":refs/remotes/" + remote + "/" + branch);
        return r.ok() ? Optional.empty() : Optional.of(GitCli.message(r));
    }

    /** The URL of the remote, or empty when the repo has no such remote. */
    public Optional<String> remoteUrl() {
        return git.tryOut("remote", "get-url", remote);
    }

    private void requireOwn(String branch) {
        if (!ownsBranch(branch)) {
            throw AisdlcException.refused("refusing to push '" + branch + "': only branches under " + prefix + "/" + feature
                    + "/ are pushed by aisdlc");
        }
    }
}
