package aisdlc.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.InstallInfo;
import aisdlc.core.ProcessRunner;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Section 5.2: the search order, the version check and the mirror rule, with temp files and a fake runner. */
class EngineLocatorTest {

    private static final List<String> TESTED = List.of("1.0.96");

    @TempDir
    Path tmp;

    private final List<ProcessRunner.Request> runs = new ArrayList<>();
    private ProcessRunner.Result answer = ProcessRunner.Result.success("GitHub Copilot CLI 1.0.96\n");
    private Path setting;
    private Path installed;
    private Path pathCmdDir;
    private Path pathExeDir;
    private Map<String, String> env;

    @BeforeEach
    void machine() throws Exception {
        setting = program(tmp.resolve("setting"), "copilot.exe");
        installed = program(tmp.resolve("install"), "copilot.exe");
        pathCmdDir = tmp.resolve("path-a");
        program(pathCmdDir, "copilot.cmd");
        pathExeDir = tmp.resolve("path-b");
        program(pathExeDir, "copilot.exe");
        env = new LinkedHashMap<>();
        env.put("PATH", pathCmdDir + ";" + pathExeDir);
        env.put("USERPROFILE", tmp.resolve("profile").toString());
        env.put("HTTPS_PROXY", "http://127.0.0.1:3128");
    }

    private static Path program(Path dir, String name) throws Exception {
        Files.createDirectories(dir);
        Path p = dir.resolve(name);
        Files.writeString(p, "fake", StandardCharsets.UTF_8);
        return p;
    }

    private EngineLocator locator() {
        return new EngineLocator(request -> {
            runs.add(request);
            return answer;
        }, env, true);
    }

    private InstallInfo install(Path cli) {
        InstallInfo i = new InstallInfo();
        if (cli != null) {
            i.copilot = new InstallInfo.Copilot();
            i.copilot.path = cli.toString();
            i.copilot.version = "1.0.96";
        }
        return i;
    }

    private static EngineLocator.Settings cli(String cliPath) {
        return new EngineLocator.Settings("legacy", "cli", cliPath, "");
    }

    // ---- the order ----

    @Test
    void theCliPathSettingComesFirst() {
        EngineLocator.Located l = locator().locate(cli(setting.toString()), install(installed), TESTED);
        assertThat(l.connection().cliPath()).isEqualTo(setting.toAbsolutePath().normalize());
        assertThat(l.foundBy()).isEqualTo(EngineLocator.BY_SETTING);
        assertThat(l.connection().source()).isEqualTo(EngineConnection.SOURCE_CLI);
        assertThat(l.connection().mode()).isNull();
        assertThat(l.warnings()).isEmpty();
    }

    @Test
    void thenInstallJsonsCopilotPath() {
        EngineLocator.Located l = locator().locate(cli(""), install(installed), TESTED);
        assertThat(l.connection().cliPath()).isEqualTo(installed.toAbsolutePath().normalize());
        assertThat(l.foundBy()).isEqualTo(EngineLocator.BY_INSTALL);
    }

    @Test
    void aSettingThatNamesNoFileFallsThroughWithAWarning() {
        Path missing = tmp.resolve("nowhere").resolve("copilot.exe");
        EngineLocator.Located l = locator().locate(cli(missing.toString()), install(installed), TESTED);
        assertThat(l.foundBy()).isEqualTo(EngineLocator.BY_INSTALL);
        assertThat(l.warnings()).singleElement().asString().contains("ui.runtime.cliPath").contains(missing.toString());
    }

    @Test
    void thenCopilotExeOnPathBeforeCopilotCmd() {
        // path-a holds only copilot.cmd and comes first; copilot.exe in path-b still wins
        EngineLocator.Located l = locator().locate(cli(null), null, TESTED);
        assertThat(l.connection().cliPath()).isEqualTo(pathExeDir.resolve("copilot.exe").toAbsolutePath().normalize());
        assertThat(l.foundBy()).isEqualTo(EngineLocator.BY_PATH);
    }

    @Test
    void anInstallJsonWithAMissingCliFallsToPath() {
        EngineLocator.Located l = locator().locate(cli(null), install(tmp.resolve("gone.exe")), TESTED);
        assertThat(l.foundBy()).isEqualTo(EngineLocator.BY_PATH);
        EngineLocator.Located none = locator().locate(cli(null), install(null), TESTED);
        assertThat(none.foundBy()).isEqualTo(EngineLocator.BY_PATH);
    }

    @Test
    void copilotCmdOnPathWhenThereIsNoExeAndItsVersionRunsThroughCmd() {
        env.put("PATH", tmp.resolve("empty") + ";\"" + pathCmdDir + "\"");
        EngineLocator.Located l = locator().locate(cli(null), null, TESTED);
        Path cmd = pathCmdDir.resolve("copilot.cmd").toAbsolutePath().normalize();
        assertThat(l.connection().cliPath()).isEqualTo(cmd);
        assertThat(runs).singleElement().satisfies(r -> assertThat(r.command())
                .containsExactly("cmd.exe", "/c", cmd.toString(), "--no-auto-update", "--version"));
    }

    @Test
    void thePathVariableIsFoundWhateverItsCase() {
        env.remove("PATH");
        env.put("Path", pathExeDir.toString());
        assertThat(locator().locate(cli(null), null, TESTED).foundBy()).isEqualTo(EngineLocator.BY_PATH);
    }

    @Test
    void noCliIsNotFoundWithTheFix() {
        env.put("PATH", tmp.resolve("empty").toString());
        assertThatThrownBy(() -> locator().locate(cli(null), install(null), TESTED))
                .isInstanceOfSatisfying(EngineException.class, e -> {
                    assertThat(e.kind()).isEqualTo(EngineException.Kind.NOT_FOUND);
                    assertThat(e.getMessage()).contains("install the Copilot CLI or set `ui.runtime.cliPath`");
                });
        env.remove("PATH");
        assertThatThrownBy(() -> locator().locate(cli(""), null, TESTED)).isInstanceOf(EngineException.class);
        assertThat(runs).isEmpty();
    }

    // ---- the version ----

    @Test
    void theVersionRunsThroughTheProcessRunnerWithNoAutoUpdate() {
        EngineLocator.Located l = locator().locate(cli(setting.toString()), null, TESTED);
        assertThat(l.cliVersion()).isEqualTo("1.0.96");
        assertThat(runs).singleElement().satisfies(r -> {
            assertThat(r.command()).containsExactly(setting.toAbsolutePath().normalize().toString(), "--no-auto-update",
                    "--version");
            assertThat(r.timeout()).isEqualTo(Duration.ofSeconds(30));
            assertThat(r.env()).containsEntry("COPILOT_AUTO_UPDATE", "false")
                    .containsEntry("COPILOT_TELEMETRY_DISABLED", "true");
        });
    }

    @Test
    void anUntestedVersionWarnsAndDoesNotStop() {
        answer = ProcessRunner.Result.success("1.0.101\n");
        EngineLocator.Located l = locator().locate(cli(setting.toString()), null, TESTED);
        assertThat(l.cliVersion()).isEqualTo("1.0.101");
        assertThat(l.connection()).isNotNull();
        assertThat(l.warnings()).singleElement().asString()
                .contains("1.0.101").contains("1.0.96").contains("aisdlc doctor --probe");
    }

    @Test
    void aVersionThatCannotBeReadWarns() {
        for (ProcessRunner.Result r : List.of(ProcessRunner.Result.of(1, "error: unknown"),
                ProcessRunner.Result.timeout(""), ProcessRunner.Result.notStarted("cannot run"),
                ProcessRunner.Result.success("no number here"))) {
            answer = r;
            EngineLocator.Located l = locator().locate(cli(setting.toString()), null, TESTED);
            assertThat(l.cliVersion()).isNull();
            assertThat(l.warnings()).singleElement().asString().contains("could not be read");
        }
    }

    @Test
    void withNoTestedVersionsTheVersionIsNotCompared() {
        EngineLocator.Located l = locator().locate(cli(setting.toString()), null, List.of());
        assertThat(l.warnings()).singleElement().asString().contains("not compared");
    }

    @Test
    void theTestedVersionsComeFromCompatibilityYaml() throws Exception {
        Path real = Path.of(System.getProperty("basedir", ".")).resolve("../platform/compatibility.yaml");
        assertThat(EngineLocator.testedCliVersions(real)).contains("1.0.96");
        assertThat(EngineLocator.testedCliVersions(tmp.resolve("none.yaml"))).isEmpty();
        Path bad = tmp.resolve("bad.yaml");
        Files.writeString(bad, "copilotCli: [\n", StandardCharsets.UTF_8);
        assertThat(EngineLocator.testedCliVersions(bad)).isEmpty();
        assertThat(EngineLocator.testedCliVersions(null)).isEmpty();
    }

    // ---- the environment ----

    @Test
    void theConnectionCarriesTheWholeEnvironmentPlusTheTwo() {
        EngineLocator.Located l = locator().locate(cli(setting.toString()), null, TESTED);
        assertThat(l.connection().environment()).containsAllEntriesOf(env)
                .containsEntry("COPILOT_TELEMETRY_DISABLED", "true").containsEntry("COPILOT_AUTO_UPDATE", "false")
                .hasSize(env.size() + 2);
    }

    // ---- mirror and the settings ----

    @Test
    void mirrorWithLegacyIsRefusedWithTheFix() {
        for (String sdk : new String[] {"legacy", "", null}) {
            assertThatThrownBy(() -> locator().locate(new EngineLocator.Settings(sdk, "mirror", null, "in-process"),
                    install(installed), TESTED)).isInstanceOfSatisfying(EngineException.class, e -> {
                        assertThat(e.kind()).isEqualTo(EngineException.Kind.MIRROR_NEEDS_CURRENT);
                        assertThat(e.getMessage()).contains("ui.sdk: current").contains("ui.runtime.source: cli");
                    });
        }
        assertThat(runs).isEmpty();
    }

    @Test
    void mirrorWithCurrentTakesTheModeAndNoCli() {
        EngineLocator.Located inProcess = locator().locate(new EngineLocator.Settings("current", "mirror", null, ""),
                null, TESTED);
        assertThat(inProcess.connection().isMirror()).isTrue();
        assertThat(inProcess.connection().mode()).isEqualTo(EngineConnection.MODE_IN_PROCESS);
        assertThat(inProcess.connection().cliPath()).isNull();
        assertThat(inProcess.foundBy()).isEqualTo(EngineLocator.BY_MIRROR);
        assertThat(inProcess.connection().environment()).containsEntry("COPILOT_TELEMETRY_DISABLED", "true");
        EngineLocator.Located spawned = locator().locate(new EngineLocator.Settings("Current", " mirror ", null,
                "spawned"), null, TESTED);
        assertThat(spawned.connection().mode()).isEqualTo(EngineConnection.MODE_SPAWNED);
        assertThat(runs).isEmpty();
        assertThatThrownBy(() -> locator().locate(new EngineLocator.Settings("current", "mirror", null, "remote"),
                null, TESTED)).isInstanceOfSatisfying(EngineException.class,
                        e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.START_FAILED));
    }

    @Test
    void aBlankSourceIsCliAndAnUnknownOneIsRefused() {
        assertThat(locator().locate(new EngineLocator.Settings("legacy", null, setting.toString(), null), null, TESTED)
                .foundBy()).isEqualTo(EngineLocator.BY_SETTING);
        assertThat(locator().locate(null, install(installed), TESTED).foundBy()).isEqualTo(EngineLocator.BY_INSTALL);
        assertThatThrownBy(() -> locator().locate(new EngineLocator.Settings("legacy", "bundled", null, null), null,
                TESTED)).isInstanceOfSatisfying(EngineException.class, e -> {
                    assertThat(e.kind()).isEqualTo(EngineException.Kind.START_FAILED);
                    assertThat(e.getMessage()).contains("ui.runtime.source").contains("cli or mirror");
                });
    }
}
