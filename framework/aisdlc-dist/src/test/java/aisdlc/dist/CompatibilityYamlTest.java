package aisdlc.dist;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** {@code platform/compatibility.yaml} has the shape of spec 6.10 and names this build's release. */
class CompatibilityYamlTest {

    private static JsonNode read() throws IOException {
        Path file = Path.of(System.getProperty("aisdlc.platformDir", "../platform")).resolve("compatibility.yaml");
        return new ObjectMapper(new YAMLFactory()).readTree(file.toFile());
    }

    @Test
    void holdsTheKeysOfSection610() throws IOException {
        JsonNode c = read();
        assertThat(c.get("copilotCli")).isNotNull();
        assertThat(c.get("copilotCli").isArray()).isTrue();
        assertThat(c.get("copilotCli").get(0).asText()).isEqualTo("1.0.96");
        assertThat(c.at("/sdk/legacy").asText()).isEqualTo("com.github:copilot-sdk-java:1.0.34");
        assertThat(c.at("/sdk/current").asText()).isEqualTo("com.microsoft:copilot-sdk:2.0.12");
        assertThat(c.at("/protocols/legacy")).extracting(JsonNode::asInt).containsExactly(2, 3);
        assertThat(c.at("/protocols/current")).extracting(JsonNode::asInt).containsExactly(4);
        assertThat(c.at("/java/tool").asInt()).isEqualTo(17);
        assertThat(c.at("/java/service").asInt()).isEqualTo(25);
        assertThat(c.get("springBoot").asText()).isEqualTo("4.0.7");
        assertThat(c.get("validator").asText()).isEqualTo("2.44.9");
    }

    @Test
    void theReleaseIsThisBuildsVersionWithoutSnapshot() throws IOException {
        String version = System.getProperty("aisdlc.version");
        if (version == null) {
            return; // run outside Maven
        }
        assertThat(read().get("release").asText()).isEqualTo(version.replace("-SNAPSHOT", ""));
    }

    /** The Copilot CLI shows the plugin's version, so it has to move with the release. */
    @Test
    void thePluginHasTheSameVersion() throws IOException {
        Path plugin = Path.of(System.getProperty("aisdlc.platformDir", "../platform")).resolve("plugin/plugin.json");
        assertThat(new ObjectMapper().readTree(plugin.toFile()).get("version").asText()).as("java NewVersion.java <version> sets both")
                .isEqualTo(read().get("release").asText());
    }
}
