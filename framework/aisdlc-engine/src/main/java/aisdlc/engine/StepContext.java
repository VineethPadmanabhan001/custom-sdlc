package aisdlc.engine;

import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import aisdlc.guard.GuardState;
import aisdlc.questions.Question;
import com.fasterxml.jackson.core.type.TypeReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Everything a {@link StageHandler}, {@link StepInterceptor} or the {@link AttemptLoop} needs to decide one step, and
 * the only way they answer. One context serves one call of {@code step} (or {@code step --after}); it knows the
 * feature, the front end, and which owner is deciding, so every step it issues is recorded with that owner.
 *
 * <p><b>Answers that end the driver run</b> (DD-19): {@link #done}, {@link #human}, {@link #stop}. <b>Answers that open
 * a step</b>, with a one-time token, a lease and the guard file: {@link #agent}, {@link #askQuestion},
 * {@link #askChoice}.
 */
public final class StepContext {

    private final StepEngine steps;
    private final Engine engine;
    private final String feature;
    private final String front;
    private final boolean batch;
    private final String owner;
    /** Shared between the copies {@link #withOwner} makes: the branch the N-10 checks passed for in this call. */
    private final String[] checkedBranch;
    /** Shared between the copies: lines for the message of the answer this call ends with ({@link #warn}). */
    private final List<String> warnings;

    StepContext(StepEngine steps, String feature, String front, boolean batch, String owner) {
        this(steps, feature, front, batch, owner, new String[1], new ArrayList<>());
    }

    private StepContext(StepEngine steps, String feature, String front, boolean batch, String owner, String[] checked,
                        List<String> warnings) {
        this.steps = steps;
        this.engine = steps.engine();
        this.feature = feature;
        this.front = front;
        this.batch = batch;
        this.owner = owner;
        this.checkedBranch = checked;
        this.warnings = warnings;
    }

    /** The same context, with the steps it issues owned by {@code ownerKey}. */
    public StepContext withOwner(String ownerKey) {
        return new StepContext(steps, feature, front, batch, ownerKey, checkedBranch, warnings);
    }

    /**
     * A warning line for the answer this call ends with, whatever its kind (slice 2: a dependency map that was not
     * built, DD-29). It is added to the answer's message once, on its own line. It never changes the answer.
     */
    public void warn(String line) {
        if (line != null && !line.isBlank()) {
            warnings.add(line.strip());
        }
    }

    /** The message with the waiting warning lines after it; the lines are then cleared. */
    private String withWarnings(String message) {
        if (warnings.isEmpty()) {
            return message;
        }
        String lines = String.join("\n", warnings);
        warnings.clear();
        return message == null || message.isBlank() ? lines : message + "\n" + lines;
    }

    // ---- what there is ----

    public Engine engine() {
        return engine;
    }

    public String feature() {
        return feature;
    }

    /** {@code cli} or {@code ui}. */
    public String front() {
        return front;
    }

    /** True when {@code step --batch} was given (stage 4). */
    public boolean batch() {
        return batch;
    }

    /** The key of the owner the steps issued through this context are recorded with. */
    public String owner() {
        return owner;
    }

    /** The feature's state, read now. */
    public FeatureState state() {
        return engine.store().read(feature);
    }

    /** Changes the state under the lock; returns the state as written. Never call it around a long process. */
    public FeatureState update(Consumer<FeatureState> change) {
        return engine.store().update(feature, change);
    }

    /** Appends a history entry. */
    public void record(String event, Map<String, Object> detail) {
        update(st -> st.record(engine.clock(), event, detail == null ? new LinkedHashMap<>() : new LinkedHashMap<>(detail)));
    }

    public Config config() {
        return engine.config();
    }

    public Briefs briefs() {
        return steps.briefs();
    }

    public AttemptLoop attempts() {
        return steps.registry().attempts();
    }

    public StepRegistry registry() {
        return steps.registry();
    }

    public TreeState trees() {
        return new TreeState(engine.root());
    }

    /** {@code docs/aisdlc/<feature>/}, with the trailing slash. */
    public String featureRel() {
        return engine.featureRel(feature);
    }

    /** {@code " --feature <f>"} when several features are started here (commands need it then), else empty. */
    public String featureFlag() {
        return engine.store().list().size() > 1 ? " --feature " + feature : "";
    }

    /** The line that tells the developer how to leave the stage. */
    public String nextHint() {
        FeatureState s = state();
        return nextHint(s);
    }

    static String nextHint(FeatureState s) {
        if (s.stage == 10) {
            return "Run /aisdlc:next (aisdlc state advance) to move on to the next phase, or to stage 11 after the last one.";
        }
        if (s.stage == Stages.FINISH && !FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            return "Run /aisdlc:next (aisdlc state advance) to move on to stage 12, the retro.";
        }
        if (s.stage == Stages.RETRO && !FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            return "Run /aisdlc:next (aisdlc state advance) to complete the feature.";
        }
        return "Run /aisdlc:next (aisdlc state advance) to move on to stage " + (s.stage + 1) + ".";
    }

    /** The feature documents locked now ({@code plan.md}, {@code clarifications.md}, {@code deviation-patches.yaml}). */
    public List<String> lockedDocuments() {
        return lockedDocuments(state());
    }

    static List<String> lockedDocuments(FeatureState s) {
        List<String> out = new ArrayList<>();
        if (s.documents.plan.lockedAt != null) {
            out.add("plan.md");
        }
        if (s.documents.clarifications.lockedAt != null) {
            out.add("clarifications.md");
        }
        if (s.documents.patches.lockedAt != null) {
            out.add("deviation-patches.yaml");
        }
        return out;
    }

    /**
     * The branch agents must work on (section 8.3): the plan branch in stages 0 to 7 and throughout quick mode, the
     * current phase's branch in stages 8 to 10.
     */
    public String expectedBranch() {
        return expectedBranch(engine, state());
    }

    static String expectedBranch(Engine engine, FeatureState s) {
        String plan = s.branches.get("plan");
        if (FeatureState.MODE_QUICK.equals(s.mode) || s.stage < 8 || s.stage > 10) {
            return plan;
        }
        int n = Math.max(1, s.phase);
        FeatureState.Phase p = s.phaseById("P" + n);
        if (p != null && p.branch != null) {
            return p.branch;
        }
        return Paths.phaseBranch(engine.config().getString("branches.prefix", "aisdlc"), s.feature, n);
    }

    /**
     * Copies a template to {@code target} when the target does not exist (the stage handlers' {@code prepare} hook,
     * for example {@code plan.md} in stage 6). The template is found through the layers (repo, team kit, platform) and
     * rendered with {@code values}.
     *
     * @return true when the file was written
     */
    public boolean copyTemplateIfMissing(String template, Path target, Map<String, String> values) {
        if (Files.exists(target)) {
            return false;
        }
        String text = engine.templates().render(template, values == null ? Map.of() : values);
        TextFiles.write(target, text);
        return true;
    }

    // ---- the checks before an agent (N-10) ----

    /** The two checks before every agent answer, for the stage's expected branch. Empty when both pass. */
    public Optional<Answer> checkBeforeAgent() {
        return checkBeforeAgent(null);
    }

    /**
     * The two checks before every agent answer (N-10): the tree is clean apart from the feature and contract folders,
     * and the branch is {@code branch} (null: {@link #expectedBranch()}). A failure is a {@code human} answer
     * ({@code commit-or-stash} or {@code switch-branch}) that ends the run. Call it before preparing anything for the
     * agent; {@link #agent} then does not check again.
     */
    public Optional<Answer> checkBeforeAgent(String branch) {
        String expected = branch != null ? branch : expectedBranch();
        List<String> allowed = List.of(featureRel(), Paths.CONTRACT_REL + "/");
        List<String> outside = engine.git().changesOutside(allowed);
        if (!outside.isEmpty()) {
            String shown = String.join(", ", outside.subList(0, Math.min(5, outside.size())))
                    + (outside.size() > 5 ? " and " + (outside.size() - 5) + " more" : "");
            return Optional.of(human("commit-or-stash",
                    "git stash push --include-untracked   (or: git add -A && git commit -m \"<message>\")",
                    "The working tree has changes outside " + featureRel() + " (" + shown + "). Commit or stash them first."));
        }
        String current = engine.git().currentBranch();
        if (expected != null && !expected.equals(current)) {
            return Optional.of(human("switch-branch", "git switch " + expected, "You are on branch " + current
                    + ", but this feature works on " + expected + ". Switch first."));
        }
        checkedBranch[0] = expected == null ? "" : expected;
        return Optional.empty();
    }

    // ---- answers that end the run ----

    /** {@code done}: the stage is complete. */
    public Answer done(String message) {
        return steps.terminal(feature, Answer.DONE, withWarnings(message), null);
    }

    /** {@code human}: only the developer can do this. */
    public Answer human(String action, String command, String message) {
        Answer.Human h = new Answer.Human();
        h.action = action;
        h.command = command;
        return human(h, message);
    }

    public Answer human(Answer.Human human, String message) {
        return steps.terminal(feature, Answer.HUMAN, withWarnings(message), human);
    }

    /** {@code stop} with a reason and no kind (1a's form). */
    public Answer stop(String message, String reason) {
        Answer a = steps.terminal(feature, Answer.STOP, withWarnings(message), null);
        a.reason = reason;
        return a;
    }

    /**
     * {@code stop} with its kind ({@code Answer.STOP_*}), the work it concerns and the commands the developer may choose
     * from (section 8.1).
     */
    public Answer stop(String kind, String message, String reason, String work, List<String> options) {
        Answer a = stop(message, reason);
        a.stop = new Answer.Stop(kind, work, options);
        return a;
    }

    /** Ends the run with an answer built elsewhere ({@code human}, {@code stop} or {@code done}); sets its ID. */
    public Answer end(Answer a) {
        a.message = withWarnings(a.message);
        a.feature = feature;
        if (a.stage == null) {
            a.stage = state().stage;
        }
        return steps.finish(feature, a);
    }

    // ---- answers that open a step ----

    /**
     * An {@code agent} answer. Runs the N-10 checks unless {@link #checkBeforeAgent} already passed in this call for
     * the same branch; a failure gives the {@code human} answer instead.
     */
    public Answer agent(AgentCall call) {
        String branch = call.branch != null ? call.branch : expectedBranch();
        if (!call.midRebase && (checkedBranch[0] == null || !checkedBranch[0].equals(branch == null ? "" : branch))) {
            Optional<Answer> pre = checkBeforeAgent(branch);
            if (pre.isPresent()) {
                return pre.get();
            }
        }
        FeatureState s = state();
        Answer a = Answer.of(Answer.AGENT, feature, s.stage, withWarnings(call.message));
        a.agent = new Answer.Agent();
        a.agent.name = call.agent;
        a.agent.model = call.model != null ? call.model : briefs().model(call.agent);
        a.agent.brief = call.brief;
        if (call.showRole) {
            a.agent.role = call.role;
        }
        a.agent.work = call.work;
        a.agent.attempt = call.attempt;
        a.agent.of = call.of;
        a.agent.escalated = call.escalated ? Boolean.TRUE : null;
        a.agent.reason = call.reason;
        a.progress = call.progress;
        GuardState.AgentStep guard = new GuardState.AgentStep(call.agent, call.role, s.stage, feature, call.work,
                lockedDocuments(s), call.unlocked);
        return steps.issue(this, a, call.role, call.data, guard, call.onIssue);
    }

    /**
     * 1a's question {@code ask} (no {@code type}): the developer's answer is recorded with {@code questions answer},
     * and the report is accepted once it is.
     */
    public Answer askQuestion(Question q, Consumer<FeatureState> onIssue) {
        FeatureState s = state();
        Answer a = Answer.of(Answer.ASK, feature, s.stage,
                withWarnings("Ask the developer " + q.id + " and record the answer."));
        a.ask = new Answer.Ask();
        a.ask.questionId = q.id;
        a.ask.question = q.question;
        a.ask.why = q.why;
        a.ask.recommended = q.recommended;
        a.ask.blocking = q.blocking;
        a.ask.stakes = q.stakes;
        a.ask.record = "aisdlc questions answer " + q.id + " --text-file " + featureRel() + "answer-" + q.id + ".txt"
                + featureFlag();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("question", q.id);
        return steps.issue(this, a, null, data, null, onIssue == null ? null : (st, x) -> onIssue.accept(st));
    }

    /**
     * A typed {@code ask} (section 8.1): {@code patch}, {@code files} or {@code tests}. The developer's choice comes
     * back with {@code step --after <id> --token <t> --choice <value> [--text-file <f>]} to this owner's
     * {@link StepOwner#afterChoice}.
     */
    public Answer askChoice(ChoiceCall call) {
        FeatureState s = state();
        Answer a = Answer.of(Answer.ASK, feature, s.stage, withWarnings(call.message));
        a.ask = new Answer.Ask();
        a.ask.type = call.type;
        a.ask.prompt = call.prompt;
        a.ask.detail = call.detail;
        a.ask.choices = new ArrayList<>(call.choices);
        a.id = Ids.stepId();
        a.ask.report = reportCommand(a);
        Map<String, Object> data = new LinkedHashMap<>(call.data);
        data.putIfAbsent("type", call.type);
        return steps.issue(this, a, null, data, null, call.onIssue);
    }

    /** The {@code ask.report} form for a choice: the text-file path is given when any choice needs a text. */
    private String reportCommand(Answer issued) {
        boolean text = issued.ask.choices.stream().anyMatch(Answer.Choice::needsText);
        return "aisdlc step --after " + issued.id + " --token <token> --choice <value>"
                + (text ? " --text-file " + engine.paths().rel(engine.paths().choiceFile(feature, issued.id)) : "")
                + featureFlag();
    }

    // ---- the calls ----

    /** What an {@code agent} answer needs. Set what applies; the rest stays out of the answer. */
    public static final class AgentCall {
        final String agent;
        final String role;
        final String brief;
        final String message;
        String model;
        boolean showRole = true;
        String work;
        Integer attempt;
        Integer of;
        boolean escalated;
        String reason;
        Answer.Progress progress;
        Map<String, Object> data = new LinkedHashMap<>();
        List<String> unlocked = List.of();
        String branch;
        BiConsumer<FeatureState, Answer> onIssue;
        boolean midRebase;

        /**
         * @param agent   the agent's qualified name ({@code aisdlc:planner}), from configuration
         * @param role    griller, planner, builder or reviewer: from the stage's purpose (O-37); it goes into
         *                {@code guard.json} and decides whether the agent's documents need a trailer (section 8.7)
         * @param brief   the brief's path relative to the repo root ({@link Briefs#write})
         * @param message one line for the developer
         */
        public AgentCall(String agent, String role, String brief, String message) {
            this.agent = agent;
            this.role = role;
            this.brief = brief;
            this.message = message;
        }

        /** The model; default: {@link Briefs#model} of the agent. */
        public AgentCall model(String m) {
            this.model = m;
            return this;
        }

        /** Leaves {@code agent.role} out of the answer (it still goes into {@code guard.json}); 1a's stages use it. */
        public AgentCall hideRole() {
            this.showRole = false;
            return this;
        }

        public AgentCall work(String w) {
            this.work = w;
            return this;
        }

        public AgentCall attempt(Integer n, Integer outOf, boolean isEscalated) {
            this.attempt = n;
            this.of = outOf;
            this.escalated = isEscalated;
            return this;
        }

        /** Why the run was opened (revise and late-answer runs). */
        public AgentCall reason(String r) {
            this.reason = r;
            return this;
        }

        public AgentCall progress(Answer.Progress p) {
            this.progress = p;
            return this;
        }

        /** Kept with the open step for the owner ({@link OpenStepView#data()}). Values must be JSON-friendly. */
        public AgentCall data(String key, Object value) {
            this.data.put(key, value);
            return this;
        }

        /** The documents this run may edit although they are locked ({@code guard.json} {@code unlocked}). */
        public AgentCall unlocked(List<String> docs) {
            this.unlocked = docs == null ? List.of() : List.copyOf(docs);
            return this;
        }

        /** The branch the agent must work on; default {@link StepContext#expectedBranch()}. */
        public AgentCall branch(String b) {
            this.branch = b;
            return this;
        }

        /**
         * The run settles a paused rebase (DD-33, {@link ConflictPath}): the N-10 checks are skipped, because in the middle
         * of a rebase HEAD is detached and the conflicted files are changed on purpose. {@link ConflictPath} checks the
         * rebase itself. Nothing else may use it.
         */
        AgentCall midRebase() {
            this.midRebase = true;
            return this;
        }

        /** A change to the state made in the same write that opens the step; gets the issued answer (with its ID). */
        public AgentCall onIssue(BiConsumer<FeatureState, Answer> c) {
            this.onIssue = c;
            return this;
        }
    }

    /** What a typed {@code ask} needs. */
    public static final class ChoiceCall {
        final String type;
        final String prompt;
        final String detail;
        final List<Answer.Choice> choices;
        final String message;
        Map<String, Object> data = new LinkedHashMap<>();
        BiConsumer<FeatureState, Answer> onIssue;

        /**
         * @param type    {@code Answer.ASK_PATCH}, {@code ASK_FILES} or {@code ASK_TESTS}
         * @param prompt  the question to the developer
         * @param detail  the plain difference, the file list or the test list
         * @param choices at least one; values unique
         * @param message one line for the developer
         */
        public ChoiceCall(String type, String prompt, String detail, List<Answer.Choice> choices, String message) {
            if (choices == null || choices.isEmpty()) {
                throw new IllegalArgumentException("a choice ask needs choices");
            }
            this.type = type;
            this.prompt = prompt;
            this.detail = detail;
            this.choices = List.copyOf(choices);
            this.message = message;
        }

        public ChoiceCall data(String key, Object value) {
            this.data.put(key, value);
            return this;
        }

        public ChoiceCall onIssue(BiConsumer<FeatureState, Answer> c) {
            this.onIssue = c;
            return this;
        }
    }

    /** The answer as a map (for the open step). */
    static Map<String, Object> asMap(Answer a) {
        return Json.mapper().convertValue(a, new TypeReference<LinkedHashMap<String, Object>>() { });
    }
}
