package aisdlc.report;

import aisdlc.core.ProcessRunner;
import aisdlc.core.Trailers;
import aisdlc.vcs.GitCli;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The commits that landed on a branch after its pull request was prepared (N-3, DD-18): from {@code headCommit} up to the
 * branch tip, or up to the merge time. A commit with an {@code AI-Assisted} trailer counts as agent work, one without as
 * human work. A restack rewrites the commits, so when {@code headCommit} is no longer on the branch the same commit is
 * looked for by author time and subject.
 */
final class CommitStats {

    /** One commit. {@code lines} is the lines added plus the lines deleted (binary files count 0). */
    record Commit(String sha, String subject, boolean agent, int lines) {
    }

    /** The commits in order, or why they could not be counted. */
    record Result(List<Commit> commits, String problem) {

        static Result unavailable(String why) {
            return new Result(List.of(), why);
        }

        int count(boolean agent) {
            return (int) commits.stream().filter(c -> c.agent() == agent).count();
        }

        long lines(boolean agent) {
            return commits.stream().filter(c -> c.agent() == agent).mapToLong(Commit::lines).sum();
        }
    }

    private static final int MAX_LINES = 500_000;
    private static final String RS = "\u001e";
    private static final String US = "\u001f";

    private CommitStats() {
    }

    /** A git call that keeps a long output: the usual runner keeps only the last 200 lines. */
    private static ProcessRunner.Request request(java.nio.file.Path root, List<String> args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(args);
        return ProcessRunner.Request.of(cmd, root, GitCli.TIMEOUT).withEnv("GIT_TERMINAL_PROMPT", "0")
                .withEnv("GIT_EDITOR", "true").separateStderr().withTailLines(MAX_LINES);
    }

    /**
     * @param tip   the branch tip (a commit or a ref)
     * @param head  the commit recorded when the PR was prepared; null gives no commits and a problem
     * @param until the merge time (ISO) or null: commits after it are not counted
     */
    static Result since(ProcessRunner runner, java.nio.file.Path root, String tip, String head, String until) {
        GitCli git = new GitCli(root, runner);
        if (head == null || head.isBlank()) {
            return Result.unavailable("the PR has no recorded head commit");
        }
        if (tip == null || tip.isBlank()) {
            return Result.unavailable("the branch is not in this repo");
        }
        String from = head;
        if (git.commitOf(head).isEmpty()) {
            return Result.unavailable("the recorded head commit " + Md.shortSha(head) + " is not in this repo");
        }
        if (!git.isAncestor(head, tip)) {
            Optional<String> moved = findRewritten(runner, root, git, tip, head);
            if (moved.isEmpty()) {
                return Result.unavailable("the recorded head commit " + Md.shortSha(head)
                        + " is not on the branch and no rewritten copy was found");
            }
            from = moved.get();
        }
        List<String> args = new ArrayList<>(List.of("log", "--no-merges", "--reverse", "--numstat",
                "--format=" + RS + "%H" + US + "%B" + US));
        if (until != null && !until.isBlank()) {
            args.add("--until=" + until);
        }
        args.add(from + ".." + tip);
        ProcessRunner.Result r = runner.run(request(root, args));
        if (!r.ok()) {
            return Result.unavailable("git log failed: " + GitCli.message(r));
        }
        return new Result(parse(r.out()), null);
    }

    /** Parses the output of the log call above. Package-visible for tests. */
    static List<Commit> parse(String out) {
        List<Commit> commits = new ArrayList<>();
        for (String chunk : out.split(RS)) {
            if (chunk.isBlank()) {
                continue;
            }
            String[] parts = chunk.split(US, 3);
            if (parts.length < 2) {
                continue;
            }
            String sha = parts[0].strip();
            String body = parts[1];
            String subject = body.lines().findFirst().orElse("").strip();
            int lines = 0;
            if (parts.length == 3) {
                for (String l : parts[2].split("\n")) {
                    String[] f = l.split("\t");
                    if (f.length >= 3 && f[0].matches("\\d+") && f[1].matches("\\d+")) {
                        lines += Integer.parseInt(f[0]) + Integer.parseInt(f[1]);
                    }
                }
            }
            commits.add(new Commit(sha, subject, Trailers.isAiAssisted(body), lines));
        }
        return commits;
    }

    private static Optional<String> findRewritten(ProcessRunner runner, java.nio.file.Path root, GitCli git, String tip,
                                                  String head) {
        Optional<String> old = git.tryOut("show", "-s", "--format=%at" + US + "%s", head);
        if (old.isEmpty()) {
            return Optional.empty();
        }
        ProcessRunner.Result r = runner.run(request(root, List.of("log", "--format=%H" + US + "%at" + US + "%s", tip)));
        if (!r.ok()) {
            return Optional.empty();
        }
        String want = old.get();
        for (String l : r.out().split("\n")) {
            String[] f = l.split(US, 2);
            if (f.length == 2 && f[1].equals(want)) {
                return Optional.of(f[0].strip());
            }
        }
        return Optional.empty();
    }
}
