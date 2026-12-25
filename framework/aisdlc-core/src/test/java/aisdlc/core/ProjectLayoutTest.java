package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The two layouts the teams use (the user, 2026-12-24), and the setting that names one in an empty repo. */
class ProjectLayoutTest {

    static final String APP = "package com.example.api;\n\n@SpringBootApplication\npublic class TestApplication {\n}\n";

    @TempDir
    Path repo;

    private static Config layout(String value) {
        return Config.of(java.util.Map.of(), java.util.Map.of(), java.util.Map.of("project", java.util.Map.of("layout", value)));
    }

    private void write(String rel, String text) throws IOException {
        Path p = repo.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    @Test
    void anApplicationClassInMainIsAnApplication() throws IOException {
        write("src/main/java/com/example/api/ServicingApplication.java", APP);
        write("src/test/java/com/example/api/TestApplication.java", APP);
        assertThat(ProjectLayout.detect(repo)).isEqualTo(ProjectLayout.APPLICATION);
    }

    @Test
    void anApplicationClassOnlyInTestIsALibrary() throws IOException {
        write("src/main/java/com/example/api/ClaimController.java", "package com.example.api;\n\nclass ClaimController {}\n");
        write("src/test/java/com/example/api/TestApplication.java", APP);
        write("target/classes/com/example/api/Old.java", APP.replace("TestApplication", "Old"));
        assertThat(ProjectLayout.detect(repo)).isEqualTo(ProjectLayout.LIBRARY);
    }

    @Test
    void anEmptyRepoShowsNothingSoTheSettingDecides() {
        assertThat(ProjectLayout.detect(repo)).isEqualTo(ProjectLayout.UNKNOWN);
        assertThat(ProjectLayout.of(repo, layout("library"))).isEqualTo(ProjectLayout.LIBRARY);
        assertThat(ProjectLayout.of(repo, layout("auto"))).isEqualTo(ProjectLayout.UNKNOWN);
        assertThat(ProjectLayout.of(repo, null)).isEqualTo(ProjectLayout.UNKNOWN);
    }

    @Test
    void aMainClassThatStartsSpringWithoutTheAnnotationIsStillAnApplication() throws IOException {
        // review W15: a company's own annotation, or Kotlin; a test configuration class must not make it a library
        write("src/main/java/com/example/Main.java", "package com.example;\n\n@AcmeBootApplication\nclass Main {\n"
                + "    public static void main(String[] a) { SpringApplication.run(Main.class, a); }\n}\n");
        write("src/test/java/com/example/TestConfig.java", APP);
        assertThat(ProjectLayout.detect(repo)).isEqualTo(ProjectLayout.APPLICATION);
    }

    @Test
    void aKotlinApplicationIsAnApplication() throws IOException {
        write("src/main/kotlin/com/example/App.kt", "package com.example\n\n@SpringBootApplication\nclass App\n\n"
                + "fun main(args: Array<String>) { runApplication<App>(*args) }\n");
        assertThat(ProjectLayout.detect(repo)).isEqualTo(ProjectLayout.APPLICATION);
    }

    @Test
    void theSettingWinsOverTheCode() throws IOException {
        write("src/test/java/com/example/api/TestApplication.java", APP);
        assertThat(ProjectLayout.of(repo, layout("application")))
                .isEqualTo(ProjectLayout.APPLICATION);
    }
}
