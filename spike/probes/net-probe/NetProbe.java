import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spike check 16: can Java reach the sites through the corporate proxy?
 *
 * Run (single-file source launch, Java 17+):
 *   java -Djava.net.useSystemProxies=true NetProbe.java [--targets targets.txt] [--out out]
 *        [--only httpclient|urlconnection] [--clear-tunneling-schemes]
 *
 * It makes GET requests only, with no query strings. For each target it tries two ways:
 *   (a) java.net.http.HttpClient with the system proxy selector
 *   (b) HttpURLConnection with java.net.useSystemProxies=true
 * It writes out/net-probe-java.txt (full detail) and out/net-probe-java.tsv (one line per try).
 */
public class NetProbe {

    static final String UA = "net-probe/1.0";
    static final int MAX_BYTES = 2_000_000;
    static final int MAX_REDIRECTS = 5;

    static class Target {
        final String url;
        final String tag;
        Target(String url, String tag) { this.url = url; this.tag = tag; }
    }

    static class Result {
        String url, tag, method, proxy = "", finalUrl = "", contentType = "", text = "", error = "", verdict = "";
        int status = -1;
        long bytes;
        boolean capped;
        int textChars;
        long ms;
        List<String> hops = new ArrayList<>();
    }

    static final StringBuilder report = new StringBuilder();
    static final StringBuilder tsv = new StringBuilder();

    public static void main(String[] args) throws Exception {
        Path targetsFile = Path.of("targets.txt");
        Path out = Path.of("out");
        boolean doClient = true;
        boolean doConn = true;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--targets" -> targetsFile = Path.of(args[++i]);
                case "--out" -> out = Path.of(args[++i]);
                case "--only" -> {
                    String v = args[++i];
                    doClient = v.equals("httpclient");
                    doConn = v.equals("urlconnection");
                }
                case "--clear-tunneling-schemes" -> {
                    // Must be set before the first HTTPS request. Same as passing -D on the command line.
                    System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
                    System.setProperty("jdk.http.auth.proxying.disabledSchemes", "");
                }
                default -> {
                    System.err.println("Unknown argument: " + args[i]);
                    System.exit(4);
                }
            }
        }
        // Ask the JDK to read the Windows proxy settings. Better passed as -D on the command line.
        if (System.getProperty("java.net.useSystemProxies") == null) {
            System.setProperty("java.net.useSystemProxies", "true");
            say("Note: java.net.useSystemProxies was not set; the probe set it to true itself.");
        }

        say("net-probe, check 16 (Java)");
        say("Started: " + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        environment();
        tsv.append("tag\tmethod\tstatus\tbytes\ttext_chars\tverdict\tfinal_url\ttarget\n");

        List<Target> targets = readTargets(targetsFile);
        say("");
        say("Targets read: " + targets.size());
        for (Target t : targets) {
            try {
                allowedHosts.add(URI.create(t.url).getHost().toLowerCase());
            } catch (Exception e) {
                say("Bad URL in targets file: " + t.url);
            }
        }
        say("Redirects are followed only to these hosts: " + allowedHosts.size() + " hosts from the targets file.");
        for (Target t : targets) {
            if (t.url.contains("FILL-IN")) {
                say("");
                say("SKIPPED (placeholder not filled in): " + t.url + "  [" + t.tag + "]");
                continue;
            }
            if (t.url.contains("?") || t.url.contains("#")) {
                say("");
                say("SKIPPED (no query strings or fragments allowed): " + t.url);
                continue;
            }
            if (doClient) {
                record(fetchWithHttpClient(t));
            }
            if (doConn) {
                record(fetchWithUrlConnection(t));
            }
            Thread.sleep(200);
        }
        summary();
        Files.createDirectories(out);
        Files.writeString(out.resolve("net-probe-java.txt"), report.toString(), StandardCharsets.UTF_8);
        Files.writeString(out.resolve("net-probe-java.tsv"), tsv.toString(), StandardCharsets.UTF_8);
        System.out.println();
        System.out.println("Wrote " + out.resolve("net-probe-java.txt").toAbsolutePath().normalize());
        System.out.println("Wrote " + out.resolve("net-probe-java.tsv").toAbsolutePath().normalize());
    }

    // ---- environment ----

    static void environment() {
        say("");
        say("ENVIRONMENT");
        say("  java.version=" + System.getProperty("java.version") + "  vendor=" + System.getProperty("java.vendor"));
        say("  java.home=" + System.getProperty("java.home"));
        say("  os=" + System.getProperty("os.name") + " " + System.getProperty("os.version") + "  user=<hidden>");
        for (String k : new String[] {"java.net.useSystemProxies", "http.proxyHost", "http.proxyPort", "https.proxyHost",
                "https.proxyPort", "http.nonProxyHosts", "javax.net.ssl.trustStore", "javax.net.ssl.trustStoreType",
                "jdk.http.auth.tunneling.disabledSchemes", "jdk.http.auth.proxying.disabledSchemes",
                "jdk.http.ntlm.transparentAuth"}) {
            String v = System.getProperty(k);
            say("  -D" + k + " = " + (v == null ? "(not set)" : "\"" + v + "\""));
        }
        for (String k : new String[] {"HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS"}) {
            String v = System.getenv(k);
            say("  env " + k + " = " + (v == null ? "(not set)" : v));
        }
        // The default for the "disabledSchemes" settings lives in the JDK's net.properties file.
        Path np = Path.of(System.getProperty("java.home"), "conf", "net.properties");
        try {
            for (String line : Files.readAllLines(np)) {
                String s = line.strip();
                if (s.startsWith("jdk.http.auth") || s.startsWith("jdk.http.ntlm")) {
                    say("  net.properties: " + s);
                }
            }
        } catch (IOException e) {
            say("  (could not read " + np + ": " + e + ")");
        }
        say("  Meaning: with the JDK default, only Basic is disabled for HTTPS tunnels. NTLM and Negotiate are allowed.");
        say("  If you see 'Unable to tunnel through proxy ... 407', run again with:");
        say("    -Djdk.http.auth.tunneling.disabledSchemes= (empty)   and see the README.");
    }

    // ---- targets ----

    static List<Target> readTargets(Path file) throws IOException {
        List<Target> list = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String s = line.strip();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            String[] parts = s.split("\\s+", 2);
            list.add(new Target(parts[0], parts.length > 1 ? parts[1].strip() : ""));
        }
        return list;
    }

    // ---- way (a): java.net.http.HttpClient ----

    static Result fetchWithHttpClient(Target t) {
        Result r = start(t, "HttpClient");
        long t0 = System.nanoTime();
        try {
            r.proxy = proxyFor(t.url);
            HttpClient client = HttpClient.newBuilder()
                    .proxy(ProxySelector.getDefault())
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(15))
                    .build();
            URI u = URI.create(t.url);
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                HttpRequest req = HttpRequest.newBuilder(u)
                        .GET()
                        .timeout(Duration.ofSeconds(30))
                        .header("User-Agent", UA)
                        .header("Accept", "text/html,text/plain,application/xhtml+xml;q=0.9,*/*;q=0.5")
                        .build();
                HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
                int code = resp.statusCode();
                String loc = resp.headers().firstValue("Location").orElse(null);
                if (code >= 300 && code < 400 && loc != null) {
                    resp.body().close();
                    r.hops.add(code + " " + u);
                    u = u.resolve(loc);
                    if (!allowedHost(u.getHost())) {
                        r.error = "Redirect to " + u + " was NOT followed: that host is not in targets.txt.";
                        break;
                    }
                    if (hop == MAX_REDIRECTS) {
                        r.error = "Too many redirects (more than " + MAX_REDIRECTS + ")";
                    }
                    continue;
                }
                r.status = code;
                r.finalUrl = u.toString();
                r.contentType = resp.headers().firstValue("Content-Type").orElse("");
                try (InputStream in = resp.body()) {
                    readBody(r, in);
                }
                break;
            }
        } catch (Exception e) {
            r.error = stack(e);
        }
        r.ms = (System.nanoTime() - t0) / 1_000_000;
        return finish(r);
    }

    // ---- way (b): HttpURLConnection, redirects followed by hand so each hop is recorded ----

    static Result fetchWithUrlConnection(Target t) {
        Result r = start(t, "HttpURLConnection");
        long t0 = System.nanoTime();
        try {
            r.proxy = proxyFor(t.url);
            URL u = new URL(t.url);
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                HttpURLConnection con = (HttpURLConnection) u.openConnection();
                con.setInstanceFollowRedirects(false);
                con.setRequestMethod("GET");
                con.setConnectTimeout(15_000);
                con.setReadTimeout(30_000);
                con.setRequestProperty("User-Agent", UA);
                con.setRequestProperty("Accept", "text/html,text/plain,application/xhtml+xml;q=0.9,*/*;q=0.5");
                int code = con.getResponseCode();
                String loc = con.getHeaderField("Location");
                if (code >= 300 && code < 400 && loc != null) {
                    r.hops.add(code + " " + u);
                    u = new URL(u, loc);
                    con.disconnect();
                    if (!allowedHost(u.getHost())) {
                        r.error = "Redirect to " + u + " was NOT followed: that host is not in targets.txt.";
                        break;
                    }
                    if (hop == MAX_REDIRECTS) {
                        r.error = "Too many redirects (more than " + MAX_REDIRECTS + ")";
                    }
                    continue;
                }
                r.status = code;
                r.finalUrl = u.toString();
                r.contentType = con.getContentType() == null ? "" : con.getContentType();
                InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
                if (in != null) {
                    try (in) {
                        readBody(r, in);
                    }
                }
                con.disconnect();
                break;
            }
        } catch (Exception e) {
            r.error = stack(e);
        }
        r.ms = (System.nanoTime() - t0) / 1_000_000;
        return finish(r);
    }

    // ---- helpers ----

    /** Hosts of the targets file. A redirect to any other host is recorded but never followed. */
    static final java.util.Set<String> allowedHosts = new java.util.HashSet<>();

    static boolean allowedHost(String host) {
        return host != null && allowedHosts.contains(host.toLowerCase());
    }

    static Result start(Target t, String method) {
        Result r = new Result();
        r.url = t.url;
        r.tag = t.tag;
        r.method = method;
        return r;
    }

    static String proxyFor(String url) {
        try {
            return String.valueOf(ProxySelector.getDefault().select(URI.create(url)));
        } catch (Exception e) {
            return "(could not ask the proxy selector: " + e + ")";
        }
    }

    static void readBody(Result r, InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        long total = 0;
        while ((n = in.read(chunk)) > 0) {
            total += n;
            if (buf.size() < MAX_BYTES) {
                buf.write(chunk, 0, Math.min(n, MAX_BYTES - buf.size()));
            } else {
                r.capped = true;
                break;
            }
        }
        r.bytes = total;
        String ct = r.contentType.toLowerCase();
        boolean textual = ct.isEmpty() || ct.contains("text/") || ct.contains("html") || ct.contains("xml") || ct.contains("json");
        if (!textual) {
            r.text = "(not text: " + r.contentType + ")";
            return;
        }
        String visible = ct.contains("html") || ct.isEmpty() ? htmlToText(decode(buf.toByteArray(), ct)) : decode(buf.toByteArray(), ct).replaceAll("\\s+", " ").strip();
        r.textChars = visible.length();
        r.text = visible.length() <= 200 ? visible : visible.substring(0, 200);
    }

    static String decode(byte[] b, String contentType) {
        Matcher m = Pattern.compile("charset=([\\w.:-]+)", Pattern.CASE_INSENSITIVE).matcher(contentType);
        if (m.find()) {
            try {
                return new String(b, Charset.forName(m.group(1)));
            } catch (Exception ignored) {
                // fall through to UTF-8
            }
        }
        return new String(b, StandardCharsets.UTF_8);
    }

    /** A crude HTML-to-text: drop scripts, styles and comments, drop tags, decode a few entities, squeeze spaces. */
    static String htmlToText(String html) {
        String s = html;
        s = s.replaceAll("(?is)<!--.*?-->", " ");
        s = s.replaceAll("(?is)<(script|style|noscript|svg|head)\\b.*?</\\1>", " ");
        s = s.replaceAll("(?s)<[^>]*>", " ");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'");
        return s.replaceAll("\\s+", " ").strip();
    }

    static String stack(Throwable e) {
        StringWriter sw = new StringWriter();
        e.printStackTrace(new PrintWriter(sw));
        return sw.toString().strip();
    }

    static Result finish(Result r) {
        boolean mirror = r.tag.startsWith("maven");
        if (!r.error.isEmpty()) {
            r.verdict = "FAIL (error). " + hint(r.error);
        } else if (r.status == 407) {
            r.verdict = "FAIL (HTTP 407: the proxy wants a sign-in this way of fetching did not give)";
        } else if (r.status >= 200 && r.status < 300) {
            if (mirror) {
                r.verdict = "OK (reached the mirror)";
            } else if (r.textChars >= 200) {
                r.verdict = "OK";
            } else {
                r.verdict = "LOW-TEXT (reached, but fewer than 200 readable characters; page may be built by script)";
            }
        } else {
            r.verdict = "FAIL (HTTP " + r.status + ")";
        }
        return r;
    }

    static String hint(String err) {
        if (err.contains("PKIX") || err.contains("SSLHandshakeException") || err.contains("certification path")) {
            return "Hint: Java does not trust the certificate. Custom CA? See README, step on trust stores.";
        }
        if (err.contains("407")) {
            return "Hint: the proxy asked for a sign-in. See README, step on NTLM and tunneling.";
        }
        if (err.contains("UnknownHostException")) {
            return "Hint: the name did not resolve. Is the proxy in use? (proxy line above)";
        }
        if (err.contains("timed out") || err.contains("HttpConnectTimeoutException")) {
            return "Hint: no answer in time. Direct connection blocked and no proxy in use?";
        }
        return "";
    }

    static void record(Result r) {
        System.out.printf("%-60s %-18s %-4s %s%n", abbreviate(r.url, 60), r.method,
                r.status < 0 ? "-" : String.valueOf(r.status), r.verdict.split("\\.")[0]);
        quiet = true;
        say("");
        say("TARGET       " + r.url);
        say("TAG          " + r.tag);
        say("METHOD       " + r.method);
        say("PROXY        " + r.proxy);
        say("STATUS       " + (r.status < 0 ? "(none)" : r.status));
        say("FINAL_URL    " + r.finalUrl);
        say("REDIRECTS    " + (r.hops.isEmpty() ? "none" : String.join("  ->  ", r.hops)));
        say("CONTENT_TYPE " + r.contentType);
        say("BYTES        " + r.bytes + (r.capped ? " (stopped reading at " + MAX_BYTES + ")" : ""));
        say("TEXT_CHARS   " + r.textChars);
        say("TEXT_200     " + r.text);
        say("ELAPSED_MS   " + r.ms);
        if (!r.error.isEmpty()) {
            say("ERROR");
            for (String l : r.error.split("\\R")) {
                say("    " + l);
            }
        }
        say("VERDICT      " + r.verdict);
        tsv.append(r.tag).append('\t').append(r.method).append('\t').append(r.status).append('\t').append(r.bytes)
                .append('\t').append(r.textChars).append('\t').append(r.verdict.split("\\.")[0]).append('\t')
                .append(r.finalUrl).append('\t').append(r.url).append('\n');
        quiet = false;
    }

    static void summary() {
        say("");
        say("SUMMARY (one line per try; full detail above)");
        for (String line : tsv.toString().split("\n")) {
            say("  " + line);
        }
    }

    static String abbreviate(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 3) + "...";
    }

    static boolean quiet;

    static void say(String line) {
        report.append(line).append(System.lineSeparator());
        if (!quiet) {
            System.out.println(line);
        }
    }
}
