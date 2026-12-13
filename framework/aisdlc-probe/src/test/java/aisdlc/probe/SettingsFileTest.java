package aisdlc.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettingsFileTest {

    @Test
    void theProbeKeysAreExactlyTheConfigurationLayersKeys() {
        for (String k : new String[] {"guards.form", "network.route", "watch.source", "ui.sdk", "ui.runtime.source", "ui.runtime.cliPath",
                "models.tiers.strong", "models.tiers.standard", "precheck.inStep"}) {
            assertThat(SettingsFile.isProbeKey(k)).as(k).isTrue();
        }
        for (String k : new String[] {"precheck.timeoutMinutes", "contract.tests", "models.agents.planner", "models.tiers", "ui.runtime.",
                "network.docsHosts", "build.javaHome", "guards.fixed.x"}) {
            assertThat(SettingsFile.isProbeKey(k)).as(k).isFalse();
        }
    }

    @Test
    void writingMergesIntoTheExistingFile(@TempDir Path tmp) {
        Path f = tmp.resolve("platform.local.yaml");
        TextFiles.write(f, "ui:\n  sdk: current\nguards:\n  form: powershell\n");

        SettingsFile.write(f, Map.of("ui.sdk", "legacy", "models.tiers.strong", "claude-opus-5.5"), "20261213-100000");

        Map<String, Object> m = Json.readYamlMap(f);
        assertThat(((Map<?, ?>) m.get("ui")).get("sdk")).isEqualTo("legacy");
        assertThat(((Map<?, ?>) m.get("guards")).get("form")).isEqualTo("powershell");
        assertThat(((Map<?, ?>) ((Map<?, ?>) m.get("models")).get("tiers")).get("strong")).isEqualTo("claude-opus-5.5");
    }

    @Test
    void changesListsOnlyWhatDiffers(@TempDir Path tmp) {
        Path f = tmp.resolve("platform.local.yaml");
        SettingsFile.write(f, Map.of("ui.sdk", "legacy"), "s");

        assertThat(SettingsFile.changes(f, Map.of("ui.sdk", "legacy"))).isEmpty();
        assertThat(SettingsFile.changes(f, Map.of("ui.sdk", "current", "network.route", "java"))).containsOnlyKeys("ui.sdk", "network.route");
    }

    @Test
    void aFileThatCannotBeReadIsLeftAsItIs(@TempDir Path tmp) throws Exception {
        Path f = tmp.resolve("platform.local.yaml");
        TextFiles.write(f, "ui: [unclosed\n");

        assertThatThrownBy(() -> SettingsFile.write(f, Map.of("ui.sdk", "legacy"), "s")).isInstanceOf(RuntimeException.class);

        assertThat(Files.readString(f)).isEqualTo("ui: [unclosed\n");
    }

    @Test
    void aKeyThatIsNotAProbeKeyIsRefused(@TempDir Path tmp) {
        assertThatThrownBy(() -> SettingsFile.write(tmp.resolve("x.yaml"), Map.of("precheck.timeoutMinutes", "60"), "s"))
                .hasMessageContaining("not a probe key");
        assertThat(tmp.resolve("x.yaml")).doesNotExist();
    }
}
