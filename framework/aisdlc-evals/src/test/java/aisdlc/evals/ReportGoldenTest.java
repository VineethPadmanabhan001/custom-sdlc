package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.FindingsFile;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.questions.QuestionsFile;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A run with no technical question and no technical key grades byte for byte as before slice 2 (WP59). The expected files
 * in {@code src/test/resources/golden/} were written by the grader as it was before the technical track was added, from the
 * same synthetic runs. They are compared as text with LF line ends (a Windows checkout may give them CRLF). To record them
 * again after an intended change, run this test with {@code -Dgolden.write=true}.
 */
class ReportGoldenTest {

    private static final Path GOLDEN = Path.of("src", "test", "resources", "golden");
    private static final String AT = "2026-12-14T00:00:00Z";
    private static final boolean WRITE = Boolean.getBoolean("golden.write");

    @TempDir
    Path tmp;

    private static CostReader.Cost cost() {
        List<String> notes = new ArrayList<>();
        String text = "{\"type\":\"session.start\",\"data\":{\"selectedModel\":\"claude-sonnet-5.5\"}}\n"
                + "{\"type\":\"assistant.usage\",\"data\":{\"model\":\"claude-sonnet-5.5\",\"inputTokens\":1000,\"outputTokens\":200}}\n"
                + "{\"type\":\"result\",\"exitCode\":0,\"usage\":{\"premiumRequests\":1,\"totalApiDurationMs\":42000,\"sessionDurationMs\":61000}}\n";
        return CostReader.extract(List.of("cli.jsonl"), CostReader.parse(text, "cli.jsonl", notes), notes);
    }

    private void check(String name, QuestionsFile q, FindingsFile f, CostReader.Cost cost) throws IOException {
        Grader.Result r = Grader.grade(AnswerKey.load(Samples.KEY), q, f, cost, Samples.FEATURE, AT, "answer-key.yaml", List.of());
        Path json = tmp.resolve(name + ".json");
        Json.write(json, ReportWriter.toMap(r));
        String md = ReportWriter.toMarkdown(r);
        if (WRITE) {
            Files.createDirectories(GOLDEN);
            Files.copy(json, GOLDEN.resolve(name + ".json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            TextFiles.write(GOLDEN.resolve(name + ".md"), md);
        }
        assertThat(Files.readString(json, StandardCharsets.UTF_8)).as(name + ".json").isEqualTo(golden(name + ".json"));
        assertThat(md).as(name + ".md").isEqualTo(golden(name + ".md"));
    }

    @Test
    void aGoodRunGradesAsBefore() throws IOException {
        check("good-run", Samples.goodRun(), Samples.sampleFindings(), null);
    }

    @Test
    void aPoorRunWithCostGradesAsBefore() throws IOException {
        check("poor-run", Samples.poorRun(), Samples.sampleFindings(), cost());
    }

    @Test
    void aRunWithNoFilesGradesAsBefore() throws IOException {
        check("no-files", null, null, null);
    }

    @Test
    void theCommandsSummaryLinesAreAsBefore() throws IOException {
        Samples.write(tmp, Samples.FEATURE, Samples.poorRun(), Samples.sampleFindings());
        Path out = tmp.resolve("out");
        StringWriter w = new StringWriter();
        GradeCommand.run(tmp, Samples.FEATURE, Samples.KEY, out, List.of(), new PrintWriter(w));
        String printed = w.toString().replace(out.resolve("report.md").toString(), "<report>");
        if (WRITE) {
            TextFiles.write(GOLDEN.resolve("poor-run-stdout.txt"), printed);
        }
        assertThat(printed).isEqualTo(golden("poor-run-stdout.txt"));
    }

    /** The expected text; a Windows checkout may have turned its LF into CRLF, which the grader never writes. */
    private static String golden(String name) throws IOException {
        return Files.readString(GOLDEN.resolve(name), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
