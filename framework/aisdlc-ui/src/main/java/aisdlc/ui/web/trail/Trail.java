package aisdlc.ui.web.trail;

import aisdlc.core.FeatureState;
import aisdlc.engine.Stages;
import aisdlc.questions.Question;
import aisdlc.runner.ApprovalLog;
import aisdlc.runner.PermissionPolicy;
import aisdlc.runner.UsageLine;
import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import aisdlc.ui.web.stages.StageTexts;
import aisdlc.ui.web.stages.Times;
import aisdlc.watch.Agent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What happened on a feature, in order, one plain sentence for each thing (UI redesign plan, steps 4 and 6): who did it,
 * what, and the proof. Made from the state's {@code history}, joined with the UI's usage lines (an agent run's model and
 * time), the answers of {@code questions.json} and the review comments. The stage record shows one stage of it, the Audit
 * trail all of it, so both tell the same story.
 *
 * <p>Pure: it reads nothing and writes nothing. Who did a thing follows from the event's name (gap G2): a fixed table here.
 * An event this class does not know is shown with its own name, never dropped.
 */
public final class Trail {

    /** Who did it. */
    public enum Who { YOU, AGENT, TOOL }

    /** What kind of thing it is, for the filters. */
    public enum Kind { DECISION, APPROVAL, AGENT_RUN, CHECK, OTHER }

    /** A link to a proof: its words and an address of this UI. */
    public record Link(String text, String href) {
    }

    /**
     * One thing that happened.
     *
     * @param at     when, as stored
     * @param stage  the stage it belongs to
     * @param phase  the phase, on a phase stage; else null
     * @param who    who did it
     * @param actor  their name as shown: "You", "Griller", "Tool", or the person an answer names
     * @param text   the sentence
     * @param proof  what it was based on or what shows it, plain text, or null
     * @param links  the proofs to open
     * @param kind   the kind
     * @param mark   a short label beside the sentence ("Override"), or null
     * @param minor  true for the tool's own housekeeping, which the stage record leaves out
     */
    public record Entry(String at, int stage, String phase, Who who, String actor, String text, String proof,
                        List<Link> links, Kind kind, String mark, boolean minor) {

        /** The entry without links to an address: on that page itself they lead nowhere. */
        public Entry without(String address) {
            return new Entry(at, stage, phase, who, actor, text, proof, links.stream()
                    .filter(l -> !l.href().replaceFirst("#.*$", "").equals(address)).toList(), kind, mark, minor);
        }

        /** The agent step this entry is about, or null. */
        public String step() {
            for (Link l : links) {
                int i = l.href().lastIndexOf("/runs/");
                if (i >= 0) {
                    return l.href().substring(i + "/runs/".length());
                }
            }
            return null;
        }

        /** {@code 4 Questions}, or {@code 8 Build, phase 1}. */
        public String where() {
            return StageTexts.numbered(stage) + (phase == null ? "" : ", phase " + phase.substring(1));
        }
    }

    /** A review comment with its document ({@code clarifications.md} or {@code plan.md}). */
    public record Comment(String document, String at, String anchor, String text) {
    }

    /**
     * What one agent step used, its turns added up: a step has a usage line for each turn (a question, a Resume).
     *
     * @param model   the last model the engine reported, or null
     * @param millis  the time of all its turns
     * @param outcome how the last turn ended
     * @param credits the AI credits the engine reported, or null when it reported none
     */
    public record Use(String model, long millis, String outcome, Double credits) {
    }

    /** The use of each agent step, by its ID. */
    public static Map<String, Use> uses(List<UsageLine> usage) {
        Map<String, Use> out = new LinkedHashMap<>();
        for (UsageLine u : usage) {
            if (u.step() != null) {
                out.merge(u.step(), new Use(u.model(), u.durationMs(), u.outcome(), u.aiCredits()), (a, b) ->
                        new Use(b.model() == null ? a.model() : b.model(), a.millis() + b.millis(), b.outcome(),
                                a.credits() == null ? b.credits() : b.credits() == null ? a.credits()
                                        : Double.valueOf(a.credits() + b.credits())));
            }
        }
        return out;
    }

    /**
     * Where the code of an attempt is kept, or null: a failed one under its own ref, the last green one as the work's
     * commit. Both come from the state, never from an address.
     */
    public static String saved(FeatureState.Work w, FeatureState.Attempt a) {
        if (a.ref != null) {
            return a.ref;
        }
        FeatureState.Attempt last = null;
        for (FeatureState.Attempt x : w.attempts) {
            last = "green".equals(x.result) ? x : last;
        }
        return a == last ? w.commit : null;
    }

    private final String base;
    private final FeatureState s;
    private final Map<String, Use> usage;
    private final Map<String, Integer> runs = new LinkedHashMap<>();
    private final List<Entry> out = new ArrayList<>();
    private final Times when = Times.local();
    /** The phase each agent step ran in, on a phase stage. */
    private final Map<String, String> phases = new LinkedHashMap<>();
    private int stage;
    private String phase;

    private Trail(String base, FeatureState s, List<UsageLine> usage) {
        this.base = base;
        this.s = s;
        this.usage = uses(usage);
    }

    /**
     * @param base      the feature's address in the UI
     * @param s         the state
     * @param usage     the UI's usage lines
     * @param questions the questions with their answers
     * @param comments  the review comments
     * @param approvals the permission requests of the runs from this UI
     */
    public static List<Entry> of(String base, FeatureState s, List<UsageLine> usage, List<Question> questions,
                                 List<Comment> comments, List<ApprovalLog.Line> approvals) {
        Trail t = new Trail(base, s, usage);
        t.history();
        List<Entry> history = List.copyOf(t.out);
        t.out.clear();
        t.answers(questions);
        t.comments(comments);
        t.approvals(approvals);
        t.out.sort(Comparator.comparing(Trail::time));
        return group(merge(history, t.out));
    }

    /** The history keeps its order; each other entry goes after what the history says had happened by then. */
    private static List<Entry> merge(List<Entry> history, List<Entry> others) {
        List<Entry> out = new ArrayList<>();
        int next = 0;
        for (Entry o : others) {
            int until = next;
            for (int i = next; i < history.size(); i++) {
                if (time(history.get(i)).compareTo(time(o)) <= 0) {
                    until = i + 1;
                }
            }
            out.addAll(history.subList(next, until));
            out.add(o);
            next = until;
        }
        out.addAll(history.subList(next, history.size()));
        return out;
    }

    private static String time(Entry e) {
        return e.at() == null ? "" : e.at();
    }

    // ---- the history ----

    private void history() {
        stage = s.rebuiltAt == null ? 0 : Math.max(0, s.stage);
        int current = 1;
        int phases = Math.max(1, s.phases.size());
        List<FeatureState.HistoryEntry> all = checksFirst(s.history);
        for (int i = 0; i < all.size(); i++) {
            FeatureState.HistoryEntry h = all.get(i);
            Map<String, Object> d = h.detail == null ? Map.of() : h.detail;
            String named = str(d, "phase").matches("P\\d{1,4}") ? str(d, "phase") : null;
            if (named != null && MOVES.contains(h.event)) {
                current = Integer.parseInt(named.substring(1));
            }
            if ("step.issued".equals(h.event) && d.get("stage") instanceof Number n) {
                stage = n.intValue();
            } else if ("phase.added".equals(h.event)) {
                stage = Stages.PHASE_FIRST;
            } else if ("feature.complete".equals(h.event)) {
                stage = Stages.COMPLETE;
            } else if ("mode.full".equals(h.event)) {
                stage = Stages.LAST_UNDERSTAND + 1;
            }
            // a fix for an earlier phase, or its pull request, says so itself: the feature stays in the phase it is in
            String work = str(d, "work").matches("P\\d{1,4}-.*") ? str(d, "work").replaceFirst("-.*$", "") : null;
            phase = !Stages.isPhaseStage(stage) ? null : work != null ? work : named != null ? named : "P" + current;
            event(h, d, all.subList(i + 1, all.size()));
            if ("state.advance".equals(h.event) || "stage.skipped".equals(h.event)
                    || "state.skip".equals(h.event) && num(d, "stage") == stage) {
                int from = "state.advance".equals(h.event) ? num(d, "from") : num(d, "stage");
                if (from == Stages.PHASE_LAST && current < phases) {
                    current++;
                    stage = Stages.PHASE_FIRST;
                } else {
                    stage = from + 1;
                }
            }
        }
    }

    /** The events that say which phase the feature itself is in. */
    private static final java.util.Set<String> MOVES = java.util.Set.of("phase.branch", "phase.added", "state.advance",
            "state.skip", "stage.skipped", "state.rebuilt");

    /** Pairs the engine records with the result first and its cause second; people read them the other way round. */
    private static final Map<String, String> CAUSE = Map.of("task.done", "attempt.green", "review.fix-committed", "attempt.green",
            "fix.committed", "attempt.green", "contract.patches", "patch.accepted");

    private static List<FeatureState.HistoryEntry> checksFirst(List<FeatureState.HistoryEntry> history) {
        List<FeatureState.HistoryEntry> out = new ArrayList<>(history);
        for (int i = 0; i + 1 < out.size(); i++) {
            String event = out.get(i).event;
            if (event != null && CAUSE.containsKey(event) && CAUSE.get(event).equals(out.get(i + 1).event)) {
                java.util.Collections.swap(out, i, i + 1);
                i++;
            }
        }
        return out;
    }

    private void event(FeatureState.HistoryEntry h, Map<String, Object> d, List<FeatureState.HistoryEntry> after) {
        String e = h.event == null ? "" : h.event;
        switch (e) {
            // ---- the start and the stages ----
            case "start" -> you(h, "Started the feature: " + lower(StageTexts.modeName(str(d, "mode"))) + ".",
                    "Branch " + str(d, "branch"));
            case "state.advance" -> advance(h, d);
            case "state.skip" -> decision(h, "Skipped stage " + num(d, "stage") + ", " + StageTexts.name(num(d, "stage"))
                    + (d.get("phase") == null ? "" : ", for phase " + str(d, "phase").substring(1)) + ".", reason(d), "Skip");
            case "stage.skipped" -> minor(h, "Passed stage " + num(d, "stage") + ", " + StageTexts.name(num(d, "stage"))
                    + ": it is skipped.");
            case "mode.full" -> you(h, "Continued the feature into the full workflow.", null);
            case "feature.complete" -> tool(h, "The feature is complete.", null);
            case "state.rebuilt" -> tool(h, "Rebuilt the feature's state from its files. What happened before is lost.", null);

            // ---- stage 1 ----
            case "ingest" -> you(h, (num(d, "changed") + num(d, "removed") > 0 ? "Read the design in again: "
                    + num(d, "changed") + " sections changed, " + num(d, "removed") + " removed." : "Added the design document."),
                    str(d, "source") + ", " + count(num(d, "chunks"), "section") + ", fingerprint " + cut(str(d, "sha256")));
            case "input.added" -> you(h, (Boolean.TRUE.equals(d.get("reAdded")) ? "Added a document again: " : "Added a "
                    + "document: ") + str(d, "name") + ".", str(d, "format") + ", " + count(num(d, "chunks"), "section"));
            case "input.removed" -> you(h, "Removed the document " + str(d, "name") + ".", null);
            case "inputs.done" -> you(h, "Said the inputs are complete.", d.get("sources") == null ? null
                    : count(num(d, "sources"), "source"));
            case "note.added" -> you(h, "Added the note " + str(d, "note") + ".", null);
            case "note.withdrawn" -> decision(h, "Withdrew the note " + str(d, "note") + ".", reason(d), null);
            case "input.late" -> tool(h, "Noticed an input that came after the record was locked, and asks you about it in "
                    + str(d, "question") + ".", d.get("what") == null ? null : str(d, "what"));
            case "input.accepted-edit" -> decision(h, "Kept a change made by hand to " + str(d, "file") + ".", reason(d), null);

            // ---- stages 2 and 3 ----
            case "contract.pin" -> you(h, "Pinned the API contract " + str(d, "name") + ".", "Fingerprint "
                    + cut(str(d, "sha256")));
            case "check.contract" -> tool(h, "Compared the design's mapping table with the contract: "
                    + count(num(d, "findings"), "difference") + ".", null);
            case "contract.patches" -> tool(h, "Wrote the accepted changes into the contract's working copy: "
                    + list(d, "merged").replace(s.feature + "/", "") + ".", d.get("refused") instanceof List<?> l && !l.isEmpty() ? "Refused: "
                    + list(d, "refused") : null);
            case "patch.accepted" -> decision(h, "Accepted the change to the contract's working copy for "
                    + str(d, "deviation") + ".", null, null);
            case "patch.rejected", "lateanswers.patch.rejected" -> decision(h, "Rejected the change to the contract's working "
                    + "copy for " + str(d, "deviation") + ".", reason(d), null);

            // ---- agents ----
            case "step.issued" -> issued(h, d, after);
            case "step.abandoned" -> you(h, "Gave up the open step.", null);
            case "step.adopted" -> you(h, "Gave up the open step, and kept its work.", null);
            case "step.expired" -> tool(h, "Closed a step whose session had ended without a report.", null);
            case "brief.large" -> tool(h, "The brief of this run is large: " + num(d, "briefChars") + " characters.",
                    "Over the team's limit of " + num(d, "maxChars"));

            // ---- documents ----
            case "documents.locked" -> tool(h, "Locked " + list(d, "docs") + ". A later change needs a recorded reason.", null);
            case "document.accepted-edit" -> decision(h, "Kept a change made by hand to " + str(d, "document") + ".", reason(d),
                    null);
            case "plan.revise.requested" -> decision(h, "Asked for a plan revision" + (d.get("task") == null ? "" : " of "
                    + str(d, "task")) + ".", reason(d), null);
            case "plan.revised" -> tool(h, "Recorded the plan revision " + str(d, "revision") + ".", revised(d));
            case "plan.revise.failed" -> check(h, "Checked the revised plan: it does not pass yet.", list(d, "failures"), null);
            case "phase.added" -> tool(h, "The plan has a new phase: " + str(d, "phase").replaceFirst("^P", "") + ".", null);

            // ---- the build ----
            case "phase.branch" -> tool(h, "Created the branch of phase " + str(d, "phase").replaceFirst("^P", "") + ".",
                    str(d, "branch") + ", on top of " + str(d, "base"));
            case "contract-setup.generated" -> tool(h, "Generated the contract tests' setup (" + str(d, "task") + ").", null);
            case "attempt.green" -> check(h, "Ran the full check " + precheck(d) + ": green.", null, precheck(d));
            case "attempt.failed" -> check(h, failed(d), summary(d), precheck(d));
            case "attempt.infrastructure" -> check(h, "The full check " + precheck(d) + " could not judge the code: the build "
                    + "itself failed.", null, precheck(d));
            case "attempt.choice" -> decision(h, "Decided on attempt " + num(d, "attempt") + " of " + str(d, "work") + ": "
                    + str(d, "choice") + ".", null, null);
            case "task.done" -> {
                if ("developer".equals(str(d, "finishedBy")) || "by-hand".equals(str(d, "status"))) {
                    you(h, "Finished " + str(d, "task") + " by hand.", commit(d));
                } else {
                    tool(h, "Ticked " + str(d, "task") + " and made its commit.", commit(d));
                }
            }
            case "work.stopped" -> tool(h, "Stopped " + str(d, "work") + " after " + count(num(d, "failed"), "failed attempt")
                    + ", and asks you what to do.", null);
            case "work.reset" -> you(h, "Reset " + str(d, "work") + ": its attempts start again.", null);
            case "needs.confirmed" -> decision(h, "Confirmed that the needs of " + str(d, "task") + " are met: "
                    + list(d, "needs") + ".", reason(d), null);
            case "install.ran" -> tool(h, "installed".equals(str(d, "outcome")) ? "Installed phase "
                    + str(d, "phase").replaceFirst("^P", "") + " into the local Maven repository."
                    : "Could not install phase " + str(d, "phase").replaceFirst("^P", "") + " into the local Maven repository.",
                    d.get("failure") == null ? null : str(d, "failure"));

            // ---- the review and fixes ----
            // D-095: the plan review, and a phase the setting left without a code review
            case "plan.review" -> tool(h, "Read the findings of the plan review: " + count(num(d, "findings"), "finding") + ", "
                    + num(d, "blocking") + " blocking. They warn and never stop the workflow.", null);
            case "plan.review-answered" -> tool(h, "The planner answered the plan review's findings. The plan "
                    + (Boolean.TRUE.equals(d.get("planChanged")) ? "changed" : "did not change") + ". Nobody checked the findings "
                    + "again.", null);
            case "review.off" -> tool(h, "Left phase " + str(d, "phase").replaceFirst("^P", "") + " without a code review: the "
                    + "setting review.code is off. Nobody reviewed this phase's code.", null);
            case "review.round" -> tool(h, "Read the findings of review round " + num(d, "round") + ": "
                    + count(num(d, "findings"), "finding") + " so far, " + num(d, "openBlocking") + " blocking and open.", null);
            case "review.fix-committed", "fix.committed" -> {
                if ("developer".equals(str(d, "by"))) {
                    you(h, "Committed a fix.", commit(d));
                } else {
                    tool(h, "The check of the fix was green. Committed it.", commit(d));
                }
            }
            case "review.fix-failed", "fix.attempt-failed" -> minor(h, "The fix did not pass.");
            case "fix.started" -> you(h, "Started a fix for pull request comments on phase "
                    + str(d, "phase").replaceFirst("^P", "") + ".", str(d, "branch"));
            case "fix.done" -> tool(h, "The fix for the pull request comments is done.", null);

            // ---- pull requests ----
            case "documents.committed" -> tool(h, "Committed the feature's documents.", commit(d));
            case "report.committed" -> tool(h, "Wrote the audit report and committed it.", str(d, "file") + ", "
                    + commit(d));
            case "branch.pushed" -> tool(h, "Pushed the branch.", str(d, "branch") + " at " + cut(str(d, "commit")));
            case "pr.prepared" -> tool(h, "Prepared the pull request's title, description and link.", str(d, "branch")
                    + " into " + str(d, "target"));
            case "pr-record" -> you(h, Boolean.TRUE.equals(d.get("retargeted")) ? "Recorded that the target of pull request "
                    + num(d, "number") + " was changed." : "Recorded pull request " + num(d, "number") + ".", str(d, "branch"));
            case "pr-merged" -> you(h, "Recorded how pull request " + num(d, "number") + " ended"
                    + (d.get("outcome") == null ? "." : ": " + outcome(str(d, "outcome")) + "."), null);
            case "restack" -> tool(h, "Moved phase " + str(d, "phase").replaceFirst("^P", "") + " onto its new base.",
                    str(d, "branch"));

            // ---- DD-33: a restack or sync paused at a conflict ----
            case "conflict.paused" -> tool(h, "Paused the move of " + moved(d) + " onto " + str(d, "onto") + " at a conflict in "
                    + list(d, "files") + ". Nothing of it was pushed.", str(d, "branch"));
            case "conflict.stopped" -> tool(h, "The move stopped at the next conflict, in " + list(d, "files") + ".",
                    cut(str(d, "commit")));
            case "conflict.staged" -> tool(h, "Took the settled files and went on with the move.", list(d, "files"));
            case "conflict.run" -> tool(h, "Read what " + (d.get("agent") == null ? "the resolver" : str(d, "agent"))
                    + " did: " + num(d, "settled") + " file(s) settled, " + count(num(d, "asked"), "question") + " asked.",
                    d.get("alsoChanged") instanceof List<?> l && !l.isEmpty() ? "also changed " + list(d, "alsoChanged") : null);
            case "conflict.question" -> tool(h, "The agent recorded question " + str(d, "id") + " about the conflict"
                    + (d.get("question") == null ? "." : ": " + str(d, "question")), null);
            case "conflict.asked" -> tool(h, "Asked you " + str(d, "id") + " about the conflict"
                    + (d.get("question") == null ? "." : ": " + str(d, "question")), d.get("recommended") == null ? null
                    : "recommended: " + str(d, "recommended"));
            case "conflict.answered" -> decision(h, "Answered " + str(d, "id") + " about the conflict"
                    + (d.get("answer") == null ? "." : ": " + str(d, "answer")), d.get("question") == null ? null
                    : str(d, "question"), null);
            case "conflict.file-decided" -> decision(h, "binary".equals(str(d, "kind"))
                    ? "Took " + ("base".equals(str(d, "choice")) ? "the version on " + str(d, "onto") : "this branch's version")
                    + " of " + str(d, "file") + ", which git could not merge line by line."
                    : ("delete".equals(str(d, "choice")) ? "Deleted " : "Kept ") + str(d, "file")
                    + ", which one side of the conflict had deleted.", null, null);
            case "conflict.committed" -> tool(h, Boolean.TRUE.equals(d.get("empty"))
                    ? "Committed the settled commit. It came out empty: the new base had its change already."
                    : "Committed the settled commit" + (d.get("agents") instanceof List<?> a && !a.isEmpty()
                    ? ", naming " + list(d, "agents") + " in its trailers." : "."), cut(str(d, "commit")));
            case "conflict.abandoned" -> minor(h, "Put the conflicted files back as git left them, after the agent's run "
                    + "was ended." + (d.get("patch") == null ? "" : " Its other changes are kept in " + str(d, "patch") + "."));
            case "conflict.rebased" -> {
                String text = "The move of " + moved(d) + " is complete. The full check comes next.";
                if ("developer".equals(str(d, "by"))) {
                    you(h, text, cut(str(d, "commit")));
                } else {
                    tool(h, text, cut(str(d, "commit")));
                }
            }
            case "conflict.checked" -> tool(h, "green".equals(str(d, "result")) ? "The full check after the move was green."
                    : "The full check after the move was " + str(d, "result") + ".", str(d, "precheck"));
            case "conflict.fix-started" -> tool(h, "Started " + str(d, "work") + ": make the moved branch build again.", null);
            case "conflict.fix-committed" -> tool(h, "The check of the fix was green. Committed it.", commit(d));
            case "conflict.done" -> tool(h, "Moved " + moved(d) + " onto " + str(d, "onto")
                    + (Boolean.TRUE.equals(d.get("pushed")) ? " and pushed it." : "."), str(d, "branch"));
            case "conflict.undone" -> you(h, "Gave up the paused move of " + moved(d) + ". Nothing of it was pushed."
                    + (d.get("undoneRef") == null ? "" : " The rebased work is kept under " + str(d, "undoneRef") + ".")
                    + (d.get("stash") == null ? "" : " What was left in the files is in the git stash."), str(d, "branch"));

            // ---- DD-34: the application drives its API library ----
            case "library.noted" -> tool(h, "Added a note: the code and the tests of the API belong in "
                    + list(d, "libraries") + switch (String.valueOf(d.get("from"))) {
                        case "answer" -> " (your answer in the grilling).";
                        case "guess" -> " (its guess from the code, in batch mode).";
                        case "setting" -> " (the setting project.libraries).";
                        default -> Boolean.TRUE.equals(d.get("configured")) ? " (the setting project.libraries)."
                                : " (inferred from the internal dependencies).";
                    }, str(d, "note"));
            // D-089: one tier or two, and the library's feature started from this record
            case "library.structure" -> {
                if ("assumed".equals(str(d, "how"))) {
                    tool(h, "Took " + tier(d) + " from the code, as nobody was asked in batch mode.", null);
                } else {
                    decision(h, "Chose " + tier(d) + ".", null, null);
                }
            }
            // D-089: the scratch files this machine no longer needs
            case "cleanup.done" -> tool(h, "Removed " + count(num(d, "files"), "scratch file") + " from this machine"
                    + (Boolean.TRUE.equals(d.get("finished")) ? ", as the feature is finished" : ", at the end of a work session")
                    + ". The record stays.", null);
            case "library.from-home" -> tool(h, "Started this feature at its plan, from the record of " + str(d, "home")
                    + ", where it was grilled: one grilling for both repos.", null);
            case "library.started" -> tool(h, ("found".equals(str(d, "how")) ? "Found the linked feature " : "Started the "
                    + "linked feature ") + (d.get("libraryFeature") == null ? str(d, "feature") : str(d, "libraryFeature")) + " in "
                    + str(d, "repo")
                    + (Boolean.TRUE.equals(d.get("cloned")) ? ", which it cloned" : "") + ". The API work is built there.",
                    str(d, "path"));

            // ---- team knowledge ----
            case "knowledge.waived" -> decision(h, "Waived " + (d.get("rule") == null ? "" : "rule " + str(d, "rule") + " of ")
                    + str(d, "id") + (d.get("task") == null ? " for the whole feature." : " for " + str(d, "task") + "."),
                    reason(d), "Waiver");
            case "knowledge.matched" -> tool(h, "Matched team knowledge to the feature: " + none(list(d, "skills")) + ".", null);
            case "knowledge.gap" -> tool(h, "Found team knowledge that fits the changed code and was not in the brief.", null);
            case "knowledge.waiver-closed" -> tool(h, "Closed the findings that cite the waived rule.", list(d, "findings"));

            // ---- the rest ----
            case "deps.built" -> tool(h, "Read the internal libraries this service uses: " + count(num(d, "artifacts"),
                    "artifact") + ".", null);
            case "deps.failed" -> tool(h, "Could not read the internal libraries this service uses. Work goes on.",
                    d.get("failure") == null ? null : str(d, "failure"));
            case "lateanswers.handled" -> minor(h, "Took up a late answer: " + list(d, "questions") + ".");
            case "lateanswers.processed" -> tool(h, "as-assumed".equals(str(d, "how"))
                    ? "The late answer to " + list(d, "questions") + " is what was assumed. Nothing had to change."
                    : "Worked the late answer to " + list(d, "questions") + " into the record.", null);
            case "retro.suggested" -> minor(h, "The retro agent recorded " + count(num(d, "added"), "suggestion") + ".");
            case "grill.round.completed", "grill.run.completed", "step.reported", "run.started", "run.ended", "step.session",
                 "step.reissued", "contract.effective", "stale.synced", "comments.hash-cleared", "mechanical.cleared",
                 "work.start-moved", "work.committed", "contract.red-until.cleared", "grill.stale-round", "review.retest",
                 "fix.switched", "retro.reported", "knowledge.flags", "violations.opened", "violations.left",
                 "document.written", "question.answered" -> housekeeping(h, d);
            default -> minor(h, "Recorded \"" + e + "\".");
        }
    }

    /** What the tool keeps for itself: shown only when every entry is asked for. Two of them are shown elsewhere. */
    private void housekeeping(FeatureState.HistoryEntry h, Map<String, Object> d) {
        switch (h.event) {
            case "grill.round.completed" -> minor(h, "Questioning round " + num(d, "round") + " ended: "
                    + count(num(d, "questionsAdded"), "question") + " asked.");
            case "run.started" -> minor(h, "Opened a run from the " + ("ui".equals(str(d, "frontEnd")) ? "UI" : "terminal") + ".");
            case "run.ended" -> minor(h, "Closed the run (" + str(d, "why") + ").");
            case "contract.effective" -> minor(h, "Wrote the contract's working copy again.");
            case "violations.opened" -> minor(h, "Opened questions for contract violations found by the tests.");
            case "step.session", "step.reported", "question.answered", "document.written", "grill.run.completed" -> {
                // part of the agent run, the answer or the document the trail shows already
            }
            default -> minor(h, "Recorded \"" + h.event + "\".");
        }
    }

    /** Why an attempt failed. Only a red result had a red check; nothing is saved when nothing changed. */
    private String failed(Map<String, Object> d) {
        String check = precheck(d) == null ? "" : " " + precheck(d);
        String why = switch (str(d, "result")) {
            case "unchanged" -> "The agent changed no file, so the attempt failed. No check was needed.";
            case "outside-files" -> "The agent changed only files that the task does not name, so the attempt failed. No check "
                    + "was needed.";
            case "red" -> d.get("missingTests") == null ? "Ran the full check" + check + ": red."
                    : "Ran the full check" + check + ". It was green, but tests that the task names did not run, so the attempt "
                    + "failed.";
            default -> "The attempt failed: " + str(d, "result") + ".";
        };
        FeatureState.Attempt a = attempt(d);
        return why + (d.get("ref") == null && (a == null || a.ref == null) ? "" : " The attempt was saved, and the code put back.");
    }

    private void advance(FeatureState.HistoryEntry h, Map<String, Object> d) {
        int from = num(d, "from");
        int warnings = d.get("warnings") instanceof List<?> l ? l.size() : 0;
        if (Boolean.TRUE.equals(d.get("overridden"))) {
            FeatureState.Override o = null;
            for (FeatureState.Override x : s.overrides) {
                if (x.stage == from && (o == null || x.at != null && h.at != null && x.at.compareTo(h.at) <= 0)) {
                    o = x;
                }
            }
            String failed = o == null || o.check == null ? null : o.check.replaceFirst("^exit check of stage \\d+ \\([^)]*\\): ",
                    "");
            add(h, Who.YOU, "You", "Went on from " + StageTexts.name(from) + " past a failed check"
                    + (failed == null ? "." : ": " + sentence(StageTexts.plain(failed))), o == null ? null : "Your reason: " + o.reason, List.of(),
                    Kind.DECISION, "Override", false);
            return;
        }
        if (from < 1) {
            minor(h, "Went on from the start.");
            return;
        }
        you(h, "Went on from " + StageTexts.name(from)
                + (warnings == 0 ? "." : " with " + count(warnings, "warning") + "."), warnings == 0 ? null
                : list(d, "warnings"));
    }

    // ---- agent runs ----

    /** One entry for an agent's whole run: what it did, its model and time, its brief and its steps. Asks are the run's own. */
    private void issued(FeatureState.HistoryEntry h, Map<String, Object> d, List<FeatureState.HistoryEntry> after) {
        if (!"agent".equals(str(d, "kind"))) {
            return;
        }
        String step = str(d, "id");
        if (phase != null) {
            phases.put(step, phase);
        }
        String agent = Agent.shortName(str(d, "agent"));
        String work = d.get("work") == null ? null : str(d, "work");
        List<FeatureState.HistoryEntry> mine = new ArrayList<>();
        boolean reported = false;
        boolean ended = false;
        for (FeatureState.HistoryEntry x : after) {
            if ("step.issued".equals(x.event) && x.detail != null && "agent".equals(String.valueOf(x.detail.get("kind")))) {
                break;
            }
            if (x.detail != null && step.equals(String.valueOf(x.detail.get("id")))) {
                reported |= "step.reported".equals(x.event);
                ended |= "step.abandoned".equals(x.event) || "step.adopted".equals(x.event) || "step.expired".equals(x.event);
            }
            mine.add(x);
        }
        int run = runs.merge(agent, 1, Integer::sum);
        String name = capital(agent);
        boolean open = !reported && !ended && s.openStep != null && step.equals(s.openStep.id);
        String text = name + " run " + run + (work == null ? "" : ", on " + work) + ": "
                + (open ? "not finished yet" : ended ? "given up before it was done" : reported ? did(agent, work, d, mine)
                : "ended without a report") + ".";
        Use u = usage.get(step);
        StringBuilder proof = new StringBuilder();
        if (u != null) {
            proof.append(u.model() == null ? "" : u.model() + ", ").append(when.took(u.millis()));
            if (!UsageLine.IDLE.equals(u.outcome())) {
                proof.append(", ended with ").append(u.outcome());
            }
        }
        List<Link> links = new ArrayList<>();
        String brief = str(d, "brief");
        java.util.regex.Matcher m = BRIEF.matcher(brief == null ? "" : brief);
        if (m.find()) {
            links.add(new Link("Brief", base + "/briefs/" + m.group(1)));
        }
        links.add(new Link("Step by step", base + "/runs/" + step));
        for (FeatureState.HistoryEntry x : mine) {
            if ("document.written".equals(x.event) && x.detail != null && step.equals(String.valueOf(x.detail.get("step")))
                    && num(x.detail, "version") > 1) {
                String doc = str(x.detail, "document").replaceFirst("\\.md$", "");
                if (doc.equals("plan") || doc.equals("clarifications")) {
                    links.add(new Link("What it changed", base + "/documents/" + doc + "/compare?to=" + num(x.detail, "version")));
                }
            }
        }
        if (work != null) {
            attemptOf(work, step, links);
        }
        add(h, Who.AGENT, name, text, proof.isEmpty() ? null : proof.toString(), links, Kind.AGENT_RUN, null, false);
    }

    private static final java.util.regex.Pattern BRIEF = java.util.regex.Pattern.compile("([0-9a-f]{16})\\.md$");

    /** What a reported run did, from what the tool recorded right after it. */
    private static String did(String agent, String work, Map<String, Object> issued, List<FeatureState.HistoryEntry> mine) {
        int stage = num(issued, "stage");
        Map<String, Object> round = detailOf(mine, "grill.run.completed");
        round = round == null ? detailOf(mine, "grill.round.completed") : round;
        if (stage == 4 && round != null) {
            String track = round.get("track") == null ? "" : " (" + str(round, "track") + ")";
            int n = num(round, "questionsAdded");
            return (n == 0 ? "asked nothing more" : "asked " + count(n, "question")) + track;
        }
        Map<String, Object> planReview = detailOf(mine, "plan.review");
        if (planReview != null) {
            return "reviewed the plan: " + count(num(planReview, "findings"), "finding") + ", " + num(planReview, "blocking")
                    + " blocking";
        }
        if (detailOf(mine, "plan.review-answered") != null) {
            return "answered the plan review's findings";
        }
        Map<String, Object> review = detailOf(mine, "review.round");
        if ("reviewer".equals(agent) && review != null) {
            return "reviewed the phase, round " + num(review, "round") + ": " + count(num(review, "findings"), "finding")
                    + " so far, " + num(review, "openBlocking") + " blocking and open";
        }
        Map<String, Object> retro = detailOf(mine, "retro.reported");
        if (retro != null) {
            return "wrote " + count(num(retro, "suggestions"), "suggestion");
        }
        if ("LateAnswers".equals(str(issued, "owner"))) {
            return "worked a late answer into the record";
        }
        return switch (agent) {
            case "griller" -> stage == 5 ? "wrote the clarifications record" : stage == 6 ? "wrote the technical requirements"
                    : "worked on the questions";
            case "planner" -> detailOf(mine, "plan.revised") != null ? "revised the plan" : "wrote the plan";
            case "builder", "builder-opus" -> work != null && work.contains("review") ? "fixed what the review found"
                    : work != null && work.contains("fix") ? "worked on the pull request comments" : "wrote a test and the code";
            default -> "did its step";
        };
    }

    /** The links of the attempt this run was: what it changed, and the check of it. */
    private void attemptOf(String work, String step, List<Link> links) {
        FeatureState.Work w = s.work.get(work);
        if (w == null) {
            return;
        }
        for (FeatureState.Attempt a : w.attempts) {
            if (step.equals(a.step)) {
                if (saved(w, a) != null) {
                    links.add(new Link("What it changed", base + "/attempts/" + work + "/" + a.n));
                }
                if (a.precheck != null) {
                    links.add(new Link("Check " + a.precheck, base + "/checks/" + a.precheck));
                }
            }
        }
    }

    private static Map<String, Object> detailOf(List<FeatureState.HistoryEntry> mine, String event) {
        for (FeatureState.HistoryEntry x : mine) {
            if (event.equals(x.event)) {
                return x.detail == null ? Map.of() : x.detail;
            }
        }
        return null;
    }

    // ---- answers and comments ----

    /**
     * The answers: each change is an event since the redesign's step 5 ({@code question.answered}); an answer given before
     * that stands in {@code questions.json} only, the latest one of each question.
     */
    private void answers(List<Question> questions) {
        java.util.Set<String> recorded = new java.util.HashSet<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if ("question.answered".equals(h.event) && h.detail != null) {
                String id = str(h.detail, "id");
                recorded.add(id);
                answer(h.at, id, str(h.detail, "by"), str(h.detail, "source"));
            }
        }
        for (Question q : questions) {
            if (q.answer != null && !recorded.contains(q.id)) {
                answer(q.answer.at, q.id, q.answer.by, q.answer.source);
            }
        }
    }

    private void answer(String at, String id, String by, String source) {
        boolean you = by == null || by.isBlank() || Question.DEVELOPER.equals(by);
        out.add(new Entry(at, 4, null, Who.YOU, you ? "You" : by, "Answered " + id + ".", you ? null : "Recorded by you"
                + ("import".equals(source) ? ", from an imported file" : ""), List.of(new Link("Questions", base + "/stages/4#"
                + id)), Kind.DECISION, null, false));
    }

    private void comments(List<Comment> comments) {
        for (Comment c : comments) {
            boolean plan = "plan.md".equals(c.document());
            out.add(new Entry(c.at(), plan ? 6 : 5, null, Who.YOU, "You", "Commented on "
                    + (c.anchor() == null ? c.document() : c.anchor()) + ".", "\"" + cutText(c.text()) + "\"", List.of(),
                    Kind.DECISION, null, false));
        }
    }

    /**
     * The permission requests (gap G1). One that the developer's own choice for the run covered is the tool's housekeeping:
     * the choice itself is an entry already.
     */
    private void approvals(List<ApprovalLog.Line> lines) {
        for (ApprovalLog.Line a : lines) {
            String agent = a.agent() == null ? "agent" : Agent.shortName(a.agent()) + " agent";
            String what = wants(a.kind());
            Who who = a.byDeveloper() ? Who.YOU : Who.TOOL;
            String text;
            String mark = null;
            String why = saysNothing(a) ? null : "The agent's reason: " + a.intention();
            boolean minor = false;
            switch (a.decision()) {
                case "WAITING" -> {
                    who = Who.AGENT;
                    // the UI was stopped hard: nobody can answer a request of a step that is over
                    boolean open = s.openStep != null && (a.step() == null || a.step().equals(s.openStep.id));
                    text = "Asked to " + what + (open ? ". It waits for you." : ". The run ended before it was answered.");
                    mark = open ? "Approval asked" : "Not answered";
                }
                case "ALLOWED_ONCE" -> text = "Allowed the " + agent + " to " + what + ", once.";
                case "ALLOWED_FOR_RUN" -> text = "Allowed the " + agent + " to " + what + ", and for the rest of this run: "
                        + (a.note() == null ? "the same again" : a.note()) + ".";
                case "DENIED" -> {
                    if (a.note() != null && (a.note().equals(PermissionPolicy.TURN_ENDED) || a.note().startsWith("the aisdlc run ended"))) {
                        who = Who.TOOL;
                        text = "The " + agent + " ended before you answered its request to " + what + ".";
                    } else if (a.note() != null && a.note().startsWith(PermissionPolicy.FAILED)) {
                        who = Who.TOOL;
                        text = "Did not let the " + agent + " " + what + ": the tool's own check of the request failed.";
                        mark = "Refused";
                    } else {
                        text = "Did not let the " + agent + " " + what + ".";
                        mark = "Denied";
                        // the agent is told this when the developer gave no reason; it is not the developer's word
                        why = a.note() == null || a.note().isBlank() || a.note().equals(ScreenPermissionBroker.DENIED) ? why
                                : "Your reason: " + a.note();
                    }
                }
                case "ALLOWED_BY_CHOICE" -> {
                    text = "Let the " + agent + " " + what + ": your choice for this run covers it.";
                    minor = true;
                }
                case "ALLOWED_BY_RULE" -> {
                    text = "Let the " + agent + " " + what + ": " + NO_APPROVAL;
                    minor = true;
                }
                case "REFUSED_BY_GUARD" -> {
                    text = "Did not let the " + agent + " " + what + ".";
                    mark = "Refused";
                    why = a.note();
                }
                default -> text = "Nobody could answer the request of the " + agent + " to " + what + ".";
            }
            String in = a.work() != null && a.work().matches("P\\d{1,4}-.*") ? a.work().replaceFirst("-.*$", "")
                    : phases.get(a.step());
            out.add(new Entry(a.at(), a.stage() < 0 ? 0 : a.stage(), Stages.isPhaseStage(a.stage()) ? in : null, who,
                    who == Who.YOU ? "You" : who == Who.AGENT ? capital(a.agent() == null ? "Agent" : Agent.shortName(a.agent()))
                            : "Tool", text, join(a.target(), why), List.of(), Kind.APPROVAL, mark, minor));
        }
    }

    /** The end of the entry of a read that needed no approval (D-082). */
    public static final String NO_APPROVAL = "reads inside the repo need no approval.";

    /** The engine fills in "Running command" or "Read file: x" when an agent gives no reason of its own. */
    private static boolean saysNothing(ApprovalLog.Line a) {
        String why = a.intention() == null ? "" : a.intention().strip();
        return why.isEmpty() || why.matches("(?i)(running command|create file|edit file|write file|read file|view file)\\.?")
                || why.matches("(?is)[a-z ]{3,30}: .*") && a.target() != null && why.endsWith(a.target().strip());
    }

    private static String wants(String kind) {
        return switch (kind == null ? "" : kind.toLowerCase(Locale.ROOT)) {
            case "shell" -> "run a command";
            case "write" -> "change a file";
            case "read" -> "read a file";
            case "url" -> "open a web address";
            default -> "use a tool";
        };
    }

    private static String join(String a, String b) {
        return a == null ? b : b == null ? a : a + "\n" + b;
    }

    /** Answers of one person in a row, on one stage, are one line: "Answered GQ-001 to GQ-006." */
    private static List<Entry> group(List<Entry> all) {
        List<Entry> out = new ArrayList<>();
        int i = 0;
        while (i < all.size()) {
            Entry e = all.get(i++);
            if (!isAnswer(e)) {
                out.add(e);
                continue;
            }
            List<String> ids = new ArrayList<>();
            List<Entry> between = new ArrayList<>(); // the tool's housekeeping does not part them
            String at = e.at();
            ids.add(answered(e));
            for (int j = i; j < all.size(); j++) {
                Entry x = all.get(j);
                if (x.minor()) {
                    between.add(x);
                } else if (isAnswer(x) && e.actor().equals(x.actor()) && java.util.Objects.equals(e.proof(), x.proof())) {
                    if (!ids.contains(answered(x))) {
                        ids.add(answered(x));
                    }
                    at = x.at();
                    out.addAll(between);
                    between.clear();
                    i = j + 1;
                } else {
                    break;
                }
            }
            out.add(ids.size() == 1 ? e : new Entry(at, e.stage(), e.phase(), e.who(), e.actor(), "Answered "
                    + String.join(", ", ids) + ".", e.proof(), e.links(), e.kind(), e.mark(), false));
        }
        return List.copyOf(out);
    }

    private static String answered(Entry e) {
        return e.text().replaceFirst("^Answered ", "").replaceFirst("\\.$", "");
    }

    private static boolean isAnswer(Entry e) {
        return e.text().startsWith("Answered GQ-") && !e.links().isEmpty();
    }

    // ---- adding ----

    /** "one tier (the APIs in this repo)" or "two tier (the APIs in api-x)". */
    private static String tier(Map<String, Object> d) {
        String libs = list(d, "libraries");
        return "two".equals(String.valueOf(d.get("tier"))) && !libs.isBlank() ? "two tier (the APIs in " + libs + ")"
                : "one tier (the APIs in this repo)";
    }

    private void you(FeatureState.HistoryEntry h, String text, String proof) {
        add(h, Who.YOU, "You", text, proof, List.of(), Kind.OTHER, null, false);
    }

    private void decision(FeatureState.HistoryEntry h, String text, String proof, String mark) {
        add(h, Who.YOU, "You", text, proof, List.of(), Kind.DECISION, mark, false);
    }

    private void tool(FeatureState.HistoryEntry h, String text, String proof) {
        add(h, Who.TOOL, "Tool", text, proof, List.of(), Kind.OTHER, null, false);
    }

    private void minor(FeatureState.HistoryEntry h, String text) {
        add(h, Who.TOOL, "Tool", text, null, List.of(), Kind.OTHER, null, true);
    }

    private void check(FeatureState.HistoryEntry h, String text, String proof, String precheck) {
        add(h, Who.TOOL, "Tool", text, proof, precheck == null ? List.of() : List.of(new Link("Check output", base + "/checks/"
                + precheck)), Kind.CHECK, null, false);
    }

    private void add(FeatureState.HistoryEntry h, Who who, String actor, String text, String proof, List<Link> links,
                     Kind kind, String mark, boolean minor) {
        int at = stage;
        String in = phase;
        Map<String, Object> d = h.detail == null ? Map.of() : h.detail;
        // the contract, and inputs given before the first move, belong to their own stages whenever they come
        if ("contract.pin".equals(h.event) || "check.contract".equals(h.event)) {
            at = "contract.pin".equals(h.event) ? 2 : 3;
            in = null;
        } else if (at == 0 && h.event != null && (h.event.equals("ingest") || h.event.startsWith("input")
                || h.event.startsWith("note."))) {
            at = 1;
        }
        // a pull request's own events belong to its stage, however late they come
        if (h.event != null && (h.event.startsWith("pr-") || "pr.prepared".equals(h.event))) {
            for (FeatureState.Pr pr : s.prs) {
                if (pr.branch != null && pr.branch.equals(d.get("branch"))
                        || pr.number != null && d.get("number") instanceof Number n && n.intValue() == pr.number) {
                    at = pr.phase == null ? 7 : Stages.PHASE_LAST;
                    in = pr.phase;
                }
            }
        }
        out.add(new Entry(h.at, at, in, who, actor, text, proof == null || proof.isBlank() ? null : proof, List.copyOf(links),
                kind, mark, minor));
    }

    // ---- the pieces of a sentence ----

    /** The check of the attempt an event is about: named by the event, or by the attempt it names. */
    private String precheck(Map<String, Object> d) {
        if (d.get("precheck") != null) {
            return str(d, "precheck");
        }
        FeatureState.Attempt a = attempt(d);
        return a == null ? null : a.precheck;
    }

    private String summary(Map<String, Object> d) {
        FeatureState.Attempt a = attempt(d);
        return a == null || a.summary == null || a.summary.isBlank() ? null : a.summary;
    }

    private FeatureState.Attempt attempt(Map<String, Object> d) {
        FeatureState.Work w = d.get("work") == null ? null : s.work.get(str(d, "work"));
        if (w != null) {
            for (FeatureState.Attempt a : w.attempts) {
                if (a.n == num(d, "attempt")) {
                    return a;
                }
            }
        }
        return null;
    }

    private static String revised(Map<String, Object> d) {
        List<String> parts = new ArrayList<>();
        for (String k : List.of("added", "changed", "superseded", "removed")) {
            String l = list(d, k);
            if (!l.isEmpty()) {
                parts.add(k + ": " + l);
            }
        }
        return parts.isEmpty() ? null : String.join("; ", parts);
    }

    private static String outcome(String o) {
        return switch (o) {
            case "as-is" -> "merged as it was";
            case "minor" -> "merged after small changes";
            case "major" -> "merged after large changes";
            case "abandoned" -> "not merged";
            default -> o;
        };
    }

    private static String reason(Map<String, Object> d) {
        return d.get("reason") == null || str(d, "reason").isBlank() ? null : "Your reason: " + str(d, "reason");
    }

    private static String commit(Map<String, Object> d) {
        return d.get("commit") == null ? null : "Commit " + cut(str(d, "commit"));
    }

    private static String list(Map<String, Object> d, String key) {
        if (!(d.get(key) instanceof List<?> l)) {
            return "";
        }
        List<String> out = new ArrayList<>();
        for (Object o : l) {
            if (o != null) {
                out.add(o.toString());
            }
        }
        return String.join(", ", out);
    }

    private static String none(String list) {
        return list.isEmpty() ? "nothing fits" : list;
    }

    /** The branch a conflict event moved: "phase 2", or "the plan branch". */
    private static String moved(Map<String, Object> d) {
        String p = str(d, "phase");
        return "plan".equals(p) ? "the plan branch" : "phase " + p.replaceFirst("^P", "");
    }

    static String str(Map<String, Object> d, String key) {
        Object o = d.get(key);
        return o == null ? "" : o.toString();
    }

    static int num(Map<String, Object> d, String key) {
        return d.get(key) instanceof Number n ? n.intValue() : 0;
    }

    static String count(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    private static String cut(String hash) {
        return hash.length() > 7 ? hash.substring(0, 7) : hash;
    }

    private static String cutText(String text) {
        String t = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        return t.length() > 160 ? t.substring(0, 157) + "..." : t;
    }

    private static String lower(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toLowerCase(Locale.ROOT) + s.substring(1);
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String sentence(String s) {
        String t = s.strip();
        return t.endsWith(".") ? t : t + ".";
    }
}
