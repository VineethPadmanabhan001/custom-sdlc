package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Sections 1 and 2 for this module: the runner depends on the engine interface only, never on an adapter or an SDK;
 * nothing approves for a whole session; nothing prints to the console.
 */
class RunnerSourceScanTest {

    static final Path MAIN = Path.of(System.getProperty("basedir", ".")).toAbsolutePath().normalize()
            .resolve("src/main/java");

    static List<Path> sources() throws IOException {
        try (Stream<Path> s = Files.walk(MAIN)) {
            return s.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    @Test
    void noAdapterAndNoSdkIsImported() throws IOException {
        Pattern imports = Pattern.compile("(?m)^import\\s+(static\\s+)?([\\w.]+)");
        List<Path> files = sources();
        assertThat(files).hasSizeGreaterThan(15);
        for (Path f : files) {
            Matcher m = imports.matcher(Files.readString(f, StandardCharsets.UTF_8));
            while (m.find()) {
                String name = m.group(2);
                assertThat(name).as(f.getFileName() + " imports " + name)
                        .doesNotStartWith("aisdlc.copilot.legacy").doesNotStartWith("aisdlc.copilot.current")
                        .doesNotStartWith("com.github.copilot").doesNotStartWith("com.microsoft.copilot")
                        .doesNotStartWith("org.springframework");
            }
        }
    }

    @Test
    void nothingApprovesForASessionOrPrints() throws IOException {
        Pattern approveAll = Pattern.compile("\\b" + "APPROVE" + "_ALL\\b");
        Pattern allow = Pattern.compile("\\.allow\\(\\)");
        for (Path f : sources()) {
            String code = Files.readString(f, StandardCharsets.UTF_8);
            assertThat(approveAll.matcher(code).find()).as(f.toString()).isFalse();
            assertThat(allow.matcher(code).find()).as(f + " calls allow()").isFalse();
            assertThat(code).as(f.toString()).doesNotContain("System.out").doesNotContain("System.err")
                    .doesNotContain("printStackTrace");
        }
    }
}
