package aisdlc.copilot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Section 1 and O-56, O-90 for this module: it uses no SDK, never the SDK's approve-all handler, depends on no UI or
 * runner class, and registers no provider (so no setting can select the fake engine).
 */
class SourceScanTest {

    private static final Path MODULE = Path.of(System.getProperty("basedir", ".")).toAbsolutePath().normalize();

    @Test
    void noSdkIsUsed() throws IOException {
        Pattern sdk = Pattern.compile("com\\.(github|microsoft)\\.copilot\\.[A-Za-z*]");
        List<Path> files = CopilotEngineContract.javaFiles(MODULE.resolve("src"));
        assertThat(files).hasSizeGreaterThan(10);
        for (Path f : files) {
            assertThat(sdk.matcher(CopilotEngineContract.code(f)).find()).as(f.toString()).isFalse();
        }
    }

    @Test
    void theApproveAllHandlerIsNeverUsed() throws IOException {
        Pattern p = Pattern.compile("\\b" + "APPROVE" + "_ALL\\b");
        for (Path f : CopilotEngineContract.javaFiles(MODULE.resolve("src"))) {
            assertThat(p.matcher(CopilotEngineContract.code(f)).find()).as(f.toString()).isFalse();
        }
    }

    @Test
    void theMainCodeUsesOnlyCoreAndJackson() throws IOException {
        Pattern imports = Pattern.compile("(?m)^import\\s+(static\\s+)?([\\w.]+)");
        for (Path f : CopilotEngineContract.javaFiles(MODULE.resolve("src/main/java"))) {
            Matcher m = imports.matcher(CopilotEngineContract.code(f));
            while (m.find()) {
                String name = m.group(2);
                assertThat(name.startsWith("java.") || name.startsWith("aisdlc.core.")
                        || name.startsWith("aisdlc.copilot.") || name.startsWith("com.fasterxml.jackson."))
                        .as(f.getFileName() + " imports " + name).isTrue();
            }
        }
    }

    @Test
    void noProviderIsRegisteredHere() {
        String services = "META-INF/services/" + CopilotEngineProvider.class.getName();
        assertThat(MODULE.resolve("src/main/resources").resolve(services)).doesNotExist();
        assertThat(MODULE.resolve("src/test/resources").resolve(services)).doesNotExist();
        assertThat(Files.exists(MODULE.resolve("pom.xml"))).isTrue();
    }
}
