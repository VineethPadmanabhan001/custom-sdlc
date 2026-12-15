package aisdlc.ui;

import java.util.function.Supplier;

/**
 * What {@code layout.html} shows around every screen (section 9.1; UI redesign, step 2), as the model attribute
 * {@code shell}: the repo and feature of the page's URL, when it has them; the engine status; the waiting approvals, for
 * the banner and the {@code (!)} title prefix (9.11); the feature view the page belongs to; and, read only when a page
 * is drawn, the feature header with its stage list and the "Needs you" count. A POST or an event stream gets the same
 * attribute but never reads those two.
 *
 * @param repoId           the repo's URL ID, or null on a page outside a repo
 * @param repoPath         the repo's path as shown, or null
 * @param feature          the feature of the page, or null
 * @param engine           the engine status
 * @param waitingApprovals how many permission requests wait, all repos
 * @param approvalRepoId   the repo of the oldest waiting request, or null
 * @param approvalFeature  the feature of the oldest waiting request, or null
 * @param version          the UI's version
 * @param view             the feature view the page belongs to: workflow, audit, documents, pull-requests or usage
 * @param header           the feature header, computed on first use
 * @param needs            "Needs you", computed on first use
 */
public record ShellView(String repoId, String repoPath, String feature, EngineLine engine, int waitingApprovals,
                        String approvalRepoId, String approvalFeature, String version, String view,
                        Once<ShellDetails.FeatureHeader> header, Once<ShellDetails.NeedsYou> needs) {

    public static final String WORKFLOW = "workflow";
    public static final String AUDIT = "audit";
    public static final String DOCUMENTS = "documents";
    public static final String PULL_REQUESTS = "pull-requests";
    public static final String USAGE = "usage";

    /** True when the page belongs to one feature, so the layout shows its header. */
    public boolean hasFeature() {
        return repoId != null && feature != null;
    }

    /** True when the banner's link can name the feature whose request waits. */
    public boolean hasApprovalLink() {
        return approvalRepoId != null && approvalFeature != null;
    }

    /** True when the page shows the stage list beside it: a page of the feature's workflow. */
    public boolean showsStages() {
        return hasFeature() && WORKFLOW.equals(view) && !featureHeader().stages().isEmpty();
    }

    /** The feature header; read from the state on first use. */
    public ShellDetails.FeatureHeader featureHeader() {
        return header == null ? ShellDetails.FeatureHeader.NONE : header.get();
    }

    /** "Needs you"; read from the states on first use. */
    public ShellDetails.NeedsYou needsYou() {
        return needs == null ? ShellDetails.NeedsYou.NOTHING : needs.get();
    }

    /** The feature's base address, {@code /r/<repo>/f/<feature>}, or null. */
    public String base() {
        return hasFeature() ? "/r/" + repoId + "/f/" + feature : null;
    }

    /** A value computed on its first use, then kept: the shell's details cost a read of the state files. */
    public static final class Once<T> implements Supplier<T> {

        private final Supplier<T> source;
        private T value;
        private boolean done;

        public Once(Supplier<T> source) {
            this.source = source;
        }

        @Override
        public synchronized T get() {
            if (!done) {
                value = source.get();
                done = true;
            }
            return value;
        }

        /** True once the value has been computed: a test shows that a POST never computes it. */
        public synchronized boolean computed() {
            return done;
        }
    }
}
