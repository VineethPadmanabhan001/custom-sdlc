package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A-29: every instruction to the models that the platform ships meets the writing minimum on every build. The plugin's
 * agents, skills and references are checked by {@code lint-kit} ({@link PlatformPluginLintTest}); this test adds the
 * brief templates the jar fills in and the instruction files.
 */
class PlatformWritingTest {

    private static List<Path> markdown(Path folder) throws IOException {
        try (Stream<Path> s = Files.walk(folder)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".md")).sorted().toList();
        }
    }

    @Test
    void theBriefTemplatesAndInstructionFilesMeetTheWritingMinimum() throws IOException {
        List<Path> files = new ArrayList<>();
        files.addAll(markdown(PlatformPluginLintTest.PLATFORM.resolve("templates/briefs")));
        files.addAll(markdown(PlatformPluginLintTest.PLATFORM.resolve("instructions")));
        assertThat(files).hasSizeGreaterThanOrEqualTo(10);
        List<String> below = new ArrayList<>();
        for (Path f : files) {
            WritingCheck.Score s = WritingCheck.score(TextFiles.read(f));
            if (!s.meets(WritingCheck.DEFAULT_MIN_SCORE)) {
                below.add(PlatformPluginLintTest.PLATFORM.relativize(f) + ": " + KitLinter.writingMessage(s,
                        WritingCheck.DEFAULT_MIN_SCORE));
            }
        }
        assertThat(below).as("files below the writing minimum (run aisdlc lint-writing on them)").isEmpty();
    }
}
