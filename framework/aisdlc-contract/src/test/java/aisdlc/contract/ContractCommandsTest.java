package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.cli.CheckContractCommand;
import aisdlc.contract.cli.ContractCommand;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class ContractCommandsTest {

    @TempDir
    Path repo;

    Path yaml;

    record Run(int exit, String out, String error) {
    }

    @BeforeEach
    void setUp() throws IOException {
        yaml = TestSupport.resource(TestSupport.YAML, repo.resolve("input"));
    }

    private static Run run(Object command, String... args) {
        CommandLine cmd = new CommandLine(command);
        StringWriter out = new StringWriter();
        cmd.setOut(new PrintWriter(out));
        cmd.setErr(new PrintWriter(new StringWriter()));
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
    void pinCopiesTheFileAndSaysSo() {
        new StateStore(repo, TestSupport.CLOCK).create(FeatureState.create("order-status", "full", TestSupport.CLOCK));
        Run r = run(new ContractCommand(), "pin", yaml.toString(), "--repo", repo.toString());
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("Pinned orders-api (OpenAPI 3.0.3, 1 operations) as docs/aisdlc/contract/orders-api.yaml")
                .contains("sha256: ");
        assertThat(new Paths(repo).pinFile()).exists();
        assertThat(new StateStore(repo).read("order-status").contract.name).isEqualTo("orders-api");
    }

    @Test
    void pinPrintsJsonAndTakesAName() {
        Run r = run(new ContractCommand(), "pin", yaml.toString(), "--name", "orders", "--feature", "order-status", "--json",
                "--repo", repo.toString());
        assertThat(r.exit()).isZero();
        JsonNode j = Json.parse(r.out());
        assertThat(j.get("name").asText()).isEqualTo("orders");
        assertThat(j.get("file").asText()).isEqualTo("docs/aisdlc/contract/orders.yaml");
        assertThat(j.get("operations").asInt()).isEqualTo(1);
        assertThat(j.get("stateRecorded").asBoolean()).isFalse();
    }

    @Test
    void pinWithoutAFeatureExitsWithTwo() {
        Run r = run(new ContractCommand(), "pin", yaml.toString(), "--repo", repo.toString());
        assertThat(r.exit()).isEqualTo(2);
        assertThat(r.error()).contains("no feature found");
        assertThat(new Paths(repo).pinFile()).doesNotExist();
    }

    @Test
    void bareContractCommandIsAUsageError() {
        assertThat(run(new ContractCommand()).exit()).isEqualTo(2);
    }

    @Test
    void checkContractPrintsTheFindingsAndExitsZero() throws IOException {
        TestSupport.startAndIngest(repo);
        TestSupport.pin(repo, TestSupport.resourceText(TestSupport.YAML));
        Run r = run(new CheckContractCommand(), "--repo", repo.toString());
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("Checked orders-api against the design of order-status: GET /v1/orders/{orderNumber}/status, response 200")
                .contains("fields: 11 in the design, 11 in the contract").contains("findings: 8 open, 0 resolved")
                .contains("F-003 [enum] The values of status differ.")
                .contains("written: docs/aisdlc/order-status/findings.json, docs/aisdlc/order-status/findings.md");
        assertThat(new Paths(repo).findingsJson("order-status")).exists();
        assertThat(new Paths(repo).findingsMd("order-status")).exists();
    }

    @Test
    void checkContractJsonIsOneObject() throws IOException {
        TestSupport.startAndIngest(repo);
        TestSupport.pin(repo, TestSupport.resourceText(TestSupport.YAML));
        Run r = run(new CheckContractCommand(), "--json", "--feature", "order-status", "--repo", repo.toString());
        JsonNode j = Json.parse(r.out());
        assertThat(j.get("counts").get("open").asInt()).isEqualTo(8);
        assertThat(j.get("findings")).hasSize(8);
        assertThat(j.get("findings").get(0).get("id").asText()).isEqualTo("F-001");
        assertThat(j.get("contract").get("name").asText()).isEqualTo("orders-api");
    }

    @Test
    void checkContractWithNoFeatureOrSeveralExitsWithTwo() throws IOException {
        assertThat(run(new CheckContractCommand(), "--repo", repo.toString()).exit()).isEqualTo(2);
        TestSupport.startAndIngest(repo);
        new StateStore(repo, TestSupport.CLOCK).create(FeatureState.create("refunds", "full", TestSupport.CLOCK));
        Run r = run(new CheckContractCommand(), "--repo", repo.toString());
        assertThat(r.exit()).isEqualTo(2);
        assertThat(r.error()).contains("several features");
    }
}
