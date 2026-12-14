package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The rules of the step engine, stage by stage (spec: "Step engine"). */
class StepEngineTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
    }

    Answer step() {
        return env.steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, null, false);
    }

    /** Takes the round-1 agent answer and has the fake agent add the given questions. */
    Answer round(aisdlc.questions.NewQuestion... qs) {
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        if (qs.length > 0) {
            env.questions().add(List.of(qs));
        }
        return a;
    }

    // ---- stages 0 to 3 ----

    @Test
    void stage0IsDoneOnceFolderBranchAndStateExist() {
        env.start();
        Answer a = step();
        assertThat(a.kind).isEqualTo("done");
        assertThat(a.stage).isZero();
        assertThat(a.id).startsWith("S-");
        assertThat(a.token).isNull();
        assertThat(a.feature).isEqualTo(TestEnv.FEATURE);
    }

    @Test
    void stage0StopsWhenTheFeatureFolderIsGone() throws IOException {
        env.start();
        Files.delete(env.featureDir());
        Answer a = step();
        assertThat(a.kind).isEqualTo("stop");
        assertThat(a.reason).contains("feature folder");
    }

    @Test
    void stage1GathersInputsUntilTheDeveloperSaysTheyAreComplete() throws IOException {
        env.start();
        env.setStage(1);
        Answer a = step();
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo("gather-inputs");
        assertThat(a.human.command).startsWith("aisdlc input done");
        assertThat(a.message).contains("aisdlc ingest <design.docx>").contains("aisdlc input add").contains("aisdlc note add")
                .contains("Inputs so far: none");
        env.ingest();
        Answer still = step();
        assertThat(still.kind).as("stage 1 no longer ends by itself (T-28)").isEqualTo("human");
        assertThat(still.message).contains("the design (order-status-api-design.docx)");
        env.inputDone();
        assertThat(step().kind).isEqualTo("done");
    }

    @Test
    void stage2AsksForThePinUntilPinJsonExists() throws IOException {
        env.start();
        env.setStage(2);
        Answer a = step();
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.command).startsWith("aisdlc contract pin ");
        env.pin();
        assertThat(step().kind).isEqualTo("done");
    }

    @Test
    void stage3RunsTheContractCheckItselfWhenFindingsAreMissingOrOlderThanThePin() throws IOException {
        env.start();
        env.ingest();
        env.pin();
        env.setStage(3);
        Path findings = env.featureDir().resolve("findings.json");
        assertThat(findings).doesNotExist();
        Answer a = step();
        assertThat(a.kind).isEqualTo("done");
        assertThat(findings).exists();
        String first = Json.readTree(findings).path("generatedAt").asText();

        env.minutes(5);
        assertThat(step().kind).isEqualTo("done");
        assertThat(Json.readTree(findings).path("generatedAt").asText()).as("up to date: not run again").isEqualTo(first);

        // a changed contract is pinned again: the findings are older than the pin
        Path changed = env.outside.resolve("orders-api-changed.yaml");
        TextFiles.write(changed, TextFiles.read(env.resource("orders-api.yaml")) + "\n# changed\n");
        new aisdlc.contract.ContractPin(env.root, env.clock).pin(changed, "orders-api", TestEnv.FEATURE);
        assertThat(step().kind).isEqualTo("done");
        assertThat(Json.readTree(findings).path("generatedAt").asText()).isNotEqualTo(first);
    }

    @Test
    void stage3ReopensFindingsThatWereMarkedStaleWhenItRunsTheCheckAgain() throws IOException {
        env.start();
        env.ingest();
        env.pin();
        env.checkContract();
        env.setStage(3);
        Path findings = env.featureDir().resolve("findings.json");
        TextFiles.write(findings, TextFiles.read(findings).replace("\"status\": \"open\"", "\"status\": \"stale\""));
        Path changed = env.outside.resolve("orders-api-changed.yaml");
        TextFiles.write(changed, TextFiles.read(env.resource("orders-api.yaml")) + "\n# changed\n");
        new aisdlc.contract.ContractPin(env.root, env.clock).pin(changed, "orders-api", TestEnv.FEATURE);
        assertThat(step().kind).isEqualTo("done");
        assertThat(TextFiles.read(findings)).doesNotContain("stale");
    }

    @Test
    void stage3AsksForThePinWhenThereIsNone() throws IOException {
        env.start();
        env.ingest();
        env.setStage(3);
        Answer a = step();
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.command).contains("contract pin");
    }

    @Test
    void stage3IsDoneWithNoMappingTableWhenTheFeatureHasNoDesign() throws IOException {
        env.start();
        env.pin();
        env.setStage(3); // no design ingested (slice 2, T-7)
        Answer a = step();
        assertThat(a.kind).isEqualTo("done");
        assertThat(a.message).contains("no design mapping table");
        assertThat(env.featureDir().resolve("findings.json")).doesNotExist();
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).ok()).as("its exit check passes").isTrue();
    }

    @Test
    void stage3StopsWithTheReasonWhenTheCheckCannotRun() throws IOException {
        env.start();
        env.ingest();
        env.pin();
        TextFiles.write(env.root.resolve("docs/aisdlc/contract/orders-api.yaml"), "not: [an, openapi");
        env.setStage(3);
        Answer a = step();
        assertThat(a.kind).isEqualTo("stop");
        assertThat(a.reason).isNotBlank();
    }

    // ---- stage 4: the agent round ----

    @Test
    void firstGrillStepIsAnAgentAnswerWithTokenBriefModelAndGuards() throws IOException {
        env.readyForGrill();
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.token).matches("[0-9a-f]{32}");
        assertThat(a.id).matches("S-[0-9a-f]{12}");
        assertThat(a.agent.name).isEqualTo("aisdlc:griller");
        assertThat(a.agent.model).isEqualTo("claude-sonnet-5.5");
        assertThat(a.agent.brief).matches("\\.aisdlc/local/briefs/[0-9a-f]{16}\\.md");
        String brief = TextFiles.read(env.briefFile(a));
        assertThat(brief).contains("grilling round 1 for order-status")
                .contains("aisdlc platform instructions")
                .contains("docs/aisdlc/order-status/design/chunks/status-derivation.md")
                .contains("F-001")
                .doesNotContain("{{").doesNotContain(a.token);

        // the state keeps only the hash of the token
        FeatureState s = env.state();
        assertThat(s.openStep.tokenSha256).isEqualTo(Ids.sha256(a.token));
        assertThat(TextFiles.read(env.root.resolve(".aisdlc/local/order-status.json"))).doesNotContain(a.token);
        assertThat(s.grill.round).isEqualTo(1);
        assertThat(s.run.id).startsWith("R-");
        assertThat(s.run.leaseUntil).isEqualTo("2026-12-13T14:00:00Z");
        assertThat(s.openStep.leaseUntil).isEqualTo("2026-12-13T14:00:00Z");

        // the guards see the run, the agent step and the web tool names
        JsonNode g = env.guardJson();
        assertThat(g.path("run").path("id").asText()).isEqualTo(s.run.id);
        assertThat(g.path("run").path("leaseUntil").asText()).isEqualTo("2026-12-13T14:00:00Z");
        assertThat(g.path("run").path("agentStep").path("agent").asText()).isEqualTo("aisdlc:griller");
        assertThat(g.path("run").path("agentStep").path("stage").asInt()).isEqualTo(4);
        assertThat(g.path("run").path("agentStep").path("feature").asText()).isEqualTo("order-status");
        assertThat(g.path("configurable").path("webTools").toString()).contains("web_fetch");
        assertThat(Json.pretty(a)).startsWith("{\n  \"kind\" : \"agent\"".replace(" :", ":")) ;
    }

    @Test
    void briefInlinesPlatformInstructionsThenTheTeamsInThatOrder() throws IOException {
        env.readyForGrill();
        Path team = tmp.resolve("team");
        TextFiles.write(team.resolve("instructions/a.instructions.md"), "TEAM RULE ONE\n");
        StepEngine withTeam = new StepEngine(env.engineWithTeam(team));
        Answer a = withTeam.step(TestEnv.FEATURE, "cli", false);
        String brief = TextFiles.read(env.briefFile(a));
        assertThat(brief).contains("aisdlc platform instructions").contains("TEAM RULE ONE");
        assertThat(brief.indexOf("aisdlc platform instructions")).isLessThan(brief.indexOf("TEAM RULE ONE"));
    }

    @Test
    void theModelComesFromThePlatformTiersWhenMappedElseFromTheAgentFile() throws IOException {
        env.readyForGrill();
        Briefs briefs = new Briefs(env.engine);
        assertThat(briefs.model("aisdlc:griller")).isEqualTo("claude-sonnet-5.5");
        Path home = tmp.resolve("home");
        TextFiles.write(home.resolve("platform.yaml"), "models:\n  tiers:\n    strong: claude-opus-5.5\n  agents:\n    griller: strong\n");
        TextFiles.write(home.resolve("plugin/agents/other.agent.md"), "---\nname: other\nmodel: claude-haiku-9\n---\nbody\n");
        Engine e = new Engine(env.root, aisdlc.core.Locations.of(home, null), env.clock, env.jar);
        assertThat(new Briefs(e).model("aisdlc:griller")).isEqualTo("claude-opus-5.5");
        assertThat(new Briefs(e).model("aisdlc:other")).isEqualTo("claude-haiku-9");
        assertExit(2, () -> new Briefs(e).model("aisdlc:missing"));
    }

    @Test
    void aTeamAgentsModelComesFromItsOwnPluginsAgentFileByItsPrefix() throws IOException {
        env.readyForGrill();
        Path team = tmp.resolve("team");
        TextFiles.write(team.resolve("plugin/plugin.json"), "{ \"name\": \"team-x\" }\n");
        TextFiles.write(team.resolve("plugin/agents/asker.agent.md"),
                "---\nname: asker\ndescription: asks\nmodel: claude-team-7\n---\nAsk.\n");
        Engine withTeam = env.engineWithTeam(team);
        assertThat(new Briefs(withTeam).model("team-x:asker")).isEqualTo("claude-team-7");
        assertThat(new Briefs(withTeam).model("aisdlc:griller")).as("platform agents as before").isEqualTo("claude-sonnet-5.5");
        assertExit(2, () -> new Briefs(withTeam).model("team-y:asker")).as("another plugin's prefix is not this kit");
        assertExit(2, () -> new Briefs(withTeam).model("aisdlc:asker")).as("the platform plugin has no asker");
        assertExit(2, () -> new Briefs(env.engine).model("team-x:asker")).as("no team kit");

        env.config("agents:\n  grill: team-x:asker\n");
        Answer a = new StepEngine(withTeam).step(TestEnv.FEATURE, "cli", false);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("team-x:asker");
        assertThat(a.agent.model).isEqualTo("claude-team-7");
    }

    @Test
    void aTeamAgentsModelIsFoundInTheRenderedPluginUnderTheUserHome() throws IOException {
        env.readyForGrill();
        Path user = tmp.resolve("user");
        TextFiles.write(user.resolve("plugins/team-x/agents/asker.md"),
                "---\nname: asker\ndescription: asks\nmodel: claude-team-8\n---\nAsk.\n");
        Engine e = new Engine(env.root, aisdlc.core.Locations.of(env.platformHome, null, user), env.clock, env.jar);
        assertThat(new Briefs(e).model("team-x:asker")).isEqualTo("claude-team-8");
        assertExit(2, () -> new Briefs(e).model("../plugins/team-x:asker"));
    }

    @Test
    void askingAgainWhileAnAnswerIsOpenShowsItWithoutItsToken() throws IOException {
        env.readyForGrill();
        Answer first = step();
        Answer again = step();
        assertThat(again.open).isTrue();
        assertThat(again.token).isNull();
        assertThat(again.id).isEqualTo(first.id);
        assertThat(again.kind).isEqualTo("agent");
        assertThat(again.agent.brief).isEqualTo(first.agent.brief);
    }

    @Test
    void theOtherFrontEndIsToldTheStepRunsElsewhere() throws IOException {
        env.readyForGrill();
        step();
        assertExit(3, () -> env.steps.step(TestEnv.FEATURE, "ui", false))
                .hasMessageContaining("running elsewhere").hasMessageContaining("2026-12-13T10:00:00Z");
    }

    @Test
    void aReportWithAWrongOrMissingTokenOrIdIsRefused() throws IOException {
        env.readyForGrill();
        Answer a = step();
        assertExit(3, () -> env.steps.after(TestEnv.FEATURE, a.id, "0".repeat(32), null, false)).hasMessageContaining("token");
        assertExit(3, () -> env.steps.after(TestEnv.FEATURE, a.id, null, null, false)).hasMessageContaining("token");
        assertExit(3, () -> env.steps.after(TestEnv.FEATURE, "S-000000000000", a.token, null, false)).hasMessageContaining("no open step");
        assertThat(env.state().openStep).as("the step stays open").isNotNull();
    }

    @Test
    void afterTheAgentTheNextAnswerIsPrintedAndTheAgentStepLeavesTheGuards() throws IOException {
        env.readyForGrill();
        Answer a = round(TestEnv.q("Which time zone?", "developer", true, "high"));
        Answer next = after(a);
        assertThat(next.kind).isEqualTo("ask");
        assertThat(env.state().openStep.kind).isEqualTo("ask");
        JsonNode run = env.guardJson().path("run");
        assertThat(run.path("id").asText()).startsWith("R-");
        assertThat(run.path("agentStep").isNull()).as("an ask is not an agent step").isTrue();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("grill.round.completed"));
    }

    @Test
    void askAnswerCarriesTheQuestionAndTheRecordCommand() throws IOException {
        env.readyForGrill();
        Answer a = round(TestEnv.q("Which time zone?", "developer", true, "high", "status-derivation"));
        Answer ask = after(a);
        assertThat(ask.token).matches("[0-9a-f]{32}");
        assertThat(ask.ask.questionId).isEqualTo("GQ-001");
        assertThat(ask.ask.question).isEqualTo("Which time zone?");
        assertThat(ask.ask.why).isEqualTo("why Which time zone?");
        assertThat(ask.ask.recommended).isEqualTo("recommended Which time zone?");
        assertThat(ask.ask.blocking).isTrue();
        assertThat(ask.ask.stakes).isEqualTo("high");
        assertThat(ask.ask.record).isEqualTo("aisdlc questions answer GQ-001 --text-file docs/aisdlc/order-status/answer-GQ-001.txt");
        assertThat(env.state().grill.asked).containsExactly("GQ-001");
    }

    @Test
    void developerQuestionsAreAskedBlockingFirstThenStakesThenId() throws IOException {
        env.readyForGrill();
        Answer a = round(
                TestEnv.q("A non-blocking high", "developer", false, "high"),
                TestEnv.q("B blocking low", "developer", true, "low"),
                TestEnv.q("C blocking high", "developer", true, "high"),
                TestEnv.q("D non-blocking low", "developer", false, "low"),
                TestEnv.q("E blocking high later", "developer", true, "high"));
        Answer ask = after(a);
        List<String> order = new java.util.ArrayList<>();
        while (ask.kind.equals("ask")) {
            order.add(ask.ask.questionId);
            env.minutes(1);
            env.questions().answer(ask.ask.questionId, "answer", null);
            ask = after(ask);
        }
        assertThat(order).containsExactly("GQ-003", "GQ-005", "GQ-002", "GQ-001", "GQ-004");
        assertThat(ask.kind).isEqualTo("agent"); // answers were recorded since the round: round 2
    }

    @Test
    void anAskIsCompleteOnlyWhenTheAnswerIsRecorded() throws IOException {
        env.readyForGrill();
        Answer ask = after(round(TestEnv.q("Which time zone?", "developer", true, "high")));
        assertExit(3, () -> after(ask)).hasMessageContaining("no answer is recorded").hasMessageContaining("GQ-001");
        assertThat(env.state().openStep).isNotNull();
        env.minutes(1);
        env.questions().acceptRecommended("GQ-001");
        assertThat(after(ask).kind).isEqualTo("agent");
    }

    @Test
    void questionsForOthersAreExportedByAHumanStepWhichEndsTheRun() throws IOException {
        env.readyForGrill();
        Answer a = round(TestEnv.q("Is it UTC?", "ba", true, "medium"), TestEnv.q("Which field?", "api-designer", false, "low"));
        Answer h = after(a);
        assertThat(h.kind).isEqualTo("human");
        assertThat(h.human.action).isEqualTo("export-questions");
        assertThat(h.human.command).contains("questions export --format md");
        assertThat(h.message).contains("GQ-001").contains("GQ-002");
        assertThat(h.token).isNull();
        assertThat(env.state().run).as("a human answer ends the run").isNull();
        assertThat(env.state().openStep).isNull();
        assertThat(env.guardJson().path("run").isNull()).isTrue();
        // until it is exported the same answer comes back; afterwards the grill is done (nobody answered yet)
        assertThat(step().kind).isEqualTo("human");
        env.questions().export();
        Answer done = step();
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("2 question(s)");
    }

    @Test
    void anotherRoundRunsOnlyWhenAnswersCameInAndRoundsAreLeft() throws IOException {
        env.config("grill:\n  maxRounds: 2\n");
        env.readyForGrill();
        Answer a = round(TestEnv.q("Q one", "developer", false, "low"));
        Answer ask = after(a);
        env.minutes(1);
        env.questions().answer("GQ-001", "yes", null);
        Answer r2 = after(ask);
        assertThat(r2.kind).isEqualTo("agent");
        assertThat(env.state().grill.round).isEqualTo(2);
        assertThat(TextFiles.read(env.briefFile(r2))).contains("round 2").contains("GQ-001").contains("Answer (developer").contains("yes");
        env.questions().add(List.of(TestEnv.q("Follow-up", "developer", false, "low")));
        Answer ask2 = after(r2);
        assertThat(ask2.ask.questionId).isEqualTo("GQ-002");
        env.minutes(1);
        env.questions().answer("GQ-002", "ok", null);
        Answer last = after(ask2);
        assertThat(last.kind).as("maxRounds is 2").isEqualTo("done");
        assertThat(env.state().run).isNull();
    }

    @Test
    void defaultMaxRoundsIsThree() throws IOException {
        env.readyForGrill();
        Answer a = round(TestEnv.q("Q one", "developer", false, "low"));
        int rounds = 1;
        Answer next = after(a);
        for (int i = 0; i < 5 && !next.kind.equals("done"); i++) {
            if (next.kind.equals("ask")) {
                env.minutes(1);
                env.questions().answer(next.ask.questionId, "x", null);
            } else {
                assertThat(next.kind).isEqualTo("agent");
                rounds++;
                env.questions().add(List.of(TestEnv.q("More " + rounds, "developer", false, "low")));
            }
            next = after(next);
        }
        assertThat(rounds).isEqualTo(3);
        assertThat(next.kind).isEqualTo("done");
    }

    @Test
    void batchStopsAfterRoundOneAndAsksNothingAndIsInherited() throws IOException {
        env.readyForGrill();
        Answer a = env.steps.step(TestEnv.FEATURE, "cli", true);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(env.state().grill.batch).isTrue();
        env.questions().add(List.of(TestEnv.q("A dev question", "developer", true, "high")));
        Answer done = after(a);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("Batch").contains("1 question(s)");
        assertThat(step().kind).as("later calls inherit batch").isEqualTo("done");
        assertThat(env.questions().load().rounds).hasSize(1);
        assertThat(env.questions().load().rounds.get(0).batch).isTrue();
    }

    // ---- before an agent answer ----

    @Test
    void aDirtyTreeOutsideTheFeatureFolderGivesACommitOrStashAnswer() throws IOException {
        env.readyForGrill();
        TextFiles.write(env.root.resolve("src/App.java"), "class App {}\n");
        Answer a = step();
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo("commit-or-stash");
        assertThat(a.message).contains("src/App.java");
        assertThat(env.state().run).isNull();
        assertThat(env.state().openStep).isNull();
        // work inside the feature folder, the contract folder and the jar's local files does not count
        Files.delete(env.root.resolve("src/App.java"));
        TextFiles.write(env.featureDir().resolve("notes.md"), "notes\n");
        assertThat(step().kind).isEqualTo("agent");
    }

    @Test
    void theWrongBranchGivesASwitchBranchAnswer() throws IOException {
        env.readyForGrill();
        env.git.checkout("main");
        Answer a = step();
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo("switch-branch");
        assertThat(a.human.command).isEqualTo("git switch aisdlc/order-status/plan");
        env.git.checkout("aisdlc/order-status/plan");
        assertThat(step().kind).isEqualTo("agent");
    }

    @Test
    void anAskNeedsNeitherACleanTreeNorTheBranch() throws IOException {
        env.readyForGrill();
        Answer a = round(TestEnv.q("Q one", "developer", true, "high"));
        TextFiles.write(env.root.resolve("src/App.java"), "class App {}\n");
        env.git.checkout("main");
        assertThat(after(a).kind).isEqualTo("ask");
    }

    // ---- leases, runs, abandon ----

    @Test
    void anExpiredLeaseCountsAsAbandoned() throws IOException {
        env.readyForGrill();
        Answer a = step();
        env.minutes(241);
        Answer b = step();
        assertThat(b.kind).isEqualTo("agent");
        assertThat(b.id).isNotEqualTo(a.id);
        assertThat(env.state().history).anyMatch(h -> h.event.equals("step.expired"));
        assertThat(env.state().grill.round).as("the abandoned round did not count").isEqualTo(2);
        assertExit(3, () -> env.steps.after(TestEnv.FEATURE, a.id, a.token, null, false));
    }

    @Test
    void aStepAfterAnExpiredRunWithoutOpenStepStartsAFreshRun() throws IOException {
        env.readyForGrill();
        Answer ask = after(round(TestEnv.q("Q one", "developer", true, "high")));
        String run1 = env.state().run.id;
        env.minutes(241);
        Answer again = step();
        assertThat(again.kind).isEqualTo("ask");
        assertThat(again.open).isNull();
        assertThat(env.state().run.id).isNotEqualTo(run1);
        assertThat(again.id).isNotEqualTo(ask.id);
    }

    @Test
    void humanStopAndDoneEndTheRun() throws IOException {
        env.readyForGrill();
        Answer a = round(TestEnv.q("Q one", "developer", false, "low"));
        after(a);
        assertThat(env.state().run).isNotNull();
        env.minutes(1);
        env.questions().answer("GQ-001", "x", null);
        env.engine.store().update(TestEnv.FEATURE, s -> s.openStep = null); // front end lost its step; the run stays
        env.engine.config(); // no-op: config is read fresh
        env.config("grill:\n  maxRounds: 1\n");
        Answer done = step();
        assertThat(done.kind).isEqualTo("done");
        assertThat(env.state().run).isNull();
        assertThat(env.guardJson().path("run").isNull()).isTrue();
    }

    @Test
    void abandonEndsTheRunAtOnceAndTheNextRoundIsFresh() throws IOException {
        env.readyForGrill();
        step();
        String msg = env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(msg).contains("Ended the open run");
        FeatureState s = env.state();
        assertThat(s.run).isNull();
        assertThat(s.openStep).isNull();
        assertThat(s.history).anyMatch(h -> h.event.equals("step.abandoned"));
        assertThat(env.guardJson().path("run").isNull()).isTrue();
        Answer b = step();
        assertThat(b.kind).isEqualTo("agent");
        assertThat(env.state().grill.round).isEqualTo(2);
    }

    @Test
    void abandonWithAdoptKeepsTheRoundAndGoesOn() throws IOException {
        env.readyForGrill();
        step();
        env.questions().add(List.of(TestEnv.q("Q one", "developer", true, "high")));
        String msg = env.steps.abandon(TestEnv.FEATURE, true);
        assertThat(msg).contains("Kept the agent's work");
        assertThat(env.state().history).anyMatch(h -> h.event.equals("step.adopted"))
                .anyMatch(h -> h.event.equals("grill.round.completed"));
        assertThat(step().kind).as("the round counts: the question is asked, no new round").isEqualTo("ask");
    }

    @Test
    void abandoningAnAskLeavesTheQuestionOpenToBeAskedAgain() throws IOException {
        env.readyForGrill();
        Answer ask = after(round(TestEnv.q("Q one", "developer", true, "high")));
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(env.state().grill.asked).isEmpty();
        Answer again = step();
        assertThat(again.kind).isEqualTo("ask");
        assertThat(again.ask.questionId).isEqualTo(ask.ask.questionId);
        assertThat(again.id).isNotEqualTo(ask.id);
    }

    @Test
    void abandonWithNothingOpenSaysSo() {
        env.start();
        assertThat(env.steps.abandon(TestEnv.FEATURE, false)).contains("Nothing to abandon");
    }

    @Test
    void anInvalidQuestionsFileAfterTheRoundGivesAStopAnswer() throws IOException {
        env.readyForGrill();
        Answer a = step();
        TextFiles.write(env.featureDir().resolve("questions.json"),
                "{\"schema\":1,\"rounds\":[],\"questions\":[{\"id\":\"bad\"}]}\n");
        Answer stop = after(a);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.reason).contains("questions.json");
        assertThat(env.state().run).isNull();
        assertThat(env.state().openStep).isNull();
    }

    // ---- A2: guard.json holds one run; only the end of that run clears it ----

    @Test
    void aLifecycleCommandOnAnotherFeatureLeavesTheRunningAgentStepInTheGuards() throws IOException {
        env.readyForGrill();
        step();
        String alphaRun = env.state().run.id;
        new StartService(env.engine).start("beta", "full");
        env.git.checkout("aisdlc/order-status/plan");
        assertThat(env.lifecycle.advance("beta", "probe").ok()).isTrue();
        assertThat(env.guardJson().path("run").path("id").asText()).isEqualTo(alphaRun);
        assertThat(env.guardJson().path("run").path("agentStep").path("feature").asText()).isEqualTo(TestEnv.FEATURE);
        env.lifecycle.skip("beta", 1, "no design document");
        assertThat(env.guardJson().path("run").path("id").asText()).isEqualTo(alphaRun);
        env.lifecycle.close("beta");
        assertThat(env.guardJson().path("run").path("id").asText()).isEqualTo(alphaRun);
    }

    @Test
    void endingAnotherFeaturesExpiredRunOrAbandoningItLeavesTheRunningAgentStepInTheGuards() throws IOException {
        env.readyForGrill();
        step();
        String alphaRun = env.state().run.id;
        new StartService(env.engine).start("beta", "full");
        env.git.checkout("aisdlc/order-status/plan");
        env.engine.store().update("beta", s -> {
            s.run = new FeatureState.Run();
            s.run.id = "R-beta-old";
            s.run.startedAt = "2026-12-13T08:00:00Z";
            s.run.leaseUntil = "2026-12-13T09:00:00Z";
            s.run.frontEnd = "cli";
        });
        assertExit(3, () -> env.steps.step("beta", "cli", false)).hasMessageContaining("order-status");
        assertThat(env.engine.store().read("beta").run).as("beta's expired run was ended").isNull();
        assertThat(env.guardJson().path("run").path("id").asText()).isEqualTo(alphaRun);
        env.engine.store().update("beta", s -> {
            s.run = new FeatureState.Run();
            s.run.id = "R-beta-old2";
            s.run.leaseUntil = "2026-12-13T09:00:00Z";
        });
        env.steps.abandon("beta", false);
        assertThat(env.guardJson().path("run").path("id").asText()).isEqualTo(alphaRun);
    }

    @Test
    void endingTheRunThatTheGuardsHoldClearsIt() throws IOException {
        env.readyForGrill();
        step();
        new StartService(env.engine).start("beta", "full");
        env.git.checkout("aisdlc/order-status/plan");
        env.lifecycle.advance("beta", "probe");
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(env.guardJson().path("run").isNull()).isTrue();
        step();
        env.minutes(241);
        env.engine.store().update(TestEnv.FEATURE, s -> s.openStep = null);
        assertThat(env.guardJson().path("run").isNull()).isFalse();
        env.lifecycle.advance(TestEnv.FEATURE, "expired run, moving on");
        assertThat(env.guardJson().path("run").isNull()).as("the feature's own run ended with the move").isTrue();
    }

    @Test
    void onlyOneFeatureRunsAtATime() throws IOException {
        env.readyForGrill();
        step();
        new StartService(env.engine).start("other-feature", "full");
        env.git.checkout("aisdlc/order-status/plan");
        assertExit(3, () -> env.steps.step("other-feature", "cli", false)).hasMessageContaining("order-status");
    }

    @Test
    void aFrontEndOtherThanCliOrUiIsAUsageError() throws IOException {
        env.start();
        assertExit(2, () -> env.steps.step(TestEnv.FEATURE, "web", false));
    }

    // ---- stage 5 ----

    @Test
    void clarifyCopiesTheTemplateAndStartsTheAgentWithNoFailuresInTheBrief() throws IOException {
        env.readyForGrill();
        env.setStage(5);
        Answer a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:griller");
        String file = TextFiles.read(env.featureDir().resolve("clarifications.md"));
        assertThat(file).startsWith("# Clarifications: order-status");
        String brief = TextFiles.read(env.briefFile(a));
        assertThat(brief).contains("clarifications record for order-status").contains("(none)").doesNotContain("{{");
        assertThat(env.state().clarify.attempts).isEqualTo(1);
        assertThat(env.guardJson().path("run").path("agentStep").path("stage").asInt()).isEqualTo(5);
    }

    @Test
    void clarifyTriesTwiceThenStopsWithTheFailures() throws IOException {
        env.readyForGrill();
        env.setStage(5);
        Answer first = step();
        Answer second = after(first); // the fake agent changed nothing
        assertThat(second.kind).isEqualTo("agent");
        assertThat(env.state().clarify.attempts).isEqualTo(2);
        assertThat(TextFiles.read(env.briefFile(second))).contains("- C-001 is still the template's example");
        Answer stop = after(second);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.reason).contains("after 2 attempts").contains("clarifications.md");
        assertThat(env.state().run).isNull();
        assertThat(step().kind).as("it stays stopped").isEqualTo("stop");
    }

    @Test
    void clarifyIsDoneWhenTheCheckPassesAfterTheAgent() throws IOException {
        env.readyForGrill();
        env.setStage(5);
        Answer first = step();
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        Answer done = after(first);
        assertThat(done.kind).isEqualTo("done");
        assertThat(env.state().run).isNull();
    }

    @Test
    void anAnswerRecordedAfterTheLastClarifyRunWasIssuedButBeforeStage5WasLeftIsALateAnswer() throws IOException {
        env.readyForGrill();
        env.questions().add(List.of(TestEnv.q("Which carrier?", "developer", false, "medium")));
        env.setStage(5);
        Answer clarify = step();
        assertThat(clarify.kind).isEqualTo("agent");
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        env.minutes(1);
        env.questions().answer("GQ-001", "DHL, from next month", null);
        assertThat(after(clarify).kind).isEqualTo("done");
        env.minutes(1);
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).ok()).isTrue();
        env.minutes(1);
        Answer next = step();
        assertThat(next.kind).isEqualTo("agent");
        assertThat(next.agent.name).as("the clarify run never saw the answer (A20)").isEqualTo("aisdlc:griller");
        assertThat(next.agent.reason).contains("Late answer to GQ-001");
    }

    @Test
    void anAnswerRecordedBeforeTheLastClarifyRunWasIssuedIsNotLate() throws IOException {
        env.readyForGrill();
        env.questions().add(List.of(TestEnv.q("Which carrier?", "developer", false, "medium")));
        env.questions().answer("GQ-001", "DHL, from next month", null);
        env.minutes(1);
        env.setStage(5);
        Answer clarify = step();
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        assertThat(after(clarify).kind).isEqualTo("done");
        env.minutes(1);
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).ok()).isTrue();
        env.minutes(1);
        assertThat(step().agent.name).as("the clarify run had the answer").isEqualTo("aisdlc:planner");
    }

    @Test
    void clarifyIsDoneAtOnceWhenTheRecordAlreadyPasses() throws IOException {
        env.readyForGrill();
        env.setStage(5);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        assertThat(step().kind).isEqualTo("done");
    }

    @Test
    void aHumanFixAfterTheStopMakesTheNextStepDone() throws IOException {
        env.readyForGrill();
        env.setStage(5);
        after(after(step()));
        assertThat(step().kind).isEqualTo("stop");
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        assertThat(step().kind).isEqualTo("done");
    }

    // ---- stage 6 and later ----

    @Test
    void stage7PreparesThePlanPrAndStopsOnAFailedPushWhenTheRepoHasNoRemote() throws IOException {
        // stage 7 is built since WP21 (PlanPrStage); PrStagesTest covers it against a bare remote
        env.start();
        env.setStage(7);
        Answer a = step();
        assertThat(a.kind).isEqualTo("stop");
        assertThat(a.stop.kind).isEqualTo("infrastructure");
        assertThat(a.reason).contains("git push").contains("aisdlc step");
    }

    @Test
    void aCompleteUnderstandFeatureIsDone() throws IOException {
        env.start("understand");
        env.setStage(6);
        Answer a = step();
        assertThat(a.kind).isEqualTo("done");
        assertThat(a.message).contains("complete");
    }

    // ---- answers as files ----

    @Test
    void answersLeaveOutEmptyFieldsAndKeepTheOrderOfTheSpec() throws IOException {
        env.readyForGrill();
        Answer a = step();
        JsonNode j = Json.parse(Json.pretty(a));
        assertThat(j.fieldNames()).toIterable().containsExactly("kind", "id", "token", "feature", "stage", "message", "agent");
        assertThat(j.path("agent").fieldNames()).toIterable().containsExactly("name", "model", "brief");
    }
}
