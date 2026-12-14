package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Section 8.11 and 8.10: phases, per-phase skips, completion, the quick start, and status. */
class PhaseLifecycleTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
    }

    /** A registry whose stages 6 to 11 are fakes with passing exit checks. */
    StepRegistry built() {
        StepRegistry r = StepRegistry.standard(env.engine);
        for (int stage = 6; stage <= 11; stage++) {
            r = r.with(new Fakes.Handler(stage));
        }
        return r;
    }

    void phases(String... ids) {
        env.engine.store().update(TestEnv.FEATURE, s -> {
            for (String id : ids) {
                FeatureState.Phase p = new FeatureState.Phase();
                p.id = id;
                p.title = "phase " + id;
                p.branch = "aisdlc/order-status/" + id.toLowerCase(java.util.Locale.ROOT);
                s.phases.add(p);
            }
        });
    }

    // ---- phases ----

    @Test
    void advancingThroughTwoPhasesCompletesTheFeature() {
        env.start();
        phases("P1", "P2");
        env.setStage(6);
        Lifecycle life = new Lifecycle(env.engine, built());
        List<String> path = new ArrayList<>();
        Lifecycle.Moved m;
        do {
            m = life.advance(TestEnv.FEATURE, null);
            assertThat(m.ok()).isTrue();
            FeatureState s = env.state();
            path.add(s.stage + (Stages.isPhaseStage(s.stage) ? "/P" + s.phase : ""));
        } while (!m.complete());
        assertThat(path).containsExactly("7", "8/P1", "9/P1", "10/P1", "8/P2", "9/P2", "10/P2", "11", "12", "13");
        FeatureState s = env.state();
        assertThat(s.completedAt).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(Engine.isComplete(s)).isTrue();
        assertThat(s.history).anyMatch(h -> h.event.equals("feature.complete"));
        assertThat(m.handStep()).contains("complete").contains("report --measures");
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).as("no open feature is left").doesNotExist();
        assertExit(3, () -> life.advance(TestEnv.FEATURE, null)).hasMessageContaining("complete");
        assertThat(new StepEngine(env.engine, built()).step(TestEnv.FEATURE, "cli", false).kind).isEqualTo("done");
        assertThat(env.engine.openFeatures()).isEmpty();
    }

    @Test
    void withNoPhasesRecordedThereIsOnePhase() {
        env.start();
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 10;
            s.phase = 1;
        });
        Lifecycle life = new Lifecycle(env.engine, built());
        life.advance(TestEnv.FEATURE, null);
        assertThat(env.state().stage).isEqualTo(11);
        env.setStage(7);
        life.advance(TestEnv.FEATURE, null);
        assertThat(env.state().stage).isEqualTo(8);
        assertThat(env.state().phase).as("the first phase starts at stage 8").isEqualTo(1);
    }

    @Test
    void aSkipOfAPhaseStageAppliesToTheCurrentPhaseOnly() {
        env.start();
        phases("P1", "P2");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
        });
        Lifecycle life = new Lifecycle(env.engine, built());
        Lifecycle.Moved m = life.skip(TestEnv.FEATURE, 9, "reviewed by hand");
        assertThat(m.to()).as("a stage ahead: the current stage stays").isEqualTo(8);
        FeatureState s = env.state();
        assertThat(s.skipped).singleElement().satisfies(k -> {
            assertThat(k.stage).isEqualTo(9);
            assertThat(k.phase).isEqualTo("P1");
            assertThat(k.reason).isEqualTo("reviewed by hand");
        });
        assertThat(s.history).anyMatch(h -> h.event.equals("state.skip") && "P1".equals(h.detail.get("phase")));

        life.advance(TestEnv.FEATURE, null);
        assertThat(env.state().stage).as("9 is skipped in P1").isEqualTo(10);
        life.advance(TestEnv.FEATURE, null);
        assertThat(env.state().stage).isEqualTo(8);
        assertThat(env.state().phase).isEqualTo(2);
        life.advance(TestEnv.FEATURE, null);
        assertThat(env.state().stage).as("but not in P2").isEqualTo(9);

        // skipping the current phase stage moves on at once
        life.skip(TestEnv.FEATURE, 9, "no review needed");
        assertThat(env.state().stage).isEqualTo(10);
        assertThat(env.state().skipped).extracting(k -> k.phase + ": " + k.reason).contains("P2: no review needed");
        assertExit(2, () -> life.skip(TestEnv.FEATURE, 8, "behind")).hasMessageContaining("behind");
        assertExit(2, () -> life.skip(TestEnv.FEATURE, 13, "no such stage"));
    }

    @Test
    void aSkipWrittenWithThePhaseAsAPrefixOfItsReasonStillAppliesToThatPhaseOnly() {
        env.start();
        phases("P1", "P2");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 2;
            s.skipped.add(new FeatureState.Skip(9, "P1: reviewed by hand", "2026-12-13T10:00:00Z"));
        });
        assertThat(Lifecycle.isSkipped(env.state(), 9)).as("an older state's skip of P1").isFalse();
        env.engine.store().update(TestEnv.FEATURE, s -> s.phase = 1);
        assertThat(Lifecycle.isSkipped(env.state(), 9)).isTrue();
        String json = aisdlc.core.Json.pretty(env.state().skipped.get(0));
        assertThat(json).as("no phase key when there is none").doesNotContain("phase");
    }

    @Test
    void skippingTheLastPhasesPrStageGoesToFinish() {
        env.start();
        phases("P1");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 9;
            s.phase = 1;
        });
        Lifecycle life = new Lifecycle(env.engine, built());
        life.skip(TestEnv.FEATURE, 10, "the PR is opened with the next feature");
        life.advance(TestEnv.FEATURE, null);
        assertThat(env.state().stage).isEqualTo(11);
    }

    @Test
    void aFailingPhaseCheckNeedsAnOverrideAndKeepsItsKey() {
        env.start();
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
        });
        Fakes.Handler buildStage = new Fakes.Handler(8);
        buildStage.exitFailures = List.of("P1-T2 is not ticked");
        Lifecycle life = new Lifecycle(env.engine, built().with(buildStage));
        assertThat(life.advance(TestEnv.FEATURE, null).status()).isEqualTo("failed");
        env.config("checks:\n  build:\n    blocking: true\n");
        assertThat(life.advance(TestEnv.FEATURE, "go").status()).isEqualTo("blocked");
        assertThat(Stages.checkKey(8)).isEqualTo("build");
        assertThat(Stages.checkKey(10)).isEqualTo("phase-pr");
        assertThat(Stages.name(12)).isEqualTo("retro");
        assertThat(Stages.checkKey(12)).isEqualTo("retro");
        assertThat(Stages.name(13)).isEqualTo("complete");
        assertThat(Stages.checkKey(13)).isNull();
    }

    // ---- quick start ----

    Path description(String feature, String text) throws IOException {
        Path f = env.root.resolve("docs/aisdlc/" + feature + "/quick-description.txt");
        Files.createDirectories(f.getParent());
        Files.write(f, text.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    @Test
    void aQuickStartWithAnApiChangeRecordsItsSkipsAndKeepsTheDescription() throws IOException {
        description(TestEnv.FEATURE, "﻿Add the carrier code to the status response.\r\n");
        StartService.Result r = new StartService(env.engine).start(TestEnv.FEATURE, "quick",
                Path.of("docs/aisdlc/order-status/quick-description.txt"), "yes");
        assertThat(r.mode()).isEqualTo("quick");
        assertThat(r.skipped()).containsExactly(1, 3, 4, 7);
        assertThat(r.descriptionFile()).isEqualTo("docs/aisdlc/order-status/quick-description.txt");
        assertThat(r.branch()).isEqualTo("aisdlc/order-status/plan");
        FeatureState s = env.state();
        assertThat(s.mode).isEqualTo("quick");
        assertThat(s.stage).isZero();
        assertThat(s.quick.description).isEqualTo("Add the carrier code to the status response.");
        assertThat(s.quick.apiChange).isTrue();
        assertThat(s.skipped).extracting(k -> k.stage).containsExactly(1, 3, 4, 7);
        assertThat(s.skipped).extracting(k -> k.reason).containsOnly("quick mode");
        assertThat(env.featureDir().resolve("quick-description.txt")).as("the jar keeps the file").exists();
        assertThat(TextFiles.read(env.featureDir().resolve("description.md"))).contains("# Description: order-status")
                .contains("Add the carrier code to the status response.").contains("API change: yes");
        assertThat(Json.pretty(r.toMap())).contains("\"skipped\": [").contains("quick-description.txt");

        env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(env.state().stage).as("stage 1 is skipped: the contract is pinned next").isEqualTo(2);
        assertThat(env.steps.expectedBranch(TestEnv.FEATURE)).isEqualTo("aisdlc/order-status/plan");
    }

    @Test
    void aQuickStartWithoutAnApiChangeAlsoSkipsThePinAndClarifyAndGoesToThePlan() throws IOException {
        description(TestEnv.FEATURE, "Fix the mapping of NEW.");
        new StartService(env.engine).start(TestEnv.FEATURE, "quick", env.featureDir().resolve("quick-description.txt"), "no");
        FeatureState s = env.state();
        assertThat(s.skipped).extracting(k -> k.stage).containsExactly(1, 2, 3, 4, 5, 7);
        assertThat(s.skipped.get(1).reason).isEqualTo("quick mode, no API change");
        assertThat(s.quick.apiChange).isFalse();
        env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(env.state().stage).isEqualTo(6);
        assertThat(env.state().history).filteredOn(h -> h.event.equals("stage.skipped")).hasSize(5);
    }

    @Test
    void aQuickStartRefusesOtherContentAndBadArguments() throws IOException {
        StartService start = new StartService(env.engine);
        Path desc = description(TestEnv.FEATURE, "A change.\n");
        assertExit(2, () -> start.start(TestEnv.FEATURE, "quick", desc, null)).hasMessageContaining("--api-change");
        assertExit(2, () -> start.start(TestEnv.FEATURE, "quick", null, "yes")).hasMessageContaining("--description-file");
        assertExit(2, () -> start.start(TestEnv.FEATURE, "quick", desc, "maybe")).hasMessageContaining("yes or no");
        assertExit(2, () -> start.start(TestEnv.FEATURE, "full", desc, "yes")).hasMessageContaining("--mode quick");
        Path outside = env.root.resolve("desc.txt");
        TextFiles.write(outside, "A change.\n");
        assertExit(2, () -> start.start(TestEnv.FEATURE, "quick", outside, "yes")).hasMessageContaining("inside the feature folder");
        TextFiles.write(env.featureDir().resolve("other.md"), "left over\n");
        assertExit(3, () -> start.start(TestEnv.FEATURE, "quick", desc, "yes")).hasMessageContaining("other.md");
        assertExit(3, () -> start.start(TestEnv.FEATURE, "full")).hasMessageContaining("exists already");
        Files.delete(env.featureDir().resolve("other.md"));
        TextFiles.write(desc, "\n");
        assertExit(2, () -> start.start(TestEnv.FEATURE, "quick", desc, "yes")).hasMessageContaining("empty");
        assertThat(env.engine.store().list()).isEmpty();
        assertThat(env.git.branchExists("aisdlc/order-status/plan")).isFalse();
        assertExit(3, () -> start.start(TestEnv.FEATURE, "full")).as("full mode does not take the quick file");
        Files.delete(desc);
        assertThat(start.start(TestEnv.FEATURE, "full").mode()).as("an empty folder is fine").isEqualTo("full");
    }

    @Test
    void theJarMakesTheQuickFeatureFolderFirstSoTheSkillCanWriteTheDescriptionIntoIt() throws IOException {
        StartService start = new StartService(env.engine);
        assertThat(env.featureDir()).doesNotExist();
        String rel = start.prepareQuick(TestEnv.FEATURE);
        assertThat(rel).isEqualTo("docs/aisdlc/order-status/quick-description.txt");
        assertThat(env.featureDir()).isDirectory();
        assertThat(env.engine.store().list()).as("nothing is started yet").isEmpty();
        assertThat(start.prepareQuick(TestEnv.FEATURE)).as("again: the same").isEqualTo(rel);
        TextFiles.write(env.root.resolve(rel), "Fix the mapping of NEW.\n");
        start.start(TestEnv.FEATURE, "quick", env.root.resolve(rel), "no");
        assertThat(env.state().mode).isEqualTo("quick");
        assertExit(3, () -> start.prepareQuick(TestEnv.FEATURE)).hasMessageContaining("already started");
        assertExit(2, () -> start.prepareQuick("Bad_Name"));
    }

    @Test
    void startListsTheRepoInReposJsonOnce() throws IOException {
        Path home = tmp.resolve("user-home");
        Engine e = new Engine(env.root, env.engine.locations(), env.clock, env.jar, UserHome.of(home));
        new StartService(e).start(TestEnv.FEATURE, "full");
        env.git.checkout("main");
        new StartService(e).start("other-feature", "understand");
        JsonNode repos = Json.readTree(home.resolve("repos.json")).path("repos");
        assertThat(repos.size()).isEqualTo(1);
        assertThat(repos.get(0).path("path").asText()).isEqualTo(env.root.toString());
        assertThat(repos.get(0).path("addedAt").asText()).isEqualTo("2026-12-13T10:00:00Z");
    }

    // ---- status ----

    @Test
    void statusShowsPhasesWorkPrsTheFixAndRedUntil() {
        env.start();
        phases("P1");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
            FeatureState.Work w = new FeatureState.Work();
            w.kind = "task";
            w.phase = "P1";
            w.failed = 1;
            w.attempts.add(new FeatureState.Attempt());
            s.work.put("P1-T2", w);
            FeatureState.Pr pr = new FeatureState.Pr();
            pr.kind = "plan";
            pr.branch = "aisdlc/order-status/plan";
            pr.target = "main";
            pr.number = 101;
            s.prs.add(pr);
            s.fix = new FeatureState.Fix();
            s.fix.phase = "P1";
            s.fix.n = 1;
            s.fix.startedAt = "2026-12-13T09:00:00Z";
            s.contract = new FeatureState.ContractRef();
            s.contract.redUntil = new FeatureState.RedUntil();
            s.contract.redUntil.task = "P1-T4";
            s.contract.redUntil.since = "2026-12-13T09:30:00Z";
            s.contract.redUntil.reason = "late answer GQ-009";
        });
        StatusService.Report r = new StatusService(env.engine).report(TestEnv.FEATURE);
        Map<String, Object> d = r.data();
        assertThat(d).containsKeys("phases", "work", "prs", "fix", "redUntil", "phase", "completedAt");
        assertThat(d.get("phase")).isEqualTo("P1");
        String json = Json.pretty(d);
        assertThat(json).contains("\"P1-T2\"").contains("\"number\": 101").contains("\"task\": \"P1-T4\"");
        String text = String.join("\n", r.lines());
        assertThat(text).contains("stage 8 (build), phase P1").contains("Phase P1: phase P1 on aisdlc/order-status/p1")
                .contains("Work P1-T2: open, 1 attempt(s), 1 failed").contains("PR #101 aisdlc/order-status/plan -> main")
                .contains("Fix pending on P1").contains("Red until P1-T4");
    }
}
