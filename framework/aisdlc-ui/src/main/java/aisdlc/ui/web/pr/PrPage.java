package aisdlc.ui.web.pr;

import aisdlc.core.FeatureState;
import aisdlc.vcs.AdoLinks;
import aisdlc.vcs.PrService;
import aisdlc.vcs.Restack;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * The data of the PR panel (DD-18; 9.7), made from the feature's state: one row per PR (the plan, then each phase), with
 * the prepared PR's link, title and description, the retarget that waits, and the restack a merge below makes due. Plain
 * records; the template shows every text with {@code th:text}.
 *
 * @param repoId     the repo's URL ID
 * @param feature    the feature
 * @param rows       the PRs, in the order the state keeps them
 * @param warnings   what is wrong with a PR (completed into a phase branch)
 * @param report     what <b>Check merges</b> found, or null
 * @param restack    what <b>Restack</b> did, or null
 * @param resultText the sentence of the result code in the address, or null
 * @param error      a refusal's one-line message, or null
 * @param paused     a restack or sync paused at a conflict (DD-33), or null
 * @param canSync    true when <b>Bring in the latest base branch</b> may run: a phase branch is open and nothing is paused
 * @param base       the base branch ({@code branches.base})
 */
public record PrPage(String repoId, String feature, List<PrRow> rows, List<String> warnings, StatusReport report,
                     RestackReport restack, String resultText, String error, Paused paused, boolean canSync, String base) {

    /**
     * A restack or a sync paused at a conflict (DD-33, design section 16.1).
     *
     * @param where     the branch, its phase and what it is rebased onto, in words
     * @param state     where it stands, in words
     * @param files     the files in conflict at this stop (empty once the rebase is complete)
     * @param questions the resolver's questions, each with its answer or "not answered yet"
     */
    public record Paused(String title, String phase, String branch, String onto, String where, String state,
                         List<String> files, List<String> questions) {

        static Paused of(FeatureState.Conflict c) {
            List<String> qs = new ArrayList<>();
            for (FeatureState.ConflictQuestion q : c.questions) {
                qs.add(q.id + ": " + q.question + " (" + (q.answer == null ? "not answered yet" : "answer: " + q.answer) + ")");
            }
            String state = FeatureState.Conflict.CHECKING.equals(c.status)
                    ? (c.fixWork == null ? "The conflicts are settled. The full build runs next, then the push."
                    : "The conflicts are settled, but the full build failed. An agent is fixing it (" + c.fixWork + ").")
                    : "Paused at a conflict. When you press Run, an agent settles it and asks you what it cannot decide. "
                    + c.runs + (c.runs == 1 ? " run" : " runs") + " at this point so far.";
            // review X5: the card says which command paused, in the words of its button
            String title = FeatureState.Conflict.OP_SYNC.equals(c.op) ? "Bringing in the latest " + c.ontoName + " is paused"
                    : "A restack is paused";
            String phase = Restack.PLAN_ID.equals(c.phase) ? "the plan branch" : c.phase;
            return new Paused(title, c.phase, c.branch, c.ontoName, c.branch + " (" + phase + ") onto " + c.ontoName, state,
                    List.copyOf(c.files), qs);
        }
    }

    /**
     * One PR.
     *
     * @param label       {@code plan} or the phase ID
     * @param number      the recorded number, or null while it is only prepared
     * @param state       {@code prepared}, {@code open}, {@code merged} or {@code abandoned}
     * @param prepared    the prepared PR to open in ADO, or null once it is merged or abandoned
     * @param retarget    the retarget that is prepared and not yet recorded, or null
     * @param due         the restack a merge below makes due, or null
     */
    public record PrRow(String label, String branch, String target, Integer number, String state, String preparedAt,
                        String recordedAt, String mergedAt, String mergeCommit, String mergedBy, String outcome,
                        boolean completedIntoPhaseBranch, Prepared prepared, RetargetStep retarget, Due due) {

        public boolean canRecord() {
            return number == null && !"merged".equals(state) && !"abandoned".equals(state);
        }

        public boolean canMerge() {
            return number != null && "open".equals(state);
        }

        /** A name for the row's element IDs: {@code plan} or {@code P1}. */
        public String slug() {
            return label;
        }

        /** {@code Plan} or {@code Phase 1}. */
        public String title() {
            return label.matches("P\\d+") ? "Phase " + label.substring(1) : "Plan";
        }

        /** The state in words. */
        public String stateText() {
            return switch (state) {
                case "merged" -> "Merged";
                case "abandoned" -> "Not merged";
                case "open" -> "Open";
                default -> "Prepared, not opened";
            };
        }

        /** The reviewers' verdict in words, or null. */
        public String outcomeText() {
            return outcome == null ? null : PrPage.outcomeText(outcome);
        }
    }

    /**
     * The prepared PR: the link that opens it in ADO (null when the remote is not ADO, O-41), then the two branches to pick
     * by hand, the title and the description with a copy button each.
     */
    public record Prepared(String link, String byHand, String title, String description, boolean fileMissing) {
    }

    /** A retarget the jar prepared: the developer does it in ADO's web page, then records it. */
    public record RetargetStep(String to, String preparedAt, String text) {
    }

    /** A merge below that makes a restack due: the PR now targets a merged PR's branch, so it moves onto {@code onto}. */
    public record Due(String below, String onto, String text) {
    }

    /** What <b>Check merges</b> found. */
    public record StatusReport(List<Row> rows, List<String> warnings) {

        public static StatusReport of(PrService.StatusReport r) {
            List<Row> rows = new ArrayList<>();
            for (PrService.Row x : r.rows()) {
                rows.add(new Row(x.phase() == null ? "plan" : x.phase(), x.branch(), x.number(), x.target(), x.state(),
                        x.mergeCommit(), x.outcome(), x.pendingRetarget()));
            }
            return new StatusReport(rows, List.copyOf(r.warnings()));
        }
    }

    public record Row(String label, String branch, Integer number, String target, String state, String mergeCommit,
                      String outcome, String pendingRetarget) {
    }

    /** What <b>Restack</b> or <b>Bring in</b> did: each phase moved, the retargets it prepared, its notes and a pause. */
    public record RestackReport(List<String> moved, List<String> retargets, List<String> notes, String paused) {

        public static RestackReport of(Restack.Result r) {
            List<String> moved = new ArrayList<>();
            for (Restack.Moved m : r.moved()) {
                moved.add(m.phase() + " (" + m.branch() + ") onto " + m.onto() + (m.pushed() ? ", pushed" : ", not pushed"));
            }
            List<String> retargets = new ArrayList<>();
            for (PrService.RetargetNote n : r.retargets()) {
                retargets.add(n.text());
            }
            return new RestackReport(moved, retargets, List.copyOf(r.notes()), r.paused() == null ? null : r.paused().text());
        }
    }

    /**
     * @param files reads the PR file of a PR (title on the first line, then the description), or null when it is missing
     */
    public static PrPage of(String repoId, FeatureState state, Function<FeatureState.Pr, String> files,
                            StatusReport report, RestackReport restack, String resultText, String error) {
        List<PrRow> rows = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (FeatureState.Pr pr : state.prs) {
            String s = stateOf(pr);
            boolean open = !"merged".equals(s) && !"abandoned".equals(s);
            Prepared prepared = open ? prepared(pr, files) : null;
            FeatureState.Retarget rt = pendingRetarget(pr);
            RetargetStep step = rt == null || !open ? null : new RetargetStep(rt.target, rt.preparedAt, retargetText(pr, rt.target));
            String onto = open ? dueOnto(state, pr) : null;
            Due due = onto == null ? null : new Due(pr.target, onto, "The pull request below (" + pr.target + ") is merged into "
                    + onto + ". Move this phase onto " + onto + ", then change this pull request's target to " + onto + ".");
            rows.add(new PrRow(pr.phase == null ? "plan" : pr.phase, pr.branch, pr.target, pr.number, s, pr.preparedAt,
                    pr.recordedAt, pr.merged == null ? null : pr.merged.at, pr.merged == null ? null : pr.merged.commit,
                    pr.merged == null ? null : pr.merged.by, pr.outcome, pr.completedIntoPhaseBranch, prepared, step, due));
            if (pr.completedIntoPhaseBranch) {
                warnings.add("The pull request of " + pr.branch + " was completed into the phase branch " + pr.target + ". Phase "
                        + "branches have no branch policy, so no reviewer was required. Move the work onto the base branch "
                        + "through a pull request the policy accepts.");
            }
        }
        Paused paused = state.conflict == null ? null : Paused.of(state.conflict);
        // review W3: sync also works while the plan branch is open (before its PR merges, and in quick mode)
        String plan = state.branches.get("plan");
        FeatureState.Pr planPr = plan == null ? null : prOf(state, plan);
        boolean open = plan != null && (planPr == null || planPr.merged == null);
        for (FeatureState.Phase p : state.phases) {
            if (p.branch != null && !p.branch.isBlank()) {
                FeatureState.Pr pr = prOf(state, p.branch);
                if (pr == null || pr.merged == null) {
                    open = true;
                }
            }
        }
        return new PrPage(repoId, state.feature, rows, warnings, report, restack, resultText, error, paused,
                open && paused == null, "main");
    }

    /** The same page with the base branch named ({@code branches.base}). */
    public PrPage withBase(String b) {
        return new PrPage(repoId, feature, rows, warnings, report, restack, resultText, error, paused, canSync,
                b == null || b.isBlank() ? "main" : b);
    }

    /** A verdict as a person reads it: {@code minor} is "Merged after small changes". */
    static String outcomeText(String outcome) {
        return switch (outcome) {
            case "as-is" -> "Merged as it was";
            case "minor" -> "Merged after small changes";
            case "major" -> "Merged after large changes";
            case "abandoned" -> "Not merged, abandoned";
            default -> outcome;
        };
    }

    /** The row of the plan ({@code plan}) or of a phase ({@code P1}); the newest when there is more than one, or null. */
    public PrRow row(String label) {
        PrRow found = null;
        for (PrRow r : rows) {
            if (r.label().equals(label)) {
                found = r;
            }
        }
        return found;
    }

    /** The targets a restack may move onto: those a merge below makes due. */
    public static Set<String> dueTargets(FeatureState state) {
        Set<String> out = new LinkedHashSet<>();
        for (FeatureState.Pr pr : state.prs) {
            if (!"merged".equals(stateOf(pr)) && !"abandoned".equals(stateOf(pr))) {
                String onto = dueOnto(state, pr);
                if (onto != null) {
                    out.add(onto);
                }
            }
        }
        return out;
    }

    /** The PR as recorded for a branch, or null. */
    public static FeatureState.Pr prOf(FeatureState state, String branch) {
        FeatureState.Pr found = null;
        for (FeatureState.Pr p : state.prs) {
            if (branch != null && branch.equals(p.branch)) {
                found = p;
            }
        }
        return found;
    }

    // ---- the pieces ----

    private static Prepared prepared(FeatureState.Pr pr, Function<FeatureState.Pr, String> files) {
        String text = files.apply(pr);
        String title = null;
        String description = null;
        if (text != null) {
            String t = text.replace("\r\n", "\n");
            int nl = t.indexOf('\n');
            title = (nl < 0 ? t : t.substring(0, nl)).strip();
            description = nl < 0 ? "" : t.substring(nl + 1).strip();
        }
        String link = safeLink(pr.link);
        String target = pr.target == null ? "the branch below" : pr.target;
        return new Prepared(link, link == null ? AdoLinks.byHandText(pr.branch, target) : null, title, description,
                text == null);
    }

    /** The link only when it is an address on the web; anything else is no link (the state is the jar's, but it is checked). */
    static String safeLink(String link) {
        if (link == null) {
            return null;
        }
        String l = link.strip();
        boolean web = l.startsWith("https://") || l.startsWith("http://");
        return web && l.chars().noneMatch(c -> c <= ' ' || c == '"' || c == '<' || c == '>') ? l : null;
    }

    private static String retargetText(FeatureState.Pr pr, String to) {
        String which = pr.number == null ? "the pull request of " + pr.branch + " (its number is not recorded)"
                : "pull request " + pr.number + " (" + pr.branch + ")";
        return "Change the target of " + which + " from " + pr.target + " to " + to + ", on the pull request's own page. "
                + "Then record it here.";
    }

    private static FeatureState.Retarget pendingRetarget(FeatureState.Pr pr) {
        if (pr.retargets == null || pr.retargets.isEmpty()) {
            return null;
        }
        FeatureState.Retarget last = pr.retargets.get(pr.retargets.size() - 1);
        return last.recordedAt == null ? last : null;
    }

    /** Where an open PR's target has moved to: the target of the merged PR whose branch it still targets, and so on. */
    static String dueOnto(FeatureState s, FeatureState.Pr pr) {
        String target = pr.target;
        String to = null;
        int guard = 0;
        while (target != null && guard++ < 20) {
            FeatureState.Pr lower = prOf(s, target);
            if (lower == null || lower.merged == null || lower.target == null || lower.target.equals(target)) {
                break;
            }
            to = lower.target;
            target = to;
        }
        return to;
    }

    static String stateOf(FeatureState.Pr pr) {
        if (pr.merged != null) {
            return "merged";
        }
        if ("abandoned".equals(pr.outcome)) {
            return "abandoned";
        }
        return pr.number == null ? "prepared" : "open";
    }
}
