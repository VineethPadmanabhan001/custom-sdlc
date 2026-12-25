package aisdlc.vcs;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the "new pull request" link of an Azure DevOps repo from the remote's URL (spec 11.3). Four forms are
 * recognised: https, https with a user part, ssh v3, and the older project-subdomain form. Anything else (a local path
 * in tests and evals) gives no link (O-41).
 */
public final class AdoLinks {

    private static final Pattern HTTPS = Pattern.compile(
            "^https://(?:[^@/\\s]+@)?dev\\.azure\\.com/([^/\\s]+)/([^/\\s]+)/_git/([^/?#\\s]+)/?$");
    private static final Pattern SSH_V3 = Pattern.compile(
            "^(?:ssh://)?[^@/\\s]+@(?:ssh\\.dev\\.azure\\.com|vs-ssh\\.visualstudio\\.com)[:/]v3/([^/]+)/([^/]+)/([^/?#]+?)/?$");
    private static final Pattern SUBDOMAIN = Pattern.compile(
            "^https://(?:[^@/\\s]+@)?([A-Za-z0-9][A-Za-z0-9-]*)\\.visualstudio\\.com/((?:DefaultCollection/)?(?:[^/\\s]+/)?)_git/([^/?#\\s]+)/?$");

    /**
     * Azure DevOps Server on a company's own host (review, design concerns): {@code https://<host>[:port]/<collection
     * path>/<project>/_git/<repo>}, or the same with {@code ssh://}. Only {@link #siblingCloneUrl} reads it: the repo
     * segment after {@code /_git/} is the only part that changes.
     */
    private static final Pattern SERVER = Pattern.compile(
            "^(?:https|ssh)://(?:[^@/\\s]+@)?[A-Za-z0-9.-]+(?::\\d+)?/(?:[^/\\s]+/)+_git/([^/?#\\s]+)/?$");

    private AdoLinks() {
    }

    /** The repo's web address ({@code https://.../_git/<repo>}), or empty when the URL is none of the four forms. */
    public static Optional<String> repoWebUrl(String remoteUrl) {
        if (remoteUrl == null) {
            return Optional.empty();
        }
        String url = remoteUrl.trim();
        Matcher m = HTTPS.matcher(url);
        if (m.matches()) {
            return Optional.of("https://dev.azure.com/" + m.group(1) + "/" + m.group(2) + "/_git/" + m.group(3));
        }
        m = SSH_V3.matcher(url);
        if (m.matches()) {
            return Optional.of("https://dev.azure.com/" + segment(m.group(1)) + "/" + segment(m.group(2)) + "/_git/"
                    + segment(m.group(3)));
        }
        m = SUBDOMAIN.matcher(url);
        if (m.matches()) {
            return Optional.of("https://" + m.group(1) + ".visualstudio.com/" + m.group(2) + "_git/" + m.group(3));
        }
        return Optional.empty();
    }

    /** A repo name {@link #siblingCloneUrl} accepts: letters, digits, dot, dash and underscore, as artifactIds use. */
    private static final Pattern REPO_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$");

    /** True when {@code name} is a repo name {@link #siblingCloneUrl} accepts. */
    public static boolean validRepoName(String name) {
        return name != null && REPO_NAME.matcher(name).matches() && !name.endsWith(".git") && !name.contains("..");
    }

    /**
     * The clone address of another repo in the same Azure DevOps organisation and project as {@code remoteUrl} (DD-33,
     * design section 16.3): the remote's own form (https, https with a user part, ssh v3, the project subdomain, or an
     * Azure DevOps Server address with {@code /_git/}) with its repo name replaced by {@code repo}. Empty when the remote
     * is none of these forms, or the name is not
     * {@link #validRepoName valid}. Only the repo segment changes, so the address cannot leave the remote's host,
     * organisation or project.
     */
    public static Optional<String> siblingCloneUrl(String remoteUrl, String repo) {
        if (remoteUrl == null || !validRepoName(repo)) {
            return Optional.empty();
        }
        String url = remoteUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        for (Pattern p : new Pattern[] {HTTPS, SSH_V3, SUBDOMAIN}) {
            Matcher m = p.matcher(url);
            if (m.matches()) {
                return Optional.of(url.substring(0, m.start(3)) + repo + url.substring(m.end(3)));
            }
        }
        Matcher m = SERVER.matcher(url);
        if (m.matches()) {
            return Optional.of(url.substring(0, m.start(1)) + repo + url.substring(m.end(1)));
        }
        return Optional.empty();
    }

    /** {@code <repo web address>/pullrequestcreate?sourceRef=<source>&targetRef=<target>}. */
    public static Optional<String> pullRequestLink(String remoteUrl, String source, String target) {
        return repoWebUrl(remoteUrl).map(base -> base + "/pullrequestcreate?sourceRef=" + ref(source) + "&targetRef=" + ref(target));
    }

    /** What the developer reads when there is no link: which two branches to pick in the host's web page (O-41). */
    public static String byHandText(String source, String target) {
        return "No pull request link could be built for this remote. Open a pull request by hand: source branch " + source
                + ", target branch " + target + ".";
    }

    private static String segment(String s) {
        return s.replace(" ", "%20");
    }

    /** Branch names keep their slashes; other unsafe characters are percent-encoded. */
    private static String ref(String branch) {
        StringBuilder sb = new StringBuilder();
        for (byte b : branch.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || "-._~/".indexOf(c) >= 0) {
                sb.append(c);
            } else {
                sb.append('%').append(String.format("%02X", b & 0xff));
            }
        }
        return sb.toString();
    }
}
