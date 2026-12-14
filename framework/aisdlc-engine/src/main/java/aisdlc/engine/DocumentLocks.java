package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanInputs;
import aisdlc.plan.ReviseCheck;
import aisdlc.plan.RevisionEntry;
import aisdlc.questions.QuestionsFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The document locks (section 8.3 item 3, section 8.9; DD-20, N-9). Three feature documents are locked once their stage
 * is over: {@code clarifications.md} and {@code deviation-patches.yaml} when stage 5 is left, {@code plan.md} at the
 * plan PR's push (stage 7), or when stage 6 is left in quick mode (O-3). The accepted version of each is a git blob,
 * kept in {@code documents.<doc>.acceptedBlob}; the jar updates it whenever it accepts a change (a revise run, a
 * late-answer run, {@code state accept-edit}).
 *
 * <p>As an interceptor it starts the locks (so no stage handler has to), then answers {@code stop} {@code hand-edit}
 * when a locked document differs from its accepted version. Interceptors do not run while a step is open, so a run the
 * jar opened ({@link ReviseRuns}, {@link LateAnswers}) is never seen as a hand edit; its owner accepts the result before
 * the next step.
 *
 * <p><b>What counts as a change in {@code plan.md}.</b> The jar itself ticks boxes and writes {@code Finished by}
 * lines (WP19, through {@code PlanWriter}). Those are not hand edits, so {@link #fingerprint} leaves them out; the
 * accepted blob is refreshed to the current file when only they differ. (A hand-made tick is found by
 * {@link CheckboxCheck}, DD-5.)
 */
public final class DocumentLocks implements StepInterceptor {

    public static final String PLAN = "plan.md";
    public static final String CLARIFICATIONS = "clarifications.md";
    public static final String PATCHES = "deviation-patches.yaml";
    public static final List<String> NAMES = List.of(PLAN, CLARIFICATIONS, PATCHES);

    /** The history event that records a lock starting; for {@code clarifications.md} it lists the questions that existed. */
    public static final String LOCKED_EVENT = "documents.locked";

    private static final int DIFF_LINES = 200;

    private final Engine engine;

    public DocumentLocks(Engine engine) {
        this.engine = engine;
    }

    // ---- the interceptor ----

    @Override
    public Optional<Answer> before(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        if (!applies(s)) {
            return Optional.empty();
        }
        startLocks(feature, s);
        s = ctx.state();
        boolean reviseRetry = s.plan.pendingRevise != null && s.plan.pendingRevise.attempts > 0;
        Path planFile = engine.paths().planMd(feature);
        if (!reviseRetry && Files.isRegularFile(planFile)) {
            List<String> ticks = CheckboxCheck.unrecordedTicks(aisdlc.plan.PlanDoc.read(planFile), s);
            if (!ticks.isEmpty()) {
                return Optional.of(handTick(ctx, ticks));
            }
        }
        for (String doc : NAMES) {
            FeatureState.DocLock lock = lockOf(s, doc);
            if (lock.lockedAt == null) {
                continue;
            }
            if (PLAN.equals(doc) && s.plan.pendingRevise != null && s.plan.pendingRevise.attempts > 0) {
                continue; // a revise run's first attempt failed its checks; the second works on its text (ReviseRuns)
            }
            if (changedSinceAccepted(feature, s, doc)) {
                return Optional.of(handEdit(ctx, doc, lock));
            }
            if (PLAN.equals(doc)) {
                refreshPlanBlob(feature, doc, lock);
            }
        }
        return Optional.empty();
    }

    /** Locks apply to full and quick features that have left stage 5, until they are complete. */
    private static boolean applies(FeatureState s) {
        return !FeatureState.MODE_UNDERSTAND.equals(s.mode) && s.stage >= 6 && !Engine.isComplete(s);
    }

    private Answer handEdit(StepContext ctx, String doc, FeatureState.DocLock lock) {
        String feature = ctx.feature();
        String rel = rel(feature, doc);
        String diff = diffText(feature, doc, lock);
        String message = rel + " was changed by hand, outside a run the jar opened. It is locked (DD-20).";
        String reason = "The difference, accepted version (-) against the file now (+):\n" + diff
                + "\nPut the file back as it was, or accept the change on purpose with the command below. "
                + "Accepting records a plan revision.";
        List<String> options = List.of("revert " + rel + " to the accepted version (the lines marked - above)",
                "aisdlc state accept-edit " + rel + " --reason \"<why>\"" + ctx.featureFlag());
        return ctx.stop(Answer.STOP_HAND_EDIT, message, reason, null, options);
    }

    /** A tick in plan.md that the jar did not make (A5, DD-5): only the jar ticks a task, when it commits it. */
    private Answer handTick(StepContext ctx, List<String> ticks) {
        String rel = rel(ctx.feature(), PLAN);
        List<String> ids = ticks.stream().map(t -> t.substring(0, t.indexOf(' '))).toList();
        String message = rel + " has a tick the jar did not make: " + String.join(", ", ids) + ". Only the jar ticks a task, "
                + "when it commits it (DD-5).";
        String reason = "Ticked in " + rel + " with no done, by-hand or partial record in the state: " + String.join(", ", ticks)
                + ". Remove the tick (- [x] back to - [ ]). If the developer did the task, a human then runs "
                + "aisdlc task done <task> --by-hand.";
        List<String> options = new ArrayList<>();
        for (String id : ids) {
            options.add("remove the tick of " + id + " in " + rel);
        }
        return ctx.stop(Answer.STOP_HAND_EDIT, message, reason, null, options);
    }

    // ---- starting the locks ----

    private void startLocks(String feature, FeatureState s) {
        boolean clar = s.documents.clarifications.lockedAt == null;
        boolean plan = s.documents.plan.lockedAt == null && planLockDue(s);
        if (!clar && !plan) {
            return;
        }
        String at = engine.clock().iso();
        String clarAt = clar ? leftStage5At(s, at) : null;
        Map<String, String> blobs = new LinkedHashMap<>();
        if (clar) {
            blobs.put(CLARIFICATIONS, blobOf(feature, CLARIFICATIONS));
            blobs.put(PATCHES, blobOf(feature, PATCHES));
        }
        if (plan) {
            blobs.put(PLAN, pushedPlanBlob(feature, s));
        }
        List<String> questions = clar ? questionIds(feature) : List.of();
        engine.store().update(feature, st -> {
            Map<String, Object> detail = new LinkedHashMap<>();
            List<String> docs = new ArrayList<>();
            for (Map.Entry<String, String> e : blobs.entrySet()) {
                FeatureState.DocLock l = lockOf(st, e.getKey());
                if (l.lockedAt != null) {
                    continue;
                }
                l.acceptedBlob = e.getValue();
                l.lockedAt = PLAN.equals(e.getKey()) ? at : clarAt;
                docs.add(e.getKey());
            }
            if (docs.isEmpty()) {
                return;
            }
            detail.put("docs", docs);
            if (docs.contains(CLARIFICATIONS)) {
                detail.put("questions", questions);
            }
            st.record(engine.clock(), LOCKED_EVENT, detail);
        });
    }

    /** Full mode: the plan PR was prepared (pushed), or the PR stage was skipped past. Quick mode: stage 6 was left. */
    private static boolean planLockDue(FeatureState s) {
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return s.stage >= 7;
        }
        for (FeatureState.Pr pr : s.prs) {
            if ("plan".equals(pr.kind) && pr.preparedAt != null) {
                return true;
            }
        }
        return s.stage >= Stages.PHASE_FIRST;
    }

    /** The version of {@code plan.md} that was pushed with the plan PR, else the file as it is. */
    private String pushedPlanBlob(String feature, FeatureState s) {
        for (FeatureState.Pr pr : s.prs) {
            if ("plan".equals(pr.kind) && pr.headCommit != null) {
                Git.Result r = engine.git().exec("rev-parse", "--verify", "-q", pr.headCommit + ":" + rel(feature, PLAN));
                if (r.exitCode() == 0 && !r.out().isBlank()) {
                    return r.out().trim();
                }
            }
        }
        return blobOf(feature, PLAN);
    }

    /** When stage 5 was left, from the history; the time given when the history does not say (a skipped stage, a rebuilt state). */
    private static String leftStage5At(FeatureState s, String fallback) {
        for (int i = s.history.size() - 1; i >= 0; i--) {
            FeatureState.HistoryEntry h = s.history.get(i);
            Object from = h.detail == null ? null : h.detail.get("from");
            Object stage = h.detail == null ? null : h.detail.get("stage");
            if (("state.advance".equals(h.event) && from != null && "5".equals(String.valueOf(from)))
                    || (("stage.skipped".equals(h.event) || "state.skip".equals(h.event)) && stage != null
                    && "5".equals(String.valueOf(stage)))) {
                return h.at;
            }
        }
        return fallback;
    }

    private List<String> questionIds(String feature) {
        List<String> ids = new ArrayList<>();
        if (Files.isRegularFile(engine.paths().questionsJson(feature))) {
            QuestionsFile f = engine.questions(feature).load();
            f.questions.forEach(q -> ids.add(q.id));
        }
        return ids;
    }

    /** The jar's own ticks and Finished-by lines leave the file different from the accepted blob: take them in. */
    private void refreshPlanBlob(String feature, String doc, FeatureState.DocLock lock) {
        String now = blobOf(feature, doc);
        if (now != null && !now.equals(lock.acceptedBlob)) {
            engine.store().update(feature, st -> lockOf(st, doc).acceptedBlob = now);
        }
    }

    // ---- documents, blobs, fingerprints ----

    public static FeatureState.DocLock lockOf(FeatureState s, String doc) {
        return switch (doc) {
            case PLAN -> s.documents.plan;
            case CLARIFICATIONS -> s.documents.clarifications;
            case PATCHES -> s.documents.patches;
            default -> throw AisdlcException.internal("not a lockable document: " + doc);
        };
    }

    public Path path(String feature, String doc) {
        return switch (doc) {
            case PLAN -> engine.paths().planMd(feature);
            case CLARIFICATIONS -> engine.paths().clarificationsMd(feature);
            case PATCHES -> engine.paths().deviationPatches(feature);
            default -> throw AisdlcException.internal("not a lockable document: " + doc);
        };
    }

    /** The repo-relative path of a document. */
    public String rel(String feature, String doc) {
        return engine.paths().rel(path(feature, doc));
    }

    /** The lockable document a user-given file names ({@code plan.md}, or a path ending in it), else null. */
    public static String docNamed(String file) {
        if (file == null) {
            return null;
        }
        String f = file.replace('\\', '/');
        String last = f.substring(f.lastIndexOf('/') + 1);
        return NAMES.contains(last) ? last : null;
    }

    /** Stores the document as it is now as a git blob and returns its ID; null when the file does not exist. */
    public String blobOf(String feature, String doc) {
        Path file = path(feature, doc);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        return engine.git().run("hash-object", "-w", "--", rel(feature, doc)).out().trim();
    }

    /** The text of a blob; null for a null blob. */
    public String textOfBlob(String blob) {
        if (blob == null) {
            return null;
        }
        Git.Result r = engine.git().exec("cat-file", "blob", blob);
        if (r.exitCode() != 0) {
            throw AisdlcException.internal("the accepted version " + blob + " is not in the repo's object store: "
                    + r.err().trim());
        }
        return r.out();
    }

    /** The accepted text of a document, or null when none is accepted. */
    public String acceptedText(FeatureState s, String doc) {
        return textOfBlob(lockOf(s, doc).acceptedBlob);
    }

    /**
     * What is compared to find a hand edit: line endings normalised; for {@code plan.md}, tick boxes and
     * {@code Finished by} lines are left out, because the jar writes those.
     */
    public static String fingerprint(String doc, String text) {
        if (text == null) {
            return null;
        }
        String t = TextFiles.normalizeNewlines(text);
        if (!PLAN.equals(doc)) {
            return t;
        }
        StringBuilder sb = new StringBuilder();
        for (String line : t.split("\n", -1)) {
            if (line.matches("^\\s+[-*]\\s+Finished by\\s*:.*")) {
                continue;
            }
            sb.append(line.replaceFirst("^([-*]\\s+\\[)[xX]](.*)$", "$1 ]$2")).append('\n');
        }
        return sb.toString();
    }

    /** True when the document, as it is now, differs from its accepted version. A missing file equals a missing blob. */
    public boolean changedSinceAccepted(String feature, FeatureState s, String doc) {
        FeatureState.DocLock lock = lockOf(s, doc);
        Path file = path(feature, doc);
        String current = Files.isRegularFile(file) ? TextFiles.read(file) : null;
        String accepted = textOfBlob(lock.acceptedBlob);
        if (current == null || accepted == null) {
            return current != accepted;
        }
        return !fingerprint(doc, accepted).equals(fingerprint(doc, current));
    }

    /** Records the document as it is now as the accepted version. */
    public void accept(String feature, String doc) {
        String blob = blobOf(feature, doc);
        engine.store().update(feature, st -> lockOf(st, doc).acceptedBlob = blob);
    }

    /** Puts the accepted version of the document back in the file (deletes the file when none was accepted). */
    public void restore(String feature, String doc) {
        FeatureState s = engine.store().read(feature);
        String text = acceptedText(s, doc);
        Path file = path(feature, doc);
        try {
            if (text == null) {
                Files.deleteIfExists(file);
            } else {
                Files.createDirectories(file.getParent());
                Files.write(file, text.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot restore " + file + ": " + e.getMessage(), e);
        }
    }

    private String diffText(String feature, String doc, FeatureState.DocLock lock) {
        String accepted = textOfBlob(lock.acceptedBlob);
        Path file = path(feature, doc);
        Path tmp = engine.paths().localDir().resolve("accepted-" + doc);
        try {
            Files.createDirectories(tmp.getParent());
            Files.write(tmp, (accepted == null ? "" : accepted).getBytes(StandardCharsets.UTF_8));
            Path current = Files.isRegularFile(file) ? file : tmp;
            Git.Result r = engine.git().exec("diff", "--no-index", "--no-color", "--no-ext-diff", "--",
                    engine.paths().rel(tmp), engine.paths().rel(current));
            String[] lines = r.out().split("\n");
            StringBuilder sb = new StringBuilder();
            int shown = Math.min(lines.length, DIFF_LINES);
            for (int i = 0; i < shown; i++) {
                sb.append(lines[i]).append('\n');
            }
            if (lines.length > shown) {
                sb.append("... ").append(lines.length - shown).append(" more line(s)\n");
            }
            return sb.toString();
        } catch (IOException e) {
            return "(the difference could not be shown: " + e.getMessage() + ")\n";
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException e) {
                // a temp file left behind is harmless
            }
        }
    }

    /** The jar's version for the {@code AI-Framework} trailer. */
    static String version() {
        return Engine.class.getPackage().getImplementationVersion();
    }

    // ---- state accept-edit (O-4) ----

    /** What {@link #acceptEdit} did. {@code warnings} are what {@code check plan} reports about the accepted plan. */
    public record Accepted(String feature, String document, String revision, List<String> warnings, List<String> notes) {
    }

    /**
     * {@code aisdlc state accept-edit <file> --reason <r>} (human-only, O-4): keeps a hand edit of a locked document,
     * on purpose. It records a revision ({@code kind: hand-edit}) in the state and in the plan's revision log, and the
     * edited text becomes the accepted version. For {@code plan.md} the revise checks run first, except the
     * {@code Revision} key (section 8.9); a failure refuses the acceptance and changes nothing.
     */
    public Accepted acceptEdit(String feature, String file, String reason) {
        if (InputWatch.covers(file)) {
            // slice 2 (T-35): notes.md and inputs/ are watched as the locked documents are; no plan revision
            String note = new InputWatch(engine).acceptEdit(feature, file, reason);
            return new Accepted(feature, "inputs", null, List.of(), List.of(note));
        }
        String doc = docNamed(file);
        if (doc == null) {
            throw AisdlcException.usage("'" + file + "' is not a locked document; accept-edit takes plan.md, "
                    + "clarifications.md, deviation-patches.yaml, notes.md or a file under inputs/");
        }
        if (reason == null || reason.isBlank()) {
            throw AisdlcException.usage("state accept-edit needs --reason <why>");
        }
        FeatureState s = engine.store().read(feature);
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("a step is open (" + s.openStep.kind + " " + s.openStep.id
                    + "); report it, or a human ends it with `aisdlc step --abandon`");
        }
        FeatureState.DocLock lock = lockOf(s, doc);
        if (lock.lockedAt == null) {
            throw AisdlcException.usage(rel(feature, doc) + " is not locked yet; edit it freely");
        }
        if (!changedSinceAccepted(feature, s, doc)) {
            throw AisdlcException.usage(rel(feature, doc) + " has no change against its accepted version; nothing to accept");
        }
        String revId = ReviseRuns.nextRevisionId(s);
        List<String> added = List.of();
        List<String> changed = List.of();
        List<String> superseded = List.of();
        List<String> warnings = new ArrayList<>();
        if (PLAN.equals(doc)) {
            String revised = TextFiles.read(path(feature, PLAN));
            String base = ReviseRuns.withJarMarks(acceptedText(s, PLAN), revised, s);
            ReviseCheck.Options o = new ReviseCheck.Options(revId, null, null, false, false);
            ReviseCheck.Result r = ReviseCheck.check(base, revised, o, PlanInputs.gather(engine.root(), feature));
            if (!r.ok()) {
                throw AisdlcException.checkFailed("the edit of plan.md cannot be accepted:\n  - "
                        + String.join("\n  - ", r.messages()) + "\nFix the file, or put it back, and try again.");
            }
            r.warnings().forEach(w -> warnings.add(w.message()));
            added = r.added();
            changed = r.changed();
            superseded = r.superseded();
        }
        FeatureState.Revision rev = new FeatureState.Revision();
        rev.id = revId;
        rev.kind = "hand-edit";
        rev.reason = rel(feature, doc) + ": " + reason.strip();
        rev.by = "developer";
        rev.at = engine.clock().iso();
        rev.added = new ArrayList<>(added);
        rev.changed = new ArrayList<>(changed);
        rev.superseded = new ArrayList<>(superseded);
        List<String> notes = new ArrayList<>();
        // the log entry goes into plan.md; when plan.md itself is the accepted file, its blob follows
        Path planFile = path(feature, PLAN);
        boolean planWasClean = !PLAN.equals(doc) && Files.isRegularFile(planFile)
                && lockOf(s, PLAN).lockedAt != null && !changedSinceAccepted(feature, s, PLAN);
        if (Files.isRegularFile(planFile)) {
            new aisdlc.plan.PlanWriter(planFile).appendRevision(RevisionEntry.from(rev, null));
            notes.add("The revision " + revId + " was added to the revision log of plan.md.");
        }
        String acceptedBlob = blobOf(feature, doc);
        String planBlob = planWasClean ? blobOf(feature, PLAN) : null;
        engine.store().update(feature, st -> {
            lockOf(st, doc).acceptedBlob = acceptedBlob;
            if (planBlob != null) {
                lockOf(st, PLAN).acceptedBlob = planBlob;
            }
            st.plan.revisions.add(rev);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("revision", revId);
            d.put("document", doc);
            d.put("reason", reason.strip());
            st.record(engine.clock(), "document.accepted-edit", d);
        });
        if (PLAN.equals(doc)) {
            ReviseRuns.syncPhases(engine, feature);
            ReviseRuns.markSuperseded(engine, feature, superseded);
        }
        notes.add("The edited " + rel(feature, doc) + " is now the accepted version.");
        return new Accepted(feature, doc, revId, warnings, notes);
    }
}
