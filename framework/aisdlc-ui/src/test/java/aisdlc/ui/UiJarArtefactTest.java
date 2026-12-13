package aisdlc.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.Test;

/**
 * The repackaged {@code aisdlc-ui-<v>.jar} (slice 1c, section 14.1). Runs in {@code verify}, after Spring Boot's
 * {@code repackage}. Tests named {@code *ArtefactTest} run there. Running the jar is {@code aisdlc-dist}'s test.
 */
class UiJarArtefactTest {

    private static final String VERSION = System.getProperty("aisdlc.version");
    private static final String JACKSON = System.getProperty("aisdlc.jacksonVersion", "2.23.0");
    private static final String LIB = "BOOT-INF/lib/";
    /** A Jackson 2 jar in BOOT-INF/lib; Spring MVC's Jackson 3 jars have the same names with a 3.x version. */
    private static final Pattern JACKSON_2 = Pattern.compile("jackson-[a-z0-9-]+?-(2\\.[0-9.]+)\\.jar");

    private static Path jar() {
        assumeTrue(VERSION != null, "run through Maven");
        Path p = Path.of(System.getProperty("aisdlc.uiJar"));
        assertThat(p).isRegularFile();
        assertThat(p.getFileName().toString()).isEqualTo("aisdlc-ui-" + VERSION + ".jar");
        return p;
    }

    private static List<String> libs(JarFile jf) {
        return jf.stream().map(ZipEntry::getName).filter(n -> n.startsWith(LIB) && n.endsWith(".jar"))
                .map(n -> n.substring(LIB.length())).toList();
    }

    @Test
    void theManifestStartsUiApplicationThroughPropertiesLauncher() throws IOException {
        try (JarFile jf = new JarFile(jar().toFile())) {
            Attributes main = jf.getManifest().getMainAttributes();
            // ZIP layout: PropertiesLauncher, which honours -Dloader.path (14.2)
            assertThat(main.getValue("Main-Class")).isEqualTo("org.springframework.boot.loader.launch.PropertiesLauncher");
            assertThat(main.getValue("Start-Class")).isEqualTo("aisdlc.ui.UiApplication");
            assertThat(main.getValue("Implementation-Title")).isEqualTo("aisdlc-ui");
            assertThat(main.getValue("Implementation-Version")).isEqualTo(VERSION);
            assertThat(jf.getEntry("BOOT-INF/classes/aisdlc/ui/UiApplication.class")).isNotNull();
            assertThat(jf.getEntry("org/springframework/boot/loader/launch/PropertiesLauncher.class")).isNotNull();
        }
    }

    @Test
    void theJarHoldsBothSdksAndOneJackson2Version() throws IOException {
        try (JarFile jf = new JarFile(jar().toFile())) {
            List<String> libs = libs(jf);
            assertThat(libs).contains("copilot-sdk-java-1.0.34.jar", "copilot-sdk-2.0.12.jar",
                    "aisdlc-copilot-legacy-" + VERSION + ".jar", "aisdlc-copilot-current-" + VERSION + ".jar",
                    "aisdlc-runner-" + VERSION + ".jar", "jackson-databind-" + JACKSON + ".jar");
            String minor = JACKSON.substring(0, JACKSON.lastIndexOf('.'));
            for (String lib : libs) {
                Matcher m = JACKSON_2.matcher(lib);
                if (m.matches()) {
                    assertThat(m.group(1)).as(lib).isIn(JACKSON, minor);
                }
            }
        }
    }

    @Test
    void theJarHoldsNoLibraryOutsideO53AndNoEngine() throws IOException {
        try (JarFile jf = new JarFile(jar().toFile())) {
            assertThat(libs(jf)).noneMatch(n -> n.contains("spring-security") || n.contains("actuator")
                    || n.contains("devtools") || n.contains("webjars") || n.contains("jarmode")
                    // no engine is bundled (DD-16): mirror fetches it into <user home>\runtime (14.2)
                    || n.startsWith("copilot-sdk-runtime"));
            // the eval-only permission broker never reaches the UI (O-82)
            assertThat(libs(jf)).noneMatch(n -> n.startsWith("aisdlc-evals"));
            assertThat(jf.stream().map(ZipEntry::getName)).noneMatch(n -> n.startsWith("BOOT-INF/classes/aisdlc/evals/"));
        }
    }
}
