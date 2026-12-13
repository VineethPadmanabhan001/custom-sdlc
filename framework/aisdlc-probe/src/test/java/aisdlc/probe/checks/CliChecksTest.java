package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ProcessRunner;
import aisdlc.install.InstallRecord;
import aisdlc.probe.Fx;
import aisdlc.probe.Outcome;
import aisdlc.probe.Status;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks 5 and 8: what the CLI says about plugins and about itself. */
class CliChecksTest {

    // ---- check 5 ----

    @Test
    void anInstalledPluginIsListedAndItsFolderIsACopy(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "Installed plugins:\n  aisdlc (0.1.0)\n"), "plugin", "list");
        Files.createDirectories(fx.profile.resolve(".copilot/installed-plugins/_direct/aisdlc"));
        InstallRecord r = new InstallRecord();
        InstallRecord.Plugin p = new InstallRecord.Plugin();
        p.name = "aisdlc";
        p.mode = InstallRecord.MODE_INSTALLED;
        r.plugins.add(p);
        r.write(fx.userHome().installJson());

        Outcome o = new PluginCopyProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("listed by `plugin list`").contains("a copy").contains("install.json says mode installed");
        assertThat(fx.runner.callsWith("plugin", "list").get(0).command()).contains("--no-auto-update");
    }

    @Test
    void aPluginThatIsNotListedFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "Installed plugins:\n  aisdlc-spike (0.0.1)\n"), "plugin", "list");

        Outcome o = new PluginCopyProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("does not name aisdlc").contains("aisdlc setup");
    }

    @Test
    void aFailingPluginListFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(1, "boom"), "plugin", "list");

        assertThat(new PluginCopyProbe().run(fx.ctx()).status()).isEqualTo(Status.FAIL);
    }

    @Test
    void withNoInstalledFolderTheCopyQuestionIsLeftOpenAndSaid(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "aisdlc"), "plugin", "list");

        Outcome o = new PluginCopyProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("whether it is a copy is not shown");
    }

    // ---- check 8 ----

    @Test
    void aPinnedCliAtTheTestedVersionPasses(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "GitHub Copilot CLI 1.0.96.\n"), "--version");
        fx.userEnv.set("COPILOT_AUTO_UPDATE", "false");
        fx.envMap.put("COPILOT_AUTO_UPDATE", "false");

        Outcome o = new CliSettingsProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("CLI 1.0.96 with --no-auto-update").contains("among the tested versions");
        assertThat(fx.runner.callsWith("--version").get(0).command()).contains("--no-auto-update");
        // the CLI is never started without the flag
        assertThat(fx.runner.callsWith("copilot")).allSatisfy(c -> assertThat(c.command()).contains("--no-auto-update"));
    }

    @Test
    void autoUpdateNotSetInTheUserEnvironmentFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "GitHub Copilot CLI 1.0.96.\n"), "--version");

        Outcome o = new CliSettingsProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("not set").contains("aisdlc setup");
    }

    @Test
    void aShellStartedBeforeTheSettingIsSaidSo(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "GitHub Copilot CLI 1.0.96.\n"), "--version");
        fx.userEnv.set("COPILOT_AUTO_UPDATE", "false");

        Outcome o = new CliSettingsProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("started before it was set");
    }

    @Test
    void aVersionThatWasNotTestedFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "GitHub Copilot CLI 1.0.125.\n"), "--version");
        fx.userEnv.set("COPILOT_AUTO_UPDATE", "false");

        Outcome o = new CliSettingsProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("NOT among the tested versions [1.0.96]");
    }

    @Test
    void withoutCompatibilityYamlTheVersionIsOnlyReported(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        Files.delete(fx.platform.resolve("compatibility.yaml"));
        fx.runner.onArgs(ProcessRunner.Result.of(0, "GitHub Copilot CLI 1.0.96.\n"), "--version");
        fx.userEnv.set("COPILOT_AUTO_UPDATE", "false");

        Outcome o = new CliSettingsProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.INFO);
        assertThat(o.evidence()).contains("no compatibility.yaml");
    }

    @Test
    void aCliThatGivesNoVersionFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "nonsense"), "--version");

        assertThat(new CliSettingsProbe().run(fx.ctx()).status()).isEqualTo(Status.FAIL);
    }

}
