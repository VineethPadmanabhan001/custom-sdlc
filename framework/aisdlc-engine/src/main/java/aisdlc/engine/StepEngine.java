package aisdlc.engine;

import aisdlc.contract.ContractCheck;
import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.guard.GuardState;
import aisdlc.questions.ClarificationsCheck;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import aisdlc.questions.QuestionsFile;
import com.fasterxml.jackson.core.type.TypeReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * {@code aisdlc step} (DD-19): the next single step of the current stage, for stages 0 to 5. The engine holds the
 * order of steps; a front end carries out the answer and reports back with {@link #after}.
 */
public final class StepEngine {

    /** How many times the clarifications record is tried before the engine stops. */
    static final int CLARIFY_ATTEMPTS = 2;

    public static final String FRONT_CLI = "cli";
    public static final String FRONT_UI = "ui";

    private static final String GRILL_ROUND_DONE = "grill.round.completed";

    private final Engine engine;
    private final Briefs briefs;
    private final Guards guards;

    public StepEngine(Engine engine) {
        this.engine = engine;
        this.briefs = new Briefs(engine);
        this.guards = new Guards(engine);
    }

    // ---- step ----

    /** The next answer. An open answer is shown again without its token; from the other front end it is refused. */
    public Answer step(String feature, String frontEnd, boolean batch) {
        String front = front(frontEnd);
        FeatureState s = prepare(feature);
        if (s.openStep != null) {
            if (!front.equals(s.openStep.frontEnd)) {
                throw AisdlcException.refused("a step is running elsewhere: " + s.openStep.kind + " step " + s.openStep.id
                        + " on the " + s.openStep.frontEnd + " front end since " + s.openStep.issuedAt + " (lease until "
                        + s.openStep.leaseUntil + "). If it is dead, a human can run: aisdlc step --abandon");
            }
            return openAnswer(feature, s);
        }
        refuseWhenAnotherFeatureRuns(feature);
        return decide(feature, s, front, batch);
    }

    /** Records the report of a finished step, then answers as {@link #step} would. */
    public Answer after(String feature, String id, String token, String frontEnd, boolean batch) {
        FeatureState s = prepare(feature);
        FeatureState.OpenStep os = s.openStep;
        if (os == null || id == null || !id.equals(os.id)) {
            throw AisdlcException.refused("no open step " + id + " for feature " + feature
                    + "; run `aisdlc step` to get the next one");
        }
        if (token == null || token.isBlank() || !Ids.sha256(token).equals(os.tokenSha256)) {
            throw AisdlcException.refused("the token is wrong or missing; the report of step " + id + " is refused");
        }
        String front = frontEnd == null ? os.frontEnd : front(frontEnd);
        Answer was = Json.mapper().convertValue(os.answer, Answer.class);
        String invalid = null;
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("id", os.id);
        detail.put("kind", os.kind);
        if (Answer.ASK.equals(os.kind)) {
            String qid = was.ask.questionId;
            Optional<Question> q = engine.questions(feature).get(qid);
            if (q.isEmpty() || q.get().answer == null) {
                throw AisdlcException.refused("no answer is recorded for " + qid + " yet; record it first with: "
                        + was.ask.record + " (or --accept-recommended), then report again");
            }
            detail.put("question", qid);
        } else if (Answer.AGENT.equals(os.kind)) {
            invalid = completeAgentStep(feature, s, detail);
        }
        String problem = invalid;
        engine.store().update(feature, st -> {
            st.record(engine.clock(), "step.reported", detail);
            st.openStep = null;
            if (problem == null && st.run != null) {
                st.run.leaseUntil = engine.clock().isoPlusMinutes(leaseMinutes());
            }
        });
        if (problem != null) {
            Answer stop = Answer.of(Answer.STOP, feature, s.stage, "The griller's result is not valid.");
            stop.id = Ids.stepId();
            stop.reason = problem;
            endRun(feature);
            return stop;
        }
        FeatureState fresh = engine.store().read(feature);
        guards.write(fresh.run, null);
        return decide(feature, fresh, front, batch);
    }

    /** What a finished agent step leaves in the state; returns a problem text when the agent's files are not valid. */
    private String completeAgentStep(String feature, FeatureState s, Map<String, Object> detail) {
        if (s.stage == 4) {
            try {
                QuestionsFile f = engine.questions(feature).load();
                int round = s.grill.round;
                long added = f.questions.stream().filter(q -> q.round == round).count();
                long blocking = f.questions.stream().filter(q -> q.round == round && q.blocking).count();
                detail.put("round", round);
                detail.put("questionsAdded", added);
                detail.put("blocking", blocking);
            } catch (AisdlcException e) {
                return "questions.json is not valid after round " + s.grill.round + ": " + e.getMessage();
            }
            int round = s.grill.round;
            engine.store().update(feature, st -> st.record(engine.clock(), GRILL_ROUND_DONE, new LinkedHashMap<>(Map.of("round", round))));
        }
        return null;
    }

    // ---- abandon ----

    /**
     * Ends an open run at once (human-only). With {@code adopt} the agent's work is kept and checked as if it had been
     * reported. Slice 1a leaves the tree as it is: saving and restoring it comes with the task attempts of slice 1b.
     *
     * @return one line for people
     */
    public String abandon(String feature, boolean adopt) {
        FeatureState s = engine.store().read(feature);
        if (s.run == null && s.openStep == null) {
            return "Nothing to abandon: no run is open for " + feature + ".";
        }
        StringBuilder msg = new StringBuilder();
        if (s.openStep != null) {
            FeatureState.OpenStep os = s.openStep;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("id", os.id);
            detail.put("kind", os.kind);
            String event = "step.abandoned";
            if (Answer.AGENT.equals(os.kind) && adopt) {
                event = "step.adopted";
                String problem = completeAgentStep(feature, s, detail);
                msg.append(problem == null ? "Kept the agent's work." : "Kept the agent's work, but: " + problem + ".");
            } else if (Answer.ASK.equals(os.kind)) {
                Answer was = Json.mapper().convertValue(os.answer, Answer.class);
                String qid = was.ask == null ? null : was.ask.questionId;
                engine.store().update(feature, st -> {
                    if (qid != null) {
                        st.grill.asked.remove(qid);
                    }
                });
                msg.append("The question stays open.");
            }
            String ev = event;
            engine.store().update(feature, st -> st.record(engine.clock(), ev, detail));
        }
        endRun(feature, "abandoned");
        engine.store().update(feature, st -> st.openStep = null);
        guards.write(null, null);
        return ("Ended the open run of " + feature + ". " + msg + " The next `aisdlc step` starts fresh.").replace("  ", " ");
    }

    // ---- shared preparation ----

    private FeatureState prepare(String feature) {
        engine.store().read(feature);
        new StaleSync(engine).sync(feature);
        FeatureState s = engine.store().read(feature);
        if (s.openStep != null && engine.clock().isExpired(s.openStep.leaseUntil)) {
            FeatureState.OpenStep os = s.openStep;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("id", os.id);
            detail.put("kind", os.kind);
            detail.put("leaseUntil", os.leaseUntil);
            Answer was = Json.mapper().convertValue(os.answer, Answer.class);
            engine.store().update(feature, st -> {
                if (Answer.ASK.equals(os.kind) && was.ask != null) {
                    st.grill.asked.remove(was.ask.questionId);
                }
                st.record(engine.clock(), "step.expired", detail);
                st.openStep = null;
            });
            endRun(feature, "lease expired");
            s = engine.store().read(feature);
        } else if (s.openStep == null && s.run != null && engine.clock().isExpired(s.run.leaseUntil)) {
            endRun(feature, "lease expired");
            s = engine.store().read(feature);
        }
        return s;
    }

    private void refuseWhenAnotherFeatureRuns(String feature) {
        for (String other : engine.store().list()) {
            if (other.equals(feature)) {
                continue;
            }
            FeatureState o = engine.store().read(other);
            if (o.run != null && !engine.clock().isExpired(o.run.leaseUntil)) {
                throw AisdlcException.refused("a driver run is open for feature " + other + " (since " + o.run.startedAt
                        + "); only one runs at a time. End it with: aisdlc step --abandon --feature " + other);
            }
        }
    }

    private static String front(String frontEnd) {
        String f = frontEnd == null || frontEnd.isBlank() ? FRONT_CLI : frontEnd.toLowerCase(java.util.Locale.ROOT);
        if (!FRONT_CLI.equals(f) && !FRONT_UI.equals(f)) {
            throw AisdlcException.usage("--front-end must be cli or ui, not '" + frontEnd + "'");
        }
        return f;
    }

    private int leaseMinutes() {
        return engine.config().getInt("steps.leaseMinutes", 240);
    }

    // ---- deciding ----

    private Answer decide(String feature, FeatureState s, String front, boolean batch) {
        int stage = s.stage;
        if (stage > Stages.LAST_BUILT) {
            if (Engine.isComplete(s)) {
                return terminal(feature, s, Answer.DONE, "The feature is complete (mode understand). "
                        + "To go on to the plan, a human runs: aisdlc mode full", null);
            }
            Answer a = terminal(feature, s, Answer.STOP, "Stage " + stage + " is built in slice 1b.", null);
            a.reason = "built in slice 1b";
            return a;
        }
        return switch (stage) {
            case 0 -> stageStart(feature, s);
            case 1 -> stageIngest(feature, s);
            case 2 -> stagePin(feature, s);
            case 3 -> stageContract(feature, s);
            case 4 -> stageGrill(feature, s, front, batch);
            default -> stageClarify(feature, s, front);
        };
    }

    private Answer stageStart(String feature, FeatureState s) {
        List<String> failures = new ExitChecks(engine).run(feature, s, 0);
        if (!failures.isEmpty()) {
            Answer a = terminal(feature, s, Answer.STOP, "The feature is not set up.", null);
            a.reason = String.join("; ", failures);
            return a;
        }
        return terminal(feature, s, Answer.DONE, "Stage 0 (start) is done: the folder, the plan branch and the state exist. "
                + nextHint(s), null);
    }

    private Answer stageIngest(String feature, FeatureState s) {
        if (Files.isRegularFile(engine.paths().designManifest(feature))) {
            return terminal(feature, s, Answer.DONE, "Stage 1 (ingest) is done: the design is in "
                    + engine.featureRel(feature) + "design/. " + nextHint(s), null);
        }
        Answer.Human h = human("run-command", "aisdlc ingest <path-to-design.docx>");
        return terminal(feature, s, Answer.HUMAN, "Ingest the design: save it as .docx and run the command.", h);
    }

    private Answer stagePin(String feature, FeatureState s) {
        if (Files.isRegularFile(engine.paths().pinFile())) {
            return terminal(feature, s, Answer.DONE, "Stage 2 (pin) is done: the contract is pinned. " + nextHint(s), null);
        }
        Answer.Human h = human("run-command", "aisdlc contract pin <path-to-contract.yaml>");
        return terminal(feature, s, Answer.HUMAN, "Pin the service's contract (a local OpenAPI file in this version).", h);
    }

    private Answer stageContract(String feature, FeatureState s) {
        if (!Files.isRegularFile(engine.paths().pinFile())) {
            Answer.Human h = human("run-command", "aisdlc contract pin <path-to-contract.yaml>");
            return terminal(feature, s, Answer.HUMAN, "There is no pinned contract yet. Pin it first.", h);
        }
        String ran = "";
        if (!ContractCheck.isUpToDate(engine.root(), feature)) {
            try {
                ContractCheck.Result r = new ContractCheck(engine.root(), engine.clock()).run(feature);
                new StaleSync(engine).reopenStale(feature);
                ran = " The check ran now: " + r.open() + " open finding(s).";
            } catch (AisdlcException e) {
                Answer a = terminal(feature, s, Answer.STOP, "The contract check could not run.", null);
                a.reason = e.getMessage();
                return a;
            }
        }
        return terminal(feature, s, Answer.DONE, "Stage 3 (contract) is done: findings.json is up to date." + ran + " "
                + nextHint(s), null);
    }

    private Answer stageGrill(String feature, FeatureState s, String front, boolean batch) {
        FeatureState st = s;
        if (batch && !s.grill.batch) {
            st = engine.store().update(feature, x -> x.grill.batch = true);
        }
        boolean isBatch = st.grill.batch;
        if (completedRounds(st) == 0) {
            return agentRound(feature, st, front, isBatch);
        }
        QuestionService svc = engine.questions(feature);
        if (isBatch) {
            return terminal(feature, st, Answer.DONE, "Batch grilling is done: " + summary(svc) + " " + nextHint(st), null);
        }
        Optional<Question> next = svc.nextDeveloperQuestion(st.grill.asked);
        if (next.isPresent()) {
            return ask(feature, st, next.get(), front);
        }
        List<Question> external = svc.unexportedExternal();
        if (!external.isEmpty()) {
            List<String> ids = external.stream().map(q -> q.id).toList();
            Answer.Human h = human("export-questions", "aisdlc questions export --format md --to "
                    + engine.featureRel(feature) + "questions-export.md" + featureFlag(feature));
            return terminal(feature, st, Answer.HUMAN, "Questions for a BA or an API designer are waiting to be sent out ("
                    + String.join(", ", ids) + "). Export them and send the file.", h);
        }
        int max = engine.config().getInt("grill.maxRounds", 3);
        if (!svc.answersSinceLastRound().isEmpty() && completedRounds(st) < max) {
            return agentRound(feature, st, front, false);
        }
        return terminal(feature, st, Answer.DONE, "Stage 4 (grill) is done: " + summary(svc) + " " + nextHint(st), null);
    }

    private static String summary(QuestionService svc) {
        QuestionsFile f = svc.load();
        long blocking = f.questions.stream().filter(q -> q.blocking).count();
        long open = f.questions.stream().filter(aisdlc.questions.QuestionRules::isOpen).count();
        return f.questions.size() + " question(s), " + blocking + " blocking, " + open + " open.";
    }

    private static int completedRounds(FeatureState s) {
        int n = 0;
        for (FeatureState.HistoryEntry h : s.history) {
            if (GRILL_ROUND_DONE.equals(h.event)) {
                n++;
            }
        }
        return n;
    }

    private Answer agentRound(String feature, FeatureState s, String front, boolean batch) {
        Answer pre = beforeAgent(feature, s);
        if (pre != null) {
            return pre;
        }
        Config config = engine.config();
        String agent = config.getString("agents.grill", "aisdlc:griller");
        int round = engine.questions(feature).openRound(batch);
        String brief = briefs.write("grill-round", feature, round, null);
        Answer a = agentAnswer(feature, s.stage, agent, brief,
                "Run the " + agent + " agent on the brief: grilling round " + round + (batch ? " (batch)" : "") + ".");
        return issue(feature, s, a, front, new GuardState.AgentStep(agent, s.stage, feature), st -> {
            st.grill.round = round;
            st.grill.lastRoundAt = engine.clock().iso();
            st.grill.asked = new ArrayList<>();
        });
    }

    private Answer stageClarify(String feature, FeatureState s, String front) {
        ClarificationsCheck.Result check = ClarificationsCheck.check(engine.root(), feature);
        if (check.ok()) {
            return terminal(feature, s, Answer.DONE, "Stage 5 (clarify) is done: clarifications.md passes its check. "
                    + nextHint(s), null);
        }
        if (s.clarify.attempts >= CLARIFY_ATTEMPTS) {
            Answer a = terminal(feature, s, Answer.STOP, "clarifications.md still fails its check after "
                    + CLARIFY_ATTEMPTS + " attempts.", null);
            a.reason = "after " + CLARIFY_ATTEMPTS + " attempts these failures remain: " + String.join("; ", check.messages())
                    + ". Fix " + engine.featureRel(feature) + "clarifications.md by hand, then run `aisdlc step` again.";
            return a;
        }
        Answer pre = beforeAgent(feature, s);
        if (pre != null) {
            return pre;
        }
        Path clar = engine.paths().clarificationsMd(feature);
        if (!Files.isRegularFile(clar)) {
            String template = engine.templates().read("clarifications.md");
            TextFiles.write(clar, template.replace("# Clarifications: <feature>", "# Clarifications: " + feature));
        }
        String agent = engine.config().getString("agents.clarify", "aisdlc:griller");
        List<String> failures = s.clarify.attempts == 0 ? List.of() : check.messages();
        String brief = briefs.write("clarify", feature, s.grill.round, failures);
        Answer a = agentAnswer(feature, s.stage, agent, brief, "Run the " + agent + " agent on the brief: write "
                + engine.featureRel(feature) + "clarifications.md (attempt " + (s.clarify.attempts + 1) + " of "
                + CLARIFY_ATTEMPTS + ").");
        return issue(feature, s, a, front, new GuardState.AgentStep(agent, s.stage, feature), st -> st.clarify.attempts++);
    }

    private Answer ask(String feature, FeatureState s, Question q, String front) {
        Answer a = Answer.of(Answer.ASK, feature, s.stage, "Ask the developer " + q.id + " and record the answer.");
        a.ask = new Answer.Ask();
        a.ask.questionId = q.id;
        a.ask.question = q.question;
        a.ask.why = q.why;
        a.ask.recommended = q.recommended;
        a.ask.blocking = q.blocking;
        a.ask.stakes = q.stakes;
        a.ask.record = "aisdlc questions answer " + q.id + " --text-file " + engine.featureRel(feature) + "answer-" + q.id + ".txt"
                + featureFlag(feature);
        return issue(feature, s, a, front, null, st -> st.grill.asked.add(q.id));
    }

    /** {@code --feature <f>} when several features are started here (the questions commands need it then). */
    private String featureFlag(String feature) {
        return engine.store().list().size() > 1 ? " --feature " + feature : "";
    }

    private Answer agentAnswer(String feature, int stage, String agent, String brief, String message) {
        Answer a = Answer.of(Answer.AGENT, feature, stage, message);
        a.agent = new Answer.Agent();
        a.agent.name = agent;
        a.agent.model = briefs.model(agent);
        a.agent.brief = brief;
        return a;
    }

    /** The two checks before an agent runs (N-10): a clean tree and the plan branch. Returns a human answer, or null. */
    private Answer beforeAgent(String feature, FeatureState s) {
        List<String> allowed = List.of(engine.featureRel(feature), aisdlc.core.Paths.CONTRACT_REL + "/");
        List<String> outside = engine.git().changesOutside(allowed);
        if (!outside.isEmpty()) {
            String shown = String.join(", ", outside.subList(0, Math.min(5, outside.size())))
                    + (outside.size() > 5 ? " and " + (outside.size() - 5) + " more" : "");
            return terminal(feature, s, Answer.HUMAN, "The working tree has changes outside " + engine.featureRel(feature)
                    + " (" + shown + "). Commit or stash them first.",
                    human("commit-or-stash", "git stash push --include-untracked   (or: git add -A && git commit -m \"<message>\")"));
        }
        String plan = s.branches.get("plan");
        String current = engine.git().currentBranch();
        if (plan != null && !plan.equals(current)) {
            return terminal(feature, s, Answer.HUMAN, "You are on branch " + current + ", but this feature works on "
                    + plan + ". Switch first.", human("switch-branch", "git switch " + plan));
        }
        return null;
    }

    private static Answer.Human human(String action, String command) {
        Answer.Human h = new Answer.Human();
        h.action = action;
        h.command = command;
        return h;
    }

    private String nextHint(FeatureState s) {
        return "Run /aisdlc:next (aisdlc state advance) to move on to stage " + (s.stage + 1) + ".";
    }

    // ---- answers ----

    /** A human, stop or done answer: ends the driver run. */
    private Answer terminal(String feature, FeatureState s, String kind, String message, Answer.Human human) {
        Answer a = Answer.of(kind, feature, s.stage, message);
        a.id = Ids.stepId();
        a.human = human;
        if (s.run != null) {
            endRun(feature, kind);
        }
        return a;
    }

    /** Ends the run in the state and in {@code guard.json}. */
    private void endRun(String feature) {
        endRun(feature, "ended");
    }

    private void endRun(String feature, String why) {
        engine.store().update(feature, st -> {
            if (st.run != null) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("id", st.run.id);
                d.put("why", why);
                st.record(engine.clock(), "run.ended", d);
                st.run = null;
            }
        });
        guards.write(null, null);
    }

    /** Issues an agent or ask answer: a token, an open step, a run with a lease, and the guards' view of it. */
    private Answer issue(String feature, FeatureState snapshot, Answer a, String front, GuardState.AgentStep agentStep,
                         Consumer<FeatureState> extra) {
        String token = Ids.token();
        a.id = Ids.stepId();
        Map<String, Object> shown = Json.mapper().convertValue(a, new TypeReference<LinkedHashMap<String, Object>>() { });
        String lease = engine.clock().isoPlusMinutes(leaseMinutes());
        FeatureState written = engine.store().update(feature, st -> {
            if (st.run == null) {
                FeatureState.Run run = new FeatureState.Run();
                run.id = Ids.runId();
                run.startedAt = engine.clock().iso();
                run.frontEnd = front;
                st.run = run;
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("id", run.id);
                d.put("frontEnd", front);
                st.record(engine.clock(), "run.started", d);
            }
            st.run.leaseUntil = lease;
            FeatureState.OpenStep os = new FeatureState.OpenStep();
            os.id = a.id;
            os.kind = a.kind;
            os.tokenSha256 = Ids.sha256(token);
            os.issuedAt = engine.clock().iso();
            os.leaseUntil = lease;
            os.frontEnd = front;
            os.answer = shown;
            st.openStep = os;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("id", a.id);
            d.put("kind", a.kind);
            d.put("stage", a.stage);
            if (a.agent != null) {
                d.put("agent", a.agent.name);
                d.put("brief", a.agent.brief);
            }
            if (a.ask != null) {
                d.put("question", a.ask.questionId);
            }
            st.record(engine.clock(), "step.issued", d);
            extra.accept(st);
        });
        guards.write(written.run, agentStep);
        a.token = token;
        return a;
    }

    private Answer openAnswer(String feature, FeatureState s) {
        Answer a = Json.mapper().convertValue(s.openStep.answer, Answer.class);
        a.token = null;
        a.open = true;
        a.feature = feature;
        return a;
    }
}
