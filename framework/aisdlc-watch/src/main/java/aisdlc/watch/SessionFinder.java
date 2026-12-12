package aisdlc.watch;

import aisdlc.core.ActivityFiles;
import aisdlc.core.Json;
import aisdlc.core.ToolSummaries;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Finds the Copilot CLI session of a repo (D-060). Read-only. Each session has a folder
 * {@code <copilotHome>/session-state/<id>/} with {@code workspace.yaml} ({@code id:}, {@code cwd:}), {@code events.jsonl},
 * and {@code inuse.<pid>.lock} while a CLI process holds it.
 *
 * <p>Order: {@code --session <id>} names the folder; else the newest line of the hook feed's {@code agents.jsonl} whose
 * {@code transcriptPath} exists, when that session is live; else a scan of the {@code workspace.yaml} files for a
 * {@code cwd} equal to the repo root or inside it, where a live session wins and then the newest {@code events.jsonl}.
 * While scanning, only {@code workspace.yaml} files are read (and folders listed); no {@code events.jsonl} is opened.
 *
 * <p>Live here means an {@code inuse.*.lock} file is in the folder; the caller adds "and no {@code session.shutdown}
 * has been read" (see the {@code skip} argument of {@link #find}).
 */
public final class SessionFinder {

    /** One session folder. {@code modified} is the time of its {@code events.jsonl}. */
    public record Session(String id, Path dir, Path events, String cwd, boolean live, Instant modified) {
    }

    public static final String EVENTS = "events.jsonl";
    public static final String WORKSPACE = "workspace.yaml";
    public static final String ENV_HOME = "COPILOT_HOME";

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    private static final long MAX_WORKSPACE_BYTES = 64 * 1024;

    private final Path copilotHome;
    private final Path repoRoot;
    private final Map<Path, Map<String, String>> workspaceCache = new HashMap<>();

    public SessionFinder(Path copilotHome, Path repoRoot) {
        this.copilotHome = copilotHome.toAbsolutePath().normalize();
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    /**
     * The Copilot folder: {@code --copilot-home}, else config {@code watch.copilotHome}, else the {@code COPILOT_HOME}
     * variable (an assumption, not checked on the CLI), else {@code <user.home>/.copilot}.
     */
    public static Path copilotHome(Path option, String configured, Function<String, String> env) {
        if (option != null) {
            return option.toAbsolutePath().normalize();
        }
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured.trim()).toAbsolutePath().normalize();
        }
        String fromEnv = env == null ? null : env.apply(ENV_HOME);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return Path.of(fromEnv.trim()).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), ".copilot").toAbsolutePath().normalize();
    }

    public Path copilotHome() {
        return copilotHome;
    }

    public Path stateDir() {
        return copilotHome.resolve("session-state");
    }

    /** The named session, when its folder and {@code events.jsonl} exist. The id may not hold a path. */
    public Optional<Session> byId(String id) {
        if (id == null || !SAFE_ID.matcher(id).matches() || id.contains("..")) {
            return Optional.empty();
        }
        Path dir = stateDir().resolve(id);
        if (!Files.isRegularFile(dir.resolve(EVENTS))) {
            return Optional.empty();
        }
        return Optional.of(session(dir));
    }

    /**
     * The repo's session.
     *
     * @param liveOnly only live sessions count
     * @param skip     sessions to pass over (such as one whose {@code session.shutdown} has been read)
     */
    public Optional<Session> find(boolean liveOnly, Predicate<Session> skip) {
        Optional<Session> fromFeed = fromFeed(skip);
        if (fromFeed.isPresent()) {
            return fromFeed;
        }
        return scan().stream()
                .filter(s -> !liveOnly || s.live())
                .filter(s -> !skip.test(s))
                .findFirst();
    }

    /** Every session of the repo, live ones first, then the newest {@code events.jsonl} first. */
    public List<Session> scan() {
        List<Session> found = new ArrayList<>();
        if (!Files.isDirectory(stateDir())) {
            return found;
        }
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(stateDir(), Files::isDirectory)) {
            for (Path dir : dirs) {
                Map<String, String> ws = workspace(dir);
                if (ws.isEmpty() || !inside(ws.get("cwd"), repoRoot) || !Files.isRegularFile(dir.resolve(EVENTS))) {
                    continue;
                }
                found.add(session(dir));
            }
        } catch (IOException | RuntimeException e) {
            // a folder that cannot be listed gives what was found so far
        }
        found.sort(Comparator.comparing((Session s) -> !s.live())
                .thenComparing(Session::modified, Comparator.nullsLast(Comparator.reverseOrder())));
        return found;
    }

    /** The newest {@code agents.jsonl} line whose {@code transcriptPath} exists, when that session is live. */
    private Optional<Session> fromFeed(Predicate<Session> skip) {
        List<JsonNode> lines = ActivityFiles.readLines(new ActivityFiles(repoRoot).agents());
        for (int i = lines.size() - 1; i >= 0; i--) {
            String tp = lines.get(i).path("transcriptPath").asText("");
            if (tp.isBlank()) {
                continue;
            }
            Path events;
            try {
                events = Path.of(tp).toAbsolutePath().normalize();
            } catch (InvalidPathException e) {
                continue;
            }
            if (!events.getFileName().toString().equals(EVENTS) || !Files.isRegularFile(events)) {
                continue;
            }
            Session s = session(events.getParent());
            return s.live() && !skip.test(s) ? Optional.of(s) : Optional.empty();
        }
        return Optional.empty();
    }

    private Session session(Path dir) {
        Map<String, String> ws = workspace(dir);
        String id = ws.getOrDefault("id", "");
        if (id.isBlank()) {
            id = dir.getFileName().toString();
        }
        Path events = dir.resolve(EVENTS);
        Instant modified = null;
        try {
            modified = Files.getLastModifiedTime(events).toInstant();
        } catch (IOException e) {
            // stays null
        }
        return new Session(id, dir, events, ws.get("cwd"), live(dir), modified);
    }

    /** True when an {@code inuse.*.lock} file is in the folder. */
    public static boolean live(Path dir) {
        try (DirectoryStream<Path> locks = Files.newDirectoryStream(dir, "inuse.*.lock")) {
            return locks.iterator().hasNext();
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private Map<String, String> workspace(Path dir) {
        Map<String, String> cached = workspaceCache.get(dir);
        if (cached != null) {
            return cached;
        }
        Map<String, String> ws = readWorkspace(dir.resolve(WORKSPACE));
        if (!ws.isEmpty()) {
            workspaceCache.put(dir, ws);
        }
        return ws;
    }

    /** The scalar {@code key: value} entries of a {@code workspace.yaml}; empty when it is missing or unreadable. */
    static Map<String, String> readWorkspace(Path file) {
        Map<String, String> out = new LinkedHashMap<>();
        String text;
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > MAX_WORKSPACE_BYTES) {
                return out;
            }
            text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return out;
        }
        try {
            JsonNode n = Json.yamlMapper().readTree(text);
            if (n != null && n.isObject()) {
                n.fields().forEachRemaining(e -> {
                    if (e.getValue().isValueNode() && !e.getValue().isNull()) {
                        out.put(e.getKey(), e.getValue().asText());
                    }
                });
                return out;
            }
        } catch (IOException | RuntimeException e) {
            // falls back to reading the lines one by one
        }
        for (String line : text.split("\\r?\\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0 || Character.isWhitespace(line.charAt(0)) || line.startsWith("#")) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                    || value.startsWith("'") && value.endsWith("'"))) {
                value = value.substring(1, value.length() - 1);
            }
            out.putIfAbsent(key, value);
        }
        return out;
    }

    /** True when {@code cwd} is {@code root} or a folder inside it (normalised; case-insensitive on Windows). */
    static boolean inside(String cwd, Path root) {
        if (cwd == null || cwd.isBlank()) {
            return false;
        }
        try {
            String c = Path.of(cwd.trim()).toAbsolutePath().normalize().toString();
            String r = root.toAbsolutePath().normalize().toString();
            if (ToolSummaries.windows()) {
                c = c.toLowerCase(Locale.ROOT);
                r = r.toLowerCase(Locale.ROOT);
            }
            String sep = root.getFileSystem().getSeparator();
            return c.equals(r) || c.startsWith(r.endsWith(sep) ? r : r + sep);
        } catch (InvalidPathException e) {
            return false;
        }
    }
}
