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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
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
 *   <li><b>A choice made for this run</b> (7.3) that covers the request gives {@code ALLOW_ONCE}: "allowed: your choice
 *       for this run".</li>
 *   <li><b>Everything else goes to the developer</b> through the {@link PermissionBroker}, with a
 *       {@link PermissionOffer}. Nothing is approved automatically; no timeout (O-66).</li>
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

    /** Hears about each request and its answer. Called on engine or broker threads: return at once. */
    @FunctionalInterface
    public interface Observer {
        void permission(String feature, PendingPermission permission);
    }

    private static final Pattern SEGMENTS = Pattern.compile("[;&|\\r\\n]");
    private static final Pattern AISDLC = Pattern.compile("(?i)^aisdlc(\\.(cmd|bat|exe|ps1))?$");
    private static final Pattern AISDLC_JAR = Pattern.compile("(?i)^aisdlc[\\w.-]*\\.jar$");
    private static final Pattern WORD = Pattern.compile("^[a-z][a-z-]*$");
    private static final boolean WINDOWS = File.separatorChar == '\\';

    private final Path repoRoot;
    private final Clock clock;
    private final PermissionBroker broker;
    private final Observer observer;
    private final Function<Path, RepoContext> context;
    private final Map<String, Memory> runs = new ConcurrentHashMap<>();

    /** One feature's run: its choices, and the requests that wait for the developer. */
    private static final class Memory {
        final Set<String> remembered = ConcurrentHashMap.newKeySet();
        final Map<String, CompletableFuture<PermissionReply>> waiting = new ConcurrentHashMap<>();
    }

    public PermissionPolicy(Path repoRoot, Clock clock, PermissionBroker broker, Observer observer) {
        this(repoRoot, clock, broker, observer, root -> RepoContext.of(root, clock));
    }

    /** For tests: how the repo's guard state is read. */
    PermissionPolicy(Path repoRoot, Clock clock, PermissionBroker broker, Observer observer,
                     Function<Path, RepoContext> context) {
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
            Memory memory = memory(feature);
            for (String key : keys(ask, repoRoot)) {
                if (memory.remembered.contains(key)) {
                    tell(feature, ask, List.of(), PendingPermission.State.ALLOWED_BY_CHOICE, BY_CHOICE);
                    return CompletableFuture.completedFuture(PermissionReply.allowOnce());
                }
            }
            scopes = scopes(ask, repoRoot);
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
                String command = fold(ask.command());
                if (command.isEmpty()) {
                    break;
                }
                String aisdlc = aisdlcCommand(command);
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

    /** Every scope key that would cover the request: what a remembered choice is matched against. */
    static Set<String> keys(PermissionAsk ask, Path repoRoot) {
        Set<String> out = new LinkedHashSet<>();
        for (PermissionOffer.Scope s : scopes(ask, repoRoot)) {
            out.add(s.key());
        }
        return out;
    }

    /**
     * The {@code aisdlc} command of a shell command line, as its command words ({@code test},
     * {@code questions add}); null when the line is not one plain {@code aisdlc} call. A line with several commands
     * (separators {@code ; & |} or a line break) never counts as one.
     */
    static String aisdlcCommand(String folded) {
        if (SEGMENTS.matcher(folded).find()) {
            return null;
        }
        List<String> tokens = new ArrayList<>(List.of(folded.split(" ")));
        tokens.replaceAll(PermissionPolicy::unquote);
        int i;
        String first = fileName(tokens.get(0));
        if (AISDLC.matcher(first).matches()) {
            i = 1;
        } else if (tokens.size() >= 3 && fileName(tokens.get(0)).toLowerCase(Locale.ROOT).matches("java(w)?(\\.exe)?")
                && "-jar".equals(tokens.get(1)) && AISDLC_JAR.matcher(fileName(tokens.get(2))).matches()) {
            i = 3;
        } else {
            return null;
        }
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

    private static String fileName(String token) {
        int cut = Math.max(token.lastIndexOf('/'), token.lastIndexOf('\\'));
        return cut >= 0 ? token.substring(cut + 1) : token;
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
