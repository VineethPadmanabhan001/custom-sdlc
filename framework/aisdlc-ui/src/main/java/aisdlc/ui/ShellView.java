package aisdlc.ui;

/**
 * What {@code layout.html} shows around every screen (section 9.1), as the model attribute {@code shell}: the repo and
 * feature of the page's URL, when it has them; the engine status; and the waiting approvals, for the banner and the
 * {@code (!)} title prefix (9.11).
 *
 * @param repoId           the repo's URL ID, or null on a page outside a repo
 * @param repoPath         the repo's path as shown, or null
 * @param feature          the feature of the page, or null
 * @param engine           the engine status
 * @param waitingApprovals how many permission requests wait, all repos
 * @param approvalRepoId   the repo of the oldest waiting request, or null
 * @param approvalFeature  the feature of the oldest waiting request, or null
 * @param version          the UI's version
 */
public record ShellView(String repoId, String repoPath, String feature, EngineLine engine, int waitingApprovals,
                        String approvalRepoId, String approvalFeature, String version) {

    /** True when the page belongs to one feature, so the layout links its screens. */
    public boolean hasFeature() {
        return repoId != null && feature != null;
    }

    /** True when the banner's link can name the feature whose request waits. */
    public boolean hasApprovalLink() {
        return approvalRepoId != null && approvalFeature != null;
    }
}
