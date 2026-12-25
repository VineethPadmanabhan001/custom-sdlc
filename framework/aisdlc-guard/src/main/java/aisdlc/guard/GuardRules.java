package aisdlc.guard;

import aisdlc.guard.GuardState.AgentStep;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The guard rules (design 4.4, DD-5, DD-15, DD-23), as pure decision logic. {@code guard.ps1} holds the same rules in
 * PowerShell; both must pass {@code guards/test-vectors.json}.
 *
 * <p>Order: (1) no guard file: allow. (2) a human-only {@code aisdlc} command: ask, always. (3) no run, or its lease
 * has run out: allow. (4) a run is active: deny what the fixed rules list. Text matching catches mistakes, not a
 * determined agent (DD-15).
 *
 * <p>Slice 1b (section 14 of its spec) adds: the role from {@code agentStep.role} (else the 1a name match), the
 * aisdlc commands per role, the reviewer rules (no edit tool call, no shell write verb), the planner's ban on
 * {@code reviews/}, the locks ({@code locked} minus {@code unlocked}), more jar-owned files, and the human-only
 * {@code state accept-edit}.
 *
 * <p>Slice 1c (O-95) extends the ban on {@code reviews/} to the griller: {@code reviews/clarifications.md} lies inside the
 * feature folder, and only the developer writes review comments.
 *
 * <p>WP41 lets the builder run {@code aisdlc mkdir}: Copilot CLI's {@code create} tool refuses a file whose folder is
 * missing, and a shell {@code mkdir} needs an approval nobody can give in batch mode.
 *
 * <p>Slice 2 (WP48) adds: the jar-owned {@code notes.md} and {@code inputs/} of a feature folder (DD-26, T-6); the
 * read commands every role may run ({@code input list}, {@code note list}, {@code knowledge find|show},
 * {@code deps show|find}); the retro role, which may run {@code retro suggest} and those reads and may edit only its
 * feature's {@code retro-suggestions.json}; and the human-only {@code knowledge waive} and {@code needs done}. The
 * developer's {@code input add|remove|done}, {@code note add|withdraw}, {@code deps map}, {@code knowledge list} and
 * {@code knowledge matches} are no agent's, so they are refused while an agent step is open.
 *
 * <p>Two decisions beyond the written rules, both fail-safe: an unreadable guard file counts as a run in progress, and
 * the restriction on {@code aisdlc} commands applies only while an agent step is open (the main session must be able
 * to run {@code questions answer} and {@code step} between agent steps).
 *
 * <p>Review fixes: an {@code aisdlc} call counts wherever it stands in a segment (A1), and every segment is judged as
 * a shell command too. For the {@code powershell} tool the command is cut only outside quoted text (A16), and quoted
 * text with a space in it is prose, not commands. Where the quoting is not plain, or a segment runs a string as code,
 * the command is cut at every separator as before.
 */
public final class GuardRules {

    private static final String ABANDON = " If this run is stuck, the developer can end it with `aisdlc step --abandon`.";

    private static final Set<String> EDIT_TOOLS = Set.of("edit", "create", "write", "str_replace", "str_replace_editor",
            "str_replace_based_edit_tool", "apply_patch", "multi_edit", "multiedit", "write_file", "edit_file",
            "insert", "create_file", "replace", "patch");

    private static final Set<String> NETWORK_WORDS = Set.of("invoke-webrequest", "invoke-restmethod", "iwr", "irm",
            "curl", "wget", "start-bitstransfer");
    private static final Set<String> GIT_ALWAYS_DENIED = Set.of("commit", "push", "merge", "rebase", "clean", "fetch",
            "pull", "remote", "clone", "ls-remote");
    /** Git commands that move the branch or its commit: denied during an agent step (A21). */
    private static final Set<String> GIT_STEP_DENIED = Set.of("switch", "reset", "revert", "cherry-pick", "stash");
    private static final Set<String> WRAPPERS = Set.of("call", "cmd", "cmd.exe", "/c", "/k", "powershell",
            "powershell.exe", "pwsh", "pwsh.exe", "-command", "-c", "-noprofile", "-nologo", "-noninteractive", "env",
            "time");

    private static final Pattern FD_REDIRECT = Pattern.compile("[0-9]*>&[0-9]");
    private static final Pattern SEGMENT_SPLIT = Pattern.compile("[;&|\\r\\n]+");
    private static final Pattern TOKEN = Pattern.compile("\"([^\"]*)\"|'([^']*)'|([^\\s\"']+)");
    private static final Pattern TOKEN_NOISE = Pattern.compile("[`(){},]");
    private static final Set<String> COMMAND_FLAGS = Set.of("-command", "-c", "/c", "/k", "iex", "invoke-expression");
    private static final Pattern AISDLC_EXE = Pattern.compile("^aisdlc(-[a-z0-9._-]+)?(\\.(cmd|bat|exe|ps1|jar))?$");
    /** The program's own names: a word with one of them is an aisdlc call wherever it stands (A1). */
    private static final Pattern AISDLC_NAME = Pattern.compile("^aisdlc(\\.(cmd|bat|exe|ps1))?$");
    /** A word that ends in the documents folder {@code docs/aisdlc}: a folder, not the program. */
    private static final Pattern DOCS_FOLDER = Pattern.compile("(^|[/\\s])docs/aisdlc$");
    /** Words that run a string as code. A segment that holds one is cut and read as before, quoted text included. */
    private static final Set<String> CODE_RUNNERS = Set.of("iex", "invoke-expression", "icm", "invoke-command",
            "start-process", "saps", "start", "start-job", "sajb", "add-type", "cmd", "powershell", "pwsh", "bash", "sh",
            "wsl", "-command", "-c", "/c", "/k", "/r", "-encodedcommand", "-scriptblock", "-argumentlist");
    private static final Pattern CODE_RUNNER_TEXT = Pattern.compile("scriptblock|invokescript|invokecommand");
    private static final Pattern WRITE_VERB = Pattern.compile(">|(?<![\\w./\\-])(?:set-content|add-content|out-file"
            + "|new-item|remove-item|copy-item|move-item|rename-item|clear-content|tee-object|tee|sc|ac|ni|ri|cp|mv"
            + "|rm|del|erase|ren|copy|move|mkdir|md|rmdir|rd|touch|cpi|mi|rni|writealltext|writeallbytes"
            + "|appendalltext|appendallbytes)(?![\\w\\-])|\\bsed\\s+-\\S*i");
    private static final Pattern LOCAL_TEXT = Pattern.compile("\\.aisdlc/local");
    private static final Pattern JAR_OWNED_TEXT = Pattern.compile("docs/aisdlc/contract|(?<![\\w\\-])questions\\.(json|md)"
            + "(?![\\w])|(?<![\\w\\-])findings\\.(json|md)(?![\\w])|(?<![\\w\\-])manifest\\.json|settings\\.local\\.json"
            + "|docs/aisdlc/[^/]+/(description\\.md|reports/|reviews/p[0-9]+\\.(json|md)(?![\\w]))"
            // slice 2 (DD-26, T-6): notes.md and the inputs folder right inside a feature folder; the feature's name
            // holds no space or quote, so a path elsewhere in the command does not count
            + "|docs/aisdlc/[^/\\s\"'`;|&<>(){},=]+/(notes\\.md(?![\\w])|inputs(?![\\w.\\-]))");
    /** A redirect to the null device: harmless, so the reviewer's no-write rule lets it pass. */
    private static final Pattern NULL_REDIRECT = Pattern.compile("[0-9]*>>?\\s*(\\$null|/dev/null|nul)(?![\\w./])");
    private static final Set<String> ROLES = Set.of("griller", "planner", "builder", "reviewer", "retro");
    /** The one file a retro step may write, in its feature folder (slice 2, 10.3). */
    private static final String RETRO_SUGGESTIONS = "retro-suggestions.json";
    private static final Pattern WEB_CLIENT_TEXT = Pattern.compile("webclient|httpclient");

    private static final Pattern LOCAL_PATH = Pattern.compile("(^|/)\\.aisdlc/local(/|$)");
    private static final Pattern CONTRACT_PATH = Pattern.compile("(^|/)docs/aisdlc/contract(/|$)");
    private static final Pattern JAR_FILE_PATH = Pattern.compile(
            "(^|/)docs/aisdlc/[^/]+/(questions\\.(json|md)|findings\\.(json|md)|design/manifest\\.json|description\\.md"
                    + "|reviews/p[0-9]+\\.(json|md)|reports/.+|notes\\.md|inputs(/.+)?)$");
    private static final Pattern SETTINGS_PATH = Pattern.compile("(^|/)\\.github/copilot/settings\\.local\\.json$");
    /** The settings that decide how the work is built and judged (A3): no agent step may change them. */
    private static final Pattern BUILD_SETTINGS_PATH = Pattern.compile(
            "^\\.aisdlc/(config\\.yaml$|templates(/|$))|(^|/)\\.mvn(/|$)|(^|/)mvnw(\\.cmd)?$");
    private static final Pattern BUILD_SETTINGS_TEXT = Pattern.compile(
            "(?<![\\w\\-])\\.aisdlc/(config\\.yaml|templates)(?![\\w.\\-])|(?<![\\w.\\-])\\.mvn(?![\\w.\\-])"
                    + "|(?<![\\w.\\-])mvnw(\\.cmd)?(?![\\w.\\-])");
    private static final String BUILD_SETTINGS = "the build settings (.aisdlc/config.yaml, .aisdlc/templates, .mvn, mvnw)";
    /** A feature folder named in a command's text: {@code docs/aisdlc/<name>}. */
    private static final Pattern FEATURE_TEXT = Pattern.compile("docs/aisdlc/([^/\\s\"'`;|&<>(){},=]+)");
    private static final Pattern ROOTED = Pattern.compile("^([a-z]:)?/.*");

    /**
     * One command line for each human-only form {@link #humanOnly} knows (DD-5; 1b section 7), with placeholders in angle
     * brackets. Each is answered {@code ask}, always; the UI runs each through a button ({@code HumanActions}, slice 1c
     * O-87), whose test maps every entry to a method. A new human-only form is added here and in {@link #humanOnly}.
     */
    public static final List<String> HUMAN_ONLY_COMMANDS = List.of(
            "state advance",
            "state advance --override <reason>",
            "state skip <stage> --reason <reason>",
            "state accept-edit <file> --reason <reason>",
            "questions import <file>",
            "mode full",
            "step --abandon",
            "step --abandon --adopt",
            "precheck --force",
            "task done <task> --by-hand",
            "plan revise --reason <reason>",
            "plan revise --split <task> --reason <reason>",
            "pr record <n>",
            "pr merged <n> --outcome <outcome>",
            // slice 2: a waiver of a knowledge rule (DD-28), and a linked feature's need confirmed (DD-30)
            "knowledge waive <id> --reason <reason>",
            "needs done <task>",
            // DD-33: giving up a restack paused at a conflict
            "conflict undo",
            // D-089 (the user, 2026-12-26): a merge is the developer's and the agent's work together, so the developer
            // confirms every restack and sync (both force-push with a lease); and the cleanup deletes files
            "restack",
            "sync",
            "cleanup",
            "cleanup <feature>");

    private GuardRules() {
    }

    /** Decides one tool call. Never throws for odd input. */
    public static GuardDecision decide(HookInput input, RepoContext ctx) {
        GuardState state = ctx.state();
        if (!state.present()) {
            return GuardDecision.allow();
        }
        boolean active = state.runActive(ctx.clock());
        if (!input.parsed()) {
            return active
                    ? deny("the guard could not read this tool call (" + input.parseProblem() + ") and a run is active.")
                    : GuardDecision.allow();
        }
        String tool = input.toolName().toLowerCase(Locale.ROOT);
        String cmd = input.command();
        boolean isEdit = EDIT_TOOLS.contains(tool);
        boolean isShell = !isEdit && !cmd.isBlank();

        List<List<String>> aisdlcCalls = new ArrayList<>();
        List<Segment> generic = new ArrayList<>();
        if (isShell) {
            analyse(tool, cmd, aisdlcCalls, generic);
            for (List<String> args : aisdlcCalls) {
                if (humanOnly(args)) {
                    return GuardDecision.ask("`aisdlc " + String.join(" ", args)
                            + "` is a command only the developer may run. Confirm to run it.");
                }
            }
        }
        if (!active) {
            return GuardDecision.allow();
        }
        if (isWebTool(tool, state)) {
            return deny("web tools are not allowed during an aisdlc run (" + input.toolName() + ").");
        }
        if (isShell) {
            GuardDecision d = shellRules(aisdlcCalls, generic, state.agentStep());
            if (d != null) {
                return d;
            }
        }
        if (isEdit) {
            GuardDecision d = editRules(input, ctx);
            if (d != null) {
                return d;
            }
        }
        return GuardDecision.allow();
    }

    private static GuardDecision deny(String what) {
        return GuardDecision.deny("aisdlc guard: " + what + ABANDON);
    }

    private static boolean isWebTool(String tool, GuardState state) {
        if (tool.isEmpty()) {
            return false;
        }
        List<String> all = new ArrayList<>(GuardState.DEFAULT_WEB_TOOLS);
        all.addAll(state.webTools());
        for (String w : all) {
            String name = w.toLowerCase(Locale.ROOT);
            if (name.endsWith("*") ? tool.startsWith(name.substring(0, name.length() - 1)) : name.equals(tool)) {
                return true;
            }
        }
        return false;
    }

    // ---- shell commands ----

    /**
     * One segment to judge: its words, its code text (quoted prose left out) and its whole text, both in lower case
     * with forward slashes. The paths a write would touch are looked for in the whole text.
     */
    private record Segment(String[] tokens, String code, String flat) {
    }

    /** A segment of a PowerShell command cut outside quoted text; {@code full} and {@code code} as in {@link #scan}. */
    record Piece(String raw, String full, String code) {
    }

    /**
     * Splits a command into segments; fills the aisdlc calls (argument lists, A1: wherever the program stands) and the
     * segments, every one of which is judged as a shell command too.
     */
    private static void analyse(String tool, String cmd, List<List<String>> aisdlcCalls, List<Segment> segments) {
        String cleaned = FD_REDIRECT.matcher(cmd).replaceAll(" ");
        List<Piece> pieces = tool.equals("powershell") ? scan(cleaned) : null;
        if (pieces == null) {
            pieces = List.of(new Piece(cleaned, null, null));
        }
        for (Piece p : pieces) {
            if (p.full() != null && !runsCode(p.code())) {
                addSegment(p.full(), p.code(), aisdlcCalls, segments);
                continue;
            }
            for (String seg : SEGMENT_SPLIT.split(p.raw())) {
                addSegment(seg, seg, aisdlcCalls, segments);
            }
        }
    }

    private static void addSegment(String full, String code, List<List<String>> aisdlcCalls, List<Segment> segments) {
        if (full.isBlank()) {
            return;
        }
        String[] tokens = tokens(full);
        aisdlcCalls.addAll(callsIn(tokens));
        segments.add(new Segment(tokens, code.toLowerCase(Locale.ROOT).replace('\\', '/'),
                full.toLowerCase(Locale.ROOT).replace('\\', '/')));
    }

    /**
     * Cuts a PowerShell command at {@code ; & |} and line breaks outside quoted text (A16). Each segment keeps its text
     * ({@code raw}); in {@code full} each quoted text is one double-quoted word without inner quotes; in {@code code}
     * a quoted text with a space in it is prose and left out, while a one-word quoted text stays (it may name a program,
     * a verb or a type), without any {@code >}. A backtick inside double quotes escapes the next character, as do
     * {@code ""} and {@code ''}. Returns null when the quoting is not plain: a backtick or {@code #} outside quotes, a
     * here-string, {@code $(} inside double quotes (code that runs), an unclosed quote, or a character outside ASCII
     * (typographic quotes close strings too). The caller then cuts at every separator, as before.
     */
    static List<Piece> scan(String text) {
        List<Piece> out = new ArrayList<>();
        StringBuilder raw = new StringBuilder();
        StringBuilder full = new StringBuilder();
        StringBuilder code = new StringBuilder();
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (c > 126) {
                return null;
            }
            if (c == '\'' || c == '"') {
                StringBuilder content = new StringBuilder();
                int j = i + 1;
                boolean closed = false;
                while (j < n) {
                    char d = text.charAt(j);
                    if (d > 126) {
                        return null;
                    }
                    if (c == '"' && d == '`') {
                        if (j + 1 >= n) {
                            return null;
                        }
                        content.append(text.charAt(j + 1));
                        j += 2;
                        continue;
                    }
                    if (c == '"' && d == '$' && j + 1 < n && text.charAt(j + 1) == '(') {
                        return null;
                    }
                    if (d == c) {
                        if (j + 1 < n && text.charAt(j + 1) == c) {
                            content.append(c);
                            j += 2;
                            continue;
                        }
                        closed = true;
                        break;
                    }
                    content.append(d);
                    j++;
                }
                if (!closed) {
                    return null;
                }
                raw.append(text, i, j + 1);
                String words = content.toString().replace("\"", "").replace("'", "");
                full.append('"').append(words).append('"');
                code.append('"').append(words.strip().matches("(?s).*\\s.*") ? "" : words.replace('>', ' ')).append('"');
                i = j + 1;
                continue;
            }
            if (c == '`' || c == '#' || (c == '@' && i + 1 < n && (text.charAt(i + 1) == '"' || text.charAt(i + 1) == '\''))) {
                return null;
            }
            if (c == ';' || c == '&' || c == '|' || c == '\r' || c == '\n') {
                out.add(new Piece(raw.toString(), full.toString(), code.toString()));
                raw.setLength(0);
                full.setLength(0);
                code.setLength(0);
                i++;
                continue;
            }
            raw.append(c);
            full.append(c);
            code.append(c);
            i++;
        }
        out.add(new Piece(raw.toString(), full.toString(), code.toString()));
        return out;
    }

    /** Whether a segment's code runs a string as code ({@code iex}, {@code -Command}, {@code cmd /c}, a script block). */
    private static boolean runsCode(String code) {
        if (CODE_RUNNER_TEXT.matcher(code.toLowerCase(Locale.ROOT)).find()) {
            return true;
        }
        for (String t : tokens(code)) {
            String b = baseName(t);
            if (b.endsWith(".exe")) {
                b = b.substring(0, b.length() - 4);
            }
            if (CODE_RUNNERS.contains(t.toLowerCase(Locale.ROOT)) || CODE_RUNNERS.contains(b)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Words of a segment. A quoted string is one word (quotes removed); other words are split further at the
     * characters in TOKEN_NOISE. The word after {@code -Command}, {@code -c}, {@code /c}, {@code /k} or
     * {@code Invoke-Expression} that holds spaces is split into words too, so that
     * {@code powershell -Command "aisdlc state advance"} is seen; so is a double-quoted string that holds {@code $(}
     * (code that PowerShell runs).
     */
    private static String[] tokens(String seg) {
        return tokens(seg, 0).toArray(new String[0]);
    }

    private static List<String> tokens(String seg, int depth) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher m = TOKEN.matcher(seg);
        while (m.find()) {
            String quoted = m.group(1) != null ? m.group(1) : m.group(2);
            if (quoted != null) {
                if (m.group(1) != null && quoted.contains("$(") && depth < 3) {
                    out.addAll(tokens(quoted, depth + 1));
                } else if (!quoted.isBlank()) {
                    out.add(quoted.trim());
                }
            } else {
                for (String w : TOKEN_NOISE.matcher(m.group(3)).replaceAll(" ").trim().split("\\s+")) {
                    if (!w.isEmpty()) {
                        out.add(w);
                    }
                }
            }
        }
        if (depth < 3) {
            List<String> expanded = new ArrayList<>();
            for (int i = 0; i < out.size(); i++) {
                String t = out.get(i);
                if (i > 0 && COMMAND_FLAGS.contains(out.get(i - 1).toLowerCase(Locale.ROOT)) && t.matches(".*\\s.*")) {
                    expanded.addAll(tokens(t, depth + 1));
                } else {
                    expanded.add(t);
                }
            }
            return expanded;
        }
        return out;
    }

    static String baseName(String token) {
        int i = Math.max(token.lastIndexOf('/'), token.lastIndexOf('\\'));
        return (i >= 0 ? token.substring(i + 1) : token).toLowerCase(Locale.ROOT);
    }

    /** The arguments of the first aisdlc call in this segment (lower case, global options dropped), or null. */
    static List<String> aisdlcArgs(String[] tokens) {
        List<List<String>> calls = callsIn(tokens);
        return calls.isEmpty() ? null : calls.get(0);
    }

    /**
     * Every aisdlc call in a segment's words (A1), each as the arguments after the program name. A word names the
     * program wherever it stands when its base name is {@code aisdlc}, {@code aisdlc.cmd}, {@code aisdlc.exe},
     * {@code aisdlc.bat} or {@code aisdlc.ps1}, or an {@code aisdlc*.jar} after {@code -jar}. The documents folder
     * {@code docs/aisdlc} is a folder, not the program, unless it stands first. The 1a rule stays for the wider names
     * (such as {@code aisdlc-ui.cmd}): first in the segment, after wrappers only.
     */
    static List<List<String>> callsIn(String[] tokens) {
        List<List<String>> calls = new ArrayList<>();
        for (int i = 0; i < tokens.length; i++) {
            if (namesAisdlc(tokens, i)) {
                calls.add(argsAfter(tokens, i));
            }
        }
        return calls;
    }

    private static boolean namesAisdlc(String[] tokens, int i) {
        String b = baseName(tokens[i]);
        if (i > 0 && tokens[i - 1].equalsIgnoreCase("-jar") && AISDLC_EXE.matcher(b).matches()) {
            return true;
        }
        String t = tokens[i].replace('\\', '/').toLowerCase(Locale.ROOT);
        if (AISDLC_NAME.matcher(b).matches() && !DOCS_FOLDER.matcher(t).find()) {
            return true;
        }
        if (!AISDLC_EXE.matcher(b).matches()) {
            return false;
        }
        for (int j = 0; j < i; j++) {
            if (!WRAPPERS.contains(tokens[j].toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    /** The words after position {@code i}, in lower case, without the leading global options. */
    private static List<String> argsAfter(String[] tokens, int i) {
        List<String> args = new ArrayList<>();
        for (int k = i + 1; k < tokens.length; k++) {
            args.add(tokens[k].toLowerCase(Locale.ROOT));
        }
        while (!args.isEmpty()) {
            String a = args.get(0);
            if (a.equals("--json")) {
                args.remove(0);
            } else if (a.equals("--repo")) {
                args.remove(0);
                if (!args.isEmpty()) {
                    args.remove(0);
                }
            } else if (a.startsWith("--repo=")) {
                args.remove(0);
            } else {
                break;
            }
        }
        return args;
    }

    private static String arg(List<String> a, int i) {
        return i < a.size() ? a.get(i) : "";
    }

    /** The human-only commands of DD-5. */
    static boolean humanOnly(List<String> a) {
        String c0 = arg(a, 0);
        String c1 = arg(a, 1);
        for (String x : a) {
            if (x.equals("--override") || x.startsWith("--override=")) {
                return true;
            }
        }
        return (c0.equals("state") && (c1.equals("advance") || c1.equals("skip") || c1.equals("accept-edit")))
                || (c0.equals("questions") && c1.equals("import"))
                || c0.equals("mode")
                || (c0.equals("step") && a.contains("--abandon"))
                || (c0.equals("precheck") && a.contains("--force"))
                || (c0.equals("task") && c1.equals("done") && a.contains("--by-hand"))
                || (c0.equals("plan") && c1.equals("revise"))
                || (c0.equals("pr") && (c1.equals("record") || c1.equals("merged")))
                || (c0.equals("knowledge") && c1.equals("waive"))
                || (c0.equals("needs") && c1.equals("done"))
                || (c0.equals("conflict") && c1.equals("undo"))
                || c0.equals("restack") || c0.equals("sync")
                || (c0.equals("cleanup") && !a.contains("--dry-run"));
    }

    /** The commands an agent of a 1a step (no role field) may run while its step is open, and the token-gated step. */
    static boolean agentMayRun(List<String> a) {
        String c0 = arg(a, 0);
        String c1 = arg(a, 1);
        return a.isEmpty()
                || c0.equals("-h") || c0.equals("--help") || c0.equals("-v") || c0.equals("--version")
                || (c0.equals("questions") && (c1.equals("add") || c1.equals("set-status")))
                || c0.equals("status")
                || (c0.equals("config") && c1.equals("get"))
                || c0.equals("docs")
                || c0.equals("test")
                || (c0.equals("review") && c1.equals("record"))
                || c0.equals("step");
    }

    /**
     * The commands one role may run while its step is open (section 7 of the 1b spec; slice 2 sections 5.1, 8.2, 9.2
     * and 10.3). {@code step} and help are for all. An empty or unknown role gets the 1a list. The developer's slice 2
     * commands ({@code input add|remove|done}, {@code note add|withdraw}, {@code deps map}, {@code knowledge list},
     * {@code knowledge matches}) are on no list.
     */
    static boolean agentMayRun(String role, List<String> a) {
        String c0 = arg(a, 0);
        String c1 = arg(a, 1);
        boolean questionsAdd = c0.equals("questions") && c1.equals("add");
        boolean status = c0.equals("status");
        boolean configGet = c0.equals("config") && c1.equals("get");
        boolean docs = c0.equals("docs");
        // slice 2: the knowledge base and the dependency map, read only (8.2, 9.2)
        boolean knowledgeRead = c0.equals("knowledge") && (c1.equals("find") || c1.equals("show"));
        boolean depsRead = c0.equals("deps") && (c1.equals("show") || c1.equals("find"));
        // slice 2: the reads of the four 1b roles; the sources and the notes are read only too (5.1)
        boolean reads = knowledgeRead || depsRead || (c0.equals("input") && c1.equals("list"))
                || (c0.equals("note") && c1.equals("list"));
        switch (role) {
            case "griller":
                return a.isEmpty() || isHelpOrStep(c0) || questionsAdd
                        || (c0.equals("questions") && c1.equals("set-status")) || status || configGet || docs || reads;
            case "planner":
                return a.isEmpty() || isHelpOrStep(c0) || questionsAdd || status || configGet || docs
                        || (c0.equals("check") && c1.equals("plan")) || reads;
            case "builder":
                // mkdir (WP41): the file tools do not create folders; the jar checks each folder itself
                // conflict ask (DD-33): the resolver runs with the builder's rules and records its questions so
                return a.isEmpty() || isHelpOrStep(c0) || c0.equals("test") || c0.equals("mkdir") || docs || questionsAdd
                        || (c0.equals("conflict") && c1.equals("ask")) || status || configGet || reads;
            case "reviewer":
                return a.isEmpty() || isHelpOrStep(c0) || c0.equals("test") || docs
                        || (c0.equals("review") && c1.equals("record")) || status || configGet || reads;
            case "retro":
                // slice 2 (10.3): its suggestions, and the knowledge base and the map; not the sources or the notes
                return a.isEmpty() || isHelpOrStep(c0) || (c0.equals("retro") && c1.equals("suggest")) || knowledgeRead
                        || depsRead || docs || status || configGet;
            default:
                return agentMayRun(a);
        }
    }

    private static boolean isHelpOrStep(String c0) {
        return c0.equals("-h") || c0.equals("--help") || c0.equals("-v") || c0.equals("--version") || c0.equals("step");
    }

    /** The slice 2 reads of the four 1b roles, put first in each role's text. */
    private static final String READS_TEXT = "`input list`, `note list`, `knowledge find`, `knowledge show`, `deps show`,"
            + " `deps find`, ";

    private static String mayRunText(String role) {
        switch (role) {
            case "griller":
                return READS_TEXT + "`questions add`, `questions set-status`, `status`, `config get`, `docs` and `step`";
            case "planner":
                return READS_TEXT + "`questions add`, `status`, `config get`, `docs`, `check plan` and `step`";
            case "builder":
                return READS_TEXT + "`test`, `mkdir`, `docs`, `questions add`, `conflict ask`, `status`, `config get` and `step`";
            case "reviewer":
                return READS_TEXT + "`test`, `docs`, `review record`, `status`, `config get` and `step`";
            case "retro":
                return "`retro suggest`, `knowledge find`, `knowledge show`, `deps show`, `deps find`, `docs`, `status`,"
                        + " `config get` and `step`";
            default:
                return "`questions add`, `questions set-status`, `status`, `config get`, `docs`, `test`, `review record`"
                        + " and `step`";
        }
    }

    private static GuardDecision shellRules(List<List<String>> aisdlcCalls, List<Segment> generic, AgentStep step) {
        Role role = roleOf(step);
        if (step != null) {
            String mayRole = role.explicit() ? role.name() : "";
            for (List<String> args : aisdlcCalls) {
                if (!agentMayRun(mayRole, args)) {
                    return deny("`aisdlc " + String.join(" ", args) + "` is not allowed while an agent step is open."
                            + " Agents may run only " + mayRunText(mayRole) + ".");
                }
            }
        }
        for (Segment g : generic) {
            GuardDecision d = genericSegment(g, step, role);
            if (d != null) {
                return d;
            }
        }
        return null;
    }

    private static GuardDecision genericSegment(Segment seg, AgentStep step, Role role) {
        String[] tokens = seg.tokens();
        String code = seg.code();
        String flat = seg.flat();
        for (String t : tokens) {
            for (String part : t.split("=")) {
                String b = baseName(part);
                if (b.endsWith(".exe")) {
                    b = b.substring(0, b.length() - 4);
                }
                if (NETWORK_WORDS.contains(b)) {
                    return deny("network commands are not allowed during an aisdlc run (`" + part
                            + "`), whatever the host.");
                }
            }
        }
        if (WEB_CLIENT_TEXT.matcher(code).find()) {
            return deny("network commands are not allowed during an aisdlc run (a web client), whatever the host.");
        }
        for (int i = 0; i < tokens.length; i++) {
            String b = baseName(tokens[i]);
            if (b.equals("git") || b.equals("git.exe")) {
                GuardDecision d = gitRule(tokens, i + 1, step != null);
                if (d != null) {
                    return d;
                }
            }
        }
        boolean writes = WRITE_VERB.matcher(code).find();
        if (writes && LOCAL_TEXT.matcher(flat).find()) {
            return deny("shell writes to .aisdlc/local are not allowed during an aisdlc run.");
        }
        if (writes && JAR_OWNED_TEXT.matcher(flat).find()) {
            return deny("shell writes to files the aisdlc jar owns are not allowed during an aisdlc run.");
        }
        if (writes && step != null && BUILD_SETTINGS_TEXT.matcher(flat).find()) {
            return deny("shell writes to " + BUILD_SETTINGS + " are not allowed during an agent step.");
        }
        if (writes && step != null) {
            for (String path : lockedNow(step)) {
                if (flat.contains(path)) {
                    return deny("`" + path + "` is locked; shell writes to it are not allowed. Only a run the aisdlc jar"
                            + " opens for a recorded reason may change it.");
                }
            }
        }
        if (writes && step != null) {
            String other = otherFeatureIn(flat, step);
            if (other != null) {
                return deny("shell writes to another feature's documents (docs/aisdlc/" + other + ") are not allowed during"
                        + " an agent step.");
            }
        }
        if (role.explicit() && role.name().equals("reviewer")
                && WRITE_VERB.matcher(NULL_REDIRECT.matcher(code).replaceAll(" ")).find()) {
            return deny("a reviewer step may not write anything; shell commands with a write verb are refused.");
        }
        return null;
    }

    /**
     * The git rules. During an agent step (A21) the branch and its commit stay where the step found them: no
     * {@code switch}, {@code reset}, {@code revert}, {@code cherry-pick} or {@code stash} (but {@code stash list} and
     * {@code stash show}), and {@code checkout} only with {@code --} (restoring files).
     */
    private static GuardDecision gitRule(String[] tokens, int from, boolean agentStep) {
        int j = from;
        while (j < tokens.length) {
            String t = tokens[j];
            if (t.equals("-c") || t.equals("-C")) {
                j += 2;
            } else if (t.startsWith("-")) {
                j += 1;
            } else {
                break;
            }
        }
        if (j >= tokens.length) {
            return null;
        }
        String sub = tokens[j].toLowerCase(Locale.ROOT);
        List<String> rest = new ArrayList<>();
        for (int k = j + 1; k < tokens.length; k++) {
            rest.add(tokens[k].toLowerCase(Locale.ROOT));
        }
        if (GIT_ALWAYS_DENIED.contains(sub)) {
            return deny("`git " + sub + "` is not allowed during an aisdlc run.");
        }
        if (sub.equals("submodule")) {
            String action = "";
            for (String r : rest) {
                if (!r.startsWith("-")) {
                    action = r;
                    break;
                }
            }
            if (!action.isEmpty() && !action.equals("status") && !action.equals("summary")) {
                return deny("`git submodule " + action + "` is not allowed during an aisdlc run: like `git clone`, it can"
                        + " reach a remote.");
            }
        }
        if (sub.equals("reset") && rest.contains("--hard")) {
            return deny("`git reset --hard` is not allowed during an aisdlc run.");
        }
        if (agentStep) {
            boolean stashRead = sub.equals("stash") && !rest.isEmpty()
                    && (rest.get(0).equals("list") || rest.get(0).equals("show"));
            if (GIT_STEP_DENIED.contains(sub) && !stashRead) {
                return deny("`git " + sub + "` is not allowed during an agent step: the branch and its commit stay where"
                        + " the step found them.");
            }
            if (sub.equals("checkout") && !rest.contains("--")) {
                return deny("`git checkout` may only restore files during an agent step (`git checkout -- <file>`); it may"
                        + " not change the branch or the commit.");
            }
        }
        if (sub.equals("checkout") || sub.equals("restore")) {
            boolean force = sub.equals("checkout") && (rest.contains("-f") || rest.contains("--force"));
            boolean wholeTree = false;
            for (String r : rest) {
                if (r.equals(".") || r.equals("./") || r.equals(".\\") || r.equals("*") || r.equals(":/")) {
                    wholeTree = true;
                }
            }
            if (force || wholeTree) {
                return deny("`git " + sub + "` of the whole tree is not allowed during an aisdlc run.");
            }
        }
        return null;
    }

    // ---- edit tools ----

    private static GuardDecision editRules(HookInput input, RepoContext ctx) {
        AgentStep step = ctx.state().agentStep();
        Role r = roleOf(step);
        String role = r.name();
        if (r.explicit() && role.equals("reviewer")) {
            return deny("a reviewer step may not edit anything.");
        }
        List<String> rels = new ArrayList<>();
        for (String p : input.paths()) {
            rels.add(relative(p, input.cwd(), ctx.repoRoot()));
        }
        if (rels.isEmpty()) {
            String flat = input.raw().toLowerCase(Locale.ROOT).replace('\\', '/');
            if (LOCAL_TEXT.matcher(flat).find() || JAR_OWNED_TEXT.matcher(flat).find()) {
                return deny("this edit may touch files the aisdlc jar owns, and the guard cannot tell which file.");
            }
            if (step != null && BUILD_SETTINGS_TEXT.matcher(flat).find()) {
                return deny("this edit may touch " + BUILD_SETTINGS + ", and the guard cannot tell which file.");
            }
            if (!role.isEmpty() && !role.equals("builder")) {
                return deny("the guard cannot tell which file this edit changes, and a " + role + " step is open.");
            }
            return null;
        }
        String folder = featureFolder(step);
        List<String> locked = lockedNow(step);
        for (String rel : rels) {
            if (LOCAL_PATH.matcher(rel).find()) {
                return deny("edits under .aisdlc/local are not allowed during an aisdlc run (" + rel + ").");
            }
            if (CONTRACT_PATH.matcher(rel).find() || JAR_FILE_PATH.matcher(rel).find()) {
                return deny("`" + rel + "` is owned by the aisdlc jar; change it only through aisdlc commands.");
            }
            if (SETTINGS_PATH.matcher(rel).find()) {
                return deny("the repo's local Copilot settings (guards) cannot be edited during an aisdlc run.");
            }
            if (step != null && BUILD_SETTINGS_PATH.matcher(rel).find()) {
                return deny("`" + rel + "` is one of " + BUILD_SETTINGS + "; an agent step may not change it.");
            }
            if (locked.contains(rel)) {
                return deny("`" + rel + "` is locked. Only a run the aisdlc jar opens for a recorded reason may change it;"
                        + " raise a mismatch with `aisdlc questions add` instead.");
            }
            boolean inFeature = rel.startsWith(folder);
            if (role.equals("retro")) {
                // slice 2 (10.3): the retro agent writes its suggestions file and nothing else
                if (!rel.equals(folder + RETRO_SUGGESTIONS)) {
                    return deny("a retro step may edit only its suggestions file `" + folder + RETRO_SUGGESTIONS + "` ("
                            + rel + ").");
                }
            } else if (role.equals("griller") || role.equals("planner")) {
                if (!inFeature) {
                    return deny("a " + role + " step may edit files only inside its feature folder `" + folder + "` (" + rel
                            + ").");
                }
                if (rel.startsWith(folder + "reviews/")) {
                    // the planner since 1b; the griller since 1c (O-95): reviews/clarifications.md is the developer's
                    return deny("a " + role + " step may not edit the review files (" + rel + ").");
                }
            } else if (role.equals("builder") && inFeature) {
                return deny("a builder step may not edit the feature's documents (" + rel + ").");
            } else if (otherFeature(rel, step) != null) {
                return deny((role.isEmpty() ? "an agent" : "a " + role) + " step may not edit another feature's documents ("
                        + rel + ").");
            }
        }
        return null;
    }

    /** The other feature whose folder a repo-relative path lies in, or null (also with no step or no feature). */
    private static String otherFeature(String rel, AgentStep step) {
        String f = step == null || step.feature() == null ? "" : step.feature().toLowerCase(Locale.ROOT);
        if (f.isEmpty() || !rel.startsWith("docs/aisdlc/")) {
            return null;
        }
        String rest = rel.substring("docs/aisdlc/".length());
        int slash = rest.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        String name = rest.substring(0, slash);
        return name.equals(f) || name.equals("contract") ? null : name;
    }

    /** The first other feature folder a command's text names, or null (also with no step or no feature). */
    private static String otherFeatureIn(String flat, AgentStep step) {
        String f = step == null || step.feature() == null ? "" : step.feature().toLowerCase(Locale.ROOT);
        if (f.isEmpty()) {
            return null;
        }
        java.util.regex.Matcher m = FEATURE_TEXT.matcher(flat);
        while (m.find()) {
            String name = m.group(1);
            if (!name.equals(f) && !name.equals("contract")) {
                return name;
            }
        }
        return null;
    }

    /** The role of a step, and whether it came from the engine's {@code role} field (1b) or the agent's name (1a). */
    private record Role(String name, boolean explicit) {
        static final Role NONE = new Role("", false);
    }

    private static Role roleOf(AgentStep step) {
        if (step == null) {
            return Role.NONE;
        }
        String given = step.role() == null ? "" : step.role().trim().toLowerCase(Locale.ROOT);
        if (ROLES.contains(given)) {
            return new Role(given, true);
        }
        if (step.agent() == null) {
            return Role.NONE;
        }
        String a = step.agent().toLowerCase(Locale.ROOT);
        if (a.contains("griller")) {
            return new Role("griller", false);
        }
        if (a.contains("planner")) {
            return new Role("planner", false);
        }
        if (a.contains("builder")) {
            return new Role("builder", false);
        }
        return Role.NONE;
    }

    private static String featureFolder(AgentStep step) {
        String f = step == null || step.feature() == null ? "" : step.feature().toLowerCase(Locale.ROOT);
        return f.isEmpty() ? "docs/aisdlc/" : "docs/aisdlc/" + f + "/";
    }

    /** A feature document named in {@code locked} or {@code unlocked}, as a repo-relative lower-case path. */
    private static String documentPath(String folder, String entry) {
        String e = entry.trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        while (e.startsWith("./")) {
            e = e.substring(2);
        }
        return e.startsWith("docs/aisdlc/") ? e : folder + e;
    }

    /** The documents locked now: {@code locked} without {@code unlocked}, as repo-relative lower-case paths. */
    private static List<String> lockedNow(AgentStep step) {
        List<String> out = new ArrayList<>();
        if (step == null || step.locked().isEmpty()) {
            return out;
        }
        String folder = featureFolder(step);
        List<String> open = new ArrayList<>();
        for (String u : step.unlocked()) {
            open.add(documentPath(folder, u));
        }
        for (String l : step.locked()) {
            String p = documentPath(folder, l);
            if (!open.contains(p) && !out.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }

    // ---- paths ----

    /**
     * A path as a lower-case string with forward slashes, resolved against {@code cwd} (or the repo root) and made
     * relative to the repo root when it lies under it; otherwise it stays absolute.
     */
    static String relative(String path, String cwd, Path repoRoot) {
        String root = resolve(repoRoot.toString(), null);
        String p = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (!ROOTED.matcher(p).matches()) {
            String base = cwd == null || cwd.isBlank() ? root : resolve(cwd, root);
            p = base + "/" + p;
        }
        p = resolve(p, root);
        if (p.equals(root)) {
            return "";
        }
        if (p.startsWith(root + "/")) {
            return p.substring(root.length() + 1);
        }
        return p;
    }

    private static String resolve(String path, String base) {
        String p = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (!ROOTED.matcher(p).matches() && base != null) {
            p = base + "/" + p;
        }
        boolean slash = p.startsWith("/");
        List<String> parts = new ArrayList<>();
        for (String s : p.split("/")) {
            if (s.isEmpty() || s.equals(".")) {
                continue;
            }
            if (s.equals("..")) {
                if (!parts.isEmpty() && !parts.get(parts.size() - 1).endsWith(":")) {
                    parts.remove(parts.size() - 1);
                }
                continue;
            }
            parts.add(s);
        }
        return (slash ? "/" : "") + String.join("/", parts);
    }
}
