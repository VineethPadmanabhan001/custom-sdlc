package aisdlc.ui.probe;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.ui.BrowserOpener;
import aisdlc.ui.InstanceFile;
import aisdlc.ui.UiLauncher;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L14's mode of the UI jar, {@code --check-loader-path}, in this JVM: a class loader with and without a marker jar. */
class LoaderPathCheckTest {

    @TempDir
    Path dir;

    static Path markerJar(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new JarEntry(LoaderPathCheck.MARKER));
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return file;
    }

    @Test
    void aMarkerOnTheClassPathIsFound() throws IOException {
        Path jar = markerJar(dir.resolve("runtime").resolve("marker.jar"), "marker of the test\nsecond line");
        try (URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
            LoaderPathCheck.Result r = LoaderPathCheck.run(loader, dir.resolve("runtime").toString());

            assertThat(r.ok()).isTrue();
            JsonNode j = Json.parse(r.text());
            assertThat(j.path("ok").asBoolean()).isTrue();
            assertThat(j.path("found").asBoolean()).isTrue();
            assertThat(j.path("text").asText()).isEqualTo("marker of the test");
            assertThat(j.path("loaderPath").asText()).isEqualTo(dir.resolve("runtime").toString());
            assertThat(j.path("locations")).hasSize(1);
            assertThat(r.text().lines().count()).isEqualTo(1);
        }
    }

    @Test
    void noMarkerIsNotOk() throws IOException {
        try (URLClassLoader loader = new URLClassLoader(new URL[0], null)) {
            LoaderPathCheck.Result r = LoaderPathCheck.run(loader, null);

            assertThat(r.ok()).isFalse();
            JsonNode j = Json.parse(r.text());
            assertThat(j.path("found").asBoolean()).isFalse();
            assertThat(j.path("text").isNull()).isTrue();
            assertThat(j.path("loaderPath").isNull()).isTrue();
            assertThat(j.path("locations")).isEmpty();
        }
    }

    @Test
    void theLauncherModeStartsNoServerAndExitsOneWithoutAMarker() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        UiLauncher launcher = new UiLauncher(name -> null, dir, Clock.system(), BrowserOpener.system(),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(new ByteArrayOutputStream()),
                InstanceFile.Liveness.system(), ctx -> { });

        UiLauncher.Outcome o = launcher.launch(new String[] {"--check-loader-path"});

        assertThat(o).isEqualTo(new UiLauncher.Exited(1));
        JsonNode j = Json.parse(out.toString(StandardCharsets.UTF_8));
        assertThat(j.path("ok").asBoolean()).isFalse();
        assertThat(j.path("marker").asText()).isEqualTo("META-INF/aisdlc-loader-marker.txt");
        assertThat(dir).as("no user home or log was made").isEmptyDirectory();
    }
}
