package aisdlc.dist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * WP37 (1c spec 14.1, 14.5, section 16): {@code aisdlc-dist} holds the real UI jar, and the tool jar still holds no SDK and
 * no Spring (DD-16). Runs in {@code verify}, after the assemblies. The UI jar runs with its two headless modes; neither
 * starts a server, an engine or a model.
 */
class UiJarDistArtefactsTest {

    private static final String VERSION = System.getProperty("aisdlc.version");
    private static final Path DIST = Path.of(System.getProperty("aisdlc.distDir", "target/dist")).toAbsolutePath();
    private static final String LIB = "BOOT-INF/lib/";

    @TempDir
    Path dir;

    private static Path artefact(String name) {
        assumeTrue(VERSION != null, "run through Maven");
        Path p = DIST.resolve(name);
        assertThat(p).as("artefact %s in %s", name, DIST).isRegularFile();
        return p;
    }

    @Test
    void theUiJarIsTheRealSpringBootJarWithBothSdksTheScreensAndTheHeadlessModes() throws IOException {
        Path ui = artefact("aisdlc-ui-" + VERSION + ".jar");
        assertThat(Files.size(ui)).as("a repackaged jar with Spring, Thymeleaf and both SDKs, not a stub").isGreaterThan(10_000_000L);
        try (JarFile jf = new JarFile(ui.toFile())) {
            List<String> names = jf.stream().map(ZipEntry::getName).collect(Collectors.toList());
            List<String> libs = names.stream().filter(n -> n.startsWith(LIB) && n.endsWith(".jar")).map(n -> n.substring(LIB.length()))
                    .toList();
            assertThat(libs).contains("copilot-sdk-java-1.0.34.jar", "copilot-sdk-2.0.12.jar",
                    "aisdlc-copilot-legacy-" + VERSION + ".jar", "aisdlc-copilot-current-" + VERSION + ".jar",
                    "aisdlc-runner-" + VERSION + ".jar");
            assertThat(libs).anyMatch(n -> n.startsWith("spring-webmvc-")).anyMatch(n -> n.startsWith("thymeleaf-"));
            // no engine is bundled (DD-16): runtime\ holds it, for mirror only
            assertThat(libs).noneMatch(n -> n.startsWith("copilot-sdk-runtime"));
            assertThat(names).contains("BOOT-INF/classes/aisdlc/ui/UiApplication.class", "BOOT-INF/classes/aisdlc/ui/probe/UiProbe.class",
                    "BOOT-INF/classes/aisdlc/ui/probe/LoaderPathCheck.class", "BOOT-INF/classes/templates/layout.html",
                    "BOOT-INF/classes/static/app.js");
        }
    }

    @Test
    void theToolJarStillHoldsNoSdkAndNoSpring() throws IOException {
        Path tool = artefact("aisdlc-" + VERSION + ".jar");
        try (JarFile jf = new JarFile(tool.toFile())) {
            List<String> names = jf.stream().map(ZipEntry::getName).toList();
            assertThat(names).as("the install, probe and copilot modules are in the tool jar").contains("aisdlc/install/Doctor.class",
                    "aisdlc/probe/ProbeRunner.class", "aisdlc/copilot/EngineLocator.class");
            assertThat(names).noneMatch(n -> n.startsWith("com/github/copilot/") || n.startsWith("com/microsoft/copilot/")
                    || n.startsWith("org/springframework/") || n.startsWith("org/thymeleaf/") || n.startsWith("org/apache/catalina/")
                    || n.startsWith("org/apache/tomcat/") || n.startsWith("BOOT-INF/") || n.startsWith("aisdlc/ui/")
                    || n.startsWith("aisdlc/copilot/legacy/") || n.startsWith("aisdlc/copilot/current/"));
        }
    }

    /** {@code java -jar <ui jar> <args>} with this PATH (no folder holds a Copilot CLI) and this user home; stdout and stderr. */
    private record Run(int exit, String out, String err) { }

    private Run run(String... args) throws Exception {
        Path ui = artefact("aisdlc-ui-" + VERSION + ".jar");
        Path emptyPath = Files.createDirectories(dir.resolve("empty-path"));
        Path home = dir.resolve("user-home");
        List<String> cmd = new java.util.ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-jar",
                ui.toString()));
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(Files.createDirectories(dir.resolve("work")).toFile());
        pb.environment().put("PATH", emptyPath.toString());
        pb.environment().put("AISDLC_USER_HOME", home.toString());
        pb.environment().remove("AISDLC_HOME");
        pb.environment().remove("AISDLC_TEAM_DIR");
        Path out = dir.resolve("out-" + System.nanoTime() + ".txt");
        Path err = dir.resolve("err-" + System.nanoTime() + ".txt");
        pb.redirectOutput(out.toFile()).redirectError(err.toFile());
        Process p = pb.start();
        boolean ended = p.waitFor(90, TimeUnit.SECONDS);
        if (!ended) {
            p.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }
        Run r = new Run(ended ? p.exitValue() : -1, Files.readString(out, StandardCharsets.UTF_8),
                Files.readString(err, StandardCharsets.UTF_8));
        assertThat(ended).as("the UI jar ended within 90 s: %s", r).isTrue();
        return r;
    }

    @Test
    void theUiJarsProbeModeStartsNoServerAndNamesAMissingCli() throws Exception {
        Run r = run("--probe");

        assertThat(r.exit()).as(r.toString()).isEqualTo(1);
        assertThat(r.out().stripTrailing().lines().count()).as("one JSON line: %s", r).isEqualTo(1);
        JsonNode j = Json.parse(r.out());
        assertThat(j.path("schema").asInt()).isEqualTo(1);
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("sdk").asText()).isEqualTo("legacy");
        assertThat(j.path("source").asText()).isEqualTo("cli");
        assertThat(j.path("failure").path("step").asText()).isEqualTo("locate");
        assertThat(j.path("failure").path("kind").asText()).isEqualTo("NOT_FOUND");
        assertThat(j.path("failure").path("message").asText()).contains("ui.runtime.cliPath");
        assertThat(j.path("problems")).isEmpty();
        // no server, no instance, no log: the user home was not even made
        assertThat(dir.resolve("user-home")).doesNotExist();
    }

    @Test
    void theUiJarsLoaderPathModeNeedsNoSettingsAndReportsNoMarker() throws Exception {
        Run r = run("--check-loader-path");

        assertThat(r.exit()).as(r.toString()).isEqualTo(1);
        JsonNode j = Json.parse(r.out());
        assertThat(j.path("found").asBoolean()).isFalse();
        assertThat(j.path("marker").asText()).isEqualTo("META-INF/aisdlc-loader-marker.txt");
        assertThat(dir.resolve("user-home")).doesNotExist();
    }

    @Test
    void anArgumentThatBelongsToTheWebUiIsRefusedWithAProbe() throws Exception {
        Run r = run("--probe", "--port", "0");

        assertThat(r.exit()).isEqualTo(2);
        assertThat(r.err()).contains("--probe");
    }
}
