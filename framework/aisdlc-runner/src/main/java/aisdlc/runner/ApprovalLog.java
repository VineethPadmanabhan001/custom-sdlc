package aisdlc.runner;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The permission requests of a feature's runs from the UI, and how each was decided (UI redesign plan, step 5, gap G1):
 * {@code .aisdlc/local/approvals/<feature>.jsonl}, which agents cannot write (the guards protect {@code .aisdlc/local}).
 *
 * <p>A request gets a line when it waits for the developer and another when it is decided; one that was decided without the
 * developer gets one line. {@link #read} gives each request once, as it stands.
 *
 * <p>The file is apart from the state's {@code history}, as the usage file is: an approval comes while a step is open, and
 * a run from a terminal asks at Copilot's own prompt, which the jar cannot see. The texts are already masked by the runner.
 */
public final class ApprovalLog {

    /**
     * One request.
     *
     * @param at        when it was decided; when it was asked, while it waits
     * @param askedAt   when it was asked
     * @param id        the request's ID
     * @param stage     the stage, or -1 when it is not known
     * @param step      the agent step, or null
     * @param work      the task or other work, or null
     * @param agent     the agent ({@code aisdlc:builder}), or null
     * @param kind      {@code shell}, {@code write}, {@code read}, {@code url}, {@code mcp}, ...
     * @param target    the command, file, address or tool it is for
     * @param intention the agent's stated reason, or null
     * @param decision  a {@link PendingPermission.State}'s name
     * @param note      the scope, the developer's reason or the guard's reason, or null
     */
    public record Line(String at, String askedAt, String id, int stage, String step, String work, String agent, String kind,
                       String target, String intention, String decision, String note) {

        public boolean waiting() {
            return PendingPermission.State.WAITING.name().equals(decision);
        }

        /** True when the developer decided it on the screen. */
        public boolean byDeveloper() {
            return PendingPermission.State.ALLOWED_ONCE.name().equals(decision)
                    || PendingPermission.State.ALLOWED_FOR_RUN.name().equals(decision)
                    || PendingPermission.State.DENIED.name().equals(decision);
        }

        String json() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("at", at);
            m.put("askedAt", askedAt);
            m.put("id", id);
            m.put("stage", stage);
            m.put("step", step);
            m.put("work", work);
            m.put("agent", agent);
            m.put("kind", kind);
            m.put("target", target);
            m.put("intention", intention);
            m.put("decision", decision);
            m.put("note", note);
            return Json.compact(m);
        }

        static Line of(JsonNode n) {
            return new Line(text(n, "at"), text(n, "askedAt"), text(n, "id"), n.path("stage").asInt(-1), text(n, "step"),
                    text(n, "work"), text(n, "agent"), text(n, "kind"), text(n, "target"), text(n, "intention"),
                    text(n, "decision"), text(n, "note"));
        }

        private static String text(JsonNode n, String key) {
            JsonNode v = n.get(key);
            return v == null || v.isNull() ? null : v.asText();
        }
    }

    private final Paths paths;

    public ApprovalLog(Paths paths) {
        this.paths = Objects.requireNonNull(paths, "paths");
    }

    /** {@code .aisdlc/local/approvals/<feature>.jsonl}. */
    public Path file(String feature) {
        return paths.approvalsFile(feature);
    }

    /** Appends one line. Several engine threads may call it: one line at a time. */
    public synchronized void record(String feature, Line line) {
        Path f = file(feature);
        try {
            Files.createDirectories(f.getParent());
            Files.writeString(f, line.json() + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write " + paths.rel(f) + ": " + e.getMessage(), e);
        }
    }

    /** Each request once, as its last line has it, in the order they were asked. Lines that cannot be read are skipped. */
    public List<Line> read(String feature) {
        Path f = file(feature);
        if (!Files.isRegularFile(f)) {
            return List.of();
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(f, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot read " + paths.rel(f) + ": " + e.getMessage(), e);
        }
        Map<String, Line> out = new LinkedHashMap<>();
        for (String l : lines) {
            if (l.isBlank()) {
                continue;
            }
            try {
                Line x = Line.of(Json.parse(l));
                if (x.id() != null && x.decision() != null) {
                    out.put(x.id(), x);
                }
            } catch (RuntimeException e) {
                // a damaged line is skipped
            }
        }
        return new ArrayList<>(out.values());
    }
}
