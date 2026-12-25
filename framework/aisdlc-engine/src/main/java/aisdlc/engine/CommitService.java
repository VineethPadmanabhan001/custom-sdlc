package aisdlc.engine;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckResult;
import aisdlc.build.ReportChecks;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import aisdlc.core.TreeState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code aisdlc commit} (DD-4, spec section 11.1): the one way code that is not a task gets committed (review fixes, phase
 * fixes, a fix finished by hand).
 *
 * <p><b>The rule.</b> A commit refuses code changes unless the last precheck on the current tree was green, so every commit
 * of code is a tree that passed. A commit that touches only {@code docs/aisdlc/} (the feature's documents, the contract
 * folder) needs no precheck. "The current tree" is the tree hash of section 9.2: it leaves out the feature's own folder.
 *
 * <p><b>What it stages.</b> With code changes: everything except the feature's folder and {@code .aisdlc/local}, which is
 * what the tree hash covers; the feature's documents stay for the documents commit (section 8.7), which carries their own
 * trailers. With documents only: the feature's folder and the contract folder.
 *
 * <p>The step loop calls {@link #commit(Request)} with the precheck result it has just obtained ({@link Request#trusted}),
 * which must be for the tree as it is; a person's {@code commit} command looks the result up in the precheck files.
 */
public final class CommitService {

    private final Engine engine;

    public CommitService(Engine engine) {
        this.engine = engine;
    }

    /**
     * What to commit.
     *
     * @param feature the feature
     * @param message the first line(s) of the commit message
     * @param trailers the AI trailer block, or null for a commit without one
     * @param trusted the precheck result the caller has just got for this tree, or null to look it up
     * @param alsoStage files of the feature folder to commit with the code (the phase fix's refreshed audit report, N-23),
     *                  relative to the repo root; empty for none
     */
    public record Request(String feature, String message, Trailers trailers, CheckRunner.CheckResult trusted,
                          List<String> alsoStage) {

        public Request(String feature, String message, Trailers trailers, CheckRunner.CheckResult trusted) {
            this(feature, message, trailers, trusted, List.of());
        }
    }

    /** What was committed. */
    public record Committed(String sha, boolean code, List<String> files) {
    }

    /** The version text for {@code AI-Framework}: the jar's, or {@code dev} when run from classes. */
    public static String version() {
        String v = CommitService.class.getPackage().getImplementationVersion();
        return v == null || v.isBlank() ? "dev" : v;
    }

    public Committed commit(Request req) {
        ConflictPath.refuseMidRebase(engine, "commit");
        String feature = req.feature();
        Git git = engine.git();
        String featureRel = engine.featureRel(feature);
        List<String> changed = new ArrayList<>();
        boolean code = false;
        for (Git.StatusEntry e : git.statusEntries()) {
            String p = e.path();
            if (p.startsWith(Paths.LOCAL_REL + "/")) {
                continue;
            }
            changed.add(p);
            if (!p.startsWith(Paths.DOCS_REL + "/")) {
                code = true;
            }
        }
        if (changed.isEmpty()) {
            throw AisdlcException.refused("nothing to commit: the tree has no changes");
        }
        if (code) {
            requireGreen(feature, req.trusted());
        }
        List<String> add = new ArrayList<>(List.of("add", "-A", "--", "."));
        if (code) {
            add.add(":(exclude)" + featureRel.replaceAll("/$", ""));
        } else {
            // documents only: the feature's folder and the contract folder, nothing else is changed
            add = new ArrayList<>(List.of("add", "-A", "--", Paths.DOCS_REL));
        }
        git.run(add.toArray(new String[0]));
        if (code && req.alsoStage() != null) {
            for (String extra : req.alsoStage()) {
                if (extra != null && (java.nio.file.Files.exists(engine.root().resolve(extra))
                        || !git.exec("ls-files", "--", extra).out().isBlank())) {
                    git.run("add", "-A", "--", extra);
                }
            }
        }
        List<String> staged = new ArrayList<>(List.of(git.run("diff", "--cached", "--name-only").out().split("\n")));
        staged.removeIf(String::isBlank);
        if (staged.isEmpty()) {
            throw AisdlcException.refused("nothing to commit: the changes are all in " + featureRel
                    + " and wait for the documents commit");
        }
        String text = req.trailers() == null ? req.message().stripTrailing() : req.trailers().appendTo(req.message());
        Path msg = engine.paths().localDir().resolve("commit-message.txt");
        TextFiles.write(msg, text + "\n");
        try {
            git.run("commit", "-q", "-F", msg.toString());
        } finally {
            try {
                Files.deleteIfExists(msg);
            } catch (java.io.IOException e) {
                // a message file left behind is harmless
            }
        }
        return new Committed(git.headCommit(), code, staged);
    }

    /**
     * {@code aisdlc commit} typed by a person. The message defaults from where the feature stands: in stage 9
     * {@code P1: review fixes, round 2}; with a phase fix open {@code P1: fixes from PR review} (on the phase's branch, with
     * the phase's audit report refreshed in the same commit, N-23; the next {@code step} pushes it); otherwise
     * {@code <feature>: changes}. When agents attempted that fix work, the commit carries {@code AI-Assisted: partial} and the
     * last attempt's agent and model, with the work's task ID (section 11.1: a fix finished by hand); with no agent attempt
     * it carries no trailer. In stage 9 a code commit counts as a fix: the next {@code step} starts a reviewer round.
     */
    public Committed commitByPerson(String feature, String message) {
        FeatureState s = engine.store().read(feature);
        String pid = "P" + Math.max(1, s.phase);
        String workId = null;
        String task = null;
        String text = message;
        boolean reviewFix = false;
        List<String> also = List.of();
        if (s.fix != null) {
            workId = s.fix.phase + "-fix-" + s.fix.n;
            task = workId;
            text = text != null ? text : s.fix.phase + ": fixes from PR review";
            also = FixPath.beforePersonsCommit(engine, feature, s);
        } else if (s.stage == 9) {
            int round = Math.max(1, ReviewFindings.read(engine.paths(), feature, pid).rounds.size());
            workId = ReviewStage.workId(pid);
            task = pid + "-review-" + round;
            text = text != null ? text : pid + ": review fixes, round " + round;
            reviewFix = true;
        }
        text = text != null ? text : feature + ": changes";
        Trailers trailers = null;
        FeatureState.Work w = workId == null ? null : s.work.get(workId);
        if (w != null && !w.attempts.isEmpty()) {
            FeatureState.Attempt last = w.attempts.get(w.attempts.size() - 1);
            trailers = Trailers.partial(last.agent, last.model, task, version());
        }
        Committed c = commit(new Request(feature, text, trailers, null, also));
        if (reviewFix && c.code()) {
            ReviewStage.noteFixCommitted(engine, feature, pid, c.sha());
        }
        if (s.fix != null && c.code()) {
            FixPath.noteFixCommitted(engine, feature, workId, c.sha(), w != null && !w.attempts.isEmpty());
        }
        return c;
    }

    // ---- the precheck rule ----

    private void requireGreen(String feature, CheckRunner.CheckResult trusted) {
        String now = new TreeState(engine.root()).hash(feature);
        if (trusted != null) {
            if (trusted.treeHash() != null && !trusted.treeHash().equals(now)) {
                throw AisdlcException.refused("the tree changed after precheck " + trusted.id()
                        + "; it is not committed. Run `aisdlc precheck`");
            }
            if (!trusted.isGreen() && !acceptedAll(engine.store().read(feature), trusted)) {
                throw AisdlcException.refused("precheck " + trusted.id() + " on this tree is " + trusted.result()
                        + "; code is committed only after a green one");
            }
            return;
        }
        FeatureState state = engine.store().read(feature);
        BuildStore store = new BuildStore(engine.paths());
        for (PrecheckResult r : store.recentPrechecks(feature, 100)) {
            if (!now.equals(r.treeHash)) {
                continue;
            }
            if (r.green()) {
                return;
            }
            if (r.redOnlyForAcceptance() && ReportChecks.evaluate(r.tests.skippedTests, r.tests.missingTests,
                    r.pom.testConfigChanges, state.acceptedSkips) == null) {
                return;
            }
            throw AisdlcException.refused("the last precheck on this tree (" + r.id + ") is " + r.result
                    + (r.failure == null ? "" : " (" + r.failure.kind + ": " + r.failure.summary + ")")
                    + ". Code is committed only after a green precheck: fix it, then run `aisdlc precheck`");
        }
        throw AisdlcException.refused("no precheck has run on the current tree. Code is committed only after a green one: "
                + "run `aisdlc precheck`");
    }

    /** A red result that only lists unaccepted items counts as green once each is in {@code acceptedSkips}. */
    private static boolean acceptedAll(FeatureState state, CheckRunner.CheckResult r) {
        if (!r.onlyUnaccepted()) {
            return false;
        }
        for (CheckRunner.Unaccepted u : r.unaccepted()) {
            if (state.acceptedSkips.stream().noneMatch(a -> u.id().equals(a.test))) {
                return false;
            }
        }
        return true;
    }
}
