package aisdlc.ui.probe;

import aisdlc.copilot.AgentSession;
import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineFactory;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.EngineLocator;
import aisdlc.copilot.EngineStatus;
import aisdlc.copilot.PermissionReply;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolDecision;
import aisdlc.copilot.TurnResult;
import aisdlc.core.Config;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.runner.SessionSpecs;
import aisdlc.ui.UiSettings;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * {@code aisdlc-ui --probe [--allow-model-calls]} (slice 1c, section 14.5): what {@code aisdlc doctor --probe} check 9
 * runs headless. It starts no web server and no Spring context, and it sets nothing: it prints one JSON object.
 *
 * <p>Without model calls it:
 * <ol>
 *   <li>locates the CLI and makes the engine for {@code ui.sdk} ({@code locate});</li>
 *   <li>starts the engine, which checks the protocol, and reads its status: version, protocol, sign-in and its type
 *       ({@code start}, {@code status});</li>
 *   <li>reads {@code models()}, and checks that the tier models are there ({@code models});</li>
 *   <li>opens a session with the rendered plugin folders of {@code install.json} (none with
 *       {@code ui.runtime.pluginFolders: none}, M8) and the griller selected, reads the agents
 *       the engine loaded, and closes it ({@code session}). No prompt is sent. A second {@code aisdlc:griller}, from an
 *       installed copy of the plugin, is a clash (O-59).</li>
 * </ol>
 * With {@code --allow-model-calls} it also sends one prompt, {@value #PROMPT}, to that session ({@code modelCall}). That
 * costs one premium request. It checks that an {@code assistant.usage} event names the griller's tier model (L4).
 *
 * <p>The session's tool gate denies every call and its permission gate rejects every request, so nothing the model does
 * can touch the machine. The JSON holds fixed phrases, numbers and the engine's own messages, and no paths of this
 * machine except in those messages; the caller redacts host and user names.
 *
 * <p>JSON shape ({@code schema} 1): {@code ok}, {@code sdk}, {@code source}, {@code modelCalls}, {@code cli}
 * ({@code foundBy}, {@code version}, {@code warnings}), {@code engine} ({@code version}, {@code protocol},
 * {@code authenticated}, {@code authType}), {@code models} ({@code count}, {@code tiers}, {@code missing}),
 * {@code session} ({@code agent}, {@code model}, {@code pluginFolders}, {@code pluginFolderSetting}, {@code agents},
 * {@code grillerCount},
 * {@code clash}), {@code modelCall} ({@code ran}, and when it ran: {@code outcome}, {@code usageModels},
 * {@code tierModel}, {@code namesTierModel}), {@code failure} ({@code step}, {@code kind}, {@code message}; only when a
 * step could not go on) and {@code problems} (what else makes {@code ok} false).
 */
public final class UiProbe {

    public static final int SCHEMA = 1;
    /** The one prompt of {@code --allow-model-calls}. */
    public static final String PROMPT = "Reply with OK";
    public static final String AGENT = "griller";
    /** How long the one prompt may take. The whole probe is allowed 5 minutes by its caller. */
    public static final Duration TURN_TIMEOUT = Duration.ofMinutes(2);

    /** What the locator and the factory found. */
    public record Found(CopilotEngine engine, String foundBy, String cliVersion, List<String> warnings) {

        public Found {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }

    /** Makes the engine; the real one locates the CLI and picks the adapter. Tests pass the fake engine. */
    @FunctionalInterface
    public interface EngineSource {
        Found find(UiSettings settings, InstallInfo install, List<String> testedCliVersions);
    }

    /** The real source: {@link EngineLocator} (5.2), then {@link EngineFactory} for {@code ui.sdk} (5.1). */
    public static EngineSource system() {
        return (s, install, tested) -> {
            EngineLocator.Located found = EngineLocator.system().locate(
                    new EngineLocator.Settings(s.sdk(), s.runtimeSource(), s.cliPath(), s.runtimeMode()), install, tested);
            return new Found(EngineFactory.create(s.sdk(), found.connection()), found.foundBy(), found.cliVersion(),
                    found.warnings());
        };
    }

    /**
     * What a probe needs.
     *
     * @param settings        the {@code ui.*} settings (not validated: a bad pair is reported as the engine's failure)
     * @param config          the platform-level configuration, for the tier models and the excluded tools
     * @param install         {@code install.json}, or null
     * @param testedCliVersions {@code compatibility.yaml}'s {@code copilotCli}
     * @param workDir         the session's working directory
     * @param allowModelCalls send the one prompt
     */
    public record Params(UiSettings settings, Config config, InstallInfo install, List<String> testedCliVersions,
                         Path workDir, boolean allowModelCalls) { }

    /** The outcome: {@code ok}, and the JSON object to print. */
    public record Result(boolean ok, Map<String, Object> json) {

        /** The JSON on one line. */
        public String text() {
            return Json.compact(json);
        }
    }

    private final EngineSource source;

    public UiProbe(EngineSource source) {
        this.source = source;
    }

    /** The parameters from the same places the UI reads: the platform files, {@code install.json}, the platform home. */
    public static Params load(Locations locations, InstallInfo install, Path workDir, boolean allowModelCalls) {
        Locations platformOnly = Locations.of(locations.platformHome(), null, locations.userHome());
        Path noRepo = locations.userHome() != null ? locations.userHome().resolve("ui")
                : Path.of(System.getProperty("java.io.tmpdir"), "aisdlc-ui-no-repo");
        Config config = Config.load(noRepo, platformOnly);
        Path platformHome = locations.platformHome();
        List<String> tested = platformHome == null ? List.of()
                : EngineLocator.testedCliVersions(platformHome.resolve("compatibility.yaml"));
        return new Params(UiSettings.of(config), config, install, tested, workDir, allowModelCalls);
    }

    /** Runs the probe. Never throws: a failure is in the JSON. */
    public Result run(Params p) {
        Map<String, Object> root = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        UiSettings s = p.settings();
        root.put("sdk", s.sdk());
        root.put("source", s.runtimeSource());
        root.put("modelCalls", p.allowModelCalls());
        Map<String, Object> failure = null;
        CopilotEngine engine = null;
        AgentSession session = null;
        String step = "locate";
        try {
            // 1. locate the CLI, make the engine
            Found found = source.find(s, p.install(), p.testedCliVersions());
            engine = found.engine();
            Map<String, Object> cli = new LinkedHashMap<>();
            cli.put("foundBy", found.foundBy());
            cli.put("version", found.cliVersion());
            cli.put("warnings", found.warnings());
            root.put("cli", cli);

            // 2. start (the SDK checks the protocol), then status and sign-in
            step = "start";
            EngineStatus started = engine.start();
            step = "status";
            EngineStatus status = engine.status();
            EngineStatus shown = status != null ? status : started;
            Map<String, Object> eng = new LinkedHashMap<>();
            eng.put("version", shown.engineVersion());
            eng.put("protocol", shown.protocol());
            eng.put("authenticated", shown.authenticated());
            eng.put("authType", shown.authType());
            root.put("engine", eng);
            if (!shown.authenticated()) {
                throw new EngineException(EngineException.Kind.NOT_SIGNED_IN,
                        "the Copilot CLI is not signed in: run `copilot login` once in a terminal");
            }

            // 3. the tier models
            step = "models";
            List<String> offered = engine.models();
            Set<String> tiers = tierModels(p.config());
            List<String> missing = new ArrayList<>();
            for (String t : tiers) {
                if (offered == null || !offered.contains(t)) {
                    missing.add(t);
                }
            }
            Map<String, Object> models = new LinkedHashMap<>();
            models.put("count", offered == null ? 0 : offered.size());
            models.put("tiers", List.copyOf(tiers));
            models.put("missing", missing);
            root.put("models", models);
            if (!missing.isEmpty()) {
                problems.add("the engine does not offer the tier model(s) " + String.join(", ", missing)
                        + ": set models.tiers in platform.yaml to models it lists");
            }

            // 4. a session with the plugin folders and the griller; no prompt unless allowed
            step = "session";
            String agent = SessionSpecs.qualified(AGENT);
            String model = griller(p.config());
            List<Path> plugins = SessionSpecs.pluginFolders(p.install(), s.pluginFolders());
            List<String> usageModels = new CopyOnWriteArrayList<>();
            EngineListener listener = (sessionId, event) -> collectUsage(event, usageModels);
            SessionSpec spec = new SessionSpec(p.workDir(), agent, model, plugins, List.of(), List.of(), List.of(), List.of(),
                    excluded(p.config()), s.disabledMcpServers(), SessionSpec.CLIENT_NAME,
                    call -> ToolDecision.deny("aisdlc-ui --probe: a probe session uses no tool"),
                    ask -> CompletableFuture.completedFuture(PermissionReply.reject("aisdlc-ui --probe: a probe session asks for nothing")));
            session = engine.open(spec, listener);
            List<String> agents = session.agents();
            int grillerCount = (int) agents.stream().filter(a -> sameAgent(a, agent)).count();
            Map<String, Object> ses = new LinkedHashMap<>();
            ses.put("agent", agent);
            ses.put("model", model);
            ses.put("pluginFolders", plugins.size());
            ses.put("pluginFolderSetting", s.pluginFolders());
            ses.put("agents", agents);
            ses.put("grillerCount", grillerCount);
            ses.put("clash", grillerCount > 1);
            root.put("session", ses);
            boolean none = SessionSpecs.passesNoFolders(s.pluginFolders());
            if (grillerCount > 1) {
                problems.add(agent + " is loaded " + grillerCount + " times: the plugin folders clash with an installed copy of"
                        + " the aisdlc plugin (O-59). Uninstall the copy, or set " + SessionSpecs.PLUGIN_FOLDERS_KEY
                        + ": none to pass no plugin folders and rely on the install");
            } else if (grillerCount == 0) {
                problems.add(agent + " is not among the agents the engine loaded" + (none ? "; "
                        + SessionSpecs.PLUGIN_FOLDERS_KEY + " is none, so it must come from the plugin installed in the"
                        + " Copilot CLI: install it, or set " + SessionSpecs.PLUGIN_FOLDERS_KEY + ": install" : ""));
            }

            // 5. one prompt, only with --allow-model-calls
            Map<String, Object> call = new LinkedHashMap<>();
            call.put("ran", false);
            root.put("modelCall", call);
            if (p.allowModelCalls()) {
                step = "modelCall";
                call.put("ran", true);
                TurnResult turn = session.send(PROMPT, TURN_TIMEOUT);
                call.put("outcome", turn.outcome().name());
                call.put("usageModels", List.copyOf(usageModels));
                call.put("tierModel", model);
                boolean names = model != null && usageModels.stream().anyMatch(m -> m.equalsIgnoreCase(model));
                call.put("namesTierModel", names);
                if (turn.outcome() != TurnResult.Outcome.IDLE) {
                    problems.add("the prompt did not complete: " + turn.outcome() + ": " + oneLine(turn.error()));
                } else if (usageModels.isEmpty()) {
                    problems.add("no assistant.usage event came with the answer, so the model used is unknown (L4)");
                } else if (model != null && !names) {
                    problems.add("assistant.usage names " + String.join(", ", new LinkedHashSet<>(usageModels))
                            + ", not the griller's tier model " + model + " (L4)");
                }
            }
        } catch (EngineException e) {
            failure = failure(step, e.kind().name(), e.getMessage());
        } catch (RuntimeException | LinkageError e) {
            failure = failure(step, "ERROR", e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        } finally {
            close(session, engine);
        }
        if (failure != null) {
            root.put("failure", failure);
        }
        root.put("problems", problems);
        boolean ok = failure == null && problems.isEmpty();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema", SCHEMA);
        out.put("ok", ok);
        out.putAll(root);
        return new Result(ok, out);
    }

    /** A probe that could not even read its settings. */
    public static Result settingsFailure(String message) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("schema", SCHEMA);
        json.put("ok", false);
        json.put("failure", failure("settings", "SETTINGS", message));
        json.put("problems", List.of());
        return new Result(false, json);
    }

    // ---- parts ----

    private static Map<String, Object> failure(String step, String kind, String message) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("step", step);
        f.put("kind", kind);
        f.put("message", oneLine(message));
        return f;
    }

    private static void close(AgentSession session, CopilotEngine engine) {
        try {
            if (session != null) {
                session.close();
            }
        } catch (RuntimeException e) {
            // the probe has its answer; a session that will not close changes nothing
        }
        try {
            if (engine != null) {
                engine.close();
            }
        } catch (RuntimeException e) {
            // as above
        }
    }

    private static void collectUsage(JsonNode event, List<String> into) {
        if (event != null && "assistant.usage".equals(event.path("type").asText())) {
            String m = event.path("data").path("model").asText("");
            if (!m.isBlank()) {
                into.add(m.strip());
            }
        }
    }

    /** The values of {@code models.tiers}: the models the platform maps its tiers to. */
    static Set<String> tierModels(Config config) {
        Set<String> out = new LinkedHashSet<>();
        if (config != null) {
            for (Object v : config.getMap("models.tiers").values()) {
                if (v != null && !String.valueOf(v).isBlank()) {
                    out.add(String.valueOf(v).strip());
                }
            }
        }
        return out;
    }

    /** The griller's model: its tier ({@code models.agents.griller}), then that tier's model; null when not configured. */
    static String griller(Config config) {
        if (config == null) {
            return null;
        }
        String tier = config.getString("models.agents." + AGENT);
        if (tier == null || tier.isBlank()) {
            return null;
        }
        String model = config.getString("models.tiers." + tier.strip());
        return model == null || model.isBlank() ? null : model.strip();
    }

    private static List<String> excluded(Config config) {
        return config == null ? List.of() : config.getStringList("guards.webTools");
    }

    /** The engine names a plugin's agent {@code aisdlc:griller}; an engine that gives the plain name still counts. */
    private static boolean sameAgent(String listed, String qualified) {
        if (listed == null) {
            return false;
        }
        String l = listed.strip().toLowerCase(Locale.ROOT);
        return l.equals(qualified.toLowerCase(Locale.ROOT));
    }

    private static String oneLine(String s) {
        if (s == null || s.isBlank()) {
            return "";
        }
        return s.lines().map(String::strip).filter(x -> !x.isEmpty()).findFirst().orElse("");
    }
}
