package aisdlc.evals.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.evals.Main;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The grader on fixture workspaces: a good run, a missing PR, a red final precheck, a missing patch, and the rest. */
class BuildGraderTest {

    private static BuildResult grade(BuildFixture f, int maxPhases) {
        return grade(f, maxPhases, "cli");
    }

    private static BuildResult grade(BuildFixture f, int maxPhases, String frontEnd) {
        BuildKey key = BuildKey.load(BuildFixture.KEY);
        return BuildGrader.grade(key, new BuildGrader.Options(f.workspace, f.origin, maxPhases, null, f.out.resolve("runs.json"),
                List.of(), ProcessRunner.system(), "2026-12-13T12:00:00Z", frontEnd));
    }

    private static BuildFixture fixture(Path dir, Consumer<BuildFixture.Builder> flaws) throws IOException {
        return BuildFixture.build(dir, BuildFixture.flaw(flaws));
    }

    private static Map<String, String> statuses(BuildResult r) {
        return r.checks().stream().collect(Collectors.toMap(BuildResult.Check::id, BuildResult.Check::status, (a, b) -> a,
                java.util.LinkedHashMap::new));
    }

    private static List<String> failed(BuildResult r) {
        return r.checks().stream().filter(BuildResult.Check::failed).map(BuildResult.Check::id).collect(Collectors.toList());
    }

    private static BuildResult.Check check(BuildResult r, String id) {
        return r.checks().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    // ---- the four scenarios of the spec ----

    @Test
    void aGoodRunPassesEveryCheck(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> { }), 0);
        assertThat(failed(r)).as(r.checks().toString()).isEmpty();
        assertThat(r.passed()).isTrue();
        assertThat(r.phases()).isEqualTo(2);
        assertThat(r.full()).isTrue();
        assertThat(statuses(r).keySet()).containsExactly("branches", "tasks-ticked", "trailers", "setup-commit", "reports", "prs",
                "final-precheck", "effective-contract", "patches", "last-pr-deviations", "run-completed");
        assertThat(check(r, "trailers").lines()).anyMatch(l -> l.contains("P2-T1") && l.contains("has the trailers"));
        assertThat(check(r, "final-precheck").lines()).anyMatch(l -> l.contains("0 violations"))
                .anyMatch(l -> l.contains("GET /v1/orders/{orderId}/status 401"));

        @SuppressWarnings("unchecked")
        Map<String, Object> totals = (Map<String, Object>) r.info().get("totals");
        assertThat(totals).containsEntry("attempts", 4).containsEntry("failedAttempts", 2).containsEntry("escalatedAttempts", 1)
                .containsEntry("stops", 0).containsEntry("handTasks", 0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> review = (List<Map<String, Object>>) r.info().get("review");
        assertThat(review).hasSize(2);
        assertThat(review.get(0)).containsEntry("rounds", 1).containsEntry("nonBlockingFindings", 1).containsEntry("openFindings", 1);
        assertThat(review.get(1)).containsEntry("rounds", 2);
        @SuppressWarnings("unchecked")
        Map<String, Object> cost = (Map<String, Object>) r.info().get("cost");
        assertThat(cost).containsEntry("runs", 5).containsEntry("premiumRequests", 5.0).containsEntry("failedRuns", 0);
    }

    @Test
    void aMissingPrFailsThePrChecksOnly(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> b.missingPr = true), 0);
        assertThat(failed(r)).containsExactly("prs", "last-pr-deviations");
        assertThat(check(r, "prs").lines()).anyMatch(l -> l.contains("p2") && l.contains("no PR record"));
        assertThat(check(r, "last-pr-deviations").detail()).contains("missing");
        assertThat(r.passed()).isFalse();
    }

    @Test
    void aRedFinalPrecheckFailsOnlyThatCheck(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> b.redPrecheck = true), 0);
        assertThat(failed(r)).containsExactly("final-precheck");
        assertThat(check(r, "final-precheck").detail()).contains("'red'").contains("1 test failed");
    }

    @Test
    void aMissingPatchFailsThePatchAndEffectiveContractChecks(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> b.missingPatch = true), 0);
        assertThat(failed(r)).containsExactly("effective-contract", "patches");
        assertThat(check(r, "patches").lines()).anyMatch(l -> l.contains("no patch for D-005"))
                .anyMatch(l -> l.contains("no active entry order-status/D-005"));
        assertThat(check(r, "effective-contract").lines()).anyMatch(l -> l.startsWith("FAIL C5") && l.contains("customerReference"));
    }

    // ---- other ways to be wrong ----

    @Test
    void anUnpushedPhaseBranchFails(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> b.unpushed = true), 0);
        assertThat(failed(r)).contains("branches");
        assertThat(check(r, "branches").lines()).anyMatch(l -> l.contains("p2 is not in origin"));
    }

    @Test
    void aBranchThatIsNotPartOfTheFeatureInOriginFails(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> { });
        f.git(f.workspace, "remote", "set-url", "origin", f.origin.toString());
        f.git(f.workspace, "branch", "scratch", "main");
        f.git(f.workspace, "push", "-q", "origin", "scratch");
        BuildResult r = grade(f, 0);
        assertThat(failed(r)).containsExactly("branches");
        assertThat(check(r, "branches").lines()).anyMatch(l -> l.contains("not part of the feature: scratch"));
    }

    @Test
    void aBranchNotBasedOnTheOneBelowFails(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> { });
        // p2 re-made from main: it no longer holds p1
        f.git(f.workspace, "switch", "-q", "main");
        f.git(f.workspace, "branch", "-f", BuildFixture.PREFIX + "p2", "main");
        BuildResult r = grade(f, 0);
        assertThat(check(r, "branches").status()).isEqualTo("fail");
        assertThat(check(r, "branches").lines()).anyMatch(l -> l.contains("is not based on " + BuildFixture.PREFIX + "p1"));
    }

    @Test
    void aTaskThatIsNotTickedFails(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> b.untickedTask = true), 0);
        assertThat(check(r, "tasks-ticked").status()).isEqualTo("fail");
        assertThat(check(r, "tasks-ticked").lines()).anyMatch(l -> l.contains("P1-T2 is not ticked"));
    }

    @Test
    void aMissingTrailerLineFails(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> b.badTrailer = true), 0);
        assertThat(failed(r)).containsExactly("trailers");
        assertThat(check(r, "trailers").lines()).anyMatch(l -> l.contains("P1-T2") && l.contains("5 line(s), expected 6"));
    }

    @Test
    void aSetupCommitWithATrailerFails(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> b.setupHasTrailer = true), 0);
        assertThat(failed(r)).containsExactly("setup-commit");
        assertThat(check(r, "setup-commit").detail()).contains("carries an AI trailer");
    }

    @Test
    void aPrFileWithoutTheMarkerOrTheDeviationsFails(@TempDir Path dir) throws IOException {
        BuildResult noMarker = grade(fixture(dir.resolve("a"), b -> b.prWithoutMarker = true), 0);
        assertThat(check(noMarker, "prs").lines()).anyMatch(l -> l.contains("no 'AI-Assisted: yes' line"));
        BuildResult noDev = grade(fixture(dir.resolve("b"), b -> b.prWithoutDeviations = true), 0);
        assertThat(check(noDev, "prs").lines()).anyMatch(l -> l.contains("'Contract deviations' section is empty"));
        assertThat(check(noDev, "last-pr-deviations").status()).isEqualTo("fail");
    }

    @Test
    void theLastPrMustListAllFiveDeviationsWithSideAndOwner(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> b.lastPrListsOnlyPatched = true), 0);
        assertThat(failed(r)).containsExactly("last-pr-deviations");
        assertThat(check(r, "last-pr-deviations").lines()).anyMatch(l -> l.contains("D-002") && l.contains("is not in"))
                .anyMatch(l -> l.contains("D-004") && l.contains("is not in"));
        // the two patched ones are fine
        assertThat(check(r, "last-pr-deviations").lines()).anyMatch(l -> l.equals("ok   D-001 design, API designers"));
    }

    @Test
    void aDeviationWithTheWrongOwnerInThePrFails(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> { });
        Path pr = f.workspace.resolve(".aisdlc/local/pr-order-status-p2.md");
        TextFiles.write(pr, TextFiles.read(pr).replace("| order-status/D-003 | shipment.carrierCode | BA |", "| order-status/D-003 | shipment.carrierCode | nobody |"));
        BuildResult r = grade(f, 0);
        assertThat(failed(r)).containsExactly("last-pr-deviations");
        assertThat(check(r, "last-pr-deviations").detail()).contains("D-003").contains("owner 'BA'");
    }

    @Test
    void aFinalPrecheckWithNoContractCallsOrWithViolationsFails(@TempDir Path dir) throws IOException {
        BuildResult none = grade(fixture(dir.resolve("a"), b -> b.noContractCalls = true), 0);
        assertThat(check(none, "final-precheck").lines()).anyMatch(l -> l.contains("contract calls: 0"));
        BuildResult bad = grade(fixture(dir.resolve("b"), b -> b.violations = true), 0);
        assertThat(check(bad, "final-precheck").lines()).anyMatch(l -> l.contains("1 contract violation(s)") && l.contains("createdAt"));
    }

    @Test
    void theFinalPrecheckMustBeForcedAndOnTheTopBranchTip(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> { });
        Path pc = f.workspace.resolve(".aisdlc/local/prechecks/order-status/PC-0009.json");
        JsonNode j = Json.readTree(pc);
        ((com.fasterxml.jackson.databind.node.ObjectNode) j).put("head", "0000000000000000000000000000000000000000");
        Json.write(pc, j);
        BuildResult r = grade(f, 0);
        assertThat(check(r, "final-precheck").lines()).anyMatch(l -> l.contains("the top branch is at"));

        Files.delete(pc);
        BuildResult none = grade(f, 0);
        assertThat(check(none, "final-precheck").detail()).contains("no forced precheck result");
    }

    @Test
    void onStateSchema3StageTwelveIsTheRetroAndThirteenIsComplete(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> b.notComplete = true);
        java.nio.file.Path state = f.workspace.resolve(".aisdlc/local/" + BuildFixture.FEATURE + ".json");
        com.fasterxml.jackson.databind.node.ObjectNode n =
                (com.fasterxml.jackson.databind.node.ObjectNode) aisdlc.core.Json.readTree(state);
        n.put("schema", 3);
        n.put("stage", 12);
        aisdlc.core.Json.write(state, n);
        assertThat(check(grade(f, 0), "run-completed").lines()).anyMatch(l -> l.contains("stage 12, not complete (stage 13)"));
        n.put("stage", 13);
        aisdlc.core.Json.write(state, n);
        assertThat(failed(grade(f, 0))).doesNotContain("run-completed");
    }

    @Test
    void aNotCompleteFeatureOrAStoppedWorkFailsTheCompletionCheck(@TempDir Path dir) throws IOException {
        BuildResult open = grade(fixture(dir.resolve("a"), b -> b.notComplete = true), 0);
        assertThat(failed(open)).containsExactly("run-completed");
        assertThat(check(open, "run-completed").lines()).anyMatch(l -> l.contains("stage 11, not complete"));
        BuildResult stopped = grade(fixture(dir.resolve("b"), b -> b.stoppedWork = true), 0);
        assertThat(check(stopped, "run-completed").lines()).anyMatch(l -> l.contains("work P1-T2 stopped"));
    }

    @Test
    void aHaltedOrFailedModelRunFails(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> { });
        Path runs = f.out.resolve("runs.json");
        JsonNode j = Json.readTree(runs);
        ((com.fasterxml.jackson.databind.node.ObjectNode) j).put("halted", "stage 8 did not finish");
        ((com.fasterxml.jackson.databind.node.ObjectNode) j.get("runs").get(1)).put("exitCode", 1).put("outcome", "exit code 1");
        Json.write(runs, j);
        BuildResult r = grade(f, 0);
        assertThat(failed(r)).containsExactly("run-completed");
        assertThat(check(r, "run-completed").lines()).anyMatch(l -> l.contains("the eval stopped: stage 8 did not finish"))
                .anyMatch(l -> l.contains("run build-p1 ended: exit code 1"))
                .anyMatch(l -> l.contains("non-zero exit code"));
    }

    @Test
    void aSmokeRunGradesOnlyTheFirstPhases(@TempDir Path dir) throws IOException {
        BuildResult r = grade(fixture(dir, b -> { }), 1);
        assertThat(r.phases()).isEqualTo(1);
        assertThat(r.planPhases()).isEqualTo(2);
        assertThat(r.full()).isFalse();
        assertThat(statuses(r)).containsEntry("branches", "pass").containsEntry("tasks-ticked", "pass").containsEntry("trailers", "pass")
                .containsEntry("setup-commit", "pass").containsEntry("reports", "pass").containsEntry("prs", "pass")
                .containsEntry("run-completed", "pass");
        assertThat(check(r, "run-completed").detail()).contains("not graded in a smoke run of 1 of 2");
        assertThat(check(r, "branches").lines()).noneMatch(l -> l.contains("/p2 at"));
        // the final precheck of the fixture ran on p2, so it is not the one of the top branch of this smaller scope
        assertThat(check(r, "final-precheck").status()).isEqualTo("fail");
    }

    @Test
    void aWorkspaceWithNoPlanFailsEveryCheckThatNeedsOne(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> { });
        f.git(f.workspace, "switch", "-q", "main");
        for (String b : List.of("plan", "p1", "p2")) {
            f.git(f.workspace, "branch", "-D", BuildFixture.PREFIX + b);
        }
        BuildResult r = grade(f, 0);
        assertThat(r.phases()).isZero();
        assertThat(check(r, "branches").detail()).contains("no plan.md");
        assertThat(r.passed()).isFalse();
    }

    // ---- trailer text ----

    @Test
    void theTrailerBlockMustBeExactlyTheSixLines(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> { });
        GitRepo repo = new GitRepo(ProcessRunner.system(), f.workspace);
        String good = repo.log("main.." + BuildFixture.PREFIX + "p1").stream().filter(c -> c.subject().startsWith("P1-T2")).findFirst().orElseThrow().message();
        BuildKey key = BuildKey.load(BuildFixture.KEY);
        BuildResult ok = grade(f, 0);
        assertThat(check(ok, "trailers").status()).isEqualTo("pass");
        assertThat(good).contains("AI-Task: P1-T2").endsWith("AI-Framework: aisdlc 0.1.0");
        assertThat(key.agents).containsExactly("aisdlc:builder", "aisdlc:builder-opus");

        // a wrong task, a wrong order, an extra line and a missing blank line are each caught
        for (String[] c : new String[][] {
                {good.replace("AI-Task: P1-T2", "AI-Task: P1-T9"), "line 5"},
                {good.replace("AI-Assisted: yes\nAI-Tool: GitHub Copilot", "AI-Tool: GitHub Copilot\nAI-Assisted: yes"), "line 1"},
                {good + "\nAI-Extra: x", "7 line(s)"},
                {good.replace("\n\nAI-Assisted", "\nAI-Assisted"), "0 line(s)"},
                {good.replace("AI-Agent: aisdlc:builder", "AI-Agent: someone-else"), "line 3"},
                {good.replace("AI-Framework: aisdlc 0.1.0", "AI-Framework: 0.1.0"), "line 6"}}) {
            assertThat(problemsOf(c[0], "P1-T2")).as(c[1]).anyMatch(p -> p.contains(c[1]));
        }
        assertThat(problemsOf(good, "P1-T2")).isEmpty();
        assertThat(problemsOf(good.replace("AI-Agent: aisdlc:builder", "AI-Agent: aisdlc:builder-opus"), "P1-T2")).isEmpty();
    }

    @Test
    void aUiRunWithTheReportedModelTrailerPassesEveryCheck(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> b.reportedModel = true);
        BuildResult r = grade(f, 0, "ui");
        assertThat(failed(r)).as(r.checks().toString()).isEmpty();
        assertThat(check(r, "trailers").status()).isEqualTo("pass");
        GitRepo repo = new GitRepo(ProcessRunner.system(), f.workspace);
        assertThat(repo.log("main.." + BuildFixture.PREFIX + "p1").stream().map(GitRepo.Commit::message))
                .anyMatch(m -> m.contains("AI-Model-Reported: claude-sonnet-5.5") && !m.contains("AI-Model-Configured"));
    }


    @Test
    void eitherModelTrailerIsAcceptedButOnlyThose() {
        String configured = BuildFixture.trailers("aisdlc:builder", "P1-T2");
        String reported = BuildFixture.trailers("aisdlc:builder", "P1-T2", true);
        assertThat(problemsOf("P1-T2: x" + configured, "P1-T2")).isEmpty();
        assertThat(problemsOf("P1-T2: x" + reported, "P1-T2")).isEmpty();
        List<String> wrong = problemsOf("P1-T2: x" + configured.replace("AI-Model-Configured", "AI-Model-Other"), "P1-T2");
        assertThat(wrong).anyMatch(p -> p.contains("line 4") && p.contains("AI-Model-Reported"));
        List<String> blank = problemsOf("P1-T2: x" + configured.replace("AI-Model-Configured: claude-sonnet-5.5",
                "AI-Model-Reported:"), "P1-T2");
        assertThat(blank).anyMatch(p -> p.contains("line 4"));
    }

    private static List<String> problemsOf(String message, String task) {
        return problemsOf(message, task, "ui");
    }

    private static List<String> problemsOf(String message, String task, String frontEnd) {
        // the grader's check is an instance method; reach it through a throw-away grader on an empty folder
        BuildKey key = BuildKey.load(BuildFixture.KEY);
        BuildGrader g = newGrader(key, frontEnd);
        return g.trailerProblems(message, task);
    }

    private static BuildGrader newGrader(BuildKey key, String frontEnd) {
        try {
            var ctor = BuildGrader.class.getDeclaredConstructor(BuildKey.class, BuildGrader.Options.class);
            ctor.setAccessible(true);
            return ctor.newInstance(key, new BuildGrader.Options(Path.of("."), null, 0, null, null, List.of(),
                    req -> ProcessRunner.Result.of(1, ""), "t", frontEnd));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** m13: the value of the model trailer is the tier model, and a reported model only comes from the UI. */
    @Test
    void theModelTrailerMustNameTheTierModel() {
        String good = BuildFixture.trailers("aisdlc:builder", "P1-T2");
        String wrongModel = good.replace("claude-sonnet-5.5", "gpt-5");
        for (String front : new String[] {"cli", "ui"}) {
            List<String> p = problemsOf("P1-T2: x" + wrongModel, "P1-T2", front);
            assertThat(p).as(front).anyMatch(x -> x.contains("line 4") && x.contains("gpt-5") && x.contains("claude-sonnet-5.5"));
        }
        String wrongReported = BuildFixture.trailers("aisdlc:builder", "P1-T2", true).replace("claude-sonnet-5.5", "gpt-5");
        assertThat(problemsOf("P1-T2: x" + wrongReported, "P1-T2", "ui")).anyMatch(x -> x.contains("gpt-5"));
        assertThat(problemsOf("P1-T2: x" + good, "P1-T2", "cli")).isEmpty();
    }

    @Test
    void aReportedModelTrailerIsOnlyRightOnACommitTheUiMade() {
        String configured = BuildFixture.trailers("aisdlc:builder", "P1-T2");
        String reported = BuildFixture.trailers("aisdlc:builder", "P1-T2", true);
        assertThat(problemsOf("P1-T2: x" + reported, "P1-T2", "ui")).isEmpty();
        assertThat(problemsOf("P1-T2: x" + configured, "P1-T2", "ui")).as("the UI falls back to the configured model").isEmpty();
        assertThat(problemsOf("P1-T2: x" + configured, "P1-T2", "cli")).isEmpty();
        List<String> p = problemsOf("P1-T2: x" + reported, "P1-T2", "cli");
        assertThat(p).anyMatch(x -> x.contains("line 4") && x.contains("AI-Model-Reported") && x.contains("only the UI"));
    }

    @Test
    void aCliRunWhoseCommitsCarryTheReportedTrailerFailsTheTrailersCheck(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> b.reportedModel = true);
        BuildResult r = grade(f, 0, "cli");
        assertThat(check(r, "trailers").status()).isEqualTo("fail");
        Run viaCommand = command(f, dir.resolve("report-cli"), BuildFixture.KEY);
        assertThat(viaCommand.exit()).isEqualTo(1);
        assertThat(viaCommand.out()).contains("FAIL  trailers");
        Run ui = command(f, dir.resolve("report-ui"), BuildFixture.KEY, "--front-end", "ui");
        assertThat(ui.exit()).as(ui.err() + ui.out()).isZero();
        Run bad = command(f, dir.resolve("report-bad"), BuildFixture.KEY, "--front-end", "web");
        assertThat(bad.exit()).isEqualTo(2);
    }

    @Test
    void theTierModelsCanBeGivenOnTheCommandLine(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir, b -> { });
        Run other = command(f, dir.resolve("report-a"), BuildFixture.KEY, "--model", "claude-opus-5.5");
        assertThat(other.exit()).isEqualTo(1);
        assertThat(other.out()).contains("FAIL  trailers");
        Run both = command(f, dir.resolve("report-b"), BuildFixture.KEY, "--model", "claude-opus-5.5", "--model", "claude-sonnet-5.5");
        assertThat(both.exit()).as(both.err() + both.out()).isZero();
    }

    // ---- the key ----

    @Test
    void theShippedKeyParses() {
        BuildKey key = BuildKey.load(BuildFixture.KEY);
        assertThat(key.feature).isEqualTo("order-status");
        assertThat(key.models).containsExactly("claude-sonnet-5.5");
        assertThat(key.deviations).extracting(BuildKey.Deviation::id).containsExactly("D-001", "D-002", "D-003", "D-004", "D-005");
        assertThat(key.deviations).filteredOn(BuildKey.Deviation::patch).extracting(BuildKey.Deviation::id).containsExactly("D-001", "D-005");
        assertThat(key.deviations).extracting(BuildKey.Deviation::side).containsExactly("design", "contract", "contract", "assumption", "design");
        assertThat(key.effective).hasSize(13);
        assertThat(key.effectiveFile()).isEqualTo("docs/aisdlc/contract/orders-api.effective.yaml");
        assertThat(key.branch(0)).isEqualTo("aisdlc/order-status/plan");
        assertThat(key.branch(3)).isEqualTo("aisdlc/order-status/p3");
    }

    @Test
    void aKeyWithAnUnknownOperationOrNoFileIsRefused(@TempDir Path dir) throws IOException {
        assertThatThrownBy(() -> BuildKey.load(dir.resolve("nope.yaml"))).isInstanceOf(AisdlcException.class).hasMessageContaining("does not exist");
        Path bad = dir.resolve("bad.yaml");
        Files.writeString(bad, "feature: order-status\nbaseBranch: main\nbranchPrefix: aisdlc\ncontractName: orders-api\n"
                + "trailers: { tool: t, agents: [a], models: [m] }\ndeviations:\n  - { id: D-001, side: design, owner: o }\n"
                + "effective:\n  - { pointer: /x, nonsense: y }\n");
        assertThatThrownBy(() -> BuildKey.load(bad)).isInstanceOf(AisdlcException.class).hasMessageContaining("none of");
        Path noModels = dir.resolve("no-models.yaml");
        Files.writeString(noModels, "feature: order-status\nbaseBranch: main\nbranchPrefix: aisdlc\ncontractName: orders-api\n"
                + "trailers: { tool: t, agents: [a] }\ndeviations:\n  - { id: D-001, side: design, owner: o }\n");
        assertThatThrownBy(() -> BuildKey.load(noModels)).isInstanceOf(AisdlcException.class).hasMessageContaining("trailers.models");
    }

    @Test
    void thePlanViewReadsBoxesKindsAndSupersession() {
        PlanView p = PlanView.parse("## Phases\n### P1: One\n- [x] P1-T1: A\n  - Kind: contract-setup\n  - Files: pom.xml\n"
                + "- [ ] P1-T2: B\n  - Files: x\n  - Superseded by: P1-T3\n### P2: Two\n- [X] P2-T1: C\n  - Finished by: aisdlc:builder\n");
        assertThat(p.phases()).isEqualTo(2);
        assertThat(p.tasks()).extracting(PlanView.Task::id).containsExactly("P1-T1", "P1-T2", "P2-T1");
        assertThat(p.tasks().get(0).contractSetup()).isTrue();
        assertThat(p.tasks().get(0).ticked()).isTrue();
        assertThat(p.tasks().get(1).superseded()).isTrue();
        assertThat(p.tasks().get(1).ticked()).isFalse();
        assertThat(p.tasks().get(2).ticked()).isTrue();
        assertThat(p.tasks().get(2).finishedBy()).isEqualTo("aisdlc:builder");
        assertThat(p.tasksOfPhase(1)).hasSize(2);
    }

    // ---- the command ----

    private record Run(int exit, String out, String err) {
    }

    private static Run command(BuildFixture f, Path out, Path key, String... extra) {
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        List<String> args = new ArrayList<>(List.of("grade-build", "--workspace", f.workspace.toString(), "--origin", f.origin.toString(),
                "--key", key.toString(), "--out", out.toString(), "--runs", f.out.resolve("runs.json").toString()));
        args.addAll(List.of(extra));
        int exit = Main.run(args.toArray(new String[0]), new PrintWriter(o), new PrintWriter(e));
        return new Run(exit, o.toString(), e.toString());
    }

    @Test
    void theCommandWritesTheReportAndExitsZeroWhenGreen(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir.resolve("fx"), b -> { });
        Path out = dir.resolve("report");
        Run r = command(f, out, BuildFixture.KEY);
        assertThat(r.exit()).as(r.err() + r.out()).isZero();
        assertThat(r.out()).contains("Build eval GREEN: 11 of 11 checks passed");
        JsonNode j = Json.readTree(out.resolve("report.json"));
        assertThat(j.get("passed").asBoolean()).isTrue();
        assertThat(j.get("summary").get("failed").asInt()).isZero();
        assertThat(j.get("checks")).hasSize(11);
        assertThat(j.get("totals").get("attempts").asInt()).isEqualTo(4);
        assertThat(j.get("cost").get("premiumRequests").asDouble()).isEqualTo(5.0);
        String md = TextFiles.read(out.resolve("report.md"));
        assertThat(md).contains("**GREEN**").contains("## Checks").contains("## Attempts, escalations and stops")
                .contains("## Review rounds").contains("## Cost").contains("P2-T1 | task | done | 3 | 2 | yes");
    }

    @Test
    void theCommandExitsOneWhenACheckFails(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir.resolve("fx"), b -> b.missingPr = true);
        Path out = dir.resolve("report");
        Run r = command(f, out, BuildFixture.KEY);
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.out()).contains("Build eval RED").contains("FAIL  prs");
        assertThat(TextFiles.read(out.resolve("report.md"))).contains("**RED**");
        assertThat(Json.readTree(out.resolve("report.json")).get("passed").asBoolean()).isFalse();
    }

    @Test
    void theCommandRefusesAKeyOrAnOutputInsideTheWorkspace(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir.resolve("fx"), b -> { });
        Path inside = f.workspace.resolve("expect.yaml");
        Files.copy(BuildFixture.KEY, inside);
        Run keyInside = command(f, dir.resolve("report"), inside);
        assertThat(keyInside.exit()).isEqualTo(2);
        assertThat(keyInside.err()).contains("outside the workspace");
        Run outInside = command(f, f.workspace.resolve("out"), BuildFixture.KEY);
        assertThat(outInside.exit()).isEqualTo(2);
    }

    @Test
    void theCommandAcceptsASmokeScopeAndASavedPrecheck(@TempDir Path dir) throws IOException {
        BuildFixture f = fixture(dir.resolve("fx"), b -> { });
        Path saved = dir.resolve("final.json");
        Files.copy(f.workspace.resolve(".aisdlc/local/prechecks/order-status/PC-0009.json"), saved);
        Run r = command(f, dir.resolve("report"), BuildFixture.KEY, "--max-phases", "2", "--final-precheck", saved.toString());
        assertThat(r.exit()).as(r.err() + r.out()).isZero();
        Run bad = command(f, dir.resolve("report2"), BuildFixture.KEY, "--max-phases", "-1");
        assertThat(bad.exit()).isEqualTo(2);
    }

    @Test
    void theHelpListsTheNewCommand() {
        StringWriter o = new StringWriter();
        int exit = Main.run(new String[] {"grade-build", "--help"}, new PrintWriter(o), new PrintWriter(new StringWriter()));
        assertThat(exit).isZero();
        assertThat(o.toString()).contains("--workspace").contains("--origin").contains("--key").contains("--max-phases")
                .contains("--final-precheck").contains("--runs");
    }
}
