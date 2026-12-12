package aisdlc.watch;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Follows the build that {@code precheck} or {@code test} runs (D-060, spec 9.8): the pointer
 * {@code .aisdlc/local/logs/current.json} names the log file, and the log grows line by line while Maven runs. The
 * lines come out as {@link Item.Kind#BUILD} items of an agent labelled {@code build}.
 *
 * <p>By default only the lines that matter are shown: those with {@code [ERROR]}, {@code Tests run:}, {@code BUILD},
 * and the {@code --- } plugin headers. With {@code verbose}, every line. When a build is first seen, only its last
 * {@code initialLines} shown lines are returned (the {@code --last} of {@code watch}); later polls return every new line.
 * When the pointer disappears the rest of the log is read once more, then the feed waits for the next build.
 *
 * <p>Read-only, like the rest of {@code watch}; the log is opened for reading with the platform's default sharing.
 */
public final class BuildLogFeed {

    private static final int BUFFER = 64 * 1024;
    private static final int MAX_LINE = 400;

    private final Path repoRoot;
    private final Path pointer;
    private final boolean verbose;
    private final int initialLines;
    private final Clock clock;
    private final Agent agent = new Agent("build", "build", null, null);

    private String currentId;
    private String currentKind = "build";
    private String currentFile;
    private Path log;
    private long offset;
    private byte[] partial = new byte[0];
    private boolean fresh;

    public BuildLogFeed(Path repoRoot, boolean verbose, int initialLines, Clock clock) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.pointer = new Paths(this.repoRoot).currentBuild();
        this.verbose = verbose;
        this.initialLines = Math.max(0, initialLines);
        this.clock = clock;
    }

    /** True for the lines shown by default: {@code [ERROR]}, {@code Tests run:}, {@code BUILD} and plugin headers ({@code --- }). */
    public static boolean interesting(String line) {
        return line.contains("[ERROR]") || line.contains("Tests run:") || line.contains("BUILD") || line.contains("--- ");
    }

    /** The items since the last call: a start line when a build is first seen, its lines, and a finish line when its pointer goes. */
    public List<Item> poll() {
        List<Item> out = new ArrayList<>();
        boolean exists = Files.isRegularFile(pointer);
        JsonNode p = exists ? readPointer() : null;
        if (exists && p == null) {
            // the pointer cannot be read right now (being replaced): keep following what is open, change nothing
            if (log != null) {
                readLines(out, false);
            }
            return out;
        }
        String id = p == null ? null : p.path("id").asText(null);
        String file = p == null ? null : p.path("file").asText(null);
        boolean sameBuild = file != null && file.equals(currentFile) && java.util.Objects.equals(id, currentId);
        if (log != null && !sameBuild) {
            // the build ended (or another one replaced it): read what is left, then say so
            readLines(out, false);
            out.add(item(label(currentId, currentKind) + " finished"));
            log = null;
            currentFile = null;
            currentId = null;
        }
        if (p != null && file != null && log == null) {
            Path resolved = repoRoot.resolve(file).normalize();
            if (!resolved.startsWith(repoRoot)) {
                return out; // a pointer outside the repo is not followed
            }
            log = resolved;
            currentFile = file;
            currentId = id;
            currentKind = p.path("kind").asText("build");
            offset = 0;
            partial = new byte[0];
            fresh = true;
            out.add(item(label(id, currentKind) + " started" + (p.hasNonNull("feature") ? " (" + p.get("feature").asText() + ")" : "")));
        }
        if (log != null) {
            readLines(out, true);
        }
        return out;
    }

    /** The last {@code n} shown lines of the build that is running now, without following it (for {@code watch --once}). */
    public List<Item> snapshot(int n) {
        List<Item> all = poll();
        int from = Math.max(0, all.size() - Math.max(0, n));
        return all.subList(from, all.size());
    }

    private static String label(String id, String kind) {
        return (kind == null ? "build" : kind) + (id == null ? "" : " " + id);
    }

    private Item item(String text) {
        return new Item(clock.now(), agent, Item.Kind.BUILD, null, text, null, null, null);
    }

    private JsonNode readPointer() {
        try {
            JsonNode n = Json.readTree(pointer);
            return n.isObject() && n.hasNonNull("file") ? n : null;
        } catch (RuntimeException e) {
            return null; // being rewritten: try again at the next poll
        }
    }

    /** Reads the appended bytes and turns each complete line into an item. */
    private void readLines(List<Item> out, boolean limitFirst) {
        List<String> lines = new ArrayList<>();
        long size;
        try {
            size = Files.size(log);
        } catch (IOException e) {
            return;
        }
        if (size < offset) {
            offset = 0;
            partial = new byte[0];
        }
        if (size > offset) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            buf.writeBytes(partial);
            try (SeekableByteChannel ch = Files.newByteChannel(log, StandardOpenOption.READ)) {
                ch.position(offset);
                ByteBuffer bb = ByteBuffer.allocate(BUFFER);
                int n;
                while ((n = ch.read(bb)) > 0) {
                    buf.write(bb.array(), 0, n);
                    offset += n;
                    bb.clear();
                }
            } catch (IOException e) {
                // keep what was read
            }
            byte[] bytes = buf.toByteArray();
            int last = -1;
            for (int i = bytes.length - 1; i >= 0; i--) {
                if (bytes[i] == '\n') {
                    last = i;
                    break;
                }
            }
            if (last < 0) {
                partial = bytes;
            } else {
                partial = java.util.Arrays.copyOfRange(bytes, last + 1, bytes.length);
                split(new String(bytes, 0, last, StandardCharsets.UTF_8), lines);
            }
        }
        Deque<Item> shown = new ArrayDeque<>();
        for (String line : lines) {
            if (!line.isBlank() && (verbose || interesting(line))) {
                shown.addLast(item(cut(line)));
            }
        }
        boolean limit = limitFirst && fresh;
        fresh = false;
        while (limit && shown.size() > initialLines) {
            shown.removeFirst();
        }
        out.addAll(shown);
    }

    private static void split(String text, List<String> lines) {
        for (String l : text.split("\n", -1)) {
            lines.add(l.endsWith("\r") ? l.substring(0, l.length() - 1) : l);
        }
    }

    private static String cut(String line) {
        String t = line.strip();
        return t.length() > MAX_LINE ? t.substring(0, MAX_LINE) : t;
    }
}
