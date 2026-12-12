package aisdlc.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MeasuresTest {

    @TempDir
    Path tmp;

    private JsonNode measures(Fx f) {
        return Json.parse(new Measures(f.env()).toJson(Fx.FEATURE));
    }

    @Test
    void theJsonHasTheKeysOfSection67InOrder() throws Exception {
        JsonNode m = measures(Fx.full(tmp));
        assertThat(m.fieldNames()).toIterable().containsExactly("schema", "feature", "generatedAt", "mode", "contractTests",
                "rebuilt", "skippedStages", "leadTime", "prs", "counts", "tasks", "warnings");
        assertThat(m.get("schema").asInt()).isEqualTo(1);
        assertThat(m.get("mode").asText()).isEqualTo("full");
        assertThat(m.get("contractTests").asText()).isEqualTo("on");
        assertThat(m.get("rebuilt").asBoolean()).isFalse();
        assertThat(m.get("skippedStages").get(0).get("stage").asInt()).isEqualTo(1);
        assertThat(m.get("skippedStages").get(0).get("reason").asText()).contains("already reviewed");
        assertThat(m.get("leadTime").fieldNames()).toIterable().containsExactly("start", "end", "totalMinutes",
                "agentMinutes", "handPrMinutes", "waitingMinutes", "otherMinutes");
        assertThat(m.get("counts").fieldNames()).toIterable().containsExactly("findings", "questions",
                "questionsByAnswerer", "attempts", "failedAttempts", "escalations", "overrides", "revisions",
                "reviewRounds", "reviewFindings", "docsFetches", "handTasks", "partialTasks", "stops");
    }

    @Test
    void leadTimeIsSplitIntoExactMinutes() throws Exception {
        JsonNode lead = measures(Fx.full(tmp)).get("leadTime");
        assertThat(lead.get("start").asText()).isEqualTo("2026-12-10T08:00:00Z");
        assertThat(lead.get("end").asText()).isEqualTo("2026-12-12T08:00:00Z");
        assertThat(lead.get("totalMinutes").asLong()).isEqualTo(2880);
        // G-1 10 + S-1 30 + S-2 20 + S-3 15 + S-4 10 + S-5 30; the step S-3b was never reported
        assertThat(lead.get("agentMinutes").asLong()).isEqualTo(115);
        // plan PR 09:00 to 09:10, P1 PR 14:05 minus 14:00 plus the retarget 09:00 to 09:15
        assertThat(lead.get("handPrMinutes").asLong()).isEqualTo(10 + 5 + 15);
        // plan PR 09:10 to 11:10, P1 PR 12-10 14:05 to 12-11 10:00
        assertThat(lead.get("waitingMinutes").asLong()).isEqualTo(120 + 1195);
        assertThat(lead.get("otherMinutes").asLong()).isEqualTo(2880 - 115 - 30 - 1315);
    }

    @Test
    void aFeatureNotFinishedMeasuresToNow() throws Exception {
        Fx f = Fx.full(tmp);
        f.store.update(Fx.FEATURE, s -> s.completedAt = null);
        JsonNode lead = measures(f).get("leadTime");
        assertThat(lead.get("end").isNull()).isTrue();
        assertThat(lead.get("totalMinutes").asLong()).isEqualTo(3 * 24 * 60 + 4 * 60);
    }

    @Test
    void eachPrHasItsOwnAgentHandAndWaitingMinutes() throws Exception {
        JsonNode prs = measures(Fx.full(tmp)).get("prs");
        assertThat(prs).hasSize(2);
        JsonNode plan = prs.get(0);
        assertThat(plan.get("kind").asText()).isEqualTo("plan");
        assertThat(plan.get("number").asInt()).isEqualTo(101);
        assertThat(plan.get("agentMinutes").asLong()).isEqualTo(40);
        assertThat(plan.get("handMinutes").asLong()).isEqualTo(10);
        assertThat(plan.get("waitingMinutes").asLong()).isEqualTo(120);
        assertThat(plan.get("mergedAt").asText()).isEqualTo("2026-12-10T11:10:00Z");
        JsonNode p1 = prs.get(1);
        assertThat(p1.get("branch").asText()).isEqualTo(Fx.P1);
        assertThat(p1.get("agentMinutes").asLong()).isEqualTo(75);
        assertThat(p1.get("handMinutes").asLong()).isEqualTo(20);
        assertThat(p1.get("waitingMinutes").asLong()).isEqualTo(1195);
        assertThat(p1.get("outcome").asText()).isEqualTo("minor");
        assertThat(p1.get("commitsAfterOpen").fieldNames()).toIterable().containsExactly("agent", "human", "linesAgent",
                "linesHuman");
    }

    @Test
    void anUnmergedPrHasNoWaitingTimeAndNoMergeDate() throws Exception {
        Fx f = Fx.full(tmp);
        f.store.update(Fx.FEATURE, s -> s.prs.get(1).merged = null);
        JsonNode p1 = measures(f).get("prs").get(1);
        assertThat(p1.get("waitingMinutes").asLong()).isZero();
        assertThat(p1.get("mergedAt").isNull()).isTrue();
    }

    @Test
    void countsComeFromTheStateTheFilesAndTheDocsLog() throws Exception {
        JsonNode c = measures(Fx.full(tmp)).get("counts");
        assertThat(c.get("findings").asInt()).isEqualTo(2);
        assertThat(c.get("questions").asInt()).isEqualTo(3);
        assertThat(c.get("questionsByAnswerer").get("developer").asInt()).isEqualTo(1);
        assertThat(c.get("questionsByAnswerer").get("ba").asInt()).isEqualTo(1);
        assertThat(c.get("questionsByAnswerer").get("api-designer").asInt()).isEqualTo(1);
        assertThat(c.get("attempts").asInt()).isEqualTo(6);
        assertThat(c.get("failedAttempts").asInt()).isEqualTo(2);
        assertThat(c.get("escalations").asInt()).isEqualTo(1);
        assertThat(c.get("overrides").asInt()).isEqualTo(1);
        assertThat(c.get("revisions").asInt()).isEqualTo(2);
        assertThat(c.get("reviewRounds").asInt()).isEqualTo(2);
        assertThat(c.get("reviewFindings").asInt()).isEqualTo(2);
        assertThat(c.get("docsFetches").asInt()).isEqualTo(3);
        assertThat(c.get("handTasks").asInt()).isEqualTo(1);
        assertThat(c.get("partialTasks").asInt()).isEqualTo(1);
        assertThat(c.get("stops").asInt()).isEqualTo(1);
    }

    @Test
    void tasksListFinisherAndAttempts() throws Exception {
        JsonNode tasks = measures(Fx.full(tmp)).get("tasks");
        assertThat(tasks).hasSize(4);
        JsonNode t2 = null;
        for (JsonNode t : tasks) {
            if (t.get("id").asText().equals("P1-T2")) {
                t2 = t;
            }
        }
        assertThat(t2).isNotNull();
        assertThat(t2.get("finishedBy").asText()).isEqualTo("aisdlc:builder-opus");
        assertThat(t2.get("attempts").asInt()).isEqualTo(3);
    }

    @Test
    void aRebuiltStateIsFlagged() throws Exception {
        Fx f = Fx.full(tmp);
        f.store.update(Fx.FEATURE, s -> s.rebuiltAt = "2026-12-12T07:00:00Z");
        assertThat(measures(f).get("rebuilt").asBoolean()).isTrue();
    }

    @Test
    void theContractTestModeIsRecorded() throws Exception {
        Fx f = Fx.full(tmp);
        assertThat(Json.parse(new Measures(f.envWithContractTests(tmp, "report")).toJson(Fx.FEATURE))
                .get("contractTests").asText()).isEqualTo("report");
    }

    @Test
    void exportWritesTheJsonToTheNamedFile() throws Exception {
        Fx f = Fx.full(tmp);
        Path target = tmp.resolve("keep/measures-order-status.json");
        Path written = new Measures(f.env()).export(Fx.FEATURE, target);
        assertThat(written).isEqualTo(target.toAbsolutePath().normalize());
        JsonNode m = Json.readTree(target);
        assertThat(m.get("feature").asText()).isEqualTo("order-status");
        assertThat(m.get("leadTime").get("totalMinutes").asLong()).isEqualTo(2880);
        assertThat(Files.readString(target)).endsWith("}\n");
        assertThatThrownBy(() -> new Measures(f.env()).export(Fx.FEATURE, tmp)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("not a folder");
    }

    @Test
    void theTextSummaryNamesTheMainFigures() throws Exception {
        Fx f = Fx.full(tmp);
        String t = new Measures(f.env()).toText(Fx.FEATURE);
        assertThat(t).contains("Measures for order-status (mode full, contract tests on)",
                "Lead time: 2880 min (agent 115, hand PR steps 30, waiting 1315, other 1420)",
                "Skipped stages: 1", "attempts=6", "escalations=1");
    }

    @Test
    void minutesRoundFromSeconds() {
        assertThat(Measures.minutes(0)).isZero();
        assertThat(Measures.minutes(89)).isEqualTo(1);
        assertThat(Measures.minutes(90)).isEqualTo(2);
    }
}
