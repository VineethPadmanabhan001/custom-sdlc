package aisdlc.evals.sdk;

import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import aisdlc.core.Json;
import aisdlc.runner.PendingPermission;
import aisdlc.runner.PermissionBroker;
import aisdlc.runner.PermissionOffer;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The permission broker of the SDK evals (slice 1c, 12.1, O-82; D-059, section 19 item 14). It answers at once, from the
 * CLI eval's {@code --allow-tool} list ({@link AllowList}): exactly what the list allows, plus reads inside the workspace;
 * everything else is refused, as {@code -p} refuses it. Nothing is approved for the session: {@code Allow once} only.
 *
 * <p>It is called only for requests that the guards did not refuse ({@code PermissionPolicy}, 7.2). Those refusals are
 * written to the same log by {@link #decidedBefore}. Every decision is a line of {@code permissions.jsonl}:
 * {@code at, feature, by (allow-list | guard), decision (allow | reject), rule, reason, requestId, sessionId, kind,
 * toolName, command, path, url, raw}. A line that cannot be written makes the request a refusal: the log is the evidence
 * the parity check reads (12.3).
 *
 * <p>This class lives only in {@code aisdlc-evals}; a test checks that the UI module does not depend on it.
 */
public final class EvalPermissionBroker implements PermissionBroker {

    /** {@code by} of a line the allow list decided. */
    public static final String BY_ALLOW_LIST = "allow-list";
    /** {@code by} of a line for a request the guards refused before the list was asked. */
    public static final String BY_GUARD = "guard";
    public static final String BY_READ_RULE = "read-rule";

    /** One logged decision. */
    public record Entry(String by, boolean allowed, String rule, String reason, String feature, String requestId,
                        String sessionId, String kind, String toolName, String command, String path, String url) {
    }

    private final AllowList list;
    private final Path workspace;
    private final List<Path> readRoots;
    private final Path log;
    private final List<Entry> entries = new CopyOnWriteArrayList<>();
    private final Object lock = new Object();

    /**
     * @param list      the allow list
     * @param workspace the eval workspace (reads inside it are allowed)
     * @param readRoots further readable folders ({@code --add-dir}), may be empty
     * @param log       {@code permissions.jsonl}; its folder is created, and an empty file is made at once so a run with no
     *                  request still has the file
     */
    public EvalPermissionBroker(AllowList list, Path workspace, List<Path> readRoots, Path log) {
        this.list = Objects.requireNonNull(list, "list");
        this.workspace = Objects.requireNonNull(workspace, "workspace").toAbsolutePath().normalize();
        this.readRoots = readRoots == null ? List.of() : List.copyOf(readRoots);
        this.log = Objects.requireNonNull(log, "log");
        try {
            Files.createDirectories(log.toAbsolutePath().getParent());
            if (!Files.exists(log)) {
                Files.createFile(log);
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot make " + log + ": " + e.getMessage(), e);
        }
    }

    @Override
    public CompletionStage<PermissionReply> decide(String feature, PermissionAsk ask, PermissionOffer offer) {
        AllowList.Decision d;
        try {
            d = list.decide(ask, workspace, readRoots);
        } catch (RuntimeException e) {
            d = new AllowList.Decision(false, null, "the allow list failed: " + e);
        }
        try {
            write(BY_ALLOW_LIST, feature, ask, d.allowed(), d.rule(), d.reason());
        } catch (IOException | RuntimeException e) {
            return CompletableFuture.completedFuture(PermissionReply.reject(
                    "refused: the eval could not log this decision (" + e.getMessage() + ")"));
        }
        return CompletableFuture.completedFuture(d.allowed() ? PermissionReply.allowOnce()
                : PermissionReply.reject("refused by the eval's allow list: " + d.reason()));
    }

    /**
     * Logs a request the runner's policy decided before the list was asked ({@code RunEvents.permission}): refused by the
     * guards, or a read inside the repo, which needs no approval (D-082). Other states are ignored: the list's decisions are
     * logged by {@link #decide}.
     */
    public void decidedBefore(PendingPermission p) {
        boolean read = p != null && p.state() == PendingPermission.State.ALLOWED_BY_RULE;
        if (p == null || !read && p.state() != PendingPermission.State.REFUSED_BY_GUARD) {
            return;
        }
        String by = read ? BY_READ_RULE : BY_GUARD;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", Instant.now().toString());
        m.put("feature", p.feature());
        m.put("by", by);
        m.put("decision", read ? "allow" : "reject");
        m.put("rule", null);
        m.put("reason", p.note());
        m.put("requestId", p.requestId());
        m.put("sessionId", p.sessionId());
        m.put("kind", p.kind());
        m.put("toolName", p.toolName());
        m.put("command", p.command());
        m.put("path", p.path());
        m.put("url", p.url());
        m.put("raw", null);
        try {
            append(Json.compact(m));
        } catch (IOException e) {
            throw new IllegalStateException("cannot write " + log + ": " + e.getMessage(), e);
        }
        entries.add(new Entry(by, read, null, p.note(), p.feature(), p.requestId(), p.sessionId(), p.kind(),
                p.toolName(), p.command(), p.path(), p.url()));
    }

    private void write(String by, String feature, PermissionAsk ask, boolean allowed, String rule, String reason)
            throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", Instant.now().toString());
        m.put("feature", feature);
        m.put("by", by);
        m.put("decision", allowed ? "allow" : "reject");
        m.put("rule", rule);
        m.put("reason", reason);
        m.put("requestId", ask.requestId());
        m.put("sessionId", ask.sessionId());
        m.put("kind", ask.kind());
        m.put("toolName", ask.toolName());
        m.put("command", ask.command());
        m.put("path", ask.path());
        m.put("url", ask.url());
        // the raw request shows the field names the SDK really uses (laptop check L7)
        JsonNode raw = ask.raw();
        m.put("raw", raw != null && raw.isObject() ? raw : null);
        append(Json.compact(m));
        entries.add(new Entry(by, allowed, rule, reason, feature, ask.requestId(), ask.sessionId(), ask.kind(),
                ask.toolName(), ask.command(), ask.path(), ask.url()));
    }

    private void append(String line) throws IOException {
        synchronized (lock) {
            Files.writeString(log, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    /** Every decision so far, in order. */
    public List<Entry> entries() {
        return new ArrayList<>(entries);
    }

    /** The decisions of the allow list that refused a request. */
    public List<Entry> listRefusals() {
        return entries.stream().filter(e -> BY_ALLOW_LIST.equals(e.by()) && !e.allowed()).toList();
    }

    /** The requests the guards refused. */
    public List<Entry> guardRefusals() {
        return entries.stream().filter(e -> BY_GUARD.equals(e.by())).toList();
    }

    public Path log() {
        return log;
    }
}
