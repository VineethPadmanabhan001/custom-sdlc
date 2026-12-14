package aisdlc.evals.sdk;

import aisdlc.copilot.CopilotEngine;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.engine.Engine;
import aisdlc.evals.GradeCommand;
import aisdlc.runner.RunView;
import aisdlc.runner.RunnerSettings;
import aisdlc.runner.StageRunner;
import aisdlc.runner.UsageLine;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The SDK engine for evals (slice 1c, 12.1; B-10): one stage of one feature, driven headless by the real {@link StageRunner}
 * on front end {@code ui}, in every part but the screens:
 *
 * <pre>
 * new StageRunner(engine, () -&gt; copilot, evalPermissions, evalAsks, recorder, settings)
 * runner.start(feature, batch); runner.awaitSettled(feature, timeout)
 * </pre>
 *
 * The permission broker ({@link EvalPermissionBroker}) allows exactly the CLI eval's {@code --allow-tool} list; the ask broker
 * ({@link EvalAskBroker}) answers at once. The plugin folder is the one the CLI eval passes with {@code --plugin-dir}, so the
 * same files are loaded. Files written to {@code out}: {@code usage.json}, {@code answers.jsonl}, {@code permissions.jsonl},
 * {@code run.json}, {@code run/} (the workspace snapshot of {@link RunSnapshot}), and, with a key, {@code report.json} and
 * {@code report.md} of the existing grader.
 *
 * <p>No run is repeated after a failure: a run that does not reach {@code done} is graded as it is.
 */
public final class SdkRun {

    /** {@code --stage grill}. */
    public static final int STAGE_GRILL = 4;
    /** {@code --stage clarify}. */
    public static final int STAGE_CLARIFY = 5;

    /** How often the runner checks that a running step is still open (nobody abandons an eval run from a terminal). */
    static final long WATCH_MILLIS = 250;

    /** Default time one run may take. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(45);

    /**
     * What the run is told.
     *
     * @param feature    the feature
     * @param stage      the stage the feature must be at (4 grill, 5 clarify)
     * @param batch      {@code step --batch} (stage 4): one round, no questions to the developer
     * @param out        the output folder; its files are written here
     * @param pluginDirs the rendered plugin folder(s): the CLI eval's {@code --plugin-dir}
     * @param timeout    how long a turn, and the whole run, may take
     * @param limits     {@code --max-sessions} and {@code --max-cost}
     * @param allow      the {@code --allow} list
     * @param answers    the scripted answers; {@link ScriptedAnswers#none()} for none
     * @param key        the answer key; null to skip grading
     * @param technical  how the technical track is graded (slice 2): its key and pass mark; {@link GradeCommand.Technical#NONE}
     *                   for none
     */
    public record Options(String feature, int stage, boolean batch, Path out, List<Path> pluginDirs, Duration timeout,
                          RunLimits limits, AllowList allow, ScriptedAnswers answers, Path key, GradeCommand.Technical technical) {

        public Options {
            Objects.requireNonNull(feature, "feature");
            Objects.requireNonNull(out, "out");
            pluginDirs = pluginDirs == null ? List.of() : List.copyOf(pluginDirs);
            timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
            limits = limits == null ? RunLimits.none() : limits;
            allow = allow == null ? AllowList.parse(AllowList.DEFAULT) : allow;
            answers = answers == null ? ScriptedAnswers.none() : answers;
            technical = technical == null ? GradeCommand.Technical.NONE : technical;
        }

        /** Without the technical track's grading (as before slice 2). */
        public Options(String feature, int stage, boolean batch, Path out, List<Path> pluginDirs, Duration timeout,
                       RunLimits limits, AllowList allow, ScriptedAnswers answers, Path key) {
            this(feature, stage, batch, out, pluginDirs, timeout, limits, allow, answers, key, GradeCommand.Technical.NONE);
        }
    }

    /**
     * How the run ended.
     *
     * @param outcome   {@code done}, {@code human:<action>}, {@code stop:<kind>}, {@code engine-problem},
     *                  {@code waiting-for-developer}, {@code timeout}, {@code max-sessions} or {@code max-cost}
     * @param success   true for {@code done}, and for {@code human:export-questions} (the questions are written; the export
     *                  is the developer's step and the eval has no BA to send it to)
     * @param problem   the runner's reason when it stopped on a problem, else null
     * @param view      the runner's last view
     * @param usage     one line per session
     * @param millis    the time taken
     */
    public record Result(String outcome, boolean success, String problem, RunView view, List<UsageLine> usage,
                         int sessions, double cost, long millis, Path out) {
    }

    private SdkRun() {
    }

    /** The stage a {@code --stage} word names: {@code grill}, {@code clarify}, or a number. */
    public static int stageOf(String word) {
        String w = word == null ? "" : word.strip().toLowerCase(java.util.Locale.ROOT);
        return switch (w) {
            case "grill" -> STAGE_GRILL;
            case "clarify" -> STAGE_CLARIFY;
            default -> {
                try {
                    yield Integer.parseInt(w);
                } catch (NumberFormatException e) {
                    throw AisdlcException.usage("--stage is grill, clarify or a stage number, not '" + word + "'");
                }
            }
        };
    }

    /**
     * Runs the stage.
     *
     * @param engine  the workspace's engine
     * @param copilot gives the Copilot engine; the caller closes it
     * @param git     runs the snapshot's {@code git status}; null to skip it
     * @param log     where the one-line summaries go
     */
    public static Result run(Engine engine, Supplier<CopilotEngine> copilot, Options o, ProcessRunner git, PrintWriter log) {
        String feature = o.feature();
        FeatureState before = engine.state(feature);
        if (before.stage != o.stage()) {
            throw AisdlcException.usage("the feature " + feature + " is at stage " + before.stage + ", not at stage " + o.stage()
                    + ": make a fresh workspace (or move the feature to that stage) first");
        }
        Path out = o.out().toAbsolutePath().normalize();
        Path workspace = engine.root();
        if (out.startsWith(workspace)) {
            throw AisdlcException.usage("--out must be outside the workspace, so the agents cannot read the reports: " + out);
        }
        try {
            Files.createDirectories(out);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + out + ": " + e.getMessage(), e);
        }
        EvalPermissionBroker permissions = new EvalPermissionBroker(o.allow(), workspace, o.pluginDirs(),
                out.resolve("permissions.jsonl"));
        EvalAskBroker asks = new EvalAskBroker(o.answers(), id -> engine.questions(feature).get(id).orElse(null),
                out.resolve("answers.jsonl"));
        RunRecorder recorder = new RunRecorder(permissions);
        RunnerSettings settings = RunnerSettings.defaults().withPluginDirs(o.pluginDirs()).withAgentStepTimeout(o.timeout())
                .withWatchMillis(WATCH_MILLIS);
        Instant started = Instant.now();
        String outcome;
        String problem = null;
        RunView view;
        try (StageRunner runner = new StageRunner(engine, new LimitedSupplier(copilot, o.limits()), permissions, asks, recorder,
                settings)) {
            runner.start(feature, o.batch());
            try {
                view = runner.awaitSettled(feature, o.timeout().plusMinutes(5));
            } catch (IllegalStateException e) {
                view = runner.stopAgent(feature);
                problem = e.getMessage();
            }
            outcome = outcomeOf(view, problem != null, o.limits());
            if (view.status() == RunView.Status.ENGINE_PROBLEM || view.status() == RunView.Status.NEEDS_RESUME
                    || view.status() == RunView.Status.HELD_ELSEWHERE) {
                problem = view.reason();
            }
            if (view.status() == RunView.Status.IDLE && view.reason() != null && view.answer() == null) {
                problem = view.reason();
            }
        }
        long millis = Duration.between(started, Instant.now()).toMillis();
        List<UsageLine> usage = recorder.usageLines();
        boolean success = "done".equals(outcome) || "human:export-questions".equals(outcome);
        Result result = new Result(outcome, success, problem, view, usage, o.limits().sessions(), o.limits().cost(), millis, out);

        writeUsage(out, o, usage, o.limits());
        writeRun(out, o, result, recorder, permissions, asks, started);
        RunSnapshot.take(workspace, feature, out.resolve("run"), git);
        if (o.key() != null) {
            GradeCommand.run(workspace, feature, o.key(), o.technical(), out, List.of(out.resolve("usage.json")), log);
        }
        log.print("sdk-run " + feature + ": " + outcome + " after " + millis / 1000 + " s; " + o.limits().sessions()
                + " session(s), cost " + String.format(java.util.Locale.ROOT, "%.2f", o.limits().cost())
                + (problem == null ? "" : "; " + problem) + "\n");
        log.flush();
        return result;
    }

    /** The settled view as an outcome word. */
    static String outcomeOf(RunView v, boolean timedOut, RunLimits limits) {
        if (limits.stoppedBy() != null) {
            return limits.stoppedBy();
        }
        if (timedOut) {
            return "timeout";
        }
        return switch (v.status()) {
            case IDLE -> {
                String kind = v.answerKind();
                if (kind == null) {
                    yield "idle";
                }
                yield switch (kind) {
                    case "done" -> "done";
                    case "human" -> "human:" + (v.answer().human == null ? "?" : v.answer().human.action);
                    case "stop" -> "stop:" + (v.answer().stop == null ? "?" : v.answer().stop.kind);
                    default -> kind;
                };
            }
            case WAITING_FOR_DEVELOPER -> "waiting-for-developer";
            case ENGINE_PROBLEM -> "engine-problem";
            default -> v.status().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        };
    }

    /** The engine supplier of the runner, with the limits around it (the real engine is made once, by the caller). */
    private static final class LimitedSupplier implements Supplier<CopilotEngine> {

        private final Supplier<CopilotEngine> inner;
        private final RunLimits limits;
        private CopilotEngine engine;
        private CopilotEngine wrapped;

        LimitedSupplier(Supplier<CopilotEngine> inner, RunLimits limits) {
            this.inner = inner;
            this.limits = limits;
        }

        @Override
        public synchronized CopilotEngine get() {
            CopilotEngine e = inner.get();
            if (e != engine) {
                engine = e;
                wrapped = limits.wrap(e);
            }
            return wrapped;
        }
    }

    // ---- the files ----

    private static void writeUsage(Path out, Options o, List<UsageLine> usage, RunLimits limits) {
        List<Object> sessions = new ArrayList<>();
        long in = 0;
        long outTokens = 0;
        long cacheRead = 0;
        long cacheWrite = 0;
        long reasoning = 0;
        double cost = 0;
        Double credits = null;
        for (UsageLine l : usage) {
            sessions.add(l.toMap());
            if (l.aiCredits() != null) {
                credits = (credits == null ? 0.0 : credits) + l.aiCredits();
            }
            in += l.inputTokens();
            outTokens += l.outputTokens();
            cacheRead += l.cacheReadTokens();
            cacheWrite += l.cacheWriteTokens();
            reasoning += l.reasoningTokens();
            cost += l.cost();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", 1);
        m.put("route", "sdk");
        m.put("feature", o.feature());
        m.put("sessions", sessions);
        m.put("totalInputTokens", in);
        m.put("totalOutputTokens", outTokens);
        m.put("totalCacheReadTokens", cacheRead);
        m.put("totalCacheWriteTokens", cacheWrite);
        m.put("totalReasoningTokens", reasoning);
        // the sum of the sessions' assistant.usage "cost"; laptop check L4 confirms that it counts premium requests
        m.put("totalPremiumRequestCost", cost);
        m.put("costNote", "the sum of the assistant.usage cost fields; it is read as premium requests (laptop check L4)");
        // B-21: AI credits, the sum of every call's copilotUsage.totalNanoAiu; null when the engine reported none
        m.put("totalAiCredits", credits);
        Json.write(out.resolve("usage.json"), m);
    }

    private static void writeRun(Path out, Options o, Result r, RunRecorder recorder, EvalPermissionBroker permissions,
                                 EvalAskBroker asks, Instant started) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", 1);
        m.put("route", "sdk");
        m.put("feature", o.feature());
        m.put("stage", o.stage());
        m.put("batch", o.batch());
        m.put("startedAt", started.toString());
        m.put("finishedAt", Instant.now().toString());
        m.put("millis", r.millis());
        m.put("outcome", r.outcome());
        m.put("success", r.success());
        m.put("problem", r.problem());
        Map<String, Object> last = new LinkedHashMap<>();
        if (r.view() != null) {
            last.put("status", r.view().status().name());
            last.put("kind", r.view().answerKind());
            last.put("step", r.view().stepId());
            last.put("reason", r.view().reason());
        }
        m.put("finalAnswer", last);
        List<Object> met = new ArrayList<>();
        for (RunRecorder.Met a : recorder.answers()) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("at", a.at());
            x.put("status", a.status());
            x.put("kind", a.kind());
            x.put("stage", a.stage());
            x.put("step", a.step());
            x.put("agent", a.agent());
            x.put("detail", a.detail());
            met.add(x);
        }
        m.put("answersMet", met);
        m.put("sessions", r.sessions());
        m.put("cost", r.cost());
        List<String> agents = new ArrayList<>();
        List<String> models = new ArrayList<>();
        for (UsageLine l : r.usage()) {
            if (l.agent() != null && !agents.contains(l.agent())) {
                agents.add(l.agent());
            }
            if (l.model() != null && !models.contains(l.model())) {
                models.add(l.model());
            }
        }
        m.put("agents", agents);
        m.put("models", models);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("allowed", permissions.entries().stream().filter(e -> e.allowed()).count());
        p.put("refusedByAllowList", permissions.listRefusals().size());
        p.put("refusedByGuard", permissions.guardRefusals().size());
        m.put("permissions", p);
        m.put("asksAnswered", asks.replies().size());
        m.put("allow", o.allow().patterns());
        m.put("pluginDirs", o.pluginDirs().stream().map(Path::toString).toList());
        Json.write(out.resolve("run.json"), m);
    }
}
