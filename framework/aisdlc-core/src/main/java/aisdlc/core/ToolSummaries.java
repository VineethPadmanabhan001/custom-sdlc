package aisdlc.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One short line that says what a tool call does (D-060), used by {@code aisdlc watch} and by the guard's hook feed,
 * so both show the same text. The rules:
 *
 * <ul>
 *   <li>File tools ({@code create}, {@code edit}, {@code view} and similar): the path, relative to the session's
 *       folder when inside it.</li>
 *   <li>Shells ({@code powershell}, {@code bash} and similar): the {@code description} when present, else the command.</li>
 *   <li>{@code grep} and {@code glob}: the pattern, and the path when given.</li>
 *   <li>{@code task}: {@code <agent_type>: <description>}. {@code skill}: its name.</li>
 *   <li>Other tools: the first short text argument.</li>
 * </ul>
 *
 * <p>Long arguments ({@code file_text}, {@code new_str}, {@code old_str}, {@code content}, {@code prompt} and the
 * like) never appear. Whitespace is folded to single spaces, and every summary is cut at {@link #MAX} characters.
 */
public final class ToolSummaries {

    /** The longest summary, in characters. */
    public static final int MAX = 120;

    /** A text argument longer than this is not "short" and is never shown by the generic rule. */
    private static final int SHORT = 200;

    /** Arguments that hold file contents or long text: never shown. */
    private static final Set<String> NEVER = Set.of("file_text", "new_str", "old_str", "content", "contents",
            "prompt", "text", "body", "input", "patch", "diff", "data", "message", "new_string", "old_string",
            "new_content", "old_content", "code", "script", "instructions", "query_text", "edits");

    private static final Set<String> SHELLS = Set.of("powershell", "pwsh", "bash", "sh", "zsh", "shell", "cmd",
            "terminal", "run_in_terminal", "run_command", "execute_command");

    private static final Set<String> SEARCHES = Set.of("grep", "glob", "rg", "ripgrep", "search", "find",
            "file_search", "grep_search");

    private static final String[] PATH_KEYS = {"path", "file_path", "filePath", "file", "filename", "target_file",
        "notebook_path", "filepath"};
    private static final String[] AGENT_TYPE_KEYS = {"agent_type", "agentType", "subagent_type", "agent", "name"};
    private static final String[] DESCRIPTION_KEYS = {"description", "title"};
    private static final String[] SKILL_KEYS = {"skill", "name", "skill_name", "skillName"};
    private static final String[] COMMAND_KEYS = {"command", "cmd", "commandLine", "command_line"};
    private static final Pattern PATCH_FILE = Pattern.compile("(?m)^\\*\\*\\* (?:Add|Update|Delete) File:\\s*(.+?)\\s*$");

    private ToolSummaries() {
    }

    /**
     * The summary of one call.
     *
     * @param tool the tool's name
     * @param args the arguments object (null, a non-object, or a JSON string holding an object are all accepted)
     * @param cwd  the session's working folder, for relative paths; may be null or empty
     * @return the summary, at most {@link #MAX} characters; empty when there is nothing short to show
     */
    public static String summarize(String tool, JsonNode args, String cwd) {
        String name = tool == null ? "" : tool.trim();
        String key = name.toLowerCase(Locale.ROOT);
        JsonNode a = objectOf(args);
        String s;
        if (a == null) {
            s = args != null && args.isTextual() && SHELLS.contains(key) ? args.asText() : "";
        } else if (SHELLS.contains(key)) {
            s = firstNonBlank(text(a, "description"), text(a, COMMAND_KEYS));
        } else if (SEARCHES.contains(key)) {
            s = search(a, cwd);
        } else if (key.equals("task") || key.endsWith("_task") || key.equals("agent")) {
            s = task(a);
        } else if (key.equals("skill")) {
            s = text(a, SKILL_KEYS);
        } else {
            String path = text(a, PATH_KEYS);
            if (!path.isEmpty()) {
                s = relative(path, cwd);
            } else if (key.contains("patch")) {
                s = patchFiles(a, cwd);
            } else {
                s = firstShortText(a);
            }
        }
        return cut(fold(s), MAX);
    }

    // ---- the rules ----

    private static String search(JsonNode a, String cwd) {
        String pattern = text(a, "pattern", "query", "regex");
        String path = text(a, PATH_KEYS);
        if (path.isEmpty()) {
            path = text(a, "directory", "dir");
        }
        String glob = text(a, "glob", "include");
        StringBuilder b = new StringBuilder(pattern);
        if (!path.isEmpty()) {
            b.append(b.length() > 0 ? " in " : "").append(relative(path, cwd));
        }
        if (!glob.isEmpty() && !glob.equals(pattern)) {
            b.append(" (").append(glob).append(')');
        }
        return b.toString();
    }

    private static String task(JsonNode a) {
        String type = text(a, AGENT_TYPE_KEYS);
        String description = text(a, DESCRIPTION_KEYS);
        if (type.isEmpty()) {
            return description;
        }
        return description.isEmpty() ? type : type + ": " + description;
    }

    private static String patchFiles(JsonNode a, String cwd) {
        List<String> files = new ArrayList<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = a.fields(); it.hasNext(); ) {
            JsonNode v = it.next().getValue();
            if (v.isTextual()) {
                Matcher m = PATCH_FILE.matcher(v.asText());
                while (m.find()) {
                    String f = relative(m.group(1), cwd);
                    if (!files.contains(f)) {
                        files.add(f);
                    }
                }
            }
        }
        return String.join(", ", files);
    }

    private static String firstShortText(JsonNode a) {
        for (Iterator<Map.Entry<String, JsonNode>> it = a.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            if (isNever(e.getKey()) || !e.getValue().isTextual()) {
                continue;
            }
            String v = e.getValue().asText();
            if (!v.isBlank() && v.length() <= SHORT && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) {
                return v;
            }
        }
        return "";
    }

    private static boolean isNever(String key) {
        return NEVER.contains(key) || NEVER.contains(key.toLowerCase(Locale.ROOT));
    }

    // ---- text helpers (public: the watch module uses the same folding and cutting) ----

    /** Every run of whitespace (line breaks included) becomes one space; the ends are trimmed. */
    public static String fold(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    /** At most {@code max} characters; a cut text ends with {@code ...}. */
    public static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        if (s.length() <= max) {
            return s;
        }
        return max <= 3 ? s.substring(0, max) : s.substring(0, max - 3) + "...";
    }

    /** The first line that is not blank, folded and cut at {@code max}. */
    public static String firstLine(String s, int max) {
        if (s == null) {
            return "";
        }
        for (String line : s.split("\\r?\\n|\\r")) {
            if (!line.isBlank()) {
                return cut(fold(line), max);
            }
        }
        return "";
    }

    /**
     * A path relative to {@code cwd} with forward slashes when it lies inside it (case-insensitive on Windows); else
     * the path as given.
     */
    public static String relative(String path, String cwd) {
        if (path == null || path.isBlank() || cwd == null || cwd.isBlank()) {
            return path == null ? "" : path;
        }
        try {
            Path p = Path.of(path);
            if (!p.isAbsolute()) {
                return path;
            }
            String abs = p.normalize().toString();
            String base = Path.of(cwd).toAbsolutePath().normalize().toString();
            String sep = p.getFileSystem().getSeparator();
            String absKey = windows() ? abs.toLowerCase(Locale.ROOT) : abs;
            String baseKey = windows() ? base.toLowerCase(Locale.ROOT) : base;
            if (absKey.equals(baseKey)) {
                return ".";
            }
            String prefix = baseKey.endsWith(sep) ? baseKey : baseKey + sep;
            if (absKey.startsWith(prefix)) {
                return abs.substring(prefix.length()).replace('\\', '/');
            }
            return path;
        } catch (InvalidPathException e) {
            return path;
        }
    }

    /** True on Windows, where paths compare without case. */
    public static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    // ---- JSON helpers ----

    private static JsonNode objectOf(JsonNode args) {
        if (args == null || args.isNull() || args.isMissingNode()) {
            return null;
        }
        if (args.isObject()) {
            return args;
        }
        if (args.isTextual() && args.asText().trim().startsWith("{")) {
            try {
                JsonNode inner = Json.mapper().readTree(args.asText());
                return inner != null && inner.isObject() ? inner : null;
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private static String text(JsonNode o, String... keys) {
        for (String k : keys) {
            JsonNode v = o.get(k);
            if (v != null && v.isTextual() && !v.asText().isBlank()) {
                return v.asText();
            }
            if (v != null && v.isArray() && !v.isEmpty() && k.startsWith("command")) {
                List<String> parts = new ArrayList<>();
                v.forEach(x -> parts.add(x.asText()));
                return String.join(" ", parts);
            }
        }
        return "";
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }
}
