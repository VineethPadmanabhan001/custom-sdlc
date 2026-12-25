package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every brief tells the agents when the repo is an API library (the user, 2026-12-24); an application's briefs do not change. */
class LibraryLayoutBriefTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.start();
    }

    private String brief() {
        String rel = new Briefs(env.engine).write("phase-fix", TestEnv.FEATURE, Map.of("phase", "P1", "branch", "b",
                "comments", "c", "attempt", "1", "maxAttempts", "4", "previousAttempt", ""));
        return TextFiles.read(env.root.resolve(rel));
    }

    @Test
    void aRepoWithItsOnlyApplicationClassInTheTestFolderGetsTheLibraryParagraph() {
        TextFiles.write(env.root.resolve("src/test/java/com/example/api/TestApplication.java"),
                "package com.example.api;\n\n@SpringBootApplication\npublic class TestApplication {\n}\n");
        assertThat(brief()).contains("## This project is an API library")
                .contains("Never add a class with `@SpringBootApplication` to `src/main/java`");
    }

    @Test
    void anEmptyRepoGetsItOnlyWhenTheSettingSaysLibrary() {
        assertThat(brief()).doesNotContain("This project is an API library");
        env.config("project:\n  layout: library\n");
        assertThat(brief()).contains("## This project is an API library")
                .contains("If there is no such class yet, create one in `src/test/java`");
    }

    @Test
    void anApplicationGetsNoParagraph() {
        TextFiles.write(env.root.resolve("src/main/java/com/example/api/ServicingApplication.java"),
                "package com.example.api;\n\n@SpringBootApplication\npublic class ServicingApplication {\n}\n");
        assertThat(brief()).doesNotContain("This project is an API library");
    }
}
