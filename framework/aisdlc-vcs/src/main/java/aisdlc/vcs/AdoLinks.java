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
