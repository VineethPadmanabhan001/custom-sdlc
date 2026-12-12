package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The answer JSON of section 8.1: the new fields, their order, and round trips. */
class AnswerJsonTest {

    @Test
    void anAgentAnswerWithEveryNewFieldRoundTripsInTheSpecsOrder() {
        Answer a = Answer.of(Answer.AGENT, "order-status", 8, "Run the builder.");
        a.id = "S-000000000001";
        a.token = "t".repeat(32);
        a.agent = new Answer.Agent();
        a.agent.name = "aisdlc:builder-opus";
        a.agent.model = "claude-opus-5.5";
        a.agent.brief = ".aisdlc/local/briefs/0123456789abcdef.md";
        a.agent.role = "builder";
        a.agent.work = "P1-T2";
        a.agent.attempt = 3;
        a.agent.of = 4;
        a.agent.escalated = true;
        a.agent.reason = "late answer GQ-009";
        a.progress = new Answer.Progress("P1", 1, 4);

        String text = Json.pretty(a);
        JsonNode j = Json.parse(text);
        assertThat(j.fieldNames()).toIterable().containsExactly("kind", "id", "token", "feature", "stage", "message", "agent",
                "progress");
        assertThat(j.path("agent").fieldNames()).toIterable().containsExactly("name", "model", "brief", "role", "work",
                "attempt", "of", "escalated", "reason");
        assertThat(j.path("progress").fieldNames()).toIterable().containsExactly("phase", "tasksDone", "tasksTotal");

        Answer back = Json.parse(text, Answer.class);
        assertThat(Json.pretty(back)).isEqualTo(text);
        assertThat(back.agent.escalated).isTrue();
        assertThat(back.agent.attempt).isEqualTo(3);
        assertThat(back.progress.tasksTotal).isEqualTo(4);
    }

    @Test
    void aChoiceAskCarriesTypePromptDetailChoicesAndReportAndNoQuestionFields() {
        Answer a = Answer.of(Answer.ASK, "order-status", 5, "Ask about the patch.");
        a.ask = new Answer.Ask();
        a.ask.type = Answer.ASK_PATCH;
        a.ask.prompt = "Accept the contract patch for deviation D-001?";
        a.ask.detail = "- orderNumber\n+ orderId";
        a.ask.choices = List.of(new Answer.Choice("accept", "Accept", false),
                new Answer.Choice("reject", "Reject, and say why", true));
        a.ask.report = "aisdlc step --after S-1 --token <token> --choice <value> --text-file docs/aisdlc/f/choice-S-1.txt";

        String text = Json.pretty(a);
        JsonNode j = Json.parse(text);
        assertThat(j.path("ask").fieldNames()).toIterable().containsExactly("type", "prompt", "detail", "choices", "report");
        assertThat(j.path("ask").path("choices").get(0).has("needsText")).as("needsText false is left out").isFalse();
        assertThat(j.path("ask").path("choices").get(1).path("needsText").asBoolean()).isTrue();
        assertThat(j.has("choice")).as("helper methods are not fields").isFalse();

        Answer back = Json.parse(text, Answer.class);
        assertThat(back.isChoice()).isTrue();
        assertThat(back.ask.choice("reject").needsText()).isTrue();
        assertThat(back.ask.choice("accept").needsText()).isFalse();
        assertThat(back.ask.choice("maybe")).isNull();
        assertThat(Json.pretty(back)).isEqualTo(text);
    }

    @Test
    void aQuestionAskKeepsSlice1aShape() {
        Answer a = Answer.of(Answer.ASK, "order-status", 4, "Ask GQ-001.");
        a.ask = new Answer.Ask();
        a.ask.questionId = "GQ-001";
        a.ask.question = "Which time zone?";
        a.ask.why = "why";
        a.ask.recommended = "UTC";
        a.ask.blocking = false;
        a.ask.stakes = "low";
        a.ask.record = "aisdlc questions answer GQ-001 --text-file docs/aisdlc/order-status/answer-GQ-001.txt";
        JsonNode j = Json.parse(Json.pretty(a));
        assertThat(j.path("ask").fieldNames()).toIterable().containsExactly("questionId", "question", "why", "recommended",
                "blocking", "stakes", "record");
        assertThat(j.path("ask").path("blocking").asBoolean(true)).isFalse();
        assertThat(Json.parse(Json.pretty(a), Answer.class).isChoice()).isFalse();
    }

    @Test
    void aHumanOpenPrAnswerKeepsANullLinkAndTheStopObjectRoundTrips() {
        Answer h = Answer.of(Answer.HUMAN, "order-status", 10, "Open the PR.");
        h.human = new Answer.Human();
        h.human.action = "open-pr";
        h.human.command = "aisdlc pr record <number>";
        h.human.pr = new Answer.Pr();
        h.human.pr.branch = "aisdlc/order-status/p1";
        h.human.pr.target = "aisdlc/order-status/plan";
        h.human.pr.title = "order-status P1";
        h.human.pr.descriptionFile = ".aisdlc/local/pr-order-status-p1.md";
        JsonNode j = Json.parse(Json.pretty(h));
        assertThat(j.path("human").fieldNames()).toIterable().containsExactly("action", "command", "pr");
        assertThat(j.path("human").path("pr").fieldNames()).toIterable().containsExactly("branch", "target", "link", "title",
                "descriptionFile");
        assertThat(j.path("human").path("pr").path("link").isNull()).as("no ADO remote: link is null (O-41)").isTrue();
        assertThat(Json.pretty(Json.parse(Json.pretty(h), Answer.class))).isEqualTo(Json.pretty(h));

        Answer s = Answer.of(Answer.STOP, "order-status", 8, "P1-T2 needs the developer.");
        s.reason = "four attempts failed";
        s.stop = new Answer.Stop(Answer.STOP_ATTEMPTS_EXHAUSTED, "P1-T2",
                List.of("aisdlc plan revise --split P1-T2", "aisdlc task done P1-T2 --by-hand"));
        JsonNode js = Json.parse(Json.pretty(s));
        assertThat(js.fieldNames()).toIterable().containsExactly("kind", "feature", "stage", "message", "reason", "stop");
        assertThat(js.path("stop").fieldNames()).toIterable().containsExactly("kind", "work", "options");
        Answer back = Json.parse(Json.pretty(s), Answer.class);
        assertThat(back.stop.options).containsExactly("aisdlc plan revise --split P1-T2", "aisdlc task done P1-T2 --by-hand");
        assertThat(new Answer.Stop("infrastructure", null, List.of()).options).as("no options: left out").isNull();
    }

    @Test
    void anOpenStepsEnginePartIsNotShownToTheFrontEnd() {
        Answer a = Answer.of(Answer.AGENT, "order-status", 6, "Run the planner.");
        a.agent = new Answer.Agent();
        a.agent.name = "aisdlc:planner";
        java.util.Map<String, Object> map = StepContext.asMap(a);
        map.put(OpenStepView.ENGINE_KEY, OpenStepView.enginePart("stage-6", "planner", java.util.Map.of("revision", "REV-001")));
        aisdlc.core.FeatureState.OpenStep os = new aisdlc.core.FeatureState.OpenStep();
        os.id = "S-1";
        os.kind = "agent";
        os.answer = map;
        OpenStepView v = OpenStepView.of(os);
        assertThat(v.owner()).isEqualTo("stage-6");
        assertThat(v.role()).isEqualTo("planner");
        assertThat(v.dataString("revision")).isEqualTo("REV-001");
        assertThat(Json.pretty(v.answer())).doesNotContain("_engine").doesNotContain("REV-001");
        // a step written by slice 1a has no engine part: its owner is its stage's handler
        os.answer = StepContext.asMap(a);
        assertThat(OpenStepView.of(os).owner()).isEqualTo("stage-6");
        assertThat(OpenStepView.of(os).data()).isEmpty();
    }
}
