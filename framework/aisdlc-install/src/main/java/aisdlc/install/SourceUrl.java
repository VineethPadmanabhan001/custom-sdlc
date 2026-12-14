package aisdlc.install;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a knowledge source may be cloned from (D-015, the network limit; slice 2 spec sections 1 and 8.5). The
 * configuration has no organisation key, so the lead's rule is: an Azure DevOps URL of the same organisation as the team
 * kit's remote, or a local path or {@code file:} URL (no network traffic: tests and offline mirrors). Anything else is
 * refused. The forms are those of {@code aisdlc-vcs}'s {@code AdoLinks}, parsed here because install does not depend on
 * vcs.
 */
final class SourceUrl {

    /** {@code https://[user@]dev.azure.com/<org>/...}. */
    private static final Pattern HTTPS = Pattern.compile("^https://(?:[^@/\\s]+@)?dev\\.azure\\.com/([^/?#\\s]+)/\\S+$",
            Pattern.CASE_INSENSITIVE);
    /** {@code https://[user@]<org>.visualstudio.com/...}. */
    private static final Pattern SUBDOMAIN = Pattern.compile(
            "^https://(?:[^@/\\s]+@)?([A-Za-z0-9][A-Za-z0-9-]*)\\.visualstudio\\.com/\\S+$", Pattern.CASE_INSENSITIVE);
    /** {@code git@ssh.dev.azure.com:v3/<org>/...}, {@code ssh://git@ssh.dev.azure.com/v3/<org>/...}, and the vs-ssh host. */
    private static final Pattern SSH = Pattern.compile(
            "^(?:ssh://)?[^@/\\s]+@(?:ssh\\.dev\\.azure\\.com|vs-ssh\\.visualstudio\\.com)[:/]v3/([^/\\s]+)/\\S+$",
            Pattern.CASE_INSENSITIVE);
    /** A user part with a password: {@code https://user:secret@host/...}. */
    private static final Pattern PASSWORD = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*://[^/@\\s]*:[^/@\\s]*@.*");
    /** A drive path: {@code C:\...} or {@code C:/...}. */
    private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:[\\\\/].*");
    /** {@code file:///C:/...}, {@code file:///srv/...} or {@code file://localhost/...}: no host but this one. */
    private static final Pattern FILE = Pattern.compile("^file:(?://(?:localhost)?)?/(?!/).*", Pattern.CASE_INSENSITIVE);

    private SourceUrl() {
    }

    /** The Azure DevOps organisation a git URL names, in lower case; empty when it is not an Azure DevOps URL. */
    static Optional<String> adoOrganisation(String url) {
        if (url == null) {
            return Optional.empty();
        }
        String u = url.strip();
        for (Pattern p : new Pattern[] {HTTPS, SUBDOMAIN, SSH}) {
            Matcher m = p.matcher(u);
            if (m.matches()) {
                return Optional.of(m.group(1).toLowerCase(Locale.ROOT));
            }
        }
        return Optional.empty();
    }

    /**
     * A path on this machine, or a {@code file:} URL with no other host: git reads it without network traffic. A UNC path
     * ({@code \\server\share}) or a {@code file://server/} URL reaches another machine, so it is not local.
     */
    static boolean isLocal(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String u = url.strip();
        if (u.startsWith("-") || u.chars().anyMatch(Character::isISOControl)) {
            return false;
        }
        if (FILE.matcher(u).matches()) {
            return true;
        }
        if (u.contains("://") || u.startsWith("\\\\") || u.startsWith("//")) {
            return false;
        }
        return DRIVE.matcher(u).matches() || u.startsWith("/");
    }

    /**
     * Why the source's URL may not be used; null when it may.
     *
     * @param url       the source's {@code url}
     * @param kitRemote the team kit's remote; null when there is no team kit
     */
    static String refusal(String url, String kitRemote) {
        if (url == null || url.isBlank()) {
            return "it has no url";
        }
        if (PASSWORD.matcher(url.strip()).matches()) {
            return "its url carries a password; the developer's own git sign-in is used, so remove it from the url";
        }
        if (isLocal(url)) {
            return null;
        }
        Optional<String> org = adoOrganisation(url);
        if (org.isEmpty()) {
            return "its url is neither an Azure DevOps url (https://dev.azure.com/<organisation>/..., "
                    + "https://<organisation>.visualstudio.com/... or the ssh forms) nor a local path (the network limit, D-015)";
        }
        Optional<String> kitOrg = adoOrganisation(kitRemote);
        if (kitOrg.isEmpty()) {
            return "its url is on Azure DevOps organisation '" + org.get() + "', but the team kit's remote names no Azure"
                    + " DevOps organisation to compare it with (the network limit, D-015)";
        }
        if (!kitOrg.get().equals(org.get())) {
            return "its url is on Azure DevOps organisation '" + org.get() + "', not the team kit's '" + kitOrg.get()
                    + "' (the network limit, D-015)";
        }
        return null;
    }
}
