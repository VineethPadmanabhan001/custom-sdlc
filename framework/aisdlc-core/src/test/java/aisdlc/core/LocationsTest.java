package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocationsTest {

    @TempDir
    Path tmp;

    @Test
    void envVariablesWin() {
        Map<String, String> env = Map.of("AISDLC_HOME", tmp.resolve("h").toString(), "AISDLC_TEAM_DIR", tmp.resolve("t").toString());
        Locations l = Locations.from(env::get);
        assertThat(l.platformHome()).isEqualTo(tmp.resolve("h").toAbsolutePath().normalize());
        assertThat(l.teamDir()).isEqualTo(tmp.resolve("t").toAbsolutePath().normalize());
        assertThat(l.platformFile("platform.yaml")).isEqualTo(l.platformHome().resolve("platform.yaml"));
        assertThat(l.teamFile("team.yaml")).isEqualTo(l.teamDir().resolve("team.yaml"));
    }

    @Test
    void aSystemPropertyOfTheSameNameWinsOverTheEnvironment() {
        System.setProperty("AISDLC_TEAM_DIR", tmp.resolve("team-from-property").toString());
        try {
            assertThat(Locations.fromEnvironment().teamDir()).isEqualTo(tmp.resolve("team-from-property").toAbsolutePath().normalize());
        } finally {
            System.clearProperty("AISDLC_TEAM_DIR");
        }
    }

    @Test
    void teamKitIsOptionalAndBlankValuesCountAsUnset() {
        Locations l = Locations.from(n -> "AISDLC_TEAM_DIR".equals(n) ? "  " : null);
        assertThat(l.teamDir()).isNull();
        assertThat(l.teamFile("team.yaml")).isNull();
    }

    @Test
    void withoutEnvAndNotRunningFromAJarThereIsNoPlatformHome() {
        // tests run from target/classes, not from a jar
        assertThat(Locations.from(n -> null).platformHome()).isNull();
        assertThat(Locations.of(null, null).platformFile("x")).isNull();
    }
}
