package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.TextFiles;
import aisdlc.questions.Notes;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A quick change with a note, walked from its start (spec 5.4): passing stage 5 locks {@code clarifications.md}, and stage 6's
 * griller run writes it. Found with real agents on 2026-12-15: the guard refused the run's edit, and the next step called the
 * jar's own file a hand edit.
 */
class QuickTechnicalTest {

    private static final String F = TestEnv.FEATURE;
    private static final String RECORD = """
            # Clarifications: order-status

            ## Technical requirements

            ### TR-01: The limit is a setting
            - Statement: The limit is a setting, 100 ms by default.
            - Source: DN-001
            - Status: agreed
            """;

    @TempDir
    Path tmp;

    private TestEnv env;
    private Path record;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        Path file = env.featureDir().resolve("quick-description.txt");
        TextFiles.write(file, "Warn when a carrier call is slow.\n");
        new StartService(env.engine).start(F, "quick", file, "no");
        new GatherInputs(env.engine).noteAdd(F, "The limit is a setting, 100 ms by default.", Notes.UI);
        env.steps.step(F, StepEngine.FRONT_CLI, false);
        new Lifecycle(env.engine).advance(F, null);
        record = env.featureDir().resolve("clarifications.md");
        assertThat(env.state().stage).isEqualTo(6);
    }

    private Answer step() {
        return env.steps.step(F, StepEngine.FRONT_CLI, false);
    }

    @Test
    void theGrillersRunMayWriteTheLockedRecordAndThePlannerFollows() throws IOException {
        Answer run = step();
        assertThat(run.kind).isEqualTo(Answer.AGENT);
        assertThat(run.agent.name).isEqualTo("aisdlc:griller");
        assertThat(env.state().documents.clarifications.lockedAt).isNotNull();
        JsonNode open = env.guardJson().path("run").path("agentStep");
        assertThat(open.path("locked").toString()).contains("clarifications.md");
        assertThat(open.path("unlocked").toString()).as("the guard lets this run write it").contains("clarifications.md");

        TextFiles.write(record, RECORD);
        Answer next = env.steps.after(F, run.id, run.token, StepEngine.FRONT_CLI, false);
        assertThat(next.kind).as(String.valueOf(next.message)).isEqualTo(Answer.AGENT);
        assertThat(next.agent.name).isEqualTo("aisdlc:planner");
        assertThat(env.guardJson().path("run").path("agentStep").path("unlocked").toString()).doesNotContain("clarifications.md");
    }

    @Test
    void anAbandonedRunPutsTheRecordBackAndRunsAgain() {
        Answer run = step();
        TextFiles.write(record, RECORD + "\nhalf done");
        env.steps.abandon(F, false);
        assertThat(TextFiles.read(record)).contains("None.").doesNotContain("half done");
        assertThat(step().agent.name).isEqualTo("aisdlc:griller");
        assertThat(run.kind).isEqualTo(Answer.AGENT);
    }

    @Test
    void aHandEditAfterTheRunStillStops() {
        Answer run = step();
        TextFiles.write(record, RECORD);
        Answer plan = env.steps.after(F, run.id, run.token, StepEngine.FRONT_CLI, false);
        env.steps.abandon(F, false);
        TextFiles.write(record, RECORD.replace("100 ms", "900 ms"));
        Answer stop = step();
        assertThat(plan.kind).isEqualTo(Answer.AGENT);
        assertThat(stop.kind).isEqualTo(Answer.STOP);
        assertThat(stop.message).contains("changed by hand");
    }
}
