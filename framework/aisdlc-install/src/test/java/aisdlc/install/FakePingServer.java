package aisdlc.install;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** A stand-in for {@code copilot --server --stdio}: answers one ping with protocol 3, after a notification. */
public final class FakePingServer {

    public static void main(String[] args) throws IOException {
        InputStream in = System.in;
        OutputStream out = System.out;
        String request = ProtocolPing.Frames.readFrame(in);
        if (request == null || !request.contains("\"method\":\"ping\"")) {
            System.exit(2);
        }
        frame(out, "{\"jsonrpc\":\"2.0\",\"method\":\"log\",\"params\":{\"text\":\"hello\"}}");
        frame(out, "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"message\":\"pong\",\"protocolVersion\":3}}");
        out.flush();
    }

    private static void frame(OutputStream out, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        out.write(("Content-Length: " + b.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(b);
    }
}
