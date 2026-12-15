package aisdlc.ui.web.stages;

import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.engine.ExitChecks;
import aisdlc.engine.StepRegistry;
import aisdlc.runner.UsageLine;
import aisdlc.ui.web.trail.Trail;
import aisdlc.ui.web.trail.Trails;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The stage record beside every stage (UI redesign plan, step 4; ui-redesign.md section 4): what the stage read, what
 * happened, what it produced, its checks, the decisions people made, and its AI use. Each line comes from a stored record;
 * a line without one is left out.
 *
 * @param read      what the stage reads
 * @param happened  what happened in it, in order; the last {@value #SHOWN} of a long stage
 * @param earlier   how many earlier entries are not shown here
 * @param produced  what it made
 * @param checks    what the checks say now, or said when the stage was left
 * @param checkNote what a failed check means, or null
 * @param closed    true once the stage was left
 * @param decisions the decisions with their reasons
 * @param ai        the AI use, or null when the stage had no run with a usage record
 * @param approvals how the agents' requests were decided, in one line, or null when there were none
 * @param since     where the record starts when the state was rebuilt (gap G7), or null
 */
public record StageRecord(List<Row> read, List<Trail.Entry> happened, int earlier, List<Row> produced, List<Check> checks,
                          String checkNote, boolean closed, List<Trail.Entry> decisions, Ai ai, String approvals,
                          String since) {

    /** The longest list of events the record shows. */
    static final int SHOWN = 12;

    /**
     * A document or a thing, and what is known of it.
     *
     * @param href where it is shown, below the feature's address, or null
     */
    public record Row(String name, String detail, String href) {
    }

    /** The page that shows a document: its stage's, or its line in the Documents tab; null for anything else. */
    private static String shown(String name, String contract) {
        String review = name.replaceFirst("^reviews/(p\\d+)\\.md$", "$1-review");
        String report = name.replaceFirst("^reports/(p\\d+|plan)\\.md$", "$1-report");
        if (!review.equals(name) || !report.equals(name)) {
            return "/documents?doc=" + (review.equals(name) ? report : review);
        }
        return switch (name) {
            case "findings.md" -> "/stages/3";
            case "questions.md" -> "/stages/4";
            case "clarifications.md" -> "/stages/5";
            case "plan.md" -> "/stages/6";
            case "design.md", "design/" -> "/documents?doc=design";
            case "notes.md" -> "/documents?doc=notes";
            case "Other documents", "inputs/" -> "/documents";
            case "reviews/clarifications.md" -> "/documents?doc=clarifications-comments";
            case "reviews/plan.md" -> "/documents?doc=plan-comments";
            default -> contract != null && (name.equals(contract) || name.equals("contract/" + contract)) ? "/documents?doc=contract"
                    : null;
        };
    }

    /** A check: met or not, in words. */
    public record Check(boolean met, String text) {
    }

    /** The stage's AI use, from the UI's usage lines. */
    public record Ai(String runs, String models, String time, String credits) {
    }

    public static StageRecord of(Engine engine, FeatureState s, String repoId, int stage, String phase, boolean current) {
        List<UsageLine> usage = Trails.usage(engine, s.feature);
        List<Trail.Entry> all = new ArrayList<>();
        int allowed = 0;
        int denied = 0;
        int refused = 0;
        int free = 0;
        for (Trail.Entry e : Trails.of(engine, repoId, s, usage)) {
            // stage 1's page also shows how the feature was started
            boolean here = e.stage() == stage || stage == 1 && e.stage() == 0;
            here &= phase == null || e.phase() == null || phase.equals(e.phase());
            if (here && e.kind() == Trail.Kind.APPROVAL) {
                // a build asks often, so the record counts them and the Audit trail lists them
                allowed += e.who() == Trail.Who.YOU && e.mark() == null ? 1 : 0;
                denied += "Denied".equals(e.mark()) ? 1 : 0;
                refused += "Refused".equals(e.mark()) ? 1 : 0;
                free += e.text().endsWith(Trail.NO_APPROVAL) ? 1 : 0;
            } else if (here && !e.minor()) {
                all.add(e.without("/r/" + repoId + "/f/" + s.feature + "/stages/" + stage));
            }
        }
        List<Trail.Entry> decisions = all.stream().filter(e -> e.kind() == Trail.Kind.DECISION && e.proof() != null
                && !e.text().startsWith("Answered ") && !e.text().startsWith("Commented ")).toList();
        int from = Math.max(0, all.size() - SHOWN);
        StageFacts f = new StageFacts(engine, s);
        boolean closed = !current && StageVisits.of(s, stage, phase) != null;
        List<Check> checks = current ? now(engine, f, s, stage) : closed ? then(f, s, stage, phase) : List.of();
        boolean failed = checks.stream().anyMatch(c -> !c.met());
        return new StageRecord(linked(read(f, s, stage, phase), f, stage), List.copyOf(all.subList(from, all.size())), from,
                linked(produced(f, s, stage, phase), f, stage), checks, failed && current ? "A failed check warns; you can go on with a reason, "
                + "unless your team made it a blocking one." : null, closed, decisions, ai(Trail.uses(usage), all),
                approvals(allowed, denied, refused, free),
                s.rebuiltAt);
    }

    private static String approvals(int allowed, int denied, int refused, int free) {
        List<String> parts = new ArrayList<>();
        if (allowed > 0) {
            parts.add("you allowed " + allowed);
        }
        if (denied > 0) {
            parts.add("you denied " + denied);
        }
        if (refused > 0) {
            parts.add("the guard refused " + refused);
        }
        if (free > 0) {
            parts.add(free + (free == 1 ? " read" : " reads") + " inside the repo needed no approval");
        }
        return parts.isEmpty() ? null : capital(String.join(", ", parts));
    }

    private static String capital(String x) {
        return Character.toUpperCase(x.charAt(0)) + x.substring(1);
    }

    /** Each document leads to the page that shows it, except on that page itself. */
    private static List<Row> linked(List<Row> rows, StageFacts f, int stage) {
        String contract = f.contractName();
        return rows.stream().map(r -> {
            String href = shown(r.name(), contract);
            return new Row(r.name(), r.detail(), ("/stages/" + stage).equals(href) ? null : href);
        }).toList();
    }

    // ---- what it read ----

    private static List<Row> read(StageFacts f, FeatureState s, int stage, String phase) {
        List<Row> out = new ArrayList<>();
        switch (stage) {
            case 3 -> {
                row(out, "design.md", f.design());
                row(out, f.contractName(), f.contract());
            }
            case 4 -> {
                row(out, "design.md", f.design());
                row(out, "Other documents", f.documents() == 0 ? null : String.valueOf(f.documents()));
                row(out, "findings.md", f.differences());
                row(out, f.contractName(), f.contract());
                row(out, "notes.md", f.notes());
            }
            case 5 -> {
                row(out, "questions.md", f.questionsLine());
                row(out, "design.md", f.design());
                row(out, "findings.md", f.differences());
                row(out, "notes.md", f.notes());
            }
            case 6 -> {
                row(out, "clarifications.md", f.clarifications() == null ? null : StageFacts.lock(s.documents.clarifications));
                row(out, "findings.md", f.differences());
                row(out, "Team knowledge", knowledge(s));
            }
            case 7 -> {
                row(out, "plan.md", f.plan());
                row(out, "clarifications.md", f.clarifications());
            }
            case 8, 9 -> {
                if (stage == 9) {
                    row(out, "The phase's changes", branch(s, phase));
                }
                row(out, "plan.md", f.plan() == null ? null : StageFacts.lock(s.documents.plan));
                row(out, "clarifications.md", f.clarifications() == null ? null : StageFacts.lock(s.documents.clarifications));
                if (stage == 8) {
                    row(out, f.contractName(), f.contract());
                }
                row(out, "Team knowledge", knowledge(s));
            }
            case 10 -> {
                row(out, "The phase's commits", branch(s, phase));
                row(out, "reviews/" + lower(phase) + ".md", f.review(phase));
            }
            case 11 -> {
                row(out, "The feature's records", "questions, checks, attempts and pull requests");
                row(out, "Pull requests", s.prs.isEmpty() ? null : String.valueOf(s.prs.size()));
            }
            case 12 -> row(out, "The feature's records", "waivers, review findings and the agents' notes");
            default -> {
                // stages 1 and 2 are where the inputs and the contract come in
            }
        }
        return List.copyOf(out);
    }

    private static String knowledge(FeatureState s) {
        if (s.knowledge == null || s.knowledge.applied.isEmpty()) {
            return null;
        }
        long waived = s.knowledge.waivers.stream().filter(w -> w.task == null && w.rule == null).count();
        return s.knowledge.applied.size() + " matched" + (waived == 0 ? "" : ", " + waived + " waived");
    }

    private static String branch(FeatureState s, String phase) {
        for (FeatureState.Phase p : s.phases) {
            if (p.id != null && p.id.equals(phase)) {
                return p.branch;
            }
        }
        return null;
    }

    // ---- what it made ----

    private static List<Row> produced(StageFacts f, FeatureState s, int stage, String phase) {
        List<Row> out = new ArrayList<>();
        switch (stage) {
            case 1 -> {
                row(out, "design/", f.design());
                row(out, "inputs/", f.documents() == 0 ? null : StageFacts.count(f.documents(), "document"));
                row(out, "notes.md", f.notes());
            }
            case 2 -> {
                row(out, f.contractName() == null ? null : "contract/" + f.contractName(), f.contract());
                row(out, f.contractName() == null ? null : "contract/pin.json", "where it came from, and its fingerprint");
            }
            case 3 -> row(out, "findings.md", f.differences());
            case 4 -> row(out, "questions.md", f.questionsLine());
            case 5 -> {
                row(out, "clarifications.md", f.clarifications() == null ? null : f.clarifications() + ", "
                        + StageFacts.lock(s.documents.clarifications));
                row(out, "reviews/clarifications.md", f.comments("clarifications.md"));
            }
            case 6 -> {
                row(out, "plan.md", f.plan() == null ? null : f.plan() + ", " + StageFacts.lock(s.documents.plan));
                row(out, "reviews/plan.md", f.comments("plan.md"));
            }
            case 7 -> pr(out, f, null, "plan");
            case 8 -> work(out, s, phase);
            case 9 -> row(out, "reviews/" + lower(phase) + ".md", f.review(phase));
            case 10 -> pr(out, f, phase, FeatureState.MODE_QUICK.equals(s.mode) ? "plan" : lower(phase));
            case 12 -> row(out, "Retro report", f.line(12, null, false));
            default -> {
                // stage 11 makes nothing new: each pull request already carries its own audit report
            }
        }
        return List.copyOf(out);
    }

    private static void pr(List<Row> out, StageFacts f, String phase, String name) {
        FeatureState.Pr pr = f.pr(phase);
        if (pr != null) {
            row(out, "reports/" + name + ".md", "audit report");
            row(out, "Pull request", StageFacts.prLine(pr));
        }
    }

    /** The build's commits, failed attempts and checks of a phase. */
    private static void work(List<Row> out, FeatureState s, String phase) {
        int commits = 0;
        int checked = 0;
        int failed = 0;
        Set<String> checks = new LinkedHashSet<>();
        for (FeatureState.Work w : s.work.values()) {
            if (!Objects.equals(phase, w.phase) || "review-fix".equals(w.kind) || "phase-fix".equals(w.kind)) {
                continue;
            }
            commits += w.commit == null ? 0 : 1;
            checked += w.commit != null && w.attempts.stream().anyMatch(a -> "green".equals(a.result)) ? 1 : 0;
            for (FeatureState.Attempt a : w.attempts) {
                failed += a.result == null || "green".equals(a.result) ? 0 : 1;
                if (a.precheck != null) {
                    checks.add(a.precheck);
                }
            }
        }
        row(out, commits == 0 ? null : StageFacts.count(commits, "commit"), checked == commits ? "each on a green check"
                : checked == 0 ? "without a check of its own" : checked + " of them on a green check");
        row(out, failed == 0 ? null : StageFacts.count(failed, "failed attempt"), "kept for the record, not in the branch");
        row(out, checks.isEmpty() ? null : StageFacts.count(checks.size(), "check"), "by the tool, with the output");
    }

    private static void row(List<Row> out, String name, String detail) {
        if (name != null && detail != null) {
            out.add(new Row(name, detail, null));
        }
    }

    // ---- the checks ----

    /** What the stage's exit check says now: the same one Next runs, but this one only looks. */
    private static List<Check> now(Engine engine, StageFacts f, FeatureState s, int stage) {
        if (s.stage != stage) {
            return List.of(); // stage 0 on the first stage's page
        }
        List<String> failures;
        try {
            failures = new ExitChecks(StepRegistry.standard(engine)).look(s.feature, s, stage);
        } catch (RuntimeException e) {
            return List.of();
        }
        if (failures.isEmpty()) {
            return List.of(new Check(true, met(f, s, stage)));
        }
        return failures.stream().map(x -> new Check(false, StageTexts.check(x))).toList();
    }

    /** What the checks said when the stage was left: what an override was for, or that they passed. */
    private static List<Check> then(StageFacts f, FeatureState s, int stage, String phase) {
        StageVisits.Visit v = StageVisits.of(s, stage, phase);
        if (v == null || v.left() == StageVisits.Left.SKIPPED) {
            return List.of();
        }
        if (v.left() == StageVisits.Left.WENT_ON) {
            return List.of(new Check(true, met(f, s, stage)));
        }
        List<Check> out = new ArrayList<>();
        for (FeatureState.Override o : s.overrides) {
            // stages 8 to 10 come once for each phase, so the override must fall into this visit
            boolean inside = o.at != null && (v.openedAt() == null || o.at.compareTo(v.openedAt()) >= 0)
                    && (v.closedAt() == null || o.at.compareTo(v.closedAt()) <= 0);
            if (o.stage == stage && inside && o.check != null) {
                out.add(new Check(false, StageTexts.check(o.check.replaceFirst("^exit check of stage \\d+ \\([^)]*\\): ", ""))));
            }
        }
        return out;
    }

    /** What the check of a stage makes sure of, in words, for one that passed. */
    private static String met(StageFacts f, FeatureState s, int stage) {
        return switch (stage) {
            case 1 -> "There is an input, and you have said the inputs are complete.";
            case 2 -> "The pinned file is there, unchanged, and reads as an OpenAPI contract.";
            case 3 -> f.design() == null ? "There is no design document, so there was nothing to compare."
                    : "The comparison ran on the contract that is pinned now.";
            case 4 -> "No blocking question is open.";
            case 5 -> FeatureState.MODE_QUICK.equals(s.mode) ? "Each change to the contract's working copy is accepted."
                    : "The record passes the tool's check.";
            case 6 -> "The plan passes the tool's check.";
            case 7 -> "The plan's pull request is prepared, and its number recorded.";
            case 8 -> "Every task of the phase is done.";
            case 9 -> "The phase was reviewed, and no blocking finding is open.";
            case 10 -> "The phase's pull request is prepared, and its number recorded.";
            case 11 -> "Every pull request has its number.";
            default -> "Nothing is left to check.";
        };
    }

    // ---- the AI use ----

    /** The use of the agent runs this record lists, of all of them and not only the last ones it shows. */
    private static Ai ai(Map<String, Trail.Use> uses, List<Trail.Entry> entries) {
        int runs = 0;
        long millis = 0;
        Double credits = null;
        Set<String> models = new LinkedHashSet<>();
        for (Trail.Entry e : entries) {
            Trail.Use u = e.step() == null ? null : uses.get(e.step());
            if (u == null) {
                continue; // a run from a terminal has no usage record
            }
            runs++;
            millis += u.millis();
            if (u.model() != null) {
                models.add(u.model());
            }
            if (u.credits() != null) {
                credits = (credits == null ? 0 : credits) + u.credits();
            }
        }
        return runs == 0 ? null : new Ai(StageFacts.count(runs, "agent run"), String.join(", ", models),
                Times.local().took(millis), credits == null ? null : String.format(java.util.Locale.ROOT, "%.1f", credits));
    }

    private static String lower(String phase) {
        return phase == null ? "" : phase.toLowerCase(java.util.Locale.ROOT);
    }
}
