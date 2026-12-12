package aisdlc.install;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The raw protocol {@code ping} (laptop check 1b): start {@code copilot --server --no-auto-update --stdio}, send one
 * JSON-RPC {@code ping} with Content-Length framing, read {@code protocolVersion} from the answer, close. No SDK and no
 * model call. {@link #exchange} works on any two streams, so a test feeds it a canned stream; {@link #system} starts the
 * real CLI and is used by {@code doctor} and by WP25's probe.
 */
@FunctionalInterface
public interface ProtocolPing {

    /** What the ping found. {@code protocolVersion} is null when the CLI did not give one. */
    record Result(boolean ok, Integer protocolVersion, String message) {

        public static Result ok(int protocolVersion) {
            return new Result(true, protocolVersion, "protocol " + protocolVersion);
        }

        public static Result failed(String message) {
            return new Result(false, null, message);
        }
    }

    /** Pings the CLI that {@code launch} starts. */
    Result ping(List<String> launch);

    /** The real ping: starts the CLI as a server on stdio, with a timeout, and ends the whole process tree. */
    static ProtocolPing system() {
        return launch -> {
            List<String> cmd = new java.util.ArrayList<>(launch);
            cmd.addAll(List.of("--server", "--no-auto-update", "--stdio"));
            Process p;
            try {
                p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            } catch (IOException | RuntimeException e) {
                return Result.failed("cannot start the Copilot CLI: " + e.getMessage());
            }
            try {
                CompletableFuture<Result> answer = CompletableFuture.supplyAsync(
                        () -> exchange(p.getInputStream(), p.getOutputStream()));
                try {
                    return answer.get(Frames.TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                } catch (TimeoutException e) {
                    return Result.failed("no answer to ping within " + Frames.TIMEOUT.toSeconds() + " seconds");
                } catch (ExecutionException e) {
                    return Result.failed("ping failed: " + e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return Result.failed("interrupted");
                }
            } finally {
                p.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
        };
    }

    /** Sends the ping on {@code out} and reads frames from {@code in} until the answer to it. Closes nothing. */
    static Result exchange(InputStream in, OutputStream out) {
        try {
            byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":" + Frames.PING_ID + ",\"method\":\"ping\",\"params\":{}}")
                    .getBytes(StandardCharsets.UTF_8);
            out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            return Frames.readAnswer(in);
        } catch (IOException e) {
            return Result.failed("cannot talk to the Copilot CLI: " + e.getMessage());
        }
    }

    /** Parses a canned stream (for tests): the frames the CLI would send. */
    static Result parse(InputStream in) {
        try {
            return Frames.readAnswer(in);
        } catch (IOException e) {
            return Result.failed("cannot read the answer: " + e.getMessage());
        }
    }

    /** Content-Length framing. */
    final class Frames {
        static final int PING_ID = 1;
        static final Duration TIMEOUT = Duration.ofSeconds(30);
        private static final int MAX_FRAME = 4 * 1024 * 1024;

        private Frames() {
        }

        /** Reads frames until the answer to the ping; notifications and other messages before it are skipped. */
        static Result readAnswer(InputStream in) throws IOException {
            for (int i = 0; i < 200; i++) {
                String body = readFrame(in);
                if (body == null) {
                    return Result.failed("the CLI closed the stream without answering ping");
                }
                JsonNode node;
                try {
                    node = Json.parse(body);
                } catch (RuntimeException e) {
                    continue;
                }
                JsonNode id = node.get("id");
                if (id == null || !id.canConvertToInt() || id.asInt() != PING_ID || node.has("method")) {
                    continue;
                }
                JsonNode error = node.get("error");
                if (error != null && !error.isNull()) {
                    JsonNode m = error.get("message");
                    return Result.failed("ping was refused: " + (m == null ? error.toString() : m.asText()));
                }
                JsonNode result = node.get("result");
                JsonNode version = result == null ? null : result.get("protocolVersion");
                if (version == null || !version.canConvertToInt()) {
                    return new Result(false, null, "the answer to ping has no protocolVersion");
                }
                return Result.ok(version.asInt());
            }
            return Result.failed("no answer to ping among the first 200 messages");
        }

        /** One frame's body, or null at the end of the stream. */
        static String readFrame(InputStream in) throws IOException {
            int length = -1;
            while (true) {
                String line = readHeaderLine(in);
                if (line == null) {
                    return null;
                }
                if (line.isEmpty()) {
                    break;
                }
                int colon = line.indexOf(':');
                if (colon > 0 && line.substring(0, colon).strip().equalsIgnoreCase("Content-Length")) {
                    try {
                        length = Integer.parseInt(line.substring(colon + 1).strip());
                    } catch (NumberFormatException e) {
                        throw new IOException("bad Content-Length: " + line);
                    }
                }
            }
            if (length < 0 || length > MAX_FRAME) {
                throw new IOException("frame without a usable Content-Length");
            }
            byte[] buf = in.readNBytes(length);
            if (buf.length < length) {
                return null;
            }
            return new String(buf, StandardCharsets.UTF_8);
        }

        private static String readHeaderLine(InputStream in) throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            int c;
            boolean any = false;
            while ((c = in.read()) != -1) {
                any = true;
                if (c == '\n') {
                    String s = line.toString(StandardCharsets.US_ASCII);
                    return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
                }
                line.write(c);
                if (line.size() > 8192) {
                    throw new IOException("header line too long");
                }
            }
            return any ? line.toString(StandardCharsets.US_ASCII) : null;
        }
    }
}
