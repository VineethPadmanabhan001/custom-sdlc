package aisdlc.ui.security;

import org.springframework.stereotype.Component;

/**
 * The port the server listens on, once it listens. The Host and Origin checks compare against it (8.4). Until it is set
 * (and in a test without a server) no request passes the Host check: the filter fails closed.
 */
@Component
public final class ServerPort {

    /** The only address the UI binds to and names (8.2). Fixed in code, not configurable. */
    public static final String LOOPBACK = "127.0.0.1";

    private volatile int port = -1;

    public void set(int port) {
        this.port = port;
    }

    /** The port, or -1 before the server listens. */
    public int get() {
        return port;
    }

    /** {@code 127.0.0.1:<port>}, the only accepted {@code Host}; null before the server listens. */
    public String host() {
        int p = port;
        return p > 0 ? LOOPBACK + ":" + p : null;
    }

    /** {@code http://127.0.0.1:<port>}, the only accepted {@code Origin}; null before the server listens. */
    public String origin() {
        String h = host();
        return h == null ? null : "http://" + h;
    }
}
