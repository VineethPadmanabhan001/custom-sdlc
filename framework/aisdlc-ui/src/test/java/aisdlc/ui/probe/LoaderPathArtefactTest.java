package aisdlc.ui.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Laptop check L14 (slice 1c section 13.4; decisions log, "Not confirmed until the VDI"): the packaged jar honours
 * {@code -Dloader.path=<folder>}. The real {@code aisdlc-ui-<v>.jar} runs with its {@code --check-loader-path} mode and a
 * folder that holds a marker jar. There is no engine, no model and no network, and no server starts.
 *
 * <p>Tagged {@code it}: it starts a JVM on the repackaged jar, so it runs in {@code verify} only with {@code -Pit}
 * (the parent excludes the group by default; B-1). The name {@code *ArtefactTest} runs it after {@code repackage}.
 */
@Tag("it")
class LoaderPathArtefactTest {

    private static final String VERSION = System.getProperty("aisdlc.version");

    @TempDir
    Path dir;

    private static Path uiJar() {
        assumeTrue(VERSION != null && System.getProperty("aisdlc.uiJar") != null, "run through Maven");
        Path p = Path.of(System.getProperty("aisdlc.uiJar"));
        assertThat(p).isRegularFile();
        return p;
    }

    private record Run(int exit, String output) {
        JsonNode json() {
            return Json.parse(output.stripTrailing());
        }
    }

    /** {@code java [-Dloader.path=<value>] -jar <ui jar> --check-loader-path}, in an empty working folder. */
    private Run run(String loaderPath) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (loaderPath != null) {
            cmd.add("-Dloader.path=" + loaderPath);
        }
        cmd.add("-jar");
        cmd.add(uiJar().toString());
        cmd.add("--check-loader-path");
        Path work = Files.createDirectories(dir.resolve("work"));
        Path log = dir.resolve("run-" + System.nanoTime() + ".log");
        Process p = new ProcessBuilder(cmd).directory(work.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean ended = p.waitFor(90, TimeUnit.SECONDS);
        if (!ended) {
            p.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }
        String out = Files.readString(log, StandardCharsets.UTF_8);
        assertThat(ended).as("the UI jar ended within 90 s; output: %s", out).isTrue();
        return new Run(p.exitValue(), out);
    }

    @Test
    void aFolderOnLoaderPathPutsItsJarsOnTheClassPath() throws Exception {
        Path runtime = dir.resolve("runtime");
        LoaderPathCheckTest.markerJar(runtime.resolve("copilot-sdk-runtime-0.0.0-win32-x64.jar"), "marker jar in the folder");

        Run r = run(runtime.toString());

        assertThat(r.exit()).as("a folder as loader.path (the cmd's form): %s", r.output()).isZero();
        assertThat(r.json().path("found").asBoolean()).isTrue();
        assertThat(r.json().path("text").asText()).isEqualTo("marker jar in the folder");
        assertThat(r.json().path("loaderPath").asText()).isEqualTo(runtime.toString());
    }

    @Test
    void theFolderIsAlsoTakenWithAPathTheCmdBuilds() throws Exception {
        // aisdlc-ui.cmd passes %~dp0..\runtime: the folder is reached through "bin\..", with a back slash on Windows
        Path bin = Files.createDirectories(dir.resolve("bin"));
        Path runtime = dir.resolve("runtime");
        LoaderPathCheckTest.markerJar(runtime.resolve("engine.jar"), "marker through bin and ..");

        Run r = run(bin + java.io.File.separator + ".." + java.io.File.separator + "runtime");

        assertThat(r.exit()).as(r.output()).isZero();
        assertThat(r.json().path("text").asText()).isEqualTo("marker through bin and ..");
    }

    @Test
    void anEmptyFolderIsTakenAndFindsNothing() throws Exception {
        Path empty = Files.createDirectories(dir.resolve("runtime"));

        Run r = run(empty.toString());

        assertThat(r.exit()).as("the cli source: an empty runtime folder must not stop the jar: %s", r.output()).isEqualTo(1);
        assertThat(r.json().path("found").asBoolean()).isFalse();
        assertThat(r.json().path("loaderPath").asText()).isEqualTo(empty.toString());
    }

    @Test
    void withoutLoaderPathTheMarkerIsNotThere() throws Exception {
        Run r = run(null);

        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.json().path("found").asBoolean()).isFalse();
        assertThat(r.json().path("loaderPath").isNull()).isTrue();
    }

    @Test
    void theJarFileItselfOnLoaderPathAlsoWorksAsTheFallback() throws Exception {
        // section 14.2: if Boot 4 did not take a folder, loader.path would name the engine JAR file itself
        Path jar = LoaderPathCheckTest.markerJar(dir.resolve("runtime").resolve("engine.jar"), "marker as a file");

        Run r = run(jar.toString());

        assertThat(r.exit()).as(r.output()).isZero();
        assertThat(r.json().path("text").asText()).isEqualTo("marker as a file");
    }
}
