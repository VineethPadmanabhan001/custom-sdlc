package aisdlc.evals.sdk;

import aisdlc.copilot.PermissionAsk;
import aisdlc.core.AisdlcException;
import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The CLI eval's {@code --allow-tool} list, read as the SDK route's permission rules (slice 1c, 12.1, O-82). The patterns are
 * the CLI's own, so one list drives both routes:
 *
 * <ul>
 *   <li>{@code shell}: every command. {@code shell(aisdlc:*)}: a command that starts with these words
 *       ({@code aisdlc questions add ...}). {@code shell(git status)}: exactly this command, whitespace folded.</li>
 *   <li>{@code write}: every file write (the CLI cannot scope it; the guards still protect paths before the list is asked).</li>
 *   <li>{@code read}: every file read. Without it, a read is allowed only inside the workspace (and the folders
 *       {@code --add-dir} gave), which the CLI allows by default.</li>
 *   <li>{@code url(<host>)}: a request to this host; {@code url}: any address.</li>
 *   <li>{@code <server>} or {@code <server>(<tool>)}: an MCP tool of the server.</li>
 * </ul>
 *
 * <p>A shell command made of several commands ({@code a; b}, {@code a && b}, pipes) is allowed only when <b>every</b> part
 * is. A command with a substitution ({@code $(...)}, a backtick), a redirection, a group or script block
 * ({@code ( ) { } @(}) outside single quotes, an expansion or backtick inside double quotes, or a typographic quote is refused. Anything
 * no pattern allows is refused, as {@code -p} refuses it. Nothing here approves for the session: each request is asked again.
 */
public final class AllowList {

    /** The CLI eval's default list (1b A-22 for the build eval adds read-only git; the grill eval needs only these). */
    public static final List<String> DEFAULT = List.of("shell(aisdlc:*)", "write");

    /** The rule that lets a read inside the workspace through, without a pattern. */
    public static final String READ_INSIDE = "read inside the workspace (the CLI's default)";

    /**
     * One decision.
     *
     * @param allowed whether the request is approved (once)
     * @param rule    the pattern that allowed it, or {@link #READ_INSIDE}; null when refused
     * @param reason  why it was refused; null when allowed
     */
    public record Decision(boolean allowed, String rule, String reason) {

        static Decision allow(String rule) {
            return new Decision(true, rule, null);
        }

        static Decision refuse(String reason) {
            return new Decision(false, null, reason);
        }
    }

    private enum Kind { SHELL_ALL, SHELL_EXACT, SHELL_PREFIX, WRITE, READ, URL, MCP }

    private record Rule(String text, Kind kind, List<String> words, String name) {
    }

    private static final Pattern PATTERN = Pattern.compile("^([A-Za-z][A-Za-z0-9_.-]*)(?:\\((.*)\\))?$");
    private static final boolean WINDOWS = File.separatorChar == '\\';

    private final List<Rule> rules;

    private AllowList(List<Rule> rules) {
        this.rules = List.copyOf(rules);
    }

    /**
     * Parses the patterns.
     *
     * @throws AisdlcException (usage) for a pattern this list does not understand: a typo must not silently allow less
     *                         or more than the CLI would
     */
    public static AllowList parse(List<String> patterns) {
        List<Rule> out = new ArrayList<>();
        for (String raw : patterns == null ? List.<String>of() : patterns) {
            String p = raw == null ? "" : raw.strip();
            Matcher m = PATTERN.matcher(p);
            if (!m.matches()) {
                throw AisdlcException.usage("not an --allow pattern: '" + p + "'. Use shell, shell(<words>:*), shell(<command>),"
                        + " write, read, url(<host>) or <mcp server>(<tool>).");
            }
            String name = m.group(1);
            String arg = m.group(2) == null ? null : m.group(2).strip();
            switch (name.toLowerCase(Locale.ROOT)) {
                case "shell" -> {
                    if (arg == null) {
                        out.add(new Rule(p, Kind.SHELL_ALL, List.of(), null));
                    } else {
                        boolean prefix = arg.endsWith(":*");
                        List<String> w = words(prefix ? arg.substring(0, arg.length() - 2) : arg);
                        if (w.isEmpty()) {
                            throw AisdlcException.usage("not an --allow pattern: '" + p + "' names no command");
                        }
                        w = new ArrayList<>(w);
                        w.set(0, program(w.get(0)));
                        out.add(new Rule(p, prefix ? Kind.SHELL_PREFIX : Kind.SHELL_EXACT, w, null));
                    }
                }
                case "write" -> {
                    requireNoArgument(p, arg);
                    out.add(new Rule(p, Kind.WRITE, List.of(), null));
                }
                case "read" -> {
                    requireNoArgument(p, arg);
                    out.add(new Rule(p, Kind.READ, List.of(), null));
                }
                case "url" -> out.add(new Rule(p, Kind.URL, List.of(), arg == null || arg.isEmpty() ? null
                        : arg.toLowerCase(Locale.ROOT)));
                default -> out.add(new Rule(p, Kind.MCP, List.of(name), arg == null || arg.isEmpty() ? null : arg));
            }
        }
        return new AllowList(out);
    }

    private static void requireNoArgument(String pattern, String arg) {
        if (arg != null) {
            throw AisdlcException.usage("not an --allow pattern: '" + pattern + "'. The CLI cannot scope it; use the bare word.");
        }
    }

    /** The patterns as given, in order. */
    public List<String> patterns() {
        return rules.stream().map(Rule::text).toList();
    }

    /**
     * Decides one request.
     *
     * @param ask       the request
     * @param workspace the eval workspace; reads inside it need no pattern
     * @param readRoots more folders whose files a read may open without a pattern ({@code --add-dir}: the plugin folder)
     */
    public Decision decide(PermissionAsk ask, Path workspace, List<Path> readRoots) {
        Objects.requireNonNull(ask, "ask");
        String kind = ask.kind() == null ? "" : ask.kind().strip().toLowerCase(Locale.ROOT);
        return switch (kind) {
            case "shell" -> shell(ask.command());
            case "write" -> any(Kind.WRITE, "no pattern allows writes (add 'write')");
            case "read" -> read(ask.path(), workspace, readRoots);
            case "url" -> url(ask.url());
            case "mcp" -> mcp(ask.toolName());
            default -> Decision.refuse("no pattern allows a '" + (kind.isEmpty() ? "?" : kind) + "' request");
        };
    }

    private Decision any(Kind kind, String refusal) {
        for (Rule r : rules) {
            if (r.kind() == kind) {
                return Decision.allow(r.text());
            }
        }
        return Decision.refuse(refusal);
    }

    // ---- shell ----

    private Decision shell(String command) {
        if (command == null || command.isBlank()) {
            return Decision.refuse("the request holds no command text, so no pattern can allow it");
        }
        List<String> parts = split(command);
        if (parts == null) {
            return Decision.refuse("the command uses a substitution or a redirection that the allow list cannot judge (or a bracket, a brace, a backtick,"
                    + " an expansion in double quotes or a typographic quote)");
        }
        if (parts.isEmpty()) {
            return Decision.refuse("the request holds no command text, so no pattern can allow it");
        }
        String last = null;
        for (String part : parts) {
            String rule = ruleFor(part);
            if (rule == null) {
                return Decision.refuse("no pattern allows the command '" + shorten(part) + "'");
            }
            last = last == null ? rule : last.equals(rule) ? last : last + " + " + rule;
        }
        return Decision.allow(last);
    }

    private String ruleFor(String part) {
        List<String> words = words(part);
        if (words.isEmpty()) {
            return null;
        }
        words = new ArrayList<>(words);
        words.set(0, program(words.get(0)));
        for (Rule r : rules) {
            switch (r.kind()) {
                case SHELL_ALL -> {
                    return r.text();
                }
                case SHELL_EXACT -> {
                    if (r.words().equals(words)) {
                        return r.text();
                    }
                }
                case SHELL_PREFIX -> {
                    if (startsWith(words, r.words())) {
                        return r.text();
                    }
                }
                default -> {
                }
            }
        }
        return null;
    }

    private static boolean startsWith(List<String> words, List<String> prefix) {
        if (prefix.size() > words.size()) {
            return false;
        }
        for (int i = 0; i < prefix.size(); i++) {
            if (!prefix.get(i).equals(words.get(i))) {
                return false;
            }
        }
        return true;
    }

    /** {@code aisdlc.cmd}, {@code Aisdlc.exe} and {@code aisdlc} are the same program. */
    private static String program(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        for (String ext : new String[] {".cmd", ".bat", ".exe", ".ps1"}) {
            if (w.endsWith(ext)) {
                return w.substring(0, w.length() - ext.length());
            }
        }
        return word;
    }

    /**
     * The commands of a command line, split at {@code ; & | } and line ends outside quotes; null when the line holds anything
     * the list cannot judge (M5), so it approves what the CLI's list approves and no more:
     * outside quotes (and inside double quotes where noted) a substitution ({@code $(}), a backtick, a redirection, a bracket
     * or brace ({@code ( ) { }}, which covers {@code @(}, {@code @{} and script blocks); inside double quotes a backtick
     * (the shell's escape, which hides a quote) and a {@code $} that starts an expansion ({@code $name}, {@code ${...}},
     * {@code $(...)}); anywhere, a typographic quote, which PowerShell reads as a quote and other shells do not. Single quotes
     * are literal and hold anything else.
     */
    static List<String> split(String command) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (typographicQuote(c)) {
                return null;
            }
            if (quote == '\'') {
                if (c == '\'') {
                    quote = 0;
                }
                cur.append(c);
                continue;
            }
            if (quote == '"') {
                if (c == '"') {
                    quote = 0;
                } else if (c == '`') {
                    return null;
                } else if (c == '$' && i + 1 < command.length()) {
                    char next = command.charAt(i + 1);
                    if (!Character.isWhitespace(next) && next != '"') {
                        return null;
                    }
                }
                cur.append(c);
                continue;
            }
            switch (c) {
                case '\'', '"' -> {
                    quote = c;
                    cur.append(c);
                }
                case '`', '(', ')', '{', '}', '>', '<' -> {
                    return null;
                }
                case '$' -> {
                    if (i + 1 < command.length() && command.charAt(i + 1) == '(') {
                        return null;
                    }
                    cur.append(c);
                }
                case ';', '&', '|', '\n', '\r' -> {
                    flush(cur, out);
                }
                default -> cur.append(c);
            }
        }
        flush(cur, out);
        return out;
    }

    /** The curly quotes PowerShell treats as quotes: U+2018 to U+201F. */
    private static boolean typographicQuote(char c) {
        return c >= '\u2018' && c <= '\u201F';
    }

    private static void flush(StringBuilder cur, List<String> out) {
        String s = cur.toString().strip();
        if (!s.isEmpty()) {
            out.add(s);
        }
        cur.setLength(0);
    }

    /** Words split at whitespace, quotes kept with their word; whitespace folded. */
    private static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                cur.append(c);
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
                cur.append(c);
            } else if (Character.isWhitespace(c)) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    // ---- read, url, mcp ----

    private Decision read(String path, Path workspace, List<Path> readRoots) {
        for (Rule r : rules) {
            if (r.kind() == Kind.READ) {
                return Decision.allow(r.text());
            }
        }
        if (path == null || path.isBlank()) {
            return Decision.refuse("the read request names no file, so it cannot be shown to be inside the workspace");
        }
        Path p;
        try {
            p = workspace.resolve(path.strip()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return Decision.refuse("the read request names a path that is not valid: " + shorten(path));
        }
        if (inside(workspace, p)) {
            return Decision.allow(READ_INSIDE);
        }
        for (Path root : readRoots == null ? List.<Path>of() : readRoots) {
            if (inside(root, p)) {
                return Decision.allow(READ_INSIDE);
            }
        }
        return Decision.refuse("the file is outside the workspace and the folders given with --add-dir: " + shorten(path));
    }

    /** True when {@code file} is {@code root} or lies under it (compared without case on Windows). */
    static boolean inside(Path root, Path file) {
        String r = key(root.toAbsolutePath().normalize());
        String f = key(file.toAbsolutePath().normalize());
        return f.equals(r) || f.startsWith(r.endsWith(File.separator) ? r : r + File.separator);
    }

    private static String key(Path p) {
        String s = p.toString();
        return WINDOWS ? s.toLowerCase(Locale.ROOT) : s;
    }

    private Decision url(String url) {
        String host = host(url);
        for (Rule r : rules) {
            if (r.kind() == Kind.URL && (r.name() == null || r.name().equals(host))) {
                return Decision.allow(r.text());
            }
        }
        return Decision.refuse("no pattern allows web requests" + (host == null ? "" : " to " + host));
    }

    private static String host(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String u = url.strip();
        int scheme = u.indexOf("://");
        if (scheme >= 0) {
            u = u.substring(scheme + 3);
        }
        int end = u.length();
        for (int i = 0; i < u.length(); i++) {
            char c = u.charAt(i);
            if (c == '/' || c == ':' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        return u.substring(0, end).toLowerCase(Locale.ROOT);
    }

    private Decision mcp(String tool) {
        if (tool != null) {
            for (Rule r : rules) {
                if (r.kind() != Kind.MCP) {
                    continue;
                }
                String server = r.words().get(0);
                boolean serverMatches = tool.equals(server) || tool.startsWith(server + "-") || tool.startsWith(server + "_")
                        || tool.startsWith(server + ".") || tool.startsWith(server + "/");
                if (serverMatches && (r.name() == null || tool.endsWith(r.name()))) {
                    return Decision.allow(r.text());
                }
            }
        }
        return Decision.refuse("no pattern allows the MCP tool " + (tool == null ? "(unnamed)" : tool));
    }

    private static String shorten(String s) {
        String t = s.replaceAll("\\s+", " ").strip();
        return t.length() <= 160 ? t : t.substring(0, 157) + "...";
    }
}
