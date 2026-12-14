package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import aisdlc.plan.PlanDoc;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * The engine end to end for slice 1b (WP21's proof, spec section 18; A-24): the sample design and contract in a temp
 * repo with a bare {@code origin}, the real stage handlers, fake agents (griller, planner, builder, reviewer) that write
 * what the real ones write through the same commands, and a fake Maven behind the real precheck
 * ({@code StepRegistry.standard(engine).withCheckRunner(new PrecheckCheckRunner(engine, fakeMaven))}). The service, the
 * agents' documents and the fake Maven are in {@link SampleStory} and {@link FakeMaven}, for other packages' tests.
 *
 * <ul>
 *   <li><b>Full mode, stages 0 to 11:</b> stacked branches {@code plan}, {@code p1}, {@code p2} pushed to {@code origin};
 *       every task ticked; the exact trailers; the PR files; the audit reports; the measures.</li>
 *   <li><b>Quick mode</b> with an API change (stage 2 pins, stage 5 patches) and without one: one branch, one PR into
 *       {@code main}.</li>
 *   <li>No brief the engine wrote holds a {@code {{} placeholder.</li>
 * </ul>
 */
class EndToEndSlice1bTest {

    static final String PLAN_BRANCH = SampleStory.PLAN_BRANCH;
    static final String P1 = SampleStory.P1;
    static final String P2 = SampleStory.P2;
    static final String STATUS = SampleStory.STATUS;
    static final String STATUS_TEST = SampleStory.STATUS_TEST;
    static final String SEARCH = SampleStory.SEARCH;

    /** The commands the developer and the fake agents run, as the jar runs them. */
    @Command(name = "aisdlc", subcommands = {aisdlc.questions.cli.QuestionsCommand.class, aisdlc.engine.cli.CheckCommand.class,
        aisdlc.engine.cli.StatusCommand.class, aisdlc.engine.cli.ReviewCommand.class, aisdlc.vcs.cli.PrCommand.class,
        aisdlc.report.cli.ReportCommand.class})
    static class Root {
    }

    @TempDir
    Path tmp;

    TestEnv env;
    Path origin;
    StepEngine steps;
    final List<String> briefs = new ArrayList<>();
    final List<Answer> answers = new ArrayList<>();
    String out;
    String err;
    FakeMaven maven;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp, true); // real time: Surefire reports count only when newer than the run's start
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        // the service: a Spring Boot skeleton with its wrapper, and a bare origin (no network)
        origin = SampleStory.service(env, tmp);
        maven = new FakeMaven(env.root);
        PrecheckCheckRunner precheck = new PrecheckCheckRunner(env.engine, maven);
        ReviewStage review = new ReviewStage(env.engine, (feature, selector, work, step) -> {
            throw new AssertionError("no finding is proven by a test in this story");
        });
        steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(review).withCheckRunner(precheck));
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    // ---- driving ----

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
        answers.add(a);
        if (Answer.AGENT.equals(a.kind) && a.agent != null && a.agent.brief != null) {
            briefs.add(a.agent.brief);
        }
        return a;
    }

    void advance() {
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.ok()).as("advance from " + m.from() + ": " + m.failures()).isTrue();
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

    String message(String rev) {
        return env.git.run("log", "-1", "--format=%B", rev).out().strip();
    }

    String commitWithSubject(String branch, String subject) {
        for (String line : env.git.run("log", "--format=%H %s", branch).out().split("\n")) {
            int sp = line.indexOf(' ');
            if (sp > 0 && line.substring(sp + 1).equals(subject)) {
                return line.substring(0, sp);
            }
        }
        throw new AssertionError("no commit '" + subject + "' on " + branch);
    }

    String remoteTip(String branch) {
        Git.Result r = new Git(origin).exec("rev-parse", "--verify", "-q", "refs/heads/" + branch);
        return r.exitCode() == 0 ? r.out().trim() : null;
    }

    String tip(String branch) {
        return env.git.run("rev-parse", branch).out().trim();
    }

    static String trailers(String agent, String model, String task) {
        return "AI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: " + agent + "\nAI-Model-Configured: " + model
                + "\nAI-Task: " + task + "\nAI-Framework: aisdlc dev";
    }

    /** No brief the engine wrote holds a placeholder (spec section 1; WP22's proof). */
    void assertBriefsComplete(int atLeast) throws IOException {
        assertThat(briefs).hasSizeGreaterThanOrEqualTo(atLeast);
        for (String b : briefs) {
            assertThat(TextFiles.read(env.root.resolve(b))).as(b).doesNotContain("{{");
        }
        try (Stream<Path> s = Files.list(env.root.resolve(".aisdlc/local/briefs"))) {
            for (Path p : s.toList()) {
                assertThat(TextFiles.read(p)).as(p.toString()).doesNotContain("{{");
            }
        }
    }

    // ---- the documents the fake agents write ----

    // ---- full mode ----

    @Test
    void fullModeFromTheSampleDesignToStackedPrsReportsAndMeasures() throws Exception {
        // ---- stage 0: start; the plan branch ----
        env.start();
        assertThat(env.git.currentBranch()).isEqualTo(PLAN_BRANCH);
        assertThat(step().kind).isEqualTo("done");
        advance();

        // ---- stage 1: ingest; stage 2: pin; stage 3: the contract check ----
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

        // ---- stage 4: the fake griller asks one question; the developer answers; round 2 settles it ----
        Answer griller = step();
        assertThat(griller.agent.name).isEqualTo("aisdlc:griller");
        ok("questions", "add", "--question", "Which name does the API use for the order identifier?", "--why",
                "the design and the contract differ", "--recommended", "orderId, as the design says", "--answerer",
                "developer", "--blocking", "false", "--stakes", "medium", "--chunk", "final-api-mapping", "--finding", "F-001");
        Answer ask = after(griller);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.questionId).isEqualTo("GQ-001");
        Thread.sleep(1100); // an answer counts for the next round when it is recorded in a later second
        ok("questions", "answer", "GQ-001", "--accept-recommended");
        Answer round2 = after(ask);
        assertThat(round2.kind).isEqualTo("agent");
        ok("questions", "set-status", "GQ-001", "answered");
        assertThat(after(round2).kind).isEqualTo("done");
        advance();

        // ---- stage 5: clarifications with C1 to C5, and the two design-side patches accepted ----
        Answer clarify = step();
        assertThat(clarify.kind).isEqualTo("agent");
        TextFiles.write(env.featureDir().resolve("clarifications.md"), SampleStory.clarifications(env));
        TextFiles.write(env.featureDir().resolve("deviation-patches.yaml"), DocsFixture.PATCH_C1 + SampleStory.PATCH_C5);
        Answer patch1 = after(clarify);
        assertThat(patch1.ask.type).isEqualTo("patch");
        assertThat(patch1.ask.prompt).contains("D-001");
        Answer patch5 = choose(patch1, "accept");
        assertThat(patch5.ask.prompt).contains("D-005");
        assertThat(choose(patch5, "accept").kind).isEqualTo("done");
        advance();

        // ---- stage 6: the fake planner writes the plan the jar copied from the template ----
        Answer planner = step();
        assertThat(planner.agent.name).isEqualTo("aisdlc:planner");
        assertThat(env.featureDir().resolve("plan.md")).exists();
        TextFiles.write(env.featureDir().resolve("plan.md"), SampleStory.plan(env));
        assertThat(after(planner).kind).isEqualTo("done");
        assertThat(aisdlc.plan.PlanCheck.check(env.root, TestEnv.FEATURE).messages()).isEmpty();
        advance();

        // ---- stage 7: the plan PR ----
        Answer planPr = step();
        assertThat(planPr.human.action).isEqualTo("open-pr");
        assertThat(planPr.human.pr.target).isEqualTo("main");
        ok("pr", "record", "101");
        assertThat(step().kind).isEqualTo("done");
        advance();

        // ---- stage 8, P1: the phase branch, the generated contract-test setup, then the builder's task ----
        Answer build1 = step();
        assertThat(env.git.currentBranch()).isEqualTo(P1);
        assertThat(build1.agent.name).isEqualTo("aisdlc:builder");
        assertThat(build1.agent.work).isEqualTo("P1-T2");
        assertThat(build1.progress.tasksDone).isEqualTo(1);
        assertThat(build1.progress.tasksTotal).isEqualTo(2);
        TextFiles.write(env.root.resolve(STATUS), "package com.example.status;\n\nclass OrderStatusService { }\n");
        TextFiles.write(env.root.resolve(STATUS_TEST), "package com.example.status;\n\nclass OrderStatusContractTest { }\n");
        assertThat(after(build1).kind).isEqualTo("done");
        advance();

        // ---- stage 9, P1: a blocking finding, a fix, a second round that resolves it ----
        Answer reviewer = step();
        assertThat(reviewer.agent.name).isEqualTo("aisdlc:reviewer");
        ok("review", "record", "--severity", "blocking", "--title", "Unknown orders give 500", "--detail",
                "FR-02 asks for 404", "--task", "P1-T2", "--ref", STATUS + ":3", "--against", "FR-01");
        Answer fix = after(reviewer);
        assertThat(fix.agent.work).isEqualTo("P1-review");
        TextFiles.write(env.root.resolve(STATUS), "package com.example.status;\n\nclass OrderStatusService { int notFound; }\n");
        Answer round2Review = after(fix);
        assertThat(round2Review.agent.name).isEqualTo("aisdlc:reviewer");
        ok("review", "record", "--finding", "RF-001", "--status", "resolved", "--note", "404 now");
        assertThat(after(round2Review).kind).isEqualTo("done");
        advance();

        // ---- stage 10, P1: the phase PR into the plan branch ----
        Answer p1Pr = step();
        assertThat(p1Pr.human.pr.branch).isEqualTo(P1);
        assertThat(p1Pr.human.pr.target).isEqualTo(PLAN_BRANCH);
        ok("pr", "record", "102");
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(env.state().phase).isEqualTo(2);

        // ---- stage 8, P2: one red attempt (counted, restored), then green ----
        maven.redNext(1);
        Answer build2 = step();
        assertThat(env.git.currentBranch()).isEqualTo(P2);
        assertThat(build2.agent.work).isEqualTo("P2-T1");
        TextFiles.write(env.root.resolve(SEARCH), "package com.example.search;\n\nclass OrderSearch { broken }\n");
        Answer retry = after(build2);
        assertThat(retry.agent.work).isEqualTo("P2-T1");
        assertThat(retry.agent.attempt).isEqualTo(2);
        assertThat(env.root.resolve(SEARCH)).as("the red attempt is restored").doesNotExist();
        assertThat(TextFiles.read(env.root.resolve(retry.agent.brief))).contains("compile");
        TextFiles.write(env.root.resolve(SEARCH), "package com.example.search;\n\nclass OrderSearch { }\n");
        assertThat(after(retry).kind).isEqualTo("done");
        advance();

        // ---- stage 9, P2: nothing blocking ----
        Answer reviewer2 = step();
        ok("review", "record", "--severity", "non-blocking", "--title", "Name the page size", "--detail", "a constant",
                "--task", "P2-T1", "--ref", SEARCH + ":3", "--against", "P2-T1");
        assertThat(after(reviewer2).kind).isEqualTo("done");
        advance();

        // ---- stage 10, P2; stage 11; complete ----
        Answer p2Pr = step();
        assertThat(p2Pr.human.pr.target).isEqualTo(P1);
        ok("pr", "record", "103");
        assertThat(step().kind).isEqualTo("done");
        advance();
        Answer finish = step();
        assertThat(finish.kind).isEqualTo("done");
        assertThat(finish.message).contains("aisdlc report --measures").contains("Audit summary for order-status")
                .contains("move on to stage 12, the retro");
        advance();

        // ---- stage 12, the retro: no knowledge, so no signal and no model call (slice 2, DD-32) ----
        assertThat(env.state().stage).isEqualTo(12);
        assertThat(env.state().completedAt).as("not complete before the retro is left").isNull();
        Answer retro = step();
        assertThat(retro.kind).isEqualTo("done");
        assertThat(retro.message).contains("Stage 12 (retro): nothing to review").contains("No model was called")
                .contains("to complete the feature");
        advance();
        FeatureState s = env.state();
        assertThat(s.stage).isEqualTo(13);
        assertThat(s.retro).as("no retro run, no retro record").isNull();
        assertThat(s.completedAt).isNotNull();
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).as("no open feature: guards removed").doesNotExist();

        // ---- stacked branches, all pushed ----
        for (String b : List.of(PLAN_BRANCH, P1, P2)) {
            assertThat(remoteTip(b)).as(b + " is pushed").isEqualTo(tip(b));
        }
        assertThat(env.git.exec("merge-base", "--is-ancestor", PLAN_BRANCH, P1).exitCode()).isZero();
        assertThat(env.git.exec("merge-base", "--is-ancestor", P1, P2).exitCode()).isZero();
        assertThat(s.phaseById("P1").base).isEqualTo(PLAN_BRANCH);
        assertThat(s.phaseById("P2").base).isEqualTo(P1);

        // ---- every task ticked, with who finished it ----
        PlanDoc finalPlan = PlanDoc.parse(env.git.run("show", P2 + ":docs/aisdlc/order-status/plan.md").out());
        assertThat(finalPlan.tasks()).allSatisfy(t -> assertThat(t.ticked()).as(t.id()).isTrue());
        assertThat(finalPlan.task("P1-T2").orElseThrow().finishedBy()).isEqualTo("aisdlc:builder");

        // ---- the trailers ----
        String plan = PLAN_BRANCH;
        assertThat(message(commitWithSubject(plan, "order-status: documents"))).isEqualTo("order-status: documents\n\n"
                + "AI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: aisdlc:griller\nAI-Agent: aisdlc:planner\n"
                + "AI-Task: docs\nAI-Framework: aisdlc dev");
        assertThat(message(commitWithSubject(plan, "order-status: audit report plan")))
                .isEqualTo("order-status: audit report plan");
        assertThat(message(commitWithSubject(P1, "P1-T1: contract-test setup (generated)")))
                .isEqualTo("P1-T1: contract-test setup (generated)");
        assertThat(message(commitWithSubject(P1, "P1-T2: Status of a known order"))).isEqualTo(
                "P1-T2: Status of a known order\n\n" + trailers("aisdlc:builder", "claude-sonnet-5.5", "P1-T2"));
        assertThat(message(commitWithSubject(P1, "P1: review fixes, round 1"))).isEqualTo(
                "P1: review fixes, round 1\n\n" + trailers("aisdlc:builder", "claude-sonnet-5.5", "P1-review-1"));
        assertThat(message(commitWithSubject(P2, "P2-T1: Search orders by customer"))).isEqualTo(
                "P2-T1: Search orders by customer\n\n" + trailers("aisdlc:builder", "claude-sonnet-5.5", "P2-T1"));
        assertThat(Trailers.parse(message(commitWithSubject(P1, "order-status: audit report p1")))).isEmpty();

        // ---- the audit reports, one per branch, committed on it ----
        Map<String, String> reports = Map.of(PLAN_BRANCH, "plan", P1, "p1", P2, "p2");
        for (Map.Entry<String, String> e : reports.entrySet()) {
            String text = env.git.run("show", e.getKey() + ":docs/aisdlc/order-status/reports/" + e.getValue() + ".md").out();
            assertThat(text).as(e.getValue()).contains("## 7. Contract deviations").doesNotContain("{{");
        }
        String p1Report = env.git.run("show", P1 + ":docs/aisdlc/order-status/reports/p1.md").out();
        assertThat(p1Report).contains("P1-T2").contains("RF-001").contains("P1-review");

        // ---- the PR records and files ----
        assertThat(s.prs).extracting(p -> p.kind + " " + p.branch + " -> " + p.target + " #" + p.number).containsExactly(
                "plan " + PLAN_BRANCH + " -> main #101", "phase " + P1 + " -> " + PLAN_BRANCH + " #102",
                "phase " + P2 + " -> " + P1 + " #103");
        for (String shortName : List.of("plan", "p1", "p2")) {
            String text = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-" + shortName + ".md"));
            assertThat(text).as(shortName).contains("AI-Assisted: yes").doesNotContain("{{");
        }
        String p2Text = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-p2.md"));
        assertThat(p2Text).startsWith("P2: Search and amounts (order-status)\n")
                .contains("P2-T1: Search orders by customer: aisdlc:builder (claude-sonnet-5.5)")
                .contains("| D-001 | Field orderId; the contract has orderNumber | design | API designers | yes (active) |")
                .contains("| D-002 | Status NEW is in the contract, not in the design | contract | API designers |")
                .contains("| D-003 |").contains("| D-004 | The amount as the contract types it | contract | BA |")
                .contains("| D-005 | customerReference is mandatory | design | API designers | yes (active) |")
                .contains("Target branch: `" + P1 + "`");
        JsonNode effective = Json.readYamlTree(env.root.resolve("docs/aisdlc/contract/orders-api.effective.yaml"));
        assertThat(effective.at("/components/schemas/OrderStatus/required").toString()).contains("orderId")
                .contains("customerReference").doesNotContain("orderNumber");

        // ---- the measures ----
        Path export = env.outside.resolve("measures.json");
        ok("report", "--measures", "--export", export.toString());
        JsonNode m = Json.readTree(export);
        assertThat(m.path("schema").asInt()).isEqualTo(1);
        assertThat(m.path("mode").asText()).isEqualTo("full");
        assertThat(m.path("contractTests").asText()).isEqualTo("on");
        assertThat(m.path("prs").size()).isEqualTo(3);
        assertThat(m.path("leadTime").path("end").isNull()).isFalse();
        JsonNode counts = m.path("counts");
        assertThat(counts.path("attempts").asInt()).isEqualTo(4);
        assertThat(counts.path("failedAttempts").asInt()).isEqualTo(1);
        assertThat(counts.path("reviewRounds").asInt()).isEqualTo(3);
        assertThat(counts.path("questions").asInt()).isEqualTo(1);
        assertThat(counts.path("handTasks").asInt()).isZero();
        List<String> tasks = new ArrayList<>();
        m.path("tasks").forEach(t -> tasks.add(t.path("id").asText()));
        assertThat(tasks).contains("P1-T2", "P2-T1");
        ok("report");
        assertThat(out).contains(PLAN_BRANCH).contains(P1).contains(P2).contains("#103");
        ok("check", "state");
        assertThat(out).contains("passed");

        // ---- the briefs ----
        assertBriefsComplete(9);
        assertThat(answers.stream().filter(a -> Answer.AGENT.equals(a.kind)).map(a -> a.agent.name).distinct()
                .collect(Collectors.toList())).contains("aisdlc:griller", "aisdlc:planner", "aisdlc:builder", "aisdlc:reviewer");
    }

    // ---- quick mode ----

    /** Starts quick mode the way the start skill does (A-7). */
    void startQuick(String description, String apiChange) {
        Path file = env.featureDir().resolve("quick-description.txt");
        TextFiles.write(file, description + "\n");
        new StartService(env.engine).start(TestEnv.FEATURE, "quick", file, apiChange);
    }

    String quickPlan(boolean contract) {
        String setup = contract ? """
                - [ ] P1-T1: Generate the contract-test setup
                  - Kind: contract-setup
                  - Files: pom.xml, src/test/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: none
                """ : "";
        String task = contract ? "P1-T2" : "P1-T1";
        return """
                # Plan: order-status

                ## Approach

                - Option A: change the mapper.
                - Chosen: A, because it is the smallest change.

                ## Phases

                ### P1: The quick change

                """ + setup + """
                - [ ] %s: Make the change
                  - Files: src/main/java/**/status/**, src/test/java/**/status/**
                  - Requirements: QR-01
                  - Relies on: none
                %s  - Tests: OrderStatusContractTest

                ## Deviations

                None.

                ## Risks

                - None known.

                ## Deferred and waived

                None.

                ## Revision log

                None.
                """.formatted(task, contract ? "  - Operations: getOrderStatus\n" : "");
    }

    /** Stages 6 to 11 of quick mode: one phase on the plan branch, one PR into main. */
    void quickFromStage6(boolean contract, int prNumber) throws IOException {
        Answer planner = step();
        assertThat(planner.agent.name).isEqualTo("aisdlc:planner");
        assertThat(TextFiles.read(env.root.resolve(planner.agent.brief))).contains("(mode: quick)");
        TextFiles.write(env.featureDir().resolve("plan.md"), quickPlan(contract));
        assertThat(after(planner).kind).isEqualTo("done");
        advance();
        assertThat(env.state().stage).as("stage 7 is skipped in quick mode").isEqualTo(8);

        Answer build = step();
        assertThat(env.git.currentBranch()).as("one branch in quick mode (DD-24)").isEqualTo(PLAN_BRANCH);
        assertThat(build.agent.work).isEqualTo(contract ? "P1-T2" : "P1-T1");
        TextFiles.write(env.root.resolve(STATUS), "package com.example.status;\n\nclass OrderStatusService { }\n");
        assertThat(after(build).kind).isEqualTo("done");
        advance();
        Answer reviewer = step();
        assertThat(reviewer.agent.name).isEqualTo("aisdlc:reviewer");
        assertThat(after(reviewer).kind).isEqualTo("done");
        advance();

        Answer pr = step();
        assertThat(pr.human.action).isEqualTo("open-pr");
        assertThat(pr.human.pr.branch).isEqualTo(PLAN_BRANCH);
        assertThat(pr.human.pr.target).isEqualTo("main");
        assertThat(pr.human.pr.title).isEqualTo("P1: The quick change (order-status)");
        ok("pr", "record", String.valueOf(prNumber));
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(step().kind).isEqualTo("done");
        advance();
        Answer retro = step(); // stage 12: quick mode has the retro too (slice 2, O-114)
        assertThat(retro.kind).isEqualTo("done");
        assertThat(retro.message).contains("nothing to review");
        advance();

        FeatureState s = env.state();
        assertThat(s.stage).isEqualTo(13);
        assertThat(env.git.branchExists(P1)).as("quick mode makes no phase branch").isFalse();
        assertThat(s.prs).singleElement().satisfies(p -> {
            assertThat(p.kind).isEqualTo("phase");
            assertThat(p.branch).isEqualTo(PLAN_BRANCH);
            assertThat(p.target).isEqualTo("main");
            assertThat(p.number).isEqualTo(prNumber);
        });
        assertThat(remoteTip(PLAN_BRANCH)).isEqualTo(tip(PLAN_BRANCH) );
        String report = env.git.run("show", PLAN_BRANCH + ":docs/aisdlc/order-status/reports/plan.md").out();
        assertThat(report).contains("Make the change").contains("quick");
        String prText = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-plan.md"));
        assertThat(prText).contains("Quick change: ").contains("AI-Assisted: yes").doesNotContain("{{");
        assertThat(PlanDoc.read(env.featureDir().resolve("plan.md")).tasks()).allSatisfy(t -> assertThat(t.ticked()).isTrue());
        ok("report", "--measures", "--json");
        JsonNode m = Json.parse(out);
        assertThat(m.path("mode").asText()).isEqualTo("quick");
        assertThat(m.path("prs").size()).isEqualTo(1);
        List<Integer> skipped = new ArrayList<>();
        m.path("skippedStages").forEach(k -> skipped.add(k.path("stage").asInt()));
        assertThat(skipped).containsAll(List.of(1, 3, 4, 7));
        assertBriefsComplete(3);
    }

    @Test
    void quickModeWithAnApiChangePinsPatchesAndBuildsOnOneBranch() throws IOException {
        startQuick("Return the order identifier as orderId.", "yes");
        assertThat(env.state().skipped).extracting(k -> k.stage).containsExactlyInAnyOrder(1, 3, 4, 7);
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(env.state().stage).isEqualTo(2);
        assertThat(step().kind).isEqualTo("human");
        env.pin();
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(env.state().stage).isEqualTo(5);
        Answer griller = step();
        assertThat(griller.agent.name).isEqualTo("aisdlc:griller");
        assertThat(TextFiles.read(env.root.resolve(griller.agent.brief))).contains("Return the order identifier as orderId.");
        TextFiles.write(env.featureDir().resolve("deviation-patches.yaml"), DocsFixture.PATCH_C1.replace(
                "  - deviation: D-001\n", "  - deviation: D-001\n    title: The order identifier is orderId\n"));
        Answer patch = after(griller);
        assertThat(patch.ask.type).isEqualTo("patch");
        assertThat(choose(patch, "accept").kind).isEqualTo("done");
        advance();
        quickFromStage6(true, 201);
        String prText = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-plan.md"));
        assertThat(prText).contains("order-status/D-001").contains("The order identifier is orderId");
        assertThat(message(commitWithSubject(PLAN_BRANCH, "P1-T1: contract-test setup (generated)")))
                .isEqualTo("P1-T1: contract-test setup (generated)");
        assertThat(message(commitWithSubject(PLAN_BRANCH, "P1-T2: Make the change"))).isEqualTo(
                "P1-T2: Make the change\n\n" + trailers("aisdlc:builder", "claude-sonnet-5.5", "P1-T2"));
    }

    @Test
    void quickModeWithoutAnApiChangeSkipsPinAndPatches() throws IOException {
        startQuick("Log the order lookups.", "no");
        assertThat(env.state().skipped).extracting(k -> k.stage).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 7);
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(env.state().stage).isEqualTo(6);
        quickFromStage6(false, 301);
        assertThat(message(commitWithSubject(PLAN_BRANCH, "P1-T1: Make the change"))).isEqualTo(
                "P1-T1: Make the change\n\n" + trailers("aisdlc:builder", "claude-sonnet-5.5", "P1-T1"));
        assertThat(env.root.resolve("docs/aisdlc/contract/deviations.yaml")).doesNotExist();
    }
}
