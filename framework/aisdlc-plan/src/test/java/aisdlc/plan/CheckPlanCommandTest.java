package aisdlc.plan;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.StateStore;
import aisdlc.plan.cli.CheckPlanCommand;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

class CheckPlanCommandTest {

    @Command(name = "aisdlc")
    static class Root {
    }

    @Command(name = "check")
    static class Check {
    }

    @TempDir
    Path tmp;

    Path repo;
    Path feature;

    private record Result(int code, String out, String err) {
    }

    @BeforeEach
    void setUp() throws Exception {
        repo = tmp.resolve("repo");
        feature = repo.resolve("docs/aisdlc/order-status");
        Files.createDirectories(feature);
        Files.createDirectories(repo.resolve("docs/aisdlc/contract"));
        FeatureState state = FeatureState.create("order-status", "full", Clock.system());
        state.contract = new FeatureState.ContractRef();
        state.contract.name = "orders";
        new StateStore(repo).create(state);
        Files.writeString(feature.resolve("clarifications.md"), Fixtures.CLARIFICATIONS);
        Files.writeString(feature.resolve("plan.md"), Fixtures.PLAN);
        Files.writeString(repo.resolve("docs/aisdlc/contract/orders.yaml"), Fixtures.CONTRACT);
    }

    private Result run(String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cmd = new CommandLine(new Root());
        CommandLine check = new CommandLine(new Check());
        check.addSubcommand(new CheckPlanCommand());
        cmd.addSubcommand(check);
        cmd.setOut(new PrintWriter(out));
        cmd.setErr(new PrintWriter(err));
        cmd.setExecutionExceptionHandler((ex, c, parseResult) -> {
            if (ex instanceof AisdlcException a) {
                c.getErr().print(a.getMessage() + "\n");
                c.getErr().flush();
                return a.exitCode();
            }
            throw ex;
        });
        String[] all = new String[args.length + 3];
        all[0] = "check";
        all[1] = "plan";
        all[2] = "--repo=" + repo;
        System.arraycopy(args, 0, all, 3, args.length);
        int code = cmd.execute(all);
        return new Result(code, out.toString(), err.toString());
    }

    @Test
    void aValidPlanPassesInJson() {
        Result r = run("--json");
        assertThat(r.code()).isZero();
        JsonNode o = Json.parse(r.out());
        assertThat(o.path("check").asText()).isEqualTo("plan");
        assertThat(o.path("feature").asText()).isEqualTo("order-status");
        assertThat(o.path("ok").asBoolean()).isTrue();
        assertThat(o.path("failures")).isEmpty();
    }

    @Test
    void aValidPlanPassesInText() {
        Result r = run("--feature", "order-status");
        assertThat(r.code()).isZero();
        assertThat(r.out()).isEqualTo("check plan: passed\n");
    }

    @Test
    void failuresExitOneAndCarryTheirCodes() throws Exception {
        String bad = Fixtures.PLAN.replace("  - Operations: getOrderStatus\n", "").replace("  - Requirements: FR-03", "  - Requirements: none");
        Files.writeString(feature.resolve("plan.md"), bad);

        Result json = run("--json");
        assertThat(json.code()).isEqualTo(1);
        JsonNode o = Json.parse(json.out());
        assertThat(o.path("ok").asBoolean()).isFalse();
        assertThat(o.path("failures")).extracting(n -> n.path("code").asText())
                .containsExactly("requirement-uncovered", "operation-uncovered");
        assertThat(o.path("failures").get(0).path("item").asText()).isEqualTo("FR-03");

        Result text = run();
        assertThat(text.code()).isEqualTo(1);
        assertThat(text.out()).contains("check plan: 2 failure(s)").contains("[requirement-uncovered]").contains("[operation-uncovered]")
                .contains("aisdlc state advance --override");
    }

    @Test
    void anEffectiveContractIsPreferredAndTheSetupIsFound() throws Exception {
        // A new operation only the effective contract has.
        String effective = Fixtures.CONTRACT + "  /health:\n    get:\n      operationId: health\n      responses: { '200': { description: ok } }\n";
        Files.writeString(repo.resolve("docs/aisdlc/contract/orders.effective.yaml"), effective);
        Result r = run("--json");
        assertThat(r.code()).isEqualTo(1);
        assertThat(Json.parse(r.out()).path("failures")).extracting(n -> n.path("item").asText()).containsExactly("health");

        // With the setup in a service module the first task need not be the setup.
        Files.writeString(feature.resolve("plan.md"), Fixtures.PLAN.replace("  - Operations: GET /orders", "  - Operations: GET /orders, health")
                .replace("  - Kind: contract-setup\n", ""));
        assertThat(run("--json").code()).isEqualTo(1);
        Path res = repo.resolve("service/src/test/resources");
        Files.createDirectories(res);
        Files.writeString(res.resolve("aisdlc-contract.properties"), "contract.mode=on\n");
        // P1-T1 now has Tests: none on a code task; that is the only failure left.
        Result after = run("--json");
        assertThat(Json.parse(after.out()).path("failures")).extracting(n -> n.path("code").asText()).containsExactly("tests-missing");
    }

    @Test
    void aTickTheJarDidNotMakeFailsAndARecordedOneDoesNot() throws Exception {
        Files.writeString(feature.resolve("plan.md"), Fixtures.PLAN.replace("- [ ] P1-T2:", "- [x] P1-T2:"));
        Result r = run("--json");
        assertThat(r.code()).isEqualTo(1);
        JsonNode f = Json.parse(r.out()).path("failures");
        assertThat(f).extracting(n -> n.path("code").asText()).containsExactly("tick-unrecorded");
        assertThat(f.get(0).path("item").asText()).isEqualTo("P1-T2");
        assertThat(f.get(0).path("message").asText()).contains("only the jar ticks");
        // a plan with a warning keeps it beside the failure
        String warned = Files.readString(feature.resolve("plan.md")).replace("  - Tests: OrderListContractTest\n",
                "  - Tests: OrderListContractTest\n  - Needs: somewhere\n");
        Files.writeString(feature.resolve("plan.md"), warned);
        JsonNode both = Json.parse(run("--json").out());
        assertThat(both.path("failures")).extracting(n -> n.path("code").asText()).containsExactly("tick-unrecorded");
        assertThat(both.path("warnings")).extracting(n -> n.path("code").asText()).containsExactly("needs-form");

        new StateStore(repo).update("order-status", s -> {
            FeatureState.Work w = new FeatureState.Work();
            w.kind = "task";
            w.phase = "P1";
            w.status = "open";
            s.work.put("P1-T2", w);
        });
        assertThat(run("--json").code()).as("an open task is not done").isEqualTo(1);
        new StateStore(repo).update("order-status", s -> s.work.get("P1-T2").status = "done");
        assertThat(run("--json").code()).isZero();
    }

    @Test
    void aMissingPlanFileFails() throws Exception {
        Files.delete(feature.resolve("plan.md"));
        Result r = run("--json");
        assertThat(r.code()).isEqualTo(1);
        assertThat(Json.parse(r.out()).path("failures").get(0).path("code").asText()).isEqualTo("structure");
    }

    @Test
    void noFeatureIsAUsageError() {
        Result r = run("--feature", "No_Such");
        assertThat(r.code()).isEqualTo(2);
    }
}
