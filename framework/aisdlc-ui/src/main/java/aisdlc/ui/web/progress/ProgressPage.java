package aisdlc.ui.web.progress;

import aisdlc.core.FeatureState;
import aisdlc.engine.ReviewFindings;
import aisdlc.plan.PlanDoc;
import aisdlc.runner.RunView;
import aisdlc.ui.web.timeline.TimelineModel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * The data of the progress screen (9.9), made from the feature's state, its {@code plan.md}, the reviewers' findings and the
 * runner's view. It reads what {@code aisdlc status} reads (phases, work, PRs, the fix path, "red until"), straight from
 * the state, because {@code StatusService.report} writes (it syncs stale marks first) and the screen writes nothing; and
 * it adds what the report lacks (task titles, ticks, the attempts of each task, findings by severity).
 *
 * @param repoId       the repo's URL ID
 * @param feature      the feature
 * @param mode         full, understand or quick
 * @param stage        the stage number
 * @param stageName    its name
 * @param complete     true when the feature is complete
 * @param phases       one entry per phase of the state
 * @param otherWork    work that belongs to no phase of the state
 * @param redUntil     the task the tests are red until, or null
 * @param fix          the open fix on a phase, or null
 * @param run          the run's status, or null when the runner has no view
 * @param planProblem  why the plan's titles are missing (no plan, or one that cannot be read), or null
 * @param resultText   the sentence of the result code in the address, or null
 * @param error        a refusal's one-line message, or null
 * @param knowledge    each phase's skills, gaps and findings that cite a rule (slice 2, 8.7), or null for a feature with
 *                     no knowledge
 */
public record ProgressPage(String repoId, String feature, String mode, int stage, String stageName, boolean complete,
                           List<PhaseRow> phases, List<TaskRow> otherWork, RedUntil redUntil, FixRow fix, RunRow run,
                           String planProblem, String resultText, String error,
                           ProgressKnowledge knowledge) {

    /** The page as before slice 2: no knowledge. */
    public ProgressPage(String repoId, String feature, String mode, int stage, String stageName, boolean complete,
                        List<PhaseRow> phases, List<TaskRow> otherWork, RedUntil redUntil, FixRow fix, RunRow run,
                        String planProblem, String resultText, String error) {
        this(repoId, feature, mode, stage, stageName, complete, phases, otherWork, redUntil, fix, run,
                planProblem, resultText, error, null);
    }

    /** The same page with the feature's knowledge, built from its state and its phases' findings. */
    ProgressPage withKnowledge(FeatureState state, Function<String, ReviewFindings> findings) {
        return new ProgressPage(repoId, feature, mode, stage, stageName, complete, phases, otherWork, redUntil, fix, run,
                planProblem, resultText, error, ProgressKnowledge.of(state, phases, findings));
    }

    /** One phase: its branch, its PR, its review rounds, its open findings and its tasks. */
    public record PhaseRow(String id, String title, String branch, String prNumber, String prState, int reviewRounds,
                           int openBlocking, int openNonBlocking, boolean current, boolean canPrecheck,
                           int tasksDone, int tasksTotal, List<TaskRow> tasks, CheckRow lastCheck) {
    }

    /**
     * One task, or another work item of the phase ({@code P1-review}, {@code P1-fix-1}).
     *
     * @param ticked         the box in {@code plan.md}
     * @param status         the work's status ({@code open}, {@code done}, {@code stopped}, {@code by-hand}, ...), or
     *                       {@code not started}, or {@code superseded}
     * @param counted        counted attempts so far
     * @param max            how many counted attempts the work may have
     * @param all            all attempts, counted or not
     * @param finishedBy     who finished it, or null
     * @param escalated      true when the escalation agent worked on it
     * @param lastResult     the last attempt's result, or null
     * @param lastPrecheck   the last attempt's precheck ID, or null
     * @param canDoneByHand  true when the <b>Done by hand</b> button is offered
     * @param why            the requirements the plan says it covers, and what it relies on; empty when the plan names none
     * @param commit         the commit it ended in, short, or null
     * @param attempts       each attempt, in order
     */
    public record TaskRow(String id, String title, String kind, boolean ticked, String status, int counted, int max, int all,
                          String finishedBy, boolean escalated, String lastResult, String lastPrecheck,
                          boolean canDoneByHand, List<String> why, String commit, List<AttemptRow> attempts) {

        /** {@code 2 of 4}: the attempts that count, of those the task may have. */
        public String attemptsText() {
            return all == 0 && over() ? "None" : counted + " of " + max;
        }

        /** What attempts that do not count were, or null: the build failed for a reason outside the code, or a run was cut off. */
        public String uncountedText() {
            int n = all - counted;
            return n <= 0 ? null : n == 1 ? "1 more did not count" : n + " more did not count";
        }

        /** True for the work item of a fix: after a code review, or for pull request comments. */
        public boolean isFix() {
            return "review-fix".equals(kind) || "phase-fix".equals(kind);
        }

        /** The title: the plan's, or what a fix is for. */
        public String titleText() {
            return title != null ? title : "review-fix".equals(kind) ? "Fixes after the code review"
                    : "phase-fix".equals(kind) ? "Fixes for pull request comments" : null;
        }

        /** Who finished it, in words, or null. */
        public String byText() {
            return finishedBy == null ? null : switch (finishedBy) {
                case "aisdlc" -> "by the tool itself";
                case "developer" -> "by the developer";
                default -> "by the " + aisdlc.watch.Agent.shortName(finishedBy) + " agent";
            };
        }

        /** True once the work is over: no check of it is still to come. */
        public boolean over() {
            return ticked || "ok".equals(tone());
        }

        /** The status in words. */
        public String statusText() {
            return switch (status == null ? "" : status) {
                case "done" -> "Done";
                case "by-hand" -> "Done by hand";
                case "partial" -> "Done in part";
                case "stopped" -> "Stopped, needs you";
                case "superseded" -> "Replaced by another task";
                case "not started" -> ticked ? "Done" : "Not started";
                case "open" -> isFix() && "green".equals(lastResult) ? "Done" : "In progress";
                default -> status;
            };
        }

        /** The colour of the status: ok, bad, info or none. */
        public String tone() {
            return switch (status == null ? "" : status) {
                case "done", "by-hand", "partial" -> "ok";
                case "stopped" -> "bad";
                case "open" -> isFix() && "green".equals(lastResult) ? "ok" : "info";
                default -> "";
            };
        }
    }

    /**
     * One attempt on a task (mock-up 4): who tried, what the tool's check said, and what can be opened.
     *
     * @param changes true when what it changed was saved, so it can be shown
     * @param step    the agent step, for its run step by step
     */
    public record AttemptRow(int n, String agent, String model, String at, String result, String precheck, String summary,
                             boolean changes, String step) {

        public boolean green() {
            return "green".equals(result);
        }
    }

    public record RedUntil(String task, String since, String reason) {
    }

    public record FixRow(String phase, int n, String startedAt, String returnTo) {
    }

    /**
     * The run: its status, the engine's or runner's one-line reason, and whether <b>Resume</b> is offered (an open step of
     * the UI whose token this process does not hold, D-044).
     */
    public record RunRow(String status, String reason, String agent, String since, boolean needsResume) {
    }

    /** A full check, from the state's index. */
    public record CheckRow(String id, String at, String result, String work, boolean counted) {
    }

    /**
     * @param state            the feature's state
     * @param plan             {@code plan.md}, or null when there is none or it cannot be read
     * @param planProblem      why {@code plan} is null, or null
     * @param findings         the reviewers' findings of a phase ID, or null for none
     * @param attemptsPerAgent {@code build.attemptsPerAgent}
     * @param escalationAgent  {@code agents.build-escalation}
     * @param view             the runner's view, or null
     */
    public static ProgressPage of(String repoId, FeatureState state, PlanDoc plan, String planProblem,
                                  Function<String, ReviewFindings> findings, int attemptsPerAgent, String escalationAgent,
                                  RunView view, String resultText, String error) {
        int max = 2 * Math.max(1, attemptsPerAgent);
        Set<String> shown = new LinkedHashSet<>();
        List<PhaseRow> phases = new ArrayList<>();
        for (FeatureState.Phase p : state.phases) {
            List<TaskRow> tasks = new ArrayList<>();
            PlanDoc.Phase planned = plan == null || p.id == null ? null : plan.phases().stream()
                    .filter(x -> x.id().equals(p.id)).findFirst().orElse(null);
            if (planned != null) {
                for (PlanDoc.Task t : planned.tasks()) {
                    tasks.add(task(t.id(), t.title(), t, state.work.get(t.id()), max, escalationAgent));
                    shown.add(t.id());
                }
            }
            for (var e : state.work.entrySet()) {
                if (!shown.contains(e.getKey()) && p.id != null && p.id.equals(e.getValue().phase)) {
                    tasks.add(task(e.getKey(), null, null, e.getValue(), max, escalationAgent));
                    shown.add(e.getKey());
                }
            }
            ReviewFindings f = findings == null || p.id == null ? null : findings.apply(p.id);
            int blocking = 0;
            int nonBlocking = 0;
            if (f != null) {
                for (ReviewFindings.Finding x : f.findings) {
                    if (x.isOpen()) {
                        if (x.isBlocking()) {
                            blocking++;
                        } else {
                            nonBlocking++;
                        }
                    }
                }
            }
            FeatureState.Pr pr = lastPr(state, p.branch);
            boolean current = state.phase > 0 && p.id != null && p.id.equals("P" + state.phase);
            // fixes for a review or for pull request comments are work too, but no task of the plan
            List<TaskRow> counted = tasks.stream().filter(t -> !t.isFix()).toList();
            int done = (int) counted.stream().filter(t -> t.ticked() || "done".equals(t.status())
                    || "by-hand".equals(t.status()) || "partial".equals(t.status()) || "superseded".equals(t.status())).count();
            phases.add(new PhaseRow(p.id, p.title, p.branch, pr == null || pr.number == null ? null : "#" + pr.number,
                    prState(pr), p.review == null ? 0 : p.review.rounds, blocking, nonBlocking, current,
                    current && !aisdlc.engine.Engine.isComplete(state), done, counted.size(), tasks, lastCheck(state, p.id, current)));
        }
        List<TaskRow> other = new ArrayList<>();
        for (var e : state.work.entrySet()) {
            if (!shown.contains(e.getKey())) {
                other.add(task(e.getKey(), null, null, e.getValue(), max, escalationAgent));
            }
        }
        FeatureState.RedUntil red = state.contract == null ? null : state.contract.redUntil;
        FeatureState.Fix fix = state.fix;
        return new ProgressPage(repoId, state.feature, state.mode, state.stage, TimelineModel.stageName(state.stage),
                aisdlc.engine.Engine.isComplete(state), phases, other,
                red == null ? null : new RedUntil(red.task, red.since, red.reason),
                fix == null ? null : new FixRow(fix.phase, fix.n, fix.startedAt, fix.returnTo == null ? null : fix.returnTo.branch),
                run(view),
                planProblem, resultText, error);
    }

    /** The newest check of a phase's own work; one a person asked for by hand names no work and is the current phase's. */
    private static CheckRow lastCheck(FeatureState state, String phase, boolean current) {
        for (int i = state.prechecks.size() - 1; i >= 0; i--) {
            FeatureState.PrecheckEntry x = state.prechecks.get(i);
            if (x.work == null ? current : phase != null && x.work.startsWith(phase + "-")) {
                return new CheckRow(x.id, x.at, x.result, x.work, x.counted);
            }
        }
        return null;
    }

    private static TaskRow task(String id, String title, PlanDoc.Task planned, FeatureState.Work w, int max,
                                String escalationAgent) {
        boolean superseded = planned != null && planned.isSuperseded();
        boolean ticked = planned != null && planned.ticked();
        String status = superseded ? "superseded" : w == null ? "not started" : w.status;
        int counted = 0;
        int all = 0;
        String result = null;
        String precheck = null;
        boolean escalated = false;
        if (w != null) {
            all = w.attempts.size();
            for (FeatureState.Attempt a : w.attempts) {
                if (a.counted) {
                    counted++;
                }
                if (escalationAgent != null && escalationAgent.equals(a.agent)) {
                    escalated = true;
                }
            }
            if (!w.attempts.isEmpty()) {
                FeatureState.Attempt a = w.attempts.get(w.attempts.size() - 1);
                result = a.result;
                precheck = a.precheck;
            }
            escalated |= escalationAgent != null && escalationAgent.equals(w.finishedBy);
        }
        String finished = w != null && w.finishedBy != null && !w.finishedBy.isBlank() ? w.finishedBy
                : planned != null && !planned.finishedBy().isEmpty() ? planned.finishedBy()
                : w != null && "by-hand".equals(w.status) ? "developer" : null;
        String kind = w != null && w.kind != null ? w.kind : planned == null ? null : planned.kind();
        boolean closed = ticked || superseded || w != null && ("done".equals(w.status) || "by-hand".equals(w.status)
                || "partial".equals(w.status) || "superseded".equals(w.status));
        boolean byHand = !closed && (kind == null || "task".equals(kind) || "code".equals(kind));
        return new TaskRow(id, planned != null ? planned.title() : title, kind, ticked, status, counted, max, all, finished,
                escalated, result, precheck, byHand, why(planned), w == null || w.commit == null || w.commit.isBlank() ? null
                        : w.commit.length() > 7 ? w.commit.substring(0, 7) : w.commit, attempts(w));
    }

    private static List<AttemptRow> attempts(FeatureState.Work w) {
        List<AttemptRow> out = new ArrayList<>();
        if (w != null) {
            for (FeatureState.Attempt a : w.attempts) {
                out.add(new AttemptRow(a.n, a.agent == null ? "developer" : aisdlc.watch.Agent.shortName(a.agent),
                        a.reportedModel != null ? a.reportedModel : a.model, a.issuedAt, a.result, a.precheck, a.summary,
                        aisdlc.ui.web.trail.Trail.saved(w, a) != null, a.step));
            }
        }
        return List.copyOf(out);
    }

    private static List<String> why(PlanDoc.Task planned) {
        List<String> out = new ArrayList<>();
        if (planned != null) {
            out.addAll(planned.list("Requirements"));
            out.addAll(planned.list("Relies on"));
        }
        return List.copyOf(out);
    }

    private static RunRow run(RunView v) {
        if (v == null) {
            return null;
        }
        return new RunRow(v.status().name(), v.reason(), v.agent(), v.since() == null ? null : v.since().toString(),
                v.status() == RunView.Status.NEEDS_RESUME);
    }

    private static FeatureState.Pr lastPr(FeatureState s, String branch) {
        FeatureState.Pr found = null;
        for (FeatureState.Pr p : s.prs) {
            if (branch != null && branch.equals(p.branch)) {
                found = p;
            }
        }
        return found;
    }

    private static String prState(FeatureState.Pr pr) {
        if (pr == null) {
            return "not prepared yet";
        }
        if (pr.merged != null) {
            return "merged";
        }
        if ("abandoned".equals(pr.outcome)) {
            return "abandoned";
        }
        return pr.number == null ? "prepared" : "open";
    }
}
