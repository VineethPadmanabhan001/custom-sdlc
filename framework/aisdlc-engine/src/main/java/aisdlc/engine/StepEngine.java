package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Feature;
import aisdlc.core.Ids;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.guard.GuardState;
import aisdlc.questions.Question;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.LongPredicate;

/**
 * {@code aisdlc step} (DD-19): the next single step, for every stage. The engine holds the order of steps; a front end
 * carries out the answer and reports back with {@link #after}.
 *
 * <p>Since slice 1b this class is a dispatcher (spec section 8.2). It keeps 1a's rules for open steps, tokens, leases,
 * runs and the guard file, then runs the {@link StepInterceptor}s of the {@link StepRegistry} in section 8.3's order,
 * then the {@link StageHandler} of the feature's stage. Reports, choices, abandons and expired leases go back to the
 * owner of the step ({@link StepOwner}).
 *
 * <p>Slice 1c adds what the UI's stage runner needs, in-process only (spec 6.3, 6.4, 6.6): a step issued to front end
 * {@code ui} records the UI's process ({@code openStep.pid}, N-5); {@link #attachSession} keeps the SDK session the step
 * runs in (DD-9, O-63); {@link #reissue} gives an open UI step a new token after the UI restarted (O-62). No command
 * calls these two, so an agent cannot reach them.
 */
public final class StepEngine {

    public static final String FRONT_CLI = "cli";
    public static final String FRONT_UI = "ui";

    /** The roles whose reported steps leave documents for the next documents commit (section 8.7). */
    private static final List<String> DOCUMENT_ROLES = List.of("griller", "planner");

    private final Engine engine;
    private final StepRegistry registry;
    private final Briefs briefs;
    private final Guards guards;
    /** Whether a process lives (the holder of a UI step); tests replace it with {@link #processCheck}. */
    private LongPredicate alive = StepEngine::processAlive;

    public StepEngine(Engine engine) {
        this(engine, StepRegistry.standard(engine));
    }

    public StepEngine(Engine engine, StepRegistry registry) {
        this.engine = engine;
        this.registry = registry;
        this.briefs = new Briefs(engine);
        this.guards = new Guards(engine);
    }

    Engine engine() {
        return engine;
    }

    /** For tests: how this engine tells whether the process that holds a UI step still runs. */
    StepEngine processCheck(LongPredicate check) {
        this.alive = check;
        return this;
    }

    static boolean processAlive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    public StepRegistry registry() {
        return registry;
    }

    Briefs briefs() {
        return briefs;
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
        return decide(feature, front, batch);
    }

    /** Records the report of a finished step, then answers as {@link #step} would (1a's form: no choice). */
    public Answer after(String feature, String id, String token, String frontEnd, boolean batch) {
        return after(feature, id, token, frontEnd, batch, AfterReport.NONE);
    }

    /**
     * Records the report of a finished step, then answers as {@link #step} would.
     *
     * <ul>
     *   <li>An agent step: its owner reads the agent's files ({@link StepOwner#afterAgent}); a problem is
     *       {@code stop} {@code invalid-result}.</li>
     *   <li>A question ask: accepted once {@code questions answer} recorded the answer.</li>
     *   <li>A typed ask: {@code report.choice} must be one of its choices, and a {@code needsText} choice needs
     *       {@code report.text}; then its owner records it ({@link StepOwner#afterChoice}).</li>
     * </ul>
     * A wrong or missing token is refused (exit 3) before anything else.
     */
    public Answer after(String feature, String id, String token, String frontEnd, boolean batch, AfterReport report) {
        FeatureState s = prepare(feature);
        FeatureState.OpenStep os = checkToken(feature, s, id, token);
        return afterChecked(feature, s, os, frontEnd, batch, report == null ? AfterReport.NONE : report);
    }

    /**
     * {@code step --after <id> --token <t> [--choice <v>] [--text-file <f>]} (O-2). The text file must be inside the
     * feature folder; it is read (UTF-8; a byte-order mark and the final line breaks dropped) once the token is
     * accepted, and deleted once the report is recorded. A text file that does not exist is ignored when the choice
     * needs no text.
     */
    public Answer after(String feature, String id, String token, String frontEnd, boolean batch, String choice,
                        Path textFile) {
        FeatureState s = prepare(feature);
        FeatureState.OpenStep os = checkToken(feature, s, id, token);
        if (textFile != null && choice == null) {
            throw AisdlcException.usage("--text-file goes with --choice <value>");
        }
        Path file = null;
        String text = null;
        if (textFile != null) {
            Path abs = textFile.isAbsolute() ? textFile : engine.root().resolve(textFile);
            OpenStepView view = OpenStepView.of(os);
            Answer.Choice c = view.isChoice() ? view.answer().ask.choice(choice) : null;
            boolean needs = c != null && c.needsText();
            if (Files.isRegularFile(abs) || needs) {
                file = fileInFeatureFolder(feature, textFile);
                text = readText(file);
            }
        }
        Answer a = afterChecked(feature, s, os, frontEnd, batch, AfterReport.choice(choice, text));
        if (file != null) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // the report is recorded; a file left behind is harmless
            }
        }
        return a;
    }

    private FeatureState.OpenStep checkToken(String feature, FeatureState s, String id, String token) {
        FeatureState.OpenStep os = s.openStep;
        if (os == null || id == null || !id.equals(os.id)) {
            throw AisdlcException.refused("no open step " + id + " for feature " + feature
                    + "; run `aisdlc step` to get the next one");
        }
        if (token == null || token.isBlank() || !Ids.sha256(token).equals(os.tokenSha256)) {
            throw AisdlcException.refused("the token is wrong or missing; the report of step " + id + " is refused");
        }
        return os;
    }

    private Answer afterChecked(String feature, FeatureState s, FeatureState.OpenStep os, String frontEnd, boolean batch,
                                AfterReport report) {
        String front = frontEnd == null ? os.frontEnd : front(frontEnd);
        OpenStepView view = OpenStepView.of(os);
        StepOwner owner = ownerOf(view);
        StepContext ctx = context(feature, front, batch, owner.key());
        boolean retroOnComplete = retroOnComplete(view, s);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("id", os.id);
        detail.put("kind", os.kind);
        if (view.work() != null) {
            detail.put("work", view.work());
        }
        String problem = null;
        List<Map<String, Object>> kept = List.of();
        if (view.isAsk() && !view.isChoice()) {
            if (report.choice() != null) {
                throw AisdlcException.usage("step " + os.id + " is a question: record the answer with "
                        + view.answer().ask.record + ", then report without --choice");
            }
            String qid = view.answer().ask.questionId;
            Optional<Question> q = engine.questions(feature).get(qid);
            if (q.isEmpty() || q.get().answer == null) {
                throw AisdlcException.refused("no answer is recorded for " + qid + " yet; record it first with: "
                        + view.answer().ask.record + " (or --accept-recommended), then report again");
            }
            detail.put("question", qid);
        } else if (view.isChoice()) {
            Answer.Ask ask = view.answer().ask;
            if (report.choice() == null || report.choice().isBlank()) {
                throw AisdlcException.usage("step " + os.id + " is a choice: report it with --choice <value> (one of "
                        + values(ask) + ")");
            }
            Answer.Choice c = ask.choice(report.choice());
            if (c == null) {
                throw AisdlcException.usage("'" + report.choice() + "' is not a choice of step " + os.id + "; the choices are "
                        + values(ask));
            }
            if (c.needsText() && (report.text() == null || report.text().isBlank())) {
                throw AisdlcException.usage("the choice '" + c.value + "' needs a text: write it to "
                        + engine.paths().rel(engine.paths().choiceFile(feature, os.id)) + " and add --text-file <that path>");
            }
            owner.afterChoice(ctx, view, report);
            detail.put("type", ask.type);
            detail.put("choice", c.value);
            if (report.text() != null) {
                detail.put("text", report.text());
            }
        } else {
            if (report.choice() != null) {
                throw AisdlcException.usage("step " + os.id + " is an agent step: report it without --choice");
            }
            DocumentVersions versions = new DocumentVersions(engine);
            List<DocumentVersions.Version> found = versions.written(feature, s, os, view.role());
            problem = owner.afterAgent(ctx, view, report);
            kept = versions.keep(feature, found);
            if (report.reportedModel() != null) {
                detail.put("reportedModel", report.reportedModel());
            }
            if (problem != null) {
                detail.put("problem", problem);
            }
        }
        String agentName = view.isAgent() && view.answer().agent != null ? view.answer().agent.name : null;
        boolean documents = view.isAgent() && DOCUMENT_ROLES.contains(view.role());
        String bad = problem;
        List<Map<String, Object>> written = kept;
        engine.store().update(feature, st -> {
            st.record(engine.clock(), "step.reported", detail);
            written.forEach(d -> st.record(engine.clock(), DocumentVersions.WRITTEN, d));
            st.openStep = null;
            if (documents && agentName != null && !st.documents.pendingAgents.contains(agentName)) {
                st.documents.pendingAgents.add(agentName);
            }
            if (bad == null && st.run != null) {
                st.run.leaseUntil = engine.clock().isoPlusMinutes(leaseMinutes());
            }
        });
        if (problem != null) {
            String who = agentName == null ? "agent" : agentName.substring(agentName.lastIndexOf(':') + 1);
            Answer stop = ctx.stop(Answer.STOP_INVALID_RESULT, "The " + who + "'s result is not valid.", problem, view.work(),
                    List.of());
            if (retroOnComplete) {
                guards.removeIfNoOpenFeature();
            }
            return stop;
        }
        FeatureState fresh = engine.store().read(feature);
        guards.write(fresh.run, null);
        Answer next = decide(feature, front, batch);
        if (retroOnComplete && !Answer.AGENT.equals(next.kind) && !Answer.ASK.equals(next.kind)) {
            guards.removeIfNoOpenFeature(); // the retro put them back on a complete feature (RetroService)
        }
        return next;
    }

    /** True for a retro step of a complete feature: the retro installed the repo's guards for it (slice 2). */
    private static boolean retroOnComplete(OpenStepView view, FeatureState s) {
        return view != null && RetroStage.KEY.equals(view.owner()) && Engine.isComplete(s);
    }

    private static String values(Answer.Ask ask) {
        return String.join(", ", ask.choices.stream().map(c -> c.value).toList());
    }

    private Path fileInFeatureFolder(String feature, Path given) {
        Path file = given.isAbsolute() ? given : engine.root().resolve(given);
        Path real;
        Path dir;
        try {
            if (!Files.isRegularFile(file)) {
                throw AisdlcException.usage("no such file: " + given);
            }
            real = file.toRealPath();
            Path featureDir = engine.paths().featureDir(Feature.require(feature));
            dir = Files.isDirectory(featureDir) ? featureDir.toRealPath() : featureDir.toAbsolutePath().normalize();
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + given + ": " + e.getMessage());
        }
        if (!real.startsWith(dir)) {
            throw AisdlcException.usage("--text-file must be inside the feature folder (" + engine.featureRel(feature) + ")");
        }
        // the file is deleted once read: only a choice file the driver wrote, never a document of the feature
        if (!dir.equals(real.getParent()) || !real.getFileName().toString().matches("choice-[^/\\\\]+\\.txt")) {
            throw AisdlcException.usage("--text-file must be a choice-<step id>.txt file directly in the feature folder ("
                    + engine.featureRel(feature) + "), not " + given);
        }
        return real;
    }

    /** The file's text without a byte-order mark and without the line breaks after the last word. */
    static String readText(Path file) {
        String s = TextFiles.read(file);
        if (s.startsWith("﻿")) {
            s = s.substring(1);
        }
        s = s.replaceAll("[\\r\\n]+$", "");
        if (s.isBlank()) {
            throw AisdlcException.usage("the text file is empty: " + file.getFileName());
        }
        return s;
    }

    // ---- the retro, again (slice 2, T-16) ----

    /**
     * {@code aisdlc retro} (slice 2, DD-32, T-16; spec 10.1): the retro at any time after stage 12, as one answer in the
     * form of {@link #step}'s. At stage 12 it is the stage's own step. On a complete feature (in mode understand once
     * stage 5 is done, O-115) the jar gathers the evidence again: with no signal that a reported retro run has not seen,
     * {@code done} "nothing new to review" and the evidence summary; otherwise an {@code agent} answer for
     * {@code aisdlc:retro}, whose report comes back with {@code step --after <id> --token <t>} as any agent step's. An open
     * step is shown again without its token, as {@code step} does.
     *
     * <p>Refused (exit 3) before stage 12 (mode understand: before it is complete), while a fix is open, and while
     * another feature's run is open.
     */
    public Answer retro(String feature, String frontEnd) {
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
        String why = RetroService.notYet(feature, s);
        if (why != null) {
            throw AisdlcException.refused(why + ". `aisdlc retro --evidence` shows the evidence so far.");
        }
        if (s.fix != null) {
            throw AisdlcException.refused("a fix of " + s.fix.phase + " is open (" + s.fix.phase + "-fix-" + s.fix.n
                    + "); finish it with `aisdlc step` first");
        }
        refuseWhenAnotherFeatureRuns(feature);
        if (!Engine.isComplete(s)) {
            return decide(feature, front, false); // stage 12: the stage's own step
        }
        RetroStage retro = registry.handler(Stages.RETRO) instanceof RetroStage r ? r : new RetroStage(engine);
        return retro.again(context(feature, front, false, retro.key()));
    }

    // ---- abandon ----

    /**
     * Ends an open run at once (human-only). The open agent step's tree is saved and restored, and nothing is counted
     * (N-20): an attempt by the {@link AttemptLoop} under {@code refs/aisdlc/attempts/<feature>/<work>/<n>-abandoned}, any other
     * agent step (griller, planner, reviewer) under {@code refs/aisdlc/attempts/<step id>/1-abandoned} when it changed
     * anything outside the feature and contract folders. With {@code adopt} the agent's work is kept and checked as if it had been
     * reported; for an attempt, the checks run at the next {@code step}.
     *
     * @return one line for people
     */
    public String abandon(String feature, boolean adopt) {
        FeatureState s = engine.store().read(feature);
        if (s.run == null && s.openStep == null) {
            return "Nothing to abandon: no run is open for " + feature + ".";
        }
        boolean retroOnComplete = s.openStep != null && retroOnComplete(OpenStepView.of(s.openStep), s);
        StringBuilder msg = new StringBuilder();
        if (s.openStep != null) {
            OpenStepView view = OpenStepView.of(s.openStep);
            StepOwner owner = ownerOf(view);
            StepContext ctx = context(feature, view.frontEnd() == null ? FRONT_CLI : view.frontEnd(), false, owner.key());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("id", view.id());
            detail.put("kind", view.kind());
            String event = "step.abandoned";
            if (view.isAgent()) {
                boolean attempt = AttemptLoop.isAttemptStep(view);
                if (!attempt && !keepsTree(view)) {
                    String ref = saveOutside(feature, view);
                    if (ref != null) {
                        detail.put("ref", ref);
                        msg.append("The agent changed files outside the feature folder; they are saved under ").append(ref)
                                .append(" and the tree is restored. ");
                    }
                }
                if (adopt) {
                    event = "step.adopted";
                    String problem = owner.afterAgent(ctx, view, AfterReport.NONE);
                    msg.append(problem == null ? "Kept the agent's work." : "Kept the agent's work, but: " + problem + ".");
                    if (attempt) {
                        msg.append(" The next `aisdlc step` checks it (the precheck runs then).");
                    }
                    if (DOCUMENT_ROLES.contains(view.role()) && view.answer().agent != null) {
                        String name = view.answer().agent.name;
                        engine.store().update(feature, st -> {
                            if (!st.documents.pendingAgents.contains(name)) {
                                st.documents.pendingAgents.add(name);
                            }
                        });
                    }
                } else if (attempt) {
                    msg.append("The attempt is saved and the tree restored; it does not count.");
                } else if (keepsTree(view)) {
                    msg.append("The files of the paused conflict are back as git left them; any other change the agent "
                            + "made is kept in a patch under .aisdlc/local/conflicts.");
                }
            } else if (view.isAsk()) {
                msg.append(view.isChoice() ? "The choice stays open." : "The question stays open.");
            }
            owner.onAbandon(ctx, view, adopt);
            String ev = event;
            engine.store().update(feature, st -> st.record(engine.clock(), ev, detail));
        }
        endRun(feature, "abandoned");
        engine.store().update(feature, st -> st.openStep = null);
        if (retroOnComplete) {
            guards.removeIfNoOpenFeature();
        }
        return ("Ended the open run of " + feature + ". " + msg.toString().trim() + " The next `aisdlc step` starts fresh.")
                .replace("  ", " ");
    }

    /**
     * DD-33: a resolver step of a paused rebase is not saved and restored here when it is abandoned or its lease runs
     * out: restoring files to HEAD in the middle of a rebase would lose the stopped commit's changes.
     * {@link ConflictPath#onAbandon} puts its files back instead.
     */
    private static boolean keepsTree(OpenStepView view) {
        return ConflictPath.KEY.equals(view.owner());
    }

    /**
     * For an agent step that is not an attempt: saves what changed outside the feature and contract folders under
     * {@code refs/aisdlc/attempts/<step id>/1-abandoned} and restores those files to HEAD. Null when nothing changed.
     */
    private String saveOutside(String feature, OpenStepView view) {
        return registry.attempts().saveAndRestoreOutside(feature, "refs/aisdlc/attempts/" + view.id() + "/1-abandoned");
    }

    // ---- the UI's session and resume (slice 1c: 6.4, 6.6; O-62, O-63) ----

    /**
     * Gives the open step a new token after the UI restarted (DD-17 "Resuming", O-62): the old token stops working, the
     * step's and the run's lease start again, the step is leased to process {@code pid}, and {@code step.reissued} is
     * recorded (never the token). The answer comes back as it was issued, with the new token.
     *
     * <p>Refused (exit 3) when no step is open (an expired lease ends the step first, as {@link #step} does), when the
     * step is held by the CLI, or when another UI process that is still running holds it. {@code frontEnd} must be
     * {@code ui}: only the UI's Resume button calls this, in-process. No command does, so an agent cannot get a token from
     * it (N-4).
     *
     * @param pid the process of the UI that resumes (its own: {@code ProcessHandle.current().pid()})
     */
    public Answer reissue(String feature, String frontEnd, long pid) {
        String front = front(frontEnd);
        if (!FRONT_UI.equals(front)) {
            throw AisdlcException.refused("only the UI re-issues an open step (its Resume button); the " + front
                    + " front end shows the open step again with `aisdlc step`");
        }
        FeatureState s = prepare(feature);
        String id = requireUiHolder(feature, s.openStep, null, pid, "resumed").id;
        String token = Ids.token();
        String lease = engine.clock().isoPlusMinutes(leaseMinutes());
        FeatureState written = engine.store().update(feature, st -> {
            FeatureState.OpenStep os = requireUiHolder(feature, st.openStep, id, pid, "resumed");
            Long before = os.pid;
            os.tokenSha256 = Ids.sha256(token);
            os.leaseUntil = lease;
            os.pid = pid;
            if (st.run != null) {
                st.run.leaseUntil = lease;
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("id", os.id);
            d.put("kind", os.kind);
            d.put("frontEnd", os.frontEnd);
            d.put("pid", pid);
            if (before != null && before != pid) {
                d.put("previousPid", before);
            }
            st.record(engine.clock(), "step.reissued", d);
        });
        if (written.run != null) {
            guards.write(written.run, guardStepOf(written));
        }
        Answer a = OpenStepView.of(written.openStep).answer();
        a.token = token;
        a.feature = feature;
        return a;
    }

    /**
     * Keeps the SDK session the UI runs an agent step in (DD-9, O-63): sets {@code openStep.sdkSessionId} and
     * {@code openStep.pid}, and records {@code step.session}, so the state holds every session of the step. Called once
     * the session is created, and again when a resume fails and a new session opens (6.4).
     *
     * <p>Refused (exit 3) unless {@code stepId} is the open step, an agent step leased to front end {@code ui}, and no
     * other UI process that is still running holds it. An empty session ID is a usage error (exit 2).
     */
    public void attachSession(String feature, String stepId, String sdkSessionId, long pid) {
        if (sdkSessionId == null || sdkSessionId.isBlank()) {
            throw AisdlcException.usage("attachSession needs the SDK session's ID");
        }
        engine.store().update(feature, st -> {
            FeatureState.OpenStep os = requireUiHolder(feature, st.openStep, stepId == null ? "" : stepId, pid,
                    "given a session");
            if (!Answer.AGENT.equals(os.kind)) {
                throw AisdlcException.refused("step " + os.id + " is an " + os.kind + " step; only an agent step runs in an "
                        + "SDK session");
            }
            os.sdkSessionId = sdkSessionId;
            os.pid = pid;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("id", os.id);
            d.put("sdkSessionId", sdkSessionId);
            d.put("pid", pid);
            st.record(engine.clock(), "step.session", d);
        });
    }

    /**
     * Renews the lease of the open UI step while the UI's stage runner works on it (review fix B2): the step's lease and
     * the run's start again, and {@code guard.json} is written again with the new lease and the same agent step. So the
     * guards never stand down while an agent of the UI still works. The runner calls this when it starts, retries or
     * resumes an agent turn, and again while the turn runs. Nothing is added to the history.
     *
     * <p>Refused (exit 3) unless {@code stepId} is the open step, leased to front end {@code ui}, with this token, and
     * not held by another UI process that is still running. Refused too once the step's lease has run out: the step is
     * over, and the next {@link #step} ends it and starts afresh. Nothing is written then. No command calls this, so an
     * agent cannot reach it.
     *
     * @param token the step's token, which only the runner that holds the step has
     * @param pid   the process of the UI that holds the step (its own)
     * @return the new end of the lease
     */
    public String renewLease(String feature, String stepId, String token, long pid) {
        String lease = engine.clock().isoPlusMinutes(leaseMinutes());
        FeatureState written = engine.store().update(feature, st -> {
            FeatureState.OpenStep os = requireUiHolder(feature, st.openStep, stepId == null ? "" : stepId, pid,
                    "renewed");
            if (token == null || token.isBlank() || !Ids.sha256(token).equals(os.tokenSha256)) {
                throw AisdlcException.refused("the token is wrong or missing; the lease of step " + os.id
                        + " is not renewed");
            }
            if (engine.clock().isExpired(os.leaseUntil)) {
                throw AisdlcException.refused("the lease of step " + os.id + " ran out at " + os.leaseUntil
                        + "; Run starts afresh");
            }
            os.leaseUntil = lease;
            if (st.run != null) {
                st.run.leaseUntil = lease;
            }
        });
        if (written.run != null) {
            guards.write(written.run, guardStepOf(written));
        }
        return lease;
    }

    /**
     * The open step when the UI process {@code pid} may take it: it is open ({@code id} null: any; else that one), leased
     * to front end {@code ui}, and not held by another UI process that still runs. Otherwise exit 3, with what holds it.
     */
    private FeatureState.OpenStep requireUiHolder(String feature, FeatureState.OpenStep os, String id, long pid,
                                                  String verb) {
        if (os == null || (id != null && !id.equals(os.id))) {
            throw AisdlcException.refused("no open step " + (id == null || id.isEmpty() ? "" : id + " ") + "for feature "
                    + feature + " to be " + verb + "; `step` gives the next one");
        }
        if (!FRONT_UI.equals(os.frontEnd)) {
            throw AisdlcException.refused("step " + os.id + " is running elsewhere: on the " + os.frontEnd + " front end since "
                    + os.issuedAt + " (lease until " + os.leaseUntil + "); the UI cannot take it over. If it is dead, a "
                    + "human can abandon it.");
        }
        if (os.pid != null && os.pid != pid && alive.test(os.pid)) {
            throw AisdlcException.refused("step " + os.id + " is held by another UI process (" + os.pid + ") that is still "
                    + "running, since " + os.issuedAt + "; close that UI, or abandon the step");
        }
        return os;
    }

    /**
     * The agent step {@code guard.json} keeps for the open step: the one it holds for the same run, else one built from
     * the open step (with no document unlocked: the stricter view). Null for an ask.
     */
    private GuardState.AgentStep guardStepOf(FeatureState s) {
        OpenStepView view = OpenStepView.of(s.openStep);
        if (view == null || !view.isAgent()) {
            return null;
        }
        GuardState current = GuardState.read(engine.root());
        if (current.present() && current.run() != null && s.run != null && s.run.id.equals(current.run().id())
                && current.agentStep() != null) {
            return current.agentStep();
        }
        Answer a = view.answer();
        return new GuardState.AgentStep(a.agent == null ? null : a.agent.name, view.role(), view.stage(), s.feature,
                view.work(), StepContext.lockedDocuments(s), List.of());
    }

    // ---- shared preparation ----

    private FeatureState prepare(String feature) {
        engine.store().read(feature);
        new StaleSync(engine).sync(feature);
        FeatureState s = engine.store().read(feature);
        if (s.openStep != null && engine.clock().isExpired(s.openStep.leaseUntil)) {
            OpenStepView view = OpenStepView.of(s.openStep);
            StepOwner owner = ownerOf(view);
            StepContext ctx = context(feature, view.frontEnd() == null ? FRONT_CLI : view.frontEnd(), false, owner.key());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("id", view.id());
            detail.put("kind", view.kind());
            detail.put("leaseUntil", view.leaseUntil());
            if (view.isAgent() && !AttemptLoop.isAttemptStep(view) && !keepsTree(view)) {
                String ref = saveOutside(feature, view);
                if (ref != null) {
                    detail.put("ref", ref);
                }
            }
            owner.onAbandon(ctx, view, false);
            boolean retroOnComplete = retroOnComplete(view, s);
            engine.store().update(feature, st -> {
                st.record(engine.clock(), "step.expired", detail);
                st.openStep = null;
            });
            endRun(feature, "lease expired");
            if (retroOnComplete) {
                guards.removeIfNoOpenFeature();
            }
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

    private StepContext context(String feature, String front, boolean batch, String owner) {
        return new StepContext(this, feature, front, batch, owner);
    }

    /** The owner of an open step; a step with an unknown owner goes to its stage's handler. */
    private StepOwner ownerOf(OpenStepView view) {
        StepOwner o = registry.owner(view.owner());
        if (o == null) {
            o = registry.handler(view.stage());
        }
        if (o == null) {
            throw AisdlcException.internal("no owner for step " + view.id() + " (" + view.owner() + ")");
        }
        return o;
    }

    // ---- deciding ----

    /** The interceptors in order (section 8.3), then the stage's handler; a complete feature is {@code done}. */
    private Answer decide(String feature, String front, boolean batch) {
        StepContext base = context(feature, front, batch, null);
        for (StepInterceptor i : registry.interceptors()) {
            Optional<Answer> a = i.before(base.withOwner(i.key()));
            if (a != null && a.isPresent()) {
                return a.get();
            }
        }
        FeatureState s = engine.store().read(feature);
        if (Engine.isComplete(s)) {
            String msg = FeatureState.MODE_UNDERSTAND.equals(s.mode)
                    ? "The feature is complete (mode understand). To go on to the plan, a human runs: aisdlc mode full. "
                    + "The retro runs on request: /aisdlc:retro."
                    : "The feature is complete. `aisdlc pr status` follows its PRs, and `aisdlc report --measures` builds "
                    + "the measures. `/aisdlc:retro` runs the retro again when new evidence comes.";
            // D-089: the last step of a finished feature is the cleanup of its scratch files, which the developer confirms
            if (Cleanup.finished(s)) {
                Cleanup.Plan plan = new Cleanup(engine).plan(feature);
                if (!plan.isEmpty()) {
                    return base.human(Cleanup.ACTION, "aisdlc cleanup " + feature, "The feature is finished: its PRs are "
                            + "merged or closed. One last step, the cleanup of what aisdlc left on this machine. "
                            + plan.text() + "\nRun aisdlc cleanup " + feature + " (in the web UI: Clean up on the features list).");
                }
                return base.done(msg + " Its scratch files are cleaned up.");
            }
            return base.done(msg + " When its PRs are merged or closed (aisdlc pr merged), the last step cleans up what "
                    + "aisdlc left on this machine.");
        }
        StageHandler h = registry.handler(s.stage);
        if (h == null) {
            return base.stop("No step is defined for stage " + s.stage + ".", "no handler for stage " + s.stage);
        }
        StepContext ctx = base.withOwner(h.key());
        h.prepare(ctx);
        return h.decide(ctx);
    }

    // ---- answers (used by StepContext) ----

    /** A human, stop or done answer: ends the driver run. */
    Answer terminal(String feature, String kind, String message, Answer.Human human) {
        FeatureState s = engine.store().read(feature);
        Answer a = Answer.of(kind, feature, s.stage, message);
        a.human = human;
        return finish(feature, a);
    }

    /** Gives a human, stop or done answer its ID and ends the run. */
    Answer finish(String feature, Answer a) {
        a.id = Ids.stepId();
        List<String> notices = notices(feature, a);
        if (!notices.isEmpty()) {
            engine.store().update(feature, st -> clearNotices(st, notices));
        }
        FeatureState s = engine.store().read(feature);
        if (s.run != null) {
            endRun(feature, a.kind);
        }
        return a;
    }

    private void endRun(String feature, String why) {
        String[] ended = new String[1];
        engine.store().update(feature, st -> {
            if (st.run != null) {
                ended[0] = st.run.id;
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("id", st.run.id);
                d.put("why", why);
                st.record(engine.clock(), "run.ended", d);
                st.run = null;
            }
        });
        guards.release(ended[0]);
    }

    /**
     * Issues an agent or ask answer: a token, an open step (with the owner's part), a run with a lease, and the guards'
     * view of it.
     */
    Answer issue(StepContext ctx, Answer a, String role, Map<String, Object> data, GuardState.AgentStep agentStep,
                 BiConsumer<FeatureState, Answer> extra) {
        String feature = ctx.feature();
        String front = ctx.front();
        String token = Ids.token();
        if (a.id == null) {
            a.id = Ids.stepId();
        }
        List<String> notices = notices(feature, a);
        int[] size = briefSize(a);
        int maxChars = engine.config().getInt("briefs.maxChars", 60000);
        boolean large = size != null && maxChars > 0 && size[0] > maxChars;
        if (large) {
            String line = "The brief is " + size[0] + " characters, over briefs.maxChars " + maxChars + ".";
            a.message = a.message == null || a.message.isBlank() ? line : a.message + "\n" + line;
        }
        Map<String, Object> shown = StepContext.asMap(a);
        shown.put(OpenStepView.ENGINE_KEY, OpenStepView.enginePart(ctx.owner(), role, data));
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
            clearNotices(st, notices);
            FeatureState.OpenStep os = new FeatureState.OpenStep();
            os.id = a.id;
            os.kind = a.kind;
            os.tokenSha256 = Ids.sha256(token);
            os.issuedAt = engine.clock().iso();
            os.leaseUntil = lease;
            os.frontEnd = front;
            if (FRONT_UI.equals(front)) {
                os.pid = ProcessHandle.current().pid(); // the UI runs the engine in its own process (N-5)
            }
            os.answer = shown;
            st.openStep = os;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("id", a.id);
            d.put("kind", a.kind);
            d.put("stage", a.stage);
            if (ctx.owner() != null) {
                d.put("owner", ctx.owner());
            }
            if (a.agent != null) {
                d.put("agent", a.agent.name);
                d.put("brief", a.agent.brief);
                if (a.agent.work != null) {
                    d.put("work", a.agent.work);
                }
                if (size != null) {
                    d.put("briefChars", size[0]);
                    d.put("briefLines", size[1]);
                }
            }
            if (a.ask != null) {
                if (a.ask.questionId != null) {
                    d.put("question", a.ask.questionId);
                }
                if (a.ask.type != null) {
                    d.put("type", a.ask.type);
                }
            }
            st.record(engine.clock(), "step.issued", d);
            if (large) {
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("id", a.id);
                b.put("brief", a.agent.brief);
                b.put("briefChars", size[0]);
                b.put("maxChars", maxChars);
                st.record(engine.clock(), BRIEF_LARGE, b);
            }
            if (extra != null) {
                extra.accept(st, a);
            }
        });
        guards.write(written.run, agentStep);
        a.token = token;
        return a;
    }

    /**
     * The knowledge notices waiting for the next answer (slice 2, DD-28: a knowledge gap, new knowledge since the
     * clarifications): appended to the answer's message, one line each. The caller clears them in its state write.
     */
    private List<String> notices(String feature, Answer a) {
        FeatureState s = engine.store().read(feature);
        if (s.knowledge == null || s.knowledge.notices.isEmpty()) {
            return List.of();
        }
        List<String> lines = List.copyOf(s.knowledge.notices);
        String text = String.join("\n", lines);
        a.message = a.message == null || a.message.isBlank() ? text : a.message + "\n" + text;
        return lines;
    }

    private static void clearNotices(FeatureState st, List<String> shown) {
        if (st.knowledge != null && !shown.isEmpty()) {
            st.knowledge.notices.removeAll(shown);
        }
    }

    /** History event: a brief over {@code briefs.maxChars} (slice 2, DD-31 rule 4). It warns; nothing refuses. */
    public static final String BRIEF_LARGE = "brief.large";

    /**
     * The size of the brief an agent answer hands out, {@code [characters, lines]}, or null when the answer has no brief
     * file (slice 2, DD-31 rule 4). The characters are those of the file as the agent reads it.
     */
    private int[] briefSize(Answer a) {
        if (a.agent == null || a.agent.brief == null) {
            return null;
        }
        java.nio.file.Path file = engine.root().resolve(a.agent.brief);
        if (!java.nio.file.Files.isRegularFile(file)) {
            return null;
        }
        String text = aisdlc.core.TextFiles.read(file);
        int lines = text.isEmpty() ? 0 : (int) text.chars().filter(c -> c == '\n').count() + (text.endsWith("\n") ? 0 : 1);
        return new int[] {text.length(), lines};
    }

    private Answer openAnswer(String feature, FeatureState s) {
        Answer a = OpenStepView.of(s.openStep).answer();
        a.token = null;
        a.open = true;
        a.feature = feature;
        return a;
    }

    /** Where a feature's agents work now: see {@link StepContext#expectedBranch()}. */
    public String expectedBranch(String feature) {
        return StepContext.expectedBranch(engine, engine.store().read(feature));
    }

    /** {@code docs/aisdlc/<feature>/choice-<step id>.txt}, relative to the repo root. */
    public String choiceFile(String feature, String stepId) {
        Paths p = engine.paths();
        return p.rel(p.choiceFile(feature, stepId));
    }
}
