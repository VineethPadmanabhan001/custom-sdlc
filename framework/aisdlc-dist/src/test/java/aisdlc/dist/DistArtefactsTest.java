package aisdlc.dist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;

/**
 * The three artefacts in {@code target/dist/} (spec 15.5, DD-16). Runs in {@code verify}, after the assemblies. WP24's
 * install test relies on these names and on the zip holding the platform home at its root.
 */
class DistArtefactsTest {

    private static final String VERSION = System.getProperty("aisdlc.version");
    private static final Path DIST = path("aisdlc.distDir", "target/dist");
    private static final Path PLATFORM = path("aisdlc.platformDir", "../platform").normalize();
    private static final List<String> PLATFORM_PARTS =
            List.of("instructions", "templates", "guards", "plugin", "probes", "samples");
    private static final Set<String> PLATFORM_FILES = Set.of("platform.yaml", "compatibility.yaml");

    private static Path path(String property, String fallback) {
        return Path.of(System.getProperty(property, fallback)).toAbsolutePath();
    }

    private static Path artefact(String name) {
        Path p = DIST.resolve(name);
        assertThat(p).as("artefact %s in %s", name, DIST).isRegularFile();
        return p;
    }

    @Test
    void theDistFolderHoldsExactlyTheThreeArtefacts() throws IOException {
        assumeTrue(VERSION != null, "run through Maven");
        try (Stream<Path> s = Files.list(DIST)) {
            Set<String> names = s.map(p -> p.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new));
            assertThat(names).containsExactlyInAnyOrder("aisdlc-platform-" + VERSION + ".zip",
                    "aisdlc-" + VERSION + ".jar", "aisdlc-ui-" + VERSION + ".jar");
        }
    }

    @Test
    void thePlatformZipHoldsThePlatformHomeAtItsRoot() throws IOException {
        assumeTrue(VERSION != null, "run through Maven");
        Set<String> inZip = new TreeSet<>();
        try (ZipFile zip = new ZipFile(artefact("aisdlc-platform-" + VERSION + ".zip").toFile())) {
            zip.stream().filter(e -> !e.isDirectory()).map(ZipEntry::getName).forEach(inZip::add);
        }
        assertThat(inZip).contains("platform.yaml", "compatibility.yaml", "plugin/plugin.json",
                "instructions/platform.instructions.md", "guards/guard.ps1", "templates/microskill/SKILL.md",
                "samples/team-kit/knowledge/integration-carrier-gateway/SKILL.md");
        assertThat(inZip).noneMatch(n -> n.startsWith("/") || n.contains("target/") || n.startsWith("platform/"));
        assertThat(inZip).allMatch(n -> PLATFORM_FILES.contains(n) || PLATFORM_PARTS.contains(n.substring(0, n.indexOf('/'))));

        // everything in the included parts of platform/ is in the zip, and nothing else is
        Set<String> onDisk = new TreeSet<>();
        for (String f : PLATFORM_FILES) {
            if (Files.isRegularFile(PLATFORM.resolve(f))) {
                onDisk.add(f);
            }
        }
        for (String part : PLATFORM_PARTS) {
            Path root = PLATFORM.resolve(part);
            if (Files.isDirectory(root)) {
                try (Stream<Path> w = Files.walk(root)) {
                    w.filter(Files::isRegularFile).filter(p -> !p.toString().replace('\\', '/').contains("/target/"))
                            .forEach(p -> onDisk.add(PLATFORM.relativize(p).toString().replace('\\', '/')));
                }
            }
        }
        assertThat(inZip).isEqualTo(onDisk);
    }

    @Test
    void thePlatformZipHoldsTheFileInTheSameBytes() throws IOException {
        assumeTrue(VERSION != null, "run through Maven");
        try (ZipFile zip = new ZipFile(artefact("aisdlc-platform-" + VERSION + ".zip").toFile())) {
            byte[] inZip = zip.getInputStream(zip.getEntry("compatibility.yaml")).readAllBytes();
            assertThat(inZip).isEqualTo(Files.readAllBytes(PLATFORM.resolve("compatibility.yaml")));
        }
    }

    @Test
    void theToolJarIsTheShadedCliJar() throws IOException {
        assumeTrue(VERSION != null, "run through Maven");
        try (JarFile jar = new JarFile(artefact("aisdlc-" + VERSION + ".jar").toFile())) {
            Manifest mf = jar.getManifest();
            assertThat(mf.getMainAttributes().getValue("Main-Class")).isEqualTo("aisdlc.cli.Main");
            assertThat(jar.getEntry("aisdlc/cli/Main.class")).isNotNull();
            // shaded: a dependency's classes are inside
            assertThat(jar.getEntry("picocli/CommandLine.class")).isNotNull();
            assertThat(jar.getEntry("aisdlc/core/Json.class")).isNotNull();
        }
    }

    @Test
    void theUiJarPrintsItsVersionAndExitsZero() throws Exception {
        assumeTrue(VERSION != null, "run through Maven");
        Path jar = artefact("aisdlc-ui-" + VERSION + ".jar");
        try (JarFile jf = new JarFile(jar.toFile())) {
            // slice 1c, 14.1 (WP27): Spring Boot's repackaged jar, which starts aisdlc.ui.UiApplication
            assertThat(jf.getManifest().getMainAttributes().getValue("Main-Class"))
                    .isEqualTo("org.springframework.boot.loader.launch.PropertiesLauncher");
            assertThat(jf.getManifest().getMainAttributes().getValue("Start-Class")).isEqualTo("aisdlc.ui.UiApplication");
        }
        // B-2 (WP33): --version prints the version and exits 0 without starting the server
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Path log = Files.createTempFile("aisdlc-ui-run", ".log");
        try {
            Process p = new ProcessBuilder(java, "-jar", jar.toString(), "--version").redirectErrorStream(true)
                    .redirectOutput(log.toFile()).start();
            boolean ended = p.waitFor(60, TimeUnit.SECONDS);
            if (!ended) {
                p.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
            String out = Files.readString(log, StandardCharsets.UTF_8).replace("\r\n", "\n");
            assertThat(ended).as("the UI jar ended within 60 s; output: %s", out).isTrue();
            assertThat(p.exitValue()).isZero();
            assertThat(out).isEqualTo("aisdlc-ui " + VERSION + "\n");
        } finally {
            Files.deleteIfExists(log);
        }
    }
}
