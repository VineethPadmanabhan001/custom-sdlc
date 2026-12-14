package aisdlc.ui.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineStatus;
import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.UserHome;
import aisdlc.ui.BrowserOpener;
import aisdlc.ui.InstanceFile;
import aisdlc.ui.UiLauncher;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Slice 1c section 14.5 (WP37): the UI jar's {@code --probe} mode on the fake engine. It prints one JSON object for a pass,
 * a protocol failure, no sign-in and an agent clash; it starts no server; it sends no prompt without
 * {@code --allow-model-calls}.
 */
class UiProbeTest {

    private static final Path REAL_PLATFORM = Path.of("..", "platform").toAbsolutePath().normalize();
    private static final String GRILLER = "aisdlc:griller";
    private static final String TIER_MODEL = "claude-sonnet-5.5";

    @TempDir
    Path dir;

    private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    private Path home() {
        return dir.resolve("user-home");
    }

    /** A user home with install.json naming one rendered plugin folder, and a platform home with the real platform.yaml. */
    private void install() throws IOException {
        Path platform = Files.createDirectories(dir.resolve("platform"));
        Files.copy(REAL_PLATFORM.resolve("platform.yaml"), platform.resolve("platform.yaml"));
        Files.copy(REAL_PLATFORM.resolve("compatibility.yaml"), platform.resolve("compatibility.yaml"));
        Path plugin = Files.createDirectories(home().resolve("plugins").resolve("aisdlc"));
        InstallInfo info = new InstallInfo();
        info.version = "0.1.0";
        info.platformHome = platform.toString();
        InstallInfo.Plugin p = new InstallInfo.Plugin();
        p.name = "aisdlc";
        p.folder = plugin.toString();
        p.mode = InstallInfo.MODE_INSTALLED;
        info.putPlugin(p);
        info.write(home().resolve("install.json"));
    }

    private FakeCopilotEngine engine() {
        return new FakeCopilotEngine()
                .models(TIER_MODEL, "claude-opus-5.5", "gpt-5")
                .agent(GRILLER, turn -> turn.usage(TIER_MODEL, 120, 4).message("OK"));
    }

    private UiLauncher launcher(FakeCopilotEngine fake) {
        Map<String, String> env = new HashMap<>();
        env.put(UserHome.ENV_USER_HOME, home().toString());
        env.put(Locations.ENV_HOME, dir.resolve("platform").toString());
        return new UiLauncher(env::get, dir.resolve("scratch"), Clock.system(), BrowserOpener.system(),
                new PrintStream(outBytes, true, StandardCharsets.UTF_8), new PrintStream(errBytes, true, StandardCharsets.UTF_8),
                InstanceFile.Liveness.system(), ctx -> { })
                .withProbeEngines((settings, install, tested) -> new UiProbe.Found(fake, "install.json", "1.0.96", List.of()));
    }

    private UiLauncher.Exited probe(FakeCopilotEngine fake, String... args) throws IOException {
        Files.createDirectories(dir.resolve("scratch"));
        String[] all = new String[args.length + 1];
        all[0] = "--probe";
        System.arraycopy(args, 0, all, 1, args.length);
        UiLauncher.Outcome o = launcher(fake).launch(all);
        assertThat(o).as("a probe starts no server").isInstanceOf(UiLauncher.Exited.class);
        return (UiLauncher.Exited) o;
    }

    private JsonNode json() {
        String text = outBytes.toString(StandardCharsets.UTF_8);
        assertThat(text.stripTrailing().lines().count()).as("exactly one JSON line on the console: " + text).isEqualTo(1);
        return Json.parse(text);
    }

    // ---- the four outcomes ----

    @Test
    void aPassPrintsTheJsonAndSendsNoPrompt() throws IOException {
        install();
        FakeCopilotEngine fake = engine();

        UiLauncher.Exited exit = probe(fake);

        JsonNode j = json();
        assertThat(exit.code()).isZero();
        assertThat(j.path("schema").asInt()).isEqualTo(1);
        assertThat(j.path("ok").asBoolean()).isTrue();
        assertThat(j.path("sdk").asText()).isEqualTo("legacy");
        assertThat(j.path("source").asText()).isEqualTo("cli");
        assertThat(j.path("modelCalls").asBoolean()).isFalse();
        assertThat(j.path("cli").path("foundBy").asText()).isEqualTo("install.json");
        assertThat(j.path("cli").path("version").asText()).isEqualTo("1.0.96");
        assertThat(j.path("engine").path("version").asText()).isEqualTo("1.0.96");
        assertThat(j.path("engine").path("protocol").asInt()).isEqualTo(3);
        assertThat(j.path("engine").path("authenticated").asBoolean()).isTrue();
        assertThat(j.path("engine").path("authType").asText()).isEqualTo("user");
        assertThat(j.path("models").path("count").asInt()).isEqualTo(3);
        assertThat(j.path("models").path("tiers").get(0).asText()).isEqualTo(TIER_MODEL);
        assertThat(j.path("models").path("missing")).isEmpty();
        assertThat(j.path("session").path("agent").asText()).isEqualTo(GRILLER);
        assertThat(j.path("session").path("model").asText()).isEqualTo(TIER_MODEL);
        assertThat(j.path("session").path("pluginFolders").asInt()).isEqualTo(1);
        assertThat(j.path("session").path("agents").get(0).asText()).isEqualTo(GRILLER);
        assertThat(j.path("session").path("clash").asBoolean()).isFalse();
        assertThat(j.path("modelCall").path("ran").asBoolean()).isFalse();
        assertThat(j.has("failure")).isFalse();
        assertThat(j.path("problems")).isEmpty();
        // the session was opened with the plugin folder and the griller, and closed; no prompt; the engine stopped
        assertThat(fake.sessions()).hasSize(1);
        FakeCopilotEngine.Session s = fake.lastSession();
        assertThat(s.prompts()).isEmpty();
        assertThat(s.isClosed()).isTrue();
        assertThat(fake.isClosed()).isTrue();
        assertThat(errBytes.size()).isZero();
        // it sets nothing, and it starts no server
        assertThat(home().resolve("platform.local.yaml")).doesNotExist();
        assertThat(home().resolve("ui").resolve("instance.json")).doesNotExist();
    }

    @Test
    void theSessionIsOpenedWithThePluginFolderTheGrillerAndTheTierModelAndAGateThatDeniesEverything() throws IOException {
        install();
        FakeCopilotEngine fake = engine();

        probe(fake);

        var spec = fake.lastSession().spec();
        assertThat(spec.agent()).isEqualTo(GRILLER);
        assertThat(spec.model()).isEqualTo(TIER_MODEL);
        assertThat(spec.pluginDirs()).containsExactly(home().resolve("plugins").resolve("aisdlc").toAbsolutePath().normalize());
        assertThat(spec.workingDirectory()).isEqualTo(dir.resolve("scratch").toAbsolutePath().normalize());
        assertThat(spec.toolGate().decide(new aisdlc.copilot.ToolCall("s", null, "bash", Json.parse("{}"), "."))
                .denied()).isTrue();
        assertThat(spec.permissionGate().ask(new aisdlc.copilot.PermissionAsk("r", "s", null, "shell", "bash", "ls", null, null,
                null, Json.parse("{}"))).toCompletableFuture().join().allowed()).isFalse();
    }

    @Test
    void withAllowModelCallsOnePromptGoesToTheGrillerAndTheUsageNamesTheTierModel() throws IOException {
        install();
        FakeCopilotEngine fake = engine();

        UiLauncher.Exited exit = probe(fake, "--allow-model-calls");

        JsonNode j = json();
        assertThat(exit.code()).isZero();
        assertThat(j.path("ok").asBoolean()).as(j.toString()).isTrue();
        assertThat(j.path("modelCalls").asBoolean()).isTrue();
        assertThat(j.path("modelCall").path("ran").asBoolean()).isTrue();
        assertThat(j.path("modelCall").path("outcome").asText()).isEqualTo("IDLE");
        assertThat(j.path("modelCall").path("usageModels").get(0).asText()).isEqualTo(TIER_MODEL);
        assertThat(j.path("modelCall").path("namesTierModel").asBoolean()).isTrue();
        assertThat(fake.lastSession().prompts()).containsExactly("Reply with OK");
    }

    @Test
    void aUsageEventThatNamesAnotherModelIsAProblem() throws IOException {
        install();
        FakeCopilotEngine fake = new FakeCopilotEngine().models(TIER_MODEL)
                .agent(GRILLER, turn -> turn.usage("gpt-5", 10, 1).message("OK"));

        UiLauncher.Exited exit = probe(fake, "--allow-model-calls");

        JsonNode j = json();
        assertThat(exit.code()).isEqualTo(1);
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("modelCall").path("namesTierModel").asBoolean()).isFalse();
        assertThat(j.path("problems").get(0).asText()).contains("gpt-5").contains(TIER_MODEL);
    }

    @Test
    void noUsageEventIsAProblemToo() throws IOException {
        install();
        FakeCopilotEngine fake = new FakeCopilotEngine().models(TIER_MODEL).agent(GRILLER, turn -> turn.message("OK"));

        probe(fake, "--allow-model-calls");

        JsonNode j = json();
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("problems").get(0).asText()).contains("no assistant.usage");
    }

    @Test
    void aProtocolFailureNamesTheStepAndKindAndTheFix() throws IOException {
        install();
        FakeCopilotEngine fake = engine().failStart(EngineException.Kind.PROTOCOL);

        UiLauncher.Exited exit = probe(fake);

        JsonNode j = json();
        assertThat(exit.code()).isEqualTo(1);
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("failure").path("step").asText()).isEqualTo("start");
        assertThat(j.path("failure").path("kind").asText()).isEqualTo("PROTOCOL");
        assertThat(j.path("failure").path("message").asText()).contains("protocols").contains("aisdlc doctor --probe");
        assertThat(j.has("engine")).as("nothing was read after the failed start").isFalse();
        assertThat(fake.sessions()).isEmpty();
        assertThat(fake.isClosed()).isTrue();
    }

    @Test
    void noSignInIsReportedWhetherTheStartRefusesOrTheStatusSaysSo() throws IOException {
        install();
        FakeCopilotEngine refuses = engine().failStart(EngineException.Kind.NOT_SIGNED_IN);

        probe(refuses);

        JsonNode j = json();
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("failure").path("kind").asText()).isEqualTo("NOT_SIGNED_IN");
        assertThat(j.path("failure").path("message").asText()).contains("copilot login");

        outBytes.reset();
        FakeCopilotEngine statusOnly = engine().status(new EngineStatus("fake", "1.0.96", 3, false, null));

        probe(statusOnly);

        JsonNode k = json();
        assertThat(k.path("ok").asBoolean()).isFalse();
        assertThat(k.path("engine").path("authenticated").asBoolean()).isFalse();
        assertThat(k.path("failure").path("kind").asText()).isEqualTo("NOT_SIGNED_IN");
        assertThat(statusOnly.sessions()).isEmpty();
    }

    @Test
    void aSecondGrillerFromAnInstalledCopyIsReportedAsAClash() throws IOException {
        install();
        FakeCopilotEngine fake = engine().listAgents(GRILLER, "aisdlc:planner", GRILLER);

        UiLauncher.Exited exit = probe(fake);

        JsonNode j = json();
        assertThat(exit.code()).isEqualTo(1);
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("session").path("clash").asBoolean()).isTrue();
        assertThat(j.path("session").path("grillerCount").asInt()).isEqualTo(2);
        assertThat(j.path("problems").get(0).asText()).contains(GRILLER).contains("clash")
                .contains("ui.runtime.pluginFolders: none");
        assertThat(j.has("failure")).isFalse();
    }

    /** Review fix M8: with the O-59 fallback set, the session passes no plugin folder and the installed griller is used. */
    @Test
    void pluginFoldersNoneOpensTheSessionWithNoPluginFolder() throws IOException {
        install();
        Files.writeString(home().resolve("platform.local.yaml"), "ui:\n  runtime:\n    pluginFolders: none\n");
        FakeCopilotEngine fake = engine();

        UiLauncher.Exited exit = probe(fake);

        JsonNode j = json();
        assertThat(exit.code()).as(j.toString()).isZero();
        assertThat(fake.lastSession().spec().pluginDirs()).isEmpty();
        assertThat(fake.lastSession().spec().agent()).isEqualTo(GRILLER);
        assertThat(j.path("session").path("pluginFolders").asInt()).isZero();
        assertThat(j.path("session").path("pluginFolderSetting").asText()).isEqualTo("none");
        assertThat(j.path("session").path("clash").asBoolean()).isFalse();
    }

    @Test
    void anAgentTheEngineDoesNotLoadIsAFailureOfTheSessionStep() throws IOException {
        install();
        FakeCopilotEngine fake = new FakeCopilotEngine().models(TIER_MODEL).agent("aisdlc:planner", turn -> { });

        probe(fake);

        JsonNode j = json();
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("failure").path("step").asText()).isEqualTo("session");
        assertThat(j.path("failure").path("kind").asText()).isEqualTo("AGENT_NOT_FOUND");
    }

    @Test
    void aMissingTierModelIsAProblemAndTheProbeGoesOn() throws IOException {
        install();
        FakeCopilotEngine fake = new FakeCopilotEngine().models("gpt-5").agent(GRILLER, turn -> { });

        probe(fake);

        JsonNode j = json();
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("models").path("missing").get(0).asText()).isEqualTo(TIER_MODEL);
        assertThat(j.path("session").path("clash").asBoolean()).isFalse();
        assertThat(j.path("problems").get(0).asText()).contains(TIER_MODEL);
    }

    @Test
    void noCliIsAFailureOfTheLocateStep() throws IOException {
        install();
        Files.createDirectories(dir.resolve("scratch"));
        Map<String, String> env = new HashMap<>();
        env.put(UserHome.ENV_USER_HOME, home().toString());
        env.put(Locations.ENV_HOME, dir.resolve("platform").toString());
        UiLauncher l = new UiLauncher(env::get, dir.resolve("scratch"), Clock.system(), BrowserOpener.system(),
                new PrintStream(outBytes, true, StandardCharsets.UTF_8), new PrintStream(errBytes, true, StandardCharsets.UTF_8),
                InstanceFile.Liveness.system(), ctx -> { })
                .withProbeEngines((s, i, t) -> {
                    throw new EngineException(EngineException.Kind.NOT_FOUND, "the Copilot CLI was not found: install the Copilot CLI"
                            + " or set `ui.runtime.cliPath`.");
                });

        UiLauncher.Outcome o = l.launch(new String[] {"--probe"});

        assertThat(((UiLauncher.Exited) o).code()).isEqualTo(1);
        JsonNode j = json();
        assertThat(j.path("failure").path("step").asText()).isEqualTo("locate");
        assertThat(j.path("failure").path("kind").asText()).isEqualTo("NOT_FOUND");
    }

    @Test
    void theJsonHoldsNoPathOfThisMachine() throws IOException {
        install();

        probe(engine(), "--allow-model-calls");

        String text = outBytes.toString(StandardCharsets.UTF_8);
        assertThat(text).doesNotContain(dir.toString()).doesNotContain(dir.getFileName().toString())
                .doesNotContain(System.getProperty("user.name") == null || System.getProperty("user.name").length() < 4
                        ? "no-such-name" : System.getProperty("user.name"));
    }

    // ---- the arguments ----

    @Test
    void theProbeArguments() {
        UiLauncher.Options o = UiLauncher.Options.parse(new String[] {"--probe", "--allow-model-calls"});
        assertThat(o.probe()).isTrue();
        assertThat(o.allowModelCalls()).isTrue();
        assertThat(o.checkLoaderPath()).isFalse();
        assertThat(UiLauncher.Options.parse(new String[] {"--probe"}).allowModelCalls()).isFalse();
        assertThat(UiLauncher.Options.parse(new String[] {"--check-loader-path"}).checkLoaderPath()).isTrue();
        assertThat(UiLauncher.Options.parse(new String[0]))
                .isEqualTo(new UiLauncher.Options(null, null, false, false, false, false, false, false));
    }

    @Test
    void theHeadlessModesRefuseWhatBelongsToTheWebUi() {
        for (String[] args : List.of(new String[] {"--allow-model-calls"}, new String[] {"--probe", "--check-loader-path"},
                new String[] {"--probe", "--port", "0"}, new String[] {"--probe", "--no-browser"},
                new String[] {"--check-loader-path", "--repo", "x"}, new String[] {"--probe=yes"})) {
            assertThatThrownBy(() -> UiLauncher.Options.parse(args)).as(String.join(" ", args))
                    .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(AisdlcException.USAGE));
        }
    }
}
