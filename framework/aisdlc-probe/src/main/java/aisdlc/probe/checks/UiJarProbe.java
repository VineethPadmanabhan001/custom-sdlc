package aisdlc.probe.checks;

import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.ProcessRunner;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Check 9 (design section 9; 1c spec 14.5, O-93): does the UI's SDK drive the installed CLI the way the CLI drives
 * itself? 1b left it as a {@code ui} probe that only said what 1c would check. Now it runs
 * {@code java -jar <user home>\bin\aisdlc-ui.jar --probe [--allow-model-calls]} through {@link ProcessRunner} (5 minutes).
 * The jar's {@code --probe} mode starts no web server; it prints one JSON object (see {@code aisdlc.ui.probe.UiProbe}).
 *
 * <ul>
 *   <li>Without model calls it finds the CLI, starts the engine, reads its version, protocol and sign-in, checks that
 *       {@code models()} holds the tier models, and opens a session with the rendered plugin folders and the griller
 *       selected, reads the agents and closes it. No prompt is sent. A second {@code aisdlc:griller}, from the installed
 *       plugin, is a clash (O-59, L5).</li>
 *   <li>With {@code --allow-model-calls} it also sends "Reply with OK" to that session: one premium request. It checks
 *       that an {@code assistant.usage} event names the tier model (L4).</li>
 * </ul>
 *
 * <p>The check reads the {@code ui.sdk} that check 1 chose in the same run: the runner writes the settings found so far
 * before a {@code ui}-mode check starts (review m10), and the UI jar reads them from the probe layer. The only setting
 * it writes is {@code ui.runtime.pluginFolders: none}, on a clash (review M8). A protocol failure points to {@code ui.sdk} and
 * {@code ui.runtime.source}. The evidence is built from fixed phrases, numbers and the engine's own first message line;
 * the runner redacts host and user names in whatever the engine said.
 */
final class UiJarProbe extends BaseProbe {

    static final Duration TIMEOUT = Duration.ofMinutes(5);
    /** The setting that turns off the plugin folders the UI passes to its sessions (review M8; the UI's key, added by FP3). */
    static final String PLUGIN_FOLDERS_KEY = "ui.runtime.pluginFolders";

    UiJarProbe() {
        super("9", "The UI's SDK drives the CLI, loads the plugin folders and names the tier model", Mode.UI, "ui.runtime.pluginFolders");
    }

    /**
     * One premium request: what the check costs <i>with</i> {@code --allow-model-calls}. Without it the check still runs,
     * sends no prompt and costs nothing; the runner counts it in the cost note it prints, as for the model-call checks.
     */
    @Override
    public int modelRuns(ProbeContext ctx) {
        return 1;
    }

    @Override
    public String waitNote() {
        return "starts the UI jar without a web server, opens one session and closes it (up to a minute)";
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        Path jar = ctx.env().userHome().uiJar();
        if (!Files.isRegularFile(jar)) {
            return Outcome.fail("the UI jar is not installed: aisdlc-ui.jar is missing from the user home's bin folder."
                    + " Run: aisdlc setup --team <name>");
        }
        boolean model = ctx.options().allowModelCalls();
        List<String> cmd = new ArrayList<>(List.of("java", "-Dloader.path=" + ctx.env().userHome().runtimeDir(), "-jar",
                jar.toString(), "--probe"));
        if (model) {
            cmd.add("--allow-model-calls");
        }
        // what aisdlc-ui.cmd sets (14.3), and the user home this check runs under
        Map<String, String> env = new LinkedHashMap<>();
        env.put("AISDLC_USER_HOME", ctx.env().userHome().root().toString());
        Locations loc = ctx.locations();
        if (loc.platformHome() != null) {
            env.put("AISDLC_HOME", loc.platformHome().toString());
        }
        if (loc.teamDir() != null) {
            env.put("AISDLC_TEAM_DIR", loc.teamDir().toString());
        }
        env.put("COPILOT_TELEMETRY_DISABLED", "true");
        env.put("COPILOT_AUTO_UPDATE", "false");
        // the session's working folder is an empty scratch folder, so only the plugin folders can load agents (L5)
        Path work = ctx.scratch("scratch/ui-probe");
        ProcessRunner.Request req = new ProcessRunner.Request(cmd, work, env, TIMEOUT,
                ctx.runDir().resolve("logs").resolve("ui-probe.log"), null, false, 200, null);
        ProcessRunner.Result r = ctx.runner().run(req);

        JsonNode j = lastJson(r.out());
        if (j == null) {
            if (r.notStarted()) {
                return Outcome.fail("java could not start the UI jar: " + oneLine(r.startError()));
            }
            if (r.timedOut()) {
                return Outcome.fail("the UI jar's --probe did not finish within " + TIMEOUT.toMinutes() + " minutes and was stopped");
            }
            return Outcome.fail("the UI jar's --probe ended with exit code " + r.exitCode() + " and printed no JSON: "
                    + oneLine(lastLine(r.err().isBlank() ? r.out() : r.err())));
        }
        return j.path("ok").asBoolean(false) ? pass(j, model) : fail(j, model);
    }

    // ---- the evidence ----

    private static Outcome pass(JsonNode j, boolean model) {
        JsonNode eng = j.path("engine");
        StringBuilder b = new StringBuilder();
        b.append("the UI jar's ").append(j.path("sdk").asText("?")).append(" SDK started CLI ")
                .append(eng.path("version").asText("?")).append(" (protocol ").append(eng.path("protocol").asText("?"))
                .append(", signed in as ").append(eng.path("authType").asText("?")).append(")");
        b.append(", found the tier models in models(), and loaded ").append(j.path("session").path("agent").asText("the griller"))
                .append(" once from ").append(j.path("session").path("pluginFolders").asInt()).append(" plugin folder(s), with no clash");
        if (model) {
            JsonNode call = j.path("modelCall");
            b.append("; one prompt (1 premium request) ended ").append(call.path("outcome").asText("?"))
                    .append(" and assistant.usage named ").append(call.path("tierModel").asText("the tier model"));
        } else {
            b.append("; no prompt was sent (no --allow-model-calls)");
        }
        b.append(". CLI found by ").append(j.path("cli").path("foundBy").asText("?")).append(". Nothing was set.");
        List<String> warnings = new ArrayList<>();
        j.path("cli").path("warnings").forEach(w -> warnings.add(oneLine(w.asText())));
        if (!warnings.isEmpty()) {
            b.append(" The UI would show a banner: ").append(String.join(" ", warnings));
        }
        return Outcome.pass(b.toString());
    }

    private static Outcome fail(JsonNode j, boolean model) {
        List<String> parts = new ArrayList<>();
        JsonNode f = j.path("failure");
        if (f.isObject()) {
            String kind = f.path("kind").asText("?");
            parts.add("step " + f.path("step").asText("?") + " failed (" + kind + "): " + oneLine(f.path("message").asText("")));
            if ("PROTOCOL".equals(kind) || "NOT_FOUND".equals(kind) || "MIRROR_NEEDS_CURRENT".equals(kind)
                    || "START_FAILED".equals(kind)) {
                parts.add("Check ui.sdk (check 1 writes it) and ui.runtime.source in platform.yaml or platform.local.yaml");
            }
        }
        j.path("problems").forEach(p -> parts.add(oneLine(p.asText())));
        if (parts.isEmpty()) {
            parts.add("the UI jar reported a failure and said nothing more");
        }
        JsonNode eng = j.path("engine");
        String reached = eng.isObject() ? " [engine " + eng.path("version").asText("?") + ", protocol " + eng.path("protocol").asText("?")
                + ", signed in " + eng.path("authenticated").asText("?") + "]" : "";
        String text = String.join(". ", parts) + "." + reached + (model ? "" : " (no prompt was sent)");
        if (j.path("session").path("clash").asBoolean(false)) {
            // O-59 / review M8: the fallback is to pass no plugin folders and rely on the installed plugin. The UI reads
            // this key (FP3); it takes effect at the next run, so the check still fails this time.
            return Outcome.fail(text + " Recorded ui.runtime.pluginFolders: none in platform.local.yaml, so the UI relies on the installed"
                    + " plugin; run the probe again to confirm.", Outcome.setting(PLUGIN_FOLDERS_KEY, "none"));
        }
        return Outcome.fail(text);
    }

    // ---- reading the output ----

    /** The last line that parses as a JSON object: the probe prints exactly one, but a JVM may print a notice before it. */
    static JsonNode lastJson(String out) {
        if (out == null) {
            return null;
        }
        String[] lines = out.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].strip();
            if (l.startsWith("{") && l.endsWith("}")) {
                try {
                    JsonNode n = Json.parse(l);
                    if (n.isObject() && n.has("ok")) {
                        return n;
                    }
                } catch (RuntimeException e) {
                    // not it: look further up
                }
            }
        }
        return null;
    }

    private static String lastLine(String s) {
        if (s == null || s.isBlank()) {
            return "no output";
        }
        String[] lines = s.strip().split("\\R");
        return lines[lines.length - 1].strip();
    }

    private static String oneLine(String s) {
        if (s == null) {
            return "";
        }
        String t = s.lines().map(String::strip).filter(x -> !x.isEmpty()).findFirst().orElse("");
        return t.length() > 400 ? t.substring(0, 400) + "..." : t;
    }
}
