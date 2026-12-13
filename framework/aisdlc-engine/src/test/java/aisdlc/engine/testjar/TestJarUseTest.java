package aisdlc.engine.testjar;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.PrecheckService;
import aisdlc.core.TextFiles;
import aisdlc.engine.Answer;
import aisdlc.engine.BuildFakes;
import aisdlc.engine.DocsFixture;
import aisdlc.engine.FakeMaven;
import aisdlc.engine.HumanActions;
import aisdlc.engine.PrecheckCheckRunner;
import aisdlc.engine.ReviewComments;
import aisdlc.engine.SampleStory;
import aisdlc.engine.StepEngine;
import aisdlc.engine.StepRegistry;
import aisdlc.engine.Support;
import aisdlc.engine.TestEnv;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The engine's test-jar from another package, as the runner, the UI and the evals use it (slice 1c; WP28): an engine on
 * a temp repo with the sample service, a fake Maven behind the real precheck, and a fake griller that writes what the
 * real one writes. It compiles only while the helpers stay public.
 */
class TestJarUseTest {

    @TempDir
    Path tmp;

    @Test
    void anEngineWithAFakeGrillerAndAFakeMavenFromAnotherPackage() throws Exception {
        TestEnv env = new TestEnv(tmp, true); // real time: Surefire reports count only when newer than a run
        Path origin = SampleStory.service(env, tmp);
        FakeMaven maven = new FakeMaven(env.root);
        StepRegistry registry = StepRegistry.standard(env.engine).withCheckRunner(new PrecheckCheckRunner(env.engine, maven));
        StepEngine steps = new StepEngine(env.engine, registry);
        HumanActions actions = new HumanActions(registry, maven);
        assertThat(origin.resolve("HEAD")).exists();

        env.start();
        List<String> lines = new ArrayList<>();
        PrecheckService.Outcome out = actions.precheckForce(TestEnv.FEATURE, lines::add);
        assertThat(out.result().forced).isTrue();
        assertThat(lines).contains("[INFO] BUILD SUCCESS");
        assertThat(maven.runs()).isEqualTo(1);

        env.ingest();
        env.pin();
        env.checkContract();
        env.setStage(4);
        Answer griller = steps.step(TestEnv.FEATURE, StepEngine.FRONT_UI, false);
        assertThat(griller.agent.name).isEqualTo("aisdlc:griller");
        steps.attachSession(TestEnv.FEATURE, griller.id, "session-1", ProcessHandle.current().pid());
        // the fake griller records one question, through the service its command uses
        env.questions().add(List.of(TestEnv.q("Which name does the API use for the order?", "developer", false, "medium")));
        Answer ask = steps.after(TestEnv.FEATURE, griller.id, griller.token, StepEngine.FRONT_UI, false);
        assertThat(ask.kind).isEqualTo("ask");
        assertExit(3, () -> steps.after(TestEnv.FEATURE, ask.id, ask.token, StepEngine.FRONT_UI, false));

        // the documents the fake agents write are there for other packages too
        assertThat(Support.validClarifications(env)).contains("## Requirements");
        assertThat(SampleStory.clarifications(env)).contains("D-005");
        assertThat(SampleStory.plan(env)).contains("P2-T1");
        assertThat(DocsFixture.PATCH_C1 + SampleStory.PATCH_C5).contains("D-001").contains("D-005");
        assertThat(BuildFakes.plan(false)).contains("P1-T1");
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        assertThat(new ReviewComments(env.engine).blocks(TestEnv.FEATURE, "clarifications.md")).isNotEmpty();
    }
}
