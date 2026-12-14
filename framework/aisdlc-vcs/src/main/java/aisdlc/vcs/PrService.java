package aisdlc.vcs;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.StateStore;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The PR commands (DD-18) on the {@code prs[]} of the feature state: record a number, record a merge, show the status,
 * prepare a retarget. The pilot never calls a server: merges are found from {@code Merged PR <n>:} commits through the
 * {@link AdoAdapter}, or reported by the developer.
 */
public final class PrService {

    public static final List<String> OUTCOMES = List.of("as-is", "minor", "major", "abandoned");

    /** One line of {@code pr status}. {@code state} is {@code merged}, {@code open}, {@code abandoned} or {@code prepared} (no number yet). */
    public record Row(String kind, String phase, String branch, Integer number, String target, String state,
                      String mergeCommit, String outcome, String pendingRetarget, boolean completedIntoPhaseBranch) {
    }

    public record StatusReport(List<Row> rows, List<String> warnings) {
    }

    /** A retarget the developer must do in the host's web page, and the state record that says it was prepared. */
    public record RetargetNote(String branch, Integer number, String from, String to, String text) {
    }

    private final StateStore store;
    private final AdoAdapter ado;
    private final Git git;

    public PrService(StateStore store, AdoAdapter ado, Git git) {
        this.store = store;
        this.ado = ado;
        this.git = git;
    }

    // ---- record ----

    /**
     * {@code pr record <n>}: stores the number on the PR of {@code branch}. Without a branch, the current stage's branch is
     * used: the plan branch in stage 7, the current phase's branch in stage 10, else the checked-out branch. With
     * {@code retargeted}, the last prepared retarget is marked done, and the PR's target becomes its target.
     */
    public FeatureState.Pr record(String feature, int number, String branch, boolean retargeted) {
        if (number < 1) {
            throw AisdlcException.usage("a PR number is 1 or more: " + number);
        }
        String at = store.clock().iso();
        FeatureState.Pr[] result = new FeatureState.Pr[1];
        store.update(feature, s -> {
            String b = branch != null && !branch.isBlank() ? branch : defaultBranch(s);
            FeatureState.Pr pr = lastFor(s, b);
            if (pr == null) {
                throw AisdlcException.refused("no pull request is prepared for branch '" + b
                        + "'; run aisdlc pr open first (or pass --branch)");
            }
            if (retargeted) {
                FeatureState.Retarget rt = pendingRetarget(pr);
                if (rt == null) {
                    throw AisdlcException.refused("no retarget is prepared for " + b + "; run aisdlc pr retarget first");
                }
                if (pr.number != null && pr.number != number) {
                    throw AisdlcException.refused("PR " + number + " is not the PR recorded for " + b + " (" + pr.number + ")");
                }
                if (pr.number == null) {
                    pr.number = number;
                    pr.recordedAt = at;
                }
                rt.recordedAt = at;
                pr.target = rt.target;
            } else {
                if (pr.number == null || pr.number != number) {
                    pr.number = number;
                    pr.recordedAt = at;
                }
            }
            s.record(store.clock(), "pr-record", detail("branch", b, "number", number, "retargeted", retargeted));
            result[0] = pr;
        });
        return result[0];
    }

    // ---- merged ----

    /**
     * {@code pr merged <n> [--outcome ...]}: records the merge as made by the developer, and the reviewers' verdict.
     * {@code abandoned} records the verdict only: nothing was merged. A merge already found from a commit message is kept.
     */
    public FeatureState.Pr merged(String feature, int number, String outcome) {
        if (outcome != null && !OUTCOMES.contains(outcome)) {
            throw AisdlcException.usage("outcome must be one of " + String.join(", ", OUTCOMES) + ": " + outcome);
        }
        FeatureState snapshot = store.read(feature);
        FeatureState.Pr seen = byNumber(snapshot, number);
        Optional<AdoAdapter.MergeInfo> info = Optional.empty();
        if (seen != null && seen.merged == null && !"abandoned".equals(outcome)) {
            info = ado.detectMerge(number, seen.target);
        }
        Optional<AdoAdapter.MergeInfo> found = info;
        String at = store.clock().iso();
        FeatureState.Pr[] result = new FeatureState.Pr[1];
        store.update(feature, s -> {
            FeatureState.Pr pr = byNumber(s, number);
            if (pr == null) {
                throw AisdlcException.refused("no pull request with number " + number + " is recorded; run aisdlc pr record "
                        + number + " first");
            }
            if (!"abandoned".equals(outcome) && pr.merged == null) {
                FeatureState.Merged m = new FeatureState.Merged();
                m.at = found.map(AdoAdapter.MergeInfo::at).orElse(at);
                m.commit = found.map(AdoAdapter.MergeInfo::commit).orElse(null);
                m.by = "developer";
                pr.merged = m;
            }
            if (outcome != null) {
                pr.outcome = outcome;
            }
            flagCompletion(s, pr);
            s.record(store.clock(), "pr-merged", detail("number", number, "outcome", outcome));
            result[0] = pr;
        });
        return result[0];
    }

    // ---- status ----

    /** {@code pr status}: finds merges (the adapter fetches unless it was built without), flags completions into phase branches. */
    public StatusReport status(String feature) {
        FeatureState snapshot = store.read(feature);
        Map<Integer, AdoAdapter.MergeInfo> found = new LinkedHashMap<>();
        Set<String> checked = new HashSet<>();
        for (FeatureState.Pr pr : snapshot.prs) {
            if (pr.number != null && pr.merged == null && !"abandoned".equals(pr.outcome) && pr.target != null
                    && checked.add(pr.number + "@" + pr.target)) {
                ado.detectMerge(pr.number, pr.target).ifPresent(m -> found.put(m.prNumber(), m));
            }
        }
        FeatureState written = store.update(feature, s -> {
            for (FeatureState.Pr pr : s.prs) {
                AdoAdapter.MergeInfo m = pr.number == null ? null : found.get(pr.number);
                if (m != null && pr.merged == null && !"abandoned".equals(pr.outcome)) {
                    pr.merged = new FeatureState.Merged();
                    pr.merged.at = m.at();
                    pr.merged.commit = m.commit();
                    pr.merged.by = "message";
                }
                flagCompletion(s, pr);
            }
        });
        List<Row> rows = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (FeatureState.Pr pr : written.prs) {
            FeatureState.Retarget rt = pendingRetarget(pr);
            rows.add(new Row(pr.kind, pr.phase, pr.branch, pr.number, pr.target, stateOf(pr),
                    pr.merged == null ? null : pr.merged.commit, pr.outcome, rt == null ? null : rt.target,
                    pr.completedIntoPhaseBranch));
            if (pr.completedIntoPhaseBranch) {
                warnings.add("PR " + label(pr) + " was completed into the "
                        + (isPhaseBranch(written, pr.target) ? "phase branch " : "feature's branch ") + pr.target
                        + ". The feature's branches have no branch policy, so no reviewer was required. Move the work onto "
                        + "the base branch through a PR the policy accepts (aisdlc restack --onto <base>).");
            }
            if (pr.number == null) {
                warnings.add("PR for " + pr.branch + " is prepared but its number is not recorded; run: aisdlc pr record <n> --branch "
                        + pr.branch);
            }
        }
        return new StatusReport(rows, warnings);
    }

    // ---- retarget ----

    /**
     * {@code pr retarget}: for each open PR whose target branch belongs to a merged PR, prepares a retarget to where that
     * merged PR pointed. With {@code branch}, only that PR (and a refusal when nothing needs retargeting). Records the
     * prepared retarget; the developer does it in the host's web page and runs {@code pr record <n> --retargeted}.
     */
    public List<RetargetNote> retarget(String feature, String branch) {
        List<RetargetNote> notes = new ArrayList<>();
        String at = store.clock().iso();
        store.update(feature, s -> {
            boolean any = false;
            for (FeatureState.Pr pr : s.prs) {
                if (branch != null && !branch.equals(pr.branch)) {
                    continue;
                }
                if (pr != lastFor(s, pr.branch) || pr.merged != null || "abandoned".equals(pr.outcome)) {
                    continue;
                }
                String to = newTargetFor(s, pr);
                if (to == null) {
                    continue;
                }
                any = true;
                prepare(pr, to, at);
                notes.add(note(pr, to));
            }
            if (branch != null && !any) {
                throw AisdlcException.refused("nothing to retarget for " + branch
                        + ": the PR is not recorded, is merged, or its target is not merged (run aisdlc pr status first)");
            }
        });
        return notes;
    }

    /**
     * Prepares a retarget of the PR of {@code branch} to {@code target} inside an update of the state (used by
     * {@link Restack}). Returns the note, or empty when the branch has no PR or already has this retarget prepared.
     */
    static Optional<RetargetNote> prepareIn(FeatureState s, String branch, String target, String at) {
        FeatureState.Pr pr = lastFor(s, branch);
        if (pr == null || pr.merged != null) {
            return Optional.empty();
        }
        if (target.equals(pr.target) && pendingRetarget(pr) == null) {
            return Optional.empty();
        }
        prepare(pr, target, at);
        return Optional.of(note(pr, target));
    }

    private static void prepare(FeatureState.Pr pr, String to, String at) {
        FeatureState.Retarget pending = pendingRetarget(pr);
        if (pending != null) {
            pending.target = to;
            pending.preparedAt = at;
            return;
        }
        FeatureState.Retarget rt = new FeatureState.Retarget();
        rt.target = to;
        rt.preparedAt = at;
        pr.retargets.add(rt);
    }

    private static RetargetNote note(FeatureState.Pr pr, String to) {
        String which = pr.number == null ? "the PR of " + pr.branch + " (its number is not recorded)" : "PR " + pr.number + " (" + pr.branch + ")";
        String then = pr.number == null ? "" : " Then run: aisdlc pr record " + pr.number + " --retargeted";
        return new RetargetNote(pr.branch, pr.number, pr.target, to,
                "Retarget " + which + " from " + pr.target + " to " + to + " in the web page of the pull request." + then);
    }

    private static String newTargetFor(FeatureState s, FeatureState.Pr pr) {
        String target = pr.target;
        String to = null;
        int guard = 0;
        while (target != null && guard++ < 20) {
            FeatureState.Pr lower = lastFor(s, target);
            if (lower == null || lower.merged == null || lower.target == null || lower.target.equals(target)) {
                break;
            }
            to = lower.target;
            target = to;
        }
        return to;
    }

    // ---- helpers ----

    private String defaultBranch(FeatureState s) {
        if (s.stage == 7 && s.branches.get("plan") != null) {
            return s.branches.get("plan");
        }
        if (s.stage == 10 && s.phase > 0) {
            FeatureState.Phase p = s.phaseById("P" + s.phase);
            if (p != null && p.branch != null) {
                return p.branch;
            }
        }
        return git.currentBranch();
    }

    private static void flagCompletion(FeatureState s, FeatureState.Pr pr) {
        if (pr.merged == null || pr.target == null || pr.completedIntoPhaseBranch) {
            return;
        }
        if (isFeatureBranch(s, pr.target)) {
            pr.completedIntoPhaseBranch = true;
        }
    }

    /**
     * True when the branch is one of the feature's own: a phase branch, the plan branch, or any branch under
     * {@code <prefix>/<feature>/} (review finding A25). None of them has a branch policy.
     */
    private static boolean isFeatureBranch(FeatureState s, String branch) {
        List<String> own = new ArrayList<>();
        if (s.branches.get("plan") != null) {
            own.add(s.branches.get("plan"));
        }
        for (FeatureState.Phase p : s.phases) {
            if (p.branch != null) {
                own.add(p.branch);
            }
        }
        String mark = "/" + s.feature + "/";
        for (String b : own) {
            int at = b.lastIndexOf(mark);
            if (branch.equals(b) || at > 0 && branch.startsWith(b.substring(0, at + mark.length()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPhaseBranch(FeatureState s, String branch) {
        for (FeatureState.Phase p : s.phases) {
            if (branch.equals(p.branch)) {
                return true;
            }
        }
        return false;
    }

    static FeatureState.Pr lastFor(FeatureState s, String branch) {
        FeatureState.Pr found = null;
        for (FeatureState.Pr pr : s.prs) {
            if (branch != null && branch.equals(pr.branch)) {
                found = pr;
            }
        }
        return found;
    }

    private static FeatureState.Pr byNumber(FeatureState s, int number) {
        FeatureState.Pr found = null;
        for (FeatureState.Pr pr : s.prs) {
            if (pr.number != null && pr.number == number) {
                found = pr;
            }
        }
        return found;
    }

    static FeatureState.Retarget pendingRetarget(FeatureState.Pr pr) {
        if (pr.retargets.isEmpty()) {
            return null;
        }
        FeatureState.Retarget last = pr.retargets.get(pr.retargets.size() - 1);
        return last.recordedAt == null ? last : null;
    }

    private static String stateOf(FeatureState.Pr pr) {
        if (pr.merged != null) {
            return "merged";
        }
        if ("abandoned".equals(pr.outcome)) {
            return "abandoned";
        }
        return pr.number == null ? "prepared" : "open";
    }

    private static String label(FeatureState.Pr pr) {
        return pr.number == null ? "of " + pr.branch : pr.number + " (" + pr.branch + ")";
    }

    private static Map<String, Object> detail(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null) {
                m.put((String) kv[i], kv[i + 1]);
            }
        }
        return m;
    }
}
