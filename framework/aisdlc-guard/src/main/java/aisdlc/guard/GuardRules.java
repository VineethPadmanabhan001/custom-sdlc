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
 * <p>Two decisions beyond the written rules, both fail-safe: an unreadable guard file counts as a run in progress, and
 * the restriction on {@code aisdlc} commands applies only while an agent step is open (the main session must be able
 * to run {@code questions answer} and {@code step} between agent steps).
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
    private static final Set<String> WRAPPERS = Set.of("call", "cmd", "cmd.exe", "/c", "/k", "powershell",
            "powershell.exe", "pwsh", "pwsh.exe", "-command", "-c", "-noprofile", "-nologo", "-noninteractive", "env",
            "time");

    private static final Pattern FD_REDIRECT = Pattern.compile("[0-9]*>&[0-9]");
    private static final Pattern SEGMENT_SPLIT = Pattern.compile("[;&|\\r\\n]+");
    private static final Pattern TOKEN = Pattern.compile("\"([^\"]*)\"|'([^']*)'|([^\\s\"']+)");
    private static final Pattern TOKEN_NOISE = Pattern.compile("[`(){},]");
    private static final Set<String> COMMAND_FLAGS = Set.of("-command", "-c", "/c", "/k");
    private static final Pattern AISDLC_EXE = Pattern.compile("^aisdlc(-[a-z0-9._-]+)?(\\.(cmd|bat|exe|ps1|jar))?$");
    private static final Pattern WRITE_VERB = Pattern.compile(">|(?<![\\w./\\-])(?:set-content|add-content|out-file"
            + "|new-item|remove-item|copy-item|move-item|rename-item|clear-content|tee-object|tee|sc|ac|ni|ri|cp|mv"
            + "|rm|del|erase|ren|copy|move|mkdir|md|rmdir|rd|touch|cpi|mi|rni|writealltext|writeallbytes"
            + "|appendalltext|appendallbytes)(?![\\w\\-])|\\bsed\\s+-\\S*i");
    private static final Pattern LOCAL_TEXT = Pattern.compile("\\.aisdlc/local");
    private static final Pattern JAR_OWNED_TEXT = Pattern.compile("docs/aisdlc/contract|(?<![\\w\\-])questions\\.(json|md)"
            + "(?![\\w])|(?<![\\w\\-])findings\\.(json|md)(?![\\w])|(?<![\\w\\-])manifest\\.json|settings\\.local\\.json"
            + "|docs/aisdlc/[^/]+/(description\\.md|reports/|reviews/p[0-9]+\\.(json|md)(?![\\w]))");
    /** A redirect to the null device: harmless, so the reviewer's no-write rule lets it pass. */
    private static final Pattern NULL_REDIRECT = Pattern.compile("[0-9]*>>?\\s*(\\$null|/dev/null|nul)(?![\\w./])");
    private static final Set<String> ROLES = Set.of("griller", "planner", "builder", "reviewer");
    private static final Pattern WEB_CLIENT_TEXT = Pattern.compile("webclient|httpclient");

    private static final Pattern LOCAL_PATH = Pattern.compile("(^|/)\\.aisdlc/local(/|$)");
    private static final Pattern CONTRACT_PATH = Pattern.compile("(^|/)docs/aisdlc/contract(/|$)");
    private static final Pattern JAR_FILE_PATH = Pattern.compile(
            "(^|/)docs/aisdlc/[^/]+/(questions\\.(json|md)|findings\\.(json|md)|design/manifest\\.json|description\\.md"
                    + "|reviews/p[0-9]+\\.(json|md)|reports/.+)$");
    private static final Pattern SETTINGS_PATH = Pattern.compile("(^|/)\\.github/copilot/settings\\.local\\.json$");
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
            "pr merged <n> --outcome <outcome>");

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
        List<String[]> generic = new ArrayList<>();
        if (isShell) {
            analyse(cmd, aisdlcCalls, generic);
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

    /** Splits a command into segments; fills the aisdlc calls (argument lists) and the other segments (tokens, text). */
    private static void analyse(String cmd, List<List<String>> aisdlcCalls, List<String[]> generic) {
        String cleaned = FD_REDIRECT.matcher(cmd).replaceAll(" ");
        for (String seg : SEGMENT_SPLIT.split(cleaned)) {
            if (seg.isBlank()) {
                continue;
            }
            String[] tokens = tokens(seg);
            List<String> args = aisdlcArgs(tokens);
            if (args != null) {
                aisdlcCalls.add(args);
            } else {
                generic.add(new String[] {seg});
            }
        }
    }

    /**
     * Words of a segment. A quoted string is one word (quotes removed); other words are split further at the
     * characters in TOKEN_NOISE. The word after {@code -Command}, {@code -c}, {@code /c} or {@code /k} that holds
     * spaces is split into words too, so that {@code powershell -Command "aisdlc state advance"} is seen.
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
                if (!quoted.isBlank()) {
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

    /** The arguments after the aisdlc program name in this segment (lower case, global options dropped), or null. */
    static List<String> aisdlcArgs(String[] tokens) {
        for (int i = 0; i < tokens.length; i++) {
            if (!AISDLC_EXE.matcher(baseName(tokens[i])).matches()) {
                continue;
            }
            boolean atCommand = i > 0 && tokens[i - 1].equalsIgnoreCase("-jar");
            if (!atCommand) {
                atCommand = true;
                for (int j = 0; j < i; j++) {
                    if (!WRAPPERS.contains(tokens[j].toLowerCase(Locale.ROOT))) {
                        atCommand = false;
                        break;
                    }
                }
            }
            if (!atCommand) {
                continue;
            }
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
        return null;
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
                || (c0.equals("pr") && (c1.equals("record") || c1.equals("merged")));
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
     * The commands one role may run while its step is open (section 7 of the 1b spec). {@code step} and help are for
     * all. An empty or unknown role gets the 1a list.
     */
    static boolean agentMayRun(String role, List<String> a) {
        String c0 = arg(a, 0);
        String c1 = arg(a, 1);
        boolean questionsAdd = c0.equals("questions") && c1.equals("add");
        boolean status = c0.equals("status");
        boolean configGet = c0.equals("config") && c1.equals("get");
        boolean docs = c0.equals("docs");
        switch (role) {
            case "griller":
                return a.isEmpty() || isHelpOrStep(c0) || questionsAdd
                        || (c0.equals("questions") && c1.equals("set-status")) || status || configGet || docs;
            case "planner":
                return a.isEmpty() || isHelpOrStep(c0) || questionsAdd || status || configGet || docs
                        || (c0.equals("check") && c1.equals("plan"));
            case "builder":
                // mkdir (WP41): the file tools do not create folders; the jar checks each folder itself
                return a.isEmpty() || isHelpOrStep(c0) || c0.equals("test") || c0.equals("mkdir") || docs || questionsAdd
                        || status || configGet;
            case "reviewer":
                return a.isEmpty() || isHelpOrStep(c0) || c0.equals("test") || docs
                        || (c0.equals("review") && c1.equals("record")) || status || configGet;
            default:
                return agentMayRun(a);
        }
    }

    private static boolean isHelpOrStep(String c0) {
        return c0.equals("-h") || c0.equals("--help") || c0.equals("-v") || c0.equals("--version") || c0.equals("step");
    }

    private static String mayRunText(String role) {
        switch (role) {
            case "griller":
                return "`questions add`, `questions set-status`, `status`, `config get`, `docs` and `step`";
            case "planner":
                return "`questions add`, `status`, `config get`, `docs`, `check plan` and `step`";
            case "builder":
                return "`test`, `mkdir`, `docs`, `questions add`, `status`, `config get` and `step`";
            case "reviewer":
                return "`test`, `docs`, `review record`, `status`, `config get` and `step`";
            default:
                return "`questions add`, `questions set-status`, `status`, `config get`, `docs`, `test`, `review record`"
                        + " and `step`";
        }
    }

    private static GuardDecision shellRules(List<List<String>> aisdlcCalls, List<String[]> generic, AgentStep step) {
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
        for (String[] g : generic) {
            GuardDecision d = genericSegment(g[0], step, role);
            if (d != null) {
                return d;
            }
        }
        return null;
    }

    private static GuardDecision genericSegment(String seg, AgentStep step, Role role) {
        String[] tokens = tokens(seg);
        String flat = seg.toLowerCase(Locale.ROOT).replace('\\', '/');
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
        if (WEB_CLIENT_TEXT.matcher(flat).find()) {
            return deny("network commands are not allowed during an aisdlc run (a web client), whatever the host.");
        }
        for (int i = 0; i < tokens.length; i++) {
            String b = baseName(tokens[i]);
            if (b.equals("git") || b.equals("git.exe")) {
                GuardDecision d = gitRule(tokens, i + 1);
                if (d != null) {
                    return d;
                }
            }
        }
        boolean writes = WRITE_VERB.matcher(flat).find();
        if (writes && LOCAL_TEXT.matcher(flat).find()) {
            return deny("shell writes to .aisdlc/local are not allowed during an aisdlc run.");
        }
        if (writes && JAR_OWNED_TEXT.matcher(flat).find()) {
            return deny("shell writes to files the aisdlc jar owns are not allowed during an aisdlc run.");
        }
        if (writes && step != null) {
            for (String path : lockedNow(step)) {
                if (flat.contains(path)) {
                    return deny("`" + path + "` is locked; shell writes to it are not allowed. Only a run the aisdlc jar"
                            + " opens for a recorded reason may change it.");
                }
            }
        }
        if (role.explicit() && role.name().equals("reviewer")
                && WRITE_VERB.matcher(NULL_REDIRECT.matcher(flat).replaceAll(" ")).find()) {
            return deny("a reviewer step may not write anything; shell commands with a write verb are refused.");
        }
        return null;
    }

    private static GuardDecision gitRule(String[] tokens, int from) {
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
        if (sub.equals("reset") && rest.contains("--hard")) {
            return deny("`git reset --hard` is not allowed during an aisdlc run.");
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
            if (locked.contains(rel)) {
                return deny("`" + rel + "` is locked. Only a run the aisdlc jar opens for a recorded reason may change it;"
                        + " raise a mismatch with `aisdlc questions add` instead.");
            }
            boolean inFeature = rel.startsWith(folder);
            if (role.equals("griller") || role.equals("planner")) {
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
