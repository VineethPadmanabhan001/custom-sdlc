package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Locations;
import aisdlc.core.TextFiles;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Section 4: the ui.* keys from the platform levels only; mirror with legacy refused. */
class UiSettingsTest {

    @TempDir
    Path dir;

    private Locations locations() {
        return Locations.of(dir.resolve("platform"), dir.resolve("team"), dir.resolve("user"));
    }

    @Test
    void theBuiltInDefaults() {
        UiSettings s = UiSettings.load(locations()).requireValid();
        assertThat(s.port()).isZero();
        assertThat(s.openBrowser()).isTrue();
        assertThat(s.sdk()).isEqualTo("legacy");
        assertThat(s.runtimeSource()).isEqualTo("cli");
        assertThat(s.cliPath()).isEmpty();
        assertThat(s.runtimeMode()).isEqualTo("in-process");
        assertThat(s.agentStepTimeoutMinutes()).isZero();
        assertThat(s.disabledMcpServers()).containsExactly("github-mcp-server", "githubiq");
        assertThat(s.activityItems()).isEqualTo(2000);
        assertThat(s.activityOutputLines()).isEqualTo(500);
    }

    @Test
    void platformYamlThenTheProbeLayer() {
        TextFiles.write(dir.resolve("platform/platform.yaml"), "ui:\n  port: 8123\n  openBrowser: false\n  sdk: legacy\n");
        TextFiles.write(dir.resolve("user/platform.local.yaml"), "ui:\n  sdk: current\n");
        UiSettings s = UiSettings.load(locations()).requireValid();
        assertThat(s.port()).isEqualTo(8123);
        assertThat(s.openBrowser()).isFalse();
        assertThat(s.sdk()).isEqualTo("current");
    }

    /** Review fix M8: the O-59 fallback, which doctor --probe check 9 may write to the probe layer. */
    @Test
    void pluginFoldersIsInstallByDefaultAndTheProbeLayerMaySetNone() {
        assertThat(UiSettings.load(locations()).requireValid().pluginFolders()).isEqualTo("install");
        TextFiles.write(dir.resolve("user/platform.local.yaml"), "ui:\n  runtime:\n    pluginFolders: none\n");
        UiSettings s = UiSettings.load(locations()).requireValid();
        assertThat(s.pluginFolders()).isEqualTo("none");
        assertThat(s.warnings()).isEmpty();
        TextFiles.write(dir.resolve("user/platform.local.yaml"), "ui:\n  runtime:\n    pluginFolders: some\n");
        assertThatThrownBy(() -> UiSettings.load(locations()).requireValid())
                .hasMessageContaining("ui.runtime.pluginFolders must be 'install' or 'none'");
    }

    @Test
    void theTeamKitCannotSetAUiKey() {
        TextFiles.write(dir.resolve("team/team.yaml"), "ui:\n  port: 9999\n  openBrowser: false\n");
        UiSettings s = UiSettings.load(locations());
        assertThat(s.port()).isZero();
        assertThat(s.openBrowser()).isTrue();
    }

    @Test
    void mirrorWithLegacyIsRefusedAndTheFixNamed() {
        TextFiles.write(dir.resolve("platform/platform.yaml"), "ui:\n  sdk: legacy\n  runtime:\n    source: mirror\n");
        UiSettings s = UiSettings.load(locations());
        assertThatThrownBy(s::requireValid).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("ui.runtime.source: mirror needs ui.sdk: current")
                .hasMessageContaining("ui.runtime.source: cli")
                .satisfies(e -> assertThat(((AisdlcException) e).exitCode()).isEqualTo(AisdlcException.USAGE));
    }

    @Test
    void mirrorWithCurrentIsAccepted() {
        TextFiles.write(dir.resolve("platform/platform.yaml"),
                "ui:\n  sdk: current\n  runtime:\n    source: mirror\n    mode: spawned\n");
        assertThat(UiSettings.load(locations()).requireValid().runtimeMode()).isEqualTo("spawned");
    }

    @Test
    void unknownWordsAreRefused() {
        TextFiles.write(dir.resolve("platform/platform.yaml"), "ui:\n  sdk: newest\n");
        assertThatThrownBy(() -> UiSettings.load(locations()).requireValid()).hasMessageContaining("ui.sdk");
        TextFiles.write(dir.resolve("platform/platform.yaml"), "ui:\n  runtime:\n    source: cloud\n");
        assertThatThrownBy(() -> UiSettings.load(locations()).requireValid()).hasMessageContaining("ui.runtime.source");
        TextFiles.write(dir.resolve("platform/platform.yaml"), "ui:\n  port: 70000\n");
        assertThatThrownBy(() -> UiSettings.load(locations()).requireValid()).hasMessageContaining("ui.port");
    }
}
