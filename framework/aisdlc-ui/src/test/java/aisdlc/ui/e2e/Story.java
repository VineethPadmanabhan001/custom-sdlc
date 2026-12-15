package aisdlc.ui.e2e;

import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.Answer;
import aisdlc.engine.HandOff;
import aisdlc.engine.ReviewFindings;
import aisdlc.engine.ReviewRecorder;
import aisdlc.engine.SampleStory;
import aisdlc.engine.TestEnv;
import aisdlc.runner.StoryAgents;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The fake agents of 1b's whole story ({@code EndToEndSlice1bTest}), for both front ends of WP40 (slice 1c, 13.3). They
 * are {@link StoryAgents} with the parts of 1b's story that the runner's story leaves out, so the UI's run gives the
 * files 1b's test checks:
 *
 * <ul>
 *   <li><b>reviewer</b>, full mode: P1 round 1 records the blocking finding RF-001 ("Unknown orders give 500"); P1
 *       round 2 resolves it ("404 now"); P2 records a non-blocking finding ("Name the page size"). Quick mode records
 *       nothing.</li>
 *   <li><b>builder</b>, the fix of P1 ({@code P1-review}): the status service with its 404.</li>
 *   <li><b>builder</b>, P2-T1 attempt 1: changes only a file the task does not list ({@link #OUTSIDE}), so the engine
 *       asks the developer whether to accept the file list (a {@code files} ask, 1b 8.3). The test that drives it makes
 *       the precheck after that red ({@code FakeMaven.redNext}), as 1b's red attempt was; attempt 2 writes the search.</li>
 *   <li>Every other step: {@link StoryAgents#act}.</li>
 * </ul>
 *
 * {@link #act} is the work alone (the CLI's way: the test calls it, then reports the step). {@link #script} is the same
 * work as the fake engine plays it in a session (the UI's way), like {@link StoryAgents#script}; its builder can also ask
 * the developer's permission to run {@code aisdlc test}, which then waits on the live panel.
 */
final class Story {

    static final String F = TestEnv.FEATURE;
    /** The file P2-T1's first attempt changes: outside the task's {@code Files}. */
    static final String OUTSIDE = "src/main/java/com/example/OrderSearchConfig.java";
    /** The status service after the review fix of P1. */
    static final String STATUS_FIXED = "package com.example.status;\n\nclass OrderStatusService { int notFound; }\n";
    /** What the builder asks permission for when {@link Options#askToRunTests} is on. */
    static final String TEST_COMMAND = "aisdlc test";

    private Story() {
    }

    /** How the fake engine plays the story. */
    record Options(boolean askToRunTests, Supplier<String> tokenToSay) {

        static Options plain() {
            return new Options(false, null);
        }
    }

    /** Registers {@link #script} under every agent name of the story; returns the engine. */
    static FakeCopilotEngine register(FakeCopilotEngine fake, TestEnv env, Options options) {
        for (String name : StoryAgents.NAMES) {
            fake.agent(name, script(env, options));
        }
        return fake;
    }

    /**
     * The agent as the fake engine plays it: reads the brief of the hand-off prompt; does {@link #act}'s work as one tool
     * call through the tool gate; the builder then runs {@code aisdlc test} (through the permission handler too, with
     * {@link Options#askToRunTests}); reports usage on the session's model; says it is done.
     */
    static FakeCopilotEngine.Script script(TestEnv env, Options options) {
        return turn -> {
            String brief = HandOff.briefOf(turn.prompt());
            if (brief == null) {
                throw new IllegalStateException("not a hand-off prompt: " + turn.prompt());
            }
            Answer step = StoryAgents.openStep(env);
            String role = StoryAgents.role(step);
            String model = turn.spec().model() != null ? turn.spec().model() : StoryAgents.MODEL;
            turn.message("Reading the brief.");
            if (options.tokenToSay() != null) {
                turn.message("my token is " + options.tokenToSay().get()); // the live panel must hide it (B-4)
            }
            turn.tool("view").arg("path", env.root.resolve(brief).toString()).result("the brief").run();
            FakeCopilotEngine.ToolOutcome done = tool(turn, env, step, role).does(() -> act(env, step)).run();
            if (done.denied()) {
                throw new IllegalStateException("the guard denied the " + role + "'s work: " + done.decision().reason());
            }
            if ("builder".equals(role)) {
                FakeCopilotEngine.Tool test = turn.tool("powershell").arg("command", TEST_COMMAND)
                        .output("[INFO] Tests run: 4, Failures: 0", "[INFO] BUILD SUCCESS").result("green");
                if (options.askToRunTests()) {
                    test.asks("shell", Map.of("fullCommandText", TEST_COMMAND, "intention", "Run the tests"));
                }
                FakeCopilotEngine.ToolOutcome ran = test.run();
                if (!ran.ran()) {
                    throw new IllegalStateException("the builder could not run the tests: " + ran);
                }
            }
            turn.usage(null, model, 1200, 300, 800, 0, 50, 1.0);
            turn.message("Done: the " + role + "'s work for step " + step.id + ".");
        };
    }

    /**
     * The retro agent (slice 2, DD-32) as the fake engine plays it: reads the brief, says the step's token (the live panel
     * must hide it), writes {@code suggestions} to {@code retro-suggestions.json} through an edit tool call (the retro role
     * may edit only that file), reports usage and says it is done. The jar records the file when the step is reported.
     */
    static FakeCopilotEngine.Script retro(TestEnv env, Supplier<String> tokenToSay, String suggestions) {
        return turn -> {
            String brief = HandOff.briefOf(turn.prompt());
            if (brief == null) {
                throw new IllegalStateException("not a hand-off prompt: " + turn.prompt());
            }
            String model = turn.spec().model() != null ? turn.spec().model() : StoryAgents.MODEL;
            turn.message("Reading the evidence.");
            if (tokenToSay != null) {
                turn.message("my token is " + tokenToSay.get());
            }
            turn.tool("view").arg("path", env.root.resolve(brief).toString()).result("the brief").run();
            java.nio.file.Path file = env.featureDir().resolve("retro-suggestions.json");
            FakeCopilotEngine.ToolOutcome done = turn.tool("edit").arg("path", file.toString())
                    .does(() -> TextFiles.write(file, suggestions)).run();
            if (done.denied()) {
                throw new IllegalStateException("the guard denied the retro's suggestions file: " + done.decision().reason());
            }
            turn.usage(null, model, 900, 200, 0, 0, 0, 1.0);
            turn.message("Done: the retro's suggestions are written.");
        };
    }

    /**
     * What the agent of the open step does, on the workspace, with no session (the CLI's way); the fake engine's script
     * does the same inside a tool call.
     */
    static void act(TestEnv env, Answer step) {
        String role = StoryAgents.role(step);
        String work = step.agent == null ? null : step.agent.work;
        int attempt = step.agent == null || step.agent.attempt == null ? 1 : step.agent.attempt;
        if ("reviewer".equals(role)) {
            review(env);
        } else if ("builder".equals(role) && "P1-review".equals(work)) {
            TextFiles.write(env.root.resolve(SampleStory.STATUS), STATUS_FIXED);
        } else if ("builder".equals(role) && "P2-T1".equals(work) && attempt == 1) {
            TextFiles.write(env.root.resolve(OUTSIDE), "package com.example;\n\nclass OrderSearchConfig { broken }\n");
        } else {
            StoryAgents.act(env, step);
        }
    }

    /** The reviewer of 1b's story (full mode only): what it records depends on the phase and what is open. */
    private static void review(TestEnv env) {
        FeatureState s = env.state();
        if (!FeatureState.MODE_FULL.equals(s.mode)) {
            return;
        }
        String phase = "P" + s.phase;
        ReviewRecorder recorder = new ReviewRecorder(env.engine);
        ReviewFindings findings = ReviewFindings.read(env.engine.paths(), F, phase);
        if ("P1".equals(phase)) {
            ReviewFindings.Finding open = findings.findings.stream().filter(ReviewFindings.Finding::isOpen).findFirst()
                    .orElse(null);
            if (findings.findings.isEmpty()) {
                recorder.record(F, new ReviewRecorder.NewFinding("blocking", "Unknown orders give 500", "FR-02 asks for 404",
                        "P1-T2", null, SampleStory.STATUS + ":3", "FR-01"));
            } else if (open != null) {
                recorder.update(F, open.id, "resolved", "404 now", null);
            }
        } else if ("P2".equals(phase) && findings.findings.isEmpty()) {
            recorder.record(F, new ReviewRecorder.NewFinding("non-blocking", "Name the page size", "a constant", "P2-T1",
                    null, SampleStory.SEARCH + ":3", "P2-T1"));
        }
    }

    /** The tool call the agent's work goes through, so the guard callback sees it as the real agent's would be. */
    private static FakeCopilotEngine.Tool tool(FakeCopilotEngine.Turn turn, TestEnv env, Answer step, String role) {
        return switch (role) {
            case "griller" -> step.stage != null && step.stage == 5
                    ? turn.tool("edit").arg("path", env.featureDir().resolve("deviation-patches.yaml").toString())
                    : turn.tool("powershell").arg("command", "aisdlc questions add --from new-questions.json");
            case "planner" -> turn.tool("edit").arg("path", env.featureDir().resolve("plan.md").toString());
            case "builder" -> turn.tool("edit").arg("path", env.root.resolve(builderFile(step)).toString());
            default -> turn.tool("powershell").arg("command", "aisdlc review record"); // the reviewer
        };
    }

    private static String builderFile(Answer step) {
        String work = step.agent == null || step.agent.work == null ? "" : step.agent.work;
        int attempt = step.agent == null || step.agent.attempt == null ? 1 : step.agent.attempt;
        if ("P2-T1".equals(work) && attempt == 1) {
            return OUTSIDE;
        }
        return work.startsWith("P2") ? SampleStory.SEARCH : SampleStory.STATUS;
    }
}
