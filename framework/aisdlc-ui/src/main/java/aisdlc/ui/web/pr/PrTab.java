package aisdlc.ui.web.pr;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.engine.Engine;
import aisdlc.ui.web.stages.MeasuresPage;
import aisdlc.ui.web.stages.Times;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the Pull requests tab shows beside the forms (UI redesign plan, step 7): one line for each pull request, the ones to
 * come included, and how the branches sit on each other. From the state and the feature's measures. Reads only.
 *
 * @param rows     the pull requests, the plan's first
 * @param branches the branches, the newest first, the target last
 * @param todo     true when a merge asks for a move or a new target
 */
public record PrTab(List<Row> rows, List<Branch> branches, boolean todo) {

    /**
     * One pull request.
     *
     * @param number  its number in words
     * @param title   {@code Plan}, {@code Phase 1: Status endpoint}
     * @param when    since when it is in its state, or what comes first
     * @param verdict how the review went, in words
     * @param after   the commits made after it opened, by whom
     * @param slug    its card's name on the page, or null before it is prepared
     */
    public record Row(String number, String title, String branch, String target, String state, String tone, String when,
                      String verdict, String after, String slug) {
    }

    /** One branch, what it is for, its pull request, and what it goes into. */
    public record Branch(String name, String what, String pr, String tone, String target) {
    }

    static PrTab of(Engine engine, FeatureState s, PrPage page) {
        return of(s, page, after(engine, s.feature), Times.local());
    }

    static PrTab of(FeatureState s, PrPage page, Map<String, String> after, Times when) {
        List<Row> rows = new ArrayList<>();
        List<Branch> branches = new ArrayList<>();
        boolean quick = FeatureState.MODE_QUICK.equals(s.mode);
        PrPage.PrRow plan = page.row("plan");
        String base = plan != null ? plan.target() : null;
        if (plan != null) {
            rows.add(row(plan, "Plan", after, when));
            branches.add(new Branch(plan.branch(), "Plan and documents", pr(plan), tone(plan), plan.target()));
        }
        for (int i = 0; i < s.phases.size(); i++) {
            FeatureState.Phase p = s.phases.get(i);
            String title = "Phase " + (i + 1) + (p.title == null ? "" : ": " + p.title);
            PrPage.PrRow pr = page.row(p.id);
            boolean started = s.phase > i;
            if (pr != null) {
                rows.add(row(pr, quick ? "The change" : title, after, when));
            } else if (p.branch != null || started || s.stage >= 7) {
                rows.add(new Row("No number yet", title, p.branch, null, "Not prepared", "", "It comes at stage 10 of phase " + (i + 1),
                        "None yet", "None yet", null));
            }
            String branch = pr != null ? pr.branch() : p.branch;
            if (branch != null && started) {
                String doing = s.phase != i + 1 || s.stage > 10 || pr != null && pr.number() != null ? "" : s.stage == 8 ? ", building"
                        : s.stage == 9 ? ", under code review" : s.stage == 10 ? ", at its pull request" : "";
                branches.add(new Branch(branch, quick ? "The change" : "Phase " + (i + 1) + doing, pr == null ? "No pull request yet"
                        : pr(pr), pr == null ? "" : tone(pr), pr == null ? p.base : pr.target()));
            }
            base = base == null && pr != null ? pr.target() : base;
        }
        // a pull request of a phase the state does not name any more still shows
        for (PrPage.PrRow r : page.rows()) {
            if (!"plan".equals(r.label()) && s.phases.stream().noneMatch(p -> r.label().equals(p.id))) {
                rows.add(row(r, r.title(), after, when));
                branches.add(new Branch(r.branch(), r.title(), pr(r), tone(r), r.target()));
                base = base == null ? r.target() : base;
            }
        }
        Collections.reverse(branches);
        if (base != null && !branches.isEmpty()) {
            branches.add(new Branch(base, "The branch everything goes into", "Target", "", null));
        }
        return new PrTab(List.copyOf(rows), List.copyOf(branches), page.rows().stream().anyMatch(r -> r.due() != null
                || r.retarget() != null));
    }

    private static Row row(PrPage.PrRow r, String title, Map<String, String> after, Times when) {
        String since = r.mergedAt() != null ? when.at(r.mergedAt()) + (r.mergeCommit() == null ? "" : ". Merge "
                + (r.mergeCommit().length() > 7 ? r.mergeCommit().substring(0, 7) : r.mergeCommit()))
                + (r.mergedBy() == null ? "" : "developer".equals(r.mergedBy()) ? ", recorded by you" : ", found by the tool")
                : r.recordedAt() != null ? "Since " + when.at(r.recordedAt()) : "Prepared " + when.at(r.preparedAt());
        return new Row(r.number() == null ? "No number yet" : "#" + r.number(), title, r.branch(), r.target(), r.stateText(), tone(r),
                since, r.outcome() == null ? r.number() == null ? "None yet" : "You record it with the merge" : r.outcomeText(),
                r.number() == null ? "None yet" : after.getOrDefault(r.branch(), "Not known"), r.slug());
    }

    private static String pr(PrPage.PrRow r) {
        return r.number() == null ? "Prepared" : "#" + r.number() + " " + r.stateText().toLowerCase(java.util.Locale.ROOT);
    }

    private static String tone(PrPage.PrRow r) {
        return switch (r.state()) {
            case "merged" -> "ok";
            case "abandoned" -> "bad";
            case "open" -> "brand";
            default -> "";
        };
    }

    /** The commits after each pull request opened, in words, from the measures; left out when they cannot be counted. */
    private static Map<String, String> after(Engine engine, String feature) {
        Map<String, String> out = new HashMap<>();
        try {
            for (JsonNode pr : Json.parse(MeasuresPage.measures(engine).toJson(feature)).path("prs")) {
                JsonNode c = pr.path("commitsAfterOpen");
                int agent = c.path("agent").asInt(0);
                int human = c.path("human").asInt(0);
                if (pr.path("branch").isTextual() && c.isObject() && !c.has("problem")) {
                    out.put(pr.path("branch").asText(), agent + human == 0 ? "None" : (agent == 0 ? "" : agent + (agent == 1 ? " commit" : " commits")
                            + " by an agent") + (agent > 0 && human > 0 ? ", " : "") + (human == 0 ? "" : human
                            + (human == 1 ? " commit" : " commits") + " by people"));
                }
            }
        } catch (RuntimeException e) {
            // the counts are extra: the page stands without them
        }
        return out;
    }
}
