package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * {@code aisdlc knowledge find|show|list|matches} through Picocli (slice 2 spec 8.2): the cards, a section, a reference
 * file, the catalogue with a skill left out, the feature's matches before they are stored, and the read log
 * ({@code .aisdlc/local/knowledge/reads.jsonl}) with every field. {@code waive} is in {@link EndToEndKnowledgeTest} and
 * {@link KnowledgeLayersTest}.
 */
class KnowledgeCommandTest {

    @Command(name = "aisdlc", subcommands = {aisdlc.engine.cli.KnowledgeCommand.class})
    static class Root {
    }

    @TempDir
    Path tmp;

    TestEnv env;
    String out;
    String err;

    @BeforeEach
    void setUp() throws IOException {
        Path team = TestEnv.teamKitWithSamples(tmp);
        // a skill whose requires names no skill: left out of the catalogue
        TextFiles.write(team.resolve("knowledge/errors-handling/SKILL.md"), KnowledgeLayersTest.ORDER_STORE
                .replace("integration-order-store", "errors-handling").replace("integration.order-store", "errors.handling")
                .replace("  aisdlc-owner:", "  aisdlc-requires: \"errors.missing\"\n  aisdlc-owner:"));
        env = new TestEnv(tmp, true, team);
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        System.setProperty("AISDLC_TEAM_DIR", team.toString());
        System.setProperty("AISDLC_USER_HOME", tmp.resolve("user-home").toString());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
        System.clearProperty("AISDLC_TEAM_DIR");
        System.clearProperty("AISDLC_USER_HOME");
    }

    int cmd(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(env.root.toString());
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        cl.setOut(new PrintWriter(o));
        cl.setErr(new PrintWriter(e));
        cl.setExecutionExceptionHandler((ex, c, r) -> {
            e.write(String.valueOf(ex.getMessage()));
            return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
        });
        int code = cl.execute(all.toArray(new String[0]));
        out = TextFiles.normalizeNewlines(o.toString());
        err = e.toString();
        return code;
    }

    List<JsonNode> reads() {
        List<JsonNode> list = new ArrayList<>();
        for (String line : TextFiles.read(env.root.resolve(".aisdlc/local/knowledge/reads.jsonl")).split("\n")) {
            if (!line.isBlank()) {
                list.add(Json.parse(line));
            }
        }
        return list;
    }

    @Test
    void findGivesTheCardsAndLogsTheReadWithNoFeature() {
        assertThat(cmd("knowledge", "find", "token")).isZero();
        assertThat(out).startsWith("security.token-service (team): Get, cache and send the access tokens")
                .contains("  Use when: The service calls a back end that wants an access token");
        assertThat(cmd("knowledge", "find", "nothing", "like", "this")).isZero();
        assertThat(out).startsWith("No skill matches: nothing like this");
        assertThat(cmd("knowledge", "find", "timeouts", "--json")).isZero();
        JsonNode found = Json.parse(out).path("found");
        assertThat(found.get(0).path("id").asText()).isEqualTo("resilience.timeouts");
        assertThat(found.get(0).path("requires").isArray()).isTrue();
        List<JsonNode> reads = reads();
        assertThat(reads).hasSize(3);
        JsonNode first = reads.get(0);
        assertThat(first.fieldNames()).toIterable().containsExactly("at", "feature", "step", "kind", "id", "section", "ref",
                "words", "hits");
        assertThat(first.path("feature").isNull()).as("no feature is started here").isTrue();
        assertThat(first.path("step").isNull()).isTrue();
        assertThat(first.path("kind").asText()).isEqualTo("find");
        assertThat(first.path("words").asText()).isEqualTo("token");
        assertThat(first.path("hits").asInt()).as("token-service, and endpoint-auth's bearer tokens").isEqualTo(2);
        assertThat(reads.get(1).path("hits").asInt()).isZero();
    }

    @Test
    void showGivesTheCardASectionOrAReferenceFileAndRefusesTheRest() {
        env.start();
        assertThat(cmd("knowledge", "show", "concurrency.parallel-calls")).isZero();
        assertThat(out).startsWith("concurrency.parallel-calls (team): Run independent back-end calls side by side")
                .contains("  Requires: resilience.timeouts");
        assertThat(cmd("knowledge", "show", "concurrency.parallel-calls", "--section", "must")).isZero();
        assertThat(out).startsWith("## Must\n\nM1. Run calls side by side only when neither needs the other's result.");
        assertThat(cmd("knowledge", "show", "concurrency.parallel-calls", "--ref", "parallel-example.md", "--json")).isZero();
        JsonNode j = Json.parse(out);
        assertThat(j.path("show").asText()).isEqualTo("ref");
        assertThat(j.path("text").asText()).isNotBlank();
        assertThat(cmd("knowledge", "show", "no.such-skill")).isEqualTo(2);
        assertThat(cmd("knowledge", "show", "concurrency.parallel-calls", "--section", "everything")).isEqualTo(2);
        assertThat(cmd("knowledge", "show", "concurrency.parallel-calls", "--ref", "../resilience-timeouts/SKILL.md"))
                .isEqualTo(2);
        assertThat(cmd("knowledge", "show", "concurrency.parallel-calls", "--ref", "SKILL.md")).isEqualTo(2);
        assertThat(cmd("knowledge", "show", "concurrency.parallel-calls", "--ref", "x.md", "--section", "how"))
                .isEqualTo(2);
        List<JsonNode> reads = reads();
        assertThat(reads).extracting(r -> r.path("id").asText() + " " + r.path("section").asText(null) + " "
                + r.path("ref").asText(null) + " " + r.path("hits").asInt()).startsWith(
                "concurrency.parallel-calls null null 1", "concurrency.parallel-calls must null 1",
                "concurrency.parallel-calls null parallel-example.md 1", "no.such-skill null null 0");
        assertThat(reads.get(0).path("feature").asText()).as("the only feature").isEqualTo(TestEnv.FEATURE);
    }

    @Test
    void listShowsTheSourcesTheSkillsAndWhatWasLeftOut() {
        assertThat(cmd("knowledge", "list")).isZero();
        assertThat(out).contains("Source team at no commit").contains("5 skill(s):")
                .contains("  security.endpoint-auth (team, owner tech-lead, sample): Secure the HTTP endpoints")
                .contains("1 skill(s) left out:").contains("errors.handling (team): structure: requires 'errors.missing'");
        assertThat(cmd("knowledge", "list", "--json")).isZero();
        JsonNode j = Json.parse(out);
        assertThat(j.path("skills").size()).isEqualTo(5);
        assertThat(j.path("leftOut").get(0).path("reason").asText()).isEqualTo("structure");
        assertThat(j.path("sources").get(0).path("commit").isNull()).isTrue();
    }

    @Test
    void matchesShowsWhatTheRulesSeeBeforeAnyIsStored() throws IOException {
        env.readyForGrill();
        assertThat(cmd("knowledge", "matches")).isZero();
        assertThat(out).contains("Feature order-status:").contains("  integration.carrier-gateway (team): alias, alias \"")
                .contains("  security.token-service (team): requires, required by integration.carrier-gateway");
        assertThat(env.state().knowledge).as("matches only reads").isNull();
        TextFiles.write(env.featureDir().resolve("plan.md"), SampleStory.plan(env));
        assertThat(cmd("knowledge", "matches")).isZero();
        assertThat(out).contains("Task P1-T2:").contains("  rule match security.endpoint-auth (team): the task names "
                + "operations (getOrderStatus)").contains("  in the brief: security.endpoint-auth (team, from rule)")
                .contains("Task P2-T1: no skill");
    }
}
