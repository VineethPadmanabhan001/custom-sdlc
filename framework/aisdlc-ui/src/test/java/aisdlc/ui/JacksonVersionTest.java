package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.Version;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * O-55: the UI's class path holds one Jackson 2 version, the parent's {@code jackson.version} (2.23.0, what both SDKs ask
 * for), and not the 2.21.4 of Spring Boot's BOM. Each Jackson 2 module reports its own version in {@code PackageVersion}.
 * Spring MVC's Jackson 3 ({@code tools.jackson}) is another package and is not checked here.
 */
class JacksonVersionTest {

    /** The O-55 decision. The POM passes its {@code jackson.version}, so a change there shows here. */
    private static final String DECIDED = "2.23.0";

    /** Every Jackson 2 module on the UI's class path: the jar's own (core), the legacy SDK's and the current SDK's. */
    private static final List<String> PACKAGE_VERSIONS = List.of(
            "com.fasterxml.jackson.core.json.PackageVersion",
            "com.fasterxml.jackson.databind.cfg.PackageVersion",
            "com.fasterxml.jackson.dataformat.yaml.PackageVersion",
            "com.fasterxml.jackson.datatype.jsr310.PackageVersion",
            "com.fasterxml.jackson.datatype.jdk8.PackageVersion");

    @Test
    void thePomsJacksonVersionIsTheDecidedOne() {
        assertThat(System.getProperty("aisdlc.jacksonVersion", DECIDED)).isEqualTo(DECIDED);
    }

    @Test
    void everyJackson2ModuleReportsTheSameVersion() throws Exception {
        Map<String, String> found = new LinkedHashMap<>();
        for (String name : PACKAGE_VERSIONS) {
            Version v = (Version) Class.forName(name).getField("VERSION").get(null);
            found.put(v.getGroupId() + ":" + v.getArtifactId(), v.toString());
        }
        assertThat(found).hasSize(PACKAGE_VERSIONS.size());
        assertThat(found.values()).as("Jackson 2 versions on the UI's class path: %s", found).containsOnly(DECIDED);
    }

    @Test
    void theAnnotationsAreTheSameMinorVersion() {
        // jackson-annotations has no PackageVersion; since 2.20 its version has no patch number (2.23)
        String annotations = JsonProperty.class.getPackage().getImplementationVersion();
        assertThat(annotations).isEqualTo(DECIDED.substring(0, DECIDED.lastIndexOf('.')));
    }
}
