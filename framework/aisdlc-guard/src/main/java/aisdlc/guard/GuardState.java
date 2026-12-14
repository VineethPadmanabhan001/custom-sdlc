package aisdlc.guard;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the guards read from {@code .aisdlc/local/guard.json}. The step engine writes the file (see {@link #write});
 * the guards only read it.
 *
 * <pre>
 * { "schema": 1,
 *   "run": { "id": "R-...", "leaseUntil": "...", "agentStep": { "agent": "aisdlc:griller", "stage": 4, "feature": "x" } } | null,
 *   "configurable": { "webTools": [ ... ] } }
 * </pre>
 *
 * Slice 1b adds optional fields to {@code agentStep} (the schema stays 1, so a 1a reader still works):
 * <pre>
 * "agentStep": { "agent": "aisdlc:builder", "role": "griller|planner|builder|reviewer", "stage": 8, "feature": "order-status",
 *                "work": "P1-T2", "locked": ["plan.md", "clarifications.md", "deviation-patches.yaml"], "unlocked": [] }
 * </pre>
 * {@code role} is set by the engine from the stage's purpose, not from the agent's name (O-37). Slice 2 adds the role
 * {@code retro} (stage 12), which has no name fallback. {@code locked} lists the
 * feature documents that are locked now; {@code unlocked} those this run may edit (a revise or late-answer run).
 *
 * The fixed rules are in code, never in this file. A file that is there but cannot be read counts as a run in
 * progress (the guards fail closed), so that a damaged file cannot switch the guards off.
 */
public final class GuardState {

    /**
     * Names of the tools that reach the network, refused during a run (config key {@code guards.webTools} may add
     * more). A trailing {@code *} means a prefix. From CLI 1.0.96: {@code web_fetch}, {@code fetch_copilot_cli_documentation}
     * and the 18 {@code github-mcp-server-*} tools (laptop check 16c); {@code fetch}, {@code web_search} and
     * {@code web} are kept in case another version names them so.
     */
    public static final List<String> DEFAULT_WEB_TOOLS = List.of("web_fetch", "fetch_copilot_cli_documentation",
            "github-mcp-server-*", "fetch", "web_search", "web");

    /**
     * The agent step that is open, as written by the engine. Any field may be missing. {@code locked} and
     * {@code unlocked} are never null (empty when absent).
     */
    public record AgentStep(String agent, String role, Integer stage, String feature, String work, List<String> locked,
                            List<String> unlocked) {

        public AgentStep {
            locked = locked == null ? List.of() : List.copyOf(locked);
            unlocked = unlocked == null ? List.of() : List.copyOf(unlocked);
        }

        /** A 1a step: agent, stage and feature only. */
        public AgentStep(String agent, Integer stage, String feature) {
            this(agent, null, stage, feature, null, List.of(), List.of());
        }

        /** True when the step carries any slice 1b field. */
        public boolean hasRoleFields() {
            return role != null || work != null || !locked.isEmpty() || !unlocked.isEmpty();
        }
    }

    /** A driver run. */
    public record Run(String id, String leaseUntil, AgentStep agentStep) {
    }

    private final boolean present;
    private final boolean unreadable;
    private final Run run;
    private final List<String> webTools;

    private GuardState(boolean present, boolean unreadable, Run run, List<String> webTools) {
        this.present = present;
        this.unreadable = unreadable;
        this.run = run;
        this.webTools = webTools;
    }

    /** The state of a repo that has no guard file: the guards allow everything. */
    public static GuardState absent() {
        return new GuardState(false, false, null, DEFAULT_WEB_TOOLS);
    }

    public static GuardState of(Run run, List<String> webTools) {
        return new GuardState(true, false, run, webTools == null || webTools.isEmpty() ? DEFAULT_WEB_TOOLS : webTools);
    }

    public static Path file(Path repoRoot) {
        return new Paths(repoRoot).guardState();
    }

    /** Reads the guard file of a repo; never throws. */
    public static GuardState read(Path repoRoot) {
        Path f = file(repoRoot);
        if (!Files.isRegularFile(f)) {
            return absent();
        }
        try {
            String text = TextFiles.read(f);
            JsonNode root = text.isBlank() ? null : Json.parse(text);
            if (root == null || !root.isObject()) {
                return new GuardState(true, true, null, DEFAULT_WEB_TOOLS);
            }
            Run run = null;
            JsonNode r = root.get("run");
            if (r != null && r.isObject()) {
                AgentStep step = null;
                JsonNode a = r.get("agentStep");
                if (a != null && a.isObject()) {
                    step = new AgentStep(text(a, "agent"), text(a, "role"),
                            a.hasNonNull("stage") ? a.get("stage").asInt() : null, text(a, "feature"), text(a, "work"),
                            textList(a, "locked"), textList(a, "unlocked"));
                }
                run = new Run(text(r, "id"), text(r, "leaseUntil"), step);
            }
            List<String> web = new ArrayList<>();
            JsonNode c = root.get("configurable");
            if (c != null && c.isObject() && c.get("webTools") != null && c.get("webTools").isArray()) {
                c.get("webTools").forEach(n -> {
                    if (n.isTextual() && !n.asText().isBlank()) {
                        web.add(n.asText());
                    }
                });
            }
            return new GuardState(true, false, run, web.isEmpty() ? DEFAULT_WEB_TOOLS : List.copyOf(web));
        } catch (RuntimeException e) {
            return new GuardState(true, true, null, DEFAULT_WEB_TOOLS);
        }
    }

    private static String text(JsonNode o, String key) {
        JsonNode v = o.get(key);
        return v != null && v.isTextual() ? v.asText() : null;
    }

    private static List<String> textList(JsonNode o, String key) {
        List<String> out = new ArrayList<>();
        JsonNode v = o.get(key);
        if (v != null && v.isArray()) {
            v.forEach(n -> {
                if (n.isTextual() && !n.asText().isBlank()) {
                    out.add(n.asText());
                }
            });
        }
        return out;
    }

    /** Writes the guard file (used by the step engine). {@code run} null means no driver run. */
    public static void write(Path repoRoot, Run run, List<String> webTools) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("schema", 1);
        if (run == null) {
            o.put("run", null);
        } else {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", run.id());
            r.put("leaseUntil", run.leaseUntil());
            if (run.agentStep() == null) {
                r.put("agentStep", null);
            } else {
                Map<String, Object> a = new LinkedHashMap<>();
                AgentStep step = run.agentStep();
                a.put("agent", step.agent());
                if (step.hasRoleFields()) {
                    a.put("role", step.role());
                }
                a.put("stage", step.stage());
                a.put("feature", step.feature());
                if (step.hasRoleFields()) {
                    a.put("work", step.work());
                    a.put("locked", step.locked());
                    a.put("unlocked", step.unlocked());
                }
                r.put("agentStep", a);
            }
            o.put("run", r);
        }
        Map<String, Object> conf = new LinkedHashMap<>();
        conf.put("webTools", webTools == null || webTools.isEmpty() ? DEFAULT_WEB_TOOLS : webTools);
        o.put("configurable", conf);
        Json.write(file(repoRoot), o);
    }

    /** True when the guard file exists (even if unreadable). */
    public boolean present() {
        return present;
    }

    /** True when the file exists but could not be read. */
    public boolean unreadable() {
        return unreadable;
    }

    /** The run, or null. */
    public Run run() {
        return run;
    }

    /** The agent step that is open, or null. */
    public AgentStep agentStep() {
        return run == null ? null : run.agentStep();
    }

    /** Names of the web tools to refuse. */
    public List<String> webTools() {
        return webTools;
    }

    /**
     * True when the guards' run rules apply: a run whose lease has not run out, or an unreadable guard file.
     * A missing or unparseable lease counts as expired.
     */
    public boolean runActive(Clock clock) {
        if (!present) {
            return false;
        }
        if (unreadable) {
            return true;
        }
        return run != null && !leaseExpired(run.leaseUntil(), clock);
    }

    static boolean leaseExpired(String leaseUntil, Clock clock) {
        if (leaseUntil == null || leaseUntil.isBlank()) {
            return true;
        }
        try {
            Instant until = OffsetDateTime.parse(leaseUntil).toInstant();
            return !clock.now().isBefore(until);
        } catch (RuntimeException e) {
            return true;
        }
    }
}
