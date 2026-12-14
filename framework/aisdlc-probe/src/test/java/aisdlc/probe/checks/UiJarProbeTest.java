package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.probe.Fx;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeRunner;
import aisdlc.probe.Status;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Check 9 (1c spec 14.5, WP37): it starts the UI jar's {@code --probe} through the process runner (5 minutes) and turns
 * the one JSON object into a result. The fake runner returns the JSON the UI jar prints for a pass, a protocol failure, no
 * sign-in and an agent clash (the shapes of {@code aisdlc.ui.probe.UiProbeTest}). It sets nothing.
 */
class UiJarProbeTest {

    private static final String LEAK = "user " + Fx.USER + " on " + Fx.HOST + " in " + "C:\\Users\\" + Fx.USER + "\\.copilot at https://"
            + Fx.MIRROR_HOST + "/x of " + Fx.COMPANY;

    // ---- what the UI jar prints (kept in step with UiProbe's JSON, schema 1) ----

    private static Map<String, Object> pass(boolean modelCall) {
        Map<String, Object> j = new LinkedHashMap<>();
        j.put("schema", 1);
        j.put("ok", true);
        j.put("sdk", "legacy");
        j.put("source", "cli");
        j.put("modelCalls", modelCall);
        j.put("cli", Map.of("foundBy", "install.json", "version", "1.0.96", "warnings", List.of()));
        j.put("engine", Map.of("version", "1.0.96", "protocol", 3, "authenticated", true, "authType", "user"));
        j.put("models", Map.of("count", 16, "tiers", List.of("claude-sonnet-5.5"), "missing", List.of()));
        j.put("session", Map.of("agent", "aisdlc:griller", "model", "claude-sonnet-5.5", "pluginFolders", 2,
                "agents", List.of("aisdlc:griller", "aisdlc:planner"), "grillerCount", 1, "clash", false));
        j.put("modelCall", modelCall
                ? Map.of("ran", true, "outcome", "IDLE", "usageModels", List.of("claude-sonnet-5.5"), "tierModel", "claude-sonnet-5.5",
                "namesTierModel", true)
                : Map.of("ran", false));
        j.put("problems", List.of());
        return j;
    }

    private static Map<String, Object> failure(String step, String kind, String message) {
        Map<String, Object> j = new LinkedHashMap<>();
        j.put("schema", 1);
        j.put("ok", false);
        j.put("sdk", "legacy");
        j.put("source", "cli");
        j.put("modelCalls", false);
        j.put("failure", Map.of("step", step, "kind", kind, "message", message));
        j.put("problems", List.of());
        return j;
    }

    private static Map<String, Object> clash() {
        Map<String, Object> j = pass(false);
        j.put("ok", false);
        j.put("session", Map.of("agent", "aisdlc:griller", "model", "claude-sonnet-5.5", "pluginFolders", 2,
                "agents", List.of("aisdlc:griller", "aisdlc:griller"), "grillerCount", 2, "clash", true));
        j.put("problems", List.of("aisdlc:griller is loaded 2 times: the plugin folders clash with an installed copy of the aisdlc"
                + " plugin (O-59). Uninstall the copy, or pass no plugin folders and rely on the install"));
        return j;
    }

    private static Fx fx(Path tmp, Map<String, Object> printed, int exit) {
        Fx fx = new Fx(tmp);
        TextFiles.write(fx.userHome().uiJar(), "ui jar\n");
        fx.runner.on(c -> c.contains("--probe"), ProcessRunner.Result.of(exit, Json.compact(printed)));
        return fx;
    }

    private static Outcome run(Fx fx, boolean modelCalls) {
        return new UiJarProbe().run(fx.ctx(fx.options(modelCalls, null)));
    }

    // ---- how it starts the jar ----

    @Test
    void itStartsTheUiJarHeadlessWithTheRuntimeFolderAndTheEnvironmentOfTheCmdWithinFiveMinutes(@TempDir Path tmp) {
        Fx fx = fx(tmp, pass(false), 0);

        run(fx, false);

        assertThat(fx.runner.calls).hasSize(1);
        ProcessRunner.Request req = fx.runner.calls.get(0);
        assertThat(req.command()).containsExactly("java", "-Dloader.path=" + fx.userHome().runtimeDir(), "-jar",
                fx.userHome().uiJar().toString(), "--probe");
        assertThat(req.timeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(req.mergeStderr()).as("stdout stays clean JSON").isFalse();
        assertThat(req.env()).containsEntry("COPILOT_TELEMETRY_DISABLED", "true").containsEntry("COPILOT_AUTO_UPDATE", "false")
                .containsEntry("AISDLC_USER_HOME", fx.userHome().root().toString())
                .containsEntry("AISDLC_HOME", fx.platform.toString());
        assertThat(req.workDir()).isNotEqualTo(fx.work).isDirectory();
        assertThat(req.workDir().toString().replace('\\', '/')).contains("/scratch/ui-probe");
    }

    @Test
    void withAllowModelCallsTheFlagIsPassedOn(@TempDir Path tmp) {
        Fx fx = fx(tmp, pass(true), 0);

        run(fx, true);

        assertThat(fx.runner.calls.get(0).command()).endsWith("--probe", "--allow-model-calls");
    }

    // ---- what it makes of the JSON ----

    @Test
    void aPassIsAPassAndSetsNothing(@TempDir Path tmp) {
        Fx fx = fx(tmp, pass(false), 0);

        Outcome o = run(fx, false);

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("legacy SDK").contains("CLI 1.0.96").contains("protocol 3").contains("signed in as user")
                .contains("aisdlc:griller once from 2 plugin folder(s)").contains("no clash").contains("no prompt was sent")
                .contains("found by install.json");
        assertThat(new UiJarProbe().mayWrite()).containsExactly("ui.runtime.pluginFolders");
    }

    @Test
    void aPassWithTheModelCallNamesTheTierModel(@TempDir Path tmp) {
        Fx fx = fx(tmp, pass(true), 0);

        Outcome o = run(fx, true);

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("one prompt (1 premium request) ended IDLE").contains("assistant.usage named claude-sonnet-5.5");
    }

    @Test
    void aProtocolFailurePointsToUiSdkAndTheRuntimeSource(@TempDir Path tmp) {
        Fx fx = fx(tmp, failure("start", "PROTOCOL", "this UI uses the legacy SDK, which accepts protocols 2 to 3; the CLI reports 4."
                + " Run `aisdlc doctor --probe`."), 1);

        Outcome o = run(fx, false);

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("step start failed (PROTOCOL)").contains("accepts protocols 2 to 3")
                .contains("ui.sdk").contains("ui.runtime.source").contains("no prompt was sent");
    }

    @Test
    void noSignInFails(@TempDir Path tmp) {
        Fx fx = fx(tmp, failure("start", "NOT_SIGNED_IN", "the Copilot CLI is not signed in: run `copilot login` once in a terminal"), 1);

        Outcome o = run(fx, false);

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("NOT_SIGNED_IN").contains("copilot login");
    }

    @Test
    void anAgentClashFails(@TempDir Path tmp) {
        Fx fx = fx(tmp, clash(), 1);

        Outcome o = run(fx, false);

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("aisdlc:griller is loaded 2 times").contains("clash").contains("rely on the install");
    }

    @Test
    void theJsonIsFoundAmongOtherOutputLines(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        TextFiles.write(fx.userHome().uiJar(), "ui jar\n");
        fx.runner.on(c -> c.contains("--probe"), ProcessRunner.Result.of(0,
                "Picked up JAVA_TOOL_OPTIONS: -Xmx512m\n" + Json.compact(pass(false)) + "\n"));

        assertThat(run(fx, false).status()).isEqualTo(Status.PASS);
    }

    // ---- what goes wrong around it ----

    @Test
    void noUiJarFailsAndStartsNothing(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);

        Outcome o = run(fx, false);

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("aisdlc-ui.jar is missing").contains("aisdlc setup");
        assertThat(fx.runner.calls).isEmpty();
    }

    @Test
    void javaThatCannotStartATimeoutAndOutputWithoutJsonAreFailuresWithTheReason(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        TextFiles.write(fx.userHome().uiJar(), "ui jar\n");

        fx.runner.on(c -> c.contains("--probe"), ProcessRunner.Result.notStarted("java is not here"));
        assertThat(run(fx, false).evidence()).contains("java could not start the UI jar").contains("java is not here");

        fx.runner.on(c -> c.contains("--probe"), new ProcessRunner.Result(-1, true, null, 300000, "", "", 0));
        assertThat(run(fx, false).evidence()).contains("did not finish within 5 minutes");

        fx.runner.on(c -> c.contains("--probe"), new ProcessRunner.Result(1, false, null, 100, "", "Error: Unable to access jarfile", 1));
        Outcome noJson = run(fx, false);
        assertThat(noJson.status()).isEqualTo(Status.FAIL);
        assertThat(noJson.evidence()).contains("exit code 1").contains("printed no JSON").contains("Unable to access jarfile");
    }

    @Test
    void check9IsRegisteredAsTheUiModeAndCostsOneRequestOnlyWithTheFlag(@TempDir Path tmp) {
        UiJarProbe p = new UiJarProbe();

        assertThat(p.id()).isEqualTo("9");
        assertThat(p.mode()).isEqualTo(Mode.UI);
        assertThat(p.modelRuns(null)).isEqualTo(1);
        assertThat(Checks.all().stream().filter(x -> x.id().equals("9")).findFirst().orElseThrow()).isInstanceOf(UiJarProbe.class);
    }

    // ---- recorded with no host or user name ----

    @Test
    void theRunnerRecordsCheck9WithNoHostNameOrUserName(@TempDir Path tmp) throws Exception {
        Map<String, Object> printed = failure("start", "START_FAILED", LEAK);
        Fx fx = fx(tmp, printed, 1);
        fx.writeMirror("https://" + Fx.MIRROR_HOST + "/repository/maven-public/"); // the runner learns the company from the mirror

        new ProbeRunner(fx.env(), fx.options(false, null), Checks.all().stream().filter(p -> p.id().equals("9")).toList(),
                fx.routes(), fx.tuning).run();

        String json = Files.readString(fx.runFolder().resolve("results.json"));
        String md = Files.readString(fx.runFolder().resolve("results.md"));
        JsonNode check = Json.parse(json).get("checks").get(0);
        assertThat(check.get("id").asText()).isEqualTo("9");
        assertThat(check.get("mode").asText()).isEqualTo("ui");
        assertThat(check.get("status").asText()).isEqualTo("fail");
        assertThat(check.get("settings")).isEmpty();
        assertThat(check.get("evidence").asText()).contains("START_FAILED");
        for (String text : List.of(json, md, fx.said())) {
            assertThat(text).doesNotContainIgnoringCase(Fx.USER).doesNotContainIgnoringCase(Fx.HOST)
                    .doesNotContainIgnoringCase(Fx.COMPANY).doesNotContainIgnoringCase(Fx.MIRROR_HOST).doesNotContain("https://");
        }
        assertThat(fx.userHome().platformLocalYaml()).as("check 9 sets nothing").doesNotExist();
    }

    @Test
    void theRunnerCountsCheck9InTheModelCallNoteOnlyAsOneRequest(@TempDir Path tmp) {
        Fx fx = fx(tmp, pass(false), 0);

        new ProbeRunner(fx.env(), fx.options(true, null), Checks.all().stream().filter(p -> p.id().equals("9")).toList(), fx.routes(),
                fx.tuning).run();

        assertThat(fx.said()).contains("Model calls are ON (--allow-model-calls): about 1 premium requests").contains("check 9: 1");
    }

    // ---- review M8 (check 9's part): a clash is recorded as the plugin-folder fallback ----

    @Test
    void aClashRecordsThePluginFolderFallbackInTheProbeLayer(@TempDir Path tmp) {
        Fx fx = fx(tmp, clash(), 1);

        Outcome o = run(fx, false);

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).containsExactly(Map.entry("ui.runtime.pluginFolders", "none"));
        assertThat(new UiJarProbe().mayWrite()).containsExactly("ui.runtime.pluginFolders");
        assertThat(o.evidence()).contains("ui.runtime.pluginFolders").contains("run the probe again");
    }

    @Test
    void aPassAndOtherFailuresRecordNoPluginFolderSetting(@TempDir Path tmp) {
        assertThat(run(fx(tmp.resolve("a"), pass(false), 0), false).settings()).isEmpty();
        assertThat(run(fx(tmp.resolve("b"), failure("start", "PROTOCOL", "bad"), 1), false).settings()).isEmpty();
    }
}
