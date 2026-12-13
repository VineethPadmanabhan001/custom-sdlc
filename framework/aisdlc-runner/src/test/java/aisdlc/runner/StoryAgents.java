package aisdlc.runner;

import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.Answer;
import aisdlc.engine.DocsFixture;
import aisdlc.engine.HandOff;
import aisdlc.engine.OpenStepView;
import aisdlc.engine.SampleStory;
import aisdlc.engine.TestEnv;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;

/**
 * The fake agents of the sample story (1b's {@code EndToEndSlice1bTest}, on {@link SampleStory}'s service), for any test
 * that drives the stage runner, or the CLI's way, without a model (slice 1c, 13.1 to 13.3). They act on the workspace
 * through the same jar services an agent's commands use, so both front ends get the same files from them:
 *
 * <ul>
 *   <li><b>griller</b>, stage 4: round 1 adds GQ-001 (chunk {@code final-api-mapping}, finding F-001), the question of
 *       1b's story; a later round marks each answered question {@code answered}. Stage 5: full mode writes
 *       {@code clarifications.md} (C1 to C5) and the patches of D-001 and D-005; quick mode the patch of D-001.</li>
 *   <li><b>planner</b>: full mode, {@link SampleStory#plan}; quick mode, the one-phase plan of 1b's quick story (with the
 *       contract-test setup when stage 2 ran).</li>
 *   <li><b>builder</b>: P1 work writes the status service and its contract test; P2 work the search.</li>
 *   <li><b>reviewer</b>: records nothing, so each review round passes.</li>
 * </ul>
 *
 * <p>{@link #act} does the work alone (the CLI's way, WP40's {@code FrontEndParityTest}). {@link #script} wraps it in a
 * {@link FakeCopilotEngine.Script}: it reads the brief, runs the work as a tool call through the session's tool gate
 * (a denied call fails the turn), and reports usage on the session's model, so the runner reports
 * {@code AI-Model-Reported}. {@link #register} gives every agent of the story that script.
 *
 * <pre>
 * FakeCopilotEngine copilot = StoryAgents.register(new FakeCopilotEngine(env.clock), env);
 * StageRunner runner = new StageRunner(registry, () -&gt; copilot, permissions, asks, events, settings);
 * </pre>
 */
public final class StoryAgents {

    /** The tier model of the story's agents (D-058). */
    public static final String MODEL = "claude-sonnet-5.5";
    /** The agents the story's stages name. */
    public static final List<String> NAMES = List.of("aisdlc:griller", "aisdlc:planner", "aisdlc:builder",
            "aisdlc:builder-opus", "aisdlc:reviewer");
    /** The question round 1 adds. */
    public static final String QUESTION = "Which name does the API use for the order identifier?";

    private StoryAgents() {
    }

    /** Registers {@link #script} under every name of {@link #NAMES}; returns the engine. */
    public static FakeCopilotEngine register(FakeCopilotEngine fake, TestEnv env) {
        for (String name : NAMES) {
            fake.agent(name, script(env));
        }
        return fake;
    }

    /**
     * The fake agent as the fake engine plays it: it reads the brief named in the hand-off prompt, does
     * {@link #act}'s work as one tool call through the tool gate, reports its usage, and says it is done. The builder
     * also runs {@code aisdlc test} with partial output, and a subagent with its own usage.
     */
    public static FakeCopilotEngine.Script script(TestEnv env) {
        return turn -> {
            String brief = HandOff.briefOf(turn.prompt());
            if (brief == null) {
                throw new IllegalStateException("not a hand-off prompt: " + turn.prompt());
            }
            Answer step = openStep(env);
            String role = role(step);
            String model = turn.spec().model() != null ? turn.spec().model() : MODEL;
            turn.message("Reading the brief.");
            turn.tool("view").arg("path", env.root.resolve(brief).toString()).result("the brief").run();
            if ("builder".equals(role)) {
                String sub = turn.subagent("explore", model);
                turn.tool("view").parent(sub).arg("path", env.root.resolve("pom.xml").toString()).result("pom").run();
                turn.usage(sub, model, 300, 40, 100, 0, 0, 0.0);
                turn.subagentDone(sub);
            }
            FakeCopilotEngine.ToolOutcome done = action(turn, env, step, role).does(() -> act(env, step)).run();
            if (done.denied()) {
                throw new IllegalStateException("the guard denied the " + role + "'s work: " + done.decision().reason());
            }
            if ("builder".equals(role)) {
                turn.tool("powershell").arg("command", "aisdlc test").output("[INFO] Tests run: 4, Failures: 0",
                        "[INFO] BUILD SUCCESS").result("green").run();
            }
            turn.usage(null, model, 1200, 300, 800, 0, 50, 1.0);
            turn.message("Done: the " + role + "'s work for step " + step.id + ".");
        };
    }

    /**
     * What the agent of the step does in the story, on the workspace, with no session: the CLI's way of 1b's tests.
     *
     * @param step the open agent step (its stage, agent and work)
     */
    public static void act(TestEnv env, Answer step) {
        try {
            FeatureState s = env.state();
            switch (role(step)) {
                case "griller" -> {
                    if (step.stage != null && step.stage == 5) {
                        clarify(env, s);
                    } else {
                        grill(env);
                    }
                }
                case "planner" -> TextFiles.write(env.featureDir().resolve("plan.md"),
                        FeatureState.MODE_QUICK.equals(s.mode) ? quickPlan(!skipped(s, 2)) : SampleStory.plan(env));
                case "builder" -> build(env, step.agent == null ? null : step.agent.work);
                default -> {
                    // the reviewer records nothing: each round passes
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The open step of the story's feature, as the engine shows it (no token). */
    public static Answer openStep(TestEnv env) {
        FeatureState s = env.state();
        if (s.openStep == null) {
            throw new IllegalStateException("no step is open for " + TestEnv.FEATURE);
        }
        return OpenStepView.of(s.openStep).answer();
    }

    /** {@code griller}, {@code planner}, {@code builder} or {@code reviewer}, from the agent's name. */
    public static String role(Answer step) {
        String name = step.agent == null || step.agent.name == null ? "" : step.agent.name;
        String plain = name.substring(name.indexOf(':') + 1);
        if (plain.startsWith("builder")) {
            return "builder";
        }
        return plain;
    }

    // ---- the work ----

    private static FakeCopilotEngine.Tool action(FakeCopilotEngine.Turn turn, TestEnv env, Answer step, String role) {
        return switch (role) {
            case "griller" -> step.stage != null && step.stage == 5
                    ? turn.tool("edit").arg("path", env.featureDir().resolve("deviation-patches.yaml").toString())
                    : turn.tool("powershell").arg("command", "aisdlc questions add --from new-questions.json");
            case "planner" -> turn.tool("edit").arg("path", env.featureDir().resolve("plan.md").toString());
            case "builder" -> turn.tool("edit").arg("path", env.root.resolve(work(step).startsWith("P2")
                    ? SampleStory.SEARCH : SampleStory.STATUS).toString());
            default -> turn.tool("powershell").arg("command", "aisdlc status");
        };
    }

    private static void grill(TestEnv env) {
        QuestionService q = env.questions();
        List<Question> all = q.all();
        if (all.isEmpty()) {
            q.add(List.of(new NewQuestion(QUESTION, "the design and the contract differ", "orderId, as the design says",
                    "developer", false, "medium", List.of("final-api-mapping"), List.of("F-001"))));
            return;
        }
        for (Question x : all) {
            if (x.answer != null && Question.OPEN.equals(x.status)) {
                q.setStatus(x.id, Question.ANSWERED, null);
            }
        }
    }

    private static void clarify(TestEnv env, FeatureState s) throws IOException {
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            TextFiles.write(env.featureDir().resolve("deviation-patches.yaml"), DocsFixture.PATCH_C1.replace(
                    "  - deviation: D-001\n", "  - deviation: D-001\n    title: The order identifier is orderId\n"));
            return;
        }
        TextFiles.write(env.featureDir().resolve("clarifications.md"), SampleStory.clarifications(env));
        TextFiles.write(env.featureDir().resolve("deviation-patches.yaml"), DocsFixture.PATCH_C1 + SampleStory.PATCH_C5);
    }

    private static void build(TestEnv env, String work) {
        if (work == null) {
            return;
        }
        if (work.startsWith("P2")) {
            TextFiles.write(env.root.resolve(SampleStory.SEARCH), "package com.example.search;\n\nclass OrderSearch { }\n");
            return;
        }
        Path status = env.root.resolve(SampleStory.STATUS);
        TextFiles.write(status, "package com.example.status;\n\nclass OrderStatusService { }\n");
        TextFiles.write(env.root.resolve(SampleStory.STATUS_TEST),
                "package com.example.status;\n\nclass OrderStatusContractTest { }\n");
    }

    private static String work(Answer step) {
        return step.agent == null || step.agent.work == null ? "" : step.agent.work;
    }

    private static boolean skipped(FeatureState s, int stage) {
        return s.skipped.stream().anyMatch(k -> k.stage == stage);
    }

    /** The one-phase plan of 1b's quick story; with the contract-test setup when the contract was pinned. */
    public static String quickPlan(boolean contract) {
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
}
