package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UserHomeTest {

    @TempDir
    Path tmp;

    @Test
    void theExplicitVariableWinsOverLocalAppData() {
        UserHome h = UserHome.from(Map.of("AISDLC_USER_HOME", tmp.resolve("uh").toString(),
                "LOCALAPPDATA", tmp.resolve("local").toString())::get);
        assertThat(h.root()).isEqualTo(tmp.resolve("uh").toAbsolutePath().normalize());
    }

    @Test
    void localAppDataGivesItsAisdlcFolder() {
        UserHome h = UserHome.from(Map.of("LOCALAPPDATA", tmp.resolve("local").toString())::get);
        assertThat(h.root()).isEqualTo(tmp.resolve("local").resolve("aisdlc").toAbsolutePath().normalize());
    }

    @Test
    void aLookupThatKnowsNothingFindsNoUserHome() {
        assertThat(UserHome.from(name -> null)).isNull();
        assertThat(UserHome.from(Map.of("AISDLC_USER_HOME", "  ")::get)).isNull();
    }

    @Test
    void theLayoutMatchesTheSpec() {
        UserHome h = UserHome.of(tmp);
        assertThat(h.binDir()).isEqualTo(tmp.toAbsolutePath().normalize().resolve("bin"));
        assertThat(h.stableJar().toString()).endsWith("bin" + java.io.File.separator + "aisdlc.jar");
        assertThat(h.installJson().getFileName().toString()).isEqualTo("install.json");
        assertThat(h.reposJson().getFileName().toString()).isEqualTo("repos.json");
        assertThat(h.platformLocalYaml().getFileName().toString()).isEqualTo("platform.local.yaml");
        assertThat(h.pluginDir("aisdlc")).isEqualTo(h.root().resolve("plugins").resolve("aisdlc"));
        assertThat(h.probeRun("20261213-101500")).isEqualTo(h.root().resolve("probe").resolve("20261213-101500"));
    }

    @Test
    void theUiLayoutMatchesSlice1cSection3() {
        UserHome h = UserHome.of(tmp);
        Path root = tmp.toAbsolutePath().normalize();
        assertThat(h.uiJar()).isEqualTo(root.resolve("bin").resolve("aisdlc-ui.jar"));
        assertThat(h.runtimeDir()).isEqualTo(root.resolve("runtime"));
        assertThat(h.uiDir()).isEqualTo(root.resolve("ui"));
        assertThat(h.uiInstanceFile()).isEqualTo(root.resolve("ui").resolve("instance.json"));
        assertThat(h.uiLog()).isEqualTo(root.resolve("ui").resolve("ui.log"));
        assertThat(h.launchDir()).isEqualTo(root.resolve("ui").resolve("launch"));
        assertThat(h.launchFile("0a1b2c3d4e5f6789")).isEqualTo(root.resolve("ui").resolve("launch").resolve("0a1b2c3d4e5f6789.json"));
    }

    @Test
    void aLaunchFileNameNeverLeavesItsFolder() {
        UserHome h = UserHome.of(tmp);
        for (String bad : new String[] {null, "", "..", "../x", "a/b", "a\\b", "a.json", "x y"}) {
            assertThatThrownBy(() -> h.launchFile(bad)).as(String.valueOf(bad)).isInstanceOf(AisdlcException.class);
        }
    }

    @Test
    void fromEnvironmentAlwaysGivesAFolder() {
        System.setProperty("AISDLC_USER_HOME", tmp.toString());
        try {
            assertThat(UserHome.fromEnvironment().root()).isEqualTo(tmp.toAbsolutePath().normalize());
            assertThat(Locations.fromEnvironment().userHome()).isEqualTo(tmp.toAbsolutePath().normalize());
        } finally {
            System.clearProperty("AISDLC_USER_HOME");
        }
        assertThat(UserHome.fromEnvironment()).isNotNull();
    }
}
