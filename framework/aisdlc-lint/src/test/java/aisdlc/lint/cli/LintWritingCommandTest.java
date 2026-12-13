package aisdlc.lint.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** A-29: {@code aisdlc lint-writing}. */
class LintWritingCommandTest {

    private record Run(int exit, String out) { }

    private static Run run(String... args) {
        StringWriter out = new StringWriter();
        CommandLine cmd = new CommandLine(new LintWritingCommand());
        cmd.setOut(new PrintWriter(out));
        cmd.setErr(new PrintWriter(new StringWriter()));
        cmd.setExecutionExceptionHandler((e, c, r) -> e instanceof AisdlcException a ? a.exitCode() : 4);
        int exit = cmd.execute(args);
        return new Run(exit, out.toString().replace("\r\n", "\n"));
    }

    private static Path write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        return file;
    }

    private static final String GOOD = "Read the brief. Run the tests. Record each finding. Write the plan. Stop.\n";
    private static final String BAD = "Read the brief and run the tests.\n\nRun them in order to see them.\n\nStop.\n";

    @Test
    void aFolderOfGoodFilesExitsZero(@TempDir Path tmp) throws IOException {
        write(tmp.resolve("kit/a.md"), GOOD);
        write(tmp.resolve("kit/sub/b.md"), GOOD);
        write(tmp.resolve("kit/notes.txt"), BAD);
        Run r = run(tmp.resolve("kit").toString());
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("OK   100.0%").contains("a.md").contains("b.md").doesNotContain("notes.txt")
                .contains("lint-writing: OK - 2 file(s), 100.0% of 10 sentences pass; each file needs at least 80.0%");
    }

    @Test
    void aFileBelowTheMinimumExitsOneAndListsEachSentence(@TempDir Path tmp) throws IOException {
        Path bad = write(tmp.resolve("bad.md"), BAD);
        Run r = run(bad.toString(), "--min", "50");
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.out()).contains("FAIL 33.3%").contains("line 1  two-instructions (7 words)")
                .contains("line 3  avoid-word (in order to)").contains("lint-writing: FAILED");
        assertThat(run(bad.toString(), "--min", "30").exit()).isZero();
    }

    @Test
    void jsonHasTheScoreAndTheFindings(@TempDir Path tmp) throws IOException {
        Path bad = write(tmp.resolve("bad.md"), BAD);
        Run r = run(bad.toString(), "--json");
        assertThat(r.exit()).isEqualTo(1);
        JsonNode o = Json.parse(r.out());
        assertThat(o.get("ok").asBoolean()).isFalse();
        assertThat(o.get("score").asDouble()).isEqualTo(33.3);
        JsonNode f = o.get("files").get(0);
        assertThat(f.get("sentences").asInt()).isEqualTo(3);
        assertThat(f.get("findings")).hasSize(2);
        assertThat(f.get("findings").get(0).get("rules").get(0).asText()).isEqualTo("two-instructions");
    }

    @Test
    void aMissingPathOrABadMinimumIsAUsageError(@TempDir Path tmp) {
        assertThat(run(tmp.resolve("none.md").toString()).exit()).isEqualTo(AisdlcException.usage("x").exitCode());
        assertThat(run(tmp.toString(), "--min", "101").exit()).isEqualTo(AisdlcException.usage("x").exitCode());
    }
}
