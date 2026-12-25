package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP24: setup into a temp user home, with a fake CLI runner and a fake user environment. */
class SetupServiceTest {

    private static SetupService.Options options(Path from, String url) {
        return new SetupService.Options("x", url, from, false);
    }

    @Test
    void setupWritesTheCmdFilesTheStableJarAndTheVariables(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0", "v1.2.0");
        Path dist = sb.dist("9.9.9");

        int exit = new SetupService(sb.env()).run(options(dist, kit.bareUrl()));

        Path home = sb.userHomeDir.resolve("9.9.9");
        Path teamDir = sb.profile.resolve(".aisdlc").resolve("teams").resolve("x");
        Path bin = sb.userHomeDir.resolve("bin");
        assertThat(sb.said()).contains("version 9.9.9");
        assertThat(exit).as(sb.said()).isEqualTo(0);
        // the command file text, exactly (spec 15.1), with CRLF line endings
        byte[] raw = Files.readAllBytes(bin.resolve("aisdlc.cmd"));
        String cmd = new String(raw, java.nio.charset.StandardCharsets.UTF_8);
        assertThat(cmd).isEqualTo("@echo off\r\nsetlocal\r\nset \"AISDLC_HOME=" + home + "\"\r\nset \"AISDLC_TEAM_DIR=" + teamDir
                + "\"\r\n" + CmdFiles.USER_HOME_LINE + "\r\njava -jar \"%AISDLC_HOME%\\bin\\aisdlc.jar\" %* & call exit /b %%errorlevel%%\r\n");
        // aisdlc-ui.cmd (14.3): the two variables, the two the UI's CLI child needs, and loader.path always the runtime folder
        assertThat(Files.readString(bin.resolve("aisdlc-ui.cmd"))).isEqualTo("@echo off\r\nsetlocal\r\nset \"AISDLC_HOME=" + home
                + "\"\r\nset \"AISDLC_TEAM_DIR=" + teamDir + "\"\r\n" + CmdFiles.USER_HOME_LINE
                + "\r\nset \"COPILOT_TELEMETRY_DISABLED=true\"\r\n"
                + "set \"COPILOT_AUTO_UPDATE=false\"\r\n"
                + "java -Dloader.path=\"%~dp0..\\runtime\" -jar \"%~dp0aisdlc-ui.jar\" %*\r\n");
        // the runtime and ui folders exist; nothing is fetched with ui.runtime.source cli (the default)
        assertThat(sb.userHomeDir.resolve("runtime")).isDirectory();
        assertThat(sb.userHomeDir.resolve("ui")).isDirectory();
        assertThat(sb.userHomeDir.resolve("runtime")).isEmptyDirectory();
        assertThat(sb.runner.mvnCalls).isEmpty();
        // the stable jars
        assertThat(Files.readString(bin.resolve("aisdlc.jar"))).isEqualTo("tool-jar-9.9.9");
        assertThat(Files.readString(bin.resolve("aisdlc-ui.jar"))).isEqualTo("ui-jar-9.9.9");
        // the PowerShell guard's stable copy moves with the stable jar (review, FP1)
        assertThat(Files.mismatch(bin.resolve(aisdlc.guard.GuardInstaller.STABLE_SCRIPT),
                home.resolve("guards").resolve("guard.ps1"))).isEqualTo(-1L);
        // the platform home is the unpacked zip plus bin\aisdlc.jar
        assertThat(home.resolve("platform.yaml")).isRegularFile();
        assertThat(home.resolve("bin").resolve("aisdlc.jar")).isRegularFile();
        // the variables: exactly the Path and COPILOT_AUTO_UPDATE, in the fake environment
        assertThat(sb.userEnv.writes()).containsExactly("Path", "COPILOT_AUTO_UPDATE");
        assertThat(sb.userEnv.get("Path")).isEqualTo(bin.toString());
        assertThat(sb.userEnv.get("COPILOT_AUTO_UPDATE")).isEqualTo("false");
        assertThat(sb.said()).contains("telemetry: nothing to set");
        assertThat(sb.said()).contains("ADO token: skipped");
    }

    @Test
    void thePlatformPluginIsRenderedIntoAFolderNamedAisdlcAndInstalledWithNoAutoUpdate(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");

        new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        Path folder = sb.userHomeDir.resolve("plugins").resolve("aisdlc");
        assertThat(folder.resolve("plugin.json")).isRegularFile();
        assertThat(folder.resolve("agents")).isDirectory();
        assertThat(sb.runner.copilotCalls).contains(List.of("copilot", "--no-auto-update", "plugin", "install", folder.toString()));
        assertThat(sb.runner.copilotCalls).allSatisfy(c -> assertThat(c.get(1)).isEqualTo("--no-auto-update"));
        assertThat(sb.runner.installed).containsExactly("aisdlc", "team-x");
        // the agents carry the model of the platform's tiers (D-058)
        String planner = Files.readString(folder.resolve("agents").resolve("planner.agent.md"));
        assertThat(planner).contains("model: claude-sonnet-5.5");
    }

    @Test
    void theKitIsClonedAtItsNewestReleaseTagNotItsTip(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0", "v1.2.0", "v1.10.0-rc1");
        kit.commit("UNRELEASED.txt", "tip", "tip of main");

        new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.bareUrl()));

        Path teamDir = sb.profile.resolve(".aisdlc").resolve("teams").resolve("x");
        assertThat(teamDir.resolve("team.yaml")).isRegularFile();
        assertThat(teamDir.resolve("RELEASE.txt")).hasContent("v1.2.0");
        assertThat(teamDir.resolve("UNRELEASED.txt")).doesNotExist();
        // the kit's plugin is rendered into a folder named after the plugin, and installed the same way
        Path kitPlugin = sb.userHomeDir.resolve("plugins").resolve("team-x");
        assertThat(kitPlugin.resolve("plugin.json")).isRegularFile();
        assertThat(sb.runner.copilotCalls)
                .contains(List.of("copilot", "--no-auto-update", "plugin", "install", kitPlugin.toString()));
        assertThat(sb.said()).contains("team kit x at v1.2.0").contains("lint-kit passed");
    }

    @Test
    void installJsonRecordsWhatWasInstalled(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");

        new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        JsonNode j = Json.readTree(sb.userHomeDir.resolve("install.json"));
        assertThat(j.get("schema").asInt()).isEqualTo(1);
        assertThat(j.get("version").asText()).isEqualTo("9.9.9");
        assertThat(j.get("source").asText()).isEqualTo("from");
        assertThat(j.get("platformHome").asText()).isEqualTo(sb.userHomeDir.resolve("9.9.9").toString());
        assertThat(j.get("jar").asText()).isEqualTo(sb.userHomeDir.resolve("bin").resolve("aisdlc.jar").toString());
        assertThat(j.get("installedAt").asText()).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(j.at("/team/name").asText()).isEqualTo("x");
        assertThat(j.at("/team/tag").asText()).isEqualTo("v1.0.0");
        assertThat(j.at("/team/commit").asText()).hasSize(40);
        assertThat(j.at("/team/plugin").asText()).isEqualTo("team-x");
        assertThat(j.at("/team/repo").asText()).isEqualTo(kit.url());
        assertThat(j.at("/plugins/0/name").asText()).isEqualTo("aisdlc");
        assertThat(j.at("/plugins/0/mode").asText()).isEqualTo("installed");
        assertThat(j.at("/plugins/1/name").asText()).isEqualTo("team-x");
        assertThat(j.at("/copilot/version").asText()).isEqualTo("1.0.96");
        assertThat(j.at("/plugins/0/deprecated").isMissingNode()).isTrue();
    }

    @Test
    void aKitThatFailsLintIsRefusedBeforeAnythingOnTheMachineChanges(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit();
        // an agent without a model, and a plugin hook: lint-kit fails
        kit.commit("plugin/agents/bar.agent.md", "---\nname: bar\ndescription: Works only from an aisdlc brief.\n"
                + "include-custom-instructions: true\n---\nNo model.\n", "break the kit");
        kit.release("v1.0.0", "RELEASE.txt", "x");

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url())))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(1);
                    assertThat(e.getMessage()).contains("fails lint-kit").contains("agent-model");
                });

        assertThat(sb.userEnv.writes()).isEmpty();
        assertThat(sb.userHomeDir.resolve("bin")).doesNotExist();
        assertThat(sb.userHomeDir.resolve("install.json")).doesNotExist();
        assertThat(sb.runner.pluginCalls()).isEmpty();
        assertThat(sb.profile.resolve(".aisdlc").resolve("teams").resolve("x")).doesNotExist();
    }

    @Test
    void aKitWithNoReleaseTagIsRefused(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v2.0.0-rc1");

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url())))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("no release tag");
        assertThat(sb.userEnv.writes()).isEmpty();
    }

    @Test
    void anUnreachableKitStopsSetup(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(sb.dist("9.9.9"), tmp.resolve("nowhere.git").toString())))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("git clone of the team kit failed");
        assertThat(sb.userEnv.writes()).isEmpty();
    }

    @Test
    void theKitAddressComesFromTheTeamsKeyOfPlatformYaml(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        String url = kit.url().replace("\\", "/");
        Path dist = sb.dist("9.9.9", yaml -> yaml.replace("teams: {}", "teams:\n  x:\n    repo: \"" + url + "\""));

        int exit = new SetupService(sb.env()).run(options(dist, null));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(Json.readTree(sb.userHomeDir.resolve("install.json")).at("/team/repo").asText()).isEqualTo(url);
    }

    @Test
    void withoutAnAddressSetupAsksForOne(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(sb.dist("9.9.9"), null)))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("teams.x.repo").contains("--kit-url");
                });
    }

    @Test
    void aSecondSetupAddsNothingTwiceAndReinstallsThePlugins(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        Path dist = sb.dist("9.9.9");
        new SetupService(sb.env()).run(options(dist, kit.url()));
        sb.runner.copilotCalls.clear();

        int exit = new SetupService(sb.env()).run(options(dist, kit.url()));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.userEnv.writes()).containsExactly("Path", "COPILOT_AUTO_UPDATE");
        assertThat(sb.userEnv.get("Path").split(";")).hasSize(1);
        assertThat(sb.runner.pluginCalls()).containsExactly("uninstall aisdlc", "install " + sb.userHomeDir.resolve("plugins").resolve("aisdlc"),
                "uninstall team-x", "install " + sb.userHomeDir.resolve("plugins").resolve("team-x"));
    }

    @Test
    void thePathEntryIsAddedToTheEndOfAnExistingPath(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.userEnv.set("Path", "C:\\Tools;%USERPROFILE%\\bin");
        sb.userEnv.set("OTHER", "keep");
        Sandbox.Kit kit = sb.kit("v1.0.0");

        new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        assertThat(sb.userEnv.get("Path")).isEqualTo("C:\\Tools;%USERPROFILE%\\bin;" + sb.userHomeDir.resolve("bin"));
        assertThat(sb.userEnv.get("OTHER")).isEqualTo("keep");
    }

    @Test
    void whenPluginInstallFailsSetupFallsBackToDirectorySettings(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.runner.failInstall = true;
        Sandbox.Kit kit = sb.kit("v1.0.0");

        sb.userEnv.set("keep", "1");
        new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        JsonNode j = Json.readTree(sb.userHomeDir.resolve("install.json"));
        assertThat(j.at("/plugins/0/mode").asText()).isEqualTo("directory-settings");
        assertThat(j.at("/plugins/1/mode").asText()).isEqualTo("directory-settings");
        assertThat(sb.said()).contains("directory-settings").contains("--plugin-dir");
        assertThat(sb.userHomeDir.resolve("plugins").resolve("aisdlc").resolve("plugin.json")).isRegularFile();
    }

    @Test
    void theCliDeprecationWarningIsReportedAndRecorded(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.runner.installWarning = "Warning: Direct plugin installs (repos, URLs, local paths) are deprecated."
                + " Only plugin@marketplace installs will be supported in a future release.";
        Sandbox.Kit kit = sb.kit("v1.0.0");

        new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        assertThat(sb.said()).contains("the Copilot CLI says: Warning: Direct plugin installs").contains("Q-042");
        JsonNode j = Json.readTree(sb.userHomeDir.resolve("install.json"));
        assertThat(j.at("/plugins/0/deprecated").asText()).contains("Direct plugin installs");
    }

    @Test
    void standardsAreWrittenWithApplyToIntoTheCopilotHome(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");

        new SetupService(sb.env()).run(new SetupService.Options("x", kit.url(), sb.dist("9.9.9"), true));

        Path file = sb.profile.resolve(".copilot").resolve("instructions").resolve("standards.instructions.md");
        String text = Files.readString(file);
        assertThat(text).startsWith("---\napplyTo: \"**/*.java,**/pom.xml\"\n---\n");
        assertThat(sb.said()).contains("standards written").contains("unconfirmed");
    }

    @Test
    void withoutStandardsNoInstructionFileIsWritten(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");

        new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        assertThat(sb.profile.resolve(".copilot")).doesNotExist();
    }

    @Test
    void withoutAFromFolderSetupUsesTheVersionTheJarBelongsTo(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        // an image: <ProgramData>\aisdlc\<v> with the platform files and bin\aisdlc.jar
        Path image = tmp.resolve("ProgramData").resolve("aisdlc").resolve("7.7.7");
        VersionSource.unzip(sb.dist("7.7.7").resolve("aisdlc-platform-7.7.7.zip"), image);
        FakeRunner.touch(image.resolve("bin").resolve("aisdlc.jar"), "image-jar");
        FakeRunner.touch(image.resolve("bin").resolve("aisdlc-ui.jar"), "image-ui-jar");
        sb.envMap.put("AISDLC_HOME", image.toString());

        int exit = new SetupService(sb.env()).run(options(null, kit.url()));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.jar"))).isEqualTo("image-jar");
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.cmd"))).contains("AISDLC_HOME=" + image);
        JsonNode j = Json.readTree(sb.userHomeDir.resolve("install.json"));
        assertThat(j.get("source").asText()).isEqualTo("image");
        assertThat(j.get("version").asText()).isEqualTo("7.7.7");
        // the image folder is read-only for users: nothing was written under it
        assertThat(image.resolve("bin")).isDirectory();
        assertThat(sb.userHomeDir.resolve("7.7.7")).doesNotExist();
    }

    @Test
    void withNeitherFromNorAnImageSetupExplainsWhat(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.envMap.put("AISDLC_HOME", tmp.resolve("empty").toString());

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(null, "x")))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.getMessage()).contains("--from"));
    }

    @Test
    void setupStopsEarlyWhenTheCopilotCliIsNotFound(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        InstallEnvironment env = new InstallEnvironment(sb.userHome(), sb.profile, sb.runner, sb.userEnv, sb.clock, sb.envMap::get,
                null, l -> ProtocolPing.Result.ok(3), List::of, 21, sb.work, new java.io.PrintWriter(sb.output));

        assertThatThrownBy(() -> new SetupService(env).run(options(sb.dist("9.9.9"), "x")))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("Copilot CLI was not found");
        assertThat(sb.userEnv.writes()).isEmpty();
    }

    @Test
    void aBadTeamNameIsRefused(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);

        assertThatThrownBy(() -> new SetupService(sb.env()).run(new SetupService.Options("../evil", "x", sb.dist("9.9.9"), false)))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("not a usable team name");
    }

    @Test
    void doctorRunsAtTheEndAndItsFailuresGiveExitOne(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        sb.envMap.put("PATH", "");     // java is not on the PATH: the guards check fails
        Sandbox.Kit kit = sb.kit("v1.0.0");

        int exit = new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url()));

        assertThat(exit).isEqualTo(1);
        assertThat(sb.said()).contains("FAIL  guards").contains("doctor: FAILED");
    }
}
