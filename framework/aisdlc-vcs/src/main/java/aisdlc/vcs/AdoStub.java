package aisdlc.vcs;

import aisdlc.core.Config;
import aisdlc.core.ProcessRunner;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The pilot's {@link AdoAdapter}: git only, no call to any server (DD-18). The link comes from the remote's URL; a merge
 * is found from the {@code Merged PR <n>:} commit that the host's merge makes on the target branch.
 */
public final class AdoStub implements AdoAdapter {

    private final GitCli git;
    private final GitRemote remote;
    private final boolean fetchFirst;

    public AdoStub(GitCli git, GitRemote remote) {
        this(git, remote, true);
    }

    private AdoStub(GitCli git, GitRemote remote, boolean fetchFirst) {
        this.git = git;
        this.remote = remote;
        this.fetchFirst = fetchFirst;
    }

    /** The stub of one feature, with the remote and prefix from the configuration ({@code branches.remote}, {@code branches.prefix}). */
    public static AdoStub forFeature(Path repoRoot, ProcessRunner runner, Config config, String feature) {
        GitCli cli = new GitCli(repoRoot, runner);
        GitRemote r = new GitRemote(cli, config.getString("branches.remote", "origin"), config.getString("branches.prefix", "aisdlc"), feature);
        return new AdoStub(cli, r);
    }

    /** The same stub, but {@link #detectMerge} looks only at what is already fetched ({@code pr status --no-fetch}). */
    public AdoStub withoutFetch() {
        return new AdoStub(git, remote, false);
    }

    public GitRemote remote() {
        return remote;
    }

    @Override
    public void push(String branch) {
        remote.push(branch);
    }

    @Override
    public Optional<String> createPrLink(String source, String target) {
        return remote.remoteUrl().flatMap(url -> AdoLinks.pullRequestLink(url, source, target));
    }

    /** The text for the developer when {@link #createPrLink} gives nothing. */
    public String byHandText(String source, String target) {
        return AdoLinks.byHandText(source, target);
    }

    @Override
    public Optional<MergeInfo> detectMerge(int prNumber, String targetBranch) {
        if (fetchFirst) {
            // A failed fetch is not fatal: the commits already fetched are still searched.
            remote.fetch(targetBranch);
        }
        String ref = git.commitOf("refs/remotes/" + remote.remoteName() + "/" + targetBranch).isPresent()
                ? "refs/remotes/" + remote.remoteName() + "/" + targetBranch
                : (git.branchTip(targetBranch).isPresent() ? "refs/heads/" + targetBranch : null);
        if (ref == null) {
            return Optional.empty();
        }
        String wanted = "Merged PR " + prNumber + ":";
        Optional<String> log = git.tryOut("log", ref, "-n", "500", "--fixed-strings", "--grep=" + wanted,
                "--format=%H%x1f%cI%x1f%s");
        if (log.isEmpty()) {
            return Optional.empty();
        }
        for (String line : log.get().split("\n")) {
            String[] parts = line.split("\u001f", 3);
            if (parts.length == 3 && parts[2].startsWith(wanted)) {
                return Optional.of(new MergeInfo(prNumber, parts[0].trim(), parts[1].trim(), parts[2].trim()));
            }
        }
        return Optional.empty();
    }
}
