package aisdlc.docs;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** A stub HTTP server on 127.0.0.1 and a free port, for the tests. Counts every request it gets. */
final class StubServer implements AutoCloseable {

    record Reply(int status, String contentType, byte[] body, Map<String, String> headers) {
    }

    private final HttpServer server;
    private final Map<String, Reply> routes = new ConcurrentHashMap<>();
    private final AtomicInteger hits = new AtomicInteger();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> methods = new CopyOnWriteArrayList<>();

    StubServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    private void handle(HttpExchange ex) throws IOException {
        hits.incrementAndGet();
        String target = ex.getRequestURI().getRawPath()
                + (ex.getRequestURI().getRawQuery() == null ? "" : "?" + ex.getRequestURI().getRawQuery());
        requests.add(target);
        methods.add(ex.getRequestMethod());
        Reply r = routes.get(ex.getRequestURI().getRawPath());
        if (r == null) {
            byte[] nf = "not found".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain");
            ex.sendResponseHeaders(404, nf.length);
            ex.getResponseBody().write(nf);
            ex.close();
            return;
        }
        if (r.contentType() != null) {
            ex.getResponseHeaders().add("Content-Type", r.contentType());
        }
        r.headers().forEach((k, v) -> ex.getResponseHeaders().add(k, v));
        if (r.body().length == 0) {
            ex.sendResponseHeaders(r.status(), -1);
        } else {
            ex.sendResponseHeaders(r.status(), r.body().length);
            ex.getResponseBody().write(r.body());
        }
        ex.close();
    }

    int port() {
        return server.getAddress().getPort();
    }

    /** {@code http://127.0.0.1:<port><path>}. */
    String url(String path) {
        return "http://127.0.0.1:" + port() + path;
    }

    /** The same server under another host name, which no allow list names. */
    String urlViaLocalhost(String path) {
        return "http://localhost:" + port() + path;
    }

    StubServer page(String path, String contentType, String body) {
        routes.put(path, new Reply(200, contentType, body.getBytes(StandardCharsets.UTF_8), Map.of()));
        return this;
    }

    StubServer redirect(String path, String location) {
        routes.put(path, new Reply(302, null, new byte[0], Map.of("Location", location)));
        return this;
    }

    StubServer raw(String path, int status, String contentType, byte[] body) {
        routes.put(path, new Reply(status, contentType, body, Map.of()));
        return this;
    }

    int hits() {
        return hits.get();
    }

    List<String> requests() {
        return requests;
    }

    List<String> methods() {
        return methods;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
