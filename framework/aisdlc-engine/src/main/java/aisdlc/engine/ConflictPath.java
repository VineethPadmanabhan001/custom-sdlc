package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import aisdlc.vcs.GitCli;
import aisdlc.vcs.GitRemote;
import aisdlc.vcs.PushFailedException;
import aisdlc.vcs.Restack;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Help with merges (DD-33, design section 16.1): a rebase of {@code restack} or {@code sync} that {@link Restack} left
 * paused at a conflict. While the state's {@code conflict} is set, every {@code step} comes here first, after a running
 * precheck and a pending check, and before the locked-document checks: in the middle of a rebase the feature's files on
 * disk are an older commit's.
 *
 * <p><b>While the rebase is paused</b> ({@code resolving}), one stop at a time, the first that applies:
 * <ol>
 *   <li><b>Settled.</b> A file in content conflict that holds no conflict marker line any more (a line neither side
 *       had) is staged. When nothing is left open, the jar stages the whole tree (git refuses to go on while any change
 *       is unstaged, and a file the resolver made would be left out), commits the stop itself with its own author and
 *       message, an empty commit kept too, and the resolver named in {@link Trailers#CONFLICT_AGENT}, and continues
 *       the rebase. It may reach the next stop, or the end.</li>
 *   <li><b>A file git cannot merge line by line</b> (binary, or {@code -merge} in the repo's attributes): git writes no
 *       markers and leaves the new base's version, so the developer picks a side, an {@code ask} of type
 *       {@code conflict}.</li>
 *   <li><b>A file one side deleted</b> (git's {@code DU}, {@code UD}, {@code AU}, {@code UA}): an {@code ask} of type
 *       {@code conflict} with two choices, keep or delete. Both sides deleting it ({@code DD}) needs no one.</li>
 *   <li><b>An open question</b> the resolver recorded with {@code aisdlc conflict ask}: an {@code ask} of type
 *       {@code conflict}, with the recommended answer, the agent's options and "my own answer".</li>
 *   <li><b>A file the jar owns</b> (anything under {@code docs/aisdlc/}): {@code human} {@code resolve-conflict}.</li>
 *   <li><b>Too many runs</b>: {@code conflicts.idleRuns} runs that left markers and asked nothing, or three times as
 *       many runs in all at one stop: {@code stop}.</li>
 *   <li><b>Otherwise</b> the resolver ({@code agents.conflict}, role {@code builder}), brief {@value #TEMPLATE}.</li>
 * </ol>
 *
 * <p><b>After the last stop</b> ({@code checking}): the precheck on the new tip, not counted, its POM checks against the
 * new base. Green: {@link Restack#finishPaused} records the base, pushes with the lease and lets the phases above follow
 * (which may pause again). Red: work {@code P<n>-merge-<k>} through the {@link AttemptLoop}, brief {@value #FIX_TEMPLATE};
 * a green fix is committed with the AI trailer, then pushed the same way. The builder of a fix may ask too
 * ({@code conflict ask}); the question is asked before its next attempt. The guards are installed for every agent this
 * class starts, also on a complete feature.
 *
 * <p>The questions stay in the state's {@code conflict}, never in {@code questions.json}: an answer there after stage 5
 * is a late answer, and would start the griller and a plan revision. An abandoned resolver step is not saved and
 * restored by {@link StepEngine}, which would lose the stopped commit's changes; {@link #onAbandon} puts its conflicted
 * files back as git left them, and keeps its other changes in a patch.
 */
public final class ConflictPath implements StepInterceptor, AttemptOwner {

    /** The owner key of the steps this class issues. It is stored in open steps, so it must not change. */
    public static final String KEY = "ConflictPath";
    /** The resolver's brief. */
    public static final String TEMPLATE = "conflict-resolve";
    /** The brief of a fix after a red precheck. */
    public static final String FIX_TEMPLATE = "merge-fix";
    /** The work kind of a fix after a red precheck. */
    public static final String FIX_KIND = "merge-fix";

    /** History events. */
    static final String STOPPED = "conflict.stopped";
    static final String STAGED = "conflict.staged";
    static final String RUN = "conflict.run";
    static final String ASKED = "conflict.asked";
    static final String ANSWERED = "conflict.answered";
    static final String FILE_DECIDED = "conflict.file-decided";
    static final String REBASED = "conflict.rebased";
    static final String CHECKED = "conflict.checked";
    static final String FIX_COMMITTED = "conflict.fix-committed";
    static final String FIX_STARTED = "conflict.fix-started";
    static final String QUESTION = "conflict.question";
    static final String COMMITTED = "conflict.committed";
    static final String ABANDONED = "conflict.abandoned";

    /** The choices of a file one side deleted. */
    static final String KEEP = "keep";
    static final String DELETE = "delete";
    /** The choices of a question. */
    static final String RECOMMENDED = "recommended";
    static final String OWN = "own";
    static final String OPTION_PREFIX = "option-";
    /** The choices of a file git cannot merge line by line: the new base's version, or the replayed commit's. */
    static final String BASE = "base";
    static final String BRANCH = "branch";
    /** The {@code stop} of a question the builder of a merge fix records, after the rebase. */
    static final String CHECK_STOP = "check";

    /**
     * A line git writes at the start, the middle (diff3) or the end of a conflict: seven {@code <}, {@code |} or
     * {@code >}, alone or before a space. It counts only when neither side's version of the file has the same line.
     */
    private static final Pattern MARKER = Pattern.compile("^(<{7}|\\|{7}|>{7})(?:[ \\t].*)?$");
    /** The divider line; a Markdown heading underline looks the same, so a new one is only warned about. */
    private static final Pattern DIVIDER = Pattern.compile("^={7}$");
    private static final Pattern FIX_WORK = Pattern.compile("^(P\\d+|plan)-merge-(\\d+)$");
    /** How a paused restack goes on, in both front ends. */
    static final String GO_ON = "continue with /aisdlc:merge (in the web UI: Run on the stage page)";
    /** Each {@code rebase --continue} reaches the next stop or the end; a bound against a loop that makes no progress. */
    private static final int MAX_CONTINUES = 200;

    private final Engine engine;
    private final ProcessRunner git;

    public ConflictPath(Engine engine) {
        this(engine, ProcessRunner.system());
    }

    /** With another runner for git's processes (tests). */
    public ConflictPath(Engine engine, ProcessRunner git) {
        this.engine = engine;
        this.git = git;
    }

    @Override
    public String key() {
        return KEY;
    }

    /**
     * Refuses {@code what} while git has a rebase in progress in this clone (review W12): {@code state advance},
     * {@code commit}, {@code fix}, {@code start} and {@code pr open} would work on a half-rebased tree. Only {@code step}
     * (which comes here first), {@code conflict} and the read-only commands go on.
     */
    public static void refuseMidRebase(Engine engine, String what) {
        if (Restack.rebaseInProgress(new GitCli(engine.root(), ProcessRunner.system()))) {
            throw AisdlcException.refused(what + " does not run while a rebase is paused in this clone (a restack or sync "
                    + "stopped at a conflict). Finish it first: type /aisdlc:merge in Copilot CLI, or press Run on the "
                    + "feature's stage page in the web UI. Or give up with `aisdlc conflict undo`");
        }
    }

    /** A {@link Restack} of this repo, as {@code aisdlc restack} makes it, with the pause on. */
    static Restack restack(Engine engine, String feature, ProcessRunner git) {
        Config cfg = engine.config();
        GitRemote remote = new GitRemote(new GitCli(engine.root(), git), cfg.getString("branches.remote", "origin"),
                cfg.getString("branches.prefix", "aisdlc"), feature);
        return new Restack(engine.store(), new GitCli(engine.root(), git), engine.git(), remote)
                .pauseOnConflict(Restack.helpOn(cfg.getString("conflicts.help", "on")));
    }

    private GitCli cli() {
        return new GitCli(engine.root(), git);
    }

    // ---- the interceptor ----

    @Override
    public Optional<Answer> before(StepContext ctx) {
        for (int i = 0; i < 20; i++) {
            FeatureState.Conflict c = ctx.state().conflict;
            if (c == null) {
                return Optional.empty();
            }
            Next next = FeatureState.Conflict.CHECKING.equals(c.status) ? checking(ctx, c) : resolving(ctx, c);
            if (next.answer != null) {
                return Optional.of(next.answer);
            }
            if (!next.again) {
                return Optional.empty();
            }
        }
        throw AisdlcException.internal("the paused restack of " + ctx.feature() + " made no progress; run `aisdlc conflict status`");
    }

    /** What one pass gave: an answer, or look again (the state moved on), or nothing more to do here. */
    private record Next(Answer answer, boolean again) {
        static Next of(Answer a) {
            return new Next(a, false);
        }

        static final Next AGAIN = new Next(null, true);
        static final Next DONE = new Next(null, false);
    }

    // ---- resolving: the rebase is paused ----

    private Next resolving(StepContext ctx, FeatureState.Conflict c) {
        GitCli cli = cli();
        if (!Restack.rebaseInProgress(cli)) {
            return rebaseGone(ctx, c, cli);
        }
        for (int n = 0; n < MAX_CONTINUES; n++) {
            Files3 f = classify(cli, c);
            // 1. stage what is settled
            List<String> settled = new ArrayList<>();
            for (String file : f.text) {
                if (!f.marked.contains(file)) {
                    settled.add(file);
                }
            }
            List<String> bothDeleted = f.bothDeleted;
            if (!settled.isEmpty() || !bothDeleted.isEmpty()) {
                stage(cli, settled, bothDeleted);
                warnDividers(ctx, settled);
                ctx.record(STAGED, AttemptLoop.detail("phase", c.phase, "commit", c.stop, "files", settled, "deleted",
                        bothDeleted));
                continue;
            }
            if (f.marked.isEmpty() && f.binary.isEmpty() && f.deleteKind.isEmpty()) {
                String before = c.stop;
                Optional<Answer> problem = continueRebase(ctx, c, cli);
                if (problem.isPresent()) {
                    return Next.of(problem.get());
                }
                FeatureState.Conflict now = ctx.state().conflict;
                if (now == null || FeatureState.Conflict.CHECKING.equals(now.status)) {
                    return Next.AGAIN;
                }
                if (Objects.equals(now.stop, before)) {
                    throw AisdlcException.internal("the rebase of " + c.branch + " stayed at " + shortSha(before)
                            + "; run `aisdlc conflict status`");
                }
                c = now;
                continue;
            }
            // 2. a file git cannot merge line by line: the developer picks a side
            if (!f.binary.isEmpty()) {
                return Next.of(askBinary(ctx, c, f.binary.get(0)));
            }
            // 3. a file one side deleted: the developer decides
            if (!f.deleteKind.isEmpty()) {
                return Next.of(askDeleted(ctx, c, f.deleteKind.get(0), f.kinds.get(f.deleteKind.get(0))));
            }
            // 4. an open question of this stop
            Optional<FeatureState.ConflictQuestion> open = openQuestion(c, c.stop);
            if (open.isPresent()) {
                return Next.of(askQuestion(ctx, c, open.get()));
            }
            // 5. a file the jar owns
            List<String> owned = new ArrayList<>();
            for (String file : f.marked) {
                if (jarOwned(file)) {
                    owned.add(file);
                }
            }
            if (!owned.isEmpty()) {
                return Next.of(ctx.human("resolve-conflict", "aisdlc conflict status" + ctx.featureFlag(), "The paused "
                        + "rebase of " + c.branch + " (" + phaseText(c.phase) + ") has a conflict in " + String.join(", ", owned)
                        + ". aisdlc owns " + (owned.size() == 1 ? "that file" : "those files") + ", so no agent may edit "
                        + (owned.size() == 1 ? "it" : "them") + ". Settle " + (owned.size() == 1 ? "it" : "them") + " by hand: "
                        + "remove the conflict markers so that both sides' changes hold. Then " + GO_ON + ". To give up: "
                        + "`aisdlc conflict undo`."));
            }
            // 6. too many runs at this stop
            int max = Math.max(1, engine.config().getInt("conflicts.idleRuns", 2));
            if (c.idleRuns >= max || c.runs >= 3 * max) {
                String why = c.idleRuns >= max ? "The resolver ran " + c.idleRuns + " times at this conflict of " + c.branch
                        + " without settling " + String.join(", ", f.marked) + " or asking a question."
                        : "The resolver ran " + c.runs + " times at this conflict of " + c.branch + " and has not settled "
                        + String.join(", ", f.marked) + ".";
                return Next.of(ctx.stop(Answer.STOP_ATTEMPTS_EXHAUSTED, why, "Settle the files by hand: remove the conflict "
                        + "markers so that both sides' changes hold. Then " + GO_ON + ": aisdlc continues the rebase. Or give "
                        + "up with `aisdlc conflict undo`.", null, List.of("settle " + String.join(", ", f.marked)
                        + " by hand, then /aisdlc:merge", "aisdlc conflict undo")));
            }
            // 7. the resolver
            return Next.of(resolver(ctx, c, f.marked));
        }
        throw AisdlcException.internal("the rebase of " + c.branch + " made no progress after " + MAX_CONTINUES + " steps");
    }

    /**
     * The files of this stop, by what they need: {@code text}, unmerged files git can merge line by line; {@code marked},
     * the files that still hold a conflict marker line, those of {@code text} and any file of this stop that was staged
     * with its markers; {@code binary}, unmerged files git could not merge line by line; the deleted kinds.
     */
    private record Files3(List<String> text, List<String> marked, List<String> binary, List<String> deleteKind,
                          List<String> bothDeleted, Map<String, String> kinds) {
    }

    /** Sorts the unmerged entries of {@code git status} by git's two letters, and reads the files for markers. */
    private Files3 classify(GitCli cli, FeatureState.Conflict c) {
        List<String> text = new ArrayList<>();
        List<String> marked = new ArrayList<>();
        List<String> binary = new ArrayList<>();
        List<String> deleteKind = new ArrayList<>();
        List<String> bothDeleted = new ArrayList<>();
        Map<String, String> kinds = new LinkedHashMap<>();
        for (Git.StatusEntry e : engine.git().statusEntries()) {
            String xy = e.xy();
            if (!unmerged(xy)) {
                continue;
            }
            kinds.put(e.path(), xy);
            switch (xy) {
                case "UU", "AA" -> {
                    if (notMergeable(cli, e.path())) {
                        binary.add(e.path());
                    } else {
                        text.add(e.path());
                        if (hasMarkers(e.path())) {
                            marked.add(e.path());
                        }
                    }
                }
                case "DD" -> bothDeleted.add(e.path());
                default -> deleteKind.add(e.path());
            }
        }
        // a file of this stop that was staged with its markers left (git add by hand, or by an agent) is still open
        for (String file : c.files) {
            if (!kinds.containsKey(file) && !marked.contains(file) && hasMarkers(file)) {
                marked.add(file);
            }
        }
        return new Files3(text, marked, binary, deleteKind, bothDeleted, kinds);
    }

    private static boolean unmerged(String xy) {
        return xy.equals("DD") || xy.equals("AU") || xy.equals("UD") || xy.equals("UA") || xy.equals("DU")
                || xy.equals("AA") || xy.equals("UU");
    }

    /**
     * True when git could not merge the file line by line, so it wrote no markers and left the new base's version (review
     * W2): the file holds a NUL byte in its first 8000, or the repo's attributes set {@code merge} to unset or binary.
     */
    private boolean notMergeable(GitCli cli, String rel) {
        Path p = engine.root().resolve(rel);
        if (Files.isRegularFile(p)) {
            try (var in = Files.newInputStream(p)) {
                byte[] head = in.readNBytes(8000);
                for (byte b : head) {
                    if (b == 0) {
                        return true;
                    }
                }
            } catch (java.io.IOException e) {
                return true;
            }
        }
        String attr = cli.tryOut("check-attr", "merge", "--", rel).orElse("");
        String value = attr.substring(attr.lastIndexOf(':') + 1).strip();
        return value.equals("unset") || value.equals("binary");
    }

    /**
     * True when the file in the working tree holds a conflict marker line that neither side's version has (a missing
     * file holds none). A fixture or a document that really has such a line in both sides does not count.
     */
    boolean hasMarkers(String rel) {
        return !newLines(rel, MARKER).isEmpty();
    }

    /** The lines of the working file that match {@code pattern} and are in neither {@code HEAD}'s nor the stop's version. */
    private List<String> newLines(String rel, Pattern pattern) {
        Path p = engine.root().resolve(rel);
        List<String> found = new ArrayList<>();
        if (!Files.isRegularFile(p)) {
            return found;
        }
        String text;
        try {
            text = Files.readString(p, java.nio.charset.StandardCharsets.ISO_8859_1);
        } catch (java.io.IOException e) {
            return List.of("(unreadable)");
        }
        for (String line : text.split("\n", -1)) {
            String l = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            if (pattern.matcher(l).matches()) {
                found.add(l);
            }
        }
        if (found.isEmpty()) {
            return found;
        }
        java.util.Set<String> sides = new java.util.HashSet<>();
        for (String rev : List.of("HEAD", "REBASE_HEAD")) {
            var r = engine.git().exec("show", rev + ":" + rel);
            if (r.exitCode() == 0) {
                for (String line : r.out().split("\n", -1)) {
                    sides.add(line.endsWith("\r") ? line.substring(0, line.length() - 1) : line);
                }
            }
        }
        found.removeIf(sides::contains);
        return found;
    }

    /** A settled file with a divider line that neither side had: warned, never blocked (a Markdown heading looks the same). */
    private void warnDividers(StepContext ctx, List<String> settled) {
        for (String file : settled) {
            if (!newLines(file, DIVIDER).isEmpty()) {
                ctx.warn(file + " has a line of seven = signs that neither side had. Check that it is not a leftover "
                        + "conflict marker before the pull request merges.");
            }
        }
    }

    private static boolean jarOwned(String rel) {
        return rel.startsWith(Paths.DOCS_REL + "/");
    }

    private void stage(GitCli cli, List<String> files, List<String> deleted) {
        List<String> add = new ArrayList<>();
        List<String> rm = new ArrayList<>(deleted);
        for (String f : files) {
            if (Files.exists(engine.root().resolve(f))) {
                add.add(f);
            } else {
                rm.add(f);
            }
        }
        if (!add.isEmpty()) {
            run(cli, prepend(List.of("add", "--"), add));
        }
        if (!rm.isEmpty()) {
            run(cli, prepend(List.of("rm", "-q", "--cached", "--ignore-unmatch", "--"), rm));
        }
    }

    private static String[] prepend(List<String> head, List<String> rest) {
        List<String> all = new ArrayList<>(head);
        all.addAll(rest);
        return all.toArray(String[]::new);
    }

    private static void run(GitCli cli, String... args) {
        var r = cli.run(args);
        if (!r.ok()) {
            throw AisdlcException.internal("git " + String.join(" ", args) + " failed: " + GitCli.message(r));
        }
    }

    /**
     * Commits the settled stop and continues the rebase (review W1, W16). The whole tree is staged first: git refuses
     * {@code rebase --continue} while any change is unstaged, and a file the resolver created would be left out. The jar
     * commits the stop itself, with the replayed commit's author and message ({@code -C}): git would drop a commit that
     * came out empty, with its task trailer, and the agents that settled it are added as {@link Trailers#CONFLICT_AGENT}.
     * The rebase then ends (status {@code checking}) or stops at the next conflict (a new stop); anything else is a
     * {@code stop}, never a loop.
     */
    private Optional<Answer> continueRebase(StepContext ctx, FeatureState.Conflict c, GitCli cli) {
        run(cli, "add", "-A");
        String stopSha = cli.tryOut("rev-parse", "--verify", "-q", "REBASE_HEAD").orElse(null);
        if (stopSha != null) {
            boolean empty = cli.run("diff", "--cached", "--quiet").ok();
            var made = cli.run("commit", "-q", "--no-verify", "--allow-empty", "-C", stopSha);
            if (!made.ok()) {
                return Optional.of(ctx.stop(Answer.STOP_INFRASTRUCTURE, "git could not commit the settled conflict of "
                        + c.branch + ".", Briefs.oneLine(GitCli.message(made)) + ". `git status` shows the tree. Fix the "
                        + "cause, then " + GO_ON + ", or give up with `aisdlc conflict undo`.", null,
                        List.of("aisdlc conflict undo")));
            }
            if (!c.agents.isEmpty()) {
                String message = engine.git().exec("log", "-1", "--format=%B", "HEAD").out();
                Path file = engine.paths().localDir().resolve("conflict-message-" + c.n + ".txt");
                TextFiles.write(file, Trailers.withConflictAgents(message, c.agents));
                var amend = cli.run("commit", "-q", "--no-verify", "--allow-empty", "--amend", "-F", file.toString());
                try {
                    Files.deleteIfExists(file);
                } catch (java.io.IOException e) {
                    // .aisdlc/local is git-excluded; a file left there is harmless
                }
                if (!amend.ok()) {
                    ctx.warn("aisdlc could not name the resolver in the commit " + shortSha(engine.git().headCommit())
                            + " (" + Briefs.oneLine(GitCli.message(amend)) + "). The feature's history names it.");
                }
            }
            String made2 = engine.git().headCommit();
            List<String> agents = new ArrayList<>(c.agents);
            ctx.record(COMMITTED, AttemptLoop.detail("phase", c.phase, "stop", stopSha, "commit", made2, "empty", empty,
                    "agents", agents));
            if (empty) {
                ctx.warn("Commit " + shortSha(stopSha) + " (" + subject(stopSha) + ") came out empty after the conflict: "
                        + c.ontoName + " has its change already. aisdlc kept it, empty, so its task stays on record.");
            }
        }
        var r = cli.run("rebase", "--continue");
        if (r.ok() && !Restack.rebaseInProgress(cli)) {
            String tip = engine.git().headCommit();
            ctx.update(st -> {
                st.conflict.status = FeatureState.Conflict.CHECKING;
                st.conflict.files = new ArrayList<>();
                st.conflict.agents = new ArrayList<>();
                st.record(engine.clock(), REBASED, AttemptLoop.detail("phase", c.phase, "branch", c.branch, "commit", tip));
            });
            return Optional.empty();
        }
        if (!Restack.rebaseInProgress(cli)) {
            return Optional.of(ctx.stop(Answer.STOP_INFRASTRUCTURE, "git ended the rebase of " + c.branch + " in an unexpected "
                    + "way.", Briefs.oneLine(GitCli.message(r)) + ". Look at the branch with `git log`, then " + GO_ON
                    + ", or give up with `aisdlc conflict undo`.", null, List.of("aisdlc conflict undo")));
        }
        List<String> unmerged = Restack.conflictedFiles(cli);
        String stop = cli.tryOut("rev-parse", "--verify", "-q", "REBASE_HEAD").orElse(null);
        if (unmerged.isEmpty() || Objects.equals(stop, stopSha)) {
            return Optional.of(ctx.stop(Answer.STOP_INFRASTRUCTURE, "git could not continue the rebase of " + c.branch + ".",
                    Briefs.oneLine(GitCli.message(r)) + ". `git status` shows what is left. Settle it by hand (git add, then "
                    + "git rebase --continue), then " + GO_ON + ". Or give up with `aisdlc conflict undo`.", null,
                    List.of("aisdlc conflict undo")));
        }
        ctx.update(st -> {
            FeatureState.Conflict x = st.conflict;
            x.stop = stop;
            x.files = new ArrayList<>(unmerged);
            x.runs = 0;
            x.idleRuns = 0;
            x.agents = new ArrayList<>();
            st.record(engine.clock(), STOPPED, AttemptLoop.detail("phase", c.phase, "commit", stop, "files", unmerged));
        });
        return Optional.empty();
    }

    /** The rebase is no longer in progress although it was paused: someone finished it, or aborted it, by hand. */
    private Next rebaseGone(StepContext ctx, FeatureState.Conflict c, GitCli cli) {
        String tip = cli.branchTip(c.branch).orElse(null);
        if (tip != null && !tip.equals(c.savedTip) && cli.isAncestor(c.onto, tip)) {
            ctx.update(st -> {
                st.conflict.status = FeatureState.Conflict.CHECKING;
                st.conflict.files = new ArrayList<>();
                st.record(engine.clock(), REBASED, AttemptLoop.detail("phase", c.phase, "branch", c.branch, "commit", tip,
                        "by", "developer"));
            });
            if (!c.branch.equals(engine.git().currentBranch())) {
                cli.run("checkout", "-q", c.branch);
            }
            return Next.AGAIN;
        }
        Restack.Undone u = restack(engine, ctx.feature(), git).undo(ctx.feature());
        return Next.of(ctx.human("restack", "aisdlc restack" + ctx.featureFlag(), "The paused rebase of " + u.branch()
                + " is no longer in progress, and the branch is not on " + c.ontoName + ": it was aborted by hand. aisdlc "
                + "cleared the paused restack. Run `aisdlc restack` (or `aisdlc sync`) again when you are ready."));
    }

    // ---- the asks ----

    private Answer askDeleted(StepContext ctx, FeatureState.Conflict c, String file, String xy) {
        String commit = "commit " + shortSha(c.stop);
        String who = switch (xy) {
            case "DU" -> c.ontoName + " deleted it, and " + commit + " changed it";
            case "UD" -> commit + " deleted it, and " + c.ontoName + " changed it";
            case "AU" -> c.ontoName + " added it, and " + commit + " has no copy of it";
            case "UA" -> commit + " added it, and " + c.ontoName + " has no copy of it";
            default -> "one side deleted it";
        };
        String keep = switch (xy) {
            case "DU" -> "Keep it, with the change of " + commit;
            case "UD" -> "Keep it, with the change of " + c.ontoName;
            case "AU" -> "Keep the file " + c.ontoName + " added";
            case "UA" -> "Keep the file " + commit + " added";
            default -> "Keep the file as it is in the tree";
        };
        String delete = switch (xy) {
            case "DU" -> "Delete it, as " + c.ontoName + " did";
            case "UD" -> "Delete it, as " + commit + " did";
            default -> "Delete the file";
        };
        List<Answer.Choice> choices = List.of(choice(KEEP, keep, false), choice(DELETE, delete, false));
        String changed = c.stop == null ? "" : engine.git().exec("show", "--stat", "--format=", c.stop, "--", file).out().strip();
        StepContext.ChoiceCall call = new StepContext.ChoiceCall(Answer.ASK_CONFLICT, "Keep or delete " + file + "?",
                "While " + c.branch + " (" + phaseText(c.phase) + ") is rebased onto " + c.ontoName + ": " + who + ". "
                        + "Commit " + shortSha(c.stop) + ": " + subject(c.stop) + "."
                        + (changed.isEmpty() ? "" : "\nWhat that commit changed in it: " + changed)
                        + "\nTo look at both sides: git show " + shortSha(c.stop) + " -- " + file + ", and git log -3 "
                        + c.ontoName + " -- " + file,
                choices, "A paused rebase of " + c.branch + " needs your decision on " + file + ".")
                .data("file", file).data("kind", "deleted");
        return ctx.askChoice(call);
    }

    /** A file git could not merge line by line (review W2): the developer picks the new base's version or the branch's. */
    private Answer askBinary(StepContext ctx, FeatureState.Conflict c, String file) {
        List<Answer.Choice> choices = List.of(choice(BASE, "Take the version on " + c.ontoName, false),
                choice(BRANCH, "Take this branch's version, from commit " + shortSha(c.stop), false));
        StepContext.ChoiceCall call = new StepContext.ChoiceCall(Answer.ASK_CONFLICT, "Which version of " + file + "?",
                "While " + c.branch + " (" + phaseText(c.phase) + ") is rebased onto " + c.ontoName + ", both sides changed "
                        + file + ", and git cannot merge it line by line (a binary file, or one the repo's attributes mark "
                        + "so). Git kept " + c.ontoName + "'s version for now. Commit " + shortSha(c.stop) + ": "
                        + subject(c.stop) + ".\nTo keep something else, put the file you want in place yourself, run "
                        + "git add " + file + ", then " + GO_ON + ".",
                choices, "A paused rebase of " + c.branch + " needs your decision on " + file + ".")
                .data("file", file).data("kind", "binary");
        return ctx.askChoice(call);
    }

    /** The first unanswered question asked at {@code stop}. */
    private static Optional<FeatureState.ConflictQuestion> openQuestion(FeatureState.Conflict c, String stop) {
        for (FeatureState.ConflictQuestion q : c.questions) {
            if (q.answer == null && Objects.equals(q.stop, stop)) {
                return Optional.of(q);
            }
        }
        return Optional.empty();
    }

    private Answer askQuestion(StepContext ctx, FeatureState.Conflict c, FeatureState.ConflictQuestion q) {
        List<Answer.Choice> choices = new ArrayList<>();
        if (q.recommended != null && !q.recommended.isBlank()) {
            choices.add(choice(RECOMMENDED, "Recommended: " + q.recommended, false));
        }
        for (int i = 0; i < q.options.size(); i++) {
            choices.add(choice(OPTION_PREFIX + (i + 1), q.options.get(i), false));
        }
        choices.add(choice(OWN, "My own answer", true));
        StringBuilder detail = new StringBuilder();
        if (q.why != null && !q.why.isBlank()) {
            detail.append("Why it matters: ").append(q.why).append('\n');
        }
        if (q.file != null && !q.file.isBlank()) {
            detail.append("File: ").append(q.file).append('\n');
        }
        if (CHECK_STOP.equals(q.stop)) {
            detail.append("Asked by the builder that makes ").append(c.branch).append(" build again after taking in ")
                    .append(c.ontoName).append('.');
        } else {
            detail.append("Rebasing ").append(c.branch).append(" (").append(phaseText(c.phase)).append(") onto ")
                    .append(c.ontoName).append(", commit ").append(shortSha(c.stop)).append(": ").append(subject(c.stop))
                    .append('.');
        }
        String asker = CHECK_STOP.equals(q.stop) ? "The builder" : "The resolver";
        StepContext.ChoiceCall call = new StepContext.ChoiceCall(Answer.ASK_CONFLICT, q.id + ": " + q.question,
                detail.toString(), choices, asker + " asks " + q.id + " about the paused rebase of " + c.branch + ".")
                .data("question", q.id).data("kind", "question");
        call.onIssue = (st, a) -> {
            for (FeatureState.ConflictQuestion x : st.conflict.questions) {
                if (x.id.equals(q.id) && x.askedAt == null) {
                    x.askedAt = engine.clock().iso();
                }
            }
            st.record(engine.clock(), ASKED, AttemptLoop.detail("id", q.id, "phase", c.phase, "commit", c.stop, "question",
                    q.question, "recommended", q.recommended, "options", new ArrayList<>(q.options)));
        };
        return ctx.askChoice(call);
    }

    private static Answer.Choice choice(String value, String label, boolean needsText) {
        Answer.Choice ch = new Answer.Choice();
        ch.value = value;
        ch.label = label;
        ch.needsText = needsText ? Boolean.TRUE : null;
        return ch;
    }

    @Override
    public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
        Map<String, Object> data = step.data();
        Object kind = data.get("kind");
        FeatureState.Conflict c = ctx.state().conflict;
        if (c == null) {
            throw AisdlcException.refused("no restack is paused at a conflict any more");
        }
        if ("binary".equals(kind)) {
            String file = String.valueOf(data.get("file"));
            GitCli cli = cli();
            if (BASE.equals(report.choice())) {
                run(cli, "checkout", "--ours", "--", file); // in a rebase, "ours" is the branch being rebased onto
            } else if (BRANCH.equals(report.choice())) {
                run(cli, "checkout", "--theirs", "--", file);
            } else {
                throw AisdlcException.usage("choose base or branch");
            }
            run(cli, "add", "--", file);
            ctx.record(FILE_DECIDED, AttemptLoop.detail("file", file, "choice", report.choice(), "kind", "binary", "phase",
                    c.phase, "commit", c.stop, "onto", c.ontoName));
            return;
        }
        if ("deleted".equals(kind)) {
            String file = String.valueOf(data.get("file"));
            GitCli cli = cli();
            if (KEEP.equals(report.choice())) {
                if (Files.exists(engine.root().resolve(file))) {
                    run(cli, "add", "--", file);
                } else {
                    run(cli, "rm", "-q", "--cached", "--ignore-unmatch", "--", file);
                }
            } else if (DELETE.equals(report.choice())) {
                run(cli, "rm", "-q", "-f", "--ignore-unmatch", "--", file);
            } else {
                throw AisdlcException.usage("choose keep or delete");
            }
            ctx.record(FILE_DECIDED, AttemptLoop.detail("file", file, "choice", report.choice(), "phase", c.phase, "commit",
                    c.stop));
            return;
        }
        String id = String.valueOf(data.get("question"));
        String choice = report.choice();
        ctx.update(st -> {
            FeatureState.ConflictQuestion q = find(st.conflict, id);
            if (q == null) {
                throw AisdlcException.refused("the conflict has no question " + id);
            }
            String answer;
            if (RECOMMENDED.equals(choice)) {
                answer = q.recommended;
            } else if (OWN.equals(choice)) {
                answer = report.text() == null ? "" : report.text().strip();
            } else if (choice != null && choice.startsWith(OPTION_PREFIX)) {
                int i = Integer.parseInt(choice.substring(OPTION_PREFIX.length())) - 1;
                if (i < 0 || i >= q.options.size()) {
                    throw AisdlcException.usage("no such option: " + choice);
                }
                answer = q.options.get(i);
            } else {
                throw AisdlcException.usage("no such choice: " + choice);
            }
            if (answer == null || answer.isBlank()) {
                throw AisdlcException.usage("the answer to " + id + " is empty");
            }
            q.choice = choice;
            q.answer = answer;
            q.answeredAt = engine.clock().iso();
            st.conflict.idleRuns = 0;
            st.record(engine.clock(), ANSWERED, AttemptLoop.detail("id", id, "choice", choice, "phase", st.conflict.phase,
                    "question", q.question, "answer", answer));
        });
    }

    private static FeatureState.ConflictQuestion find(FeatureState.Conflict c, String id) {
        if (c == null) {
            return null;
        }
        for (FeatureState.ConflictQuestion q : c.questions) {
            if (q.id.equals(id)) {
                return q;
            }
        }
        return null;
    }

    // ---- the resolver ----

    private Answer resolver(StepContext ctx, FeatureState.Conflict c, List<String> files) {
        String feature = ctx.feature();
        Map<String, String> v = new LinkedHashMap<>();
        v.put("phase", c.phase);
        v.put("branch", c.branch);
        v.put("onto", c.ontoName);
        v.put("files", bullets(files));
        v.put("commit", commitText(c.stop));
        v.put("baseCommits", baseCommits(c, files));
        v.put("questions", questionsText(c));
        v.put("run", String.valueOf(c.runs + 1));
        String brief = ctx.briefs().write(TEMPLATE, feature, v);
        String agent = engine.config().getString("agents.conflict", "aisdlc:resolver");
        int asked = c.questions.size();
        guards(ctx);
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "builder", brief, "Run the resolver on the brief: "
                + "settle the conflict in " + String.join(", ", files) + " while " + c.branch + " is rebased onto "
                + c.ontoName + " (run " + (c.runs + 1) + " at this stop). After the last conflict, the full build runs, "
                + "which can take many minutes.")
                .data("questionsBefore", asked)
                .data("commit", c.stop == null ? "" : c.stop)
                .data("files", new ArrayList<>(files))
                .midRebase();
        return ctx.agent(call);
    }

    /** The guards for an agent this class starts: a complete feature had them removed (review W4). */
    private void guards(StepContext ctx) {
        if (Engine.isComplete(ctx.state())) {
            new Guards(engine).install();
        }
    }

    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        FeatureState.Conflict c = ctx.state().conflict;
        if (c == null) {
            return null;
        }
        Answer.Agent issued = step.answer() == null ? null : step.answer().agent;
        String model = report != null && report.reportedModel() != null ? report.reportedModel()
                : issued == null ? null : issued.model;
        String who = (issued == null || issued.name == null ? engine.config().getString("agents.conflict", "aisdlc:resolver")
                : issued.name) + (model == null || model.isBlank() ? "" : " (" + model + ")");
        Map<String, Object> data = step.data();
        int before = data.get("questionsBefore") instanceof Number n ? n.intValue() : c.questions.size();
        List<String> files = new ArrayList<>();
        if (data.get("files") instanceof List<?> l) {
            l.forEach(x -> files.add(String.valueOf(x)));
        }
        List<String> left = new ArrayList<>();
        for (String f : files) {
            if (hasMarkers(f)) {
                left.add(f);
            }
        }
        boolean asked = c.questions.size() > before;
        List<String> also = new ArrayList<>();
        for (Git.StatusEntry e : engine.git().statusEntries()) {
            if (!unmerged(e.xy()) && e.xy().charAt(1) != ' ' && !files.contains(e.path())
                    && !e.path().startsWith(".aisdlc/")) {
                also.add(e.path());
            }
        }
        boolean idle = !left.isEmpty() && !asked;
        int settled = files.size() - left.size();
        ctx.update(st -> {
            st.conflict.runs++;
            if (idle) {
                st.conflict.idleRuns++;
            }
            if ((settled > 0 || !also.isEmpty()) && !st.conflict.agents.contains(who)) {
                st.conflict.agents.add(who);
            }
            st.record(engine.clock(), RUN, AttemptLoop.detail("phase", c.phase, "commit", c.stop, "agent", who, "settled",
                    settled, "settledFiles", files.stream().filter(x -> !left.contains(x)).toList(), "left", left,
                    "asked", st.conflict.questions.size() - before, "alsoChanged", also));
        });
        if (!also.isEmpty()) {
            ctx.warn("The resolver also changed " + String.join(", ", also) + ", which were not in conflict. The precheck "
                    + "after the rebase checks them.");
        }
        return null;
    }

    /**
     * An abandoned or expired resolver step (review W9). {@link StepEngine} does not save and restore its tree, which
     * would lose the stopped commit's changes. Here its conflicted files go back as git left them, markers and all
     * ({@code git checkout -m}), and the other files it changed go back to what the rebase staged; their changes are kept
     * in a patch under {@code .aisdlc/local/conflicts/}. New files are left in place and named. With {@code adopt} the
     * work is kept.
     */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (adopt || !step.isAgent() || ctx.state().conflict == null) {
            return;
        }
        GitCli cli = cli();
        if (!Restack.rebaseInProgress(cli)) {
            return;
        }
        List<String> files = new ArrayList<>();
        if (step.data().get("files") instanceof List<?> l) {
            l.forEach(x -> files.add(String.valueOf(x)));
        }
        List<String> unmergedNow = Restack.conflictedFiles(cli);
        List<String> back = new ArrayList<>();
        for (String f : files) {
            if (unmergedNow.contains(f) && cli.run("checkout", "-m", "--", f).ok()) {
                back.add(f);
            }
        }
        List<String> other = new ArrayList<>();
        List<String> made = new ArrayList<>();
        for (Git.StatusEntry e : engine.git().statusEntries()) {
            if (unmerged(e.xy()) || files.contains(e.path()) || e.path().startsWith(".aisdlc/")) {
                continue;
            }
            if (e.xy().equals("??")) {
                made.add(e.path());
            } else if (e.xy().charAt(1) != ' ') {
                other.add(e.path());
            }
        }
        String patch = null;
        if (!other.isEmpty()) {
            List<String> diff = new ArrayList<>(List.of("diff", "--binary", "--"));
            diff.addAll(other);
            Path file = engine.paths().localDir().resolve("conflicts").resolve(ctx.feature() + "-" + step.id() + ".patch");
            TextFiles.write(file, engine.git().exec(diff.toArray(String[]::new)).out());
            List<String> restore = new ArrayList<>(List.of("checkout", "--"));
            restore.addAll(other);
            cli.run(restore.toArray(String[]::new));
            patch = engine.paths().rel(file);
        }
        ctx.record(ABANDONED, AttemptLoop.detail("step", step.id(), "restored", back, "otherFiles", other, "patch", patch,
                "newFiles", made));
    }

    // ---- checking: the rebase is complete ----

    private Next checking(StepContext ctx, FeatureState.Conflict c) {
        String feature = ctx.feature();
        if (c.fixWork != null) {
            FeatureState.Work w = ctx.state().work.get(c.fixWork);
            if (w != null && w.commit != null && !"open".equals(w.status) && !"stopped".equals(w.status)) {
                return finish(ctx, c);
            }
            if (w != null && "stopped".equals(w.status)) {
                // the attempts are spent: the developer fixes by hand and commits; check that tree
                String head = engine.git().headCommit();
                if (head != null && !head.equals(w.startCommit)) { // a tree checked before reuses its result
                    CheckRunner.CheckResult r = precheck(ctx, c);
                    if (r == null || r.isPending()) {
                        return Next.of(runPrecheck(ctx));
                    }
                    ctx.record(CHECKED, AttemptLoop.detail("phase", c.phase, "precheck", r.id(), "result", r.result(), "by",
                            "developer", "commit", head));
                    if (r.isGreen()) {
                        return finish(ctx, c);
                    }
                    // review W10: say that the developer's fix was checked, not the old "attempts failed"
                    return Next.of(ctx.stop(Answer.STOP_CHECK_FAILED, "Your fix of " + c.branch + " is checked: the full "
                            + "build is still " + r.result() + ".", Briefs.oneLine(r.summary()) + ". Fix it, commit it with "
                            + "git, then " + GO_ON + ": it checks again. Or give up with `aisdlc conflict undo`.", c.fixWork,
                            List.of("fix the build on " + c.branch + ", commit it, then /aisdlc:merge",
                                    "aisdlc conflict undo")));
                }
            }
            Optional<FeatureState.ConflictQuestion> open = openQuestion(c, CHECK_STOP);
            if (open.isPresent()) {
                return Next.of(askQuestion(ctx, c, open.get()));
            }
            guards(ctx);
            return Next.of(ctx.attempts().next(ctx, fixSpec(c)));
        }
        if (!c.branch.equals(engine.git().currentBranch())) {
            List<String> dirty = engine.git().statusPorcelain();
            if (!dirty.isEmpty()) {
                return Next.of(ctx.human("commit-or-stash", "git stash push --include-untracked", "The restack of "
                        + c.branch + " waits for its precheck, but the tree has changes. Commit or stash them; then aisdlc "
                        + "switches to " + c.branch + "."));
            }
            cli().run("checkout", "-q", c.branch);
        }
        CheckRunner.CheckResult r = precheck(ctx, c);
        if (r == null || r.isPending()) {
            return Next.of(runPrecheck(ctx));
        }
        ctx.update(st -> {
            st.conflict.precheck = r.id();
            st.record(engine.clock(), CHECKED, AttemptLoop.detail("phase", c.phase, "precheck", r.id(), "result", r.result()));
        });
        if (r.isInfrastructure()) {
            return Next.of(ctx.stop(Answer.STOP_INFRASTRUCTURE, "The precheck after the restack of " + c.branch + " failed "
                    + "before it could judge the code (" + r.failureKind() + ").", Briefs.oneLine(r.summary()) + ". Fix the "
                    + "cause (for example the Maven mirror or the JDK), then run `aisdlc step` again: it checks again.", null,
                    List.of("aisdlc step", "aisdlc conflict undo")));
        }
        if (r.isGreen()) {
            return finish(ctx, c);
        }
        String work = c.phase + "-merge-" + nextFix(ctx.state(), c.phase);
        ctx.update(st -> {
            st.conflict.fixWork = work;
            st.record(engine.clock(), FIX_STARTED, AttemptLoop.detail("phase", c.phase, "work", work, "precheck",
                    r.id()));
        });
        FeatureState.Conflict now = ctx.state().conflict;
        guards(ctx);
        return Next.of(ctx.attempts().next(ctx, fixSpec(now)));
    }

    private Answer runPrecheck(StepContext ctx) {
        return ctx.human("run-precheck", "aisdlc precheck" + ctx.featureFlag(), "The precheck runs outside the step here "
                + "(precheck.inStep is false). Run it in a terminal; it can take many minutes. Then " + GO_ON + ": "
                + "aisdlc reads its result for the restacked branch.");
    }

    /** The precheck on the tree now, not counted, with the POM checks against the new base. */
    private CheckRunner.CheckResult precheck(StepContext ctx, FeatureState.Conflict c) {
        String feature = ctx.feature();
        String hash = ctx.trees().hash(feature);
        ctx.update(st -> {
            FeatureState.Mechanical m = new FeatureState.Mechanical();
            m.kind = "precheck";
            m.startedAt = engine.clock().iso();
            m.pid = ProcessHandle.current().pid();
            st.mechanical = m;
        });
        try {
            return ctx.registry().checkRunner().run(new CheckRunner.CheckRequest(feature, null, 0, null, c.onto, hash, false));
        } finally {
            ctx.update(st -> st.mechanical = null);
        }
    }

    private static int nextFix(FeatureState s, String phase) {
        int max = 0;
        for (String id : s.work.keySet()) {
            Matcher m = FIX_WORK.matcher(id);
            if (m.matches() && m.group(1).equals(phase)) {
                max = Math.max(max, Integer.parseInt(m.group(2)));
            }
        }
        return max + 1;
    }

    /** Green: the base is recorded, the branch pushed with the lease, and the phases above follow (they may pause again). */
    private Next finish(StepContext ctx, FeatureState.Conflict c) {
        String feature = ctx.feature();
        Restack.Result r;
        try {
            r = restack(engine, feature, git).finishPaused(feature);
        } catch (PushFailedException e) {
            return Next.of(ctx.stop(Answer.STOP_INFRASTRUCTURE, "The restack of " + c.branch + " is checked green, but the "
                    + "branch could not be pushed.", Briefs.oneLine(e.getMessage()), null, e.staleLease()
                    ? List.of("aisdlc conflict undo") : List.of("/aisdlc:merge (pushes again)", "aisdlc conflict undo")));
        } catch (AisdlcException e) {
            return Next.of(ctx.stop(Answer.STOP_CHECK_FAILED, "The restack of " + c.branch + " could not be finished.",
                    Briefs.oneLine(e.getMessage()), null, List.of("aisdlc conflict undo")));
        }
        if (r.paused() != null) {
            ctx.warn("Restacked " + c.phase + " (" + c.branch + ") onto " + c.ontoName + (r.moved().get(0).pushed()
                    ? " and pushed it." : "."));
            return Next.AGAIN;
        }
        StringBuilder line = new StringBuilder("The restack is done: ");
        List<String> parts = new ArrayList<>();
        for (Restack.Moved m : r.moved()) {
            parts.add(m.phase() + " onto " + m.onto() + (m.pushed() ? " (pushed)" : ""));
        }
        line.append(String.join(", ", parts)).append('.');
        r.retargets().forEach(n -> line.append(' ').append(n.text()));
        r.notes().forEach(n -> line.append(' ').append(n));
        ctx.warn(line.toString());
        if (Engine.isComplete(ctx.state())) {
            new Guards(engine).removeIfNoOpenFeature();
        }
        return Next.DONE;
    }

    // ---- the merge fix (AttemptOwner) ----

    @Override
    public AttemptLoop.WorkSpec workSpec(StepContext ctx, String workId) {
        FeatureState.Conflict c = ctx.state().conflict;
        if (c != null && workId.equals(c.fixWork)) {
            return fixSpec(c);
        }
        Matcher m = FIX_WORK.matcher(workId);
        if (!m.matches()) {
            throw AisdlcException.internal("work " + workId + " is not a merge fix");
        }
        FeatureState.Conflict gone = new FeatureState.Conflict();
        gone.phase = m.group(1);
        gone.fixWork = workId;
        FeatureState.Phase p = ctx.state().phaseById(gone.phase);
        gone.branch = p != null ? p.branch : Restack.PLAN_ID.equals(gone.phase) ? ctx.state().branches.get("plan") : null;
        gone.ontoName = p == null ? "" : p.base;
        return fixSpec(gone);
    }

    private AttemptLoop.WorkSpec fixSpec(FeatureState.Conflict c) {
        ConflictPath self = this;
        String work = c.fixWork;
        String phase = c.phase;
        String branch = c.branch;
        String onto = c.ontoName;
        String precheckId = c.precheck;
        String questions = questionsText(c);
        return new AttemptLoop.WorkSpec() {
            @Override
            public String id() {
                return work;
            }

            @Override
            public String kind() {
                return FIX_KIND;
            }

            @Override
            public String phase() {
                return phase;
            }

            @Override
            public String owner() {
                return KEY;
            }

            @Override
            public String briefTemplate() {
                return FIX_TEMPLATE;
            }

            @Override
            public String branch() {
                return branch;
            }

            @Override
            public Map<String, String> briefValues(StepContext ctx, AttemptLoop.AttemptInfo info) {
                Map<String, String> v = new LinkedHashMap<>();
                v.put("phase", phase);
                v.put("branch", branch == null ? "" : branch);
                v.put("onto", onto == null ? "" : onto);
                v.put("failure", self.failureText(ctx, precheckId));
                v.put("questions", questions);
                return v;
            }

            @Override
            public String message(AttemptLoop.AttemptInfo info) {
                return "Run the " + info.agent() + " agent on the brief: make " + branch + " build again after taking in "
                        + onto + ", attempt " + info.attempt() + (info.of() == null ? "" : " of " + info.of())
                        + (info.escalated() ? " (escalated)" : "") + ".";
            }

            @Override
            public List<String> exhaustedOptions() {
                return List.of("fix the build by hand on " + branch + ", commit it with git, then /aisdlc:merge: it checks "
                        + "again and pushes", "aisdlc conflict undo");
            }

            @Override
            public String exhaustedHint() {
                return "fix the build of " + branch + " by hand and commit it with git, then " + GO_ON + ": aisdlc runs the "
                        + "full build again and pushes. Or give up with `aisdlc conflict undo`";
            }

            @Override
            public Optional<Answer> onGreen(StepContext ctx, AttemptLoop.Outcome o) {
                self.commitFix(ctx, work, phase, onto, o);
                return Optional.empty();
            }
        };
    }

    private String failureText(StepContext ctx, String precheckId) {
        if (precheckId == null) {
            return "(the precheck's result is not recorded)";
        }
        return ctx.registry().checkRunner().find(ctx.feature(), precheckId)
                .map(r -> Briefs.oneLine(r.summary()) + (r.excerpt() == null || r.excerpt().isBlank() ? ""
                        : "\n\n```text\n" + r.excerpt().strip() + "\n```"))
                .orElse("(precheck " + precheckId + " is not found)");
    }

    /** A green fix: committed with the AI trailer. Safe to call again. */
    private void commitFix(StepContext ctx, String work, String phase, String onto, AttemptLoop.Outcome o) {
        String feature = ctx.feature();
        FeatureState.Work w = ctx.state().work.get(work);
        if (w != null && w.commit != null) {
            return;
        }
        Git g = engine.git();
        String head = g.headCommit();
        String sha = null;
        if (head != null && w != null && !head.equals(w.startCommit)) {
            Map<String, List<String>> tr = Trailers.parse(g.exec("log", "-1", "--format=%B", "HEAD").out());
            if (tr.containsKey(Trailers.TASK) && tr.get(Trailers.TASK).contains(work)) {
                sha = head; // committed by a call that was cut off before the state was written
            }
        }
        if (sha == null) {
            String model = o.reportedModel() != null ? o.reportedModel() : o.model();
            Trailers t = Trailers.yes(o.agent(), model, work, TaskCommits.jarVersion());
            if (o.reportedModel() != null) {
                t = t.withReportedModel();
            }
            sha = new CommitService(engine).commit(new CommitService.Request(feature, phase + ": fix the build after taking in "
                    + onto, t, o.check())).sha();
        }
        String commit = sha;
        ctx.update(st -> {
            FeatureState.Work x = st.work.get(work);
            x.status = "done";
            x.commit = commit;
            x.finishedBy = o.agent();
            st.record(engine.clock(), FIX_COMMITTED, AttemptLoop.detail("work", work, "commit", commit, "attempt", o.n(),
                    "precheck", o.precheck()));
        });
    }

    // ---- the commands: conflict ask, conflict status, conflict undo ----

    /** What {@code aisdlc conflict ask} records: one question. */
    public record NewQuestion(String question, String why, String recommended, List<String> options, String file) {
    }

    /**
     * {@code aisdlc conflict ask --question ...} (the resolver, while its step is open): records a question at the current
     * stop. The next {@code step} asks it.
     */
    public String ask(String feature, NewQuestion nq) {
        if (nq == null || nq.question() == null || nq.question().isBlank()) {
            throw AisdlcException.usage("a conflict question needs \"question\"");
        }
        List<String> options = new ArrayList<>();
        if (nq.options() != null) {
            for (String o : nq.options()) {
                if (o != null && !o.isBlank()) {
                    options.add(o.strip());
                }
            }
        }
        if (options.size() > 5) {
            throw AisdlcException.usage("a conflict question takes five options at most");
        }
        String[] id = new String[1];
        engine.store().update(feature, st -> {
            if (st.conflict == null) {
                throw AisdlcException.refused("no restack of '" + feature + "' is paused at a conflict, so there is nothing to "
                        + "ask about");
            }
            FeatureState.ConflictQuestion q = new FeatureState.ConflictQuestion();
            q.id = "CQ-" + (st.conflict.questions.size() + 1);
            q.stop = FeatureState.Conflict.CHECKING.equals(st.conflict.status) ? CHECK_STOP : st.conflict.stop;
            q.file = nq.file() == null || nq.file().isBlank() ? null : nq.file().strip();
            q.question = nq.question().strip();
            q.why = nq.why() == null ? null : nq.why().strip();
            q.recommended = nq.recommended() == null ? null : nq.recommended().strip();
            q.options = options;
            st.conflict.questions.add(q);
            st.record(engine.clock(), QUESTION, AttemptLoop.detail("id", q.id, "phase", st.conflict.phase,
                    "commit", q.stop, "question", q.question, "file", q.file));
            id[0] = q.id;
        });
        return id[0];
    }

    /** {@code aisdlc conflict status}: the paused restack, or empty. */
    public Optional<FeatureState.Conflict> status(String feature) {
        return Optional.ofNullable(engine.store().read(feature).conflict);
    }

    /**
     * {@code aisdlc conflict undo} (human-only): refused while an agent works or a precheck runs; then {@link Restack#undo}.
     * An open question of this class's is ended by {@link HumanActions#conflictUndo} before it comes here (review X3).
     */
    public Restack.Undone undo(String feature) {
        FeatureState s = engine.store().read(feature);
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            OpenStepView v = OpenStepView.of(s.openStep);
            throw AisdlcException.refused(v.isAgent()
                    ? "an agent is still working (step " + v.id() + "). Wait for it to end, or stop it first (in the web UI: "
                    + "Abandon on the stage page; in a terminal: aisdlc step --abandon), then give up again"
                    : "a step of another part of the workflow is open (" + v.kind() + " " + v.id() + "). End it first (in the "
                    + "web UI: Abandon on the stage page; in a terminal: aisdlc step --abandon), then give up again");
        }
        if (s.mechanical != null && MechanicalStep.alive(s.mechanical.pid)) {
            throw AisdlcException.refused("a precheck has been running since " + s.mechanical.startedAt + "; wait for it to end");
        }
        boolean complete = Engine.isComplete(s);
        Restack.Undone u = restack(engine, feature, git).undo(feature);
        if (complete) {
            new Guards(engine).removeIfNoOpenFeature();
        }
        return u;
    }

    // ---- brief texts ----

    private String commitText(String sha) {
        if (sha == null) {
            return "(git did not name the commit)";
        }
        String body = engine.git().exec("log", "-1", "--format=%s%n%n%b", sha).out().strip();
        Map<String, List<String>> tr = Trailers.parse(body);
        String task = tr.containsKey(Trailers.TASK) ? String.join(", ", tr.get(Trailers.TASK)) : null;
        return "`" + shortSha(sha) + "`" + (task == null ? "" : ", task " + task) + ":\n\n```text\n" + body + "\n```";
    }

    private String baseCommits(FeatureState.Conflict c, List<String> files) {
        if (c.oldBase == null || c.onto == null) {
            return "(not known)";
        }
        List<String> args = new ArrayList<>(List.of("log", "--format=- `%h` %s", "-n", "20", c.oldBase + ".." + c.onto, "--"));
        args.addAll(files);
        String out = engine.git().exec(args.toArray(String[]::new)).out().strip();
        return out.isEmpty() ? "(none of them touched these files directly)" : out;
    }

    private static String questionsText(FeatureState.Conflict c) {
        if (c.questions.isEmpty()) {
            return "(none yet)";
        }
        StringBuilder sb = new StringBuilder();
        for (FeatureState.ConflictQuestion q : c.questions) {
            sb.append("- ").append(q.id).append(q.file == null ? "" : " (" + q.file + ")").append(": ").append(q.question)
                    .append("\n  Answer: ").append(q.answer == null ? "(not answered yet)" : q.answer).append('\n');
        }
        return sb.toString().stripTrailing();
    }

    private String subject(String sha) {
        if (sha == null) {
            return "?";
        }
        return engine.git().exec("log", "-1", "--format=%s", sha).out().strip();
    }

    private static String bullets(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String i : items) {
            sb.append("- `").append(i).append("`\n");
        }
        return sb.toString().stripTrailing();
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(10, sha.length()));
    }

    /** A phase ID as the developer reads it: {@code P2}, or "the plan branch". */
    static String phaseText(String phase) {
        return Restack.PLAN_ID.equals(phase) ? "the plan branch" : phase;
    }
}
