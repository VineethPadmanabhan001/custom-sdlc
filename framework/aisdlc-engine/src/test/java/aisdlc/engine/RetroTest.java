package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * The retro (slice 2, step 5, DD-32; spec 10): the evidence from fixture states (each signal kind, the context, stable
 * keys), "no evidence, no run", a new signal runs again and a seen one does not, {@code retro suggest}'s checks and the
 * report files, {@code aisdlc retro} after completion and in mode understand, and the griller's knowledge flags.
 */
class RetroTest {

    static final String F = TestEnv.FEATURE;

    @Command(name = "aisdlc", subcommands = {aisdlc.engine.cli.RetroCommand.class, aisdlc.engine.cli.KnowledgeCommand.class})
    static class Root {
    }

    @TempDir
    Path tmp;

    TestEnv env;
    Path team;
    StepEngine steps;
    String out;
    String err;

    @BeforeEach
    void setUp() throws IOException {
        team = TestEnv.teamKitWithSamples(tmp);
        // the carrier skill names the major version it was written for, so the POM below drifts from it
        Path carrier = team.resolve("knowledge/integration-carrier-gateway/SKILL.md");
        TextFiles.write(carrier, TextFiles.read(carrier).replace("  aisdlc-owner: \"tech-lead\"",
                "  aisdlc-artifacts: \"com.acme:carrier-client:2\"\n  aisdlc-owner: \"tech-lead\""));
        env = new TestEnv(tmp, true, team); // real time: the commands use the system clock
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        System.setProperty("AISDLC_TEAM_DIR", team.toString());
        System.setProperty("AISDLC_USER_HOME", tmp.resolve("user-home").toString());
        steps = new StepEngine(env.engine);
        env.start();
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
        out = o.toString();
        err = e.toString();
        return code;
    }

    // ---- fixtures ----

    void waiver(String id, String task, String rule, String reason) {
        env.engine.store().update(F, s -> {
            FeatureState.Waiver w = new FeatureState.Waiver();
            w.id = id;
            w.task = task;
            w.rule = rule;
            w.reason = reason;
            w.at = env.clock.iso();
            s.knowledgeOrNew().waivers.add(w);
        });
    }

    static FeatureState.BriefSkill brief(String id) {
        FeatureState.BriefSkill b = new FeatureState.BriefSkill();
        b.id = id;
        b.source = "team";
        b.origin = "rule";
        return b;
    }

    static Map<String, Object> issued(String id, int stage, String owner, String work) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", id);
        d.put("kind", "agent");
        d.put("stage", stage);
        d.put("owner", owner);
        if (work != null) {
            d.put("work", work);
        }
        d.put("agent", "aisdlc:builder");
        return d;
    }

    void read(String step, String kind, String id, String words, int hits) {
        new KnowledgeReads(env.engine).append(new KnowledgeReads.Read(env.clock.iso(), F, step, kind, id, null, null, words,
                hits));
    }

    /** A state with every signal kind and both context kinds. */
    void everySignal() throws IOException {
        // the POM uses carrier-client 3.x; the skill was written for 2
        TextFiles.write(env.root.resolve("pom.xml"), """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.example</groupId>
                  <artifactId>orders</artifactId>
                  <version>1.0.0</version>
                  <dependencies>
                    <dependency><groupId>com.acme</groupId><artifactId>carrier-client</artifactId><version>3.1.0</version></dependency>
                  </dependencies>
                </project>
                """);
        env.git.add("pom.xml");
        env.git.commit("pom");
        env.engine.store().update(F, s -> {
            FeatureState.Knowledge k = s.knowledgeOrNew();
            FeatureState.Applied a = new FeatureState.Applied();
            a.id = "integration.carrier-gateway";
            a.source = "team";
            a.matchedBy = "artifact";
            a.where = "artifact com.acme:carrier-client in pom.xml";
            a.drift = new FeatureState.Drift();
            a.drift.artifact = "com.acme:carrier-client";
            a.drift.major = 2;
            a.drift.version = "3.1.0";
            k.applied.add(a);
            FeatureState.Gap g = new FeatureState.Gap();
            g.task = "P2-T1";
            g.id = "security.endpoint-auth";
            g.source = "team";
            g.matchedBy = "files";
            g.where = "files **/*Controller.java matched OrderSearchController.java";
            k.gaps.add(g);
            FeatureState.TaskKnowledge t = new FeatureState.TaskKnowledge();
            t.brief.add(brief("security.endpoint-auth"));
            k.tasks.put("P1-T2", t);
            Map<String, Object> flag = new LinkedHashMap<>();
            flag.put("skill", "integration.carrier-gateway");
            flag.put("says", "carrier-client 2.x");
            flag.put("but", "the parent POM manages 3.x");
            flag.put("where", "pom.xml");
            k.flags.add(flag);
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = "P1";
            p.branch = "aisdlc/order-status/p1";
            s.phases.add(p);
            FeatureState.Work task = new FeatureState.Work();
            task.kind = "task";
            task.phase = "P1";
            FeatureState.Attempt at = new FeatureState.Attempt();
            at.n = 1;
            at.agent = "aisdlc:builder";
            at.result = "red";
            at.counted = true;
            at.precheck = "PC-0001";
            task.attempts.add(at);
            FeatureState.Attempt green = new FeatureState.Attempt();
            green.n = 2;
            green.result = "green";
            green.counted = true;
            task.attempts.add(green);
            s.work.put("P1-T2", task);
            FeatureState.Work fix = new FeatureState.Work();
            fix.kind = "phase-fix";
            fix.phase = "P1";
            s.work.put("P1-fix-1", fix);
            s.history.add(new FeatureState.HistoryEntry(env.clock.iso(), "step.issued", issued("S-B1", 8, "AttemptLoop",
                    "P1-T2")));
            s.history.add(new FeatureState.HistoryEntry(env.clock.iso(), "step.issued", issued("S-R1", 12,
                    RetroStage.KEY, null)));
        });
        waiver("security.endpoint-auth", "P1-T2", "M6", "the gateway keeps the session");
        TextFiles.write(env.root.resolve(".aisdlc/local/prechecks/order-status/PC-0001.json"), """
                { "id": "PC-0001", "result": "red",
                  "failure": { "kind": "compile", "summary": "compilation failed",
                               "excerpt": "[ERROR] OrderStatusService.java:[3,1] class expected\\n\\n[ERROR] second line\\n" } }
                """);
        ReviewFindings f = new ReviewFindings("P1");
        f.findings.add(finding("RF-001", "Every request is open", "security.endpoint-auth:M2"));
        f.findings.add(finding("RF-002", "Name the constant", null));
        f.findings.add(finding("RF-003", "Name  the constant", null));
        f.findings.add(finding("RF-004", "Log the order", null));
        f.write(env.engine.paths(), F);
        read("S-B1", KnowledgeReads.SHOW, "resilience.timeouts", null, 1);      // not in P1-T2's brief: a signal
        read("S-B1", KnowledgeReads.SHOW, "security.endpoint-auth", null, 1);   // in the brief: no signal
        read("S-B1", KnowledgeReads.FIND, null, "Kafka  retry", 0);              // found nothing: a missing skill
        read("S-B1", KnowledgeReads.SHOW, "messaging.kafka", null, 0);           // no such skill
        read(null, KnowledgeReads.SHOW, "concurrency.parallel-calls", null, 1);  // a person's read: no brief to compare
        read("S-R1", KnowledgeReads.FIND, null, "anything at all", 0);           // the retro's own read: never evidence
    }

    static ReviewFindings.Finding finding(String id, String title, String rule) {
        ReviewFindings.Finding x = new ReviewFindings.Finding();
        x.id = id;
        x.round = 1;
        x.severity = ReviewFindings.BLOCKING;
        x.title = title;
        x.detail = "detail of " + id;
        x.task = "P1-T2";
        x.rule = rule;
        return x;
    }

    static final List<String> SIGNALS = List.of(
            "gap:P2-T1:security.endpoint-auth",
            "waiver:security.endpoint-auth:P1-T2:M6",
            "show:resilience.timeouts:P1-T2",
            "find:kafka retry",
            "find:messaging.kafka",
            "finding:RF-001",
            "fix:P1-fix-1",
            "drift:integration.carrier-gateway:com.acme:carrier-client:3");

    /** The agent's part: writes the suggestions file and records it with the command. */
    void suggests(String json) {
        TextFiles.write(env.featureDir().resolve("retro-suggestions.json"), json);
        assertThat(cmd("retro", "suggest", "--from", "docs/aisdlc/order-status/retro-suggestions.json")).as(out + err).isZero();
    }

    // ---- the evidence ----

    @Test
    void theEvidenceHasEachSignalKindAndTheContextWithStableKeys() throws IOException {
        everySignal();
        RetroEvidence.Gathered g = new RetroEvidence(env.engine).gather(F);
        List<String> keys = g.signalKeys();
        assertThat(keys.subList(0, SIGNALS.size())).containsExactlyElementsOf(SIGNALS);
        assertThat(keys).hasSize(SIGNALS.size() + 1);
        assertThat(keys.get(SIGNALS.size())).matches("flag:integration\\.carrier-gateway:[0-9a-f]{8}");
        assertThat(g.signals()).extracting(RetroEvidence.Item::kind).containsExactly("gap", "waiver", "show", "find", "find",
                "finding", "fix", "drift", "flag");
        assertThat(g.context()).extracting(RetroEvidence.Item::key).containsExactly("attempt:P1-T2:1",
                "repeat:name the constant");
        RetroEvidence.Item attempt = g.context().get(0);
        assertThat(attempt.text()).contains("P1-T2 attempt 1 (aisdlc:builder) was red").contains("compilation failed")
                .contains("[ERROR] OrderStatusService.java:[3,1] class expected").contains("[ERROR] second line");
        assertThat(attempt.skills()).containsExactly("security.endpoint-auth");
        assertThat(g.context().get(1).text()).contains("RF-002 (P1-T2), RF-003 (P1-T2)").doesNotContain("RF-004");
        assertThat(g.signals().get(1).text()).contains("the gateway keeps the session").contains("rule M6 for task P1-T2");
        assertThat(g.signals().get(5).text()).contains("security.endpoint-auth:M2").contains("Every request is open");
        assertThat(g.signals().get(6).skills()).containsExactly("security.endpoint-auth");
        assertThat(g.signals().get(6).text()).contains("reviews/p1-pr.md");
        assertThat(g.skills()).containsExactly("security.endpoint-auth", "resilience.timeouts", "integration.carrier-gateway");
        // stable: the same keys when gathered again, and nothing was written
        assertThat(new RetroEvidence(env.engine).gather(F).keys()).containsExactlyElementsOf(g.keys());
        assertThat(env.state().retro).isNull();
    }

    @Test
    void reviewFindingsComeFromThePhaseBranchWhenAnotherBranchIsCheckedOut() throws IOException {
        env.engine.store().update(F, s -> {
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = "P1";
            p.branch = "aisdlc/order-status/p1";
            s.phases.add(p);
        });
        env.git.run("switch", "-q", "-c", "aisdlc/order-status/p1");
        ReviewFindings f = new ReviewFindings("P1");
        f.findings.add(finding("RF-001", "Every request is open", "security.endpoint-auth:M2"));
        f.write(env.engine.paths(), F);
        env.git.add("docs/aisdlc/order-status/reviews");
        env.git.commit("review");
        env.git.run("switch", "-q", "aisdlc/order-status/plan");
        assertThat(env.featureDir().resolve("reviews/p1.json")).doesNotExist();
        assertThat(new RetroEvidence(env.engine).gather(F).signalKeys()).containsExactly("finding:RF-001");
    }

    // ---- stage 12 ----

    @Test
    void noSignalNoRun() {
        env.setStage(12);
        Answer a = steps.step(F, "cli", false);
        assertThat(a.kind).isEqualTo("done");
        assertThat(a.message).contains("Stage 12 (retro): nothing to review").contains("No model was called")
                .contains("to complete the feature");
        assertThat(env.state().retro).isNull();
        assertThat(env.state().history).noneMatch(h -> "step.issued".equals(h.event));
        Lifecycle.Moved m = env.lifecycle.advance(F, null);
        assertThat(m.complete()).isTrue();
        assertThat(env.state().stage).isEqualTo(13);
        assertThat(env.state().completedAt).isNotNull();
        assertThat(m.handStep()).contains("/aisdlc:retro");
    }

    @Test
    void aSignalRunsTheAgentOnceAndANewSignalRunsItAgain() throws IOException {
        everySignal();
        env.setStage(12);
        Answer a = steps.step(F, "cli", false);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:retro");
        assertThat(a.agent.role).isEqualTo("retro");
        assertThat(a.agent.model).isEqualTo("claude-sonnet-5.5");
        assertThat(a.message).contains("9 new signals of 9");
        assertThat(env.guardJson().path("run").path("agentStep").path("role").asText()).isEqualTo("retro");
        String brief = TextFiles.normalizeNewlines(TextFiles.read(env.briefFile(a)));
        assertThat(brief).contains("# Brief: the retro of order-status").doesNotContain("{{")
                .contains("- `gap:P2-T1:security.endpoint-auth` (new): Knowledge gap in P2-T1")
                .contains("- `attempt:P1-T2:1`: P1-T2 attempt 1")
                .contains("### security.endpoint-auth (source team, owner tech-lead)")
                .contains("security.endpoint-auth (team): ").contains("#### Must\n\nM1.").contains("#### How")
                .doesNotContain("#### Check")
                .contains("### integration.carrier-gateway (source team, owner tech-lead)")
                .contains("aisdlc retro suggest --from docs/aisdlc/order-status/retro-suggestions.json")
                .contains("The suggestions that earlier retro runs recorded").endsWith("- team at no commit\n");
        FeatureState.RetroRun run = env.state().retro.run(a.id);
        assertThat(run.signals).isEqualTo(9);
        assertThat(run.newSignals).isEqualTo(9);
        assertThat(run.reportedAt).isNull();
        assertThat(env.state().retro.seen).as("seen only once reported").isEmpty();

        suggests("""
                [{ "skill": "integration.carrier-gateway", "kind": "out-of-date", "evidence": ["drift:integration.carrier-gateway:com.acme:carrier-client:3"],
                   "proposed": "Write the skill for carrier-client 3.", "confidence": "high", "fromMemory": false },
                 { "skill": "security.endpoint-auth", "kind": "rule-wrong", "evidence": ["waiver:security.endpoint-auth:P1-T2:M6", "attempt:P1-T2:1"],
                   "proposed": "M6. Create no HTTP session, unless the gateway keeps it.", "confidence": "medium" }]
                """);
        Answer done = steps.after(F, a.id, a.token, "cli", false);
        assertThat(done.kind).as(done.message).isEqualTo("done");
        assertThat(done.message).contains("the retro has reviewed each signal").contains("recorded 2 suggestions")
                .contains(".aisdlc/local/retro/order-status.md");
        FeatureState s = env.state();
        assertThat(s.retro.seen).hasSize(9).containsAll(SIGNALS);
        assertThat(s.retro.run(a.id).reportedAt).isNotNull();
        assertThat(s.retro.run(a.id).suggestions).isEqualTo(2);
        assertThat(s.retro.report).isEqualTo(".aisdlc/local/retro/order-status.md");
        assertThat(s.history).anyMatch(h -> "retro.reported".equals(h.event));
        assertThat(new StatusService(env.engine).report(F).lines()).anyMatch(l -> l.startsWith("Retro: 1 run(s), 9 signal(s) "
                + "reviewed; the suggestions are in .aisdlc/local/retro/order-status.md"));

        // a seen signal does not run again
        Answer again = steps.step(F, "cli", false);
        assertThat(again.kind).isEqualTo("done");
        assertThat(again.message).contains("reviewed each signal");
        assertThat(env.state().retro.runs).hasSize(1);

        // a new signal does
        waiver("resilience.timeouts", null, null, "no back-end call in this feature");
        Answer second = steps.step(F, "cli", false);
        assertThat(second.kind).isEqualTo("agent");
        assertThat(second.message).contains("1 new signal of 10");
        String brief2 = TextFiles.normalizeNewlines(TextFiles.read(env.briefFile(second)));
        assertThat(brief2).contains("`waiver:resilience.timeouts:feature:all` (new)")
                .contains("`gap:P2-T1:security.endpoint-auth` (seen by an earlier run)")
                .contains("RS-1: integration.carrier-gateway (out-of-date, confidence high): Write the skill");
        suggests("[]");
        assertThat(steps.after(F, second.id, second.token, "cli", false).kind).isEqualTo("done");
        assertThat(env.state().retro.seen).hasSize(10);
        assertThat(env.state().retro.run(second.id).suggestions).isZero();
        assertThat(env.lifecycle.advance(F, null).complete()).isTrue();
    }

    @Test
    void aRunThatRecordedNothingIsInvalidAndItsSignalsStayNew() throws IOException {
        waiver("security.endpoint-auth", null, null, "a false name match");
        env.setStage(12);
        Answer a = steps.step(F, "cli", false);
        Answer stop = steps.after(F, a.id, a.token, "cli", false);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo(Answer.STOP_INVALID_RESULT);
        assertThat(stop.reason).contains("recorded no suggestions").contains("retro suggest --from");
        assertThat(env.state().retro.seen).isEmpty();
        Answer again = steps.step(F, "cli", false);
        assertThat(again.kind).isEqualTo("agent");
        // a file the agent left behind is recorded at the report
        TextFiles.write(env.featureDir().resolve("retro-suggestions.json"), """
                [{ "skill": "security.endpoint-auth", "kind": "rule-unclear", "evidence": ["waiver:security.endpoint-auth:feature:all"],
                   "proposed": "Name the aliases more narrowly.", "confidence": "low" }]
                """);
        assertThat(steps.after(F, again.id, again.token, "cli", false).kind).isEqualTo("done");
        assertThat(env.featureDir().resolve("retro-suggestions.json")).doesNotExist();
        assertThat(env.state().retro.run(again.id).suggestions).isEqualTo(1);
        assertThat(env.state().retro.seen).containsExactly("waiver:security.endpoint-auth:feature:all");
    }

    @Test
    void anAbandonedRunIsForgotten() {
        waiver("security.endpoint-auth", null, null, "a false name match");
        env.setStage(12);
        Answer a = steps.step(F, "cli", false);
        assertThat(env.state().retro.runs).hasSize(1);
        steps.abandon(F, false);
        assertThat(env.state().retro.runs).isEmpty();
        assertThat(steps.step(F, "cli", false).kind).as("the signal is still new").isEqualTo("agent");
    }

    // ---- retro suggest ----

    @Test
    void retroSuggestRefusesAWrongFileWithEveryReasonAndKeepsIt() throws IOException {
        everySignal();
        env.setStage(12);
        Path file = env.featureDir().resolve("retro-suggestions.json");
        TextFiles.write(file, """
                [{ "skill": "no.such-skill", "kind": "out-of-date", "evidence": ["drift:integration.carrier-gateway:com.acme:carrier-client:3"],
                   "proposed": "x", "confidence": "high" },
                 { "skill": "security.endpoint-auth", "kind": "rewrite", "evidence": ["gap:P9-T9:none"], "proposed": "x", "confidence": "sure" },
                 { "skill": "new:security.endpoint-auth", "kind": "skill-missing", "evidence": ["find:kafka retry"], "proposed": "x", "confidence": "low" },
                 { "skill": "resilience.timeouts", "kind": "skill-missing", "evidence": [], "proposed": "", "confidence": "low", "fromMemory": "yes" },
                 { "skill": "resilience.timeouts", "kind": "rule-wrong", "evidence": ["attempt:P1-T2:1"], "proposed": "x", "confidence": "low", "extra": 1 },
                 { "skill": "new:Bad Id", "kind": "skill-missing", "evidence": ["find:kafka retry"], "proposed": "x", "confidence": "low" }]
                """);
        assertThat(cmd("retro", "suggest", "--from", "docs/aisdlc/order-status/retro-suggestions.json")).isEqualTo(2);
        assertThat(err).contains("nothing was recorded")
                .contains("item 1: unknown skill no.such-skill")
                .contains("item 2: kind 'rewrite' is not one of")
                .contains("item 2: unknown signal key 'gap:P9-T9:none'")
                .contains("item 2: confidence 'sure'")
                .contains("item 3: skill security.endpoint-auth is in the catalogue already")
                .contains("item 4: kind skill-missing goes with a new skill")
                .contains("item 4: evidence must be a list of one or more signal keys")
                .contains("item 4: proposed is missing")
                .contains("item 4: fromMemory must be true or false")
                .contains("item 5: the field 'extra' is not allowed")
                .contains("item 5: evidence names only context")
                .contains("item 6: 'new:Bad Id' does not name a skill ID");
        assertThat(file).exists();
        assertThat(env.root.resolve(".aisdlc/local/retro/order-status.json")).doesNotExist();
        TextFiles.write(env.root.resolve("elsewhere.json"), "[]");
        assertThat(cmd("retro", "suggest", "--from", "elsewhere.json")).isEqualTo(2);
        assertThat(err).contains("inside the feature folder");
        TextFiles.write(file, "{ not json");
        assertThat(cmd("retro", "suggest", "--from", "docs/aisdlc/order-status/retro-suggestions.json")).isEqualTo(2);
        assertThat(err).contains("not valid JSON");
    }

    @Test
    void retroSuggestWritesTheReportWithMemoryOnlySuggestionsLastAndDeletesTheFile() throws IOException {
        everySignal();
        env.setStage(12);
        suggests("""
                [{ "skill": "integration.carrier-gateway", "kind": "better-option", "evidence": ["flag:%s"],
                   "proposed": "Use the client's ```builder``` API.", "confidence": "low", "fromMemory": true },
                 { "skill": "new:messaging.kafka-retry", "kind": "skill-missing", "evidence": ["find:kafka retry", "find:messaging.kafka"],
                   "proposed": "A skill for Kafka retries.", "confidence": "medium" },
                 { "skill": "security.endpoint-auth", "kind": "rule-unclear", "evidence": ["finding:RF-001"],
                   "proposed": "M2. Every endpoint needs a scope check.", "confidence": "high" }]
                """.formatted(flagKey()));
        assertThat(out).contains("Recorded 3 suggestions (1 from model memory)").contains(".aisdlc/local/retro/order-status.md");
        assertThat(env.featureDir().resolve("retro-suggestions.json")).doesNotExist();
        JsonNode json = Json.readTree(env.root.resolve(".aisdlc/local/retro/order-status.json"));
        assertThat(json.path("schema").asInt()).isEqualTo(1);
        JsonNode first = json.path("suggestions").get(0);
        assertThat(first.path("id").asText()).isEqualTo("RS-1");
        assertThat(first.path("source").asText()).isEqualTo("team");
        assertThat(first.path("owner").asText()).isEqualTo("tech-lead");
        assertThat(first.path("fromMemory").asBoolean()).isTrue();
        assertThat(json.path("suggestions").get(1).has("source")).as("a new skill has no source yet").isFalse();
        assertThat(json.path("evidence").path("signals").size()).isEqualTo(9);
        assertThat(json.path("evidence").path("context").size()).isEqualTo(2);
        String md = TextFiles.read(env.root.resolve(".aisdlc/local/retro/order-status.md"));
        assertThat(md).contains("# Retro: order-status").contains("Suggestions: 3 (1 from model memory)");
        int unclear = md.indexOf("### RS-3: security.endpoint-auth (rule-unclear)");
        int missing = md.indexOf("### RS-2: new:messaging.kafka-retry (skill-missing)");
        int memory = md.indexOf("### RS-1: integration.carrier-gateway (better-option), from model memory, check it");
        assertThat(missing).isPositive().isLessThan(unclear);
        assertThat(unclear).isLessThan(memory);
        assertThat(md).contains("- Source: team (owner: tech-lead)").contains("- Source: a new skill")
                .contains("````text\nUse the client's ```builder``` API.\n````")
                .contains("## Evidence").contains("- `gap:P2-T1:security.endpoint-auth`: ").contains("- `repeat:name the constant`");
        assertThat(env.state().retro.report).isEqualTo(".aisdlc/local/retro/order-status.md");
        assertThat(env.state().retro.json).isEqualTo(".aisdlc/local/retro/order-status.json");
        // a second file adds to the report
        suggests("[]");
        assertThat(Json.readTree(env.root.resolve(".aisdlc/local/retro/order-status.json")).path("suggestions").size())
                .isEqualTo(3);
        // the measures count them
        JsonNode m = Json.parse(new aisdlc.report.Measures(new PrSteps(env.engine).reportEnv()).toJson(F));
        assertThat(m.path("retro").path("suggestions").asInt()).isEqualTo(3);
        assertThat(m.path("retro").path("fromModelMemory").asInt()).isEqualTo(1);
    }

    String flagKey() {
        return new RetroEvidence(env.engine).gather(F).signalKeys().stream().filter(k -> k.startsWith("flag:")).findFirst()
                .orElseThrow().substring("flag:".length());
    }

    @Test
    void retroSuggestNeedsTheRetro() {
        TextFiles.write(env.featureDir().resolve("retro-suggestions.json"), "[]");
        assertThat(cmd("retro", "suggest", "--from", "docs/aisdlc/order-status/retro-suggestions.json")).isEqualTo(3);
        assertThat(err).contains("the retro comes at stage 12");
    }

    // ---- aisdlc retro ----

    @Test
    void retroBeforeStage12IsRefusedButTheEvidenceShows() {
        waiver("security.endpoint-auth", null, null, "a false name match");
        env.setStage(11);
        assertExit(3, () -> steps.retro(F, "cli")).hasMessageContaining("the retro comes at stage 12");
        assertThat(cmd("retro", "--evidence", "--json")).as(err).isZero();
        JsonNode j = Json.parse(out);
        assertThat(j.path("reachable").asBoolean()).isFalse();
        assertThat(j.path("newSignals").asInt()).isEqualTo(1);
        assertThat(j.path("signals").get(0).path("key").asText()).isEqualTo("waiver:security.endpoint-auth:feature:all");
        assertThat(j.path("signals").get(0).path("new").asBoolean()).isTrue();
        assertThat(cmd("retro", "--evidence")).isZero();
        assertThat(out).contains("1 signal (1 new), 0 context items").contains("signal waiver:security.endpoint-auth");
    }

    @Test
    void retroAfterCompletionRunsOnlyOnANewSignalWithTheGuardsBackForTheRun() throws IOException {
        waiver("security.endpoint-auth", null, null, "a false name match");
        env.setStage(12);
        Answer a = steps.step(F, "cli", false);
        suggests("[]");
        steps.after(F, a.id, a.token, "cli", false);
        assertThat(env.lifecycle.advance(F, null).complete()).isTrue();
        Path settings = env.root.resolve(".github/copilot/settings.local.json");
        assertThat(settings).as("no open feature: the guards are gone").doesNotExist();

        assertThat(cmd("retro")).as(err).isZero();
        Answer nothing = Json.mapper().readValue(out, Answer.class);
        assertThat(nothing.kind).isEqualTo("done");
        assertThat(nothing.message).contains("Nothing new to review").contains("No model was called")
                .contains("Signals: waiver:security.endpoint-auth:feature:all");
        assertThat(settings).doesNotExist();

        // the tech lead's search found nothing: a new signal
        assertThat(cmd("knowledge", "find", "kafka")).isZero();
        Answer run = steps.retro(F, "cli");
        assertThat(run.kind).isEqualTo("agent");
        assertThat(run.agent.name).isEqualTo("aisdlc:retro");
        assertThat(run.stage).isEqualTo(13);
        assertThat(settings).as("the run is guarded (O-20)").exists();
        assertThat(env.guardJson().path("run").path("agentStep").path("role").asText()).isEqualTo("retro");
        assertThat(steps.retro(F, "cli").open).as("shown again without its token").isTrue();
        suggests("""
                [{ "skill": "new:messaging.kafka", "kind": "skill-missing", "evidence": ["find:kafka"], "proposed": "A Kafka skill.", "confidence": "medium" }]
                """);
        Answer done = steps.after(F, run.id, run.token, "cli", false);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("The feature is complete");
        assertThat(settings).as("removed again once the run ends").doesNotExist();
        assertThat(env.state().retro.seen).contains("find:kafka");
        assertThat(env.state().stage).isEqualTo(13);
        assertThat(steps.retro(F, "cli").message).contains("Nothing new to review");
    }

    @Test
    void anAbandonedRetroOnACompleteFeatureTakesTheGuardsAwayAgain() {
        waiver("security.endpoint-auth", null, null, "a false name match");
        env.setStage(Stages.COMPLETE);
        new Guards(env.engine).removeIfNoOpenFeature();
        Path settings = env.root.resolve(".github/copilot/settings.local.json");
        Answer run = steps.retro(F, "cli");
        assertThat(run.kind).isEqualTo("agent");
        assertThat(settings).exists();
        steps.abandon(F, false);
        assertThat(settings).doesNotExist();
        assertThat(env.state().retro.runs).isEmpty();
    }

    @Test
    void inUnderstandModeTheRetroRunsOnRequestOnceComplete() throws IOException {
        Path other = tmp.resolve("u");
        TestEnv u = new TestEnv(other, true, team);
        u.start("understand");
        StepEngine us = new StepEngine(u.engine);
        u.setStage(5);
        assertExit(3, () -> us.retro(F, "cli")).hasMessageContaining("mode understand");
        Lifecycle.Moved m = u.lifecycle.advance(F, "the clarifications are not written in this test");
        assertThat(u.state().stage).as("understand still completes after stage 5").isEqualTo(6);
        assertThat(m.complete()).isTrue();
        assertThat(m.handStep()).contains("/aisdlc:retro");
        Answer none = us.retro(F, "cli");
        assertThat(none.kind).isEqualTo("done");
        assertThat(none.message).contains("Nothing new to review: the evidence holds no signal");
        u.engine.store().update(F, s -> {
            FeatureState.Waiver w = new FeatureState.Waiver();
            w.id = "security.endpoint-auth";
            w.reason = "a false name match";
            s.knowledgeOrNew().waivers.add(w);
        });
        assertThat(us.retro(F, "cli").kind).isEqualTo("agent");
    }

    // ---- the griller's knowledge flags ----

    @Test
    void theFlagsAreReadValidatedAndTheFileDeleted() {
        Path file = env.featureDir().resolve("knowledge-flags.json");
        TextFiles.write(file, """
                [{ "skill": "integration.carrier-gateway", "says": "carrier-client 2.x", "but": "the parent manages 3.x", "where": "pom.xml" },
                 { "skill": "no.such-skill", "says": "a", "but": "b", "where": "c" },
                 { "skill": "resilience.timeouts", "says": "a 2 second read timeout" },
                 "not a flag"]
                """);
        KnowledgeFlags.Result r = new KnowledgeFlags(env.engine).collect(F, "S-1");
        assertThat(r.kept()).hasSize(1);
        assertThat(r.warnings()).hasSize(3);
        assertThat(file).doesNotExist();
        FeatureState s = env.state();
        assertThat(s.knowledge.flags).singleElement().satisfies(f -> {
            assertThat(f.get("skill")).isEqualTo("integration.carrier-gateway");
            assertThat(f.get("but")).isEqualTo("the parent manages 3.x");
            assertThat(f.get("step")).isEqualTo("S-1");
            assertThat(f.get("at")).isNotNull();
        });
        assertThat(s.knowledge.notices).anyMatch(n -> n.contains("no.such-skill") && n.contains("dropped"))
                .anyMatch(n -> n.contains("resilience.timeouts") && n.contains("lacks"));
        assertThat(s.history).anyMatch(h -> KnowledgeFlags.EVENT.equals(h.event) && Integer.valueOf(1).equals(h.detail.get("added")));
        assertThat(questionsFileOrNone()).as("a flag is not a question").isZero();
        // the same flag again is kept once; a file that is not JSON is dropped with a warning
        TextFiles.write(file, "[{ \"skill\": \"integration.carrier-gateway\", \"says\": \"carrier-client 2.x\", "
                + "\"but\": \"the parent manages 3.x\", \"where\": \"pom.xml\" }]");
        new KnowledgeFlags(env.engine).collect(F, "S-2");
        assertThat(env.state().knowledge.flags).hasSize(1);
        TextFiles.write(file, "{ broken");
        assertThat(new KnowledgeFlags(env.engine).collect(F, null).warnings()).singleElement().asString()
                .contains("not valid JSON");
        assertThat(file).doesNotExist();
        assertThat(new KnowledgeFlags(env.engine).collect(F, null).warnings()).as("no file, nothing").isEmpty();
    }

    private int questionsFileOrNone() {
        return Files.isRegularFile(env.engine.paths().questionsJson(F)) ? env.questions().load().questions.size() : 0;
    }

    @Test
    void aGrillerRunReadsItsFlags() throws IOException {
        env.ingest();
        env.inputDone();
        env.setStage(4);
        Answer griller = steps.step(F, "cli", false);
        assertThat(griller.agent.name).isEqualTo("aisdlc:griller");
        TextFiles.write(env.featureDir().resolve("knowledge-flags.json"), "[{ \"skill\": \"integration.carrier-gateway\", "
                + "\"says\": \"one shipment per order\", \"but\": \"the design lists several\", \"where\": \"api-flow\" }]");
        steps.after(F, griller.id, griller.token, "cli", false);
        assertThat(env.featureDir().resolve("knowledge-flags.json")).doesNotExist();
        assertThat(env.state().knowledge.flags).singleElement().satisfies(f -> assertThat(f.get("step"))
                .isEqualTo(griller.id));
        assertThat(new RetroEvidence(env.engine).gather(F).signalKeys()).anyMatch(k -> k.startsWith("flag:"));
    }
}
