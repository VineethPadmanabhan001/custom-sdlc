package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.ingest.cli.IngestCommand;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class IngestCommandTest {

    @TempDir
    Path repo;

    record Run(int exit, String out, String error) {
    }

    private Run run(String... args) {
        CommandLine cmd = new CommandLine(new IngestCommand());
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        cmd.setOut(new PrintWriter(out));
        cmd.setErr(new PrintWriter(err));
        StringBuilder error = new StringBuilder();
        cmd.setExecutionExceptionHandler((ex, c, pr) -> {
            if (ex instanceof AisdlcException a) {
                error.append(a.getMessage());
                return a.exitCode();
            }
            throw ex;
        });
        int exit = cmd.execute(args);
        return new Run(exit, out.toString(), error.toString());
    }

    @Test
    void ingestsWithTheOnlyFeatureAndPrintsASummary() throws IOException {
        Path docx = TestSupport.resource(TestSupport.SAMPLE, repo.resolve("in"));
        TestSupport.startFeature(repo, "order-status");
        Run r = run(docx.toString(), "--repo", repo.toString());
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("Ingested order-status-api-design.docx for feature order-status")
                .contains("chunks: 13 (13 new, 0 changed, 0 unchanged)").contains("tables: 7, images: 1")
                .contains("image needs a description: images/1.png (in api-flow)");
        assertThat(new Paths(repo).designManifest("order-status")).exists();

        Run again = run(docx.toString(), "--repo", repo.toString());
        assertThat(again.out()).contains("chunks: 13 (0 new, 0 changed, 13 unchanged)");
    }

    @Test
    void jsonOutputIsOneObject() throws IOException {
        Path docx = TestSupport.resource(TestSupport.SAMPLE, repo.resolve("in"));
        Run r = run(docx.toString(), "--feature", "order-status", "--json", "--repo", repo.toString());
        assertThat(r.exit()).isZero();
        JsonNode j = Json.parse(r.out());
        assertThat(j.get("feature").asText()).isEqualTo("order-status");
        assertThat(j.get("counts").get("chunks").asInt()).isEqualTo(13);
        assertThat(j.get("counts").get("tables").asInt()).isEqualTo(7);
        assertThat(j.get("chunks").get(0).get("id").asText()).isEqualTo("preamble");
        assertThat(j.get("imagesNeedingDescription").get(0).asText()).isEqualTo("images/1.png");
        assertThat(r.out()).doesNotContain("\r");
    }

    @Test
    void noFeatureExitsWithTwo() throws IOException {
        Path docx = TestSupport.resource(TestSupport.SAMPLE, repo.resolve("in"));
        Run r = run(docx.toString(), "--repo", repo.toString());
        assertThat(r.exit()).isEqualTo(2);
        assertThat(r.error()).contains("no feature found");
    }

    @Test
    void severalFeaturesExitWithTwo() throws IOException {
        Path docx = TestSupport.resource(TestSupport.SAMPLE, repo.resolve("in"));
        TestSupport.startFeature(repo, "alpha");
        TestSupport.startFeature(repo, "beta");
        Run r = run(docx.toString(), "--repo", repo.toString());
        assertThat(r.exit()).isEqualTo(2);
        assertThat(r.error()).contains("several features");
    }
}
