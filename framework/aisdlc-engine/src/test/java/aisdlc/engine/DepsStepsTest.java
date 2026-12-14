package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.deps.DepsMap;
import aisdlc.questions.Notes;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The dependency map in the workflow (slice 2, step 4, DD-29; spec 9.3 to 9.5; WP62), with {@link FakeDeps}: no test
 * starts Maven. When the map is due; stage 1 builds it after {@code input done} as a mechanical step; a failed map is
 * not built again until the POM changes; quick mode builds it before the short plan; a stored map is built again before
 * a feature match when the POM changed; matching reads the map's own artifacts; the technical briefs name the map;
 * {@code status} says when it was not built; and without {@code deps.internalGroups} nothing changes.
 */
class DepsStepsTest {

    @TempDir
    Path tmp;

    static final String F = TestEnv.FEATURE;
    static final String STAGE_1_DONE = "Stage 1 (gather inputs) is done: 1 source(s). Run /aisdlc:next (aisdlc state "
            + "advance) to move on to stage 2.";

    /** A full-mode feature at stage 1 with its design ingested, the inputs not said complete yet. */
    TestEnv atStageOne(boolean groups) throws IOException {
        TestEnv env = new TestEnv(tmp);
        if (groups) {
            env.internalGroups();
        } else {
            FakeDeps.writePom(env.root);
            env.git.add("pom.xml");
            env.git.commit("pom");
        }
        env.start();
        env.setStage(1);
        env.ingest();
        return env;
    }

    Answer step(TestEnv env) {
        return env.steps.step(F, "cli", false);
    }

    static List<FeatureState.HistoryEntry> events(TestEnv env, String event) {
        return env.state().history.stream().filter(h -> event.equals(h.event)).toList();
    }

    // ---- without deps.internalGroups ----

    @Test
    void withoutInternalGroupsNothingChanges() throws IOException {
        TestEnv env = atStageOne(false);
        env.inputDone();
        Answer a = step(env);
        assertThat(a.kind).isEqualTo(Answer.DONE);
        assertThat(a.message).isEqualTo(STAGE_1_DONE);
        assertThat(env.deps.builds()).isZero();
        assertThat(env.root.resolve(".aisdlc/local/deps.json")).doesNotExist();
        assertThat(env.state().history).noneMatch(h -> h.event.startsWith("deps."));
        DepsSteps deps = new DepsSteps(env.engine);
        assertThat(deps.dueReason()).isNull();
        assertThat(deps.briefLine()).isEqualTo("(none)");
        assertThat(deps.artifactCoordinates()).isEmpty();
        assertThat(deps.notBuilt(env.state())).isFalse();
        StatusService.Report r = new StatusService(env.engine).report(F);
        assertThat(r.data()).doesNotContainKey("depsMap");
        assertThat(r.lines()).noneMatch(l -> l.toLowerCase().contains("dependency map"));
    }

    @Test
    void aMapLeftFromAnEarlierSettingIsNotUsedWithoutInternalGroups() throws IOException {
        TestEnv env = atStageOne(true);
        new DepsSteps(env.engine).buildIfDue(F, DepsSteps.MOMENT_GATHER_INPUTS);
        assertThat(new DepsSteps(env.engine).artifactCoordinates()).containsExactly("com.acme:order-store-client:2.4.0");
        env.config("deps:\n  internalGroups: []\n");
        DepsSteps deps = new DepsSteps(env.engine);
        assertThat(deps.usable()).isNull();
        assertThat(deps.artifactCoordinates()).isEmpty();
        assertThat(deps.briefLine()).isEqualTo("(none)");
        assertThat(deps.dueReason()).isNull();
    }

    // ---- when it is due ----

    @Test
    void theMapIsDueWithGroupsAndAPomWhenThereIsNoneOrThePomOrTheGroupsChanged() throws IOException {
        TestEnv env = new TestEnv(tmp);
        env.config("deps:\n  internalGroups: [\"com.acme.\"]\n");
        DepsSteps deps = new DepsSteps(env.engine);
        assertThat(deps.dueReason()).as("no pom.xml: a repo that is not a Maven service").isNull();
        FakeDeps.writePom(env.root);
        assertThat(deps.dueReason()).isEqualTo("no map yet");
        env.git.add("pom.xml");
        env.git.commit("pom");
        env.start();
        deps.buildIfDue(F, DepsSteps.MOMENT_GATHER_INPUTS);
        assertThat(deps.dueReason()).isNull();
        TextFiles.write(env.root.resolve("pom.xml"), FakeDeps.SERVICE_POM.replace("1.2.0", "1.3.0"));
        assertThat(deps.dueReason()).isEqualTo("the POM changed");
        deps.buildIfDue(F, DepsSteps.MOMENT_GATHER_INPUTS);
        assertThat(deps.dueReason()).isNull();
        env.config("deps:\n  internalGroups: [\"com.acme.\", \"org.acme.\"]\n");
        assertThat(deps.dueReason()).isEqualTo("deps.internalGroups changed");
        assertThat(env.deps.builds()).isEqualTo(2);
    }

    // ---- stage 1 ----

    @Test
    void stageOneBuildsTheMapAfterInputDoneAsAMechanicalStepAndOnlyOnce() throws IOException {
        TestEnv env = atStageOne(true);
        Answer waiting = step(env);
        assertThat(waiting.kind).isEqualTo(Answer.HUMAN);
        assertThat(env.deps.builds()).as("nobody waits for Maven before adding inputs").isZero();

        env.inputDone();
        FeatureState.Mechanical[] seen = new FeatureState.Mechanical[1];
        env.engine.useDepsBuilder((root, config) -> {
            seen[0] = env.state().mechanical;
            return env.deps.build(root, config);
        });
        Answer a = step(env);
        assertThat(a.kind).isEqualTo(Answer.DONE);
        assertThat(a.message).isEqualTo(STAGE_1_DONE + "\nThe dependency map is built: 1 artifact (0 parents, 0 BOMs, "
                + "1 dependency). `aisdlc deps show` prints it.");
        assertThat(seen[0]).as("the marker while Maven runs").isNotNull();
        assertThat(seen[0].kind).isEqualTo(DepsSteps.KIND);
        assertThat(seen[0].pid).isEqualTo(ProcessHandle.current().pid());
        assertThat(env.state().mechanical).as("cleared after").isNull();
        assertThat(env.root.resolve(".aisdlc/local/deps.md")).isRegularFile();
        FeatureState.HistoryEntry built = events(env, DepsSteps.EVENT_BUILT).get(0);
        assertThat(built.detail).containsEntry("outcome", "built").containsEntry("artifacts", 1).containsEntry("missing", 0)
                .containsEntry("pomSha256", DepsMap.pomSha256(env.root)).containsEntry("moment", "gather-inputs");
        assertThat(events(env, DepsSteps.EVENT_FAILED)).isEmpty();

        Answer again = step(env);
        assertThat(again.message).as("not due again").isEqualTo(STAGE_1_DONE);
        assertThat(env.deps.builds()).isEqualTo(1);
        assertThat(new StatusService(env.engine).report(F).lines()).noneMatch(l -> l.contains("Dependency map"));
    }

    @Test
    void aSecondStepIsRefusedWhileTheMapIsBuiltInAnotherProcess() throws IOException {
        TestEnv env = atStageOne(true);
        env.inputDone();
        long other = ProcessHandle.current().parent().map(ProcessHandle::pid).orElse(-1L);
        assumeTrue(other > 0 && MechanicalStep.alive(other), "a live process other than this one");
        env.engine.store().update(F, st -> {
            st.mechanical = new FeatureState.Mechanical();
            st.mechanical.kind = DepsSteps.KIND;
            st.mechanical.startedAt = "2026-12-13T10:00:00Z";
            st.mechanical.pid = other;
        });
        assertExit(3, () -> step(env)).hasMessageContaining("a dependency map has been running since");
        assertThat(env.deps.builds()).isZero();
    }

    @Test
    void aFailedMapWarnsNeverStopsAndIsNotBuiltAgainUntilThePomChanges() throws IOException {
        TestEnv env = atStageOne(true);
        env.inputDone();
        env.deps.mode = FakeDeps.Mode.FAILED;
        Answer a = step(env);
        assertThat(a.kind).as("the stage is done either way").isEqualTo(Answer.DONE);
        assertThat(a.message).startsWith(STAGE_1_DONE + "\nThe dependency map was not built: Maven could not be started")
                .endsWith(". The workflow goes on; run `aisdlc deps map` to try again.");
        FeatureState.HistoryEntry failed = events(env, DepsSteps.EVENT_FAILED).get(0);
        assertThat(failed.detail).containsEntry("cause", "infrastructure").containsEntry("outcome", "failed")
                .containsEntry("pomSha256", DepsMap.pomSha256(env.root));
        assertThat(events(env, DepsSteps.EVENT_BUILT)).isEmpty();
        assertThat(DepsMap.read(env.engine.paths()).outcome()).as("a failed map is still written").isEqualTo(DepsMap.Outcome.FAILED);
        assertThat(env.state().mechanical).isNull();

        // status and the badge say so
        StatusService.Report r = new StatusService(env.engine).report(F);
        assertThat(r.lines()).anyMatch(l -> l.startsWith("Dependency map not built: Maven could not be started"));
        assertThat(r.data().get("depsMap")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("outcome", "failed").containsEntry("notBuilt", true);
        assertThat(new DepsSteps(env.engine).notBuilt(env.state())).isTrue();
        assertThat(new DepsSteps(env.engine).briefLine()).as("a failed map is not usable").isEqualTo("(none)");

        // no retry loop: the same POM is not built again
        assertThat(step(env).message).isEqualTo(STAGE_1_DONE);
        assertThat(env.deps.builds()).isEqualTo(1);

        // the POM changes: due again, and it builds now
        env.deps.mode = FakeDeps.Mode.BUILT;
        TextFiles.write(env.root.resolve("pom.xml"), FakeDeps.SERVICE_POM.replace("1.2.0", "1.3.0"));
        assertThat(step(env).message).contains("The dependency map is built");
        assertThat(env.deps.builds()).isEqualTo(2);
        assertThat(new DepsSteps(env.engine).notBuilt(env.state())).isFalse();
        assertThat(new StatusService(env.engine).report(F).lines()).noneMatch(l -> l.contains("Dependency map"));
    }

    @Test
    void aPartialMapIsBuiltAndFailedAndStatusCountsWhatIsMissing() throws IOException {
        TestEnv env = atStageOne(true);
        env.inputDone();
        env.deps.mode = FakeDeps.Mode.PARTIAL;
        Answer a = step(env);
        assertThat(a.kind).isEqualTo(Answer.DONE);
        assertThat(a.message).contains("\nThe dependency map is partial: 1 missing (" + FakeDeps.GONE + ": did not resolve "
                + "through Maven").contains("`aisdlc deps map` tries again.");
        assertThat(events(env, DepsSteps.EVENT_BUILT)).singleElement().satisfies(h -> assertThat(h.detail)
                .containsEntry("outcome", "partial").containsEntry("missing", 1));
        assertThat(events(env, DepsSteps.EVENT_FAILED)).singleElement().satisfies(h -> assertThat(h.detail)
                .containsEntry("cause", "infrastructure").containsEntry("outcome", "partial"));
        assertThat(new StatusService(env.engine).report(F).lines())
                .contains("Dependency map partial: 1 missing (`aisdlc deps show` lists them).");
        assertThat(new DepsSteps(env.engine).notBuilt(env.state())).as("the badge is for a map not built").isFalse();
        assertThat(new DepsSteps(env.engine).artifactCoordinates()).containsExactly("com.acme:order-store-client:2.4.0");
    }

    @Test
    void aBuilderThatThrowsIsAFailedMapAndTheStageGoesOn() throws IOException {
        TestEnv env = atStageOne(true);
        env.inputDone();
        env.deps.mode = FakeDeps.Mode.THROW;
        Answer a = step(env);
        assertThat(a.kind).isEqualTo(Answer.DONE);
        assertThat(a.message).endsWith("\nThe dependency map was not built: IllegalStateException: the fake map broke. The "
                + "workflow goes on; run `aisdlc deps map` to try again.");
        assertThat(events(env, DepsSteps.EVENT_FAILED)).singleElement().satisfies(h -> assertThat(h.detail)
                .containsEntry("cause", "infrastructure").containsEntry("failure", "IllegalStateException: the fake map broke"));
        assertThat(env.state().mechanical).isNull();
        assertThat(new StatusService(env.engine).report(F).lines()).contains("Dependency map not built. The workflow goes on "
                + "without it; `aisdlc deps map` builds it.");
    }

    @Test
    void statusSaysNothingBeforeTheMapsMoment() throws IOException {
        TestEnv env = atStageOne(true);
        StatusService.Report r = new StatusService(env.engine).report(F);
        assertThat(r.lines()).noneMatch(l -> l.contains("Dependency map"));
        assertThat(r.data().get("depsMap")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("outcome", null).containsEntry("notBuilt", false);
        env.inputDone();
        assertThat(new StatusService(env.engine).report(F).lines()).as("input done, no map yet")
                .anyMatch(l -> l.startsWith("Dependency map not built"));
    }

    // ---- quick mode ----

    void startQuick(TestEnv env) {
        Path file = env.featureDir().resolve("quick-description.txt");
        TextFiles.write(file, "Show the carrier's name in the order status.\n");
        new StartService(env.engine).start(F, "quick", file, "no");
        env.setStage(6);
    }

    @Test
    void quickModeBuildsTheMapJustBeforeTheShortPlan() throws IOException {
        TestEnv env = new TestEnv(tmp);
        env.internalGroups();
        startQuick(env);
        Answer a = step(env);
        assertThat(a.kind).isEqualTo(Answer.AGENT);
        assertThat(a.agent.name).isEqualTo("aisdlc:planner");
        assertThat(a.message).doesNotContain("dependency map");
        assertThat(env.deps.builds()).isEqualTo(1);
        assertThat(events(env, DepsSteps.EVENT_BUILT)).singleElement().satisfies(h -> assertThat(h.detail)
                .containsEntry("moment", "quick-plan"));
        assertThat(env.state().mechanical).isNull();
        assertThat(new DepsSteps(env.engine).dueReason()).isNull();
    }

    @Test
    void quickModesTechnicalRunNamesTheMapAndAFailedMapWarnsOnTheRunsAnswer() throws IOException {
        TestEnv env = new TestEnv(tmp);
        env.internalGroups();
        startQuick(env);
        new GatherInputs(env.engine).noteAdd(F, "Read the carrier through the order store client.", Notes.UI);
        Answer a = step(env);
        assertThat(a.kind).isEqualTo(Answer.AGENT);
        assertThat(a.message).contains("technical requirements of the quick change");
        assertThat(TextFiles.read(env.briefFile(a))).contains("`.aisdlc/local/deps.md`: dependency map built: 1 artifact "
                + "(0 parents, 0 BOMs, 1 dependency), 0 missing, 0 cut. Print it with `aisdlc deps show`. Search the sources "
                + "and signatures of its libraries with `aisdlc deps find <text|class>`.");

        TestEnv failed = new TestEnv(tmp.resolve("second"));
        failed.internalGroups();
        startQuick(failed);
        new GatherInputs(failed.engine).noteAdd(F, "Read the carrier through the order store client.", Notes.UI);
        failed.deps.mode = FakeDeps.Mode.FAILED;
        Answer b = step(failed);
        assertThat(b.kind).as("never blocks").isEqualTo(Answer.AGENT);
        assertThat(b.message).contains("\nThe dependency map was not built: Maven could not be started");
        assertThat(TextFiles.read(failed.briefFile(b))).contains("when it is not `(none)`):\n\n(none)\n");
        assertThat(events(failed, DepsSteps.EVENT_FAILED)).singleElement().satisfies(h -> assertThat(h.detail)
                .containsEntry("cause", "infrastructure").containsEntry("moment", "quick-plan"));
    }

    // ---- before a feature match ----

    TestEnv withKnowledge() throws IOException {
        Path team = TestEnv.teamKitWithSamples(tmp);
        TextFiles.write(team.resolve("knowledge/integration-order-store/SKILL.md"), KnowledgeLayersTest.ORDER_STORE);
        TestEnv env = new TestEnv(tmp, false, team);
        env.internalGroups();
        env.start();
        return env;
    }

    @Test
    void aFeatureMatchBuildsAStoredMapAgainWhenThePomChanged() throws IOException {
        TestEnv env = withKnowledge();
        KnowledgeLayers k = new KnowledgeLayers(env.engine);
        k.refresh(F, true, false);
        assertThat(env.deps.builds()).as("no map stored: a feature match does not build the first one").isZero();

        new DepsSteps(env.engine).buildIfDue(F, DepsSteps.MOMENT_GATHER_INPUTS);
        k.refresh(F, true, false);
        assertThat(env.deps.builds()).as("current: not built again").isEqualTo(1);

        env.deps.dependencies = List.of("com.acme:order-store-client:2.5.0");
        TextFiles.write(env.root.resolve("pom.xml"), FakeDeps.SERVICE_POM.replace("1.2.0", "1.3.0"));
        List<FeatureState.Applied> applied = new KnowledgeLayers(env.engine).refresh(F, true, false);
        assertThat(env.deps.builds()).isEqualTo(2);
        assertThat(events(env, DepsSteps.EVENT_BUILT)).last().satisfies(h -> assertThat(h.detail)
                .containsEntry("moment", "feature-match").containsEntry("why", "the POM changed"));
        assertThat(applied).filteredOn(x -> x.id.equals("integration.order-store")).singleElement()
                .satisfies(x -> assertThat(x.where).endsWith("com.acme:order-store-client:2.5.0"));

        // a rebuild that fails warns through the next answer's notices
        env.deps.mode = FakeDeps.Mode.FAILED;
        TextFiles.write(env.root.resolve("pom.xml"), FakeDeps.SERVICE_POM.replace("1.2.0", "1.4.0"));
        new KnowledgeLayers(env.engine).refresh(F, false, false);
        assertThat(env.deps.builds()).isEqualTo(3);
        assertThat(env.state().knowledge.notices).anyMatch(n -> n.startsWith("The dependency map was not built: Maven could "
                + "not be started"));
        assertThat(env.state().mechanical).isNull();
        new KnowledgeLayers(env.engine).refresh(F, false, false);
        assertThat(env.deps.builds()).as("a failed map is not built again for the same POM").isEqualTo(3);
    }

    // ---- matching by artifact ----

    @Test
    void matchingReadsOnlyTheMapsOwnArtifacts() {
        DepsMap.Artifact lib = new DepsMap.Artifact("com.acme", "order-store-client", "2.4.0", "compile",
                DepsMap.Kind.DEPENDENCY, "com.example:orders", 1, DepsMap.Api.NONE, "com/acme/order-store-client/2.4.0", null,
                List.of(), null);
        DepsMap.Artifact parent = new DepsMap.Artifact("com.acme", "acme-parent", "7", null, DepsMap.Kind.PARENT,
                "com.example:orders", 1, DepsMap.Api.POM, "com/acme/acme-parent/7", null, List.of(), null);
        DepsMap.Result r = new DepsMap.Result(DepsMap.Outcome.PARTIAL, "2026-12-13T10:00:00Z", "abc", List.of("com.acme."),
                "auto", "cache", List.of(lib, parent, lib),
                List.of(new DepsMap.Missing("com.acme:gone:1.0.0", DepsMap.Kind.DEPENDENCY, "com.acme:util-x", "not there")),
                List.of(new DepsMap.Cut("com.acme:far:2.0.0", DepsMap.Kind.DEPENDENCY, "com.acme:util-y", "deps.maxDepth")),
                1, null, List.of());
        assertThat(DepsSteps.coordinates(r)).as("not the via, the missing or the cut entries")
                .containsExactly("com.acme:order-store-client:2.4.0", "com.acme:acme-parent:7");
    }

    @Test
    void aFailedMapIsNotMatchedSoMatchingRestsOnThePomAlone() throws IOException {
        TestEnv env = withKnowledge();
        env.deps.mode = FakeDeps.Mode.TREE_FAILS;
        new DepsSteps(env.engine).buildIfDue(F, DepsSteps.MOMENT_GATHER_INPUTS);
        DepsMap.Result stored = DepsMap.read(env.engine.paths());
        assertThat(stored.outcome()).isEqualTo(DepsMap.Outcome.FAILED);
        assertThat(stored.artifacts()).as("the failed map holds what it found").hasSize(1);
        assertThat(new KnowledgeLayers(env.engine).refresh(F, true, false)).noneMatch(a -> a.id.equals("integration.order-store"));

        env.deps.mode = FakeDeps.Mode.BUILT;
        TextFiles.write(env.root.resolve("pom.xml"), FakeDeps.SERVICE_POM.replace("1.2.0", "1.3.0"));
        assertThat(new KnowledgeLayers(env.engine).refresh(F, true, false)).filteredOn(a -> a.id.equals("integration.order-store"))
                .singleElement().satisfies(a -> assertThat(a.where).isEqualTo("artifact com.acme:order-store-client:2 in the "
                        + "dependency map: com.acme:order-store-client:2.4.0"));
    }

    // ---- the technical run's brief ----

    @Test
    void theTechnicalBriefNamesAUsableMapAndOtherwiseNone() throws IOException {
        TestEnv env = atStageOne(true);
        Briefs briefs = new Briefs(env.engine);
        assertThat(TextFiles.read(env.root.resolve(briefs.writeTechnical(F, 1))))
                .contains("when it is not `(none)`):\n\n(none)\n");
        new DepsSteps(env.engine).buildIfDue(F, DepsSteps.MOMENT_GATHER_INPUTS);
        String brief = TextFiles.read(env.root.resolve(briefs.writeTechnical(F, 1)));
        assertThat(brief).contains("when it is not `(none)`):\n\n`.aisdlc/local/deps.md`: dependency map built: 1 artifact "
                + "(0 parents, 0 BOMs, 1 dependency), 0 missing, 0 cut. Print it with `aisdlc deps show`. Search the sources "
                + "and signatures of its libraries with `aisdlc deps find <text|class>`. Check each technical requirement "
                + "against it.\n");
        assertThat(brief).doesNotContain("{{");
        Files.delete(env.root.resolve(".aisdlc/local/deps.md"));
        assertThat(new DepsSteps(env.engine).briefLine()).as("the file agents read is gone").isEqualTo("(none)");
    }

    @Test
    void theStatusJsonHoldsTheMapWhenGroupsAreSet() throws IOException {
        TestEnv env = atStageOne(true);
        env.inputDone();
        step(env);
        Map<String, Object> data = new StatusService(env.engine).report(F).data();
        assertThat(data.get("depsMap")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("outcome", "built").containsEntry("artifacts", 1).containsEntry("current", true)
                .containsEntry("notBuilt", false).containsEntry("internalGroups", List.of("com.acme."));
    }
}
