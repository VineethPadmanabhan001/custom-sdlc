package aisdlc.docs;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The checks of {@code docs web}, in the order of the spec (section 13.2), run on the first URL and on every redirect
 * target before any request is made to it:
 * <ol>
 *   <li>scheme: {@code https} only;</li>
 *   <li>length (at most {@code network.docs.maxUrlLength}), no user info, no port other than the default;</li>
 *   <li>the host, and the path prefix of the entry, must match an entry of the allow list;</li>
 *   <li>a query string is refused unless a matching entry names every parameter; the fragment is dropped.</li>
 * </ol>
 * The checks are deliberately narrow. Anything that is not plain printable ASCII, that has a dot segment, an encoded
 * slash or backslash, a path parameter ({@code ;}), or an authority that is not exactly {@code host[:port]} is refused,
 * so the string that was checked is the string a server will see.
 *
 * <p>A loopback {@code http} URL on any port is allowed only after {@link #allowLoopbackHttpForTests()}, which is
 * package-private: no command line option or configuration key reaches it (O-30).
 */
public final class UrlPolicy {

    /** A URL the policy refused; the message says why and is safe to show and to log. */
    public static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Refusal(String reason) {
            super(reason);
        }
    }

    /** A URL that passed: the URL to request (no fragment) and the entries that allowed it. */
    public record Checked(URI uri, List<AllowList.Entry> entries) {
    }

    private static final Set<String> LOOPBACK_HOSTS = Set.of("127.0.0.1", "localhost");

    private final AllowList allowList;
    private final int maxUrlLength;
    private final boolean loopbackHttp;

    private UrlPolicy(AllowList allowList, int maxUrlLength, boolean loopbackHttp) {
        this.allowList = allowList;
        this.maxUrlLength = maxUrlLength;
        this.loopbackHttp = loopbackHttp;
    }

    public static UrlPolicy of(AllowList allowList, int maxUrlLength) {
        return new UrlPolicy(allowList, maxUrlLength, false);
    }

    /** The test switch: also allows {@code http} to a loopback host, on any port. Not reachable outside the package. */
    UrlPolicy allowLoopbackHttpForTests() {
        return new UrlPolicy(allowList, maxUrlLength, true);
    }

    public AllowList allowList() {
        return allowList;
    }

    /** Checks a URL; returns what to request, or throws {@link Refusal}. */
    public Checked check(String url) {
        if (url == null || url.isEmpty()) {
            throw new Refusal("the URL is empty");
        }
        // 1. scheme
        String scheme = schemeOf(url);
        boolean https = scheme.equals("https");
        boolean testHttp = loopbackHttp && scheme.equals("http");
        if (!https && !testHttp) {
            throw new Refusal("only https URLs are allowed");
        }
        // 2. length, characters, user info, port
        if (url.length() > maxUrlLength) {
            throw new Refusal("the URL is longer than " + maxUrlLength + " characters");
        }
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= 0x20 || c >= 0x7F) {
                throw new Refusal("the URL holds a space, a control character or a non-ASCII character");
            }
            if (c == '\\' || c == '"' || c == '<' || c == '>' || c == '^' || c == '`' || c == '{' || c == '|' || c == '}') {
                throw new Refusal("the URL holds a character that is not allowed in a URL: " + c);
            }
        }
        String noFragment = url;
        int hash = url.indexOf('#');
        if (hash >= 0) {
            noFragment = url.substring(0, hash);
        }
        URI uri;
        try {
            uri = new URI(noFragment);
        } catch (URISyntaxException e) {
            throw new Refusal("the URL is not valid");
        }
        if (uri.isOpaque() || uri.getRawAuthority() == null || uri.getHost() == null) {
            throw new Refusal("the URL has no host");
        }
        if (uri.getRawUserInfo() != null) {
            throw new Refusal("a URL with user info is not allowed");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        String expectedAuthority = host + (port == -1 ? "" : ":" + port);
        if (!uri.getRawAuthority().toLowerCase(Locale.ROOT).equals(expectedAuthority)) {
            throw new Refusal("the host part of the URL is not plain host[:port]");
        }
        if (testHttp) {
            if (!LOOPBACK_HOSTS.contains(host)) {
                throw new Refusal("only https URLs are allowed");
            }
        } else if (port != -1 && port != 443) {
            throw new Refusal("a port other than the default is not allowed");
        }
        String rawPath = uri.getRawPath();
        if (rawPath == null || rawPath.isEmpty()) {
            rawPath = "/";
        }
        checkPath(rawPath);
        // 3. the allow list
        List<AllowList.Entry> matching = allowList.matching(host, rawPath);
        if (matching.isEmpty()) {
            throw new Refusal("the host or path is not on the documentation allow list");
        }
        // 4. query string
        boolean hasQuery = noFragment.indexOf('?') >= 0;
        if (hasQuery) {
            List<String> names = queryNames(uri.getRawQuery());
            List<AllowList.Entry> permitting = new ArrayList<>();
            for (AllowList.Entry e : matching) {
                if (!e.params().isEmpty() && e.params().containsAll(names)) {
                    permitting.add(e);
                }
            }
            if (permitting.isEmpty()) {
                throw new Refusal(names.isEmpty()
                        ? "a query string is not allowed"
                        : "a query string is not allowed (parameters: " + String.join(", ", names) + ")");
            }
            matching = permitting;
        }
        String target = scheme + "://" + uri.getRawAuthority().toLowerCase(Locale.ROOT) + rawPath
                + (hasQuery ? "?" + uri.getRawQuery() : "");
        return new Checked(URI.create(target), matching);
    }

    private static String schemeOf(String url) {
        int colon = url.indexOf(':');
        if (colon <= 0 || !url.startsWith("//", colon + 1)) {
            return "";
        }
        return url.substring(0, colon).toLowerCase(Locale.ROOT);
    }

    private static void checkPath(String rawPath) {
        if (rawPath.indexOf(';') >= 0) {
            throw new Refusal("a path parameter (;) is not allowed");
        }
        String decoded = percentDecode(rawPath, "path");
        if (rawPath.toLowerCase(Locale.ROOT).contains("%2f")) {
            throw new Refusal("an encoded slash in the path is not allowed");
        }
        if (decoded.indexOf('\\') >= 0) {
            throw new Refusal("a backslash in the path is not allowed");
        }
        for (String seg : decoded.split("/", -1)) {
            if (seg.equals(".") || seg.equals("..")) {
                throw new Refusal("a dot segment in the path is not allowed");
            }
        }
    }

    private static List<String> queryNames(String rawQuery) {
        List<String> names = new ArrayList<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return names;
        }
        if (rawQuery.indexOf(';') >= 0) {
            throw new Refusal("a query string with ';' is not allowed");
        }
        for (String part : rawQuery.split("&", -1)) {
            if (part.isEmpty()) {
                throw new Refusal("an empty query parameter is not allowed");
            }
            int eq = part.indexOf('=');
            String name = percentDecode(eq < 0 ? part : part.substring(0, eq), "query").replace('+', ' ');
            if (name.isEmpty()) {
                throw new Refusal("a query parameter without a name is not allowed");
            }
            names.add(name);
        }
        return names;
    }

    /** Decodes %XX as UTF-8 bytes; refuses a malformed escape, a NUL or a control character. */
    static String percentDecode(String s, String what) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%') {
                if (i + 2 >= s.length()) {
                    throw new Refusal("a malformed % escape in the " + what);
                }
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi < 0 || lo < 0) {
                    throw new Refusal("a malformed % escape in the " + what);
                }
                int b = hi * 16 + lo;
                if (b < 0x20 || b == 0x7F) {
                    throw new Refusal("an encoded control character in the " + what + " is not allowed");
                }
                bytes.write(b);
                i += 2;
            } else {
                bytes.write(c);
            }
        }
        return new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }
}
