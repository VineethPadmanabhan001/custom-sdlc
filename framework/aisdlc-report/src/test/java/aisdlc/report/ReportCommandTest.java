package aisdlc.report;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import aisdlc.report.cli.ReportCommand;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class ReportCommandTest {

    @TempDir
    Path tmp;

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    private int run(Fx f, String... args) {
        ReportCommand command = new ReportCommand() {
            @Override
            protected ReportEnv env(Path root) {
                return f.env();
            }
        };
        CommandLine cl = new CommandLine(command);
        cl.setOut(new PrintWriter(out));
        cl.setErr(new PrintWriter(err));
        String[] all = new String[args.length + 2];
        all[0] = "--repo";
        all[1] = f.root.toString();
        System.arraycopy(args, 0, all, 2, args.length);
        return cl.execute(all);
    }

    @Test
    void withoutFlagsItPrintsAShortSummaryOfEveryBranchAndWritesNothing() throws Exception {
        Fx f = Fx.full(tmp);
        assertThat(run(f)).isZero();
        String t = out.toString();
        assertThat(t).contains("Audit summary for order-status (mode full, stage 10, complete)");
        assertThat(t).contains("aisdlc/order-status/plan: plan; PR #101 merged; report docs/aisdlc/order-status/reports/plan.md (not written yet)");
        assertThat(t).contains("aisdlc/order-status/p1: P1, tasks 2/2, attempts 6 (2 failed), escalations 1, review rounds 2, "
                + "findings 2 (1 open); PR #102 merged;");
        assertThat(t).contains("aisdlc/order-status/p2: P2, tasks 1/1, attempts 0 (0 failed), escalations 0, review rounds 0, "
                + "findings 0 (0 open); PR none;");
        assertThat(Files.exists(f.paths.reportsDir(Fx.FEATURE))).isFalse();
    }

    @Test
    void summaryAsJson() throws Exception {
        Fx f = Fx.full(tmp);
        assertThat(run(f, "--json")).isZero();
        JsonNode j = Json.parse(out.toString());
        assertThat(j.get("feature").asText()).isEqualTo("order-status");
        assertThat(j.get("branches")).hasSize(3);
        assertThat(j.get("branches").get(1).get("tasksDone").asInt()).isEqualTo(2);
        assertThat(j.get("branches").get(1).get("prNumber").asInt()).isEqualTo(102);
    }

    @Test
    void theSummaryLeavesOutThePlanBranchWhenStageSevenWasSkipped() throws Exception {
        Fx f = Fx.full(tmp);
        f.store.update(Fx.FEATURE, s -> s.skipped.add(new aisdlc.core.FeatureState.Skip(7, "quick", "2026-12-10T08:02:00Z")));
        assertThat(run(f)).isZero();
        assertThat(out.toString()).doesNotContain("order-status/plan:").contains("order-status/p1:");
    }

    @Test
    void measuresPrintsTheText() throws Exception {
        Fx f = Fx.full(tmp);
        assertThat(run(f, "--measures")).isZero();
        assertThat(out.toString()).contains("Measures for order-status", "Lead time: 2880 min");
    }

    @Test
    void measuresAsJson() throws Exception {
        Fx f = Fx.full(tmp);
        assertThat(run(f, "--measures", "--json")).isZero();
        JsonNode j = Json.parse(out.toString());
        assertThat(j.get("schema").asInt()).isEqualTo(1);
        assertThat(j.get("leadTime").get("agentMinutes").asLong()).isEqualTo(115);
    }

    @Test
    void exportWritesTheFileAndSaysSo() throws Exception {
        Fx f = Fx.full(tmp);
        Path target = tmp.resolve("exports/m.json");
        assertThat(run(f, "--measures", "--export", target.toString())).isZero();
        assertThat(out.toString()).contains("Measures written to").contains("Measures for order-status");
        assertThat(Json.readTree(target).get("feature").asText()).isEqualTo("order-status");
    }

    @Test
    void exportAloneImpliesMeasuresAndJsonKeepsStdoutPure() throws Exception {
        Fx f = Fx.full(tmp);
        Path target = tmp.resolve("m2.json");
        assertThat(run(f, "--export", target.toString(), "--json")).isZero();
        assertThat(Json.parse(out.toString()).get("feature").asText()).isEqualTo("order-status");
        assertThat(Files.exists(target)).isTrue();
    }

    @Test
    void anUnstartedRepoIsAUsageError() throws Exception {
        Fx f = new Fx(tmp);
        ReportCommand command = new ReportCommand();
        CommandLine cl = new CommandLine(command);
        cl.setOut(new PrintWriter(out));
        cl.setErr(new PrintWriter(err));
        cl.setExecutionExceptionHandler((ex, c, r) -> ((aisdlc.core.AisdlcException) ex).exitCode());
        assertThat(cl.execute("--repo", f.root.toString())).isEqualTo(2);
    }

    @Test
    void helpListsTheOptions() {
        CommandLine cl = new CommandLine(new ReportCommand());
        String usage = cl.getUsageMessage();
        assertThat(usage).contains("--measures", "--json", "--export", "--feature").doesNotContain("--repo");
    }
}
