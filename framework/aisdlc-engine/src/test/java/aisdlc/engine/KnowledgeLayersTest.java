package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanCheck;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsCheck;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The knowledge layers in the engine (slice 2, step 3, DD-28; spec 8.3) on their own: the feature's matches at both
 * moments (names, the TRs, the POM with its version drift, the dependency map), new knowledge after the clarifications
 * (T-22), the briefs' values, the waivers, {@code check plan}'s warnings, the gap check and the kit commit. The whole
 * flow is {@link EndToEndKnowledgeTest}.
 */
class KnowledgeLayersTest {

    @TempDir
    Path tmp;

    static final String F = TestEnv.FEATURE;

    /** A sixth skill, beside the samples: an integration matched by an artifact with a major version. */
    static final String ORDER_STORE = """
            ---
            name: integration-order-store
            description: Read orders from the order store through its client library.
            metadata:
              aisdlc-id: integration.order-store
              aisdlc-kind: integration
              aisdlc-aliases: "order store client"
              aisdlc-artifacts: "com.acme:order-store-client:2"
              aisdlc-owner: "tech-lead"
            ---

            # Order store

            ## Use when

            The work reads orders from the order store.

            ## Questions

            - Which version of the order store client does the service use?

            ## Must

            M1. Call the order store through its client library only.

            ## How

            Use the client library's builder.

            ## Check

            M1: No class other than the client calls the order store's address.

            ## References

            None.
            """;

    TestEnv env(boolean withStore) throws IOException {
        Path team = TestEnv.teamKitWithSamples(tmp);
        if (withStore) {
            TextFiles.write(team.resolve("knowledge/integration-order-store/SKILL.md"), ORDER_STORE);
        }
        TestEnv env = new TestEnv(tmp, false, team);
        env.readyForGrill();
        return env;
    }

    static final String POM = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <parent><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-parent</artifactId>
                <version>4.0.0</version></parent>
              <groupId>com.example</groupId><artifactId>orders</artifactId><version>1.2.0</version>
              <properties><store.version>3.1.0</store.version></properties>
              <dependencies>
                <dependency><groupId>com.acme</groupId><artifactId>order-store-client</artifactId>
                  <version>${store.version}</version></dependency>
                <dependency><groupId>org.springframework.boot</groupId>
                  <artifactId>spring-boot-starter-security-oauth2-client</artifactId></dependency>
              </dependencies>
              <build><plugins><plugin><groupId>org.example</groupId><artifactId>a-plugin</artifactId>
                <dependencies><dependency><groupId>org.x</groupId><artifactId>plugin-dep</artifactId><version>1</version>
                </dependency></dependencies></plugin></plugins></build>
            </project>
            """;

    // ---- a feature with no knowledge ----

    @Test
    void aFeatureWithNoKnowledgeSourceKeepsItsStateAsBefore() throws IOException {
        TestEnv env = new TestEnv(tmp);
        env.readyForGrill();
        Answer a = env.steps.step(F, "cli", false);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.message).doesNotContain("functional run");
        assertThat(env.state().knowledge).isNull();
        assertThat(TextFiles.read(env.root.resolve(".aisdlc/local/order-status.json"))).doesNotContain("\"knowledge\"");
        assertThat(new KnowledgeLayers(env.engine).refresh(F, true, true)).isEmpty();
        assertThat(env.state().knowledge).isNull();
        assertThat(new KnowledgeBriefs(env.engine).technical(F)).containsEntry("knowledgeQuestions", "(none)")
                .containsEntry("knowledgeSources", "");
    }

    // ---- layer 1: the feature's matches ----

    @Test
    void thePomGivesArtifactMatchesWithTheirVersionDriftAndTheTrsMatchBeforeThePlanner() throws IOException {
        TestEnv env = env(true);
        TextFiles.write(env.root.resolve("pom.xml"), POM);
        KnowledgeLayers k = new KnowledgeLayers(env.engine);
        List<FeatureState.Applied> grill = k.refresh(F, true, false);
        assertThat(grill).extracting(a -> a.id).containsExactly("integration.carrier-gateway", "security.token-service",
                "resilience.timeouts", "integration.order-store");
        FeatureState.Applied store = grill.get(3);
        assertThat(store.matchedBy).isEqualTo("artifact");
        assertThat(store.where).isEqualTo("artifact com.acme:order-store-client:2 in pom.xml: com.acme:order-store-client:3.1.0");
        assertThat(store.drift.artifact).isEqualTo("com.acme:order-store-client");
        assertThat(store.drift.major).isEqualTo(2);
        assertThat(store.drift.version).isEqualTo("3.1.0");
        String at = grill.get(0).at;
        assertThat(env.state().history).anyMatch(h -> KnowledgeLayers.EVENT_MATCHED.equals(h.event)
                && "grill".equals(h.detail.get("moment")));

        // before the planner: a TR names fan-out calls, so concurrency.parallel-calls matches too
        TextFiles.write(env.featureDir().resolve("clarifications.md"), "# Clarifications: order-status\n\n"
                + "## Technical requirements\n\n### TR-01: The status reads the carrier and the payment as fan-out calls\n"
                + "- Statement: Both calls run at once.\n- Source: DN-001\n- Status: agreed\n");
        env.minutes(5);
        List<FeatureState.Applied> plan = k.refresh(F, true, true);
        assertThat(plan).extracting(a -> a.id + " " + a.matchedBy).contains("concurrency.parallel-calls alias");
        assertThat(plan.stream().filter(a -> a.id.equals("concurrency.parallel-calls")).findFirst().orElseThrow().where)
                .isEqualTo("alias \"fan-out calls\" in TR-01");
        assertThat(plan.get(0).at).as("a match keeps when it was first made").isEqualTo(at);
        assertThat(env.state().knowledge.newSinceClarifications).as("stage 4 is before the clarifications").isEmpty();
    }

    @Test
    void thePomAndTheDependencyMapAreReadLeniently() throws IOException {
        Path pom = tmp.resolve("pom.xml");
        TextFiles.write(pom, POM);
        assertThat(KnowledgeLayers.pomCoordinates(pom)).containsExactly(
                "org.springframework.boot:spring-boot-starter-parent:4.0.0", "com.acme:order-store-client:3.1.0",
                "org.springframework.boot:spring-boot-starter-security-oauth2-client");
        TextFiles.write(pom, "<!DOCTYPE project [<!ENTITY x SYSTEM \"file:///c:/windows/win.ini\">]><project>&x;</project>");
        assertThat(KnowledgeLayers.pomCoordinates(pom)).as("no DTD is read").isEmpty();
        assertThat(KnowledgeLayers.pomCoordinates(tmp.resolve("none.xml"))).isEmpty();
        Path deps = tmp.resolve("deps.json");
        TextFiles.write(deps, "{\"artifacts\":[{\"groupId\":\"com.acme\",\"artifactId\":\"order-store-client\","
                + "\"version\":\"2.4.0\"}],\"edges\":[\"com.acme:util-x:jar:1.0\"],\"note\":\"not a coordinate\"}");
        assertThat(KnowledgeLayers.depsCoordinates(deps)).containsExactly("com.acme:order-store-client:2.4.0",
                "com.acme:util-x:1.0");
        TextFiles.write(deps, "not json");
        assertThat(KnowledgeLayers.depsCoordinates(deps)).isEmpty();
    }

    @Test
    void theDependencyMapMatchesAnArtifact() throws IOException {
        TestEnv env = env(true);
        TextFiles.write(env.root.resolve(".aisdlc/local/deps.json"), "{\"artifacts\":[{\"group\":\"com.acme\","
                + "\"artifact\":\"order-store-client\",\"version\":\"2.4.0\"}]}");
        List<FeatureState.Applied> applied = new KnowledgeLayers(env.engine).refresh(F, true, false);
        FeatureState.Applied store = applied.stream().filter(a -> a.id.equals("integration.order-store")).findFirst()
                .orElseThrow();
        assertThat(store.where).isEqualTo("artifact com.acme:order-store-client:2 in the dependency map: "
                + "com.acme:order-store-client:2.4.0");
        assertThat(store.drift).as("the same major version").isNull();
    }

    // ---- T-22: new knowledge after the clarifications ----

    @Test
    void aMatchAfterTheClarificationsReachesTheNextTaskBriefAtOnceAndStatusNamesIt() throws IOException {
        TestEnv env = env(true);
        KnowledgeLayers k = new KnowledgeLayers(env.engine);
        k.refresh(F, true, false);
        TextFiles.write(env.featureDir().resolve("plan.md"), SampleStory.plan(env));
        env.setStage(8);
        TextFiles.write(env.root.resolve("pom.xml"), POM); // the order store client arrives with a POM change
        Map<String, String> v = new KnowledgeBriefs(env.engine).build(F, PlanDoc.read(env.featureDir().resolve("plan.md"))
                .task("P2-T1").orElseThrow());
        FeatureState s = env.state();
        assertThat(s.knowledge.newSinceClarifications).containsExactly("integration.order-store");
        assertThat(s.knowledge.notices).singleElement().asString()
                .startsWith("New knowledge since the clarifications: integration.order-store (team), artifact");
        assertThat(v.get("knowledge")).contains("### integration.order-store (team; rule: new knowledge since the "
                + "clarifications: artifact com.acme:order-store-client:2 in pom.xml")
                .contains("M1. Call the order store through its client library only.");
        assertThat(s.knowledge.tasks.get("P2-T1").rules).extracting(m -> m.matchedBy).containsExactly("late");
        StatusService.Report r = new StatusService(env.engine).report(F);
        assertThat(r.lines()).anyMatch(l -> l.startsWith("New knowledge since the clarifications: integration.order-store"));
        assertThat(ClarificationsCheck.check(env.root, F, k.technicalSources(F, true)).failures())
                .noneMatch(f -> f.item().equals("integration.order-store"));
    }

    // ---- the technical track ----

    @Test
    void quickModeCountsNoSkillAsATechnicalSourceButTheGrillingTracksDo() throws IOException {
        TestEnv env = env(false);
        new KnowledgeLayers(env.engine).refresh(F, true, false);
        assertThat(new Tracks(env.engine, F).hasTechnical()).as("D-074: quick mode needs a note or a document").isFalse();
        assertThat(Tracks.withKnowledge(env.engine, F).hasTechnical()).isTrue();
        assertThat(Tracks.withKnowledge(env.engine, F).sources(Tracks.TECHNICAL)).isNotNull();
        assertThat(new Tracks(env.engine, F).sources(Tracks.TECHNICAL)).isNull();
    }

    // ---- waivers ----

    @Test
    void aFeatureWaiverTakesTheSkillAndItsChainOutOfTheBriefs() throws IOException {
        TestEnv env = env(false);
        new KnowledgeLayers(env.engine).refresh(F, true, false);
        HumanActions actions = new HumanActions(env.engine);
        String line = actions.knowledgeWaive(F, "integration.carrier-gateway", "the design names another gateway", null,
                null);
        assertThat(line).isEqualTo("Waived integration.carrier-gateway for the whole feature: the design names another "
                + "gateway.");
        FeatureState s = env.state();
        assertThat(s.knowledge.waivers).singleElement().satisfies(w -> {
            assertThat(w.task).isNull();
            assertThat(w.rule).isNull();
        });
        assertThat(s.history).anyMatch(h -> KnowledgeWaivers.EVENT.equals(h.event));
        KnowledgeLayers k = new KnowledgeLayers(env.engine);
        assertThat(k.featureSkills(s)).as("its requires chain goes with it").isEmpty();
        assertThat(k.technicalSources(F, true).knowledge()).isEmpty();
        assertThat(new KnowledgeBriefs(env.engine).technical(F)).containsEntry("knowledgeQuestions", "(none)");
        assertThat(new KnowledgeBriefs(env.engine).clarify(F)).containsEntry("knowledgeRecord", "");
        assertThat(s.knowledge.applied).as("the match stays on record").hasSize(3);
    }

    @Test
    void aWaiverNeedsAKnownSkillTaskAndRule() throws IOException {
        TestEnv env = env(false);
        TextFiles.write(env.featureDir().resolve("plan.md"), SampleStory.plan(env));
        HumanActions actions = new HumanActions(env.engine);
        assertExit(2, () -> actions.knowledgeWaive(F, "nothing.here", "x", null, null));
        assertExit(2, () -> actions.knowledgeWaive(F, "Not An Id", "x", null, null));
        assertExit(2, () -> actions.knowledgeWaive(F, "security.endpoint-auth", " ", null, null));
        assertExit(2, () -> actions.knowledgeWaive(F, "security.endpoint-auth", "x", "P9-T9", null));
        assertExit(2, () -> actions.knowledgeWaive(F, "security.endpoint-auth", "x", "P1-T2", "M99"));
        assertExit(2, () -> actions.knowledgeWaive(F, "security.endpoint-auth", "x", "P1-T2", "rule two"));
        assertThat(env.state().knowledge).as("nothing was recorded").isNull();
        assertThat(actions.knowledgeWaive(F, "security.endpoint-auth", "the gateway checks it", "P1-T2", "m2"))
                .isEqualTo("Waived rule M2 of security.endpoint-auth for task P1-T2: the gateway checks it.");
    }

    // ---- the task briefs and check plan ----

    static final String USES_PLAN_TASK = "  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered\n";

    @Test
    void aTaskBriefIsTheRuleMatchesAndUsesAndTheirChainLessTheWaivers() throws IOException {
        TestEnv env = env(false);
        String plan = SampleStory.plan(env).replace(USES_PLAN_TASK, USES_PLAN_TASK
                + "  - Uses: `concurrency.parallel-calls` (calls run side by side, at once), not.a-skill\n");
        TextFiles.write(env.featureDir().resolve("plan.md"), plan);
        PlanDoc doc = PlanDoc.read(env.featureDir().resolve("plan.md"));
        PlanDoc.Task t = doc.task("P1-T2").orElseThrow();
        assertThat(t.usesWithReasons()).containsExactly(new PlanDoc.Use("concurrency.parallel-calls",
                "calls run side by side, at once"), new PlanDoc.Use("not.a-skill", ""));
        KnowledgeLayers k = new KnowledgeLayers(env.engine);
        KnowledgeLayers.TaskSkills ts = k.task(t, null, env.state());
        assertThat(ts.rules()).extracting(m -> m.id + " " + m.matchedBy).containsExactly("security.endpoint-auth operations");
        assertThat(ts.uses()).containsExactly("concurrency.parallel-calls");
        assertThat(ts.brief()).extracting(b -> b.id + " " + b.origin).containsExactly("security.endpoint-auth rule",
                "concurrency.parallel-calls planner", "resilience.timeouts requires");
        new HumanActions(env.engine).knowledgeWaive(F, "resilience.timeouts", "no back-end call in this task", "P1-T2", null);
        new HumanActions(env.engine).knowledgeWaive(F, "security.endpoint-auth", "a false match", null, null);
        assertThat(k.task(t, null, env.state()).brief()).extracting(b -> b.id).containsExactly("concurrency.parallel-calls");
        assertThat(k.task(doc.task("P2-T1").orElseThrow(), null, env.state()).isEmpty()).isTrue();
    }

    @Test
    void checkPlanWarnsAboutAnAppliedSkillNoTaskUsesUntilItIsWaived() throws IOException {
        TestEnv env = env(false);
        KnowledgeLayers k = new KnowledgeLayers(env.engine);
        k.refresh(F, true, false);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), SampleStory.clarifications(env));
        TextFiles.write(env.featureDir().resolve("plan.md"), SampleStory.plan(env));
        PlanCheck.Result r = PlanCheck.check(env.root, F, k.planKnowledge(F));
        assertThat(r.ok()).as(r.messages().toString()).isTrue();
        assertThat(r.warnings()).extracting(w -> w.code() + " " + w.item()).containsExactly(
                "uses-missing-match P1-T2", "applied-unused integration.carrier-gateway");
        assertThat(PlanCheck.check(env.root, F).warnings()).as("without the catalogue: no knowledge warning").isEmpty();
        new HumanActions(env.engine).knowledgeWaive(F, "integration.carrier-gateway", "not this feature", null, null);
        new HumanActions(env.engine).knowledgeWaive(F, "security.endpoint-auth", "the gateway checks it", "P1-T2", null);
        assertThat(PlanCheck.check(env.root, F, new KnowledgeLayers(env.engine).planKnowledge(F)).warnings()).isEmpty();
        // the stage's exit check lists the warnings and needs no override
        env.setStage(6);
        TextFiles.write(env.featureDir().resolve("plan.md"), SampleStory.plan(env).replace(USES_PLAN_TASK, USES_PLAN_TASK
                + "  - Uses: unknown.skill (typo)\n"));
        assertThat(new ExitChecks(env.engine).warnings(F, env.state(), 6)).singleElement().asString()
                .contains("uses unknown.skill");
    }

    // ---- layer 4: the gap check ----

    @Test
    void aCodeTokenInTheAddedLinesThatTheBriefDidNotCarryIsAGap() throws IOException {
        TestEnv env = env(false);
        TextFiles.write(env.featureDir().resolve("plan.md"), SampleStory.plan(env));
        Git git = env.git;
        git.run("add", "-A");
        String from = git.commit("the feature so far");
        TextFiles.write(env.root.resolve("src/main/java/com/example/Client.java"), "class Client {\n"
                + "    RestClient rest = RestClient.create();\n}\n");
        TextFiles.write(env.featureDir().resolve("plan-notes.md"), "RestClient in the feature folder is not code\n");
        git.run("add", "-A");
        String to = git.commit("client");
        GapCheck check = new GapCheck(env.engine);
        GapCheck.Diff d = check.diff(F, from, to);
        assertThat(d.paths()).containsExactly("src/main/java/com/example/Client.java");
        List<FeatureState.Gap> gaps = check.check(F, "P1-T1", from, to);
        assertThat(gaps).singleElement().satisfies(g -> {
            assertThat(g.id).isEqualTo("resilience.timeouts");
            assertThat(g.matchedBy).isEqualTo("code");
            assertThat(g.where).isEqualTo("code RestClient in an added line: RestClient rest = RestClient.create();");
        });
        assertThat(check.check(F, "P1-T1", from, to)).as("a gap is recorded once").isEmpty();
        assertThat(env.state().knowledge.gaps).hasSize(1);
        new HumanActions(env.engine).knowledgeWaive(F, "resilience.timeouts", "a test client", "P2-T1", null);
        // the brief carried it: no gap
        env.engine.store().update(F, st -> {
            FeatureState.TaskKnowledge tk = new FeatureState.TaskKnowledge();
            FeatureState.BriefSkill b = new FeatureState.BriefSkill();
            b.id = "resilience.timeouts";
            tk.brief.add(b);
            st.knowledgeOrNew().tasks.put("P1-T2", tk);
        });
        assertThat(check.check(F, "P1-T2", from, to)).isEmpty();
        assertThat(check.check(F, "P2-T1", from, to)).as("waived for the task").isEmpty();
    }

    // ---- the kit commit ----

    @Test
    void aBriefThatCarriesKnowledgeEndsWithEachSourceAtItsCommit() throws IOException {
        TestEnv env = env(false);
        Path team = tmp.resolve("team");
        Git kit = Git.init(team);
        kit.run("add", "-A");
        String sha = kit.commit("the kit");
        KnowledgeLayers k = new KnowledgeLayers(env.engine);
        assertThat(k.sourcesBlock(List.of("security.endpoint-auth"))).isEqualTo("\n\nThe knowledge in this brief comes "
                + "from these sources:\n\n- team at " + sha);
        assertThat(k.sourcesBlock(List.of())).isEmpty();
        assertThat(KnowledgeLayers.sourceLine("shared", null)).isEqualTo("shared at no commit");
        k.refresh(F, true, false);
        assertThat(new KnowledgeBriefs(env.engine).technical(F).get("knowledgeSources")).endsWith("- team at " + sha);
    }

    // ---- the state's shape, as other modules read it ----

    @Test
    void theStateHoldsTheShapeTheInstallBuilderReads() throws IOException {
        TestEnv env = env(false);
        new KnowledgeLayers(env.engine).refresh(F, true, false);
        new HumanActions(env.engine).knowledgeWaive(F, "security.token-service", "a key, not a token", null, null);
        var raw = Json.readTree(env.root.resolve(".aisdlc/local/order-status.json")).path("knowledge");
        assertThat(raw.path("applied").get(0).fieldNames()).toIterable().containsExactly("id", "source", "sha256",
                "matchedBy", "where", "at");
        assertThat(raw.path("waivers").get(0).fieldNames()).toIterable().containsExactly("id", "reason", "task", "rule", "at");
        assertThat(raw.path("gaps").isArray()).isTrue();
        assertThat(raw.path("flags").isArray()).isTrue();
        assertThat(raw.path("tasks").isObject()).isTrue();
        assertThat(raw.has("notices")).as("empty lists that only the jar uses stay out").isFalse();
    }
}
