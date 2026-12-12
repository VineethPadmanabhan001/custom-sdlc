package aisdlc.docs;

/**
 * What one request of a {@link Route} returned. {@code location} is the raw {@code Location} header (null when there
 * is none); {@code contentType} the raw {@code Content-Type} header; {@code body} the response body, filled only for a
 * 2xx response with a {@code text/*} content type, at most the byte limit of the request, else empty.
 */
public record Hop(int status, String location, String contentType, byte[] body, boolean bodyCut) {

    public Hop {
        body = body == null ? new byte[0] : body;
    }

    public boolean redirect() {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    public boolean success() {
        return status >= 200 && status < 300;
    }
}
