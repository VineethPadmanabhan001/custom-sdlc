package aisdlc.questions.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.StateStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

class QuestionsCliTest {

    /** Stands in for the main program: {@code check} with our subcommand, and {@code questions}. */
    @Command(name = "aisdlc")
    static class Root {
    }

    @Command(name = "check")
    static class Check {
    }

    @TempDir
    Path tmp;

    Path repo;
    Path feature;

    private record Result(int code, String out, String err) {
    }

    @BeforeEach
    void setUp() throws Exception {
        repo = tmp.resolve("repo");
        feature = repo.resolve("docs/aisdlc/order-status");
        Files.createDirectories(feature);
        new StateStore(repo).create(FeatureState.create("order-status", "full", Clock.system()));
        Path templates = repo.resolve(".aisdlc/templates");
        Files.createDirectories(templates);
        try (InputStream in = getClass().getResourceAsStream("/platform/templates/questions-export.md")) {
            Files.write(templates.resolve("questions-export.md"), in.readAllBytes());
        }
    }

    private Result run(String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cmd = new CommandLine(new Root());
        cmd.addSubcommand(new QuestionsCommand());
        CommandLine check = new CommandLine(new Check());
        check.addSubcommand(new CheckClarificationsCommand());
        cmd.addSubcommand(check);
        cmd.setOut(new PrintWriter(out));
        cmd.setErr(new PrintWriter(err));
        cmd.setExecutionExceptionHandler((ex, c, parseResult) -> {
            if (ex instanceof AisdlcException a) {
                c.getErr().print(a.getMessage() + "\n");
                c.getErr().flush();
                return a.exitCode();
            }
            throw ex;
        });
        String[] full = new String[args.length + 2];
        System.arraycopy(args, 0, full, 0, args.length);
        full[args.length] = "--repo";
        full[args.length + 1] = repo.toString();
        int code = cmd.execute(full);
        return new Result(code, out.toString(), err.toString());
    }

    private Result add(String text, String answerer, String blocking, String stakes) {
        return run("questions", "add", "--question", text, "--why", "w " + text, "--recommended", "r " + text,
                "--answerer", answerer, "--blocking", blocking, "--stakes", stakes);
    }

    private JsonNode questions() {
        return Json.readTree(feature.resolve("questions.json")).get("questions");
    }

    @Test
    void addWithFlags() {
        Result r = run("questions", "add", "--question", "Which?", "--why", "because", "--recommended", "A",
                "--answerer", "developer", "--blocking", "true", "--stakes", "high",
                "--chunk", "api-flow", "--chunk", "status-derivation", "--finding", "F-001");
        assertThat(r.code()).isZero();
        assertThat(r.out()).isEqualTo("Added GQ-001 (round 1, developer, blocking, stakes high)\n");
        JsonNode q = questions().get(0);
        assertThat(q.get("refs").get("chunks")).hasSize(2);
        assertThat(q.get("refs").get("findings").get(0).asText()).isEqualTo("F-001");
        assertThat(Files.exists(feature.resolve("questions.md"))).isTrue();
    }

    @Test
    void addJsonOutputAndUsageErrors() {
        Result r = run("questions", "add", "--question", "Q", "--why", "w", "--recommended", "r", "--answerer", "ba",
                "--blocking", "false", "--stakes", "low", "--json");
        assertThat(Json.parse(r.out()).get("added").get(0).asText()).isEqualTo("GQ-001");
        assertThat(add("Q", "boss", "true", "low").code()).isEqualTo(2);
        assertThat(add("Q", "ba", "maybe", "low").code()).isEqualTo(2);
        assertThat(add("Q", "ba", "true", "huge").code()).isEqualTo(2);
        assertThat(run("questions", "add", "--question", "Q").code()).isEqualTo(2);
        assertThat(run("questions").code()).isEqualTo(2);
    }

    @Test
    void addFromAFileInsideTheFeatureFolder() throws Exception {
        Path file = feature.resolve("round1.json");
        Files.writeString(file, """
                [ {"question":"One?","why":"w1","recommended":"r1","answerer":"developer","blocking":true,"stakes":"high","chunks":["api-flow"]},
                  {"question":"Two?","why":"w2","recommended":"r2","answerer":"ba","blocking":"false","stakes":"low",
                   "refs":{"findings":["F-002"]}} ]
                """);
        Result r = run("questions", "add", "--from", file.toString());
        assertThat(r.code()).isZero();
        assertThat(r.out()).contains("Added GQ-001").contains("Added GQ-002");
        assertThat(questions().get(1).get("refs").get("findings").get(0).asText()).isEqualTo("F-002");
        assertThat(questions().get(0).get("blocking").asBoolean()).isTrue();
    }

    @Test
    void addFromRefusesFilesOutsideTheFeatureFolderAndExtraFields() throws Exception {
        Path outside = repo.resolve("outside.json");
        Files.writeString(outside, "[{\"question\":\"q\",\"why\":\"w\",\"recommended\":\"r\",\"answerer\":\"ba\",\"blocking\":false,\"stakes\":\"low\"}]");
        Result r = run("questions", "add", "--from", outside.toString());
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("inside the feature folder");

        Path sneaky = feature.resolve("sneaky.json");
        Files.writeString(sneaky, "[{\"question\":\"q\",\"why\":\"w\",\"recommended\":\"r\",\"answerer\":\"ba\",\"blocking\":false,\"stakes\":\"low\","
                + "\"answer\":{\"text\":\"x\"}}]");
        Result s = run("questions", "add", "--from", sneaky.toString());
        assertThat(s.code()).isEqualTo(2);
        assertThat(s.err()).contains("field 'answer' is not allowed");

        Path mixed = feature.resolve("mixed.json");
        Files.writeString(mixed, "[]");
        assertThat(run("questions", "add", "--from", mixed.toString(), "--question", "q").code()).isEqualTo(2);
        assertThat(run("questions", "add", "--from", mixed.toString()).code()).isEqualTo(2);
        assertThat(run("questions", "add", "--from", feature.resolve("none.json").toString()).code()).isEqualTo(2);
        assertThat(feature.resolve("questions.json")).doesNotExist();
    }

    @Test
    void addFromAFileWithABadItemAddsNothing() throws Exception {
        Path file = feature.resolve("bad.json");
        Files.writeString(file, "[{\"question\":\"q\",\"why\":\"w\",\"recommended\":\"r\",\"answerer\":\"ba\",\"blocking\":false,\"stakes\":\"low\"},"
                + "{\"question\":\"q\",\"why\":\"w\",\"recommended\":\"r\",\"answerer\":\"ba\",\"stakes\":\"low\"}]");
        Result r = run("questions", "add", "--from", file.toString());
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("item 2").contains("blocking");
        assertThat(feature.resolve("questions.json")).doesNotExist();
    }

    @Test
    void answerAndAcceptRecommended() {
        add("First", "developer", "true", "high");
        add("Second", "ba", "false", "low");
        Result a = run("questions", "answer", "GQ-001", "--text", "Use the carrier status");
        assertThat(a.code()).isZero();
        JsonNode q1 = questions().get(0);
        assertThat(q1.get("answer").get("text").asText()).isEqualTo("Use the carrier status");
        assertThat(q1.get("answer").get("source").asText()).isEqualTo("developer, in chat");
        assertThat(q1.get("status").asText()).isEqualTo("open");

        Result acc = run("questions", "answer", "GQ-002", "--accept-recommended");
        assertThat(acc.code()).isZero();
        JsonNode q2 = questions().get(1);
        assertThat(q2.get("status").asText()).isEqualTo("assumption");
        assertThat(q2.get("answer").get("text").asText()).isEqualTo("r Second");

        assertThat(run("questions", "answer", "GQ-001").code()).isEqualTo(2);
        assertThat(run("questions", "answer", "GQ-001", "--text", "x", "--accept-recommended").code()).isEqualTo(2);
        assertThat(run("questions", "answer", "GQ-009", "--text", "x").code()).isEqualTo(2);
        Result late = run("questions", "answer", "GQ-002", "--text", "no, other", "--vs-assumption", "different", "--json");
        assertThat(Json.parse(late.out()).get("answer").get("vsAssumption").asText()).isEqualTo("different");
    }

    @Test
    void answerFromAFileKeepsTheWordsExactlyAndDeletesTheFile() throws Exception {
        add("First", "developer", "true", "high");
        add("Second", "developer", "true", "high");
        String words = "Use $0 totals in 50% of cases, \"pending\" when unknown & it's 'late'.\nSecond line: ünïcode ok.";
        Path file = feature.resolve("answer-GQ-001.txt");
        Files.writeString(file, "﻿" + words + "\r\n\r\n", java.nio.charset.StandardCharsets.UTF_8);
        Result r = run("questions", "answer", "GQ-001", "--text-file", file.toString());
        assertThat(r.code()).as(r.err()).isZero();
        assertThat(questions().get(0).get("answer").get("text").asText()).isEqualTo(words);
        assertThat(file).doesNotExist();

        Path outside = repo.resolve("answer.txt");
        Files.writeString(outside, "x");
        Result o = run("questions", "answer", "GQ-002", "--text-file", outside.toString());
        assertThat(o.code()).isEqualTo(2);
        assertThat(o.err()).contains("inside the feature folder");
        assertThat(outside).exists();

        Path empty = feature.resolve("answer-GQ-002.txt");
        Files.writeString(empty, "\r\n");
        assertThat(run("questions", "answer", "GQ-002", "--text-file", empty.toString()).code()).isEqualTo(2);
        assertThat(run("questions", "answer", "GQ-002", "--text-file", empty.toString(), "--text", "x").code()).isEqualTo(2);
        assertThat(run("questions", "answer", "GQ-002", "--text-file", feature.resolve("nope.txt").toString()).code()).isEqualTo(2);
    }

    @Test
    void answerFromAFileReadsOnlyAnAnswerFileOfTheFeatureFolder() throws Exception {
        add("First", "developer", "true", "high");
        Path plan = feature.resolve("plan.md");
        Files.writeString(plan, "# Plan\n\n- [ ] P1-T1 a task\n");
        Result r = run("questions", "answer", "GQ-001", "--text-file", plan.toString());
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("answer-");
        assertThat(plan).exists();
        Path nested = feature.resolve("sub").resolve("answer-GQ-001.txt");
        Files.createDirectories(nested.getParent());
        Files.writeString(nested, "nested");
        assertThat(run("questions", "answer", "GQ-001", "--text-file", nested.toString()).code()).isEqualTo(2);
        assertThat(nested).exists();
        JsonNode none = questions().get(0).get("answer");
        assertThat(none == null || none.isNull()).as("nothing was recorded").isTrue();
        Path good = feature.resolve("answer-GQ-001.txt");
        Files.writeString(good, "the answer");
        assertThat(run("questions", "answer", "GQ-001", "--text-file", good.toString()).code()).isZero();
        assertThat(good).doesNotExist();
    }

    @Test
    void setStatus() {
        add("First", "developer", "true", "high");
        assertThat(run("questions", "set-status", "GQ-001", "answered").code()).isEqualTo(3);
        run("questions", "answer", "GQ-001", "--text", "ok");
        Result r = run("questions", "set-status", "GQ-001", "answered", "--note", "clear");
        assertThat(r.code()).isZero();
        assertThat(r.out()).isEqualTo("GQ-001 is now answered\n");
        assertThat(questions().get(0).get("statusNote").asText()).isEqualTo("clear");
        assertThat(run("questions", "set-status", "GQ-001", "stale").code()).isEqualTo(2);
        assertThat(run("questions", "set-status", "GQ-001").code()).isEqualTo(2);
    }

    @Test
    void setStatusDiffersAndAsAssumedWriteTheMarkOnlyWhenItIsEmpty() {
        add("First", "developer", "true", "high");
        add("Second", "developer", "false", "low");
        add("Third", "developer", "false", "low");
        // no answer: nothing to compare
        assertThat(run("questions", "set-status", "GQ-001", "deferred", "--differs").code()).isEqualTo(3);
        run("questions", "answer", "GQ-001", "--text", "ok");
        Result r = run("questions", "set-status", "GQ-001", "answered", "--differs", "--note", "not the same");
        assertThat(r.code()).isZero();
        assertThat(r.out()).contains("GQ-001 is now answered").contains("differs from the assumption");
        assertThat(questions().get(0).get("answer").get("vsAssumption").asText()).isEqualTo("different");
        // a mark that is there stays, and the command says so
        Result again = run("questions", "set-status", "GQ-001", "answered", "--as-assumed");
        assertThat(again.code()).isZero();
        assertThat(again.out()).contains("already marked different");
        assertThat(questions().get(0).get("answer").get("vsAssumption").asText()).isEqualTo("different");
        // the developer's own mark from the answer command also stays
        run("questions", "answer", "GQ-002", "--text", "yes", "--vs-assumption", "as-assumed");
        run("questions", "set-status", "GQ-002", "answered", "--differs");
        assertThat(questions().get(1).get("answer").get("vsAssumption").asText()).isEqualTo("as-assumed");
        // as-assumed on a fresh answer; json output
        run("questions", "answer", "GQ-003", "--text", "fine");
        Result j = run("questions", "set-status", "GQ-003", "answered", "--as-assumed", "--json");
        assertThat(Json.parse(j.out()).get("vsAssumption").asText()).isEqualTo("as-assumed");
        assertThat(Json.parse(j.out()).get("vsAssumptionKept").asBoolean()).isFalse();
        // both flags together are a usage error
        assertThat(run("questions", "set-status", "GQ-003", "answered", "--differs", "--as-assumed").code()).isEqualTo(2);
    }

    @Test
    void listInAskingOrderWithOpenFilterAndJson() {
        add("low one", "developer", "false", "low");
        add("block one", "developer", "true", "high");
        add("for ba", "ba", "false", "medium");
        run("questions", "answer", "GQ-001", "--text", "x");
        Result all = run("questions", "list");
        assertThat(all.code()).isZero();
        String[] lines = all.out().split("\n");
        assertThat(lines[0]).startsWith("GQ-002").contains("blocking").contains("high");
        assertThat(lines[1]).startsWith("GQ-003");
        assertThat(lines[2]).startsWith("GQ-001").contains("answered*");
        assertThat(all.out()).contains("* answer recorded");

        Result open = run("questions", "list", "--open");
        assertThat(open.out()).contains("GQ-002").contains("GQ-003").doesNotContain("GQ-001");
        Result json = run("questions", "list", "--open", "--json");
        assertThat(Json.parse(json.out()).get("questions")).hasSize(2);
        assertThat(run("questions", "list", "--open", "--feature", "order-status").code()).isZero();
    }

    @Test
    void listWithNothingRecorded() {
        assertThat(run("questions", "list").out()).isEqualTo("No questions.\n");
        assertThat(run("questions", "list", "--open").out()).isEqualTo("No open questions.\n");
    }

    @Test
    void exportAndImportRoundTrip() throws Exception {
        add("For the BA", "ba", "true", "high");
        add("For the designer", "api-designer", "false", "low");
        add("For me", "developer", "false", "low");
        Path file = tmp.resolve("out/questions-for-ba.md");
        Result e = run("questions", "export", "--format", "md", "--to", file.toString());
        assertThat(e.code()).isZero();
        assertThat(e.out()).contains("GQ-001, GQ-002");
        String md = Files.readString(file);
        assertThat(md).contains("### GQ-001").contains("### GQ-002").doesNotContain("GQ-003");
        assertThat(questions().get(0).get("exportedAt").isNull()).isFalse();
        assertThat(questions().get(2).get("exportedAt").isNull()).isTrue();

        String back = md.replaceFirst("Answer:\nAnswered by:\n", "Answer: Yes.\nAnswered by: Alex\n");
        Path returned = tmp.resolve("returned.md");
        Files.writeString(returned, back);
        Result i = run("questions", "import", returned.toString());
        assertThat(i.code()).isZero();
        assertThat(i.out()).contains("Imported 1 answer(s): GQ-001").contains("Still unanswered: GQ-002");
        JsonNode a = questions().get(0).get("answer");
        assertThat(a.get("source").asText()).isEqualTo("import");
        assertThat(a.get("by").asText()).isEqualTo("Alex");
        Result json = run("questions", "import", returned.toString(), "--json");
        assertThat(Json.parse(json.out()).get("unchanged").get(0).asText()).isEqualTo("GQ-001");
    }

    @Test
    void exportToTheScreenAndOtherCases() {
        assertThat(run("questions", "export", "--format", "md").out()).isEqualTo("No open BA or API-designer questions to export.\n");
        add("For the BA", "ba", "true", "high");
        Result screen = run("questions", "export", "--format", "md");
        assertThat(screen.out()).startsWith("# Questions for order-status\n").contains("### GQ-001");
        assertThat(run("questions", "export", "--format", "docx").code()).isEqualTo(2);
        assertThat(run("questions", "export").code()).isEqualTo(2);
        Result json = run("questions", "export", "--format", "md", "--json");
        assertThat(Json.parse(json.out()).get("ids").get(0).asText()).isEqualTo("GQ-001");
        assertThat(run("questions", "import", tmp.resolve("missing.md").toString()).code()).isEqualTo(2);
    }

    @Test
    void featureResolution() throws Exception {
        assertThat(add("q", "ba", "false", "low").code()).isZero();
        new StateStore(repo).create(FeatureState.create("second-one", "full", Clock.system()));
        Result r = run("questions", "list");
        assertThat(r.code()).isEqualTo(2);
        assertThat(r.err()).contains("more than one feature").contains("order-status").contains("second-one");
        assertThat(run("questions", "list", "--feature", "order-status").code()).isZero();
        assertThat(run("questions", "list", "--feature", "Bad Name").code()).isEqualTo(2);
        assertThat(FeatureResolver.resolve(repo, "second-one")).isEqualTo("second-one");

        Path empty = tmp.resolve("empty");
        Files.createDirectories(empty);
        try {
            FeatureResolver.resolve(empty, null);
            org.junit.jupiter.api.Assertions.fail("expected exit 2");
        } catch (AisdlcException e) {
            assertThat(e.exitCode()).isEqualTo(2);
        }
    }

    @Test
    void checkClarificationsPassesAndFails() throws Exception {
        Result missing = run("check", "clarifications");
        assertThat(missing.code()).isEqualTo(1);
        assertThat(missing.out()).contains("1 failure(s)").contains("does not exist").contains("--override");

        Files.writeString(feature.resolve("clarifications.md"), aisdlc.questions.ClarificationsCheckTest.VALID);
        Files.createDirectories(feature.resolve("design/chunks"));
        Files.writeString(feature.resolve("design/chunks/requirements.md"), "FR-01 FR-02 FR-10 FR-11\n");
        Files.writeString(feature.resolve("findings.json"), "{\"findings\":[{\"id\":\"F-001\",\"status\":\"open\"}]}");
        Result bad = run("check", "clarifications", "--json");
        assertThat(bad.code()).isEqualTo(1);
        JsonNode j = Json.parse(bad.out());
        assertThat(j.get("ok").asBoolean()).isFalse();
        assertThat(j.get("failures")).hasSize(1);
        assertThat(j.get("failures").get(0).get("code").asText()).isEqualTo("requirement-missing");

        Files.writeString(feature.resolve("design/chunks/requirements.md"), "FR-01 FR-02 FR-10\n");
        Result ok = run("check", "clarifications");
        assertThat(ok.code()).isZero();
        assertThat(ok.out()).isEqualTo("check clarifications: passed\n");
    }
}
