package aisdlc.evals.parity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.evals.Main;
import aisdlc.evals.sdk.AllowList;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The parity comparator on fixture reports (WP38; 12.3, O-83): a pass, a fail on the margin, on the pass mark, and on shape. */
class ParityTest {

    @TempDir
    Path tmp;

    private static final AllowList ALLOW = AllowList.parse(AllowList.DEFAULT);

    private Parity.Result compare() {
        return Parity.compare(tmp.resolve("cli"), tmp.resolve("sdk"), Parity.Thresholds.standard(), ALLOW);
    }

    private static Parity.Check check(Parity.Result r, String id) {
        return r.checks().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    private static Parity.Check shape(Parity.Result r, String route, String run, String id) {
        return r.runs().stream().filter(x -> x.route().equals(route) && x.name().equals(run)).findFirst().orElseThrow().shape()
                .stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    private void goodRoutes() {
        ParityFixture.route(tmp, "cli", 0.9, 0.85, 0.95);
        ParityFixture.route(tmp, "sdk", 0.9, 0.9, 0.85);
    }

    private void sdkRunWith(Consumer<ParityFixture.Run> change) {
        ParityFixture.route(tmp, "cli", 0.9);
        ParityFixture.Run r = ParityFixture.run("sdk", "run-1");
        change.accept(r);
        ParityFixture.write(tmp.resolve("sdk"), r);
    }

    // ---- quality and margin ----

    @Test
    void routesThatMeetThePassMarkAndAreCloseHaveParity() {
        goodRoutes();
        Parity.Result r = compare();
        assertThat(r.passed()).as(r.checks().toString()).isTrue();
        assertThat(r.checks()).extracting(Parity.Check::id).containsExactly("quality-cli", "quality-sdk", "margin", "shape");
        assertThat(r.cli().runs()).isEqualTo(3);
        assertThat(r.cli().meanRecall()).isCloseTo(0.9, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(r.sdk().meanRecall()).isCloseTo(0.8833, org.assertj.core.data.Offset.offset(1e-3));
        assertThat(r.difference()).isLessThan(0.10);
        assertThat(r.runs()).hasSize(6).allSatisfy(x -> assertThat(x.shapeOk()).isTrue());
        assertThat(r.runs().get(0).shape()).extracting(Parity.Check::id).containsExactly("questions-valid", "one-round",
                "same-agent", "tier-model", "same-brief", "no-guard-refusal", "no-permission-outside-list");
        assertThat(shape(r, "cli", "run-1", "no-permission-outside-list").status()).as("the CLI cannot show its requests").isEqualTo("n/a");
        assertThat(shape(r, "sdk", "run-1", "no-permission-outside-list").status()).isEqualTo("pass");
    }

    @Test
    void aMarginOfMoreThanTenPointsFailsEvenWhenBothRoutesMeetThePassMark() {
        ParityFixture.route(tmp, "cli", 0.95, 0.95, 0.95);
        ParityFixture.route(tmp, "sdk", 0.80, 0.82, 0.81);
        Parity.Result r = compare();
        assertThat(r.passed()).isFalse();
        assertThat(check(r, "quality-cli").status()).isEqualTo("pass");
        assertThat(check(r, "quality-sdk").status()).isEqualTo("pass");
        assertThat(check(r, "margin").status()).isEqualTo("fail");
        assertThat(check(r, "margin").detail()).contains("95.0%").contains("81.0%").contains("14.0 point(s) apart")
                .contains("at most 10.0 point(s)");
        assertThat(check(r, "shape").status()).isEqualTo("pass");
    }

    @Test
    void aMarginOfExactlyTenPointsPasses() {
        ParityFixture.route(tmp, "cli", 0.90);
        ParityFixture.route(tmp, "sdk", 0.80);
        assertThat(check(compare(), "margin").status()).isEqualTo("pass");
    }

    @Test
    void aRouteBelowTheMeanRecallPassMarkFails() {
        ParityFixture.route(tmp, "cli", 0.75, 0.80, 0.70);
        ParityFixture.route(tmp, "sdk", 0.78, 0.76, 0.80);
        Parity.Result r = compare();
        assertThat(r.passed()).isFalse();
        assertThat(check(r, "quality-cli").status()).isEqualTo("fail");
        assertThat(check(r, "quality-cli").detail()).contains("mean recall 75.0%").contains("at least 80.0%");
        assertThat(check(r, "quality-sdk").status()).isEqualTo("fail");
        assertThat(check(r, "margin").status()).as("close to each other, but both too low").isEqualTo("pass");
        assertThat(r.cli().meetsPassMark()).isFalse();
    }

    @Test
    void aMeanOfExactlyEightyPercentMeetsThePassMark() {
        ParityFixture.route(tmp, "cli", 0.75, 0.85);
        ParityFixture.route(tmp, "sdk", 0.8);
        assertThat(compare().passed()).isTrue();
    }

    @Test
    void moreThanOneQuestionMatchingNeitherInARunFailsTheRoute() {
        ParityFixture.route(tmp, "cli", 0.9, 0.9);
        ParityFixture.write(tmp.resolve("cli"), ParityFixture.run("cli", "run-2").recall(0.95, 2));
        ParityFixture.route(tmp, "sdk", 0.9);
        Parity.Result r = compare();
        assertThat(check(r, "quality-cli").status()).isEqualTo("fail");
        assertThat(check(r, "quality-cli").detail()).contains("run-2 has 2").contains("at most 1");
        assertThat(check(r, "quality-sdk").status()).isEqualTo("pass");

        ParityFixture.write(tmp.resolve("cli"), ParityFixture.run("cli", "run-2").recall(0.95, 1));
        assertThat(check(compare(), "quality-cli").status()).as("one is allowed").isEqualTo("pass");
    }

    @Test
    void aRouteWithNoGradedRunFails() throws Exception {
        ParityFixture.route(tmp, "cli", 0.9);
        Files.createDirectories(tmp.resolve("sdk").resolve("empty"));
        Parity.Result r = compare();
        assertThat(r.passed()).isFalse();
        assertThat(check(r, "quality-sdk").detail()).contains("no graded run");
        assertThat(check(r, "margin").status()).isEqualTo("fail");
        assertThatThrownBy(() -> Parity.compare(tmp.resolve("nope"), tmp.resolve("sdk"), Parity.Thresholds.standard(), ALLOW))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("does not exist");
    }

    // ---- the expected number of runs (M6) ----

    private Parity.Result compareExpecting(int runs) {
        return Parity.compare(tmp.resolve("cli"), tmp.resolve("sdk"), Parity.Thresholds.standard(), ALLOW, runs);
    }

    @Test
    void aRouteWithFewerGradedRunsThanExpectedFails() {
        ParityFixture.route(tmp, "cli", 0.9, 0.9, 0.9);
        ParityFixture.route(tmp, "sdk", 0.9, 0.9); // the third run left nothing at all
        Parity.Result r = compareExpecting(3);
        assertThat(r.passed()).isFalse();
        assertThat(check(r, "quality-cli").status()).isEqualTo("pass");
        assertThat(check(r, "quality-sdk").status()).isEqualTo("fail");
        assertThat(check(r, "quality-sdk").detail()).contains("2 of the 3 expected run(s)");
        assertThat(compare().passed()).as("without a count the gate cannot tell").isTrue();
    }

    @Test
    void aRunFolderWithNoReportCountsAsAFailedRunAndIsShown() throws Exception {
        ParityFixture.route(tmp, "cli", 0.9, 0.9, 0.9);
        ParityFixture.route(tmp, "sdk", 0.9, 0.9);
        ParityFixture.write(tmp.resolve("sdk"), ParityFixture.run("sdk", "run-3"));
        Files.delete(tmp.resolve("sdk").resolve("run-3").resolve("report.json"));
        Parity.Result r = compareExpecting(3);
        assertThat(r.passed()).isFalse();
        assertThat(check(r, "quality-sdk").status()).isEqualTo("fail");
        assertThat(check(r, "quality-sdk").detail()).contains("2 of the 3 expected run(s)");
        assertThat(shape(r, "sdk", "run-3", "files").detail()).contains("report.json is missing");
        assertThat(r.runs()).hasSize(6);
        // without a count the old behaviour holds: the folder is not a run
        assertThat(compare().runs()).hasSize(5);
    }

    @Test
    void theExpectedCountMetOnBothRoutesPasses() {
        goodRoutes();
        assertThat(compareExpecting(3).passed()).isTrue();
        assertThat(compareExpecting(2).passed()).as("more graded runs than expected is not a shortfall").isTrue();
    }

    @Test
    void theCommandTakesTheExpectedRunCount() {
        ParityFixture.route(tmp, "cli", 0.9, 0.9, 0.9);
        ParityFixture.route(tmp, "sdk", 0.9, 0.9);
        StringWriter text = new StringWriter();
        String[] base = {"parity", "--cli", tmp.resolve("cli").toString(), "--sdk", tmp.resolve("sdk").toString()};
        assertThat(run(text, base)).as("no count: nothing to compare against").isZero();
        String[] three = java.util.Arrays.copyOf(base, base.length + 2);
        three[base.length] = "--runs";
        three[base.length + 1] = "3";
        assertThat(run(text, three)).isEqualTo(1);
        assertThat(text.toString()).contains("FAIL  quality-sdk").contains("2 of the 3 expected run(s)");
        three[base.length + 1] = "0";
        assertThat(run(text, three)).isEqualTo(2);
    }

    @Test
    void aFolderThatItselfHoldsAReportIsOneRun() {
        ParityFixture.write(tmp, ParityFixture.run("cli", "cli"));
        ParityFixture.write(tmp, ParityFixture.run("sdk", "sdk"));
        Parity.Result r = compare();
        assertThat(r.cli().runs()).isEqualTo(1);
        assertThat(r.runs()).hasSize(2);
        assertThat(r.passed()).isTrue();
    }

    // ---- shape ----

    @Test
    void moreThanOneRoundFails() {
        sdkRunWith(r -> {
            r.rounds = 2;
        });
        Parity.Result p = compare();
        assertThat(p.passed()).isFalse();
        assertThat(check(p, "shape").status()).isEqualTo("fail");
        assertThat(check(p, "shape").detail()).contains("sdk/run-1 (one-round)");
        assertThat(shape(p, "sdk", "run-1", "one-round").detail()).contains("2 round(s) in questions.json")
                .contains("the state records 2 completed round(s)");
        assertThat(check(p, "quality-sdk").status()).as("quality is a separate check").isEqualTo("pass");
    }

    @Test
    void aRoundThatIsNotABatchRoundFails() {
        sdkRunWith(r -> r.batch = false);
        assertThat(shape(compare(), "sdk", "run-1", "one-round").detail()).contains("is not a batch round");
    }

    @Test
    void anInvalidQuestionsFileFails() {
        sdkRunWith(r -> r.validQuestions = false);
        Parity.Check c = shape(compare(), "sdk", "run-1", "questions-valid");
        assertThat(c.status()).isEqualTo("fail");
        assertThat(c.detail()).contains("GQ-001: why is empty");
    }

    @Test
    void aDifferentAgentFails() {
        sdkRunWith(r -> {
            r.agent = "aisdlc:planner";
            r.sessionAgent = "aisdlc:planner";
        });
        Parity.Check c = shape(compare(), "sdk", "run-1", "same-agent");
        assertThat(c.status()).isEqualTo("fail");
        assertThat(c.detail()).contains("aisdlc:planner").contains("not one for aisdlc:griller");
    }

    @Test
    void aModelThatIsNotTheTierModelFails() {
        sdkRunWith(r -> {
            r.reported = List.of("gpt-5");
            r.sessionModel = "gpt-5";
        });
        Parity.Check c = shape(compare(), "sdk", "run-1", "tier-model");
        assertThat(c.status()).isEqualTo("fail");
        assertThat(c.detail()).contains("[gpt-5]").contains(ParityFixture.MODEL);

        sdkRunWith(r -> {
            r.reported = List.of();
        });
        // the usage still names the tier model, so the model is known
        assertThat(shape(compare(), "sdk", "run-1", "tier-model").status()).isEqualTo("pass");
    }

    /** M7: a usage line with no assistant.usage event holds the configured model, which is not what the agent ran on. */
    @Test
    void aUsageLineWithNoUsageEventsDoesNotShowTheModelThatRan() {
        sdkRunWith(r -> {
            r.reported = List.of();
            r.usageEvents = 0; // the runner wrote the configured model, which here is the tier model
        });
        Parity.Check c = shape(compare(), "sdk", "run-1", "tier-model");
        assertThat(c.status()).isEqualTo("fail");
        assertThat(c.detail()).contains("no model was reported");

        sdkRunWith(r -> {
            r.reported = List.of(ParityFixture.MODEL); // the state's step.reported names it
            r.usageEvents = 0;
        });
        assertThat(shape(compare(), "sdk", "run-1", "tier-model").status()).as("the state's reportedModel is enough").isEqualTo("pass");

        sdkRunWith(r -> {
            r.reported = List.of();
            r.sessionModel = "gpt-5";
            r.usageEvents = 3;
        });
        assertThat(shape(compare(), "sdk", "run-1", "tier-model").status()).as("a reported wrong model still fails").isEqualTo("fail");
    }

    @Test
    void theCliRoutesModelComesFromItsUsage() {
        ParityFixture.Run cli = ParityFixture.run("cli", "run-1");
        cli.models = List.of("gpt-5");
        ParityFixture.write(tmp.resolve("cli"), cli);
        ParityFixture.route(tmp, "sdk", 0.9);
        assertThat(shape(compare(), "cli", "run-1", "tier-model").status()).isEqualTo("fail");
        cli.models = List.of(ParityFixture.MODEL, "gpt-5-mini");
        ParityFixture.write(tmp.resolve("cli"), cli);
        Parity.Check c = shape(compare(), "cli", "run-1", "tier-model");
        assertThat(c.status()).isEqualTo("pass");
        assertThat(c.detail()).contains("extra models are not a failure");
        cli.models = List.of();
        ParityFixture.write(tmp.resolve("cli"), cli);
        assertThat(shape(compare(), "cli", "run-1", "tier-model").detail()).contains("names no model");
    }

    @Test
    void theBriefMustBeTheSameOnBothRoutesAfterTheWorkspacePathIsReplaced() {
        // the two routes' workspaces differ, and each brief names its own: equal after the replacement
        goodRoutes();
        assertThat(compare().runs()).allSatisfy(x -> assertThat(x.shape()).filteredOn(c -> c.id().equals("same-brief"))
                .allSatisfy(c -> assertThat(c.status()).isEqualTo("pass")));

        sdkRunWith(r -> r.brief = r.brief.replace("Grill it.", "Grill it harder."));
        Parity.Check c = shape(compare(), "sdk", "run-1", "same-brief");
        assertThat(c.status()).isEqualTo("fail");
        assertThat(c.detail()).contains("differs from cli/run-1 at line 7").contains("Grill it harder.");
    }

    @Test
    void aMissingBriefFails() {
        sdkRunWith(r -> r.noBrief = true);
        assertThat(shape(compare(), "sdk", "run-1", "same-brief").detail()).contains("no run/brief.md");
    }

    @Test
    void aGuardRefusalOfACommandTheListAllowsFailsButARefusalOfAForbiddenOneDoesNot() {
        sdkRunWith(r -> {
            r.permissions.add(new String[] {"guard", "shell", "git push origin main", "reject"});
            r.permissions.add(new String[] {"allow-list", "shell", "git status", "reject"});
        });
        Parity.Result p = compare();
        assertThat(shape(p, "sdk", "run-1", "no-guard-refusal").status()).isEqualTo("pass");
        assertThat(shape(p, "sdk", "run-1", "no-guard-refusal").detail()).contains("refused 1 call(s), none of them allowed");
        // B-19: report only; the CLI refuses the same requests silently, so failing only the SDK route would be one-sided
        assertThat(shape(p, "sdk", "run-1", "no-permission-outside-list").status()).isEqualTo("pass");
        assertThat(shape(p, "sdk", "run-1", "no-permission-outside-list").detail()).contains("git status").contains("report only");

        sdkRunWith(r -> r.permissions.add(new String[] {"guard", "shell", "aisdlc questions add --from q.json", "reject"}));
        Parity.Check c = shape(compare(), "sdk", "run-1", "no-guard-refusal");
        assertThat(c.status()).isEqualTo("fail");
        assertThat(c.detail()).contains("aisdlc questions add --from q.json");
    }

    /** m12: the SDK route's tool gate denies without a permission request, so only run/tools.jsonl can show it. */
    @Test
    void theSdkRoutesToolLogShowsGateDenialsOfAllowedCommands() {
        sdkRunWith(r -> {
            r.tools.add(new String[] {"powershell", "aisdlc status", "allow"});
            r.tools.add(new String[] {"powershell", "git push origin main", "deny"});
        });
        assertThat(shape(compare(), "sdk", "run-1", "no-guard-refusal").status()).isEqualTo("pass");

        sdkRunWith(r -> {
            r.tools.add(new String[] {"powershell", "aisdlc test", "deny"});
            r.permissions.add(new String[] {"guard", "shell", "git push origin main", "reject"});
        });
        Parity.Check c = shape(compare(), "sdk", "run-1", "no-guard-refusal");
        assertThat(c.status()).isEqualTo("fail");
        assertThat(c.detail()).contains("aisdlc test");
    }

    @Test
    void theCliRoutesFileGuardLogShowsItsRefusals() {
        ParityFixture.Run cli = ParityFixture.run("cli", "run-1");
        cli.tools.add(new String[] {"powershell", "aisdlc status", "allow"});
        cli.tools.add(new String[] {"powershell", "git push origin main", "deny"});
        ParityFixture.write(tmp.resolve("cli"), cli);
        ParityFixture.route(tmp, "sdk", 0.9);
        assertThat(shape(compare(), "cli", "run-1", "no-guard-refusal").status()).isEqualTo("pass");

        cli.tools.add(new String[] {"powershell", "aisdlc test", "deny"});
        cli.tools.add(new String[] {"edit", "docs/aisdlc/x/q.json", "deny"});
        ParityFixture.write(tmp.resolve("cli"), cli);
        Parity.Check c = shape(compare(), "cli", "run-1", "no-guard-refusal");
        assertThat(c.status()).isEqualTo("fail");
        assertThat(c.detail()).contains("2 call(s)").contains("aisdlc test").contains("docs/aisdlc/x/q.json");
    }

    @Test
    void aMissingFileIsAShapeFailureAndDoesNotHideTheOtherRuns() throws Exception {
        goodRoutes();
        Files.delete(tmp.resolve("sdk").resolve("run-2").resolve("run").resolve("state.json"));
        Parity.Result p = compare();
        assertThat(p.passed()).isFalse();
        assertThat(shape(p, "sdk", "run-2", "files").detail()).contains("run/state.json is missing");
        assertThat(shape(p, "sdk", "run-2", "same-agent").status()).isEqualTo("fail");
        assertThat(shape(p, "sdk", "run-3", "same-agent").status()).isEqualTo("pass");
        assertThat(p.runs()).hasSize(6);
    }

    // ---- the command and its files ----

    private int run(StringWriter out, String... args) {
        return Main.run(args, new PrintWriter(out), new PrintWriter(new StringWriter()));
    }

    @Test
    void theCommandWritesParityMdAndJsonAndExitsZeroOnAPass() throws Exception {
        goodRoutes();
        StringWriter out = new StringWriter();
        int code = run(out, "parity", "--cli", tmp.resolve("cli").toString(), "--sdk", tmp.resolve("sdk").toString());
        assertThat(code).isZero();
        assertThat(out.toString()).contains("Parity PASS").contains("PASS  margin").contains("Report: ");
        JsonNode j = Json.readTree(tmp.resolve("parity.json"));
        assertThat(j.path("passed").asBoolean()).isTrue();
        assertThat(j.path("thresholds").path("minRecall").asDouble()).isEqualTo(0.80);
        assertThat(j.path("routes").path("cli").path("runs").asInt()).isEqualTo(3);
        assertThat(j.path("routes").path("sdk").path("meetsPassMark").asBoolean()).isTrue();
        assertThat(j.path("checks")).hasSize(4);
        assertThat(j.path("runs")).hasSize(6);
        assertThat(j.path("allow")).extracting(JsonNode::asText).containsExactly("shell(aisdlc:*)", "write");
        String md = Files.readString(tmp.resolve("parity.md"));
        assertThat(md).contains("**Result: PASS**").contains("| margin | pass |").contains("### sdk / run-3");
    }

    @Test
    void theCommandExitsOneOnAFailAndOutGoesWhereItIsTold() throws Exception {
        ParityFixture.route(tmp, "cli", 0.95);
        ParityFixture.route(tmp, "sdk", 0.70);
        Path out = tmp.resolve("elsewhere");
        StringWriter text = new StringWriter();
        int code = run(text, "parity", "--cli", tmp.resolve("cli").toString(), "--sdk", tmp.resolve("sdk").toString(), "--out",
                out.toString());
        assertThat(code).isEqualTo(1);
        assertThat(text.toString()).contains("Parity FAIL").contains("FAIL  margin").contains("FAIL  quality-sdk");
        assertThat(Files.readString(out.resolve("parity.md"))).contains("**Result: FAIL**");
        assertThat(tmp.resolve("parity.json")).doesNotExist();
    }

    @Test
    void theThresholdsCanBeChangedOnTheCommandLine() {
        ParityFixture.route(tmp, "cli", 0.95);
        ParityFixture.route(tmp, "sdk", 0.70);
        StringWriter text = new StringWriter();
        int code = run(text, "parity", "--cli", tmp.resolve("cli").toString(), "--sdk", tmp.resolve("sdk").toString(),
                "--min-recall", "0.6", "--margin", "0.3");
        assertThat(code).isZero();
    }

    @Test
    void wrongArgumentsExitTwo() {
        StringWriter text = new StringWriter();
        assertThat(run(text, "parity", "--cli", tmp.resolve("nope").toString(), "--sdk", tmp.resolve("nope2").toString())).isEqualTo(2);
        assertThat(run(text, "parity", "--cli", tmp.toString(), "--sdk", tmp.toString(), "--margin", "7")).isEqualTo(2);
        assertThat(run(text, "parity", "--cli", tmp.toString())).isEqualTo(2);
    }
}
