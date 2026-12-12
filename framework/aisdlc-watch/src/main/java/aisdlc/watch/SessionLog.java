package aisdlc.watch;

import aisdlc.core.ActivityFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Reads or follows a JSON-lines file that another process appends to, such as the CLI's {@code events.jsonl}. Read-only:
 * the file is opened for reading only, with the platform's default sharing, so the writer is never blocked.
 *
 * <p>{@link #poll()} returns the complete lines appended since the last call: only the new bytes are read, and a last
 * line without its newline is kept until the newline arrives. When the file has shrunk, reading starts again from
 * byte 0 and the result says so. A line that is not a JSON object is skipped.
 */
public final class SessionLog {

    /** The lines read by one poll; {@code restarted} when the file shrank and was read again from its start. */
    public record Chunk(boolean restarted, List<JsonNode> events) {

        public boolean isEmpty() {
            return events.isEmpty();
        }
    }

    private static final int BUFFER = 64 * 1024;

    private final Path file;
    private long offset;
    private byte[] partial = new byte[0];

    public SessionLog(Path file) {
        this.file = file;
    }

    public Path file() {
        return file;
    }

    /** Bytes read so far (complete lines and the kept partial line). */
    public long offset() {
        return offset;
    }

    /** The complete lines appended since the last poll. A missing file gives an empty chunk. */
    public Chunk poll() {
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            boolean restarted = offset > 0;
            offset = 0;
            partial = new byte[0];
            return new Chunk(restarted, List.of());
        }
        boolean restarted = false;
        if (size < offset) {
            offset = 0;
            partial = new byte[0];
            restarted = true;
        }
        if (size == offset) {
            return new Chunk(restarted, List.of());
        }
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.writeBytes(partial);
        try (SeekableByteChannel ch = Files.newByteChannel(file, StandardOpenOption.READ)) {
            ch.position(offset);
            ByteBuffer bb = ByteBuffer.allocate(BUFFER);
            int n;
            while ((n = ch.read(bb)) > 0) {
                buf.write(bb.array(), 0, n);
                offset += n;
                bb.clear();
            }
        } catch (IOException e) {
            // keep what was read; the next poll goes on from there
        }
        byte[] bytes = buf.toByteArray();
        int lastNewline = lastIndexOf(bytes, (byte) '\n');
        if (lastNewline < 0) {
            partial = bytes;
            return new Chunk(restarted, List.of());
        }
        int rest = bytes.length - lastNewline - 1;
        partial = new byte[rest];
        System.arraycopy(bytes, lastNewline + 1, partial, 0, rest);
        return new Chunk(restarted, parseLines(bytes, lastNewline + 1));
    }

    /**
     * Polls, hands each chunk (empty ones too) to {@code sink}, and sleeps {@code intervalMillis} between polls, until
     * the sink returns false.
     *
     * @throws InterruptedException when the sleeper is interrupted (the usual way to stop following)
     */
    public void follow(Sleeper sleeper, long intervalMillis, Predicate<Chunk> sink) throws InterruptedException {
        while (sink.test(poll())) {
            sleeper.sleep(intervalMillis);
        }
    }

    /** Every JSON object line of a file; a last line without its newline counts when it parses. */
    public static List<JsonNode> readAll(Path file) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            return List.of();
        }
        return parseLines(bytes, bytes.length);
    }

    private static List<JsonNode> parseLines(byte[] bytes, int end) {
        List<JsonNode> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= end; i++) {
            if (i == end || bytes[i] == '\n') {
                if (i > start) {
                    JsonNode n = ActivityFiles.parseLine(new String(bytes, start, i - start, StandardCharsets.UTF_8));
                    if (n != null) {
                        out.add(n);
                    }
                }
                start = i + 1;
            }
        }
        return out;
    }

    private static int lastIndexOf(byte[] bytes, byte b) {
        for (int i = bytes.length - 1; i >= 0; i--) {
            if (bytes[i] == b) {
                return i;
            }
        }
        return -1;
    }
}
