package aisdlc.vcs;

import java.util.Optional;

/**
 * What the framework asks of the host that holds the repo (design DD-15 layer 1, DD-18). It has no method to merge,
 * approve, complete, vote, set auto-complete or deploy: agents never merge (D-036), and a unit test checks every method
 * name against those words.
 */
public interface AdoAdapter {

    /** Pushes a feature branch ({@code git push -u <remote> <branch>}). Any other branch is refused in code. */
    void push(String branch);

    /** The link that opens a new pull request from {@code source} to {@code target}; empty when the remote is not recognised. */
    Optional<String> createPrLink(String source, String target);

    /** Looks for the merge of PR {@code prNumber} on {@code targetBranch}. */
    Optional<MergeInfo> detectMerge(int prNumber, String targetBranch);

    /** A merge found on the target branch: the merge commit, when it was made, and its subject. */
    record MergeInfo(int prNumber, String commit, String at, String subject) {
    }
}
