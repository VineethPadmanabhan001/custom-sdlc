package aisdlc.ui.web.progress;

import aisdlc.core.FeatureState;
import aisdlc.engine.BuildFakes;
import aisdlc.engine.ReviewFindings;

/**
 * Fixture status data for the progress screen: a feature in phase 1 of two, with a task done by the builder, a task stopped
 * after the builder and the escalation agent failed, a PR, a review round with open findings, a fix and "red until".
 */
final class ProgressFixture {

    static final String BUILDER = "aisdlc:builder";
    static final String OPUS = "aisdlc:builder-opus";

    private ProgressFixture() {
    }

    /** {@code plan.md} with P1-T1 ticked. */
    static String planText() {
        return BuildFakes.plan(false).replace("- [ ] P1-T1:", "- [x] P1-T1:");
    }

    /** Fills a state (created by {@code start}) as the build would have left it. */
    static void fill(FeatureState s) {
        s.stage = 8;
        s.phase = 1;
        FeatureState.Phase p1 = phase("P1", "Contract tests and the order lookup", "aisdlc/order-status/p1", 1);
        FeatureState.Phase p2 = phase("P2", "Search", "aisdlc/order-status/p2", 0);
        s.phases.add(p1);
        s.phases.add(p2);

        FeatureState.Work t1 = work("task", "P1", "done");
        t1.finishedBy = BUILDER;
        t1.attempts.add(attempt(1, BUILDER, "green", true, "PC-0001"));
        s.work.put("P1-T1", t1);

        FeatureState.Work t2 = work("task", "P1", "open");
        t2.failed = 3;
        t2.attempts.add(attempt(1, BUILDER, "red", true, "PC-0002"));
        t2.attempts.add(attempt(2, BUILDER, "unchanged", true, "PC-0003"));
        t2.attempts.add(attempt(3, OPUS, "red", true, "PC-0004"));
        t2.attempts.add(attempt(4, OPUS, "infrastructure", false, "PC-0005"));
        s.work.put("P1-T2", t2);

        FeatureState.Work review = work("review-fix", "P1", "open");
        s.work.put("P1-review", review);
        FeatureState.Work stray = work("task", null, "open");
        s.work.put("X-stray", stray);

        FeatureState.Pr pr = new FeatureState.Pr();
        pr.kind = "phase";
        pr.phase = "P1";
        pr.branch = p1.branch;
        pr.target = "aisdlc/order-status/plan";
        pr.number = 7;
        s.prs.add(pr);

        FeatureState.PrecheckEntry e = new FeatureState.PrecheckEntry();
        e.id = "PC-0005";
        e.at = "2026-12-13T10:05:00Z";
        e.result = "infrastructure";
        e.work = "P1-T2";
        e.counted = false;
        s.prechecks.add(e);

        s.contract = new FeatureState.ContractRef();
        s.contract.redUntil = new FeatureState.RedUntil();
        s.contract.redUntil.task = "P1-T2";
        s.contract.redUntil.since = "2026-12-13T09:00:00Z";
        s.contract.redUntil.reason = "the effective contract changed after a late answer";

        s.fix = new FeatureState.Fix();
        s.fix.phase = "P1";
        s.fix.n = 2;
        s.fix.startedAt = "2026-12-13T09:30:00Z";
        s.fix.returnTo = new FeatureState.ReturnTo();
        s.fix.returnTo.branch = "aisdlc/order-status/p2";
    }

    /** One reviewer round of P1: one blocking and two non-blocking findings open, one resolved. */
    static ReviewFindings findings() {
        ReviewFindings f = new ReviewFindings("P1");
        f.findings.add(finding("RF-1", ReviewFindings.BLOCKING, ReviewFindings.OPEN));
        f.findings.add(finding("RF-2", ReviewFindings.NON_BLOCKING, ReviewFindings.OPEN));
        f.findings.add(finding("RF-3", ReviewFindings.NON_BLOCKING, ReviewFindings.OPEN));
        f.findings.add(finding("RF-4", ReviewFindings.BLOCKING, ReviewFindings.RESOLVED));
        return f;
    }

    private static ReviewFindings.Finding finding(String id, String severity, String status) {
        ReviewFindings.Finding x = new ReviewFindings.Finding();
        x.id = id;
        x.severity = severity;
        x.status = status;
        x.title = id;
        return x;
    }

    private static FeatureState.Phase phase(String id, String title, String branch, int rounds) {
        FeatureState.Phase p = new FeatureState.Phase();
        p.id = id;
        p.title = title;
        p.branch = branch;
        p.review.rounds = rounds;
        return p;
    }

    private static FeatureState.Work work(String kind, String phase, String status) {
        FeatureState.Work w = new FeatureState.Work();
        w.kind = kind;
        w.phase = phase;
        w.status = status;
        return w;
    }

    private static FeatureState.Attempt attempt(int n, String agent, String result, boolean counted, String precheck) {
        FeatureState.Attempt a = new FeatureState.Attempt();
        a.n = n;
        a.agent = agent;
        a.result = result;
        a.counted = counted;
        a.precheck = precheck;
        return a;
    }
}
