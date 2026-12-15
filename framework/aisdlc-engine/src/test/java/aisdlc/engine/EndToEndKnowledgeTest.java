package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanCheck;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * The knowledge story (slice 2, step 3, DD-28; spec 8.3): the sample feature with a team kit that holds the five sample
 * microskills, from stage 0 through the review of both phases, their PRs, and the retro (stage 12) to completion, with
 * fake agents.
 *
 * <ul>
 *   <li>Layer 1: the sample design names the Carrier Gateway, so {@code integration.carrier-gateway} matches, with
 *       {@code security.token-service} and {@code resilience.timeouts} through {@code requires}. The feature has no note
 *       and no technical document, yet it gets a technical run: the skills' questions are work for the track.</li>
 *   <li>The record: {@code ## Knowledge applied} copied from the brief; a skill left out only warns.</li>
 *   <li>Layer 2: the planner's {@code Uses}; {@code check plan}'s three warnings, which never fail it.</li>
 *   <li>The build brief from the jar's own result (rule + {@code Uses} + requires, less waivers), with {@code Must},
 *       {@code How}, the reference files and the kit-commit line; a read through {@code knowledge show}, logged.</li>
 *   <li>Layer 4: a task whose brief carried no skill adds a {@code *Controller.java}: a gap, named in the next answer.</li>
 *   <li>Review: {@code Must} and {@code Check}, "changed since the build" after the kit changed, a finding with
 *       {@code --rule}, the fix brief with {@code Must} and {@code How}, the human-only waiver refused while a step
 *       runs, then a waiver of the rule that closes the finding (D-073).</li>
 *   <li>The audit reports and the PR descriptions list the skills per task, the waivers, the gaps and the commits.</li>
 * </ul>
 */
class EndToEndKnowledgeTest {

    static final String PLAN_BRANCH = SampleStory.PLAN_BRANCH;
    static final String P1 = SampleStory.P1;
    static final String STATUS = SampleStory.STATUS;
    static final String STATUS_TEST = SampleStory.STATUS_TEST;
    static final String CONTROLLER = "src/main/java/com/example/search/OrderSearchController.java";

    /** The commands the developer and the fake agents run, as the jar runs them. */
    @Command(name = "aisdlc", subcommands = {aisdlc.questions.cli.QuestionsCommand.class, aisdlc.engine.cli.CheckCommand.class,
        aisdlc.engine.cli.StatusCommand.class, aisdlc.engine.cli.ReviewCommand.class, aisdlc.vcs.cli.PrCommand.class,
        aisdlc.engine.cli.KnowledgeCommand.class, aisdlc.engine.cli.RetroCommand.class,
        aisdlc.report.cli.ReportCommand.class})
    static class Root {
    }

    @TempDir
    Path tmp;

    TestEnv env;
    Path team;
    StepEngine steps;
    HumanActions actions;
    final List<String> briefs = new ArrayList<>();
    String out;
    String err;

    @BeforeEach
    void setUp() throws IOException {
        team = TestEnv.teamKitWithSamples(tmp);
        env = new TestEnv(tmp, true, team); // real time: Surefire reports count only when newer than the run's start
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        System.setProperty("AISDLC_TEAM_DIR", team.toString()); // the commands find the same team kit
        System.setProperty("AISDLC_USER_HOME", tmp.resolve("user-home").toString());
        SampleStory.service(env, tmp);
        FakeMaven maven = new FakeMaven(env.root);
        ReviewStage review = new ReviewStage(env.engine, (feature, selector, work, step) -> {
            throw new AssertionError("no finding is proven by a test in this story");
        });
        StepRegistry registry = StepRegistry.standard(env.engine).with(review)
                .withCheckRunner(new PrecheckCheckRunner(env.engine, maven));
        steps = new StepEngine(env.engine, registry);
        actions = new HumanActions(registry, maven);
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
        System.clearProperty("AISDLC_TEAM_DIR");
        System.clearProperty("AISDLC_USER_HOME");
    }

    Answer step() {
        return keep(steps.step(TestEnv.FEATURE, "cli", false));
    }

    Answer after(Answer a) {
        return keep(steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false));
    }

    Answer choose(Answer a, String choice) {
        return keep(steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false, choice, null));
    }

    private Answer keep(Answer a) {
        if (Answer.AGENT.equals(a.kind) && a.agent != null && a.agent.brief != null) {
            briefs.add(a.agent.brief);
        }
        return a;
    }

    Lifecycle.Moved advance() {
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.ok()).as("advance from " + m.from() + ": " + m.failures()).isTrue();
        return m;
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

    void ok(String... args) {
        assertThat(cmd(args)).as(String.join(" ", args) + ": " + out + err).isZero();
    }

    String brief(Answer a) {
        return TextFiles.normalizeNewlines(TextFiles.read(env.root.resolve(a.agent.brief)));
    }

    static final String KIT_LINE = "- team at no commit\n";

    /** The record: C1 to C5, a TR whose source is a skill, and (when asked) the lines the brief gave. */
    String record(String knowledgeApplied) throws IOException {
        return SampleStory.clarifications(env) + """

                ## Technical requirements

                ### TR-01: The client gets its tokens from the token service
                - Statement: Each call to the Carrier Gateway sends a token from the token service, reused until it expires.
                - Source: skill security.token-service
                - Status: agreed
                """ + knowledgeApplied;
    }

    /** The plan: P1-T2 covers TR-01, names an operation and has its Uses; P2-T1 has no skill at all. */
    String plan(String reqs) throws IOException {
        return SampleStory.plan(env)
                .replace("  - Requirements: " + reqs + "\n", "  - Requirements: " + reqs + ", TR-01\n")
                .replace("  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered\n",
                        "  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered\n"
                        + "  - Uses: concurrency.parallel-calls (the carrier and payment calls run side by side), "
                        + "integration.carrier-gateway (the status reads the shipments), knowledge.not-there (a typo)\n");
    }

    @Test
    void theKnowledgeReachesTheGrillingThePlanTheBuildTheReviewAndThePrs() throws Exception {
        // ---- stages 0 to 3 ----
        env.start();
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(step().human.action).isEqualTo("gather-inputs");
        env.ingest();
        env.inputDone();
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(step().kind).isEqualTo("human");
        env.pin();
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(env.state().knowledge).as("nothing is matched before the first grilling round").isNull();

        // ---- stage 4: the feature's matches, then a functional and a technical run ----
        Answer functional = step();
        FeatureState.Knowledge k = env.state().knowledge;
        assertThat(k.applied).extracting(a -> a.id + " " + a.matchedBy).containsExactly(
                "integration.carrier-gateway alias", "security.token-service requires", "resilience.timeouts requires");
        assertThat(k.applied.get(0).where).contains("design chunk").contains("carrier");
        assertThat(k.applied.get(1).where).isEqualTo("required by integration.carrier-gateway");
        assertThat(k.applied).allSatisfy(a -> assertThat(a.sha256).hasSize(64));
        assertThat(functional.message).contains("functional run");
        assertThat(brief(functional)).doesNotContain("Must").doesNotContain("team at");
        Answer technical = after(functional);
        assertThat(technical.message).as("a matched skill is a technical source (DD-27)").contains("technical run");
        String tb = brief(technical);
        assertThat(tb).contains("### integration.carrier-gateway (team)")
                .contains("An order can have several shipments.")                      // carrier-gateway's Questions
                .contains("### security.token-service (team)").contains("token service is down")
                .contains("### resilience.timeouts (team)").contains("time budget of the whole request")
                .doesNotContain("## Must").doesNotContain("M1.").endsWith(KIT_LINE);
        assertThat(after(technical).kind).isEqualTo("done");
        advance();

        // ---- stage 5: the record lists the matches; one left out only warns ----
        Answer clarify = step();
        String cb = brief(clarify);
        assertThat(cb).contains("`## Knowledge applied`: one line for each skill the jar matched")
                .contains("- integration.carrier-gateway (team): alias \"")
                .contains("- security.token-service (team): required by integration.carrier-gateway")
                .contains("Technical requirements").endsWith(KIT_LINE);
        String copy = TextFiles.read(env.featureDir().resolve("clarifications.md"));
        assertThat(copy).contains("## Technical requirements").contains("## Knowledge applied");
        String lines = "\n## Knowledge applied\n\n- " + KnowledgeLayers.appliedLine(k.applied.get(0)) + "\n- "
                + KnowledgeLayers.appliedLine(k.applied.get(1)) + "\n";   // resilience.timeouts left out
        TextFiles.write(env.featureDir().resolve("clarifications.md"), record(lines));
        TextFiles.write(env.featureDir().resolve("deviation-patches.yaml"), DocsFixture.PATCH_C1 + SampleStory.PATCH_C5);
        Answer patch1 = after(clarify);
        assertThat(patch1.ask.type).isEqualTo("patch");
        Answer patch5 = choose(patch1, "accept");
        Answer clarified = choose(patch5, "accept");
        assertThat(clarified.kind).isEqualTo("done");
        assertThat(clarified.message).contains("Warning: skill resilience.timeouts matched the feature but is not listed");
        assertThat(cmd("check", "clarifications")).as("it only warns, in the command too (D-084)").isZero();
        assertThat(out).contains("check clarifications: passed").contains("warning: skill resilience.timeouts matched the feature");
        Lifecycle.Moved moved = advance();
        assertThat(moved.overridden()).as("a warning needs no override").isFalse();
        assertThat(moved.warnings()).singleElement().asString().contains("resilience.timeouts");

        // ---- stage 6: the planner gets Knowledge applied and the cards; check plan warns ----
        Answer planner = step();
        String pb = brief(planner);
        assertThat(pb).contains("The knowledge applied to the feature")
                .contains("integration.carrier-gateway (team): Call the Carrier Gateway")
                .contains("Use when: The work calls the Carrier Gateway")
                .contains("Requires: security.token-service, resilience.timeouts")
                .contains("`Uses: <id> (<reason>)`").contains("aisdlc knowledge find").endsWith(KIT_LINE);
        String reqs = String.join(", ", Support.requirementIds(env));
        TextFiles.write(env.featureDir().resolve("plan.md"), plan(reqs));
        Answer planned = after(planner);
        assertThat(planned.kind).as("warnings never fail the check, never retry the planner").isEqualTo("done");
        assertThat(planned.message).contains("It warns (3)");
        assertThat(env.state().plan.attempts).isEqualTo(1);
        ok("check", "plan");
        assertThat(out).contains("check plan: passed").contains("3 warning(s)")
                .contains("[uses-missing-match] task P1-T2 matches security.token-service")
                .contains("[uses-missing-match] task P1-T2 matches security.endpoint-auth")
                .contains("[uses-unknown] task P1-T2 uses knowledge.not-there");
        FeatureState.TaskKnowledge t2 = env.state().knowledge.tasks.get("P1-T2");
        assertThat(t2.brief).extracting(b -> b.id + " " + b.origin).containsExactly("security.token-service rule",
                "security.endpoint-auth rule", "concurrency.parallel-calls planner", "resilience.timeouts requires",
                "integration.carrier-gateway planner"); // each skill, then what it requires, depth first
        assertThat(t2.rules).extracting(m -> m.matchedBy).containsExactly("tr", "operations");
        assertThat(env.state().knowledge.tasks.get("P2-T1")).as("a task with no skill has no entry").isNull();
        Lifecycle.Moved planMoved = advance();
        assertThat(planMoved.warnings()).hasSize(3);

        // ---- the developer waives one rule for P1-T2 (human-only) ----
        ok("knowledge", "waive", "security.endpoint-auth", "--task", "P1-T2", "--rule", "M6", "--reason",
                "the gateway keeps the session");
        assertThat(out).contains("Waived rule M6 of security.endpoint-auth for task P1-T2");

        // ---- stage 7: the plan PR lists each task's skills ----
        Answer planPr = step();
        assertThat(planPr.human.action).isEqualTo("open-pr");
        String planReport = TextFiles.read(env.featureDir().resolve("reports/plan.md"));
        assertThat(planReport).contains("## 11. Knowledge").contains("will carry")
                .contains("| P1-T2 | security.endpoint-auth | team | rule: the task names operations (getOrderStatus) | no commit |")
                .contains("| P1-T2 | concurrency.parallel-calls | team | planner (Uses) | no commit |")
                .contains("| P1-T2 | resilience.timeouts | team | requires | no commit |")
                .contains("| security.endpoint-auth | P1-T2 | M6 | the gateway keeps the session |");
        String planPrText = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-plan.md"));
        assertThat(planPrText).contains("## Knowledge").contains("P1-T2: security.token-service (team, rule)")
                .contains("security.endpoint-auth M6 for P1-T2: the gateway keeps the session").contains("team at no commit");
        ok("pr", "record", "101");
        assertThat(step().kind).isEqualTo("done");
        advance();

        // ---- stage 8, P1: the build brief from the jar's own result ----
        Answer build1 = step();
        assertThat(build1.agent.work).isEqualTo("P1-T2");
        String bb = brief(build1);
        assertThat(bb).contains("The microskills of this task.")
                .contains("### security.endpoint-auth (team; rule: the task names operations (getOrderStatus))")
                .contains("### security.token-service (team; rule: TR-01 (Source: skill security.token-service))")
                .contains("### concurrency.parallel-calls (team; the plan's Uses)")
                .contains("### integration.carrier-gateway (team; the plan's Uses)")
                .contains("### resilience.timeouts (team; required by another skill of this task)")
                .contains("#### Must\n\nM1. The API validates each bearer token's signature")
                .contains("#### How\n\n- **Library:** Spring Security's resource server")
                .contains("(read one with `aisdlc knowledge show security.endpoint-auth --ref <file>`): "
                        + "`security-config-example.md`")
                .contains("Waived for this task by the developer, so you need not follow them: M6 (the gateway keeps the "
                        + "session).")
                .doesNotContain("#### Check").doesNotContain("#### Questions").endsWith(KIT_LINE);
        // the builder reads a section and a reference file; both are logged with the step
        ok("knowledge", "show", "security.endpoint-auth", "--section", "how");
        assertThat(out).startsWith("## How").contains("SecurityFilterChain");
        ok("knowledge", "show", "security.endpoint-auth", "--ref", "security-config-example.md");
        ok("knowledge", "find", "parallel", "calls");
        assertThat(out).contains("concurrency.parallel-calls (team)");
        List<KnowledgeReads.Read> reads = new KnowledgeReads(env.engine).read(TestEnv.FEATURE);
        assertThat(reads).extracting(r -> r.kind() + " " + r.id() + " " + r.section() + " " + r.ref() + " " + r.step())
                .containsExactly("show security.endpoint-auth how null " + build1.id,
                        "show security.endpoint-auth null security-config-example.md " + build1.id,
                        "find null null null " + build1.id);
        assertThat(reads.get(2).words()).isEqualTo("parallel calls");
        assertThat(reads.get(2).hits()).isEqualTo(1);
        TextFiles.write(env.root.resolve(STATUS), "package com.example.status;\n\nclass OrderStatusService { }\n");
        TextFiles.write(env.root.resolve(STATUS_TEST), "package com.example.status;\n\nclass OrderStatusContractTest { }\n");
        Answer built = after(build1);
        assertThat(built.kind).isEqualTo("done");
        assertThat(env.state().knowledge.gaps).as("the brief carried endpoint-auth").isEmpty();
        advance();

        // ---- the team changes a skill between the build and the review (T-12) ----
        Path skill = team.resolve("knowledge/security-endpoint-auth/SKILL.md");
        TextFiles.write(skill, TextFiles.read(skill).replace("M6. Create no HTTP session", "M6. Create no HTTP session at all"));

        // ---- stage 9, P1: Must and Check, changed since the build, a breach with --rule ----
        Answer reviewer = step();
        String rb = brief(reviewer);
        assertThat(rb).contains("The microskills of this phase").contains("--rule <id>:<Mn>")
                .contains("### security.endpoint-auth (team; used by P1-T2)")
                .contains("Changed since the build: the skill's text changed after its tasks were built.")
                .contains("#### Must").contains("#### Check\n\nM1: The configuration sets the issuer URI")
                .contains("Waived by the developer, so record no finding on them: M6 (the gateway keeps the session) in P1-T2.")
                .contains("The knowledge the builders read while they built this phase:")
                .contains("P1-T2: knowledge show security.endpoint-auth --section how")
                .doesNotContain("#### How").endsWith(KIT_LINE);
        assertThat(env.state().knowledge.reviews.get("P1").changed).containsExactly("security.endpoint-auth");
        ok("review", "record", "--severity", "blocking", "--title", "Every request is open", "--detail",
                "the filter chain ends with permitAll", "--task", "P1-T2", "--ref", STATUS + ":3", "--rule",
                "security.endpoint-auth:M2");
        assertThat(out).contains("rule security.endpoint-auth:M2").doesNotContain("Warning");
        ok("review", "record", "--severity", "non-blocking", "--title", "No timeout log", "--detail", "no log line",
                "--task", "P1-T2", "--ref", STATUS + ":3", "--rule", "resilience.timeouts:M42");
        assertThat(out).contains("Warning: resilience.timeouts has no rule M42");
        // human-only: refused while the reviewer's step runs, through the button and the command
        assertExit(3, () -> actions.knowledgeWaive(TestEnv.FEATURE, "security.endpoint-auth", "x", "P1-T2", "M2"));
        assertThat(cmd("knowledge", "waive", "security.endpoint-auth", "--task", "P1-T2", "--rule", "M2", "--reason", "x"))
                .isEqualTo(3);
        Answer fix = after(reviewer);
        assertThat(fix.agent.work).isEqualTo("P1-review");
        assertThat(brief(fix)).contains("The microskills the findings cite.")
                .contains("### security.endpoint-auth (team; cited by RF-001 (security.endpoint-auth:M2))")
                .contains("#### Must").contains("#### How").doesNotContain("#### Check").endsWith(KIT_LINE);
        // the developer decides the rule is wrong for this task: ends the fix run, then waives the rule
        actions.abandon(TestEnv.FEATURE, false);
        String waived = actions.knowledgeWaive(TestEnv.FEATURE, "security.endpoint-auth", "the gateway guards this API",
                "P1-T2", "M2");
        assertThat(waived).contains("Closed the review finding(s) that cite it: RF-001");
        ReviewFindings f1 = ReviewFindings.read(env.engine.paths(), TestEnv.FEATURE, "P1");
        assertThat(f1.find("RF-001").status).isEqualTo(ReviewFindings.RESOLVED);
        assertThat(f1.find("RF-001").history).last().satisfies(e -> assertThat(e.by).isEqualTo("developer"));
        assertThat(f1.find("RF-002").rule).isEqualTo("resilience.timeouts:M42");
        assertThat(step().kind).as("the waiver closed the only blocking finding").isEqualTo("done");
        advance();

        // ---- stage 10, P1: the audit report and the PR text ----
        Answer p1Pr = step();
        assertThat(p1Pr.human.action).isEqualTo("open-pr");
        String p1Report = env.git.run("show", P1 + ":docs/aisdlc/order-status/reports/p1.md").out();
        assertThat(p1Report).contains("## 11. Knowledge").contains("carried")
                .contains("| P1-T2 | concurrency.parallel-calls | team | planner (Uses) | no commit |")
                .contains("| security.endpoint-auth | P1-T2 | M2 | the gateway guards this API |")
                .contains("Changed since the build (the review checked the new text): security.endpoint-auth.")
                .contains("| team | no commit | no commit |");
        String p1Text = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-p1.md"));
        assertThat(p1Text).contains("## Knowledge").contains("P1-T2: security.token-service (team, rule), "
                + "security.endpoint-auth (team, rule), concurrency.parallel-calls (team, planner)")
                .contains("security.endpoint-auth M2 for P1-T2: the gateway guards this API").contains("team at no commit");
        ok("pr", "record", "102");
        assertThat(step().kind).isEqualTo("done");
        advance();

        // ---- stage 8, P2: a task whose brief carries no skill adds a controller: a knowledge gap ----
        Answer build2 = step();
        assertThat(build2.agent.work).isEqualTo("P2-T1");
        assertThat(brief(build2)).doesNotContain("The microskills of this task").doesNotContain("team at");
        TextFiles.write(env.root.resolve(SampleStory.SEARCH), "package com.example.search;\n\nclass OrderSearch { }\n");
        TextFiles.write(env.root.resolve(CONTROLLER), "package com.example.search;\n\n@RestController\n"
                + "class OrderSearchController { }\n");
        Answer built2 = after(build2);
        assertThat(built2.kind).isEqualTo("done");
        assertThat(built2.message).contains("Knowledge gap in P2-T1: security.endpoint-auth (team) matches the task's diff "
                + "(files **/*Controller.java matched " + CONTROLLER + ")");
        assertThat(env.state().knowledge.gaps).singleElement().satisfies(g -> {
            assertThat(g.task).isEqualTo("P2-T1");
            assertThat(g.id).isEqualTo("security.endpoint-auth");
            assertThat(g.matchedBy).isEqualTo("files");
        });
        assertThat(env.state().knowledge.notices).as("a notice is shown once").isEmpty();
        ok("status");
        assertThat(out).contains("Knowledge gap in P2-T1: security.endpoint-auth");
        advance();

        // ---- stage 9, P2: the gap's Must and Check reach the reviewer ----
        Answer reviewer2 = step();
        assertThat(brief(reviewer2)).contains("### security.endpoint-auth (team; knowledge gap in P2-T1: files")
                .contains("#### Must").contains("#### Check").doesNotContain("Changed since the build").endsWith(KIT_LINE);
        assertThat(after(reviewer2).kind).isEqualTo("done");
        advance();
        Answer p2Pr = step();
        assertThat(p2Pr.human.action).isEqualTo("open-pr");
        String p2Text = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-p2.md"));
        assertThat(p2Text).contains("Knowledge gaps:").contains("P2-T1: security.endpoint-auth (team), files");
        String p2Report = env.git.run("show", SampleStory.P2 + ":docs/aisdlc/order-status/reports/p2.md").out();
        assertThat(p2Report).contains("### Knowledge gaps").contains("| P2-T1 | security.endpoint-auth | team | files");
        ok("pr", "record", "103");
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(step().message).contains("move on to stage 12, the retro");
        advance();

        // ---- stage 12, the retro (slice 2, step 5, DD-32): the waivers, the gap and the rule findings are signals ----
        Answer retro = step();
        assertThat(retro.kind).isEqualTo("agent");
        assertThat(retro.agent.name).isEqualTo("aisdlc:retro");
        assertThat(retro.stage).isEqualTo(12);
        RetroEvidence.Gathered g = new RetroEvidence(env.engine).gather(TestEnv.FEATURE);
        assertThat(g.signalKeys()).containsExactly("gap:P2-T1:security.endpoint-auth",
                "waiver:security.endpoint-auth:P1-T2:M6", "waiver:security.endpoint-auth:P1-T2:M2", "finding:RF-001",
                "finding:RF-002");
        assertThat(retro.message).contains("5 new signals of 5");
        assertThat(brief(retro)).contains("the gateway guards this API").contains("Every request is open")
                .contains("### security.endpoint-auth (source team, owner tech-lead)")
                .contains("### resilience.timeouts (source team, owner tech-lead)").endsWith(KIT_LINE);
        // the retro's own reads are not evidence
        ok("knowledge", "find", "no", "such", "skill");
        ok("knowledge", "show", "security.endpoint-auth", "--section", "check");
        assertThat(new RetroEvidence(env.engine).gather(TestEnv.FEATURE).signalKeys()).hasSize(5);
        TextFiles.write(env.featureDir().resolve("retro-suggestions.json"), """
                [{ "skill": "security.endpoint-auth", "kind": "rule-wrong", "evidence": ["waiver:security.endpoint-auth:P1-T2:M2", "finding:RF-001"],
                   "proposed": "M2. An API behind the gateway may leave the scope check to the gateway.", "confidence": "medium" }]
                """);
        ok("retro", "suggest", "--from", "docs/aisdlc/order-status/retro-suggestions.json");
        assertThat(out).contains("Recorded 1 suggestion for order-status");
        Answer retroDone = after(retro);
        assertThat(retroDone.kind).isEqualTo("done");
        assertThat(retroDone.message).contains("the retro has reviewed each signal").contains("to complete the feature");
        String report = TextFiles.read(env.root.resolve(".aisdlc/local/retro/order-status.md"));
        assertThat(report).contains("### RS-1: security.endpoint-auth (rule-wrong)").contains("- Source: team (owner: tech-lead)");
        Lifecycle.Moved complete = advance();
        assertThat(complete.complete()).isTrue();
        assertThat(env.state().stage).isEqualTo(13);
        ok("retro");
        assertThat(out).contains("Nothing new to review");
        ok("report", "--measures", "--json");
        assertThat(Json.parse(out).path("retro").path("suggestions").asInt()).isEqualTo(1);

        // ---- the matches, the state and the briefs ----
        ok("knowledge", "matches", "--json");
        JsonNode m = Json.parse(out);
        assertThat(m.path("applied").size()).isEqualTo(3);
        assertThat(m.path("waivers").size()).isEqualTo(2);
        assertThat(m.path("gaps").size()).isEqualTo(1);
        JsonNode raw = Json.readTree(env.root.resolve(".aisdlc/local/order-status.json")).path("knowledge");
        assertThat(raw.path("applied").get(0).path("matchedBy").asText()).isEqualTo("alias");
        assertThat(raw.path("waivers").get(1).path("rule").asText()).isEqualTo("M2");
        assertThat(raw.path("gaps").get(0).path("task").asText()).isEqualTo("P2-T1");
        assertThat(raw.path("tasks").path("P1-T2").path("brief").get(0).path("origin").asText()).isEqualTo("rule");
        assertThat(raw.has("flags")).isTrue();
        try (Stream<Path> s = Files.list(env.root.resolve(".aisdlc/local/briefs"))) {
            for (Path p : s.toList()) {
                assertThat(TextFiles.read(p)).as(p.toString()).doesNotContain("{{");
            }
        }
        assertThat(PlanCheck.WARNING_CODES).containsExactly("uses-missing-match", "uses-unknown", "applied-unused");
    }
}
