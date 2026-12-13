package aisdlc.ui.web.pr;

import aisdlc.core.FeatureState;

/**
 * Fixture state for the PR panel: the plan PR is merged (outcome minor); P1's PR is open and targets the plan branch, so a
 * restack onto main is due, and it has a prepared retarget; P2's PR is only prepared (no number) and has no link.
 */
final class PanelFixture {

    static final String PLAN = "aisdlc/order-status/plan";
    static final String P1 = "aisdlc/order-status/p1";
    static final String P2 = "aisdlc/order-status/p2";
    static final String LINK = "https://dev.azure.com/org/proj/_git/repo/pullrequestcreate?sourceRef=aisdlc/order-status/p1"
            + "&targetRef=aisdlc/order-status/plan";
    static final String HOSTILE = "<img src=x onerror=alert(1)>";

    private PanelFixture() {
    }

    static void fill(FeatureState s) {
        FeatureState.Pr plan = pr("plan", null, PLAN, "main", 11);
        plan.merged = new FeatureState.Merged();
        plan.merged.at = "2026-12-13T11:00:00Z";
        plan.merged.commit = "0123456789abcdef";
        plan.merged.by = "developer";
        plan.outcome = "minor";
        s.prs.add(plan);

        FeatureState.Pr p1 = pr("phase", "P1", P1, PLAN, 12);
        p1.link = LINK;
        FeatureState.Retarget rt = new FeatureState.Retarget();
        rt.target = "main";
        rt.preparedAt = "2026-12-13T12:00:00Z";
        p1.retargets.add(rt);
        s.prs.add(p1);

        FeatureState.Pr p2 = pr("phase", "P2", P2, P1, null);
        s.prs.add(p2);
    }

    static FeatureState.Pr pr(String kind, String phase, String branch, String target, Integer number) {
        FeatureState.Pr p = new FeatureState.Pr();
        p.kind = kind;
        p.phase = phase;
        p.branch = branch;
        p.target = target;
        p.number = number;
        p.preparedAt = "2026-12-13T10:00:00Z";
        if (number != null) {
            p.recordedAt = "2026-12-13T10:30:00Z";
        }
        return p;
    }
}
