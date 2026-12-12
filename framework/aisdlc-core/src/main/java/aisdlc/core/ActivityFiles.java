package aisdlc.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The hook feed of {@code aisdlc watch} (D-060): two JSON-lines files under {@code .aisdlc/local/activity/}, written
 * by the guard's hooks and read by the watch module. This class holds their paths and line shapes, so writer and
 * reader agree.
 *
 * <ul>
 *   <li>{@code agents.jsonl}: {@code {"time","event","sessionId","agent","transcriptPath","stopReason"}}, one line per
 *       {@code subagentStart} or {@code subagentStop} hook call.</li>
 *   <li>{@code tools.jsonl}: {@code {"time","sessionId","tool","summary","decision"}}, one line per {@code preToolUse}
 *       call decided by the java form of the guard.</li>
 * </ul>
 *
 * <p>{@code time} is ISO-8601 UTC. Only summaries go into the feed, never file contents. A file that passes
 * {@link #ROTATE_BYTES} is renamed to {@code <name>.1.jsonl} (replacing the old one) and a new one is started.
 * Writing never throws: a hook must not fail because its log cannot be written.
 */
public final class ActivityFiles {

    public static final String DIR_REL = Paths.LOCAL_REL + "/activity";
    public static final String AGENTS = "agents.jsonl";
    public static final String TOOLS = "tools.jsonl";

    /** A feed file larger than this is rotated before the next line is added. */
    public static final long ROTATE_BYTES = 2L * 1024 * 1024;

    private final Path dir;

    public ActivityFiles(Path repoRoot) {
        this.dir = repoRoot.toAbsolutePath().normalize().resolve(DIR_REL);
    }

    public Path dir() {
        return dir;
    }

    public Path agents() {
        return dir.resolve(AGENTS);
    }

    public Path tools() {
        return dir.resolve(TOOLS);
    }

    /** The rotated copy of a feed file: {@code agents.jsonl} gives {@code agents.1.jsonl}. */
    public static Path rotated(Path file) {
        String name = file.getFileName().toString();
        String base = name.endsWith(".jsonl") ? name.substring(0, name.length() - ".jsonl".length()) : name;
        return file.resolveSibling(base + ".1.jsonl");
    }

    // ---- line shapes ----

    /** A line of {@code agents.jsonl}. {@code event} is {@code subagentStart} or {@code subagentStop}. */
    public static Map<String, Object> agentLine(String time, String event, String sessionId, String agent,
            String transcriptPath, String stopReason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", time);
        m.put("event", event);
        m.put("sessionId", sessionId);
        m.put("agent", agent);
        m.put("transcriptPath", transcriptPath);
        m.put("stopReason", stopReason);
        return m;
    }

    /** A line of {@code tools.jsonl}. {@code decision} is {@code allow}, {@code deny} or {@code ask}. */
    public static Map<String, Object> toolLine(String time, String sessionId, String tool, String summary,
            String decision) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", time);
        m.put("sessionId", sessionId);
        m.put("tool", tool);
        m.put("summary", summary);
        m.put("decision", decision);
        return m;
    }

    // ---- writing ----

    /**
     * Appends one line, rotating the file first when it has passed {@link #ROTATE_BYTES}. Never throws.
     *
     * @return true when the line was written
     */
    public static boolean append(Path file, Map<String, Object> line) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            rotateIfLarge(file);
            byte[] bytes = (Json.compact(line) + "\n").getBytes(StandardCharsets.UTF_8);
            Files.write(file, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static void rotateIfLarge(Path file) {
        try {
            if (Files.isRegularFile(file) && Files.size(file) > ROTATE_BYTES) {
                Files.move(file, rotated(file), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            // another hook may have rotated it a moment ago; the append goes on
        }
    }

    // ---- reading ----

    /**
     * Every JSON object line of a feed file, the rotated copy's lines first. Missing files give nothing; a line that is
     * not a JSON object is skipped.
     */
    public static List<JsonNode> readLines(Path file) {
        List<JsonNode> out = new ArrayList<>();
        readInto(rotated(file), out);
        readInto(file, out);
        return out;
    }

    private static void readInto(Path file, List<JsonNode> out) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        String text;
        try {
            text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return;
        }
        for (String line : text.split("\n")) {
            JsonNode n = parseLine(line);
            if (n != null) {
                out.add(n);
            }
        }
    }

    /** One line as a JSON object, or null when it is blank or not a JSON object. */
    public static JsonNode parseLine(String line) {
        String s = line == null ? "" : line.strip();
        if (s.startsWith("\uFEFF")) {
            s = s.substring(1);
        }
        if (s.isEmpty() || s.charAt(0) != '{') {
            return null;
        }
        try {
            JsonNode n = Json.mapper().readTree(s);
            return n != null && n.isObject() ? n : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
