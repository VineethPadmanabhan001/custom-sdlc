package aisdlc.docs;

import java.io.IOException;
import java.net.URI;

/**
 * How one request reaches the network (DD-25, {@code network.route}). A route makes exactly one GET request and never
 * follows a redirect: {@link DocsWeb} checks every hop itself. The caller has already checked the URI.
 */
public interface Route {

    /**
     * Sends one GET to {@code uri}. Reads the body only for a 2xx response whose content type starts with
     * {@code text/}, and at most {@code maxBodyBytes} of it.
     */
    Hop get(URI uri, int maxBodyBytes) throws IOException;
}
