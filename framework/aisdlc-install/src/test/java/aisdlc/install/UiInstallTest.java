package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import aisdlc.install.DoctorCheck.Status;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * WP37 (1c spec 14.2 to 14.4): setup and update for the UI (the {@code .cmd}, the runtime folder, the mirror fetch,
 * the refusal while the UI runs) and each doctor check for the UI, all with fakes into a temp user home.
 */
class UiInstallTest {

    private static final String ENGINE_ARTIFACT = "-Dartifact=com.microsoft:copilot-sdk-runtime:2.0.12:jar:win32-x64";

    private static SetupService.Options options(Path from, String url) {
        return new SetupService.Options("x", url, from, false);
    }

    /** A fake {@code mvn.exe} on the PATH that copies the engine JAR it is asked for (a fake one) into the output folder. */
    private static void fakeMirror(Sandbox sb, boolean engineJar) {
        FakeRunner.touch(sb.binDirOnPath.resolve("mvn.exe"), "");
        sb.runner.mvn = r -> {
            String artifact = null;
            Path out = null;
            for (String a : r.command()) {
                if (a.startsWith("-Dartifact=")) {
                    artifact = a.substring("-Dartifact=".length());
                }
                if (a.startsWith("-DoutputDirectory=")) {
                    out = Path.of(a.substring("-DoutputDirectory=".length()));
                }
            }
            String[] g = artifact.split(":");
            if (!engineJar || !g[1].equals("copilot-sdk-runtime")) {
                return ProcessRunner.Result.of(1, "[ERROR] Could not resolve " + artifact);
            }
            try {
                Files.createDirectories(out);
                Files.writeString(out.resolve(g[1] + "-" + g[2] + "-" + g[4] + ".jar"), "engine " + g[2]);
            } catch (IOException e) {
                return ProcessRunner.Result.of(1, e.toString());
            }
            return ProcessRunner.Result.success("");
        };
    }

    /** {@code ui.runtime.source: mirror} (and the SDK) in the probe layer, which the platform files read last. */
    private static void mirror(Sandbox sb, String sdk) {
        FakeRunner.touch(sb.userHomeDir.resolve("platform.local.yaml"),
                "ui:\n  sdk: " + sdk + "\n  runtime:\n    source: mirror\n");
    }

    // ---- setup ----------------------------------------------------------------------------------------------------

    @Test
    void theUiCmdHasNoTeamLineWithoutAKitAndTheTextIsExact(@TempDir Path tmp) {
        Path home = tmp.resolve("home");

        String text = CmdFiles.uiCmd(home, null);

        assertThat(text).isEqualTo("@echo off\nsetlocal\nset \"AISDLC_HOME=" + home + "\"\n"
                + CmdFiles.USER_HOME_LINE + "\n"
                + "set \"COPILOT_TELEMETRY_DISABLED=true\"\nset \"COPILOT_AUTO_UPDATE=false\"\n"
                + "java -Dloader.path=\"%~dp0..\\runtime\" -jar \"%~dp0aisdlc-ui.jar\" %*\n");
    }

    @Test
    void thePathsInTheCmdAreEscapedForPercentSigns() {
        assertThat(CmdFiles.uiCmd(Path.of("C:\\100%\\home"), Path.of("C:\\50%\\team")))
                .contains("set \"AISDLC_HOME=C:\\100%%\\home\"").contains("set \"AISDLC_TEAM_DIR=C:\\50%%\\team\"");
    }

    @Test
    void setupCopiesTheStableUiJarAndMakesTheFoldersAndStartsNoMavenWithCli(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");

        int exit = new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(Files.readString(sb.userHome().uiJar())).isEqualTo("ui-jar-9.9.9");
        assertThat(sb.userHome().uiJar()).isEqualTo(sb.userHomeDir.resolve("bin").resolve("aisdlc-ui.jar"));
        assertThat(sb.userHome().runtimeDir()).isDirectory().isEmptyDirectory();
        assertThat(sb.userHome().uiDir()).isDirectory();
        assertThat(sb.runner.mvnCalls).as("no mirror fetch with ui.runtime.source cli").isEmpty();
        assertThat(sb.said()).contains("stable UI jar").doesNotContain("engine JAR");
        // nothing else user-wide changed (DD-23): the Path and COPILOT_AUTO_UPDATE only
        assertThat(sb.userEnv.writes()).containsExactly("Path", "COPILOT_AUTO_UPDATE");
    }

    @Test
    void setupWithMirrorFetchesTheEngineJarWithTheExactCommandLine(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        fakeMirror(sb, true);
        mirror(sb, "current");

        int exit = new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        Path runtime = sb.userHomeDir.resolve("runtime");
        assertThat(sb.runner.mvnCalls).hasSize(1);
        assertThat(sb.runner.mvnCalls.get(0)).containsExactly(sb.binDirOnPath.resolve("mvn.exe").toString(), "-B", "-q",
                "dependency:copy", ENGINE_ARTIFACT, "-DoutputDirectory=" + runtime, "-Dmdep.useBaseVersion=true");
        assertThat(runtime.resolve("copilot-sdk-runtime-2.0.12-win32-x64.jar")).isRegularFile();
        assertThat(sb.said()).contains("engine JAR copilot-sdk-runtime-2.0.12-win32-x64.jar fetched");
        // the UI cmd still passes the same loader.path: the folder is the engine folder in both sources
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc-ui.cmd")))
                .contains("-Dloader.path=\"%~dp0..\\runtime\"");
    }

    @Test
    void mirrorWithTheLegacySdkWarnsAndStillFetches(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        fakeMirror(sb, true);
        mirror(sb, "legacy");

        new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        assertThat(sb.said()).contains("WARN  ui.runtime.source is mirror but ui.sdk is 'legacy'");
        assertThat(sb.runner.mvnCalls).hasSize(1);
        // doctor then fails the pair
        assertThat(sb.said()).contains("FAIL  ui-engine");
    }

    @Test
    void aMirrorThatCannotGiveTheEngineJarStopsSetupBeforeTheMachineChanges(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        fakeMirror(sb, false);
        mirror(sb, "current");

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url())))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("Maven could not fetch com.microsoft:copilot-sdk-runtime");

        assertThat(sb.userEnv.writes()).isEmpty();
        assertThat(sb.userHomeDir.resolve("bin")).doesNotExist();
        assertThat(sb.userHomeDir.resolve("install.json")).doesNotExist();
    }

    @Test
    void theEngineJarVersionIsTheCurrentSdkOfCompatibilityYaml() {
        assertThat(UiRuntime.currentSdkVersion(Sandbox.PLATFORM)).isEqualTo("2.0.12");
        assertThat(UiRuntime.artifact("2.0.12")).isEqualTo("com.microsoft:copilot-sdk-runtime:2.0.12:jar:win32-x64");
        assertThat(UiRuntime.engineJarName("2.0.12")).isEqualTo("copilot-sdk-runtime-2.0.12-win32-x64.jar");
    }

    // ---- update ---------------------------------------------------------------------------------------------------

    private static void installed(Sandbox sb) {
        Sandbox.Kit kit = sb.kit("v1.0.0");
        int exit = new SetupService(sb.env()).run(options(sb.dist("1.0.0"), kit.url()));
        assertThat(exit).as(sb.said()).isEqualTo(0);
        sb.runner.copilotCalls.clear();
        sb.runner.mvnCalls.clear();
    }

    @Test
    void updateIsRefusedWhileTheUiRunsAndChangesNothing(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        sb.runningUi(31337, 49152);

        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0"))))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(3);
                    assertThat(e.getMessage()).contains("aisdlc UI is running").contains("31337").contains("49152")
                            .contains("close the console window").contains("instance.json");
                });

        assertThat(Files.readString(sb.userHome().uiJar())).isEqualTo("ui-jar-1.0.0");
        assertThat(Files.readString(sb.userHome().stableJar())).isEqualTo("tool-jar-1.0.0");
        assertThat(sb.userHomeDir.resolve("2.0.0")).doesNotExist();
        assertThat(sb.runner.pluginCalls()).isEmpty();
    }

    @Test
    void aStaleInstanceFileDoesNotBlockTheUpdateAndUpdateReplacesTheStableUiJar(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        sb.runningUi(31337, 49152);
        sb.alive.clear(); // the process is gone; the file is left behind

        int exit = new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(Files.readString(sb.userHome().uiJar())).isEqualTo("ui-jar-2.0.0");
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc-ui.cmd"))).contains("AISDLC_HOME="
                + sb.userHomeDir.resolve("2.0.0"));
        assertThat(sb.userHome().runtimeDir()).isDirectory();
    }

    @Test
    void updateWithMirrorFetchesTheEngineJarAndRemovesAnOldOne(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        fakeMirror(sb, true);
        mirror(sb, "current");
        Path old = sb.userHome().runtimeDir().resolve("copilot-sdk-runtime-2.0.1-win32-x64.jar");
        FakeRunner.touch(old, "old engine");
        Path other = sb.userHome().runtimeDir().resolve("marker-for-the-test.jar");
        FakeRunner.touch(other, "not an engine");

        int exit = new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.runner.mvnCalls).hasSize(1);
        assertThat(sb.runner.mvnCalls.get(0)).contains("dependency:copy", ENGINE_ARTIFACT);
        assertThat(sb.userHome().runtimeDir().resolve("copilot-sdk-runtime-2.0.12-win32-x64.jar")).isRegularFile();
        assertThat(old).doesNotExist();
        assertThat(other).as("only engine JARs are replaced").isRegularFile();
    }

    // ---- doctor ---------------------------------------------------------------------------------------------------

    private static DoctorReport run(Sandbox sb) {
        return new Doctor(sb.env()).run();
    }

    private static DoctorCheck check(DoctorReport r, String id) {
        DoctorCheck c = r.check(id);
        assertThat(c).as("check " + id + "\n" + r.text()).isNotNull();
        return c;
    }

    @Test
    void aHealthyInstallPassesTheFourUiChecks(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();

        DoctorReport r = run(sb);

        assertThat(r.failed()).as(r.text()).isFalse();
        assertThat(check(r, "ui-jar").status()).isEqualTo(Status.OK);
        assertThat(check(r, "ui-jar").detail()).contains(Sandbox.RELEASE);
        assertThat(check(r, "ui-sdk").status()).isEqualTo(Status.OK);
        assertThat(check(r, "ui-sdk").detail()).contains("legacy").contains("[2,3]").contains("speaks 3");
        assertThat(check(r, "ui-engine").status()).isEqualTo(Status.OK);
        assertThat(check(r, "ui-engine").detail()).contains("found by PATH");
        assertThat(check(r, "ui-running").status()).isEqualTo(Status.INFO);
        assertThat(check(r, "ui-running").detail()).isEqualTo("no");
    }

    @Test
    void theUiJarIsMissingOrOfAnotherVersion(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        Sandbox.uiJar(sb.userHome().uiJar(), "0.0.9");

        DoctorCheck wrong = check(run(sb), "ui-jar");
        assertThat(wrong.status()).isEqualTo(Status.FAIL);
        assertThat(wrong.detail()).contains("0.0.9").contains(Sandbox.RELEASE).contains("aisdlc update");

        Files.delete(sb.userHome().uiJar());
        DoctorCheck missing = check(run(sb), "ui-jar");
        assertThat(missing.status()).isEqualTo(Status.FAIL);
        assertThat(missing.detail()).contains("is missing").contains("aisdlc setup");

        FakeRunner.touch(sb.userHome().uiJar(), "not a jar");
        assertThat(check(run(sb), "ui-jar").status()).isEqualTo(Status.WARN);
    }

    @Test
    void theSdkMustAcceptTheProtocolOfTheRawPing(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();

        sb.ping = l -> ProtocolPing.Result.ok(4);
        DoctorCheck legacy = check(run(sb), "ui-sdk");
        assertThat(legacy.status()).isEqualTo(Status.WARN);
        assertThat(legacy.detail()).contains("ui.sdk is legacy").contains("[2,3]").contains("speaks 4")
                .contains("aisdlc doctor --probe").contains("ui.runtime.source");

        FakeRunner.touch(sb.userHomeDir.resolve("platform.local.yaml"), "ui:\n  sdk: current\n");
        DoctorCheck current = check(run(sb), "ui-sdk");
        assertThat(current.status()).isEqualTo(Status.OK);
        assertThat(current.detail()).contains("ui.sdk is current").contains("[4]");

        sb.ping = l -> ProtocolPing.Result.failed("no answer");
        assertThat(check(run(sb), "ui-sdk").status()).isEqualTo(Status.INFO);
    }

    @Test
    void withCliTheLocatorMustFindTheCopilotCli(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        Files.delete(sb.binDirOnPath.resolve("copilot.exe"));

        DoctorCheck gone = check(run(sb), "ui-engine");

        assertThat(gone.status()).isEqualTo(Status.FAIL);
        assertThat(gone.detail()).contains("ui.runtime.cliPath");

        // ui.runtime.cliPath names it
        Path cli = tmp.resolve("tools").resolve("copilot.exe");
        FakeRunner.touch(cli, "");
        FakeRunner.touch(sb.userHomeDir.resolve("platform.local.yaml"), "ui:\n  runtime:\n    cliPath: \"" + cli.toString().replace("\\", "\\\\") + "\"\n");
        DoctorCheck set = check(run(sb), "ui-engine");
        assertThat(set.status()).isEqualTo(Status.OK);
        assertThat(set.detail()).contains("ui.runtime.cliPath").contains("1.0.96");
    }

    @Test
    void anUntestedCliVersionIsAWarningNotAFailure(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        sb.runner.versionOutput = "GitHub Copilot CLI 1.0.99.";

        DoctorCheck c = check(run(sb), "ui-engine");

        assertThat(c.status()).isEqualTo(Status.WARN);
        assertThat(c.detail()).contains("1.0.99").contains("not a version this release was tested with");
    }

    @Test
    void withMirrorTheSdkMustBeCurrentAndTheEngineJarOfTheMatchingVersionMustBeThere(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();
        Path runtime = sb.userHome().runtimeDir();

        mirror(sb, "legacy");
        DoctorCheck legacy = check(run(sb), "ui-engine");
        assertThat(legacy.status()).isEqualTo(Status.FAIL);
        assertThat(legacy.detail()).contains("mirror needs ui.sdk: current");

        mirror(sb, "current");
        DoctorCheck none = check(run(sb), "ui-engine");
        assertThat(none.status()).isEqualTo(Status.FAIL);
        assertThat(none.detail()).contains("no copilot-sdk-runtime-2.0.12-win32-x64.jar");

        FakeRunner.touch(runtime.resolve("copilot-sdk-runtime-2.0.1-win32-x64.jar"), "old");
        DoctorCheck wrongVersion = check(run(sb), "ui-engine");
        assertThat(wrongVersion.status()).isEqualTo(Status.FAIL);
        assertThat(wrongVersion.detail()).contains("copilot-sdk-runtime-2.0.1-win32-x64.jar").contains("no copilot-sdk-runtime-2.0.12");

        FakeRunner.touch(runtime.resolve("copilot-sdk-runtime-2.0.12-win32-x64.jar"), "engine");
        assertThat(check(run(sb), "ui-engine").status()).as("two engine JARs").isEqualTo(Status.WARN);
        try {
            Files.delete(runtime.resolve("copilot-sdk-runtime-2.0.1-win32-x64.jar"));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        DoctorCheck ok = check(run(sb), "ui-engine");
        assertThat(ok.status()).isEqualTo(Status.OK);
        assertThat(ok.detail()).contains("mirror").contains("copilot-sdk-runtime-2.0.12-win32-x64.jar");
    }

    @Test
    void theRunningUiIsShownAsInfoWithItsPortAndProcess(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.healthy();

        sb.runningUi(4711, 50505);
        DoctorCheck live = check(run(sb), "ui-running");
        assertThat(live.status()).isEqualTo(Status.INFO);
        assertThat(live.detail()).contains("process 4711").contains("port 50505");

        sb.alive.clear();
        DoctorCheck stale = check(run(sb), "ui-running");
        assertThat(stale.status()).isEqualTo(Status.INFO);
        assertThat(stale.detail()).startsWith("no").contains("gone");
        assertThat(run(sb).failed()).isFalse();
    }
}
