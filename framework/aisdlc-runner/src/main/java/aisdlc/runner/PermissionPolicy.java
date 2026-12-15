package aisdlc.runner;

import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionGate;
import aisdlc.copilot.PermissionReply;
import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.guard.GuardDecision;
import aisdlc.guard.GuardRules;
import aisdlc.guard.HookInput;
import aisdlc.guard.RepoContext;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.File;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The permission handler of UI sessions (section 7.2; D-059): one per repo, shared by its features' runs.
 *
 * <ol>
 *   <li>The request is read tolerantly ({@link PermissionAsk}, built by the adapter).</li>
 *   <li><b>The guards first.</b> The request becomes a {@link HookInput} (tool {@code powershell} for {@code shell},
 *       {@code edit} for {@code write}, {@code view} for {@code read}, {@code web_fetch} for {@code url}, the tool's
 *       name for {@code mcp}) and goes through {@link GuardRules#decide}. {@code deny} or {@code ask} gives
 *       {@code REJECT} with the reason, starting {@value #REFUSED}; it never reaches the developer.</li>
 *   <li><b>A read inside the repo</b> needs no approval, when the settings say so (D-082, {@link ReadRule}): "{@value #BY_RULE}".
 *       A read that always asks is covered by a choice for that very path only, never by "every path inside the repo".</li>
 *   <li><b>A choice made for this run</b> (7.3) that covers the request gives {@code ALLOW_ONCE}: "allowed: your choice
 *       for this run".</li>
 *   <li><b>Everything else goes to the developer</b> through the {@link PermissionBroker}, with a
 *       {@link PermissionOffer}. Nothing else is approved automatically; no timeout (O-66).</li>
 * </ol>
 *
 * <p><b>It never blocks</b> (section 1): it returns a stage at once, which the broker completes. <b>It fails
 * closed:</b> any failure gives {@code REJECT}. Choices live in memory only and are dropped by {@link #runEnded}.
 * Every request is reported to the {@link Observer} (the runner's {@link RunEvents#permission}).
 */
public final class PermissionPolicy {

    /** The start of the reason of a request the guards refused. */
    public static final String REFUSED = "refused by the aisdlc guard: ";
    /** The reason when the policy or the broker failed. */
    public static final String FAILED = "the aisdlc permission check failed";
    /** The note of a request a choice for this run allowed. */
    public static final String BY_CHOICE = "allowed: your choice for this run";
    /** The note of a read that needs no approval. */
    public static final String BY_RULE = "allowed: reads inside the repo need no approval";
    /** The reason of a request that still waited when its agent's turn ended (m11). */
    public static final String TURN_ENDED = "the agent's turn ended before the developer answered";

    /** Hears about each request and its answer. Called on engine or broker threads: return at once. */
    @FunctionalInterface
    public interface Observer {
        void permission(String feature, PendingPermission permission);
    }

    /**
     * B-20: what may not appear in a command an <b>Allow for the rest of this run</b> scope covers: a second command
     * ({@code ; & |}, a line break), a substitution or expression ({@code $ ` ( ) { } @}), a redirection ({@code < >}).
     * With these, "aisdlc test ..." could run anything after or inside it.
     */
    private static final Pattern UNSAFE = Pattern.compile("[;&|\\r\\n$`(){}@<>]");
    /** Only the command on PATH itself: {@code aisdlc} or {@code aisdlc.cmd}, with no folder (B-20). */
    private static final Pattern AISDLC = Pattern.compile("(?i)^aisdlc(\\.cmd)?$");
    /** The scope "every path inside the repo". */
    private static final String READ_REPO = "read:repo";
    private static final Pattern WORD = Pattern.compile("^[a-z][a-z-]*$");
    private static final boolean WINDOWS = File.separatorChar == '\\';

    private final Path repoRoot;
    private final Clock clock;
    private final PermissionBroker broker;
    private final Observer observer;
    private final Function<Path, RepoContext> context;
    private final Supplier<ReadRule> reads;
    private final Map<String, Memory> runs = new ConcurrentHashMap<>();

    /** One feature's run: its choices, and the requests that wait for the developer. */
    private static final class Memory {
        final Set<String> remembered = ConcurrentHashMap.newKeySet();
        final Map<String, CompletableFuture<PermissionReply>> waiting = new ConcurrentHashMap<>();
    }

    public PermissionPolicy(Path repoRoot, Clock clock, PermissionBroker broker, Observer observer) {
        this(repoRoot, clock, broker, observer, () -> ReadRule.ASK);
    }

    /** @param reads which reads need no approval, read again for each request */
    public PermissionPolicy(Path repoRoot, Clock clock, PermissionBroker broker, Observer observer, Supplier<ReadRule> reads) {
        this(repoRoot, clock, broker, observer, root -> RepoContext.of(root, clock), reads);
    }

    /** For tests: how the repo's guard state is read. */
    PermissionPolicy(Path repoRoot, Clock clock, PermissionBroker broker, Observer observer,
                     Function<Path, RepoContext> context) {
        this(repoRoot, clock, broker, observer, context, () -> ReadRule.ASK);
    }

    private PermissionPolicy(Path repoRoot, Clock clock, PermissionBroker broker, Observer observer,
                             Function<Path, RepoContext> context, Supplier<ReadRule> reads) {
        this.reads = Objects.requireNonNull(reads, "reads");
        this.repoRoot = Objects.requireNonNull(repoRoot, "repoRoot").toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock, "clock");
        this.broker = Objects.requireNonNull(broker, "broker");
        this.observer = observer == null ? (f, p) -> { } : observer;
        this.context = Objects.requireNonNull(context, "context");
    }

    /** The session's permission handler for a feature's run. */
    public PermissionGate gate(String feature) {
        return ask -> ask(feature, ask);
    }

    /** Decides one request (section 7.2). Returns at once; never null; never fails. */
    public CompletionStage<PermissionReply> ask(String feature, PermissionAsk ask) {
        if (ask == null) {
            return CompletableFuture.completedFuture(PermissionReply.reject(FAILED + ": no request"));
        }
        List<PermissionOffer.Scope> scopes = List.of();
        try {
            GuardDecision d = GuardRules.decide(HookInput.parse(hookJson(ask)), context.apply(repoRoot));
            if (d == null || !d.isAllow()) {
                String reason = d == null ? "it gave no decision"
                        : d.kind() == GuardDecision.Kind.ASK ? GuardToolGate.HUMAN_ONLY + nz(d.reason()) : nz(d.reason());
                PermissionReply r = PermissionReply.reject(REFUSED + reason);
                tell(feature, ask, List.of(), PendingPermission.State.REFUSED_BY_GUARD, r.feedback());
                return CompletableFuture.completedFuture(r);
            }
            boolean first = false;
            if ("read".equals(lower(ask.kind()))) {
                ReadRule rule = rule();
                if (rule.allows(repoRoot, ask.path())) {
                    tell(feature, ask, List.of(), PendingPermission.State.ALLOWED_BY_RULE, BY_RULE);
                    return CompletableFuture.completedFuture(PermissionReply.allowOnce());
                }
                first = rule != ReadRule.ASK && rule.asksFirst(repoRoot, ask.path());
            }
            scopes = scopes(ask, repoRoot);
            if (first) {
                scopes = scopes.stream().filter(s -> !READ_REPO.equals(s.key())).toList();
            }
            Memory memory = memory(feature);
            for (String key : scopes.stream().map(PermissionOffer.Scope::key).toList()) {
                if (memory.remembered.contains(key)) {
                    tell(feature, ask, List.of(), PendingPermission.State.ALLOWED_BY_CHOICE, BY_CHOICE);
                    return CompletableFuture.completedFuture(PermissionReply.allowOnce());
                }
            }
            PermissionOffer offer = new PermissionOffer(ask.requestId(), scopes, key -> remember(feature, memory, key));
            CompletableFuture<PermissionReply> out = new CompletableFuture<>();
            memory.waiting.put(ask.requestId(), out);
            PendingPermission pending = PendingPermission.of(feature, ask, scopes, PendingPermission.State.WAITING,
                    null, clock.now());
            observer.permission(feature, pending);
            out.whenComplete((r, e) -> {
                memory.waiting.remove(ask.requestId(), out);
                observer.permission(feature, answered(pending, r, offer));
            });
            CompletionStage<PermissionReply> stage;
            try {
                stage = broker.decide(feature, ask, offer);
            } catch (RuntimeException e) {
                stage = null;
            }
            if (stage == null) {
                out.complete(PermissionReply.reject(FAILED));
            } else {
                stage.whenComplete((r, e) -> out.complete(e != null || r == null ? PermissionReply.reject(FAILED) : r));
            }
            return out;
        } catch (RuntimeException e) {
            PermissionReply r = PermissionReply.reject(FAILED);
            safeTell(feature, ask, scopes, r.feedback());
            return CompletableFuture.completedFuture(r);
        }
    }

    /**
     * The feature's run ended (section 7.3): its choices are dropped, its requests still waiting are rejected, and the
     * broker is told. Safe to call when nothing is kept.
     */
    public void runEnded(String feature) {
        Memory m = runs.remove(feature);
        if (m != null) {
            for (CompletableFuture<PermissionReply> f : List.copyOf(m.waiting.values())) {
                f.complete(PermissionReply.reject("the aisdlc run ended"));
            }
        }
        try {
            broker.runEnded(feature);
        } catch (RuntimeException e) {
            // the broker's problem never stops the run's end
        }
    }

    /**
     * The feature's agent turn ended, in any way, and its session is closed (m11): its requests still waiting are
     * rejected with {@value #TURN_ENDED}, and the broker is told, so the screen drops them. One turn of a feature runs at
     * a time, so every request of the feature that still waits belongs to the ended turn. The run's choices stay.
     */
    public void turnEnded(String feature) {
        Memory m = runs.get(feature);
        if (m != null) {
            for (CompletableFuture<PermissionReply> f : List.copyOf(m.waiting.values())) {
                f.complete(PermissionReply.reject(TURN_ENDED));
            }
        }
        try {
            broker.turnEnded(feature);
        } catch (RuntimeException e) {
            // the broker's problem never stops the run
        }
    }

    /** The scope keys chosen for the feature's run so far. */
    public List<String> remembered(String feature) {
        Memory m = runs.get(feature);
        return m == null ? List.of() : List.copyOf(m.remembered);
    }

    /** How many of the feature's requests wait for the developer. */
    public int waiting(String feature) {
        Memory m = runs.get(feature);
        return m == null ? 0 : m.waiting.size();
    }

    // ---- scopes (7.3) ----

    /** What <b>Allow for the rest of this run</b> may cover for the request, narrowest first; empty for allow once only. */
    public static List<PermissionOffer.Scope> scopes(PermissionAsk ask, Path repoRoot) {
        Path root = repoRoot.toAbsolutePath().normalize();
        String kind = lower(ask.kind());
        List<PermissionOffer.Scope> out = new ArrayList<>();
        switch (kind) {
            case "shell" -> {
                // B-20: a command of several lines (a line break, also U+0085, U+2028, U+2029) is several commands, and
                // folding it would make "a\nb" look like "a b": it is allowed once only, never remembered. Spaces inside
                // one line still fold.
                String given = ask.command() == null ? "" : ask.command();
                String command = fold(given);
                if (command.isEmpty() || given.chars().anyMatch(c -> c == 0x0a || c == 0x0d || c == 0x85 || c == 0x2028
                        || c == 0x2029)) {
                    break;
                }
                String aisdlc = aisdlcCommand(given.strip());
                if (aisdlc != null) {
                    out.add(new PermissionOffer.Scope("aisdlc:" + aisdlc, "all `aisdlc " + aisdlc + "` calls"));
                } else {
                    out.add(new PermissionOffer.Scope("shell:" + command, "the command `" + cut(command) + "`, exactly"));
                }
            }
            case "write", "read" -> {
                Path p = resolve(ask.path(), root);
                if (p == null) {
                    break;
                }
                String shown = p.startsWith(root) && !p.equals(root) ? root.relativize(p).toString().replace('\\', '/')
                        : p.toString();
                out.add(new PermissionOffer.Scope(kind + ":" + pathKey(p),
                        ("write".equals(kind) ? "the file `" : "the path `") + cut(shown) + "`"));
                if (p.startsWith(root)) {
                    out.add(new PermissionOffer.Scope(kind + ":repo",
                            "write".equals(kind) ? "every file inside the repo" : "every path inside the repo"));
                }
            }
            default -> {
                // url, mcp and anything else: allow once only
            }
        }
        return out;
    }

    /**
     * The {@code aisdlc} command of a shell command line, as its command words ({@code test},
     * {@code questions add}); null when the line is not one plain {@code aisdlc} call (B-20): the program is {@code aisdlc}
     * or {@code aisdlc.cmd} with no folder, and the line has no character of {@link #UNSAFE} and only printable ASCII.
     */
    static String aisdlcCommand(String command) {
        if (command == null || UNSAFE.matcher(command).find()
                || !command.chars().allMatch(c -> c >= 0x20 && c <= 0x7e)) {
            return null; // B-20: one plain line of printable ASCII, nothing a shell would treat as code
        }
        List<String> tokens = new ArrayList<>(List.of(fold(command).split(" ")));
        tokens.replaceAll(PermissionPolicy::unquote);
        if (!AISDLC.matcher(tokens.get(0)).matches()) {
            return null;
        }
        int i = 1;
        List<String> words = new ArrayList<>();
        for (; i < tokens.size() && words.size() < 2; i++) {
            if (!WORD.matcher(tokens.get(i)).matches()) {
                break;
            }
            words.add(tokens.get(i));
        }
        return words.isEmpty() ? null : String.join(" ", words);
    }

    // ---- the guard's view of a request (7.2, step 2) ----

    /** The CLI's hook JSON for a permission request: {@code { sessionId, timestamp, cwd, toolName, toolArgs }}. */
    String hookJson(PermissionAsk ask) {
        ObjectNode o = Json.mapper().createObjectNode();
        o.put("sessionId", nz(ask.sessionId()));
        o.put("timestamp", clock.now().toEpochMilli());
        o.put("cwd", repoRoot.toString());
        o.put("toolName", toolName(ask));
        ObjectNode args = o.putObject("toolArgs");
        if (ask.command() != null) {
            args.put("command", ask.command());
        }
        if (ask.path() != null) {
            args.put("path", ask.path());
        }
        if (ask.url() != null) {
            args.put("url", ask.url());
        }
        return Json.compact(o);
    }

    /** The tool name the guard sees for a request kind (7.2, step 2). */
    static String toolName(PermissionAsk ask) {
        String kind = lower(ask.kind());
        return switch (kind) {
            case "shell" -> "powershell";
            case "write" -> "edit";
            case "read" -> "view";
            case "url" -> "web_fetch";
            case "mcp" -> ask.toolName() != null && !ask.toolName().isBlank() ? ask.toolName() : "mcp";
            default -> ask.toolName() != null && !ask.toolName().isBlank() ? ask.toolName() : kind;
        };
    }

    // ---- inside ----

    private ReadRule rule() {
        try {
            ReadRule r = reads.get();
            return r == null ? ReadRule.ASK : r;
        } catch (RuntimeException e) {
            return ReadRule.ASK; // settings that cannot be read never let a read through
        }
    }

    private Memory memory(String feature) {
        return runs.computeIfAbsent(feature, f -> new Memory());
    }

    /** Keeps a chosen scope, unless the run ended since the request came. */
    private boolean remember(String feature, Memory memory, String key) {
        if (runs.get(feature) != memory) {
            return false;
        }
        memory.remembered.add(key);
        return true;
    }

    private static PendingPermission answered(PendingPermission pending, PermissionReply r, PermissionOffer offer) {
        if (r == null) {
            return pending.with(PendingPermission.State.NOT_AVAILABLE, FAILED);
        }
        return switch (r.kind()) {
            case ALLOW_ONCE -> offer.chosen() != null
                    ? pending.with(PendingPermission.State.ALLOWED_FOR_RUN, offer.chosen().label())
                    : pending.with(PendingPermission.State.ALLOWED_ONCE, null);
            case REJECT -> pending.with(PendingPermission.State.DENIED, r.feedback());
            case USER_NOT_AVAILABLE -> pending.with(PendingPermission.State.NOT_AVAILABLE, r.feedback());
        };
    }

    private void tell(String feature, PermissionAsk ask, List<PermissionOffer.Scope> scopes, PendingPermission.State state,
                      String note) {
        observer.permission(feature, PendingPermission.of(feature, ask, scopes, state, note, clock.now()));
    }

    private void safeTell(String feature, PermissionAsk ask, List<PermissionOffer.Scope> scopes, String note) {
        try {
            tell(feature, ask, scopes, PendingPermission.State.NOT_AVAILABLE, note);
        } catch (RuntimeException e) {
            // the reply is what matters
        }
    }

    private static Path resolve(String path, Path root) {
        if (path == null || path.isBlank()) {
            return null;
        }
        try {
            Path p = Path.of(path.strip());
            return (p.isAbsolute() ? p : root.resolve(p)).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static String pathKey(Path p) {
        String s = p.toString().replace('\\', '/');
        return WINDOWS ? s.toLowerCase(Locale.ROOT) : s;
    }

    private static String fold(String s) {
        return s == null ? "" : s.strip().replaceAll("\\s+", " ");
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static String cut(String s) {
        return s.length() <= 80 ? s : s.substring(0, 77) + "...";
    }

    private static String lower(String s) {
        return s == null ? "" : s.strip().toLowerCase(Locale.ROOT);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
