package aisdlc.probe;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.install.ProcessLister;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP25: the runner: modes, the cost line, which settings are written, the files, and what a failing probe does. */
class ProbeRunnerTest {

    /** A probe made for a test. */
    private static Probe probe(String id, Mode mode, Set<String> may, Outcome outcome) {
        return new Probe() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public String title() {
                return "test probe " + id;
            }

            @Override
            public Mode mode() {
                return mode;
            }

            @Override
            public Set<String> mayWrite() {
                return may;
            }

            @Override
            public int modelRuns(ProbeContext ctx) {
                return mode == Mode.MODEL_CALLS ? 2 : 0;
            }

            @Override
            public Outcome run(ProbeContext ctx) {
                return outcome;
            }
        };
    }

    private static JsonNode results(Fx fx) {
        return Json.readTree(fx.runFolder().resolve("results.json"));
    }

    @Test
    void modelCallProbesAreSkippedWithoutTheFlagAndNeverRun(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        boolean[] ran = {false};
        Probe model = new Probe() {
            public String id() { return "2"; }
            public String title() { return "model"; }
            public Mode mode() { return Mode.MODEL_CALLS; }
            public int modelRuns(ProbeContext ctx) { return 3; }
            public Outcome run(ProbeContext ctx) { ran[0] = true; return Outcome.pass("ran"); }
        };

        int exit = fx.runner(List.of(model, probe("5", Mode.AUTO, Set.of(), Outcome.pass("fine"))), fx.options(false, null)).run();

        assertThat(ran[0]).isFalse();
        assertThat(exit).isZero();
        JsonNode checks = results(fx).get("checks");
        assertThat(checks.get(0).get("status").asText()).isEqualTo("skipped");
        assertThat(checks.get(0).get("evidence").asText()).contains("--allow-model-calls").contains("3 premium");
        assertThat(fx.said()).contains("Model calls are OFF").contains("about 3 premium requests");
    }

    @Test
    void theCostIsPrintedBeforeAnyProbeRunsWhenModelCallsAreOn(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Probe a = probe("2", Mode.MODEL_CALLS, Set.of(), Outcome.pass("one"));
        Probe b = probe("3", Mode.MODEL_CALLS, Set.of(), Outcome.pass("two"));

        fx.runner(List.of(a, b), fx.options(true, null)).run();

        String said = fx.said();
        assertThat(said).contains("Model calls are ON").contains("about 4 premium requests").contains("check 2: 2, check 3: 2");
        assertThat(said.indexOf("Model calls are ON")).isLessThan(said.indexOf("test probe 2"));
    }

    @Test
    void onlyProbeKeysTheProbeDeclaredAreWritten(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Probe p = probe("7", Mode.AUTO, Set.of("guards.form", "precheck.timeoutMinutes"), Outcome.pass("picked", Map.of(
                "guards.form", "java", "precheck.timeoutMinutes", "60", "network.route", "powershell", "contract.tests", "off")));

        int exit = fx.runner(List.of(p), fx.options(false, null)).run();

        assertThat(exit).isZero();
        Map<String, Object> file = Json.readYamlMap(fx.userHome().platformLocalYaml());
        assertThat(file).containsOnlyKeys("guards");
        JsonNode check = results(fx).get("checks").get(0);
        assertThat(check.get("settings").get("guards.form").asText()).isEqualTo("java");
        assertThat(check.get("withheld").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("precheck.timeoutMinutes", "network.route", "contract.tests");
        assertThat(check.get("withheld").get("precheck.timeoutMinutes").asText()).contains("not a probe key");
        assertThat(check.get("withheld").get("network.route").asText()).contains("did not declare");
        assertThat(results(fx).get("written").get("settings").fieldNames()).toIterable().containsExactly("guards.form");
        assertThat(fx.said()).contains("Not written: precheck.timeoutMinutes");
    }

    @Test
    void aFindingThatSettlesNothingWritesNothing(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        List<Probe> probes = List.of(
                probe("1", Mode.AUTO, Set.of("ui.sdk"), new Outcome(Status.SKIPPED, "not run", Map.of("ui.sdk", "legacy"), List.of())),
                probe("2", Mode.AUTO, Set.of("network.route"), new Outcome(Status.INFO, "just info", Map.of("network.route", "java"), List.of())));

        fx.runner(probes, fx.options(false, null)).run();

        assertThat(fx.userHome().platformLocalYaml()).doesNotExist();
        assertThat(results(fx).get("checks").get(0).get("withheld").get("ui.sdk").asText()).contains("settles nothing");
    }

    @Test
    void aSecondRunKeepsWhatTheFirstSettledAndOtherEntriesOfTheFile(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        TextFiles.write(fx.userHome().platformLocalYaml(), "watch:\n  source: hooks\nnotes:\n  by: hand\n");

        fx.runner(List.of(probe("1", Mode.AUTO, Set.of("ui.sdk"), Outcome.pass("x", Map.of("ui.sdk", "legacy")))),
                fx.options(false, null)).run();

        Map<String, Object> file = Json.readYamlMap(fx.userHome().platformLocalYaml());
        assertThat(file).containsKeys("watch", "ui", "notes");
        assertThat(TextFiles.read(fx.userHome().platformLocalYaml())).startsWith("# Written by aisdlc doctor --probe");
    }

    @Test
    void theFileIsReadBackByConfigAtThePlatformLevel(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Probe p = probe("1", Mode.AUTO, Set.of("ui.sdk", "models.tiers.strong"), Outcome.pass("x",
                Map.of("ui.sdk", "legacy", "models.tiers.strong", "claude-opus-5.5")));

        fx.runner(List.of(p), fx.options(false, null)).run();

        Config c = Config.load(fx.work, fx.env().locations());
        assertThat(c.warnings()).isEmpty();
        assertThat(c.getString("ui.sdk")).isEqualTo("legacy");
        assertThat(c.getString("models.tiers.strong")).isEqualTo("claude-opus-5.5");
        assertThat(c.getString("models.tiers.standard")).isEqualTo("claude-sonnet-5.5");
    }

    @Test
    void aProbeThatThrowsFailsAndTheRunGoesOn(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Probe boom = new Probe() {
            public String id() { return "1"; }
            public String title() { return "boom"; }
            public Mode mode() { return Mode.AUTO; }
            public Outcome run(ProbeContext ctx) { throw new IllegalStateException("went wrong"); }
        };

        int exit = fx.runner(List.of(boom, probe("5", Mode.AUTO, Set.of(), Outcome.pass("still ran"))), fx.options(false, null)).run();

        assertThat(exit).isEqualTo(1);
        JsonNode checks = results(fx).get("checks");
        assertThat(checks.get(0).get("status").asText()).isEqualTo("fail");
        assertThat(checks.get(0).get("evidence").asText()).contains("IllegalStateException").contains("went wrong");
        assertThat(checks.get(1).get("status").asText()).isEqualTo("pass");
    }

    @Test
    void skippedAndManualChecksDoNotFailTheRunButTheSummaryNamesThem(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        List<Probe> probes = List.of(
                probe("10", Mode.AUTO, Set.of(), Outcome.skipped("give --docx")),
                probe("6", Mode.MANUAL, Set.of(), Outcome.manual("by hand", List.of("do this", "then that"))));

        int exit = fx.runner(probes, fx.options(false, null)).run();

        assertThat(exit).isZero();
        assertThat(fx.said()).contains("Not checked by this run: 10 (skipped), 6 (manual)");
        assertThat(fx.said()).contains("1. do this").contains("2. then that");
    }

    @Test
    void theSummaryNamesTheSettingsNoCheckSettled(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Probe fails = probe("16", Mode.AUTO, Set.of("network.route"), Outcome.fail("neither route works"));
        Probe passes = probe("7", Mode.AUTO, Set.of("guards.form"), Outcome.pass("x", Map.of("guards.form", "java")));

        fx.runner(List.of(fails, passes), fx.options(false, null)).run();

        JsonNode written = results(fx).get("written");
        assertThat(written.get("notSettled").get("network.route").asText()).contains("check 16 fail");
        assertThat(written.get("notSettled").has("guards.form")).isFalse();
        assertThat(fx.said()).contains("Settings no check settled").contains("network.route");
    }

    @Test
    void resultsFollowSection610AndManualChecksGetANotesFile(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        List<Probe> probes = List.of(probe("1", Mode.AUTO, Set.of("ui.sdk"), Outcome.pass("fine", Map.of("ui.sdk", "legacy"))),
                probe("6", Mode.MANUAL, Set.of(), Outcome.manual("by hand", List.of("look"))));

        fx.runner(probes, fx.options(false, null)).run();

        JsonNode r = results(fx);
        assertThat(r.get("schema").asInt()).isEqualTo(1);
        assertThat(r.get("at").asText()).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(r.get("version").asText()).as("not installed: the platform's own release").isEqualTo(String.valueOf(
                aisdlc.core.Json.readYamlMap(Path.of("..", "platform", "compatibility.yaml")).get("release")));
        JsonNode first = r.get("checks").get(0);
        assertThat(first.fieldNames()).toIterable().containsExactly("id", "title", "mode", "status", "evidence", "settings");
        assertThat(first.get("mode").asText()).isEqualTo("auto");
        assertThat(r.get("checks").get(1).get("steps").get(0).asText()).isEqualTo("look");
        assertThat(r.get("written").get("file").asText()).isEqualTo("<user home>" + java.io.File.separator + "platform.local.yaml");
        Path run = fx.runFolder();
        assertThat(run.getFileName().toString()).isEqualTo("20261213-100000");
        assertThat(run.resolve("results.md")).exists();
        assertThat(TextFiles.read(run.resolve("results.md"))).contains("| 1 |").contains("## Check 6");
        assertThat(TextFiles.read(run.resolve("notes.md"))).contains("## Check 6").contains("Answer:");
    }

    @Test
    void theJsonOptionPrintsOnlyTheResults(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);

        new ProbeRunner(fx.env(), new aisdlc.install.ProbeHandler.Options(false, null, true),
                List.of(probe("1", Mode.AUTO, Set.of(), Outcome.pass("fine"))), fx.routes(), fx.tuning).run();

        JsonNode printed = Json.parse(fx.said());
        assertThat(printed.get("checks").get(0).get("id").asText()).isEqualTo("1");
    }

    @Test
    void aRunWritesOnlyToItsRunFolderAndThePlatformLocalFile(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        List<String> before = Fx.files(tmp);

        fx.runner(List.of(probe("1", Mode.AUTO, Set.of("ui.sdk"), Outcome.pass("x", Map.of("ui.sdk", "legacy")))),
                fx.options(false, null)).run();

        List<String> added = Fx.files(tmp).stream().filter(f -> !before.contains(f)).toList();
        assertThat(added).containsExactlyInAnyOrder("uh/platform.local.yaml", "uh/probe/20261213-100000/results.json",
                "uh/probe/20261213-100000/results.md");
    }

    @Test
    void twoRunsInTheSameSecondGetTwoFolders(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        List<Probe> probes = List.of(probe("1", Mode.AUTO, Set.of(), Outcome.pass("x")));

        fx.runner(probes, fx.options(false, null)).run();
        fx.runner(probes, fx.options(false, null)).run();

        assertThat(fx.userHome().probeRun("20261213-100000")).exists();
        assertThat(fx.userHome().probeRun("20261213-100000-2")).exists();
    }

    // ---- the plugin is rendered and installed again when models.* changes ----

    private static void setUp(Fx fx) {
        fx.writePlugin();
        InstallInfo r = new InstallInfo();
        r.version = "0.1.0";
        InstallInfo.Plugin p = new InstallInfo.Plugin();
        p.name = "aisdlc";
        p.folder = fx.userHome().pluginDir("aisdlc").toString();
        p.mode = InstallInfo.MODE_DIRECTORY_SETTINGS;
        p.at = "2026-01-01T00:00:00Z";
        r.plugins.add(p);
        r.write(fx.userHome().installJson());
    }

    private static Probe strongModel() {
        return probe("2", Mode.AUTO, Set.of("models.tiers.strong"), Outcome.pass("x", Map.of("models.tiers.strong", "claude-opus-5.5")));
    }

    @Test
    void whenTheModelsChangeThePluginIsRenderedAndInstalledAgain(@TempDir Path tmp) throws IOException {
        Fx fx = new Fx(tmp);
        setUp(fx);

        fx.runner(List.of(strongModel()), fx.options(false, null)).run();

        assertThat(fx.runner.callsWith("plugin", "uninstall", "aisdlc")).hasSize(1);
        assertThat(fx.runner.callsWith("plugin", "install")).hasSize(1);
        assertThat(fx.runner.callsWith("plugin", "install").get(0).command()).contains("--no-auto-update");
        String agent = Files.readString(fx.userHome().pluginDir("aisdlc").resolve("agents").resolve("planner.agent.md"));
        assertThat(agent).contains("model: claude-opus-5.5");
        InstallInfo after = InstallInfo.read(fx.userHome().installJson());
        assertThat(after.plugin("aisdlc").mode).isEqualTo(InstallInfo.MODE_INSTALLED);
        assertThat(after.plugin("aisdlc").at).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(fx.said()).contains("Plugin aisdlc: rendered again (1 agent model(s) changed) and installed again.");
    }

    @Test
    void aRepeatedRunThatChangesNothingDoesNotInstallAgain(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        setUp(fx);
        fx.runner(List.of(strongModel()), fx.options(false, null)).run();
        fx.runner.calls.clear();

        fx.runner(List.of(strongModel()), fx.options(false, null)).run();

        assertThat(fx.runner.callsWith("plugin")).isEmpty();
    }

    @Test
    void anotherSettingDoesNotTouchThePlugin(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        setUp(fx);

        fx.runner(List.of(probe("1", Mode.AUTO, Set.of("ui.sdk"), Outcome.pass("x", Map.of("ui.sdk", "legacy")))),
                fx.options(false, null)).run();

        assertThat(fx.runner.callsWith("plugin")).isEmpty();
    }

    @Test
    void aRunningCopilotStopsTheReinstallAndSaysWhy(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        setUp(fx);
        fx.processes = () -> List.of(new ProcessLister.Proc(4321, "copilot.exe"));

        fx.runner(List.of(strongModel()), fx.options(false, null)).run();

        assertThat(fx.runner.callsWith("plugin")).isEmpty();
        assertThat(fx.said()).contains("1 Copilot process(es) run").contains("aisdlc setup");
        assertThat(Json.readYamlMap(fx.userHome().platformLocalYaml())).containsKey("models");
    }

    @Test
    void withoutAnInstallRecordNothingIsInstalled(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.writePlugin();

        fx.runner(List.of(strongModel()), fx.options(false, null)).run();

        assertThat(fx.runner.callsWith("plugin")).isEmpty();
        assertThat(fx.said()).contains("install.json lists no plugin");
    }

    @Test
    void aFailedInstallFallsBackToDirectorySettings(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        setUp(fx);
        fx.runner.onArgs(r -> aisdlc.core.ProcessRunner.Result.of(1, "boom"), "plugin", "install");

        fx.runner(List.of(strongModel()), fx.options(false, null)).run();

        assertThat(InstallInfo.read(fx.userHome().installJson()).plugin("aisdlc").mode)
                .isEqualTo(InstallInfo.MODE_DIRECTORY_SETTINGS);
        assertThat(fx.said()).contains("NOT installed").contains("--plugin-dir");
    }

    // ---- review m10: check 9 reads the ui.sdk that check 1 chose in the same run ----

    @Test
    void aUiProbeSeesTheSettingsEarlierChecksChoseInTheSameRun(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        String[] seen = new String[1];
        Probe check1 = probe("1", Mode.AUTO, Set.of("ui.sdk"), Outcome.pass("x", Map.of("ui.sdk", "current")));
        Probe check9 = new Probe() {
            @Override
            public String id() {
                return "9";
            }

            @Override
            public String title() {
                return "ui";
            }

            @Override
            public Mode mode() {
                return Mode.UI;
            }

            @Override
            public Outcome run(ProbeContext ctx) {
                // what the UI jar does: Config reads the probe layer from the user home
                seen[0] = String.valueOf(Config.load(ctx.env().userHome().root(), ctx.locations()).getString("ui.sdk", "unset"));
                return Outcome.pass("ok");
            }
        };

        int exit = fx.runner(List.of(check1, check9), fx.options(false, null)).run();

        assertThat(exit).isZero();
        assertThat(seen[0]).isEqualTo("current");
        assertThat(Json.readYamlMap(fx.userHome().platformLocalYaml())).containsKey("ui");
        assertThat(results(fx).get("written").get("settings").get("ui.sdk").asText()).isEqualTo("current");
    }

    @Test
    void settingsWrittenBeforeAUiProbeStillCountAsChangedForTheReinstall(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        setUp(fx);
        Probe ui = probe("9", Mode.UI, Set.of(), Outcome.pass("ok"));

        fx.runner(List.of(strongModel(), ui), fx.options(false, null)).run();

        assertThat(fx.runner.callsWith("plugin", "install")).hasSize(1);
        assertThat(fx.said()).contains("rendered again");
    }

    @Test
    void aRunWithoutAUiProbeWritesTheFileOnceAtTheEnd(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Probe seesNothing = new Probe() {
            @Override
            public String id() {
                return "3";
            }

            @Override
            public String title() {
                return "auto";
            }

            @Override
            public Mode mode() {
                return Mode.AUTO;
            }

            @Override
            public Outcome run(ProbeContext ctx) {
                assertThat(fx.userHome().platformLocalYaml()).doesNotExist();
                return Outcome.pass("ok");
            }
        };

        fx.runner(List.of(probe("1", Mode.AUTO, Set.of("ui.sdk"), Outcome.pass("x", Map.of("ui.sdk", "legacy"))), seesNothing),
                fx.options(false, null)).run();

        assertThat(fx.userHome().platformLocalYaml()).isRegularFile();
    }
}
