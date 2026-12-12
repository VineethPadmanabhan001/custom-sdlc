package aisdlc.docs;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/**
 * The {@code java} route: {@link HttpURLConnection}, with redirects off. {@link #system} also turns on
 * {@code java.net.useSystemProxies}, so a corporate proxy with Windows sign-in can work (DD-25).
 */
public final class JavaRoute implements Route {

    private final int timeoutMs;

    public JavaRoute(int timeoutSeconds) {
        this.timeoutMs = Math.max(1, timeoutSeconds) * 1000;
    }

    /** The route for the real command: system proxies on. Call before the first connection of the process. */
    public static JavaRoute system(int timeoutSeconds) {
        if (System.getProperty("java.net.useSystemProxies") == null) {
            System.setProperty("java.net.useSystemProxies", "true");
        }
        return new JavaRoute(timeoutSeconds);
    }

    @Override
    public Hop get(URI uri, int maxBodyBytes) throws IOException {
        HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
        try {
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestProperty("User-Agent", "aisdlc-docs");
            c.setRequestProperty("Accept", "text/html, text/plain;q=0.9");
            c.setRequestProperty("Accept-Encoding", "identity");
            int status = c.getResponseCode();
            String location = c.getHeaderField("Location");
            String type = c.getContentType();
            boolean success = status >= 200 && status < 300;
            if (!success || type == null || !type.toLowerCase(Locale.ROOT).trim().startsWith("text/")) {
                return new Hop(status, location, type, null, false);
            }
            try (InputStream raw = c.getInputStream()) {
                InputStream in = raw;
                String encoding = c.getContentEncoding();
                if (encoding != null && encoding.equalsIgnoreCase("gzip")) {
                    in = new GZIPInputStream(raw);
                } else if (encoding != null && !encoding.equalsIgnoreCase("identity")) {
                    throw new IOException("the server used a content encoding that is not supported: " + encoding);
                }
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                boolean cut = false;
                int read;
                while ((read = in.read(buf)) >= 0) {
                    int room = maxBodyBytes - body.size();
                    if (read > room) {
                        body.write(buf, 0, Math.max(0, room));
                        cut = true;
                        break;
                    }
                    body.write(buf, 0, read);
                }
                return new Hop(status, location, type, body.toByteArray(), cut);
            }
        } finally {
            c.disconnect();
        }
    }
}
